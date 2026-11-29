# -*- coding: utf-8 -*-
"""
Opaque-box validators for F11: WorldPainter 2.27.1 .world & Minecraft 1.21.8 (.mca) export.
Imports tests/e2e/mca_reader.py strictly read-only with bytecode disabled, and adds
1.21.8 4x4x4 biome palette decoding + section-scan surface/water fallback for unvisited
WorldPainter chunks (DataVersion 2860, empty Heightmaps).
"""

from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple

import numpy as np

from conftest_v2 import CANVAS_DEPTH, CANVAS_WIDTH, SEA_LEVEL, load_legacy_module

NON_SOLID_SURFACE = {
    "air", "cave_air", "void_air", "water", "lava",
    "short_grass", "tall_grass", "fern", "large_fern",
    "seagrass", "tall_seagrass", "kelp", "kelp_plant",
    "dandelion", "poppy", "blue_orchid", "vine", "lily_pad",
    "oak_leaves", "spruce_leaves", "birch_leaves", "jungle_leaves",
    "dark_oak_leaves", "acacia_leaves", "mangrove_leaves", "cherry_leaves",
    "pale_oak_leaves", "azalea_leaves", "flowering_azalea_leaves",
}

SNOW_ICE_BLOCKS = {
    "snow", "snow_block", "powder_snow", "ice", "packed_ice", "blue_ice", "frosted_ice",
}

PASSABLE_FEET = ("air", "cave_air", "void_air", "short_grass", "tall_grass", "fern")
PASSABLE_HEAD = ("air", "cave_air", "void_air")


def _ok(details: Optional[dict] = None) -> dict:
    return {"passed": True, "errors": [], "details": details or {}}


def _fail(errors: List[str], details: Optional[dict] = None) -> dict:
    return {"passed": False, "errors": list(errors), "details": details or {}}


class V2WorldReader:
    """Extends legacy MultiRegionReader with biome decoding and section-scan surface/water."""

    def __init__(self, region_dir: Path, legacy_root: Optional[Path] = None):
        self._mca = load_legacy_module("mca_reader", legacy_root)
        self.reader = self._mca.MultiRegionReader(str(region_dir))

    def has_chunk(self, cx: int, cz: int) -> bool:
        return self.reader.has_chunk(cx, cz)

    def get_chunk(self, cx: int, cz: int) -> Optional[dict]:
        return self.reader.get_chunk(cx, cz)

    def get_block_name(self, x: int, y: int, z: int) -> str:
        return self.reader.get_block_name(x, y, z)

    def get_biome(self, x: int, y: int, z: int) -> str:
        chunk = self.get_chunk(x >> 4, z >> 4)
        if not chunk:
            return "minecraft:unknown"
        sec_y = y >> 4
        target_sec = None
        for sec in chunk.get("sections", []):
            if sec.get("Y") == sec_y:
                target_sec = sec
                break
        if not target_sec or "biomes" not in target_sec:
            return "minecraft:unknown"
        biomes = target_sec["biomes"]
        palette = biomes.get("palette", [])
        if not palette:
            return "minecraft:unknown"
        if len(palette) == 1:
            return str(palette[0])
        data = biomes.get("data")
        if not data:
            return str(palette[0])
        bits = max(1, (len(palette) - 1).bit_length())
        per_word = 64 // bits
        bx = (x & 15) >> 2
        by = (y & 15) >> 2
        bz = (z & 15) >> 2
        idx = by * 16 + bz * 4 + bx
        w_idx = idx // per_word
        if w_idx >= len(data):
            return str(palette[0])
        word = data[w_idx] & 0xFFFFFFFFFFFFFFFF
        entry = (word >> ((idx % per_word) * bits)) & ((1 << bits) - 1)
        return str(palette[entry]) if entry < len(palette) else str(palette[0])

    def get_column_surface_and_water(self, x: int, z: int) -> Tuple[Optional[int], str, Optional[int]]:
        """
        Return (top_solid_y, top_solid_block, top_water_y) scanning sections top-down.
        """
        chunk = self.get_chunk(x >> 4, z >> 4)
        if not chunk:
            return None, "missing_chunk", None
        secs = sorted(
            [s for s in chunk.get("sections", []) if "block_states" in s and s.get("Y") is not None],
            key=lambda s: int(s["Y"]),
            reverse=True,
        )
        top_water_y: Optional[int] = None
        for sec in secs:
            sy = int(sec["Y"])
            bs = sec["block_states"]
            palette = bs.get("palette", [])
            if not palette:
                continue
            # Fast skip if entire section is single air block
            if len(palette) == 1:
                bname = palette[0].get("Name", "minecraft:air").split(":")[-1]
                if bname in ("air", "cave_air", "void_air"):
                    continue
                if bname == "water":
                    if top_water_y is None:
                        top_water_y = sy * 16 + 15
                    continue
                if bname not in NON_SOLID_SURFACE:
                    return sy * 16 + 15, bname, top_water_y
            for ly in range(15, -1, -1):
                y = sy * 16 + ly
                bname = self.get_block_name(x, y, z)
                if bname in ("air", "cave_air", "void_air"):
                    continue
                if bname == "water" or bname in ("seagrass", "tall_seagrass", "kelp", "kelp_plant"):
                    if bname == "water" and top_water_y is None:
                        top_water_y = y
                    continue
                if bname not in NON_SOLID_SURFACE:
                    return y, bname, top_water_y
        return None, "air", top_water_y


def check_f11_world_files_and_level_dat(
    world_file: Path,
    export_scripts: List[Path],
    world_dir: Path,
    min_world_bytes: int = 1_000_000,
    legacy_root: Optional[Path] = None,
) -> dict:
    errors: List[str] = []
    if not world_file.is_file():
        errors.append(f"Missing .world file: {world_file}")
    elif world_file.stat().st_size < min_world_bytes:
        errors.append(f".world file {world_file} too small: {world_file.stat().st_size} < {min_world_bytes} B")

    if not any(p.is_file() for p in export_scripts):
        errors.append(f"Missing WorldPainter export script (checked {[str(p) for p in export_scripts]})")

    level_dat = world_dir / "level.dat"
    if not level_dat.is_file():
        errors.append(f"Missing level.dat: {level_dat}")
        return _fail(errors)

    mca = load_legacy_module("mca_reader", legacy_root)
    try:
        nbt = mca.read_nbt_file(str(level_dat))
        data = nbt.get("Data", nbt)
    except Exception as exc:
        return _fail([f"Failed reading level.dat: {exc}"])

    if data.get("LevelName") != "world_three_continents_v2":
        errors.append(f"level.dat LevelName '{data.get('LevelName')}' != 'world_three_continents_v2'")
    if data.get("DataVersion") != 4440:
        errors.append(f"level.dat DataVersion {data.get('DataVersion')} != 4440 (1.21.8)")
    ver = data.get("Version", {})
    if ver.get("Id") != 4440 or ver.get("Name") != "1.21.8":
        errors.append(f"level.dat Version {ver} != {{Id: 4440, Name: '1.21.8'}}")

    return _fail(errors, {"DataVersion": data.get("DataVersion"), "LevelName": data.get("LevelName")}) if errors else _ok(
        {"DataVersion": data.get("DataVersion"), "LevelName": data.get("LevelName")}
    )


def check_f11_chunk_coverage(
    world_dir: Path,
    bounds: Tuple[int, int, int, int] = (0, 0, CANVAS_WIDTH, CANVAS_DEPTH),
    legacy_root: Optional[Path] = None,
) -> dict:
    region_dir = world_dir / "region"
    if not region_dir.is_dir():
        return _fail([f"Missing region directory: {region_dir}"])
    v2r = V2WorldReader(region_dir, legacy_root)
    x1, z1, x2, z2 = bounds
    cx_start, cz_start = x1 >> 4, z1 >> 4
    cx_end, cz_end = (x2 - 1) >> 4, (z2 - 1) >> 4

    missing: List[Tuple[int, int]] = []
    bad_dv: List[Tuple[int, int, object]] = []
    empty_chunks: List[Tuple[int, int]] = []
    total = 0
    for cx in range(cx_start, cx_end + 1):
        for cz in range(cz_start, cz_end + 1):
            total += 1
            ch = v2r.get_chunk(cx, cz)
            if ch is None:
                missing.append((cx, cz))
            else:
                dv = ch.get("DataVersion", 0)
                if dv < 2860:
                    bad_dv.append((cx, cz, dv))
                secs = ch.get("sections", [])
                has_non_air = False
                for sec in secs:
                    pal = sec.get("block_states", {}).get("palette", [])
                    for entry in pal:
                        bname = str(entry.get("Name", "")).split(":")[-1]
                        if bname and bname not in ("air", "cave_air", "void_air"):
                            has_non_air = True
                            break
                    if has_non_air:
                        break
                if not secs or not has_non_air:
                    empty_chunks.append((cx, cz))

    errors: List[str] = []
    if missing:
        errors.append(f"Missing {len(missing)}/{total} chunks in bounds {bounds} (first 5: {missing[:5]})")
    if bad_dv:
        errors.append(f"{len(bad_dv)} chunk(s) have DataVersion < 2860 (first 5: {bad_dv[:5]})")
    if empty_chunks:
        errors.append(f"{len(empty_chunks)} chunk(s) are empty stubs with no non-air blocks (first 5: {empty_chunks[:5]})")
    return _fail(errors, {"total_checked": total, "missing": len(missing), "empty": len(empty_chunks)}) if errors else _ok(
        {"total_checked": total, "missing": 0, "empty": 0}
    )


def check_f11_height_and_site_parity(
    world_dir: Path,
    H: np.ndarray,
    W: np.ndarray,
    locations_doc: dict,
    sample_bounds: Tuple[int, int, int, int] = (0, 0, CANVAS_WIDTH, CANVAS_DEPTH),
    step: int = 16,
    legacy_root: Optional[Path] = None,
) -> dict:
    v2r = V2WorldReader(world_dir / "region", legacy_root)
    errors: List[str] = []

    # Sample coastline land/water mask over sample_bounds
    x1, z1, x2, z2 = sample_bounds
    checked = 0
    mismatches = 0
    for z in range(z1, z2, step):
        for x in range(x1, x2, step):
            surf_y, _, top_w = v2r.get_column_surface_and_water(x, z)
            if surf_y is None:
                continue
            checked += 1
            exp_land = bool(H[z, x] > SEA_LEVEL and W[z, x] <= H[z, x])
            actual_land = bool(surf_y > SEA_LEVEL and (top_w is None or top_w <= surf_y))
            if exp_land != actual_land:
                mismatches += 1
            elif abs(surf_y - int(H[z, x])) > 2:
                mismatches += 1

    if checked == 0:
        errors.append("Zero chunks sampled in .mca for height parity")
    elif mismatches / checked > 0.02:
        errors.append(f".mca height/coastline mismatch rate {mismatches}/{checked} ({mismatches/checked:.2%}) > 2%")

    # Check all teleport=true locations in locations_doc (if chunk exists; in target mode all must exist)
    tp_locs = [l for l in locations_doc.get("locations", []) if l.get("teleport") is True]
    checked_sites = 0
    for loc in tp_locs:
        x, y, z = int(loc["x"]), int(loc["y"]), int(loc["z"])
        surf_y, bname, _ = v2r.get_column_surface_and_water(x, z)
        if surf_y is None:
            errors.append(f"Site {loc['id']} ({x},{z}) missing chunk in .mca")
            continue
        checked_sites += 1
        if abs(surf_y - int(H[z, x])) > 1:
            errors.append(f"Site {loc['id']} .mca surface_y={surf_y} != H={H[z,x]}")
        if abs(y - (surf_y + 1)) > 1:
            errors.append(f"Site {loc['id']} json y={y} != surface_y+1={surf_y+1}")
        feet = v2r.get_block_name(x, surf_y + 1, z)
        head = v2r.get_block_name(x, surf_y + 2, z)
        if feet not in PASSABLE_FEET or head not in PASSABLE_HEAD:
            errors.append(f"Site {loc['id']} headroom blocked at y={surf_y+1}..{surf_y+2}: {feet}/{head}")

    if checked_sites == 0:
        errors.append("Zero teleport sites verified in .mca")

    return _fail(errors, {"grid_checked": checked, "sites_checked": checked_sites}) if errors else _ok(
        {"grid_checked": checked, "sites_checked": checked_sites}
    )


def check_f11_highland_water_and_ashveil_no_snow(
    world_dir: Path,
    H: np.ndarray,
    W: np.ndarray,
    ashveil_coords: List[Tuple[int, int]],
    highland_coords: Optional[List[Tuple[int, int]]] = None,
    legacy_root: Optional[Path] = None,
    ashveil_mask: Optional[np.ndarray] = None,
    require_all_ashveil_chunks: bool = False,
) -> dict:
    v2r = V2WorldReader(world_dir / "region", legacy_root)
    errors: List[str] = []

    if highland_coords is None:
        ys, xs = np.where((W > H) & (W > SEA_LEVEL))
        if len(xs) == 0:
            return _fail(["No highland water coords in water_y.npy"])
        step = max(1, len(xs) // 25)
        highland_coords = [(int(xs[i]), int(ys[i])) for i in range(0, len(xs), step)][:25]

    verified_hw = 0
    for x, z in highland_coords:
        wy = int(W[z, x])
        if not v2r.has_chunk(x >> 4, z >> 4):
            errors.append(f"Highland water coord ({x},{z}) chunk missing in .mca")
            continue
        wb = v2r.get_block_name(x, wy, z)
        ab = v2r.get_block_name(x, wy + 1, z)
        if wb != "water":
            errors.append(f"Highland water missing at ({x}, {wy}, {z}): found '{wb}' instead of 'water'")
        elif ab not in ("air", "cave_air"):
            errors.append(f"Block above highland water ({x}, {wy+1}, {z}) is '{ab}' instead of 'air'")
        else:
            verified_hw += 1

    if highland_coords and verified_hw == 0:
        errors.append("Zero highland Y>62 water columns verified in .mca")

    # Ashveil snow/ice block scan (explicit coords + full chunk palette scan over ashveil_mask)
    snow_hits = []
    for x, z in ashveil_coords:
        if not v2r.has_chunk(x >> 4, z >> 4):
            errors.append(f"Ashveil coord ({x},{z}) chunk missing in .mca")
            continue
        surf_y, bname, _ = v2r.get_column_surface_and_water(x, z)
        if bname in SNOW_ICE_BLOCKS:
            snow_hits.append((x, surf_y, z, bname))
        if surf_y is not None:
            above = v2r.get_block_name(x, surf_y + 1, z)
            if above in SNOW_ICE_BLOCKS:
                snow_hits.append((x, surf_y + 1, z, above))

    ash_chunks_scanned = 0
    if ashveil_mask is not None and np.any(ashveil_mask):
        ays, axs = np.where(ashveil_mask)
        cx_lo, cx_hi = int(axs.min()) >> 4, int(axs.max()) >> 4
        cz_lo, cz_hi = int(ays.min()) >> 4, int(ays.max()) >> 4
        missing_ash_chunks = 0
        for cx in range(cx_lo, cx_hi + 1):
            for cz in range(cz_lo, cz_hi + 1):
                x0, z0 = cx << 4, cz << 4
                sub_mask = ashveil_mask[z0 : min(CANVAS_DEPTH, z0 + 16), x0 : min(CANVAS_WIDTH, x0 + 16)]
                if not np.any(sub_mask):
                    continue
                ch = v2r.get_chunk(cx, cz)
                if ch is None:
                    missing_ash_chunks += 1
                    continue
                ash_chunks_scanned += 1
                snow_secs = []
                for sec in ch.get("sections", []):
                    pal = sec.get("block_states", {}).get("palette", [])
                    for entry in pal:
                        bname = str(entry.get("Name", "")).split(":")[-1]
                        if bname in SNOW_ICE_BLOCKS:
                            snow_secs.append(int(sec.get("Y", 0)))
                            break
                if snow_secs:
                    # Verify whether any column inside sub_mask actually contains snow/ice in those sections
                    szs, sxs = np.where(sub_mask)
                    for lz, lx in zip(szs.tolist(), sxs.tolist()):
                        wx, wz = x0 + lx, z0 + lz
                        for sy in snow_secs:
                            for ly in range(16):
                                wy = sy * 16 + ly
                                bn = v2r.get_block_name(wx, wy, wz)
                                if bn in SNOW_ICE_BLOCKS:
                                    snow_hits.append((wx, wy, wz, bn))
                                    break
                            if len(snow_hits) >= 5:
                                break
                        if len(snow_hits) >= 5:
                            break
        if require_all_ashveil_chunks and missing_ash_chunks > 0:
            errors.append(f"Missing {missing_ash_chunks} Ashveil chunk(s) in .mca")

    if snow_hits:
        errors.append(f"Ashveil .mca contains snow/ice blocks: {snow_hits[:5]}")

    return _fail(errors, {"verified_highland_water": verified_hw, "ash_chunks_scanned": ash_chunks_scanned}) if errors else _ok(
        {"verified_highland_water": verified_hw, "ash_chunks_scanned": ash_chunks_scanned}
    )


def check_f11_biome_diversity(
    world_dir: Path,
    sample_coords: List[Tuple[int, int, int]],
    min_biomes: int = 8,
    legacy_root: Optional[Path] = None,
) -> dict:
    v2r = V2WorldReader(world_dir / "region", legacy_root)
    biomes: Set[str] = set()
    missing_chunks = 0
    for x, y, z in sample_coords:
        if not v2r.has_chunk(x >> 4, z >> 4):
            missing_chunks += 1
            continue
        b = v2r.get_biome(x, y, z)
        if b != "minecraft:unknown":
            biomes.add(b)

    errors: List[str] = []
    if missing_chunks == len(sample_coords):
        errors.append("All sampled biome chunks missing in .mca")
    if len(biomes) < min_biomes:
        errors.append(f"Distinct .mca biomes {len(biomes)} < {min_biomes}: {sorted(biomes)}")
    return _fail(errors, {"biomes": sorted(biomes)}) if errors else _ok({"biomes": sorted(biomes)})
