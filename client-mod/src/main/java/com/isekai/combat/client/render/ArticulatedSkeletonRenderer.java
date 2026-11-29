package com.isekai.combat.client.render;

import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.client.net.ClientCombatState.BladeTrailSample;
import com.isekai.combat.client.net.ClientCombatState.ForgeSpark;
import com.isekai.combat.client.net.ClientCombatState.ShowcaseMode;
import com.isekai.combat.client.net.ClientSyncController;
import com.isekai.combat.client.net.ClientSyncController.TrackedPoseState;
import com.isekai.combat.shared.joint.JointId;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.PoseEntityEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cDebugBladeState;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Renders:
 * 1) Solid dark-iron/brass 3D articulated silhouettes for PLAYER, HUMANOID_OPPONENT, and HAMLET_IRON_GOLEM
 * 2) Slim forged steel sword + #C4D9E8 razor-thin blade-tip silver glint + #8FAEC4 air refraction wake
 * 3) Discrete #D89040 / (240,200,120) high-temp forge sparks
 * 4) Stage 2 F8 stick skeleton + gold debug blade + crimson contact cross (when debugOverlayEnabled)
 *
 * Note: Emits all RenderType.debugQuads() vertices BEFORE requesting RenderType.lines() so
 * Minecraft's BufferSource never flushes an in-progress BufferBuilder mid-draw.
 */
public final class ArticulatedSkeletonRenderer {

    private record RenderTargetPose(
            UUID entityId,
            SkeletonType type,
            JointPoseSample sample,
            List<BladeTrailSample> trail,
            int flags,
            int vitalMask
    ) {
    }

    private final ClientSyncController syncController;

    public ArticulatedSkeletonRenderer(ClientSyncController syncController) {
        this.syncController = syncController;
    }

    public void renderWorld(WorldRenderContext context) {
        PoseStack poseStack = context.matrixStack();
        MultiBufferSource consumers = context.consumers();
        if (poseStack == null || consumers == null) {
            return;
        }
        ClientCombatState state = syncController.combatState();
        Minecraft mc = Minecraft.getInstance();
        boolean showcase = state.getShowcaseMode() != ShowcaseMode.OFF;
        boolean hasTracked = !syncController.trackedEntities().isEmpty();
        List<ForgeSpark> sparks = state.getSparksSnapshot();
        boolean drawLiveArmored = state.isWeaponDrawn() || state.isInCombatState() || showcase;

        if (!hasTracked && !showcase && sparks.isEmpty() && !syncController.isDebugOverlayEnabled() && !drawLiveArmored) {
            return;
        }

        List<RenderTargetPose> targets = collectRenderTargets(mc, state, showcase, drawLiveArmored);

        boolean drawTrackedOrArmored = drawLiveArmored || !targets.isEmpty();

        Vec3 cam = context.camera().getPosition();
        poseStack.pushPose();
        poseStack.translate(-cam.x, -cam.y, -cam.z);
        PoseStack.Pose pose = poseStack.last();

        // Pass 1: ALL RenderType.debugQuads()
        if (drawTrackedOrArmored || !sparks.isEmpty()) {
            VertexConsumer quads = consumers.getBuffer(RenderType.debugQuads());
            if (drawTrackedOrArmored) {
                for (RenderTargetPose tgt : targets) {
                    renderSolidSilhouetteQuads(quads, pose, tgt.sample(), tgt.type());
                    renderBladeTrailQuads(quads, pose, tgt.trail());
                }
            }
            renderForgeSparkQuads(quads, pose, sparks);
        }

        // Pass 2: ALL RenderType.lines()
        VertexConsumer lines = consumers.getBuffer(RenderType.lines());
        if (drawTrackedOrArmored) {
            for (RenderTargetPose tgt : targets) {
                renderSolidSilhouetteEdges(lines, pose, tgt.sample(), tgt.type(), tgt.flags(), tgt.vitalMask());
                renderBladeTrailLines(lines, pose, tgt.trail());
            }
        }
        renderForgeSparkLines(lines, pose, sparks);

        if (syncController.isDebugOverlayEnabled()) {
            for (RenderTargetPose tgt : targets) {
                renderStage2StickOverlay(lines, pose, tgt.sample());
            }
            S2cDebugBladeState dbg = syncController.getLatestDebugBlade();
            if (dbg != null && dbg.rejectedReason() == 0) {
                Vec3f sBase = new Vec3f(dbg.baseX(), dbg.baseY() + 0.015f, dbg.baseZ());
                Vec3f sTip = new Vec3f(dbg.tipX(), dbg.tipY() + 0.015f, dbg.tipZ());
                drawLine(lines, pose, sBase, sTip, 224, 176, 72, 255);
                drawCross(lines, pose, sTip, 0.06f, 224, 176, 72, 255);
                if (dbg.contactOccurred()) {
                    Vec3f c = new Vec3f(dbg.contactX(), dbg.contactY(), dbg.contactZ());
                    drawCross(lines, pose, c, 0.36f, 224, 48, 56, 255);
                    drawCross(lines, pose, new Vec3f(c.x(), c.y() + 0.02f, c.z()), 0.24f, 240, 88, 92, 255);
                } else if (syncController.hasRecentContactOverlay()) {
                    Vec3f c = syncController.getLatestContactOverlayPoint();
                    drawCross(lines, pose, c, 0.36f, 224, 48, 56, 255);
                    drawCross(lines, pose, new Vec3f(c.x(), c.y() + 0.02f, c.z()), 0.24f, 240, 88, 92, 255);
                }
            }
        }

        poseStack.popPose();
    }

    private List<RenderTargetPose> collectRenderTargets(
            Minecraft mc,
            ClientCombatState state,
            boolean showcase,
            boolean drawLiveArmored
    ) {
        List<RenderTargetPose> targets = new ArrayList<>();
        for (TrackedPoseState tracked : syncController.trackedEntities()) {
            PoseEntityEntry entry = tracked.latestServerEntry;
            if (entry == null || (entry.flags() & CombatChannelConstants.POSE_FLAG_VISIBLE) == 0) {
                continue;
            }
            JointPoseSample sample = tracked.lastEvaluatedPose != null
                    ? tracked.lastEvaluatedPose
                    : JointPoseEvaluator.evaluate(
                            entry.skeletonType(),
                            entry.clipId(),
                            entry.phase(),
                            entry.clipTick(),
                            tracked.lastServerTick,
                            entry.wx(),
                            entry.wy(),
                            entry.wz(),
                            entry.yaw(),
                            entry.pitch(),
                            entry.curveYaw(),
                            entry.curvePitch(),
                            new float[]{entry.pelvisQx(), entry.pelvisQy(), entry.pelvisQz(), entry.pelvisQw()},
                            new float[]{entry.wristQx(), entry.wristQy(), entry.wristQz(), entry.wristQw()}
                    );
            targets.add(new RenderTargetPose(
                    tracked.entityUuid,
                    entry.skeletonType(),
                    sample,
                    state.getBladeTrail(tracked.entityUuid),
                    entry.flags(),
                    entry.vitalMask()
            ));
        }

        if (showcase && mc != null && mc.player != null) {
            double px = mc.player.getX();
            double py = mc.player.getY();
            double pz = mc.player.getZ();
            float yaw = mc.player.getYRot();

            boolean swinging = state.getShowcaseMode() == ShowcaseMode.IN_COMBAT
                    || state.getShowcaseMode() == ShowcaseMode.GEAR_BUFFER
                    || state.getShowcaseMode() == ShowcaseMode.DEFENSE_SHATTER;
            String clip = swinging ? JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ : JointPoseEvaluator.CLIP_IDLE_STANCE;
            float clipTick = swinging ? 6.2f : 0.0f;
            MotionPhase phase = swinging ? MotionPhase.ACTIVE : MotionPhase.RECOVERY;

            JointPoseSample playerPose = JointPoseEvaluator.evaluate(
                    SkeletonType.PLAYER, clip, phase, clipTick, 100L,
                    px, py, pz, yaw, mc.player.getXRot(), 8.0f, -4.0f
            );
            List<BladeTrailSample> trail = List.of();
            if (swinging) {
                JointPoseSample s0 = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, clip, MotionPhase.ACTIVE, 4.4f, 97L, px, py, pz, yaw, 0f, 8f, -4f);
                JointPoseSample s1 = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, clip, MotionPhase.ACTIVE, 5.0f, 98L, px, py, pz, yaw, 0f, 8f, -4f);
                JointPoseSample s2 = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, clip, MotionPhase.ACTIVE, 5.6f, 99L, px, py, pz, yaw, 0f, 8f, -4f);
                trail = List.of(
                        new BladeTrailSample(s0.bladeBase(), s0.bladeTip(), 97L),
                        new BladeTrailSample(s1.bladeBase(), s1.bladeTip(), 98L),
                        new BladeTrailSample(s2.bladeBase(), s2.bladeTip(), 99L),
                        new BladeTrailSample(playerPose.bladeBase(), playerPose.bladeTip(), 100L)
                );
            }
            targets.add(new RenderTargetPose(mc.player.getUUID(), SkeletonType.PLAYER, playerPose, trail, CombatChannelConstants.POSE_FLAG_VISIBLE, 0));

            double yawRad = Math.toRadians(-yaw);
            float fwdX = (float) Math.sin(yawRad);
            float fwdZ = (float) Math.cos(yawRad);
            float rightX = (float) Math.cos(yawRad);
            float rightZ = (float) -Math.sin(yawRad);
            double ox = px + fwdX * 3.6 - rightX * 0.45;
            double oz = pz + fwdZ * 3.6 - rightZ * 0.45;
            SkeletonType oppType = state.getShowcaseMode().name().startsWith("TELEGRAPH_")
                    ? SkeletonType.HAMLET_IRON_GOLEM
                    : SkeletonType.HUMANOID_OPPONENT;
            JointPoseSample oppPose = JointPoseEvaluator.evaluate(
                    oppType, JointPoseEvaluator.CLIP_IDLE_STANCE, MotionPhase.RECOVERY, 0.0f, 100L,
                    ox, py, oz, yaw + 180.0f, 0.0f, 0.0f, 0.0f
            );
            targets.add(new RenderTargetPose(UUID.nameUUIDFromBytes("ShowcaseOpp".getBytes()), oppType, oppPose, List.of(), CombatChannelConstants.POSE_FLAG_VISIBLE, 0));
        } else if (drawLiveArmored && mc != null && mc.player != null && !isPlayerTracked(mc.player.getUUID())) {
            JointPoseSample selfSample = JointPoseEvaluator.evaluate(
                    SkeletonType.PLAYER,
                    JointPoseEvaluator.CLIP_IDLE_STANCE,
                    MotionPhase.RECOVERY,
                    (syncController.getClientTick() % 60),
                    syncController.getClientTick(),
                    mc.player.getX(),
                    mc.player.getY(),
                    mc.player.getZ(),
                    mc.player.getYRot(),
                    mc.player.getXRot(),
                    0f,
                    0f
            );
            targets.add(new RenderTargetPose(
                    mc.player.getUUID(),
                    SkeletonType.PLAYER,
                    selfSample,
                    state.getBladeTrail(mc.player.getUUID()),
                    CombatChannelConstants.POSE_FLAG_VISIBLE,
                    0
            ));
        }
        return targets;
    }

    private boolean isPlayerTracked(UUID playerId) {
        if (playerId == null) return false;
        for (TrackedPoseState s : syncController.trackedEntities()) {
            if (playerId.equals(s.entityUuid)) {
                return true;
            }
        }
        return false;
    }

    private static void renderSolidSilhouetteQuads(
            VertexConsumer quads, PoseStack.Pose pose, JointPoseSample sample, SkeletonType type
    ) {
        float limbScale = (type == SkeletonType.HAMLET_IRON_GOLEM) ? 1.65f : 1.0f;
        Vec3f pelvis = sample.worldPosition(JointId.PELVIS);
        Vec3f torso = sample.worldPosition(JointId.TORSO);
        Vec3f head = sample.worldPosition(JointId.HEAD);
        Vec3f lArm = sample.worldPosition(JointId.LEFT_ARM);
        Vec3f rArm = sample.worldPosition(JointId.RIGHT_ARM);
        Vec3f lWrist = sample.worldPosition(JointId.LEFT_WRIST);
        Vec3f rWrist = sample.worldPosition(JointId.RIGHT_WRIST);
        Vec3f lLeg = sample.worldPosition(JointId.LEFT_LEG);
        Vec3f rLeg = sample.worldPosition(JointId.RIGHT_LEG);
        Vec3f wBase = sample.worldPosition(JointId.WEAPON_BASE);
        Vec3f wTip = sample.worldPosition(JointId.WEAPON_TIP);

        drawLimbPrismQuads(quads, pose, pelvis, torso, 0.23f * limbScale, 24, 26, 32, 245);
        drawLimbPrismQuads(quads, pose, torso, head, 0.085f * limbScale, 24, 26, 32, 245);
        Vec3f headTop = new Vec3f(head.x(), head.y() + 0.25f * limbScale, head.z());
        drawLimbPrismQuads(quads, pose, head, headTop, 0.15f * limbScale, 22, 24, 28, 245);
        drawLimbPrismQuads(quads, pose, torso, lArm, 0.095f * limbScale, 30, 33, 40, 240);
        drawLimbPrismQuads(quads, pose, torso, rArm, 0.095f * limbScale, 30, 33, 40, 240);
        drawLimbPrismQuads(quads, pose, lArm, lWrist, 0.085f * limbScale, 26, 28, 34, 245);
        drawLimbPrismQuads(quads, pose, rArm, rWrist, 0.085f * limbScale, 26, 28, 34, 245);
        drawLimbPrismQuads(quads, pose, pelvis, lLeg, 0.105f * limbScale, 22, 24, 28, 245);
        drawLimbPrismQuads(quads, pose, pelvis, rLeg, 0.105f * limbScale, 22, 24, 28, 245);
        drawLimbPrismQuads(quads, pose, rWrist, wBase, 0.032f * limbScale, 110, 91, 55, 255);
        drawLimbPrismQuads(quads, pose, wBase, wTip, 0.022f * limbScale, 92, 95, 102, 250);
    }

    private static void renderSolidSilhouetteEdges(
            VertexConsumer lines, PoseStack.Pose pose, JointPoseSample sample, SkeletonType type, int flags, int vitalMask
    ) {
        float limbScale = (type == SkeletonType.HAMLET_IRON_GOLEM) ? 1.65f : 1.0f;
        Vec3f pelvis = sample.worldPosition(JointId.PELVIS);
        Vec3f torso = sample.worldPosition(JointId.TORSO);
        Vec3f head = sample.worldPosition(JointId.HEAD);
        Vec3f lArm = sample.worldPosition(JointId.LEFT_ARM);
        Vec3f rArm = sample.worldPosition(JointId.RIGHT_ARM);
        Vec3f lWrist = sample.worldPosition(JointId.LEFT_WRIST);
        Vec3f rWrist = sample.worldPosition(JointId.RIGHT_WRIST);
        Vec3f lLeg = sample.worldPosition(JointId.LEFT_LEG);
        Vec3f rLeg = sample.worldPosition(JointId.RIGHT_LEG);
        Vec3f wBase = sample.worldPosition(JointId.WEAPON_BASE);
        Vec3f wTip = sample.worldPosition(JointId.WEAPON_TIP);

        boolean staggered = (flags & CombatChannelConstants.POSE_FLAG_STAGGERED) != 0;
        int tr = staggered ? 168 : 96;
        int tg = staggered ? 34 : 80;
        int tb = staggered ? 44 : 48;

        drawLimbPrismLines(lines, pose, pelvis, torso, 0.23f * limbScale, tr, tg, tb, 210);
        drawLimbPrismLines(lines, pose, torso, head, 0.085f * limbScale, 82, 85, 92, 195);
        Vec3f headTop = new Vec3f(head.x(), head.y() + 0.25f * limbScale, head.z());
        drawLimbPrismLines(lines, pose, head, headTop, 0.15f * limbScale, 82, 85, 92, 210);
        drawLimbPrismLines(lines, pose, torso, lArm, 0.095f * limbScale, tr, tg, tb, 190);
        drawLimbPrismLines(lines, pose, torso, rArm, 0.095f * limbScale, tr, tg, tb, 190);
        drawLimbPrismLines(lines, pose, lArm, lWrist, 0.085f * limbScale, 82, 85, 92, 195);
        drawLimbPrismLines(lines, pose, rArm, rWrist, 0.085f * limbScale, 110, 91, 55, 200);
        drawLimbPrismLines(lines, pose, pelvis, lLeg, 0.105f * limbScale, 72, 75, 82, 195);
        drawLimbPrismLines(lines, pose, pelvis, rLeg, 0.105f * limbScale, 72, 75, 82, 195);
        drawLimbPrismLines(lines, pose, rWrist, wBase, 0.032f * limbScale, 96, 80, 48, 230);
        drawLimbPrismLines(lines, pose, wBase, wTip, 0.022f * limbScale, 122, 125, 130, 230);

        if (staggered) {
            drawCross(lines, pose, torso, 0.28f * limbScale, 192, 42, 52, 240);
        }
        if (vitalMask != 0) {
            if ((vitalMask & 0x01) != 0) {
                drawCross(lines, pose, head, 0.19f * limbScale, 196, 217, 232, 235);
            }
            if ((vitalMask & 0x02) != 0) {
                drawCross(lines, pose, torso, 0.22f * limbScale, 196, 217, 232, 235);
            }
            if ((vitalMask & 0x04) != 0) {
                drawCross(lines, pose, pelvis, 0.20f * limbScale, 196, 217, 232, 235);
            }
        }
    }

    private static void renderBladeTrailQuads(VertexConsumer quads, PoseStack.Pose pose, List<BladeTrailSample> trail) {
        if (trail == null || trail.size() < 2) return;
        int n = trail.size();
        for (int i = 1; i < n; i++) {
            BladeTrailSample prev = trail.get(i - 1);
            BladeTrailSample curr = trail.get(i);
            float t = (float) i / (float) (n - 1);
            int glintAlpha = Math.round(90 + 150 * t);
            int airAlpha = Math.round(35 + 55 * t);

            Vec3f prevInner = lerpVec(prev.tip(), prev.base(), 0.028f);
            Vec3f currInner = lerpVec(curr.tip(), curr.base(), 0.028f);
            drawDoubleSidedQuad(quads, pose, prev.tip(), curr.tip(), currInner, prevInner, 196, 217, 232, glintAlpha);

            Vec3f prevAirOuter = lerpVec(prev.tip(), prev.base(), 0.032f);
            Vec3f currAirOuter = lerpVec(curr.tip(), curr.base(), 0.032f);
            Vec3f prevAirInner = lerpVec(prev.tip(), prev.base(), 0.068f);
            Vec3f currAirInner = lerpVec(curr.tip(), curr.base(), 0.068f);
            drawDoubleSidedQuad(quads, pose, prevAirOuter, currAirOuter, currAirInner, prevAirInner, 143, 174, 196, airAlpha);
        }
    }

    private static void renderBladeTrailLines(VertexConsumer lines, PoseStack.Pose pose, List<BladeTrailSample> trail) {
        if (trail == null || trail.size() < 2) return;
        int n = trail.size();
        for (int i = 1; i < n; i++) {
            BladeTrailSample prev = trail.get(i - 1);
            BladeTrailSample curr = trail.get(i);
            float t = (float) i / (float) (n - 1);
            int glintAlpha = Math.min(255, Math.round(110 + 145 * t));
            drawLine(lines, pose, prev.tip(), curr.tip(), 196, 217, 232, glintAlpha);
        }
    }

    private static void renderForgeSparkQuads(VertexConsumer quads, PoseStack.Pose pose, List<ForgeSpark> sparks) {
        if (sparks == null || sparks.isEmpty()) return;
        for (ForgeSpark s : sparks) {
            float lifeFrac = Math.max(0.0f, 1.0f - (s.ageTicks / s.maxLifeTicks));
            int alpha = Math.round(140 + 115 * lifeFrac);
            Vec3f q0 = new Vec3f(s.x - 0.014f, s.y + 0.014f, s.z);
            Vec3f q1 = new Vec3f(s.x + 0.014f, s.y + 0.014f, s.z);
            Vec3f q2 = new Vec3f(s.x + 0.014f, s.y - 0.014f, s.z);
            Vec3f q3 = new Vec3f(s.x - 0.014f, s.y - 0.014f, s.z);
            drawDoubleSidedQuad(quads, pose, q0, q1, q2, q3, 216, 144, 64, alpha);
        }
    }

    private static void renderForgeSparkLines(VertexConsumer lines, PoseStack.Pose pose, List<ForgeSpark> sparks) {
        if (sparks == null || sparks.isEmpty()) return;
        for (ForgeSpark s : sparks) {
            float lifeFrac = Math.max(0.0f, 1.0f - (s.ageTicks / s.maxLifeTicks));
            int alpha = Math.round(140 + 115 * lifeFrac);
            Vec3f p0 = new Vec3f(s.x, s.y, s.z);
            Vec3f p1 = new Vec3f(s.x - s.vx * 2.2f, s.y - s.vy * 2.2f, s.z - s.vz * 2.2f);
            if (s.hotCore) {
                drawLine(lines, pose, p0, p1, 240, 200, 120, alpha);
            } else {
                drawLine(lines, pose, p0, p1, 216, 144, 64, alpha);
            }
        }
    }

    private static void renderStage2StickOverlay(VertexConsumer lines, PoseStack.Pose pose, JointPoseSample sample) {
        for (JointId j : JointId.values()) {
            Vec3f pos = sample.worldPosition(j);
            drawCross(lines, pose, pos, 0.035f, 182, 200, 218, 235);
            JointId parent = j.parent();
            if (parent == null) {
                continue;
            }
            Vec3f a = sample.worldPosition(parent);
            if (j == JointId.WEAPON_TIP) {
                drawLine(lines, pose, a, pos, 210, 224, 238, 255);
            } else {
                drawLine(lines, pose, a, pos, 148, 162, 176, 220);
            }
        }
    }

    private static void drawLimbPrismQuads(
            VertexConsumer quads, PoseStack.Pose pose, Vec3f a, Vec3f b, float halfW, int r, int g, int bl, int al
    ) {
        Vec3f[] v = computePrismVertices(a, b, halfW);
        if (v == null) return;
        drawDoubleSidedQuad(quads, pose, v[0], v[1], v[5], v[4], r, g, bl, al);
        drawDoubleSidedQuad(quads, pose, v[1], v[2], v[6], v[5], r, g, bl, al);
        drawDoubleSidedQuad(quads, pose, v[2], v[3], v[7], v[6], r, g, bl, al);
        drawDoubleSidedQuad(quads, pose, v[3], v[0], v[4], v[7], r, g, bl, al);
        drawDoubleSidedQuad(quads, pose, v[0], v[3], v[2], v[1], r, g, bl, al);
        drawDoubleSidedQuad(quads, pose, v[4], v[5], v[6], v[7], r, g, bl, al);
    }

    private static void drawLimbPrismLines(
            VertexConsumer lines, PoseStack.Pose pose, Vec3f a, Vec3f b, float halfW, int er, int eg, int eb, int ea
    ) {
        Vec3f[] v = computePrismVertices(a, b, halfW);
        if (v == null) return;
        drawLine(lines, pose, v[0], v[4], er, eg, eb, ea);
        drawLine(lines, pose, v[2], v[6], er, eg, eb, ea);
    }

    private static Vec3f[] computePrismVertices(Vec3f a, Vec3f b, float halfW) {
        float dx = b.x() - a.x();
        float dy = b.y() - a.y();
        float dz = b.z() - a.z();
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4f) return null;
        float nx = dx / len, ny = dy / len, nz = dz / len;
        float ux, uy, uz;
        if (Math.abs(ny) < 0.9f) {
            ux = -nz; uy = 0f; uz = nx;
        } else {
            ux = 1f; uy = 0f; uz = 0f;
        }
        float uLen = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= uLen; uy /= uLen; uz /= uLen;
        float vx = ny * uz - nz * uy;
        float vy = nz * ux - nx * uz;
        float vz = nx * uy - ny * ux;

        float wa = halfW;
        float wb = halfW * 0.85f;
        return new Vec3f[]{
                offset(a, ux, uy, uz, vx, vy, vz, wa, wa),
                offset(a, ux, uy, uz, vx, vy, vz, -wa, wa),
                offset(a, ux, uy, uz, vx, vy, vz, -wa, -wa),
                offset(a, ux, uy, uz, vx, vy, vz, wa, -wa),
                offset(b, ux, uy, uz, vx, vy, vz, wb, wb),
                offset(b, ux, uy, uz, vx, vy, vz, -wb, wb),
                offset(b, ux, uy, uz, vx, vy, vz, -wb, -wb),
                offset(b, ux, uy, uz, vx, vy, vz, wb, -wb)
        };
    }

    private static Vec3f offset(Vec3f p, float ux, float uy, float uz, float vx, float vy, float vz, float su, float sv) {
        return new Vec3f(p.x() + ux * su + vx * sv, p.y() + uy * su + vy * sv, p.z() + uz * su + vz * sv);
    }

    private static Vec3f lerpVec(Vec3f a, Vec3f b, float t) {
        return new Vec3f(a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t, a.z() + (b.z() - a.z()) * t);
    }

    private static void drawDoubleSidedQuad(
            VertexConsumer quads,
            PoseStack.Pose pose,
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

    private static void drawCross(VertexConsumer lines, PoseStack.Pose pose, Vec3f c, float r, int cr, int cg, int cb, int ca) {
        drawLine(lines, pose, new Vec3f(c.x() - r, c.y(), c.z()), new Vec3f(c.x() + r, c.y(), c.z()), cr, cg, cb, ca);
        drawLine(lines, pose, new Vec3f(c.x(), c.y() - r, c.z()), new Vec3f(c.x(), c.y() + r, c.z()), cr, cg, cb, ca);
        drawLine(lines, pose, new Vec3f(c.x(), c.y(), c.z() - r), new Vec3f(c.x(), c.y(), c.z() + r), cr, cg, cb, ca);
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
