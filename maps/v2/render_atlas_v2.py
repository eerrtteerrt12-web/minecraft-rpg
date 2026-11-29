"""Modular deterministic v2 Fantasy Atlas, Biome Palette, Interactive HTML, and Coord Doc Renderer.

Reads strictly READ-ONLY from M2 outputs:
  - maps/v2/config.py
  - maps/v2/data/{height_y.npy, water_y.npy, biome_id.npy, terrain_id.npy,
                  frost_mask.npy, kingdom_grid.npy, region_grid.npy,
                  terrain_palette.json, region_legend.json}
  - maps/v2/v2-locations.json

Generates M3 deliverables:
  1. maps/v2/data/biome_palette.json
  2. maps/v2/continents-v2-terrain.png (1800x1280 RGB)
  3. maps/v2/continents-v2-map.png (1800x1280 RGB)
  4. maps/v2/previews/wall-map-preview-360x256.png (3x2 ItemFrame wall preview)
  5. maps/v2/three-continents-atlas-v2.html (offline file://-safe interactive atlas)
  6. maps/대륙-검증-좌표-v2.md (programmatic verification coordinate document)
"""

from __future__ import annotations

import html
import json
import math
import sys
from pathlib import Path
from typing import Any

import numpy as np
from PIL import Image, ImageDraw, ImageFont
from scipy import ndimage

V2_DIR = Path(__file__).resolve().parent
MAPS_DIR = V2_DIR.parent
ROOT_DIR = MAPS_DIR.parent
DATA_DIR = V2_DIR / "data"
PREVIEWS_DIR = V2_DIR / "previews"

if str(MAPS_DIR) not in sys.path:
    sys.path.insert(0, str(MAPS_DIR))

from v2 import config  # noqa: E402
from v2.noise import fbm, smoothstep  # noqa: E402


# ---------------------------------------------------------------------------
# Color Palettes (RGB uint8)
# ---------------------------------------------------------------------------
BIOME_BASE_RGB: dict[str, tuple[int, int, int]] = {
    "ocean": (32, 92, 132),
    "deep_ocean": (20, 56, 94),
    "warm_ocean": (68, 184, 178),
    "lukewarm_ocean": (38, 114, 148),
    "cold_ocean": (34, 82, 126),
    "deep_cold_ocean": (22, 52, 90),
    "deep_frozen_ocean": (46, 96, 142),
    "river": (58, 152, 200),
    "frozen_river": (124, 196, 232),
    "plains": (106, 160, 82),
    "sunflower_plains": (132, 174, 76),
    "meadow": (90, 152, 76),
    "forest": (68, 120, 66),
    "flower_forest": (88, 150, 82),
    "birch_forest": (92, 142, 78),
    "old_growth_birch_forest": (104, 152, 88),
    "dark_forest": (42, 74, 46),
    "taiga": (52, 94, 66),
    "old_growth_pine_taiga": (60, 92, 58),
    "old_growth_spruce_taiga": (44, 78, 54),
    "grove": (108, 136, 118),
    "cherry_grove": (196, 132, 158),
    "swamp": (76, 102, 68),
    "mangrove_swamp": (62, 98, 58),
    "pale_garden": (110, 116, 102),
    "mushroom_fields": (126, 96, 122),
    "beach": (214, 200, 152),
    "snowy_beach": (196, 208, 218),
    "stony_shore": (124, 130, 126),
    "windswept_hills": (106, 124, 92),
    "windswept_forest": (80, 108, 76),
    "windswept_savanna": (152, 158, 124),
    "stony_peaks": (124, 130, 134),
    "jagged_peaks": (102, 110, 118),
    "frozen_peaks": (220, 234, 244),
    "snowy_slopes": (212, 228, 238),
    "ice_spikes": (190, 222, 240),
    "jungle": (46, 112, 58),
    "sparse_jungle": (88, 140, 74),
    "bamboo_jungle": (70, 136, 64),
    "badlands": (184, 94, 60),
    "eroded_badlands": (156, 72, 48),
    "savanna_plateau": (168, 144, 86),
    "desert": (218, 202, 148),
    "basalt_deltas": (64, 62, 70),
    "soul_sand_valley": (82, 70, 62),
    "deep_dark": (34, 30, 52),
    "dripstone_caves": (132, 118, 102),
    "lush_caves": (86, 144, 90),
}


def _hex_to_rgb(h: str) -> tuple[int, int, int]:
    h = h.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))


def _load_font(candidates: list[str], size: int) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    for path_str in candidates:
        p = Path(path_str)
        if p.is_file():
            try:
                return ImageFont.truetype(str(p), size)
            except OSError:
                continue
    return ImageFont.load_default()


KO_FONT_CANDIDATES = [
    r"C:\Windows\Fonts\malgunbd.ttf",
    r"C:\Windows\Fonts\NanumGothic.ttf",
    r"C:\Windows\Fonts\malgun.ttf",
]
EN_SERIF_CANDIDATES = [
    r"C:\Windows\Fonts\georgiab.ttf",
    r"C:\Windows\Fonts\georgia.ttf",
    r"C:\Windows\Fonts\timesbd.ttf",
    r"C:\Windows\Fonts\malgunbd.ttf",
]


# ---------------------------------------------------------------------------
# Module 0: Biome Palette & M2 Bundle Loader
# ---------------------------------------------------------------------------
def emit_biome_palette() -> Path:
    """Emit maps/v2/data/biome_palette.json cleanly from config.BIOME_NAME_TO_ID."""
    out_path = DATA_DIR / "biome_palette.json"
    ordered = {
        str(bid): f"minecraft:{name}"
        for name, bid in sorted(config.BIOME_NAME_TO_ID.items(), key=lambda kv: kv[1])
    }
    out_path.write_text(json.dumps(ordered, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return out_path


def load_m2_bundle() -> dict[str, Any]:
    """Load all M2 ground-truth arrays and metadata strictly read-only."""
    terrain_palette = json.loads((DATA_DIR / "terrain_palette.json").read_text(encoding="utf-8"))
    region_legend = json.loads((DATA_DIR / "region_legend.json").read_text(encoding="utf-8"))
    loc_doc = json.loads((V2_DIR / "v2-locations.json").read_text(encoding="utf-8"))
    return {
        "height_y": np.load(DATA_DIR / "height_y.npy"),
        "water_y": np.load(DATA_DIR / "water_y.npy"),
        "biome_id": np.load(DATA_DIR / "biome_id.npy"),
        "terrain_id": np.load(DATA_DIR / "terrain_id.npy"),
        "frost_mask": np.load(DATA_DIR / "frost_mask.npy"),
        "kingdom_grid": np.load(DATA_DIR / "kingdom_grid.npy"),
        "region_grid": np.load(DATA_DIR / "region_grid.npy"),
        "terrain_palette": terrain_palette,
        "terrain_index": {name: i for i, name in enumerate(terrain_palette)},
        "region_legend": region_legend,
        "loc_doc": loc_doc,
    }


# ---------------------------------------------------------------------------
# Module 1: continents-v2-terrain.png (1800x1280 RGB)
# ---------------------------------------------------------------------------
def _compute_hillshade(
    height_y: np.ndarray, ocean_mask: np.ndarray, reg: np.ndarray | None = None
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Compute multi-directional NW (315 deg) + SW (225 deg) hillshade, slope, and micro-relief."""
    hf = height_y.astype(np.float32)
    # Gently smooth only ocean floor so underwater trenches are smooth while land ridges/terraces stay razor-sharp
    hf_smooth = ndimage.gaussian_filter(hf, sigma=0.7)
    hf_eval = np.where(ocean_mask, hf_smooth, hf)
    if reg is not None:
        # Soften artificial rectangular bbox cliff step on outer rim of Thunder Mountain (reg==12) only,
        # keeping central peaks (hy >= 175) razor-sharp
        th_mask = (reg == 12)
        if np.any(th_mask):
            th_edge = ndimage.binary_dilation(th_mask, structure=np.ones((19, 19), dtype=bool)) & (
                ~ndimage.binary_erosion(th_mask, structure=np.ones((15, 15), dtype=bool))
            )
            hf_rim = ndimage.gaussian_filter(hf_eval, sigma=6.5)
            hf_eval = np.where(th_edge & (~ocean_mask) & (hf < 175.0), hf_rim, hf_eval)

    dz, dx = np.gradient(hf_eval)
    slope = np.hypot(dx, dz)

    # Z exaggeration: sharper on land, gentler underwater
    z_scale = np.where(ocean_mask, 0.35, 0.72).astype(np.float32)
    nx = -dx * z_scale
    nz = -dz * z_scale
    ny = np.ones_like(hf_eval, dtype=np.float32)
    norm_len = np.sqrt(nx * nx + ny * ny + nz * nz) + 1e-6
    nx /= norm_len
    ny /= norm_len
    nz /= norm_len

    def _dir_light(az_deg: float, alt_deg: float) -> np.ndarray:
        # Map coords: +X East, +Z South -> Azimuth 0=North(-Z), 90=East(+X), 225=SW(-X,+Z), 315=NW(-X,-Z)
        az = math.radians(az_deg)
        alt = math.radians(alt_deg)
        lx = math.sin(az) * math.cos(alt)
        lz = -math.cos(az) * math.cos(alt)
        ly = math.sin(alt)
        return np.clip(nx * lx + ny * ly + nz * lz, 0.0, 1.0)

    hs_nw = _dir_light(315.0, 42.0)
    hs_sw = _dir_light(225.0, 34.0)
    hillshade = 0.72 * hs_nw + 0.28 * hs_sw

    # Local convexity / micro-relief for concentric terraces & ridges
    hf_blur = ndimage.gaussian_filter(hf, sigma=3.0)
    micro_relief = np.clip((hf - hf_blur) / 5.0, -1.0, 1.0)
    return hillshade, slope, micro_relief


def render_terrain_png(bundle: dict[str, Any]) -> Image.Image:
    """Render 1800x1280 RGB hillshaded biome/hydrology/wonder terrain raster."""
    hy = bundle["height_y"]
    wy = bundle["water_y"]
    bid = bundle["biome_id"]
    tid = bundle["terrain_id"]
    frost = bundle["frost_mask"]
    reg = bundle["region_grid"]
    T = bundle["terrain_index"]
    B = config.BIOME_NAME_TO_ID
    H_px, W_px = hy.shape

    ocean_mask = (wy == config.SEA_LEVEL) & (hy <= config.SEA_LEVEL)
    wet_inland = (wy > hy) & (wy > config.SEA_LEVEL)
    dry_land = ~ocean_mask & ~wet_inland

    hillshade, slope, micro_relief = _compute_hillshade(hy, ocean_mask, reg=reg)

    # Start with biome lookup table (size 256)
    id_to_rgb = np.full((256, 3), (110, 140, 90), dtype=np.float32)
    for bname, b_int in B.items():
        if bname in BIOME_BASE_RGB:
            id_to_rgb[b_int] = BIOME_BASE_RGB[bname]

    rgb = id_to_rgb[np.clip(bid, 0, 255)].copy()

    # ------------------------------------------------------------------
    # 1. Terrain material accents & regional geology
    # ------------------------------------------------------------------
    def _blend_mask(mask: np.ndarray, target_rgb: tuple[int, int, int], w: float) -> None:
        if np.any(mask):
            t_arr = np.array(target_rgb, dtype=np.float32)
            rgb[mask] = rgb[mask] * (1.0 - w) + t_arr * w

    # Limestone / Diorite / Granite / Basalt / Obsidian / Mud / Mycelium / Soul Soil
    _blend_mask((tid == T["CALCITE"]) & dry_land, (218, 215, 205), 0.72)
    _blend_mask((tid == T["DIORITE"]) & dry_land, (186, 185, 178), 0.65)
    _blend_mask((tid == T["GRANITE"]) & dry_land, (148, 108, 94), 0.60)
    _blend_mask((tid == T["ANDESITE"]) & dry_land, (118, 122, 120), 0.58)
    _blend_mask((tid == T["ROCK"]) & dry_land, (108, 114, 120), 0.60)
    _blend_mask((tid == T["STONE"]) & dry_land, (120, 124, 122), 0.50)
    _blend_mask((tid == T["DEEPSLATE"]) & dry_land, (58, 63, 72), 0.78)
    _blend_mask((tid == T["BASALT"]) & dry_land, (52, 56, 66), 0.78)
    _blend_mask((tid == T["OBSIDIAN"]) & dry_land, (34, 28, 48), 0.85)
    _blend_mask((tid == T["MUD"]) & dry_land, (84, 72, 56), 0.75)
    _blend_mask((tid == T["MOSS"]) & dry_land, (76, 128, 64), 0.55)
    _blend_mask((tid == T["PALE_MOSS"]) & dry_land, (114, 122, 104), 0.72)
    _blend_mask((tid == T["MYCELIUM"]) & dry_land, (128, 98, 126), 0.80)
    _blend_mask((tid == T["SOUL_SOIL"]) & dry_land, (78, 64, 58), 0.82)
    _blend_mask((tid == T["SOUL_SAND"]) & dry_land, (66, 56, 48), 0.85)
    _blend_mask((tid == T["PODZOL"]) & dry_land, (94, 72, 50), 0.62)
    _blend_mask((tid == T["PURPLE_STAINED_CLAY"]) & dry_land, (112, 82, 138), 0.75)
    _blend_mask((tid == T["CYAN_STAINED_CLAY"]) & dry_land, (54, 114, 124), 0.75)
    _blend_mask((tid == T["WHITE_STAINED_CLAY"]) & dry_land, (220, 218, 208), 0.75)
    _blend_mask((tid == T["STONE_MIX"]) & dry_land, (132, 126, 114), 0.72)  # Night City urban stone

    # Elevation warmth & alpine rock brightening on non-snowy peaks
    high_sol = dry_land & (reg != 50) & (reg != 27) & (frost == 0) & (hy >= 115) & (reg != 43)
    elev_t = np.clip((hy - 115.0) / 110.0, 0.0, 1.0)
    rgb[high_sol] = rgb[high_sol] * (1.0 - 0.22 * elev_t[high_sol, None]) + np.array([154, 156, 152], dtype=np.float32) * (0.22 * elev_t[high_sol, None])

    # Deterministic FBM fields for organic biome/zone/ocean transitions (zero axis-aligned bbox seams)
    zz, xx = np.mgrid[0:H_px, 0:W_px].astype(np.float32)
    fbm_macro = fbm(xx, zz, base_freq=0.016, octaves=3, seed=config.SEED + 901)
    fbm_detail = fbm(xx + 173.0, zz - 91.0, base_freq=0.045, octaves=2, seed=config.SEED + 902)
    fbm_oc_x = fbm(xx + 41.0, zz + 83.0, base_freq=0.015, octaves=3, seed=config.SEED + 903)
    fbm_oc_z = fbm(xx - 129.0, zz + 217.0, base_freq=0.015, octaves=3, seed=config.SEED + 904)

    # K01 West Coast Taiga <-> Birch/Windswept transition (eliminate horizontal cut at Z=560)
    in_k1_trans = (reg == 1) & dry_land & (hy > 64) & (zz >= 505.0) & (zz <= 615.0)
    if np.any(in_k1_trans):
        _, (nz_k1s, nx_k1s) = ndimage.distance_transform_edt((reg != 1) | (~dry_land) | (hy <= 64) | (zz < 560.0), return_indices=True)
        k1_south = rgb[nz_k1s, nx_k1s]
        k1_north = np.where((slope > 3.5)[:, :, None], rgb, np.array([52.0, 94.0, 66.0], dtype=np.float32))
        w_k1 = smoothstep(520.0, 600.0, zz + 32.0 * fbm_macro + 12.0 * fbm_detail)
        k1_blend = k1_north * (1.0 - w_k1[:, :, None]) + k1_south * w_k1[:, :, None]
        rgb[in_k1_trans] = k1_blend[in_k1_trans]

    # Thunder Mountain (reg == 12): organic mountain-elevation & noise-modulated rock/obsidian (no rectangular patch!)
    in_thunder = (reg == 12) & dry_land
    if np.any(in_thunder):
        _, (nz_th, nx_th) = ndimage.distance_transform_edt((reg == 12) | (~dry_land), return_indices=True)
        surr_th = rgb[nz_th, nx_th].copy()
        for ch in range(3):
            surr_th[:, :, ch] = ndimage.gaussian_filter(surr_th[:, :, ch], sigma=8.0)
        r_th = np.hypot((xx - 292.0) / 40.0, (zz - 500.0) / 46.0) + 0.16 * fbm_macro + 0.06 * fbm_detail
        w_th_rad = smoothstep(0.92, 0.42, r_th)
        w_th_elev = smoothstep(128.0, 178.0, hy.astype(np.float32) + 16.0 * fbm_detail)
        w_th = np.where(hy >= 188, 1.0, np.clip(w_th_rad * (0.25 + 0.75 * w_th_elev), 0.0, 1.0))
        rgb[in_thunder] = surr_th[in_thunder] * (1.0 - w_th[in_thunder, None]) + rgb[in_thunder] * w_th[in_thunder, None]

    # Undead Plains silver steppe & dry sinkholes (reg == 13): organic FBM-warped fade into K02/K07 meadows (no square box!)
    in_undead = (reg == 13) & dry_land
    if np.any(in_undead):
        _, (nz_un, nx_un) = ndimage.distance_transform_edt((reg == 13) | (~dry_land), return_indices=True)
        surr_un = rgb[nz_un, nx_un].copy()
        for ch in range(3):
            surr_un[:, :, ch] = ndimage.gaussian_filter(surr_un[:, :, ch], sigma=9.0)
        undead_col = rgb.copy()
        m_hi = in_undead & (hy > 63)
        undead_col[m_hi] = undead_col[m_hi] * 0.45 + np.array([158.0, 164.0, 130.0], dtype=np.float32) * 0.55
        m_sink = in_undead & (hy <= 63)
        undead_col[m_sink] = undead_col[m_sink] * 0.15 + np.array([72.0, 62.0, 54.0], dtype=np.float32) * 0.85
        r_un = np.hypot((xx - 708.0) / 58.0, (zz - 832.0) / 48.0) + 0.18 * fbm_macro + 0.07 * fbm_detail
        w_un = smoothstep(1.02, 0.50, r_un)
        # Keep the 3 limestone sinkholes and soul-soil basins crisp
        is_sinkhole = (hy <= 66) | (tid == T["SOUL_SAND"]) | (tid == T["SOUL_SOIL"])
        w_un = np.where(is_sinkhole, 1.0, w_un)
        rgb[in_undead] = surr_un[in_undead] * (1.0 - w_un[in_undead, None]) + undead_col[in_undead] * w_un[in_undead, None]

    # Night City (reg == 14) warm lantern accents along dry embankments
    in_nc = (reg == 14) & dry_land
    _blend_mask(in_nc, (136, 124, 102), 0.45)

    # W1 Vitrified Rift (reg == 21): dramatic glass veins
    in_w1 = (reg == 21) & dry_land
    _blend_mask(in_w1 & (hy <= 65), (34, 24, 54), 0.70)
    _blend_mask(in_w1 & (hy > 65) & (hy <= 95), (48, 116, 126), 0.55)

    # W3 Great-Tree Deepwood (reg == 23): deep forest canopy & cherry clearing
    in_w3 = (reg == 23) & dry_land
    _blend_mask(in_w3 & (bid != B["cherry_grove"]), (44, 86, 52), 0.65)
    _blend_mask(in_w3 & (bid == B["cherry_grove"]), (214, 136, 166), 0.78)

    # W4 Salt Lake Rim (reg == 24) salt-calcite crust
    _blend_mask((reg == 24) & dry_land, (226, 224, 212), 0.75)

    # Caelum 4 N-S Zones (reg in 41..44): continuous domain-warped latitude transitions (eliminate Z=540, 760, 990 straight seams!)
    in_cae_zones = dry_land & np.isin(reg, [41, 42, 43, 44])
    if np.any(in_cae_zones):
        hy_f = hy.astype(np.float32)
        # Zone 1: Volcanic / Tropical Jungle
        z1_col = np.where(
            (fbm_detail[:, :, None] > 0.05),
            np.array([68.0, 134.0, 62.0], dtype=np.float32),
            np.array([46.0, 112.0, 58.0], dtype=np.float32),
        )
        z1_col = np.where((slope > 4.0)[:, :, None], np.array([112.0, 118.0, 118.0], dtype=np.float32), z1_col)
        z1_col = np.where((hy_f >= 165.0)[:, :, None], np.array([56.0, 60.0, 68.0], dtype=np.float32), z1_col)

        # Zone 2: Caldera Meadows & Sparse Jungle
        z2_col = np.where(
            (fbm_detail[:, :, None] > 0.08),
            np.array([86.0, 138.0, 72.0], dtype=np.float32),
            np.array([90.0, 152.0, 76.0], dtype=np.float32),
        )
        z2_col = np.where((slope > 4.0)[:, :, None], np.array([144.0, 110.0, 96.0], dtype=np.float32), z2_col)
        z2_col = np.where((hy_f >= 125.0)[:, :, None], np.array([62.0, 66.0, 74.0], dtype=np.float32), z2_col)

        # Zone 3: Stratified Plateaus & Grand Canyon sedimentary bands
        band = (hy_f % 9.0) / 9.0
        strata_r = 165.0 + 48.0 * np.sin(band * 2.0 * math.pi)
        strata_g = 86.0 + 36.0 * np.sin(band * 2.0 * math.pi + 0.5)
        strata_b = 54.0 + 18.0 * np.cos(band * 2.0 * math.pi)
        strata = np.stack([strata_r, strata_g, strata_b], axis=-1)
        z3_base = np.where(
            (hy_f >= 135.0)[:, :, None],
            np.array([168.0, 144.0, 86.0], dtype=np.float32),
            np.where(
                (slope > 4.0)[:, :, None],
                np.array([156.0, 72.0, 48.0], dtype=np.float32),
                np.array([184.0, 94.0, 60.0], dtype=np.float32),
            ),
        )
        z3_col = z3_base * 0.45 + strata * 0.55
        z3_col = np.where((hy_f <= 62.0)[:, :, None], np.array([124.0, 60.0, 44.0], dtype=np.float32), z3_col)

        # Zone 4: Southern Ice-Wall Archipelago
        z4_col = np.where(
            (slope > 4.5)[:, :, None],
            np.array([144.0, 162.0, 178.0], dtype=np.float32),
            np.array([224.0, 236.0, 245.0], dtype=np.float32),
        )
        z4_col = np.where((hy_f <= 66.0)[:, :, None], np.array([196.0, 208.0, 218.0], dtype=np.float32), z4_col)

        z_warp = zz + 42.0 * fbm_macro + 14.0 * fbm_detail
        z_warp_snow = zz + 42.0 * fbm_macro + 14.0 * fbm_detail + 0.22 * np.clip(hy_f - 95.0, -40.0, 90.0)
        w12 = smoothstep(498.0, 582.0, z_warp)[:, :, None]
        w23 = smoothstep(710.0, 810.0, z_warp)[:, :, None]
        w34 = smoothstep(944.0, 1036.0, z_warp_snow)[:, :, None]

        cae_col = z1_col * (1.0 - w12) + z2_col * w12
        cae_col = cae_col * (1.0 - w23) + z3_col * w23
        cae_col = cae_col * (1.0 - w34) + z4_col * w34

        # Preserve sandy beaches on Caelum Zones 1-3 coast
        cae_beach = (tid == T["BEACHES"]) & (hy_f <= 64.0) & (w34[:, :, 0] < 0.5)
        cae_col[cae_beach] = np.array([214.0, 200.0, 152.0], dtype=np.float32)

        rgb[in_cae_zones] = cae_col[in_cae_zones]

    # W6 Caldera outer square skirt (reg == 26): fade basalt corners smoothly into Caelum Zone 2
    in_w6 = (reg == 26) & dry_land
    if np.any(in_w6):
        _, (nz_w6, nx_w6) = ndimage.distance_transform_edt((reg == 26) | (~dry_land), return_indices=True)
        surr_w6 = rgb[nz_w6, nx_w6].copy()
        for ch in range(3):
            surr_w6[:, :, ch] = ndimage.gaussian_filter(surr_w6[:, :, ch], sigma=8.0)
        r_w6_warp = np.hypot((xx - 1478.0) / 52.0, (zz - 715.0) / 54.0) + 0.12 * fbm_macro + 0.05 * fbm_detail
        w_w6 = np.where(hy >= 135, 1.0, smoothstep(1.22, 0.90, r_w6_warp))
        rgb[in_w6] = surr_w6[in_w6] * (1.0 - w_w6[in_w6, None]) + rgb[in_w6] * w_w6[in_w6, None]

    # Snow / Frost cap for non-Caelum peaks (Thunder Mountain Y>=218; Ashveil frost == 0)
    snow_land = dry_land & (frost == 1) & (~np.isin(reg, [41, 42, 43, 44]))
    _blend_mask(snow_land & (slope <= 4.5), (226, 238, 246), 0.85)
    _blend_mask(snow_land & (slope > 4.5), (144, 162, 178), 0.75)

    # ------------------------------------------------------------------
    # 2. Ashveil (reg == 50 or reg == 27) — Emerald Plains + Cliff + W7 Grid
    # ------------------------------------------------------------------
    in_ash = ((reg == 50) | (reg == 27)) & dry_land
    ash_meadow = in_ash & (bid == B["meadow"])
    ash_plains = in_ash & (bid == B["plains"])
    ash_sun = in_ash & (bid == B["sunflower_plains"])
    ash_flw = in_ash & (bid == B["flower_forest"])
    rgb[ash_meadow] = np.array([72, 154, 72], dtype=np.float32)
    rgb[ash_plains] = np.array([86, 166, 78], dtype=np.float32)
    rgb[ash_sun] = np.array([104, 178, 74], dtype=np.float32)
    rgb[ash_flw] = np.array([64, 144, 72], dtype=np.float32)
    # Sheer perimeter cliff rim (ANDESITE) — keep slightly mossy slate-green so Ashveil stays emerald
    ash_cliff = in_ash & (tid == T["ANDESITE"])
    rgb[ash_cliff] = np.array([94, 122, 92], dtype=np.float32)
    # W7 40px orthogonal drainage ditches (BARE_GRASS): subtle warm olive-green geometric lines
    ash_ditch = in_ash & (tid == T["BARE_GRASS"])
    rgb[ash_ditch] = np.array([116, 170, 68], dtype=np.float32)

    # ------------------------------------------------------------------
    # 3. Multi-Stop Ocean Bathymetry (guaranteeing B - R > 5 on >= 95% ocean)
    # ------------------------------------------------------------------
    if np.any(ocean_mask):
        depth = np.clip((config.SEA_LEVEL - hy).astype(np.float32), 0.0, 48.0) / 48.0  # 0=shallow, 1=abyss
        # Multi-stop gradient: shallow #4aa2b4 -> shelf #307896 -> mid #21587d -> deep #173f64 -> abyssal #0f2946
        stops = np.array([0.0, 0.18, 0.42, 0.72, 1.0], dtype=np.float32)
        c_r = np.array([74, 48, 33, 23, 15], dtype=np.float32)
        c_g = np.array([162, 120, 88, 63, 41], dtype=np.float32)
        c_b = np.array([180, 150, 125, 100, 70], dtype=np.float32)
        oc_r = np.interp(depth, stops, c_r)
        oc_g = np.interp(depth, stops, c_g)
        oc_b = np.interp(depth, stops, c_b)
        oc_rgb = np.stack([oc_r, oc_g, oc_b], axis=-1)
        rgb[ocean_mask] = oc_rgb[ocean_mask]

        # Domain-warped + wide normalized Gaussian ocean biome tints (zero rectangular Razor Reef / Abyssal Trench / X=1265 seams!)
        _, (near_oz, near_ox) = ndimage.distance_transform_edt(~ocean_mask, return_indices=True)
        wx_f = np.clip(np.rint(xx + 32.0 * fbm_oc_x), 0, W_px - 1).astype(np.int32)
        wz_f = np.clip(np.rint(zz + 32.0 * fbm_oc_z), 0, H_px - 1).astype(np.int32)
        sz_oc = near_oz[wz_f, wx_f]
        sx_oc = near_ox[wz_f, wx_f]
        bid_oc = bid[sz_oc, sx_oc]

        oc_tint = np.zeros((H_px, W_px, 3), dtype=np.float32)
        oc_weight = np.zeros((H_px, W_px), dtype=np.float32)

        cold_sea = ocean_mask & (bid_oc == B["cold_ocean"])
        oc_tint[cold_sea] = np.array([22, 60, 102], dtype=np.float32)
        oc_weight[cold_sea] = 0.34

        # Abyssal Trench: sinuous warped deep-cold current
        trench_z_c = 315.0 + 18.0 * fbm_oc_z + 6.0 * fbm_detail
        trench_r = np.hypot((xx - 1105.0) / 165.0, (zz - trench_z_c) / 46.0) + 0.22 * fbm_oc_x
        trench_w = np.where(ocean_mask, smoothstep(1.22, 0.45, trench_r) * 0.42, 0.0)
        m_tr = trench_w > 0.01
        oc_tint[m_tr] = np.array([18, 48, 88], dtype=np.float32)
        oc_weight[m_tr] = np.maximum(oc_weight[m_tr], trench_w[m_tr])

        # Razor Reef: organic warped turquoise coral shoal around (1182, 820)
        reef_r = np.hypot((xx - 1182.0) / 72.0, (zz - 820.0) / 110.0) + 0.28 * fbm_oc_x + 0.14 * fbm_oc_z + 0.08 * fbm_detail
        reef_w = np.where(ocean_mask, smoothstep(1.18, 0.45, reef_r) * 0.72, 0.0)
        m_rf = reef_w > 0.01
        oc_tint[m_rf] = np.array([72, 192, 186], dtype=np.float32)
        oc_weight[m_rf] = np.maximum(oc_weight[m_rf], reef_w[m_rf])

        # Southern Caelum deep_frozen_ocean & drift ice: sweeping polar front curving diagonally across SE sea
        x_front = 1250.0 - 0.18 * (zz - 1010.0) + 65.0 * fbm_oc_x + 18.0 * fbm_detail
        w_frz_x = smoothstep(x_front - 65.0, x_front + 65.0, xx)
        w_frz_z = smoothstep(940.0, 1045.0, zz + 48.0 * fbm_oc_z + 14.0 * fbm_detail)
        w_frz_sea = np.where(ocean_mask, w_frz_x * w_frz_z, 0.0)
        w_frz_ice = np.where(ocean_mask, w_frz_x * smoothstep(978.0, 1078.0, zz + 48.0 * fbm_oc_z + 14.0 * fbm_detail), 0.0)
        m_fs = w_frz_sea > 0.01
        oc_tint[m_fs] = np.array([58, 114, 162], dtype=np.float32) * (1.0 - w_frz_ice[m_fs, None]) + np.array([116, 166, 212], dtype=np.float32) * w_frz_ice[m_fs, None]
        oc_weight[m_fs] = np.maximum(oc_weight[m_fs], 0.42 * w_frz_sea[m_fs] + 0.16 * w_frz_ice[m_fs])

        # Normalized Gaussian feathering strictly inside ocean_mask (wide sigma=22 px)
        oc_f = ocean_mask.astype(np.float32)
        den_oc = ndimage.gaussian_filter(oc_f, sigma=22.0) + 1e-6
        for ch in range(3):
            oc_tint[:, :, ch] = ndimage.gaussian_filter(oc_tint[:, :, ch] * oc_f, sigma=22.0) / den_oc
        oc_weight = ndimage.gaussian_filter(oc_weight * oc_f, sigma=22.0) / den_oc
        rgb[ocean_mask] = rgb[ocean_mask] * (1.0 - oc_weight[ocean_mask, None]) + oc_tint[ocean_mask] * oc_weight[ocean_mask, None]

        # Subtle bathymetric contour lines every 8 blocks of depth
        contour_sea = ocean_mask & (((config.SEA_LEVEL - hy) % 8) == 0) & (hy < config.SEA_LEVEL - 2)
        rgb[contour_sea] *= 0.88

    # Feather remaining internal biome transitions on dry land
    # while preserving W1..W7, Night City, Ashveil, rivers, and all 3D hillshade/slope relief!
    feather_land = dry_land & (~np.isin(reg, [14, 21, 22, 23, 24, 25, 26, 27, 50]))
    if np.any(feather_land):
        seam = np.zeros((H_px, W_px), dtype=bool)
        seam[:, :-1] |= feather_land[:, :-1] & feather_land[:, 1:] & ((bid[:, :-1] != bid[:, 1:]) | (reg[:, :-1] != reg[:, 1:]))
        seam[:-1, :] |= feather_land[:-1, :] & feather_land[1:, :] & ((bid[:-1, :] != bid[1:, :]) | (reg[:-1, :] != reg[1:, :]))
        seam_band = feather_land & ndimage.binary_dilation(seam, structure=np.ones((23, 23), dtype=bool))
        fl_f = feather_land.astype(np.float32)
        den_fl = ndimage.gaussian_filter(fl_f, sigma=11.0) + 1e-6
        land_soft = np.empty_like(rgb)
        for ch in range(3):
            land_soft[:, :, ch] = ndimage.gaussian_filter(rgb[:, :, ch] * fl_f, sigma=11.0) / den_fl
        blend_w = ndimage.gaussian_filter(seam_band.astype(np.float32), sigma=5.5) * 0.80
        blend_w = np.where(feather_land, blend_w, 0.0)
        rgb = rgb * (1.0 - blend_w[:, :, None]) + land_soft * blend_w[:, :, None]

    # ------------------------------------------------------------------
    # 4. Inland Hydrology Multi-Stop Colors (water_y > hy & water_y > 62)
    # ------------------------------------------------------------------
    # Default rivers & Lacus Speculum
    _blend_mask(wet_inland, (54, 152, 202), 0.92)
    _blend_mask(wet_inland & (reg == 34), (50, 158, 212), 0.95)  # Lacus Speculum
    _blend_mask(wet_inland & (bid == B["frozen_river"]), (126, 198, 232), 0.95)
    # Marsh wet channels
    _blend_mask(wet_inland & (reg == 10), (60, 112, 108), 0.92)  # Great Marsh
    _blend_mask(wet_inland & (reg == 11), (74, 92, 114), 0.92)   # Rot Marsh
    _blend_mask(wet_inland & (reg == 14), (52, 126, 164), 0.95)  # Night City canals
    # Wonders inland water
    _blend_mask(wet_inland & (reg == 22), (96, 216, 228), 0.95)  # W2 3-tier cascades (132/108/86)
    _blend_mask(wet_inland & (reg == 24), (156, 218, 224), 0.95) # W4 White Salt Lake (69)
    _blend_mask(wet_inland & (reg == 26), (44, 146, 172), 0.95)  # W6 Caldera Sea (72)
    _blend_mask(wet_inland & (reg == 27), (44, 130, 174), 0.95)  # W7 Mirror Lakes (96, 102)

    # ------------------------------------------------------------------
    # 5. Apply Hillshading, Slope Darkening, & Micro-Relief Contrast
    # ------------------------------------------------------------------
    # Land lighting factor centered ~1.0 (range ~0.58..1.25)
    shade_land = 0.64 + 0.54 * hillshade
    slope_dark = 1.0 - 0.24 * np.clip(slope / 6.5, 0.0, 1.0)
    crest_boost = np.where((hy >= 130) & (micro_relief > 0.15) & dry_land, 0.06 * micro_relief, 0.0)

    # Extra subtle terrace contrast inside W7 (95px concentric terraces) so geometric pattern reads cleanly
    w7_relief = np.where((reg == 27) & dry_land, 0.09 * micro_relief, 0.0)

    light_land = np.clip(shade_land * slope_dark + crest_boost + w7_relief, 0.42, 1.24)
    light_ocean = np.clip(0.84 + 0.24 * hillshade, 0.72, 1.12)
    light_water = np.clip(0.92 + 0.12 * hillshade, 0.85, 1.06)

    light = np.where(ocean_mask, light_ocean, np.where(wet_inland, light_water, light_land))
    rgb = np.clip(rgb * light[:, :, None], 0.0, 255.0)

    # Coastal shoreline crisp edge (1px warm rim where land meets ocean)
    coast_rim = dry_land & ndimage.binary_dilation(ocean_mask, structure=np.ones((3, 3), dtype=bool))
    rgb[coast_rim] *= 0.82

    img_arr = np.rint(rgb).astype(np.uint8)
    assert img_arr.shape == (H_px, W_px, 3)
    return Image.fromarray(img_arr, mode="RGB")


# ---------------------------------------------------------------------------
# Module 2: continents-v2-map.png (1800x1280 RGB Cartographic Atlas)
# ---------------------------------------------------------------------------
def _find_diagonal_crossings(
    poly: list[list[int]], hy: np.ndarray, wy: np.ndarray
) -> list[tuple[float, float, float, float]]:
    """Find exact diagonal wet crossings along trunk_road.polyline with unit tangent."""
    crossings: list[tuple[float, float, float, float]] = []
    for (x0, z0), (x1, z1) in zip(poly[:-1], poly[1:]):
        steps = max(abs(x1 - x0), abs(z1 - z0), 1)
        for s in range(steps):
            t0, t1 = s / steps, (s + 1) / steps
            ax, az = int(round(x0 + (x1 - x0) * t0)), int(round(z0 + (z1 - z0) * t0))
            bx, bz = int(round(x0 + (x1 - x0) * t1)), int(round(z0 + (z1 - z0) * t1))
            if ax != bx and az != bz:
                w1 = wy[az, bx] > hy[az, bx]
                w2 = wy[bz, ax] > hy[bz, ax]
                if w1 and w2:
                    dx, dz = float(bx - ax), float(bz - az)
                    mag = math.hypot(dx, dz) or 1.0
                    crossings.append(((ax + bx) * 0.5, (az + bz) * 0.5, dx / mag, dz / mag))
    return crossings


def _draw_dashed_line(
    draw: ImageDraw.ImageDraw,
    p0: tuple[float, float],
    p1: tuple[float, float],
    fill: tuple[int, int, int, int],
    width: int = 2,
    dash_on: float = 8.0,
    dash_off: float = 6.0,
) -> None:
    x0, y0 = p0
    x1, y1 = p1
    dist = math.hypot(x1 - x0, y1 - y0)
    if dist < 1.0:
        return
    ux, uy = (x1 - x0) / dist, (y1 - y0) / dist
    pos = 0.0
    step = dash_on + dash_off
    while pos < dist:
        end = min(pos + dash_on, dist)
        draw.line(
            [(x0 + ux * pos, y0 + uy * pos), (x0 + ux * end, y0 + uy * end)],
            fill=fill,
            width=width,
        )
        pos += step


def _draw_curved_arrow(
    draw: ImageDraw.ImageDraw,
    pts: list[tuple[float, float]],
    color: tuple[int, int, int, int],
    width: int = 3,
    head_len: float = 11.0,
) -> None:
    if len(pts) < 2:
        return
    draw.line(pts, fill=color, width=width, joint="curve")
    x0, y0 = pts[-2]
    x1, y1 = pts[-1]
    ang = math.atan2(y1 - y0, x1 - x0)
    a1 = ang + math.radians(150)
    a2 = ang - math.radians(150)
    p_left = (x1 + head_len * math.cos(a1), y1 + head_len * math.sin(a1))
    p_right = (x1 + head_len * math.cos(a2), y1 + head_len * math.sin(a2))
    draw.polygon([(x1, y1), p_left, p_right], fill=color)


def _draw_compass_rose(
    draw: ImageDraw.ImageDraw,
    cx: float,
    cy: float,
    radius: float,
    font_en: ImageFont.ImageFont,
) -> None:
    # Subtle dark backdrop disk so compass reads sharply over ocean
    draw.ellipse(
        [cx - radius - 16, cy - radius - 16, cx + radius + 16, cy + radius + 16],
        fill=(14, 34, 54, 175),
        outline=(212, 184, 118, 220),
        width=2,
    )
    draw.ellipse(
        [cx - radius * 0.72, cy - radius * 0.72, cx + radius * 0.72, cy + radius * 0.72],
        outline=(180, 162, 114, 160),
        width=1,
    )
    # 4 minor points (NE, SE, SW, NW)
    r_min = radius * 0.68
    r_in = radius * 0.22
    for deg in (45, 135, 225, 315):
        a = math.radians(deg)
        tip = (cx + r_min * math.sin(a), cy - r_min * math.cos(a))
        al = math.radians(deg - 45)
        ar = math.radians(deg + 45)
        pl = (cx + r_in * math.sin(al), cy - r_in * math.cos(al))
        pr = (cx + r_in * math.sin(ar), cy - r_in * math.cos(ar))
        draw.polygon([(cx, cy), pl, tip], fill=(176, 152, 98, 220))
        draw.polygon([(cx, cy), tip, pr], fill=(96, 86, 62, 220))

    # 4 cardinal points (N, E, S, W)
    for idx, deg in enumerate((0, 90, 180, 270)):
        a = math.radians(deg)
        tip = (cx + radius * math.sin(a), cy - radius * math.cos(a))
        al = math.radians(deg - 45)
        ar = math.radians(deg + 45)
        pl = (cx + r_in * math.sin(al), cy - r_in * math.cos(al))
        pr = (cx + r_in * math.sin(ar), cy - r_in * math.cos(ar))
        fill_bright = (248, 214, 122, 250) if idx == 0 else (232, 214, 168, 240)
        draw.polygon([(cx, cy), pl, tip], fill=fill_bright)
        draw.polygon([(cx, cy), tip, pr], fill=(120, 104, 70, 240))

    draw.ellipse([cx - 4, cy - 4, cx + 4, cy + 4], fill=(252, 238, 192, 255), outline=(28, 24, 18, 255))
    for lbl, dx, dy in [("N", 0, -radius - 11), ("S", 0, radius + 10), ("E", radius + 11, 0), ("W", -radius - 12, 0)]:
        draw.text(
            (cx + dx, cy + dy),
            lbl,
            font=font_en,
            fill=(252, 232, 168, 255) if lbl == "N" else (228, 218, 190, 245),
            anchor="mm",
            stroke_width=2,
            stroke_fill=(12, 24, 38, 255),
        )


def render_map_png(terrain_img: Image.Image, bundle: dict[str, Any]) -> Image.Image:
    """Layer cartographic fantasy atlas onto continents-v2-terrain.png (1800x1280 RGB)."""
    hy = bundle["height_y"]
    wy = bundle["water_y"]
    kg = bundle["kingdom_grid"]
    loc_doc = bundle["loc_doc"]
    locs = loc_doc["locations"]
    by_id = {l["id"]: l for l in locs}
    H_px, W_px = hy.shape

    base = terrain_img.convert("RGB")
    arr = np.asarray(base, dtype=np.float32).copy()

    # 1. Very subtle translucent kingdom wash (K01=0.04 so dry pixels stay B-R<=15; fade gently at kg==0 wilds)
    land = hy > config.SEA_LEVEL
    for k_code, meta in config.KINGDOM_METADATA.items():
        knum = meta["num"]
        mask = (kg == knum) & land
        if not np.any(mask):
            continue
        kr, kg_c, kb = _hex_to_rgb(meta["color"])
        alpha = 0.04 if k_code == "K01" else (0.075 if k_code == "K06" else 0.095)
        # Soften only across kg==0 wilds edges; keep crisp at inter-kingdom borders
        soft_k = ndimage.gaussian_filter(mask.astype(np.float32), sigma=7.0)
        can_wash = ((kg == knum) | (kg == 0)) & land
        alpha_map = np.where(mask, alpha, np.where(can_wash, soft_k * alpha * 0.65, 0.0))
        # Fade gently near wilds inside kg==knum as well
        near_wild = mask & ndimage.binary_dilation((kg == 0) & land, structure=np.ones((15, 15), dtype=bool))
        alpha_map = np.where(near_wild, soft_k * alpha, alpha_map)
        w_m = alpha_map > 1e-4
        arr[w_m, 0] = arr[w_m, 0] * (1.0 - alpha_map[w_m]) + kr * alpha_map[w_m]
        arr[w_m, 1] = arr[w_m, 1] * (1.0 - alpha_map[w_m]) + kg_c * alpha_map[w_m]
        arr[w_m, 2] = arr[w_m, 2] * (1.0 - alpha_map[w_m]) + kb * alpha_map[w_m]

    # 2. Smooth natural-barrier kingdom borders (strictly inter_edge where two kingdoms 1..7 meet;
    #    ZERO rectangular/boxy border strokes around kg==0 wilds such as reg in (12, 13))
    k_pos = kg > 0
    inter_v = k_pos[:, :-1] & k_pos[:, 1:] & (kg[:, :-1] != kg[:, 1:])
    inter_h = k_pos[:-1, :] & k_pos[1:, :] & (kg[:-1, :] != kg[1:, :])
    inter_edge = np.zeros((H_px, W_px), dtype=bool)
    inter_edge[:, :-1] |= inter_v
    inter_edge[:, 1:] |= inter_v
    inter_edge[:-1, :] |= inter_h
    inter_edge[1:, :] |= inter_h

    # Dilate for clean casing + parchment core (readable at both 1800x1280 and 360x256!)
    casing_mask = ndimage.binary_dilation(inter_edge, structure=np.ones((5, 5), dtype=bool))
    core_mask = ndimage.binary_dilation(inter_edge, structure=np.ones((3, 3), dtype=bool))

    # Composite borders onto array
    arr[casing_mask, :3] = arr[casing_mask, :3] * 0.20 + np.array([24, 28, 30], dtype=np.float32) * 0.80
    arr[core_mask, :3] = arr[core_mask, :3] * 0.12 + np.array([242, 222, 162], dtype=np.float32) * 0.88

    canvas = Image.fromarray(np.clip(np.rint(arr), 0, 255).astype(np.uint8), mode="RGB").convert("RGBA")
    overlay = Image.new("RGBA", (W_px, H_px), (0, 0, 0, 0))
    draw = ImageDraw.Draw(overlay)

    # 3. Ocean Currents & Storm/Reef Hazard Contours (strictly blue/cyan so ocean B-R > 5 holds!)
    # Maelstrom concentric storm swirls (1135..1230, 450..690)
    mcx, mcy = 1182, 570
    for rad in (22, 38, 56, 76):
        bbox = [mcx - rad * 0.72, mcy - rad * 1.25, mcx + rad * 0.72, mcy + rad * 1.25]
        draw.arc(bbox, start=15, end=155, fill=(108, 182, 232, 165), width=2)
        draw.arc(bbox, start=195, end=335, fill=(94, 168, 222, 155), width=2)

    # Razor-Reef hazard boundary & shoal rings (1120..1245, 720..920)
    for rx_r, rz_r in [(1182, 820), (1162, 775), (1205, 868)]:
        for r_ring in (24, 42):
            draw.arc(
                [rx_r - r_ring, rz_r - r_ring * 1.1, rx_r + r_ring, rz_r + r_ring * 1.1],
                start=0, end=359,
                fill=(92, 218, 214, 155), width=2,
            )

    # Abyssal Trench smooth elliptical contour (950..1260, 272..358)
    draw.arc([948, 276, 1262, 354], start=10, end=170, fill=(82, 148, 214, 165), width=2)
    draw.arc([948, 276, 1262, 354], start=190, end=350, fill=(82, 148, 214, 165), width=2)

    # Curved Ocean Current Arrows (Northern Abyssal Trench + Solaris-Caelum passage)
    currents = [
        [(830, 315), (920, 304), (1020, 306), (1125, 316), (1235, 330)],
        [(990, 336), (1095, 340), (1205, 355), (1285, 385)],
        [(1125, 425), (1145, 485), (1142, 555), (1125, 625)],
        [(1235, 435), (1252, 515), (1256, 605), (1245, 695)],
        [(1130, 720), (1125, 815), (1145, 905), (1195, 975)],
        [(1242, 965), (1228, 875), (1228, 785), (1245, 705)],
    ]
    for c_pts in currents:
        _draw_curved_arrow(draw, c_pts, (124, 208, 238, 175), width=3, head_len=11.0)

    # 4. Planned Routes (dashed paths connecting intra-kingdom MSTs + inter-kingdom passes)
    for src_id, dst_id in loc_doc.get("planned_routes", []):
        if src_id in by_id and dst_id in by_id:
            a, b = by_id[src_id], by_id[dst_id]
            _draw_dashed_line(
                draw,
                (a["x"], a["z"]),
                (b["x"], b["z"]),
                (242, 224, 174, 175),
                width=2,
                dash_on=7,
                dash_off=5,
            )

    # 5. Trunk Road (1,112.37 px) with dark umber casing + warm royal gold + 16 bridge/ford ticks
    trunk_poly = loc_doc["trunk_road"]["polyline"]
    trunk_pts = [(float(p[0]), float(p[1])) for p in trunk_poly]
    draw.line(trunk_pts, fill=(40, 28, 18, 240), width=7, joint="curve")
    draw.line(trunk_pts, fill=(246, 206, 102, 250), width=4, joint="curve")

    crossings = _find_diagonal_crossings(trunk_poly, hy, wy)
    for cx, cz, tx, tz in crossings:
        px, pz = -tz, tx  # unit perpendicular
        # Stone bridge casing + pale timber deck
        draw.line([(cx - px * 6.0, cz - pz * 6.0), (cx + px * 6.0, cz + pz * 6.0)], fill=(34, 38, 42, 250), width=4)
        draw.line([(cx - px * 4.5, cz - pz * 4.5), (cx + px * 4.5, cz + pz * 4.5)], fill=(236, 226, 198, 255), width=2)

    # 6. Tiered Location Pins
    def _diamond(cx: float, cy: float, r: float, fill: tuple[int, int, int, int], outline: tuple[int, int, int, int]) -> None:
        pts = [(cx, cy - r), (cx + r, cy), (cx, cy + r), (cx - r, cy)]
        draw.polygon(pts, fill=fill, outline=outline)

    def _star(cx: float, cy: float, r_out: float, r_in: float, fill: tuple[int, int, int, int], outline: tuple[int, int, int, int]) -> None:
        pts = []
        for i in range(10):
            ang = math.radians(-90 + i * 36)
            r = r_out if i % 2 == 0 else r_in
            pts.append((cx + r * math.cos(ang), cy + r * math.sin(ang)))
        draw.polygon(pts, fill=fill, outline=outline)

    # Draw in painter's order: dungeons (F..OVERRANK) -> villages -> cities/ports/borders -> sanctuaries/wonders -> metropolises -> capitals
    order_key = {
        "dungeon": 1,
        "village": 2, "npc_hub": 2, "arena_entry": 2, "boss_spawn": 2,
        "river": 3, "inland_lake": 3, "ridge": 3, "ocean_hazard": 3, "hazard": 3, "district": 3,
        "city": 4, "port": 4, "border": 4, "landing": 4,
        "metropolis": 5, "continent": 5,
        "wonder": 6, "sanctuary": 6, "landmark": 6,
        "capital": 7,
    }
    for loc in sorted(locs, key=lambda l: order_key.get(l["type"], 2)):
        x, z = float(loc["x"]), float(loc["z"])
        t = loc["type"]
        ink = (18, 22, 24, 255)
        if t == "dungeon":
            rk = loc.get("rank", "F")
            r = 5.5 if rk in ("OVERRANK", "SSS") else (4.2 if rk in ("SS", "S") else 3.0)
            col = (255, 92, 86, 250) if rk in ("OVERRANK", "SSS") else (228, 102, 92, 235)
            draw.ellipse([x - r, z - r, x + r, z + r], fill=col, outline=ink, width=1)
        elif t == "capital":
            _star(x, z, 10.0, 4.5, (255, 222, 104, 255), ink)
        elif t in ("metropolis", "continent"):
            r = 6.5
            draw.ellipse([x - r, z - r, x + r, z + r], fill=(246, 186, 86, 255), outline=ink, width=2)
        elif t == "wonder":
            _diamond(x, z, 7.5, (108, 238, 246, 255), ink)
        elif t == "sanctuary":
            _diamond(x, z, 6.5, (218, 154, 255, 255), ink)
        elif t == "landmark":
            _diamond(x, z, 6.5, (126, 232, 250, 255), ink)
        elif t in ("city", "port", "border", "landing"):
            r = 5.0
            draw.ellipse([x - r, z - r, x + r, z + r], fill=(244, 234, 198, 250), outline=ink, width=2)
        elif t in ("hazard", "ocean_hazard", "district"):
            r = 5.5
            draw.ellipse([x - r, z - r, x + r, z + r], fill=(246, 152, 74, 245), outline=ink, width=2)
        elif loc["id"] == "test-hamlet":
            r = 6.0
            draw.ellipse([x - r, z - r, x + r, z + r], fill=(140, 245, 148, 255), outline=ink, width=2)
        else:
            r = 3.5
            draw.ellipse([x - r, z - r, x + r, z + r], fill=(214, 224, 186, 240), outline=ink, width=1)

    # 7. Cartographic Frame, Compass Rose, 1:32 Scale Bar & Legend Chrome
    # Double-line brass frame inside 6..12 px perimeter (all in ocean)
    draw.rectangle([5, 5, W_px - 6, H_px - 6], outline=(28, 36, 44, 240), width=4)
    draw.rectangle([7, 7, W_px - 8, H_px - 8], outline=(218, 192, 126, 235), width=2)
    draw.rectangle([13, 13, W_px - 14, H_px - 14], outline=(182, 160, 108, 165), width=1)

    font_title_ko = _load_font(KO_FONT_CANDIDATES, 38)
    font_title_en = _load_font(EN_SERIF_CANDIDATES, 18)
    font_p1 = _load_font(KO_FONT_CANDIDATES, 19)
    font_p2 = _load_font(KO_FONT_CANDIDATES, 14)
    font_p3 = _load_font(KO_FONT_CANDIDATES, 12)
    font_compass = _load_font(EN_SERIF_CANDIDATES, 16)
    font_ui = _load_font(KO_FONT_CANDIDATES, 13)
    font_ui_sm = _load_font(KO_FONT_CANDIDATES, 11)

    _draw_compass_rose(draw, 1712, 92, 42, font_compass)

    # Map Header Cartouche (top-left ocean)
    draw.rounded_rectangle([24, 22, 415, 92], radius=8, fill=(14, 34, 52, 195), outline=(212, 184, 118, 220), width=2)
    draw.text((38, 32), "에르데아 세 대륙 아틀라스 v2", font=font_p1, fill=(252, 232, 166, 255), stroke_width=2, stroke_fill=(10, 18, 26, 255))
    draw.text((38, 58), "ERDEA · 1:32 (57,600×40,960b) · 1800×1280", font=font_ui_sm, fill=(192, 222, 238, 245))

    # 1:32 Scale Bar (bottom-left ocean)
    sb_x, sb_y = 32, 1206
    draw.rounded_rectangle([sb_x - 10, sb_y - 26, sb_x + 252, sb_y + 42], radius=6, fill=(14, 34, 52, 195), outline=(196, 172, 114, 200), width=1)
    draw.text((sb_x, sb_y - 20), "축척 1:32  (100 px = 3,200 블록)", font=font_ui_sm, fill=(242, 226, 176, 255))
    # 200 px total bar divided into four 50 px alternating segments
    for seg in range(4):
        sx0 = sb_x + seg * 50
        col = (244, 228, 180, 250) if seg % 2 == 0 else (34, 48, 62, 250)
        draw.rectangle([sx0, sb_y, sx0 + 50, sb_y + 9], fill=col, outline=(228, 204, 144, 255), width=1)
    for tick_x, lbl in [(0, "0"), (50, "1.6k"), (100, "3.2k"), (200, "6.4k b")]:
        draw.text((sb_x + tick_x, sb_y + 14), lbl, font=font_ui_sm, fill=(214, 230, 242, 245))

    # Compact Legend Box (SW ocean, bottom-left above scale bar)
    leg_x0, leg_y0 = 32, 1020
    draw.rounded_rectangle([leg_x0 - 10, leg_y0 - 8, leg_x0 + 200, leg_y0 + 146], radius=6, fill=(14, 34, 52, 195), outline=(196, 172, 114, 190), width=1)
    leg_items = [
        ("capital", "수도 (Capital)", (255, 222, 104, 255)),
        ("metro", "대도시 / 솔샘뜰", (246, 186, 86, 255)),
        ("wonder", "7대 신비 비경 (W1..W7)", (108, 238, 246, 255)),
        ("sanc", "성소 · 제단 (Sanctuary)", (218, 154, 255, 255)),
        ("dung", "던전 (OVERRANK~F)", (246, 98, 90, 255)),
        ("road", "대간선로 / 계획 도로", (246, 206, 102, 255)),
    ]
    for idx, (kind, label, col) in enumerate(leg_items):
        ly = leg_y0 + 10 + idx * 22
        lx = leg_x0 + 8
        if kind == "capital":
            _star(lx, ly, 6.0, 2.8, col, (18, 22, 24, 255))
        elif kind in ("wonder", "sanc"):
            _diamond(lx, ly, 5.5, col, (18, 22, 24, 255))
        elif kind == "road":
            draw.line([(lx - 7, ly), (lx + 7, ly)], fill=col, width=3)
        else:
            draw.ellipse([lx - 4.5, ly - 4.5, lx + 4.5, ly + 4.5], fill=col, outline=(18, 22, 24, 255))
        draw.text((lx + 16, ly), label, font=font_ui_sm, fill=(232, 236, 232, 250), anchor="lm")

    # 8. Continent Titles (large & sharp for both 1800x1280 and 360x256 wall map!)
    # Placed so Ashveil title sits in ocean just north or golden ink inside Ashveil (ZERO white pixels in Ashveil!)
    continent_titles = [
        (465, 978, "솔라리스", "SOLARIS · 7 KINGDOMS", (255, 230, 146, 255)),
        (1612, 578, "카엘룸", "CAELUM", (255, 230, 146, 255)),
        (940, 26, "애쉬벨 · ASHVEIL", "", (255, 230, 146, 255)),
    ]
    occ = np.zeros((H_px, W_px), dtype=bool)
    # Reserve chrome regions and major pin footprints from label collisions
    occ[0:155, 1645:1800] = True   # Compass rose
    occ[18:96, 20:420] = True      # Title cartouche
    occ[1010:1255, 20:290] = True  # Legend & scale bar
    for l in locs:
        if l["type"] in ("capital", "wonder", "sanctuary", "metropolis", "continent", "hazard", "ocean_hazard") or l.get("rank") in ("OVERRANK", "SSS") or l["id"] == "test-hamlet":
            px_i, pz_i = int(l["x"]), int(l["z"])
            occ[max(0, pz_i - 8):min(H_px, pz_i + 9), max(0, px_i - 8):min(W_px, px_i + 9)] = True

    for tx, ty, ko_t, en_t, col in continent_titles:
        draw.text((tx, ty), ko_t, font=font_title_ko, fill=col, anchor="mm", stroke_width=4, stroke_fill=(14, 22, 28, 255))
        if en_t:
            draw.text((tx, ty + 24), en_t, font=font_title_en, fill=(224, 212, 174, 245), anchor="mm", stroke_width=3, stroke_fill=(14, 22, 28, 255))
        # Mark approximate occupancy box
        x0, x1 = max(0, int(tx - 125)), min(W_px, int(tx + 125))
        y0, y1 = max(0, int(ty - 24)), min(H_px, int(ty + (36 if en_t else 22)))
        occ[y0:y1, x0:x1] = True

    # 9. Non-overlapping Greedy Label Placer
    label_specs: list[tuple[int, str, float, float, ImageFont.ImageFont, tuple[int, int, int, int]]] = []

    # Priority 1: 7 Capitals, 솔샘뜰, Ocean Hazards, Caelum Landfall
    for lid in ("k01-capital-1", "k02-capital-1", "k03-capital-1", "k04-capital-1", "k05-capital-1", "k06-capital-1", "k07-capital-1"):
        l = by_id[lid]
        label_specs.append((1, l["name"], l["x"], l["z"], font_p1, (255, 232, 148, 255)))
    sh = by_id["test-hamlet"]
    label_specs.append((1, "솔샘뜰 (솔레이유)", sh["x"], sh["z"], font_p1, (166, 250, 172, 255)))
    for lid in ("ocean-maelstrom", "ocean-razor-reef", "ocean-abyssal-trench"):
        l = by_id[lid]
        label_specs.append((1, l["name"], l["x"], l["z"], font_p2, (152, 226, 248, 255)))

    # Priority 2: 7 Wonders, 5 Wilds, Lacus Speculum, Story Sanctuaries, Ashveil Landings
    for l in locs:
        if l["type"] == "wonder":
            short_n = l["name"].split("&")[0].strip()
            label_specs.append((2, short_n, l["x"], l["z"], font_p2, (132, 242, 250, 255)))
        elif l["type"] in ("hazard", "district"):
            label_specs.append((2, l["name"], l["x"], l["z"], font_p2, (255, 192, 118, 255)))
    for lid, lbl in [
        ("sanctuary-death-counter", "사망 카운터 성소"),
        ("sanctuary-central-altar", "중앙 소환 제단"),
        ("caelum-landfall", "카엘룸 상륙"),
        ("lacus-speculum", "별거울 호수"),
        ("ashveil-landing-west", "남서 상륙로"),
        ("ashveil-landing-east", "남동 상륙로"),
    ]:
        l = by_id[lid]
        label_specs.append((2, lbl, l["x"], l["z"], font_p2, (232, 196, 255, 255) if "sanctuary" in lid else (238, 236, 206, 255)))

    # Priority 3: Metropolises, key border/port/OVERRANK
    for l in locs:
        if l["type"] == "metropolis" and l["id"] != "k05-metropolis-1":  # 등잔가 already in Priority 2
            label_specs.append((3, l["name"], l["x"], l["z"], font_p3, (244, 224, 176, 250)))
        elif l.get("rank") == "OVERRANK":
            label_specs.append((3, f"[OVERRANK] {l['name']}", l["x"], l["z"], font_p3, (255, 146, 138, 255)))

    # Greedy placement across 10 candidate offsets
    offsets = [
        (0, -16, "mb"), (0, 16, "mt"), (12, 0, "lm"), (-12, 0, "rm"),
        (12, -14, "lb"), (-12, -14, "rb"), (12, 14, "lt"), (-12, 14, "rt"),
        (0, -28, "mb"), (0, 28, "mt"),
    ]
    for _prio, text_str, px, pz, fnt, col in sorted(label_specs, key=lambda item: item[0]):
        bbox_sample = draw.textbbox((0, 0), text_str, font=fnt, stroke_width=3)
        tw = (bbox_sample[2] - bbox_sample[0]) + 6
        th = (bbox_sample[3] - bbox_sample[1]) + 4
        placed = False
        for ox, oy, anchor in offsets:
            tx = px + ox
            ty = pz + oy
            tb = draw.textbbox((tx, ty), text_str, font=fnt, anchor=anchor, stroke_width=3)
            x0, y0, x1, y1 = int(tb[0]) - 2, int(tb[1]) - 2, int(tb[2]) + 2, int(tb[3]) + 2
            if x0 < 16 or y0 < 16 or x1 >= W_px - 16 or y1 >= H_px - 16:
                continue
            if not occ[y0:y1, x0:x1].any():
                occ[y0:y1, x0:x1] = True
                if math.hypot(ox, oy) >= 20:
                    draw.line([(px, pz), (tx, ty)], fill=(230, 220, 190, 140), width=1)
                draw.text(
                    (tx, ty),
                    text_str,
                    font=fnt,
                    fill=col,
                    anchor=anchor,
                    stroke_width=3,
                    stroke_fill=(14, 20, 24, 245),
                )
                placed = True
                break
        if not placed and _prio == 1:
            # Force Priority 1 with offset if tightly packed
            tx, ty = px, max(26, pz - 16)
            draw.text((tx, ty), text_str, font=fnt, fill=col, anchor="mb", stroke_width=3, stroke_fill=(14, 20, 24, 245))

    final_img = Image.alpha_composite(canvas, overlay).convert("RGB")
    return final_img


# ---------------------------------------------------------------------------
# Module 3: three-continents-atlas-v2.html (Offline file://-safe Interactive SVG)
# ---------------------------------------------------------------------------
def _build_kingdom_svg_layers(kg: np.ndarray, hy: np.ndarray) -> tuple[str, str]:
    """Generate compact SVG <path> strings for kingdom territory fills and border lines."""
    H_px, W_px = kg.shape
    fill_paths: list[str] = []
    # 2x2 sampled run-length fill for crisp lightweight SVG (< 25 KB)
    for k_code, meta in config.KINGDOM_METADATA.items():
        knum = meta["num"]
        segs: list[str] = []
        for z in range(0, H_px, 2):
            row = kg[z] == knum
            if not row.any():
                continue
            # Find horizontal runs
            padded = np.concatenate([[False], row, [False]])
            starts = np.where(~padded[:-1] & padded[1:])[0]
            ends = np.where(padded[:-1] & ~padded[1:])[0]
            for s, e in zip(starts.tolist(), ends.tolist()):
                segs.append(f"M{s} {z}h{e - s}v2h-{e - s}z")
        if segs:
            fill_paths.append(
                f'<path class="k-fill" data-kingdom="{k_code}" fill="{meta["color"]}" fill-opacity="0.13" d="{"".join(segs)}"/>'
            )

    # Border line segments (strictly inter-kingdom borders kg > 0 meeting different kg > 0;
    # omits kg==0 wilds holes so reg in (12, 13) never get rectangular border frames)
    k_pos = kg > 0
    border_segs: list[str] = []
    # Horizontal boundary edges between row z-1 and z
    for z in range(1, H_px):
        diff = k_pos[z - 1] & k_pos[z] & (kg[z - 1] != kg[z])
        if not diff.any():
            continue
        padded = np.concatenate([[False], diff, [False]])
        starts = np.where(~padded[:-1] & padded[1:])[0]
        ends = np.where(padded[:-1] & ~padded[1:])[0]
        for s, e in zip(starts.tolist(), ends.tolist()):
            border_segs.append(f"M{s} {z}h{e - s}")
    # Vertical boundary edges between col x-1 and x
    for x in range(1, W_px):
        diff = k_pos[:, x - 1] & k_pos[:, x] & (kg[:, x - 1] != kg[:, x])
        if not diff.any():
            continue
        padded = np.concatenate([[False], diff, [False]])
        starts = np.where(~padded[:-1] & padded[1:])[0]
        ends = np.where(padded[:-1] & ~padded[1:])[0]
        for s, e in zip(starts.tolist(), ends.tolist()):
            border_segs.append(f"M{x} {s}v{e - s}")

    border_svg = f'<path class="boundaries-casing" d="{"".join(border_segs)}"/><path class="boundaries" d="{"".join(border_segs)}"/>'
    return "\n".join(fill_paths), border_svg


def _build_ashveil_grid_svg() -> str:
    """Build subtle SVG overlay highlighting Ashveil W7 95px concentric terraces & 40px ditches."""
    cx, cz = config.W7_CENTER
    elems: list[str] = []
    for r in (28, 56, 84, 95):
        elems.append(f'<circle cx="{cx}" cy="{cz}" r="{r}" class="ash-ring"/>')
    # 40px orthogonal grid clipped around W7 (r <= 125, inside Ashveil interior Z 55..245)
    for gx in range(cx - 120, cx + 121, 40):
        dx = abs(gx - cx)
        dy = int(math.sqrt(max(0, 125 * 125 - dx * dx)))
        z0 = max(55, cz - dy)
        z1 = min(245, cz + dy)
        elems.append(f'<line x1="{gx}" y1="{z0}" x2="{gx}" y2="{z1}" class="ash-ditch"/>')
    for gz in range(cz - 80, cz + 81, 40):
        dz = abs(gz - cz)
        dx = int(math.sqrt(max(0, 125 * 125 - dz * dz)))
        x0 = max(760, cx - dx)
        x1 = min(1120, cx + dx)
        elems.append(f'<line x1="{x0}" y1="{gz}" x2="{x1}" y2="{gz}" class="ash-ditch"/>')
    return "\n".join(elems)


def _combat_survival_note(loc: dict[str, Any]) -> str:
    """Return contextual F2 combat-terrain & HumanCondition guidance for pin drawer."""
    t = loc.get("type", "")
    lid = loc.get("id", "")
    wonder = loc.get("wonder", "")
    if wonder == "W1" or "angel-2" in lid:
        return "전투/생존: 유리화 단층 추락·반사 위험; 수분(hydration) 소모 ×1.6, 높은 Insight로 숨겨진 단층 계단 식별."
    if wonder == "W2":
        return "전투/생존: 3단 폭포(132/108/86) 습윤 암반; 0.5~1s 곡선 파생형으로 정령 회피 포착, 용출수로 수분 즉시 완충."
    if wonder == "W3":
        return "전투/생존: 20~40m 거목 뿌리 다리 낙하 주의; 뒤 입력 받아넘기기 우위, 그늘 효과로 수분 소모 ×0.8."
    if wonder == "W4":
        return "전투/생존: 속도 기어 3 개활 질주·스태미나 관리 필수; 염분 직사광으로 수분 소모 ×1.8(최고치)."
    if wonder == "W5" or "ss-01" in lid:
        return "전투/생존: 간조 돌턱 dash→jump 도약, 파동 리듬 정밀 패링."
    if wonder == "W6" or "cae-overrank" in lid:
        return "전투/생존: 자철 아치 고저차 입체 3D 예고 대응; 칼데라 내해(Y=72) 낙수 주의."
    if wonder == "W7" or "ashveil" in lid or "d-ash" in lid:
        return "전투/생존: 기어 3 무저항 평원 & 40px 기하학 구거; 물리 장애물 최소, 거울 호수 안전 휴식처."
    if "thunder" in lid or "sss-01" in lid or "s-03" in lid or "angel-1" in lid:
        return "전투/생존: 현무암 첨탑 낙뢰 AoE + 보스 강타 중첩 시 힘 기어 2~3 패링·수동 회피 강제."
    if "marsh" in lid or "overrank-01" in lid or "angel-3" in lid:
        return "전투/생존: 수면 저항으로 둑길 dash→jump 징검다리 기동 필수; fatigue 급증 대비 조리 식량 지참."
    if "undead" in lid or "sss-02" in lid or "s-04" in lid:
        return "전투/생존: 은빛 초원 & 함몰 분지(Y 52..62); 비지성 언데드 상대로 사망 카운터 상승 없이 전투."
    if "ocean-" in lid or "d-sea" in lid:
        return "전투/생존: ~6,000블록 원양 폭풍/암초/한류 장벽; 바르카(K05) 항해 특허·폭풍 용골선 권장."
    if "caelum" in lid or "cae-" in lid or "sanctuary-" in lid:
        return "전투/생존: 카엘룸 대협곡(hydration ×1.25)·빙벽 낙하 주의; HEAD/TORSO/LIMBS 순환 타격 핵심 구간."
    if t in ("capital", "metropolis", "city", "village", "npc_hub"):
        return "전투/생존: 안전 정착지 생활권; 모닥불·여관 휴식으로 방어도 ×2.0 회복 및 wellFed 유지."
    return "전투/생존: 주변 고저차·수계·시야선을 활용해 dash↔jump 기동 및 3D 예고 패링 거리 확보."


def render_html_atlas(bundle: dict[str, Any]) -> str:
    """Generate offline file://-safe maps/v2/three-continents-atlas-v2.html."""
    hy = bundle["height_y"]
    wy = bundle["water_y"]
    kg = bundle["kingdom_grid"]
    loc_doc = bundle["loc_doc"]
    locs = loc_doc["locations"]
    by_id = {l["id"]: l for l in locs}

    territories_svg, borders_svg = _build_kingdom_svg_layers(kg, hy)
    ashveil_svg = _build_ashveil_grid_svg()

    # Trunk road SVG
    trunk_poly = loc_doc["trunk_road"]["polyline"]
    trunk_d = "M" + "L".join(f"{p[0]} {p[1]}" for p in trunk_poly)
    crossings = _find_diagonal_crossings(trunk_poly, hy, wy)
    bridge_svg = "\n".join(
        f'<line x1="{cx - (-tz)*5.5:.1f}" y1="{cz - tx*5.5:.1f}" x2="{cx + (-tz)*5.5:.1f}" y2="{cz + tx*5.5:.1f}" class="bridge-tick"/>'
        for cx, cz, tx, tz in crossings
    )

    # Planned routes SVG
    route_lines: list[str] = []
    for a_id, b_id in loc_doc.get("planned_routes", []):
        if a_id in by_id and b_id in by_id:
            a, b = by_id[a_id], by_id[b_id]
            route_lines.append(f'<line x1="{a["x"]}" y1="{a["z"]}" x2="{b["x"]}" y2="{b["z"]}"/>')

    # Pins SVG + Select options + Points JSON
    pin_svgs: list[str] = []
    options_html: list[str] = []
    points_data: dict[str, dict[str, Any]] = {}

    for loc in locs:
        lid = loc["id"]
        name = loc["name"]
        ltype = loc["type"]
        rank = loc.get("rank", "")
        kingdom = loc.get("kingdom", "")
        wonder = loc.get("wonder", "")
        x, y, z = int(loc["x"]), int(loc["y"]), int(loc["z"])

        # Semantic layer group class for toggles
        if ltype in ("capital", "metropolis", "city", "village", "port", "border", "npc_hub", "arena_entry", "boss_spawn"):
            grp = "settlements"
        elif ltype in ("wonder", "hazard", "district", "river", "inland_lake", "ridge"):
            grp = "wonders"
        elif ltype in ("sanctuary", "continent", "landing", "landmark"):
            grp = "sanctuary"
        elif ltype == "ocean_hazard":
            grp = "ocean-hazards"
        elif ltype == "dungeon":
            grp = "dungeon"
        else:
            grp = "wonders"

        r = 7 if ltype == "capital" else (5.5 if ltype in ("metropolis", "wonder", "sanctuary", "continent", "landmark") else (4.2 if ltype in ("city", "port", "border", "hazard", "ocean_hazard") else 3.2))
        if ltype == "dungeon":
            r = 4.6 if rank in ("OVERRANK", "SSS") else (3.6 if rank in ("SS", "S") else 2.8)

        classes = f"pin {html.escape(ltype)} grp-{grp}"
        if rank:
            classes += f" rank-{html.escape(rank)}"
        if lid == "test-hamlet":
            classes += " spawn-pin"

        pin_svgs.append(
            f'<g class="{classes}" data-id="{html.escape(lid)}" data-grp="{grp}" data-kind="{html.escape(ltype)}" data-rank="{html.escape(rank)}" tabindex="0">'
            f'<circle cx="{x}" cy="{z}" r="{r:.1f}"/><title>{html.escape(name)} ({x}, {y}, {z})</title></g>'
        )

        tag_bits = [b for b in (kingdom or wonder, rank or ltype) if b]
        opt_label = f"{name} [{lid}] ({', '.join(tag_bits)})"
        options_html.append(
            f'<option value="{html.escape(lid)}" data-grp="{grp}" data-kind="{html.escape(ltype)}" data-rank="{html.escape(rank)}">{html.escape(opt_label)}</option>'
        )

        points_data[lid] = {
            "id": lid,
            "name": name,
            "type": ltype,
            "x": x,
            "y": y,
            "z": z,
            "kingdom": kingdom,
            "rank": rank,
            "wonder": wonder,
            "sector": loc.get("sector", ""),
            "concept": loc.get("concept", ""),
            "access": loc.get("access", ""),
            "entrance": loc.get("entrance", ""),
            "teleport": bool(loc.get("teleport", False)),
            "combat": _combat_survival_note(loc),
        }

    # Legend list items
    legend_items = "".join(
        f'<li><i style="background:{meta["color"]}"></i>{k_code} · {html.escape(meta["name"])}</li>'
        for k_code, meta in config.KINGDOM_METADATA.items()
    )

    points_json = json.dumps(points_data, ensure_ascii=False, separators=(",", ":"))

    return f"""<!doctype html>
<html lang="ko">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>에르데아 세 대륙 아틀라스 v2 (Erdea 1:32)</title>
<style>
*{{box-sizing:border-box}}
body{{margin:0;background:#0d171d;color:#eee8d7;font:14px/1.45 'Malgun Gothic','Apple SD Gothic Neo',system-ui,sans-serif;height:100vh;display:flex;flex-direction:column}}
header{{padding:12px 18px;background:#14232a;border-bottom:1px solid #354c52;display:flex;flex-wrap:wrap;gap:10px 18px;align-items:center;justify-content:space-between}}
.title-box h1{{margin:0;font-size:20px;color:#f7dc84}}.title-box p{{margin:2px 0 0;font-size:12px;color:#9eb8be}}
.controls{{display:flex;flex-wrap:wrap;gap:6px 12px;align-items:center}}
.controls label{{display:inline-flex;align-items:center;gap:4px;font-size:12.5px;white-space:nowrap;cursor:pointer;background:#1c2f36;padding:3px 8px;border-radius:4px;border:1px solid #2e4850}}
.controls select.mini{{width:auto;padding:3px 6px;font-size:12px}}
main{{flex:1;min-height:0;display:grid;grid-template-columns:minmax(0,1fr) 340px}}
.stage-wrap{{position:relative;overflow:hidden;background:#0f2636;cursor:grab;user-select:none}}
.stage-wrap.dragging{{cursor:grabbing}}
svg#atlas{{display:block;width:100%;height:100%;transform-origin:0 0}}
.zoom-bar{{position:absolute;top:12px;left:12px;display:flex;gap:6px;z-index:10}}
.zoom-bar button{{width:auto;margin:0;padding:5px 10px;background:rgba(16,32,42,.88);border:1px solid #4e6c73;color:#f5df96;font-weight:700}}
.hud-coord{{position:absolute;bottom:12px;left:12px;padding:5px 10px;background:rgba(13,26,35,.88);border:1px solid #425f66;border-radius:4px;font-size:12px;color:#b8d7e0;pointer-events:none}}
aside{{padding:14px 16px;border-left:1px solid #354c52;overflow-y:auto;background:#132026}}
h2{{margin:0 0 8px;font-size:16px;color:#f4d87e}}
input[type=search],select,button{{width:100%;background:#1e3036;color:#eee8d7;border:1px solid #4d676b;border-radius:5px;padding:7px 9px;font:inherit}}
input[type=search]{{margin-bottom:8px}}
button{{cursor:pointer;margin-top:8px;background:#274047;font-weight:600}}button:hover:not(:disabled){{background:#32525b}}button:disabled{{opacity:.45;cursor:default}}
.card{{margin-top:12px;padding:12px;background:#1a2b31;border:1px solid #3c5459;border-radius:6px}}
.card h3{{margin:0 0 6px;font-size:17px;color:#ffe28a}}
.badge-row{{display:flex;flex-wrap:wrap;gap:6px;margin:4px 0 8px}}
.badge{{font-size:11.5px;padding:2px 7px;border-radius:10px;background:#263d44;border:1px solid #49666b;color:#d6e6e4}}
.coord-line{{font-family:Consolas,monospace;font-size:13px;color:#9de2f2;margin:4px 0}}
.combat-box{{margin-top:8px;padding:7px 9px;background:#142228;border-left:3px solid #75c6a8;font-size:12.5px;color:#cde4dc}}
.muted{{color:#9eb5b8;font-size:12.5px;margin:4px 0}}
code#cmd{{display:block;overflow-wrap:anywhere;margin-top:8px;padding:7px 8px;background:#0e181c;border:1px solid #32494d;border-radius:4px;color:#f7d86e;font-family:Consolas,monospace;font-size:13px}}
ul.legend{{padding:0;margin:10px 0;list-style:none;display:grid;grid-template-columns:1fr;gap:4px;font-size:12.5px}}
ul.legend i{{display:inline-block;width:11px;height:11px;border-radius:2px;margin-right:7px;vertical-align:middle}}
.boundaries-casing{{stroke:#172022;stroke-width:4.2;fill:none;stroke-linejoin:round;opacity:.82}}
.boundaries{{stroke:#f2dea2;stroke-width:2.0;fill:none;stroke-linejoin:round}}
.routes{{stroke:#ffe89e;stroke-width:1.8;stroke-dasharray:7 5;stroke-opacity:.72;fill:none}}
.trunk-casing{{stroke:#291d12;stroke-width:5.5;fill:none;stroke-linejoin:round;stroke-linecap:round}}
.trunk-core{{stroke:#f6cf66;stroke-width:2.8;fill:none;stroke-linejoin:round;stroke-linecap:round}}
.bridge-tick{{stroke:#ece1c5;stroke-width:2.2}}
.ash-ring{{fill:none;stroke:#9ce672;stroke-width:1.2;stroke-dasharray:6 4;opacity:.75}}
.ash-ditch{{stroke:#b2ec7c;stroke-width:1.1;opacity:.68}}
.hazard-arc{{fill:none;stroke:#6ad4ea;stroke-width:2.2;stroke-dasharray:6 4;opacity:.78}}
.current-line{{fill:none;stroke:#80d6f0;stroke-width:2.6;opacity:.78;marker-end:url(#arrow)}}
.pin{{cursor:pointer;outline:none;fill:#e5d4a9}}
.pin circle{{stroke:#141c1a;stroke-width:1.6}}
.pin.capital circle{{fill:#ffdc6e}}
.pin.metropolis circle,.pin.continent circle{{fill:#f6b856}}
.pin.wonder circle{{fill:#68e8f0}}
.pin.sanctuary circle{{fill:#d89cff}}
.pin.landmark circle{{fill:#7ee8fa}}
.pin.city circle,.pin.port circle,.pin.border circle,.pin.landing circle{{fill:#f4eac6}}
.pin.village circle,.pin.npc_hub circle,.pin.arena_entry circle,.pin.boss_spawn circle{{fill:#c8ddb0}}
.pin.spawn-pin circle{{fill:#7cf28a;stroke-width:2.2}}
.pin.dungeon circle{{fill:#eb685e}}
.pin.dungeon.rank-OVERRANK circle,.pin.dungeon.rank-SSS circle{{fill:#ff4e42;stroke:#fff2c6}}
.pin.hazard circle,.pin.ocean_hazard circle,.pin.district circle{{fill:#f6984a}}
.pin.selected circle,.pin:focus circle,.pin:hover circle{{stroke:#fff;stroke-width:3.2;filter:drop-shadow(0 0 4px #000)}}
.continent-name{{font-weight:700;font-size:26px;paint-order:stroke;stroke:#10191e;stroke-width:4px;fill:#ffe694;pointer-events:none;text-anchor:middle}}
.pin-label{{font-weight:700;font-size:13px;paint-order:stroke;stroke:#10191e;stroke-width:3px;fill:#f5eedc;pointer-events:none}}
@media(max-width:960px){{main{{grid-template-columns:1fr;grid-template-rows:56vh auto}}aside{{border-left:0;border-top:1px solid #354c52}}}}
</style>
</head>
<body>
<header>
  <div class="title-box">
    <h1>에르데아 세 대륙 인터랙티브 아틀라스 v2</h1>
    <p>world_three_continents_v2 · 1:32 (1 px = 검증 1블록 / 본편 32블록) · +X 동쪽 · +Z 남쪽 · 총 {len(locs)}개 지점</p>
  </div>
  <div class="controls">
    <label><input type="checkbox" data-layer="layer-labeled-map">아틀라스 라벨 PNG</label>
    <label><input type="checkbox" checked data-layer="politics">왕국 국경·영역</label>
    <label><input type="checkbox" checked data-layer="ocean-hazards grp-ocean-hazards">원양 해류·위험</label>
    <label><input type="checkbox" checked data-layer="trunk-road">동서 대간선로</label>
    <label><input type="checkbox" checked data-layer="route-layer">계획 도로</label>
    <label><input type="checkbox" checked data-layer="ashveil-grid">애쉬벨 기하학 격자</label>
    <label><input type="checkbox" checked data-layer="grp-settlements">정착지</label>
    <label><input type="checkbox" checked data-layer="grp-wonders">비경·야생</label>
    <label><input type="checkbox" checked data-layer="grp-sanctuary">성소·상륙</label>
    <label><input type="checkbox" checked data-layer="grp-dungeon">던전</label>
    <select id="rank-filter" class="mini" title="던전 등급 필터">
      <option value="ALL">던전 등급: 전체 (65)</option>
      <option value="OVERRANK">OVERRANK</option>
      <option value="SSS">SSS</option>
      <option value="SS">SS</option>
      <option value="S">S</option>
      <option value="A">A</option>
      <option value="B">B</option>
      <option value="C">C</option>
      <option value="D">D</option>
      <option value="E">E</option>
      <option value="F">F</option>
    </select>
    <label><input type="checkbox" checked data-layer="labels">지도 라벨</label>
  </div>
</header>
<main>
  <section class="stage-wrap" id="stage" aria-label="대륙 지도">
    <div class="zoom-bar">
      <button type="button" id="zoom-in" title="확대">+</button>
      <button type="button" id="zoom-out" title="축소">-</button>
      <button type="button" id="zoom-reset" title="전체 보기">초기화</button>
    </div>
    <svg id="atlas" viewBox="0 0 1800 1280" aria-label="에르데아 전체 대륙 지도">
      <defs>
        <marker id="arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
          <path d="M 0 1 L 10 5 L 0 9 z" fill="#80d6f0"/>
        </marker>
      </defs>
      <image id="base-img" href="continents-v2-terrain.png" width="1800" height="1280"/>
      <g id="layer-labeled-map" style="display:none">
        <image id="atlas-overlay-img" href="continents-v2-map.png" width="1800" height="1280"/>
      </g>
      <g id="politics">
        {territories_svg}
        {borders_svg}
      </g>
      <g id="ocean-hazards">
        <ellipse cx="1182" cy="570" rx="46" ry="112" class="hazard-arc"/>
        <ellipse cx="1182" cy="820" rx="56" ry="92" class="hazard-arc"/>
        <ellipse cx="1105" cy="315" rx="154" ry="39" class="hazard-arc"/>
        <path d="M 830 315 Q 1030 296 1235 330" class="current-line"/>
        <path d="M 1130 430 Q 1148 530 1126 630" class="current-line"/>
        <path d="M 1236 440 Q 1258 560 1244 690" class="current-line"/>
        <path d="M 1132 725 Q 1125 845 1192 970" class="current-line"/>
      </g>
      <g id="ashveil-grid">
        {ashveil_svg}
      </g>
      <g id="route-layer" class="routes">
        {"".join(route_lines)}
      </g>
      <g id="trunk-road">
        <path class="trunk-casing" d="{trunk_d}"/>
        <path class="trunk-core" d="{trunk_d}"/>
        {bridge_svg}
      </g>
      <g id="labels">
        <text x="465" y="975" class="continent-name">솔라리스 · SOLARIS</text>
        <text x="1605" y="575" class="continent-name">카엘룸 · CAELUM</text>
        <text x="940" y="30" class="continent-name">애쉬벨 · ASHVEIL</text>
        {"".join(f'<text x="{by_id[lid]["x"] + (-12 if lid == "wonder-w1" else 10)}" y="{by_id[lid]["z"] + (16 if lid == "wonder-w2" else -8)}" text-anchor="{"end" if lid == "wonder-w1" else "start"}" class="pin-label">{html.escape(by_id[lid]["name"])}</text>' for lid in ("k01-capital-1","k02-capital-1","k03-capital-1","k04-capital-1","k05-capital-1","k06-capital-1","k07-capital-1","test-hamlet","wonder-w1","wonder-w2","wonder-w3","wonder-w4","wonder-w5","wonder-w6","wonder-w7","sanctuary-death-counter","sanctuary-central-altar") if lid in by_id)}
      </g>
      <g id="grp-settlements">{"".join(p for p in pin_svgs if 'data-grp="settlements"' in p)}</g>
      <g id="grp-wonders">{"".join(p for p in pin_svgs if 'data-grp="wonders"' in p)}</g>
      <g id="grp-sanctuary">{"".join(p for p in pin_svgs if 'data-grp="sanctuary"' in p)}</g>
      <g id="grp-ocean-hazards">{"".join(p for p in pin_svgs if 'data-grp="ocean-hazards"' in p)}</g>
      <g id="grp-dungeon">{"".join(p for p in pin_svgs if 'data-grp="dungeon"' in p)}</g>
    </svg>
    <div class="hud-coord" id="hud-coord">커서: X — · Z — (마우스 휠: 확대/축소 · 드래그: 이동)</div>
  </section>
  <aside>
    <h2>지점 검색 및 좌표 확인</h2>
    <input type="search" id="search" placeholder="이름, ID, 왕국, 등급(OVERRANK~F) 검색...">
    <select id="site" aria-label="등록 지점 선택">
      {"".join(options_html)}
    </select>
    <div class="card" aria-live="polite">
      <h3 id="name"></h3>
      <div class="badge-row" id="badges"></div>
      <div class="coord-line" id="coord"></div>
      <div class="coord-line" id="coord32"></div>
      <p id="area" class="muted"></p>
      <p id="concept"></p>
      <p id="access" class="muted"></p>
      <div id="combat" class="combat-box"></div>
      <code id="cmd"></code>
      <button type="button" id="copy">게임 채팅 명령 복사</button>
    </div>
    <p class="muted" style="margin-top:10px">빈 지형을 클릭하면 해당 픽셀의 1:32 / 1:1 좌표와 근사 <code>/tp @s &lt;x&gt; ~ &lt;z&gt;</code> 명령을 생성합니다.</p>
    <h2>7왕국 범례</h2>
    <ul class="legend">{legend_items}</ul>
    <p class="muted"><a href="v2-locations.json" style="color:#f6d674">v2-locations.json</a> · <a href="continents-v2-map.png" style="color:#f6d674">continents-v2-map.png</a></p>
  </aside>
</main>
<script>
const points = {points_json};
const get = id => document.getElementById(id);
const select = get('site'), svg = get('atlas'), stage = get('stage');
let scale = 1, panX = 0, panY = 0, dragging = false, dragMoved = false, startX = 0, startY = 0;

function applyTransform() {{
  svg.style.transform = `translate(${{panX}}px, ${{panY}}px) scale(${{scale}})`;
}}
function fitToStage() {{
  const r = stage.getBoundingClientRect();
  if (r.width > 0 && r.height > 0) {{
    scale = Math.min(r.width / 1800, r.height / 1280);
    panX = (r.width - 1800 * scale) * 0.5;
    panY = (r.height - 1280 * scale) * 0.5;
  }} else {{
    scale = 1; panX = 0; panY = 0;
  }}
  applyTransform();
}}
svg.style.width = '1800px';
svg.style.height = '1280px';
window.addEventListener('resize', fitToStage);
fitToStage();

function zoomAt(factor, cx, cy) {{
  const rect = stage.getBoundingClientRect();
  const px = cx - rect.left, py = cy - rect.top;
  const next = Math.max(0.35, Math.min(8.0, scale * factor));
  const ratio = next / scale;
  panX = px - (px - panX) * ratio;
  panY = py - (py - panY) * ratio;
  scale = next;
  applyTransform();
}}
stage.addEventListener('wheel', e => {{
  e.preventDefault();
  zoomAt(e.deltaY < 0 ? 1.18 : 1 / 1.18, e.clientX, e.clientY);
}}, {{ passive: false }});
stage.addEventListener('mousedown', e => {{
  if (e.button !== 0) return;
  dragging = true; dragMoved = false;
  startX = e.clientX - panX; startY = e.clientY - panY;
  stage.classList.add('dragging');
}});
window.addEventListener('mousemove', e => {{
  if (dragging) {{
    const nx = e.clientX - startX, ny = e.clientY - startY;
    if (Math.hypot(nx - panX, ny - panY) > 3) dragMoved = true;
    panX = nx; panY = ny;
    applyTransform();
  }}
  try {{
    const pt = new DOMPoint(e.clientX, e.clientY).matrixTransform(svg.getScreenCTM().inverse());
    const gx = Math.floor(pt.x), gz = Math.floor(pt.y);
    if (gx >= 0 && gx < 1800 && gz >= 0 && gz < 1280) {{
      get('hud-coord').textContent = `커서: 1:32 (${{gx}}, ${{gz}}) · 1:1 본편 (${{gx*32}}, ${{gz*32}})`;
    }}
  }} catch (_) {{}}
}});
window.addEventListener('mouseup', () => {{
  dragging = false;
  stage.classList.remove('dragging');
}});
get('zoom-in').addEventListener('click', () => {{
  const r = stage.getBoundingClientRect();
  zoomAt(1.3, r.left + r.width / 2, r.top + r.height / 2);
}});
get('zoom-out').addEventListener('click', () => {{
  const r = stage.getBoundingClientRect();
  zoomAt(1 / 1.3, r.left + r.width / 2, r.top + r.height / 2);
}});
get('zoom-reset').addEventListener('click', fitToStage);

function show(id) {{
  const p = points[id];
  if (!p) return;
  select.value = id;
  document.querySelector('.pin.selected')?.classList.remove('selected');
  const pinEl = document.querySelector('.pin[data-id="' + id + '"]');
  if (pinEl) pinEl.classList.add('selected');
  get('name').textContent = p.name;
  const badges = [p.type, p.kingdom, p.rank, p.wonder].filter(Boolean);
  get('badges').innerHTML = badges.map(b => `<span class="badge">${{b}}</span>`).join('');
  get('coord').textContent = `1:32 검증 좌표: X ${{p.x}}, Y ${{p.y}}, Z ${{p.z}}`;
  get('coord32').textContent = `1:1 본편 환산(32x): X ${{p.x * 32}}, Y ${{p.y}}, Z ${{p.z * 32}}`;
  get('area').textContent = [p.sector ? '구역: ' + p.sector : '', p.entrance ? '입구: ' + p.entrance : ''].filter(Boolean).join(' · ');
  get('concept').textContent = p.concept || '';
  get('access').textContent = p.access ? '접근: ' + p.access : '';
  get('combat').textContent = p.combat || '';
  get('cmd').textContent = p.teleport ? `/tp @s ${{p.x + 0.5}} ${{p.y}} ${{p.z + 0.5}}` : `경관 표기 지점 (/tp @s ${{p.x + 0.5}} ${{p.y}} ${{p.z + 0.5}})`;
  get('copy').disabled = false;
  get('copy').textContent = '게임 채팅 명령 복사';
}}

select.addEventListener('change', () => show(select.value));
document.querySelectorAll('.pin').forEach(pin => {{
  pin.addEventListener('click', event => {{
    event.stopPropagation();
    if (dragMoved) return;
    show(pin.dataset.id);
  }});
  pin.addEventListener('keydown', event => {{
    if (event.key === 'Enter' || event.key === ' ') {{
      event.preventDefault();
      show(pin.dataset.id);
    }}
  }});
}});

svg.addEventListener('click', event => {{
  if (dragMoved) return;
  const p = new DOMPoint(event.clientX, event.clientY).matrixTransform(svg.getScreenCTM().inverse());
  const x = Math.max(0, Math.min(1799, Math.floor(p.x)));
  const z = Math.max(0, Math.min(1279, Math.floor(p.y)));
  get('name').textContent = '지도 임의 좌표';
  get('badges').innerHTML = '<span class="badge">blank-map click</span>';
  get('coord').textContent = `1:32 검증 좌표: X ${{x}} · Z ${{z}}`;
  get('coord32').textContent = `1:1 본편 환산(32x): X ${{x * 32}} · Z ${{z * 32}}`;
  get('area').textContent = '';
  get('concept').textContent = '지형의 안전 착지 고도(Y)는 인게임 지도 클릭(SafeArrival) 또는 등록 지점에서 확인하세요.';
  get('access').textContent = '';
  get('combat').textContent = '';
  get('cmd').textContent = `/tp @s ${{x}} ~ ${{z}}`;
  get('copy').disabled = false;
  get('copy').textContent = '게임 채팅 명령 복사';
}});

document.querySelectorAll('input[type=checkbox][data-layer]').forEach(input => {{
  input.addEventListener('change', () => {{
    input.dataset.layer.trim().split(/\\s+/).forEach(layerId => {{
      const layer = get(layerId);
      if (layer) layer.style.display = input.checked ? '' : 'none';
    }});
  }});
}});

function applyFilters() {{
  const q = get('search').value.trim().toLowerCase();
  const rk = get('rank-filter').value;
  Array.from(select.options).forEach(opt => {{
    const p = points[opt.value];
    const matchText = !q || opt.textContent.toLowerCase().includes(q) || [p.type, p.wonder, p.concept].some(v => (v || '').toLowerCase().includes(q));
    const matchRank = rk === 'ALL' || (p.type === 'dungeon' && p.rank === rk);
    const ok = matchText && matchRank;
    opt.hidden = !ok;
    opt.disabled = !ok;
  }});
  document.querySelectorAll('.pin').forEach(pin => {{
    const p = points[pin.dataset.id];
    const matchText = !q || [p.name, p.id, p.type, p.kingdom, p.wonder, p.rank, p.concept].some(v => (v || '').toLowerCase().includes(q));
    const matchRank = rk === 'ALL' || (p.type === 'dungeon' && p.rank === rk);
    pin.style.display = (matchText && matchRank) ? '' : 'none';
  }});
}}
get('search').addEventListener('input', applyFilters);
get('rank-filter').addEventListener('change', applyFilters);

get('copy').addEventListener('click', async () => {{
  try {{
    await navigator.clipboard.writeText(get('cmd').textContent);
    get('copy').textContent = '복사됨';
  }} catch {{
    const range = document.createRange();
    range.selectNodeContents(get('cmd'));
    const s = getSelection();
    s.removeAllRanges();
    s.addRange(range);
    get('copy').textContent = 'Ctrl+C로 복사';
  }}
}});

show('test-hamlet');
</script>
</body>
</html>
"""


# ---------------------------------------------------------------------------
# Module 4: maps/대륙-검증-좌표-v2.md (Programmatic bit-for-bit parity)
# ---------------------------------------------------------------------------
def render_coord_doc(bundle: dict[str, Any]) -> str:
    """Generate maps/대륙-검증-좌표-v2.md programmatically from v2-locations.json."""
    loc_doc = bundle["loc_doc"]
    locs = loc_doc["locations"]
    by_id = {l["id"]: l for l in locs}

    def _row(l: dict[str, Any], note_override: str | None = None) -> str:
        note = note_override if note_override is not None else (
            " / ".join(x for x in [l.get("type", ""), l.get("kingdom", ""), l.get("rank", ""), l.get("wonder", "")] if x)
        )
        return f"| {l['name']} | `{l['id']}` | {l['x']} | {l['y']} | {l['z']} | {note} |"

    table_hdr = "| 이름 | ID | X | Y | Z | 유형 / 비고 |\n|---|---|---:|---:|---:|---|"

    # 1. Core Landmarks & HAMLET_BOX
    core_ids = [
        "test-hamlet", "hamlet-center", "hamlet-well",
        "hamlet-arena-entry", "hamlet-golem-spawn",
        "caelum-landfall", "caelum-anchor-ruin", "ashveil-plain",
        "ashveil-landing-west", "ashveil-landing-east",
        "river-pass", "lacus-speculum", "ridge-west", "ridge-east",
    ]
    core_rows = "\n".join(_row(by_id[lid]) for lid in core_ids if lid in by_id)

    # 2. 7 Kingdoms Settlements (42)
    kingdom_blocks: list[str] = []
    for k_code, meta in config.KINGDOM_METADATA.items():
        k_locs = [l for l in locs if l.get("kingdom") == k_code and l["type"] in ("capital", "metropolis", "city", "village", "port", "border")]
        order = {"capital": 0, "metropolis": 1, "city": 2, "village": 3, "port": 4, "border": 5}
        k_locs.sort(key=lambda l: (order.get(l["type"], 9), l["id"]))
        rows = "\n".join(_row(l) for l in k_locs)
        kingdom_blocks.append(f"### {k_code} · {meta['name']} (`{meta['code']}`)\n\n{table_hdr}\n{rows}")

    # 3. 5 Wilds + 7 Wonders + Sanctuaries + Ocean Hazards
    wild_ids = ["wild-great-marsh", "wild-rot-marsh", "wild-thunder", "wild-undead", "night-city"]
    wild_rows = "\n".join(_row(by_id[lid]) for lid in wild_ids if lid in by_id)

    wonder_rows = "\n".join(_row(l) for l in locs if l["type"] == "wonder")
    sanc_rows = "\n".join(_row(l) for l in locs if l["type"] == "sanctuary")
    ocean_rows = "\n".join(_row(l) for l in locs if l["type"] == "ocean_hazard")

    # 4. All 65 Dungeons (OVERRANK -> F)
    rank_order = {"OVERRANK": 0, "SSS": 1, "SS": 2, "S": 3, "A": 4, "B": 5, "C": 6, "D": 7, "E": 8, "F": 9}
    dungeons = sorted([l for l in locs if l["type"] == "dungeon"], key=lambda l: (rank_order.get(l.get("rank", "F"), 99), l["id"]))
    dungeon_rows = "\n".join(
        _row(l, f"{l.get('rank', '')} · {l.get('sector', '')} · {l.get('entrance', '')}")
        for l in dungeons
    )

    trunk_len = loc_doc["trunk_road"]["length_px"]
    return f"""# 에르데아(Erdea) 세 대륙 v2 검증 좌표표

[인터랙티브 아틀라스 HTML](v2/three-continents-atlas-v2.html) · [카토그래피 아틀라스 PNG](v2/continents-v2-map.png) · [지형·수계 베이스 PNG](v2/continents-v2-terrain.png) · [공통 좌표 JSON](v2/v2-locations.json)

## 1. v2 검증 월드 및 1:32 축척 규약

- **대상 월드**: **`world_three_continents_v2`** (Paper 1.21.8 격리 검증 서버 `127.0.0.1:25568`, 헤드리스 QA 포트 `25650`). 기존 1차 아웃라인 월드(`world_three_continents_outline`, `25567`)와 라이브 서버(`25566`)는 절대 건드리지 않습니다.
- **캔버스 및 축척**: 가로 **`1800` px** × 세로 **`1280` px** (`1,800×1,280`), 축척 **`1:32`** (본편 `57,600×40,960` 블록). 원점 `(0, 0)`에서 오른쪽이 **`+X` 동쪽**, 아래쪽이 **`+Z` 남쪽**입니다.
- **착지 및 명령 규약**: 모든 지점의 블록 좌표 `(X, Y, Z)`는 정식 `/tp @s <X+0.5> <Y> <Z+0.5>` 중앙 착지를 기준으로 합니다. `teleport: false` 지점(`hamlet-well`, `ridge-west`, `ridge-east`, `river-pass`, `lacus-speculum`, 원양 3대 해역)은 경관·수계 표기용입니다.
- **왕실 동서 대간선로 (`trunk_road`)**: `염등항` → `물문성` → `천둥고개` → `해곡성` → `솔샘뜰` → `두가래 합류점` → `열두 저울` → `동수문`을 잇는 총 길이 **`{trunk_len} px`** 대간선로와 `{len(loc_doc.get('planned_routes', []))}`개 계획 도로가 연결됩니다.

---

## 2. 핵심 랜드마크 · 솔샘뜰(`HAMLET_BOX`) · 대륙 상륙점

- **`HAMLET_BOX`**: `X = 605..670, Z = 605..655` (발렌티아 동부 곡창 계곡, `솔샘뜰` / 왕실 등록명 `솔레이유 촌`).
- **격리 철골렘 시험장**: `X = 656..668, Z = 626..636` (`hamlet-arena-entry` → `hamlet-golem-spawn`, `Y = 81`).

{table_hdr}
{core_rows}

---

## 3. 중앙대륙 솔라리스 7왕국 정착지 (42개 정착지 + 항만·초소)

{chr(10).join(kingdom_blocks)}

---

## 4. 솔라리스 5대 위험 야생 & 원양 3대 해역

### 솔라리스 5대 위험 야생
{table_hdr}
{wild_rows}

### 대륙 간 원양 바다 (~6,080블록 해역 장벽)
{table_hdr}
{ocean_rows}

---

## 5. 에르데아 7대 신비 비경 (`W1..W7`)

- **W1~W5**는 솔라리스, **W6**(`천공 자철 아치 & 칼데라 천해`, `water_y = 72`)은 카엘룸 중북부 칼데라 내해에 위치합니다.
- **W6 중앙 암초 섬 & 고대 차원 닻 폐허**: `(1480, 98, 715)`에 `wonder-w6` 및 오버랭크 던전 `d-cae-overrank-01`(`차원 닻 제어핵 폐허`)이 좌초해 있으며, 동일 섬 서북단 암초 위에 지상 랜드마크 `caelum-anchor-ruin`(`고대 차원 닻 유적`, `type="landmark"`)이 위치합니다.
- **W7 (`침묵의 거울 호수군 & 동심 테라스`)**: 애쉬벨 중심 **`(940, 150)`** 주변 반경 `95 px` 동심 테라스, `40 px` 직교 미세 구거(`BARE_GRASS`), 3개 거울 호수(`water_y = 96, 102`), 전역 **`frost_mask = 0`** (눈·얼음 0블록).

{table_hdr}
{wonder_rows}

---

## 6. 카엘룸 4대 지대 & 9대 성소 (`Sanctuaries`)

- **카엘룸 4대 남북 지대**: ① 북부 화산·열대 원시림(`Z 365..540`, 천사 5호) → ② 중북부 칼데라 내해 & W6(`Z 540..760`, `caelum-landfall`, `d-cae-overrank-01`) → ③ 중남부 층상 고원 & 카엘룸 대협곡(`Z 760..990`, **지성체 사망 카운터 성소**, **중앙 최종 소환 제단**, 천사 6호) → ④ 남부 빙벽 군도(`Z 990..1210`, 천사 7호).
- **솔라리스 천사 1~4호**: 천둥의 산(`sanctuary-angel-1`), 유리화 대균열(`sanctuary-angel-2`), 부패 늪지대(`sanctuary-angel-3`), 백석 만(`sanctuary-angel-4`).

{table_hdr}
{sanc_rows}

---

## 7. 보스 등급별 전체 던전 좌표 (`OVERRANK ~ F`, 총 {len(dungeons)}곳)

{table_hdr}
{dungeon_rows}
"""


# ---------------------------------------------------------------------------
# Entry Point & Quality Self-Check
# ---------------------------------------------------------------------------
def main() -> None:
    PREVIEWS_DIR.mkdir(parents=True, exist_ok=True)

    pal_path = emit_biome_palette()
    print(f"[1/5] Emitted {pal_path}")

    bundle = load_m2_bundle()
    used_biomes = set(np.unique(bundle["biome_id"]).tolist())
    pal_dict = json.loads(pal_path.read_text(encoding="utf-8"))
    missing_b = [b for b in used_biomes if str(b) not in pal_dict]
    if missing_b:
        raise RuntimeError(f"biome_palette.json missing used IDs: {missing_b}")
    print(f"      Verified {len(pal_dict)} entries covering {len(used_biomes)}/{len(used_biomes)} used biomes.")

    terrain_img = render_terrain_png(bundle)
    terrain_path = V2_DIR / "continents-v2-terrain.png"
    terrain_img.save(terrain_path, format="PNG")
    print(f"[2/5] Rendered {terrain_path} ({terrain_img.size}, {terrain_img.mode})")

    map_img = render_map_png(terrain_img, bundle)
    map_path = V2_DIR / "continents-v2-map.png"
    map_img.save(map_path, format="PNG")
    print(f"[3/5] Rendered {map_path} ({map_img.size}, {map_img.mode})")

    # Save 360x256 bilinear wall-map preview (outside work/v2-qa/ so QA screenshot audits remain >=800x600)
    wall_360 = map_img.resize((360, 256), Image.Resampling.BILINEAR)
    wall_preview_path = PREVIEWS_DIR / "wall-map-preview-360x256.png"
    wall_360.save(wall_preview_path, format="PNG")
    print(f"      Saved 3x2 ItemFrame wall-map preview: {wall_preview_path}")

    html_str = render_html_atlas(bundle)
    html_path = V2_DIR / "three-continents-atlas-v2.html"
    html_path.write_text(html_str, encoding="utf-8")
    print(f"[4/5] Generated {html_path} ({len(html_str):,} chars)")

    coord_md = render_coord_doc(bundle)
    coord_path = MAPS_DIR / "대륙-검증-좌표-v2.md"
    coord_path.write_text(coord_md, encoding="utf-8")
    print(f"[5/5] Generated {coord_path} ({len(coord_md):,} chars)")


if __name__ == "__main__":
    main()
