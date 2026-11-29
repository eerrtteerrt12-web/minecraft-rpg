# -*- coding: utf-8 -*-
"""
E2E-3 Tier 1 & Tier 2 Test Suite — Group F (F1..F6: 30 Tier 1 + 30 Tier 2 = 60 cases).
Covers Bottom-Center Clustered Resource HUD & Auto-Fade, Scientist Geometric Lines / Rupture Cracks /
Blood Vignette, Gear Dial & ~0.2s Input Buffer Indicator, Authentic Blade VFX & Zero 6 Banned Artifacts,
3D PvE Telegraph & Grayscale-Safe Symbols, and Target Insight Callout & Separated Black-Iron V1 Menu.
"""

from __future__ import annotations

from pathlib import Path
from typing import Dict, List

import numpy as np
from PIL import Image, ImageDraw

from core.adapter import CombatV1Adapter
from core.models import TestCase, TestResult, Tier, Verdict
from core.rubric_analyzer import (
    _base_courtyard_canvas,
    _draw_compliant_hud,
    _draw_pixel_text,
    _draw_telegraph_scene,
    check_defense_shatter_state,
    check_gear_and_buffer,
    check_hairline_and_cold_lines,
    check_hud_auto_fade,
    check_hud_layout_and_silhouette,
    check_palette_and_banned_artifacts,
    check_pve_telegraph_grayscale,
    check_v1_menu_separation,
)

from cases._helpers_ei import fail_res, is_selftest, make_result, pass_res, propagate_failure

SPEC_F = "ORIGINAL_REQUEST.md R2; TEST_INFRA.md; core/rubric_analyzer.py"


def _save_tmp_png(adapter: CombatV1Adapter, name: str, img: Image.Image) -> Path:
    assert adapter.tmp_root is not None
    d = adapter.tmp_root / "group_f_tmp"
    d.mkdir(parents=True, exist_ok=True)
    p = d / f"{name}.png"
    img.save(p, "PNG")
    return p


def _live_rubric_gate(
    adapter: CombatV1Adapter,
    tid: str,
    fid: str,
    title: str,
    scenario_id: str,
    expected_profile: Dict[str, object],
) -> TestResult:
    tier = 1 if tid.startswith("T1-") else 2
    shot = adapter.capture_or_load_screenshot(scenario_id=scenario_id)
    if not shot.passed:
        return propagate_failure(tid, tier, [fid], title, shot, SPEC_F)

    profile: Dict[str, object] = dict(expected_profile)
    mode = profile.get("mode", "in_combat")

    if mode == "out_of_combat":
        base_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
        if not base_shot.passed:
            return propagate_failure(tid, tier, [fid], title, base_shot, SPEC_F)
        profile["baseline_in_combat"] = base_shot.data["image_path"]
    elif mode == "defense_shatter":
        base_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
        if base_shot.passed:
            profile["baseline_img"] = base_shot.data["image_path"]
        elif base_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, tier, [fid], title, base_shot, SPEC_F)
        else:
            profile["baseline_img"] = None
    elif mode == "gear_buffer":
        base_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
        if not base_shot.passed:
            return propagate_failure(tid, tier, [fid], title, base_shot, SPEC_F)
        profile["active_img"] = base_shot.data["image_path"]
    elif mode == "telegraph_grayscale":
        tier_shots: Dict[str, object] = {}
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
                return propagate_failure(tid, tier, [fid], title, t_shot, SPEC_F)
            else:
                missing_tiers.append(sc_id)
        if missing_tiers:
            return make_result(
                tid,
                tier,
                [fid],
                title,
                Verdict.BLOCKED_UNIMPLEMENTED,
                (
                    "Companion parry-tier live screenshots T4-VIS-05-{unparryable,parryable,heavy} "
                    f"are required for live multi-tier grayscale discrimination (missing: {', '.join(missing_tiers)})"
                ),
                SPEC_F,
            )
        profile["telegraphs_by_tier"] = tier_shots
        early_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-05-early")
        late_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-05-late")
        if early_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, tier, [fid], title, early_shot, SPEC_F)
        if late_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, tier, [fid], title, late_shot, SPEC_F)
        if early_shot.passed and late_shot.passed:
            profile["progress_pair"] = (early_shot.data["image_path"], late_shot.data["image_path"])
    elif mode == "v1_menu_separation":
        closed_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-06-closed")
        if closed_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, tier, [fid], title, closed_shot, SPEC_F)
        if not closed_shot.passed:
            closed_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-01")
            if not closed_shot.passed:
                return propagate_failure(tid, tier, [fid], title, closed_shot, SPEC_F)
        profile["menu_closed_img"] = closed_shot.data["image_path"]
        hi_shot = adapter.capture_or_load_screenshot(scenario_id="T4-VIS-06-high-insight")
        if hi_shot.verdict == Verdict.FAIL:
            return propagate_failure(tid, tier, [fid], title, hi_shot, SPEC_F)
        if hi_shot.passed:
            profile["closed_high_insight_img"] = hi_shot.data["image_path"]

    rub = adapter.run_visual_rubric(
        image_path=Path(shot.data["image_path"]),
        scenario_id=scenario_id,
        expected_profile=profile,
    )
    if not rub.passed:
        return propagate_failure(tid, tier, [fid], title, rub, SPEC_F)
    return pass_res(tid, tier, [fid], title, rub.detail, SPEC_F, rub.data)


# ===========================================================================
# F1 — Bottom-Center Clustered Resource HUD & Auto-Fade
# ===========================================================================

def _t1_f1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F1-01", "Bottom-center clustered HUD ROI density >= 1.5x corner periphery"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-01", {"mode": "in_combat"})
    res = check_hud_layout_and_silhouette(adapter.rubric_fixtures["pos_in_combat"])
    if not res.passed or res.metrics.get("hud_ratio", 0.0) < 1.5:
        return fail_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)


def _t1_f1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F1-02", "Center gameplay viewport remains clear (center_ui_frac <= 0.05)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-01", {"mode": "in_combat"})
    res = check_hud_layout_and_silhouette(adapter.rubric_fixtures["pos_in_combat"])
    if not res.passed or res.metrics.get("center_ui_frac", 1.0) > 0.05:
        return fail_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)


def _t1_f1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F1-03", "3rd-person articulated silhouette detected with >= 2 vertical lobes"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-01", {"mode": "in_combat"})
    res = check_hud_layout_and_silhouette(adapter.rubric_fixtures["pos_in_combat"])
    sil = res.metrics.get("silhouette", {})
    if not res.passed or sil.get("lobe_count", 0) < 2 or sil.get("v_span", 0.0) < 0.14:
        return fail_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)


def _t1_f1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F1-04", "Desaturated dark-fantasy palette tokens (#16181C, #9E8654, #7A161E, #8FAEC4, #B07D38)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-01", {"mode": "in_combat"})
    res = check_palette_and_banned_artifacts(adapter.rubric_fixtures["pos_in_combat"], require_hud_tokens=True)
    if not res.passed or res.metrics.get("mean_hud_s", 1.0) > 0.50 or res.metrics.get("token_cov", 0.0) < 0.55:
        return fail_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)


def _t1_f1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F1-05", "Out-of-combat HUD auto-fades (out_active / in_active <= 0.45)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-02", {"mode": "out_of_combat"})
    res = check_hud_auto_fade(
        adapter.rubric_fixtures["pos_out_of_combat"],
        adapter.rubric_fixtures["pos_in_combat"],
    )
    if not res.passed or res.metrics.get("ratio", 1.0) > 0.45:
        return fail_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F1"], title, res.detail, SPEC_F, res.metrics)


def _t2_f1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F1-01", "Reject non-fading HUD out of combat (in_combat image passed as out_of_combat)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-02", {"mode": "out_of_combat"})
    res = check_hud_auto_fade(
        adapter.rubric_fixtures["pos_in_combat"],
        adapter.rubric_fixtures["pos_in_combat"],
    )
    if res.passed:
        return fail_res(tid, 2, ["F1"], title, "Non-fading HUD falsely passed auto-fade check", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F1"], title, f"Caught non-fading HUD: {res.detail}", SPEC_F, res.metrics)


def _t2_f1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F1-02", "Reject opaque UI panel obstructing center gameplay viewport"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-01", {"mode": "in_combat"})
    blocked = Image.open(adapter.rubric_fixtures["pos_in_combat"]).convert("RGB")
    ImageDraw.Draw(blocked).rectangle([360, 200, 790, 440], fill=(22, 24, 28), outline=(158, 134, 84), width=2)
    res = check_hud_layout_and_silhouette(blocked)
    if res.passed or res.metrics.get("center_ui_frac", 0.0) <= 0.05:
        return fail_res(tid, 2, ["F1"], title, f"Center UI obstruction escaped check: {res.detail}", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F1"], title, f"Caught center UI obstruction: {res.detail}", SPEC_F, res.metrics)


def _t2_f1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F1-03", "Reject missing 3rd-person articulated silhouette (empty background + HUD)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-01", {"mode": "in_combat"})
    blank_scene = Image.new("RGB", (1152, 720), (80, 86, 94))
    hud_only = _draw_compliant_hud(blank_scene)
    res = check_hud_layout_and_silhouette(hud_only)
    if res.passed:
        return fail_res(tid, 2, ["F1"], title, f"HUD without 3rd-person silhouette false-passed: {res.detail}", SPEC_F)
    return pass_res(tid, 2, ["F1"], title, f"Caught missing silhouette: {res.detail}", SPEC_F, res.metrics)


def _t2_f1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F1-04", "Reject corner-cluttered HUD (hud_ratio < 1.5)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-01", {"mode": "in_combat"})
    cluttered = Image.open(adapter.rubric_fixtures["pos_in_combat"]).convert("RGB")
    cd = ImageDraw.Draw(cluttered)
    for box_x0 in (30, 905):
        for row_y in range(24, 120, 8):
            cd.rectangle([box_x0, row_y, box_x0 + 210, row_y + 4], fill=(216, 207, 190), outline=(22, 24, 28), width=1)
    res = check_hud_layout_and_silhouette(cluttered)
    if res.passed or res.metrics.get("hud_ratio", 99.0) >= 1.5:
        return fail_res(tid, 2, ["F1"], title, f"Corner-cluttered HUD false-passed: {res.detail}", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F1"], title, f"Caught corner-cluttered HUD: {res.detail}", SPEC_F, res.metrics)


def _t2_f1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F1-05", "Resolution-invariant layout & 1px silhouette pass at 1920x1080"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F1", title, "T4-VIS-01", {"mode": "in_combat"})
    c1080 = Image.new("RGB", (1920, 1080), (80, 86, 94))
    d1080 = ImageDraw.Draw(c1080)
    d1080.rectangle([490, 830, 850, 875], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
    d1080.rectangle([494, 834, 790, 871], fill=(122, 22, 30))
    d1080.rectangle([1070, 830, 1430, 875], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    d1080.rectangle([1074, 834, 1370, 871], fill=(143, 174, 196))
    d1080.ellipse([930, 500, 990, 560], fill=(22, 24, 28), outline=(140, 145, 150), width=1)
    d1080.polygon([(900, 562), (1020, 562), (1000, 690), (920, 690)], fill=(28, 31, 37), outline=(158, 134, 84))
    d1080.line([(900, 575), (840, 650)], fill=(24, 26, 31), width=18)
    d1080.line([(1020, 575), (1090, 630)], fill=(24, 26, 31), width=18)
    d1080.line([(935, 690), (910, 795)], fill=(22, 24, 28), width=20)
    d1080.line([(985, 690), (1020, 795)], fill=(22, 24, 28), width=20)
    res = check_hud_layout_and_silhouette(c1080)
    if not res.passed:
        return fail_res(tid, 2, ["F1"], title, f"1920x1080 HUD/silhouette failed: {res.detail}", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F1"], title, res.detail, SPEC_F, res.metrics)


# ===========================================================================
# F2 — Scientist Geometric Lines, Rupture Cracks & Blood Vignette
# ===========================================================================

def _t1_f2_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F2-01", "Scientist cold silver-blue (#8FAEC4) geometric lines & <= 2.5px hairline frames"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-01", {"mode": "in_combat"})
    res = check_hairline_and_cold_lines(adapter.rubric_fixtures["pos_in_combat"])
    if not res.passed or res.metrics.get("silver_blue_frac", 0.0) < 0.002:
        return fail_res(tid, 1, ["F2"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F2"], title, res.detail, SPEC_F, res.metrics)


def _t1_f2_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F2-02", "Slim 4px..12px defense/status bars with 1px brass/iron/silver frames pass"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-01", {"mode": "in_combat"})
    for bar_h in (4, 6, 8, 10, 12):
        slim = _base_courtyard_canvas()
        sd = ImageDraw.Draw(slim)
        sd.rectangle([295, 556, 510, 556 + bar_h + 3], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
        sd.rectangle([297, 558, 465, 558 + bar_h - 1], fill=(122, 22, 30))
        sd.rectangle([642, 556, 857, 556 + bar_h + 3], fill=(22, 24, 28), outline=(42, 45, 52), width=1)
        sd.rectangle([644, 558, 822, 558 + bar_h - 1], fill=(143, 174, 196))
        sd.rectangle([642, 596, 857, 596 + bar_h + 3], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
        sd.rectangle([644, 598, 760, 598 + bar_h - 1], fill=(122, 125, 130))
        res = check_hairline_and_cold_lines(slim)
        if not res.passed:
            return fail_res(tid, 1, ["F2"], title, f"Slim {bar_h}px bar failed: {res.detail}", SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F2"], title, "Slim 4..12px bars with 1px frames all passed", SPEC_F)


def _t1_f2_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F2-03", "Defense exhaustion displays fracture rupture cracks on Defense bar"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-03", {"mode": "defense_shatter"})
    res = check_defense_shatter_state(
        adapter.rubric_fixtures["pos_defense_shatter"],
        adapter.rubric_fixtures["pos_in_combat"],
    )
    if not res.passed or res.metrics.get("rupture_transitions", 0) < 12 or res.metrics.get("bright_segs", 0) < 5:
        return fail_res(tid, 1, ["F2"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F2"], title, res.detail, SPEC_F, res.metrics)


def _t1_f2_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F2-04", "Defense exhaustion displays dark arterial (#7A161E) outer-8% edge blood vignette"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-03", {"mode": "defense_shatter"})
    res = check_defense_shatter_state(
        adapter.rubric_fixtures["pos_defense_shatter"],
        adapter.rubric_fixtures["pos_in_combat"],
    )
    if not res.passed or res.metrics.get("edge_crimson", 0.0) < 0.030:
        return fail_res(tid, 1, ["F2"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F2"], title, res.detail, SPEC_F, res.metrics)


def _t1_f2_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F2-05", "Intact 100% full Defense bar with 1px frame & 2px dark gap passes without false merge"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-01", {"mode": "in_combat"})
    def100 = _draw_compliant_hud(_base_courtyard_canvas())
    d = ImageDraw.Draw(def100)
    # Respect E2E-1 caveat: >= 1px #16181C inner margin inside 1px #8FAEC4 border
    d.rectangle([642, 556, 857, 586], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    d.rectangle([645, 559, 854, 583], fill=(143, 174, 196))
    res = check_hairline_and_cold_lines(def100)
    if not res.passed:
        return fail_res(tid, 1, ["F2"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F2"], title, res.detail, SPEC_F, res.metrics)


def _t2_f2_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F2-01", "Reject thick chunky HUD frame (8px brass/silver-blue/iron border)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-01", {"mode": "in_combat"})
    res = check_hairline_and_cold_lines(adapter.rubric_fixtures["neg_thick_hud_frame"])
    if res.passed:
        return fail_res(tid, 2, ["F2"], title, "8px chunky border false-passed hairline check", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F2"], title, f"Caught 8px chunky frame: {res.detail}", SPEC_F, res.metrics)


def _t2_f2_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F2-02", "Reject 4px dark-iron (#2A2D34) border even on 100% full defense bar"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-01", {"mode": "in_combat"})
    full_bad = _draw_compliant_hud(_base_courtyard_canvas())
    fbd = ImageDraw.Draw(full_bad)
    fbd.rectangle([643, 557, 856, 585], fill=(143, 174, 196))
    fbd.rectangle([642, 556, 857, 586], outline=(42, 45, 52), width=4)
    res = check_hairline_and_cold_lines(full_bad)
    if res.passed:
        return fail_res(tid, 2, ["F2"], title, "4px dark-iron border on 100% Defense false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F2"], title, f"Caught 4px dark-iron frame: {res.detail}", SPEC_F, res.metrics)


def _t2_f2_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F2-03", "Reject dark arterial blood vignette when Defense bar is intact (no rupture cracks)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-03", {"mode": "defense_shatter"})
    res = check_defense_shatter_state(
        adapter.rubric_fixtures["neg_vignette_no_shatter"],
        adapter.rubric_fixtures["pos_in_combat"],
    )
    if res.passed:
        return fail_res(tid, 2, ["F2"], title, "Blood vignette without rupture cracks false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F2"], title, f"Caught vignette without shatter: {res.detail}", SPEC_F, res.metrics)


def _t2_f2_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F2-04", "Reject defense shatter state missing outer-8% arterial crimson vignette"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-03", {"mode": "defense_shatter"})
    shatter_no_vig = _base_courtyard_canvas()
    sd = ImageDraw.Draw(shatter_no_vig)
    sd.rectangle([642, 556, 857, 586], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    for seg_x in range(648, 848, 22):
        sd.rectangle([seg_x, 562, seg_x + 10, 580], fill=(143, 174, 196))
        sd.line([(seg_x + 10, 558), (seg_x + 18, 584)], fill=(196, 217, 232), width=1)
    res = check_defense_shatter_state(shatter_no_vig, adapter.rubric_fixtures["pos_in_combat"])
    if res.passed:
        return fail_res(tid, 2, ["F2"], title, "Shatter without blood vignette false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F2"], title, f"Caught missing arterial vignette: {res.detail}", SPEC_F, res.metrics)


def _t2_f2_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F2-05", "Reject HUD missing cold silver-blue geometric lines (silver_blue_frac < 0.002)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F2", title, "T4-VIS-01", {"mode": "in_combat"})
    no_cold = _base_courtyard_canvas()
    nd = ImageDraw.Draw(no_cold)
    nd.rectangle([295, 556, 510, 586], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
    nd.rectangle([298, 559, 472, 583], fill=(122, 22, 30))
    nd.rectangle([642, 556, 857, 586], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
    nd.rectangle([645, 559, 822, 583], fill=(122, 125, 130))
    res = check_hairline_and_cold_lines(no_cold)
    if res.passed:
        return fail_res(tid, 2, ["F2"], title, "HUD stripped of #8FAEC4 silver-blue lines false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F2"], title, f"Caught missing cold silver-blue lines: {res.detail}", SPEC_F, res.metrics)


# ===========================================================================
# F3 — Gear Dial/Notches (0-3) & ~0.2s Input Buffer Indicator
# ===========================================================================

def _t1_f3_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F3-01", "Center dial renders >= 3 distinct forged metal notches (0..3)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    res = check_gear_and_buffer(
        adapter.rubric_fixtures["pos_in_combat"],
        adapter.rubric_fixtures["pos_buffer_active"],
    )
    if not res.passed or res.metrics.get("notch_clusters", 0) < 3:
        return fail_res(tid, 1, ["F3"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F3"], title, res.detail, SPEC_F, res.metrics)


def _t1_f3_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F3-02", "~0.2s buffered target gear produces distinct secondary dial highlight (>= 0.015 diff)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    res = check_gear_and_buffer(
        adapter.rubric_fixtures["pos_in_combat"],
        adapter.rubric_fixtures["pos_buffer_active"],
    )
    if not res.passed or res.metrics.get("buffer_changed_frac", 0.0) < 0.015:
        return fail_res(tid, 1, ["F3"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F3"], title, res.detail, SPEC_F, res.metrics)


def _t1_f3_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F3-03", "Dial uses weathered brass (#9E8654) & silver-blue (#8FAEC4) tokens inside dark iron"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    rub = adapter.run_visual_rubric(
        image_path=adapter.rubric_fixtures["pos_buffer_active"],
        scenario_id="T1-F3-03",
        expected_profile={"mode": "gear_buffer", "active_img": adapter.rubric_fixtures["pos_in_combat"]},
    )
    if not rub.passed:
        return fail_res(tid, 1, ["F3"], title, rub.detail, SPEC_F, rub.data)
    return pass_res(tid, 1, ["F3"], title, rub.detail, SPEC_F, rub.data)


def _t1_f3_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F3-04", "Gear dial notches remain inside HUD_CENTER_DIAL_ROI without encroaching center viewport"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    lay = check_hud_layout_and_silhouette(adapter.rubric_fixtures["pos_buffer_active"])
    gb = check_gear_and_buffer(adapter.rubric_fixtures["pos_in_combat"], adapter.rubric_fixtures["pos_buffer_active"])
    if not lay.passed or not gb.passed or lay.metrics.get("center_ui_frac", 1.0) > 0.05:
        return fail_res(tid, 1, ["F3"], title, f"layout={lay.detail}, dial={gb.detail}", SPEC_F)
    return pass_res(tid, 1, ["F3"], title, f"{gb.detail}; center_ui_frac={lay.metrics['center_ui_frac']}", SPEC_F)


def _t1_f3_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F3-05", "Re-confirming active gear clears buffered secondary indicator back to baseline"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    cleared = _draw_compliant_hud(_base_courtyard_canvas(), buffered=False)
    base_arr = np.asarray(Image.open(adapter.rubric_fixtures["pos_in_combat"]).convert("RGB"), dtype=np.float32)
    clr_arr = np.asarray(cleared, dtype=np.float32)
    max_diff = float(np.max(np.abs(base_arr - clr_arr)))
    if max_diff > 1e-3:
        return fail_res(tid, 1, ["F3"], title, f"Cleared dial did not match baseline (max_diff={max_diff})", SPEC_F)
    return pass_res(tid, 1, ["F3"], title, "Buffered dial indicator cleanly reverts to active baseline", SPEC_F)


def _t2_f3_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F3-01", "Reject identical active vs buffered dial images (buffer_changed_frac == 0)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    res = check_gear_and_buffer(
        adapter.rubric_fixtures["pos_in_combat"],
        adapter.rubric_fixtures["pos_in_combat"],
    )
    if res.passed:
        return fail_res(tid, 2, ["F3"], title, "Identical active/buffered dial false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F3"], title, f"Caught zero buffer diff: {res.detail}", SPEC_F, res.metrics)


def _t2_f3_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F3-02", "Reject dial missing forged tier notches (notch_clusters < 3)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    blank_dial = _base_courtyard_canvas()
    ImageDraw.Draw(blank_dial).ellipse([534, 546, 618, 630], fill=(22, 24, 28), outline=(42, 45, 52), width=1)
    res = check_gear_and_buffer(blank_dial, adapter.rubric_fixtures["pos_buffer_active"])
    if res.passed:
        return fail_res(tid, 2, ["F3"], title, "Blank dial with 0 notches false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F3"], title, f"Caught missing notches: {res.detail}", SPEC_F, res.metrics)


def _t2_f3_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F3-03", "Reject high-saturation neon buffer highlight on dial"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    neon_dial = Image.open(adapter.rubric_fixtures["pos_buffer_active"]).convert("RGB")
    ImageDraw.Draw(neon_dial).ellipse([534, 546, 618, 630], fill=(255, 10, 220), outline=(0, 255, 255), width=4)
    p = _save_tmp_png(adapter, "neg_neon_dial", neon_dial)
    rub = adapter.run_visual_rubric(
        image_path=p,
        scenario_id="T2-F3-03",
        expected_profile={"mode": "gear_buffer", "active_img": adapter.rubric_fixtures["pos_in_combat"]},
    )
    if rub.passed:
        return fail_res(tid, 2, ["F3"], title, "Neon dial buffer false-passed", SPEC_F, rub.data)
    return pass_res(tid, 2, ["F3"], title, f"Caught neon dial buffer: {rub.detail}", SPEC_F, rub.data)


def _t2_f3_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F3-04", "Reject dial buffer indicator placed outside HUD_CENTER_DIAL_ROI"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    off_dial = Image.open(adapter.rubric_fixtures["pos_in_combat"]).convert("RGB")
    # Put change outside HUD_CENTER_DIAL_ROI (x: 518..634, y: 533..648)
    ImageDraw.Draw(off_dial).rectangle([240, 560, 270, 590], fill=(196, 217, 232))
    res = check_gear_and_buffer(adapter.rubric_fixtures["pos_in_combat"], off_dial)
    if res.passed:
        return fail_res(tid, 2, ["F3"], title, "Out-of-ROI dial buffer indicator false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F3"], title, f"Caught out-of-ROI buffer change: {res.detail}", SPEC_F, res.metrics)


def _t2_f3_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F3-05", "Reject dial with only 1-2 notches (missing gear 0..3 completeness)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F3", title, "T4-VIS-04", {"mode": "gear_buffer"})
    two_notch = _base_courtyard_canvas()
    td = ImageDraw.Draw(two_notch)
    td.ellipse([534, 546, 618, 630], fill=(22, 24, 28), outline=(42, 45, 52), width=1)
    td.rectangle([538, 582, 546, 590], fill=(158, 134, 84))
    td.rectangle([595, 554, 603, 562], fill=(143, 174, 196))
    res = check_gear_and_buffer(two_notch, adapter.rubric_fixtures["pos_buffer_active"])
    if res.passed or res.metrics.get("notch_clusters", 99) >= 3:
        return fail_res(tid, 2, ["F3"], title, f"2-notch dial false-passed: {res.detail}", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F3"], title, f"Caught incomplete 2-notch dial: {res.detail}", SPEC_F, res.metrics)


# ===========================================================================
# F4 — Air Refraction, Blade-Tip Silver Glint, Forge Sparks & Hitstop
# ===========================================================================

def _t1_f4_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F4-01", "Compliant <=2-3px #C4D9E8 blade-tip silver glint & #8FAEC4 air refraction pass"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    res = check_palette_and_banned_artifacts(adapter.rubric_fixtures["pos_in_combat"])
    if not res.passed or res.metrics.get("banned_neon_ribbon"):
        return fail_res(tid, 1, ["F4"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F4"], title, res.detail, SPEC_F, res.metrics)


def _t1_f4_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F4-02", "#D89040 / (240,200,120) forge sparks & courtyard torches pass without false trigger"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    sparks = Image.open(adapter.rubric_fixtures["pos_in_combat"]).convert("RGB")
    sd = ImageDraw.Draw(sparks)
    for sx, sy in [(430, 230), (446, 242), (460, 224), (475, 250)]:
        sd.polygon([(sx + 4, sy), (sx + 8, sy + 5), (sx + 6, sy + 12), (sx + 1, sy + 12), (sx, sy + 5)], fill=(216, 144, 64))
        sd.polygon([(sx + 4, sy + 3), (sx + 6, sy + 6), (sx + 5, sy + 9), (sx + 2, sy + 9)], fill=(240, 200, 120))
    res = check_palette_and_banned_artifacts(sparks)
    if not res.passed or res.metrics.get("banned_floating_numbers"):
        return fail_res(tid, 1, ["F4"], title, f"Forge sparks/torches false-triggered: {res.detail}", SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F4"], title, "Forge sparks & #D89040 torches passed cleanly", SPEC_F, res.metrics)


def _t1_f4_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F4-03", "Hitstop / discrete clash VFX emits without vanilla full-body red damage flash"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    clash = Image.open(adapter.rubric_fixtures["pos_in_combat"]).convert("RGB")
    cd = ImageDraw.Draw(clash)
    cd.line([(650, 320), (664, 306)], fill=(216, 144, 64), width=2)
    cd.line([(652, 306), (666, 320)], fill=(196, 217, 232), width=2)
    res = check_palette_and_banned_artifacts(clash)
    if not res.passed or res.metrics.get("banned_vanilla_red_flash"):
        return fail_res(tid, 1, ["F4"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F4"], title, "Discrete clash sparks passed without red flash", SPEC_F, res.metrics)


def _t1_f4_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F4-04", "Dark-slate & oak-plank combat scenes pass palette & artifact checks"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    oak = _base_courtyard_canvas()
    od = ImageDraw.Draw(oak)
    for ox in range(0, 1152, 40):
        od.rectangle([ox, 320, ox + 38, 720], fill=(118, 86, 50), outline=(72, 52, 30), width=1)
    oak_hud = _draw_compliant_hud(oak)
    res = check_palette_and_banned_artifacts(oak_hud)
    if not res.passed:
        return fail_res(tid, 1, ["F4"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F4"], title, "Oak-plank floor combat scene passed all artifact gates", SPEC_F, res.metrics)


def _t1_f4_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F4-05", "Bright-core wooden-stick torches over mid-tone stone do not false-trigger floating numbers"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    wt = _draw_compliant_hud(_base_courtyard_canvas())
    wtd = ImageDraw.Draw(wt)
    wtd.rectangle([280, 120, 620, 320], fill=(115, 115, 115))
    for tx in (340, 375, 410, 445):
        wtd.rectangle([tx + 2, 190, tx + 6, 220], fill=(104, 72, 40))
        wtd.rectangle([tx, 174, tx + 8, 190], fill=(216, 144, 64))
        wtd.rectangle([tx + 2, 177, tx + 6, 185], fill=(255, 240, 180))
    res = check_palette_and_banned_artifacts(wt)
    if not res.passed or res.metrics.get("banned_floating_numbers"):
        return fail_res(tid, 1, ["F4"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F4"], title, "Wooden torches on stone did not false-trigger floating numbers", SPEC_F, res.metrics)


def _t2_f4_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F4-01", "Reject Banned #1: Thick & subtle neon slash ribbons (purple, cyan, hotpink, blue, yellow)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    r0 = check_palette_and_banned_artifacts(adapter.rubric_fixtures["neg_neon_ribbon"])
    if r0.passed or not r0.metrics.get("banned_neon_ribbon"):
        return fail_res(tid, 2, ["F4"], title, f"neg_neon_ribbon evaded detector: {r0.detail}", SPEC_F)
    base = Image.open(adapter.rubric_fixtures["pos_in_combat"]).convert("RGB")
    for label, col, w_px in (("4px_purple", (210, 110, 255), 4), ("7px_cyan", (140, 245, 255), 7), ("14px_hotpink", (255, 80, 150), 14)):
        im = base.copy()
        ImageDraw.Draw(im).line([(420, 260), (880, 420)], fill=col, width=w_px)
        r = check_palette_and_banned_artifacts(im)
        if r.passed or not r.metrics.get("banned_neon_ribbon"):
            return fail_res(tid, 2, ["F4"], title, f"Subtle neon ribbon '{label}' evaded detector", SPEC_F)
    return pass_res(tid, 2, ["F4"], title, "Thick and subtle neon ribbons caught reliably", SPEC_F)


def _t2_f4_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F4-02", "Reject Banned #2: High-saturation rainbow gradient pixel HUD bars"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    res = check_palette_and_banned_artifacts(adapter.rubric_fixtures["neg_rainbow_hud"])
    if res.passed or not res.metrics.get("banned_rainbow_hud"):
        return fail_res(tid, 2, ["F4"], title, f"Rainbow HUD evaded detector: {res.detail}", SPEC_F)
    return pass_res(tid, 2, ["F4"], title, f"Caught rainbow HUD: {res.detail}", SPEC_F, res.metrics)


def _t2_f4_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F4-03", "Reject Banned #3: Floating arcade damage numbers (shadowed & shadowless)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    r0 = check_palette_and_banned_artifacts(adapter.rubric_fixtures["neg_floating_numbers"])
    if r0.passed or not r0.metrics.get("banned_floating_numbers"):
        return fail_res(tid, 2, ["F4"], title, f"neg_floating_numbers evaded detector: {r0.detail}", SPEC_F)
    for label, col in (("red_sl", (255, 60, 60)), ("green_sl", (80, 255, 80)), ("yellow_sl", (255, 200, 40)), ("white_sl", (255, 255, 255))):
        im = _draw_compliant_hud(_base_courtyard_canvas())
        d = ImageDraw.Draw(im)
        d.rectangle([280, 120, 620, 320], fill=(115, 115, 115))
        _draw_pixel_text(d, 330, 165, "6.6 12.4", fill=col, scale=3, shadow=None)
        r = check_palette_and_banned_artifacts(im)
        if r.passed or not r.metrics.get("banned_floating_numbers"):
            return fail_res(tid, 2, ["F4"], title, f"Shadowless floating number '{label}' evaded detector", SPEC_F)
    return pass_res(tid, 2, ["F4"], title, "Shadowed and shadowless floating damage numbers caught", SPEC_F)


def _t2_f4_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F4-04", "Reject Banned #4: Chat & actionbar DPS spam overlays"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    res = check_palette_and_banned_artifacts(adapter.rubric_fixtures["neg_chat_dps"])
    if res.passed or not res.metrics.get("banned_chat_dps"):
        return fail_res(tid, 2, ["F4"], title, f"Chat DPS spam evaded detector: {res.detail}", SPEC_F)
    return pass_res(tid, 2, ["F4"], title, f"Caught chat/actionbar DPS spam: {res.detail}", SPEC_F, res.metrics)


def _t2_f4_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F4-05", "Reject Banned #5 & #6: Chunky white bullseye lock-on reticle & vanilla full-body red flash"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F4", title, "T4-VIS-01", {"mode": "in_combat"})
    rb = check_palette_and_banned_artifacts(adapter.rubric_fixtures["neg_white_bullseye"])
    rf = check_palette_and_banned_artifacts(adapter.rubric_fixtures["neg_vanilla_red_flash"])
    if rb.passed or not rb.metrics.get("banned_white_bullseye") or rf.passed or not rf.metrics.get("banned_vanilla_red_flash"):
        return fail_res(tid, 2, ["F4"], title, f"Bullseye={rb.detail}, RedFlash={rf.detail}", SPEC_F)
    return pass_res(tid, 2, ["F4"], title, "White bullseye and vanilla red flash both caught", SPEC_F)


# ===========================================================================
# F5 — Space-Cleaving 3D PvE Telegraph & Grayscale-Safe Symbols
# ===========================================================================

def _t1_f5_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F5-01", "3-tier PvE telegraphs (unparryable_x, parryable_diamond, heavy_triple_bar) distinct in grayscale (L)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    fx = adapter.rubric_fixtures
    res = check_pve_telegraph_grayscale(
        {"unparryable": fx["pos_telegraph_unparryable"], "parryable": fx["pos_telegraph_parryable"], "heavy_gear_3": fx["pos_telegraph_heavy_gear_3"]}
    )
    if not res.passed:
        return fail_res(tid, 1, ["F5"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F5"], title, res.detail, SPEC_F, res.metrics)


def _t1_f5_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F5-02", "Inward-converging time fill increases measurably from early (0.25) to late (0.80) prep"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    fx = adapter.rubric_fixtures
    res = check_pve_telegraph_grayscale(
        {"unparryable": fx["pos_telegraph_unparryable"], "parryable": fx["pos_telegraph_parryable"]},
        progress_pair=(fx["pos_telegraph_early"], fx["pos_telegraph_late"]),
    )
    if not res.passed or res.metrics.get("fill_delta", 0.0) < 0.02:
        return fail_res(tid, 1, ["F5"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F5"], title, res.detail, SPEC_F, res.metrics)


def _t1_f5_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F5-03", "Space-cleaving outer ash-gray/ink/parchment contour satisfies contour_ok & min_contrast_L >= 25.0"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    fx = adapter.rubric_fixtures
    res = check_pve_telegraph_grayscale(
        {"unparryable": fx["pos_telegraph_unparryable"], "heavy_gear_3": fx["pos_telegraph_heavy_gear_3"]}
    )
    if not res.passed or not res.metrics.get("contour_ok") or res.metrics.get("min_contrast_L", 0.0) < 25.0:
        return fail_res(tid, 1, ["F5"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F5"], title, res.detail, SPEC_F, res.metrics)


def _t1_f5_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F5-04", "Scaled 1920x1080 and thin-stroke 1920x1080 3-tier telegraphs pass grayscale rubric"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    tele_1080 = {
        "unparryable": _draw_telegraph_scene("unparryable_x", 0.55).resize((1920, 1080), Image.Resampling.BILINEAR),
        "parryable": _draw_telegraph_scene("parryable_diamond", 0.55).resize((1920, 1080), Image.Resampling.BILINEAR),
        "heavy_gear_3": _draw_telegraph_scene("heavy_triple_bar", 0.55).resize((1920, 1080), Image.Resampling.BILINEAR),
    }
    res = check_pve_telegraph_grayscale(tele_1080)
    if not res.passed:
        return fail_res(tid, 1, ["F5"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F5"], title, res.detail, SPEC_F, res.metrics)


def _t1_f5_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F5-05", "run_visual_rubric(mode='telegraph_grayscale') aggregates contour, coherence, fill, and tier checks"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    fx = adapter.rubric_fixtures
    rub = adapter.run_visual_rubric(
        image_path=fx["pos_telegraph_parryable"],
        scenario_id="T1-F5-05",
        expected_profile={
            "mode": "telegraph_grayscale",
            "telegraphs_by_tier": {
                "unparryable": fx["pos_telegraph_unparryable"],
                "parryable": fx["pos_telegraph_parryable"],
                "heavy_gear_3": fx["pos_telegraph_heavy_gear_3"],
            },
            "progress_pair": (fx["pos_telegraph_early"], fx["pos_telegraph_late"]),
        },
    )
    if not rub.passed:
        return fail_res(tid, 1, ["F5"], title, rub.detail, SPEC_F, rub.data)
    return pass_res(tid, 1, ["F5"], title, rub.detail, SPEC_F, rub.data)


def _t2_f5_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F5-01", "Reject isoluminant color-only parry tiers ((136,68,68) vs (43,119,43) identical diamond)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    fx = adapter.rubric_fixtures
    res = check_pve_telegraph_grayscale({"tier_a": fx["neg_telegraph_iso_a"], "tier_b": fx["neg_telegraph_iso_b"]})
    if res.passed:
        return fail_res(tid, 2, ["F5"], title, "Isoluminant color-only telegraphs false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F5"], title, f"Caught isoluminant telegraphs: {res.detail}", SPEC_F, res.metrics)


def _t2_f5_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F5-02", "Reject static/reversed fill (late passed before early, fill_delta <= 0)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    fx = adapter.rubric_fixtures
    res = check_pve_telegraph_grayscale(
        {"unparryable": fx["pos_telegraph_unparryable"], "parryable": fx["pos_telegraph_parryable"]},
        progress_pair=(fx["pos_telegraph_late"], fx["pos_telegraph_early"]),
    )
    if res.passed:
        return fail_res(tid, 2, ["F5"], title, "Reversed fill progress_pair false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F5"], title, f"Caught reversed fill delta: {res.detail}", SPEC_F, res.metrics)


def _t2_f5_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F5-03", "Reject fewer than 2 parry tiers supplied to grayscale telegraph check"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    res = check_pve_telegraph_grayscale({"only_one": adapter.rubric_fixtures["pos_telegraph_parryable"]})
    if res.passed:
        return fail_res(tid, 2, ["F5"], title, "Single-tier telegraph check false-passed", SPEC_F)
    return pass_res(tid, 2, ["F5"], title, f"Caught <2 parry tiers: {res.detail}", SPEC_F)


def _t2_f5_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F5-04", "Reject random full-frame RGB noise masquerading as distinct telegraphs"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    rng = np.random.default_rng(101)
    na = Image.fromarray(rng.integers(0, 256, (720, 1152, 3), dtype=np.uint8))
    nb = Image.fromarray(rng.integers(0, 256, (720, 1152, 3), dtype=np.uint8))
    res = check_pve_telegraph_grayscale({"tier_a": na, "tier_b": nb})
    if res.passed:
        return fail_res(tid, 2, ["F5"], title, "Random full-frame RGB noise false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F5"], title, f"Caught random RGB noise: {res.detail}", SPEC_F, res.metrics)


def _t2_f5_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F5-05", "Reject 2x2 sparse (15% density) random RGB noise telegraph"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F5", title, "T4-VIS-05", {"mode": "telegraph_grayscale"})
    rng = np.random.default_rng(202)
    sparse_imgs = {}
    for k in ("tier_a", "tier_b"):
        arr = np.full((360, 576, 3), np.array([82, 86, 92], dtype=np.uint8), dtype=np.uint8)
        m = rng.random((360, 576)) < 0.15
        arr[m] = rng.integers(0, 256, (int(np.sum(m)), 3), dtype=np.uint8)
        sparse_imgs[k] = Image.fromarray(np.repeat(np.repeat(arr, 2, axis=0), 2, axis=1), mode="RGB")
    res = check_pve_telegraph_grayscale(sparse_imgs)
    if res.passed:
        return fail_res(tid, 2, ["F5"], title, "2x2 sparse random noise false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F5"], title, f"Caught 2x2 sparse RGB noise: {res.detail}", SPEC_F, res.metrics)


# ===========================================================================
# F6 — Minimal Target Insight Callout & Separated Black-Iron V1 Menu
# ===========================================================================

def _t1_f6_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F6-01", "Open V1 diagnostic menu uses separated #16181C black-iron & #D8CFBE parchment palette"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    fx = adapter.rubric_fixtures
    res = check_v1_menu_separation(fx["pos_v1_menu_open"], fx["pos_v1_menu_closed_low_insight"])
    if not res.passed or res.metrics.get("open_parchment", 0.0) < 0.14 or res.metrics.get("open_iron", 0.0) < 0.04:
        return fail_res(tid, 1, ["F6"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F6"], title, res.detail, SPEC_F, res.metrics)


def _t1_f6_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F6-02", "Closed V1 menu leaves gameplay viewport completely free of parchment/menu overlay"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    fx = adapter.rubric_fixtures
    res = check_v1_menu_separation(fx["pos_v1_menu_open"], fx["pos_v1_menu_closed_low_insight"])
    if not res.passed or res.metrics.get("closed_parchment", 1.0) > 0.025:
        return fail_res(tid, 1, ["F6"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F6"], title, res.detail, SPEC_F, res.metrics)


def _t1_f6_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F6-03", "High-Insight minimal target callout updates closed gameplay HUD (insight_hud_diff >= 0.005)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    fx = adapter.rubric_fixtures
    res = check_v1_menu_separation(
        fx["pos_v1_menu_open"],
        fx["pos_v1_menu_closed_low_insight"],
        fx["pos_v1_menu_closed_high_insight"],
    )
    if not res.passed or res.metrics.get("insight_hud_diff", 0.0) < 0.005:
        return fail_res(tid, 1, ["F6"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F6"], title, res.detail, SPEC_F, res.metrics)


def _t1_f6_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F6-04", "Closed high-Insight gameplay HUD passes palette & artifact checks with zero banned artifacts"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    res = check_palette_and_banned_artifacts(adapter.rubric_fixtures["pos_v1_menu_closed_high_insight"])
    if not res.passed:
        return fail_res(tid, 1, ["F6"], title, res.detail, SPEC_F, res.metrics)
    return pass_res(tid, 1, ["F6"], title, res.detail, SPEC_F, res.metrics)


def _t1_f6_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-F6-05", "Observer-filtered callout matches E3 stage visibility inside HUD margin without raw DPS spam"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    v1 = adapter.query_insight_view(observer_insight=10.0)
    v4 = adapter.query_insight_view(observer_insight=30.0)
    if "preparingSkillId" in v1.data or "preparingSkillId" not in v4.data:
        return fail_res(tid, 1, ["F6"], title, f"Insight stage alignment mismatch: v1={v1.data}, v4={v4.data}", SPEC_F)
    rub = adapter.run_visual_rubric(
        image_path=adapter.rubric_fixtures["pos_v1_menu_open"],
        scenario_id="T1-F6-05",
        expected_profile={
            "mode": "v1_menu_separation",
            "menu_closed_img": adapter.rubric_fixtures["pos_v1_menu_closed_low_insight"],
            "closed_high_insight_img": adapter.rubric_fixtures["pos_v1_menu_closed_high_insight"],
        },
    )
    if not rub.passed:
        return fail_res(tid, 1, ["F6"], title, rub.detail, SPEC_F, rub.data)
    return pass_res(tid, 1, ["F6"], title, "E3-aligned HUD callout + V1 menu separation verified", SPEC_F, rub.data)


def _t2_f6_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F6-01", "Reject V1 menu parchment panel lingering when menu is marked closed"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    fx = adapter.rubric_fixtures
    res = check_v1_menu_separation(fx["pos_v1_menu_open"], fx["pos_v1_menu_open"])
    if res.passed:
        return fail_res(tid, 2, ["F6"], title, "Open menu parchment leaked into closed state without failing", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F6"], title, f"Caught parchment leak in closed state: {res.detail}", SPEC_F, res.metrics)


def _t2_f6_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F6-02", "Reject V1 menu lacking black-iron & parchment visual separation (same as gameplay HUD)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    fx = adapter.rubric_fixtures
    res = check_v1_menu_separation(fx["pos_in_combat"], fx["pos_v1_menu_closed_low_insight"])
    if res.passed:
        return fail_res(tid, 2, ["F6"], title, "Unseparated HUD passed as V1 diagnostic menu", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F6"], title, f"Caught missing V1 menu separation: {res.detail}", SPEC_F, res.metrics)


def _t2_f6_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F6-03", "Reject closed-HUD insight check if high-Insight produces zero HUD change"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    fx = adapter.rubric_fixtures
    res = check_v1_menu_separation(
        fx["pos_v1_menu_open"],
        fx["pos_v1_menu_closed_low_insight"],
        fx["pos_v1_menu_closed_low_insight"],
    )
    if res.passed:
        return fail_res(tid, 2, ["F6"], title, "Zero HUD insight diff false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F6"], title, f"Caught static closed HUD on high Insight: {res.detail}", SPEC_F, res.metrics)


def _t2_f6_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F6-04", "Reject high-Insight gameplay HUD if parchment menu remains open (hi_parchment > 0.025)"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    fx = adapter.rubric_fixtures
    res = check_v1_menu_separation(
        fx["pos_v1_menu_open"],
        fx["pos_v1_menu_closed_low_insight"],
        fx["pos_v1_menu_open"],
    )
    if res.passed:
        return fail_res(tid, 2, ["F6"], title, "Open parchment menu passed as high-Insight closed HUD", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F6"], title, f"Caught parchment leak in high-Insight HUD: {res.detail}", SPEC_F, res.metrics)


def _t2_f6_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-F6-05", "Reject V1 diagnostic menu rendered with neon rainbow colors instead of black-iron/parchment"
    if not is_selftest(adapter):
        return _live_rubric_gate(adapter, tid, "F6", title, "T4-VIS-06", {"mode": "v1_menu_separation"})
    neon_menu = Image.open(adapter.rubric_fixtures["pos_in_combat"]).convert("RGB")
    nd = ImageDraw.Draw(neon_menu)
    nd.rectangle([220, 105, 932, 505], fill=(255, 20, 200), outline=(0, 255, 255), width=4)
    res = check_v1_menu_separation(neon_menu, adapter.rubric_fixtures["pos_v1_menu_closed_low_insight"])
    if res.passed:
        return fail_res(tid, 2, ["F6"], title, "Neon V1 diagnostic menu false-passed", SPEC_F, res.metrics)
    return pass_res(tid, 2, ["F6"], title, f"Caught neon V1 menu: {res.detail}", SPEC_F, res.metrics)


def register_tests(registry) -> None:
    cases: List[TestCase] = [
        # F1
        TestCase("T1-F1-01", Tier.TIER1, ("F1",), "Bottom-center clustered HUD ROI density >= 1.5x corner periphery", SPEC_F, _t1_f1_01, tags=("group_f", "visual")),
        TestCase("T1-F1-02", Tier.TIER1, ("F1",), "Center gameplay viewport remains clear (center_ui_frac <= 0.05)", SPEC_F, _t1_f1_02, tags=("group_f", "visual")),
        TestCase("T1-F1-03", Tier.TIER1, ("F1",), "3rd-person articulated silhouette detected with >= 2 vertical lobes", SPEC_F, _t1_f1_03, tags=("group_f", "visual")),
        TestCase("T1-F1-04", Tier.TIER1, ("F1",), "Desaturated dark-fantasy palette tokens (#16181C, #9E8654, #7A161E, #8FAEC4, #B07D38)", SPEC_F, _t1_f1_04, tags=("group_f", "visual")),
        TestCase("T1-F1-05", Tier.TIER1, ("F1",), "Out-of-combat HUD auto-fades (out_active / in_active <= 0.45)", SPEC_F, _t1_f1_05, tags=("group_f", "visual")),
        TestCase("T2-F1-01", Tier.TIER2, ("F1",), "Reject non-fading HUD out of combat", SPEC_F, _t2_f1_01, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F1-02", Tier.TIER2, ("F1",), "Reject opaque UI panel obstructing center gameplay viewport", SPEC_F, _t2_f1_02, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F1-03", Tier.TIER2, ("F1",), "Reject missing 3rd-person articulated silhouette", SPEC_F, _t2_f1_03, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F1-04", Tier.TIER2, ("F1",), "Reject corner-cluttered HUD (hud_ratio < 1.5)", SPEC_F, _t2_f1_04, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F1-05", Tier.TIER2, ("F1",), "Resolution-invariant layout & 1px silhouette pass at 1920x1080", SPEC_F, _t2_f1_05, tags=("group_f", "bva")),
        # F2
        TestCase("T1-F2-01", Tier.TIER1, ("F2",), "Scientist cold silver-blue (#8FAEC4) geometric lines & <= 2.5px hairline frames", SPEC_F, _t1_f2_01, tags=("group_f", "visual")),
        TestCase("T1-F2-02", Tier.TIER1, ("F2",), "Slim 4px..12px defense/status bars with 1px brass/iron/silver frames pass", SPEC_F, _t1_f2_02, tags=("group_f", "visual")),
        TestCase("T1-F2-03", Tier.TIER1, ("F2",), "Defense exhaustion displays fracture rupture cracks on Defense bar", SPEC_F, _t1_f2_03, tags=("group_f", "visual")),
        TestCase("T1-F2-04", Tier.TIER1, ("F2",), "Defense exhaustion displays dark arterial (#7A161E) outer-8% edge blood vignette", SPEC_F, _t1_f2_04, tags=("group_f", "visual")),
        TestCase("T1-F2-05", Tier.TIER1, ("F2",), "Intact 100% full Defense bar with 1px frame & 2px dark gap passes", SPEC_F, _t1_f2_05, tags=("group_f", "visual")),
        TestCase("T2-F2-01", Tier.TIER2, ("F2",), "Reject thick chunky HUD frame (8px border)", SPEC_F, _t2_f2_01, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F2-02", Tier.TIER2, ("F2",), "Reject 4px dark-iron (#2A2D34) border even on 100% full defense bar", SPEC_F, _t2_f2_02, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F2-03", Tier.TIER2, ("F2",), "Reject dark arterial blood vignette when Defense bar is intact", SPEC_F, _t2_f2_03, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F2-04", Tier.TIER2, ("F2",), "Reject defense shatter state missing outer-8% arterial crimson vignette", SPEC_F, _t2_f2_04, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F2-05", Tier.TIER2, ("F2",), "Reject HUD missing cold silver-blue geometric lines", SPEC_F, _t2_f2_05, tags=("group_f", "negative"), negative=True),
        # F3
        TestCase("T1-F3-01", Tier.TIER1, ("F3",), "Center dial renders >= 3 distinct forged metal notches (0..3)", SPEC_F, _t1_f3_01, tags=("group_f", "visual")),
        TestCase("T1-F3-02", Tier.TIER1, ("F3",), "~0.2s buffered target gear produces distinct secondary dial highlight", SPEC_F, _t1_f3_02, tags=("group_f", "visual")),
        TestCase("T1-F3-03", Tier.TIER1, ("F3",), "Dial uses weathered brass (#9E8654) & silver-blue (#8FAEC4) tokens inside dark iron", SPEC_F, _t1_f3_03, tags=("group_f", "visual")),
        TestCase("T1-F3-04", Tier.TIER1, ("F3",), "Gear dial notches remain inside HUD_CENTER_DIAL_ROI without encroaching center viewport", SPEC_F, _t1_f3_04, tags=("group_f", "visual")),
        TestCase("T1-F3-05", Tier.TIER1, ("F3",), "Re-confirming active gear clears buffered secondary indicator back to baseline", SPEC_F, _t1_f3_05, tags=("group_f", "visual")),
        TestCase("T2-F3-01", Tier.TIER2, ("F3",), "Reject identical active vs buffered dial images", SPEC_F, _t2_f3_01, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F3-02", Tier.TIER2, ("F3",), "Reject dial missing forged tier notches", SPEC_F, _t2_f3_02, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F3-03", Tier.TIER2, ("F3",), "Reject high-saturation neon buffer highlight on dial", SPEC_F, _t2_f3_03, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F3-04", Tier.TIER2, ("F3",), "Reject dial buffer indicator placed outside HUD_CENTER_DIAL_ROI", SPEC_F, _t2_f3_04, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F3-05", Tier.TIER2, ("F3",), "Reject dial with only 1-2 notches (missing gear 0..3 completeness)", SPEC_F, _t2_f3_05, tags=("group_f", "negative"), negative=True),
        # F4
        TestCase("T1-F4-01", Tier.TIER1, ("F4",), "Compliant <=2-3px #C4D9E8 blade-tip silver glint & #8FAEC4 air refraction pass", SPEC_F, _t1_f4_01, tags=("group_f", "visual")),
        TestCase("T1-F4-02", Tier.TIER1, ("F4",), "#D89040 / (240,200,120) forge sparks & courtyard torches pass without false trigger", SPEC_F, _t1_f4_02, tags=("group_f", "visual")),
        TestCase("T1-F4-03", Tier.TIER1, ("F4",), "Hitstop / discrete clash VFX emits without vanilla full-body red damage flash", SPEC_F, _t1_f4_03, tags=("group_f", "visual")),
        TestCase("T1-F4-04", Tier.TIER1, ("F4",), "Dark-slate & oak-plank combat scenes pass palette & artifact checks", SPEC_F, _t1_f4_04, tags=("group_f", "visual")),
        TestCase("T1-F4-05", Tier.TIER1, ("F4",), "Bright-core wooden-stick torches over stone do not false-trigger floating numbers", SPEC_F, _t1_f4_05, tags=("group_f", "visual")),
        TestCase("T2-F4-01", Tier.TIER2, ("F4",), "Reject Banned #1: Thick & subtle neon slash ribbons", SPEC_F, _t2_f4_01, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F4-02", Tier.TIER2, ("F4",), "Reject Banned #2: High-saturation rainbow gradient pixel HUD bars", SPEC_F, _t2_f4_02, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F4-03", Tier.TIER2, ("F4",), "Reject Banned #3: Floating arcade damage numbers (shadowed & shadowless)", SPEC_F, _t2_f4_03, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F4-04", Tier.TIER2, ("F4",), "Reject Banned #4: Chat & actionbar DPS spam overlays", SPEC_F, _t2_f4_04, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F4-05", Tier.TIER2, ("F4",), "Reject Banned #5 & #6: Chunky white bullseye lock-on reticle & vanilla red flash", SPEC_F, _t2_f4_05, tags=("group_f", "negative"), negative=True),
        # F5
        TestCase("T1-F5-01", Tier.TIER1, ("F5",), "3-tier PvE telegraphs distinct in grayscale (L)", SPEC_F, _t1_f5_01, tags=("group_f", "visual")),
        TestCase("T1-F5-02", Tier.TIER1, ("F5",), "Inward-converging time fill increases measurably from early to late prep", SPEC_F, _t1_f5_02, tags=("group_f", "visual")),
        TestCase("T1-F5-03", Tier.TIER1, ("F5",), "Space-cleaving outer contour satisfies contour_ok & min_contrast_L >= 25.0", SPEC_F, _t1_f5_03, tags=("group_f", "visual")),
        TestCase("T1-F5-04", Tier.TIER1, ("F5",), "Scaled 1920x1080 3-tier telegraphs pass grayscale rubric", SPEC_F, _t1_f5_04, tags=("group_f", "visual")),
        TestCase("T1-F5-05", Tier.TIER1, ("F5",), "run_visual_rubric(mode='telegraph_grayscale') aggregates all telegraph checks", SPEC_F, _t1_f5_05, tags=("group_f", "visual")),
        TestCase("T2-F5-01", Tier.TIER2, ("F5",), "Reject isoluminant color-only parry tiers", SPEC_F, _t2_f5_01, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F5-02", Tier.TIER2, ("F5",), "Reject static/reversed fill (late passed before early)", SPEC_F, _t2_f5_02, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F5-03", Tier.TIER2, ("F5",), "Reject fewer than 2 parry tiers supplied to grayscale telegraph check", SPEC_F, _t2_f5_03, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F5-04", Tier.TIER2, ("F5",), "Reject random full-frame RGB noise masquerading as distinct telegraphs", SPEC_F, _t2_f5_04, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F5-05", Tier.TIER2, ("F5",), "Reject 2x2 sparse (15% density) random RGB noise telegraph", SPEC_F, _t2_f5_05, tags=("group_f", "negative"), negative=True),
        # F6
        TestCase("T1-F6-01", Tier.TIER1, ("F6",), "Open V1 diagnostic menu uses separated #16181C black-iron & #D8CFBE parchment palette", SPEC_F, _t1_f6_01, tags=("group_f", "visual")),
        TestCase("T1-F6-02", Tier.TIER1, ("F6",), "Closed V1 menu leaves gameplay viewport free of parchment/menu overlay", SPEC_F, _t1_f6_02, tags=("group_f", "visual")),
        TestCase("T1-F6-03", Tier.TIER1, ("F6",), "High-Insight minimal target callout updates closed gameplay HUD", SPEC_F, _t1_f6_03, tags=("group_f", "visual")),
        TestCase("T1-F6-04", Tier.TIER1, ("F6",), "Closed high-Insight gameplay HUD passes palette & artifact checks", SPEC_F, _t1_f6_04, tags=("group_f", "visual")),
        TestCase("T1-F6-05", Tier.TIER1, ("F6",), "Observer-filtered callout matches E3 stage visibility inside HUD margin", SPEC_F, _t1_f6_05, tags=("group_f", "visual")),
        TestCase("T2-F6-01", Tier.TIER2, ("F6",), "Reject V1 menu parchment panel lingering when menu is marked closed", SPEC_F, _t2_f6_01, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F6-02", Tier.TIER2, ("F6",), "Reject V1 menu lacking black-iron & parchment visual separation", SPEC_F, _t2_f6_02, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F6-03", Tier.TIER2, ("F6",), "Reject closed-HUD insight check if high-Insight produces zero HUD change", SPEC_F, _t2_f6_03, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F6-04", Tier.TIER2, ("F6",), "Reject high-Insight gameplay HUD if parchment menu remains open", SPEC_F, _t2_f6_04, tags=("group_f", "negative"), negative=True),
        TestCase("T2-F6-05", Tier.TIER2, ("F6",), "Reject V1 diagnostic menu rendered with neon rainbow colors", SPEC_F, _t2_f6_05, tags=("group_f", "negative"), negative=True),
    ]
    registry.register_many(cases)
