# -*- coding: utf-8 -*-
"""
Objective UI/HUD, 3D Telegraph & VFX Visual Rubric Analyzer (PIL + numpy).
Supports resolution-independent RGB/HSV and ITU-R BT.601 grayscale (L) checks,
plus deterministic 1152x720 synthetic positive & negative fixture generation.
"""

from __future__ import annotations

from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple, Union

import numpy as np
from PIL import Image, ImageDraw

from .models import RubricCheckResult, RubricReport

# ---------------------------------------------------------------------------
# Normalized ROIs (x0, y0, x1, y1 in [0..1])
# ---------------------------------------------------------------------------

HUD_CLUSTER_ROI = (0.24, 0.74, 0.76, 0.90)
HUD_RAINBOW_ROI = (0.09, 0.73, 0.91, 0.89)
HUD_LEFT_BARS_ROI = (0.25, 0.76, 0.45, 0.89)
HUD_CENTER_DIAL_ROI = (0.45, 0.74, 0.55, 0.90)
HUD_RIGHT_BARS_ROI = (0.55, 0.76, 0.75, 0.89)
HOTBAR_ROI = (0.30, 0.90, 0.70, 0.99)
CORNER_PERIPHERY_ROIS = (
    (0.02, 0.02, 0.22, 0.18),
    (0.78, 0.02, 0.98, 0.18),
)
CENTER_VIEWPORT_ROI = (0.26, 0.20, 0.74, 0.70)
GAMEPLAY_TARGET_ROI = (0.08, 0.16, 0.92, 0.72)
PLAYER_SILHOUETTE_ROI = (0.34, 0.44, 0.66, 0.76)
OPPONENT_SILHOUETTE_ROI = (0.16, 0.20, 0.64, 0.68)
FLOATING_NUM_ROI = (0.15, 0.12, 0.85, 0.55)
CHAT_DPS_ROI = (0.01, 0.52, 0.42, 0.82)
ACTIONBAR_DPS_ROI = (0.22, 0.67, 0.78, 0.75)
LOCKON_CENTER_ROI = (0.10, 0.16, 0.90, 0.68)
TELEGRAPH_ROI = (0.18, 0.20, 0.82, 0.80)
MENU_OVERLAY_ROI = (0.15, 0.12, 0.85, 0.86)


# ---------------------------------------------------------------------------
# Image & Color Space Helpers
# ---------------------------------------------------------------------------

def _load_rgb_np(img_or_path: Union[Path, str, Image.Image]) -> Tuple[Image.Image, np.ndarray]:
    if isinstance(img_or_path, (str, Path)):
        im = Image.open(img_or_path).convert("RGB")
    else:
        im = img_or_path.convert("RGB")
    arr = np.asarray(im, dtype=np.float32) / 255.0
    return im, arr


def _roi_box(roi: Tuple[float, float, float, float], w: int, h: int) -> Tuple[int, int, int, int]:
    x0 = max(0, min(w - 1, int(round(roi[0] * w))))
    y0 = max(0, min(h - 1, int(round(roi[1] * h))))
    x1 = max(x0 + 1, min(w, int(round(roi[2] * w))))
    y1 = max(y0 + 1, min(h, int(round(roi[3] * h))))
    return x0, y0, x1, y1


def _crop_np(arr: np.ndarray, roi: Tuple[float, float, float, float]) -> np.ndarray:
    h, w = arr.shape[:2]
    x0, y0, x1, y1 = _roi_box(roi, w, h)
    return arr[y0:y1, x0:x1]


def rgb_to_hsv_np(rgb: np.ndarray) -> Tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Vectorized RGB [0..1] -> H [0..360), S [0..1], V [0..1]."""
    r, g, b = rgb[..., 0], rgb[..., 1], rgb[..., 2]
    cmax = np.maximum(np.maximum(r, g), b)
    cmin = np.minimum(np.minimum(r, g), b)
    delta = cmax - cmin

    h = np.zeros_like(cmax)
    nz = delta > 1e-6
    r_max = nz & (cmax == r)
    g_max = nz & (cmax == g) & (~r_max)
    b_max = nz & (~r_max) & (~g_max)

    h[r_max] = (60.0 * (((g[r_max] - b[r_max]) / delta[r_max]) % 6.0))
    h[g_max] = (60.0 * (((b[g_max] - r[g_max]) / delta[g_max]) + 2.0))
    h[b_max] = (60.0 * (((r[b_max] - g[b_max]) / delta[b_max]) + 4.0))
    h = np.mod(h, 360.0)

    s = np.where(cmax > 1e-6, delta / np.maximum(cmax, 1e-6), 0.0)
    return h, s, cmax


def rgb_to_luma_np(rgb: np.ndarray) -> np.ndarray:
    """ITU-R BT.601 grayscale luma in [0..1]."""
    return 0.299 * rgb[..., 0] + 0.587 * rgb[..., 1] + 0.114 * rgb[..., 2]


def sobel_edges_np(luma: np.ndarray) -> np.ndarray:
    """Fast edge magnitude |dx| + |dy| with same shape as luma."""
    if luma.shape[0] < 3 or luma.shape[1] < 3:
        return np.zeros_like(luma)
    dx = np.zeros_like(luma)
    dy = np.zeros_like(luma)
    dx[:, 1:-1] = np.abs(luma[:, 2:] - luma[:, :-2])
    dy[1:-1, :] = np.abs(luma[2:, :] - luma[:-2, :])
    return dx + dy


def _dilate_mask(mask: np.ndarray, radius: int) -> np.ndarray:
    if radius <= 0 or mask.size == 0:
        return mask
    h, w = mask.shape
    p_x = np.pad(mask, ((0, 0), (radius, radius)), mode="constant", constant_values=False)
    horiz = np.zeros_like(mask, dtype=bool)
    for dx in range(-radius, radius + 1):
        horiz |= p_x[:, radius + dx : radius + dx + w]
    p_y = np.pad(horiz, ((radius, radius), (0, 0)), mode="constant", constant_values=False)
    out = np.zeros_like(mask, dtype=bool)
    for dy in range(-radius, radius + 1):
        out |= p_y[radius + dy : radius + dy + h, :]
    return out


def _erode2x2(mask: np.ndarray) -> np.ndarray:
    if mask.shape[0] < 2 or mask.shape[1] < 2:
        return np.zeros_like(mask, dtype=bool)
    out = np.zeros_like(mask, dtype=bool)
    out[:-1, :-1] = mask[:-1, :-1] & mask[:-1, 1:] & mask[1:, :-1] & mask[1:, 1:]
    return out


def _open_kxk(mask: np.ndarray, k: int) -> np.ndarray:
    """Separable k x k morphological opening preserving >=k-thick bar fills while stripping thin borders."""
    if k <= 1 or mask.size == 0:
        return mask
    h, w = mask.shape
    if h < k or w < k:
        return np.zeros_like(mask, dtype=bool)
    ev = np.ones((h - k + 1, w), dtype=bool)
    for dy in range(k):
        ev &= mask[dy : h - k + 1 + dy, :]
    eh = np.ones((h - k + 1, w - k + 1), dtype=bool)
    for dx in range(k):
        eh &= ev[:, dx : w - k + 1 + dx]
    dv = np.zeros((h, w - k + 1), dtype=bool)
    for dy in range(k):
        dv[dy : h - k + 1 + dy, :] |= eh
    out = np.zeros((h, w), dtype=bool)
    for dx in range(k):
        out[:, dx : w - k + 1 + dx] |= dv
    return out


def _palette_masks(rgb: np.ndarray) -> Dict[str, np.ndarray]:
    h, s, v = rgb_to_hsv_np(rgb)
    r, g, b = rgb[..., 0], rgb[..., 1], rgb[..., 2]
    iron = (v <= 0.26) & (s <= 0.30)
    brass = (h >= 28.0) & (h <= 52.0) & (s >= 0.30) & (s <= 0.60) & (v >= 0.32) & (v <= 0.72)
    parchment = (h >= 24.0) & (h <= 54.0) & (s >= 0.05) & (s <= 0.28) & (v >= 0.66) & (v <= 0.94)
    arterial_crimson = ((h >= 338.0) | (h <= 14.0)) & (s >= 0.52) & (v >= 0.20) & (v <= 0.65) & (r > g * 2.0) & (r > b * 1.9)
    silver_blue = (h >= 188.0) & (h <= 224.0) & (s >= 0.10) & (s <= 0.42) & (v >= 0.52) & (v <= 0.95)
    dry_amber = (h >= 24.0) & (h <= 46.0) & (s >= 0.46) & (s <= 0.76) & (v >= 0.46) & (v <= 0.78)
    ashen_gray = (s <= 0.16) & (v >= 0.36) & (v <= 0.64)
    return {
        "IRON": iron,
        "BRASS": brass,
        "PARCHMENT": parchment,
        "ARTERIAL_CRIMSON": arterial_crimson,
        "SILVER_BLUE_STEEL": silver_blue,
        "DRY_AMBER": dry_amber,
        "ASHEN_GRAY": ashen_gray,
    }


def _connected_components_stats(mask: np.ndarray) -> List[Dict[str, int]]:
    """
    Fast scanline-run 8-connected component analysis on a 2D boolean mask.
    Returns list of dicts: {area, min_x, max_x, min_y, max_y}.
    """
    h, w = mask.shape
    if not np.any(mask):
        return []

    parent: List[int] = []
    areas: List[int] = []
    bboxes: List[List[int]] = []

    def find(x: int) -> int:
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    def union(a: int, b: int) -> int:
        ra, rb = find(a), find(b)
        if ra == rb:
            return ra
        if areas[ra] < areas[rb]:
            ra, rb = rb, ra
        parent[rb] = ra
        areas[ra] += areas[rb]
        bboxes[ra][0] = min(bboxes[ra][0], bboxes[rb][0])
        bboxes[ra][1] = min(bboxes[ra][1], bboxes[rb][1])
        bboxes[ra][2] = max(bboxes[ra][2], bboxes[rb][2])
        bboxes[ra][3] = max(bboxes[ra][3], bboxes[rb][3])
        return ra

    prev_runs: List[Tuple[int, int, int]] = []
    for y in range(h):
        row = mask[y]
        if not np.any(row):
            prev_runs = []
            continue
        padded = np.concatenate(([False], row, [False]))
        diffs = np.flatnonzero(padded[1:] != padded[:-1])
        cur_runs: List[Tuple[int, int, int]] = []
        p_idx = 0
        n_prev = len(prev_runs)
        for i in range(0, len(diffs), 2):
            sx = int(diffs[i])
            ex = int(diffs[i + 1]) - 1
            cid = len(parent)
            parent.append(cid)
            areas.append(ex - sx + 1)
            bboxes.append([sx, y, ex, y])

            while p_idx < n_prev and prev_runs[p_idx][1] < sx - 1:
                p_idx += 1
            k = p_idx
            while k < n_prev and prev_runs[k][0] <= ex + 1:
                cid = union(cid, prev_runs[k][2])
                k += 1
            cur_runs.append((sx, ex, cid))
        prev_runs = cur_runs

    results: List[Dict[str, int]] = []
    for idx in range(len(parent)):
        if parent[idx] == idx:
            bx0, by0, bx1, by1 = bboxes[idx]
            results.append(
                {
                    "area": areas[idx],
                    "min_x": bx0,
                    "min_y": by0,
                    "max_x": bx1,
                    "max_y": by1,
                }
            )
    return results


# ---------------------------------------------------------------------------
# Individual Objective Rubric Detectors
# ---------------------------------------------------------------------------

def check_hud_layout_and_silhouette(img: Union[Path, str, Image.Image]) -> RubricCheckResult:
    _, arr = _load_rgb_np(img)
    h, w = arr.shape[:2]
    scale = min(h, w) / 720.0
    luma = rgb_to_luma_np(arr)
    edges = sobel_edges_np(luma)

    hud_edges = _crop_np(edges, HUD_CLUSTER_ROI)
    hud_density = float(np.mean(hud_edges > 0.12))

    corner_densities = [float(np.mean(_crop_np(edges, r) > 0.12)) for r in CORNER_PERIPHERY_ROIS]
    corner_mean = max(1e-4, float(np.mean(corner_densities)))
    hud_ratio = hud_density / corner_mean

    # Center viewport flat UI panel check (rectangular flat #16181C or PARCHMENT panels blocking viewport)
    center_rgb = _crop_np(arr, CENTER_VIEWPORT_ROI)
    center_luma = _crop_np(luma, CENTER_VIEWPORT_ROI)
    dx = np.abs(center_luma[:, 2:] - center_luma[:, :-2])
    dy = np.abs(center_luma[2:, :] - center_luma[:-2, :])
    flat = (dx[:-2, :] < 0.012) & (dy[:, :-2] < 0.012)
    c_sub = center_rgb[: flat.shape[0], : flat.shape[1]]
    _, c_s, c_v = rgb_to_hsv_np(c_sub)
    pm = _palette_masks(c_sub)
    dark_ui_panel = (c_v <= 0.13) & (c_s <= 0.28)
    ui_block = flat & (dark_ui_panel | pm["PARCHMENT"])
    roi_area = max(1, ui_block.size)
    panel_area = 0
    for c in _connected_components_stats(ui_block):
        bw = c["max_x"] - c["min_x"] + 1
        bh = c["max_y"] - c["min_y"] + 1
        rect_ratio = c["area"] / float(max(1, bw * bh))
        if c["area"] >= 0.02 * roi_area and rect_ratio >= 0.65:
            panel_area += c["area"]
    center_ui_frac = float(panel_area) / float(roi_area)

    # 3rd-person articulated silhouette check (player OR opponent ROI)
    sil_ok = False
    best_sil_metrics: Dict[str, Any] = {}
    edge_density_thresh = 0.02 / max(1.0, scale)
    hud_density_thresh = 0.025 / max(1.0, scale)
    for name, roi in (("player", PLAYER_SILHOUETTE_ROI), ("opponent", OPPONENT_SILHOUETTE_ROI)):
        sub_edges = _crop_np(edges, roi)
        sub_luma = _crop_np(luma, roi)
        fg = (sub_edges > 0.14) | (sub_luma < 0.14)
        ys, xs = np.where(fg)
        if ys.size >= 40:
            v_span = float(ys.max() - ys.min() + 1) / float(h)
            h_span = float(xs.max() - xs.min() + 1) / float(w)
            edge_density = float(np.mean(sub_edges > 0.14))
            # Check vertical slice lobes (>= 2 distinct slices with foreground)
            sh = fg.shape[0]
            slices = [bool(np.any(fg[int(sh * i / 4) : int(sh * (i + 1) / 4), :])) for i in range(4)]
            lobe_count = sum(1 for s in slices if s)
            metrics = {
                "roi": name,
                "v_span": round(v_span, 3),
                "h_span": round(h_span, 3),
                "edge_density": round(edge_density, 4),
                "lobe_count": lobe_count,
            }
            if v_span >= 0.14 and h_span >= 0.06 and edge_density >= edge_density_thresh and lobe_count >= 2:
                sil_ok = True
                best_sil_metrics = metrics
                break
            if not best_sil_metrics:
                best_sil_metrics = metrics

    passed = (hud_density >= hud_density_thresh) and (hud_ratio >= 1.5) and (center_ui_frac <= 0.05) and sil_ok
    detail = (
        f"hud_density={hud_density:.4f}, hud_ratio={hud_ratio:.2f}, "
        f"center_ui={center_ui_frac:.4f}, silhouette={best_sil_metrics}"
    )
    return RubricCheckResult(
        check_id="hud_layout_and_silhouette",
        passed=passed,
        detail=detail,
        metrics={
            "hud_density": round(hud_density, 4),
            "hud_ratio": round(hud_ratio, 2),
            "center_ui_frac": round(center_ui_frac, 4),
            "silhouette": best_sil_metrics,
        },
    )


def check_palette_and_banned_artifacts(
    img: Union[Path, str, Image.Image],
    *,
    require_hud_tokens: bool = True,
) -> RubricCheckResult:
    _, arr = _load_rgb_np(img)
    h, w = arr.shape[:2]
    hsv_h, hsv_s, hsv_v = rgb_to_hsv_np(arr)
    luma = rgb_to_luma_np(arr)
    scale = min(h, w) / 720.0

    # 1. HUD Palette Compliance
    hud_rgb = _crop_np(arr, HUD_CLUSTER_ROI)
    hud_h, hud_s, hud_v = rgb_to_hsv_np(hud_rgb)
    mean_hud_s = float(np.mean(hud_s))
    pm_hud = _palette_masks(hud_rgb)
    any_token = (
        pm_hud["IRON"]
        | pm_hud["BRASS"]
        | pm_hud["ARTERIAL_CRIMSON"]
        | pm_hud["SILVER_BLUE_STEEL"]
        | pm_hud["DRY_AMBER"]
        | pm_hud["ASHEN_GRAY"]
    )
    hud_edges = sobel_edges_np(rgb_to_luma_np(hud_rgb))
    active_hud = (hud_edges > 0.08) | pm_hud["ARTERIAL_CRIMSON"] | pm_hud["SILVER_BLUE_STEEL"] | pm_hud["DRY_AMBER"] | pm_hud["BRASS"]
    token_cov = float(np.sum(any_token & active_hud) / max(1, int(np.sum(active_hud))))
    palette_ok = (mean_hud_s <= 0.50) and ((not require_hud_tokens) or (token_cov >= 0.55))

    # 2. Banned #1: Thick/subtle neon slash ribbon in gameplay area (y < 0.74*H)
    # Catches purple/magenta/hot-pink (245..355), bright cyan (S>=0.38, V>=0.84),
    # electric-blue (210..245, S>=0.72, V>=0.85), neon-yellow (45..85, S>=0.80, V>=0.88),
    # neon green, and white slash cores surrounded by neon glow halos,
    # while allowing <=2-3px low-saturation #C4D9E8 blade-tip silver glint and #B07D38/#D89040.
    s_dim = min(h, w)
    gp_h_end = int(0.74 * h)
    hh, ss, vv = hsv_h[:gp_h_end], hsv_s[:gp_h_end], hsv_v[:gp_h_end]
    neon_core = (
        ((hh >= 245.0) & (hh <= 355.0) & (ss >= 0.28) & (vv >= 0.65))
        | ((hh >= 210.0) & (hh <= 245.0) & (ss >= 0.72) & (vv >= 0.85))
        | ((hh >= 165.0) & (hh <= 215.0) & (ss >= 0.38) & (vv >= 0.84))
        | ((hh >= 85.0) & (hh <= 158.0) & (ss >= 0.50) & (vv >= 0.72))
        | ((hh >= 45.0) & (hh <= 85.0) & (ss >= 0.80) & (vv >= 0.88))
    )
    neon_halo = (
        ((hh >= 245.0) & (hh <= 355.0) & (ss >= 0.16) & (vv >= 0.62))
        | ((hh >= 210.0) & (hh <= 245.0) & (ss >= 0.62) & (vv >= 0.82))
        | ((hh >= 165.0) & (hh <= 215.0) & (ss >= 0.32) & (vv >= 0.82))
        | ((hh >= 45.0) & (hh <= 85.0) & (ss >= 0.75) & (vv >= 0.85))
    )
    white_core = (vv >= 0.88) & (ss <= 0.25)
    halo_dil = _dilate_mask(neon_halo[::2, ::2], 3)
    ribbon_ds = neon_core[::2, ::2] | neon_halo[::2, ::2] | (white_core[::2, ::2] & halo_dil)
    comps_ribbon = _connected_components_stats(ribbon_ds)
    max_ribbon_area = max((c["area"] * 4 for c in comps_ribbon), default=0)
    max_ribbon_diag = 0.0
    max_ribbon_thick = 0.0
    banned_neon_ribbon = False
    for c in comps_ribbon:
        bw = (c["max_x"] - c["min_x"] + 1) * 2
        bh = (c["max_y"] - c["min_y"] + 1) * 2
        diag = float(np.hypot(bw, bh))
        area = c["area"] * 4
        thick = area / max(1.0, diag)
        if diag > max_ribbon_diag:
            max_ribbon_diag = diag
            max_ribbon_thick = thick
        if (area >= 0.002 * h * w) or (diag >= 0.12 * s_dim and thick >= 2.8 * scale):
            banned_neon_ribbon = True

    # 3. Banned #2: Rainbow / neon gradient bars in HUD_RAINBOW_ROI
    hud_wide = _crop_np(arr, HUD_RAINBOW_ROI)
    wh, ws, wv = rgb_to_hsv_np(hud_wide)
    non_dark_cnt = max(1, int(np.sum(wv >= 0.22)))
    neon_hud = (ws >= 0.72) & (wv >= 0.68)
    neon_hud_frac = float(np.mean(neon_hud))
    neon_hud_fg_frac = float(np.sum(neon_hud) / non_dark_cnt)
    vivid_buckets = 0
    vivid_mask = (ws >= 0.56) & (wv >= 0.56)
    for b_idx in range(12):
        lo, hi = b_idx * 30.0, (b_idx + 1) * 30.0
        b_cnt = int(np.sum(vivid_mask & (wh >= lo) & (wh < hi)))
        if b_cnt >= 15 and (b_cnt / non_dark_cnt) >= 0.005:
            vivid_buckets += 1
    banned_rainbow_hud = (
        (neon_hud_frac > 0.015)
        or (neon_hud_fg_frac > 0.08 and int(np.sum(neon_hud)) >= 80)
        or (vivid_buckets >= 3)
    )

    # 4. Banned #3: Arcade floating damage numbers in FLOATING_NUM_ROI
    # Path A: Shadowed bright/vivid digits (catches white, yellow (255,200,40), gold, red).
    # Path B: Shadowless crisp high-contrast white or vivid yellow/red baseline-aligned clusters
    # over mid-tone stone, while excluding warm #D89040/(240,200,120) torches, #C4D9E8 glint, & tiny sparks.
    fn_rgb = _crop_np(arr, FLOATING_NUM_ROI)
    fn_h, fn_s, fn_v = rgb_to_hsv_np(fn_rgb)
    fn_luma = rgb_to_luma_np(fn_rgb)
    fh, fw = fn_luma.shape
    bright_glyph = (fn_luma >= 0.68) | ((fn_s >= 0.78) & (fn_v >= 0.88) & ((fn_h <= 60.0) | (fn_h >= 330.0)))
    has_shadow = _dilate_mask(fn_luma <= 0.35, 2)
    glyph_mask = bright_glyph & has_shadow
    fn_comps = _connected_components_stats(glyph_mask)
    digit_boxes: List[Tuple[int, int]] = []
    for c in fn_comps:
        cw = c["max_x"] - c["min_x"] + 1
        ch = c["max_y"] - c["min_y"] + 1
        fill = c["area"] / float(max(1, cw * ch))
        if (0.011 * s_dim <= ch <= 0.065 * h) and (0.18 <= (cw / float(max(1, ch))) <= 1.50) and (0.15 <= fill <= 0.75):
            patch_l = fn_luma[c["min_y"] : c["max_y"] + 1, c["min_x"] : c["max_x"] + 1]
            patch_s = fn_s[c["min_y"] : c["max_y"] + 1, c["min_x"] : c["max_x"] + 1]
            patch_v = fn_v[c["min_y"] : c["max_y"] + 1, c["min_x"] : c["max_x"] + 1]
            if float(patch_l.max()) >= 0.805 or (float(patch_s.max()) >= 0.80 and float(patch_v.max()) >= 0.88):
                digit_boxes.append(((c["min_x"] + c["max_x"]) // 2, (c["min_y"] + c["max_y"]) // 2))
    digit_cluster_found = False
    for i in range(len(digit_boxes)):
        for j in range(i + 1, len(digit_boxes)):
            dx = abs(digit_boxes[i][0] - digit_boxes[j][0])
            dy = abs(digit_boxes[i][1] - digit_boxes[j][1])
            if 2 <= dx <= int(0.12 * w) and dy <= int(0.025 * h):
                digit_cluster_found = True
                break
        if digit_cluster_found:
            break

    if not digit_cluster_found:
        crisp_fg = (
            ((fn_luma >= 0.78) & (fn_s <= 0.22))
            | ((fn_s >= 0.65) & (fn_v >= 0.88) & ((fn_h <= 145.0) | (fn_h >= 330.0)))
        )
        sl_comps = _connected_components_stats(crisp_fg)
        shadowless_boxes: List[Dict[str, Any]] = []
        pad = max(2, int(round(3.0 * s_dim / 720.0)))
        for c in sl_comps:
            cw = c["max_x"] - c["min_x"] + 1
            ch = c["max_y"] - c["min_y"] + 1
            fill = c["area"] / float(max(1, cw * ch))
            if not ((0.011 * s_dim <= ch <= 0.065 * h) and (0.18 <= (cw / float(max(1, ch))) <= 1.50) and (0.15 <= fill <= 0.65)):
                continue
            y0, y1 = c["min_y"], c["max_y"] + 1
            x0, x1 = c["min_x"], c["max_x"] + 1
            sub_m = crisp_fg[y0:y1, x0:x1]
            p_l = fn_luma[y0:y1, x0:x1][sub_m]
            p_s = fn_s[y0:y1, x0:x1][sub_m]
            p_rgb = fn_rgb[y0:y1, x0:x1][sub_m]

            ry0, ry1 = max(0, y0 - pad), min(fh, y1 + pad)
            rx0, rx1 = max(0, x0 - pad), min(fw, x1 + pad)
            ring_bg_mask = ~crisp_fg[ry0:ry1, rx0:rx1]
            if not np.any(ring_bg_mask):
                continue
            ring_l = fn_luma[ry0:ry1, rx0:rx1][ring_bg_mask]
            ring_rgb = fn_rgb[ry0:ry1, rx0:rx1][ring_bg_mask]
            ring_h = fn_h[ry0:ry1, rx0:rx1][ring_bg_mask]
            ring_s = fn_s[ry0:ry1, rx0:rx1][ring_bg_mask]
            ring_v = fn_v[ry0:ry1, rx0:rx1][ring_bg_mask]

            warm_mantle = (ring_h >= 18.0) & (ring_h <= 48.0) & (ring_s >= 0.45) & (ring_s <= 0.80) & (ring_v <= 0.88)
            if float(np.mean(warm_mantle)) >= 0.20:
                continue

            l_contrast = float(np.median(p_l)) - float(np.median(ring_l))
            rgb_contrast = float(np.max(np.abs(np.median(p_rgb, axis=0) - np.median(ring_rgb, axis=0))))
            vivid_contrast = (float(np.median(p_s)) >= 0.65) and (rgb_contrast >= 0.45)
            if not (
                (l_contrast >= 0.25 and rgb_contrast >= 0.30)
                or (l_contrast >= 0.15 and rgb_contrast >= 0.35)
                or vivid_contrast
            ):
                continue

            shadowless_boxes.append({
                "cx": (c["min_x"] + c["max_x"]) // 2,
                "cy": (c["min_y"] + c["max_y"]) // 2,
                "ch": ch,
                "smed": float(np.median(p_s)),
            })

        for i in range(len(shadowless_boxes)):
            bi = shadowless_boxes[i]
            for j in range(i + 1, len(shadowless_boxes)):
                bj = shadowless_boxes[j]
                dx = abs(bi["cx"] - bj["cx"])
                dy = abs(bi["cy"] - bj["cy"])
                h_diff = abs(bi["ch"] - bj["ch"])
                if (
                    2 <= dx <= int(0.12 * w)
                    and dy <= max(3, int(0.015 * h))
                    and h_diff <= max(3, int(0.30 * max(bi["ch"], bj["ch"])))
                    and abs(bi["smed"] - bj["smed"]) <= 0.22
                ):
                    digit_cluster_found = True
                    digit_boxes.append((bi["cx"], bi["cy"]))
                    break
            if digit_cluster_found:
                break

    # 5. Banned #4: Chat / Actionbar DPS spam
    banned_chat_dps = False
    for roi in (CHAT_DPS_ROI, ACTIONBAR_DPS_ROI):
        c_rgb = _crop_np(arr, roi)
        ch_h, ch_s, ch_v = rgb_to_hsv_np(c_rgb)
        ch_l = rgb_to_luma_np(c_rgb)
        gmask = (ch_l >= 0.78) | ((ch_h >= 22.0) & (ch_h <= 58.0) & (ch_s >= 0.70) & (ch_v >= 0.80))
        band_h = max(6, int(0.016 * h))
        for y0 in range(0, max(1, gmask.shape[0] - band_h + 1), max(2, band_h // 2)):
            band = gmask[y0 : y0 + band_h, :]
            col_proj = np.any(band, axis=0)
            transitions = int(np.sum(col_proj[1:] != col_proj[:-1]))
            fg_ratio = float(np.mean(band))
            if transitions >= 18 and 0.05 <= fg_ratio <= 0.55:
                banned_chat_dps = True
                break
        if banned_chat_dps:
            break

    # 6. Banned #5: Chunky white bullseye lock-on reticle (solid or segmented ring) in LOCKON_CENTER_ROI
    lk_rgb = _crop_np(arr, LOCKON_CENTER_ROI)
    _, lk_s, _ = rgb_to_hsv_np(lk_rgb)
    lk_l = rgb_to_luma_np(lk_rgb)
    lk_bright = (lk_l >= 0.80) & (lk_s <= 0.22)
    banned_bullseye = False
    if np.sum(lk_bright) >= 24:
        group_r = max(3, int(round(5 * scale)))
        lk_grouped = _dilate_mask(lk_bright, group_r)
        lk_comps = _connected_components_stats(lk_grouped)
        thetas = np.linspace(0, 2 * np.pi, 16, endpoint=False)
        for c in lk_comps:
            cw = c["max_x"] - c["min_x"] + 1
            ch = c["max_y"] - c["min_y"] + 1
            if cw < int(0.025 * s_dim) or ch < int(0.025 * s_dim):
                continue
            cx = 0.5 * (c["min_x"] + c["max_x"])
            cy = 0.5 * (c["min_y"] + c["max_y"])
            r_raw = 0.25 * (cw + ch)
            for r_est in (r_raw, max(1.0, r_raw - 0.5 * group_r)):
                if not (0.015 * s_dim <= r_est <= 0.10 * s_dim):
                    continue
                ring_hits = 0
                ring_vals: List[float] = []
                gap_vals: List[float] = []
                for th in thetas:
                    rx = int(round(cx + r_est * np.cos(th)))
                    ry = int(round(cy + r_est * np.sin(th)))
                    if 0 <= rx < lk_bright.shape[1] and 0 <= ry < lk_bright.shape[0]:
                        patch = lk_bright[max(0, ry - 3) : ry + 4, max(0, rx - 3) : rx + 4]
                        if np.any(patch):
                            ring_hits += 1
                            ring_vals.append(float(np.max(lk_l[max(0, ry - 3) : ry + 4, max(0, rx - 3) : rx + 4])))
                        else:
                            ring_vals.append(float(lk_l[ry, rx]))
                    gx = int(round(cx + 0.55 * r_est * np.cos(th)))
                    gy = int(round(cy + 0.55 * r_est * np.sin(th)))
                    if 0 <= gx < lk_l.shape[1] and 0 <= gy < lk_l.shape[0]:
                        gap_vals.append(float(lk_l[gy, gx]))
                if ring_hits >= 10 and ring_vals and gap_vals and (float(np.mean(ring_vals)) - float(np.mean(gap_vals)) >= 0.25):
                    banned_bullseye = True
                    break
            if banned_bullseye:
                break

    # 7. Banned #6: Vanilla full-body red damage flash in GAMEPLAY_TARGET_ROI
    # Strictly inside outer 8% edge vignette so dark arterial blood vignette (#7A161E) is never confused.
    cv_rgb = _crop_np(arr, GAMEPLAY_TARGET_ROI)
    _, _, cv_v = rgb_to_hsv_np(cv_rgb)
    r_flash = (
        (cv_rgb[..., 0] >= 0.45)
        & ((cv_rgb[..., 0] - cv_rgb[..., 1]) >= 0.12)
        & ((cv_rgb[..., 0] - cv_rgb[..., 2]) >= 0.12)
        & (cv_v >= 0.45)
    )
    flash_comps = _connected_components_stats(r_flash[::2, ::2])
    max_flash_area = max((c["area"] * 4 for c in flash_comps), default=0)
    banned_red_flash = max_flash_area >= int(0.010 * h * w)

    failures: List[str] = []
    if not palette_ok:
        failures.append(f"palette(mean_S={mean_hud_s:.3f}, token_cov={token_cov:.3f})")
    if banned_neon_ribbon:
        failures.append(f"banned_neon_ribbon(area={max_ribbon_area}, diag={max_ribbon_diag:.1f})")
    if banned_rainbow_hud:
        failures.append(f"banned_rainbow_hud(neon_frac={neon_hud_frac:.4f}, buckets={vivid_buckets})")
    if digit_cluster_found:
        failures.append(f"banned_floating_numbers(count={len(digit_boxes)})")
    if banned_chat_dps:
        failures.append("banned_chat_dps")
    if banned_bullseye:
        failures.append("banned_white_bullseye")
    if banned_red_flash:
        failures.append(f"banned_vanilla_red_flash(area={max_flash_area})")

    return RubricCheckResult(
        check_id="palette_and_banned_artifacts",
        passed=len(failures) == 0,
        detail="OK" if not failures else "; ".join(failures),
        metrics={
            "mean_hud_s": round(mean_hud_s, 4),
            "token_cov": round(token_cov, 4),
            "banned_neon_ribbon": banned_neon_ribbon,
            "banned_rainbow_hud": banned_rainbow_hud,
            "banned_floating_numbers": digit_cluster_found,
            "banned_chat_dps": banned_chat_dps,
            "banned_white_bullseye": banned_bullseye,
            "banned_vanilla_red_flash": banned_red_flash,
        },
    )


def check_hud_auto_fade(
    out_of_combat_img: Union[Path, str, Image.Image],
    in_combat_img: Optional[Union[Path, str, Image.Image]] = None,
) -> RubricCheckResult:
    def _active_fraction(im: Union[Path, str, Image.Image]) -> float:
        _, arr = _load_rgb_np(im)
        ih, iw = arr.shape[:2]
        scale = min(ih, iw) / 720.0
        hud_rgb = _crop_np(arr, HUD_CLUSTER_ROI)
        _, hs, hv = rgb_to_hsv_np(hud_rgb)
        edges = sobel_edges_np(rgb_to_luma_np(hud_rgb))
        pm = _palette_masks(hud_rgb)
        dark_hud = (hv <= 0.145) & (hs <= 0.30)
        near_dark = _dilate_mask(dark_hud, max(4, int(round(12.0 * scale))))
        colored = (
            pm["ARTERIAL_CRIMSON"]
            | pm["SILVER_BLUE_STEEL"]
            | ((pm["DRY_AMBER"] | pm["BRASS"]) & near_dark)
        )
        return float(np.mean((edges > 0.10) & colored)) + 0.5 * float(np.mean(colored))

    out_frac = _active_fraction(out_of_combat_img)
    if in_combat_img is not None:
        in_frac = max(1e-5, _active_fraction(in_combat_img))
        ratio = out_frac / in_frac
        passed = ratio <= 0.45
        detail = f"out_active={out_frac:.4f}, in_active={in_frac:.4f}, ratio={ratio:.3f}"
        metrics = {"out_active": round(out_frac, 4), "in_active": round(in_frac, 4), "ratio": round(ratio, 3)}
    else:
        passed = out_frac <= 0.015
        detail = f"out_active={out_frac:.4f}"
        metrics = {"out_active": round(out_frac, 4)}
    return RubricCheckResult("hud_auto_fade", passed, detail, metrics)


def check_hairline_and_cold_lines(img: Union[Path, str, Image.Image]) -> RubricCheckResult:
    _, arr = _load_rgb_np(img)
    h, w = arr.shape[:2]
    scale = min(h, w) / 720.0
    hud_rgb = _crop_np(arr, HUD_CLUSTER_ROI)
    pm = _palette_masks(hud_rgb)
    silver_frac = float(np.mean(pm["SILVER_BLUE_STEEL"]))

    max_frame_run = max(4, int(round(14.0 * scale)))
    max_allowed = 2.5 * scale
    req_span = max(3, int(round(4.0 * scale)))
    step = max(1, int(round(2.0 * scale)))

    all_runs: List[int] = []
    comp_ok = True

    for roi in (HUD_LEFT_BARS_ROI, HUD_RIGHT_BARS_ROI):
        sub_rgb = _crop_np(arr, roi)
        _, sub_s, sub_v = rgb_to_hsv_np(sub_rgb)
        pm_sub = _palette_masks(sub_rgb)
        dark_bar_bg = (sub_v <= 0.16) & (sub_s <= 0.34)
        warm_fill = pm_sub["ARTERIAL_CRIMSON"] | (pm_sub["DRY_AMBER"] & (~pm_sub["BRASS"]))
        cold_border = pm_sub["SILVER_BLUE_STEEL"] | pm_sub["ASHEN_GRAY"]
        metal_border = pm_sub["BRASS"] | pm_sub["PARCHMENT"] | (pm_sub["IRON"] & (sub_v >= 0.165))
        border_cand = metal_border | cold_border

        sb_mask = pm_sub["SILVER_BLUE_STEEL"]
        sb_interior = _open_kxk(sb_mask, int(max_allowed) + 1)
        comp_seed = dark_bar_bg | warm_fill | sb_mask
        core_raw = dark_bar_bg | warm_fill | sb_interior
        bh, bw = sub_rgb.shape[:2]
        min_area = max(16, int(round(30.0 * scale * scale)))
        max_bar_h = max(44, int(round(56.0 * scale)))
        bar_comps = []
        for c in _connected_components_stats(comp_seed):
            cw_c = c["max_x"] - c["min_x"] + 1
            ch_c = c["max_y"] - c["min_y"] + 1
            if cw_c >= 0.25 * bw and ch_c <= max_bar_h and c["area"] >= min_area:
                bar_comps.append(c)
        had_bar_comps = bool(bar_comps)
        core_mask = np.zeros_like(core_raw)
        if bar_comps:
            for c in bar_comps:
                core_mask[c["min_y"] : c["max_y"] + 1, c["min_x"] : c["max_x"] + 1] |= core_raw[
                    c["min_y"] : c["max_y"] + 1, c["min_x"] : c["max_x"] + 1
                ]
        else:
            core_mask = core_raw
            bar_comps = [{"min_x": 0, "max_x": bw - 1, "min_y": 0, "max_y": bh - 1, "area": int(np.sum(core_raw))}]

        comp_runs: Dict[int, List[int]] = {idx: [] for idx in range(len(bar_comps))}

        def _find_comp(r: int, c_col: int) -> int:
            for idx, bc in enumerate(bar_comps):
                if bc["min_y"] <= r <= bc["max_y"] and bc["min_x"] <= c_col <= bc["max_x"]:
                    return idx
            return 0

        def _scan_line(
            axis: str,
            line_idx: int,
            line_rgb: np.ndarray,
            line_cand: np.ndarray,
            line_metal: np.ndarray,
            line_cold: np.ndarray,
            line_core: np.ndarray,
            line_dark: np.ndarray,
        ) -> None:
            n = len(line_cand)
            cold_sandwiched = np.zeros(n, dtype=bool)
            k = 0
            while k < n:
                if not line_cold[k]:
                    k += 1
                    continue
                k2 = k + 1
                while k2 < n and line_cold[k2]:
                    k2 += 1
                l_core = (k > 0) and bool(line_core[k - 1])
                r_core = (k2 < n) and bool(line_core[k2])
                l_met = (k > 0) and bool(line_metal[k - 1])
                r_met = (k2 < n) and bool(line_metal[k2])
                if (l_core and r_core) or (l_met and r_met):
                    cold_sandwiched[k:k2] = True
                k = k2

            i = 0
            while i < n:
                if not line_cand[i]:
                    i += 1
                    continue
                seed = line_rgb[i]
                j = i + 1
                while j < n and line_cand[j]:
                    if np.max(np.abs(line_rgb[j] - line_rgb[j - 1])) > 0.08 or np.max(np.abs(line_rgb[j] - seed)) > 0.10:
                        break
                    j += 1
                rl = j - i
                if 1 <= rl <= max_frame_run:
                    left_core = (i > 0) and bool(line_core[i - 1])
                    right_core = (j < n) and bool(line_core[j])
                    left_dark = (i > 0) and bool(line_dark[i - 1])
                    right_dark = (j < n) and bool(line_dark[j])
                    is_metal_run = bool(np.any(line_metal[i:j]))
                    valid = (
                        ((left_core ^ right_core) or ((left_core or right_core) and not (left_dark and right_dark)))
                        if is_metal_run
                        else (not np.any(cold_sandwiched[i:j]) and (left_core ^ right_core))
                    )
                    if valid:
                        keep = True
                        if rl > max_allowed:
                            mid = (i + j) // 2
                            span = 1
                            if axis == "V":
                                for dc in range(1, req_span + 1):
                                    if line_idx - dc >= 0 and np.max(np.abs(sub_rgb[mid, line_idx - dc] - seed)) <= 0.10:
                                        span += 1
                                    else:
                                        break
                                for dc in range(1, req_span + 1):
                                    if line_idx + dc < bw and np.max(np.abs(sub_rgb[mid, line_idx + dc] - seed)) <= 0.10:
                                        span += 1
                                    else:
                                        break
                            else:
                                for dr in range(1, req_span + 1):
                                    if line_idx - dr >= 0 and np.max(np.abs(sub_rgb[line_idx - dr, mid] - seed)) <= 0.10:
                                        span += 1
                                    else:
                                        break
                                for dr in range(1, req_span + 1):
                                    if line_idx + dr < bh and np.max(np.abs(sub_rgb[line_idx + dr, mid] - seed)) <= 0.10:
                                        span += 1
                                    else:
                                        break
                            if span < req_span:
                                keep = False
                        if keep:
                            adj_pos = (i - 1) if left_core else j
                            cr, cc = (adj_pos, line_idx) if axis == "V" else (line_idx, adj_pos)
                            comp_runs[_find_comp(cr, cc)].append(rl)
                i = j

        for col in range(0, bw, step):
            _scan_line(
                "V",
                col,
                sub_rgb[:, col],
                border_cand[:, col],
                metal_border[:, col],
                cold_border[:, col],
                core_mask[:, col],
                dark_bar_bg[:, col],
            )
        for row in range(0, bh, step):
            _scan_line(
                "H",
                row,
                sub_rgb[row, :],
                border_cand[row, :],
                metal_border[row, :],
                cold_border[row, :],
                core_mask[row, :],
                dark_bar_bg[row, :],
            )

        for idx, rlist in comp_runs.items():
            bc = bar_comps[idx]
            if len(rlist) >= 8:
                if float(np.median(rlist)) > max_allowed or float(np.percentile(rlist, 90)) > max_allowed:
                    comp_ok = False
            elif had_bar_comps and bc["area"] > 0:
                sb_area = int(np.sum(sb_mask[bc["min_y"] : bc["max_y"] + 1, bc["min_x"] : bc["max_x"] + 1]))
                if (sb_area / float(bc["area"])) >= 0.50 and len(rlist) < 4:
                    comp_ok = False
            all_runs.extend(rlist)

    median_stroke = float(np.median(all_runs)) if all_runs else 0.0
    p90_stroke = float(np.percentile(all_runs, 90)) if all_runs else 0.0
    passed = (
        (silver_frac >= 0.002)
        and (len(all_runs) >= 10)
        and comp_ok
        and (median_stroke <= max_allowed)
        and (p90_stroke <= max_allowed)
    )
    return RubricCheckResult(
        check_id="hairline_and_cold_lines",
        passed=passed,
        detail=(
            f"silver_blue={silver_frac:.4f}, median_stroke={median_stroke:.2f}px, "
            f"p90_stroke={p90_stroke:.2f}px, samples={len(all_runs)}, comp_ok={comp_ok}"
        ),
        metrics={
            "silver_blue_frac": round(silver_frac, 4),
            "median_stroke_px": round(median_stroke, 2),
            "p90_stroke_px": round(p90_stroke, 2),
            "comp_ok": comp_ok,
        },
    )


def check_defense_shatter_state(
    exhausted_img: Union[Path, str, Image.Image],
    baseline_img: Optional[Union[Path, str, Image.Image]] = None,
) -> RubricCheckResult:
    _, arr = _load_rgb_np(exhausted_img)
    h, w = arr.shape[:2]
    yy, xx = np.mgrid[0:h, 0:w]
    xn = xx / float(w)
    yn = yy / float(h)
    outer_border = (xn < 0.08) | (xn > 0.92) | (yn < 0.08) | (yn > 0.92)
    in_hud = (xn >= HUD_CLUSTER_ROI[0]) & (xn <= HUD_CLUSTER_ROI[2]) & (yn >= HUD_CLUSTER_ROI[1]) & (yn <= HUD_CLUSTER_ROI[3])
    in_hotbar = (xn >= HOTBAR_ROI[0]) & (xn <= HOTBAR_ROI[2]) & (yn >= HOTBAR_ROI[1]) & (yn <= HOTBAR_ROI[3])
    vignette_mask = outer_border & (~in_hud) & (~in_hotbar)

    dark_crimson = (
        (arr[..., 0] >= 0.22)
        & (arr[..., 0] <= 0.62)
        & (arr[..., 0] > 1.75 * arr[..., 1])
        & (arr[..., 0] > 1.75 * arr[..., 2])
    )
    edge_crimson = float(np.mean(dark_crimson[vignette_mask])) if np.any(vignette_mask) else 0.0
    center_crimson = float(np.mean(_crop_np(dark_crimson, CENTER_VIEWPORT_ROI)))

    def _defense_band_crack_metrics(img_arr: np.ndarray) -> Tuple[int, int, float]:
        right_rgb = _crop_np(img_arr, HUD_RIGHT_BARS_ROI)
        right_luma = rgb_to_luma_np(right_rgb)
        rh = right_luma.shape[0]
        def_band = right_luma[int(0.08 * rh) : max(int(0.08 * rh) + 2, int(0.50 * rh)), :]
        max_trans = 0
        max_segs = 0
        for r_idx in range(def_band.shape[0]):
            row_hi = def_band[r_idx] >= 0.45
            trans = int(np.sum(row_hi[1:] != row_hi[:-1]))
            if trans > max_trans:
                max_trans = trans
            padded = np.concatenate(([False], row_hi, [False]))
            diffs = np.flatnonzero(padded[1:] != padded[:-1])
            segs = len(diffs) // 2
            if segs > max_segs:
                max_segs = segs
        dx_energy = float(np.mean(np.abs(def_band[:, 2:] - def_band[:, :-2]) > 0.14)) if def_band.shape[1] > 2 else 0.0
        return max_trans, max_segs, dx_energy

    baseline_edge = 0.0
    base_transitions = 0
    base_dx_energy = 0.0
    if baseline_img is not None:
        _, b_arr = _load_rgb_np(baseline_img)
        b_crimson = (
            (b_arr[..., 0] >= 0.22)
            & (b_arr[..., 0] <= 0.62)
            & (b_arr[..., 0] > 1.75 * b_arr[..., 1])
            & (b_arr[..., 0] > 1.75 * b_arr[..., 2])
        )
        baseline_edge = float(np.mean(b_crimson[vignette_mask])) if np.any(vignette_mask) else 0.0
        base_transitions, _, base_dx_energy = _defense_band_crack_metrics(b_arr)

    max_transitions, max_bright_segs, crack_dx_energy = _defense_band_crack_metrics(arr)
    rupture_ok = (
        max_transitions >= 12
        and max_bright_segs >= 5
        and crack_dx_energy >= 0.06
        and (
            baseline_img is None
            or (max_transitions >= base_transitions + 4 and crack_dx_energy >= base_dx_energy + 0.025)
        )
    )

    passed = (
        edge_crimson >= 0.030
        and edge_crimson >= 2.5 * max(1e-4, center_crimson)
        and (baseline_img is None or edge_crimson >= 2.5 * max(1e-4, baseline_edge))
        and rupture_ok
    )
    return RubricCheckResult(
        check_id="defense_shatter_state",
        passed=passed,
        detail=(
            f"edge_crimson={edge_crimson:.4f}, center_crimson={center_crimson:.4f}, "
            f"rupture_transitions={max_transitions}, bright_segs={max_bright_segs}, dx_crack_energy={crack_dx_energy:.4f}"
        ),
        metrics={
            "edge_crimson": round(edge_crimson, 4),
            "center_crimson": round(center_crimson, 4),
            "rupture_transitions": max_transitions,
            "bright_segs": max_bright_segs,
            "dx_crack_energy": round(crack_dx_energy, 4),
        },
    )


def check_gear_and_buffer(
    active_img: Union[Path, str, Image.Image],
    buffered_img: Union[Path, str, Image.Image],
) -> RubricCheckResult:
    _, a_arr = _load_rgb_np(active_img)
    _, b_arr = _load_rgb_np(buffered_img)
    dial_a = _crop_np(a_arr, HUD_CENTER_DIAL_ROI)
    dial_b = _crop_np(b_arr, HUD_CENTER_DIAL_ROI)
    diff = np.max(np.abs(dial_a - dial_b), axis=-1)
    changed_frac = float(np.mean(diff >= 0.15))

    pm_a = _palette_masks(dial_a)
    notches_mask = pm_a["BRASS"] | pm_a["SILVER_BLUE_STEEL"]
    notch_comps = _connected_components_stats(notches_mask)
    notch_count = sum(1 for c in notch_comps if c["area"] >= 4)

    passed = (notch_count >= 3) and (changed_frac >= 0.015)
    return RubricCheckResult(
        check_id="gear_and_buffer",
        passed=passed,
        detail=f"notch_clusters={notch_count}, buffer_changed_frac={changed_frac:.4f}",
        metrics={"notch_clusters": notch_count, "buffer_changed_frac": round(changed_frac, 4)},
    )


def check_pve_telegraph_grayscale(
    telegraph_imgs_by_tier: Dict[str, Union[Path, str, Image.Image]],
    progress_pair: Optional[Tuple[Union[Path, str, Image.Image], Union[Path, str, Image.Image]]] = None,
) -> RubricCheckResult:
    if len(telegraph_imgs_by_tier) < 2:
        return RubricCheckResult("pve_telegraph_grayscale", False, "Need >= 2 parry tiers")

    tier_masks: Dict[str, np.ndarray] = {}
    tier_hists: Dict[str, np.ndarray] = {}
    contour_ok = True
    coherent_ok = True
    contrast_vals: List[float] = []
    min_coherent_ratio = 1.0

    for tier_name, src in telegraph_imgs_by_tier.items():
        _, arr = _load_rgb_np(src)
        h, w = arr.shape[:2]
        scale = min(h, w) / 720.0
        roi_rgb = _crop_np(arr, TELEGRAPH_ROI)
        luma = rgb_to_luma_np(roi_rgb)
        edges = sobel_edges_np(luma)
        contour_frac = float(np.mean(edges >= (28.0 / 255.0)))
        min_contour_frac = 0.008 / max(1.0, scale)
        if contour_frac < min_contour_frac or contour_frac > 0.50:
            contour_ok = False

        # Normalize bright/dark symbol mask relative to median local background
        med_l = float(np.median(luma))
        pos_sym = (luma - med_l) >= (25.0 / 255.0)
        neg_sym = (med_l - luma) >= (25.0 / 255.0)
        sym_mask = pos_sym | neg_sym

        # Spatial coherence guard rejecting 1x1 and 2x2/3x3 random salt-and-pepper RGB noise
        coherent_mask = _erode2x2(pos_sym) | _erode2x2(neg_sym)
        sym_count = int(np.sum(sym_mask))
        coh_ratio = float(np.sum(coherent_mask)) / max(1, sym_count)
        min_coherent_ratio = min(min_coherent_ratio, coh_ratio)

        sym_comps = _connected_components_stats(sym_mask)
        min_comp_area = max(36, int(round(48.0 * scale * scale)))
        large_area = sum(c["area"] for c in sym_comps if c["area"] >= min_comp_area)
        max_comp_area = max((c["area"] for c in sym_comps), default=0)
        comp_cov = float(large_area) / max(1, sym_count)
        if (
            coh_ratio < 0.15
            or float(np.mean(coherent_mask)) < (0.002 / max(1.0, scale))
            or comp_cov < 0.55
            or max_comp_area < max(64, int(round(120.0 * scale * scale)))
        ):
            coherent_ok = False

        if np.any(sym_mask):
            contrast = float(np.mean(np.abs(luma[sym_mask] - med_l)) * 255.0)
        else:
            contrast = 0.0
        contrast_vals.append(contrast)

        # Crop to bounding box of sym_mask and resize to 64x64 for structural & orientation comparison
        ys, xs = np.where(sym_mask)
        if ys.size == 0:
            norm_mask = np.zeros((64, 64), dtype=bool)
            norm_luma = np.zeros((64, 64), dtype=np.float32)
        else:
            y0, y1 = int(ys.min()), int(ys.max()) + 1
            x0, x1 = int(xs.min()), int(xs.max()) + 1
            crop = (sym_mask[y0:y1, x0:x1].astype(np.uint8) * 255)
            pil_crop = Image.fromarray(crop, mode="L").resize((64, 64), Image.Resampling.NEAREST)
            norm_mask = np.asarray(pil_crop) > 127
            luma_crop = (np.clip(luma[y0:y1, x0:x1], 0.0, 1.0) * 255.0).astype(np.uint8)
            norm_luma = np.asarray(Image.fromarray(luma_crop, mode="L").resize((64, 64), Image.Resampling.BILINEAR), dtype=np.float32) / 255.0
        tier_masks[tier_name] = norm_mask

        # 8-orientation x 4x4 spatial grid gradient histogram
        gx = np.zeros_like(norm_luma)
        gy = np.zeros_like(norm_luma)
        gx[:, 1:-1] = norm_luma[:, 2:] - norm_luma[:, :-2]
        gy[1:-1, :] = norm_luma[2:, :] - norm_luma[:-2, :]
        mag = np.hypot(gx, gy)
        ang = (np.degrees(np.arctan2(gy, gx)) + 180.0) % 180.0  # unsigned [0..180)
        hist = np.zeros((4, 4, 8), dtype=np.float32)
        for bi in range(4):
            for bj in range(4):
                m_cell = mag[bi * 16 : (bi + 1) * 16, bj * 16 : (bj + 1) * 16]
                a_cell = ang[bi * 16 : (bi + 1) * 16, bj * 16 : (bj + 1) * 16]
                active = m_cell > 0.08
                if np.any(active):
                    bins = np.clip((a_cell[active] / 22.5).astype(np.int32), 0, 7)
                    np.add.at(hist[bi, bj], bins, m_cell[active])
        total_m = float(np.sum(hist))
        if total_m > 1e-6:
            hist /= total_m
        tier_hists[tier_name] = hist.ravel()

    min_pair_diff = 1.0
    min_pair_hist_l1 = 2.0
    names = sorted(tier_masks.keys())
    for i in range(len(names)):
        for j in range(i + 1, len(names)):
            ma = tier_masks[names[i]]
            mb = tier_masks[names[j]]
            inter = float(np.sum(ma & mb))
            union = float(np.sum(ma | mb))
            diff = 1.0 - (inter / max(1.0, union))
            hist_l1 = float(np.sum(np.abs(tier_hists[names[i]] - tier_hists[names[j]])))
            if diff < min_pair_diff:
                min_pair_diff = diff
            if hist_l1 < min_pair_hist_l1:
                min_pair_hist_l1 = hist_l1

    progress_ok = True
    fill_delta = 0.0
    if progress_pair is not None:
        _, e_arr = _load_rgb_np(progress_pair[0])
        _, l_arr = _load_rgb_np(progress_pair[1])
        e_luma = rgb_to_luma_np(_crop_np(e_arr, TELEGRAPH_ROI))
        l_luma = rgb_to_luma_np(_crop_np(l_arr, TELEGRAPH_ROI))
        e_fill = float(np.mean(np.abs(e_luma - float(np.median(e_luma))) >= (20.0 / 255.0)))
        l_fill = float(np.mean(np.abs(l_luma - float(np.median(l_luma))) >= (20.0 / 255.0)))
        fill_delta = l_fill - e_fill
        progress_ok = fill_delta >= 0.02

    min_contrast = min(contrast_vals) if contrast_vals else 0.0
    shape_distinguishable = (min_pair_diff >= 0.20) or (min_pair_hist_l1 >= 0.22)
    passed = contour_ok and coherent_ok and (min_contrast >= 25.0) and shape_distinguishable and progress_ok
    return RubricCheckResult(
        check_id="pve_telegraph_grayscale",
        passed=passed,
        detail=(
            f"contour_ok={contour_ok}, coherent_ok={coherent_ok} (min_coh={min_coherent_ratio:.3f}), "
            f"min_L_contrast={min_contrast:.1f}, min_pair_shape_diff={min_pair_diff:.3f}, "
            f"min_hist_L1={min_pair_hist_l1:.3f}, fill_delta={fill_delta:.4f}"
        ),
        metrics={
            "contour_ok": contour_ok,
            "coherent_ok": coherent_ok,
            "min_coherent_ratio": round(min_coherent_ratio, 4),
            "min_contrast_L": round(min_contrast, 2),
            "min_pair_diff": round(min_pair_diff, 3),
            "min_hist_l1": round(min_pair_hist_l1, 3),
            "fill_delta": round(fill_delta, 4),
        },
    )


def check_v1_menu_separation(
    menu_open_img: Union[Path, str, Image.Image],
    menu_closed_img: Union[Path, str, Image.Image],
    closed_high_insight_img: Optional[Union[Path, str, Image.Image]] = None,
) -> RubricCheckResult:
    _, open_arr = _load_rgb_np(menu_open_img)
    _, closed_arr = _load_rgb_np(menu_closed_img)

    open_menu_roi = _crop_np(open_arr, MENU_OVERLAY_ROI)
    pm_open = _palette_masks(open_menu_roi)
    open_parchment = float(np.mean(pm_open["PARCHMENT"]))
    open_iron = float(np.mean(pm_open["IRON"]))

    closed_menu_roi = _crop_np(closed_arr, MENU_OVERLAY_ROI)
    pm_closed = _palette_masks(closed_menu_roi)
    closed_parchment = float(np.mean(pm_closed["PARCHMENT"]))

    insight_diff = 0.0
    insight_ok = True
    if closed_high_insight_img is not None:
        _, hi_arr = _load_rgb_np(closed_high_insight_img)
        hi_menu_roi = _crop_np(hi_arr, MENU_OVERLAY_ROI)
        hi_parchment = float(np.mean(_palette_masks(hi_menu_roi)["PARCHMENT"]))
        hud_diff = float(np.mean(np.max(np.abs(_crop_np(hi_arr, HUD_CLUSTER_ROI) - _crop_np(closed_arr, HUD_CLUSTER_ROI)), axis=-1) >= 0.12))
        insight_diff = hud_diff
        insight_ok = (hi_parchment <= 0.025) and (hud_diff >= 0.005)

    passed = (open_parchment >= 0.14) and (open_iron >= 0.04) and (closed_parchment <= 0.025) and insight_ok
    return RubricCheckResult(
        check_id="v1_menu_separation",
        passed=passed,
        detail=(
            f"open_parchment={open_parchment:.3f}, open_iron={open_iron:.3f}, "
            f"closed_parchment={closed_parchment:.3f}, insight_hud_diff={insight_diff:.4f}"
        ),
        metrics={
            "open_parchment": round(open_parchment, 4),
            "open_iron": round(open_iron, 4),
            "closed_parchment": round(closed_parchment, 4),
            "insight_hud_diff": round(insight_diff, 4),
        },
    )


# ---------------------------------------------------------------------------
# High-Level Scenario Evaluator
# ---------------------------------------------------------------------------

def evaluate_visual_rubric(
    *,
    scenario_id: str,
    image_path: Union[Path, str, Image.Image],
    expected_profile: Dict[str, Any],
) -> RubricReport:
    im, _ = _load_rgb_np(image_path)
    checks: List[RubricCheckResult] = []
    mode = expected_profile.get("mode", "in_combat")

    if mode == "in_combat":
        checks.append(check_hud_layout_and_silhouette(im))
        checks.append(check_palette_and_banned_artifacts(im))
        checks.append(check_hairline_and_cold_lines(im))
    elif mode == "out_of_combat":
        checks.append(check_palette_and_banned_artifacts(im, require_hud_tokens=False))
        checks.append(check_hud_auto_fade(im, expected_profile.get("baseline_in_combat")))
    elif mode == "defense_shatter":
        checks.append(check_palette_and_banned_artifacts(im))
        checks.append(check_defense_shatter_state(im, expected_profile.get("baseline_img")))
    elif mode == "gear_buffer":
        checks.append(check_palette_and_banned_artifacts(im))
        checks.append(check_gear_and_buffer(expected_profile["active_img"], im))
    elif mode == "telegraph_grayscale":
        checks.append(
            check_pve_telegraph_grayscale(
                expected_profile["telegraphs_by_tier"],
                expected_profile.get("progress_pair"),
            )
        )
    elif mode == "v1_menu_separation":
        checks.append(
            check_v1_menu_separation(
                im,
                expected_profile["menu_closed_img"],
                expected_profile.get("closed_high_insight_img"),
            )
        )
    else:
        checks.append(check_palette_and_banned_artifacts(im))

    failed = tuple(c.check_id for c in checks if not c.passed)
    passed = len(failed) == 0
    return RubricReport(
        scenario_id=scenario_id,
        passed=passed,
        checks=tuple(checks),
        failed_checks=failed,
        image_size=im.size,
        detail="All rubric checks passed" if passed else f"Failed checks: {', '.join(failed)}",
    )


# ---------------------------------------------------------------------------
# Minimal 5x7 Pixel Font + Deterministic 1152x720 Synthetic Fixtures
# ---------------------------------------------------------------------------

_FONT_5X7: Dict[str, Tuple[str, ...]] = {
    "0": ("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
    "1": ("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
    "2": ("01110", "10001", "00001", "00110", "01000", "10000", "11111"),
    "4": ("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
    "6": ("01110", "10000", "11110", "10001", "10001", "10001", "01110"),
    ".": ("00000", "00000", "00000", "00000", "00000", "01100", "01100"),
    "[": ("01110", "01000", "01000", "01000", "01000", "01000", "01110"),
    "]": ("01110", "00010", "00010", "00010", "00010", "00010", "01110"),
    "/": ("00001", "00010", "00100", "00100", "01000", "10000", "00000"),
    "D": ("11110", "10001", "10001", "10001", "10001", "10001", "11110"),
    "P": ("11110", "10001", "10001", "11110", "10000", "10000", "10000"),
    "S": ("01111", "10000", "10000", "01110", "00001", "00001", "11110"),
    "s": ("00000", "01111", "10000", "01110", "00001", "11110", "00000"),
    " ": ("00000", "00000", "00000", "00000", "00000", "00000", "00000"),
}


def _draw_pixel_text(
    draw: ImageDraw.ImageDraw,
    x: int,
    y: int,
    text: str,
    fill: Tuple[int, int, int],
    scale: int = 3,
    shadow: Optional[Tuple[int, int, int]] = (10, 10, 12),
) -> None:
    cx = x
    for ch in text:
        glyph = _FONT_5X7.get(ch, _FONT_5X7[" "])
        for ry, row in enumerate(glyph):
            for rx, bit in enumerate(row):
                if bit == "1":
                    px = cx + rx * scale
                    py = y + ry * scale
                    if shadow is not None:
                        draw.rectangle([px + 2, py + 2, px + scale + 1, py + scale + 1], fill=shadow)
                    draw.rectangle([px, py, px + scale - 1, py + scale - 1], fill=fill)
        cx += 6 * scale


def _base_courtyard_canvas(w: int = 1152, h: int = 720) -> Image.Image:
    # Deterministic stone courtyard scene with subtle gradient + masonry lines (no pure flat block)
    yy, xx = np.mgrid[0:h, 0:w]
    sky_mask = yy < int(h * 0.42)
    base = np.zeros((h, w, 3), dtype=np.uint8)
    # Cool overcast slate sky (distinct from #16181C UI panels)
    base[sky_mask, 0] = np.clip(74 + (yy[sky_mask] * 18) // max(1, int(h * 0.42)), 0, 255)
    base[sky_mask, 1] = np.clip(82 + (yy[sky_mask] * 18) // max(1, int(h * 0.42)), 0, 255)
    base[sky_mask, 2] = np.clip(94 + (yy[sky_mask] * 20) // max(1, int(h * 0.42)), 0, 255)
    # Courtyard flagstone floor (slate stone V ~ 0.30..0.38 with subtle grain so it is distinct from #16181C UI panels)
    floor = ~sky_mask
    checker = ((xx // 48) + (yy // 36)) % 2
    grain = ((xx * 13 + yy * 7) % 11) - 5
    base[floor, 0] = np.clip(np.where(checker[floor] == 0, 76, 88) + grain[floor], 0, 255)
    base[floor, 1] = np.clip(np.where(checker[floor] == 0, 80, 92) + grain[floor], 0, 255)
    base[floor, 2] = np.clip(np.where(checker[floor] == 0, 86, 98) + grain[floor], 0, 255)

    img = Image.fromarray(base, mode="RGB")
    draw = ImageDraw.Draw(img)

    # Distant stone battlements
    draw.rectangle([80, 190, 260, 305], fill=(44, 47, 53))
    draw.rectangle([760, 175, 1040, 305], fill=(42, 45, 51))
    # Opponent articulated silhouette (in OPPONENT_SILHOUETTE_ROI)
    draw.ellipse([365, 210, 405, 250], fill=(24, 26, 30), outline=(92, 95, 102))
    draw.polygon([(355, 252), (415, 252), (406, 342), (364, 342)], fill=(26, 28, 34), outline=(110, 91, 55))
    draw.line([(355, 260), (322, 315)], fill=(30, 32, 38), width=12)
    draw.line([(415, 260), (455, 295)], fill=(30, 32, 38), width=12)
    draw.line([(372, 342), (354, 430)], fill=(22, 24, 28), width=14)
    draw.line([(398, 342), (422, 430)], fill=(22, 24, 28), width=14)

    # 3rd-person player articulated silhouette (in PLAYER_SILHOUETTE_ROI)
    draw.ellipse([545, 332, 595, 380], fill=(22, 24, 28), outline=(122, 125, 130))
    draw.polygon([(525, 382), (615, 382), (602, 472), (538, 472)], fill=(28, 31, 37), outline=(158, 134, 84))
    draw.line([(525, 392), (482, 442)], fill=(24, 26, 31), width=15)
    draw.line([(615, 392), (668, 428)], fill=(24, 26, 31), width=15)
    draw.line([(552, 472), (532, 535)], fill=(22, 24, 28), width=16)
    draw.line([(588, 472), (618, 535)], fill=(22, 24, 28), width=16)
    # Slim steel blade with 2px silver glint & subtle air refraction streak
    draw.line([(668, 428), (772, 348)], fill=(122, 125, 130), width=3)
    draw.line([(740, 372), (772, 348)], fill=(196, 217, 232), width=2)
    draw.line([(718, 385), (762, 352)], fill=(143, 174, 196), width=1)
    return img


def _draw_compliant_hud(
    img: Image.Image,
    *,
    faded: bool = False,
    buffered: bool = False,
    shattered: bool = False,
    high_insight_callout: bool = False,
) -> Image.Image:
    out = img.copy()
    draw = ImageDraw.Draw(out)

    if faded:
        # Subtle low-contrast ghost outline (< 25% visibility)
        draw.rectangle([296, 558, 508, 632], outline=(62, 65, 70), width=1)
        draw.rectangle([644, 558, 856, 632], outline=(62, 65, 70), width=1)
        draw.ellipse([540, 550, 612, 622], outline=(64, 66, 72), width=1)
        return out

    # Left cluster: Hairline iron + weathered brass frames, crimson HP + dry amber stamina
    draw.rectangle([295, 556, 510, 586], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
    draw.rectangle([298, 559, 472, 583], fill=(122, 22, 30))
    draw.rectangle([295, 596, 510, 622], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
    draw.rectangle([298, 599, 446, 619], fill=(176, 125, 56))

    # Center dial: Forged notches (0..3) + optional ~0.2s buffer marker
    draw.ellipse([534, 546, 618, 630], fill=(22, 24, 28), outline=(158, 134, 84), width=1)
    draw.ellipse([548, 560, 604, 616], fill=(28, 30, 36), outline=(122, 125, 130), width=1)
    notch_coords = [(538, 582, 546, 590), (549, 554, 557, 562), (572, 548, 580, 556), (595, 554, 603, 562)]
    for idx, box in enumerate(notch_coords):
        color = (158, 134, 84) if idx <= 2 else (143, 174, 196)
        draw.rectangle(box, fill=color)
    if buffered:
        # Distinct secondary buffered target tier indicator on notch 3
        draw.rectangle([591, 550, 609, 568], fill=(196, 217, 232), outline=(216, 207, 190), width=1)
        draw.arc([538, 550, 614, 626], start=300, end=20, fill=(196, 217, 232), width=2)

    # Right cluster: Cold silver-blue steel Unified Defense + Ashen Stagger
    draw.rectangle([642, 556, 857, 586], fill=(22, 24, 28), outline=(143, 174, 196), width=1)
    if not shattered:
        draw.rectangle([645, 559, 822, 583], fill=(143, 174, 196))
        draw.line([(645, 571), (822, 571)], fill=(196, 217, 232), width=1)
    else:
        # Fractured segments + diagonal shatter cracks
        for seg_x in range(648, 848, 22):
            draw.rectangle([seg_x, 562, seg_x + 10, 580], fill=(143, 174, 196))
            draw.line([(seg_x + 10, 558), (seg_x + 18, 584)], fill=(196, 217, 232), width=1)

    draw.rectangle([642, 596, 857, 622], fill=(22, 24, 28), outline=(122, 125, 130), width=1)
    draw.rectangle([645, 599, 738, 619], fill=(122, 125, 130))

    if high_insight_callout:
        # Minimal scientist insight callout tag inside HUD margin
        draw.rectangle([740, 540, 855, 553], fill=(22, 24, 28), outline=(196, 217, 232), width=1)
        draw.rectangle([744, 544, 838, 549], fill=(216, 207, 190))

    # Subtle 9-slot hotbar hairline
    for i in range(9):
        hx = 396 + i * 40
        draw.rectangle([hx, 662, hx + 36, 698], fill=(22, 24, 28), outline=(42, 45, 52), width=1)

    if shattered:
        # Dark arterial crimson outer-8% edge vignette (V <= 0.48)
        for t in range(38):
            shade = max(65, 132 - t * 2)
            col = (shade, 14, 18)
            draw.rectangle([t, t, 1151 - t, 719 - t], outline=col)

    return out


def _draw_telegraph_scene(shape: str, fill_ratio: float = 0.55, color_override: Optional[Tuple[int, int, int]] = None) -> Image.Image:
    img = _base_courtyard_canvas()
    img = _draw_compliant_hud(img)
    draw = ImageDraw.Draw(img)
    cx, cy = 576, 360
    rim = color_override or (216, 207, 190)
    fill_col = color_override or (122, 125, 130)

    r_outer = 140
    r_in = max(16, int(r_outer * fill_ratio))

    # Distinct space-cleaving outer geometry + inward fill + parry-tier symbol per tier
    if shape == "unparryable_x":
        # Wide horizontal cleave band + bold X crossbar
        draw.rectangle([cx - r_outer - 40, cy - 55, cx + r_outer + 40, cy + 55], outline=(22, 24, 28), width=5)
        draw.rectangle([cx - r_outer - 36, cy - 51, cx + r_outer + 36, cy + 51], outline=rim, width=3)
        draw.rectangle([cx - r_in - 20, cy - int(40 * fill_ratio), cx + r_in + 20, cy + int(40 * fill_ratio)], fill=fill_col)
        draw.line([(cx - 110, cy - 110), (cx + 110, cy + 110)], fill=(235, 232, 224), width=16)
        draw.line([(cx + 110, cy - 110), (cx - 110, cy + 110)], fill=(235, 232, 224), width=16)
    elif shape == "parryable_diamond":
        # Diamond boundary + hollow inner diamond + vertical center glint
        pts_o = [(cx, cy - r_outer), (cx + r_outer, cy), (cx, cy + r_outer), (cx - r_outer, cy)]
        pts_i = [(cx, cy - r_in), (cx + r_in, cy), (cx, cy + r_in), (cx - r_in, cy)]
        draw.polygon(pts_o, outline=rim, width=4)
        draw.polygon(pts_i, fill=fill_col, outline=(22, 24, 28), width=2)
        draw.line([(cx, cy - 105), (cx, cy + 105)], fill=(240, 238, 232), width=14)
    elif shape == "heavy_triple_bar":
        # Tall vertical pillar + triple horizontal forge bars
        draw.rectangle([cx - 80, cy - r_outer, cx + 80, cy + r_outer], outline=rim, width=4)
        draw.rectangle([cx - int(72 * fill_ratio), cy - r_in, cx + int(72 * fill_ratio), cy + r_in], fill=fill_col)
        for dy in (-75, 0, 75):
            draw.rectangle([cx - 115, cy + dy - 14, cx + 115, cy + dy + 14], fill=(238, 235, 226), outline=(22, 24, 28), width=2)
    return img


def generate_synthetic_rubric_fixtures(out_dir: Path) -> Dict[str, Path]:
    """Generate deterministic positive & negative 1152x720 PNG fixtures."""
    out_dir.mkdir(parents=True, exist_ok=True)
    paths: Dict[str, Path] = {}

    def _save(name: str, im: Image.Image) -> Path:
        p = out_dir / f"{name}.png"
        im.save(p, "PNG")
        paths[name] = p
        return p

    base_scene = _base_courtyard_canvas()
    pos_in_combat = _draw_compliant_hud(base_scene)
    _save("pos_in_combat", pos_in_combat)
    _save("pos_out_of_combat", _draw_compliant_hud(base_scene, faded=True))
    _save("pos_buffer_active", _draw_compliant_hud(base_scene, buffered=True))
    _save("pos_defense_shatter", _draw_compliant_hud(base_scene, shattered=True))

    _save("pos_telegraph_unparryable", _draw_telegraph_scene("unparryable_x", 0.55))
    _save("pos_telegraph_parryable", _draw_telegraph_scene("parryable_diamond", 0.55))
    _save("pos_telegraph_heavy_gear_3", _draw_telegraph_scene("heavy_triple_bar", 0.55))
    _save("pos_telegraph_early", _draw_telegraph_scene("parryable_diamond", 0.25))
    _save("pos_telegraph_late", _draw_telegraph_scene("parryable_diamond", 0.80))

    # Separated Black-Iron / Parchment V1 Menu vs Closed HUD
    menu_open = pos_in_combat.copy()
    md = ImageDraw.Draw(menu_open)
    md.rectangle([220, 105, 932, 505], fill=(22, 24, 28), outline=(158, 134, 84), width=3)
    md.rectangle([244, 129, 908, 481], fill=(216, 207, 190), outline=(42, 45, 52), width=2)
    _save("pos_v1_menu_open", menu_open)
    _save("pos_v1_menu_closed_low_insight", pos_in_combat)
    _save("pos_v1_menu_closed_high_insight", _draw_compliant_hud(base_scene, high_insight_callout=True))

    # Negative #1: Neon slash ribbon
    neg_ribbon = pos_in_combat.copy()
    nd = ImageDraw.Draw(neg_ribbon)
    nd.line([(420, 260), (910, 440)], fill=(224, 102, 255), width=22)
    nd.line([(430, 264), (900, 436)], fill=(255, 255, 255), width=8)
    _save("neg_neon_ribbon", neg_ribbon)

    # Negative #2: Rainbow HUD bars
    neg_rainbow = pos_in_combat.copy()
    nd = ImageDraw.Draw(neg_rainbow)
    nd.rectangle([296, 558, 366, 584], fill=(255, 20, 20))
    nd.rectangle([366, 558, 436, 584], fill=(255, 190, 0))
    nd.rectangle([436, 558, 508, 584], fill=(20, 255, 60))
    nd.rectangle([644, 558, 750, 584], fill=(0, 210, 255))
    nd.rectangle([750, 558, 856, 584], fill=(210, 0, 255))
    _save("neg_rainbow_hud", neg_rainbow)

    # Negative #3: Arcade floating damage numbers
    neg_nums = pos_in_combat.copy()
    nd = ImageDraw.Draw(neg_nums)
    _draw_pixel_text(nd, 355, 165, "6.6 12.4", fill=(255, 255, 255), scale=3)
    _save("neg_floating_numbers", neg_nums)

    # Negative #4: Chat / actionbar DPS spam
    neg_chat = pos_in_combat.copy()
    nd = ImageDraw.Draw(neg_chat)
    _draw_pixel_text(nd, 28, 460, "[ 12.20 / s ] DPS", fill=(255, 204, 24), scale=2)
    _save("neg_chat_dps", neg_chat)

    # Negative #5: Chunky white bullseye lock-on reticle
    neg_bull = pos_in_combat.copy()
    nd = ImageDraw.Draw(neg_bull)
    nd.ellipse([348, 252, 424, 328], fill=(24, 24, 28))
    nd.ellipse([352, 256, 420, 324], outline=(255, 255, 255), width=6)
    nd.ellipse([380, 284, 392, 296], fill=(255, 255, 255))
    _save("neg_white_bullseye", neg_bull)

    # Negative #6: Vanilla full-body red damage flash
    neg_flash = pos_in_combat.copy()
    nd = ImageDraw.Draw(neg_flash)
    nd.rectangle([490, 210, 645, 420], fill=(235, 60, 60))
    _save("neg_vanilla_red_flash", neg_flash)

    # Negative #7: Indistinguishable isoluminant grayscale telegraphs
    _save("neg_telegraph_iso_a", _draw_telegraph_scene("parryable_diamond", 0.55, color_override=(136, 68, 68)))
    _save("neg_telegraph_iso_b", _draw_telegraph_scene("parryable_diamond", 0.55, color_override=(43, 119, 43)))

    # Negative #8: Thick >=4px (8px) chunky HUD frame border
    neg_thick = pos_in_combat.copy()
    nd = ImageDraw.Draw(neg_thick)
    nd.rectangle([295, 556, 510, 586], outline=(158, 134, 84), width=8)
    nd.rectangle([295, 596, 510, 622], outline=(158, 134, 84), width=8)
    nd.rectangle([642, 556, 857, 586], outline=(143, 174, 196), width=8)
    nd.rectangle([642, 596, 857, 622], outline=(122, 125, 130), width=8)
    _save("neg_thick_hud_frame", neg_thick)

    # Negative #9: Dark arterial blood vignette paired with intact (unshattered) defense bar
    neg_vig = pos_in_combat.copy()
    nd = ImageDraw.Draw(neg_vig)
    for t in range(38):
        shade = max(65, 132 - t * 2)
        nd.rectangle([t, t, 1151 - t, 719 - t], outline=(shade, 14, 18))
    _save("neg_vignette_no_shatter", neg_vig)

    return paths


def run_rubric_smoke(out_dir: Path) -> Dict[str, Any]:
    """Run all synthetic positive and negative rubric checks; return structured summary."""
    paths = generate_synthetic_rubric_fixtures(out_dir)

    pos_reports = [
        evaluate_visual_rubric(
            scenario_id="smoke_pos_in_combat",
            image_path=paths["pos_in_combat"],
            expected_profile={"mode": "in_combat"},
        ),
        evaluate_visual_rubric(
            scenario_id="smoke_pos_out_of_combat",
            image_path=paths["pos_out_of_combat"],
            expected_profile={"mode": "out_of_combat", "baseline_in_combat": paths["pos_in_combat"]},
        ),
        evaluate_visual_rubric(
            scenario_id="smoke_pos_buffer_active",
            image_path=paths["pos_buffer_active"],
            expected_profile={"mode": "gear_buffer", "active_img": paths["pos_in_combat"]},
        ),
        evaluate_visual_rubric(
            scenario_id="smoke_pos_defense_shatter",
            image_path=paths["pos_defense_shatter"],
            expected_profile={"mode": "defense_shatter", "baseline_img": paths["pos_in_combat"]},
        ),
        evaluate_visual_rubric(
            scenario_id="smoke_pos_telegraph_grayscale",
            image_path=paths["pos_telegraph_parryable"],
            expected_profile={
                "mode": "telegraph_grayscale",
                "telegraphs_by_tier": {
                    "unparryable": paths["pos_telegraph_unparryable"],
                    "parryable": paths["pos_telegraph_parryable"],
                    "heavy_gear_3": paths["pos_telegraph_heavy_gear_3"],
                },
                "progress_pair": (paths["pos_telegraph_early"], paths["pos_telegraph_late"]),
            },
        ),
        evaluate_visual_rubric(
            scenario_id="smoke_pos_v1_menu_separation",
            image_path=paths["pos_v1_menu_open"],
            expected_profile={
                "mode": "v1_menu_separation",
                "menu_closed_img": paths["pos_v1_menu_closed_low_insight"],
                "closed_high_insight_img": paths["pos_v1_menu_closed_high_insight"],
            },
        ),
    ]

    negative_targets = [
        ("neg_neon_ribbon", "banned_neon_ribbon"),
        ("neg_rainbow_hud", "banned_rainbow_hud"),
        ("neg_floating_numbers", "banned_floating_numbers"),
        ("neg_chat_dps", "banned_chat_dps"),
        ("neg_white_bullseye", "banned_white_bullseye"),
        ("neg_vanilla_red_flash", "banned_vanilla_red_flash"),
    ]
    neg_results: List[Dict[str, Any]] = []
    for name, metric_key in negative_targets:
        res = check_palette_and_banned_artifacts(paths[name])
        caught = (not res.passed) and bool(res.metrics.get(metric_key))
        neg_results.append({"fixture": name, "expected_flag": metric_key, "caught": caught, "detail": res.detail})

    iso_res = check_pve_telegraph_grayscale(
        {"tier_a": paths["neg_telegraph_iso_a"], "tier_b": paths["neg_telegraph_iso_b"]}
    )
    iso_caught = not iso_res.passed
    neg_results.append(
        {
            "fixture": "neg_indistinguishable_grayscale_telegraph",
            "expected_flag": "pve_telegraph_grayscale",
            "caught": iso_caught,
            "detail": iso_res.detail,
        }
    )

    thick_res = check_hairline_and_cold_lines(paths["neg_thick_hud_frame"])
    neg_results.append(
        {
            "fixture": "neg_thick_hud_frame",
            "expected_flag": "hairline_and_cold_lines",
            "caught": not thick_res.passed,
            "detail": thick_res.detail,
        }
    )

    vig_res = check_defense_shatter_state(paths["neg_vignette_no_shatter"], baseline_img=paths["pos_in_combat"])
    neg_results.append(
        {
            "fixture": "neg_vignette_no_shatter",
            "expected_flag": "defense_shatter_state",
            "caught": not vig_res.passed,
            "detail": vig_res.detail,
        }
    )

    pos_ok = all(r.passed for r in pos_reports)
    neg_ok = all(n["caught"] for n in neg_results)
    return {
        "passed": pos_ok and neg_ok,
        "positive_count": len(pos_reports),
        "positive_passed": sum(1 for r in pos_reports if r.passed),
        "negative_count": len(neg_results),
        "negative_caught": sum(1 for n in neg_results if n["caught"]),
        "positive_reports": [r.to_dict() for r in pos_reports],
        "negative_reports": neg_results,
    }
