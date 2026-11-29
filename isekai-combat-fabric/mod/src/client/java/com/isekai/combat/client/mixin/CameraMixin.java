package com.isekai.combat.client.mixin;

import com.isekai.combat.client.config.ClientConfig;
import com.isekai.combat.client.input.CameraCtl;
import com.isekai.combat.client.input.InputController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import net.minecraft.world.RaycastContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 01번 5장 카메라(피드백 3 개정): 전투 모드 어깨 너머 3인칭 — 거리 4.3, 오른쪽 0.6, 높이 +0.25. 벽에 막히면 앞으로 당겨짐.
 * 분리 카메라: 카메라 방향은 CameraCtl(마우스·락온)이 정하고, 캐릭터 몸 방향과는 따로 움직인다.
 * 흔들림: 맞을 때 + 내가 때릴 때(히트 킥). 기울기(roll) 없음.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow protected abstract void moveBy(float f, float g, float h);
    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Shadow public abstract Vec3d getPos();
    @Shadow public abstract float getYaw();
    @Shadow public abstract float getPitch();

    @Unique private long isekai$lastNanos;

    @Inject(method = "update", at = @At("HEAD"))
    private void isekai$frame(BlockView area, Entity focused, boolean thirdPerson, boolean inverseView, float tickProgress, CallbackInfo ci) {
        long now = System.nanoTime();
        float frameTicks = isekai$lastNanos == 0 ? 0.05f : Math.min(2f, (now - isekai$lastNanos) / 50_000_000f);
        isekai$lastNanos = now;
        if (focused == MinecraftClient.getInstance().player) CameraCtl.frame(tickProgress, frameTicks);
    }

    @Redirect(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;getYaw(F)F"))
    private float isekai$camYaw(Entity e, float tickProgress) {
        if (e == MinecraftClient.getInstance().player && CameraCtl.active()) return CameraCtl.camYaw;
        return e.getYaw(tickProgress);
    }

    @Redirect(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;getPitch(F)F"))
    private float isekai$camPitch(Entity e, float tickProgress) {
        if (e == MinecraftClient.getInstance().player && CameraCtl.active()) return CameraCtl.camPitch;
        return e.getPitch(tickProgress);
    }

    @ModifyArg(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/Camera;clipToSpace(F)F"), index = 0)
    private float isekai$distance(float desired) {
        if (!InputController.inCombat()) return desired;
        return (float) (desired / 4.0 * ClientConfig.get().cameraDistance);
    }

    @Inject(method = "update", at = @At("TAIL"))
    private void isekai$shoulder(BlockView area, Entity focused, boolean thirdPerson, boolean inverseView, float tickProgress, CallbackInfo ci) {
        var st = InputController.state();
        if (st != null && ClientConfig.get().cameraShake) {
            float amp = 0;
            if (st.shake > 0) amp = 0.5f;
            if (st.kick > 0) amp = Math.max(amp, (float) st.kick * 0.45f);
            if (amp > 0) {
                float jy = (float) Math.sin((st.clientTick + tickProgress) * 2.7) * amp;
                float jp = (float) Math.cos((st.clientTick + tickProgress) * 3.1) * amp + (float) st.kick * 0.25f;
                setRotation(getYaw() + jy, getPitch() + jp);
            }
        }
        if (!InputController.inCombat() || !thirdPerson || inverseView || focused == null) return;
        ClientConfig c = ClientConfig.get();
        Vec3d from = getPos();
        double yawRad = Math.toRadians(getYaw());
        Vec3d right = new Vec3d(-Math.cos(yawRad), 0, -Math.sin(yawRad));
        Vec3d to = from.add(right.multiply(c.shoulderRight)).add(0, c.shoulderUp, 0);
        double frac = 1.0;
        HitResult hit = area.raycast(new RaycastContext(from, to.add(right.multiply(0.15)), RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, focused));
        if (hit.getType() != HitResult.Type.MISS) {
            double d = hit.getPos().distanceTo(from);
            double full = to.add(right.multiply(0.15)).distanceTo(from);
            frac = Math.max(0, (d - 0.15) / Math.max(1e-3, full - 0.15));
        }
        moveBy(0f, (float) (c.shoulderUp * frac), (float) (c.shoulderRight * frac));
    }
}
