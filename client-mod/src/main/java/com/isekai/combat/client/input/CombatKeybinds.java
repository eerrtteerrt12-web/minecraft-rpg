package com.isekai.combat.client.input;

import com.isekai.combat.client.config.CombatClientConfig;
import com.isekai.combat.client.config.CombatClientConfig.BindKind;
import com.isekai.combat.client.config.CombatClientConfig.InputBinding;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

/**
 * Unified rebindable action registry supporting keyboard keys, mouse wheel up/down,
 * and mouse side buttons (MB4/MB5), persisted in CombatClientConfig.
 */
public final class CombatKeybinds {

    public enum Action {
        SPEED_UP("Speed Gear +"),
        SPEED_DOWN("Speed Gear -"),
        POWER_UP("Power Gear +"),
        POWER_DOWN("Power Gear -"),
        DRAW_SHEATHE("Draw / Sheathe"),
        FAST_THRUST("Fast Thrust"),
        SKILL("Combat Skill"),
        DASH("Dash"),
        ROLL("Roll"),
        V1_MENU("V1 Diagnostic Menu");

        private final String label;

        Action(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private final CombatClientConfig config;
    private final Path configFile;
    private final Map<Action, Boolean> prevKeyboardDown = new EnumMap<>(Action.class);

    public CombatKeybinds(CombatClientConfig config, Path configFile) {
        this.config = config;
        this.configFile = configFile;
        for (Action a : Action.values()) {
            prevKeyboardDown.put(a, Boolean.FALSE);
        }
    }

    public static void registerVanillaKeyMappings(CombatClientConfig cfg) {
        // Expose primary actions in Minecraft's Controls menu while preserving custom wheel/MB4/MB5 support
        registerOne("key.isekaicombat.draw_sheathe", cfg.drawSheathe);
        registerOne("key.isekaicombat.fast_thrust", cfg.fastThrust);
        registerOne("key.isekaicombat.skill", cfg.skill);
        registerOne("key.isekaicombat.dash", cfg.dash);
        registerOne("key.isekaicombat.roll", cfg.roll);
        registerOne("key.isekaicombat.v1_menu", cfg.v1Menu);
    }

    private static void registerOne(String translationKey, InputBinding b) {
        InputConstants.Type type = (b.kind == BindKind.MOUSE_BUTTON)
                ? InputConstants.Type.MOUSE
                : InputConstants.Type.KEYSYM;
        int code = (b.kind == BindKind.KEY || b.kind == BindKind.MOUSE_BUTTON)
                ? b.code
                : InputConstants.UNKNOWN.getValue();
        KeyBindingHelper.registerKeyBinding(new KeyMapping(translationKey, type, code, "key.categories.isekaicombat"));
    }

    public InputBinding getBinding(Action action) {
        return switch (action) {
            case SPEED_UP -> config.speedUp;
            case SPEED_DOWN -> config.speedDown;
            case POWER_UP -> config.powerUp;
            case POWER_DOWN -> config.powerDown;
            case DRAW_SHEATHE -> config.drawSheathe;
            case FAST_THRUST -> config.fastThrust;
            case SKILL -> config.skill;
            case DASH -> config.dash;
            case ROLL -> config.roll;
            case V1_MENU -> config.v1Menu;
        };
    }

    public void setBinding(Action action, InputBinding binding) {
        if (binding == null) {
            return;
        }
        switch (action) {
            case SPEED_UP -> config.speedUp = binding;
            case SPEED_DOWN -> config.speedDown = binding;
            case POWER_UP -> config.powerUp = binding;
            case POWER_DOWN -> config.powerDown = binding;
            case DRAW_SHEATHE -> config.drawSheathe = binding;
            case FAST_THRUST -> config.fastThrust = binding;
            case SKILL -> config.skill = binding;
            case DASH -> config.dash = binding;
            case ROLL -> config.roll = binding;
            case V1_MENU -> config.v1Menu = binding;
        }
        save();
    }

    public void resetDefaults() {
        config.resetDefaults();
        save();
    }

    public void save() {
        config.save(configFile);
    }

    public CombatClientConfig config() {
        return config;
    }

    public Action matchWheel(double yOffset) {
        if (yOffset > 0.0) {
            return findByKind(BindKind.WHEEL_UP);
        }
        if (yOffset < 0.0) {
            return findByKind(BindKind.WHEEL_DOWN);
        }
        return null;
    }

    public Action matchMouseButton(int glfwButton) {
        for (Action a : Action.values()) {
            InputBinding b = getBinding(a);
            if (b.kind == BindKind.MOUSE_BUTTON && b.code == glfwButton) {
                return a;
            }
        }
        return null;
    }

    public boolean pollKeyPressedEdge(Action action, long windowHandle) {
        InputBinding b = getBinding(action);
        if (b.kind != BindKind.KEY || b.code < 0) {
            prevKeyboardDown.put(action, Boolean.FALSE);
            return false;
        }
        boolean down = InputConstants.isKeyDown(windowHandle, b.code);
        boolean was = Boolean.TRUE.equals(prevKeyboardDown.get(action));
        prevKeyboardDown.put(action, down);
        return down && !was;
    }

    public boolean isKeyHeld(Action action, long windowHandle) {
        InputBinding b = getBinding(action);
        return b.kind == BindKind.KEY && b.code >= 0 && InputConstants.isKeyDown(windowHandle, b.code);
    }

    private Action findByKind(BindKind kind) {
        for (Action a : Action.values()) {
            if (getBinding(a).kind == kind) {
                return a;
            }
        }
        return null;
    }
}
