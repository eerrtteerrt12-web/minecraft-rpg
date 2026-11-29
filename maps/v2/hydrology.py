"""Stage 4: Priority-Flood + Monotonic D8 Flow Routing, Highland Lakes, Deltas, and Safe Dry-Column Contract."""

from __future__ import annotations

import heapq
import numpy as np
from scipy import ndimage

from . import config
from .noise import smoothstep


def _dist_segment(xx: np.ndarray, zz: np.ndarray, x0: float, z0: float, x1: float, z1: float) -> np.ndarray:
    vx = x1 - x0
    vz = z1 - z0
    denom = vx * vx + vz * vz + 1e-8
    t = np.clip(((xx - x0) * vx + (zz - z0) * vz) / denom, 0.0, 1.0)
    return np.hypot(xx - (x0 + t * vx), zz - (z0 + t * vz))


def _line_pixels(pts: list[tuple[int, int]]) -> list[tuple[int, int]]:
    """Generate an 8-connected pixel polyline through waypoints."""
    out: list[tuple[int, int]] = []
    for (x0, z0), (x1, z1) in zip(pts[:-1], pts[1:]):
        steps = max(abs(x1 - x0), abs(z1 - z0), 1)
        for s in range(steps + 1):
            t = s / steps
            x = int(round(x0 + (x1 - x0) * t))
            z = int(round(z0 + (z1 - z0) * t))
            if not out or out[-1] != (x, z):
                out.append((x, z))
    return out


def build_hydrology(wonders_out: dict[str, np.ndarray]) -> dict[str, np.ndarray]:
    """Run Priority-Flood, D8 accumulation, riverbed carving, and lake/ocean water assignment."""
    height = wonders_out["height"].copy()
    lake_water_y = wonders_out["lake_water_y"].copy()
    dry_basin_mask = wonders_out["dry_basin_mask"].copy()
    hamlet_box = wonders_out["hamlet_box_mask"]
    w7_mask = wonders_out["w7_mask"]
    w7_lake_mask = wonders_out["w7_lake_mask"]
    w4_mask = wonders_out["w4_mask"]
    w2_mask = wonders_out["w2_mask"]
    w6_mask = wonders_out["w6_mask"]
    w2_wet_mask = wonders_out["w2_wet_mask"]
    w6_wet_mask = wonders_out["w6_wet_mask"]
    lacus_mask = wonders_out["lacus_speculum_mask"]
    wild_undead = wonders_out["wild_undead"]

    H, W = height.shape
    zz, xx = np.mgrid[0:H, 0:W].astype(np.float32)

    # 1. Pre-carve deep continuous valley guides for named river corridors (outside HAMLET_BOX and dry basins)
    river_corridors = [
        # Solaris Grand River: headwaters (290,560) -> (530,622) -> (635,596 north of HAMLET_BOX) -> (765,610) -> (1062,645 Twin-Delta)
        ([(290, 560), (365, 575), (455, 595), (530, 622), (595, 602), (635, 596), (710, 602), (765, 610), (880, 595), (960, 606), (1025, 625), (1062, 645)], 135.0, 61.5, 9.5),
        # Lacus Speculum spillway: (710,574) -> (738,592) -> (765,610)
        ([(710, 574), (738, 592), (765, 610)], 69.0, 66.5, 6.0),
        # Salt-Fjord River (south of k01-metropolis-1 (225,670)): (285,632) -> (248,668) -> (225,679) -> (185,676)
        ([(285, 632), (248, 668), (225, 679), (185, 676)], 115.0, 61.5, 6.5),
        # Pilgrim's White River: (515,745) -> (468,772) -> (445,785) -> (422,850) -> (415,878)
        ([(515, 745), (468, 772), (445, 785), (432, 822), (422, 850), (415, 878)], 110.0, 61.5, 6.0),
        # W2 Tier 3 -> Twin-River Confluence (815, 564) -> (815, 578) -> (795, 594) -> (791, 607)
        ([(815, 564), (815, 578), (795, 594), (791, 607)], 84.0, 68.5, 5.5),
        # Caelum North Jungle River: (1540,440) -> (1465,505) -> (1440,565) -> (1385,588)
        ([(1540, 440), (1485, 495), (1445, 550), (1385, 588)], 130.0, 61.5, 7.0),
        # Caelum W6 Caldera Spillway: (1446,699) -> (1425,697) -> (1385,695) -> (1315,684)
        ([(1446, 699), (1425, 697), (1385, 695), (1350, 690), (1315, 684)], 70.5, 61.5, 6.5),
    ]
    protect = dry_basin_mask | hamlet_box | w4_mask | w7_mask
    for pts, y_start, y_end, width in river_corridors:
        total_len = sum(np.hypot(p1[0] - p0[0], p1[1] - p0[1]) for p0, p1 in zip(pts[:-1], pts[1:]))
        cum = 0.0
        for p0, p1 in zip(pts[:-1], pts[1:]):
            seg_len = max(np.hypot(p1[0] - p0[0], p1[1] - p0[1]), 1e-5)
            d = _dist_segment(xx, zz, p0[0], p0[1], p1[0], p1[1])
            t_seg = np.clip(((xx - p0[0]) * (p1[0] - p0[0]) + (zz - p0[1]) * (p1[1] - p0[1])) / (seg_len * seg_len), 0.0, 1.0)
            frac = (cum + t_seg * seg_len) / total_len
            target_y = y_start + (y_end - y_start) * frac
            w = smoothstep(width, 1.2, d)
            blend = np.clip(w * 0.94, 0.0, 1.0)
            mask = (~protect) & (w > 0.05) & (height > target_y)
            height = np.where(mask, height * (1.0 - blend) + target_y * blend, height)
            cum += seg_len

    # 2. Identify Ocean Mask (connected to map border at height <= SEA_LEVEL, excluding dry basins & closed lakes)
    endorheic_mask = w4_mask | w7_lake_mask | (lake_water_y > config.SEA_LEVEL)
    potential_sea = (height <= config.SEA_LEVEL) & (~dry_basin_mask) & (~endorheic_mask)
    labels, num_lbl = ndimage.label(potential_sea, structure=np.ones((3, 3), dtype=int))
    border_labels = np.unique(np.concatenate([labels[0, :], labels[-1, :], labels[:, 0], labels[:, -1]]))
    border_labels = border_labels[border_labels > 0]
    ocean_mask = np.isin(labels, border_labels)
    # Guarantee every ocean pixel rounds strictly below SEA_LEVEL (<= 61 < 62)
    height = np.where(ocean_mask, np.minimum(height, float(config.SEA_LEVEL - 1)), height)
    # Keep inland depressions not connected to ocean at >= 62.5 if not lakes/dry basins so they aren't orphan puddles
    inland_low = potential_sea & (~ocean_mask)
    height = np.where(inland_low, 63.2, height)

    # 3. Priority-Flood on Land Columns (excluding ocean, dry basins, Ashveil, W4)
    # Using flat arrays for fast execution in Python 3.13
    blocked = ocean_mask | dry_basin_mask | w4_mask | (zz < 340)  # Ashveil Z<=265 isolated from D8 ocean rivers
    # Also prevent rivers cutting into HAMLET_BOX (605..670, 605..655)
    blocked_for_carve = dry_basin_mask | hamlet_box | w4_mask | (zz < 340)

    h_flat = height.ravel().astype(np.float64)
    ocean_flat = ocean_mask.ravel()
    blocked_flat = blocked.ravel()

    visited = np.zeros(H * W, dtype=bool)
    visited[ocean_flat] = True
    visited[blocked_flat] = True

    flood_h = h_flat.copy()
    parent = np.full(H * W, -1, dtype=np.int32)
    pop_order: list[int] = []
    heap: list[tuple[float, int]] = []

    # Seed Priority-Flood with coastal land neighbors of ocean_mask
    coastal = (~ocean_mask) & (~blocked) & ndimage.binary_dilation(ocean_mask, structure=np.ones((3, 3), dtype=bool))
    c_rows, c_cols = np.where(coastal)

    neighbors_8 = [(-1, 0), (1, 0), (0, -1), (0, 1), (-1, -1), (-1, 1), (1, -1), (1, 1)]
    for r, c in zip(c_rows.tolist(), c_cols.tolist()):
        idx = r * W + c
        # Find lowest adjacent ocean cell as parent
        best_p = -1
        for dr, dc in neighbors_8:
            nr, nc = r + dr, c + dc
            if 0 <= nr < H and 0 <= nc < W and ocean_mask[nr, nc]:
                best_p = nr * W + nc
                break
        visited[idx] = True
        parent[idx] = best_p
        fh = max(float(h_flat[idx]), float(config.SEA_LEVEL) + 0.05)
        flood_h[idx] = fh
        heapq.heappush(heap, (fh, idx))

    # Run Priority-Flood heap over all non-blocked land cells
    heappop = heapq.heappop
    heappush = heapq.heappush
    while heap:
        fh, u = heappop(heap)
        pop_order.append(u)
        ur = u // W
        uc = u - ur * W
        for dr, dc in neighbors_8:
            nr = ur + dr
            nc = uc + dc
            if 0 <= nr < H and 0 <= nc < W:
                v = nr * W + nc
                if not visited[v]:
                    visited[v] = True
                    parent[v] = u
                    # Monotonic tie-break ensures strict drainage gradient
                    vh = max(float(h_flat[v]), fh + 1e-4)
                    flood_h[v] = vh
                    heappush(heap, (vh, v))

    # Compute flow accumulation in reverse pop order
    flow_acc = np.ones(H * W, dtype=np.int32)
    for u in reversed(pop_order):
        p = int(parent[u])
        if p >= 0:
            flow_acc[p] += flow_acc[u]

    # Compute monotonic river_water_y in forward pop order!
    # Every non-ocean river cell is >= SEA_LEVEL + 1 (63) so only ocean_true has water_y == 62.
    # Bound river mouths <= SEA_LEVEL + 4 (66 <= 68) and upstream D8 steps <= +4 (<= 8).
    river_water_y_flat = np.full(H * W, config.SEA_LEVEL, dtype=np.int32)
    for u in pop_order:
        p = int(parent[u])
        if p >= 0 and not ocean_flat[p]:
            pw = int(river_water_y_flat[p])
            uw = max(pw, min(int(np.floor(flood_h[u])), pw + 4))
        else:
            uw = min(max(config.SEA_LEVEL + 1, int(np.floor(flood_h[u]))), config.SEA_LEVEL + 4)
        river_water_y_flat[u] = uw

    # 4. Trace Named Rivers & Major Tributaries to Ocean
    core_river = np.zeros(H * W, dtype=bool)
    named_seeds = [
        (290, 560),   # Solaris Grand River headwaters
        (415, 585),   # Solaris mid-west tributary
        (710, 574),   # Lacus Speculum outlet
        (285, 632),   # Salt-Fjord River headwaters
        (515, 745),   # Pilgrim's White River headwaters
        (1540, 440),  # Caelum N Jungle River
        (1425, 697),  # W6 Caldera spillway
    ]
    blocked_carve_flat = (blocked_for_carve | wild_undead).ravel()
    # Exclude Night City canals, Great/Rot Marshes, W2, W6, and Lacus Speculum from random tributary seeding/traversal
    # so high-W random streams never collide with W=63..64 marshes/canals or fixed-tier lakes.
    trib_zone_guard = ndimage.binary_dilation(
        wonders_out["night_city_mask"] | wonders_out["wild_great_marsh"] | wonders_out["wild_rot_marsh"],
        structure=np.ones((3, 3), dtype=bool),
    )
    trib_exclude_flat = (
        blocked_for_carve | wild_undead | trib_zone_guard | w2_mask | w6_mask | lacus_mask
    ).ravel()
    for sx, sz in named_seeds:
        u = sz * W + sx
        steps = 0
        while 0 <= u < H * W and not ocean_flat[u] and steps < 20000:
            if not blocked_carve_flat[u]:
                core_river[u] = True
            u = int(parent[u])
            steps += 1

    # Also trace significant natural tributaries (flow_acc >= 2600) outside excluded zones
    # Only commit a tributary if it cleanly reaches ocean_flat or an existing core_river (never leave dead-end stubs!)
    high_flow_indices = np.where((flow_acc >= 2600) & (~ocean_flat) & (~blocked_flat) & (~trib_exclude_flat))[0]
    for u0 in high_flow_indices.tolist():
        u = int(u0)
        path_buf: list[int] = []
        steps = 0
        reached_sink = False
        while 0 <= u < H * W and steps < 20000:
            if ocean_flat[u] or core_river[u]:
                reached_sink = True
                break
            if trib_exclude_flat[u]:
                break
            path_buf.append(u)
            u = int(parent[u])
            steps += 1
        if reached_sink and path_buf:
            for pu in path_buf:
                core_river[pu] = True

    river_2d = core_river.reshape(H, W)
    river_water_2d = river_water_y_flat.reshape(H, W).astype(np.int16)

    # Cap outflow stems all the way to ocean_flat (no 300-step cutoff!)
    def _cap_stem_to_ocean(sx: int, sz: int, cap_wy: int) -> None:
        u = sz * W + sx
        steps = 0
        while 0 <= u < H * W and not ocean_flat[u] and steps < 20000:
            r, c = u // W, u - (u // W) * W
            if river_water_2d[r, c] > cap_wy:
                river_water_2d[r, c] = cap_wy
            if river_water_2d[r, c] < config.SEA_LEVEL + 1:
                river_water_2d[r, c] = config.SEA_LEVEL + 1
            u = int(parent[u])
            steps += 1

    _cap_stem_to_ocean(710, 574, 70)
    _cap_stem_to_ocean(1425, 697, 72)

    # Re-enforce forward monotonicity after caps
    for u in pop_order:
        if core_river[u]:
            p = int(parent[u])
            if p >= 0 and not ocean_flat[p]:
                pr, pc = p // W, p - (p // W) * W
                ur, uc = u // W, u - (u // W) * W
                if river_water_2d[ur, uc] < river_water_2d[pr, pc]:
                    river_water_2d[ur, uc] = river_water_2d[pr, pc]

    # Link Lacus Speculum wet pool -> (710, 574) -> (738, 592) -> (765, 610) monotonically (70 -> 68)
    if lacus_mask.any():
        ls_r, ls_c = np.where(lacus_mask)
        best_i = int(np.argmin((ls_r - 574) ** 2 + (ls_c - 710) ** 2))
        ls_pts = [(int(ls_c[best_i]), int(ls_r[best_i])), (710, 574), (738, 592), (765, 610)]
        ls_line = _line_pixels(ls_pts)
        for idx_l, (px, pz) in enumerate(ls_line):
            if ocean_mask[pz, px]:
                break
            frac = idx_l / max(len(ls_line) - 1, 1)
            wy = 70 if frac < 0.35 else (69 if frac < 0.75 else 68)
            if river_2d[pz, px]:
                wy = min(wy, int(river_water_2d[pz, px]))
            river_2d[pz, px] = True
            river_water_2d[pz, px] = max(config.SEA_LEVEL + 1, wy)

    # Link W2 Tier 3 (815, 570) -> (815, 578) -> (795, 594) -> (791, 607) monotonically (86 -> 70)
    w2_out_line = _line_pixels([(815, 570), (815, 578), (795, 594), (791, 607)])
    for idx_w, (px, pz) in enumerate(w2_out_line):
        if ocean_mask[pz, px]:
            break
        frac = idx_w / max(len(w2_out_line) - 1, 1)
        wy = max(70, int(round(86.0 - 16.0 * frac)))
        if river_2d[pz, px]:
            wy = min(wy, int(river_water_2d[pz, px]))
        river_2d[pz, px] = True
        river_water_2d[pz, px] = max(config.SEA_LEVEL + 1, wy)

    # Link W6 Caldera wet pool directly to (1425, 697) at wy=72
    if w6_wet_mask.any():
        w6_r, w6_c = np.where(w6_wet_mask)
        best_i = int(np.argmin((w6_r - 698) ** 2 + (w6_c - 1442) ** 2))
        for px, pz in _line_pixels([(int(w6_c[best_i]), int(w6_r[best_i])), (1442, 698), (1425, 697)]):
            if not ocean_mask[pz, px]:
                wy = min(int(river_water_2d[pz, px]), 72) if river_2d[pz, px] else 72
                river_2d[pz, px] = True
                river_water_2d[pz, px] = max(config.SEA_LEVEL + 1, wy)

    # 5. Explicit SE Distributary Branch of Solaris Grand River (두가래 합류점 -> 거대/부패 늪지대 -> 동남 삼각주 ocean)
    dist_pts = [(765, 610), (812, 642), (855, 678), (900, 720), (945, 762), (985, 795), (1038, 812), (1068, 812)]
    dist_line = _line_pixels(dist_pts)
    start_wy = max(config.SEA_LEVEL + 1, min(int(river_water_2d[610, 765]), 68))
    # Find entry indices for Great Marsh (px >= 865, pz >= 700) and Rot Marsh (px >= 915, pz >= 775)
    gm_enter_idx = next((i for i, (px, pz) in enumerate(dist_line) if px >= 862), len(dist_line) // 3)
    rm_enter_idx = next((i for i, (px, pz) in enumerate(dist_line) if px >= 915 and pz >= 770), (len(dist_line) * 2) // 3)
    prev_wy = start_wy
    for idx_d, (px, pz) in enumerate(dist_line):
        if ocean_mask[pz, px]:
            break
        if idx_d >= rm_enter_idx:
            wy = 63
        elif idx_d >= gm_enter_idx:
            wy = 64
        else:
            frac = idx_d / max(gm_enter_idx, 1)
            wy = max(64, int(round(start_wy - (start_wy - 64) * frac)))
        wy = min(wy, prev_wy)
        river_2d[pz, px] = True
        river_water_2d[pz, px] = wy
        prev_wy = wy

    # Explicit Night City canal east outflow connecting (1020, 693) into Twin-Delta ocean at wy=63
    for px, pz in _line_pixels([(1020, 693), (1065, 693)]):
        if ocean_mask[pz, px]:
            break
        river_2d[pz, px] = True
        river_water_2d[pz, px] = config.SEA_LEVEL + 1

    # Explicit W2 3-Tier Stepped Cascade Spillway connecting Tier1(132)->Tier2(108)->Tier3(86) with max step <= 3
    w2_steps = {
        529: 129, 530: 126, 531: 123, 532: 120, 533: 117, 534: 114, 535: 111, 536: 108,
        550: 105, 551: 102, 552: 99, 553: 96, 554: 93, 555: 90, 556: 88, 557: 86,
    }
    for px, pz in _line_pixels([(815, 522), (815, 570)]):
        if pz <= 528:
            wy = 132
        elif pz in w2_steps:
            wy = w2_steps[pz]
        elif pz <= 549:
            wy = 108
        else:
            wy = 86
        river_2d[pz, px] = True
        river_water_2d[pz, px] = wy

    # Ensure river_2d never exceeds marsh equilibrium level inside Great Marsh (64) or Rot Marsh (63)
    gm_region = wonders_out["wild_great_marsh"]
    rm_region = wonders_out["wild_rot_marsh"]
    river_water_2d = np.where(river_2d & gm_region, np.minimum(river_water_2d, np.int16(64)), river_water_2d)
    river_water_2d = np.where(river_2d & rm_region, np.minimum(river_water_2d, np.int16(63)), river_water_2d)

    # 6. Carve riverbeds strictly below river_water_2d so ZERO dry gaps exist!
    flow_2d = flow_acc.reshape(H, W)
    depth_2d = np.clip(1 + np.floor(np.log1p(flow_2d) * 0.25), 1, 3).astype(np.int16)
    river_bed_y = river_water_2d - depth_2d
    height = np.where(river_2d, np.minimum(height, river_bed_y.astype(np.float32)), height)

    # Combine all water bodies into final water_y (dry = MIN_Y = -64, NEVER < -64!)
    water_y = np.full((H, W), config.MIN_Y, dtype=np.int16)
    water_y = np.where(ocean_mask, np.int16(config.SEA_LEVEL), water_y)

    # Lakes & Marshes & Canals
    valid_lake = (lake_water_y > config.MIN_Y) & (~dry_basin_mask)
    # Ensure lake bed height < lake_water_y
    height = np.where(valid_lake, np.minimum(height, (lake_water_y - 1).astype(np.float32)), height)
    water_y = np.where(valid_lake, lake_water_y, water_y)

    # Rivers keep monotonic river_water_2d except inside explicitly connected highland lakes (W2, W6, W7, W4, Lacus Speculum)
    is_hl_lake = lacus_mask | w2_wet_mask | w6_wet_mask | w7_lake_mask | (w4_mask & (lake_water_y > config.MIN_Y))
    water_y = np.where(river_2d & (~is_hl_lake), river_water_2d, water_y)
    water_y = np.where(lacus_mask, np.int16(70), water_y)
    # Guarantee every river/lake pixel is strictly flooded (height_y <= water_y - 1)
    height = np.where(river_2d, np.minimum(height, (water_y - 1).astype(np.float32)), height)

    # 7a. Prune tiny isolated non-river inland puddles (< 4 px, e.g. 1-px marsh artifacts)
    inland_cand = (water_y > height) & (water_y > config.SEA_LEVEL)
    p_lbl, p_n = ndimage.label(inland_cand, structure=np.ones((3, 3), dtype=int))
    if p_n > 0:
        p_cnt = np.bincount(p_lbl.ravel())
        tiny_ids = np.where((p_cnt > 0) & (p_cnt < 4))[0]
        tiny_ids = tiny_ids[tiny_ids > 0]
        if tiny_ids.size > 0:
            tiny_mask = np.isin(p_lbl, tiny_ids) & (~river_2d) & (~is_hl_lake)
            height = np.where(tiny_mask, np.maximum(height, water_y.astype(np.float32) + 0.5), height)
            water_y = np.where(tiny_mask, np.int16(config.MIN_Y), water_y)
            river_2d &= ~tiny_mask

    # 7b. Unified ocean-seeded Dijkstra monotonicity & step-limit pass over inland water
    # Guarantees zero mouth > 66, zero > 8 block cliff steps, and zero BFS uphill reversals.
    fixed_water = is_hl_lake | wonders_out["night_city_canal_mask"] | (valid_lake & (gm_region | rm_region))
    wet_inland_now = (water_y > height) & (water_y > config.SEA_LEVEL)
    dijk_vis = ocean_mask.copy()
    dijk_heap: list[tuple[int, int, int, int]] = []
    # Seed from ocean pixels adjacent to wet_inland_now
    ocean_edge = ocean_mask & ndimage.binary_dilation(wet_inland_now, structure=np.ones((3, 3), dtype=bool))
    oe_r, oe_c = np.where(ocean_edge)
    for r, c in zip(oe_r.tolist(), oe_c.tolist()):
        heapq.heappush(dijk_heap, (config.SEA_LEVEL, 0, r, c))
    while dijk_heap:
        wu, hop, ur, uc = heapq.heappop(dijk_heap)
        for dr, dc in neighbors_8:
            nr, nc = ur + dr, uc + dc
            if 0 <= nr < H and 0 <= nc < W and not dijk_vis[nr, nc] and wet_inland_now[nr, nc]:
                dijk_vis[nr, nc] = True
                cur_w = int(water_y[nr, nc])
                if fixed_water[nr, nc]:
                    nw = cur_w
                else:
                    max_step = 3 if w2_mask[nr, nc] else 2
                    if wu == config.SEA_LEVEL:
                        # Mouth cell: clamp to [63, 66]
                        nw = min(max(config.SEA_LEVEL + 1, cur_w), config.SEA_LEVEL + 4)
                    else:
                        nw = max(wu, min(cur_w, wu + max_step))
                    water_y[nr, nc] = np.int16(nw)
                heapq.heappush(dijk_heap, (nw, hop + 1, nr, nc))

    # Re-ensure flooded beds after Dijkstra adjustments
    height = np.where(wet_inland_now, np.minimum(height, (water_y - 1).astype(np.float32)), height)

    # Clamp height_y to int16 [-64..319]
    height_y = np.clip(np.rint(height), config.MIN_Y, config.MAX_Y).astype(np.int16)

    # Final dry-column safety enforcement: if water_y <= height_y, set water_y = -64
    wet_mask = water_y > height_y
    water_y = np.where(wet_mask, water_y, np.int16(config.MIN_Y))

    # 7c. 4-neighbor water bank containment pass (T1-F5-05: zero H_dry < W_water leaks)
    # Protect only actual low dry-basin floors (height_y <= 65), never high canyon rims
    inland_wet = wet_mask & (water_y > config.SEA_LEVEL)
    max_adj_w = np.full((H, W), config.MIN_Y, dtype=np.int16)
    inland_w_only = np.where(inland_wet, water_y, np.int16(config.MIN_Y))
    for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        shifted = np.roll(np.roll(inland_w_only, -dz, axis=0), -dx, axis=1)
        if dz == -1:
            shifted[-1, :] = config.MIN_Y
        elif dz == 1:
            shifted[0, :] = config.MIN_Y
        if dx == -1:
            shifted[:, -1] = config.MIN_Y
        elif dx == 1:
            shifted[:, 0] = config.MIN_Y
        max_adj_w = np.maximum(max_adj_w, shifted)
    low_dry_floor = dry_basin_mask & (height_y <= 65)
    dry_leak_fix = (~wet_mask) & (max_adj_w > config.MIN_Y) & (height_y < max_adj_w) & (~low_dry_floor)
    height_y = np.where(dry_leak_fix, max_adj_w, height_y)
    # Re-enforce dry sentinel after bank lift
    wet_mask = water_y > height_y
    water_y = np.where(wet_mask, water_y, np.int16(config.MIN_Y))

    # Re-compute exact ocean_true after final height/water assignment (border-connected sea)
    sea_cand = (water_y == config.SEA_LEVEL) & (height_y < config.SEA_LEVEL)
    sea_lbl, _ = ndimage.label(sea_cand, structure=np.ones((3, 3), dtype=int))
    b_lbl = np.unique(np.concatenate([sea_lbl[0, :], sea_lbl[-1, :], sea_lbl[:, 0], sea_lbl[:, -1]]))
    b_lbl = b_lbl[b_lbl > 0]
    ocean_true = np.isin(sea_lbl, b_lbl)

    return {
        "height_y": height_y,
        "water_y": water_y,
        "ocean_mask": ocean_true,
        "river_mask": river_2d & (~ocean_true),
        "flow_acc": flow_2d,
        "parent": parent.reshape(H, W),
        "wet_mask": wet_mask,
    }
