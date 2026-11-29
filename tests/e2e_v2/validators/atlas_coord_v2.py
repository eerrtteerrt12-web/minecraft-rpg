# -*- coding: utf-8 -*-
"""
Opaque-box validators for F10: High-Quality Fantasy Atlas (PNG + HTML), v2-locations.json,
and maps/대륙-검증-좌표-v2.md parity.
"""

import json
import re
import shutil
import subprocess
import tempfile
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import numpy as np
from PIL import Image

from conftest_v2 import CANVAS_DEPTH, CANVAS_WIDTH, SEA_LEVEL
from validators.terrain_hydro_v2 import detect_continents

BROWSER_CANDIDATES = (
    Path(r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"),
    Path(r"C:\Program Files\Microsoft\Edge\Application\msedge.exe"),
    Path(r"C:\Program Files\Google\Chrome\Application\chrome.exe"),
)


def _ok(details: Optional[dict] = None) -> dict:
    return {"passed": True, "errors": [], "details": details or {}}


def _fail(errors: List[str], details: Optional[dict] = None) -> dict:
    return {"passed": False, "errors": list(errors), "details": details or {}}


def find_headless_browser() -> Optional[Path]:
    for cand in BROWSER_CANDIDATES:
        if cand.is_file():
            return cand
    return None


def check_f10_png_dimensions_and_richness(
    map_png: Path, terrain_png: Path, locations_path: Path
) -> dict:
    errors: List[str] = []
    for label, p in (("continents-v2-map.png", map_png), ("continents-v2-terrain.png", terrain_png)):
        if not p.is_file():
            errors.append(f"Missing PNG: {p}")
    if not locations_path.is_file():
        errors.append(f"Missing JSON: {locations_path}")
    if errors:
        return _fail(errors)

    try:
        loc_doc = json.loads(locations_path.read_text(encoding="utf-8"))
        im_map = Image.open(map_png)
        im_ter = Image.open(terrain_png)
    except Exception as exc:
        return _fail([f"Failed opening atlas PNG/JSON: {exc}"])

    if im_map.size != (CANVAS_WIDTH, CANVAS_DEPTH):
        errors.append(f"continents-v2-map.png size {im_map.size} != ({CANVAS_WIDTH}, {CANVAS_DEPTH})")
    if im_ter.size != (CANVAS_WIDTH, CANVAS_DEPTH):
        errors.append(f"continents-v2-terrain.png size {im_ter.size} != ({CANVAS_WIDTH}, {CANVAS_DEPTH})")
    if im_map.mode not in ("RGB", "RGBA"):
        errors.append(f"continents-v2-map.png mode {im_map.mode} not RGB/RGBA")
    if im_ter.mode not in ("RGB", "RGBA"):
        errors.append(f"continents-v2-terrain.png mode {im_ter.mode} not RGB/RGBA")
    if (loc_doc.get("width"), loc_doc.get("depth")) != im_map.size:
        errors.append(f"v2-locations.json dims {(loc_doc.get('width'), loc_doc.get('depth'))} != PNG {im_map.size}")

    def _color_metrics(im_obj: Image.Image) -> Tuple[int, float]:
        arr = np.asarray(im_obj.convert("RGB"))
        packed = (
            (arr[:, :, 0].astype(np.uint32) << 16)
            | (arr[:, :, 1].astype(np.uint32) << 8)
            | arr[:, :, 2].astype(np.uint32)
        )
        uc = int(len(np.unique(packed)))
        lum = 0.299 * arr[:, :, 0] + 0.587 * arr[:, :, 1] + 0.114 * arr[:, :, 2]
        return uc, float(np.std(lum))

    ter_colors, ter_std = _color_metrics(im_ter)
    map_colors, map_std = _color_metrics(im_map)

    if ter_colors < 2000:
        errors.append(f"continents-v2-terrain.png unique colors {ter_colors} < 2,000 (flat/low-detail palette)")
    if ter_std < 15.0:
        errors.append(f"continents-v2-terrain.png luminance std {ter_std:.2f} < 15.0")
    if map_colors < 2000:
        errors.append(f"continents-v2-map.png unique colors {map_colors} < 2,000 (blank/low-detail map)")
    if map_std < 15.0:
        errors.append(f"continents-v2-map.png luminance std {map_std:.2f} < 15.0")

    return _fail(
        errors,
        {"unique_colors": ter_colors, "lum_std": ter_std, "map_unique_colors": map_colors, "map_lum_std": map_std},
    ) if errors else _ok(
        {"unique_colors": ter_colors, "lum_std": ter_std, "map_unique_colors": map_colors, "map_lum_std": map_std}
    )


def check_f10_png_ground_truth_alignment(terrain_png: Path, H: np.ndarray, W: np.ndarray) -> dict:
    if not terrain_png.is_file():
        return _fail([f"Missing terrain PNG: {terrain_png}"])
    im = Image.open(terrain_png).convert("RGB")
    if im.size != (CANVAS_WIDTH, CANVAS_DEPTH):
        return _fail([f"PNG size {im.size} != ({CANVAS_WIDTH}, {CANVAS_DEPTH})"])
    arr = np.asarray(im, dtype=np.int16)
    land = H > SEA_LEVEL
    ocean = (W == SEA_LEVEL) & (H <= SEA_LEVEL)
    b_minus_r = arr[:, :, 2] - arr[:, :, 0]
    b_minus_g = arr[:, :, 2] - arr[:, :, 1]

    errors: List[str] = []
    if np.any(ocean) and np.any(land):
        ocean_blue_ratio = float(np.mean(b_minus_r[ocean] > 5))
        land_nonblue_ratio = float(np.mean(b_minus_r[land] <= 15))
        if ocean_blue_ratio < 0.90:
            errors.append(f"Ocean pixels blue dominance ratio {ocean_blue_ratio:.2%} < 90%")
        if land_nonblue_ratio < 0.90:
            errors.append(f"Land pixels non-ocean separation ratio {land_nonblue_ratio:.2%} < 90%")

    conts, errs = detect_continents(H)
    if errs:
        errors.extend(errs)
    else:
        ash_dry = conts["ashveil"]["mask"] & (W <= H)
        if np.any(ash_dry):
            r_mean = float(arr[:, :, 0][ash_dry].mean())
            g_mean = float(arr[:, :, 1][ash_dry].mean())
            b_mean = float(arr[:, :, 2][ash_dry].mean())
            if not (g_mean > r_mean + 8.0 and g_mean > b_mean + 8.0):
                errors.append(f"Ashveil PNG color is not emerald green (mean RGB=({r_mean:.1f},{g_mean:.1f},{b_mean:.1f}))")
            # Also reject icy white Ashveil (R,G,B all > 210)
            white_ratio = float(np.mean((arr[:, :, 0][ash_dry] > 210) & (arr[:, :, 1][ash_dry] > 210) & (arr[:, :, 2][ash_dry] > 210)))
            if white_ratio > 0.05:
                errors.append(f"Ashveil PNG shows icy white pixels ({white_ratio:.2%})")

    return _fail(errors) if errors else _ok()


def check_f10_locations_json_schema(
    locations_path: Path, H: np.ndarray, W: np.ndarray, loc_doc_override: Optional[dict] = None
) -> dict:
    if loc_doc_override is not None:
        doc = loc_doc_override
    else:
        if not locations_path.is_file():
            return _fail([f"Missing v2-locations.json: {locations_path}"])
        try:
            doc = json.loads(locations_path.read_text(encoding="utf-8"))
        except Exception as exc:
            return _fail([f"Invalid JSON {locations_path}: {exc}"])

    errors: List[str] = []
    if doc.get("world") != "world_three_continents_v2":
        errors.append(f"world '{doc.get('world')}' != 'world_three_continents_v2'")
    if doc.get("scale") != "1:32":
        errors.append(f"scale '{doc.get('scale')}' != '1:32'")
    if doc.get("width") != CANVAS_WIDTH or doc.get("depth") != CANVAS_DEPTH:
        errors.append(f"width/depth {(doc.get('width'), doc.get('depth'))} != ({CANVAS_WIDTH}, {CANVAS_DEPTH})")
    if doc.get("pixels_to_blocks") != 1:
        errors.append(f"pixels_to_blocks {doc.get('pixels_to_blocks')} != 1")
    if doc.get("map_origin") != {"x": 0, "z": 0}:
        errors.append(f"map_origin {doc.get('map_origin')} != {{'x': 0, 'z': 0}}")
    if doc.get("axis") != {"right": "positive_x", "down": "positive_z"}:
        errors.append(f"axis {doc.get('axis')} != {{'right': 'positive_x', 'down': 'positive_z'}}")

    locs = doc.get("locations", [])
    if not isinstance(locs, list) or len(locs) < 50:
        errors.append(f"locations count {len(locs) if isinstance(locs, list) else 0} < 50")
        return _fail(errors)

    id_map: Dict[str, dict] = {}
    for loc in locs:
        lid = loc.get("id")
        if not lid or lid in id_map:
            errors.append(f"Missing or duplicate location id: {lid}")
            continue
        id_map[lid] = loc
        x, y, z = int(loc["x"]), int(loc["y"]), int(loc["z"])
        if not (0 <= x < CANVAS_WIDTH and 0 <= z < CANVAS_DEPTH):
            errors.append(f"Location {lid} out of bounds ({x}, {z})")
            continue
        if loc.get("teleport") is True:
            if H[z, x] <= SEA_LEVEL or W[z, x] > H[z, x]:
                errors.append(f"Teleport location {lid} at ({x}, {z}) is in water (H={H[z,x]}, W={W[z,x]})")
            if abs(y - (int(H[z, x]) + 1)) > 1:
                errors.append(f"Teleport location {lid} y={y} != H+1={int(H[z,x])+1}")

    routes = doc.get("planned_routes", [])
    if not isinstance(routes, list) or len(routes) < 5:
        errors.append("planned_routes missing or < 5 edges")
    else:
        for edge in routes:
            if not isinstance(edge, (list, tuple)) or len(edge) != 2:
                errors.append(f"Invalid planned_routes edge: {edge}")
                continue
            a, b = edge
            if a not in id_map or b not in id_map:
                errors.append(f"Dangling planned_routes reference: {edge}")

    return _fail(errors, {"location_count": len(id_map), "route_count": len(routes) if isinstance(routes, list) else 0}) if errors else _ok(
        {"location_count": len(id_map), "route_count": len(routes)}
    )


def check_f10_html_atlas(
    html_path: Path, locations_path: Path, run_browser: bool = True
) -> dict:
    if not html_path.is_file():
        return _fail([f"Missing HTML atlas: {html_path}"])
    text = html_path.read_text(encoding="utf-8", errors="replace")
    errors: List[str] = []

    if 'viewBox="0 0 1800 1280"' not in text and "viewBox='0 0 1800 1280'" not in text:
        errors.append('HTML atlas missing <svg viewBox="0 0 1800 1280">')

    img_m = re.search(r'<image\b[^>]*\bhref=["\']([^"\']+)["\']', text)
    if not img_m:
        errors.append("HTML atlas missing <image href=...>")
    else:
        href = img_m.group(1)
        if not href.startswith("data:image/"):
            img_file = (html_path.parent / href).resolve()
            if not img_file.is_file():
                errors.append(f"HTML atlas <image href='{href}'> does not resolve on disk: {img_file}")

    if "data-layer" not in text:
        errors.append("HTML atlas missing layer toggles (data-layer)")
    if '<select id="site"' not in text and "<select id='site'" not in text:
        errors.append("HTML atlas missing <select id='site'>")
    if "/tp @s" not in text:
        errors.append("HTML atlas missing /tp @s command generation")
    if "getScreenCTM" not in text:
        errors.append("HTML atlas missing SVG blank-map click getScreenCTM().inverse() math")

    if locations_path.is_file():
        loc_doc = json.loads(locations_path.read_text(encoding="utf-8"))
        for loc in loc_doc.get("locations", [])[:15]:
            if f'data-id="{loc["id"]}"' not in text and f"'{loc['id']}'" not in text and f'"{loc["id"]}"' not in text:
                errors.append(f"HTML atlas missing pin/data for location '{loc['id']}'")
                break

    script_blocks = re.findall(r"<script\b[^>]*>(.*?)</script>", text, flags=re.I | re.S)
    if not script_blocks:
        errors.append("HTML atlas missing <script> interactive logic")
    else:
        node_bin = shutil.which("node")
        if node_bin:
            combined_js = "\n;\n".join(script_blocks)
            with tempfile.TemporaryDirectory(prefix="e2e_v2_js_") as js_tmp:
                js_file = Path(js_tmp) / "atlas_check.js"
                js_file.write_text(combined_js, encoding="utf-8")
                chk = subprocess.run(
                    [node_bin, "--check", str(js_file)],
                    capture_output=True,
                    text=True,
                    encoding="utf-8",
                    errors="replace",
                    timeout=15,
                )
                if chk.returncode != 0:
                    err_line = (chk.stderr or chk.stdout or "").strip().splitlines()[:3]
                    errors.append(f"HTML atlas <script> JS syntax error: {' | '.join(err_line)}")

    if errors:
        return _fail(errors)

    if run_browser:
        browser = find_headless_browser()
        if browser is None:
            return _fail(["No headless browser (msedge.exe / chrome.exe) found"])
        with tempfile.TemporaryDirectory(prefix="e2e_v2_atlas_") as tmp_dir:
            shot_path = Path(tmp_dir) / "atlas_render.png"
            uri = html_path.resolve().as_uri()
            try:
                res_dom = subprocess.run(
                    [str(browser), "--headless", "--disable-gpu", "--no-sandbox", "--dump-dom", uri],
                    capture_output=True,
                    text=True,
                    encoding="utf-8",
                    errors="replace",
                    timeout=25,
                )
                if res_dom.returncode != 0 or "<svg" not in res_dom.stdout:
                    errors.append(f"Headless browser --dump-dom failed (rc={res_dom.returncode})")
                elif "<option" not in res_dom.stdout.lower():
                    errors.append("Headless browser --dump-dom missing populated <option> site entries")
                else:
                    dom_no_script = re.sub(r"<script\b[^>]*>.*?</script>", "", res_dom.stdout, flags=re.I | re.S)
                    if not re.search(r"/tp\s+@s\s+-?\d+(?:\.\d+)?\s+-?\d+(?:\.\d+)?\s+-?\d+(?:\.\d+)?", dom_no_script):
                        errors.append(
                            "Headless browser --dump-dom missing JS-rendered '/tp @s <x> <y> <z>' output (runtime JS error suspected)"
                        )
                    else:
                        cmd_m = re.search(r'<[^>]*\bid=["\']cmd["\'][^>]*>(.*?)</', dom_no_script, flags=re.I | re.S)
                        if cmd_m and "/tp @s" not in cmd_m.group(1):
                            errors.append("Headless browser --dump-dom #cmd element not populated by JS runtime")

                res_shot = subprocess.run(
                    [
                        str(browser),
                        "--headless",
                        "--disable-gpu",
                        "--no-sandbox",
                        "--window-size=1440,960",
                        f"--screenshot={shot_path}",
                        uri,
                    ],
                    capture_output=True,
                    text=True,
                    timeout=25,
                )
                if res_shot.returncode != 0 or not shot_path.is_file():
                    errors.append(f"Headless browser screenshot failed (rc={res_shot.returncode})")
                else:
                    im = Image.open(shot_path).convert("RGB")
                    if im.size[0] < 800 or im.size[1] < 600:
                        errors.append(f"Browser screenshot too small: {im.size}")
                    arr = np.asarray(im, dtype=np.float32)
                    if float(np.std(arr)) <= 10.0:
                        errors.append(f"Browser screenshot appears blank (std={np.std(arr):.2f})")
            except subprocess.TimeoutExpired:
                errors.append("Headless browser rendering timed out")

    return _fail(errors) if errors else _ok()


def check_f10_coord_doc_parity(coord_doc_path: Path, locations_path: Path) -> dict:
    if not coord_doc_path.is_file():
        return _fail([f"Missing coord doc: {coord_doc_path}"])
    if not locations_path.is_file():
        return _fail([f"Missing v2-locations.json: {locations_path}"])

    text = coord_doc_path.read_text(encoding="utf-8", errors="replace")
    loc_doc = json.loads(locations_path.read_text(encoding="utf-8"))
    id_map = {loc["id"]: loc for loc in loc_doc.get("locations", [])}
    errors: List[str] = []

    if "world_three_continents_v2" not in text:
        errors.append("Coord doc missing 'world_three_continents_v2'")
    if "25568" not in text:
        errors.append("Coord doc missing v2 port '25568'")
    if not ("1800" in text or "1,800" in text) or not ("1280" in text or "1,280" in text):
        errors.append("Coord doc missing 1800x1280 dimensions")

    # Parse markdown table rows dynamically using table headers to locate ID, X, Y, Z columns
    lines = text.splitlines()
    matched_rows = 0
    col_map: Optional[Tuple[int, int, int, int]] = None  # (id_col, x_col, y_col, z_col)
    sep_re = re.compile(r"^\|\s*:?-{2,}")

    def _split_row(ln: str) -> List[str]:
        return [c.strip() for c in ln.strip().strip("|").split("|")]

    for idx, raw_line in enumerate(lines):
        s = raw_line.strip()
        if not s.startswith("|"):
            col_map = None
            continue
        if sep_re.match(s):
            continue
        cells = _split_row(s)
        low_cells = [re.sub(r"[`*_]", "", c).strip().lower() for c in cells]
        # Detect header row if next line is a markdown separator
        is_header = (idx + 1 < len(lines)) and bool(sep_re.match(lines[idx + 1].strip()))
        if is_header:
            id_c = next((i for i, c in enumerate(low_cells) if c in {"id", "식별자", "코드"} or c.endswith(" id")), None)
            x_c = next((i for i, c in enumerate(low_cells) if c in {"x", "x좌표"}), None)
            y_c = next((i for i, c in enumerate(low_cells) if c in {"y", "y좌표"}), None)
            z_c = next((i for i, c in enumerate(low_cells) if c in {"z", "z좌표"}), None)
            if None not in (id_c, x_c, y_c, z_c):
                col_map = (id_c, x_c, y_c, z_c)
            else:
                col_map = None
            continue

        if col_map is not None:
            id_c, x_c, y_c, z_c = col_map
            if max(id_c, x_c, y_c, z_c) < len(cells):
                id_m = re.search(r"`?([a-zA-Z0-9_-]+)`?", cells[id_c])
                x_raw = cells[x_c].replace(",", "").strip()
                y_raw = cells[y_c].replace(",", "").strip()
                z_raw = cells[z_c].replace(",", "").strip()
                if id_m and re.fullmatch(r"-?\d+", x_raw) and re.fullmatch(r"-?\d+", y_raw) and re.fullmatch(r"-?\d+", z_raw):
                    matched_rows += 1
                    lid, x, y, z = id_m.group(1), int(x_raw), int(y_raw), int(z_raw)
                    if lid not in id_map:
                        errors.append(f"Coord doc row ID '{lid}' not found in v2-locations.json")
                        continue
                    ref = id_map[lid]
                    if (x, y, z) != (int(ref["x"]), int(ref["y"]), int(ref["z"])):
                        errors.append(
                            f"Coord doc mismatch for '{lid}': doc=({x},{y},{z}) vs json=({ref['x']},{ref['y']},{ref['z']})"
                        )

    if matched_rows < 5:
        errors.append(f"Coord doc matched only {matched_rows} ID coordinate rows (expected >= 5)")

    return _fail(errors, {"matched_rows": matched_rows}) if errors else _ok({"matched_rows": matched_rows})
