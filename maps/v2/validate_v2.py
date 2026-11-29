"""Automated invariant & contract validator for Erdea v2 generated terrain, hydrology, biomes, and coordinates."""

from __future__ import annotations

import json
import math
import sys
from collections import deque
from pathlib import Path

import numpy as np
from PIL import Image
from scipy import ndimage

V2_DIR = Path(__file__).resolve().parent
if str(V2_DIR.parent) not in sys.path:
    sys.path.insert(0, str(V2_DIR.parent))

from v2 import config  # noqa: E402


def validate_all() -> list[str]:
    """Run all M2 verification checks. Returns list of failure messages (empty = PASS)."""
    failures: list[str] = []
    data_dir = V2_DIR / "data"

    # 1. File existence, shapes, dtypes, and 16-bit PNG round-trip
    required_files = [
        "height_16bit.png", "height_y.npy", "water_y.npy", "biome_id.npy",
        "terrain_id.npy", "terrain_palette.json", "frost_mask.npy",
        "kingdom_grid.npy", "region_grid.npy", "region_legend.json",
    ]
    for fn in required_files:
        if not (data_dir / fn).exists():
            failures.append(f"Missing required data file: maps/v2/data/{fn}")
    loc_path = V2_DIR / "v2-locations.json"
    if not loc_path.exists():
        failures.append("Missing required JSON: maps/v2/v2-locations.json")
    if failures:
        return failures

    height_y = np.load(data_dir / "height_y.npy")
    water_y = np.load(data_dir / "water_y.npy")
    biome_id = np.load(data_dir / "biome_id.npy")
    terrain_id = np.load(data_dir / "terrain_id.npy")
    frost_mask = np.load(data_dir / "frost_mask.npy")
    kingdom_grid = np.load(data_dir / "kingdom_grid.npy")
    region_grid = np.load(data_dir / "region_grid.npy")
    palette = json.loads((data_dir / "terrain_palette.json").read_text(encoding="utf-8"))
    legend = json.loads((data_dir / "region_legend.json").read_text(encoding="utf-8"))
    loc_data = json.loads(loc_path.read_text(encoding="utf-8"))

    expected_shape = (config.DEPTH, config.WIDTH)
    for name, arr, dtype in [
        ("height_y", height_y, np.int16),
        ("water_y", water_y, np.int16),
        ("biome_id", biome_id, np.int16),
        ("terrain_id", terrain_id, np.uint8),
        ("frost_mask", frost_mask, np.uint8),
        ("kingdom_grid", kingdom_grid, np.int8),
        ("region_grid", region_grid, np.int16),
    ]:
        if arr.shape != expected_shape:
            failures.append(f"{name}.npy shape {arr.shape} != {expected_shape}")
        if arr.dtype != dtype:
            failures.append(f"{name}.npy dtype {arr.dtype} != {dtype}")

    if int(height_y.min()) < config.MIN_Y or int(height_y.max()) > config.MAX_Y:
        failures.append(f"height_y out of [-64, 319]: [{height_y.min()}, {height_y.max()}]")

    # CRITICAL Tile.setWaterLevel unsigned wrap check: NEVER < -64
    if int(water_y.min()) < config.MIN_Y:
        failures.append(f"water_y has value < -64 ({water_y.min()}) which wraps around in WorldPainter Tile.setWaterLevel!")

    # PNG round-trip check
    png = Image.open(data_dir / "height_16bit.png")
    if png.size != (config.WIDTH, config.DEPTH):
        failures.append(f"height_16bit.png size {png.size} != ({config.WIDTH}, {config.DEPTH})")
    png_arr = np.array(png)
    rt_y = np.rint(png_arr.astype(np.float64) * 383.0 / 65535.0).astype(np.int16) - 64
    max_err = int(np.max(np.abs(rt_y - height_y)))
    if max_err != 0:
        failures.append(f"height_16bit.png round-trip max error = {max_err} (expected 0)")

    # 2. WPCore Biome IDs & Terrain Enum Names
    unique_biomes = set(np.unique(biome_id).tolist())
    invalid_biomes = unique_biomes - config.VALID_BIOME_IDS
    if invalid_biomes:
        failures.append(f"Invalid Minecraft1_21Biomes IDs in biome_id.npy: {sorted(invalid_biomes)}")

    if int(terrain_id.max()) >= len(palette):
        failures.append(f"terrain_id max {terrain_id.max()} >= palette len {len(palette)}")
    if "AMETHYST" in palette:
        failures.append("terrain_palette.json contains invalid unconfigured enum 'AMETHYST'")

    # 3. Continent Envelopes, Ocean Gaps & Ashveil Invariants
    H, W = expected_shape
    zz, xx = np.mgrid[0:H, 0:W]
    dry_land = (height_y > config.SEA_LEVEL) | (water_y <= height_y)
    non_sea_land = (water_y != config.SEA_LEVEL) & (height_y > config.SEA_LEVEL)

    # Solaris eastmost land (X <= 1100, Z >= 365) vs Caelum westmost land (X >= 1250, Z >= 365)
    sol_cols_x = xx[non_sea_land & (xx <= 1110) & (zz >= 365)]
    cae_cols_x = xx[non_sea_land & (xx >= 1250) & (zz >= 365)]
    if sol_cols_x.size == 0 or cae_cols_x.size == 0:
        failures.append("Missing Solaris or Caelum land columns")
    else:
        ocean_gap = int(cae_cols_x.min()) - int(sol_cols_x.max())
        if not (188 <= ocean_gap <= 202):
            failures.append(f"Solaris<->Caelum ocean gap {ocean_gap} px outside [188, 202] (sol_max={sol_cols_x.max()}, cae_min={cae_cols_x.min()})")

    # Ashveil checks (Z <= 270, X 640..1240)
    ash_region = (zz <= 270) & (xx >= 630) & (xx <= 1250)
    ash_land = ash_region & non_sea_land
    ash_land_count = int(ash_land.sum())
    if ash_land_count < 95000:
        failures.append(f"Ashveil land columns {ash_land_count} < 95,000")
    if int(frost_mask[ash_region].max()) != 0:
        failures.append("frost_mask != 0 found in Ashveil!")
    ash_biomes = set(np.unique(biome_id[ash_land]).tolist())
    bad_ash_biomes = ash_biomes - config.ASHVEIL_ALLOWED_BIOMES
    if bad_ash_biomes:
        failures.append(f"Ashveil contains non-emerald/snowy biomes: {sorted(bad_ash_biomes)}")

    # Ashveil <-> Solaris/Caelum N-S gap >= 90 px
    south_land_z = zz[non_sea_land & (zz >= 350)]
    ash_land_z = zz[ash_land]
    if south_land_z.size and ash_land_z.size:
        ns_gap = int(south_land_z.min()) - int(ash_land_z.max())
        if ns_gap < 90:
            failures.append(f"Ashveil<->South ocean gap {ns_gap} px < 90")

    # 4. Hydrology Invariants & Global Reverse-BFS Monotonic Drainage
    # Compute true border-connected ocean
    sea_cand = (water_y == config.SEA_LEVEL) & (height_y < config.SEA_LEVEL)
    sea_lbl, _ = ndimage.label(sea_cand, structure=np.ones((3, 3), dtype=int))
    b_lbl = np.unique(np.concatenate([sea_lbl[0, :], sea_lbl[-1, :], sea_lbl[:, 0], sea_lbl[:, -1]]))
    b_lbl = b_lbl[b_lbl > 0]
    ocean_true = np.isin(sea_lbl, b_lbl)

    non_ocean_62 = int(((~ocean_true) & (water_y == config.SEA_LEVEL)).sum())
    if non_ocean_62 > 0:
        failures.append(f"{non_ocean_62} non-ocean pixels erroneously have water_y == 62!")
    ocean_kingdom = int((ocean_true & (kingdom_grid != 0)).sum())
    if ocean_kingdom > 0:
        failures.append(f"{ocean_kingdom} ocean_true pixels have non-zero kingdom_grid!")

    # Check dry basins stay dry (W1 core, Undead sinkholes & bbox hy<=62, Caelum Grand Canyon)
    w1_core = (xx >= 700) & (xx <= 738) & (zz >= 492) & (zz <= 532) & (height_y <= 60)
    if w1_core.any() and int((water_y[w1_core] > height_y[w1_core]).sum()) > 0:
        failures.append("W1 Vitrified Rift dry floor was erroneously flooded!")
    ux0, uz0, ux1, uz1 = config.BBOX_WILD_UNDEAD
    undead_low_wet = int(((xx >= ux0) & (xx <= ux1) & (zz >= uz0) & (zz <= uz1) & (height_y <= config.SEA_LEVEL) & (water_y > height_y)).sum())
    if undead_low_wet > 0:
        failures.append(f"Undead Plains sinkholes/lows (635..780, 770..895) have {undead_low_wet} wet pixels with hy <= 62!")
    undead_r13_low_wet = int(((region_grid == 13) & (height_y <= config.SEA_LEVEL) & (water_y > height_y)).sum())
    if undead_r13_low_wet > 0:
        failures.append(f"wild-undead (region 13) has {undead_r13_low_wet} wet sinkhole pixels!")
    cae_can_core = (region_grid == 43) & (height_y <= 61)
    if cae_can_core.any() and int((water_y[cae_can_core] > height_y[cae_can_core]).sum()) > 0:
        failures.append("Caelum Grand Canyon dry floor was erroneously flooded!")

    # Check river biome pixels are flooded (height_y < water_y)
    river_px = (biome_id == config.BIOME_NAME_TO_ID["river"]) | (biome_id == config.BIOME_NAME_TO_ID["frozen_river"])
    if int(river_px.sum()) < 500:
        failures.append(f"Too few river pixels ({int(river_px.sum())})")
    dry_river = river_px & (water_y <= height_y)
    if int(dry_river.sum()) > 0:
        failures.append(f"{int(dry_river.sum())} river pixels have dry gaps (water_y <= height_y)!")

    # Global reverse-BFS monotonic drainage reachability from ocean_true
    wet_mask = water_y > height_y
    reachable = ocean_true.copy()
    q = deque(zip(*np.where(ocean_true)))
    while q:
        cz, cx = q.popleft()
        cwy = int(water_y[cz, cx])
        for dz in (-1, 0, 1):
            for dx in (-1, 0, 1):
                if dz == 0 and dx == 0:
                    continue
                nz, nx = cz + dz, cx + dx
                if 0 <= nz < H and 0 <= nx < W and not reachable[nz, nx]:
                    if wet_mask[nz, nx] and int(water_y[nz, nx]) >= cwy:
                        reachable[nz, nx] = True
                        q.append((nz, nx))

    unreached_rivers = int((river_px & (~reachable)).sum())
    if unreached_rivers > 0:
        failures.append(f"{unreached_rivers} river pixels cannot drain monotonically to ocean_true!")

    # Check Lacus Speculum (water_y = 70), W2 (132,108,86), W4 (69), W6 (72), W7 (96,102), Night City canals (63)
    ls_wet = (region_grid == 34) & wet_mask
    if not ls_wet.any() or set(np.unique(water_y[ls_wet]).tolist()) != {70}:
        failures.append(f"Lacus Speculum water_y invalid: {np.unique(water_y[ls_wet]) if ls_wet.any() else 'empty'}")
    elif not (ls_wet & reachable).any() or int((ls_wet & (~reachable)).sum()) > 0:
        failures.append(f"Lacus Speculum has {int((ls_wet & (~reachable)).sum())} pixels not draining to ocean_true!")

    w4_wet = (region_grid == 24) & wet_mask
    if not w4_wet.any() or set(np.unique(water_y[w4_wet]).tolist()) != {69}:
        failures.append(f"W4 White Salt Lake water_y invalid: {np.unique(water_y[w4_wet]) if w4_wet.any() else 'empty'}")

    w6_wet = (region_grid == 26) & (biome_id == config.BIOME_NAME_TO_ID["lukewarm_ocean"]) & wet_mask
    if not w6_wet.any() or set(np.unique(water_y[w6_wet]).tolist()) != {72}:
        failures.append(f"W6 Caldera Sea water_y invalid: {np.unique(water_y[w6_wet]) if w6_wet.any() else 'empty'}")
    elif not (w6_wet & reachable).any() or int((w6_wet & (~reachable)).sum()) > 0:
        failures.append(f"W6 Caldera Sea has {int((w6_wet & (~reachable)).sum())} pixels not draining to ocean_true!")

    w7_wet = (region_grid == 27) & wet_mask
    if not w7_wet.any() or not set(np.unique(water_y[w7_wet]).tolist()).issubset({96, 102}):
        failures.append(f"W7 Mirror Lakes water_y invalid: {np.unique(water_y[w7_wet]) if w7_wet.any() else 'empty'}")

    w2_wet = (region_grid == 22) & wet_mask
    w2_levels = set(np.unique(water_y[w2_wet]).tolist()) if w2_wet.any() else set()
    if not {132, 108, 86}.issubset(w2_levels):
        failures.append(f"W2 Crystal Cascade missing 3-tier water_y {{132,108,86}}: got {sorted(w2_levels)}")
    elif not (w2_wet & reachable).any() or int((w2_wet & (~reachable)).sum()) > 0:
        failures.append(f"W2 Crystal Cascade has {int((w2_wet & (~reachable)).sum())} pixels not draining to ocean_true!")

    nc_canals = (region_grid == 14) & river_px & wet_mask
    if not nc_canals.any() or int((nc_canals & (~reachable)).sum()) > 0:
        failures.append(f"Night City canals have {int((nc_canals & (~reachable)).sum())} pixels not draining to ocean_true!")

    # 4-neighbor water bank containment invariant: zero water-to-dry edges where H_dry < W_water
    bank_leaks = 0
    dry_mask = ~wet_mask
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        h_n = np.roll(np.roll(height_y, -dz, axis=0), -dx, axis=1)
        dry_n = np.roll(np.roll(dry_mask, -dz, axis=0), -dx, axis=1)
        valid = np.ones((H, W), dtype=bool)
        if dz == -1:
            valid[0, :] = False
        elif dz == 1:
            valid[-1, :] = False
        if dx == -1:
            valid[:, 0] = False
        elif dx == 1:
            valid[:, -1] = False
        bank_leaks += int(np.sum(valid & wet_mask & dry_n & (h_n < water_y)))
    if bank_leaks > 0:
        failures.append(f"Water bank containment violation: {bank_leaks} water-to-dry edge(s) where H_dry < W_water!")

    # Zero non-ocean land pockets left with region_grid == 0
    unassigned_land = int(((~ocean_true) & (region_grid == 0)).sum())
    if unassigned_land > 0:
        failures.append(f"{unassigned_land} non-ocean pixels have region_grid == 0!")

    # Caelum Zone 3 frost_mask == 0 (Z <= 990) & no plains(1) leak in Z1/Z4
    cae_z3_frost = int(frost_mask[(xx >= 1250) & (zz >= 760) & (zz <= 990)].max())
    if cae_z3_frost != 0:
        failures.append("Caelum Zone 3 (Z <= 990) has non-zero frost_mask!")
    cae_z1_plains = int(((~ocean_true) & (xx >= 1250) & (zz >= 365) & (zz < 540) & (biome_id == config.BIOME_NAME_TO_ID["plains"])).sum())
    cae_z4_plains = int(((~ocean_true) & (xx >= 1250) & (zz > 990) & (biome_id == config.BIOME_NAME_TO_ID["plains"])).sum())
    if cae_z1_plains > 0 or cae_z4_plains > 0:
        failures.append(f"Caelum plains(1) leak: Z1={cae_z1_plains}, Z4={cae_z4_plains}")

    # Maelstrom Storm Belt deep seabed Y 16..28 (X 1135..1230, Z 450..690)
    mx0, mz0, mx1, mz1 = config.BBOX_MAELSTROM
    mael_hy = height_y[mz0:mz1 + 1, mx0:mx1 + 1]
    mael_min = int(mael_hy.min())
    mael_deep_cnt = int(((mael_hy >= 16) & (mael_hy <= 28)).sum())
    if mael_min > 24 or mael_deep_cnt < 3000:
        failures.append(f"Maelstrom seabed bathymetry degraded: min_hy={mael_min}, count_16_28={mael_deep_cnt}")

    # Ashveil 2 canyon landing shoreline ramp continuity (<= 3 m step above SEA=62 at mouth)
    for lname, lx, lz_in in [("SW", 790.0, 222.0), ("SE", 1055.0, 218.0)]:
        canyon_x = lx + 4.0 * np.sin((zz - lz_in) * 0.14)
        in_mouth = (~ocean_true) & (zz >= lz_in) & (zz <= 265) & (np.abs(xx - canyon_x) <= 2.5)
        if not in_mouth.any():
            failures.append(f"Ashveil {lname} landing corridor missing!")
        else:
            lz_coast = int(zz[in_mouth].max())
            mouth_min_y = int(height_y[lz_coast, np.abs(xx[lz_coast] - (lx + 4.0 * math.sin((lz_coast - lz_in) * 0.14))) <= 2.5].min())
            if mouth_min_y > config.SEA_LEVEL + 3:
                failures.append(f"Ashveil {lname} landing shoreline at Z={lz_coast} has sheer drop: min_y={mouth_min_y} > 65")

    # Max straight axis-aligned kingdom-kingdom border run on flat plains < 30 px
    gy_b, gx_b = np.gradient(height_y.astype(np.float32))
    slope_b = np.hypot(gx_b, gy_b)
    flat_plains = (slope_b <= 2.5) & (~river_px)
    max_straight_flat = 0
    # Vertical border edges (between col x and x+1)
    v_edge = (kingdom_grid[:, :-1] > 0) & (kingdom_grid[:, 1:] > 0) & (kingdom_grid[:, :-1] != kingdom_grid[:, 1:]) & flat_plains[:, :-1] & flat_plains[:, 1:]
    for x in range(v_edge.shape[1]):
        if not v_edge[:, x].any():
            continue
        col = v_edge[:, x]
        run = 0
        for v in col:
            run = run + 1 if v else 0
            if run > max_straight_flat:
                max_straight_flat = run
    # Horizontal border edges (between row z and z+1)
    h_edge = (kingdom_grid[:-1, :] > 0) & (kingdom_grid[1:, :] > 0) & (kingdom_grid[:-1, :] != kingdom_grid[1:, :]) & flat_plains[:-1, :] & flat_plains[1:, :]
    for z in range(h_edge.shape[0]):
        if not h_edge[z, :].any():
            continue
        row = h_edge[z, :]
        run = 0
        for v in row:
            run = run + 1 if v else 0
            if run > max_straight_flat:
                max_straight_flat = run
    if max_straight_flat >= 30:
        failures.append(f"Straight axis-aligned kingdom border run on flat plains = {max_straight_flat} px >= 30!")

    # Caveat 1 Rule 7: vitrified rock sill >= 72 along X 690..720, Z 540..545
    sill_min = int(height_y[540:546, 690:721].min())
    if sill_min < 72:
        failures.append(f"Caveat 1 Rule 7 sill between Lacus Speculum and W1 dropped below Y=72: min={sill_min}")

    # Caveat 1 Rule 6: 등잔가 SW corner (962..975, 700..710) must be night-city (14), not Great Marsh (10)
    if int((region_grid[700:711, 962:976] == 10).sum()) > 0:
        failures.append("Caveat 1 Rule 6 violated: night-city SW corner still marked as Great Marsh!")

    # region_grid IDs all in region_legend.json
    unknown_reg = set(np.unique(region_grid).tolist()) - {int(k) for k in legend.keys()}
    if unknown_reg:
        failures.append(f"Unknown region_grid IDs: {sorted(unknown_reg)}")

    # Ashveil sheer cliffs >= 112
    if int(height_y[ash_land].max()) < 112:
        failures.append(f"Ashveil cliff perimeter max Y={height_y[ash_land].max()} < 112")

    # 5. v2-locations.json Contract, Settlements, HAMLET_BOX, Trunk Road, Dungeons
    for key in ["world", "scale", "width", "depth", "pixels_to_blocks", "map_origin", "axis", "planned_routes", "locations"]:
        if key not in loc_data:
            failures.append(f"v2-locations.json missing top-level key '{key}'")
    if loc_data.get("world") != config.WORLD_NAME:
        failures.append(f"v2-locations.json world={loc_data.get('world')} != {config.WORLD_NAME}")
    if loc_data.get("width") != config.WIDTH or loc_data.get("depth") != config.DEPTH:
        failures.append("v2-locations.json width/depth mismatch")
    if loc_data.get("pixels_to_blocks") != 1:
        failures.append(f"pixels_to_blocks must be 1, got {loc_data.get('pixels_to_blocks')}")
    if loc_data.get("axis") != {"right": "positive_x", "down": "positive_z"}:
        failures.append(f"axis mismatch: {loc_data.get('axis')}")

    trunk_len = float(loc_data.get("trunk_road", {}).get("length_px", 0.0))
    if not (1100.0 <= trunk_len <= 1130.0):
        failures.append(f"E-W Royal Trunk Road length {trunk_len} px outside [1100, 1130]")

    # Interpolated trunk_road polyline checks: max_y <= 125, 0 wet pixels
    trunk_poly = loc_data.get("trunk_road", {}).get("polyline", [])
    if len(trunk_poly) < 2:
        failures.append("trunk_road.polyline is missing or too short")
    else:
        tr_max_y = 0
        tr_wet_px = 0
        for (x0, z0), (x1, z1) in zip(trunk_poly[:-1], trunk_poly[1:]):
            steps = max(abs(x1 - x0), abs(z1 - z0), 1)
            for s in range(steps + 1):
                t = s / steps
                px = int(round(x0 + (x1 - x0) * t))
                pz = int(round(z0 + (z1 - z0) * t))
                hy = int(height_y[pz, px])
                wy = int(water_y[pz, px])
                if hy > tr_max_y:
                    tr_max_y = hy
                if wy > hy:
                    tr_wet_px += 1
        if tr_max_y > 125:
            failures.append(f"trunk_road interpolated polyline climbs to Y={tr_max_y} > 125")
        if tr_wet_px > 0:
            failures.append(f"trunk_road interpolated polyline hits {tr_wet_px} wet pixels!")

    locs = loc_data.get("locations", [])
    by_id = {l["id"]: l for l in locs}
    if len(by_id) != len(locs):
        failures.append("Duplicate location IDs in v2-locations.json")

    for a_id, b_id in loc_data.get("planned_routes", []):
        if a_id not in by_id or b_id not in by_id:
            failures.append(f"planned_routes references missing ID: {[a_id, b_id]}")

    # Check all 42 settlements
    settlement_ids = {s[0] for s in config.SETTLEMENTS}
    missing_s = settlement_ids - set(by_id.keys())
    if missing_s:
        failures.append(f"Missing settlements: {sorted(missing_s)}")
    for sid, _, _, kingdom, _, _, ymin, ymax, _ in config.SETTLEMENTS:
        if sid in by_id:
            s = by_id[sid]
            hy = int(height_y[s["z"], s["x"]])
            if not (ymin <= hy <= ymax):
                failures.append(f"Settlement {sid} ground Y={hy} outside [{ymin}, {ymax}]")
            if int(kingdom_grid[s["z"], s["x"]]) != config.KINGDOM_METADATA[kingdom]["num"]:
                failures.append(f"Settlement {sid} not inside {kingdom} territory in kingdom_grid.npy")

    # Check all teleport=true pins satisfy SafeArrival ground invariants
    magma_idx = config.TERRAIN_INDEX.get("MAGMA", -1)
    for loc in locs:
        x, y, z = int(loc["x"]), int(loc["y"]), int(loc["z"])
        if not (0 <= x < W and 0 <= z < H):
            failures.append(f"Location {loc['id']} out of bounds ({x}, {z})")
            continue
        if loc.get("teleport"):
            hy = int(height_y[z, x])
            wy = int(water_y[z, x])
            if wy > hy:
                failures.append(f"Teleportable pin {loc['id']} is underwater at ({x},{z}): height={hy}, water={wy}")
            if hy > 317:
                failures.append(f"Teleportable pin {loc['id']} too high ({hy} > 317) for SafeArrival")
            if y != hy + 1:
                failures.append(f"Teleportable pin {loc['id']} y={y} != height_y+1 ({hy + 1})")
            if int(terrain_id[z, x]) == magma_idx:
                failures.append(f"Teleportable pin {loc['id']} sits on MAGMA hazard")

    # Check 55 Solaris + 10 Expedition dungeons + 9 Sanctuaries
    expected_dungeons = {d[0] for d in config.SOLARIS_DUNGEONS + config.EXPEDITION_DUNGEONS}
    actual_dungeons = [l for l in locs if l["type"] == "dungeon"]
    actual_d_ids = {l["id"] for l in actual_dungeons}
    if actual_d_ids != expected_dungeons:
        failures.append(f"Dungeon set mismatch: missing={expected_dungeons - actual_d_ids}, extra={actual_d_ids - expected_dungeons}")

    expected_sanc = {s[0] for s in config.SANCTUARIES}
    if not expected_sanc.issubset(set(by_id.keys())):
        failures.append(f"Missing sanctuaries: {expected_sanc - set(by_id.keys())}")

    # Check mandatory v2 dungeon updates (d-sss-01, d-ss-02, d-s-02, d-s-03, d-s-04)
    v2_checks = [
        ("d-sss-01", None, 165, 245, (245, 445, 340, 555)),
        ("d-ss-02", "K06", 150, 210, None),
        ("d-s-02", "K02", 115, 160, None),
        ("d-s-03", "K04", 125, 175, None),
        ("d-s-04", None, 68, 88, (635, 770, 780, 895)),
    ]
    for did, req_k, y_lo, y_hi, bbox in v2_checks:
        d = by_id[did]
        gh = int(height_y[d["z"], d["x"]])
        if not (y_lo <= gh <= y_hi):
            failures.append(f"v2 dungeon {did} ground Y={gh} outside [{y_lo}, {y_hi}]")
        if req_k is not None and d.get("kingdom") != req_k:
            failures.append(f"v2 dungeon {did} kingdom={d.get('kingdom')} != {req_k}")
        if bbox is not None:
            bx0, bz0, bx1, bz1 = bbox
            if not (bx0 <= d["x"] <= bx1 and bz0 <= d["z"] <= bz1):
                failures.append(f"v2 dungeon {did} ({d['x']}, {d['z']}) outside bbox {bbox}")

    # Check HAMLET_BOX exclusion, inter-dungeon >=16, port/border >=18, tier distances, 등잔가 exemption
    hx0, hz0, hx1, hz1 = config.HAMLET_BOX
    nx0, nz0, nx1, nz1 = config.BBOX_NIGHT_CITY
    all_settle = [by_id[s[0]] for s in config.SETTLEMENTS if s[0] in by_id]
    non_nc_settle = [s for s in all_settle if s["id"] != "k05-metropolis-1"]
    pb_locs = [l for l in locs if l["type"] in ("port", "border") or l["id"] in config.PORT_GATE_SETTLEMENT_IDS]

    for i, d in enumerate(actual_dungeons):
        dx, dz = d["x"], d["z"]
        if hx0 <= dx <= hx1 and hz0 <= dz <= hz1:
            failures.append(f"Dungeon {d['id']} inside HAMLET_BOX at ({dx}, {dz})!")
        is_nc = d.get("sector") == "night_city" and (nx0 <= dx <= nx1 and nz0 <= dz <= nz1)
        s_list = non_nc_settle if is_nc else all_settle
        min_s = min(math.hypot(dx - s["x"], dz - s["z"]) for s in s_list)
        req_s = config.TIER_MIN_DIST[d["rank"]]
        if min_s < req_s - 1e-6:
            failures.append(f"Dungeon {d['id']} ({d['rank']}) min settlement dist {min_s:.2f} < {req_s}")
        if not is_nc and pb_locs:
            min_pb = min(math.hypot(dx - p["x"], dz - p["z"]) for p in pb_locs)
            if min_pb < 18.0 - 1e-6:
                failures.append(f"Dungeon {d['id']} min port/border dist {min_pb:.2f} < 18")
        for j in range(i + 1, len(actual_dungeons)):
            d2 = actual_dungeons[j]
            dd = math.hypot(dx - d2["x"], dz - d2["z"])
            if dd < 16.0 - 1e-6:
                failures.append(f"Dungeons {d['id']} and {d2['id']} too close: {dd:.2f} < 16")

    return failures


def main() -> None:
    failures = validate_all()
    if failures:
        print(f"VALIDATION FAILED ({len(failures)} issues):")
        for f in failures:
            print(f"  - {f}")
        sys.exit(1)
    print("VALIDATION PASSED: 100% of M2 invariants & contracts satisfied!")


if __name__ == "__main__":
    main()
