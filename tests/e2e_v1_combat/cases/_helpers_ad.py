# -*- coding: utf-8 -*-
"""
Shared opaque-box helpers and pure-Python spec oracles for E2E-2 (Groups A-D).
Imports strictly from `core.*`; never imported as a test_* module.
"""

from __future__ import annotations

import math
from typing import Any, Callable, Dict, Iterable, List, Optional, Set, Tuple

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import (
    ARMOR_GRADE_AMP,
    EXPECTED_SCHEMA_VERSION,
    HIT_LOCATION_WEIGHTS,
    NINE_STATS,
    REQUIRED_JOINTS,
    SKELETON_TYPES,
    agi_evasion,
    agi_move_bonus,
    control_formula,
    resolve_defense_hit,
    resolve_hit_location,
    round2,
    str_melee_mult,
)
from core.models import AdapterResponse, TestCase, TestResult, Tier, Verdict

_SEQ_COUNTER = 1000

JOINT_PARENTS: Dict[str, Optional[str]] = {
    "PELVIS": None,
    "TORSO": "PELVIS",
    "HEAD": "TORSO",
    "LEFT_ARM": "TORSO",
    "RIGHT_ARM": "TORSO",
    "LEFT_LEG": "PELVIS",
    "RIGHT_LEG": "PELVIS",
    "LEFT_WRIST": "LEFT_ARM",
    "RIGHT_WRIST": "RIGHT_ARM",
    "WEAPON_BASE": "RIGHT_WRIST",
    "WEAPON_TIP": "WEAPON_BASE",
}

SKELETON_BASE_OFFSETS: Dict[str, Dict[str, Tuple[float, float, float]]] = {
    "PLAYER": {
        "PELVIS": (0.0, 0.90, 0.0),
        "TORSO": (0.0, 0.45, 0.0),
        "HEAD": (0.0, 0.40, 0.0),
        "LEFT_ARM": (-0.30, 0.25, 0.0),
        "RIGHT_ARM": (0.30, 0.25, 0.0),
        "LEFT_LEG": (-0.15, -0.45, 0.0),
        "RIGHT_LEG": (0.15, -0.45, 0.0),
        "LEFT_WRIST": (0.0, -0.45, 0.10),
        "RIGHT_WRIST": (0.0, -0.45, 0.15),
        "WEAPON_BASE": (0.0, 0.0, 0.10),
        "WEAPON_TIP": (0.0, 0.0, 1.15),
    },
    "HUMANOID_OPPONENT": {
        "PELVIS": (0.0, 0.90, 0.0),
        "TORSO": (0.0, 0.45, 0.0),
        "HEAD": (0.0, 0.40, 0.0),
        "LEFT_ARM": (-0.30, 0.25, 0.0),
        "RIGHT_ARM": (0.30, 0.25, 0.0),
        "LEFT_LEG": (-0.15, -0.45, 0.0),
        "RIGHT_LEG": (0.15, -0.45, 0.0),
        "LEFT_WRIST": (0.0, -0.45, 0.10),
        "RIGHT_WRIST": (0.0, -0.45, 0.15),
        "WEAPON_BASE": (0.0, 0.0, 0.10),
        "WEAPON_TIP": (0.0, 0.0, 1.15),
    },
    "HAMLET_IRON_GOLEM": {
        "PELVIS": (0.0, 1.35, 0.0),
        "TORSO": (0.0, 0.70, 0.0),
        "HEAD": (0.0, 0.65, 0.0),
        "LEFT_ARM": (-0.65, 0.45, 0.0),
        "RIGHT_ARM": (0.65, 0.45, 0.0),
        "LEFT_LEG": (-0.35, -0.65, 0.0),
        "RIGHT_LEG": (0.35, -0.65, 0.0),
        "LEFT_WRIST": (0.0, -0.80, 0.15),
        "RIGHT_WRIST": (0.0, -0.80, 0.20),
        "WEAPON_BASE": (0.0, 0.0, 0.20),
        "WEAPON_TIP": (0.0, 0.0, 1.75),
    },
}


def next_seq() -> int:
    global _SEQ_COUNTER
    _SEQ_COUNTER += 1
    return _SEQ_COUNTER


def make_result(
    test_id: str,
    tier: Tier,
    feature_ids: Iterable[str],
    title: str,
    verdict: Verdict,
    detail: str,
    spec_ref: str = "",
    evidence: Optional[Dict[str, Any]] = None,
) -> TestResult:
    return TestResult(
        test_id=test_id,
        tier=int(tier),
        feature_ids=list(feature_ids),
        title=title,
        verdict=verdict,
        detail=detail,
        spec_ref=spec_ref,
        evidence=evidence or {},
    )


def require_pass(
    test_id: str,
    tier: Tier,
    feature_ids: Iterable[str],
    title: str,
    resp: AdapterResponse,
    *,
    spec_ref: str = "",
) -> Optional[TestResult]:
    """Propagate non-PASS (BLOCKED_UNIMPLEMENTED/FAIL/ERROR/SKIP) before touching resp.data."""
    if not resp.passed:
        return make_result(
            test_id,
            tier,
            feature_ids,
            title,
            resp.verdict,
            resp.detail,
            spec_ref=spec_ref,
            evidence=resp.evidence,
        )
    return None


def guard_non_blocked(
    test_id: str,
    tier: Tier,
    feature_ids: Iterable[str],
    title: str,
    resp: AdapterResponse,
    *,
    spec_ref: str = "",
) -> Optional[TestResult]:
    """For negative-expecting calls: propagate BLOCKED_UNIMPLEMENTED/ERROR/SKIP verbatim."""
    if resp.verdict in (Verdict.BLOCKED_UNIMPLEMENTED, Verdict.ERROR, Verdict.SKIP):
        return make_result(
            test_id,
            tier,
            feature_ids,
            title,
            resp.verdict,
            resp.detail,
            spec_ref=spec_ref,
            evidence=resp.evidence,
        )
    return None


def assert_stamina_tick_bounded(
    *,
    observed: float,
    start_stamina: float,
    instant_cost: float,
    dt_ticks: int,
    speed_gear: int = 0,
    power_gear: int = 0,
    agi: float = 10.0,
    str_stat: float = 10.0,
    vit: float = 10.0,
    is_selftest: bool = False,
) -> Tuple[bool, float, float]:
    """
    Computes exact Paper GearStaminaService tick maintenance drain & idle regen bounds
    over elapsed dt_ticks (20 TPS) and checks observed stamina against [lo, hi].
    """
    if is_selftest:
        exp = max(0.0, start_stamina - instant_cost)
        return abs(observed - exp) <= 1e-4, exp, exp

    dt = max(0, int(dt_ticks))
    maint_sec = (0.0, 2.0, 4.0, 8.0)

    def _eff(stat_v: float) -> float:
        return max(0.45, min(1.35, 1.0 - (stat_v - 10.0) * 0.02))

    s_tier = max(0, min(3, int(speed_gear)))
    p_tier = max(0, min(3, int(power_gear)))
    if s_tier > 0 or p_tier > 0:
        per_tick = (
            maint_sec[s_tier] * 0.05 * _eff(agi)
            + maint_sec[p_tier] * 0.05 * _eff(str_stat)
        )
        max_drain = per_tick * (dt + 2)
        min_regen = 0.0
    else:
        regen_per_sec = 8.0 + max(0.0, vit - 10.0) * 0.25
        per_tick_regen = regen_per_sec * 0.05
        max_drain = 0.0
        min_regen = per_tick_regen * (dt + 2)

    base = start_stamina - instant_cost
    lo = max(0.0, base - max_drain - 0.15)
    hi = base + min_regen + 0.15
    return (lo <= observed <= hi), lo, hi


def reset_tester_episode(
    adapter: CombatV1Adapter,
    *,
    player_id: str = "tester",
    stats: Optional[Dict[str, float]] = None,
    reset_drawn: bool = False,
) -> AdapterResponse:
    """Reset episode state cleanly on shared sequential adapter via opaque-box endpoints."""
    ep = adapter.v1_tool_action(action="reset_episode", caller_id=player_id, is_op=True)
    if not ep.passed:
        return ep
    clr = adapter.v1_tool_action(action="clear_control_override", caller_id=player_id, is_op=True)
    if not clr.passed:
        return clr
    unemp = adapter.v1_tool_action(action="reset_to_unemployed", caller_id=player_id, is_op=True)
    if not unemp.passed:
        return unemp
    base_stats = {k: 10.0 for k in NINE_STATS}
    if stats:
        base_stats.update(stats)
    # Exclude derived CONTROL from set_stats unless testing validation directly; set_stats recomputes CONTROL
    send_stats = {k: v for k, v in base_stats.items() if k != "CONTROL"}
    st = adapter.v1_tool_action(action="set_stats", caller_id=player_id, is_op=True, payload=send_stats)
    if not st.passed:
        return st
    snap = adapter.query_combat_state(player_id=player_id)
    if not snap.passed:
        return snap
    if reset_drawn:
        if snap.data.get("weaponDrawn"):
            tog = adapter.submit_input_frame(player_id=player_id, seq=next_seq(), draw_sheathe_toggle=True)
            if not tog.passed:
                return tog
        elif snap.data.get("inCombat"):
            tog1 = adapter.submit_input_frame(player_id=player_id, seq=next_seq(), draw_sheathe_toggle=True)
            if not tog1.passed:
                return tog1
            tog2 = adapter.submit_input_frame(player_id=player_id, seq=next_seq(), draw_sheathe_toggle=True)
            if not tog2.passed:
                return tog2
    if isinstance(adapter, SelfTestContractAdapter):
        p = adapter.world._ensure_player(player_id)
        p["trial_eggs"] = 2
        p["gamemode"] = "SURVIVAL"
        adapter.world.golems.clear()
    return ep


def drain_stamina(
    adapter: CombatV1Adapter,
    *,
    dashes: int = 0,
    auto_dodges: int = 0,
    player_id: str = "tester",
) -> AdapterResponse:
    """Drain stamina deterministically via opaque-box dashes (-12) and/or auto-dodges (-10)."""
    if not isinstance(adapter, SelfTestContractAdapter):
        st_r = adapter.query_combat_state(player_id=player_id)
        if not st_r.passed:
            return st_r
        cur_s = float(st_r.data.get("stamina", 100.0))
        target_s = max(0.0, cur_s - 12.0 * dashes - 10.0 * auto_dodges)
        return adapter.v1_tool_action(
            action="set_resources",
            caller_id=player_id,
            is_op=True,
            payload={"stamina": target_s},
        )
    last = AdapterResponse(verdict=Verdict.PASS, detail="0 stamina drained")
    for _ in range(dashes):
        last = adapter.submit_input_frame(player_id=player_id, seq=next_seq(), dash_dir="FORWARD")
        if not last.passed:
            return last
    for _ in range(auto_dodges):
        last = adapter.trigger_golem_pattern(
            pattern_id="HAMLET_GOLEM_FRONT_SMASH",
            player_id=player_id,
            player_action={"auto_dodge": True},
        )
        if not last.passed:
            return last
    return last


def advance_ticks(
    adapter: CombatV1Adapter,
    ticks: int,
    *,
    player_id: str = "tester",
) -> AdapterResponse:
    last = AdapterResponse(verdict=Verdict.PASS, detail="0 ticks")
    for _ in range(ticks):
        last = adapter.submit_input_frame(player_id=player_id, seq=next_seq())
        if not last.passed:
            return last
    return last


def run_fault_probe(
    adapter: CombatV1Adapter,
    fault_name: str,
    predicate: Callable[[SelfTestContractAdapter], bool],
    *,
    live_probe: str = "sync",
) -> Optional[Tuple[Verdict, str, Dict[str, Any]]]:
    """
    In --live / opaque-box mode, probes the live endpoint honestly:
    returns non-PASS tuple on BLOCKED_UNIMPLEMENTED/FAIL/ERROR/SKIP, or None if healthy PASS.
    In --self-test mode, creates an isolated fault-injected SelfTestContractAdapter
    and asserts predicate(fa) returns True (fault reliably detected).
    """
    if not isinstance(adapter, SelfTestContractAdapter):
        if live_probe == "state":
            resp = adapter.query_combat_state()
        elif live_probe == "golem":
            resp = adapter.trigger_golem_pattern()
        else:
            resp = adapter.check_sync_metrics()
        if not resp.passed:
            return resp.verdict, resp.detail, resp.evidence
        return None

    assert adapter.tmp_root is not None
    fault_dir = adapter.tmp_root / f"fault_{fault_name}_{next_seq()}"
    with SelfTestContractAdapter(
        workspace=adapter.workspace,
        work_tmp_dir=fault_dir,
        faults={fault_name},
    ) as fa:
        if not predicate(fa):
            return (Verdict.FAIL, f"Injected fault '{fault_name}' was NOT caught!", {"fault": fault_name})
    return None


# ---------------------------------------------------------------------------
# A1: Joint Hierarchy & Forward Kinematics Oracle
# ---------------------------------------------------------------------------

def _rot_vec(v: Tuple[float, float, float], yaw_deg: float, pitch_deg: float) -> Tuple[float, float, float]:
    yr = math.radians(yaw_deg)
    pr = math.radians(pitch_deg)
    x, y, z = v
    # Pitch around X axis
    y1 = y * math.cos(pr) - z * math.sin(pr)
    z1 = y * math.sin(pr) + z * math.cos(pr)
    x1 = x
    # Yaw around Y axis
    x2 = x1 * math.cos(yr) + z1 * math.sin(yr)
    z2 = -x1 * math.sin(yr) + z1 * math.cos(yr)
    return (round(x2, 6), round(y1, 6), round(z2, 6))


def build_joint_hierarchy_pose(
    *,
    skeleton_type: str = "PLAYER",
    schema_version: int = EXPECTED_SCHEMA_VERSION,
    clip_id: str = "basic_slash",
    phase: str = "ACTIVE",
    server_tick: int = 1,
    world_origin: Tuple[float, float, float] = (0.0, 81.0, 0.0),
    joint_rotations: Optional[Dict[str, Tuple[float, float]]] = None,
    blade_length_override: Optional[float] = None,
) -> Dict[str, Any]:
    """Pure-Python 11-joint FK schema evaluator matching JointMotionContract."""
    if schema_version != EXPECTED_SCHEMA_VERSION:
        return {"valid": False, "reason": "SCHEMA_VERSION_MISMATCH"}
    if skeleton_type not in SKELETON_TYPES:
        return {"valid": False, "reason": "UNKNOWN_SKELETON_TYPE"}
    if clip_id not in ("idle", "basic_slash", "fast_thrust", "curved_skill", "golem_slash"):
        return {"valid": False, "reason": "UNKNOWN_CLIP_ID"}
    if phase not in ("PREP", "ACTIVE", "RECOVERY", "CANCELLED"):
        return {"valid": False, "reason": "INVALID_PHASE"}

    offsets = dict(SKELETON_BASE_OFFSETS[skeleton_type])
    if blade_length_override is not None:
        if not math.isfinite(blade_length_override) or blade_length_override <= 0.0:
            return {"valid": False, "reason": "INVALID_BLADE_LENGTH"}
        offsets["WEAPON_TIP"] = (0.0, 0.0, float(blade_length_override))

    rots = joint_rotations or {}
    for jid, (dyaw, dpitch) in rots.items():
        if not (math.isfinite(dyaw) and math.isfinite(dpitch)):
            return {"valid": False, "reason": "NON_FINITE_TRANSFORM"}

    world_pos: Dict[str, Tuple[float, float, float]] = {}
    cum_rot: Dict[str, Tuple[float, float]] = {}
    topo_order = (
        "PELVIS",
        "TORSO",
        "HEAD",
        "LEFT_ARM",
        "RIGHT_ARM",
        "LEFT_LEG",
        "RIGHT_LEG",
        "LEFT_WRIST",
        "RIGHT_WRIST",
        "WEAPON_BASE",
        "WEAPON_TIP",
    )

    for jid in topo_order:
        parent = JOINT_PARENTS[jid]
        local_off = offsets[jid]
        dy, dp = rots.get(jid, (0.0, 0.0))
        if parent is None:
            cum_yaw, cum_pitch = dy, dp
            px, py, pz = world_origin
        else:
            pyaw, ppitch = cum_rot[parent]
            cum_yaw = pyaw + dy
            cum_pitch = ppitch + dp
            px, py, pz = world_pos[parent]
        rx, ry, rz = _rot_vec(local_off, cum_yaw, cum_pitch)
        world_pos[jid] = (round(px + rx, 6), round(py + ry, 6), round(pz + rz, 6))
        cum_rot[jid] = (cum_yaw, cum_pitch)

    blade_active = phase == "ACTIVE"
    return {
        "valid": True,
        "schemaVersion": schema_version,
        "skeletonType": skeleton_type,
        "clipId": clip_id,
        "phase": phase,
        "bladeActive": blade_active,
        "serverTick": server_tick,
        "units": "blocks",
        "coordSystem": "RIGHT_HANDED_Y_UP",
        "joints": {
            jid: {
                "parent": JOINT_PARENTS[jid],
                "localOffset": offsets[jid],
                "worldPos": world_pos[jid],
            }
            for jid in REQUIRED_JOINTS
        },
    }


# ---------------------------------------------------------------------------
# A2: Consecutive-Tick Swept Blade vs Body AABB & Intra-Tick Tau Oracle
# ---------------------------------------------------------------------------

def _point_in_aabb(pt: Tuple[float, float, float], bmin: Tuple[float, float, float], bmax: Tuple[float, float, float]) -> bool:
    return (
        bmin[0] <= pt[0] <= bmax[0]
        and bmin[1] <= pt[1] <= bmax[1]
        and bmin[2] <= pt[2] <= bmax[2]
    )


def _lerp3(a: Tuple[float, float, float], b: Tuple[float, float, float], t: float) -> Tuple[float, float, float]:
    return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t)


def sweep_blade_vs_aabb(
    *,
    base_prev: Tuple[float, float, float],
    tip_prev: Tuple[float, float, float],
    base_curr: Tuple[float, float, float],
    tip_curr: Tuple[float, float, float],
    target_min: Tuple[float, float, float],
    target_max: Tuple[float, float, float],
    phase: str = "ACTIVE",
    steps_tau: int = 20,
    steps_blade: int = 12,
) -> Dict[str, Any]:
    """Continuous [t-1, t] swept blade segment vs target AABB collision test."""
    if phase != "ACTIVE":
        return {"hit": False, "reason": "INACTIVE_PHASE", "tau": None, "hit_location": None}

    height = max(1e-6, target_max[1] - target_min[1])
    for i in range(steps_tau + 1):
        tau = i / steps_tau
        b = _lerp3(base_prev, base_curr, tau)
        t = _lerp3(tip_prev, tip_curr, tau)
        for j in range(steps_blade + 1):
            s = j / steps_blade
            pt = _lerp3(b, t, s)
            if _point_in_aabb(pt, target_min, target_max):
                ratio_y = (pt[1] - target_min[1]) / height
                return {
                    "hit": True,
                    "tau": round(tau, 4),
                    "point": tuple(round(c, 4) for c in pt),
                    "hit_ratio_y": round(ratio_y, 4),
                    "hit_location": resolve_hit_location(ratio_y),
                }
    return {"hit": False, "reason": "BLADE_MISS", "tau": None, "hit_location": None}


def resolve_sweep_dedup(
    events: List[Dict[str, Any]],
) -> List[Dict[str, Any]]:
    """Deduplicates body hits by (session, attackId, hitSeq, target) and clashes by (attackIdA, attackIdB, clashSeq)."""
    seen_body: Set[Tuple[Any, ...]] = set()
    seen_clash: Set[Tuple[Any, ...]] = set()
    accepted: List[Dict[str, Any]] = []
    for ev in events:
        kind = ev.get("kind", "BODY")
        if kind == "CLASH":
            key = tuple(sorted([ev["attackIdA"], ev["attackIdB"]])) + (ev.get("clashSeq", 1),)
            if key in seen_clash:
                continue
            seen_clash.add(key)
        else:
            key = (ev.get("session", "s1"), ev["attackId"], ev.get("hitSeq", 1), ev["target"])
            if key in seen_body:
                continue
            seen_body.add(key)
        accepted.append(ev)
    return accepted


# ---------------------------------------------------------------------------
# C2 / C3: Blade Clash, Graze, Equal Clash, Power Overwhelm & Deflect Oracle
# ---------------------------------------------------------------------------

def evaluate_clash_or_deflect(
    *,
    power_a: float,
    power_b: float,
    tau_blade: Optional[float],
    tau_body_a: Optional[float] = None,
    tau_body_b: Optional[float] = None,
    glancing: bool = False,
    deflect_back_ticks: Optional[int] = None,
    deflect_power_lowered: bool = False,
    parryable: bool = True,
    attack_b_is_fast_thrust: bool = False,
) -> Dict[str, Any]:
    """Authoritative blade-vs-blade / body-vs-body priority & deflect classifier."""
    # Check simultaneous mutual body hit before blade contact
    if tau_body_a is not None and tau_body_b is not None:
        if (tau_blade is None) or (tau_body_a < tau_blade and tau_body_b < tau_blade):
            return {"outcome": "MUTUAL_HIT", "pause_ticks": 0, "cross_counter_ticks": 0}

    # Check if body contact occurs strictly before blade contact
    if tau_body_a is not None and (tau_blade is None or tau_body_a < tau_blade):
        return {
            "outcome": "THRUST_BYPASSED_DEFLECT" if attack_b_is_fast_thrust else "BODY_HIT_BEFORE_BLADE",
            "pause_ticks": 0,
            "cross_counter_ticks": 0,
        }

    # Blade contact occurs first (or tie within overlap tolerance)
    if glancing:
        return {"outcome": "GRAZE", "pause_ticks": 0, "cross_counter_ticks": 0}

    if (
        parryable
        and deflect_power_lowered
        and deflect_back_ticks is not None
        and 0 <= deflect_back_ticks <= 3
    ):
        return {"outcome": "DEFLECT", "pause_ticks": 0, "cross_counter_ticks": 6}

    hi = max(float(power_a), float(power_b), 1e-6)
    diff_ratio = abs(float(power_a) - float(power_b)) / hi
    if diff_ratio <= 0.10 + 1e-9:
        return {"outcome": "EQUAL_CLASH", "pause_ticks": 2, "cross_counter_ticks": 0, "diff_ratio": round(diff_ratio, 6)}

    winner = "A" if power_a > power_b else "B"
    return {
        "outcome": "POWER_OVERWHELM",
        "winner": winner,
        "pause_ticks": 0,
        "mitigated_bleed_ratio": 0.35,
        "cross_counter_ticks": 0,
        "diff_ratio": round(diff_ratio, 6),
    }


def apply_cross_counter_and_vital(
    *,
    base_damage: float,
    cross_counter_remaining_ticks: int,
    counter_used: bool = False,
    retreating: bool = False,
    vital_hit: bool = False,
    counter_mult: float = 1.25,
    vital_mult: float = 1.20,
) -> Dict[str, Any]:
    active_cc = (cross_counter_remaining_ticks > 0) and (not counter_used) and (not retreating)
    mult = (counter_mult if active_cc else 1.0) * (vital_mult if vital_hit else 1.0)
    return {
        "damage": round2(base_damage * mult),
        "cross_counter_applied": active_cc,
        "vital_applied": vital_hit,
        "multiplier": round(mult, 6),
        "remaining_ticks_after": 0 if (active_cc or retreating) else max(0, cross_counter_remaining_ticks),
    }


# ---------------------------------------------------------------------------
# C4 / C5 / D4 Oracles
# ---------------------------------------------------------------------------

def step_stagger_meter(
    *,
    current_stagger: float,
    incoming_stagger: float = 0.0,
    str_stat: float = 10.0,
    vit_stat: float = 10.0,
    armor_grade: str = "NONE_SHIRT",
    idle_ticks: int = 0,
    threshold: float = 100.0,
) -> Dict[str, Any]:
    resist = (1.0 + max(0.0, str_stat - 10.0) * 0.02) * ARMOR_GRADE_AMP[armor_grade]
    added = max(0.0, incoming_stagger) / resist
    meter = float(current_stagger) + added
    if meter < threshold and idle_ticks > 0:
        decay_per_tick = 0.25 + max(0.0, vit_stat - 10.0) * 0.025
        meter = max(0.0, meter - decay_per_tick * idle_ticks)
    crit = meter >= threshold
    return {
        "stagger": round2(meter),
        "critically_staggered": crit,
        "resistance": round(resist, 4),
    }


def simulate_equal_stamina_dps(
    *,
    stamina_budget: float,
    str_stat: float,
    agi_stat: float,
    power_gear: int,
    speed_gear: int,
    target_defense: float,
    target_armor_grade: str,
    target_max_hp: float = 100.0,
) -> Dict[str, Any]:
    """Equal-stamina combat output benchmark vs soft vs armored targets."""
    if stamina_budget <= 0.0:
        return {"hits": 0, "total_hp_damage": 0.0, "total_defense_drained": 0.0}

    # Faster AGI/speed executes lower-stamina-per-swing light strikes; STR/power hits harder per swing
    swing_stam_cost = max(4.0, 10.0 + power_gear * 2.5 - max(0.0, agi_stat - 10.0) * 0.12)
    hits = int(stamina_budget // swing_stam_cost)
    if hits == 0:
        return {"hits": 0, "total_hp_damage": 0.0, "total_defense_drained": 0.0}

    # Soft target favors rapid AGI/speed strike cadence; armored shell penalizes low-STR/low-Power
    base_raw = 4.5 * str_melee_mult(str_stat) * (1.0 + 0.20 * power_gear) * (1.0 + 0.15 * speed_gear)
    if target_defense > 0.0:
        # Armored targets resist low-power strikes; STR + Power Gear increases shell penetration
        pen = 0.65 + 0.15 * power_gear + max(0.0, str_stat - 10.0) * 0.025
        raw_per_hit = base_raw * pen
    else:
        # Soft targets reward AGI agility/cadence
        raw_per_hit = base_raw * (1.0 + agi_move_bonus(agi_stat) + agi_evasion(agi_stat))

    cur_def = float(target_defense)
    cur_hp = float(target_max_hp)
    def_drained = 0.0
    hp_lost = 0.0
    for _ in range(hits):
        if cur_hp <= 0.0:
            break
        res = resolve_defense_hit(
            current_defense=cur_def,
            raw_damage=raw_per_hit,
            hit_location="TORSO",
            armor_grade=target_armor_grade,
        )
        def_drained += cur_def - res["remaining_defense"]
        cur_def = res["remaining_defense"]
        dmg_to_hp = min(cur_hp, res["overflow"])
        cur_hp -= dmg_to_hp
        hp_lost += dmg_to_hp

    return {
        "hits": hits,
        "total_hp_damage": round2(hp_lost),
        "total_defense_drained": round2(def_drained),
        "remaining_target_hp": round2(cur_hp),
    }


def route_damage_guarded(*, current_defense: float, raw_damage: float, hit_location: str = "TORSO", armor_grade: str = "NONE_SHIRT") -> Dict[str, Any]:
    """Single-path damage entry guard: rejects/clamps rawDamage <= 0 before UnifiedDefense."""
    if not math.isfinite(raw_damage) or raw_damage <= 0.0:
        return {
            "absorbed": 0.0,
            "overflow": 0.0,
            "remaining_defense": round2(max(0.0, current_defense)),
            "exhausted": current_defense <= 0.001,
            "vanilla_armor": 0.0,
            "vanilla_toughness": 0.0,
            "rejected_non_positive": True,
        }
    return resolve_defense_hit(
        current_defense=current_defense,
        raw_damage=raw_damage,
        hit_location=hit_location,
        armor_grade=armor_grade,
    )


def compute_auto_dodge_departure_tick(
    *,
    prep_ticks: int,
    distance_to_exit_blocks: float,
    agi_stat: float,
) -> Dict[str, Any]:
    """Calculates physical AGI-scaled auto-dodge departure tick within prep window."""
    blocks_per_tick = 0.22 * (1.0 + agi_move_bonus(agi_stat))
    ticks_needed = math.ceil(max(0.0, distance_to_exit_blocks) / blocks_per_tick)
    depart_tick = max(0, prep_ticks - ticks_needed)
    slack = prep_ticks - (depart_tick + ticks_needed)
    narrow_counter = ticks_needed <= prep_ticks and slack <= 1
    return {
        "departure_tick": depart_tick,
        "ticks_needed": ticks_needed,
        "can_escape": ticks_needed <= prep_ticks,
        "opens_cross_counter": narrow_counter,
    }


def make_tc(
    test_id: str,
    tier: Tier,
    feature_ids: Tuple[str, ...],
    title: str,
    spec_ref: str,
    fn: Callable[[CombatV1Adapter], TestResult],
    *,
    tags: Tuple[str, ...] = (),
    negative: bool = False,
) -> TestCase:
    return TestCase(
        test_id=test_id,
        tier=tier,
        feature_ids=feature_ids,
        title=title,
        spec_ref=spec_ref,
        run=fn,
        tags=tags,
        negative=negative,
    )
