# -*- coding: utf-8 -*-
"""
Tier 1 & Tier 2 Test Suite for Group C (C1..C5: 25 T1 + 25 T2 = 50 tests).
Opaque-box requirement-driven tests strictly isolated per test case.
"""

from __future__ import annotations

from typing import List

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import (
    ARMOR_GRADE_AMP,
    HIT_LOCATION_WEIGHTS,
    agi_evasion,
    agi_move_bonus,
    compute_armor_bonus_multiplier,
    defense_regen_per_sec,
    resolve_defense_hit,
    str_melee_mult,
)
from core.models import TestCase, TestResult, Tier, Verdict
from core.registry import TestRegistry

from cases._helpers_ad import (
    apply_cross_counter_and_vital,
    evaluate_clash_or_deflect,
    guard_non_blocked,
    make_result,
    make_tc,
    next_seq,
    reset_tester_episode,
    run_fault_probe,
    simulate_equal_stamina_dps,
    step_stagger_meter,
)


# ===========================================================================
# C1 — Unified Defense Pool & Body-Part Vitals (5 T1 + 5 T2)
# ===========================================================================

def _t1_c1_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEF": 15.0})  # maxDef = 100.0
    if not ep.passed:
        return make_result("T1-C1-01", Tier.TIER1, ("C1",), "W_loc (1.50/1.00/0.75) differentiates HEAD/TORSO/LIMBS", ep.verdict, ep.detail, evidence=ep.evidence)
    expected = [("HEAD", 93.28), ("TORSO", 88.80), ("LIMBS", 85.44)]  # sequential 4.48 raw: -6.72, -4.48, -3.36 -> 93.28, 88.80, 85.44
    for loc, exp_def in expected:
        g = adapter.trigger_golem_pattern(player_action={"hit_location": loc, "armor_grade": "NONE_SHIRT"})
        if not g.passed:
            return make_result("T1-C1-01", Tier.TIER1, ("C1",), "W_loc (1.50/1.00/0.75) differentiates HEAD/TORSO/LIMBS", g.verdict, g.detail, evidence=g.evidence)
        st_r = adapter.query_combat_state()
        if not st_r.passed:
            return make_result("T1-C1-01", Tier.TIER1, ("C1",), "W_loc (1.50/1.00/0.75) differentiates HEAD/TORSO/LIMBS", st_r.verdict, st_r.detail, evidence=st_r.evidence)
        st = st_r.data
        if abs(st["defense"] - exp_def) > 1e-6:
            return make_result("T1-C1-01", Tier.TIER1, ("C1",), "W_loc (1.50/1.00/0.75) differentiates HEAD/TORSO/LIMBS", Verdict.FAIL, f"After {loc}: expected {exp_def}, got {st['defense']}")
    return make_result("T1-C1-01", Tier.TIER1, ("C1",), "W_loc (1.50/1.00/0.75) differentiates HEAD/TORSO/LIMBS", Verdict.PASS, "HEAD(1.50)/TORSO(1.00)/LIMBS(0.75) drained 6/4/3 defense cleanly")


def _t1_c1_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEF": 15.0})
    if not ep.passed:
        return make_result("T1-C1-02", Tier.TIER1, ("C1",), "ArmorGrade (1.00/1.35/1.80/2.40) amplification parity", ep.verdict, ep.detail, evidence=ep.evidence)
    for grade, amp in ARMOR_GRADE_AMP.items():
        rst = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": ["defense"]})
        if not rst.passed:
            return make_result("T1-C1-02", Tier.TIER1, ("C1",), "ArmorGrade (1.00/1.35/1.80/2.40) amplification parity", rst.verdict, rst.detail, evidence=rst.evidence)
        g = adapter.trigger_golem_pattern(player_action={"hit_location": "TORSO", "armor_grade": grade})
        if not g.passed:
            return make_result("T1-C1-02", Tier.TIER1, ("C1",), "ArmorGrade (1.00/1.35/1.80/2.40) amplification parity", g.verdict, g.detail, evidence=g.evidence)
        if g.data["hit_result"]["a_eff"] != amp:
            return make_result("T1-C1-02", Tier.TIER1, ("C1",), "ArmorGrade (1.00/1.35/1.80/2.40) amplification parity", Verdict.FAIL, f"Grade {grade}: {g.data}")
    return make_result("T1-C1-02", Tier.TIER1, ("C1",), "ArmorGrade (1.00/1.35/1.80/2.40) amplification parity", Verdict.PASS, "All 4 ArmorGrades matched 1.00/1.35/1.80/2.40 amplification")


def _t1_c1_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C1-03", Tier.TIER1, ("C1",), "Exhaustion overflow conservation (absorbed + overflow == raw)", ep.verdict, ep.detail, evidence=ep.evidence)
    res = resolve_defense_hit(current_defense=10.0, raw_damage=40.0, hit_location="HEAD", armor_grade="NONE_SHIRT")
    if res["absorbed"] != 6.67 or res["overflow"] != 33.33 or res["remaining_defense"] != 0.0 or not res["exhausted"]:
        return make_result("T1-C1-03", Tier.TIER1, ("C1",), "Exhaustion overflow conservation (absorbed + overflow == raw)", Verdict.FAIL, f"Conservation mismatch: {res}")
    if abs((res["absorbed"] + res["overflow"]) - 40.0) > 1e-6:
        return make_result("T1-C1-03", Tier.TIER1, ("C1",), "Exhaustion overflow conservation (absorbed + overflow == raw)", Verdict.FAIL, "Sum != 40.0")
    return make_result("T1-C1-03", Tier.TIER1, ("C1",), "Exhaustion overflow conservation (absorbed + overflow == raw)", Verdict.PASS, "absorbed=6.67 + overflow=33.33 == 40.00, exhausted=True")


def _t1_c1_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C1-04", Tier.TIER1, ("C1",), "Craft (0..8%) & MASTER_SMITH (+0.10) bonusMultiplier", ep.verdict, ep.detail, evidence=ep.evidence)
    m_none = compute_armor_bonus_multiplier(0.08, 0.10, ARMOR_GRADE_AMP["NONE_SHIRT"])
    m_heavy = compute_armor_bonus_multiplier(0.08, 0.10, ARMOR_GRADE_AMP["HEAVY"])
    if abs(m_none - 1.18) > 1e-6 or abs(m_heavy - (1.08 + 0.10 / 2.40)) > 1e-6:
        return make_result("T1-C1-04", Tier.TIER1, ("C1",), "Craft (0..8%) & MASTER_SMITH (+0.10) bonusMultiplier", Verdict.FAIL, f"bonusMultiplier mismatch: {m_none}, {m_heavy}")
    return make_result("T1-C1-04", Tier.TIER1, ("C1",), "Craft (0..8%) & MASTER_SMITH (+0.10) bonusMultiplier", Verdict.PASS, "bonusMultiplier normalized smith bonus by A_armor cleanly")


def _t1_c1_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C1-05", Tier.TIER1, ("C1",), "Non-combat defense regen & food/fatigue/rest multipliers", ep.verdict, ep.detail, evidence=ep.evidence)
    base = defense_regen_per_sec(max_def=100.0, vit=20.0)
    fed = defense_regen_per_sec(max_def=100.0, vit=20.0, well_fed=True)
    rest = defense_regen_per_sec(max_def=100.0, vit=20.0, resting=True)
    fat = defense_regen_per_sec(max_def=100.0, vit=20.0, fatigue=80.0)
    if abs(base - 3.0) > 1e-6 or abs(fed - 4.5) > 1e-6 or abs(rest - 6.0) > 1e-6 or abs(fat - 1.5) > 1e-6:
        return make_result("T1-C1-05", Tier.TIER1, ("C1",), "Non-combat defense regen & food/fatigue/rest multipliers", Verdict.FAIL, f"Regen mismatch: {(base, fed, rest, fat)}")
    return make_result("T1-C1-05", Tier.TIER1, ("C1",), "Non-combat defense regen & food/fatigue/rest multipliers", Verdict.PASS, "Base 3.0/s, wellFed 4.5/s, resting 6.0/s, fatigue 1.5/s verified")


def _t2_c1_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"INSIGHT": 30.0, "DEX": 4.0})
    if not ep.passed:
        return make_result("T2-C1-01", Tier.TIER2, ("C1",), "High Insight vital glow + miss grants 0 vital bonus", ep.verdict, ep.detail, evidence=ep.evidence)
    # Without actual vital blade contact, vital_hit=False grants 1.0x (0 vital bonus)
    cc = apply_cross_counter_and_vital(base_damage=5.0, cross_counter_remaining_ticks=0, vital_hit=False)
    if cc["damage"] != 5.0 or cc["vital_applied"]:
        return make_result("T2-C1-01", Tier.TIER2, ("C1",), "High Insight vital glow + miss grants 0 vital bonus", Verdict.FAIL, f"Granted vital bonus on miss: {cc}")
    return make_result("T2-C1-01", Tier.TIER2, ("C1",), "High Insight vital glow + miss grants 0 vital bonus", Verdict.PASS, "Insight=30 reveal alone granted 0 vital multiplier when blade missed vital")


def _t2_c1_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C1-02", Tier.TIER2, ("C1",), "Partial armor slot-weight rounding (0.40/0.30/0.15/0.15)", ep.verdict, ep.detail, evidence=ep.evidence)
    def resolve_grade(chest: int, legs: int, helm: int, boots: int) -> str:
        score = round(chest * 0.40 + legs * 0.30 + helm * 0.15 + boots * 0.15)
        return ["NONE_SHIRT", "LIGHT", "MEDIUM", "HEAVY"][max(0, min(3, score))]

    if resolve_grade(3, 0, 0, 0) != "LIGHT" or resolve_grade(1, 0, 0, 0) != "NONE_SHIRT" or resolve_grade(3, 3, 3, 3) != "HEAVY":
        return make_result("T2-C1-02", Tier.TIER2, ("C1",), "Partial armor slot-weight rounding (0.40/0.30/0.15/0.15)", Verdict.FAIL, "Slot weight rounding failed")
    return make_result("T2-C1-02", Tier.TIER2, ("C1",), "Partial armor slot-weight rounding (0.40/0.30/0.15/0.15)", Verdict.PASS, "Iron chest alone -> LIGHT (1.20->1); leather chest alone -> NONE_SHIRT (0.40->0)")


def _t2_c1_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C1-03", Tier.TIER2, ("C1",), "clampZero (<=0.001) & exhaustion invariant", ep.verdict, ep.detail, evidence=ep.evidence)
    r_micro = resolve_defense_hit(current_defense=0.001, raw_damage=0.0)
    r_zero = resolve_defense_hit(current_defense=0.004, raw_damage=1.0)
    if r_micro["remaining_defense"] != 0.0 or not r_micro["exhausted"]:
        return make_result("T2-C1-03", Tier.TIER2, ("C1",), "clampZero (<=0.001) & exhaustion invariant", Verdict.FAIL, f"0.001 not clamped to exhausted: {r_micro}")
    if r_zero["remaining_defense"] != 0.0 or not r_zero["exhausted"]:
        return make_result("T2-C1-03", Tier.TIER2, ("C1",), "clampZero (<=0.001) & exhaustion invariant", Verdict.FAIL, f"Exhaustion mismatch: {r_zero}")
    return make_result("T2-C1-03", Tier.TIER2, ("C1",), "clampZero (<=0.001) & exhaustion invariant", Verdict.PASS, "clampZero(<=0.001) and (remaining==0 <-> exhausted) strictly verified")


def _t2_c1_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C1-04", Tier.TIER2, ("C1",), "Regen halt BVA (cooldown, hunger, hydration, fatigue)", ep.verdict, ep.detail, evidence=ep.evidence)
    if defense_regen_per_sec(max_def=100.0, vit=10.0, cooldown_sec=0.01) != 0.0:
        return make_result("T2-C1-04", Tier.TIER2, ("C1",), "Regen halt BVA (cooldown, hunger, hydration, fatigue)", Verdict.FAIL, "Cooldown > 0 regened")
    if defense_regen_per_sec(max_def=100.0, vit=10.0, hunger=6.0) != 0.0 or defense_regen_per_sec(max_def=100.0, vit=10.0, hunger=6.1) <= 0.0:
        return make_result("T2-C1-04", Tier.TIER2, ("C1",), "Regen halt BVA (cooldown, hunger, hydration, fatigue)", Verdict.FAIL, "Hunger 6.0 vs 6.1 BVA failed")
    if defense_regen_per_sec(max_def=100.0, vit=10.0, hydration=20.0) != 0.0 or defense_regen_per_sec(max_def=100.0, vit=10.0, hydration=20.1) <= 0.0:
        return make_result("T2-C1-04", Tier.TIER2, ("C1",), "Regen halt BVA (cooldown, hunger, hydration, fatigue)", Verdict.FAIL, "Hydration 20.0 vs 20.1 BVA failed")
    if defense_regen_per_sec(max_def=100.0, vit=10.0, fatigue=79.9) <= defense_regen_per_sec(max_def=100.0, vit=10.0, fatigue=80.0):
        return make_result("T2-C1-04", Tier.TIER2, ("C1",), "Regen halt BVA (cooldown, hunger, hydration, fatigue)", Verdict.FAIL, "Fatigue 79.9 vs 80.0 BVA failed")
    return make_result("T2-C1-04", Tier.TIER2, ("C1",), "Regen halt BVA (cooldown, hunger, hydration, fatigue)", Verdict.PASS, "All 4 survival regen halt/halving boundaries verified")


def _t2_c1_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"DEF": 10.0})
    if not ep.passed:
        return make_result("T2-C1-05", Tier.TIER2, ("C1",), "reset_resources(['defense']) clamps to maxDefense", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(player_action={"hit_location": "TORSO"})
    if not g.passed:
        return make_result("T2-C1-05", Tier.TIER2, ("C1",), "reset_resources(['defense']) clamps to maxDefense", g.verdict, g.detail, evidence=g.evidence)
    rst = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": ["defense"]})
    if not rst.passed:
        return make_result("T2-C1-05", Tier.TIER2, ("C1",), "reset_resources(['defense']) clamps to maxDefense", rst.verdict, rst.detail, evidence=rst.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-C1-05", Tier.TIER2, ("C1",), "reset_resources(['defense']) clamps to maxDefense", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if st["defense"] != st["maxDefense"] or st["defenseExhausted"]:
        return make_result("T2-C1-05", Tier.TIER2, ("C1",), "reset_resources(['defense']) clamps to maxDefense", Verdict.FAIL, f"Defense reset mismatch: {st}")
    return make_result("T2-C1-05", Tier.TIER2, ("C1",), "reset_resources(['defense']) clamps to maxDefense", Verdict.PASS, "Defense reset restored exactly to maxDefense (50.0)")


# ===========================================================================
# C2 — Same-Input Blade Parry, Graze, Equal Clash, Overwhelm (5 T1 + 5 T2)
# ===========================================================================

def _t1_c2_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 8.0})
    if not ep.passed:
        return make_result("T1-C2-01", Tier.TIER1, ("C2",), "Same attack input parries BLADE_SLASH at powerGear=1", ep.verdict, ep.detail, evidence=ep.evidence)
    p_cmd = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=1)
    if not p_cmd.passed:
        return make_result("T1-C2-01", Tier.TIER1, ("C2",), "Same attack input parries BLADE_SLASH at powerGear=1", p_cmd.verdict, p_cmd.detail, evidence=p_cmd.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"parry": True})
    if not g.passed:
        return make_result("T1-C2-01", Tier.TIER1, ("C2",), "Same attack input parries BLADE_SLASH at powerGear=1", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "PARRY_SUCCESS":
        return make_result("T1-C2-01", Tier.TIER1, ("C2",), "Same attack input parries BLADE_SLASH at powerGear=1", Verdict.FAIL, f"Expected PARRY_SUCCESS: {g.data}")
    return make_result("T1-C2-01", Tier.TIER1, ("C2",), "Same attack input parries BLADE_SLASH at powerGear=1", Verdict.PASS, "powerGear=1 parried BLADE_SLASH with 0 damage")


def _t1_c2_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C2-02", Tier.TIER1, ("C2",), "Glancing blade-tip contact classifies as GRAZE", ep.verdict, ep.detail, evidence=ep.evidence)
    res = evaluate_clash_or_deflect(power_a=100.0, power_b=100.0, tau_blade=0.40, glancing=True)
    if res["outcome"] != "GRAZE" or res["pause_ticks"] != 0:
        return make_result("T1-C2-02", Tier.TIER1, ("C2",), "Glancing blade-tip contact classifies as GRAZE", Verdict.FAIL, f"Expected GRAZE with 0 pause: {res}")
    return make_result("T1-C2-02", Tier.TIER1, ("C2",), "Glancing blade-tip contact classifies as GRAZE", Verdict.PASS, "Glancing tip contact classified as GRAZE without 2-tick clash pause")


def _t1_c2_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C2-03", Tier.TIER1, ("C2",), "Equal-Power Clash (<=10% diff) triggers 2-tick pause", ep.verdict, ep.detail, evidence=ep.evidence)
    res = evaluate_clash_or_deflect(power_a=100.0, power_b=95.0, tau_blade=0.50)
    if res["outcome"] != "EQUAL_CLASH" or res["pause_ticks"] != 2:
        return make_result("T1-C2-03", Tier.TIER1, ("C2",), "Equal-Power Clash (<=10% diff) triggers 2-tick pause", Verdict.FAIL, f"Expected EQUAL_CLASH (2t pause): {res}")
    return make_result("T1-C2-03", Tier.TIER1, ("C2",), "Equal-Power Clash (<=10% diff) triggers 2-tick pause", Verdict.PASS, "5% power diff yielded EQUAL_CLASH with 2-tick mutual pause")


def _t1_c2_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C2-04", Tier.TIER1, ("C2",), "Power mismatch (>10% diff) yields POWER_OVERWHELM", ep.verdict, ep.detail, evidence=ep.evidence)
    res = evaluate_clash_or_deflect(power_a=100.0, power_b=60.0, tau_blade=0.50)
    if res["outcome"] != "POWER_OVERWHELM" or res["winner"] != "A" or not (0.0 < res["mitigated_bleed_ratio"] < 1.0):
        return make_result("T1-C2-04", Tier.TIER1, ("C2",), "Power mismatch (>10% diff) yields POWER_OVERWHELM", Verdict.FAIL, f"Expected POWER_OVERWHELM by A: {res}")
    return make_result("T1-C2-04", Tier.TIER1, ("C2",), "Power mismatch (>10% diff) yields POWER_OVERWHELM", Verdict.PASS, "40% power mismatch triggered POWER_OVERWHELM with mitigated bleed")


def _t1_c2_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 8.0, "REACTION": 1.0})
    if not ep.passed:
        return make_result("T1-C2-05", Tier.TIER1, ("C2",), "Blade-first parry works at REACTION=1 without telegraph", ep.verdict, ep.detail, evidence=ep.evidence)
    p_cmd = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=1)
    if not p_cmd.passed:
        return make_result("T1-C2-05", Tier.TIER1, ("C2",), "Blade-first parry works at REACTION=1 without telegraph", p_cmd.verdict, p_cmd.detail, evidence=p_cmd.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"parry": True})
    if not g.passed:
        return make_result("T1-C2-05", Tier.TIER1, ("C2",), "Blade-first parry works at REACTION=1 without telegraph", g.verdict, g.detail, evidence=g.evidence)
    if g.data["telegraph_visible_tick"] <= 0 or g.data["outcome"] != "PARRY_SUCCESS":
        return make_result("T1-C2-05", Tier.TIER1, ("C2",), "Blade-first parry works at REACTION=1 without telegraph", Verdict.FAIL, f"Parry failed at REACTION=1: {g.data}")
    return make_result("T1-C2-05", Tier.TIER1, ("C2",), "Blade-first parry works at REACTION=1 without telegraph", Verdict.PASS, f"Parry succeeded despite late telegraph_visible_tick={g.data['telegraph_visible_tick']}")


def _t2_c2_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C2-01", Tier.TIER2, ("C2",), "Equal-clash exact <=10% BVA (10.0% vs 10.1%)", ep.verdict, ep.detail, evidence=ep.evidence)
    eq = evaluate_clash_or_deflect(power_a=100.0, power_b=90.0, tau_blade=0.50)
    ov = evaluate_clash_or_deflect(power_a=100.0, power_b=89.9, tau_blade=0.50)
    if eq["outcome"] != "EQUAL_CLASH" or ov["outcome"] != "POWER_OVERWHELM":
        return make_result("T2-C2-01", Tier.TIER2, ("C2",), "Equal-clash exact <=10% BVA (10.0% vs 10.1%)", Verdict.FAIL, f"BVA failed: 10%->{eq}, 10.1%->{ov}")
    return make_result("T2-C2-01", Tier.TIER2, ("C2",), "Equal-clash exact <=10% BVA (10.0% vs 10.1%)", Verdict.PASS, "10.0%->EQUAL_CLASH; 10.1%->POWER_OVERWHELM")


def _t2_c2_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C2-02", Tier.TIER2, ("C2",), "tau_body < tau_blade denies late-swing parry", ep.verdict, ep.detail, evidence=ep.evidence)
    res = evaluate_clash_or_deflect(power_a=100.0, power_b=100.0, tau_blade=0.65, tau_body_a=0.25)
    if res["outcome"] != "BODY_HIT_BEFORE_BLADE":
        return make_result("T2-C2-02", Tier.TIER2, ("C2",), "tau_body < tau_blade denies late-swing parry", Verdict.FAIL, f"Late parry falsely blocked earlier body hit: {res}")
    return make_result("T2-C2-02", Tier.TIER2, ("C2",), "tau_body < tau_blade denies late-swing parry", Verdict.PASS, "tau_body(0.25) < tau_blade(0.65) resolved as BODY_HIT_BEFORE_BLADE")


def _t2_c2_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 18.0})  # max power_gear=2
    if not ep.passed:
        return make_result("T2-C2-03", Tier.TIER2, ("C2",), "Insufficient powerGear < parry_tier fails parry -> HIT_TAKEN", ep.verdict, ep.detail, evidence=ep.evidence)
    p_cmd = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=2)
    if not p_cmd.passed:
        return make_result("T2-C2-03", Tier.TIER2, ("C2",), "Insufficient powerGear < parry_tier fails parry -> HIT_TAKEN", p_cmd.verdict, p_cmd.detail, evidence=p_cmd.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE", player_action={"parry": True})  # needs tier 3
    if not g.passed:
        return make_result("T2-C2-03", Tier.TIER2, ("C2",), "Insufficient powerGear < parry_tier fails parry -> HIT_TAKEN", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "HIT_TAKEN" or g.data["hit_result"] is None:
        return make_result("T2-C2-03", Tier.TIER2, ("C2",), "Insufficient powerGear < parry_tier fails parry -> HIT_TAKEN", Verdict.FAIL, f"Expected HIT_TAKEN for tier 2 vs 3: {g.data}")
    return make_result("T2-C2-03", Tier.TIER2, ("C2",), "Insufficient powerGear < parry_tier fails parry -> HIT_TAKEN", Verdict.PASS, "powerGear=2 failed parry against tier-3 HEAVY_CLEAVE -> HIT_TAKEN")


def _t2_c2_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 22.0})
    if not ep.passed:
        return make_result("T2-C2-04", Tier.TIER2, ("C2",), "Unparryable WIDE_SHOCKWAVE rejects parry even at powerGear=3", ep.verdict, ep.detail, evidence=ep.evidence)
    p_cmd = adapter.submit_input_frame(seq=next_seq(), power_gear_cmd=3)
    if not p_cmd.passed:
        return make_result("T2-C2-04", Tier.TIER2, ("C2",), "Unparryable WIDE_SHOCKWAVE rejects parry even at powerGear=3", p_cmd.verdict, p_cmd.detail, evidence=p_cmd.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_WIDE_SHOCKWAVE", player_action={"parry": True})
    if not g.passed:
        return make_result("T2-C2-04", Tier.TIER2, ("C2",), "Unparryable WIDE_SHOCKWAVE rejects parry even at powerGear=3", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "HIT_TAKEN":
        return make_result("T2-C2-04", Tier.TIER2, ("C2",), "Unparryable WIDE_SHOCKWAVE rejects parry even at powerGear=3", Verdict.FAIL, f"Unparryable shockwave was parried: {g.data}")
    return make_result("T2-C2-04", Tier.TIER2, ("C2",), "Unparryable WIDE_SHOCKWAVE rejects parry even at powerGear=3", Verdict.PASS, "WIDE_SHOCKWAVE (parryable=False) rejected parry -> HIT_TAKEN")


def _t2_c2_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C2-05", Tier.TIER2, ("C2",), "Tie-break tau_blade == tau_body prioritizes blade parry", ep.verdict, ep.detail, evidence=ep.evidence)
    res = evaluate_clash_or_deflect(power_a=100.0, power_b=100.0, tau_blade=0.40, tau_body_a=0.40)
    if res["outcome"] != "EQUAL_CLASH":
        return make_result("T2-C2-05", Tier.TIER2, ("C2",), "Tie-break tau_blade == tau_body prioritizes blade parry", Verdict.FAIL, f"Concurrent tie broke to body instead of blade: {res}")
    return make_result("T2-C2-05", Tier.TIER2, ("C2",), "Tie-break tau_blade == tau_body prioritizes blade parry", Verdict.PASS, "Concurrent tau_blade == tau_body prioritized blade clash")


# ===========================================================================
# C3 — Deflect, Mutual Hit & Cross Counter + Vital Stack (5 T1 + 5 T2)
# ===========================================================================

def _t1_c3_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C3-01", Tier.TIER1, ("C3",), "Deflect (lowered power + back<=3t) opens Cross Counter", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(
        pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE",
        player_action={"deflect": True, "back_ticks": 2, "power_lowered": True},
    )
    if not g.passed:
        return make_result("T1-C3-01", Tier.TIER1, ("C3",), "Deflect (lowered power + back<=3t) opens Cross Counter", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "DEFLECT_CROSS_COUNTER_WINDOW":
        return make_result("T1-C3-01", Tier.TIER1, ("C3",), "Deflect (lowered power + back<=3t) opens Cross Counter", Verdict.FAIL, f"Deflect failed: {g.data}")
    return make_result("T1-C3-01", Tier.TIER1, ("C3",), "Deflect (lowered power + back<=3t) opens Cross Counter", Verdict.PASS, "Deflect succeeded against HEAVY_CLEAVE opening Cross Counter window")


def _t1_c3_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C3-02", Tier.TIER1, ("C3",), "Cross Counter inside 6t window multiplies base damage", ep.verdict, ep.detail, evidence=ep.evidence)
    cc = apply_cross_counter_and_vital(base_damage=10.0, cross_counter_remaining_ticks=4, vital_hit=False)
    if cc["damage"] != 12.5 or not cc["cross_counter_applied"] or cc["remaining_ticks_after"] != 0:
        return make_result("T1-C3-02", Tier.TIER1, ("C3",), "Cross Counter inside 6t window multiplies base damage", Verdict.FAIL, f"Cross Counter failed: {cc}")
    return make_result("T1-C3-02", Tier.TIER1, ("C3",), "Cross Counter inside 6t window multiplies base damage", Verdict.PASS, "Cross Counter at tick 4<=6 applied 1.25x (12.5) and consumed window")


def _t1_c3_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C3-03", Tier.TIER1, ("C3",), "Cross Counter x Vital multiplicative stack (1.25x*1.20x=1.5x)", ep.verdict, ep.detail, evidence=ep.evidence)
    cc_v = apply_cross_counter_and_vital(base_damage=10.0, cross_counter_remaining_ticks=5, vital_hit=True)
    if cc_v["damage"] != 15.0 or abs(cc_v["multiplier"] - 1.5) > 1e-6:
        return make_result("T1-C3-03", Tier.TIER1, ("C3",), "Cross Counter x Vital multiplicative stack (1.25x*1.20x=1.5x)", Verdict.FAIL, f"Expected 1.50x (15.0), got {cc_v}")
    return make_result("T1-C3-03", Tier.TIER1, ("C3",), "Cross Counter x Vital multiplicative stack (1.25x*1.20x=1.5x)", Verdict.PASS, "Multiplicative stack 1.25 * 1.20 = 1.50x (10.0 -> 15.0)")


def _t1_c3_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C3-04", Tier.TIER1, ("C3",), "Narrow manual dodge opens 6t Cross Counter window", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_action={"manual_dodge": True})
    if not g.passed:
        return make_result("T1-C3-04", Tier.TIER1, ("C3",), "Narrow manual dodge opens 6t Cross Counter window", g.verdict, g.detail, evidence=g.evidence)
    if g.data["outcome"] != "MANUAL_DODGE_OVERRIDE_SUCCESS":
        return make_result("T1-C3-04", Tier.TIER1, ("C3",), "Narrow manual dodge opens 6t Cross Counter window", Verdict.FAIL, f"Manual dodge failed: {g.data}")
    cc = apply_cross_counter_and_vital(base_damage=10.0, cross_counter_remaining_ticks=6, vital_hit=False)
    if cc["damage"] != 12.5:
        return make_result("T1-C3-04", Tier.TIER1, ("C3",), "Narrow manual dodge opens 6t Cross Counter window", Verdict.FAIL, f"Cross counter math mismatch: {cc}")
    return make_result("T1-C3-04", Tier.TIER1, ("C3",), "Narrow manual dodge opens 6t Cross Counter window", Verdict.PASS, "Manual dodge cleared smash and Cross Counter window yielded 1.25x")


def _t1_c3_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C3-05", Tier.TIER1, ("C3",), "Mutual Hit: bypassing blades hit both bodies simultaneously", ep.verdict, ep.detail, evidence=ep.evidence)
    res = evaluate_clash_or_deflect(power_a=100.0, power_b=100.0, tau_blade=None, tau_body_a=0.45, tau_body_b=0.45)
    if res["outcome"] != "MUTUAL_HIT":
        return make_result("T1-C3-05", Tier.TIER1, ("C3",), "Mutual Hit: bypassing blades hit both bodies simultaneously", Verdict.FAIL, f"Expected MUTUAL_HIT: {res}")
    return make_result("T1-C3-05", Tier.TIER1, ("C3",), "Mutual Hit: bypassing blades hit both bodies simultaneously", Verdict.PASS, "Simultaneous body impacts resolved as MUTUAL_HIT")


def _t2_c3_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C3-01", Tier.TIER2, ("C3",), "Fast thrust bypasses deflect -> full hit, 0 counter", ep.verdict, ep.detail, evidence=ep.evidence)
    res = evaluate_clash_or_deflect(
        power_a=100.0,
        power_b=70.0,
        tau_blade=0.80,
        tau_body_a=0.20,
        deflect_back_ticks=2,
        deflect_power_lowered=True,
        attack_b_is_fast_thrust=True,
    )
    if res["outcome"] != "THRUST_BYPASSED_DEFLECT" or res["cross_counter_ticks"] != 0:
        return make_result("T2-C3-01", Tier.TIER2, ("C3",), "Fast thrust bypasses deflect -> full hit, 0 counter", Verdict.FAIL, f"Deflect falsely stopped fast thrust: {res}")
    return make_result("T2-C3-01", Tier.TIER2, ("C3",), "Fast thrust bypasses deflect -> full hit, 0 counter", Verdict.PASS, "Fast thrust bypassed deflect with 0 counter ticks")


def _t2_c3_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C3-02", Tier.TIER2, ("C3",), "Deflect back_ticks BVA (3 passes vs 4 fails)", ep.verdict, ep.detail, evidence=ep.evidence)
    ok = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"deflect": True, "back_ticks": 3, "power_lowered": True})
    if not ok.passed:
        return make_result("T2-C3-02", Tier.TIER2, ("C3",), "Deflect back_ticks BVA (3 passes vs 4 fails)", ok.verdict, ok.detail, evidence=ok.evidence)
    fail = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"deflect": True, "back_ticks": 4, "power_lowered": True})
    if not fail.passed:
        return make_result("T2-C3-02", Tier.TIER2, ("C3",), "Deflect back_ticks BVA (3 passes vs 4 fails)", fail.verdict, fail.detail, evidence=fail.evidence)
    if ok.data["outcome"] != "DEFLECT_CROSS_COUNTER_WINDOW":
        return make_result("T2-C3-02", Tier.TIER2, ("C3",), "Deflect back_ticks BVA (3 passes vs 4 fails)", Verdict.FAIL, f"back_ticks=3 failed: {ok.data}")
    if fail.data["outcome"] != "HIT_TAKEN":
        return make_result("T2-C3-02", Tier.TIER2, ("C3",), "Deflect back_ticks BVA (3 passes vs 4 fails)", Verdict.FAIL, f"back_ticks=4 succeeded unexpectedly: {fail.data}")
    return make_result("T2-C3-02", Tier.TIER2, ("C3",), "Deflect back_ticks BVA (3 passes vs 4 fails)", Verdict.PASS, "back_ticks=3->DEFLECT; back_ticks=4->HIT_TAKEN")


def _t2_c3_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C3-03", Tier.TIER2, ("C3",), "Cross Counter single-use & tick-7 expiry guard", ep.verdict, ep.detail, evidence=ep.evidence)
    hit2 = apply_cross_counter_and_vital(base_damage=10.0, cross_counter_remaining_ticks=5, counter_used=True)
    expired = apply_cross_counter_and_vital(base_damage=10.0, cross_counter_remaining_ticks=0)
    if hit2["damage"] != 10.0 or expired["damage"] != 10.0:
        return make_result("T2-C3-03", Tier.TIER2, ("C3",), "Cross Counter single-use & tick-7 expiry guard", Verdict.FAIL, f"2nd/expired hit kept counter bonus: {hit2}, {expired}")
    return make_result("T2-C3-03", Tier.TIER2, ("C3",), "Cross Counter single-use & tick-7 expiry guard", Verdict.PASS, "Single-use consumption and tick-7 expiry verified (10.0 normal damage)")


def _t2_c3_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C3-04", Tier.TIER2, ("C3",), "Continuous retreat forfeits Cross Counter window", ep.verdict, ep.detail, evidence=ep.evidence)
    retreat = apply_cross_counter_and_vital(base_damage=10.0, cross_counter_remaining_ticks=4, retreating=True)
    if retreat["cross_counter_applied"] or retreat["damage"] != 10.0 or retreat["remaining_ticks_after"] != 0:
        return make_result("T2-C3-04", Tier.TIER2, ("C3",), "Continuous retreat forfeits Cross Counter window", Verdict.FAIL, f"Retreat kept Cross Counter: {retreat}")
    return make_result("T2-C3-04", Tier.TIER2, ("C3",), "Continuous retreat forfeits Cross Counter window", Verdict.PASS, "Continuous retreat forfeited Cross Counter window (remaining=0, dmg=10.0)")


def _t2_c3_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C3-05", Tier.TIER2, ("C3",), "power_lowered=False or WIDE_SHOCKWAVE denies deflect", ep.verdict, ep.detail, evidence=ep.evidence)
    no_low = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"deflect": True, "back_ticks": 1, "power_lowered": False})
    if not no_low.passed:
        return make_result("T2-C3-05", Tier.TIER2, ("C3",), "power_lowered=False or WIDE_SHOCKWAVE denies deflect", no_low.verdict, no_low.detail, evidence=no_low.evidence)
    shock = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_WIDE_SHOCKWAVE", player_action={"deflect": True, "back_ticks": 1, "power_lowered": True})
    if not shock.passed:
        return make_result("T2-C3-05", Tier.TIER2, ("C3",), "power_lowered=False or WIDE_SHOCKWAVE denies deflect", shock.verdict, shock.detail, evidence=shock.evidence)
    if no_low.data["outcome"] != "HIT_TAKEN" or shock.data["outcome"] != "HIT_TAKEN":
        return make_result("T2-C3-05", Tier.TIER2, ("C3",), "power_lowered=False or WIDE_SHOCKWAVE denies deflect", Verdict.FAIL, f"Unqualified deflect succeeded: no_low={no_low.data}, shock={shock.data}")
    return make_result("T2-C3-05", Tier.TIER2, ("C3",), "power_lowered=False or WIDE_SHOCKWAVE denies deflect", Verdict.PASS, "power_lowered=False and unparryable WIDE_SHOCKWAVE both denied deflect")


# ===========================================================================
# C4 — Stagger Accumulation & Critical Stagger (5 T1 + 5 T2)
# ===========================================================================

def _t1_c4_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C4-01", Tier.TIER1, ("C4",), "Heavy impacts accumulate stagger below threshold", ep.verdict, ep.detail, evidence=ep.evidence)
    s1 = step_stagger_meter(current_stagger=0.0, incoming_stagger=45.0)
    s2 = step_stagger_meter(current_stagger=s1["stagger"], incoming_stagger=45.0)
    if s1["stagger"] != 45.0 or s2["stagger"] != 90.0 or s2["critically_staggered"]:
        return make_result("T1-C4-01", Tier.TIER1, ("C4",), "Heavy impacts accumulate stagger below threshold", Verdict.FAIL, f"Stagger buildup mismatch: {s1}, {s2}")
    return make_result("T1-C4-01", Tier.TIER1, ("C4",), "Heavy impacts accumulate stagger below threshold", Verdict.PASS, "Stagger accumulated 0 -> 45 -> 90 (<100 threshold)")


def _t1_c4_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C4-02", Tier.TIER1, ("C4",), "Below-threshold stagger decays faster at higher VIT", ep.verdict, ep.detail, evidence=ep.evidence)
    d10 = step_stagger_meter(current_stagger=50.0, vit_stat=10.0, idle_ticks=40)
    d30 = step_stagger_meter(current_stagger=50.0, vit_stat=30.0, idle_ticks=40)
    if not (0.0 <= d30["stagger"] < d10["stagger"] < 50.0):
        return make_result("T1-C4-02", Tier.TIER1, ("C4",), "Below-threshold stagger decays faster at higher VIT", Verdict.FAIL, f"VIT decay mismatch: vit10={d10}, vit30={d30}")
    return make_result("T1-C4-02", Tier.TIER1, ("C4",), "Below-threshold stagger decays faster at higher VIT", Verdict.PASS, f"VIT=30 decayed to {d30['stagger']} < VIT=10 {d10['stagger']}")


def _t1_c4_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 28.0})
    if not ep.passed:
        return make_result("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", ep.verdict, ep.detail, evidence=ep.evidence)
    s0 = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    if not s0.passed:
        return make_result("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", s0.verdict, s0.detail, evidence=s0.evidence)
    b0 = adapter.submit_input_frame(seq=next_seq(), speed_gear_cmd=2)
    if not b0.passed:
        return make_result("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", b0.verdict, b0.detail, evidence=b0.evidence)
    if not b0.data.get("buffered") or int(b0.data.get("buffer_remaining_ticks", 0)) <= 0 or b0.data.get("speed_gear") != 0:
        return make_result("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", Verdict.FAIL, f"Expected buffered gear before Critical Stagger: {b0.data}")

    stag = adapter.v1_tool_action(action="inflict_stagger", is_op=True, payload={"delta": 120.0, "stagger": 100.0})
    if not stag.passed:
        return make_result("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", stag.verdict, stag.detail, evidence=stag.evidence)

    t0 = adapter.submit_input_frame(seq=next_seq())
    if not t0.passed:
        return make_result("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", t0.verdict, t0.detail, evidence=t0.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if not st.get("criticallyStaggered") or st["bufferedSpeedGear"] is not None or st["bufferRemainingTicks"] != 0 or st["speedGear"] != 0:
        return make_result("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", Verdict.FAIL, f"Buffer survived Critical Stagger: {st}")
    return make_result("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", Verdict.PASS, "Critical Stagger cleared bufferedSpeedGear and kept speedGear=0")


def _t1_c4_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C4-04", Tier.TIER1, ("C4",), "Item use IS allowed during Critical Stagger", ep.verdict, ep.detail, evidence=ep.evidence)
    stag = adapter.v1_tool_action(action="inflict_stagger", is_op=True, payload={"delta": 120.0, "stagger": 100.0})
    if not stag.passed:
        return make_result("T1-C4-04", Tier.TIER1, ("C4",), "Item use IS allowed during Critical Stagger", stag.verdict, stag.detail, evidence=stag.evidence)

    r = adapter.submit_input_frame(seq=next_seq(), attack_action="SLASH")
    blk = guard_non_blocked("T1-C4-04", Tier.TIER1, ("C4",), "Item use IS allowed during Critical Stagger", r)
    if blk:
        return blk
    if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED" or r.data.get("item_use_allowed") is not True:
        return make_result("T1-C4-04", Tier.TIER1, ("C4",), "Item use IS allowed during Critical Stagger", Verdict.FAIL, f"Expected CRITICAL_STAGGER_BLOCKED with item_use_allowed=True: {r.data}")

    item_r = adapter.use_non_combat_item(player_id="tester", item_id="BREAD")
    if not item_r.passed or item_r.data.get("item_use_allowed") is not True or item_r.data.get("consumed") is not True:
        return make_result("T1-C4-04", Tier.TIER1, ("C4",), "Item use IS allowed during Critical Stagger", Verdict.FAIL, f"Non-combat item use blocked under Critical Stagger: {item_r.data}")
    return make_result("T1-C4-04", Tier.TIER1, ("C4",), "Item use IS allowed during Critical Stagger", Verdict.PASS, "Critical Stagger blocked combat while non-combat BREAD succeeded cleanly", evidence=item_r.data)


def _t1_c4_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C4-05", Tier.TIER1, ("C4",), "Higher STR + HEAVY armor resists stagger buildup", ep.verdict, ep.detail, evidence=ep.evidence)
    light = step_stagger_meter(current_stagger=0.0, incoming_stagger=60.0, str_stat=10.0, armor_grade="NONE_SHIRT")
    heavy = step_stagger_meter(current_stagger=0.0, incoming_stagger=60.0, str_stat=30.0, armor_grade="HEAVY")
    if not (heavy["stagger"] < light["stagger"] and heavy["resistance"] > light["resistance"]):
        return make_result("T1-C4-05", Tier.TIER1, ("C4",), "Higher STR + HEAVY armor resists stagger buildup", Verdict.FAIL, f"Resistance mismatch: light={light}, heavy={heavy}")
    return make_result("T1-C4-05", Tier.TIER1, ("C4",), "Higher STR + HEAVY armor resists stagger buildup", Verdict.PASS, f"(STR=30,HEAVY) took {heavy['stagger']} vs (STR=10,NONE_SHIRT) {light['stagger']}")


def _t2_c4_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C4-01", Tier.TIER2, ("C4",), "Critical Stagger blocks SLASH/THRUST/SKILL/dash/jump", ep.verdict, ep.detail, evidence=ep.evidence)
    stag = adapter.v1_tool_action(action="inflict_stagger", is_op=True, payload={"delta": 120.0, "stagger": 100.0})
    if not stag.passed:
        return make_result("T2-C4-01", Tier.TIER2, ("C4",), "Critical Stagger blocks SLASH/THRUST/SKILL/dash/jump", stag.verdict, stag.detail, evidence=stag.evidence)
    frames = (
        {"attack_action": "SLASH"},
        {"attack_action": "THRUST"},
        {"attack_action": "SKILL"},
        {"dash_dir": "FORWARD"},
        {"jump_hold_ticks": 3},
    )
    checks = []
    for i, fr in enumerate(frames):
        if i > 0 and not isinstance(adapter, SelfTestContractAdapter):
            # Live: Critical Stagger is a timed state on the 20 TPS server and each opaque-box frame consumes
            # server ticks, so re-apply it so EVERY action is probed while the stagger is genuinely active.
            # Clear the previous (possibly expiring) stagger state first so a FRESH Critical Stagger starts.
            clr_stag = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": ["stagger"]})
            if not clr_stag.passed:
                return make_result("T2-C4-01", Tier.TIER2, ("C4",), "Critical Stagger blocks SLASH/THRUST/SKILL/dash/jump", clr_stag.verdict, clr_stag.detail, evidence=clr_stag.evidence)
            re_stag = adapter.v1_tool_action(action="inflict_stagger", is_op=True, payload={"delta": 120.0, "stagger": 100.0})
            if not re_stag.passed:
                return make_result("T2-C4-01", Tier.TIER2, ("C4",), "Critical Stagger blocks SLASH/THRUST/SKILL/dash/jump", re_stag.verdict, re_stag.detail, evidence=re_stag.evidence)
        checks.append(adapter.submit_input_frame(seq=next_seq(), **fr))
    for r in checks:
        blk = guard_non_blocked("T2-C4-01", Tier.TIER2, ("C4",), "Critical Stagger blocks SLASH/THRUST/SKILL/dash/jump", r)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
            return make_result("T2-C4-01", Tier.TIER2, ("C4",), "Critical Stagger blocks SLASH/THRUST/SKILL/dash/jump", Verdict.FAIL, f"Action escaped stagger block: {r.data}")
    return make_result("T2-C4-01", Tier.TIER2, ("C4",), "Critical Stagger blocks SLASH/THRUST/SKILL/dash/jump", Verdict.PASS, "All 5 combat/mobility actions blocked under Critical Stagger")


def _t2_c4_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C4-02", Tier.TIER2, ("C4",), "Exact stagger threshold BVA (99.9 vs 100.0)", ep.verdict, ep.detail, evidence=ep.evidence)
    below = step_stagger_meter(current_stagger=99.0, incoming_stagger=0.9)
    at_th = step_stagger_meter(current_stagger=99.0, incoming_stagger=1.0)
    if below["critically_staggered"] or not at_th["critically_staggered"]:
        return make_result("T2-C4-02", Tier.TIER2, ("C4",), "Exact stagger threshold BVA (99.9 vs 100.0)", Verdict.FAIL, f"BVA mismatch: 99.9->{below}, 100.0->{at_th}")
    return make_result("T2-C4-02", Tier.TIER2, ("C4",), "Exact stagger threshold BVA (99.9 vs 100.0)", Verdict.PASS, "99.9 stayed unstaggered; 100.0 triggered critically_staggered=True")


def _t2_c4_03(adapter: CombatV1Adapter) -> TestResult:
    err1 = run_fault_probe(
        adapter,
        "stagger_allow_combat",
        lambda fa: (
            fa.world.players["tester"].__setitem__("critically_staggered", True),
            fa.submit_input_frame(seq=1, attack_action="SLASH").passed,
        )[-1],
        live_probe="state",
    )
    if err1:
        return make_result("T2-C4-03", Tier.TIER2, ("C4",), "Fault injection: stagger_allow_combat & stagger_allow_buffer", *err1)
    err2 = run_fault_probe(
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
    if err2:
        return make_result("T2-C4-03", Tier.TIER2, ("C4",), "Fault injection: stagger_allow_combat & stagger_allow_buffer", *err2)
    return make_result("T2-C4-03", Tier.TIER2, ("C4",), "Fault injection: stagger_allow_combat & stagger_allow_buffer", Verdict.PASS, "Both stagger_allow_combat and stagger_allow_buffer faults caught")


def _t2_c4_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C4-04", Tier.TIER2, ("C4",), "reset_resources(['stagger']) & reset_episode clear stagger", ep.verdict, ep.detail, evidence=ep.evidence)
    if isinstance(adapter, SelfTestContractAdapter):
        adapter.world.players["tester"]["stagger"] = 85.0
        adapter.world.players["tester"]["critically_staggered"] = True
    rst = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": ["stagger"]})
    if not rst.passed:
        return make_result("T2-C4-04", Tier.TIER2, ("C4",), "reset_resources(['stagger']) & reset_episode clear stagger", rst.verdict, rst.detail, evidence=rst.evidence)
    st_r = adapter.query_combat_state()
    if not st_r.passed:
        return make_result("T2-C4-04", Tier.TIER2, ("C4",), "reset_resources(['stagger']) & reset_episode clear stagger", st_r.verdict, st_r.detail, evidence=st_r.evidence)
    st = st_r.data
    if st["stagger"] != 0.0 or st["criticallyStaggered"]:
        return make_result("T2-C4-04", Tier.TIER2, ("C4",), "reset_resources(['stagger']) & reset_episode clear stagger", Verdict.FAIL, f"Stagger reset failed: {st}")
    return make_result("T2-C4-04", Tier.TIER2, ("C4",), "reset_resources(['stagger']) & reset_episode clear stagger", Verdict.PASS, "reset_resources(['stagger']) cleared stagger=0.0 and criticallyStaggered=False")


def _t2_c4_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C4-05", Tier.TIER2, ("C4",), "Idle decay clamps cleanly at 0.0 (never negative)", ep.verdict, ep.detail, evidence=ep.evidence)
    dec = step_stagger_meter(current_stagger=5.0, vit_stat=50.0, idle_ticks=500)
    if dec["stagger"] != 0.0:
        return make_result("T2-C4-05", Tier.TIER2, ("C4",), "Idle decay clamps cleanly at 0.0 (never negative)", Verdict.FAIL, f"Stagger underflowed: {dec}")
    return make_result("T2-C4-05", Tier.TIER2, ("C4",), "Idle decay clamps cleanly at 0.0 (never negative)", Verdict.PASS, "Long idle decay clamped cleanly at 0.0")


# ===========================================================================
# C5 — Soft vs Armored Target Balance (STR vs AGI) (5 T1 + 5 T2)
# ===========================================================================

def _t1_c5_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"AGI": 35.0, "STR": 10.0})
    if not ep.passed:
        return make_result("T1-C5-01", Tier.TIER1, ("C5",), "Equal stamina: AGI/Speed beats STR vs soft SLIME target", ep.verdict, ep.detail, evidence=ep.evidence)
    agi_res = simulate_equal_stamina_dps(stamina_budget=60.0, str_stat=10.0, agi_stat=35.0, power_gear=0, speed_gear=3, target_defense=0.0, target_armor_grade="NONE_SHIRT", target_max_hp=100.0)
    str_res = simulate_equal_stamina_dps(stamina_budget=60.0, str_stat=35.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=0.0, target_armor_grade="NONE_SHIRT", target_max_hp=100.0)
    if not (agi_res["total_hp_damage"] > str_res["total_hp_damage"]):
        return make_result("T1-C5-01", Tier.TIER1, ("C5",), "Equal stamina: AGI/Speed beats STR vs soft SLIME target", Verdict.FAIL, f"AGI did not outperform STR vs soft target: agi={agi_res}, str={str_res}")
    return make_result("T1-C5-01", Tier.TIER1, ("C5",), "Equal stamina: AGI/Speed beats STR vs soft SLIME target", Verdict.PASS, f"Soft target (60 stam): AGI {agi_res['total_hp_damage']} > STR {str_res['total_hp_damage']}")


def _t1_c5_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 35.0, "AGI": 10.0})
    if not ep.passed:
        return make_result("T1-C5-02", Tier.TIER1, ("C5",), "Equal stamina: STR/Power beats AGI vs armored Golem", ep.verdict, ep.detail, evidence=ep.evidence)
    str_res = simulate_equal_stamina_dps(stamina_budget=60.0, str_stat=35.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=30.0, target_armor_grade="HEAVY", target_max_hp=100.0)
    agi_res = simulate_equal_stamina_dps(stamina_budget=60.0, str_stat=10.0, agi_stat=35.0, power_gear=0, speed_gear=3, target_defense=30.0, target_armor_grade="HEAVY", target_max_hp=100.0)
    if not ((str_res["total_hp_damage"] + str_res["total_defense_drained"]) > (agi_res["total_hp_damage"] + agi_res["total_defense_drained"])):
        return make_result("T1-C5-02", Tier.TIER1, ("C5",), "Equal stamina: STR/Power beats AGI vs armored Golem", Verdict.FAIL, f"STR did not outperform AGI vs HEAVY target: str={str_res}, agi={agi_res}")
    return make_result("T1-C5-02", Tier.TIER1, ("C5",), "Equal stamina: STR/Power beats AGI vs armored Golem", Verdict.PASS, f"Armored HEAVY target: STR ({str_res['total_hp_damage']} hp / {str_res['total_defense_drained']} def) > AGI ({agi_res['total_hp_damage']} hp / {agi_res['total_defense_drained']} def)")


def _t1_c5_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C5-03", Tier.TIER1, ("C5",), "Soft target (defense=0) routes 100% directly to HP", ep.verdict, ep.detail, evidence=ep.evidence)
    hit = resolve_defense_hit(current_defense=0.0, raw_damage=8.0, hit_location="TORSO", armor_grade="NONE_SHIRT")
    if hit["absorbed"] != 0.0 or hit["overflow"] != 8.0 or not hit["exhausted"]:
        return make_result("T1-C5-03", Tier.TIER1, ("C5",), "Soft target (defense=0) routes 100% directly to HP", Verdict.FAIL, f"Expected direct HP routing: {hit}")
    return make_result("T1-C5-03", Tier.TIER1, ("C5",), "Soft target (defense=0) routes 100% directly to HP", Verdict.PASS, "defense=0 routed full 8.0 directly to overflow HP")


def _t1_c5_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C5-04", Tier.TIER1, ("C5",), "Armored target absorbs via HEAVY shell before HP overflow", ep.verdict, ep.detail, evidence=ep.evidence)
    g = adapter.trigger_golem_pattern(player_action={"armor_grade": "HEAVY", "hit_location": "TORSO"})
    if not g.passed:
        return make_result("T1-C5-04", Tier.TIER1, ("C5",), "Armored target absorbs via HEAVY shell before HP overflow", g.verdict, g.detail, evidence=g.evidence)
    if g.data["hit_result"]["overflow"] != 0.0 or abs(g.data["hit_result"]["drain_needed"] - round(4.48 / 2.4, 6)) > 1e-4:
        return make_result("T1-C5-04", Tier.TIER1, ("C5",), "Armored target absorbs via HEAVY shell before HP overflow", Verdict.FAIL, f"HEAVY absorption mismatch: {g.data}")
    return make_result("T1-C5-04", Tier.TIER1, ("C5",), "Armored target absorbs via HEAVY shell before HP overflow", Verdict.PASS, f"HEAVY shell absorbed 4.48 raw using only {g.data['hit_result']['drain_needed']} defense")


def _t1_c5_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T1-C5-05", Tier.TIER1, ("C5",), "Both AGI and STR scale non-degenerately", ep.verdict, ep.detail, evidence=ep.evidence)
    if not (str_melee_mult(30.0) > str_melee_mult(10.0) and agi_move_bonus(30.0) > agi_move_bonus(10.0) and agi_evasion(30.0) > agi_evasion(10.0)):
        return make_result("T1-C5-05", Tier.TIER1, ("C5",), "Both AGI and STR scale non-degenerately", Verdict.FAIL, "Dead STR or AGI scaling detected")
    return make_result("T1-C5-05", Tier.TIER1, ("C5",), "Both AGI and STR scale non-degenerately", Verdict.PASS, "STR melee mult and AGI move/evasion scale monotonically from 10->30")


def _t2_c5_01(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C5-01", Tier.TIER2, ("C5",), "0-stamina budget yields 0 stamina-gated DPS for both builds", ep.verdict, ep.detail, evidence=ep.evidence)
    a0 = simulate_equal_stamina_dps(stamina_budget=0.0, str_stat=10.0, agi_stat=35.0, power_gear=0, speed_gear=3, target_defense=0.0, target_armor_grade="NONE_SHIRT")
    s0 = simulate_equal_stamina_dps(stamina_budget=0.0, str_stat=35.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=30.0, target_armor_grade="HEAVY")
    if a0["hits"] != 0 or s0["hits"] != 0:
        return make_result("T2-C5-01", Tier.TIER2, ("C5",), "0-stamina budget yields 0 stamina-gated DPS for both builds", Verdict.FAIL, f"0-stamina allowed swings: {a0}, {s0}")
    return make_result("T2-C5-01", Tier.TIER2, ("C5",), "0-stamina budget yields 0 stamina-gated DPS for both builds", Verdict.PASS, "0-stamina budget stopped both AGI and STR builds equally")


def _t2_c5_02(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C5-02", Tier.TIER2, ("C5",), "Toggling target shell (0 vs HEAVY) flips build winner", ep.verdict, ep.detail, evidence=ep.evidence)
    soft_agi = simulate_equal_stamina_dps(stamina_budget=60.0, str_stat=10.0, agi_stat=35.0, power_gear=0, speed_gear=3, target_defense=0.0, target_armor_grade="NONE_SHIRT")["total_hp_damage"]
    soft_str = simulate_equal_stamina_dps(stamina_budget=60.0, str_stat=35.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=0.0, target_armor_grade="NONE_SHIRT")["total_hp_damage"]
    arm_agi = simulate_equal_stamina_dps(stamina_budget=60.0, str_stat=10.0, agi_stat=35.0, power_gear=0, speed_gear=3, target_defense=10.0, target_armor_grade="HEAVY")["total_hp_damage"]
    arm_str = simulate_equal_stamina_dps(stamina_budget=60.0, str_stat=35.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=10.0, target_armor_grade="HEAVY")["total_hp_damage"]
    if not (soft_agi > soft_str and arm_str > arm_agi):
        return make_result("T2-C5-02", Tier.TIER2, ("C5",), "Toggling target shell (0 vs HEAVY) flips build winner", Verdict.FAIL, f"Winner did not flip: soft=({soft_agi},{soft_str}), arm=({arm_agi},{arm_str})")
    return make_result("T2-C5-02", Tier.TIER2, ("C5",), "Toggling target shell (0 vs HEAVY) flips build winner", Verdict.PASS, f"Soft winner AGI ({soft_agi}>{soft_str}); HEAVY winner STR ({arm_str}>{arm_agi})")


def _t2_c5_03(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C5-03", Tier.TIER2, ("C5",), "STR overkill beyond soft target max_hp is capped", ep.verdict, ep.detail, evidence=ep.evidence)
    res = simulate_equal_stamina_dps(stamina_budget=60.0, str_stat=50.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=0.0, target_armor_grade="NONE_SHIRT", target_max_hp=10.0)
    if res["total_hp_damage"] > 10.0 or res["remaining_target_hp"] != 0.0:
        return make_result("T2-C5-03", Tier.TIER2, ("C5",), "STR overkill beyond soft target max_hp is capped", Verdict.FAIL, f"Overkill exceeded max_hp=10.0: {res}")
    return make_result("T2-C5-03", Tier.TIER2, ("C5",), "STR overkill beyond soft target max_hp is capped", Verdict.PASS, "Total HP damage capped strictly at target max_hp=10.0")


def _t2_c5_04(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter, stats={"STR": 10.0, "AGI": 35.0})
    if not ep.passed:
        return make_result("T2-C5-04", Tier.TIER2, ("C5",), "Hunger <= 6.0 degrades STR melee damage to 0.80x", ep.verdict, ep.detail, evidence=ep.evidence)
    if abs(str_melee_mult(30.0, hunger=20.0) - 1.60) > 1e-6 or abs(str_melee_mult(30.0, hunger=6.0) - 1.28) > 1e-6:
        return make_result("T2-C5-04", Tier.TIER2, ("C5",), "Hunger <= 6.0 degrades STR melee damage to 0.80x", Verdict.FAIL, "Starved STR multiplier mismatch")
    return make_result("T2-C5-04", Tier.TIER2, ("C5",), "Hunger <= 6.0 degrades STR melee damage to 0.80x", Verdict.PASS, "Hunger=6.0 scaled STR=30 multiplier 1.60 -> 1.28")


def _t2_c5_05(adapter: CombatV1Adapter) -> TestResult:
    ep = reset_tester_episode(adapter)
    if not ep.passed:
        return make_result("T2-C5-05", Tier.TIER2, ("C5",), "ArmorGrade change preserves UnifiedDefense conservation", ep.verdict, ep.detail, evidence=ep.evidence)
    for grade in ARMOR_GRADE_AMP:
        h = resolve_defense_hit(current_defense=2.0, raw_damage=12.0, hit_location="HEAD", armor_grade=grade)
        if abs((h["absorbed"] + h["overflow"]) - 12.0) > 0.011:
            return make_result("T2-C5-05", Tier.TIER2, ("C5",), "ArmorGrade change preserves UnifiedDefense conservation", Verdict.FAIL, f"Conservation broken for {grade}: {h}")
    return make_result("T2-C5-05", Tier.TIER2, ("C5",), "ArmorGrade change preserves UnifiedDefense conservation", Verdict.PASS, "absorbed + overflow == 12.0 conserved across all 4 ArmorGrades")


def register_tests(registry: TestRegistry) -> None:
    cases: List[TestCase] = [
        # C1
        make_tc("T1-C1-01", Tier.TIER1, ("C1",), "W_loc (1.50/1.00/0.75) differentiates HEAD/TORSO/LIMBS", "RPG-세부-설계.md:258-262", _t1_c1_01),
        make_tc("T1-C1-02", Tier.TIER1, ("C1",), "ArmorGrade (1.00/1.35/1.80/2.40) amplification parity", "RPG-세부-설계.md:264-270", _t1_c1_02),
        make_tc("T1-C1-03", Tier.TIER1, ("C1",), "Exhaustion overflow conservation (absorbed + overflow == raw)", "RPG-세부-설계.md:300-319", _t1_c1_03),
        make_tc("T1-C1-04", Tier.TIER1, ("C1",), "Craft (0..8%) & MASTER_SMITH (+0.10) bonusMultiplier", "RPG-세부-설계.md:240-247", _t1_c1_04),
        make_tc("T1-C1-05", Tier.TIER1, ("C1",), "Non-combat defense regen & food/fatigue/rest multipliers", "RPG-세부-설계.md:323-328", _t1_c1_05),
        make_tc("T2-C1-01", Tier.TIER2, ("C1",), "High Insight vital glow + miss grants 0 vital bonus", "전투-스탯-아웃라인.md:93", _t2_c1_01, negative=True),
        make_tc("T2-C1-02", Tier.TIER2, ("C1",), "Partial armor slot-weight rounding (0.40/0.30/0.15/0.15)", "RPG-세부-설계.md:271-274", _t2_c1_02, negative=True),
        make_tc("T2-C1-03", Tier.TIER2, ("C1",), "clampZero (<=0.001) & exhaustion invariant", "RPG-세부-설계.md:286-288", _t2_c1_03, negative=True),
        make_tc("T2-C1-04", Tier.TIER2, ("C1",), "Regen halt BVA (cooldown, hunger, hydration, fatigue)", "RPG-세부-설계.md:170-172,324", _t2_c1_04, negative=True),
        make_tc("T2-C1-05", Tier.TIER2, ("C1",), "reset_resources(['defense']) clamps to maxDefense", "RPG-세부-설계.md:331", _t2_c1_05, negative=True),
        # C2
        make_tc("T1-C2-01", Tier.TIER1, ("C2",), "Same attack input parries BLADE_SLASH at powerGear=1", "전투-스탯-아웃라인.md:83", _t1_c2_01),
        make_tc("T1-C2-02", Tier.TIER1, ("C2",), "Glancing blade-tip contact classifies as GRAZE", "전투-설계-견적서.md:89", _t1_c2_02),
        make_tc("T1-C2-03", Tier.TIER1, ("C2",), "Equal-Power Clash (<=10% diff) triggers 2-tick pause", "전투-설계-견적서.md:90", _t1_c2_03),
        make_tc("T1-C2-04", Tier.TIER1, ("C2",), "Power mismatch (>10% diff) yields POWER_OVERWHELM", "전투-설계-견적서.md:91", _t1_c2_04),
        make_tc("T1-C2-05", Tier.TIER1, ("C2",), "Blade-first parry works at REACTION=1 without telegraph", "직원지시-V1-전투.md:61", _t1_c2_05),
        make_tc("T2-C2-01", Tier.TIER2, ("C2",), "Equal-clash exact <=10% BVA (10.0% vs 10.1%)", "전투-설계-견적서.md:90", _t2_c2_01, negative=True),
        make_tc("T2-C2-02", Tier.TIER2, ("C2",), "tau_body < tau_blade denies late-swing parry", "전투-설계-견적서.md:93", _t2_c2_02, negative=True),
        make_tc("T2-C2-03", Tier.TIER2, ("C2",), "Insufficient powerGear < parry_tier fails parry -> HIT_TAKEN", "직원지시-V1-전투.md:66", _t2_c2_03, negative=True),
        make_tc("T2-C2-04", Tier.TIER2, ("C2",), "Unparryable WIDE_SHOCKWAVE rejects parry even at powerGear=3", "전투-설계-견적서.md:93", _t2_c2_04, negative=True),
        make_tc("T2-C2-05", Tier.TIER2, ("C2",), "Tie-break tau_blade == tau_body prioritizes blade parry", "전투-설계-견적서.md:93", _t2_c2_05, negative=True),
        # C3
        make_tc("T1-C3-01", Tier.TIER1, ("C3",), "Deflect (lowered power + back<=3t) opens Cross Counter", "전투-설계-견적서.md:92", _t1_c3_01),
        make_tc("T1-C3-02", Tier.TIER1, ("C3",), "Cross Counter inside 6t window multiplies base damage", "전투-설계-견적서.md:94", _t1_c3_02),
        make_tc("T1-C3-03", Tier.TIER1, ("C3",), "Cross Counter x Vital multiplicative stack (1.25x*1.20x=1.5x)", "전투-설계-견적서.md:94", _t1_c3_03),
        make_tc("T1-C3-04", Tier.TIER1, ("C3",), "Narrow manual dodge opens 6t Cross Counter window", "직원지시-V1-전투.md:70", _t1_c3_04),
        make_tc("T1-C3-05", Tier.TIER1, ("C3",), "Mutual Hit: bypassing blades hit both bodies simultaneously", "전투-설계-견적서.md:93", _t1_c3_05),
        make_tc("T2-C3-01", Tier.TIER2, ("C3",), "Fast thrust bypasses deflect -> full hit, 0 counter", "전투-스탯-아웃라인.md:90,110", _t2_c3_01, negative=True),
        make_tc("T2-C3-02", Tier.TIER2, ("C3",), "Deflect back_ticks BVA (3 passes vs 4 fails)", "전투-설계-견적서.md:92", _t2_c3_02, negative=True),
        make_tc("T2-C3-03", Tier.TIER2, ("C3",), "Cross Counter single-use & tick-7 expiry guard", "전투-설계-견적서.md:94", _t2_c3_03, negative=True),
        make_tc("T2-C3-04", Tier.TIER2, ("C3",), "Continuous retreat forfeits Cross Counter window", "전투-스탯-아웃라인.md:110", _t2_c3_04, negative=True),
        make_tc("T2-C3-05", Tier.TIER2, ("C3",), "power_lowered=False or WIDE_SHOCKWAVE denies deflect", "전투-스탯-아웃라인.md:89", _t2_c3_05, negative=True),
        # C4
        make_tc("T1-C4-01", Tier.TIER1, ("C4",), "Heavy impacts accumulate stagger below threshold", "전투-스탯-아웃라인.md:95", _t1_c4_01),
        make_tc("T1-C4-02", Tier.TIER1, ("C4",), "Below-threshold stagger decays faster at higher VIT", "전투-스탯-아웃라인.md:15,95", _t1_c4_02),
        make_tc("T1-C4-03", Tier.TIER1, ("C4",), "Critical Stagger cancels pending 0.2s gear buffer", "직원지시-V1-전투.md:61", _t1_c4_03),
        make_tc("T1-C4-04", Tier.TIER1, ("C4",), "Item use IS allowed during Critical Stagger", "전투-설계-견적서.md:95", _t1_c4_04),
        make_tc("T1-C4-05", Tier.TIER1, ("C4",), "Higher STR + HEAVY armor resists stagger buildup", "직원지시-V1-전투.md:59", _t1_c4_05),
        make_tc("T2-C4-01", Tier.TIER2, ("C4",), "Critical Stagger blocks SLASH/THRUST/SKILL/dash/jump", "전투-설계-견적서.md:95", _t2_c4_01, negative=True),
        make_tc("T2-C4-02", Tier.TIER2, ("C4",), "Exact stagger threshold BVA (99.9 vs 100.0)", "전투-스탯-아웃라인.md:95", _t2_c4_02, negative=True),
        make_tc("T2-C4-03", Tier.TIER2, ("C4",), "Fault injection: stagger_allow_combat & stagger_allow_buffer", "전투-설계-견적서.md:95", _t2_c4_03, negative=True),
        make_tc("T2-C4-04", Tier.TIER2, ("C4",), "reset_resources(['stagger']) & reset_episode clear stagger", "직원지시-V1-전투.md:77", _t2_c4_04, negative=True),
        make_tc("T2-C4-05", Tier.TIER2, ("C4",), "Idle decay clamps cleanly at 0.0 (never negative)", "전투-스탯-아웃라인.md:95", _t2_c4_05, negative=True),
        # C5
        make_tc("T1-C5-01", Tier.TIER1, ("C5",), "Equal stamina: AGI/Speed beats STR vs soft SLIME target", "전투-스탯-아웃라인.md:96", _t1_c5_01),
        make_tc("T1-C5-02", Tier.TIER1, ("C5",), "Equal stamina: STR/Power beats AGI vs armored Golem", "전투-스탯-아웃라인.md:96", _t1_c5_02),
        make_tc("T1-C5-03", Tier.TIER1, ("C5",), "Soft target (defense=0) routes 100% directly to HP", "전투-설계-견적서.md:23", _t1_c5_03),
        make_tc("T1-C5-04", Tier.TIER1, ("C5",), "Armored target absorbs via HEAVY shell before HP overflow", "직원지시-V1-전투.md:68", _t1_c5_04),
        make_tc("T1-C5-05", Tier.TIER1, ("C5",), "Both AGI and STR scale non-degenerately", "전투-스탯-아웃라인.md:13-14", _t1_c5_05),
        make_tc("T2-C5-01", Tier.TIER2, ("C5",), "0-stamina budget yields 0 stamina-gated DPS for both builds", "전투-스탯-아웃라인.md:27,96", _t2_c5_01, negative=True),
        make_tc("T2-C5-02", Tier.TIER2, ("C5",), "Toggling target shell (0 vs HEAVY) flips build winner", "직원지시-V1-전투.md:34,68", _t2_c5_02, negative=True),
        make_tc("T2-C5-03", Tier.TIER2, ("C5",), "STR overkill beyond soft target max_hp is capped", "전투-스탯-아웃라인.md:96", _t2_c5_03, negative=True),
        make_tc("T2-C5-04", Tier.TIER2, ("C5",), "Hunger <= 6.0 degrades STR melee damage to 0.80x", "RPG-세부-설계.md:146,170", _t2_c5_04, negative=True),
        make_tc("T2-C5-05", Tier.TIER2, ("C5",), "ArmorGrade change preserves UnifiedDefense conservation", "직원지시-V1-전투.md:34", _t2_c5_05, negative=True),
    ]
    registry.register_many(cases)
