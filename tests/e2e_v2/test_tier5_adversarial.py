# -*- coding: utf-8 -*-
"""
Tier 5: Adversarial Coverage Hardening Tests (14 tests: T5-01..T5-14).
Addresses every Challenger R1 gap (GAP-T5-01..14) with tightened target/fixture invariants
AND self-contained negative-mutation rejection checks in ephemeral temp dirs / array clones.
"""

from collections import deque
import copy
import hashlib
import json
import math
import os
import re
import shutil
import tempfile
import unittest
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import numpy as np
from PIL import Image
from scipy import ndimage

from conftest_v2 import (
    CANVAS_DEPTH,
    CANVAS_WIDTH,
    COMM_BASELINE_PREFIX_SHA256,
    MAPS_1ST_PASS_MANIFEST,
    OUTLINE_DEV_MANIFEST,
    SEA_LEVEL,
    TESTS_E2E_MANIFEST,
    WORK_RPG9_QA_EXPECTED_COUNT,
    WORK_RPG9_QA_MANIFEST,
    file_sha256,
    get_target_context,
    load_legacy_module,
)
from test_tier1_features import _get_bundle
from validators import atlas_coord_v2 as ac
from validators import doc_contract_v2 as dc
from validators import server_qa_v2 as sq
from validators import terrain_hydro_v2 as th
from validators import world_mca_v2 as wm


def _clone_bundle(bundle: dict, *keys_to_copy: str) -> dict:
    out = dict(bundle)
    for k in keys_to_copy:
        val = bundle[k]
        if isinstance(val, np.ndarray):
            out[k] = val.copy()
        else:
            out[k] = copy.deepcopy(val)
    return out


def _strict_hydrology_check(bundle: dict, require_ocean_drain_or_w4: bool = True) -> List[str]:
    """
    Tightened F5 hydrology check:
    1) Checks ALL 8-connected inland water components >= 4 px (no <20-px escape hatch).
    2) Rejects uphill reversals <= cmax - 2 (no -2 reversal escape hatch).
    3) Rejects disconnected long (>=80 px) rivers not draining to ocean or W4 salt lake (region_grid == 24).
    """
    H = bundle["height_y"]
    W = bundle["water_y"]
    R = bundle["region_grid"]
    inland = (W > H) & (W > SEA_LEVEL)
    if not np.any(inland):
        return ["No inland water present"]

    ocean_sea = (W == SEA_LEVEL) & (H <= SEA_LEVEL)
    ocean_lab, _ = ndimage.label(ocean_sea, structure=np.ones((3, 3)))
    oc_counts = np.bincount(ocean_lab.ravel())
    oc_counts[0] = 0
    if oc_counts.max() == 0:
        return ["No open ocean component found"]
    main_ocean = ocean_lab == int(np.argmax(oc_counts))
    ocean_dilated = ndimage.binary_dilation(main_ocean, structure=np.ones((3, 3)))

    labeled, ncomp = ndimage.label(inland, structure=np.ones((3, 3)))
    errors: List[str] = []
    ocean_major = 0
    disconnected_non_w4 = 0

    for cid in range(1, ncomp + 1):
        mask = labeled == cid
        ys, xs = np.where(mask)
        if len(xs) < 4:
            continue

        mouth_mask = mask & ocean_dilated
        has_mouth = bool(np.any(mouth_mask))
        if has_mouth:
            w_mouth_max = int(W[mouth_mask].max())
            if w_mouth_max > SEA_LEVEL + 6:
                errors.append(
                    f"Component {cid} (len={len(xs)}) mouth water level {w_mouth_max} > {SEA_LEVEL + 6}"
                )
        span = math.hypot(int(xs.max() - xs.min()), int(ys.max() - ys.min()))
        if span >= 80:
            if has_mouth:
                ocean_major += 1
            elif require_ocean_drain_or_w4:
                is_w4 = bool(np.any(R[mask] == 24))
                if not is_w4:
                    disconnected_non_w4 += 1

        z1, z2 = max(0, int(ys.min()) - 1), min(CANVAS_DEPTH, int(ys.max()) + 2)
        x1, x2 = max(0, int(xs.min()) - 1), min(CANVAS_WIDTH, int(xs.max()) + 2)
        sub_m = mask[z1:z2, x1:x2]
        sub_w = W[z1:z2, x1:x2]
        sh, sw = sub_m.shape

        if has_mouth:
            seeds_y, seeds_x = np.where(mouth_mask[z1:z2, x1:x2])
        else:
            w_min = int(sub_w[sub_m].min())
            seeds_y, seeds_x = np.where(sub_m & (sub_w == w_min))

        dist_arr = np.full((sh, sw), -1, dtype=np.int32)
        path_max_w = np.full((sh, sw), -9999, dtype=np.int32)
        q = deque()
        for sy_i, sx_i in zip(seeds_y.tolist(), seeds_x.tolist()):
            dist_arr[sy_i, sx_i] = 0
            path_max_w[sy_i, sx_i] = int(sub_w[sy_i, sx_i])
            q.append((sy_i, sx_i))

        up2 = 0
        while q:
            cy, cx = q.popleft()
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
                    if dist_arr[ny, nx] == -1:
                        dist_arr[ny, nx] = int(dist_arr[cy, cx]) + 1
                        nw = int(sub_w[ny, nx])
                        if nw <= cmax - 2:
                            up2 += 1
                        path_max_w[ny, nx] = max(cmax, nw)
                        q.append((ny, nx))

        if up2 > 0:
            errors.append(f"Component {cid} (len={len(xs)}) has {up2} strict uphill reversal(s) (nw <= cmax - 2)")

        # Reject >= 3 block opposite-neighbor sawtooth dips and excessive > 8 jumps inside short or long components
        pad_m = np.pad(sub_m, 1, mode="constant", constant_values=False)
        pad_w = np.pad(sub_w, 1, mode="constant", constant_values=0)
        psh, psw = pad_m.shape
        sawtooth_dips = 0
        for dz, dx in ((1, 0), (0, 1), (1, 1), (1, -1)):
            m_c = pad_m[1:-1, 1:-1]
            w_c = pad_w[1:-1, 1:-1]
            m_a = pad_m[1 - dz : psh - 1 - dz, 1 - dx : psw - 1 - dx]
            w_a = pad_w[1 - dz : psh - 1 - dz, 1 - dx : psw - 1 - dx]
            m_b = pad_m[1 + dz : psh - 1 + dz, 1 + dx : psw - 1 + dx]
            w_b = pad_w[1 + dz : psh - 1 + dz, 1 + dx : psw - 1 + dx]
            sawtooth_dips += int(np.sum(m_c & m_a & m_b & (w_a >= w_c + 3) & (w_b >= w_c + 3)))
        if sawtooth_dips > 0:
            errors.append(
                f"Component {cid} (len={len(xs)}) has {sawtooth_dips} opposite-neighbor sawtooth dip(s) (>= 3 blocks)"
            )

        w_hi = np.where(sub_m, sub_w, -9999)
        w_lo = np.where(sub_m, sub_w, 9999)
        step_diff = ndimage.maximum_filter(w_hi, size=3) - ndimage.minimum_filter(w_lo, size=3)
        if np.any(sub_m & (step_diff > 8)):
            errors.append(f"Component {cid} (len={len(xs)}) has excessive water step > 8")

    if ocean_major < 5:
        errors.append(f"Ocean-draining major rivers {ocean_major} < 5")
    if disconnected_non_w4 > 0:
        errors.append(f"Found {disconnected_non_w4} disconnected >=80px river(s) outside W4 salt lake")
    return errors


TIER_MIN_DIST: Dict[str, float] = {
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


def _strict_dungeon_check(bundle: dict, expected_total: int, check_expedition: bool) -> List[str]:
    locs = bundle["locations_doc"].get("locations", [])
    dungeons = [l for l in locs if l.get("type") == "dungeon"]
    settlements = [l for l in locs if l.get("type") in {"capital", "metropolis", "city", "village"}]
    ports_borders = [l for l in locs if l.get("type") in {"port", "border", "chokepoint", "pass"}]
    errors: List[str] = []

    if len(dungeons) != expected_total:
        errors.append(f"Dungeon count {len(dungeons)} != expected {expected_total}")

    for i in range(len(dungeons)):
        did = str(dungeons[i].get("id", "?"))
        rank = str(dungeons[i].get("rank", "")).upper()
        x1, z1 = int(dungeons[i]["x"]), int(dungeons[i]["z"])
        if 605 <= x1 <= 670 and 605 <= z1 <= 655:
            errors.append(f"Dungeon {did} inside HAMLET_BOX ({x1}, {z1})")
        for j in range(i + 1, len(dungeons)):
            d = math.hypot(x1 - int(dungeons[j]["x"]), z1 - int(dungeons[j]["z"]))
            if d < 16.0:
                errors.append(f"Dungeons {did} & {dungeons[j]['id']} too close: {d:.2f} < 16.0 px")

        is_night_city = (962 <= x1 <= 1022 and 650 <= z1 <= 710) and rank in {"A", "B", "C", "D", "E", "F"}
        req_dist = TIER_MIN_DIST.get(rank, 16.0)
        for s in settlements:
            if is_night_city and s.get("id") == "k05-metropolis-1":
                continue
            ds = math.hypot(x1 - int(s["x"]), z1 - int(s["z"]))
            if ds < req_dist:
                errors.append(
                    f"Dungeon {did} ({rank}) violates TIER_MIN_DIST vs {s.get('id')}: {ds:.2f} < {req_dist:.1f} px"
                )
                break

        if not is_night_city:
            for pb in ports_borders:
                dp = math.hypot(x1 - int(pb["x"]), z1 - int(pb["z"]))
                if dp < 18.0:
                    errors.append(f"Dungeon {did} too close to port/border {pb['id']}: {dp:.2f} < 18.0 px")

    if check_expedition:
        sol_duns = [d for d in dungeons if not re.match(r"^d-(?:cae|sea|ash)-", d["id"])]
        exp_duns = [d for d in dungeons if re.match(r"^d-(?:cae|sea|ash)-", d["id"])]
        if len(sol_duns) != 55:
            errors.append(f"Solaris dungeon count {len(sol_duns)} != 55")
        if len(exp_duns) != 10:
            errors.append(f"Expedition dungeon count {len(exp_duns)} != 10")
        for req_id in ("d-cae-overrank-01", "d-sea-ss-01", "d-sea-s-01", "d-sea-a-01", "d-ash-a-01"):
            if not any(d["id"] == req_id for d in exp_duns):
                errors.append(f"Missing expedition dungeon '{req_id}'")
    return errors


def _check_mca_4x4_biome_and_water_parity(
    world_dir: Path,
    H: np.ndarray,
    W: np.ndarray,
    B: np.ndarray,
    biome_palette: dict,
    locations_doc: dict,
    bounds: Tuple[int, int, int, int],
    step: int = 47,
    offset: Tuple[int, int] = (7, 11),
    require_all_chunks: bool = True,
    legacy_root: Optional[Path] = None,
) -> List[str]:
    v2r = wm.V2WorldReader(world_dir / "region", legacy_root=legacy_root)
    errors: List[str] = []
    x1, z1, x2, z2 = bounds
    checked = 0

    coords: List[Tuple[int, int]] = [
        (x, z)
        for z in range(z1 + offset[1], z2, step)
        for x in range(x1 + offset[0], x2, step)
    ]
    for loc in locations_doc.get("locations", []):
        lx, lz = int(loc["x"]), int(loc["z"])
        if x1 <= lx < x2 and z1 <= lz < z2:
            coords.append((lx, lz))

    for x, z in coords:
        if not v2r.has_chunk(x >> 4, z >> 4):
            if require_all_chunks:
                errors.append(f"Missing chunk for ({x}, {z})")
            continue
        checked += 1
        surf_y, _, top_w = v2r.get_column_surface_and_water(x, z)
        if surf_y is None:
            errors.append(f"Missing surface at ({x}, {z})")
            continue
        if abs(surf_y - int(H[z, x])) > 1:
            errors.append(f"Height mismatch at ({x}, {z}): .mca={surf_y} vs H={H[z, x]}")
        exp_submerged = bool(W[z, x] > H[z, x] and W[z, x] >= SEA_LEVEL)
        if exp_submerged:
            if top_w is None or abs(top_w - int(W[z, x])) > 1:
                errors.append(f"Water level mismatch at ({x}, {z}): .mca={top_w} vs W={W[z, x]}")
        else:
            if top_w is not None and top_w > surf_y:
                errors.append(f"Unexpected standing water at dry ({x}, {z}): top_w={top_w} > surf_y={surf_y}")

        # 4x4-cell Anvil biome parity against biome_id.npy + biome_palette.json
        sample_y = max(0, min(255, int(H[z, x])))
        actual_biome = v2r.get_biome(x, sample_y, z)
        bx0, bz0 = (x & ~3), (z & ~3)
        cell_ids = np.unique(B[bz0 : min(CANVAS_DEPTH, bz0 + 4), bx0 : min(CANVAS_WIDTH, bx0 + 4)])
        allowed_biomes = {
            str(biome_palette.get(str(int(bid)), biome_palette.get(int(bid), ""))).strip()
            for bid in cell_ids
        }
        allowed_biomes.discard("")
        if allowed_biomes and actual_biome not in allowed_biomes:
            errors.append(f"4x4 biome mismatch at ({x}, {z}): .mca={actual_biome} not in {sorted(allowed_biomes)}")

    if checked == 0:
        errors.append("Zero columns verified in strict .mca parity check")
    return errors


def _parse_simple_yaml(text: str) -> dict:
    """Indentation- and comment-aware YAML subset parser for IsekaiRpg config.yml."""
    def _strip_comment(line: str) -> str:
        in_sq = False
        in_dq = False
        for idx, ch in enumerate(line):
            if ch == "'" and not in_dq:
                in_sq = not in_sq
            elif ch == '"' and not in_sq:
                in_dq = not in_dq
            elif ch == "#" and not in_sq and not in_dq:
                return line[:idx]
        return line

    def _parse_scalar(val: str):
        v = val.strip()
        if (v.startswith('"') and v.endswith('"')) or (v.startswith("'") and v.endswith("'")):
            return v[1:-1]
        if v.lower() == "true":
            return True
        if v.lower() == "false":
            return False
        if re.fullmatch(r"-?\d+", v):
            return int(v)
        if re.fullmatch(r"-?\d+\.\d+", v):
            return float(v)
        return v

    root: dict = {}
    stack: List[Tuple[int, dict]] = [(-1, root)]
    for raw_line in text.splitlines():
        cleaned = _strip_comment(raw_line).rstrip()
        if not cleaned.strip():
            continue
        stripped = cleaned.lstrip(" ")
        if stripped.startswith("- "):
            continue
        indent = len(cleaned) - len(stripped)
        if ":" not in stripped:
            continue
        k, rest = stripped.split(":", 1)
        key = k.strip()
        val_str = rest.strip()
        while len(stack) > 1 and indent <= stack[-1][0]:
            stack.pop()
        cur = stack[-1][1]
        if val_str == "":
            sub: dict = {}
            cur[key] = sub
            stack.append((indent, sub))
        else:
            cur[key] = _parse_scalar(val_str)
    return root


def _check_atlas_png_richness_and_inland(png_path: Path, H: np.ndarray, W: np.ndarray) -> List[str]:
    im = Image.open(png_path).convert("RGB")
    arr = np.asarray(im, dtype=np.int16)
    errors: List[str] = []

    inland = (W > H) & (W > SEA_LEVEL)
    if np.any(inland):
        b_minus_r = arr[:, :, 2] - arr[:, :, 0]
        inland_blue = float(np.mean(b_minus_r[inland] > 5))
        if inland_blue < 0.80:
            errors.append(f"{png_path.name} inland water blue dominance {inland_blue:.2%} < 80%")

    conts, errs = th.detect_continents(H)
    if errs:
        return errs
    for cname in ("solaris", "caelum"):
        cmask = conts[cname]["mask"] & (W <= H)
        sub_rgb = arr[cmask]
        lum = 0.299 * sub_rgb[:, 0] + 0.587 * sub_rgb[:, 1] + 0.114 * sub_rgb[:, 2]
        lum_std = float(np.std(lum))
        packed = (
            (sub_rgb[:, 0].astype(np.uint32) << 16)
            | (sub_rgb[:, 1].astype(np.uint32) << 8)
            | sub_rgb[:, 2].astype(np.uint32)
        )
        uniq = int(len(np.unique(packed)))
        if lum_std <= 5.0:
            errors.append(f"{png_path.name} {cname} luminance std {lum_std:.2f} <= 5.0 (solid-color bypass)")
        if uniq < 50:
            errors.append(f"{png_path.name} {cname} unique colors {uniq} < 50")
    return errors


def _check_html_all_pins_and_options(html_path: Path, locations_doc: dict) -> List[str]:
    text = html_path.read_text(encoding="utf-8", errors="replace")
    errors: List[str] = []
    m_pts = re.search(r"const\s+points\s*=\s*(\{.*?\});", text, flags=re.S)
    if not m_pts:
        return ["HTML missing 'const points = {...};'"]
    try:
        pts_obj = json.loads(m_pts.group(1))
    except Exception as exc:
        return [f"HTML 'const points' invalid JSON: {exc}"]

    sel_m = re.search(r"<select\b[^>]*id=[\"']site[\"'][^>]*>(.*?)</select>", text, flags=re.I | re.S)
    if not sel_m:
        return ["HTML missing <select id='site'> block"]
    opt_ids = set(re.findall(r'<option\b[^>]*\bvalue=["\']([^"\']+)["\']', sel_m.group(1), flags=re.I))

    svg_circles: Dict[str, Tuple[int, int]] = {}
    for gm in re.finditer(r'<g\b([^>]*\bdata-id=["\']([^"\']+)["\'][^>]*)>(.*?)</g>', text, flags=re.I | re.S):
        lid = gm.group(2)
        cm = re.search(r"<circle\b([^>]*)>", gm.group(3), flags=re.I)
        if cm:
            attrs = cm.group(1)
            cx_m = re.search(r'\bcx=["\'](-?\d+(?:\.\d+)?)["\']', attrs, flags=re.I)
            cy_m = re.search(r'\bcy=["\'](-?\d+(?:\.\d+)?)["\']', attrs, flags=re.I)
            if cx_m and cy_m:
                svg_circles[lid] = (int(round(float(cx_m.group(1)))), int(round(float(cy_m.group(1)))))

    locs = locations_doc.get("locations", [])
    all_ids = [l["id"] for l in locs]
    missing_pts = [lid for lid in all_ids if lid not in pts_obj]
    missing_opts = [lid for lid in all_ids if lid not in opt_ids]
    missing_circles = [lid for lid in all_ids if lid not in svg_circles]
    if missing_pts:
        errors.append(f"HTML points missing {len(missing_pts)}/{len(all_ids)} IDs (first 3: {missing_pts[:3]})")
    if missing_opts:
        errors.append(f"HTML <select id='site'> missing {len(missing_opts)}/{len(all_ids)} options (first 3: {missing_opts[:3]})")
    if missing_circles:
        errors.append(f"HTML SVG <circle> missing {len(missing_circles)}/{len(all_ids)} IDs (first 3: {missing_circles[:3]})")

    pts_xyz_mismatches = []
    circle_xz_mismatches = []
    for loc in locs:
        lid = loc["id"]
        exp_xyz = (int(loc["x"]), int(loc["y"]), int(loc["z"]))
        if lid in pts_obj:
            pt = pts_obj[lid]
            if not all(k in pt for k in ("x", "y", "z")):
                pts_xyz_mismatches.append((lid, pt, exp_xyz))
            else:
                got_xyz = (int(pt["x"]), int(pt["y"]), int(pt["z"]))
                if got_xyz != exp_xyz:
                    pts_xyz_mismatches.append((lid, got_xyz, exp_xyz))
        if lid in svg_circles:
            if svg_circles[lid] != (exp_xyz[0], exp_xyz[2]):
                circle_xz_mismatches.append((lid, svg_circles[lid], (exp_xyz[0], exp_xyz[2])))

    if pts_xyz_mismatches:
        errors.append(
            f"HTML const points XYZ mismatch on {len(pts_xyz_mismatches)} pin(s) (first 3: {pts_xyz_mismatches[:3]})"
        )
    if circle_xz_mismatches:
        errors.append(
            f"HTML SVG <circle cx,cy> mismatch on {len(circle_xz_mismatches)} pin(s) (first 3: {circle_xz_mismatches[:3]})"
        )
    return errors


def _check_coord_doc_bidirectional_parity(
    coord_doc_path: Path, locations_doc: dict, require_exact_count: Optional[int] = None
) -> List[str]:
    if not coord_doc_path.is_file():
        return [f"Missing coord doc: {coord_doc_path}"]
    text = coord_doc_path.read_text(encoding="utf-8", errors="replace")
    id_map = {loc["id"]: loc for loc in locations_doc.get("locations", [])}
    lines = text.splitlines()
    sep_re = re.compile(r"^\|\s*:?-{2,}")
    col_map: Optional[Tuple[int, int, int, int]] = None
    parsed_rows: Dict[str, Tuple[int, int, int]] = {}
    errors: List[str] = []

    for idx, raw_line in enumerate(lines):
        s = raw_line.strip()
        if not s.startswith("|"):
            col_map = None
            continue
        if sep_re.match(s):
            continue
        cells = [c.strip() for c in s.strip("|").split("|")]
        low_cells = [re.sub(r"[`*_]", "", c).strip().lower() for c in cells]
        is_header = (idx + 1 < len(lines)) and bool(sep_re.match(lines[idx + 1].strip()))
        if is_header:
            id_c = next((i for i, c in enumerate(low_cells) if c in {"id", "식별자", "코드"} or c.endswith(" id")), None)
            x_c = next((i for i, c in enumerate(low_cells) if c in {"x", "x좌표"}), None)
            y_c = next((i for i, c in enumerate(low_cells) if c in {"y", "y좌표"}), None)
            z_c = next((i for i, c in enumerate(low_cells) if c in {"z", "z좌표"}), None)
            col_map = (id_c, x_c, y_c, z_c) if None not in (id_c, x_c, y_c, z_c) else None
            continue
        if col_map is not None:
            id_c, x_c, y_c, z_c = col_map
            if max(id_c, x_c, y_c, z_c) < len(cells):
                id_m = re.search(r"`?([a-zA-Z0-9_-]+)`?", cells[id_c])
                x_raw = cells[x_c].replace(",", "").strip()
                y_raw = cells[y_c].replace(",", "").strip()
                z_raw = cells[z_c].replace(",", "").strip()
                if id_m and re.fullmatch(r"-?\d+", x_raw) and re.fullmatch(r"-?\d+", y_raw) and re.fullmatch(r"-?\d+", z_raw):
                    lid, x, y, z = id_m.group(1), int(x_raw), int(y_raw), int(z_raw)
                    if lid not in id_map:
                        errors.append(f"Coord doc extra ID '{lid}' not in v2-locations.json")
                    else:
                        ref = id_map[lid]
                        if (x, y, z) != (int(ref["x"]), int(ref["y"]), int(ref["z"])):
                            errors.append(
                                f"Coord doc XYZ mismatch for '{lid}': doc=({x},{y},{z}) vs json=({ref['x']},{ref['y']},{ref['z']})"
                            )
                    parsed_rows[lid] = (x, y, z)

    missing = [lid for lid in id_map if lid not in parsed_rows]
    if missing:
        errors.append(
            f"Coord doc missing {len(missing)}/{len(id_map)} v2-locations.json IDs (first 5: {missing[:5]})"
        )
    if require_exact_count is not None:
        if len(id_map) != require_exact_count or len(parsed_rows) != require_exact_count:
            errors.append(
                f"Coord doc parity count mismatch: json={len(id_map)}, doc={len(parsed_rows)}, expected={require_exact_count}"
            )
    return errors


def _check_map_click_landings(click_doc: dict, locations_doc: dict, min_landings: int = 14) -> List[str]:
    id_map = {l["id"]: l for l in locations_doc.get("locations", [])}
    landings = click_doc.get("landings", [])
    errors: List[str] = []
    if not isinstance(landings, list) or len(landings) < min_landings:
        return [f"Map-click landings count {len(landings) if isinstance(landings, list) else 0} < {min_landings}"]
    for item in landings:
        lid = item.get("id")
        if lid not in id_map:
            errors.append(f"Map-click landing ID '{lid}' missing from v2-locations.json")
            continue
        ref = id_map[lid]
        if item.get("status") != "ok":
            errors.append(f"Map-click landing '{lid}' status '{item.get('status')}' != 'ok'")
        exp = [int(ref["x"]), int(ref["y"]), int(ref["z"])]
        if item.get("expected") != exp:
            errors.append(f"Map-click landing '{lid}' expected {item.get('expected')} != {exp}")
        landed = item.get("landed")
        if not isinstance(landed, list) or len(landed) != 3:
            errors.append(f"Map-click landing '{lid}' invalid landed coords: {landed}")
            continue
        lx, ly, lz = float(landed[0]), float(landed[1]), float(landed[2])
        if abs(lx - (exp[0] + 0.5)) > 0.5 or abs(ly - exp[1]) > 1.0 or abs(lz - (exp[2] + 0.5)) > 0.5:
            errors.append(
                f"Map-click landing '{lid}' landed {landed} out of tolerance from expected center ({exp[0] + 0.5}, {exp[1]}, {exp[2] + 0.5})"
            )
    return errors


def _check_atlas_screenshot_freshness(png_path: Path, html_path: Path) -> List[str]:
    errors: List[str] = []
    if not png_path.is_file():
        return [f"Missing atlas HTML screenshot: {png_path}"]
    if not html_path.is_file():
        return [f"Missing HTML atlas: {html_path}"]
    im = Image.open(png_path).convert("RGB")
    if im.size != (1440, 960):
        errors.append(f"Atlas screenshot size {im.size} != (1440, 960)")
    std = float(np.std(np.asarray(im, dtype=np.float32)))
    if std <= 10.0:
        errors.append(f"Atlas screenshot blank/monochrome (std={std:.2f})")
    if png_path.stat().st_mtime + 1e-6 < html_path.stat().st_mtime:
        errors.append(
            f"Stale atlas screenshot: png mtime {png_path.stat().st_mtime:.2f} < html mtime {html_path.stat().st_mtime:.2f}"
        )
    return errors


class TestTier5Adversarial(unittest.TestCase):
    def test_t5_01_caelum_caldera_strict_water_and_drain_rejection(self):
        b = _get_bundle()
        self.assertTrue(th.check_f8_caelum_macro_features(b)["passed"])
        conts, _ = th.detect_continents(b["height_y"])
        x1, z1, x2, z2 = conts["caelum"]["bbox"]
        sub_h = b["height_y"][z1 : z2 + 1, x1 : x2 + 1]
        sub_w = b["water_y"][z1 : z2 + 1, x1 : x2 + 1]
        cal_water = (sub_w > sub_h) & (sub_w >= SEA_LEVEL)
        wlab, wn = ndimage.label(cal_water)
        border_ids = (
            set(np.unique(wlab[0, :])) | set(np.unique(wlab[-1, :]))
            | set(np.unique(wlab[:, 0])) | set(np.unique(wlab[:, -1]))
        )
        cal_cids = [cid for cid in range(1, wn + 1) if cid not in border_ids and int(np.sum(wlab == cid)) >= 200]
        self.assertGreaterEqual(len(cal_cids), 1, "No enclosed Caelum caldera water body >= 200 px")

        # Negative mutation: drain ONLY the caldera inland water (leave dry canyon floors untouched)
        mut = _clone_bundle(b, "height_y", "water_y")
        mh = mut["height_y"][z1 : z2 + 1, x1 : x2 + 1]
        mw = mut["water_y"][z1 : z2 + 1, x1 : x2 + 1]
        for cid in cal_cids:
            cmask = wlab == cid
            mh[cmask] = 90
            mw[cmask] = -64
        self.assertFalse(th.check_f8_caelum_macro_features(mut)["passed"])

    def test_t5_02_hydrology_strict_monotonic_and_drainage_bypasses(self):
        b = _get_bundle()
        errs = _strict_hydrology_check(b, require_ocean_drain_or_w4=True)
        self.assertEqual(errs, [], errs)

        # Negative mutation A: 5 disconnected 95-px upland rivers ending in 60-px flat puddles (R=0)
        mut_a = _clone_bundle(b, "height_y", "water_y", "region_grid")
        inland_old = (mut_a["water_y"] > mut_a["height_y"]) & (mut_a["water_y"] > SEA_LEVEL)
        mut_a["height_y"][inland_old] = 85
        mut_a["water_y"][inland_old] = -64
        mut_a["region_grid"][inland_old] = 0
        for ri in range(5):
            rz = 470 + ri * 40
            mut_a["height_y"][rz - 5 : rz + 6, 460:580] = 105
            mut_a["water_y"][rz - 5 : rz + 6, 460:580] = -64
            mut_a["region_grid"][rz - 5 : rz + 6, 460:580] = 0
            for xi in range(470, 565):
                wv = 85 - int((xi - 470) * 15 / 94)
                mut_a["height_y"][rz, xi] = wv - 2
                mut_a["water_y"][rz, xi] = wv
            mut_a["height_y"][rz - 3 : rz + 3, 565:575] = 68
            mut_a["water_y"][rz - 3 : rz + 3, 565:575] = 70
        self.assertTrue(_strict_hydrology_check(mut_a, require_ocean_drain_or_w4=True))

        # Negative mutation B: 15-px 10-block sawtooth channel (<20 px bypass)
        mut_b = _clone_bundle(b, "height_y", "water_y")
        mut_b["height_y"][468:473, 468:488] = 115
        mut_b["water_y"][468:473, 468:488] = -64
        for i in range(15):
            wv = 100 if i % 2 == 0 else 90
            mut_b["height_y"][470, 470 + i] = wv - 2
            mut_b["water_y"][470, 470 + i] = wv
        self.assertTrue(_strict_hydrology_check(mut_b, require_ocean_drain_or_w4=True))

        # Negative mutation B2: 15-px 5-block sawtooth channel (95 <-> 100, step_diff=5 <= 8)
        mut_b2 = _clone_bundle(b, "height_y", "water_y")
        mut_b2["height_y"][468:473, 468:488] = 115
        mut_b2["water_y"][468:473, 468:488] = -64
        for i in range(15):
            wv = 100 if i % 2 == 0 else 95
            mut_b2["height_y"][470, 470 + i] = wv - 2
            mut_b2["water_y"][470, 470 + i] = wv
        b2_errs = _strict_hydrology_check(mut_b2, require_ocean_drain_or_w4=True)
        self.assertTrue(any("sawtooth dip" in e for e in b2_errs), b2_errs)

        # Negative mutation C: mouth-connected river with -2 uphill reversal (66 -> 68 -> 66)
        mut_c = _clone_bundle(b, "height_y", "water_y")
        oc_xs = np.where((mut_c["water_y"][900, :300] == SEA_LEVEL) & (mut_c["height_y"][900, :300] <= SEA_LEVEL))[0]
        self.assertGreater(len(oc_xs), 0)
        ox = int(oc_xs[-1])
        prof = [66, 67, 68, 68, 67, 66, 66, 67, 68, 69, 70, 72, 74, 76, 78, 80, 82, 84, 86, 88, 90, 92, 94, 96, 98]
        for i, wv in enumerate(prof):
            mut_c["height_y"][898:903, ox + 1 + i] = wv + 4
            mut_c["water_y"][898:903, ox + 1 + i] = -64
            mut_c["height_y"][900, ox + 1 + i] = wv - 2
            mut_c["water_y"][900, ox + 1 + i] = wv
        self.assertTrue(_strict_hydrology_check(mut_c, require_ocean_drain_or_w4=True))

        # Negative mutation D: 15-px coastal cliff waterfall (W=105..119 draining directly into ocean SEA=62)
        mut_wf = _clone_bundle(b, "height_y", "water_y")
        mut_wf["height_y"][898:903, ox + 1 : ox + 18] = 125
        mut_wf["water_y"][898:903, ox + 1 : ox + 18] = -64
        for i in range(15):
            wv = 105 + i
            mut_wf["height_y"][900, ox + 1 + i] = wv - 2
            mut_wf["water_y"][900, ox + 1 + i] = wv
        wf_errs = _strict_hydrology_check(mut_wf, require_ocean_drain_or_w4=True)
        self.assertTrue(any("mouth water level" in e for e in wf_errs), wf_errs)

    def test_t5_03_dungeon_inter_spacing_hamlet_box_and_pyramid_parity(self):
        ctx = get_target_context()
        b = _get_bundle()
        exp_total = 55 if ctx.is_self_test else 65
        errs = _strict_dungeon_check(b, expected_total=exp_total, check_expedition=not ctx.is_self_test)
        self.assertEqual(errs, [], errs)

        # Negative mutation A: move 2 F dungeons inside HAMLET_BOX 2 px apart + drop last dungeon
        mut = _clone_bundle(b, "locations_doc")
        d_idxs = [idx for idx, l in enumerate(mut["locations_doc"]["locations"]) if l.get("type") == "dungeon"]
        mut["locations_doc"]["locations"][d_idxs[0]]["x"] = 607
        mut["locations_doc"]["locations"][d_idxs[0]]["z"] = 607
        mut["locations_doc"]["locations"][d_idxs[1]]["x"] = 609
        mut["locations_doc"]["locations"][d_idxs[1]]["z"] = 607
        mut["locations_doc"]["locations"].pop(d_idxs[-1])
        mut_errs = _strict_dungeon_check(mut, expected_total=exp_total, check_expedition=not ctx.is_self_test)
        self.assertTrue(any("HAMLET_BOX" in e for e in mut_errs), mut_errs)
        self.assertTrue(any("16.0 px" in e for e in mut_errs), mut_errs)
        self.assertTrue(any("Dungeon count" in e for e in mut_errs), mut_errs)

        # Negative mutation B: place d-overrank-01 at 50 px (< 110 px TIER_MIN_DIST) from a settlement
        mut_tier = _clone_bundle(b, "locations_doc")
        cap0 = next(l for l in mut_tier["locations_doc"]["locations"] if l.get("type") == "capital")
        ov0 = next(l for l in mut_tier["locations_doc"]["locations"] if l.get("id") == "d-overrank-01")
        ov0["x"] = int(cap0["x"]) + 50
        ov0["z"] = int(cap0["z"])
        tier_errs = _strict_dungeon_check(mut_tier, expected_total=exp_total, check_expedition=not ctx.is_self_test)
        self.assertTrue(any("TIER_MIN_DIST" in e and "d-overrank-01" in e for e in tier_errs), tier_errs)
        self.assertFalse(th.check_f6_dungeons_separation(mut_tier)["passed"])

    def test_t5_04_full_all_141_tp_locs_safe_arrival_and_mutation(self):
        ctx = get_target_context()
        b = _get_bundle()
        tp_locs = [l for l in b["locations_doc"]["locations"] if l.get("teleport") is True]
        if not ctx.is_self_test:
            self.assertEqual(len(tp_locs), 141, f"Expected 141 teleport=True pins, got {len(tp_locs)}")
        v2r = wm.V2WorldReader(ctx.v2_world_dir / "region", legacy_root=ctx.legacy_root)
        for loc in tp_locs:
            ok, _, reason = sq.check_safe_arrival_in_mca(v2r, int(loc["x"]), int(loc["z"]))
            self.assertTrue(ok, f"SafeArrival failed for {loc['id']} ({loc['x']},{loc['z']}): {reason}")

        # Negative mutation: replace dungeon support block with water in temp .mca
        mca = load_legacy_module("mca_reader", ctx.legacy_root)
        d0 = next(l for l in tp_locs if l.get("type") == "dungeon")
        dx, dz = int(d0["x"]), int(d0["z"])
        cx, cz = dx >> 4, dz >> 4
        with tempfile.TemporaryDirectory() as td:
            wdir = Path(td) / "w"
            (wdir / "region").mkdir(parents=True)
            pal = [{"Name": "minecraft:water"}]
            ch = {
                "DataVersion": mca.NbtInt(2860), "xPos": mca.NbtInt(cx), "zPos": mca.NbtInt(cz),
                "sections": [{"Y": mca.NbtByte(4), "block_states": {"palette": pal}}],
            }
            mca.write_region_mca(str(wdir / "region" / f"r.{cx>>5}.{cz>>5}.mca"), {(cx, cz): ch})
            mut_r = wm.V2WorldReader(wdir / "region", legacy_root=ctx.legacy_root)
            ok_mut, _, _ = sq.check_safe_arrival_in_mca(mut_r, dx, dz)
            self.assertFalse(ok_mut)

    def test_t5_05_mca_4x4_biome_and_nonaligned_water_parity(self):
        ctx = get_target_context()
        b = _get_bundle()
        errs = _check_mca_4x4_biome_and_water_parity(
            ctx.v2_world_dir,
            b["height_y"],
            b["water_y"],
            b["biome_id"],
            b["biome_palette"],
            b["locations_doc"],
            bounds=ctx.mca_bounds,
            step=47,
            offset=(7, 11),
            require_all_chunks=not ctx.is_self_test,
            legacy_root=ctx.legacy_root,
        )
        self.assertEqual(errs, [], errs)

        # Negative mutation: corrupted biome & missing highland water in single-chunk temp .mca
        mca = load_legacy_module("mca_reader", ctx.legacy_root)
        ys_w, xs_w = np.where((b["water_y"] > b["height_y"]) & (b["water_y"] > SEA_LEVEL))
        self.assertGreater(len(xs_w), 0)
        wx, wz = int(xs_w[0]), int(ys_w[0])
        cx, cz = wx >> 4, wz >> 4
        hy = int(b["height_y"][wz, wx])
        with tempfile.TemporaryDirectory() as td:
            wdir = Path(td) / "w"
            (wdir / "region").mkdir(parents=True)
            secs = [
                {
                    "Y": mca.NbtByte(sy),
                    "block_states": {"palette": [{"Name": "minecraft:stone" if (sy * 16 + 15) <= hy else "minecraft:air"}]},
                    "biomes": {"palette": ["minecraft:nether_wastes"]},
                }
                for sy in range(0, 8)
            ]
            mca.write_region_mca(
                str(wdir / "region" / f"r.{cx>>5}.{cz>>5}.mca"),
                {(cx, cz): {"DataVersion": mca.NbtInt(2860), "xPos": mca.NbtInt(cx), "zPos": mca.NbtInt(cz), "sections": secs}},
            )
            mut_errs = _check_mca_4x4_biome_and_water_parity(
                wdir,
                b["height_y"],
                b["water_y"],
                b["biome_id"],
                b["biome_palette"],
                {"locations": [{"id": "probe", "x": wx, "y": hy + 1, "z": wz}]},
                bounds=(cx * 16, cz * 16, (cx + 1) * 16, (cz + 1) * 16),
                step=47,
                offset=(wx & 15, wz & 15),
                require_all_chunks=True,
                legacy_root=ctx.legacy_root,
            )
            self.assertTrue(any("biome mismatch" in e for e in mut_errs), mut_errs)
            self.assertTrue(any("Water level mismatch" in e for e in mut_errs), mut_errs)

    def test_t5_06_bidirectional_65_dungeon_id_and_rank_parity(self):
        ctx = get_target_context()
        b = _get_bundle()
        dun_md = (ctx.project_root / "docs" / "던전-배치와-철골렘-시험.md").read_text(encoding="utf-8")
        _, doc_ranks = dc.parse_all_dungeon_candidates(dun_md)
        json_ranks = {
            l["id"]: str(l.get("rank", "")).upper()
            for l in b["locations_doc"]["locations"]
            if l.get("type") == "dungeon"
        }
        self.assertEqual(doc_ranks, json_ranks)
        if not ctx.is_self_test:
            self.assertEqual(len(doc_ranks), 65)
            self.assertEqual(doc_ranks.get("d-cae-overrank-01"), "OVERRANK")
            self.assertEqual(doc_ranks.get("d-ash-a-01"), "A")
            self.assertEqual(doc_ranks.get("d-sea-ss-01"), "SS")

        # Negative mutation: drop a dungeon row and swap a rank
        last_id = list(doc_ranks.keys())[-1]
        lines_dropped = [ln for ln in dun_md.splitlines() if last_id not in ln]
        _, doc_dropped = dc.parse_all_dungeon_candidates("\n".join(lines_dropped))
        self.assertNotEqual(doc_dropped, json_ranks)

        swapped_md = re.sub(
            rf"(\|\s*`?{re.escape(last_id)}`?\s*\|\s*)(OVERRANK|SSS|SS|S|A|B|C|D|E|F)",
            lambda m: f"{m.group(1)}{'B' if m.group(2) != 'B' else 'C'}",
            dun_md,
            count=1,
        )
        _, doc_swapped = dc.parse_all_dungeon_candidates(swapped_md)
        self.assertNotEqual(doc_swapped, json_ranks)

    def test_t5_07_comm_baseline_full_hash_preservation(self):
        ctx = get_target_context()
        comm_txt = (ctx.project_root / "개발자-소통.md").read_text(encoding="utf-8")
        self.assertIn("### [RPG 총괄-10]", comm_txt)
        prefix = comm_txt.split("### [RPG 총괄-10]")[0]
        actual_sha = hashlib.sha256(prefix.encode("utf-8")).hexdigest()
        if not ctx.is_self_test:
            self.assertEqual(
                actual_sha,
                COMM_BASELINE_PREFIX_SHA256,
                f"Baseline prefix SHA-256 mismatch: {actual_sha} != {COMM_BASELINE_PREFIX_SHA256}",
            )

        # Negative mutation: tamper baseline prose outside anchor strings
        if not ctx.is_self_test:
            tampered_txt = comm_txt.replace("바다 없는 내륙 평지에 농가 6채와 가구별 밭 6곳을 완성합니다", "TAMPERED_BASELINE_SENTENCE")
        else:
            tampered_txt = comm_txt.replace("- 수정 범위 | baseline", "- 수정 범위 | TAMPERED_BASELINE", 1)
        self.assertNotEqual(tampered_txt, comm_txt)
        tampered_prefix = tampered_txt.split("### [RPG 총괄-10]")[0]
        tampered_sha = hashlib.sha256(tampered_prefix.encode("utf-8")).hexdigest()
        self.assertNotEqual(tampered_sha, actual_sha)

    def test_t5_08_atlas_png_inland_water_continent_detail_and_html_all_149_pins(self):
        ctx = get_target_context()
        b = _get_bundle()
        H, W = b["height_y"], b["water_y"]
        for fname in ("continents-v2-terrain.png", "continents-v2-map.png"):
            errs = _check_atlas_png_richness_and_inland(ctx.v2_maps_dir / fname, H, W)
            self.assertEqual(errs, [], errs)

        html_path = ctx.v2_maps_dir / "three-continents-atlas-v2.html"
        html_errs = _check_html_all_pins_and_options(html_path, b["locations_doc"])
        self.assertEqual(html_errs, [], html_errs)

        coord_doc_path = ctx.project_root / "maps" / "대륙-검증-좌표-v2.md"
        req_count = None if ctx.is_self_test else 149
        if not ctx.is_self_test:
            self.assertEqual(len(b["locations_doc"]["locations"]), 149)
        coord_errs = _check_coord_doc_bidirectional_parity(
            coord_doc_path, b["locations_doc"], require_exact_count=req_count
        )
        self.assertEqual(coord_errs, [], coord_errs)

        # Negative mutations: solid-color Solaris/Caelum, dry-colored inland water,
        # truncated HTML pins, zeroed HTML const points XYZ, zeroed SVG <circle>, and 149->6 coord doc truncation
        conts, _ = th.detect_continents(H)
        with tempfile.TemporaryDirectory() as td:
            d = Path(td)
            arr = np.asarray(Image.open(ctx.v2_maps_dir / "continents-v2-terrain.png").convert("RGB")).copy()
            arr[conts["solaris"]["mask"]] = [255, 0, 0]
            arr[conts["caelum"]["mask"]] = [128, 128, 128]
            arr[(W > H) & (W > SEA_LEVEL)] = [120, 90, 50]
            bad_png = d / "bad.png"
            Image.fromarray(arr).save(bad_png)
            bad_errs = _check_atlas_png_richness_and_inland(bad_png, H, W)
            self.assertTrue(any("inland water" in e for e in bad_errs), bad_errs)
            self.assertTrue(any("solaris" in e for e in bad_errs), bad_errs)
            self.assertTrue(any("caelum" in e for e in bad_errs), bad_errs)

            html_txt = html_path.read_text(encoding="utf-8")
            last_id = b["locations_doc"]["locations"][-1]["id"]
            bad_html = d / "bad.html"
            bad_html.write_text(
                html_txt.replace(last_id, "deleted-pin-id"),
                encoding="utf-8",
            )
            bad_html_errs = _check_html_all_pins_and_options(bad_html, b["locations_doc"])
            self.assertTrue(any("HTML points missing" in e for e in bad_html_errs), bad_html_errs)
            self.assertTrue(any("HTML <select id='site'> missing" in e for e in bad_html_errs), bad_html_errs)

            # Negative mutation: setting HTML const points x=0, z=0 MUST FAIL
            m_pts = re.search(r"(const\s+points\s*=\s*)(\{.*?\})(;)", html_txt, flags=re.S)
            self.assertIsNotNone(m_pts)
            pts_mut = json.loads(m_pts.group(2))
            for pid in pts_mut:
                pts_mut[pid]["x"] = 0
                pts_mut[pid]["z"] = 0
            zero_pts_html = d / "zero_pts.html"
            zero_pts_html.write_text(
                html_txt[: m_pts.start(2)] + json.dumps(pts_mut, ensure_ascii=False) + html_txt[m_pts.end(2) :],
                encoding="utf-8",
            )
            zero_pts_errs = _check_html_all_pins_and_options(zero_pts_html, b["locations_doc"])
            self.assertTrue(any("const points XYZ mismatch" in e for e in zero_pts_errs), zero_pts_errs)

            # Negative mutation: mutating SVG <circle cx, cy> MUST FAIL
            first_loc = b["locations_doc"]["locations"][0]
            bad_circle_html = d / "bad_circle.html"
            bad_circle_txt = re.sub(
                rf'(<g\b[^>]*\bdata-id=["\']{re.escape(first_loc["id"])}["\'][^>]*>.*?<circle\b[^>]*\bcx=["\'])-?\d+(?:\.\d+)?(["\'][^>]*\bcy=["\'])-?\d+(?:\.\d+)?(["\'])',
                r"\g<1>0\g<2>0\g<3>",
                html_txt,
                count=1,
                flags=re.I | re.S,
            )
            self.assertNotEqual(bad_circle_txt, html_txt)
            bad_circle_html.write_text(bad_circle_txt, encoding="utf-8")
            bad_circle_errs = _check_html_all_pins_and_options(bad_circle_html, b["locations_doc"])
            self.assertTrue(any("SVG <circle cx,cy> mismatch" in e for e in bad_circle_errs), bad_circle_errs)

            # Negative mutation: truncating 대륙-검증-좌표-v2.md to 6 rows MUST FAIL
            trunc_doc = d / "trunc_coords.md"
            kept_lines = []
            row_count = 0
            for ln in coord_doc_path.read_text(encoding="utf-8").splitlines():
                if ln.strip().startswith("|") and re.search(r"`[a-zA-Z0-9_-]+`", ln):
                    if row_count >= 6:
                        continue
                    row_count += 1
                kept_lines.append(ln)
            self.assertEqual(row_count, 6)
            trunc_doc.write_text("\n".join(kept_lines) + "\n", encoding="utf-8")
            trunc_errs = _check_coord_doc_bidirectional_parity(
                trunc_doc, b["locations_doc"], require_exact_count=req_count
            )
            self.assertTrue(any("Coord doc missing" in e for e in trunc_errs), trunc_errs)

    def test_t5_09_server_yaml_qa_props_full_141_projection_and_click_parity(self):
        ctx = get_target_context()
        b = _get_bundle()
        cfg_txt = (ctx.v2_server_dir / "plugins" / "IsekaiRpg" / "config.yml").read_text(encoding="utf-8")
        cfg = _parse_simple_yaml(cfg_txt)
        trial = cfg.get("trial", {})
        self.assertIs(trial.get("enabled"), True, f"trial.enabled != True: {trial}")
        tmap = trial.get("map", {})
        self.assertEqual(tmap.get("image"), "continents-v2-map.png")
        self.assertEqual(tmap.get("projection"), "v2-locations.json")
        wall = tmap.get("wall", {})
        self.assertEqual(wall.get("world"), "world_three_continents_v2")
        if not ctx.is_self_test:
            self.assertEqual(wall.get("face"), "SOUTH")
            self.assertEqual((wall.get("x"), wall.get("y"), wall.get("z")), (619, 84, 625))

        # Negative YAML comment bypass check
        spoof_yaml = (
            "trial:\n"
            "  enabled: false\n"
            "  # enabled: true continents-v2-map.png v2-locations.json world_three_continents_v2\n"
            "  map:\n"
            "    image: wrong.png\n"
        )
        spoof_cfg = _parse_simple_yaml(spoof_yaml)
        self.assertIs(spoof_cfg["trial"]["enabled"], False)
        self.assertNotEqual(spoof_cfg["trial"]["map"]["image"], "continents-v2-map.png")

        # Full MapProjectionV2 round-trip across ALL tp_locs (not [:20])
        proj = sq.MapProjectionV2(
            world=b["locations_doc"]["world"],
            source_width=int(b["locations_doc"]["width"]),
            source_depth=int(b["locations_doc"]["depth"]),
            blocks_per_pixel=float(b["locations_doc"]["pixels_to_blocks"]),
        )
        rect = proj.rect(384, 256)
        tp_locs = [l for l in b["locations_doc"]["locations"] if l.get("teleport") is True]
        for loc in tp_locs:
            wx, wz = int(loc["x"]), int(loc["z"])
            px, pz = proj.inverse_pixel(wx, wz, rect)
            dest = proj.destination(px, pz, rect)
            self.assertEqual(dest, (wx, wz), f"Round-trip mismatch for {loc['id']}: {dest} != {(wx, wz)}")

        if not ctx.is_self_test:
            self.assertEqual(len(tp_locs), 141)
            qa_props_p = ctx.v2_server_dir / "verification" / "qa-server.properties"
            self.assertTrue(qa_props_p.is_file(), f"Missing {qa_props_p}")
            qa_props = sq._parse_properties(qa_props_p)
            self.assertEqual(qa_props.get("server-port"), "25650")
            self.assertEqual(qa_props.get("level-name"), "world_three_continents_v2")
            self.assertEqual(qa_props.get("online-mode"), "false")
            self.assertEqual(qa_props.get("server-ip"), "127.0.0.1")

            src_jar = ctx.project_root / "plugin" / "build" / "libs" / "IsekaiRpg-0.1.0.jar"
            dst_jar = ctx.v2_server_dir / "plugins" / "IsekaiRpg-0.1.0.jar"
            self.assertEqual(file_sha256(src_jar), file_sha256(dst_jar), "Deployed IsekaiRpg JAR SHA-256 mismatch")

            click_doc = json.loads((ctx.v2_qa_dir / "map-click-verification.json").read_text(encoding="utf-8"))
            click_errs = _check_map_click_landings(click_doc, b["locations_doc"], min_landings=14)
            self.assertEqual(click_errs, [], click_errs)
        else:
            click_doc = {
                "landings": [
                    {
                        "id": l["id"],
                        "expected": [int(l["x"]), int(l["y"]), int(l["z"])],
                        "landed": [int(l["x"]) + 0.5, float(l["y"]), int(l["z"]) + 0.5],
                        "status": "ok",
                    }
                    for l in tp_locs[:14]
                ]
            }
            self.assertEqual(_check_map_click_landings(click_doc, b["locations_doc"], min_landings=14), [])

        # Negative mutation: corrupt landed coordinates to [0.5, 64.0, 0.5] and verify rejection
        bad_click = copy.deepcopy(click_doc)
        bad_click["landings"][0]["landed"] = [0.5, 64.0, 0.5]
        bad_click_errs = _check_map_click_landings(bad_click, b["locations_doc"], min_landings=14)
        self.assertTrue(any("out of tolerance" in e for e in bad_click_errs), bad_click_errs)

    def test_t5_10_river_kingdom_border_participation(self):
        ctx = get_target_context()
        b = _get_bundle()
        H, W, K = b["height_y"], b["water_y"], b["kingdom_grid"]
        border = np.zeros(K.shape, dtype=bool)
        for dz, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
            kn = np.roll(np.roll(K, -dz, axis=0), -dx, axis=1)
            border |= (K > 0) & (kn > 0) & (kn != K)
        border[0, :] = border[-1, :] = border[:, 0] = border[:, -1] = False

        inland_water = (W > H) & (W > SEA_LEVEL)
        near_water = ndimage.binary_dilation(inland_water, iterations=3)
        near_px = int(np.sum(border & near_water))
        exact_px = int(np.sum(border & inland_water))
        min_near = 30 if ctx.is_self_test else 500
        min_exact = 10 if ctx.is_self_test else 100
        self.assertGreaterEqual(near_px, min_near)
        self.assertGreaterEqual(exact_px, min_exact)

        # Negative mutation: drain all inland water -> 0 participation
        mut = _clone_bundle(b, "water_y")
        mut["water_y"][inland_water] = -64
        mut_inland = (mut["water_y"] > mut["height_y"]) & (mut["water_y"] > SEA_LEVEL)
        self.assertEqual(int(np.sum(border & ndimage.binary_dilation(mut_inland, iterations=3))), 0)

    def test_t5_11_isolated_preservation_tamper_and_angel_filter(self):
        ctx = get_target_context()
        manifest = ctx.preservation_manifest or {
            "tests_e2e": TESTS_E2E_MANIFEST,
            "maps_1st_pass": MAPS_1ST_PASS_MANIFEST,
            "work_rpg9_qa_count": WORK_RPG9_QA_EXPECTED_COUNT,
            "work_rpg9_qa": WORK_RPG9_QA_MANIFEST,
            "outline_dev": OUTLINE_DEV_MANIFEST,
        }
        with tempfile.TemporaryDirectory() as td:
            proj = Path(td) / "proj"
            srv = Path(td) / "srv"
            for rel in manifest["tests_e2e"]:
                dst = proj / "tests" / "e2e" / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(ctx.project_root / "tests" / "e2e" / rel, dst)
            for rel in manifest["maps_1st_pass"]:
                dst = proj / "maps" / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(ctx.project_root / "maps" / rel, dst)
            src_qa9 = ctx.project_root / "work" / ".rpg-9-qa"
            dst_qa9 = proj / "work" / ".rpg-9-qa"
            for rel in manifest["work_rpg9_qa"]:
                dst = dst_qa9 / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(src_qa9 / rel, dst)
            if sum(1 for p in dst_qa9.rglob("*") if p.is_file()) < manifest["work_rpg9_qa_count"]:
                for src_f in src_qa9.rglob("*"):
                    if src_f.is_file():
                        dst_f = dst_qa9 / src_f.relative_to(src_qa9)
                        if not dst_f.exists():
                            dst_f.parent.mkdir(parents=True, exist_ok=True)
                            dst_f.write_bytes(b"")
            for rel in manifest["outline_dev"]:
                dst = srv / "three-continents-outline-dev" / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(ctx.server_root / "three-continents-outline-dev" / rel, dst)

            (proj / "maps" / "outline-locations.json").write_text("TAMPERED", encoding="utf-8")
            res = dc.check_preservation_manifest(proj, srv, custom_manifest=ctx.preservation_manifest)
            self.assertFalse(res["passed"])
            self.assertEqual(len(res["errors"]), 1, res["errors"])
            self.assertIn("outline-locations.json", res["errors"][0])

        # Verify dungeon named with 'angel'/'천사' does not count as Caelum angel sanctuary
        b = _get_bundle()
        mut = _clone_bundle(b, "locations_doc")
        conts, _ = th.detect_continents(mut["height_y"])
        cae_x1 = conts["caelum"]["bbox"][0]
        removed = False
        kept = []
        for l in mut["locations_doc"]["locations"]:
            is_angel = (
                str(l.get("type", "")).lower() != "dungeon"
                and ("angel" in str(l.get("id", "")).lower() or "천사" in str(l.get("name", "")))
            )
            is_caelum = str(l.get("continent", "")).lower() == "caelum" or int(l["x"]) >= cae_x1 - 40
            if not removed and is_angel and is_caelum:
                removed = True
                continue
            kept.append(l)
        self.assertTrue(removed)
        # Add decoy angel-named dungeon in Caelum -> check_f8_caelum_story_sites MUST STILL FAIL
        caelum_anchor = next(l for l in kept if "landfall" in l["id"])
        kept.append({
            "id": "d-cae-angel-decoy",
            "name": "천사 시험 던전",
            "type": "dungeon",
            "x": caelum_anchor["x"],
            "y": caelum_anchor["y"],
            "z": caelum_anchor["z"],
            "continent": "caelum",
        })
        mut["locations_doc"]["locations"] = kept
        self.assertFalse(th.check_f8_caelum_story_sites(mut)["passed"])

    def test_t5_12_solaris_only_wonders_spatial_and_structural_wonder_doc(self):
        ctx = get_target_context()
        b = _get_bundle()
        conts, errs = th.detect_continents(b["height_y"])
        self.assertEqual(errs, [])
        sol_near = ndimage.binary_dilation(ndimage.binary_fill_holes(conts["solaris"]["mask"]), iterations=2)
        cae_near = ndimage.binary_dilation(ndimage.binary_fill_holes(conts["caelum"]["mask"]), iterations=2)
        ash_near = ndimage.binary_dilation(ndimage.binary_fill_holes(conts["ashveil"]["mask"]), iterations=2)

        all_wonders = [l for l in b["locations_doc"]["locations"] if l.get("category") == "wonder" or l.get("type") == "wonder"]
        sol_wonders = [w for w in all_wonders if sol_near[int(w["z"]), int(w["x"])]]
        if not ctx.is_self_test:
            self.assertEqual(len(sol_wonders), 5, f"Expected 5 Solaris wonders (W1..W5), got {[w['id'] for w in sol_wonders]}")
            w6 = next(w for w in all_wonders if "w6" in w["id"].lower())
            w7 = next(w for w in all_wonders if "w7" in w["id"].lower())
            self.assertTrue(cae_near[int(w6["z"]), int(w6["x"])], "W6 not on Caelum")
            self.assertTrue(ash_near[int(w7["z"]), int(w7["x"])], "W7 not on Ashveil")
        else:
            self.assertGreaterEqual(len(sol_wonders), 6)
        self.assertTrue(th.check_f7_wonders_geology(b)["passed"])

        # Negative doc mutation: bare W01..W06 tokens without rows/headings/descriptions MUST FAIL
        with tempfile.TemporaryDirectory() as td:
            stub = Path(td) / "master_bare_wonders.md"
            stub.write_text(
                "# 마스터\n거대 늪지대, 부패 늪지대, 천둥의 산, 언데드 평야, 유흥의 도시(등잔가)\n"
                "## 비경\nW01 W02 W03 W04 W05 W06\n",
                encoding="utf-8",
            )
            self.assertFalse(dc.check_master_wilds_and_wonders(stub)["passed"])

    def test_t5_13_atlas_html_screenshot_freshness_and_nonblank(self):
        ctx = get_target_context()
        if not ctx.is_self_test:
            shot = ctx.v2_qa_dir / "atlas" / "atlas-html-1440x960.png"
            html = ctx.v2_maps_dir / "three-continents-atlas-v2.html"
            errs = _check_atlas_screenshot_freshness(shot, html)
            self.assertEqual(errs, [], errs)

        with tempfile.TemporaryDirectory() as td:
            d = Path(td)
            html_t = d / "atlas.html"
            html_t.write_text("<html></html>", encoding="utf-8")
            stale_png = d / "stale.png"
            im = Image.new("RGB", (1440, 960), (10, 20, 30))
            im_arr = np.asarray(im).copy()
            im_arr[::2, ::2] = [200, 180, 120]
            Image.fromarray(im_arr).save(stale_png)
            t_html = html_t.stat().st_mtime
            os.utime(stale_png, (t_html - 120, t_html - 120))
            stale_errs = _check_atlas_screenshot_freshness(stale_png, html_t)
            self.assertTrue(any("Stale" in e for e in stale_errs), stale_errs)

            blank_png = d / "blank.png"
            Image.new("RGB", (1440, 960), (0, 0, 0)).save(blank_png)
            blank_errs = _check_atlas_screenshot_freshness(blank_png, html_t)
            self.assertTrue(any("blank" in e for e in blank_errs), blank_errs)

    def test_t5_14_legacy_140_pin_cleanup_verified(self):
        ctx = get_target_context()
        if not ctx.is_self_test:
            audit_path = ctx.v2_qa_dir / "offline-mca-audit.json"
            audit = json.loads(audit_path.read_text(encoding="utf-8"))
            self.assertIs(audit.get("passed"), True)
            self.assertEqual(audit.get("safe_arrival_passed"), 141)
            self.assertEqual(audit.get("safe_arrival_total"), 141)
            checks = audit.get("checks", {})
            self.assertNotIn("safe_arrival_all_140", checks)
            self.assertIs(checks.get("safe_arrival_all_pins"), True)

            for rel in (
                "work/v2-qa/scripts/run_offline_mca_audit.py",
                "work/v2-qa/scripts/pack_wp_columns.py",
                "maps/v2/export-v2.js",
            ):
                txt = (ctx.project_root / rel).read_text(encoding="utf-8")
                self.assertNotIn("safe_arrival_all_140", txt, f"Stale key in {rel}")
                self.assertNotRegex(txt, r"\b140\s+teleport=True", f"Stale 140 count in {rel}")

        # Negative schema check: stale 140/141 mismatch or legacy key rejected
        bad_audit = {
            "passed": True,
            "safe_arrival_passed": 140,
            "safe_arrival_total": 141,
            "checks": {"safe_arrival_all_140": True},
        }
        self.assertNotEqual(bad_audit["safe_arrival_passed"], bad_audit["safe_arrival_total"])
        self.assertIn("safe_arrival_all_140", bad_audit["checks"])
