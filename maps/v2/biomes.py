"""Stage 6: Assign verified Minecraft 1.21.8 biomes, WorldPainter Terrain indices, frost_mask, and region_grid."""

from __future__ import annotations

import numpy as np
from scipy import ndimage

from . import config
from .noise import fbm


def assign_biomes_and_terrains(
    macro: dict[str, np.ndarray],
    wonders_out: dict[str, np.ndarray],
    hydro_out: dict[str, np.ndarray],
    kingdom_grid: np.ndarray,
) -> dict[str, np.ndarray]:
    """Compute biome_id (int16), terrain_id (uint8), frost_mask (uint8), and region_grid (int16)."""
    height_y = hydro_out["height_y"]
    water_y = hydro_out["water_y"]
    ocean_mask = hydro_out["ocean_mask"]
    river_mask = hydro_out["river_mask"]
    wet_mask = hydro_out["wet_mask"]

    sol_mask = macro["solaris_mask"]
    cae_mask = macro["caelum_mask"]
    ash_mask = macro["ashveil_mask"]

    H, W = height_y.shape
    zz, xx = np.mgrid[0:H, 0:W].astype(np.float32)

    # Slope magnitude for cliff/rock/talus detection
    gy, gx = np.gradient(height_y.astype(np.float32))
    slope = np.hypot(gx, gy)

    # Moisture & climate variation noise
    moist = fbm(xx, zz, base_freq=0.014, octaves=3, seed=config.SEED + 601)
    detail = fbm(xx, zz, base_freq=0.055, octaves=2, seed=config.SEED + 602)

    B = config.BIOME_NAME_TO_ID
    T = config.TERRAIN_INDEX

    biome_id = np.full((H, W), B["plains"], dtype=np.int16)
    terrain_id = np.full((H, W), T["GRASS"], dtype=np.uint8)
    frost_mask = np.zeros((H, W), dtype=np.uint8)
    region_grid = kingdom_grid.astype(np.int16).copy()

    # =========================================================================
    # 1. OCEAN BIOMES & TERRAIN
    # =========================================================================
    deep_sea = ocean_mask & (height_y < 46)
    biome_id = np.where(ocean_mask, B["ocean"], biome_id)
    biome_id = np.where(deep_sea, B["deep_ocean"], biome_id)
    terrain_id = np.where(ocean_mask, T["SAND"], terrain_id)
    terrain_id = np.where(deep_sea, T["GRAVEL"], terrain_id)

    # Lukewarm / Cold ocean latitude bands
    biome_id = np.where(ocean_mask & (zz < 370) & (~deep_sea), B["cold_ocean"], biome_id)
    biome_id = np.where(ocean_mask & (zz > 520) & (zz < 940) & (xx > 960) & (~deep_sea), B["lukewarm_ocean"], biome_id)

    # Ocean Hazard Zones
    mx0, mz0, mx1, mz1 = config.BBOX_MAELSTROM
    in_maelstrom = ocean_mask & (xx >= mx0) & (xx <= mx1) & (zz >= mz0) & (zz <= mz1)
    biome_id = np.where(in_maelstrom, B["deep_ocean"], biome_id)
    terrain_id = np.where(in_maelstrom, T["BLACKSTONE"], terrain_id)
    region_grid = np.where((xx >= mx0) & (xx <= mx1) & (zz >= mz0) & (zz <= mz1), 61, region_grid)

    rx0, rz0, rx1, rz1 = config.BBOX_RAZOR_REEF
    in_reef = (xx >= rx0) & (xx <= rx1) & (zz >= rz0) & (zz <= rz1)
    biome_id = np.where(in_reef & ocean_mask, B["warm_ocean"], biome_id)
    biome_id = np.where(in_reef & (~ocean_mask), B["stony_shore"], biome_id)
    terrain_id = np.where(in_reef & ocean_mask, T["SAND"], terrain_id)
    terrain_id = np.where(in_reef & (~ocean_mask), T["CALCITE"], terrain_id)
    region_grid = np.where(in_reef, 62, region_grid)

    tx0, tz0, tx1, tz1 = config.BBOX_ABYSSAL_TRENCH
    in_trench = (xx >= tx0) & (xx <= tx1) & (zz >= tz0) & (zz <= tz1)
    biome_id = np.where(in_trench & ocean_mask, B["deep_cold_ocean"], biome_id)
    biome_id = np.where(in_trench & (~ocean_mask), B["stony_shore"], biome_id)
    terrain_id = np.where(in_trench & ocean_mask, T["DEEPSLATE"], terrain_id)
    terrain_id = np.where(in_trench & (~ocean_mask), T["ANDESITE"], terrain_id)
    region_grid = np.where(in_trench, 63, region_grid)

    # Caelum Zone 4 Frozen Ocean & Ice-Wall Archipelago (strictly Z > 990)
    in_cae_ice_sea = ocean_mask & (xx >= 1265) & (zz > 990)
    biome_id = np.where(in_cae_ice_sea, B["deep_frozen_ocean"], biome_id)
    terrain_id = np.where(in_cae_ice_sea, T["GRAVEL"], terrain_id)
    frost_mask = np.where(in_cae_ice_sea & (zz >= 1015), np.uint8(1), frost_mask)

    # Solaris Coastal Sea Regions (31, 32, 33, 35)
    for rid, (bx0, bz0, bx1, bz1) in [
        (31, config.BBOX_FROSTWIND_FJORD),
        (32, config.BBOX_CRESCENT_BAY),
        (33, config.BBOX_WHITE_OATH_GULF),
        (35, config.BBOX_TWIN_DELTA),
    ]:
        in_sea_box = ocean_mask & (xx >= bx0) & (xx <= bx1) & (zz >= bz0) & (zz <= bz1)
        region_grid = np.where(in_sea_box, rid, region_grid)
        if rid == 31:
            biome_id = np.where(in_sea_box, B["cold_ocean"], biome_id)

    # =========================================================================
    # 2. SOLARIS KINGDOM BIOMES & TERRAINS
    # =========================================================================
    sol_land = (~ocean_mask) & sol_mask

    # Default coastal beaches / stony shores
    coastal_sol = sol_land & (height_y <= 64)
    biome_id = np.where(coastal_sol, B["beach"], biome_id)
    terrain_id = np.where(coastal_sol, T["BEACHES"], terrain_id)

    # K01 Coast
    k1 = sol_land & (kingdom_grid == 1) & (height_y > 64)
    biome_id = np.where(k1, np.where(moist > 0.1, B["birch_forest"], B["windswept_hills"]), biome_id)
    biome_id = np.where(k1 & (zz < 560), B["taiga"], biome_id)
    terrain_id = np.where(k1, np.where(slope > 3.5, T["STONE"], T["GRASS"]), terrain_id)

    # K02 Central (Fertile Plains, Sunflowers, Forests)
    k2 = sol_land & (kingdom_grid == 2) & (height_y > 64)
    biome_id = np.where(k2, np.where(moist > 0.25, B["forest"], np.where(detail > 0.25, B["sunflower_plains"], B["plains"])), biome_id)
    biome_id = np.where(k2 & (height_y >= 100), B["meadow"], biome_id)
    terrain_id = np.where(k2, np.where(slope > 3.8, T["STONE"], T["GRASS"]), terrain_id)

    # K03 Holy (Limestone Escarpment, Meadows, Groves)
    k3 = sol_land & (kingdom_grid == 3) & (height_y > 64)
    biome_id = np.where(k3, np.where(height_y >= 120, B["grove"], np.where(moist > 0.15, B["forest"], B["meadow"])), biome_id)
    terrain_id = np.where(k3, np.where(height_y >= 115, T["CALCITE"], np.where(slope > 3.5, T["DIORITE"], T["GRASS"])), terrain_id)

    # K04 Adventurer (Windswept Highlands & Taiga)
    k4 = sol_land & (kingdom_grid == 4) & (height_y > 64)
    biome_id = np.where(k4, np.where(height_y >= 150, B["jagged_peaks"], np.where(height_y >= 118, B["windswept_forest"], B["taiga"])), biome_id)
    terrain_id = np.where(k4, np.where(height_y >= 138, T["ROCK"], np.where(slope > 3.5, T["STONE"], T["GRASS"])), terrain_id)

    # K05 Merchant (Plains, Coastal Delta, Forests)
    k5 = sol_land & (kingdom_grid == 5) & (height_y > 64)
    biome_id = np.where(k5, np.where(moist > 0.1, B["forest"], B["plains"]), biome_id)
    terrain_id = np.where(k5, np.where(height_y <= 66, T["GRASS"], T["GRASS"]), terrain_id)

    # K06 Arcane (Cherry Grove, Old Growth Birch, Alpine Peaks)
    k6 = sol_land & (kingdom_grid == 6) & (height_y > 64)
    biome_id = np.where(k6, np.where(height_y >= 135, B["stony_peaks"], np.where(moist > 0.15, B["old_growth_birch_forest"], B["cherry_grove"])), biome_id)
    terrain_id = np.where(k6, np.where(height_y >= 135, T["ANDESITE"], np.where(slope > 3.5, T["CALCITE"], T["GRASS"])), terrain_id)

    # K07 Demihuman (Old Growth Spruce, Dark Forest, Meadows)
    k7 = sol_land & (kingdom_grid == 7) & (height_y > 64)
    biome_id = np.where(k7, np.where(moist > 0.18, B["dark_forest"], np.where(detail > 0.1, B["old_growth_spruce_taiga"], B["meadow"])), biome_id)
    terrain_id = np.where(k7, np.where(slope > 3.5, T["STONE"], T["GRASS"]), terrain_id)

    # HAMLET_BOX safe valley override
    hamlet_box = wonders_out["hamlet_box_mask"]
    biome_id = np.where(hamlet_box, np.where(zz < 618, B["forest"], B["plains"]), biome_id)
    terrain_id = np.where(hamlet_box, T["GRASS"], terrain_id)
    region_grid = np.where(hamlet_box, 70, region_grid)

    # =========================================================================
    # 3. SOLARIS 5 WILDS & WONDERS W1..W5 OVERRIDES
    # =========================================================================
    # Great Marsh (10)
    gm = wonders_out["wild_great_marsh"]
    biome_id = np.where(gm, np.where(moist > 0.0, B["mangrove_swamp"], B["swamp"]), biome_id)
    terrain_id = np.where(gm, np.where(height_y <= 64, T["MUD"], T["MOSS"]), terrain_id)
    region_grid = np.where(gm, 10, region_grid)

    # Rot Marsh (11)
    rm = wonders_out["wild_rot_marsh"]
    biome_id = np.where(rm, np.where(detail > 0.3, B["mushroom_fields"], np.where(moist > 0.0, B["pale_garden"], B["swamp"])), biome_id)
    terrain_id = np.where(rm, np.where(detail > 0.3, T["MYCELIUM"], np.where(height_y <= 63, T["SOUL_SOIL"], T["PALE_MOSS"])), terrain_id)
    region_grid = np.where(rm, 11, region_grid)

    # Thunder Mountain (12)
    th = wonders_out["wild_thunder"]
    biome_id = np.where(th, np.where(height_y >= 190, B["jagged_peaks"], B["stony_peaks"]), biome_id)
    terrain_id = np.where(th, np.where(height_y >= 195, T["OBSIDIAN"], np.where(slope > 4.0, T["BASALT"], T["DEEPSLATE"])), terrain_id)
    frost_mask = np.where(th & (height_y >= 218), np.uint8(1), frost_mask)
    region_grid = np.where(th, 12, region_grid)

    # Undead Plains (13)
    un = wonders_out["wild_undead"]
    un_sink = wonders_out["wild_undead_sinkhole"]
    biome_id = np.where(un, np.where(detail > 0.1, B["windswept_savanna"], B["meadow"]), biome_id)
    biome_id = np.where(un_sink, B["soul_sand_valley"], biome_id)
    terrain_id = np.where(un, np.where(slope > 3.5, T["CALCITE"], T["BARE_GRASS"]), terrain_id)
    terrain_id = np.where(un_sink, np.where(height_y <= 57, T["SOUL_SAND"], T["SOUL_SOIL"]), terrain_id)
    region_grid = np.where(un, 13, region_grid)

    # Night City / 등잔가 (14)
    nc = wonders_out["night_city_mask"]
    nc_canal = wonders_out["night_city_canal_mask"]
    biome_id = np.where(nc, B["plains"], biome_id)
    biome_id = np.where(nc_canal, B["river"], biome_id)
    terrain_id = np.where(nc, T["STONE_MIX"], terrain_id)
    terrain_id = np.where(nc_canal, T["CLAY"], terrain_id)
    region_grid = np.where(nc, 14, region_grid)

    # W1 Vitrified Great Rift (21)
    w1 = wonders_out["w1_mask"]
    biome_id = np.where(w1, np.where(height_y <= 72, B["deep_dark"], np.where(detail > 0.0, B["badlands"], B["sparse_jungle"])), biome_id)
    terrain_id = np.where(w1, np.where(height_y <= 62, T["OBSIDIAN"], np.where(detail > 0.15, T["PURPLE_STAINED_CLAY"], T["CYAN_STAINED_CLAY"])), terrain_id)
    region_grid = np.where(w1, 21, region_grid)

    # W2 Crystal Cascade Basin (22)
    w2 = wonders_out["w2_mask"]
    biome_id = np.where(w2, np.where(wet_mask, B["lush_caves"], np.where(slope > 3.2, B["dripstone_caves"], B["meadow"])), biome_id)
    terrain_id = np.where(w2, np.where(slope > 3.2, T["CALCITE"], np.where(detail > 0.2, T["PURPLE_STAINED_CLAY"], T["MOSS"])), terrain_id)
    region_grid = np.where(w2, 22, region_grid)

    # W3 Great-Tree Deepwood (23)
    w3 = wonders_out["w3_mask"]
    r_w3 = np.hypot(xx - 820.0, zz - 722.0)
    biome_id = np.where(w3, np.where(r_w3 < 10.0, B["cherry_grove"], np.where(moist > 0.0, B["old_growth_pine_taiga"], B["dark_forest"])), biome_id)
    terrain_id = np.where(w3, np.where(r_w3 < 10.0, T["MOSS"], T["PODZOL"]), terrain_id)
    region_grid = np.where(w3, 23, region_grid)

    # W4 White Salt Lake (24)
    w4 = wonders_out["w4_mask"]
    biome_id = np.where(w4, np.where(wet_mask, B["beach"], B["desert"]), biome_id)
    terrain_id = np.where(w4, np.where(wet_mask, T["WHITE_STAINED_CLAY"], T["CALCITE"]), terrain_id)
    region_grid = np.where(w4, 24, region_grid)

    # W5 Resonant Basalt Choir (25)
    w5 = wonders_out["w5_mask"]
    biome_id = np.where(w5, np.where(height_y <= 76, B["stony_shore"], B["windswept_hills"]), biome_id)
    terrain_id = np.where(w5, np.where(slope > 3.5, T["BASALT"], T["ANDESITE"]), terrain_id)
    region_grid = np.where(w5, 25, region_grid)

    # Lacus Speculum (34)
    ls = wonders_out["lacus_speculum_mask"]
    biome_id = np.where(ls, B["river"], biome_id)
    terrain_id = np.where(ls, T["SAND"], terrain_id)
    region_grid = np.where(ls, 34, region_grid)

    # =========================================================================
    # 4. CAELUM 4 ZONES & W6
    # =========================================================================
    cae_land = (~ocean_mask) & cae_mask
    # Zone 1: Volcanic & Tropical Jungle (Z < 540)
    c_z1 = cae_land & (zz < 540)
    biome_id = np.where(c_z1, np.where(height_y >= 165, B["basalt_deltas"], np.where(moist > 0.1, B["bamboo_jungle"], B["jungle"])), biome_id)
    terrain_id = np.where(c_z1, np.where(height_y >= 165, T["BASALT"], np.where(slope > 4.0, T["STONE"], T["GRASS"])), terrain_id)
    region_grid = np.where(c_z1, 41, region_grid)

    # Zone 2: Caldera Inland Sea & Landfall (540 <= Z < 760)
    c_z2 = (cae_land | (wonders_out["w6_mask"])) & (zz >= 540) & (zz < 760)
    biome_id = np.where(c_z2, np.where(height_y >= 120, B["stony_peaks"], np.where(detail > 0.1, B["sparse_jungle"], B["meadow"])), biome_id)
    terrain_id = np.where(c_z2, np.where(height_y >= 125, T["BASALT"], np.where(slope > 4.0, T["GRANITE"], T["GRASS"])), terrain_id)
    region_grid = np.where(c_z2, 42, region_grid)

    # W6 (26) overrides Zone 2 caldera core
    w6 = wonders_out["w6_mask"]
    biome_id = np.where(w6 & wet_mask, B["lukewarm_ocean"], biome_id)
    biome_id = np.where(w6 & (~wet_mask), B["stony_peaks"], biome_id)
    terrain_id = np.where(w6 & (~wet_mask), np.where(height_y >= 150, T["CYAN_STAINED_CLAY"], T["BASALT"]), terrain_id)
    region_grid = np.where(w6, 26, region_grid)

    # Zone 3: Stratified Plateaus & Grand Canyon (760 <= Z <= 990, strictly frost-free)
    c_z3 = cae_land & (zz >= 760) & (zz <= 990)
    biome_id = np.where(c_z3, np.where(height_y >= 135, B["savanna_plateau"], np.where(slope > 4.0, B["eroded_badlands"], B["badlands"])), biome_id)
    terrain_id = np.where(c_z3, np.where(slope > 4.5, T["RED_SANDSTONE"], np.where(detail > 0.15, T["MESA"], T["RED_DESERT"])), terrain_id)
    region_grid = np.where(c_z3, 43, region_grid)

    # Zone 4: Southern Ice-Wall Archipelago (Z > 990)
    c_z4 = cae_land & (zz > 990)
    biome_id = np.where(c_z4, np.where(height_y >= 145, B["frozen_peaks"], np.where(detail > 0.25, B["ice_spikes"], B["snowy_slopes"])), biome_id)
    biome_id = np.where(c_z4 & (height_y <= 66), B["snowy_beach"], biome_id)
    terrain_id = np.where(c_z4, np.where(height_y >= 120, T["DEEP_SNOW"], np.where(slope > 4.8, T["ROCK"], T["SNOW"])), terrain_id)
    frost_mask = np.where(c_z4, np.uint8(1), frost_mask)
    region_grid = np.where(c_z4, 44, region_grid)

    # =========================================================================
    # 5. RIVERS (Solaris & Caelum)
    # =========================================================================
    non_ash_river = river_mask & (~ash_mask) & (~ocean_mask)
    biome_id = np.where(non_ash_river, np.where(frost_mask == 1, B["frozen_river"], B["river"]), biome_id)
    terrain_id = np.where(non_ash_river, T["GRAVEL"], terrain_id)

    # =========================================================================
    # 6. ASHVEIL ABSOLUTE INVARIANTS (frost_mask == 0, non-snowy emerald biomes ONLY)
    # =========================================================================
    ash_zone = ash_mask | ((zz < 280) & (~ocean_mask))
    frost_mask = np.where(ash_zone, np.uint8(0), frost_mask)
    # Strictly assign ONLY {meadow, plains, sunflower_plains, flower_forest}
    ash_biome = np.where(
        moist > 0.22,
        B["flower_forest"],
        np.where(detail > 0.20, B["sunflower_plains"], np.where(moist < -0.15, B["plains"], B["meadow"])),
    ).astype(np.int16)
    biome_id = np.where(ash_zone, ash_biome, biome_id)

    # Terrains in Ashveil: lush GRASS/MOSS interior, ANDESITE/STONE sheer cliff walls, CLAY under mirror lakes
    ash_d_coast = macro["ashveil_d_coast"]
    ash_cliff = ash_zone & (slope >= 3.8) & (ash_d_coast <= 10.0)
    terrain_id = np.where(ash_zone, np.where(moist > 0.15, T["MOSS"], T["GRASS"]), terrain_id)
    terrain_id = np.where(ash_cliff, T["ANDESITE"], terrain_id)
    terrain_id = np.where(wonders_out["w7_ditch_mask"], T["BARE_GRASS"], terrain_id)
    terrain_id = np.where(wonders_out["w7_lake_mask"], T["CLAY"], terrain_id)

    region_grid = np.where(ash_zone, 50, region_grid)
    region_grid = np.where(wonders_out["w7_mask"], 27, region_grid)

    return {
        "biome_id": biome_id,
        "terrain_id": terrain_id,
        "frost_mask": frost_mask,
        "region_grid": region_grid,
    }
