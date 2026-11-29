"""Offline MCA 3D walkability, E2E probe, entity preservation, and block-diff check for W1."""
from __future__ import annotations

import argparse
import importlib.util
import sys
from pathlib import Path
from typing import Dict, List, Tuple

sys.dont_write_bytecode = True

REPO_ROOT = Path(__file__).resolve().parents[2]


def load_mca_reader():
    spec = importlib.util.spec_from_file_location(
        "_ro_mca_reader", str(REPO_ROOT / "tests" / "e2e" / "mca_reader.py")
    )
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


W1_PAD_GOALS: Dict[str, Tuple[int, int, int]] = {
    # Zone 1
    "z1_center_golem": (794, 81, 650),
    "z1_front_player": (787, 81, 650),
    "z1_left_n": (794, 81, 644),
    "z1_right_s": (794, 81, 656),
    "z1_humanoid_pvp": (800, 81, 650),
    "z1_third_party_inner": (801, 81, 657),
    "z1_los_front": (789, 81, 655),
    "z1_los_behind": (789, 81, 659),
    # Zone 2
    "z2_inside_r12": (794, 81, 662),
    "z2_outside_r12": (794, 81, 663),
    "z2_reset_return": (794, 81, 665),
    "z2_dodge_front": (794, 81, 666),
    "z2_dodge_left": (791, 81, 666),
    "z2_dodge_right": (797, 81, 666),
    "z2_1wall_start": (788, 81, 672),
    "z2_1wall_escape": (795, 81, 672),
    "z2_2wall_start": (800, 81, 668),
    "z2_2wall_escape_w": (796, 81, 668),
    "z2_2wall_escape_e": (805, 81, 668),
    # Zone 3
    "z3_lane_a_start": (785, 81, 633),
    "z3_lane_b_start": (785, 81, 629),
    "z3_step_plus1": (793, 82, 629),
    "z3_step_plus2": (800, 83, 629),
    "z3_landing": (805, 81, 629),
    # Zone 4
    "z4_origin_a": (810, 81, 647),
    "z4_origin_b": (810, 81, 655),
    "z4_dual_overlap": (812, 81, 651),
    "z4_single_a": (812, 81, 646),
    "z4_single_b": (812, 81, 656),
    "z4_ranged_west": (808, 81, 651),
    "z4_escape_ranged_east": (817, 81, 651),
    # Zone 5
    "z5a_golem_approach": (804, 81, 650),
    "z5a_east_entry": (808, 81, 650),
    "z5b_ambush_start": (810, 81, 638),
    "z5b_corner_turn": (816, 81, 638),
    "z5b_ambush_exit": (816, 81, 644),
    "z5b_target_spot": (812, 81, 648),
    "z5c_staging": (811, 81, 670),
    "z5c_circle_join": (811, 81, 658),
    # Zone 6
    "z6_waiting": (777, 81, 646),
    "z6_reset_pad": (779, 81, 645),
    "z6_observer_deck": (779, 82, 642),
}


def in_w1_editable(x: int, z: int) -> bool:
    if not (776 <= x <= 820 and 625 <= z <= 675):
        return False
    if 776 <= x <= 782 and 646 <= z <= 651:
        return False
    if 776 <= x <= 781 and 652 <= z <= 675:
        return False
    if x == 782 and z == 653:
        return False
    return True


def diff_world_against_backup(mca, world_dir: Path, backup_world_dir: Path) -> List[Tuple[int, int, int, str, str]]:
    r_cur = mca.MultiRegionReader(world_dir / "region")
    r_bak = mca.MultiRegionReader(backup_world_dir / "region")
    violations: List[Tuple[int, int, int, str, str]] = []
    min_cx, max_cx = (560 >> 4), (840 >> 4)
    min_cz, max_cz = (480 >> 4), (720 >> 4)
    for cx in range(min_cx, max_cx + 1):
        for cz in range(min_cz, max_cz + 1):
            c_cur = r_cur.get_chunk(cx, cz)
            c_bak = r_bak.get_chunk(cx, cz)
            if c_cur is None and c_bak is None:
                continue
            for lx in range(16):
                wx = (cx << 4) + lx
                for lz in range(16):
                    wz = (cz << 4) + lz
                    if in_w1_editable(wx, wz):
                        continue
                    strict_surface = (755 <= wx <= 835 and 615 <= wz <= 685)
                    for wy in range(60, 100):
                        b_cur = r_cur.get_block_name(wx, wy, wz)
                        b_bak = r_bak.get_block_name(wx, wy, wz)
                        if b_cur != b_bak:
                            above = r_cur.get_block_name(wx, wy + 1, wz)
                            is_covered_grass = b_bak == "grass_block" and b_cur == "dirt" and (
                                not strict_surface or wy <= 79 or above not in ("air", "cave_air", "void_air")
                            )
                            if is_covered_grass:
                                continue
                            if not strict_surface and b_bak == "air" and b_cur == "water":
                                continue
                            violations.append((wx, wy, wz, b_bak, b_cur))
                            if len(violations) >= 20:
                                return violations
    return violations


def check_villagers(mca, world_dir: Path) -> Dict[str, Tuple[float, float, float]]:
    er = mca.MultiRegionReader(world_dir / "entities")
    found: Dict[str, Tuple[float, float, float]] = {}
    for cx in range(572 >> 4, (830 >> 4) + 1):
        for cz in range(480 >> 4, (720 >> 4) + 1):
            chunk = er.get_chunk(cx, cz)
            if not chunk:
                continue
            for ent in chunk.get("Entities", []):
                if ent.get("id") == "minecraft:villager":
                    tags = ent.get("Tags", [])
                    for t in tags:
                        if str(t).startswith("atlas_hamlet_npc_"):
                            pos = ent.get("Pos", [0.0, 0.0, 0.0])
                            found[str(t)] = (float(pos[0]), float(pos[1]), float(pos[2]))
    return found


def verify_world(world_dir: Path, backup_world_dir: Path | None) -> None:
    mca = load_mca_reader()
    r = mca.MultiRegionReader(world_dir / "region")

    # 1. Core BFS from spawn -> hamlet -> waiting -> entry -> golem
    core_checks = [
        ("spawn->hamlet", (623, 81, 621), (685, 81, 604), (572, 480, 830, 720)),
        ("hamlet->waiting", (685, 81, 604), (777, 81, 646), (572, 480, 830, 720)),
        ("waiting->entry", (777, 81, 646), (780, 81, 650), (774, 624, 822, 676)),
        ("entry->golem", (780, 81, 650), (794, 81, 650), (776, 625, 820, 675)),
    ]
    for label, start, goal, bounds in core_checks:
        res = mca.walkable_bfs(r, start, [goal], bounds=bounds, max_nodes=120000)
        assert res.get("found"), f"Core BFS failed for {label}: {start} -> {goal}"
        print(f"CORE_BFS_OK {label}: len={len(res['path'])}")

    # 2. BFS from arena_entry (780, 81, 650) into ALL 6 W1 zone pads (all 42 pads)
    bfs_all = mca.walkable_bfs(
        r,
        (780, 81, 650),
        [],
        bounds=(776, 625, 820, 675),
        max_nodes=80000,
        return_visited=True,
    )
    visited = bfs_all.get("visited_set", set())
    missing_pads = [
        (name, xyz) for name, xyz in W1_PAD_GOALS.items() if xyz not in visited
    ]
    assert not missing_pads, f"Unreachable W1 pads from (780,81,650): {missing_pads}"
    print(f"ALL_W1_PADS_WALKABLE {len(W1_PAD_GOALS)}/{len(W1_PAD_GOALS)} (visited={len(visited)})")

    # 3. E2E probes & lane alignment checks
    for z in range(648, 653):
        for y in (81, 82, 83, 84):
            b = r.get_block_name(782, y, z)
            assert b in ("air", "cave_air", "void_air"), f"West gate blocked at (782,{y},{z})={b}"
    assert r.get_block_name(814, 81, 640) == "deepslate_bricks", "Expected solid baffle at (814,81,640)"
    assert r.get_block_name(810, 81, 650) == "polished_deepslate", "Expected solid plinth at (810,81,650)"
    for y in (82, 83, 84):
        assert r.get_block_name(810, y, 650) in ("air", "cave_air", "void_air"), f"Plinth headroom blocked at Y={y}"
    for z in (648, 649, 651, 652):
        for x in range(806, 818):
            assert mca.is_walkable_cell(r, x, 81, z), f"Flat lane cell not walkable at ({x},81,{z})"
    # Props preserved
    assert r.get_block_name(776, 81, 653) == "barrel"
    assert r.get_block_name(777, 81, 653) == "grindstone"
    assert r.get_block_name(778, 81, 653) == "spruce_sign"
    print("E2E_PROBES_AND_PROPS_OK")

    # 4. Villagers check
    villagers = check_villagers(mca, world_dir)
    expected_tags = {f"atlas_hamlet_npc_{i}" for i in range(1, 7)}
    assert set(villagers.keys()) == expected_tags, f"Villager mismatch: {villagers}"
    print("VILLAGERS_OK", sorted(villagers.items()))

    # 5. Zero out-of-bounds diff against backup
    if backup_world_dir is not None:
        diffs = diff_world_against_backup(mca, world_dir, backup_world_dir)
        assert not diffs, f"Out-of-bounds block diffs found: {diffs}"
        print("ZERO_OUT_OF_BOUNDS_DIFFS_OK")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("world_dir", type=Path)
    parser.add_argument("--backup-world", type=Path, default=None)
    args = parser.parse_args()
    verify_world(args.world_dir, args.backup_world)


if __name__ == "__main__":
    main()
