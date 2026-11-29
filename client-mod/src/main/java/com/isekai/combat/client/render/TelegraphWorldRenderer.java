package com.isekai.combat.client.render;

import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.client.net.ClientCombatState.ActiveTelegraph;
import com.isekai.combat.client.net.ClientCombatState.ShowcaseMode;
import com.isekai.combat.client.net.ClientSyncController;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

import java.util.Collection;

/**
 * Renders space-cleaving 3D PvE attack telegraphs (SWEEP_ARC, RECT_CORRIDOR, CIRCLE_AOE, DUAL_OVERLAP)
 * with double-edged ash-ink/parchment contours, inward-converging temporal fills, and grayscale-safe
 * parry-tier geometry (X / Diamond-| / Hex-= / Pillar-≡).
 */
public final class TelegraphWorldRenderer {

    private final ClientSyncController syncController;

    public TelegraphWorldRenderer(ClientSyncController syncController) {
        this.syncController = syncController;
    }

    public void renderWorld(WorldRenderContext context) {
        ClientCombatState state = syncController.combatState();
        Collection<ActiveTelegraph> telegraphs = state.getActiveTelegraphs();
        if (telegraphs.isEmpty()) {
            return;
        }
        PoseStack poseStack = context.matrixStack();
        MultiBufferSource consumers = context.consumers();
        Camera camera = context.camera();
        if (poseStack == null || consumers == null || camera == null) {
            return;
        }

        double currentTick = (state.getShowcaseMode() != ShowcaseMode.OFF)
                ? 100.0
                : syncController.estimatedServerTick() + context.tickCounter().getGameTimeDeltaPartialTick(true);

        Vec3 camPos = camera.getPosition();
        poseStack.pushPose();
        poseStack.translate(-camPos.x, -camPos.y, -camPos.z);
        PoseStack.Pose pose = poseStack.last();

        VertexConsumer quads = consumers.getBuffer(RenderType.debugQuads());

        // Camera horizontal right, camera-facing normal, & world up for camera-facing parry symbols
        double camYawRad = Math.toRadians(camera.getYRot());
        Vec3f camRight = new Vec3f((float) Math.cos(camYawRad), 0f, (float) Math.sin(camYawRad));
        Vec3f towardCam = new Vec3f((float) Math.sin(camYawRad), 0f, (float) -Math.cos(camYawRad));
        Vec3f worldUp = new Vec3f(0f, 1f, 0f);

        int insightLevel = state.getLocalPlayerInsightLevel();

        // Pass 1: ALL RenderType.debugQuads()
        for (ActiveTelegraph t : telegraphs) {
            if (!t.isVisibleAt(currentTick)) {
                continue;
            }
            float u = t.progressAt(currentTick);
            int effectiveInfo = (state.getShowcaseMode() != ShowcaseMode.OFF)
                    ? insightLevel
                    : Math.max(1, Math.min(3, t.parryInfoLevel + 1));
            renderSpatialShapeQuads(quads, pose, t, u);
            renderParrySymbol(quads, pose, t, effectiveInfo, camRight, worldUp, towardCam);
        }

        // Pass 2: ALL RenderType.lines()
        VertexConsumer lines = consumers.getBuffer(RenderType.lines());
        for (ActiveTelegraph t : telegraphs) {
            if (!t.isVisibleAt(currentTick)) {
                continue;
            }
            if (t.shapeType == CombatChannelConstants.TELEGRAPH_CIRCLE_AOE
                    || t.shapeType == CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP) {
                drawLineRing(lines, pose, t.ox, t.oy + 0.49f, t.oz, Math.max(1.2f, t.reach), 28, 216, 207, 190, 210);
            }
            int effectiveInfo = (state.getShowcaseMode() != ShowcaseMode.OFF)
                    ? insightLevel
                    : Math.max(1, Math.min(3, t.parryInfoLevel + 1));
            if (effectiveInfo >= 3 && t.vitalMask != 0) {
                renderVitalMarkers(lines, pose, t);
            }
        }

        poseStack.popPose();
    }

    private static void renderSpatialShapeQuads(
            VertexConsumer quads,
            PoseStack.Pose pose,
            ActiveTelegraph t,
            float u
    ) {
        float yawRad = (float) Math.toRadians(-t.facingYaw);
        float fwdX = (float) Math.sin(yawRad);
        float fwdZ = (float) Math.cos(yawRad);
        float rightX = (float) Math.cos(yawRad);
        float rightZ = (float) -Math.sin(yawRad);
        float y0 = t.oy + 0.04f;
        float rimH = 0.45f;

        if (t.shapeType == CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR) {
            float halfW = Math.max(0.8f, t.width * 0.5f);
            float len = Math.max(1.5f, t.reach);
            // Outer ash-ink + inner parchment contour rectangle + vertical space-cleaving edge walls
            drawGroundRect(quads, pose, t.ox, y0, t.oz, fwdX, fwdZ, rightX, rightZ, halfW + 0.14f, len + 0.14f, 22, 24, 28, 225);
            drawGroundRectBorder(quads, pose, t.ox, y0 + 0.005f, t.oz, fwdX, fwdZ, rightX, rightZ, halfW, len, 0.14f, 234, 230, 220, 240);
            drawGroundVerticalWall(quads, pose, t.ox, y0, t.oz, fwdX, fwdZ, rightX, rightZ, halfW, len, rimH);

            // Inward-converging temporal fill from 0..u in high-contrast ash-slate (#94969A)
            float fillLen = Math.max(0.25f, len * u);
            float fillHalfW = Math.max(0.25f, halfW * (0.25f + 0.75f * u));
            drawGroundRect(quads, pose, t.ox, y0 + 0.01f, t.oz, fwdX, fwdZ, rightX, rightZ, fillHalfW, fillLen, 148, 150, 154, 215);
            // Bright parchment leading convergence bar
            Vec3f fL = new Vec3f(t.ox + fwdX * fillLen - rightX * fillHalfW, y0 + 0.018f, t.oz + fwdZ * fillLen - rightZ * fillHalfW);
            Vec3f fR = new Vec3f(t.ox + fwdX * fillLen + rightX * fillHalfW, y0 + 0.018f, t.oz + fwdZ * fillLen + rightZ * fillHalfW);
            drawRibbonSegment(quads, pose, fL, fR, fwdX, fwdZ, 0.14f, 234, 230, 220, 245);
        } else if (t.shapeType == CombatChannelConstants.TELEGRAPH_CIRCLE_AOE
                || t.shapeType == CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP) {
            float r = Math.max(1.2f, t.reach);
            int segs = 28;
            boolean dashed = (t.shapeType == CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP) && ((t.telegraphId & 1L) != 0L);
            drawCircleContour(quads, pose, t.ox, y0, t.oz, r, 0.16f, segs, dashed, 22, 24, 28, 230);
            drawCircleContour(quads, pose, t.ox, y0 + 0.006f, t.oz, r - 0.08f, 0.11f, segs, dashed, 234, 230, 220, 245);
            // Inward-converging fill disk/ring in ash-slate (#94969A)
            float rFill = Math.max(0.3f, r * u);
            drawCircleFill(quads, pose, t.ox, y0 + 0.012f, t.oz, rFill, segs, 148, 150, 154, 215);
            drawCircleContour(quads, pose, t.ox, y0 + 0.018f, t.oz, rFill, 0.12f, segs, false, 234, 230, 220, 245);
        } else {
            // SWEEP_ARC (default)
            float r = Math.max(1.8f, t.reach);
            float halfArcRad = (float) Math.toRadians(Math.max(30f, Math.min(350f, t.arcDeg)) * 0.5f);
            int segs = 22;
            drawSectorContour(quads, pose, t.ox, y0, t.oz, yawRad, halfArcRad, r, 0.18f, segs, 22, 24, 28, 230);
            drawSectorContour(quads, pose, t.ox, y0 + 0.006f, t.oz, yawRad, halfArcRad, r - 0.09f, 0.11f, segs, 234, 230, 220, 245);

            // Inward-converging fill sector in ash-slate (#94969A) + rising space-cleaving wave front
            float rFill = Math.max(0.35f, r * u);
            drawSectorFill(quads, pose, t.ox, y0 + 0.012f, t.oz, yawRad, halfArcRad, rFill, segs, 152, 154, 158, 220);
            drawSectorContour(quads, pose, t.ox, y0 + 0.018f, t.oz, yawRad, halfArcRad, rFill, 0.14f, segs, 234, 230, 220, 245);
            drawSectorVerticalRim(quads, pose, t.ox, y0, t.oz, yawRad, halfArcRad, rFill, 0.50f * u, segs);
            drawSectorVerticalRim(quads, pose, t.ox, y0, t.oz, yawRad, halfArcRad, r, rimH, segs);
        }
    }

    /**
     * Renders high-contrast, grayscale-safe billboarded 3D parry-tier geometry above telegraph center.
     */
    private static void renderParrySymbol(
            VertexConsumer quads,
            PoseStack.Pose pose,
            ActiveTelegraph t,
            int insightLevel,
            Vec3f right,
            Vec3f up,
            Vec3f towardCam
    ) {
        Vec3f center = new Vec3f(t.ox, t.oy + 1.85f, t.oz);
        // Offset foreground parchment stroke slightly toward camera (~0.015f blocks) to prevent coplanar z-fighting
        Vec3f centerFg = new Vec3f(
                center.x() + towardCam.x() * 0.015f,
                center.y() + towardCam.y() * 0.015f,
                center.z() + towardCam.z() * 0.015f
        );

        if (insightLevel <= 1) {
            // Low Insight: uniform neutral marker (no parry tier leak)
            drawQuadStroke2D(quads, pose, center, right, up, -0.18f, 0f, 0.18f, 0f, 0.12f, 22, 24, 28, 235);
            drawQuadStroke2D(quads, pose, centerFg, right, up, -0.14f, 0f, 0.14f, 0f, 0.07f, 234, 230, 220, 245);
            return;
        }

        if (!t.parryable || t.parryTierRequired <= 0) {
            // Unparryable (Tier 0): Wide horizontal cleave frame + bold X crossbar
            float hw = 1.25f;
            float hh = 0.65f;
            drawRectFrame2D(quads, pose, center, right, up, hw, hh, 0.14f, 22, 24, 28, 245);
            drawRectFrame2D(quads, pose, centerFg, right, up, hw - 0.05f, hh - 0.05f, 0.075f, 234, 230, 220, 255);
            // Bold X diagonals (backing + parchment core)
            drawQuadStroke2D(quads, pose, center, right, up, -0.88f, -0.78f, 0.88f, 0.78f, 0.19f, 22, 24, 28, 245);
            drawQuadStroke2D(quads, pose, center, right, up, -0.88f, 0.78f, 0.88f, -0.78f, 0.19f, 22, 24, 28, 245);
            drawQuadStroke2D(quads, pose, centerFg, right, up, -0.85f, -0.75f, 0.85f, 0.75f, 0.115f, 234, 230, 220, 255);
            drawQuadStroke2D(quads, pose, centerFg, right, up, -0.85f, 0.75f, 0.85f, -0.75f, 0.115f, 234, 230, 220, 255);
        } else if (insightLevel >= 3 && t.parryTierRequired >= 3) {
            // Heavy Gear 3 Parry: Tall vertical pillar frame + triple horizontal forge bars (≡)
            float hw = 0.65f;
            float hh = 1.22f;
            drawRectFrame2D(quads, pose, center, right, up, hw, hh, 0.14f, 22, 24, 28, 245);
            drawRectFrame2D(quads, pose, centerFg, right, up, hw - 0.05f, hh - 0.05f, 0.075f, 234, 230, 220, 255);
            for (float dy : new float[]{-0.62f, 0.0f, 0.62f}) {
                drawQuadStroke2D(quads, pose, center, right, up, -0.96f, dy, 0.96f, dy, 0.19f, 22, 24, 28, 245);
                drawQuadStroke2D(quads, pose, centerFg, right, up, -0.92f, dy, 0.92f, dy, 0.115f, 234, 230, 220, 255);
            }
        } else if (insightLevel >= 3 && t.parryTierRequired == 2) {
            // Tier 2 Parry: Hexagonal frame + dual horizontal bars (=)
            float r = 1.05f;
            drawPolygonFrame2D(quads, pose, center, right, up, 6, r, 0.14f, 22, 24, 28, 245);
            drawPolygonFrame2D(quads, pose, centerFg, right, up, 6, r - 0.05f, 0.075f, 234, 230, 220, 255);
            for (float dy : new float[]{-0.30f, 0.30f}) {
                drawQuadStroke2D(quads, pose, center, right, up, -0.66f, dy, 0.66f, dy, 0.18f, 22, 24, 28, 245);
                drawQuadStroke2D(quads, pose, centerFg, right, up, -0.62f, dy, 0.62f, dy, 0.11f, 234, 230, 220, 255);
            }
        } else {
            // Parryable Tier 1 (or Mid Insight generic parryable): Crisp Diamond + bold vertical bisecting bar (|)
            float r = 1.15f;
            drawPolygonFrame2D(quads, pose, center, right, up, 4, r, 0.14f, 22, 24, 28, 245);
            drawPolygonFrame2D(quads, pose, centerFg, right, up, 4, r - 0.05f, 0.075f, 234, 230, 220, 255);
            drawQuadStroke2D(quads, pose, center, right, up, 0f, -0.92f, 0f, 0.92f, 0.18f, 22, 24, 28, 245);
            drawQuadStroke2D(quads, pose, centerFg, right, up, 0f, -0.88f, 0f, 0.88f, 0.115f, 234, 230, 220, 255);
        }
    }

    private static void renderVitalMarkers(VertexConsumer lines, PoseStack.Pose pose, ActiveTelegraph t) {
        if (t.vitalMask == 0) {
            return;
        }
        // Subtle #C4D9E8 scientist wireframe diamond around every exposed vital zone bit (0x01 / 0x02 / 0x04)
        float[] heights = {1.55f, 1.05f, 0.55f};
        for (int bit = 0; bit < 3; bit++) {
            if ((t.vitalMask & (1 << bit)) == 0) {
                continue;
            }
            float y = t.oy + heights[bit];
            float r = 0.22f;
            Vec3f n = new Vec3f(t.ox, y + r, t.oz);
            Vec3f s = new Vec3f(t.ox, y - r, t.oz);
            Vec3f e = new Vec3f(t.ox + r, y, t.oz);
            Vec3f w = new Vec3f(t.ox - r, y, t.oz);
            drawLine(lines, pose, n, e, 196, 217, 232, 220);
            drawLine(lines, pose, e, s, 196, 217, 232, 220);
            drawLine(lines, pose, s, w, 196, 217, 232, 220);
            drawLine(lines, pose, w, n, 196, 217, 232, 220);
        }
    }

    // ---- 2D Billboard Geometry Helpers ----

    private static void drawRectFrame2D(
            VertexConsumer quads, PoseStack.Pose pose, Vec3f c, Vec3f right, Vec3f up,
            float hw, float hh, float thickness, int r, int g, int b, int a
    ) {
        drawQuadStroke2D(quads, pose, c, right, up, -hw, hh, hw, hh, thickness, r, g, b, a);
        drawQuadStroke2D(quads, pose, c, right, up, -hw, -hh, hw, -hh, thickness, r, g, b, a);
        drawQuadStroke2D(quads, pose, c, right, up, -hw, -hh, -hw, hh, thickness, r, g, b, a);
        drawQuadStroke2D(quads, pose, c, right, up, hw, -hh, hw, hh, thickness, r, g, b, a);
    }

    private static void drawPolygonFrame2D(
            VertexConsumer quads, PoseStack.Pose pose, Vec3f c, Vec3f right, Vec3f up,
            int sides, float radius, float thickness, int r, int g, int b, int a
    ) {
        for (int i = 0; i < sides; i++) {
            double a0 = (Math.PI * 2.0 * i) / sides + Math.PI * 0.5;
            double a1 = (Math.PI * 2.0 * (i + 1)) / sides + Math.PI * 0.5;
            drawQuadStroke2D(
                    quads, pose, c, right, up,
                    (float) Math.cos(a0) * radius, (float) Math.sin(a0) * radius,
                    (float) Math.cos(a1) * radius, (float) Math.sin(a1) * radius,
                    thickness, r, g, b, a
            );
        }
    }

    private static void drawQuadStroke2D(
            VertexConsumer quads, PoseStack.Pose pose, Vec3f c, Vec3f right, Vec3f up,
            float x0, float y0, float x1, float y1, float halfThick,
            int r, int g, int b, int a
    ) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-4f) return;
        float px = (-dy / len) * halfThick;
        float py = (dx / len) * halfThick;
        Vec3f v0 = proj2D(c, right, up, x0 + px, y0 + py);
        Vec3f v1 = proj2D(c, right, up, x1 + px, y1 + py);
        Vec3f v2 = proj2D(c, right, up, x1 - px, y1 - py);
        Vec3f v3 = proj2D(c, right, up, x0 - px, y0 - py);
        drawDoubleQuad(quads, pose, v0, v1, v2, v3, r, g, b, a);
    }

    private static Vec3f proj2D(Vec3f c, Vec3f right, Vec3f up, float x, float y) {
        return new Vec3f(
                c.x() + right.x() * x + up.x() * y,
                c.y() + right.y() * x + up.y() * y,
                c.z() + right.z() * x + up.z() * y
        );
    }

    // ---- Ground Spatial Geometry Helpers ----

    private static void drawGroundRect(
            VertexConsumer quads, PoseStack.Pose pose,
            float ox, float y, float oz, float fx, float fz, float rx, float rz,
            float halfW, float len, int r, int g, int b, int a
    ) {
        Vec3f p0 = new Vec3f(ox - rx * halfW, y, oz - rz * halfW);
        Vec3f p1 = new Vec3f(ox + rx * halfW, y, oz + rz * halfW);
        Vec3f p2 = new Vec3f(ox + fx * len + rx * halfW, y, oz + fz * len + rz * halfW);
        Vec3f p3 = new Vec3f(ox + fx * len - rx * halfW, y, oz + fz * len - rz * halfW);
        drawDoubleQuad(quads, pose, p0, p1, p2, p3, r, g, b, a);
    }

    private static void drawGroundRectBorder(
            VertexConsumer quads, PoseStack.Pose pose,
            float ox, float y, float oz, float fx, float fz, float rx, float rz,
            float halfW, float len, float thick, int r, int g, int b, int a
    ) {
        Vec3f bL = new Vec3f(ox - rx * halfW, y, oz - rz * halfW);
        Vec3f bR = new Vec3f(ox + rx * halfW, y, oz + rz * halfW);
        Vec3f fR = new Vec3f(ox + fx * len + rx * halfW, y, oz + fz * len + rz * halfW);
        Vec3f fL = new Vec3f(ox + fx * len - rx * halfW, y, oz + fz * len - rz * halfW);
        drawRibbonSegment(quads, pose, bL, bR, fx, fz, thick, r, g, b, a);
        drawRibbonSegment(quads, pose, fL, fR, -fx, -fz, thick, r, g, b, a);
        drawRibbonSegment(quads, pose, bL, fL, rx, rz, thick, r, g, b, a);
        drawRibbonSegment(quads, pose, bR, fR, -rx, -rz, thick, r, g, b, a);
    }

    private static void drawGroundVerticalWall(
            VertexConsumer quads, PoseStack.Pose pose,
            float ox, float y, float oz, float fx, float fz, float rx, float rz,
            float halfW, float len, float h
    ) {
        Vec3f bL = new Vec3f(ox - rx * halfW, y, oz - rz * halfW);
        Vec3f bR = new Vec3f(ox + rx * halfW, y, oz + rz * halfW);
        Vec3f fR = new Vec3f(ox + fx * len + rx * halfW, y, oz + fz * len + rz * halfW);
        Vec3f fL = new Vec3f(ox + fx * len - rx * halfW, y, oz + fz * len - rz * halfW);
        drawWallSeg(quads, pose, bL, fL, h, 216, 207, 190, 95);
        drawWallSeg(quads, pose, fR, bR, h, 216, 207, 190, 95);
        drawWallSeg(quads, pose, fL, fR, h, 234, 230, 220, 125);
    }

    private static void drawSectorContour(
            VertexConsumer quads, PoseStack.Pose pose,
            float ox, float y, float oz, float yawRad, float halfArc, float radius,
            float thick, int segs, int r, int g, int b, int a
    ) {
        float rIn = Math.max(0.05f, radius - thick);
        for (int i = 0; i < segs; i++) {
            float a0 = yawRad - halfArc + (2f * halfArc * i) / segs;
            float a1 = yawRad - halfArc + (2f * halfArc * (i + 1)) / segs;
            Vec3f o0 = new Vec3f(ox + (float) Math.sin(a0) * radius, y, oz + (float) Math.cos(a0) * radius);
            Vec3f o1 = new Vec3f(ox + (float) Math.sin(a1) * radius, y, oz + (float) Math.cos(a1) * radius);
            Vec3f i1 = new Vec3f(ox + (float) Math.sin(a1) * rIn, y, oz + (float) Math.cos(a1) * rIn);
            Vec3f i0 = new Vec3f(ox + (float) Math.sin(a0) * rIn, y, oz + (float) Math.cos(a0) * rIn);
            drawDoubleQuad(quads, pose, o0, o1, i1, i0, r, g, b, a);
        }
        // Radial side boundaries
        Vec3f center = new Vec3f(ox, y, oz);
        for (float ang : new float[]{yawRad - halfArc, yawRad + halfArc}) {
            Vec3f edge = new Vec3f(ox + (float) Math.sin(ang) * radius, y, oz + (float) Math.cos(ang) * radius);
            float nx = (float) Math.cos(ang);
            float nz = -(float) Math.sin(ang);
            drawRibbonSegment(quads, pose, center, edge, nx, nz, thick * 0.7f, r, g, b, a);
        }
    }

    private static void drawSectorFill(
            VertexConsumer quads, PoseStack.Pose pose,
            float ox, float y, float oz, float yawRad, float halfArc, float radius,
            int segs, int r, int g, int b, int a
    ) {
        Vec3f c = new Vec3f(ox, y, oz);
        for (int i = 0; i < segs; i++) {
            float a0 = yawRad - halfArc + (2f * halfArc * i) / segs;
            float a1 = yawRad - halfArc + (2f * halfArc * (i + 1)) / segs;
            Vec3f p0 = new Vec3f(ox + (float) Math.sin(a0) * radius, y, oz + (float) Math.cos(a0) * radius);
            Vec3f p1 = new Vec3f(ox + (float) Math.sin(a1) * radius, y, oz + (float) Math.cos(a1) * radius);
            drawDoubleQuad(quads, pose, c, p0, p1, c, r, g, b, a);
        }
    }

    private static void drawSectorVerticalRim(
            VertexConsumer quads, PoseStack.Pose pose,
            float ox, float y, float oz, float yawRad, float halfArc, float radius, float h, int segs
    ) {
        for (int i = 0; i < segs; i++) {
            float a0 = yawRad - halfArc + (2f * halfArc * i) / segs;
            float a1 = yawRad - halfArc + (2f * halfArc * (i + 1)) / segs;
            Vec3f p0 = new Vec3f(ox + (float) Math.sin(a0) * radius, y, oz + (float) Math.cos(a0) * radius);
            Vec3f p1 = new Vec3f(ox + (float) Math.sin(a1) * radius, y, oz + (float) Math.cos(a1) * radius);
            drawWallSeg(quads, pose, p0, p1, h, 234, 230, 220, 105);
        }
    }

    private static void drawCircleContour(
            VertexConsumer quads, PoseStack.Pose pose,
            float ox, float y, float oz, float radius, float thick, int segs, boolean dashed,
            int r, int g, int b, int a
    ) {
        float rIn = Math.max(0.05f, radius - thick);
        for (int i = 0; i < segs; i++) {
            if (dashed && (i % 2 == 1)) continue;
            double a0 = (Math.PI * 2.0 * i) / segs;
            double a1 = (Math.PI * 2.0 * (i + 1)) / segs;
            Vec3f o0 = new Vec3f(ox + (float) Math.cos(a0) * radius, y, oz + (float) Math.sin(a0) * radius);
            Vec3f o1 = new Vec3f(ox + (float) Math.cos(a1) * radius, y, oz + (float) Math.sin(a1) * radius);
            Vec3f i1 = new Vec3f(ox + (float) Math.cos(a1) * rIn, y, oz + (float) Math.sin(a1) * rIn);
            Vec3f i0 = new Vec3f(ox + (float) Math.cos(a0) * rIn, y, oz + (float) Math.sin(a0) * rIn);
            drawDoubleQuad(quads, pose, o0, o1, i1, i0, r, g, b, a);
        }
    }

    private static void drawCircleFill(
            VertexConsumer quads, PoseStack.Pose pose,
            float ox, float y, float oz, float radius, int segs,
            int r, int g, int b, int a
    ) {
        Vec3f c = new Vec3f(ox, y, oz);
        for (int i = 0; i < segs; i++) {
            double a0 = (Math.PI * 2.0 * i) / segs;
            double a1 = (Math.PI * 2.0 * (i + 1)) / segs;
            Vec3f p0 = new Vec3f(ox + (float) Math.cos(a0) * radius, y, oz + (float) Math.sin(a0) * radius);
            Vec3f p1 = new Vec3f(ox + (float) Math.cos(a1) * radius, y, oz + (float) Math.sin(a1) * radius);
            drawDoubleQuad(quads, pose, c, p0, p1, c, r, g, b, a);
        }
    }

    private static void drawLineRing(
            VertexConsumer lines, PoseStack.Pose pose,
            float ox, float y, float oz, float radius, int segs,
            int r, int g, int b, int a
    ) {
        for (int i = 0; i < segs; i++) {
            double a0 = (Math.PI * 2.0 * i) / segs;
            double a1 = (Math.PI * 2.0 * (i + 1)) / segs;
            Vec3f p0 = new Vec3f(ox + (float) Math.cos(a0) * radius, y, oz + (float) Math.sin(a0) * radius);
            Vec3f p1 = new Vec3f(ox + (float) Math.cos(a1) * radius, y, oz + (float) Math.sin(a1) * radius);
            drawLine(lines, pose, p0, p1, r, g, b, a);
        }
    }

    private static void drawRibbonSegment(
            VertexConsumer quads, PoseStack.Pose pose,
            Vec3f a, Vec3f b, float nx, float nz, float width,
            int r, int g, int bl, int al
    ) {
        Vec3f a2 = new Vec3f(a.x() + nx * width, a.y(), a.z() + nz * width);
        Vec3f b2 = new Vec3f(b.x() + nx * width, b.y(), b.z() + nz * width);
        drawDoubleQuad(quads, pose, a, b, b2, a2, r, g, bl, al);
    }

    private static void drawWallSeg(
            VertexConsumer quads, PoseStack.Pose pose,
            Vec3f a, Vec3f b, float h, int r, int g, int bl, int al
    ) {
        Vec3f aTop = new Vec3f(a.x(), a.y() + h, a.z());
        Vec3f bTop = new Vec3f(b.x(), b.y() + h, b.z());
        drawDoubleQuad(quads, pose, a, b, bTop, aTop, r, g, bl, al);
    }

    private static void drawDoubleQuad(
            VertexConsumer quads, PoseStack.Pose pose,
            Vec3f v0, Vec3f v1, Vec3f v2, Vec3f v3,
            int r, int g, int b, int a
    ) {
        quads.addVertex(pose, v0.x(), v0.y(), v0.z()).setColor(r, g, b, a);
        quads.addVertex(pose, v1.x(), v1.y(), v1.z()).setColor(r, g, b, a);
        quads.addVertex(pose, v2.x(), v2.y(), v2.z()).setColor(r, g, b, a);
        quads.addVertex(pose, v3.x(), v3.y(), v3.z()).setColor(r, g, b, a);

        quads.addVertex(pose, v3.x(), v3.y(), v3.z()).setColor(r, g, b, a);
        quads.addVertex(pose, v2.x(), v2.y(), v2.z()).setColor(r, g, b, a);
        quads.addVertex(pose, v1.x(), v1.y(), v1.z()).setColor(r, g, b, a);
        quads.addVertex(pose, v0.x(), v0.y(), v0.z()).setColor(r, g, b, a);
    }

    private static void drawLine(VertexConsumer lines, PoseStack.Pose pose, Vec3f a, Vec3f b, int r, int g, int bCol, int alpha) {
        float dx = b.x() - a.x();
        float dy = b.y() - a.y();
        float dz = b.z() - a.z();
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float nx = len > 1e-6f ? dx / len : 0f;
        float ny = len > 1e-6f ? dy / len : 1f;
        float nz = len > 1e-6f ? dz / len : 0f;
        lines.addVertex(pose, a.x(), a.y(), a.z()).setColor(r, g, bCol, alpha).setNormal(pose, nx, ny, nz);
        lines.addVertex(pose, b.x(), b.y(), b.z()).setColor(r, g, bCol, alpha).setNormal(pose, nx, ny, nz);
    }
}
