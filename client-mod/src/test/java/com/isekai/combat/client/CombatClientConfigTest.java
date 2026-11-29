package com.isekai.combat.client;

import com.isekai.combat.client.config.CombatClientConfig;
import com.isekai.combat.client.config.CombatClientConfig.BindKind;
import com.isekai.combat.client.config.CombatClientConfig.InputBinding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class CombatClientConfigTest {

    @Test
    void testConfigPersistsWheelSideButtonsAndCameraSettings(@TempDir Path tmpDir) {
        Path cfgFile = tmpDir.resolve("isekaicombat.json");
        CombatClientConfig cfg = CombatClientConfig.loadOrCreate(cfgFile);
        assertTrue(Files.isRegularFile(cfgFile));
        assertEquals(BindKind.WHEEL_UP, cfg.speedUp.kind);
        assertEquals(BindKind.WHEEL_DOWN, cfg.speedDown.kind);
        assertEquals(BindKind.MOUSE_BUTTON, cfg.powerUp.kind);
        assertEquals(GLFW.GLFW_MOUSE_BUTTON_4, cfg.powerUp.code);
        assertEquals(GLFW.GLFW_MOUSE_BUTTON_5, cfg.powerDown.code);

        // Mutate bindings across keyboard, wheel, and side buttons
        cfg.speedUp = InputBinding.key(GLFW.GLFW_KEY_UP);
        cfg.speedDown = InputBinding.mouseButton(GLFW.GLFW_MOUSE_BUTTON_5);
        cfg.powerUp = InputBinding.wheelUp();
        cfg.powerDown = InputBinding.wheelDown();
        cfg.cameraDistance = 4.1f;
        cfg.save(cfgFile);

        CombatClientConfig reloaded = CombatClientConfig.loadOrCreate(cfgFile);
        assertEquals(InputBinding.key(GLFW.GLFW_KEY_UP), reloaded.speedUp);
        assertEquals(InputBinding.mouseButton(GLFW.GLFW_MOUSE_BUTTON_5), reloaded.speedDown);
        assertEquals(InputBinding.wheelUp(), reloaded.powerUp);
        assertEquals(InputBinding.wheelDown(), reloaded.powerDown);
        assertEquals(4.1f, reloaded.cameraDistance, 1e-4f);
    }
}
