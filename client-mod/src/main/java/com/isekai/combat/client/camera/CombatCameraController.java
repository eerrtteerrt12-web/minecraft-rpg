package com.isekai.combat.client.camera;

import com.isekai.combat.client.config.CombatClientConfig;
import com.isekai.combat.client.mixin.CameraAccessor;
import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.client.net.ClientCombatState.ShowcaseMode;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Manages free 3rd-person over-the-shoulder combat camera with block occlusion clamping
 * and momentary skill lock-on tracking returning cleanly to free camera.
 */
public final class CombatCameraController {

    private final ClientCombatState combatState;
    private final CombatClientConfig config;
    private CameraType preCombatCameraType;
    private boolean forcedThirdPerson;

    public CombatCameraController(ClientCombatState combatState, CombatClientConfig config) {
        this.combatState = combatState;
        this.config = config;
    }

    public void onClientTick(Minecraft mc) {
        if (mc == null || mc.options == null || mc.player == null) {
            return;
        }
        boolean wantThirdPerson = config.thirdPersonInCombat
                && (combatState.isWeaponDrawn() || combatState.getShowcaseMode() != ShowcaseMode.OFF);
        if (wantThirdPerson && !forcedThirdPerson) {
            preCombatCameraType = mc.options.getCameraType();
            if (preCombatCameraType == CameraType.FIRST_PERSON) {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            }
            forcedThirdPerson = true;
        } else if (!wantThirdPerson && forcedThirdPerson) {
            if (preCombatCameraType != null) {
                mc.options.setCameraType(preCombatCameraType);
            }
            preCombatCameraType = null;
            forcedThirdPerson = false;
        }
    }

    public void resetOnDisconnect() {
        forcedThirdPerson = false;
        preCombatCameraType = null;
    }

    public boolean shouldApplyCombatCamera(boolean detached) {
        if (!detached) {
            return false;
        }
        return combatState.isWeaponDrawn()
                || combatState.getShowcaseMode() != ShowcaseMode.OFF
                || combatState.getLockonTicksRemaining() > 0;
    }

    public void adjustThirdPersonCamera(Camera camera, BlockGetter level, Entity entity, float partialTick) {
        if (camera == null || level == null || entity == null) {
            return;
        }
        CameraAccessor acc = (CameraAccessor) camera;
        float yaw = camera.getYRot();
        float pitch = camera.getXRot();

        // Momentary skill lock-on camera slew (yields smoothly back to free camera)
        UUID lockTarget = combatState.getLockonTargetUuid();
        int rem = combatState.getLockonTicksRemaining();
        int total = combatState.getLockonTotalTicks();
        Minecraft mc = Minecraft.getInstance();
        if (lockTarget != null && rem > 0 && total > 0 && mc != null && mc.level != null) {
            Entity targetEntity = findEntityByUuid(mc, lockTarget);
            Vec3 tgt = null;
            if (targetEntity != null && targetEntity.isAlive()) {
                tgt = targetEntity.position().add(0.0, targetEntity.getBbHeight() * 0.62, 0.0);
            } else if (combatState.hasLockonCoords()) {
                tgt = new Vec3(combatState.getLockonTargetX(), combatState.getLockonTargetY() + 1.1, combatState.getLockonTargetZ());
            }
            if (tgt != null) {
                Vec3 eye = entity.getEyePosition(partialTick);
                Vec3 d = tgt.subtract(eye);
                double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
                if (horiz > 0.05) {
                    float tgtYaw = (float) (Mth.atan2(-d.x, d.z) * (180.0 / Math.PI));
                    float tgtPitch = (float) (-Mth.atan2(d.y, horiz) * (180.0 / Math.PI));
                    float weight = Math.min(1.0f, (float) rem / Math.max(1.0f, (float) total)) * 0.65f;
                    yaw = Mth.rotLerp(weight, yaw, tgtYaw);
                    pitch = Mth.lerp(weight, pitch, Mth.clamp(tgtPitch, -45.0f, 55.0f));
                    acc.invokeSetRotation(yaw, pitch);
                }
            }
        }

        // Over-the-shoulder anchor from entity eye position
        Vec3 pivot = new Vec3(
                Mth.lerp(partialTick, entity.xo, entity.getX()),
                Mth.lerp(partialTick, entity.yo, entity.getY()) + entity.getEyeHeight() + config.cameraHeightOffset,
                Mth.lerp(partialTick, entity.zo, entity.getZ())
        );

        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        // Forward look vector in MC coordinates
        double fx = -Math.sin(yawRad) * Math.cos(pitchRad);
        double fy = -Math.sin(pitchRad);
        double fz = Math.cos(yawRad) * Math.cos(pitchRad);
        // Right vector on horizontal plane
        double rx = Math.cos(yawRad);
        double rz = Math.sin(yawRad);

        // Clip shoulder offset against blocks so camera never enters adjacent wall
        Vec3 shoulderTarget = pivot.add(rx * config.cameraShoulderOffset, 0.0, rz * config.cameraShoulderOffset);
        HitResult shoulderHit = level.clip(new ClipContext(
                pivot, shoulderTarget, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, entity
        ));
        Vec3 anchor = shoulderHit.getType() == HitResult.Type.MISS
                ? shoulderTarget
                : shoulderHit.getLocation().add(pivot.subtract(shoulderHit.getLocation()).normalize().scale(0.15));

        acc.invokeSetPosition(anchor);
        float maxDist = acc.invokeGetMaxZoom(config.cameraDistance);
        Vec3 camPos = anchor.add(-fx * maxDist, -fy * maxDist, -fz * maxDist);

        // Subtle impact micro-impulse during hitstop
        int hs = combatState.getHitstopTicksRemaining();
        if (hs > 0) {
            double jitter = ((hs & 1) == 0 ? 1.0 : -1.0) * 0.025;
            camPos = camPos.add(rx * jitter, Math.abs(jitter) * 0.5, rz * jitter);
        }
        acc.invokeSetPosition(camPos);
    }

    private static Entity findEntityByUuid(Minecraft mc, UUID uuid) {
        if (mc.level == null || uuid == null) {
            return null;
        }
        for (Entity e : mc.level.entitiesForRendering()) {
            if (uuid.equals(e.getUUID())) {
                return e;
            }
        }
        return null;
    }
}
