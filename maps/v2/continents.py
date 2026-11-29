"""Stage 1: Macro continents, fractal coastlines, ocean bathymetry, tectonic cordilleras, and passes."""

from __future__ import annotations

import numpy as np
from scipy import ndimage

from . import config
from .noise import domain_warp, fbm, ridged_fbm, smoothstep, smootherstep, worley_noise


def _dist_segment(xx: np.ndarray, zz: np.ndarray, x0: float, z0: float, x1: float, z1: float) -> np.ndarray:
    vx = x1 - x0
    vz = z1 - z0
    denom = vx * vx + vz * vz + 1e-8
    t = np.clip(((xx - x0) * vx + (zz - z0) * vz) / denom, 0.0, 1.0)
    px = x0 + t * vx
    pz = z0 + t * vz
    return np.hypot(xx - px, zz - pz)


def _ridge_band(
    xx: np.ndarray,
    zz: np.ndarray,
    pts: list[tuple[float, float]],
    half_width: float,
    peak_height: np.ndarray,
) -> np.ndarray:
    d_min = np.full(xx.shape, 1e6, dtype=np.float32)
    for (x0, z0), (x1, z1) in zip(pts[:-1], pts[1:]):
        d_min = np.minimum(d_min, _dist_segment(xx, zz, x0, z0, x1, z1))
    falloff = np.exp(-0.5 * (d_min / half_width) ** 2.2)
    return falloff * peak_height


def synthesize_macro_terrain() -> dict[str, np.ndarray]:
    """Generate Stage 1 height (float32), continent masks, and ocean hazard masks."""
    H, W = config.DEPTH, config.WIDTH
    zz, xx = np.mgrid[0:H, 0:W].astype(np.float32)

    # Multi-scale domain-warped coordinates for fractal geology
    wx_macro, wz_macro = domain_warp(xx, zz, amp=26.0, freq=0.0085, octaves=3, seed=config.SEED + 10)
    wx_meso, wz_meso = domain_warp(xx, zz, amp=11.0, freq=0.024, octaves=3, seed=config.SEED + 20)
    coast_fbm = fbm(wx_meso, wz_meso, base_freq=0.018, octaves=5, seed=config.SEED + 30)
    detail_fbm = fbm(xx, zz, base_freq=0.045, octaves=4, seed=config.SEED + 40)
    ridge_detail = ridged_fbm(wx_meso, wz_meso, base_freq=0.015, octaves=5, seed=config.SEED + 50)

    # =========================================================================
    # 1. OCEAN BATHYMETRY & 3 OCEAN HAZARD ZONES
    # =========================================================================
    ocean_h = 38.0 + 7.5 * fbm(xx, zz, base_freq=0.006, octaves=4, seed=config.SEED + 60) + 2.5 * detail_fbm

    # Maelstrom Storm Belt: X 1135..1230, Z 450..690, seabed Y 16..28
    mx0, mz0, mx1, mz1 = config.BBOX_MAELSTROM
    mcx, mcz = 1182.0, 570.0
    m_dx = (xx - mcx) / 48.0
    m_dz = (zz - mcz) / 118.0
    m_r = np.hypot(m_dx, m_dz)
    m_env = smoothstep(1.15, 0.25, m_r)
    m_angle = np.arctan2(zz - mcz, xx - mcx) + m_r * 6.5
    m_spiral = 0.5 + 0.5 * np.sin(m_angle * 3.0)
    maelstrom_depth = 18.0 + 7.0 * m_spiral + 2.5 * detail_fbm
    ocean_h = ocean_h * (1.0 - m_env) + maelstrom_depth * m_env
    # Tiny emergent shipwreck rock pillar for d-sea-s-01 at (1182, 570)
    ship_r = np.hypot(xx - 1182.0, zz - 570.0)
    ship_islet = smoothstep(4.2, 1.2, ship_r) * 51.0
    ocean_h = np.where(ship_r < 6.0, np.maximum(ocean_h, 20.0 + ship_islet), ocean_h)

    # Razor-Reef Archipelago: X 1120..1245, Z 720..920, Y 55..82
    rx0, rz0, rx1, rz1 = config.BBOX_RAZOR_REEF
    rcx, rcz = 1182.0, 820.0
    reef_r = np.hypot((xx - rcx) / 62.0, (zz - rcz) / 98.0)
    reef_env = smoothstep(1.10, 0.30, reef_r)
    f1_reef, f2f1_reef = worley_noise((H, W), cell_size=14.0, seed=config.SEED + 71, bbox=(rx0, rz0, rx1, rz1))
    reef_spires = np.zeros((H, W), dtype=np.float32)
    reef_slice = np.clip(1.0 - f1_reef[0:rz1 - rz0 + 1, 0:rx1 - rx0 + 1] * 1.9, 0.0, 1.0)
    reef_spires[rz0:rz1 + 1, rx0:rx1 + 1] = (reef_slice ** 1.6) * 24.0
    shelf_y = 57.5 + 2.5 * detail_fbm + reef_spires
    ocean_h = ocean_h * (1.0 - reef_env) + shelf_y * reef_env
    # Lighthouse reef islet for d-sea-ss-01 near (1182, 820) - strictly local mask!
    lh_r = np.hypot(xx - 1182.0, zz - 820.0)
    ocean_h = np.where(lh_r < 8.0, np.maximum(ocean_h, 58.0 + smoothstep(5.5, 1.5, lh_r) * 16.0), ocean_h)

    # Northern Abyssal Trench: X 950..1260, Z 272..358, Y 14..26 (strictly disjoint)
    tx0, tz0, tx1, tz1 = config.BBOX_ABYSSAL_TRENCH
    t_dx = np.maximum(np.maximum(tx0 + 15.0 - xx, xx - (tx1 - 15.0)), 0.0) / 18.0
    t_dz = np.abs(zz - 315.0) / 36.0
    t_env = smoothstep(1.15, 0.25, np.hypot(t_dx, t_dz))
    trench_y = 16.0 + 6.0 * (0.5 + 0.5 * coast_fbm) + 2.0 * detail_fbm
    ocean_h = ocean_h * (1.0 - t_env) + trench_y * t_env
    # Buoy pillar islet for d-sea-a-01 near (1115, 315)
    buoy_r = np.hypot(xx - 1115.0, zz - 315.0)
    ocean_h = np.where(buoy_r < 6.0, np.maximum(ocean_h, 18.0 + smoothstep(3.8, 1.0, buoy_r) * 50.0), ocean_h)

    height = ocean_h.copy()

    # =========================================================================
    # 2. SOLARIS CONTINENT (X 75..1085, Z 365..1025)
    # =========================================================================
    # Build organic multi-lobe continental signed distance using warped coordinates
    sol_lobes = [
        (560.0, 650.0, 366.0, 218.0),   # main central shield
        (240.0, 560.0, 142.0, 142.0),   # NW Frostwind/Thunder lobe
        (260.0, 725.0, 128.0, 102.0),   # W K01 coast
        (465.0, 825.0, 132.0, 98.0),    # SW K03 Holy lobe
        (865.0, 505.0, 160.0, 112.0),   # NE K06 Astra headland
        (965.0, 655.0, 124.0, 148.0),   # E K05 Delta apron
        (975.0, 815.0, 78.0, 68.0),     # SE Rot Marsh peat peninsula
        (1068.0, 628.0, 26.0, 52.0),    # E K05 outer delta sandbar reaching X~1084
        (695.0, 840.0, 96.0, 74.0),     # S Undead steppe coastal shield keeping sinkholes landlocked
        (825.0, 845.0, 154.0, 114.0),   # S K07 Demihuman lobe
    ]
    sol_field = np.full((H, W), -2.0, dtype=np.float32)
    for cx, cz, rx, rz in sol_lobes:
        d = np.hypot((wx_macro - cx) / rx, (wz_macro - cz) / rz)
        sol_field = np.maximum(sol_field, 1.0 - d)

    # Multi-scale fractal coastline perturbation
    sol_field += 0.16 * coast_fbm + 0.06 * detail_fbm

    # Strict bounding-box taper so Solaris stays inside X 75..1085, Z 365..1025
    sol_bound_x = np.minimum(smoothstep(75.0, 108.0, xx), smoothstep(1086.0, 1080.0, xx))
    sol_bound_z = np.minimum(smoothstep(365.0, 398.0, zz), smoothstep(1025.0, 992.0, zz))
    sol_bound = sol_bound_x * sol_bound_z
    sol_land_score = sol_field * sol_bound - (1.0 - sol_bound) * 0.6

    # Carve 5 Solaris Coastal & Inland Seas into sol_land_score / height:
    # (1) Frostwind Fjord (NW X 110..245, Z 410..555) - deep glacial fingers
    fjord_dist = np.hypot((wx_meso - 168.0) / 68.0, (wz_meso - 472.0) / 56.0)
    fjord_carve = smoothstep(1.05, 0.25, fjord_dist) * (0.42 + 0.25 * ridged_fbm(xx, zz, 0.03, 3, seed=config.SEED + 81))
    sol_land_score -= fjord_carve * 0.65
    # Outer 염등 열도 islands in NW
    yeom_islands = smoothstep(0.45, 0.15, np.hypot((xx - 138.0) / 36.0, (zz - 460.0) / 48.0)) * (coast_fbm + 0.15)
    sol_land_score = np.maximum(sol_land_score, yeom_islands * 0.45 * sol_bound)

    # (2) Crescent Bay & Salt Lagoon (W X 95..205, Z 620..750)
    cres_dist = np.hypot((wx_meso - 138.0) / 48.0, (wz_meso - 682.0) / 56.0)
    sol_land_score -= smoothstep(0.95, 0.25, cres_dist) * 0.55

    # (3) White-Oath Gulf (SW X 360..530, Z 855..950)
    gulf_dist = np.hypot((wx_meso - 445.0) / 78.0, (wz_meso - 912.0) / 48.0)
    sol_land_score -= smoothstep(1.0, 0.2, gulf_dist) * 0.65
    # Offshore sea-stack island for Angel 4 at (475, 895)
    angel4_r = np.hypot(xx - 475.0, zz - 895.0)
    angel4_island = smoothstep(11.0, 4.0, angel4_r)

    # (5) Twin-Delta Estuary (SE X 940..1085, Z 650..815) - braided delta channels + islands
    delta_dist = np.hypot((wx_meso - 1045.0) / 70.0, (wz_meso - 742.0) / 72.0)
    delta_channel_noise = np.abs(fbm(wx_meso, wz_meso, 0.04, 3, seed=config.SEED + 88))
    delta_env = smoothstep(1.0, 0.2, delta_dist)
    sol_land_score -= delta_env * np.where(delta_channel_noise < 0.22, 0.48, 0.08)

    # K05 delta port/village dry coastal pads so k05-city-1 (1062,562), k05-village-1 (1055,725), k05-village-2 (1015,515) snap <10 px
    for px, pz, pr in [(1062.0, 562.0, 16.0), (1055.0, 725.0, 15.0), (1015.0, 515.0, 14.0)]:
        k05_pad = smoothstep(pr, 4.0, np.hypot(xx - px, zz - pz)) * 0.42 * sol_bound
        sol_land_score = np.maximum(sol_land_score, k05_pad)
    # Continuous dry coastal headland connecting k05-city-1 (1062,562) to k05-capital-1 (1010,598)
    k05_bridge = smoothstep(10.0, 3.0, _dist_segment(xx, zz, 1028.0, 588.0, 1062.0, 562.0)) * 0.40 * sol_bound
    sol_land_score = np.maximum(sol_land_score, k05_bridge)

    sol_land_mask = (sol_land_score > 0.0) | (angel4_island > 0.45)

    # Multi-scale zero-mean coastal fractal detail (T1-F4-02: D_box >= 1.15)
    signed_d = np.where(
        sol_land_mask,
        ndimage.distance_transform_edt(sol_land_mask),
        -ndimage.distance_transform_edt(~sol_land_mask),
    ).astype(np.float32)

    coast_protect = np.zeros((H, W), dtype=bool)
    for _, _, _, _, sx, sz, _, _, _ in config.SETTLEMENTS:
        coast_protect |= ((xx - float(sx)) ** 2 + (zz - float(sz)) ** 2) <= 13.0 ** 2
    for px, pz, pr in [(156.0, 650.0, 13.0), (1066.0, 568.0, 13.0), (475.0, 895.0, 14.0), (965.0, 815.0, 10.0), (172.0, 530.0, 20.0)]:
        coast_protect |= ((xx - px) ** 2 + (zz - pz) ** 2) <= pr ** 2
    # Protect Undead southern coastal shield & Rot Marsh core dike without smoothing outer coastlines
    coast_protect |= (xx >= 635) & (xx <= 780) & (zz >= 845) & (zz <= 895)
    coast_protect |= (xx >= 925) & (xx <= 1005) & (zz >= 785) & (zz <= 855)

    near_coast = (
        (np.abs(signed_d) <= 20.0)
        & (~coast_protect)
        & (xx >= 76.0)
        & (xx <= 1084.0)
        & (zz >= 366.0)
        & (zz <= 1024.0)
    )
    coast_fractal = (
        24.0 * fbm(wx_meso, wz_meso, base_freq=0.045, octaves=4, seed=config.SEED + 43)
        + 17.5 * fbm(wx_meso, wz_meso, base_freq=0.11, octaves=4, seed=config.SEED + 45)
        + 11.0 * fbm(xx, zz, base_freq=0.24, octaves=3, seed=config.SEED + 47)
    )
    pert = signed_d + np.where(near_coast, coast_fractal, 0.0)
    sol_land_mask = (
        ((pert > 0.0) & (xx >= 75.0) & (xx <= 1084.0) & (zz >= 365.0) & (zz <= 1025.0))
        | (angel4_island > 0.45)
        | (sol_land_mask & coast_protect)
    )
    sol_land_score = np.where(
        sol_land_mask,
        np.maximum(sol_land_score, 0.08 + 0.008 * np.clip(pert, 0.0, 18.0)),
        sol_land_score,
    )

    # Base continental height across Solaris
    sol_base = np.where(
        sol_land_mask,
        64.5 + smoothstep(0.0, 0.35, sol_land_score) * 20.0 + 4.5 * coast_fbm + 2.0 * detail_fbm,
        height,
    )
    # Angel 4 fortress sea-stack elevation
    sol_base = np.where(angel4_island > 0.2, np.maximum(sol_base, 64.0 + angel4_island * 22.0), sol_base)

    # Ensure coastal ports & eastern delta stay at realistic low elevation (Y 65..78)
    east_delta_taper = smoothstep(945.0, 1075.0, xx) * smoothstep(490.0, 560.0, zz) * smoothstep(890.0, 790.0, zz)
    sol_base = np.where(sol_land_mask, sol_base - east_delta_taper * 12.0, sol_base)
    west_coast_taper = smoothstep(245.0, 160.0, xx) * smoothstep(555.0, 620.0, zz) * smoothstep(770.0, 710.0, zz)
    sol_base = np.where(sol_land_mask, sol_base - west_coast_taper * 9.0, sol_base)
    sol_base = np.where(sol_land_mask, np.maximum(sol_base, 63.2), sol_base)

    # --- Solaris 3 Tectonic Cordilleras ---
    ridge_tex = 0.45 + 0.55 * ridge_detail

    # (A) Hook & Thunder Cordillera:
    # North ridge (245..340, 445..555, Y 145..265)
    thunder_n = _ridge_band(
        wx_meso, wz_meso,
        [(282, 448), (295, 488), (308, 535), (315, 558)],
        half_width=32.0,
        peak_height=165.0 * ridge_tex,
    )
    # South ridge (250..335, 625..725, Y 140..225) curving smoothly into White-Oath SW elbow (325..335, 708..725)
    hook_s = _ridge_band(
        wx_meso, wz_meso,
        [(295, 632), (295, 675), (312, 712), (332, 725)],
        half_width=27.0,
        peak_height=132.0 * ridge_tex,
    )
    # (B) White-Oath Escarpment (325..560, 708..758, Y 130..215)
    white_oath = _ridge_band(
        wx_meso, wz_meso,
        [(332, 725), (385, 735), (445, 738), (500, 734), (552, 732)],
        half_width=22.0,
        peak_height=124.0 * ridge_tex,
    )
    # (C) Star-Pendulum Divide (735..945, 525..685, Y 140..240)
    star_divide = _ridge_band(
        wx_meso, wz_meso,
        [(748, 535), (812, 545), (875, 565), (925, 608), (938, 665)],
        half_width=26.0,
        peak_height=145.0 * ridge_tex,
    )
    # (D) Wind-Split Limestone Escarpment between K02 & K07 (X~684..722, Z~650..780)
    wind_split = _ridge_band(
        wx_meso, wz_meso,
        [(722, 650), (696, 684), (684, 718), (704, 754), (694, 780)],
        half_width=15.0,
        peak_height=48.0 * ridge_tex,
    )

    cordillera_add = np.maximum.reduce([thunder_n, hook_s, white_oath, star_divide, wind_split])
    sol_base = np.where(sol_land_mask, sol_base + cordillera_add, sol_base)

    # Carve Mountain Passes cleanly:
    # 1. 천둥고개 (315, 605, Y 94..118)
    pass_thunder = smoothstep(32.0, 8.0, np.hypot(xx - 315.0, zz - 605.0))
    sol_base = np.where(sol_land_mask, sol_base * (1.0 - pass_thunder * 0.55) + 102.0 * (pass_thunder * 0.55), sol_base)
    # 2. 갈퀴 관문 (265, 565, Y ~116)
    pass_claw = smoothstep(22.0, 6.0, np.hypot(xx - 265.0, zz - 565.0))
    sol_base = np.where(sol_land_mask, sol_base * (1.0 - pass_claw * 0.45) + 114.0 * (pass_claw * 0.45), sol_base)
    # 3. 백석 협곡 관문 (495, 735, Y ~96)
    pass_white = smoothstep(22.0, 5.0, np.hypot(xx - 495.0, zz - 735.0))
    sol_base = np.where(sol_land_mask, sol_base * (1.0 - pass_white * 0.72) + 95.0 * (pass_white * 0.72), sol_base)
    # 4. 두가래 강 협곡 (765, 610, Y ~70..74) - deep river gorge cutting Star-Pendulum south tip
    gorge_d = _dist_segment(xx, zz, 725.0, 585.0, 785.0, 622.0)
    pass_twin = smoothstep(24.0, 6.0, gorge_d)
    sol_base = np.where(sol_land_mask, sol_base * (1.0 - pass_twin * 0.85) + 71.0 * (pass_twin * 0.85), sol_base)

    # Keep K06 arcane plateau (north of Star-Pendulum, Z 410..505, X 780..970) gently elevated (Y 76..115)
    k06_plateau = smoothstep(525.0, 485.0, zz) * smoothstep(750.0, 800.0, xx) * smoothstep(980.0, 920.0, xx) * sol_land_mask
    sol_base = np.where(k06_plateau > 0.1, sol_base * (1.0 - 0.35 * k06_plateau) + (94.0 + 10.0 * coast_fbm) * (0.35 * k06_plateau), sol_base)

    # (4) Lacus Speculum (별거울 호수 X 645..720, Z 540..595, bed Y 54..66 for water_y=70)
    ls_d = np.hypot((wx_meso - 682.0) / 33.0, (wz_meso - 568.0) / 22.0)
    ls_env = smoothstep(1.05, 0.45, ls_d)
    # Enforce hard north boundary Z >= 546 so sill along Z 540..545 separates it from W1!
    ls_env *= smoothstep(544.0, 550.0, zz)
    sol_base = np.where(ls_env > 0.05, sol_base * (1.0 - ls_env) + (57.0 + 4.0 * detail_fbm) * ls_env, sol_base)
    # Vitrified rock sill along Z 540..545, X 655..735 (Y >= 76)
    sill_mask = smoothstep(7.0, 1.5, np.abs(zz - 542.5)) * smoothstep(648.0, 665.0, xx) * smoothstep(745.0, 725.0, xx)
    sol_base = np.where(sill_mask > 0.05, np.maximum(sol_base, 77.0 + 4.0 * sill_mask), sol_base)

    height = np.where(sol_land_mask, sol_base, height)
    # Also ensure coastal water near Solaris fjords/bays stays underwater (<= 59)
    sol_bay_water = (~sol_land_mask) & (xx <= 1095) & (zz >= 360) & (zz <= 1030)
    height = np.where(sol_bay_water, np.minimum(height, 56.0 + 3.0 * detail_fbm), height)

    # =========================================================================
    # 3. CAELUM CONTINENT (X 1275..1745, Z 365..1210, 4 N-S ZONES)
    # =========================================================================
    # Curved N-S arc spine: X_center varies gracefully with Z
    caelum_cx = 1505.0 + 36.0 * np.sin((zz - 400.0) * 0.0075) - 18.0 * np.cos((zz - 600.0) * 0.012)
    cae_dx = (wx_macro - caelum_cx) / 183.0
    cae_dz = (wz_macro - 785.0) / 408.0

    # Zone-dependent width and archipelago fracturing (Zone 4 south is fractured islands)
    # Shift z4_frac strictly past Z=990 so Caelum Zone 3 (Z <= 990) stays 100% frost-free
    z4_frac = smoothstep(991.0, 1050.0, zz)
    z1_taper = smoothstep(365.0, 410.0, zz)
    z4_taper = smoothstep(1210.0, 1160.0, zz)
    cae_x_bound = smoothstep(1274.5, 1280.0, xx) * smoothstep(1745.0, 1712.0, xx)
    cae_bound = cae_x_bound * z1_taper * z4_taper

    cae_dist = np.hypot(cae_dx, cae_dz * 0.92)
    cae_field = (1.05 - cae_dist) + 0.18 * coast_fbm + 0.07 * detail_fbm
    # Western coastal sea-stack promontory near Zone 2/3 (X 1277..1310, Z 680..760)
    cae_west_reef = smoothstep(1.0, 0.2, np.hypot((xx - 1287.0) / 18.0, (zz - 718.0) / 40.0)) * 0.72
    cae_field = np.maximum(cae_field, cae_west_reef + 0.10 * coast_fbm)
    # Fracture Zone 4 into Ice-Wall Archipelago
    ice_channel = ridged_fbm(wx_meso, wz_meso, 0.028, 3, seed=config.SEED + 111)
    cae_field -= z4_frac * np.where(ice_channel > 0.45, (ice_channel - 0.45) * 1.4, 0.0)
    # Western sea-stack reefs & western landing fjord (Zone 2)
    cae_score = cae_field * cae_bound - (1.0 - cae_bound) * 0.65

    # Carve western fjord around caelum-landfall (1335, 690)
    cae_fjord = smoothstep(42.0, 14.0, np.hypot(xx - 1315.0, zz - 675.0))
    # Keep caelum-landfall landing plateau (1335, 690) dry land!
    cae_landfall_pad = smoothstep(26.0, 8.0, np.hypot(xx - 1338.0, zz - 690.0))
    cae_score = cae_score - cae_fjord * 0.25 + cae_landfall_pad * 0.45

    caelum_land_mask = cae_score > 0.0
    # Ensure Angel 7 island in Zone 4 (1470, 1115) & Angel 5 (1510, 445) are solid
    a7_island = smoothstep(24.0, 8.0, np.hypot(xx - 1470.0, zz - 1115.0))
    caelum_land_mask |= (a7_island > 0.4)

    # Caelum elevation by 4 N-S zones
    cae_h = 66.0 + smoothstep(0.0, 0.4, cae_score) * 28.0 + 6.0 * coast_fbm
    # Zone 1 (Z 365..540): Volcanic jungle peaks up to Y~195
    z1_mask = smoothstep(545.0, 495.0, zz)
    cae_h += z1_mask * (85.0 * ridge_detail + 24.0 * smoothstep(0.3, 0.8, cae_score))
    # Zone 2 (Z 540..760): Caldera rim (Y 110..185), low landing plateau (1335, 690 -> Y~74)
    z2_mask = smoothstep(530.0, 575.0, zz) * smoothstep(765.0, 720.0, zz)
    cae_h += z2_mask * (42.0 * ridge_detail)
    cae_h = cae_h * (1.0 - cae_landfall_pad * 0.7) + 74.0 * (cae_landfall_pad * 0.7)
    # Zone 3 (Z 760..990): Stratified mesas & plateaus (Y 95..220) via smooth quantization
    z3_mask = smoothstep(750.0, 795.0, zz) * smoothstep(995.0, 955.0, zz)
    raw_plateau = 105.0 + 95.0 * ridge_detail + 25.0 * smoothstep(0.2, 0.75, cae_score)
    terraced_plateau = np.floor(raw_plateau / 16.0) * 16.0 + np.clip((raw_plateau % 16.0) - 8.0, 0.0, 8.0) * 1.6
    cae_h = cae_h * (1.0 - z3_mask) + terraced_plateau * z3_mask
    # Zone 4 (Z 990..1210): Glacial peaks & ice-walls (Y 64..245)
    cae_h += z4_frac * (115.0 * (ridge_detail ** 1.2) + 25.0 * a7_island)

    height = np.where(caelum_land_mask, cae_h, height)

    # =========================================================================
    # 4. ASHVEIL CONTINENT (X 640..1240, Z 35..265, land >= 95,000, sheer cliffs)
    # =========================================================================
    ax0, az0, ax1, az1 = config.BBOX_ASHVEIL
    acx, acz = 940.0, 150.0
    # Superellipse shield yielding ~108,000-112,000 land columns inside 640..1240, 35..265
    adx = np.abs(wx_meso - acx) / 282.0
    adz = np.abs(wz_meso - acz) / 104.0
    ash_super = (adx ** 2.6 + adz ** 2.6) ** (1.0 / 2.6)
    ash_score = (1.03 - ash_super) + 0.08 * coast_fbm
    # Hard envelope inside 640..1240, 35..265
    ash_bound = (xx >= ax0) & (xx <= ax1) & (zz >= az0) & (zz <= az1)
    ashveil_land_mask = ash_bound & (ash_score > 0.0)

    # Distance from ocean outside Ashveil -> sheer coastal cliff wall (Y 62 -> 115..138)
    d_ash_coast = ndimage.distance_transform_edt(ashveil_land_mask).astype(np.float32)
    cliff_rise = smoothstep(0.0, 4.5, d_ash_coast)
    rim_crest = np.exp(-0.5 * ((d_ash_coast - 6.0) / 5.5) ** 2) * (18.0 + 10.0 * coast_fbm)
    # Interior plateau gently settles around Y 96..112
    ash_plateau = 96.0 + 8.0 * fbm(xx, zz, 0.012, 3, seed=config.SEED + 200) + 2.0 * detail_fbm
    ash_h = 62.0 + cliff_rise * (ash_plateau + 20.0 - 62.0) + rim_crest
    # Gently ease far interior (d_coast > 14) toward emerald plains Y 94..108
    interior_t = smoothstep(8.0, 20.0, d_ash_coast)
    ash_h = ash_h * (1.0 - interior_t) + ash_plateau * interior_t

    # Carve exactly 2 narrow canyon landings: SW (790, 228) & SE (1055, 222)
    for lx, lz_in in [(790.0, 222.0), (1055.0, 218.0)]:
        # Sinuous narrow canyon path south to the actual cliff shoreline
        canyon_x = lx + 4.0 * np.sin((zz - lz_in) * 0.14)
        c_dist = np.abs(xx - canyon_x)
        center_land = ashveil_land_mask & (c_dist <= 2.5) & (zz >= lz_in)
        lz_coast = float(zz[center_land].max())
        # Fill any tiny 1-px coastal notch inside the canyon mouth so floor exits uniformly at lz_coast
        ashveil_land_mask |= (ash_bound & (c_dist <= 2.5) & (zz >= lz_in) & (zz <= lz_coast))
        c_mask = smoothstep(6.0, 2.2, c_dist) * smoothstep(lz_in - 6.0, lz_in + 6.0, zz) * smoothstep(lz_coast + 3.0, lz_coast - 0.5, zz)
        ramp_t = np.clip((lz_coast - zz) / max(lz_coast - lz_in, 1.0), 0.0, 1.0)
        canyon_floor = 63.0 + ramp_t * 35.0
        ash_h = np.where(ashveil_land_mask & (c_mask > 0.02), ash_h * (1.0 - c_mask) + canyon_floor * c_mask, ash_h)

    height = np.where(ashveil_land_mask, ash_h, height)
    d_ash_coast = ndimage.distance_transform_edt(ashveil_land_mask).astype(np.float32)

    return {
        "height": height.astype(np.float32),
        "solaris_mask": sol_land_mask,
        "caelum_mask": caelum_land_mask,
        "ashveil_mask": ashveil_land_mask,
        "ashveil_d_coast": d_ash_coast,
    }
