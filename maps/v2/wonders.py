"""Stage 3: 5 Solaris Wilds, 7 Original Natural Wonders (W1..W7), Caelum Canyon/Mesas, HAMLET_BOX, and 7 Caveat-1 Precedence Rules."""

from __future__ import annotations

import numpy as np

from . import config
from .noise import domain_warp, fbm, smoothstep, worley_noise


def _dist_segment(xx: np.ndarray, zz: np.ndarray, x0: float, z0: float, x1: float, z1: float) -> np.ndarray:
    vx = x1 - x0
    vz = z1 - z0
    denom = vx * vx + vz * vz + 1e-8
    t = np.clip(((xx - x0) * vx + (zz - z0) * vz) / denom, 0.0, 1.0)
    return np.hypot(xx - (x0 + t * vx), zz - (z0 + t * vz))


def apply_wilds_and_wonders(macro: dict[str, np.ndarray]) -> dict[str, np.ndarray]:
    """Sculpt wilds, wonders W1..W7, Caelum canyon/altar, and HAMLET_BOX respecting all carving-precedence rules."""
    height = macro["height"].copy()
    sol_mask = macro["solaris_mask"]
    cae_mask = macro["caelum_mask"]
    ash_mask = macro["ashveil_mask"]
    ash_d_coast = macro["ashveil_d_coast"]

    H, W = height.shape
    zz, xx = np.mgrid[0:H, 0:W].astype(np.float32)

    lake_water_y = np.full((H, W), config.MIN_Y, dtype=np.int16)
    dry_basin_mask = np.zeros((H, W), dtype=bool)

    wx, wz = domain_warp(xx, zz, amp=5.0, freq=0.05, octaves=2, seed=config.SEED + 301)
    tex = fbm(xx, zz, base_freq=0.07, octaves=3, seed=config.SEED + 302)

    # =========================================================================
    # A. ASHVEIL W7: Silent Mirror Lakes & Concentric First-Testbed Terraces
    # =========================================================================
    # Strictly inside perimeter cliff rim (d_coast >= 11 px)
    w7_cx, w7_cz = config.W7_CENTER
    r_w7 = np.hypot(xx - w7_cx, zz - w7_cz)
    inside_ash_safe = ash_mask & (ash_d_coast >= 11.0)

    # 95 px radius concentric stepped terraces (X 845..1035, Z 55..245) - subtle 1..3 block steps
    in_terrace = inside_ash_safe & (r_w7 <= config.W7_TERRACE_RADIUS)
    # 3 subtle concentric terrace rings (radius 35, 65, 95) with ~2.0m relief
    concentric_wave = np.sin(r_w7 * (2.0 * np.pi / 28.0)) * 1.3
    step_ring = np.where(r_w7 <= 95.0, (np.floor(r_w7 / 24.0) % 2) * 1.4 - 0.7, 0.0)
    height = np.where(in_terrace, height + concentric_wave * 0.6 + step_ring, height)

    # 40 px orthogonal low-amplitude drainage ditches (1..3 blocks deep, strictly inside d_coast >= 13 px)
    gx_dist = np.abs(((xx - w7_cx + 20.0) % 40.0) - 20.0)
    gz_dist = np.abs(((zz - w7_cz + 20.0) % 40.0) - 20.0)
    w7_ditch_mask = inside_ash_safe & (ash_d_coast >= 13.0) & (r_w7 <= 125.0) & ((gx_dist <= 1.1) | (gz_dist <= 1.1))
    height = np.where(w7_ditch_mask, height - 2.0, height)

    # 3 Highland Mirror Lakes in Ashveil (water_y = 96, 102, 102)
    w7_lakes = [
        (940.0, 150.0, 26.0, 18.0, 96),   # central mirror lake
        (890.0, 128.0, 16.0, 12.0, 102),  # NW mirror lake
        (992.0, 134.0, 17.0, 13.0, 102),  # NE mirror lake
    ]
    w7_lake_mask = np.zeros((H, W), dtype=bool)
    for lx, lz, rx, rz, wy in w7_lakes:
        d = np.hypot((wx - lx) / rx, (wz - lz) / rz)
        rim = (d >= 0.86) & (d <= 1.35) & inside_ash_safe
        # Ensure gentle rim holds lake level cleanly (no 0.88..0.92 leak annulus)
        height = np.where(rim, np.maximum(height, float(wy + 2.5)), height)
        in_bed = (d < 0.88) & inside_ash_safe
        bed_y = float(wy - 6.0) + smoothstep(0.0, 0.88, d) * 5.0 + 0.8 * tex
        height = np.where(in_bed, np.minimum(height, bed_y), height)
        wet = in_bed & (height < wy)
        lake_water_y = np.where(wet, wy, lake_water_y)
        w7_lake_mask |= wet

    w7_mask = inside_ash_safe & (r_w7 <= config.W7_TERRACE_RADIUS + 4.0)

    # =========================================================================
    # B. CAELUM W6 (Caldera Sea & Magnetic Sky-Arch) + Grand Canyon + Sanctums
    # =========================================================================
    # W6 Caldera Sea: X 1420..1535, Z 655..775, water_y = 72
    w6_x0, w6_z0, w6_x1, w6_z1 = config.BBOX_W6_CAELUM_CALDERA
    w6_cx, w6_cz = 1478.0, 715.0
    r_w6 = np.hypot((wx - w6_cx) / 52.0, (wz - w6_cz) / 54.0)
    in_w6_box = (xx >= w6_x0) & (xx <= w6_x1) & (zz >= w6_z0) & (zz <= w6_z1)
    # Caldera rim ridge (r ~ 0.85..1.18) with magnetic spires Y 165..245
    rim_ring = np.exp(-0.5 * ((r_w6 - 0.96) / 0.14) ** 2)
    f1_w6, _ = worley_noise((H, W), cell_size=13.0, seed=config.SEED + 310, bbox=(w6_x0, w6_z0, w6_x1, w6_z1))
    arch_spires = np.zeros((H, W), dtype=np.float32)
    arch_spires[w6_z0:w6_z1 + 1, w6_x0:w6_x1 + 1] = np.clip(1.0 - f1_w6 * 1.7, 0.0, 1.0) ** 1.8 * 85.0
    height = np.where(in_w6_box & cae_mask, np.maximum(height, 78.0 + rim_ring * (65.0 + arch_spires)), height)

    # Caldera lake floor (r < 0.78), keeping western spillway open near Z~692..702
    caldera_bowl = (r_w6 < 0.78) & in_w6_box
    anchor_r = np.hypot(xx - 1480.0, zz - 715.0)
    anchor_island = smoothstep(14.0, 5.0, anchor_r)
    bowl_y = 52.0 + smoothstep(0.0, 0.78, r_w6) * 18.0 + 2.0 * tex
    height = np.where(caldera_bowl, np.minimum(height, bowl_y), height)
    # Central dimensional_anchor_core reef island (1480, 715, Y~96)
    height = np.where(anchor_r < 14.0, np.maximum(height, 66.0 + anchor_island * 31.0), height)
    w6_wet = caldera_bowl & (height < 72.0) & (anchor_r >= 10.5)
    lake_water_y = np.where(w6_wet, 72, lake_water_y)
    # Breach western rim cleanly around (1446..1395, 696..700) for spillway river to caelum-landfall fjord
    spill_w6 = smoothstep(7.5, 2.0, _dist_segment(xx, zz, 1448.0, 700.0, 1395.0, 695.0))
    height = np.where(spill_w6 > 0.1, np.minimum(height, 73.0 - spill_w6 * 5.0), height)
    w6_mask = in_w6_box & (cae_mask | w6_wet)

    # Caelum Zone 3 Grand Canyon (Z 780..960, dry Y 54..66!) + Sanctum Mesas
    canyon_pts = [(1465, 782), (1495, 835), (1535, 882), (1515, 932), (1482, 968)]
    d_can = np.full((H, W), 1e6, dtype=np.float32)
    for p0, p1 in zip(canyon_pts[:-1], canyon_pts[1:]):
        d_can = np.minimum(d_can, _dist_segment(wx, wz, p0[0], p0[1], p1[0], p1[1]))
    can_carve = smoothstep(16.0, 4.5, d_can) * smoothstep(775.0, 795.0, zz) * smoothstep(975.0, 950.0, zz)
    caelum_canyon_mask = (can_carve > 0.35) & cae_mask
    height = np.where(can_carve > 0.05, height * (1.0 - can_carve) + (56.0 + 3.0 * tex) * can_carve, height)
    dry_basin_mask |= (can_carve > 0.25) & cae_mask

    # Carve clean elevated sanctum mesas/shelves on Caelum Zone 3:
    # Death Counter Sanctum (1515, 865, Y~118)
    dc_r = np.hypot(xx - 1515.0, zz - 865.0)
    dc_pad = smoothstep(11.0, 4.0, dc_r)
    height = np.where(dc_r < 11.0, height * (1.0 - dc_pad) + 118.0 * dc_pad, height)
    dry_basin_mask &= (dc_r >= 7.0)
    # Central Final Summon Altar circular mesa (1495, 825, Y~134)
    alt_r = np.hypot(xx - 1495.0, zz - 825.0)
    alt_pad = smoothstep(12.0, 4.5, alt_r)
    height = np.where(alt_r < 12.0, height * (1.0 - alt_pad) + 134.0 * alt_pad, height)
    dry_basin_mask &= (alt_r >= 8.0)

    # =========================================================================
    # C. SOLARIS 5 WILDS (Strict Carving Order)
    # =========================================================================
    # 1. Thunder Mountain (X 245..340, Z 445..555, Y 145..265)
    tx0, tz0, tx1, tz1 = config.BBOX_WILD_THUNDER
    in_thunder = sol_mask & (xx >= tx0) & (xx <= tx1) & (zz >= tz0) & (zz <= tz1)
    f1_th, _ = worley_noise((H, W), cell_size=12.0, seed=config.SEED + 320, bbox=(tx0, tz0, tx1, tz1))
    spires_th = np.zeros((H, W), dtype=np.float32)
    spires_th[tz0:tz1 + 1, tx0:tx1 + 1] = np.clip(1.0 - f1_th * 1.85, 0.0, 1.0) ** 1.7 * 52.0
    th_env = smoothstep(46.0, 14.0, np.hypot(xx - 292.0, zz - 500.0))
    height = np.where(in_thunder, np.minimum(262.0, np.maximum(height, 148.0) + spires_th * th_env), height)
    # Angel 1 sanctuary plateau at (295, 485)
    a1_r = np.hypot(xx - 295.0, zz - 485.0)
    a1_pad = smoothstep(8.0, 3.0, a1_r)
    height = np.where(a1_r < 8.0, height * (1.0 - a1_pad) + 195.0 * a1_pad, height)
    wild_thunder = in_thunder & (height >= 145.0)

    # 2. Undead Plains (X 635..780, Z 770..895, Y 68..86 + dry sinkhole Y 52..62)
    ux0, uz0, ux1, uz1 = config.BBOX_WILD_UNDEAD
    in_undead_box = (xx >= ux0) & (xx <= ux1) & (zz >= uz0) & (zz <= uz1)
    in_undead = sol_mask & in_undead_box
    u_env = smoothstep(1.05, 0.25, np.hypot((wx - 708.0) / 70.0, (wz - 832.0) / 60.0))
    steppe_y = 75.0 + 6.5 * fbm(xx, zz, 0.025, 3, seed=config.SEED + 330) + 1.5 * tex
    height = np.where(in_undead & (u_env > 0.1), height * (1.0 - u_env * 0.85) + steppe_y * (u_env * 0.85), height)
    # Coastal sill along southern Undead bbox edge so ocean_mask never intrudes into sinkhole bbox
    height = np.where(in_undead_box & (zz >= 855), np.maximum(height, 66.5 + 1.5 * tex), height)
    in_undead = in_undead_box & (sol_mask | (height >= 64.0))
    # 3 sunken limestone sinkholes (dry Y 52..62!)
    sinkholes = [(695.0, 825.0, 17.0), (742.0, 845.0, 15.0), (675.0, 858.0, 13.0)]
    wild_undead_sinkhole = np.zeros((H, W), dtype=bool)
    for sx, sz, sr in sinkholes:
        sd = np.hypot(wx - sx, wz - sz)
        # Dry outer rim prevents marsh/river/ocean spillover into sinkholes
        s_rim = in_undead_box & (sd >= sr) & (sd <= sr * 1.35)
        height = np.where(s_rim, np.maximum(height, 68.5 + tex), height)
        height = np.where(in_undead_box & (sd < sr), np.minimum(height, 53.0 + (sd / sr) * 14.0 + tex), height)
        wild_undead_sinkhole |= in_undead_box & ((sd < sr * 0.85) | ((sd < sr * 1.05) & (height <= 63.5)))
    dry_basin_mask |= wild_undead_sinkhole | (in_undead_box & (height <= 63.5))
    wild_undead = in_undead_box & sol_mask
    # Ensure entire Undead bbox stays outside ocean if raised above sea level
    wild_undead |= (in_undead_box & (height > 62.5))

    # 3. Great Marsh (X 865..975, Z 700..785, Y 61..68, water_y = 64)
    gx0, gz0, gx1, gz1 = config.BBOX_WILD_GREAT_MARSH
    in_great_marsh = sol_mask & (xx >= gx0) & (xx <= gx1) & (zz >= gz0) & (zz <= gz1)
    marsh_noise = fbm(wx, wz, 0.055, 3, seed=config.SEED + 340)
    gm_h = 63.5 + 3.8 * marsh_noise
    gm_env = smoothstep(1.08, 0.3, np.hypot((xx - 920.0) / 56.0, (zz - 742.0) / 42.0))
    height = np.where(in_great_marsh & (gm_env > 0.1), height * (1.0 - gm_env * 0.9) + gm_h * (gm_env * 0.9), height)
    gm_wet = in_great_marsh & (gm_env > 0.25) & (height < 64.0)
    lake_water_y = np.where(gm_wet, 64, lake_water_y)
    wild_great_marsh = in_great_marsh & (gm_env > 0.2)

    # 4. Rot Marsh (X 915..1025, Z 775..870, Y 58..67, water_y = 63..64)
    # Caveat 1 Rule 5: Overrides/blends the 10px ecotone (915..975, 775..785) with Great Marsh
    rx0, rz0, rx1, rz1 = config.BBOX_WILD_ROT_MARSH
    in_rot_marsh = sol_mask & (xx >= rx0) & (xx <= rx1) & (zz >= rz0) & (zz <= rz1)
    rot_noise = fbm(wx + 50.0, wz - 30.0, 0.06, 3, seed=config.SEED + 350)
    rm_h = 62.5 + 4.0 * rot_noise
    rm_env = smoothstep(1.08, 0.28, np.hypot((xx - 970.0) / 55.0, (zz - 822.0) / 47.0))
    height = np.where(in_rot_marsh & (rm_env > 0.1), height * (1.0 - rm_env * 0.92) + rm_h * (rm_env * 0.92), height)
    # Raised red-mushroom dry dike path through Rot Marsh for d-overrank-01 & Angel 3 (965, 815)
    dike_d = _dist_segment(wx, wz, 922.0, 810.0, 965.0, 815.0)
    dike_d = np.minimum(dike_d, _dist_segment(wx, wz, 965.0, 815.0, 1005.0, 842.0))
    dike_mask = in_rot_marsh & (dike_d < 4.5)
    height = np.where(dike_mask, np.maximum(height, 65.5 + 0.5 * tex), height)
    rm_wet = in_rot_marsh & (rm_env > 0.25) & (height < 63.0) & (~dike_mask)
    lake_water_y = np.where(rm_wet, 63, lake_water_y)
    wild_rot_marsh = in_rot_marsh & (rm_env > 0.2)
    # Blend ecotone region
    wild_great_marsh &= ~wild_rot_marsh

    # 5. Night City (등잔가 X 962..1022, Z 650..710, Y 65..74, dry canals water_y = 63)
    # Caveat 1 Rule 6: Overrides Great Marsh SW corner (962..975, 700..710) so 등잔가 stays dry/embanked
    nx0, nz0, nx1, nz1 = config.BBOX_NIGHT_CITY
    in_night = (xx >= nx0) & (xx <= nx1) & (zz >= nz0) & (zz <= nz1)
    # Urban embankments Y 66..73
    embank_h = 68.5 + 2.5 * fbm(xx, zz, 0.04, 2, seed=config.SEED + 360)
    height = np.where(in_night, embank_h, height)
    # Orthogonal urban canal channels (bounded inside 966..1022 x 654..705 so perimeter embankments keep K05 connected)
    canal_x = ((np.abs(xx - 979.0) <= 1.0) | (np.abs(xx - 1005.0) <= 1.0)) & (zz >= 654.0) & (zz <= 705.0)
    canal_z = ((np.abs(zz - 667.0) <= 1.0) | (np.abs(zz - 693.0) <= 1.0)) & (xx >= 966.0)
    night_city_canal_mask = in_night & (canal_x | canal_z)
    height = np.where(night_city_canal_mask, 60.0, height)
    lake_water_y = np.where(night_city_canal_mask, 63, lake_water_y)
    night_city_mask = in_night
    # Precedence override over Great Marsh
    wild_great_marsh &= ~night_city_mask

    # =========================================================================
    # D. SOLARIS WONDERS W1..W5 (Strict Caveat 1 Rules 2, 3, 4, 7)
    # =========================================================================
    # W4 White Salt Lake (X 405..475, Z 665..725, water_y = 69)
    # Caveat 1 Rule 2: Carves northern skirt of White-Oath Escarpment (405..475, 708..725)
    w4x0, w4z0, w4x1, w4z1 = config.BBOX_W4_SALT_LAKE
    in_w4 = sol_mask & (xx >= w4x0) & (xx <= w4x1) & (zz >= w4z0) & (zz <= w4z1)
    r_w4 = np.hypot((wx - 440.0) / 31.0, (wz - 695.0) / 25.0)
    # Perimeter limestone containment rim (Y >= 74)
    w4_rim = in_w4 & (r_w4 >= 0.85) & (r_w4 <= 1.22)
    height = np.where(w4_rim, np.maximum(height, 74.5 + tex), height)
    w4_bed = in_w4 & (r_w4 < 0.85)
    height = np.where(w4_bed, 56.0 + smoothstep(0.0, 0.85, r_w4) * 11.0 + 0.8 * tex, height)
    # Submerged/half-emergent aqueduct ruins & dry reef landing pier
    aqueduct = w4_bed & (np.abs(zz - 695.0) <= 1.8) & ((np.abs((xx - 440.0) % 10.0 - 5.0)) <= 2.2)
    height = np.where(aqueduct, 70.5, height)
    w4_wet = w4_bed & (height < 69.0)
    lake_water_y = np.where(w4_wet, 69, lake_water_y)
    w4_mask = in_w4 & (r_w4 <= 1.15)

    # W1 Vitrified Great Rift (X 690..750, Z 485..545, Y 44..138)
    # Caveat 1 Rule 3: Carves into NW flank of Star-Pendulum Divide (735..750, 525..545)
    w1x0, w1z0, w1x1, w1z1 = config.BBOX_W1_VITRIFIED_RIFT
    in_w1 = (xx >= w1x0) & (xx <= w1x1) & (zz >= w1z0) & (zz <= w1z1) & (zz <= 540.0)
    d_rift = _dist_segment(wx, wz, 702.0, 495.0, 742.0, 533.0)
    rift_t = smoothstep(22.0, 2.0, d_rift)
    # Terraced obsidian canyon walls (stepped 12m shelves) down to dry floor Y=44..52
    raw_rift_y = 128.0 - rift_t * 84.0
    terraced_rift_y = np.floor(raw_rift_y / 12.0) * 12.0 + (raw_rift_y % 12.0) * 0.35 + tex
    height = np.where(in_w1 & (rift_t > 0.08), np.minimum(height, terraced_rift_y), height)
    # Angel 2 sanctuary shelf at (720, 515, Y~82)
    a2_r = np.hypot(xx - 720.0, zz - 515.0)
    a2_pad = smoothstep(6.5, 2.5, a2_r)
    height = np.where(a2_r < 6.5, height * (1.0 - a2_pad) + 82.0 * a2_pad, height)
    dry_basin_mask |= (in_w1 & (rift_t > 0.22))
    w1_mask = in_w1 & (rift_t > 0.08)

    # Caveat 1 Rule 7: Solid vitrified rock sill/dam (Y >= 76..80) separating 별거울 호수 (water_y=70) from W1!
    sill_zone = (xx >= 650.0) & (xx <= 745.0) & (zz >= 539.0) & (zz <= 546.0)
    height = np.where(sill_zone, np.maximum(height, 77.0 + 1.5 * tex), height)
    dry_basin_mask &= ~sill_zone

    # Lacus Speculum (별거울 호수 X 645..720, Z 546..595, water_y = 70)
    ls_d = np.hypot((wx - 682.0) / 32.0, (wz - 571.0) / 21.0)
    ls_bed = (ls_d < 0.90) & (zz >= 547.0) & (zz <= 595.0) & (xx >= 645.0) & (xx <= 720.0)
    height = np.where(ls_bed, np.minimum(height, 58.0 + ls_d * 10.0), height)
    # Ensure south/west/east banks of Lacus Speculum hold water_y=70 cleanly
    ls_rim = (ls_d >= 0.88) & (ls_d <= 1.15) & (zz >= 547.0) & (xx <= 725.0)
    height = np.where(ls_rim, np.maximum(height, 73.0), height)
    # East spillway outlet from Lacus Speculum (712, 576) -> (765, 610)
    ls_out_d = _dist_segment(xx, zz, 710.0, 574.0, 765.0, 610.0)
    ls_out = smoothstep(5.5, 1.5, ls_out_d)
    height = np.where(ls_out > 0.1, np.minimum(height, 69.5 - ls_out * 2.5), height)
    ls_wet = ls_bed & (height < 70.0)
    lake_water_y = np.where(ls_wet, 70, lake_water_y)
    lacus_speculum_mask = ls_wet

    # W2 Crystal Cascade Basin (X 785..845, Z 515..575, 3 tiers water_y=132, 108, 86)
    # Caveat 1 Rule 4: Carves 3-tier amphitheater into south slope of Star-Pendulum Divide
    w2x0, w2z0, w2x1, w2z1 = config.BBOX_W2_CRYSTAL_CASCADE
    in_w2 = (xx >= w2x0) & (xx <= w2x1) & (zz >= w2z0) & (zz <= w2z1)
    # 3 descending pools along Z: North tier (815, 522, wy=132), Mid (815, 543, wy=108), South (815, 564, wy=86)
    tiers = [(815.0, 522.0, 7.2, 132), (815.0, 543.0, 7.2, 108), (815.0, 564.0, 7.2, 86)]
    w2_wet_all = np.zeros((H, W), dtype=bool)
    for tx, tz, tr, twy in tiers:
        td = np.hypot(xx - tx, zz - tz)
        # Rim holds each tier
        t_rim = in_w2 & (td >= tr * 0.85) & (td <= tr * 1.25)
        height = np.where(t_rim, np.maximum(height, float(twy + 2.5)), height)
        # Pool bed
        t_bed = in_w2 & (td < tr * 0.85)
        height = np.where(t_bed, float(twy - 5.0) + (td / tr) * 3.5, height)
        t_wet = t_bed & (height < twy)
        lake_water_y = np.where(t_wet, twy, lake_water_y)
        w2_wet_all |= t_wet
    # Stepped 1-px spillway connecting tier1 -> tier2 -> tier3 -> south rim notch (815, 578) with max 3 blocks/step
    w2_steps = {
        529: 129, 530: 126, 531: 123, 532: 120, 533: 117, 534: 114, 535: 111, 536: 108,
        550: 105, 551: 102, 552: 99, 553: 96, 554: 93, 555: 90, 556: 88, 557: 86,
    }
    for sz_i in range(522, 579):
        if sz_i <= 528:
            swy = 132
        elif sz_i in w2_steps:
            swy = w2_steps[sz_i]
        elif sz_i <= 549:
            swy = 108
        elif sz_i <= 570:
            swy = 86
        else:
            swy = max(80, int(round(86.0 - 0.7 * (sz_i - 570))))
        height[sz_i, 815] = min(float(height[sz_i, 815]), float(swy - 2))
        height[sz_i, 814] = max(float(height[sz_i, 814]), float(swy + 1))
        height[sz_i, 816] = max(float(height[sz_i, 816]), float(swy + 1))
    w2_mask = in_w2

    # W3 Primordial Great-Tree Deepwood (X 785..855, Z 690..755, Y 72..126)
    w3x0, w3z0, w3x1, w3z1 = config.BBOX_W3_GREAT_TREE
    in_w3 = sol_mask & (xx >= w3x0) & (xx <= w3x1) & (zz >= w3z0) & (zz <= w3z1)
    r_w3 = np.hypot(xx - 820.0, zz - 722.0)
    ang_w3 = np.arctan2(zz - 722.0, xx - 820.0)
    root_spokes = (0.5 + 0.5 * np.cos(ang_w3 * 5.0 + r_w3 * 0.12)) * smoothstep(35.0, 12.0, r_w3) * smoothstep(4.0, 12.0, r_w3)
    w3_h = 78.0 + root_spokes * 38.0 + 4.0 * tex
    w3_env = smoothstep(36.0, 14.0, r_w3)
    height = np.where(in_w3, height * (1.0 - w3_env * 0.8) + w3_h * (w3_env * 0.8), height)
    w3_mask = in_w3 & (r_w3 <= 34.0)

    # W5 Resonant Basalt Choir (X 145..195, Z 500..560, Y 62..138)
    w5x0, w5z0, w5x1, w5z1 = config.BBOX_W5_BASALT_CHOIR
    in_w5 = (xx >= w5x0) & (xx <= w5x1) & (zz >= w5z0) & (zz <= w5z1)
    f1_w5, f2f1_w5 = worley_noise((H, W), cell_size=7.0, seed=config.SEED + 370, bbox=(w5x0, w5z0, w5x1, w5z1))
    cols_w5 = np.zeros((H, W), dtype=np.float32)
    # Quantized hexagonal pipe heights
    col_step = np.floor((1.0 - f1_w5) * 6.0) / 6.0
    cols_w5[w5z0:w5z1 + 1, w5x0:w5x1 + 1] = col_step * 58.0
    w5_env = smoothstep(32.0, 10.0, np.hypot(xx - 172.0, zz - 530.0))
    height = np.where(in_w5 & sol_mask, np.maximum(height, 74.0 + cols_w5 * w5_env), height)
    w5_mask = in_w5 & (w5_env > 0.15)

    # =========================================================================
    # E. HAMLET_BOX (X 605..670, Z 605..655) & Isolated Iron Golem Arena
    # =========================================================================
    hx0, hz0, hx1, hz1 = config.HAMLET_BOX
    ax0, az0, ax1, az1 = config.ARENA_BOX
    in_hamlet = (xx >= hx0) & (xx <= hx1) & (zz >= hz0) & (zz <= hz1)
    # Southern fertile valley (Z 619..655 -> Y ~ 79..82), Northern backing hill (Z 605..618 -> Y 95..114)
    valley_t = smoothstep(615.0, 623.0, zz)
    hamlet_target = (102.0 + 8.0 * smoothstep(616.0, 605.0, zz) + 2.0 * tex) * (1.0 - valley_t) + (80.0 + 1.5 * tex) * valley_t
    # Smooth blend at HAMLET_BOX margins
    hx_w = np.minimum(smoothstep(hx0 - 5.0, hx0 + 5.0, xx), smoothstep(hx1 + 5.0, hx1 - 5.0, xx))
    hz_w = np.minimum(smoothstep(hz0 - 5.0, hz0 + 5.0, zz), smoothstep(hz1 + 5.0, hz1 - 5.0, zz))
    hw = hx_w * hz_w
    height = np.where(hw > 0.01, height * (1.0 - hw) + hamlet_target * hw, height)

    # Flat stone-walled Iron Golem arena pad (656..668, 626..636) -> exact Y = 80
    in_arena = (xx >= ax0) & (xx <= ax1) & (zz >= az0) & (zz <= az1)
    height = np.where(in_arena, 80.0, height)
    # Test hamlet spawn pad around (625, 628) -> exact Y = 80
    in_spawn_pad = (np.abs(xx - 625.0) <= 3.0) & (np.abs(zz - 628.0) <= 3.0)
    height = np.where(in_spawn_pad, 80.0, height)

    # Reinforce small rocky sea-stack islets in the 3 ocean hazard zones (post-erosion)
    for ox, oz, r_out, r_in, peak_y in [
        (1182.0, 570.0, 5.0, 2.0, 68.0),  # Maelstrom shipwreck reef (d-sea-s-01)
        (1182.0, 820.0, 6.0, 2.5, 73.0),  # Razor-Reef lighthouse islet (d-sea-ss-01)
        (1115.0, 315.0, 5.0, 2.0, 68.0),  # Abyssal Trench buoy rock (d-sea-a-01)
    ]:
        r_islet = np.hypot(xx - ox, zz - oz)
        w_islet = smoothstep(r_out, r_in, r_islet)
        height = np.where(r_islet < r_out, np.maximum(height, 56.0 + w_islet * (peak_y - 56.0)), height)

    return {
        "height": height.astype(np.float32),
        "lake_water_y": lake_water_y,
        "dry_basin_mask": dry_basin_mask,
        "w1_mask": w1_mask,
        "w2_mask": w2_mask,
        "w3_mask": w3_mask,
        "w4_mask": w4_mask,
        "w5_mask": w5_mask,
        "w6_mask": w6_mask,
        "w6_wet_mask": w6_wet,
        "w2_wet_mask": w2_wet_all,
        "w7_mask": w7_mask,
        "w7_lake_mask": w7_lake_mask,
        "w7_ditch_mask": w7_ditch_mask,
        "wild_great_marsh": wild_great_marsh,
        "wild_rot_marsh": wild_rot_marsh,
        "wild_thunder": wild_thunder,
        "wild_undead": wild_undead,
        "wild_undead_sinkhole": wild_undead_sinkhole,
        "night_city_mask": night_city_mask,
        "night_city_canal_mask": night_city_canal_mask,
        "caelum_canyon_mask": caelum_canyon_mask,
        "lacus_speculum_mask": lacus_speculum_mask,
        "hamlet_box_mask": in_hamlet,
    }
