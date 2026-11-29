# -*- coding: utf-8 -*-
"""
Opaque-box validators for F4 (Fractal Coastlines & Macro Geology),
F5 (Connected Hydrology Network), F6 (Natural-Barrier Kingdom Borders & Validated Sites),
F7 (Solaris Wilds & Original Natural Wonders), F8 (Caelum N-S Redesign & Open Ocean Hazards),
and F9 (Ashveil Cliff-Isolated Plains & Geometric Traces).
"""

from collections import deque
import json
import math
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import numpy as np
from PIL import Image
from scipy import ndimage

from conftest_v2 import CANVAS_DEPTH, CANVAS_WIDTH, MAX_Y, MIN_Y, SEA_LEVEL


def _palette_lookup(palette, idx: int) -> str:
    if isinstance(palette, list):
        if 0 <= idx < len(palette):
            return str(palette[idx])
        return ""
    if isinstance(palette, dict):
        return str(palette.get(str(idx), palette.get(idx, "")))
    return ""


def _ok(details: Optional[dict] = None) -> dict:
    return {"passed": True, "errors": [], "details": details or {}}


def _fail(errors: List[str], details: Optional[dict] = None) -> dict:
    return {"passed": False, "errors": list(errors), "details": details or {}}


# Canonical 1.21.8 snow/ice biome names for frost/ashveil checking (exact short-name/prefix/suffix, never substring "grove")
EXACT_SNOW_ICE_BIOMES = {
    "grove",
    "snowy_plains",
    "snowy_taiga",
    "snowy_slopes",
    "snowy_beach",
    "ice_spikes",
    "frozen_peaks",
    "jagged_peaks",
    "frozen_ocean",
    "deep_frozen_ocean",
    "frozen_river",
}
SNOW_TERRAIN_TOKENS = ("SNOW", "DEEP_SNOW", "SNOW_ICE", "FROST", "GLACIER")


def load_terrain_bundle(data_dir: Path, locations_path: Path) -> Tuple[Optional[dict], List[str]]:
    errors: List[str] = []
    req_npy = (
        "height_y.npy",
        "water_y.npy",
        "biome_id.npy",
        "terrain_id.npy",
        "frost_mask.npy",
        "kingdom_grid.npy",
        "region_grid.npy",
    )
    bundle: dict = {}
    h16_path = data_dir / "height_16bit.png"
    if not h16_path.is_file():
        errors.append(f"Missing height_16bit.png: {h16_path}")
    for fn in req_npy:
        fp = data_dir / fn
        if not fp.is_file():
            errors.append(f"Missing terrain array: {fp}")
    if not locations_path.is_file():
        errors.append(f"Missing v2-locations.json: {locations_path}")
    if errors:
        return None, errors

    try:
        img = Image.open(h16_path)
        bundle["height_16bit_mode"] = img.mode
        bundle["height_16bit_size"] = img.size
        bundle["height_16bit"] = np.array(img)
        for fn in req_npy:
            key = fn[:-4]
            bundle[key] = np.load(data_dir / fn)
        bp = data_dir / "biome_palette.json"
        if bp.is_file():
            bundle["biome_palette"] = json.loads(bp.read_text(encoding="utf-8"))
        else:
            bundle["biome_palette"] = {}
        tp = data_dir / "terrain_palette.json"
        if tp.is_file():
            bundle["terrain_palette"] = json.loads(tp.read_text(encoding="utf-8"))
        else:
            bundle["terrain_palette"] = {}
        bundle["locations_doc"] = json.loads(locations_path.read_text(encoding="utf-8"))
    except Exception as exc:
        return None, [f"Failed loading terrain bundle: {exc}"]

    shape_errors: List[str] = []
    expected_shape = (CANVAS_DEPTH, CANVAS_WIDTH)
    if bundle["height_16bit"].shape[:2] != expected_shape or bundle["height_16bit"].ndim != 2:
        shape_errors.append(f"height_16bit.png shape {bundle['height_16bit'].shape} != {expected_shape}")
    for fn in req_npy:
        key = fn[:-4]
        arr = bundle[key]
        if arr.shape != expected_shape:
            shape_errors.append(f"{fn} shape {arr.shape} != {expected_shape}")
    if shape_errors:
        return None, shape_errors

    return bundle, []


def detect_continents(H: np.ndarray, sea: int = SEA_LEVEL) -> Tuple[dict, List[str]]:
    """
    Dynamically identify Solaris, Caelum, and Ashveil via 4-connected components of (H > sea).
    """
    land = H > sea
    labeled, ncomp = ndimage.label(land)  # 4-connectivity default
    if ncomp < 3:
        return {}, [f"Expected >= 3 disjoint continent components, found {ncomp}"]

    counts = np.bincount(labeled.ravel())
    counts[0] = 0
    # Consider major components (>= 20,000 cols) or top 5 largest
    cand_ids = [int(i) for i in np.argsort(counts)[::-1] if counts[i] >= 5000]
    if len(cand_ids) < 3:
        return {}, [f"Fewer than 3 major continent landmasses found (sizes={sorted(counts[counts>0], reverse=True)[:5]})"]

    comps = []
    for cid in cand_ids[:8]:
        ys, xs = np.where(labeled == cid)
        comps.append({
            "id": cid,
            "area": int(len(xs)),
            "cx": float(xs.mean()),
            "cz": float(ys.mean()),
            "bbox": (int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max())),
            "mask": (labeled == cid),
        })

    # Ashveil: northernmost major component (smallest cz, cz < 360)
    ash_cands = [c for c in comps if c["cz"] < 360]
    if not ash_cands:
        return {}, ["Could not detect northern Ashveil continent (centroid_z < 360)"]
    ashveil = max(ash_cands, key=lambda c: c["area"])

    rem = [c for c in comps if c["id"] != ashveil["id"]]
    # Caelum: easternmost major component (cx > 1180)
    caelum_cands = [c for c in rem if c["cx"] > 1180]
    if not caelum_cands:
        return {}, ["Could not detect eastern Caelum continent (centroid_x > 1180)"]
    caelum = max(caelum_cands, key=lambda c: c["area"])

    rem2 = [c for c in rem if c["id"] != caelum["id"]]
    if not rem2:
        return {}, ["Could not detect central/western Solaris continent"]
    solaris = max(rem2, key=lambda c: c["area"])

    if len({solaris["id"], caelum["id"], ashveil["id"]}) != 3:
        return {}, ["Continents are merged or not 3 distinct 4-connected components"]

    return {
        "solaris": solaris,
        "caelum": caelum,
        "ashveil": ashveil,
        "labeled": labeled,
        "counts": counts,
    }, []


def _box_counting_dimension(coast_mask: np.ndarray, sizes=(2, 4, 8, 16, 32, 64)) -> float:
    h, w = coast_mask.shape
    xs = []
    ys = []
    for s in sizes:
        nh = (h // s) * s
        nw = (w // s) * s
        if nh == 0 or nw == 0:
            continue
        sub = coast_mask[:nh, :nw].reshape(nh // s, s, nw // s, s)
        n_boxes = int(np.sum(sub.any(axis=(1, 3))))
        if n_boxes > 0:
            xs.append(math.log(1.0 / s))
            ys.append(math.log(n_boxes))
    if len(xs) < 2:
        return 0.0
    slope, _ = np.polyfit(np.array(xs), np.array(ys), 1)
    return float(slope)


# ---------------------------------------------------------------------------
# Feature F4: Fractal Coastlines & Macro Geology
# ---------------------------------------------------------------------------

def check_f4_height_encoding_parity(bundle: dict) -> dict:
    errors: List[str] = []
    H = bundle["height_y"]
    H16 = bundle["height_16bit"]
    if bundle.get("height_16bit_size") != (CANVAS_WIDTH, CANVAS_DEPTH):
        errors.append(f"height_16bit.png size {bundle.get('height_16bit_size')} != ({CANVAS_WIDTH}, {CANVAS_DEPTH})")
    if H.shape != (CANVAS_DEPTH, CANVAS_WIDTH):
        errors.append(f"height_y.npy shape {H.shape} != ({CANVAS_DEPTH}, {CANVAS_WIDTH})")
    if H16.shape != (CANVAS_DEPTH, CANVAS_WIDTH):
        errors.append(f"height_16bit array shape {H16.shape} != ({CANVAS_DEPTH}, {CANVAS_WIDTH})")
    if errors:
        return _fail(errors)

    if int(H.min()) < MIN_Y or int(H.max()) > MAX_Y:
        errors.append(f"height_y.npy out of valid Y bounds [{MIN_Y}, {MAX_Y}]: [{H.min()}, {H.max()}]")

    H16_y = np.rint(H16.astype(np.float64) * 383.0 / 65535.0 - 64.0).astype(np.int16)
    diff = np.abs(H.astype(np.int32) - H16_y.astype(np.int32))
    max_diff = int(diff.max())
    exact_ratio = float(np.mean(diff == 0))
    if max_diff > 1:
        errors.append(f"height_y vs height_16bit max diff {max_diff} > 1")
    if exact_ratio < 0.999:
        errors.append(f"height_y vs height_16bit exact match ratio {exact_ratio:.5f} < 0.999")
    return _fail(errors, {"max_diff": max_diff, "exact_ratio": exact_ratio}) if errors else _ok(
        {"max_diff": max_diff, "exact_ratio": exact_ratio}
    )


def check_f4_fractal_coastline(bundle: dict) -> dict:
    H = bundle["height_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    sol_mask = conts["solaris"]["mask"]
    eroded = ndimage.binary_erosion(sol_mask, structure=np.ones((3, 3), dtype=bool), border_value=0)
    coast = sol_mask & (~eroded)
    area = int(np.sum(sol_mask))
    perim = int(np.sum(coast))
    p_sqrt_a = perim / math.sqrt(max(1, area))
    d_box = _box_counting_dimension(coast)
    errors: List[str] = []
    if d_box < 1.15:
        errors.append(f"Solaris coastline fractal dimension D_box={d_box:.3f} < 1.15 (too polygonal)")
    if p_sqrt_a < 7.5:
        errors.append(f"Solaris coastline P/sqrt(A)={p_sqrt_a:.2f} < 7.5")
    return _fail(errors, {"d_box": d_box, "p_sqrt_a": p_sqrt_a}) if errors else _ok(
        {"d_box": d_box, "p_sqrt_a": p_sqrt_a}
    )


def check_f4_coastal_islets(bundle: dict) -> dict:
    H = bundle["height_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    primary_ids = {conts["solaris"]["id"], conts["caelum"]["id"], conts["ashveil"]["id"]}
    labeled = conts["labeled"]
    counts = conts["counts"]
    islets = [
        int(cid) for cid in range(1, len(counts))
        if cid not in primary_ids and 4 <= int(counts[cid]) <= 2500
    ]
    errors: List[str] = []
    if len(islets) < 25:
        errors.append(f"Coastal minor islets (4 <= area <= 2500) count {len(islets)} < 25")
    return _fail(errors, {"islet_count": len(islets)}) if errors else _ok({"islet_count": len(islets)})


def check_f4_macro_landforms(bundle: dict) -> dict:
    H = bundle["height_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    sol_mask = conts["solaris"]["mask"]
    errors: List[str] = []
    sol_max = int(H[sol_mask].max())
    if sol_max < 185:
        errors.append(f"Solaris max elevation {sol_max} < 185 (insufficient tectonic mountain relief)")

    # Steep canyon/fault gradients inside Solaris
    grad = ndimage.maximum_filter(H, size=3) - ndimage.minimum_filter(H, size=3)
    steep_cells = int(np.sum((grad >= 18) & sol_mask))
    if steep_cells < 1500:
        errors.append(f"Solaris steep canyon/fault cells (3x3 range >= 18) {steep_cells} < 1500")

    # Inland sea / enclosed bays: water pixels inside Solaris bounding box where >=5 of 8 rays hit Solaris land within 100 px
    x1, z1, x2, z2 = conts["solaris"]["bbox"]
    water_sub = ~sol_mask[z1 : z2 + 1, x1 : x2 + 1]
    sol_sub = sol_mask[z1 : z2 + 1, x1 : x2 + 1]
    # Check 8-direction cumulative land presence up to 100 px
    dirs = [(-1, 0), (1, 0), (0, -1), (0, 1), (-1, -1), (-1, 1), (1, -1), (1, 1)]
    hit_count = np.zeros(water_sub.shape, dtype=np.int8)
    for dz, dx in dirs:
        hit = np.zeros(water_sub.shape, dtype=bool)
        for step in (8, 20, 40, 65, 95):
            sy = step * dz
            sx = step * dx
            shifted = np.zeros_like(sol_sub)
            y_src = slice(max(0, -sy), sol_sub.shape[0] - max(0, sy))
            y_dst = slice(max(0, sy), sol_sub.shape[0] - max(0, -sy))
            x_src = slice(max(0, -sx), sol_sub.shape[1] - max(0, sx))
            x_dst = slice(max(0, sx), sol_sub.shape[1] - max(0, -sx))
            shifted[y_dst, x_dst] = sol_sub[y_src, x_src]
            hit |= shifted
        hit_count += hit.astype(np.int8)
    bay_pixels = int(np.sum(water_sub & (hit_count >= 5)))
    if bay_pixels < 500:
        errors.append(f"Solaris enclosed bay / inland sea pockets {bay_pixels} < 500")

    return _fail(errors, {"sol_max": sol_max, "steep_cells": steep_cells, "bay_pixels": bay_pixels}) if errors else _ok(
        {"sol_max": sol_max, "steep_cells": steep_cells, "bay_pixels": bay_pixels}
    )


def check_f4_continents_separation_and_scale(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    errors: List[str] = []
    sol = conts["solaris"]
    x1, _, x2, _ = sol["bbox"]
    span_x = x2 - x1 + 1
    if not (900 <= span_x <= 1250):
        errors.append(f"Solaris E-W span {span_x} px outside [900, 1250]")
    if sol["area"] < 200000:
        errors.append(f"Solaris area {sol['area']} < 200,000 cols")
    if conts["caelum"]["area"] < 120000:
        errors.append(f"Caelum area {conts['caelum']['area']} < 120,000 cols")
    # Ensure ocean separates them (W == SEA between Solaris and Caelum)
    mid_x = int((sol["bbox"][2] + conts["caelum"]["bbox"][0]) // 2)
    if not np.any((W[:, max(0, mid_x - 5) : min(CANVAS_WIDTH, mid_x + 5)] == SEA_LEVEL) & (H[:, max(0, mid_x - 5) : min(CANVAS_WIDTH, mid_x + 5)] <= SEA_LEVEL)):
        errors.append("No sea-level ocean channel separating Solaris and Caelum")
    return _fail(errors, {"span_x": span_x}) if errors else _ok({"span_x": span_x})


# ---------------------------------------------------------------------------
# Feature F5: Connected Hydrology Network
# ---------------------------------------------------------------------------

def check_f5_highland_water_tiers(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    inland = (W > H) & (W > SEA_LEVEL)
    n_px = int(np.sum(inland))
    errors: List[str] = []
    if n_px < 1500:
        errors.append(f"Inland highland water (W > H and W > {SEA_LEVEL}) pixels {n_px} < 1500")
        return _fail(errors)
    levels = np.unique(W[inland])
    max_w = int(levels.max())
    if len(levels) < 3 or max_w < 85:
        errors.append(f"Insufficient highland water elevation tiers: count={len(levels)}, max_W={max_w}")
    return _fail(errors, {"inland_water_px": n_px, "tiers": len(levels), "max_w": max_w}) if errors else _ok(
        {"inland_water_px": n_px, "tiers": len(levels), "max_w": max_w}
    )


def check_f5_river_continuity_and_drainage(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    ocean_sea = (W == SEA_LEVEL) & (H <= SEA_LEVEL)
    ocean_labeled, _ = ndimage.label(ocean_sea, structure=np.ones((3, 3)))
    # Largest ocean component is open ocean
    oc_counts = np.bincount(ocean_labeled.ravel())
    oc_counts[0] = 0
    if oc_counts.max() == 0:
        return _fail(["No open ocean water component found"])
    main_ocean = ocean_labeled == int(np.argmax(oc_counts))
    ocean_dilated = ndimage.binary_dilation(main_ocean, structure=np.ones((3, 3)))

    inland = (W > H) & (W > SEA_LEVEL)
    labeled, ncomp = ndimage.label(inland, structure=np.ones((3, 3)))
    major_rivers = 0
    disconnected_long = 0
    errors: List[str] = []

    for cid in range(1, ncomp + 1):
        mask = labeled == cid
        area = int(np.sum(mask))
        if area < 40:
            continue
        ys, xs = np.where(mask)
        span = math.hypot(int(xs.max() - xs.min()), int(ys.max() - ys.min()))
        if span >= 80:
            if np.any(mask & ocean_dilated):
                major_rivers += 1
            else:
                # Could drain to an endorheic salt lake (constant W basin >= 50 px)
                w_vals = W[mask]
                if np.sum(w_vals == w_vals.min()) >= 50:
                    major_rivers += 1
                else:
                    disconnected_long += 1

    if major_rivers < 5:
        errors.append(f"Connected major rivers (span >= 80 px draining to ocean/lake) {major_rivers} < 5")
    if disconnected_long > 0:
        errors.append(f"Found {disconnected_long} long (>=80 px) inland river channel(s) failing to drain to ocean/lake")
    return _fail(errors, {"major_rivers": major_rivers}) if errors else _ok({"major_rivers": major_rivers})


def check_f5_monotonic_flow(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    inland = (W > H) & (W > SEA_LEVEL)
    if not np.any(inland):
        return _fail(["No inland water present for monotonic flow check"])
    errors: List[str] = []

    # Check no isolated floating single-pixel water spikes where all 8 neighbors have H < W-2 and W_n <= H_n
    water_any = W > H
    has_water_neighbor = ndimage.binary_dilation(water_any, structure=np.ones((3, 3))) & (~water_any)
    # Count inland water pixels with zero adjacent water neighbors
    water_neighbor_count = ndimage.convolve(water_any.astype(np.int32), np.ones((3, 3), dtype=np.int32), mode="constant") - water_any.astype(np.int32)
    isolated = int(np.sum(inland & (water_neighbor_count == 0)))
    if isolated > 0:
        errors.append(f"Found {isolated} isolated single-pixel floating water spike(s)")

    # Along each 8-connected river component, check step jump, mouth elevation, and BFS upstream monotonicity
    ocean_sea = (W == SEA_LEVEL) & (H <= SEA_LEVEL)
    ocean_dilated = ndimage.binary_dilation(ocean_sea, structure=np.ones((3, 3)))
    labeled, ncomp = ndimage.label(inland, structure=np.ones((3, 3)))
    for cid in range(1, ncomp + 1):
        mask = labeled == cid
        ys, xs = np.where(mask)
        if len(xs) < 20:
            continue
        mouth_mask = mask & ocean_dilated
        has_mouth = bool(np.any(mouth_mask))
        if has_mouth:
            w_mouth_max = int(W[mouth_mask].max())
            if w_mouth_max > SEA_LEVEL + 6:
                errors.append(
                    f"River component {cid} mouth water level {w_mouth_max} > {SEA_LEVEL + 6} (uphill/elevated mouth)"
                )

        # Run BFS from mouth_mask (or lowest-W outlet cells + largest inland lake basin) inside component bbox
        z1, z2 = max(0, int(ys.min()) - 1), min(CANVAS_DEPTH, int(ys.max()) + 2)
        x1, x2 = max(0, int(xs.min()) - 1), min(CANVAS_WIDTH, int(xs.max()) + 2)
        sub_m = mask[z1:z2, x1:x2]
        sub_w = W[z1:z2, x1:x2]
        sh, sw = sub_m.shape

        def _run_bfs(seeds_y: np.ndarray, seeds_x: np.ndarray) -> Tuple[int, np.ndarray]:
            dist_arr = np.full((sh, sw), -1, dtype=np.int32)
            path_max_w = np.full((sh, sw), -9999, dtype=np.int32)
            q = deque()
            for sy_i, sx_i in zip(seeds_y.tolist(), seeds_x.tolist()):
                dist_arr[sy_i, sx_i] = 0
                path_max_w[sy_i, sx_i] = int(sub_w[sy_i, sx_i])
                q.append((sy_i, sx_i))

            up_drops = 0
            while q:
                cy, cx = q.popleft()
                cd = int(dist_arr[cy, cx])
                cmax = int(path_max_w[cy, cx])
                for dz in (-1, 0, 1):
                    ny = cy + dz
                    if not (0 <= ny < sh):
                        continue
                    for dx in (-1, 0, 1):
                        if dz == 0 and dx == 0:
                            continue
                        nx = cx + dx
                        if not (0 <= nx < sw) or not sub_m[ny, nx]:
                            continue
                        nw = int(sub_w[ny, nx])
                        if dist_arr[ny, nx] == -1:
                            dist_arr[ny, nx] = cd + 1
                            if nw <= cmax - 3:
                                up_drops += 1
                            path_max_w[ny, nx] = max(cmax, nw)
                            q.append((ny, nx))
            return up_drops, dist_arr

        if has_mouth:
            seeds_y, seeds_x = np.where(mouth_mask[z1:z2, x1:x2])
            uphill_drops, dist_arr = _run_bfs(seeds_y, seeds_x)
        else:
            w_min = int(sub_w[sub_m].min())
            seeds_y, seeds_x = np.where(sub_m & (sub_w == w_min))
            uphill_drops, dist_arr = _run_bfs(seeds_y, seeds_x)

            # Also seed BFS from the largest constant-W lake basin (area >= 25 px) to catch
            # uphill inland channels draining into an elevated lake (e.g., W=75 -> 105).
            best_lake_mask = None
            best_lake_area = 0
            for w_val in np.unique(sub_w[sub_m]):
                blab, _ = ndimage.label(sub_m & (sub_w == w_val))
                bcnt = np.bincount(blab.ravel())
                bcnt[0] = 0
                if len(bcnt) > 1:
                    top_id = int(np.argmax(bcnt))
                    top_area = int(bcnt[top_id])
                    if top_area >= 25 and top_area > best_lake_area:
                        best_lake_area = top_area
                        best_lake_mask = blab == top_id
            if best_lake_mask is not None:
                ly, lx = np.where(best_lake_mask)
                lake_uphill, _ = _run_bfs(ly, lx)
                if lake_uphill > 0:
                    errors.append(
                        f"River component {cid} has {lake_uphill} uphill/reversed flow cell(s) relative to inland lake basin"
                    )

            # Detect mid-channel sinkhole dips (100 -> 90 -> 100) where a non-lake w_min pocket (< 25 px)
            # splits higher river reaches into >= 2 disconnected segments.
            w_max = int(sub_w[sub_m].max())
            w_min_area = int(np.sum(sub_m & (sub_w == w_min)))
            if w_min_area < 25 and w_max >= w_min + 5:
                _, n_hi = ndimage.label(sub_m & (sub_w >= w_min + 4), structure=np.ones((3, 3)))
                if n_hi >= 2:
                    errors.append(
                        f"River component {cid} has mid-channel sinkhole dip (non-lake w_min={w_min} separates {n_hi} higher segments)"
                    )

        if uphill_drops > 0:
            errors.append(f"River component {cid} has {uphill_drops} uphill reversal cell(s) going upstream from outlet")

        if has_mouth:
            max_d = int(dist_arr.max())
            if max_d >= 10:
                head_cells = (dist_arr >= int(0.75 * max_d)) & sub_m
                if np.any(head_cells):
                    w_head_mean = float(sub_w[head_cells].mean())
                    w_mouth_mean = float(W[mouth_mask].mean())
                    if w_head_mean + 2.0 < w_mouth_mean:
                        errors.append(
                            f"River component {cid} sustained uphill profile: upstream mean {w_head_mean:.1f} < mouth mean {w_mouth_mean:.1f}"
                        )

        # Check opposite-neighbor sinkhole pit (>= 5 blocks below both opposite river neighbors)
        sinkhole_dips = 0
        for dz, dx in ((1, 0), (0, 1), (1, 1), (1, -1)):
            if sh > 2 and sw > 2:
                m_c = sub_m[1:-1, 1:-1]
                w_c = sub_w[1:-1, 1:-1]
                m_a = sub_m[1 - dz : sh - 1 - dz, 1 - dx : sw - 1 - dx]
                w_a = sub_w[1 - dz : sh - 1 - dz, 1 - dx : sw - 1 - dx]
                m_b = sub_m[1 + dz : sh - 1 + dz, 1 + dx : sw - 1 + dx]
                w_b = sub_w[1 + dz : sh - 1 + dz, 1 + dx : sw - 1 + dx]
                sinkhole_dips += int(np.sum(m_c & m_a & m_b & (w_a >= w_c + 5) & (w_b >= w_c + 5)))
        if sinkhole_dips > 0:
            errors.append(f"River component {cid} has {sinkhole_dips} mid-channel sinkhole dip cell(s)")

        # Check max step between 8-adjacent river cells
        w_hi = np.where(sub_m, sub_w, -9999)
        w_lo = np.where(sub_m, sub_w, 9999)
        step_diff = ndimage.maximum_filter(w_hi, size=3) - ndimage.minimum_filter(w_lo, size=3)
        bad_steps = int(np.sum(sub_m & (step_diff > 8)))
        if bad_steps > 0:
            errors.append(f"River component {cid} has {bad_steps} excessive water-level jump(s) (> 8 blocks/step)")

    return _fail(errors) if errors else _ok()


def check_f5_lakes_tributaries_deltas(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    inland = (W > H) & (W > SEA_LEVEL)
    errors: List[str] = []

    # (a) Lakes: constant-W 4-connected basins >= 40 px with W > 62
    lake_count = 0
    for w_val in np.unique(W[inland]):
        basin = inland & (W == w_val)
        blab, bn = ndimage.label(basin)
        bcnt = np.bincount(blab.ravel())
        bcnt[0] = 0
        lake_count += int(np.sum(bcnt >= 40))

    # (b) Tributary junctions: skeletonize inland water and count degree>=3 branch points
    # Fast Zhang-Suen thinning on inland water mask
    skel = inland.copy()
    # Restrict thinning to bounding box of inland water for speed
    ys_i, xs_i = np.where(skel)
    branch_pts = 0
    if len(xs_i) > 0:
        z1, z2 = max(0, int(ys_i.min()) - 1), min(CANVAS_DEPTH, int(ys_i.max()) + 2)
        x1, x2 = max(0, int(xs_i.min()) - 1), min(CANVAS_WIDTH, int(xs_i.max()) + 2)
        img = skel[z1:z2, x1:x2].astype(np.uint8)
        for _ in range(6):
            changed = False
            for step in (0, 1):
                p2 = np.roll(img, 1, 0)
                p3 = np.roll(np.roll(img, 1, 0), -1, 1)
                p4 = np.roll(img, -1, 1)
                p5 = np.roll(np.roll(img, -1, 0), -1, 1)
                p6 = np.roll(img, -1, 0)
                p7 = np.roll(np.roll(img, -1, 0), 1, 1)
                p8 = np.roll(img, 1, 1)
                p9 = np.roll(np.roll(img, 1, 0), 1, 1)
                nb = p2 + p3 + p4 + p5 + p6 + p7 + p8 + p9
                seq = [p2, p3, p4, p5, p6, p7, p8, p9]
                trans = np.zeros(img.shape, dtype=np.uint8)
                for idx_s in range(8):
                    trans += ((seq[idx_s] == 0) & (seq[(idx_s + 1) % 8] == 1)).astype(np.uint8)
                c1 = (img == 1) & (nb >= 2) & (nb <= 6) & (trans == 1)
                if step == 0:
                    c2 = ((p2 * p4 * p6) == 0) & ((p4 * p6 * p8) == 0)
                else:
                    c2 = ((p2 * p4 * p8) == 0) & ((p2 * p6 * p8) == 0)
                rem = c1 & c2
                if np.any(rem):
                    img[rem] = 0
                    changed = True
            if not changed:
                break
        # Count 8-ring transitions >= 3 on thinned skeleton
        ring = [
            np.roll(img, 1, 0),
            np.roll(np.roll(img, 1, 0), -1, 1),
            np.roll(img, -1, 1),
            np.roll(np.roll(img, -1, 0), -1, 1),
            np.roll(img, -1, 0),
            np.roll(np.roll(img, -1, 0), 1, 1),
            np.roll(img, 1, 1),
            np.roll(np.roll(img, 1, 0), 1, 1),
        ]
        transitions = np.zeros(img.shape, dtype=np.int8)
        for i in range(8):
            transitions += ((ring[i] == 0) & (ring[(i + 1) % 8] == 1)).astype(np.int8)
        branch_pts = int(np.sum((img == 1) & (transitions >= 3)))

    # (c) Coastal deltas/floodplains: land H in [63, 66] within 8 px of inland river mouths
    ocean_sea = (W == SEA_LEVEL) & (H <= SEA_LEVEL)
    mouth_zone = ndimage.binary_dilation(inland, structure=np.ones((5, 5))) & ndimage.binary_dilation(ocean_sea, structure=np.ones((5, 5)))
    delta_zone = ndimage.binary_dilation(mouth_zone, iterations=8)
    delta_cols = int(np.sum((H >= 63) & (H <= 66) & delta_zone))

    if lake_count < 4:
        errors.append(f"Inland highland lakes (constant W > 62, area >= 40) count {lake_count} < 4")
    if branch_pts < 6:
        errors.append(f"River tributary branch junctions {branch_pts} < 6")
    if delta_cols < 200:
        errors.append(f"Coastal delta/floodplain cells (H in [63, 66] near mouths) {delta_cols} < 200")
    return _fail(errors, {"lakes": lake_count, "branch_pts": branch_pts, "delta_cols": delta_cols}) if errors else _ok(
        {"lakes": lake_count, "branch_pts": branch_pts, "delta_cols": delta_cols}
    )


def check_f5_bank_containment(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    water = W > H
    dry = ~water
    # For every water pixel (z, x), any 4-adjacent dry neighbor must have H_neighbor >= W[z, x]
    leaks = 0
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        h_n = np.roll(np.roll(H, -dz, axis=0), -dx, axis=1)
        dry_n = np.roll(np.roll(dry, -dz, axis=0), -dx, axis=1)
        # Ignore wrapped border row/col
        valid = np.ones(H.shape, dtype=bool)
        if dz == -1:
            valid[0, :] = False
        elif dz == 1:
            valid[-1, :] = False
        if dx == -1:
            valid[:, 0] = False
        elif dx == 1:
            valid[:, -1] = False
        leak_mask = valid & water & dry_n & (h_n < W)
        leaks += int(np.sum(leak_mask))

    if leaks > 0:
        return _fail([f"Water bank containment violation: {leaks} water-to-dry edge(s) where dry ground H < water W"], {"leaks": leaks})
    return _ok({"leaks": 0})


# ---------------------------------------------------------------------------
# Feature F6: Natural-Barrier Kingdom Borders & Validated Sites
# ---------------------------------------------------------------------------

def check_f6_seven_kingdoms_grid(bundle: dict) -> dict:
    H = bundle["height_y"]
    K = bundle["kingdom_grid"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    sol_mask = conts["solaris"]["mask"]
    cae_mask = conts["caelum"]["mask"]
    ash_mask = conts["ashveil"]["mask"]
    filled_sol = ndimage.binary_fill_holes(sol_mask)
    sol_dist = ndimage.distance_transform_edt(~filled_sol)
    outside_solaris_envelope = (cae_mask | ash_mask) | ((~filled_sol) & (sol_dist > 75.0))
    errors: List[str] = []

    non_sol_k = int(np.sum((K > 0) & outside_solaris_envelope & (H > SEA_LEVEL)))
    if non_sol_k > 0:
        errors.append(f"Kingdom IDs 1..7 assigned outside Solaris landmass/archipelago ({non_sol_k} cols)")

    for kid in range(1, 8):
        kmask = (K == kid) & (H > SEA_LEVEL)
        area = int(np.sum(kmask))
        if area < 10000:
            errors.append(f"Kingdom K0{kid} land area {area} < 10,000 cols")
            continue
        klab, _ = ndimage.label(kmask)
        kcnt = np.bincount(klab.ravel())
        kcnt[0] = 0
        main_ratio = float(kcnt.max()) / max(1, area)
        if main_ratio < 0.90:
            errors.append(f"Kingdom K0{kid} fragmented: primary component {main_ratio:.2f} < 0.90")

    return _fail(errors) if errors else _ok()


def check_f6_natural_borders_no_stairstep(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    K = bundle["kingdom_grid"]
    R = bundle["region_grid"]
    # Extract inter-kingdom border pixels (K in 1..7 adjacent to different K_n in 1..7)
    border = np.zeros(K.shape, dtype=bool)
    in_k = K > 0
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        kn = np.roll(np.roll(K, -dz, axis=0), -dx, axis=1)
        border |= in_k & (kn > 0) & (kn != K)
    # Remove edges
    border[0, :] = border[-1, :] = border[:, 0] = border[:, -1] = False

    n_border = int(np.sum(border))
    if n_border < 100:
        return _fail([f"Insufficient inter-kingdom border pixels ({n_border})"])

    grad = ndimage.maximum_filter(H, size=3) - ndimage.minimum_filter(H, size=3)
    barrier = (H >= 115) | (grad >= 10) | (W > H) | ((W == SEA_LEVEL) & (H <= SEA_LEVEL))
    barrier_dilated = ndimage.binary_dilation(barrier, structure=np.ones((13, 13)))  # radius <= 6 px
    aligned_ratio = float(np.mean(barrier_dilated[border]))

    # Non-STEP=6 stairstep artifact check:
    # In STEP=6 quantized Voronoi grids, all border pixels fall on x % 6 in {0, 5} or z % 6 in {0, 5}
    # (or x % 6 == 3 / z % 6 == 3 depending on phase). More robustly: check max concentration across ANY single mod-6 residue!
    # Natural curved borders distribute ~30% (2/6 = 33.3%) on any residue pair, whereas STEP=6 quantized borders concentrate > 85%!
    ys, xs = np.where(border)
    max_mod6_pair = 0.0
    for rx in range(6):
        rx2 = (rx + 1) % 6
        for rz in range(6):
            rz2 = (rz + 1) % 6
            hit = np.mean(((xs % 6 == rx) | (xs % 6 == rx2)) | ((ys % 6 == rz) | (ys % 6 == rz2)))
            # Expected random baseline is 1 - (4/6)*(4/6) = 55.6%; STEP=6 produces ~100%!
            if hit > max_mod6_pair:
                max_mod6_pair = float(hit)

    # Also check single-axis mod-6 grid line concentration (for exact STEP=6 block edge, at least one of x%6 or z%6 hits strongly)
    # Even sharper: check fraction of border pixels where border turns at exact 6-pixel intervals OR mod6_pair > 0.85
    errors: List[str] = []
    if aligned_ratio < 0.60:
        errors.append(f"Kingdom border natural-barrier alignment {aligned_ratio:.2%} < 60%")
    if max_mod6_pair > 0.82:
        errors.append(f"STEP=6 grid-quantized stairstep border detected (mod-6 concentration {max_mod6_pair:.2%} > 82%)")
    return _fail(errors, {"aligned_ratio": aligned_ratio, "max_mod6_pair": max_mod6_pair}) if errors else _ok(
        {"aligned_ratio": aligned_ratio, "max_mod6_pair": max_mod6_pair}
    )


def check_f6_settlements_validated(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    K = bundle["kingdom_grid"]
    locs = bundle["locations_doc"].get("locations", [])
    settlements = [loc for loc in locs if loc.get("type") in {"capital", "metropolis", "city", "village"}]
    errors: List[str] = []
    if len(settlements) < 42:
        errors.append(f"Settlement count {len(settlements)} < 42 (7 kingdoms x 6)")

    for s in settlements:
        sid = s.get("id", "?")
        x, y, z = int(s["x"]), int(s["y"]), int(s["z"])
        if not (0 <= x < CANVAS_WIDTH and 0 <= z < CANVAS_DEPTH):
            errors.append(f"Settlement {sid} out of bounds ({x}, {z})")
            continue
        if H[z, x] <= SEA_LEVEL or W[z, x] > H[z, x]:
            errors.append(f"Settlement {sid} not on dry solid land (H={H[z,x]}, W={W[z,x]})")
        if abs(y - (int(H[z, x]) + 1)) > 1:
            errors.append(f"Settlement {sid} y={y} desynced from surface H+1={int(H[z,x])+1}")
        if s.get("type") in {"capital", "metropolis"} and y > 155:
            errors.append(f"Settlement {sid} ({s.get('type')}) at extreme alpine elevation y={y} > 155")
        z1, z2 = max(0, z - 2), min(CANVAS_DEPTH, z + 3)
        x1, x2 = max(0, x - 2), min(CANVAS_WIDTH, x + 3)
        slope = int(H[z1:z2, x1:x2].max() - H[z1:z2, x1:x2].min())
        if slope > 14:
            errors.append(f"Settlement {sid} local 5x5 slope {slope} > 14")
        k_str = str(s.get("kingdom", ""))
        if k_str.startswith("K") and k_str[1:].isdigit():
            k_num = int(k_str[1:])
            if int(K[z, x]) != k_num:
                errors.append(f"Settlement {sid} claims {k_str} but kingdom_grid[{z},{x}] == {K[z,x]}")

    return _fail(errors, {"settlement_count": len(settlements)}) if errors else _ok(
        {"settlement_count": len(settlements)}
    )


def check_f6_chokepoints(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    K = bundle["kingdom_grid"]
    locs = bundle["locations_doc"].get("locations", [])
    chokes = [loc for loc in locs if loc.get("type") in {"border", "chokepoint", "pass"}]
    if len(chokes) < 3:
        return _fail([f"Strategic border/chokepoint count {len(chokes)} < 3"])

    border = np.zeros(K.shape, dtype=bool)
    in_k = K > 0
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        kn = np.roll(np.roll(K, -dz, axis=0), -dx, axis=1)
        border |= in_k & (kn > 0) & (kn != K)
    border_zone = ndimage.binary_dilation(border, iterations=15)

    errors: List[str] = []
    for c in chokes:
        cid = c.get("id", "?")
        x, z = int(c["x"]), int(c["z"])
        if H[z, x] <= SEA_LEVEL or W[z, x] > H[z, x]:
            errors.append(f"Chokepoint {cid} not on walkable land")
        if not border_zone[z, x]:
            errors.append(f"Chokepoint {cid} at ({x}, {z}) > 15 px from any kingdom border")
    return _fail(errors, {"chokepoint_count": len(chokes)}) if errors else _ok({"chokepoint_count": len(chokes)})


def check_f6_dungeons_separation(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    locs = bundle["locations_doc"].get("locations", [])
    settlements = [loc for loc in locs if loc.get("type") in {"capital", "metropolis", "city", "village"}]
    dungeons = [loc for loc in locs if loc.get("type") == "dungeon"]
    errors: List[str] = []
    if len(dungeons) < 45:
        errors.append(f"Dungeon count {len(dungeons)} < 45")

    ranks_present = {str(d.get("rank", "")).upper() for d in dungeons}
    req_ranks = {"OVERRANK", "SSS", "SS", "S", "A", "B", "C", "D", "E", "F"}
    missing_ranks = sorted(req_ranks - ranks_present)
    if missing_ranks:
        errors.append(f"Missing dungeon ranks in v2-locations.json: {missing_ranks}")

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
    settle_pts = [(str(s.get("id", "")), int(s["x"]), int(s["z"])) for s in settlements]
    for d in dungeons:
        did = d.get("id", "?")
        x, y, z = int(d["x"]), int(d["y"]), int(d["z"])
        rank = str(d.get("rank", "")).upper()
        if H[z, x] <= SEA_LEVEL or W[z, x] > H[z, x]:
            errors.append(f"Dungeon {did} not on dry solid land")
        if abs(y - (int(H[z, x]) + 1)) > 1:
            errors.append(f"Dungeon {did} y={y} desynced from surface H+1={int(H[z,x])+1}")
        is_night_city = (962 <= x <= 1022 and 650 <= z <= 710) and rank in {"A", "B", "C", "D", "E", "F"}
        relevant_settles = [
            (sid, sx, sz)
            for sid, sx, sz in settle_pts
            if not (is_night_city and sid == "k05-metropolis-1")
        ]
        if relevant_settles:
            min_d = min(math.hypot(x - sx, z - sz) for _, sx, sz in relevant_settles)
            req_d = tier_min_dist.get(rank, 16.0)
            if min_d < req_d:
                errors.append(
                    f"Dungeon {did} ({rank}) too close to settlement: {min_d:.1f} < {req_d:.1f} px"
                )

    return _fail(errors, {"dungeon_count": len(dungeons)}) if errors else _ok({"dungeon_count": len(dungeons)})


# ---------------------------------------------------------------------------
# Feature F7: Solaris Wilds & Original Natural Wonders
# ---------------------------------------------------------------------------

CANONICAL_WILDS = ("great-marsh", "rot-marsh", "thunder-mountains", "undead-plains", "entertainment-district")


def _find_wild_loc(locs: List[dict], key: str) -> Optional[dict]:
    for loc in locs:
        lid = str(loc.get("id", "")).lower()
        name = str(loc.get("name", "")).lower()
        if key == "great-marsh" and ("great-marsh" in lid or "거대 늪" in name):
            return loc
        if key == "rot-marsh" and ("rot-marsh" in lid or "부패 늪" in name):
            return loc
        if key == "thunder-mountains" and ("thunder" in lid or "천둥의 산" in name):
            return loc
        if key == "undead-plains" and ("undead" in lid or "언데드 평야" in name):
            return loc
        if key == "entertainment-district" and ("entertainment" in lid or "유흥" in name or "등잔가" in name):
            return loc
    return None


def check_f7_five_wilds_present(bundle: dict) -> dict:
    R = bundle["region_grid"]
    locs = bundle["locations_doc"].get("locations", [])
    errors: List[str] = []
    found = {}
    for wkey in CANONICAL_WILDS:
        loc = _find_wild_loc(locs, wkey)
        if not loc:
            errors.append(f"Missing canonical Solaris wild in v2-locations.json: {wkey}")
        else:
            found[wkey] = loc
            if wkey != "entertainment-district":
                rid = R[int(loc["z"]), int(loc["x"])]
                if rid <= 0 or int(np.sum(R == rid)) < 400:
                    errors.append(f"Wild {wkey} region_grid area < 400 px (rid={rid})")
    return _fail(errors) if errors else _ok({"wilds": list(found.keys())})


def check_f7_marsh_and_thunder_geology(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    B = bundle["biome_id"]
    T = bundle["terrain_id"]
    R = bundle["region_grid"]
    locs = bundle["locations_doc"].get("locations", [])
    errors: List[str] = []

    gm = _find_wild_loc(locs, "great-marsh")
    rm = _find_wild_loc(locs, "rot-marsh")
    tm = _find_wild_loc(locs, "thunder-mountains")
    if not (gm and rm and tm):
        return _fail(["Missing marsh or thunder mountain locations"])

    for label, loc in (("great-marsh", gm), ("rot-marsh", rm)):
        rid = R[int(loc["z"]), int(loc["x"])]
        mask = (R == rid) if rid > 0 else np.zeros(H.shape, dtype=bool)
        if not np.any(mask):
            errors.append(f"{label} region mask empty")
            continue
        mean_h = float(H[mask].mean())
        wet_ratio = float(np.mean((W[mask] > H[mask]) | (H[mask] <= SEA_LEVEL + 4)))
        if not (62.0 <= mean_h <= 76.0):
            errors.append(f"{label} mean elevation {mean_h:.1f} outside marsh range [62, 76]")
        if wet_ratio < 0.10:
            errors.append(f"{label} wet/lowland ratio {wet_ratio:.2f} < 0.10")

    gm_rid = R[int(gm["z"]), int(gm["x"])]
    rm_rid = R[int(rm["z"]), int(rm["x"])]
    if gm_rid > 0 and rm_rid > 0:
        gm_b = int(np.bincount(B[R == gm_rid].clip(min=0)).argmax())
        rm_b = int(np.bincount(B[R == rm_rid].clip(min=0)).argmax())
        gm_t = int(np.bincount(T[R == gm_rid]).argmax())
        rm_t = int(np.bincount(T[R == rm_rid]).argmax())
        if gm_b == rm_b and gm_t == rm_t:
            errors.append("Great Marsh and Rot Marsh share identical dominant biome and terrain IDs")

    tm_rid = R[int(tm["z"]), int(tm["x"])]
    tm_mask = (R == tm_rid) if tm_rid > 0 else np.zeros(H.shape, dtype=bool)
    if not np.any(tm_mask):
        errors.append("Mountains of Thunder region mask empty")
    else:
        tm_max = int(H[tm_mask].max())
        tm_std = float(H[tm_mask].std())
        if tm_max < 175:
            errors.append(f"Mountains of Thunder max H={tm_max} < 175")
        if tm_std < 18.0:
            errors.append(f"Mountains of Thunder spire relief std={tm_std:.1f} < 18.0")

    return _fail(errors) if errors else _ok()


def check_f7_undead_and_entertainment_signatures(bundle: dict) -> dict:
    H = bundle["height_y"]
    R = bundle["region_grid"]
    locs = bundle["locations_doc"].get("locations", [])
    up = _find_wild_loc(locs, "undead-plains")
    ed = _find_wild_loc(locs, "entertainment-district")
    if not (up and ed):
        return _fail(["Missing Undead Plains or Entertainment District"])
    errors: List[str] = []

    up_rid = R[int(up["z"]), int(up["x"])]
    up_mask = (R == up_rid) if up_rid > 0 else np.zeros(H.shape, dtype=bool)
    if np.any(up_mask):
        mean_h = float(H[up_mask].mean())
        grad = ndimage.maximum_filter(H, size=3) - ndimage.minimum_filter(H, size=3)
        flat_ratio = float(np.mean(grad[up_mask] < 6))
        sinkholes = int(np.sum((ndimage.gaussian_filter(H.astype(float), sigma=5) - H >= 4.0) & up_mask))
        if not (68.0 <= mean_h <= 105.0):
            errors.append(f"Undead Plains mean H={mean_h:.1f} outside [68, 105]")
        if flat_ratio < 0.60:
            errors.append(f"Undead Plains gentle steppe ratio {flat_ratio:.2f} < 0.60")
        if sinkholes < 10:
            errors.append(f"Undead Plains sinkhole depressions {sinkholes} < 10")

    ex, ez = int(ed["x"]), int(ed["z"])
    k05_hubs = [loc for loc in locs if loc.get("kingdom") == "K05" and loc.get("type") in {"metropolis", "city", "capital"}]
    if k05_hubs:
        min_d = min(math.hypot(ex - int(h["x"]), ez - int(h["z"])) for h in k05_hubs)
        if min_d > 35.0:
            errors.append(f"Entertainment District distance to K05 hub {min_d:.1f} > 35 px")
    z1, z2 = max(0, ez - 2), min(CANVAS_DEPTH, ez + 3)
    x1, x2 = max(0, ex - 2), min(CANVAS_WIDTH, ex + 3)
    pad_range = int(H[z1:z2, x1:x2].max() - H[z1:z2, x1:x2].min())
    if pad_range > 6:
        errors.append(f"Entertainment District pad range {pad_range} > 6")

    return _fail(errors) if errors else _ok()


def _get_solaris_wonders(locs: List[dict]) -> List[dict]:
    return [
        loc for loc in locs
        if (loc.get("category") == "wonder" or loc.get("type") == "wonder")
        and str(loc.get("continent", "solaris")).lower() in {"solaris", "central", ""}
    ]


def check_f7_wonders_count_and_spacing(bundle: dict) -> dict:
    locs = bundle["locations_doc"].get("locations", [])
    wonders = _get_solaris_wonders(locs)
    errors: List[str] = []
    if len(wonders) < 6:
        errors.append(f"Original Solaris natural wonders count {len(wonders)} < 6")
    for i in range(len(wonders)):
        for j in range(i + 1, len(wonders)):
            d = math.hypot(int(wonders[i]["x"]) - int(wonders[j]["x"]), int(wonders[i]["z"]) - int(wonders[j]["z"]))
            if d < 40.0:
                errors.append(f"Wonders {wonders[i]['id']} & {wonders[j]['id']} too close: {d:.1f} < 40 px")
    return _fail(errors, {"wonder_count": len(wonders)}) if errors else _ok({"wonder_count": len(wonders)})


def check_f7_wonders_geology(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    B = bundle["biome_id"]
    R = bundle["region_grid"]
    pal = bundle.get("biome_palette", {})
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    sol_mask = conts["solaris"]["mask"]
    wonders = _get_solaris_wonders(bundle["locations_doc"].get("locations", []))
    if len(wonders) < 6:
        return _fail([f"Need >= 6 wonders, got {len(wonders)}"])

    generic_names = {"plains", "meadow", "sunflower_plains", "ocean", "deep_ocean", "river"}
    errors: List[str] = []
    for w in wonders:
        wid = w.get("id", "?")
        x, z = int(w["x"]), int(w["z"])
        if not (0 <= x < CANVAS_WIDTH and 0 <= z < CANVAS_DEPTH):
            errors.append(f"Wonder {wid} out of bounds")
            continue
        if not sol_mask[z, x] and W[z, x] == SEA_LEVEL and H[z, x] <= SEA_LEVEL:
            errors.append(f"Wonder {wid} at ({x}, {z}) sits in open ocean (H={H[z,x]})")
            continue
        z1, z2 = max(0, z - 20), min(CANVAS_DEPTH, z + 21)
        x1, x2 = max(0, x - 20), min(CANVAS_WIDTH, x + 21)
        patch_h = H[z1:z2, x1:x2]
        patch_w = W[z1:z2, x1:x2]
        patch_b = B[z1:z2, x1:x2]
        patch_r = R[z1:z2, x1:x2]

        relief = int(patch_h.max() - patch_h.min())
        std_h = float(np.std(patch_h))
        inland_water_count = int(np.sum((patch_w > patch_h) & (patch_w > SEA_LEVEL)))
        has_inland_water = (inland_water_count >= 10)

        # Subtract local linear plane fit a*x + b*z + c so ordinary featureless slopes fail
        py_g, px_g = np.mgrid[z1:z2, x1:x2]
        a_mat = np.column_stack([px_g.ravel(), py_g.ravel(), np.ones(px_g.size, dtype=np.float64)])
        coef, _, _, _ = np.linalg.lstsq(a_mat, patch_h.astype(np.float64).ravel(), rcond=None)
        detrended = patch_h.astype(np.float64) - (a_mat @ coef).reshape(patch_h.shape)
        detrended_std = float(np.std(detrended))
        has_dramatic_relief = (
            relief >= 18
            and std_h >= 5.0
            and detrended_std >= 4.0
            and (int(patch_r.max()) > 0 or detrended_std >= 8.0)
        )

        non_generic_px = 0
        for bid in np.unique(patch_b):
            bname = _palette_lookup(pal, int(bid)).lower().split(":")[-1]
            if bname:
                is_gen = bname in generic_names
            else:
                is_gen = int(bid) in {0, 1, 2, 3, 15, 16}
            if not is_gen:
                non_generic_px += int(np.sum(patch_b == bid))
        non_generic_ratio = non_generic_px / max(1, patch_b.size)
        has_distinct_biome = (non_generic_ratio >= 0.15 and int(patch_r.max()) > 0 and relief >= 12)

        if not (has_dramatic_relief or has_inland_water or has_distinct_biome):
            errors.append(
                f"Wonder {wid} lacks distinct geological/hydrological/biome signature "
                f"(relief={relief}, std={std_h:.2f}, detrend_std={detrended_std:.2f}, water_px={inland_water_count}, non_gen={non_generic_ratio:.2f})"
            )
    return _fail(errors) if errors else _ok()


# ---------------------------------------------------------------------------
# Feature F8: Caelum N-S Redesign & Open Ocean Hazards
# ---------------------------------------------------------------------------

def _is_snow_biome(bid: int, palette) -> bool:
    name = _palette_lookup(palette, int(bid)).lower().strip()
    if name:
        short = name.split(":")[-1]
        if short in EXACT_SNOW_ICE_BIOMES:
            return True
        if short.startswith(("snowy_", "frozen_")) or short.endswith("_ice"):
            return True
        return False
    # Standard WP / MC numeric snow/ice fallback IDs without colliding with 10 (jungle in fixtures) or 11 (badlands)
    return bid in {12, 13, 26, 30, 31, 140, 158, 184, 185, 186, 187}


def check_f8_caelum_ns_progression(bundle: dict) -> dict:
    H = bundle["height_y"]
    B = bundle["biome_id"]
    F = bundle["frost_mask"]
    pal = bundle.get("biome_palette", {})
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    cae = conts["caelum"]
    _, z1, _, z2 = cae["bbox"]
    span_z = z2 - z1 + 1
    errors: List[str] = []
    if span_z < 700:
        errors.append(f"Caelum N-S span {span_z} < 700 px")

    mask = cae["mask"]
    q_size = span_z / 4.0
    q_biomes = []
    for qi in range(4):
        qz1 = int(z1 + qi * q_size)
        qz2 = int(z1 + (qi + 1) * q_size)
        qmask = np.zeros_like(mask)
        qmask[qz1 : min(CANVAS_DEPTH, qz2), :] = mask[qz1 : min(CANVAS_DEPTH, qz2), :]
        if np.any(qmask):
            dom_b = int(np.bincount(B[qmask].clip(min=0)).argmax())
            q_biomes.append(dom_b)

    if len(set(q_biomes)) < 3:
        errors.append(f"Caelum lacks N-S latitudinal biome progression (quartile dominants={q_biomes})")

    # Southern quartile frost & icy wall check
    sz1 = int(z1 + 3 * q_size)
    s_mask = np.zeros_like(mask)
    s_mask[sz1 : z2 + 1, :] = mask[sz1 : z2 + 1, :]
    if np.sum(F[s_mask] == 1) < 500:
        errors.append("Caelum southern quartile missing icy frost_mask == 1 zone")
    south_snow = sum(1 for b in np.unique(B[s_mask]) if _is_snow_biome(int(b), pal))
    if south_snow == 0:
        errors.append("Caelum southern quartile has 0 snowy/ice biomes")

    return _fail(errors, {"span_z": span_z, "quartile_biomes": q_biomes}) if errors else _ok(
        {"span_z": span_z, "quartile_biomes": q_biomes}
    )


def check_f8_caelum_macro_features(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    cae = conts["caelum"]
    x1, z1, x2, z2 = cae["bbox"]
    errors: List[str] = []

    # (a) Caldera inland sea inside Caelum bbox surrounded by volcanic rim
    sub_h = H[z1 : z2 + 1, x1 : x2 + 1]
    sub_w = W[z1 : z2 + 1, x1 : x2 + 1]
    caldera_water = (sub_w > sub_h) & (sub_w >= SEA_LEVEL)
    # Exclude ocean touching bbox outer boundary
    wlab, wn = ndimage.label(caldera_water)
    border_ids = set(np.unique(wlab[0, :])) | set(np.unique(wlab[-1, :])) | set(np.unique(wlab[:, 0])) | set(np.unique(wlab[:, -1]))
    caldera_found = False
    for cid in range(1, wn + 1):
        if cid in border_ids:
            continue
        cmask = wlab == cid
        if int(np.sum(cmask)) >= 200:
            rim = ndimage.binary_dilation(cmask, iterations=8) & (~cmask) & (sub_h > SEA_LEVEL)
            if np.any(rim):
                basin_w = float(sub_w[cmask].mean())
                if float(sub_h[rim].mean()) >= basin_w + 20.0:
                    caldera_found = True
                    break
    if not caldera_found:
        errors.append("Caelum missing enclosed caldera inland sea (area >= 200, rim >= water + 20)")

    # (b) Stratified plateaus & grand canyon (5x5 range >= 20 over >= 800 cells)
    grad5 = ndimage.maximum_filter(sub_h, size=5) - ndimage.minimum_filter(sub_h, size=5)
    canyon_cells = int(np.sum((grad5 >= 20) & cae["mask"][z1 : z2 + 1, x1 : x2 + 1]))
    if canyon_cells < 800:
        errors.append(f"Caelum canyon/plateau relief cells (5x5 range >= 20) {canyon_cells} < 800")

    # (c) Southern archipelago (>= 8 islands in southern quartile)
    sz_start = z1 + int(0.70 * (z2 - z1))
    labeled = conts["labeled"]
    counts = conts["counts"]
    south_ids = np.unique(labeled[sz_start : min(CANVAS_DEPTH, z2 + 80), max(0, x1 - 40) : min(CANVAS_WIDTH, x2 + 40)])
    south_islands = [int(i) for i in south_ids if i not in {0, cae["id"], conts["solaris"]["id"], conts["ashveil"]["id"]} and 4 <= int(counts[i]) <= 3000]
    if len(south_islands) < 8:
        errors.append(f"Caelum southern archipelago islands {len(south_islands)} < 8")

    return _fail(errors) if errors else _ok()


def check_f8_caelum_story_sites(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    cae_mask = conts["caelum"]["mask"]
    filled_cae = ndimage.binary_fill_holes(cae_mask)
    cae_dist = ndimage.distance_transform_edt(~filled_cae)
    cae_x1 = conts["caelum"]["bbox"][0]
    locs = bundle["locations_doc"].get("locations", [])
    errors: List[str] = []

    non_dungeon_locs = [l for l in locs if str(l.get("type", "")).lower() != "dungeon"]
    dc = [l for l in non_dungeon_locs if "death-counter" in str(l.get("id", "")).lower() or "사망 카운터" in str(l.get("name", ""))]
    anchor = [l for l in non_dungeon_locs if "anchor" in str(l.get("id", "")).lower() or "닻" in str(l.get("name", ""))]
    all_angels = [l for l in non_dungeon_locs if "angel" in str(l.get("id", "")).lower() or "천사" in str(l.get("name", ""))]
    # Caelum houses 3 of the 7 Angels (Solaris houses the other 4); filter to Caelum-side angels
    angels = [
        l for l in all_angels
        if str(l.get("continent", "")).lower() == "caelum" or int(l["x"]) >= cae_x1 - 40
    ]

    if not dc:
        errors.append("Missing Caelum Death Counter sanctum in v2-locations.json")
    if not anchor:
        errors.append("Missing Caelum Ancient Anchor ruin in v2-locations.json")
    if len(angels) < 3:
        errors.append(f"Caelum Angel sanctuaries count {len(angels)} < 3")

    for site in dc + anchor + angels:
        x, y, z = int(site["x"]), int(site["y"]), int(site["z"])
        if not (0 <= x < CANVAS_WIDTH and 0 <= z < CANVAS_DEPTH):
            errors.append(f"Caelum story site {site['id']} out of bounds ({x}, {z})")
            continue
        if not ((filled_cae[z, x] or cae_dist[z, x] <= 40.0) and H[z, x] > SEA_LEVEL and W[z, x] <= H[z, x]):
            errors.append(f"Caelum story site {site['id']} not on dry Caelum land")
        if abs(y - (int(H[z, x]) + 1)) > 1:
            errors.append(f"Caelum story site {site['id']} y={y} desynced from surface")

    for i in range(len(angels)):
        for j in range(i + 1, len(angels)):
            d = math.hypot(int(angels[i]["x"]) - int(angels[j]["x"]), int(angels[i]["z"]) - int(angels[j]["z"]))
            if d < 35.0:
                errors.append(f"Angel sanctuaries {angels[i]['id']} & {angels[j]['id']} too close: {d:.1f} < 35 px")

    return _fail(errors) if errors else _ok()


def check_f8_open_ocean_width(bundle: dict) -> dict:
    H = bundle["height_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    sol = conts["solaris"]["mask"]
    cae = conts["caelum"]["mask"]

    # Minimum Euclidean distance between Solaris and Caelum over z in [350, 1050]
    sz, sx = np.where(sol[350:1050, :])
    cz, cx = np.where(cae[350:1050, :])
    if len(sx) == 0 or len(cx) == 0:
        return _fail(["Solaris or Caelum absent in z=[350, 1050]"])

    # Fast exact distance via distance_transform_edt on ~sol sampled on cae points
    edt = ndimage.distance_transform_edt(~sol)
    min_dist = float(edt[cae].min())
    if not (155.0 <= min_dist <= 235.0):
        return _fail([f"Open ocean gap between Solaris & Caelum {min_dist:.1f} px outside [155, 235] (~6,000 blocks)"], {"min_dist_px": min_dist})
    return _ok({"min_dist_px": min_dist})


def check_f8_ocean_hazards_and_bathymetry(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    R = bundle["region_grid"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    locs = bundle["locations_doc"].get("locations", [])
    errors: List[str] = []

    has_storm = any(k in str(l.get("id", "")).lower() or k in str(l.get("name", "")) for l in locs for k in ("storm", "maelstrom", "폭풍"))
    has_reef = any(k in str(l.get("id", "")).lower() or k in str(l.get("name", "")) for l in locs for k in ("reef", "암초"))
    has_current = any(k in str(l.get("id", "")).lower() or k in str(l.get("name", "")) for l in locs for k in ("current", "trench", "해류", "한류", "해구"))
    if not (has_storm and has_reef and has_current):
        errors.append(f"Open Ocean missing hazard entries in v2-locations.json (storm={has_storm}, reef={has_reef}, current={has_current})")

    # Check ocean bathymetry mid-ocean (dist >= 30 from the 3 continents)
    major_land = conts["solaris"]["mask"] | conts["caelum"]["mask"] | conts["ashveil"]["mask"]
    dist_land = ndimage.distance_transform_edt(~major_land)
    mid_ocean = (W == SEA_LEVEL) & (H <= SEA_LEVEL) & (dist_land >= 30.0)
    # Focus between Solaris and Caelum / general mid-ocean
    trenches = int(np.sum(mid_ocean & (H <= 20)))
    reefs = int(np.sum(mid_ocean & (H >= 54)))
    if trenches < 100:
        errors.append(f"Mid-ocean bathymetry missing deep trenches (H <= 20): {trenches} < 100")
    if reefs < 50:
        errors.append(f"Mid-ocean bathymetry missing shallow reef shoals (H >= 54): {reefs} < 50")

    # Check region_grid tags some ocean hazards
    ocean_regions = np.unique(R[(W == SEA_LEVEL) & (H <= SEA_LEVEL) & (R > 0)])
    if len(ocean_regions) < 2:
        errors.append(f"region_grid ocean hazard zones count {len(ocean_regions)} < 2")

    return _fail(errors, {"trenches": trenches, "reefs": reefs}) if errors else _ok({"trenches": trenches, "reefs": reefs})


# ---------------------------------------------------------------------------
# Feature F9: Ashveil Cliff-Isolated Plains & Geometric Traces
# ---------------------------------------------------------------------------

def check_f9_ashveil_scale_and_isolation(bundle: dict) -> dict:
    H = bundle["height_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    ash = conts["ashveil"]
    sol = conts["solaris"]
    errors: List[str] = []
    if ash["area"] < 90000:
        errors.append(f"Ashveil land area {ash['area']} < 90,000 cols")
    edt = ndimage.distance_transform_edt(~sol["mask"])
    gap = float(edt[ash["mask"]].min())
    if gap < 80.0:
        errors.append(f"Ashveil gap to Solaris {gap:.1f} < 80 px")
    return _fail(errors, {"area": ash["area"], "gap": gap}) if errors else _ok({"area": ash["area"], "gap": gap})


def check_f9_ashveil_zero_frost(bundle: dict) -> dict:
    H = bundle["height_y"]
    B = bundle["biome_id"]
    T = bundle["terrain_id"]
    F = bundle["frost_mask"]
    pal = bundle.get("biome_palette", {})
    tpal = bundle.get("terrain_palette", {})
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    x1, z1, x2, z2 = conts["ashveil"]["bbox"]
    bx1, bz1 = max(0, x1 - 10), 0
    bx2, bz2 = min(CANVAS_WIDTH, x2 + 11), min(CANVAS_DEPTH, z2 + 11)
    frost_sum = int(np.sum(F[bz1:bz2, bx1:bx2]))
    errors: List[str] = []
    if frost_sum != 0:
        errors.append(f"Ashveil frost_mask non-zero: {frost_sum} frost pixel(s) detected")

    ash_mask = conts["ashveil"]["mask"]
    ash_biomes = np.unique(B[ash_mask])
    snow_ids = [int(b) for b in ash_biomes if _is_snow_biome(int(b), pal)]
    if snow_ids:
        errors.append(f"Ashveil contains forbidden snowy/frozen biome IDs: {snow_ids}")

    ash_tids = np.unique(T[ash_mask])
    bad_tids = []
    for tid in ash_tids:
        tname = _palette_lookup(tpal, int(tid)).upper()
        if tname and any(tok in tname for tok in SNOW_TERRAIN_TOKENS):
            bad_tids.append(f"{int(tid)}({tname})")
    if bad_tids:
        errors.append(f"Ashveil contains forbidden snow/ice terrain IDs: {bad_tids}")
    return _fail(errors) if errors else _ok()


def check_f9_ashveil_coastal_cliffs(bundle: dict) -> dict:
    H = bundle["height_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    ash_mask = conts["ashveil"]["mask"]
    # Outer ocean around Ashveil (fill holes so mirror lakes are NOT treated as outer coastline)
    filled = ndimage.binary_fill_holes(ash_mask)
    outer_coast = filled & (~ndimage.binary_erosion(filled))
    # Check elevation within 10 px inward of outer coastline
    dist_from_outer = ndimage.distance_transform_edt(filled)
    coastal_ring = ash_mask & (dist_from_outer >= 1.0) & (dist_from_outer <= 10.0)
    if not np.any(coastal_ring):
        return _fail(["Ashveil coastal cliff ring empty"])

    # Measure cliff height along outer coast samples: for each outer_coast pixel, max H in 10px neighborhood inside Ashveil
    max_h_local = ndimage.maximum_filter(np.where(ash_mask, H, SEA_LEVEL), size=19)
    cliff_high_ratio = float(np.mean(max_h_local[outer_coast] >= SEA_LEVEL + 18))

    grad = ndimage.maximum_filter(H, size=3) - ndimage.minimum_filter(H, size=3)
    steep_local = ndimage.maximum_filter(grad, size=9)
    steep_ratio = float(np.mean(steep_local[outer_coast] >= 6))  # >= 3 blocks/px across 2px

    errors: List[str] = []
    if cliff_high_ratio < 0.65:
        errors.append(f"Ashveil sheer coastal cliff (Y >= 80 within 10px) coverage {cliff_high_ratio:.2%} < 65%")
    if steep_ratio < 0.60:
        errors.append(f"Ashveil steep perimeter gradient ratio {steep_ratio:.2%} < 60%")
    return _fail(errors, {"cliff_high_ratio": cliff_high_ratio, "steep_ratio": steep_ratio}) if errors else _ok(
        {"cliff_high_ratio": cliff_high_ratio, "steep_ratio": steep_ratio}
    )


def check_f9_ashveil_plains_and_mirror_lakes(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    ash_mask = conts["ashveil"]["mask"]
    filled = ndimage.binary_fill_holes(ash_mask)
    dist_in = ndimage.distance_transform_edt(filled)
    interior_dry = ash_mask & (dist_in > 12.0) & (W <= H)
    if int(np.sum(interior_dry)) < 1000:
        return _fail(["Ashveil interior dry plain too small"])

    med_h = float(np.median(H[interior_dry]))
    grad3 = ndimage.maximum_filter(H, size=3) - ndimage.minimum_filter(H, size=3)
    gentle_ratio = float(np.mean(grad3[interior_dry] <= 3))

    # Mirror lakes inside Ashveil bounding box
    x1, z1, x2, z2 = conts["ashveil"]["bbox"]
    sub_inland = (W[z1 : z2 + 1, x1 : x2 + 1] > H[z1 : z2 + 1, x1 : x2 + 1]) & (W[z1 : z2 + 1, x1 : x2 + 1] > SEA_LEVEL) & filled[z1 : z2 + 1, x1 : x2 + 1]
    sub_w = W[z1 : z2 + 1, x1 : x2 + 1]
    mirror_lakes = 0
    for w_val in np.unique(sub_w[sub_inland]):
        blab, _ = ndimage.label(sub_inland & (sub_w == w_val))
        bcnt = np.bincount(blab.ravel())
        bcnt[0] = 0
        mirror_lakes += int(np.sum(bcnt >= 60))

    errors: List[str] = []
    if not (78.0 <= med_h <= 125.0):
        errors.append(f"Ashveil interior median H={med_h:.1f} outside [78, 125]")
    if gentle_ratio < 0.65:
        errors.append(f"Ashveil interior gentle plain (3x3 range <= 3) {gentle_ratio:.2%} < 65%")
    if mirror_lakes < 2:
        errors.append(f"Ashveil mirror lakes (constant W > 62, area >= 60) count {mirror_lakes} < 2")
    return _fail(errors, {"med_h": med_h, "gentle_ratio": gentle_ratio, "mirror_lakes": mirror_lakes}) if errors else _ok(
        {"med_h": med_h, "gentle_ratio": gentle_ratio, "mirror_lakes": mirror_lakes}
    )


def check_f9_ashveil_geometric_relief(bundle: dict) -> dict:
    H = bundle["height_y"]
    W = bundle["water_y"]
    conts, errs = detect_continents(H)
    if errs:
        return _fail(errs)
    ash_mask = conts["ashveil"]["mask"]
    filled = ndimage.binary_fill_holes(ash_mask)
    dist_in = ndimage.distance_transform_edt(filled)
    interior = ash_mask & (dist_in > 16.0) & (W <= H)
    if int(np.sum(interior)) < 5000:
        return _fail(["Ashveil interior too small for geometric relief analysis"])

    # Compute local detrended height cleanly inside interior
    h_float = H.astype(np.float64)
    # Mask-normalized gaussian blur so cliff edge doesn't bias interior
    w_mask = interior.astype(np.float64)
    num = ndimage.gaussian_filter(h_float * w_mask, sigma=18.0)
    den = np.maximum(ndimage.gaussian_filter(w_mask, sigma=18.0), 1e-6)
    trend = num / den
    detrend = (h_float - trend)[interior]

    std_d = float(np.std(detrend))
    p95_d = float(np.percentile(np.abs(detrend), 95))

    # Measure concentric ring regularity around Ashveil centroid AND orthogonal grid regularity
    ys, xs = np.where(interior)
    cx, cz = float(xs.mean()), float(ys.mean())
    r = np.hypot(xs - cx, ys - cz)
    r_bins = (r // 6.0).astype(np.int32)
    ring_means = np.zeros_like(detrend)
    for rb in np.unique(r_bins):
        m = r_bins == rb
        if np.sum(m) >= 50:
            ring_means[m] = detrend[m].mean()
    ring_score = float(np.std(ring_means)) / max(std_d, 1e-6)

    # Also check orthogonal grid projection (row/col periodic means inside largest inscribed bbox)
    x1, z1, x2, z2 = conts["ashveil"]["bbox"]
    sub_det = (h_float - trend)[z1 : z2 + 1, x1 : x2 + 1]
    sub_int = interior[z1 : z2 + 1, x1 : x2 + 1]
    row_means = np.array([sub_det[i, sub_int[i]].mean() for i in range(sub_det.shape[0]) if np.sum(sub_int[i]) >= 80])
    col_means = np.array([sub_det[sub_int[:, j], j].mean() for j in range(sub_det.shape[1]) if np.sum(sub_int[:, j]) >= 80])
    ortho_score = 0.0
    if len(row_means) > 10 and len(col_means) > 10:
        ortho_score = (float(np.var(row_means)) + float(np.var(col_means))) / max(float(np.var(detrend)), 1e-6)

    # Also compute 2D FFT spectral peak ratio so 2D checkerboards cos(kx)*cos(kz) pass while isotropic noise fails
    det_zm = np.where(sub_int, sub_det - float(detrend.mean()), 0.0)
    fft_pw = np.abs(np.fft.fft2(det_zm)) ** 2
    fft_pw[0, 0] = 0.0
    fft_sorted = np.sort(fft_pw.ravel())[::-1]
    fft_top16_ratio = float(fft_sorted[:16].sum()) / (float(fft_sorted.sum()) + 1e-12)

    errors: List[str] = []
    if p95_d > 6.0:
        errors.append(f"Ashveil geometric relief too extreme/grotesque: p95={p95_d:.2f} > 6.0 blocks")
    if not (0.8 <= std_d <= 3.5):
        errors.append(f"Ashveil detrended relief std={std_d:.2f} outside subtle range [0.8, 3.5]")
    if ring_score < 0.25 and ortho_score < 0.12 and fft_top16_ratio < 0.22:
        errors.append(
            f"Ashveil lacks detectable subtle geometric pattern "
            f"(ring_score={ring_score:.3f} < 0.25, ortho_score={ortho_score:.3f} < 0.12, fft_top16={fft_top16_ratio:.3f} < 0.22)"
        )
    return _fail(
        errors,
        {"std": std_d, "p95": p95_d, "ring_score": ring_score, "ortho_score": ortho_score, "fft_top16": fft_top16_ratio},
    ) if errors else _ok(
        {"std": std_d, "p95": p95_d, "ring_score": ring_score, "ortho_score": ortho_score, "fft_top16": fft_top16_ratio}
    )
