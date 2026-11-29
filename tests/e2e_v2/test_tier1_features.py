# -*- coding: utf-8 -*-
"""
Tier 1: Isolated Happy-Path Feature Tests (69 tests total: 6 each for F1, F2, F3, F13; 5 each for F4..F12).
"""

import json
import subprocess
import unittest
from pathlib import Path

from conftest_v2 import V2_GAME_PORT, get_target_context
from fixtures_v2 import MockProtocol772Server
from validators import atlas_coord_v2 as ac
from validators import doc_contract_v2 as dc
from validators import server_qa_v2 as sq
from validators import terrain_hydro_v2 as th
from validators import world_mca_v2 as wm

_BUNDLE_CACHE = {}


def _get_bundle():
    ctx = get_target_context()
    key = str(ctx.v2_data_dir.resolve())
    if key not in _BUNDLE_CACHE:
        bundle, errs = th.load_terrain_bundle(ctx.v2_data_dir, ctx.v2_maps_dir / "v2-locations.json")
        if errs:
            raise AssertionError("Failed loading v2 terrain bundle: " + "; ".join(errs))
        _BUNDLE_CACHE[key] = bundle
    return _BUNDLE_CACHE[key]


def _derive_biome_sample_coords(b: dict, ctx):
    """Derive representative (x, y, z) sample coordinates dynamically from bundle & exported .mca chunks."""
    import numpy as _np
    from conftest_v2 import SEA_LEVEL

    H = b["height_y"]
    B = b["biome_id"]
    locs = b["locations_doc"].get("locations", [])
    v2r = wm.V2WorldReader(ctx.v2_world_dir / "region", legacy_root=ctx.legacy_root)

    coords = []
    seen_chunks = set()

    def _add(x: int, y: int, z: int) -> None:
        key = (x >> 4, z >> 4)
        if key in seen_chunks:
            return
        if ctx.is_self_test and not v2r.has_chunk(x >> 4, z >> 4):
            return
        seen_chunks.add(key)
        coords.append((int(x), int(y), int(z)))

    # 1. Include representative locations across types/continents from v2-locations.json
    for l in locs:
        if l.get("type") in {"hazard", "wonder", "landmark", "capital"}:
            _add(int(l["x"]), int(l["y"]), int(l["z"]))

    # 2. Sample at least one point per unique biome_id present in biome_id.npy
    for bid in _np.unique(B):
        ys, xs = _np.where(B == bid)
        if len(xs) == 0:
            continue
        stride = max(1, len(xs) // 40)
        for idx in range(0, len(xs), stride):
            px, pz = int(xs[idx]), int(ys[idx])
            if (px >> 4, pz >> 4) in seen_chunks:
                continue
            if not ctx.is_self_test or v2r.has_chunk(px >> 4, pz >> 4):
                py = max(SEA_LEVEL, int(H[pz, px]))
                _add(px, py, pz)
                break

    return coords[:45]


def _derive_ashveil_sample_coords(b: dict, ctx, limit: int = 40):
    """Derive dry Ashveil coordinates dynamically from detect_continents(H) and locations_doc."""
    import numpy as _np

    conts, errs = th.detect_continents(b["height_y"])
    if errs:
        raise AssertionError(f"Failed detecting continents: {errs}")
    ash_mask = conts["ashveil"]["mask"]
    dry_mask = ash_mask & (b["water_y"] <= b["height_y"])
    ys_a, xs_a = _np.where(dry_mask)
    if len(xs_a) == 0:
        return [], ash_mask

    v2r = wm.V2WorldReader(ctx.v2_world_dir / "region", legacy_root=ctx.legacy_root)
    coords = []
    # Include any Ashveil locations from v2-locations.json first
    for l in b["locations_doc"].get("locations", []):
        lx, lz = int(l["x"]), int(l["z"])
        if 0 <= lx < ash_mask.shape[1] and 0 <= lz < ash_mask.shape[0] and ash_mask[lz, lx]:
            if not ctx.is_self_test or v2r.has_chunk(lx >> 4, lz >> 4):
                coords.append((lx, lz))

    stride = max(1, len(xs_a) // (limit * 4))
    for i in range(0, len(xs_a), stride):
        px, pz = int(xs_a[i]), int(ys_a[i])
        if (px, pz) in coords:
            continue
        if not ctx.is_self_test or v2r.has_chunk(px >> 4, pz >> 4):
            coords.append((px, pz))
            if len(coords) >= limit:
                break
    return coords, ash_mask


class TestTier1F1MasterLore(unittest.TestCase):
    def test_t1_f1_01_master_doc_exists_and_zero_placeholders(self):
        ctx = get_target_context()
        res = dc.check_master_doc_exists_and_placeholders(
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            legacy_root=ctx.legacy_root,
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f1_02_three_continents_scale_and_ocean(self):
        ctx = get_target_context()
        res = dc.check_master_continents_scale_ocean(ctx.project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f1_03_seven_kingdoms_and_faction_reconciliation(self):
        ctx = get_target_context()
        res = dc.check_master_seven_kingdoms(ctx.project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f1_04_solaris_five_wilds_and_six_wonders(self):
        ctx = get_target_context()
        res = dc.check_master_wilds_and_wonders(ctx.project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f1_05_caelum_ns_and_ashveil_cliff_plains(self):
        ctx = get_target_context()
        res = dc.check_master_caelum_and_ashveil(ctx.project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f1_06_deep_lore_death_counter_angels_loop(self):
        ctx = get_target_context()
        res = dc.check_master_lore_and_death_counter(ctx.project_root / "docs" / "대륙-비경-마스터-설계.md")
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F2CombatSynergy(unittest.TestCase):
    def test_t1_f2_01_nine_stats_and_gears_stamina_documented(self):
        ctx = get_target_context()
        res = dc.check_nine_stats_and_gears(
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "RPG-세부-설계.md",
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f2_02_dash_jump_vertical_mobility_coupled(self):
        ctx = get_target_context()
        res = dc.check_dash_jump_terrain_synergy(
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f2_03_telegraphs_sightlines_and_autododge_bounds(self):
        ctx = get_target_context()
        res = dc.check_telegraphs_sightlines_autododge(
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
            ctx.project_root / "docs" / "전투-설계-견적서.md",
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f2_04_insight_environmental_and_combat_coupling(self):
        ctx = get_target_context()
        res = dc.check_insight_exploration_coupling(
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f2_05_human_condition_coupled_to_biomes_and_water(self):
        ctx = get_target_context()
        res = dc.check_human_condition_terrain_coupling(
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "RPG-세부-설계.md",
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f2_06_parry_stagger_circles_and_defense_intact(self):
        ctx = get_target_context()
        res = dc.check_combat_invariants_intact(
            ctx.project_root / "docs" / "전투-스탯-아웃라인.md",
            ctx.project_root / "docs" / "전투-설계-견적서.md",
            ctx.project_root / "docs" / "RPG-세부-설계.md",
        )
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F3DocReconciliation(unittest.TestCase):
    def test_t1_f3_01_design_doc_passes_legacy_validator(self):
        ctx = get_target_context()
        res = dc.check_design_doc_legacy_compat(
            ctx.project_root / "docs" / "RPG-세부-설계.md",
            legacy_root=ctx.legacy_root,
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f3_02_design_doc_v2_stat_sync_and_contracts(self):
        ctx = get_target_context()
        res = dc.check_design_doc_v2_contracts(ctx.project_root / "docs" / "RPG-세부-설계.md")
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f3_03_starter_hamlet_and_kingdom_reconciliation(self):
        ctx = get_target_context()
        res = dc.check_starter_hamlet_and_kingdom_reconciliation(
            ctx.project_root / "docs" / "RPG-세부-설계.md",
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
            ctx.project_root / "docs" / "대륙-아웃라인-작업지시.md",
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f3_04_dungeon_tiers_and_counts(self):
        ctx = get_target_context()
        res = dc.check_dungeon_tiers_and_counts(ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md")
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f3_05_dungeon_separation_and_golem_contract(self):
        ctx = get_target_context()
        res = dc.check_dungeon_separation_and_golem(
            ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md",
            ctx.project_root / "docs" / "대륙-비경-마스터-설계.md",
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f3_06_planning_docs_sync_and_zero_placeholders(self):
        ctx = get_target_context()
        res = dc.check_planning_docs_no_placeholders(
            ctx.project_root / "RPG-기획과-스토리.md",
            ctx.project_root / "docs" / "대륙-아웃라인-작업지시.md",
            ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md",
            ctx.project_root / "docs" / "RPG-세부-설계.md",
            legacy_root=ctx.legacy_root,
        )
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F4MacroGeology(unittest.TestCase):
    def test_t1_f4_01_grid_and_16bit_height_encoding_parity(self):
        res = th.check_f4_height_encoding_parity(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f4_02_fractal_coastline_complexity(self):
        res = th.check_f4_fractal_coastline(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f4_03_coastal_archipelagos_and_islets(self):
        res = th.check_f4_coastal_islets(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f4_04_macro_landforms_bays_ridges_canyons(self):
        res = th.check_f4_macro_landforms(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f4_05_three_continents_separation_and_scale(self):
        res = th.check_f4_continents_separation_and_scale(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F5Hydrology(unittest.TestCase):
    def test_t1_f5_01_inland_custom_water_tiers(self):
        res = th.check_f5_highland_water_tiers(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f5_02_river_continuity_and_drainage(self):
        res = th.check_f5_river_continuity_and_drainage(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f5_03_downhill_monotonic_flow(self):
        res = th.check_f5_monotonic_flow(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f5_04_lakes_tributaries_and_deltas(self):
        res = th.check_f5_lakes_tributaries_deltas(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f5_05_water_bank_containment(self):
        res = th.check_f5_bank_containment(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F6KingdomBordersAndSites(unittest.TestCase):
    def test_t1_f6_01_seven_kingdoms_present_and_connected(self):
        res = th.check_f6_seven_kingdoms_grid(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f6_02_geography_aligned_non_stairstepped_borders(self):
        res = th.check_f6_natural_borders_no_stairstep(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f6_03_elevation_validated_settlements(self):
        res = th.check_f6_settlements_validated(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f6_04_strategic_chokepoints_near_borders(self):
        res = th.check_f6_chokepoints(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f6_05_terrain_gated_dungeons_and_separation(self):
        res = th.check_f6_dungeons_separation(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F7SolarisWildsAndWonders(unittest.TestCase):
    def test_t1_f7_01_five_canonical_solaris_wilds_present(self):
        res = th.check_f7_five_wilds_present(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f7_02_marsh_and_thunder_mountain_geology(self):
        res = th.check_f7_marsh_and_thunder_geology(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f7_03_undead_plains_and_entertainment_district(self):
        res = th.check_f7_undead_and_entertainment_signatures(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f7_04_six_original_wonders_and_spacing(self):
        res = th.check_f7_wonders_count_and_spacing(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f7_05_each_wonder_has_genuine_geology(self):
        res = th.check_f7_wonders_geology(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F8CaelumAndOcean(unittest.TestCase):
    def test_t1_f8_01_caelum_ns_span_and_biome_progression(self):
        res = th.check_f8_caelum_ns_progression(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f8_02_caelum_caldera_canyon_and_archipelago(self):
        res = th.check_f8_caelum_macro_features(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f8_03_caelum_story_sites_and_three_angels(self):
        res = th.check_f8_caelum_story_sites(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f8_04_open_ocean_width_approx_6000_blocks(self):
        res = th.check_f8_open_ocean_width(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f8_05_ocean_hazards_and_bathymetry(self):
        res = th.check_f8_ocean_hazards_and_bathymetry(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F9Ashveil(unittest.TestCase):
    def test_t1_f9_01_ashveil_scale_and_north_isolation(self):
        res = th.check_f9_ashveil_scale_and_isolation(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f9_02_ashveil_zero_frost_and_zero_snow_biomes(self):
        res = th.check_f9_ashveil_zero_frost(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f9_03_ashveil_sheer_coastal_cliffs(self):
        res = th.check_f9_ashveil_coastal_cliffs(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f9_04_ashveil_emerald_plains_and_mirror_lakes(self):
        res = th.check_f9_ashveil_plains_and_mirror_lakes(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f9_05_ashveil_subtle_geometric_testbed_relief(self):
        res = th.check_f9_ashveil_geometric_relief(_get_bundle())
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F10AtlasAndCoords(unittest.TestCase):
    def test_t1_f10_01_png_dimensions_and_color_richness(self):
        ctx = get_target_context()
        res = ac.check_f10_png_dimensions_and_richness(
            ctx.v2_maps_dir / "continents-v2-map.png",
            ctx.v2_maps_dir / "continents-v2-terrain.png",
            ctx.v2_maps_dir / "v2-locations.json",
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f10_02_png_ground_truth_land_sea_and_ashveil_green(self):
        ctx = get_target_context()
        b = _get_bundle()
        res = ac.check_f10_png_ground_truth_alignment(
            ctx.v2_maps_dir / "continents-v2-terrain.png", b["height_y"], b["water_y"]
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f10_03_locations_json_schema_and_developermap_compat(self):
        ctx = get_target_context()
        b = _get_bundle()
        res = ac.check_f10_locations_json_schema(
            ctx.v2_maps_dir / "v2-locations.json", b["height_y"], b["water_y"]
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f10_04_interactive_html_atlas_and_headless_render(self):
        ctx = get_target_context()
        res = ac.check_f10_html_atlas(
            ctx.v2_maps_dir / "three-continents-atlas-v2.html",
            ctx.v2_maps_dir / "v2-locations.json",
            run_browser=True,
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f10_05_coord_doc_v2_parity(self):
        ctx = get_target_context()
        res = ac.check_f10_coord_doc_parity(
            ctx.project_root / "maps" / "대륙-검증-좌표-v2.md",
            ctx.v2_maps_dir / "v2-locations.json",
        )
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F11WorldMca(unittest.TestCase):
    def test_t1_f11_01_world_file_export_script_and_level_dat_4440(self):
        ctx = get_target_context()
        min_bytes = 1024 if ctx.is_self_test else 1_000_000
        res = wm.check_f11_world_files_and_level_dat(
            ctx.v2_maps_dir / "three-continents-v2.world",
            [ctx.v2_maps_dir / "export-v2.js", ctx.v2_maps_dir / "build-v2.js"],
            ctx.v2_world_dir,
            min_world_bytes=min_bytes,
            legacy_root=ctx.legacy_root,
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f11_02_chunk_coverage_and_data_version(self):
        ctx = get_target_context()
        res = wm.check_f11_chunk_coverage(
            ctx.v2_world_dir, bounds=ctx.mca_bounds, legacy_root=ctx.legacy_root
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f11_03_mca_height_and_site_parity(self):
        ctx = get_target_context()
        b = _get_bundle()
        res = wm.check_f11_height_and_site_parity(
            ctx.v2_world_dir,
            b["height_y"],
            b["water_y"],
            b["locations_doc"],
            sample_bounds=ctx.mca_bounds,
            step=16,
            legacy_root=ctx.legacy_root,
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f11_04_highland_water_y_gt_62_and_ashveil_zero_snow(self):
        ctx = get_target_context()
        b = _get_bundle()
        ash_coords, ash_mask = _derive_ashveil_sample_coords(b, ctx, limit=40)
        self.assertGreater(len(ash_coords), 0, "No Ashveil coordinates resolved in .mca")
        res = wm.check_f11_highland_water_and_ashveil_no_snow(
            ctx.v2_world_dir,
            b["height_y"],
            b["water_y"],
            ashveil_coords=ash_coords,
            legacy_root=ctx.legacy_root,
            ashveil_mask=ash_mask,
            require_all_ashveil_chunks=not ctx.is_self_test,
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f11_05_multi_biome_diversity_in_mca(self):
        ctx = get_target_context()
        b = _get_bundle()
        sample_coords = _derive_biome_sample_coords(b, ctx)
        res = wm.check_f11_biome_diversity(
            ctx.v2_world_dir, sample_coords=sample_coords, min_biomes=8, legacy_root=ctx.legacy_root
        )
        self.assertTrue(res["passed"], res["errors"])


class TestTier1F12ServerAndQa(unittest.TestCase):
    def test_t1_f12_01_isolated_v2_server_config_and_assets(self):
        ctx = get_target_context()
        res = sq.check_f12_server_config_and_assets(ctx.v2_server_dir, ctx.v2_maps_dir)
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f12_02_exact_map_projection_contract(self):
        b = _get_bundle()
        res = sq.check_f12_map_projection_contract(b["locations_doc"])
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f12_03_qa_protocol_772_and_map_click_logs(self):
        ctx = get_target_context()
        res = sq.check_f12_qa_logs(ctx.v2_qa_dir)
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f12_04_qa_visual_screenshots(self):
        ctx = get_target_context()
        res = sq.check_f12_qa_screenshots(ctx.v2_qa_dir, min_count=5)
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f12_05_protocol_772_status_ping(self):
        ctx = get_target_context()
        if ctx.is_self_test:
            srv = MockProtocol772Server()
            port = srv.start()
            try:
                res = sq.ping_mc_protocol_772("127.0.0.1", port)
                self.assertTrue(res["passed"], res["errors"])
            finally:
                srv.stop()
        elif ctx.live:
            res = sq.ping_mc_protocol_772("127.0.0.1", V2_GAME_PORT)
            self.assertTrue(res["passed"], res["errors"])
        else:
            # Non-live target mode: verify server.properties & QA logs confirm protocol 772 cleanly
            res = sq.check_f12_qa_logs(ctx.v2_qa_dir)
            self.assertTrue(res["passed"], res["errors"])


class TestTier1F13CommAndPreservation(unittest.TestCase):
    def test_t1_f13_01_comm_rule5_baseline_preserved(self):
        ctx = get_target_context()
        res = dc.check_comm_baseline_preservation(
            ctx.project_root / "개발자-소통.md", legacy_root=ctx.legacy_root
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f13_02_comm_v2_tickets_fixed_staff_and_format(self):
        ctx = get_target_context()
        res = dc.check_comm_v2_tickets_format(
            ctx.project_root / "개발자-소통.md", legacy_root=ctx.legacy_root
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f13_03_comm_v2_evidence_and_noncontradiction(self):
        ctx = get_target_context()
        res = dc.check_comm_v2_evidence_and_noncontradiction(
            ctx.project_root / "개발자-소통.md",
            ctx.project_root,
            legacy_root=ctx.legacy_root,
            verify_files_exist=True,
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f13_04_legacy_tests_e2e_untouched_and_optional_selftest(self):
        ctx = get_target_context()
        res = dc.check_preservation_manifest(
            ctx.project_root, ctx.server_root, custom_manifest=ctx.preservation_manifest
        )
        self.assertTrue(res["passed"], [e for e in res["errors"] if "tests/e2e" in e])
        if ctx.run_legacy_selftest and not ctx.is_self_test:
            proc = subprocess.run(
                ["py", "-3", str(ctx.legacy_root / "tests" / "e2e" / "run_e2e.py"), "--self-test"],
                capture_output=True,
                text=True,
                timeout=60,
            )
            self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)

    def test_t1_f13_05_first_pass_maps_and_rpg9_qa_untouched(self):
        ctx = get_target_context()
        res = dc.check_preservation_manifest(
            ctx.project_root, ctx.server_root, custom_manifest=ctx.preservation_manifest
        )
        self.assertTrue(res["passed"], res["errors"])

    def test_t1_f13_06_outline_dev_untouched_and_v2_port_isolated(self):
        ctx = get_target_context()
        res1 = dc.check_preservation_manifest(
            ctx.project_root, ctx.server_root, custom_manifest=ctx.preservation_manifest
        )
        self.assertTrue(res1["passed"], res1["errors"])
        res2 = sq.check_f12_server_config_and_assets(ctx.v2_server_dir, ctx.v2_maps_dir)
        self.assertTrue(res2["passed"], res2["errors"])
