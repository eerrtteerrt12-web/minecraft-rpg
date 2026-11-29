package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointId;
import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.JointTransform;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.ClockSyncFilter;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec;
import com.isekai.combat.shared.protocol.PoseReconciler;
import com.isekai.combat.shared.protocol.PoseReconciler.ReconcileStepResult;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sClockPing;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sHandshake;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.PoseEntityEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cClockPong;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cDebugBladeState;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cHandshakeAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPoseStream;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.CombatMessengerService.InputValidationResult;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService.SweepHitResult;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService.TargetVolume;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

public final class M1JointAndSyncTest {

    private M1JointAndSyncTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M1.Joint.elevenJointHierarchyAndSlashPhases", M1JointAndSyncTest::testElevenJointHierarchyAndPhases);
        register(list, "M1.Joint.pelvisOnlyRotationPropagatesToAllChildren", M1JointAndSyncTest::testPelvisRotationPropagation);
        register(list, "M1.Joint.wristOnlyRotationKeepsTorsoAndArmStationary", M1JointAndSyncTest::testWristOnlyPropagation);
        register(list, "M1.Protocol.codecRoundtripAll8PacketTypes", M1JointAndSyncTest::testCodecRoundtripAll8Packets);
        register(list, "M1.Sync.schemaMismatchRejectsCombatCleanly", M1JointAndSyncTest::testSchemaMismatchRejection);
        register(list, "M1.Sync.inputSeqDedupEpisodeAndTickWindowValidation", M1JointAndSyncTest::testInputSeqDedupAndTickWindow);
        register(list, "M1.Sweep.hitNearMissFastPassThroughAndIdempotency", M1JointAndSyncTest::testSweptBladeHitNearMissFastPassAndIdempotency);
        register(list, "M1.Sweep.twoOverlappingTargetsHitAcrossActiveTicksWithoutDuplicate", M1JointAndSyncTest::testTwoOverlappingTargetsHitWithoutDuplicate);
        register(list, "M1.Reconcile.boundedConvergenceWithinThreeUpdates", M1JointAndSyncTest::testBoundedReconciliationWithinThreeUpdates);
        register(list, "M1.Reconcile.nonFiniteInputsAndCancelledPhaseHandledCleanly", M1JointAndSyncTest::testReconcileNonFiniteAndCancelledPhase);
        register(list, "M1.Protocol.poseStreamLimitAndTrailingBytesRejected", M1JointAndSyncTest::testPoseStreamLimitAndTrailingBytes);
        register(list, "M1.Hardening.nonFiniteQuaternionAndNanSweepGuarded", M1JointAndSyncTest::testNonFiniteQuatAndNanSweep);
        register(list, "M1.Sync.seqWrapAndNegativeSeqHandledCleanly", M1JointAndSyncTest::testSeqWrapAndNegativeSeq);
        register(list, "M1.Sync.clockFilterImmuneToTickQuantizationGcBurstsAndPhaseLock", M1JointAndSyncTest::testClockFilterImmuneToTickQuantizationGcBurstsAndPhaseLock);
        register(list, "M1.ModuleHook.combatSyncDiscoveredByServiceLoader", M1JointAndSyncTest::testServiceLoaderCombatSync);
        return list;
    }

    private static void testElevenJointHierarchyAndPhases() {
        assertEquals(11, JointId.COUNT, "Must define exactly 11 joints");
        assertTrue(JointId.PELVIS.parent() == null, "PELVIS is root");
        assertTrue(JointId.WEAPON_TIP.parent() == JointId.WEAPON_BASE, "WEAPON_TIP parent is WEAPON_BASE");

        JointPoseSample prep = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ,
                null, 2.0f, 10L, 100.0, 81.0, 200.0, 0.0f, 0.0f, 0.0f, 0.0f);
        assertTrue(prep.phase() == MotionPhase.PREP, "tick 2.0 is PREP");

        JointPoseSample active = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ,
                null, 6.0f, 14L, 100.0, 81.0, 200.0, 0.0f, 0.0f, 0.0f, 0.0f);
        assertTrue(active.phase() == MotionPhase.ACTIVE, "tick 6.0 is ACTIVE");

        JointPoseSample recovery = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ,
                null, 10.0f, 18L, 100.0, 81.0, 200.0, 0.0f, 0.0f, 0.0f, 0.0f);
        assertTrue(recovery.phase() == MotionPhase.RECOVERY, "tick 10.0 is RECOVERY");

        float bladeLen = active.bladeBase().distanceTo(active.bladeTip());
        assertEquals(1.05f, bladeLen, 1e-3f, "Canonical blade length preserved under FK");
    }

    private static void testPelvisRotationPropagation() {
        JointPoseSample base = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, JointPoseEvaluator.CLIP_IDLE_STANCE,
                MotionPhase.RECOVERY, 0.0f, 1L, 0.0, 0.0, 0.0, 0.0f, 0.0f, 0.0f, 0.0f);
        JointTransform pelvisRot = JointTransform.fromEulerDeg(0f, 0f, 0f, 0f, 45f, 0f);
        JointPoseSample rotated = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, JointPoseEvaluator.CLIP_IDLE_STANCE,
                MotionPhase.RECOVERY, 0.0f, 1L, 0.0, 0.0, 0.0, 0.0f, 0.0f, 0.0f, 0.0f,
                new float[]{pelvisRot.qx(), pelvisRot.qy(), pelvisRot.qz(), pelvisRot.qw()}, null);

        // PELVIS origin unchanged, TORSO/HEAD stay on Y axis, but arms, legs, wrists, and blade rotate around Y
        assertEquals(0.0f, base.worldPosition(JointId.PELVIS).distanceTo(rotated.worldPosition(JointId.PELVIS)), 1e-4f, "PELVIS pivot stationary");
        assertTrue(base.worldPosition(JointId.RIGHT_ARM).distanceTo(rotated.worldPosition(JointId.RIGHT_ARM)) > 0.20f, "RIGHT_ARM rotated with PELVIS");
        assertTrue(base.worldPosition(JointId.LEFT_LEG).distanceTo(rotated.worldPosition(JointId.LEFT_LEG)) > 0.08f, "LEFT_LEG rotated with PELVIS");
        assertTrue(base.bladeTip().distanceTo(rotated.bladeTip()) > 0.40f, "WEAPON_TIP rotated with PELVIS");
    }

    private static void testWristOnlyPropagation() {
        JointPoseSample base = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, JointPoseEvaluator.CLIP_IDLE_STANCE,
                MotionPhase.RECOVERY, 0.0f, 1L, 0.0, 0.0, 0.0, 0.0f, 0.0f, 0.0f, 0.0f);
        JointTransform wristRot = JointTransform.fromEulerDeg(0f, 0f, 0f, 0f, 60f, 0f);
        JointPoseSample rotated = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, JointPoseEvaluator.CLIP_IDLE_STANCE,
                MotionPhase.RECOVERY, 0.0f, 1L, 0.0, 0.0, 0.0, 0.0f, 0.0f, 0.0f, 0.0f,
                null, new float[]{wristRot.qx(), wristRot.qy(), wristRot.qz(), wristRot.qw()});

        for (JointId fixed : new JointId[]{
                JointId.PELVIS, JointId.TORSO, JointId.HEAD,
                JointId.LEFT_ARM, JointId.RIGHT_ARM, JointId.LEFT_WRIST,
                JointId.RIGHT_WRIST, JointId.LEFT_LEG, JointId.RIGHT_LEG
        }) {
            assertEquals(0.0f, base.worldPosition(fixed).distanceTo(rotated.worldPosition(fixed)), 1e-5f,
                    fixed.name() + " must remain stationary under RIGHT_WRIST-only override");
        }
        assertTrue(base.bladeBase().distanceTo(rotated.bladeBase()) > 0.05f, "WEAPON_BASE rotates with RIGHT_WRIST");
        assertTrue(base.bladeTip().distanceTo(rotated.bladeTip()) > 0.50f, "WEAPON_TIP rotates with RIGHT_WRIST");
    }

    private static void testCodecRoundtripAll8Packets() {
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        List<CombatPacketCodec.CombatPacket> packets = List.of(
                new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "0.1.0", JointMotionSchema.JOINT_LAYOUT_HASH),
                new C2sClockPing(JointMotionSchema.SCHEMA_VERSION, 7, 123456789L, 42L),
                new C2sInputFrame(JointMotionSchema.SCHEMA_VERSION, 11, 50L, 52L, 1L, 0x05, 1, 2, 1, -1, 1, 12.5f, -3.25f, 2, 1, 0x1234),
                new S2cHandshakeAck(JointMotionSchema.SCHEMA_VERSION, true, JointMotionSchema.JOINT_LAYOUT_HASH, 20, ""),
                new S2cClockPong(JointMotionSchema.SCHEMA_VERSION, 7, 123456789L, 53L, 987654321L),
                new S2cCombatSnapshot(JointMotionSchema.SCHEMA_VERSION, 53L, 11, 1L, 3, 82.5f, 100f, 2, 1, 3, 1, 4, 40f, 50f, 20f, 20f, 10f, 100f, 14f, 12.5f),
                new S2cPoseStream(JointMotionSchema.SCHEMA_VERSION, 53L, List.of(
                        new PoseEntityEntry(u1, SkeletonType.PLAYER, JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ, 5.5f, MotionPhase.ACTIVE,
                                780.5, 81.0, 650.5, -90f, 2f, 5f, -1f, 1, 2, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
                )),
                new S2cDebugBladeState(JointMotionSchema.SCHEMA_VERSION, 53L, 9L, 0, u2,
                        781.0f, 82.2f, 650.5f, 782.0f, 82.2f, 650.5f, 781.8f, 82.2f, 649.8f,
                        true, 781.9f, 82.2f, 650.4f, 53L, CombatChannelConstants.REJECT_NONE)
        );
        for (CombatPacketCodec.CombatPacket pkt : packets) {
            byte[] encoded = CombatPacketCodec.encode(pkt);
            CombatPacketCodec.CombatPacket decoded = CombatPacketCodec.decode(encoded);
            assertEquals(pkt, decoded, "Codec roundtrip exact equality for " + pkt.getClass().getSimpleName());
        }
    }

    private static void testSchemaMismatchRejection() {
        CombatMessengerService svc = new CombatMessengerService();
        UUID playerId = UUID.randomUUID();

        // Version mismatch
        S2cHandshakeAck badVerAck = svc.handleHandshake(playerId, new C2sHandshake(999, "bad-client", JointMotionSchema.JOINT_LAYOUT_HASH));
        assertFalse(badVerAck.accepted(), "Version 999 rejected");
        assertTrue(badVerAck.rejectReason().contains("SCHEMA_MISMATCH"), "Reject reason includes SCHEMA_MISMATCH");
        assertFalse(svc.isCombatEligible(playerId), "Mismatched player blocked from combat");

        InputValidationResult blocked = svc.validateInputFrame(playerId, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 1L, 0L, 1L, 0, 0, 0, 0, 0, 1, 0f, 0f, 0, 0, 0));
        assertFalse(blocked.accepted(), "Input frame blocked after schema mismatch");
        assertEquals(CombatChannelConstants.REJECT_SCHEMA_MISMATCH, blocked.rejectReason(), "Reject code SCHEMA_MISMATCH");

        // Layout hash mismatch
        UUID player2 = UUID.randomUUID();
        S2cHandshakeAck badHashAck = svc.handleHandshake(player2, new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "bad-hash", 0xDEADCAFEL));
        assertFalse(badHashAck.accepted(), "Corrupted layout hash rejected");
        assertFalse(svc.isCombatEligible(player2), "Hash-mismatched player blocked from combat");
    }

    private static void testInputSeqDedupAndTickWindow() {
        CombatMessengerService svc = new CombatMessengerService();
        svc.setCurrentServerTick(100L);
        UUID p = UUID.randomUUID();
        S2cHandshakeAck okAck = svc.handleHandshake(p, new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "0.1.0", JointMotionSchema.JOINT_LAYOUT_HASH));
        assertTrue(okAck.accepted(), "Valid handshake accepted");

        // Valid seq=1
        InputValidationResult r1 = svc.validateInputFrame(p, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 100L, 100L, 1L, 0, 0, 0, 0, 0, 1, 0f, 0f, 0, 0, 0));
        assertTrue(r1.accepted(), "Seq 1 accepted");

        // Duplicate seq=1
        InputValidationResult dup = svc.validateInputFrame(p, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 100L, 100L, 1L, 0, 0, 0, 0, 0, 1, 0f, 0f, 0, 0, 0));
        assertFalse(dup.accepted(), "Duplicate seq rejected");
        assertEquals(CombatChannelConstants.REJECT_DUPLICATE_OR_OLD_SEQ, dup.rejectReason(), "Duplicate seq code");

        // Late tick window
        InputValidationResult late = svc.validateInputFrame(p, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 2, 80L, 90L, 1L, 0, 0, 0, 0, 0, 1, 0f, 0f, 0, 0, 0));
        assertFalse(late.accepted(), "Late estServerTick rejected");
        assertEquals(CombatChannelConstants.REJECT_LATE_TICK_WINDOW, late.rejectReason(), "Late tick code");

        // Stale episode generation ID
        svc.incrementEpisodeGenId();
        InputValidationResult stale = svc.validateInputFrame(p, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 3, 100L, 100L, 1L, 0, 0, 0, 0, 0, 1, 0f, 0f, 0, 0, 0));
        assertFalse(stale.accepted(), "Stale episodeGenId rejected");
        assertEquals(CombatChannelConstants.REJECT_STALE_EPISODE, stale.rejectReason(), "Stale episode code");
    }

    private static void testSweptBladeHitNearMissFastPassAndIdempotency() throws Exception {
        // 1. Direct swept segment fast pass-through check:
        // Prev blade on right side of target (x=-0.8), Curr blade on left side of target (x=+0.8)
        // Neither discrete endpoint is inside target AABB [-0.3, +0.3], yet swept quad passes straight through it.
        UUID targetId = UUID.randomUUID();
        TargetVolume target = TargetVolume.standardHumanoid(targetId, 0.0, 0.0, 1.3);
        SweepHitResult passThrough = Stage2CombatPrototypeService.testSweptBladeVsAabb(
                new Vec3f(-0.4f, 1.0f, 0.6f), new Vec3f(-0.8f, 1.0f, 1.3f),
                new Vec3f(0.4f, 1.0f, 0.6f), new Vec3f(0.8f, 1.0f, 1.3f),
                target
        );
        assertTrue(passThrough.hit(), "Fast sweep pass-through must detect collision across interpolated substeps");

        // 2. 0.05-blk near-miss check: target at z=2.35 while blade sweeps z=1.95..2.00 (AABB minZ=2.05)
        TargetVolume nearMissTarget = TargetVolume.standardHumanoid(targetId, 0.0, 0.0, 2.35);
        SweepHitResult nearMiss = Stage2CombatPrototypeService.testSweptBladeVsAabb(
                new Vec3f(-0.4f, 1.0f, 1.0f), new Vec3f(-0.4f, 1.0f, 2.00f),
                new Vec3f(0.4f, 1.0f, 1.0f), new Vec3f(0.4f, 1.0f, 2.00f),
                nearMissTarget
        );
        assertFalse(nearMiss.hit(), "0.05-blk near-miss outside AABB must register 0 hits");

        // 3. Full multi-tick swing with idempotency check (0 duplicate damage/defense drain)
        Path dir = TestAssertions.createTempDir("m1_sweep_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            msg.setInputFrameHandler(proto::handleInputFrame);

            UUID attackerId = UUID.randomUUID();
            UUID victimId = UUID.randomUUID();
            rt.profileService().createOrLoad(attackerId);
            rt.profileService().createOrLoad(victimId);
            double initDef = rt.defenseService().getDefense(victimId);

            msg.handleHandshake(attackerId, new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "0.1.0", JointMotionSchema.JOINT_LAYOUT_HASH));
            InputValidationResult startRes = msg.validateInputFrame(attackerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0));
            proto.handleInputFrame(attackerId, startRes);

            TargetVolume victimVol = TargetVolume.standardHumanoid(victimId, 0.0, 0.0, 1.35);
            int contacts = 0;
            for (int t = 0; t <= 14; t++) {
                msg.setCurrentServerTick(t);
                S2cDebugBladeState dbg = proto.stepSwingHeadless(
                        attackerId, 0.0, 0.0, 0.0, 0.0f, 0.0f, List.of(victimVol), ArmorGrade.NONE_SHIRT);
                if (dbg != null && dbg.contactOccurred()) {
                    contacts++;
                }
            }
            assertEquals(1, contacts, "Single swing across multiple active ticks must apply exactly 1 hit");
            double afterDef = rt.defenseService().getDefense(victimId);
            assertTrue(afterDef < initDef, "Confirmed hit drained victim defense via UnifiedDefenseService");
            assertEquals(initDef - Stage2CombatPrototypeService.BASE_SLASH_DAMAGE, afterDef, 0.05,
                    "Defense drained exactly once (no duplicate damage)");
        }
    }

    private static void testTwoOverlappingTargetsHitWithoutDuplicate() throws Exception {
        Path dir = TestAssertions.createTempDir("m1_overlap_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            msg.setInputFrameHandler(proto::handleInputFrame);

            UUID attackerId = UUID.randomUUID();
            UUID targetA = UUID.randomUUID();
            UUID targetB = UUID.randomUUID();
            rt.profileService().createOrLoad(attackerId);
            rt.profileService().createOrLoad(targetA);
            rt.profileService().createOrLoad(targetB);
            double initDefA = rt.defenseService().getDefense(targetA);
            double initDefB = rt.defenseService().getDefense(targetB);

            msg.handleHandshake(attackerId, new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "0.1.0", JointMotionSchema.JOINT_LAYOUT_HASH));
            InputValidationResult startRes = msg.validateInputFrame(attackerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0));
            proto.handleInputFrame(attackerId, startRes);

            TargetVolume volA = TargetVolume.standardHumanoid(targetA, 0.0, 0.0, 1.35);
            TargetVolume volB = TargetVolume.standardHumanoid(targetB, 0.0, 0.0, 1.35);
            int contacts = 0;
            for (int t = 0; t <= 14; t++) {
                msg.setCurrentServerTick(t);
                S2cDebugBladeState dbg = proto.stepSwingHeadless(
                        attackerId, 0.0, 0.0, 0.0, 0.0f, 0.0f, List.of(volA, volB), ArmorGrade.NONE_SHIRT);
                if (dbg != null && dbg.contactOccurred()) {
                    contacts++;
                }
            }
            assertEquals(2, contacts, "Both overlapping targets must be hit across active ticks");
            assertEquals(initDefA - Stage2CombatPrototypeService.BASE_SLASH_DAMAGE, rt.defenseService().getDefense(targetA), 0.05,
                    "Target A drained exactly once");
            assertEquals(initDefB - Stage2CombatPrototypeService.BASE_SLASH_DAMAGE, rt.defenseService().getDefense(targetB), 0.05,
                    "Target B drained exactly once (not shadowed by Target A)");
        }
    }

    private static void testBoundedReconciliationWithinThreeUpdates() {
        String clip = JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ;
        // Inject +2.0-tick drift during ACTIVE phase (server=5.0, client=7.0)
        float clientTick = 7.0f;
        MotionPhase clientPhase = JointPoseEvaluator.phaseForClip(clip, clientTick);
        int rem = 0;
        int used = 0;

        for (int update = 1; update <= 3; update++) {
            float serverTick = 4.0f + update; // 5.0, 6.0, 7.0
            MotionPhase serverPhase = JointPoseEvaluator.phaseForClip(clip, serverTick);
            ReconcileStepResult step = PoseReconciler.onAuthoritativeUpdate(
                    clip, clientTick, clientPhase, serverTick, serverPhase, rem, used);
            clientTick = step.newClientClipTick();
            clientPhase = step.newPhase();
            rem = step.reconcileUpdatesRemaining();
            used = step.reconcileUpdatesUsed();
            if (update < 3) {
                // Simulate client tick advancing smoothly between updates
                clientTick = PoseReconciler.advanceClientClipTick(clip, clientTick);
                clientPhase = JointPoseEvaluator.phaseForClip(clip, clientTick);
            }
        }
        assertTrue(used >= 1 && used <= 3, "Reconciliation updates used must be in 1..3, got " + used);
        assertEquals(0, rem, "Reconciliation remaining must reset to 0 after convergence");

        JointPoseSample srvPose = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, clip, MotionPhase.ACTIVE, 7.0f, 100L, 0.0, 81.0, 0.0, 0f, 0f, 0f, 0f);
        JointPoseSample cliPose = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, clip, clientPhase, clientTick, 100L, 0.0, 81.0, 0.0, 0f, 0f, 0f, 0f);
        assertTrue(srvPose.bladeTip().distanceTo(cliPose.bladeTip()) < 0.15f,
                "Post-reconciliation blade tip delta must be < 0.15 blocks");
    }

    private static void testReconcileNonFiniteAndCancelledPhase() {
        String slash = JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ;

        // 1. advanceClientClipTick guards against NaN / +/-Infinity
        assertEquals(0.0f, PoseReconciler.advanceClientClipTick(JointPoseEvaluator.CLIP_IDLE_STANCE, Float.NaN), 1e-6f,
                "advanceClientClipTick(NaN) must sanitize to 0.0f");
        assertEquals(0.0f, PoseReconciler.advanceClientClipTick(slash, Float.POSITIVE_INFINITY), 1e-6f,
                "advanceClientClipTick(+Inf) must sanitize to 0.0f");
        assertEquals(0.0f, PoseReconciler.advanceClientClipTick(slash, Float.NEGATIVE_INFINITY), 1e-6f,
                "advanceClientClipTick(-Inf) must sanitize to 0.0f");

        // 2. onAuthoritativeUpdate rejects non-finite serverClipTick cleanly
        ReconcileStepResult badServerFromFinite = PoseReconciler.onAuthoritativeUpdate(
                slash, 5.0f, MotionPhase.ACTIVE, Float.NaN, MotionPhase.ACTIVE, 1, 2);
        assertEquals(5.0f, badServerFromFinite.newClientClipTick(), 1e-6f,
                "Bad server NaN tick preserves finite client tick");
        assertTrue(badServerFromFinite.newPhase() == MotionPhase.ACTIVE, "Preserves finite client phase");
        assertEquals(0, badServerFromFinite.reconcileUpdatesRemaining(), "Bad server tick resets remaining=0");
        assertEquals(0, badServerFromFinite.reconcileUpdatesUsed(), "Bad server tick resets used=0");
        assertFalse(badServerFromFinite.reconciledThisUpdate(), "Bad server tick sets reconciledThisUpdate=false");
        assertFalse(badServerFromFinite.converged(), "Bad server tick sets converged=false");

        ReconcileStepResult badBoth = PoseReconciler.onAuthoritativeUpdate(
                slash, Float.NaN, MotionPhase.PREP, Float.POSITIVE_INFINITY, MotionPhase.ACTIVE, 0, 0);
        assertEquals(0.0f, badBoth.newClientClipTick(), 1e-6f,
                "Bad server +Inf with NaN client sanitizes client tick to 0.0f");
        assertFalse(badBoth.reconciledThisUpdate(), "Bad server +Inf not reconciled");
        assertFalse(badBoth.converged(), "Bad server +Inf not converged");

        // 3. Non-finite clientClipTick with finite serverClipTick snaps immediately
        ReconcileStepResult badClientNan = PoseReconciler.onAuthoritativeUpdate(
                slash, Float.NaN, MotionPhase.PREP, 5.0f, MotionPhase.ACTIVE, 0, 0);
        assertEquals(5.0f, badClientNan.newClientClipTick(), 1e-6f, "NaN client snaps to finite serverClipTick");
        assertTrue(badClientNan.newPhase() == MotionPhase.ACTIVE, "NaN client snaps to serverPhase");
        assertEquals(0, badClientNan.reconcileUpdatesRemaining(), "NaN client snap remaining=0");
        assertEquals(1, badClientNan.reconcileUpdatesUsed(), "NaN client snap used=1");
        assertTrue(badClientNan.reconciledThisUpdate(), "NaN client snap reconciledThisUpdate=true");
        assertTrue(badClientNan.converged(), "NaN client snap converged=true");

        ReconcileStepResult badClientInf = PoseReconciler.onAuthoritativeUpdate(
                slash, Float.NEGATIVE_INFINITY, MotionPhase.PREP, 6.0f, MotionPhase.ACTIVE, 0, 0);
        assertEquals(6.0f, badClientInf.newClientClipTick(), 1e-6f, "-Inf client snaps to finite serverClipTick");
        assertTrue(badClientInf.converged(), "-Inf client snap converged=true");

        // 4. MotionPhase.CANCELLED converges within <= 3 updates and stops reconciling on steps 4..6
        float cTick = 2.0f;
        MotionPhase cPhase = MotionPhase.PREP;
        int rem = 0;
        int used = 0;
        for (int step = 1; step <= 6; step++) {
            ReconcileStepResult res = PoseReconciler.onAuthoritativeUpdate(
                    slash, cTick, cPhase, 5.0f, MotionPhase.CANCELLED, rem, used);
            cTick = res.newClientClipTick();
            cPhase = res.newPhase();
            rem = res.reconcileUpdatesRemaining();
            used = res.reconcileUpdatesUsed();
            assertTrue(cPhase == MotionPhase.CANCELLED,
                    "CANCELLED server phase must be preserved at step " + step + ", got " + cPhase);
            if (step == 3) {
                assertTrue(res.converged(), "CANCELLED must converge by step 3");
                assertEquals(0, rem, "CANCELLED remaining must be 0 at step 3");
            }
            if (step >= 4) {
                assertFalse(res.reconciledThisUpdate(),
                        "CANCELLED must not restart reconciliation at step " + step);
                assertEquals(0, rem, "CANCELLED remaining must stay 0 at step " + step);
                assertTrue(res.converged(), "CANCELLED must stay converged at step " + step);
            }
        }
    }

    private static void testPoseStreamLimitAndTrailingBytes() {
        List<PoseEntityEntry> tooMany = new ArrayList<>(256);
        for (int i = 0; i < 256; i++) {
            tooMany.add(new PoseEntityEntry(
                    UUID.randomUUID(), SkeletonType.PLAYER, JointPoseEvaluator.CLIP_IDLE_STANCE, 0f, MotionPhase.RECOVERY,
                    0, 81, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 1));
        }
        boolean threwLimit = false;
        try {
            CombatPacketCodec.encode(new S2cPoseStream(JointMotionSchema.SCHEMA_VERSION, 10L, tooMany));
        } catch (IllegalArgumentException ex) {
            threwLimit = true;
        }
        assertTrue(threwLimit, "S2cPoseStream > 255 entries must throw IllegalArgumentException");

        byte[] valid = CombatPacketCodec.encode(new C2sClockPing(JointMotionSchema.SCHEMA_VERSION, 1, 100L, 2L));
        byte[] withTrailing = new byte[valid.length + 1];
        System.arraycopy(valid, 0, withTrailing, 0, valid.length);
        withTrailing[valid.length] = 0x7F;
        boolean threwTrailing = false;
        try {
            CombatPacketCodec.decode(withTrailing);
        } catch (IllegalArgumentException ex) {
            threwTrailing = true;
        }
        assertTrue(threwTrailing, "Trailing unread bytes must throw IllegalArgumentException");
    }

    private static void testNonFiniteQuatAndNanSweep() {
        JointPoseSample base = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ,
                MotionPhase.ACTIVE, 5.0f, 10L, 0.0, 81.0, 0.0, 0f, 0f, 0f, 0f);
        JointPoseSample zeroQuat = JointPoseEvaluator.evaluate(
                SkeletonType.PLAYER, JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ,
                MotionPhase.ACTIVE, 5.0f, 10L, 0.0, 81.0, 0.0, 0f, 0f, 0f, 0f,
                new float[]{0f, 0f, 0f, 0f}, new float[]{Float.NaN, 0f, 0f, 2f});
        assertEquals(0.0f, base.bladeTip().distanceTo(zeroQuat.bladeTip()), 1e-5f,
                "Zero-norm and NaN quaternion overrides must be ignored cleanly");
        assertTrue(Float.isFinite(zeroQuat.bladeTip().x()) && Float.isFinite(zeroQuat.bladeTip().y()) && Float.isFinite(zeroQuat.bladeTip().z()),
                "Blade tip coordinates remain finite");

        TargetVolume target = TargetVolume.standardHumanoid(UUID.randomUUID(), 0.0, 0.0, 1.3);
        SweepHitResult nanSweep = Stage2CombatPrototypeService.testSweptBladeVsAabb(
                new Vec3f(Float.NaN, 1f, 0f), new Vec3f(0f, 1f, 1.3f),
                new Vec3f(0f, 1f, 0f), new Vec3f(Float.POSITIVE_INFINITY, 1f, 1.3f),
                target
        );
        assertFalse(nanSweep.hit(), "Non-finite sweep coordinates must return hit=false");
    }

    private static void testSeqWrapAndNegativeSeq() {
        CombatMessengerService svc = new CombatMessengerService();
        svc.setCurrentServerTick(100L);
        UUID p = UUID.randomUUID();
        svc.handleHandshake(p, new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "0.1.0", JointMotionSchema.JOINT_LAYOUT_HASH));

        assertFalse(svc.validateInputFrame(p, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, -1, 100L, 100L, 1L, 0, 0, 0, 0, 0, 1, 0f, 0f, 0, 0, 0)).accepted(),
                "Negative seq must be rejected");
        assertTrue(svc.validateInputFrame(p, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, Integer.MAX_VALUE, 100L, 100L, 1L, 0, 0, 0, 0, 0, 1, 0f, 0f, 0, 0, 0)).accepted(),
                "Integer.MAX_VALUE seq accepted");
        assertFalse(svc.validateInputFrame(p, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, Integer.MIN_VALUE, 100L, 100L, 1L, 0, 0, 0, 0, 0, 1, 0f, 0f, 0, 0, 0)).accepted(),
                "Negative wrap Integer.MIN_VALUE rejected");
        assertTrue(svc.validateInputFrame(p, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 100L, 100L, 1L, 0, 0, 0, 0, 0, 1, 0f, 0f, 0, 0, 0)).accepted(),
                "Clean positive wrap from Integer.MAX_VALUE to 1 accepted");
    }

    private static void testClockFilterImmuneToTickQuantizationGcBurstsAndPhaseLock() throws Exception {
        final long tickNs = 50_000_000L;
        final long clientBiasNs = 123_456_789_000L; // non-tick-aligned client System.nanoTime() bias

        // (a) 0ms RTT: 200ms phase lock (W=34ms) vs 83ms coprime dithered sweep
        ClockSyncFilter phaseLockedFilter = new ClockSyncFilter();
        long t0 = 100_000_000_000L; // t = 2000 * 50ms
        for (int i = 0; i < 16; i++) {
            // Fixed 200ms cadence hitting 34ms tick wait every ping
            long tSend = t0 + i * 200_000_000L + 16_000_000L;
            long srvTickBefore = (tSend + 16_000_000L) / tickNs;
            long tPongLeave = (srvTickBefore + 1L) * tickNs;
            long tRx = tPongLeave + 16_000_000L;
            phaseLockedFilter.onPong(tSend + clientBiasNs, tRx + clientBiasNs, srvTickBefore);
        }
        assertTrue(phaseLockedFilter.minRttMs() > 30.0, "Phase-locked 200ms cadence observes inflated RTT wait");

        ClockSyncFilter filter = new ClockSyncFilter();
        long tCursor = t0;
        for (int i = 0; i < 16; i++) {
            long tSend = tCursor + i * ClockSyncFilter.PING_CADENCE_NS;
            long tArr = tSend + 16_000_000L;
            long srvTickBefore = tArr / tickNs;
            long tPongLeave = (srvTickBefore + 1L) * tickNs;
            long tRx = tPongLeave + 16_000_000L;
            filter.onPong(tSend + clientBiasNs, tRx + clientBiasNs, srvTickBefore);
        }
        assertEquals(0, filter.regimeResetCount(), "Steady 0ms RTT produces 0 resets");
        assertTrue(filter.minRttMs() >= 31.5 && filter.minRttMs() <= 36.5,
                "83ms coprime cadence breaks 50ms phase lock (minRttMs=" + filter.minRttMs() + ")");

        // (b) 100ms RTT with W in [0, 50ms) + real 4-ping GC/stall burst (308.99, 228.51, 308.14, 178.44 ms)
        tCursor += 3_200_000_000L;
        for (int i = 0; i < 36; i++) {
            long tSend = tCursor + i * ClockSyncFilter.PING_CADENCE_NS;
            long tArr = tSend + 50_000_000L;
            long srvTickBefore = tArr / tickNs;
            long tPongLeave = (srvTickBefore + 1L) * tickNs;
            long tRx = tPongLeave + 50_000_000L;
            filter.onPong(tSend + clientBiasNs, tRx + clientBiasNs, srvTickBefore);
        }
        int resetsAfter100ms = filter.regimeResetCount();
        assertTrue(filter.minRttMs() >= 99.0 && filter.minRttMs() <= 112.0,
                "100ms minRttMs converges near 100ms within 16-sample window: " + filter.minRttMs());

        long[] burstRttNs = {308_990_000L, 228_510_000L, 308_140_000L, 178_440_000L};
        long tBurstBase = tCursor + 36L * ClockSyncFilter.PING_CADENCE_NS;
        for (int i = 0; i < burstRttNs.length; i++) {
            long tSend = tBurstBase + i * ClockSyncFilter.PING_CADENCE_NS;
            long tRx = tSend + burstRttNs[i];
            long srvTickBefore = (tSend + 50_000_000L) / tickNs;
            filter.onPong(tSend + clientBiasNs, tRx + clientBiasNs, srvTickBefore);
        }
        assertEquals(resetsAfter100ms, filter.regimeResetCount(),
                "4-ping 308/228/308/178ms stall during 100ms RTT must NOT trigger regime reset");
        // Verify prediction remains exact (diff == 0) right after the 4-ping stall
        long tAfterBurst = tBurstBase + 4L * ClockSyncFilter.PING_CADENCE_NS + 12_000_000L;
        long predAfterBurst = filter.predictedArrivalServerTick(tAfterBurst + clientBiasNs);
        long actualDrainCurAfterBurst = (tAfterBurst + 50_000_000L) / tickNs;
        assertTrue(predAfterBurst == actualDrainCurAfterBurst || predAfterBurst == actualDrainCurAfterBurst + 1L,
                "Post-burst predicted tick aligns within {cur, cur+1}: pred=" + predAfterBurst + " cur=" + actualDrainCurAfterBurst);

        // (c) Regime transitions: 100ms -> 180ms +/- 30ms -> 0ms
        long tJitterBase = tBurstBase + 10L * ClockSyncFilter.PING_CADENCE_NS;
        int[] jitterC2sMs = {75, 105, 88, 99, 102, 78, 95, 104, 91, 84, 101, 76, 97, 103, 89, 92, 100, 82, 96, 105, 86, 93, 98, 80};
        for (int i = 0; i < jitterC2sMs.length; i++) {
            long tSend = tJitterBase + i * ClockSyncFilter.PING_CADENCE_NS;
            long dC2s = jitterC2sMs[i] * 1_000_000L;
            long dS2c = jitterC2sMs[(i + 3) % jitterC2sMs.length] * 1_000_000L;
            long tArr = tSend + dC2s;
            long srvTickBefore = tArr / tickNs;
            long tPongLeave = (srvTickBefore + 1L) * tickNs;
            long tRx = tPongLeave + dS2c;
            filter.onPong(tSend + clientBiasNs, tRx + clientBiasNs, srvTickBefore);
        }
        assertTrue(filter.minRttMs() >= 145.0,
                "180+/-30ms regime shifts minRttMs upward cleanly: " + filter.minRttMs());

        int resetsBeforeDown = filter.regimeResetCount();
        long tDownBase = tJitterBase + 30L * ClockSyncFilter.PING_CADENCE_NS;
        for (int i = 0; i < 4; i++) {
            long tSend = tDownBase + i * ClockSyncFilter.PING_CADENCE_NS;
            long tArr = tSend + 16_000_000L;
            long srvTickBefore = tArr / tickNs;
            long tPongLeave = (srvTickBefore + 1L) * tickNs;
            long tRx = tPongLeave + 16_000_000L;
            filter.onPong(tSend + clientBiasNs, tRx + clientBiasNs, srvTickBefore);
        }
        assertTrue(filter.regimeResetCount() > resetsBeforeDown,
                "180ms -> 0ms downward shift triggers regime reset within 4 pings");
        assertTrue(filter.sampleCount() == 1,
                "Downward reset cleared stale 180ms samples down to 1 fresh sample");
        for (int i = 4; i < 20; i++) {
            long tSend = tDownBase + i * ClockSyncFilter.PING_CADENCE_NS;
            long tArr = tSend + 16_000_000L;
            long srvTickBefore = tArr / tickNs;
            long tPongLeave = (srvTickBefore + 1L) * tickNs;
            long tRx = tPongLeave + 16_000_000L;
            filter.onPong(tSend + clientBiasNs, tRx + clientBiasNs, srvTickBefore);
        }
        assertTrue(filter.minRttMs() <= 44.0,
                "Post-downward-reset minRttMs drops back to 0ms baseline: " + filter.minRttMs());

        // Verify 0ms -> 180ms sustained step triggers upwardStreak == 6 regime reset
        int resetsBeforeUp = filter.regimeResetCount();
        long tUpBase = tDownBase + 20L * ClockSyncFilter.PING_CADENCE_NS;
        for (int i = 0; i < 10; i++) {
            long tSend = tUpBase + i * ClockSyncFilter.PING_CADENCE_NS;
            long tArr = tSend + 16_000_000L;
            long srvTickBefore = tArr / tickNs;
            long tPongLeave = (srvTickBefore + 1L) * tickNs;
            filter.onPong(tSend + clientBiasNs, tPongLeave + 16_000_000L + clientBiasNs, srvTickBefore);
        }
        for (int i = 0; i < 6; i++) {
            long tSend = tUpBase + (10L + i) * ClockSyncFilter.PING_CADENCE_NS;
            long tArr = tSend + 90_000_000L;
            long srvTickBefore = tArr / tickNs;
            long tPongLeave = (srvTickBefore + 1L) * tickNs;
            filter.onPong(tSend + clientBiasNs, tPongLeave + 90_000_000L + clientBiasNs, srvTickBefore);
        }
        assertTrue(filter.regimeResetCount() > resetsBeforeUp,
                "0ms -> 180ms sustained upward shift triggers regime reset in 6 pings");
        assertTrue(filter.minRttMs() >= 175.0,
                "Post-upward-reset minRttMs immediately reflects 180ms regime: " + filter.minRttMs());

        // (d) Full [0, 49ms] sub-tick phase sweep with Stage2CombatPrototypeService 1-tick early alignment
        ClockSyncFilter sweepFilter = new ClockSyncFilter();
        long tSweepCalBase = 200_000_000_000L;
        for (int i = 0; i < 32; i++) {
            long tSend = tSweepCalBase + i * ClockSyncFilter.PING_CADENCE_NS;
            long tArr = tSend + 50_000_000L;
            long srvTickBefore = tArr / tickNs;
            long tPongLeave = (srvTickBefore + 1L) * tickNs;
            long tRx = tPongLeave + 50_000_000L;
            sweepFilter.onPong(tSend + clientBiasNs, tRx + clientBiasNs, srvTickBefore);
        }

        Path dir = TestAssertions.createTempDir("m1_clock_sweep_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            msg.setInputFrameHandler(proto::handleInputFrame);
            msg.setDisconnectObserver(proto::onPlayerDisconnect);

            UUID attackerId = UUID.randomUUID();
            msg.handleHandshake(attackerId, new C2sHandshake(
                    JointMotionSchema.SCHEMA_VERSION, "0.1.0", JointMotionSchema.JOINT_LAYOUT_HASH));

            int seq = 1;
            for (int phaseMs = 0; phaseMs < 50; phaseMs++) {
                long tSend = tSweepCalBase + (40L + phaseMs * 2L) * 1_000_000_000L + phaseMs * 1_000_000L;
                long estTick = sweepFilter.predictedArrivalServerTick(tSend + clientBiasNs);
                long tArr = tSend + 50_000_000L;
                long curSrvTick = tArr / tickNs;

                msg.setCurrentServerTick(curSrvTick);
                InputValidationResult val = msg.validateInputFrame(attackerId, new C2sInputFrame(
                        JointMotionSchema.SCHEMA_VERSION, seq++, 100L + phaseMs, estTick,
                        msg.getCurrentEpisodeGenId(), 0, 0, 0, 0, 0,
                        CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0));
                assertTrue(val.accepted(), "Phase " + phaseMs + "ms input must be accepted (est=" + estTick + ", cur=" + curSrvTick + ")");
                proto.handleInputFrame(attackerId, val);

                if (estTick == curSrvTick + 1L) {
                    assertTrue(proto.getActiveSwing(attackerId) == null,
                            "Early 1-tick input at phase " + phaseMs + "ms must wait until tick " + estTick);
                    long nextTick = msg.advanceServerTick();
                    assertEquals(estTick, nextTick, "Server tick advances to estTick");
                    int drained = proto.drainPendingEarlyInputs(nextTick);
                    assertEquals(1, drained, "Drained exactly 1 early input at estTick");
                }
                assertTrue(proto.getActiveSwing(attackerId) != null,
                        "ActiveSwing must start at srvSwingStart == estTick (" + estTick + ") for phase " + phaseMs + "ms");

                long blade0Tick = msg.advanceServerTick();
                assertEquals(estTick + 1L, blade0Tick,
                        "blade_tick(0) must evaluate at estTick + 1 == localStartServerTick for phase " + phaseMs + "ms");
                S2cDebugBladeState dbg = proto.stepSwingHeadless(
                        attackerId, 0.0, 81.0, 0.0, 0f, 0f, List.of(), ArmorGrade.NONE_SHIRT);
                assertTrue(dbg != null && dbg.serverTick() == estTick + 1L,
                        "Debug blade tick 0 matches localStartServerTick");
                // Finish remaining slash ticks so attacker is idle for next phase test
                for (int k = 1; k <= (int) JointPoseEvaluator.SLASH_TOTAL_TICKS; k++) {
                    msg.advanceServerTick();
                    proto.stepSwingHeadless(attackerId, 0.0, 81.0, 0.0, 0f, 0f, List.of(), ArmorGrade.NONE_SHIRT);
                }
                assertTrue(proto.getActiveSwing(attackerId) == null, "Swing cleared after completion");
            }

            // Verify disconnect clears pending early inputs cleanly
            long tEarly = tSweepCalBase + 200_000_000_000L + 45_000_000L;
            long estEarly = sweepFilter.predictedArrivalServerTick(tEarly + clientBiasNs);
            long curEarly = (tEarly + 50_000_000L) / tickNs;
            msg.setCurrentServerTick(curEarly);
            InputValidationResult valEarly = msg.validateInputFrame(attackerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, seq, 999L, estEarly,
                    msg.getCurrentEpisodeGenId(), 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0));
            assertTrue(valEarly.accepted(), "Early frame accepted");
            proto.handleInputFrame(attackerId, valEarly);
            msg.removeSession(attackerId);
            long next = msg.advanceServerTick();
            assertEquals(0, proto.drainPendingEarlyInputs(next),
                    "Disconnect must purge pendingEarlyInputs cleanly");
        }
    }

    private static void testServiceLoaderCombatSync() throws Exception {
        Path dir = TestAssertions.createTempDir("m1_sl_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            assertTrue(rt.hasModuleHook("combat-sync"), "ServiceLoader discovered combat-sync RpgModuleHook");
        }
    }
}
