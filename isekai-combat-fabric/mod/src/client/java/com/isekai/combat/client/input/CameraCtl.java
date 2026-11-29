package com.isekai.combat.client.input;

import com.isekai.combat.client.config.ClientConfig;
import com.isekai.combat.client.net.ClientState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.Perspective;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/**
 * 피드백 3 · 소울라이크 카메라(01번 5장 개정).
 * <ul>
 *   <li>락온 안 함: 마우스는 카메라만 돌린다(캐릭터와 분리). 캐릭터 몸은 이동 방향을 향해 부드럽게 돈다.</li>
 *   <li>락온(휠 클릭): 카메라가 적을 따라감. 이동은 이동 방향으로 달리지만 공격·막기 순간에는 적 쪽으로 몸을 돌린다.</li>
 *   <li>조준: 찌르기·세로 내려베기·가로 베기는 화면 가운데(조준점) 쪽으로 몸을 돌려서 칼 경로가 조준점을 지나게 한다.
 *       대각 올려베기·이동 뒤 공격은 조준점을 무시(몸 방향 그대로).</li>
 *   <li>멀미 방지: 모든 회전은 부드럽게 보간, 기울기(roll) 없음.</li>
 * </ul>
 */
public final class CameraCtl {
    private CameraCtl() {}

    public static float camYaw, camPitch;
    private static boolean wasActive;
    public static int lockTarget = -1;
    /** 공격/막기 순간 몸을 돌릴 방향(틱 동안 유지) */
    private static float faceYaw;
    private static int faceTicks;

    /** 분리 카메라 사용 중인가(전투 모드 + 3인칭 뒤 시점) */
    public static boolean active() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return InputController.inCombat() && mc.player != null && ClientConfig.get().decoupledCamera
                && mc.options.getPerspective() == Perspective.THIRD_PERSON_BACK;
    }

    public static boolean locked() { return lockTarget >= 0 && active(); }

    /** 마우스 이동(EntityMixin 에서 가로챔). 락온 중에는 무시 */
    public static void onMouse(double dx, double dy) {
        if (locked()) return;
        camYaw += (float) dx * 0.15f;
        camPitch = MathHelper.clamp(camPitch + (float) dy * 0.15f, -80f, 80f);
    }

    public static Entity lockEntity() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc.world == null || lockTarget < 0 ? null : mc.world.getEntityById(lockTarget);
    }

    /** 락온 켜기/끄기(가장 가까운, 카메라 앞 60° 안, 18블록 안. 보스 우선) */
    public static void toggleLock(ClientState st) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (lockTarget >= 0) { lockTarget = -1; return; }
        if (mc.world == null || mc.player == null) return;
        Vec3d eye = mc.player.getEyePos();
        Vec3d fwd = Vec3d.fromPolar(0, camYaw);
        double best = Double.MAX_VALUE;
        int bestId = -1;
        for (Entity e : mc.world.getEntities()) {
            if (e == mc.player || !(e instanceof LivingEntity le) || !le.isAlive()) continue;
            boolean ours = e.getId() == st.boss.entityId || st.dummies.containsKey(e.getId());
            if (!ours && !(e instanceof PlayerEntity)) continue;
            Vec3d d = e.getPos().add(0, e.getHeight() * 0.5, 0).subtract(eye);
            double dist = d.length();
            if (dist > 18) continue;
            Vec3d h = new Vec3d(d.x, 0, d.z).normalize();
            double ang = Math.toDegrees(Math.acos(MathHelper.clamp(h.dotProduct(fwd), -1, 1)));
            if (ang > 60) continue;
            double score = dist + ang * 0.05 - (e.getId() == st.boss.entityId ? 100 : 0);
            if (score < best) { best = score; bestId = e.getId(); }
        }
        lockTarget = bestId;
    }

    /** 락온 대상의 조준 지점(가슴 높이) */
    public static Vec3d lockPoint(float delta) {
        Entity e = lockEntity();
        if (e == null) return null;
        return e.getLerpedPos(delta).add(0, e.getHeight() * 0.55, 0);
    }

    /** 매 프레임(카메라 갱신 직전): 락온이면 카메라가 대상 쪽으로 부드럽게 */
    public static void frame(float delta, float frameTicks) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!active() || mc.player == null) return;
        Vec3d p = lockPoint(delta);
        if (p == null) { lockTarget = -1; return; }
        Vec3d eye = mc.player.getLerpedPos(delta).add(0, mc.player.getStandingEyeHeight(), 0);
        Vec3d d = p.subtract(eye);
        if (d.length() > 26) { lockTarget = -1; return; }
        float wantYaw = (float) (MathHelper.atan2(d.z, d.x) * 57.2957795) - 90f;
        float wantPitch = (float) -(MathHelper.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * 57.2957795) + 8f;
        float k = 1f - (float) Math.pow(0.80, Math.max(0.05, frameTicks) * 3);
        camYaw += MathHelper.wrapDegrees(wantYaw - camYaw) * k;
        camPitch += (MathHelper.clamp(wantPitch, -60, 60) - camPitch) * k;
    }

    /** 매 틱(입력 처리 끝): 몸 방향 */
    public static void tick(MinecraftClient mc, ClientState st) {
        ClientPlayerEntity pl = mc.player;
        boolean act = active();
        if (act && !wasActive) {
            camYaw = pl.getYaw();
            camPitch = pl.getPitch();
        } else if (!act && wasActive && pl != null) {
            pl.setYaw(camYaw);
            pl.setPitch(camPitch);
            lockTarget = -1;
        }
        wasActive = act;
        if (!act || pl == null) return;
        if (lockTarget >= 0) {
            Entity e = lockEntity();
            if (e == null || !e.isAlive()) lockTarget = -1;
        }
        // 막기 중: 락온 대상 또는 카메라 방향을 바라봄
        boolean blocking = mc.options.useKey.isPressed() && mc.currentScreen == null;
        if (blocking) { faceYaw = desiredFaceYaw(1f); faceTicks = Math.max(faceTicks, 1); }
        // 피치: 머리가 보는 곳 = 카메라(또는 락온 대상), 막기 높이도 여기에 따름
        float pitchWant = camPitch;
        Vec3d lp = lockPoint(1f);
        if (lp != null) {
            Vec3d d = lp.subtract(pl.getEyePos());
            pitchWant = (float) -(MathHelper.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * 57.2957795);
        }
        pl.setPitch(pl.getPitch() + (MathHelper.clamp(pitchWant, -89, 89) - pl.getPitch()) * 0.5f);
        if (faceTicks > 0) {
            faceTicks--;
            turnPlayer(pl, faceYaw, 60f);
        }
    }

    /** 공격·막기 때 몸이 향할 방향: 락온 대상 > 카메라 방향 */
    public static float desiredFaceYaw(float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        Vec3d lp = lockPoint(delta);
        if (lp != null && mc.player != null) {
            Vec3d d = lp.subtract(mc.player.getPos());
            return (float) (MathHelper.atan2(d.z, d.x) * 57.2957795) - 90f;
        }
        return camYaw;
    }

    /**
     * 공격 직전 몸 방향을 정해서 바로 돌린다. aimAtCrosshair: 조준점(카메라 광선이 닿는 곳) 쪽으로.
     * 반환: 서버로 보낼 yaw (NaN 이면 지금 몸 방향 그대로).
     */
    public static float faceForAttack(boolean aimAtCrosshair) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity pl = mc.player;
        if (!active() || pl == null) return Float.NaN;
        float yaw;
        if (locked()) yaw = desiredFaceYaw(1f);
        else if (aimAtCrosshair) {
            Vec3d aim = crosshairPoint();
            Vec3d d = aim.subtract(pl.getPos());
            if (d.horizontalLengthSquared() < 0.25) return Float.NaN;
            yaw = (float) (MathHelper.atan2(d.z, d.x) * 57.2957795) - 90f;
        } else return Float.NaN;
        pl.setYaw(yaw);
        pl.setBodyYaw(yaw);
        pl.setHeadYaw(yaw);
        faceYaw = yaw;
        faceTicks = 3;
        return yaw;
    }

    /** 카메라 광선이 닿는 점(개체 > 블록 > 8블록 앞) */
    public static Vec3d crosshairPoint() {
        MinecraftClient mc = MinecraftClient.getInstance();
        var cam = mc.gameRenderer.getCamera();
        Vec3d from = cam.getPos();
        Vec3d dir = Vec3d.fromPolar(cam.getPitch(), cam.getYaw());
        double max = 24;
        Vec3d to = from.add(dir.multiply(max));
        double bestT = max;
        Vec3d best = null;
        var bhit = mc.world.raycast(new RaycastContext(from, to, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        if (bhit.getType() != net.minecraft.util.hit.HitResult.Type.MISS) { bestT = bhit.getPos().distanceTo(from); best = bhit.getPos(); }
        for (Entity e : mc.world.getOtherEntities(mc.player, new Box(from, to).expand(2))) {
            if (!(e instanceof LivingEntity)) continue;
            Box bb = e.getBoundingBox().expand(0.3);
            var r = bb.raycast(from, to);
            if (r.isPresent()) {
                double t = r.get().distanceTo(from);
                if (t < bestT) { bestT = t; best = r.get(); }
            }
        }
        if (best == null) {
            // 아무것도 없으면 캐릭터 앞 8블록(카메라 거리 보정)
            best = from.add(dir.multiply(8 + ClientConfig.get().cameraDistance));
        }
        return best;
    }

    static void turnPlayer(ClientPlayerEntity pl, float want, float maxStep) {
        float d = MathHelper.wrapDegrees(want - pl.getYaw());
        float step = MathHelper.clamp(d, -maxStep, maxStep);
        pl.setYaw(pl.getYaw() + step);
        pl.setBodyYaw(pl.getYaw());
    }

    /**
     * KeyboardInput.tick 끝(KeyboardInputMixin): 키 입력을 카메라 기준 방향으로 바꾸고, 몸은 그 방향으로 돌린다.
     * 반환: 몸 기준으로 다시 계산한 이동 벡터 {옆(왼쪽+), 앞}. null 이면 바꾸지 않음.
     */
    public static float[] remapMovement(float side, float forward) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity pl = mc.player;
        if (!active() || pl == null) return null;
        double len = Math.sqrt(side * side + forward * forward);
        if (len < 1e-4) return null;
        double c = Math.toRadians(camYaw);
        // 카메라 기준 입력 → 월드 방향(바닐라 movementInputToVelocity 와 같은 식)
        double wx = side * Math.cos(c) - forward * Math.sin(c);
        double wz = forward * Math.cos(c) + side * Math.sin(c);
        float heading = (float) (MathHelper.atan2(wz, wx) * 57.2957795) - 90f;
        boolean attacking = InputController.attackingNow();
        if (faceTicks <= 0 && !attacking) turnPlayer(pl, heading, 35f);
        double p = Math.toRadians(pl.getYaw());
        float ls = (float) (wx * Math.cos(p) + wz * Math.sin(p));
        float lf = (float) (-wx * Math.sin(p) + wz * Math.cos(p));
        return new float[]{ls, lf};
    }
}
