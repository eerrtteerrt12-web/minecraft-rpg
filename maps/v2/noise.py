"""Vectorized deterministic procedural noise, domain warping, Worley cellular noise, and erosion."""

from __future__ import annotations

import numpy as np
from scipy.spatial import cKDTree


def smoothstep(edge0: float, edge1: float, x: np.ndarray) -> np.ndarray:
    t = np.clip((x - edge0) / (edge1 - edge0), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def smootherstep(edge0: float, edge1: float, x: np.ndarray) -> np.ndarray:
    t = np.clip((x - edge0) / (edge1 - edge0), 0.0, 1.0)
    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0)


def perlin_2d(x: np.ndarray, z: np.ndarray, freq: float, seed: int) -> np.ndarray:
    """Vectorized 2D Perlin gradient noise returning values roughly in [-1, 1]."""
    rng = np.random.default_rng(seed)
    px = x * freq
    pz = z * freq
    x0 = np.floor(px).astype(np.int32)
    z0 = np.floor(pz).astype(np.int32)
    xf = px - x0
    zf = pz - z0

    # Permutation table of size 512
    perm = np.arange(256, dtype=np.int32)
    rng.shuffle(perm)
    perm = np.concatenate([perm, perm])

    # 8 unit-ish gradient vectors
    angles = np.linspace(0, 2 * np.pi, 8, endpoint=False)
    gx = np.cos(angles).astype(np.float32)
    gz = np.sin(angles).astype(np.float32)

    xi0 = x0 & 255
    zi0 = z0 & 255
    xi1 = (x0 + 1) & 255
    zi1 = (z0 + 1) & 255

    g00 = perm[(perm[xi0] + zi0) & 511] & 7
    g10 = perm[(perm[xi1] + zi0) & 511] & 7
    g01 = perm[(perm[xi0] + zi1) & 511] & 7
    g11 = perm[(perm[xi1] + zi1) & 511] & 7

    n00 = gx[g00] * xf + gz[g00] * zf
    n10 = gx[g10] * (xf - 1.0) + gz[g10] * zf
    n01 = gx[g01] * xf + gz[g01] * (zf - 1.0)
    n11 = gx[g11] * (xf - 1.0) + gz[g11] * (zf - 1.0)

    u = xf * xf * xf * (xf * (xf * 6.0 - 15.0) + 10.0)
    v = zf * zf * zf * (zf * (zf * 6.0 - 15.0) + 10.0)

    nx0 = n00 + u * (n10 - n00)
    nx1 = n01 + u * (n11 - n01)
    return (nx0 + v * (nx1 - nx0)) * 1.414


def fbm(
    x: np.ndarray,
    z: np.ndarray,
    base_freq: float,
    octaves: int = 5,
    lacunarity: float = 2.03,
    gain: float = 0.5,
    seed: int = 1,
) -> np.ndarray:
    """Multi-octave fractional Brownian motion normalized to [-1, 1]."""
    total = np.zeros_like(x, dtype=np.float32)
    amp = 1.0
    freq = base_freq
    norm = 0.0
    for i in range(octaves):
        total += amp * perlin_2d(x, z, freq, seed + i * 101)
        norm += amp
        amp *= gain
        freq *= lacunarity
    return total / norm


def ridged_fbm(
    x: np.ndarray,
    z: np.ndarray,
    base_freq: float,
    octaves: int = 5,
    lacunarity: float = 2.1,
    gain: float = 0.52,
    seed: int = 500,
) -> np.ndarray:
    """Ridged multifractal noise in [0, 1] for sharp eroded mountain crests."""
    total = np.zeros_like(x, dtype=np.float32)
    amp = 1.0
    freq = base_freq
    weight = np.ones_like(x, dtype=np.float32)
    norm = 0.0
    for i in range(octaves):
        signal = 1.0 - np.abs(perlin_2d(x, z, freq, seed + i * 137))
        signal = np.clip(signal, 0.0, 1.0) ** 2 * weight
        weight = np.clip(signal * 1.8, 0.2, 1.0)
        total += signal * amp
        norm += amp
        amp *= gain
        freq *= lacunarity
    return total / norm


def domain_warp(
    x: np.ndarray,
    z: np.ndarray,
    amp: float,
    freq: float,
    octaves: int = 3,
    seed: int = 900,
) -> tuple[np.ndarray, np.ndarray]:
    """Displaces (x, z) coordinates by two independent FBM fields."""
    dx = fbm(x, z, freq, octaves=octaves, seed=seed) * amp
    dz = fbm(x + 317.3, z - 193.7, freq, octaves=octaves, seed=seed + 777) * amp
    return x + dx, z + dz


def worley_noise(
    shape: tuple[int, int],
    cell_size: float,
    seed: int = 1200,
    bbox: tuple[int, int, int, int] | None = None,
) -> tuple[np.ndarray, np.ndarray]:
    """Compute F1 and F2-F1 cellular distance fields (either full grid or bbox slice)."""
    rng = np.random.default_rng(seed)
    if bbox is None:
        x0, z0, x1, z1 = 0, 0, shape[1] - 1, shape[0] - 1
    else:
        x0, z0, x1, z1 = bbox
    nx = max(2, int((x1 - x0) / cell_size) + 2)
    nz = max(2, int((z1 - z0) / cell_size) + 2)

    gx = np.linspace(x0 - cell_size * 0.5, x1 + cell_size * 0.5, nx)
    gz = np.linspace(z0 - cell_size * 0.5, z1 + cell_size * 0.5, nz)
    px, pz = np.meshgrid(gx, gz)
    px = (px + rng.uniform(-0.42 * cell_size, 0.42 * cell_size, px.shape)).ravel()
    pz = (pz + rng.uniform(-0.42 * cell_size, 0.42 * cell_size, pz.shape)).ravel()

    tree = cKDTree(np.column_stack([pz, px]))
    zz, xx = np.mgrid[z0:z1 + 1, x0:x1 + 1]
    pts = np.column_stack([zz.ravel(), xx.ravel()])
    dists, _ = tree.query(pts, k=2, workers=-1)
    f1 = (dists[:, 0] / cell_size).reshape(z1 - z0 + 1, x1 - x0 + 1).astype(np.float32)
    f2_f1 = ((dists[:, 1] - dists[:, 0]) / cell_size).reshape(z1 - z0 + 1, x1 - x0 + 1).astype(np.float32)
    return f1, f2_f1


def thermal_erosion(
    height: np.ndarray,
    iterations: int = 10,
    talus: float = 2.6,
    rate: float = 0.28,
    protect_mask: np.ndarray | None = None,
) -> np.ndarray:
    """Vectorized 8-neighbor thermal talus relaxation."""
    h = height.astype(np.float32).copy()
    shifts = [(-1, 0, 1.0), (1, 0, 1.0), (0, -1, 1.0), (0, 1, 1.0),
              (-1, -1, 1.414), (-1, 1, 1.414), (1, -1, 1.414), (1, 1, 1.414)]
    for _ in range(iterations):
        delta = np.zeros_like(h)
        max_diff = np.zeros_like(h)
        diffs = []
        for dz, dx, dist in shifts:
            nb = np.roll(np.roll(h, -dz, axis=0), -dx, axis=1)
            d = (h - nb) / dist - talus
            d = np.maximum(d, 0.0)
            diffs.append((dz, dx, d))
            max_diff = np.maximum(max_diff, d)
        sum_excess = np.zeros_like(h)
        for _, _, d in diffs:
            sum_excess += d
        active = sum_excess > 1e-5
        if protect_mask is not None:
            active &= ~protect_mask
        outflow = np.where(active, rate * max_diff, 0.0)
        delta -= outflow
        for dz, dx, d in diffs:
            frac = np.where(active, outflow * (d / np.maximum(sum_excess, 1e-6)), 0.0)
            inflow = np.roll(np.roll(frac, dz, axis=0), dx, axis=1)
            if protect_mask is not None:
                inflow = np.where(protect_mask, 0.0, inflow)
            delta += inflow
        h += delta
    return h
