package com.isekai.combat.fabric;

import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;

/** 07번 9장 효과음 24개를 정식 등록(assets/isekaicombat/sounds.json 의 이름과 같음) */
public final class ModSounds {

    static final String[] NAMES = {
            "cross_counter", "dash_push_off", "flesh_cut", "golem_armor_break", "golem_armor_scrape", "golem_collapse",
            "golem_footstep", "golem_joint_creak", "golem_molten_boil", "golem_roar", "ground_shockwave", "guard_block",
            "guard_break", "parry_glance", "parry_normal", "parry_strong", "roll_cloth", "swing_heavy", "swing_light",
            "sword_draw", "ui_click", "ui_skill_learn", "ui_stat_invest", "ui_tab"
    };

    private static final Map<String, SoundEvent> BY_ID = new HashMap<>();

    private ModSounds() {}

    static void register() {
        for (String n : NAMES) {
            Identifier id = Identifier.of(IsekaiCombatMod.MOD_ID, n);
            BY_ID.put(id.toString(), Registry.register(Registries.SOUND_EVENT, id, SoundEvent.of(id)));
        }
    }

    /** "isekaicombat:이름" 또는 "minecraft:이름" → 소리. 없으면 null */
    static SoundEvent get(String id) {
        SoundEvent s = BY_ID.get(id);
        if (s != null) return s;
        Identifier key = Identifier.tryParse(id);
        return key == null ? null : Registries.SOUND_EVENT.getOptionalValue(key).orElse(null);
    }
}
