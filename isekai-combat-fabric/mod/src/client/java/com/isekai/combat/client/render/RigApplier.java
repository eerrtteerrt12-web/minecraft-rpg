package com.isekai.combat.client.render;

import com.isekai.combat.client.input.InputController;
import com.isekai.combat.client.net.ClientState;
import com.isekai.combat.shared.math.Mat3;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.AnimLibrary;
import com.isekai.combat.shared.motion.GeoSkeleton;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.motion.RigPose;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;

import java.util.HashMap;
import java.util.Map;

/**
 * 00번 3.1 "하나의 모션 = 화면 + 판정": 서버가 판정에 쓰는 것과 같은 리그·모션 파일로 자세를 계산해서
 * 바닐라 플레이어 모델의 몸·팔·다리 전부에 넣는다(피드백 3: 하체도 우리 모션, 바닐라 다리 흔들기 없음).
 * <ul>
 *   <li>전투 모드 이동은 우리 걷기/달리기 주기(walk_stance / run_stance)를 실제 이동 거리에 맞춰 재생(발 미끄러짐 방지)</li>
 *   <li>모션이 바뀔 때 직전 화면 자세에서 새 모션으로 크로스페이드(이동 5틱, 일반 4틱, 공격은 유효 구간 전에 끝나게)</li>
 * </ul>
 * <p>좌표 관계: 플레이어 기준 좌표 = (−모델x, 1.501 − 모델y, −모델z). 회전 행렬은 두 좌표계에서 같다.</p>
 */
public final class RigApplier {

    public record RigInfo(RigPose pose, double yaw, MotionTrack track, double t, ClientState.Anim anim) {}

    private static final Map<Integer, RigInfo> cache = new HashMap<>();
    private static long cacheKeyTick = -1;
    private static float cacheKeyDelta = -1;

    /** 개체별 전환 상태 */
    private static final class Blend {
        String key;
        AnimLibrary.Clip from;      // 전환 시작 순간의 화면 자세(한 장)
        double start, len;
        // 직전 프레임에 그린 것(다음 전환의 시작 자세를 만들 때 씀)
        AnimLibrary.Clip lastClip, lastFrom;
        double lastT, lastW = 1;
    }
    private static final Map<Integer, Blend> blends = new HashMap<>();
    /** 걷기·달리기 위상용 누적 이동 거리 */
    private static final Map<Integer, double[]> travel = new HashMap<>(); // {누적거리, 마지막x, 마지막z, 이번틱 속도}

    public static final double WALK_STRIDE = 1.7;  // 걷기 한 주기(두 걸음) 거리
    public static final double RUN_STRIDE = 2.8;   // 달리기 한 주기 거리

    private RigApplier() {}

    /** 매 틱: 이동 거리 누적 */
    public static void tick(MinecraftClient mc) {
        if (mc.world == null) { travel.clear(); blends.clear(); return; }
        for (PlayerEntity p : mc.world.getPlayers()) {
            double[] tr = travel.computeIfAbsent(p.getId(), k -> new double[]{0, p.getX(), p.getZ(), 0});
            double dx = p.getX() - tr[1], dz = p.getZ() - tr[2];
            double d = Math.sqrt(dx * dx + dz * dz);
            if (d > 2) d = 0; // 순간이동
            tr[0] += d;
            tr[1] = p.getX();
            tr[2] = p.getZ();
            tr[3] = tr[3] * 0.5 + d * 0.5;
        }
        travel.keySet().removeIf(id -> mc.world.getEntityById(id) == null);
        blends.keySet().removeIf(id -> mc.world.getEntityById(id) == null);
    }

    /** 이 플레이어를 우리 리그로 그릴지, 그렇다면 지금 자세 */
    public static RigInfo info(PlayerEntity player, float delta) {
        ClientState st = InputController.state();
        if (st == null) return null;
        if (st.clientTick != cacheKeyTick || delta != cacheKeyDelta) {
            cache.clear();
            cacheKeyTick = st.clientTick;
            cacheKeyDelta = delta;
        }
        int id = player.getId();
        if (cache.containsKey(id)) return cache.get(id);
        RigInfo info = compute(st, player, delta);
        cache.put(id, info);
        return info;
    }

    private static RigInfo compute(ClientState st, PlayerEntity player, float delta) {
        int stance = st.stanceOf(player.getId());
        if (MinecraftClient.getInstance().player == player) stance = st.self.stance;
        ClientState.Anim a = st.actions.get(player.getId());
        String clip = null;
        double t = 0;
        double yaw = player.getBodyYaw();
        boolean action = a != null && a.clip != null && !a.clip.isEmpty() && MotionTrack.get(a.clip) != null;
        String key;
        double blendLen = 4;
        if (action) {
            clip = a.clip;
            t = a.at(delta);
            if (a.kind == 3 /* ATTACK */ || a.kind == 16 /* CHOGO_STANCE */) yaw = a.yaw;
            else yaw = player.getYaw(delta);
            yaw += a.visYaw;
            key = clip + "#" + a.attackId + "#" + a.kind;
            MotionTrack tr = MotionTrack.get(clip);
            if (a.kind == 3) blendLen = Math.max(1, Math.min(4, tr.activeStartTick() - 0.5));
            else if (a.kind == 8 /* HIT */ || a.kind == 6 /* DASH */ || a.kind == 7 /* ROLL */) blendLen = 2;
        } else if (stance != 0) {
            double[] trv = travel.get(player.getId());
            double speed = trv == null ? 0 : trv[3];
            boolean moving = speed > 0.03 || player.getVelocity().horizontalLengthSquared() > 0.002;
            boolean run = moving && player.isSprinting();
            double dist = trv == null ? 0 : trv[0] + speed * delta;
            if (stance == 2) clip = run ? "bare_run" : moving ? "bare_walk" : "bare_guard";
            else clip = run ? "run_stance" : moving ? "walk_stance" : "idle_chudan";
            if (run) t = dist / RUN_STRIDE * 12.0;
            else if (moving) t = dist / WALK_STRIDE * 20.0;
            else t = st.clientTick + delta;
            yaw = player.getYaw(delta);
            key = "loco:" + clip;
            blendLen = 5;
        } else {
            blends.remove(player.getId());
            return null;
        }
        MotionTrack tr = MotionTrack.get(clip);
        if (tr == null) return null;
        if (tr.clip().loop) t = ((t % tr.totalTicks()) + tr.totalTicks()) % tr.totalTicks();

        // ---- 크로스페이드
        double now = st.clientTick + delta;
        Blend b = blends.computeIfAbsent(player.getId(), k -> new Blend());
        if (b.key == null) {
            b.key = key;
            b.from = null;
        } else if (!b.key.equals(key)) {
            // 직전 프레임에 화면에 있던 자세를 한 장으로 굳혀서 시작점으로
            if (b.lastClip != null) {
                b.from = b.lastFrom != null && b.lastW < 1
                        ? AnimLibrary.Clip.blend(b.lastFrom, 0, b.lastClip, b.lastT, b.lastW)
                        : AnimLibrary.Clip.blend(b.lastClip, b.lastT, b.lastClip, b.lastT, 1.0);
            }
            b.key = key;
            b.start = now;
            b.len = blendLen;
        }
        double w = 1;
        if (b.from != null) {
            double u = (now - b.start) / Math.max(0.5, b.len);
            if (u >= 1) { b.from = null; w = 1; }
            else { u = Math.max(0, u); w = u * u * (3 - 2 * u); }
        }
        RigPose pose = action
                ? tr.poseBlended(b.from, w, t, a.curveYaw, a.curvePitch, a.wobbleYaw, a.wobblePitch)
                : tr.poseBlended(b.from, w, t, 0, 0, 0, 0);
        b.lastClip = tr.clip();
        b.lastT = t;
        b.lastFrom = b.from;
        b.lastW = w;
        return new RigInfo(pose, yaw, tr, t, action ? a : null);
    }

    private static final String[][] PARTS = {{"body", "body"}, {"right_arm", "rightArm"}, {"left_arm", "leftArm"}, {"right_leg", "rightLeg"}, {"left_leg", "leftLeg"}};

    /** PlayerEntityModel.setAngles 직후: 리그 자세를 모델 부품에 넣는다(다리까지 전부) */
    public static void apply(PlayerEntityModel model, int entityId, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return;
        Entity e = mc.world.getEntityById(entityId);
        if (!(e instanceof PlayerEntity p)) return;
        RigInfo info = info(p, delta);
        if (info == null) return;
        RigPose pose = info.pose();
        GeoSkeleton sk = pose.skeleton();
        for (String[] pp : PARTS) {
            String bone = pp[0];
            ModelPart part = switch (pp[1]) {
                case "body" -> model.body;
                case "rightArm" -> model.rightArm;
                case "leftArm" -> model.leftArm;
                case "rightLeg" -> model.rightLeg;
                default -> model.leftLeg;
            };
            int bi = sk.bone(bone).index();
            Mat3 r = pose.rotation(bi);
            Vec3 restOrigin = vanillaOriginLocal(bone);
            Vec3 o = r.apply(restOrigin).add(pose.translation(bi));
            setPart(part, o, r);
        }
        // 머리는 바라보는 방향을 유지하되 목 위치는 몸통(골반 포함)을 따라감
        int bi = sk.bone("body").index();
        Vec3 neck = pose.rotation(bi).apply(new Vec3(0, 1.501, 0)).add(pose.translation(bi));
        model.head.originX = (float) (-neck.x() * 16);
        model.head.originY = (float) ((1.501 - neck.y()) * 16);
        model.head.originZ = (float) (-neck.z() * 16);
        // 모자·겉옷 층(hat·jacket·sleeve·pants)은 1.21.8 에서 각 부품의 자식이라 따라 움직임
    }

    /** 바닐라 부품의 기본 원점(플레이어 기준 좌표, 블록) */
    private static Vec3 vanillaOriginLocal(String bone) {
        return switch (bone) {
            case "body" -> new Vec3(0, 1.501, 0);
            case "right_arm" -> new Vec3(5 / 16.0, 1.501 - 2 / 16.0, 0);
            case "left_arm" -> new Vec3(-5 / 16.0, 1.501 - 2 / 16.0, 0);
            case "right_leg" -> new Vec3(1.9 / 16.0, 1.501 - 12 / 16.0, 0);
            default -> new Vec3(-1.9 / 16.0, 1.501 - 12 / 16.0, 0);
        };
    }

    private static void setPart(ModelPart part, Vec3 originLocal, Mat3 r) {
        part.originX = (float) (-originLocal.x() * 16);
        part.originY = (float) ((1.501 - originLocal.y()) * 16);
        part.originZ = (float) (-originLocal.z() * 16);
        double[] e = r.toEulerZYX();
        part.pitch = (float) e[0];
        part.yaw = (float) e[1];
        part.roll = (float) e[2];
    }
}
