package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.pve.GolemCombatOptions.EvadeLateralBias;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pve.GolemCombatService.GolemSkillEvadeResult;
import com.isekai.rpg.combat.pve.TerrainSafetyProbe;
import com.isekai.rpg.combat.pve.TerrainSafetyProbe.ConfigurableTerrainProbe;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3c unit tests for D5:
 * - GolemSkillEvadeAI inspects ONLY ActiveAttackState.predictedBaseFormClipId() (CLIP_SKILL_CHOGOSOK_STRAIGHT)
 * - Under identical start position, facing, distance, stats, and skill initiation:
 *   - Base straight CHOGOSOK_SLASH triggers Golem lateral evade and misses cleanly
 *   - Control >= 16.0 curved derivative (selected within 0.5-1.0s gesture window) sweeps across
 *     the Golem's evaded destination and lands genuine BladeSweepEngine contact & damage.
 */
public final class M3cCurvedDerivativeCatchTest {

    private M3cCurvedDerivativeCatchTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3c.D5.identicalStartConditionsBaseMissesWhileCurvedDerivativeCatches",
                M3cCurvedDerivativeCatchTest::testIdenticalStartStraightMissesCurvedCatches);
        register(list, "M3c.D5.oppositeLateralBiasCaughtByCurvedLeftAndBlockedByWall",
                M3cCurvedDerivativeCatchTest::testOppositeLateralBiasAndWallBlock);
        return list;
    }

    private static void testIdenticalStartStraightMissesCurvedCatches() throws Exception {
        // Identical start conditions:
        // Player at (0, 81, 0), yaw=0 (+Z), Control >= 16.0, gesture window = 15t (0.75s)
        // Golem at (0, 81, 1.50), yaw=180 (-Z)
        Path dirA = TestAssertions.createTempDir("m3c_d5_straight_");
        Path dirB = TestAssertions.createTempDir("m3c_d5_curved_");

        List<SweepTickEvent> straightEvents;
        double straightDefRemaining;
        double straightGolemX;
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dirA)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            UUID playerId = UUID.randomUUID();
            UUID golemId = UUID.randomUUID();
            setupIdenticalFighters(rt, engine, golemSvc, playerId, golemId, EvadeLateralBias.LEFT_OF_ATTACKER);

            // Base form: player does NOT send lateral curve gesture (window expires or GESTURE_DEFAULT -> STRAIGHT)
            ActiveAttackState atk = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_DEFAULT, 0, 0), 10L, 1L);
            assertTrue(atk != null, "Skill started");
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, atk.predictedBaseFormClipId(),
                    "Predicted base form is CHOGOSOK_STRAIGHT");
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, atk.actualClipId(),
                    "Actual form is CHOGOSOK_STRAIGHT");

            GolemSkillEvadeResult evade = golemSvc.evaluateBaseFormDodgeAI(
                    golemId, playerId, atk, 0.0, 81.0, 0.0, 0.0f,
                    golemSvc.golemX(), golemSvc.golemY(), golemSvc.golemZ(),
                    TerrainSafetyProbe.flat(81.0), 11L);
            assertTrue(evade.evaded(), "Golem evaded predicted STRAIGHT corridor");
            straightGolemX = evade.newX();

            straightEvents = runSkillSweep(engine, playerId, golemId, evade.newX(), evade.newY(), evade.newZ(), 12L);
            straightDefRemaining = engine.targetDefenseRegistry().get(golemId).currentDefense();
            assertFalse(Files.exists(dirA.resolve("players").resolve(golemId + ".yml")),
                    "Zero mob YAML created in straight run");
        }

        List<SweepTickEvent> curvedEvents;
        double curvedDefRemaining;
        double curvedGolemX;
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dirB)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            UUID playerId = UUID.randomUUID();
            UUID golemId = UUID.randomUUID();
            setupIdenticalFighters(rt, engine, golemSvc, playerId, golemId, EvadeLateralBias.LEFT_OF_ATTACKER);

            // Start skill with GESTURE_NONE -> opens 15-tick (0.75s) gesture window
            ActiveAttackState atk = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_NONE, 0, 0), 10L, 1L);
            assertTrue(atk != null && atk.awaitingGesture(), "High Control opens 0.5-1.0s gesture window");

            // Golem AI evaluates BEFORE gesture commits, reading ONLY predictedBaseFormClipId()
            GolemSkillEvadeResult evade = golemSvc.evaluateBaseFormDodgeAI(
                    golemId, playerId, atk, 0.0, 81.0, 0.0, 0.0f,
                    golemSvc.golemX(), golemSvc.golemY(), golemSvc.golemZ(),
                    TerrainSafetyProbe.flat(81.0), 11L);
            assertTrue(evade.evaded(), "Golem evaded predicted STRAIGHT corridor identically");
            curvedGolemX = evade.newX();

            // Inside gesture window (tick 14), player inputs mouse yaw -12 deg -> commits CURVED_L (+X, attacker's LEFT)!
            engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 14L, 14L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_NONE, -12.0f, 0f, CombatChannelConstants.GESTURE_NONE, 0, 0), 14L, 1L);
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_L, atk.actualClipId(),
                    "Curved derivative CURVED_L committed");
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, atk.predictedBaseFormClipId(),
                    "predictedBaseFormClipId remained STRAIGHT");

            curvedEvents = runSkillSweep(engine, playerId, golemId, evade.newX(), evade.newY(), evade.newZ(), 15L);
            curvedDefRemaining = engine.targetDefenseRegistry().get(golemId).currentDefense();
            assertFalse(Files.exists(dirB.resolve("players").resolve(golemId + ".yml")),
                    "Zero mob YAML created in curved run");
        }

        assertEquals(straightGolemX, curvedGolemX, 1e-6,
                "Golem executed identical lateral evade under identical start conditions");
        assertTrue(straightEvents.stream().noneMatch(e -> !e.bladeClash()),
                "Straight CHOGOSOK_SLASH missed the evaded Golem cleanly");
        assertEquals(120.0, straightDefRemaining, 1e-6,
                "Straight CHOGOSOK_SLASH dealt 0 defense damage to evaded Golem");
        assertTrue(curvedEvents.stream().anyMatch(e -> !e.bladeClash()),
                "Curved derivative CHOGOSOK_CURVED_L swept into evaded Golem and landed real contact");
        assertTrue(curvedDefRemaining < 120.0,
                "Curved derivative drained real Golem defense pool (" + curvedDefRemaining + " < 120.0)");
    }

    private static void testOppositeLateralBiasAndWallBlock() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d5_left_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            UUID playerId = UUID.randomUUID();
            UUID golemId = UUID.randomUUID();
            setupIdenticalFighters(rt, engine, golemSvc, playerId, golemId, EvadeLateralBias.RIGHT_OF_ATTACKER);

            // 1. Golem evades to -X (right of attacker at yaw=0); CURVED_R catches it!
            ActiveAttackState atk = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_RIGHT, 0, 0), 10L, 1L);
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_R, atk.actualClipId(), "CURVED_R committed");
            GolemSkillEvadeResult evade = golemSvc.evaluateBaseFormDodgeAI(
                    golemId, playerId, atk, 0.0, 81.0, 0.0, 0.0f,
                    0.0, 81.0, 1.50, TerrainSafetyProbe.flat(81.0), 11L);
            assertTrue(evade.evaded() && evade.newX() < -1.0, "Golem evaded to -X");
            List<SweepTickEvent> events = runSkillSweep(engine, playerId, golemId, evade.newX(), evade.newY(), evade.newZ(), 12L);
            assertTrue(events.stream().anyMatch(e -> !e.bladeClash()),
                    "CURVED_R caught Golem on -X evade trajectory");

            // 2. If BOTH lateral sides are walled in, Golem evade AI respects TerrainSafetyProbe and stays put
            engine.onEpisodeReset();
            golemSvc.registerGolem(golemId, 0.0, 81.0, 1.50, 180.0f);
            ConfigurableTerrainProbe narrowCorridor = new ConfigurableTerrainProbe(81.0)
                    .addWall(-1.8, 81.0, -5.0, -0.8, 84.0, 5.0)
                    .addWall(0.8, 81.0, -5.0, 1.8, 84.0, 5.0);
            ActiveAttackState atk2 = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 30L, 30L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_DEFAULT, 0, 0), 30L, 1L);
            GolemSkillEvadeResult blocked = golemSvc.evaluateBaseFormDodgeAI(
                    golemId, playerId, atk2, 0.0, 81.0, 0.0, 0.0f,
                    0.0, 81.0, 1.50, narrowCorridor, 31L);
            assertFalse(blocked.evaded(), "Golem cannot evade laterally through corridor walls");
        }
    }

    private static void setupIdenticalFighters(
            IsekaiRpgRuntime rt,
            CombatEngineService engine,
            GolemCombatService golemSvc,
            UUID playerId,
            UUID golemId,
            EvadeLateralBias bias
    ) {
        rt.profileService().createOrLoad(playerId);
        engine.statService().setTrialBaseStat(playerId, CombatStatType.DEX, 22.0); // Control >= 16.0
        engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 16.0);
        engine.skillRegistry().setGestureWindowTicks(playerId, 15);
        engine.recordWorldPosition(playerId, 0.0, 81.0, 0.0);

        golemSvc.options().setEvadeLateralBias(bias);
        golemSvc.registerGolem(golemId, 0.0, 81.0, 1.50, 180.0f);
    }

    private static List<SweepTickEvent> runSkillSweep(
            CombatEngineService engine,
            UUID playerId,
            UUID golemId,
            double gx, double gy, double gz,
            long startTick
    ) {
        List<SweepTickEvent> all = new ArrayList<>();
        for (int t = 0; t < 20 && engine.getActiveAttack(playerId) != null; t++) {
            JointPoseSample gSample = JointPoseEvaluator.evaluate(
                    SkeletonType.HAMLET_IRON_GOLEM, JointPoseEvaluator.CLIP_IDLE_STANCE,
                    MotionPhase.RECOVERY, 0f, startTick + t,
                    gx, gy, gz, 180.0f, 0.0f, 0f, 0f, null, null);
            ArticulatedTargetVolume gVol = ArticulatedTargetVolume.fromPoseSample(
                    golemId, gSample, ArmorGrade.HEAVY, true,
                    false, 0L, null, null, null, null, 0, false);
            all.addAll(engine.stepActiveAttackSweep(
                    playerId, SkeletonType.PLAYER, startTick + t,
                    0.0, 81.0, 0.0, 0.0f, 0.0f,
                    List.of(gVol), Integer.MAX_VALUE, null));
        }
        return all;
    }
}
