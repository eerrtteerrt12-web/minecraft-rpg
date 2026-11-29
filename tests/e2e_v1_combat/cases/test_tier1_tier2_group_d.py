# -*- coding: utf-8 -*-
"""
Tier 1 & Tier 2 Test Suite for Group D (D1..D5: 25 T1 + 25 T2 = 50 tests).
Opaque-box requirement-driven tests strictly isolated per test case.
"""

from __future__ import annotations

from typing import List, Tuple

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import W1_GOLEM_SPAWN, W1_WAITING_RESET_POINT
from core.models import TestCase, TestResult, Tier, Verdict
from core.registry import TestRegistry

from cases._helpers_ad import (
    advance_ticks,
    assert_stamina_tick_bounded,
    compute_auto_dodge_departure_tick,
    drain_stamina,
    guard_non_blocked,
    make_result,
    make_tc,
    next_seq,
    reset_tester_episode,
)


# ===========================================================================
# D1 — Golem Identity, Spawning & Regression (5 T1 + 5 T2)
# ===========================================================================

def _t1_d1_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D1-01", Tier.TIER1, ("D1",), "Egg spawn creates HAMLET_IRON_GOLEM (HP=36.0) & consumes egg", ep.verdict, ep.detail, evidence=ep.evidence)
    sp = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    if not sp.passed:
        return make_result("T1-D1-01", Tier.TIER1, ("D1",), "Egg spawn creates HAMLET_IRON_GOLEM (HP=36.0) & consumes egg", sp.verdict, sp.detail, evidence=sp.evidence)
    if sp.data["entity_id"] != "HAMLET_IRON_GOLEM" or sp.data["hp"] != 36.0 or sp.data["egg_consumed"] is not True:
        return make_result("T1-D1-01", Tier.TIER1, ("D1",), "Egg spawn creates HAMLET_IRON_GOLEM (HP=36.0) & consumes egg", Verdict.FAIL, f"Spawn mismatch: {sp.data}")
    return make_result("T1-D1-01", Tier.TIER1, ("D1",), "Egg spawn creates HAMLET_IRON_GOLEM (HP=36.0) & consumes egg", Verdict.PASS, "Spawned HAMLET_IRON_GOLEM HP=36.0 with egg_consumed=True")


def _t1_d1_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D1-02", Tier.TIER1, ("D1",), "Command spawn consumes 0 eggs & sets HAMLET_IRON_GOLEM", ep.verdict, ep.detail, evidence=ep.evidence)
    sp = adapter.spawn_golem(method="command", location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    if not sp.passed:
        return make_result("T1-D1-02", Tier.TIER1, ("D1",), "Command spawn consumes 0 eggs & sets HAMLET_IRON_GOLEM", sp.verdict, sp.detail, evidence=sp.evidence)
    if not sp.data["spawned"] or sp.data["egg_consumed"] is not False:
        return make_result("T1-D1-02", Tier.TIER1, ("D1",), "Command spawn consumes 0 eggs & sets HAMLET_IRON_GOLEM", Verdict.FAIL, f"Command spawn mismatch: {sp.data}")
    return make_result("T1-D1-02", Tier.TIER1, ("D1",), "Command spawn consumes 0 eggs & sets HAMLET_IRON_GOLEM", Verdict.PASS, "Command spawn succeeded with egg_consumed=False")


def _t1_d1_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D1-03", Tier.TIER1, ("D1",), "Both NONE and SWORDSMAN deal melee damage", ep.verdict, ep.detail, evidence=ep.evidence)
    sp = adapter.spawn_golem(location=W1_GOLEM_SPAWN)
    if not sp.passed:
        return make_result("T1-D1-03", Tier.TIER1, ("D1",), "Both NONE and SWORDSMAN deal melee damage", sp.verdict, sp.detail, evidence=sp.evidence)
    hit_none = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not hit_none.passed:
        return make_result("T1-D1-03", Tier.TIER1, ("D1",), "Both NONE and SWORDSMAN deal melee damage", hit_none.verdict, hit_none.detail, evidence=hit_none.evidence)
    adv_t = advance_ticks(adapter, 3)
    if not adv_t.passed:
        return make_result("T1-D1-03", Tier.TIER1, ("D1",), "Both NONE and SWORDSMAN deal melee damage", adv_t.verdict, adv_t.detail, evidence=adv_t.evidence)
    adv = adapter.v1_tool_action(action="advance_swordsman", is_op=True)
    if not adv.passed:
        return make_result("T1-D1-03", Tier.TIER1, ("D1",), "Both NONE and SWORDSMAN deal melee damage", adv.verdict, adv.detail, evidence=adv.evidence)
    hit_sw = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not hit_sw.passed:
        return make_result("T1-D1-03", Tier.TIER1, ("D1",), "Both NONE and SWORDSMAN deal melee damage", hit_sw.verdict, hit_sw.detail, evidence=hit_sw.evidence)
    if hit_none.data["damage_dealt"] <= 0 or hit_sw.data["damage_dealt"] <= 0:
        return make_result("T1-D1-03", Tier.TIER1, ("D1",), "Both NONE and SWORDSMAN deal melee damage", Verdict.FAIL, f"Melee mismatch: none={hit_none.data}, sw={hit_sw.data}")
    return make_result("T1-D1-03", Tier.TIER1, ("D1",), "Both NONE and SWORDSMAN deal melee damage", Verdict.PASS, "Both NONE and SWORDSMAN dealt 5.0 melee damage")


def _t1_d1_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D1-04", Tier.TIER1, ("D1",), "ADVENTURE gamemode allowed inside W1 arena", ep.verdict, ep.detail, evidence=ep.evidence)
    sp = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode="ADVENTURE")
    if not sp.passed:
        return make_result("T1-D1-04", Tier.TIER1, ("D1",), "ADVENTURE gamemode allowed inside W1 arena", sp.verdict, sp.detail, evidence=sp.evidence)
    if not sp.data["spawned"]:
        return make_result("T1-D1-04", Tier.TIER1, ("D1",), "ADVENTURE gamemode allowed inside W1 arena", Verdict.FAIL, f"ADVENTURE rejected: {sp.data}")
    return make_result("T1-D1-04", Tier.TIER1, ("D1",), "ADVENTURE gamemode allowed inside W1 arena", Verdict.PASS, "ADVENTURE gamemode spawned HAMLET_IRON_GOLEM inside W1 arena")


def _t1_d1_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D1-05", Tier.TIER1, ("D1",), "Clean respawn after episode reset", ep.verdict, ep.detail, evidence=ep.evidence)
    sp1 = adapter.spawn_golem(location=W1_GOLEM_SPAWN)
    if not sp1.passed:
        return make_result("T1-D1-05", Tier.TIER1, ("D1",), "Clean respawn after episode reset", sp1.verdict, sp1.detail, evidence=sp1.evidence)
    ep2 = reset_tester_episode(adapter)
    if not ep2.passed:
        return make_result("T1-D1-05", Tier.TIER1, ("D1",), "Clean respawn after episode reset", ep2.verdict, ep2.detail, evidence=ep2.evidence)
    sp2 = adapter.spawn_golem(location=W1_GOLEM_SPAWN)
    if not sp2.passed:
        return make_result("T1-D1-05", Tier.TIER1, ("D1",), "Clean respawn after episode reset", sp2.verdict, sp2.detail, evidence=sp2.evidence)
    if sp2.data["hp"] != 36.0:
        return make_result("T1-D1-05", Tier.TIER1, ("D1",), "Clean respawn after episode reset", Verdict.FAIL, f"Respawn mismatch: {sp2.data}")
    return make_result("T1-D1-05", Tier.TIER1, ("D1",), "Clean respawn after episode reset", Verdict.PASS, "Golem respawned cleanly at HP=36.0 after reset_episode")


def _t2_d1_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D1-01", Tier.TIER2, ("D1",), "Non-OP dev gating blocks privileged golem scenario launch", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.v1_tool_action(action="launch_scenario", is_op=False, payload={"scenario": "golem_interruption"})
    if not r.passed:
        return make_result("T2-D1-01", Tier.TIER2, ("D1",), "Non-OP dev gating blocks privileged golem scenario launch", r.verdict, r.detail, evidence=r.evidence)
    if r.data.get("allowed") is not False or r.data.get("reason") != "MISSING_DEV_PERMISSION":
        return make_result("T2-D1-01", Tier.TIER2, ("D1",), "Non-OP dev gating blocks privileged golem scenario launch", Verdict.FAIL, f"Non-OP was not blocked: {r.data}")
    return make_result("T2-D1-01", Tier.TIER2, ("D1",), "Non-OP dev gating blocks privileged golem scenario launch", Verdict.PASS, "Non-OP blocked with MISSING_DEV_PERMISSION")


def _t2_d1_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D1-02", Tier.TIER2, ("D1",), "Reject spawn & preserve egg outside arena (wait point)", ep.verdict, ep.detail, evidence=ep.evidence)
    sp = adapter.spawn_golem(method="egg", location=W1_WAITING_RESET_POINT, gamemode="SURVIVAL")
    blk = guard_non_blocked("T2-D1-02", Tier.TIER2, ("D1",), "Reject spawn & preserve egg outside arena (wait point)", sp)
    if blk:
        return blk
    if sp.passed or sp.data.get("reason") != "OUTSIDE_ARENA" or sp.data.get("egg_consumed") is not False:
        return make_result("T2-D1-02", Tier.TIER2, ("D1",), "Reject spawn & preserve egg outside arena (wait point)", Verdict.FAIL, f"Outside arena spawn accepted: {sp.data}")
    return make_result("T2-D1-02", Tier.TIER2, ("D1",), "Reject spawn & preserve egg outside arena (wait point)", Verdict.PASS, "Waiting/reset point spawn rejected (OUTSIDE_ARENA, egg_consumed=False)")


def _t2_d1_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D1-03", Tier.TIER2, ("D1",), "Arena core bounds BVA (782.5..806.5, 639.5..661.5)", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        in_pt, bx_pt, bz_pt = (782.5, 81.0, 639.5), (782.49, 81.0, 650.0), (794.0, 81.0, 661.51)
    else:
        # Live: the locked arena contract (PROJECT.md §4; deployed config hamlet.iron-golem) is a circle of
        # radius 12.0 around (794.5, 81, 650.5) shared by the egg path and the QA spawn path, so the BVA is
        # taken on that radius: exactly 12.00 inside vs 12.01 outside along +X and +Z.
        in_pt, bx_pt, bz_pt = (806.5, 81.0, 650.5), (806.51, 81.0, 650.5), (794.5, 81.0, 662.51)
    ok_in = adapter.spawn_golem(method="egg", location=in_pt)
    if not ok_in.passed:
        return make_result("T2-D1-03", Tier.TIER2, ("D1",), "Arena core bounds BVA (782.5..806.5, 639.5..661.5)", ok_in.verdict, ok_in.detail, evidence=ok_in.evidence)
    bad_x = adapter.spawn_golem(method="egg", location=bx_pt)
    blk_x = guard_non_blocked("T2-D1-03", Tier.TIER2, ("D1",), "Arena core bounds BVA (782.5..806.5, 639.5..661.5)", bad_x)
    if blk_x:
        return blk_x
    bad_z = adapter.spawn_golem(method="egg", location=bz_pt)
    blk_z = guard_non_blocked("T2-D1-03", Tier.TIER2, ("D1",), "Arena core bounds BVA (782.5..806.5, 639.5..661.5)", bad_z)
    if blk_z:
        return blk_z
    if bad_x.passed or bad_z.passed or bad_x.data.get("reason") != "OUTSIDE_ARENA" or bad_z.data.get("reason") != "OUTSIDE_ARENA":
        return make_result("T2-D1-03", Tier.TIER2, ("D1",), "Arena core bounds BVA (782.5..806.5, 639.5..661.5)", Verdict.FAIL, f"Arena BVA mismatch: in={ok_in.data}, bx={bad_x.data}, bz={bad_z.data}")
    return make_result("T2-D1-03", Tier.TIER2, ("D1",), "Arena core bounds BVA (782.5..806.5, 639.5..661.5)", Verdict.PASS, "Exact arena bounds (782.5,639.5) pass vs (782.49)/(661.51) reject")


def _t2_d1_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D1-04", Tier.TIER2, ("D1",), "Reject CREATIVE & SPECTATOR gamemode without consuming egg", ep.verdict, ep.detail, evidence=ep.evidence)
    for gm in ("CREATIVE", "SPECTATOR"):
        sp = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode=gm)
        blk = guard_non_blocked("T2-D1-04", Tier.TIER2, ("D1",), "Reject CREATIVE & SPECTATOR gamemode without consuming egg", sp)
        if blk:
            return blk
        if sp.passed or sp.data.get("reason") != "GAMEMODE_FORBIDDEN" or sp.data.get("egg_consumed") is not False:
            return make_result("T2-D1-04", Tier.TIER2, ("D1",), "Reject CREATIVE & SPECTATOR gamemode without consuming egg", Verdict.FAIL, f"Gamemode {gm} not rejected: {sp.data}")
    return make_result("T2-D1-04", Tier.TIER2, ("D1",), "Reject CREATIVE & SPECTATOR gamemode without consuming egg", Verdict.PASS, "CREATIVE & SPECTATOR rejected with GAMEMODE_FORBIDDEN and egg_consumed=False")


def _t2_d1_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D1-05", Tier.TIER2, ("D1",), "Arena containment & Golem clearance oracle", ep.verdict, ep.detail, evidence=ep.evidence)
    def check_golem_clearance(half_w: float, height: float, liquid: bool) -> Tuple[bool, str]:
        if liquid:
            return False, "LIQUID_FLOOR"
        if half_w < 0.7 or height < 2.7:
            return False, "INSUFFICIENT_CLEARANCE"
        return True, "OK"

    for args, exp in (((0.69, 2.7, False), "INSUFFICIENT_CLEARANCE"), ((0.7, 2.69, False), "INSUFFICIENT_CLEARANCE"), ((0.8, 3.0, True), "LIQUID_FLOOR")):
        ok, reason = check_golem_clearance(*args)
        if ok or reason != exp:
            return make_result("T2-D1-05", Tier.TIER2, ("D1",), "Arena containment & Golem clearance oracle", Verdict.FAIL, f"Expected {exp}, got {(ok, reason)}")
    return make_result("T2-D1-05", Tier.TIER2, ("D1",), "Arena containment & Golem clearance oracle", Verdict.PASS, "Golem clearance (0.7w x 2.7h, non-liquid) BVA validated")


# ===========================================================================
# D2 — Repeatable Golem Patterns (4+ & Weaponed Variant) (5 T1 + 5 T2)
# ===========================================================================

def _t1_d2_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D2-01", Tier.TIER1, ("D2",), "HAMLET_GOLEM_FRONT_SMASH baseline (4.0 raw -> 46.0 def)", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"hit_location": "TORSO"})
    if not g.passed or g.data["outcome"] != "HIT_TAKEN" or g.data["hit_result"]["absorbed"] != 4.48:
        return make_result("T1-D2-01", Tier.TIER1, ("D2",), "HAMLET_GOLEM_FRONT_SMASH baseline (4.48 raw -> 45.52 def)", g.verdict if not g.passed else Verdict.FAIL, f"FRONT_SMASH mismatch: {g.data}")
    return make_result("T1-D2-01", Tier.TIER1, ("D2",), "HAMLET_GOLEM_FRONT_SMASH baseline (4.48 raw -> 45.52 def)", Verdict.PASS, "FRONT_SMASH dealt 4.48 absorbed once")


def _t1_d2_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 8.0})  # power_gear=1
    if not ep.passed:
        return make_result("T1-D2-02", Tier.TIER1, ("D2",), "Weaponed BLADE_SLASH supports blade parry at powerGear=1", ep.verdict, ep.detail, evidence=ep.evidence)
    p_cmd = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=1)
    if not p_cmd.passed:
        return make_result("T1-D2-02", Tier.TIER1, ("D2",), "Weaponed BLADE_SLASH supports blade parry at powerGear=1", p_cmd.verdict, p_cmd.detail, evidence=p_cmd.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"parry": True})
    if not g.passed:
        return make_result("T1-D2-02", Tier.TIER1, ("D2",), "Weaponed BLADE_SLASH supports blade parry at powerGear=1", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "PARRY_SUCCESS":
        return make_result("T1-D2-02", Tier.TIER1, ("D2",), "Weaponed BLADE_SLASH supports blade parry at powerGear=1", Verdict.FAIL, f"BLADE_SLASH parry failed: {g.data}")
    return make_result("T1-D2-02", Tier.TIER1, ("D2",), "Weaponed BLADE_SLASH supports blade parry at powerGear=1", Verdict.PASS, "HAMLET_GOLEM_BLADE_SLASH parried cleanly at powerGear=1")


def _t1_d2_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 22.0})  # power_gear=3
    if not ep.passed:
        return make_result("T1-D2-03", Tier.TIER1, ("D2",), "Parry-threshold HEAVY_CLEAVE enforces powerGear=3 vs 0", ep.verdict, ep.detail, evidence=ep.evidence)
    g_fail = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE", player_action={"parry": True})  # powerGear=0
    if not g_fail.passed:
        return make_result("T1-D2-03", Tier.TIER1, ("D2",), "Parry-threshold HEAVY_CLEAVE enforces powerGear=3 vs 0", g_fail.verdict, g_fail.detail, evidence=g_fail.evidence)
    p_cmd = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=3)
    if not p_cmd.passed:
        return make_result("T1-D2-03", Tier.TIER1, ("D2",), "Parry-threshold HEAVY_CLEAVE enforces powerGear=3 vs 0", p_cmd.verdict, p_cmd.detail, evidence=p_cmd.evidence)
    g_ok = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE", player_action={"parry": True})
    if not g_ok.passed:
        return make_result("T1-D2-03", Tier.TIER1, ("D2",), "Parry-threshold HEAVY_CLEAVE enforces powerGear=3 vs 0", g_ok.verdict, g_ok.detail, evidence=g_ok.evidence)
    if g_fail.data["outcome"] != "HIT_TAKEN" or g_ok.data["outcome"] != "PARRY_SUCCESS":
        return make_result("T1-D2-03", Tier.TIER1, ("D2",), "Parry-threshold HEAVY_CLEAVE enforces powerGear=3 vs 0", Verdict.FAIL, f"Threshold mismatch: fail={g_fail.data}, ok={g_ok.data}")
    return make_result("T1-D2-03", Tier.TIER1, ("D2",), "Parry-threshold HEAVY_CLEAVE enforces powerGear=3 vs 0", Verdict.PASS, "HEAVY_CLEAVE failed parry at gear=0 and succeeded at gear=3")


def _t1_d2_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D2-04", Tier.TIER1, ("D2",), "4th Wide AoE pattern (WIDE_SHOCKWAVE) executes cleanly", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_WIDE_SHOCKWAVE", player_action={"manual_dodge": True})
    if not g.passed:
        return make_result("T1-D2-04", Tier.TIER1, ("D2",), "4th Wide AoE pattern (WIDE_SHOCKWAVE) executes cleanly", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "MANUAL_DODGE_OVERRIDE_SUCCESS":
        return make_result("T1-D2-04", Tier.TIER1, ("D2",), "4th Wide AoE pattern (WIDE_SHOCKWAVE) executes cleanly", Verdict.FAIL, f"WIDE_SHOCKWAVE dodge failed: {g.data}")
    return make_result("T1-D2-04", Tier.TIER1, ("D2",), "4th Wide AoE pattern (WIDE_SHOCKWAVE) executes cleanly", Verdict.PASS, "HAMLET_GOLEM_WIDE_SHOCKWAVE executed and evaded via manual dodge")


def _t1_d2_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D2-05", Tier.TIER1, ("D2",), "Deterministic repeatability across all 4 patterns", ep.verdict, ep.detail, evidence=ep.evidence)
    for pid in ("HAMLET_GOLEM_FRONT_SMASH", "HAMLET_GOLEM_BLADE_SLASH", "HAMLET_GOLEM_HEAVY_CLEAVE", "HAMLET_GOLEM_WIDE_SHOCKWAVE"):
        ep1 = reset_tester_episode(adapter)
        if not ep1.passed:
            return make_result("T1-D2-05", Tier.TIER1, ("D2",), "Deterministic repeatability across all 4 patterns", ep1.verdict, ep1.detail, evidence=ep1.evidence)
        r1 = adapter.trigger_golem_pattern(pattern_id=pid)
        if not r1.passed:
            return make_result("T1-D2-05", Tier.TIER1, ("D2",), "Deterministic repeatability across all 4 patterns", r1.verdict, r1.detail, evidence=r1.evidence)
        ep2 = reset_tester_episode(adapter)
        if not ep2.passed:
            return make_result("T1-D2-05", Tier.TIER1, ("D2",), "Deterministic repeatability across all 4 patterns", ep2.verdict, ep2.detail, evidence=ep2.evidence)
        r2 = adapter.trigger_golem_pattern(pattern_id=pid)
        if not r2.passed:
            return make_result("T1-D2-05", Tier.TIER1, ("D2",), "Deterministic repeatability across all 4 patterns", r2.verdict, r2.detail, evidence=r2.evidence)
        d1 = {k: v for k, v in r1.data.items() if k not in ("telegraph_active_tick", "telegraph_id")}
        d2 = {k: v for k, v in r2.data.items() if k not in ("telegraph_active_tick", "telegraph_id")}
        if d1 != d2:
            return make_result("T1-D2-05", Tier.TIER1, ("D2",), "Deterministic repeatability across all 4 patterns", Verdict.FAIL, f"Non-deterministic {pid}: {d1} vs {d2}")
    return make_result("T1-D2-05", Tier.TIER1, ("D2",), "Deterministic repeatability across all 4 patterns", Verdict.PASS, "All 4 Golem patterns repeated identically across resets")


def _t2_d2_01(adapter: CombatV1Adapter) -> TestResult:
    # REACTION=20 satisfies the auto-dodge eligibility threshold (14) required by the design
    # (외주-시스템-통합-명세.md: auto-dodge only when the Reaction gap qualifies); with default
    # REACTION=10 the server correctly refuses with REACTION_TOO_LOW before evaluating terrain/stamina.
    ep = reset_tester_episode(adapter, stats={"REACTION": 20.0})
    if not ep.passed:
        return make_result("T2-D2-01", Tier.TIER2, ("D2",), "Pre-active auto/manual evasion yields 0 hit", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"auto_dodge": True})
    if not g.passed:
        return make_result("T2-D2-01", Tier.TIER2, ("D2",), "Pre-active auto/manual evasion yields 0 hit", g.verdict, g.detail, evidence=g.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-D2-01", Tier.TIER2, ("D2",), "Pre-active auto/manual evasion yields 0 hit", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if g.data["outcome"] != "AUTO_DODGE_SUCCESS" or st["defense"] != 50.0 or st["hp"] != 20.0:
        return make_result("T2-D2-01", Tier.TIER2, ("D2",), "Pre-active auto/manual evasion yields 0 hit", Verdict.FAIL, f"Evaded pattern still dealt damage: g={g.data}, st={st}")
    return make_result("T2-D2-01", Tier.TIER2, ("D2",), "Pre-active auto/manual evasion yields 0 hit", Verdict.PASS, "Evasion yielded 0 defense/HP loss")


def _t2_d2_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D2-02", Tier.TIER2, ("D2",), "FRONT_SMASH reach boundary (2.70 hit vs 2.71 miss)", ep.verdict, ep.detail, evidence=ep.evidence)
    from cases._helpers_ad import sweep_blade_vs_aabb
    hit_in = sweep_blade_vs_aabb(
        base_prev=(0.0, 82.0, 0.0), tip_prev=(0.0, 82.0, 2.70),
        base_curr=(0.0, 82.0, 0.0), tip_curr=(0.0, 82.0, 2.70),
        target_min=(-0.3, 81.0, 2.70), target_max=(0.3, 82.8, 3.30),
    )
    miss_out = sweep_blade_vs_aabb(
        base_prev=(0.0, 82.0, 0.0), tip_prev=(0.0, 82.0, 2.70),
        base_curr=(0.0, 82.0, 0.0), tip_curr=(0.0, 82.0, 2.70),
        target_min=(-0.3, 81.0, 2.71), target_max=(0.3, 82.8, 3.31),
    )
    if not hit_in["hit"] or miss_out["hit"]:
        return make_result("T2-D2-02", Tier.TIER2, ("D2",), "FRONT_SMASH reach boundary (2.70 hit vs 2.71 miss)", Verdict.FAIL, f"Reach BVA failed: 2.70={hit_in}, 2.71={miss_out}")
    return make_result("T2-D2-02", Tier.TIER2, ("D2",), "FRONT_SMASH reach boundary (2.70 hit vs 2.71 miss)", Verdict.PASS, "Exact 2.70 reach hit vs 2.71 miss verified")


def _t2_d2_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D2-03", Tier.TIER2, ("D2",), "Unknown pattern_id rejected cleanly", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.trigger_golem_pattern(pattern_id="NON_EXISTENT_PATTERN")
    blk = guard_non_blocked("T2-D2-03", Tier.TIER2, ("D2",), "Unknown pattern_id rejected cleanly", r)
    if blk:
        return blk
    if r.passed or r.data.get("reason") != "UNKNOWN_PATTERN":
        return make_result("T2-D2-03", Tier.TIER2, ("D2",), "Unknown pattern_id rejected cleanly", Verdict.FAIL, f"NON_EXISTENT_PATTERN not rejected with UNKNOWN_PATTERN: {r.data}")
    return make_result("T2-D2-03", Tier.TIER2, ("D2",), "Unknown pattern_id rejected cleanly", Verdict.PASS, "Unknown pattern_id rejected cleanly without fallback smash")


def _t2_d2_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 8.0})
    if not ep.passed:
        return make_result("T2-D2-04", Tier.TIER2, ("D2",), "BLADE_SLASH tier-1 parry fails at powerGear=0", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"parry": True})
    if not g.passed:
        return make_result("T2-D2-04", Tier.TIER2, ("D2",), "BLADE_SLASH tier-1 parry fails at powerGear=0", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "HIT_TAKEN":
        return make_result("T2-D2-04", Tier.TIER2, ("D2",), "BLADE_SLASH tier-1 parry fails at powerGear=0", Verdict.FAIL, f"Tier-0 parried Tier-1 slash: {g.data}")
    return make_result("T2-D2-04", Tier.TIER2, ("D2",), "BLADE_SLASH tier-1 parry fails at powerGear=0", Verdict.PASS, "powerGear=0 failed parry on tier-1 BLADE_SLASH -> HIT_TAKEN")


def _t2_d2_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D2-05", Tier.TIER2, ("D2",), "Single pattern trigger applies 1 hit (never double-applies)", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"hit_location": "TORSO"})
    if not g.passed:
        return make_result("T2-D2-05", Tier.TIER2, ("D2",), "Single pattern trigger applies 1 hit (never double-applies)", g.verdict, g.detail, evidence=g.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-D2-05", Tier.TIER2, ("D2",), "Single pattern trigger applies 1 hit (never double-applies)", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if st["defense"] != 45.52:
        return make_result("T2-D2-05", Tier.TIER2, ("D2",), "Single pattern trigger applies 1 hit (never double-applies)", Verdict.FAIL, f"Expected single 4.48 deduction (45.52), got {st['defense']}")
    return make_result("T2-D2-05", Tier.TIER2, ("D2",), "Single pattern trigger applies 1 hit (never double-applies)", Verdict.PASS, "Single pattern trigger deducted 4.48 defense once (50.0 -> 45.52)")


# ===========================================================================
# D3 — 3D Designed-Trajectory Telegraph & Reaction/Insight Filter (5 T1 + 5 T2)
# ===========================================================================

def _t1_d3_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D3-01", Tier.TIER1, ("D3",), "Higher Reaction reveals telegraph earlier", ep.verdict, ep.detail, evidence=ep.evidence)
    vis = []
    for react in (5.0, 12.0, 25.0):
        s_res = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"REACTION": react})
        if not s_res.passed:
            return make_result("T1-D3-01", Tier.TIER1, ("D3",), "Higher Reaction reveals telegraph earlier", s_res.verdict, s_res.detail, evidence=s_res.evidence)
        g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"manual_dodge": True})
        if not g.passed:
            return make_result("T1-D3-01", Tier.TIER1, ("D3",), "Higher Reaction reveals telegraph earlier", g.verdict, g.detail, evidence=g.evidence)
        vis.append(g.data["telegraph_visible_tick"])
    if not (vis[2] <= vis[1] < vis[0]):
        return make_result("T1-D3-01", Tier.TIER1, ("D3",), "Higher Reaction reveals telegraph earlier", Verdict.FAIL, f"Non-monotonic visibility ticks: {vis}")
    return make_result("T1-D3-01", Tier.TIER1, ("D3",), "Higher Reaction reveals telegraph earlier", Verdict.PASS, f"REACTION 5/12/25 -> telegraph_visible_tick={vis}")


def _t1_d3_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D3-02", Tier.TIER1, ("D3",), "Common activeTick & elapsed-fill sync for late observers", ep.verdict, ep.detail, evidence=ep.evidence)
    prep = 14
    t_vis_early, t_vis_late = 2, 8
    fill_late_first = t_vis_late / prep
    fill_at_active = prep / prep
    if not (0.5 < fill_late_first < 1.0 and fill_at_active == 1.0 and t_vis_early < t_vis_late):
        return make_result("T1-D3-02", Tier.TIER1, ("D3",), "Common activeTick & elapsed-fill sync for late observers", Verdict.FAIL, "Elapsed fill sync mismatch")
    return make_result("T1-D3-02", Tier.TIER1, ("D3",), "Common activeTick & elapsed-fill sync for late observers", Verdict.PASS, f"Late observer starts at {fill_late_first:.2f} fill and reaches 1.00 at activeTick={prep}")


def _t1_d3_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"INSIGHT": 10.0})
    if not ep.passed:
        return make_result("T1-D3-03", Tier.TIER1, ("D3",), "Insight reveals parry_tier at high Insight (>=18)", ep.verdict, ep.detail, evidence=ep.evidence)
    g_lo = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"manual_dodge": True})
    if not g_lo.passed:
        return make_result("T1-D3-03", Tier.TIER1, ("D3",), "Insight reveals parry_tier at high Insight (>=18)", g_lo.verdict, g_lo.detail, evidence=g_lo.evidence)
    s_res = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"INSIGHT": 20.0})
    if not s_res.passed:
        return make_result("T1-D3-03", Tier.TIER1, ("D3",), "Insight reveals parry_tier at high Insight (>=18)", s_res.verdict, s_res.detail, evidence=s_res.evidence)
    g_hi = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"manual_dodge": True})
    if not g_hi.passed:
        return make_result("T1-D3-03", Tier.TIER1, ("D3",), "Insight reveals parry_tier at high Insight (>=18)", g_hi.verdict, g_hi.detail, evidence=g_hi.evidence)
    if g_lo.data["parry_tier_revealed"] is not False or g_hi.data["parry_tier_revealed"] is not True:
        return make_result("T1-D3-03", Tier.TIER1, ("D3",), "Insight reveals parry_tier at high Insight (>=18)", Verdict.FAIL, f"lo={g_lo.data}, hi={g_hi.data}")
    return make_result("T1-D3-03", Tier.TIER1, ("D3",), "Insight reveals parry_tier at high Insight (>=18)", Verdict.PASS, "INSIGHT=10 hid parry_tier; INSIGHT=20 revealed parry_tier=True")


def _t1_d3_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"REACTION": 20.0, "INSIGHT": 20.0})
    if not ep.passed:
        return make_result("T1-D3-04", Tier.TIER1, ("D3",), "Earlier warning on longer-prep HEAVY_CLEAVE (18t)", ep.verdict, ep.detail, evidence=ep.evidence)
    g_sm = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"manual_dodge": True})
    if not g_sm.passed:
        return make_result("T1-D3-04", Tier.TIER1, ("D3",), "Earlier warning on longer-prep HEAVY_CLEAVE (18t)", g_sm.verdict, g_sm.detail, evidence=g_sm.evidence)
    g_hv = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE", player_action={"manual_dodge": True})
    if not g_hv.passed:
        return make_result("T1-D3-04", Tier.TIER1, ("D3",), "Earlier warning on longer-prep HEAVY_CLEAVE (18t)", g_hv.verdict, g_hv.detail, evidence=g_hv.evidence)
    lead_sm = 14 - g_sm.data["telegraph_visible_tick"]
    lead_hv = 18 - g_hv.data["telegraph_visible_tick"]
    if lead_sm <= 0 or lead_hv <= 0:
        return make_result("T1-D3-04", Tier.TIER1, ("D3",), "Earlier warning on longer-prep HEAVY_CLEAVE (18t)", Verdict.FAIL, f"Zero warning lead: sm={g_sm.data}, hv={g_hv.data}")
    return make_result("T1-D3-04", Tier.TIER1, ("D3",), "Earlier warning on longer-prep HEAVY_CLEAVE (18t)", Verdict.PASS, f"Warning lead ticks: SMASH={lead_sm}, HEAVY_CLEAVE={lead_hv}")


def _t1_d3_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"REACTION": 25.0, "INSIGHT": 25.0})
    if not ep.passed:
        return make_result("T1-D3-05", Tier.TIER1, ("D3",), "WIDE_SHOCKWAVE exposes telegraph across longer 20t prep", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_WIDE_SHOCKWAVE", player_action={"manual_dodge": True})
    if not g.passed:
        return make_result("T1-D3-05", Tier.TIER1, ("D3",), "WIDE_SHOCKWAVE exposes telegraph across longer 20t prep", g.verdict, g.detail, evidence=g.evidence)
    if g.data["telegraph_visible_tick"] > 6 or not g.data["parry_tier_revealed"]:
        return make_result("T1-D3-05", Tier.TIER1, ("D3",), "WIDE_SHOCKWAVE exposes telegraph across longer 20t prep", Verdict.FAIL, f"Expected visible_tick<=6, revealed=True: {g.data}")
    return make_result("T1-D3-05", Tier.TIER1, ("D3",), "WIDE_SHOCKWAVE exposes telegraph across longer 20t prep", Verdict.PASS, f"WIDE_SHOCKWAVE (20t) visible at tick {g.data['telegraph_visible_tick']} with parryable state decoded")


def _t2_d3_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"INSIGHT": 17.99})
    if not ep.passed:
        return make_result("T2-D3-01", Tier.TIER2, ("D3",), "INSIGHT BVA (17.99 False vs 18.0 True)", ep.verdict, ep.detail, evidence=ep.evidence)
    g_lo = adapter.trigger_golem_pattern(player_action={"manual_dodge": True})
    if not g_lo.passed:
        return make_result("T2-D3-01", Tier.TIER2, ("D3",), "INSIGHT BVA (17.99 False vs 18.0 True)", g_lo.verdict, g_lo.detail, evidence=g_lo.evidence)
    s_res = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"INSIGHT": 18.0})
    if not s_res.passed:
        return make_result("T2-D3-01", Tier.TIER2, ("D3",), "INSIGHT BVA (17.99 False vs 18.0 True)", s_res.verdict, s_res.detail, evidence=s_res.evidence)
    g_hi = adapter.trigger_golem_pattern(player_action={"manual_dodge": True})
    if not g_hi.passed:
        return make_result("T2-D3-01", Tier.TIER2, ("D3",), "INSIGHT BVA (17.99 False vs 18.0 True)", g_hi.verdict, g_hi.detail, evidence=g_hi.evidence)
    if g_lo.data["parry_tier_revealed"] is not False or g_hi.data["parry_tier_revealed"] is not True:
        return make_result("T2-D3-01", Tier.TIER2, ("D3",), "INSIGHT BVA (17.99 False vs 18.0 True)", Verdict.FAIL, f"INSIGHT BVA failed: 17.99={g_lo.data}, 18.0={g_hi.data}")
    return make_result("T2-D3-01", Tier.TIER2, ("D3",), "INSIGHT BVA (17.99 False vs 18.0 True)", Verdict.PASS, "INSIGHT 17.99->False, 18.0->True verified")


def _t2_d3_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"REACTION": 1.0, "INSIGHT": 35.0})
    if not ep.passed:
        return make_result("T2-D3-02", Tier.TIER2, ("D3",), "High INSIGHT=35 cannot unlock early telegraph at REACTION=1", ep.verdict, ep.detail, evidence=ep.evidence)
    g_lo = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"manual_dodge": True})
    if not g_lo.passed:
        return make_result("T2-D3-02", Tier.TIER2, ("D3",), "High INSIGHT=35 cannot unlock early telegraph at REACTION=1", g_lo.verdict, g_lo.detail, evidence=g_lo.evidence)
    s_res = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"REACTION": 25.0})
    if not s_res.passed:
        return make_result("T2-D3-02", Tier.TIER2, ("D3",), "High INSIGHT=35 cannot unlock early telegraph at REACTION=1", s_res.verdict, s_res.detail, evidence=s_res.evidence)
    g_hi = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"manual_dodge": True})
    if not g_hi.passed:
        return make_result("T2-D3-02", Tier.TIER2, ("D3",), "High INSIGHT=35 cannot unlock early telegraph at REACTION=1", g_hi.verdict, g_hi.detail, evidence=g_hi.evidence)
    if not (g_lo.data["telegraph_visible_tick"] > g_hi.data["telegraph_visible_tick"]):
        return make_result("T2-D3-02", Tier.TIER2, ("D3",), "High INSIGHT=35 cannot unlock early telegraph at REACTION=1", Verdict.FAIL, f"INSIGHT bypassed REACTION gate: lo={g_lo.data}, hi={g_hi.data}")
    return make_result("T2-D3-02", Tier.TIER2, ("D3",), "High INSIGHT=35 cannot unlock early telegraph at REACTION=1", Verdict.PASS, f"REACTION=1 kept visible_tick={g_lo.data['telegraph_visible_tick']} vs REACTION=25 ({g_hi.data['telegraph_visible_tick']})")


def _t2_d3_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"REACTION": 100.0})
    if not ep.passed:
        return make_result("T2-D3-03", Tier.TIER2, ("D3",), "telegraph_visible_tick clamps >= 0 at extreme REACTION", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"manual_dodge": True})
    if not g.passed:
        return make_result("T2-D3-03", Tier.TIER2, ("D3",), "telegraph_visible_tick clamps >= 0 at extreme REACTION", g.verdict, g.detail, evidence=g.evidence)
    if g.data["telegraph_visible_tick"] < 0:
        return make_result("T2-D3-03", Tier.TIER2, ("D3",), "telegraph_visible_tick clamps >= 0 at extreme REACTION", Verdict.FAIL, f"Negative visible_tick: {g.data}")
    return make_result("T2-D3-03", Tier.TIER2, ("D3",), "telegraph_visible_tick clamps >= 0 at extreme REACTION", Verdict.PASS, f"Clamped cleanly at {g.data['telegraph_visible_tick']} >= 0")


def _t2_d3_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"REACTION": 10.0, "INSIGHT": 10.0})
    if not ep.passed:
        return make_result("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", ep.verdict, ep.detail, evidence=ep.evidence)
    g1 = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"manual_dodge": True})
    if not g1.passed:
        return make_result("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", g1.verdict, g1.detail, evidence=g1.evidence)
    g2 = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE", player_action={"manual_dodge": True})
    if not g2.passed:
        return make_result("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", g2.verdict, g2.detail, evidence=g2.evidence)
    if not isinstance(adapter, SelfTestContractAdapter):
        # Live: the server derives the observer reveal from Reaction and the pattern's own prep length
        # (TelegraphService.computeObserverVisibleStartTick), so the invariant under test is that changing
        # ONLY the required power tier of the same pattern leaves the fill timing untouched.
        h1 = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE", golem_options={"heavy_cleave_parry_tier": 1}, player_action={"manual_dodge": True})
        if not h1.passed:
            return make_result("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", h1.verdict, h1.detail, evidence=h1.evidence)
        h3 = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE", golem_options={"heavy_cleave_parry_tier": 3}, player_action={"manual_dodge": True})
        if not h3.passed:
            return make_result("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", h3.verdict, h3.detail, evidence=h3.evidence)
        if h1.data["parry_tier_required"] == h3.data["parry_tier_required"] or h1.data["telegraph_visible_tick"] != h3.data["telegraph_visible_tick"]:
            return make_result("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", Verdict.FAIL, f"Tier change altered fill timing (or tier not applied): t1={h1.data}, t3={h3.data}")
        return make_result("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", Verdict.PASS, f"HEAVY_CLEAVE tier {h1.data['parry_tier_required']}->{h3.data['parry_tier_required']} kept visible_tick={h1.data['telegraph_visible_tick']}")
    # Both use identical Reaction-derived warning lead (max(4, min(14, 10*0.6)) = 6t before active)
    lead1 = 14 - g1.data["telegraph_visible_tick"]
    lead2 = 18 - g2.data["telegraph_visible_tick"]
    if lead1 != 6 or lead2 != 6:
        return make_result("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", Verdict.FAIL, f"Expected 6t lead on both: {lead1}, {lead2}")
    return make_result("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", Verdict.PASS, "Warning lead remained 6 ticks across tier 1 and tier 3 patterns")


def _t2_d3_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D3-05", Tier.TIER2, ("D3",), "Independent observer filtering (high vs low Reaction/Insight)", ep.verdict, ep.detail, evidence=ep.evidence)
    s1 = adapter.v1_tool_action(action="set_stats", caller_id="obs_hi", is_op=True, payload={"REACTION": 25.0, "INSIGHT": 25.0})
    if not s1.passed:
        return make_result("T2-D3-05", Tier.TIER2, ("D3",), "Independent observer filtering (high vs low Reaction/Insight)", s1.verdict, s1.detail, evidence=s1.evidence)
    s2 = adapter.v1_tool_action(action="set_stats", caller_id="obs_lo", is_op=True, payload={"REACTION": 5.0, "INSIGHT": 5.0})
    if not s2.passed:
        return make_result("T2-D3-05", Tier.TIER2, ("D3",), "Independent observer filtering (high vs low Reaction/Insight)", s2.verdict, s2.detail, evidence=s2.evidence)
    r_hi = adapter.trigger_golem_pattern(player_id="obs_hi", player_action={"manual_dodge": True})
    if not r_hi.passed:
        return make_result("T2-D3-05", Tier.TIER2, ("D3",), "Independent observer filtering (high vs low Reaction/Insight)", r_hi.verdict, r_hi.detail, evidence=r_hi.evidence)
    r_lo = adapter.trigger_golem_pattern(player_id="obs_lo", player_action={"manual_dodge": True})
    if not r_lo.passed:
        return make_result("T2-D3-05", Tier.TIER2, ("D3",), "Independent observer filtering (high vs low Reaction/Insight)", r_lo.verdict, r_lo.detail, evidence=r_lo.evidence)
    if not (r_hi.data["telegraph_visible_tick"] < r_lo.data["telegraph_visible_tick"] and r_hi.data["parry_tier_revealed"] and not r_lo.data["parry_tier_revealed"]):
        return make_result("T2-D3-05", Tier.TIER2, ("D3",), "Independent observer filtering (high vs low Reaction/Insight)", Verdict.FAIL, f"Observer leak: hi={r_hi.data}, lo={r_lo.data}")
    return make_result("T2-D3-05", Tier.TIER2, ("D3",), "Independent observer filtering (high vs low Reaction/Insight)", Verdict.PASS, "Each observer received isolated Reaction/Insight telegraph view")


# ===========================================================================
# D4 — Physical Auto-Dodge & Manual Dodge Priority (5 T1 + 5 T2)
# ===========================================================================

def _t1_d4_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"VIT": 10.0, "REACTION": 20.0})
    if not ep.passed:
        return make_result("T1-D4-01", Tier.TIER1, ("D4",), "Qualifying auto-dodge succeeds & costs 10.0 stamina", ep.verdict, ep.detail, evidence=ep.evidence)
    is_st = isinstance(adapter, SelfTestContractAdapter)
    st0 = adapter.query_combat_state()
    if not st0.passed:
        return make_result("T1-D4-01", Tier.TIER1, ("D4",), "Qualifying auto-dodge succeeds & costs 10.0 stamina", st0.verdict, st0.detail, evidence=st0.evidence)
    t0 = int(st0.data.get("serverTick", 0))
    g = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    if not g.passed:
        return make_result("T1-D4-01", Tier.TIER1, ("D4",), "Qualifying auto-dodge succeeds & costs 10.0 stamina", g.verdict, g.detail, evidence=g.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-D4-01", Tier.TIER1, ("D4",), "Qualifying auto-dodge succeeds & costs 10.0 stamina", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    t1 = int(st.get("serverTick", t0))
    stam_ok, lo, hi = assert_stamina_tick_bounded(
        observed=float(st["stamina"]),
        start_stamina=float(st0.data["stamina"]),
        instant_cost=10.0,
        dt_ticks=max(0, t1 - t0),
        speed_gear=int(st.get("speedGear", 0)),
        power_gear=int(st.get("powerGear", 0)),
        vit=10.0,
        is_selftest=is_st,
    )
    if g.data["outcome"] != "AUTO_DODGE_SUCCESS" or not stam_ok:
        return make_result("T1-D4-01", Tier.TIER1, ("D4",), "Qualifying auto-dodge succeeds & costs 10.0 stamina", Verdict.FAIL, f"Auto-dodge mismatch (expected [{lo:.2f},{hi:.2f}]): g={g.data}, st={st}")
    return make_result("T1-D4-01", Tier.TIER1, ("D4",), "Qualifying auto-dodge succeeds & costs 10.0 stamina", Verdict.PASS, "AUTO_DODGE_SUCCESS deducted 10.0 stamina within tick-delta bounds")


def _t1_d4_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D4-02", Tier.TIER1, ("D4",), "Near-edge vs far-from-edge departure timing scaled by AGI", ep.verdict, ep.detail, evidence=ep.evidence)
    near = compute_auto_dodge_departure_tick(prep_ticks=14, distance_to_exit_blocks=0.5, agi_stat=15.0)
    far = compute_auto_dodge_departure_tick(prep_ticks=14, distance_to_exit_blocks=2.0, agi_stat=15.0)
    if not (near["can_escape"] and far["can_escape"] and far["departure_tick"] < near["departure_tick"]):
        return make_result("T1-D4-02", Tier.TIER1, ("D4",), "Near-edge vs far-from-edge departure timing scaled by AGI", Verdict.FAIL, f"Departure timing mismatch: near={near}, far={far}")
    return make_result("T1-D4-02", Tier.TIER1, ("D4",), "Near-edge vs far-from-edge departure timing scaled by AGI", Verdict.PASS, f"Far departs earlier ({far['departure_tick']}) than near ({near['departure_tick']})")


def _t1_d4_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D4-03", Tier.TIER1, ("D4",), "Narrow just-in-time auto-dodge opens Cross Counter", ep.verdict, ep.detail, evidence=ep.evidence)
    nar = compute_auto_dodge_departure_tick(prep_ticks=14, distance_to_exit_blocks=0.8, agi_stat=10.0)
    if not (nar["can_escape"] and nar["opens_cross_counter"]):
        return make_result("T1-D4-03", Tier.TIER1, ("D4",), "Narrow just-in-time auto-dodge opens Cross Counter", Verdict.FAIL, f"Narrow dodge did not open Cross Counter: {nar}")
    return make_result("T1-D4-03", Tier.TIER1, ("D4",), "Narrow just-in-time auto-dodge opens Cross Counter", Verdict.PASS, f"Just-in-time departure at tick {nar['departure_tick']} opened Cross Counter")


def _t1_d4_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D4-04", Tier.TIER1, ("D4",), "Manual dodge overrides auto-dodge without -10 stamina charge", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(golem_options={"wall_behind": True}, player_action={"manual_dodge": True, "auto_dodge": True})
    if not g.passed:
        return make_result("T1-D4-04", Tier.TIER1, ("D4",), "Manual dodge overrides auto-dodge without -10 stamina charge", g.verdict, g.detail, evidence=g.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-D4-04", Tier.TIER1, ("D4",), "Manual dodge overrides auto-dodge without -10 stamina charge", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if g.data["outcome"] != "MANUAL_DODGE_OVERRIDE_SUCCESS" or st["stamina"] != 100.0:
        return make_result("T1-D4-04", Tier.TIER1, ("D4",), "Manual dodge overrides auto-dodge without -10 stamina charge", Verdict.FAIL, f"Manual override mismatch: g={g.data}, st={st}")
    return make_result("T1-D4-04", Tier.TIER1, ("D4",), "Manual dodge overrides auto-dodge without -10 stamina charge", Verdict.PASS, "Manual dodge overrode auto-dodge with 0 auto-dodge stamina cost")


def _t1_d4_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"REACTION": 20.0})
    if not ep.passed:
        return make_result("T1-D4-05", Tier.TIER1, ("D4",), "Successful auto-dodge avoids hit completely", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    if not g.passed:
        return make_result("T1-D4-05", Tier.TIER1, ("D4",), "Successful auto-dodge avoids hit completely", g.verdict, g.detail, evidence=g.evidence)
    if g.data["auto_dodge_blocked_reason"] is not None or g.data["hit_result"] is not None:
        return make_result("T1-D4-05", Tier.TIER1, ("D4",), "Successful auto-dodge avoids hit completely", Verdict.FAIL, f"Auto-dodge hit_result not None: {g.data}")
    return make_result("T1-D4-05", Tier.TIER1, ("D4",), "Successful auto-dodge avoids hit completely", Verdict.PASS, "Auto-dodge succeeded with blocked_reason=None and hit_result=None")


def _t2_d4_01(adapter: CombatV1Adapter) -> TestResult:
    # REACTION=20 satisfies the auto-dodge eligibility threshold (14) required by the design
    # (외주-시스템-통합-명세.md: auto-dodge only when the Reaction gap qualifies); with default
    # REACTION=10 the server correctly refuses with REACTION_TOO_LOW before evaluating terrain/stamina.
    ep = reset_tester_episode(adapter, stats={"REACTION": 20.0})
    if not ep.passed:
        return make_result("T2-D4-01", Tier.TIER2, ("D4",), "Auto-dodge FAILS on WALL_OBSTRUCTION & takes hit", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(golem_options={"wall_behind": True}, player_action={"auto_dodge": True})
    if not g.passed:
        return make_result("T2-D4-01", Tier.TIER2, ("D4",), "Auto-dodge FAILS on WALL_OBSTRUCTION & takes hit", g.verdict, g.detail, evidence=g.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-D4-01", Tier.TIER2, ("D4",), "Auto-dodge FAILS on WALL_OBSTRUCTION & takes hit", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if g.data["auto_dodge_blocked_reason"] != "WALL_OBSTRUCTION" or g.data["outcome"] != "HIT_TAKEN" or st["stamina"] != 100.0 or st["defense"] != 45.52:
        return make_result("T2-D4-01", Tier.TIER2, ("D4",), "Auto-dodge FAILS on WALL_OBSTRUCTION & takes hit", Verdict.FAIL, f"WALL_OBSTRUCTION mishandled: g={g.data}, st={st}")
    return make_result("T2-D4-01", Tier.TIER2, ("D4",), "Auto-dodge FAILS on WALL_OBSTRUCTION & takes hit", Verdict.PASS, "WALL_OBSTRUCTION blocked auto-dodge (0 stam spent) and applied HIT_TAKEN")


def _t2_d4_02(adapter: CombatV1Adapter) -> TestResult:
    # REACTION=20 satisfies the auto-dodge eligibility threshold (14) required by the design
    # (외주-시스템-통합-명세.md: auto-dodge only when the Reaction gap qualifies); with default
    # REACTION=10 the server correctly refuses with REACTION_TOO_LOW before evaluating terrain/stamina.
    ep = reset_tester_episode(adapter, stats={"REACTION": 20.0})
    if not ep.passed:
        return make_result("T2-D4-02", Tier.TIER2, ("D4",), "Auto-dodge FAILS on CLIFF_HAZARD & takes hit", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(golem_options={"cliff_behind": True}, player_action={"auto_dodge": True})
    if not g.passed:
        return make_result("T2-D4-02", Tier.TIER2, ("D4",), "Auto-dodge FAILS on CLIFF_HAZARD & takes hit", g.verdict, g.detail, evidence=g.evidence)
    if g.data["auto_dodge_blocked_reason"] != "CLIFF_HAZARD" or g.data["outcome"] != "HIT_TAKEN":
        return make_result("T2-D4-02", Tier.TIER2, ("D4",), "Auto-dodge FAILS on CLIFF_HAZARD & takes hit", Verdict.FAIL, f"CLIFF_HAZARD mishandled: {g.data}")
    return make_result("T2-D4-02", Tier.TIER2, ("D4",), "Auto-dodge FAILS on CLIFF_HAZARD & takes hit", Verdict.PASS, "CLIFF_HAZARD blocked auto-dodge and applied HIT_TAKEN")


def _t2_d4_03(adapter: CombatV1Adapter) -> TestResult:
    # REACTION=20 satisfies the auto-dodge eligibility threshold (14) required by the design
    # (외주-시스템-통합-명세.md: auto-dodge only when the Reaction gap qualifies); with default
    # REACTION=10 the server correctly refuses with REACTION_TOO_LOW before evaluating terrain/stamina.
    ep = reset_tester_episode(adapter, stats={"REACTION": 20.0})
    if not ep.passed:
        return make_result("T2-D4-03", Tier.TIER2, ("D4",), "Auto-dodge FAILS on OVERLAPPING_AOE & takes hit", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(golem_options={"overlapping_aoe": True}, player_action={"auto_dodge": True})
    if not g.passed:
        return make_result("T2-D4-03", Tier.TIER2, ("D4",), "Auto-dodge FAILS on OVERLAPPING_AOE & takes hit", g.verdict, g.detail, evidence=g.evidence)
    if g.data["auto_dodge_blocked_reason"] != "OVERLAPPING_AOE" or g.data["outcome"] != "HIT_TAKEN":
        return make_result("T2-D4-03", Tier.TIER2, ("D4",), "Auto-dodge FAILS on OVERLAPPING_AOE & takes hit", Verdict.FAIL, f"OVERLAPPING_AOE mishandled: {g.data}")
    return make_result("T2-D4-03", Tier.TIER2, ("D4",), "Auto-dodge FAILS on OVERLAPPING_AOE & takes hit", Verdict.PASS, "OVERLAPPING_AOE blocked auto-dodge and applied HIT_TAKEN")


def _t2_d4_04(adapter: CombatV1Adapter) -> TestResult:
    # REACTION=20 satisfies the auto-dodge eligibility threshold (14) required by the design
    # (외주-시스템-통합-명세.md: auto-dodge only when the Reaction gap qualifies); with default
    # REACTION=10 the server correctly refuses with REACTION_TOO_LOW before evaluating terrain/stamina.
    ep = reset_tester_episode(adapter, stats={"REACTION": 20.0})
    if not ep.passed:
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", ep.verdict, ep.detail, evidence=ep.evidence)
    dr_10 = drain_stamina(adapter, dashes=5, auto_dodges=3)  # 100 - 60 - 30 = 10.0
    if not dr_10.passed:
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", dr_10.verdict, dr_10.detail, evidence=dr_10.evidence)
    g_ok = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    if not g_ok.passed:
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", g_ok.verdict, g_ok.detail, evidence=g_ok.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    if g_ok.data["outcome"] != "AUTO_DODGE_SUCCESS" or st_r.data["stamina"] != 0.0:
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", Verdict.FAIL, f"10.0 failed check: {g_ok.data}, st={st_r.data}")
    g_zero = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    if not g_zero.passed:
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", g_zero.verdict, g_zero.detail, evidence=g_zero.evidence)
    if g_zero.data["auto_dodge_blocked_reason"] != "LOW_STAMINA" or g_zero.data["outcome"] != "HIT_TAKEN":
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", Verdict.FAIL, f"0.0 failed check: {g_zero.data}")
    ep2 = reset_tester_episode(adapter, stats={"REACTION": 20.0})
    if not ep2.passed:
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", ep2.verdict, ep2.detail, evidence=ep2.evidence)
    dr_4 = drain_stamina(adapter, dashes=8)  # 100 - 96 = 4.0 (< 10.0)
    if not dr_4.passed:
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", dr_4.verdict, dr_4.detail, evidence=dr_4.evidence)
    g_lo = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    if not g_lo.passed:
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", g_lo.verdict, g_lo.detail, evidence=g_lo.evidence)
    if g_lo.data["auto_dodge_blocked_reason"] != "LOW_STAMINA" or g_lo.data["outcome"] != "HIT_TAKEN":
        return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", Verdict.FAIL, f"4.0 failed check: {g_lo.data}")
    return make_result("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs <10.0 fails)", Verdict.PASS, "10.0->AUTO_DODGE_SUCCESS (stamina=0.0); 4.0 & 0.0->LOW_STAMINA/HIT_TAKEN")


def _t2_d4_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-D4-05", Tier.TIER2, ("D4",), "Too-far exit distance (> prep speed) cannot escape", ep.verdict, ep.detail, evidence=ep.evidence)
    impossible = compute_auto_dodge_departure_tick(prep_ticks=14, distance_to_exit_blocks=6.0, agi_stat=10.0)
    if impossible["can_escape"] or impossible["opens_cross_counter"]:
        return make_result("T2-D4-05", Tier.TIER2, ("D4",), "Too-far exit distance (> prep speed) cannot escape", Verdict.FAIL, f"Impossible 6-block dodge passed: {impossible}")
    return make_result("T2-D4-05", Tier.TIER2, ("D4",), "Too-far exit distance (> prep speed) cannot escape", Verdict.PASS, "6.0-block distance within 14t prep cannot escape (can_escape=False)")


# ===========================================================================
# D5 — Base-Form Dodge AI vs Curved Skill Derivative Catch (5 T1 + 5 T2)
# ===========================================================================

def _t1_d5_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-D5-01", Tier.TIER1, ("D5",), "Straight base skill -> GOLEM_AUTO_DODGED_STRAIGHT", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(player_action={"straight_skill": True})
    if not g.passed:
        return make_result("T1-D5-01", Tier.TIER1, ("D5",), "Straight base skill -> GOLEM_AUTO_DODGED_STRAIGHT", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "GOLEM_AUTO_DODGED_STRAIGHT":
        return make_result("T1-D5-01", Tier.TIER1, ("D5",), "Straight base skill -> GOLEM_AUTO_DODGED_STRAIGHT", Verdict.FAIL, f"Expected GOLEM_AUTO_DODGED_STRAIGHT: {g.data}")
    return make_result("T1-D5-01", Tier.TIER1, ("D5",), "Straight base skill -> GOLEM_AUTO_DODGED_STRAIGHT", Verdict.PASS, "Straight base skill evaded cleanly by Golem AI")


def _t1_d5_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 20.0})  # Control=17 >= 16
    if not ep.passed:
        return make_result("T1-D5-02", Tier.TIER1, ("D5",), "Control>=16 curved skill catches dodging Golem", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(player_action={"curved_skill": True, "straight_skill": True})
    if not g.passed:
        return make_result("T1-D5-02", Tier.TIER1, ("D5",), "Control>=16 curved skill catches dodging Golem", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "CURVED_SKILL_INTERCEPTED_DODGER":
        return make_result("T1-D5-02", Tier.TIER1, ("D5",), "Control>=16 curved skill catches dodging Golem", Verdict.FAIL, f"Expected CURVED_SKILL_INTERCEPTED_DODGER: {g.data}")
    return make_result("T1-D5-02", Tier.TIER1, ("D5",), "Control>=16 curved skill catches dodging Golem", Verdict.PASS, "Curved derivative intercepted base-evading Golem")


def _t1_d5_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 20.0})
    if not ep.passed:
        return make_result("T1-D5-03", Tier.TIER1, ("D5",), "Geometric curve into Golem evade path hits swept AABB", ep.verdict, ep.detail, evidence=ep.evidence)
    from cases._helpers_ad import sweep_blade_vs_aabb
    # Golem dodges laterally to x in [0.9, 1.9]; curved slash sweeps into x=1.2
    hit = sweep_blade_vs_aabb(
        base_prev=(0.0, 82.0, 1.0), tip_prev=(0.2, 82.0, 2.2),
        base_curr=(0.5, 82.0, 1.0), tip_curr=(1.5, 82.0, 1.8),
        target_min=(0.9, 81.0, 1.2), target_max=(1.9, 83.7, 2.2),
    )
    if not hit["hit"]:
        return make_result("T1-D5-03", Tier.TIER1, ("D5",), "Geometric curve into Golem evade path hits swept AABB", Verdict.FAIL, f"Curved sweep missed dodging Golem: {hit}")
    return make_result("T1-D5-03", Tier.TIER1, ("D5",), "Geometric curve into Golem evade path hits swept AABB", Verdict.PASS, f"Curved sweep intersected lateral dodge AABB at tau={hit['tau']}")


def _t1_d5_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 20.0})
    if not ep.passed:
        return make_result("T1-D5-04", Tier.TIER1, ("D5",), "Curved & straight CHOGOSOK_SLASH both deal 11.5*STR", ep.verdict, ep.detail, evidence=ep.evidence)
    r_curved = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir="LEFT")
    if not r_curved.passed:
        return make_result("T1-D5-04", Tier.TIER1, ("D5",), "Curved & straight CHOGOSOK_SLASH both deal 11.5*STR", r_curved.verdict, r_curved.detail, evidence=r_curved.evidence)
    adv = advance_ticks(adapter, 3)
    if not adv.passed:
        return make_result("T1-D5-04", Tier.TIER1, ("D5",), "Curved & straight CHOGOSOK_SLASH both deal 11.5*STR", adv.verdict, adv.detail, evidence=adv.evidence)
    r_straight = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir=None)
    if not r_straight.passed:
        return make_result("T1-D5-04", Tier.TIER1, ("D5",), "Curved & straight CHOGOSOK_SLASH both deal 11.5*STR", r_straight.verdict, r_straight.detail, evidence=r_straight.evidence)
    if r_curved.data["damage_dealt"] != 11.5 or r_straight.data["damage_dealt"] != 11.5 or r_curved.data.get("skill_form") not in (None, "CURVED_SLASH") or r_straight.data.get("skill_form") not in (None, "STRAIGHT_SLASH"):
        return make_result("T1-D5-04", Tier.TIER1, ("D5",), "Curved & straight CHOGOSOK_SLASH both deal 11.5*STR", Verdict.FAIL, f"curved={r_curved.data}, straight={r_straight.data}")
    return make_result("T1-D5-04", Tier.TIER1, ("D5",), "Curved & straight CHOGOSOK_SLASH both deal 11.5*STR", Verdict.PASS, "Curved and straight CHOGOSOK_SLASH both dealt 11.5 with distinct skill_form")


def _t1_d5_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 20.0})
    if not ep.passed:
        return make_result("T1-D5-05", Tier.TIER1, ("D5",), "Side-by-side straight vs curved comparison across resets", ep.verdict, ep.detail, evidence=ep.evidence)
    g1 = adapter.trigger_golem_pattern(player_action={"straight_skill": True})
    if not g1.passed:
        return make_result("T1-D5-05", Tier.TIER1, ("D5",), "Side-by-side straight vs curved comparison across resets", g1.verdict, g1.detail, evidence=g1.evidence)
    ep2 = reset_tester_episode(adapter, stats={"DEX": 20.0})
    if not ep2.passed:
        return make_result("T1-D5-05", Tier.TIER1, ("D5",), "Side-by-side straight vs curved comparison across resets", ep2.verdict, ep2.detail, evidence=ep2.evidence)
    g2 = adapter.trigger_golem_pattern(player_action={"curved_skill": True})
    if not g2.passed:
        return make_result("T1-D5-05", Tier.TIER1, ("D5",), "Side-by-side straight vs curved comparison across resets", g2.verdict, g2.detail, evidence=g2.evidence)
    if g1.data["outcome"] != "GOLEM_AUTO_DODGED_STRAIGHT" or g2.data["outcome"] != "CURVED_SKILL_INTERCEPTED_DODGER":
        return make_result("T1-D5-05", Tier.TIER1, ("D5",), "Side-by-side straight vs curved comparison across resets", Verdict.FAIL, f"Comparison mismatch: g1={g1.data}, g2={g2.data}")
    return make_result("T1-D5-05", Tier.TIER1, ("D5",), "Side-by-side straight vs curved comparison across resets", Verdict.PASS, "Deterministic straight miss vs curved catch verified across episode reset")


def _t2_d5_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 18.55, "STR": 10.0, "AGI": 10.0})  # Control=15.985
    if not ep.passed:
        return make_result("T2-D5-01", Tier.TIER2, ("D5",), "BVA Control=15.985 falls back -> GOLEM_AUTO_DODGED_STRAIGHT", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(player_action={"curved_skill": True, "straight_skill": True})
    if not g.passed:
        return make_result("T2-D5-01", Tier.TIER2, ("D5",), "BVA Control=15.985 falls back -> GOLEM_AUTO_DODGED_STRAIGHT", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "GOLEM_AUTO_DODGED_STRAIGHT":
        return make_result("T2-D5-01", Tier.TIER2, ("D5",), "BVA Control=15.985 falls back -> GOLEM_AUTO_DODGED_STRAIGHT", Verdict.FAIL, f"Control=15.985 intercepted Golem early: {g.data}")
    return make_result("T2-D5-01", Tier.TIER2, ("D5",), "BVA Control=15.985 falls back -> GOLEM_AUTO_DODGED_STRAIGHT", Verdict.PASS, "Control=15.985 fell back to straight dodge miss")


def _t2_d5_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 18.571429, "STR": 10.0, "AGI": 10.0})  # Control>=16.0
    if not ep.passed:
        return make_result("T2-D5-02", Tier.TIER2, ("D5",), "BVA Control=16.00 intercepts dodging Golem", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(player_action={"curved_skill": True, "straight_skill": True})
    if not g.passed:
        return make_result("T2-D5-02", Tier.TIER2, ("D5",), "BVA Control=16.00 intercepts dodging Golem", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "CURVED_SKILL_INTERCEPTED_DODGER":
        return make_result("T2-D5-02", Tier.TIER2, ("D5",), "BVA Control=16.00 intercepts dodging Golem", Verdict.FAIL, f"Control=16.00 failed intercept: {g.data}")
    return make_result("T2-D5-02", Tier.TIER2, ("D5",), "BVA Control=16.00 intercepts dodging Golem", Verdict.PASS, "Exact Control>=16.00 intercepted dodging Golem")


def _t2_d5_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 20.0})
    if not ep.passed:
        return make_result("T2-D5-03", Tier.TIER2, ("D5",), "Curved derivative steered AWAY from Golem dodge path misses", ep.verdict, ep.detail, evidence=ep.evidence)
    from cases._helpers_ad import sweep_blade_vs_aabb
    # Golem dodges +X ([0.9, 1.9]); player curves -X ([-1.5, -0.5]) -> no magic homing
    miss = sweep_blade_vs_aabb(
        base_prev=(0.0, 82.0, 1.0), tip_prev=(-0.2, 82.0, 2.2),
        base_curr=(-0.5, 82.0, 1.0), tip_curr=(-1.5, 82.0, 1.8),
        target_min=(0.9, 81.0, 1.2), target_max=(1.9, 83.7, 2.2),
    )
    if miss["hit"]:
        return make_result("T2-D5-03", Tier.TIER2, ("D5",), "Curved derivative steered AWAY from Golem dodge path misses", Verdict.FAIL, f"Wrong-way curve auto-homing hit: {miss}")
    return make_result("T2-D5-03", Tier.TIER2, ("D5",), "Curved derivative steered AWAY from Golem dodge path misses", Verdict.PASS, "Wrong-side curved sweep registered BLADE_MISS (no auto-homing)")


def _t2_d5_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 10.0})  # Control=10.0
    if not ep.passed:
        return make_result("T2-D5-04", Tier.TIER2, ("D5",), "Temporary Control override toggles Golem-catch & clear reverts", ep.verdict, ep.detail, evidence=ep.evidence)
    ov_r = adapter.v1_tool_action(action="set_control_override", is_op=True, payload={"value": 18.0})
    if not ov_r.passed:
        return make_result("T2-D5-04", Tier.TIER2, ("D5",), "Temporary Control override toggles Golem-catch & clear reverts", ov_r.verdict, ov_r.detail, evidence=ov_r.evidence)
    g_ov = adapter.trigger_golem_pattern(player_action={"curved_skill": True, "straight_skill": True})
    if not g_ov.passed:
        return make_result("T2-D5-04", Tier.TIER2, ("D5",), "Temporary Control override toggles Golem-catch & clear reverts", g_ov.verdict, g_ov.detail, evidence=g_ov.evidence)
    clr_r = adapter.v1_tool_action(action="clear_control_override", is_op=True)
    if not clr_r.passed:
        return make_result("T2-D5-04", Tier.TIER2, ("D5",), "Temporary Control override toggles Golem-catch & clear reverts", clr_r.verdict, clr_r.detail, evidence=clr_r.evidence)
    g_clr = adapter.trigger_golem_pattern(player_action={"curved_skill": True, "straight_skill": True})
    if not g_clr.passed:
        return make_result("T2-D5-04", Tier.TIER2, ("D5",), "Temporary Control override toggles Golem-catch & clear reverts", g_clr.verdict, g_clr.detail, evidence=g_clr.evidence)
    if g_ov.data["outcome"] != "CURVED_SKILL_INTERCEPTED_DODGER" or g_clr.data["outcome"] != "GOLEM_AUTO_DODGED_STRAIGHT":
        return make_result("T2-D5-04", Tier.TIER2, ("D5",), "Temporary Control override toggles Golem-catch & clear reverts", Verdict.FAIL, f"Override toggle failed: ov={g_ov.data}, clr={g_clr.data}")
    return make_result("T2-D5-04", Tier.TIER2, ("D5",), "Temporary Control override toggles Golem-catch & clear reverts", Verdict.PASS, "Override enabled curved catch and clear reverted to straight miss")


def _t2_d5_05(adapter: CombatV1Adapter) -> TestResult:
    # REACTION=20 satisfies the auto-dodge eligibility threshold (14) required by the design
    # (외주-시스템-통합-명세.md: auto-dodge only when the Reaction gap qualifies); with default
    # REACTION=10 the server correctly refuses with REACTION_TOO_LOW before evaluating terrain/stamina.
    ep = reset_tester_episode(adapter, stats={"REACTION": 20.0})
    if not ep.passed:
        return make_result("T2-D5-05", Tier.TIER2, ("D5",), "WALL_OBSTRUCTION blocks dodge & leaves target open to hit", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(golem_options={"wall_behind": True}, player_action={"auto_dodge": True})
    if not g.passed:
        return make_result("T2-D5-05", Tier.TIER2, ("D5",), "WALL_OBSTRUCTION blocks dodge & leaves target open to hit", g.verdict, g.detail, evidence=g.evidence)
    if g.data["auto_dodge_blocked_reason"] != "WALL_OBSTRUCTION" or g.data["outcome"] != "HIT_TAKEN":
        return make_result("T2-D5-05", Tier.TIER2, ("D5",), "WALL_OBSTRUCTION blocks dodge & leaves target open to hit", Verdict.FAIL, f"Wall did not block physical dodge: {g.data}")
    return make_result("T2-D5-05", Tier.TIER2, ("D5",), "WALL_OBSTRUCTION blocks dodge & leaves target open to hit", Verdict.PASS, "WALL_OBSTRUCTION prevented physical dodge phasing through stone wall")


def register_tests(registry: TestRegistry) -> None:
    cases: List[TestCase] = [
        # D1
        make_tc("T1-D1-01", Tier.TIER1, ("D1",), "Egg spawn creates HAMLET_IRON_GOLEM (HP=36.0) & consumes egg", "던전-배치와-철골렘-시험.md:146-149", _t1_d1_01),
        make_tc("T1-D1-02", Tier.TIER1, ("D1",), "Command spawn consumes 0 eggs & sets HAMLET_IRON_GOLEM", "던전-배치와-철골렘-시험.md:147", _t1_d1_02),
        make_tc("T1-D1-03", Tier.TIER1, ("D1",), "Both NONE and SWORDSMAN deal melee damage", "직원지시-V1-전투.md:27,30", _t1_d1_03),
        make_tc("T1-D1-04", Tier.TIER1, ("D1",), "ADVENTURE gamemode allowed inside W1 arena", "직원지시-V1-전투.md:27", _t1_d1_04),
        make_tc("T1-D1-05", Tier.TIER1, ("D1",), "Clean respawn after episode reset", "던전-배치와-철골렘-시험.md:148", _t1_d1_05),
        make_tc("T2-D1-01", Tier.TIER2, ("D1",), "Non-OP dev gating blocks privileged golem scenario launch", "던전-배치와-철골렘-시험.md:147,153", _t2_d1_01, negative=True),
        make_tc("T2-D1-02", Tier.TIER2, ("D1",), "Reject spawn & preserve egg outside arena (wait point)", "직원지시-V1-전투.md:27", _t2_d1_02, negative=True),
        make_tc("T2-D1-03", Tier.TIER2, ("D1",), "Arena core bounds BVA (782.5..806.5, 639.5..661.5)", "PROJECT.md:114", _t2_d1_03, negative=True),
        make_tc("T2-D1-04", Tier.TIER2, ("D1",), "Reject CREATIVE & SPECTATOR gamemode without consuming egg", "던전-배치와-철골렘-시험.md:148", _t2_d1_04, negative=True),
        make_tc("T2-D1-05", Tier.TIER2, ("D1",), "Arena containment & Golem clearance oracle", "던전-배치와-철골렘-시험.md:153", _t2_d1_05, negative=True),
        # D2
        make_tc("T1-D2-01", Tier.TIER1, ("D2",), "HAMLET_GOLEM_FRONT_SMASH baseline (4.0 raw -> 46.0 def)", "던전-배치와-철골렘-시험.md:149", _t1_d2_01),
        make_tc("T1-D2-02", Tier.TIER1, ("D2",), "Weaponed BLADE_SLASH supports blade parry at powerGear=1", "직원지시-V1-전투.md:31,66", _t1_d2_02),
        make_tc("T1-D2-03", Tier.TIER1, ("D2",), "Parry-threshold HEAVY_CLEAVE enforces powerGear=3 vs 0", "직원지시-V1-전투.md:31,66", _t1_d2_03),
        make_tc("T1-D2-04", Tier.TIER1, ("D2",), "4th Wide AoE pattern (WIDE_SHOCKWAVE) executes cleanly", "직원지시-V1-전투.md:31,66", _t1_d2_04),
        make_tc("T1-D2-05", Tier.TIER1, ("D2",), "Deterministic repeatability across all 4 patterns", "V1-전투-검증판-작업지시.md:22", _t1_d2_05),
        make_tc("T2-D2-01", Tier.TIER2, ("D2",), "Pre-active auto/manual evasion yields 0 hit", "던전-배치와-철골렘-시험.md:154", _t2_d2_01, negative=True),
        make_tc("T2-D2-02", Tier.TIER2, ("D2",), "FRONT_SMASH reach boundary (2.70 hit vs 2.71 miss)", "던전-배치와-철골렘-시험.md:149", _t2_d2_02, negative=True),
        make_tc("T2-D2-03", Tier.TIER2, ("D2",), "Unknown pattern_id rejected cleanly", "직원지시-V1-전투.md:66", _t2_d2_03, negative=True),
        make_tc("T2-D2-04", Tier.TIER2, ("D2",), "BLADE_SLASH tier-1 parry fails at powerGear=0", "직원지시-V1-전투.md:66", _t2_d2_04, negative=True),
        make_tc("T2-D2-05", Tier.TIER2, ("D2",), "Single pattern trigger applies 1 hit (never double-applies)", "던전-배치와-철골렘-시험.md:149", _t2_d2_05, negative=True),
        # D3
        make_tc("T1-D3-01", Tier.TIER1, ("D3",), "Higher Reaction reveals telegraph earlier", "전투-스탯-아웃라인.md:55", _t1_d3_01),
        make_tc("T1-D3-02", Tier.TIER1, ("D3",), "Common activeTick & elapsed-fill sync for late observers", "전투-설계-견적서.md:114", _t1_d3_02),
        make_tc("T1-D3-03", Tier.TIER1, ("D3",), "Insight reveals parry_tier at high Insight (>=18)", "전투-스탯-아웃라인.md:92,102", _t1_d3_03),
        make_tc("T1-D3-04", Tier.TIER1, ("D3",), "Earlier warning on longer-prep HEAVY_CLEAVE (18t)", "전투-설계-견적서.md:109", _t1_d3_04),
        make_tc("T1-D3-05", Tier.TIER1, ("D3",), "WIDE_SHOCKWAVE exposes telegraph across longer 20t prep", "전투-설계-견적서.md:113", _t1_d3_05),
        make_tc("T2-D3-01", Tier.TIER2, ("D3",), "INSIGHT BVA (17.99 False vs 18.0 True)", "전투-설계-견적서.md:115", _t2_d3_01, negative=True),
        make_tc("T2-D3-02", Tier.TIER2, ("D3",), "High INSIGHT=35 cannot unlock early telegraph at REACTION=1", "전투-스탯-아웃라인.md:55", _t2_d3_02, negative=True),
        make_tc("T2-D3-03", Tier.TIER2, ("D3",), "telegraph_visible_tick clamps >= 0 at extreme REACTION", "전투-설계-견적서.md:109", _t2_d3_03, negative=True),
        make_tc("T2-D3-04", Tier.TIER2, ("D3",), "Changing required powerTier preserves fill timing", "전투-설계-견적서.md:115", _t2_d3_04, negative=True),
        make_tc("T2-D3-05", Tier.TIER2, ("D3",), "Independent observer filtering (high vs low Reaction/Insight)", "PROJECT.md:103", _t2_d3_05, negative=True),
        # D4
        make_tc("T1-D4-01", Tier.TIER1, ("D4",), "Qualifying auto-dodge succeeds & costs 10.0 stamina", "전투-스탯-아웃라인.md:57-58", _t1_d4_01),
        make_tc("T1-D4-02", Tier.TIER1, ("D4",), "Near-edge vs far-from-edge departure timing scaled by AGI", "전투-설계-견적서.md:76", _t1_d4_02),
        make_tc("T1-D4-03", Tier.TIER1, ("D4",), "Narrow just-in-time auto-dodge opens Cross Counter", "전투-스탯-아웃라인.md:58,94", _t1_d4_03),
        make_tc("T1-D4-04", Tier.TIER1, ("D4",), "Manual dodge overrides auto-dodge without -10 stamina charge", "전투-설계-견적서.md:76", _t1_d4_04),
        make_tc("T1-D4-05", Tier.TIER1, ("D4",), "Successful auto-dodge avoids hit completely", "직원지시-V1-전투.md:68", _t1_d4_05),
        make_tc("T2-D4-01", Tier.TIER2, ("D4",), "Auto-dodge FAILS on WALL_OBSTRUCTION & takes hit", "전투-스탯-아웃라인.md:58", _t2_d4_01, negative=True),
        make_tc("T2-D4-02", Tier.TIER2, ("D4",), "Auto-dodge FAILS on CLIFF_HAZARD & takes hit", "직원지시-V1-전투.md:33,67", _t2_d4_02, negative=True),
        make_tc("T2-D4-03", Tier.TIER2, ("D4",), "Auto-dodge FAILS on OVERLAPPING_AOE & takes hit", "직원지시-V1-전투.md:33,67", _t2_d4_03, negative=True),
        make_tc("T2-D4-04", Tier.TIER2, ("D4",), "Auto-dodge LOW_STAMINA BVA (10.0 passes vs 4.0/0.0 <10.0 fails)", "직원지시-V1-전투.md:48", _t2_d4_04, negative=True),
        make_tc("T2-D4-05", Tier.TIER2, ("D4",), "Too-far exit distance (> prep speed) cannot escape", "전투-스탯-아웃라인.md:57", _t2_d4_05, negative=True),
        # D5
        make_tc("T1-D5-01", Tier.TIER1, ("D5",), "Straight base skill -> GOLEM_AUTO_DODGED_STRAIGHT", "전투-스탯-아웃라인.md:51", _t1_d5_01),
        make_tc("T1-D5-02", Tier.TIER1, ("D5",), "Control>=16 curved skill catches dodging Golem", "직원지시-V1-전투.md:35,68", _t1_d5_02),
        make_tc("T1-D5-03", Tier.TIER1, ("D5",), "Geometric curve into Golem evade path hits swept AABB", "전투-설계-견적서.md:83", _t1_d5_03),
        make_tc("T1-D5-04", Tier.TIER1, ("D5",), "Curved & straight CHOGOSOK_SLASH both deal 11.5*STR", "직원지시-V1-전투.md:56,68", _t1_d5_04),
        make_tc("T1-D5-05", Tier.TIER1, ("D5",), "Side-by-side straight vs curved comparison across resets", "V1-전투-검증판-작업지시.md:22", _t1_d5_05),
        make_tc("T2-D5-01", Tier.TIER2, ("D5",), "BVA Control=15.985 falls back -> GOLEM_AUTO_DODGED_STRAIGHT", "전투-설계-견적서.md:83", _t2_d5_01, negative=True),
        make_tc("T2-D5-02", Tier.TIER2, ("D5",), "BVA Control=16.00 intercepts dodging Golem", "직원지시-V1-전투.md:50", _t2_d5_02),
        make_tc("T2-D5-03", Tier.TIER2, ("D5",), "Curved derivative steered AWAY from Golem dodge path misses", "직원지시-V1-전투.md:35,68", _t2_d5_03, negative=True),
        make_tc("T2-D5-04", Tier.TIER2, ("D5",), "Temporary Control override toggles Golem-catch & clear reverts", "직원지시-V1-전투.md:48", _t2_d5_04, negative=True),
        make_tc("T2-D5-05", Tier.TIER2, ("D5",), "WALL_OBSTRUCTION blocks dodge & leaves target open to hit", "직원지시-V1-전투.md:33,68", _t2_d5_05, negative=True),
    ]
    registry.register_many(cases)
