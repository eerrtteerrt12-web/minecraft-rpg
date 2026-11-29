"""Update work/outline-hamlet/coordinates.json with W1 Training Ground metadata and sync to V1."""
from __future__ import annotations

import hashlib
import json
import shutil
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
COORDS_PATH = REPO_ROOT / "work" / "outline-hamlet" / "coordinates.json"
V1_COORDS_PATH = Path(
    r"C:\마인크래프트 로컬\three-continents-outline-dev\plugins\IsekaiRpg\solsam-hamlet-coordinates.json"
)


def main() -> None:
    data = json.loads(COORDS_PATH.read_text(encoding="utf-8"))

    # Preserve all existing keys verbatim, adding w1_training_ground
    data["w1_training_ground"] = {
        "world": "world_three_continents_outline",
        "bounds": {"min_xyz": [776, 68, 625], "max_xyz": [820, 90, 675]},
        "preserved_exclusions": {
            "solsaemtteul_max_x": 775,
            "arena_lane_road": {"min_xz": [776, 646], "max_xz": [782, 651]},
            "west_entrance_props": [
                {"block": "barrel", "xyz": [776, 81, 653]},
                {"block": "grindstone", "xyz": [777, 81, 653]},
                {"block": "spruce_sign", "xyz": [778, 81, 653]},
            ],
        },
        "waiting_reset_point": {"x": 777, "y": 81, "z": 646, "yaw": -75.0, "pitch": 0.0},
        "zones": {
            "zone1_flat_comparison_court": {
                "min_xyz": [782, 80, 639],
                "max_xyz": [806, 84, 661],
                "interior_xz": [783, 640, 805, 660],
                "floor_y": 80,
                "feet_y": 81,
                "gates": {
                    "west": {"x": 782, "z_range": [648, 652], "floor_y": 80, "open_y": [81, 84]},
                    "north": {"z": 639, "x_range": [792, 796], "floor_y": 80, "open_y": [81, 84]},
                    "south": {"z": 661, "x_range": [792, 796], "floor_y": 80, "open_y": [81, 84]},
                    "east_5a": {"x": 806, "z_range": [648, 652], "floor_y": 80, "open_y": [81, 84]},
                },
                "internal_los_wall": {"min_xyz": [787, 81, 657], "max_xyz": [791, 83, 657]},
                "wall_heights": {"perimeter_wall_y": 81, "pillars_y": [81, 83], "los_wall_y": [81, 83]},
                "materials": [
                    "stone_bricks",
                    "cracked_stone_bricks",
                    "polished_andesite",
                    "polished_deepslate",
                    "cut_copper",
                    "chiseled_deepslate",
                    "cobblestone_wall",
                    "deepslate_bricks",
                    "lantern",
                ],
                "start_pads": {
                    "golem_center": {"xyz": [794, 81, 650], "yaw": 90.0, "pitch": 0.0},
                    "front_player": {"xyz": [787, 81, 650], "yaw": -90.0, "pitch": 0.0},
                    "left_north_player": {"xyz": [794, 81, 644], "yaw": 0.0, "pitch": 0.0},
                    "right_south_player": {"xyz": [794, 81, 656], "yaw": 180.0, "pitch": 0.0},
                    "humanoid_pvp": {"xyz": [800, 81, 650], "yaw": 90.0, "pitch": 0.0},
                    "third_party_inner": {"xyz": [801, 81, 657], "yaw": 135.0, "pitch": 0.0},
                    "los_front": {"xyz": [789, 81, 655], "yaw": 0.0, "pitch": 0.0},
                    "los_behind_wall": {"xyz": [789, 81, 659], "yaw": 180.0, "pitch": 0.0},
                },
            },
            "zone2_dodge_physics_boundaries": {
                "min_xyz": [782, 80, 662],
                "max_xyz": [806, 84, 674],
                "floor_y": 80,
                "feet_y": 81,
                "one_wall_corridor": {
                    "lane_xz": [783, 670, 793, 672],
                    "wall_xyz": [783, 81, 673, 793, 83, 673],
                    "open_escape_xyz": [795, 81, 672],
                },
                "two_wall_corridor": {
                    "lane_xz": [797, 668, 804, 669],
                    "north_wall_xyz": [797, 81, 667, 804, 83, 667],
                    "south_wall_xyz": [797, 81, 670, 804, 83, 670],
                    "west_escape_xyz": [796, 81, 668],
                    "east_escape_xyz": [805, 81, 668],
                },
                "wall_heights": {"corridor_walls_y": [81, 83], "curb_wall_y": 81},
                "materials": [
                    "stone_bricks",
                    "deepslate_bricks",
                    "chiseled_deepslate",
                    "polished_andesite",
                    "cut_copper",
                    "polished_blackstone",
                    "cobblestone_wall",
                ],
                "start_pads": {
                    "inside_r12_marker": {"xyz": [794, 81, 662], "yaw": 180.0, "pitch": 0.0},
                    "outside_r12_marker": {"xyz": [794, 81, 663], "yaw": 180.0, "pitch": 0.0},
                    "reset_return": {"xyz": [794, 81, 665], "yaw": 180.0, "pitch": 0.0},
                    "dodge_front": {"xyz": [794, 81, 666], "yaw": 180.0, "pitch": 0.0},
                    "dodge_left": {"xyz": [791, 81, 666], "yaw": 180.0, "pitch": 0.0},
                    "dodge_right": {"xyz": [797, 81, 666], "yaw": 180.0, "pitch": 0.0},
                    "one_wall_start": {"xyz": [788, 81, 672], "yaw": -90.0, "pitch": 0.0},
                    "one_wall_escape": {"xyz": [795, 81, 672], "yaw": -90.0, "pitch": 0.0},
                    "two_wall_start": {"xyz": [800, 81, 668], "yaw": -90.0, "pitch": 0.0},
                    "two_wall_escape_west": {"xyz": [796, 81, 668], "yaw": 90.0, "pitch": 0.0},
                    "two_wall_escape_east": {"xyz": [805, 81, 668], "yaw": -90.0, "pitch": 0.0},
                },
            },
            "zone3_dash_jump_elevation_steps": {
                "min_xyz": [782, 80, 626],
                "max_xyz": [814, 83, 635],
                "floor_y": {"ground_lane_a": 80, "step_1": 81, "step_2": 82, "landing": 80, "buffer_z635": 80},
                "feet_y": {"ground_lane_a": 81, "step_1": 82, "step_2": 83, "landing": 81, "buffer_z635": 81},
                "wall_heights": {"north_parapet_y": 81, "pillars_y": [81, 82], "step_heights": [1, 2]},
                "materials": [
                    "stone_bricks",
                    "chiseled_stone_bricks",
                    "polished_deepslate",
                    "deepslate_bricks",
                    "polished_andesite",
                    "cut_copper",
                    "chiseled_deepslate",
                    "stone_brick_stairs",
                    "cobblestone_wall",
                ],
                "start_pads": {
                    "lane_a_ground_start": {"xyz": [785, 81, 633], "yaw": -90.0, "pitch": 0.0},
                    "lane_b_steps_start": {"xyz": [785, 81, 629], "yaw": -90.0, "pitch": 0.0},
                    "step_plus1_center": {"xyz": [793, 82, 629], "yaw": -90.0, "pitch": 0.0},
                    "step_plus2_center": {"xyz": [800, 83, 629], "yaw": -90.0, "pitch": 0.0},
                    "landing_air_dodge": {"xyz": [805, 81, 629], "yaw": -90.0, "pitch": 0.0},
                },
            },
            "zone4_overlapping_attack_east_pvp": {
                "min_xyz": [807, 80, 644],
                "max_xyz": [818, 83, 659],
                "floor_y": 80,
                "feet_y": 81,
                "tactical_plinth_probe": {"xyz": [810, 81, 650], "material": "polished_deepslate", "headroom_air_y": [82, 84]},
                "dual_overlap_inlay": {"min_xz": [812, 650], "max_xz": [814, 652], "center_xyz": [812, 81, 651]},
                "wall_heights": {"east_border_wall_y": 81, "east_escape_opening_z": [649, 653]},
                "materials": [
                    "stone_bricks",
                    "red_nether_bricks",
                    "polished_blackstone",
                    "cut_copper",
                    "polished_deepslate",
                    "chiseled_deepslate",
                    "polished_andesite",
                    "cobblestone_wall",
                ],
                "start_pads": {
                    "origin_a": {"xyz": [810, 81, 647], "yaw": -45.0, "pitch": 0.0},
                    "origin_b": {"xyz": [810, 81, 655], "yaw": -135.0, "pitch": 0.0},
                    "dual_overlap_spot": {"xyz": [812, 81, 651], "yaw": 90.0, "pitch": 0.0},
                    "single_hit_a_only": {"xyz": [812, 81, 646], "yaw": 90.0, "pitch": 0.0},
                    "single_hit_b_only": {"xyz": [812, 81, 656], "yaw": 90.0, "pitch": 0.0},
                    "ranged_west_pair": {"xyz": [808, 81, 651], "yaw": -90.0, "pitch": 0.0},
                    "open_escape_ranged_east": {"xyz": [817, 81, 651], "yaw": 90.0, "pitch": 0.0},
                },
            },
            "zone5_ambush_3rdparty_golem_corridors": {
                "min_xyz": [805, 80, 636],
                "max_xyz": [818, 85, 672],
                "floor_y": 80,
                "feet_y": 81,
                "subzones": {
                    "5a_golem_aggro_entry": {"min_xyz": [805, 80, 648], "max_xyz": [809, 85, 652], "gate_x": 806, "z_range": [648, 652]},
                    "5b_corner_ambush": {"min_xyz": [807, 80, 636], "max_xyz": [818, 84, 643], "baffle_wall": [808, 81, 640, 814, 83, 641]},
                    "5c_third_party_join": {"min_xyz": [809, 80, 660], "max_xyz": [813, 83, 672], "lane_x_range": [810, 812]},
                },
                "wall_heights": {"5a_gate_pillars_y": [81, 84], "5b_ambush_walls_y": [81, 83], "5c_bollards_y": [81, 82]},
                "materials": ["stone_bricks", "deepslate_bricks", "polished_deepslate", "chiseled_deepslate", "polished_andesite", "cut_copper", "cobblestone_wall", "iron_bars", "lantern"],
                "start_pads": {
                    "5a_golem_approach": {"xyz": [804, 81, 650], "yaw": -90.0, "pitch": 0.0},
                    "5a_east_court_entry": {"xyz": [808, 81, 650], "yaw": 90.0, "pitch": 0.0},
                    "5b_ambusher_start": {"xyz": [810, 81, 638], "yaw": -90.0, "pitch": 0.0},
                    "5b_corner_turn": {"xyz": [816, 81, 638], "yaw": 0.0, "pitch": 0.0},
                    "5b_ambush_exit": {"xyz": [816, 81, 644], "yaw": 45.0, "pitch": 0.0},
                    "5b_target_spot": {"xyz": [812, 81, 648], "yaw": 180.0, "pitch": 0.0},
                    "5c_third_party_staging": {"xyz": [811, 81, 670], "yaw": 180.0, "pitch": 0.0},
                    "5c_circle_join_tick": {"xyz": [811, 81, 658], "yaw": 180.0, "pitch": 0.0},
                },
            },
            "zone6_safe_waiting_reset_observer": {
                "min_xyz": [776, 80, 640],
                "max_xyz": [781, 84, 646],
                "floor_y": {"waiting_apron": 80, "observer_deck": 81},
                "feet_y": {"waiting_apron": 81, "observer_deck": 82},
                "observation_window": {"x": 782, "z_range": [641, 645], "parapet_y": 81, "open_sightline_y": [82, 84]},
                "wall_heights": {"deck_railing_y": 82, "window_parapet_y": 81},
                "materials": ["stone_bricks", "polished_deepslate", "chiseled_deepslate", "polished_andesite", "stone_brick_stairs", "cobblestone_wall", "lantern", "spruce_sign"],
                "start_pads": {
                    "safe_waiting": {"xyz": [777, 81, 646], "yaw": -75.0, "pitch": 0.0},
                    "reset_pad": {"xyz": [779, 81, 645], "yaw": -90.0, "pitch": 0.0},
                    "observer_deck": {"xyz": [779, 82, 642], "yaw": -70.0, "pitch": 5.0},
                },
            },
        },
        "recommended_bounds": {
            "hamlet_iron_golem_config_yml": {
                "world": "world_three_continents_outline",
                "center": [794.5, 81.0, 650.5],
                "radius": 12.0,
                "vertical_range": 4.0,
                "note": "Keep radius=12 unchanged in config.yml for M1/E2E compatibility",
            },
            "pve_aggro_extended_bounds": {
                "min_xyz": [782.0, 79.0, 639.0],
                "max_xyz": [818.5, 86.0, 661.5],
                "note": "Controlled Zone 5A+Zone 4 Golem extension for M3 E4; strictly X>=782 so Zone 6 & road stay immune",
            },
            "pvp_court_bounds": {
                "primary_east_court": {"min_xyz": [807.0, 80.0, 644.0], "max_xyz": [818.0, 86.0, 659.0], "center": [812.5, 81.0, 651.5]},
                "full_arena_when_golem_absent": {"min_xyz": [783.0, 80.0, 640.0], "max_xyz": [818.0, 86.0, 660.0]},
            },
            "safe_waiting_bounds": {
                "min_xyz": [776.0, 80.0, 640.0],
                "max_xyz": [781.5, 86.0, 646.5],
            },
        },
    }

    text = json.dumps(data, indent=2, ensure_ascii=False) + "\n"
    COORDS_PATH.write_text(text, encoding="utf-8")
    shutil.copy2(COORDS_PATH, V1_COORDS_PATH)

    h1 = hashlib.sha256(COORDS_PATH.read_bytes()).hexdigest()
    h2 = hashlib.sha256(V1_COORDS_PATH.read_bytes()).hexdigest()
    assert h1 == h2, f"SHA256 mismatch: {h1} != {h2}"
    print("COORDINATES_SYNC_OK", h1, COORDS_PATH.stat().st_size, "bytes")


if __name__ == "__main__":
    main()
