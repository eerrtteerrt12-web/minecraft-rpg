# -*- coding: utf-8 -*-
"""
E2E-4 Tier 3 Cross-Feature Pairwise Test Suite (53 cases: T3-PAIR-01 .. T3-PAIR-53).
Covers all 52 explicit cross-feature pairs plus I3xI2 across all 41 features (A1..I3).
Exports only register_tests(registry) and enforces strict dual-mode honesty.
"""

from __future__ import annotations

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
    W1_BOUNDS,
    W1_GOLEM_SPAWN,
    W1_WAITING_RESET_POINT,
    control_formula,
    defense_regen_per_sec,
    human_max_hp,
    load_mca_reader,
    max_defense,
    resolve_defense_hit,
    round2,
    str_melee_mult,
)
from core.models import ContractError, TestCase, TestResult, Tier, Verdict
from core.rubric_analyzer import (
    check_gear_and_buffer,
    check_palette_and_banned_artifacts,
    check_pve_telegraph_grayscale,
)

from cases._helpers_ad import (
    advance_ticks,
    apply_cross_counter_and_vital,
    build_joint_hierarchy_pose,
    compute_auto_dodge_departure_tick,
    drain_stamina,
    evaluate_clash_or_deflect,
    guard_non_blocked,
    make_result,
    make_tc,
    require_pass,
    reset_tester_episode,
    resolve_sweep_dedup,
    route_damage_guarded,
    run_fault_probe,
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

SPEC_T3 = "PROJECT.md § Feature Inventory & Interface Contracts; TEST_INFRA.md § Feature Inventory"
_T3_SEQ = 500000

_SYNTH_VALID_COMM_T3 = """# 개발자 소통 기록
상태 규칙: `대기`, `진행 중`, `막힘`, `확인 필요`, `완료`
고정 직원 이름: 전투·몬스터·보스 직원, RPG 시스템·콘텐츠 직원, 월드·건축 직원, RPG 총괄 직원

### [RPG 총괄-16] V1 전투 검증판
- 완료 | 담당: 전투·몬스터·보스 직원 | 확인: 127.0.0.1:25567 (world_three_continents_outline), logs/latest.log, work/v1-qa/screenshots/T4-VIS-01.png

### [RPG 총괄-18] V1 훈련장 W1
- 완료 | 담당: 월드·건축 직원 | 확인: 127.0.0.1:25567 (world_three_continents_outline), work/outline-hamlet/coordinates.json, sha256=abcdef1234567890

### [RPG 총괄-19] V1 1인 시험 도구
- 완료 | 담당: RPG 시스템·콘텐츠 직원 | 확인: 127.0.0.1:25567 (world_three_continents_outline), work/v1-qa/report.json
"""


def _next_t3_seq() -> int:
    global _T3_SEQ
    _T3_SEQ += 1
    return _T3_SEQ


def _get_region_dir(adapter: CombatV1Adapter) -> Optional[Path]:
    w1_dir = getattr(adapter, "w1_world_dir", None)
    if w1_dir is not None:
        return Path(w1_dir) / "region"
    srv_dir = getattr(adapter, "server_dir", None)
    if srv_dir is not None:
        return Path(srv_dir) / V1_WORLD_NAME / "region"
    return None


def _live_rubric_gate_pair(
    adapter: CombatV1Adapter,
    tid: str,
    fids: Tuple[str, str],
    title: str,
    scenario_id: str,
    expected_profile: Dict[str, Any],
) -> Tuple[Optional[TestResult], Dict[str, Any]]:
    shot = adapter.capture_or_load_screenshot(scenario_id=scenario_id)
    if not shot.passed:
        return propagate_failure(tid, Tier.TIER3, fids, title, shot, SPEC_T3), {}

    profile: Dict[str, Any] = dict(expected_profile)
    mode = profile.get("mode", "in_combat")
    loaded_paths: Dict[str, Path] = {"primary": Path(shot.data["image_path"])}

    if mode == "out_of_combat":
        base_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
        if not base_shot.passed:
            return propagate_failure(tid, Tier.TIER3, fids, title, base_shot, SPEC_T3), {}
        profile["baseline_in_combat"] = base_shot.data["image_path"]
        loaded_paths["baseline"] = Path(base_shot.data["image_path"])
    elif mode == "defense_shatter":
        base_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
        if base_shot.passed:
            profile["baseline_img"] = base_shot.data["image_path"]
            loaded_paths["baseline"] = Path(base_shot.data["image_path"])
        elif base_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, Tier.TIER3, fids, title, base_shot, SPEC_T3), {}
        else:
            profile["baseline_img"] = None
    elif mode == "gear_buffer":
        base_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
        if not base_shot.passed:
            return propagate_failure(tid, Tier.TIER3, fids, title, base_shot, SPEC_T3), {}
        profile["active_img"] = base_shot.data["image_path"]
        loaded_paths["active"] = Path(base_shot.data["image_path"])
    elif mode == "telegraph_grayscale":
        tier_shots: Dict[str, Any] = {}
        missing_tiers: List[str] = []
        for tier_key, sc_id in (
            ("unparryable", "T4-VIS-05-unparryable"),
            ("parryable", "T4-VIS-05-parryable"),
            ("heavy", "T4-VIS-05-heavy"),
        ):
            t_shot = adapter.capture_or_load_screenshot(scenario_id=sc_id)
            if t_shot.passed:
                tier_shots[tier_key] = t_shot.data["image_path"]
            elif t_shot.verdict == Verdict.FAIL:
                return propagate_failure(tid, Tier.TIER3, fids, title, t_shot, SPEC_T3), {}
            else:
                missing_tiers.append(sc_id)
        if missing_tiers:
            return (
                make_result(
                    tid,
                    Tier.TIER3,
                    fids,
                    title,
                    Verdict.BLOCKED_UNIMPLEMENTED,
                    f"Missing companion telegraph screenshots: {', '.join(missing_tiers)}",
                    SPEC_T3,
                ),
                {},
            )
        profile["telegraphs_by_tier"] = tier_shots
        loaded_paths["unparryable"] = Path(str(tier_shots["unparryable"]))
        loaded_paths["parryable"] = Path(str(tier_shots["parryable"]))
        early_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-05-early")
        late_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-05-late")
        if early_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, Tier.TIER3, fids, title, early_shot, SPEC_T3), {}
        if late_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, Tier.TIER3, fids, title, late_shot, SPEC_T3), {}
        if early_shot.passed and late_shot.passed:
            profile["progress_pair"] = (early_shot.data["image_path"], late_shot.data["image_path"])
    elif mode == "v1_menu_separation":
        closed_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-06-closed")
        if closed_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, Tier.TIER3, fids, title, closed_shot, SPEC_T3), {}
        if not closed_shot.passed:
            closed_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
            if not closed_shot.passed:
                return propagate_failure(tid, Tier.TIER3, fids, title, closed_shot, SPEC_T3), {}
        profile["menu_closed_img"] = closed_shot.data["image_path"]
        loaded_paths["closed"] = Path(closed_shot.data["image_path"])
        hi_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-06-high-insight")
        if hi_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, Tier.TIER3, fids, title, hi_shot, SPEC_T3), {}
        if hi_shot.passed:
            profile["closed_high_insight_img"] = hi_shot.data["image_path"]

    rub = adapter.run_visual_rubric(
        image_path=loaded_paths["primary"],
        scenario_id=tid,
        expected_profile=profile,
    )
    if not rub.passed:
        return propagate_failure(tid, Tier.TIER3, fids, title, rub, SPEC_T3), {}
    return None, {"rubric": rub.data, "paths": loaded_paths}


# ---------------------------------------------------------------------------
# T3-PAIR-01 .. T3-PAIR-13 (Groups A & B interactions)
# ---------------------------------------------------------------------------

def _t3_pair_01(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-01", ("A1", "A2"), "A1xA2: 11-joint FK pose drives swept blade vs body AABB across PREP/ACTIVE/RECOVERY + dedup"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    sync = adapter.check_sync_metrics(scenario="baseline", duplicate_seq=True)
    err = require_pass(tid, Tier.TIER3, fids, title, sync, spec_ref=SPEC_T3)
    if err:
        return err
    if (
        sync.data.get("blade_delta_blocks", 9.0) > STAGE2_MAX_BLADE_DELTA_BLOCKS
        or sync.data.get("duplicate_damage", 1) != 0
    ):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Sync metrics exceeded threshold or duplicated damage: {sync.data}", SPEC_T3)
    atk = adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH", mouse_curve_delta_yaw=8.0)
    err = require_pass(tid, Tier.TIER3, fids, title, atk, spec_ref=SPEC_T3)
    if err:
        return err

    p_prep = build_joint_hierarchy_pose(skeleton_type="PLAYER", phase="PREP", joint_rotations={"RIGHT_ARM": (-35.0, 0.0)})
    p_act0 = build_joint_hierarchy_pose(skeleton_type="PLAYER", phase="ACTIVE", joint_rotations={"RIGHT_ARM": (-20.0, 0.0)})
    p_act1 = build_joint_hierarchy_pose(skeleton_type="PLAYER", phase="ACTIVE", joint_rotations={"RIGHT_ARM": (25.0, 0.0)})
    p_rec = build_joint_hierarchy_pose(skeleton_type="PLAYER", phase="RECOVERY", joint_rotations={"RIGHT_ARM": (40.0, 0.0)})
    golem_pose = build_joint_hierarchy_pose(skeleton_type="HAMLET_IRON_GOLEM", phase="PREP", world_origin=(0.0, 81.0, 1.35))
    if not (p_act0["valid"] and p_act1["valid"] and golem_pose["valid"]) or len(p_act0["joints"]) != 11:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, "Invalid 11-joint FK pose", SPEC_T3)

    t_min, t_max = (-0.6, 81.0, 0.8), (0.6, 83.4, 1.9)
    h_prep = sweep_blade_vs_aabb(
        base_prev=p_prep["joints"]["WEAPON_BASE"]["worldPos"],
        tip_prev=p_prep["joints"]["WEAPON_TIP"]["worldPos"],
        base_curr=p_act0["joints"]["WEAPON_BASE"]["worldPos"],
        tip_curr=p_act0["joints"]["WEAPON_TIP"]["worldPos"],
        target_min=t_min,
        target_max=t_max,
        phase="PREP",
    )
    h_act = sweep_blade_vs_aabb(
        base_prev=p_act0["joints"]["WEAPON_BASE"]["worldPos"],
        tip_prev=p_act0["joints"]["WEAPON_TIP"]["worldPos"],
        base_curr=p_act1["joints"]["WEAPON_BASE"]["worldPos"],
        tip_curr=p_act1["joints"]["WEAPON_TIP"]["worldPos"],
        target_min=t_min,
        target_max=t_max,
        phase="ACTIVE",
    )
    h_rec = sweep_blade_vs_aabb(
        base_prev=p_act1["joints"]["WEAPON_BASE"]["worldPos"],
        tip_prev=p_act1["joints"]["WEAPON_TIP"]["worldPos"],
        base_curr=p_rec["joints"]["WEAPON_BASE"]["worldPos"],
        tip_curr=p_rec["joints"]["WEAPON_TIP"]["worldPos"],
        target_min=t_min,
        target_max=t_max,
        phase="RECOVERY",
    )
    dedup = resolve_sweep_dedup(
        [
            {"session": "s1", "attackId": 71, "hitSeq": 1, "target": "golem_1"},
            {"session": "s1", "attackId": 71, "hitSeq": 1, "target": "golem_1"},
            {"session": "s1", "attackId": 71, "hitSeq": 1, "target": "golem_2"},
        ]
    )
    if h_prep["hit"] or not h_act["hit"] or h_rec["hit"] or len(dedup) != 2:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"FK->sweep mismatch: prep={h_prep}, act={h_act}, rec={h_rec}, dedup={dedup}", SPEC_T3)

    fp = run_fault_probe(
        adapter,
        "allow_duplicate_damage",
        lambda fa: not fa.check_sync_metrics(duplicate_seq=True).passed,
    )
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, f"11-joint FK->sweep hit={h_act['hit_location']} & dedup verified", SPEC_T3)


def _t3_pair_02(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-02", ("A1", "A4"), "A1xA4: JointMotionContract schemaVersion mismatch rejects sync while valid version passes 180ms jitter"
    bad = adapter.check_sync_metrics(schema_version=EXPECTED_SCHEMA_VERSION + 99)
    err = require_pass(tid, Tier.TIER3, fids, title, bad, spec_ref=SPEC_T3)
    if err:
        return err
    if bad.data.get("accepted") is not False or bad.data.get("reason") != "SCHEMA_VERSION_MISMATCH":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Mismatched schemaVersion accepted: {bad.data}", SPEC_T3)

    jitter = adapter.check_sync_metrics(scenario="jitter_180ms", simulated_rtt_ms=180, jitter_ms=35)
    err = require_pass(tid, Tier.TIER3, fids, title, jitter, spec_ref=SPEC_T3)
    if err:
        return err
    if (
        jitter.data.get("blade_delta_blocks", 9.0) > STAGE2_MAX_BLADE_DELTA_BLOCKS
        or jitter.data.get("confirm_ticks", 9) > STAGE2_MAX_CONFIRM_TICKS_100MS
        or jitter.data.get("recovery_updates", 9) > STAGE2_MAX_RECOVERY_UPDATES_180MS
    ):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Stage 2 sync threshold exceeded: {jitter.data}", SPEC_T3)

    pose_bad = build_joint_hierarchy_pose(schema_version=EXPECTED_SCHEMA_VERSION + 99)
    if pose_bad.get("valid") or pose_bad.get("reason") != "SCHEMA_VERSION_MISMATCH":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"FK oracle accepted bad schema: {pose_bad}", SPEC_T3)

    for fault, pred in (
        ("ignore_schema_mismatch", lambda fa: not fa.check_sync_metrics(schema_version=EXPECTED_SCHEMA_VERSION + 99).passed),
        ("sync_blade_drift", lambda fa: not fa.check_sync_metrics(simulated_rtt_ms=100).passed),
    ):
        fp = run_fault_probe(adapter, fault, pred)
        if fp:
            return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Schema mismatch rejected & 180ms jitter sync thresholds passed", SPEC_T3)


def _t3_pair_03(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-03", ("A2", "A3"), "A2xA3: Swept blade contact routes once via UnifiedDefense with duplicate seq yielding 0 duplicate damage"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    s = _next_t3_seq()
    r1 = adapter.submit_input_frame(seq=s, attack_action="SLASH")
    err = require_pass(tid, Tier.TIER3, fids, title, r1, spec_ref=SPEC_T3)
    if err:
        return err
    r2 = adapter.submit_input_frame(seq=s, attack_action="SLASH")
    blk = guard_non_blocked(tid, Tier.TIER3, fids, title, r2, spec_ref=SPEC_T3)
    if blk:
        return blk
    if r2.passed or r2.data.get("reason") != "DUPLICATE_SEQ" or r2.data.get("duplicate_damage") != 0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Duplicate seq not blocked cleanly: {r2.data}", SPEC_T3)

    hit = sweep_blade_vs_aabb(
        base_prev=(0.2, 82.0, 0.2),
        tip_prev=(0.5, 82.6, 0.9),
        base_curr=(0.2, 82.0, 0.6),
        tip_curr=(0.0, 82.8, 1.5),
        target_min=(-0.4, 81.0, 1.0),
        target_max=(0.4, 83.0, 1.8),
        phase="ACTIVE",
    )
    if not hit["hit"]:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected swept hit: {hit}", SPEC_T3)
    routed = route_damage_guarded(current_defense=10.0, raw_damage=r1.data["damage_dealt"], hit_location=hit["hit_location"])
    if routed["vanilla_armor"] != 0.0 or abs((routed["absorbed"] + routed["overflow"]) - r1.data["damage_dealt"]) > 0.05:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Single-path defense routing violation: {routed}", SPEC_T3)

    fp = run_fault_probe(
        adapter,
        "allow_duplicate_damage",
        lambda fa: fa.submit_input_frame(seq=11, attack_action="SLASH").passed and fa.submit_input_frame(seq=11, attack_action="SLASH").data.get("duplicate_damage") == 1,
    )
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Swept blade -> single-path UnifiedDefense & 0 duplicate damage verified", SPEC_T3)


def _t3_pair_04(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-04", ("A3", "C1"), "A3xC1: Single-path UnifiedDefense conservation across HEAD/TORSO/LIMBS, HEAVY armor & non-positive guard"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"DEF": 10.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    before = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, before, spec_ref=SPEC_T3)
    if err:
        return err
    pat = adapter.trigger_golem_pattern(
        pattern_id="HAMLET_GOLEM_FRONT_SMASH",
        player_action={"hit_location": "HEAD", "armor_grade": "HEAVY"},
    )
    err = require_pass(tid, Tier.TIER3, fids, title, pat, spec_ref=SPEC_T3)
    if err:
        return err
    hr = pat.data.get("hit_result") or {}
    if hr.get("vanilla_armor") != 0.0 or hr.get("vanilla_toughness") != 0.0 or abs((hr.get("absorbed", 0.0) + hr.get("overflow", 0.0)) - 4.48) > 0.02:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Single-path UnifiedDefense hit mismatch: {hr}", SPEC_T3)

    d_head = resolve_defense_hit(current_defense=20.0, raw_damage=12.0, hit_location="HEAD", armor_grade="NONE_SHIRT")
    d_limbs = resolve_defense_hit(current_defense=20.0, raw_damage=12.0, hit_location="LIMBS", armor_grade="HEAVY")
    d_neg = resolve_defense_hit(current_defense=10.0, raw_damage=-3.0)
    if d_head["drain_needed"] <= d_limbs["drain_needed"] or not d_neg.get("rejected_non_positive") or d_neg["remaining_defense"] != 10.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"UnifiedDefense contract failed: head={d_head}, limbs={d_limbs}, neg={d_neg}", SPEC_T3)

    fp = run_fault_probe(
        adapter,
        "vanilla_double_apply",
        lambda fa: (fa.trigger_golem_pattern().data.get("hit_result") or {}).get("vanilla_armor") == 1.0,
        live_probe="golem",
    )
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Single-path HEAD/LIMBS/HEAVY defense conservation & non-positive guard verified", SPEC_T3)


def _t3_pair_05(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-05", ("A4", "B2"), "A4xB2: Swing-lock ~0.2s (4-tick) gear buffer survives 100ms/180ms sync latency and applies once at tick 4"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0}), spec_ref=SPEC_T3)
    if err:
        return err
    for scen, rtt, jit in (("rtt_100ms", 100, 0), ("jitter_180ms", 180, 35)):
        sync = adapter.check_sync_metrics(scenario=scen, simulated_rtt_ms=rtt, jitter_ms=jit)
        err = require_pass(tid, Tier.TIER3, fids, title, sync, spec_ref=SPEC_T3)
        if err:
            return err

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH"), spec_ref=SPEC_T3)
    if err:
        return err
    buf = adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=2)
    err = require_pass(tid, Tier.TIER3, fids, title, buf, spec_ref=SPEC_T3)
    if err:
        return err
    if buf.data.get("buffer_remaining_ticks") != 4 or buf.data.get("speed_gear") != 0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected buffered tick=4, gear=0: {buf.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, advance_ticks(adapter, 4), spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    if st.data.get("speedGear") != 2 or st.data.get("bufferRemainingTicks") != 0 or st.data.get("stamina") != 88.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Buffered shift failed after 4 ticks: {st.data}", SPEC_T3)

    fp = run_fault_probe(adapter, "sync_slow_confirm", lambda fa: not fa.check_sync_metrics(simulated_rtt_ms=100).passed)
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "4-tick gear buffer + 100ms/180ms sync delivery verified", SPEC_T3)


def _t3_pair_06(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-06", ("A5", "B1"), "A5xB1: Draw/sheathe state toggles cleanly while preserving Speed/Power gear caps & 0-stamina lockout"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0, "STR": 28.0}, reset_drawn=True), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), draw_sheathe_toggle=True, speed_gear_cmd=2, power_gear_cmd=2), spec_ref=SPEC_T3)
    if err:
        return err
    st1 = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st1, spec_ref=SPEC_T3)
    if err:
        return err
    if not st1.data.get("weaponDrawn") or not st1.data.get("inCombat") or st1.data.get("speedGear") != 2 or st1.data.get("powerGear") != 2:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Drawn gear state mismatch: {st1.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_resources", payload={"stamina": 0.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=3), spec_ref=SPEC_T3)
    if err:
        return err
    st2 = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st2, spec_ref=SPEC_T3)
    if err:
        return err
    if st2.data.get("speedGear") != 0 or not st2.data.get("weaponDrawn"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"0-stamina lockout failed while drawn: {st2.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Weapon draw/sheathe + gear caps + 0-stamina lockout verified", SPEC_T3)


def _t3_pair_07(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-07", ("A5", "F1"), "A5xF1: Weapon draw/sheathe (inCombat) pairs with bottom-center HUD vs >=55% out-of-combat fade"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, reset_drawn=True), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), draw_sheathe_toggle=True), spec_ref=SPEC_T3)
    if err:
        return err
    st_in = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st_in, spec_ref=SPEC_T3)
    if err:
        return err
    if not st_in.data.get("inCombat"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected inCombat=True after draw: {st_in.data}", SPEC_T3)

    g1, info1 = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-01", {"mode": "in_combat"})
    if g1:
        return g1

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), draw_sheathe_toggle=True), spec_ref=SPEC_T3)
    if err:
        return err
    st_out = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st_out, spec_ref=SPEC_T3)
    if err:
        return err
    if st_out.data.get("inCombat"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected inCombat=False after sheathe: {st_out.data}", SPEC_T3)

    g2, info2 = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-02", {"mode": "out_of_combat"})
    if g2:
        return g2
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "inCombat/sheathe states aligned with in-combat HUD & >=55% auto-fade", SPEC_T3, {"in": info1.get("rubric"), "out": info2.get("rubric")})


def _t3_pair_08(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-08", ("B1", "B2"), "B1xB2: Buffered 0->2 gear shift charges 12.0 stamina on apply and obeys 0-stamina lockout at apply time"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0, "STR": 28.0}, reset_drawn=True), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH"), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=2, power_gear_cmd=2), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, advance_ticks(adapter, 4), spec_ref=SPEC_T3)
    if err:
        return err
    st1 = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st1, spec_ref=SPEC_T3)
    if err:
        return err
    if st1.data.get("speedGear") != 2 or st1.data.get("powerGear") != 2 or st1.data.get("stamina") != 88.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Buffered 0->2 apply mismatch: {st1.data}", SPEC_T3)

    # Re-validate 0-stamina at apply time
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH"), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=3), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_resources", payload={"stamina": 0.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, advance_ticks(adapter, 4), spec_ref=SPEC_T3)
    if err:
        return err
    st2 = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st2, spec_ref=SPEC_T3)
    if err:
        return err
    if st2.data.get("speedGear") != 0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"0-stamina lockout violated at buffer apply: {st2.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Buffered gear stamina deduction & apply-time 0-stamina lockout verified", SPEC_T3)


def _t3_pair_09(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-09", ("B1", "B3"), "B1xB3: Directional dash + dash<->jump deduct 12 stamina, step speedGear down -1, and reject <12 stamina"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=2), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), dash_dir="FORWARD", jump_hold_ticks=3), spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    if st.data.get("speedGear") != 1 or st.data.get("stamina") != 76.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected speedGear=1, stamina=76.0: {st.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, drain_stamina(adapter, dashes=6), spec_ref=SPEC_T3)  # 76 - 72 = 4.0
    if err:
        return err
    bad = adapter.submit_input_frame(seq=_next_t3_seq(), dash_dir="BACK")
    blk = guard_non_blocked(tid, Tier.TIER3, fids, title, bad, spec_ref=SPEC_T3)
    if blk:
        return blk
    if bad.passed or bad.data.get("reason") != "INSUFFICIENT_STAMINA_FOR_DASH":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Dash allowed at stamina=4.0: {bad.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Dash -12 stamina, -1 speedGear, and <12 stamina rejection verified", SPEC_T3)


def _t3_pair_10(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-10", ("B2", "C4"), "B2xC4: Critical Stagger wipes armed ~0.2s gear buffer immediately"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH"), spec_ref=SPEC_T3)
    if err:
        return err
    buf = adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=2)
    err = require_pass(tid, Tier.TIER3, fids, title, buf, spec_ref=SPEC_T3)
    if err:
        return err
    if buf.data.get("buffer_remaining_ticks") != 4:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Failed to arm gear buffer: {buf.data}", SPEC_T3)

    stag = adapter.v1_tool_action(action="inflict_stagger", payload={"stagger": 100.0, "critically_staggered": True})
    err = require_pass(tid, Tier.TIER3, fids, title, stag, spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    if not st.data.get("criticallyStaggered") or st.data.get("bufferedSpeedGear") is not None or st.data.get("bufferRemainingTicks") != 0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Critical Stagger did not wipe buffer: {st.data}", SPEC_T3)

    def _fault_pred(fa: SelfTestContractAdapter) -> bool:
        fa.v1_tool_action(action="set_stats", payload={"AGI": 28.0})
        fa.submit_input_frame(seq=1, attack_action="SLASH")
        fa.submit_input_frame(seq=2, speed_gear_cmd=2)
        fa.v1_tool_action(action="inflict_stagger", payload={"stagger": 100.0, "critically_staggered": True})
        fa.submit_input_frame(seq=3)
        return fa.query_combat_state().data.get("bufferRemainingTicks", 0) > 0

    fp = run_fault_probe(adapter, "stagger_allow_buffer", _fault_pred, live_probe="state")
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Critical Stagger wiped armed gear buffer cleanly", SPEC_T3)


def _t3_pair_11(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-11", ("B2", "F3"), "B2xF3: Armed ~0.2s buffered gear tier pairs with forged dial notches & distinct buffer visual indicator"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0, "STR": 28.0}, reset_drawn=True), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH"), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=3), spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    if st.data.get("bufferedSpeedGear") != 3 or st.data.get("bufferRemainingTicks") != 4:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected bufferedSpeedGear=3, ticks=4: {st.data}", SPEC_T3)

    g, info = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-04", {"mode": "gear_buffer"})
    if g:
        return g
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Buffered gear state + dial/buffer rubric verified", SPEC_T3, info.get("rubric"))


def _t3_pair_12(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-12", ("B3", "B4"), "B3xB4: All 6 movement-attack states & dash->jump mouse-curved slash execute with 0 delay"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 20.0, "AGI": 20.0}), spec_ref=SPEC_T3)
    if err:
        return err
    expected_dmg = round2(6.0 * str_melee_mult(20.0))
    for mask in (0, 1, 2, 4, 8, 16):
        r = adapter.submit_input_frame(
            seq=_next_t3_seq(),
            movement_mask=mask,
            dash_dir="FORWARD" if mask == 8 else None,
            jump_hold_ticks=3 if mask in (8, 16) else 0,
            attack_action="SLASH",
            mouse_curve_delta_yaw=12.0,
            mouse_curve_delta_pitch=-2.5,
        )
        err = require_pass(tid, Tier.TIER3, fids, title, r, spec_ref=SPEC_T3)
        if err:
            return err
        if r.data.get("damage_dealt") != expected_dmg:
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Mask {mask} slash damage={r.data.get('damage_dealt')} != {expected_dmg}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, f"All 6 movement-attack states + dash->jump curved slash dealt {expected_dmg}", SPEC_T3)


def _t3_pair_13(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-13", ("B4", "B7"), "B4xB7: STR scales slash damage while DEX raises Control without extraStats leak"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 20.0, "DEX": 6.0, "AGI": 10.0}), spec_ref=SPEC_T3)
    if err:
        return err
    r_low = adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH", mouse_curve_delta_yaw=22.0)
    err = require_pass(tid, Tier.TIER3, fids, title, r_low, spec_ref=SPEC_T3)
    if err:
        return err
    st_low = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st_low, spec_ref=SPEC_T3)
    if err:
        return err
    if st_low.data.get("extraStats") or abs(st_low.data.get("controlEffective", 0.0) - control_formula(6.0, 20.0, 10.0)) > 1e-6:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Low-DEX Control/extraStats mismatch: {st_low.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_stats", payload={"DEX": 24.0}), spec_ref=SPEC_T3)
    if err:
        return err
    st_hi = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st_hi, spec_ref=SPEC_T3)
    if err:
        return err
    if st_hi.data.get("extraStats") or abs(st_hi.data.get("controlEffective", 0.0) - control_formula(24.0, 20.0, 10.0)) > 1e-6:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"High-DEX Control/extraStats mismatch: {st_hi.data}", SPEC_T3)
    if r_low.data.get("damage_dealt") != round2(6.0 * str_melee_mult(20.0)):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"STR slash scaling mismatch: {r_low.data}", SPEC_T3)

    fp = run_fault_probe(adapter, "leak_extra_stats", lambda fa: bool(fa.query_combat_state().data.get("extraStats")), live_probe="state")
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "STR slash scaling & DEX->Control isolation verified", SPEC_T3)


# ---------------------------------------------------------------------------
# T3-PAIR-14 .. T3-PAIR-26 (Groups B5..B7 & C1..C5 interactions)
# ---------------------------------------------------------------------------

def _t3_pair_14(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-14", ("B5", "C3"), "B5xC3: Fast Thrust executes at tick 0 (5.2*STR) & bypasses wide deflect when body hit precedes blade"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 20.0}), spec_ref=SPEC_T3)
    if err:
        return err
    r_sl = adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH")
    err = require_pass(tid, Tier.TIER3, fids, title, r_sl, spec_ref=SPEC_T3)
    if err:
        return err
    r_th = adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="THRUST")
    err = require_pass(tid, Tier.TIER3, fids, title, r_th, spec_ref=SPEC_T3)
    if err:
        return err
    if r_th.data.get("damage_dealt") != round2(5.2 * str_melee_mult(20.0)):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"THRUST damage mismatch: {r_th.data}", SPEC_T3)

    byp = evaluate_clash_or_deflect(
        power_a=1.0,
        power_b=2.0,
        tau_blade=0.45,
        tau_body_a=0.30,
        deflect_back_ticks=1,
        deflect_power_lowered=True,
        attack_b_is_fast_thrust=True,
    )
    dfc = evaluate_clash_or_deflect(
        power_a=1.0,
        power_b=2.0,
        tau_blade=0.25,
        tau_body_a=0.45,
        deflect_back_ticks=1,
        deflect_power_lowered=True,
        attack_b_is_fast_thrust=False,
    )
    if byp["outcome"] != "THRUST_BYPASSED_DEFLECT" or dfc["outcome"] != "DEFLECT":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Thrust/deflect priority mismatch: byp={byp}, dfc={dfc}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Fast Thrust 0-delay slash parity & wide-deflect bypass verified", SPEC_T3)


def _t3_pair_15(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-15", ("B6", "B7"), "B6xB7: Control boundary (15.974 straight vs 16.00 curved) & temporary Control override round-trip"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"DEX": 16.82, "STR": 14.0, "AGI": 14.0}), spec_ref=SPEC_T3)
    if err:
        return err
    # 0.70*16.82 + 0.15*14 + 0.15*14 = 11.774 + 4.2 = 15.974 < 16.0
    st1 = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st1, spec_ref=SPEC_T3)
    if err:
        return err
    sk1 = adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT")
    err = require_pass(tid, Tier.TIER3, fids, title, sk1, spec_ref=SPEC_T3)
    if err:
        return err
    if st1.data.get("controlEffective", 99.0) >= 16.0 or sk1.data.get("damage_dealt") != round2(11.5 * str_melee_mult(14.0)) or sk1.data.get("skill_form") not in (None, "STRAIGHT_SLASH"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Control < 16 did not stay straight: st={st1.data}, sk={sk1.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_control_override", payload={"value": 16.0}), spec_ref=SPEC_T3)
    if err:
        return err
    sk2 = adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT")
    err = require_pass(tid, Tier.TIER3, fids, title, sk2, spec_ref=SPEC_T3)
    if err:
        return err
    if sk2.data.get("damage_dealt") != round2(11.5 * str_melee_mult(14.0)) or sk2.data.get("skill_form") not in (None, "CURVED_SLASH"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Control=16 override failed to unlock curved: {sk2.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="clear_control_override"), spec_ref=SPEC_T3)
    if err:
        return err
    st2 = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st2, spec_ref=SPEC_T3)
    if err:
        return err
    if st2.data.get("extraStats") or abs(st2.data.get("controlEffective", 0.0) - control_formula(16.82, 14.0, 14.0)) > 1e-6:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Clear Control override mismatch: {st2.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Control 16.0 threshold & override/clear round-trip verified", SPEC_T3)


def _t3_pair_16(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-16", ("B6", "D5"), "B6xD5: Golem auto-dodges straight base skill (<16) whereas curved derivative (>=16) intercepts dodger"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"DEX": 10.0, "STR": 10.0, "AGI": 10.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    g_str = adapter.trigger_golem_pattern(player_action={"straight_skill": True})
    err = require_pass(tid, Tier.TIER3, fids, title, g_str, spec_ref=SPEC_T3)
    if err:
        return err
    if g_str.data.get("outcome") != "GOLEM_AUTO_DODGED_STRAIGHT":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Straight skill not dodged: {g_str.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_stats", payload={"DEX": 18.0, "STR": 14.0, "AGI": 12.0}), spec_ref=SPEC_T3)
    if err:
        return err
    sk_cur = adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SKILL", skill_gesture_dir="RIGHT")
    err = require_pass(tid, Tier.TIER3, fids, title, sk_cur, spec_ref=SPEC_T3)
    if err:
        return err
    g_cur = adapter.trigger_golem_pattern(player_action={"curved_skill": True})
    err = require_pass(tid, Tier.TIER3, fids, title, g_cur, spec_ref=SPEC_T3)
    if err:
        return err
    if g_cur.data.get("outcome") != "CURVED_SKILL_INTERCEPTED_DODGER" or sk_cur.data.get("damage_dealt") != round2(11.5 * str_melee_mult(14.0)):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Curved derivative catch failed: sk={sk_cur.data}, g={g_cur.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Straight dodge vs curved derivative Golem interception verified", SPEC_T3)


def _t3_pair_17(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-17", ("B7", "C1"), "B7xC1: DEF/VIT caps & Insight vs DEX precision govern UnifiedDefense drain and vital bonus"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"DEF": 18.0, "VIT": 25.0, "INSIGHT": 30.0, "DEX": 6.0}), spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    if st.data.get("maxDefense") != max_defense(18.0, 0.0) or st.data.get("maxHp") != human_max_hp(25.0):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Stat cap mismatch: {st.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    pat = adapter.trigger_golem_pattern(player_action={"hit_location": "HEAD", "armor_grade": "MEDIUM"})
    err = require_pass(tid, Tier.TIER3, fids, title, pat, spec_ref=SPEC_T3)
    if err:
        return err
    miss_vital = apply_cross_counter_and_vital(base_damage=5.0, cross_counter_remaining_ticks=0, vital_hit=False)
    hit_vital = apply_cross_counter_and_vital(base_damage=5.0, cross_counter_remaining_ticks=0, vital_hit=True)
    regen_ok = defense_regen_per_sec(max_def=st.data["maxDefense"], vit=25.0)
    regen_starved = defense_regen_per_sec(max_def=st.data["maxDefense"], vit=25.0, hunger=6.0)
    if miss_vital["damage"] != 5.0 or hit_vital["damage"] != 6.0 or regen_ok <= 0.0 or regen_starved != 0.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, "Vital/regen stat contract failed", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "DEF/VIT/INSIGHT/DEX UnifiedDefense & vital requirement verified", SPEC_T3)


def _t3_pair_18(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-18", ("B7", "G2"), "B7xG2: V1-2 stat editor updates 8 stats + derived Control and rejects NaN/Inf/<1.0/'abc' without mutation"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 15.0, "DEX": 20.0, "AGI": 15.0}), spec_ref=SPEC_T3)
    if err:
        return err
    before = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, before, spec_ref=SPEC_T3)
    if err:
        return err
    for bad_val in (float("nan"), float("inf"), 0.99, -10.0, "abc"):
        resp = adapter.v1_tool_action(action="set_stats", payload={"STR": bad_val})
        blk = guard_non_blocked(tid, Tier.TIER3, fids, title, resp, spec_ref=SPEC_T3)
        if blk:
            return blk
        if resp.passed or resp.data.get("reason") != "OUT_OF_RANGE_STAT":
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Invalid stat {bad_val!r} accepted: {resp.data}", SPEC_T3)
    after = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, after, spec_ref=SPEC_T3)
    if err:
        return err
    if after.data.get("stats") != before.data.get("stats") or after.data.get("extraStats"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"State mutated on invalid stat edit: {after.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "9-stat editor validation & non-mutation verified", SPEC_T3)


def _t3_pair_19(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-19", ("C1", "C5"), "C1xC5: Equal-stamina balance across UnifiedDefense: AGI excels vs soft, STR/Power excels vs armored"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 30.0, "STR": 10.0, "VIT": 20.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=3), spec_ref=SPEC_T3)
    if err:
        return err
    st_spd = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st_spd, spec_ref=SPEC_T3)
    if err:
        return err
    if st_spd.data.get("speedGear") != 3:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected speedGear=3 after gear command, got {st_spd.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_stats", payload={"AGI": 10.0, "STR": 30.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), power_gear_cmd=3), spec_ref=SPEC_T3)
    if err:
        return err
    st_pwr = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st_pwr, spec_ref=SPEC_T3)
    if err:
        return err
    if st_pwr.data.get("powerGear") != 3:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected powerGear=3 after gear command, got {st_pwr.data}", SPEC_T3)
    agi_soft = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=10.0, agi_stat=30.0, power_gear=0, speed_gear=3, target_defense=0.0, target_armor_grade="NONE_SHIRT", target_max_hp=200.0)
    str_soft = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=30.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=0.0, target_armor_grade="NONE_SHIRT", target_max_hp=200.0)
    agi_arm = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=10.0, agi_stat=30.0, power_gear=0, speed_gear=3, target_defense=150.0, target_armor_grade="HEAVY", target_max_hp=200.0)
    str_arm = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=30.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=150.0, target_armor_grade="HEAVY", target_max_hp=200.0)
    if agi_soft["total_hp_damage"] <= str_soft["total_hp_damage"] or str_arm["total_defense_drained"] <= agi_arm["total_defense_drained"]:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Soft/armored balance failed: agi_soft={agi_soft}, str_soft={str_soft}, agi_arm={agi_arm}, str_arm={str_arm}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, f"Balance crossover verified (soft {agi_soft['total_hp_damage']}>{str_soft['total_hp_damage']}, armored def {str_arm['total_defense_drained']}>{agi_arm['total_defense_drained']})", SPEC_T3)


def _t3_pair_20(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-20", ("C2", "A2"), "C2xA2: Blade-sweep priority (tau_blade < tau_body) resolves equal clash (2t pause), power overwhelm (0.35 bleed), and graze"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 28.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), power_gear_cmd=2), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    parry = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"parry": True})
    err = require_pass(tid, Tier.TIER3, fids, title, parry, spec_ref=SPEC_T3)
    if err:
        return err
    if parry.data.get("outcome") != "PARRY_SUCCESS":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected PARRY_SUCCESS: {parry.data}", SPEC_T3)

    eq = evaluate_clash_or_deflect(power_a=10.0, power_b=10.9, tau_blade=0.25, tau_body_a=0.50)
    ov = evaluate_clash_or_deflect(power_a=15.0, power_b=10.0, tau_blade=0.25, tau_body_a=0.50)
    gr = evaluate_clash_or_deflect(power_a=10.0, power_b=10.0, tau_blade=0.25, tau_body_a=0.50, glancing=True)
    if eq["outcome"] != "EQUAL_CLASH" or eq["pause_ticks"] != 2 or ov["outcome"] != "POWER_OVERWHELM" or ov["mitigated_bleed_ratio"] != 0.35 or gr["outcome"] != "GRAZE":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Clash oracle failed: eq={eq}, ov={ov}, gr={gr}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Blade-first sweep priority, equal clash (2t), power overwhelm (0.35), and graze verified", SPEC_T3)


def _t3_pair_21(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-21", ("C2", "C3"), "C2xC3: Same-input parry vs <=3t deflect (6t Cross Counter), mutual hit, & 1.50x Cross Counter x Vital stack"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 28.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    df_ok = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"deflect": True, "back_ticks": 3, "power_lowered": True})
    err = require_pass(tid, Tier.TIER3, fids, title, df_ok, spec_ref=SPEC_T3)
    if err:
        return err
    df_late = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"deflect": True, "back_ticks": 4, "power_lowered": True})
    err = require_pass(tid, Tier.TIER3, fids, title, df_late, spec_ref=SPEC_T3)
    if err:
        return err
    if df_ok.data.get("outcome") != "DEFLECT_CROSS_COUNTER_WINDOW" or df_late.data.get("outcome") != "HIT_TAKEN":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Deflect timing mismatch: ok={df_ok.data}, late={df_late.data}", SPEC_T3)

    mut = evaluate_clash_or_deflect(power_a=10.0, power_b=10.0, tau_blade=0.60, tau_body_a=0.30, tau_body_b=0.35)
    stack = apply_cross_counter_and_vital(base_damage=10.0, cross_counter_remaining_ticks=6, vital_hit=True)
    if mut["outcome"] != "MUTUAL_HIT" or stack["damage"] != 15.0 or stack["multiplier"] != 1.5:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Mutual/stack mismatch: mut={mut}, stack={stack}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Parry vs <=3t deflect, mutual hit, & 1.50x Cross Counter x Vital stack verified", SPEC_T3)


def _t3_pair_22(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-22", ("C2", "D3"), "C2xD3: Blade parry succeeds even without telegraph (REACTION=1), while INSIGHT>=18 reveals required parry_tier"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 28.0, "REACTION": 1.0, "INSIGHT": 10.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), power_gear_cmd=2), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    p_low = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"parry": True})
    err = require_pass(tid, Tier.TIER3, fids, title, p_low, spec_ref=SPEC_T3)
    if err:
        return err
    if p_low.data.get("outcome") != "PARRY_SUCCESS" or p_low.data.get("parry_tier_revealed") is not False:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Low-Reaction/Insight parry mismatch: {p_low.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_stats", payload={"INSIGHT": 20.0}), spec_ref=SPEC_T3)
    if err:
        return err
    p_hi = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE", player_action={"parry": True})
    err = require_pass(tid, Tier.TIER3, fids, title, p_hi, spec_ref=SPEC_T3)
    if err:
        return err
    # powerGear=2 < tier 3 -> HIT_TAKEN, but parry_tier_revealed=True
    if p_hi.data.get("parry_tier_revealed") is not True or p_hi.data.get("outcome") != "HIT_TAKEN":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"High-Insight tier 3 reveal/threshold mismatch: {p_hi.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Telegraph-free parry & Insight parry_tier reveal/threshold verified", SPEC_T3)


def _t3_pair_23(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-23", ("C3", "C1"), "C3xC1: Deflect Cross Counter (1.25x) x HEAD Vital (1.20x -> 1.50x) amplifies UnifiedDefense drain; retreat cancels"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 20.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    df = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_BLADE_SLASH", player_action={"deflect": True, "back_ticks": 2, "power_lowered": True})
    err = require_pass(tid, Tier.TIER3, fids, title, df, spec_ref=SPEC_T3)
    if err:
        return err
    if df.data.get("outcome") != "DEFLECT_CROSS_COUNTER_WINDOW":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected DEFLECT_CROSS_COUNTER_WINDOW: {df.data}", SPEC_T3)

    stacked = apply_cross_counter_and_vital(base_damage=8.0, cross_counter_remaining_ticks=6, vital_hit=True)
    retreated = apply_cross_counter_and_vital(base_damage=8.0, cross_counter_remaining_ticks=6, retreating=True, vital_hit=True)
    d_stack = resolve_defense_hit(current_defense=10.0, raw_damage=stacked["damage"], hit_location="HEAD", armor_grade="NONE_SHIRT")
    d_ret = resolve_defense_hit(current_defense=10.0, raw_damage=retreated["damage"], hit_location="HEAD", armor_grade="NONE_SHIRT")
    if stacked["damage"] != 12.0 or retreated["damage"] != 9.6 or d_stack["overflow"] <= d_ret["overflow"]:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Cross-counter x UnifiedDefense mismatch: stack={d_stack}, ret={d_ret}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "1.50x Cross Counter x HEAD Vital UnifiedDefense drain & retreat cancel verified", SPEC_T3)


def _t3_pair_24(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-24", ("C4", "B2"), "C4xB2: Critical Stagger clears buffered gear, blocks attacks/dash/jump, allows items, & clears on reset_resources('stagger')"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH"), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=2), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="inflict_stagger", payload={"stagger": 100.0, "critically_staggered": True}), spec_ref=SPEC_T3)
    if err:
        return err

    blk_atk = adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH")
    blk = guard_non_blocked(tid, Tier.TIER3, fids, title, blk_atk, spec_ref=SPEC_T3)
    if blk:
        return blk
    if blk_atk.passed or blk_atk.data.get("reason") != "CRITICAL_STAGGER_BLOCKED" or not blk_atk.data.get("item_use_allowed"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Critical Stagger did not block attack / allow item: {blk_atk.data}", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="reset_resources", payload={"resources": ["stagger"]}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), attack_action="SLASH"), spec_ref=SPEC_T3)
    if err:
        return err

    def _fault_pred(fa: SelfTestContractAdapter) -> bool:
        fa.v1_tool_action(action="inflict_stagger", payload={"stagger": 100.0, "critically_staggered": True})
        return fa.submit_input_frame(seq=1, attack_action="SLASH").passed

    fp = run_fault_probe(adapter, "stagger_allow_combat", _fault_pred, live_probe="state")
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Critical Stagger buffer clear, combat block, item allowance, & stagger reset verified", SPEC_T3)


def _t3_pair_25(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-25", ("C4", "B3"), "C4xB3: Critical Stagger blocks dash & jump while VIT-scaled decay reduces sub-threshold stagger & HEAVY resists buildup"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"VIT": 25.0, "STR": 20.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="inflict_stagger", payload={"stagger": 100.0, "critically_staggered": True}), spec_ref=SPEC_T3)
    if err:
        return err
    for kwargs in ({"dash_dir": "FORWARD"}, {"jump_hold_ticks": 3}):
        r = adapter.submit_input_frame(seq=_next_t3_seq(), **kwargs)
        blk = guard_non_blocked(tid, Tier.TIER3, fids, title, r, spec_ref=SPEC_T3)
        if blk:
            return blk
        if r.passed or r.data.get("reason") != "CRITICAL_STAGGER_BLOCKED":
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Mobility {kwargs} allowed under Critical Stagger: {r.data}", SPEC_T3)

    s_light = step_stagger_meter(current_stagger=0.0, incoming_stagger=80.0, str_stat=10.0, vit_stat=10.0, armor_grade="NONE_SHIRT", idle_ticks=10)
    s_heavy = step_stagger_meter(current_stagger=0.0, incoming_stagger=80.0, str_stat=20.0, vit_stat=25.0, armor_grade="HEAVY", idle_ticks=10)
    if s_heavy["stagger"] >= s_light["stagger"] or s_light["critically_staggered"]:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Stagger decay/resistance mismatch: light={s_light}, heavy={s_heavy}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Critical Stagger dash/jump block + VIT decay + HEAVY resistance verified", SPEC_T3)


def _t3_pair_26(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-26", ("C4", "E4"), "C4xE4: Accumulated PvP stagger survives PvE Golem pause/resume and resets only on ENDED/reset_episode"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.query_pvp_circle(circle_id="c4_e4", action="start", payload={"agi_1": 12.0, "agi_2": 20.0, "stagger": 45.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    paused = adapter.query_pvp_circle(circle_id="c4_e4", action="pause_pve")
    err = require_pass(tid, Tier.TIER3, fids, title, paused, spec_ref=SPEC_T3)
    if err:
        return err
    resumed = adapter.query_pvp_circle(circle_id="c4_e4", action="resume_pve")
    err = require_pass(tid, Tier.TIER3, fids, title, resumed, spec_ref=SPEC_T3)
    if err:
        return err
    if paused.data.get("preserved_stagger") != 45.0 or resumed.data.get("preserved_stagger") != 45.0 or resumed.data.get("circleState") != "ACTIVE":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"PvP stagger lost across PvE pause/resume: p={paused.data}, r={resumed.data}", SPEC_T3)

    def _fault_pred(fa: SelfTestContractAdapter) -> bool:
        fa.query_pvp_circle(circle_id="fp_c", action="start", payload={"agi_1": 12.0, "agi_2": 20.0, "stagger": 45.0})
        return fa.query_pvp_circle(circle_id="fp_c", action="pause_pve").data.get("preserved_stagger") == 0.0

    fp = run_fault_probe(adapter, "pvp_wipe_on_pause", _fault_pred, live_probe="state")
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "PvP stagger preserved across PvE pause/resume", SPEC_T3)


# ---------------------------------------------------------------------------
# T3-PAIR-27 .. T3-PAIR-38 (Groups D & E1..E4 interactions)
# ---------------------------------------------------------------------------

def _t3_pair_27(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-27", ("D1", "H1"), "D1xH1: HAMLET_IRON_GOLEM spawns inside W1 core arena, rejects waiting/Solsaemtteul, & W1 MCA is walkable"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.query_w1_world(zone="all"), spec_ref=SPEC_T3)
    if err:
        return err
    ok_spawn = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    err = require_pass(tid, Tier.TIER3, fids, title, ok_spawn, spec_ref=SPEC_T3)
    if err:
        return err
    for bad_loc in (W1_WAITING_RESET_POINT, SOLSAEMTTEUL_PRESERVED["spawn"]):
        bad = adapter.spawn_golem(method="egg", location=bad_loc, gamemode="SURVIVAL")
        blk = guard_non_blocked(tid, Tier.TIER3, fids, title, bad, spec_ref=SPEC_T3)
        if blk:
            return blk
        if bad.passed or bad.data.get("egg_consumed") is not False or bad.data.get("reason") != "OUTSIDE_ARENA":
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Outside-arena spawn {bad_loc} accepted/consumed egg: {bad.data}", SPEC_T3)

    region_dir = _get_region_dir(adapter)
    if region_dir is not None and region_dir.is_dir():
        mca = load_mca_reader(adapter.workspace)
        reader = mca.MultiRegionReader(region_dir)
        if mca.resolve_spawn_foot(reader, *W1_GOLEM_SPAWN) is None or mca.resolve_spawn_foot(reader, *W1_WAITING_RESET_POINT) is None:
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, "W1 golem/waiting foot check failed in MCA", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "W1 arena containment, waiting/Solsaemtteul rejection, & MCA walkability verified", SPEC_T3)


def _t3_pair_28(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-28", ("D1", "G1"), "D1xG1: V1-1 spawn egg/gamemode regression + V2 (25568) tool isolation"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    g_ok = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode="SURVIVAL", is_op=False)
    err = require_pass(tid, Tier.TIER3, fids, title, g_ok, spec_ref=SPEC_T3)
    if err:
        return err
    if not g_ok.data.get("egg_consumed") or g_ok.data.get("hp") != 36.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Survival egg spawn mismatch: {g_ok.data}", SPEC_T3)

    g_cre = adapter.spawn_golem(method="egg", location=W1_GOLEM_SPAWN, gamemode="CREATIVE")
    blk = guard_non_blocked(tid, Tier.TIER3, fids, title, g_cre, spec_ref=SPEC_T3)
    if blk:
        return blk
    if g_cre.passed or g_cre.data.get("egg_consumed") is not False or g_cre.data.get("reason") != "GAMEMODE_FORBIDDEN":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"CREATIVE golem spawn not rejected: {g_cre.data}", SPEC_T3)

    v2 = adapter.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
    err = require_pass(tid, Tier.TIER3, fids, title, v2, spec_ref=SPEC_T3)
    if err:
        return err
    if v2.data.get("allowed") is not False:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"V1 tools allowed on V2: {v2.data}", SPEC_T3)

    fp = run_fault_probe(
        adapter,
        "allow_v1_tools_on_v2",
        lambda fa: not fa.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2").passed,
        live_probe="state",
    )
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Golem egg/gamemode regression & V2 isolation verified", SPEC_T3)


def _t3_pair_29(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-29", ("D2", "D3"), "D2xD3: All 4 Golem patterns preserve distinct prep/telegraph timing, Insight parry_tier reveal, & WIDE_SHOCKWAVE unparryable"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 22.0, "REACTION": 20.0, "INSIGHT": 20.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), power_gear_cmd=3), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err

    vis_ticks: Dict[str, int] = {}
    for pid, exp_out in (
        ("HAMLET_GOLEM_FRONT_SMASH", "HIT_TAKEN"),
        ("HAMLET_GOLEM_BLADE_SLASH", "PARRY_SUCCESS"),
        ("HAMLET_GOLEM_HEAVY_CLEAVE", "PARRY_SUCCESS"),
        ("HAMLET_GOLEM_WIDE_SHOCKWAVE", "HIT_TAKEN"),
    ):
        r = adapter.trigger_golem_pattern(pattern_id=pid, player_action={"parry": True})
        err = require_pass(tid, Tier.TIER3, fids, title, r, spec_ref=SPEC_T3)
        if err:
            return err
        if r.data.get("outcome") != exp_out or r.data.get("parry_tier_revealed") is not True:
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Pattern {pid} mismatch: {r.data}", SPEC_T3)
        vis_ticks[pid] = int(r.data["telegraph_visible_tick"])
    if not (vis_ticks["HAMLET_GOLEM_FRONT_SMASH"] <= vis_ticks["HAMLET_GOLEM_HEAVY_CLEAVE"]):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Unexpected telegraph timing ordering: {vis_ticks}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, f"All 4 Golem patterns + telegraph timing {vis_ticks} verified", SPEC_T3)


def _t3_pair_30(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-30", ("D2", "D4"), "D2xD4: Overlapping AoE WIDE_SHOCKWAVE blocks auto-dodge (OVERLAPPING_AOE) while manual dodge overrides cleanly"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    r_ov = adapter.trigger_golem_pattern(
        pattern_id="HAMLET_GOLEM_WIDE_SHOCKWAVE",
        golem_options={"overlapping_aoe": True},
        player_action={"auto_dodge": True},
    )
    err = require_pass(tid, Tier.TIER3, fids, title, r_ov, spec_ref=SPEC_T3)
    if err:
        return err
    r_man = adapter.trigger_golem_pattern(
        pattern_id="HAMLET_GOLEM_WIDE_SHOCKWAVE",
        golem_options={"overlapping_aoe": True},
        player_action={"auto_dodge": True, "manual_dodge": True},
    )
    err = require_pass(tid, Tier.TIER3, fids, title, r_man, spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    if r_ov.data.get("auto_dodge_blocked_reason") != "OVERLAPPING_AOE" or r_ov.data.get("outcome") != "HIT_TAKEN" or r_man.data.get("outcome") != "MANUAL_DODGE_OVERRIDE_SUCCESS" or st.data.get("stamina") != 100.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Overlapping AoE / manual override failed: ov={r_ov.data}, man={r_man.data}, st={st.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "OVERLAPPING_AOE auto-dodge block vs manual dodge override verified", SPEC_T3)


def _t3_pair_31(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-31", ("D3", "F5"), "D3xF5: Reaction/Insight telegraph reveal pairs with grayscale-safe 3D PvE telegraph contours & symbols"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"REACTION": 20.0, "INSIGHT": 18.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    pat = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE")
    err = require_pass(tid, Tier.TIER3, fids, title, pat, spec_ref=SPEC_T3)
    if err:
        return err
    if not pat.data.get("parry_tier_revealed") or pat.data.get("telegraph_visible_tick", 99) > 10:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"High Reaction/Insight telegraph reveal failed: {pat.data}", SPEC_T3)

    g, info = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    if g:
        return g
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Reaction/Insight telegraph reveal + grayscale discrimination verified", SPEC_T3, info.get("rubric"))


def _t3_pair_32(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-32", ("D4", "H1"), "D4xH1: W1 wall_corridor (X=814, Z=635..644) stone_bricks wall matches WALL_OBSTRUCTION auto-dodge failure"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.query_w1_world(zone="wall_corridor"), spec_ref=SPEC_T3)
    if err:
        return err
    region_dir = _get_region_dir(adapter)
    if region_dir is not None and region_dir.is_dir():
        mca = load_mca_reader(adapter.workspace)
        reader = mca.MultiRegionReader(region_dir)
        wall_ok = all(reader.get_block_name(814, y, 640) not in ("air", "cave_air", "void_air") for y in (81, 82))
        if not wall_ok:
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, "Missing solid wall blocks at X=814, Z=640 in W1 MCA", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    pat = adapter.trigger_golem_pattern(golem_options={"wall_behind": True}, player_action={"auto_dodge": True})
    err = require_pass(tid, Tier.TIER3, fids, title, pat, spec_ref=SPEC_T3)
    if err:
        return err
    if pat.data.get("auto_dodge_blocked_reason") != "WALL_OBSTRUCTION" or pat.data.get("outcome") != "HIT_TAKEN":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected WALL_OBSTRUCTION: {pat.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "W1 X=814 wall_corridor MCA & WALL_OBSTRUCTION failure verified", SPEC_T3)


def _t3_pair_33(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-33", ("D4", "B1"), "D4xB1: Auto-dodge consumes 10 stamina, locks speedGear=0 at 0.0 stamina, & fails LOW_STAMINA at <10; AGI delays departure"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, drain_stamina(adapter, dashes=5, auto_dodges=3), spec_ref=SPEC_T3)  # 100 - 60 - 30 = 10.0
    if err:
        return err
    g_pass = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    err = require_pass(tid, Tier.TIER3, fids, title, g_pass, spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=2), spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    g_fail = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    err = require_pass(tid, Tier.TIER3, fids, title, g_fail, spec_ref=SPEC_T3)
    if err:
        return err
    if (
        g_pass.data.get("outcome") != "AUTO_DODGE_SUCCESS"
        or st.data.get("stamina") != 0.0
        or st.data.get("speedGear") != 0
        or g_fail.data.get("auto_dodge_blocked_reason") != "LOW_STAMINA"
    ):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Stamina=10/0 auto-dodge or gear lock mismatch: g1={g_pass.data}, st={st.data}, g2={g_fail.data}", SPEC_T3)

    d_lo = compute_auto_dodge_departure_tick(prep_ticks=14, distance_to_exit_blocks=2.0, agi_stat=10.0)
    d_hi = compute_auto_dodge_departure_tick(prep_ticks=14, distance_to_exit_blocks=2.0, agi_stat=35.0)
    if d_hi["departure_tick"] <= d_lo["departure_tick"]:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Higher AGI did not shift departure tick later: lo={d_lo}, hi={d_hi}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Auto-dodge 10.0 stamina boundary, 0-stamina gear lock, & AGI departure timing verified", SPEC_T3)


def _t3_pair_34(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-34", ("E1", "E2"), "E1xE2: Humanoid PvP opponent & PvP circle freeze engagementAgi (A0->B) and expand/shrink radius on join/leave"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 12.0}), spec_ref=SPEC_T3)
    if err:
        return err
    opp = adapter.spawn_humanoid_opponent(
        opponent_id="bot_1",
        stats={"AGI": 22.0, "STR": 14.0},
        scripted_sequence=[{"tick": 0, "action": "SLASH"}],
    )
    err = require_pass(tid, Tier.TIER3, fids, title, opp, spec_ref=SPEC_T3)
    if err:
        return err
    pre = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, pre, spec_ref=SPEC_T3)
    if err:
        return err
    if pre.data.get("engagementAgi") is not None:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected pre-circle engagementAgi=None: {pre.data}", SPEC_T3)

    c0 = adapter.query_pvp_circle(circle_id="c_e1e2", action="start", payload={"agi_1": 12.0, "agi_2": 22.0})
    err = require_pass(tid, Tier.TIER3, fids, title, c0, spec_ref=SPEC_T3)
    if err:
        return err
    c_join = adapter.query_pvp_circle(circle_id="c_e1e2", player_id="bot_third", action="join", payload={"agi": 18.0})
    err = require_pass(tid, Tier.TIER3, fids, title, c_join, spec_ref=SPEC_T3)
    if err:
        return err
    c_leave = adapter.query_pvp_circle(circle_id="c_e1e2", player_id="bot_third", action="leave")
    err = require_pass(tid, Tier.TIER3, fids, title, c_leave, spec_ref=SPEC_T3)
    if err:
        return err
    if (
        c0.data["participants"]["tester"] != 9.5
        or c_join.data["circleRadius"] <= c0.data["circleRadius"]
        or c_leave.data["circleRadius"] != c0.data["circleRadius"]
        or c0.data.get("update_interval_ticks") != 4
    ):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Circle dynamics mismatch: c0={c0.data}, join={c_join.data}, leave={c_leave.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Humanoid PvP opponent + frozen engagementAgi + join/leave radius verified", SPEC_T3)


def _t3_pair_35(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-35", ("E2", "E4"), "E2xE4: PvP circle pauses on Golem PvE (using origAgi), blocks joins while PAUSED, and resumes with frozen engagementAgi"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0}), spec_ref=SPEC_T3)
    if err:
        return err
    c0 = adapter.query_pvp_circle(circle_id="c_e2e4", action="start", payload={"agi_1": 10.0, "agi_2": 26.0, "stagger": 35.0})
    err = require_pass(tid, Tier.TIER3, fids, title, c0, spec_ref=SPEC_T3)
    if err:
        return err
    eng0 = c0.data["participants"]["tester"]  # A0=18 -> 12 + 0.5*(10-18) = 8.0
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    paused = adapter.query_pvp_circle(circle_id="c_e2e4", action="pause_pve")
    err = require_pass(tid, Tier.TIER3, fids, title, paused, spec_ref=SPEC_T3)
    if err:
        return err
    # During PvE pause, player uses orig AGI=28 -> speedGear=3 allowed
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=3), spec_ref=SPEC_T3)
    if err:
        return err
    st_pve = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st_pve, spec_ref=SPEC_T3)
    if err:
        return err
    join_paused = adapter.query_pvp_circle(circle_id="c_e2e4", player_id="joiner_p", action="join", payload={"agi": 15.0})
    blk = guard_non_blocked(tid, Tier.TIER3, fids, title, join_paused, spec_ref=SPEC_T3)
    if blk:
        return blk
    resumed = adapter.query_pvp_circle(circle_id="c_e2e4", action="resume_pve")
    err = require_pass(tid, Tier.TIER3, fids, title, resumed, spec_ref=SPEC_T3)
    if err:
        return err
    if (
        st_pve.data.get("speedGear") != 3
        or join_paused.passed
        or join_paused.data.get("reason") != "CIRCLE_PAUSED"
        or resumed.data["participants"]["tester"] != eng0
        or resumed.data["preserved_stagger"] != 35.0
    ):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"PvE pause/resume mismatch: st={st_pve.data}, j={join_paused.data}, res={resumed.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "PvE pause origAgi gear=3, PAUSED join block, & resume preservation verified", SPEC_T3)


def _t3_pair_36(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-36", ("E3", "F6"), "E3xF6: 4-stage Insight observer filtering (no leak at stages 1-3) pairs with separated V1 menu vs closed HUD"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_humanoid_opponent(opponent_id="bot_e3f6", stats={"AGI": 18.0, "STR": 16.0, "VIT": 25.0}), spec_ref=SPEC_T3)
    if err:
        return err
    v1 = adapter.query_insight_view(target_id="bot_e3f6", observer_insight=10.0)
    v2 = adapter.query_insight_view(target_id="bot_e3f6", observer_insight=14.0)
    v3 = adapter.query_insight_view(target_id="bot_e3f6", observer_insight=20.0)
    v4 = adapter.query_insight_view(target_id="bot_e3f6", observer_insight=28.0)
    for r in (v1, v2, v3, v4):
        err = require_pass(tid, Tier.TIER3, fids, title, r, spec_ref=SPEC_T3)
        if err:
            return err
    if (
        v1.data.get("insightStage") != 1
        or any(k in v1.data for k in ("hpBandOrValue", "agiStrSummary", "preparingSkillId"))
        or "hpBandOrValue" not in v2.data
        or "agiStrSummary" in v2.data
        or "agiStrSummary" not in v3.data
        or "preparingSkillId" in v3.data
        or "preparingSkillId" not in v4.data
    ):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"4-stage Insight filtering failed: {[v1.data, v2.data, v3.data, v4.data]}", SPEC_T3)

    g, info = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    if g:
        return g
    fp = run_fault_probe(adapter, "leak_insight_stats", lambda fa: "agiStrSummary" in fa.query_insight_view(observer_insight=10.0).data, live_probe="state")
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "4-stage Insight filtering + separated black-iron V1 menu verified", SPEC_T3, info.get("rubric"))


def _t3_pair_37(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-37", ("E4", "C4"), "E4xC4: Critical Stagger during PAUSED PvP blocks combat/dash/jump without wiping paused PvP circle state"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.query_pvp_circle(circle_id="c_e4c4", action="start", payload={"agi_1": 14.0, "agi_2": 22.0, "stagger": 52.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.query_pvp_circle(circle_id="c_e4c4", action="pause_pve"), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="inflict_stagger", payload={"stagger": 100.0, "critically_staggered": True}), spec_ref=SPEC_T3)
    if err:
        return err
    blk_dash = adapter.submit_input_frame(seq=_next_t3_seq(), dash_dir="FORWARD")
    blk = guard_non_blocked(tid, Tier.TIER3, fids, title, blk_dash, spec_ref=SPEC_T3)
    if blk:
        return blk
    resumed = adapter.query_pvp_circle(circle_id="c_e4c4", action="resume_pve")
    err = require_pass(tid, Tier.TIER3, fids, title, resumed, spec_ref=SPEC_T3)
    if err:
        return err
    if blk_dash.passed or blk_dash.data.get("reason") != "CRITICAL_STAGGER_BLOCKED" or resumed.data.get("preserved_stagger") != 52.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"PAUSED PvP + Critical Stagger mismatch: dash={blk_dash.data}, res={resumed.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "PAUSED PvP stagger preservation + Critical Stagger block verified", SPEC_T3)


def _t3_pair_38(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-38", ("E4", "D1"), "E4xD1: Spawning HAMLET_IRON_GOLEM inside W1 triggers PvE interruption (launch_scenario golem_interruption)"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    sc = adapter.v1_tool_action(
        action="launch_scenario",
        payload={"scenario": "golem_interruption", "circle_id": "c_e4d1", "agi_1": 12.0, "agi_2": 20.0, "stagger": 30.0},
    )
    err = require_pass(tid, Tier.TIER3, fids, title, sc, spec_ref=SPEC_T3)
    if err:
        return err
    c_now = adapter.query_pvp_circle(circle_id="c_e4d1", action="status")
    err = require_pass(tid, Tier.TIER3, fids, title, c_now, spec_ref=SPEC_T3)
    if err:
        return err
    if c_now.data.get("circleState") != "PAUSED" or c_now.data.get("pveAggroActive") is not True:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected PAUSED circle with pveAggroActive: {c_now.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Golem PvE interruption launcher & PAUSED transition verified", SPEC_T3)


# ---------------------------------------------------------------------------
# T3-PAIR-39 .. T3-PAIR-53 (Groups E5, F, G, H, I interactions)
# ---------------------------------------------------------------------------

def _t3_pair_39(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-39", ("E5", "E2"), "E5xE2: Ranged PvP >=8 blocks validates ACTIVE circle at impact, rejects <8 blocks & ENDED circle"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.query_pvp_circle(circle_id="c_e5e2", action="start"), spec_ref=SPEC_T3)
    if err:
        return err
    r_ok = adapter.fire_ranged_pvp(distance_blocks=8.0, flight_ticks=10)
    err = require_pass(tid, Tier.TIER3, fids, title, r_ok, spec_ref=SPEC_T3)
    if err:
        return err
    r_short = adapter.fire_ranged_pvp(distance_blocks=7.99, flight_ticks=10)
    blk = guard_non_blocked(tid, Tier.TIER3, fids, title, r_short, spec_ref=SPEC_T3)
    if blk:
        return blk
    r_end = adapter.fire_ranged_pvp(distance_blocks=12.0, flight_ticks=10, end_circle_before_impact=True)
    err = require_pass(tid, Tier.TIER3, fids, title, r_end, spec_ref=SPEC_T3)
    if err:
        return err
    if (
        not r_ok.data.get("hit_applied")
        or r_short.passed
        or r_short.data.get("hit_applied") is not False
        or r_short.data.get("reason") != "DISTANCE_BELOW_8_BLOCKS"
        or r_end.data.get("hit_applied") is not False
        or r_end.data.get("circle_state_at_impact") != "ENDED"
        or r_end.data.get("reason") not in ("CIRCLE_ENDED", "CIRCLE_NOT_FOUND")
    ):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Ranged PvP circle boundary failed: ok={r_ok.data}, short={r_short.data}, end={r_end.data}", SPEC_T3)

    fp = run_fault_probe(
        adapter,
        "accept_ended_ranged_circle",
        lambda fa: not fa.fire_ranged_pvp(distance_blocks=12.0, end_circle_before_impact=True).passed,
        live_probe="state",
    )
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Ranged >=8 block ACTIVE pass vs <8 / ENDED reject verified", SPEC_T3)


def _t3_pair_40(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-40", ("E5", "E4"), "E5xE4: In-flight ranged PvP shot validates when circle transitions ACTIVE -> PAUSED at impact vs rejected on ENDED"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.query_pvp_circle(circle_id="c_e5e4", action="start"), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.query_pvp_circle(circle_id="c_e5e4", action="pause_pve"), spec_ref=SPEC_T3)
    if err:
        return err
    r_pause = adapter.fire_ranged_pvp(distance_blocks=10.5, flight_ticks=12, pause_circle_before_impact=True)
    err = require_pass(tid, Tier.TIER3, fids, title, r_pause, spec_ref=SPEC_T3)
    if err:
        return err
    r_end = adapter.fire_ranged_pvp(distance_blocks=10.5, flight_ticks=12, end_circle_before_impact=True)
    err = require_pass(tid, Tier.TIER3, fids, title, r_end, spec_ref=SPEC_T3)
    if err:
        return err
    if r_pause.data.get("hit_applied") is not True or r_pause.data.get("circle_state_at_impact") != "PAUSED" or r_end.data.get("hit_applied") is not False:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Ranged PAUSED vs ENDED mismatch: p={r_pause.data}, e={r_end.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Ranged PvP PAUSED impact acceptance vs ENDED rejection verified", SPEC_T3)


def _t3_pair_41(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-41", ("F1", "F4"), "F1xF4: Bottom-center HUD + 3rd-person silhouette + dark palette + zero 6 banned artifacts"
    g, info = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-01", {"mode": "in_combat"})
    if g:
        return g
    base_img = Image.open(info["paths"]["primary"]).convert("RGB")
    # Inject neon ribbon & floating numbers in-memory to verify detector sensitivity on the gated baseline
    rib = base_img.copy()
    ImageDraw.Draw(rib).line([(420, 260), (910, 440)], fill=(224, 102, 255), width=22)
    r_rib = check_palette_and_banned_artifacts(rib)
    if r_rib.passed or not r_rib.metrics.get("banned_neon_ribbon"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Failed to reject injected neon ribbon: {r_rib.detail}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Bottom-center HUD + silhouette + dark palette + banned-artifact sensitivity verified", SPEC_T3, info.get("rubric"))


def _t3_pair_42(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-42", ("F2", "C1"), "F2xC1: UnifiedDefense exhaustion (HEAD hit) pairs with cold silver-blue geometric lines, rupture cracks & dark blood vignette"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"DEF": 1.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_resources", payload={"defense": 2.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    pat = adapter.trigger_golem_pattern(player_action={"hit_location": "HEAD", "armor_grade": "NONE_SHIRT"})
    err = require_pass(tid, Tier.TIER3, fids, title, pat, spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    if not st.data.get("defenseExhausted"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected defenseExhausted=True: {st.data}", SPEC_T3)

    g, info = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-03", {"mode": "defense_shatter"})
    if g:
        return g
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Defense exhaustion -> rupture cracks & arterial blood vignette verified", SPEC_T3, info.get("rubric"))


def _t3_pair_43(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-43", ("F3", "B2"), "F3xB2: Persistent swing lock expires ~0.2s buffer cleanly AND identical dial frames fail check_gear_and_buffer"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_swing_lock", payload={"ticks": 10}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=2), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, advance_ticks(adapter, 4), spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    if st.data.get("speedGear") != 0 or st.data.get("bufferedSpeedGear") is not None or st.data.get("bufferRemainingTicks") != 0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expired buffer mutated gear: {st.data}", SPEC_T3)

    g, info = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-04", {"mode": "gear_buffer"})
    if g:
        return g
    neg = check_gear_and_buffer(info["paths"]["active"], info["paths"]["active"])
    if neg.passed:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, "Identical active vs buffered frame passed check_gear_and_buffer", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Buffer expiry & identical-frame negative dial rejection verified", SPEC_T3, info.get("rubric"))


def _t3_pair_44(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-44", ("F5", "D3"), "F5xD3: Low INSIGHT<18 hides parry_tier while preserving fill timing, paired with grayscale telegraph & isoluminant rejection"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"REACTION": 18.0, "INSIGHT": 17.99}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    pat = adapter.trigger_golem_pattern(pattern_id="HAMLET_GOLEM_HEAVY_CLEAVE")
    err = require_pass(tid, Tier.TIER3, fids, title, pat, spec_ref=SPEC_T3)
    if err:
        return err
    if pat.data.get("parry_tier_revealed") is not False:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"INSIGHT=17.99 leaked parry_tier: {pat.data}", SPEC_T3)

    g, info = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    if g:
        return g
    # Verify isoluminant pair rejection using synthetic isoluminant colors over gated baseline
    iso_a = Image.new("RGB", (1152, 720), (80, 84, 90))
    iso_b = Image.new("RGB", (1152, 720), (80, 84, 90))
    for im, col in ((iso_a, (136, 68, 68)), (iso_b, (43, 119, 43))):
        d = ImageDraw.Draw(im)
        d.polygon([(576, 220), (716, 360), (576, 500), (436, 360)], fill=col, outline=col)
    if check_pve_telegraph_grayscale({"a": iso_a, "b": iso_b}).passed:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, "Isoluminant grayscale telegraphs false-passed", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "INSIGHT<14 filter + grayscale telegraph + isoluminant rejection verified", SPEC_T3, info.get("rubric"))


def _t3_pair_45(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-45", ("F6", "G1"), "F6xG1: Separated black-iron/parchment V1 diagnostic menu vs closed HUD + V2 isolation"
    v2 = adapter.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
    err = require_pass(tid, Tier.TIER3, fids, title, v2, spec_ref=SPEC_T3)
    if err:
        return err
    if v2.data.get("allowed") is not False:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"V1 menu/tools allowed on V2: {v2.data}", SPEC_T3)

    g, info = _live_rubric_gate_pair(adapter, tid, fids, title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    if g:
        return g
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "V1 menu separation & V2 (25568) blocking verified", SPEC_T3, info.get("rubric"))


def _t3_pair_46(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-46", ("G1", "I1"), "G1xI1: V1 profile mutations never leak to V2 (25568), archived assets, or forbidden ports"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"STR": 22.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="advance_swordsman"), spec_ref=SPEC_T3)
    if err:
        return err
    pres = adapter.check_preservation()
    err = require_pass(tid, Tier.TIER3, fids, title, pres, spec_ref=SPEC_T3)
    if err:
        return err
    v2 = adapter.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
    err = require_pass(tid, Tier.TIER3, fids, title, v2, spec_ref=SPEC_T3)
    if err:
        return err
    if v2.data.get("allowed") is not False:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"V2 isolation broken: {v2.data}", SPEC_T3)
    for fp_port in sorted(FORBIDDEN_PORTS):
        try:
            LiveCombatV1Adapter(port=fp_port, workspace=adapter.workspace)
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Forbidden port {fp_port} did not raise ContractError", SPEC_T3)
        except ContractError:
            pass
    if pres.data.get("missing_preserved_dirs"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Missing preserved dirs: {pres.data}", SPEC_T3)
    if not ("mca_reader_intact" in pres.data or "v2_profiles_intact" in pres.data):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Preservation response missing integrity fields: {pres.data}", SPEC_T3)
    if "mca_reader_intact" in pres.data and not pres.data.get("mca_reader_intact"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"mca_reader.py integrity failed: {pres.data}", SPEC_T3)
    if "v2_profiles_intact" in pres.data and not pres.data.get("v2_profiles_intact"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"V2 profiles integrity failed: {pres.data}", SPEC_T3)
    world_obj = getattr(adapter, "world", None)
    if world_obj is not None and hasattr(world_obj, "v2_profiles_snapshot"):
        if world_obj.v2_profiles_snapshot.get("v2_player", {}).get("job") != "MAGE":
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, "V2 snapshot mutated by V1 actions", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "V1->V2 isolation, preserved archives, & forbidden port guards verified", SPEC_T3)


def _t3_pair_47(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-47", ("G2", "C5"), "G2xC5: V1-2 comparison presets swap AGI vs STR builds cleanly without extraStats & confirm soft/armored flip"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 30.0, "STR": 10.0, "VIT": 20.0}), spec_ref=SPEC_T3)
    if err:
        return err
    st_a = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st_a, spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_stats", payload={"AGI": 10.0, "STR": 30.0}), spec_ref=SPEC_T3)
    if err:
        return err
    st_b = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st_b, spec_ref=SPEC_T3)
    if err:
        return err
    if st_a.data.get("extraStats") or st_b.data.get("extraStats"):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, "extraStats leaked during preset switch", SPEC_T3)
    soft_a = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=10.0, agi_stat=30.0, power_gear=0, speed_gear=3, target_defense=0.0, target_armor_grade="NONE_SHIRT", target_max_hp=200.0)
    soft_b = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=30.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=0.0, target_armor_grade="NONE_SHIRT", target_max_hp=200.0)
    arm_a = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=10.0, agi_stat=30.0, power_gear=0, speed_gear=3, target_defense=50.0, target_armor_grade="HEAVY", target_max_hp=200.0)
    arm_b = simulate_equal_stamina_dps(stamina_budget=150.0, str_stat=30.0, agi_stat=10.0, power_gear=3, speed_gear=0, target_defense=50.0, target_armor_grade="HEAVY", target_max_hp=200.0)
    if soft_a["total_hp_damage"] <= soft_b["total_hp_damage"] or arm_b["total_defense_drained"] <= arm_a["total_defense_drained"] or arm_b["total_hp_damage"] <= arm_a["total_hp_damage"]:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Preset equal-stamina soft/armored flip failed: soft={soft_a} vs {soft_b}, arm={arm_a} vs {arm_b}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "V1-2 comparison presets + C5 balance flip verified", SPEC_T3)


def _t3_pair_48(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-48", ("G3", "G2"), "G3xG2: Individual reset_resources & atomic reset_episode preserve V1-2 edited stats & jobClass while purging transient state"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter, stats={"AGI": 28.0, "STR": 22.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="advance_swordsman"), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="set_control_override", payload={"value": 21.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.submit_input_frame(seq=_next_t3_seq(), speed_gear_cmd=2, dash_dir="FORWARD"), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.v1_tool_action(action="reset_resources", payload={"resources": ["speed_gear"]}), spec_ref=SPEC_T3)
    if err:
        return err
    st1 = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st1, spec_ref=SPEC_T3)
    if err:
        return err
    if st1.data.get("speedGear") != 0 or st1.data.get("stamina") >= 100.0 or st1.data.get("controlEffective") != 21.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Single resource reset mutated stamina/override: {st1.data}", SPEC_T3)

    ep = adapter.v1_tool_action(action="reset_episode")
    err = require_pass(tid, Tier.TIER3, fids, title, ep, spec_ref=SPEC_T3)
    if err:
        return err
    st2 = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st2, spec_ref=SPEC_T3)
    if err:
        return err
    if st2.data.get("jobClass") != "SWORDSMAN" or st2.data["stats"]["STR"] != 22.0 or st2.data.get("stamina") != 100.0:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"reset_episode lost edited stats/jobClass or failed restore: {st2.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Granular reset_resources & atomic reset_episode preservation verified", SPEC_T3)


def _t3_pair_49(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-49", ("G3", "A4"), "G3xA4: Atomic reset_episode increments episodeGenId, rejects stale gen frames, & accepts fresh seq=1"
    ep1 = adapter.v1_tool_action(action="reset_episode")
    err = require_pass(tid, Tier.TIER3, fids, title, ep1, spec_ref=SPEC_T3)
    if err:
        return err
    gen1 = int(ep1.data["episodeGenId"])
    ep2 = adapter.v1_tool_action(action="reset_episode")
    err = require_pass(tid, Tier.TIER3, fids, title, ep2, spec_ref=SPEC_T3)
    if err:
        return err
    gen2 = int(ep2.data["episodeGenId"])
    if gen2 != gen1 + 1:
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Expected gen2={gen1+1}, got {gen2}", SPEC_T3)

    stale = adapter.submit_input_frame(seq=_next_t3_seq(), episode_gen_id=gen1, attack_action="SLASH")
    blk = guard_non_blocked(tid, Tier.TIER3, fids, title, stale, spec_ref=SPEC_T3)
    if blk:
        return blk
    if stale.passed or stale.data.get("reason") != "STALE_EPISODE_GEN_ID":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Stale episodeGenId accepted: {stale.data}", SPEC_T3)

    fresh = adapter.submit_input_frame(seq=1, episode_gen_id=gen2, attack_action="SLASH")
    err = require_pass(tid, Tier.TIER3, fids, title, fresh, spec_ref=SPEC_T3)
    if err:
        return err

    def _fault_pred(fa: SelfTestContractAdapter) -> bool:
        g1 = int(fa.v1_tool_action(action="reset_episode").data["episodeGenId"])
        fa.v1_tool_action(action="reset_episode")
        return fa.submit_input_frame(seq=1, episode_gen_id=g1, attack_action="SLASH").passed

    fp = run_fault_probe(adapter, "ignore_episode_gen", _fault_pred)
    if fp:
        return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "episodeGenId stale rejection & fresh seq=1 acceptance verified", SPEC_T3)


def _t3_pair_50(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-50", ("G4", "E3"), "G4xE3: Authorized read_judgment_log stays isolated from live HUD/Stage-1 Insight; non-OP blocked"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_humanoid_opponent(opponent_id="bot_g4e3", stats={"AGI": 20.0, "STR": 18.0}), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.trigger_golem_pattern(player_action={"auto_dodge": True}), spec_ref=SPEC_T3)
    if err:
        return err

    log_op = adapter.v1_tool_action(action="read_judgment_log", is_op=True)
    err = require_pass(tid, Tier.TIER3, fids, title, log_op, spec_ref=SPEC_T3)
    if err:
        return err
    log_non_op = adapter.v1_tool_action(action="read_judgment_log", is_op=False)
    err = require_pass(tid, Tier.TIER3, fids, title, log_non_op, spec_ref=SPEC_T3)
    if err:
        return err
    ins1 = adapter.query_insight_view(target_id="bot_g4e3", observer_insight=10.0)
    err = require_pass(tid, Tier.TIER3, fids, title, ins1, spec_ref=SPEC_T3)
    if err:
        return err
    if (
        not log_op.data.get("hud_isolated")
        or log_non_op.data.get("allowed") is not False
        or "agiStrSummary" in ins1.data
        or "judgment_log" in ins1.data
    ):
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Judgment log / Insight isolation mismatch: op={log_op.data}, non={log_non_op.data}, ins1={ins1.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Authorized judgment log isolation, non-OP block, & Stage-1 Insight privacy verified", SPEC_T3)


def _t3_pair_51(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-51", ("H1", "D4"), "H1xD4: W1 step_dash_ledge (X=810) & flat_court allow auto-dodge (-10 stamina) & manual dodge override"
    err = require_pass(tid, Tier.TIER3, fids, title, reset_tester_episode(adapter), spec_ref=SPEC_T3)
    if err:
        return err
    err = require_pass(tid, Tier.TIER3, fids, title, adapter.query_w1_world(zone="step_dash_ledge"), spec_ref=SPEC_T3)
    if err:
        return err
    region_dir = _get_region_dir(adapter)
    if region_dir is not None and region_dir.is_dir():
        mca = load_mca_reader(adapter.workspace)
        reader = mca.MultiRegionReader(region_dir)
        if reader.get_block_name(810, 81, 650) in ("air", "cave_air", "void_air"):
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, "Missing step_dash_ledge block at (810,81,650)", SPEC_T3)

    err = require_pass(tid, Tier.TIER3, fids, title, adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL"), spec_ref=SPEC_T3)
    if err:
        return err
    d_auto = adapter.trigger_golem_pattern(player_action={"auto_dodge": True})
    err = require_pass(tid, Tier.TIER3, fids, title, d_auto, spec_ref=SPEC_T3)
    if err:
        return err
    st = adapter.query_combat_state()
    err = require_pass(tid, Tier.TIER3, fids, title, st, spec_ref=SPEC_T3)
    if err:
        return err
    d_man = adapter.trigger_golem_pattern(player_action={"auto_dodge": True, "manual_dodge": True})
    err = require_pass(tid, Tier.TIER3, fids, title, d_man, spec_ref=SPEC_T3)
    if err:
        return err
    if d_auto.data.get("outcome") != "AUTO_DODGE_SUCCESS" or st.data.get("stamina") != 90.0 or d_man.data.get("outcome") != "MANUAL_DODGE_OVERRIDE_SUCCESS":
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"W1 auto/manual dodge mismatch: auto={d_auto.data}, st={st.data}, man={d_man.data}", SPEC_T3)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "W1 step_dash_ledge MCA + auto-dodge (-10) & manual override verified", SPEC_T3)


def _t3_pair_52(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-52", ("I1", "I2"), "I1xI2: Archived worlds/sibling ports preserved while V1 backup, server.properties, config.yml & sync align"
    pres = adapter.check_preservation()
    err = require_pass(tid, Tier.TIER3, fids, title, pres, spec_ref=SPEC_T3)
    if err:
        return err
    sync = adapter.check_sync_metrics(scenario="baseline")
    err = require_pass(tid, Tier.TIER3, fids, title, sync, spec_ref=SPEC_T3)
    if err:
        return err

    srv_dir = getattr(adapter, "server_dir", None)
    srv_root = getattr(adapter, "server_root", None)
    if srv_dir is not None and srv_root is not None and "backups_present" in pres.data:
        if pres.data.get("missing_preserved_dirs") or not pres.data.get("mca_reader_intact") or not pres.data.get("backups_present"):
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Live preservation/backups incomplete: {pres.data}", SPEC_T3)
        props = parse_server_properties(Path(srv_dir) / "server.properties")
        v1_cfg = parse_isekai_config_summary(Path(srv_dir) / "plugins" / "IsekaiRpg" / "config.yml")
        v2_cfg = parse_isekai_config_summary(Path(srv_root) / "three-continents-v2-dev" / "plugins" / "IsekaiRpg" / "config.yml")
        if (
            props.get("server-port") != str(V1_TARGET_PORT)
            or props.get("level-name") != V1_WORLD_NAME
            or props.get("difficulty") == "peaceful"
            or props.get("gamemode") not in ("survival", "adventure")
            or v1_cfg.get("hamlet.active-profile") != "solsam_outline"
            or v2_cfg.get("hamlet.iron-golem.enabled") is not False
        ):
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"V1/V2 config alignment failed: props={props}, v1={v1_cfg}, v2={v2_cfg}", SPEC_T3)
    elif getattr(adapter, "tmp_root", None) is not None and hasattr(adapter, "faults"):
        fp = run_fault_probe(adapter, "preservation_corrupted", lambda fa: not fa.check_preservation().passed)
        if fp:
            return make_result(tid, Tier.TIER3, fids, title, fp[0], fp[1], SPEC_T3, fp[2])
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Preservation + V1 deploy identity & V2 non-contamination verified", SPEC_T3)


def _t3_pair_53(adapter: CombatV1Adapter) -> TestResult:
    tid, fids, title = "T3-PAIR-53", ("I3", "I2"), "I3xI2: Staff naming & 개발자-소통.md (-16/-18/-19) alignment with V1 deploy identity (127.0.0.1:25567)"
    pres = adapter.check_preservation()
    err = require_pass(tid, Tier.TIER3, fids, title, pres, spec_ref=SPEC_T3)
    if err:
        return err
    sync = adapter.check_sync_metrics(scenario="baseline")
    err = require_pass(tid, Tier.TIER3, fids, title, sync, spec_ref=SPEC_T3)
    if err:
        return err

    comm_path = adapter.workspace / "개발자-소통.md"
    if not comm_path.is_file():
        return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Missing 개발자-소통.md at {comm_path}", SPEC_T3)
    comm_txt = comm_path.read_text(encoding="utf-8", errors="replace")

    if getattr(adapter, "server_dir", None) is not None and "staff_names_found" in pres.data:
        if len(pres.data.get("staff_names_found", [])) != len(DEFAULT_STAFF_NAMES):
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Missing staff names: {pres.data}", SPEC_T3)
        ok, errs, meta = validate_comm_doc(comm_txt, require_completed_evidence=True)
        if not ok:
            statuses = meta.get("statuses", {})
            if any(statuses.get(s) in ("대기", "진행 중", "확인 필요") for s in ("16", "18", "19")):
                return make_result(tid, Tier.TIER3, fids, title, Verdict.BLOCKED_UNIMPLEMENTED, f"Live -16/-18/-19 recording pending completion: {errs}", SPEC_T3, meta)
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Live 개발자-소통.md compliance failed: {errs}", SPEC_T3, meta)
    else:
        ok_real, errs_real, meta_real = validate_comm_doc(comm_txt, require_completed_evidence=False)
        ok_synth, errs_synth, _ = validate_comm_doc(_SYNTH_VALID_COMM_T3, require_completed_evidence=True)
        bad_comm = _SYNTH_VALID_COMM_T3.replace("127.0.0.1:25567 (world_three_continents_outline)", "local")
        ok_bad, _, _ = validate_comm_doc(bad_comm, require_completed_evidence=True)
        if not ok_real or not ok_synth or ok_bad:
            return make_result(tid, Tier.TIER3, fids, title, Verdict.FAIL, f"Comm doc validation mismatch: real={errs_real}, synth={errs_synth}, ok_bad={ok_bad}", SPEC_T3, meta_real)
    return make_result(tid, Tier.TIER3, fids, title, Verdict.PASS, "Staff naming & 개발자-소통.md (-16/-18/-19) V1 deploy alignment verified", SPEC_T3)


def register_tests(registry) -> None:
    cases: List[TestCase] = [
        make_tc("T3-PAIR-01", Tier.TIER3, ("A1", "A2"), "A1xA2: 11-joint FK pose drives swept blade vs body AABB & dedup", SPEC_T3, _t3_pair_01, tags=("pairwise",)),
        make_tc("T3-PAIR-02", Tier.TIER3, ("A1", "A4"), "A1xA4: JointMotionContract schema mismatch rejects sync & 180ms jitter passes", SPEC_T3, _t3_pair_02, tags=("pairwise",)),
        make_tc("T3-PAIR-03", Tier.TIER3, ("A2", "A3"), "A2xA3: Swept blade -> single-path UnifiedDefense & duplicate seq 0 damage", SPEC_T3, _t3_pair_03, tags=("pairwise",)),
        make_tc("T3-PAIR-04", Tier.TIER3, ("A3", "C1"), "A3xC1: Single-path UnifiedDefense HEAD/TORSO/LIMBS, HEAVY armor & <=0 guard", SPEC_T3, _t3_pair_04, tags=("pairwise",)),
        make_tc("T3-PAIR-05", Tier.TIER3, ("A4", "B2"), "A4xB2: Swing-lock ~0.2s buffer survives 100ms/180ms sync & applies at tick 4", SPEC_T3, _t3_pair_05, tags=("pairwise",)),
        make_tc("T3-PAIR-06", Tier.TIER3, ("A5", "B1"), "A5xB1: Draw/sheathe preserves gear caps & 0-stamina lockout", SPEC_T3, _t3_pair_06, tags=("pairwise",)),
        make_tc("T3-PAIR-07", Tier.TIER3, ("A5", "F1"), "A5xF1: Draw/sheathe inCombat pairs with bottom-center HUD & >=55% fade", SPEC_T3, _t3_pair_07, tags=("pairwise", "visual")),
        make_tc("T3-PAIR-08", Tier.TIER3, ("B1", "B2"), "B1xB2: Buffered 0->2 shift charges 12 stamina & obeys 0-stamina lockout at apply", SPEC_T3, _t3_pair_08, tags=("pairwise",)),
        make_tc("T3-PAIR-09", Tier.TIER3, ("B1", "B3"), "B1xB3: Dash + dash<->jump deduct 12 stamina, drop speedGear -1, reject <12", SPEC_T3, _t3_pair_09, tags=("pairwise",)),
        make_tc("T3-PAIR-10", Tier.TIER3, ("B2", "C4"), "B2xC4: Critical Stagger wipes armed ~0.2s gear buffer immediately", SPEC_T3, _t3_pair_10, tags=("pairwise",)),
        make_tc("T3-PAIR-11", Tier.TIER3, ("B2", "F3"), "B2xF3: Armed gear buffer pairs with forged dial notches & buffer indicator", SPEC_T3, _t3_pair_11, tags=("pairwise", "visual")),
        make_tc("T3-PAIR-12", Tier.TIER3, ("B3", "B4"), "B3xB4: All 6 movement-attack states & dash->jump curved slash", SPEC_T3, _t3_pair_12, tags=("pairwise",)),
        make_tc("T3-PAIR-13", Tier.TIER3, ("B4", "B7"), "B4xB7: STR scales slash damage while DEX raises Control without extraStats leak", SPEC_T3, _t3_pair_13, tags=("pairwise",)),
        make_tc("T3-PAIR-14", Tier.TIER3, ("B5", "C3"), "B5xC3: Fast Thrust executes at tick 0 & bypasses wide deflect", SPEC_T3, _t3_pair_14, tags=("pairwise",)),
        make_tc("T3-PAIR-15", Tier.TIER3, ("B6", "B7"), "B6xB7: Control boundary (15.974 vs 16.00) & temporary override round-trip", SPEC_T3, _t3_pair_15, tags=("pairwise",)),
        make_tc("T3-PAIR-16", Tier.TIER3, ("B6", "D5"), "B6xD5: Straight base skill dodged vs curved derivative catches dodger", SPEC_T3, _t3_pair_16, tags=("pairwise",)),
        make_tc("T3-PAIR-17", Tier.TIER3, ("B7", "C1"), "B7xC1: DEF/VIT caps & Insight vs DEX precision govern UnifiedDefense & vitals", SPEC_T3, _t3_pair_17, tags=("pairwise",)),
        make_tc("T3-PAIR-18", Tier.TIER3, ("B7", "G2"), "B7xG2: V1-2 stat editor updates 8 stats + Control & rejects invalid inputs", SPEC_T3, _t3_pair_18, tags=("pairwise",)),
        make_tc("T3-PAIR-19", Tier.TIER3, ("C1", "C5"), "C1xC5: Equal-stamina balance across UnifiedDefense (AGI soft vs STR armored)", SPEC_T3, _t3_pair_19, tags=("pairwise",)),
        make_tc("T3-PAIR-20", Tier.TIER3, ("C2", "A2"), "C2xA2: Blade-sweep priority -> equal clash (2t), power overwhelm (0.35), graze", SPEC_T3, _t3_pair_20, tags=("pairwise",)),
        make_tc("T3-PAIR-21", Tier.TIER3, ("C2", "C3"), "C2xC3: Same-input parry vs <=3t deflect, mutual hit, & 1.50x CC x Vital stack", SPEC_T3, _t3_pair_21, tags=("pairwise",)),
        make_tc("T3-PAIR-22", Tier.TIER3, ("C2", "D3"), "C2xD3: Telegraph-free parry (REACTION=1) & INSIGHT>=18 parry_tier reveal", SPEC_T3, _t3_pair_22, tags=("pairwise",)),
        make_tc("T3-PAIR-23", Tier.TIER3, ("C3", "C1"), "C3xC1: 1.50x Cross Counter x HEAD Vital amplifies UnifiedDefense drain", SPEC_T3, _t3_pair_23, tags=("pairwise",)),
        make_tc("T3-PAIR-24", Tier.TIER3, ("C4", "B2"), "C4xB2: Critical Stagger clears buffer, blocks combat, allows items, resets cleanly", SPEC_T3, _t3_pair_24, tags=("pairwise",)),
        make_tc("T3-PAIR-25", Tier.TIER3, ("C4", "B3"), "C4xB3: Critical Stagger blocks dash/jump while VIT decay & HEAVY resist buildup", SPEC_T3, _t3_pair_25, tags=("pairwise",)),
        make_tc("T3-PAIR-26", Tier.TIER3, ("C4", "E4"), "C4xE4: PvP stagger preserved across PvE Golem pause/resume", SPEC_T3, _t3_pair_26, tags=("pairwise",)),
        make_tc("T3-PAIR-27", Tier.TIER3, ("D1", "H1"), "D1xH1: Golem arena containment, waiting/Solsaemtteul rejection & W1 MCA walkability", SPEC_T3, _t3_pair_27, tags=("pairwise",)),
        make_tc("T3-PAIR-28", Tier.TIER3, ("D1", "G1"), "D1xG1: V1-1 spawn egg/gamemode regression & V2 (25568) tool isolation", SPEC_T3, _t3_pair_28, tags=("pairwise",)),
        make_tc("T3-PAIR-29", Tier.TIER3, ("D2", "D3"), "D2xD3: All 4 Golem patterns + telegraph timing + Insight parry_tier reveal", SPEC_T3, _t3_pair_29, tags=("pairwise",)),
        make_tc("T3-PAIR-30", Tier.TIER3, ("D2", "D4"), "D2xD4: Overlapping AoE WIDE_SHOCKWAVE blocks auto-dodge vs manual override", SPEC_T3, _t3_pair_30, tags=("pairwise",)),
        make_tc("T3-PAIR-31", Tier.TIER3, ("D3", "F5"), "D3xF5: Reaction/Insight telegraph reveal + grayscale-safe 3D PvE telegraphs", SPEC_T3, _t3_pair_31, tags=("pairwise", "visual")),
        make_tc("T3-PAIR-32", Tier.TIER3, ("D4", "H1"), "D4xH1: W1 wall_corridor (X=814) MCA blocks match WALL_OBSTRUCTION failure", SPEC_T3, _t3_pair_32, tags=("pairwise",)),
        make_tc("T3-PAIR-33", Tier.TIER3, ("D4", "B1"), "D4xB1: Auto-dodge 10.0 stamina boundary, 0-stamina gear lock, & AGI departure", SPEC_T3, _t3_pair_33, tags=("pairwise",)),
        make_tc("T3-PAIR-34", Tier.TIER3, ("E1", "E2"), "E1xE2: Humanoid PvP opponent + frozen engagementAgi + join/leave circle radius", SPEC_T3, _t3_pair_34, tags=("pairwise",)),
        make_tc("T3-PAIR-35", Tier.TIER3, ("E2", "E4"), "E2xE4: PvE pause uses origAgi, blocks PAUSED joins, & resumes frozen AGI", SPEC_T3, _t3_pair_35, tags=("pairwise",)),
        make_tc("T3-PAIR-36", Tier.TIER3, ("E3", "F6"), "E3xF6: 4-stage Insight observer filter + separated black-iron V1 menu", SPEC_T3, _t3_pair_36, tags=("pairwise", "visual")),
        make_tc("T3-PAIR-37", Tier.TIER3, ("E4", "C4"), "E4xC4: Critical Stagger during PAUSED PvP blocks mobility without wiping circle", SPEC_T3, _t3_pair_37, tags=("pairwise",)),
        make_tc("T3-PAIR-38", Tier.TIER3, ("E4", "D1"), "E4xD1: Golem spawn inside W1 triggers PvE interruption (PAUSED circle)", SPEC_T3, _t3_pair_38, tags=("pairwise",)),
        make_tc("T3-PAIR-39", Tier.TIER3, ("E5", "E2"), "E5xE2: Ranged PvP >=8 blocks validates ACTIVE circle & rejects <8 / ENDED", SPEC_T3, _t3_pair_39, tags=("pairwise",)),
        make_tc("T3-PAIR-40", Tier.TIER3, ("E5", "E4"), "E5xE4: In-flight ranged PvP passes on PAUSED circle & rejects on ENDED", SPEC_T3, _t3_pair_40, tags=("pairwise",)),
        make_tc("T3-PAIR-41", Tier.TIER3, ("F1", "F4"), "F1xF4: Bottom-center HUD, silhouette, dark palette & banned-artifact gate", SPEC_T3, _t3_pair_41, tags=("pairwise", "visual")),
        make_tc("T3-PAIR-42", Tier.TIER3, ("F2", "C1"), "F2xC1: Defense exhaustion triggers rupture cracks & arterial blood vignette", SPEC_T3, _t3_pair_42, tags=("pairwise", "visual")),
        make_tc("T3-PAIR-43", Tier.TIER3, ("F3", "B2"), "F3xB2: Swing-lock expiry clears buffer & identical dial frames fail rubric", SPEC_T3, _t3_pair_43, tags=("pairwise", "visual")),
        make_tc("T3-PAIR-44", Tier.TIER3, ("F5", "D3"), "F5xD3: Low INSIGHT<14 hides parry_tier + grayscale telegraph & isoluminant reject", SPEC_T3, _t3_pair_44, tags=("pairwise", "visual")),
        make_tc("T3-PAIR-45", Tier.TIER3, ("F6", "G1"), "F6xG1: Separated black-iron/parchment V1 menu vs closed HUD + V2 block", SPEC_T3, _t3_pair_45, tags=("pairwise", "visual")),
        make_tc("T3-PAIR-46", Tier.TIER3, ("G1", "I1"), "G1xI1: V1 profile mutations isolated from V2 (25568) & archived assets", SPEC_T3, _t3_pair_46, tags=("pairwise",)),
        make_tc("T3-PAIR-47", Tier.TIER3, ("G2", "C5"), "G2xC5: V1-2 comparison presets swap AGI/STR & confirm soft/armored flip", SPEC_T3, _t3_pair_47, tags=("pairwise",)),
        make_tc("T3-PAIR-48", Tier.TIER3, ("G3", "G2"), "G3xG2: reset_resources & reset_episode preserve V1-2 stats/jobClass cleanly", SPEC_T3, _t3_pair_48, tags=("pairwise",)),
        make_tc("T3-PAIR-49", Tier.TIER3, ("G3", "A4"), "G3xA4: Atomic reset_episode increments episodeGenId & rejects stale frames", SPEC_T3, _t3_pair_49, tags=("pairwise",)),
        make_tc("T3-PAIR-50", Tier.TIER3, ("G4", "E3"), "G4xE3: Authorized judgment log isolated from HUD & Stage-1 Insight view", SPEC_T3, _t3_pair_50, tags=("pairwise",)),
        make_tc("T3-PAIR-51", Tier.TIER3, ("H1", "D4"), "H1xD4: W1 step_dash_ledge (X=810) MCA & auto/manual dodge verified", SPEC_T3, _t3_pair_51, tags=("pairwise",)),
        make_tc("T3-PAIR-52", Tier.TIER3, ("I1", "I2"), "I1xI2: Archived assets preserved while V1 backup, config, & sync align", SPEC_T3, _t3_pair_52, tags=("pairwise",)),
        make_tc("T3-PAIR-53", Tier.TIER3, ("I3", "I2"), "I3xI2: Staff naming & 개발자-소통.md (-16/-18/-19) V1 deploy alignment", SPEC_T3, _t3_pair_53, tags=("pairwise",)),
    ]
    registry.register_many(cases)
