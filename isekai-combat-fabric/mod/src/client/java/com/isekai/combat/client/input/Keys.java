package com.isekai.combat.client.input;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 01번 3장 키 배치. 설정 → 조작 → 키 설정의 "이세계 전투" 분류에 모두 나온다(바닐라 화면에서 바꿀 수 있음).
 * 2026-11-29 결정: 공격 스킬 슬롯 10칸(1·2·3·5·6·Q·E·G·V·B) + 보조 슬롯 4칸(기본 키 없음).
 * 바닐라 키와 같은 키를 써도 바닐라 동작이 이기도록 하고(전투 모드 밖 100% 바닐라), 우리 키는 실제 키 입력으로 읽는다.
 */
public final class Keys {
    public static final String CATEGORY = "key.categories.isekaicombat";
    public static final String[] ATTACK_SLOT_LABELS = {"1", "2", "3", "5", "6", "Q", "E", "G", "V", "B"};

    public static KeyBinding lockOn, toggleCombat, thrust, dash, roll, quickPrev, quickNext, quickUse, powerUp, powerDown, status, training;
    public static final KeyBinding[] skill = new KeyBinding[14];
    public static final List<KeyBinding> ALL = new ArrayList<>();

    private Keys() {}

    public static void register() {
        toggleCombat = reg("toggle_combat", GLFW.GLFW_KEY_R);
        thrust = reg("thrust", GLFW.GLFW_KEY_F);
        dash = reg("dash", GLFW.GLFW_KEY_LEFT_SHIFT);
        roll = reg("roll", GLFW.GLFW_KEY_C);
        int[] attackKeys = {GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_2, GLFW.GLFW_KEY_3, GLFW.GLFW_KEY_5, GLFW.GLFW_KEY_6,
                GLFW.GLFW_KEY_Q, GLFW.GLFW_KEY_E, GLFW.GLFW_KEY_G, GLFW.GLFW_KEY_V, GLFW.GLFW_KEY_B};
        for (int i = 0; i < 10; i++) skill[i] = reg("skill_" + (i + 1), attackKeys[i]);
        for (int i = 0; i < 4; i++) skill[10 + i] = reg("aux_" + (i + 1), InputUtil.UNKNOWN_KEY.getCode());
        quickPrev = reg("quick_prev", GLFW.GLFW_KEY_LEFT);
        quickNext = reg("quick_next", GLFW.GLFW_KEY_RIGHT);
        quickUse = reg("quick_use", GLFW.GLFW_KEY_4);
        powerUp = reg("power_gear_up", GLFW.GLFW_KEY_X);
        powerDown = reg("power_gear_down", GLFW.GLFW_KEY_Z);
        status = reg("status_screen", GLFW.GLFW_KEY_K);
        training = reg("training_ground", GLFW.GLFW_KEY_J);
        // 피드백 3: 락온(소울라이크) = 휠 클릭. 전투 모드 안에서만(밖에서는 바닐라 블록 고르기)
        lockOn = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.isekaicombat.lock_on", InputUtil.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_MIDDLE, CATEGORY));
        ALL.add(lockOn);
    }

    private static KeyBinding reg(String id, int code) {
        KeyBinding kb = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.isekaicombat." + id, InputUtil.Type.KEYSYM, code, CATEGORY));
        ALL.add(kb);
        return kb;
    }

    public static boolean isOurs(KeyBinding kb) { return ALL.contains(kb); }

    /** 키 이름을 한국어로(01번 9장: WHEEL_UP, MB4 같은 영어 표기 금지) */
    public static String label(KeyBinding kb) {
        InputUtil.Key k = KeyBindingHelper.getBoundKeyOf(kb);
        if (k.equals(InputUtil.UNKNOWN_KEY)) return "없음";
        if (k.getCategory() == InputUtil.Type.MOUSE) {
            return switch (k.getCode()) {
                case 0 -> "좌클릭";
                case 1 -> "우클릭";
                case 2 -> "휠 클릭";
                case 3 -> "마우스 옆버튼 1";
                case 4 -> "마우스 옆버튼 2";
                default -> "마우스 버튼 " + (k.getCode() + 1);
            };
        }
        return switch (k.getCode()) {
            case GLFW.GLFW_KEY_LEFT_SHIFT -> "왼쪽 Shift";
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> "오른쪽 Shift";
            case GLFW.GLFW_KEY_LEFT_CONTROL -> "왼쪽 Ctrl";
            case GLFW.GLFW_KEY_SPACE -> "스페이스";
            case GLFW.GLFW_KEY_LEFT -> "←";
            case GLFW.GLFW_KEY_RIGHT -> "→";
            case GLFW.GLFW_KEY_UP -> "↑";
            case GLFW.GLFW_KEY_DOWN -> "↓";
            case GLFW.GLFW_KEY_TAB -> "Tab";
            default -> {
                String n = GLFW.glfwGetKeyName(k.getCode(), 0);
                yield n == null ? k.getLocalizedText().getString() : n.toUpperCase();
            }
        };
    }
}
