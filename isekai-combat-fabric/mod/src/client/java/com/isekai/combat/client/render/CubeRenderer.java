package com.isekai.combat.client.render;

import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Mat3;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.GeoSkeleton;
import com.isekai.combat.shared.motion.RigPose;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;

import java.util.function.Function;
import java.util.function.IntUnaryOperator;

/**
 * geo.json 큐브를 그대로 그린다(서버 판정이 읽는 것과 같은 파일·같은 뼈대 변환). 면별 UV = geo.json 의 uv 영역.
 */
public final class CubeRenderer {
    private CubeRenderer() {}

    /** 뼈 휴지 좌표(블록) → 월드(카메라 기준) 변환기 */
    public interface Xf { Vec3 apply(int bone, Vec3 restBlocks); }

    public static Xf rig(RigPose pose, Vec3 feet, double yaw, double scale) {
        return (bone, p) -> {
            Vec3 local = pose == null ? p : pose.rotation(bone).apply(p).add(pose.translation(bone));
            return Frame.toWorld(feet, yaw, local.scale(scale));
        };
    }

    /** 다른 리그의 한 뼈에 붙은 모델(손에 든 검): 붙는 점 pivotPx 기준 */
    public static Xf attached(RigPose pose, int boneIdx, Vec3 pivotPx, Vec3 feet, double yaw) {
        Mat3 r = pose.rotation(boneIdx);
        Vec3 t = pose.translation(boneIdx);
        Vec3 pv = pivotPx.scale(1 / 16.0);
        return (bone, p) -> Frame.toWorld(feet, yaw, r.apply(p.add(pv)).add(t));
    }

    /** 고정 축(칼집 속 검): origin + 축 행렬 */
    public static Xf fixed(Vec3 originLocal, Mat3 axes, Vec3 feet, double yaw) {
        return (bone, p) -> Frame.toWorld(feet, yaw, originLocal.add(axes.apply(p)));
    }

    private static final int[][] FACES = {
            // 꼭짓점 인덱스(비트: x=1, y=2, z=4) TL, TR, BR, BL
            {1 | 2 | 4, 2 | 4, 4, 1 | 4},       // south (+z)
            {2, 1 | 2, 1, 0},                   // north (−z)
            {1 | 2, 1 | 2 | 4, 1 | 4, 1},       // east (+x)
            {2 | 4, 2, 0, 4},                   // west (−x)
            {1 | 2, 2, 2 | 4, 1 | 2 | 4},       // up
            {1 | 4, 4, 0, 1}                    // down
    };
    private static final String[] FACE_NAMES = {"south", "north", "east", "west", "up", "down"};

    public static void draw(GeoSkeleton sk, Xf xf, Vec3d cam, MatrixStack.Entry entry, VertexConsumer vc,
                            Function<String, Boolean> visible, IntUnaryOperator lightForBone, int light, int argb) {
        float tw = sk.textureWidth(), th = sk.textureHeight();
        int a = (argb >>> 24) & 255, r = (argb >>> 16) & 255, g = (argb >>> 8) & 255, b = argb & 255;
        for (GeoSkeleton.Bone bone : sk.bones()) {
            if (visible != null && !visible.apply(bone.name)) continue;
            int lt = lightForBone == null ? light : lightForBone.applyAsInt(bone.index());
            if (lt == -1) lt = light;
            for (GeoSkeleton.Cube c : bone.cubes) {
                Vec3 o = c.originPx().sub(new Vec3(c.inflate(), c.inflate(), c.inflate()));
                Vec3 s = c.sizePx().add(c.inflate() * 2, c.inflate() * 2, c.inflate() * 2);
                Vec3[] w = new Vec3[8];
                for (int k = 0; k < 8; k++) {
                    Vec3 p = new Vec3(o.x() + ((k & 1) != 0 ? s.x() : 0), o.y() + ((k & 2) != 0 ? s.y() : 0), o.z() + ((k & 4) != 0 ? s.z() : 0));
                    Vec3 wp = xf.apply(bone.index(), p.scale(1 / 16.0));
                    w[k] = new Vec3(wp.x() - cam.x, wp.y() - cam.y, wp.z() - cam.z);
                }
                for (int f = 0; f < 6; f++) {
                    GeoSkeleton.FaceUv uv = c.faceUv().get(FACE_NAMES[f]);
                    float u0, v0, u1, v1;
                    if (uv != null) {
                        u0 = (float) (uv.u() / tw); v0 = (float) (uv.v() / th);
                        u1 = (float) ((uv.u() + uv.w()) / tw); v1 = (float) ((uv.v() + uv.h()) / th);
                    } else {
                        u0 = 0; v0 = 0; u1 = 1; v1 = 1;
                    }
                    int[] q = FACES[f];
                    Vec3 n = w[q[1]].sub(w[q[0]]).cross(w[q[3]].sub(w[q[0]])).normalize();
                    float nx = (float) n.x(), ny = (float) n.y(), nz = (float) n.z();
                    float[][] uvs = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
                    for (int i = 0; i < 4; i++) {
                        Vec3 p = w[q[i]];
                        vc.vertex(entry, (float) p.x(), (float) p.y(), (float) p.z()).color(r, g, b, a).texture(uvs[i][0], uvs[i][1])
                                .overlay(OverlayTexture.DEFAULT_UV).light(lt).normal(entry, nx, ny, nz);
                    }
                }
            }
        }
    }

    /** 세계 좌표 사각형 하나(띠·잔상·바닥 표시용, 반투명) */
    public static void quad(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
                            float u0, float v0, float u1, float v1, int argb, int light) {
        int al = (argb >>> 24) & 255, r = (argb >>> 16) & 255, g = (argb >>> 8) & 255, bl = argb & 255;
        Vec3[] p = {a, b, c, d};
        float[][] uv = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
        for (int i = 0; i < 4; i++) {
            vc.vertex(e, (float) (p[i].x() - cam.x), (float) (p[i].y() - cam.y), (float) (p[i].z() - cam.z)).color(r, g, bl, al)
                    .texture(uv[i][0], uv[i][1]).overlay(OverlayTexture.DEFAULT_UV).light(light).normal(e, 0, 1, 0);
        }
    }

    public static void line(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam, Vec3 a, Vec3 b, int argb) {
        Vec3 d = b.sub(a);
        double len = Math.max(1e-5, d.length());
        float nx = (float) (d.x() / len), ny = (float) (d.y() / len), nz = (float) (d.z() / len);
        int al = (argb >>> 24) & 255, r = (argb >>> 16) & 255, g = (argb >>> 8) & 255, bl = argb & 255;
        vc.vertex(e, (float) (a.x() - cam.x), (float) (a.y() - cam.y), (float) (a.z() - cam.z)).color(r, g, bl, al).normal(e, nx, ny, nz);
        vc.vertex(e, (float) (b.x() - cam.x), (float) (b.y() - cam.y), (float) (b.z() - cam.z)).color(r, g, bl, al).normal(e, nx, ny, nz);
    }
}
