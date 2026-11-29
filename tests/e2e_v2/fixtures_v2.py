# -*- coding: utf-8 -*-
"""
Ephemeral %TEMP% synthetic fixture builder and negative mutation helpers for tests/e2e_v2/ (--self-test).
Generates genuine 1800x1280 terrain/hydrology/biome/kingdom arrays, 16-bit & RGB PNGs,
interactive HTML atlas, v2-locations.json, docs, .mca/.level.dat, server configs,
QA logs/screenshots, and preserved baseline mirrors.
"""

import json
import math
import shutil
import socket
import struct
import threading
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage

from conftest_v2 import (
    BASELINE_TICKET_ANCHORS,
    CANVAS_DEPTH,
    CANVAS_WIDTH,
    EXPECTED_FIXED_ROLES,
    MAPS_1ST_PASS_MANIFEST,
    OUTLINE_DEV_MANIFEST,
    SEA_LEVEL,
    TESTS_E2E_MANIFEST,
    TargetContext,
    V2_GAME_PORT,
    WORK_RPG9_QA_MANIFEST,
    file_sha256,
    load_legacy_module,
)

# Canonical 1.21.8 biome palette used in synthetic fixtures
BIOME_PALETTE: Dict[str, str] = {
    "0": "minecraft:ocean",
    "1": "minecraft:plains",
    "2": "minecraft:meadow",
    "3": "minecraft:sunflower_plains",
    "4": "minecraft:forest",
    "5": "minecraft:dark_forest",
    "6": "minecraft:mangrove_swamp",
    "7": "minecraft:pale_garden",
    "8": "minecraft:stony_peaks",
    "9": "minecraft:savanna",
    "10": "minecraft:jungle",
    "11": "minecraft:badlands",
    "12": "minecraft:frozen_peaks",
    "13": "minecraft:ice_spikes",
    "14": "minecraft:cherry_grove",
    "15": "minecraft:river",
    "16": "minecraft:deep_ocean",
    "17": "minecraft:warm_ocean",
}

TERRAIN_PALETTE: Dict[str, str] = {
    "0": "DEEP_WATER",
    "1": "GRASS",
    "2": "MEADOW_GRASS",
    "3": "SWAMP_MUD",
    "4": "ROT_MYCELIUM",
    "5": "ROCK",
    "6": "DESERT_SAND",
    "7": "RED_SAND",
    "8": "VOLCANIC_BASALT",
    "9": "SNOW_ICE",
}


def _carve_river_channel(
    H: np.ndarray,
    W: np.ndarray,
    B: np.ndarray,
    pts: List[Tuple[int, int, int]],
    half_width: int = 1,
) -> None:
    """
    Carve a strictly contained downhill river channel along polyline pts=(x, z, water_y).
    Ensures every water cell has H = water_y - 2 and adjacent non-water banks have H >= water_y + 1
    (unless already lower ocean/water).
    """
    full_pts: List[Tuple[int, int, int]] = []
    for i in range(len(pts) - 1):
        x0, z0, w0 = pts[i]
        x1, z1, w1 = pts[i + 1]
        steps = max(abs(x1 - x0), abs(z1 - z0), 1) * 2
        for s in range(steps + 1):
            t = s / steps
            px = int(round(x0 + (x1 - x0) * t))
            pz = int(round(z0 + (z1 - z0) * t))
            pw = int(round(w0 + (w1 - w0) * t))
            full_pts.append((px, pz, pw))

    river_cells: Dict[Tuple[int, int], int] = {}
    for px, pz, pw in full_pts:
        for dz in range(-half_width, half_width + 1):
            for dx in range(-half_width, half_width + 1):
                xx, zz = px + dx, pz + dz
                if 0 <= xx < CANVAS_WIDTH and 0 <= zz < CANVAS_DEPTH:
                    # Keep highest valid river water or step smoothly
                    if (zz, xx) not in river_cells:
                        river_cells[(zz, xx)] = pw

    for (zz, xx), pw in river_cells.items():
        if pw > SEA_LEVEL:
            if W[zz, xx] > H[zz, xx] and W[zz, xx] >= pw:
                continue
            W[zz, xx] = pw
            H[zz, xx] = max(SEA_LEVEL - 2, pw - 2)
            B[zz, xx] = 15  # river

    # Raise immediate dry banks around inland river cells so W[z,x] <= H_neighbor everywhere
    for (zz, xx), pw in river_cells.items():
        if pw <= SEA_LEVEL:
            continue
        for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
            nz, nx = zz + dz, xx + dx
            if 0 <= nx < CANVAS_WIDTH and 0 <= nz < CANVAS_DEPTH:
                if W[nz, nx] <= H[nz, nx]:  # dry neighbor
                    if H[nz, nx] < pw:
                        H[nz, nx] = pw + 1


def _carve_lake(
    H: np.ndarray,
    W: np.ndarray,
    B: np.ndarray,
    cx: int,
    cz: int,
    rx: int,
    rz: int,
    water_y: int,
) -> None:
    """Carve a flat-surfaced inland lake with raised containment rim."""
    z1, z2 = max(1, cz - rz - 3), min(CANVAS_DEPTH - 1, cz + rz + 4)
    x1, x2 = max(1, cx - rx - 3), min(CANVAS_WIDTH - 1, cx + rx + 4)
    zz, xx = np.mgrid[z1:z2, x1:x2]
    d = ((xx - cx) / max(1, rx)) ** 2 + ((zz - cz) / max(1, rz)) ** 2
    inside = d <= 1.0
    rim = (d > 1.0) & (d <= 1.45)
    H_sub = H[z1:z2, x1:x2]
    W_sub = W[z1:z2, x1:x2]
    B_sub = B[z1:z2, x1:x2]
    H_sub[rim] = np.maximum(H_sub[rim], water_y + 2)
    H_sub[inside] = water_y - 3
    W_sub[inside] = water_y
    B_sub[inside] = 15


def build_synthetic_terrain_and_locations() -> Tuple[dict, dict]:
    """Generate genuine 1800x1280 synthetic arrays and matching v2-locations.json."""
    zz, xx = np.mgrid[0:CANVAS_DEPTH, 0:CANVAS_WIDTH]
    H = np.full((CANVAS_DEPTH, CANVAS_WIDTH), 38, dtype=np.int16)
    W = np.full((CANVAS_DEPTH, CANVAS_WIDTH), SEA_LEVEL, dtype=np.int16)
    B = np.full((CANVAS_DEPTH, CANVAS_WIDTH), 16, dtype=np.int16)  # deep_ocean
    T = np.zeros((CANVAS_DEPTH, CANVAS_WIDTH), dtype=np.uint8)
    F = np.zeros((CANVAS_DEPTH, CANVAS_WIDTH), dtype=np.uint8)
    K = np.zeros((CANVAS_DEPTH, CANVAS_WIDTH), dtype=np.int8)
    R = np.zeros((CANVAS_DEPTH, CANVAS_WIDTH), dtype=np.int16)

    # 1. Ocean bathymetry: trenches (H=14) & mid-ocean reef shoals (H=57)
    trench_mask = (xx >= 1155) & (xx <= 1215) & (zz >= 320) & (zz <= 1120)
    H[trench_mask] = 14
    reef_mask = (
        ((xx - 1245) ** 2 + (zz - 520) ** 2 <= 18 ** 2)
        | ((xx - 1235) ** 2 + (zz - 860) ** 2 <= 20 ** 2)
    )
    H[reef_mask] = 57
    B[reef_mask] = 17  # warm_ocean

    # 2. SOLARIS (cx=590, cz=710, E-W span ~1040 px)
    dx_s = (xx - 590.0) / 515.0
    dz_s = (zz - 710.0) / 315.0
    r_s = np.hypot(dx_s, dz_s)
    ang_s = np.arctan2(dz_s, dx_s)
    warp_s = (
        0.13 * np.cos(3 * ang_s + 0.4)
        + 0.08 * np.sin(7 * ang_s - 0.8)
        + 0.06 * np.cos(13 * ang_s + 1.1)
        + 0.05 * np.sin(29 * ang_s + 0.2)
        + 0.04 * np.cos(59 * ang_s - 0.5)
        + 0.04 * np.sin(107 * ang_s + 1.4)
        + 0.035 * np.cos(xx * 0.19) * np.sin(zz * 0.19)
        + 0.025 * np.sin(xx * 0.41 + zz * 0.37)
    )
    # Carve a deep southern fjord / inland sea bay around (520, 930)
    inland_bay = (((xx - 515.0) / 60.0) ** 2 + ((zz - 920.0) / 95.0) ** 2) < 1.0
    sol_raw = ((r_s + warp_s) < 1.0) & (~inland_bay) & (xx >= 60) & (xx <= 1120) & (zz >= 360) & (zz <= 1080)
    # Keep only the main connected component as sol_mask so tiny detached islets don't pollute kingdom_grid
    sol_lab, _ = ndimage.label(sol_raw)
    sol_cnt = np.bincount(sol_lab.ravel())
    sol_cnt[0] = 0
    sol_mask = sol_lab == int(np.argmax(sol_cnt))

    sol_base_h = (
        72.0
        + 18.0 * np.sin(xx * 0.012) * np.cos(zz * 0.015)
        + 10.0 * np.cos(xx * 0.031 + zz * 0.021)
    )
    # Two tectonic mountain ranges (acting as kingdom barriers & high peaks)
    # Ridge 1: diagonal N-S spine near x ~ 420
    ridge1 = 118.0 * np.exp(-((xx - (420.0 + 35.0 * np.sin(zz * 0.012))) ** 2) / (2 * 24.0 ** 2)) * (
        (zz >= 430) & (zz <= 970)
    )
    # Ridge 2: E-W spine near z ~ 680 across x in [450, 960]
    ridge2 = 105.0 * np.exp(-((zz - (690.0 + 25.0 * np.cos(xx * 0.014))) ** 2) / (2 * 22.0 ** 2)) * (
        (xx >= 450) & (xx <= 980)
    )
    sol_h = np.rint(sol_base_h + ridge1 + ridge2).astype(np.int16)
    H[sol_mask] = np.clip(sol_h[sol_mask], 64, 215)
    B[sol_mask] = 1  # plains
    T[sol_mask] = 1
    B[sol_mask & (H >= 135)] = 8  # stony_peaks
    T[sol_mask & (H >= 135)] = 5

    # Carve a dramatic fault canyon in Solaris around x=750..890, z=560
    canyon = sol_mask & (np.abs(zz - (560 + 18 * np.sin(xx * 0.04))) <= 6) & (xx >= 710) & (xx <= 910)
    H[canyon] = np.maximum(65, H[canyon] - 32)

    # 3. Coastal minor islets (30 islands around Solaris & ocean)
    islet_centers = [
        (45 + i * 32, 375 + (i % 5) * 18) for i in range(12)
    ] + [
        (1150 + (i % 3) * 18, 430 + i * 38) for i in range(10)
    ] + [
        (150 + i * 48, 1085 + (i % 3) * 20) for i in range(10)
    ]
    for ix, iz in islet_centers:
        m = ((xx - ix) ** 2 + (zz - iz) ** 2) <= 5 ** 2
        m &= (H <= SEA_LEVEL)
        H[m] = 66
        B[m] = 4
        T[m] = 1

    # 4. SOLARIS 5 WILDS (region_grid IDs 10..14)
    # Great Marsh (ID 10): SW low wet basin (245, 860) with connected winding channels
    gm_mask = sol_mask & (((xx - 245) ** 2 + (zz - 860) ** 2) <= 28 ** 2)
    R[gm_mask] = 10
    H[gm_mask] = 67
    B[gm_mask] = 6  # mangrove_swamp
    T[gm_mask] = 3
    gm_wet = gm_mask & ((np.abs(zz - (860 + 8 * np.sin(xx * 0.14))) <= 1.5) | (np.abs(xx - (245 + 8 * np.cos(zz * 0.14))) <= 1.5))
    H[gm_wet] = 63
    W[gm_wet] = 65

    # Rot Marsh (ID 11): SE low wet basin (920, 880) with connected channels
    rm_mask = sol_mask & (((xx - 920) ** 2 + (zz - 880) ** 2) <= 26 ** 2)
    R[rm_mask] = 11
    H[rm_mask] = 68
    B[rm_mask] = 7  # pale_garden
    T[rm_mask] = 4  # ROT_MYCELIUM
    rm_wet = rm_mask & ((np.abs(zz - (880 + 7 * np.cos(xx * 0.15))) <= 1.5) | (np.abs(xx - (920 + 7 * np.sin(zz * 0.15))) <= 1.5))
    H[rm_wet] = 64
    W[rm_wet] = 66

    # Mountains of Thunder (ID 12): (430, 560) jagged spires
    tm_mask = sol_mask & (((xx - 430) ** 2 + (zz - 560) ** 2) <= 30 ** 2)
    R[tm_mask] = 12
    H[tm_mask] = np.clip(
        130 + 65 * np.abs(np.sin(xx * 0.28) * np.cos(zz * 0.28)),
        115,
        210,
    ).astype(np.int16)[tm_mask]
    B[tm_mask] = 8
    T[tm_mask] = 5

    # Undead Plains (ID 13): (740, 870) flat steppe + sinkholes
    up_mask = sol_mask & (((xx - 740) ** 2 + (zz - 870) ** 2) <= 34 ** 2)
    R[up_mask] = 13
    H[up_mask] = 82
    for sx, sz in ((725, 860), (745, 875), (758, 862), (732, 886), (750, 888)):
        pit = up_mask & (((xx - sx) ** 2 + (zz - sz) ** 2) <= 3 ** 2)
        H[pit] = 72
    B[up_mask] = 9  # savanna
    T[up_mask] = 6

    # 5. HYDROLOGY: 4 highland lakes + 5 connected downhill rivers with tributaries
    lakes = [
        (360, 520, 8, 7, 108),
        (610, 500, 9, 7, 102),
        (820, 480, 8, 8, 96),
        (650, 740, 9, 8, 92),
    ]
    for lx, lz, rx, rz, wy in lakes:
        _carve_lake(H, W, B, lx, lz, rx, rz, wy)

    rivers = [
        # River 1 (NW to West coast at x~59, z~620)
        [(360, 520, 108), (380, 560, 96), (340, 605, 86), (260, 620, 78), (160, 620, 70), (80, 620, 64), (45, 620, 62)],
        # Tributary 1b joining River 1 at (340, 605)
        [(395, 605, 94), (340, 605, 86)],
        # River 2 (North-Central lake to North coast x~620, z~424)
        [(610, 500, 102), (615, 470, 86), (620, 440, 70), (620, 426, 63), (620, 418, 62)],
        # Tributary 2b joining River 2 at (615, 470)
        [(565, 480, 94), (615, 470, 86)],
        # River 3 (NE lake to East coast x~1000, z~600)
        [(820, 480, 96), (850, 520, 86), (860, 580, 76), (920, 600, 68), (970, 600, 64), (1010, 600, 62)],
        # Tributary 3b joining River 3 at (850, 520)
        [(885, 465, 92), (850, 520, 86)],
        # River 4 (Central lake south to inland bay at (515, 840))
        [(650, 740, 92), (590, 790, 78), (535, 830, 65), (515, 845, 62)],
        # Tributary 4b joining River 4 at (590, 790)
        [(635, 815, 84), (590, 790, 78)],
        # River 5 (South-East river draining to SE coast)
        [(780, 760, 88), (835, 820, 76), (890, 930, 66), (920, 985, 62)],
        # Tributary 5b joining River 5 at (835, 820)
        [(870, 795, 82), (835, 820, 76)],
    ]
    for rpts in rivers:
        _carve_river_channel(H, W, B, rpts, half_width=1)

    # Ensure coastal deltas/floodplains around river mouths (H in [63, 66])
    for mx, mz in ((75, 620), (620, 435), (970, 600), (535, 830), (905, 965)):
        dpatch = sol_mask & (((xx - mx) ** 2 + (zz - mz) ** 2) <= 10 ** 2) & (W <= H)
        H[dpatch] = 65

    # Re-apply non-flooded containment on wilds if needed
    # 6. SOLARIS 6 ORIGINAL NATURAL WONDERS (with real geology)
    wonder_specs = [
        ("wonder-vitrified-rift", "유리화 대균열", 530, 590, "rift"),
        ("wonder-crystal-cascade", "수정 폭포 분지", 650, 640, "cascade"),
        ("wonder-primordial-tree", "태고 거목 심림", 320, 720, "forest"),
        ("wonder-salt-lake", "백색 염호·침몰 유적", 825, 690, "saltlake"),
        ("wonder-basalt-organ", "공명 현무암주", 970, 650, "basalt"),
        ("wonder-geyser-basin", "온천 간헐천 분지", 440, 800, "geyser"),
    ]
    for idx_w, (wid, wname, wx, wz, wkind) in enumerate(wonder_specs, 1):
        wmask = ((xx - wx) ** 2 + (zz - wz) ** 2) <= 14 ** 2
        R[wmask] = 20 + idx_w
        if wkind == "rift":
            H[wmask] = 95
            inner = ((xx - wx) ** 2 + (zz - wz) ** 2) <= 5 ** 2
            H[inner] = 67
        elif wkind == "cascade":
            H[wmask] = 90
            _carve_lake(H, W, B, wx, wz, 5, 5, 86)
        elif wkind == "forest":
            H[wmask] = 82
            B[wmask] = 5  # dark_forest
        elif wkind == "saltlake":
            H[wmask] = 74
            _carve_lake(H, W, B, wx, wz, 6, 5, 72)
        elif wkind == "basalt":
            H[wmask] = np.clip(90 + 28 * np.sin(xx * 0.5) * np.cos(zz * 0.5), 75, 130).astype(np.int16)[wmask]
        elif wkind == "geyser":
            H[wmask] = 86
            _carve_lake(H, W, B, wx, wz, 4, 4, 83)

    # 7. KINGDOM GRID (K01..K07) aligned to Solaris ridges & rivers (zero STEP=6)
    k_seeds = {
        1: (220, 660),   # K01 West Coastal
        2: (540, 560),   # K02 Central Crown
        3: (380, 840),   # K03 South-West Theocracy
        4: (580, 770),   # K04 Central-South Adventurers
        5: (850, 790),   # K05 East-South Merchant League
        6: (780, 520),   # K06 North-East Mages
        7: (960, 620),   # K07 Far-East Demihuman Coalition
    }
    best_d = np.full((CANVAS_DEPTH, CANVAS_WIDTH), 1e12, dtype=np.float64)
    barrier_bias = 18.0 * np.sin(xx * 0.017) + 18.0 * np.cos(zz * 0.019)
    for kid, (kx, kz) in k_seeds.items():
        dist = np.hypot(xx - kx, zz - kz) + barrier_bias * (0.2 if kid % 2 == 0 else -0.2)
        closer = sol_mask & (dist < best_d)
        K[closer] = kid
        best_d[closer] = dist[closer]
    # Enforce K exclusively on actual connected Solaris land (H > SEA_LEVEL)
    K[H <= SEA_LEVEL] = 0
    # Elevate natural mountain/ridge barriers along inter-kingdom borders (excluding wet river cells)
    k_border = np.zeros(K.shape, dtype=bool)
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        kn = np.roll(np.roll(K, -dz, axis=0), -dx, axis=1)
        k_border |= (K > 0) & (kn > 0) & (kn != K)
    border_band = ndimage.binary_dilation(k_border, iterations=3) & sol_mask & (W <= H)
    # Only raise non-wild/non-wonder dry border cells to form realistic watershed ridges
    ridge_raise = border_band & (R == 0)
    H[ridge_raise] = np.maximum(H[ridge_raise], 122)

    # 8. CAELUM (x ~ 1325..1710, z ~ 270..1180, gap to Solaris ~ 205 px -> adjust to ~188 px!)
    # Shift Caelum west edge to ~1305 so min gap to Solaris (~1118) is ~187 px (in [155, 235])
    dx_c = (xx - 1505.0) / 198.0
    dz_c = (zz - 730.0) / 455.0
    r_c = np.hypot(dx_c, dz_c)
    ang_c = np.arctan2(dz_c, dx_c)
    warp_c = 0.12 * np.sin(5 * ang_c) + 0.06 * np.cos(11 * ang_c)
    cae_mask = ((r_c + warp_c) < 1.0) & (xx >= 1300) & (xx <= 1740) & (zz >= 260) & (zz <= 1200)
    H[cae_mask] = np.clip(
        88 + 24 * np.sin(xx * 0.03) * np.cos(zz * 0.025), 68, 130
    ).astype(np.int16)[cae_mask]
    T[cae_mask] = 1

    # Caelum 4 N-S latitudinal zones
    _, cae_zs, _ = np.where(cae_mask)[0], np.where(cae_mask)[0], None
    cz_min, cz_max = int(cae_zs.min()), int(cae_zs.max())
    cspan = cz_max - cz_min
    B[cae_mask & (zz < cz_min + 0.25 * cspan)] = 10  # jungle (north tropical/volcanic)
    B[cae_mask & (zz >= cz_min + 0.25 * cspan) & (zz < cz_min + 0.50 * cspan)] = 11  # badlands
    B[cae_mask & (zz >= cz_min + 0.50 * cspan) & (zz < cz_min + 0.75 * cspan)] = 8  # stony_peaks / canyon
    south_cae = cae_mask & (zz >= cz_min + 0.75 * cspan)
    B[south_cae] = 12  # frozen_peaks
    T[south_cae] = 9
    F[south_cae] = 1

    # Caelum Caldera Inland Sea around (1505, 560) with high volcanic rim
    cal_x, cal_z = 1505, 560
    d_cal = np.hypot((xx - cal_x) / 14.0, (zz - cal_z) / 14.0)
    cal_rim = cae_mask & (d_cal >= 1.0) & (d_cal <= 1.75)
    cal_sea = cae_mask & (d_cal < 1.0)
    H[cal_rim] = 128
    H[cal_sea] = 60
    W[cal_sea] = 74
    B[cal_sea] = 15

    # Caelum Grand Canyon / stratified plateau relief around z=780..940
    cae_canyon = cae_mask & (zz >= 770) & (zz <= 940)
    H[cae_canyon] = np.clip(
        96 + 38 * np.sin(zz * 0.19) + 12 * np.cos(xx * 0.14), 68, 165
    ).astype(np.int16)[cae_canyon]

    # Caelum southern archipelago (10 islands around z=1160..1240)
    for idx_i in range(10):
        ix = 1360 + idx_i * 34
        iz = 1175 + (idx_i % 3) * 24
        im = ((xx - ix) ** 2 + (zz - iz) ** 2) <= 5 ** 2
        im &= ~cae_mask
        H[im] = 72
        B[im] = 13  # ice_spikes
        F[im] = 1

    # 9. ASHVEIL (cx=880, cz=130, rx=320, rz=105 -> ~105k cols, >=90 px north of Solaris)
    dx_a = (xx - 880.0) / 315.0
    dz_a = (zz - 135.0) / 106.0
    r_a = np.hypot(dx_a, dz_a)
    ang_a = np.arctan2(dz_a, dx_a)
    ash_mask = (r_a + 0.04 * np.cos(6 * ang_a) < 1.0) & (zz >= 15) & (zz <= 255)
    # Coastal sheer cliffs (Y >= 88) + serene rolling interior + subtle concentric/grid testbed relief
    dist_ash = ndimage.distance_transform_edt(ash_mask)
    r_px_a = np.hypot(xx - 880.0, zz - 135.0)
    # Subtle concentric rings + faint orthogonal grid (~2.2 amplitude -> std ~1.55, p95 <= 4.0)
    geom_trace = 1.8 * np.cos(r_px_a * (2.0 * math.pi / 28.0)) + 0.9 * np.cos(xx * 0.22) * np.cos(zz * 0.22)
    ash_h = np.rint(92.0 + 3.0 * np.sin(xx * 0.008) + geom_trace).astype(np.int16)
    # Raise coastal perimeter sharply to cliff heights
    H[ash_mask] = np.clip(ash_h[ash_mask], 85, 108)
    B[ash_mask] = 1  # plains
    B[ash_mask & (dist_ash > 14)] = 2  # meadow
    T[ash_mask] = 2
    F[ash_mask] = 0  # strictly zero frost in Ashveil

    # Ashveil 2 flat mirror lakes
    _carve_lake(H, W, B, 760, 135, 7, 7, 86)
    _carve_lake(H, W, B, 1000, 135, 7, 7, 86)

    # Ocean hazard region_grid IDs
    R[(xx >= 1140) & (xx <= 1290) & (zz >= 380) & (zz <= 520) & (H <= SEA_LEVEL)] = 50  # storm belt
    R[reef_mask] = 51  # reef archipelago
    R[(xx >= 1150) & (xx <= 1280) & (zz >= 640) & (zz <= 780) & (H <= SEA_LEVEL)] = 52  # ocean current

    # 10. Build v2-locations.json with flattened pads for settlements & dungeons
    locations: List[dict] = []

    def _flatten_pad_and_add(
        lid: str,
        name: str,
        ltype: str,
        x: int,
        z: int,
        teleport: bool = True,
        **extra,
    ) -> dict:
        if teleport and H[z, x] > SEA_LEVEL:
            # Make a gentle 5x5 footing pad around settlement/site if needed
            target_h = int(np.clip(H[z, x], 65, 145)) if ltype in {"capital", "metropolis", "city", "village"} else int(H[z, x])
            if ltype in {"capital", "metropolis", "city", "village"} or lid == "wild-entertainment-district":
                for dz in range(-2, 3):
                    for dx in range(-2, 3):
                        if 0 <= x + dx < CANVAS_WIDTH and 0 <= z + dz < CANVAS_DEPTH:
                            if W[z + dz, x + dx] <= H[z + dz, x + dx]:
                                H[z + dz, x + dx] = target_h
            y = int(H[z, x]) + 1
        else:
            y = int(max(SEA_LEVEL + 1, H[z, x] + 1))
        entry = {"id": lid, "name": name, "type": ltype, "x": int(x), "y": y, "z": int(z), "teleport": teleport}
        entry.update(extra)
        locations.append(entry)
        return entry

    # Settlements: 7 kingdoms x 6 = 42 sites (using each kingdom's land mask)
    planned_routes: List[List[str]] = []
    settle_coords: List[Tuple[int, int]] = []
    cap_ids: List[str] = []

    near_inland_water = ndimage.binary_dilation((W > H) & (W > SEA_LEVEL), iterations=4)
    for kid in range(1, 8):
        kmask = (K == kid) & (H > SEA_LEVEL) & (W <= H) & (H <= 135) & (~near_inland_water)
        ys_k, xs_k = np.where(kmask)
        # Pick 6 well-separated interior points inside kingdom kid
        step = max(1, len(xs_k) // 12)
        picks: List[Tuple[int, int]] = []
        for idx_p in range(0, len(xs_k), step):
            px, pz = int(xs_k[idx_p]), int(ys_k[idx_p])
            if int(K[max(0, pz - 3) : pz + 4, max(0, px - 3) : px + 4].min()) == kid:
                if all(math.hypot(px - qx, pz - qz) >= 22.0 for qx, qz in picks):
                    picks.append((px, pz))
            if len(picks) == 6:
                break
        # Fallback if tight
        while len(picks) < 6:
            idx_p = (len(picks) * 97) % len(xs_k)
            picks.append((int(xs_k[idx_p]), int(ys_k[idx_p])))

        types_6 = ["capital", "metropolis", "city", "village", "village", "village"]
        names_6 = ["수도", "대도시", "도시", "마을1", "마을2", "마을3"]
        k_cap = f"k0{kid}-capital-1"
        cap_ids.append(k_cap)
        for ti, (st_type, st_label) in enumerate(zip(types_6, names_6)):
            px, pz = picks[ti]
            sid = f"k0{kid}-{st_type}-{1 if ti < 3 else ti - 2}"
            _flatten_pad_and_add(
                sid, f"K0{kid} {st_label}", st_type, px, pz, teleport=True, kingdom=f"K0{kid}"
            )
            settle_coords.append((px, pz))
            if ti > 0:
                planned_routes.append([k_cap, sid])

    for i in range(len(cap_ids) - 1):
        planned_routes.append([cap_ids[i], cap_ids[i + 1]])

    # 4 Border Chokepoints near kingdom borders
    border_mask = np.zeros(K.shape, dtype=bool)
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        kn = np.roll(np.roll(K, -dz, axis=0), -dx, axis=1)
        border_mask |= (K > 0) & (kn > 0) & (kn != K)
    by_pts, bx_pts = np.where(border_mask & (H > SEA_LEVEL) & (W <= H))
    for ci in range(4):
        idx_b = (ci * max(1, len(bx_pts) // 5)) % len(bx_pts)
        _flatten_pad_and_add(
            f"chokepoint-{ci+1}",
            f"전략 관문 {ci+1}",
            "chokepoint",
            int(bx_pts[idx_b]),
            int(by_pts[idx_b]),
            teleport=True,
        )

    # 5 Solaris Wilds (pick guaranteed dry land coords inside each wild)
    gm_dry_z, gm_dry_x = np.where(gm_mask & (W <= H))
    rm_dry_z, rm_dry_x = np.where(rm_mask & (W <= H))
    _flatten_pad_and_add("wild-great-marsh", "거대 늪지대", "hazard", int(gm_dry_x[len(gm_dry_x) // 2]), int(gm_dry_z[len(gm_dry_z) // 2]), teleport=True)
    _flatten_pad_and_add("wild-rot-marsh", "부패 늪지대", "hazard", int(rm_dry_x[len(rm_dry_x) // 2]), int(rm_dry_z[len(rm_dry_z) // 2]), teleport=True)
    _flatten_pad_and_add("wild-thunder-mountains", "천둥의 산", "hazard", 430, 560, teleport=True)
    _flatten_pad_and_add("wild-undead-plains", "언데드 평야", "hazard", 740, 870, teleport=True)
    k05_cap = next(l for l in locations if l["id"] == "k05-capital-1")
    _flatten_pad_and_add(
        "wild-entertainment-district",
        "유흥의 도시(등잔가)",
        "hazard",
        min(CANVAS_WIDTH - 10, int(k05_cap["x"]) + 12),
        int(k05_cap["z"]),
        teleport=True,
        kingdom="K05",
    )

    # 6 Original Solaris Wonders
    for wid, wname, wx, wz, _ in wonder_specs:
        # Pick dry point adjacent to lake wonders or center
        px, pz = wx, wz
        if W[pz, px] > H[pz, px]:
            px = wx + 8
        _flatten_pad_and_add(wid, wname, "wonder", px, pz, teleport=True, category="wonder", continent="solaris")

    # 55 Dungeons (OVERRANK 1..F 10) separated from settlements per TIER_MIN_DIST
    rank_counts = [
        ("OVERRANK", 1), ("SSS", 2), ("SS", 3), ("S", 4), ("A", 5),
        ("B", 6), ("C", 7), ("D", 8), ("E", 9), ("F", 10),
    ]
    tier_min_dist = {
        "OVERRANK": 110.0,
        "SSS": 85.0,
        "SS": 65.0,
        "S": 50.0,
        "A": 36.0,
        "B": 28.0,
        "C": 22.0,
        "D": 16.0,
        "E": 12.0,
        "F": 8.0,
    }
    # Precompute distance from settlements
    s_grid = np.zeros(H.shape, dtype=bool)
    for sx, sz in settle_coords:
        s_grid[sz, sx] = True
    dist_settle = ndimage.distance_transform_edt(~s_grid)

    not_hamlet_box = ~((xx >= 605) & (xx <= 670) & (zz >= 605) & (zz <= 655))
    base_dun_mask = sol_mask & (W <= H) & (H > SEA_LEVEL) & not_hamlet_box
    pb_coords = [
        (int(l["x"]), int(l["z"]))
        for l in locations
        if l.get("type") in {"port", "border", "chokepoint", "pass"}
    ]
    placed_dungeons: List[Tuple[int, int]] = []

    def _pick_spaced(cands_x: np.ndarray, cands_y: np.ndarray, start_idx: int) -> Tuple[int, int, int]:
        n = len(cands_x)
        stride = max(1, n // 400)
        for step_off in range(n):
            idx = (start_idx + step_off * stride) % n
            px, pz = int(cands_x[idx]), int(cands_y[idx])
            if (
                all(math.hypot(px - qx, pz - qz) >= 17.0 for qx, qz in placed_dungeons)
                and all(math.hypot(px - bx, pz - bz) >= 18.5 for bx, bz in pb_coords)
            ):
                return px, pz, (idx + stride) % n
        # Fallback fine scan
        for idx in range(n):
            px, pz = int(cands_x[idx]), int(cands_y[idx])
            if (
                all(math.hypot(px - qx, pz - qz) >= 16.5 for qx, qz in placed_dungeons)
                and all(math.hypot(px - bx, pz - bz) >= 18.5 for bx, bz in pb_coords)
            ):
                return px, pz, (idx + 1) % n
        return int(cands_x[start_idx % n]), int(cands_y[start_idx % n]), (start_idx + 1) % n

    tier_cands = {}
    tier_idx = {}
    for rank, _ in rank_counts:
        req = tier_min_dist[rank]
        cy, cx = np.where(base_dun_mask & (dist_settle >= req + 1.0))
        if len(cx) == 0:
            cy, cx = np.where(base_dun_mask & (dist_settle >= req))
        tier_cands[rank] = (cx, cy)
        tier_idx[rank] = 0

    for rank, cnt in rank_counts:
        cx_arr, cy_arr = tier_cands[rank]
        for i in range(1, cnt + 1):
            did = f"d-{rank.lower()}-{i:02d}"
            dx, dz, tier_idx[rank] = _pick_spaced(cx_arr, cy_arr, tier_idx[rank])
            placed_dungeons.append((dx, dz))
            _flatten_pad_and_add(did, f"{rank} 던전 {i}", "dungeon", dx, dz, teleport=True, rank=rank)

    # Caelum story sites (all on dry Caelum land, pairwise >= 40 px)
    _flatten_pad_and_add("caelum-landfall", "카엘룸 상륙지", "landmark", 1430, 420, teleport=True, continent="caelum")
    _flatten_pad_and_add("caelum-death-counter", "사망 카운터 성소", "landmark", 1520, 650, teleport=True, continent="caelum")
    _flatten_pad_and_add("caelum-anchor", "고대 차원 닻 유적", "landmark", 1480, 740, teleport=True, continent="caelum")
    _flatten_pad_and_add("caelum-angel-sanctuary-1", "천사 성소 1", "landmark", 1470, 480, teleport=True, continent="caelum")
    _flatten_pad_and_add("caelum-angel-sanctuary-2", "천사 성소 2", "landmark", 1545, 860, teleport=True, continent="caelum")
    _flatten_pad_and_add("caelum-angel-sanctuary-3", "천사 성소 3", "landmark", 1490, 1020, teleport=True, continent="caelum")

    # Ashveil site (dry plain)
    _flatten_pad_and_add("ashveil-plain", "애쉬벨 초록 평원", "landmark", 880, 135, teleport=True, continent="ashveil")

    # Open ocean hazards (teleport=False)
    _flatten_pad_and_add("ocean-storm-belt", "원양 폭풍 해역", "hazard", 1215, 450, teleport=False)
    _flatten_pad_and_add("ocean-reef-archipelago", "암초 군도", "hazard", 1245, 520, teleport=False)
    _flatten_pad_and_add("ocean-current", "대륙간 해류", "hazard", 1215, 710, teleport=False)

    # Ensure kingdom_grid is strictly confined to final connected Solaris landmass
    flab, _ = ndimage.label(H > SEA_LEVEL)
    fcnt = np.bincount(flab.ravel())
    fcnt[0] = 0
    final_sol_mask = flab == int(np.argmax(fcnt))
    K[~final_sol_mask] = 0

    # Final water-bank containment pass: ensure no water pixel borders a lower dry neighbor
    water_mask = W > H
    dry_mask = ~water_mask
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        w_src = np.roll(W, dz, axis=0)
        w_src = np.roll(w_src, dx, axis=1)
        wm_src = np.roll(water_mask, dz, axis=0)
        wm_src = np.roll(wm_src, dx, axis=1)
        leak = dry_mask & wm_src & (H < w_src)
        H[leak] = w_src[leak]

    arrays = {
        "height_y": H,
        "water_y": W,
        "biome_id": B,
        "terrain_id": T,
        "frost_mask": F,
        "kingdom_grid": K,
        "region_grid": R,
        "biome_palette": BIOME_PALETTE,
        "terrain_palette": TERRAIN_PALETTE,
    }
    locations_doc = {
        "world": "world_three_continents_v2",
        "scale": "1:32",
        "width": CANVAS_WIDTH,
        "depth": CANVAS_DEPTH,
        "pixels_to_blocks": 1,
        "map_origin": {"x": 0, "z": 0},
        "axis": {"right": "positive_x", "down": "positive_z"},
        "planned_routes": planned_routes,
        "locations": locations,
    }
    return arrays, locations_doc


def render_hillshaded_terrain_png(arrays: dict) -> Image.Image:
    """Render realistic hillshaded RGB PNG from height_y, water_y, biome_id, frost_mask."""
    H = arrays["height_y"].astype(np.float32)
    W = arrays["water_y"].astype(np.float32)
    B = arrays["biome_id"]
    F = arrays["frost_mask"]

    # Hillshade from NW sun
    gy, gx = np.gradient(H)
    shade = np.clip(0.85 - gx * 0.045 - gy * 0.045, 0.45, 1.35)

    rgb = np.zeros((CANVAS_DEPTH, CANVAS_WIDTH, 3), dtype=np.float32)
    ocean = (W == SEA_LEVEL) & (H <= SEA_LEVEL)
    inland_w = (W > H) & (W > SEA_LEVEL)
    dry = ~(ocean | inland_w)

    # Ocean depth gradient (strong blue dominance)
    depth_t = np.clip((SEA_LEVEL - H) / 48.0, 0.0, 1.0)
    rgb[ocean, 0] = 18.0 + 40.0 * (1.0 - depth_t[ocean])
    rgb[ocean, 1] = 65.0 + 65.0 * (1.0 - depth_t[ocean])
    rgb[ocean, 2] = 135.0 + 75.0 * (1.0 - depth_t[ocean])

    # Inland rivers/lakes
    rgb[inland_w, 0] = 45.0
    rgb[inland_w, 1] = 135.0
    rgb[inland_w, 2] = 205.0

    # Land base colors by biome/elevation
    rgb[dry, 0] = 88.0 + (H[dry] - 62.0) * 0.45
    rgb[dry, 1] = 148.0 + (H[dry] - 62.0) * 0.25
    rgb[dry, 2] = 74.0 + (H[dry] - 62.0) * 0.20

    # Marsh & dark forest & badlands & ice accents
    rgb[dry & (B == 6)] = [58.0, 108.0, 72.0]
    rgb[dry & (B == 7)] = [108.0, 96.0, 118.0]
    rgb[dry & (B == 8)] = [132.0, 134.0, 138.0]
    rgb[dry & (B == 10)] = [42.0, 135.0, 52.0]
    rgb[dry & (B == 11)] = [178.0, 110.0, 68.0]
    rgb[dry & (B == 2)] = [72.0, 168.0, 78.0]  # Ashveil emerald meadow
    rgb[dry & (F == 1)] = [225.0, 238.0, 248.0]

    # Apply hillshade & continuous terrain micro-variation for rich palette (> 2,000 colors)
    zz_i, xx_i = np.mgrid[0:CANVAS_DEPTH, 0:CANVAS_WIDTH]
    micro = (3.5 * np.sin(xx_i * 0.13) + 3.5 * np.cos(zz_i * 0.17)).astype(np.float32)
    rgb *= shade[:, :, None]
    rgb += micro[:, :, None]
    out = np.clip(rgb, 0, 255).astype(np.uint8)
    return Image.fromarray(out, mode="RGB")


def write_synthetic_docs(root: Path, locations_doc: dict) -> None:
    """Write F1, F2, F3, F13 positive synthetic documents."""
    docs = root / "docs"
    docs.mkdir(parents=True, exist_ok=True)

    master_md = """# 3대륙·비경 마스터 설계서 (V2)

## 1. 세계 개요와 1:32 규격
- 대륙 구성: 중앙대륙 **솔라리스(Solaris)**, 동쪽 두 번째 대륙 **카엘룸(Caelum)**, 북쪽 멸망 대륙 **애쉬벨(Ashveil)**.
- 캔버스 규격: 1,800 × 1,280 (축척 1:32, 개념 크기 57,600 × 40,960, 좌표 범위 `X in [0, 1800)`, `Z in [0, 1280)`, `Y in [-64, 319]`, 해수면 `SEA=62`).
- 솔라리스 동서 횡단 목표는 약 35,000~36,000블록이며, 대륙 간 원양 바다는 약 6,000블록 폭으로 폭풍 해역·암초 군도·해류가 특수 이동 수단의 당위성을 제공합니다.

## 2. 7왕국 및 자연 장벽 국경
| ID | 왕국 역할 | 계승 세력 명칭 | 자연 장벽 |
|---|---|---|---|
| K01 | 해안 왕국 | 염등 해안 연맹 | 서해 만곡과 해안 산맥 |
| K02 | 중앙 왕국 | 발렌티아 왕관령 (`솔레이유`/`솔샘뜰` 통합) | 중앙 대하와 분수령 산맥 |
| K03 | 신성 왕국 | 오르덴 신정국 | 남서 협곡과 강줄기 |
| K04 | 모험가 왕국 | 바르카 개척 연맹 (`varka_league`) | 단층 협곡과 중앙 호수 |
| K05 | 상인 왕국 | 드라켄가드·등잔가·유흥 상단 (`drakengard_march`) | 동남 범람원과 늪지 수로 |
| K06 | 마법사 왕국 | 에테르 아카데미 (`elemental_conclave`) | 북동 고산 능선과 대협곡 |
| K07 | 이종족 연합 | 스칼-킨·정령 의회 (`skalkin_tribes`) | 동부 산맥과 심림 하천 |

## 3. 솔라리스 5대 위험 야생 및 6대 신비 비경
- 5대 위험 야생: **거대 늪지대**(수로·이탄 분지, 수분 및 지형 함정), **부패 늪지대**(산성 늪·검은 균사, 부식 지형), **천둥의 산**(낙뢰 첨탑, 수직 단차와 대시↔점프 기동), **언데드 평야**(은빛 초원·함몰 분지, 시야 교란), **유흥의 도시(등잔가)**.
- 6대 오리지널 신비 비경:
  1. `W01` **유리화 대균열** (`wonder-vitrified-rift`) — 유리화된 단층 협곡과 좁은 절벽 틈새(벽·공중 자동 회피 한계 시험)
  2. `W02` **수정 폭포 분지** (`wonder-crystal-cascade`) — 다단 낙차 폭포와 수정 호수(단차 대시↔점프 돌파 및 담수 수분 회복)
  3. `W03` **태고 거목 심림** (`wonder-primordial-tree`) — 거목 수관과 입체 수직 기동(고저차 시야전 및 스태미나 배분)
  4. `W04` **백색 염호·침몰 유적** (`wonder-salt-lake`) — 내륙 염호와 고대 기계 유적(고열·염분 수분 소모 가속 및 통찰력 단서 해독)
  5. `W05` **공명 현무암주** (`wonder-basalt-organ`) — 육각 주상절리 능선(패링·받아넘기기 공명 지형)
  6. `W06` **온천 간헐천 분지** (`wonder-geyser-basin`) — 지열 수증기와 간헐천 호수(주기적 분출 예고와 회피 기동)

## 4. 두 번째 대륙 카엘룸(Caelum)
- 남북 종단 위도대: 북부 **열대·화산 원시림** → 중북부 **칼데라 내해** → 중남부 **층상 고원·대협곡** → 남부 **빙벽 군도**.
- 핵심 거점: 지성체 **사망 카운터** 성소, 고대 차원 **닻** 유적(`dimensional_anchor_core`), 멸망의 **천사 성소 3곳**.
- 위도별 지형은 북부의 짙은 수림과 고온 수분 관리에서 시작해, 중앙 칼데라 화산 능선과 대협곡의 수직 기동 구간을 거쳐 남부 빙벽 군도의 극한 시야전과 휴식 캠프 관리로 이어집니다.

## 5. 북쪽 멸망 대륙 애쉬벨(Ashveil)
- 확대된 규모(90,000+ 컬럼)의 **초록 풀밭 평원**과 **거울 호수**, 사방을 격리하는 가파른 해안 **절벽**으로 구성됩니다.
- 애쉬벨 전역은 **눈과 얼음이 없는(0 frost)** 온화한 에메랄드 평원이며 설원이 아닙니다. 대지 내부에는 옛 **첫 시험장**의 미세한 **기하학적** 격자·동심원 흔적이 은근히 드러납니다.
- 외부 해안 절벽은 상륙 시 대시↔점프와 스태미나 배분을 요구하며, 내부 평원의 완만한 기복과 거울 호수는 기묘한 고요함과 원시적 기하학 흔적의 대비를 만듭니다.

## 6. 심층 서사와 시스템 규칙
- 두 과학자 **제로스 발렌(Zeros Valen)**과 **세라 아크라이트(Sera Arclight)**, **옛 기계문명** 초기화 흔적과 `dimensional_anchor_core`.
- **음성 전용 통역** vs 간판·책·장치 원문 보존(`VOICE_PLAYER_CHAT` / `VOICE_NPC_DIALOGUE` / `TEXT_SIGN` / `TEXT_BOOK_LETTER` / `TEXT_ANCIENT_DEVICE`).
- **사망 카운터**: 임계값 `10,000` (`SLIME`·언데드 제외, 임계 전 침묵, 분모 미표기 `◈ ⌬⍙⍜-Ⅶ`).
- **7인의 천사**(솔라리스 4 + 카엘룸 3)와 3단계 부식(`mycelium` → `soul_soil` → `blackstone`), 최종 선택 `STAY`/`RETURN` 및 `worldClosedToNewPlayers`.
- 던전 등급 분포 `OVERRANK..F`는 정착지 이격 및 지형 관문으로 배치합니다.

## 7. 최신 전투·생존 시스템과 지형·비경 연계
- 9대 스탯(`민첩/AGI`, `힘/STR`, `체력/VIT`, `반응속도/Reaction`, `손재주/DEX`, `통제력/Control`, `통찰력/Insight`, `방어도/DEF`, `마나/MANA`)과 **속도 기어**·**힘 기어**(0~3단)·공용 **스태미나**.
- **대시↔점프** 관성 연결 기동은 단차·절벽·계단식 고저차·협곡과 연계되며, 3D 공간/시간/패링 **예고**와 자유 3인칭 **시야**가 지형별 매복·돌파를 가릅니다.
- **자동 회피** 물리 한계(**벽**·**공중**·겹치는 공격·**스태미나** 부족)가 좁은 협곡·절벽·수면 지형에서 작동합니다.
- **통찰력(Insight)**은 전투 급소/패링뿐 아니라 고대 유적·비경 **퍼즐·장치 단서·도감** 발견에 쓰입니다.
- **인간 조건(HumanCondition)**: `hunger`, `hydration`(수분: 사막/염호/화산 가속, **담수 강·호수** 회복), `fatigue`(피로: **정착지·야영지 휴식** 2.0배/1.5배 회복), `wellFedSeconds`, `humanMaxHp` 20~40 상한 및 `UnifiedDefenseService`.

## 8. 지형-전투-생존 매트릭스 (세부 연계 규격)
| 지형/비경 | 핵심 기동(대시↔점프) | 시야·예고·자동 회피 한계 | 통찰력·생존(수분/피로) 연계 |
|---|---|---|---|
| 유리화 대균열 | 단차 협곡 수직 돌파 | 좁은 벽면으로 자동 회피 실패 주의 | 고대 유리화 단서 해독, 열기 수분 소모 |
| 수정 폭포 분지 | 폭포 계단식 점프 연계 | 낙차 공중 구간 회피 제약 | 담수 수분 즉시 회복, 공명 퍼즐 |
| 태고 거목 심림 | 수관 간 대시 점프 도약 | 거목 기둥 시야 차단·매복 | 희귀 도감·생태 표식 발견 |
| 백색 염호·침몰 유적 | 평탄 염판 빠른 속도 기어 | 개활지 장거리 투사체 예고 | 염분 수분 소모, 침몰 장치 해독 |
| 공명 현무암주 | 기둥 간 연속 횡이동 | 좁은 주상절리 발판 공중 추락 | 패링·받아넘기기 공명 반응 |
| 온천 간헐천 분지 | 간헐천 분출 전 이탈 대시 | 열기 지대 겹침 공격 회피 | 야영지 피로 회복, 지열 증기 단서 |

## 9. 원양 해역·수계·차세대 검증 기준
- 대륙 간 원양 바다는 약 6,000블록(1:32 축척 약 188픽셀) 폭을 유지하며, 폭풍 해역·암초 군도·대륙간 해류가 항해 난도와 특수 이동 수단의 당위성을 부여합니다.
- 모든 주요 하천은 고지대 호수(Y > 62)와 분수령에서 발원해 단절 없이 해안 삼각주·피오르·내해로 배수되며, 7왕국 국경은 산맥·대하·협곡·습지 등 자연 장벽을 따라 형성됩니다.
- 모든 정착지와 던전 입구는 `v2-locations.json` 및 `대륙-검증-좌표-v2.md`에 1:1로 기록되어 개발용 지도 클릭 이동과 인게임 검증의 기준점으로 작동합니다.
"""
    (docs / "대륙-비경-마스터-설계.md").write_text(master_md, encoding="utf-8")

    combat_md = """# 전투와 스탯 아웃라인 (V2)

## 9대 스탯과 자원
- **민첩(AGI)**, **힘(STR)**, **체력(VIT)**, **반응속도(Reaction)**, **손재주(DEX)**, **통제력(Control)**, **통찰력(Insight)**, **방어도(DEF)**, **마나(MANA)**.
- **속도 기어**·**힘 기어**는 공용 **스태미나**를 사용합니다.
- **대시**와 **점프** 관성 전환, 3인칭 자유 시야와 순간 락온, **예고** 궤적.
- **자동 회피**는 **벽**·**공중**·겹치는 공격·**스태미나** 부족 시 실패합니다.
- PvE 서클이 PvP 서클보다 우선하며, 원거리 투사체는 피격 시점 서클 유지 시 유효합니다.
- 칼날 접촉 패링, **받아넘기기**와 **크로스 카운터**, **임계 경직**(공격·대시·점프는 막히지만 **아이템 사용은 가능**).
"""
    (docs / "전투-스탯-아웃라인.md").write_text(combat_md, encoding="utf-8")
    (docs / "전투-설계-견적서.md").write_text("# 전투 설계 견적서\n- 9대 스탯, 기어, 예고, 벽/공중/스태미나 자동 회피, 받아넘기기, 임계 경직.\n", encoding="utf-8")

    # Legacy-compatible docs/RPG-세부-설계.md (must pass tests/e2e/doc_validators.py)
    design_md = """# RPG 세부 설계 (V2)

## 1. 인명·대륙·왕국 이름과 세력 상세
- 중앙대륙 **솔라리스**의 2번 왕국 **발렌티아(`valentia_crown`)** 시작 촌락 **솔레이유(`솔샘뜰` 통합)**를 중심으로 K01, K02, K03, K04, K05, K06, K07 (해안 `pioneer_guild`, 중앙 `valentia_crown`, 신성 `orden_theocracy`, 모험가 `varka_league`, 상인 `drakengard_march`, 마법사 `elemental_conclave`, 이종족 `skalkin_tribes`) 세력과 평판을 정의합니다.

## 2. 첫 퀘스트
- 첫 퀘스트 `Q001_SOLEIL_WELCOME`의 목표는 촌락 안내와 철골렘 시험 확인이며 보상으로 경험치와 초반 장비를 지급합니다.

## 3. 세부 직업·전직 수치 (9대 스탯 동기화)
- 직업과 전직 체계는 검사·마도사·궁수 계통이며 9대 스탯(`민첩/AGI`, `힘/STR`, `체력/VIT`, `반응속도/Reaction`, `손재주/DEX`, `통제력/Control`, `통찰력/Insight`, `방어도/DEF`, `마나/MANA`)과 속도 기어·힘 기어·공용 스태미나 성장 수치를 따릅니다.

### 3.4 내실 시스템
- 내실 4대 축은 도감, 수집, 제작 숙련도, 업적이며 각각 영구 보상을 제공합니다.

## 4. 방어도 계산·회복식
- `UnifiedDefenseService`: `HitLocation` (`HEAD` 1.50, `TORSO` 1.00, `LIMBS` 0.75) 및 `ArmorGrade` (`NONE_SHIRT` 1.00, `LIGHT` 1.35, `MEDIUM` 1.80, `HEAVY` 2.40).
- `HumanCondition`: `hunger`, `hydration`, `fatigue`, `wellFedSeconds`, `humanMaxHp` 상한 `20.0~40.0` 회복식을 적용합니다.

## 5. 지성체 사망 임계값
- 지성체 사망 임계값은 `10000`이며 `SLIME` 등 비지성체는 제외합니다.

## 6. 부식 진행과 최종전 세부
- 부식 단계(`mycelium`, `soul_soil`, `blackstone`), 7인의 천사, 두 과학자, 최종 루프(`STAY`/`RETURN`, `worldClosedToNewPlayers`)를 규정합니다.

## 7. 소환 때 설명이 없었던 이유
- 두 과학자가 소환 당시 의도적으로 설명을 생략한 서사적 이유를 명시합니다.

## 8. 차원 장벽 약화의 원인
- 차원 장벽 약화는 `dimensional_anchor_core` 손상과 누적된 붕괴의 결과입니다.

## 9. 음성 전용 통역과 원문 보존
- `TranslationChannel`: `VOICE_PLAYER_CHAT`, `VOICE_NPC_DIALOGUE`, `TEXT_SIGN`, `TEXT_BOOK_LETTER`, `TEXT_ANCIENT_DEVICE` 규칙으로 음성은 통역하고 간판·책·장치는 원문을 보존합니다.
"""
    (docs / "RPG-세부-설계.md").write_text(design_md, encoding="utf-8")

    (root / "RPG-기획과-스토리.md").write_text(
        "# RPG 기획과 스토리 (V2)\n- [마스터 설계](docs/대륙-비경-마스터-설계.md) 및 [v2 좌표표](maps/대륙-검증-좌표-v2.md)와 동기화되었습니다.\n",
        encoding="utf-8",
    )
    (docs / "대륙-아웃라인-작업지시.md").write_text(
        "# 대륙 아웃라인 작업지시 (V2)\n- K01, K02, K03, K04, K05, K06, K07, 솔레이유/솔샘뜰, 대륙-비경-마스터-설계.md, 대륙-검증-좌표-v2.md 기준.\n",
        encoding="utf-8",
    )

    # 55 dungeon rows
    d_rows = []
    for loc in locations_doc["locations"]:
        if loc.get("type") == "dungeon":
            d_rows.append(f"| `{loc['id']}` | {loc['rank']} | 지형 관문 | {loc['name']} 고유 입구 |")
    dungeon_md = (
        "# 중앙 대륙 던전 배치와 철골렘 시험 (V2)\n\n"
        "- 상위 등급(`OVERRANK`/`SSS`/`SS`/`S`)은 정착지로부터 최소 45블록 이상 이격하고 복합 지형 장벽으로 분리합니다.\n"
        "- 좌표 기준: `maps/대륙-검증-좌표-v2.md` 및 `maps/v2/v2-locations.json`.\n"
        "- 시험 보스 계약: `HAMLET_IRON_GOLEM`, `HAMLET_GOLEM_FRONT_SMASH` 유지.\n\n"
        "| 공용 후보 ID | 등급 | 지형 기준 | 입구 콘셉트 |\n"
        "|---|---|---|---|\n" + "\n".join(d_rows) + "\n"
    )
    (docs / "던전-배치와-철골렘-시험.md").write_text(dungeon_md, encoding="utf-8")

    # 개발자-소통.md preserving all 8 fixed roles + [RPG 총괄-1..9] anchors + compliant v2 tickets
    role_lines = "\n".join(f"- `{r}`" for r in sorted(EXPECTED_FIXED_ROLES))
    baseline_blocks = []
    for tid in sorted(BASELINE_TICKET_ANCHORS.keys(), key=lambda s: int(s.split("-")[1])):
        anchors = BASELINE_TICKET_ANCHORS[tid]
        title_line = anchors[0]
        extra = "\n".join(f"- {a}" for a in anchors[1:])
        baseline_blocks.append(f"{title_line}\n- 완료 | RPG 총괄 → 월드·건축 직원\n- 수정 범위 | baseline\n- 확인 결과 | 통과\n{extra}")

    v2_tickets = """
### [RPG 총괄-10] [요청] V2 3대륙 리디자인·아틀라스·격리 서버 검증
- 완료 | RPG 총괄 → 월드·건축 직원
- 작업 범위 | `docs/대륙-비경-마스터-설계.md`, `maps/v2/*`, `maps/대륙-검증-좌표-v2.md`, `world_three_continents_v2` (127.0.0.1:25568)
- 변경 근거 | R1~R4 요구에 따라 프랙탈 해안선·수계·비경·카엘룸·애쉬벨을 전면 리디자인하고 `127.0.0.1:25568`에 격리 배포했습니다.
- 확인 결과 | 솔라리스 (540, 82, 560), 카엘룸 (1430, 92, 420), 애쉬벨 (880, 94, 135) 착지 및 `work/v2-qa/qa_results.json`, `work/v2-qa/solaris.png` 확인 완료.
- 2026-11-27 | 월드·건축 직원 | v2 지형·아틀라스·.mca 내보내기 및 `work/v2-qa/qa_results.json` 스크린샷 6종 검증 완료.
"""
    comm_md = (
        "# 마인크래프트 RPG 개발자 소통\n\n"
        "## 담당 영역\n" + role_lines + "\n\n"
        "## 임명 기록\n" + role_lines + "\n\n"
        "## 버그와 작업 요청\n" + "\n\n".join(baseline_blocks) + "\n" + v2_tickets + "\n"
        "### 항목 작성 양식\n"
    )
    (root / "개발자-소통.md").write_text(comm_md, encoding="utf-8")


def write_synthetic_atlas_and_coords(v2_maps: Path, maps_dir: Path, arrays: dict, locations_doc: dict) -> None:
    v2_maps.mkdir(parents=True, exist_ok=True)
    data_dir = v2_maps / "data"
    data_dir.mkdir(parents=True, exist_ok=True)

    H = arrays["height_y"]
    h16 = np.rint((H.astype(np.float64) + 64.0) * 65535.0 / 383.0).astype(np.uint16)
    Image.fromarray(h16, mode="I;16").save(data_dir / "height_16bit.png")
    for key in ("height_y", "water_y", "biome_id", "terrain_id", "frost_mask", "kingdom_grid", "region_grid"):
        np.save(data_dir / f"{key}.npy", arrays[key])
    (data_dir / "biome_palette.json").write_text(json.dumps(arrays["biome_palette"], indent=2), encoding="utf-8")
    (data_dir / "terrain_palette.json").write_text(json.dumps(arrays["terrain_palette"], indent=2), encoding="utf-8")

    ter_img = render_hillshaded_terrain_png(arrays)
    ter_img.save(v2_maps / "continents-v2-terrain.png")
    ter_img.save(v2_maps / "continents-v2-map.png")
    (v2_maps / "v2-locations.json").write_text(json.dumps(locations_doc, ensure_ascii=False, indent=2), encoding="utf-8")

    # HTML atlas
    pins_svg = "\n".join(
        f'<g class="pin {l["type"]}" data-id="{l["id"]}"><circle cx="{l["x"]}" cy="{l["z"]}" r="4"/></g>'
        for l in locations_doc["locations"]
    )
    opts_html = "\n".join(f'<option value="{l["id"]}">{l["name"]}</option>' for l in locations_doc["locations"])
    pts_json = json.dumps({l["id"]: l for l in locations_doc["locations"]}, ensure_ascii=False)
    html = f"""<!doctype html>
<html lang="ko"><meta charset="utf-8"><title>세 대륙 v2 아틀라스</title>
<div class="choices">
<label><input type="checkbox" checked data-layer="politics">국경</label>
<label><input type="checkbox" checked data-layer="route-layer">계획 도로</label>
<label><input type="checkbox" checked data-layer="hydrology">수계</label>
<label><input type="checkbox" checked data-layer="wonders">비경</label>
<label><input type="checkbox" checked data-layer="ocean-hazards">원양 해역</label>
<label><input type="checkbox" checked data-kind="dungeon">던전</label>
</div>
<svg viewBox="0 0 1800 1280"><image href="continents-v2-terrain.png" width="1800" height="1280"/>
<g id="politics"></g><g id="route-layer"></g><g id="hydrology"></g><g id="wonders"></g><g id="ocean-hazards"></g>
{pins_svg}
</svg>
<select id="site">{opts_html}</select>
<h2 id="name"></h2><p id="coord"></p><p id="area"></p><p id="concept"></p><p id="access"></p><code id="cmd"></code><button id="copy">복사</button>
<script>
const points = {pts_json};
const svg = document.querySelector('svg');
function show(id) {{
  const p = points[id];
  document.getElementById('cmd').textContent = p.teleport ? '/tp @s ' + [p.x+0.5, p.y, p.z+0.5].join(' ') : '경관';
}}
svg.addEventListener('click', ev => {{
  const p = new DOMPoint(ev.clientX, ev.clientY).matrixTransform(svg.getScreenCTM().inverse());
  document.getElementById('coord').textContent = 'X ' + Math.floor(p.x) + ' · Z ' + Math.floor(p.y);
}});
show('{locations_doc["locations"][0]["id"]}');
</script></html>"""
    (v2_maps / "three-continents-atlas-v2.html").write_text(html, encoding="utf-8")

    # Coord markdown table (all rows for full bidirectional parity)
    rows = []
    for l in locations_doc["locations"]:
        rows.append(f"| {l['name']} | `{l['id']}` | {l['x']} | {l['y']} | {l['z']} |")
    coord_md = (
        "# 세 대륙 V2 검증 좌표표\n\n"
        "- 개발 월드: `world_three_continents_v2`, 포트 `127.0.0.1:25568`, 규격 `1800×1280` (`1:32`).\n\n"
        "| 위치 | ID | X | Y | Z |\n|---|---|---:|---:|---:|\n" + "\n".join(rows) + "\n"
    )
    (maps_dir / "대륙-검증-좌표-v2.md").write_text(coord_md, encoding="utf-8")

    # .world & export script stubs (valid non-empty artifacts)
    (v2_maps / "three-continents-v2.world").write_bytes(b"WPWORLD2\x00" + b"\x01" * 2048)
    (v2_maps / "export-v2.js").write_text("// WorldPainter ScriptingTool export script\n", encoding="utf-8")


def _build_synthetic_chunk_nbt(
    cx: int,
    cz: int,
    H: np.ndarray,
    W: np.ndarray,
    B: np.ndarray,
    F: np.ndarray,
    mca_mod,
    chunk_data_version: int = 2860,
    include_full_columns: bool = False,
) -> dict:
    """Build a valid 1.21.8 chunk NBT with sections (block_states + 4x4x4 biomes)."""
    # Determine representative or per-column terrain
    x0, z0 = cx * 16, cz * 16
    sections = []

    # Collect unique biomes in this chunk
    chunk_biomes = []
    for bz in range(4):
        for bx in range(4):
            sx = min(CANVAS_WIDTH - 1, x0 + bx * 4)
            sz = min(CANVAS_DEPTH - 1, z0 + bz * 4)
            bid = str(int(B[sz, sx]))
            chunk_biomes.append(BIOME_PALETTE.get(bid, "minecraft:plains"))
    uniq_biomes = list(dict.fromkeys(chunk_biomes))

    def _pack_biomes_4x4x4():
        if len(uniq_biomes) == 1:
            return {"palette": uniq_biomes}
        bits = max(1, (len(uniq_biomes) - 1).bit_length())
        per_word = 64 // bits
        words = [0] * ((64 + per_word - 1) // per_word)
        b_idx_map = {name: i for i, name in enumerate(uniq_biomes)}
        for by in range(4):
            for bz in range(4):
                for bx in range(4):
                    idx = by * 16 + bz * 4 + bx
                    val = b_idx_map[chunk_biomes[bz * 4 + bx]]
                    words[idx // per_word] |= val << ((idx % per_word) * bits)
        signed = [w - (1 << 64) if (w & (1 << 63)) else w for w in words]
        return {"palette": uniq_biomes, "data": mca_mod.NbtLongArray(signed)}

    biomes_nbt = _pack_biomes_4x4x4()

    # Sections covering y=0..255 (sec_y 0..15)
    sub_h = H[z0 : min(CANVAS_DEPTH, z0 + 16), x0 : min(CANVAS_WIDTH, x0 + 16)]
    sub_w = W[z0 : min(CANVAS_DEPTH, z0 + 16), x0 : min(CANVAS_WIDTH, x0 + 16)]
    max_y_in_chunk = int(max(sub_h.max() if sub_h.size else SEA_LEVEL, sub_w.max() if sub_w.size else SEA_LEVEL))
    max_sec = max(4, min(15, max_y_in_chunk >> 4))

    for sy in range(0, max_sec + 1):
        y_lo = sy * 16
        y_hi = y_lo + 15
        # Fast path for ocean or uniform chunks unless include_full_columns or surface falls inside section
        min_h_c = int(sub_h.min()) if sub_h.size else SEA_LEVEL
        if not include_full_columns and y_hi < min_h_c - 1:
            sections.append({
                "Y": mca_mod.NbtByte(sy),
                "block_states": {"palette": [{"Name": "minecraft:stone"}]},
                "biomes": biomes_nbt,
            })
            continue
        if y_lo > max_y_in_chunk + 2:
            sections.append({
                "Y": mca_mod.NbtByte(sy),
                "block_states": {"palette": [{"Name": "minecraft:air"}]},
                "biomes": biomes_nbt,
            })
            continue

        # Build exact 4096 block indices
        palette_list = [{"Name": "minecraft:air"}]
        p_idx = {"minecraft:air": 0}

        def _get_p(bname: str) -> int:
            if bname not in p_idx:
                p_idx[bname] = len(palette_list)
                palette_list.append({"Name": bname})
            return p_idx[bname]

        indices = [0] * 4096
        for lz in range(16):
            wz = min(CANVAS_DEPTH - 1, z0 + lz)
            for lx in range(16):
                wx = min(CANVAS_WIDTH - 1, x0 + lx)
                hy = int(H[wz, wx])
                wy = int(W[wz, wx])
                frost = int(F[wz, wx])
                for ly in range(16):
                    wy_cur = y_lo + ly
                    if wy_cur < hy:
                        bname = "minecraft:stone"
                    elif wy_cur == hy:
                        bname = "minecraft:grass_block" if hy > SEA_LEVEL else "minecraft:sand"
                    elif wy_cur <= wy and wy > hy:
                        bname = "minecraft:water"
                    elif wy_cur == hy + 1 and frost == 1 and wy <= hy:
                        bname = "minecraft:snow"
                    else:
                        bname = "minecraft:air"
                    indices[ly * 256 + lz * 16 + lx] = _get_p(bname)

        bs = {"palette": palette_list}
        if len(palette_list) > 1:
            bs["data"] = mca_mod.pack_block_states(palette_list, indices)
        sections.append({"Y": mca_mod.NbtByte(sy), "block_states": bs, "biomes": biomes_nbt})

    return {
        "DataVersion": mca_mod.NbtInt(chunk_data_version),
        "xPos": mca_mod.NbtInt(cx),
        "zPos": mca_mod.NbtInt(cz),
        "yPos": mca_mod.NbtInt(-4),
        "Status": "minecraft:full",
        "Heightmaps": {},  # Intentionally mirrors WorldPainter DataVersion=2860 empty Heightmaps!
        "sections": sections,
    }


def write_synthetic_mca_world(
    world_dir: Path,
    arrays: dict,
    locations_doc: dict,
    legacy_root: Path,
    dense_bounds: Tuple[int, int, int, int] = (0, 0, 512, 512),
) -> None:
    """Write level.dat (DataVersion 4440) and .mca regions for dense_bounds + all key sites."""
    mca_mod = load_legacy_module("mca_reader", legacy_root)
    world_dir.mkdir(parents=True, exist_ok=True)
    reg_dir = world_dir / "region"
    reg_dir.mkdir(parents=True, exist_ok=True)

    level_nbt = {
        "Data": {
            "LevelName": "world_three_continents_v2",
            "DataVersion": mca_mod.NbtInt(4440),
            "Version": {
                "Name": "1.21.8",
                "Id": mca_mod.NbtInt(4440),
                "Series": "main",
                "Snapshot": mca_mod.NbtByte(0),
            },
        }
    }
    (world_dir / "level.dat").write_bytes(mca_mod.write_nbt(level_nbt, "", gzip_compress=True))

    H = arrays["height_y"]
    W = arrays["water_y"]
    B = arrays["biome_id"]
    F = arrays["frost_mask"]

    chunks_by_region: Dict[Tuple[int, int], Dict[Tuple[int, int], dict]] = {}

    def _add_chunk(cx: int, cz: int, full_cols: bool = False) -> None:
        rkey = (cx >> 5, cz >> 5)
        reg = chunks_by_region.setdefault(rkey, {})
        if (cx, cz) in reg:
            return
        reg[(cx, cz)] = _build_synthetic_chunk_nbt(
            cx, cz, H, W, B, F, mca_mod, chunk_data_version=2860, include_full_columns=full_cols
        )

    # 1. Dense coverage for dense_bounds (e.g. r.0.0.mca 32x32 chunks)
    x1, z1, x2, z2 = dense_bounds
    for cx in range(x1 >> 4, ((x2 - 1) >> 4) + 1):
        for cz in range(z1 >> 4, ((z2 - 1) >> 4) + 1):
            _add_chunk(cx, cz, full_cols=False)

    # 2. All teleport=true locations, highland water, Ashveil, and biome diversity samples
    for loc in locations_doc["locations"]:
        if loc.get("teleport") is True:
            _add_chunk(int(loc["x"]) >> 4, int(loc["z"]) >> 4, full_cols=True)

    ys_hw, xs_hw = np.where((W > H) & (W > SEA_LEVEL))
    for i in range(0, len(xs_hw), max(1, len(xs_hw) // 25)):
        _add_chunk(int(xs_hw[i]) >> 4, int(ys_hw[i]) >> 4, full_cols=True)

    for ax, az in ((720, 110), (880, 135), (1040, 150), (800, 180), (950, 95)):
        _add_chunk(ax >> 4, az >> 4, full_cols=True)

    for bx, bz in (
        (245, 860), (920, 880), (430, 560), (740, 870),
        (1450, 350), (1505, 560), (1505, 850), (1505, 1080),
        (880, 135), (100, 100), (1245, 520),
    ):
        _add_chunk(bx >> 4, bz >> 4, full_cols=True)

    for rkey, cdict in chunks_by_region.items():
        mca_path = reg_dir / f"r.{rkey[0]}.{rkey[1]}.mca"
        mca_mod.write_region_mca(str(mca_path), cdict)


def write_synthetic_server_and_qa(
    project_root: Path,
    server_root: Path,
    v2_maps: Path,
    locations_doc: dict,
) -> None:
    v2_srv = server_root / "three-continents-v2-dev"
    plug_dir = v2_srv / "plugins" / "IsekaiRpg"
    plug_dir.mkdir(parents=True, exist_ok=True)
    (v2_srv / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={V2_GAME_PORT}\nlevel-name=world_three_continents_v2\n",
        encoding="utf-8",
    )
    (v2_srv / "plugins" / "IsekaiRpg-0.1.0.jar").write_bytes(b"PK\x03\x04SYNTH_JAR")
    (plug_dir / "config.yml").write_text(
        "trial:\n  enabled: true\n  map:\n    image: continents-v2-map.png\n"
        "    projection: v2-locations.json\n    wall:\n      world: world_three_continents_v2\n",
        encoding="utf-8",
    )
    shutil.copy2(v2_maps / "continents-v2-map.png", plug_dir / "continents-v2-map.png")
    shutil.copy2(v2_maps / "v2-locations.json", plug_dir / "v2-locations.json")

    qa_dir = project_root / "work" / "v2-qa"
    qa_dir.mkdir(parents=True, exist_ok=True)
    qa_json = {
        "passed": True,
        "protocol": 772,
        "mc_version": "1.21.8",
        "qa_port": 25650,
        "game_port": V2_GAME_PORT,
        "installmap": "ok",
        "solaris_teleported": True,
        "caelum_teleported": True,
        "ashveil_teleported": True,
        "ocean_rejected": True,
        "ocean_message": "바다 또는 위험한 지면",
        "non_op_rejected": True,
        "non_op_message": "개발 권한이 필요합니다",
    }
    (qa_dir / "qa_results.json").write_text(json.dumps(qa_json, ensure_ascii=False, indent=2), encoding="utf-8")
    (qa_dir / "qa.log").write_text(
        "Protocol 772 Paper 1.21.8 on 127.0.0.1:25650\n"
        "/rpgdev installmap ok\n"
        "Teleported Solaris, Caelum, Ashveil; rejected 바다 또는 위험한 지면 & 개발 권한이 필요합니다\n",
        encoding="utf-8",
    )

    # Render 6 visually distinct non-blank screenshots (1152x720)
    shots = [
        ("solaris.png", (70, 140, 80), "Solaris 7 Kingdoms"),
        ("caelum.png", (160, 100, 70), "Caelum Caldera & Ice"),
        ("ashveil.png", (65, 175, 85), "Ashveil Emerald Plains"),
        ("wonders.png", (90, 120, 180), "Natural Wonders & Rivers"),
        ("developer_map.png", (50, 75, 105), "DeveloperMap Wall 3x2"),
        ("ocean_hazards.png", (25, 70, 140), "6000-block Ocean Hazards"),
    ]
    for fname, bg, title in shots:
        im = Image.new("RGB", (1152, 720), bg)
        draw = ImageDraw.Draw(im)
        for i in range(12):
            draw.rectangle([40 + i * 85, 120 + (i % 4) * 90, 105 + i * 85, 220 + (i % 4) * 90], fill=(220, 210, 170))
        draw.text((60, 40), title, fill=(255, 255, 255))
        im.save(qa_dir / fname)


def write_synthetic_preserved_mirrors(project_root: Path, server_root: Path) -> dict:
    """Create lightweight preserved mirror directories in synthetic sandbox and compute their manifest."""
    e2e_dir = project_root / "tests" / "e2e"
    e2e_dir.mkdir(parents=True, exist_ok=True)
    e2e_man = {}
    for rel in TESTS_E2E_MANIFEST:
        p = e2e_dir / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(f"# synthetic mirror for {rel}\n", encoding="utf-8")
        e2e_man[rel] = (p.stat().st_size, file_sha256(p))

    maps_dir = project_root / "maps"
    maps_dir.mkdir(parents=True, exist_ok=True)
    maps_man = {}
    for rel in MAPS_1ST_PASS_MANIFEST:
        p = maps_dir / rel
        p.write_text(f"# synthetic 1st pass {rel}\n", encoding="utf-8")
        maps_man[rel] = (p.stat().st_size, file_sha256(p))

    qa9_dir = project_root / "work" / ".rpg-9-qa"
    qa9_dir.mkdir(parents=True, exist_ok=True)
    qa9_man = {}
    for rel in WORK_RPG9_QA_MANIFEST:
        p = qa9_dir / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(f"mirror:{rel}\n", encoding="utf-8")
        qa9_man[rel] = (p.stat().st_size, file_sha256(p))

    out_dev = server_root / "three-continents-outline-dev"
    out_dev.mkdir(parents=True, exist_ok=True)
    out_man = {}
    for rel in OUTLINE_DEV_MANIFEST:
        p = out_dev / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(f"outline:{rel}\n", encoding="utf-8")
        out_man[rel] = (p.stat().st_size, file_sha256(p))

    return {
        "tests_e2e": e2e_man,
        "maps_1st_pass": maps_man,
        "work_rpg9_qa_count": len(WORK_RPG9_QA_MANIFEST),
        "work_rpg9_qa": qa9_man,
        "outline_dev": out_man,
    }


class MockProtocol772Server:
    """Ephemeral localhost TCP server speaking Minecraft Java 1.21.8 (protocol 772) Status."""

    def __init__(self):
        self._sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self._sock.bind(("127.0.0.1", 0))
        self._sock.listen(8)
        self.port = self._sock.getsockname()[1]
        self._stop = False
        self._thread = threading.Thread(target=self._serve, daemon=True)

    def start(self) -> int:
        self._thread.start()
        return self.port

    def stop(self) -> None:
        self._stop = True
        try:
            self._sock.close()
        except OSError:
            pass
        self._thread.join(timeout=1.0)

    def _serve(self) -> None:
        while not self._stop:
            try:
                conn, _ = self._sock.accept()
            except OSError:
                break
            try:
                conn.settimeout(2.0)

                def _read_vi_c():
                    num = 0
                    for i in range(5):
                        b = conn.recv(1)
                        if not b:
                            return None
                        v = b[0]
                        num |= (v & 0x7F) << (7 * i)
                        if not (v & 0x80):
                            return num
                    return num

                def _read_pkt():
                    plen = _read_vi_c()
                    if plen is None:
                        return None
                    data = bytearray()
                    while len(data) < plen:
                        chunk = conn.recv(plen - len(data))
                        if not chunk:
                            break
                        data.extend(chunk)
                    return bytes(data)

                _read_pkt()  # handshake
                _read_pkt()  # status request (0x00)
                payload_json = json.dumps({
                    "version": {"name": "Paper 1.21.8", "protocol": 772},
                    "players": {"max": 20, "online": 0},
                    "description": {"text": "world_three_continents_v2"},
                }).encode("utf-8")

                def _vi(n: int) -> bytes:
                    out = bytearray()
                    while True:
                        b = n & 0x7F
                        n >>= 7
                        out.append(b | 0x80 if n else b)
                        if not n:
                            return bytes(out)

                pkt = b"\x00" + _vi(len(payload_json)) + payload_json
                conn.sendall(_vi(len(pkt)) + pkt)
                try:
                    conn.shutdown(socket.SHUT_WR)
                    conn.recv(64)
                except OSError:
                    pass
            except Exception:
                pass
            finally:
                try:
                    conn.close()
                except OSError:
                    pass


def create_positive_v2_sandbox(tmp_root: Path, legacy_root: Path) -> Tuple[TargetContext, dict, dict]:
    """
    Create a complete passing v2 sandbox under tmp_root (which MUST be an ephemeral %TEMP% dir).
    Returns (TargetContext, arrays, locations_doc).
    """
    project_root = tmp_root / "project"
    server_root = tmp_root / "server"
    project_root.mkdir(parents=True, exist_ok=True)
    server_root.mkdir(parents=True, exist_ok=True)

    arrays, locations_doc = build_synthetic_terrain_and_locations()
    write_synthetic_docs(project_root, locations_doc)
    write_synthetic_atlas_and_coords(project_root / "maps" / "v2", project_root / "maps", arrays, locations_doc)
    write_synthetic_mca_world(
        server_root / "three-continents-v2-dev" / "world_three_continents_v2",
        arrays,
        locations_doc,
        legacy_root=legacy_root,
        dense_bounds=(0, 0, 512, 512),
    )
    write_synthetic_server_and_qa(project_root, server_root, project_root / "maps" / "v2", locations_doc)
    pres_manifest = write_synthetic_preserved_mirrors(project_root, server_root)

    ctx = TargetContext(
        project_root=project_root,
        server_root=server_root,
        is_self_test=True,
        live=False,
        mca_bounds=(0, 0, 512, 512),
        legacy_root=legacy_root,
        preservation_manifest=pres_manifest,
    )
    return ctx, arrays, locations_doc
