package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sHandshake;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sLockonQuery;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cLockonResult;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.CombatStateService.CombatMode;
import com.isekai.rpg.combat.CombatStateService.LockonCandidate;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.movement.CombatMovementService;
import com.isekai.rpg.combat.skill.SkillRegistry;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeClashHook.BladeClashOutcome;
import com.isekai.rpg.combat.sweep.BladeSweepEngine;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sweep.HitResolutionHook.BodyHitOutcome;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.CombatMessengerService.InputValidationResult;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.HitLocation;
import com.isekai.rpg.entity.EndgameService;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3a unit tests for A2 (BladeSweepEngine intra-tick ordering, blade-first priority, multi-target cleave, dedup),
 * A3 (DirectDamageRouter single-path + CombatListener LOWEST vanilla guard), and A5 (AGI draw speed + lock-on validation).
 */
public final class M3aSweepDamageAndLockonTest {

    private M3aSweepDamageAndLockonTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3a.Sweep.intraTickOrderingBladeFirstAndMultiTargetCleave",
                M3aSweepDamageAndLockonTest::testSweepOrderingBladeFirstAndCleave);
        register(list, "M3a.Damage.singlePathRoutingAndVanillaMeleeGuard",
                M3aSweepDamageAndLockonTest::testSinglePathDamageAndVanillaGuard);
        register(list, "M3a.Stance.agiScaledDrawSheatheAndMomentaryLockonValidation",
                M3aSweepDamageAndLockonTest::testDrawSpeedAndMomentaryLockon);
        register(list, "M3a.Sweep.multiTickParryBlocksSubsequentBodyHitsAndAttackerStopped",
                M3aSweepDamageAndLockonTest::testMultiTickParryAndAttackerStopped);
        register(list, "M3a.Defense.softMobBypassesDefensePoolAndProfileCreation",
                M3aSweepDamageAndLockonTest::testSoftMobNoDefensePoolOrProfile);
        register(list, "M3a.Sweep.symmetricEqualClashBothSweepOrdersDirectAndEngine",
                M3aSweepDamageAndLockonTest::testSymmetricEqualClashBothSweepOrders);
        register(list, "M3a.Sweep.asymmetricPowerOverwhelmBothSweepOrders",
                M3aSweepDamageAndLockonTest::testAsymmetricPowerOverwhelmBothSweepOrders);
        register(list, "M3a.Sweep.asymmetricAndDistinctSessionIdClashes",
                M3aSweepDamageAndLockonTest::testAsymmetricAndDistinctSessionIdClashes);
        return list;
    }

    private static void testSweepOrderingBladeFirstAndCleave() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_sweep_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            BladeSweepEngine sweep = new BladeSweepEngine();
            CombatResolverService resolver = (CombatResolverService) rt.combatService();
            DirectDamageRouter router = new DirectDamageRouter(
                    rt.defenseService(), rt.defaultDefenseService(), rt.profileService(), resolver);

            UUID attacker = UUID.randomUUID();
            UUID t1 = UUID.randomUUID();
            UUID t2 = UUID.randomUUID();
            UUID t3 = UUID.randomUUID();
            rt.profileService().createOrLoad(t1);
            rt.profileService().createOrLoad(t2);
            rt.profileService().createOrLoad(t3);
            double initDef = rt.defenseService().getDefense(t1);

            // 1. Multi-target cleave hitting 3 overlapping targets in a single tick with 0 duplicates
            ArticulatedTargetVolume v1 = ArticulatedTargetVolume.fromFallbackAabb(t1, 0.2, 0.0, 1.3, 0.30f, 1.80f);
            ArticulatedTargetVolume v2 = ArticulatedTargetVolume.fromFallbackAabb(t2, 0.0, 0.0, 1.3, 0.30f, 1.80f);
            ArticulatedTargetVolume v3 = ArticulatedTargetVolume.fromFallbackAabb(t3, -0.2, 0.0, 1.3, 0.30f, 1.80f);

            List<SweepTickEvent> cleaveEvents = sweep.sweepAndResolve(
                    10L, attacker, attacker, 100L, 0,
                    new Vec3f(-0.7f, 1.2f, 0.6f), new Vec3f(-0.7f, 1.2f, 1.4f),
                    new Vec3f(0.7f, 1.2f, 0.6f), new Vec3f(0.7f, 1.2f, 1.4f),
                    6.0, 1.0f, 0, false, false,
                    List.of(v1, v2, v3),
                    Integer.MAX_VALUE,
                    null,
                    ctx -> {
                        var out = router.applyDedicatedHit(ctx.attackerId(), ctx.targetId(), ctx.baseDamage(),
                                ctx.location(), ctx.armorGrade(), ctx.targetHasDefensePool(), 0.5, new Vec3f(0f, 0f, 1f));
                        return new BodyHitOutcome(out.defenseResult(), out.hpDamageApplied(), out.lethal(), "CLEAVE");
                    }
            );
            assertEquals(3, cleaveEvents.size(), "All 3 targets cleaved in 1 active tick");
            // Chronological order: sweep moves -0.7 -> +0.7, so t3 (x=-0.2) is hit before t2 (x=0.0) before t1 (x=+0.2)
            assertEquals(t3, cleaveEvents.get(0).targetId(), "Chronological 1st contact: x=-0.2");
            assertEquals(t2, cleaveEvents.get(1).targetId(), "Chronological 2nd contact: x=0.0");
            assertEquals(t1, cleaveEvents.get(2).targetId(), "Chronological 3rd contact: x=+0.2");
            assertEquals(initDef - 6.0, rt.defenseService().getDefense(t1), 0.05, "t1 drained once");
            assertEquals(initDef - 6.0, rt.defenseService().getDefense(t2), 0.05, "t2 drained once");
            assertEquals(initDef - 6.0, rt.defenseService().getDefense(t3), 0.05, "t3 drained once");

            // Repeat same attackId in next tick -> dedup produces 0 hits
            List<SweepTickEvent> repeat = sweep.sweepAndResolve(
                    11L, attacker, attacker, 100L, 0,
                    new Vec3f(-0.7f, 1.2f, 0.6f), new Vec3f(-0.7f, 1.2f, 1.4f),
                    new Vec3f(0.7f, 1.2f, 0.6f), new Vec3f(0.7f, 1.2f, 1.4f),
                    6.0, 1.0f, 0, false, false,
                    List.of(v1, v2, v3),
                    Integer.MAX_VALUE, null,
                    ctx -> new BodyHitOutcome(null, 0.0, false, "NONE")
            );
            assertEquals(0, repeat.size(), "Idempotent dedup blocks duplicate hits on same attackId");

            // 2. Blade-first priority within BLADE_PRIORITY_EPSILON blocks body penetration
            // Body edge is at x=-0.30 (u=0.286); opponent blade at x=-0.25 (u=0.321) is inside epsilon=0.08
            UUID defender = UUID.randomUUID();
            ArticulatedTargetVolume armedDef = new ArticulatedTargetVolume(
                    defender, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, true,
                    v2.broadphaseAabb(), v2.bodyParts(),
                    true, 200L,
                    new Vec3f(-0.25f, 1.2f, 0.8f), new Vec3f(-0.25f, 1.2f, 1.5f),
                    new Vec3f(-0.25f, 1.2f, 0.8f), new Vec3f(-0.25f, 1.2f, 1.5f),
                    1, false
            );
            double defBeforeParry = rt.defenseService().getDefense(defender);
            List<SweepTickEvent> clashEvents = sweep.sweepAndResolve(
                    12L, attacker, attacker, 101L, 0,
                    new Vec3f(-0.7f, 1.2f, 0.6f), new Vec3f(-0.7f, 1.2f, 1.4f),
                    new Vec3f(0.7f, 1.2f, 0.6f), new Vec3f(0.7f, 1.2f, 1.4f),
                    6.0, 1.0f, 0, false, false,
                    List.of(armedDef),
                    Integer.MAX_VALUE,
                    ctx -> new BladeClashOutcome(true, true, true, true, 0.0, "PARRY"),
                    ctx -> {
                        router.applyDedicatedHit(ctx.attackerId(), ctx.targetId(), ctx.baseDamage(),
                                ctx.location(), ctx.armorGrade(), true, 0.0, null);
                        return new BodyHitOutcome(null, 0.0, false, "SHOULD_NOT_RUN");
                    }
            );
            assertEquals(1, clashEvents.size(), "Only blade clash event emitted");
            assertTrue(clashEvents.get(0).bladeClash(), "Event is blade clash");
            assertEquals(defBeforeParry, rt.defenseService().getDefense(defender), 1e-6,
                    "Blade-first parry blocked body penetration damage");
        }
    }

    private static void testSinglePathDamageAndVanillaGuard() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_dmg_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatResolverService resolver = (CombatResolverService) rt.combatService();
            DirectDamageRouter router = new DirectDamageRouter(
                    rt.defenseService(), rt.defaultDefenseService(), rt.profileService(), resolver);
            CombatStateService stanceSvc = new CombatStateService();
            EndgameService endSvc = (EndgameService) rt.endgameService();

            UUID dedicatedPlayer = UUID.randomUUID();
            UUID casualPlayer = UUID.randomUUID();
            UUID victim = UUID.randomUUID();
            rt.profileService().createOrLoad(dedicatedPlayer);
            rt.profileService().createOrLoad(casualPlayer);
            rt.profileService().createOrLoad(victim);

            stanceSvc.setMode(dedicatedPlayer, CombatMode.DRAWN);
            stanceSvc.setMode(casualPlayer, CombatMode.SHEATHED);

            CombatListener listener = new CombatListener(
                    rt.profileService(), rt.defaultDefenseService(), endSvc, stanceSvc::isDedicatedCombatActive);
            assertTrue(listener.shouldCancelDedicatedMelee(dedicatedPlayer, DamageCause.ENTITY_ATTACK),
                    "Cancels vanilla ENTITY_ATTACK for DRAWN combatant");
            assertTrue(listener.shouldCancelDedicatedMelee(dedicatedPlayer, DamageCause.ENTITY_SWEEP_ATTACK),
                    "Cancels vanilla ENTITY_SWEEP_ATTACK for DRAWN combatant");
            assertFalse(listener.shouldCancelDedicatedMelee(dedicatedPlayer, DamageCause.FALL),
                    "Preserves FALL environmental damage");
            assertFalse(listener.shouldCancelDedicatedMelee(casualPlayer, DamageCause.ENTITY_ATTACK),
                    "Preserves non-dedicated SHEATHED melee");

            // Soft target (targetHasDefensePool=false) vs Defense-pool target
            UUID softMob = UUID.randomUUID();
            var softOut = router.applyDedicatedHit(dedicatedPlayer, softMob, 8.0, HitLocation.TORSO, ArmorGrade.NONE_SHIRT, false, 1.0, new Vec3f(0f, 0f, 1f));
            assertEquals(8.0, softOut.hpDamageApplied(), 1e-6, "Soft target receives full HP damage");

            double hpBefore = rt.profileService().getHp(victim);
            var heavyHit = router.applyDedicatedHit(dedicatedPlayer, victim, 100.0, HitLocation.HEAD, ArmorGrade.NONE_SHIRT, true, 1.0, new Vec3f(0f, 0f, 1f));
            assertTrue(heavyHit.hpDamageApplied() > 0.0 && rt.profileService().getHp(victim) < hpBefore,
                    "Defense overflow routes single-path to human HP");
        }
    }

    private static void testDrawSpeedAndMomentaryLockon() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_stance_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatStateService stateSvc = proto.engine().combatStateService();

            // 1. AGI-scaled draw/sheathe duration
            int drawAgi10 = CombatStateService.computeDrawTicks(10.0);
            int drawAgi30 = CombatStateService.computeDrawTicks(30.0);
            assertTrue(drawAgi10 > drawAgi30, "Higher AGI draws faster (fewer ticks)");

            UUID pid = UUID.randomUUID();
            stateSvc.setMode(pid, CombatMode.SHEATHED);
            assertFalse(stateSvc.canInitiateAttack(pid, false), "Explicitly SHEATHED blocks attack initiation");
            assertTrue(stateSvc.requestDraw(pid, 20.0), "Draw started");
            assertEquals(CombatMode.DRAWING, stateSvc.getOrCreate(pid).mode(), "In DRAWING transition");
            assertFalse(stateSvc.canInitiateAttack(pid, true), "Attack blocked while DRAWING");

            int expectedTicks = CombatStateService.computeDrawTicks(20.0);
            for (int t = 0; t < expectedTicks; t++) {
                stateSvc.tickEntity(pid, t);
            }
            assertEquals(CombatMode.DRAWN, stateSvc.getOrCreate(pid).mode(), "Transitioned to DRAWN");
            assertTrue(stateSvc.canInitiateAttack(pid, true), "Attack allowed once DRAWN");

            // 2. Momentary skill lock-on validation (0x04 -> 0x89)
            msg.handleHandshake(pid, new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "0.2.0", JointMotionSchema.JOINT_LAYOUT_HASH));
            UUID validTarget = UUID.randomUUID();
            UUID farTarget = UUID.randomUUID();
            UUID occludedTarget = UUID.randomUUID();
            proto.setHeadlessLockonCandidatesProvider((id, maxR) -> List.of(
                    new LockonCandidate(farTarget, 0.0, 1.62, 20.0, true, true),
                    new LockonCandidate(occludedTarget, 0.0, 1.62, 4.0, true, false),
                    new LockonCandidate(validTarget, 0.5, 1.62, 5.0, true, true)
            ));

            msg.setCurrentServerTick(50L);
            S2cLockonResult ok = proto.handleLockonQuery(pid, new C2sLockonQuery(
                    JointMotionSchema.SCHEMA_VERSION, 1, msg.getCurrentEpisodeGenId(), null, 0f, 0f, 12.0f));
            assertTrue(ok.accepted(), "Valid target in range+cone+LOS accepted");
            assertEquals(validTarget, ok.targetUuid(), "Selected validTarget (skipped far & no-LOS)");
            assertTrue(ok.cameraReturnTicks() > 0, "Returns cameraReturnTicks for immediate free-camera return");
            assertTrue(stateSvc.isLockedOn(pid, 50L), "Lock-on active at tick 50");

            // Auto-expires after cameraReturnTicks
            long expiryTick = 50L + ok.cameraReturnTicks();
            stateSvc.tickEntity(pid, expiryTick);
            assertFalse(stateSvc.isLockedOn(pid, expiryTick), "Momentary lock-on expired cleanly");

            // Stale episodeGenId rejected
            S2cLockonResult stale = proto.handleLockonQuery(pid, new C2sLockonQuery(
                    JointMotionSchema.SCHEMA_VERSION, 2, 999L, null, 0f, 0f, 12.0f));
            assertFalse(stale.accepted(), "Stale episode lock-on rejected");
            assertEquals(CombatChannelConstants.REJECT_STALE_EPISODE, stale.rejectReason(), "REJECT_STALE_EPISODE");
        }
    }

    private static void testMultiTickParryAndAttackerStopped() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_parry_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            BladeSweepEngine sweep = new BladeSweepEngine();
            CombatResolverService resolver = (CombatResolverService) rt.combatService();
            DirectDamageRouter router = new DirectDamageRouter(
                    rt.defenseService(), rt.defaultDefenseService(), rt.profileService(), resolver);

            UUID attacker = UUID.randomUUID();
            UUID defender = UUID.randomUUID();
            rt.profileService().createOrLoad(attacker);
            rt.profileService().createOrLoad(defender);
            double defInit = rt.defenseService().getDefense(defender);

            ArticulatedTargetVolume targetBody = ArticulatedTargetVolume.fromFallbackAabb(
                    defender, 0.0, 0.0, 1.3, 0.30f, 1.80f);
            ArticulatedTargetVolume armedDef = new ArticulatedTargetVolume(
                    defender, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, true,
                    targetBody.broadphaseAabb(), targetBody.bodyParts(),
                    true, 200L,
                    new Vec3f(-0.25f, 1.2f, 0.8f), new Vec3f(-0.25f, 1.2f, 1.5f),
                    new Vec3f(-0.25f, 1.2f, 0.8f), new Vec3f(-0.25f, 1.2f, 1.5f),
                    1, false
            );

            // 1. Direct multi-tick sweep: tick N parries with blocksBodyPenetration=true, attackerStopped=false;
            //    ticks N+1..N+3 must still block BodyContact on same attackId!
            int[] bodyHits = {0};
            for (int t = 0; t < 4; t++) {
                List<SweepTickEvent> evs = sweep.sweepAndResolve(
                        10L + t, attacker, attacker, 500L, 0,
                        new Vec3f(-0.7f, 1.2f, 0.6f), new Vec3f(-0.7f, 1.2f, 1.4f),
                        new Vec3f(0.7f, 1.2f, 0.6f), new Vec3f(0.7f, 1.2f, 1.4f),
                        6.0, 1.0f, 0, false, false,
                        List.of(armedDef),
                        Integer.MAX_VALUE,
                        ctx -> new BladeClashOutcome(true, true, false, false, 0.0, "PARRY"),
                        ctx -> {
                            bodyHits[0]++;
                            var out = router.applyDedicatedHit(ctx.attackerId(), ctx.targetId(), ctx.baseDamage(),
                                    ctx.location(), ctx.armorGrade(), true, 0.0, null);
                            return new BodyHitOutcome(out.defenseResult(), out.hpDamageApplied(), out.lethal(), "LEAK");
                        }
                );
                if (t == 0) {
                    assertEquals(1, evs.size(), "Tick N emits clash event");
                    assertTrue(evs.get(0).bladeClash(), "Tick N event is clash");
                } else {
                    assertEquals(0, evs.size(), "Tick N+" + t + " emits 0 body hits after parry");
                }
            }
            assertEquals(0, bodyHits[0], "Parried attackId never penetrated body on ticks N+1..N+3");
            assertEquals(defInit, rt.defenseService().getDefense(defender), 1e-6,
                    "Defender defense untouched across multi-tick parry");

            // 2. Non-blocking clash (e.g. partial graze/overwhelm) on tick N persists weakSideBodyDamageMultiplier to tick N+1
            UUID weakDefender = UUID.randomUUID();
            rt.profileService().createOrLoad(weakDefender);
            double weakDefInit = rt.defenseService().getDefense(weakDefender);
            ArticulatedTargetVolume weakBody = ArticulatedTargetVolume.fromFallbackAabb(
                    weakDefender, 0.3, 0.0, 1.3, 0.25f, 1.80f);
            ArticulatedTargetVolume weakArmed = new ArticulatedTargetVolume(
                    weakDefender, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, true,
                    weakBody.broadphaseAabb(), weakBody.bodyParts(),
                    true, 201L,
                    new Vec3f(-0.4f, 1.2f, 0.8f), new Vec3f(-0.4f, 1.2f, 1.5f),
                    new Vec3f(-0.4f, 1.2f, 0.8f), new Vec3f(-0.4f, 1.2f, 1.5f),
                    1, false
            );
            // Tick N hits weapon at x=-0.4 before reaching body at x=+0.3
            sweep.sweepAndResolve(
                    20L, attacker, attacker, 501L, 0,
                    new Vec3f(-0.7f, 1.2f, 0.6f), new Vec3f(-0.7f, 1.2f, 1.4f),
                    new Vec3f(-0.2f, 1.2f, 0.6f), new Vec3f(-0.2f, 1.2f, 1.4f),
                    6.0, 1.0f, 0, false, false,
                    List.of(weakArmed), Integer.MAX_VALUE,
                    ctx -> new BladeClashOutcome(true, false, false, true, 0.5, "GRAZE_OVERWHELM"),
                    ctx -> new BodyHitOutcome(null, 0.0, false, "NONE")
            );
            // Tick N+1 sweeps through body at x=+0.3 -> must still see weakSideBodyDamageMultiplier = 0.5!
            double[] seenMult = {1.0};
            List<SweepTickEvent> weakTick2 = sweep.sweepAndResolve(
                    21L, attacker, attacker, 501L, 0,
                    new Vec3f(-0.2f, 1.2f, 0.6f), new Vec3f(-0.2f, 1.2f, 1.4f),
                    new Vec3f(0.7f, 1.2f, 0.6f), new Vec3f(0.7f, 1.2f, 1.4f),
                    6.0, 1.0f, 0, false, false,
                    List.of(weakArmed), Integer.MAX_VALUE,
                    ctx -> new BladeClashOutcome(true, false, false, true, 0.5, "SHOULD_NOT_RECALL"),
                    ctx -> {
                        seenMult[0] = ctx.clashOutcome().weakSideBodyDamageMultiplier();
                        var out = router.applyDedicatedHit(ctx.attackerId(), ctx.targetId(),
                                ctx.baseDamage() * seenMult[0], ctx.location(), ctx.armorGrade(), true, 0.0, null);
                        return new BodyHitOutcome(out.defenseResult(), out.hpDamageApplied(), out.lethal(), "WEAK_SIDE");
                    }
            );
            assertEquals(1, weakTick2.size(), "Body hit resolved on tick N+1");
            assertEquals(0.5, seenMult[0], 1e-6, "Persisted BladeClashOutcome multiplier seen on tick N+1");
            assertEquals(weakDefInit - 3.0, rt.defenseService().getDefense(weakDefender), 0.05,
                    "Half damage applied using persisted clash outcome");

            // 3. End-to-end CombatEngineService: parry (blocksBodyPenetration=true) across ticks & attackerStopped=true cancels swing
            CombatEngineService engine = new CombatEngineService(
                    rt.profileService(),
                    new CombatStatService(rt.profileService()),
                    new GearStaminaService(),
                    new CombatMovementService(),
                    new CombatStateService(),
                    new SkillRegistry(),
                    new BladeSweepEngine(),
                    router,
                    resolver
            );
            UUID engineAttacker = UUID.randomUUID();
            UUID engineDefender = UUID.randomUUID();
            rt.profileService().createOrLoad(engineDefender);
            double engDefBefore = rt.defenseService().getDefense(engineDefender);

            engine.setClashHook(ctx -> new BladeClashOutcome(true, true, false, false, 0.0, "PARRY_NO_STOP"));
            ActiveAttackState atk1 = engine.processInputFrame(engineAttacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 0L, 1L);
            assertTrue(atk1 != null, "Engine slash started");
            atk1.setClipTick(4.0f); // ACTIVE phase
            // Place defender + defender's blade right across the swept slash path in front of (0,0,0) yaw=0 (+Z)
            ArticulatedTargetVolume eBody = ArticulatedTargetVolume.fromFallbackAabb(
                    engineDefender, 0.0, 0.0, 1.0, 0.65f, 2.0f);
            for (int t = 0; t < 4; t++) {
                // Keep opponent's blade co-located with attacker's current blade position so clash triggers on tick 4
                var pose = com.isekai.combat.shared.joint.JointPoseEvaluator.evaluate(
                        SkeletonType.PLAYER, atk1.clipId(), com.isekai.combat.shared.joint.MotionPhase.ACTIVE,
                        atk1.clipTick(), 10L + t, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
                ArticulatedTargetVolume eArmed = new ArticulatedTargetVolume(
                        engineDefender, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, true,
                        eBody.broadphaseAabb(), eBody.bodyParts(),
                        true, 300L,
                        pose.bladeBase(), pose.bladeTip(), pose.bladeBase(), pose.bladeTip(),
                        1, false
                );
                engine.stepActiveAttackSweep(engineAttacker, 10L + t, 0, 0, 0, 0f, 0f,
                        List.of(eArmed), Integer.MAX_VALUE, null);
            }
            assertEquals(engDefBefore, rt.defenseService().getDefense(engineDefender), 1e-6,
                    "End-to-end multi-tick parry prevented all body damage across active ticks");

            // Test attackerStopped = true cancels attacker's active attack cleanly
            engine.onEpisodeReset();
            engine.setClashHook(ctx -> new BladeClashOutcome(true, true, true, false, 0.0, "PARRY_STOP"));
            ActiveAttackState atk2 = engine.processInputFrame(engineAttacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 20L, 1L);
            atk2.setClipTick(4.0f);
            var pose2 = com.isekai.combat.shared.joint.JointPoseEvaluator.evaluate(
                    SkeletonType.PLAYER, atk2.clipId(), com.isekai.combat.shared.joint.MotionPhase.ACTIVE,
                    atk2.clipTick(), 20L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            ArticulatedTargetVolume eArmedStop = new ArticulatedTargetVolume(
                    engineDefender, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, true,
                    eBody.broadphaseAabb(), eBody.bodyParts(),
                    true, 301L,
                    pose2.bladeBase(), pose2.bladeTip(), pose2.bladeBase(), pose2.bladeTip(),
                    1, false
            );
            engine.stepActiveAttackSweep(engineAttacker, 20L, 0, 0, 0, 0f, 0f,
                    List.of(eArmedStop), Integer.MAX_VALUE, null);
            assertTrue(engine.getActiveAttack(engineAttacker) == null,
                    "attackerStopped=true canceled attacker's active attack cleanly");
        }
    }

    private static void testSoftMobNoDefensePoolOrProfile() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_softmob_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            assertFalse(Stage2CombatPrototypeService.resolveTargetHasDefensePool(false, "ZOMBIE", null),
                    "Regular Zombie has no defense pool");
            assertFalse(Stage2CombatPrototypeService.resolveTargetHasDefensePool(false, "COW", null),
                    "Regular Cow has no defense pool");
            assertFalse(Stage2CombatPrototypeService.resolveTargetHasDefensePool(false, null, null),
                    "Untagged non-player mob has no defense pool");
            assertTrue(Stage2CombatPrototypeService.resolveTargetHasDefensePool(true, null, null),
                    "Player has defense pool");
            assertTrue(Stage2CombatPrototypeService.resolveTargetHasDefensePool(false, "HAMLET_IRON_GOLEM", null),
                    "HAMLET_IRON_GOLEM PDC entity has defense pool");
            assertTrue(Stage2CombatPrototypeService.resolveTargetHasDefensePool(false, "BANDIT", "MEDIUM"),
                    "Explicitly armored PDC mob has defense pool");

            CombatResolverService resolver = (CombatResolverService) rt.combatService();
            DirectDamageRouter router = new DirectDamageRouter(
                    rt.defenseService(), rt.defaultDefenseService(), rt.profileService(), resolver);
            UUID attacker = UUID.randomUUID();
            UUID softMob = UUID.randomUUID();
            rt.profileService().createOrLoad(attacker);

            var hit = router.applyDedicatedHit(attacker, softMob, 7.0, HitLocation.TORSO,
                    ArmorGrade.NONE_SHIRT, false, 0.5, new Vec3f(0f, 0f, 1f));
            assertEquals(7.0, hit.hpDamageApplied(), 1e-6, "Soft mob took direct HP damage");
            assertFalse(rt.profileService().hasPersistedProfile(softMob),
                    "Soft mob hit did not create PlayerRpgProfile / YAML");
            assertFalse(java.nio.file.Files.exists(dir.resolve("players").resolve(softMob + ".yml")),
                    "No players/<mob-uuid>.yml written for soft mob");
        }
    }

    private static void testSymmetricEqualClashBothSweepOrders() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_sym_clash_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatResolverService resolver = (CombatResolverService) rt.combatService();
            DirectDamageRouter router = new DirectDamageRouter(
                    rt.defenseService(), rt.defaultDefenseService(), rt.profileService(), resolver);
            BladeSweepEngine sweep = new BladeSweepEngine();

            UUID fighterA = UUID.randomUUID();
            UUID fighterB = UUID.randomUUID();
            rt.profileService().createOrLoad(fighterA);
            rt.profileService().createOrLoad(fighterB);
            double defInitA = rt.defenseService().getDefense(fighterA);
            double defInitB = rt.defenseService().getDefense(fighterB);

            ArticulatedTargetVolume bodyA = ArticulatedTargetVolume.fromFallbackAabb(
                    fighterA, 0.0, 0.0, 0.0, 0.30f, 1.80f);
            ArticulatedTargetVolume bodyB = ArticulatedTargetVolume.fromFallbackAabb(
                    fighterB, 0.0, 0.0, 1.4, 0.30f, 1.80f);

            Vec3f aPrevBase = new Vec3f(-0.20f, 1.15f, 0.35f);
            Vec3f aPrevTip = new Vec3f(-0.20f, 1.15f, 0.95f);
            Vec3f aCurrBase = new Vec3f(0.20f, 1.15f, 0.45f);
            Vec3f aCurrTip = new Vec3f(0.20f, 1.15f, 1.35f);

            Vec3f bPrevBase = new Vec3f(0.20f, 1.15f, 1.05f);
            Vec3f bPrevTip = new Vec3f(0.20f, 1.15f, 0.45f);
            Vec3f bCurrBase = new Vec3f(-0.20f, 1.15f, 0.95f);
            Vec3f bCurrTip = new Vec3f(-0.20f, 1.15f, 0.05f);

            ArticulatedTargetVolume armedBForA = new ArticulatedTargetVolume(
                    fighterB, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    bodyB.broadphaseAabb(), bodyB.bodyParts(),
                    true, 2L, bPrevBase, bPrevTip, bCurrBase, bCurrTip, 1, false);
            ArticulatedTargetVolume armedAForB = new ArticulatedTargetVolume(
                    fighterA, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    bodyA.broadphaseAabb(), bodyA.bodyParts(),
                    true, 1L, aPrevBase, aPrevTip, aCurrBase, aCurrTip, 1, false);

            int[] clashCalls = {0};
            com.isekai.rpg.combat.sweep.BladeClashHook equalClashHook = ctx -> {
                clashCalls[0]++;
                return new BladeClashOutcome(true, true, true, true, 0.0, "EQUAL_CLASH");
            };
            com.isekai.rpg.combat.sweep.HitResolutionHook directHitHook = ctx -> {
                var out = router.applyDedicatedHit(ctx.attackerId(), ctx.targetId(),
                        ctx.baseDamage() * ctx.clashOutcome().weakSideBodyDamageMultiplier(),
                        ctx.location(), ctx.armorGrade(), true, 0.0, null);
                return new BodyHitOutcome(out.defenseResult(), out.hpDamageApplied(), out.lethal(), "DIRECT");
            };

            // 1a. Direct BladeSweepEngine: A sweeps first, then B sweeps second
            List<SweepTickEvent> evsA = sweep.sweepAndResolve(
                    10L, fighterA, fighterA, 1L, 0,
                    aPrevBase, aPrevTip, aCurrBase, aCurrTip,
                    6.0, 1.0f, 1, false, false,
                    List.of(armedBForA), Integer.MAX_VALUE, equalClashHook, directHitHook);
            List<SweepTickEvent> evsB = sweep.sweepAndResolve(
                    10L, fighterB, fighterB, 2L, 0,
                    bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                    6.0, 1.0f, 1, false, false,
                    List.of(armedAForB), Integer.MAX_VALUE, equalClashHook, directHitHook);

            assertEquals(1, clashCalls[0], "EQUAL_CLASH hook invoked once when A sweeps first");
            assertEquals(1, evsA.size(), "A emits exactly 1 clash event");
            assertTrue(evsA.get(0).bladeClash() && evsA.get(0).clashOutcome().attackerStopped()
                    && evsA.get(0).clashOutcome().defenderStopped(), "A receives EQUAL_CLASH stop outcome");
            assertEquals(1, evsB.size(), "B emits exactly 1 mirrored clash event (no body penetration)");
            assertTrue(evsB.get(0).bladeClash() && evsB.get(0).clashOutcome().attackerStopped()
                    && evsB.get(0).clashOutcome().defenderStopped(), "B receives mirrored EQUAL_CLASH stop outcome");
            assertEquals(defInitA, rt.defenseService().getDefense(fighterA), 1e-6, "A defense untouched after B sweep");
            assertEquals(defInitB, rt.defenseService().getDefense(fighterB), 1e-6, "B defense untouched after A sweep");

            // Subsequent tick does not re-emit clash event or penetrate body
            List<SweepTickEvent> evsBNext = sweep.sweepAndResolve(
                    11L, fighterB, fighterB, 2L, 0,
                    bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                    6.0, 1.0f, 1, false, false,
                    List.of(armedAForB), Integer.MAX_VALUE, equalClashHook, directHitHook);
            assertEquals(0, evsBNext.size(), "B emits 0 events on subsequent tick");
            assertEquals(defInitA, rt.defenseService().getDefense(fighterA), 1e-6, "A defense remains untouched");

            // 1b. Direct BladeSweepEngine: B sweeps first, then A sweeps second
            sweep.clearEpisodeState();
            clashCalls[0] = 0;
            List<SweepTickEvent> evsBFirst = sweep.sweepAndResolve(
                    20L, fighterB, fighterB, 2L, 0,
                    bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                    6.0, 1.0f, 1, false, false,
                    List.of(armedAForB), Integer.MAX_VALUE, equalClashHook, directHitHook);
            List<SweepTickEvent> evsASecond = sweep.sweepAndResolve(
                    20L, fighterA, fighterA, 1L, 0,
                    aPrevBase, aPrevTip, aCurrBase, aCurrTip,
                    6.0, 1.0f, 1, false, false,
                    List.of(armedBForA), Integer.MAX_VALUE, equalClashHook, directHitHook);
            assertEquals(1, clashCalls[0], "EQUAL_CLASH hook invoked once when B sweeps first");
            assertEquals(1, evsBFirst.size(), "B-first emits 1 clash event");
            assertEquals(1, evsASecond.size(), "A-second emits 1 mirrored clash event");
            assertTrue(evsBFirst.get(0).bladeClash() && evsASecond.get(0).bladeClash(), "Both are blade clash events");
            assertEquals(defInitA, rt.defenseService().getDefense(fighterA), 1e-6, "A defense untouched (B-first)");
            assertEquals(defInitB, rt.defenseService().getDefense(fighterB), 1e-6, "B defense untouched (B-first)");

            // 2. End-to-end CombatEngineService: both A-first and B-first stop BOTH active attacks and prevent body damage
            CombatEngineService engine = new CombatEngineService(
                    rt.profileService(),
                    new CombatStatService(rt.profileService()),
                    new GearStaminaService(),
                    new CombatMovementService(),
                    new CombatStateService(),
                    new SkillRegistry(),
                    new BladeSweepEngine(),
                    router,
                    resolver
            );
            engine.setClashHook(equalClashHook);

            for (int order = 0; order < 2; order++) {
                engine.onEpisodeReset();
                clashCalls[0] = 0;
                ActiveAttackState atkA = engine.processInputFrame(fighterA, new C2sInputFrame(
                        JointMotionSchema.SCHEMA_VERSION, 1 + order * 10, 30L, 30L, 1L, 0, 0, 0, 0, 0,
                        CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 30L, 1L);
                ActiveAttackState atkB = engine.processInputFrame(fighterB, new C2sInputFrame(
                        JointMotionSchema.SCHEMA_VERSION, 2 + order * 10, 30L, 30L, 1L, 0, 0, 0, 0, 0,
                        CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 30L, 1L);
                assertTrue(atkA != null && atkB != null, "Both fighters started slash");
                atkA.setClipTick(4.0f);
                atkB.setClipTick(4.0f);

                var poseA = com.isekai.combat.shared.joint.JointPoseEvaluator.evaluate(
                        SkeletonType.PLAYER, atkA.clipId(), com.isekai.combat.shared.joint.MotionPhase.ACTIVE,
                        atkA.clipTick(), 30L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
                var poseB = com.isekai.combat.shared.joint.JointPoseEvaluator.evaluate(
                        SkeletonType.PLAYER, atkB.clipId(), com.isekai.combat.shared.joint.MotionPhase.ACTIVE,
                        atkB.clipTick(), 30L, 0, 0, 1.0, 180f, 0f, 0f, 0f, null, null);

                ArticulatedTargetVolume volBForA = new ArticulatedTargetVolume(
                        fighterB, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        bodyB.broadphaseAabb(), bodyB.bodyParts(),
                        true, atkB.attackId(),
                        poseA.bladeBase(), poseA.bladeTip(), poseA.bladeBase(), poseA.bladeTip(), 0, false);
                ArticulatedTargetVolume volAForB = new ArticulatedTargetVolume(
                        fighterA, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        bodyA.broadphaseAabb(), bodyA.bodyParts(),
                        true, atkA.attackId(),
                        poseB.bladeBase(), poseB.bladeTip(), poseB.bladeBase(), poseB.bladeTip(), 0, false);

                if (order == 0) {
                    engine.stepActiveAttackSweep(fighterA, 30L, 0, 0, 0, 0f, 0f,
                            List.of(volBForA), Integer.MAX_VALUE, null);
                    engine.stepActiveAttackSweep(fighterB, 30L, 0, 0, 1.0, 180f, 0f,
                            List.of(volAForB), Integer.MAX_VALUE, null);
                } else {
                    engine.stepActiveAttackSweep(fighterB, 30L, 0, 0, 1.0, 180f, 0f,
                            List.of(volAForB), Integer.MAX_VALUE, null);
                    engine.stepActiveAttackSweep(fighterA, 30L, 0, 0, 0, 0f, 0f,
                            List.of(volBForA), Integer.MAX_VALUE, null);
                }

                assertEquals(1, clashCalls[0], "Engine EQUAL_CLASH hook called once (order=" + order + ")");
                assertTrue(engine.getActiveAttack(fighterA) == null,
                        "Fighter A active attack stopped (order=" + order + ")");
                assertTrue(engine.getActiveAttack(fighterB) == null,
                        "Fighter B active attack stopped (order=" + order + ")");
                assertEquals(defInitA, rt.defenseService().getDefense(fighterA), 1e-6,
                        "Fighter A defense untouched in engine EQUAL_CLASH (order=" + order + ")");
                assertEquals(defInitB, rt.defenseService().getDefense(fighterB), 1e-6,
                        "Fighter B defense untouched in engine EQUAL_CLASH (order=" + order + ")");
            }
        }
    }

    private static void testAsymmetricPowerOverwhelmBothSweepOrders() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_asym_clash_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatResolverService resolver = (CombatResolverService) rt.combatService();
            DirectDamageRouter router = new DirectDamageRouter(
                    rt.defenseService(), rt.defaultDefenseService(), rt.profileService(), resolver);
            BladeSweepEngine sweep = new BladeSweepEngine();

            UUID weakId = UUID.randomUUID();
            UUID strongId = UUID.randomUUID();
            rt.profileService().createOrLoad(weakId);
            rt.profileService().createOrLoad(strongId);

            ArticulatedTargetVolume bodyWeak = ArticulatedTargetVolume.fromFallbackAabb(
                    weakId, 0.0, 0.0, 0.0, 0.30f, 1.80f);
            ArticulatedTargetVolume bodyStrong = ArticulatedTargetVolume.fromFallbackAabb(
                    strongId, 0.0, 0.0, 1.4, 0.30f, 1.80f);

            Vec3f wPrevBase = new Vec3f(-0.20f, 1.15f, 0.35f);
            Vec3f wPrevTip = new Vec3f(-0.20f, 1.15f, 0.95f);
            Vec3f wCurrBase = new Vec3f(0.20f, 1.15f, 0.45f);
            Vec3f wCurrTip = new Vec3f(0.20f, 1.15f, 1.35f);

            Vec3f sPrevBase = new Vec3f(0.20f, 1.15f, 1.05f);
            Vec3f sPrevTip = new Vec3f(0.20f, 1.15f, 0.45f);
            Vec3f sCurrBase = new Vec3f(-0.20f, 1.15f, 0.95f);
            Vec3f sCurrTip = new Vec3f(-0.20f, 1.15f, 0.05f);

            ArticulatedTargetVolume armedStrongForWeak = new ArticulatedTargetVolume(
                    strongId, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    bodyStrong.broadphaseAabb(), bodyStrong.bodyParts(),
                    true, 20L, sPrevBase, sPrevTip, sCurrBase, sCurrTip, 3, false);
            ArticulatedTargetVolume armedWeakForStrong = new ArticulatedTargetVolume(
                    weakId, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    bodyWeak.broadphaseAabb(), bodyWeak.bodyParts(),
                    true, 10L, wPrevBase, wPrevTip, wCurrBase, wCurrTip, 0, false);

            int[] clashCalls = {0};
            com.isekai.rpg.combat.sweep.BladeClashHook powerHook = ctx -> {
                clashCalls[0]++;
                if (ctx.attackerId().equals(weakId)) {
                    // Weak side sweeps first: weak stopped & blocked, strong continues with 0.5x
                    return new BladeClashOutcome(true, true, true, false, 0.5, "POWER_OVERWHELM");
                }
                // Strong side sweeps first: strong continues with 0.5x, weak stopped & blocked
                return new BladeClashOutcome(true, false, false, true, 0.5, "POWER_OVERWHELM");
            };
            com.isekai.rpg.combat.sweep.HitResolutionHook directHitHook = ctx -> {
                var out = router.applyDedicatedHit(ctx.attackerId(), ctx.targetId(),
                        ctx.baseDamage() * ctx.clashOutcome().weakSideBodyDamageMultiplier(),
                        ctx.location(), ctx.armorGrade(), true, 0.0, null);
                return new BodyHitOutcome(out.defenseResult(), out.hpDamageApplied(), out.lethal(), "DIRECT");
            };

            // 1a. Direct BladeSweepEngine: Weak sweeps first, Strong sweeps second
            double defWeak0 = rt.defenseService().getDefense(weakId);
            double defStrong0 = rt.defenseService().getDefense(strongId);
            List<SweepTickEvent> evsWeakFirst = sweep.sweepAndResolve(
                    10L, weakId, weakId, 10L, 0,
                    wPrevBase, wPrevTip, wCurrBase, wCurrTip,
                    6.0, 1.0f, 0, false, false,
                    List.of(armedStrongForWeak), Integer.MAX_VALUE, powerHook, directHitHook);
            List<SweepTickEvent> evsStrongSecond = sweep.sweepAndResolve(
                    10L, strongId, strongId, 20L, 0,
                    sPrevBase, sPrevTip, sCurrBase, sCurrTip,
                    6.0, 1.0f, 3, false, false,
                    List.of(armedWeakForStrong), Integer.MAX_VALUE, powerHook, directHitHook);

            assertEquals(1, clashCalls[0], "POWER_OVERWHELM hook called once (weak-first)");
            assertEquals(1, evsWeakFirst.size(), "Weak emits only clash event (body blocked)");
            assertTrue(evsWeakFirst.get(0).bladeClash() && evsWeakFirst.get(0).clashOutcome().attackerStopped()
                    && !evsWeakFirst.get(0).clashOutcome().defenderStopped(), "Weak stopped, strong not stopped");
            assertEquals(defStrong0, rt.defenseService().getDefense(strongId), 1e-6,
                    "Weak side dealt 0 damage to strong side");
            assertEquals(2, evsStrongSecond.size(), "Strong emits mirrored clash event + mitigated body hit");
            assertTrue(evsStrongSecond.get(0).bladeClash() && !evsStrongSecond.get(0).clashOutcome().attackerStopped()
                    && evsStrongSecond.get(0).clashOutcome().defenderStopped(), "Strong stays active, weak stopped");
            assertFalse(evsStrongSecond.get(1).bladeClash(), "Strong applies body hit");
            assertEquals(defWeak0 - 3.0, rt.defenseService().getDefense(weakId), 0.05,
                    "Strong applied mitigated 0.5x damage once (weak-first)");

            // Repeat tick for Strong does not reapply damage
            List<SweepTickEvent> evsStrongRepeat = sweep.sweepAndResolve(
                    11L, strongId, strongId, 20L, 0,
                    sPrevBase, sPrevTip, sCurrBase, sCurrTip,
                    6.0, 1.0f, 3, false, false,
                    List.of(armedWeakForStrong), Integer.MAX_VALUE, powerHook, directHitHook);
            assertEquals(0, evsStrongRepeat.size(), "Strong repeat tick applies 0 duplicate hits");
            assertEquals(defWeak0 - 3.0, rt.defenseService().getDefense(weakId), 0.05,
                    "Weak defense stays at single 0.5x hit");

            // 1b. Direct BladeSweepEngine: Strong sweeps first, Weak sweeps second
            sweep.clearEpisodeState();
            clashCalls[0] = 0;
            UUID weak2 = UUID.randomUUID();
            UUID strong2 = UUID.randomUUID();
            rt.profileService().createOrLoad(weak2);
            rt.profileService().createOrLoad(strong2);
            double defWeak2 = rt.defenseService().getDefense(weak2);
            double defStrong2 = rt.defenseService().getDefense(strong2);
            ArticulatedTargetVolume bodyWeak2 = ArticulatedTargetVolume.fromFallbackAabb(
                    weak2, 0.0, 0.0, 0.0, 0.30f, 1.80f);
            ArticulatedTargetVolume bodyStrong2 = ArticulatedTargetVolume.fromFallbackAabb(
                    strong2, 0.0, 0.0, 1.4, 0.30f, 1.80f);
            ArticulatedTargetVolume armedStrong2ForWeak2 = new ArticulatedTargetVolume(
                    strong2, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    bodyStrong2.broadphaseAabb(), bodyStrong2.bodyParts(),
                    true, 22L, sPrevBase, sPrevTip, sCurrBase, sCurrTip, 3, false);
            ArticulatedTargetVolume armedWeak2ForStrong2 = new ArticulatedTargetVolume(
                    weak2, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    bodyWeak2.broadphaseAabb(), bodyWeak2.bodyParts(),
                    true, 21L, wPrevBase, wPrevTip, wCurrBase, wCurrTip, 0, false);

            com.isekai.rpg.combat.sweep.BladeClashHook powerHook2 = ctx -> {
                clashCalls[0]++;
                if (ctx.attackerId().equals(weak2)) {
                    return new BladeClashOutcome(true, true, true, false, 0.5, "POWER_OVERWHELM");
                }
                return new BladeClashOutcome(true, false, false, true, 0.5, "POWER_OVERWHELM");
            };

            List<SweepTickEvent> evsStrongFirst = sweep.sweepAndResolve(
                    20L, strong2, strong2, 22L, 0,
                    sPrevBase, sPrevTip, sCurrBase, sCurrTip,
                    6.0, 1.0f, 3, false, false,
                    List.of(armedWeak2ForStrong2), Integer.MAX_VALUE, powerHook2, directHitHook);
            List<SweepTickEvent> evsWeakSecond = sweep.sweepAndResolve(
                    20L, weak2, weak2, 21L, 0,
                    wPrevBase, wPrevTip, wCurrBase, wCurrTip,
                    6.0, 1.0f, 0, false, false,
                    List.of(armedStrong2ForWeak2), Integer.MAX_VALUE, powerHook2, directHitHook);

            assertEquals(1, clashCalls[0], "POWER_OVERWHELM hook called once (strong-first)");
            assertEquals(2, evsStrongFirst.size(), "Strong-first emits clash + 0.5x body hit");
            assertEquals(1, evsWeakSecond.size(), "Weak-second emits mirrored clash only (body blocked)");
            assertTrue(evsWeakSecond.get(0).clashOutcome().attackerStopped()
                    && !evsWeakSecond.get(0).clashOutcome().defenderStopped()
                    && evsWeakSecond.get(0).clashOutcome().blocksBodyPenetration(),
                    "Weak-second receives mirrored stop + block outcome");
            assertEquals(defStrong2, rt.defenseService().getDefense(strong2), 1e-6,
                    "Strong side took 0 damage (strong-first)");
            assertEquals(defWeak2 - 3.0, rt.defenseService().getDefense(weak2), 0.05,
                    "Weak side took 0.5x mitigated damage once (strong-first)");

            // 2. End-to-end CombatEngineService: both weak-first and strong-first
            CombatEngineService engine = new CombatEngineService(
                    rt.profileService(),
                    new CombatStatService(rt.profileService()),
                    new GearStaminaService(),
                    new CombatMovementService(),
                    new CombatStateService(),
                    new SkillRegistry(),
                    new BladeSweepEngine(),
                    router,
                    resolver
            );
            for (int order = 0; order < 2; order++) {
                UUID eWeak = UUID.randomUUID();
                UUID eStrong = UUID.randomUUID();
                rt.profileService().createOrLoad(eWeak);
                rt.profileService().createOrLoad(eStrong);
                double ewDef0 = rt.defenseService().getDefense(eWeak);
                double esDef0 = rt.defenseService().getDefense(eStrong);

                engine.onEpisodeReset();
                clashCalls[0] = 0;
                engine.setClashHook(ctx -> {
                    clashCalls[0]++;
                    if (ctx.attackerId().equals(eWeak)) {
                        return new BladeClashOutcome(true, true, true, false, 0.5, "POWER_OVERWHELM");
                    }
                    return new BladeClashOutcome(true, false, false, true, 0.5, "POWER_OVERWHELM");
                });

                ActiveAttackState atkW = engine.processInputFrame(eWeak, new C2sInputFrame(
                        JointMotionSchema.SCHEMA_VERSION, 1 + order * 10, 40L, 40L, 1L, 0, 0, 0, 0, 0,
                        CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 40L, 1L);
                ActiveAttackState atkS = engine.processInputFrame(eStrong, new C2sInputFrame(
                        JointMotionSchema.SCHEMA_VERSION, 2 + order * 10, 40L, 40L, 1L, 0, 0, 0, 0, 0,
                        CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 40L, 1L);
                atkW.setClipTick(4.0f);
                atkS.setClipTick(4.0f);

                var poseW = com.isekai.combat.shared.joint.JointPoseEvaluator.evaluate(
                        SkeletonType.PLAYER, atkW.clipId(), com.isekai.combat.shared.joint.MotionPhase.ACTIVE,
                        atkW.clipTick(), 40L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
                var poseS = com.isekai.combat.shared.joint.JointPoseEvaluator.evaluate(
                        SkeletonType.PLAYER, atkS.clipId(), com.isekai.combat.shared.joint.MotionPhase.ACTIVE,
                        atkS.clipTick(), 40L, 0, 0, 1.0, 180f, 0f, 0f, 0f, null, null);

                ArticulatedTargetVolume eBodyW = ArticulatedTargetVolume.fromFallbackAabb(
                        eWeak, 0.0, 0.0, 0.0, 0.65f, 2.0f);
                ArticulatedTargetVolume eBodyS = ArticulatedTargetVolume.fromFallbackAabb(
                        eStrong, 0.0, 0.0, 1.0, 0.65f, 2.0f);

                ArticulatedTargetVolume volSForW = new ArticulatedTargetVolume(
                        eStrong, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        eBodyS.broadphaseAabb(), eBodyS.bodyParts(),
                        true, atkS.attackId(),
                        poseW.bladeBase(), poseW.bladeTip(), poseW.bladeBase(), poseW.bladeTip(), 3, false);
                ArticulatedTargetVolume volWForS = new ArticulatedTargetVolume(
                        eWeak, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        eBodyW.broadphaseAabb(), eBodyW.bodyParts(),
                        true, atkW.attackId(),
                        poseS.bladeBase(), poseS.bladeTip(), poseS.bladeBase(), poseS.bladeTip(), 0, false);

                if (order == 0) {
                    // Weak sweeps first -> stops immediately; Strong sweeps across ACTIVE ticks (even with hasActiveWeapon=false after weak stopped) -> hits once at 0.5x!
                    engine.stepActiveAttackSweep(eWeak, 40L, 0, 0, 0, 0f, 0f,
                            List.of(volSForW), Integer.MAX_VALUE, null);
                    assertTrue(engine.getActiveAttack(eWeak) == null, "Engine weak stopped on clash (weak-first)");
                    assertTrue(engine.getActiveAttack(eStrong) != null, "Engine strong stays active (weak-first)");
                    ArticulatedTargetVolume volWStoppedForS = new ArticulatedTargetVolume(
                            eWeak, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                            eBodyW.broadphaseAabb(), eBodyW.bodyParts(),
                            false, 0L, null, null, null, null, 0, false);
                    for (int t = 0; t < 3; t++) {
                        engine.stepActiveAttackSweep(eStrong, 40L + t, 0, 0, 1.0, 180f, 0f,
                                List.of(volWStoppedForS), Integer.MAX_VALUE, null);
                    }
                } else {
                    // Strong sweeps first -> cancels Weak & hits once at 0.5x across ACTIVE ticks; Weak sweeps second -> no-op
                    for (int t = 0; t < 3; t++) {
                        engine.stepActiveAttackSweep(eStrong, 40L + t, 0, 0, 1.0, 180f, 0f,
                                List.of(volWForS), Integer.MAX_VALUE, null);
                        if (t == 0) {
                            engine.stepActiveAttackSweep(eWeak, 40L, 0, 0, 0, 0f, 0f,
                                    List.of(volSForW), Integer.MAX_VALUE, null);
                        }
                    }
                }

                assertEquals(1, clashCalls[0], "Engine POWER_OVERWHELM hook called once (order=" + order + ")");
                assertTrue(engine.getActiveAttack(eWeak) == null, "Engine weak stopped (order=" + order + ")");
                assertTrue(engine.getActiveAttack(eStrong) != null, "Engine strong remains active (order=" + order + ")");
                assertEquals(esDef0, rt.defenseService().getDefense(eStrong), 1e-6,
                        "Engine strong took 0 damage (order=" + order + ")");
                assertEquals(ewDef0 - 3.0, rt.defenseService().getDefense(eWeak), 0.05,
                        "Engine weak took 0.5x mitigated damage once (order=" + order + ")");

                // Extra tick for strong side should NOT apply duplicate damage
                engine.stepActiveAttackSweep(eStrong, 43L, 0, 0, 1.0, 180f, 0f,
                        List.of(volWForS), Integer.MAX_VALUE, null);
                assertEquals(ewDef0 - 3.0, rt.defenseService().getDefense(eWeak), 0.05,
                        "Engine strong extra tick applies 0 duplicate damage (order=" + order + ")");
            }
        }
    }

    private static void testAsymmetricAndDistinctSessionIdClashes() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_sess_clash_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatResolverService resolver = (CombatResolverService) rt.combatService();
            DirectDamageRouter router = new DirectDamageRouter(
                    rt.defenseService(), rt.defaultDefenseService(), rt.profileService(), resolver);
            BladeSweepEngine sweep = new BladeSweepEngine();

            Vec3f aPrevBase = new Vec3f(-0.20f, 1.15f, 0.35f);
            Vec3f aPrevTip = new Vec3f(-0.20f, 1.15f, 0.95f);
            Vec3f aCurrBase = new Vec3f(0.20f, 1.15f, 0.45f);
            Vec3f aCurrTip = new Vec3f(0.20f, 1.15f, 1.35f);

            Vec3f bPrevBase = new Vec3f(0.20f, 1.15f, 1.05f);
            Vec3f bPrevTip = new Vec3f(0.20f, 1.15f, 0.45f);
            Vec3f bCurrBase = new Vec3f(-0.20f, 1.15f, 0.95f);
            Vec3f bCurrTip = new Vec3f(-0.20f, 1.15f, 0.05f);

            com.isekai.rpg.combat.sweep.HitResolutionHook directHitHook = ctx -> {
                var out = router.applyDedicatedHit(ctx.attackerId(), ctx.targetId(),
                        ctx.baseDamage() * ctx.clashOutcome().weakSideBodyDamageMultiplier(),
                        ctx.location(), ctx.armorGrade(), true, 0.0, null);
                return new BodyHitOutcome(out.defenseResult(), out.hpDamageApplied(), out.lethal(), "DIRECT");
            };

            // 1. EQUAL_CLASH with mixed (B self-session first, A sessionA != fA second) AND distinct (sessionA != sessionB)
            for (int mode = 0; mode < 3; mode++) {
                // mode 0: mixed -> B self-session first, A sessionA != fA second
                // mode 1: distinct -> A sessionA first, B sessionB second
                // mode 2: distinct -> B sessionB first, A sessionA second
                sweep.clearEpisodeState();
                UUID fA = UUID.randomUUID();
                UUID fB = UUID.randomUUID();
                UUID sessA = UUID.randomUUID();
                UUID sessB = (mode == 0) ? fB : UUID.randomUUID();
                rt.profileService().createOrLoad(fA);
                rt.profileService().createOrLoad(fB);
                double defInitA = rt.defenseService().getDefense(fA);
                double defInitB = rt.defenseService().getDefense(fB);

                ArticulatedTargetVolume bodyA = ArticulatedTargetVolume.fromFallbackAabb(fA, 0.0, 0.0, 0.0, 0.30f, 1.80f);
                ArticulatedTargetVolume bodyB = ArticulatedTargetVolume.fromFallbackAabb(fB, 0.0, 0.0, 1.4, 0.30f, 1.80f);
                ArticulatedTargetVolume armedBForA = new ArticulatedTargetVolume(
                        fB, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        bodyB.broadphaseAabb(), bodyB.bodyParts(),
                        true, 200L + mode * 10L, bPrevBase, bPrevTip, bCurrBase, bCurrTip, 1, false);
                ArticulatedTargetVolume armedAForB = new ArticulatedTargetVolume(
                        fA, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        bodyA.broadphaseAabb(), bodyA.bodyParts(),
                        true, 100L + mode * 10L, aPrevBase, aPrevTip, aCurrBase, aCurrTip, 1, false);

                long atkA = 100L + mode * 10L;
                long atkB = 200L + mode * 10L;
                int[] clashCalls = {0};
                com.isekai.rpg.combat.sweep.BladeClashHook equalHook = ctx -> {
                    clashCalls[0]++;
                    return new BladeClashOutcome(true, true, true, true, 0.0, "EQUAL_CLASH");
                };

                List<SweepTickEvent> evsA;
                List<SweepTickEvent> evsB;
                if (mode == 1) {
                    evsA = sweep.sweepAndResolve(10L, sessA, fA, atkA, 0,
                            aPrevBase, aPrevTip, aCurrBase, aCurrTip,
                            6.0, 1.0f, 1, false, false, List.of(armedBForA), Integer.MAX_VALUE, equalHook, directHitHook);
                    evsB = sweep.sweepAndResolve(10L, sessB, fB, atkB, 0,
                            bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                            6.0, 1.0f, 1, false, false, List.of(armedAForB), Integer.MAX_VALUE, equalHook, directHitHook);
                } else {
                    evsB = sweep.sweepAndResolve(10L, sessB, fB, atkB, 0,
                            bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                            6.0, 1.0f, 1, false, false, List.of(armedAForB), Integer.MAX_VALUE, equalHook, directHitHook);
                    evsA = sweep.sweepAndResolve(10L, sessA, fA, atkA, 0,
                            aPrevBase, aPrevTip, aCurrBase, aCurrTip,
                            6.0, 1.0f, 1, false, false, List.of(armedBForA), Integer.MAX_VALUE, equalHook, directHitHook);
                }

                assertEquals(1, clashCalls[0], "EQUAL_CLASH hook called once (mode=" + mode + ")");
                assertEquals(1, evsA.size(), "A emits 1 event (mode=" + mode + ")");
                assertEquals(1, evsB.size(), "B emits 1 event (mode=" + mode + ")");
                assertTrue(evsA.get(0).bladeClash(), "A event is bladeClash (mode=" + mode + ")");
                assertTrue(evsB.get(0).bladeClash(), "B event is bladeClash (mode=" + mode + ")");
                assertTrue(sweep.isClashBlocked(sessA, atkA, 0, fB), "A clash blocked (mode=" + mode + ")");
                assertTrue(sweep.isClashBlocked(sessB, atkB, 0, fA), "B clash blocked (mode=" + mode + ")");
                assertEquals(defInitA, rt.defenseService().getDefense(fA), 1e-6, "A took 0 body damage (mode=" + mode + ")");
                assertEquals(defInitB, rt.defenseService().getDefense(fB), 1e-6, "B took 0 body damage (mode=" + mode + ")");

                // Repeat tick emits nothing and deals 0 damage
                List<SweepTickEvent> repA = sweep.sweepAndResolve(11L, sessA, fA, atkA, 0,
                        aPrevBase, aPrevTip, aCurrBase, aCurrTip,
                        6.0, 1.0f, 1, false, false, List.of(armedBForA), Integer.MAX_VALUE, equalHook, directHitHook);
                List<SweepTickEvent> repB = sweep.sweepAndResolve(11L, sessB, fB, atkB, 0,
                        bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                        6.0, 1.0f, 1, false, false, List.of(armedAForB), Integer.MAX_VALUE, equalHook, directHitHook);
                assertEquals(0, repA.size(), "A repeat tick emits 0 (mode=" + mode + ")");
                assertEquals(0, repB.size(), "B repeat tick emits 0 (mode=" + mode + ")");
                assertEquals(defInitA, rt.defenseService().getDefense(fA), 1e-6, "A stays at 0 damage (mode=" + mode + ")");
                assertEquals(defInitB, rt.defenseService().getDefense(fB), 1e-6, "B stays at 0 damage (mode=" + mode + ")");
            }

            // 2. POWER_OVERWHELM with mixed (strong self-session first / weak self-session first)
            //    AND distinct (sessionW != sessionS) in both weak-first and strong-first orders
            for (int mode = 0; mode < 4; mode++) {
                // mode 0: mixed -> strong self-session first, weak sessionW != weakId second
                // mode 1: distinct -> weak sessionW first, strong sessionS second
                // mode 2: distinct -> strong sessionS first, weak sessionW second
                // mode 3: mixed -> weak self-session first, strong sessionS != strongId second
                sweep.clearEpisodeState();
                UUID weakId = UUID.randomUUID();
                UUID strongId = UUID.randomUUID();
                UUID sessW = (mode == 3) ? weakId : UUID.randomUUID();
                UUID sessS = (mode == 0) ? strongId : UUID.randomUUID();
                rt.profileService().createOrLoad(weakId);
                rt.profileService().createOrLoad(strongId);
                double defWeakInit = rt.defenseService().getDefense(weakId);
                double defStrongInit = rt.defenseService().getDefense(strongId);

                ArticulatedTargetVolume bodyW = ArticulatedTargetVolume.fromFallbackAabb(weakId, 0.0, 0.0, 0.0, 0.30f, 1.80f);
                ArticulatedTargetVolume bodyS = ArticulatedTargetVolume.fromFallbackAabb(strongId, 0.0, 0.0, 1.4, 0.30f, 1.80f);
                long atkW = 300L + mode * 10L;
                long atkS = 400L + mode * 10L;
                ArticulatedTargetVolume armedSForW = new ArticulatedTargetVolume(
                        strongId, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        bodyS.broadphaseAabb(), bodyS.bodyParts(),
                        true, atkS, bPrevBase, bPrevTip, bCurrBase, bCurrTip, 3, false);
                ArticulatedTargetVolume armedWForS = new ArticulatedTargetVolume(
                        weakId, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        bodyW.broadphaseAabb(), bodyW.bodyParts(),
                        true, atkW, aPrevBase, aPrevTip, aCurrBase, aCurrTip, 0, false);

                int[] clashCalls = {0};
                com.isekai.rpg.combat.sweep.BladeClashHook powerHook = ctx -> {
                    clashCalls[0]++;
                    if (ctx.attackerId().equals(weakId)) {
                        return new BladeClashOutcome(true, true, true, false, 0.5, "POWER_OVERWHELM");
                    }
                    return new BladeClashOutcome(true, false, false, true, 0.5, "POWER_OVERWHELM");
                };

                List<SweepTickEvent> evsW;
                List<SweepTickEvent> evsS;
                if (mode == 1 || mode == 3) {
                    evsW = sweep.sweepAndResolve(20L, sessW, weakId, atkW, 0,
                            aPrevBase, aPrevTip, aCurrBase, aCurrTip,
                            6.0, 1.0f, 0, false, false, List.of(armedSForW), Integer.MAX_VALUE, powerHook, directHitHook);
                    evsS = sweep.sweepAndResolve(20L, sessS, strongId, atkS, 0,
                            bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                            6.0, 1.0f, 3, false, false, List.of(armedWForS), Integer.MAX_VALUE, powerHook, directHitHook);
                } else {
                    evsS = sweep.sweepAndResolve(20L, sessS, strongId, atkS, 0,
                            bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                            6.0, 1.0f, 3, false, false, List.of(armedWForS), Integer.MAX_VALUE, powerHook, directHitHook);
                    evsW = sweep.sweepAndResolve(20L, sessW, weakId, atkW, 0,
                            aPrevBase, aPrevTip, aCurrBase, aCurrTip,
                            6.0, 1.0f, 0, false, false, List.of(armedSForW), Integer.MAX_VALUE, powerHook, directHitHook);
                }

                assertEquals(1, clashCalls[0], "POWER_OVERWHELM hook called once (mode=" + mode + ")");
                assertEquals(1, evsW.size(), "Weak side emits only clash event (mode=" + mode + ")");
                assertTrue(evsW.get(0).bladeClash(), "Weak side event is bladeClash (mode=" + mode + ")");
                assertTrue(sweep.isClashBlocked(sessW, atkW, 0, strongId), "Weak side blocked (mode=" + mode + ")");
                assertFalse(sweep.isClashBlocked(sessS, atkS, 0, weakId), "Strong side not blocked (mode=" + mode + ")");
                assertEquals(defStrongInit, rt.defenseService().getDefense(strongId), 1e-6,
                        "Strong side took 0 body damage (mode=" + mode + ")");
                assertEquals(2, evsS.size(), "Strong side emits clash + mitigated body hit (mode=" + mode + ")");
                assertTrue(evsS.get(0).bladeClash(), "Strong first event is bladeClash (mode=" + mode + ")");
                assertFalse(evsS.get(1).bladeClash(), "Strong second event is body hit (mode=" + mode + ")");
                assertEquals(defWeakInit - 3.0, rt.defenseService().getDefense(weakId), 0.05,
                        "Weak side took 0.5x mitigated damage once (mode=" + mode + ")");
            }

            // 3. clearEpisodeState clears clash block and emitted event tracking cleanly
            sweep.clearEpisodeState();
            UUID rA = UUID.randomUUID();
            UUID rB = UUID.randomUUID();
            UUID rSessA = UUID.randomUUID();
            UUID rSessB = UUID.randomUUID();
            assertFalse(sweep.isClashBlocked(rSessA, 901L, 0, rB), "Episode reset cleared clash blocks");
            ArticulatedTargetVolume rBodyA = ArticulatedTargetVolume.fromFallbackAabb(rA, 0.0, 0.0, 0.0, 0.30f, 1.80f);
            ArticulatedTargetVolume rBodyB = ArticulatedTargetVolume.fromFallbackAabb(rB, 0.0, 0.0, 1.4, 0.30f, 1.80f);
            ArticulatedTargetVolume rArmedB = new ArticulatedTargetVolume(
                    rB, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    rBodyB.broadphaseAabb(), rBodyB.bodyParts(),
                    true, 902L, bPrevBase, bPrevTip, bCurrBase, bCurrTip, 1, false);
            ArticulatedTargetVolume rArmedA = new ArticulatedTargetVolume(
                    rA, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    rBodyA.broadphaseAabb(), rBodyA.bodyParts(),
                    true, 901L, aPrevBase, aPrevTip, aCurrBase, aCurrTip, 1, false);
            int[] reCalls = {0};
            com.isekai.rpg.combat.sweep.BladeClashHook reHook = ctx -> {
                reCalls[0]++;
                return new BladeClashOutcome(true, true, true, true, 0.0, "EQUAL_CLASH");
            };
            List<SweepTickEvent> ep1B = sweep.sweepAndResolve(30L, rSessB, rB, 902L, 0,
                    bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                    6.0, 1.0f, 1, false, false, List.of(rArmedA), Integer.MAX_VALUE, reHook, directHitHook);
            List<SweepTickEvent> ep1A = sweep.sweepAndResolve(30L, rSessA, rA, 901L, 0,
                    aPrevBase, aPrevTip, aCurrBase, aCurrTip,
                    6.0, 1.0f, 1, false, false, List.of(rArmedB), Integer.MAX_VALUE, reHook, directHitHook);
            assertEquals(1, reCalls[0], "Episode 1 clash hook called once");
            assertEquals(1, ep1B.size(), "Episode 1 B emitted clash");
            assertEquals(1, ep1A.size(), "Episode 1 A emitted clash");
            assertTrue(sweep.isClashBlocked(rSessA, 901L, 0, rB), "Episode 1 A blocked");

            sweep.clearEpisodeState();
            assertFalse(sweep.isClashBlocked(rSessA, 901L, 0, rB), "After reset A no longer blocked");
            assertFalse(sweep.isClashBlocked(rSessB, 902L, 0, rA), "After reset B no longer blocked");
            List<SweepTickEvent> ep2B = sweep.sweepAndResolve(31L, rSessB, rB, 902L, 0,
                    bPrevBase, bPrevTip, bCurrBase, bCurrTip,
                    6.0, 1.0f, 1, false, false, List.of(rArmedA), Integer.MAX_VALUE, reHook, directHitHook);
            List<SweepTickEvent> ep2A = sweep.sweepAndResolve(31L, rSessA, rA, 901L, 0,
                    aPrevBase, aPrevTip, aCurrBase, aCurrTip,
                    6.0, 1.0f, 1, false, false, List.of(rArmedB), Integer.MAX_VALUE, reHook, directHitHook);
            assertEquals(2, reCalls[0], "Episode 2 re-invoked clash hook after clearEpisodeState");
            assertEquals(1, ep2B.size(), "Episode 2 B re-emitted clash");
            assertEquals(1, ep2A.size(), "Episode 2 A re-emitted clash");
        }
    }
}
