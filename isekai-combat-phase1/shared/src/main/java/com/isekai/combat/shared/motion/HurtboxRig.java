package com.isekai.combat.shared.motion;

import com.isekai.combat.shared.collide.Geometry.Obb;
import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Mat3;
import com.isekai.combat.shared.math.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 02번 6장 · 피격 상자(OBB) 묶음. 상자는 뼈에 붙어 있어서 모션을 따라 움직인다(머리를 숙이면 머리 상자도 숙여짐).
 */
public final class HurtboxRig {
    private HurtboxRig() {}

    public enum Region { HEAD, TORSO, PELVIS, ARM, LEG, WEAPON, CORE }

    /** 피격 상자 하나. partCoef = 04번 부위 계수, weak = 급소 */
    public record Hurtbox(String id, String koreanLabel, Region region, Obb obb, double partCoef, boolean weak) {}

    /** 뼈 휴지 좌표 기준 상자 정의(블록 단위 중심·반크기) */
    public record BoxDef(String id, String koreanLabel, Region region, String bone, Vec3 restCenter, Vec3 half, double partCoef, boolean weak) {}

    /** 02번 6.1 사람형 상자(급소를 먼저 검사하도록 앞에 둠) */
    public static final List<BoxDef> HUMANOID = List.of(
            new BoxDef("WEAK_NECK", "목(급소)", Region.HEAD, "body", new Vec3(0, 1.24, 0), new Vec3(0.12, 0.06, 0.12), 1.30, true),
            new BoxDef("WEAK_SOLAR_PLEXUS", "명치(급소)", Region.TORSO, "body", new Vec3(0, 1.15, 0.13), new Vec3(0.075, 0.075, 0.03), 1.00, true),
            new BoxDef("HEAD", "머리", Region.HEAD, "head", new Vec3(0, 1.55, 0), new Vec3(0.25, 0.25, 0.25), 1.30, false),
            new BoxDef("TORSO", "몸통", Region.TORSO, "body", new Vec3(0, 1.125, 0), new Vec3(0.25, 0.375, 0.14), 1.00, false),
            new BoxDef("PELVIS", "골반", Region.PELVIS, "root", new Vec3(0, 0.65, 0), new Vec3(0.25, 0.10, 0.14), 0.90, false),
            new BoxDef("RIGHT_UPPER_ARM", "오른팔", Region.ARM, "right_arm", new Vec3(0.34, 1.195, 0), new Vec3(0.11, 0.18, 0.11), 0.70, false),
            new BoxDef("RIGHT_LOWER_ARM", "오른팔", Region.ARM, "right_arm", new Vec3(0.34, 0.835, 0), new Vec3(0.11, 0.18, 0.11), 0.70, false),
            new BoxDef("LEFT_UPPER_ARM", "왼팔", Region.ARM, "left_arm", new Vec3(-0.34, 1.195, 0), new Vec3(0.11, 0.18, 0.11), 0.70, false),
            new BoxDef("LEFT_LOWER_ARM", "왼팔", Region.ARM, "left_arm", new Vec3(-0.34, 0.835, 0), new Vec3(0.11, 0.18, 0.11), 0.70, false),
            new BoxDef("RIGHT_UPPER_LEG", "오른다리", Region.LEG, "right_leg", new Vec3(0.12, 0.57, 0), new Vec3(0.12, 0.19, 0.12), 0.75, false),
            new BoxDef("RIGHT_LOWER_LEG", "오른다리", Region.LEG, "right_leg", new Vec3(0.12, 0.19, 0), new Vec3(0.12, 0.19, 0.12), 0.75, false),
            new BoxDef("LEFT_UPPER_LEG", "왼다리", Region.LEG, "left_leg", new Vec3(-0.12, 0.57, 0), new Vec3(0.12, 0.19, 0.12), 0.75, false),
            new BoxDef("LEFT_LOWER_LEG", "왼다리", Region.LEG, "left_leg", new Vec3(-0.12, 0.19, 0), new Vec3(0.12, 0.19, 0.12), 0.75, false)
    );

    /**
     * 상자 정의를 월드 상자로. pose 가 null 이면 휴지 자세. 개체 기준 → 월드 변환은 yaw 로.
     */
    public static List<Hurtbox> build(List<BoxDef> defs, RigPose pose, Vec3 feet, double yawDeg, double scale) {
        List<Hurtbox> out = new ArrayList<>(defs.size());
        for (BoxDef d : defs) {
            Vec3 c = d.restCenter().scale(scale);
            Mat3 rot = Mat3.IDENTITY;
            if (pose != null && d.bone() != null && pose.skeleton().hasBone(d.bone())) {
                int bi = pose.skeleton().bone(d.bone()).index();
                rot = pose.rotation(bi);
                c = rot.apply(c).add(pose.translation(bi).scale(scale));
            }
            Vec3 wc = Frame.toWorld(feet, yawDeg, c);
            Mat3 wr = Frame.toWorldRot(yawDeg, rot);
            out.add(new Hurtbox(d.id(), d.koreanLabel(), d.region(), new Obb(wc, wr, d.half().scale(scale)), d.partCoef(), d.weak()));
        }
        return out;
    }

    public static List<Hurtbox> humanoid(RigPose pose, Vec3 feet, double yawDeg) {
        return build(HUMANOID, pose, feet, yawDeg, 1.0);
    }
}
