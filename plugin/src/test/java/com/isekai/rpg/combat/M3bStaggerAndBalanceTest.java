package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sHandshake;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sLockonQuery;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cLockonResult;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.movement.CombatMovementState.Posture;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.CombatMessengerService.InputValidationResult;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.entity.EndgameService;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3b unit tests for Features C4 & C5:
 * - C4: Stagger accumulation, VIT-governed decay below threshold, Critical Stagger immediate cancellation of
 *   active swings/skills, ~0.2s gear buffers, movement roll/dash, and pendingEarlyInputs; blocks draw/attack/
 *   thrust/skill/deflect/roll/dash/jump/gears; ALLOWS item use; S2cCombatSnapshot stagger fields & flag;
 *   circle end / episodeGenId reset vs PvE interruption preservation
 * - C5: Equal-stamina benchmark comparing AGI+Speed Gear vs STR+Power Gear against soft direct-HP target (Slime)
 *   vs armored hard-shelled target (HAMLET_IRON_GOLEM)
 */
public final class M3bStaggerAndBalanceTest {

    private M3bStaggerAndBalanceTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3b.C4.staggerVitDecayCriticalCancelBlocksCombatAllowsItemAndResets",
                M3bStaggerAndBalanceTest::testStaggerDecayCriticalLockItemAndResets);
        register(list, "M3b.C5.equalStaminaSoftVsArmoredAgiVsStrBalance",
                M3bStaggerAndBalanceTest::testEqualStaminaSoftVsArmoredBalance);
        return list;
    }

    private static void testStaggerDecayCriticalLockItemAndResets() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c4_stagger_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            StaggerService stagger = engine.staggerService();
            List<S2cCombatVfxEvent> vfxEvents = new ArrayList<>();
            engine.setVfxEventSink(vfxEvents::add);

            // 1. VIT-governed stagger decay below threshold
            UUID lowVit = UUID.randomUUID();
            UUID highVit = UUID.randomUUID();
            rt.profileService().createOrLoad(lowVit);
            rt.profileService().createOrLoad(highVit);
            engine.statService().setTrialBaseStat(lowVit, CombatStatType.VIT, 10.0);
            engine.statService().setTrialBaseStat(highVit, CombatStatType.VIT, 30.0);

            stagger.accumulateFromHit(lowVit, 10.0, 0, false, false, false,
                    CombatStatSnapshot.baseline(), engine.statService().snapshot(lowVit), ArmorGrade.NONE_SHIRT, 1.0, 1L);
            stagger.accumulateFromHit(highVit, 10.0, 0, false, false, false,
                    CombatStatSnapshot.baseline(), engine.statService().snapshot(highVit), ArmorGrade.NONE_SHIRT, 1.0, 1L);
            double initLow = stagger.getStagger(lowVit);
            double initHigh = stagger.getStagger(highVit);
            assertEquals(initLow, initHigh, 1e-6, "Equal initial stagger before decay");

            for (long t = 2L; t <= 22L; t++) {
                stagger.tickEntity(lowVit, engine.statService().snapshot(lowVit), t);
                stagger.tickEntity(highVit, engine.statService().snapshot(highVit), t);
            }
            assertTrue(stagger.getStagger(highVit) < stagger.getStagger(lowVit),
                    "Higher VIT decays stagger faster below threshold");

            // 2. Reaching Critical Stagger immediately cancels active attack, 0.2s gear buffer, dash, and pendingEarlyInputs
            UUID victim = UUID.randomUUID();
            UUID attacker = UUID.randomUUID();
            rt.profileService().createOrLoad(victim);
            rt.profileService().createOrLoad(attacker);
            engine.statService().setTrialBaseStat(victim, CombatStatType.AGI, 22.0);
            engine.statService().setTrialBaseStat(victim, CombatStatType.STR, 22.0);
            engine.statService().setTrialBaseStat(attacker, CombatStatType.STR, 28.0);
            engine.gearService().requestTargetGears(attacker, 0, 3, false, false, 1L,
                    engine.statService().snapshot(attacker), 30L);

            msg.setCurrentServerTick(30L);
            msg.handleHandshake(victim, new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "0.2.0", JointMotionSchema.JOINT_LAYOUT_HASH));

            // Victim starts active slash + queues 0.2s gear buffer + queues early input frame
            ActiveAttackState victimAtk = engine.processInputFrame(victim, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 30L, 30L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 30L, 1L);
            assertTrue(victimAtk != null, "Victim slash started");
            engine.processInputFrame(victim, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 30L, 30L, 1L, 0, 0, 0, 2, 2,
                    CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 30L, 1L);
            GearStaminaState vGear = engine.gearService().get(victim);
            assertTrue(vGear.hasBufferedInput(), "Victim has buffered gear before stagger");

            // Enqueue early input at estServerTick = 31
            InputValidationResult earlyVal = msg.validateInputFrame(victim, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 30L, 31L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_THRUST, 0f, 0f, 0, 0, 0));
            assertTrue(earlyVal.accepted(), "Early frame validated");
            proto.handleInputFrame(victim, earlyVal);

            // Trigger Critical Stagger via heavy power-loaded hit from attacker at tick 30
            boolean entered = stagger.accumulateFromHit(
                    victim, 25.0, 3, true, true, false,
                    engine.statService().snapshot(attacker),
                    engine.statService().snapshot(victim),
                    ArmorGrade.NONE_SHIRT, 1.0, 30L
            );
            assertTrue(entered && engine.isCriticallyStaggered(victim), "Victim entered Critical Stagger");
            assertTrue(engine.getActiveAttack(victim) == null, "Active attack immediately cancelled on Critical Stagger");
            assertFalse(vGear.hasBufferedInput(), "0.2s gear buffer immediately cleared on Critical Stagger");
            assertTrue(vfxEvents.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_CRITICAL_STAGGER
                            && victim.equals(e.targetUuid())),
                    "VFX_CRITICAL_STAGGER emitted");

            // Advance to tick 31 and drain pendingEarlyInputs: queued thrust MUST NOT execute!
            msg.setCurrentServerTick(31L);
            proto.drainPendingEarlyInputs(31L);
            assertTrue(engine.getActiveAttack(victim) == null, "Pending early input purged on Critical Stagger");

            // Snapshot carries real stagger, staggerThresh, and SNAP_FLAG_CRITICAL_STAGGER
            S2cCombatSnapshot snap = engine.buildCombatSnapshot(victim, 31L, 3, 1L);
            assertTrue((snap.flags() & CombatChannelConstants.SNAP_FLAG_CRITICAL_STAGGER) != 0,
                    "SNAP_FLAG_CRITICAL_STAGGER set in S2cCombatSnapshot");
            assertEquals(100f, snap.stagger(), 1e-4f, "Snapshot carries real stagger value");
            assertEquals(100f, snap.staggerThresh(), 1e-4f, "Snapshot carries stagger threshold");

            // Critical Stagger blocks draw/sheathe, attack, thrust, skill, deflect, roll, dash, jump, gear changes
            assertTrue(engine.processInputFrame(victim, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 4, 31L, 31L, 1L,
                    CombatChannelConstants.MOVE_MASK_JUMP, CombatChannelConstants.DASH_FORWARD, 2, 1, 1,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0,
                    CombatChannelConstants.IN_FLAG_SHEATHE | CombatChannelConstants.IN_FLAG_ROLL, 0),
                    31L, 1L) == null, "All combat/movement actions blocked while critically staggered");
            assertEquals(Posture.GROUNDED, engine.movementService().getOrCreate(victim).posture(),
                    "Dash/roll/jump did not start while critically staggered");
            assertEquals(0, vGear.speedGear(), "Gear change blocked while critically staggered");
            assertEquals(CombatStateService.CombatMode.DRAWN, engine.combatStateService().getOrCreate(victim).mode(),
                    "Sheathe command blocked while critically staggered");

            S2cLockonResult lockonBlocked = proto.handleLockonQuery(victim, new C2sLockonQuery(
                    JointMotionSchema.SCHEMA_VERSION, 1, 1L, null, 0f, 0f, 12.0f));
            assertFalse(lockonBlocked.accepted(), "Lock-on rejected while critically staggered");
            assertEquals(CombatChannelConstants.REJECT_STAGGERED, lockonBlocked.rejectReason(), "REJECT_STAGGERED");

            // 3. Item use remains explicitly ALLOWED during Critical Stagger
            assertTrue(stagger.canUseItem(victim), "StaggerService.canUseItem returns true during Critical Stagger");
            CombatListener listener = new CombatListener(
                    rt.profileService(), rt.defaultDefenseService(), (EndgameService) rt.endgameService(),
                    engine::isDedicatedCombatActive);
            assertTrue(listener.isItemUseAllowed(victim), "CombatListener allows item use during Critical Stagger");

            // 4. PvE interruption preserves stagger; circle end & episodeGenId reset clear stagger
            stagger.onPvpInterruptedByPve(victim);
            assertTrue(engine.isCriticallyStaggered(victim), "PvE interruption preserves stagger");
            engine.onCircleEnd(victim);
            assertFalse(engine.isCriticallyStaggered(victim), "Circle end resets stagger");
            assertEquals(0.0, stagger.getStagger(victim), 1e-9, "Circle end resets gauge to 0");

            stagger.accumulateFromHit(victim, 25.0, 3, true, true, false,
                    engine.statService().snapshot(attacker),
                    engine.statService().snapshot(victim),
                    ArmorGrade.NONE_SHIRT, 1.0, 32L);
            assertTrue(engine.isCriticallyStaggered(victim), "Re-staggered before episode reset");
            proto.onEpisodeReset(2L);
            assertFalse(engine.isCriticallyStaggered(victim), "Episode reset clears stagger");
        }
    }

    private static void testEqualStaminaSoftVsArmoredBalance() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c5_balance_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            TargetDefenseRegistry targetReg = engine.targetDefenseRegistry();

            // Equal VIT=10 (maxStamina=100) for both builds; equal stamina budget spent
            UUID agiBuild = UUID.randomUUID();
            UUID strBuild = UUID.randomUUID();
            rt.profileService().createOrLoad(agiBuild);
            rt.profileService().createOrLoad(strBuild);
            engine.statService().setTrialBaseStat(agiBuild, CombatStatType.AGI, 24.0);
            engine.statService().setTrialBaseStat(agiBuild, CombatStatType.STR, 10.0);
            engine.statService().setTrialBaseStat(strBuild, CombatStatType.STR, 24.0);
            engine.statService().setTrialBaseStat(strBuild, CombatStatType.AGI, 10.0);

            // Simulate equal stamina expenditure (e.g. 40.0 stamina spent per fighter) on:
            //   (A) Soft direct-HP Slime (no defense pool, NONE_SHIRT, shellHardness=0.0)
            //   (B) Armored Iron Golem (hasDefensePool=true, HEAVY, shellHardness=0.45)
            double softDmgByAgi = simulateEqualStaminaSwings(engine, agiBuild, 2, 0, 40.0, false, targetReg);
            double softDmgByStr = simulateEqualStaminaSwings(engine, strBuild, 0, 3, 40.0, false, targetReg);
            assertTrue(softDmgByAgi > softDmgByStr * 1.25,
                    "Equal stamina vs Soft Slime: AGI+SpeedGear (" + softDmgByAgi
                            + ") outperforms STR+PowerGear (" + softDmgByStr + ")");

            double armoredDrainByAgi = simulateEqualStaminaSwings(engine, agiBuild, 2, 0, 40.0, true, targetReg);
            double armoredDrainByStr = simulateEqualStaminaSwings(engine, strBuild, 0, 3, 40.0, true, targetReg);
            assertTrue(armoredDrainByStr > armoredDrainByAgi * 1.25,
                    "Equal stamina vs Armored Golem: STR+PowerGear (" + armoredDrainByStr
                            + ") outperforms AGI+SpeedGear (" + armoredDrainByAgi + ")");
        }
    }

    private static double simulateEqualStaminaSwings(
            CombatEngineService engine,
            UUID attackerId,
            int speedGear,
            int powerGear,
            double staminaBudget,
            boolean armoredGolemTarget,
            TargetDefenseRegistry targetReg
    ) {
        engine.onEpisodeReset();
        var stats = engine.statService().snapshot(attackerId);
        engine.gearService().resetStaminaFull(attackerId, stats);
        engine.gearService().requestTargetGears(attackerId, speedGear, powerGear, false, false, 1L, stats, 1L);

        UUID targetId = UUID.randomUUID();
        if (armoredGolemTarget) {
            targetReg.register(TargetCombatProfile.ironGolem(targetId, 500.0, 0.45, 0x03));
        } else {
            targetReg.register(TargetCombatProfile.softDirectHp(targetId));
        }

        double initDefense = armoredGolemTarget ? targetReg.get(targetId).currentDefense() : 0.0;
        double startStamina = 100.0;
        double minAllowedStamina = startStamina - staminaBudget;

        long tick = 2L;
        int seq = 1;
        double totalHpDmg = 0.0;

        while (engine.gearService().get(attackerId).stamina() > minAllowedStamina && tick < 2000L) {
            ActiveAttackState atk = engine.processInputFrame(attackerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, seq++, tick, tick, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), tick, 1L);
            if (atk == null) {
                break;
            }
            // Place target directly in front of the active slash arc for every tick of this swing
            ArticulatedTargetVolume vol = ArticulatedTargetVolume.fromFallbackAabb(
                    targetId,
                    armoredGolemTarget ? SkeletonType.HAMLET_IRON_GOLEM : SkeletonType.HUMANOID_OPPONENT,
                    armoredGolemTarget ? ArmorGrade.HEAVY : ArmorGrade.NONE_SHIRT,
                    armoredGolemTarget,
                    0.0, 0.0, 1.35, 0.45f, 1.80f
            );
            while (engine.getActiveAttack(attackerId) != null) {
                engine.tickEntityState(attackerId, tick, 1L, 0f);
                List<SweepTickEvent> evs = engine.stepActiveAttackSweep(
                        attackerId, tick, 0.0, 0.0, 0.0, 0f, 0f, List.of(vol), Integer.MAX_VALUE, null);
                for (SweepTickEvent ev : evs) {
                    if (!ev.bladeClash() && ev.bodyOutcome() != null) {
                        totalHpDmg += ev.bodyOutcome().hpDamageApplied();
                    }
                }
                tick++;
            }
        }
        if (armoredGolemTarget) {
            double drained = initDefense - targetReg.get(targetId).currentDefense();
            return drained + totalHpDmg;
        }
        return totalHpDmg;
    }
}
