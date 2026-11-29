"""Orchestrator for Erdea v2 procedural terrain, hydrology, biome, wonder, border, and site synthesis."""

from __future__ import annotations

import json
import sys
import time
from pathlib import Path

import numpy as np
from PIL import Image

V2_DIR = Path(__file__).resolve().parent
if str(V2_DIR.parent) not in sys.path:
    sys.path.insert(0, str(V2_DIR.parent))

from v2 import config  # noqa: E402
from v2.biomes import assign_biomes_and_terrains  # noqa: E402
from v2.borders_sites import compute_kingdom_grid, snap_and_export_sites  # noqa: E402
from v2.continents import synthesize_macro_terrain  # noqa: E402
from v2.hydrology import build_hydrology  # noqa: E402
from v2.noise import thermal_erosion  # noqa: E402
from v2.wonders import apply_wilds_and_wonders  # noqa: E402


def encode_height_16bit(height_y: np.ndarray) -> np.ndarray:
    """Encode int16 height [-64..319] to big-endian uint16 grayscale [0..65535]."""
    scaled = np.rint((height_y.astype(np.float64) - config.MIN_Y) * 65535.0 / float(config.MAX_Y - config.MIN_Y))
    return np.clip(scaled, 0, 65535).astype(np.uint16)


def main() -> None:
    t0 = time.perf_counter()
    data_dir = V2_DIR / "data"
    data_dir.mkdir(parents=True, exist_ok=True)

    # Stage 1: Macro Continents & Tectonic Ridges
    t1 = time.perf_counter()
    macro = synthesize_macro_terrain()
    print(f"[Stage 1] Macro continents & ridges: {time.perf_counter() - t1:.2f}s")

    # Stage 2: Thermal Talus Erosion (protecting Ashveil sheer cliff perimeter, ocean, & Solaris fractal coast)
    t2 = time.perf_counter()
    protect_erosion = (
        (macro["ashveil_mask"] & (macro["ashveil_d_coast"] <= 14.0))
        | (macro["height"] <= config.SEA_LEVEL)
        | (macro["solaris_mask"] & (macro["height"] <= 72.0))
    )
    macro["height"] = thermal_erosion(
        macro["height"], iterations=8, talus=3.0, rate=0.25, protect_mask=protect_erosion
    )
    print(f"[Stage 2] Thermal erosion: {time.perf_counter() - t2:.2f}s")

    # Stage 3: Regional Wilds, Wonders (W1..W7), Caelum Canyon & HAMLET_BOX
    t3 = time.perf_counter()
    wonders_out = apply_wilds_and_wonders(macro)
    print(f"[Stage 3] Wilds, wonders & HAMLET_BOX: {time.perf_counter() - t3:.2f}s")

    # Stage 4: Priority-Flood & Monotonic D8 Hydrology
    t4 = time.perf_counter()
    hydro_out = build_hydrology(wonders_out)
    # Include any enclosed non-ocean land pockets (inland_low raised to 63.2) into Solaris/Caelum masks
    non_ocean = ~hydro_out["ocean_mask"]
    zz_g, xx_g = np.mgrid[0:config.DEPTH, 0:config.WIDTH]
    macro["solaris_mask"] = macro["solaris_mask"] | (non_ocean & (xx_g <= 1105) & (zz_g >= 360) & (zz_g <= 1035))
    macro["caelum_mask"] = macro["caelum_mask"] | (non_ocean & (xx_g >= 1255) & (zz_g >= 360))
    print(f"[Stage 4] Hydrology (Priority-Flood + D8): {time.perf_counter() - t4:.2f}s")

    # Stage 5: Natural-Barrier Kingdom Borders
    t5 = time.perf_counter()
    kingdom_grid = compute_kingdom_grid(macro, wonders_out, hydro_out)
    print(f"[Stage 5] Kingdom borders: {time.perf_counter() - t5:.2f}s")

    # Stage 6: Biomes, Terrains, Frost & Region Grid
    t6 = time.perf_counter()
    bio_out = assign_biomes_and_terrains(macro, wonders_out, hydro_out, kingdom_grid)
    print(f"[Stage 6] Biomes, terrains & frost: {time.perf_counter() - t6:.2f}s")

    # Stage 7: Site Local Pads, SafeArrival Snapping, Trunk Road, Dungeons & v2-locations.json
    t7 = time.perf_counter()
    loc_path = V2_DIR / "v2-locations.json"
    payload = snap_and_export_sites(macro, wonders_out, hydro_out, bio_out, kingdom_grid, loc_path)
    print(f"[Stage 7] Sites, trunk road & dungeons: {time.perf_counter() - t7:.2f}s")

    # Finalize outputs after Stage 7 local pad updates
    height_y = hydro_out["height_y"]
    water_y = hydro_out["water_y"]
    # Final safety guard on water_y dry sentinel
    water_y = np.where(water_y > height_y, water_y, np.int16(config.MIN_Y))

    height_u16 = encode_height_16bit(height_y)
    Image.fromarray(height_u16, mode="I;16").save(data_dir / "height_16bit.png")

    np.save(data_dir / "height_y.npy", height_y.astype(np.int16))
    np.save(data_dir / "water_y.npy", water_y.astype(np.int16))
    np.save(data_dir / "biome_id.npy", bio_out["biome_id"].astype(np.int16))
    np.save(data_dir / "terrain_id.npy", bio_out["terrain_id"].astype(np.uint8))
    np.save(data_dir / "frost_mask.npy", bio_out["frost_mask"].astype(np.uint8))
    np.save(data_dir / "kingdom_grid.npy", kingdom_grid.astype(np.int8))
    np.save(data_dir / "region_grid.npy", bio_out["region_grid"].astype(np.int16))

    (data_dir / "terrain_palette.json").write_text(
        json.dumps(config.TERRAIN_PALETTE, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    (data_dir / "region_legend.json").write_text(
        json.dumps({str(k): v for k, v in config.REGION_LEGEND.items()}, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    ash_cols = int((~hydro_out["ocean_mask"] & macro["ashveil_mask"]).sum())
    sol_cols = int((~hydro_out["ocean_mask"] & macro["solaris_mask"]).sum())
    cae_cols = int((~hydro_out["ocean_mask"] & macro["caelum_mask"]).sum())
    riv_cols = int(hydro_out["river_mask"].sum())
    print(
        f"[Done] Total {time.perf_counter() - t0:.2f}s | "
        f"Solaris={sol_cols:,} Caelum={cae_cols:,} Ashveil={ash_cols:,} River={riv_cols:,} | "
        f"TrunkRoad={payload['trunk_road']['length_px']} px | Locations={len(payload['locations'])}"
    )


if __name__ == "__main__":
    main()
