package com.isekai.combat.shared.rules;

import java.util.EnumMap;
import java.util.Map;

/**
 * 04번 스탯·자원·피해 공식(순수 계산). 서버가 이 값으로 실제 처리하고, 클라이언트는 받은 값만 표시한다(04번 13장).
 */
public final class CombatRules {
    private CombatRules() {}

    public enum Stat {
        STR("힘"), AGI("민첩"), VIT("체력"), DEX("손재주"), DEF("방어도"), INSIGHT("통찰");
        public final String korean;
        Stat(String k) { this.korean = k; }
    }

    public enum JobClass {
        NONE("무직"), APPRENTICE_SWORDSMAN("견습검사");
        public final String korean;
        JobClass(String k) { this.korean = k; }
    }

    /** 계산에 필요한 입력 묶음 */
    public record Context(Map<Stat, Integer> base, JobClass job, boolean holdingSword, int swordMasteryLevel,
                          int food, double thirst, double fatigue) {}

    /** 04번 9.2: 견습검사 스탯 보정 */
    public static int classBonus(JobClass job, Stat s) {
        if (job != JobClass.APPRENTICE_SWORDSMAN) return 0;
        return switch (s) {
            case STR -> 3;
            case VIT -> 2;
            case DEF -> 2;
            default -> 0;
        };
    }

    public static final class Derived {
        public final Map<Stat, Double> effective = new EnumMap<>(Stat.class);
        public double control, controlRaw;
        public double maxHp, maxDef, maxStamina, staggerLimit;
        public int speedCap, powerCap;
        public double moveAgiBonus, actionAgiBonus;
        public double revealDelayTicks;
        public int insightTier;
        public boolean hungry, thirsty, tired;
        public double masteryControl;
    }

    public static Derived derive(Context c) {
        Tuning t = Tuning.get();
        Derived d = new Derived();
        d.hungry = c.food() <= 6;
        d.thirsty = c.thirst() <= 20;
        d.tired = c.fatigue() >= 80;
        for (Stat s : Stat.values()) {
            double v = c.base().getOrDefault(s, 10) + classBonus(c.job(), s);
            if (d.hungry && (s == Stat.STR || s == Stat.AGI)) v *= 0.8;
            if (d.tired && (s == Stat.DEX || s == Stat.AGI)) v *= 0.85;
            d.effective.put(s, v);
        }
        double str = d.effective.get(Stat.STR), agi = d.effective.get(Stat.AGI), vit = d.effective.get(Stat.VIT);
        double dex = d.effective.get(Stat.DEX), def = d.effective.get(Stat.DEF), ins = d.effective.get(Stat.INSIGHT);
        d.masteryControl = 0;
        if (c.job() == JobClass.APPRENTICE_SWORDSMAN && c.holdingSword() && c.swordMasteryLevel() > 0) {
            d.masteryControl = t.swordMasteryControl[Math.min(4, c.swordMasteryLevel() - 1)];
        }
        d.controlRaw = 0.70 * dex + 0.15 * str + 0.15 * agi + d.masteryControl - (d.tired ? 3 : 0);
        d.control = round1(d.controlRaw);
        d.maxHp = Math.max(20, 20 + Math.min(20, (vit - 10) * 0.4));
        d.maxDef = Math.max(20, 50 + (def - 10) * 10) + (c.job() == JobClass.APPRENTICE_SWORDSMAN ? 10 : 0);
        d.maxStamina = clamp(100 + (vit - 10) * 4, 60, 300);
        d.staggerLimit = 100 + (str - 10) * 2 + (vit - 10);
        d.speedCap = gearCap(agi);
        d.powerCap = gearCap(str);
        d.moveAgiBonus = 1 + Math.min(0.35, (agi - 10) * 0.008);
        d.actionAgiBonus = 1 + Math.min(0.25, (agi - 10) * 0.005);
        d.revealDelayTicks = Math.max(0, t.telegraphRevealBase - (agi - 10) * t.telegraphRevealPerAgi);
        d.insightTier = insightTier(ins);
        return d;
    }

    public static int gearCap(double stat) {
        int[] th = Tuning.get().gearCapThresholds;
        if (stat >= th[2]) return 3;
        if (stat >= th[1]) return 2;
        if (stat >= th[0]) return 1;
        return 0;
    }

    public static int insightTier(double ins) {
        int[] th = Tuning.get().insightTiers;
        int tier = 0;
        for (int v : th) if (ins >= v) tier++;
        return tier;
    }

    public static double round1(double v) {
        return Math.round(v * 10.0 + 1e-6) / 10.0;
    }

    public static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------- 02번 5장 휘기·흔들림 ----------
    public static int curveWindowTicks(double control) {
        double w = 2 + (control - 10) / 8.0;
        return (int) Math.floor(clamp(w, 2, 4));
    }

    public static double curveMaxDeg(double control) {
        return clamp(10 + (control - 10) * 1.5, 10, 45);
    }

    public static double wobbleDeg(double str, double agi, double control) {
        return clamp((Math.max(str, agi) - control - 4) * 1.5, 0, 28);
    }

    /** 공격 ID를 씨앗으로 한 흔들림 방향(서버·클라이언트 같은 값) → {yaw, pitch} */
    public static double[] wobbleVector(long attackId, double wobbleDeg) {
        if (wobbleDeg <= 0) return new double[]{0, 0};
        long x = attackId * 0x9E3779B97F4A7C15L;
        x ^= (x >>> 31);
        x *= 0xBF58476D1CE4E5B9L;
        x ^= (x >>> 27);
        double ang = ((x >>> 11) & 0xFFFFFF) / (double) 0x1000000 * Math.PI * 2;
        return new double[]{Math.cos(ang) * wobbleDeg, Math.sin(ang) * wobbleDeg};
    }

    // ---------- 04번 5장 피해 ----------
    public static double strMult(double str) { return 1 + (str - 10) * 0.03; }
    public static double agiMult(double agi) { return 1 + (agi - 10) * 0.01; }
    public static double weakMult(double dex) { return 1.2 + Math.min(0.2, (dex - 10) * 0.01); }

    /** 04번 5.1 공격 피해(곱) */
    public static double damage(double base, double motionMult, double zoneMult, double gearMult, double str, double agi,
                                double crossMult, double weakMult, double flashMult, double profMult) {
        return base * motionMult * zoneMult * gearMult * strMult(str) * agiMult(agi) * crossMult * weakMult * flashMult * profMult;
    }

    public static double proficiencyBonus(int stage) {
        return Math.max(0, stage - 1) * Tuning.get().proficiencyStep;
    }

    public static int proficiencyStage(double score) {
        int[] th = Tuning.get().proficiencyThresholds;
        int st = 1;
        for (int i = 0; i < th.length; i++) if (score >= th[i]) st = i + 1;
        return st;
    }

    public static final String[] PROFICIENCY_NAMES = {"입문", "초보", "익숙", "능숙", "숙련", "달인", "극의"};

    /** 04번 5.2 방어도 → 체력 차감. 반환 {새 방어도, 새 체력} */
    public static double[] applyPlayerDamage(double damage, double partCoef, double def, double hp) {
        double deduct = damage * partCoef;
        if (def >= deduct) return new double[]{def - deduct, hp};
        double over = deduct - def;
        return new double[]{0, hp - over / partCoef};
    }

    // ---------- 03번 막기 ----------
    public static double blockReduction(boolean full, double str, boolean baseZone) {
        Tuning t = Tuning.get();
        double r = full ? Math.min(t.fullReduceMax, t.fullReduceBase + (str - 10) * t.fullReducePerStr)
                : Math.min(t.oneHandReduceMax, t.oneHandReduceBase + (str - 10) * t.oneHandReducePerStr);
        if (baseZone) r += t.baseZoneBlockBonus;
        return clamp(r, 0, 0.99);
    }

    public static double blockStaminaCost(boolean full, double raw, double str) {
        Tuning t = Tuning.get();
        double disc = 1 - Math.min(t.blockCostDiscountMax, Math.max(0, (str - 10) * t.blockCostDiscountPerStr));
        return raw * (full ? t.fullCostMult : 1.0) * disc;
    }

    public static double blockPower(double str, int powerGear, boolean full) {
        return (10 + str) * Tuning.get().powerGearMult[powerGear] * (full ? 1.5 : 1.0);
    }

    public static double armBlockReduction(double str, boolean blade) {
        Tuning t = Tuning.get();
        double r = Math.min(t.armBlockMax, t.armBlockBase + (str - 10) * t.armBlockPerStr);
        return blade ? r * 0.5 : r;
    }

    // ---------- 03번 4장 패링 ----------
    public static double parryPower(double motionMult, int powerGear, double str, double contactCoef) {
        return motionMult * Tuning.get().powerGearMult[powerGear] * strMult(str) * contactCoef;
    }

    /** STR 10, 베기 1타, 칼날 중간 기준으로 Q를 넘는 가장 낮은 힘 기어(표시용). 없으면 -1 */
    public static int requiredGear(double q) {
        double[] g = Tuning.get().powerGearMult;
        for (int i = 0; i < g.length; i++) if (g[i] >= q * 0.9) return i;
        return -1;
    }

    // ---------- 04번 6장 쓰러짐 ----------
    public static int groggyTicks(double vit) { return (int) Math.round(20 - Math.min(10, (vit - 10) * 0.25)); }
    public static int getupTicks(double agi) { return (int) Math.round(14 - Math.min(6, (agi - 10) * 0.15)); }
    public static int postureTicks(double control) { return (int) Math.round(6 - Math.min(4, (control - 10) * 0.1)); }

    // ---------- 04번 7장 기어 ----------
    public static double upkeepDiscount(double stat) { return 1 - Math.min(0.5, (stat - 10) * 0.015); }
    public static double drawTicks(double agi) { return 10 * (1 - Math.min(0.4, (agi - 10) * 0.01)); }
    public static double staminaRegen(double vit) { return 18 + (vit - 10) * 0.3; }
    public static double staggerDecay(double vit) { return 15 + (vit - 10) * 0.5; }

    // ---------- 04번 9장 레벨 ----------
    public static int xpToNext(int level) { return level * (100 + 15 * level); }

    /** 03번 5장 스킬 레벨업 비용: 1(배우기)·2·3단계 1포인트, 4·5단계 2포인트 */
    public static int skillLevelCost(int targetLevel) { return targetLevel >= 4 ? 2 : 1; }

    public static int chogosokWindowTicks(double control) {
        double w = 10 + Math.min(10, (control - 16) * 0.5);
        return (int) Math.round(Math.max(Tuning.get().chogosokMinWindow, w));
    }

    public static double forwardThrustAimDeg(double control) {
        return Math.min(20, 5 + control * 0.3);
    }
}
