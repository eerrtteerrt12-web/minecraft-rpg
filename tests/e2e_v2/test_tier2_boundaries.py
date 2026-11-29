# -*- coding: utf-8 -*-
"""
Tier 2: Boundary, Corner & Negative-Mutation Rejection Tests (69 tests total:
6 each for F1, F2, F3, F13; 5 each for F4..F12).
Every test verifies the real target boundary/invariant on ctx AND validates negative-mutation
rejection on an ephemeral %TEMP% or in-memory copy without mutating workspace files.
"""

import copy
import json
import math
import shutil
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image
from scipy import ndimage

from conftest_v2 import CANVAS_DEPTH, CANVAS_WIDTH, SEA_LEVEL, get_target_context, load_legacy_module
from test_tier1_features import _derive_ashveil_sample_coords, _derive_biome_sample_coords, _get_bundle
from validators import atlas_coord_v2 as ac
from validators import doc_contract_v2 as dc
from validators import server_qa_v2 as sq
from validators import terrain_hydro_v2 as th
from validators import world_mca_v2 as wm


def _clone_bundle(bundle: dict, *keys_to_copy: str) -> dict:
    out = dict(bundle)
    for k in keys_to_copy:
        val = bundle[k]
        if isinstance(val, np.ndarray):
            out[k] = val.copy()
        else:
            out[k] = copy.deepcopy(val)
    return out


class TestTier2F1MasterLoreBoundaries(unittest.TestCase):
    def _master_text(self):
        ctx = get_target_context()
        p = ctx.project_root / "docs" / "대륙-비경-마스터-설계.md"
        res = dc.check_master_doc_exists_and_placeholders(p, legacy_root=ctx.legacy_root)
        self.assertTrue(res["passed"], res["errors"])
        return p.read_text(encoding="utf-8"), ctx

    def test_t2_f1_01_reject_missing_or_stubbed_master_doc(self):
        _, ctx = self._master_text()
        with tempfile.TemporaryDirectory() as td:
            stub = Path(td) / "대륙-비경-마스터-설계.md"
            stub.write_text("# Stub\nShort", encoding="utf-8")
            r_stub = dc.check_master_doc_exists_and_placeholders(stub, legacy_root=ctx.legacy_root)
            self.assertFalse(r_stub["passed"])
            r_miss = dc.check_master_doc_exists_and_placeholders(Path(td) / "missing.md", legacy_root=ctx.legacy_root)
            self.assertFalse(r_miss["passed"])

    def test_t2_f1_02_reject_placeholder_leaks_in_master_doc(self):
        txt, ctx = self._master_text()
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "master.md"
            p.write_text(txt + "\n- 세부 수치: TBD입니다 / 추후 결정 / 미확정\n", encoding="utf-8")
            r = dc.check_master_doc_exists_and_placeholders(p, legacy_root=ctx.legacy_root)
            self.assertFalse(r["passed"])
            self.assertTrue(any("TBD" in e or "추후" in e for e in r["errors"]), r["errors"])

    def test_t2_f1_03_reject_missing_kingdom_k07(self):
        txt, _ = self._master_text()
        res_ok = dc.check_master_seven_kingdoms(get_target_context().project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "master.md"
            p.write_text(txt.replace("K07", "K99").replace("이종족", "기타"), encoding="utf-8")
            r = dc.check_master_seven_kingdoms(p)
            self.assertFalse(r["passed"])

    def test_t2_f1_04_reject_insufficient_wonders_lt_6(self):
        res_ok = dc.check_master_wilds_and_wonders(get_target_context().project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "master.md"
            p.write_text(
                "# 마스터\n거대 늪지대, 부패 늪지대, 천둥의 산, 언데드 평야, 유흥의 도시(등잔가)\n"
                "## 비경\n1. `W01` 유리화 대균열\n2. `W02` 수정 폭포 분지\n",
                encoding="utf-8",
            )
            r = dc.check_master_wilds_and_wonders(p)
            self.assertFalse(r["passed"])

    def test_t2_f1_05_reject_ashveil_snow_polar_reversion(self):
        import re as _re
        txt, _ = self._master_text()
        res_ok = dc.check_master_caelum_and_ashveil(get_target_context().project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            # 1) Mutate Ashveil's non-snow phrasing in-place (covers both real M1 doc & sandbox doc)
            p1 = Path(td) / "master_mut.md"
            mut = txt.replace("눈과 얼음이 없는(0 frost)", "만년설과 빙하로 덮인 설원")
            mut = mut.replace("눈과 얼음이 없는", "만년설과 빙하로 덮인 설원")
            mut = mut.replace("설원이 아닙니다", "설원 지대입니다")
            mut = mut.replace("눈과 얼음·설원·빙하가 완전히 제외된", "만년설과 빙하로 덮인 설원")
            mut = _re.sub(
                r"(###\s*5\.2[^\n]*\n(?:(?!^##)[^\n]*\n)*?)-[^\n]*(?:frost_mask\s*=\s*0|눈·얼음\s*0블록)[^\n]*",
                r"\1- 애쉬벨 전역은 만년설과 빙하로 덮인 설원입니다.",
                mut,
                flags=_re.M,
            )
            if mut == txt:
                mut = _re.sub(
                    r"(###\s*5\.2[^\n]*\n)",
                    r"\1- 애쉬벨 전역은 만년설과 빙하로 덮인 설원입니다.\n",
                    txt,
                    count=1,
                )
            p1.write_text(mut, encoding="utf-8")
            r1 = dc.check_master_caelum_and_ashveil(p1)
            self.assertFalse(r1["passed"], "In-place Ashveil snow mutation was not rejected")

            # 2) Appended standalone ## 애쉬벨 snow block must also be caught even when ### 5.2 exists
            p2 = Path(td) / "master_h2.md"
            p2.write_text(txt + "\n## 애쉬벨\n- 애쉬벨은 설원과 빙하로 덮여 있습니다.\n", encoding="utf-8")
            r2 = dc.check_master_caelum_and_ashveil(p2)
            self.assertFalse(r2["passed"], "Appended standalone ## 애쉬벨 snow block was not rejected")

    def test_t2_f1_06_reject_death_counter_denominator_leak(self):
        txt, _ = self._master_text()
        res_ok = dc.check_master_lore_and_death_counter(get_target_context().project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "master.md"
            p.write_text(txt + "\n장치 화면 예시: `[ 004,312 / 10,000 ]`\n", encoding="utf-8")
            r = dc.check_master_lore_and_death_counter(p)
            self.assertFalse(r["passed"])


class TestTier2F2CombatSynergyBoundaries(unittest.TestCase):
    def test_t2_f2_01_reject_legacy_6stat_only_model(self):
        ctx = get_target_context()
        res_ok = dc.check_nine_stats_and_gears(
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "RPG-세부-설계.md",
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            m = Path(td) / "master.md"
            d = Path(td) / "design.md"
            m.write_text("# Master\n민첩, 힘, 체력, 손재주, 방어도, 마나\n", encoding="utf-8")
            d.write_text("# Design\n민첩, 힘, 체력, 손재주, 방어도, 마나\n", encoding="utf-8")
            r = dc.check_nine_stats_and_gears(ctx.project_root / "docs" / "전투-스탯-아웃라인.md", m, d)
            self.assertFalse(r["passed"])

    def test_t2_f2_02_reject_missing_human_condition_biome_coupling(self):
        ctx = get_target_context()
        res_ok = dc.check_human_condition_terrain_coupling(
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "RPG-세부-설계.md",
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            m = Path(td) / "master.md"
            m.write_text("# Master\n지형만 있습니다.\n", encoding="utf-8")
            r = dc.check_human_condition_terrain_coupling(m, ctx.project_root / "docs" / "RPG-세부-설계.md")
            self.assertFalse(r["passed"])

    def test_t2_f2_03_reject_missing_autododge_obstruction_bounds(self):
        ctx = get_target_context()
        res_ok = dc.check_telegraphs_sightlines_autododge(
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
            ctx.project_root / "docs" / "전투-설계-견적서.md",
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            m = Path(td) / "master.md"
            m.write_text("# Master\n예고와 시야만 있고 자동 회피 실패 조건 없음.\n", encoding="utf-8")
            r = dc.check_telegraphs_sightlines_autododge(
                m,
                ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
                ctx.project_root / "docs" / "전투-설계-견적서.md",
            )
            self.assertFalse(r["passed"])

    def test_t2_f2_04_reject_unarmored_shirt_or_human_max_hp_over_40(self):
        ctx = get_target_context()
        res_ok = dc.check_combat_invariants_intact(
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
            ctx.project_root / "docs" / "전투-설계-견적서.md",
            ctx.project_root / "docs" / "RPG-세부-설계.md",
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        d_txt = (ctx.project_root / "docs" / "RPG-세부-설계.md").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            d = Path(td) / "design.md"
            d.write_text(d_txt.replace("NONE_SHIRT", "UNARMORED_SHIRT") + "\nhumanMaxHp = 100\n", encoding="utf-8")
            r = dc.check_combat_invariants_intact(
                ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
                ctx.project_root / "docs" / "전투-설계-견적서.md",
                d,
            )
            self.assertFalse(r["passed"])

    def test_t2_f2_05_reject_critical_stagger_item_block_inversion(self):
        ctx = get_target_context()
        c_txt = (ctx.project_root / "docs" / "전투-스탯-아웃라인.md").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            c = Path(td) / "combat.md"
            c.write_text(c_txt + "\n- 임계 경직 중에는 아이템 사용 불가 및 아이템 사용 금지.\n", encoding="utf-8")
            r = dc.check_combat_invariants_intact(
                c,
                ctx.project_root / "docs" / "전투-설계-견적서.md",
                ctx.project_root / "docs" / "RPG-세부-설계.md",
            )
            self.assertFalse(r["passed"])

    def test_t2_f2_06_reject_missing_dash_jump_terrain_verticality(self):
        ctx = get_target_context()
        res_ok = dc.check_dash_jump_terrain_synergy(
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            m = Path(td) / "master.md"
            m.write_text("# Master\n평면 전투만 존재합니다.\n", encoding="utf-8")
            r = dc.check_dash_jump_terrain_synergy(m, ctx.project_root / "docs" / "전투-스탯-아웃라인.md")
            self.assertFalse(r["passed"])


class TestTier2F3DocReconciliationBoundaries(unittest.TestCase):
    def test_t2_f3_01_reject_broken_design_doc_heading(self):
        ctx = get_target_context()
        res_ok = dc.check_design_doc_legacy_compat(
            ctx.project_root / "docs" / "RPG-세부-설계.md", legacy_root=ctx.legacy_root
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        d_txt = (ctx.project_root / "docs" / "RPG-세부-설계.md").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            d = Path(td) / "design.md"
            mut = d_txt.replace("세부 직업", "캐릭터").replace("직업", "클래스").replace("전직", "각성").replace("성장 수치", "패러미터").replace("6대 스탯", "특성")
            d.write_text(mut, encoding="utf-8")
            r = dc.check_design_doc_legacy_compat(d, legacy_root=ctx.legacy_root)
            self.assertFalse(r["passed"])

    def test_t2_f3_02_reject_placeholder_in_planning_docs(self):
        ctx = get_target_context()
        res_ok = dc.check_planning_docs_no_placeholders(
            ctx.project_root / "RPG-기획과-스토리.md",
            ctx.project_root / "docs" / "대륙-아웃라인-작업지시.md",
            ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md",
            ctx.project_root / "docs" / "RPG-세부-설계.md",
            legacy_root=ctx.legacy_root,
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        s_txt = (ctx.project_root / "RPG-기획과-스토리.md").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            s = Path(td) / "story.md"
            s.write_text(s_txt + "\n이 부분은 추후 정함 (TBD).\n", encoding="utf-8")
            r = dc.check_planning_docs_no_placeholders(
                s,
                ctx.project_root / "docs" / "대륙-아웃라인-작업지시.md",
                ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md",
                ctx.project_root / "docs" / "RPG-세부-설계.md",
                legacy_root=ctx.legacy_root,
            )
            self.assertFalse(r["passed"])

    def test_t2_f3_03_reject_missing_dungeon_tier_or_inverted_pyramid(self):
        ctx = get_target_context()
        res_ok = dc.check_dungeon_tiers_and_counts(ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md")
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        d_txt = (ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            d = Path(td) / "dungeon.md"
            d.write_text(d_txt.replace("OVERRANK", "SSS"), encoding="utf-8")
            r = dc.check_dungeon_tiers_and_counts(d)
            self.assertFalse(r["passed"])

    def test_t2_f3_04_reject_unreconciled_soleil_solsaemtteul(self):
        ctx = get_target_context()
        res_ok = dc.check_starter_hamlet_and_kingdom_reconciliation(
            ctx.project_root / "docs" / "RPG-세부-설계.md",
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "대륙-아웃라인-작업지시.md",
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        d_txt = (ctx.project_root / "docs" / "RPG-세부-설계.md").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            d = Path(td) / "design.md"
            d.write_text(d_txt.replace("솔샘뜰", "구촌락"), encoding="utf-8")
            r = dc.check_starter_hamlet_and_kingdom_reconciliation(
                d,
                ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
                ctx.project_root / "docs" / "대륙-아웃라인-작업지시.md",
            )
            self.assertFalse(r["passed"])

    def test_t2_f3_05_reject_missing_faction_or_translation_contract(self):
        ctx = get_target_context()
        res_ok = dc.check_design_doc_v2_contracts(ctx.project_root / "docs" / "RPG-세부-설계.md")
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        d_txt = (ctx.project_root / "docs" / "RPG-세부-설계.md").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            d = Path(td) / "design.md"
            d.write_text(d_txt.replace("TEXT_ANCIENT_DEVICE", "DEVICE_TXT"), encoding="utf-8")
            r = dc.check_design_doc_v2_contracts(d)
            self.assertFalse(r["passed"])

    def test_t2_f3_06_reject_missing_golem_contract_or_separation_rule(self):
        ctx = get_target_context()
        res_ok = dc.check_dungeon_separation_and_golem(
            ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md",
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        d_txt = (ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md").read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            d = Path(td) / "dungeon.md"
            d.write_text(d_txt.replace("HAMLET_IRON_GOLEM", "OLD_GOLEM"), encoding="utf-8")
            r = dc.check_dungeon_separation_and_golem(d, ctx.project_root / "docs" / "대륙-비경-마스터-설계.md")
            self.assertFalse(r["passed"])


class TestTier2F4GeologyBoundaries(unittest.TestCase):
    def test_t2_f4_01_reject_out_of_range_height_or_16bit_mismatch(self):
        b = _get_bundle()
        self.assertTrue(th.check_f4_height_encoding_parity(b)["passed"])
        mut = _clone_bundle(b, "height_y", "height_16bit")
        mut["height_y"][10, 10] = 320
        mut["height_16bit"][20, 20] = (int(mut["height_16bit"][20, 20]) + 500) % 65535
        self.assertFalse(th.check_f4_height_encoding_parity(mut)["passed"])

    def test_t2_f4_02_reject_blunt_polygonal_coastline(self):
        b = _get_bundle()
        self.assertTrue(th.check_f4_fractal_coastline(b)["passed"])
        mut = _clone_bundle(b, "height_y")
        zz, xx = np.mgrid[0:CANVAS_DEPTH, 0:CANVAS_WIDTH]
        mut["height_y"][(xx >= 50) & (xx <= 1120) & (zz >= 360) & (zz <= 1080)] = 40
        smooth_ellipse = (((xx - 590.0) / 500.0) ** 2 + ((zz - 710.0) / 280.0) ** 2) < 1.0
        mut["height_y"][smooth_ellipse] = 85
        self.assertFalse(th.check_f4_fractal_coastline(mut)["passed"])

    def test_t2_f4_03_reject_zero_islets_regression(self):
        b = _get_bundle()
        self.assertTrue(th.check_f4_coastal_islets(b)["passed"])
        mut = _clone_bundle(b, "height_y")
        conts, _ = th.detect_continents(mut["height_y"])
        keep = conts["solaris"]["mask"] | conts["caelum"]["mask"] | conts["ashveil"]["mask"]
        mut["height_y"][~keep] = 40
        self.assertFalse(th.check_f4_coastal_islets(mut)["passed"])

    def test_t2_f4_04_reject_flat_zero_relief_world(self):
        b = _get_bundle()
        self.assertTrue(th.check_f4_macro_landforms(b)["passed"])
        mut = _clone_bundle(b, "height_y")
        mut["height_y"][mut["height_y"] > SEA_LEVEL] = 75
        self.assertFalse(th.check_f4_macro_landforms(mut)["passed"])

    def test_t2_f4_05_reject_continent_land_bridge_merge(self):
        b = _get_bundle()
        self.assertTrue(th.check_f4_continents_separation_and_scale(b)["passed"])
        mut = _clone_bundle(b, "height_y")
        # Build a 3-pixel land bridge connecting Solaris to Caelum
        mut["height_y"][700:703, 900:1500] = 68
        self.assertFalse(th.check_f4_continents_separation_and_scale(mut)["passed"])


class TestTier2F5HydrologyBoundaries(unittest.TestCase):
    def test_t2_f5_01_reject_flat_sea_only_water(self):
        b = _get_bundle()
        self.assertTrue(th.check_f5_highland_water_tiers(b)["passed"])
        mut = _clone_bundle(b, "water_y")
        mut["water_y"][mut["water_y"] > SEA_LEVEL] = SEA_LEVEL
        self.assertFalse(th.check_f5_highland_water_tiers(mut)["passed"])

    def test_t2_f5_02_reject_disconnected_river_dam(self):
        b = _get_bundle()
        self.assertTrue(th.check_f5_river_continuity_and_drainage(b)["passed"])
        mut = _clone_bundle(b, "height_y", "water_y")
        # Break every inland river with a 20-px dry dam across mid-continent bands
        inland = (mut["water_y"] > mut["height_y"]) & (mut["water_y"] > SEA_LEVEL)
        # Replace all inland water with isolated long segments disconnected from ocean
        mut["water_y"][inland] = SEA_LEVEL
        mut["height_y"][inland] = 95
        mut["water_y"][700:702, 480:600] = 85
        mut["height_y"][700:702, 480:600] = 82
        self.assertFalse(th.check_f5_river_continuity_and_drainage(mut)["passed"])

    def test_t2_f5_03_reject_water_spilling_over_dry_bank(self):
        b = _get_bundle()
        self.assertTrue(th.check_f5_bank_containment(b)["passed"])
        mut = _clone_bundle(b, "height_y", "water_y")
        mut["height_y"][700:705, 500:505] = 75
        mut["water_y"][700:705, 500:505] = 0
        mut["water_y"][701:704, 501:504] = 90
        self.assertFalse(th.check_f5_bank_containment(mut)["passed"])

    def test_t2_f5_04_reject_uphill_water_anomaly(self):
        b = _get_bundle()
        self.assertTrue(th.check_f5_monotonic_flow(b)["passed"])
        mut = _clone_bundle(b, "height_y", "water_y")
        # Add an isolated floating water spike
        mut["height_y"][700, 600] = 80
        mut["water_y"][700, 600] = 95
        mut["height_y"][699:702, 599:602] = 70
        mut["water_y"][699:702, 599:602] = 0
        mut["water_y"][700, 600] = 95
        self.assertFalse(th.check_f5_monotonic_flow(mut)["passed"])

    def test_t2_f5_05_reject_zero_lakes_zero_tributaries(self):
        b = _get_bundle()
        self.assertTrue(th.check_f5_lakes_tributaries_deltas(b)["passed"])
        mut = _clone_bundle(b, "height_y", "water_y")
        inland = (mut["water_y"] > mut["height_y"]) & (mut["water_y"] > SEA_LEVEL)
        mut["water_y"][inland] = SEA_LEVEL
        mut["height_y"][inland] = 80
        self.assertFalse(th.check_f5_lakes_tributaries_deltas(mut)["passed"])


class TestTier2F6KingdomAndSiteBoundaries(unittest.TestCase):
    def test_t2_f6_01_reject_step6_stairstepped_voronoi_borders(self):
        b = _get_bundle()
        self.assertTrue(th.check_f6_natural_borders_no_stairstep(b)["passed"])
        mut = _clone_bundle(b, "kingdom_grid")
        zz, xx = np.mgrid[0:CANVAS_DEPTH, 0:CANVAS_WIDTH]
        qx = (xx // 6) * 6 + 3
        qz = (zz // 6) * 6 + 3
        sol_land = mut["kingdom_grid"] > 0
        seeds = [(220, 660), (540, 560), (380, 840), (580, 770), (850, 790), (780, 520), (960, 620)]
        best = np.full(xx.shape, 1e12)
        new_k = np.zeros_like(mut["kingdom_grid"])
        for kid, (sx, sz) in enumerate(seeds, 1):
            d = np.hypot(qx - sx, qz - sz)
            m = sol_land & (d < best)
            new_k[m] = kid
            best[m] = d[m]
        mut["kingdom_grid"] = new_k
        self.assertFalse(th.check_f6_natural_borders_no_stairstep(mut)["passed"])

    def test_t2_f6_02_reject_extreme_elevation_metropolis_y196(self):
        b = _get_bundle()
        self.assertTrue(th.check_f6_settlements_validated(b)["passed"])
        mut = _clone_bundle(b, "height_y", "locations_doc")
        for loc in mut["locations_doc"]["locations"]:
            if loc.get("type") == "metropolis":
                x, z = int(loc["x"]), int(loc["z"])
                mut["height_y"][z, x] = 195
                loc["y"] = 196
                break
        self.assertFalse(th.check_f6_settlements_validated(mut)["passed"])

    def test_t2_f6_03_reject_settlement_in_water_or_wrong_kingdom(self):
        b = _get_bundle()
        mut = _clone_bundle(b, "locations_doc")
        for loc in mut["locations_doc"]["locations"]:
            if loc.get("type") == "capital" and loc.get("kingdom") == "K01":
                loc["kingdom"] = "K07"
                break
        self.assertFalse(th.check_f6_settlements_validated(mut)["passed"])

    def test_t2_f6_04_reject_overrank_dungeon_too_close_to_capital(self):
        b = _get_bundle()
        self.assertTrue(th.check_f6_dungeons_separation(b)["passed"])
        mut = _clone_bundle(b, "locations_doc")
        cap = next(l for l in mut["locations_doc"]["locations"] if l.get("type") == "capital")
        for loc in mut["locations_doc"]["locations"]:
            if loc.get("type") == "dungeon" and loc.get("rank") == "OVERRANK":
                loc["x"] = int(cap["x"]) + 5
                loc["z"] = int(cap["z"]) + 5
                loc["y"] = int(b["height_y"][loc["z"], loc["x"]]) + 1
                break
        self.assertFalse(th.check_f6_dungeons_separation(mut)["passed"])

    def test_t2_f6_05_reject_missing_kingdom_k07_or_overrank(self):
        b = _get_bundle()
        self.assertTrue(th.check_f6_seven_kingdoms_grid(b)["passed"])
        mut = _clone_bundle(b, "kingdom_grid")
        mut["kingdom_grid"][mut["kingdom_grid"] == 7] = 6
        self.assertFalse(th.check_f6_seven_kingdoms_grid(mut)["passed"])


class TestTier2F7WildsAndWondersBoundaries(unittest.TestCase):
    def test_t2_f7_01_reject_missing_canonical_wild(self):
        b = _get_bundle()
        self.assertTrue(th.check_f7_five_wilds_present(b)["passed"])
        mut = _clone_bundle(b, "locations_doc")
        mut["locations_doc"]["locations"] = [
            l for l in mut["locations_doc"]["locations"] if "rot-marsh" not in str(l.get("id", ""))
        ]
        self.assertFalse(th.check_f7_five_wilds_present(mut)["passed"])

    def test_t2_f7_02_reject_flattened_mountains_of_thunder(self):
        b = _get_bundle()
        self.assertTrue(th.check_f7_marsh_and_thunder_geology(b)["passed"])
        mut = _clone_bundle(b, "height_y")
        tm = th._find_wild_loc(mut["locations_doc"]["locations"], "thunder-mountains")
        rid = mut["region_grid"][int(tm["z"]), int(tm["x"])]
        mut["height_y"][mut["region_grid"] == rid] = 75
        self.assertFalse(th.check_f7_marsh_and_thunder_geology(mut)["passed"])

    def test_t2_f7_03_reject_insufficient_wonders_lt_6(self):
        b = _get_bundle()
        self.assertTrue(th.check_f7_wonders_count_and_spacing(b)["passed"])
        mut = _clone_bundle(b, "locations_doc")
        kept = []
        w_seen = 0
        for l in mut["locations_doc"]["locations"]:
            if l.get("category") == "wonder" or l.get("type") == "wonder":
                w_seen += 1
                if w_seen > 3:
                    continue
            kept.append(l)
        mut["locations_doc"]["locations"] = kept
        self.assertFalse(th.check_f7_wonders_count_and_spacing(mut)["passed"])

    def test_t2_f7_04_reject_overlapping_wonder_coordinates(self):
        b = _get_bundle()
        mut = _clone_bundle(b, "locations_doc")
        wonders = [l for l in mut["locations_doc"]["locations"] if l.get("category") == "wonder" or l.get("type") == "wonder"]
        wonders[1]["x"] = int(wonders[0]["x"]) + 3
        wonders[1]["z"] = int(wonders[0]["z"]) + 3
        self.assertFalse(th.check_f7_wonders_count_and_spacing(mut)["passed"])

    def test_t2_f7_05_reject_wonder_placed_in_open_ocean(self):
        b = _get_bundle()
        self.assertTrue(th.check_f7_wonders_geology(b)["passed"])
        mut = _clone_bundle(b, "locations_doc")
        w0 = next(l for l in mut["locations_doc"]["locations"] if l.get("category") == "wonder" or l.get("type") == "wonder")
        w0["x"], w0["z"], w0["y"] = 1200, 1200, 63
        self.assertFalse(th.check_f7_wonders_geology(mut)["passed"])


class TestTier2F8CaelumAndOceanBoundaries(unittest.TestCase):
    def test_t2_f8_01_reject_monotone_caelum_biome_and_no_ice_wall(self):
        b = _get_bundle()
        self.assertTrue(th.check_f8_caelum_ns_progression(b)["passed"])
        mut = _clone_bundle(b, "biome_id", "frost_mask")
        mut["biome_id"][:, 1200:] = 1  # plains everywhere
        mut["frost_mask"][:, 1200:] = 0
        self.assertFalse(th.check_f8_caelum_ns_progression(mut)["passed"])

    def test_t2_f8_02_reject_missing_angel_sanctuary(self):
        b = _get_bundle()
        self.assertTrue(th.check_f8_caelum_story_sites(b)["passed"])
        mut = _clone_bundle(b, "locations_doc")
        conts, _ = th.detect_continents(mut["height_y"])
        cae_x1 = conts["caelum"]["bbox"][0]
        removed = False
        kept = []
        for l in mut["locations_doc"]["locations"]:
            is_angel = (
                str(l.get("type", "")).lower() != "dungeon"
                and ("angel" in str(l.get("id", "")).lower() or "천사" in str(l.get("name", "")))
            )
            is_caelum = str(l.get("continent", "")).lower() == "caelum" or int(l["x"]) >= cae_x1 - 40
            if not removed and is_angel and is_caelum:
                removed = True
                continue
            kept.append(l)
        self.assertTrue(removed)
        mut["locations_doc"]["locations"] = kept
        self.assertFalse(th.check_f8_caelum_story_sites(mut)["passed"])

    def test_t2_f8_03_reject_ocean_gap_too_narrow(self):
        b = _get_bundle()
        self.assertTrue(th.check_f8_open_ocean_width(b)["passed"])
        mut = _clone_bundle(b, "height_y")
        # Shift Caelum 110 px west so gap collapses < 110 px
        mut["height_y"][:, 1180:1680] = b["height_y"][:, 1290:1790]
        self.assertFalse(th.check_f8_open_ocean_width(mut)["passed"])

    def test_t2_f8_04_reject_featureless_monotonic_ocean_floor(self):
        b = _get_bundle()
        self.assertTrue(th.check_f8_ocean_hazards_and_bathymetry(b)["passed"])
        mut = _clone_bundle(b, "height_y", "region_grid")
        ocean = (mut["water_y"] == SEA_LEVEL) & (mut["height_y"] <= SEA_LEVEL)
        mut["height_y"][ocean] = 28
        mut["region_grid"][ocean] = 0
        self.assertFalse(th.check_f8_ocean_hazards_and_bathymetry(mut)["passed"])

    def test_t2_f8_05_reject_caelum_missing_caldera_sea(self):
        b = _get_bundle()
        self.assertTrue(th.check_f8_caelum_macro_features(b)["passed"])
        mut = _clone_bundle(b, "height_y", "water_y")
        conts, _ = th.detect_continents(mut["height_y"])
        x1, z1, x2, z2 = conts["caelum"]["bbox"]
        sub = mut["height_y"][z1 : z2 + 1, x1 : x2 + 1]
        sub_w = mut["water_y"][z1 : z2 + 1, x1 : x2 + 1]
        cw = (sub_w > sub) & (sub_w >= SEA_LEVEL)
        wlab, _ = ndimage.label(cw)
        border_ids = (
            set(np.unique(wlab[0, :]))
            | set(np.unique(wlab[-1, :]))
            | set(np.unique(wlab[:, 0]))
            | set(np.unique(wlab[:, -1]))
        )
        cal = (wlab > 0) & (~np.isin(wlab, list(border_ids)))
        self.assertTrue(cal.any())
        sub[cal] = 120
        sub_w[cal] = 0
        self.assertFalse(th.check_f8_caelum_macro_features(mut)["passed"])


class TestTier2F9AshveilBoundaries(unittest.TestCase):
    def test_t2_f9_01_reject_shrunk_ashveil_lt_90000(self):
        b = _get_bundle()
        self.assertTrue(th.check_f9_ashveil_scale_and_isolation(b)["passed"])
        mut = _clone_bundle(b, "height_y")
        conts, _ = th.detect_continents(mut["height_y"])
        ash = conts["ashveil"]["mask"]
        mut["height_y"][ash & (np.arange(CANVAS_WIDTH)[None, :] > 920)] = 40
        self.assertFalse(th.check_f9_ashveil_scale_and_isolation(mut)["passed"])

    def test_t2_f9_02_reject_single_frost_pixel_in_ashveil(self):
        b = _get_bundle()
        self.assertTrue(th.check_f9_ashveil_zero_frost(b)["passed"])
        mut = _clone_bundle(b, "frost_mask")
        conts, _ = th.detect_continents(mut["height_y"])
        ys, xs = np.where(conts["ashveil"]["mask"])
        mut["frost_mask"][int(ys[0]), int(xs[0])] = 1
        self.assertFalse(th.check_f9_ashveil_zero_frost(mut)["passed"])

    def test_t2_f9_03_reject_flat_gentle_beach_missing_cliffs(self):
        b = _get_bundle()
        self.assertTrue(th.check_f9_ashveil_coastal_cliffs(b)["passed"])
        mut = _clone_bundle(b, "height_y")
        conts, _ = th.detect_continents(mut["height_y"])
        mut["height_y"][conts["ashveil"]["mask"]] = 66
        self.assertFalse(th.check_f9_ashveil_coastal_cliffs(mut)["passed"])

    def test_t2_f9_04_reject_zero_mirror_lakes_in_ashveil(self):
        b = _get_bundle()
        self.assertTrue(th.check_f9_ashveil_plains_and_mirror_lakes(b)["passed"])
        mut = _clone_bundle(b, "height_y", "water_y")
        conts, _ = th.detect_continents(mut["height_y"])
        x1, z1, x2, z2 = conts["ashveil"]["bbox"]
        sub_h = mut["height_y"][z1 : z2 + 1, x1 : x2 + 1]
        sub_w = mut["water_y"][z1 : z2 + 1, x1 : x2 + 1]
        lakes = (sub_w > sub_h) & (sub_w > SEA_LEVEL)
        sub_h[lakes] = 92
        sub_w[lakes] = 0
        self.assertFalse(th.check_f9_ashveil_plains_and_mirror_lakes(mut)["passed"])

    def test_t2_f9_05_reject_pure_random_noise_or_grotesque_spikes(self):
        b = _get_bundle()
        self.assertTrue(th.check_f9_ashveil_geometric_relief(b)["passed"])
        conts, _ = th.detect_continents(b["height_y"])
        ash = conts["ashveil"]["mask"]

        # (a) Pure random isotropic noise (no geometric signal)
        mut_rand = _clone_bundle(b, "height_y")
        rng = np.random.default_rng(42)
        mut_rand["height_y"][ash] = (92 + rng.normal(0, 1.8, size=int(np.sum(ash)))).astype(np.int16)
        self.assertFalse(th.check_f9_ashveil_geometric_relief(mut_rand)["passed"])

        # (b) Grotesque ±25 block walls
        mut_ext = _clone_bundle(b, "height_y")
        zz, xx = np.mgrid[0:CANVAS_DEPTH, 0:CANVAS_WIDTH]
        mut_ext["height_y"][ash] = (95 + 25 * np.cos(xx * 0.2)).astype(np.int16)[ash]
        self.assertFalse(th.check_f9_ashveil_geometric_relief(mut_ext)["passed"])


class TestTier2F10AtlasAndCoordBoundaries(unittest.TestCase):
    def test_t2_f10_01_reject_png_size_mismatch_1799x1280(self):
        ctx = get_target_context()
        self.assertTrue(
            ac.check_f10_png_dimensions_and_richness(
                ctx.v2_maps_dir / "continents-v2-map.png",
                ctx.v2_maps_dir / "continents-v2-terrain.png",
                ctx.v2_maps_dir / "v2-locations.json",
            )["passed"]
        )
        with tempfile.TemporaryDirectory() as td:
            bad_png = Path(td) / "bad_map.png"
            Image.new("RGB", (1799, 1280), (10, 20, 30)).save(bad_png)
            r = ac.check_f10_png_dimensions_and_richness(
                bad_png, ctx.v2_maps_dir / "continents-v2-terrain.png", ctx.v2_maps_dir / "v2-locations.json"
            )
            self.assertFalse(r["passed"])

    def test_t2_f10_02_reject_invalid_axis_or_wrong_world_in_json(self):
        b = _get_bundle()
        ctx = get_target_context()
        self.assertTrue(ac.check_f10_locations_json_schema(ctx.v2_maps_dir / "v2-locations.json", b["height_y"], b["water_y"])["passed"])
        mut_doc = copy.deepcopy(b["locations_doc"])
        mut_doc["axis"]["right"] = "negative_x"
        self.assertFalse(ac.check_f10_locations_json_schema(Path("unused"), b["height_y"], b["water_y"], loc_doc_override=mut_doc)["passed"])

    def test_t2_f10_03_reject_dangling_route_or_ocean_teleport_pin(self):
        b = _get_bundle()
        mut_doc = copy.deepcopy(b["locations_doc"])
        first_id = mut_doc["locations"][0]["id"]
        mut_doc["planned_routes"].append([first_id, "nonexistent-id"])
        self.assertFalse(ac.check_f10_locations_json_schema(Path("unused"), b["height_y"], b["water_y"], loc_doc_override=mut_doc)["passed"])

    def test_t2_f10_04_reject_broken_html_image_or_missing_viewbox(self):
        ctx = get_target_context()
        html_p = ctx.v2_maps_dir / "three-continents-atlas-v2.html"
        self.assertTrue(ac.check_f10_html_atlas(html_p, ctx.v2_maps_dir / "v2-locations.json", run_browser=False)["passed"])
        txt = html_p.read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            bad_html = Path(td) / "atlas.html"
            bad_html.write_text(txt.replace("continents-v2-terrain.png", "missing_img.png"), encoding="utf-8")
            self.assertFalse(ac.check_f10_html_atlas(bad_html, ctx.v2_maps_dir / "v2-locations.json", run_browser=False)["passed"])

    def test_t2_f10_05_reject_coord_doc_desync(self):
        ctx = get_target_context()
        coord_p = ctx.project_root / "maps" / "대륙-검증-좌표-v2.md"
        self.assertTrue(ac.check_f10_coord_doc_parity(coord_p, ctx.v2_maps_dir / "v2-locations.json")["passed"])
        txt = coord_p.read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            bad_doc = Path(td) / "coords.md"
            # Mutate the first coordinate row's X value
            import re
            mut_txt = re.sub(r"(\|\s*`\w[^`]*`[^|]*\|\s*)(-?\d+)", lambda m: f"{m.group(1)}{int(m.group(2))+10}", txt, count=1)
            bad_doc.write_text(mut_txt, encoding="utf-8")
            self.assertFalse(ac.check_f10_coord_doc_parity(bad_doc, ctx.v2_maps_dir / "v2-locations.json")["passed"])


class TestTier2F11WorldMcaBoundaries(unittest.TestCase):
    def test_t2_f11_01_reject_wrong_data_version_in_level_dat(self):
        ctx = get_target_context()
        min_b = 1024 if ctx.is_self_test else 1_000_000
        self.assertTrue(
            wm.check_f11_world_files_and_level_dat(
                ctx.v2_maps_dir / "three-continents-v2.world",
                [ctx.v2_maps_dir / "export-v2.js", ctx.v2_maps_dir / "build-v2.js"],
                ctx.v2_world_dir,
                min_world_bytes=min_b,
                legacy_root=ctx.legacy_root,
            )["passed"]
        )
        mca = load_legacy_module("mca_reader", ctx.legacy_root)
        with tempfile.TemporaryDirectory() as td:
            wdir = Path(td) / "world"
            wdir.mkdir()
            nbt = mca.read_nbt_file(str(ctx.v2_world_dir / "level.dat"))
            nbt["Data"]["DataVersion"] = mca.NbtInt(3953)
            (wdir / "level.dat").write_bytes(mca.write_nbt(nbt, "", gzip_compress=True))
            r = wm.check_f11_world_files_and_level_dat(
                ctx.v2_maps_dir / "three-continents-v2.world",
                [ctx.v2_maps_dir / "export-v2.js", ctx.v2_maps_dir / "build-v2.js"],
                wdir,
                min_world_bytes=min_b,
                legacy_root=ctx.legacy_root,
            )
            self.assertFalse(r["passed"])

    def test_t2_f11_02_reject_missing_chunk_hole_in_mca(self):
        ctx = get_target_context()
        self.assertTrue(wm.check_f11_chunk_coverage(ctx.v2_world_dir, bounds=ctx.mca_bounds, legacy_root=ctx.legacy_root)["passed"])
        with tempfile.TemporaryDirectory() as td:
            empty_world = Path(td) / "world"
            (empty_world / "region").mkdir(parents=True)
            self.assertFalse(wm.check_f11_chunk_coverage(empty_world, bounds=(0, 0, 32, 32), legacy_root=ctx.legacy_root)["passed"])

    def test_t2_f11_03_reject_missing_highland_water_in_mca(self):
        ctx = get_target_context()
        b = _get_bundle()
        # Pick a highland water coordinate and mutate a temporary single-chunk world to have air instead of water
        ys, xs = np.where((b["water_y"] > b["height_y"]) & (b["water_y"] > SEA_LEVEL))
        hx, hz = int(xs[0]), int(ys[0])
        hw_y = int(b["water_y"][hz, hx])
        mca = load_legacy_module("mca_reader", ctx.legacy_root)
        with tempfile.TemporaryDirectory() as td:
            wdir = Path(td) / "world"
            reg = wdir / "region"
            reg.mkdir(parents=True)
            cx, cz = hx >> 4, hz >> 4
            # Build chunk with only stone below SEA and air at hw_y (no highland water!)
            ch = {
                "DataVersion": mca.NbtInt(2860),
                "xPos": mca.NbtInt(cx),
                "zPos": mca.NbtInt(cz),
                "sections": [
                    {
                        "Y": mca.NbtByte(hw_y >> 4),
                        "block_states": {"palette": [{"Name": "minecraft:air"}]},
                        "biomes": {"palette": ["minecraft:river"]},
                    }
                ],
            }
            mca.write_region_mca(str(reg / f"r.{cx>>5}.{cz>>5}.mca"), {(cx, cz): ch})
            r = wm.check_f11_highland_water_and_ashveil_no_snow(
                wdir, b["height_y"], b["water_y"], ashveil_coords=[], highland_coords=[(hx, hz)], legacy_root=ctx.legacy_root
            )
            self.assertFalse(r["passed"])

    def test_t2_f11_04_reject_snow_block_in_ashveil_mca(self):
        ctx = get_target_context()
        b = _get_bundle()
        mca = load_legacy_module("mca_reader", ctx.legacy_root)
        ash_coords, _ = _derive_ashveil_sample_coords(b, ctx, limit=5)
        self.assertGreater(len(ash_coords), 0)
        ax, az = ash_coords[0]
        with tempfile.TemporaryDirectory() as td:
            wdir = Path(td) / "world"
            reg = wdir / "region"
            reg.mkdir(parents=True)
            cx, cz = ax >> 4, az >> 4
            pal = [{"Name": "minecraft:snow"}]
            ch = {
                "DataVersion": mca.NbtInt(2860),
                "xPos": mca.NbtInt(cx),
                "zPos": mca.NbtInt(cz),
                "sections": [
                    {"Y": mca.NbtByte(5), "block_states": {"palette": pal}, "biomes": {"palette": ["minecraft:plains"]}},
                ],
            }
            mca.write_region_mca(str(reg / f"r.{cx>>5}.{cz>>5}.mca"), {(cx, cz): ch})
            r = wm.check_f11_highland_water_and_ashveil_no_snow(
                wdir, b["height_y"], b["water_y"], ashveil_coords=[(ax, az)], highland_coords=[], legacy_root=ctx.legacy_root
            )
            self.assertFalse(r["passed"])

    def test_t2_f11_05_reject_single_biome_plains_only_export(self):
        ctx = get_target_context()
        b = _get_bundle()
        sample_coords = _derive_biome_sample_coords(b, ctx)
        res_ok = wm.check_f11_biome_diversity(
            ctx.v2_world_dir, sample_coords=sample_coords, min_biomes=8, legacy_root=ctx.legacy_root
        )
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        mca = load_legacy_module("mca_reader", ctx.legacy_root)
        with tempfile.TemporaryDirectory() as td:
            wdir = Path(td) / "world"
            reg = wdir / "region"
            reg.mkdir(parents=True)
            ch = {
                "DataVersion": mca.NbtInt(2860),
                "xPos": mca.NbtInt(0),
                "zPos": mca.NbtInt(0),
                "sections": [
                    {"Y": mca.NbtByte(4), "block_states": {"palette": [{"Name": "minecraft:stone"}]}, "biomes": {"palette": ["minecraft:plains"]}},
                ],
            }
            mca.write_region_mca(str(reg / "r.0.0.mca"), {(0, 0): ch})
            r = wm.check_f11_biome_diversity(wdir, sample_coords=[(4, 64, 4)], min_biomes=8, legacy_root=ctx.legacy_root)
            self.assertFalse(r["passed"])


class TestTier2F12ServerAndQaBoundaries(unittest.TestCase):
    def test_t2_f12_01_reject_port_collision_or_wrong_world_name(self):
        ctx = get_target_context()
        self.assertTrue(sq.check_f12_server_config_and_assets(ctx.v2_server_dir, ctx.v2_maps_dir)["passed"])
        with tempfile.TemporaryDirectory() as td:
            srv = Path(td) / "srv"
            shutil.copytree(ctx.v2_server_dir, srv, ignore=shutil.ignore_patterns("world_three_continents_v2*", "session.lock"))
            (srv / "server.properties").write_text("server-port=25566\nlevel-name=world_three_continents_outline\n", encoding="utf-8")
            self.assertFalse(sq.check_f12_server_config_and_assets(srv, ctx.v2_maps_dir)["passed"])

    def test_t2_f12_02_reject_stale_desynced_plugin_map_asset(self):
        ctx = get_target_context()
        res_ok = sq.check_f12_server_config_and_assets(ctx.v2_server_dir, ctx.v2_maps_dir)
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            srv = Path(td) / "srv"
            shutil.copytree(ctx.v2_server_dir, srv, ignore=shutil.ignore_patterns("world_three_continents_v2*", "session.lock"))
            (srv / "plugins" / "IsekaiRpg" / "continents-v2-map.png").write_bytes(b"TAMPERED_PNG")
            self.assertFalse(sq.check_f12_server_config_and_assets(srv, ctx.v2_maps_dir)["passed"])

    def test_t2_f12_03_letterbox_margin_click_boundaries(self):
        proj = sq.MapProjectionV2()
        rect = proj.rect(384, 256)
        self.assertEqual(rect, (12, 0, 360, 256))
        self.assertIsNone(proj.destination(11.9, 100.0, rect))
        self.assertIsNone(proj.destination(372.0, 100.0, rect))
        self.assertEqual(proj.destination(12.0, 0.0, rect), (0, 0))
        dest_br = proj.destination(371.99, 255.99, rect)
        self.assertIsNotNone(dest_br)
        self.assertTrue(1795 <= dest_br[0] <= 1799 and 1275 <= dest_br[1] <= 1279)

    def test_t2_f12_04_reject_blank_or_corrupt_screenshot(self):
        ctx = get_target_context()
        self.assertTrue(sq.check_f12_qa_screenshots(ctx.v2_qa_dir, min_count=5)["passed"])
        with tempfile.TemporaryDirectory() as td:
            qd = Path(td) / "qa"
            qd.mkdir()
            for i in range(5):
                Image.new("RGB", (1152, 720), (0, 0, 0)).save(qd / f"blank_{i}.png")
            self.assertFalse(sq.check_f12_qa_screenshots(qd, min_count=5)["passed"])

    def test_t2_f12_05_reject_missing_ocean_rejection_in_qa_log(self):
        ctx = get_target_context()
        self.assertTrue(sq.check_f12_qa_logs(ctx.v2_qa_dir)["passed"])
        with tempfile.TemporaryDirectory() as td:
            qd = Path(td) / "qa"
            qd.mkdir()
            (qd / "qa_results.json").write_text(
                json.dumps({"passed": True, "protocol": 772, "qa_port": 25650, "ocean_rejected": False}),
                encoding="utf-8",
            )
            self.assertFalse(sq.check_f12_qa_logs(qd)["passed"])


class TestTier2F13CommAndPreservationBoundaries(unittest.TestCase):
    def test_t2_f13_01_reject_altered_baseline_rpg1_answer(self):
        ctx = get_target_context()
        comm = ctx.project_root / "개발자-소통.md"
        self.assertTrue(dc.check_comm_baseline_preservation(comm, legacy_root=ctx.legacy_root)["passed"])
        txt = comm.read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            bad = Path(td) / "comm.md"
            bad.write_text(txt.replace("(422, 114, 38)", "(999, 999, 999)"), encoding="utf-8")
            self.assertFalse(dc.check_comm_baseline_preservation(bad, legacy_root=ctx.legacy_root)["passed"])

    def test_t2_f13_02_reject_non_fixed_staff_name_in_v2_ticket(self):
        ctx = get_target_context()
        comm = ctx.project_root / "개발자-소통.md"
        txt = comm.read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            bad = Path(td) / "comm.md"
            bad.write_text(
                txt + "\n### [지형-99] [요청] 테스트\n- 진행 중 | 지형 설계자 → AI 에이전트\n- 작업 범위 | maps/v2/\n- 확인 결과 | 진행 중\n",
                encoding="utf-8",
            )
            self.assertFalse(dc.check_comm_v2_tickets_format(bad, legacy_root=ctx.legacy_root)["passed"])

    def test_t2_f13_03_reject_contradictory_done_status(self):
        ctx = get_target_context()
        comm = ctx.project_root / "개발자-소통.md"
        txt = comm.read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as td:
            bad = Path(td) / "comm.md"
            bad.write_text(
                txt + "\n### [RPG 총괄-99] [요청] 모순\n- 완료 | RPG 총괄 → 월드·건축 직원\n- 작업 범위 | maps/v2/\n- 확인 결과 | 인게임 검증은 미실시 (확인 필요)\n",
                encoding="utf-8",
            )
            self.assertFalse(dc.check_comm_v2_evidence_and_noncontradiction(bad, ctx.project_root, legacy_root=ctx.legacy_root, verify_files_exist=False)["passed"])

    def test_t2_f13_04_reject_missing_coords_or_evidence_in_done_v2_ticket(self):
        ctx = get_target_context()
        comm = ctx.project_root / "개발자-소통.md"
        txt = comm.read_text(encoding="utf-8")
        # Keep only baseline up to ### [RPG 총괄-10] and replace with coord-less 완료 ticket
        prefix = txt.split("### [RPG 총괄-10]")[0]
        with tempfile.TemporaryDirectory() as td:
            bad = Path(td) / "comm.md"
            bad.write_text(
                prefix + "\n### [RPG 총괄-10] [요청] 증거 누락\n- 완료 | RPG 총괄 → 월드·건축 직원\n- 작업 범위 | maps/v2/\n- 확인 결과 | 확인 완료\n",
                encoding="utf-8",
            )
            self.assertFalse(dc.check_comm_v2_evidence_and_noncontradiction(bad, ctx.project_root, legacy_root=ctx.legacy_root, verify_files_exist=False)["passed"])

    def test_t2_f13_05_reject_port_25567_or_v1_world_collision(self):
        ctx = get_target_context()
        res_ok = sq.check_f12_server_config_and_assets(ctx.v2_server_dir, ctx.v2_maps_dir)
        self.assertTrue(res_ok["passed"], res_ok["errors"])
        with tempfile.TemporaryDirectory() as td:
            srv = Path(td) / "srv"
            shutil.copytree(ctx.v2_server_dir, srv, ignore=shutil.ignore_patterns("world_three_continents_v2*", "session.lock"))
            (srv / "server.properties").write_text("server-port=25567\nlevel-name=world_three_continents_v2\n", encoding="utf-8")
            self.assertFalse(sq.check_f12_server_config_and_assets(srv, ctx.v2_maps_dir)["passed"])

    def test_t2_f13_06_reject_tampered_preserved_first_pass_file(self):
        from conftest_v2 import (
            MAPS_1ST_PASS_MANIFEST,
            OUTLINE_DEV_MANIFEST,
            TESTS_E2E_MANIFEST,
            WORK_RPG9_QA_EXPECTED_COUNT,
            WORK_RPG9_QA_MANIFEST,
        )

        ctx = get_target_context()
        self.assertTrue(
            dc.check_preservation_manifest(ctx.project_root, ctx.server_root, custom_manifest=ctx.preservation_manifest)["passed"]
        )
        manifest = ctx.preservation_manifest or {
            "tests_e2e": TESTS_E2E_MANIFEST,
            "maps_1st_pass": MAPS_1ST_PASS_MANIFEST,
            "work_rpg9_qa_count": WORK_RPG9_QA_EXPECTED_COUNT,
            "work_rpg9_qa": WORK_RPG9_QA_MANIFEST,
            "outline_dev": OUTLINE_DEV_MANIFEST,
        }
        # Copy preserved manifest files into an isolated temp tree and tamper ONLY outline-locations.json
        with tempfile.TemporaryDirectory() as td:
            proj = Path(td) / "proj"
            srv = Path(td) / "srv"
            for rel in manifest["tests_e2e"]:
                dst = proj / "tests" / "e2e" / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(ctx.project_root / "tests" / "e2e" / rel, dst)
            for rel in manifest["maps_1st_pass"]:
                dst = proj / "maps" / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(ctx.project_root / "maps" / rel, dst)
            src_qa9 = ctx.project_root / "work" / ".rpg-9-qa"
            dst_qa9 = proj / "work" / ".rpg-9-qa"
            for rel in manifest["work_rpg9_qa"]:
                dst = dst_qa9 / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(src_qa9 / rel, dst)
            # Mirror remaining non-manifest files in work/.rpg-9-qa as zero-byte stubs so file count matches cleanly
            if sum(1 for p in dst_qa9.rglob("*") if p.is_file()) < manifest["work_rpg9_qa_count"]:
                for src_f in src_qa9.rglob("*"):
                    if src_f.is_file():
                        rel_f = src_f.relative_to(src_qa9)
                        dst_f = dst_qa9 / rel_f
                        if not dst_f.exists():
                            dst_f.parent.mkdir(parents=True, exist_ok=True)
                            dst_f.write_bytes(b"")
            for rel in manifest["outline_dev"]:
                dst = srv / "three-continents-outline-dev" / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(ctx.server_root / "three-continents-outline-dev" / rel, dst)

            # Tamper ONLY outline-locations.json
            (proj / "maps" / "outline-locations.json").write_text("TAMPERED", encoding="utf-8")
            res = dc.check_preservation_manifest(proj, srv, custom_manifest=ctx.preservation_manifest)
            self.assertFalse(res["passed"])
            self.assertEqual(len(res["errors"]), 1, res["errors"])
            self.assertIn("outline-locations.json", res["errors"][0])
