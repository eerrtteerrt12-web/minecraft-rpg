package com.isekai.combat.shared.motion;

import com.isekai.combat.shared.math.Vec3;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 플레이어 모션 한 개(클립)의 판독기. 00번 3.1 "하나의 모션 = 화면 + 판정":
 * <ul>
 *   <li>플레이어 리그({@code player_rig.geo.json})의 뼈대와 {@code player_sword_combat.animation.json}의 키프레임으로
 *       정방향 기구학을 계산하고, {@code right_item} 뼈에 붙은 검 모델({@code w01_apprentice_straight_sword.geo.json})의
 *       {@code sword_hilt}·{@code sword_tip} 로케이터 위치를 얻는다.</li>
 *   <li>서버는 이 값으로 판정하고, 클라이언트는 같은 {@link RigPose}로 팔·몸·검을 그린다.</li>
 *   <li>좌표 표나 하드코딩된 예비 좌표는 없다.</li>
 * </ul>
 */
public final class MotionTrack {

    public static final String PLAYER_RIG_RESOURCE = "/assets/isekaicombat/geckolib/models/entity/player_rig.geo.json";
    public static final String SWORD_GEO_RESOURCE = "/assets/isekaicombat/geckolib/models/item/w01_apprentice_straight_sword.geo.json";
    public static final String PLAYER_ANIM_RESOURCE = "/assets/isekaicombat/player_animations/player_sword_combat.animation.json";

    /** 02번 5장: 휘기·흔들림 회전 중심 = 오른쪽 어깨 */
    public static final Vec3 RIGHT_SHOULDER_PIVOT = new Vec3(0.30, 1.40, 0.00);
    /** [피드백3] 0.05 → 0.15 (Tuning.bladeCapsuleRadius 와 같은 값. 판정은 Tuning 값을 씀) */
    public static final double DEFAULT_CAPSULE_RADIUS = 0.15;
    public static final String ITEM_BONE = "right_item";
    public static final String RIGHT_ARM_BONE = "right_arm";

    /** 리그·검·모션 파일 묶음(한 번만 읽음) */
    public static final class Assets {
        public final GeoSkeleton rig;
        public final GeoSkeleton sword;
        public final AnimLibrary library;
        public final Vec3 hiltRestPx;
        public final Vec3 tipRestPx;
        public final Map<String, MotionTrack> tracks;

        Assets(GeoSkeleton rig, GeoSkeleton sword, AnimLibrary library) {
            this.rig = rig;
            this.sword = sword;
            this.library = library;
            Vec3 itemPivot = rig.bone(ITEM_BONE).pivotPx;
            Vec3 h = sword.locatorPx("sword_hilt");
            Vec3 t = sword.locatorPx("sword_tip");
            if (h == null || t == null) throw new IllegalStateException("검 모델에 sword_hilt / sword_tip 로케이터가 없습니다");
            this.hiltRestPx = itemPivot.add(h);
            this.tipRestPx = itemPivot.add(t);
            Map<String, MotionTrack> m = new LinkedHashMap<>();
            for (AnimLibrary.Clip c : library.clips().values()) m.put(c.name, new MotionTrack(this, c));
            this.tracks = Collections.unmodifiableMap(m);
        }

        public double bladeLengthBlocks() { return hiltRestPx.distanceTo(tipRestPx) / 16.0; }
    }

    private static volatile Assets assets;

    public static Assets assets() {
        Assets a = assets;
        if (a == null) {
            synchronized (MotionTrack.class) {
                if (assets == null) {
                    assets = new Assets(GeoSkeleton.loadResource(PLAYER_RIG_RESOURCE),
                            GeoSkeleton.loadResource(SWORD_GEO_RESOURCE),
                            AnimLibrary.loadResource(PLAYER_ANIM_RESOURCE));
                }
                a = assets;
            }
        }
        return a;
    }

    public static Map<String, MotionTrack> loadFromClasspath() {
        return assets().tracks;
    }

    public static MotionTrack get(String id) {
        return assets().tracks.get(id);
    }

    private final Assets owner;
    private final AnimLibrary.Clip clip;

    private MotionTrack(Assets owner, AnimLibrary.Clip clip) {
        this.owner = owner;
        this.clip = clip;
    }

    public String animationId() { return clip.name; }
    public AnimLibrary.Clip clip() { return clip; }
    public double totalTicks() { return clip.lengthTicks; }
    public double activeStartTick() { return clip.activeStart(); }
    public double activeEndTick() { return clip.activeEnd(); }
    public double activeDurationTicks() { return Math.max(0, activeEndTick() - activeStartTick()); }
    public double marker(String name, double def) { return clip.marker(name, def); }
    public boolean hasMarker(String name) { return clip.hasMarker(name); }

    /**
     * 휘기·흔들림 적용 비율: 준비 0 → 유효 구간 동안 0→1 → 회복 동안 1→0(자세 복귀).
     * 판정은 유효 구간에서만 하므로 회복 구간 값은 그림에만 쓰인다.
     */
    public double curveProgress(double t) {
        double s = activeStartTick(), e = activeEndTick();
        if (e <= s || t <= s) return 0;
        if (t <= e) return (t - s) / (e - s);
        double rec = totalTicks() - e;
        if (rec <= 0) return 1;
        return Math.max(0, 1 - (t - e) / rec);
    }

    public RigPose pose(double animTick, double curveYawDeg, double curvePitchDeg, double wobbleYawDeg, double wobblePitchDeg) {
        double t = Math.max(0, Math.min(totalTicks(), animTick));
        double p = curveProgress(t);
        double yaw = (curveYawDeg + wobbleYawDeg) * p;
        double pitch = (curvePitchDeg + wobblePitchDeg) * p;
        RigPose.ExtraRotation extra = (Math.abs(yaw) > 1e-9 || Math.abs(pitch) > 1e-9)
                ? new RigPose.ExtraRotation(RIGHT_ARM_BONE, RIGHT_SHOULDER_PIVOT, yaw, pitch) : null;
        return RigPose.evaluate(owner.rig, clip, t, extra);
    }

    /**
     * 화면 전용: 이전 자세(from, 한 장짜리 클립)에서 이 모션으로 넘어가는 중의 자세. w = 0 → from, 1 → 이 모션.
     * 판정(서버)은 {@link #pose}만 쓴다. 클라이언트는 전환이 유효 구간 시작 전에 끝나도록 길이를 정한다.
     */
    public RigPose poseBlended(AnimLibrary.Clip from, double w, double animTick, double curveYawDeg, double curvePitchDeg, double wobbleYawDeg, double wobblePitchDeg) {
        if (from == null || w >= 1.0) return pose(animTick, curveYawDeg, curvePitchDeg, wobbleYawDeg, wobblePitchDeg);
        double t = clip.loop ? animTick : Math.max(0, Math.min(totalTicks(), animTick));
        double p = clip.loop ? 0 : curveProgress(t);
        double yaw = (curveYawDeg + wobbleYawDeg) * p;
        double pitch = (curvePitchDeg + wobblePitchDeg) * p;
        RigPose.ExtraRotation extra = (Math.abs(yaw) > 1e-9 || Math.abs(pitch) > 1e-9)
                ? new RigPose.ExtraRotation(RIGHT_ARM_BONE, RIGHT_SHOULDER_PIVOT, yaw, pitch) : null;
        return RigPose.evaluateBlend(owner.rig, from, 0, clip, t, w, extra);
    }

    public BladeSample sampleAtAnimationTick(double animTick, double curveYawDeg, double curvePitchDeg,
                                             double wobbleYawDeg, double wobblePitchDeg) {
        RigPose pose = pose(animTick, curveYawDeg, curvePitchDeg, wobbleYawDeg, wobblePitchDeg);
        return bladeFromPose(pose, animTick);
    }

    public BladeSample bladeFromPose(RigPose pose, double tick) {
        int item = owner.rig.bone(ITEM_BONE).index();
        return new BladeSample(tick, pose.transformPoint(item, owner.hiltRestPx), pose.transformPoint(item, owner.tipRestPx), DEFAULT_CAPSULE_RADIUS);
    }

    /** 리그 로케이터(오른주먹·왼주먹·발 등) 위치 */
    public Vec3 locatorAt(double animTick, String locator) {
        return pose(animTick, 0, 0, 0, 0).locator(locator);
    }

    public Assets owner() { return owner; }
}
