package com.isekai.rpg.combat;

import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.defense.HitLocation;
import org.bukkit.event.entity.EntityDamageEvent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

public final class HitLocationAndCombatTest {

    private HitLocationAndCombatTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3.HitLocation.exactThresholdsAndNonFinite", HitLocationAndCombatTest::testHitLocationThresholds);
        register(list, "M3.HitLocation.environmentalCauses", HitLocationAndCombatTest::testEnvironmentalCauses);
        register(list, "M3.Combat.knockbackScalingByArmorAndStats", HitLocationAndCombatTest::testKnockbackScaling);
        register(list, "M3.Combat.environmentalDamageRoutesToDefenseAndHp", HitLocationAndCombatTest::testEnvironmentalDamageRouting);
        register(list, "M3.Combat.processHitStrHungerAndOverflow", HitLocationAndCombatTest::testProcessCombatHitScalingAndOverflow);
        register(list, "M3.Combat.processHitDoubleMaxValueDoesNotOverflowToInfinity", HitLocationAndCombatTest::testProcessCombatHitDoubleMaxValue);
        register(list, "M3.Combat.hookStandaloneNullSafety", HitLocationAndCombatTest::testHookStandaloneNullSafety);
        return list;
    }

    private static void testHitLocationThresholds() {
        assertEquals(HitLocation.HEAD, HitLocationResolver.fromRatio(1.0), "1.0 -> HEAD");
        assertEquals(HitLocation.HEAD, HitLocationResolver.fromRatio(0.78), "0.78 -> HEAD");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromRatio(0.779), "0.779 -> TORSO");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromRatio(0.55), "0.55 -> TORSO");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromRatio(0.42), "0.42 -> TORSO");
        assertEquals(HitLocation.LIMBS, HitLocationResolver.fromRatio(0.419), "0.419 -> LIMBS");
        assertEquals(HitLocation.LIMBS, HitLocationResolver.fromRatio(0.0), "0.0 -> LIMBS");
        assertEquals(HitLocation.LIMBS, HitLocationResolver.fromRatio(-0.2), "-0.2 -> LIMBS");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromRatio(Double.NaN), "NaN -> TORSO");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromRatio(Double.POSITIVE_INFINITY), "+Inf -> TORSO");
    }

    private static void testEnvironmentalCauses() {
        assertEquals(HitLocation.LIMBS, HitLocationResolver.fromCause("FALL"), "FALL -> LIMBS");
        assertEquals(HitLocation.HEAD, HitLocationResolver.fromCause("FALLING_BLOCK"), "FALLING_BLOCK -> HEAD");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromCause("FIRE"), "FIRE -> TORSO");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromCause("LAVA"), "LAVA -> TORSO");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromCause("POISON"), "POISON -> TORSO");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromCause(null), "null -> TORSO");
        assertEquals(HitLocation.LIMBS, HitLocationResolver.fromDamageCause(EntityDamageEvent.DamageCause.FALL), "DamageCause.FALL");
        assertEquals(HitLocation.HEAD, HitLocationResolver.fromDamageCause(EntityDamageEvent.DamageCause.FALLING_BLOCK), "DamageCause.FALLING_BLOCK");
        assertEquals(HitLocation.TORSO, HitLocationResolver.fromDamageCause(EntityDamageEvent.DamageCause.LAVA), "DamageCause.LAVA");
    }

    private static void testKnockbackScaling() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_kb_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatResolverService combat = (CombatResolverService) rt.combatService();
            assertEquals(0.0, combat.computeKnockbackMagnitude(0.0, ArmorGrade.HEAVY), 1e-12, "0 weight -> 0 kb");
            assertEquals(0.0, combat.computeKnockbackMagnitude(-5.0, ArmorGrade.NONE_SHIRT), 1e-12, "negative -> 0 kb");
            assertEquals(0.0, combat.computeKnockbackMagnitude(Double.NaN, ArmorGrade.LIGHT), 1e-12, "NaN -> 0 kb");

            double kbShirt = combat.computeKnockbackMagnitude(10.0, ArmorGrade.NONE_SHIRT);
            double kbLight = combat.computeKnockbackMagnitude(10.0, ArmorGrade.LIGHT);
            double kbMedium = combat.computeKnockbackMagnitude(10.0, ArmorGrade.MEDIUM);
            double kbHeavy = combat.computeKnockbackMagnitude(10.0, ArmorGrade.HEAVY);

            assertTrue(Double.isFinite(kbShirt) && kbShirt > kbLight, "NONE_SHIRT > LIGHT");
            assertTrue(kbLight > kbMedium, "LIGHT > MEDIUM");
            assertTrue(kbMedium > kbHeavy && kbHeavy > 0.0, "MEDIUM > HEAVY > 0");

            double kbHead = combat.computeKnockbackMagnitude(10.0, ArmorGrade.LIGHT, 25, 10, 0.0, HitLocation.HEAD);
            double kbLimbs = combat.computeKnockbackMagnitude(10.0, ArmorGrade.LIGHT, 10, 25, 0.0, HitLocation.LIMBS);
            double kbFatigued = combat.computeKnockbackMagnitude(10.0, ArmorGrade.LIGHT, 10, 10, 90.0, HitLocation.TORSO);
            double kbRested = combat.computeKnockbackMagnitude(10.0, ArmorGrade.LIGHT, 10, 10, 0.0, HitLocation.TORSO);
            assertTrue(kbHead > kbLimbs, "High STR HEAD > Low STR High AGI LIMBS");
            assertTrue(kbFatigued > kbRested, "Fatigued victim receives more knockback");
        }
    }

    private static void testEnvironmentalDamageRouting() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_env_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatResolverService combat = (CombatResolverService) rt.combatService();
            UUID pFall = UUID.randomUUID();
            UUID pLava = UUID.randomUUID();
            UUID pBlock = UUID.randomUUID();

            DefenseHitResult rFall = combat.resolveEnvironmentalDamage(pFall, 10.0, "FALL", ArmorGrade.NONE_SHIRT);
            DefenseHitResult rLava = combat.resolveEnvironmentalDamage(pLava, 10.0, "LAVA", ArmorGrade.NONE_SHIRT);
            DefenseHitResult rBlock = combat.resolveEnvironmentalDamage(pBlock, 10.0, "FALLING_BLOCK", ArmorGrade.NONE_SHIRT);

            double drainFall = rFall.maxDefense() - rFall.remainingDefense();
            double drainLava = rLava.maxDefense() - rLava.remainingDefense();
            double drainBlock = rBlock.maxDefense() - rBlock.remainingDefense();
            assertTrue(drainBlock > drainLava && drainLava > drainFall, "FALLING_BLOCK > LAVA > FALL drain");

            UUID pSquish = UUID.randomUUID();
            rt.profileService().createOrLoad(pSquish);
            double hp0 = rt.profileService().getHp(pSquish);
            DefenseHitResult lethalFall = combat.resolveEnvironmentalDamage(pSquish, 100.0, "FALL", ArmorGrade.NONE_SHIRT);
            assertTrue(lethalFall.defenseExhausted() && lethalFall.overflowHpDamage() > 0.0, "Overflow triggered");
            assertTrue(rt.profileService().getHp(pSquish) < hp0, "Overflow damaged human HP");
        }
    }

    private static void testProcessCombatHitScalingAndOverflow() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_cmb_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatResolverService combat = (CombatResolverService) rt.combatService();
            UUID attBase = UUID.randomUUID();
            UUID attStrong = UUID.randomUUID();
            UUID targetA = UUID.randomUUID();
            UUID targetB = UUID.randomUUID();

            rt.profileService().createOrLoad(attBase);
            rt.profileService().createOrLoad(attStrong);
            rt.profileService().grantStatPoints(attStrong, 20);
            rt.profileService().allocateStat(attStrong, "STR", 20);

            DefenseHitResult rBase = combat.processCombatHit(attBase, targetA, 10.0, 0.55, ArmorGrade.NONE_SHIRT);
            DefenseHitResult rStrong = combat.processCombatHit(attStrong, targetB, 10.0, 0.55, ArmorGrade.NONE_SHIRT);

            double drainBase = rBase.maxDefense() - rBase.remainingDefense();
            double drainStrong = rStrong.maxDefense() - rStrong.remainingDefense();
            assertTrue(drainStrong > drainBase, "Higher STR deals more defense pressure");
            assertEquals(16.0, drainStrong, 1e-6, "STR=30 -> 1.6x of 10.0 = 16.0");

            // Hunger <= 6 penalty (-20%)
            rt.profileService().applyExertion(attStrong, 16.0);
            UUID targetC = UUID.randomUUID();
            DefenseHitResult rHungry = combat.processCombatHit(attStrong, targetC, 10.0, 0.55, ArmorGrade.NONE_SHIRT);
            double drainHungry = rHungry.maxDefense() - rHungry.remainingDefense();
            assertEquals(12.8, drainHungry, 1e-6, "Hunger <= 6 applies -20% (16.0 * 0.8 = 12.8)");

            // Overflow & combat cooldown
            double hp0 = rt.profileService().getHp(targetA);
            DefenseHitResult rKill = combat.processCombatHit(attBase, targetA, 200.0, 0.9, ArmorGrade.NONE_SHIRT);
            assertTrue(rKill.defenseExhausted() && rKill.overflowHpDamage() > 0.0, "Head hit exhausted defense");
            assertTrue(rt.profileService().getHp(targetA) < hp0, "Target human HP decreased");
            assertTrue(rt.profileService().createOrLoad(attBase).getCombatCooldownSeconds() > 0.0, "Attacker entered combat cooldown");
        }
    }

    private static void testProcessCombatHitDoubleMaxValue() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_cmb_max_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatResolverService combat = (CombatResolverService) rt.combatService();
            UUID attacker = UUID.randomUUID();
            UUID target = UUID.randomUUID();
            rt.profileService().createOrLoad(attacker);
            rt.profileService().grantStatPoints(attacker, 10);
            rt.profileService().allocateStat(attacker, "STR", 10); // STR = 20 (1.30x multiplier)

            DefenseHitResult result = combat.processCombatHit(
                    attacker, target, Double.MAX_VALUE, 0.5, ArmorGrade.NONE_SHIRT);
            assertTrue(result != null, "result returned without IAE");
            assertTrue(Double.isFinite(result.absorbedByDefense()), "absorbedByDefense finite");
            assertTrue(Double.isFinite(result.overflowHpDamage()) && result.overflowHpDamage() > 0.0, "overflowHpDamage finite and positive");
            assertTrue(result.defenseExhausted(), "defense exhausted");

            double extremeKb = combat.computeKnockbackMagnitude(
                    Double.MAX_VALUE, ArmorGrade.NONE_SHIRT, 1000, 10, 90.0, HitLocation.HEAD);
            assertTrue(Double.isFinite(extremeKb) && extremeKb > 0.0, "extreme knockback finite and positive");
        }
    }

    private static void testHookStandaloneNullSafety() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_hook_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            assertTrue(rt.combatHook() != null, "combatHook registered");
            assertEquals(HitLocation.TORSO, rt.combatHook().resolveHitLocation(null, null), "null event fallback -> TORSO");
            assertEquals(0.0, rt.combatHook().applyCombatWeightAndKnockback(null, null, HitLocation.HEAD), 1e-12, "null event kb -> 0.0");
        }
    }
}
