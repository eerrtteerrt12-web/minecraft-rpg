# -*- coding: utf-8 -*-
"""
Pure-Python Minecraft 1.21.8 (Protocol 772) transport, zlib compression,
CombatPacketCodec (0x01..0x06 / 0x81..0x8C), and CombatV1PlaySession client.
"""

from __future__ import annotations

import collections
import hashlib
import io
import json
import socket
import struct
import threading
import time
import uuid
import zlib
from dataclasses import dataclass
from typing import Any, Deque, Dict, List, Optional, Tuple

PROTOCOL_772 = 772
COMBAT_CHANNEL = "isekai:combat_v1"
COMBAT_SCHEMA_VERSION = 1

# Verified Play-state packet IDs from Paper 1.21.8-60 GameProtocols
PLAY_S2C_CUSTOM_PAYLOAD = 0x18
PLAY_S2C_DISCONNECT = 0x1C
PLAY_S2C_KEEP_ALIVE = 0x26
PLAY_C2S_CUSTOM_PAYLOAD = 0x15
PLAY_C2S_KEEP_ALIVE = 0x1B

# isekai:combat_v1 C2S packet types
PKT_C2S_HANDSHAKE = 0x01
PKT_C2S_CLOCK_PING = 0x02
PKT_C2S_INPUT_FRAME = 0x03
PKT_C2S_LOCKON_QUERY = 0x04
PKT_C2S_V1_TOOL_ACTION = 0x05
PKT_C2S_V1_REQUEST_STATE = 0x06

# isekai:combat_v1 S2C packet types
PKT_S2C_HANDSHAKE_ACK = 0x81
PKT_S2C_CLOCK_PONG = 0x82
PKT_S2C_COMBAT_SNAPSHOT = 0x83
PKT_S2C_POSE_STREAM = 0x84
PKT_S2C_DEBUG_BLADE_STATE = 0x85
PKT_S2C_TELEGRAPH_EVENT = 0x86
PKT_S2C_PVP_INSIGHT_SNAPSHOT = 0x87
PKT_S2C_COMBAT_VFX_EVENT = 0x88
PKT_S2C_LOCKON_RESULT = 0x89
PKT_S2C_V1_TOOL_ACK = 0x8A
PKT_S2C_V1_TRIAL_STATE = 0x8B
PKT_S2C_V1_JUDGMENT_LOG_BATCH = 0x8C

# S2cCombatSnapshot.flags
SNAP_FLAG_SWING_ACTIVE = 0x01
SNAP_FLAG_COMBAT_DRAWN = 0x02
SNAP_FLAG_DRAWING = 0x04
SNAP_FLAG_SHEATHING = 0x08
SNAP_FLAG_CRITICAL_STAGGER = 0x10
SNAP_FLAG_LOCKED_ON = 0x20
SNAP_FLAG_SKILL_WINDOW_OPEN = 0x40
SNAP_FLAG_ZERO_STAMINA_LOCK = 0x80

ACTION_MAP: Dict[str, int] = {
    "NONE": 0,
    "SLASH": 1,
    "THRUST": 2,
    "SKILL": 3,
    "DEFLECT_BACK": 4,
    "TEST_PELVIS_ROT": 5,
    "TEST_WRIST_ROT": 6,
    "ROLL": 7,
    "TOGGLE_COMBAT": 8,
}

DASH_DIR_MAP: Dict[str, int] = {
    "NONE": 0,
    "FORWARD": 1,
    "BACK": 2,
    "LEFT": 3,
    "RIGHT": 4,
    "FWD_LEFT": 5,
    "FWD_RIGHT": 6,
    "BACK_LEFT": 7,
    "BACK_RIGHT": 8,
}

GESTURE_MAP: Dict[str, int] = {
    "NONE": 0,
    "LEFT": 1,
    "RIGHT": 2,
    "DEFAULT": 3,
}

IN_FLAG_DRAW_TOGGLE = 0x01
IN_FLAG_SHEATHE = 0x02
IN_FLAG_LOCKON_SKILL = 0x04
IN_FLAG_DASH = 0x08
IN_FLAG_ROLL = 0x10
IN_FLAG_JUMP = 0x20
IN_FLAG_BACK_INPUT = 0x40
IN_FLAG_DRAW = 0x80


def _u64_to_i64(val: int) -> int:
    val &= 0xFFFFFFFFFFFFFFFF
    return val - 0x10000000000000000 if val >= 0x8000000000000000 else val


def _fnv_int(h: int, value: int) -> int:
    u = value & 0xFFFFFFFF
    for shift in (24, 16, 8, 0):
        h = (h ^ ((u >> shift) & 0xFF)) & 0xFFFFFFFFFFFFFFFF
        h = (h * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h


def _fnv_bytes(h: int, raw: bytes) -> int:
    for b in raw:
        h = (h ^ (b & 0xFF)) & 0xFFFFFFFFFFFFFFFF
        h = (h * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h


def compute_joint_layout_hash() -> int:
    """Replicates Java JointMotionSchema.JOINT_LAYOUT_HASH bit-for-bit."""
    joints = (
        ("PELVIS", -1),
        ("TORSO", 0),
        ("HEAD", 1),
        ("LEFT_ARM", 1),
        ("RIGHT_ARM", 1),
        ("LEFT_WRIST", 3),
        ("RIGHT_WRIST", 4),
        ("WEAPON_BASE", 6),
        ("WEAPON_TIP", 7),
        ("LEFT_LEG", 0),
        ("RIGHT_LEG", 0),
    )
    humanoid = (
        (0.0, 0.90, 0.0),
        (0.0, 0.50, 0.0),
        (0.0, 0.35, 0.0),
        (0.32, 0.0, 0.0),
        (-0.32, 0.0, 0.0),
        (0.0, -0.55, 0.0),
        (0.0, -0.55, 0.0),
        (0.0, -0.06, 0.14),
        (0.0, 0.0, 1.05),
        (0.12, -0.85, 0.0),
        (-0.12, -0.85, 0.0),
    )
    golem = (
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
    skeletons = (
        ("PLAYER", humanoid),
        ("HUMANOID_OPPONENT", humanoid),
        ("HAMLET_IRON_GOLEM", golem),
    )
    h = 0xCBF29CE484222325
    h = _fnv_int(h, COMBAT_SCHEMA_VERSION)
    h = _fnv_int(h, len(joints))
    for name, parent_idx in joints:
        h = _fnv_bytes(h, name.encode("utf-8"))
        h = _fnv_int(h, parent_idx)
    for sk_name, offsets in skeletons:
        h = _fnv_bytes(h, sk_name.encode("utf-8"))
        for x, y, z in offsets:
            for comp in (x, y, z):
                bits = struct.unpack(">i", struct.pack(">f", comp))[0]
                h = _fnv_int(h, bits)
    return _u64_to_i64(h)


JOINT_LAYOUT_HASH = compute_joint_layout_hash()


def encode_varint(value: int) -> bytes:
    out = bytearray()
    v = int(value) & 0xFFFFFFFF
    while True:
        b = v & 0x7F
        v >>= 7
        if v:
            out.append(b | 0x80)
        else:
            out.append(b)
            break
    return bytes(out)


def decode_varint(stream: io.BytesIO) -> int:
    num = 0
    for i in range(5):
        raw = stream.read(1)
        if not raw:
            raise EOFError("EOF while decoding VarInt")
        val = raw[0]
        num |= (val & 0x7F) << (7 * i)
        if not (val & 0x80):
            return num
    raise ValueError("VarInt exceeds 5 bytes")


def encode_mc_string(text: str) -> bytes:
    raw = text.encode("utf-8")
    return encode_varint(len(raw)) + raw


def decode_mc_string(stream: io.BytesIO) -> str:
    length = decode_varint(stream)
    raw = stream.read(length)
    if len(raw) != length:
        raise EOFError("EOF while decoding MC string")
    return raw.decode("utf-8", errors="replace")


def offline_uuid(username: str) -> uuid.UUID:
    digest = hashlib.md5(("OfflinePlayer:" + username).encode("utf-8")).digest()
    return uuid.UUID(bytes=digest, version=3)


def pack_packet(packet_id: int, payload: bytes = b"") -> bytes:
    body = encode_varint(packet_id) + payload
    return encode_varint(len(body)) + body


def pack_packet_comp(packet_id: int, payload: bytes = b"", compression_threshold: int = -1) -> bytes:
    if compression_threshold < 0:
        return pack_packet(packet_id, payload)
    uncompressed = encode_varint(packet_id) + payload
    if len(uncompressed) >= compression_threshold:
        compressed = zlib.compress(uncompressed)
        frame = encode_varint(len(uncompressed)) + compressed
    else:
        frame = encode_varint(0) + uncompressed
    return encode_varint(len(frame)) + frame


def unpack_packet(raw_frame: bytes) -> Tuple[int, bytes]:
    buf = io.BytesIO(raw_frame)
    total_len = decode_varint(buf)
    frame = buf.read(total_len)
    if len(frame) != total_len:
        raise EOFError("Truncated MC frame")
    inner = io.BytesIO(frame)
    pid = decode_varint(inner)
    return pid, inner.read()


def _recv_exact(sock: socket.socket, n: int) -> bytes:
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise EOFError("Socket closed by peer")
        buf.extend(chunk)
    return bytes(buf)


def _read_varint_sock(sock: socket.socket) -> int:
    num = 0
    for i in range(5):
        b = sock.recv(1)
        if not b:
            raise EOFError("Socket closed while reading VarInt")
        val = b[0]
        num |= (val & 0x7F) << (7 * i)
        if not (val & 0x80):
            return num
    raise ValueError("VarInt exceeds 5 bytes")


def _recv_packet_sock(sock: socket.socket, compression_threshold: int = -1) -> Tuple[int, bytes]:
    length = _read_varint_sock(sock)
    if length <= 0 or length > 2 ** 22:
        raise ValueError(f"Invalid packet length: {length}")
    raw = _recv_exact(sock, length)
    buf = io.BytesIO(raw)
    if compression_threshold >= 0:
        data_len = decode_varint(buf)
        rem = buf.read()
        if data_len == 0:
            inner = io.BytesIO(rem)
        else:
            decompressed = zlib.decompress(rem)
            if len(decompressed) != data_len:
                raise ValueError(f"Decompressed size mismatch: {len(decompressed)} != {data_len}")
            inner = io.BytesIO(decompressed)
        pid = decode_varint(inner)
        return pid, inner.read()
    pid = decode_varint(buf)
    return pid, buf.read()


# ---------------------------------------------------------------------------
# CombatPacketCodec (big-endian ByteBuffer parity with Java CombatPacketCodec)
# ---------------------------------------------------------------------------

def _pack_utf8_be(text: Optional[str]) -> bytes:
    raw = (text or "").encode("utf-8")
    if len(raw) > 65535:
        raise ValueError(f"UTF8 string too long: {len(raw)}")
    return struct.pack(">H", len(raw)) + raw


def _unpack_utf8_be(buf: io.BytesIO) -> str:
    raw_len = buf.read(2)
    if len(raw_len) < 2:
        raise EOFError("EOF reading UTF8 length")
    length = struct.unpack(">H", raw_len)[0]
    raw = buf.read(length)
    if len(raw) < length:
        raise EOFError(f"EOF reading UTF8 body ({len(raw)} < {length})")
    return raw.decode("utf-8", errors="replace")


def _pack_uuid(uid: Optional[uuid.UUID]) -> bytes:
    if uid is None:
        return struct.pack(">qq", 0, 0)
    val = uid.int
    msb = _u64_to_i64(val >> 64)
    lsb = _u64_to_i64(val & 0xFFFFFFFFFFFFFFFF)
    return struct.pack(">qq", msb, lsb)


def _unpack_uuid_nullable(buf: io.BytesIO) -> Optional[str]:
    raw = buf.read(16)
    if len(raw) < 16:
        raise EOFError("EOF reading UUID")
    msb, lsb = struct.unpack(">qq", raw)
    if msb == 0 and lsb == 0:
        return None
    u_int = ((msb & 0xFFFFFFFFFFFFFFFF) << 64) | (lsb & 0xFFFFFFFFFFFFFFFF)
    return str(uuid.UUID(int=u_int))


def encode_c2s_handshake(
    *,
    schema_version: int = COMBAT_SCHEMA_VERSION,
    client_mod_version: str = "e2e-v1-combat-0.1.0",
    joint_layout_hash: int = JOINT_LAYOUT_HASH,
) -> bytes:
    return (
        struct.pack(">Bi", PKT_C2S_HANDSHAKE, int(schema_version))
        + _pack_utf8_be(client_mod_version)
        + struct.pack(">q", int(joint_layout_hash))
    )


def encode_c2s_clock_ping(
    *,
    schema_version: int = COMBAT_SCHEMA_VERSION,
    ping_seq: int = 1,
    client_mono_nanos: Optional[int] = None,
    client_tick: int = 0,
) -> bytes:
    mono = time.monotonic_ns() if client_mono_nanos is None else int(client_mono_nanos)
    return struct.pack(">Bi", PKT_C2S_CLOCK_PING, int(schema_version)) + struct.pack(
        ">iqq", int(ping_seq), mono, int(client_tick)
    )


def encode_c2s_input_frame(
    *,
    schema_version: int = COMBAT_SCHEMA_VERSION,
    seq: int = 1,
    client_tick: int = 1,
    est_server_tick: int = 1,
    episode_gen_id: int = 1,
    move_mask: int = 0,
    dash_dir: int = 0,
    jump_hold_ticks: int = 0,
    speed_gear_cmd: int = -1,
    power_gear_cmd: int = -1,
    attack_action: int = 0,
    mouse_delta_yaw: float = 0.0,
    mouse_delta_pitch: float = 0.0,
    skill_gesture_dir: int = 0,
    flags: int = 0,
    rebound_meta: int = 0,
) -> bytes:
    return struct.pack(">Bi", PKT_C2S_INPUT_FRAME, int(schema_version)) + struct.pack(
        ">iqqqBBBbbBffBBH",
        int(seq),
        int(client_tick),
        int(est_server_tick),
        int(episode_gen_id),
        int(move_mask) & 0xFF,
        int(dash_dir) & 0xFF,
        int(jump_hold_ticks) & 0xFF,
        int(speed_gear_cmd),
        int(power_gear_cmd),
        int(attack_action) & 0xFF,
        float(mouse_delta_yaw),
        float(mouse_delta_pitch),
        int(skill_gesture_dir) & 0xFF,
        int(flags) & 0xFF,
        int(rebound_meta) & 0xFFFF,
    )


def encode_c2s_lockon_query(
    *,
    schema_version: int = COMBAT_SCHEMA_VERSION,
    query_seq: int = 1,
    episode_gen_id: int = 1,
    target_uuid: Optional[uuid.UUID] = None,
    look_yaw: float = 0.0,
    look_pitch: float = 0.0,
    max_range: float = 16.0,
) -> bytes:
    return (
        struct.pack(">Bi", PKT_C2S_LOCKON_QUERY, int(schema_version))
        + struct.pack(">iq", int(query_seq), int(episode_gen_id))
        + _pack_uuid(target_uuid)
        + struct.pack(">fff", float(look_yaw), float(look_pitch), float(max_range))
    )


def encode_c2s_v1_tool_action(
    *,
    schema_version: int = COMBAT_SCHEMA_VERSION,
    request_id: int = 1,
    action_id: str,
    target_id: Optional[uuid.UUID] = None,
    key: str = "",
    numeric_value: float = 0.0,
    string_value: str = "",
    bool_value: bool = False,
) -> bytes:
    return (
        struct.pack(">Bi", PKT_C2S_V1_TOOL_ACTION, int(schema_version))
        + struct.pack(">q", int(request_id))
        + _pack_utf8_be(action_id)
        + _pack_uuid(target_id)
        + _pack_utf8_be(key)
        + struct.pack(">d", float(numeric_value))
        + _pack_utf8_be(string_value)
        + bytes([1 if bool_value else 0])
    )


def encode_c2s_v1_request_state(
    *,
    schema_version: int = COMBAT_SCHEMA_VERSION,
    since_log_seq: int = 0,
    max_log_entries: int = 32,
    target_id: Optional[uuid.UUID] = None,
) -> bytes:
    return (
        struct.pack(">Bi", PKT_C2S_V1_REQUEST_STATE, int(schema_version))
        + struct.pack(">qi", int(since_log_seq), int(max_log_entries))
        + _pack_uuid(target_id)
    )


def _read_exact(buf: io.BytesIO, n: int) -> bytes:
    raw = buf.read(n)
    if len(raw) < n:
        raise EOFError(f"Short S2C read: {len(raw)} < {n}")
    return raw


def _read_fixed_doubles(buf: io.BytesIO, count: int) -> List[float]:
    raw = _read_exact(buf, 8 * count)
    return list(struct.unpack(">" + "d" * count, raw))


def decode_s2c_packet(raw: bytes) -> Tuple[int, Dict[str, Any]]:
    if len(raw) < 5:
        raise ValueError(f"Packet too short: {len(raw)}")
    buf = io.BytesIO(raw)
    ptype, schema_version = struct.unpack(">Bi", _read_exact(buf, 5))
    body = _decode_s2c_body(ptype, schema_version, buf)
    unread = len(raw) - buf.tell()
    if unread != 0:
        raise ValueError(f"Trailing bytes ({unread}) in S2C packet 0x{ptype:02X}")
    return ptype, body


def _decode_s2c_body(ptype: int, schema_version: int, buf: io.BytesIO) -> Dict[str, Any]:
    if ptype == PKT_S2C_HANDSHAKE_ACK:
        accepted = _read_exact(buf, 1)[0] != 0
        srv_hash, tick_rate = struct.unpack(">qB", _read_exact(buf, 9))
        reason = _unpack_utf8_be(buf)
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "accepted": accepted,
            "serverLayoutHash": srv_hash,
            "serverTickRate": tick_rate,
            "rejectReason": reason,
        }

    if ptype == PKT_S2C_CLOCK_PONG:
        ping_seq, c_mono, s_tick, s_mono = struct.unpack(">iqqq", _read_exact(buf, 28))
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "pingSeq": ping_seq,
            "clientMonoNanos": c_mono,
            "serverTick": s_tick,
            "serverMonoNanos": s_mono,
        }

    if ptype == PKT_S2C_COMBAT_SNAPSHOT:
        vals = struct.unpack(">qiqBffBBbbBffffffff", _read_exact(buf, 66))
        flags = vals[3]
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "serverTick": vals[0],
            "lastSeq": vals[1],
            "episodeGenId": vals[2],
            "flags": flags,
            "swingActive": bool(flags & SNAP_FLAG_SWING_ACTIVE),
            "weaponDrawn": bool(flags & SNAP_FLAG_COMBAT_DRAWN),
            "inCombat": bool(flags & (SNAP_FLAG_COMBAT_DRAWN | SNAP_FLAG_SWING_ACTIVE)),
            "drawing": bool(flags & SNAP_FLAG_DRAWING),
            "sheathing": bool(flags & SNAP_FLAG_SHEATHING),
            "criticallyStaggered": bool(flags & SNAP_FLAG_CRITICAL_STAGGER),
            "lockedOn": bool(flags & SNAP_FLAG_LOCKED_ON),
            "skillWindowOpen": bool(flags & SNAP_FLAG_SKILL_WINDOW_OPEN),
            "zeroStaminaLock": bool(flags & SNAP_FLAG_ZERO_STAMINA_LOCK),
            "stamina": round(float(vals[4]), 4),
            "maxStamina": round(float(vals[5]), 4),
            "speedGear": vals[6],
            "powerGear": vals[7],
            "bufferedSpeedGear": None if vals[8] < 0 else vals[8],
            "bufferedPowerGear": None if vals[9] < 0 else vals[9],
            "bufferRemainingTicks": vals[10],
            "defense": round(float(vals[11]), 4),
            "maxDefense": round(float(vals[12]), 4),
            "defenseExhausted": vals[11] <= 0.001,
            "hp": round(float(vals[13]), 4),
            "maxHp": round(float(vals[14]), 4),
            "stagger": round(float(vals[15]), 4),
            "staggerThreshold": round(float(vals[16]), 4),
            "engagementAgi": None if vals[17] < 0 else round(float(vals[17]), 4),
            "controlEffective": round(float(vals[18]), 4),
        }

    if ptype == PKT_S2C_POSE_STREAM:
        srv_tick, count = struct.unpack(">qB", _read_exact(buf, 9))
        entries = []
        for _ in range(count):
            ent_uuid = _unpack_uuid_nullable(buf)
            skel = _read_exact(buf, 1)[0]
            clip_id = _unpack_utf8_be(buf)
            clip_tick, phase = struct.unpack(">fB", _read_exact(buf, 5))
            wx, wy, wz = struct.unpack(">ddd", _read_exact(buf, 24))
            yaw, pitch, cyaw, cpitch, flags, vmask = struct.unpack(">ffffBB", _read_exact(buf, 18))
            wqx, wqy, wqz, wqw, pqx, pqy, pqz, pqw = struct.unpack(">ffffffff", _read_exact(buf, 32))
            entries.append(
                {
                    "entityUuid": ent_uuid,
                    "skeletonType": skel,
                    "clipId": clip_id,
                    "clipTick": clip_tick,
                    "phase": phase,
                    "wx": wx,
                    "wy": wy,
                    "wz": wz,
                    "yaw": yaw,
                    "pitch": pitch,
                    "curveYaw": cyaw,
                    "curvePitch": cpitch,
                    "flags": flags,
                    "vitalMask": vmask,
                    "wristQuat": (wqx, wqy, wqz, wqw),
                    "pelvisQuat": (pqx, pqy, pqz, pqw),
                }
            )
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "serverTick": srv_tick,
            "entries": entries,
        }

    if ptype == PKT_S2C_DEBUG_BLADE_STATE:
        srv_tick, atk_id, hit_seq = struct.unpack(">qqh", _read_exact(buf, 18))
        tgt_uuid = _unpack_uuid_nullable(buf)
        floats = struct.unpack(">fffffffffBfffqB", _read_exact(buf, 58))
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "serverTick": srv_tick,
            "attackId": atk_id,
            "hitSeq": hit_seq,
            "targetUuid": tgt_uuid,
            "base": floats[0:3],
            "tip": floats[3:6],
            "prevTip": floats[6:9],
            "contactOccurred": floats[9] != 0,
            "contact": floats[10:13],
            "confirmedAtTick": floats[13],
            "rejectedReason": floats[14],
        }

    if ptype == PKT_S2C_TELEGRAPH_EVENT:
        tel_id, ep_gen = struct.unpack(">qq", _read_exact(buf, 16))
        pat_id = _unpack_utf8_be(buf)
        shape_type = _read_exact(buf, 1)[0]
        ox, oy, oz, fyaw, reach, width, arc = struct.unpack(">fffffff", _read_exact(buf, 28))
        prep_start, obs_vis, active_tick, total_prep, parry_lvl, parry_req, parryable, vmask, cancelled = struct.unpack(
            ">qqqHBbBBB", _read_exact(buf, 31)
        )
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "telegraphId": tel_id,
            "episodeGenId": ep_gen,
            "patternId": pat_id,
            "shapeType": shape_type,
            "origin": (ox, oy, oz),
            "facingYaw": fyaw,
            "reach": reach,
            "width": width,
            "arcDeg": arc,
            "prepStartTick": prep_start,
            "observerVisibleStartTick": obs_vis,
            "activeTick": active_tick,
            "totalPrepTicks": total_prep,
            "parryInfoLevel": parry_lvl,
            "parryTierRequired": parry_req,
            "parryable": parryable != 0,
            "vitalMask": vmask,
            "cancelled": cancelled != 0,
        }

    if ptype == PKT_S2C_PVP_INSIGHT_SNAPSHOT:
        srv_tick, ep_gen = struct.unpack(">qq", _read_exact(buf, 16))
        tgt_uuid = _unpack_uuid_nullable(buf)
        stage, hp_ratio, hp_band, agi_grade, str_grade = struct.unpack(">BfBhh", _read_exact(buf, 10))
        prep_skill = _unpack_utf8_be(buf)
        cid, cstate, cx, cy, cz, crad = struct.unpack(">qBffff", _read_exact(buf, 25))
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "serverTick": srv_tick,
            "episodeGenId": ep_gen,
            "targetUuid": tgt_uuid,
            "insightStage": stage,
            "hpRatio": hp_ratio,
            "hpBand": hp_band,
            "agiGrade": agi_grade,
            "strGrade": str_grade,
            "preparingSkillId": prep_skill,
            "circleId": cid,
            "circleState": cstate,
            "circleCenter": (cx, cy, cz),
            "circleRadius": crad,
        }

    if ptype == PKT_S2C_COMBAT_VFX_EVENT:
        srv_tick, ep_gen, ev_type = struct.unpack(">qqB", _read_exact(buf, 17))
        px, py, pz, dx, dy, dz, intensity, hitstop = struct.unpack(">fffffffh", _read_exact(buf, 30))
        tgt_uuid = _unpack_uuid_nullable(buf)
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "serverTick": srv_tick,
            "episodeGenId": ep_gen,
            "eventType": ev_type,
            "pos": (px, py, pz),
            "dir": (dx, dy, dz),
            "intensity": intensity,
            "hitstopTicks": hitstop,
            "targetUuid": tgt_uuid,
        }

    if ptype == PKT_S2C_LOCKON_RESULT:
        qseq, ep_gen = struct.unpack(">iq", _read_exact(buf, 12))
        tgt_uuid = _unpack_uuid_nullable(buf)
        accepted, ret_ticks, tx, ty, tz, rej = struct.unpack(">BHfffB", _read_exact(buf, 16))
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "querySeq": qseq,
            "episodeGenId": ep_gen,
            "targetUuid": tgt_uuid,
            "accepted": accepted != 0,
            "cameraReturnTicks": ret_ticks,
            "targetPos": (tx, ty, tz),
            "rejectReason": rej,
        }

    if ptype == PKT_S2C_V1_TOOL_ACK:
        req_id, ep_gen, ok_b = struct.unpack(">qqB", _read_exact(buf, 17))
        err_code = _unpack_utf8_be(buf)
        detail = _unpack_utf8_be(buf)
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "requestId": req_id,
            "episodeGenId": ep_gen,
            "ok": ok_b != 0,
            "errorCode": err_code,
            "detail": detail,
        }

    if ptype == PKT_S2C_V1_TRIAL_STATE:
        ep_gen, tools_en, auth_b = struct.unpack(">qBB", _read_exact(buf, 10))
        active_mode = _unpack_utf8_be(buf)
        job_class = _unpack_utf8_be(buf)
        level, xp, xp_next = struct.unpack(">iqq", _read_exact(buf, 20))
        preset_id = _unpack_utf8_be(buf)
        tgt_hum = _unpack_uuid_nullable(buf)
        hum_count, golem_alive = struct.unpack(">iB", _read_exact(buf, 5))
        self_raw = _read_fixed_doubles(buf, 8)
        self_eff = _read_fixed_doubles(buf, 8)
        self_eng_agi, self_der_ctrl, self_eff_ctrl = struct.unpack(">ddd", _read_exact(buf, 24))
        ctrl_ovr, chog_unl, chog_thr = struct.unpack(">BBd", _read_exact(buf, 10))
        hum_stats = _read_fixed_doubles(buf, 8)
        hum_eng_agi, hum_ctrl = struct.unpack(">dd", _read_exact(buf, 16))
        g_pat = _unpack_utf8_be(buf)
        g_heavy, g_pwr, g_weap, g_dodge, g_auto, g_ext = struct.unpack(">iiBBBB", _read_exact(buf, 12))
        g_bias = _unpack_utf8_be(buf)
        g_max_def, g_hard, g_stag_thr, g_stag_res, g_vmask = struct.unpack(">ddddi", _read_exact(buf, 36))
        g_stats = _read_fixed_doubles(buf, 7)
        cid, cstate = struct.unpack(">ii", _read_exact(buf, 8))
        status_detail = _unpack_utf8_be(buf)
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "episodeGenId": ep_gen,
            "v1ToolsEnabled": tools_en != 0,
            "authorized": auth_b != 0,
            "activeMode": active_mode,
            "jobClassId": job_class,
            "level": level,
            "xp": xp,
            "xpForNext": xp_next,
            "activePresetId": preset_id,
            "targetHumanoidId": tgt_hum,
            "activeHumanoidCount": hum_count,
            "golemAlive": golem_alive != 0,
            "selfRawStats": self_raw,
            "selfEffStats": self_eff,
            "selfEngagementAgi": self_eng_agi,
            "selfDerivedControl": self_der_ctrl,
            "selfEffControl": self_eff_ctrl,
            "selfControlOverridden": ctrl_ovr != 0,
            "chogosokUnlocked": chog_unl != 0,
            "chogosokThreshold": chog_thr,
            "humanoidStats": hum_stats,
            "humanoidEngagementAgi": hum_eng_agi,
            "humanoidControl": hum_ctrl,
            "golemLockedPatternId": g_pat,
            "golemHeavyParryOverride": g_heavy,
            "golemPowerGearOverride": g_pwr,
            "golemWeaponed": g_weap != 0,
            "golemBaseDodgeAi": g_dodge != 0,
            "golemAutoAttack": g_auto != 0,
            "golemExtendedBounds": g_ext != 0,
            "golemEvadeBias": g_bias,
            "golemMaxDefense": g_max_def,
            "golemShellHardness": g_hard,
            "golemStaggerThreshold": g_stag_thr,
            "golemStaggerResistance": g_stag_res,
            "golemExposedVitalMask": g_vmask,
            "golemStats": g_stats,
            "circleId": cid,
            "circleState": cstate,
            "statusDetail": status_detail,
        }

    if ptype == PKT_S2C_V1_JUDGMENT_LOG_BATCH:
        ep_gen, cleared, total_cnt, count = struct.unpack(">qBiB", _read_exact(buf, 14))
        entries = []
        for _ in range(count):
            entry_id, e_ep = struct.unpack(">qq", _read_exact(buf, 16))
            preset_id = _unpack_utf8_be(buf)
            srv_tick = struct.unpack(">q", _read_exact(buf, 8))[0]
            ev_kind = _unpack_utf8_be(buf)
            actor_id = _unpack_uuid_nullable(buf)
            target_id = _unpack_uuid_nullable(buf)
            in_phase = _unpack_utf8_be(buf)
            hit_loc = _unpack_utf8_be(buf)
            vital_hit = _read_exact(buf, 1)[0] != 0
            clash_type = _unpack_utf8_be(buf)
            cc_used = _read_exact(buf, 1)[0] != 0
            def_pre, def_post, hp_pre, hp_post = struct.unpack(">dddd", _read_exact(buf, 32))
            stag_can = _read_exact(buf, 1)[0] != 0
            dodge_res = _unpack_utf8_be(buf)
            cid, cstate, a_agi, a_ctrl = struct.unpack(">qidd", _read_exact(buf, 28))
            detail = _unpack_utf8_be(buf)
            entries.append(
                {
                    "entryId": entry_id,
                    "episodeGenId": e_ep,
                    "presetId": preset_id,
                    "serverTick": srv_tick,
                    "eventKind": ev_kind,
                    "actorId": actor_id,
                    "targetId": target_id,
                    "inputPhase": in_phase,
                    "hitLocation": hit_loc,
                    "vitalHit": vital_hit,
                    "clashType": clash_type,
                    "crossCounterUsed": cc_used,
                    "defensePre": def_pre,
                    "defensePost": def_post,
                    "hpPre": hp_pre,
                    "hpPost": hp_post,
                    "staggerCancelled": stag_can,
                    "dodgeResult": dodge_res,
                    "circleId": cid,
                    "circleState": cstate,
                    "actorEffAgi": a_agi,
                    "actorEffCtrl": a_ctrl,
                    "detail": detail,
                }
            )
        return {
            "packetType": ptype,
            "schemaVersion": schema_version,
            "episodeGenId": ep_gen,
            "cleared": cleared != 0,
            "totalServerCount": total_cnt,
            "entries": entries,
        }

    raise ValueError(f"Unknown S2C packetType: 0x{ptype:02X}")


# ---------------------------------------------------------------------------
# Probe & Full Play-State Session
# ---------------------------------------------------------------------------

@dataclass(frozen=True)
class ProbeOutcome:
    reachable: bool
    protocol_ok: bool
    online_mode_blocked: bool
    combat_channel_registered: bool
    registered_channels: Tuple[str, ...]
    version_name: str
    protocol: Optional[int]
    detail: str
    raw_status: Optional[Dict[str, Any]] = None


def ping_status_772(host: str, port: int, timeout: float = 3.0) -> Tuple[bool, Dict[str, Any], str]:
    """Perform a genuine TCP Protocol 772 Server List Ping."""
    try:
        with socket.create_connection((host, port), timeout=timeout) as sock:
            sock.settimeout(timeout)
            handshake = (
                encode_varint(PROTOCOL_772)
                + encode_mc_string(host)
                + struct.pack(">H", int(port))
                + encode_varint(1)
            )
            sock.sendall(pack_packet(0x00, handshake))
            sock.sendall(pack_packet(0x00, b""))
            pid, body = _recv_packet_sock(sock)
            if pid != 0x00:
                return False, {}, f"Unexpected status packet id {hex(pid)}"
            stream = io.BytesIO(body)
            status_json = json.loads(decode_mc_string(stream))
            return True, status_json, "OK"
    except Exception as exc:
        return False, {}, f"{type(exc).__name__}: {exc}"


def _perform_login_and_config(
    sock: socket.socket,
    host: str,
    port: int,
    username: str,
) -> Tuple[Optional[ProbeOutcome], int, List[str]]:
    """Shared Protocol 772 Login + Set Compression (0x03) + Configuration flow."""
    handshake = (
        encode_varint(PROTOCOL_772)
        + encode_mc_string(host)
        + struct.pack(">H", int(port))
        + encode_varint(2)
    )
    sock.sendall(pack_packet(0x00, handshake))
    sock.sendall(pack_packet(0x00, encode_mc_string(username) + offline_uuid(username).bytes))

    comp_threshold = -1
    for _ in range(8):
        pid, payload = _recv_packet_sock(sock, comp_threshold)
        if pid == 0x01:
            return (
                ProbeOutcome(
                    reachable=True,
                    protocol_ok=True,
                    online_mode_blocked=True,
                    combat_channel_registered=False,
                    registered_channels=(),
                    version_name="",
                    protocol=PROTOCOL_772,
                    detail="Server enforces online-mode=true (received 0x01 Encryption Request); offline QA requires QA offline-mode config",
                    raw_status=None,
                ),
                comp_threshold,
                [],
            )
        if pid == 0x03:
            comp_threshold = decode_varint(io.BytesIO(payload))
            continue
        if pid == 0x00:
            reason = decode_mc_string(io.BytesIO(payload))
            raise RuntimeError(f"Login disconnected by server: {reason}")
        if pid == 0x02:
            break
        raise RuntimeError(f"Unexpected login response packet id={hex(pid)}")
    else:
        raise RuntimeError("Login did not complete within 8 packets")

    # Login Acknowledged (0x03) -> Configuration state
    sock.sendall(pack_packet_comp(0x03, b"", comp_threshold))
    sock.sendall(
        pack_packet_comp(
            0x00,
            encode_mc_string("en_us") + bytes([8, 0, 1, 127, 1, 0, 1, 0]),
            comp_threshold,
        )
    )
    sock.sendall(
        pack_packet_comp(
            0x02,
            encode_mc_string("minecraft:register") + COMBAT_CHANNEL.encode("utf-8"),
            comp_threshold,
        )
    )

    channels: List[str] = []
    for _ in range(64):
        cpid, cpl = _recv_packet_sock(sock, comp_threshold)
        if cpid == 0x01:  # Clientbound Config Custom Payload
            cstream = io.BytesIO(cpl)
            ch_name = decode_mc_string(cstream)
            data = cstream.read()
            if ch_name == "minecraft:register":
                for item in data.split(b"\x00"):
                    s = item.decode("utf-8", errors="ignore").strip()
                    if s:
                        channels.append(s)
        elif cpid == 0x0E:  # Known Packs
            sock.sendall(pack_packet_comp(0x07, b"\x00", comp_threshold))
        elif cpid == 0x04:  # Ping
            sock.sendall(pack_packet_comp(0x04, cpl, comp_threshold))
        elif cpid == 0x05:  # KeepAlive
            sock.sendall(pack_packet_comp(0x05, cpl, comp_threshold))
        elif cpid == 0x03:  # Finish Configuration
            sock.sendall(pack_packet_comp(0x03, b"", comp_threshold))
            break
        elif cpid == 0x02:  # Config Disconnect
            reason = decode_mc_string(io.BytesIO(cpl))
            raise RuntimeError(f"Config disconnected by server: {reason}")

    return None, comp_threshold, channels


def probe_combat_v1_channel(
    host: str,
    port: int,
    username: str = "E2EV1Probe",
    timeout: float = 4.0,
) -> ProbeOutcome:
    """
    Ping server and attempt Protocol 772 login (with zlib compression) + configuration/play plugin-channel probe.
    Honestly reports online-mode=true (0x01 Encryption Request) or absent isekai:combat_v1.
    """
    ok, status, err = ping_status_772(host, port, timeout=timeout)
    if not ok:
        return ProbeOutcome(
            reachable=False,
            protocol_ok=False,
            online_mode_blocked=False,
            combat_channel_registered=False,
            registered_channels=(),
            version_name="",
            protocol=None,
            detail=f"Server {host}:{port} unreachable ({err})",
            raw_status=None,
        )

    ver = status.get("version", {})
    proto = ver.get("protocol")
    vname = str(ver.get("name", ""))
    proto_ok = (proto == PROTOCOL_772) and ("1.21.8" in vname)

    try:
        with socket.create_connection((host, port), timeout=timeout) as sock:
            sock.settimeout(timeout)
            blocked, comp_threshold, channels = _perform_login_and_config(sock, host, port, username)
            if blocked is not None:
                return ProbeOutcome(
                    reachable=True,
                    protocol_ok=proto_ok,
                    online_mode_blocked=blocked.online_mode_blocked,
                    combat_channel_registered=False,
                    registered_channels=(),
                    version_name=vname,
                    protocol=proto,
                    detail=blocked.detail,
                    raw_status=status,
                )

            has_combat = COMBAT_CHANNEL in channels
            if not has_combat:
                sock.sendall(
                    pack_packet_comp(
                        PLAY_C2S_CUSTOM_PAYLOAD,
                        encode_mc_string("minecraft:register") + COMBAT_CHANNEL.encode("utf-8"),
                        comp_threshold,
                    )
                )
                sock.sendall(
                    pack_packet_comp(
                        PLAY_C2S_CUSTOM_PAYLOAD,
                        encode_mc_string(COMBAT_CHANNEL) + encode_c2s_handshake(),
                        comp_threshold,
                    )
                )
                sock.settimeout(0.15)
                deadline = time.monotonic() + 2.0
                while time.monotonic() < deadline and not has_combat:
                    try:
                        ppid, ppl = _recv_packet_sock(sock, comp_threshold)
                    except socket.timeout:
                        continue
                    except EOFError:
                        break
                    if ppid == PLAY_S2C_KEEP_ALIVE:
                        sock.sendall(pack_packet_comp(PLAY_C2S_KEEP_ALIVE, ppl, comp_threshold))
                    elif ppid == PLAY_S2C_CUSTOM_PAYLOAD:
                        pstream = io.BytesIO(ppl)
                        pch = decode_mc_string(pstream)
                        pdata = pstream.read()
                        if pch == "minecraft:register":
                            for item in pdata.split(b"\x00"):
                                s = item.decode("utf-8", errors="ignore").strip()
                                if s:
                                    channels.append(s)
                            if COMBAT_CHANNEL in channels:
                                has_combat = True
                        elif pch == COMBAT_CHANNEL and pdata:
                            channels.append(COMBAT_CHANNEL)
                            has_combat = True
                    elif ppid == PLAY_S2C_DISCONNECT:
                        break
            return ProbeOutcome(
                reachable=True,
                protocol_ok=proto_ok,
                online_mode_blocked=False,
                combat_channel_registered=has_combat,
                registered_channels=tuple(sorted(set(channels))),
                version_name=vname,
                protocol=proto,
                detail=(
                    f"Connected to {host}:{port} (comp_threshold={comp_threshold}); {COMBAT_CHANNEL} "
                    + ("registered" if has_combat else "NOT registered on server")
                ),
                raw_status=status,
            )
    except Exception as exc:
        return ProbeOutcome(
            reachable=True,
            protocol_ok=proto_ok,
            online_mode_blocked=False,
            combat_channel_registered=False,
            registered_channels=(),
            version_name=vname,
            protocol=proto,
            detail=f"Login/Config probe error on {host}:{port}: {type(exc).__name__}: {exc}",
            raw_status=status,
        )


class CombatV1PlaySession:
    """
    Persistent Protocol 772 Play-state TCP client with zlib compression support,
    background KeepAlive pump, and typed isekai:combat_v1 message dispatch/waiters.
    """

    def __init__(self, host: str, port: int, username: str, timeout: float = 5.0) -> None:
        self.host = host
        self.port = int(port)
        self.username = username
        self.player_uuid = offline_uuid(username)
        self.timeout = float(timeout)
        self.sock: Optional[socket.socket] = None
        self.compression_threshold: int = -1
        self.registered_channels: Tuple[str, ...] = ()
        self._send_lock = threading.Lock()
        self._cond = threading.Condition()
        self._stop_event = threading.Event()
        self._reader_thread: Optional[threading.Thread] = None
        self._connected = False
        self._disconnect_reason: Optional[str] = None
        self._next_req_id = 1
        self._next_ping_seq = 1
        self._next_input_seq = 1

        self.packets_by_type: Dict[int, Deque[Dict[str, Any]]] = {
            ptype: collections.deque(maxlen=256)
            for ptype in (
                PKT_S2C_HANDSHAKE_ACK,
                PKT_S2C_CLOCK_PONG,
                PKT_S2C_COMBAT_SNAPSHOT,
                PKT_S2C_POSE_STREAM,
                PKT_S2C_DEBUG_BLADE_STATE,
                PKT_S2C_TELEGRAPH_EVENT,
                PKT_S2C_PVP_INSIGHT_SNAPSHOT,
                PKT_S2C_COMBAT_VFX_EVENT,
                PKT_S2C_LOCKON_RESULT,
                PKT_S2C_V1_TOOL_ACK,
                PKT_S2C_V1_TRIAL_STATE,
                PKT_S2C_V1_JUDGMENT_LOG_BATCH,
            )
        }
        self.last_snapshot: Optional[Dict[str, Any]] = None
        self.last_handshake: Optional[Dict[str, Any]] = None
        self.last_trial_state: Optional[Dict[str, Any]] = None

    @property
    def connected(self) -> bool:
        return self._connected and not self._stop_event.is_set() and self._disconnect_reason is None

    def connect(self) -> None:
        if self.connected:
            return
        self.close()
        self._stop_event.clear()
        self._disconnect_reason = None
        sock = socket.create_connection((self.host, self.port), timeout=self.timeout)
        sock.settimeout(self.timeout)
        blocked, comp_threshold, channels = _perform_login_and_config(sock, self.host, self.port, self.username)
        if blocked is not None:
            sock.close()
            raise RuntimeError(blocked.detail)
        self.sock = sock
        self.compression_threshold = comp_threshold
        self.registered_channels = tuple(sorted(set(channels)))

        # Register channel in Play state as well so Paper's Messenger channel set includes us immediately
        self._send_raw_mc(
            PLAY_C2S_CUSTOM_PAYLOAD,
            encode_mc_string("minecraft:register") + COMBAT_CHANNEL.encode("utf-8"),
        )
        self._connected = True
        self.sock.settimeout(0.25)
        self._reader_thread = threading.Thread(
            target=self._pump_loop,
            name=f"Proto772-{self.username}",
            daemon=True,
        )
        self._reader_thread.start()

    def _send_raw_mc(self, packet_id: int, payload: bytes) -> None:
        frame = pack_packet_comp(packet_id, payload, self.compression_threshold)
        with self._send_lock:
            if self.sock is None:
                raise RuntimeError("Socket is not connected")
            self.sock.sendall(frame)

    def send_combat_packet(self, payload: bytes) -> None:
        self._send_raw_mc(PLAY_C2S_CUSTOM_PAYLOAD, encode_mc_string(COMBAT_CHANNEL) + payload)

    def _pump_loop(self) -> None:
        assert self.sock is not None
        while not self._stop_event.is_set():
            try:
                pid, pl = _recv_packet_sock(self.sock, self.compression_threshold)
            except socket.timeout:
                continue
            except (EOFError, OSError) as exc:
                with self._cond:
                    self._disconnect_reason = f"{type(exc).__name__}: {exc}"
                    self._connected = False
                    self._cond.notify_all()
                break
            except Exception as exc:
                with self._cond:
                    self._disconnect_reason = f"Reader error: {exc}"
                    self._connected = False
                    self._cond.notify_all()
                break

            if pid == PLAY_S2C_KEEP_ALIVE:
                try:
                    self._send_raw_mc(PLAY_C2S_KEEP_ALIVE, pl)
                except OSError:
                    pass
            elif pid == PLAY_S2C_DISCONNECT:
                with self._cond:
                    self._disconnect_reason = f"Play disconnect ({len(pl)}B)"
                    self._connected = False
                    self._cond.notify_all()
                break
            elif pid == PLAY_S2C_CUSTOM_PAYLOAD:
                bio = io.BytesIO(pl)
                ch = decode_mc_string(bio)
                if ch == "minecraft:register":
                    extra = [s for s in bio.read().decode("utf-8", errors="replace").split("\x00") if s]
                    if extra:
                        with self._cond:
                            self.registered_channels = tuple(sorted(set(self.registered_channels) | set(extra)))
                            self._cond.notify_all()
                elif ch == COMBAT_CHANNEL:
                    raw_combat = bio.read()
                    if len(raw_combat) >= 5:
                        try:
                            ptype, decoded = decode_s2c_packet(raw_combat)
                        except Exception:
                            continue
                        with self._cond:
                            q = self.packets_by_type.get(ptype)
                            if q is not None:
                                q.append(decoded)
                            if ptype == PKT_S2C_COMBAT_SNAPSHOT:
                                self.last_snapshot = decoded
                            elif ptype == PKT_S2C_HANDSHAKE_ACK:
                                self.last_handshake = decoded
                            elif ptype == PKT_S2C_V1_TRIAL_STATE:
                                self.last_trial_state = decoded
                            self._cond.notify_all()

    def wait_for(
        self,
        packet_type: int,
        predicate: Optional[Any] = None,
        *,
        timeout: float = 4.0,
        clear_previous: bool = False,
        after_count: int = 0,
    ) -> Optional[Dict[str, Any]]:
        deadline = time.monotonic() + timeout
        with self._cond:
            q = self.packets_by_type[packet_type]
            if clear_previous:
                q.clear()
            while True:
                items = list(q)
                for idx, pkt in enumerate(items):
                    if idx < after_count:
                        continue
                    if predicate is None or predicate(pkt):
                        return pkt
                if not self.connected and self._disconnect_reason is not None:
                    return None
                rem = deadline - time.monotonic()
                if rem <= 0:
                    return None
                self._cond.wait(timeout=min(rem, 0.25))

    def next_req_id(self) -> int:
        val = self._next_req_id
        self._next_req_id += 1
        return val

    def next_ping_seq(self) -> int:
        val = self._next_ping_seq
        self._next_ping_seq += 1
        return val

    def next_input_seq(self) -> int:
        val = self._next_input_seq
        self._next_input_seq += 1
        return val

    def handshake(
        self,
        client_mod_version: str = "e2e-v1-combat-0.1.0",
        joint_layout_hash: int = JOINT_LAYOUT_HASH,
        schema_version: int = COMBAT_SCHEMA_VERSION,
        timeout: float = 4.0,
    ) -> Optional[Dict[str, Any]]:
        with self._cond:
            self.packets_by_type[PKT_S2C_HANDSHAKE_ACK].clear()
        pkt = encode_c2s_handshake(
            schema_version=schema_version,
            client_mod_version=client_mod_version,
            joint_layout_hash=joint_layout_hash,
        )
        self.send_combat_packet(pkt)
        return self.wait_for(PKT_S2C_HANDSHAKE_ACK, timeout=timeout)

    def clock_ping(self, ping_seq: Optional[int] = None, client_tick: int = 0, timeout: float = 3.0) -> Optional[Dict[str, Any]]:
        seq = self.next_ping_seq() if ping_seq is None else int(ping_seq)
        with self._cond:
            before = len(self.packets_by_type[PKT_S2C_CLOCK_PONG])
        self.send_combat_packet(encode_c2s_clock_ping(ping_seq=seq, client_tick=client_tick))
        return self.wait_for(
            PKT_S2C_CLOCK_PONG,
            lambda p: p["pingSeq"] == seq,
            timeout=timeout,
            after_count=before if before < 250 else 0,
        )

    def send_tool_action(
        self,
        action_id: str,
        *,
        target_id: Optional[uuid.UUID] = None,
        key: str = "",
        numeric_value: float = 0.0,
        string_value: str = "",
        bool_value: bool = False,
        timeout: float = 4.0,
    ) -> Dict[str, Any]:
        req_id = self.next_req_id()
        pkt = encode_c2s_v1_tool_action(
            request_id=req_id,
            action_id=action_id,
            target_id=target_id,
            key=key,
            numeric_value=numeric_value,
            string_value=string_value,
            bool_value=bool_value,
        )
        self.send_combat_packet(pkt)
        ack = self.wait_for(PKT_S2C_V1_TOOL_ACK, lambda p: p["requestId"] == req_id, timeout=timeout)
        if ack is None:
            raise TimeoutError(
                f"Timed out waiting for S2cV1ToolAck req={req_id} action={action_id} "
                f"(connected={self.connected}, disconnect={self._disconnect_reason})"
            )
        return ack

    def request_state(
        self,
        since_log_seq: int = 0,
        max_log_entries: int = 32,
        target_id: Optional[uuid.UUID] = None,
        timeout: float = 4.0,
    ) -> Tuple[Optional[Dict[str, Any]], Optional[Dict[str, Any]]]:
        with self._cond:
            self.packets_by_type[PKT_S2C_V1_TRIAL_STATE].clear()
            self.packets_by_type[PKT_S2C_V1_JUDGMENT_LOG_BATCH].clear()
        pkt = encode_c2s_v1_request_state(
            since_log_seq=since_log_seq,
            max_log_entries=max_log_entries,
            target_id=target_id,
        )
        self.send_combat_packet(pkt)
        ts = self.wait_for(PKT_S2C_V1_TRIAL_STATE, timeout=timeout)
        lb = self.wait_for(PKT_S2C_V1_JUDGMENT_LOG_BATCH, timeout=timeout)
        return ts, lb

    def send_input_and_wait_snapshot(
        self,
        *,
        seq: Optional[int] = None,
        episode_gen_id: Optional[int] = None,
        est_server_tick: Optional[int] = None,
        move_mask: int = 0,
        dash_dir: int = 0,
        jump_hold_ticks: int = 0,
        speed_gear_cmd: int = -1,
        power_gear_cmd: int = -1,
        attack_action: int = 0,
        mouse_delta_yaw: float = 0.0,
        mouse_delta_pitch: float = 0.0,
        skill_gesture_dir: int = 0,
        flags: int = 0,
        rebound_meta: int = 0,
        timeout: float = 3.0,
    ) -> Tuple[Optional[Dict[str, Any]], Optional[Dict[str, Any]]]:
        if est_server_tick is None:
            pong = self.clock_ping(timeout=timeout)
            est_tick = int(pong["serverTick"]) if pong else 1
        else:
            est_tick = int(est_server_tick)

        use_seq = self.next_input_seq() if seq is None else int(seq)
        use_ep = (
            int(self.last_snapshot["episodeGenId"])
            if (episode_gen_id is None and self.last_snapshot is not None)
            else int(episode_gen_id or 1)
        )
        with self._cond:
            self.packets_by_type[PKT_S2C_COMBAT_SNAPSHOT].clear()
            self.packets_by_type[PKT_S2C_DEBUG_BLADE_STATE].clear()

        pkt = encode_c2s_input_frame(
            seq=use_seq,
            client_tick=est_tick,
            est_server_tick=est_tick,
            episode_gen_id=use_ep,
            move_mask=move_mask,
            dash_dir=dash_dir,
            jump_hold_ticks=jump_hold_ticks,
            speed_gear_cmd=speed_gear_cmd,
            power_gear_cmd=power_gear_cmd,
            attack_action=attack_action,
            mouse_delta_yaw=mouse_delta_yaw,
            mouse_delta_pitch=mouse_delta_pitch,
            skill_gesture_dir=skill_gesture_dir,
            flags=flags,
            rebound_meta=rebound_meta,
        )
        self.send_combat_packet(pkt)
        snap = self.wait_for(
            PKT_S2C_COMBAT_SNAPSHOT,
            lambda s: s["lastSeq"] == use_seq,
            timeout=timeout,
        )
        if snap is None:
            snap = self.wait_for(PKT_S2C_COMBAT_SNAPSHOT, timeout=0.6)
        dbg = self.wait_for(PKT_S2C_DEBUG_BLADE_STATE, timeout=0.35)
        return snap, dbg

    def collect_swing_telemetry(
        self,
        *,
        seq: Optional[int] = None,
        episode_gen_id: Optional[int] = None,
        est_server_tick: Optional[int] = None,
        attack_action: int = 1,
        flags: int = 0,
        duration_sec: float = 0.85,
        timeout: float = 4.0,
    ) -> Dict[str, Any]:
        if est_server_tick is None:
            pong = self.clock_ping(timeout=timeout)
            est_tick = int(pong["serverTick"]) if pong else 1
        else:
            est_tick = int(est_server_tick)

        use_seq = self.next_input_seq() if seq is None else int(seq)
        use_ep = (
            int(self.last_snapshot["episodeGenId"])
            if (episode_gen_id is None and self.last_snapshot is not None)
            else int(episode_gen_id or 1)
        )
        with self._cond:
            self.packets_by_type[PKT_S2C_COMBAT_SNAPSHOT].clear()
            self.packets_by_type[PKT_S2C_DEBUG_BLADE_STATE].clear()
            self.packets_by_type[PKT_S2C_POSE_STREAM].clear()

        pkt = encode_c2s_input_frame(
            seq=use_seq,
            client_tick=est_tick,
            est_server_tick=est_tick,
            episode_gen_id=use_ep,
            attack_action=attack_action,
            flags=flags,
        )
        self.send_combat_packet(pkt)
        snap = self.wait_for(
            PKT_S2C_COMBAT_SNAPSHOT,
            lambda s: s["lastSeq"] == use_seq,
            timeout=timeout,
        )
        if snap is None:
            snap = self.wait_for(PKT_S2C_COMBAT_SNAPSHOT, timeout=0.6)

        end_time = time.monotonic() + max(0.1, float(duration_sec))
        while time.monotonic() < end_time:
            time.sleep(0.05)

        with self._cond:
            snapshots = list(self.packets_by_type[PKT_S2C_COMBAT_SNAPSHOT])
            debug_states = list(self.packets_by_type[PKT_S2C_DEBUG_BLADE_STATE])
            pose_frames = list(self.packets_by_type[PKT_S2C_POSE_STREAM])

        return {
            "seq": use_seq,
            "est_server_tick": est_tick,
            "snap": snap,
            "snapshots": snapshots,
            "debug_states": debug_states,
            "pose_frames": pose_frames,
        }

    def close(self) -> None:
        self._stop_event.set()
        self._connected = False
        sock = self.sock
        self.sock = None
        if sock is not None:
            try:
                sock.close()
            except OSError:
                pass
        if self._reader_thread is not None and self._reader_thread.is_alive():
            self._reader_thread.join(timeout=1.5)
        self._reader_thread = None
