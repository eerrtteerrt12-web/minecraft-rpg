# -*- coding: utf-8 -*-
"""
Pure-Python ports of shared Java Stage 2 combat sync primitives:
- PyClockSyncFilter (matches shared ClockSyncFilter.java)
- Forward-kinematics blade evaluation (matches shared JointTransform / JointPoseEvaluator)
- PyPoseReconciler (matches shared PoseReconciler.java)
Used by LiveCombatV1Adapter.check_sync_metrics to compute genuine telemetry
from live 0x82 / 0x83 / 0x84 / 0x85 packets (zero hardcoded constants).
"""

from __future__ import annotations

import collections
import math
from dataclasses import dataclass
from typing import Any, Deque, Dict, List, Optional, Tuple

ARRIVAL_BOUNDARY_LEAD_TICKS = 0.20
NANOS_PER_TICK = 50_000_000.0
UPWARD_SHIFT_THRESHOLD_MS = 75.0
UPWARD_SHIFT_STREAK = 6
DOWNWARD_SHIFT_THRESHOLD_MS = 40.0
DOWNWARD_SHIFT_STREAK = 4
REGIME_MIN_SAMPLES = 10
WINDOW_SIZE = 16

DRIFT_THRESHOLD_TICKS = 0.25
CONVERGED_EPSILON_TICKS = 0.05
MAX_RECONCILE_UPDATES = 3

PHASE_PREP = 0
PHASE_ACTIVE = 1
PHASE_RECOVERY = 2
PHASE_CANCELLED = 3

# Joint indices matching shared JointId enum
J_PELVIS = 0
J_TORSO = 1
J_HEAD = 2
J_LEFT_ARM = 3
J_RIGHT_ARM = 4
J_LEFT_WRIST = 5
J_RIGHT_WRIST = 6
J_WEAPON_BASE = 7
J_WEAPON_TIP = 8
J_LEFT_LEG = 9
J_RIGHT_LEG = 10
JOINT_COUNT = 11

JOINT_PARENTS: Tuple[int, ...] = (
    -1,  # PELVIS
    0,   # TORSO
    1,   # HEAD
    1,   # LEFT_ARM
    1,   # RIGHT_ARM
    3,   # LEFT_WRIST
    4,   # RIGHT_WRIST
    6,   # WEAPON_BASE
    7,   # WEAPON_TIP
    0,   # LEFT_LEG
    0,   # RIGHT_LEG
)

PLAYER_CANONICAL_OFFSETS: Tuple[Tuple[float, float, float], ...] = (
    (0.0, 0.90, 0.0),    # PELVIS
    (0.0, 0.50, 0.0),    # TORSO
    (0.0, 0.35, 0.0),    # HEAD
    (0.32, 0.0, 0.0),    # LEFT_ARM
    (-0.32, 0.0, 0.0),   # RIGHT_ARM
    (0.0, -0.55, 0.0),   # LEFT_WRIST
    (0.0, -0.55, 0.0),   # RIGHT_WRIST
    (0.0, -0.06, 0.14),  # WEAPON_BASE
    (0.0, 0.0, 1.05),    # WEAPON_TIP
    (0.12, -0.85, 0.0),  # LEFT_LEG
    (-0.12, -0.85, 0.0), # RIGHT_LEG
)

GOLEM_CANONICAL_OFFSETS: Tuple[Tuple[float, float, float], ...] = (
    (0.0, 1.25, 0.0),
    (0.0, 0.80, 0.0),
    (0.0, 0.52, 0.08),
    (0.62, 0.05, 0.0),
    (-0.62, 0.05, 0.0),
    (0.0, -0.85, 0.0),
    (0.0, -0.85, 0.0),
    (0.0, -0.10, 0.18),
    (0.0, 0.0, 1.35),
    (0.28, -1.20, 0.0),
    (-0.28, -1.20, 0.0),
)

_CLIP_TOTAL_TICKS: Dict[str, float] = {
    "IDLE_STANCE": 100.0,
    "PELVIS_TEST": 10.0,
    "WRIST_TEST": 10.0,
    "BASIC_SLASH_HORIZ": 14.0,
    "SLASH_WALK": 14.5,
    "SLASH_POST_ROLL": 11.0,
    "SLASH_RUN": 13.5,
    "SLASH_POST_DASH": 13.0,
    "SLASH_POST_JUMP": 16.0,
    "FAST_THRUST": 9.0,
    "SKILL_CHOGOSOK_STRAIGHT": 18.0,
    "SKILL_CHOGOSOK_CURVED_L": 18.0,
    "SKILL_CHOGOSOK_CURVED_R": 18.0,
    "DASH": 8.0,
    "LINK": 8.0,
    "ROLL": 8.0,
    "DRAW": 8.0,
    "SHEATHE": 8.0,
    "JUMP": 12.0,
    "GOLEM_FRONT_SMASH": 37.0,
    "GOLEM_BLADE_SLASH": 32.0,
    "GOLEM_HEAVY_CLEAVE": 45.0,
    "GOLEM_WIDE_SHOCKWAVE": 47.0,
    "GOLEM_DUAL_OVERLAP": 44.0,
}


class PyClockSyncFilter:
    """Bit-accurate Python port of com.isekai.combat.shared.protocol.ClockSyncFilter."""

    def __init__(self) -> None:
        self._rtt_samples: Deque[float] = collections.deque(maxlen=WINDOW_SIZE)
        self._raw_offset_samples: Deque[float] = collections.deque(maxlen=WINDOW_SIZE)
        self._upward_streak: int = 0
        self._downward_streak: int = 0
        self._regime_reset_count: int = 0
        self._streak_baseline_min_rtt_ms: float = 0.0
        self.min_rtt_ms: float = 0.0
        self.median_rtt_ms: float = 0.0
        self.upper_raw_offset: float = 0.0
        self.clock_offset_ticks: float = 0.0

    def reset(self) -> None:
        self._rtt_samples.clear()
        self._raw_offset_samples.clear()
        self._upward_streak = 0
        self._downward_streak = 0
        self._regime_reset_count = 0
        self._streak_baseline_min_rtt_ms = 0.0
        self.min_rtt_ms = 0.0
        self.median_rtt_ms = 0.0
        self.upper_raw_offset = 0.0
        self.clock_offset_ticks = 0.0

    def on_pong(self, client_send_ns: int, client_rx_ns: int, server_tick: int) -> None:
        rtt_ms = max(0.0, (client_rx_ns - client_send_ns) / 1_000_000.0)
        raw_offset = (float(server_tick) + 1.0) - (float(client_rx_ns) / NANOS_PER_TICK)

        if len(self._rtt_samples) >= REGIME_MIN_SAMPLES:
            baseline_min = (
                self.min_rtt_ms
                if (self._upward_streak == 0 and self._downward_streak == 0)
                else self._streak_baseline_min_rtt_ms
            )
            if rtt_ms > baseline_min + UPWARD_SHIFT_THRESHOLD_MS:
                if self._upward_streak == 0:
                    self._streak_baseline_min_rtt_ms = self.min_rtt_ms
                self._upward_streak += 1
                self._downward_streak = 0
            elif rtt_ms < baseline_min - DOWNWARD_SHIFT_THRESHOLD_MS:
                if self._downward_streak == 0:
                    self._streak_baseline_min_rtt_ms = self.min_rtt_ms
                self._downward_streak += 1
                self._upward_streak = 0
            else:
                self._upward_streak = 0
                self._downward_streak = 0
            if (
                self._upward_streak >= UPWARD_SHIFT_STREAK
                or self._downward_streak >= DOWNWARD_SHIFT_STREAK
            ):
                self._rtt_samples.clear()
                self._raw_offset_samples.clear()
                self._upward_streak = 0
                self._downward_streak = 0
                self._regime_reset_count += 1

        self._rtt_samples.append(rtt_ms)
        self._raw_offset_samples.append(raw_offset)

        sorted_rtt = sorted(self._rtt_samples)
        self.min_rtt_ms = sorted_rtt[0]
        self.median_rtt_ms = sorted_rtt[len(sorted_rtt) // 2]

        sorted_offsets = sorted(self._raw_offset_samples)
        self.upper_raw_offset = (
            sorted_offsets[-1] if len(sorted_offsets) < 2 else sorted_offsets[-2]
        )
        one_way_ticks = (self.min_rtt_ms * 0.5) / 50.0
        self.clock_offset_ticks = self.upper_raw_offset + one_way_ticks

    def has_samples(self) -> bool:
        return len(self._raw_offset_samples) > 0

    def sample_count(self) -> int:
        return len(self._raw_offset_samples)

    def estimated_server_tick(self, now_mono_ns: int) -> int:
        if not self._raw_offset_samples:
            return 0
        ticks = (float(now_mono_ns) / NANOS_PER_TICK) + self.clock_offset_ticks
        return max(0, int(math.floor(ticks)))

    def predicted_arrival_server_tick(self, now_mono_ns: int) -> int:
        if not self._raw_offset_samples:
            return 0
        ticks = (
            (float(now_mono_ns) / NANOS_PER_TICK)
            + self.upper_raw_offset
            + (self.min_rtt_ms / 50.0)
            + ARRIVAL_BOUNDARY_LEAD_TICKS
        )
        return max(0, int(math.floor(ticks)))


def _lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def _smoothstep(t: float) -> float:
    c = max(0.0, min(1.0, t))
    return c * c * (3.0 - 2.0 * c)


def _clamp_range(v: float, vmin: float, vmax: float) -> float:
    if not math.isfinite(v):
        return 0.0
    return max(vmin, min(vmax, v))


def _norm_quat(qx: float, qy: float, qz: float, qw: float) -> Tuple[float, float, float, float]:
    norm_sq = qx * qx + qy * qy + qz * qz + qw * qw
    if norm_sq < 1e-12:
        return (0.0, 0.0, 0.0, 1.0)
    inv = 1.0 / math.sqrt(norm_sq)
    return (qx * inv, qy * inv, qz * inv, qw * inv)


def _quat_from_axis_angle(ax: float, ay: float, az: float, angle_rad: float) -> Tuple[float, float, float, float]:
    length = math.sqrt(ax * ax + ay * ay + az * az)
    if length < 1e-6:
        return (0.0, 0.0, 0.0, 1.0)
    inv = 1.0 / length
    half = angle_rad * 0.5
    s = math.sin(half)
    c = math.cos(half)
    return _norm_quat(ax * inv * s, ay * inv * s, az * inv * s, c)


def _quat_from_euler_deg(rx_deg: float, ry_deg: float, rz_deg: float) -> Tuple[float, float, float, float]:
    hx = math.radians(rx_deg) * 0.5
    hy = math.radians(ry_deg) * 0.5
    hz = math.radians(rz_deg) * 0.5
    cx, sx = math.cos(hx), math.sin(hx)
    cy, sy = math.cos(hy), math.sin(hy)
    cz, sz = math.cos(hz), math.sin(hz)
    # Intrinsic Y * X * Z matching JointTransform.fromEulerDeg
    qw = cy * cx * cz + sy * sx * sz
    qx = cy * sx * cz + sy * cx * sz
    qy = sy * cx * cz - cy * sx * sz
    qz = cy * cx * sz - sy * sx * cz
    return _norm_quat(qx, qy, qz, qw)


def _mul_quat(
    q1: Tuple[float, float, float, float],
    q2: Tuple[float, float, float, float],
) -> Tuple[float, float, float, float]:
    x1, y1, z1, w1 = q1
    x2, y2, z2, w2 = q2
    return _norm_quat(
        w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2,
        w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2,
        w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2,
        w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2,
    )


def _is_non_identity_quat(q: Optional[Tuple[float, float, float, float]]) -> bool:
    if not q or len(q) != 4:
        return False
    if not all(math.isfinite(v) for v in q):
        return False
    ns = q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]
    if ns < 1e-10:
        return False
    return (
        abs(q[0]) > 1e-5
        or abs(q[1]) > 1e-5
        or abs(q[2]) > 1e-5
        or abs(q[3] - 1.0) > 1e-5
    )


def _to_matrix4x4(
    lx: float, ly: float, lz: float, q: Tuple[float, float, float, float]
) -> List[float]:
    qx, qy, qz, qw = q
    xx, yy, zz = qx * qx, qy * qy, qz * qz
    xy, xz, yz = qx * qy, qx * qz, qy * qz
    wx, wy, wz = qw * qx, qw * qy, qw * qz
    return [
        1.0 - 2.0 * (yy + zz),
        2.0 * (xy + wz),
        2.0 * (xz - wy),
        0.0,
        2.0 * (xy - wz),
        1.0 - 2.0 * (xx + zz),
        2.0 * (yz + wx),
        0.0,
        2.0 * (xz + wy),
        2.0 * (yz - wx),
        1.0 - 2.0 * (xx + yy),
        0.0,
        lx,
        ly,
        lz,
        1.0,
    ]


def _mul_mat4(a: List[float], b: List[float]) -> List[float]:
    out = [0.0] * 16
    for col in range(4):
        c4 = col * 4
        b0, b1, b2, b3 = b[c4], b[c4 + 1], b[c4 + 2], b[c4 + 3]
        out[c4 + 0] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3
        out[c4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3
        out[c4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3
        out[c4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3
    return out


def _apply_euler(
    locals_list: List[List[Any]], joint_idx: int, rx: float, ry: float, rz: float
) -> None:
    q = _quat_from_euler_deg(rx, ry, rz)
    locals_list[joint_idx][3] = q


def _apply_idle_stance(locals_list: List[List[Any]], clip_tick: float) -> None:
    breath = math.sin(clip_tick * 0.12) * 1.5
    _apply_euler(locals_list, J_RIGHT_ARM, -28.0 + breath, -8.0, 6.0)
    _apply_euler(locals_list, J_RIGHT_WRIST, -10.0, 0.0, 0.0)
    _apply_euler(locals_list, J_LEFT_ARM, -12.0 - breath, 8.0, -6.0)


def _apply_basic_slash_horiz(
    locals_list: List[List[Any]], clip_tick: float, curve_yaw: float, curve_pitch: float
) -> None:
    clamped = max(0.0, min(14.0, clip_tick))
    if clamped < 4.0:
        u = _smoothstep(clamped / 4.0)
        torso_yaw = _lerp(0.0, -18.0, u)
        arm_yaw = _lerp(-8.0, -65.0, u)
        arm_pitch = _lerp(-28.0, -72.0, u)
        arm_roll = _lerp(6.0, -20.0, u)
        wrist_yaw = _lerp(0.0, -12.0, u)
        wrist_pitch = _lerp(18.0, 72.0, u)
    elif clamped < 8.0:
        u = (clamped - 4.0) / 4.0
        torso_yaw = _lerp(-18.0, 22.0, u)
        arm_yaw = _lerp(-65.0, 75.0, u)
        arm_pitch = _lerp(-72.0, -82.0, math.sin(u * math.pi))
        arm_roll = _lerp(-20.0, 20.0, u)
        wrist_yaw = _lerp(-12.0, 18.0, u)
        wrist_pitch = -arm_pitch
    else:
        u = _smoothstep((clamped - 8.0) / 6.0)
        torso_yaw = _lerp(22.0, 0.0, u)
        arm_yaw = _lerp(75.0, -8.0, u)
        arm_pitch = _lerp(-72.0, -28.0, u)
        arm_roll = _lerp(20.0, 6.0, u)
        wrist_yaw = _lerp(18.0, 0.0, u)
        wrist_pitch = _lerp(72.0, 18.0, u)

    cy = _clamp_range(curve_yaw, -45.0, 45.0)
    cp = _clamp_range(curve_pitch, -35.0, 35.0)
    _apply_euler(locals_list, J_TORSO, 0.0, torso_yaw, 0.0)
    _apply_euler(locals_list, J_RIGHT_ARM, arm_pitch + cp * 0.6, arm_yaw + cy * 0.7, arm_roll)
    _apply_euler(locals_list, J_RIGHT_WRIST, wrist_pitch + cp * 0.4, wrist_yaw + cy * 0.3, 0.0)
    _apply_euler(locals_list, J_LEFT_ARM, -18.0, 12.0, -10.0)


def _apply_slash_walk(
    locals_list: List[List[Any]], clip_tick: float, curve_yaw: float, curve_pitch: float
) -> None:
    _apply_basic_slash_horiz(locals_list, clip_tick, curve_yaw, curve_pitch)
    stride = math.sin(clip_tick * 0.65) * 18.0
    lean_q = _quat_from_euler_deg(8.0, 0.0, 0.0)
    locals_list[J_TORSO][3] = _mul_quat(locals_list[J_TORSO][3], lean_q)
    _apply_euler(locals_list, J_LEFT_LEG, stride, 0.0, 0.0)
    _apply_euler(locals_list, J_RIGHT_LEG, -stride, 0.0, 0.0)


def _apply_slash_post_roll(
    locals_list: List[List[Any]], clip_tick: float, curve_yaw: float, curve_pitch: float
) -> None:
    clamped = max(0.0, min(11.0, clip_tick))
    if clamped < 3.0:
        u = _smoothstep(clamped / 3.0)
        torso_pitch = _lerp(22.0, 14.0, u)
        torso_yaw = _lerp(-12.0, -24.0, u)
        arm_yaw = _lerp(-15.0, -52.0, u)
        arm_pitch = _lerp(-20.0, -48.0, u)
        wrist_pitch = _lerp(12.0, 52.0, u)
    elif clamped < 6.0:
        u = (clamped - 3.0) / 3.0
        torso_pitch = _lerp(14.0, 4.0, u)
        torso_yaw = _lerp(-24.0, 28.0, u)
        arm_yaw = _lerp(-52.0, 64.0, u)
        arm_pitch = _lerp(-48.0, -92.0, u)
        wrist_pitch = _lerp(52.0, 76.0, u)
    else:
        u = _smoothstep((clamped - 6.0) / 5.0)
        torso_pitch = _lerp(4.0, 0.0, u)
        torso_yaw = _lerp(28.0, 0.0, u)
        arm_yaw = _lerp(64.0, -8.0, u)
        arm_pitch = _lerp(-92.0, -28.0, u)
        wrist_pitch = _lerp(76.0, 18.0, u)
    locals_list[J_PELVIS][1] -= 0.25
    locals_list[J_PELVIS][2] += 0.10
    _apply_euler(locals_list, J_TORSO, torso_pitch, torso_yaw, 0.0)
    cy = _clamp_range(curve_yaw, -45.0, 45.0)
    cp = _clamp_range(curve_pitch, -35.0, 35.0)
    _apply_euler(locals_list, J_RIGHT_ARM, arm_pitch + cp * 0.6, arm_yaw + cy * 0.7, -10.0)
    _apply_euler(locals_list, J_RIGHT_WRIST, wrist_pitch + cp * 0.4, cy * 0.3, 0.0)
    _apply_euler(locals_list, J_LEFT_ARM, -22.0, 18.0, -14.0)


def _apply_slash_run(
    locals_list: List[List[Any]], clip_tick: float, curve_yaw: float, curve_pitch: float
) -> None:
    clamped = max(0.0, min(13.5, clip_tick))
    if clamped < 3.5:
        u = _smoothstep(clamped / 3.5)
        torso_yaw = _lerp(-6.0, -24.0, u)
        arm_yaw = _lerp(-10.0, -72.0, u)
        arm_pitch = _lerp(-32.0, -78.0, u)
        wrist_pitch = _lerp(18.0, 76.0, u)
    elif clamped < 7.5:
        u = (clamped - 3.5) / 4.0
        torso_yaw = _lerp(-24.0, 28.0, u)
        arm_yaw = _lerp(-72.0, 82.0, u)
        arm_pitch = _lerp(-78.0, -86.0, math.sin(u * math.pi))
        wrist_pitch = -arm_pitch
    else:
        u = _smoothstep((clamped - 7.5) / 6.0)
        torso_yaw = _lerp(28.0, 0.0, u)
        arm_yaw = _lerp(82.0, -8.0, u)
        arm_pitch = _lerp(-78.0, -28.0, u)
        wrist_pitch = _lerp(76.0, 18.0, u)
    locals_list[J_PELVIS][1] -= 0.06
    locals_list[J_PELVIS][2] += 0.18
    _apply_euler(locals_list, J_TORSO, 14.0, torso_yaw, 0.0)
    cy = _clamp_range(curve_yaw, -45.0, 45.0)
    cp = _clamp_range(curve_pitch, -35.0, 35.0)
    _apply_euler(locals_list, J_RIGHT_ARM, arm_pitch + cp * 0.6, arm_yaw + cy * 0.7, 8.0)
    _apply_euler(locals_list, J_RIGHT_WRIST, wrist_pitch + cp * 0.4, cy * 0.3, 0.0)
    _apply_euler(locals_list, J_LEFT_LEG, 30.0, 0.0, 0.0)
    _apply_euler(locals_list, J_RIGHT_LEG, -30.0, 0.0, 0.0)


def _apply_slash_post_dash(
    locals_list: List[List[Any]], clip_tick: float, curve_yaw: float, curve_pitch: float
) -> None:
    clamped = max(0.0, min(13.0, clip_tick))
    if clamped < 2.5:
        u = _smoothstep(clamped / 2.5)
        torso_yaw = _lerp(-10.0, -28.0, u)
        arm_yaw = _lerp(-12.0, -58.0, u)
        arm_pitch = _lerp(-38.0, -84.0, u)
        wrist_pitch = _lerp(24.0, 82.0, u)
    elif clamped < 6.5:
        u = (clamped - 2.5) / 4.0
        torso_yaw = _lerp(-28.0, 24.0, u)
        arm_yaw = _lerp(-58.0, 70.0, u)
        arm_pitch = _lerp(-84.0, -88.0, math.sin(u * math.pi))
        wrist_pitch = -arm_pitch
    else:
        u = _smoothstep((clamped - 6.5) / 6.5)
        torso_yaw = _lerp(24.0, 0.0, u)
        arm_yaw = _lerp(70.0, -8.0, u)
        arm_pitch = _lerp(-84.0, -28.0, u)
        wrist_pitch = _lerp(82.0, 18.0, u)
    locals_list[J_PELVIS][1] -= 0.14
    locals_list[J_PELVIS][2] += 0.25
    _apply_euler(locals_list, J_TORSO, 18.0, torso_yaw, 0.0)
    cy = _clamp_range(curve_yaw, -34.0, 34.0)
    cp = _clamp_range(curve_pitch, -26.0, 26.0)
    _apply_euler(locals_list, J_RIGHT_ARM, arm_pitch + cp * 0.6, arm_yaw + cy * 0.7, 0.0)
    _apply_euler(locals_list, J_RIGHT_WRIST, wrist_pitch + cp * 0.4, cy * 0.3, 0.0)
    _apply_euler(locals_list, J_LEFT_ARM, 18.0, 16.0, -12.0)


def _apply_slash_post_jump(
    locals_list: List[List[Any]], clip_tick: float, curve_yaw: float, curve_pitch: float
) -> None:
    clamped = max(0.0, min(16.0, clip_tick))
    if clamped < 4.0:
        u = _smoothstep(clamped / 4.0)
        torso_pitch = _lerp(-8.0, -18.0, u)
        arm_pitch = _lerp(-40.0, -145.0, u)
        wrist_pitch = _lerp(20.0, 55.0, u)
    elif clamped < 8.0:
        u = (clamped - 4.0) / 4.0
        torso_pitch = _lerp(-18.0, 20.0, u)
        arm_pitch = _lerp(-145.0, -20.0, u)
        wrist_pitch = _lerp(55.0, 88.0, u)
    else:
        u = _smoothstep((clamped - 8.0) / 8.0)
        torso_pitch = _lerp(20.0, 0.0, u)
        arm_pitch = _lerp(-20.0, -28.0, u)
        wrist_pitch = _lerp(88.0, 18.0, u)
    cy = _clamp_range(curve_yaw, -45.0, 45.0)
    cp = _clamp_range(curve_pitch, -35.0, 35.0)
    _apply_euler(locals_list, J_TORSO, torso_pitch, 0.0, 0.0)
    _apply_euler(locals_list, J_RIGHT_ARM, arm_pitch + cp * 0.6, cy * 0.7, 0.0)
    _apply_euler(locals_list, J_RIGHT_WRIST, wrist_pitch + cp * 0.4, cy * 0.3, 0.0)
    _apply_euler(locals_list, J_LEFT_ARM, -35.0, 14.0, -12.0)


def _apply_fast_thrust(
    locals_list: List[List[Any]], clip_tick: float, curve_yaw: float, curve_pitch: float
) -> None:
    clamped = max(0.0, min(9.0, clip_tick))
    if clamped < 2.0:
        u = _smoothstep(clamped / 2.0)
        z_off = _lerp(0.0, -0.14, u)
        arm_pitch = _lerp(-28.0, -55.0, u)
        wrist_pitch = _lerp(18.0, 70.0, u)
    elif clamped < 5.0:
        u = (clamped - 2.0) / 3.0
        z_off = _lerp(-0.14, 0.28, u)
        arm_pitch = _lerp(-55.0, -90.0, u)
        wrist_pitch = _lerp(70.0, 90.0, u)
    else:
        u = _smoothstep((clamped - 5.0) / 4.0)
        z_off = _lerp(0.28, 0.0, u)
        arm_pitch = _lerp(-90.0, -28.0, u)
        wrist_pitch = _lerp(90.0, 18.0, u)
    cy = _clamp_range(curve_yaw, -12.0, 12.0)
    cp = _clamp_range(curve_pitch, -10.0, 10.0)
    locals_list[J_PELVIS][2] += z_off * 0.5
    _apply_euler(locals_list, J_TORSO, 6.0, 0.0, 0.0)
    locals_list[J_RIGHT_ARM][2] += z_off * 0.5
    _apply_euler(locals_list, J_RIGHT_ARM, arm_pitch + cp * 0.5, cy * 0.5, 0.0)
    _apply_euler(locals_list, J_RIGHT_WRIST, wrist_pitch + cp * 0.3, cy * 0.3, 0.0)


def _apply_chogosok_skill(
    locals_list: List[List[Any]],
    clip_tick: float,
    curve_yaw: float,
    curve_pitch: float,
    lateral_sign: int,
) -> None:
    clamped = max(0.0, min(18.0, clip_tick))
    if lateral_sign == 0:
        if clamped < 4.0:
            u = _smoothstep(clamped / 4.0)
            torso_yaw = 0.0
            arm_yaw = _lerp(-8.0, 8.0, u)
            arm_pitch = _lerp(-28.0, -88.0, u)
            wrist_yaw = 0.0
            wrist_pitch = _lerp(18.0, 88.0, u)
            lunge_z = _lerp(0.0, -0.10, u)
        elif clamped < 8.0:
            u = (clamped - 4.0) / 4.0
            torso_yaw = 0.0
            arm_yaw = 8.0
            arm_pitch = _lerp(-88.0, -90.0, math.sin(u * math.pi))
            wrist_yaw = 0.0
            wrist_pitch = -arm_pitch
            lunge_z = _lerp(-0.10, 1.55, u)
        else:
            u = _smoothstep((clamped - 8.0) / 10.0)
            torso_yaw = 0.0
            arm_yaw = _lerp(8.0, -8.0, u)
            arm_pitch = _lerp(-88.0, -28.0, u)
            wrist_yaw = 0.0
            wrist_pitch = _lerp(88.0, 18.0, u)
            lunge_z = _lerp(1.55, 0.0, u)
    else:
        prep_torso = 14.0 if lateral_sign > 0 else -10.0
        act_torso = 26.0 if lateral_sign > 0 else -20.0
        prep_arm = 48.0 if lateral_sign > 0 else -38.0
        act_arm = 32.0 if lateral_sign > 0 else -26.0
        prep_wrist = 12.0 if lateral_sign > 0 else -10.0
        act_wrist = 8.0 if lateral_sign > 0 else -6.0
        if clamped < 4.0:
            u = _smoothstep(clamped / 4.0)
            torso_yaw = _lerp(0.0, prep_torso, u)
            arm_yaw = _lerp(-8.0, prep_arm, u)
            arm_pitch = _lerp(-28.0, -88.0, u)
            wrist_yaw = _lerp(0.0, prep_wrist, u)
            wrist_pitch = _lerp(18.0, 88.0, u)
            lunge_z = _lerp(0.0, -0.10, u)
        elif clamped < 8.0:
            u = (clamped - 4.0) / 4.0
            lunge_u = min(1.0, (clamped - 4.0) / 2.5)
            torso_yaw = _lerp(prep_torso, act_torso, u)
            arm_yaw = _lerp(prep_arm, act_arm, u)
            arm_pitch = _lerp(-88.0, -90.0, math.sin(u * math.pi))
            wrist_yaw = _lerp(prep_wrist, act_wrist, u)
            wrist_pitch = -arm_pitch
            lunge_z = _lerp(-0.10, 2.05, lunge_u)
        else:
            u = _smoothstep((clamped - 8.0) / 10.0)
            torso_yaw = _lerp(act_torso, 0.0, u)
            arm_yaw = _lerp(act_arm, -8.0, u)
            arm_pitch = _lerp(-88.0, -28.0, u)
            wrist_yaw = _lerp(act_wrist, 0.0, u)
            wrist_pitch = _lerp(88.0, 18.0, u)
            lunge_z = _lerp(2.05, 0.0, u)
    cy = _clamp_range(curve_yaw, -45.0, 45.0)
    cp = _clamp_range(curve_pitch, -35.0, 35.0)
    locals_list[J_PELVIS][1] -= 0.12
    locals_list[J_PELVIS][2] += lunge_z
    _apply_euler(locals_list, J_TORSO, 10.0, torso_yaw, 0.0)
    _apply_euler(locals_list, J_RIGHT_ARM, arm_pitch + cp * 0.5, arm_yaw + cy * 0.6, 0.0)
    _apply_euler(locals_list, J_RIGHT_WRIST, wrist_pitch + cp * 0.3, wrist_yaw + cy * 0.3, 0.0)


def _apply_draw_clip(locals_list: List[List[Any]], clip_tick: float, drawing: bool) -> None:
    u = _smoothstep(min(1.0, max(0.0, clip_tick / 8.0)))
    arm_pitch = _lerp(-5.0, -28.0, u) if drawing else _lerp(-28.0, -5.0, u)
    arm_yaw = _lerp(28.0, -8.0, u) if drawing else _lerp(-8.0, 28.0, u)
    _apply_euler(locals_list, J_RIGHT_ARM, arm_pitch, arm_yaw, 6.0)
    wrist_p = _lerp(0.0, -10.0, u if drawing else (1.0 - u))
    _apply_euler(locals_list, J_RIGHT_WRIST, wrist_p, 0.0, 0.0)


def clip_total_ticks(clip_id: Optional[str]) -> float:
    if not clip_id:
        return 14.0
    return _CLIP_TOTAL_TICKS.get(clip_id, 14.0)


def phase_for_clip(clip_id: Optional[str], clip_tick: float) -> int:
    if not clip_id:
        return PHASE_RECOVERY
    windows = {
        "BASIC_SLASH_HORIZ": (4.0, 8.0),
        "SLASH_WALK": (4.0, 8.0),
        "SLASH_POST_ROLL": (3.0, 6.0),
        "SLASH_RUN": (3.5, 7.5),
        "SLASH_POST_DASH": (2.5, 6.5),
        "SLASH_POST_JUMP": (4.0, 8.0),
        "FAST_THRUST": (2.0, 5.0),
        "SKILL_CHOGOSOK_STRAIGHT": (4.0, 8.0),
        "SKILL_CHOGOSOK_CURVED_L": (4.0, 8.0),
        "SKILL_CHOGOSOK_CURVED_R": (4.0, 8.0),
        "DASH": (1.0, 5.0),
        "LINK": (1.0, 5.0),
        "ROLL": (1.0, 5.0),
        "JUMP": (1.0, 8.0),
        "DRAW": (5.0, 6.0),
        "SHEATHE": (5.0, 6.0),
        "GOLEM_FRONT_SMASH": (14.0, 15.0),
        "GOLEM_BLADE_SLASH": (12.0, 16.0),
        "GOLEM_HEAVY_CLEAVE": (18.0, 21.0),
        "GOLEM_WIDE_SHOCKWAVE": (20.0, 23.0),
        "GOLEM_DUAL_OVERLAP": (18.0, 22.0),
    }
    if clip_id not in windows:
        return PHASE_RECOVERY
    prep_end, active_end = windows[clip_id]
    if clip_tick < prep_end:
        return PHASE_PREP
    if clip_tick < active_end:
        return PHASE_ACTIVE
    return PHASE_RECOVERY


def evaluate_blade_segment_from_pose_entry(
    entry: Dict[str, Any],
) -> Tuple[Tuple[float, float, float], Tuple[float, float, float]]:
    """
    Evaluates world-space (blade_base, blade_tip) from a decoded 0x84 PoseEntry dict
    matching JointPoseEvaluator.evaluate(...) bit-for-bit for PLAYER/HUMANOID skeletons.
    """
    skel = int(entry.get("skeletonType", 0))
    offsets = GOLEM_CANONICAL_OFFSETS if skel == 2 else PLAYER_CANONICAL_OFFSETS
    locals_list: List[List[Any]] = [
        [ox, oy, oz, (0.0, 0.0, 0.0, 1.0)] for (ox, oy, oz) in offsets
    ]

    clip_id = str(entry.get("clipId") or "IDLE_STANCE")
    clip_tick = float(entry.get("clipTick", 0.0))
    phase = int(entry.get("phase", phase_for_clip(clip_id, clip_tick)))
    cy = float(entry.get("curveYaw", 0.0))
    cp = float(entry.get("curvePitch", 0.0))

    if phase != PHASE_CANCELLED:
        if clip_id == "BASIC_SLASH_HORIZ":
            _apply_basic_slash_horiz(locals_list, clip_tick, cy, cp)
        elif clip_id == "IDLE_STANCE":
            _apply_idle_stance(locals_list, clip_tick)
        elif clip_id == "SLASH_WALK":
            _apply_slash_walk(locals_list, clip_tick, cy, cp)
        elif clip_id == "SLASH_POST_ROLL":
            _apply_slash_post_roll(locals_list, clip_tick, cy, cp)
        elif clip_id == "SLASH_RUN":
            _apply_slash_run(locals_list, clip_tick, cy, cp)
        elif clip_id == "SLASH_POST_DASH":
            _apply_slash_post_dash(locals_list, clip_tick, cy, cp)
        elif clip_id == "SLASH_POST_JUMP":
            _apply_slash_post_jump(locals_list, clip_tick, cy, cp)
        elif clip_id == "FAST_THRUST":
            _apply_fast_thrust(locals_list, clip_tick, cy, cp)
        elif clip_id == "SKILL_CHOGOSOK_STRAIGHT":
            _apply_chogosok_skill(locals_list, clip_tick, cy, cp, 0)
        elif clip_id == "SKILL_CHOGOSOK_CURVED_L":
            _apply_chogosok_skill(locals_list, clip_tick, cy, cp, 1)
        elif clip_id == "SKILL_CHOGOSOK_CURVED_R":
            _apply_chogosok_skill(locals_list, clip_tick, cy, cp, -1)
        elif clip_id == "DRAW":
            _apply_draw_clip(locals_list, clip_tick, True)
        elif clip_id == "SHEATHE":
            _apply_draw_clip(locals_list, clip_tick, False)

    pelvis_q = entry.get("pelvisQuat")
    if _is_non_identity_quat(pelvis_q):
        locals_list[J_PELVIS][3] = _mul_quat(locals_list[J_PELVIS][3], tuple(pelvis_q))
    wrist_q = entry.get("wristQuat")
    if _is_non_identity_quat(wrist_q):
        locals_list[J_RIGHT_WRIST][3] = _mul_quat(locals_list[J_RIGHT_WRIST][3], tuple(wrist_q))

    yaw = float(entry.get("yaw", 0.0))
    wx = float(entry.get("wx", 0.0))
    wy = float(entry.get("wy", 0.0))
    wz = float(entry.get("wz", 0.0))

    root_q = _quat_from_axis_angle(0.0, 1.0, 0.0, math.radians(-yaw))
    root_mat = _to_matrix4x4(0.0, 0.0, 0.0, root_q)

    world_mats: List[List[float]] = []
    for idx in range(JOINT_COUNT):
        lx, ly, lz, jq = locals_list[idx]
        local_mat = _to_matrix4x4(lx, ly, lz, jq)
        parent = JOINT_PARENTS[idx]
        parent_mat = root_mat if parent < 0 else world_mats[parent]
        world_mats.append(_mul_mat4(parent_mat, local_mat))

    base_m = world_mats[J_WEAPON_BASE]
    tip_m = world_mats[J_WEAPON_TIP]
    return (
        (wx + base_m[12], wy + base_m[13], wz + base_m[14]),
        (wx + tip_m[12], wy + tip_m[13], wz + tip_m[14]),
    )


def evaluate_blade_tip_from_pose_entry(entry: Dict[str, Any]) -> Tuple[float, float, float]:
    return evaluate_blade_segment_from_pose_entry(entry)[1]


@dataclass
class ReconcileStepResult:
    new_client_clip_tick: float
    new_phase: int
    reconcile_updates_remaining: int
    reconcile_updates_used: int
    reconciled_this_update: bool
    converged: bool


class PyPoseReconciler:
    """Bit-accurate Python port of com.isekai.combat.shared.protocol.PoseReconciler."""

    @staticmethod
    def advance_client_clip_tick(
        clip_id: Optional[str], current_clip_tick: float, speed_scale: float = 1.0
    ) -> float:
        if not math.isfinite(current_clip_tick):
            return 0.0
        step = speed_scale if (math.isfinite(speed_scale) and speed_scale > 0.0) else 1.0
        if clip_id == "IDLE_STANCE":
            return (current_clip_tick + step) % 100.0
        max_ticks = clip_total_ticks(clip_id)
        return min(max_ticks, current_clip_tick + step)

    @staticmethod
    def on_authoritative_update(
        clip_id: Optional[str],
        current_client_clip_tick: float,
        current_phase: Optional[int],
        server_clip_tick: float,
        server_phase: Optional[int],
        current_remaining: int,
        current_updates_used: int,
    ) -> ReconcileStepResult:
        if not math.isfinite(server_clip_tick):
            safe_tick = current_client_clip_tick if math.isfinite(current_client_clip_tick) else 0.0
            safe_phase = current_phase if current_phase is not None else phase_for_clip(clip_id, safe_tick)
            return ReconcileStepResult(safe_tick, safe_phase, 0, 0, False, False)

        eff_srv_phase = (
            server_phase if server_phase is not None else phase_for_clip(clip_id, server_clip_tick)
        )
        if not math.isfinite(current_client_clip_tick):
            return ReconcileStepResult(server_clip_tick, eff_srv_phase, 0, 1, True, True)

        is_idle = clip_id == "IDLE_STANCE"
        signed_diff = server_clip_tick - current_client_clip_tick
        if is_idle:
            if signed_diff > 50.0:
                signed_diff -= 100.0
            elif signed_diff < -50.0:
                signed_diff += 100.0
        abs_diff = abs(signed_diff)
        phase_mismatch = current_phase != eff_srv_phase

        if abs_diff <= DRIFT_THRESHOLD_TICKS and not phase_mismatch:
            was_reconciling = current_remaining > 0
            used = current_updates_used if was_reconciling else 0
            return ReconcileStepResult(server_clip_tick, eff_srv_phase, 0, used, was_reconciling, True)

        rem = MAX_RECONCILE_UPDATES if current_remaining <= 0 else current_remaining
        used = 1 if current_remaining <= 0 else (current_updates_used + 1)
        converged = False
        if rem >= 3:
            next_tick = current_client_clip_tick + signed_diff * (1.0 / 3.0)
            next_rem = 2
        elif rem == 2:
            next_tick = current_client_clip_tick + signed_diff * 0.5
            next_rem = 1
        else:
            next_tick = server_clip_tick
            next_rem = 0
            converged = True

        if is_idle:
            next_tick = ((next_tick % 100.0) + 100.0) % 100.0

        remaining_err = abs(server_clip_tick - next_tick)
        if remaining_err <= CONVERGED_EPSILON_TICKS:
            next_tick = server_clip_tick
            next_rem = 0
            converged = True

        next_phase = eff_srv_phase if converged else phase_for_clip(clip_id, next_tick)
        return ReconcileStepResult(next_tick, next_phase, next_rem, used, True, converged)

    @classmethod
    def measure_reconcile_updates(
        cls,
        pose_frames: List[Dict[str, Any]],
        player_uuid: Optional[str] = None,
    ) -> int:
        """
        Replays client-side prediction + authoritative 0x84 pose updates across a swing stream,
        returning the maximum reconcile update count used (<= MAX_RECONCILE_UPDATES = 3).
        """
        max_used = 0
        active_clip: Optional[str] = None
        client_tick = 0.0
        client_phase: Optional[int] = None
        prev_srv_tick: Optional[int] = None
        rem = 0
        used = 0

        for pkt in pose_frames:
            srv_tick = int(pkt.get("serverTick", 0))
            entries = pkt.get("entries") or []
            target_entry = None
            for ent in entries:
                if player_uuid is None or ent.get("entityUuid") == player_uuid or int(ent.get("skeletonType", 0)) == 0:
                    target_entry = ent
                    break
            if target_entry is None:
                continue

            clip_id = str(target_entry.get("clipId") or "IDLE_STANCE")
            srv_clip_tick = float(target_entry.get("clipTick", 0.0))
            srv_phase = int(target_entry.get("phase", phase_for_clip(clip_id, srv_clip_tick)))

            if active_clip != clip_id:
                active_clip = clip_id
                client_tick = srv_clip_tick
                client_phase = srv_phase
                prev_srv_tick = srv_tick
                rem = 0
                used = 0
                continue

            dt = max(1, srv_tick - (prev_srv_tick if prev_srv_tick is not None else srv_tick))
            for _ in range(dt):
                client_tick = cls.advance_client_clip_tick(clip_id, client_tick, 1.0)
            client_phase = phase_for_clip(clip_id, client_tick)
            prev_srv_tick = srv_tick

            res = cls.on_authoritative_update(
                clip_id, client_tick, client_phase, srv_clip_tick, srv_phase, rem, used
            )
            client_tick = res.new_client_clip_tick
            client_phase = res.new_phase
            rem = res.reconcile_updates_remaining
            used = res.reconcile_updates_used
            if used > max_used:
                max_used = used
        return max_used
