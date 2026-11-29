package com.isekai.combat.shared.golem;

import com.isekai.combat.shared.collide.Geometry;
import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Mat3;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.AnimLibrary;
import com.isekai.combat.shared.motion.GeoSkeleton;
import com.isekai.combat.shared.motion.HurtboxRig;
import com.isekai.combat.shared.motion.HurtboxRig.BoxDef;
import com.isekai.combat.shared.motion.HurtboxRig.Region;
import com.isekai.combat.shared.motion.RigPose;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 06번 철골렘: 모델·모션 파일(서버·클라이언트 공용), 피격 상자(2장), 공격 패턴 표(4장).
 * 공격 판정 부피는 모션 파일의 칼날·주먹 로케이터에서 계산한다(충격파 고리·뒤 짓밟기 반원은 06번 표의 범위 수치).
 */
public final class GolemDefs {
    private GolemDefs() {}

    public static final String GEO = "/assets/isekaicombat/geckolib/models/entity/hamlet_iron_golem.geo.json";
    public static final String ANIM = "/assets/isekaicombat/geckolib/animations/entity/hamlet_iron_golem.animation.json";

    private static volatile GeoSkeleton skeleton;
    private static volatile AnimLibrary anims;

    public static GeoSkeleton skeleton() {
        if (skeleton == null) skeleton = GeoSkeleton.loadResource(GEO);
        return skeleton;
    }

    public static AnimLibrary anims() {
        if (anims == null) anims = AnimLibrary.loadResource(ANIM);
        return anims;
    }

    public static RigPose pose(String clip, double t) {
        return RigPose.evaluate(skeleton(), anims().clip(clip), t);
    }

    /** 외피 부위(05번 보스 바 아이콘 순서: 머리·가슴·왼팔·오른팔·다리) */
    public enum Shell {
        HEAD("머리"), CHEST("가슴"), LEFT_ARM("왼팔"), RIGHT_ARM("오른팔"), LEGS("다리");
        public final String korean;
        Shell(String k) { this.korean = k; }
    }

    /** 골렘 피격 상자 정의 + 외피 소속 */
    public record GBox(BoxDef def, Shell shell, String special) {}

    private static BoxDef b(String id, String label, Region r, String bone, double x, double y, double z, double hx, double hy, double hz, boolean weak) {
        return new BoxDef(id, label, r, bone, new Vec3(x, y, z), new Vec3(hx, hy, hz), 1.0, weak);
    }

    /** special: "knee"/"neck" 급소(외피 무시), "heart" 심장(가슴 파괴 뒤), "crack" 숨은 균열, "stone" 골반(×0.6) */
    public static final List<GBox> BOXES = List.of(
            new GBox(b("WEAK_KNEE_R", "오른 무릎 뒤 틈", Region.LEG, "leg_r_lower", 0.375, 0.59, -0.33, 0.15, 0.15, 0.10, true), null, "knee"),
            new GBox(b("WEAK_KNEE_L", "왼 무릎 뒤 틈", Region.LEG, "leg_l_lower", -0.375, 0.59, -0.33, 0.15, 0.15, 0.10, true), null, "knee"),
            new GBox(b("WEAK_NECK", "목 뒤 틈", Region.HEAD, "torso", 0, 2.70, -0.30, 0.175, 0.125, 0.10, true), null, "neck"),
            new GBox(b("HEART", "심장", Region.CORE, "torso", 0, 2.31, 0.45, 0.25, 0.25, 0.12, true), null, "heart"),
            new GBox(b("CRACK", "가슴 균열", Region.TORSO, "torso", -0.40, 2.60, 0.52, 0.125, 0.125, 0.06, false), Shell.CHEST, "crack"),
            new GBox(b("HEAD", "머리", Region.HEAD, "head", 0, 3.15, 0.15, 0.40, 0.40, 0.40, false), Shell.HEAD, null),
            new GBox(b("CHEST", "가슴", Region.TORSO, "torso", 0, 2.225, 0, 0.70, 0.60, 0.45, false), Shell.CHEST, null),
            new GBox(b("PELVIS", "골반·배", Region.PELVIS, "pelvis", 0, 1.30, 0, 0.60, 0.30, 0.40, false), null, "stone"),
            new GBox(b("ARM_L_UP", "왼팔", Region.ARM, "arm_l", -0.875, 2.125, 0, 0.25, 0.50, 0.25, false), Shell.LEFT_ARM, null),
            new GBox(b("ARM_L_LOW", "왼팔(주먹)", Region.ARM, "arm_l_lower", -0.875, 0.91, 0, 0.35, 0.55, 0.35, false), Shell.LEFT_ARM, null),
            new GBox(b("ARM_R_UP", "오른팔", Region.ARM, "arm_r", 0.875, 2.125, 0, 0.25, 0.50, 0.25, false), Shell.RIGHT_ARM, null),
            new GBox(b("ARM_R_LOW", "오른팔", Region.ARM, "arm_r_lower", 0.875, 1.175, 0, 0.25, 0.45, 0.25, false), Shell.RIGHT_ARM, null),
            new GBox(b("LEG_R_UP", "오른다리", Region.LEG, "leg_r", 0.375, 0.875, 0, 0.30, 0.35, 0.30, false), Shell.LEGS, null),
            new GBox(b("LEG_R_LOW", "오른다리", Region.LEG, "leg_r_lower", 0.375, 0.34, 0, 0.30, 0.35, 0.30, false), Shell.LEGS, null),
            new GBox(b("LEG_L_UP", "왼다리", Region.LEG, "leg_l", -0.375, 0.875, 0, 0.30, 0.35, 0.30, false), Shell.LEGS, null),
            new GBox(b("LEG_L_LOW", "왼다리", Region.LEG, "leg_l_lower", -0.375, 0.34, 0, 0.30, 0.35, 0.30, false), Shell.LEGS, null)
    );

    public record GHurtbox(GBox def, HurtboxRig.Hurtbox box) {}

    public static List<GHurtbox> hurtboxes(RigPose pose, Vec3 feet, double yaw, boolean neckExpanded) {
        List<BoxDef> defs = new ArrayList<>();
        for (GBox g : BOXES) {
            BoxDef d = g.def();
            if (neckExpanded && "neck".equals(g.special())) d = new BoxDef(d.id(), d.koreanLabel(), d.region(), d.bone(), d.restCenter(), new Vec3(0.30, 0.25, 0.10), 1, true);
            defs.add(d);
        }
        List<HurtboxRig.Hurtbox> built = HurtboxRig.build(defs, pose, feet, yaw, 1.0);
        List<GHurtbox> out = new ArrayList<>();
        for (int i = 0; i < BOXES.size(); i++) out.add(new GHurtbox(BOXES.get(i), built.get(i)));
        return out;
    }

    // ---------------- 공격 패턴 (06번 4장) ----------------
    public enum ShapeKind { BLADE, FIST, ARMS, BODY, RING, REAR }

    public record Window(String startMarker, String endMarker, ShapeKind shape, double damage, double impulse, double q,
                         boolean parryable, boolean deflectable, boolean blockable, boolean knockdown, boolean heavy) {}

    public record Pattern(String id, String korean, String clip, int phaseFrom, List<Window> windows, boolean big) {
        public Window window(int i) { return windows.get(i); }
    }

    public static final Map<String, Pattern> PATTERNS = new LinkedHashMap<>();

    private static void p(String id, String kor, String clip, int phase, boolean big, Window... w) {
        PATTERNS.put(id, new Pattern(id, kor, clip, phase, List.of(w), big));
    }

    static {
        p("HAMLET_GOLEM_FRONT_SMASH", "양팔 내려찍기", "golem_front_smash", 1, true,
                new Window("active_start", "active_end", ShapeKind.ARMS, 18, 45, 2.0, true, false, true, true, true));
        p("HAMLET_GOLEM_BLADE_SLASH", "칼날 베기", "golem_blade_slash", 1, false,
                new Window("active_start", "active_end", ShapeKind.BLADE, 10, 22, 1.0, true, true, true, false, false));
        p("HAMLET_GOLEM_HEAVY_CLEAVE", "대각 내려베기", "golem_heavy_cleave", 1, true,
                new Window("active_start", "active_end", ShapeKind.BLADE, 16, 35, 1.5, true, true, true, false, true));
        p("HAMLET_GOLEM_WIDE_SHOCKWAVE", "짓밟기 충격파", "golem_shockwave", 2, true,
                new Window("active_start", "active_end", ShapeKind.RING, 8, 0, 0, false, false, false, true, false));
        p("HAMLET_GOLEM_CHARGE", "어깨 돌진", "golem_charge", 2, true,
                new Window("active_start", "active_end", ShapeKind.BODY, 14, 50, 0, false, false, true, true, true));
        p("HAMLET_GOLEM_DUAL_OVERLAP", "칼날·주먹 연계", "golem_dual_overlap", 3, true,
                new Window("active_start", "active_end", ShapeKind.BLADE, 10, 22, 1.2, true, true, true, false, false),
                new Window("active2_start", "active2_end", ShapeKind.FIST, 18, 45, 2.0, true, false, true, true, true));
        p("HAMLET_GOLEM_REAR_STOMP", "뒤 짓밟기", "golem_rear_stomp", 3, false,
                new Window("active_start", "active_end", ShapeKind.REAR, 12, 30, 0, false, false, true, false, false));
    }

    public static final double BLADE_RADIUS = 0.08, FIST_RADIUS = 0.42, BODY_RADIUS = 0.75;
    public static final double RING_HEIGHT = 0.6, RING_START = 1.0, RING_END = 7.0, RING_THICKNESS = 0.7;
    public static final double REAR_RADIUS = 2.5, REAR_HEIGHT = 1.2;

    /** 한 시각의 공격 부피(월드 좌표). 캡슐 = 선분 + 반지름 */
    public record Capsule(Vec3 a, Vec3 b, double r, String label, boolean weapon) {}

    /**
     * 공격 부피: BLADE = 칼날 캡슐, FIST = 주먹 구, ARMS = 둘 다, BODY = 몸통 캡슐.
     * RING/REAR 는 영역 판정(별도 함수).
     */
    public static List<Capsule> shapes(ShapeKind kind, RigPose pose, Vec3 feet, double yaw) {
        List<Capsule> out = new ArrayList<>(2);
        if (kind == ShapeKind.BLADE || kind == ShapeKind.ARMS) {
            out.add(new Capsule(Frame.toWorld(feet, yaw, pose.locator("blade_base")), Frame.toWorld(feet, yaw, pose.locator("blade_tip")), BLADE_RADIUS, "칼날", true));
        }
        if (kind == ShapeKind.FIST || kind == ShapeKind.ARMS) {
            Vec3 f = Frame.toWorld(feet, yaw, pose.locator("fist_l"));
            out.add(new Capsule(f, f, FIST_RADIUS, "주먹", true));
        }
        if (kind == ShapeKind.BODY) {
            Vec3 a = Frame.toWorld(feet, yaw, pose.transformPoint(skeleton().bone("pelvis").index(), new Vec3(0, 21, 0)));
            Vec3 b = Frame.toWorld(feet, yaw, pose.transformPoint(skeleton().bone("torso").index(), new Vec3(0, 40, 4)));
            out.add(new Capsule(a, b, BODY_RADIUS, "몸통", false));
        }
        return out;
    }

    /** 충격파 고리 반지름(유효 구간 진행 0~1) */
    public static double ringRadius(double progress) {
        return RING_START + (RING_END - RING_START) * Math.max(0, Math.min(1, progress));
    }

    /** 점이 고리(반지름 r, 두께, 높이 0.6 이하) 안인가. 높이는 바닥(feet.y) 기준 */
    public static boolean inRing(Vec3 center, double r, Vec3 point) {
        double h = point.y() - center.y();
        if (h > RING_HEIGHT || h < -0.5) return false;
        double d = Math.hypot(point.x() - center.x(), point.z() - center.z());
        return Math.abs(d - r) <= RING_THICKNESS / 2;
    }

    /** 뒤쪽 반원 안인가 */
    public static boolean inRear(Vec3 feet, double yaw, Vec3 point) {
        Vec3 l = Frame.toLocal(feet, yaw, point);
        if (l.y() > REAR_HEIGHT || l.y() < -0.5) return false;
        return l.z() <= 0.3 && Math.hypot(l.x(), l.z()) <= REAR_RADIUS;
    }

    public static AnimLibrary.Clip clip(String name) { return anims().clip(name); }

    /** 디버그·예고용: OBB 묶음 */
    public static List<Geometry.Obb> obbs(List<GHurtbox> boxes) {
        List<Geometry.Obb> out = new ArrayList<>();
        for (GHurtbox g : boxes) out.add(g.box().obb());
        return out;
    }

    public static Mat3 identity() { return Mat3.IDENTITY; }
}
