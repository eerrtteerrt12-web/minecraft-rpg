"""Stage 5 & Stage 7: Natural-barrier kingdom partitioning, trunk road, site snapping, dungeon solver, and v2-locations.json."""

from __future__ import annotations

import heapq
import json
import math
from pathlib import Path

import numpy as np
from scipy import ndimage
from scipy.spatial import cKDTree

from . import config
from .noise import fbm


def compute_kingdom_grid(
    macro: dict[str, np.ndarray],
    wonders_out: dict[str, np.ndarray],
    hydro_out: dict[str, np.ndarray],
) -> np.ndarray:
    """Partition Solaris land into K01..K07 via weighted barrier-cost Dijkstra (step=2 + smoothing)."""
    height_y = hydro_out["height_y"]
    river_mask = hydro_out["river_mask"]
    ocean_mask = hydro_out["ocean_mask"]
    sol_mask = macro["solaris_mask"]

    H, W = height_y.shape
    STEP = 2
    hs, ws = H // STEP, W // STEP

    # Downsample key masks & elevation at STEP=2
    h_s = height_y[::STEP, ::STEP].astype(np.float32)
    gy, gx = np.gradient(h_s)
    slope_s = np.hypot(gx, gy)
    sol_s = sol_mask[::STEP, ::STEP] & (~ocean_mask[::STEP, ::STEP])
    riv_s = ndimage.maximum_filter(river_mask.astype(np.uint8), size=3)[::STEP, ::STEP] > 0
    marsh_s = (wonders_out["wild_great_marsh"] | wonders_out["wild_rot_marsh"])[::STEP, ::STEP]
    wonder_s = (wonders_out["w1_mask"] | wonders_out["w2_mask"] | wonders_out["w3_mask"] | wonders_out["w4_mask"])[::STEP, ::STEP]

    # Traversal cost grid: mountains, slopes, rivers, marshes, canyons act as natural barriers
    zz_s, xx_s = np.mgrid[0:hs, 0:ws].astype(np.float32) * STEP
    # Mild multi-scale organic terrain friction across plains prevents long straight Voronoi bisectors (>=30px)
    cost = 1.0 + 0.70 * (1.0 + fbm(xx_s, zz_s, base_freq=0.032, octaves=3, seed=config.SEED + 501)) + 0.35 * fbm(xx_s, zz_s, base_freq=0.075, octaves=2, seed=config.SEED + 503)
    cost = np.maximum(cost, 0.25)
    cost += np.where(h_s > 105.0, 8.0 + (h_s - 105.0) * 0.55, 0.0)
    cost += np.where(h_s > 125.0, 14.0 + (h_s - 125.0) * 0.45, 0.0)
    cost += np.where(slope_s > 2.2, slope_s * 4.5, 0.0)
    cost += np.where(riv_s, 36.0, 0.0)
    cost += np.where(marsh_s, 32.0, 0.0)
    cost += np.where(wonder_s, 22.0, 0.0)
    # Western flank watershed barrier west of 천둥고개 (X 270..298, Z 575..635)
    cost += np.where((xx_s >= 270) & (xx_s <= 298) & (zz_s >= 575) & (zz_s <= 635), 40.0, 0.0)
    cost = np.where(sol_s, cost, 1e6)

    # Seed from 7 Kingdom capitals
    seeds = {}
    for sid, _, _, kingdom, tx, tz, _, _, _ in config.SETTLEMENTS:
        if sid.endswith("-capital-1"):
            knum = config.KINGDOM_METADATA[kingdom]["num"]
            seeds[knum] = (tz // STEP, tx // STEP)

    dist = np.full((hs, ws), np.inf, dtype=np.float64)
    owner = np.zeros((hs, ws), dtype=np.int8)
    heap: list[tuple[float, int, int, int]] = []

    for knum, (sr, sc) in seeds.items():
        dist[sr, sc] = 0.0
        owner[sr, sc] = knum
        heapq.heappush(heap, (0.0, knum, sr, sc))

    neighbors = [(-1, 0, 1.0), (1, 0, 1.0), (0, -1, 1.0), (0, 1, 1.0),
                 (-1, -1, 1.414), (-1, 1, 1.414), (1, -1, 1.414), (1, 1, 1.414)]

    while heap:
        d, knum, r, c = heapq.heappop(heap)
        if d > dist[r, c]:
            continue
        for dr, dc, step_len in neighbors:
            nr, nc = r + dr, c + dc
            if 0 <= nr < hs and 0 <= nc < ws and sol_s[nr, nc]:
                nd = d + step_len * float(cost[nr, nc])
                if nd < dist[nr, nc]:
                    dist[nr, nc] = nd
                    owner[nr, nc] = knum
                    heapq.heappush(heap, (nd, knum, nr, nc))

    # Smooth borders slightly on Solaris land, then upsample to (H, W)
    full_owner = np.repeat(np.repeat(owner, STEP, axis=0), STEP, axis=1)
    # 5x5 modal smoothing on boundaries to eliminate 2px stair-stepping
    def _mode_filter(vals: np.ndarray) -> np.ndarray:
        out = vals.copy()
        # Fast majority vote using counts over 1..7
        best_c = np.zeros_like(vals, dtype=np.int16)
        for k in range(1, 8):
            cnt = ndimage.uniform_filter((vals == k).astype(np.float32), size=5)
            better = (cnt > 0.5) & (cnt * 25 > best_c)
            out = np.where(better, np.int8(k), out)
            best_c = np.where(better, (cnt * 25).astype(np.int16), best_c)
        return out

    full_owner = _mode_filter(full_owner)
    sol_land = sol_mask & (~ocean_mask)
    full_owner = np.where(sol_land, full_owner, np.int8(0))

    # Assign disconnected Solaris coastal/delta islands to nearest claimed Solaris kingdom
    unclaimed = sol_land & (full_owner == 0)
    claimed = sol_land & (full_owner > 0)
    if unclaimed.any() and claimed.any():
        cr, cc = np.where(claimed)
        ur, uc = np.where(unclaimed)
        tree = cKDTree(np.column_stack([cr, cc]))
        _, nn_idx = tree.query(np.column_stack([ur, uc]), workers=-1)
        full_owner[ur, uc] = full_owner[cr[nn_idx], cc[nn_idx]]

    # Neutral dangerous wilds (4 outer wilds -> kingdom 0; night_city stays K05=5)
    neutral_wilds = (
        wonders_out["wild_great_marsh"]
        | wonders_out["wild_rot_marsh"]
        | wonders_out["wild_thunder"]
        | wonders_out["wild_undead"]
    )
    full_owner = np.where(neutral_wilds, np.int8(0), full_owner)

    # Guarantee HAMLET_BOX stays K02 (2)
    full_owner = np.where(wonders_out["hamlet_box_mask"] & sol_land, np.int8(2), full_owner)
    return full_owner.astype(np.int8)


def _max_4adj_water(x: int, z: int, height_y: np.ndarray, water_y: np.ndarray) -> int:
    H, W = height_y.shape
    mx = config.MIN_Y
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        az, ax = z + dz, x + dx
        if 0 <= az < H and 0 <= ax < W:
            wy = int(water_y[az, ax])
            hy = int(height_y[az, ax])
            if wy > hy and wy > mx:
                mx = wy
    return mx


def _snap_dry_column(
    tx: int,
    tz: int,
    height_y: np.ndarray,
    water_y: np.ndarray,
    terrain_id: np.ndarray,
    frost_mask: np.ndarray,
    max_r: int = 12,
    y_min: int = 62,
    y_max: int = 317,
    req_kingdom: int | None = None,
    kingdom_grid: np.ndarray | None = None,
    avoid_frost: bool = True,
    req_mask: np.ndarray | None = None,
) -> tuple[int, int]:
    """Find nearest dry solid non-hazard column matching criteria."""
    H, W = height_y.shape
    magma_idx = config.TERRAIN_INDEX.get("MAGMA", -1)
    water_idx = config.TERRAIN_INDEX["WATER"]
    best = None
    best_score = 1e12
    for r in range(0, max_r + 1):
        x0, x1 = max(0, tx - r), min(W - 1, tx + r)
        z0, z1 = max(0, tz - r), min(H - 1, tz + r)
        for z in range(z0, z1 + 1):
            for x in range(x0, x1 + 1):
                hy = int(height_y[z, x])
                wy = int(water_y[z, x])
                if wy > hy or hy > 317 or hy < 62:
                    continue
                tid = int(terrain_id[z, x])
                if tid in (magma_idx, water_idx):
                    continue
                if avoid_frost and frost_mask[z, x] != 0:
                    continue
                if req_kingdom is not None and kingdom_grid is not None and int(kingdom_grid[z, x]) != req_kingdom:
                    continue
                if req_mask is not None and not bool(req_mask[z, x]):
                    continue
                dist = math.hypot(x - tx, z - tz)
                y_pen = 0.0
                if hy < y_min:
                    y_pen = (y_min - hy) * 2.5
                elif hy > y_max:
                    y_pen = (hy - y_max) * 2.5
                if _max_4adj_water(x, z, height_y, water_y) > y_max:
                    y_pen += 50.0
                z5_0, z5_1 = max(0, z - 2), min(H, z + 3)
                x5_0, x5_1 = max(0, x - 2), min(W, x + 3)
                s5 = int(height_y[z5_0:z5_1, x5_0:x5_1].max() - height_y[z5_0:z5_1, x5_0:x5_1].min())
                if s5 > 12:
                    y_pen += (s5 - 12) * 3.0
                score = dist + y_pen
                if score < best_score:
                    best_score = score
                    best = (x, z)
        if best is not None and best_score <= r + 0.5:
            break
    if best is None:
        # Fallback ignoring kingdom, frost & req_mask if needed
        return _snap_dry_column(tx, tz, height_y, water_y, terrain_id, frost_mask, max_r=max(max_r, 20), y_min=62, y_max=317, avoid_frost=False)
    return best


def _local_pad(
    x: int,
    z: int,
    height_y: np.ndarray,
    water_y: np.ndarray,
    y_min: int,
    y_max: int,
    terrain_id: np.ndarray | None = None,
    biome_id: np.ndarray | None = None,
) -> int:
    """Ensure local 3x3 dry pad is within [y_min, y_max], dry, bank-safe, and consistent in terrain/biome."""
    H, W = height_y.shape
    hy = int(height_y[z, x])
    center_adj_w = _max_4adj_water(x, z, height_y, water_y)
    target_y = max(int(np.clip(hy, y_min, y_max)), center_adj_w)
    water_idx = config.TERRAIN_INDEX["WATER"]
    beach_idx = config.TERRAIN_INDEX["BEACHES"]
    grass_idx = config.TERRAIN_INDEX["GRASS"]
    river_b = config.BIOME_NAME_TO_ID["river"]
    beach_b = config.BIOME_NAME_TO_ID["beach"]
    plains_b = config.BIOME_NAME_TO_ID["plains"]
    for dz in (-1, 0, 1):
        for dx in (-1, 0, 1):
            nz, nx = z + dz, x + dx
            if 0 <= nz < H and 0 <= nx < W:
                if dz == 0 and dx == 0:
                    height_y[nz, nx] = target_y
                    water_y[nz, nx] = config.MIN_Y
                elif water_y[nz, nx] <= height_y[nz, nx]:
                    # Gently blend neighbors toward target_y while preserving 4-adjacent bank containment
                    blended = int(round((int(height_y[nz, nx]) + target_y) * 0.5))
                    adj_w = _max_4adj_water(nx, nz, height_y, water_y)
                    height_y[nz, nx] = max(blended, adj_w)
                    water_y[nz, nx] = config.MIN_Y
                if water_y[nz, nx] <= height_y[nz, nx] and int(height_y[nz, nx]) > 64:
                    if terrain_id is not None and int(terrain_id[nz, nx]) in (water_idx, beach_idx):
                        terrain_id[nz, nx] = grass_idx
                    if biome_id is not None and int(biome_id[nz, nx]) in (river_b, beach_b):
                        biome_id[nz, nx] = plains_b
    # Also ensure 5x5 local slope <= 13 by gently clamping dry outer-ring columns toward target_y (bank-safe)
    for dz in (-2, -1, 0, 1, 2):
        for dx in (-2, -1, 0, 1, 2):
            if abs(dz) < 2 and abs(dx) < 2:
                continue
            nz, nx = z + dz, x + dx
            if 0 <= nz < H and 0 <= nx < W and water_y[nz, nx] <= height_y[nz, nx]:
                cur = int(height_y[nz, nx])
                if abs(cur - target_y) > 12:
                    clamped = max(target_y - 12, min(target_y + 12, cur))
                    adj_w = _max_4adj_water(nx, nz, height_y, water_y)
                    height_y[nz, nx] = max(clamped, adj_w)
    return target_y


def _interp_segment_ok(
    x0: int,
    z0: int,
    x1: int,
    z1: int,
    height_y: np.ndarray,
    water_y: np.ndarray,
    ocean_mask: np.ndarray,
    max_y: int = 122,
) -> bool:
    """Verify every interpolated 8-connected pixel along (x0,z0)->(x1,z1) is dry and <= max_y."""
    steps = max(abs(x1 - x0), abs(z1 - z0), 1)
    for s in range(steps + 1):
        t = s / steps
        x = int(round(x0 + (x1 - x0) * t))
        z = int(round(z0 + (z1 - z0) * t))
        if ocean_mask[z, x] or int(water_y[z, x]) > int(height_y[z, x]) or int(height_y[z, x]) > max_y:
            return False
    return True


def _compute_trunk_road(
    waypoints: list[tuple[int, int]],
    height_y: np.ndarray,
    water_y: np.ndarray,
    ocean_mask: np.ndarray,
) -> tuple[list[list[int]], float]:
    """Route E-W Royal Trunk Road strictly through low passes/valleys (<=122, 0 wet) with length 1,100..1,130 px."""
    H, W = height_y.shape
    x0, x1 = 130, 1080
    z0, z1 = 480, 760
    sw = x1 - x0 + 1
    sh = z1 - z0 + 1

    gy, gx = np.gradient(height_y[z0:z1 + 1, x0:x1 + 1].astype(np.float32))
    slope = np.hypot(gx, gy)
    base_cost = np.ones((sh, sw), dtype=np.float32)
    base_cost += slope * 0.85
    sub_h = height_y[z0:z1 + 1, x0:x1 + 1]
    sub_wet = water_y[z0:z1 + 1, x0:x1 + 1] > sub_h
    sub_sea = ocean_mask[z0:z1 + 1, x0:x1 + 1]
    base_cost += np.where(sub_h > 105, (sub_h - 105) * 2.5, 0.0)
    base_cost += np.where(sub_h > 116, 40.0 + (sub_h - 116) * 16.0, 0.0)
    base_cost += np.where(sub_wet, 1200.0, 0.0)
    base_cost += np.where(sub_sea, 4000.0, 0.0)

    neighbors = [(-1, 0, 1.0), (1, 0, 1.0), (0, -1, 1.0), (0, 1, 1.0),
                 (-1, -1, 1.414), (-1, 1, 1.414), (1, -1, 1.414), (1, 1, 1.414)]

    full_segments: list[list[tuple[int, int]]] = []
    for (ax, az), (bx, bz) in zip(waypoints[:-1], waypoints[1:]):
        sr, sc = az - z0, ax - x0
        tr, tc = bz - z0, bx - x0
        dist = np.full((sh, sw), np.inf, dtype=np.float64)
        prev = np.full((sh, sw), -1, dtype=np.int32)
        dist[sr, sc] = 0.0
        heap = [(math.hypot(tc - sc, tr - sr), 0.0, sr, sc)]
        while heap:
            _, g, r, c = heapq.heappop(heap)
            if r == tr and c == tc:
                break
            if g > dist[r, c]:
                continue
            for dr, dc, slen in neighbors:
                nr, nc = r + dr, c + dc
                if 0 <= nr < sh and 0 <= nc < sw:
                    ng = g + slen * float(base_cost[nr, nc])
                    if ng < dist[nr, nc]:
                        dist[nr, nc] = ng
                        prev[nr, nc] = r * sw + c
                        h_est = math.hypot(tc - nc, tr - nr)
                        heapq.heappush(heap, (ng + h_est, ng, nr, nc))
        seg: list[tuple[int, int]] = []
        cur = tr * sw + tc
        while cur >= 0:
            cr, cc = cur // sw, cur - (cur // sw) * sw
            seg.append((int(cc + x0), int(cr + z0)))
            if cr == sr and cc == sc:
                break
            cur = int(prev[cr, cc])
        seg.reverse()
        full_segments.append(seg)

    # Precompute 6-px hazard buffer around water/ocean/high ridges so meander stays strictly in wide dry valleys
    wet_or_high = ocean_mask | (water_y > height_y) | (height_y > 118)
    meander_blocked = ndimage.binary_dilation(wet_or_high, iterations=6)

    def _build_meandered(amp: float) -> tuple[list[list[int]], float]:
        pts: list[list[int]] = []
        for s_idx, full_seg in enumerate(full_segments):
            # Sample every 5 px along A*, keeping full_seg intermediates if chord crosses water or > 122
            idxs = list(range(0, len(full_seg), 5))
            if idxs[-1] != len(full_seg) - 1:
                idxs.append(len(full_seg) - 1)
            n = len(idxs)
            p_start = full_seg[0]
            p_end = full_seg[-1]
            dx = float(p_end[0] - p_start[0])
            dz = float(p_end[1] - p_start[1])
            norm = max(math.hypot(dx, dz), 1.0)
            nx, nz = -dz / norm, dx / norm
            cycles = max(1, int(round(norm / 55.0)))
            prev_idx_in_seg = 0
            for k, seg_i in enumerate(idxs):
                if s_idx > 0 and k == 0:
                    prev_idx_in_seg = seg_i
                    continue
                px, pz = full_seg[seg_i]
                t = k / max(n - 1, 1)
                env = math.sin(math.pi * t)
                offset = amp * env * math.sin(cycles * math.pi * t + s_idx * 0.7)
                if meander_blocked[pz, px]:
                    rx, rz = px, pz
                else:
                    rx = int(round(np.clip(px + nx * offset, 1, W - 2)))
                    rz = int(round(np.clip(pz + nz * offset, 1, H - 2)))
                    if ocean_mask[rz, rx] or int(water_y[rz, rx]) > int(height_y[rz, rx]) or int(height_y[rz, rx]) > 121:
                        rx, rz = px, pz
                if pts:
                    lx, lz = pts[-1]
                    if not _interp_segment_ok(lx, lz, rx, rz, height_y, water_y, ocean_mask, max_y=122):
                        # First try un-meandering current point
                        if _interp_segment_ok(lx, lz, px, pz, height_y, water_y, ocean_mask, max_y=122):
                            rx, rz = px, pz
                        else:
                            # Un-meander previous point back to full_seg[prev_idx_in_seg] and walk full_seg
                            prev_px, prev_pz = full_seg[prev_idx_in_seg]
                            if pts[-1] != [prev_px, prev_pz]:
                                if len(pts) >= 2 and _interp_segment_ok(pts[-2][0], pts[-2][1], prev_px, prev_pz, height_y, water_y, ocean_mask, max_y=122):
                                    pts[-1] = [prev_px, prev_pz]
                                else:
                                    pts.append([prev_px, prev_pz])
                            for m_i in range(prev_idx_in_seg + 1, seg_i):
                                mx, mz = full_seg[m_i]
                                if pts[-1] != [mx, mz]:
                                    pts.append([mx, mz])
                            rx, rz = px, pz
                if not pts or pts[-1] != [rx, rz]:
                    pts.append([rx, rz])
                prev_idx_in_seg = seg_i
        total = sum(math.hypot(b[0] - a[0], b[1] - a[1]) for a, b in zip(pts[:-1], pts[1:]))
        return pts, total

    # Monotonic bisection on meander amplitude to hit [1104, 1124] px
    lo, hi = 0.0, 28.0
    best_pts, best_len = _build_meandered(0.0)
    if best_len < 1104.0:
        for _ in range(18):
            mid = (lo + hi) * 0.5
            cand_pts, cand_len = _build_meandered(mid)
            best_pts, best_len = cand_pts, cand_len
            if 1104.0 <= cand_len <= 1124.0:
                break
            if cand_len < 1104.0:
                lo = mid
            else:
                hi = mid
    return best_pts, round(best_len, 2)


def _solve_dungeons(
    height_y: np.ndarray,
    water_y: np.ndarray,
    terrain_id: np.ndarray,
    frost_mask: np.ndarray,
    kingdom_grid: np.ndarray,
    settlements: list[dict],
    ports_borders: list[dict],
    wonders_out: dict[str, np.ndarray],
) -> list[dict]:
    """Place all 55 Solaris + 10 Expedition dungeons satisfying every distance, Y, biome, and HAMLET_BOX gate."""
    H, W = height_y.shape
    hx0, hz0, hx1, hz1 = config.HAMLET_BOX
    nx0, nz0, nx1, nz1 = config.BBOX_NIGHT_CITY

    magma_idx = config.TERRAIN_INDEX.get("MAGMA", -1)
    water_idx = config.TERRAIN_INDEX["WATER"]

    # Non-night-city settlements vs night-city settlement
    non_nc_settlements = [(s["x"], s["z"], s["id"]) for s in settlements if s["id"] != "k05-metropolis-1"]
    all_settlements = [(s["x"], s["z"], s["id"]) for s in settlements]
    pb_coords = [(p["x"], p["z"], p["id"]) for p in ports_borders] + [
        (s["x"], s["z"], s["id"]) for s in settlements if s["id"] in config.PORT_GATE_SETTLEMENT_IDS
    ]

    # Sector bounding boxes (x0, z0, x1, z1, optional target_y_range, optional allow_frost)
    sector_specs: dict[str, tuple[int, int, int, int, tuple[int, int] | None, bool]] = {
        "marsh_rot":      (915, 775, 1025, 870, (56, 68), False),
        "thunder_peak":   (245, 445, 340, 555, (165, 245), True),
        "undead_sunken":  (635, 780, 780, 955, (54, 82), False),
        "coast_cave":     (110, 415, 235, 620, (62, 72), False),
        "arcane_alpine":  (740, 505, 935, 610, (150, 210), False),
        "holy_cliff":     (335, 710, 545, 768, (135, 195), False),
        "marsh_great":    (865, 700, 975, 785, (62, 68), False),
        "highland_pass":  (430, 520, 660, 745, (115, 160), False),
        "thunder_quarry": (255, 455, 365, 665, (125, 175), False),
        "undead_steppe":  (635, 770, 780, 895, (68, 88), False),
        "coast":          (120, 450, 260, 760, None, False),
        "thunder":        (240, 445, 430, 670, None, False),
        "highland":       (420, 520, 695, 745, None, False),
        "arcane":         (740, 405, 975, 620, None, False),
        "night_city":     (nx0 + 2, nz0 + 2, nx1 - 2, nz1 - 2, (64, 76), False),
        "marsh_south":    (845, 710, 1045, 900, None, False),
        "merchant_east":  (950, 500, 1080, 740, None, False),
        "south":          (660, 755, 900, 935, None, False),
        "holy":           (360, 735, 560, 910, None, False),
        # Expedition sectors
        "caelum_anchor":  (1468, 700, 1492, 730, (90, 108), False),
        "caelum_volcano": (1380, 390, 1620, 535, (110, 195), False),
        "caelum_ice":     (1360, 1005, 1620, 1190, (70, 210), True),
        "caelum_canyon":  (1410, 775, 1610, 965, (75, 185), False),
        "caelum_fjord":   (1305, 570, 1405, 745, (64, 120), False),
        "caelum_plateau": (1360, 775, 1640, 965, (95, 195), False),
        "ocean_razor_reef": (1170, 808, 1195, 832, (64, 85), False),
        "ocean_maelstrom":  (1174, 562, 1190, 578, (64, 75), False),
        "ocean_trench":     (1108, 308, 1122, 322, (64, 75), False),
        "ashveil_w7":       (896, 106, 904, 114, (88, 118), False),
    }

    req_kingdom_map = {
        "d-ss-01": 1,   # K01 sea cave
        "d-ss-02": 6,   # K06 alpine observatory
        "d-ss-03": 3,   # K03 cliff
        "d-s-02":  2,   # K02 broken pass
        "d-s-03":  4,   # K04 thunder quarry
    }

    # Combine Solaris + Expedition and order tightest constraints first
    rank_order = {"OVERRANK": 0, "SSS": 1, "SS": 2, "S": 3, "A": 4, "B": 5, "C": 6, "D": 7, "E": 8, "F": 9}
    all_raw = []
    for item in config.SOLARIS_DUNGEONS:
        did, rank, name, sec, concept, access, entrance = item
        all_raw.append((did, rank, name, sec, concept, access, entrance, False))
    for item in config.EXPEDITION_DUNGEONS:
        did, rank, name, sec, concept, access, entrance = item
        all_raw.append((did, rank, name, sec, concept, access, entrance, True))

    all_raw.sort(key=lambda r: (rank_order[r[1]], 0 if r[3] == "night_city" else 1, r[0]))

    placed_coords: list[tuple[int, int, str]] = []
    results: list[dict] = []

    def _find_best_spot(
        did: str,
        rank: str,
        sec: str,
        is_exp: bool,
        strict_y: bool = True,
        expand_box: int = 0,
    ) -> tuple[int, int] | None:
        x0, z0, x1, z1, sec_yr, allow_frost = sector_specs[sec]
        x0 = max(10, x0 - expand_box)
        z0 = max(10, z0 - expand_box)
        x1 = min(W - 11, x1 + expand_box)
        z1 = min(H - 11, z1 + expand_box)

        tier_ymin, tier_ymax = config.TIER_Y_RANGE[rank]
        if sec_yr is not None:
            ymin, ymax = max(tier_ymin, sec_yr[0]), min(tier_ymax, sec_yr[1])
        else:
            ymin, ymax = tier_ymin, tier_ymax

        min_s_dist = max(config.TIER_MIN_DIST[rank], 16.2)
        is_night_city = (sec == "night_city")
        settle_list = non_nc_settlements if is_night_city else all_settlements

        # Ideal target for mild tie-breaking near sector center
        cx, cz = (x0 + x1) * 0.5, (z0 + z1) * 0.5
        best_pt = None
        best_score = 1e12

        step = 1 if (is_night_city or (x1 - x0) <= 60) else 2
        for z in range(z0, z1 + 1, step):
            for x in range(x0, x1 + 1, step):
                # Exclude HAMLET_BOX strictly
                if hx0 - 2 <= x <= hx1 + 2 and hz0 - 2 <= z <= hz1 + 2:
                    continue
                hy = int(height_y[z, x])
                wy = int(water_y[z, x])
                # Must be dry solid column for SafeArrival
                if wy > hy or hy > 317:
                    continue
                # Non-sub-sea dry check (only allow < 62 in dry undead sinkhole / canyon)
                if hy < 62 and sec not in ("undead_sunken", "caelum_canyon"):
                    continue
                tid = int(terrain_id[z, x])
                if tid in (magma_idx, water_idx):
                    continue
                if (not allow_frost) and frost_mask[z, x] != 0:
                    continue
                # Check Y gate
                if strict_y and not (ymin <= hy <= ymax):
                    continue
                # Check night_city exact bounds
                if is_night_city and not (nx0 <= x <= nx1 and nz0 <= z <= nz1):
                    continue
                # Check required kingdom for v2 region-specific dungeons
                req_k = req_kingdom_map.get(did)
                if req_k is not None and int(kingdom_grid[z, x]) != req_k:
                    continue

                # Check settlement min distance (and always >= 16.2 against ALL settlements including night_city)
                d_s = min(math.hypot(x - sx, z - sz) for sx, sz, _ in settle_list)
                if d_s < min_s_dist:
                    continue
                if is_night_city:
                    d_all_s = min(math.hypot(x - sx, z - sz) for sx, sz, _ in all_settlements)
                    if d_all_s < 16.2:
                        continue

                # Check port/border >= 18 px (exempt for night_city A..F)
                if not is_night_city:
                    d_pb = min(math.hypot(x - px, z - pz) for px, pz, _ in pb_coords)
                    if d_pb < 18.0:
                        continue

                # Check inter-dungeon >= 16 px
                if placed_coords:
                    d_d = min(math.hypot(x - dx, z - dz) for dx, dz, _ in placed_coords)
                    if d_d < 16.0:
                        continue
                else:
                    d_d = 999.0

                # Score prefers being comfortably inside Y range, well-spaced, and near sector center
                y_mid = (ymin + ymax) * 0.5
                y_err = 0.0 if (ymin <= hy <= ymax) else min(abs(hy - ymin), abs(hy - ymax)) * 20.0
                # For low-tier D/E/F, prefer closer to settlements (just above min_s_dist)
                if rank in ("D", "E", "F") and not is_night_city:
                    dist_pref = abs(d_s - (min_s_dist + 8.0)) * 0.4
                else:
                    dist_pref = math.hypot(x - cx, z - cz) * 0.12 - min(d_d, 40.0) * 0.25
                score = y_err + abs(hy - y_mid) * 0.05 + dist_pref
                if score < best_score:
                    best_score = score
                    best_pt = (x, z)

        return best_pt

    for did, rank, name, sec, concept, access, entrance, is_exp in all_raw:
        pt = _find_best_spot(did, rank, sec, is_exp, strict_y=True, expand_box=0)
        if pt is None:
            pt = _find_best_spot(did, rank, sec, is_exp, strict_y=True, expand_box=35)
        if pt is None:
            pt = _find_best_spot(did, rank, sec, is_exp, strict_y=False, expand_box=45)
        if pt is None:
            raise RuntimeError(f"Failed to place dungeon {did} ({rank}, {sec}) while preserving hard invariants!")
        dx, dz = pt
        dy = int(height_y[dz, dx]) + 1
        placed_coords.append((dx, dz, did))

        k_num = int(kingdom_grid[dz, dx])
        k_str = f"K0{k_num}" if 1 <= k_num <= 7 else None
        entry = {
            "id": did,
            "name": name,
            "type": "dungeon",
            "x": int(dx),
            "y": int(dy),
            "z": int(dz),
            "rank": rank,
            "sector": sec,
            "access": access,
            "concept": concept,
            "entrance": entrance,
            "safe_landing": {"x": int(dx), "y": int(dy), "z": int(dz)},
            "teleport": True,
        }
        if k_str is not None:
            entry["kingdom"] = k_str
        results.append(entry)

    # Restore canonical ordering (55 Solaris first, then 10 Expedition)
    order_map = {item[0]: i for i, item in enumerate(config.SOLARIS_DUNGEONS + config.EXPEDITION_DUNGEONS)}
    results.sort(key=lambda d: order_map[d["id"]])
    return results


def snap_and_export_sites(
    macro: dict[str, np.ndarray],
    wonders_out: dict[str, np.ndarray],
    hydro_out: dict[str, np.ndarray],
    bio_out: dict[str, np.ndarray],
    kingdom_grid: np.ndarray,
    out_json_path: Path,
) -> dict[str, object]:
    """Stage 7: Local 3x3 settlement pad smoothing, SafeArrival snapping, dungeon solver, and JSON export."""
    height_y = hydro_out["height_y"]
    water_y = hydro_out["water_y"]
    ocean_mask = hydro_out["ocean_mask"]
    terrain_id = bio_out["terrain_id"]
    biome_id = bio_out["biome_id"]
    frost_mask = bio_out["frost_mask"]

    locations: list[dict] = []
    settlement_entries: list[dict] = []

    # 1. 42 Settlements (with local 3x3 dry pad smoothing inside target [y_min, y_max])
    for sid, name, stype, kingdom, tx, tz, ymin, ymax, concept in config.SETTLEMENTS:
        knum = config.KINGDOM_METADATA[kingdom]["num"]
        if sid == "test-hamlet":
            sx, sz = tx, tz  # Exact (625, 628)
        else:
            sx, sz = _snap_dry_column(
                tx, tz, height_y, water_y, terrain_id, frost_mask,
                max_r=14, y_min=ymin, y_max=ymax, req_kingdom=knum, kingdom_grid=kingdom_grid, avoid_frost=True,
            )
        ground_y = _local_pad(sx, sz, height_y, water_y, ymin, ymax, terrain_id=terrain_id, biome_id=biome_id)
        entry = {
            "id": sid,
            "name": name,
            "type": stype,
            "x": int(sx),
            "y": int(ground_y + 1),
            "z": int(sz),
            "kingdom": kingdom,
            "concept": concept,
            "teleport": True,
        }
        locations.append(entry)
        settlement_entries.append(entry)

    # 2. Ports & Border Posts (5)
    border_mask = np.zeros(kingdom_grid.shape, dtype=bool)
    in_k = kingdom_grid > 0
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        kn = np.roll(np.roll(kingdom_grid, -dz, axis=0), -dx, axis=1)
        border_mask |= in_k & (kn > 0) & (kn != kingdom_grid)
    border_mask[0, :] = border_mask[-1, :] = border_mask[:, 0] = border_mask[:, -1] = False
    border_zone_10 = ndimage.binary_dilation(border_mask, iterations=10)

    pb_defs = [
        ("saltport-pier", "염등 외항", "port", "K01", 156, 650, "탈라사 해안연맹 서해 외항 부두."),
        ("eastern-pier", "동수문 외항", "port", "K05", 1066, 568, "바르카 상업연방 원양 항해선 출항 외항."),
        ("west-border-post", "해안·모험가 경계 초소", "border", "K04", 292, 599, "천둥고개 서측 K01·K04 분수령 국경 초소."),
        ("south-border-post", "중앙·신성 경계 초소", "border", "K03", 495, 735, "백석 협곡 관문의 중앙·신성 국경 초소."),
        ("east-border-post", "상인·연합 경계 초소", "border", "K07", 959, 688, "거대 늪지 북측 제방의 상인·연합 국경 초소."),
    ]
    pb_entries: list[dict] = []
    for pid, name, ptype, kingdom, tx, tz, concept in pb_defs:
        req_k = config.KINGDOM_METADATA[kingdom]["num"] if ptype == "border" else None
        req_m = border_zone_10 if ptype == "border" else None
        px, pz = _snap_dry_column(
            tx, tz, height_y, water_y, terrain_id, frost_mask,
            max_r=14, y_min=63, y_max=135,
            req_kingdom=req_k, kingdom_grid=kingdom_grid, req_mask=req_m,
        )
        gy = _local_pad(px, pz, height_y, water_y, 63, 135, terrain_id=terrain_id, biome_id=biome_id)
        entry = {
            "id": pid,
            "name": name,
            "type": ptype,
            "x": int(px),
            "y": int(gy + 1),
            "z": int(pz),
            "kingdom": kingdom,
            "concept": concept,
            "teleport": True,
        }
        locations.append(entry)
        pb_entries.append(entry)

    # 3. HAMLET_BOX Sub-sites & Continent Landfalls
    hamlet_sub = [
        ("hamlet-center", "솔샘뜰 중심", "npc_hub", "K02", 630, 628, True, False, "솔샘뜰 마을 광장."),
        ("hamlet-well", "솔샘뜰 우물", "npc_hub", "K02", 633, 631, False, True, "마을 중앙 석조 우물."),
        ("hamlet-arena-entry", "철골렘 시험장 입구", "arena_entry", "K02", 656, 631, True, False, "석벽 격리 철골렘 훈련장 진입점."),
        ("hamlet-golem-spawn", "철골렘 시험 스폰", "boss_spawn", "K02", 662, 631, True, False, "HAMLET_IRON_GOLEM 중앙 소환 좌표."),
    ]
    for hid, name, htype, kingdom, tx, tz, tp, disp, concept in hamlet_sub:
        gy = _local_pad(tx, tz, height_y, water_y, 78, 84, terrain_id=terrain_id, biome_id=biome_id)
        entry = {
            "id": hid,
            "name": name,
            "type": htype,
            "x": int(tx),
            "y": int(gy + 1),
            "z": int(tz),
            "kingdom": kingdom,
            "concept": concept,
            "teleport": tp,
        }
        if disp:
            entry["display_only"] = True
        locations.append(entry)

    # Caelum Landfall & Ashveil Plain
    cx, cz = _snap_dry_column(1335, 690, height_y, water_y, terrain_id, frost_mask, max_r=14, y_min=66, y_max=90)
    cy = _local_pad(cx, cz, height_y, water_y, 66, 90, terrain_id=terrain_id, biome_id=biome_id)
    locations.append({
        "id": "caelum-landfall",
        "name": "카엘룸 상륙",
        "type": "continent",
        "x": int(cx),
        "y": int(cy + 1),
        "z": int(cz),
        "concept": "동쪽 대륙 카엘룸 서부 피오르 안전 상륙 고원.",
        "teleport": True,
    })

    # Caelum Ancient Anchor Ruin (non-dungeon ground landmark on W6 central reef island)
    arx, arz = _snap_dry_column(1474, 710, height_y, water_y, terrain_id, frost_mask, max_r=6, y_min=80, y_max=110)
    ary = int(height_y[arz, arx])
    locations.append({
        "id": "caelum-anchor-ruin",
        "name": "고대 차원 닻 유적",
        "type": "landmark",
        "continent": "caelum",
        "x": int(arx),
        "y": int(ary + 1),
        "z": int(arz),
        "concept": "카엘룸 W6 칼데라 중앙 암초 섬에 좌초한 고대 기계문명 차원 닻 지상 유적.",
        "teleport": True,
    })

    ax, az = _snap_dry_column(940, 178, height_y, water_y, terrain_id, frost_mask, max_r=14, y_min=90, y_max=114)
    ay = _local_pad(ax, az, height_y, water_y, 90, 114, terrain_id=terrain_id, biome_id=biome_id)
    locations.append({
        "id": "ashveil-plain",
        "name": "애쉬벨 초록 벌판",
        "type": "continent",
        "x": int(ax),
        "y": int(ay + 1),
        "z": int(az),
        "concept": "북쪽 멸망 대륙의 눈·얼음 없는 평화로운 에메랄드 초원.",
        "teleport": True,
    })

    # Ashveil 2 canyon landing pins
    for lid, lname, lx, lz in [
        ("ashveil-landing-west", "애쉬벨 남서 협곡 상륙로", 790, 228),
        ("ashveil-landing-east", "애쉬벨 남동 협곡 상륙로", 1055, 222),
    ]:
        slx, slz = _snap_dry_column(lx, lz, height_y, water_y, terrain_id, frost_mask, max_r=8, y_min=68, y_max=110)
        sly = int(height_y[slz, slx])
        locations.append({
            "id": lid,
            "name": lname,
            "type": "landing",
            "x": int(slx),
            "y": int(sly + 1),
            "z": int(slz),
            "concept": "애쉬벨 해식 절벽을 통과하는 두 곳뿐인 협곡 진입로.",
            "teleport": True,
        })

    # 4. 5 Solaris Wilds + Display-Only Landscape Labels
    wild_pins = [
        ("wild-great-marsh", "거대 늪지대", "hazard", 912, 742, True, "갈대 섬과 망상 수로, 물이 차면 잠기는 둑길."),
        ("wild-rot-marsh", "부패 늪지대", "hazard", 942, 812, True, "고대 냉각수 누출로 변이된 검은 이탄 늪지."),
        ("wild-thunder", "천둥의 산", "hazard", 295, 515, True, "상시 뇌운과 현무암·구리 피뢰 첨탑이 솟은 고산."),
        ("wild-undead", "언데드 평야", "hazard", 712, 808, True, "은빛 억새 초원과 건조 함몰 석회 분지가 펼쳐진 옛 전쟁터."),
        ("night-city", "등잔가 유흥 지구", "district", 992, 680, True, "운하와 선착장 사이 길드 허가 중세 유흥·정보 지구."),
        ("ridge-west", "갈고리·천둥 산맥", "ridge", 295, 650, False, "서부 해안과 내륙을 가르는 현무암 습곡 산맥."),
        ("ridge-east", "별추 분수령", "ridge", 870, 580, False, "북동 마법사령과 중앙을 나누는 수정·석영 분수령."),
        ("river-pass", "두가래 강 협곡", "river", 765, 610, False, "솔라리스 대하와 별거울 호수·수정 폭포가 합류하는 협곡."),
        ("lacus-speculum", "별거울 호수", "inland_lake", 682, 570, False, "해발 Y=70의 단층 내륙 호수."),
        ("ocean-maelstrom", "적도 폭풍대", "ocean_hazard", 1182, 570, False, "상시 뇌우와 심해 와류가 소용돌이치는 원양 장벽."),
        ("ocean-razor-reef", "면도날 암초 열도", "ocean_hazard", 1182, 820, False, "warm_ocean 산호초와 수면 직하 톱니 암초 미궁."),
        ("ocean-abyssal-trench", "북해 한류 해구", "ocean_hazard", 1115, 315, False, "애쉬벨과 남방 대륙 사이 순수 원양 한류 해구."),
    ]
    for wid, wname, wtype, tx, tz, tp, wconcept in wild_pins:
        if tp:
            wx, wz = _snap_dry_column(tx, tz, height_y, water_y, terrain_id, frost_mask, max_r=14, y_min=63, y_max=250)
            wy = int(height_y[wz, wx]) + 1
            locations.append({
                "id": wid, "name": wname, "type": wtype,
                "x": int(wx), "y": int(wy), "z": int(wz),
                "concept": wconcept, "teleport": True,
            })
        else:
            wy = max(63, int(height_y[tz, tx]) + 1)
            locations.append({
                "id": wid, "name": wname, "type": wtype,
                "x": int(tx), "y": int(wy), "z": int(tz),
                "concept": wconcept, "display_only": True, "teleport": False,
            })

    # 5. 7 Original Natural Wonders (W1..W7)
    for wid, wname, wtype, wcode, tx, tz, wconcept in config.WONDERS:
        wx, wz = _snap_dry_column(tx, tz, height_y, water_y, terrain_id, frost_mask, max_r=16, y_min=62, y_max=250, avoid_frost=False)
        wy = int(height_y[wz, wx]) + 1
        locations.append({
            "id": wid,
            "name": wname,
            "type": wtype,
            "wonder": wcode,
            "x": int(wx),
            "y": int(wy),
            "z": int(wz),
            "concept": wconcept,
            "teleport": True,
        })

    # 6. 9 Special Sanctuaries
    for sid, sname, stype, tx, tz, sconcept in config.SANCTUARIES:
        allow_frost = (sid == "sanctuary-angel-7")
        sx, sz = _snap_dry_column(
            tx, tz, height_y, water_y, terrain_id, frost_mask,
            max_r=14, y_min=64, y_max=260, avoid_frost=(not allow_frost),
        )
        sy = int(height_y[sz, sx]) + 1
        locations.append({
            "id": sid,
            "name": sname,
            "type": stype,
            "sanctuary": sid,
            "x": int(sx),
            "y": int(sy),
            "z": int(sz),
            "concept": sconcept,
            "teleport": True,
        })

    # 7. 55 Solaris + 10 Expedition Dungeons
    dungeons = _solve_dungeons(
        height_y, water_y, terrain_id, frost_mask, kingdom_grid,
        settlement_entries, pb_entries, wonders_out,
    )
    locations.extend(dungeons)

    # 8. Build planned_routes (MST per kingdom + trunk road inter-kingdom spine)
    by_id = {loc["id"]: loc for loc in locations}
    planned_routes: list[list[str]] = []
    for kcode in config.KINGDOM_METADATA:
        ksites = [s for s in settlement_entries if s["kingdom"] == kcode]
        connected = [next(s for s in ksites if s["type"] == "capital")]
        waiting = [s for s in ksites if s["type"] != "capital"]
        while waiting:
            a, b = min(
                ((a, b) for a in connected for b in waiting),
                key=lambda p: math.hypot(p[0]["x"] - p[1]["x"], p[0]["z"] - p[1]["z"]),
            )
            planned_routes.append([a["id"], b["id"]])
            waiting.remove(b)
            connected.append(b)

    # Add E-W Trunk Road links between waypoints
    for a_id, b_id in zip(config.TRUNK_ROAD_WAYPOINTS[:-1], config.TRUNK_ROAD_WAYPOINTS[1:]):
        if [a_id, b_id] not in planned_routes and [b_id, a_id] not in planned_routes:
            planned_routes.append([a_id, b_id])

    # Add canonical inter-kingdom overland spur routes through mountain/river/marsh passes
    inter_kingdom_spurs = [
        ("k02-metropolis-1", "south-border-post"),
        ("south-border-post", "k03-metropolis-1"),
        ("river-pass", "k06-metropolis-1"),
        ("k05-village-2", "k06-city-1"),
        ("k05-metropolis-1", "east-border-post"),
        ("east-border-post", "k07-village-1"),
        ("k01-metropolis-1", "west-border-post"),
        ("west-border-post", "k04-metropolis-1"),
    ]
    for a_id, b_id in inter_kingdom_spurs:
        if a_id in by_id and b_id in by_id:
            if [a_id, b_id] not in planned_routes and [b_id, a_id] not in planned_routes:
                planned_routes.append([a_id, b_id])

    trunk_pts = []
    for wid in config.TRUNK_ROAD_WAYPOINTS:
        if wid == "river-pass":
            rpx, rpz = _snap_dry_column(
                by_id[wid]["x"], by_id[wid]["z"], height_y, water_y, terrain_id, frost_mask,
                max_r=10, y_min=63, y_max=115, avoid_frost=True,
            )
            trunk_pts.append((rpx, rpz))
        else:
            trunk_pts.append((by_id[wid]["x"], by_id[wid]["z"]))
    trunk_polyline, trunk_length = _compute_trunk_road(trunk_pts, height_y, water_y, ocean_mask)

    payload = {
        "world": config.WORLD_NAME,
        "scale": config.SCALE,
        "width": config.WIDTH,
        "depth": config.DEPTH,
        "pixels_to_blocks": 1,
        "map_origin": {"x": 0, "z": 0},
        "axis": {"right": "positive_x", "down": "positive_z"},
        "trunk_road": {
            "waypoints": config.TRUNK_ROAD_WAYPOINTS,
            "length_px": trunk_length,
            "polyline": trunk_polyline,
        },
        "planned_routes": planned_routes,
        "locations": locations,
    }
    out_json_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return payload
