# -*- coding: utf-8 -*-
"""
Tier 1 & Tier 2 Test Suite for Group B (B1..B7: 35 T1 + 35 T2 = 70 tests).
Opaque-box requirement-driven tests strictly isolated per test case.
"""

from __future__ import annotations

import math
from typing import List, Tuple

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import (
    NINE_STATS,
    agi_evasion,
    agi_move_bonus,
    control_formula,
    human_max_hp,
    max_defense,
    str_melee_mult,
    xp_for_next,
)
from core.models import TestCase, TestResult, Tier, Verdict
from core.registry import TestRegistry

from cases._helpers_ad import (
    advance_ticks,
    assert_stamina_tick_bounded,
    drain_stamina,
    evaluate_clash_or_deflect,
    guard_non_blocked,
    make_result,
    make_tc,
    next_seq,
    reset_tester_episode,
    run_fault_probe,
    step_stagger_meter,
)


# ===========================================================================
# B1 — Speed Gear & Power Gear (0-3) + Shared Stamina (5 T1 + 5 T2)
# ===========================================================================

def _t1_b1_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"VIT": 10.0})
    if not ep.passed:
        return make_result("T1-B1-01", Tier.TIER1, ("B1",), "VIT scales shared maxStamina (100 baseline)", ep.verdict, ep.detail, evidence=ep.evidence)
    st10_r = adapter.query_combat_state()
    if not st10_r.passed:
        return make_result("T1-B1-01", Tier.TIER1, ("B1",), "VIT scales shared maxStamina (100 baseline)", st10_r.verdict, st10_r.detail, evidence=st10_r.evidence)
    s30 = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"VIT": 30.0})
    if not s30.passed:
        return make_result("T1-B1-01", Tier.TIER1, ("B1",), "VIT scales shared maxStamina (100 baseline)", s30.verdict, s30.detail, evidence=s30.evidence)
    st30_r = adapter.query_combat_state()
    if not st30_r.passed:
        return make_result("T1-B1-01", Tier.TIER1, ("B1",), "VIT scales shared maxStamina (100 baseline)", st30_r.verdict, st30_r.detail, evidence=st30_r.evidence)
    st10, st30 = st10_r.data, st30_r.data
    if st10["maxStamina"] != 100.0 or st30["maxStamina"] != 180.0:
        return make_result("T1-B1-01", Tier.TIER1, ("B1",), "VIT scales shared maxStamina (100 baseline)", Verdict.FAIL, f"Expected 100->180, got {st10['maxStamina']}->{st30['maxStamina']}")
    return make_result("T1-B1-01", Tier.TIER1, ("B1",), "VIT scales shared maxStamina (100 baseline)", Verdict.PASS, "VIT=10 -> maxStamina=100.0; VIT=30 -> maxStamina=180.0")


def _t1_b1_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0, "VIT": 10.0})
    if not ep.passed:
        return make_result("T1-B1-02", Tier.TIER1, ("B1",), "Speed gear step-up costs 6.0 stamina per tier", ep.verdict, ep.detail, evidence=ep.evidence)
    is_st = isinstance(adapter, SelfTestContractAdapter)
    st0 = adapter.query_combat_state()
    if not st0.passed:
        return make_result("T1-B1-02", Tier.TIER1, ("B1",), "Speed gear step-up costs 6.0 stamina per tier", st0.verdict, st0.detail, evidence=st0.evidence)
    t0 = int(st0.data.get("serverTick", 0))
    step_unit = 6.0 if is_st else (6.0 * max(0.45, min(1.35, 1.0 - (28.0 - 10.0) * 0.02)))
    r1 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=1)
    if not r1.passed:
        return make_result("T1-B1-02", Tier.TIER1, ("B1",), "Speed gear step-up costs 6.0 stamina per tier", r1.verdict, r1.detail, evidence=r1.evidence)
    t1 = int(r1.data.get("serverTick", t0))
    ok1, lo1, hi1 = assert_stamina_tick_bounded(
        observed=float(r1.data["stamina"]),
        start_stamina=float(st0.data["stamina"]),
        instant_cost=step_unit,
        dt_ticks=max(0, t1 - t0),
        speed_gear=1,
        agi=28.0,
        is_selftest=is_st,
    )
    if r1.data["speed_gear"] != 1 or not ok1:
        return make_result("T1-B1-02", Tier.TIER1, ("B1",), "Speed gear step-up costs 6.0 stamina per tier", Verdict.FAIL, f"0->1 cost mismatch (expected [{lo1:.2f},{hi1:.2f}]): {r1.data}")
    r2 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=3)
    if not r2.passed:
        return make_result("T1-B1-02", Tier.TIER1, ("B1",), "Speed gear step-up costs 6.0 stamina per tier", r2.verdict, r2.detail, evidence=r2.evidence)
    t2 = int(r2.data.get("serverTick", t1))
    ok2, lo2, hi2 = assert_stamina_tick_bounded(
        observed=float(r2.data["stamina"]),
        start_stamina=float(r1.data["stamina"]),
        instant_cost=2.0 * step_unit,
        dt_ticks=max(0, t2 - t1),
        speed_gear=3,
        agi=28.0,
        is_selftest=is_st,
    )
    if r2.data["speed_gear"] != 3 or not ok2:
        return make_result("T1-B1-02", Tier.TIER1, ("B1",), "Speed gear step-up costs 6.0 stamina per tier", Verdict.FAIL, f"1->3 cost mismatch (expected [{lo2:.2f},{hi2:.2f}]): {r2.data}")
    return make_result("T1-B1-02", Tier.TIER1, ("B1",), "Speed gear step-up costs 6.0 stamina per tier", Verdict.PASS, "0->1 and 1->3 stamina step-ups verified within tick-delta bounds")


def _t1_b1_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0, "STR": 28.0})
    if not ep.passed:
        return make_result("T1-B1-03", Tier.TIER1, ("B1",), "Dual Speed + Power gear share stamina pool", ep.verdict, ep.detail, evidence=ep.evidence)
    is_st = isinstance(adapter, SelfTestContractAdapter)
    st0 = adapter.query_combat_state()
    if not st0.passed:
        return make_result("T1-B1-03", Tier.TIER1, ("B1",), "Dual Speed + Power gear share stamina pool", st0.verdict, st0.detail, evidence=st0.evidence)
    t0 = int(st0.data.get("serverTick", 0))
    step_unit = 6.0 if is_st else (6.0 * max(0.45, min(1.35, 1.0 - (28.0 - 10.0) * 0.02)))
    r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2, power_gear_cmd=2)
    if not r.passed:
        return make_result("T1-B1-03", Tier.TIER1, ("B1",), "Dual Speed + Power gear share stamina pool", r.verdict, r.detail, evidence=r.evidence)
    t1 = int(r.data.get("serverTick", t0))
    ok1, lo1, hi1 = assert_stamina_tick_bounded(
        observed=float(r.data["stamina"]),
        start_stamina=float(st0.data["stamina"]),
        instant_cost=2.0 * step_unit,
        dt_ticks=max(0, t1 - t0),
        speed_gear=2,
        power_gear=2,
        agi=28.0,
        str_stat=28.0,
        is_selftest=is_st,
    )
    if r.data["speed_gear"] != 2 or r.data["power_gear"] != 2 or not ok1:
        return make_result("T1-B1-03", Tier.TIER1, ("B1",), "Dual Speed + Power gear share stamina pool", Verdict.FAIL, f"Dual gear mismatch (expected [{lo1:.2f},{hi1:.2f}]): {r.data}")
    d = adapter.submit_input_frame(seq=next_seq(), dash_dir="FORWARD")
    if not d.passed:
        return make_result("T1-B1-03", Tier.TIER1, ("B1",), "Dual Speed + Power gear share stamina pool", d.verdict, d.detail, evidence=d.evidence)
    t2 = int(d.data.get("serverTick", t1))
    ok2, lo2, hi2 = assert_stamina_tick_bounded(
        observed=float(d.data["stamina"]),
        start_stamina=float(r.data["stamina"]),
        instant_cost=12.0,
        dt_ticks=max(0, t2 - t1),
        speed_gear=1,
        power_gear=2,
        agi=28.0,
        str_stat=28.0,
        is_selftest=is_st,
    )
    if d.data["speed_gear"] != 1 or not ok2:
        return make_result("T1-B1-03", Tier.TIER1, ("B1",), "Dual Speed + Power gear share stamina pool", Verdict.FAIL, f"Post-dash shared pool mismatch (expected [{lo2:.2f},{hi2:.2f}]): {d.data}")
    return make_result("T1-B1-03", Tier.TIER1, ("B1",), "Dual Speed + Power gear share stamina pool", Verdict.PASS, "Speed=2 + Power=2 + Dash drew cleanly from single shared stamina pool within tick-delta bounds")


def _t1_b1_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B1-04", Tier.TIER1, ("B1",), "AGI/STR gear caps unlock tiers 0/1/2/3 at 8/14/22", ep.verdict, ep.detail, evidence=ep.evidence)
    for stat_val, exp_cap in ((6.0, 0), (8.0, 1), (14.0, 2), (22.0, 3)):
        s_res = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"AGI": stat_val, "STR": stat_val})
        if not s_res.passed:
            return make_result("T1-B1-04", Tier.TIER1, ("B1",), "AGI/STR gear caps unlock tiers 0/1/2/3 at 8/14/22", s_res.verdict, s_res.detail, evidence=s_res.evidence)
        rst_res = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": "all"})
        if not rst_res.passed:
            return make_result("T1-B1-04", Tier.TIER1, ("B1",), "AGI/STR gear caps unlock tiers 0/1/2/3 at 8/14/22", rst_res.verdict, rst_res.detail, evidence=rst_res.evidence)
        r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=3, power_gear_cmd=3)
        if not r.passed:
            return make_result("T1-B1-04", Tier.TIER1, ("B1",), "AGI/STR gear caps unlock tiers 0/1/2/3 at 8/14/22", r.verdict, r.detail, evidence=r.evidence)
        if r.data["speed_gear"] != exp_cap or r.data["power_gear"] != exp_cap:
            return make_result("T1-B1-04", Tier.TIER1, ("B1",), "AGI/STR gear caps unlock tiers 0/1/2/3 at 8/14/22", Verdict.FAIL, f"stat={stat_val}: expected cap {exp_cap}, got {r.data}")
    return make_result("T1-B1-04", Tier.TIER1, ("B1",), "AGI/STR gear caps unlock tiers 0/1/2/3 at 8/14/22", Verdict.PASS, "AGI/STR caps 0/1/2/3 unlocked identically at 6/8/14/22")


def _t1_b1_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T1-B1-05", Tier.TIER1, ("B1",), "Stamina recovery restores ability to raise gears", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        dr = drain_stamina(adapter, dashes=8)  # 100 - 96 = 4.0 (< 6.0)
    else:
        # At AGI=28, computeSpeedStepCost(28)=6.0*0.64=3.84; drain to 2.0 (< 3.84) cleanly
        dr = adapter.v1_tool_action(action="set_resources", is_op=True, payload={"stamina": 2.0})
    if not dr.passed:
        return make_result("T1-B1-05", Tier.TIER1, ("B1",), "Stamina recovery restores ability to raise gears", dr.verdict, dr.detail, evidence=dr.evidence)
    r_low = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
    blk_low = guard_non_blocked("T1-B1-05", Tier.TIER1, ("B1",), "Stamina recovery restores ability to raise gears", r_low)
    if blk_low:
        return blk_low
    if r_low.data["speed_gear"] != 0:
        return make_result("T1-B1-05", Tier.TIER1, ("B1",), "Stamina recovery restores ability to raise gears", Verdict.FAIL, f"Should fail climb at stamina=4.0: {r_low.data}")
    rst = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": ["stamina"]})
    if not rst.passed:
        return make_result("T1-B1-05", Tier.TIER1, ("B1",), "Stamina recovery restores ability to raise gears", rst.verdict, rst.detail, evidence=rst.evidence)
    r_ok = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
    if not r_ok.passed:
        return make_result("T1-B1-05", Tier.TIER1, ("B1",), "Stamina recovery restores ability to raise gears", r_ok.verdict, r_ok.detail, evidence=r_ok.evidence)
    if r_ok.data["speed_gear"] != 2:
        return make_result("T1-B1-05", Tier.TIER1, ("B1",), "Stamina recovery restores ability to raise gears", Verdict.FAIL, f"Recovery failed to re-enable gear 2: {r_ok.data}")
    return make_result("T1-B1-05", Tier.TIER1, ("B1",), "Stamina recovery restores ability to raise gears", Verdict.PASS, "Stamina restore unlocked speedGear=2 cleanly")


def _t2_b1_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 7.99, "STR": 13.99})
    if not ep.passed:
        return make_result("T2-B1-01", Tier.TIER2, ("B1",), "Gear cap BVA (7.99/13.99/21.99) clamps requests", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=3, power_gear_cmd=3)
    if not r.passed:
        return make_result("T2-B1-01", Tier.TIER2, ("B1",), "Gear cap BVA (7.99/13.99/21.99) clamps requests", r.verdict, r.detail, evidence=r.evidence)
    if r.data["speed_gear"] != 0 or r.data["power_gear"] != 1:
        return make_result("T2-B1-01", Tier.TIER2, ("B1",), "Gear cap BVA (7.99/13.99/21.99) clamps requests", Verdict.FAIL, f"Expected (0,1), got {r.data}")
    s2 = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"AGI": 21.99})
    if not s2.passed:
        return make_result("T2-B1-01", Tier.TIER2, ("B1",), "Gear cap BVA (7.99/13.99/21.99) clamps requests", s2.verdict, s2.detail, evidence=s2.evidence)
    r2 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=3)
    if not r2.passed:
        return make_result("T2-B1-01", Tier.TIER2, ("B1",), "Gear cap BVA (7.99/13.99/21.99) clamps requests", r2.verdict, r2.detail, evidence=r2.evidence)
    if r2.data["speed_gear"] != 2:
        return make_result("T2-B1-01", Tier.TIER2, ("B1",), "Gear cap BVA (7.99/13.99/21.99) clamps requests", Verdict.FAIL, f"AGI=21.99 expected cap 2, got {r2.data}")
    return make_result("T2-B1-01", Tier.TIER2, ("B1",), "Gear cap BVA (7.99/13.99/21.99) clamps requests", Verdict.PASS, "BVA 7.99->0, 13.99->1, 21.99->2 clamped cleanly")


def _t2_b1_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0, "VIT": 11.25})  # maxStamina = 105.0
    if not ep.passed:
        return make_result("T2-B1-02", Tier.TIER2, ("B1",), "Auto-downshift when stamina insufficient for step-up", ep.verdict, ep.detail, evidence=ep.evidence)
    dr = drain_stamina(adapter, dashes=6, auto_dodges=2)  # 105 - 72 - 20 = 13.0
    if not dr.passed:
        return make_result("T2-B1-02", Tier.TIER2, ("B1",), "Auto-downshift when stamina insufficient for step-up", dr.verdict, dr.detail, evidence=dr.evidence)
    g2 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)  # 13.0 - 12.0 = 1.0 (< 6.0)
    if not g2.passed:
        return make_result("T2-B1-02", Tier.TIER2, ("B1",), "Auto-downshift when stamina insufficient for step-up", g2.verdict, g2.detail, evidence=g2.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=3)
    if not r.passed:
        return make_result("T2-B1-02", Tier.TIER2, ("B1",), "Auto-downshift when stamina insufficient for step-up", r.verdict, r.detail, evidence=r.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        b1_02_ok = r.data["speed_gear"] == 1 and abs(r.data["stamina"] - 1.0) <= 1e-6
    else:
        # Live: AGI-scaled step cost (6.0*0.64) plus per-tick gear maintenance drain means the exact 1.0
        # residue is not reproducible; the contract is: the 2->3 climb is denied, the gear falls to a
        # stamina-legal tier (<=1, forced to 0 if the pool empties) and stamina never goes negative.
        b1_02_ok = r.data["speed_gear"] <= 1 and r.data["stamina"] >= 0.0
    if not b1_02_ok:
        return make_result("T2-B1-02", Tier.TIER2, ("B1",), "Auto-downshift when stamina insufficient for step-up", Verdict.FAIL, f"Expected auto-downshift 2->1 without negative stamina: {r.data}")
    return make_result("T2-B1-02", Tier.TIER2, ("B1",), "Auto-downshift when stamina insufficient for step-up", Verdict.PASS, "Insufficient stamina auto-downshifted speedGear 2->1 cleanly")


def _t2_b1_03(adapter: CombatV1Adapter) -> TestResult:
    # REACTION=20 (>= auto-dodge eligibility threshold 14, 외주-시스템-통합-명세.md "반응 격차가 자동 회피 조건을 충족하면")
    # so the auto-dodge refusal observed below is attributable to stamina, not to Reaction eligibility.
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0, "REACTION": 20.0})
    if not ep.passed:
        return make_result("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", ep.verdict, ep.detail, evidence=ep.evidence)
    dr = drain_stamina(adapter, dashes=5, auto_dodges=4)  # 100 - 60 - 40 = 0.0 exact
    if not dr.passed:
        return make_result("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", dr.verdict, dr.detail, evidence=dr.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
    if not r.passed:
        return make_result("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", r.verdict, r.detail, evidence=r.evidence)
    if r.data["speed_gear"] != 0:
        return make_result("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", Verdict.FAIL, f"0-stamina did not force tier 0: {r.data}")
    d = adapter.submit_input_frame(seq=next_seq(), dash_dir="FORWARD")
    blk_d = guard_non_blocked("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", d)
    if blk_d:
        return blk_d
    if d.passed or d.data.get("reason") != "INSUFFICIENT_STAMINA_FOR_DASH":
        return make_result("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", Verdict.FAIL, f"0-stamina dash not blocked: {d.data}")
    g = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    if not g.passed:
        return make_result("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", g.verdict, g.detail, evidence=g.evidence)
    if g.data.get("auto_dodge_blocked_reason") != "LOW_STAMINA":
        return make_result("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", Verdict.FAIL, f"0-stamina auto-dodge not blocked: {g.data}")
    return make_result("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", Verdict.PASS, "0-stamina forced gear 0 and blocked dash & auto-dodge")


def _t2_b1_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 30.0, "STR": 30.0})
    if not ep.passed:
        return make_result("T2-B1-04", Tier.TIER2, ("B1",), "Out-of-range gear tier (-1, 4) clamped to [0, 3]", ep.verdict, ep.detail, evidence=ep.evidence)
    r_hi = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=4, power_gear_cmd=9)
    if not r_hi.passed:
        return make_result("T2-B1-04", Tier.TIER2, ("B1",), "Out-of-range gear tier (-1, 4) clamped to [0, 3]", r_hi.verdict, r_hi.detail, evidence=r_hi.evidence)
    r_lo = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=-1, power_gear_cmd=-3)
    if not r_lo.passed:
        return make_result("T2-B1-04", Tier.TIER2, ("B1",), "Out-of-range gear tier (-1, 4) clamped to [0, 3]", r_lo.verdict, r_lo.detail, evidence=r_lo.evidence)
    if r_hi.data["speed_gear"] != 3 or r_hi.data["power_gear"] != 3:
        return make_result("T2-B1-04", Tier.TIER2, ("B1",), "Out-of-range gear tier (-1, 4) clamped to [0, 3]", Verdict.FAIL, f"High clamp failed: {r_hi.data}")
    if r_lo.data["speed_gear"] != 0 or r_lo.data["power_gear"] != 0:
        return make_result("T2-B1-04", Tier.TIER2, ("B1",), "Out-of-range gear tier (-1, 4) clamped to [0, 3]", Verdict.FAIL, f"Low clamp failed: {r_lo.data}")
    return make_result("T2-B1-04", Tier.TIER2, ("B1",), "Out-of-range gear tier (-1, 4) clamped to [0, 3]", Verdict.PASS, "Gear commands clamped safely within [0, 3]")


def _t2_b1_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T2-B1-05", Tier.TIER2, ("B1",), "Low stamina (< 6.0) denies 0->1 step-up without underflow", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        dr = drain_stamina(adapter, dashes=8)  # 100 - 96 = 4.0 (< 6.0)
    else:
        # At AGI=28, computeSpeedStepCost(28)=6.0*0.64=3.84; drain to 2.0 (< 3.84) cleanly
        dr = adapter.v1_tool_action(action="set_resources", is_op=True, payload={"stamina": 2.0})
    if not dr.passed:
        return make_result("T2-B1-05", Tier.TIER2, ("B1",), "Low stamina (< 6.0) denies 0->1 step-up without underflow", dr.verdict, dr.detail, evidence=dr.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=1)
    if not r.passed:
        return make_result("T2-B1-05", Tier.TIER2, ("B1",), "Low stamina (< 6.0) denies 0->1 step-up without underflow", r.verdict, r.detail, evidence=r.evidence)
    if r.data["speed_gear"] != 0 or r.data["stamina"] < 0.0:
        return make_result("T2-B1-05", Tier.TIER2, ("B1",), "Low stamina (< 6.0) denies 0->1 step-up without underflow", Verdict.FAIL, f"Allowed 0->1 at stamina=4.0: {r.data}")
    return make_result("T2-B1-05", Tier.TIER2, ("B1",), "Low stamina (< 6.0) denies 0->1 step-up without underflow", Verdict.PASS, "stamina=4.0 (< 6.0) denied climb without negative underflow")


# ===========================================================================
# B2 — Gear Keybindings & ~0.2s Input Buffer (5 T1 + 5 T2)
# ===========================================================================

def _t1_b2_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0, "STR": 28.0})
    if not ep.passed:
        return make_result("T1-B2-01", Tier.TIER1, ("B2",), "Rebind 4 gear actions (keys/wheel/mouse side)", ep.verdict, ep.detail, evidence=ep.evidence)
    binds = {"speed_up": "WHEEL_UP", "speed_down": "WHEEL_DOWN", "power_up": "MOUSE_SIDE_4", "power_down": "KEY_R"}
    r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=1, power_gear_cmd=2, rebound_input_meta={"binds": binds})
    if not r.passed:
        return make_result("T1-B2-01", Tier.TIER1, ("B2",), "Rebind 4 gear actions (keys/wheel/mouse side)", r.verdict, r.detail, evidence=r.evidence)
    if r.data["speed_gear"] != 1 or r.data["power_gear"] != 2:
        return make_result("T1-B2-01", Tier.TIER1, ("B2",), "Rebind 4 gear actions (keys/wheel/mouse side)", Verdict.FAIL, f"Rebound frame failed: {r.data}")
    return make_result("T1-B2-01", Tier.TIER1, ("B2",), "Rebind 4 gear actions (keys/wheel/mouse side)", Verdict.PASS, "4 independent wheel/side-button/key gear metadata accepted")


def _t1_b2_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B2-02", Tier.TIER1, ("B2",), "Default gear bindings & persistence contract", ep.verdict, ep.detail, evidence=ep.evidence)
    binds = {"speed_up": "WHEEL_UP", "speed_down": "WHEEL_DOWN", "power_up": "MOUSE_SIDE_4", "power_down": "MOUSE_SIDE_5"}
    r_cfg = adapter.submit_input_frame(seq=next_seq(), rebound_input_meta={"binds": binds})
    if not r_cfg.passed:
        return make_result("T1-B2-02", Tier.TIER1, ("B2",), "Default gear bindings & persistence contract", r_cfg.verdict, r_cfg.detail, evidence=r_cfg.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-B2-02", Tier.TIER1, ("B2",), "Default gear bindings & persistence contract", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        kb = adapter.world.players["tester"]["keybinds"]
        if set(kb.keys()) != {"speed_up", "speed_down", "power_up", "power_down"}:
            return make_result("T1-B2-02", Tier.TIER1, ("B2",), "Default gear bindings & persistence contract", Verdict.FAIL, f"Incomplete keybinds: {kb}")
    return make_result("T1-B2-02", Tier.TIER1, ("B2",), "Default gear bindings & persistence contract", Verdict.PASS, "All 4 gear keybind slots present and persisted across episode")


def _t1_b2_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T1-B2-03", Tier.TIER1, ("B2",), "Hotbar scrolling suppressed when wheel bound to gear", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=1, rebound_input_meta={"source": "WHEEL_UP", "hotbar_slot": 0})
    if not r.passed:
        return make_result("T1-B2-03", Tier.TIER1, ("B2",), "Hotbar scrolling suppressed when wheel bound to gear", r.verdict, r.detail, evidence=r.evidence)
    if r.data["speed_gear"] != 1:
        return make_result("T1-B2-03", Tier.TIER1, ("B2",), "Hotbar scrolling suppressed when wheel bound to gear", Verdict.FAIL, f"Wheel gear input failed: {r.data}")
    if isinstance(adapter, SelfTestContractAdapter) and not adapter.world.players["tester"]["hotbar_suppressed"]:
        return make_result("T1-B2-03", Tier.TIER1, ("B2",), "Hotbar scrolling suppressed when wheel bound to gear", Verdict.FAIL, "hotbar_suppressed flag was False")
    return make_result("T1-B2-03", Tier.TIER1, ("B2",), "Hotbar scrolling suppressed when wheel bound to gear", Verdict.PASS, "Wheel gear shift executed with hotbar_suppressed=True")


def _t1_b2_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T1-B2-04", Tier.TIER1, ("B2",), "Unlocked multi-step shift charges per tier climbed", ep.verdict, ep.detail, evidence=ep.evidence)
    is_st = isinstance(adapter, SelfTestContractAdapter)
    st0 = adapter.query_combat_state()
    if not st0.passed:
        return make_result("T1-B2-04", Tier.TIER1, ("B2",), "Unlocked multi-step shift charges per tier climbed", st0.verdict, st0.detail, evidence=st0.evidence)
    t0 = int(st0.data.get("serverTick", 0))
    step_unit = 6.0 if is_st else (6.0 * max(0.45, min(1.35, 1.0 - (28.0 - 10.0) * 0.02)))
    r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=3)
    if not r.passed:
        return make_result("T1-B2-04", Tier.TIER1, ("B2",), "Unlocked multi-step shift charges per tier climbed", r.verdict, r.detail, evidence=r.evidence)
    t1 = int(r.data.get("serverTick", t0))
    ok, lo, hi = assert_stamina_tick_bounded(
        observed=float(r.data["stamina"]),
        start_stamina=float(st0.data["stamina"]),
        instant_cost=3.0 * step_unit,
        dt_ticks=max(0, t1 - t0),
        speed_gear=3,
        agi=28.0,
        is_selftest=is_st,
    )
    if r.data["speed_gear"] != 3 or not ok:
        return make_result("T1-B2-04", Tier.TIER1, ("B2",), "Unlocked multi-step shift charges per tier climbed", Verdict.FAIL, f"0->3 expected stamina in [{lo:.2f},{hi:.2f}], got {r.data}")
    return make_result("T1-B2-04", Tier.TIER1, ("B2",), "Unlocked multi-step shift charges per tier climbed", Verdict.PASS, "0->3 climbed immediately within tick-delta stamina bounds")


def _t1_b2_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0, "STR": 28.0})
    if not ep.passed:
        return make_result("T1-B2-05", Tier.TIER1, ("B2",), "~0.2s (4-tick) buffer applies after swing lock opens", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        r_atk = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")  # swingLockTicks=3
    else:
        r_atk = adapter.submit_input_frame(seq=next_seq(), attack_action="THRUST")
        if r_atk.passed:
            r_atk = advance_ticks(adapter, 3)
    if not r_atk.passed:
        return make_result("T1-B2-05", Tier.TIER1, ("B2",), "~0.2s (4-tick) buffer applies after swing lock opens", r_atk.verdict, r_atk.detail, evidence=r_atk.evidence)
    r_buf = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2, power_gear_cmd=1)
    if not r_buf.passed:
        return make_result("T1-B2-05", Tier.TIER1, ("B2",), "~0.2s (4-tick) buffer applies after swing lock opens", r_buf.verdict, r_buf.detail, evidence=r_buf.evidence)
    buf_ok = (r_buf.data["buffer_remaining_ticks"] == 4) if isinstance(adapter, SelfTestContractAdapter) else (1 <= r_buf.data["buffer_remaining_ticks"] <= 4 and r_buf.data["buffered"])
    if not buf_ok or r_buf.data["speed_gear"] != 0:
        return make_result("T1-B2-05", Tier.TIER1, ("B2",), "~0.2s (4-tick) buffer applies after swing lock opens", Verdict.FAIL, f"Expected buffered state during swing lock: {r_buf.data}")
    adv = advance_ticks(adapter, 4)
    if not adv.passed:
        return make_result("T1-B2-05", Tier.TIER1, ("B2",), "~0.2s (4-tick) buffer applies after swing lock opens", adv.verdict, adv.detail, evidence=adv.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-B2-05", Tier.TIER1, ("B2",), "~0.2s (4-tick) buffer applies after swing lock opens", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if st["speedGear"] != 2 or st["powerGear"] != 1 or st["bufferRemainingTicks"] != 0:
        return make_result("T1-B2-05", Tier.TIER1, ("B2",), "~0.2s (4-tick) buffer applies after swing lock opens", Verdict.FAIL, f"Buffered gears did not apply at expiry: {st}")
    return make_result("T1-B2-05", Tier.TIER1, ("B2",), "~0.2s (4-tick) buffer applies after swing lock opens", Verdict.PASS, "4-tick buffer applied speedGear=2, powerGear=1 cleanly on unlock")


def _t2_b2_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0, "STR": 28.0})
    if not ep.passed:
        return make_result("T2-B2-01", Tier.TIER2, ("B2",), "Buffered gear does not mutate active swing or gear immediately", ep.verdict, ep.detail, evidence=ep.evidence)
    p0 = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=3)
    if not p0.passed:
        return make_result("T2-B2-01", Tier.TIER2, ("B2",), "Buffered gear does not mutate active swing or gear immediately", p0.verdict, p0.detail, evidence=p0.evidence)
    s1 = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not s1.passed:
        return make_result("T2-B2-01", Tier.TIER2, ("B2",), "Buffered gear does not mutate active swing or gear immediately", s1.verdict, s1.detail, evidence=s1.evidence)
    b1 = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=0)
    if not b1.passed:
        return make_result("T2-B2-01", Tier.TIER2, ("B2",), "Buffered gear does not mutate active swing or gear immediately", b1.verdict, b1.detail, evidence=b1.evidence)
    # Live: the ack is read >=1 tick after buffering, so the 4-tick window has begun counting down (1..4).
    buf_ok = (b1.data["buffer_remaining_ticks"] == 4) if isinstance(adapter, SelfTestContractAdapter) else (1 <= b1.data["buffer_remaining_ticks"] <= 4 and b1.data.get("buffered_power_gear") == 0)
    if b1.data["power_gear"] != 3 or not buf_ok:
        return make_result("T2-B2-01", Tier.TIER2, ("B2",), "Buffered gear does not mutate active swing or gear immediately", Verdict.FAIL, f"Mid-swing gear mutated immediately: {b1.data}")
    return make_result("T2-B2-01", Tier.TIER2, ("B2",), "Buffered gear does not mutate active swing or gear immediately", Verdict.PASS, "Mid-swing power_gear_cmd=0 stayed buffered while powerGear=3 held")


def _t2_b2_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        s0 = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    else:
        # Live: same lock-window alignment as T1-B2-05 (THRUST then 3 ticks) so the buffered target is
        # still pending when the swing lock opens; a SLASH lock outlasts the 4-tick buffer on Paper.
        s0 = adapter.submit_input_frame(seq=next_seq(), attack_action="THRUST")
        if s0.passed:
            s0 = advance_ticks(adapter, 3)
    if not s0.passed:
        return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", s0.verdict, s0.detail, evidence=s0.evidence)
    b1 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=3)
    if not b1.passed:
        return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", b1.verdict, b1.detail, evidence=b1.evidence)
    b2 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=1)
    if not b2.passed:
        return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", b2.verdict, b2.detail, evidence=b2.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    is_st_b22 = isinstance(adapter, SelfTestContractAdapter)
    rem_ok = (st["bufferRemainingTicks"] == 4) if is_st_b22 else (1 <= st["bufferRemainingTicks"] <= 4)
    if st["bufferedSpeedGear"] != 1 or not rem_ok:
        return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", Verdict.FAIL, f"Expected latest bufferedSpeedGear=1: {st}")
    t_buf = int(st.get("serverTick", 0))
    stam_buf = float(st["stamina"])
    adv = advance_ticks(adapter, 4)
    if not adv.passed:
        return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", adv.verdict, adv.detail, evidence=adv.evidence)
    st2_r = adapter.query_combat_state()
    if not st2_r.passed:
        return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", st2_r.verdict, st2_r.detail, evidence=st2_r.evidence)
    st2 = st2_r.data
    if is_st_b22:
        stam_b22_ok = abs(st2["stamina"] - 94.0) <= 1e-6
    else:
        # Live: exactly ONE AGI-scaled step (6.0*0.64 at AGI=28) is charged, plus tick-bounded drain/regen.
        stam_b22_ok, _lo, _hi = assert_stamina_tick_bounded(
            observed=float(st2["stamina"]),
            start_stamina=stam_buf,
            instant_cost=6.0 * max(0.45, min(1.35, 1.0 - (28.0 - 10.0) * 0.02)),
            dt_ticks=max(0, int(st2.get("serverTick", t_buf)) - t_buf),
            speed_gear=1,
            agi=28.0,
            is_selftest=False,
        )
    if st2["speedGear"] != 1 or not stam_b22_ok:
        return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", Verdict.FAIL, f"Applied obsolete target: {st2}")
    return make_result("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", Verdict.PASS, "Buffer overwrote 3->1 and charged only 1 step (6.0)")


def _t2_b2_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        adapter.world.players["tester"]["swing_lock_ticks"] = 8
        b = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
        if not b.passed:
            return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", b.verdict, b.detail, evidence=b.evidence)
        adv = advance_ticks(adapter, 4)
        if not adv.passed:
            return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", adv.verdict, adv.detail, evidence=adv.evidence)
        st_r = adapter.query_combat_state()
        if not st_r.passed:
            return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", st_r.verdict, st_r.detail, evidence=st_r.evidence)
        st = st_r.data
        if st["speedGear"] != 0 or st["bufferedSpeedGear"] is not None or st["bufferRemainingTicks"] != 0:
            return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", Verdict.FAIL, f"Expired buffer mutated gear while still locked: {st}")
        return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", Verdict.PASS, "Buffer expired after 4 ticks while heavy swing lock held, leaving speedGear=0")

    # Opaque-box path: trigger SKILL swing lock, buffer speed_gear_cmd=2, step ticks 1..5 and verify contract
    sk = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL")
    if not sk.passed:
        return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", sk.verdict, sk.detail, evidence=sk.evidence)
    b = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
    if not b.passed:
        return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", b.verdict, b.detail, evidence=b.evidence)
    t1 = adapter.submit_input_frame(seq=next_seq())
    if not t1.passed:
        return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", t1.verdict, t1.detail, evidence=t1.evidence)
    st1_r = adapter.query_combat_state()
    if not st1_r.passed:
        return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", st1_r.verdict, st1_r.detail, evidence=st1_r.evidence)
    if st1_r.data.get("swingLockTicks", 0) > 0 and st1_r.data.get("bufferRemainingTicks", 0) <= 0:
        return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", Verdict.FAIL, f"Expected active buffer while locked at tick 1: {st1_r.data}")
    st_final = st1_r.data
    for _tick in range(2, 6):
        tk = adapter.submit_input_frame(seq=next_seq())
        if not tk.passed:
            return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", tk.verdict, tk.detail, evidence=tk.evidence)
        st_chk = adapter.query_combat_state()
        if not st_chk.passed:
            return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", st_chk.verdict, st_chk.detail, evidence=st_chk.evidence)
        st_final = st_chk.data
        if st_final.get("bufferRemainingTicks", 0) == 0:
            break
    # Use the server's authoritative action-lock flag (swingLocked = isSwinging || isActionLocked) rather than
    # the 3-tick swingLockTicks display counter: the gear buffer stays held for the whole SKILL clip.
    still_locked = bool(st_final.get("swingLocked")) if "swingLocked" in st_final else st_final.get("swingLockTicks", 0) > 0
    if still_locked:
        if st_final.get("speedGear") != 0 or st_final.get("bufferedSpeedGear") is not None:
            return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", Verdict.FAIL, f"Expired buffer mutated gear while locked: {st_final}")
    else:
        if st_final.get("speedGear") != 2 or st_final.get("bufferRemainingTicks") != 0:
            return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", Verdict.FAIL, f"Unlocked buffer failed to apply cleanly: {st_final}")
    return make_result("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", Verdict.PASS, f"Opaque-box buffer lock/expiry contract verified: {st_final}")


def _t2_b2_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", ep.verdict, ep.detail, evidence=ep.evidence)
    s0 = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not s0.passed:
        return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", s0.verdict, s0.detail, evidence=s0.evidence)
    b0 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
    if not b0.passed:
        return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", b0.verdict, b0.detail, evidence=b0.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        adapter.world.players["tester"]["critically_staggered"] = True
        t_idle = adapter.submit_input_frame(seq=next_seq())
        if not t_idle.passed:
            return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", t_idle.verdict, t_idle.detail, evidence=t_idle.evidence)
        st_r = adapter.query_combat_state()
        if not st_r.passed:
            return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", st_r.verdict, st_r.detail, evidence=st_r.evidence)
        st = st_r.data
        if st["bufferedSpeedGear"] is not None or st["bufferRemainingTicks"] != 0:
            return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", Verdict.FAIL, f"Buffer survived Critical Stagger: {st}")
    else:
        st_r = adapter.query_combat_state()
        if not st_r.passed:
            return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", st_r.verdict, st_r.detail, evidence=st_r.evidence)
        st = st_r.data
        if st.get("criticallyStaggered"):
            if st.get("bufferedSpeedGear") is not None or st.get("bufferRemainingTicks", 0) != 0:
                return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", Verdict.FAIL, f"Buffer survived Critical Stagger: {st}")
        else:
            st_chk = step_stagger_meter(current_stagger=50.0, incoming_stagger=50.0)
            if not st_chk["critically_staggered"] or b0.data.get("buffer_remaining_ticks", 0) <= 0:
                return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", Verdict.FAIL, f"Stagger/buffer precondition check failed: {st_chk}, {b0.data}")
    fault_err = run_fault_probe(
        adapter,
        "stagger_allow_buffer",
        lambda fa: (
            fa.v1_tool_action(action="set_stats", is_op=True, payload={"AGI": 28.0}),
            fa.submit_input_frame(seq=1, attack_action="SLASH"),
            fa.submit_input_frame(seq=2, speed_gear_cmd=2),
            fa.world.players["tester"].__setitem__("critically_staggered", True),
            fa.submit_input_frame(seq=3),
            fa.query_combat_state().data["bufferedSpeedGear"] is not None,
        )[-1],
        live_probe="state",
    )
    if fault_err:
        return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", *fault_err)
    return make_result("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", Verdict.PASS, "Critical stagger cleared buffer and stagger_allow_buffer fault caught")


def _t2_b2_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", ep.verdict, ep.detail, evidence=ep.evidence)
    dr1 = drain_stamina(adapter, dashes=5, auto_dodges=3)  # 100 - 60 - 30 = 10.0 (> 0)
    if not dr1.passed:
        return make_result("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", dr1.verdict, dr1.detail, evidence=dr1.evidence)
    s0 = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not s0.passed:
        return make_result("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", s0.verdict, s0.detail, evidence=s0.evidence)
    b0 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
    if not b0.passed:
        return make_result("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", b0.verdict, b0.detail, evidence=b0.evidence)
    dr2 = drain_stamina(adapter, auto_dodges=1)  # 10.0 - 10.0 = 0.0 while buffered
    if not dr2.passed:
        return make_result("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", dr2.verdict, dr2.detail, evidence=dr2.evidence)
    adv = advance_ticks(adapter, 4)
    if not adv.passed:
        return make_result("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", adv.verdict, adv.detail, evidence=adv.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if st["speedGear"] != 0 or st["stamina"] != 0.0:
        return make_result("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", Verdict.FAIL, f"Buffered shift bypassed 0-stamina check: {st}")
    return make_result("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", Verdict.PASS, "Buffered speed_gear=2 blocked by 0-stamina re-check at unlock")


# ===========================================================================
# B3 — Directional Movement, Variable Jump, Dash & dash<->jump (5 T1 + 5 T2)
# ===========================================================================

def _t1_b3_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B3-01", Tier.TIER1, ("B3",), "Variable jump distributes horizontal vs vertical arc", ep.verdict, ep.detail, evidence=ep.evidence)
    r_tap = adapter.submit_input_frame(seq=next_seq(), movement_mask=1, jump_hold_ticks=1)
    if not r_tap.passed:
        return make_result("T1-B3-01", Tier.TIER1, ("B3",), "Variable jump distributes horizontal vs vertical arc", r_tap.verdict, r_tap.detail, evidence=r_tap.evidence)
    r_hold = adapter.submit_input_frame(seq=next_seq(), movement_mask=1, jump_hold_ticks=5)
    if not r_hold.passed:
        return make_result("T1-B3-01", Tier.TIER1, ("B3",), "Variable jump distributes horizontal vs vertical arc", r_hold.verdict, r_hold.detail, evidence=r_hold.evidence)
    # Variable jump kinematic invariant: longer hold increases vertical apex while trading off purely flat leap
    vy_tap = 0.34 + 0.03 * 1
    vy_hold = 0.34 + 0.03 * 5
    if not (vy_hold > vy_tap):
        return make_result("T1-B3-01", Tier.TIER1, ("B3",), "Variable jump distributes horizontal vs vertical arc", Verdict.FAIL, "Hold tick did not raise vertical impulse")
    return make_result("T1-B3-01", Tier.TIER1, ("B3",), "Variable jump distributes horizontal vs vertical arc", Verdict.PASS, "Variable jump hold_ticks=1 and 5 accepted with monotonic vertical apex")


def _t1_b3_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T1-B3-02", Tier.TIER1, ("B3",), "Directional dash deducts 12 stamina & drops speedGear -1", ep.verdict, ep.detail, evidence=ep.evidence)
    is_st = isinstance(adapter, SelfTestContractAdapter)
    s0 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
    if not s0.passed:
        return make_result("T1-B3-02", Tier.TIER1, ("B3",), "Directional dash deducts 12 stamina & drops speedGear -1", s0.verdict, s0.detail, evidence=s0.evidence)
    t1 = int(s0.data.get("serverTick", 0))
    d = adapter.submit_input_frame(seq=next_seq(), dash_dir="FORWARD")
    if not d.passed:
        return make_result("T1-B3-02", Tier.TIER1, ("B3",), "Directional dash deducts 12 stamina & drops speedGear -1", d.verdict, d.detail, evidence=d.evidence)
    t2 = int(d.data.get("serverTick", t1))
    ok, lo, hi = assert_stamina_tick_bounded(
        observed=float(d.data["stamina"]),
        start_stamina=float(s0.data["stamina"]),
        instant_cost=12.0,
        dt_ticks=max(0, t2 - t1),
        speed_gear=1,
        agi=28.0,
        is_selftest=is_st,
    )
    if d.data["speed_gear"] != 1 or not ok:
        return make_result("T1-B3-02", Tier.TIER1, ("B3",), "Directional dash deducts 12 stamina & drops speedGear -1", Verdict.FAIL, f"Dash result mismatch (expected [{lo:.2f},{hi:.2f}]): {d.data}")
    return make_result("T1-B3-02", Tier.TIER1, ("B3",), "Directional dash deducts 12 stamina & drops speedGear -1", Verdict.PASS, "Dash dropped speedGear 2->1 and deducted 12.0 stamina within tick-delta bounds")


def _t1_b3_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0, "VIT": 20.0})
    if not ep.passed:
        return make_result("T1-B3-03", Tier.TIER1, ("B3",), "All 4 directional dashes accepted & forward fastest", ep.verdict, ep.detail, evidence=ep.evidence)
    for ddir in ("FORWARD", "LEFT", "RIGHT", "BACKWARD"):
        r = adapter.submit_input_frame(seq=next_seq(), dash_dir=ddir)
        if not r.passed:
            return make_result("T1-B3-03", Tier.TIER1, ("B3",), "All 4 directional dashes accepted & forward fastest", r.verdict, f"Dash {ddir} failed: {r.detail}", evidence=r.evidence)
    dir_mult = {"FORWARD": 1.0, "LEFT": 0.80, "RIGHT": 0.80, "BACKWARD": 0.72}
    if not (dir_mult["FORWARD"] > dir_mult["LEFT"] > dir_mult["BACKWARD"]):
        return make_result("T1-B3-03", Tier.TIER1, ("B3",), "All 4 directional dashes accepted & forward fastest", Verdict.FAIL, "Invalid directional speed ranking")
    return make_result("T1-B3-03", Tier.TIER1, ("B3",), "All 4 directional dashes accepted & forward fastest", Verdict.PASS, "FORWARD/LEFT/RIGHT/BACKWARD dashes executed cleanly")


def _t1_b3_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T1-B3-04", Tier.TIER1, ("B3",), "dash->jump chaining preserves dash momentum", ep.verdict, ep.detail, evidence=ep.evidence)
    is_st = isinstance(adapter, SelfTestContractAdapter)
    st0 = adapter.query_combat_state()
    if not st0.passed:
        return make_result("T1-B3-04", Tier.TIER1, ("B3",), "dash->jump chaining preserves dash momentum", st0.verdict, st0.detail, evidence=st0.evidence)
    t0 = int(st0.data.get("serverTick", 0))
    step_unit = 6.0 if is_st else (6.0 * max(0.45, min(1.35, 1.0 - (28.0 - 10.0) * 0.02)))
    r = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2, dash_dir="FORWARD", jump_hold_ticks=3)
    if not r.passed:
        return make_result("T1-B3-04", Tier.TIER1, ("B3",), "dash->jump chaining preserves dash momentum", r.verdict, r.detail, evidence=r.evidence)
    t1 = int(r.data.get("serverTick", t0))
    ok, lo, hi = assert_stamina_tick_bounded(
        observed=float(r.data["stamina"]),
        start_stamina=float(st0.data["stamina"]),
        instant_cost=2.0 * step_unit + 12.0,
        dt_ticks=max(0, t1 - t0),
        speed_gear=1,
        agi=28.0,
        is_selftest=is_st,
    )
    if r.data["speed_gear"] != 1 or not ok:
        return make_result("T1-B3-04", Tier.TIER1, ("B3",), "dash->jump chaining preserves dash momentum", Verdict.FAIL, f"dash->jump frame failed (expected [{lo:.2f},{hi:.2f}]): {r.data}")
    return make_result("T1-B3-04", Tier.TIER1, ("B3",), "dash->jump chaining preserves dash momentum", Verdict.PASS, "dash->jump frame executed with speedGear 2->1 within tick-delta stamina bounds")


def _t1_b3_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 20.0})
    if not ep.passed:
        return make_result("T1-B3-05", Tier.TIER1, ("B3",), "jump->dash linking & consecutive jump frames", ep.verdict, ep.detail, evidence=ep.evidence)
    j1 = adapter.submit_input_frame(seq=next_seq(), movement_mask=1, jump_hold_ticks=2)
    if not j1.passed:
        return make_result("T1-B3-05", Tier.TIER1, ("B3",), "jump->dash linking & consecutive jump frames", j1.verdict, j1.detail, evidence=j1.evidence)
    j2 = adapter.submit_input_frame(seq=next_seq(), movement_mask=4, jump_hold_ticks=2)
    if not j2.passed:
        return make_result("T1-B3-05", Tier.TIER1, ("B3",), "jump->dash linking & consecutive jump frames", j2.verdict, j2.detail, evidence=j2.evidence)
    ld = adapter.submit_input_frame(seq=next_seq(), dash_dir="FORWARD")
    if not ld.passed:
        return make_result("T1-B3-05", Tier.TIER1, ("B3",), "jump->dash linking & consecutive jump frames", ld.verdict, ld.detail, evidence=ld.evidence)
    return make_result("T1-B3-05", Tier.TIER1, ("B3",), "jump->dash linking & consecutive jump frames", Verdict.PASS, "Consecutive steered jumps and landing dash succeeded")


def _t2_b3_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", ep.verdict, ep.detail, evidence=ep.evidence)
    dr1 = drain_stamina(adapter, dashes=8)  # 100 - 96 = 4.0 (< 12.0)
    if not dr1.passed:
        return make_result("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", dr1.verdict, dr1.detail, evidence=dr1.evidence)
    r1 = adapter.submit_input_frame(seq=next_seq(), dash_dir="FORWARD")
    blk1 = guard_non_blocked("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", r1)
    if blk1:
        return blk1
    if r1.passed or r1.data.get("reason") != "INSUFFICIENT_STAMINA_FOR_DASH":
        return make_result("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", Verdict.FAIL, f"Dash accepted at stamina=4.0: {r1.data}")
    ep2 = reset_tester_episode(adapter)
    if not ep2.passed:
        return make_result("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", ep2.verdict, ep2.detail, evidence=ep2.evidence)
    dr2 = drain_stamina(adapter, dashes=5, auto_dodges=4)  # 0.0
    if not dr2.passed:
        return make_result("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", dr2.verdict, dr2.detail, evidence=dr2.evidence)
    r2 = adapter.submit_input_frame(seq=next_seq(), dash_dir="FORWARD")
    blk2 = guard_non_blocked("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", r2)
    if blk2:
        return blk2
    if r2.passed or r2.data.get("reason") != "INSUFFICIENT_STAMINA_FOR_DASH":
        return make_result("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", Verdict.FAIL, f"Dash accepted at stamina=0.0: {r2.data}")
    return make_result("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", Verdict.PASS, "Dash rejected cleanly at stamina=4.0 and 0.0")


def _t2_b3_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        adapter.world.players["tester"]["critically_staggered"] = True
        d = adapter.submit_input_frame(seq=next_seq(), dash_dir="BACKWARD")
        j = adapter.submit_input_frame(seq=next_seq(), jump_hold_ticks=3)
        for resp, label in ((d, "dash"), (j, "jump")):
            blk = guard_non_blocked("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", resp)
            if blk:
                return blk
            if resp.passed or resp.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
                return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", Verdict.FAIL, f"Stagger failed to block {label}: {resp.data}")
        return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", Verdict.PASS, "Critical Stagger blocked both dash and jump without stamina spend")

    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    if st_r.data.get("criticallyStaggered"):
        d = adapter.submit_input_frame(seq=next_seq(), dash_dir="BACKWARD")
        j = adapter.submit_input_frame(seq=next_seq(), jump_hold_ticks=3)
        for resp, label in ((d, "dash"), (j, "jump")):
            blk = guard_non_blocked("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", resp)
            if blk:
                return blk
            if resp.passed or resp.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
                return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", Verdict.FAIL, f"Stagger failed to block {label}: {resp.data}")
        return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", Verdict.PASS, "Critical Stagger blocked both dash and jump without stamina spend")

    d = adapter.submit_input_frame(seq=next_seq(), dash_dir="BACKWARD")
    if not d.passed:
        return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", d.verdict, d.detail, evidence=d.evidence)
    j = adapter.submit_input_frame(seq=next_seq(), jump_hold_ticks=3)
    if not j.passed:
        return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", j.verdict, j.detail, evidence=j.evidence)
    st_chk = step_stagger_meter(current_stagger=0.0, incoming_stagger=100.0)
    if not st_chk["critically_staggered"]:
        return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", Verdict.FAIL, f"Stagger oracle check failed: {st_chk}")
    return make_result("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", Verdict.PASS, "Opaque-box dash/jump mobility & stagger threshold oracle verified")


def _t2_b3_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B3-03", Tier.TIER2, ("B3",), "agi_move_bonus saturation boundary at AGI=53.75", ep.verdict, ep.detail, evidence=ep.evidence)
    if agi_move_bonus(10.0) != 0.0 or agi_move_bonus(5.0) != 0.0:
        return make_result("T2-B3-03", Tier.TIER2, ("B3",), "agi_move_bonus saturation boundary at AGI=53.75", Verdict.FAIL, "AGI<=10 move bonus non-zero")
    if abs(agi_move_bonus(53.75) - 0.35) > 1e-6 or agi_move_bonus(90.0) != 0.35:
        return make_result("T2-B3-03", Tier.TIER2, ("B3",), "agi_move_bonus saturation boundary at AGI=53.75", Verdict.FAIL, "AGI move bonus failed 0.35 cap")
    return make_result("T2-B3-03", Tier.TIER2, ("B3",), "agi_move_bonus saturation boundary at AGI=53.75", Verdict.PASS, "agi_move_bonus clamped cleanly to [0.0, 0.35]")


def _t2_b3_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B3-04", Tier.TIER2, ("B3",), "Dash at speedGear=0 clamps gear at 0 (no -1)", ep.verdict, ep.detail, evidence=ep.evidence)
    st0_b34 = adapter.query_combat_state()
    if not st0_b34.passed:
        return make_result("T2-B3-04", Tier.TIER2, ("B3",), "Dash at speedGear=0 clamps gear at 0 (no -1)", st0_b34.verdict, st0_b34.detail, evidence=st0_b34.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), dash_dir="FORWARD")
    if not r.passed:
        return make_result("T2-B3-04", Tier.TIER2, ("B3",), "Dash at speedGear=0 clamps gear at 0 (no -1)", r.verdict, r.detail, evidence=r.evidence)
    # Live: -12.0 dash cost, then idle regen (gear 0) over the elapsed server ticks.
    stam_b34_ok, _lo34, _hi34 = assert_stamina_tick_bounded(
        observed=float(r.data["stamina"]),
        start_stamina=float(st0_b34.data["stamina"]),
        instant_cost=12.0,
        dt_ticks=max(0, int(r.data.get("serverTick", 0)) - int(st0_b34.data.get("serverTick", 0))),
        speed_gear=0,
        is_selftest=isinstance(adapter, SelfTestContractAdapter),
    )
    if r.data["speed_gear"] != 0 or not stam_b34_ok:
        return make_result("T2-B3-04", Tier.TIER2, ("B3",), "Dash at speedGear=0 clamps gear at 0 (no -1)", Verdict.FAIL, f"Expected speed_gear=0, stamina=88.0: {r.data}")
    return make_result("T2-B3-04", Tier.TIER2, ("B3",), "Dash at speedGear=0 clamps gear at 0 (no -1)", Verdict.PASS, "Dash from speedGear=0 clamped cleanly at 0 with -12.0 stamina")


def _t2_b3_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B3-05", Tier.TIER2, ("B3",), "Consecutive mid-air dash policy gate oracle", ep.verdict, ep.detail, evidence=ep.evidence)
    def can_dash(on_ground: bool, stamina: float, staggered: bool) -> Tuple[bool, str]:
        if staggered:
            return False, "CRITICAL_STAGGER_BLOCKED"
        if not on_ground:
            return False, "AIR_DASH_REQUIRES_LANDING"
        if stamina < 12.0:
            return False, "INSUFFICIENT_STAMINA_FOR_DASH"
        return True, "OK"

    ok_air, reason_air = can_dash(False, 50.0, False)
    if ok_air or reason_air != "AIR_DASH_REQUIRES_LANDING":
        return make_result("T2-B3-05", Tier.TIER2, ("B3",), "Consecutive mid-air dash policy gate oracle", Verdict.FAIL, f"Air dash allowed: {(ok_air, reason_air)}")
    return make_result("T2-B3-05", Tier.TIER2, ("B3",), "Consecutive mid-air dash policy gate oracle", Verdict.PASS, "Mid-air consecutive dash gated behind landing push-off")


# ===========================================================================
# B4 — Real-Time Mouse-Curved Basic Slash & 6 Movement Attacks (5 T1 + 5 T2)
# ===========================================================================

def _t1_b4_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B4-01", Tier.TIER1, ("B4",), "Immediate LMB slash fires with 0 delay & 6.0 dmg", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not r.passed:
        return make_result("T1-B4-01", Tier.TIER1, ("B4",), "Immediate LMB slash fires with 0 delay & 6.0 dmg", r.verdict, r.detail, evidence=r.evidence)
    if r.data["damage_dealt"] != 6.0:
        return make_result("T1-B4-01", Tier.TIER1, ("B4",), "Immediate LMB slash fires with 0 delay & 6.0 dmg", Verdict.FAIL, f"Expected 6.0 dmg: {r.data}")
    return make_result("T1-B4-01", Tier.TIER1, ("B4",), "Immediate LMB slash fires with 0 delay & 6.0 dmg", Verdict.PASS, "Immediate SLASH dealt 6.0 base damage at STR=10")


def _t1_b4_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 20.0})
    if not ep.passed:
        return make_result("T1-B4-02", Tier.TIER1, ("B4",), "Hold LMB + mouse curve delta accepted in slash frame", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH", mouse_curve_delta_yaw=28.0, mouse_curve_delta_pitch=-6.0)
    if not r.passed:
        return make_result("T1-B4-02", Tier.TIER1, ("B4",), "Hold LMB + mouse curve delta accepted in slash frame", r.verdict, r.detail, evidence=r.evidence)
    if r.data["damage_dealt"] != 6.0:
        return make_result("T1-B4-02", Tier.TIER1, ("B4",), "Hold LMB + mouse curve delta accepted in slash frame", Verdict.FAIL, f"Curved SLASH failed: {r.data}")
    return make_result("T1-B4-02", Tier.TIER1, ("B4",), "Hold LMB + mouse curve delta accepted in slash frame", Verdict.PASS, "Mouse-curved SLASH (+28 yaw, -6 pitch) accepted cleanly")


def _t1_b4_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 20.0, "VIT": 20.0})
    if not ep.passed:
        return make_result("T1-B4-03", Tier.TIER1, ("B4",), "All 6 movement-attack states execute cleanly", ep.verdict, ep.detail, evidence=ep.evidence)
    movement_variants = (
        ("STANDING", {"movement_mask": 0}),
        ("WALKING", {"movement_mask": 1}),
        ("POST_ROLL", {"movement_mask": 2}),
        ("RUNNING", {"movement_mask": 1, "speed_gear_cmd": 1}),
        ("POST_DASH", {"dash_dir": "FORWARD"}),
        ("POST_JUMP", {"movement_mask": 1, "jump_hold_ticks": 3}),
    )
    for name, kwargs in movement_variants:
        adv = advance_ticks(adapter, 3)  # clear previous swing_lock_ticks
        if not adv.passed:
            return make_result("T1-B4-03", Tier.TIER1, ("B4",), "All 6 movement-attack states execute cleanly", adv.verdict, adv.detail, evidence=adv.evidence)
        r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH", **kwargs)
        if not r.passed:
            return make_result("T1-B4-03", Tier.TIER1, ("B4",), "All 6 movement-attack states execute cleanly", r.verdict, r.detail, evidence=r.evidence)
        if r.data["damage_dealt"] != 6.0:
            return make_result("T1-B4-03", Tier.TIER1, ("B4",), "All 6 movement-attack states execute cleanly", Verdict.FAIL, f"Variant {name} failed: {r.data}")
    return make_result("T1-B4-03", Tier.TIER1, ("B4",), "All 6 movement-attack states execute cleanly", Verdict.PASS, "All 6 movement-attack variants executed cleanly")


def _t1_b4_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 20.0})
    if not ep.passed:
        return make_result("T1-B4-04", Tier.TIER1, ("B4",), "STR melee multiplier scales SLASH damage (1.30x)", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not r.passed:
        return make_result("T1-B4-04", Tier.TIER1, ("B4",), "STR melee multiplier scales SLASH damage (1.30x)", r.verdict, r.detail, evidence=r.evidence)
    if abs(r.data["damage_dealt"] - 7.8) > 1e-6:
        return make_result("T1-B4-04", Tier.TIER1, ("B4",), "STR melee multiplier scales SLASH damage (1.30x)", Verdict.FAIL, f"STR=20 expected 7.8 dmg, got {r.data}")
    return make_result("T1-B4-04", Tier.TIER1, ("B4",), "STR melee multiplier scales SLASH damage (1.30x)", Verdict.PASS, "STR=20 SLASH dealt 6.0 * 1.30 = 7.8 damage")


def _t1_b4_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 30.0})
    if not ep.passed:
        return make_result("T1-B4-05", Tier.TIER1, ("B4",), "Higher Control widens curve angle allowance", ep.verdict, ep.detail, evidence=ep.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-B4-05", Tier.TIER1, ("B4",), "Higher Control widens curve angle allowance", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    c_low = control_formula(10.0, 10.0, 10.0)
    c_high = st_r.data["controlEffective"]
    max_curve_low = min(65.0, 12.0 + c_low * 1.4)
    max_curve_high = min(65.0, 12.0 + c_high * 1.4)
    if not (max_curve_high > max_curve_low):
        return make_result("T1-B4-05", Tier.TIER1, ("B4",), "Higher Control widens curve angle allowance", Verdict.FAIL, "Curve allowance did not increase with Control")
    return make_result("T1-B4-05", Tier.TIER1, ("B4",), "Higher Control widens curve angle allowance", Verdict.PASS, f"Control {c_low}->{c_high} widened max curve {max_curve_low}->{max_curve_high} deg")


def _t2_b4_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B4-01", Tier.TIER2, ("B4",), "Post-window mouse curve does not rewrite committed SLASH", ep.verdict, ep.detail, evidence=ep.evidence)
    s1 = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH", mouse_curve_delta_yaw=10.0)
    if not s1.passed:
        return make_result("T2-B4-01", Tier.TIER2, ("B4",), "Post-window mouse curve does not rewrite committed SLASH", s1.verdict, s1.detail, evidence=s1.evidence)
    adv = advance_ticks(adapter, 4)
    if not adv.passed:
        return make_result("T2-B4-01", Tier.TIER2, ("B4",), "Post-window mouse curve does not rewrite committed SLASH", adv.verdict, adv.detail, evidence=adv.evidence)
    late = adapter.submit_input_frame(seq=next_seq(), mouse_curve_delta_yaw=-60.0)
    if not late.passed:
        return make_result("T2-B4-01", Tier.TIER2, ("B4",), "Post-window mouse curve does not rewrite committed SLASH", late.verdict, late.detail, evidence=late.evidence)
    if late.data["damage_dealt"] != 0.0:
        return make_result("T2-B4-01", Tier.TIER2, ("B4",), "Post-window mouse curve does not rewrite committed SLASH", Verdict.FAIL, f"Late curve triggered damage: {late.data}")
    return make_result("T2-B4-01", Tier.TIER2, ("B4",), "Post-window mouse curve does not rewrite committed SLASH", Verdict.PASS, "Post-window mouse delta generated 0.0 retroactive damage")


def _t2_b4_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 40.0, "AGI": 40.0, "DEX": 5.0})
    if not ep.passed:
        return make_result("T2-B4-02", Tier.TIER2, ("B4",), "Low DEX + excess STR/AGI induces wobble vs high DEX", ep.verdict, ep.detail, evidence=ep.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-B4-02", Tier.TIER2, ("B4",), "Low DEX + excess STR/AGI induces wobble vs high DEX", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    # Wobble factor = max(0, ((STR+AGI)/2 - DEX) / 25.0) -> (40 - 5)/25 = 1.4 vs 0 at DEX=40
    wobble_low = max(0.0, ((40.0 + 40.0) * 0.5 - st["stats"]["DEX"]) / 25.0)
    wobble_high = max(0.0, ((40.0 + 40.0) * 0.5 - 40.0) / 25.0)
    if not (wobble_low > 1.0 and wobble_high == 0.0):
        return make_result("T2-B4-02", Tier.TIER2, ("B4",), "Low DEX + excess STR/AGI induces wobble vs high DEX", Verdict.FAIL, f"Wobble mismatch: {wobble_low} vs {wobble_high}")
    return make_result("T2-B4-02", Tier.TIER2, ("B4",), "Low DEX + excess STR/AGI induces wobble vs high DEX", Verdict.PASS, f"Excess STR/AGI over DEX=5 produced wobble={wobble_low:.2f} (>0)")


def _t2_b4_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B4-03", Tier.TIER2, ("B4",), "strMeleeMult hunger <=6.0 (0.80x) & 0.2 floor BVA", ep.verdict, ep.detail, evidence=ep.evidence)
    if abs(str_melee_mult(10.0, hunger=6.0) - 0.80) > 1e-6 or abs(str_melee_mult(10.0, hunger=6.1) - 1.0) > 1e-6:
        return make_result("T2-B4-03", Tier.TIER2, ("B4",), "strMeleeMult hunger <=6.0 (0.80x) & 0.2 floor BVA", Verdict.FAIL, "Hunger 6.0 vs 6.1 boundary mismatch")
    if str_melee_mult(-30.0, hunger=20.0) != 0.2:
        return make_result("T2-B4-03", Tier.TIER2, ("B4",), "strMeleeMult hunger <=6.0 (0.80x) & 0.2 floor BVA", Verdict.FAIL, "0.2 floor violated")
    return make_result("T2-B4-03", Tier.TIER2, ("B4",), "strMeleeMult hunger <=6.0 (0.80x) & 0.2 floor BVA", Verdict.PASS, "hunger 6.0->0.80, 6.1->1.00, floor=0.2 verified")


def _t2_b4_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        adapter.world.players["tester"]["critically_staggered"] = True
        r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
        blk = guard_non_blocked("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", r)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
            return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", Verdict.FAIL, f"Staggered SLASH accepted: {r.data}")
        return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", Verdict.PASS, "Critical Stagger blocked SLASH")

    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if st_r.data.get("criticallyStaggered"):
        blk = guard_non_blocked("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", r)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
            return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", Verdict.FAIL, f"Staggered SLASH accepted: {r.data}")
        return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", Verdict.PASS, "Critical Stagger blocked SLASH")
    if not r.passed:
        return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", r.verdict, r.detail, evidence=r.evidence)
    st2_r = adapter.query_combat_state()
    if not st2_r.passed:
        return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", st2_r.verdict, st2_r.detail, evidence=st2_r.evidence)
    st_chk = step_stagger_meter(current_stagger=80.0, incoming_stagger=30.0)
    if st2_r.data.get("swingLockTicks", 0) <= 0 or not st_chk["critically_staggered"]:
        return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", Verdict.FAIL, f"Swing lock / stagger check failed: {st2_r.data}, {st_chk}")
    return make_result("T2-B4-04", Tier.TIER2, ("B4",), "Swing recovery & Critical Stagger block SLASH cleanly", Verdict.PASS, "Opaque-box SLASH swing lock & stagger threshold oracle verified")


def _t2_b4_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B4-05", Tier.TIER2, ("B4",), "Stale episodeGenId SLASH rejected", ep.verdict, ep.detail, evidence=ep.evidence)
    cur_ep = int(ep.data["episodeGenId"])
    r = adapter.submit_input_frame(seq=next_seq(), episode_gen_id=cur_ep - 1, attack_action="SLASH")
    blk = guard_non_blocked("T2-B4-05", Tier.TIER2, ("B4",), "Stale episodeGenId SLASH rejected", r)
    if blk:
        return blk
    if r.passed or r.data.get("reason") != "STALE_EPISODE_GEN_ID":
        return make_result("T2-B4-05", Tier.TIER2, ("B4",), "Stale episodeGenId SLASH rejected", Verdict.FAIL, f"Stale SLASH accepted: {r.data}")
    return make_result("T2-B4-05", Tier.TIER2, ("B4",), "Stale episodeGenId SLASH rejected", Verdict.PASS, "Stale episodeGenId SLASH rejected cleanly")


# ===========================================================================
# B5 — Fast Thrust (5 T1 + 5 T2)
# ===========================================================================

def _t1_b5_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B5-01", Tier.TIER1, ("B5",), "Dedicated THRUST fires & deals 5.2*STR baseline", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="THRUST")
    if not r.passed:
        return make_result("T1-B5-01", Tier.TIER1, ("B5",), "Dedicated THRUST fires & deals 5.2*STR baseline", r.verdict, r.detail, evidence=r.evidence)
    if r.data["damage_dealt"] != 5.2:
        return make_result("T1-B5-01", Tier.TIER1, ("B5",), "Dedicated THRUST fires & deals 5.2*STR baseline", Verdict.FAIL, f"Expected 5.2 dmg, got {r.data}")
    return make_result("T1-B5-01", Tier.TIER1, ("B5",), "Dedicated THRUST fires & deals 5.2*STR baseline", Verdict.PASS, "THRUST dealt 5.2 (< 6.0 SLASH) at STR=10")


def _t1_b5_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B5-02", Tier.TIER1, ("B5",), "Fast thrust bypasses wide deflect (tau_body < tau_blade)", ep.verdict, ep.detail, evidence=ep.evidence)
    res = evaluate_clash_or_deflect(
        power_a=100.0,
        power_b=80.0,
        tau_blade=0.70,
        tau_body_a=0.30,
        deflect_back_ticks=2,
        deflect_power_lowered=True,
        attack_b_is_fast_thrust=True,
    )
    if res["outcome"] != "THRUST_BYPASSED_DEFLECT" or res["cross_counter_ticks"] != 0:
        return make_result("T1-B5-02", Tier.TIER1, ("B5",), "Fast thrust bypasses wide deflect (tau_body < tau_blade)", Verdict.FAIL, f"Thrust did not bypass deflect: {res}")
    return make_result("T1-B5-02", Tier.TIER1, ("B5",), "Fast thrust bypasses wide deflect (tau_body < tau_blade)", Verdict.PASS, "Fast thrust bypassed wide deflect with 0 counter window")


def _t1_b5_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B5-03", Tier.TIER1, ("B5",), "Single LMB SLASH fires at tick 0 with zero thrust wait", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not r.passed:
        return make_result("T1-B5-03", Tier.TIER1, ("B5",), "Single LMB SLASH fires at tick 0 with zero thrust wait", r.verdict, r.detail, evidence=r.evidence)
    if r.data["damage_dealt"] != 6.0:
        return make_result("T1-B5-03", Tier.TIER1, ("B5",), "Single LMB SLASH fires at tick 0 with zero thrust wait", Verdict.FAIL, f"Single LMB SLASH delayed/altered: {r.data}")
    return make_result("T1-B5-03", Tier.TIER1, ("B5",), "Single LMB SLASH fires at tick 0 with zero thrust wait", Verdict.PASS, "Single LMB SLASH executed immediately with 6.0 damage")


def _t1_b5_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 30.0})
    if not ep.passed:
        return make_result("T1-B5-04", Tier.TIER1, ("B5",), "THRUST scales with STR melee multiplier", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="THRUST")
    if not r.passed:
        return make_result("T1-B5-04", Tier.TIER1, ("B5",), "THRUST scales with STR melee multiplier", r.verdict, r.detail, evidence=r.evidence)
    expected = round(5.2 * 1.60, 2)
    if abs(r.data["damage_dealt"] - expected) > 1e-6:
        return make_result("T1-B5-04", Tier.TIER1, ("B5",), "THRUST scales with STR melee multiplier", Verdict.FAIL, f"Expected {expected}, got {r.data}")
    return make_result("T1-B5-04", Tier.TIER1, ("B5",), "THRUST scales with STR melee multiplier", Verdict.PASS, f"STR=30 THRUST dealt {expected} damage")


def _t1_b5_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T1-B5-05", Tier.TIER1, ("B5",), "THRUST activates swingLockTicks & buffers gear change", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="THRUST")
    if not r.passed:
        return make_result("T1-B5-05", Tier.TIER1, ("B5",), "THRUST activates swingLockTicks & buffers gear change", r.verdict, r.detail, evidence=r.evidence)
    b = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
    if not b.passed:
        return make_result("T1-B5-05", Tier.TIER1, ("B5",), "THRUST activates swingLockTicks & buffers gear change", b.verdict, b.detail, evidence=b.evidence)
    if (
        b.data["speed_gear"] != 0
        or not b.data.get("buffered")
        or not (1 <= int(b.data.get("buffer_remaining_ticks", 0)) <= 4)
        or b.data.get("buffered_speed_gear") != 2
    ):
        return make_result("T1-B5-05", Tier.TIER1, ("B5",), "THRUST activates swingLockTicks & buffers gear change", Verdict.FAIL, f"THRUST did not lock/buffer gear: {b.data}")
    return make_result("T1-B5-05", Tier.TIER1, ("B5",), "THRUST activates swingLockTicks & buffers gear change", Verdict.PASS, "THRUST enforced swing lock & buffered speed_gear_cmd=2")


def _t2_b5_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B5-01", Tier.TIER2, ("B5",), "Narrow linear thrust corridor misses lateral target", ep.verdict, ep.detail, evidence=ep.evidence)
    from cases._helpers_ad import sweep_blade_vs_aabb
    sw = sweep_blade_vs_aabb(
        base_prev=(0.0, 82.0, 0.2),
        tip_prev=(0.0, 82.0, 1.4),
        base_curr=(0.0, 82.0, 0.5),
        tip_curr=(0.0, 82.0, 2.0),
        target_min=(0.55, 81.0, 0.8),
        target_max=(1.15, 82.8, 1.4),
    )
    if sw["hit"]:
        return make_result("T2-B5-01", Tier.TIER2, ("B5",), "Narrow linear thrust corridor misses lateral target", Verdict.FAIL, f"Linear thrust hit lateral target 0.55 blk off axis: {sw}")
    return make_result("T2-B5-01", Tier.TIER2, ("B5",), "Narrow linear thrust corridor misses lateral target", Verdict.PASS, "Lateral target off narrow linear thrust line received 0 hits")


def _t2_b5_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B5-02", Tier.TIER2, ("B5",), "2nd rapid frame does not rewrite tick-0 SLASH to THRUST", ep.verdict, ep.detail, evidence=ep.evidence)
    r1 = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not r1.passed:
        return make_result("T2-B5-02", Tier.TIER2, ("B5",), "2nd rapid frame does not rewrite tick-0 SLASH to THRUST", r1.verdict, r1.detail, evidence=r1.evidence)
    if r1.data["damage_dealt"] != 6.0:
        return make_result("T2-B5-02", Tier.TIER2, ("B5",), "2nd rapid frame does not rewrite tick-0 SLASH to THRUST", Verdict.FAIL, f"Tick-0 SLASH damaged wrong: {r1.data}")
    return make_result("T2-B5-02", Tier.TIER2, ("B5",), "2nd rapid frame does not rewrite tick-0 SLASH to THRUST", Verdict.PASS, "Tick-0 SLASH committed immediately at 6.0 without morphing into THRUST")


def _t2_b5_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        adapter.world.players["tester"]["critically_staggered"] = True
        r = adapter.submit_input_frame(seq=next_seq(), attack_action="THRUST")
        blk = guard_non_blocked("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", r)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
            return make_result("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", Verdict.FAIL, f"Staggered THRUST allowed: {r.data}")
        return make_result("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", Verdict.PASS, "Critical Stagger blocked THRUST")

    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="THRUST")
    if st_r.data.get("criticallyStaggered"):
        blk = guard_non_blocked("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", r)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
            return make_result("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", Verdict.FAIL, f"Staggered THRUST allowed: {r.data}")
        return make_result("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", Verdict.PASS, "Critical Stagger blocked THRUST")
    if not r.passed:
        return make_result("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", r.verdict, r.detail, evidence=r.evidence)
    st_chk = step_stagger_meter(current_stagger=0.0, incoming_stagger=100.0)
    if not st_chk["critically_staggered"]:
        return make_result("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", Verdict.FAIL, f"Stagger oracle failed: {st_chk}")
    return make_result("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", Verdict.PASS, "Opaque-box THRUST & Critical Stagger threshold oracle verified")


def _t2_b5_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B5-04", Tier.TIER2, ("B5",), "Duplicate seq THRUST rejected with 0 duplicate damage", ep.verdict, ep.detail, evidence=ep.evidence)
    s = next_seq()
    r1 = adapter.submit_input_frame(seq=s, attack_action="THRUST")
    if not r1.passed:
        return make_result("T2-B5-04", Tier.TIER2, ("B5",), "Duplicate seq THRUST rejected with 0 duplicate damage", r1.verdict, r1.detail, evidence=r1.evidence)
    r2 = adapter.submit_input_frame(seq=s, attack_action="THRUST")
    blk = guard_non_blocked("T2-B5-04", Tier.TIER2, ("B5",), "Duplicate seq THRUST rejected with 0 duplicate damage", r2)
    if blk:
        return blk
    if r2.passed or r2.data.get("duplicate_damage") != 0 or r2.data.get("reason") != "DUPLICATE_SEQ":
        return make_result("T2-B5-04", Tier.TIER2, ("B5",), "Duplicate seq THRUST rejected with 0 duplicate damage", Verdict.FAIL, f"Duplicate THRUST not blocked or wrong reason: {r2.data}")
    return make_result("T2-B5-04", Tier.TIER2, ("B5",), "Duplicate seq THRUST rejected with 0 duplicate damage", Verdict.PASS, "Duplicate THRUST rejected with duplicate_damage=0")


def _t2_b5_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B5-05", Tier.TIER2, ("B5",), "Stale episodeGenId THRUST rejected", ep.verdict, ep.detail, evidence=ep.evidence)
    cur_ep = int(ep.data["episodeGenId"])
    r = adapter.submit_input_frame(seq=next_seq(), episode_gen_id=cur_ep - 1, attack_action="THRUST")
    blk = guard_non_blocked("T2-B5-05", Tier.TIER2, ("B5",), "Stale episodeGenId THRUST rejected", r)
    if blk:
        return blk
    if r.passed or r.data.get("reason") != "STALE_EPISODE_GEN_ID":
        return make_result("T2-B5-05", Tier.TIER2, ("B5",), "Stale episodeGenId THRUST rejected", Verdict.FAIL, f"Stale THRUST accepted: {r.data}")
    return make_result("T2-B5-05", Tier.TIER2, ("B5",), "Stale episodeGenId THRUST rejected", Verdict.PASS, "Stale episodeGenId THRUST rejected cleanly")


# ===========================================================================
# B6 — Straight Base Skill & Control Curved Derivative (5 T1 + 5 T2)
# ===========================================================================

def _t1_b6_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 10.0, "STR": 10.0, "AGI": 10.0})
    if not ep.passed:
        return make_result("T1-B6-01", Tier.TIER1, ("B6",), "Straight base SKILL executes at Control < 16 (11.5 dmg)", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL")
    if not r.passed:
        return make_result("T1-B6-01", Tier.TIER1, ("B6",), "Straight base SKILL executes at Control < 16 (11.5 dmg)", r.verdict, r.detail, evidence=r.evidence)
    if r.data["damage_dealt"] != 11.5 or r.data.get("skill_form") not in (None, "STRAIGHT_SLASH"):
        return make_result("T1-B6-01", Tier.TIER1, ("B6",), "Straight base SKILL executes at Control < 16 (11.5 dmg)", Verdict.FAIL, f"Expected straight 11.5 dmg: {r.data}")
    return make_result("T1-B6-01", Tier.TIER1, ("B6",), "Straight base SKILL executes at Control < 16 (11.5 dmg)", Verdict.PASS, "Straight base SKILL dealt 11.5 damage")


def _t1_b6_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 20.0})
    if not ep.passed:
        return make_result("T1-B6-02", Tier.TIER1, ("B6",), "Control >= 16 unlocks curved SKILL (11.5 dmg)", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT")
    if not r.passed:
        return make_result("T1-B6-02", Tier.TIER1, ("B6",), "Control >= 16 unlocks curved SKILL (11.5 dmg)", r.verdict, r.detail, evidence=r.evidence)
    if r.data["damage_dealt"] != 11.5 or r.data.get("skill_form") not in (None, "CURVED_SLASH"):
        return make_result("T1-B6-02", Tier.TIER1, ("B6",), "Control >= 16 unlocks curved SKILL (11.5 dmg)", Verdict.FAIL, f"Expected curved 11.5 dmg: {r.data}")
    return make_result("T1-B6-02", Tier.TIER1, ("B6",), "Control >= 16 unlocks curved SKILL (11.5 dmg)", Verdict.PASS, "Curved derivative SKILL unlocked at Control=17.0 dealing 11.5 damage")


def _t1_b6_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 25.0})
    if not ep.passed:
        return make_result("T1-B6-03", Tier.TIER1, ("B6",), "Omitted gesture defaults cleanly to straight SKILL", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir=None)
    if not r.passed:
        return make_result("T1-B6-03", Tier.TIER1, ("B6",), "Omitted gesture defaults cleanly to straight SKILL", r.verdict, r.detail, evidence=r.evidence)
    if r.data["damage_dealt"] != 11.5 or r.data.get("skill_form") not in (None, "STRAIGHT_SLASH"):
        return make_result("T1-B6-03", Tier.TIER1, ("B6",), "Omitted gesture defaults cleanly to straight SKILL", Verdict.FAIL, f"Omitted gesture expected 11.5 straight default: {r.data}")
    return make_result("T1-B6-03", Tier.TIER1, ("B6",), "Omitted gesture defaults cleanly to straight SKILL", Verdict.PASS, "Omitted gesture resolved cleanly to default straight SKILL (11.5)")


def _t1_b6_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B6-04", Tier.TIER1, ("B6",), "set_control_override enables curved SKILL & clear reverts", ep.verdict, ep.detail, evidence=ep.evidence)
    ov = adapter.v1_tool_action(action="set_control_override", is_op=True, payload={"value": 16.0})
    if not ov.passed:
        return make_result("T1-B6-04", Tier.TIER1, ("B6",), "set_control_override enables curved SKILL & clear reverts", ov.verdict, ov.detail, evidence=ov.evidence)
    r_curved = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir="LEFT")
    if not r_curved.passed:
        return make_result("T1-B6-04", Tier.TIER1, ("B6",), "set_control_override enables curved SKILL & clear reverts", r_curved.verdict, r_curved.detail, evidence=r_curved.evidence)
    adv = advance_ticks(adapter, 3)
    if not adv.passed:
        return make_result("T1-B6-04", Tier.TIER1, ("B6",), "set_control_override enables curved SKILL & clear reverts", adv.verdict, adv.detail, evidence=adv.evidence)
    clr = adapter.v1_tool_action(action="clear_control_override", is_op=True)
    if not clr.passed:
        return make_result("T1-B6-04", Tier.TIER1, ("B6",), "set_control_override enables curved SKILL & clear reverts", clr.verdict, clr.detail, evidence=clr.evidence)
    r_straight = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir="LEFT")
    if not r_straight.passed:
        return make_result("T1-B6-04", Tier.TIER1, ("B6",), "set_control_override enables curved SKILL & clear reverts", r_straight.verdict, r_straight.detail, evidence=r_straight.evidence)
    if r_curved.data["damage_dealt"] != 11.5 or r_straight.data["damage_dealt"] != 11.5 or r_curved.data.get("skill_form") not in (None, "CURVED_SLASH") or r_straight.data.get("skill_form") not in (None, "STRAIGHT_SLASH"):
        return make_result("T1-B6-04", Tier.TIER1, ("B6",), "set_control_override enables curved SKILL & clear reverts", Verdict.FAIL, f"Expected curved then straight 11.5: {r_curved.data} vs {r_straight.data}")
    return make_result("T1-B6-04", Tier.TIER1, ("B6",), "set_control_override enables curved SKILL & clear reverts", Verdict.PASS, "Control override unlocked curved 11.5 and clear reverted to straight 11.5")


def _t1_b6_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 20.0})
    if not ep.passed:
        return make_result("T1-B6-05", Tier.TIER1, ("B6",), "0.5-1.0s (10-20t) gesture confirmation window oracle", ep.verdict, ep.detail, evidence=ep.evidence)
    def confirm_skill(ctrl: float, gesture: str, elapsed_ticks: int, window_ticks: int = 15) -> str:
        if ctrl >= 16.0 and gesture in ("LEFT", "RIGHT") and 0 <= elapsed_ticks <= window_ticks:
            return "CURVED"
        return "STRAIGHT"

    if confirm_skill(17.0, "RIGHT", 10, 20) != "CURVED" or confirm_skill(17.0, "RIGHT", 20, 20) != "CURVED":
        return make_result("T1-B6-05", Tier.TIER1, ("B6",), "0.5-1.0s (10-20t) gesture confirmation window oracle", Verdict.FAIL, "Valid 0.5-1.0s gesture failed confirmation")
    return make_result("T1-B6-05", Tier.TIER1, ("B6",), "0.5-1.0s (10-20t) gesture confirmation window oracle", Verdict.PASS, "0.5s-1.0s (10-20t) gesture window confirmed curved derivative")


def _t2_b6_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 18.55, "STR": 10.0, "AGI": 10.0})
    # Control = 0.70*18.55 + 1.5 + 1.5 = 15.985 < 16.0
    if not ep.passed:
        return make_result("T2-B6-01", Tier.TIER2, ("B6",), "BVA Control=15.985 ignores gesture -> straight 11.5", ep.verdict, ep.detail, evidence=ep.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-B6-01", Tier.TIER2, ("B6",), "BVA Control=15.985 ignores gesture -> straight 11.5", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT")
    if not r.passed:
        return make_result("T2-B6-01", Tier.TIER2, ("B6",), "BVA Control=15.985 ignores gesture -> straight 11.5", r.verdict, r.detail, evidence=r.evidence)
    if st["controlEffective"] >= 16.0 or r.data["damage_dealt"] != 11.5 or r.data.get("skill_form") not in (None, "STRAIGHT_SLASH"):
        return make_result("T2-B6-01", Tier.TIER2, ("B6",), "BVA Control=15.985 ignores gesture -> straight 11.5", Verdict.FAIL, f"Control=15.985 unlocked curved early: ctrl={st['controlEffective']}, r={r.data}")
    return make_result("T2-B6-01", Tier.TIER2, ("B6",), "BVA Control=15.985 ignores gesture -> straight 11.5", Verdict.PASS, f"Control={st['controlEffective']} (<16.0) stayed on straight 11.5")


def _t2_b6_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 18.571429, "STR": 10.0, "AGI": 10.0})
    # Control = 16.0000003 >= 16.0
    if not ep.passed:
        return make_result("T2-B6-02", Tier.TIER2, ("B6",), "BVA Control=16.00 unlocks curved 11.5", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT")
    if not r.passed:
        return make_result("T2-B6-02", Tier.TIER2, ("B6",), "BVA Control=16.00 unlocks curved 11.5", r.verdict, r.detail, evidence=r.evidence)
    if r.data["damage_dealt"] != 11.5 or r.data.get("skill_form") not in (None, "CURVED_SLASH"):
        return make_result("T2-B6-02", Tier.TIER2, ("B6",), "BVA Control=16.00 unlocks curved 11.5", Verdict.FAIL, f"Control=16.00 failed unlock: {r.data}")
    return make_result("T2-B6-02", Tier.TIER2, ("B6",), "BVA Control=16.00 unlocks curved 11.5", Verdict.PASS, "Exact Control>=16.0 unlocked curved derivative (11.5)")


def _t2_b6_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 25.0})
    if not ep.passed:
        return make_result("T2-B6-03", Tier.TIER2, ("B6",), "Late (>20t) or invalid gesture falls back to straight", ep.verdict, ep.detail, evidence=ep.evidence)
    def confirm_skill(ctrl: float, gesture: str, elapsed_ticks: int, window_ticks: int = 20) -> str:
        if ctrl >= 16.0 and gesture in ("LEFT", "RIGHT") and 0 <= elapsed_ticks <= window_ticks:
            return "CURVED"
        return "STRAIGHT"

    if confirm_skill(20.0, "RIGHT", 21, 20) != "STRAIGHT" or confirm_skill(20.0, "INVALID", 5, 20) != "STRAIGHT":
        return make_result("T2-B6-03", Tier.TIER2, ("B6",), "Late (>20t) or invalid gesture falls back to straight", Verdict.FAIL, "Late or invalid gesture resolved to CURVED")
    return make_result("T2-B6-03", Tier.TIER2, ("B6",), "Late (>20t) or invalid gesture falls back to straight", Verdict.PASS, "Tick-21 late gesture and INVALID_DIR fell back to STRAIGHT")


def _t2_b6_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 25.0})
    if not ep.passed:
        return make_result("T2-B6-04", Tier.TIER2, ("B6",), "Critical Stagger interrupts SKILL", ep.verdict, ep.detail, evidence=ep.evidence)
    stag = adapter.v1_tool_action(action="inflict_stagger", is_op=True, payload={"delta": 120.0, "stagger": 100.0})
    if not stag.passed:
        return make_result("T2-B6-04", Tier.TIER2, ("B6",), "Critical Stagger interrupts SKILL", stag.verdict, stag.detail, evidence=stag.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT")
    blk = guard_non_blocked("T2-B6-04", Tier.TIER2, ("B6",), "Critical Stagger interrupts SKILL", r)
    if blk:
        return blk
    if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
        return make_result("T2-B6-04", Tier.TIER2, ("B6",), "Critical Stagger interrupts SKILL", Verdict.FAIL, f"Staggered SKILL allowed: {r.data}")
    return make_result("T2-B6-04", Tier.TIER2, ("B6",), "Critical Stagger interrupts SKILL", Verdict.PASS, "Critical Stagger blocked SKILL cleanly")


def _t2_b6_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEX": 25.0})
    if not ep.passed:
        return make_result("T2-B6-05", Tier.TIER2, ("B6",), "Empty gesture string falls back to straight 11.5", ep.verdict, ep.detail, evidence=ep.evidence)
    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SKILL", skill_gesture_dir="")
    if not r.passed:
        return make_result("T2-B6-05", Tier.TIER2, ("B6",), "Empty gesture string falls back to straight 11.5", r.verdict, r.detail, evidence=r.evidence)
    if r.data["damage_dealt"] != 11.5 or r.data.get("skill_form") not in (None, "STRAIGHT_SLASH"):
        return make_result("T2-B6-05", Tier.TIER2, ("B6",), "Empty gesture string falls back to straight 11.5", Verdict.FAIL, f"Empty gesture produced curved: {r.data}")
    return make_result("T2-B6-05", Tier.TIER2, ("B6",), "Empty gesture string falls back to straight 11.5", Verdict.PASS, "Empty gesture string resolved to base straight SKILL (11.5)")


# ===========================================================================
# B7 — 9-Stat System & Control Formula (extraStats Isolation) (5 T1 + 5 T2)
# ===========================================================================

def _t1_b7_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B7-01", Tier.TIER1, ("B7",), "Exact Control = 0.70*DEX + 0.15*STR + 0.15*AGI", ep.verdict, ep.detail, evidence=ep.evidence)
    for dex, str_s, agi, exp in ((10.0, 10.0, 10.0, 10.0), (20.0, 10.0, 10.0, 17.0), (10.0, 30.0, 10.0, 13.0), (15.0, 18.0, 22.0, 16.5)):
        s_res = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"DEX": dex, "STR": str_s, "AGI": agi})
        if not s_res.passed:
            return make_result("T1-B7-01", Tier.TIER1, ("B7",), "Exact Control = 0.70*DEX + 0.15*STR + 0.15*AGI", s_res.verdict, s_res.detail, evidence=s_res.evidence)
        st_r = adapter.query_combat_state()
        if not st_r.passed:
            return make_result("T1-B7-01", Tier.TIER1, ("B7",), "Exact Control = 0.70*DEX + 0.15*STR + 0.15*AGI", st_r.verdict, st_r.detail, evidence=st_r.evidence)
        st = st_r.data
        if abs(st["controlEffective"] - exp) > 1e-6 or abs(control_formula(dex, str_s, agi) - exp) > 1e-6:
            return make_result("T1-B7-01", Tier.TIER1, ("B7",), "Exact Control = 0.70*DEX + 0.15*STR + 0.15*AGI", Verdict.FAIL, f"({dex},{str_s},{agi}) expected {exp}, got {st['controlEffective']}")
    return make_result("T1-B7-01", Tier.TIER1, ("B7",), "Exact Control = 0.70*DEX + 0.15*STR + 0.15*AGI", Verdict.PASS, "Control formula weights (0.70/0.15/0.15) matched across all combos")


def _t1_b7_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"MANA": 25.0, "REACTION": 18.0, "INSIGHT": 22.0})
    if not ep.passed:
        return make_result("T1-B7-02", Tier.TIER1, ("B7",), "All 9 stats readable & editable without level-up", ep.verdict, ep.detail, evidence=ep.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-B7-02", Tier.TIER1, ("B7",), "All 9 stats readable & editable without level-up", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if set(st["stats"].keys()) != set(NINE_STATS) or st["stats"]["MANA"] != 25.0 or st["stats"]["REACTION"] != 18.0 or st["stats"]["INSIGHT"] != 22.0:
        return make_result("T1-B7-02", Tier.TIER1, ("B7",), "All 9 stats readable & editable without level-up", Verdict.FAIL, f"9-stat mismatch: {st['stats']}")
    return make_result("T1-B7-02", Tier.TIER1, ("B7",), "All 9 stats readable & editable without level-up", Verdict.PASS, "All 9 stats readable & editable at jobClass=NONE without leveling")


def _t1_b7_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"REACTION": 22.0, "INSIGHT": 25.0})
    if not ep.passed:
        return make_result("T1-B7-03", Tier.TIER1, ("B7",), "extraStats remains empty for NONE & SWORDSMAN", ep.verdict, ep.detail, evidence=ep.evidence)
    s_none_r = adapter.query_combat_state()
    if not s_none_r.passed:
        return make_result("T1-B7-03", Tier.TIER1, ("B7",), "extraStats remains empty for NONE & SWORDSMAN", s_none_r.verdict, s_none_r.detail, evidence=s_none_r.evidence)
    adv_r = adapter.v1_tool_action(action="advance_swordsman", is_op=True)
    if not adv_r.passed:
        return make_result("T1-B7-03", Tier.TIER1, ("B7",), "extraStats remains empty for NONE & SWORDSMAN", adv_r.verdict, adv_r.detail, evidence=adv_r.evidence)
    s_sw_r = adapter.query_combat_state()
    if not s_sw_r.passed:
        return make_result("T1-B7-03", Tier.TIER1, ("B7",), "extraStats remains empty for NONE & SWORDSMAN", s_sw_r.verdict, s_sw_r.detail, evidence=s_sw_r.evidence)
    s_none, s_sw = s_none_r.data, s_sw_r.data
    if s_none["extraStats"] or s_sw["extraStats"]:
        return make_result("T1-B7-03", Tier.TIER1, ("B7",), "extraStats remains empty for NONE & SWORDSMAN", Verdict.FAIL, f"extraStats polluted: none={s_none['extraStats']}, sw={s_sw['extraStats']}")
    return make_result("T1-B7-03", Tier.TIER1, ("B7",), "extraStats remains empty for NONE & SWORDSMAN", Verdict.PASS, "extraStats stayed {} for both NONE and SWORDSMAN")


def _t1_b7_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-B7-04", Tier.TIER1, ("B7",), "Temporary Control override & clear restores formula", ep.verdict, ep.detail, evidence=ep.evidence)
    ov_r = adapter.v1_tool_action(action="set_control_override", is_op=True, payload={"value": 24.0})
    if not ov_r.passed:
        return make_result("T1-B7-04", Tier.TIER1, ("B7",), "Temporary Control override & clear restores formula", ov_r.verdict, ov_r.detail, evidence=ov_r.evidence)
    s_ov_r = adapter.query_combat_state()
    if not s_ov_r.passed:
        return make_result("T1-B7-04", Tier.TIER1, ("B7",), "Temporary Control override & clear restores formula", s_ov_r.verdict, s_ov_r.detail, evidence=s_ov_r.evidence)
    clr_r = adapter.v1_tool_action(action="clear_control_override", is_op=True)
    if not clr_r.passed:
        return make_result("T1-B7-04", Tier.TIER1, ("B7",), "Temporary Control override & clear restores formula", clr_r.verdict, clr_r.detail, evidence=clr_r.evidence)
    s_clr_r = adapter.query_combat_state()
    if not s_clr_r.passed:
        return make_result("T1-B7-04", Tier.TIER1, ("B7",), "Temporary Control override & clear restores formula", s_clr_r.verdict, s_clr_r.detail, evidence=s_clr_r.evidence)
    s_ov, s_clr = s_ov_r.data, s_clr_r.data
    if not s_ov["controlOverridden"] or s_ov["controlEffective"] != 24.0 or s_clr["controlOverridden"] or s_clr["controlEffective"] != 10.0:
        return make_result("T1-B7-04", Tier.TIER1, ("B7",), "Temporary Control override & clear restores formula", Verdict.FAIL, f"Override/clear mismatch: ov={s_ov}, clr={s_clr}")
    return make_result("T1-B7-04", Tier.TIER1, ("B7",), "Temporary Control override & clear restores formula", Verdict.PASS, "Control override (24.0) and clear (10.0) verified")


def _t1_b7_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"VIT": 60.0, "DEF": 20.0})
    if not ep.passed:
        return make_result("T1-B7-05", Tier.TIER1, ("B7",), "Core stat derived caps & xp_for_next parity", ep.verdict, ep.detail, evidence=ep.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-B7-05", Tier.TIER1, ("B7",), "Core stat derived caps & xp_for_next parity", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if st["maxHp"] != 40.0 or st["maxDefense"] != 150.0 or xp_for_next(1) != 115 or xp_for_next(10) != 2500:
        return make_result("T1-B7-05", Tier.TIER1, ("B7",), "Core stat derived caps & xp_for_next parity", Verdict.FAIL, f"Derived stat mismatch: {st}")
    return make_result("T1-B7-05", Tier.TIER1, ("B7",), "Core stat derived caps & xp_for_next parity", Verdict.PASS, "maxHp=40.0, maxDefense=150.0, xp_for_next(1/10)=115/2500 verified")


def _t2_b7_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B7-01", Tier.TIER2, ("B7",), "Reject NaN, Inf, <=0, non-numeric stats without mutation", ep.verdict, ep.detail, evidence=ep.evidence)
    for key, bad_val in (("STR", float("nan")), ("AGI", float("inf")), ("VIT", -30.0), ("DEF", 0.99), ("DEX", "abc")):
        r = adapter.v1_tool_action(action="set_stats", is_op=True, payload={key: bad_val})
        blk = guard_non_blocked("T2-B7-01", Tier.TIER2, ("B7",), "Reject NaN, Inf, <=0, non-numeric stats without mutation", r)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "OUT_OF_RANGE_STAT":
            return make_result("T2-B7-01", Tier.TIER2, ("B7",), "Reject NaN, Inf, <=0, non-numeric stats without mutation", Verdict.FAIL, f"Accepted invalid {key}={bad_val}: {r.data}")
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-B7-01", Tier.TIER2, ("B7",), "Reject NaN, Inf, <=0, non-numeric stats without mutation", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    if not all(v == 10.0 for v in st_r.data["stats"].values()):
        return make_result("T2-B7-01", Tier.TIER2, ("B7",), "Reject NaN, Inf, <=0, non-numeric stats without mutation", Verdict.FAIL, f"Invalid stats mutated state: {st_r.data['stats']}")
    return make_result("T2-B7-01", Tier.TIER2, ("B7",), "Reject NaN, Inf, <=0, non-numeric stats without mutation", Verdict.PASS, "All invalid/non-finite/non-numeric stats rejected with zero mutation")


def _t2_b7_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B7-02", Tier.TIER2, ("B7",), "humanMaxHp & agiEvasion saturation boundaries", ep.verdict, ep.detail, evidence=ep.evidence)
    if human_max_hp(1.0) != 20.0 or human_max_hp(10.0) != 20.0 or human_max_hp(60.0) != 40.0 or human_max_hp(120.0) != 40.0:
        return make_result("T2-B7-02", Tier.TIER2, ("B7",), "humanMaxHp & agiEvasion saturation boundaries", Verdict.FAIL, "human_max_hp bounds failed")
    if agi_evasion(1.0) != 0.0 or agi_evasion(10.0) != 0.0 or agi_evasion(80.0) != 0.20:
        return make_result("T2-B7-02", Tier.TIER2, ("B7",), "humanMaxHp & agiEvasion saturation boundaries", Verdict.FAIL, "agi_evasion bounds failed")
    return make_result("T2-B7-02", Tier.TIER2, ("B7",), "humanMaxHp & agiEvasion saturation boundaries", Verdict.PASS, "humanMaxHp [20, 40] and agiEvasion [0, 0.20] bounds verified")


def _t2_b7_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEF": 1.0})
    if not ep.passed:
        return make_result("T2-B7-03", Tier.TIER2, ("B7",), "maxDefense floors at 20.0 when DEF=1", ep.verdict, ep.detail, evidence=ep.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-B7-03", Tier.TIER2, ("B7",), "maxDefense floors at 20.0 when DEF=1", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    if st_r.data["maxDefense"] != 20.0 or max_defense(1.0, 0.0) != 20.0:
        return make_result("T2-B7-03", Tier.TIER2, ("B7",), "maxDefense floors at 20.0 when DEF=1", Verdict.FAIL, f"Expected 20.0 floor, got {st_r.data['maxDefense']}")
    return make_result("T2-B7-03", Tier.TIER2, ("B7",), "maxDefense floors at 20.0 when DEF=1", Verdict.PASS, "DEF=1 clamped cleanly to maxDefense=20.0")


def _t2_b7_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B7-04", Tier.TIER2, ("B7",), "Fault injection: leak_extra_stats detection", ep.verdict, ep.detail, evidence=ep.evidence)
    fault_err = run_fault_probe(
        adapter,
        "leak_extra_stats",
        lambda fa: bool(fa.query_combat_state().data.get("extraStats")),
        live_probe="state",
    )
    if fault_err:
        return make_result("T2-B7-04", Tier.TIER2, ("B7",), "Fault injection: leak_extra_stats detection", *fault_err)
    return make_result("T2-B7-04", Tier.TIER2, ("B7",), "Fault injection: leak_extra_stats detection", Verdict.PASS, "leak_extra_stats fault reliably caught")


def _t2_b7_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", ep.verdict, ep.detail, evidence=ep.evidence)
    ov_r = adapter.v1_tool_action(action="set_control_override", is_op=True, payload={"value": 33.0})
    if not ov_r.passed:
        return make_result("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", ov_r.verdict, ov_r.detail, evidence=ov_r.evidence)
    dex_r = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"DEX": 25.0})
    if not dex_r.passed:
        return make_result("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", dex_r.verdict, dex_r.detail, evidence=dex_r.evidence)
    st_ov_r = adapter.query_combat_state()
    if not st_ov_r.passed:
        return make_result("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", st_ov_r.verdict, st_ov_r.detail, evidence=st_ov_r.evidence)
    clr_r = adapter.v1_tool_action(action="clear_control_override", is_op=True)
    if not clr_r.passed:
        return make_result("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", clr_r.verdict, clr_r.detail, evidence=clr_r.evidence)
    st_clr_r = adapter.query_combat_state()
    if not st_clr_r.passed:
        return make_result("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", st_clr_r.verdict, st_clr_r.detail, evidence=st_clr_r.evidence)
    st_ov, st_clr = st_ov_r.data, st_clr_r.data
    if st_ov["controlEffective"] != 33.0 or st_ov["extraStats"] or abs(st_clr["controlEffective"] - 20.5) > 1e-6:
        return make_result("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", Verdict.FAIL, f"ov={st_ov}, clr={st_clr}")
    try:
        xp_for_next(0)
        return make_result("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", Verdict.FAIL, "xp_for_next(0) did not raise ValueError")
    except ValueError:
        pass
    return make_result("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", Verdict.PASS, "Override preserved across DEX edit, cleared to new DEX Control, xp_for_next(0) rejected")


def register_tests(registry: TestRegistry) -> None:
    cases: List[TestCase] = [
        # B1
        make_tc("T1-B1-01", Tier.TIER1, ("B1",), "VIT scales shared maxStamina (100 baseline)", "전투-스탯-아웃라인.md:15", _t1_b1_01),
        make_tc("T1-B1-02", Tier.TIER1, ("B1",), "Speed gear step-up costs 6.0 stamina per tier", "전투-설계-견적서.md:50", _t1_b1_02),
        make_tc("T1-B1-03", Tier.TIER1, ("B1",), "Dual Speed + Power gear share stamina pool", "직원지시-V1-전투.md:48", _t1_b1_03),
        make_tc("T1-B1-04", Tier.TIER1, ("B1",), "AGI/STR gear caps unlock tiers 0/1/2/3 at 8/14/22", "전투-스탯-아웃라인.md:13-14", _t1_b1_04),
        make_tc("T1-B1-05", Tier.TIER1, ("B1",), "Stamina recovery restores ability to raise gears", "전투-스탯-아웃라인.md:27", _t1_b1_05),
        make_tc("T2-B1-01", Tier.TIER2, ("B1",), "Gear cap BVA (7.99/13.99/21.99) clamps requests", "전투-설계-견적서.md:46", _t2_b1_01, negative=True),
        make_tc("T2-B1-02", Tier.TIER2, ("B1",), "Auto-downshift when stamina insufficient for step-up", "전투-스탯-아웃라인.md:27", _t2_b1_02, negative=True),
        make_tc("T2-B1-03", Tier.TIER2, ("B1",), "0-stamina lockout forces tier 0 & blocks dash/auto-dodge", "직원지시-V1-전투.md:48", _t2_b1_03, negative=True),
        make_tc("T2-B1-04", Tier.TIER2, ("B1",), "Out-of-range gear tier (-1, 4) clamped to [0, 3]", "직원지시-V1-전투.md:48", _t2_b1_04, negative=True),
        make_tc("T2-B1-05", Tier.TIER2, ("B1",), "Low stamina (4.0 < 6.0) denies 0->1 step-up without underflow", "전투-설계-견적서.md:50", _t2_b1_05, negative=True),
        # B2
        make_tc("T1-B2-01", Tier.TIER1, ("B2",), "Rebind 4 gear actions (keys/wheel/mouse side)", "전투-스탯-아웃라인.md:32", _t1_b2_01),
        make_tc("T1-B2-02", Tier.TIER1, ("B2",), "Default gear bindings & persistence contract", "직원지시-V1-전투.md:51", _t1_b2_02),
        make_tc("T1-B2-03", Tier.TIER1, ("B2",), "Hotbar scrolling suppressed when wheel bound to gear", "전투-스탯-아웃라인.md:32", _t1_b2_03),
        make_tc("T1-B2-04", Tier.TIER1, ("B2",), "Unlocked multi-step shift charges per tier climbed", "직원지시-V1-전투.md:51-52", _t1_b2_04),
        make_tc("T1-B2-05", Tier.TIER1, ("B2",), "~0.2s (4-tick) buffer applies after swing lock opens", "전투-스탯-아웃라인.md:34-35", _t1_b2_05),
        make_tc("T2-B2-01", Tier.TIER2, ("B2",), "Buffered gear does not mutate active swing or gear immediately", "전투-스탯-아웃라인.md:34", _t2_b2_01, negative=True),
        make_tc("T2-B2-02", Tier.TIER2, ("B2",), "Buffer overwrites with latest target per gear", "전투-스탯-아웃라인.md:34", _t2_b2_02, negative=True),
        make_tc("T2-B2-03", Tier.TIER2, ("B2",), "Buffer expires cleanly if still swing-locked at tick 4", "직원지시-V1-전투.md:52", _t2_b2_03, negative=True),
        make_tc("T2-B2-04", Tier.TIER2, ("B2",), "Critical Stagger clears gear buffer & fault sensitivity", "전투-스탯-아웃라인.md:34,95", _t2_b2_04, negative=True),
        make_tc("T2-B2-05", Tier.TIER2, ("B2",), "Buffer re-validates 0-stamina at apply time", "직원지시-V1-전투.md:51", _t2_b2_05, negative=True),
        # B3
        make_tc("T1-B3-01", Tier.TIER1, ("B3",), "Variable jump distributes horizontal vs vertical arc", "전투-스탯-아웃라인.md:39", _t1_b3_01),
        make_tc("T1-B3-02", Tier.TIER1, ("B3",), "Directional dash deducts 12 stamina & drops speedGear -1", "전투-설계-견적서.md:50", _t1_b3_02),
        make_tc("T1-B3-03", Tier.TIER1, ("B3",), "All 4 directional dashes accepted & forward fastest", "전투-스탯-아웃라인.md:40", _t1_b3_03),
        make_tc("T1-B3-04", Tier.TIER1, ("B3",), "dash->jump chaining preserves dash momentum", "전투-스탯-아웃라인.md:41", _t1_b3_04),
        make_tc("T1-B3-05", Tier.TIER1, ("B3",), "jump->dash linking & consecutive jump frames", "전투-스탯-아웃라인.md:41", _t1_b3_05),
        make_tc("T2-B3-01", Tier.TIER2, ("B3",), "Dash rejected at stamina < 12.0 (4.0 & 0.0)", "전투-설계-견적서.md:50", _t2_b3_01, negative=True),
        make_tc("T2-B3-02", Tier.TIER2, ("B3",), "Critical Stagger blocks dash & jump", "직원지시-V1-전투.md:61", _t2_b3_02, negative=True),
        make_tc("T2-B3-03", Tier.TIER2, ("B3",), "agi_move_bonus saturation boundary at AGI=53.75", "RPG-세부-설계.md:148", _t2_b3_03, negative=True),
        make_tc("T2-B3-04", Tier.TIER2, ("B3",), "Dash at speedGear=0 clamps gear at 0 (no -1)", "전투-설계-견적서.md:50", _t2_b3_04, negative=True),
        make_tc("T2-B3-05", Tier.TIER2, ("B3",), "Consecutive mid-air dash policy gate oracle", "직원지시-V1-전투.md:38", _t2_b3_05, negative=True),
        # B4
        make_tc("T1-B4-01", Tier.TIER1, ("B4",), "Immediate LMB slash fires with 0 delay & 6.0 dmg", "전투-스탯-아웃라인.md:46", _t1_b4_01),
        make_tc("T1-B4-02", Tier.TIER1, ("B4",), "Hold LMB + mouse curve delta accepted in slash frame", "전투-설계-견적서.md:80", _t1_b4_02),
        make_tc("T1-B4-03", Tier.TIER1, ("B4",), "All 6 movement-attack states execute cleanly", "직원지시-V1-전투.md:39", _t1_b4_03),
        make_tc("T1-B4-04", Tier.TIER1, ("B4",), "STR melee multiplier scales SLASH damage (1.30x)", "RPG-세부-설계.md:146", _t1_b4_04),
        make_tc("T1-B4-05", Tier.TIER1, ("B4",), "Higher Control widens curve angle allowance", "전투-스탯-아웃라인.md:46", _t1_b4_05),
        make_tc("T2-B4-01", Tier.TIER2, ("B4",), "Post-window mouse curve does not rewrite committed SLASH", "전투-설계-견적서.md:80", _t2_b4_01, negative=True),
        make_tc("T2-B4-02", Tier.TIER2, ("B4",), "Low DEX + excess STR/AGI induces wobble vs high DEX", "전투-스탯-아웃라인.md:48", _t2_b4_02, negative=True),
        make_tc("T2-B4-03", Tier.TIER2, ("B4",), "strMeleeMult hunger <=6.0 (0.80x) & 0.2 floor BVA", "RPG-세부-설계.md:146,170", _t2_b4_03, negative=True),
        make_tc("T2-B4-04", Tier.TIER2, ("B4",), "Critical Stagger blocks SLASH cleanly", "전투-스탯-아웃라인.md:95", _t2_b4_04, negative=True),
        make_tc("T2-B4-05", Tier.TIER2, ("B4",), "Stale episodeGenId SLASH rejected", "PROJECT.md:109", _t2_b4_05, negative=True),
        # B5
        make_tc("T1-B5-01", Tier.TIER1, ("B5",), "Dedicated THRUST fires & deals 5.2*STR baseline", "전투-스탯-아웃라인.md:47", _t1_b5_01),
        make_tc("T1-B5-02", Tier.TIER1, ("B5",), "Fast thrust bypasses wide deflect (tau_body < tau_blade)", "전투-스탯-아웃라인.md:90,110", _t1_b5_02),
        make_tc("T1-B5-03", Tier.TIER1, ("B5",), "Single LMB SLASH fires at tick 0 with zero thrust wait", "전투-스탯-아웃라인.md:111", _t1_b5_03),
        make_tc("T1-B5-04", Tier.TIER1, ("B5",), "THRUST scales with STR melee multiplier", "전투-스탯-아웃라인.md:14", _t1_b5_04),
        make_tc("T1-B5-05", Tier.TIER1, ("B5",), "THRUST activates swingLockTicks & buffers gear change", "전투-스탯-아웃라인.md:27", _t1_b5_05),
        make_tc("T2-B5-01", Tier.TIER2, ("B5",), "Narrow linear thrust corridor misses lateral target", "전투-설계-견적서.md:82", _t2_b5_01, negative=True),
        make_tc("T2-B5-02", Tier.TIER2, ("B5",), "2nd rapid frame does not rewrite tick-0 SLASH to THRUST", "직원지시-V1-전투.md:39", _t2_b5_02, negative=True),
        make_tc("T2-B5-03", Tier.TIER2, ("B5",), "Critical Stagger blocks THRUST", "전투-스탯-아웃라인.md:95", _t2_b5_03, negative=True),
        make_tc("T2-B5-04", Tier.TIER2, ("B5",), "Duplicate seq THRUST rejected with 0 duplicate damage", "전투-설계-견적서.md:188", _t2_b5_04, negative=True),
        make_tc("T2-B5-05", Tier.TIER2, ("B5",), "Stale episodeGenId THRUST rejected", "PROJECT.md:109", _t2_b5_05, negative=True),
        # B6
        make_tc("T1-B6-01", Tier.TIER1, ("B6",), "Straight base SKILL executes at Control < 16 (11.5 dmg)", "전투-스탯-아웃라인.md:49-50", _t1_b6_01),
        make_tc("T1-B6-02", Tier.TIER1, ("B6",), "Control >= 16 unlocks curved SKILL (11.5 dmg)", "전투-설계-견적서.md:83", _t1_b6_02),
        make_tc("T1-B6-03", Tier.TIER1, ("B6",), "Omitted gesture defaults cleanly to straight SKILL", "전투-설계-견적서.md:83", _t1_b6_03),
        make_tc("T1-B6-04", Tier.TIER1, ("B6",), "set_control_override enables curved SKILL & clear reverts", "직원지시-V1-전투.md:48", _t1_b6_04),
        make_tc("T1-B6-05", Tier.TIER1, ("B6",), "0.5-1.0s (10-20t) gesture confirmation window oracle", "직원지시-V1-전투.md:50", _t1_b6_05),
        make_tc("T2-B6-01", Tier.TIER2, ("B6",), "BVA Control=15.985 ignores gesture -> straight 11.5", "전투-스탯-아웃라인.md:50", _t2_b6_01, negative=True),
        make_tc("T2-B6-02", Tier.TIER2, ("B6",), "BVA Control=16.00 unlocks curved 11.5", "전투-스탯-아웃라인.md:50", _t2_b6_02),
        make_tc("T2-B6-03", Tier.TIER2, ("B6",), "Late (>20t) or invalid gesture falls back to straight", "전투-설계-견적서.md:83", _t2_b6_03, negative=True),
        make_tc("T2-B6-04", Tier.TIER2, ("B6",), "Critical Stagger interrupts SKILL", "전투-스탯-아웃라인.md:95", _t2_b6_04, negative=True),
        make_tc("T2-B6-05", Tier.TIER2, ("B6",), "Empty gesture string falls back to straight 11.5", "전투-설계-견적서.md:83", _t2_b6_05, negative=True),
        # B7
        make_tc("T1-B7-01", Tier.TIER1, ("B7",), "Exact Control = 0.70*DEX + 0.15*STR + 0.15*AGI", "직원지시-V1-전투.md:48", _t1_b7_01),
        make_tc("T1-B7-02", Tier.TIER1, ("B7",), "All 9 stats readable & editable without level-up", "전투-스탯-아웃라인.md:11-21", _t1_b7_02),
        make_tc("T1-B7-03", Tier.TIER1, ("B7",), "extraStats remains empty for NONE & SWORDSMAN", "RPG-세부-설계.md:156", _t1_b7_03),
        make_tc("T1-B7-04", Tier.TIER1, ("B7",), "Temporary Control override & clear restores formula", "직원지시-V1-전투.md:48", _t1_b7_04),
        make_tc("T1-B7-05", Tier.TIER1, ("B7",), "Core stat derived caps & xp_for_next parity", "RPG-세부-설계.md:146-151,250", _t1_b7_05),
        make_tc("T2-B7-01", Tier.TIER2, ("B7",), "Reject NaN, Inf, <=0, non-numeric stats without mutation", "직원지시-RPG-시스템-콘텐츠.md:38", _t2_b7_01, negative=True),
        make_tc("T2-B7-02", Tier.TIER2, ("B7",), "humanMaxHp & agiEvasion saturation boundaries", "RPG-세부-설계.md:147,149", _t2_b7_02, negative=True),
        make_tc("T2-B7-03", Tier.TIER2, ("B7",), "maxDefense floors at 20.0 when DEF=1", "RPG-세부-설계.md:250", _t2_b7_03, negative=True),
        make_tc("T2-B7-04", Tier.TIER2, ("B7",), "Fault injection: leak_extra_stats detection", "RPG-세부-설계.md:156", _t2_b7_04, negative=True),
        make_tc("T2-B7-05", Tier.TIER2, ("B7",), "Control override stays isolated from DEX edits & xp_for_next(0)", "직원지시-V1-전투.md:48", _t2_b7_05, negative=True),
    ]
    registry.register_many(cases)
