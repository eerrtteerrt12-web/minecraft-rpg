package com.isekai.combat.client.render;

import com.isekai.combat.client.fx.Fx;
import com.isekai.combat.client.input.InputController;
import com.isekai.combat.client.net.ClientState;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Mat3;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.AnimLibrary;
import com.isekai.combat.shared.motion.BladeSample;
import com.isekai.combat.shared.motion.GeoSkeleton;
import com.isekai.combat.shared.motion.HurtboxRig;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.motion.RigPose;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 월드에 직접 그리는 것: 손의 검·허리 칼집(플레이어 리그와 같은 자세), 녹슨 수문장, 허수아비, 공격 예고 띠,
 * 칼날 잔상, 효과, 디버그 표시(02번 9장).
 */
public final class WorldRender {

    static final Identifier SWORD_TEX = Identifier.of("isekaicombat", "textures/item/w01_apprentice_sword_model.png");
    static final Identifier GOLEM_TEX = Identifier.of("isekaicombat", "textures/entity/b01_hamlet_iron_golem.png");
    static final Identifier DUMMY_TEX = Identifier.of("isekaicombat", "textures/entity/d01_training_dummy.png");
    static final Identifier TRAIL_TEX = Identifier.of("isekaicombat", "textures/fx/fx_01_blade_trail.png");
    static final Identifier BAND_TEX = Identifier.of("isekaicombat", "textures/fx/fx_06_telegraph_band.png");
    static final String DUMMY_GEO = "/assets/isekaicombat/geckolib/models/entity/training_dummy.geo.json";

    private static GeoSkeleton dummySk;
    private static ClientState st;

    /** 칼날 잔상 점: 칼날 안쪽(a)·칼끝(b)·찍힌 시각(클라이언트 틱, 소수) */
    record TrailPt(Vec3 a, Vec3 b, double time) {}
    private static final Map<Integer, List<TrailPt>> trails = new HashMap<>();
    /** 디버그 초록 선: 이번 프레임에 실제로 그린 칼의 손잡이·칼끝 */
    private static final Map<Integer, Vec3[]> drawnBlade = new HashMap<>();
    /** 칼끝 경로 디버그: 마지막 공격(클립·시작 발 위치·방향·휘기) */
    private static String pathClip;
    private static Vec3 pathFeet;
    private static double pathYaw, pathCurveYaw, pathCurvePitch, pathWobY, pathWobP;
    private static long pathAttack;

    private WorldRender() {}

    public static void register(ClientState state) {
        st = state;
        WorldRenderEvents.AFTER_ENTITIES.register(WorldRender::render);
        ClientTickEvents.END_CLIENT_TICK.register(c -> {
            Fx.tick();
            RigApplier.tick(c);
            double now = st.clientTick;
            for (List<TrailPt> l : trails.values()) l.removeIf(p -> now - p.time() > TRAIL_LIFE + 1);
        });
    }

    private static GeoSkeleton dummySk() {
        if (dummySk == null) dummySk = GeoSkeleton.loadResource(DUMMY_GEO);
        return dummySk;
    }

    private static void render(WorldRenderContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null || ctx.matrixStack() == null || ctx.consumers() == null) return;
        MatrixStack ms = ctx.matrixStack();
        VertexConsumerProvider vcp = ctx.consumers();
        Vec3d cam = ctx.camera().getPos();
        float delta = ctx.tickCounter().getTickProgress(false);
        ms.push();
        MatrixStack.Entry e = ms.peek();
        drawnBlade.clear();
        try {
            for (PlayerEntity p : mc.world.getPlayers()) renderPlayerGear(p, e, vcp, cam, delta);
            renderGolem(mc, e, vcp, cam, delta);
            renderDummies(mc, e, vcp, cam, delta);
            renderTelegraphs(mc, e, vcp, cam, delta);
            renderTrails(e, vcp, cam, delta);
            renderLockOn(mc, e, vcp, cam, delta);
            Fx.render(e, vcp, cam, ctx.camera().getRotation());
            renderDebug(mc, e, vcp, cam, delta, ms, ctx);
            renderDamageNumbers(mc, ms, vcp, cam, ctx);
        } finally {
            ms.pop();
        }
    }

    // ------------------------------------------------------------ 검·칼집
    private static void renderPlayerGear(PlayerEntity p, MatrixStack.Entry e, VertexConsumerProvider vcp, Vec3d cam, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (p == mc.player && mc.options.getPerspective().isFirstPerson()) return;
        boolean holdsSword = InputController.isSword(p.getMainHandStack());
        RigApplier.RigInfo info = RigApplier.info(p, delta);
        int stance = p == mc.player ? st.self.stance : st.stanceOf(p.getId());
        Vec3d lp = p.getLerpedPos(delta);
        Vec3 feet = new Vec3(lp.x, lp.y, lp.z);
        int light = WorldRenderer.getLightmapCoordinates(mc.world, BlockPos.ofFloored(lp.x, lp.y + 1, lp.z));
        MotionTrack.Assets as = MotionTrack.assets();
        VertexConsumer vc = vcp.getBuffer(RenderLayer.getEntityCutoutNoCull(SWORD_TEX));
        double bodyYaw = info != null ? info.yaw() : p.getBodyYaw();
        boolean drawn = info != null && stance == 1 && holdsSword;
        boolean drawingOut = info != null && info.anim() != null && ("draw".equals(info.anim().clip) || "sheathe".equals(info.anim().clip));
        if (holdsSword || drawn) {
            // 왼쪽 허리 칼집(칼끝이 뒤아래 30°)
            Vec3 mouth = new Vec3(-0.27, 0.93, 0.10);
            Vec3 d = new Vec3(0, -Math.sin(Math.toRadians(30)), -Math.cos(Math.toRadians(30)));
            Vec3 x = new Vec3(1, 0, 0);
            Vec3 z = x.cross(d).normalize();
            Mat3 axes = Mat3.fromCols(x, d, z);
            drawScabbard(e, vc, cam, feet, bodyYaw, mouth, axes, light);
            if (!drawn && !drawingOut) {
                // 칼집에 꽂힌 검: 크로스가드가 입구에
                CubeRenderer.draw(as.sword, CubeRenderer.fixed(mouth.sub(d.scale(0.12)), Mat3.fromCols(x, d, z), feet, bodyYaw), cam, e, vc, null, null, light, 0xFFFFFFFF);
            }
        }
        if (info != null && (drawn || drawingOut) && holdsSword) {
            int item = as.rig.bone(MotionTrack.ITEM_BONE).index();
            Vec3 pivot = as.rig.bone(MotionTrack.ITEM_BONE).pivotPx;
            CubeRenderer.Xf xf = CubeRenderer.attached(info.pose(), item, pivot, feet, bodyYaw);
            CubeRenderer.draw(as.sword, xf, cam, e, vc, null, null, light, 0xFFFFFFFF);
            Vec3 hilt = xf.apply(0, as.sword.locatorPx("sword_hilt").scale(1 / 16.0));
            Vec3 tip = xf.apply(0, as.sword.locatorPx("sword_tip").scale(1 / 16.0));
            drawnBlade.put(p.getId(), new Vec3[]{hilt, tip});
            ClientState.Anim a = info.anim();
            if (a != null && a.kind == 3) {
                MotionTrack tr = MotionTrack.get(a.clip);
                double t = info.t();
                if (tr != null && t >= tr.activeStartTick() - 0.5 && t <= tr.activeEndTick() + 1.0) {
                    List<TrailPt> tl = trails.computeIfAbsent(p.getId(), k -> new ArrayList<>());
                    TrailPt last = tl.isEmpty() ? null : tl.get(tl.size() - 1);
                    double nowT = st.clientTick + delta;
                    if (last == null || nowT - last.time() > 0.01) tl.add(new TrailPt(hilt.add(tip.sub(hilt).scale(0.15)), tip, nowT));
                }
                if (p == mc.player && a.attackId != pathAttack) {
                    pathAttack = a.attackId;
                    pathClip = a.clip;
                    pathFeet = feet;
                    pathYaw = bodyYaw;
                }
                if (p == mc.player && a.attackId == pathAttack) {
                    pathCurveYaw = a.curveYaw; pathCurvePitch = a.curvePitch; pathWobY = a.wobbleYaw; pathWobP = a.wobblePitch;
                }
            }
        }
    }

    private static void drawScabbard(MatrixStack.Entry e, VertexConsumer vc, Vec3d cam, Vec3 feet, double yaw, Vec3 mouth, Mat3 axes, int light) {
        // 검은 가죽 칼집: 폭 0.06, 길이 0.84, 두께 0.035 (그립 영역의 어두운 가죽 텍셀)
        double w = 0.03, dz = 0.02, len = 0.84;
        Vec3[] c = new Vec3[8];
        for (int k = 0; k < 8; k++) {
            Vec3 l = new Vec3((k & 1) == 0 ? -w : w, (k & 2) == 0 ? 0 : len, (k & 4) == 0 ? -dz : dz);
            c[k] = Frame.toWorld(feet, yaw, mouth.add(axes.apply(l)));
        }
        float u0 = 16 / 64f, v0 = 8 / 64f, u1 = 24 / 64f, v1 = 40 / 64f;
        int col = 0xFF4A3A30;
        int[][] f = {{0, 1, 3, 2}, {4, 6, 7, 5}, {0, 2, 6, 4}, {1, 5, 7, 3}, {2, 3, 7, 6}, {0, 4, 5, 1}};
        for (int[] q : f) CubeRenderer.quad(vc, e, cam, c[q[0]], c[q[1]], c[q[2]], c[q[3]], u0, v0, u1, v1, col, light);
    }

    // ------------------------------------------------------------ 골렘
    private static void renderGolem(MinecraftClient mc, MatrixStack.Entry e, VertexConsumerProvider vcp, Vec3d cam, float delta) {
        ClientState.Boss b = st.boss;
        if (b.entityId < 0) return;
        Entity ent = mc.world.getEntityById(b.entityId);
        if (ent == null) return;
        Vec3d lp = ent.getLerpedPos(delta);
        Vec3 feet = flinchOffset(b.entityId, new Vec3(lp.x, lp.y, lp.z));
        double yaw = b.prevYaw + Frame.wrapDeg(b.yaw - b.prevYaw) * delta;
        AnimLibrary.Clip clip = GolemDefs.clip(b.anim.clip);
        double t = b.anim.at(delta);
        if (clip != null && clip.loop) t = t % clip.lengthTicks;
        RigPose pose = RigPose.evaluate(GolemDefs.skeleton(), clip, t);
        int light = WorldRenderer.getLightmapCoordinates(mc.world, BlockPos.ofFloored(lp.x, lp.y + 2, lp.z));
        boolean chestBroken = b.shell[1] <= 0;
        int coreIdx = GolemDefs.skeleton().bone("core").index();
        VertexConsumer vc = vcp.getBuffer(RenderLayer.getEntityCutoutNoCull(GOLEM_TEX));
        int tint = b.state == 10 /* KNEEL */ ? 0xFFFFE0B0 : 0xFFFFFFFF;
        CubeRenderer.draw(GolemDefs.skeleton(), CubeRenderer.rig(pose, feet, yaw, 1), cam, e, vc,
                name -> !(name.equals("chest_plate") && chestBroken),
                bone -> bone == coreIdx ? LightmapTextureManager.MAX_LIGHT_COORDINATE : -1, light, tint);
        lastGolemPose = pose;
        lastGolemFeet = feet;
        lastGolemYaw = yaw;
    }

    static RigPose lastGolemPose;
    static Vec3 lastGolemFeet;
    static double lastGolemYaw;

    // ------------------------------------------------------------ 허수아비
    private static void renderDummies(MinecraftClient mc, MatrixStack.Entry e, VertexConsumerProvider vcp, Vec3d cam, float delta) {
        if (st.dummies.isEmpty()) return;
        MotionTrack.Assets as = MotionTrack.assets();
        for (ClientState.Dummy d : st.dummies.values()) {
            Entity ent = mc.world.getEntityById(d.entityId);
            if (ent == null) continue;
            Vec3d lp = ent.getLerpedPos(delta);
            Vec3 feet = flinchOffset(d.entityId, new Vec3(lp.x, lp.y, lp.z));
            double yaw = d.anim.yaw;
            RigPose pose = null;
            MotionTrack tr = d.anim.clip.isEmpty() ? null : MotionTrack.get(d.anim.clip);
            if (tr != null) {
                double t = d.anim.at(delta);
                if (tr.clip().loop) t = t % tr.totalTicks();
                pose = RigPose.evaluate(dummySk(), tr.clip(), Math.min(t, tr.totalTicks()));
            }
            int light = WorldRenderer.getLightmapCoordinates(mc.world, BlockPos.ofFloored(lp.x, lp.y + 1, lp.z));
            CubeRenderer.draw(dummySk(), CubeRenderer.rig(pose, feet, yaw, 1), cam, e, vcp.getBuffer(RenderLayer.getEntityCutoutNoCull(DUMMY_TEX)), null, null, light, 0xFFFFFFFF);
            if (d.mode != 0 && pose != null) {
                int item = dummySk().bone("right_item").index();
                CubeRenderer.draw(as.sword, CubeRenderer.attached(pose, item, dummySk().bone("right_item").pivotPx, feet, yaw), cam, e, vcp.getBuffer(RenderLayer.getEntityCutoutNoCull(SWORD_TEX)), null, null, light, 0xFFFFFFFF);
            }
        }
    }

    // ------------------------------------------------------------ 공격 예고 (06번 6장)
    private static void renderTelegraphs(MinecraftClient mc, MatrixStack.Entry e, VertexConsumerProvider vcp, Vec3d cam, float delta) {
        if (st.telegraphs.isEmpty() || lastGolemFeet == null) return;
        double now = st.serverTickNow(delta);
        java.util.function.Supplier<VertexConsumer> band = () -> vcp.getBuffer(RenderLayer.getEntityTranslucent(BAND_TEX));
        java.util.function.Supplier<VertexConsumer> lines = () -> vcp.getBuffer(RenderLayer.getLines());
        int tier = st.self.insightTier;
        for (ClientState.Telegraph tg : st.telegraphs) {
            double animT = (now - tg.startT) * tg.speed;
            if (animT < st.self.revealDelay * tg.speed) continue;   // 04번 8장: 민첩에 따라 늦게 보임
            if (animT > tg.activeEnd + 0.5) continue;
            double fill = Math.max(0, Math.min(1, animT / Math.max(0.01, tg.activeStart)));
            int base = 0x59D2552A, full = 0xD9D2552A;  // 07번 색상: 옅을 때 35%, 찼을 때 85%
            int edge = tier >= 1 ? (tg.parryable ? 0xFFF2EDE4 : 0xFFE0342C) : 0xFFD2552A;
            boolean dashed = tier >= 1 && !tg.parryable;
            Vec3 gFeet = lastGolemFeet;
            double gYaw = lastGolemYaw;
            GolemDefs.ShapeKind shape = GolemDefs.ShapeKind.values()[tg.shape];
            Vec3 labelAt = null;
            switch (shape) {
                case BLADE, FIST, ARMS -> {
                    int n = 10;
                    List<Vec3[]> bladePts = new ArrayList<>(), fistPts = new ArrayList<>();
                    for (int i = 0; i <= n; i++) {
                        double t = tg.activeStart + (tg.activeEnd - tg.activeStart) * i / n;
                        RigPose pose = GolemDefs.pose(tg.clip, t);
                        for (GolemDefs.Capsule c : GolemDefs.shapes(shape, pose, gFeet, gYaw)) {
                            if (c.label().equals("칼날")) bladePts.add(new Vec3[]{c.a(), c.b()});
                            else fistPts.add(new Vec3[]{c.a(), c.b()});
                        }
                    }
                    if (!bladePts.isEmpty()) {
                        drawRibbon(band.get(), e, cam, bladePts, base, full, fill);
                        drawRibbonEdge(lines.get(), e, cam, bladePts, edge, dashed);
                        labelAt = bladePts.get(bladePts.size() / 2)[1];
                    }
                    if (!fistPts.isEmpty()) {
                        List<Vec3[]> rib = new ArrayList<>();
                        for (int i = 0; i < fistPts.size(); i++) {
                            Vec3 c = fistPts.get(i)[0];
                            Vec3 nx = i + 1 < fistPts.size() ? fistPts.get(i + 1)[0] : c.add(c.sub(fistPts.get(Math.max(0, i - 1))[0]));
                            Vec3 dir = nx.sub(c);
                            Vec3 side = dir.cross(Vec3.UP).normalize();
                            if (side.lengthSq() < 1e-6) side = Frame.right(gYaw);
                            rib.add(new Vec3[]{c.sub(side.scale(GolemDefs.FIST_RADIUS)), c.add(side.scale(GolemDefs.FIST_RADIUS))});
                        }
                        drawRibbon(band.get(), e, cam, rib, base, full, fill);
                        drawRibbonEdge(lines.get(), e, cam, rib, edge, dashed);
                        if (labelAt == null) labelAt = fistPts.get(fistPts.size() / 2)[0];
                    }
                }
                case RING -> {
                    double maxR = GolemDefs.RING_END;
                    groundCircle(lines.get(), e, cam, gFeet, maxR, edge, dashed);
                    groundDisc(band.get(), e, cam, gFeet, 0, maxR * fill, base);
                    labelAt = gFeet.add(0, 0.2, 0);
                }
                case REAR -> {
                    groundHalfDisc(band.get(), e, cam, gFeet, gYaw, GolemDefs.REAR_RADIUS, base, fill);
                    labelAt = Frame.toWorld(gFeet, gYaw, new Vec3(0, 0.2, -1.5));
                }
                case BODY -> {
                    Vec3 a = Frame.toWorld(gFeet, gYaw, new Vec3(-0.75, 0.03, 0)), b = Frame.toWorld(gFeet, gYaw, new Vec3(0.75, 0.03, 0));
                    Vec3 c = Frame.toWorld(gFeet, gYaw, new Vec3(0.75, 0.03, 9)), d = Frame.toWorld(gFeet, gYaw, new Vec3(-0.75, 0.03, 9));
                    CubeRenderer.quad(band.get(), e, cam, a, b, c, d, 0, 0, 1, 1, base, LightmapTextureManager.MAX_LIGHT_COORDINATE);
                    Vec3 c2 = Frame.toWorld(gFeet, gYaw, new Vec3(0.75, 0.04, 9 * fill)), d2 = Frame.toWorld(gFeet, gYaw, new Vec3(-0.75, 0.04, 9 * fill));
                    CubeRenderer.quad(band.get(), e, cam, a, b, c2, d2, 0, 0, 1, 1, full, LightmapTextureManager.MAX_LIGHT_COORDINATE);
                    labelAt = Frame.toWorld(gFeet, gYaw, new Vec3(0, 0.3, 3));
                }
            }
            StringBuilder label = new StringBuilder();
            if (tg.combo > 0) label.append(tg.combo).append(' ');
            if (tier >= 3 && tg.parryable) label.append(tg.gear >= 0 ? "힘 기어 " + tg.gear : "3타 이상");
            if (labelAt != null && label.length() > 0) floatingText(mc, label.toString(), labelAt.add(0, 0.3, 0), 0xFFFFE2A8);
        }
        // 04번 8장 통찰 2: 급소 표식 / 4: 숨은 균열
        if (lastGolemPose != null && st.boss.entityId >= 0) {
            boolean chestBroken = st.boss.shell[1] <= 0;
            for (GolemDefs.GHurtbox g : GolemDefs.hurtboxes(lastGolemPose, lastGolemFeet, lastGolemYaw, st.boss.neckExpanded)) {
                String sp = g.def().special();
                boolean show = ("knee".equals(sp) || "neck".equals(sp)) && tier >= 2
                        || "heart".equals(sp) && (chestBroken)
                        || "crack".equals(sp) && tier >= 4 && !chestBroken;
                if (!show) continue;
                Vec3 c = g.box().obb().center();
                int col = "crack".equals(sp) ? 0xFFFFD050 : 0xFFFF8A2A;
                diamond(lines.get(), e, cam, c, 0.12, col);
            }
        }
    }

    private static void drawRibbon(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam, List<Vec3[]> pts, int base, int full, double fill) {
        for (int i = 0; i + 1 < pts.size(); i++) {
            Vec3[] a = pts.get(i), b = pts.get(i + 1);
            CubeRenderer.quad(vc, e, cam, a[0], a[1], b[1], b[0], 0, 0, 1, 1, base, LightmapTextureManager.MAX_LIGHT_COORDINATE);
            // 바깥(칼끝 쪽)부터 진한 색이 차오름
            Vec3 a2 = Vec3.lerp(a[1], a[0], fill), b2 = Vec3.lerp(b[1], b[0], fill);
            CubeRenderer.quad(vc, e, cam, a2, a[1], b[1], b2, 0, 0, 1, 1, full, LightmapTextureManager.MAX_LIGHT_COORDINATE);
        }
    }

    private static void drawRibbonEdge(VertexConsumer lines, MatrixStack.Entry e, Vec3d cam, List<Vec3[]> pts, int col, boolean dashed) {
        for (int i = 0; i + 1 < pts.size(); i++) {
            if (dashed && i % 2 == 1) continue;
            CubeRenderer.line(lines, e, cam, pts.get(i)[1], pts.get(i + 1)[1], col);
            CubeRenderer.line(lines, e, cam, pts.get(i)[0], pts.get(i + 1)[0], col);
        }
    }

    private static void groundCircle(VertexConsumer lines, MatrixStack.Entry e, Vec3d cam, Vec3 c, double r, int col, boolean dashed) {
        int n = 48;
        for (int i = 0; i < n; i++) {
            if (dashed && i % 2 == 1) continue;
            double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
            CubeRenderer.line(lines, e, cam, c.add(Math.cos(a0) * r, 0.05, Math.sin(a0) * r), c.add(Math.cos(a1) * r, 0.05, Math.sin(a1) * r), col);
        }
    }

    private static void groundDisc(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam, Vec3 c, double r0, double r1, int col) {
        int n = 32;
        for (int i = 0; i < n; i++) {
            double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
            Vec3 p0 = c.add(Math.cos(a0) * r0, 0.04, Math.sin(a0) * r0), p1 = c.add(Math.cos(a1) * r0, 0.04, Math.sin(a1) * r0);
            Vec3 q0 = c.add(Math.cos(a0) * r1, 0.04, Math.sin(a0) * r1), q1 = c.add(Math.cos(a1) * r1, 0.04, Math.sin(a1) * r1);
            CubeRenderer.quad(vc, e, cam, p0, q0, q1, p1, 0, 0, 1, 1, col, LightmapTextureManager.MAX_LIGHT_COORDINATE);
        }
    }

    private static void groundHalfDisc(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam, Vec3 c, double yaw, double r, int col, double fill) {
        int n = 16;
        for (int i = 0; i < n; i++) {
            double a0 = Math.PI * i / n + Math.PI / 2, a1 = Math.PI * (i + 1) / n + Math.PI / 2;
            Vec3 p0 = Frame.toWorld(c, yaw, new Vec3(Math.cos(a0) * r, 0.04, Math.sin(a0) * r));
            Vec3 p1 = Frame.toWorld(c, yaw, new Vec3(Math.cos(a1) * r, 0.04, Math.sin(a1) * r));
            Vec3 f0 = Frame.toWorld(c, yaw, new Vec3(Math.cos(a0) * r * fill, 0.05, Math.sin(a0) * r * fill));
            Vec3 f1 = Frame.toWorld(c, yaw, new Vec3(Math.cos(a1) * r * fill, 0.05, Math.sin(a1) * r * fill));
            Vec3 o = c.add(0, 0.04, 0);
            CubeRenderer.quad(vc, e, cam, o, p0, p1, o, 0, 0, 1, 1, col, LightmapTextureManager.MAX_LIGHT_COORDINATE);
            CubeRenderer.quad(vc, e, cam, o, f0, f1, o, 0, 0, 1, 1, 0xC0D2552A, LightmapTextureManager.MAX_LIGHT_COORDINATE);
        }
    }

    private static void diamond(VertexConsumer lines, MatrixStack.Entry e, Vec3d cam, Vec3 c, double s, int col) {
        Vec3[] p = {c.add(0, s, 0), c.add(s, 0, 0), c.add(0, -s, 0), c.add(-s, 0, 0), c.add(0, 0, s), c.add(0, 0, -s)};
        int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {0, 4}, {4, 2}, {2, 5}, {5, 0}};
        for (int[] ed : edges) CubeRenderer.line(lines, e, cam, p[ed[0]], p[ed[1]], col);
    }

    // ------------------------------------------------------------ 칼날 잔상 (02번 8장, FX-01 · 피드백 3 개정)
    static final double TRAIL_LIFE = 8;

    /**
     * 겹겹이 빛나는 검기: 넓은 금·주황 바깥 빛(옅게) + 금빛 가운데 띠 + 칼날 끝을 따라가는 흰·노랑 심(진하게).
     * 더하기 혼합(번개와 같은 렌더 층)이라 겹칠수록 밝아진다. 유효 구간에만 찍히고 꼬리는 6틱 동안 사라진다.
     */
    private static void renderTrails(MatrixStack.Entry e, VertexConsumerProvider vcp, Vec3d cam, float delta) {
        double now = st.clientTick + delta;
        VertexConsumer vc = vcp.getBuffer(RenderLayer.getLightning());
        for (List<TrailPt> l : trails.values()) {
            for (int i = 0; i + 1 < l.size(); i++) {
                TrailPt a = l.get(i), b = l.get(i + 1);
                if (b.time() - a.time() > 2.5) continue; // 다른 공격 사이는 잇지 않음
                double fa = 1 - (now - a.time()) / TRAIL_LIFE, fb = 1 - (now - b.time()) / TRAIL_LIFE;
                if (fa <= 0 && fb <= 0) continue;
                fa = Math.max(0, fa); fb = Math.max(0, fb);
                // 바깥 빛: 칼날 25% → 칼끝(가장 밝음) → 칼끝 밖 0.2 (다시 투명)
                glowBand(vc, e, cam, a, b, 0.15, 1.00, 255, 140, 30, 0.75 * fa, 0.75 * fb, 0, 1);
                glowBand(vc, e, cam, a, b, 1.00, 1.22, 255, 140, 30, 0.75 * fa, 0.75 * fb, 1, 0);
                // 가운데 금빛 띠: 55% → 칼끝
                glowBand(vc, e, cam, a, b, 0.45, 1.00, 255, 200, 70, 1.0 * fa, 1.0 * fb, 0, 1);
                glowBand(vc, e, cam, a, b, 1.00, 1.08, 255, 200, 70, 1.0 * fa, 1.0 * fb, 1, 0);
                // 심: 82% ~ 칼끝 (흰·노랑, 진하게)
                glowBand(vc, e, cam, a, b, 0.72, 0.97, 255, 250, 220, 1.0 * fa, 1.0 * fb, 0.35, 1);
                glowBand(vc, e, cam, a, b, 0.97, 1.02, 255, 252, 235, 1.0 * fa, 1.0 * fb, 1, 0.3);
            }
        }
    }

    private static void glowBand(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam, TrailPt a, TrailPt b, double u0, double u1,
                                 int r, int g, int bl, double alA, double alB, double inner, double outer) {
        Vec3 a0 = lerpBlade(a, u0), a1 = lerpBlade(a, u1), b0 = lerpBlade(b, u0), b1 = lerpBlade(b, u1);
        int ai = (int) (Math.min(1, alA * inner) * 255), ao = (int) (Math.min(1, alA * outer) * 255);
        int bi = (int) (Math.min(1, alB * inner) * 255), bo = (int) (Math.min(1, alB * outer) * 255);
        glowQuad(vc, e, cam, a0, a1, b1, b0, r, g, bl, ai, ao, bo, bi);
        glowQuad(vc, e, cam, b0, b1, a1, a0, r, g, bl, bi, bo, ao, ai);
    }

    private static Vec3 lerpBlade(TrailPt p, double u) { return p.a().add(p.b().sub(p.a()).scale((u - 0.15) / 0.85)); }

    private static void glowQuad(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam, Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, int r, int g, int b,
                                 int a0, int a1, int a2, int a3) {
        Vec3[] p = {p0, p1, p2, p3};
        int[] al = {a0, a1, a2, a3};
        for (int i = 0; i < 4; i++) {
            vc.vertex(e, (float) (p[i].x() - cam.x), (float) (p[i].y() - cam.y), (float) (p[i].z() - cam.z)).color(r, g, b, al[i]);
        }
    }

    /** 락온 표시: 대상 가슴 위 회전하는 마름모 */
    private static void renderLockOn(MinecraftClient mc, MatrixStack.Entry e, VertexConsumerProvider vcp, Vec3d cam, float delta) {
        if (!com.isekai.combat.client.input.CameraCtl.locked()) return;
        Vec3d p = com.isekai.combat.client.input.CameraCtl.lockPoint(delta);
        if (p == null) return;
        VertexConsumer lines = vcp.getBuffer(RenderLayer.getLines());
        double s = 0.18, ang = (st.clientTick + delta) * 0.15;
        Vec3 c = new Vec3(p.x, p.y, p.z);
        Vec3 r = new Vec3(Math.cos(ang) * s, 0, Math.sin(ang) * s), f = new Vec3(-Math.sin(ang) * s, 0, Math.cos(ang) * s), u = new Vec3(0, s * 1.3, 0);
        Vec3[] q = {c.add(r), c.add(f), c.sub(r), c.sub(f)};
        for (int i = 0; i < 4; i++) {
            CubeRenderer.line(lines, e, cam, q[i], q[(i + 1) % 4], 0xFFFF5A3C);
            CubeRenderer.line(lines, e, cam, q[i], c.add(u), 0xFFFFB070);
            CubeRenderer.line(lines, e, cam, q[i], c.sub(u), 0xFFFFB070);
        }
    }

    /** 맞은 대상 움찔: 플레이어 반대쪽으로 살짝 밀리며 떨림 */
    private static Vec3 flinchOffset(int id, Vec3 feet) {
        int[] fl = st.flinch.get(id);
        MinecraftClient mc = MinecraftClient.getInstance();
        if (fl == null || mc.player == null) return feet;
        double k = fl[0] / (double) Math.max(1, fl[1]);
        Vec3 away = feet.sub(new Vec3(mc.player.getX(), feet.y(), mc.player.getZ())).normalize();
        double jit = Math.sin(st.clientTick * 3.7) * 0.03 * k;
        return feet.add(away.scale(0.10 * k)).add(jit, 0, -jit);
    }
    // ------------------------------------------------------------ 디버그 (02번 9장)
    private static void renderDebug(MinecraftClient mc, MatrixStack.Entry e, VertexConsumerProvider vcp, Vec3d cam, float delta, MatrixStack ms, WorldRenderContext ctx) {
        if (!st.dbgBlade && !st.dbgHurtbox && !st.dbgContact && !st.dbgPath) return;
        VertexConsumer lines = vcp.getBuffer(RenderLayer.getLines());
        if (st.dbgBlade) {
            for (Map.Entry<Integer, Vec3[]> en : drawnBlade.entrySet()) {
                CubeRenderer.line(lines, e, cam, en.getValue()[0], en.getValue()[1], 0xFF26FF40); // 초록 = 화면 칼날
            }
            ClientState.ServerBlade last = null;
            for (ClientState.ServerBlade sb : st.serverBlades) if (sb.life()[0] > 27) last = sb;
            if (last != null) CubeRenderer.line(lines, e, cam, last.hilt(), last.tip(), 0xFFFF2020); // 빨강 = 서버 칼날
        }
        if (st.dbgHurtbox) {
            for (PlayerEntity p : mc.world.getPlayers()) {
                RigApplier.RigInfo info = RigApplier.info(p, delta);
                Vec3d lp = p.getLerpedPos(delta);
                double yaw = info != null ? info.yaw() : p.getBodyYaw();
                for (HurtboxRig.Hurtbox b : HurtboxRig.humanoid(info == null ? null : info.pose(), new Vec3(lp.x, lp.y, lp.z), yaw)) {
                    box(lines, e, cam, b.obb(), b.weak() ? 0xFFFF7A0D : 0xFFFFEB2E);
                }
            }
            for (ClientState.Dummy d : st.dummies.values()) {
                Entity ent = mc.world.getEntityById(d.entityId);
                if (ent == null) continue;
                Vec3d lp = ent.getLerpedPos(delta);
                MotionTrack tr = d.anim.clip.isEmpty() ? null : MotionTrack.get(d.anim.clip);
                RigPose pose = tr == null ? null : tr.pose(Math.min(d.anim.at(delta), tr.totalTicks()), 0, 0, 0, 0);
                for (HurtboxRig.Hurtbox b : HurtboxRig.humanoid(pose, new Vec3(lp.x, lp.y, lp.z), d.anim.yaw)) {
                    box(lines, e, cam, b.obb(), b.weak() ? 0xFFFF7A0D : 0xFFFFEB2E);
                }
            }
            if (lastGolemPose != null && st.boss.entityId >= 0) {
                for (GolemDefs.GHurtbox g : GolemDefs.hurtboxes(lastGolemPose, lastGolemFeet, lastGolemYaw, st.boss.neckExpanded)) {
                    box(lines, e, cam, g.box().obb(), g.box().weak() ? 0xFFFF7A0D : 0xFFFFEB2E);
                }
            }
        }
        if (st.dbgPath && pathClip != null) {
            MotionTrack tr = MotionTrack.get(pathClip);
            if (tr != null) {
                Vec3 prev = null;
                int n = 32;
                for (int i = 0; i <= n; i++) {
                    double t = tr.activeStartTick() + tr.activeDurationTicks() * i / n;
                    BladeSample s = tr.sampleAtAnimationTick(t, pathCurveYaw, pathCurvePitch, pathWobY, pathWobP);
                    Vec3 w = Frame.toWorld(pathFeet, pathYaw, s.tipPos());
                    if (prev != null) CubeRenderer.line(lines, e, cam, prev, w, 0xFF59D9FF);
                    prev = w;
                }
                for (int kt = (int) Math.ceil(tr.activeStartTick()) - 1; kt <= (int) Math.floor(tr.activeEndTick()); kt++) {
                    Vec3 w = Frame.toWorld(pathFeet, pathYaw, tr.sampleAtAnimationTick(kt, 0, 0, 0, 0).tipPos());
                    diamond(lines, e, cam, w, 0.03, 0xFF2659FF);
                }
            }
        }
        if (st.dbgContact) {
            for (ClientState.Contact c : st.contacts) {
                Vec3 p = c.pos();
                double s = 0.1;
                CubeRenderer.line(lines, e, cam, p.add(-s, -s, 0), p.add(s, s, 0), 0xFFFFFFFF);
                CubeRenderer.line(lines, e, cam, p.add(-s, s, 0), p.add(s, -s, 0), 0xFFFFFFFF);
                CubeRenderer.line(lines, e, cam, p.add(0, -s, -s), p.add(0, s, s), 0xFFFFFFFF);
                floatingText(mc, c.label(), p.add(0, 0.25, 0), 0xFFFFFFFF);
            }
        }
    }

    private static void box(VertexConsumer lines, MatrixStack.Entry e, Vec3d cam, com.isekai.combat.shared.collide.Geometry.Obb b, int col) {
        Vec3[] c = b.corners();
        int[][] edges = {{0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3}, {4, 6}, {5, 7}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        for (int[] ed : edges) CubeRenderer.line(lines, e, cam, c[ed[0]], c[ed[1]], col);
    }

    // ------------------------------------------------------------ 글자(접촉·예고·피해 숫자)
    private static final List<Object[]> pendingText = new ArrayList<>();

    private static void floatingText(MinecraftClient mc, String text, Vec3 at, int color) {
        pendingText.add(new Object[]{text, at, color});
    }

    private static void renderDamageNumbers(MinecraftClient mc, MatrixStack ms, VertexConsumerProvider vcp, Vec3d cam, WorldRenderContext ctx) {
        for (ClientState.DamageNumber d : st.damageNumbers) {
            int col = d.color() == 2 ? 0xFFF5C451 : d.color() == 1 ? 0xFFFF9A40 : 0xFFFFFFFF;
            pendingText.add(new Object[]{String.format("%.1f", d.value()), d.pos().add(0, 0.4 + (30 - d.life()[0]) * 0.02, 0), col});
        }
        TextRenderer tr = mc.textRenderer;
        for (Object[] o : pendingText) {
            String text = (String) o[0];
            Vec3 at = (Vec3) o[1];
            int color = (int) o[2];
            ms.push();
            ms.translate(at.x() - cam.x, at.y() - cam.y, at.z() - cam.z);
            ms.multiply(ctx.camera().getRotation());
            ms.scale(0.012f, -0.012f, 0.012f);
            float x = -tr.getWidth(text) / 2f;
            tr.draw(text, x, 0, color, false, ms.peek().getPositionMatrix(), vcp, TextRenderer.TextLayerType.SEE_THROUGH, 0x66000000, LightmapTextureManager.MAX_LIGHT_COORDINATE);
            ms.pop();
        }
        pendingText.clear();
    }
}
