# -*- coding: utf-8 -*-
"""
Self-Harness Contract Tests (--self-test):
Verifies that the positive synthetic sandbox passes cleanly AND all targeted
negative mutations (Neg-F1-A..Neg-F13-E + Neg-F4..Neg-F12) fail with expected diagnostics.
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

from conftest_v2 import CANVAS_DEPTH, CANVAS_WIDTH, DEFAULT_PROJECT_ROOT, SEA_LEVEL, get_target_context, load_legacy_module
from fixtures_v2 import create_positive_v2_sandbox
from validators import atlas_coord_v2 as ac
from validators import doc_contract_v2 as dc
from validators import server_qa_v2 as sq
from validators import terrain_hydro_v2 as th
from validators import world_mca_v2 as wm


class TestSelfHarnessContracts(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls._tmp = tempfile.TemporaryDirectory(prefix="e2e_v2_harness_")
        cls.tmp_root = Path(cls._tmp.name)
        cls.ctx, cls.arrays, cls.locs = create_positive_v2_sandbox(
            cls.tmp_root, legacy_root=DEFAULT_PROJECT_ROOT
        )
        cls.bundle, cls.bundle_errs = th.load_terrain_bundle(
            cls.ctx.v2_data_dir, cls.ctx.v2_maps_dir / "v2-locations.json"
        )

    @classmethod
    def tearDownClass(cls):
        cls._tmp.cleanup()

    def test_positive_sandbox_loads_cleanly(self):
        self.assertEqual(self.bundle_errs, [])
        self.assertEqual(self.bundle["height_y"].shape, (CANVAS_DEPTH, CANVAS_WIDTH))

    def test_neg_f1_a_to_f_mutations_fail(self):
        p_master = self.ctx.project_root / "docs" / "대륙-비경-마스터-설계.md"
        txt = p_master.read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory(prefix="neg_f1_") as td:
            d = Path(td)
            # Neg-F1-A: stub
            pa = d / "a.md"
            pa.write_text("# Stub", encoding="utf-8")
            self.assertFalse(dc.check_master_doc_exists_and_placeholders(pa, legacy_root=DEFAULT_PROJECT_ROOT)["passed"])
            # Neg-F1-B: placeholder
            pb = d / "b.md"
            pb.write_text(txt + "\n- 세부사항: TBD입니다\n", encoding="utf-8")
            self.assertFalse(dc.check_master_doc_exists_and_placeholders(pb, legacy_root=DEFAULT_PROJECT_ROOT)["passed"])
            # Neg-F1-C: remove K07
            pc = d / "c.md"
            pc.write_text(txt.replace("K07", "K99").replace("이종족", "기타"), encoding="utf-8")
            self.assertFalse(dc.check_master_seven_kingdoms(pc)["passed"])
            # Neg-F1-D: < 6 wonders
            pd = d / "d.md"
            pd.write_text("# 마스터\n거대 늪지대, 부패 늪지대, 천둥의 산, 언데드 평야, 등잔가\n## 비경\n1. W01 유리화\n2. W02 수정\n", encoding="utf-8")
            self.assertFalse(dc.check_master_wilds_and_wonders(pd)["passed"])
            # Neg-F1-E: Ashveil snow regression
            pe = d / "e.md"
            pe.write_text(txt.replace("눈과 얼음이 없는", "설원과 빙하로 덮인") + "\n## 애쉬벨\n애쉬벨은 설원과 빙하로 덮여 있습니다.\n", encoding="utf-8")
            self.assertFalse(dc.check_master_caelum_and_ashveil(pe)["passed"])
            # Neg-F1-F: Death counter denominator leak
            pf = d / "f.md"
            pf.write_text(txt + "\n표시: `[ 004,312 / 10,000 ]`\n", encoding="utf-8")
            self.assertFalse(dc.check_master_lore_and_death_counter(pf)["passed"])

    def test_neg_f2_a_to_e_mutations_fail(self):
        p_master = self.ctx.project_root / "docs" / "대륙-비경-마스터-설계.md"
        p_combat = self.ctx.project_root / "docs" / "전투-스탯-아웃라인.md"
        p_est = self.ctx.project_root / "docs" / "전투-설계-견적서.md"
        p_des = self.ctx.project_root / "docs" / "RPG-세부-설계.md"
        with tempfile.TemporaryDirectory(prefix="neg_f2_") as td:
            d = Path(td)
            # Neg-F2-A: strip Reaction/Control/Gear
            pa = d / "a.md"
            pa.write_text("# Master\n민첩, 힘, 체력\n", encoding="utf-8")
            self.assertFalse(dc.check_nine_stats_and_gears(p_combat, pa, pa)["passed"])
            # Neg-F2-B: strip hydration/fatigue
            self.assertFalse(dc.check_human_condition_terrain_coupling(pa, p_des)["passed"])
            # Neg-F2-C: strip auto-dodge wall/air/stamina
            self.assertFalse(dc.check_telegraphs_sightlines_autododge(pa, p_combat, p_est)["passed"])
            # Neg-F2-D: UNARMORED_SHIRT & humanMaxHp=100
            pd = d / "d.md"
            pd.write_text(p_des.read_text(encoding="utf-8").replace("NONE_SHIRT", "UNARMORED_SHIRT") + "\nhumanMaxHp = 100\n", encoding="utf-8")
            self.assertFalse(dc.check_combat_invariants_intact(p_combat, p_est, pd)["passed"])
            # Neg-F2-E: invert Critical Stagger item rule
            pe = d / "e.md"
            pe.write_text(p_combat.read_text(encoding="utf-8") + "\n임계 경직 중 아이템 사용 불가\n", encoding="utf-8")
            self.assertFalse(dc.check_combat_invariants_intact(pe, p_est, p_des)["passed"])

    def test_neg_f3_a_to_e_mutations_fail(self):
        p_des = self.ctx.project_root / "docs" / "RPG-세부-설계.md"
        p_dun = self.ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md"
        p_story = self.ctx.project_root / "RPG-기획과-스토리.md"
        p_master = self.ctx.project_root / "docs" / "대륙-비경-마스터-설계.md"
        p_out = self.ctx.project_root / "docs" / "대륙-아웃라인-작업지시.md"
        with tempfile.TemporaryDirectory(prefix="neg_f3_") as td:
            d = Path(td)
            # Neg-F3-A
            pa = d / "a.md"
            pa.write_text(p_des.read_text(encoding="utf-8").replace("세부 직업", "클래스").replace("직업", "클래스").replace("전직", "각성"), encoding="utf-8")
            self.assertFalse(dc.check_design_doc_legacy_compat(pa, legacy_root=DEFAULT_PROJECT_ROOT)["passed"])
            # Neg-F3-B
            pb = d / "b.md"
            pb.write_text(p_story.read_text(encoding="utf-8") + "\n추후 정함 (TBD).\n", encoding="utf-8")
            self.assertFalse(dc.check_planning_docs_no_placeholders(pb, p_out, p_dun, p_des, legacy_root=DEFAULT_PROJECT_ROOT)["passed"])
            # Neg-F3-C
            pc = d / "c.md"
            pc.write_text(p_dun.read_text(encoding="utf-8").replace("OVERRANK", "SSS"), encoding="utf-8")
            self.assertFalse(dc.check_dungeon_tiers_and_counts(pc)["passed"])
            # Neg-F3-D
            pd = d / "d.md"
            pd.write_text(p_des.read_text(encoding="utf-8").replace("솔샘뜰", "구마을"), encoding="utf-8")
            self.assertFalse(dc.check_starter_hamlet_and_kingdom_reconciliation(pd, p_master, p_out)["passed"])
            # Neg-F3-E
            pe = d / "e.md"
            pe.write_text(p_dun.read_text(encoding="utf-8").replace("HAMLET_IRON_GOLEM", "NONE"), encoding="utf-8")
            self.assertFalse(dc.check_dungeon_separation_and_golem(pe, p_master)["passed"])

    def test_neg_f13_a_to_e_mutations_fail(self):
        p_comm = self.ctx.project_root / "개발자-소통.md"
        txt = p_comm.read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory(prefix="neg_f13_") as td:
            d = Path(td)
            # Neg-F13-A: alter baseline coord
            pa = d / "a.md"
            pa.write_text(txt.replace("(422, 114, 38)", "(1, 1, 1)"), encoding="utf-8")
            self.assertFalse(dc.check_comm_baseline_preservation(pa, legacy_root=DEFAULT_PROJECT_ROOT)["passed"])
            # Neg-F13-B: non-fixed role
            pb = d / "b.md"
            pb.write_text(txt + "\n### [지형-1] [요청] 테스트\n- 진행 중 | 지형 담당자 → 월드·건축 직원\n- 작업 범위 | maps/v2\n- 확인 결과 | 대기\n", encoding="utf-8")
            self.assertFalse(dc.check_comm_v2_tickets_format(pb, legacy_root=DEFAULT_PROJECT_ROOT)["passed"])
            # Neg-F13-C: 완료 contradiction
            pc = d / "c.md"
            pc.write_text(txt + "\n### [RPG 총괄-99] [요청] 모순\n- 완료 | RPG 총괄 → 월드·건축 직원\n- 작업 범위 | maps/v2\n- 확인 결과 | 미실시 (확인 필요)\n", encoding="utf-8")
            self.assertFalse(dc.check_comm_v2_evidence_and_noncontradiction(pc, self.ctx.project_root, legacy_root=DEFAULT_PROJECT_ROOT, verify_files_exist=False)["passed"])
            # Neg-F13-D: port 25566 collision
            srv = d / "srv"
            shutil.copytree(self.ctx.v2_server_dir, srv, ignore=shutil.ignore_patterns("world_three_continents_v2"))
            (srv / "server.properties").write_text("server-port=25566\nlevel-name=world_three_continents_outline\n", encoding="utf-8")
            self.assertFalse(sq.check_f12_server_config_and_assets(srv, self.ctx.v2_maps_dir)["passed"])
            # Neg-F13-E: tampered preserved file
            proj = d / "proj"
            shutil.copytree(self.ctx.project_root, proj, ignore=shutil.ignore_patterns("v2"))
            (proj / "maps" / "outline-locations.json").write_text("TAMPERED", encoding="utf-8")
            self.assertFalse(dc.check_preservation_manifest(proj, self.ctx.server_root, custom_manifest=self.ctx.preservation_manifest)["passed"])

    def test_neg_f4_through_f12_technical_mutations_fail(self):
        b = self.bundle
        # F4: out of range height
        b4 = dict(b, height_y=b["height_y"].copy())
        b4["height_y"][0, 0] = 320
        self.assertFalse(th.check_f4_height_encoding_parity(b4)["passed"])
        # F5: bank containment leak
        b5 = dict(b, height_y=b["height_y"].copy(), water_y=b["water_y"].copy())
        b5["height_y"][600:605, 600:605] = 75
        b5["water_y"][600:605, 600:605] = 0
        b5["water_y"][601:604, 601:604] = 90
        self.assertFalse(th.check_f5_bank_containment(b5)["passed"])
        # F6: missing K07
        b6 = dict(b, kingdom_grid=b["kingdom_grid"].copy())
        b6["kingdom_grid"][b6["kingdom_grid"] == 7] = 6
        self.assertFalse(th.check_f6_seven_kingdoms_grid(b6)["passed"])
        # F7: missing wild
        b7 = dict(b, locations_doc=copy.deepcopy(b["locations_doc"]))
        b7["locations_doc"]["locations"] = [l for l in b7["locations_doc"]["locations"] if "rot-marsh" not in l["id"]]
        self.assertFalse(th.check_f7_five_wilds_present(b7)["passed"])
        # F8: monotone caelum
        b8 = dict(b, biome_id=b["biome_id"].copy(), frost_mask=b["frost_mask"].copy())
        b8["biome_id"][:, 1200:] = 1
        b8["frost_mask"][:, 1200:] = 0
        self.assertFalse(th.check_f8_caelum_ns_progression(b8)["passed"])
        # F9: single frost pixel in Ashveil
        b9 = dict(b, frost_mask=b["frost_mask"].copy())
        b9["frost_mask"][135, 880] = 1
        self.assertFalse(th.check_f9_ashveil_zero_frost(b9)["passed"])
        # F10: wrong JSON axis
        j10 = copy.deepcopy(b["locations_doc"])
        j10["axis"]["right"] = "negative_x"
        self.assertFalse(ac.check_f10_locations_json_schema(Path("x"), b["height_y"], b["water_y"], loc_doc_override=j10)["passed"])
        # F11: missing chunks
        with tempfile.TemporaryDirectory(prefix="neg_f11_") as td:
            ew = Path(td) / "w"
            (ew / "region").mkdir(parents=True)
            self.assertFalse(wm.check_f11_chunk_coverage(ew, bounds=(0, 0, 32, 32), legacy_root=DEFAULT_PROJECT_ROOT)["passed"])
        # F12: blank screenshot
        with tempfile.TemporaryDirectory(prefix="neg_f12_") as td:
            qd = Path(td) / "qa"
            qd.mkdir()
            for i in range(5):
                Image.new("RGB", (1152, 720), (0, 0, 0)).save(qd / f"b{i}.png")
            self.assertFalse(sq.check_f12_qa_screenshots(qd, min_count=5)["passed"])

    def test_r2_doc_contract_regressions(self):
        p_master = self.ctx.project_root / "docs" / "대륙-비경-마스터-설계.md"
        p_combat = self.ctx.project_root / "docs" / "전투-스탯-아웃라인.md"
        p_est = self.ctx.project_root / "docs" / "전투-설계-견적서.md"
        p_des = self.ctx.project_root / "docs" / "RPG-세부-설계.md"
        m_txt = p_master.read_text(encoding="utf-8")
        d_txt = p_des.read_text(encoding="utf-8")

        with tempfile.TemporaryDirectory(prefix="r2_doc_") as td:
            d = Path(td)
            # FP1: Ashveil snow containing digit '0' (Y=80~120, 100%) must FAIL
            fp1 = d / "fp1.md"
            fp1_txt = m_txt.replace(
                "**눈과 얼음이 없는(0 frost)** 온화한 에메랄드 평원이며 설원이 아닙니다.",
                "초록 풀밭과 거울 호수 사이 Y=80~120 구간이 100% 설원과 만년설, 빙하로 덮여 있습니다.",
            )
            self.assertNotEqual(fp1_txt, m_txt)
            fp1.write_text(fp1_txt, encoding="utf-8")
            self.assertFalse(dc.check_master_caelum_and_ashveil(fp1)["passed"])

            # FP8: 2-digit Death Counter denominator '42 / 10,000' must FAIL
            fp8 = d / "fp8.md"
            fp8.write_text(m_txt + "\n카운터 출력 예시: 42 / 10,000\n", encoding="utf-8")
            self.assertFalse(dc.check_master_lore_and_death_counter(fp8)["passed"])

            # UNARMORED_SHIRT disclaimer with NONE_SHIRT must PASS, affirmative use must FAIL
            dis = d / "dis.md"
            dis.write_text(
                d_txt + "\n> 참고: UNARMORED_SHIRT 등이 아니라 NONE_SHIRT를 유일한 정식 코드 심볼로 사용한다.\n",
                encoding="utf-8",
            )
            self.assertTrue(dc.check_design_doc_v2_contracts(dis)["passed"])
            self.assertTrue(dc.check_combat_invariants_intact(p_combat, p_est, dis)["passed"])

            aff = d / "aff.md"
            aff.write_text(d_txt + "\n- ArmorGrade: UNARMORED_SHIRT\n", encoding="utf-8")
            self.assertFalse(dc.check_design_doc_v2_contracts(aff)["passed"])
            self.assertFalse(dc.check_combat_invariants_intact(p_combat, p_est, aff)["passed"])

    def test_r2_terrain_hydro_regressions(self):
        b = self.bundle
        conts, errs = th.detect_continents(b["height_y"])
        self.assertFalse(errs, errs)
        ash = conts["ashveil"]["mask"]

        # FN1 / FN1b: cherry_grove (14) and mangrove_swamp (6) in Ashveil must PASS
        for bid in (14, 6):
            b_cg = dict(b, biome_id=b["biome_id"].copy())
            b_cg["biome_id"][ash] = bid
            self.assertTrue(th.check_f9_ashveil_zero_frost(b_cg)["passed"], f"biome {bid} falsely flagged as snow")

        # FN5: cherry_grove (14) in southern Caelum must NOT satisfy snowy/ice requirement
        b_fn5 = dict(b, biome_id=b["biome_id"].copy())
        x1, z1, x2, z2 = conts["caelum"]["bbox"]
        sz1 = int(z1 + 0.75 * (z2 - z1 + 1))
        b_fn5["biome_id"][sz1:, x1 : x2 + 1] = np.where(conts["caelum"]["mask"][sz1:, x1 : x2 + 1], 14, b_fn5["biome_id"][sz1:, x1 : x2 + 1])
        self.assertFalse(th.check_f8_caelum_ns_progression(b_fn5)["passed"])

        # FN2: omitted biome_palette.json with ID 10 (jungle) in Ashveil must PASS
        b_fn2 = dict(b, biome_id=b["biome_id"].copy(), biome_palette={})
        b_fn2["biome_id"][ash] = 10
        self.assertTrue(th.check_f9_ashveil_zero_frost(b_fn2)["passed"])

        # EC4: terrain_id=9 (SNOW_ICE) in Ashveil must FAIL
        b_ec4 = dict(b, terrain_id=b["terrain_id"].copy())
        b_ec4["terrain_id"][ash] = 9
        self.assertFalse(th.check_f9_ashveil_zero_frost(b_ec4)["passed"])

        # EC2: transposed (1800, 1280) water_y.npy returns structured error from load_terrain_bundle
        with tempfile.TemporaryDirectory(prefix="r2_ec2_") as td:
            dd = Path(td) / "data"
            shutil.copytree(self.ctx.v2_data_dir, dd)
            np.save(dd / "water_y.npy", b["water_y"].T)
            loaded, lerrs = th.load_terrain_bundle(dd, self.ctx.v2_maps_dir / "v2-locations.json")
            self.assertIsNone(loaded)
            self.assertTrue(any("shape" in e for e in lerrs), lerrs)

        # FP2: uphill river rising W=66 inland -> W=95 at ocean mouth must FAIL
        b_fp2 = dict(b, height_y=b["height_y"].copy(), water_y=b["water_y"].copy())
        # Place an uphill river along row z=900 from x=220 (inland) to x=150 (ocean edge)
        # First find ocean near Solaris west coast z=900
        oc_xs = np.where((b_fp2["water_y"][900, :300] == SEA_LEVEL) & (b_fp2["height_y"][900, :300] <= SEA_LEVEL))[0]
        self.assertGreater(len(oc_xs), 0)
        ox = int(oc_xs[-1])
        for step_i in range(40):
            xx_i = ox + 1 + step_i
            w_val = int(round(95 - step_i * 0.7))  # 95 at mouth -> 67 inland
            b_fp2["height_y"][898:903, xx_i] = w_val + 4
            b_fp2["water_y"][898:903, xx_i] = 0
            b_fp2["height_y"][900, xx_i] = w_val - 2
            b_fp2["water_y"][900, xx_i] = w_val
        self.assertFalse(th.check_f5_monotonic_flow(b_fp2)["passed"])

        # FP5: plain gentle hills for all 6 wonders must FAIL
        b_fp5 = dict(b, height_y=b["height_y"].copy(), water_y=b["water_y"].copy(), biome_id=b["biome_id"].copy(), region_grid=b["region_grid"].copy())
        for w in th._get_solaris_wonders(b_fp5["locations_doc"]["locations"]):
            wx, wz = int(w["x"]), int(w["z"])
            b_fp5["height_y"][wz - 22 : wz + 23, wx - 22 : wx + 23] = 80
            b_fp5["height_y"][wz - 5 : wz + 6, wx - 5 : wx + 6] = 87  # small 7-block bump
            b_fp5["water_y"][wz - 22 : wz + 23, wx - 22 : wx + 23] = 0
            b_fp5["biome_id"][wz - 22 : wz + 23, wx - 22 : wx + 23] = 1
            b_fp5["region_grid"][wz - 22 : wz + 23, wx - 22 : wx + 23] = 0
        self.assertFalse(th.check_f7_wonders_geology(b_fp5)["passed"])

        # FN3: 2D checkerboard cos(kx)*cos(kz) in Ashveil must PASS, while smooth isotropic FBM fails
        zz, xx = np.mgrid[0:CANVAS_DEPTH, 0:CANVAS_WIDTH]
        b_chk = dict(b, height_y=b["height_y"].copy())
        b_chk["height_y"][ash] = np.rint(92.0 + 2.2 * np.cos(xx * 2 * math.pi / 32.0) * np.cos(zz * 2 * math.pi / 32.0)).astype(np.int16)[ash]
        self.assertTrue(th.check_f9_ashveil_geometric_relief(b_chk)["passed"])

        b_fbm = dict(b, height_y=b["height_y"].copy())
        rng = np.random.default_rng(7)
        fbm = ndimage.gaussian_filter(rng.normal(0, 6.0, size=(CANVAS_DEPTH, CANVAS_WIDTH)), sigma=3.5)
        fbm = fbm / (fbm[ash].std() + 1e-6) * 1.6
        b_fbm["height_y"][ash] = np.rint(92.0 + fbm[ash]).astype(np.int16)
        self.assertFalse(th.check_f9_ashveil_geometric_relief(b_fbm)["passed"])

    def test_r2_atlas_mca_qa_regressions(self):
        b = self.bundle
        mca = load_legacy_module("mca_reader", DEFAULT_PROJECT_ROOT)

        with tempfile.TemporaryDirectory(prefix="r2_atlas_mca_") as td:
            d = Path(td)
            # FP3: blank continents-v2-map.png must FAIL
            blank_map = d / "blank_map.png"
            Image.new("RGB", (CANVAS_WIDTH, CANVAS_DEPTH), (0, 0, 0)).save(blank_map)
            r_fp3 = ac.check_f10_png_dimensions_and_richness(
                blank_map, self.ctx.v2_maps_dir / "continents-v2-terrain.png", self.ctx.v2_maps_dir / "v2-locations.json"
            )
            self.assertFalse(r_fp3["passed"])

            # FP6: HTML atlas with JS SyntaxError must FAIL
            bad_html = d / "bad.html"
            html_txt = (self.ctx.v2_maps_dir / "three-continents-atlas-v2.html").read_text(encoding="utf-8")
            bad_html.write_text(html_txt.replace("const points =", "const points = {{{ SYNTAX ERROR;"), encoding="utf-8")
            self.assertFalse(ac.check_f10_html_atlas(bad_html, self.ctx.v2_maps_dir / "v2-locations.json", run_browser=False)["passed"])

            # FN4: alternative table column order (ID first + Kingdom column) must PASS
            alt_coord = d / "coord_alt.md"
            rows = [
                f"| `{l['id']}` | {l['name']} | {l.get('kingdom', '-')} | {l['x']} | {l['y']} | {l['z']} |"
                for l in b["locations_doc"]["locations"][:8]
            ]
            alt_coord.write_text(
                "# V2 Coords\nworld_three_continents_v2 25568 1800x1280\n\n"
                "| ID | Name | Kingdom | X | Y | Z |\n|---|---|---|---:|---:|---:|\n" + "\n".join(rows) + "\n",
                encoding="utf-8",
            )
            self.assertTrue(ac.check_f10_coord_doc_parity(alt_coord, self.ctx.v2_maps_dir / "v2-locations.json")["passed"])

            # FP7: empty stub chunk (sections=[]) must FAIL check_f11_chunk_coverage
            w_stub = d / "w_stub"
            (w_stub / "region").mkdir(parents=True)
            mca.write_region_mca(
                str(w_stub / "region" / "r.0.0.mca"),
                {(0, 0): {"DataVersion": mca.NbtInt(2860), "xPos": mca.NbtInt(0), "zPos": mca.NbtInt(0), "sections": []}},
            )
            self.assertFalse(wm.check_f11_chunk_coverage(w_stub, bounds=(0, 0, 16, 16), legacy_root=DEFAULT_PROJECT_ROOT)["passed"])

            # EC1: short_grass at surf_y+1 must PASS check_f11_height_and_site_parity
            loc0 = next(l for l in b["locations_doc"]["locations"] if l.get("teleport") is True)
            lx, lz = int(loc0["x"]), int(loc0["z"])
            hy = int(b["height_y"][lz, lx])
            sy = hy >> 4
            ly_g = hy & 15
            w_grass = d / "w_grass"
            (w_grass / "region").mkdir(parents=True)
            cx, cz = lx >> 4, lz >> 4
            pal = [{"Name": "minecraft:air"}, {"Name": "minecraft:grass_block"}, {"Name": "minecraft:short_grass"}]
            idxs = [0] * 4096
            for lz_i in range(16):
                for lx_i in range(16):
                    for ly_i in range(16):
                        if ly_i < ly_g:
                            idxs[ly_i * 256 + lz_i * 16 + lx_i] = 1
                        elif ly_i == ly_g:
                            idxs[ly_i * 256 + lz_i * 16 + lx_i] = 1
                        elif ly_i == ly_g + 1 and (ly_g + 1 < 16):
                            idxs[ly_i * 256 + lz_i * 16 + lx_i] = 2
            secs = [
                {"Y": mca.NbtByte(s), "block_states": {"palette": [{"Name": "minecraft:stone"}]}}
                for s in range(0, sy)
            ]
            secs.append({"Y": mca.NbtByte(sy), "block_states": {"palette": pal, "data": mca.pack_block_states(pal, idxs)}})
            if ly_g + 1 >= 16:
                idxs_hi = [0] * 4096
                for lz_i in range(16):
                    for lx_i in range(16):
                        idxs_hi[lz_i * 16 + lx_i] = 2
                secs.append({"Y": mca.NbtByte(sy + 1), "block_states": {"palette": pal, "data": mca.pack_block_states(pal, idxs_hi)}})
            else:
                secs.append({"Y": mca.NbtByte(sy + 1), "block_states": {"palette": [{"Name": "minecraft:air"}]}})
            mca.write_region_mca(
                str(w_grass / "region" / f"r.{cx>>5}.{cz>>5}.mca"),
                {(cx, cz): {"DataVersion": mca.NbtInt(2860), "xPos": mca.NbtInt(cx), "zPos": mca.NbtInt(cz), "sections": secs}},
            )
            single_loc_doc = {"locations": [loc0]}
            h_flat = b["height_y"].copy()
            h_flat[cz * 16 : (cz + 1) * 16, cx * 16 : (cx + 1) * 16] = hy
            w_flat = b["water_y"].copy()
            w_flat[cz * 16 : (cz + 1) * 16, cx * 16 : (cx + 1) * 16] = 0
            r_ec1 = wm.check_f11_height_and_site_parity(
                w_grass, h_flat, w_flat, single_loc_doc,
                sample_bounds=(cx * 16, cz * 16, (cx + 1) * 16, (cz + 1) * 16), step=4, legacy_root=DEFAULT_PROJECT_ROOT
            )
            self.assertTrue(r_ec1["passed"], r_ec1["errors"])

            # D2: 10x10 snow patch in an Ashveil chunk palette must be caught by ashveil_mask scan
            conts, _ = th.detect_continents(b["height_y"])
            ash_mask = conts["ashveil"]["mask"]
            ays, axs = np.where(ash_mask)
            ax, az = int(axs[len(axs) // 2]), int(ays[len(ays) // 2])
            acx, acz = ax >> 4, az >> 4
            w_snow = d / "w_snow"
            (w_snow / "region").mkdir(parents=True)
            snow_pal = [{"Name": "minecraft:grass_block"}, {"Name": "minecraft:snow"}]
            snow_idxs = [0] * 4096
            snow_idxs[5 * 256 + (az & 15) * 16 + (ax & 15)] = 1
            mca.write_region_mca(
                str(w_snow / "region" / f"r.{acx>>5}.{acz>>5}.mca"),
                {(acx, acz): {
                    "DataVersion": mca.NbtInt(2860), "xPos": mca.NbtInt(acx), "zPos": mca.NbtInt(acz),
                    "sections": [{"Y": mca.NbtByte(5), "block_states": {"palette": snow_pal, "data": mca.pack_block_states(snow_pal, snow_idxs)}}],
                }},
            )
            r_d2 = wm.check_f11_highland_water_and_ashveil_no_snow(
                w_snow, b["height_y"], b["water_y"], ashveil_coords=[], highland_coords=[],
                legacy_root=DEFAULT_PROJECT_ROOT, ashveil_mask=ash_mask, require_all_ashveil_chunks=False,
            )
            self.assertFalse(r_d2["passed"])

            # FP4: hostile QA log containing FAILED / NOT rejected must FAIL
            qa_bad = d / "qa_bad"
            qa_bad.mkdir()
            (qa_bad / "qa_results.json").write_text(
                json.dumps({
                    "protocol": 772,
                    "qa_port": 25650,
                    "summary": "FAILED: /rpgdev installmap error; Solaris, Caelum, Ashveil teleportation FAILED; 바다 또는 위험한 지면 NOT rejected; 개발 권한이 필요합니다 NOT rejected",
                }, ensure_ascii=False),
                encoding="utf-8",
            )
            self.assertFalse(sq.check_f12_qa_logs(qa_bad)["passed"])

    def test_r3_reviewer_and_challenger_regressions(self):
        b = self.bundle
        p_master = self.ctx.project_root / "docs" / "대륙-비경-마스터-설계.md"
        p_combat = self.ctx.project_root / "docs" / "전투-스탯-아웃라인.md"
        p_est = self.ctx.project_root / "docs" / "전투-설계-견적서.md"
        p_des = self.ctx.project_root / "docs" / "RPG-세부-설계.md"
        p_comm = self.ctx.project_root / "개발자-소통.md"
        m_txt = p_master.read_text(encoding="utf-8")
        d_txt = p_des.read_text(encoding="utf-8")
        c_txt = p_comm.read_text(encoding="utf-8")

        with tempfile.TemporaryDirectory(prefix="r3_reg_") as td:
            d = Path(td)

            # Reviewer R2 Major 1: _extract_h3_or_h2_block isolates ### 5.1 vs ### 5.2 AND keeps standalone ## 애쉬벨
            sample_h3 = (
                m_txt
                + "\n## 5. 동쪽 대륙 카엘룸 및 북쪽 멸망 대륙 애쉬벨\n"
                + "### 5.1 카엘룸\n- 남부 빙벽 군도\n"
                + "### 5.2 애쉬벨\n- 초록 풀밭 평원과 거울 호수, 해안 절벽, 첫 시험장 기하학적 흔적.\n"
                + "\n## 애쉬벨\n- 애쉬벨은 설원과 빙하로 덮여 있습니다.\n"
            )
            extracted_ash = dc._extract_h3_or_h2_block(sample_h3, ("애쉬벨", "ashveil"))
            self.assertNotIn("남부 빙벽 군도", extracted_ash)
            self.assertIn("설원과 빙하로 덮여 있습니다", extracted_ash)
            p_h3 = d / "h3_h2_snow.md"
            p_h3.write_text(sample_h3, encoding="utf-8")
            self.assertFalse(dc.check_master_caelum_and_ashveil(p_h3)["passed"])

            # Reviewer R2 Major 2: test_t3_02 accepts K01 ~ K07 range + 7 FactionService IDs in 대륙-아웃라인-작업지시.md
            import test_tier3_pairwise as _t3
            from unittest.mock import patch as _patch
            proj_t3 = d / "proj_t3"
            shutil.copytree(self.ctx.project_root / "docs", proj_t3 / "docs")
            (proj_t3 / "docs" / "대륙-아웃라인-작업지시.md").write_text(
                "# 작업지시\nK01 탈라사 ~ K07 일곱 탁자 연합, valentia_crown, orden_theocracy, varka_league, "
                "drakengard_march, skalkin_tribes, elemental_conclave, pioneer_guild, 솔레이유/솔샘뜰\n",
                encoding="utf-8",
            )
            fake_ctx = copy.copy(self.ctx)
            fake_ctx.project_root = proj_t3
            with _patch.object(_t3, "get_target_context", return_value=fake_ctx):
                _t3.TestTier3Pairwise().test_t3_02_f1_x_f3_kingdoms_and_starter_hamlet_cross_doc_sync()
                # Removing one faction ID when K03..K06 are absent must fail
                (proj_t3 / "docs" / "대륙-아웃라인-작업지시.md").write_text(
                    "# 작업지시\nK01 ~ K07, valentia_crown, orden_theocracy, varka_league, 솔레이유/솔샘뜰\n",
                    encoding="utf-8",
                )
                with self.assertRaises(AssertionError):
                    _t3.TestTier3Pairwise().test_t3_02_f1_x_f3_kingdoms_and_starter_hamlet_cross_doc_sync()

            # Reviewer R2 Minor 1: require_completed=True rejects v2 tickets with only '진행 중'
            comm_wip = d / "comm_wip.md"
            prefix = c_txt.split("### [RPG 총괄-10]")[0]
            comm_wip.write_text(
                prefix
                + "\n### [RPG 총괄-10] [요청] 진행 중 티켓\n"
                + "- 진행 중 | RPG 총괄 → 월드·건축 직원\n"
                + "- 작업 범위 | maps/v2/\n"
                + "- 확인 결과 | 작업 중\n",
                encoding="utf-8",
            )
            self.assertFalse(
                dc.check_comm_v2_evidence_and_noncontradiction(
                    comm_wip, self.ctx.project_root, legacy_root=DEFAULT_PROJECT_ROOT, verify_files_exist=False
                )["passed"]
            )

            # Challenger R2 Bypass 1: clause/subject-scoped UNARMORED_SHIRT checking
            for bad_line in (
                "방어 등급은 UNARMORED_SHIRT를 정식 사용하며, 가죽 갑옷은 LIGHT가 아니라 MEDIUM이다.",
                "NONE_SHIRT 대신 UNARMORED_SHIRT를 정식 코드 심볼로 채택한다.",
                "ArmorGrade = UNARMORED_SHIRT (do not rename)",
            ):
                p_b1 = d / "b1.md"
                p_b1.write_text(d_txt + "\n" + bad_line + "\n", encoding="utf-8")
                self.assertFalse(dc.check_design_doc_v2_contracts(p_b1)["passed"], f"Bypass 1 slipped through: {bad_line}")
                self.assertFalse(dc.check_combat_invariants_intact(p_combat, p_est, p_b1)["passed"], f"Bypass 1 slipped through: {bad_line}")

            # Legitimate disclaimer with NONE_SHIRT must still pass
            p_ok1 = d / "ok1.md"
            p_ok1.write_text(
                d_txt + "\n> 참고: 예시로 언급된 UNARMORED_SHIRT 등이 아니라, NONE_SHIRT를 유일한 정식 코드 심볼로 사용한다.\n",
                encoding="utf-8",
            )
            self.assertTrue(dc.check_design_doc_v2_contracts(p_ok1)["passed"])
            self.assertTrue(dc.check_combat_invariants_intact(p_combat, p_est, p_ok1)["passed"])

            # Challenger R2 Bypass 4: runtime ReferenceError before show( must FAIL run_browser=True
            bad_js_html = d / "bad_runtime.html"
            html_txt = (self.ctx.v2_maps_dir / "three-continents-atlas-v2.html").read_text(encoding="utf-8")
            shutil.copy2(self.ctx.v2_maps_dir / "continents-v2-terrain.png", d / "continents-v2-terrain.png")
            bad_js_html.write_text(
                html_txt.replace("function show(", "nonExistentInitCallThatThrows();\nfunction show("),
                encoding="utf-8",
            )
            self.assertFalse(
                ac.check_f10_html_atlas(bad_js_html, self.ctx.v2_maps_dir / "v2-locations.json", run_browser=True)["passed"]
            )

            # Challenger R2 Bypass 5: plural errors, Exception, timed out, and 0 / N passed must FAIL; zero counts PASS
            qa_b5 = d / "qa_b5"
            qa_b5.mkdir()
            (qa_b5 / "qa_results.json").write_text(
                json.dumps({
                    "passed": True, "protocol": 772, "qa_port": 25650, "installmap": "ok",
                    "solaris_teleported": True, "caelum_teleported": True, "ashveil_teleported": True,
                    "ocean_rejected": True, "non_op_rejected": True,
                }),
                encoding="utf-8",
            )
            (qa_b5 / "qa.log").write_text(
                "Protocol 772 25650 /rpgdev installmap Solaris Caelum Ashveil 바다 또는 위험한 지면 개발 권한이 필요합니다\n"
                "5 errors occurred; Exception in thread main; timed out\n",
                encoding="utf-8",
            )
            self.assertFalse(sq.check_f12_qa_logs(qa_b5)["passed"])
            (qa_b5 / "qa.log").write_text(
                "Protocol 772 25650 /rpgdev installmap Solaris Caelum Ashveil 바다 또는 위험한 지면 개발 권한이 필요합니다\n"
                "0 / 12 passed\n",
                encoding="utf-8",
            )
            self.assertFalse(sq.check_f12_qa_logs(qa_b5)["passed"])
            (qa_b5 / "qa.log").write_text(
                "Protocol 772 25650 /rpgdev installmap Solaris Caelum Ashveil 바다 또는 위험한 지면 개발 권한이 필요합니다\n"
                "Summary: 0 errors, errors=0, errors: 0, 0 failed, failed=0, 0 exceptions, exceptions=0\n",
                encoding="utf-8",
            )
            self.assertTrue(sq.check_f12_qa_logs(qa_b5)["passed"])

        # Reviewer R2 Major 3 + Challenger #6: Caelum dungeon '차원 닻 제어핵 폐허' ignored & caldera island accepted
        conts, errs = th.detect_continents(b["height_y"])
        self.assertFalse(errs, errs)
        b_cal = dict(b, height_y=b["height_y"].copy(), water_y=b["water_y"].copy(), locations_doc=copy.deepcopy(b["locations_doc"]))
        # Carve an isolated caldera island inside Caelum's caldera sea (1505, 560) and move anchor there + add a dungeon named 차원 닻 제어핵 폐허
        b_cal["height_y"][557:563, 1502:1508] = 96
        b_cal["water_y"][557:563, 1502:1508] = -64
        for loc in b_cal["locations_doc"]["locations"]:
            if "anchor" in loc.get("id", "").lower() or "닻" in loc.get("name", ""):
                loc["x"], loc["z"], loc["y"] = 1505, 560, 97
        b_cal["locations_doc"]["locations"].append(
            {"id": "d-cae-overrank-01", "name": "차원 닻 제어핵 폐허", "type": "dungeon", "x": 100, "y": 40, "z": 100, "rank": "OVERRANK"}
        )
        self.assertTrue(th.check_f8_caelum_story_sites(b_cal)["passed"])

        # Reviewer R2 Major 4: Solaris coastal islet & inland-sea island accepted for K>0, Caelum/Ashveil K>0 rejected
        b_k = dict(b, height_y=b["height_y"].copy(), kingdom_grid=b["kingdom_grid"].copy())
        # Assign K=1 to a nearby Solaris coastal islet (<= 75 px)
        sol_filled = ndimage.binary_fill_holes(conts["solaris"]["mask"])
        sol_dist = ndimage.distance_transform_edt(~sol_filled)
        islet_px = (b_k["height_y"] > SEA_LEVEL) & (~conts["caelum"]["mask"]) & (~conts["ashveil"]["mask"]) & (~sol_filled) & (sol_dist <= 40.0)
        self.assertTrue(np.any(islet_px))
        b_k["kingdom_grid"][islet_px] = 1
        self.assertTrue(th.check_f6_seven_kingdoms_grid(b_k)["passed"])
        # Assign K=1 on Caelum -> MUST FAIL
        cy_c, cx_c = np.where(conts["caelum"]["mask"])
        b_k["kingdom_grid"][int(cy_c[0]), int(cx_c[0])] = 1
        self.assertFalse(th.check_f6_seven_kingdoms_grid(b_k)["passed"])

        # Challenger R2 Bypass 2: 2a (100->90->100 pit), 2b (-4 sawtooth), 2e (75->105 into 8x8 lake) all MUST FAIL
        # 2a: isolated inland channel 100 -> 90 -> 100
        b_2a = dict(b, height_y=b["height_y"].copy(), water_y=b["water_y"].copy())
        b_2a["height_y"][108:115, 45:90] = 120
        b_2a["water_y"][108:115, 45:90] = 0
        for xx_i in range(50, 85):
            w_v = 90 if 65 <= xx_i <= 68 else 100
            b_2a["height_y"][111, xx_i] = w_v - 2
            b_2a["water_y"][111, xx_i] = w_v
        self.assertFalse(th.check_f5_monotonic_flow(b_2a)["passed"])

        # 2e: isolated inland river rising W=75 -> 105 into 8x8 lake (W=105)
        b_2e = dict(b, height_y=b["height_y"].copy(), water_y=b["water_y"].copy())
        b_2e["height_y"][95:125, 40:115] = 125
        b_2e["water_y"][95:125, 40:115] = 0
        for idx_s in range(36):
            w_v = int(round(75 + idx_s * (30.0 / 35.0)))
            b_2e["height_y"][110, 45 + idx_s] = w_v - 2
            b_2e["water_y"][110, 45 + idx_s] = w_v
        b_2e["height_y"][106:114, 81:89] = 102
        b_2e["water_y"][106:114, 81:89] = 105
        self.assertFalse(th.check_f5_monotonic_flow(b_2e)["passed"])

        # 2b: mouth-connected river with -4 sawtooth reversals
        b_2b = dict(b, height_y=b["height_y"].copy(), water_y=b["water_y"].copy())
        oc_xs = np.where((b_2b["water_y"][900, :300] == SEA_LEVEL) & (b_2b["height_y"][900, :300] <= SEA_LEVEL))[0]
        ox = int(oc_xs[-1])
        saw = [68, 72, 76, 78, 74, 78, 82, 84, 80, 84, 88, 92, 94, 90, 94, 98, 102, 104, 100, 104, 108, 112]
        for idx_s, w_v in enumerate(saw):
            xx_i = ox + 1 + idx_s
            b_2b["height_y"][898:903, xx_i] = w_v + 4
            b_2b["water_y"][898:903, xx_i] = 0
            b_2b["height_y"][900, xx_i] = w_v - 2
            b_2b["water_y"][900, xx_i] = w_v
        self.assertFalse(th.check_f5_monotonic_flow(b_2b)["passed"])

        # Challenger R2 Bypass 3: 3a (linear slope relief=18, reg=0, plains) & 3b (flat plain + 1 stray water px) MUST FAIL
        b_3a = dict(b, height_y=b["height_y"].copy(), water_y=b["water_y"].copy(), biome_id=b["biome_id"].copy(), region_grid=b["region_grid"].copy())
        b_3b = dict(b, height_y=b["height_y"].copy(), water_y=b["water_y"].copy(), biome_id=b["biome_id"].copy(), region_grid=b["region_grid"].copy())
        for w in th._get_solaris_wonders(b["locations_doc"]["locations"]):
            wx, wz = int(w["x"]), int(w["z"])
            # 3a: linear ramp along x (delta 0..18 across 41 px -> relief=18, std~5.4)
            ramp = np.linspace(72, 90, 41, dtype=np.int16)[None, :]
            b_3a["height_y"][wz - 20 : wz + 21, wx - 20 : wx + 21] = ramp
            b_3a["water_y"][wz - 20 : wz + 21, wx - 20 : wx + 21] = 0
            b_3a["biome_id"][wz - 20 : wz + 21, wx - 20 : wx + 21] = 1
            b_3a["region_grid"][wz - 20 : wz + 21, wx - 20 : wx + 21] = 0
            # 3b: flat plain + 1 stray water pixel
            b_3b["height_y"][wz - 20 : wz + 21, wx - 20 : wx + 21] = 80
            b_3b["water_y"][wz - 20 : wz + 21, wx - 20 : wx + 21] = 0
            b_3b["height_y"][wz + 18, wx + 18] = 79
            b_3b["water_y"][wz + 18, wx + 18] = 80
            b_3b["biome_id"][wz - 20 : wz + 21, wx - 20 : wx + 21] = 1
            b_3b["region_grid"][wz - 20 : wz + 21, wx - 20 : wx + 21] = 0
        self.assertFalse(th.check_f7_wonders_geology(b_3a)["passed"])
        self.assertFalse(th.check_f7_wonders_geology(b_3b)["passed"])
