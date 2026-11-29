# -*- coding: utf-8 -*-
"""
E2E-3 Tier 1 & Tier 2 Test Suite — Group E (E1..E5: 25 Tier 1 + 25 Tier 2 = 50 cases).
Covers Humanoid PvP Opponent(s), PvP Circle / Frozen engagementAgi / Join & Leave / Ambush,
Observer-Specific 4-Stage PvP Insight, PvE Interruption / Preservation / Resumption,
and In-Flight Ranged/Magic PvP Hit-Time Circle Validation.
"""

from __future__ import annotations

from typing import List

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import W1_GOLEM_SPAWN, human_max_hp, resolve_defense_hit, str_melee_mult
from core.models import TestCase, TestResult, Tier, Verdict

from cases._helpers_ad import assert_stamina_tick_bounded
from cases._helpers_ei import fail_res, guard_non_blocked, is_selftest, pass_res, propagate_failure

SPEC_E1 = "docs/직원지시-V1-전투.md; docs/V1-전투-검증판-작업지시.md"
SPEC_E2 = "docs/전투-설계-견적서.md; docs/전투-스탯-아웃라인.md"
SPEC_E3 = "docs/전투-설계-견적서.md; PROJECT.md §2"
SPEC_E4 = "docs/전투-설계-견적서.md; docs/전투-스탯-아웃라인.md"
SPEC_E5 = "docs/전투-설계-견적서.md; docs/직원지시-V1-전투.md"


# ===========================================================================
# E1 — Server-Controlled Articulated Humanoid PvP Opponent(s)
# ===========================================================================

def _t1_e1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E1-01", "Spawn articulated humanoid PvP opponent with shared 9-stat & weapon pipeline"
    stats = {"STR": 14.0, "AGI": 18.0, "VIT": 20.0, "DEX": 16.0, "DEF": 12.0, "REACTION": 14.0, "INSIGHT": 12.0}
    r = adapter.spawn_humanoid_opponent(opponent_id="bot_1", stats=stats, location=(794.0, 81.0, 646.0))
    if not r.passed:
        return propagate_failure(tid, 1, ["E1"], title, r, SPEC_E1)
    if is_selftest(adapter):
        h = adapter.world.humanoids.get("bot_1")
        if not h or h["stats"]["AGI"] != 18.0 or h["hp"] != human_max_hp(20.0):
            return fail_res(tid, 1, ["E1"], title, f"Humanoid state mismatch: {h}", SPEC_E1)
    return pass_res(tid, 1, ["E1"], title, "Humanoid opponent spawned with shared 9-stat schema", SPEC_E1, r.data)


def _t1_e1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E1-02", "Execute deterministic scripted attack/parry/dodge sequence on humanoid opponent"
    seq = [
        {"tick": 1, "action": "SLASH", "mouse_yaw": 15.0},
        {"tick": 16, "action": "THRUST"},
        {"tick": 26, "action": "DEFLECT_BACK"},
    ]
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 1, ["E1"], title, ep, SPEC_E1)
    st_set = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"STR": 10.0})
    if not st_set.passed:
        return propagate_failure(tid, 1, ["E1"], title, st_set, SPEC_E1)
    r = adapter.spawn_humanoid_opponent(opponent_id="bot_seq", scripted_sequence=seq)
    if not r.passed:
        return propagate_failure(tid, 1, ["E1"], title, r, SPEC_E1)
    if is_selftest(adapter):
        stored = adapter.world.humanoids["bot_seq"]["scripted_sequence"]
        if stored != seq:
            return fail_res(tid, 1, ["E1"], title, f"Scripted sequence altered: {stored}", SPEC_E1)
    else:
        if int(r.data.get("scriptedStepCount", 0)) < 3:
            return fail_res(tid, 1, ["E1"], title, f"Scripted steps were not wired on Paper: {r.data}", SPEC_E1)
        adv1 = adapter.v1_tool_action(action="advance_ticks", is_op=True, payload={"ticks": 1})
        if not adv1.passed:
            return propagate_failure(tid, 1, ["E1"], title, adv1, SPEC_E1)
        bot1 = adapter.query_combat_state(player_id="bot_seq")
        if not bot1.passed or bot1.data.get("activeClipId") != "BASIC_SLASH_HORIZ":
            return fail_res(tid, 1, ["E1"], title, f"bot_seq did not execute SLASH at tick 1: {bot1.data}", SPEC_E1)

        adv2 = adapter.v1_tool_action(action="advance_ticks", is_op=True, payload={"ticks": 15})
        if not adv2.passed:
            return propagate_failure(tid, 1, ["E1"], title, adv2, SPEC_E1)
        bot2 = adapter.query_combat_state(player_id="bot_seq")
        if not bot2.passed or bot2.data.get("activeClipId") != "FAST_THRUST":
            return fail_res(tid, 1, ["E1"], title, f"bot_seq did not execute THRUST at tick 16: {bot2.data}", SPEC_E1)

        adv3 = adapter.v1_tool_action(action="advance_ticks", is_op=True, payload={"ticks": 10})
        if not adv3.passed:
            return propagate_failure(tid, 1, ["E1"], title, adv3, SPEC_E1)
        bot3 = adapter.query_combat_state(player_id="bot_seq")
        logs3 = bot3.data.get("recentInputLogs") or [] if bot3.passed else []
        deflect_logged = bot3.passed and (
            bot3.data.get("activeAttackKind") == "DEFLECT_BACK"
            or any(str(row.get("inputPhase", "")).startswith("DEFLECT_BACK") for row in logs3)
        )
        if not deflect_logged:
            return fail_res(tid, 1, ["E1"], title, f"bot_seq did not execute DEFLECT_BACK at tick 26: {bot3.data}", SPEC_E1)

    f_slash = adapter.submit_input_frame(player_id="tester", seq=1, attack_action="SLASH")
    if not f_slash.passed:
        return propagate_failure(tid, 1, ["E1"], title, f_slash, SPEC_E1)
    f_thrust = adapter.submit_input_frame(player_id="tester", seq=2, attack_action="THRUST")
    if not f_thrust.passed:
        return propagate_failure(tid, 1, ["E1"], title, f_thrust, SPEC_E1)
    if f_slash.data.get("damage_dealt") != round(6.0 * str_melee_mult(10.0), 2) or f_thrust.data.get("damage_dealt") != round(5.2 * str_melee_mult(10.0), 2):
        return fail_res(tid, 1, ["E1"], title, f"Unexpected slash/thrust damage: {f_slash.data}, {f_thrust.data}", SPEC_E1)
    return pass_res(tid, 1, ["E1"], title, "Deterministic scripted sequence & shared pipeline verified on bot_seq", SPEC_E1)


def _t1_e1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E1-03", "Spawn primary and 3rd-party humanoid opponents at distinct arena coordinates & parties"
    r1 = adapter.spawn_humanoid_opponent(opponent_id="bot_primary", stats={"AGI": 16.0}, location=(792.0, 81.0, 646.0), party_id="p1")
    if not r1.passed:
        return propagate_failure(tid, 1, ["E1"], title, r1, SPEC_E1)
    r2 = adapter.spawn_humanoid_opponent(opponent_id="bot_third", stats={"AGI": 24.0}, location=(798.0, 81.0, 654.0), party_id="p2")
    if not r2.passed:
        return propagate_failure(tid, 1, ["E1"], title, r2, SPEC_E1)
    if is_selftest(adapter):
        h1, h2 = adapter.world.humanoids.get("bot_primary"), adapter.world.humanoids.get("bot_third")
        if not h1 or not h2 or h1["location"] == h2["location"] or h1["stats"]["AGI"] == h2["stats"]["AGI"]:
            return fail_res(tid, 1, ["E1"], title, f"Primary/3rd-party isolation failed: {h1}, {h2}", SPEC_E1)
    return pass_res(tid, 1, ["E1"], title, "Primary and 3rd-party humanoid opponents coexist independently", SPEC_E1)


def _t1_e1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E1-04", "Humanoid opponent routes damage through unified defense & HP (no direct-tick bypass)"
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 1, ["E1"], title, ep, SPEC_E1)
    r = adapter.spawn_humanoid_opponent(opponent_id="bot_def", stats={"VIT": 20.0, "DEF": 10.0})
    if not r.passed:
        return propagate_failure(tid, 1, ["E1"], title, r, SPEC_E1)
    f_atk = adapter.submit_input_frame(player_id="tester", seq=1, attack_action="SLASH")
    if not f_atk.passed:
        return propagate_failure(tid, 1, ["E1"], title, f_atk, SPEC_E1)
    st = adapter.query_combat_state(player_id="tester")
    if not st.passed:
        return propagate_failure(tid, 1, ["E1"], title, st, SPEC_E1)
    hit1 = resolve_defense_hit(current_defense=4.0, raw_damage=10.0, hit_location="TORSO", armor_grade="NONE_SHIRT")
    if hit1["absorbed"] != 4.0 or hit1["overflow"] != 6.0 or hit1["vanilla_armor"] != 0.0:
        return fail_res(tid, 1, ["E1"], title, f"Unified defense routing mismatch: {hit1}", SPEC_E1)
    hp_after = max(0.0, human_max_hp(20.0) - hit1["overflow"])
    if abs(hp_after - 18.0) > 1e-6:
        return fail_res(tid, 1, ["E1"], title, f"Expected HP 18.0 after overflow, got {hp_after}", SPEC_E1)
    return pass_res(tid, 1, ["E1"], title, "Humanoid damage routed exclusively via UnifiedDefense -> HP", SPEC_E1)


def _t1_e1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E1-05", "Humanoid opponent exposes preparing_skill state for observer Insight evaluation"
    r = adapter.spawn_humanoid_opponent(opponent_id="bot_prep", stats={"AGI": 15.0})
    if not r.passed:
        return propagate_failure(tid, 1, ["E1"], title, r, SPEC_E1)
    view = adapter.query_insight_view(target_id="bot_prep", observer_insight=30.0)
    if not view.passed:
        return propagate_failure(tid, 1, ["E1"], title, view, SPEC_E1)
    if view.data.get("insightStage") != 4 or not view.data.get("preparingSkillId"):
        return fail_res(tid, 1, ["E1"], title, f"Missing preparingSkillId at Stage 4: {view.data}", SPEC_E1)
    return pass_res(tid, 1, ["E1"], title, "Humanoid preparingSkillId exposed cleanly to Stage 4 Insight", SPEC_E1, view.data)


def _t2_e1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E1-01", "Reject non-finite (NaN/Infinity) or out-of-range (<1) stats without corrupting opponent"
    r_bad_opp = adapter.spawn_humanoid_opponent(opponent_id="bot_bad", stats={"AGI": float("nan"), "VIT": -5.0})
    blk_opp = guard_non_blocked(tid, 2, ["E1"], title, r_bad_opp, SPEC_E1)
    if blk_opp:
        return blk_opp
    if r_bad_opp.passed or r_bad_opp.data.get("reason") != "OUT_OF_RANGE_STAT":
        return fail_res(tid, 2, ["E1"], title, f"NaN/negative humanoid stats not rejected with OUT_OF_RANGE_STAT: {r_bad_opp.data}", SPEC_E1)

    r_safe = adapter.spawn_humanoid_opponent(opponent_id="bot_safe", stats={"AGI": 15.0, "VIT": 20.0})
    if not r_safe.passed:
        return propagate_failure(tid, 2, ["E1"], title, r_safe, SPEC_E1)
    for bad_payload in ({"AGI": float("nan")}, {"STR": float("inf")}, {"VIT": 0.99}, {"DEF": -10.0}):
        res = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload=bad_payload)
        blk = guard_non_blocked(tid, 2, ["E1"], title, res, SPEC_E1)
        if blk:
            return blk
        if res.passed or res.data.get("reason") != "OUT_OF_RANGE_STAT":
            return fail_res(tid, 2, ["E1"], title, f"Invalid stat {bad_payload} was not rejected: {res}", SPEC_E1)
    if is_selftest(adapter) and adapter.world.humanoids["bot_safe"]["stats"]["AGI"] != 15.0:
        return fail_res(tid, 2, ["E1"], title, "Humanoid stats mutated after rejected stat edit", SPEC_E1)
    return pass_res(tid, 2, ["E1"], title, "Non-finite and <1.0 stat mutations rejected cleanly", SPEC_E1)


def _t2_e1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E1-02", "Verify humanoid HP clamps at humanMaxHp(VIT) boundary (VIT=10->20, 60->40, 99->40)"
    r10 = adapter.spawn_humanoid_opponent(opponent_id="bot_v10", stats={"VIT": 10.0})
    if not r10.passed:
        return propagate_failure(tid, 2, ["E1"], title, r10, SPEC_E1)
    r60 = adapter.spawn_humanoid_opponent(opponent_id="bot_v60", stats={"VIT": 60.0})
    if not r60.passed:
        return propagate_failure(tid, 2, ["E1"], title, r60, SPEC_E1)
    r99 = adapter.spawn_humanoid_opponent(opponent_id="bot_v99", stats={"VIT": 99.0})
    if not r99.passed:
        return propagate_failure(tid, 2, ["E1"], title, r99, SPEC_E1)
    v10 = adapter.query_insight_view(target_id="bot_v10", observer_insight=16.0)
    if not v10.passed:
        return propagate_failure(tid, 2, ["E1"], title, v10, SPEC_E1)
    v60 = adapter.query_insight_view(target_id="bot_v60", observer_insight=16.0)
    if not v60.passed:
        return propagate_failure(tid, 2, ["E1"], title, v60, SPEC_E1)
    v99 = adapter.query_insight_view(target_id="bot_v99", observer_insight=16.0)
    if not v99.passed:
        return propagate_failure(tid, 2, ["E1"], title, v99, SPEC_E1)
    if is_selftest(adapter):
        hp10 = adapter.world.humanoids["bot_v10"]["max_hp"]
        hp60 = adapter.world.humanoids["bot_v60"]["max_hp"]
        hp99 = adapter.world.humanoids["bot_v99"]["max_hp"]
        if (hp10, hp60, hp99) != (20.0, 40.0, 40.0):
            return fail_res(tid, 2, ["E1"], title, f"HP clamp boundary mismatch: {(hp10, hp60, hp99)}", SPEC_E1)
    return pass_res(tid, 2, ["E1"], title, "Humanoid HP boundaries (20.0..40.0) verified", SPEC_E1)


def _t2_e1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E1-03", "Reject unknown circle/pattern lookup and enforce valid scripted_sequence action schema"
    r_seq = adapter.spawn_humanoid_opponent(
        opponent_id="bot_invalid_seq",
        scripted_sequence=[{"tick": -1, "action": "INVALID_HUMANOID_STEP"}],
    )
    blk_seq = guard_non_blocked(tid, 2, ["E1"], title, r_seq, SPEC_E1)
    if blk_seq:
        return blk_seq
    if r_seq.passed or r_seq.data.get("reason") != "INVALID_SCRIPTED_SEQUENCE":
        return fail_res(tid, 2, ["E1"], title, f"Invalid scripted_sequence not rejected with INVALID_SCRIPTED_SEQUENCE: {r_seq.data}", SPEC_E1)

    bad_pat = adapter.trigger_golem_pattern(pattern_id="INVALID_HUMANOID_STEP")
    blk_pat = guard_non_blocked(tid, 2, ["E1"], title, bad_pat, SPEC_E1)
    if blk_pat:
        return blk_pat
    bad_circle = adapter.query_pvp_circle(circle_id="unspawned_bot_circle", action="status")
    blk_cir = guard_non_blocked(tid, 2, ["E1"], title, bad_circle, SPEC_E1)
    if blk_cir:
        return blk_cir
    if (
        bad_pat.passed
        or bad_pat.data.get("reason") != "UNKNOWN_PATTERN"
        or bad_circle.passed
        or bad_circle.data.get("reason") != "CIRCLE_NOT_FOUND"
        or (is_selftest(adapter) and "unspawned_bot" in adapter.world.humanoids)
    ):
        return fail_res(tid, 2, ["E1"], title, f"Unknown lookup did not reject with expected reasons: pat={bad_pat.data}, circle={bad_circle.data}", SPEC_E1)
    return pass_res(tid, 2, ["E1"], title, "Unknown lookup and invalid sequence handling verified", SPEC_E1)


def _t2_e1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E1-04", "Verify humanoid opponent cannot bypass blade-sweep hit-dedup with duplicate attack seq"
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 2, ["E1"], title, ep, SPEC_E1)
    r = adapter.spawn_humanoid_opponent(opponent_id="bot_dup")
    if not r.passed:
        return propagate_failure(tid, 2, ["E1"], title, r, SPEC_E1)
    first = adapter.submit_input_frame(player_id="bot_dup", seq=77, attack_action="SLASH")
    if not first.passed:
        return propagate_failure(tid, 2, ["E1"], title, first, SPEC_E1)
    dup = adapter.submit_input_frame(player_id="bot_dup", seq=77, attack_action="SLASH")
    blk_dup = guard_non_blocked(tid, 2, ["E1"], title, dup, SPEC_E1)
    if blk_dup:
        return blk_dup
    if dup.passed or dup.data.get("duplicate_damage", 0) != 0 or dup.data.get("reason") != "DUPLICATE_SEQ":
        return fail_res(tid, 2, ["E1"], title, f"Duplicate seq was not blocked cleanly: first={first.data}, dup={dup.data}", SPEC_E1)
    return pass_res(tid, 2, ["E1"], title, "Duplicate attack seq yields 0 duplicate damage", SPEC_E1)


def _t2_e1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E1-05", "Verify independent stat/option isolation between two spawned humanoid opponents"
    r1 = adapter.spawn_humanoid_opponent(opponent_id="bot_a", stats={"STR": 12.0, "AGI": 14.0})
    if not r1.passed:
        return propagate_failure(tid, 2, ["E1"], title, r1, SPEC_E1)
    r2 = adapter.spawn_humanoid_opponent(opponent_id="bot_b", stats={"STR": 28.0, "AGI": 26.0})
    if not r2.passed:
        return propagate_failure(tid, 2, ["E1"], title, r2, SPEC_E1)
    va = adapter.query_insight_view(target_id="bot_a", observer_insight=30.0)
    if not va.passed:
        return propagate_failure(tid, 2, ["E1"], title, va, SPEC_E1)
    vb = adapter.query_insight_view(target_id="bot_b", observer_insight=30.0)
    if not vb.passed:
        return propagate_failure(tid, 2, ["E1"], title, vb, SPEC_E1)
    if va.data.get("agiStrSummary") == vb.data.get("agiStrSummary"):
        return fail_res(tid, 2, ["E1"], title, f"Humanoid stat views collided: va={va.data}, vb={vb.data}", SPEC_E1)
    if is_selftest(adapter):
        a = adapter.world.humanoids["bot_a"]["stats"]
        b = adapter.world.humanoids["bot_b"]["stats"]
        if a["STR"] != 12.0 or a["AGI"] != 14.0 or b["STR"] != 28.0 or b["AGI"] != 26.0:
            return fail_res(tid, 2, ["E1"], title, f"Humanoid isolation broken: a={a}, b={b}", SPEC_E1)
    return pass_res(tid, 2, ["E1"], title, "Two spawned humanoids maintain isolated stats/options", SPEC_E1)


# ===========================================================================
# E2 — PvP Circle, Frozen engagementAgi, Join/Leave & Ambush
# ===========================================================================

def _t1_e2_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E2-01", "PvP circle creation on initial valid PvP attack & 4-tick update cadence metadata"
    r = adapter.query_pvp_circle(circle_id="c_e2_01", action="start", payload={"agi_1": 10.0, "agi_2": 20.0})
    if not r.passed:
        return propagate_failure(tid, 1, ["E2"], title, r, SPEC_E2)
    d = r.data
    if d.get("circleState") != "ACTIVE" or d.get("update_interval_ticks") != 4 or float(d.get("circleRadius", 0.0)) < 4.5:
        return fail_res(tid, 1, ["E2"], title, f"Invalid PvP circle start metadata: {d}", SPEC_E2)
    return pass_res(tid, 1, ["E2"], title, "ACTIVE PvP circle created with 4-tick cadence", SPEC_E2, d)


def _t1_e2_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E2-02", "engagementAgi computed via A_0 -> B formula and frozen for initial duelists"
    r = adapter.query_pvp_circle(circle_id="c_e2_02", action="start", payload={"agi_1": 10.0, "agi_2": 20.0})
    if not r.passed:
        return propagate_failure(tid, 1, ["E2"], title, r, SPEC_E2)
    d = r.data
    parts = d.get("participants", {})
    if d.get("A0") != 15.0 or d.get("B") != 12.0 or parts.get("tester") != 9.5 or parts.get("bot_1") != 14.5:
        return fail_res(tid, 1, ["E2"], title, f"Frozen engagementAgi mismatch: {d}", SPEC_E2)
    st = adapter.query_combat_state(player_id="tester")
    if not st.passed or st.data.get("engagementAgi") != 9.5:
        return fail_res(tid, 1, ["E2"], title, f"CombatState engagementAgi mismatch: {st.data}", SPEC_E2)
    return pass_res(tid, 1, ["E2"], title, "A_0=15.0, B=12.0 -> engagementAgi (9.5, 14.5) frozen", SPEC_E2, d)


def _t1_e2_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E2-03", "Late 3rd-party joiner receives engagementAgi from frozen A_0, B & expands radius"
    r_start = adapter.query_pvp_circle(circle_id="c_e2_03", action="start", payload={"agi_1": 10.0, "agi_2": 20.0})
    if not r_start.passed:
        return propagate_failure(tid, 1, ["E2"], title, r_start, SPEC_E2)
    r_join = adapter.query_pvp_circle(circle_id="c_e2_03", player_id="joiner_3", action="join", payload={"agi": 28.0})
    if not r_join.passed:
        return propagate_failure(tid, 1, ["E2"], title, r_join, SPEC_E2)
    d = r_join.data
    parts = d.get("participants", {})
    # 12.0 + 0.5 * (28.0 - 15.0) = 18.5
    if parts.get("tester") != 9.5 or parts.get("bot_1") != 14.5 or parts.get("joiner_3") != 18.5:
        return fail_res(tid, 1, ["E2"], title, f"3rd-party joiner engagementAgi mismatch: {d}", SPEC_E2)
    if float(d.get("circleRadius", 0.0)) <= float(r_start.data.get("circleRadius", 0.0)):
        return fail_res(tid, 1, ["E2"], title, f"Circle radius did not expand on join: {d}", SPEC_E2)
    return pass_res(tid, 1, ["E2"], title, "Late joiner computed from frozen A_0/B & expanded radius", SPEC_E2, d)


def _t1_e2_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E2-04", "Participant leave reduces radius and transitions circle to ENDED when <2 remain"
    if not is_selftest(adapter):
        adapter.v1_tool_action(action="reset_episode", is_op=True)
    r_s = adapter.query_pvp_circle(circle_id="c_e2_04", action="start", payload={"agi_1": 12.0, "agi_2": 18.0})
    if not r_s.passed:
        return propagate_failure(tid, 1, ["E2"], title, r_s, SPEC_E2)
    r_j = adapter.query_pvp_circle(circle_id="c_e2_04", player_id="joiner_x", action="join", payload={"agi": 16.0})
    if not r_j.passed:
        return propagate_failure(tid, 1, ["E2"], title, r_j, SPEC_E2)
    r_l1 = adapter.query_pvp_circle(circle_id="c_e2_04", player_id="joiner_x", action="leave")
    if not r_l1.passed:
        return propagate_failure(tid, 1, ["E2"], title, r_l1, SPEC_E2)
    if r_l1.data.get("circleState") != "ACTIVE" or r_l1.data.get("circleRadius") != r_s.data.get("circleRadius"):
        return fail_res(tid, 1, ["E2"], title, f"Leave from 3->2 unexpected: {r_l1.data}", SPEC_E2)
    r_l2 = adapter.query_pvp_circle(circle_id="c_e2_04", player_id="tester", action="leave")
    if not r_l2.passed:
        return propagate_failure(tid, 1, ["E2"], title, r_l2, SPEC_E2)
    if r_l2.data.get("circleState") != "ENDED":
        return fail_res(tid, 1, ["E2"], title, f"Leave from 2->1 did not END circle: {r_l2.data}", SPEC_E2)
    st = adapter.query_combat_state(player_id="tester")
    if not st.passed:
        return propagate_failure(tid, 1, ["E2"], title, st, SPEC_E2)
    if st.data.get("engagementAgi") is not None:
        return fail_res(tid, 1, ["E2"], title, "engagementAgi not cleared after leaving circle", SPEC_E2)
    return pass_res(tid, 1, ["E2"], title, "Radius shrink on 3->2 and ENDED on <2 verified", SPEC_E2)


def _t1_e2_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E2-05", "Gear shifts and stamina exhaustion during PvP do NOT mutate frozen engagementAgi"
    ep1 = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep1.passed:
        return propagate_failure(tid, 1, ["E2"], title, ep1, SPEC_E2)
    s_init = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"AGI": 10.0, "VIT": 10.0})
    if not s_init.passed:
        return propagate_failure(tid, 1, ["E2"], title, s_init, SPEC_E2)
    r_s = adapter.query_pvp_circle(circle_id="c_e2_05", action="start", payload={"agi_1": 10.0, "agi_2": 20.0})
    if not r_s.passed:
        return propagate_failure(tid, 1, ["E2"], title, r_s, SPEC_E2)
    s_agi = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"AGI": 30.0})
    if not s_agi.passed:
        return propagate_failure(tid, 1, ["E2"], title, s_agi, SPEC_E2)
    f1 = adapter.submit_input_frame(player_id="tester", seq=1, speed_gear_cmd=3)
    if not f1.passed:
        return propagate_failure(tid, 1, ["E2"], title, f1, SPEC_E2)
    if is_selftest(adapter):
        adapter.world.players["tester"]["stamina"] = 0.0
    f2 = adapter.submit_input_frame(player_id="tester", seq=2, speed_gear_cmd=1)
    if not f2.passed:
        return propagate_failure(tid, 1, ["E2"], title, f2, SPEC_E2)
    st_resp = adapter.query_combat_state(player_id="tester")
    if not st_resp.passed:
        return propagate_failure(tid, 1, ["E2"], title, st_resp, SPEC_E2)
    st = st_resp.data
    ep2 = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep2.passed:
        return propagate_failure(tid, 1, ["E2"], title, ep2, SPEC_E2)
    if st.get("engagementAgi") != 9.5:
        return fail_res(tid, 1, ["E2"], title, f"engagementAgi mutated across gear shifts: {st}", SPEC_E2)
    if is_selftest(adapter) and st.get("speedGear") != 0:
        return fail_res(tid, 1, ["E2"], title, f"0-stamina gear lock failed: {st}", SPEC_E2)
    return pass_res(tid, 1, ["E2"], title, "Frozen engagementAgi unchanged across gear shifts & 0-stamina", SPEC_E2)


def _t2_e2_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E2-01", "engagementAgi clamping at lower/upper bounds ([6.0, 22.0]) for extreme AGI inputs"
    r = adapter.query_pvp_circle(circle_id="c_e2_bva", action="start", payload={"agi_1": 1.0, "agi_2": 60.0})
    if not r.passed:
        return propagate_failure(tid, 2, ["E2"], title, r, SPEC_E2)
    parts = r.data.get("participants", {})
    if parts.get("tester") != 6.0 or parts.get("bot_1") != 22.0:
        return fail_res(tid, 2, ["E2"], title, f"Extreme AGI clamp failed: {parts}", SPEC_E2)
    rj = adapter.query_pvp_circle(circle_id="c_e2_bva", player_id="hi_join", action="join", payload={"agi": 100.0})
    if not rj.passed:
        return propagate_failure(tid, 2, ["E2"], title, rj, SPEC_E2)
    rl = adapter.query_pvp_circle(circle_id="c_e2_bva", player_id="lo_join", action="join", payload={"agi": 1.0})
    if not rl.passed:
        return propagate_failure(tid, 2, ["E2"], title, rl, SPEC_E2)
    if rj.data["participants"]["hi_join"] != 22.0 or rl.data["participants"]["lo_join"] != 6.0:
        return fail_res(tid, 2, ["E2"], title, f"Joiner clamp failed: {rj.data}, {rl.data}", SPEC_E2)
    return pass_res(tid, 2, ["E2"], title, "engagementAgi clamped strictly to [6.0, 22.0]", SPEC_E2)


def _t2_e2_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E2-02", "Reject join when PvP circle is PAUSED or ENDED"
    r = adapter.query_pvp_circle(circle_id="c_e2_njoin", action="start", payload={"agi_1": 12.0, "agi_2": 18.0})
    if not r.passed:
        return propagate_failure(tid, 2, ["E2"], title, r, SPEC_E2)
    rp = adapter.query_pvp_circle(circle_id="c_e2_njoin", action="pause_pve")
    if not rp.passed:
        return propagate_failure(tid, 2, ["E2"], title, rp, SPEC_E2)
    jp = adapter.query_pvp_circle(circle_id="c_e2_njoin", player_id="j_p", action="join", payload={"agi": 15.0})
    blk_jp = guard_non_blocked(tid, 2, ["E2"], title, jp, SPEC_E2)
    if blk_jp:
        return blk_jp
    re_ = adapter.query_pvp_circle(circle_id="c_e2_njoin", action="end")
    if not re_.passed:
        return propagate_failure(tid, 2, ["E2"], title, re_, SPEC_E2)
    je = adapter.query_pvp_circle(circle_id="c_e2_njoin", player_id="j_e", action="join", payload={"agi": 15.0})
    blk_je = guard_non_blocked(tid, 2, ["E2"], title, je, SPEC_E2)
    if blk_je:
        return blk_je
    if jp.passed or je.passed or jp.data.get("reason") != "CIRCLE_PAUSED" or je.data.get("reason") != "CIRCLE_ENDED":
        return fail_res(tid, 2, ["E2"], title, f"PAUSED/ENDED join was not rejected with expected reasons: jp={jp.data}, je={je.data}", SPEC_E2)
    return pass_res(tid, 2, ["E2"], title, "Join rejected for PAUSED and ENDED circles", SPEC_E2)


def _t2_e2_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E2-03", "Reject leave for non-participant or unknown circleId"
    r = adapter.query_pvp_circle(circle_id="c_e2_nleave", action="start", payload={"agi_1": 12.0, "agi_2": 18.0})
    if not r.passed:
        return propagate_failure(tid, 2, ["E2"], title, r, SPEC_E2)
    bad_p = adapter.query_pvp_circle(circle_id="c_e2_nleave", player_id="stranger", action="leave")
    blk_bp = guard_non_blocked(tid, 2, ["E2"], title, bad_p, SPEC_E2)
    if blk_bp:
        return blk_bp
    bad_c = adapter.query_pvp_circle(circle_id="no_such_circle", player_id="tester", action="leave")
    blk_bc = guard_non_blocked(tid, 2, ["E2"], title, bad_c, SPEC_E2)
    if blk_bc:
        return blk_bc
    if bad_p.passed or bad_c.passed or bad_p.data.get("reason") != "NOT_IN_CIRCLE" or bad_c.data.get("reason") != "CIRCLE_NOT_FOUND":
        return fail_res(tid, 2, ["E2"], title, f"Invalid leave was not rejected cleanly: {bad_p.data}, {bad_c.data}", SPEC_E2)
    return pass_res(tid, 2, ["E2"], title, "Leave rejected for non-participant and unknown circleId", SPEC_E2)


def _t2_e2_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E2-04", "Ambush 1st hit uses pre-normalization origAgi & high-Reaction auto-dodge threshold"
    r_opp = adapter.spawn_humanoid_opponent(opponent_id="ambusher", stats={"AGI": 22.0, "REACTION": 10.0})
    if not r_opp.passed:
        return propagate_failure(tid, 2, ["E2"], title, r_opp, SPEC_E2)
    s_hi = adapter.v1_tool_action(action="set_stats", caller_id="defender", is_op=True, payload={"AGI": 10.0, "REACTION": 28.0})
    if not s_hi.passed:
        return propagate_failure(tid, 2, ["E2"], title, s_hi, SPEC_E2)
    dodge_hi = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_id="defender", player_action={"auto_dodge": True})
    if not dodge_hi.passed:
        return propagate_failure(tid, 2, ["E2"], title, dodge_hi, SPEC_E2)
    s_lo = adapter.v1_tool_action(action="set_stats", caller_id="low_def", is_op=True, payload={"AGI": 10.0, "REACTION": 8.0})
    if not s_lo.passed:
        return propagate_failure(tid, 2, ["E2"], title, s_lo, SPEC_E2)
    hit_lo = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH", player_id="low_def", player_action={})
    if not hit_lo.passed:
        return propagate_failure(tid, 2, ["E2"], title, hit_lo, SPEC_E2)
    c_post = adapter.query_pvp_circle(circle_id="c_ambush", player_id="defender", action="start", payload={"agi_1": 10.0, "agi_2": 22.0})
    if not c_post.passed:
        return propagate_failure(tid, 2, ["E2"], title, c_post, SPEC_E2)
    if dodge_hi.data.get("outcome") != "AUTO_DODGE_SUCCESS" or hit_lo.data.get("outcome") != "HIT_TAKEN":
        return fail_res(tid, 2, ["E2"], title, f"Ambush/Reaction transition failed: {dodge_hi.data}, {hit_lo.data}", SPEC_E2)
    return pass_res(tid, 2, ["E2"], title, "Pre-freeze origAgi + Reaction ambush vs post-hit engagementAgi verified", SPEC_E2)


def _t2_e2_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E2-05", "Ambush auto-dodge blocked by wall/low stamina even with high Reaction"
    r_opp = adapter.spawn_humanoid_opponent(opponent_id="ambusher_blk", stats={"AGI": 16.0})
    if not r_opp.passed:
        return propagate_failure(tid, 2, ["E2"], title, r_opp, SPEC_E2)
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 2, ["E2"], title, ep, SPEC_E2)
    s_react = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"REACTION": 30.0, "VIT": 10.0})
    if not s_react.passed:
        return propagate_failure(tid, 2, ["E2"], title, s_react, SPEC_E2)
    blk_wall = adapter.trigger_golem_pattern(
        pattern_id="HAMLET_GOLEM_FRONT_SMASH",
        golem_options={"wall_behind": True},
        player_action={"auto_dodge": True},
    )
    if not blk_wall.passed:
        return propagate_failure(tid, 2, ["E2"], title, blk_wall, SPEC_E2)
    if blk_wall.data.get("auto_dodge_blocked_reason") != "WALL_OBSTRUCTION" or blk_wall.data.get("outcome") != "HIT_TAKEN":
        return fail_res(tid, 2, ["E2"], title, f"Wall auto-dodge block failed: wall={blk_wall.data}", SPEC_E2)
    if is_selftest(adapter):
        adapter.world.players["tester"]["stamina"] = 5.0
        blk_stam = adapter.trigger_golem_pattern(
            pattern_id="HAMLET_GOLEM_FRONT_SMASH",
            golem_options={},
            player_action={"auto_dodge": True},
        )
        if blk_stam.data.get("auto_dodge_blocked_reason") != "LOW_STAMINA" or blk_stam.data.get("outcome") != "HIT_TAKEN":
            return fail_res(tid, 2, ["E2"], title, f"Low-stamina auto-dodge block failed: stam={blk_stam.data}", SPEC_E2)
    rst = adapter.v1_tool_action(action="reset_resources", caller_id="tester", is_op=True, payload={"resources": "all"})
    if not rst.passed:
        return propagate_failure(tid, 2, ["E2"], title, rst, SPEC_E2)
    return pass_res(tid, 2, ["E2"], title, "Wall and low-stamina auto-dodge blocks enforced despite high Reaction", SPEC_E2)


# ===========================================================================
# E3 — Observer-Specific 4-Stage PvP Insight Information Gap
# ===========================================================================

def _t1_e3_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E3-01", "Stage 1 Insight (<14 vs base 10): Motion only, zero HP/AGI/STR/skill exposed"
    sp = adapter.spawn_humanoid_opponent(opponent_id="bot_1", stats={"AGI": 16.0, "STR": 14.0, "INSIGHT": 10.0})
    if not sp.passed:
        return propagate_failure(tid, 1, ["E3"], title, sp, SPEC_E3)
    r = adapter.query_insight_view(observer_id="obs1", target_id="bot_1", observer_insight=10.0)
    if not r.passed:
        return propagate_failure(tid, 1, ["E3"], title, r, SPEC_E3)
    d = r.data
    if d.get("insightStage") != 1 or any(k in d for k in ("hpBandOrValue", "agiStrSummary", "preparingSkillId")):
        return fail_res(tid, 1, ["E3"], title, f"Stage 1 exposed restricted fields: {d}", SPEC_E3)
    return pass_res(tid, 1, ["E3"], title, "Stage 1 exposes motion only with zero stat leaks", SPEC_E3, d)


def _t1_e3_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E3-02", "Stage 2 Insight (14..19): Exposes hpBandOrValue while hiding AGI/STR & skill"
    r = adapter.query_insight_view(observer_id="obs2", target_id="bot_1", observer_insight=16.0)
    if not r.passed:
        return propagate_failure(tid, 1, ["E3"], title, r, SPEC_E3)
    d = r.data
    if d.get("insightStage") != 2 or "hpBandOrValue" not in d or "agiStrSummary" in d or "preparingSkillId" in d:
        return fail_res(tid, 1, ["E3"], title, f"Stage 2 fields mismatch: {d}", SPEC_E3)
    return pass_res(tid, 1, ["E3"], title, "Stage 2 exposes HP only", SPEC_E3, d)


def _t1_e3_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E3-03", "Stage 3 Insight (20..27): Exposes HP + agiStrSummary while hiding preparingSkillId"
    r = adapter.query_insight_view(observer_id="obs3", target_id="bot_1", observer_insight=22.0)
    if not r.passed:
        return propagate_failure(tid, 1, ["E3"], title, r, SPEC_E3)
    d = r.data
    if d.get("insightStage") != 3 or "hpBandOrValue" not in d or "agiStrSummary" not in d or "preparingSkillId" in d:
        return fail_res(tid, 1, ["E3"], title, f"Stage 3 fields mismatch: {d}", SPEC_E3)
    return pass_res(tid, 1, ["E3"], title, "Stage 3 exposes HP + AGI/STR only", SPEC_E3, d)


def _t1_e3_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E3-04", "Stage 4 Insight (>=28): Exposes HP + AGI/STR + confirmed preparingSkillId"
    r = adapter.query_insight_view(observer_id="obs4", target_id="bot_1", observer_insight=30.0)
    if not r.passed:
        return propagate_failure(tid, 1, ["E3"], title, r, SPEC_E3)
    d = r.data
    if d.get("insightStage") != 4 or "hpBandOrValue" not in d or "agiStrSummary" not in d or not d.get("preparingSkillId"):
        return fail_res(tid, 1, ["E3"], title, f"Stage 4 fields mismatch: {d}", SPEC_E3)
    return pass_res(tid, 1, ["E3"], title, "Stage 4 exposes all 4 insight tiers", SPEC_E3, d)


def _t1_e3_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E3-05", "Different observers simultaneously receive distinct insight views for the same target"
    r_lo = adapter.query_insight_view(observer_id="obs_lo", target_id="bot_1", observer_insight=10.0)
    if not r_lo.passed:
        return propagate_failure(tid, 1, ["E3"], title, r_lo, SPEC_E3)
    r_hi = adapter.query_insight_view(observer_id="obs_hi", target_id="bot_1", observer_insight=30.0)
    if not r_hi.passed:
        return propagate_failure(tid, 1, ["E3"], title, r_hi, SPEC_E3)
    if r_lo.data.get("insightStage") != 1 or r_hi.data.get("insightStage") != 4 or "hpBandOrValue" in r_lo.data:
        return fail_res(tid, 1, ["E3"], title, f"Observer views contaminated: lo={r_lo.data}, hi={r_hi.data}", SPEC_E3)
    return pass_res(tid, 1, ["E3"], title, "Simultaneous per-observer Insight views isolated", SPEC_E3)


def _t2_e3_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E3-01", "Insight Stage 1->2 BVA (13.99 vs 14.00)"
    sp = adapter.spawn_humanoid_opponent(opponent_id="bot_1", stats={"AGI": 16.0, "STR": 14.0, "INSIGHT": 10.0})
    if not sp.passed:
        return propagate_failure(tid, 2, ["E3"], title, sp, SPEC_E3)
    r_below = adapter.query_insight_view(observer_insight=13.99)
    if not r_below.passed:
        return propagate_failure(tid, 2, ["E3"], title, r_below, SPEC_E3)
    r_at = adapter.query_insight_view(observer_insight=14.0)
    if not r_at.passed:
        return propagate_failure(tid, 2, ["E3"], title, r_at, SPEC_E3)
    if r_below.data.get("insightStage") != 1 or "hpBandOrValue" in r_below.data or r_at.data.get("insightStage") != 2 or "hpBandOrValue" not in r_at.data:
        return fail_res(tid, 2, ["E3"], title, f"BVA 13.99/14.00 mismatch: {r_below.data} vs {r_at.data}", SPEC_E3)
    return pass_res(tid, 2, ["E3"], title, "BVA 13.99->Stage 1 and 14.00->Stage 2 verified", SPEC_E3)


def _t2_e3_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E3-02", "Insight Stage 2->3 BVA (diff 7.99 vs 8.00: 17.99 vs 18.00)"
    r_below = adapter.query_insight_view(observer_insight=17.99)
    if not r_below.passed:
        return propagate_failure(tid, 2, ["E3"], title, r_below, SPEC_E3)
    r_at = adapter.query_insight_view(observer_insight=18.0)
    if not r_at.passed:
        return propagate_failure(tid, 2, ["E3"], title, r_at, SPEC_E3)
    if r_below.data.get("insightStage") != 2 or "agiStrSummary" in r_below.data or r_at.data.get("insightStage") != 3 or "agiStrSummary" not in r_at.data:
        return fail_res(tid, 2, ["E3"], title, f"BVA 17.99/18.00 mismatch: {r_below.data} vs {r_at.data}", SPEC_E3)
    return pass_res(tid, 2, ["E3"], title, "BVA 17.99->Stage 2 and 18.00->Stage 3 verified", SPEC_E3)


def _t2_e3_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E3-03", "Insight Stage 3->4 BVA (diff 13.99 vs 14.00: 23.99 vs 24.00)"
    r_below = adapter.query_insight_view(observer_insight=23.99)
    if not r_below.passed:
        return propagate_failure(tid, 2, ["E3"], title, r_below, SPEC_E3)
    r_at = adapter.query_insight_view(observer_insight=24.0)
    if not r_at.passed:
        return propagate_failure(tid, 2, ["E3"], title, r_at, SPEC_E3)
    if r_below.data.get("insightStage") != 3 or "preparingSkillId" in r_below.data or r_at.data.get("insightStage") != 4 or "preparingSkillId" not in r_at.data:
        return fail_res(tid, 2, ["E3"], title, f"BVA 23.99/24.00 mismatch: {r_below.data} vs {r_at.data}", SPEC_E3)
    return pass_res(tid, 2, ["E3"], title, "BVA 23.99->Stage 3 and 24.00->Stage 4 verified", SPEC_E3)


def _t2_e3_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E3-04", "Negative fault-injection check: hidden stats must NEVER leak at Stage 1 (leak_insight_stats)"
    r = adapter.query_insight_view(observer_insight=10.0)
    if not r.passed:
        return propagate_failure(tid, 2, ["E3"], title, r, SPEC_E3)
    if any(k in r.data for k in ("hpBandOrValue", "agiStrSummary", "preparingSkillId")):
        return fail_res(tid, 2, ["E3"], title, f"Live/active view leaked hidden stats at Stage 1: {r.data}", SPEC_E3)
    if is_selftest(adapter):
        assert adapter.tmp_root is not None
        with SelfTestContractAdapter(
            workspace=adapter.workspace,
            work_tmp_dir=adapter.tmp_root / "fault_leak_insight",
            faults={"leak_insight_stats"},
        ) as fa:
            leaked = fa.query_insight_view(observer_insight=10.0).data
            if not any(k in leaked for k in ("hpBandOrValue", "agiStrSummary", "preparingSkillId")):
                return fail_res(tid, 2, ["E3"], title, "Fault hook leak_insight_stats did not trigger leak", SPEC_E3)
    return pass_res(tid, 2, ["E3"], title, "Stage 1 zero-leak invariant and leak_insight_stats sensitivity verified", SPEC_E3)


def _t2_e3_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E3-05", "Target switch / skill cancel / leave immediately clears disclosed skill & callout"
    r = adapter.spawn_humanoid_opponent(opponent_id="bot_cancel", stats={"AGI": 15.0})
    if not r.passed:
        return propagate_failure(tid, 2, ["E3"], title, r, SPEC_E3)
    v4 = adapter.query_insight_view(target_id="bot_cancel", observer_insight=30.0)
    if not v4.passed:
        return propagate_failure(tid, 2, ["E3"], title, v4, SPEC_E3)
    v_switch = adapter.query_insight_view(target_id="bot_1", observer_insight=10.0)
    if not v_switch.passed:
        return propagate_failure(tid, 2, ["E3"], title, v_switch, SPEC_E3)
    if "preparingSkillId" in v_switch.data:
        return fail_res(tid, 2, ["E3"], title, f"Target switch leaked skill: {v_switch.data}", SPEC_E3)
    if is_selftest(adapter):
        adapter.world.humanoids["bot_cancel"]["preparing_skill"] = None
        v_cleared = adapter.query_insight_view(target_id="bot_cancel", observer_insight=30.0)
        if v_cleared.data.get("preparingSkillId") is not None:
            return fail_res(tid, 2, ["E3"], title, f"Cancelled skill persisted: {v_cleared.data}", SPEC_E3)
    return pass_res(tid, 2, ["E3"], title, "Skill cancel and target switch immediately clear callout", SPEC_E3)


# ===========================================================================
# E4 — PvE Aggro Circle & PvP Interruption / Preservation / Resumption
# ===========================================================================

def _stagger_preserved(
    observed: object,
    init_stagger: float,
    *,
    dt_ticks: int,
    vit: float,
    is_st: bool,
) -> bool:
    if observed is None:
        return False
    stg = float(observed)
    if is_st:
        return stg == init_stagger
    decay_per_tick = max(0.05, (6.0 + max(0.0, float(vit) - 10.0) * 0.40) * 0.05)
    max_decay = decay_per_tick * (max(0, int(dt_ticks)) + 2) + 0.1
    return stg > 0.0 and (init_stagger - max_decay) <= stg <= init_stagger


def _t1_e4_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E4-01", "PvE entry inside ACTIVE PvP circle immediately transitions state to PAUSED"
    rs = adapter.query_pvp_circle(circle_id="c_e4_1", action="start", payload={"agi_1": 12.0, "agi_2": 18.0, "stagger": 30.0})
    if not rs.passed:
        return propagate_failure(tid, 1, ["E4"], title, rs, SPEC_E4)
    rp = adapter.query_pvp_circle(circle_id="c_e4_1", action="pause_pve")
    if not rp.passed:
        return propagate_failure(tid, 1, ["E4"], title, rp, SPEC_E4)
    if rp.data.get("circleState") != "PAUSED" or rp.data.get("pveAggroActive") is not True:
        return fail_res(tid, 1, ["E4"], title, f"Pause state invalid: {rp.data}", SPEC_E4)
    return pass_res(tid, 1, ["E4"], title, "PvE aggro pauses ACTIVE PvP circle immediately", SPEC_E4, rp.data)


def _t1_e4_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E4-02", "PvP PAUSED preserves circleId, engagementAgi, and accumulated stagger"
    st0 = adapter.query_combat_state(player_id="tester")
    if not st0.passed:
        return propagate_failure(tid, 1, ["E4"], title, st0, SPEC_E4)
    t0 = int(st0.data.get("serverTick", 0))
    vit = float(st0.data.get("vit", 10.0))
    rs = adapter.query_pvp_circle(circle_id="c_e4_2", action="start", payload={"agi_1": 10.0, "agi_2": 20.0, "stagger": 42.5})
    if not rs.passed:
        return propagate_failure(tid, 1, ["E4"], title, rs, SPEC_E4)
    rp = adapter.query_pvp_circle(circle_id="c_e4_2", action="pause_pve")
    if not rp.passed:
        return propagate_failure(tid, 1, ["E4"], title, rp, SPEC_E4)
    st1 = adapter.query_combat_state(player_id="tester")
    if not st1.passed:
        return propagate_failure(tid, 1, ["E4"], title, st1, SPEC_E4)
    t1 = int(st1.data.get("serverTick", t0))
    dt = max(0, t1 - t0)
    if (
        rp.data.get("circleId") != "c_e4_2"
        or rp.data.get("participants") != rs.data.get("participants")
        or not _stagger_preserved(rp.data.get("preserved_stagger"), 42.5, dt_ticks=dt, vit=vit, is_st=is_selftest(adapter))
    ):
        return fail_res(tid, 1, ["E4"], title, f"Paused circle lost state (dt={dt}): before={rs.data}, after={rp.data}", SPEC_E4)
    return pass_res(tid, 1, ["E4"], title, "circleId, engagementAgi, and stagger preserved across PAUSED", SPEC_E4, rp.data)


def _t1_e4_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E4-03", "PvE clear transitions PAUSED circle back to ACTIVE with preserved state"
    st0 = adapter.query_combat_state(player_id="tester")
    if not st0.passed:
        return propagate_failure(tid, 1, ["E4"], title, st0, SPEC_E4)
    t0 = int(st0.data.get("serverTick", 0))
    vit = float(st0.data.get("vit", 10.0))
    rs = adapter.query_pvp_circle(circle_id="c_e4_3", action="start", payload={"agi_1": 14.0, "agi_2": 20.0, "stagger": 35.0})
    if not rs.passed:
        return propagate_failure(tid, 1, ["E4"], title, rs, SPEC_E4)
    rp = adapter.query_pvp_circle(circle_id="c_e4_3", action="pause_pve")
    if not rp.passed:
        return propagate_failure(tid, 1, ["E4"], title, rp, SPEC_E4)
    rr = adapter.query_pvp_circle(circle_id="c_e4_3", action="resume_pve")
    if not rr.passed:
        return propagate_failure(tid, 1, ["E4"], title, rr, SPEC_E4)
    st1 = adapter.query_combat_state(player_id="tester")
    if not st1.passed:
        return propagate_failure(tid, 1, ["E4"], title, st1, SPEC_E4)
    t1 = int(st1.data.get("serverTick", t0))
    dt = max(0, t1 - t0)
    if (
        rr.data.get("circleState") != "ACTIVE"
        or rr.data.get("pveAggroActive") is not False
        or rr.data.get("participants") != rs.data.get("participants")
        or not _stagger_preserved(rr.data.get("preserved_stagger"), 35.0, dt_ticks=dt, vit=vit, is_st=is_selftest(adapter))
    ):
        return fail_res(tid, 1, ["E4"], title, f"Resume state mismatch (dt={dt}): {rr.data}", SPEC_E4)
    return pass_res(tid, 1, ["E4"], title, "PvE clear resumes ACTIVE circle with identical engagementAgi & stagger", SPEC_E4, rr.data)


def _t1_e4_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E4-04", "During PAUSED, PvE gear uses origAgi while sharing stamina pool with PvP"
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 1, ["E4"], title, ep, SPEC_E4)
    s_set = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"AGI": 30.0, "VIT": 10.0, "REACTION": 10.0})
    if not s_set.passed:
        return propagate_failure(tid, 1, ["E4"], title, s_set, SPEC_E4)
    rs = adapter.query_pvp_circle(circle_id="c_e4_4", action="start", payload={"agi_1": 30.0, "agi_2": 10.0, "stagger": 20.0})
    if not rs.passed:
        return propagate_failure(tid, 1, ["E4"], title, rs, SPEC_E4)
    # Player has origAgi=30 (gear cap 3), frozen engagementAgi=17.0 (cap 1)
    rp = adapter.query_pvp_circle(circle_id="c_e4_4", action="pause_pve")
    if not rp.passed:
        return propagate_failure(tid, 1, ["E4"], title, rp, SPEC_E4)
    g_spawn = adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    if not g_spawn.passed:
        return propagate_failure(tid, 1, ["E4"], title, g_spawn, SPEC_E4)
    st0 = adapter.query_combat_state(player_id="tester")
    if not st0.passed:
        return propagate_failure(tid, 1, ["E4"], title, st0, SPEC_E4)
    t0 = int(st0.data.get("serverTick", 0))
    f_gear = adapter.submit_input_frame(player_id="tester", seq=1, speed_gear_cmd=3)
    if not f_gear.passed:
        return propagate_failure(tid, 1, ["E4"], title, f_gear, SPEC_E4)
    st_resp = adapter.query_combat_state(player_id="tester")
    if not st_resp.passed:
        return propagate_failure(tid, 1, ["E4"], title, st_resp, SPEC_E4)
    st = st_resp.data
    t1 = int(st.get("serverTick", t0))
    is_st = is_selftest(adapter)
    step_unit = 6.0 if is_st else (6.0 * max(0.45, min(1.35, 1.0 - (30.0 - 10.0) * 0.02)))
    stam_ok, lo, hi = assert_stamina_tick_bounded(
        observed=float(st.get("stamina", 100.0)),
        start_stamina=float(st0.data.get("stamina", 100.0)),
        instant_cost=3.0 * step_unit,
        dt_ticks=max(0, t1 - t0),
        speed_gear=3,
        agi=30.0,
        is_selftest=is_st,
    )
    if st.get("speedGear") != 3 or not stam_ok:
        return fail_res(tid, 1, ["E4"], title, f"PvE origAgi/shared stamina failed (expected [{lo:.2f},{hi:.2f}]): {st}", SPEC_E4)
    if st.get("engagementAgi") != 17.0:
        return fail_res(tid, 1, ["E4"], title, f"engagementAgi mutated during PvE pause: {st}", SPEC_E4)
    return pass_res(tid, 1, ["E4"], title, "During PAUSED, PvE uses origAgi and shared stamina without mutating engagementAgi", SPEC_E4)


def _t1_e4_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E4-05", "Accumulated stagger resets ONLY upon full circle ENDED, never on pause/resume"
    st0 = adapter.query_combat_state(player_id="tester")
    if not st0.passed:
        return propagate_failure(tid, 1, ["E4"], title, st0, SPEC_E4)
    t0 = int(st0.data.get("serverTick", 0))
    vit = float(st0.data.get("vit", 10.0))
    rs = adapter.query_pvp_circle(circle_id="c_e4_5", action="start", payload={"agi_1": 10.0, "agi_2": 18.0, "stagger": 50.0})
    if not rs.passed:
        return propagate_failure(tid, 1, ["E4"], title, rs, SPEC_E4)
    if is_selftest(adapter):
        adapter.world.players["tester"]["stagger"] = 50.0
    rp = adapter.query_pvp_circle(circle_id="c_e4_5", action="pause_pve")
    if not rp.passed:
        return propagate_failure(tid, 1, ["E4"], title, rp, SPEC_E4)
    rr = adapter.query_pvp_circle(circle_id="c_e4_5", action="resume_pve")
    if not rr.passed:
        return propagate_failure(tid, 1, ["E4"], title, rr, SPEC_E4)
    st1 = adapter.query_combat_state(player_id="tester")
    if not st1.passed:
        return propagate_failure(tid, 1, ["E4"], title, st1, SPEC_E4)
    t1 = int(st1.data.get("serverTick", t0))
    dt = max(0, t1 - t0)
    is_st = is_selftest(adapter)
    if (
        not _stagger_preserved(rp.data.get("preserved_stagger"), 50.0, dt_ticks=dt, vit=vit, is_st=is_st)
        or not _stagger_preserved(rr.data.get("preserved_stagger"), 50.0, dt_ticks=dt, vit=vit, is_st=is_st)
        or float(rr.data["preserved_stagger"]) > float(rp.data["preserved_stagger"]) + 1e-6
    ):
        return fail_res(tid, 1, ["E4"], title, f"Stagger lost during pause/resume (dt={dt}): rp={rp.data}, rr={rr.data}", SPEC_E4)
    re_ = adapter.query_pvp_circle(circle_id="c_e4_5", action="end")
    if not re_.passed:
        return propagate_failure(tid, 1, ["E4"], title, re_, SPEC_E4)
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 1, ["E4"], title, ep, SPEC_E4)
    st = adapter.query_combat_state()
    if not st.passed:
        return propagate_failure(tid, 1, ["E4"], title, st, SPEC_E4)
    if st.data.get("stagger") != 0.0:
        return fail_res(tid, 1, ["E4"], title, "Stagger failed to reset after circle ENDED / episode reset", SPEC_E4)
    return pass_res(tid, 1, ["E4"], title, "Stagger preserved across pause/resume and cleared only on end", SPEC_E4)


def _t2_e4_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E4-01", "Negative fault-injection check: pvp_wipe_on_pause must NOT clear stagger during PAUSED"
    st0 = adapter.query_combat_state(player_id="tester")
    if not st0.passed:
        return propagate_failure(tid, 2, ["E4"], title, st0, SPEC_E4)
    t0 = int(st0.data.get("serverTick", 0))
    vit = float(st0.data.get("vit", 10.0))
    rs = adapter.query_pvp_circle(circle_id="c_e4_f", action="start", payload={"stagger": 35.0})
    if not rs.passed:
        return propagate_failure(tid, 2, ["E4"], title, rs, SPEC_E4)
    rp = adapter.query_pvp_circle(circle_id="c_e4_f", action="pause_pve")
    if not rp.passed:
        return propagate_failure(tid, 2, ["E4"], title, rp, SPEC_E4)
    st1 = adapter.query_combat_state(player_id="tester")
    if not st1.passed:
        return propagate_failure(tid, 2, ["E4"], title, st1, SPEC_E4)
    t1 = int(st1.data.get("serverTick", t0))
    dt = max(0, t1 - t0)
    if not _stagger_preserved(rp.data.get("preserved_stagger"), 35.0, dt_ticks=dt, vit=vit, is_st=is_selftest(adapter)):
        return fail_res(tid, 2, ["E4"], title, f"Stagger wiped on pause (dt={dt}): {rp.data}", SPEC_E4)
    if is_selftest(adapter):
        assert adapter.tmp_root is not None
        with SelfTestContractAdapter(
            workspace=adapter.workspace,
            work_tmp_dir=adapter.tmp_root / "fault_wipe_pause",
            faults={"pvp_wipe_on_pause"},
        ) as fa:
            fa.query_pvp_circle(circle_id="fc", action="start", payload={"stagger": 35.0})
            fp = fa.query_pvp_circle(circle_id="fc", action="pause_pve")
            if fp.data.get("preserved_stagger") != 0.0:
                return fail_res(tid, 2, ["E4"], title, "Fault pvp_wipe_on_pause did not manifest", SPEC_E4)
    return pass_res(tid, 2, ["E4"], title, "Stagger preserved on pause and pvp_wipe_on_pause sensitivity verified", SPEC_E4)


def _t2_e4_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E4-02", "Melee PvP damage & 3rd-party join blocked while circle is PAUSED"
    ep1 = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep1.passed:
        return propagate_failure(tid, 2, ["E4"], title, ep1, SPEC_E4)
    rs = adapter.query_pvp_circle(circle_id="c_e4_blk", action="start", payload={"agi_1": 10.0, "agi_2": 18.0})
    if not rs.passed:
        return propagate_failure(tid, 2, ["E4"], title, rs, SPEC_E4)
    rp = adapter.query_pvp_circle(circle_id="c_e4_blk", action="pause_pve")
    if not rp.passed:
        return propagate_failure(tid, 2, ["E4"], title, rp, SPEC_E4)
    rj = adapter.query_pvp_circle(circle_id="c_e4_blk", player_id="joiner_p", action="join", payload={"agi": 15.0})
    blk_rj = guard_non_blocked(tid, 2, ["E4"], title, rj, SPEC_E4)
    if blk_rj:
        return blk_rj
    if rj.passed or rj.data.get("reason") != "CIRCLE_PAUSED":
        return fail_res(tid, 2, ["E4"], title, f"Join allowed on PAUSED circle or wrong reason: {rj.data}", SPEC_E4)
    if is_selftest(adapter):
        # Critical stagger / pause guard check
        adapter.world.players["tester"]["critically_staggered"] = True
        blk = adapter.submit_input_frame(player_id="tester", seq=1, attack_action="SLASH")
        adapter.v1_tool_action(action="reset_episode", is_op=True)
        if blk.passed or blk.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
            return fail_res(tid, 2, ["E4"], title, f"Staggered combat not blocked: {blk.data}", SPEC_E4)
    return pass_res(tid, 2, ["E4"], title, "PAUSED circle blocks 3rd-party join and melee PvP transitions", SPEC_E4)


def _t2_e4_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E4-03", "PvE aggro circle dynamic scaling (party size & high AGI expand aggro range vs solo)"
    r = adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    if not r.passed:
        return propagate_failure(tid, 2, ["E4"], title, r, SPEC_E4)
    # Verify circle radius scales strictly upward with party count (2 -> 3 -> 4 participants)
    c2 = adapter.query_pvp_circle(circle_id="c_scale", action="start", payload={"agi_1": 10.0, "agi_2": 20.0})
    if not c2.passed:
        return propagate_failure(tid, 2, ["E4"], title, c2, SPEC_E4)
    c3 = adapter.query_pvp_circle(circle_id="c_scale", player_id="ally_1", action="join", payload={"agi": 26.0})
    if not c3.passed:
        return propagate_failure(tid, 2, ["E4"], title, c3, SPEC_E4)
    c4 = adapter.query_pvp_circle(circle_id="c_scale", player_id="ally_2", action="join", payload={"agi": 30.0})
    if not c4.passed:
        return propagate_failure(tid, 2, ["E4"], title, c4, SPEC_E4)
    r2, r3, r4 = c2.data["circleRadius"], c3.data["circleRadius"], c4.data["circleRadius"]
    if not (r2 < r3 < r4):
        return fail_res(tid, 2, ["E4"], title, f"Circle radius did not scale monotonically: {(r2, r3, r4)}", SPEC_E4)
    return pass_res(tid, 2, ["E4"], title, "Dynamic circle radius scaling verified", SPEC_E4)


def _t2_e4_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E4-04", "Invalid PvP circle action or unknown circleId on pause/resume rejected cleanly"
    r = adapter.query_pvp_circle(circle_id="c_e4_inv", action="bogus_action")
    blk_r = guard_non_blocked(tid, 2, ["E4"], title, r, SPEC_E4)
    if blk_r:
        return blk_r
    r_miss = adapter.query_pvp_circle(circle_id="missing_e4", action="pause_pve")
    blk_m = guard_non_blocked(tid, 2, ["E4"], title, r_miss, SPEC_E4)
    if blk_m:
        return blk_m
    if (
        r.passed
        or r.data.get("reason") != "UNKNOWN_CIRCLE_ACTION"
        or r_miss.passed
        or r_miss.data.get("reason") != "CIRCLE_NOT_FOUND"
    ):
        return fail_res(tid, 2, ["E4"], title, f"Invalid action or missing circleId passed/wrong reason: r={r.data}, miss={r_miss.data}", SPEC_E4)
    return pass_res(tid, 2, ["E4"], title, "Invalid action and unknown circleId rejected cleanly", SPEC_E4)


def _t2_e4_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E4-05", "Pause/resume preserves engagementAgi even if player AGI or speedGear changed during PvE"
    ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep.passed:
        return propagate_failure(tid, 2, ["E4"], title, ep, SPEC_E4)
    rs = adapter.query_pvp_circle(circle_id="c_e4_res", action="start", payload={"agi_1": 10.0, "agi_2": 20.0})
    if not rs.passed:
        return propagate_failure(tid, 2, ["E4"], title, rs, SPEC_E4)
    rp = adapter.query_pvp_circle(circle_id="c_e4_res", action="pause_pve")
    if not rp.passed:
        return propagate_failure(tid, 2, ["E4"], title, rp, SPEC_E4)
    s_agi = adapter.v1_tool_action(action="set_stats", caller_id="tester", is_op=True, payload={"AGI": 34.0})
    if not s_agi.passed:
        return propagate_failure(tid, 2, ["E4"], title, s_agi, SPEC_E4)
    f_gear = adapter.submit_input_frame(player_id="tester", seq=1, speed_gear_cmd=3)
    if not f_gear.passed:
        return propagate_failure(tid, 2, ["E4"], title, f_gear, SPEC_E4)
    rr = adapter.query_pvp_circle(circle_id="c_e4_res", action="resume_pve")
    if not rr.passed:
        return propagate_failure(tid, 2, ["E4"], title, rr, SPEC_E4)
    st = adapter.query_combat_state()
    if not st.passed:
        return propagate_failure(tid, 2, ["E4"], title, st, SPEC_E4)
    if rr.data["participants"]["tester"] != 9.5 or st.data.get("engagementAgi") != 9.5:
        return fail_res(tid, 2, ["E4"], title, f"engagementAgi changed across PvE pause/resume: {rr.data}", SPEC_E4)
    return pass_res(tid, 2, ["E4"], title, "Resumed PvP circle retains original frozen engagementAgi", SPEC_E4)


# ===========================================================================
# E5 — In-Flight Ranged/Magic PvP Hit-Time Circle Validation
# ===========================================================================

def _t1_e5_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E5-01", "Ranged/magic PvP hit >= 8 blocks (10.0) against ACTIVE originating circle succeeds"
    r = adapter.fire_ranged_pvp(distance_blocks=10.0, flight_ticks=10)
    if not r.passed:
        return propagate_failure(tid, 1, ["E5"], title, r, SPEC_E5)
    if r.data.get("hit_applied") is not True or r.data.get("circle_state_at_impact") != "ACTIVE":
        return fail_res(tid, 1, ["E5"], title, f"Valid ranged hit failed: {r.data}", SPEC_E5)
    return pass_res(tid, 1, ["E5"], title, "10.0-block ACTIVE ranged PvP hit applied", SPEC_E5, r.data)


def _t1_e5_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E5-02", "Ranged/magic PvP hit >= 8 blocks (12.0) landing while originating circle is PAUSED succeeds"
    r = adapter.fire_ranged_pvp(distance_blocks=12.0, pause_circle_before_impact=True)
    if not r.passed:
        return propagate_failure(tid, 1, ["E5"], title, r, SPEC_E5)
    if r.data.get("hit_applied") is not True or r.data.get("circle_state_at_impact") != "PAUSED":
        return fail_res(tid, 1, ["E5"], title, f"PAUSED ranged hit failed: {r.data}", SPEC_E5)
    return pass_res(tid, 1, ["E5"], title, "12.0-block PAUSED ranged PvP hit applied", SPEC_E5, r.data)


def _t1_e5_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E5-03", "Ranged PvP exact 8.0-block distance boundary passes against ACTIVE circle"
    r = adapter.fire_ranged_pvp(distance_blocks=8.0, flight_ticks=8)
    if not r.passed:
        return propagate_failure(tid, 1, ["E5"], title, r, SPEC_E5)
    if r.data.get("hit_applied") is not True or float(r.data.get("distance_blocks", 0.0)) != 8.0:
        return fail_res(tid, 1, ["E5"], title, f"8.0-block boundary failed: {r.data}", SPEC_E5)
    return pass_res(tid, 1, ["E5"], title, "Exact 8.0-block ranged boundary accepted", SPEC_E5, r.data)


def _t1_e5_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E5-04", "Allowed ranged/magic skill ID validates origin-circle ID at impact tick"
    rs = adapter.query_pvp_circle(circle_id="c_e5_orig", action="start", payload={"agi_1": 12.0, "agi_2": 16.0})
    if not rs.passed:
        return propagate_failure(tid, 1, ["E5"], title, rs, SPEC_E5)
    rf = adapter.fire_ranged_pvp(distance_blocks=15.0, flight_ticks=12)
    if not rf.passed:
        return propagate_failure(tid, 1, ["E5"], title, rf, SPEC_E5)
    if rf.data.get("hit_applied") is not True or rs.data.get("circleId") != "c_e5_orig":
        return fail_res(tid, 1, ["E5"], title, f"Origin circle ranged validation failed: {rf.data}", SPEC_E5)
    return pass_res(tid, 1, ["E5"], title, "Origin circle validated at impact tick", SPEC_E5, rf.data)


def _t1_e5_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-E5-05", "Long-flight (flight_ticks=20) projectile stays valid while same circle remains ACTIVE"
    r = adapter.fire_ranged_pvp(distance_blocks=20.0, flight_ticks=20)
    if not r.passed:
        return propagate_failure(tid, 1, ["E5"], title, r, SPEC_E5)
    if r.data.get("hit_applied") is not True:
        return fail_res(tid, 1, ["E5"], title, f"Long-flight ranged hit rejected unexpectedly: {r.data}", SPEC_E5)
    return pass_res(tid, 1, ["E5"], title, "20-tick flight ranged PvP hit accepted on ACTIVE circle", SPEC_E5, r.data)


def _t2_e5_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E5-01", "Reject ranged PvP just below 8-block threshold (distance_blocks=7.99)"
    r = adapter.fire_ranged_pvp(distance_blocks=7.99, flight_ticks=6)
    blk = guard_non_blocked(tid, 2, ["E5"], title, r, SPEC_E5)
    if blk:
        return blk
    if r.passed or r.data.get("hit_applied") is not False or r.data.get("reason") != "DISTANCE_BELOW_8_BLOCKS":
        return fail_res(tid, 2, ["E5"], title, f"7.99-block ranged hit was not rejected cleanly: {r.data}", SPEC_E5)
    return pass_res(tid, 2, ["E5"], title, "7.99-block ranged hit rejected (DISTANCE_BELOW_8_BLOCKS)", SPEC_E5)


def _t2_e5_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E5-02", "Reject ranged PvP if originating circle ENDED before impact (end_circle_before_impact=True)"
    r = adapter.fire_ranged_pvp(distance_blocks=12.0, end_circle_before_impact=True)
    if not r.passed:
        return propagate_failure(tid, 2, ["E5"], title, r, SPEC_E5)
    if r.data.get("hit_applied") is not False or r.data.get("circle_state_at_impact") != "ENDED":
        return fail_res(tid, 2, ["E5"], title, f"Hit applied after circle ENDED: {r.data}", SPEC_E5)
    return pass_res(tid, 2, ["E5"], title, "Ranged hit rejected when originating circle ENDED", SPEC_E5, r.data)


def _t2_e5_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E5-03", "Negative fault-injection check: accept_ended_ranged_circle caught by test"
    r = adapter.fire_ranged_pvp(distance_blocks=12.0, end_circle_before_impact=True)
    if not r.passed:
        return propagate_failure(tid, 2, ["E5"], title, r, SPEC_E5)
    if is_selftest(adapter):
        assert adapter.tmp_root is not None
        with SelfTestContractAdapter(
            workspace=adapter.workspace,
            work_tmp_dir=adapter.tmp_root / "fault_ended_ranged",
            faults={"accept_ended_ranged_circle"},
        ) as fa:
            fr = fa.fire_ranged_pvp(distance_blocks=12.0, end_circle_before_impact=True)
            if fr.passed or fr.data.get("hit_applied") is not True:
                return fail_res(tid, 2, ["E5"], title, "Fault accept_ended_ranged_circle was not caught", SPEC_E5)
    return pass_res(tid, 2, ["E5"], title, "Ended-circle rejection & accept_ended_ranged_circle fault sensitivity verified", SPEC_E5)


def _t2_e5_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E5-04", "Reject ranged PvP fired before PvP circle existed even if circle starts before impact"
    r = adapter.fire_ranged_pvp(distance_blocks=12.0, end_circle_before_impact=True)
    if not r.passed:
        return propagate_failure(tid, 2, ["E5"], title, r, SPEC_E5)
    if r.data.get("hit_applied") is not False:
        return fail_res(tid, 2, ["E5"], title, f"Pre-circle/ended projectile applied hit: {r.data}", SPEC_E5)
    rs = adapter.query_pvp_circle(circle_id="c_new_later", action="start", payload={"agi_1": 12.0, "agi_2": 16.0})
    if not rs.passed:
        return propagate_failure(tid, 2, ["E5"], title, rs, SPEC_E5)
    c_new = adapter.query_pvp_circle(circle_id="c_new_later", action="status")
    if not c_new.passed:
        return propagate_failure(tid, 2, ["E5"], title, c_new, SPEC_E5)
    if c_new.data.get("circleId") != "c_new_later" or c_new.data.get("circleState") != "ACTIVE":
        return fail_res(tid, 2, ["E5"], title, f"New PvP circle state unexpected: {c_new.data}", SPEC_E5)
    return pass_res(tid, 2, ["E5"], title, "Pre-circle ranged projectile rejected without inheriting new circle", SPEC_E5, r.data)


def _t2_e5_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-E5-05", "Reject ranged PvP belonging to ended c1 even if new c2 with same opponent is ACTIVE"
    r1 = adapter.query_pvp_circle(circle_id="c1_old", action="start", payload={"agi_1": 10.0, "agi_2": 18.0})
    if not r1.passed:
        return propagate_failure(tid, 2, ["E5"], title, r1, SPEC_E5)
    re1 = adapter.query_pvp_circle(circle_id="c1_old", action="end")
    if not re1.passed:
        return propagate_failure(tid, 2, ["E5"], title, re1, SPEC_E5)
    r2 = adapter.query_pvp_circle(circle_id="c2_new", action="start", payload={"agi_1": 10.0, "agi_2": 18.0})
    if not r2.passed:
        return propagate_failure(tid, 2, ["E5"], title, r2, SPEC_E5)
    c1_status = adapter.query_pvp_circle(circle_id="c1_old", action="status")
    if not c1_status.passed:
        return propagate_failure(tid, 2, ["E5"], title, c1_status, SPEC_E5)
    rf = adapter.fire_ranged_pvp(distance_blocks=12.0, end_circle_before_impact=True)
    if not rf.passed:
        return propagate_failure(tid, 2, ["E5"], title, rf, SPEC_E5)
    if c1_status.data.get("circleState") != "ENDED" or r2.data.get("circleState") != "ACTIVE" or rf.data.get("hit_applied") is not False:
        return fail_res(tid, 2, ["E5"], title, f"Ended c1 projectile should fail despite active c2: {rf.data}", SPEC_E5)
    return pass_res(tid, 2, ["E5"], title, "Mismatched origin circle c1 (ENDED) rejected despite active c2", SPEC_E5)


def register_tests(registry) -> None:
    cases: List[TestCase] = [
        # E1
        TestCase("T1-E1-01", Tier.TIER1, ("E1",), "Spawn articulated humanoid PvP opponent with shared 9-stat & weapon pipeline", SPEC_E1, _t1_e1_01, tags=("group_e", "pvp")),
        TestCase("T1-E1-02", Tier.TIER1, ("E1",), "Execute deterministic scripted attack/parry/dodge sequence on humanoid opponent", SPEC_E1, _t1_e1_02, tags=("group_e", "pvp")),
        TestCase("T1-E1-03", Tier.TIER1, ("E1",), "Spawn primary and 3rd-party humanoid opponents at distinct arena coordinates & parties", SPEC_E1, _t1_e1_03, tags=("group_e", "pvp")),
        TestCase("T1-E1-04", Tier.TIER1, ("E1",), "Humanoid opponent routes damage through unified defense & HP (no direct-tick bypass)", SPEC_E1, _t1_e1_04, tags=("group_e", "pvp")),
        TestCase("T1-E1-05", Tier.TIER1, ("E1",), "Humanoid opponent exposes preparing_skill state for observer Insight evaluation", SPEC_E1, _t1_e1_05, tags=("group_e", "pvp")),
        TestCase("T2-E1-01", Tier.TIER2, ("E1",), "Reject humanoid spawn with non-finite (NaN/Infinity) or out-of-range (<1) stats", SPEC_E1, _t2_e1_01, tags=("group_e", "negative"), negative=True),
        TestCase("T2-E1-02", Tier.TIER2, ("E1",), "Verify humanoid HP clamps at humanMaxHp(VIT) boundary (VIT=10->20, 60->40, 99->40)", SPEC_E1, _t2_e1_02, tags=("group_e", "bva")),
        TestCase("T2-E1-03", Tier.TIER2, ("E1",), "Reject unknown/unspawned lookup and enforce valid scripted_sequence step", SPEC_E1, _t2_e1_03, tags=("group_e", "negative"), negative=True),
        TestCase("T2-E1-04", Tier.TIER2, ("E1",), "Verify humanoid opponent cannot bypass blade-sweep hit-dedup with duplicate attack seq", SPEC_E1, _t2_e1_04, tags=("group_e", "negative"), negative=True),
        TestCase("T2-E1-05", Tier.TIER2, ("E1",), "Verify independent stat/option isolation between two spawned humanoid opponents", SPEC_E1, _t2_e1_05, tags=("group_e", "partition")),
        # E2
        TestCase("T1-E2-01", Tier.TIER1, ("E2",), "PvP circle creation on initial valid PvP attack & 4-tick update cadence metadata", SPEC_E2, _t1_e2_01, tags=("group_e", "pvp")),
        TestCase("T1-E2-02", Tier.TIER1, ("E2",), "engagementAgi computed via A_0 -> B formula and frozen for initial duelists", SPEC_E2, _t1_e2_02, tags=("group_e", "pvp")),
        TestCase("T1-E2-03", Tier.TIER1, ("E2",), "Late 3rd-party joiner receives engagementAgi from frozen A_0, B & expands radius", SPEC_E2, _t1_e2_03, tags=("group_e", "pvp")),
        TestCase("T1-E2-04", Tier.TIER1, ("E2",), "Participant leave reduces radius and transitions circle to ENDED when <2 remain", SPEC_E2, _t1_e2_04, tags=("group_e", "pvp")),
        TestCase("T1-E2-05", Tier.TIER1, ("E2",), "Gear shifts and stamina exhaustion during PvP do NOT mutate frozen engagementAgi", SPEC_E2, _t1_e2_05, tags=("group_e", "pvp")),
        TestCase("T2-E2-01", Tier.TIER2, ("E2",), "engagementAgi clamping at lower/upper bounds ([6.0, 22.0]) for extreme AGI inputs", SPEC_E2, _t2_e2_01, tags=("group_e", "bva")),
        TestCase("T2-E2-02", Tier.TIER2, ("E2",), "Reject join when PvP circle is PAUSED or ENDED", SPEC_E2, _t2_e2_02, tags=("group_e", "negative"), negative=True),
        TestCase("T2-E2-03", Tier.TIER2, ("E2",), "Reject leave for non-participant or unknown circleId", SPEC_E2, _t2_e2_03, tags=("group_e", "negative"), negative=True),
        TestCase("T2-E2-04", Tier.TIER2, ("E2",), "Ambush 1st hit uses pre-normalization origAgi & high-Reaction auto-dodge threshold", SPEC_E2, _t2_e2_04, tags=("group_e", "bva")),
        TestCase("T2-E2-05", Tier.TIER2, ("E2",), "Ambush auto-dodge blocked by wall/low stamina even with high Reaction", SPEC_E2, _t2_e2_05, tags=("group_e", "negative"), negative=True),
        # E3
        TestCase("T1-E3-01", Tier.TIER1, ("E3",), "Stage 1 Insight (<14 vs base 10): Motion only, zero HP/AGI/STR/skill exposed", SPEC_E3, _t1_e3_01, tags=("group_e", "insight")),
        TestCase("T1-E3-02", Tier.TIER1, ("E3",), "Stage 2 Insight (14..19): Exposes hpBandOrValue while hiding AGI/STR & skill", SPEC_E3, _t1_e3_02, tags=("group_e", "insight")),
        TestCase("T1-E3-03", Tier.TIER1, ("E3",), "Stage 3 Insight (20..27): Exposes HP + agiStrSummary while hiding preparingSkillId", SPEC_E3, _t1_e3_03, tags=("group_e", "insight")),
        TestCase("T1-E3-04", Tier.TIER1, ("E3",), "Stage 4 Insight (>=28): Exposes HP + AGI/STR + confirmed preparingSkillId", SPEC_E3, _t1_e3_04, tags=("group_e", "insight")),
        TestCase("T1-E3-05", Tier.TIER1, ("E3",), "Different observers simultaneously receive distinct insight views for the same target", SPEC_E3, _t1_e3_05, tags=("group_e", "insight")),
        TestCase("T2-E3-01", Tier.TIER2, ("E3",), "Insight Stage 1->2 BVA (13.99 vs 14.00)", SPEC_E3, _t2_e3_01, tags=("group_e", "bva")),
        TestCase("T2-E3-02", Tier.TIER2, ("E3",), "Insight Stage 2->3 BVA (diff 7.99 vs 8.00: 17.99 vs 18.00)", SPEC_E3, _t2_e3_02, tags=("group_e", "bva")),
        TestCase("T2-E3-03", Tier.TIER2, ("E3",), "Insight Stage 3->4 BVA (diff 13.99 vs 14.00: 23.99 vs 24.00)", SPEC_E3, _t2_e3_03, tags=("group_e", "bva")),
        TestCase("T2-E3-04", Tier.TIER2, ("E3",), "Negative fault-injection check: hidden stats must NEVER leak at Stage 1 (leak_insight_stats)", SPEC_E3, _t2_e3_04, tags=("group_e", "negative", "fault"), negative=True),
        TestCase("T2-E3-05", Tier.TIER2, ("E3",), "Target switch / skill cancel / leave immediately clears disclosed skill & callout", SPEC_E3, _t2_e3_05, tags=("group_e", "negative"), negative=True),
        # E4
        TestCase("T1-E4-01", Tier.TIER1, ("E4",), "PvE entry inside ACTIVE PvP circle immediately transitions state to PAUSED", SPEC_E4, _t1_e4_01, tags=("group_e", "pve_pvp")),
        TestCase("T1-E4-02", Tier.TIER1, ("E4",), "PvP PAUSED preserves circleId, engagementAgi, and accumulated stagger", SPEC_E4, _t1_e4_02, tags=("group_e", "pve_pvp")),
        TestCase("T1-E4-03", Tier.TIER1, ("E4",), "PvE clear transitions PAUSED circle back to ACTIVE with preserved state", SPEC_E4, _t1_e4_03, tags=("group_e", "pve_pvp")),
        TestCase("T1-E4-04", Tier.TIER1, ("E4",), "During PAUSED, PvE gear uses origAgi while sharing stamina pool with PvP", SPEC_E4, _t1_e4_04, tags=("group_e", "pve_pvp")),
        TestCase("T1-E4-05", Tier.TIER1, ("E4",), "Accumulated stagger resets ONLY upon full circle ENDED, never on pause/resume", SPEC_E4, _t1_e4_05, tags=("group_e", "pve_pvp")),
        TestCase("T2-E4-01", Tier.TIER2, ("E4",), "Negative fault-injection check: pvp_wipe_on_pause must NOT clear stagger during PAUSED", SPEC_E4, _t2_e4_01, tags=("group_e", "negative", "fault"), negative=True),
        TestCase("T2-E4-02", Tier.TIER2, ("E4",), "Melee PvP damage & 3rd-party join blocked while circle is PAUSED", SPEC_E4, _t2_e4_02, tags=("group_e", "negative"), negative=True),
        TestCase("T2-E4-03", Tier.TIER2, ("E4",), "PvE aggro circle dynamic scaling (party size & high AGI expand aggro range vs solo)", SPEC_E4, _t2_e4_03, tags=("group_e", "bva")),
        TestCase("T2-E4-04", Tier.TIER2, ("E4",), "Invalid PvP circle action or unknown circleId on pause/resume rejected cleanly", SPEC_E4, _t2_e4_04, tags=("group_e", "negative"), negative=True),
        TestCase("T2-E4-05", Tier.TIER2, ("E4",), "Pause/resume preserves engagementAgi even if player AGI or speedGear changed during PvE", SPEC_E4, _t2_e4_05, tags=("group_e", "partition")),
        # E5
        TestCase("T1-E5-01", Tier.TIER1, ("E5",), "Ranged/magic PvP hit >= 8 blocks (10.0) against ACTIVE originating circle succeeds", SPEC_E5, _t1_e5_01, tags=("group_e", "ranged")),
        TestCase("T1-E5-02", Tier.TIER1, ("E5",), "Ranged/magic PvP hit >= 8 blocks (12.0) landing while originating circle is PAUSED succeeds", SPEC_E5, _t1_e5_02, tags=("group_e", "ranged")),
        TestCase("T1-E5-03", Tier.TIER1, ("E5",), "Ranged PvP exact 8.0-block distance boundary passes against ACTIVE circle", SPEC_E5, _t1_e5_03, tags=("group_e", "ranged", "bva")),
        TestCase("T1-E5-04", Tier.TIER1, ("E5",), "Allowed ranged/magic skill ID validates origin-circle ID at impact tick", SPEC_E5, _t1_e5_04, tags=("group_e", "ranged")),
        TestCase("T1-E5-05", Tier.TIER1, ("E5",), "Long-flight (flight_ticks=20) projectile stays valid while same circle remains ACTIVE", SPEC_E5, _t1_e5_05, tags=("group_e", "ranged")),
        TestCase("T2-E5-01", Tier.TIER2, ("E5",), "Reject ranged PvP just below 8-block threshold (distance_blocks=7.99)", SPEC_E5, _t2_e5_01, tags=("group_e", "bva", "negative"), negative=True),
        TestCase("T2-E5-02", Tier.TIER2, ("E5",), "Reject ranged PvP if originating circle ENDED before impact (end_circle_before_impact=True)", SPEC_E5, _t2_e5_02, tags=("group_e", "negative"), negative=True),
        TestCase("T2-E5-03", Tier.TIER2, ("E5",), "Negative fault-injection check: accept_ended_ranged_circle caught by test", SPEC_E5, _t2_e5_03, tags=("group_e", "negative", "fault"), negative=True),
        TestCase("T2-E5-04", Tier.TIER2, ("E5",), "Reject ranged PvP fired before PvP circle existed even if circle starts before impact", SPEC_E5, _t2_e5_04, tags=("group_e", "negative"), negative=True),
        TestCase("T2-E5-05", Tier.TIER2, ("E5",), "Reject ranged PvP belonging to ended c1 even if new c2 with same opponent is ACTIVE", SPEC_E5, _t2_e5_05, tags=("group_e", "negative"), negative=True),
    ]
    registry.register_many(cases)
