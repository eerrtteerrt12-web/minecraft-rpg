package com.isekai.combat.client;

import com.isekai.combat.client.config.CombatClientConfig;
import com.isekai.combat.client.config.CombatClientConfig.InputBinding;
import com.isekai.combat.client.input.CombatKeybinds;
import com.isekai.combat.client.input.CombatKeybinds.Action;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class CombatKeybindsTest {

    @Test
    void testWheelAndMouseSideButtonMatchingAndRebinding(@TempDir Path tmpDir) {
        Path cfgFile = tmpDir.resolve("binds.json");
        CombatClientConfig cfg = CombatClientConfig.loadOrCreate(cfgFile);
        CombatKeybinds binds = new CombatKeybinds(cfg, cfgFile);

        assertEquals(Action.SPEED_UP, binds.matchWheel(+1.0));
        assertEquals(Action.SPEED_DOWN, binds.matchWheel(-1.0));
        assertEquals(Action.POWER_UP, binds.matchMouseButton(GLFW.GLFW_MOUSE_BUTTON_4));
        assertEquals(Action.POWER_DOWN, binds.matchMouseButton(GLFW.GLFW_MOUSE_BUTTON_5));
        assertNull(binds.matchWheel(0.0));

        // Rebind power_up to WHEEL_UP and speed_up to KEY_Z, verify persistence
        binds.setBinding(Action.SPEED_UP, InputBinding.key(GLFW.GLFW_KEY_Z));
        binds.setBinding(Action.POWER_UP, InputBinding.wheelUp());

        assertEquals(Action.POWER_UP, binds.matchWheel(+1.0));
        assertNull(binds.matchMouseButton(GLFW.GLFW_MOUSE_BUTTON_4));

        CombatClientConfig reloaded = CombatClientConfig.loadOrCreate(cfgFile);
        CombatKeybinds binds2 = new CombatKeybinds(reloaded, cfgFile);
        assertEquals(Action.POWER_UP, binds2.matchWheel(+1.0));
        assertEquals("Z", binds2.getBinding(Action.SPEED_UP).displayName());
        assertEquals("MB5", binds2.getBinding(Action.POWER_DOWN).displayName());
    }

    @Test
    void testDuplicateBindingsFollowDeterministicActionOrderAndWheelEdgeCases(@TempDir Path tmpDir) {
        Path cfgFile = tmpDir.resolve("dup_binds.json");
        CombatClientConfig cfg = CombatClientConfig.loadOrCreate(cfgFile);
        CombatKeybinds binds = new CombatKeybinds(cfg, cfgFile);

        // Bind POWER_UP to WHEEL_UP while SPEED_UP is also WHEEL_UP -> SPEED_UP precedes POWER_UP in Action.values()
        binds.setBinding(Action.POWER_UP, InputBinding.wheelUp());
        assertEquals(Action.SPEED_UP, binds.matchWheel(+1.0));

        // Bind DASH to MB5 while POWER_DOWN is also MB5 -> POWER_DOWN precedes DASH in Action.values()
        binds.setBinding(Action.DASH, InputBinding.mouseButton(GLFW.GLFW_MOUSE_BUTTON_5));
        assertEquals(Action.POWER_DOWN, binds.matchMouseButton(GLFW.GLFW_MOUSE_BUTTON_5));
        assertNull(binds.matchMouseButton(GLFW.GLFW_MOUSE_BUTTON_4));

        // Zero and NaN wheel deltas never match
        assertNull(binds.matchWheel(0.0));
        assertNull(binds.matchWheel(Double.NaN));
    }
}
