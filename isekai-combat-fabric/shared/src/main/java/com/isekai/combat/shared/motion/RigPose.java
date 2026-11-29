package com.isekai.combat.shared.motion;

import com.isekai.combat.shared.math.Mat3;
import com.isekai.combat.shared.math.Vec3;

import java.util.List;

/**
 * 뼈대 정방향 기구학. 한 시각의 모든 뼈 변환(개체 기준 좌표, 단위 블록)을 계산한다.
 * 뼈 하나의 변환: p' = 부모( pivot + R(휴지각+모션각)·(p − pivot) + 모션위치 ), R = Rz·Ry·Rx.
 * 서버 판정과 클라이언트 그리기가 이 클래스 하나로 같은 값을 얻는다.
 */
public final class RigPose {

    private final GeoSkeleton skeleton;
    private final Mat3[] rot;
    private final Vec3[] trans; // 블록 단위
    private final boolean[] animated;

    private RigPose(GeoSkeleton skeleton) {
        this.skeleton = skeleton;
        int n = skeleton.bones().size();
        rot = new Mat3[n];
        trans = new Vec3[n];
        animated = new boolean[n];
    }

    /** 덧붙일 회전(휘기·흔들림): 지정한 뼈와 그 자식 전체를 pivot(블록) 둘레로 회전 */
    public record ExtraRotation(String bone, Vec3 pivotBlocks, double yawDeg, double pitchDeg) {}

    public static RigPose evaluate(GeoSkeleton skel, AnimLibrary.Clip clip, double tick) {
        return evaluate(skel, clip, tick, null);
    }

    public static RigPose evaluate(GeoSkeleton skel, AnimLibrary.Clip clip, double tick, ExtraRotation extra) {
        return evaluateBlend(skel, null, 0, clip, tick, 1.0, extra);
    }

    private static double wrapT(AnimLibrary.Clip clip, double tick) {
        if (clip != null && clip.loop && clip.lengthTicks > 0) return ((tick % clip.lengthTicks) + clip.lengthTicks) % clip.lengthTicks;
        return tick;
    }

    /** 각도 차이를 −180~180 으로 접어서 섞음(360° 구르기 → 0° 대기로 넘어갈 때 반대로 돌지 않게) */
    static Vec3 lerpAngles(Vec3 a, Vec3 b, double w) {
        return new Vec3(a.x() + wrap(b.x() - a.x()) * w, a.y() + wrap(b.y() - a.y()) * w, a.z() + wrap(b.z() - a.z()) * w);
    }

    static double wrap(double d) {
        d = d % 360.0;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    /**
     * 두 모션 사이 부드러운 전환(크로스페이드): 뼈마다 from(fromTick) ↔ clip(tick) 값을 w(0 → from, 1 → clip)로 섞는다.
     * from 이 null 이면 clip 하나만. 서버 판정은 이 섞기를 쓰지 않는다(전환은 유효 구간 전에 끝나도록 클라이언트가 길이를 정함).
     */
    public static RigPose evaluateBlend(GeoSkeleton skel, AnimLibrary.Clip from, double fromTick, AnimLibrary.Clip clip, double tick, double w, ExtraRotation extra) {
        RigPose pose = new RigPose(skel);
        List<GeoSkeleton.Bone> bones = skel.bones();
        int extraIdx = -1;
        if (extra != null && skel.hasBone(extra.bone())) extraIdx = skel.bone(extra.bone()).index();
        boolean[] underExtra = new boolean[bones.size()];
        double t = wrapT(clip, tick);
        double ft = wrapT(from, fromTick);
        boolean blending = from != null && w < 1.0;
        for (GeoSkeleton.Bone b : bones) {
            Vec3 animRot = Vec3.ZERO;
            Vec3 animPos = Vec3.ZERO;
            boolean anim = false;
            if (clip != null) {
                AnimLibrary.BoneTrack tr = clip.track(b.name);
                if (tr != null) {
                    if (!tr.rotation().isEmpty()) { animRot = tr.rotation().sample(t); anim = true; }
                    if (!tr.position().isEmpty()) { animPos = tr.position().sample(t); anim = true; }
                }
            }
            if (blending) {
                AnimLibrary.BoneTrack fr = from.track(b.name);
                Vec3 fRot = fr == null || fr.rotation().isEmpty() ? Vec3.ZERO : fr.rotation().sample(ft);
                Vec3 fPos = fr == null || fr.position().isEmpty() ? Vec3.ZERO : fr.position().sample(ft);
                if (fr != null) anim = true;
                animRot = lerpAngles(fRot, animRot, w);
                animPos = Vec3.lerp(fPos, animPos, w);
            }
            Vec3 r = b.restRotDeg.add(animRot);
            Mat3 local = Mat3.eulerZYXDeg(r.x(), r.y(), r.z());
            Vec3 pivot = b.pivotPx.scale(1.0 / 16.0);
            Vec3 localT = pivot.sub(local.apply(pivot)).add(animPos.scale(1.0 / 16.0));
            Mat3 world;
            Vec3 worldT;
            if (b.parentIndex() >= 0) {
                Mat3 pr = pose.rot[b.parentIndex()];
                world = pr.mul(local);
                worldT = pr.apply(localT).add(pose.trans[b.parentIndex()]);
                underExtra[b.index()] = underExtra[b.parentIndex()];
            } else {
                world = local;
                worldT = localT;
            }
            if (b.index() == extraIdx) underExtra[b.index()] = true;
            pose.rot[b.index()] = world;
            pose.trans[b.index()] = worldT;
            pose.animated[b.index()] = anim;
        }
        if (extraIdx >= 0 && (Math.abs(extra.yawDeg()) > 1e-9 || Math.abs(extra.pitchDeg()) > 1e-9)) {
            // 휘기 회전: Vec3.rotateAroundPivot 과 같은 회전을 행렬로
            Mat3 er = curveMatrix(extra.yawDeg(), extra.pitchDeg());
            Vec3 pv = extra.pivotBlocks();
            for (GeoSkeleton.Bone b : bones) {
                if (!underExtra[b.index()]) continue;
                int i = b.index();
                pose.rot[i] = er.mul(pose.rot[i]);
                pose.trans[i] = er.apply(pose.trans[i].sub(pv)).add(pv);
            }
        }
        return pose;
    }

    /** {@link Vec3#rotateAroundPivot}와 같은 회전(먼저 pitch, 다음 yaw)을 행렬로 */
    public static Mat3 curveMatrix(double yawDeg, double pitchDeg) {
        double p = Math.toRadians(pitchDeg);
        double y = Math.toRadians(yawDeg);
        Mat3 pitch = new Mat3(1, 0, 0, 0, Math.cos(p), Math.sin(p), 0, -Math.sin(p), Math.cos(p));
        Mat3 yaw = new Mat3(Math.cos(y), 0, Math.sin(y), 0, 1, 0, -Math.sin(y), 0, Math.cos(y));
        return yaw.mul(pitch);
    }

    public GeoSkeleton skeleton() { return skeleton; }
    public Mat3 rotation(int boneIndex) { return rot[boneIndex]; }
    public Vec3 translation(int boneIndex) { return trans[boneIndex]; }
    public boolean animated(int boneIndex) { return animated[boneIndex]; }

    public Mat3 rotation(String bone) { return rot[skeleton.bone(bone).index()]; }
    public Vec3 translation(String bone) { return trans[skeleton.bone(bone).index()]; }

    /** 뼈 휴지 좌표계의 한 점(픽셀)을 개체 기준 좌표(블록)로 */
    public Vec3 transformPoint(int boneIndex, Vec3 restPx) {
        return rot[boneIndex].apply(restPx.scale(1.0 / 16.0)).add(trans[boneIndex]);
    }

    public Vec3 locator(String name) {
        String owner = skeleton.locatorOwner(name);
        if (owner == null) return null;
        return transformPoint(skeleton.bone(owner).index(), skeleton.locatorPx(name));
    }
}
