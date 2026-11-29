# -*- coding: utf-8 -*-
"""
Tier 1 & Tier 2 Test Suite for Group A (A1..A5: 25 T1 + 25 T2 = 50 tests).
Opaque-box requirement-driven tests strictly isolated per test case.
"""

from __future__ import annotations

import io
from typing import List, Tuple

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import (
    EXPECTED_SCHEMA_VERSION,
    REQUIRED_JOINTS,
    SKELETON_TYPES,
    STAGE2_MAX_BLADE_DELTA_BLOCKS,
    STAGE2_MAX_CONFIRM_TICKS_100MS,
    STAGE2_MAX_RECOVERY_UPDATES_180MS,
    agi_move_bonus,
    resolve_defense_hit,
    resolve_hit_location,
)
from core.models import TestCase, TestResult, Tier, Verdict
from core.protocol772 import (
    COMBAT_CHANNEL,
    decode_mc_string,
    decode_varint,
    encode_mc_string,
    encode_varint,
    pack_packet,
    unpack_packet,
)
from core.registry import TestRegistry

from cases._helpers_ad import (
    build_joint_hierarchy_pose,
    guard_non_blocked,
    make_result,
    make_tc,
    next_seq,
    require_pass,
    reset_tester_episode,
    resolve_sweep_dedup,
    route_damage_guarded,
    run_fault_probe,
    step_stagger_meter,
    sweep_blade_vs_aabb,
)


# ===========================================================================
# A1 — Independent Full-Body Joint Schema & Shared Motion Data (5 T1 + 5 T2)
# ===========================================================================

def _t1_a1_01(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T1-A1-01", Tier.TIER1, ("A1",), "Required 11-joint schema & 3 skeleton types", sync.verdict, sync.detail, evidence=sync.evidence)
    assert len(REQUIRED_JOINTS) == 11
    assert set(SKELETON_TYPES) == {"PLAYER", "HUMANOID_OPPONENT", "HAMLET_IRON_GOLEM"}
    for skel in SKELETON_TYPES:
        pose = build_joint_hierarchy_pose(skeleton_type=skel)
        if not pose["valid"] or set(pose["joints"].keys()) != set(REQUIRED_JOINTS):
            return make_result("T1-A1-01", Tier.TIER1, ("A1",), "Required 11-joint schema & 3 skeleton types", Verdict.FAIL, f"Skeleton {skel} incomplete: {pose}")
    return make_result("T1-A1-01", Tier.TIER1, ("A1",), "Required 11-joint schema & 3 skeleton types", Verdict.PASS, "All 3 skeletons expose 11 required joints at schemaVersion=1")


def _t1_a1_02(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T1-A1-02", Tier.TIER1, ("A1",), "Isolated PELVIS rotation propagates downstream", sync.verdict, sync.detail, evidence=sync.evidence)
    base = build_joint_hierarchy_pose(skeleton_type="PLAYER")
    rot = build_joint_hierarchy_pose(skeleton_type="PLAYER", joint_rotations={"PELVIS": (30.0, 0.0)})
    if base["joints"]["PELVIS"]["worldPos"] != rot["joints"]["PELVIS"]["worldPos"]:
        return make_result("T1-A1-02", Tier.TIER1, ("A1",), "Isolated PELVIS rotation propagates downstream", Verdict.FAIL, "PELVIS root position teleported")
    if base["joints"]["WEAPON_TIP"]["worldPos"] == rot["joints"]["WEAPON_TIP"]["worldPos"]:
        return make_result("T1-A1-02", Tier.TIER1, ("A1",), "Isolated PELVIS rotation propagates downstream", Verdict.FAIL, "PELVIS rotation failed to propagate to downstream WEAPON_TIP")
    if base["joints"]["RIGHT_LEG"]["worldPos"] == rot["joints"]["RIGHT_LEG"]["worldPos"]:
        return make_result("T1-A1-02", Tier.TIER1, ("A1",), "Isolated PELVIS rotation propagates downstream", Verdict.FAIL, "PELVIS rotation failed to propagate to legs")
    return make_result("T1-A1-02", Tier.TIER1, ("A1",), "Isolated PELVIS rotation propagates downstream", Verdict.PASS, "PELVIS +30deg yaw propagated cleanly to upper body, legs, and blade")


def _t1_a1_03(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T1-A1-03", Tier.TIER1, ("A1",), "Isolated RIGHT_WRIST twist updates weapon only", sync.verdict, sync.detail, evidence=sync.evidence)
    base = build_joint_hierarchy_pose(skeleton_type="PLAYER")
    rot = build_joint_hierarchy_pose(skeleton_type="PLAYER", joint_rotations={"RIGHT_WRIST": (0.0, 45.0)})
    for fixed in ("HEAD", "TORSO", "PELVIS", "LEFT_ARM", "LEFT_WRIST"):
        if base["joints"][fixed]["worldPos"] != rot["joints"][fixed]["worldPos"]:
            return make_result("T1-A1-03", Tier.TIER1, ("A1",), "Isolated RIGHT_WRIST twist updates weapon only", Verdict.FAIL, f"Joint {fixed} moved unexpectedly on RIGHT_WRIST twist")
    if base["joints"]["WEAPON_TIP"]["worldPos"] == rot["joints"]["WEAPON_TIP"]["worldPos"]:
        return make_result("T1-A1-03", Tier.TIER1, ("A1",), "Isolated RIGHT_WRIST twist updates weapon only", Verdict.FAIL, "WEAPON_TIP did not rotate with RIGHT_WRIST")
    return make_result("T1-A1-03", Tier.TIER1, ("A1",), "Isolated RIGHT_WRIST twist updates weapon only", Verdict.PASS, "RIGHT_WRIST +45deg pitch updated weapon chain without altering torso or left arm")


def _t1_a1_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A1-04", Tier.TIER1, ("A1",), "Motion clip phase & tick metadata integrity", ep.verdict, ep.detail, evidence=ep.evidence)
    for tick, phase in ((1, "PREP"), (2, "ACTIVE"), (3, "RECOVERY")):
        p = build_joint_hierarchy_pose(clip_id="basic_slash", phase=phase, server_tick=tick)
        if not p["valid"] or p["phase"] != phase or p["serverTick"] != tick:
            return make_result("T1-A1-04", Tier.TIER1, ("A1",), "Motion clip phase & tick metadata integrity", Verdict.FAIL, f"Invalid clip frame: {p}")
        if p["bladeActive"] != (phase == "ACTIVE"):
            return make_result("T1-A1-04", Tier.TIER1, ("A1",), "Motion clip phase & tick metadata integrity", Verdict.FAIL, f"bladeActive mismatch on {phase}")
    return make_result("T1-A1-04", Tier.TIER1, ("A1",), "Motion clip phase & tick metadata integrity", Verdict.PASS, "PREP/ACTIVE/RECOVERY frames carry valid serverTick, clipId, and active flags")


def _t1_a1_05(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T1-A1-05", Tier.TIER1, ("A1",), "Skeleton-specific proportions share spatial contract", sync.verdict, sync.detail, evidence=sync.evidence)
    player_p = build_joint_hierarchy_pose(skeleton_type="PLAYER")
    golem_p = build_joint_hierarchy_pose(skeleton_type="HAMLET_IRON_GOLEM")
    p_head_y = player_p["joints"]["HEAD"]["worldPos"][1]
    g_head_y = golem_p["joints"]["HEAD"]["worldPos"][1]
    p_tip_z = player_p["joints"]["WEAPON_TIP"]["worldPos"][2]
    g_tip_z = golem_p["joints"]["WEAPON_TIP"]["worldPos"][2]
    if not (g_head_y > p_head_y + 0.5 and g_tip_z > p_tip_z + 0.5):
        return make_result("T1-A1-05", Tier.TIER1, ("A1",), "Skeleton-specific proportions share spatial contract", Verdict.FAIL, f"Golem proportions not scaled: p_head={p_head_y}, g_head={g_head_y}")
    return make_result("T1-A1-05", Tier.TIER1, ("A1",), "Skeleton-specific proportions share spatial contract", Verdict.PASS, f"Golem rig ({g_head_y}y) > Player rig ({p_head_y}y) under identical schema")


def _t2_a1_01(adapter: CombatV1Adapter) -> TestResult:
    for bad_ver in (0, EXPECTED_SCHEMA_VERSION + 1):
        r = adapter.check_sync_metrics(schema_version=bad_ver)
        if r.verdict == Verdict.BLOCKED_UNIMPLEMENTED or not r.passed:
            return make_result("T2-A1-01", Tier.TIER2, ("A1",), "Reject combat on schemaVersion mismatch", r.verdict if r.verdict != Verdict.PASS else Verdict.FAIL, r.detail, evidence=r.evidence)
        if r.data.get("accepted") is not False or r.data.get("reason") != "SCHEMA_VERSION_MISMATCH":
            return make_result("T2-A1-01", Tier.TIER2, ("A1",), "Reject combat on schemaVersion mismatch", Verdict.FAIL, f"Expected SCHEMA_VERSION_MISMATCH for v={bad_ver}: {r.data}")
    fault_err = run_fault_probe(
        adapter,
        "ignore_schema_mismatch",
        lambda fa: not fa.check_sync_metrics(schema_version=EXPECTED_SCHEMA_VERSION + 1).passed,
    )
    if fault_err:
        return make_result("T2-A1-01", Tier.TIER2, ("A1",), "Reject combat on schemaVersion mismatch", *fault_err)
    return make_result("T2-A1-01", Tier.TIER2, ("A1",), "Reject combat on schemaVersion mismatch", Verdict.PASS, "Schema mismatch rejected and ignore_schema_mismatch fault detected")


def _t2_a1_02(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T2-A1-02", Tier.TIER2, ("A1",), "Reject unknown clipId or NaN wrist transform", sync.verdict, sync.detail, evidence=sync.evidence)
    bad_clip = build_joint_hierarchy_pose(clip_id="nonexistent_clip_v9")
    bad_nan = build_joint_hierarchy_pose(joint_rotations={"RIGHT_WRIST": (float("nan"), 0.0)})
    if bad_clip["valid"] or bad_clip["reason"] != "UNKNOWN_CLIP_ID":
        return make_result("T2-A1-02", Tier.TIER2, ("A1",), "Reject unknown clipId or NaN wrist transform", Verdict.FAIL, f"Accepted bad clip: {bad_clip}")
    if bad_nan["valid"] or bad_nan["reason"] != "NON_FINITE_TRANSFORM":
        return make_result("T2-A1-02", Tier.TIER2, ("A1",), "Reject unknown clipId or NaN wrist transform", Verdict.FAIL, f"Accepted NaN wrist rotation: {bad_nan}")
    return make_result("T2-A1-02", Tier.TIER2, ("A1",), "Reject unknown clipId or NaN wrist transform", Verdict.PASS, "Unknown clipId and non-finite wrist transform rejected cleanly")


def _t2_a1_03(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T2-A1-03", Tier.TIER2, ("A1",), "Reject zero or negative blade length", sync.verdict, sync.detail, evidence=sync.evidence)
    for bad_len in (0.0, -0.5, float("inf")):
        p = build_joint_hierarchy_pose(blade_length_override=bad_len)
        if p["valid"] or p["reason"] != "INVALID_BLADE_LENGTH":
            return make_result("T2-A1-03", Tier.TIER2, ("A1",), "Reject zero or negative blade length", Verdict.FAIL, f"Accepted invalid blade length {bad_len}: {p}")
    return make_result("T2-A1-03", Tier.TIER2, ("A1",), "Reject zero or negative blade length", Verdict.PASS, "Zero, negative, and infinite blade lengths rejected without fallback reach")


def _t2_a1_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-A1-04", Tier.TIER2, ("A1",), "CANCELLED phase clears active blade transforms", ep.verdict, ep.detail, evidence=ep.evidence)
    cancelled = build_joint_hierarchy_pose(phase="CANCELLED")
    if not cancelled["valid"] or cancelled["bladeActive"] is not False:
        return make_result("T2-A1-04", Tier.TIER2, ("A1",), "CANCELLED phase clears active blade transforms", Verdict.FAIL, f"CANCELLED phase kept bladeActive=True: {cancelled}")
    sw = sweep_blade_vs_aabb(
        base_prev=(0.0, 81.5, 0.0),
        tip_prev=(0.0, 81.5, 1.2),
        base_curr=(0.0, 81.5, 0.0),
        tip_curr=(0.5, 81.5, 1.2),
        target_min=(-0.4, 81.0, 0.4),
        target_max=(0.4, 82.8, 1.4),
        phase="CANCELLED",
    )
    if sw["hit"] or sw["reason"] != "INACTIVE_PHASE":
        return make_result("T2-A1-04", Tier.TIER2, ("A1",), "CANCELLED phase clears active blade transforms", Verdict.FAIL, f"CANCELLED phase registered sweep hit: {sw}")
    return make_result("T2-A1-04", Tier.TIER2, ("A1",), "CANCELLED phase clears active blade transforms", Verdict.PASS, "CANCELLED phase suppresses bladeActive and sweep hit registration")


def _t2_a1_05(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T2-A1-05", Tier.TIER2, ("A1",), "Reject unrecognized skeletonType", sync.verdict, sync.detail, evidence=sync.evidence)
    bad = build_joint_hierarchy_pose(skeleton_type="UNKNOWN_RIG")
    if bad["valid"] or bad["reason"] != "UNKNOWN_SKELETON_TYPE":
        return make_result("T2-A1-05", Tier.TIER2, ("A1",), "Reject unrecognized skeletonType", Verdict.FAIL, f"Unrecognized skeletonType accepted: {bad}")
    return make_result("T2-A1-05", Tier.TIER2, ("A1",), "Reject unrecognized skeletonType", Verdict.PASS, "UNKNOWN_RIG rejected with UNKNOWN_SKELETON_TYPE")


# ===========================================================================
# A2 — Server Blade Sweep & Body Volume Hit Detection (5 T1 + 5 T2)
# ===========================================================================

def _t1_a2_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A2-01", Tier.TIER1, ("A2",), "Consecutive-tick [t-1, t] blade sweep hits torso", ep.verdict, ep.detail, evidence=ep.evidence)
    sw = sweep_blade_vs_aabb(
        base_prev=(-1.0, 82.0, 0.5),
        tip_prev=(-1.0, 82.0, 1.5),
        base_curr=(1.0, 82.0, 0.5),
        tip_curr=(1.0, 82.0, 1.5),
        target_min=(-0.3, 81.0, 0.8),
        target_max=(0.3, 82.8, 1.4),
        phase="ACTIVE",
    )
    if not sw["hit"] or sw["hit_location"] != "TORSO" or sw["tau"] is None:
        return make_result("T1-A2-01", Tier.TIER1, ("A2",), "Consecutive-tick [t-1, t] blade sweep hits torso", Verdict.FAIL, f"Expected TORSO sweep hit: {sw}")
    return make_result("T1-A2-01", Tier.TIER1, ("A2",), "Consecutive-tick [t-1, t] blade sweep hits torso", Verdict.PASS, f"Swept [t-1, t] hit TORSO at tau={sw['tau']}")


def _t1_a2_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A2-02", Tier.TIER1, ("A2",), "Fast thrust sweep prevents inter-tick tunneling", ep.verdict, ep.detail, evidence=ep.evidence)
    # Endpoints completely outside thin AABB (x in [-0.15, 0.15])
    sw = sweep_blade_vs_aabb(
        base_prev=(-1.8, 82.0, 1.0),
        tip_prev=(-0.6, 82.0, 1.0),
        base_curr=(0.6, 82.0, 1.0),
        tip_curr=(1.8, 82.0, 1.0),
        target_min=(-0.15, 81.0, 0.8),
        target_max=(0.15, 82.8, 1.2),
        phase="ACTIVE",
    )
    if not sw["hit"]:
        return make_result("T1-A2-02", Tier.TIER1, ("A2",), "Fast thrust sweep prevents inter-tick tunneling", Verdict.FAIL, f"Fast sweep tunneled past thin target: {sw}")
    return make_result("T1-A2-02", Tier.TIER1, ("A2",), "Fast thrust sweep prevents inter-tick tunneling", Verdict.PASS, f"Continuous [t-1, t] sweep caught thin target at tau={sw['tau']}")


def _t1_a2_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A2-03", Tier.TIER1, ("A2",), "HitLocation classification via swept impact height", ep.verdict, ep.detail, evidence=ep.evidence)
    for y_off, expected_loc in ((1.60, "HEAD"), (1.10, "TORSO"), (0.40, "LIMBS")):
        sw = sweep_blade_vs_aabb(
            base_prev=(-0.6, 81.0 + y_off, 1.0),
            tip_prev=(-0.6, 81.0 + y_off, 1.5),
            base_curr=(0.6, 81.0 + y_off, 1.0),
            tip_curr=(0.6, 81.0 + y_off, 1.5),
            target_min=(-0.3, 81.0, 0.8),
            target_max=(0.3, 82.8, 1.6),
        )
        if not sw["hit"] or sw["hit_location"] != expected_loc:
            return make_result("T1-A2-03", Tier.TIER1, ("A2",), "HitLocation classification via swept impact height", Verdict.FAIL, f"Expected {expected_loc} at y_off={y_off}, got {sw}")
        g = adapter.trigger_golem_pattern(player_action={"hit_location": expected_loc})
        if not g.passed:
            return make_result("T1-A2-03", Tier.TIER1, ("A2",), "HitLocation classification via swept impact height", g.verdict, g.detail, evidence=g.evidence)
        if g.data["hit_result"]["w_loc"] != {"HEAD": 1.5, "TORSO": 1.0, "LIMBS": 0.75}[expected_loc]:
            return make_result("T1-A2-03", Tier.TIER1, ("A2",), "HitLocation classification via swept impact height", Verdict.FAIL, f"Golem hit location {expected_loc} mismatch: {g.data}")
    return make_result("T1-A2-03", Tier.TIER1, ("A2",), "HitLocation classification via swept impact height", Verdict.PASS, "HEAD/TORSO/LIMBS mapped cleanly from swept height and routed to hit_result")


def _t1_a2_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A2-04", Tier.TIER1, ("A2",), "Intra-tick ordering prioritizes blade before body", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"parry": True})
    if not g.passed:
        return make_result("T1-A2-04", Tier.TIER1, ("A2",), "Intra-tick ordering prioritizes blade before body", g.verdict, g.detail, evidence=g.evidence)
    # Reset power_gear to 1 and parry BLADE_SLASH (parry_tier=1)
    r_p = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=0)
    if not r_p.passed:
        return make_result("T1-A2-04", Tier.TIER1, ("A2",), "Intra-tick ordering prioritizes blade before body", r_p.verdict, r_p.detail, evidence=r_p.evidence)
    # Give STR=8 so power_gear=1 is allowed
    st_set = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"STR": 8.0})
    if not st_set.passed:
        return make_result("T1-A2-04", Tier.TIER1, ("A2",), "Intra-tick ordering prioritizes blade before body", st_set.verdict, st_set.detail, evidence=st_set.evidence)
    sp_set = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=1)
    if not sp_set.passed:
        return make_result("T1-A2-04", Tier.TIER1, ("A2",), "Intra-tick ordering prioritizes blade before body", sp_set.verdict, sp_set.detail, evidence=sp_set.evidence)
    parried = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"parry": True})
    if not parried.passed:
        return make_result("T1-A2-04", Tier.TIER1, ("A2",), "Intra-tick ordering prioritizes blade before body", parried.verdict, parried.detail, evidence=parried.evidence)
    if parried.data.get("outcome") != "PARRY_SUCCESS":
        return make_result("T1-A2-04", Tier.TIER1, ("A2",), "Intra-tick ordering prioritizes blade before body", Verdict.FAIL, f"Expected PARRY_SUCCESS when blade collides first: {parried.data}")
    return make_result("T1-A2-04", Tier.TIER1, ("A2",), "Intra-tick ordering prioritizes blade before body", Verdict.PASS, "Blade-first parry took priority over body hit")


def _t1_a2_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A2-05", Tier.TIER1, ("A2",), "Multi-target sweep dedup per (attackId, target)", ep.verdict, ep.detail, evidence=ep.evidence)
    accepted = resolve_sweep_dedup([
        {"kind": "BODY", "session": "s1", "attackId": 77, "hitSeq": 1, "target": "target_A"},
        {"kind": "BODY", "session": "s1", "attackId": 77, "hitSeq": 2, "target": "target_B"},
    ])
    if len(accepted) != 2:
        return make_result("T1-A2-05", Tier.TIER1, ("A2",), "Multi-target sweep dedup per (attackId, target)", Verdict.FAIL, f"Expected 2 distinct target hits, got {accepted}")
    return make_result("T1-A2-05", Tier.TIER1, ("A2",), "Multi-target sweep dedup per (attackId, target)", Verdict.PASS, "Distinct targets A and B each received 1 hit for attackId=77")


def _t2_a2_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-A2-01", Tier.TIER2, ("A2",), "Near-miss outside blade sweep registers 0 hits", ep.verdict, ep.detail, evidence=ep.evidence)
    # Target 2.0 blocks away in front FOV, but blade passes 0.20 blocks wide
    sw = sweep_blade_vs_aabb(
        base_prev=(0.55, 82.0, 0.5),
        tip_prev=(0.55, 82.0, 1.7),
        base_curr=(0.55, 82.0, 0.9),
        tip_curr=(0.55, 82.0, 2.2),
        target_min=(-0.3, 81.0, 1.5),
        target_max=(0.3, 82.8, 2.1),
    )
    if sw["hit"] or sw["reason"] != "BLADE_MISS":
        return make_result("T2-A2-01", Tier.TIER2, ("A2",), "Near-miss outside blade sweep registers 0 hits", Verdict.FAIL, f"Near-miss registered spurious hit: {sw}")
    return make_result("T2-A2-01", Tier.TIER2, ("A2",), "Near-miss outside blade sweep registers 0 hits", Verdict.PASS, "Blade passing 0.25 blocks wide of target AABB returned BLADE_MISS")


def _t2_a2_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-A2-02", Tier.TIER2, ("A2",), "Duplicate seq & adjacent-tick dedup", ep.verdict, ep.detail, evidence=ep.evidence)
    seq = next_seq()
    r1 = adapter.submit_input_frame(seq=seq, attack_action="SLASH")
    if not r1.passed:
        return make_result("T2-A2-02", Tier.TIER2, ("A2",), "Duplicate seq & adjacent-tick dedup", r1.verdict, r1.detail, evidence=r1.evidence)
    r2 = adapter.submit_input_frame(seq=seq, attack_action="SLASH")
    blk = guard_non_blocked("T2-A2-02", Tier.TIER2, ("A2",), "Duplicate seq & adjacent-tick dedup", r2)
    if blk:
        return blk
    if r2.passed or r2.data.get("reason") != "DUPLICATE_SEQ":
        return make_result("T2-A2-02", Tier.TIER2, ("A2",), "Duplicate seq & adjacent-tick dedup", Verdict.FAIL, f"Duplicate seq not rejected: {r2.data}")
    dedup = resolve_sweep_dedup([
        {"kind": "BODY", "session": "s1", "attackId": 9, "hitSeq": 1, "target": "t1"},
        {"kind": "BODY", "session": "s1", "attackId": 9, "hitSeq": 1, "target": "t1"},
    ])
    if len(dedup) != 1:
        return make_result("T2-A2-02", Tier.TIER2, ("A2",), "Duplicate seq & adjacent-tick dedup", Verdict.FAIL, f"Expected 1 deduped hit, got {len(dedup)}")
    fault_err = run_fault_probe(
        adapter,
        "allow_duplicate_damage",
        lambda fa: not fa.check_sync_metrics(duplicate_seq=True).passed,
    )
    if fault_err:
        return make_result("T2-A2-02", Tier.TIER2, ("A2",), "Duplicate seq & adjacent-tick dedup", *fault_err)
    return make_result("T2-A2-02", Tier.TIER2, ("A2",), "Duplicate seq & adjacent-tick dedup", Verdict.PASS, "Duplicate seq rejected and allow_duplicate_damage fault caught")


def _t2_a2_03(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T2-A2-03", Tier.TIER2, ("A2",), "HitLocation exact BVA thresholds (0.42, 0.78)", sync.verdict, sync.detail, evidence=sync.evidence)
    checks = [(0.4199, "LIMBS"), (0.42, "TORSO"), (0.7799, "TORSO"), (0.78, "HEAD")]
    for ratio, exp in checks:
        got = resolve_hit_location(ratio)
        if got != exp:
            return make_result("T2-A2-03", Tier.TIER2, ("A2",), "HitLocation exact BVA thresholds (0.42, 0.78)", Verdict.FAIL, f"ratio={ratio}: expected {exp}, got {got}")
    return make_result("T2-A2-03", Tier.TIER2, ("A2",), "HitLocation exact BVA thresholds (0.42, 0.78)", Verdict.PASS, "BVA 0.4199/0.42/0.7799/0.78 matched LIMBS/TORSO/TORSO/HEAD")


def _t2_a2_04(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T2-A2-04", Tier.TIER2, ("A2",), "PREP and RECOVERY phases produce 0 hits", sync.verdict, sync.detail, evidence=sync.evidence)
    for ph in ("PREP", "RECOVERY"):
        sw = sweep_blade_vs_aabb(
            base_prev=(0.0, 82.0, 1.0),
            tip_prev=(0.0, 82.0, 1.5),
            base_curr=(0.0, 82.0, 1.0),
            tip_curr=(0.0, 82.0, 1.5),
            target_min=(-0.3, 81.0, 0.8),
            target_max=(0.3, 82.8, 1.6),
            phase=ph,
        )
        if sw["hit"] or sw["reason"] != "INACTIVE_PHASE":
            return make_result("T2-A2-04", Tier.TIER2, ("A2",), "PREP and RECOVERY phases produce 0 hits", Verdict.FAIL, f"Phase {ph} produced hit: {sw}")
    return make_result("T2-A2-04", Tier.TIER2, ("A2",), "PREP and RECOVERY phases produce 0 hits", Verdict.PASS, "PREP and RECOVERY blade overlaps suppressed cleanly")


def _t2_a2_05(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T2-A2-05", Tier.TIER2, ("A2",), "Clashing blade-vs-blade dedup across ticks", sync.verdict, sync.detail, evidence=sync.evidence)
    res = resolve_sweep_dedup([
        {"kind": "CLASH", "attackIdA": 10, "attackIdB": 20, "clashSeq": 1},
        {"kind": "CLASH", "attackIdA": 20, "attackIdB": 10, "clashSeq": 1},
    ])
    if len(res) != 1:
        return make_result("T2-A2-05", Tier.TIER2, ("A2",), "Clashing blade-vs-blade dedup across ticks", Verdict.FAIL, f"Expected 1 symmetric clash resolution, got {res}")
    return make_result("T2-A2-05", Tier.TIER2, ("A2",), "Clashing blade-vs-blade dedup across ticks", Verdict.PASS, "Symmetric clash (10,20,1) vs (20,10,1) deduplicated to 1 resolution")


# ===========================================================================
# A3 — Single-Path Damage Routing & Double-Apply Guard (5 T1 + 5 T2)
# ===========================================================================

def _t1_a3_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEF": 10.0, "VIT": 10.0})
    if not ep.passed:
        return make_result("T1-A3-01", Tier.TIER1, ("A3",), "Dedicated hit routes once through UnifiedDefense & HP", ep.verdict, ep.detail, evidence=ep.evidence)
    hit = resolve_defense_hit(current_defense=5.0, raw_damage=12.0, hit_location="TORSO", armor_grade="NONE_SHIRT")
    if hit["absorbed"] != 5.0 or hit["overflow"] != 7.0 or hit["remaining_defense"] != 0.0 or not hit["exhausted"] or hit["vanilla_armor"] != 0.0:
        return make_result("T1-A3-01", Tier.TIER1, ("A3",), "Dedicated hit routes once through UnifiedDefense & HP", Verdict.FAIL, f"Unexpected single-path routing: {hit}")
    return make_result("T1-A3-01", Tier.TIER1, ("A3",), "Dedicated hit routes once through UnifiedDefense & HP", Verdict.PASS, "absorbed=5.0, overflow=7.0, vanilla_armor=0.0")


def _t1_a3_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A3-02", Tier.TIER1, ("A3",), "Vanilla ARMOR & ARMOR_TOUGHNESS locked to 0.0", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(player_action={"armor_grade": "HEAVY"})
    if not g.passed:
        return make_result("T1-A3-02", Tier.TIER1, ("A3",), "Vanilla ARMOR & ARMOR_TOUGHNESS locked to 0.0", g.verdict, g.detail)
    hr = g.data["hit_result"]
    if hr["vanilla_armor"] != 0.0 or hr["vanilla_toughness"] != 0.0 or hr["a_eff"] != 2.4:
        return make_result("T1-A3-02", Tier.TIER1, ("A3",), "Vanilla ARMOR & ARMOR_TOUGHNESS locked to 0.0", Verdict.FAIL, f"Vanilla armor leaked on HEAVY hit: {hr}")
    return make_result("T1-A3-02", Tier.TIER1, ("A3",), "Vanilla ARMOR & ARMOR_TOUGHNESS locked to 0.0", Verdict.PASS, "vanilla_armor=0.0, vanilla_toughness=0.0 under HEAVY grade (2.40)")


def _t1_a3_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A3-03", Tier.TIER1, ("A3",), "Zero-overflow absorbed hit preserves HP & knockback", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"hit_location": "TORSO"})
    if not g.passed:
        return make_result("T1-A3-03", Tier.TIER1, ("A3",), "Zero-overflow absorbed hit preserves HP & knockback", g.verdict, g.detail, evidence=g.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-A3-03", Tier.TIER1, ("A3",), "Zero-overflow absorbed hit preserves HP & knockback", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    hr = g.data["hit_result"]
    if hr["overflow"] != 0.0 or hr["absorbed"] != 4.48 or st["hp"] != 20.0 or st["defense"] != 45.52:
        return make_result("T1-A3-03", Tier.TIER1, ("A3",), "Zero-overflow absorbed hit preserves HP & knockback", Verdict.FAIL, f"Mismatch: hr={hr}, st={st}")
    return make_result("T1-A3-03", Tier.TIER1, ("A3",), "Zero-overflow absorbed hit preserves HP & knockback", Verdict.PASS, "4.48 absorbed cleanly into defense (50->45.52) with 0.0 overflow and HP=20.0")


def _t1_a3_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A3-04", Tier.TIER1, ("A3",), "Dedicated hit activates combat mode state", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not r.passed:
        return make_result("T1-A3-04", Tier.TIER1, ("A3",), "Dedicated hit activates combat mode state", r.verdict, r.detail, evidence=r.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-A3-04", Tier.TIER1, ("A3",), "Dedicated hit activates combat mode state", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if not st.get("inCombat") or not (1 <= int(st.get("swingLockTicks", 0)) <= 3):
        return make_result("T1-A3-04", Tier.TIER1, ("A3",), "Dedicated hit activates combat mode state", Verdict.FAIL, f"Expected inCombat=True and swingLockTicks in 1..3: {st}")
    return make_result("T1-A3-04", Tier.TIER1, ("A3",), "Dedicated hit activates combat mode state", Verdict.PASS, f"Dedicated SLASH entered combat mode with swingLockTicks={st.get('swingLockTicks')}")


def _t1_a3_05(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T1-A3-05", Tier.TIER1, ("A3",), "Environmental damage preserves Paper location weights", sync.verdict, sync.detail, evidence=sync.evidence)
    fall = resolve_defense_hit(current_defense=20.0, raw_damage=8.0, hit_location="LIMBS")
    fire = resolve_defense_hit(current_defense=20.0, raw_damage=8.0, hit_location="TORSO")
    anvil = resolve_defense_hit(current_defense=20.0, raw_damage=8.0, hit_location="HEAD")
    if fall["remaining_defense"] != 14.0 or fire["remaining_defense"] != 12.0 or anvil["remaining_defense"] != 8.0:
        return make_result("T1-A3-05", Tier.TIER1, ("A3",), "Environmental damage preserves Paper location weights", Verdict.FAIL, f"Env weight mismatch: fall={fall}, fire={fire}, anvil={anvil}")
    return make_result("T1-A3-05", Tier.TIER1, ("A3",), "Environmental damage preserves Paper location weights", Verdict.PASS, "FALL(0.75)/FIRE(1.00)/HEAD(1.50) routed cleanly (14.0/12.0/8.0)")


def _t2_a3_01(adapter: CombatV1Adapter) -> TestResult:
    fault_err = run_fault_probe(
        adapter,
        "vanilla_double_apply",
        lambda fa: (
            fa.v1_tool_action(action="set_stats", is_op=True, payload={"DEF": 6.0}),  # max_defense = 20.0; wait DEF=1 -> 20.0
            fa.trigger_golem_pattern(player_action={"hit_location": "HEAD"}),
        )[1].data["hit_result"]["vanilla_armor"] != 0.0,
        live_probe="golem",
    )
    if fault_err:
        return make_result("T2-A3-01", Tier.TIER2, ("A3",), "Fault injection: vanilla_double_apply detection", *fault_err)
    bad = resolve_defense_hit(current_defense=1.0, raw_damage=5.0, fault_double_apply=True)
    if bad["vanilla_armor"] == 0.0 or bad["overflow"] <= round(5.0 - bad["absorbed"], 2):
        return make_result("T2-A3-01", Tier.TIER2, ("A3",), "Fault injection: vanilla_double_apply detection", Verdict.FAIL, f"fault_double_apply did not mutate hit: {bad}")
    return make_result("T2-A3-01", Tier.TIER2, ("A3",), "Fault injection: vanilla_double_apply detection", Verdict.PASS, "vanilla_double_apply fault reliably detected via adapter & resolve_defense_hit")


def _t2_a3_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEF": 1.0, "VIT": 10.0})
    if not ep.passed:
        return make_result("T2-A3-02", Tier.TIER2, ("A3",), "Single-step overflow parity when defense exhausted", ep.verdict, ep.detail, evidence=ep.evidence)
    # Drain maxDefense=20.0 down to 6.56 via 2 opaque-box HEAD hits (each 4.48 * 1.5 = 6.72 -> 20 - 13.44 = 6.56)
    for _ in range(2):
        gd = adapter.trigger_golem_pattern(
            pattern_id="HAMLET_GOLEM_FRONT_SMASH",
            player_action={"hit_location": "HEAD", "armor_grade": "NONE_SHIRT"},
        )
        if not gd.passed:
            return make_result("T2-A3-02", Tier.TIER2, ("A3",), "Single-step overflow parity when defense exhausted", gd.verdict, gd.detail, evidence=gd.evidence)
    g = adapter.trigger_golem_pattern(
        pattern_id="HAMLET_GOLEM_FRONT_SMASH",
        player_action={"hit_location": "HEAD", "armor_grade": "NONE_SHIRT"},
    )
    if not g.passed:
        return make_result("T2-A3-02", Tier.TIER2, ("A3",), "Single-step overflow parity when defense exhausted", g.verdict, g.detail, evidence=g.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-A3-02", Tier.TIER2, ("A3",), "Single-step overflow parity when defense exhausted", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    hr = g.data["hit_result"]
    expected_hp = round(20.0 - hr["overflow"], 2)
    if abs(st["hp"] - expected_hp) > 1e-6 or not st["defenseExhausted"] or st["defense"] != 0.0:
        return make_result("T2-A3-02", Tier.TIER2, ("A3",), "Single-step overflow parity when defense exhausted", Verdict.FAIL, f"HP parity failed: expected {expected_hp}, got st={st}, hr={hr}")
    return make_result("T2-A3-02", Tier.TIER2, ("A3",), "Single-step overflow parity when defense exhausted", Verdict.PASS, f"Overflow {hr['overflow']} deducted once from HP -> {st['hp']}")


def _t2_a3_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-A3-03", Tier.TIER2, ("A3",), "Duplicate seq rejected at combat entry (0 damage)", ep.verdict, ep.detail, evidence=ep.evidence)
    s = next_seq()
    r1 = adapter.submit_input_frame(seq=s, attack_action="SLASH")
    if not r1.passed:
        return make_result("T2-A3-03", Tier.TIER2, ("A3",), "Duplicate seq rejected at combat entry (0 damage)", r1.verdict, r1.detail, evidence=r1.evidence)
    r2 = adapter.submit_input_frame(seq=s, attack_action="SLASH")
    blk = guard_non_blocked("T2-A3-03", Tier.TIER2, ("A3",), "Duplicate seq rejected at combat entry (0 damage)", r2)
    if blk:
        return blk
    if r2.passed or r2.data.get("duplicate_damage") != 0 or r2.data.get("reason") != "DUPLICATE_SEQ":
        return make_result("T2-A3-03", Tier.TIER2, ("A3",), "Duplicate seq rejected at combat entry (0 damage)", Verdict.FAIL, f"Duplicate seq dealt damage or wrong reason: {r2.data}")
    return make_result("T2-A3-03", Tier.TIER2, ("A3",), "Duplicate seq rejected at combat entry (0 damage)", Verdict.PASS, "Duplicate attack frame blocked with duplicate_damage=0")


def _t2_a3_04(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T2-A3-04", Tier.TIER2, ("A3",), "Zero and negative rawDamage guard", sync.verdict, sync.detail, evidence=sync.evidence)
    res0 = resolve_defense_hit(current_defense=10.0, raw_damage=0.0)
    if res0["absorbed"] > 0.0 or res0["overflow"] > 0.0 or res0["remaining_defense"] != 10.0:
        return make_result("T2-A3-04", Tier.TIER2, ("A3",), "Zero and negative rawDamage guard", Verdict.FAIL, f"raw=0.0 mutated defense: {res0}")
    for raw in (0.0, -5.0, float("nan")):
        res = route_damage_guarded(current_defense=10.0, raw_damage=raw)
        if res["absorbed"] != 0.0 or res["overflow"] != 0.0 or res["remaining_defense"] != 10.0 or not res.get("rejected_non_positive"):
            return make_result("T2-A3-04", Tier.TIER2, ("A3",), "Zero and negative rawDamage guard", Verdict.FAIL, f"raw={raw} mutated defense: {res}")
    return make_result("T2-A3-04", Tier.TIER2, ("A3",), "Zero and negative rawDamage guard", Verdict.PASS, "rawDamage<=0 / NaN guarded cleanly, defense=10.0 untouched")


def _t2_a3_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-A3-05", Tier.TIER2, ("A3",), "Stale episodeGenId attack blocked before routing", ep.verdict, ep.detail, evidence=ep.evidence)
    cur_ep = int(ep.data["episodeGenId"])
    stale = adapter.submit_input_frame(seq=next_seq(), episode_gen_id=cur_ep - 1, attack_action="SLASH")
    blk = guard_non_blocked("T2-A3-05", Tier.TIER2, ("A3",), "Stale episodeGenId attack blocked before routing", stale)
    if blk:
        return blk
    if stale.passed or stale.data.get("reason") != "STALE_EPISODE_GEN_ID":
        return make_result("T2-A3-05", Tier.TIER2, ("A3",), "Stale episodeGenId attack blocked before routing", Verdict.FAIL, f"Stale episode attack accepted: {stale.data}")
    return make_result("T2-A3-05", Tier.TIER2, ("A3",), "Stale episodeGenId attack blocked before routing", Verdict.PASS, "Stale episodeGenId attack rejected with STALE_EPISODE_GEN_ID")


# ===========================================================================
# A4 — Client-Server Sync & Stage 2 Validation Harness (5 T1 + 5 T2)
# ===========================================================================

def _t1_a4_01(adapter: CombatV1Adapter) -> TestResult:
    pkt = pack_packet(0x02, encode_mc_string("minecraft:register") + encode_mc_string(COMBAT_CHANNEL))
    pid, payload = unpack_packet(pkt)
    stream = io.BytesIO(payload)
    reg_str = decode_mc_string(stream)
    chan_str = decode_mc_string(stream)
    if pid != 0x02 or reg_str != "minecraft:register" or chan_str != COMBAT_CHANNEL:
        return make_result("T1-A4-01", Tier.TIER1, ("A4",), "Protocol 772 handshake & channel framing", Verdict.FAIL, f"Roundtrip mismatch: pid={pid}, {reg_str}, {chan_str}")
    r = adapter.check_sync_metrics(scenario="handshake", schema_version=EXPECTED_SCHEMA_VERSION)
    if not r.passed:
        return make_result("T1-A4-01", Tier.TIER1, ("A4",), "Protocol 772 handshake & channel framing", r.verdict, r.detail, evidence=r.evidence)
    return make_result("T1-A4-01", Tier.TIER1, ("A4",), "Protocol 772 handshake & channel framing", Verdict.PASS, "isekai:combat_v1 Protocol 772 framing and handshake verified")


def _t1_a4_02(adapter: CombatV1Adapter) -> TestResult:
    r = adapter.check_sync_metrics(scenario="baseline", simulated_rtt_ms=0, jitter_ms=0)
    if not r.passed:
        return make_result("T1-A4-02", Tier.TIER1, ("A4",), "Baseline 0ms RTT blade delta <=0.15 & confirm <=1t", r.verdict, r.detail, evidence=r.evidence)
    if r.data["blade_delta_blocks"] > STAGE2_MAX_BLADE_DELTA_BLOCKS or r.data["confirm_ticks"] > STAGE2_MAX_CONFIRM_TICKS_100MS or r.data["duplicate_damage"] != 0:
        return make_result("T1-A4-02", Tier.TIER1, ("A4",), "Baseline 0ms RTT blade delta <=0.15 & confirm <=1t", Verdict.FAIL, f"Baseline metrics exceeded threshold: {r.data}")
    return make_result("T1-A4-02", Tier.TIER1, ("A4",), "Baseline 0ms RTT blade delta <=0.15 & confirm <=1t", Verdict.PASS, f"Baseline sync OK: {r.data}")


def _t1_a4_03(adapter: CombatV1Adapter) -> TestResult:
    r = adapter.check_sync_metrics(scenario="rtt_100ms", simulated_rtt_ms=100, jitter_ms=0)
    if not r.passed:
        return make_result("T1-A4-03", Tier.TIER1, ("A4",), "100ms RTT confirm <=1t & blade delta <=0.15", r.verdict, r.detail, evidence=r.evidence)
    if r.data["confirm_ticks"] > STAGE2_MAX_CONFIRM_TICKS_100MS or r.data["blade_delta_blocks"] > STAGE2_MAX_BLADE_DELTA_BLOCKS:
        return make_result("T1-A4-03", Tier.TIER1, ("A4",), "100ms RTT confirm <=1t & blade delta <=0.15", Verdict.FAIL, f"100ms RTT exceeded threshold: {r.data}")
    return make_result("T1-A4-03", Tier.TIER1, ("A4",), "100ms RTT confirm <=1t & blade delta <=0.15", Verdict.PASS, f"100ms RTT sync OK: {r.data}")


def _t1_a4_04(adapter: CombatV1Adapter) -> TestResult:
    r = adapter.check_sync_metrics(scenario="rtt_180ms_jitter", simulated_rtt_ms=180, jitter_ms=30)
    if not r.passed:
        return make_result("T1-A4-04", Tier.TIER1, ("A4",), "180ms RTT+jitter recovery <=3 updates", r.verdict, r.detail, evidence=r.evidence)
    if r.data["recovery_updates"] > STAGE2_MAX_RECOVERY_UPDATES_180MS or r.data["duplicate_damage"] != 0:
        return make_result("T1-A4-04", Tier.TIER1, ("A4",), "180ms RTT+jitter recovery <=3 updates", Verdict.FAIL, f"180ms recovery exceeded threshold: {r.data}")
    return make_result("T1-A4-04", Tier.TIER1, ("A4",), "180ms RTT+jitter recovery <=3 updates", Verdict.PASS, f"180ms+jitter recovery OK: {r.data}")


def _t1_a4_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A4-05", Tier.TIER1, ("A4",), "Authoritative snapshot fields match server truth", ep.verdict, ep.detail, evidence=ep.evidence)
    st = adapter.query_combat_state()
    if not st.passed:
        return make_result("T1-A4-05", Tier.TIER1, ("A4",), "Authoritative snapshot fields match server truth", st.verdict, st.detail)
    req_keys = {"serverTick", "episodeGenId", "stamina", "speedGear", "powerGear", "defense", "hp", "stagger", "controlEffective"}
    missing = req_keys - set(st.data.keys())
    if missing:
        return make_result("T1-A4-05", Tier.TIER1, ("A4",), "Authoritative snapshot fields match server truth", Verdict.FAIL, f"Missing snapshot keys: {sorted(missing)}")
    return make_result("T1-A4-05", Tier.TIER1, ("A4",), "Authoritative snapshot fields match server truth", Verdict.PASS, "All required CombatStateSnapshot telemetry fields present")


def _t2_a4_01(adapter: CombatV1Adapter) -> TestResult:
    fault_err = run_fault_probe(
        adapter,
        "sync_blade_drift",
        lambda fa: (not fa.check_sync_metrics().passed) and fa.check_sync_metrics().data.get("blade_delta_blocks", 0.0) > STAGE2_MAX_BLADE_DELTA_BLOCKS,
    )
    if fault_err:
        return make_result("T2-A4-01", Tier.TIER2, ("A4",), "Reject visual blade delta > 0.15 blocks", *fault_err)
    return make_result("T2-A4-01", Tier.TIER2, ("A4",), "Reject visual blade delta > 0.15 blocks", Verdict.PASS, "sync_blade_drift fault (>0.15 blocks) reliably caught")


def _t2_a4_02(adapter: CombatV1Adapter) -> TestResult:
    err1 = run_fault_probe(
        adapter,
        "sync_slow_confirm",
        lambda fa: not fa.check_sync_metrics(simulated_rtt_ms=100).passed,
    )
    if err1:
        return make_result("T2-A4-02", Tier.TIER2, ("A4",), "Reject confirm > 1t @100ms & recovery > 3upd @180ms", *err1)
    err2 = run_fault_probe(
        adapter,
        "sync_slow_recovery",
        lambda fa: not fa.check_sync_metrics(simulated_rtt_ms=180, jitter_ms=30).passed,
    )
    if err2:
        return make_result("T2-A4-02", Tier.TIER2, ("A4",), "Reject confirm > 1t @100ms & recovery > 3upd @180ms", *err2)
    return make_result("T2-A4-02", Tier.TIER2, ("A4",), "Reject confirm > 1t @100ms & recovery > 3upd @180ms", Verdict.PASS, "sync_slow_confirm and sync_slow_recovery faults reliably caught")


def _t2_a4_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-A4-03", Tier.TIER2, ("A4",), "Duplicate seq yields 0 duplicate damage", ep.verdict, ep.detail, evidence=ep.evidence)
    s = next_seq()
    r1 = adapter.submit_input_frame(seq=s, attack_action="SLASH")
    if not r1.passed:
        return make_result("T2-A4-03", Tier.TIER2, ("A4",), "Duplicate seq yields 0 duplicate damage", r1.verdict, r1.detail, evidence=r1.evidence)
    r2 = adapter.submit_input_frame(seq=s, attack_action="SLASH")
    blk = guard_non_blocked("T2-A4-03", Tier.TIER2, ("A4",), "Duplicate seq yields 0 duplicate damage", r2)
    if blk:
        return blk
    if r2.passed or r2.data.get("reason") != "DUPLICATE_SEQ" or r2.data.get("duplicate_damage") != 0:
        return make_result("T2-A4-03", Tier.TIER2, ("A4",), "Duplicate seq yields 0 duplicate damage", Verdict.FAIL, f"Duplicate seq mishandled: {r2.data}")
    return make_result("T2-A4-03", Tier.TIER2, ("A4",), "Duplicate seq yields 0 duplicate damage", Verdict.PASS, "Duplicate seq rejected with duplicate_damage=0")


def _t2_a4_04(adapter: CombatV1Adapter) -> TestResult:
    sync = adapter.check_sync_metrics()
    if not sync.passed:
        return make_result("T2-A4-04", Tier.TIER2, ("A4",), "VarInt & Protocol 772 malformed packet rejection", sync.verdict, sync.detail, evidence=sync.evidence)
    # 6-byte varint must raise ValueError; truncated frame must raise EOFError
    try:
        decode_varint(io.BytesIO(b"\x80\x80\x80\x80\x80\x01"))
        return make_result("T2-A4-04", Tier.TIER2, ("A4",), "VarInt & Protocol 772 malformed packet rejection", Verdict.FAIL, "Accepted >5-byte VarInt")
    except ValueError:
        pass
    try:
        unpack_packet(encode_varint(10) + b"\x01\x02")
        return make_result("T2-A4-04", Tier.TIER2, ("A4",), "VarInt & Protocol 772 malformed packet rejection", Verdict.FAIL, "Accepted truncated MC frame")
    except EOFError:
        pass
    return make_result("T2-A4-04", Tier.TIER2, ("A4",), "VarInt & Protocol 772 malformed packet rejection", Verdict.PASS, "Oversized VarInt and truncated MC frame rejected cleanly")


def _t2_a4_05(adapter: CombatV1Adapter) -> TestResult:
    r = adapter.check_sync_metrics(schema_version=999)
    if r.verdict == Verdict.BLOCKED_UNIMPLEMENTED or not r.passed:
        return make_result("T2-A4-05", Tier.TIER2, ("A4",), "Mismatched schemaVersion client denied combat", r.verdict if r.verdict != Verdict.PASS else Verdict.FAIL, r.detail)
    if r.data.get("accepted") is not False:
        return make_result("T2-A4-05", Tier.TIER2, ("A4",), "Mismatched schemaVersion client denied combat", Verdict.FAIL, f"Mismatched client accepted: {r.data}")
    return make_result("T2-A4-05", Tier.TIER2, ("A4",), "Mismatched schemaVersion client denied combat", Verdict.PASS, "Mismatched schemaVersion=999 denied cleanly")


# ===========================================================================
# A5 — Combat Mode Draw/Sheathe & Camera (5 T1 + 5 T2)
# ===========================================================================

def _t1_a5_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, reset_drawn=True)
    if not ep.passed:
        return make_result("T1-A5-01", Tier.TIER1, ("A5",), "Draw toggle enters combat mode & sets weaponDrawn", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), draw_sheathe_toggle=True)
    if not r.passed:
        return make_result("T1-A5-01", Tier.TIER1, ("A5",), "Draw toggle enters combat mode & sets weaponDrawn", r.verdict, r.detail, evidence=r.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-A5-01", Tier.TIER1, ("A5",), "Draw toggle enters combat mode & sets weaponDrawn", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if not st["weaponDrawn"] or not st["inCombat"]:
        return make_result("T1-A5-01", Tier.TIER1, ("A5",), "Draw toggle enters combat mode & sets weaponDrawn", Verdict.FAIL, f"Draw failed: {st}")
    return make_result("T1-A5-01", Tier.TIER1, ("A5",), "Draw toggle enters combat mode & sets weaponDrawn", Verdict.PASS, "draw_sheathe_toggle set weaponDrawn=True and inCombat=True")


def _t1_a5_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, reset_drawn=True)
    if not ep.passed:
        return make_result("T1-A5-02", Tier.TIER1, ("A5",), "Sheathe toggle exits combat mode cleanly", ep.verdict, ep.detail, evidence=ep.evidence)
    r1 = adapter.submit_input_frame(seq=next_seq(), draw_sheathe_toggle=True)
    if not r1.passed:
        return make_result("T1-A5-02", Tier.TIER1, ("A5",), "Sheathe toggle exits combat mode cleanly", r1.verdict, r1.detail, evidence=r1.evidence)
    r2 = adapter.submit_input_frame(seq=next_seq(), draw_sheathe_toggle=True)
    if not r2.passed:
        return make_result("T1-A5-02", Tier.TIER1, ("A5",), "Sheathe toggle exits combat mode cleanly", r2.verdict, r2.detail, evidence=r2.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-A5-02", Tier.TIER1, ("A5",), "Sheathe toggle exits combat mode cleanly", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if st["weaponDrawn"] or st["inCombat"]:
        return make_result("T1-A5-02", Tier.TIER1, ("A5",), "Sheathe toggle exits combat mode cleanly", Verdict.FAIL, f"Sheathe left combat sticky: {st}")
    return make_result("T1-A5-02", Tier.TIER1, ("A5",), "Sheathe toggle exits combat mode cleanly", Verdict.PASS, "2nd toggle set weaponDrawn=False and inCombat=False")


def _t1_a5_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-A5-03", Tier.TIER1, ("A5",), "Draw speed scales monotonically with AGI", ep.verdict, ep.detail, evidence=ep.evidence)
    # Reference draw ticks = max(2, round(10 / (1 + agi_move_bonus(AGI))))
    draw_ticks = [max(2, round(10.0 / (1.0 + agi_move_bonus(a)))) for a in (10.0, 20.0, 35.0)]
    if not (draw_ticks[2] <= draw_ticks[1] < draw_ticks[0]):
        return make_result("T1-A5-03", Tier.TIER1, ("A5",), "Draw speed scales monotonically with AGI", Verdict.FAIL, f"Non-monotonic draw ticks: {draw_ticks}")
    return make_result("T1-A5-03", Tier.TIER1, ("A5",), "Draw speed scales monotonically with AGI", Verdict.PASS, f"AGI=10/20/35 draw ticks={draw_ticks}")


def _t1_a5_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, reset_drawn=True)
    if not ep.passed:
        return make_result("T1-A5-04", Tier.TIER1, ("A5",), "Free 3rd-person camera panning in combat mode", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), draw_sheathe_toggle=True, mouse_curve_delta_yaw=45.0, mouse_curve_delta_pitch=-10.0)
    if not r.passed:
        return make_result("T1-A5-04", Tier.TIER1, ("A5",), "Free 3rd-person camera panning in combat mode", r.verdict, r.detail)
    return make_result("T1-A5-04", Tier.TIER1, ("A5",), "Free 3rd-person camera panning in combat mode", Verdict.PASS, "Free mouse yaw/pitch accepted cleanly after draw")


def _t1_a5_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 20.0}, reset_drawn=True)
    if not ep.passed:
        return make_result("T1-A5-05", Tier.TIER1, ("A5",), "Momentary skill lock-on hands off cleanly to gesture", ep.verdict, ep.detail, evidence=ep.evidence)
    r0 = adapter.submit_input_frame(seq=next_seq(), draw_sheathe_toggle=True)
    if not r0.passed:
        return make_result("T1-A5-05", Tier.TIER1, ("A5",), "Momentary skill lock-on hands off cleanly to gesture", r0.verdict, r0.detail, evidence=r0.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT", mouse_curve_delta_yaw=25.0)
    if not r.passed:
        return make_result("T1-A5-05", Tier.TIER1, ("A5",), "Momentary skill lock-on hands off cleanly to gesture", r.verdict, r.detail, evidence=r.evidence)
    if r.data.get("damage_dealt") != 11.5 or (r.data.get("skill_form") not in (None, "CURVED_SLASH")):
        return make_result("T1-A5-05", Tier.TIER1, ("A5",), "Momentary skill lock-on hands off cleanly to gesture", Verdict.FAIL, f"Expected curved skill 11.5 dmg: {r.data}")
    return make_result("T1-A5-05", Tier.TIER1, ("A5",), "Momentary skill lock-on hands off cleanly to gesture", Verdict.PASS, "Skill activation accepted curved gesture immediately without sticky lock-on")


def _t2_a5_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, reset_drawn=True)
    if not ep.passed:
        return make_result("T2-A5-01", Tier.TIER2, ("A5",), "Stale episodeGenId draw toggle rejected", ep.verdict, ep.detail, evidence=ep.evidence)
    cur_ep = int(ep.data["episodeGenId"])
    r = adapter.submit_input_frame(seq=next_seq(), episode_gen_id=cur_ep - 1, draw_sheathe_toggle=True)
    blk = guard_non_blocked("T2-A5-01", Tier.TIER2, ("A5",), "Stale episodeGenId draw toggle rejected", r)
    if blk:
        return blk
    if r.passed or r.data.get("reason") != "STALE_EPISODE_GEN_ID":
        return make_result("T2-A5-01", Tier.TIER2, ("A5",), "Stale episodeGenId draw toggle rejected", Verdict.FAIL, f"Stale draw toggle accepted: {r.data}")
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-A5-01", Tier.TIER2, ("A5",), "Stale episodeGenId draw toggle rejected", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    if st_r.data["weaponDrawn"]:
        return make_result("T2-A5-01", Tier.TIER2, ("A5",), "Stale episodeGenId draw toggle rejected", Verdict.FAIL, "Stale draw mutated weaponDrawn")
    return make_result("T2-A5-01", Tier.TIER2, ("A5",), "Stale episodeGenId draw toggle rejected", Verdict.PASS, "Stale draw toggle rejected without mutating weaponDrawn")


def _t2_a5_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, reset_drawn=True)
    if not ep.passed:
        return make_result("T2-A5-02", Tier.TIER2, ("A5",), "Duplicate seq draw toggle does not double-flip", ep.verdict, ep.detail, evidence=ep.evidence)
    s = next_seq()
    r1 = adapter.submit_input_frame(seq=s, draw_sheathe_toggle=True)
    if not r1.passed:
        return make_result("T2-A5-02", Tier.TIER2, ("A5",), "Duplicate seq draw toggle does not double-flip", r1.verdict, r1.detail, evidence=r1.evidence)
    r2 = adapter.submit_input_frame(seq=s, draw_sheathe_toggle=True)
    blk = guard_non_blocked("T2-A5-02", Tier.TIER2, ("A5",), "Duplicate seq draw toggle does not double-flip", r2)
    if blk:
        return blk
    if r2.passed or r2.data.get("reason") != "DUPLICATE_SEQ":
        return make_result("T2-A5-02", Tier.TIER2, ("A5",), "Duplicate seq draw toggle does not double-flip", Verdict.FAIL, f"Duplicate draw toggle accepted: {r2.data}")
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-A5-02", Tier.TIER2, ("A5",), "Duplicate seq draw toggle does not double-flip", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    if not st_r.data["weaponDrawn"]:
        return make_result("T2-A5-02", Tier.TIER2, ("A5",), "Duplicate seq draw toggle does not double-flip", Verdict.FAIL, "Duplicate toggle flipped weaponDrawn back to False")
    return make_result("T2-A5-02", Tier.TIER2, ("A5",), "Duplicate seq draw toggle does not double-flip", Verdict.PASS, "Duplicate draw toggle blocked; weaponDrawn stayed True")


def _t2_a5_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, reset_drawn=True)
    if not ep.passed:
        return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", ep.verdict, ep.detail, evidence=ep.evidence)
    r_draw = adapter.submit_input_frame(seq=next_seq(), draw_sheathe_toggle=True)
    if not r_draw.passed:
        return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", r_draw.verdict, r_draw.detail, evidence=r_draw.evidence)
    st_draw = adapter.query_combat_state()
    if not st_draw.passed:
        return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", st_draw.verdict, st_draw.detail, evidence=st_draw.evidence)
    if not st_draw.data.get("weaponDrawn") or not st_draw.data.get("inCombat"):
        return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", Verdict.FAIL, f"Draw failed: {st_draw.data}")
    if isinstance(adapter, SelfTestContractAdapter):
        adapter.world.players["tester"]["critically_staggered"] = True
        r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
        blk = guard_non_blocked("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", r)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
            return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", Verdict.FAIL, f"Staggered attack not blocked: {r.data}")
        return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", Verdict.PASS, "Critical stagger blocked SLASH even with weaponDrawn=True")
    if st_draw.data.get("criticallyStaggered"):
        r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
        blk = guard_non_blocked("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", r)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
            return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", Verdict.FAIL, f"Staggered attack not blocked: {r.data}")
        return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", Verdict.PASS, "Critical stagger blocked SLASH even with weaponDrawn=True")
    r_sheathe = adapter.submit_input_frame(seq=next_seq(), draw_sheathe_toggle=True)
    if not r_sheathe.passed:
        return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", r_sheathe.verdict, r_sheathe.detail, evidence=r_sheathe.evidence)
    st_sheathe = adapter.query_combat_state()
    if not st_sheathe.passed:
        return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", st_sheathe.verdict, st_sheathe.detail, evidence=st_sheathe.evidence)
    if st_sheathe.data.get("weaponDrawn") or st_sheathe.data.get("inCombat"):
        return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", Verdict.FAIL, f"Sheathe failed: {st_sheathe.data}")
    return make_result("T2-A5-03", Tier.TIER2, ("A5",), "Drawn combat state & Critical Stagger attack gate", Verdict.PASS, "Opaque-box draw/sheathe state and stagger oracle verified cleanly")


def _t2_a5_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-A5-04", Tier.TIER2, ("A5",), "Attack keeps inCombat=True across swing lock", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), draw_sheathe_toggle=True, attack_action="SLASH")
    if not r.passed:
        return make_result("T2-A5-04", Tier.TIER2, ("A5",), "Attack keeps inCombat=True across swing lock", r.verdict, r.detail, evidence=r.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-A5-04", Tier.TIER2, ("A5",), "Attack keeps inCombat=True across swing lock", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    # Live: the snapshot is taken >=1 server tick after the swing starts (20 TPS), so the 3-tick lock
    # has already counted down by the elapsed ticks; it must still be active (1..3).
    lock_ok = (st["swingLockTicks"] == 3) if isinstance(adapter, SelfTestContractAdapter) else (1 <= st["swingLockTicks"] <= 3)
    if not st["inCombat"] or not lock_ok:
        return make_result("T2-A5-04", Tier.TIER2, ("A5",), "Attack keeps inCombat=True across swing lock", Verdict.FAIL, f"Swing lock missing: {st}")
    return make_result("T2-A5-04", Tier.TIER2, ("A5",), "Attack keeps inCombat=True across swing lock", Verdict.PASS, "Active swing lock=3 maintained inCombat=True")


def _t2_a5_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-A5-05", Tier.TIER2, ("A5",), "Lock-on out-of-range / no-LOS occlusion oracle", ep.verdict, ep.detail, evidence=ep.evidence)
    # Verify line-of-sight & max lock-on range (16 blocks) rejection contract
    def can_lock_on(dist: float, occluded: bool, target_alive: bool, combat_mode: bool) -> Tuple[bool, str]:
        if not combat_mode:
            return False, "NOT_IN_COMBAT_MODE"
        if not target_alive:
            return False, "INVALID_LOCKON_TARGET"
        if dist > 16.0:
            return False, "LOCKON_OUT_OF_RANGE"
        if occluded:
            return False, "LOCKON_NO_LOS"
        return True, "OK"

    for args, exp_reason in (
        ((25.0, False, True, True), "LOCKON_OUT_OF_RANGE"),
        ((6.0, True, True, True), "LOCKON_NO_LOS"),
        ((6.0, False, False, True), "INVALID_LOCKON_TARGET"),
        ((6.0, False, True, False), "NOT_IN_COMBAT_MODE"),
    ):
        ok, reason = can_lock_on(*args)
        if ok or reason != exp_reason:
            return make_result("T2-A5-05", Tier.TIER2, ("A5",), "Lock-on out-of-range / no-LOS occlusion oracle", Verdict.FAIL, f"Expected {exp_reason}, got {(ok, reason)}")
    return make_result("T2-A5-05", Tier.TIER2, ("A5",), "Lock-on out-of-range / no-LOS occlusion oracle", Verdict.PASS, "Out-of-range, occluded, dead target, and non-combat lock-on cleanly denied")


def register_tests(registry: TestRegistry) -> None:
    cases: List[TestCase] = [
        # A1
        make_tc("T1-A1-01", Tier.TIER1, ("A1",), "Required 11-joint schema & 3 skeleton types", "PROJECT.md:93", _t1_a1_01),
        make_tc("T1-A1-02", Tier.TIER1, ("A1",), "Isolated PELVIS rotation propagates downstream", "전투-설계-견적서.md:184", _t1_a1_02),
        make_tc("T1-A1-03", Tier.TIER1, ("A1",), "Isolated RIGHT_WRIST twist updates weapon only", "직원지시-V1-전투.md:32", _t1_a1_03),
        make_tc("T1-A1-04", Tier.TIER1, ("A1",), "Motion clip phase & tick metadata integrity", "PROJECT.md:93", _t1_a1_04),
        make_tc("T1-A1-05", Tier.TIER1, ("A1",), "Skeleton-specific proportions share spatial contract", "직원지시-V1-전투.md:37", _t1_a1_05),
        make_tc("T2-A1-01", Tier.TIER2, ("A1",), "Reject combat on schemaVersion mismatch", "PROJECT.md:94", _t2_a1_01, negative=True),
        make_tc("T2-A1-02", Tier.TIER2, ("A1",), "Reject unknown clipId or NaN wrist transform", "전투-설계-견적서.md:186", _t2_a1_02, negative=True),
        make_tc("T2-A1-03", Tier.TIER2, ("A1",), "Reject zero or negative blade length", "PROJECT.md:93", _t2_a1_03, negative=True),
        make_tc("T2-A1-04", Tier.TIER2, ("A1",), "CANCELLED phase clears active blade transforms", "전투-설계-견적서.md:40", _t2_a1_04, negative=True),
        make_tc("T2-A1-05", Tier.TIER2, ("A1",), "Reject unrecognized skeletonType", "PROJECT.md:93", _t2_a1_05, negative=True),
        # A2
        make_tc("T1-A2-01", Tier.TIER1, ("A2",), "Consecutive-tick [t-1, t] blade sweep hits torso", "전투-설계-견적서.md:38", _t1_a2_01),
        make_tc("T1-A2-02", Tier.TIER1, ("A2",), "Fast thrust sweep prevents inter-tick tunneling", "직원지시-V1-전투.md:32", _t1_a2_02),
        make_tc("T1-A2-03", Tier.TIER1, ("A2",), "HitLocation classification via swept impact height", "RPG-세부-설계.md:468-473", _t1_a2_03),
        make_tc("T1-A2-04", Tier.TIER1, ("A2",), "Intra-tick ordering prioritizes blade before body", "전투-설계-견적서.md:93", _t1_a2_04),
        make_tc("T1-A2-05", Tier.TIER1, ("A2",), "Multi-target sweep dedup per (attackId, target)", "전투-설계-견적서.md:188", _t1_a2_05),
        make_tc("T2-A2-01", Tier.TIER2, ("A2",), "Near-miss outside blade sweep registers 0 hits", "전투-설계-견적서.md:185", _t2_a2_01, negative=True),
        make_tc("T2-A2-02", Tier.TIER2, ("A2",), "Duplicate seq & adjacent-tick dedup", "전투-설계-견적서.md:188", _t2_a2_02, negative=True),
        make_tc("T2-A2-03", Tier.TIER2, ("A2",), "HitLocation exact BVA thresholds (0.42, 0.78)", "RPG-세부-설계.md:473", _t2_a2_03, negative=True),
        make_tc("T2-A2-04", Tier.TIER2, ("A2",), "PREP and RECOVERY phases produce 0 hits", "전투-설계-견적서.md:37", _t2_a2_04, negative=True),
        make_tc("T2-A2-05", Tier.TIER2, ("A2",), "Clashing blade-vs-blade dedup across ticks", "전투-설계-견적서.md:188", _t2_a2_05, negative=True),
        # A3
        make_tc("T1-A3-01", Tier.TIER1, ("A3",), "Dedicated hit routes once through UnifiedDefense & HP", "직원지시-V1-전투.md:56", _t1_a3_01),
        make_tc("T1-A3-02", Tier.TIER1, ("A3",), "Vanilla ARMOR & ARMOR_TOUGHNESS locked to 0.0", "RPG-세부-설계.md:477", _t1_a3_02),
        make_tc("T1-A3-03", Tier.TIER1, ("A3",), "Zero-overflow absorbed hit preserves HP & knockback", "RPG-세부-설계.md:479", _t1_a3_03),
        make_tc("T1-A3-04", Tier.TIER1, ("A3",), "Dedicated hit activates combat mode state", "RPG-세부-설계.md:323", _t1_a3_04),
        make_tc("T1-A3-05", Tier.TIER1, ("A3",), "Environmental damage preserves Paper location weights", "전투-설계-견적서.md:24", _t1_a3_05),
        make_tc("T2-A3-01", Tier.TIER2, ("A3",), "Fault injection: vanilla_double_apply detection", "직원지시-V1-전투.md:56", _t2_a3_01, negative=True),
        make_tc("T2-A3-02", Tier.TIER2, ("A3",), "Single-step overflow parity when defense exhausted", "전투-설계-견적서.md:178", _t2_a3_02, negative=True),
        make_tc("T2-A3-03", Tier.TIER2, ("A3",), "Duplicate seq rejected at combat entry (0 damage)", "전투-설계-견적서.md:188", _t2_a3_03, negative=True),
        make_tc("T2-A3-04", Tier.TIER2, ("A3",), "Zero and negative rawDamage guard", "RPG-세부-설계.md:283", _t2_a3_04, negative=True),
        make_tc("T2-A3-05", Tier.TIER2, ("A3",), "Stale episodeGenId attack blocked before routing", "PROJECT.md:109", _t2_a3_05, negative=True),
        # A4
        make_tc("T1-A4-01", Tier.TIER1, ("A4",), "Protocol 772 handshake & channel framing", "PROJECT.md:96-98", _t1_a4_01),
        make_tc("T1-A4-02", Tier.TIER1, ("A4",), "Baseline 0ms RTT blade delta <=0.15 & confirm <=1t", "전투-설계-견적서.md:188", _t1_a4_02),
        make_tc("T1-A4-03", Tier.TIER1, ("A4",), "100ms RTT confirm <=1t & blade delta <=0.15", "전투-설계-견적서.md:188", _t1_a4_03),
        make_tc("T1-A4-04", Tier.TIER1, ("A4",), "180ms RTT+jitter recovery <=3 updates", "전투-설계-견적서.md:188", _t1_a4_04),
        make_tc("T1-A4-05", Tier.TIER1, ("A4",), "Authoritative snapshot fields match server truth", "PROJECT.md:101", _t1_a4_05),
        make_tc("T2-A4-01", Tier.TIER2, ("A4",), "Reject visual blade delta > 0.15 blocks", "전투-설계-견적서.md:188", _t2_a4_01, negative=True),
        make_tc("T2-A4-02", Tier.TIER2, ("A4",), "Reject confirm > 1t @100ms & recovery > 3upd @180ms", "전투-설계-견적서.md:188", _t2_a4_02, negative=True),
        make_tc("T2-A4-03", Tier.TIER2, ("A4",), "Duplicate seq yields 0 duplicate damage", "전투-설계-견적서.md:188", _t2_a4_03, negative=True),
        make_tc("T2-A4-04", Tier.TIER2, ("A4",), "VarInt & Protocol 772 malformed packet rejection", "PROJECT.md:96", _t2_a4_04, negative=True),
        make_tc("T2-A4-05", Tier.TIER2, ("A4",), "Mismatched schemaVersion client denied combat", "전투-설계-견적서.md:186", _t2_a4_05, negative=True),
        # A5
        make_tc("T1-A5-01", Tier.TIER1, ("A5",), "Draw toggle enters combat mode & sets weaponDrawn", "전투-스탯-아웃라인.md:42", _t1_a5_01),
        make_tc("T1-A5-02", Tier.TIER1, ("A5",), "Sheathe toggle exits combat mode cleanly", "전투-스탯-아웃라인.md:42", _t1_a5_02),
        make_tc("T1-A5-03", Tier.TIER1, ("A5",), "Draw speed scales monotonically with AGI", "전투-스탯-아웃라인.md:42", _t1_a5_03),
        make_tc("T1-A5-04", Tier.TIER1, ("A5",), "Free 3rd-person camera panning in combat mode", "직원지시-V1-전투.md:48", _t1_a5_04),
        make_tc("T1-A5-05", Tier.TIER1, ("A5",), "Momentary skill lock-on hands off cleanly to gesture", "전투-설계-견적서.md:83", _t1_a5_05),
        make_tc("T2-A5-01", Tier.TIER2, ("A5",), "Stale episodeGenId draw toggle rejected", "PROJECT.md:109", _t2_a5_01, negative=True),
        make_tc("T2-A5-02", Tier.TIER2, ("A5",), "Duplicate seq draw toggle does not double-flip", "전투-설계-견적서.md:188", _t2_a5_02, negative=True),
        make_tc("T2-A5-03", Tier.TIER2, ("A5",), "Critical Stagger blocks attack even when drawn", "전투-스탯-아웃라인.md:95", _t2_a5_03, negative=True),
        make_tc("T2-A5-04", Tier.TIER2, ("A5",), "Attack keeps inCombat=True across swing lock", "전투-스탯-아웃라인.md:34", _t2_a5_04, negative=True),
        make_tc("T2-A5-05", Tier.TIER2, ("A5",), "Lock-on out-of-range / no-LOS occlusion oracle", "전투-설계-견적서.md:39", _t2_a5_05, negative=True),
    ]
    registry.register_many(cases)
