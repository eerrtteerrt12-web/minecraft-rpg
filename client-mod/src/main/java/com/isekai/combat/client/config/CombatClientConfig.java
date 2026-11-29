package com.isekai.combat.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Persisted client configuration (<gameDir>/config/isekaicombat.json) for gear/combat keybinds,
 * wheel/side-button bindings, 3rd-person camera offsets, and blade curve sensitivity.
 */
public final class CombatClientConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public enum BindKind {
        KEY,
        MOUSE_BUTTON,
        WHEEL_UP,
        WHEEL_DOWN
    }

    public static final class InputBinding {
        public BindKind kind;
        public int code;

        public InputBinding() {
            this.kind = BindKind.KEY;
            this.code = -1;
        }

        public InputBinding(BindKind kind, int code) {
            this.kind = Objects.requireNonNull(kind);
            this.code = code;
        }

        public static InputBinding key(int glfwKey) {
            return new InputBinding(BindKind.KEY, glfwKey);
        }

        public static InputBinding mouseButton(int glfwButton) {
            return new InputBinding(BindKind.MOUSE_BUTTON, glfwButton);
        }

        public static InputBinding wheelUp() {
            return new InputBinding(BindKind.WHEEL_UP, 1);
        }

        public static InputBinding wheelDown() {
            return new InputBinding(BindKind.WHEEL_DOWN, -1);
        }

        public String displayName() {
            return switch (kind) {
                case WHEEL_UP -> "WHEEL_UP";
                case WHEEL_DOWN -> "WHEEL_DOWN";
                case MOUSE_BUTTON -> switch (code) {
                    case GLFW.GLFW_MOUSE_BUTTON_LEFT -> "LMB";
                    case GLFW.GLFW_MOUSE_BUTTON_RIGHT -> "RMB";
                    case GLFW.GLFW_MOUSE_BUTTON_MIDDLE -> "MMB";
                    case GLFW.GLFW_MOUSE_BUTTON_4 -> "MB4";
                    case GLFW.GLFW_MOUSE_BUTTON_5 -> "MB5";
                    default -> "MB" + (code + 1);
                };
                case KEY -> keyDisplayName(code);
            };
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof InputBinding that)) return false;
            return code == that.code && kind == that.kind;
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, code);
        }
    }

    public InputBinding speedUp = InputBinding.wheelUp();
    public InputBinding speedDown = InputBinding.wheelDown();
    public InputBinding powerUp = InputBinding.mouseButton(GLFW.GLFW_MOUSE_BUTTON_4);
    public InputBinding powerDown = InputBinding.mouseButton(GLFW.GLFW_MOUSE_BUTTON_5);

    public InputBinding drawSheathe = InputBinding.key(GLFW.GLFW_KEY_R);
    public InputBinding fastThrust = InputBinding.key(GLFW.GLFW_KEY_F);
    public InputBinding skill = InputBinding.key(GLFW.GLFW_KEY_G);
    public InputBinding dash = InputBinding.key(GLFW.GLFW_KEY_V);
    public InputBinding roll = InputBinding.key(GLFW.GLFW_KEY_C);
    public InputBinding v1Menu = InputBinding.key(GLFW.GLFW_KEY_K);

    public boolean thirdPersonInCombat = true;
    public float cameraDistance = 3.4f;
    public float cameraShoulderOffset = 0.42f;
    public float cameraHeightOffset = 0.30f;
    public boolean hideNametagsInCombat = true;
    public float curveSensitivity = 1.0f;

    public void resetDefaults() {
        speedUp = InputBinding.wheelUp();
        speedDown = InputBinding.wheelDown();
        powerUp = InputBinding.mouseButton(GLFW.GLFW_MOUSE_BUTTON_4);
        powerDown = InputBinding.mouseButton(GLFW.GLFW_MOUSE_BUTTON_5);
        drawSheathe = InputBinding.key(GLFW.GLFW_KEY_R);
        fastThrust = InputBinding.key(GLFW.GLFW_KEY_F);
        skill = InputBinding.key(GLFW.GLFW_KEY_G);
        dash = InputBinding.key(GLFW.GLFW_KEY_V);
        roll = InputBinding.key(GLFW.GLFW_KEY_C);
        v1Menu = InputBinding.key(GLFW.GLFW_KEY_K);
        thirdPersonInCombat = true;
        cameraDistance = 3.4f;
        cameraShoulderOffset = 0.42f;
        cameraHeightOffset = 0.30f;
        hideNametagsInCombat = true;
        curveSensitivity = 1.0f;
    }

    public static CombatClientConfig loadOrCreate(Path file) {
        if (file != null && Files.isRegularFile(file)) {
            try {
                String json = Files.readString(file, StandardCharsets.UTF_8);
                CombatClientConfig loaded = GSON.fromJson(json, CombatClientConfig.class);
                if (loaded != null) {
                    loaded.sanitize();
                    return loaded;
                }
            } catch (Exception ignored) {
            }
        }
        CombatClientConfig fresh = new CombatClientConfig();
        if (file != null) {
            fresh.save(file);
        }
        return fresh;
    }

    public void save(Path file) {
        if (file == null) {
            return;
        }
        sanitize();
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    private void sanitize() {
        if (speedUp == null || speedUp.kind == null) speedUp = InputBinding.wheelUp();
        if (speedDown == null || speedDown.kind == null) speedDown = InputBinding.wheelDown();
        if (powerUp == null || powerUp.kind == null) powerUp = InputBinding.mouseButton(GLFW.GLFW_MOUSE_BUTTON_4);
        if (powerDown == null || powerDown.kind == null) powerDown = InputBinding.mouseButton(GLFW.GLFW_MOUSE_BUTTON_5);
        if (drawSheathe == null || drawSheathe.kind == null) drawSheathe = InputBinding.key(GLFW.GLFW_KEY_R);
        if (fastThrust == null || fastThrust.kind == null) fastThrust = InputBinding.key(GLFW.GLFW_KEY_F);
        if (skill == null || skill.kind == null) skill = InputBinding.key(GLFW.GLFW_KEY_G);
        if (dash == null || dash.kind == null) dash = InputBinding.key(GLFW.GLFW_KEY_V);
        if (roll == null || roll.kind == null) roll = InputBinding.key(GLFW.GLFW_KEY_C);
        if (v1Menu == null || v1Menu.kind == null) v1Menu = InputBinding.key(GLFW.GLFW_KEY_K);
        if (!Float.isFinite(cameraDistance)) cameraDistance = 3.4f;
        cameraDistance = Math.max(2.0f, Math.min(5.5f, cameraDistance));
        if (!Float.isFinite(cameraShoulderOffset)) cameraShoulderOffset = 0.42f;
        cameraShoulderOffset = Math.max(-1.0f, Math.min(1.0f, cameraShoulderOffset));
        if (!Float.isFinite(cameraHeightOffset)) cameraHeightOffset = 0.30f;
        cameraHeightOffset = Math.max(-0.5f, Math.min(1.2f, cameraHeightOffset));
        if (!Float.isFinite(curveSensitivity)) curveSensitivity = 1.0f;
        curveSensitivity = Math.max(0.2f, Math.min(3.0f, curveSensitivity));
    }

    private static String keyDisplayName(int code) {
        if (code < 0) return "UNBOUND";
        if (code >= GLFW.GLFW_KEY_A && code <= GLFW.GLFW_KEY_Z) {
            return String.valueOf((char) ('A' + (code - GLFW.GLFW_KEY_A)));
        }
        if (code >= GLFW.GLFW_KEY_0 && code <= GLFW.GLFW_KEY_9) {
            return String.valueOf((char) ('0' + (code - GLFW.GLFW_KEY_0)));
        }
        return switch (code) {
            case GLFW.GLFW_KEY_SPACE -> "SPACE";
            case GLFW.GLFW_KEY_LEFT_SHIFT -> "LSHIFT";
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> "RSHIFT";
            case GLFW.GLFW_KEY_LEFT_CONTROL -> "LCTRL";
            case GLFW.GLFW_KEY_LEFT_ALT -> "LALT";
            case GLFW.GLFW_KEY_TAB -> "TAB";
            case GLFW.GLFW_KEY_UP -> "UP";
            case GLFW.GLFW_KEY_DOWN -> "DOWN";
            case GLFW.GLFW_KEY_LEFT -> "LEFT";
            case GLFW.GLFW_KEY_RIGHT -> "RIGHT";
            default -> "KEY_" + code;
        };
    }
}
