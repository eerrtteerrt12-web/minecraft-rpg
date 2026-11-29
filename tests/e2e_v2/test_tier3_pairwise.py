# -*- coding: utf-8 -*-
"""
Tier 3: Cross-Feature Pairwise Combination Tests (23 tests: T3-01..T3-23).
Combines all 10 F1-F3/F13 pairs from Spec Miner and all 13 F4-F12 pairs from Tech Explorer.
"""

import json
import math
import re
import unittest

import numpy as np
from PIL import Image
from scipy import ndimage

from conftest_v2 import CANVAS_DEPTH, CANVAS_WIDTH, SEA_LEVEL, V2_GAME_PORT, get_target_context
from test_tier1_features import _derive_biome_sample_coords, _get_bundle
from validators import atlas_coord_v2 as ac
from validators import doc_contract_v2 as dc
from validators import server_qa_v2 as sq
from validators import terrain_hydro_v2 as th
from validators import world_mca_v2 as wm


class TestTier3Pairwise(unittest.TestCase):
    def test_t3_01_f1_x_f2_wilds_and_wonders_coupled_to_combat_survival(self):
        ctx = get_target_context()
        m_txt = (ctx.project_root / "docs" / "대륙-비경-마스터-설계.md").read_text(encoding="utf-8")
        # Every Solaris wild & wonder named in Master Design must be coupled with combat/survival keywords
        wonder_names = [
            "거대 늪지대", "부패 늪지대", "천둥의 산", "언데드 평야",
            "유리화 대균열", "수정 폭포", "태고 거목", "백색 염호",
        ]
        combat_kws = (
            "대시", "점프", "시야", "회피", "통찰", "수분", "피로", "패링",
            "스태미나", "부식", "단차", "전투 압박", "전투", "피해", "기동",
        )
        synergy_sec = dc._extract_h2_block(m_txt, ("전투", "synergy", "f2", "매트릭스"))
        self.assertTrue(synergy_sec.strip(), "Master design doc missing combat-terrain synergy section")
        for name in wonder_names:
            self.assertIn(name, m_txt, f"Missing {name} in master design doc")
            # Check that within ±250 chars of at least one occurrence of `name`, a combat/survival mechanic appears
            matched = False
            for m in re.finditer(re.escape(name), m_txt):
                window = m_txt[max(0, m.start() - 120) : min(len(m_txt), m.end() + 240)]
                if any(ck in window for ck in combat_kws):
                    matched = True
                    break
            self.assertTrue(matched, f"Wild/wonder '{name}' lacks mechanical combat/survival coupling in nearby context")
        # Also verify the synergy matrix/section explicitly covers wilds & wonders
        covered_in_synergy = sum(
            1 for kw in ("늪지대", "천둥의 산", "유리화 대균열", "수정 폭포", "태고 거목", "백색 염호", "카엘룸", "애쉬벨")
            if kw in synergy_sec
        )
        self.assertGreaterEqual(covered_in_synergy, 4, f"Synergy section covers only {covered_in_synergy}/8 wild/wonder environments")

    def test_t3_02_f1_x_f3_kingdoms_and_starter_hamlet_cross_doc_sync(self):
        ctx = get_target_context()
        m_txt = (ctx.project_root / "docs" / "대륙-비경-마스터-설계.md").read_text(encoding="utf-8")
        d_txt = (ctx.project_root / "docs" / "RPG-세부-설계.md").read_text(encoding="utf-8")
        o_txt = (ctx.project_root / "docs" / "대륙-아웃라인-작업지시.md").read_text(encoding="utf-8")
        for kid in [f"K0{i}" for i in range(1, 8)]:
            self.assertIn(kid, m_txt)
            self.assertIn(kid, d_txt)
        faction_ids = (
            "valentia_crown",
            "orden_theocracy",
            "varka_league",
            "drakengard_march",
            "skalkin_tribes",
            "elemental_conclave",
            "pioneer_guild",
        )
        has_literal_k = all(f"K0{i}" in o_txt for i in range(1, 8))
        has_range_and_factions = (
            "K01" in o_txt
            and "K07" in o_txt
            and all(fid in o_txt for fid in faction_ids)
        )
        self.assertTrue(
            has_literal_k or has_range_and_factions,
            "대륙-아웃라인-작업지시.md must list K01..K07 or K01~K07 range with all 7 FactionService IDs",
        )
        res = dc.check_starter_hamlet_and_kingdom_reconciliation(
            ctx.project_root / "docs" / "RPG-세부-설계.md",
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "대륙-아웃라인-작업지시.md",
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t3_03_f2_x_f3_nine_stat_schema_synced_with_design_doc(self):
        ctx = get_target_context()
        r1 = dc.check_nine_stats_and_gears(
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "RPG-세부-설계.md",
        )
        self.assertTrue(r1["passed"], r1["errors"])
        r2 = dc.check_design_doc_legacy_compat(
            ctx.project_root / "docs" / "RPG-세부-설계.md", legacy_root=ctx.legacy_root
        )
        self.assertTrue(r2["passed"], r2["errors"])
        r3 = dc.check_design_doc_v2_contracts(ctx.project_root / "docs" / "RPG-세부-설계.md")
        self.assertTrue(r3["passed"], r3["errors"])

    def test_t3_04_f1_x_f6_kingdoms_and_settlements_match_grid_and_json(self):
        b = _get_bundle()
        ctx = get_target_context()
        m_txt = (ctx.project_root / "docs" / "대륙-비경-마스터-설계.md").read_text(encoding="utf-8")
        for kid in [f"K0{i}" for i in range(1, 8)]:
            self.assertIn(kid, m_txt)
        self.assertTrue(th.check_f6_seven_kingdoms_grid(b)["passed"])
        self.assertTrue(th.check_f6_settlements_validated(b)["passed"])
        json_kingdoms = {l.get("kingdom") for l in b["locations_doc"]["locations"] if l.get("kingdom")}
        for i in range(1, 8):
            self.assertIn(f"K0{i}", json_kingdoms)

    def test_t3_05_f1_x_f7_wilds_and_wonders_match_doc_json_and_regions(self):
        b = _get_bundle()
        ctx = get_target_context()
        r_doc = dc.check_master_wilds_and_wonders(ctx.project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(r_doc["passed"], r_doc["errors"])
        r_w1 = th.check_f7_five_wilds_present(b)
        self.assertTrue(r_w1["passed"], r_w1["errors"])
        r_w2 = th.check_f7_wonders_count_and_spacing(b)
        self.assertTrue(r_w2["passed"], r_w2["errors"])

    def test_t3_06_f1_x_f8_caelum_and_ocean_match_doc_and_locations_json(self):
        b = _get_bundle()
        ctx = get_target_context()
        r_doc = dc.check_master_caelum_and_ashveil(ctx.project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(r_doc["passed"], r_doc["errors"])
        r_c = th.check_f8_caelum_story_sites(b)
        self.assertTrue(r_c["passed"], r_c["errors"])
        r_o = th.check_f8_ocean_hazards_and_bathymetry(b)
        self.assertTrue(r_o["passed"], r_o["errors"])

    def test_t3_07_f1_x_f9_ashveil_lore_matches_data_arrays(self):
        b = _get_bundle()
        ctx = get_target_context()
        r_doc = dc.check_master_caelum_and_ashveil(ctx.project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(r_doc["passed"], r_doc["errors"])
        for fn in (
            th.check_f9_ashveil_scale_and_isolation,
            th.check_f9_ashveil_zero_frost,
            th.check_f9_ashveil_coastal_cliffs,
            th.check_f9_ashveil_plains_and_mirror_lakes,
            th.check_f9_ashveil_geometric_relief,
        ):
            r = fn(b)
            self.assertTrue(r["passed"], r["errors"])

    def test_t3_08_f3_x_f6_dungeon_candidates_reconcile_1to1_with_json(self):
        b = _get_bundle()
        ctx = get_target_context()
        dungeon_md = (ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md").read_text(encoding="utf-8")
        _, doc_rank_map = dc.parse_all_dungeon_candidates(dungeon_md)
        json_dungeons = {l["id"]: l for l in b["locations_doc"]["locations"] if l.get("type") == "dungeon"}
        json_rank_map = {did: str(loc.get("rank", "")).upper() for did, loc in json_dungeons.items()}
        self.assertGreaterEqual(len(doc_rank_map), 55)
        self.assertEqual(doc_rank_map, json_rank_map, "Dungeon doc <-> v2-locations.json bidirectional ID/rank mismatch")
        r_sep = th.check_f6_dungeons_separation(b)
        self.assertTrue(r_sep["passed"], r_sep["errors"])

    def test_t3_09_f3_x_f13_design_compat_and_comm_references_upgraded_docs(self):
        ctx = get_target_context()
        r1 = dc.check_design_doc_legacy_compat(
            ctx.project_root / "docs" / "RPG-세부-설계.md", legacy_root=ctx.legacy_root
        )
        self.assertTrue(r1["passed"], r1["errors"])
        r2 = dc.check_comm_baseline_preservation(ctx.project_root / "개발자-소통.md", legacy_root=ctx.legacy_root)
        self.assertTrue(r2["passed"], r2["errors"])
        r3 = dc.check_comm_v2_evidence_and_noncontradiction(
            ctx.project_root / "개발자-소통.md", ctx.project_root, legacy_root=ctx.legacy_root
        )
        self.assertTrue(r3["passed"], r3["errors"])

    def test_t3_10_f12_x_f13_comm_evidence_matches_server_and_preservation(self):
        ctx = get_target_context()
        r1 = dc.check_comm_v2_evidence_and_noncontradiction(
            ctx.project_root / "개발자-소통.md", ctx.project_root, legacy_root=ctx.legacy_root, verify_files_exist=True
        )
        self.assertTrue(r1["passed"], r1["errors"])
        r2 = sq.check_f12_server_config_and_assets(ctx.v2_server_dir, ctx.v2_maps_dir)
        self.assertTrue(r2["passed"], r2["errors"])
        r3 = dc.check_preservation_manifest(
            ctx.project_root, ctx.server_root, custom_manifest=ctx.preservation_manifest
        )
        self.assertTrue(r3["passed"], r3["errors"])

    def test_t3_11_f4_x_f5_river_mouths_exit_to_coast_and_lakes_in_basins(self):
        b = _get_bundle()
        self.assertTrue(th.check_f5_river_continuity_and_drainage(b)["passed"])
        self.assertTrue(th.check_f5_bank_containment(b)["passed"])

    def test_t3_12_f4_x_f6_kingdom_borders_align_with_ridges_and_flat_settlements(self):
        b = _get_bundle()
        self.assertTrue(th.check_f6_natural_borders_no_stairstep(b)["passed"])
        self.assertTrue(th.check_f6_settlements_validated(b)["passed"])

    def test_t3_13_f5_x_f6_rivers_border_kingdoms_and_zero_submerged_settlements(self):
        b = _get_bundle()
        H, W, K = b["height_y"], b["water_y"], b["kingdom_grid"]
        settlements = [l for l in b["locations_doc"]["locations"] if l.get("type") in {"capital", "metropolis", "city", "village"}]
        for s in settlements:
            x, z = int(s["x"]), int(s["z"])
            self.assertGreater(H[z, x], SEA_LEVEL)
            self.assertLessEqual(W[z, x], H[z, x], f"Settlement {s['id']} submerged in water")
        border = np.zeros(K.shape, dtype=bool)
        for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
            kn = np.roll(np.roll(K, -dz, axis=0), -dx, axis=1)
            border |= (K > 0) & (kn > 0) & (kn != K)
        border[0, :] = border[-1, :] = border[:, 0] = border[:, -1] = False
        inland_water = (W > H) & (W > SEA_LEVEL)
        inland_dil3 = ndimage.binary_dilation(inland_water, iterations=3)
        water_border_px = int(np.sum(border & inland_dil3))
        self.assertGreaterEqual(
            water_border_px, 30, f"Inland water/river inter-kingdom border participation {water_border_px} < 30 px"
        )

    def test_t3_14_f4_x_f7_wilds_and_wonders_match_topographic_relief(self):
        b = _get_bundle()
        self.assertTrue(th.check_f7_marsh_and_thunder_geology(b)["passed"])
        self.assertTrue(th.check_f7_undead_and_entertainment_signatures(b)["passed"])
        self.assertTrue(th.check_f7_wonders_geology(b)["passed"])

    def test_t3_15_f5_x_f7_marsh_cascade_and_salt_lake_hydrology(self):
        b = _get_bundle()
        H, W = b["height_y"], b["water_y"]
        wonders = th._get_solaris_wonders(b["locations_doc"]["locations"])
        hydro_wonders = [w for w in wonders if any(k in w["id"] or k in w["name"] for k in ("cascade", "salt-lake", "salt_lake", "geyser", "폭포", "염호", "간헐천"))]
        self.assertGreaterEqual(len(hydro_wonders), 2)
        for w in hydro_wonders:
            x, z = int(w["x"]), int(w["z"])
            patch_w = W[max(0, z - 15) : min(CANVAS_DEPTH, z + 16), max(0, x - 15) : min(CANVAS_WIDTH, x + 16)]
            patch_h = H[max(0, z - 15) : min(CANVAS_DEPTH, z + 16), max(0, x - 15) : min(CANVAS_WIDTH, x + 16)]
            self.assertTrue(np.any((patch_w > patch_h) & (patch_w > SEA_LEVEL)), f"Wonder {w['id']} missing inland water")

    def test_t3_16_f4_x_f8_caelum_macro_and_ocean_gap(self):
        b = _get_bundle()
        self.assertTrue(th.check_f8_caelum_macro_features(b)["passed"])
        self.assertTrue(th.check_f8_open_ocean_width(b)["passed"])

    def test_t3_17_f5_x_f8_caelum_caldera_sea_separated_from_ocean(self):
        b = _get_bundle()
        self.assertTrue(th.check_f8_caelum_macro_features(b)["passed"])
        self.assertTrue(th.check_f5_bank_containment(b)["passed"])

    def test_t3_18_f4_x_f9_ashveil_scale_cliffs_and_geometry_coexist(self):
        b = _get_bundle()
        self.assertTrue(th.check_f9_ashveil_scale_and_isolation(b)["passed"])
        self.assertTrue(th.check_f9_ashveil_coastal_cliffs(b)["passed"])
        self.assertTrue(th.check_f9_ashveil_geometric_relief(b)["passed"])

    def test_t3_19_f5_x_f9_ashveil_mirror_lakes_contained_in_plains(self):
        b = _get_bundle()
        self.assertTrue(th.check_f9_ashveil_plains_and_mirror_lakes(b)["passed"])
        self.assertTrue(th.check_f5_bank_containment(b)["passed"])

    def test_t3_20_f6_x_f10_all_sites_and_dungeons_in_atlas_html_and_json(self):
        b = _get_bundle()
        ctx = get_target_context()
        html_path = ctx.v2_maps_dir / "three-continents-atlas-v2.html"
        self.assertTrue(html_path.is_file(), f"Missing HTML atlas: {html_path}")
        html_txt = html_path.read_text(encoding="utf-8")
        r = ac.check_f10_locations_json_schema(ctx.v2_maps_dir / "v2-locations.json", b["height_y"], b["water_y"])
        self.assertTrue(r["passed"], r["errors"])
        for loc in b["locations_doc"]["locations"]:
            self.assertIn(loc["id"], html_txt, f"Location {loc['id']} missing from HTML atlas")

    def test_t3_21_f9_x_f10_ashveil_rendered_green_in_atlas_pngs(self):
        b = _get_bundle()
        ctx = get_target_context()
        r1 = ac.check_f10_png_ground_truth_alignment(
            ctx.v2_maps_dir / "continents-v2-terrain.png", b["height_y"], b["water_y"]
        )
        self.assertTrue(r1["passed"], r1["errors"])
        r2 = ac.check_f10_png_ground_truth_alignment(
            ctx.v2_maps_dir / "continents-v2-map.png", b["height_y"], b["water_y"]
        )
        self.assertTrue(r2["passed"], r2["errors"])

    def test_t3_22_f10_x_f11_atlas_matches_mca_heights_water_and_biomes(self):
        b = _get_bundle()
        ctx = get_target_context()
        r1 = wm.check_f11_height_and_site_parity(
            ctx.v2_world_dir, b["height_y"], b["water_y"], b["locations_doc"],
            sample_bounds=ctx.mca_bounds, step=16, legacy_root=ctx.legacy_root
        )
        self.assertTrue(r1["passed"], r1["errors"])
        sample_coords = _derive_biome_sample_coords(b, ctx)
        r2 = wm.check_f11_biome_diversity(
            ctx.v2_world_dir,
            sample_coords=sample_coords,
            min_biomes=8,
            legacy_root=ctx.legacy_root,
        )
        self.assertTrue(r2["passed"], r2["errors"])

    def test_t3_23_f11_x_f12_mca_safe_arrival_and_server_config(self):
        b = _get_bundle()
        ctx = get_target_context()
        self.assertTrue(sq.check_f12_server_config_and_assets(ctx.v2_server_dir, ctx.v2_maps_dir)["passed"])
        v2r = wm.V2WorldReader(ctx.v2_world_dir / "region", legacy_root=ctx.legacy_root)
        tp_locs = [l for l in b["locations_doc"]["locations"] if l.get("teleport") is True]
        for loc in tp_locs:
            ok, sy, reason = sq.check_safe_arrival_in_mca(v2r, int(loc["x"]), int(loc["z"]))
            self.assertTrue(ok, f"SafeArrival failed for {loc['id']} ({loc['x']},{loc['z']}): {reason}")
