package com.isekai.rpg;

import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.DefaultUnifiedDefenseService;
import com.isekai.rpg.defense.DefenseHitRequest;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.defense.HitLocation;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

public final class UnifiedDefenseServiceTest {

    private UnifiedDefenseServiceTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "UnifiedDefense.specExamplesABC", UnifiedDefenseServiceTest::testSpecExamplesABC);
        register(list, "UnifiedDefense.twoArgAndThreeArgBitExactParity", UnifiedDefenseServiceTest::testBitExactParity);
        register(list, "UnifiedDefense.nonFiniteAndNonPositiveGuards", UnifiedDefenseServiceTest::testGuardsAndTinyPool);
        register(list, "UnifiedDefense.zeroDamageConservationDriftAndExhaustionInvariant", UnifiedDefenseServiceTest::testConservationAndInvariant);
        register(list, "UnifiedDefense.restoreDefenseClamping", UnifiedDefenseServiceTest::testRestoreClamping);
        register(list, "UnifiedDefense.nonCombatNaturalRecoveryFormula", UnifiedDefenseServiceTest::testNaturalRecovery);
        return list;
    }

    private static void testSpecExamplesABC() throws Exception {
        Path dir = createTempDir("isekai_def_1_");
        ProfileService profiles = new ProfileService(dir);
        DefaultUnifiedDefenseService def = new DefaultUnifiedDefenseService(profiles);

        // Setup currentDefense=100.0 by granting DEF +5 => maxDefense=100.0
        UUID pA = UUID.randomUUID();
        profiles.grantStatPoints(pA, 5);
        profiles.allocateStat(pA, "DEF", 5);
        def.restoreDefense(pA, 100.0);
        DefenseHitResult rA = def.applyHit(new DefenseHitRequest(pA, 40.0, HitLocation.TORSO, "exA"), ArmorGrade.NONE_SHIRT);
        assertEquals(40.0, rA.absorbedByDefense(), 1e-9, "Case A absorbed");
        assertEquals(0.0, rA.overflowHpDamage(), 1e-9, "Case A overflow");
        assertEquals(60.0, rA.remainingDefense(), 1e-9, "Case A remaining");
        assertFalse(rA.defenseExhausted(), "Case A not exhausted");

        UUID pB = UUID.randomUUID();
        profiles.grantStatPoints(pB, 5);
        profiles.allocateStat(pB, "DEF", 5);
        def.restoreDefense(pB, 100.0);
        DefenseHitResult rB = def.applyHit(new DefenseHitRequest(pB, 40.0, HitLocation.TORSO, "exB"), ArmorGrade.HEAVY);
        assertEquals(40.0, rB.absorbedByDefense(), 1e-9, "Case B absorbed");
        assertEquals(0.0, rB.overflowHpDamage(), 1e-9, "Case B overflow");
        assertEquals(83.33, rB.remainingDefense(), 1e-9, "Case B remaining");
        assertFalse(rB.defenseExhausted(), "Case B not exhausted");

        UUID pC = UUID.randomUUID();
        profiles.createOrLoad(pC).setCurrentDefense(10.0);
        DefenseHitResult rC = def.applyHit(new DefenseHitRequest(pC, 40.0, HitLocation.HEAD, "exC"), ArmorGrade.NONE_SHIRT);
        assertEquals(6.67, rC.absorbedByDefense(), 1e-9, "Case C absorbed");
        assertEquals(33.33, rC.overflowHpDamage(), 1e-9, "Case C overflow");
        assertEquals(0.0, rC.remainingDefense(), 1e-9, "Case C remaining");
        assertTrue(rC.defenseExhausted(), "Case C exhausted");
    }

    private static void testBitExactParity() {
        DefaultUnifiedDefenseService svc2 = new DefaultUnifiedDefenseService();
        DefaultUnifiedDefenseService svc3 = new DefaultUnifiedDefenseService();
        double[] damages = {0.0, 0.5, 7.77, 15.0, 40.0, 99.99, 500.0};

        for (HitLocation loc : HitLocation.values()) {
            for (ArmorGrade grade : ArmorGrade.values()) {
                for (double dmg : damages) {
                    UUID u2 = UUID.randomUUID();
                    UUID u3 = UUID.randomUUID();
                    DefenseHitResult r2 = svc2.applyHit(new DefenseHitRequest(u2, dmg, loc, "p"), grade);
                    DefenseHitResult r3 = svc3.applyHit(new DefenseHitRequest(u3, dmg, loc, "p"), grade, 1.0);
                    assertBitExact(r3.absorbedByDefense(), r2.absorbedByDefense(), "absorbed parity");
                    assertBitExact(r3.overflowHpDamage(), r2.overflowHpDamage(), "overflow parity");
                    assertBitExact(r3.remainingDefense(), r2.remainingDefense(), "remaining parity");
                    assertEquals(r3.defenseExhausted(), r2.defenseExhausted(), "exhausted parity");
                }
            }
        }
    }

    private static void testGuardsAndTinyPool() throws Exception {
        Path dir = createTempDir("isekai_def_2_");
        ProfileService profiles = new ProfileService(dir);
        DefaultUnifiedDefenseService def = new DefaultUnifiedDefenseService(profiles);
        UUID id = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class,
                () -> def.applyHit(new DefenseHitRequest(id, Double.NaN, HitLocation.TORSO, "nan"), ArmorGrade.LIGHT),
                "NaN rawDamage rejected");
        assertThrows(IllegalArgumentException.class,
                () -> def.applyHit(new DefenseHitRequest(id, Double.POSITIVE_INFINITY, HitLocation.TORSO, "inf"), ArmorGrade.LIGHT),
                "Infinite rawDamage rejected");
        assertThrows(IllegalArgumentException.class,
                () -> def.applyHit(new DefenseHitRequest(id, 10.0, HitLocation.TORSO, "nanB"), ArmorGrade.LIGHT, Double.NaN),
                "NaN bonusMultiplier rejected");

        // Tiny pool 0 < current <= 0.004 with rawDamage <= 0 must satisfy (remainingDefense == 0.0) == defenseExhausted
        PlayerRpgProfile p = profiles.createOrLoad(id);
        p.setCurrentDefense(0.003);
        DefenseHitResult zeroHit = def.applyHit(new DefenseHitRequest(id, 0.0, HitLocation.TORSO, "zero"), ArmorGrade.NONE_SHIRT);
        assertEquals(0.0, zeroHit.remainingDefense(), 1e-9, "Tiny pool rounds to 0.0");
        assertTrue(zeroHit.defenseExhausted(), "Exhaustion consistent with remainingDefense == 0.0");

        DefenseHitResult negHit = def.applyHit(new DefenseHitRequest(id, -5.0, HitLocation.TORSO, "neg"), ArmorGrade.NONE_SHIRT);
        assertEquals(0.0, negHit.absorbedByDefense(), 1e-9, "Negative rawDamage absorbs 0");
        assertEquals(0.0, negHit.overflowHpDamage(), 1e-9, "Negative rawDamage overflows 0");
    }

    private static void testConservationAndInvariant() {
        DefaultUnifiedDefenseService def = new DefaultUnifiedDefenseService();
        double[] damages = {0.01, 1.33, 13.37, 33.33, 51.25, 87.65, 250.0};
        for (double dmg : damages) {
            for (HitLocation loc : HitLocation.values()) {
                for (ArmorGrade grade : ArmorGrade.values()) {
                    UUID id = UUID.randomUUID();
                    // Pre-drain slightly to test partial crossings
                    def.applyHit(new DefenseHitRequest(id, 38.17, HitLocation.HEAD, "prep"), ArmorGrade.NONE_SHIRT);
                    DefenseHitResult res = def.applyHit(new DefenseHitRequest(id, dmg, loc, "inv"), grade);
                    double sum = DefaultUnifiedDefenseService.round2(res.absorbedByDefense() + res.overflowHpDamage());
                    assertEquals(DefaultUnifiedDefenseService.round2(dmg), sum, 1e-9,
                            "Zero damage conservation drift for dmg=" + dmg + ", loc=" + loc + ", grade=" + grade);
                    assertEquals(res.remainingDefense() == 0.0, res.defenseExhausted(),
                            "Exhaustion invariant failed for dmg=" + dmg);
                }
            }
        }
    }

    private static void testRestoreClamping() {
        DefaultUnifiedDefenseService def = new DefaultUnifiedDefenseService();
        UUID id = UUID.randomUUID();
        def.applyHit(new DefenseHitRequest(id, 20.0, HitLocation.TORSO, "hit"), ArmorGrade.NONE_SHIRT);
        double mid = def.getDefense(id);
        def.restoreDefense(id, -10.0);
        assertEquals(mid, def.getDefense(id), 1e-9, "Negative restore does not reduce defense");
        def.restoreDefense(id, 99999.0);
        assertEquals(def.getMaxDefense(id), def.getDefense(id), 1e-9, "Over-max restore clamped to maxDefense");
        assertThrows(IllegalArgumentException.class, () -> def.restoreDefense(id, Double.NaN), "NaN restore rejected");
    }

    private static void testNaturalRecovery() throws Exception {
        Path dir = createTempDir("isekai_def_3_");
        ProfileService profiles = new ProfileService(dir);
        DefaultUnifiedDefenseService def = new DefaultUnifiedDefenseService(profiles);
        UUID id = UUID.randomUUID();
        PlayerRpgProfile p = profiles.createOrLoad(id);

        def.applyHit(new DefenseHitRequest(id, 20.0, HitLocation.TORSO, "hit"), ArmorGrade.NONE_SHIRT);
        double afterHit = def.getDefense(id);
        assertEquals(DefaultUnifiedDefenseService.COMBAT_COOLDOWN_SECONDS, p.getCombatCooldownSeconds(), 1e-9, "Combat cooldown set");

        // During cooldown: no regen
        def.tickNaturalRecovery(id, 5.0, false);
        assertEquals(afterHit, def.getDefense(id), 1e-9, "No regen while combat cooldown active");

        // Clear cooldown & verify regen rate: maxDef(50) * (0.02 + 10*0.0005) = 50 * 0.025 = 1.25 / s
        def.tickNaturalRecovery(id, 5.0, false);
        assertEquals(0.0, p.getCombatCooldownSeconds(), 1e-9, "Cooldown expired");
        def.tickNaturalRecovery(id, 1.0, false);
        assertEquals(afterHit + 1.25, def.getDefense(id), 1e-6, "Natural recovery 1s formula");

        // Hunger <= 6 blocks recovery
        p.getCondition().setHunger(6.0);
        double beforeStarve = def.getDefense(id);
        def.tickNaturalRecovery(id, 2.0, true);
        assertEquals(beforeStarve, def.getDefense(id), 1e-9, "Hunger <= 6 blocks natural recovery");

        // Well-fed + resting multiplies recovery: 1.25 * 1.5 * 2.0 = 3.75 / s
        p.getCondition().eatCookedFood(10.0, 120);
        double afterFood = def.getDefense(id);
        def.tickNaturalRecovery(id, 1.0, true);
        assertEquals(afterFood + 3.75, def.getDefense(id), 1e-6, "Well-fed + resting multiplier");
    }
}
