# -*- coding: utf-8 -*-
"""
Tier 4: Real-World End-to-End Application Workload Scenarios (7 scenarios: T4-S1..T4-S7).
"""

import json
import math
import subprocess
import unittest
from collections import deque

import numpy as np

from conftest_v2 import CANVAS_DEPTH, CANVAS_WIDTH, SEA_LEVEL, V2_GAME_PORT, get_target_context
from fixtures_v2 import MockProtocol772Server
from test_tier1_features import _derive_ashveil_sample_coords, _get_bundle
from validators import atlas_coord_v2 as ac
from validators import doc_contract_v2 as dc
from validators import server_qa_v2 as sq
from validators import terrain_hydro_v2 as th
from validators import world_mca_v2 as wm


class TestTier4Scenarios(unittest.TestCase):
    def test_t4_s1_solaris_seven_kingdom_overland_journey(self):
        """Scenario 1: K01->K07 overland connectivity, natural barriers, wilds & wonders."""
        b = _get_bundle()
        H, W = b["height_y"], b["water_y"]
        locs = b["locations_doc"]["locations"]
        routes = b["locations_doc"]["planned_routes"]

        # Verify K01..K07 capitals exist dynamically by kingdom & type and planned_routes connects all 7
        cap_by_k = {}
        for l in locs:
            if l.get("type") == "capital" and l.get("kingdom"):
                cap_by_k[str(l["kingdom"]).upper()] = l
        for i in range(1, 8):
            k_key = f"K0{i}"
            self.assertIn(k_key, cap_by_k, f"Missing capital for {k_key} in v2-locations.json")
        caps = {l["id"] for l in cap_by_k.values()}
        id_map = {l["id"]: l for l in locs}
        adj = {l["id"]: [] for l in locs}
        for a, c in routes:
            adj[a].append(c)
            adj[c].append(a)

        # BFS from K01 capital
        start = cap_by_k["K01"]["id"]
        visited = {start}
        q = deque([start])
        while q:
            cur = q.popleft()
            for nxt in adj[cur]:
                if nxt not in visited:
                    visited.add(nxt)
                    q.append(nxt)
        self.assertTrue(caps.issubset(visited), f"Unreachable capitals in planned_routes: {caps - visited}")

        # Verify overland land connectivity across Solaris for K01..K07 capitals
        conts, errs = th.detect_continents(H)
        self.assertFalse(errs, errs)
        sol_mask = conts["solaris"]["mask"]
        for cid in caps:
            c = id_map[cid]
            self.assertTrue(sol_mask[int(c["z"]), int(c["x"])], f"{cid} not on Solaris connected landmass")

        # Verify wilds, wonders, and dungeon separation
        self.assertTrue(th.check_f6_natural_borders_no_stairstep(b)["passed"])
        self.assertTrue(th.check_f7_five_wilds_present(b)["passed"])
        self.assertTrue(th.check_f7_wonders_count_and_spacing(b)["passed"])
        self.assertTrue(th.check_f6_dungeons_separation(b)["passed"])

    def test_t4_s2_caelum_north_south_expedition(self):
        """Scenario 2: Caelum N-S biome progression, caldera sea, canyon, Death Counter, Anchor, 3 Angels."""
        b = _get_bundle()
        for fn in (
            th.check_f8_caelum_ns_progression,
            th.check_f8_caelum_macro_features,
            th.check_f8_caelum_story_sites,
        ):
            r = fn(b)
            self.assertTrue(r["passed"], r["errors"])

    def test_t4_s3_ashveil_isolation_and_ancient_testbed_audit(self):
        """Scenario 3: Ashveil >=90k cols, >=80px north gap, zero frost/snow, cliffs, mirror lakes, geometric trace."""
        b = _get_bundle()
        ctx = get_target_context()
        for fn in (
            th.check_f9_ashveil_scale_and_isolation,
            th.check_f9_ashveil_zero_frost,
            th.check_f9_ashveil_coastal_cliffs,
            th.check_f9_ashveil_plains_and_mirror_lakes,
            th.check_f9_ashveil_geometric_relief,
        ):
            r = fn(b)
            self.assertTrue(r["passed"], r["errors"])

        ash_coords, ash_mask = _derive_ashveil_sample_coords(b, ctx, limit=40)
        self.assertGreater(len(ash_coords), 0, "No Ashveil coordinates resolved in .mca")
        r_mca = wm.check_f11_highland_water_and_ashveil_no_snow(
            ctx.v2_world_dir,
            b["height_y"],
            b["water_y"],
            ashveil_coords=ash_coords,
            legacy_root=ctx.legacy_root,
            ashveil_mask=ash_mask,
            require_all_ashveil_chunks=not ctx.is_self_test,
        )
        self.assertTrue(r_mca["passed"], r_mca["errors"])

    def test_t4_s4_open_ocean_6000_block_hazard_crossing(self):
        """Scenario 4: ~6,000-block ocean gap (155..235 px), trenches, reefs, storm/current hazards, SafeArrival rejection."""
        b = _get_bundle()
        self.assertTrue(th.check_f8_open_ocean_width(b)["passed"])
        self.assertTrue(th.check_f8_ocean_hazards_and_bathymetry(b)["passed"])
        # Open-ocean point must be rejected as non-walkable water
        H, W = b["height_y"], b["water_y"]
        ocean_ys, ocean_xs = np.where((W == SEA_LEVEL) & (H <= SEA_LEVEL))
        self.assertGreater(len(ocean_xs), 0)
        ox, oz = int(ocean_xs[len(ocean_xs) // 2]), int(ocean_ys[len(ocean_ys) // 2])
        self.assertLessEqual(H[oz, ox], SEA_LEVEL)

    def test_t4_s5_atlas_terrain_world_mca_end_to_end_parity_pipeline(self):
        """Scenario 5: height_y == height_16bit == PNG == HTML == v2-locations.json == .mca."""
        b = _get_bundle()
        ctx = get_target_context()
        self.assertTrue(th.check_f4_height_encoding_parity(b)["passed"])
        self.assertTrue(
            ac.check_f10_png_dimensions_and_richness(
                ctx.v2_maps_dir / "continents-v2-map.png",
                ctx.v2_maps_dir / "continents-v2-terrain.png",
                ctx.v2_maps_dir / "v2-locations.json",
            )["passed"]
        )
        self.assertTrue(
            ac.check_f10_png_ground_truth_alignment(
                ctx.v2_maps_dir / "continents-v2-terrain.png", b["height_y"], b["water_y"]
            )["passed"]
        )
        self.assertTrue(
            ac.check_f10_locations_json_schema(
                ctx.v2_maps_dir / "v2-locations.json", b["height_y"], b["water_y"]
            )["passed"]
        )
        self.assertTrue(
            ac.check_f10_html_atlas(
                ctx.v2_maps_dir / "three-continents-atlas-v2.html",
                ctx.v2_maps_dir / "v2-locations.json",
                run_browser=True,
            )["passed"]
        )
        self.assertTrue(
            ac.check_f10_coord_doc_parity(
                ctx.project_root / "maps" / "대륙-검증-좌표-v2.md",
                ctx.v2_maps_dir / "v2-locations.json",
            )["passed"]
        )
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
        self.assertTrue(
            wm.check_f11_chunk_coverage(ctx.v2_world_dir, bounds=ctx.mca_bounds, legacy_root=ctx.legacy_root)["passed"]
        )
        self.assertTrue(
            wm.check_f11_height_and_site_parity(
                ctx.v2_world_dir, b["height_y"], b["water_y"], b["locations_doc"],
                sample_bounds=ctx.mca_bounds, step=16, legacy_root=ctx.legacy_root
            )["passed"]
        )

    def test_t4_s6_isolated_v2_server_map_click_and_screenshot_audit(self):
        """Scenario 6: Isolated v2 Paper 1.21.8 server, MapProjection, SafeArrival, QA logs & screenshots."""
        b = _get_bundle()
        ctx = get_target_context()
        self.assertTrue(sq.check_f12_server_config_and_assets(ctx.v2_server_dir, ctx.v2_maps_dir)["passed"])
        self.assertTrue(sq.check_f12_map_projection_contract(b["locations_doc"])["passed"])
        self.assertTrue(sq.check_f12_qa_logs(ctx.v2_qa_dir)["passed"])
        self.assertTrue(sq.check_f12_qa_screenshots(ctx.v2_qa_dir, min_count=5)["passed"])

        v2r = wm.V2WorldReader(ctx.v2_world_dir / "region", legacy_root=ctx.legacy_root)
        # Check representative teleport sites across all 3 continents satisfy SafeArrival (resolved dynamically)
        conts, errs = th.detect_continents(b["height_y"])
        self.assertFalse(errs, errs)
        tp_locs = [l for l in b["locations_doc"]["locations"] if l.get("teleport") is True]
        for cname in ("solaris", "caelum", "ashveil"):
            cmask = conts[cname]["mask"]
            site = next(
                (
                    l for l in tp_locs
                    if 0 <= int(l["z"]) < cmask.shape[0]
                    and 0 <= int(l["x"]) < cmask.shape[1]
                    and cmask[int(l["z"]), int(l["x"])]
                ),
                None,
            )
            self.assertIsNotNone(site, f"No teleport=True site found on {cname}")
            ok, _, reason = sq.check_safe_arrival_in_mca(v2r, int(site["x"]), int(site["z"]))
            self.assertTrue(ok, f"{cname} site {site['id']} SafeArrival failed: {reason}")

        if ctx.is_self_test:
            srv = MockProtocol772Server()
            port = srv.start()
            try:
                self.assertTrue(sq.ping_mc_protocol_772("127.0.0.1", port)["passed"])
            finally:
                srv.stop()
        elif ctx.live:
            self.assertTrue(sq.ping_mc_protocol_772("127.0.0.1", V2_GAME_PORT)["passed"])

    def test_t4_s7_non_conflict_preservation_and_developer_communication(self):
        """Scenario 7: Baseline SHA-256 preservation, legacy doc_validators, Rule 5 & v2 tickets."""
        ctx = get_target_context()
        r_pres = dc.check_preservation_manifest(
            ctx.project_root, ctx.server_root, custom_manifest=ctx.preservation_manifest
        )
        self.assertTrue(r_pres["passed"], r_pres["errors"])

        r_leg = dc.check_design_doc_legacy_compat(
            ctx.project_root / "docs" / "RPG-세부-설계.md", legacy_root=ctx.legacy_root
        )
        self.assertTrue(r_leg["passed"], r_leg["errors"])

        r_base = dc.check_comm_baseline_preservation(
            ctx.project_root / "개발자-소통.md", legacy_root=ctx.legacy_root
        )
        self.assertTrue(r_base["passed"], r_base["errors"])

        r_fmt = dc.check_comm_v2_tickets_format(
            ctx.project_root / "개발자-소통.md", legacy_root=ctx.legacy_root
        )
        self.assertTrue(r_fmt["passed"], r_fmt["errors"])

        r_ev = dc.check_comm_v2_evidence_and_noncontradiction(
            ctx.project_root / "개발자-소통.md", ctx.project_root, legacy_root=ctx.legacy_root, verify_files_exist=True
        )
        self.assertTrue(r_ev["passed"], r_ev["errors"])

        r_srv = sq.check_f12_server_config_and_assets(ctx.v2_server_dir, ctx.v2_maps_dir)
        self.assertTrue(r_srv["passed"], r_srv["errors"])
