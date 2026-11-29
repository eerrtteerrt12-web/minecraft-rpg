# -*- coding: utf-8 -*-
"""
E2E-4 Tier 4 Real-World Workloads & Objective Visual Rubric Scenarios (22 cases):
- T4-W1-01 .. T4-W1-15: Multi-feature gameplay, tooling, arena, preservation, and comm-doc workflows.
- T4-VIS-01 .. T4-VIS-07: Objective RGB/HSV + grayscale (L) UI/VFX screenshot rubric scenarios.
Exports only register_tests(registry) and enforces strict dual-mode honesty.
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from PIL import Image, ImageDraw

from core.adapter import CombatV1Adapter, LiveCombatV1Adapter, SelfTestContractAdapter
from core.contracts import (
    DEFAULT_STAFF_NAMES,
    EXPECTED_SCHEMA_VERSION,
    FORBIDDEN_PORTS,
    REQUIRED_JOINTS,
    SKELETON_TYPES,
    SOLSAEMTTEUL_PRESERVED,
    STAGE2_MAX_BLADE_DELTA_BLOCKS,
    STAGE2_MAX_CONFIRM_TICKS_100MS,
    STAGE2_MAX_RECOVERY_UPDATES_180MS,
    V1_TARGET_PORT,
    V1_WORLD_NAME,
    W1_ARENA_CORE_BOUNDS,
    W1_ARENA_ENTRY,
    W1_BOUNDS,
    W1_GOLEM_SPAWN,
    W1_REQUIRED_ZONES,
    W1_WAITING_RESET_POINT,
    control_formula,
    load_mca_reader,
    resolve_defense_hit,
    round2,
    str_melee_mult,
    xp_for_next,
)
from core.models import ContractError, TestCase, TestResult, Tier, Verdict
from core.rubric_analyzer import (
    _draw_pixel_text,
    check_defense_shatter_state,
    check_hairline_and_cold_lines,
    check_palette_and_banned_artifacts,
    check_pve_telegraph_grayscale,
)

from cases._helpers_ad import (
    advance_ticks,
    apply_cross_counter_and_vital,
    build_joint_hierarchy_pose,
    evaluate_clash_or_deflect,
    guard_non_blocked,
    make_result,
    make_tc,
    require_pass,
    reset_tester_episode,
    simulate_equal_stamina_dps,
    step_stagger_meter,
    sweep_blade_vs_aabb,
)
from cases._helpers_ei import (
    parse_isekai_config_summary,
    parse_server_properties,
    propagate_failure,
    validate_comm_doc,
)

SPEC_T4 = "ORIGINAL_REQUEST.md; PROJECT.md § Interface Contracts; TEST_INFRA.md § Real-World Application Scenarios"
_T4_SEQ = 900000

_SYNTH_VALID_COMM_T4 = """# 개발자 소통 기록
상태 규칙: `대기`, `진행 중`, `막힘`, `확인 필요`, `완료`
고정 직원 이름: 전투·몬스터·보스 직원, RPG 시스템·콘텐츠 직원, 월드·건축 직원, RPG 총괄 직원

### [RPG 총괄-16] V1 전투 검증판
- 완료 | 담당: 전투·몬스터·보스 직원 | 확인: 127.0.0.1:25567 (world_three_continents_outline), logs/latest.log, work/v1-qa/screenshots/T4-VIS-01.png

### [RPG 총괄-18] V1 훈련장 W1
- 완료 | 담당: 월드·건축 직원 | 확인: 127.0.0.1:25567 (world_three_continents_outline), work/outline-hamlet/coordinates.json, sha256=abcdef1234567890

### [RPG 총괄-19] V1 1인 시험 도구
- 완료 | 담당: RPG 시스템·콘텐츠 직원 | 확인: 127.0.0.1:25567 (world_three_continents_outline), work/v1-qa/report.json
"""


def _next_t4_seq() -> int:
    global _T4_SEQ
    _T4_SEQ += 1
    return _T4_SEQ


def _get_region_dir(adapter: CombatV1Adapter) -> Optional[Path]:
    w1_dir = getattr(adapter, "w1_world_dir", None)
    if w1_dir is not None:
        return Path(w1_dir) / "region"
    srv_dir = getattr(adapter, "server_dir", None)
    if srv_dir is not None:
        return Path(srv_dir) / V1_WORLD_NAME / "region"
    return None


# ---------------------------------------------------------------------------
# T4-W1-01 .. T4-W1-15: Real-World Multi-Feature Workflows
# ---------------------------------------------------------------------------

def _t4_w1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-01", ("A3", "D1", "G1", "H1", "I2")
    title = "Solo V1 onboarding walk (623,81,621)->(780,81,650)->(794,81,650), Unemployed vs Golem, & SWORDSMAN persistence"
    if xp_for_next(1) != 115:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"xp_for_next(1)={xp_for_next(1)} != 115", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, adapter.query_w1_world(zone="all"), spec_ref=SPEC_T4)
    if err:
        return err

    region_dir = _get_region_dir(adapter)
    if region_dir is not None and region_dir.is_dir():
        mca = load_mca_reader(adapter.workspace)
        reader = mca.MultiRegionReader(region_dir)
        bfs_approach = mca.walkable_bfs(reader, SOLSAEMTTEUL_PRESERVED["spawn"], [W1_WAITING_RESET_POINT], bounds=(608, 592, 831, 687), max_nodes=80000)
        bfs_arena = mca.walkable_bfs(reader, W1_ARENA_ENTRY, [W1_GOLEM_SPAWN], bounds=W1_BOUNDS, max_nodes=80000)
        if not bfs_approach.get("found") or not bfs_arena.get("found"):
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"W1 onboarding BFS failed: app={bfs_approach.get('found')}, arena={bfs_arena.get('found')}", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T4)
    if err:
        return err
    unemp = adapter.v1_tool_action(action="reset_to_unemployed")
    err = require_pass(tid, Tier.TIER4, fids, title, unemp, spec_ref=SPEC_T4)
    if err:
        return err
    if unemp.data.get("jobClass") != "NONE":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Expected NONE: {unemp.data}", SPEC_T4)

    sp = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    err = require_pass(tid, Tier.TIER4, fids, title, sp, spec_ref=SPEC_T4)
    if err:
        return err
    if not sp.data.get("egg_consumed") or sp.data.get("hp") != 36.0:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Golem spawn mismatch: {sp.data}", SPEC_T4)

    atk = adapter.submit_input_frame(seq=_next_t4_seq(), draw_sheathe_toggle=True, attack_action="SLASH")
    err = require_pass(tid, Tier.TIER4, fids, title, atk, spec_ref=SPEC_T4)
    if err:
        return err
    pat = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_FRONT_SMASH")
    err = require_pass(tid, Tier.TIER4, fids, title, pat, spec_ref=SPEC_T4)
    if err:
        return err
    hr = pat.data.get("hit_result") or {}
    if hr.get("vanilla_armor") != 0.0 or abs((hr.get("absorbed", 0.0) + hr.get("overflow", 0.0)) - 4.48) > 0.02:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Single-path UnifiedDefense mismatch: {hr}", SPEC_T4)

    adv = adapter.v1_tool_action(action="advance_swordsman")
    err = require_pass(tid, Tier.TIER4, fids, title, adv, spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="reset_resources", payload={"resources": "all"}), spec_ref=SPEC_T4)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st, spec_ref=SPEC_T4)
    if err:
        return err
    if st.data.get("jobClass") != "SWORDSMAN":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"SWORDSMAN class did not persist across reset_resources: {st.data}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "W1 onboarding walk, Unemployed melee vs Golem, & SWORDSMAN persistence verified", SPEC_T4)


def _t4_w1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-02", ("A1", "A2", "A4")
    title = "Stage 2 sync across baseline/100ms/180ms jitter, <=0.15 blk blade delta, 0 duplicate damage, & schema rejection"
    if len(REQUIRED_JOINTS) != 11 or len(SKELETON_TYPES) != 3:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Joint/skeleton schema constant mismatch", SPEC_T4)

    for scen, rtt, jit in (("baseline", 0, 0), ("rtt_100ms", 100, 0), ("jitter_180ms", 180, 35)):
        r = adapter.check_sync_metrics(scenario=scen, simulated_rtt_ms=rtt, jitter_ms=jit)
        err = require_pass(tid, Tier.TIER4, fids, title, r, spec_ref=SPEC_T4)
        if err:
            return err
        if (
            r.data.get("blade_delta_blocks", 9.0) > STAGE2_MAX_BLADE_DELTA_BLOCKS
            or (rtt >= 100 and r.data.get("confirm_ticks", 9) > STAGE2_MAX_CONFIRM_TICKS_100MS)
            or (jit > 0 and r.data.get("recovery_updates", 9) > STAGE2_MAX_RECOVERY_UPDATES_180MS)
            or r.data.get("duplicate_damage", 1) != 0
        ):
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Stage 2 sync threshold violation ({scen}): {r.data}", SPEC_T4)

    dup_sync = adapter.check_sync_metrics(duplicate_seq=True)
    err = require_pass(tid, Tier.TIER4, fids, title, dup_sync, spec_ref=SPEC_T4)
    if err:
        return err
    bad_schema = adapter.check_sync_metrics(schema_version=EXPECTED_SCHEMA_VERSION + 1)
    err = require_pass(tid, Tier.TIER4, fids, title, bad_schema, spec_ref=SPEC_T4)
    if err:
        return err
    if dup_sync.data.get("duplicate_damage") != 0 or bad_schema.data.get("accepted") is not False:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Sync duplicate/schema check failed: dup={dup_sync.data}, schema={bad_schema.data}", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T4)
    if err:
        return err
    s = _next_t4_seq()
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=s, attack_action="SLASH"), spec_ref=SPEC_T4)
    if err:
        return err
    dup_frame = adapter.submit_input_frame(seq=s, attack_action="SLASH")
    blk = guard_non_blocked(tid, Tier.TIER4, fids, title, dup_frame, spec_ref=SPEC_T4)
    if blk:
        return blk
    if dup_frame.passed or dup_frame.data.get("duplicate_damage") != 0 or dup_frame.data.get("reason") != "DUPLICATE_SEQ":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Duplicate seq frame dealt damage: {dup_frame.data}", SPEC_T4)

    p0 = build_joint_hierarchy_pose(phase="ACTIVE", joint_rotations={"RIGHT_ARM": (-15.0, 0.0)})
    p1 = build_joint_hierarchy_pose(phase="ACTIVE", joint_rotations={"RIGHT_ARM": (20.0, 0.0)})
    sw = sweep_blade_vs_aabb(
        base_prev=p0["joints"]["WEAPON_BASE"]["worldPos"],
        tip_prev=p0["joints"]["WEAPON_TIP"]["worldPos"],
        base_curr=p1["joints"]["WEAPON_BASE"]["worldPos"],
        tip_curr=p1["joints"]["WEAPON_TIP"]["worldPos"],
        target_min=(-0.5, 81.0, 0.8),
        target_max=(0.5, 83.2, 1.8),
        phase="ACTIVE",
    )
    if not sw["hit"]:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Swept blade hit missed expected target: {sw}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "Stage 2 baseline/100ms/180ms sync, schema rejection & blade sweep verified", SPEC_T4)


def _t4_w1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-03", ("B1", "B2", "B3")
    title = "Gear wheel/side-button rebinds, hotbar suppression, ~0.2s buffer during swing lock, dash -1 gear, & dash<->jump"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"AGI": 30.0, "STR": 30.0, "VIT": 20.0}), spec_ref=SPEC_T4)
    if err:
        return err
    binds = {"speed_up": "WHEEL_UP", "speed_down": "WHEEL_DOWN", "power_up": "MOUSE_SIDE_4", "power_down": "MOUSE_SIDE_5", "hotbar_suppressed": True}
    err = require_pass(
        tid,
        Tier.TIER4,
        fids,
        title,
        adapter.submit_input_frame(seq=_next_t4_seq(), speed_gear_cmd=2, power_gear_cmd=2, rebound_input_meta=binds),
        spec_ref=SPEC_T4,
    )
    if err:
        return err
    st1 = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st1, spec_ref=SPEC_T4)
    if err:
        return err
    if st1.data.get("maxStamina") != 140.0 or st1.data.get("stamina") != 128.0:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Expected stamina 128.0/140.0: {st1.data}", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), attack_action="SLASH"), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), speed_gear_cmd=3, power_gear_cmd=3), spec_ref=SPEC_T4)
    if err:
        return err
    st_buf = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st_buf, spec_ref=SPEC_T4)
    if err:
        return err
    if st_buf.data.get("bufferRemainingTicks") != 4 or st_buf.data.get("speedGear") != 2:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Expected active buffer during swing lock: {st_buf.data}", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, advance_ticks(adapter, 4), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), dash_dir="RIGHT"), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), dash_dir="FORWARD", jump_hold_ticks=3), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), jump_hold_ticks=4, dash_dir="BACK"), spec_ref=SPEC_T4)
    if err:
        return err
    st_end = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st_end, spec_ref=SPEC_T4)
    if err:
        return err
    if st_end.data.get("speedGear") != 0 or st_end.data.get("powerGear") != 3 or st_end.data.get("stamina") != 86.0:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Expected speedGear=0, powerGear=3, stamina=86.0: {st_end.data}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "Rebinds, 4-tick buffer, dash -1 gear, & bidirectional dash<->jump verified", SPEC_T4)


def _t4_w1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-04", ("B4", "B5", "B7", "C1")
    title = "6 movement-attack variants, mouse-curved slash, low-DEX wobble vs high Insight, & fast thrust"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"STR": 18.0, "DEX": 6.0, "INSIGHT": 30.0, "AGI": 16.0}), spec_ref=SPEC_T4)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st, spec_ref=SPEC_T4)
    if err:
        return err
    if st.data.get("extraStats") or abs(st.data.get("controlEffective", 0.0) - control_formula(6.0, 18.0, 16.0)) > 1e-6:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Control/extraStats mismatch: {st.data}", SPEC_T4)

    ins = adapter.query_insight_view(observer_insight=30.0)
    err = require_pass(tid, Tier.TIER4, fids, title, ins, spec_ref=SPEC_T4)
    if err:
        return err
    if ins.data.get("insightStage") != 4:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Expected Insight stage 4: {ins.data}", SPEC_T4)

    for mask in (0, 1, 2, 4, 8, 16):
        r = adapter.submit_input_frame(seq=_next_t4_seq(), movement_mask=mask, attack_action="SLASH", mouse_curve_delta_yaw=18.5, mouse_curve_delta_pitch=-4.0)
        err = require_pass(tid, Tier.TIER4, fids, title, r, spec_ref=SPEC_T4)
        if err:
            return err
    th = adapter.submit_input_frame(seq=_next_t4_seq(), attack_action="THRUST")
    err = require_pass(tid, Tier.TIER4, fids, title, th, spec_ref=SPEC_T4)
    if err:
        return err
    if th.data.get("damage_dealt") != round2(5.2 * str_melee_mult(18.0)):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"THRUST damage mismatch: {th.data}", SPEC_T4)

    miss_vital = apply_cross_counter_and_vital(base_damage=5.0, cross_counter_remaining_ticks=0, vital_hit=False)
    hit_vital = apply_cross_counter_and_vital(base_damage=5.0, cross_counter_remaining_ticks=0, vital_hit=True)
    d_head = resolve_defense_hit(current_defense=20.0, raw_damage=hit_vital["damage"], hit_location="HEAD", armor_grade="NONE_SHIRT")
    if miss_vital["damage"] != 5.0 or hit_vital["damage"] != 6.0 or d_head["w_loc"] != 1.5:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Vital precision/HEAD W_loc check failed", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "6 movement slashes, mouse curve, low-DEX vs Insight vital, & fast thrust verified", SPEC_T4)


def _t4_w1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-05", ("B6", "B7", "D5")
    title = "Control formula threshold progression catching auto-dodging Golem via curved skill derivative"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"DEX": 10.0, "STR": 10.0, "AGI": 10.0}), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T4)
    if err:
        return err
    sk_lo = adapter.submit_input_frame(seq=_next_t4_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT")
    err = require_pass(tid, Tier.TIER4, fids, title, sk_lo, spec_ref=SPEC_T4)
    if err:
        return err
    g_lo = adapter.trigger_golem_pattern(player_action={"straight_skill": True})
    err = require_pass(tid, Tier.TIER4, fids, title, g_lo, spec_ref=SPEC_T4)
    if err:
        return err
    if sk_lo.data.get("damage_dealt") != 11.5 or sk_lo.data.get("skill_form") not in (None, "STRAIGHT_SLASH") or g_lo.data.get("outcome") != "GOLEM_AUTO_DODGED_STRAIGHT":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Low-Control straight skill mismatch: sk={sk_lo.data}, g={g_lo.data}", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="set_stats", payload={"DEX": 18.0, "STR": 14.0, "AGI": 12.0}), spec_ref=SPEC_T4)
    if err:
        return err
    sk_hi = adapter.submit_input_frame(seq=_next_t4_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT")
    err = require_pass(tid, Tier.TIER4, fids, title, sk_hi, spec_ref=SPEC_T4)
    if err:
        return err
    g_hi = adapter.trigger_golem_pattern(player_action={"curved_skill": True})
    err = require_pass(tid, Tier.TIER4, fids, title, g_hi, spec_ref=SPEC_T4)
    if err:
        return err
    if sk_hi.data.get("damage_dealt") != round2(11.5 * str_melee_mult(14.0)) or sk_hi.data.get("skill_form") not in (None, "CURVED_SLASH") or g_hi.data.get("outcome") != "CURVED_SKILL_INTERCEPTED_DODGER":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"High-Control curved skill mismatch: sk={sk_hi.data}, g={g_hi.data}", SPEC_T4)

    ov = adapter.v1_tool_action(action="set_control_override", payload={"value": 8.0})
    err = require_pass(tid, Tier.TIER4, fids, title, ov, spec_ref=SPEC_T4)
    if err:
        return err
    clr = adapter.v1_tool_action(action="clear_control_override")
    err = require_pass(tid, Tier.TIER4, fids, title, clr, spec_ref=SPEC_T4)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st, spec_ref=SPEC_T4)
    if err:
        return err
    if ov.data.get("controlEffective") != 8.0 or abs(clr.data.get("controlEffective", 0.0) - 16.5) > 1e-6 or st.data.get("extraStats"):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Control override/clear mismatch: ov={ov.data}, clr={clr.data}, st={st.data}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "Control threshold -> curved derivative Golem catch & override verified", SPEC_T4)


def _t4_w1_06(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-06", ("C2", "C3", "D3")
    title = "Blade-first parry without telegraph, graze vs equal clash vs <=3t deflect -> Cross Counter x Vital stack"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"STR": 28.0, "REACTION": 5.0, "INSIGHT": 20.0, "DEF": 10.0}), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), power_gear_cmd=2), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T4)
    if err:
        return err
    par = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"parry": True})
    err = require_pass(tid, Tier.TIER4, fids, title, par, spec_ref=SPEC_T4)
    if err:
        return err
    df_ok = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"deflect": True, "back_ticks": 3, "power_lowered": True})
    err = require_pass(tid, Tier.TIER4, fids, title, df_ok, spec_ref=SPEC_T4)
    if err:
        return err
    df_no = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"deflect": True, "back_ticks": 4, "power_lowered": True})
    err = require_pass(tid, Tier.TIER4, fids, title, df_no, spec_ref=SPEC_T4)
    if err:
        return err
    if par.data.get("telegraph_visible_tick") != 8 or par.data.get("outcome") != "PARRY_SUCCESS" or df_ok.data.get("outcome") != "DEFLECT_CROSS_COUNTER_WINDOW" or df_no.data.get("outcome") != "HIT_TAKEN":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Parry/deflect workflow failed: par={par.data}, ok={df_ok.data}, no={df_no.data}", SPEC_T4)

    eq = evaluate_clash_or_deflect(power_a=10.0, power_b=10.8, tau_blade=0.25, tau_body_a=0.50)
    gr = evaluate_clash_or_deflect(power_a=10.0, power_b=10.0, tau_blade=0.25, tau_body_a=0.50, glancing=True)
    stk = apply_cross_counter_and_vital(base_damage=10.0, cross_counter_remaining_ticks=6, vital_hit=True)
    if eq["outcome"] != "EQUAL_CLASH" or eq["pause_ticks"] != 2 or gr["outcome"] != "GRAZE" or stk["damage"] != 15.0:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Clash/graze/stack oracle failed", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "Blade parry, <=3t deflect, equal clash, graze, & 1.50x stack verified", SPEC_T4)


def _t4_w1_07(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-07", ("B5", "C3", "C4")
    title = "Fast Thrust bypassing wide deflect, mutual hit, & Critical Stagger cancelling buffer/combat while allowing items"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0, "STR": 20.0, "VIT": 15.0}), spec_ref=SPEC_T4)
    if err:
        return err
    th = adapter.submit_input_frame(seq=_next_t4_seq(), attack_action="THRUST")
    err = require_pass(tid, Tier.TIER4, fids, title, th, spec_ref=SPEC_T4)
    if err:
        return err
    if th.data.get("damage_dealt") != round2(5.2 * str_melee_mult(20.0)):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"THRUST damage mismatch: {th.data}", SPEC_T4)

    byp = evaluate_clash_or_deflect(power_a=1.0, power_b=2.0, tau_blade=0.45, tau_body_a=0.30, deflect_back_ticks=1, deflect_power_lowered=True, attack_b_is_fast_thrust=True)
    mut = evaluate_clash_or_deflect(power_a=10.0, power_b=10.0, tau_blade=0.60, tau_body_a=0.30, tau_body_b=0.35)
    if byp["outcome"] != "THRUST_BYPASSED_DEFLECT" or mut["outcome"] != "MUTUAL_HIT":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Bypass/mutual hit mismatch: byp={byp}, mut={mut}", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), attack_action="SLASH"), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), speed_gear_cmd=2), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="inflict_stagger", payload={"stagger": 100.0, "critically_staggered": True}), spec_ref=SPEC_T4)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st, spec_ref=SPEC_T4)
    if err:
        return err
    if not st.data.get("criticallyStaggered") or st.data.get("bufferRemainingTicks") != 0:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Critical stagger did not cancel buffer: {st.data}", SPEC_T4)

    for blocked_kwargs in ({"attack_action": "SLASH"}, {"attack_action": "THRUST"}, {"attack_action": "SKILL"}, {"dash_dir": "FORWARD"}, {"jump_hold_ticks": 3}):
        r = adapter.submit_input_frame(seq=_next_t4_seq(), **blocked_kwargs)
        blk = guard_non_blocked(tid, Tier.TIER4, fids, title, r, spec_ref=SPEC_T4)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED" or not r.data.get("item_use_allowed"):
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Input {blocked_kwargs} not blocked cleanly: {r.data}", SPEC_T4)

    decay = step_stagger_meter(current_stagger=50.0, str_stat=20.0, vit_stat=15.0, idle_ticks=20)
    if decay["stagger"] >= 50.0:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Sub-threshold stagger did not decay: {decay}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "Fast thrust bypass, mutual hit, & Critical Stagger block/item-allow verified", SPEC_T4)


def _t4_w1_08(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-08", ("C1", "C5", "G2")
    title = "Equal-stamina balance: high-AGI vs soft direct-HP target vs high-STR/Power vs armored Golem"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"AGI": 30.0, "STR": 10.0, "VIT": 20.0}), spec_ref=SPEC_T4)
    if err:
        return err
    r_a = adapter.submit_input_frame(seq=_next_t4_seq(), speed_gear_cmd=3, attack_action="SLASH")
    err = require_pass(tid, Tier.TIER4, fids, title, r_a, spec_ref=SPEC_T4)
    if err:
        return err

    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"STR": 30.0, "AGI": 10.0, "VIT": 20.0}), spec_ref=SPEC_T4)
    if err:
        return err
    r_b = adapter.submit_input_frame(seq=_next_t4_seq(), power_gear_cmd=3, attack_action="SLASH")
    err = require_pass(tid, Tier.TIER4, fids, title, r_b, spec_ref=SPEC_T4)
    if err:
        return err
    if r_a.data.get("damage_dealt") != 6.0 or r_b.data.get("damage_dealt") != 16.8:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Preset A/B damage mismatch: a={r_a.data}, b={r_b.data}", SPEC_T4)

    agi_soft = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=10.0, agi_stat=30.0, power_gear=0, speed_gear=3, target_defense=0.0, target_armor_grade="NONE_SHIRT", target_max_hp=200.0)
    str_soft = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=30.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=0.0, target_armor_grade="NONE_SHIRT", target_max_hp=200.0)
    agi_arm = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=10.0, agi_stat=30.0, power_gear=0, speed_gear=3, target_defense=50.0, target_armor_grade="HEAVY", target_max_hp=200.0)
    str_arm = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=30.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=50.0, target_armor_grade="HEAVY", target_max_hp=200.0)
    if agi_soft["total_hp_damage"] <= str_soft["total_hp_damage"] or str_arm["total_defense_drained"] <= agi_arm["total_defense_drained"] or str_arm["total_hp_damage"] <= agi_arm["total_hp_damage"]:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Balance crossover failed: agi_soft={agi_soft}, str_soft={str_soft}, agi_arm={agi_arm}, str_arm={str_arm}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "Equal-stamina AGI soft vs STR armored crossover verified", SPEC_T4)


def _t4_w1_09(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-09", ("D2", "D3", "D4", "H1")
    title = "Iron Golem 4+ patterns & W1 obstacle auto-dodge (open/wall/cliff/overlapping AoE/low stamina/manual override)"
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.query_w1_world(zone="all"), spec_ref=SPEC_T4)
    if err:
        return err
    region_dir = _get_region_dir(adapter)
    if region_dir is not None and region_dir.is_dir():
        mca = load_mca_reader(adapter.workspace)
        reader = mca.MultiRegionReader(region_dir)
        if reader.get_block_name(810, 81, 650) in ("air", "cave_air", "void_air") or reader.get_block_name(814, 81, 640) in ("air", "cave_air", "void_air"):
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Missing W1 ledge (X=810) or wall (X=814) blocks in MCA", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"AGI": 20.0, "VIT": 10.0, "REACTION": 20.0, "INSIGHT": 20.0}), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T4)
    if err:
        return err

    for pid in ("HAMLET_GOLEM_FRONT_SMASH", "HAMLET_GOLEM_BLADE_SLASH", "HAMLET_GOLEM_HEAVY_CLEAVE", "HAMLET_GOLEM_WIDE_SHOCKWAVE"):
        r = adapter.trigger_golem_pattern(pattern_id=pid)
        err = require_pass(tid, Tier.TIER4, fids, title, r, spec_ref=SPEC_T4)
        if err:
            return err
        if not r.data.get("parry_tier_revealed") or "telegraph_visible_tick" not in r.data:
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Telegraph metadata missing for {pid}: {r.data}", SPEC_T4)

    r_open = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    r_wall = adapter.trigger_golem_pattern(golem_options={"wall_behind": True}, player_action={"auto_dodge": True})
    r_cliff = adapter.trigger_golem_pattern(golem_options={"cliff_behind": True}, player_action={"auto_dodge": True})
    r_ov = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_WIDE_SHOCKWAVE", golem_options={"overlapping_aoe": True}, player_action={"auto_dodge": True})
    r_man = adapter.trigger_golem_pattern(golem_options={"wall_behind": True}, player_action={"auto_dodge": True, "manual_dodge": True})
    for r in (r_open, r_wall, r_cliff, r_ov, r_man):
        err = require_pass(tid, Tier.TIER4, fids, title, r, spec_ref=SPEC_T4)
        if err:
            return err
    if (
        r_open.data.get("outcome") != "AUTO_DODGE_SUCCESS"
        or r_wall.data.get("auto_dodge_blocked_reason") != "WALL_OBSTRUCTION"
        or r_cliff.data.get("auto_dodge_blocked_reason") != "CLIFF_HAZARD"
        or r_ov.data.get("auto_dodge_blocked_reason") != "OVERLAPPING_AOE"
        or r_man.data.get("outcome") != "MANUAL_DODGE_OVERRIDE_SUCCESS"
    ):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Auto-dodge / obstacle / manual override check failed", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="set_resources", payload={"stamina": 4.0}), spec_ref=SPEC_T4)
    if err:
        return err
    r_low = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    err = require_pass(tid, Tier.TIER4, fids, title, r_low, spec_ref=SPEC_T4)
    if err:
        return err
    if r_low.data.get("auto_dodge_blocked_reason") != "LOW_STAMINA" or r_low.data.get("outcome") != "HIT_TAKEN":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Expected LOW_STAMINA at stamina=4.0: {r_low.data}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "All 4 Golem patterns & W1 obstacle/manual/stamina auto-dodge matrix verified", SPEC_T4)


def _t4_w1_10(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-10", ("E1", "E2", "G4")
    title = "Solo Humanoid PvP duel: ambush origAgi -> frozen engagementAgi (A0->B) -> 3rd-party join/leave (4t update)"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"AGI": 12.0, "REACTION": 18.0}), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(
        tid,
        Tier.TIER4,
        fids,
        title,
        adapter.spawn_humanoid_opponent(opponent_id="bot_1", stats={"AGI": 22.0, "STR": 14.0}, scripted_sequence=[{"tick": 0, "action": "SLASH"}]),
        spec_ref=SPEC_T4,
    )
    if err:
        return err
    pre = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, pre, spec_ref=SPEC_T4)
    if err:
        return err
    if pre.data.get("engagementAgi") is not None:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Pre-circle ambush should have engagementAgi=None: {pre.data}", SPEC_T4)

    c0 = adapter.query_pvp_circle(circle_id="w1_duel_10", action="start", payload={"agi_1": 12.0, "agi_2": 22.0, "stagger": 20.0})
    err = require_pass(tid, Tier.TIER4, fids, title, c0, spec_ref=SPEC_T4)
    if err:
        return err
    if c0.data["A0"] != 17.0 or c0.data["B"] != 12.0 or c0.data["participants"]["tester"] != 9.5 or c0.data["participants"]["bot_1"] != 14.5 or c0.data["update_interval_ticks"] != 4:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Circle start A0/B mismatch: {c0.data}", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="set_stats", payload={"AGI": 35.0}), spec_ref=SPEC_T4)
    if err:
        return err
    st_mid = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st_mid, spec_ref=SPEC_T4)
    if err:
        return err
    if st_mid.data.get("engagementAgi") != 9.5:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Frozen engagementAgi mutated after AGI edit: {st_mid.data}", SPEC_T4)

    cj = adapter.query_pvp_circle(circle_id="w1_duel_10", player_id="bot_3", action="join", payload={"agi": 18.0})
    cl = adapter.query_pvp_circle(circle_id="w1_duel_10", player_id="bot_3", action="leave")
    sc = adapter.v1_tool_action(action="launch_scenario", payload={"scenario": "3rd_joiner", "circle_id": "w1_duel_launch"})
    log = adapter.v1_tool_action(action="read_judgment_log")
    for r in (cj, cl, sc, log):
        err = require_pass(tid, Tier.TIER4, fids, title, r, spec_ref=SPEC_T4)
        if err:
            return err
    if cj.data["circleRadius"] <= c0.data["circleRadius"] or cl.data["circleRadius"] != c0.data["circleRadius"] or not log.data.get("hud_isolated"):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Join/leave/log mismatch: cj={cj.data}, cl={cl.data}, log={log.data}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "Humanoid PvP duel, ambush, frozen engagementAgi, & 3rd joiner verified", SPEC_T4)


def _t4_w1_11(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-11", ("E3", "F6", "G4")
    title = "Observer-specific 4-stage PvP Insight progression (Motion -> +HP -> +AGI/STR -> +Preparing Skill) w/ zero leak"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.spawn_humanoid_opponent(opponent_id="bot_ins", stats={"AGI": 18.0, "STR": 16.0, "VIT": 25.0}), spec_ref=SPEC_T4)
    if err:
        return err

    s1 = adapter.query_insight_view(target_id="bot_ins", observer_insight=10.0)
    s2 = adapter.query_insight_view(target_id="bot_ins", observer_insight=14.0)
    s3 = adapter.query_insight_view(target_id="bot_ins", observer_insight=20.0)
    s4 = adapter.query_insight_view(target_id="bot_ins", observer_insight=28.0)
    log = adapter.v1_tool_action(action="read_judgment_log")
    for r in (s1, s2, s3, s4, log):
        err = require_pass(tid, Tier.TIER4, fids, title, r, spec_ref=SPEC_T4)
        if err:
            return err

    if (
        s1.data.get("insightStage") != 1
        or any(k in s1.data for k in ("hpBandOrValue", "agiStrSummary", "preparingSkillId"))
        or s2.data.get("insightStage") != 2
        or "hpBandOrValue" not in s2.data
        or "agiStrSummary" in s2.data
        or s3.data.get("insightStage") != 3
        or "agiStrSummary" not in s3.data
        or "preparingSkillId" in s3.data
        or s4.data.get("insightStage") != 4
        or "preparingSkillId" not in s4.data
        or not log.data.get("hud_isolated")
    ):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"4-stage Insight progression leaked/mismatched: {[s1.data, s2.data, s3.data, s4.data]}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "4-stage PvP Insight progression & isolated diagnostic log verified", SPEC_T4)


def _t4_w1_12(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-12", ("E4", "E5", "G4")
    title = "PvE Golem interruption in active PvP circle (PAUSED -> RESUMED) & ranged >=8 block hit-time circle check"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.spawn_humanoid_opponent(opponent_id="bot_1"), spec_ref=SPEC_T4)
    if err:
        return err
    sc = adapter.v1_tool_action(
        action="launch_scenario",
        payload={"scenario": "golem_interruption", "circle_id": "w1_pvp_12", "agi_1": 12.0, "agi_2": 22.0, "stagger": 42.0},
    )
    err = require_pass(tid, Tier.TIER4, fids, title, sc, spec_ref=SPEC_T4)
    if err:
        return err
    c_paused = adapter.query_pvp_circle(circle_id="w1_pvp_12", action="status")
    err = require_pass(tid, Tier.TIER4, fids, title, c_paused, spec_ref=SPEC_T4)
    if err:
        return err
    st_paused = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st_paused, spec_ref=SPEC_T4)
    if err:
        return err
    if c_paused.data.get("circleState") != "PAUSED" or not c_paused.data.get("pveAggroActive") or c_paused.data.get("preserved_stagger") != 42.0 or st_paused.data.get("engagementAgi") != 9.5:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Paused PvP circle state lost: c={c_paused.data}, st={st_paused.data}", SPEC_T4)

    join_blk = adapter.query_pvp_circle(circle_id="w1_pvp_12", player_id="joiner_12", action="join")
    blk = guard_non_blocked(tid, Tier.TIER4, fids, title, join_blk, spec_ref=SPEC_T4)
    if blk:
        return blk
    if join_blk.passed or join_blk.data.get("reason") != "CIRCLE_PAUSED":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Join allowed on PAUSED circle: {join_blk.data}", SPEC_T4)

    r_paused = adapter.fire_ranged_pvp(distance_blocks=10.0, pause_circle_before_impact=True)
    resumed = adapter.query_pvp_circle(circle_id="w1_pvp_12", action="resume_pve")
    r_active = adapter.fire_ranged_pvp(distance_blocks=10.0)
    r_end = adapter.fire_ranged_pvp(distance_blocks=10.0, end_circle_before_impact=True)
    for r in (r_paused, resumed, r_active, r_end):
        err = require_pass(tid, Tier.TIER4, fids, title, r, spec_ref=SPEC_T4)
        if err:
            return err
    r_short = adapter.fire_ranged_pvp(distance_blocks=7.9)
    blk_s = guard_non_blocked(tid, Tier.TIER4, fids, title, r_short, spec_ref=SPEC_T4)
    if blk_s:
        return blk_s

    if (
        not r_paused.data.get("hit_applied")
        or resumed.data.get("circleState") != "ACTIVE"
        or resumed.data.get("preserved_stagger") != 42.0
        or not r_active.data.get("hit_applied")
        or r_short.passed
        or r_short.data.get("hit_applied") is not False
        or r_short.data.get("reason") != "DISTANCE_BELOW_8_BLOCKS"
        or r_end.data.get("hit_applied") is not False
        or r_end.data.get("circle_state_at_impact") != "ENDED"
        or r_end.data.get("reason") not in ("CIRCLE_ENDED", "CIRCLE_NOT_FOUND")
    ):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"PvP interruption/resumption/ranged hit-time validation failed: short={r_short.data}, end={r_end.data}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "PvE interruption pause/resume & ranged hit-time circle validation verified", SPEC_T4)


def _t4_w1_13(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-13", ("G2", "G3")
    title = "V1-2/V1-3 comparison presets -> individual resource resets -> atomic episodeGenerationId reset rejecting stale actions"
    err = require_pass(tid, Tier.TIER4, fids, title, reset_tester_episode(adapter, stats={"DEX": 10.0, "STR": 10.0, "AGI": 10.0, "VIT": 20.0, "DEF": 15.0}), spec_ref=SPEC_T4)
    if err:
        return err
    ep1_resp = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, ep1_resp, spec_ref=SPEC_T4)
    if err:
        return err
    ep1 = int(ep1_resp.data["episodeGenId"])

    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="set_control_override", payload={"value": 20.0}), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="clear_control_override"), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="set_stats", payload={"AGI": 28.0}), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), speed_gear_cmd=2, dash_dir="FORWARD"), spec_ref=SPEC_T4)
    if err:
        return err
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="reset_resources", payload={"resources": ["speed_gear"]}), spec_ref=SPEC_T4)
    if err:
        return err
    st_mid = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER4, fids, title, st_mid, spec_ref=SPEC_T4)
    if err:
        return err
    if st_mid.data.get("speedGear") != 0 or st_mid.data.get("stamina", 999.0) >= 150.0:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Single speed_gear reset failed: {st_mid.data}", SPEC_T4)

    err = require_pass(tid, Tier.TIER4, fids, title, adapter.v1_tool_action(action="reset_resources", payload={"resources": "all"}), spec_ref=SPEC_T4)
    if err:
        return err
    ep2_resp = adapter.v1_tool_action(action="reset_episode")
    err = require_pass(tid, Tier.TIER4, fids, title, ep2_resp, spec_ref=SPEC_T4)
    if err:
        return err
    ep2 = int(ep2_resp.data["episodeGenId"])
    if ep2 != ep1 + 1:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Expected ep2={ep1+1}, got {ep2}", SPEC_T4)

    stale = adapter.submit_input_frame(seq=_next_t4_seq(), episode_gen_id=ep1, attack_action="SLASH")
    blk = guard_non_blocked(tid, Tier.TIER4, fids, title, stale, spec_ref=SPEC_T4)
    if blk:
        return blk
    if stale.passed or stale.data.get("reason") != "STALE_EPISODE_GEN_ID":
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Stale ep1 frame accepted: {stale.data}", SPEC_T4)
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.submit_input_frame(seq=_next_t4_seq(), episode_gen_id=ep2, attack_action="SLASH"), spec_ref=SPEC_T4)
    if err:
        return err
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "Presets, granular resource resets, & atomic episodeGenId reset verified", SPEC_T4)


def _t4_w1_14(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-14", ("G1", "I1")
    title = "V1-vs-V2 isolation & permission guard (V2 25568 blocked even for OP; non-OP blocked; UUID/doom isolation)"
    pres = adapter.check_preservation()
    err = require_pass(tid, Tier.TIER4, fids, title, pres, spec_ref=SPEC_T4)
    if err:
        return err
    v2 = adapter.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
    err = require_pass(tid, Tier.TIER4, fids, title, v2, spec_ref=SPEC_T4)
    if err:
        return err
    if v2.data.get("allowed") is not False:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"V1 tools allowed on V2: {v2.data}", SPEC_T4)

    for act in ("set_stats", "reset_episode", "read_judgment_log", "launch_scenario"):
        unauth = adapter.v1_tool_action(action=act, is_op=False)
        err = require_pass(tid, Tier.TIER4, fids, title, unauth, spec_ref=SPEC_T4)
        if err:
            return err
        if unauth.data.get("allowed") is not False or unauth.data.get("reason") != "MISSING_DEV_PERMISSION":
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Non-OP {act} not blocked: {unauth.data}", SPEC_T4)

    for fp in sorted(FORBIDDEN_PORTS):
        try:
            LiveCombatV1Adapter(port=fp, workspace=adapter.workspace)
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Forbidden port {fp} did not raise ContractError", SPEC_T4)
        except ContractError:
            pass

    if pres.data.get("missing_preserved_dirs"):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Missing preserved dirs: {pres.data}", SPEC_T4)
    if not ("mca_reader_intact" in pres.data or "v2_profiles_intact" in pres.data):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Preservation response missing integrity fields: {pres.data}", SPEC_T4)
    if "mca_reader_intact" in pres.data and not pres.data.get("mca_reader_intact"):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Live preservation failed: {pres.data}", SPEC_T4)
    if "v2_profiles_intact" in pres.data and not pres.data.get("v2_profiles_intact"):
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"V2 profiles integrity failed: {pres.data}", SPEC_T4)
    world_obj = getattr(adapter, "world", None)
    if world_obj is not None and hasattr(world_obj, "v2_profiles_snapshot"):
        if world_obj.v2_profiles_snapshot.get("v2_player", {}).get("job") != "MAGE":
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "V2 profile snapshot contaminated", SPEC_T4)
    srv_root = getattr(adapter, "server_root", None)
    if srv_root is not None:
        v2_cfg_path = Path(srv_root) / "three-continents-v2-dev" / "plugins" / "IsekaiRpg" / "config.yml"
        if v2_cfg_path.is_file():
            v2_cfg = parse_isekai_config_summary(v2_cfg_path)
            if v2_cfg.get("hamlet.iron-golem.enabled") is not False:
                return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"V2 config contaminated: {v2_cfg}", SPEC_T4)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "V1-vs-V2 isolation, non-OP blocks, & forbidden port guards verified", SPEC_T4)


def _t4_w1_15(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-W1-15", ("H1", "I1", "I2", "I3")
    title = "W1 6-zone survey & Solsaemtteul preservation + archived assets + 개발자-소통.md (-16/-18/-19) audit"
    err = require_pass(tid, Tier.TIER4, fids, title, adapter.query_w1_world(zone="all"), spec_ref=SPEC_T4)
    if err:
        return err

    coords_path = adapter.workspace / "work" / "outline-hamlet" / "coordinates.json"
    if not coords_path.is_file():
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Missing coordinates.json at {coords_path}", SPEC_T4)
    coords = json.loads(coords_path.read_text(encoding="utf-8"))
    wx0, wz0, wx1, wz1 = W1_BOUNDS
    for farm in coords.get("farmhouses", []):
        for key in ("house_entrance", "field_center"):
            fx, fz = farm[key]["x"], farm[key]["z"]
            if wx0 <= fx <= wx1 and wz0 <= fz <= wz1:
                return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Farmhouse {farm['id']} overlaps W1 bounds", SPEC_T4)

    region_dir = _get_region_dir(adapter)
    if region_dir is not None and region_dir.is_dir():
        mca = load_mca_reader(adapter.workspace)
        reader = mca.MultiRegionReader(region_dir)
        sol_ok = all(
            (
                reader.get_block_name(xyz[0], xyz[1], xyz[2]) != "bedrock"
                and reader.get_block_name(xyz[0], xyz[1] - 1, xyz[2]) != "air"
                if name == "well"
                else mca.resolve_spawn_foot(reader, *xyz) is not None
            )
            for name, xyz in SOLSAEMTTEUL_PRESERVED.items()
        )
        gate_clear = all(reader.get_block_name(782, y, z) in ("air", "cave_air", "void_air") for y in (81, 82) for z in range(648, 653))
        ledge_ok = reader.get_block_name(810, 81, 650) not in ("air", "cave_air", "void_air")
        wall_ok = all(reader.get_block_name(814, y, 640) not in ("air", "cave_air", "void_air") for y in (81, 82))
        wait_ok = mca.resolve_spawn_foot(reader, *W1_WAITING_RESET_POINT) is not None
        bfs_sol_w1 = mca.walkable_bfs(reader, SOLSAEMTTEUL_PRESERVED["spawn"], [W1_WAITING_RESET_POINT], bounds=(608, 592, 831, 687), max_nodes=80000)
        bfs_core = mca.walkable_bfs(reader, W1_ARENA_ENTRY, [W1_GOLEM_SPAWN], bounds=W1_BOUNDS, max_nodes=80000)
        if len(W1_REQUIRED_ZONES) != 6 or not (sol_ok and gate_clear and ledge_ok and wall_ok and wait_ok and bfs_sol_w1.get("found") and bfs_core.get("found")):
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "W1 6-zone/Solsaemtteul MCA audit failed", SPEC_T4)

    pres = adapter.check_preservation()
    err = require_pass(tid, Tier.TIER4, fids, title, pres, spec_ref=SPEC_T4)
    if err:
        return err
    pycache_dirs = list((adapter.workspace / "tests" / "e2e_v1_combat").rglob("__pycache__"))
    if pycache_dirs:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Found forbidden __pycache__ dirs: {pycache_dirs}", SPEC_T4)

    comm_path = adapter.workspace / "개발자-소통.md"
    if not comm_path.is_file():
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Missing 개발자-소통.md at {comm_path}", SPEC_T4)
    comm_txt = comm_path.read_text(encoding="utf-8", errors="replace")

    srv_dir = getattr(adapter, "server_dir", None)
    if srv_dir is not None and "backups_present" in pres.data:
        if pres.data.get("missing_preserved_dirs") or not pres.data.get("mca_reader_intact") or not pres.data.get("backups_present") or len(pres.data.get("staff_names_found", [])) != len(DEFAULT_STAFF_NAMES):
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Live preservation/backups/staff audit failed: {pres.data}", SPEC_T4)
        props = parse_server_properties(Path(srv_dir) / "server.properties")
        if props.get("server-port") != str(V1_TARGET_PORT) or props.get("level-name") != V1_WORLD_NAME:
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Live V1 server.properties mismatch: {props}", SPEC_T4)
        ok, errs, meta = validate_comm_doc(comm_txt, require_completed_evidence=True)
        if not ok:
            statuses = meta.get("statuses", {})
            if any(statuses.get(s) in ("대기", "진행 중", "확인 필요") for s in ("16", "18", "19")):
                return make_result(tid, Tier.TIER4, fids, title, Verdict.BLOCKED_UNIMPLEMENTED, f"Live -16/-18/-19 comm records pending completion: {errs}", SPEC_T4, meta)
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Live 개발자-소통.md failed: {errs}", SPEC_T4, meta)
    else:
        ok_real, errs_real, meta_real = validate_comm_doc(comm_txt, require_completed_evidence=False)
        ok_synth, errs_synth, _ = validate_comm_doc(_SYNTH_VALID_COMM_T4, require_completed_evidence=True)
        bad_comm = _SYNTH_VALID_COMM_T4.replace("전투·몬스터·보스 직원", "익명")
        ok_bad, _, _ = validate_comm_doc(bad_comm, require_completed_evidence=True)
        if not ok_real or not ok_synth or ok_bad:
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Comm validation failed: real={errs_real}, synth={errs_synth}, ok_bad={ok_bad}", SPEC_T4, meta_real)
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "W1 6 zones, Solsaemtteul, preservation, hygiene & 개발자-소통.md audit verified", SPEC_T4)


# ---------------------------------------------------------------------------
# T4-VIS-01 .. T4-VIS-07: Objective Visual Rubric Screenshot Scenarios
# ---------------------------------------------------------------------------

def _t4_vis_01(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-VIS-01", ("A5", "F1", "F4")
    title = "Visual Rubric: In-combat 3rd-person silhouette, bottom-center HUD, dark palette, glint/sparks, zero banned artifacts"
    shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
    err = require_pass(tid, Tier.TIER4, fids, title, shot, spec_ref=SPEC_T4)
    if err:
        return err
    rub = adapter.run_visual_rubric(image_path=Path(shot.data["image_path"]), scenario_id=tid, expected_profile={"mode": "in_combat"})
    err = require_pass(tid, Tier.TIER4, fids, title, rub, spec_ref=SPEC_T4)
    if err:
        return err
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, rub.detail, SPEC_T4, rub.data)


def _t4_vis_02(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-VIS-02", ("F1",)
    title = "Visual Rubric: Out-of-combat HUD auto-fade (>= 55% contrast reduction vs in-combat baseline)"
    s_out = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-02")
    err = require_pass(tid, Tier.TIER4, fids, title, s_out, spec_ref=SPEC_T4)
    if err:
        return err
    s_in = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
    err = require_pass(tid, Tier.TIER4, fids, title, s_in, spec_ref=SPEC_T4)
    if err:
        return err
    rub = adapter.run_visual_rubric(
        image_path=Path(s_out.data["image_path"]),
        scenario_id=tid,
        expected_profile={"mode": "out_of_combat", "baseline_in_combat": s_in.data["image_path"]},
    )
    err = require_pass(tid, Tier.TIER4, fids, title, rub, spec_ref=SPEC_T4)
    if err:
        return err
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, rub.detail, SPEC_T4, rub.data)


def _t4_vis_03(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-VIS-03", ("F2", "F4")
    title = "Visual Rubric: Scientist cold silver-blue geometric lines + defense rupture cracks + dark arterial blood vignette"
    s_shatter = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-03")
    err = require_pass(tid, Tier.TIER4, fids, title, s_shatter, spec_ref=SPEC_T4)
    if err:
        return err
    s_base = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
    if s_base.verdict == Verdict.FAIL:
        return propagate_failure(tid, Tier.TIER4, fids, title, s_base, SPEC_T4)
    baseline_path = s_base.data["image_path"] if s_base.passed else None
    if baseline_path is not None:
        hl = check_hairline_and_cold_lines(baseline_path)
        if not hl.passed or hl.metrics.get("silver_blue_frac", 0.0) < 0.002:
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Baseline cold silver-blue lines failed: {hl.detail}", SPEC_T4, hl.metrics)
    rub = adapter.run_visual_rubric(
        image_path=Path(s_shatter.data["image_path"]),
        scenario_id=tid,
        expected_profile={"mode": "defense_shatter", "baseline_img": baseline_path},
    )
    err = require_pass(tid, Tier.TIER4, fids, title, rub, spec_ref=SPEC_T4)
    if err:
        return err
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, rub.detail, SPEC_T4, rub.data)


def _t4_vis_04(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-VIS-04", ("B2", "F3")
    title = "Visual Rubric: Forged gear dial/notches (0..3) & distinct ~0.2s buffered target tier indicator"
    s_buf = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-04")
    err = require_pass(tid, Tier.TIER4, fids, title, s_buf, spec_ref=SPEC_T4)
    if err:
        return err
    s_act = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
    err = require_pass(tid, Tier.TIER4, fids, title, s_act, spec_ref=SPEC_T4)
    if err:
        return err
    rub = adapter.run_visual_rubric(
        image_path=Path(s_buf.data["image_path"]),
        scenario_id=tid,
        expected_profile={"mode": "gear_buffer", "active_img": s_act.data["image_path"]},
    )
    err = require_pass(tid, Tier.TIER4, fids, title, rub, spec_ref=SPEC_T4)
    if err:
        return err
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, rub.detail, SPEC_T4, rub.data)


def _t4_vis_05(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-VIS-05", ("D3", "F5")
    title = "Visual Rubric: 3D PvE telegraph space-cleaving contour, inward fill, & grayscale (L) parry-tier discrimination"
    s_main = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-05")
    err = require_pass(tid, Tier.TIER4, fids, title, s_main, spec_ref=SPEC_T4)
    if err:
        return err

    tier_shots: Dict[str, Any] = {}
    missing: List[str] = []
    for k, sc in (("unparryable", "T4-VIS-05-unparryable"), ("parryable", "T4-VIS-05-parryable"), ("heavy", "T4-VIS-05-heavy")):
        r = adapter.capture_or_load_screenshot(scenario_id=sc)
        if r.passed:
            tier_shots[k] = r.data["image_path"]
        elif r.verdict == Verdict.FAIL:
            return propagate_failure(tid, Tier.TIER4, fids, title, r, SPEC_T4)
        else:
            missing.append(sc)
    if missing:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.BLOCKED_UNIMPLEMENTED, f"Missing companion telegraph screenshots: {', '.join(missing)}", SPEC_T4)

    profile: Dict[str, Any] = {"mode": "telegraph_grayscale", "telegraphs_by_tier": tier_shots}
    s_early = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-05-early")
    s_late = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-05-late")
    if s_early.verdict == Verdict.FAIL:
        return propagate_failure(tid, Tier.TIER4, fids, title, s_early, SPEC_T4)
    if s_late.verdict == Verdict.FAIL:
        return propagate_failure(tid, Tier.TIER4, fids, title, s_late, SPEC_T4)
    if s_early.passed and s_late.passed:
        profile["progress_pair"] = (s_early.data["image_path"], s_late.data["image_path"])

    rub = adapter.run_visual_rubric(image_path=Path(s_main.data["image_path"]), scenario_id=tid, expected_profile=profile)
    err = require_pass(tid, Tier.TIER4, fids, title, rub, spec_ref=SPEC_T4)
    if err:
        return err
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, rub.detail, SPEC_T4, rub.data)


def _t4_vis_06(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-VIS-06", ("F6", "G4")
    title = "Visual Rubric: Separated black-iron/parchment V1 diagnostic menu vs clean observer-filtered gameplay HUD"
    s_open = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-06")
    err = require_pass(tid, Tier.TIER4, fids, title, s_open, spec_ref=SPEC_T4)
    if err:
        return err
    s_closed = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-06-closed")
    if s_closed.verdict == Verdict.FAIL:
        return propagate_failure(tid, Tier.TIER4, fids, title, s_closed, SPEC_T4)
    if not s_closed.passed:
        s_closed = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
        err = require_pass(tid, Tier.TIER4, fids, title, s_closed, spec_ref=SPEC_T4)
        if err:
            return err

    profile: Dict[str, Any] = {"mode": "v1_menu_separation", "menu_closed_img": s_closed.data["image_path"]}
    s_hi = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-06-high-insight")
    if s_hi.verdict == Verdict.FAIL:
        return propagate_failure(tid, Tier.TIER4, fids, title, s_hi, SPEC_T4)
    if s_hi.passed:
        profile["closed_high_insight_img"] = s_hi.data["image_path"]

    rub = adapter.run_visual_rubric(image_path=Path(s_open.data["image_path"]), scenario_id=tid, expected_profile=profile)
    err = require_pass(tid, Tier.TIER4, fids, title, rub, spec_ref=SPEC_T4)
    if err:
        return err
    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, rub.detail, SPEC_T4, rub.data)


def _t4_vis_07(adapter: CombatV1Adapter) -> TestResult:
    tid, fids = "T4-VIS-07", ("F1", "F2", "F3", "F4", "F5", "F6")
    title = "Visual Rubric Adversarial Gate: Reject all 6 banned artifacts, thick frames, unshattered vignette, & isoluminant telegraphs"
    # Gate on real baseline screenshot + in_combat rubric first so --live never fakes PASS
    s_base = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
    err = require_pass(tid, Tier.TIER4, fids, title, s_base, spec_ref=SPEC_T4)
    if err:
        return err
    base_rub = adapter.run_visual_rubric(image_path=Path(s_base.data["image_path"]), scenario_id=f"{tid}_base", expected_profile={"mode": "in_combat"})
    err = require_pass(tid, Tier.TIER4, fids, title, base_rub, spec_ref=SPEC_T4)
    if err:
        return err

    base_im = Image.open(s_base.data["image_path"]).convert("RGB")
    w, h = base_im.size

    def _scaled_pt(x: float, y: float) -> Tuple[int, int]:
        return (int(round(x * w / 1152.0)), int(round(y * h / 720.0)))

    # Inject all 6 banned artifacts onto copies of the gated baseline and assert each is caught
    neg_rib = base_im.copy()
    d = ImageDraw.Draw(neg_rib)
    d.line([_scaled_pt(420, 260), _scaled_pt(910, 440)], fill=(224, 102, 255), width=max(10, int(22 * h / 720.0)))
    d.line([_scaled_pt(430, 264), _scaled_pt(900, 436)], fill=(255, 255, 255), width=max(4, int(8 * h / 720.0)))

    neg_rain = base_im.copy()
    dr = ImageDraw.Draw(neg_rain)
    for x0, x1, col in ((296, 366, (255, 20, 20)), (366, 436, (255, 190, 0)), (436, 508, (20, 255, 60)), (644, 750, (0, 210, 255)), (750, 856, (210, 0, 255))):
        p0, p1 = _scaled_pt(x0, 558), _scaled_pt(x1, 584)
        dr.rectangle([p0[0], p0[1], p1[0], p1[1]], fill=col)

    neg_nums = base_im.copy()
    _draw_pixel_text(ImageDraw.Draw(neg_nums), *_scaled_pt(355, 165), "6.6 12.4", fill=(255, 255, 255), scale=max(2, int(3 * h / 720.0)))

    neg_chat = base_im.copy()
    _draw_pixel_text(ImageDraw.Draw(neg_chat), *_scaled_pt(28, 460), "[ 12.20 / s ] DPS", fill=(255, 204, 24), scale=max(2, int(2 * h / 720.0)))

    neg_bull = base_im.copy()
    db = ImageDraw.Draw(neg_bull)
    b0, b1 = _scaled_pt(348, 252), _scaled_pt(424, 328)
    db.ellipse([b0[0], b0[1], b1[0], b1[1]], fill=(24, 24, 28), outline=(255, 255, 255), width=max(4, int(6 * h / 720.0)))

    neg_flash = base_im.copy()
    f0, f1 = _scaled_pt(490, 210), _scaled_pt(645, 420)
    ImageDraw.Draw(neg_flash).rectangle([f0[0], f0[1], f1[0], f1[1]], fill=(235, 60, 60))

    for name, im, key in (
        ("neon_ribbon", neg_rib, "banned_neon_ribbon"),
        ("rainbow_hud", neg_rain, "banned_rainbow_hud"),
        ("floating_numbers", neg_nums, "banned_floating_numbers"),
        ("chat_dps", neg_chat, "banned_chat_dps"),
        ("white_bullseye", neg_bull, "banned_white_bullseye"),
        ("vanilla_red_flash", neg_flash, "banned_vanilla_red_flash"),
    ):
        chk = check_palette_and_banned_artifacts(im)
        if chk.passed or not chk.metrics.get(key):
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Adversarial artifact '{name}' was NOT caught: {chk.detail}", SPEC_T4, chk.metrics)

    # Thick border & vignette-without-shatter injections
    neg_thick = base_im.copy()
    dt = ImageDraw.Draw(neg_thick)
    for x0, y0, x1, y1, col in (
        (295, 556, 510, 586, (158, 134, 84)),
        (295, 596, 510, 622, (158, 134, 84)),
        (642, 556, 857, 586, (143, 174, 196)),
        (642, 596, 857, 622, (122, 125, 130)),
    ):
        p0, p1 = _scaled_pt(x0, y0), _scaled_pt(x1, y1)
        dt.rectangle([p0[0], p0[1], p1[0], p1[1]], outline=col, width=max(6, int(8 * h / 720.0)))
    if check_hairline_and_cold_lines(neg_thick).passed:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Thick 8px HUD border was NOT caught", SPEC_T4)

    neg_vig = base_im.copy()
    dv = ImageDraw.Draw(neg_vig)
    for t in range(max(20, int(38 * h / 720.0))):
        shade = max(65, 132 - t * 2)
        dv.rectangle([t, t, w - 1 - t, h - 1 - t], outline=(shade, 14, 18))
    if check_defense_shatter_state(neg_vig, baseline_img=base_im).passed:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Vignette without shattered defense bar was NOT caught", SPEC_T4)

    iso_a = Image.new("RGB", (1152, 720), (80, 84, 90))
    iso_b = Image.new("RGB", (1152, 720), (80, 84, 90))
    for im, col in ((iso_a, (136, 68, 68)), (iso_b, (43, 119, 43))):
        ImageDraw.Draw(im).polygon([(576, 220), (716, 360), (576, 500), (436, 360)], fill=col, outline=col)
    if check_pve_telegraph_grayscale({"a": iso_a, "b": iso_b}).passed:
        return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Isoluminant grayscale telegraphs were NOT caught", SPEC_T4)

    fx = getattr(adapter, "rubric_fixtures", None)
    if fx:
        for k, mkey in (
            ("neg_neon_ribbon", "banned_neon_ribbon"),
            ("neg_rainbow_hud", "banned_rainbow_hud"),
            ("neg_floating_numbers", "banned_floating_numbers"),
            ("neg_chat_dps", "banned_chat_dps"),
            ("neg_white_bullseye", "banned_white_bullseye"),
            ("neg_vanilla_red_flash", "banned_vanilla_red_flash"),
        ):
            r = check_palette_and_banned_artifacts(fx[k])
            if r.passed or not r.metrics.get(mkey):
                return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, f"Self-test fixture {k} was NOT caught", SPEC_T4)
        if check_pve_telegraph_grayscale({"a": fx["neg_telegraph_iso_a"], "b": fx["neg_telegraph_iso_b"]}).passed:
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Self-test isoluminant fixtures false-passed", SPEC_T4)
        if check_hairline_and_cold_lines(fx["neg_thick_hud_frame"]).passed:
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Self-test thick frame fixture false-passed", SPEC_T4)
        if check_defense_shatter_state(fx["neg_vignette_no_shatter"], baseline_img=fx["pos_in_combat"]).passed:
            return make_result(tid, Tier.TIER4, fids, title, Verdict.FAIL, "Self-test vignette-no-shatter fixture false-passed", SPEC_T4)

    return make_result(tid, Tier.TIER4, fids, title, Verdict.PASS, "All 6 banned artifacts, thick frame, unshattered vignette, & isoluminant telegraphs rejected", SPEC_T4)


def register_tests(registry) -> None:
    cases: List[TestCase] = [
        # Real-World Workflows (15)
        make_tc("T4-W1-01", Tier.TIER4, ("A3", "D1", "G1", "H1", "I2"), "Solo V1 onboarding walk, Unemployed vs Golem, & SWORDSMAN persistence", SPEC_T4, _t4_w1_01, tags=("workload",)),
        make_tc("T4-W1-02", Tier.TIER4, ("A1", "A2", "A4"), "Stage 2 sync across baseline/100ms/180ms jitter, 0 dup dmg & schema rejection", SPEC_T4, _t4_w1_02, tags=("workload",)),
        make_tc("T4-W1-03", Tier.TIER4, ("B1", "B2", "B3"), "Gear rebinds, hotbar suppress, ~0.2s buffer, dash -1 gear, & dash<->jump", SPEC_T4, _t4_w1_03, tags=("workload",)),
        make_tc("T4-W1-04", Tier.TIER4, ("B4", "B5", "B7", "C1"), "6 movement attacks, mouse curve, low-DEX wobble vs high Insight, & fast thrust", SPEC_T4, _t4_w1_04, tags=("workload",)),
        make_tc("T4-W1-05", Tier.TIER4, ("B6", "B7", "D5"), "Control threshold progression catching auto-dodging Golem via curved skill", SPEC_T4, _t4_w1_05, tags=("workload",)),
        make_tc("T4-W1-06", Tier.TIER4, ("C2", "C3", "D3"), "Telegraph-free parry, graze, equal clash, & <=3t deflect -> 1.50x stack", SPEC_T4, _t4_w1_06, tags=("workload",)),
        make_tc("T4-W1-07", Tier.TIER4, ("B5", "C3", "C4"), "Fast Thrust deflect bypass, mutual hit, & Critical Stagger block/item allow", SPEC_T4, _t4_w1_07, tags=("workload",)),
        make_tc("T4-W1-08", Tier.TIER4, ("C1", "C5", "G2"), "Equal-stamina balance: AGI vs soft target vs STR/Power vs armored Golem", SPEC_T4, _t4_w1_08, tags=("workload",)),
        make_tc("T4-W1-09", Tier.TIER4, ("D2", "D3", "D4", "H1"), "4 Golem patterns & W1 obstacle/manual/stamina auto-dodge matrix", SPEC_T4, _t4_w1_09, tags=("workload",)),
        make_tc("T4-W1-10", Tier.TIER4, ("E1", "E2", "G4"), "Solo Humanoid PvP duel: ambush -> frozen engagementAgi -> join/leave", SPEC_T4, _t4_w1_10, tags=("workload",)),
        make_tc("T4-W1-11", Tier.TIER4, ("E3", "F6", "G4"), "Observer-specific 4-stage PvP Insight progression & isolated log", SPEC_T4, _t4_w1_11, tags=("workload",)),
        make_tc("T4-W1-12", Tier.TIER4, ("E4", "E5", "G4"), "PvE Golem interruption pause/resume & ranged >=8 block hit-time check", SPEC_T4, _t4_w1_12, tags=("workload",)),
        make_tc("T4-W1-13", Tier.TIER4, ("G2", "G3"), "V1-2/V1-3 presets -> individual resets -> atomic episodeGenId reset", SPEC_T4, _t4_w1_13, tags=("workload",)),
        make_tc("T4-W1-14", Tier.TIER4, ("G1", "I1"), "V1-vs-V2 isolation, non-OP blocks, & forbidden port guards", SPEC_T4, _t4_w1_14, tags=("workload",)),
        make_tc("T4-W1-15", Tier.TIER4, ("H1", "I1", "I2", "I3"), "W1 6-zone survey, Solsaemtteul, preservation, hygiene & 개발자-소통.md audit", SPEC_T4, _t4_w1_15, tags=("workload",)),
        # Objective Visual Rubric Scenarios (7)
        make_tc("T4-VIS-01", Tier.TIER4, ("A5", "F1", "F4"), "Visual Rubric: In-combat silhouette, bottom-center HUD, dark palette & glint", SPEC_T4, _t4_vis_01, tags=("visual_rubric",)),
        make_tc("T4-VIS-02", Tier.TIER4, ("F1",), "Visual Rubric: Out-of-combat HUD auto-fade (>=55% contrast reduction)", SPEC_T4, _t4_vis_02, tags=("visual_rubric",)),
        make_tc("T4-VIS-03", Tier.TIER4, ("F2", "F4"), "Visual Rubric: Cold silver-blue lines, rupture cracks & dark arterial blood vignette", SPEC_T4, _t4_vis_03, tags=("visual_rubric",)),
        make_tc("T4-VIS-04", Tier.TIER4, ("B2", "F3"), "Visual Rubric: Forged gear dial notches (0..3) & ~0.2s buffer indicator", SPEC_T4, _t4_vis_04, tags=("visual_rubric",)),
        make_tc("T4-VIS-05", Tier.TIER4, ("D3", "F5"), "Visual Rubric: 3D PvE telegraph contour, fill & grayscale (L) tier discrimination", SPEC_T4, _t4_vis_05, tags=("visual_rubric",)),
        make_tc("T4-VIS-06", Tier.TIER4, ("F6", "G4"), "Visual Rubric: Separated black-iron/parchment V1 menu vs closed gameplay HUD", SPEC_T4, _t4_vis_06, tags=("visual_rubric",)),
        make_tc("T4-VIS-07", Tier.TIER4, ("F1", "F2", "F3", "F4", "F5", "F6"), "Visual Rubric Adversarial Gate: Reject 6 banned artifacts, thick frames & isoluminant telegraphs", SPEC_T4, _t4_vis_07, tags=("visual_rubric", "negative"), negative=True),
    ]
    registry.register_many(cases)
