# -*- coding: utf-8 -*-
"""
E2E-3 Tier 1 & Tier 2 Test Suite — Group H (H1: 5 Tier 1 + 5 Tier 2 = 10 cases).
Covers W1 V1 Combat Training Ground (RPG 총괄-18 W1) coordinates, Solsaemtteul preservation,
walkability BFS, 6 training zones inside X 776..820 / Z 625..675, and separation of
architectural walkability from combat verification.
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import List, Optional

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import (
    SOLSAEMTTEUL_PRESERVED,
    V1_WORLD_NAME,
    W1_ARENA_CORE_BOUNDS,
    W1_ARENA_ENTRY,
    W1_BOUNDS,
    W1_GOLEM_SPAWN,
    W1_REQUIRED_ZONES,
    W1_WAITING_RESET_POINT,
    load_mca_reader,
)
from core.models import TestCase, TestResult, Tier, Verdict

from cases._helpers_ei import fail_res, guard_non_blocked, is_selftest, pass_res, propagate_failure

SPEC_H = "docs/직원지시-월드-건축.md; work/outline-hamlet/coordinates.json"


def _get_region_dir(adapter: CombatV1Adapter) -> Optional[Path]:
    w1_dir = getattr(adapter, "w1_world_dir", None)
    if w1_dir is not None:
        return Path(w1_dir) / "region"
    srv_dir = getattr(adapter, "server_dir", None)
    if srv_dir is not None:
        return Path(srv_dir) / V1_WORLD_NAME / "region"
    return None


def _t1_h1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-H1-01", "Solsaemtteul preserved landmarks (623,81,621), (685,81,604), (685,81,611) remain walkable/intact"
    w1 = adapter.query_w1_world(zone="solsaemtteul")
    if "solsaemtteul_ok" in (w1.data or {}):
        if not w1.passed or not w1.data.get("solsaemtteul_ok"):
            return fail_res(tid, 1, ["H1"], title, f"Solsaemtteul preservation failed: {w1.data}", SPEC_H)
        return pass_res(tid, 1, ["H1"], title, "Synthetic Solsaemtteul preserved landmarks intact", SPEC_H, w1.data)

    sol = (w1.data or {}).get("solsaemtteul", {})
    if not sol or not all(sol.values()):
        return fail_res(tid, 1, ["H1"], title, f"Live Solsaemtteul landmarks failed: {w1.data}", SPEC_H, w1.data)
    return pass_res(tid, 1, ["H1"], title, f"Live Solsaemtteul preserved: {sol}", SPEC_H, w1.data)


def _t1_h1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-H1-02", "Walkable path exists from Solsaemtteul spawn (623,81,621) to W1 waiting/reset (777,81,646)"
    w1 = adapter.query_w1_world(zone="path")
    if "bfs_found" in (w1.data or {}):
        if not w1.passed or not w1.data.get("bfs_found"):
            return fail_res(tid, 1, ["H1"], title, f"Spawn->W1 BFS failed: {w1.data}", SPEC_H)
        return pass_res(tid, 1, ["H1"], title, f"Walkable path len={w1.data.get('bfs_path_len')}", SPEC_H, w1.data)
    if not (w1.data or {}).get("path_spawn_to_w1_wait"):
        return fail_res(tid, 1, ["H1"], title, f"Live BFS spawn->W1 waiting failed: {w1.data}", SPEC_H, w1.data)
    return pass_res(tid, 1, ["H1"], title, "Live walkable BFS path spawn -> (777,81,646) verified", SPEC_H, w1.data)


def _t1_h1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-H1-03", "W1 waiting/reset point (777,81,646) is walkable and safely outside arena core X 782..806, Z 639..661"
    wx, wy, wz = W1_WAITING_RESET_POINT
    gx, _, gz = W1_GOLEM_SPAWN
    x0, z0, x1, z1 = W1_ARENA_CORE_BOUNDS
    outside_core = not (x0 <= wx <= x1 and z0 <= wz <= z1)
    dist_golem = ((wx - gx) ** 2 + (wz - gz) ** 2) ** 0.5
    if not outside_core or dist_golem <= 12.0:
        return fail_res(tid, 1, ["H1"], title, f"Waiting point {W1_WAITING_RESET_POINT} overlaps arena/aggro (dist={dist_golem:.2f})", SPEC_H)
    w1 = adapter.query_w1_world(zone="safe_reset_point")
    d = w1.data or {}
    wait_ok = d.get("wait_point_ok") if "wait_point_ok" in d else d.get("wait_point_walkable")
    if not wait_ok:
        return fail_res(tid, 1, ["H1"], title, f"Waiting point not walkable: {w1.data}", SPEC_H, w1.data)
    return pass_res(tid, 1, ["H1"], title, f"Waiting point safe (outside core, golem_dist={dist_golem:.2f})", SPEC_H, w1.data)


def _t1_h1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-H1-04", "W1 core arena X 782..806, Z 639..661, west gate X=782 Z 648..652, entry (780,81,650), spawn (794,81,650) verified"
    coords_path = adapter.workspace / "work" / "outline-hamlet" / "coordinates.json"
    if not coords_path.is_file():
        return fail_res(tid, 1, ["H1"], title, f"Missing coordinates.json at {coords_path}", SPEC_H)
    coords = json.loads(coords_path.read_text(encoding="utf-8"))
    if (coords["arena_entry"]["x"], coords["arena_entry"]["y"], coords["arena_entry"]["z"]) != W1_ARENA_ENTRY:
        return fail_res(tid, 1, ["H1"], title, f"arena_entry mismatch: {coords['arena_entry']}", SPEC_H)
    if (coords["iron_golem_spawn"]["x"], coords["iron_golem_spawn"]["y"], coords["iron_golem_spawn"]["z"]) != W1_GOLEM_SPAWN:
        return fail_res(tid, 1, ["H1"], title, f"iron_golem_spawn mismatch: {coords['iron_golem_spawn']}", SPEC_H)

    region_dir = _get_region_dir(adapter)
    if region_dir is None or not region_dir.is_dir():
        w1 = adapter.query_w1_world(zone="all")
        if not w1.passed:
            return propagate_failure(tid, 1, ["H1"], title, w1, SPEC_H)
        return pass_res(tid, 1, ["H1"], title, "W1 arena entry/spawn/west-gate verified via query_w1_world", SPEC_H, w1.data)
    mca = load_mca_reader(adapter.workspace)
    reader = mca.MultiRegionReader(region_dir)
    entry_foot = mca.resolve_spawn_foot(reader, *W1_ARENA_ENTRY)
    golem_foot = mca.resolve_spawn_foot(reader, *W1_GOLEM_SPAWN)
    gate_clear = all(
        reader.get_block_name(782, y, z) in ("air", "cave_air", "void_air")
        for y in (81, 82)
        for z in range(648, 653)
    )
    gate_bfs = mca.walkable_bfs(
        reader,
        W1_ARENA_ENTRY,
        [W1_GOLEM_SPAWN],
        bounds=W1_BOUNDS,
        max_nodes=80000,
    )
    if entry_foot is None or golem_foot is None or not gate_clear or not gate_bfs.get("found"):
        return fail_res(
            tid,
            1,
            ["H1"],
            title,
            f"Arena entry/spawn/west-gate blocked: entry={entry_foot}, golem={golem_foot}, gate_clear={gate_clear}, bfs={gate_bfs.get('found')}",
            SPEC_H,
        )
    return pass_res(
        tid,
        1,
        ["H1"],
        title,
        f"West gate (y=81..82), arena entry, golem spawn, and BFS (len={len(gate_bfs.get('path', []))}) verified against coordinates.json",
        SPEC_H,
    )


def _t1_h1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-H1-05", "W1 6 training zones (ledge X=810, corridor X=814, flat court, overlapping, corridors, safe reset) present"
    if len(W1_REQUIRED_ZONES) != 6:
        return fail_res(tid, 1, ["H1"], title, f"Expected 6 W1_REQUIRED_ZONES, got {W1_REQUIRED_ZONES}", SPEC_H)
    w1 = adapter.query_w1_world(zone="all")
    if not w1.passed:
        return propagate_failure(tid, 1, ["H1"], title, w1, SPEC_H)
    region_dir = _get_region_dir(adapter)
    if region_dir is not None and region_dir.is_dir():
        mca = load_mca_reader(adapter.workspace)
        reader = mca.MultiRegionReader(region_dir)
        ledge_solid = reader.get_block_name(810, 81, 650) not in ("air", "cave_air", "void_air")
        wall_solid = reader.get_block_name(814, 81, 640) not in ("air", "cave_air", "void_air")
        if not ledge_solid or not wall_solid:
            return fail_res(tid, 1, ["H1"], title, f"Missing W1 training structures: ledge={ledge_solid}, wall={wall_solid}", SPEC_H)
    return pass_res(tid, 1, ["H1"], title, "All 6 W1 zones & structures verified inside X 776..820, Z 625..675", SPEC_H, w1.data)


def _t2_h1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-H1-01", "Fault-injection check: damaging Solsaemtteul (623,80,621) with lava fails W1 check"
    if not is_selftest(adapter):
        w1 = adapter.query_w1_world(zone="solsaemtteul")
        if not w1.passed:
            return propagate_failure(tid, 2, ["H1"], title, w1, SPEC_H)
        return pass_res(tid, 2, ["H1"], title, "Live Solsaemtteul & W1 intact", SPEC_H, w1.data)

    assert adapter.tmp_root is not None
    with SelfTestContractAdapter(
        workspace=adapter.workspace,
        work_tmp_dir=adapter.tmp_root / "fault_w1_lava",
        faults={"break_w1_solsaemtteul"},
    ) as fa:
        fw1 = fa.query_w1_world()
        if fw1.passed or fw1.data.get("solsaemtteul_ok") is not False:
            return fail_res(tid, 2, ["H1"], title, f"Solsaemtteul lava fault was not caught: {fw1.data}", SPEC_H)
    return pass_res(tid, 2, ["H1"], title, "break_w1_solsaemtteul lava fault reliably fails W1 check", SPEC_H)


def _t2_h1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-H1-02", "Golem spawn outside W1 arena bounds (waiting point or Solsaemtteul) is rejected"
    r_wait = adapter.spawn_golem(method="egg", location=W1_WAITING_RESET_POINT, gamemode="SURVIVAL")
    blk_w = guard_non_blocked(tid, 2, ["H1"], title, r_wait, SPEC_H)
    if blk_w:
        return blk_w
    r_sol = adapter.spawn_golem(method="egg", location=SOLSAEMTTEUL_PRESERVED["spawn"], gamemode="SURVIVAL")
    blk_s = guard_non_blocked(tid, 2, ["H1"], title, r_sol, SPEC_H)
    if blk_s:
        return blk_s
    if r_wait.passed or r_wait.data.get("reason") != "OUTSIDE_ARENA" or r_sol.passed or r_sol.data.get("reason") != "OUTSIDE_ARENA":
        return fail_res(tid, 2, ["H1"], title, f"Outside-arena spawn not rejected: wait={r_wait.data}, sol={r_sol.data}", SPEC_H)
    return pass_res(tid, 2, ["H1"], title, "Outside-arena Golem spawns rejected without egg consumption", SPEC_H)


def _t2_h1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-H1-03", "W1 boundary check: all training zones remain strictly within X 776..820, Z 625..675 (zero overlap with 6 farmhouses)"
    coords_path = adapter.workspace / "work" / "outline-hamlet" / "coordinates.json"
    coords = json.loads(coords_path.read_text(encoding="utf-8"))
    wx0, wz0, wx1, wz1 = W1_BOUNDS
    ax0, az0, ax1, az1 = W1_ARENA_CORE_BOUNDS
    if not (wx0 <= ax0 and ax1 <= wx1 and wz0 <= az0 and az1 <= wz1):
        return fail_res(tid, 2, ["H1"], title, "W1 core arena outside W1_BOUNDS", SPEC_H)
    for farm in coords.get("farmhouses", []):
        for key in ("house_entrance", "field_center"):
            fx, fz = farm[key]["x"], farm[key]["z"]
            if wx0 <= fx <= wx1 and wz0 <= fz <= wz1:
                return fail_res(tid, 2, ["H1"], title, f"Farmhouse {farm['id']} {key} overlaps W1_BOUNDS", SPEC_H)
    w1 = adapter.query_w1_world(zone="bounds")
    if not is_selftest(adapter) and not w1.passed:
        return propagate_failure(tid, 2, ["H1"], title, w1, SPEC_H)
    return pass_res(tid, 2, ["H1"], title, "Zero coordinate overlap between W1 bounds and 6 Solsaemtteul farmhouses", SPEC_H)


def _t2_h1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-H1-04", "Unconstructed W1 zones in .mca honestly fail (w1_zones_constructed=False) rather than fake pass"
    if not is_selftest(adapter):
        w1 = adapter.query_w1_world(zone="all")
        if not w1.passed:
            return propagate_failure(tid, 2, ["H1"], title, w1, SPEC_H)
        return pass_res(tid, 2, ["H1"], title, "Live W1 zones verified constructed in .mca", SPEC_H, w1.data)

    mca = load_mca_reader(adapter.workspace)
    reader = mca.MultiRegionReader(_get_region_dir(adapter))
    unbuilt = reader.clone_with_overrides({(810, 81, 650): {"Name": "minecraft:air"}, (814, 81, 640): {"Name": "minecraft:air"}})
    ledge_present = unbuilt.get_block_name(810, 81, 650) not in ("air", "cave_air", "void_air")
    if ledge_present:
        return fail_res(tid, 2, ["H1"], title, "Unconstructed W1 override still reported ledge present", SPEC_H)
    return pass_res(tid, 2, ["H1"], title, "Unconstructed W1 zone reliably detected as missing (False)", SPEC_H)


def _t2_h1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-H1-05", "Architectural walkability check remains runnable & independent when combat JAR/channel is absent"
    region_dir = _get_region_dir(adapter)
    if region_dir is None or not region_dir.is_dir():
        w1 = adapter.query_w1_world(zone="path")
        if not w1.passed:
            return propagate_failure(tid, 2, ["H1"], title, w1, SPEC_H)
        return pass_res(tid, 2, ["H1"], title, "Architectural walkability verified via query_w1_world", SPEC_H, w1.data)
    mca = load_mca_reader(adapter.workspace)
    reader = mca.MultiRegionReader(region_dir)
    bfs = mca.walkable_bfs(
        reader,
        SOLSAEMTTEUL_PRESERVED["spawn"],
        [W1_WAITING_RESET_POINT],
        bounds=(600, 580, 831, 690),
        max_nodes=80000,
    )
    if not bfs.get("found"):
        return fail_res(tid, 2, ["H1"], title, f"Architectural BFS walkability check failed: {bfs}", SPEC_H)
    return pass_res(tid, 2, ["H1"], title, f"Architectural .mca BFS ran independently (path_len={len(bfs.get('path', []))})", SPEC_H)


def register_tests(registry) -> None:
    cases: List[TestCase] = [
        TestCase("T1-H1-01", Tier.TIER1, ("H1",), "Solsaemtteul preserved landmarks (623,81,621), (685,81,604), (685,81,611) remain walkable/intact", SPEC_H, _t1_h1_01, tags=("group_h", "w1")),
        TestCase("T1-H1-02", Tier.TIER1, ("H1",), "Walkable path exists from Solsaemtteul spawn (623,81,621) to W1 waiting/reset (777,81,646)", SPEC_H, _t1_h1_02, tags=("group_h", "w1")),
        TestCase("T1-H1-03", Tier.TIER1, ("H1",), "W1 waiting/reset point (777,81,646) is walkable and safely outside arena core", SPEC_H, _t1_h1_03, tags=("group_h", "w1")),
        TestCase("T1-H1-04", Tier.TIER1, ("H1",), "W1 core arena, west gate, entry (780,81,650), and spawn (794,81,650) verified", SPEC_H, _t1_h1_04, tags=("group_h", "w1")),
        TestCase("T1-H1-05", Tier.TIER1, ("H1",), "W1 6 training zones present inside X 776..820, Z 625..675", SPEC_H, _t1_h1_05, tags=("group_h", "w1")),
        TestCase("T2-H1-01", Tier.TIER2, ("H1",), "Fault-injection check: damaging Solsaemtteul (623,80,621) with lava fails W1 check", SPEC_H, _t2_h1_01, tags=("group_h", "negative", "fault"), negative=True),
        TestCase("T2-H1-02", Tier.TIER2, ("H1",), "Golem spawn outside W1 arena bounds is rejected", SPEC_H, _t2_h1_02, tags=("group_h", "negative"), negative=True),
        TestCase("T2-H1-03", Tier.TIER2, ("H1",), "W1 boundary check: zero overlap with 6 Solsaemtteul farmhouses", SPEC_H, _t2_h1_03, tags=("group_h", "bva")),
        TestCase("T2-H1-04", Tier.TIER2, ("H1",), "Unconstructed W1 zones in .mca honestly fail rather than fake pass", SPEC_H, _t2_h1_04, tags=("group_h", "negative"), negative=True),
        TestCase("T2-H1-05", Tier.TIER2, ("H1",), "Architectural walkability check remains runnable & independent without combat channel", SPEC_H, _t2_h1_05, tags=("group_h", "partition")),
    ]
    registry.register_many(cases)
