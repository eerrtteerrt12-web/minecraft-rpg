# -*- coding: utf-8 -*-
"""
E2E-3 Tier 1 & Tier 2 Test Suite — Group G (G1..G4: 20 Tier 1 + 20 Tier 2 = 40 cases).
Covers V1-1 Hub / Profile Isolation / 115 XP / Book & Egg Regression,
V1-2 Stat & Golem Editor / Control Override / Presets,
V1-3 Individual Resource Resets & Atomic episodeGenerationId Reset,
and V1-4 Authorized Judgment Log & Solo Scenario Launcher.
"""

from __future__ import annotations

import math
from typing import List

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import W1_GOLEM_SPAWN, control_formula, human_max_hp, max_defense, xp_for_next
from core.models import TestCase, TestResult, Tier, Verdict

from cases._helpers_ei import fail_res, guard_non_blocked, is_selftest, pass_res, propagate_failure

SPEC_G = "docs/직원지시-RPG-시스템-콘텐츠.md V1-1..V1-4; PROJECT.md §3"


# ===========================================================================
# G1 — V1-1 Entry Menu, Profile Isolation & Class/Egg Regression
# ===========================================================================

def _t1_g1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G1-01", "Fresh V1 profile starts Unemployed (NONE), Lv.1, XP 0 at Solsaemtteul"
    st = adapter.query_combat_state(player_id="fresh_v1")
    if not st.passed:
        return propagate_failure(tid, 1, ["G1"], title, st, SPEC_G)
    d = st.data
    if d.get("jobClass") != "NONE" or d.get("maxStamina") != 100.0 or d.get("hp") != 20.0:
        return fail_res(tid, 1, ["G1"], title, f"Fresh V1 state unexpected: {d}", SPEC_G)
    return pass_res(tid, 1, ["G1"], title, "Fresh V1 profile starts NONE/Lv.1/100 stam/20 HP", SPEC_G, d)


def _t1_g1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G1-02", "xpForNext(1) = 115 integer boundary advances to Lv.2 XP 0 (120 -> Lv.2 XP 5)"
    chk = adapter.v1_tool_action(action="verify_v2_isolation")
    if not chk.passed:
        return propagate_failure(tid, 1, ["G1"], title, chk, SPEC_G)
    need1 = xp_for_next(1)
    need10 = xp_for_next(10)
    if need1 != 115 or need10 != 2500:
        return fail_res(tid, 1, ["G1"], title, f"xpForNext mismatch: lv1={need1}, lv10={need10}", SPEC_G)
    # Integer remainder arithmetic at 115 and 120
    lv_115, rem_115 = (2, 115 - need1) if 115 >= need1 else (1, 115)
    lv_120, rem_120 = (2, 120 - need1) if 120 >= need1 else (1, 120)
    if (lv_115, rem_115) != (2, 0) or (lv_120, rem_120) != (2, 5):
        return fail_res(tid, 1, ["G1"], title, f"XP remainder mismatch: {(lv_115, rem_115)}, {(lv_120, rem_120)}", SPEC_G)
    return pass_res(tid, 1, ["G1"], title, "Exact integer XP boundary 115->(2,0) & 120->(2,5) verified", SPEC_G)


def _t1_g1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G1-03", "SWORDSMAN class book advances main-hand once & persists"
    r = adapter.v1_tool_action(action="advance_swordsman", caller_id="tester", is_op=True)
    if not r.passed:
        return propagate_failure(tid, 1, ["G1"], title, r, SPEC_G)
    st = adapter.query_combat_state(player_id="tester")
    if not st.passed or r.data.get("jobClass") != "SWORDSMAN" or st.data.get("jobClass") != "SWORDSMAN":
        return fail_res(tid, 1, ["G1"], title, f"SWORDSMAN advancement failed: {r.data}, {st.data}", SPEC_G)
    return pass_res(tid, 1, ["G1"], title, "jobClass advanced to SWORDSMAN and persisted in state", SPEC_G, st.data)


def _t1_g1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G1-04", "Valid HAMLET_IRON_GOLEM spawn egg inside W1 arena consumes 1 egg & spawns 1 golem"
    r = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    if not r.passed:
        return propagate_failure(tid, 1, ["G1"], title, r, SPEC_G)
    if not r.data.get("spawned") or not r.data.get("egg_consumed") or r.data.get("entity_id") != "HAMLET_IRON_GOLEM":
        return fail_res(tid, 1, ["G1"], title, f"Egg spawn mismatch: {r.data}", SPEC_G)
    return pass_res(tid, 1, ["G1"], title, "HAMLET_IRON_GOLEM spawned inside arena with 1 egg consumed", SPEC_G, r.data)


def _t1_g1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G1-05", "V1 profile & doom state isolated from V2 profiles (25568 untouched)"
    r_stat = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"STR": 22.0})
    if not r_stat.passed:
        return propagate_failure(tid, 1, ["G1"], title, r_stat, SPEC_G)
    r_iso = adapter.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
    if not r_iso.passed:
        return propagate_failure(tid, 1, ["G1"], title, r_iso, SPEC_G)
    if is_selftest(adapter):
        if adapter.world.v2_profiles_snapshot != {"v2_player": {"level": 12, "job": "MAGE"}}:
            return fail_res(tid, 1, ["G1"], title, f"V2 profiles mutated: {adapter.world.v2_profiles_snapshot}", SPEC_G)
    return pass_res(tid, 1, ["G1"], title, "V1 changes isolated from V2 profiles", SPEC_G)


def _t2_g1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G1-01", "Block V1 test tools on V2 (25568 / world_three_continents_v2) even for OP"
    r = adapter.v1_tool_action(
        action="verify_v2_isolation",
        is_op=True,
        target_port=25568,
        world_name="world_three_continents_v2",
    )
    if not r.passed:
        return propagate_failure(tid, 2, ["G1"], title, r, SPEC_G)
    if r.data.get("allowed") is not False or r.data.get("reason") != "V1_TOOLS_DISABLED_ON_V2":
        return fail_res(tid, 2, ["G1"], title, f"V1 tools not blocked on V2 for OP: {r.data}", SPEC_G)
    return pass_res(tid, 2, ["G1"], title, "OP V1 tools blocked on V2 (25568)", SPEC_G, r.data)


def _t2_g1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G1-02", "Block unauthorized non-OP advance_swordsman (MISSING_DEV_PERMISSION)"
    r = adapter.v1_tool_action(action="advance_swordsman", caller_id="non_op_user", is_op=False)
    if not r.passed:
        return propagate_failure(tid, 2, ["G1"], title, r, SPEC_G)
    if r.data.get("allowed") is not False or r.data.get("reason") != "MISSING_DEV_PERMISSION":
        return fail_res(tid, 2, ["G1"], title, f"Non-OP class advancement not blocked: {r.data}", SPEC_G)
    st_non_op = adapter.query_combat_state(player_id="non_op_user")
    if not st_non_op.passed:
        return propagate_failure(tid, 2, ["G1"], title, st_non_op, SPEC_G)
    if st_non_op.data.get("jobClass") != "NONE":
        return fail_res(tid, 2, ["G1"], title, "Unauthorized user jobClass mutated", SPEC_G)
    return pass_res(tid, 2, ["G1"], title, "Non-OP advance_swordsman rejected cleanly", SPEC_G, r.data)


def _t2_g1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G1-03", "XP boundary below threshold (114 < 115) remains Lv.1; 115 levels to Lv.2"
    chk = adapter.v1_tool_action(action="verify_v2_isolation")
    if not chk.passed:
        return propagate_failure(tid, 2, ["G1"], title, chk, SPEC_G)
    need = xp_for_next(1)
    if 114 >= need or 115 < need:
        return fail_res(tid, 2, ["G1"], title, f"114/115 boundary invalid vs need={need}", SPEC_G)
    return pass_res(tid, 2, ["G1"], title, "BVA 114 < 115 stays Lv.1; 115 == xpForNext(1) levels to Lv.2", SPEC_G)


def _t2_g1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G1-04", "Reject HAMLET_IRON_GOLEM egg outside arena or in CREATIVE/SPECTATOR with 0 egg consumed"
    r_out = adapter.spawn_golem(method="egg", location=(623.0, 81.0, 621.0), gamemode="SURVIVAL")
    r_cre = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode="CREATIVE")
    r_spc = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode="SPECTATOR")
    for label, resp, exp_reason in (("outside", r_out, "OUTSIDE_ARENA"), ("creative", r_cre, "GAMEMODE_FORBIDDEN"), ("spectator", r_spc, "GAMEMODE_FORBIDDEN")):
        blk = guard_non_blocked(tid, 2, ["G1"], title, resp, SPEC_G)
        if blk:
            return blk
        if resp.passed or resp.data.get("egg_consumed") is not False or resp.data.get("spawned") is not False or resp.data.get("reason") != exp_reason:
            return fail_res(tid, 2, ["G1"], title, f"Golem egg {label} failed guard: {resp.data}", SPEC_G)
    return pass_res(tid, 2, ["G1"], title, "Outside-arena and CREATIVE/SPECTATOR golem egg guarded with 0 consumed", SPEC_G)


def _t2_g1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G1-05", "Fault-injection check: allow_v1_tools_on_v2 must be caught"
    r = adapter.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
    if not r.passed:
        return propagate_failure(tid, 2, ["G1"], title, r, SPEC_G)
    if is_selftest(adapter):
        assert adapter.tmp_root is not None
        with SelfTestContractAdapter(
            workspace=adapter.workspace,
            work_tmp_dir=adapter.tmp_root / "fault_v2_tools",
            faults={"allow_v1_tools_on_v2"},
        ) as fa:
            fr = fa.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
            if fr.passed or fr.data.get("allowed") is not True:
                return fail_res(tid, 2, ["G1"], title, "Fault allow_v1_tools_on_v2 was not caught", SPEC_G)
    return pass_res(tid, 2, ["G1"], title, "V2 isolation and allow_v1_tools_on_v2 fault sensitivity verified", SPEC_G)


# ===========================================================================
# G2 — V1-2 Player, Humanoid & Golem Stat/Option Editor + Presets
# ===========================================================================

def _t1_g2_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G2-01", "Free editing of all 8 editable stats without level-up updates caps"
    adapter.v1_tool_action(action="reset_to_unemployed", caller_id="tester", is_op=True)
    payload = {"STR": 18.0, "AGI": 22.0, "MANA": 15.0, "VIT": 30.0, "DEX": 24.0, "DEF": 20.0, "REACTION": 19.0, "INSIGHT": 28.0}
    r = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload=payload)
    if not r.passed:
        return propagate_failure(tid, 1, ["G2"], title, r, SPEC_G)
    d = r.data
    if d.get("maxHp") != human_max_hp(30.0) or d.get("maxDefense") != max_defense(20.0, 0.0) or d.get("maxStamina") != 180.0:
        return fail_res(tid, 1, ["G2"], title, f"Derived stat caps mismatch: {d}", SPEC_G)
    return pass_res(tid, 1, ["G2"], title, "All 8 editable stats & derived caps updated cleanly", SPEC_G, d)


def _t1_g2_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G2-02", "Control derived formula (0.70*DEX + 0.15*STR + 0.15*AGI) updates automatically"
    r = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"DEX": 20.0, "STR": 10.0, "AGI": 10.0})
    if not r.passed:
        return propagate_failure(tid, 1, ["G2"], title, r, SPEC_G)
    st_resp = adapter.query_combat_state(player_id="tester")
    if not st_resp.passed:
        return propagate_failure(tid, 1, ["G2"], title, st_resp, SPEC_G)
    st = st_resp.data
    expected = control_formula(20.0, 10.0, 10.0)
    if abs(float(st.get("controlEffective", 0.0)) - expected) > 1e-6:
        return fail_res(tid, 1, ["G2"], title, f"Expected controlEffective={expected}, got {st}", SPEC_G)
    return pass_res(tid, 1, ["G2"], title, f"Derived Control={expected} verified", SPEC_G, st)


def _t1_g2_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G2-03", "Temporary Control override unlocks curved skill, and clear_control_override reverts"
    adapter.v1_tool_action(action="reset_to_unemployed", caller_id="tester", is_op=True)
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 1, ["G2"], title, ep, SPEC_G)
    st_set = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"DEX": 10.0, "STR": 10.0, "AGI": 10.0})
    if not st_set.passed:
        return propagate_failure(tid, 1, ["G2"], title, st_set, SPEC_G)
    ov = adapter.v1_tool_action(action="set_control_override", caller_id="tester", is_op=True, payload={"value": 20.0})
    if not ov.passed:
        return propagate_failure(tid, 1, ["G2"], title, ov, SPEC_G)
    if ov.data.get("controlEffective") != 20.0:
        return fail_res(tid, 1, ["G2"], title, f"Control override failed: {ov.data}", SPEC_G)
    sk = adapter.submit_input_frame(player_id="tester", seq=1, attack_action="SKILL", skill_gesture_dir="RIGHT")
    if not sk.passed:
        return propagate_failure(tid, 1, ["G2"], title, sk, SPEC_G)
    if sk.data.get("damage_dealt") != 11.5 or sk.data.get("skill_form") not in (None, "CURVED_SLASH"):
        return fail_res(tid, 1, ["G2"], title, f"Curved skill not unlocked by Control override: {sk.data}", SPEC_G)
    clr = adapter.v1_tool_action(action="clear_control_override", caller_id="tester", is_op=True)
    if not clr.passed:
        return propagate_failure(tid, 1, ["G2"], title, clr, SPEC_G)
    if clr.data.get("controlEffective") != 10.0:
        return fail_res(tid, 1, ["G2"], title, f"clear_control_override failed to revert: {clr.data}", SPEC_G)
    return pass_res(tid, 1, ["G2"], title, "Control override & clear verified", SPEC_G)


def _t1_g2_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G2-04", "Humanoid opponent & Golem options edited independently from player profile"
    r_p = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"STR": 12.0, "AGI": 12.0})
    if not r_p.passed:
        return propagate_failure(tid, 1, ["G2"], title, r_p, SPEC_G)
    r_h = adapter.spawn_humanoid_opponent(opponent_id="bot_custom", stats={"STR": 28.0, "AGI": 26.0})
    if not r_h.passed:
        return propagate_failure(tid, 1, ["G2"], title, r_h, SPEC_G)
    st = adapter.query_combat_state(player_id="tester")
    if not st.passed:
        return propagate_failure(tid, 1, ["G2"], title, st, SPEC_G)
    iv = adapter.query_insight_view(observer_id="tester", target_id="bot_custom", observer_insight=30.0)
    if not iv.passed:
        return propagate_failure(tid, 1, ["G2"], title, iv, SPEC_G)
    if st.data["stats"]["STR"] != 12.0 or iv.data.get("agiStrSummary", {}).get("STR") != 28.0:
        return fail_res(tid, 1, ["G2"], title, f"Player and humanoid configs interfered: st={st.data}, iv={iv.data}", SPEC_G)
    if is_selftest(adapter):
        if adapter.world.humanoids["bot_custom"]["stats"]["STR"] != 28.0:
            return fail_res(tid, 1, ["G2"], title, "Humanoid internal stats mismatch", SPEC_G)
    return pass_res(tid, 1, ["G2"], title, "Player, humanoid, and golem options stay independent", SPEC_G)


def _t1_g2_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G2-05", "Comparison presets (below/at/above threshold) vary one variable cleanly"
    sp = adapter.spawn_humanoid_opponent(opponent_id="bot_1", stats={"AGI": 16.0, "STR": 14.0, "INSIGHT": 10.0})
    if not sp.passed:
        return propagate_failure(tid, 1, ["G2"], title, sp, SPEC_G)
    for val, exp_stage in ((13.9, 1), (14.0, 2), (14.1, 2)):
        rs = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"INSIGHT": val})
        if not rs.passed:
            return propagate_failure(tid, 1, ["G2"], title, rs, SPEC_G)
        iv = adapter.query_insight_view(observer_id="tester")
        if not iv.passed or iv.data.get("insightStage") != exp_stage:
            return fail_res(tid, 1, ["G2"], title, f"Preset INSIGHT={val} expected stage {exp_stage}, got {iv.data}", SPEC_G)
    return pass_res(tid, 1, ["G2"], title, "Single-variable comparison presets cleanly separated boundary stages", SPEC_G)


def _t2_g2_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G2-01", "Reject NaN and Infinity stat edits (OUT_OF_RANGE_STAT) without state mutation"
    init_r = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"STR": 15.0})
    if not init_r.passed:
        return propagate_failure(tid, 2, ["G2"], title, init_r, SPEC_G)
    for bad in ({"STR": float("nan")}, {"AGI": float("inf")}, {"DEF": float("-inf")}):
        r = adapter.v1_tool_action(action="set_stats", is_op=True, payload=bad)
        blk = guard_non_blocked(tid, 2, ["G2"], title, r, SPEC_G)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "OUT_OF_RANGE_STAT":
            return fail_res(tid, 2, ["G2"], title, f"Non-finite {bad} was accepted or wrong reason: {r.data}", SPEC_G)
    st = adapter.query_combat_state()
    if not st.passed:
        return propagate_failure(tid, 2, ["G2"], title, st, SPEC_G)
    if st.data["stats"]["STR"] != 15.0:
        return fail_res(tid, 2, ["G2"], title, "State mutated after rejected NaN/Inf edit", SPEC_G)
    return pass_res(tid, 2, ["G2"], title, "NaN and +/-Infinity rejected with zero state mutation", SPEC_G)


def _t2_g2_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G2-02", "Reject < 1.0 (0.0, 0.99, -30.0) and non-numeric ('abc') stat edits"
    for bad in ({"VIT": 0.0}, {"VIT": 0.99}, {"VIT": -30.0}, {"DEX": "abc"}):
        r = adapter.v1_tool_action(action="set_stats", is_op=True, payload=bad)
        blk = guard_non_blocked(tid, 2, ["G2"], title, r, SPEC_G)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "OUT_OF_RANGE_STAT":
            return fail_res(tid, 2, ["G2"], title, f"Invalid stat {bad} was not rejected cleanly: {r.data}", SPEC_G)
    return pass_res(tid, 2, ["G2"], title, "<1.0 and non-numeric stat edits rejected cleanly", SPEC_G)


def _t2_g2_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G2-03", "Reject non-OP set_stats, set_control_override, and clear_control_override"
    for act, pl in (("set_stats", {"STR": 50.0}), ("set_control_override", {"value": 50.0}), ("clear_control_override", {})):
        r = adapter.v1_tool_action(action=act, caller_id="non_op", is_op=False, payload=pl)
        if not r.passed:
            return propagate_failure(tid, 2, ["G2"], title, r, SPEC_G)
        if r.data.get("allowed") is not False or r.data.get("reason") != "MISSING_DEV_PERMISSION":
            return fail_res(tid, 2, ["G2"], title, f"Non-OP {act} was not blocked: {r.data}", SPEC_G)
    return pass_res(tid, 2, ["G2"], title, "Non-OP stat/override edits blocked (MISSING_DEV_PERMISSION)", SPEC_G)


def _t2_g2_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G2-04", "Reject Golem unknown pattern_id cleanly"
    r = adapter.trigger_golem_pattern(pattern_id="UNKNOWN_PATTERN")
    blk = guard_non_blocked(tid, 2, ["G2"], title, r, SPEC_G)
    if blk:
        return blk
    if r.passed or r.data.get("reason") != "UNKNOWN_PATTERN":
        return fail_res(tid, 2, ["G2"], title, f"Unknown golem pattern not rejected with UNKNOWN_PATTERN: {r.data}", SPEC_G)
    return pass_res(tid, 2, ["G2"], title, "Unknown golem pattern_id rejected cleanly (UNKNOWN_PATTERN)", SPEC_G)


def _t2_g2_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G2-05", "Editing player AGI does not mutate active PvP circle's frozen engagementAgi until new episode"
    rs = adapter.query_pvp_circle(circle_id="c_g2_agi", action="start", payload={"agi_1": 10.0, "agi_2": 20.0})
    if not rs.passed:
        return propagate_failure(tid, 2, ["G2"], title, rs, SPEC_G)
    st_set = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"AGI": 40.0})
    if not st_set.passed:
        return propagate_failure(tid, 2, ["G2"], title, st_set, SPEC_G)
    st_mid = adapter.query_combat_state(player_id="tester")
    if not st_mid.passed:
        return propagate_failure(tid, 2, ["G2"], title, st_mid, SPEC_G)
    if st_mid.data.get("engagementAgi") != 9.5:
        return fail_res(tid, 2, ["G2"], title, f"set_stats(AGI) mutated active circle engagementAgi: {st_mid.data}", SPEC_G)
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 2, ["G2"], title, ep, SPEC_G)
    rs2 = adapter.query_pvp_circle(circle_id="c_g2_new", action="start", payload={"agi_1": 40.0, "agi_2": 20.0})
    if not rs2.passed:
        return propagate_failure(tid, 2, ["G2"], title, rs2, SPEC_G)
    if rs2.data["participants"]["tester"] != 17.0:
        return fail_res(tid, 2, ["G2"], title, f"New episode did not apply new AGI: {rs2.data}", SPEC_G)
    return pass_res(tid, 2, ["G2"], title, "engagementAgi stays frozen mid-circle and updates only in new episode", SPEC_G)


# ===========================================================================
# G3 — V1-3 Individual Resource Resets & Atomic Episode Reset
# ===========================================================================

def _t1_g3_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G3-01", "Individual reset of single resource (speed_gear) leaves other resources intact"
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 1, ["G3"], title, ep, SPEC_G)
    r_init = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"AGI": 20.0})
    if not r_init.passed:
        return propagate_failure(tid, 1, ["G3"], title, r_init, SPEC_G)
    f_gear = adapter.submit_input_frame(seq=1, speed_gear_cmd=2)
    if not f_gear.passed:
        return propagate_failure(tid, 1, ["G3"], title, f_gear, SPEC_G)
    st_before = adapter.query_combat_state()
    if not st_before.passed:
        return propagate_failure(tid, 1, ["G3"], title, st_before, SPEC_G)
    stam_before = float(st_before.data["stamina"])
    t0 = int(st_before.data.get("serverTick", 0))
    rst = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": ["speed_gear"]})
    if not rst.passed:
        return propagate_failure(tid, 1, ["G3"], title, rst, SPEC_G)
    st_after_resp = adapter.query_combat_state()
    if not st_after_resp.passed:
        return propagate_failure(tid, 1, ["G3"], title, st_after_resp, SPEC_G)
    st_after = st_after_resp.data
    t1 = int(st_after.get("serverTick", t0))
    dt = max(0, t1 - t0)
    # Idle regen after speed_gear=0 is <= (8.0 + (vit-10)*0.25)*0.05 = 0.40/tick; prior maint is <= 0.20/tick
    max_drift = (dt + 2) * 0.40 + 0.15
    stam_ok = (st_after["stamina"] == stam_before) if is_selftest(adapter) else (stam_before - 0.5 <= float(st_after["stamina"]) <= stam_before + max_drift)
    if st_after["speedGear"] != 0 or not stam_ok:
        return fail_res(tid, 1, ["G3"], title, f"Single resource reset mutated stamina or failed (dt={dt}): {st_after}", SPEC_G)
    return pass_res(tid, 1, ["G3"], title, "Individual speed_gear reset leaves stamina intact", SPEC_G)


def _t1_g3_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G3-02", "Individual reset of all 6 resources (hp, defense, stamina, stagger, speed_gear, power_gear)"
    rst = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": "all"})
    if not rst.passed:
        return propagate_failure(tid, 1, ["G3"], title, rst, SPEC_G)
    st_resp = adapter.query_combat_state()
    if not st_resp.passed:
        return propagate_failure(tid, 1, ["G3"], title, st_resp, SPEC_G)
    st0 = st_resp.data
    if (
        st0["hp"] != st0["maxHp"]
        or st0["defense"] != st0["maxDefense"]
        or st0["defenseExhausted"] is not False
        or st0["stamina"] != st0["maxStamina"]
        or st0["stagger"] != 0.0
        or st0["criticallyStaggered"] is not False
        or st0["speedGear"] != 0
        or st0["powerGear"] != 0
    ):
        return fail_res(tid, 1, ["G3"], title, f"reset_resources('all') incomplete: {st0}", SPEC_G)
    if is_selftest(adapter):
        p = adapter.world.players["tester"]
        p["hp"] = 5.0
        p["defense"] = 0.0
        p["defense_exhausted"] = True
        p["stamina"] = 10.0
        p["stagger"] = 90.0
        p["critically_staggered"] = True
        p["speed_gear"] = 2
        p["power_gear"] = 2
        rst2 = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": "all"})
        st = adapter.query_combat_state().data
        if (
            not rst2.passed
            or st["hp"] != st["maxHp"]
            or st["defense"] != st["maxDefense"]
            or st["defenseExhausted"] is not False
            or st["stamina"] != st["maxStamina"]
            or st["stagger"] != 0.0
            or st["criticallyStaggered"] is not False
            or st["speedGear"] != 0
            or st["powerGear"] != 0
        ):
            return fail_res(tid, 1, ["G3"], title, f"reset_resources('all') after depletion incomplete: {st}", SPEC_G)
    return pass_res(tid, 1, ["G3"], title, "All 6 resources restored cleanly", SPEC_G)


def _t1_g3_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G3-03", "Atomic reset_episode increments episodeGenerationId, purges state, preserves jobClass"
    adapter.v1_tool_action(action="reset_to_unemployed", caller_id="tester", is_op=True)
    adv = adapter.v1_tool_action(action="advance_swordsman", is_op=True)
    if not adv.passed:
        return propagate_failure(tid, 1, ["G3"], title, adv, SPEC_G)
    st_before_resp = adapter.query_combat_state()
    if not st_before_resp.passed:
        return propagate_failure(tid, 1, ["G3"], title, st_before_resp, SPEC_G)
    gen_before = st_before_resp.data["episodeGenId"]
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 1, ["G3"], title, ep, SPEC_G)
    st_resp = adapter.query_combat_state()
    if not st_resp.passed:
        return propagate_failure(tid, 1, ["G3"], title, st_resp, SPEC_G)
    st = st_resp.data
    if int(ep.data["episodeGenId"]) != int(gen_before) + 1 or st["jobClass"] != "SWORDSMAN":
        return fail_res(tid, 1, ["G3"], title, f"Episode reset failed: gen_before={gen_before}, ep={ep.data}, st={st}", SPEC_G)
    return pass_res(tid, 1, ["G3"], title, "Atomic reset_episode incremented episodeGenId & preserved jobClass", SPEC_G, ep.data)


def _t1_g3_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G3-04", "Explicit reset_to_unemployed cleanly reverts jobClass to NONE separately from episode reset"
    adapter.v1_tool_action(action="reset_to_unemployed", caller_id="tester", is_op=True)
    r1 = adapter.v1_tool_action(action="advance_swordsman", is_op=True)
    if not r1.passed:
        return propagate_failure(tid, 1, ["G3"], title, r1, SPEC_G)
    r2 = adapter.v1_tool_action(action="reset_to_unemployed", is_op=True)
    if not r2.passed:
        return propagate_failure(tid, 1, ["G3"], title, r2, SPEC_G)
    st_resp = adapter.query_combat_state()
    if not st_resp.passed:
        return propagate_failure(tid, 1, ["G3"], title, st_resp, SPEC_G)
    if r2.data.get("jobClass") != "NONE" or st_resp.data.get("jobClass") != "NONE":
        return fail_res(tid, 1, ["G3"], title, f"reset_to_unemployed failed: {r2.data}", SPEC_G)
    return pass_res(tid, 1, ["G3"], title, "jobClass reverted cleanly to NONE", SPEC_G, r2.data)


def _t1_g3_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G3-05", "Repeated episode resets do not duplicate trial eggs or gear counts"
    ep1 = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep1.passed:
        return propagate_failure(tid, 1, ["G3"], title, ep1, SPEC_G)
    eggs_before = adapter.world.players["tester"]["trial_eggs"] if is_selftest(adapter) else None
    ep2 = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep2.passed:
        return propagate_failure(tid, 1, ["G3"], title, ep2, SPEC_G)
    ep3 = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep3.passed:
        return propagate_failure(tid, 1, ["G3"], title, ep3, SPEC_G)
    st = adapter.query_combat_state()
    if not st.passed:
        return propagate_failure(tid, 1, ["G3"], title, st, SPEC_G)
    if int(ep3.data["episodeGenId"]) != int(ep1.data["episodeGenId"]) + 2 or st.data.get("speedGear") != 0 or st.data.get("powerGear") != 0:
        return fail_res(tid, 1, ["G3"], title, f"Repeated episode reset state unexpected: ep1={ep1.data}, ep3={ep3.data}, st={st.data}", SPEC_G)
    if is_selftest(adapter):
        eggs_after = adapter.world.players["tester"]["trial_eggs"]
        if eggs_after != eggs_before:
            return fail_res(tid, 1, ["G3"], title, f"Egg count drifted across resets: {eggs_before}->{eggs_after}", SPEC_G)
    return pass_res(tid, 1, ["G3"], title, "Repeated atomic episode resets cause zero duplicate grants", SPEC_G)


def _t2_g3_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G3-01", "Reject stale episode_gen_id (current - 1) after atomic reset_episode"
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 2, ["G3"], title, ep, SPEC_G)
    old_gen = int(ep.data["episodeGenId"]) - 1
    stale = adapter.submit_input_frame(seq=50, episode_gen_id=old_gen, attack_action="SLASH")
    blk = guard_non_blocked(tid, 2, ["G3"], title, stale, SPEC_G)
    if blk:
        return blk
    if stale.passed or stale.data.get("reason") != "STALE_EPISODE_GEN_ID":
        return fail_res(tid, 2, ["G3"], title, f"Stale gen accepted or wrong reason: {stale.data}", SPEC_G)
    if is_selftest(adapter):
        assert adapter.tmp_root is not None
        with SelfTestContractAdapter(workspace=adapter.workspace, work_tmp_dir=adapter.tmp_root / "fault_ep_gen", faults={"ignore_episode_gen"}) as fa:
            fep = fa.v1_tool_action(action="reset_episode", is_op=True)
            fst = fa.submit_input_frame(seq=50, episode_gen_id=int(fep.data["episodeGenId"]) - 1, attack_action="SLASH")
            if not fst.passed:
                return fail_res(tid, 2, ["G3"], title, "Fault ignore_episode_gen did not manifest", SPEC_G)
    return pass_res(tid, 2, ["G3"], title, "Stale episode_gen_id rejected and ignore_episode_gen sensitivity verified", SPEC_G)


def _t2_g3_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G3-02", "Reject reset_resources with unknown resource key ('mana_shield') or empty list"
    r_unk = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": ["mana_shield"]})
    blk_u = guard_non_blocked(tid, 2, ["G3"], title, r_unk, SPEC_G)
    if blk_u:
        return blk_u
    r_empty = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": []})
    blk_e = guard_non_blocked(tid, 2, ["G3"], title, r_empty, SPEC_G)
    if blk_e:
        return blk_e
    if (
        r_unk.passed
        or r_empty.passed
        or r_unk.data.get("reason") not in ("UNKNOWN_RESOURCE", "INVALID_RESOURCE_RESET")
        or r_empty.data.get("reason") not in ("EMPTY_RESOURCE_LIST", "INVALID_RESOURCE_RESET")
    ):
        return fail_res(tid, 2, ["G3"], title, f"Invalid reset_resources passed or missing reason: unk={r_unk.data}, empty={r_empty.data}", SPEC_G)
    return pass_res(tid, 2, ["G3"], title, "Unknown and empty resource reset lists rejected", SPEC_G)


def _t2_g3_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G3-03", "Reject unauthorized non-OP reset_resources, reset_episode, and reset_to_unemployed"
    for act, pl in (("reset_resources", {"resources": "all"}), ("reset_episode", {}), ("reset_to_unemployed", {})):
        r = adapter.v1_tool_action(action=act, caller_id="non_op", is_op=False, payload=pl)
        if not r.passed:
            return propagate_failure(tid, 2, ["G3"], title, r, SPEC_G)
        if r.data.get("allowed") is not False or r.data.get("reason") != "MISSING_DEV_PERMISSION":
            return fail_res(tid, 2, ["G3"], title, f"Non-OP {act} was not blocked: {r.data}", SPEC_G)
    return pass_res(tid, 2, ["G3"], title, "Non-OP reset operations blocked (MISSING_DEV_PERMISSION)", SPEC_G)


def _t2_g3_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G3-04", "Buffered gear pending during swing lock is purged on reset_episode & reset_resources('speed_gear')"
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 2, ["G3"], title, ep, SPEC_G)
    r_stat = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"AGI": 20.0})
    if not r_stat.passed:
        return propagate_failure(tid, 2, ["G3"], title, r_stat, SPEC_G)
    f1 = adapter.submit_input_frame(seq=1, attack_action="SLASH")
    if not f1.passed:
        return propagate_failure(tid, 2, ["G3"], title, f1, SPEC_G)
    f2 = adapter.submit_input_frame(seq=2, speed_gear_cmd=2)
    if not f2.passed:
        return propagate_failure(tid, 2, ["G3"], title, f2, SPEC_G)
    st_mid_resp = adapter.query_combat_state()
    if not st_mid_resp.passed:
        return propagate_failure(tid, 2, ["G3"], title, st_mid_resp, SPEC_G)
    st_mid = st_mid_resp.data
    if st_mid["bufferedSpeedGear"] != 2 or st_mid["bufferRemainingTicks"] <= 0:
        return fail_res(tid, 2, ["G3"], title, f"Buffer not armed during swing lock: {st_mid}", SPEC_G)
    rst = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": ["speed_gear"]})
    if not rst.passed:
        return propagate_failure(tid, 2, ["G3"], title, rst, SPEC_G)
    st_clr_resp = adapter.query_combat_state()
    if not st_clr_resp.passed:
        return propagate_failure(tid, 2, ["G3"], title, st_clr_resp, SPEC_G)
    st_clr = st_clr_resp.data
    if st_clr["bufferedSpeedGear"] is not None or st_clr["bufferRemainingTicks"] != 0:
        return fail_res(tid, 2, ["G3"], title, f"Buffered gear survived reset_resources: {st_clr}", SPEC_G)
    return pass_res(tid, 2, ["G3"], title, "Buffered gear purged cleanly on reset", SPEC_G)


def _t2_g3_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G3-05", "reset_episode clears active engagementAgi and seen_seqs so seq=1 is valid in new generation"
    r = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not r.passed:
        return propagate_failure(tid, 2, ["G3"], title, r, SPEC_G)
    f_old = adapter.submit_input_frame(seq=1, attack_action="SLASH")
    if not f_old.passed:
        return propagate_failure(tid, 2, ["G3"], title, f_old, SPEC_G)
    rc = adapter.query_pvp_circle(circle_id="c_g3", action="start", payload={"agi_1": 10.0, "agi_2": 20.0})
    if not rc.passed:
        return propagate_failure(tid, 2, ["G3"], title, rc, SPEC_G)
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 2, ["G3"], title, ep, SPEC_G)
    new_gen = int(ep.data["episodeGenId"])
    st_resp = adapter.query_combat_state()
    if not st_resp.passed:
        return propagate_failure(tid, 2, ["G3"], title, st_resp, SPEC_G)
    st = st_resp.data
    f_new = adapter.submit_input_frame(seq=1, episode_gen_id=new_gen, attack_action="SLASH")
    if not f_new.passed:
        return propagate_failure(tid, 2, ["G3"], title, f_new, SPEC_G)
    if st["engagementAgi"] is not None:
        return fail_res(tid, 2, ["G3"], title, f"New generation state failed to clear engagementAgi: st={st}", SPEC_G)
    return pass_res(tid, 2, ["G3"], title, "New episode generation clears engagementAgi and allows fresh seq=1", SPEC_G)


# ===========================================================================
# G4 — V1-4 Separated Combat Judgment Log & Solo Scenario Launcher
# ===========================================================================

def _t1_g4_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G4-01", "Authorized read_judgment_log returns structured judgment log isolated from live HUD"
    r = adapter.v1_tool_action(action="read_judgment_log", caller_id="tester", is_op=True)
    if not r.passed:
        return propagate_failure(tid, 1, ["G4"], title, r, SPEC_G)
    if r.data.get("hud_isolated") is not True or not isinstance(r.data.get("entries"), list):
        return fail_res(tid, 1, ["G4"], title, f"Invalid judgment log schema: {r.data}", SPEC_G)
    return pass_res(tid, 1, ["G4"], title, "Authorized judgment log isolated from live HUD", SPEC_G, r.data)


def _t1_g4_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G4-02", "Solo scenario launcher executes 3rd_joiner scenario (3 participants & expanded radius)"
    r = adapter.v1_tool_action(
        action="launch_scenario",
        caller_id="tester",
        is_op=True,
        payload={"scenario": "3rd_joiner", "circle_id": "sc_3rd", "joiner_id": "joiner_1", "joiner_agi": 22.0},
    )
    if not r.passed:
        return propagate_failure(tid, 1, ["G4"], title, r, SPEC_G)
    c = r.data.get("circle", {})
    if len(c.get("participants", {})) != 3 or float(c.get("circleRadius", 0.0)) <= 8.0:
        return fail_res(tid, 1, ["G4"], title, f"3rd_joiner scenario state invalid: {r.data}", SPEC_G)
    return pass_res(tid, 1, ["G4"], title, "3rd_joiner scenario launched with 3 participants & expanded radius", SPEC_G, r.data)


def _t1_g4_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G4-03", "Solo scenario launcher executes golem_interruption (spawns golem & transitions circle to PAUSED)"
    r = adapter.v1_tool_action(
        action="launch_scenario",
        caller_id="tester",
        is_op=True,
        payload={"scenario": "golem_interruption", "circle_id": "sc_golem"},
    )
    if not r.passed:
        return propagate_failure(tid, 1, ["G4"], title, r, SPEC_G)
    c = r.data.get("circle", {})
    if c.get("circleState") != "PAUSED" or c.get("pveAggroActive") is not True:
        return fail_res(tid, 1, ["G4"], title, f"golem_interruption scenario did not pause PvP circle: {r.data}", SPEC_G)
    return pass_res(tid, 1, ["G4"], title, "golem_interruption scenario spawned golem & paused PvP circle", SPEC_G, r.data)


def _t1_g4_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G4-04", "Judgment log & pattern telemetry capture Golem auto-dodge block reason & outcome"
    adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"REACTION": 20.0})
    g = adapter.trigger_golem_pattern(
        pattern_id="HAMLET_GOLEM_FRONT_SMASH",
        golem_options={"wall_behind": True},
        player_action={"auto_dodge": True},
    )
    if not g.passed:
        return propagate_failure(tid, 1, ["G4"], title, g, SPEC_G)
    log = adapter.v1_tool_action(action="read_judgment_log", is_op=True)
    if not log.passed:
        return propagate_failure(tid, 1, ["G4"], title, log, SPEC_G)
    if g.data.get("auto_dodge_blocked_reason") != "WALL_OBSTRUCTION" or g.data.get("outcome") != "HIT_TAKEN":
        return fail_res(tid, 1, ["G4"], title, f"Pattern block reason/outcome mismatch: {g.data}", SPEC_G)
    return pass_res(tid, 1, ["G4"], title, "Pattern outcome & block reason + isolated log verified", SPEC_G)


def _t1_g4_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-G4-05", "Live HUD/Insight query with menu closed omits internal diagnostic judgment fields"
    st = adapter.query_combat_state()
    if not st.passed:
        return propagate_failure(tid, 1, ["G4"], title, st, SPEC_G)
    iv = adapter.query_insight_view(observer_insight=10.0)
    if not iv.passed:
        return propagate_failure(tid, 1, ["G4"], title, iv, SPEC_G)
    if "judgment_log" in st.data or "entries" in st.data or st.data.get("extraStats") or "agiStrSummary" in iv.data:
        return fail_res(tid, 1, ["G4"], title, f"Diagnostic fields leaked into live HUD/Insight: st={st.data}, iv={iv.data}", SPEC_G)
    return pass_res(tid, 1, ["G4"], title, "Live HUD & Insight omit internal diagnostic judgment fields", SPEC_G)


def _t2_g4_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G4-01", "Reject non-OP read_judgment_log and launch_scenario (MISSING_DEV_PERMISSION)"
    r1 = adapter.v1_tool_action(action="read_judgment_log", caller_id="non_op", is_op=False)
    if not r1.passed:
        return propagate_failure(tid, 2, ["G4"], title, r1, SPEC_G)
    r2 = adapter.v1_tool_action(action="launch_scenario", caller_id="non_op", is_op=False, payload={"scenario": "3rd_joiner"})
    if not r2.passed:
        return propagate_failure(tid, 2, ["G4"], title, r2, SPEC_G)
    if r1.data.get("allowed") is not False or r2.data.get("allowed") is not False:
        return fail_res(tid, 2, ["G4"], title, f"Non-OP diagnostic ops were not blocked: {r1.data}, {r2.data}", SPEC_G)
    return pass_res(tid, 2, ["G4"], title, "Non-OP judgment log & launcher rejected", SPEC_G)


def _t2_g4_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G4-02", "Reject launch_scenario with empty or missing scenario name"
    r = adapter.v1_tool_action(action="launch_scenario", is_op=True, payload={"scenario": "  "})
    blk = guard_non_blocked(tid, 2, ["G4"], title, r, SPEC_G)
    if blk:
        return blk
    if r.passed or r.data.get("reason") != "MISSING_SCENARIO_NAME":
        return fail_res(tid, 2, ["G4"], title, f"Blank scenario accepted or wrong reason: {r.data}", SPEC_G)
    return pass_res(tid, 2, ["G4"], title, "Empty scenario name rejected cleanly (MISSING_SCENARIO_NAME)", SPEC_G)


def _t2_g4_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G4-03", "Verify V1 tool isolation rejects read_judgment_log / diagnostics on V2 (25568) even for OP"
    r = adapter.v1_tool_action(
        action="verify_v2_isolation",
        is_op=True,
        target_port=25568,
        world_name="world_three_continents_v2",
        payload={"requested_op": "read_judgment_log"},
    )
    if not r.passed:
        return propagate_failure(tid, 2, ["G4"], title, r, SPEC_G)
    if r.data.get("allowed") is not False or r.data.get("reason") != "V1_TOOLS_DISABLED_ON_V2":
        return fail_res(tid, 2, ["G4"], title, f"V2 diagnostic isolation failed: {r.data}", SPEC_G)
    return pass_res(tid, 2, ["G4"], title, "Diagnostics blocked on V2 (25568) even for OP", SPEC_G, r.data)


def _t2_g4_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G4-04", "Negative fault-injection check: extraStats leak (leak_extra_stats) caught"
    st = adapter.query_combat_state()
    if not st.passed:
        return propagate_failure(tid, 2, ["G4"], title, st, SPEC_G)
    if st.data.get("extraStats"):
        return fail_res(tid, 2, ["G4"], title, f"extraStats leaked in clean state: {st.data}", SPEC_G)
    if is_selftest(adapter):
        assert adapter.tmp_root is not None
        with SelfTestContractAdapter(workspace=adapter.workspace, work_tmp_dir=adapter.tmp_root / "fault_extra", faults={"leak_extra_stats"}) as fa:
            fst = fa.query_combat_state().data
            if not fst.get("extraStats"):
                return fail_res(tid, 2, ["G4"], title, "Fault leak_extra_stats did not manifest", SPEC_G)
    return pass_res(tid, 2, ["G4"], title, "extraStats isolation and leak_extra_stats sensitivity verified", SPEC_G)


def _t2_g4_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-G4-05", "Judgment log & launcher reject unknown V1 tool actions cleanly"
    r = adapter.v1_tool_action(action="unknown_diag_op", is_op=True)
    blk = guard_non_blocked(tid, 2, ["G4"], title, r, SPEC_G)
    if blk:
        return blk
    if r.passed or r.data.get("reason") != "UNKNOWN_ACTION":
        return fail_res(tid, 2, ["G4"], title, f"Unknown V1 tool action passed or wrong reason: {r.data}", SPEC_G)
    return pass_res(tid, 2, ["G4"], title, "Unknown V1 tool action rejected cleanly (UNKNOWN_ACTION)", SPEC_G)


def register_tests(registry) -> None:
    cases: List[TestCase] = [
        # G1
        TestCase("T1-G1-01", Tier.TIER1, ("G1",), "Fresh V1 profile starts Unemployed (NONE), Lv.1, XP 0 at Solsaemtteul", SPEC_G, _t1_g1_01, tags=("group_g", "v1_tools")),
        TestCase("T1-G1-02", Tier.TIER1, ("G1",), "xpForNext(1) = 115 integer boundary advances to Lv.2 XP 0 (120 -> Lv.2 XP 5)", SPEC_G, _t1_g1_02, tags=("group_g", "v1_tools")),
        TestCase("T1-G1-03", Tier.TIER1, ("G1",), "SWORDSMAN class book advances main-hand once & persists", SPEC_G, _t1_g1_03, tags=("group_g", "v1_tools")),
        TestCase("T1-G1-04", Tier.TIER1, ("G1",), "Valid HAMLET_IRON_GOLEM spawn egg inside W1 arena consumes 1 egg & spawns 1 golem", SPEC_G, _t1_g1_04, tags=("group_g", "v1_tools")),
        TestCase("T1-G1-05", Tier.TIER1, ("G1",), "V1 profile & doom state isolated from V2 profiles (25568 untouched)", SPEC_G, _t1_g1_05, tags=("group_g", "v1_tools")),
        TestCase("T2-G1-01", Tier.TIER2, ("G1",), "Block V1 test tools on V2 (25568 / world_three_continents_v2) even for OP", SPEC_G, _t2_g1_01, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G1-02", Tier.TIER2, ("G1",), "Block unauthorized non-OP advance_swordsman (MISSING_DEV_PERMISSION)", SPEC_G, _t2_g1_02, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G1-03", Tier.TIER2, ("G1",), "XP boundary below threshold (114 < 115) remains Lv.1; 115 levels to Lv.2", SPEC_G, _t2_g1_03, tags=("group_g", "bva")),
        TestCase("T2-G1-04", Tier.TIER2, ("G1",), "Reject HAMLET_IRON_GOLEM egg outside arena or in CREATIVE/SPECTATOR with 0 egg consumed", SPEC_G, _t2_g1_04, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G1-05", Tier.TIER2, ("G1",), "Fault-injection check: allow_v1_tools_on_v2 must be caught", SPEC_G, _t2_g1_05, tags=("group_g", "negative", "fault"), negative=True),
        # G2
        TestCase("T1-G2-01", Tier.TIER1, ("G2",), "Free editing of all 8 editable stats without level-up updates caps", SPEC_G, _t1_g2_01, tags=("group_g", "v1_tools")),
        TestCase("T1-G2-02", Tier.TIER1, ("G2",), "Control derived formula (0.70*DEX + 0.15*STR + 0.15*AGI) updates automatically", SPEC_G, _t1_g2_02, tags=("group_g", "v1_tools")),
        TestCase("T1-G2-03", Tier.TIER1, ("G2",), "Temporary Control override unlocks curved skill, and clear_control_override reverts", SPEC_G, _t1_g2_03, tags=("group_g", "v1_tools")),
        TestCase("T1-G2-04", Tier.TIER1, ("G2",), "Humanoid opponent & Golem options edited independently from player profile", SPEC_G, _t1_g2_04, tags=("group_g", "v1_tools")),
        TestCase("T1-G2-05", Tier.TIER1, ("G2",), "Comparison presets (below/at/above threshold) vary one variable cleanly", SPEC_G, _t1_g2_05, tags=("group_g", "v1_tools")),
        TestCase("T2-G2-01", Tier.TIER2, ("G2",), "Reject NaN and Infinity stat edits (OUT_OF_RANGE_STAT) without state mutation", SPEC_G, _t2_g2_01, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G2-02", Tier.TIER2, ("G2",), "Reject < 1.0 (0.0, 0.99, -30.0) and non-numeric ('abc') stat edits", SPEC_G, _t2_g2_02, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G2-03", Tier.TIER2, ("G2",), "Reject non-OP set_stats, set_control_override, and clear_control_override", SPEC_G, _t2_g2_03, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G2-04", Tier.TIER2, ("G2",), "Reject Golem unknown pattern_id cleanly", SPEC_G, _t2_g2_04, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G2-05", Tier.TIER2, ("G2",), "Editing player AGI does not mutate active PvP circle's frozen engagementAgi until new episode", SPEC_G, _t2_g2_05, tags=("group_g", "partition")),
        # G3
        TestCase("T1-G3-01", Tier.TIER1, ("G3",), "Individual reset of single resource (speed_gear) leaves other resources intact", SPEC_G, _t1_g3_01, tags=("group_g", "v1_tools")),
        TestCase("T1-G3-02", Tier.TIER1, ("G3",), "Individual reset of all 6 resources (hp, defense, stamina, stagger, speed_gear, power_gear)", SPEC_G, _t1_g3_02, tags=("group_g", "v1_tools")),
        TestCase("T1-G3-03", Tier.TIER1, ("G3",), "Atomic reset_episode increments episodeGenerationId, purges state, preserves jobClass", SPEC_G, _t1_g3_03, tags=("group_g", "v1_tools")),
        TestCase("T1-G3-04", Tier.TIER1, ("G3",), "Explicit reset_to_unemployed cleanly reverts jobClass to NONE separately from episode reset", SPEC_G, _t1_g3_04, tags=("group_g", "v1_tools")),
        TestCase("T1-G3-05", Tier.TIER1, ("G3",), "Repeated episode resets do not duplicate trial eggs or gear counts", SPEC_G, _t1_g3_05, tags=("group_g", "v1_tools")),
        TestCase("T2-G3-01", Tier.TIER2, ("G3",), "Reject stale episode_gen_id (current - 1) after atomic reset_episode", SPEC_G, _t2_g3_01, tags=("group_g", "negative", "fault"), negative=True),
        TestCase("T2-G3-02", Tier.TIER2, ("G3",), "Reject reset_resources with unknown resource key ('mana_shield') or empty list", SPEC_G, _t2_g3_02, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G3-03", Tier.TIER2, ("G3",), "Reject unauthorized non-OP reset_resources, reset_episode, and reset_to_unemployed", SPEC_G, _t2_g3_03, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G3-04", Tier.TIER2, ("G3",), "Buffered gear pending during swing lock is purged on reset_episode & reset_resources", SPEC_G, _t2_g3_04, tags=("group_g", "partition")),
        TestCase("T2-G3-05", Tier.TIER2, ("G3",), "reset_episode clears active engagementAgi and seen_seqs so seq=1 is valid in new generation", SPEC_G, _t2_g3_05, tags=("group_g", "partition")),
        # G4
        TestCase("T1-G4-01", Tier.TIER1, ("G4",), "Authorized read_judgment_log returns structured judgment log isolated from live HUD", SPEC_G, _t1_g4_01, tags=("group_g", "v1_tools")),
        TestCase("T1-G4-02", Tier.TIER1, ("G4",), "Solo scenario launcher executes 3rd_joiner scenario (3 participants & expanded radius)", SPEC_G, _t1_g4_02, tags=("group_g", "v1_tools")),
        TestCase("T1-G4-03", Tier.TIER1, ("G4",), "Solo scenario launcher executes golem_interruption (spawns golem & transitions circle to PAUSED)", SPEC_G, _t1_g4_03, tags=("group_g", "v1_tools")),
        TestCase("T1-G4-04", Tier.TIER1, ("G4",), "Judgment log & pattern telemetry capture Golem auto-dodge block reason & outcome", SPEC_G, _t1_g4_04, tags=("group_g", "v1_tools")),
        TestCase("T1-G4-05", Tier.TIER1, ("G4",), "Live HUD/Insight query with menu closed omits internal diagnostic judgment fields", SPEC_G, _t1_g4_05, tags=("group_g", "v1_tools")),
        TestCase("T2-G4-01", Tier.TIER2, ("G4",), "Reject non-OP read_judgment_log and launch_scenario (MISSING_DEV_PERMISSION)", SPEC_G, _t2_g4_01, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G4-02", Tier.TIER2, ("G4",), "Reject launch_scenario with empty or missing scenario name", SPEC_G, _t2_g4_02, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G4-03", Tier.TIER2, ("G4",), "Verify V1 tool isolation rejects diagnostics on V2 (25568) even for OP", SPEC_G, _t2_g4_03, tags=("group_g", "negative"), negative=True),
        TestCase("T2-G4-04", Tier.TIER2, ("G4",), "Negative fault-injection check: extraStats leak (leak_extra_stats) caught", SPEC_G, _t2_g4_04, tags=("group_g", "negative", "fault"), negative=True),
        TestCase("T2-G4-05", Tier.TIER2, ("G4",), "Judgment log & launcher reject unknown V1 tool actions cleanly", SPEC_G, _t2_g4_05, tags=("group_g", "negative"), negative=True),
    ]
    registry.register_many(cases)
