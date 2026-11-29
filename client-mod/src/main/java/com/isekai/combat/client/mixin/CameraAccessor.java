package com.isekai.combat.client.mixin;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Camera.class)
public interface CameraAccessor {

    @Invoker("getMaxZoom")
    float invokeGetMaxZoom(float desiredCameraDistance);

    @Invoker("setRotation")
    void invokeSetRotation(float yRot, float xRot);

    @Invoker("setPosition")
    void invokeSetPosition(Vec3 pos);
}
