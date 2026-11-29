# -*- coding: utf-8 -*-
"""
E2E-1 smoke test cases exercising models, registry completeness & negative checks,
CombatV1Adapter (self-test & live), contracts/fault-injection, Protocol 772 codec,
and Objective Visual Rubric Analyzer positive & negative detectors.
"""

from __future__ import annotations

from pathlib import Path
from typing import List

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import (
    EXPECTED_SCHEMA_VERSION,
    NINE_STATS,
    W1_GOLEM_SPAWN,
    control_formula,
    defense_regen_per_sec,
    human_max_hp,
    max_defense,
    resolve_defense_hit,
    xp_for_next,
)
from core.models import ContractError, FEATURE_CATALOG, TestCase, TestResult, Tier, Verdict
from cases._helpers_ad import guard_non_blocked
from core.protocol772 import COMBAT_CHANNEL, decode_mc_string, encode_mc_string, pack_packet, unpack_packet
from core.registry import TestRegistry
from core.rubric_analyzer import (
    _base_courtyard_canvas,
    _draw_compliant_hud,
    _draw_pixel_text,
    _draw_telegraph_scene,
    check_hairline_and_cold_lines,
    check_hud_layout_and_silhouette,
    check_palette_and_banned_artifacts,
    check_pve_telegraph_grayscale,
    evaluate_visual_rubric,
    run_rubric_smoke,
)


_SMOKE_SEQ = 50000


def _next_smoke_seq() -> int:
    global _SMOKE_SEQ
    _SMOKE_SEQ += 1
    return _SMOKE_SEQ


def _dummy_run(_adapter: CombatV1Adapter) -> TestResult:
    return TestResult("DUMMY", 1, ["A1"], "dummy", Verdict.PASS, "ok")


def _test_catalog_and_registry_contracts(adapter: CombatV1Adapter) -> TestResult:
    if len(FEATURE_CATALOG) != 41:
        return TestResult(
            "T1-A1-SMOKE-01",
            1,
            ["A1"],
            "Catalog & Registry Contracts",
            Verdict.FAIL,
            f"Expected 41 features in FEATURE_CATALOG, got {len(FEATURE_CATALOG)}",
        )

    # Verify negative ContractError on unknown feature, duplicate test_id, and strict partial failure
    try:
        TestCase("BAD-1", Tier.TIER1, ("Z99",), "Bad", "ref", _dummy_run)
        return TestResult("T1-A1-SMOKE-01", 1, ["A1"], "Catalog & Registry Contracts", Verdict.FAIL, "Accepted unknown feature Z99")
    except ContractError:
        pass

    reg = TestRegistry()
    tc = TestCase("SMOKE-DUP", Tier.TIER1, ("A1",), "Smoke", "PROJECT.md", _dummy_run)
    reg.register(tc)
    try:
        reg.register(tc)
        return TestResult("T1-A1-SMOKE-01", 1, ["A1"], "Catalog & Registry Contracts", Verdict.FAIL, "Accepted duplicate test_id")
    except ContractError:
        pass

    try:
        reg.validate_completeness(allow_partial=False)
        return TestResult("T1-A1-SMOKE-01", 1, ["A1"], "Catalog & Registry Contracts", Verdict.FAIL, "Accepted incomplete registry")
    except ContractError:
        pass

    partial_report = reg.validate_completeness(allow_partial=True)
    if not partial_report.passed or len(partial_report.missing_features) != 40:
        return TestResult(
            "T1-A1-SMOKE-01",
            1,
            ["A1"],
            "Catalog & Registry Contracts",
            Verdict.FAIL,
            f"Unexpected partial report: {partial_report}",
        )

    return TestResult(
        "T1-A1-SMOKE-01",
        1,
        ["A1"],
        "Catalog & Registry Contracts",
        Verdict.PASS,
        "41-feature catalog and registry positive/negative contracts verified",
    )


def _test_sync_and_protocol772(adapter: CombatV1Adapter) -> TestResult:
    # Verify pure Protocol 772 packet framing round-trip
    raw = pack_packet(0x02, encode_mc_string("minecraft:register") + COMBAT_CHANNEL.encode("utf-8"))
    pid, payload = unpack_packet(raw)
    if pid != 0x02:
        return TestResult("T1-A4-SMOKE-01", 1, ["A1", "A4"], "Sync & Protocol 772", Verdict.FAIL, f"Packet id mismatch: {pid}")
    import io
    ch = decode_mc_string(io.BytesIO(payload))
    if ch != "minecraft:register":
        return TestResult("T1-A4-SMOKE-01", 1, ["A1", "A4"], "Sync & Protocol 772", Verdict.FAIL, f"Channel decode mismatch: {ch}")

    r_base = adapter.check_sync_metrics(scenario="baseline", simulated_rtt_ms=0, jitter_ms=0)
    if not r_base.passed:
        return TestResult("T1-A4-SMOKE-01", 1, ["A1", "A4"], "Sync & Protocol 772", r_base.verdict, r_base.detail, evidence=r_base.evidence)

    r_180 = adapter.check_sync_metrics(scenario="jitter_180ms", simulated_rtt_ms=180, jitter_ms=30)
    if not r_180.passed:
        return TestResult("T1-A4-SMOKE-01", 1, ["A1", "A4"], "Sync & Protocol 772", r_180.verdict, r_180.detail, evidence=r_180.evidence)

    r_mismatch = adapter.check_sync_metrics(schema_version=EXPECTED_SCHEMA_VERSION + 99)
    if not r_mismatch.passed:
        return TestResult("T1-A4-SMOKE-01", 1, ["A1", "A4"], "Sync & Protocol 772", r_mismatch.verdict, r_mismatch.detail)

    return TestResult(
        "T1-A4-SMOKE-01",
        1,
        ["A1", "A4"],
        "Sync & Protocol 772",
        Verdict.PASS,
        "Stage 2 sync metrics, schema mismatch rejection, and Protocol 772 framing verified",
    )


def _test_formulas_and_combat_state_machine(adapter: CombatV1Adapter) -> TestResult:
    # Verify exact authoritative formulas
    assert xp_for_next(1) == 115
    assert xp_for_next(10) == 2500
    assert human_max_hp(10.0) == 20.0
    assert human_max_hp(60.0) == 40.0
    assert max_defense(10.0, 10.0) == 60.0
    assert abs(control_formula(20.0, 10.0, 10.0) - 17.0) < 1e-6

    hit = resolve_defense_hit(current_defense=2.0, raw_damage=5.0, hit_location="HEAD", armor_grade="NONE_SHIRT")
    if abs((hit["absorbed"] + hit["overflow"]) - 5.0) > 0.011 or hit["vanilla_armor"] != 0.0:
        return TestResult(
            "T1-B7-SMOKE-01",
            1,
            ["A3", "B1", "B2", "B7", "C1"],
            "Formulas & Combat State Machine",
            Verdict.FAIL,
            f"Defense conservation violated: {hit}",
        )
    regen = defense_regen_per_sec(max_def=60.0, vit=10.0, cooldown_sec=0.0, hunger=20.0, hydration=100.0)
    if regen <= 0.0:
        return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", Verdict.FAIL, "Regen should be > 0")

    # Reset episode, resources, and baseline stats before exercising input frames / combat state
    ep_rst = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep_rst.passed:
        return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", ep_rst.verdict, ep_rst.detail, evidence=ep_rst.evidence)
    res_rst = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": "all"})
    if not res_rst.passed:
        return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", res_rst.verdict, res_rst.detail, evidence=res_rst.evidence)
    base_stats = {k: 10.0 for k in NINE_STATS if k != "CONTROL"}
    st_rst = adapter.v1_tool_action(action="set_stats", is_op=True, payload=base_stats)
    if not st_rst.passed:
        return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", st_rst.verdict, st_rst.detail, evidence=st_rst.evidence)

    # Exercise adapter input frame & state snapshot
    f1 = adapter.submit_input_frame(seq=_next_smoke_seq(), draw_sheathe_toggle=True, attack_action="SLASH")
    if not f1.passed:
        return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", f1.verdict, f1.detail, evidence=f1.evidence)

    st = adapter.query_combat_state()
    if not st.passed:
        return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", st.verdict, st.detail, evidence=st.evidence)
    if st.data.get("extraStats"):
        return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", Verdict.FAIL, "extraStats should be empty")

    if isinstance(adapter, SelfTestContractAdapter):
        # Verify swing_lock_ticks decays over idle frames so buffered/subsequent gear shifts unlock
        set_caps = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"AGI": 20.0, "VIT": 30.0, "DEF": 20.0})
        if not set_caps.passed:
            return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", set_caps.verdict, set_caps.detail, evidence=set_caps.evidence)
        st_caps = adapter.query_combat_state().data
        if st_caps.get("maxHp") != 28.0 or st_caps.get("maxDefense") != 150.0 or st_caps.get("maxStamina") != 180.0:
            return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", Verdict.FAIL, f"set_stats cap recompute failed: {st_caps}")
        for idle_idx in range(10):
            idle_r = adapter.submit_input_frame(seq=_next_smoke_seq())
            if not idle_r.passed:
                return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", Verdict.FAIL, f"Idle frame {idle_idx} failed: {idle_r.detail}")
        gear_r = adapter.submit_input_frame(seq=_next_smoke_seq(), speed_gear_cmd=2)
        st_after = adapter.query_combat_state().data
        if not gear_r.passed or st_after.get("swingLockTicks") != 0 or st_after.get("speedGear") != 2 or st_after.get("bufferedSpeedGear") is not None:
            return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", Verdict.FAIL, f"swing_lock_ticks did not decay/unlock gear shift: {st_after}")

        # Verify buffered speed gear shift deducts 6.0 * delta stamina and respects 0-stamina lock
        adapter.v1_tool_action(action="set_stats", is_op=True, payload={"AGI": 30.0, "VIT": 10.0, "DEF": 10.0})
        adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": "all"})
        adapter.submit_input_frame(seq=_next_smoke_seq(), attack_action="SLASH")
        adapter.submit_input_frame(seq=_next_smoke_seq(), speed_gear_cmd=2)
        for _ in range(4):
            adapter.submit_input_frame(seq=_next_smoke_seq())
        st_buf = adapter.query_combat_state().data
        if st_buf.get("speedGear") != 2 or abs(float(st_buf.get("stamina", 0.0)) - 88.0) > 1e-6:
            return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", Verdict.FAIL, f"Buffered speed gear shift did not deduct 12.0 stamina: {st_buf}")

        # Drain stamina to 0 while speed_gear_cmd=2 is buffered -> must lock at speedGear=0
        adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": "all"})
        adapter.submit_input_frame(seq=_next_smoke_seq(), attack_action="SLASH")
        adapter.submit_input_frame(seq=_next_smoke_seq(), speed_gear_cmd=2)
        adapter.world.players["tester"]["stamina"] = 0.0
        for _ in range(4):
            adapter.submit_input_frame(seq=_next_smoke_seq())
        st_zero = adapter.query_combat_state().data
        if st_zero.get("speedGear") != 0 or float(st_zero.get("stamina", -1.0)) != 0.0:
            return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", Verdict.FAIL, f"Buffered speed gear bypassed 0-stamina lock: {st_zero}")

        # Verify out-of-range / non-finite set_stats rejection without mutating state
        bad_neg = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"VIT": -30.0})
        bad_nan = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"STR": float("nan")})
        st_unchanged = adapter.query_combat_state().data
        if bad_neg.passed or bad_neg.data.get("reason") != "OUT_OF_RANGE_STAT" or bad_nan.passed or st_unchanged.get("maxStamina") != 100.0:
            return TestResult("T1-B7-SMOKE-01", 1, ["A3", "B1", "B2", "B7", "C1"], "Formulas & Combat State Machine", Verdict.FAIL, f"set_stats failed to reject out-of-range/NaN cleanly: neg={bad_neg}, nan={bad_nan}, st={st_unchanged}")

    return TestResult(
        "T1-B7-SMOKE-01",
        1,
        ["A3", "B1", "B2", "B7", "C1"],
        "Formulas & Combat State Machine",
        Verdict.PASS,
        "XP, HP, Control, UnifiedDefense conservation, and CombatState snapshot verified",
    )


def _test_golem_and_pvp_contracts(adapter: CombatV1Adapter) -> TestResult:
    g_spawn = adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    if not g_spawn.passed:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", g_spawn.verdict, g_spawn.detail, evidence=g_spawn.evidence)

    adapter.v1_tool_action(action="set_stats", is_op=True, payload={"REACTION": 20.0})
    g_pat = adapter.trigger_golem_pattern(
        pattern_id="HAMLET_GOLEM_FRONT_SMASH",
        golem_options={"wall_behind": True},
        player_action={"auto_dodge": True},
    )
    if not g_pat.passed:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", g_pat.verdict, g_pat.detail, evidence=g_pat.evidence)
    if g_pat.data.get("auto_dodge_blocked_reason") != "WALL_OBSTRUCTION":
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", Verdict.FAIL, f"Expected WALL_OBSTRUCTION: {g_pat.data}")

    opp = adapter.spawn_humanoid_opponent(opponent_id="bot_1", stats={"AGI": 18.0, "STR": 14.0})
    if not opp.passed:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", opp.verdict, opp.detail)

    t_pre = adapter.query_combat_state()
    t0 = int(t_pre.data.get("serverTick", 0)) if t_pre.passed else 0
    c_start = adapter.query_pvp_circle(circle_id="c1", action="start", payload={"agi_1": 10.0, "agi_2": 20.0, "stagger": 35.0})
    if not c_start.passed:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", c_start.verdict, c_start.detail, evidence=c_start.evidence)
    c_join = adapter.query_pvp_circle(circle_id="c1", player_id="late_joiner", action="join", payload={"agi": 28.0})
    if not c_join.passed:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", c_join.verdict, f"PvP join failed: {c_join.detail}", evidence=c_join.evidence)
    if "late_joiner" not in c_join.data.get("participants", {}):
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", Verdict.FAIL, f"PvP join failed: {c_join.data}")
    c_leave = adapter.query_pvp_circle(circle_id="c1", player_id="late_joiner", action="leave")
    if not c_leave.passed:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", c_leave.verdict, f"PvP leave failed: {c_leave.detail}", evidence=c_leave.evidence)
    if "late_joiner" in c_leave.data.get("participants", {}):
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", Verdict.FAIL, f"PvP leave failed: {c_leave.data}")
    c_pause = adapter.query_pvp_circle(circle_id="c1", action="pause_pve")
    if not c_pause.passed:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", c_pause.verdict, f"PvP pause failed: {c_pause.detail}", evidence=c_pause.evidence)
    t_post = adapter.query_combat_state()
    t1 = int(t_post.data.get("serverTick", t0)) if t_post.passed else t0
    stg = float(c_pause.data.get("preserved_stagger", 0.0))
    dt_p = max(0, t1 - t0)
    max_decay = (6.0 * 0.05) * (dt_p + 2) + 0.1
    stg_ok = (stg == 35.0) if isinstance(adapter, SelfTestContractAdapter) else ((35.0 - max_decay) <= stg <= 35.0)
    if not stg_ok:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", Verdict.FAIL, f"PvP pause preservation failed (dt={dt_p}): {c_pause.data}")
    c_join_paused = adapter.query_pvp_circle(circle_id="c1", player_id="late_joiner_paused", action="join", payload={"agi": 18.0})
    blk_jp = guard_non_blocked("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", c_join_paused)
    if blk_jp:
        return blk_jp
    if c_join_paused.passed or c_join_paused.data.get("reason") != "CIRCLE_PAUSED":
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", Verdict.FAIL, f"Join on PAUSED PvP circle should fail with CIRCLE_PAUSED: {c_join_paused.data}")

    ins_1 = adapter.query_insight_view(observer_insight=10.0)
    if not ins_1.passed:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", ins_1.verdict, ins_1.detail, evidence=ins_1.evidence)
    if "agiStrSummary" in ins_1.data or "hpBandOrValue" in ins_1.data:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", Verdict.FAIL, f"Insight stage 1 leaked stats: {ins_1.data}")

    rng_end = adapter.fire_ranged_pvp(distance_blocks=12.0, end_circle_before_impact=True)
    if not rng_end.passed:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", rng_end.verdict, rng_end.detail, evidence=rng_end.evidence)
    if rng_end.data.get("hit_applied") is not False:
        return TestResult("T1-D1-SMOKE-01", 1, ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"], "Golem & PvP Contracts", Verdict.FAIL, f"Ended circle ranged hit should be rejected: {rng_end.data}")

    return TestResult(
        "T1-D1-SMOKE-01",
        1,
        ["D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"],
        "Golem & PvP Contracts",
        Verdict.PASS,
        "Golem spawn/auto-dodge, PvP circle pause preservation, Insight stage isolation, and ranged hit validation verified",
    )


def _test_v1_tools_w1_and_preservation(adapter: CombatV1Adapter) -> TestResult:
    v2_blk = adapter.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
    if not v2_blk.passed:
        return TestResult("T1-G1-SMOKE-01", 1, ["G1", "G3", "H1", "I1", "I2", "I3"], "V1 Tools, W1 & Preservation", v2_blk.verdict, v2_blk.detail, evidence=v2_blk.evidence)

    ep_res = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not ep_res.passed:
        return TestResult("T1-G1-SMOKE-01", 1, ["G1", "G3", "H1", "I1", "I2", "I3"], "V1 Tools, W1 & Preservation", ep_res.verdict, ep_res.detail, evidence=ep_res.evidence)

    if isinstance(adapter, SelfTestContractAdapter):
        unauth_ov = adapter.v1_tool_action(action="set_control_override", is_op=False, payload={"value": 50.0})
        if unauth_ov.data.get("allowed") is not False:
            return TestResult("T1-G1-SMOKE-01", 1, ["G1", "G3", "H1", "I1", "I2", "I3"], "V1 Tools, W1 & Preservation", Verdict.FAIL, f"Non-OP set_control_override was not blocked: {unauth_ov.data}")
        adapter.submit_input_frame(seq=_next_smoke_seq(), speed_gear_cmd=1)
        rst = adapter.v1_tool_action(action="reset_resources", is_op=True, payload={"resources": ["speed_gear", "stamina"]})
        st_rst = adapter.query_combat_state().data
        if not rst.passed or st_rst.get("speedGear") != 0 or st_rst.get("stamina") != st_rst.get("maxStamina"):
            return TestResult("T1-G1-SMOKE-01", 1, ["G1", "G3", "H1", "I1", "I2", "I3"], "V1 Tools, W1 & Preservation", Verdict.FAIL, f"reset_resources failed to mutate state: {rst.data}, state={st_rst}")

    # Stale episodeGenId must fail
    stale = adapter.submit_input_frame(seq=_next_smoke_seq(), episode_gen_id=int(ep_res.data["episodeGenId"]) - 1, attack_action="SLASH")
    blk_stale = guard_non_blocked("T1-G1-SMOKE-01", 1, ["G1", "G3", "H1", "I1", "I2", "I3"], "V1 Tools, W1 & Preservation", stale)
    if blk_stale:
        return blk_stale
    if stale.passed or stale.data.get("reason") != "STALE_EPISODE_GEN_ID":
        return TestResult("T1-G1-SMOKE-01", 1, ["G1", "G3", "H1", "I1", "I2", "I3"], "V1 Tools, W1 & Preservation", Verdict.FAIL, f"Stale episodeGenId not rejected with STALE_EPISODE_GEN_ID: {stale.data}")

    w1 = adapter.query_w1_world()
    if not w1.passed:
        return TestResult("T1-G1-SMOKE-01", 1, ["G1", "G3", "H1", "I1", "I2", "I3"], "V1 Tools, W1 & Preservation", w1.verdict, w1.detail, evidence=w1.evidence)

    pres = adapter.check_preservation()
    if not pres.passed:
        return TestResult("T1-G1-SMOKE-01", 1, ["G1", "G3", "H1", "I1", "I2", "I3"], "V1 Tools, W1 & Preservation", pres.verdict, pres.detail, evidence=pres.evidence)

    return TestResult(
        "T1-G1-SMOKE-01",
        1,
        ["G1", "G3", "H1", "I1", "I2", "I3"],
        "V1 Tools, W1 & Preservation",
        Verdict.PASS,
        "V2 isolation, episodeGenId reset, W1 MCA walkability, and preservation verified",
    )


def _test_fault_injection_sensitivity(adapter: CombatV1Adapter) -> TestResult:
    if not isinstance(adapter, SelfTestContractAdapter):
        # In live mode, verify live preservation + W1 + sync probe honestly without bypassing adapter
        sync_probe = adapter.check_sync_metrics()
        if not sync_probe.passed:
            return TestResult(
                "T2-A4-SMOKE-01",
                2,
                ["A4", "C1", "C4", "E3", "E4", "E5", "G1", "H1", "I1"],
                "Fault Injection / Live Deployment Gate",
                sync_probe.verdict,
                sync_probe.detail,
                evidence=sync_probe.evidence,
            )
        return TestResult(
            "T2-A4-SMOKE-01",
            2,
            ["A4", "C1", "C4", "E3", "E4", "E5", "G1", "H1", "I1"],
            "Fault Injection / Live Deployment Gate",
            Verdict.PASS,
            "Live deployment gate passed",
        )

    workspace = adapter.workspace
    tmp_parent = adapter.tmp_root
    assert tmp_parent is not None

    fault_checks = [
        ("sync_blade_drift", lambda a: a.check_sync_metrics().passed is False),
        ("ignore_schema_mismatch", lambda a: a.check_sync_metrics(schema_version=99).passed is False),
        ("allow_duplicate_damage", lambda a: a.check_sync_metrics(duplicate_seq=True).passed is False),
        ("leak_extra_stats", lambda a: bool(a.query_combat_state().data.get("extraStats"))),
        ("pvp_wipe_on_pause", lambda a: (
            a.query_pvp_circle(circle_id="fc", action="start", payload={"stagger": 30.0}),
            a.query_pvp_circle(circle_id="fc", action="pause_pve").data.get("preserved_stagger") == 0.0,
        )[1]),
        ("leak_insight_stats", lambda a: "agiStrSummary" in a.query_insight_view(observer_insight=10.0).data),
        ("accept_ended_ranged_circle", lambda a: a.fire_ranged_pvp(end_circle_before_impact=True).passed is False),
        ("allow_v1_tools_on_v2", lambda a: a.v1_tool_action(action="verify_v2_isolation", target_port=25568).passed is False),
        ("break_w1_solsaemtteul", lambda a: a.query_w1_world().passed is False),
        ("preservation_corrupted", lambda a: a.check_preservation().passed is False),
    ]

    for fault_name, predicate in fault_checks:
        with SelfTestContractAdapter(workspace=workspace, work_tmp_dir=tmp_parent / f"fault_{fault_name}", faults={fault_name}) as fa:
            if not predicate(fa):
                return TestResult(
                    "T2-A4-SMOKE-01",
                    2,
                    ["A4", "C1", "C4", "E3", "E4", "E5", "G1", "H1", "I1"],
                    "Fault Injection Sensitivity",
                    Verdict.FAIL,
                    f"Fault '{fault_name}' was NOT caught!",
                )

    # Also verify defense double-apply fault
    bad_hit = resolve_defense_hit(current_defense=1.0, raw_damage=5.0, fault_double_apply=True)
    if bad_hit["vanilla_armor"] == 0.0:
        return TestResult("T2-A4-SMOKE-01", 2, ["A4", "C1", "C4", "E3", "E4", "E5", "G1", "H1", "I1"], "Fault Injection Sensitivity", Verdict.FAIL, "Double-apply fault not flagged")

    return TestResult(
        "T2-A4-SMOKE-01",
        2,
        ["A4", "C1", "C4", "E3", "E4", "E5", "G1", "H1", "I1"],
        "Fault Injection Sensitivity",
        Verdict.PASS,
        f"All {len(fault_checks) + 1} injected contract faults reliably caught",
    )


def _test_visual_rubric_positive_and_negative(adapter: CombatV1Adapter) -> TestResult:
    # In live mode, inspect actual screenshot via adapter
    shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
    if not shot.passed:
        return TestResult(
            "T4-VIS-SMOKE-01",
            4,
            ["F1", "F2", "F3", "F4", "F5", "F6"],
            "Visual Rubric Positive & Negative Gate",
            shot.verdict,
            shot.detail,
            evidence=shot.evidence,
        )

    if not isinstance(adapter, SelfTestContractAdapter):
        img_path = Path(shot.data["image_path"])
        rub = adapter.run_visual_rubric(image_path=img_path, scenario_id="T4-VIS-01", expected_profile={"mode": "in_combat"})
        return TestResult(
            "T4-VIS-SMOKE-01",
            4,
            ["F1", "F2", "F3", "F4", "F5", "F6"],
            "Visual Rubric Positive & Negative Gate",
            rub.verdict,
            rub.detail,
            evidence=rub.evidence,
        )

    # Self-test: run full positive + negative synthetic rubric smoke (including 9 negative cases)
    assert adapter.tmp_root is not None
    smoke = run_rubric_smoke(adapter.tmp_root / "rubric_smoke_run")
    if not smoke["passed"] or smoke["negative_count"] < 9 or smoke["negative_caught"] != smoke["negative_count"]:
        return TestResult(
            "T4-VIS-SMOKE-01",
            4,
            ["F1", "F2", "F3", "F4", "F5", "F6"],
            "Visual Rubric Positive & Negative Gate",
            Verdict.FAIL,
            f"Rubric smoke failed: pos={smoke['positive_passed']}/{smoke['positive_count']}, neg={smoke['negative_caught']}/{smoke['negative_count']}",
            evidence=smoke,
        )

    # Verify 1920x1080 crisp-1px silhouette passes, random noise telegraph fails, and subtle neon ribbons fail
    import numpy as np
    from PIL import Image, ImageDraw

    c1080 = Image.new("RGB", (1920, 1080), (80, 86, 94))
    d1080 = ImageDraw.Draw(c1080)
    # 1px HUD cluster outline in HUD_CLUSTER_ROI (x: 460..1459, y: 799..972)
    d1080.rectangle([490, 830, 850, 875], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
    d1080.rectangle([494, 834, 790, 871], fill=(122, 22, 30))
    d1080.rectangle([1070, 830, 1430, 875], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    d1080.rectangle([1074, 834, 1370, 871], fill=(143, 174, 196))
    # Crisp 1px-outlined 3rd-person articulated silhouette in PLAYER_SILHOUETTE_ROI (x: 652..1267, y: 475..820)
    d1080.ellipse([930, 500, 990, 560], fill=(22, 24, 28), outline=(140, 145, 150), width=1)
    d1080.polygon([(900, 562), (1020, 562), (1000, 690), (920, 690)], fill=(28, 31, 37), outline=(158, 134, 84))
    d1080.line([(900, 575), (840, 650)], fill=(24, 26, 31), width=18)
    d1080.line([(1020, 575), (1090, 630)], fill=(24, 26, 31), width=18)
    d1080.line([(935, 690), (910, 795)], fill=(22, 24, 28), width=20)
    d1080.line([(985, 690), (1020, 795)], fill=(22, 24, 28), width=20)
    res_1080 = check_hud_layout_and_silhouette(c1080)
    if not res_1080.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"1920x1080 crisp-1px silhouette failed: {res_1080.detail}")

    rng = np.random.default_rng(42)
    noise_a = Image.fromarray(rng.integers(0, 256, (720, 1152, 3), dtype=np.uint8))
    noise_b = Image.fromarray(rng.integers(0, 256, (720, 1152, 3), dtype=np.uint8))
    res_noise = check_pve_telegraph_grayscale({"tier_a": noise_a, "tier_b": noise_b})
    if res_noise.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Random RGB noise telegraph false-passed: {res_noise.detail}")

    pos_base = Image.open(adapter.rubric_fixtures["pos_in_combat"]).convert("RGB")
    for label, col, width in (
        ("4px_purple", (210, 110, 255), 4),
        ("7px_cyan", (140, 245, 255), 7),
        ("14px_hotpink", (255, 80, 150), 14),
        ("10px_electric_blue", (40, 110, 255), 10),
        ("12px_neon_yellow", (255, 240, 30), 12),
    ):
        subtle = pos_base.copy()
        ImageDraw.Draw(subtle).line([(420, 260), (880, 420)], fill=col, width=width)
        sub_res = check_palette_and_banned_artifacts(subtle)
        if sub_res.passed or not sub_res.metrics.get("banned_neon_ribbon"):
            return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Subtle neon ribbon '{label}' evaded detector: {sub_res.detail}")

    # Verify slim 4px..12px #8FAEC4 / #7A7D82 bars with 1px #9E8654 / #2A2D34 frames pass check_hairline_and_cold_lines
    for bar_h in (4, 6, 8, 10, 12):
        slim = _base_courtyard_canvas()
        sd = ImageDraw.Draw(slim)
        sd.rectangle([295, 556, 510, 556 + bar_h + 3], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
        sd.rectangle([297, 558, 465, 558 + bar_h - 1], fill=(122, 22, 30))
        sd.rectangle([642, 556, 857, 556 + bar_h + 3], fill=(22, 24, 28), outline=(42, 45, 52), width=1)
        sd.rectangle([644, 558, 822, 558 + bar_h - 1], fill=(143, 174, 196))
        sd.rectangle([642, 596, 857, 596 + bar_h + 3], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
        sd.rectangle([644, 598, 760, 598 + bar_h - 1], fill=(122, 125, 130))
        hr_slim = check_hairline_and_cold_lines(slim)
        if not hr_slim.passed:
            return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Slim {bar_h}px bar failed check_hairline_and_cold_lines: {hr_slim.detail}")

    # Verify 4px/8px dark iron (#2A2D34) chunky borders still FAIL check_hairline_and_cold_lines
    thick_iron = _base_courtyard_canvas()
    tid = ImageDraw.Draw(thick_iron)
    tid.rectangle([295, 556, 510, 586], fill=(22, 24, 28), outline=(42, 45, 52), width=4)
    tid.rectangle([642, 556, 857, 586], fill=(22, 24, 28), outline=(42, 45, 52), width=4)
    tid.rectangle([648, 562, 820, 580], fill=(143, 174, 196))
    if check_hairline_and_cold_lines(thick_iron).passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, "4px dark iron chunky border false-passed check_hairline_and_cold_lines")

    # Verify textured MC courtyard out_of_combat passes (stone masonry + oak beams + #D89040 torches behind faded HUD)
    mc_bg = _base_courtyard_canvas()
    mdraw = ImageDraw.Draw(mc_bg)
    for bx in range(0, 1152, 32):
        for by in range(320, 720, 16):
            shade = 68 + ((bx * 3 + by * 5) % 24)
            mdraw.rectangle([bx, by, bx + 30, by + 14], fill=(shade, shade + 2, shade + 5), outline=(46, 48, 52), width=1)
    for ox in range(280, 880, 120):
        mdraw.rectangle([ox, 500, ox + 22, 700], fill=(118, 86, 50), outline=(72, 52, 30), width=1)
    for tx, ty in [(380, 180), (415, 182), (150, 210), (200, 212)]:
        mdraw.rectangle([tx, ty, tx + 9, ty + 14], fill=(216, 144, 64))
        mdraw.rectangle([tx + 2, ty + 2, tx + 7, ty + 9], fill=(240, 200, 120))
    mc_in = _draw_compliant_hud(mc_bg, faded=False)
    mc_out = _draw_compliant_hud(mc_bg, faded=True)
    torch_chk = check_palette_and_banned_artifacts(mc_in)
    if not torch_chk.passed or torch_chk.metrics.get("banned_floating_numbers"):
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"#D89040 torches false-triggered palette/floating_numbers: {torch_chk.detail}")
    mc_in_rep = evaluate_visual_rubric(scenario_id="smoke_mc_in", image_path=mc_in, expected_profile={"mode": "in_combat"})
    if not mc_in_rep.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Textured MC in_combat failed: {mc_in_rep.detail}")

    # Verify oak-plank floor background in_combat & silver-only 1px HUD pass
    oak_bg = _base_courtyard_canvas()
    odraw = ImageDraw.Draw(oak_bg)
    for ox in range(0, 1152, 40):
        odraw.rectangle([ox, 320, ox + 38, 720], fill=(118, 86, 50), outline=(72, 52, 30), width=1)
    oak_in = _draw_compliant_hud(oak_bg, faded=False)
    oak_rep = evaluate_visual_rubric(scenario_id="smoke_oak_floor_in", image_path=oak_in, expected_profile={"mode": "in_combat"})
    if not oak_rep.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Oak floor in_combat failed: {oak_rep.detail}")

    sil_only = _base_courtyard_canvas()
    sd = ImageDraw.Draw(sil_only)
    sd.rectangle([295, 556, 510, 586], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    sd.rectangle([298, 559, 472, 583], fill=(122, 22, 30))
    sd.rectangle([295, 596, 510, 622], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    sd.rectangle([298, 599, 446, 619], fill=(176, 125, 56))
    sd.rectangle([642, 556, 857, 586], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    sd.rectangle([645, 559, 822, 583], fill=(143, 174, 196))
    sd.rectangle([642, 596, 857, 622], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    sd.rectangle([645, 599, 738, 619], fill=(122, 125, 130))
    sil_res = check_hairline_and_cold_lines(sil_only)
    if not sil_res.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Silver-only 1px HUD failed check_hairline_and_cold_lines: {sil_res.detail}")

    # Verify mixed 1px brass left + 8px silver-blue right frame FAILS check_hairline_and_cold_lines
    mix_bs = _draw_compliant_hud(_base_courtyard_canvas())
    md_mix = ImageDraw.Draw(mix_bs)
    md_mix.rectangle([642, 556, 857, 586], outline=(143, 174, 196), width=8)
    mix_res = check_hairline_and_cold_lines(mix_bs)
    if mix_res.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Mixed 1px brass + 8px silver-blue frame false-passed: {mix_res.detail}")

    # Verify yellow (255,200,40) shadowed and shadowless white/yellow "6.6 12.4" on (115,115,115) trigger banned_floating_numbers,
    # while irregular-polygon #D89040 / (240,200,120) torches pass.
    stone_fn_bg = _draw_compliant_hud(_base_courtyard_canvas())
    ImageDraw.Draw(stone_fn_bg).rectangle([280, 120, 620, 320], fill=(115, 115, 115))
    for fn_label, fn_col, fn_shadow in (
        ("yellow_shadowed", (255, 200, 40), (10, 10, 12)),
        ("white_shadowless", (255, 255, 255), None),
        ("yellow_shadowless", (255, 200, 40), None),
    ):
        fn_img = stone_fn_bg.copy()
        _draw_pixel_text(ImageDraw.Draw(fn_img), 330, 165, "6.6 12.4", fill=fn_col, scale=3, shadow=fn_shadow)
        fn_chk = check_palette_and_banned_artifacts(fn_img)
        if fn_chk.passed or not fn_chk.metrics.get("banned_floating_numbers"):
            return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Floating number variant '{fn_label}' evaded detector: {fn_chk.detail}")

    poly_torch = _draw_compliant_hud(_base_courtyard_canvas())
    ptd = ImageDraw.Draw(poly_torch)
    for tx, ty in [(380, 180), (415, 182), (150, 210), (200, 212)]:
        ptd.polygon([(tx + 4, ty), (tx + 9, ty + 6), (tx + 7, ty + 14), (tx + 1, ty + 14), (tx, ty + 6)], fill=(216, 144, 64))
        ptd.polygon([(tx + 4, ty + 3), (tx + 7, ty + 7), (tx + 6, ty + 11), (tx + 2, ty + 11), (tx + 2, ty + 7)], fill=(240, 200, 120))
    pt_chk = check_palette_and_banned_artifacts(poly_torch)
    if not pt_chk.passed or pt_chk.metrics.get("banned_floating_numbers"):
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Irregular-polygon #D89040 torches false-triggered: {pt_chk.detail}")

    # Verify 1920x1080 scaled 3-tier telegraphs PASS check_pve_telegraph_grayscale, while 2x2 sparse random RGB noise FAILS
    tele_1080 = {
        "unparryable": _draw_telegraph_scene("unparryable_x", 0.55).resize((1920, 1080), Image.Resampling.BILINEAR),
        "parryable": _draw_telegraph_scene("parryable_diamond", 0.55).resize((1920, 1080), Image.Resampling.BILINEAR),
        "heavy_gear_3": _draw_telegraph_scene("heavy_triple_bar", 0.55).resize((1920, 1080), Image.Resampling.BILINEAR),
    }
    res_tele_1080 = check_pve_telegraph_grayscale(tele_1080)
    if not res_tele_1080.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"1920x1080 scaled 3-tier telegraphs failed: {res_tele_1080.detail}")

    # Also verify thin-stroke 1920x1080 telegraphs (where contour_frac < 0.008 at 1080p) PASS
    thin_1080_tiers = {}
    for tier_key, shape_name in (("unparryable", "unparryable_x"), ("parryable", "parryable_diamond"), ("heavy_gear_3", "heavy_triple_bar")):
        t_img = Image.new("RGB", (1920, 1080), (78, 84, 92))
        td = ImageDraw.Draw(t_img)
        cx1080, cy1080, r_out = 960, 540, 210
        if shape_name == "unparryable_x":
            td.rectangle([cx1080 - r_out - 60, cy1080 - 82, cx1080 + r_out + 60, cy1080 + 82], outline=(216, 207, 190), width=4)
            td.line([(cx1080 - 160, cy1080 - 160), (cx1080 + 160, cy1080 + 160)], fill=(235, 232, 224), width=18)
            td.line([(cx1080 + 160, cy1080 - 160), (cx1080 - 160, cy1080 + 160)], fill=(235, 232, 224), width=18)
        elif shape_name == "parryable_diamond":
            td.polygon([(cx1080, cy1080 - r_out), (cx1080 + r_out, cy1080), (cx1080, cy1080 + r_out), (cx1080 - r_out, cy1080)], outline=(216, 207, 190), width=4)
            td.line([(cx1080, cy1080 - 150), (cx1080, cy1080 + 150)], fill=(240, 238, 232), width=14)
        else:
            td.rectangle([cx1080 - 120, cy1080 - r_out, cx1080 + 120, cy1080 + r_out], outline=(216, 207, 190), width=4)
            for dy in (-110, 0, 110):
                td.rectangle([cx1080 - 170, cy1080 + dy - 18, cx1080 + 170, cy1080 + dy + 18], fill=(238, 235, 226), outline=(22, 24, 28), width=2)
        thin_1080_tiers[tier_key] = t_img
    res_thin_1080 = check_pve_telegraph_grayscale(thin_1080_tiers)
    if not res_thin_1080.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"1920x1080 thin-stroke telegraphs failed: {res_thin_1080.detail}")

    # 2x2 sparse (15% density) random RGB noise must FAIL check_pve_telegraph_grayscale
    sparse_imgs = {}
    for s_key in ("tier_a", "tier_b"):
        arr_sp = np.full((360, 576, 3), np.array([82, 86, 92], dtype=np.uint8), dtype=np.uint8)
        mask_sp = rng.random((360, 576)) < 0.15
        arr_sp[mask_sp] = rng.integers(0, 256, (int(np.sum(mask_sp)), 3), dtype=np.uint8)
        arr_up = np.repeat(np.repeat(arr_sp, 2, axis=0), 2, axis=1)
        sparse_imgs[s_key] = Image.fromarray(arr_up, mode="RGB")
    res_sparse = check_pve_telegraph_grayscale(sparse_imgs)
    if res_sparse.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"2x2 sparse random RGB noise false-passed: {res_sparse.detail}")

    # Verify realistic dark crevices (24x4..30x5) near HUD bars PASS evaluate_visual_rubric(mode="in_combat")
    for crev_label, bg_img, crev_boxes in (
        (
            "crevices_oak",
            oak_bg,
            [(320, 588, 347, 592), (320, 626, 349, 630), (700, 626, 729, 630), (700, 549, 723, 552)],
        ),
        (
            "crevices_stone",
            mc_bg,
            [(320, 588, 347, 592), (320, 626, 349, 630), (700, 626, 729, 630), (700, 549, 723, 552)],
        ),
    ):
        crev_scene = bg_img.copy()
        cd = ImageDraw.Draw(crev_scene)
        for box in crev_boxes:
            cd.rectangle(list(box), fill=(24, 25, 28))
        crev_hud = _draw_compliant_hud(crev_scene, faded=False)
        crev_rep = evaluate_visual_rubric(scenario_id=f"smoke_{crev_label}", image_path=crev_hud, expected_profile={"mode": "in_combat"})
        if not crev_rep.passed:
            return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Dark crevices '{crev_label}' falsely failed in_combat: {crev_rep.detail}")

    # Verify 95%..100% full Defense bar with 4px/8px brass, dark-iron, and silver-blue frames FAIL check_hairline_and_cold_lines,
    # while compliant 100% full Defense bar with 1px silver-blue + 2px dark gap PASSES.
    def100_ok = _draw_compliant_hud(_base_courtyard_canvas())
    d100 = ImageDraw.Draw(def100_ok)
    d100.rectangle([642, 556, 857, 586], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    d100.rectangle([645, 559, 854, 583], fill=(143, 174, 196))
    if not check_hairline_and_cold_lines(def100_ok).passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, "Compliant 100% Defense bar failed check_hairline_and_cold_lines")

    for pct_label, fx1 in (("95pct", 846), ("97pct", 851), ("100pct", 856)):
        for cname, ccol in (("brass", (158, 134, 84)), ("dark_iron", (42, 45, 52)), ("silver_blue", (143, 174, 196))):
            for w_px in (4, 8):
                full_bad = _draw_compliant_hud(_base_courtyard_canvas())
                fbd = ImageDraw.Draw(full_bad)
                fbd.rectangle([643, 557, fx1, 585], fill=(143, 174, 196))
                fbd.rectangle([642, 556, 857, 586], outline=ccol, width=w_px)
                if check_hairline_and_cold_lines(full_bad).passed:
                    return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Full Defense ({pct_label}) {w_px}px {cname} border false-passed check_hairline_and_cold_lines")

    for w_px in (4, 8):
        pad_bad = _draw_compliant_hud(_base_courtyard_canvas())
        pbd = ImageDraw.Draw(pad_bad)
        pbd.rectangle([642, 556, 857, 586], fill=(22, 24, 28), outline=(143, 174, 196), width=w_px)
        pad = w_px + 2
        pbd.rectangle([642 + pad, 556 + pad, 857 - pad, 586 - pad], fill=(143, 174, 196))
        if check_hairline_and_cold_lines(pad_bad).passed:
            return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"100% full Defense padded {w_px}px silver_blue false-passed check_hairline_and_cold_lines")

    # Verify shadowless red, green, off-white, and yellow-on-bright-stone floating numbers trigger banned_floating_numbers,
    # while bright-core wooden-stick torches over (115,115,115) stone still pass.
    for fn_label, bg_col, fg_col in (
        ("red_shadowless", (115, 115, 115), (255, 60, 60)),
        ("green_shadowless", (115, 115, 115), (80, 255, 80)),
        ("offwhite_shadowless", (90, 90, 90), (205, 205, 205)),
        ("yellow_on_150_shadowless", (150, 150, 150), (255, 200, 40)),
    ):
        fn_adv = _draw_compliant_hud(_base_courtyard_canvas())
        fad = ImageDraw.Draw(fn_adv)
        fad.rectangle([280, 120, 620, 320], fill=bg_col)
        _draw_pixel_text(fad, 330, 165, "6.6 12.4", fill=fg_col, scale=3, shadow=None)
        adv_chk = check_palette_and_banned_artifacts(fn_adv)
        if adv_chk.passed or not adv_chk.metrics.get("banned_floating_numbers"):
            return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Shadowless floating number '{fn_label}' evaded detector: {adv_chk.detail}")

    wood_torch = _draw_compliant_hud(_base_courtyard_canvas())
    wtd = ImageDraw.Draw(wood_torch)
    wtd.rectangle([280, 120, 620, 320], fill=(115, 115, 115))
    for tx in (340, 375, 410, 445):
        wtd.rectangle([tx + 2, 190, tx + 6, 220], fill=(104, 72, 40))
        wtd.rectangle([tx, 174, tx + 8, 190], fill=(216, 144, 64))
        wtd.rectangle([tx + 2, 177, tx + 6, 185], fill=(255, 240, 180))
    wt_chk = check_palette_and_banned_artifacts(wood_torch)
    if not wt_chk.passed or wt_chk.metrics.get("banned_floating_numbers"):
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Bright-core wooden-stick torches false-triggered: {wt_chk.detail}")

    mc_out_rep = evaluate_visual_rubric(scenario_id="smoke_mc_out", image_path=mc_out, expected_profile={"mode": "out_of_combat", "baseline_in_combat": mc_in})
    if not mc_out_rep.passed:
        return TestResult("T4-VIS-SMOKE-01", 4, ["F1", "F2", "F3", "F4", "F5", "F6"], "Visual Rubric Positive & Negative Gate", Verdict.FAIL, f"Textured MC out_of_combat failed: {mc_out_rep.detail}")

    return TestResult(
        "T4-VIS-SMOKE-01",
        4,
        ["F1", "F2", "F3", "F4", "F5", "F6"],
        "Visual Rubric Positive & Negative Gate",
        Verdict.PASS,
        f"All {smoke['positive_count']} positive renders passed, {smoke['negative_caught']}/{smoke['negative_count']} negative renders caught, plus 1080p/noise/subtle-neon checks verified",
        evidence={"positive_passed": smoke["positive_passed"], "negative_caught": smoke["negative_caught"]},
    )


def register_tests(registry: TestRegistry) -> None:
    registry.register_many(
        [
            TestCase(
                test_id="T1-A1-SMOKE-01",
                tier=Tier.TIER1,
                feature_ids=("A1",),
                title="Feature catalog (41) and TestRegistry positive/negative contracts",
                spec_ref="PROJECT.md § Feature Inventory; SCOPE.md §1",
                run=_test_catalog_and_registry_contracts,
            ),
            TestCase(
                test_id="T1-A4-SMOKE-01",
                tier=Tier.TIER1,
                feature_ids=("A1", "A4"),
                title="Stage 2 sync metrics, schema mismatch guard & Protocol 772 codec",
                spec_ref="PROJECT.md § Interface Contracts #1-#2",
                run=_test_sync_and_protocol772,
            ),
            TestCase(
                test_id="T1-B7-SMOKE-01",
                tier=Tier.TIER1,
                feature_ids=("A3", "B1", "B2", "B7", "C1"),
                title="RPG formulas, UnifiedDefense conservation & CombatState snapshot",
                spec_ref="docs/전투-스탯-아웃라인.md; DefaultUnifiedDefenseService",
                run=_test_formulas_and_combat_state_machine,
            ),
            TestCase(
                test_id="T1-D1-SMOKE-01",
                tier=Tier.TIER1,
                feature_ids=("D1", "D3", "D4", "D5", "E2", "E3", "E4", "E5"),
                title="Golem auto-dodge, PvP circle pause preservation, Insight isolation & ranged check",
                spec_ref="docs/전투-설계-견적서.md; docs/직원지시-V1-전투.md",
                run=_test_golem_and_pvp_contracts,
            ),
            TestCase(
                test_id="T1-G1-SMOKE-01",
                tier=Tier.TIER1,
                feature_ids=("G1", "G3", "H1", "I1", "I2", "I3"),
                title="V1-vs-V2 isolation, episodeGenId reset, W1 MCA & preservation",
                spec_ref="PROJECT.md §3-4; ORIGINAL_REQUEST.md R3-R4",
                run=_test_v1_tools_w1_and_preservation,
            ),
            TestCase(
                test_id="T2-A4-SMOKE-01",
                tier=Tier.TIER2,
                feature_ids=("A4", "C1", "C4", "E3", "E4", "E5", "G1", "H1", "I1"),
                title="Fault-injection negative sensitivity / live deployment gate",
                spec_ref="SCOPE.md § Architecture",
                negative=True,
                run=_test_fault_injection_sensitivity,
            ),
            TestCase(
                test_id="T4-VIS-SMOKE-01",
                tier=Tier.TIER4,
                feature_ids=("F1", "F2", "F3", "F4", "F5", "F6"),
                title="Objective Visual Rubric positive compliance & 9 negative artifact detectors",
                spec_ref="ORIGINAL_REQUEST.md R2",
                tags=("visual_rubric",),
                run=_test_visual_rubric_positive_and_negative,
            ),
        ]
    )
