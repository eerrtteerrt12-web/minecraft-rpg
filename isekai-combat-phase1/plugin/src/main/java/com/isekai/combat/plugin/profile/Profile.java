package com.isekai.combat.plugin.profile;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.isekai.combat.shared.rules.CombatRules.JobClass;
import com.isekai.combat.shared.rules.CombatRules.Stat;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 플레이어 성장 데이터(04번). 플레이어 PDC에 JSON으로 저장(필드 추가만 하고 형식은 깨지 않음).
 */
public final class Profile {

    public static final String SWORD_MASTERY = "SWORD_MASTERY";
    public static final String CHOGOSOK = "CHOGOSOK_SLASH";
    public static final String FORWARD_THRUST = "FORWARD_THRUST";
    public static final String TIP_RECOVERY = "TIP_RECOVERY";
    public static final String SWORDSMANSHIP = "SWORDSMANSHIP";
    public static final String[] SKILLS = {SWORD_MASTERY, CHOGOSOK, FORWARD_THRUST, TIP_RECOVERY};
    /** 2026-11-29 결정: 공격 스킬 슬롯 10칸 + 보조 슬롯 4칸 */
    public static final int ATTACK_SLOTS = 10, AUX_SLOTS = 4;

    public int level = 1;
    public int xp = 0;
    public int statPoints = 0;
    public int skillPoints = 0;
    public JobClass job = JobClass.NONE;
    public Map<Stat, Integer> stats = new EnumMap<>(Stat.class);
    public Map<String, Integer> skillLevels = new LinkedHashMap<>();
    public Map<String, Double> proficiency = new LinkedHashMap<>();
    public String[] slots = new String[ATTACK_SLOTS + AUX_SLOTS];
    public int chogosokDefaultForm = 0;
    public boolean starterGranted = false;
    public boolean classSkillPointsGranted = false;
    public boolean investNoAsk = false;
    public double thirst = 100, fatigue = 0;
    public boolean conditionsLocked = false;
    public String[] presets = new String[3];
    public boolean keyCardSeen = false;

    public Profile() {
        for (Stat s : Stat.values()) stats.put(s, 10);
        Arrays.fill(slots, "");
    }

    public int stat(Stat s) { return stats.getOrDefault(s, 10); }
    public int skill(String id) { return skillLevels.getOrDefault(id, 0); }
    public double prof(String id) { return proficiency.getOrDefault(id, 0.0); }

    public void normalize() {
        if (stats == null) stats = new EnumMap<>(Stat.class);
        for (Stat s : Stat.values()) stats.putIfAbsent(s, 10);
        if (skillLevels == null) skillLevels = new LinkedHashMap<>();
        if (proficiency == null) proficiency = new LinkedHashMap<>();
        if (slots == null || slots.length != ATTACK_SLOTS + AUX_SLOTS) {
            String[] n = new String[ATTACK_SLOTS + AUX_SLOTS];
            Arrays.fill(n, "");
            if (slots != null) System.arraycopy(slots, 0, n, 0, Math.min(slots.length, n.length));
            slots = n;
        }
        for (int i = 0; i < slots.length; i++) if (slots[i] == null) slots[i] = "";
        if (presets == null || presets.length != 3) presets = new String[3];
        if (job == null) job = JobClass.NONE;
    }

    /** 03번 5장 기본 배치: 초고속 베기 1, 전진 찌르기 2, 검끝 회수 3 */
    public void placeDefaultSlot(String skill) {
        for (String s : slots) if (skill.equals(s)) return;
        int pref = switch (skill) { case CHOGOSOK -> 0; case FORWARD_THRUST -> 1; case TIP_RECOVERY -> 2; default -> -1; };
        if (pref < 0) return;
        if (slots[pref].isEmpty()) { slots[pref] = skill; return; }
        for (int i = 0; i < ATTACK_SLOTS; i++) if (slots[i].isEmpty()) { slots[i] = skill; return; }
    }

    private static final Gson GSON = new GsonBuilder().create();

    public String toJson() { return GSON.toJson(this); }

    public static Profile fromJson(String json) {
        Profile p = json == null ? new Profile() : GSON.fromJson(json, Profile.class);
        if (p == null) p = new Profile();
        p.normalize();
        return p;
    }

    public static Profile load(Plugin plugin, Player player) {
        String raw = player.getPersistentDataContainer().get(new NamespacedKey(plugin, "profile"), PersistentDataType.STRING);
        Profile p = fromJson(raw);
        return p;
    }

    public void save(Plugin plugin, Player player) {
        player.getPersistentDataContainer().set(new NamespacedKey(plugin, "profile"), PersistentDataType.STRING, toJson());
    }
}
