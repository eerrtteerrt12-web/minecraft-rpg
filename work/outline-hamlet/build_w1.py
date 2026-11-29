"""Generate the W1 V1 Combat Training Ground datapack (w1_training.zip).

Strictly scoped to X 776..820, Z 625..675 while preserving:
- Solsaemtteul (X <= 775)
- ARENA_LANE road (X 776..782, Z 646..651)
- West entrance props ((776..778, 81, 653))
- Core landmarks: (780, 80, 650) packed_mud, (794, 80, 650) polished_andesite
"""
from __future__ import annotations

import argparse
import json
import zipfile
from pathlib import Path
from typing import Dict, List, Tuple

NAMESPACE = "w1_training"
W1_MIN_X, W1_MAX_X = 776, 820
W1_MIN_Z, W1_MAX_Z = 625, 675
MIN_Y, MAX_Y = 65, 92

# Strict exclusion boxes (X1, Z1, X2, Z2) that must NEVER be modified
NO_TOUCH_BOXES: Tuple[Tuple[int, int, int, int], ...] = (
    (776, 646, 782, 651),  # ARENA_LANE road & west gate floor/frame
    (776, 652, 781, 675),  # West props (776..778, 81, 653) & natural margin
    (782, 653, 782, 653),  # Existing lantern pillar at (782, 653)
)


def _overlaps_no_touch(x1: int, z1: int, x2: int, z2: int) -> bool:
    for nx1, nz1, nx2, nz2 in NO_TOUCH_BOXES:
        if x1 <= nx2 and x2 >= nx1 and z1 <= nz2 and z2 >= nz1:
            return True
    return False


def _validate_box(x1: int, y1: int, z1: int, x2: int, y2: int, z2: int) -> None:
    lx1, lx2 = min(x1, x2), max(x1, x2)
    ly1, ly2 = min(y1, y2), max(y1, y2)
    lz1, lz2 = min(z1, z2), max(z1, z2)
    if lx1 < W1_MIN_X or lx2 > W1_MAX_X or lz1 < W1_MIN_Z or lz2 > W1_MAX_Z:
        raise ValueError(
            f"W1 bounds violation: ({lx1}..{lx2}, {lz1}..{lz2}) outside "
            f"({W1_MIN_X}..{W1_MAX_X}, {W1_MIN_Z}..{W1_MAX_Z})"
        )
    if ly1 < MIN_Y or ly2 > MAX_Y:
        raise ValueError(f"W1 Y violation: {ly1}..{ly2} outside {MIN_Y}..{MAX_Y}")
    if _overlaps_no_touch(lx1, lz1, lx2, lz2):
        raise ValueError(
            f"W1 no-touch violation: ({lx1}..{lx2}, {lz1}..{lz2}) overlaps preserved road/props"
        )
    vol = (lx2 - lx1 + 1) * (ly2 - ly1 + 1) * (lz2 - lz1 + 1)
    if vol > 32768:
        raise ValueError(f"Fill volume {vol} exceeds 32768 limit")


class CmdBuilder:
    def __init__(self) -> None:
        self.lines: List[str] = []

    @staticmethod
    def _qual(block: str) -> str:
        return block if block.startswith("minecraft:") else f"minecraft:{block}"

    def fill(self, x1: int, y1: int, z1: int, x2: int, y2: int, z2: int, block: str) -> None:
        _validate_box(x1, y1, z1, x2, y2, z2)
        lx1, lx2 = min(x1, x2), max(x1, x2)
        ly1, ly2 = min(y1, y2), max(y1, y2)
        lz1, lz2 = min(z1, z2), max(z1, z2)
        self.lines.append(
            f"fill {lx1} {ly1} {lz1} {lx2} {ly2} {lz2} {self._qual(block)}"
        )

    def set(self, x: int, y: int, z: int, block: str) -> None:
        _validate_box(x, y, z, x, y, z)
        self.lines.append(f"setblock {x} {y} {z} {self._qual(block)}")

    def sign(self, x: int, y: int, z: int, lines: Tuple[str, str, str, str], rotation: int = 0) -> None:
        _validate_box(x, y, z, x, y, z)
        texts = ",".join(json.dumps(line, ensure_ascii=False) for line in lines)
        self.lines.append(
            f"setblock {x} {y} {z} minecraft:spruce_sign[rotation={rotation}]"
            f"{{front_text:{{messages:[{texts}],has_glowing_text:1b}},is_waxed:1b}}"
        )


def build_terrace_and_clear(b: CmdBuilder) -> None:
    # Grade solid terrace foundation X 783..818, Z 626..673 (never touches X<=782 road/props)
    b.fill(783, 68, 626, 818, 76, 673, "stone")
    b.fill(783, 77, 626, 818, 79, 673, "dirt")
    b.fill(783, 80, 626, 818, 80, 673, "stone_bricks")
    # Clear air above terrace Y 81..90
    b.fill(783, 81, 626, 818, 90, 673, "air")

    # Also grade X=782 north (Z 626..645) and south (Z 654..673) cleanly
    b.fill(782, 68, 626, 782, 76, 645, "stone")
    b.fill(782, 77, 626, 782, 79, 645, "dirt")
    b.fill(782, 80, 626, 782, 80, 645, "stone_bricks")
    b.fill(782, 81, 626, 782, 90, 645, "air")

    b.fill(782, 68, 654, 782, 76, 673, "stone")
    b.fill(782, 77, 654, 782, 79, 673, "dirt")
    b.fill(782, 80, 654, 782, 80, 673, "stone_bricks")
    b.fill(782, 81, 654, 782, 90, 673, "air")

    # Stepped retaining borders inside X 776..820, Z 625..675
    # North slope Z=625 (X 782..819)
    b.fill(782, 68, 625, 819, 78, 625, "stone")
    b.fill(782, 79, 625, 819, 79, 625, "cobblestone")
    b.fill(782, 80, 625, 819, 90, 625, "air")

    # East slope X=819 (Z 626..674) and X=820 (Z 625..675)
    b.fill(819, 68, 626, 819, 78, 674, "stone")
    b.fill(819, 79, 626, 819, 79, 674, "cobblestone")
    b.fill(819, 80, 626, 819, 90, 674, "air")

    b.fill(820, 68, 625, 820, 77, 675, "stone")
    b.fill(820, 78, 625, 820, 78, 675, "grass_block")
    b.fill(820, 79, 625, 820, 90, 675, "air")

    # South slope Z=674..675 (X 782..819)
    b.fill(782, 68, 674, 818, 78, 674, "stone")
    b.fill(782, 79, 674, 818, 79, 674, "cobblestone")
    b.fill(782, 80, 674, 818, 90, 674, "air")

    b.fill(782, 68, 675, 819, 77, 675, "stone")
    b.fill(782, 78, 675, 819, 78, 675, "grass_block")
    b.fill(782, 79, 675, 819, 90, 675, "air")

    # Open eastern escape landing at X=819, Z=649..653 flush with Y=79 stone_bricks stairs/step
    b.fill(819, 79, 649, 819, 79, 653, "polished_andesite")


def build_zone1_flat_court(b: CmdBuilder) -> None:
    # Subtle textured dark-fantasy court floor inside X 783..805, Z 640..660
    for x in range(783, 806):
        for z in range(640, 661):
            if (x * 7 + z * 11) % 13 == 0:
                b.set(x, 80, z, "cracked_stone_bricks")

    # Preserve/set Golem center stone & copper cross
    b.set(794, 80, 650, "polished_andesite")
    for cx, cz in ((793, 650), (795, 650), (794, 649), (794, 651)):
        b.set(cx, 80, cz, "cut_copper")

    # Flush 1-block distance ticks along Z=650 and X=794
    for x in range(783, 806):
        if x in (793, 794, 795):
            continue
        dist = abs(x - 794)
        mat = "cut_copper" if dist % 5 == 0 else ("polished_deepslate" if dist % 2 == 0 else "polished_andesite")
        b.set(x, 80, 650, mat)

    for z in range(640, 661):
        if z in (649, 650, 651):
            continue
        dist = abs(z - 650)
        mat = "cut_copper" if dist % 5 == 0 else ("polished_deepslate" if dist % 2 == 0 else "polished_andesite")
        b.set(794, 80, z, mat)

    # Start pads & observer points
    for px, pz in (
        (787, 650),  # Front Player
        (794, 644),  # Left (N) Player
        (794, 656),  # Right (S) Player
        (800, 650),  # Humanoid PvP
        (801, 657),  # 3rd-Party Inner
        (789, 655),  # LOS In Front
        (789, 659),  # LOS Behind Wall
    ):
        b.set(px, 80, pz, "chiseled_deepslate")

    # Internal LOS-blocking wall: X 787..791, Z=657, Y=81..83
    b.fill(787, 81, 657, 791, 83, 657, "deepslate_bricks")
    b.set(787, 84, 657, "lantern")
    b.set(791, 84, 657, "lantern")

    # Zone 1 Perimeter Walls
    # North wall Z=639 (gate at X=792..796)
    b.fill(783, 80, 639, 791, 80, 639, "cobblestone")
    b.fill(783, 81, 639, 791, 81, 639, "cobblestone_wall")
    b.fill(797, 80, 639, 805, 80, 639, "cobblestone")
    b.fill(797, 81, 639, 805, 81, 639, "cobblestone_wall")
    b.fill(792, 80, 639, 796, 80, 639, "polished_deepslate")

    # South wall Z=661 (gate at X=792..796)
    b.fill(783, 80, 661, 791, 80, 661, "cobblestone")
    b.fill(783, 81, 661, 791, 81, 661, "cobblestone_wall")
    b.fill(797, 80, 661, 805, 80, 661, "cobblestone")
    b.fill(797, 81, 661, 805, 81, 661, "cobblestone_wall")
    b.fill(792, 80, 661, 796, 80, 661, "polished_deepslate")

    # East wall X=806 (gate at Z=648..652 -> Zone 5A)
    b.fill(806, 80, 640, 806, 80, 647, "cobblestone")
    b.fill(806, 81, 640, 806, 81, 646, "cobblestone_wall")
    b.fill(806, 80, 653, 806, 80, 660, "cobblestone")
    b.fill(806, 81, 654, 806, 81, 660, "cobblestone_wall")
    b.fill(806, 80, 648, 806, 80, 652, "polished_deepslate")

    # West wall X=782 (skip Z=646..651 ARENA_LANE & Z=653 existing pillar; keep Z=652 open)
    b.set(782, 80, 639, "cobblestone")
    b.set(782, 80, 640, "cobblestone")
    b.set(782, 81, 640, "cobblestone_wall")
    # West observation window X=782, Z=641..645: Y=81 low parapet, Y=82..84 open sightline
    b.fill(782, 80, 641, 782, 80, 645, "cobblestone")
    b.fill(782, 81, 641, 782, 81, 645, "cobblestone_wall")
    # West south segment Z=654..661
    b.fill(782, 80, 654, 782, 80, 661, "cobblestone")
    b.fill(782, 81, 654, 782, 81, 660, "cobblestone_wall")
    # Ensure (782, 81..84, 652) is clear open gate
    b.fill(782, 81, 652, 782, 84, 652, "air")

    # Pillars + lanterns on Zone 1 corners & gates (excluding (782,647) & (782,653))
    for px, pz in (
        (782, 639),
        (782, 661),
        (806, 639),
        (806, 661),
        (791, 639),
        (797, 639),
        (791, 661),
        (797, 661),
        (806, 647),
        (806, 653),
    ):
        b.fill(px, 81, pz, px, 83, pz, "polished_deepslate")
        b.set(px, 84, pz, "lantern")
    b.set(806, 82, 646, "iron_bars")
    b.set(806, 82, 654, "iron_bars")


def build_zone2_dodge_boundaries(b: CmdBuilder) -> None:
    # Zone 2: X 782..806, Z 662..674 (south of Zone 1)
    # R<=12 inside marker vs R>12 outside marker
    b.set(794, 80, 662, "cut_copper")
    b.set(794, 80, 663, "polished_blackstone")
    b.set(794, 80, 665, "polished_andesite")

    # Dodge Front / Left / Right start pads
    for px, pz in ((794, 666), (791, 666), (797, 666)):
        b.set(px, 80, pz, "chiseled_deepslate")

    # 1-Wall Corridor: Z=670..672, X=783..793, south wall at Z=673, open end X=795
    b.fill(783, 81, 673, 793, 83, 673, "deepslate_bricks")
    b.set(783, 84, 673, "lantern")
    b.set(793, 84, 673, "lantern")
    b.set(788, 80, 672, "chiseled_deepslate")  # 1-Wall Start
    b.set(795, 80, 672, "polished_andesite")   # 1-Wall Escape

    # Narrow 2-Wall Corridor: Z=668..669, X=797..804 (2 wide), walls at Z=667 & Z=670
    b.fill(797, 81, 667, 804, 83, 667, "deepslate_bricks")
    b.fill(797, 81, 670, 804, 83, 670, "deepslate_bricks")
    b.set(797, 84, 667, "lantern")
    b.set(804, 84, 667, "lantern")
    b.set(800, 80, 668, "chiseled_deepslate")  # 2-Wall Start
    b.set(796, 80, 668, "polished_andesite")   # 2-Wall West Escape
    b.set(805, 80, 668, "polished_andesite")   # 2-Wall East Escape

    # Curbs around Zone 2
    b.fill(782, 80, 662, 782, 80, 674, "cobblestone")
    b.fill(782, 81, 662, 782, 81, 674, "cobblestone_wall")
    b.fill(783, 80, 674, 806, 80, 674, "cobblestone")
    b.fill(783, 81, 674, 806, 81, 674, "cobblestone_wall")
    # East curb X=806 (open gap Z=663..665 to walk directly to Zone 5C / East court)
    b.fill(806, 80, 666, 806, 80, 673, "cobblestone")
    b.fill(806, 81, 666, 806, 81, 673, "cobblestone_wall")
    b.fill(806, 80, 662, 806, 80, 662, "cobblestone")
    b.set(806, 81, 662, "cobblestone_wall")

    for lx, lz in ((782, 674), (794, 674), (806, 674)):
        b.fill(lx, 81, lz, lx, 82, lz, "polished_deepslate")
        b.set(lx, 83, lz, "lantern")
    b.sign(791, 81, 662, ("2구역: 회피·경계", "1벽/2벽 좁은 통로", "R=12 안/밖 표식", ""), 0)


def build_zone3_elevation_steps(b: CmdBuilder) -> None:
    # Zone 3: X 782..814, Z 626..634 (+ Z=635 flush buffer, Z=636..638 X 782..806 apron)
    # West curb along X=782, Z=626..638
    b.fill(782, 80, 626, 782, 80, 638, "cobblestone")
    b.fill(782, 81, 626, 782, 81, 638, "cobblestone_wall")

    # North parapet Z=626, X=783..814
    b.fill(783, 80, 626, 814, 80, 626, "cobblestone")
    b.fill(783, 81, 626, 814, 81, 626, "cobblestone_wall")
    for px in (782, 790, 797, 804, 814):
        b.fill(px, 81, 626, px, 82, 626, "polished_deepslate")
        b.set(px, 83, 626, "lantern")

    # East curb of Zone 3 X=814, Z=627..634
    b.fill(814, 80, 627, 814, 80, 634, "cobblestone")
    b.fill(814, 81, 627, 814, 81, 634, "cobblestone_wall")

    # Lane A (Ground baseline, Z=632..634, X=783..813)
    for x in range(783, 814):
        dist = x - 785
        mat = "cut_copper" if dist % 5 == 0 else ("polished_deepslate" if x % 2 == 0 else "polished_andesite")
        b.set(x, 80, 633, mat)
    b.set(785, 80, 633, "chiseled_deepslate")  # Lane A Start

    # Flush divider Z=631
    b.fill(783, 80, 631, 813, 80, 631, "chiseled_stone_bricks")

    # Lane B (Elevation Steps, Z=628..630, X=783..813)
    b.set(785, 80, 629, "chiseled_deepslate")  # Lane B Start (Y=80 floor, feet=81)
    # +1 Step: X=790..796, Y=81 floor (feet=82)
    b.fill(790, 81, 628, 796, 81, 630, "polished_deepslate")
    b.set(793, 81, 629, "chiseled_deepslate")
    # +2 Step: X=797..803, Y=82 floor (feet=83)
    b.fill(797, 81, 628, 803, 81, 630, "deepslate_bricks")
    b.fill(797, 82, 628, 803, 82, 630, "polished_deepslate")
    b.set(800, 82, 629, "chiseled_deepslate")
    # Landing: X=804..813, Y=80 floor (feet=81)
    b.set(805, 80, 629, "polished_andesite")

    # Walkable Bypass Stairs along Z=627 so BFS & normal players can traverse +1/+2 & descend
    b.set(790, 81, 627, "stone_brick_stairs[facing=east,half=bottom]")
    b.fill(791, 81, 627, 796, 81, 627, "polished_deepslate")
    b.fill(797, 81, 627, 803, 81, 627, "deepslate_bricks")
    b.set(797, 82, 627, "stone_brick_stairs[facing=east,half=bottom]")
    b.fill(798, 82, 627, 803, 82, 627, "polished_deepslate")
    b.set(804, 81, 627, "stone_brick_stairs[facing=west,half=bottom]")

    # Subtle mossy border on X 815..818, Z 626..635 north-east terrace apron
    b.fill(815, 80, 626, 818, 80, 635, "mossy_stone_bricks")
    b.fill(818, 81, 626, 818, 81, 635, "cobblestone_wall")
    b.fill(815, 81, 626, 817, 81, 626, "cobblestone_wall")

    b.sign(791, 81, 636, ("3구역: 대시·점프 단차", "지상 기준선 vs +1/+2", "우회 계단 Z=627", ""), 8)


def build_zone4_overlap_and_pvp(b: CmdBuilder) -> None:
    # Zone 4: X 807..818, Z 644..659 (East PvP & Overlapping Attack Court)
    # E2E probe tactical 1-block plinth at (810, 81, 650) with Y=82..84 air,
    # keeping Z=648..649 and Z=651..652 flat Y=80 and (808,81,651)<->(817,81,651) open!
    b.set(810, 81, 650, "polished_deepslate")

    # Dual-overlap 3x3 inlay X=812..814, Z=650..652
    b.fill(812, 80, 650, 814, 80, 652, "red_nether_bricks")
    b.set(812, 80, 651, "cut_copper")           # Intersection dual-overlap center
    b.set(811, 80, 651, "polished_blackstone")
    b.set(813, 80, 649, "polished_blackstone")
    b.set(813, 80, 653, "polished_blackstone")

    # Start & comparison pads
    b.set(810, 80, 647, "chiseled_deepslate")   # Origin A
    b.set(810, 80, 655, "chiseled_deepslate")   # Origin B
    b.set(812, 80, 646, "polished_andesite")    # Single-Hit A-Only
    b.set(812, 80, 656, "polished_andesite")    # Single-Hit B-Only
    b.set(808, 80, 651, "polished_andesite")    # Ranged West Pair (>=8b to 817)

    # Open east escape chevron X=815..817, Z=650..652 & X=818, Z=649..653 flush
    b.fill(815, 80, 650, 818, 80, 652, "polished_andesite")
    b.set(817, 80, 651, "chiseled_deepslate")   # Escape / Ranged East Pair

    # East border X=818 (wall on Z=644..648 and Z=654..659, open escape on Z=649..653)
    b.fill(818, 80, 644, 818, 80, 648, "cobblestone")
    b.fill(818, 81, 644, 818, 81, 648, "cobblestone_wall")
    b.fill(818, 80, 654, 818, 80, 659, "cobblestone")
    b.fill(818, 81, 654, 818, 81, 659, "cobblestone_wall")
    b.fill(818, 81, 648, 818, 82, 648, "polished_deepslate")
    b.set(818, 83, 648, "lantern")
    b.fill(818, 81, 654, 818, 82, 654, "polished_deepslate")
    b.set(818, 83, 654, "lantern")

    # South wall of Zone 4 at Z=659 (open X=810..812 for Zone 5C 3rd-party lane)
    b.fill(807, 80, 659, 809, 80, 659, "cobblestone")
    b.fill(807, 81, 659, 809, 81, 659, "cobblestone_wall")
    b.fill(813, 80, 659, 817, 80, 659, "cobblestone")
    b.fill(813, 81, 659, 817, 81, 659, "cobblestone_wall")

    b.sign(808, 81, 645, ("4구역: 겹침·동부PvP", "적색=2중 겹침", "동쪽=열린 회피", ""), 12)


def build_zone5_corridors(b: CmdBuilder) -> None:
    # 5A: Controlled Golem Aggro-Entry Gate (X 805..809, Z 648..652)
    b.set(804, 80, 650, "chiseled_deepslate")  # Golem Approach
    b.set(808, 80, 650, "polished_andesite")   # East Court Entry

    # 5B: Corner Ambush Lane (X 807..818, Z 636..643)
    # North wall Z=636 with 3-wide open entrance X=808..810 for player access from Z=635
    b.set(807, 81, 636, "deepslate_bricks")
    b.fill(807, 81, 636, 807, 83, 643, "deepslate_bricks")  # West plug X=807
    b.fill(811, 81, 636, 818, 83, 636, "deepslate_bricks")  # North wall X=811..818
    b.fill(818, 81, 637, 818, 83, 643, "deepslate_bricks")  # East wall X=818
    # Blind-Corner Baffle Wall X=808..814, Z=640..641, Y=81..83 (includes (814,81,640) solid!)
    b.fill(808, 81, 640, 814, 83, 641, "deepslate_bricks")
    # South divider Z=643 X=808..814 (keeps X=815..817 open 3-wide turn into Zone 4)
    b.fill(808, 81, 643, 814, 82, 643, "deepslate_bricks")
    b.set(810, 80, 638, "chiseled_deepslate")  # Ambusher Start
    b.set(816, 80, 638, "polished_andesite")   # Corner Turn
    b.set(816, 80, 644, "polished_andesite")   # Ambush Exit into Zone 4
    b.set(812, 80, 648, "polished_andesite")   # Target Spot
    b.set(814, 84, 640, "lantern")
    b.set(818, 84, 636, "lantern")
    b.sign(811, 81, 635, ("5B: 모서리 기습로", "차폐벽 X=808..814", "동쪽 회전 진입", ""), 8)

    # 5C: 3rd-Party Join / Exit Lane (X 809..813, Z 660..672)
    b.fill(809, 80, 660, 809, 80, 672, "stone_bricks")
    b.fill(809, 81, 660, 809, 81, 661, "cobblestone_wall")
    # Open Z=662..663 at X=809 for direct walkable passage between Zone 2 and Zone 5C
    b.fill(809, 81, 664, 809, 81, 672, "cobblestone_wall")
    b.fill(813, 80, 660, 813, 80, 672, "cobblestone")
    b.fill(813, 81, 660, 813, 81, 672, "cobblestone_wall")
    b.fill(810, 80, 672, 812, 80, 672, "cobblestone")
    b.fill(810, 81, 672, 812, 81, 672, "cobblestone_wall")
    for z in (660, 662, 664, 666, 668, 670):
        b.set(811, 80, z, "polished_deepslate")
    b.set(811, 80, 670, "chiseled_deepslate")  # 3rd-Party Staging
    b.set(811, 80, 658, "cut_copper")          # Circle Join Tick
    for lx in (809, 813):
        for lz in (664, 672):
            b.fill(lx, 81, lz, lx, 82, lz, "polished_deepslate")
            b.set(lx, 83, lz, "lantern")
    b.sign(808, 81, 669, ("5C: 제3자 합류로", "서클 경계 진입/이탈", "", ""), 4)


def build_zone6_safe_waiting_observer(b: CmdBuilder) -> None:
    # Zone 6: X 776..781, Z 640..645 (preserving X 776..782, Z 646..651 untouched!)
    # Clear air above Zone 6
    b.fill(776, 81, 640, 781, 90, 645, "air")
    b.fill(776, 80, 640, 781, 80, 645, "stone_bricks")

    # Ground waiting apron Z=644..645 (directly adjacent to (777, 81, 646) waiting point)
    b.set(777, 80, 645, "chiseled_deepslate")  # Waiting apron beside (777, 81, 646)
    b.set(779, 80, 645, "polished_andesite")   # Reset Pad (779, 81, 645)

    # Stairs up at Z=644, X=778..779 -> Observer Deck X 777..781, Z 640..643 (floor Y=81, feet Y=82)
    b.set(778, 81, 644, "stone_brick_stairs[facing=north,half=bottom]")
    b.set(779, 81, 644, "stone_brick_stairs[facing=north,half=bottom]")

    b.fill(777, 81, 640, 781, 81, 643, "polished_deepslate")
    b.set(779, 81, 642, "chiseled_deepslate")  # Observer Deck Pad (779, 82, 642)

    # Safety railing on west/north edges of deck
    b.fill(776, 81, 640, 776, 81, 643, "cobblestone")
    b.fill(776, 82, 640, 776, 82, 643, "cobblestone_wall")
    b.fill(777, 81, 640, 781, 81, 640, "cobblestone")
    b.fill(777, 82, 640, 781, 82, 640, "cobblestone_wall")

    # Fixed lanterns & sign
    b.fill(776, 81, 644, 776, 82, 644, "polished_deepslate")
    b.set(776, 83, 644, "lantern")
    b.fill(776, 82, 640, 776, 83, 640, "polished_deepslate")
    b.set(776, 84, 640, "lantern")
    b.sign(780, 81, 645, ("6구역: 안전 대기·관전", "대기 (777,81,646)", "관전대 (779,82,642)", ""), 12)


def build_verify_commands() -> List[str]:
    checks: List[Tuple[str, str]] = [
        ("entry_clear_1", "if block 780 81 650 minecraft:air"),
        ("entry_clear_2", "if block 780 82 650 minecraft:air"),
        ("entry_floor", "if block 780 80 650 minecraft:packed_mud"),
        ("golem_clear_1", "if block 794 81 650 minecraft:air"),
        ("golem_clear_2", "if block 794 82 650 minecraft:air"),
        ("golem_floor", "if block 794 80 650 minecraft:polished_andesite"),
        ("wait_clear_1", "if block 777 81 646 minecraft:air"),
        ("wait_clear_2", "if block 777 82 646 minecraft:air"),
        ("observer_floor", "if block 779 81 642 minecraft:chiseled_deepslate"),
        ("los_wall_solid", "if block 789 82 657 minecraft:deepslate_bricks"),
        ("corridor_2w_wall_n", "if block 800 82 667 minecraft:deepslate_bricks"),
        ("corridor_2w_wall_s", "if block 800 82 670 minecraft:deepslate_bricks"),
        ("step_plus1", "if block 793 81 629 minecraft:chiseled_deepslate"),
        ("step_plus2", "if block 800 82 629 minecraft:chiseled_deepslate"),
        ("overlap_center", "if block 812 80 651 minecraft:cut_copper"),
        ("probe_plinth_810", "if block 810 81 650 minecraft:polished_deepslate"),
        ("probe_plinth_clear", "if block 810 82 650 minecraft:air"),
        ("probe_baffle_814", "if block 814 81 640 minecraft:deepslate_bricks"),
        ("gate_5a_clear", "if block 806 82 650 minecraft:air"),
        ("lane_5c_clear", "if block 811 81 666 minecraft:air"),
    ]
    out = [
        "scoreboard objectives add w1_training dummy",
        "scoreboard players set #pass w1_training 0",
    ]
    for label, cond in checks:
        out.append(f"execute {cond} run scoreboard players add #pass w1_training 1")
        inv = cond.replace("if ", "unless ", 1)
        out.append(f"execute {inv} run say W1_TRAINING_FAIL {label}")
    total = len(checks)
    out.append("scoreboard players get #pass w1_training")
    out.append(f"execute if score #pass w1_training matches {total} run say W1_TRAINING_VERIFY_OK {total}")
    return out


def generate_datapack(output_zip: Path) -> Dict[str, int]:
    b = CmdBuilder()
    build_terrace_and_clear(b)
    build_zone1_flat_court(b)
    build_zone2_dodge_boundaries(b)
    build_zone3_elevation_steps(b)
    build_zone4_overlap_and_pvp(b)
    build_zone5_corridors(b)
    build_zone6_safe_waiting_observer(b)

    verify_lines = build_verify_commands()
    load_lines = [f"forceload add {W1_MIN_X} {W1_MIN_Z} {W1_MAX_X} {W1_MAX_Z}"]
    unload_lines = [f"forceload remove {W1_MIN_X} {W1_MIN_Z} {W1_MAX_X} {W1_MAX_Z}"]

    functions: Dict[str, List[str]] = {
        "load": load_lines,
        "unload": unload_lines,
        "verify": verify_lines,
        "build": [],
    }
    chunk_size = 8000
    for idx in range(0, len(b.lines), chunk_size):
        part_name = f"build_part_{idx // chunk_size + 1}"
        functions[part_name] = b.lines[idx : idx + chunk_size]
        functions["build"].append(f"function {NAMESPACE}:{part_name}")
    functions["build"].append("say W1_TRAINING_BUILD_DONE")

    output_zip.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output_zip, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "pack.mcmeta",
            json.dumps(
                {
                    "pack": {
                        "pack_format": 81,
                        "description": "W1 V1 Combat Training Ground (RPG-18)",
                    }
                }
            ),
        )
        for name, cmds in functions.items():
            zf.writestr(
                f"data/{NAMESPACE}/function/{name}.mcfunction",
                "\n".join(cmds) + "\n",
            )
    return {"commands": len(b.lines), "checks": 20}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--output",
        type=Path,
        default=Path(__file__).resolve().parent / "w1_training.zip",
    )
    args = parser.parse_args()
    stats = generate_datapack(args.output)
    print(f"Generated {args.output}: {stats['commands']} build commands, {stats['checks']} verify checks")


if __name__ == "__main__":
    main()
