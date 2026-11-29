package com.isekai.combat.client;

import com.isekai.combat.client.input.CombatInputController;
import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.client.net.ClientCombatState.ActiveTelegraph;
import com.isekai.combat.client.net.ClientCombatState.ForgeSpark;
import com.isekai.combat.client.net.ClientCombatState.PvpInsightState;
import com.isekai.combat.client.net.ClientCombatState.ShowcaseMode;
import com.isekai.combat.client.net.ClientSyncController;
import com.isekai.combat.client.net.CombatPayload;
import com.isekai.combat.client.render.CombatVfxAndAudioPlayer;
import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cLockonResult;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPvpInsightSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class ClientCombatStateTest {

    @Test
    void testAutoFadeAndBufferExpiryAndDefenseShatter() {
        ClientCombatState state = new ClientCombatState();
        assertFalse(state.isInCombatState());
        assertEquals(0.0f, state.getHudFadeAlpha(), 1e-4f);

        // Apply active combat snapshot with ~0.2s (4 tick) gear buffer
        state.applySnapshot(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                100L, 1, 1L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN | CombatChannelConstants.SNAP_FLAG_SWING_ACTIVE,
                75f, 100f,
                1, 1, 3, 2, 4,
                80f, 100f, 90f, 100f, 10f, 100f,
                12f, 14f
        ));
        assertTrue(state.isInCombatState());
        assertEquals(4, state.getBufRemTicks());

        for (int i = 0; i < 6; i++) {
            state.tick(101 + i);
        }
        assertEquals(1.0f, state.getHudFadeAlpha(), 1e-3f);
        // Buffer expired cleanly after 4 ticks
        assertEquals(0, state.getBufRemTicks());
        assertEquals(-1, state.getBufSpeedGear());

        // Trigger defense shatter VFX with matching episodeGenId
        state.applyVfxEvent(new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION,
                110L, 1L, CombatChannelConstants.VFX_DEFENSE_SHATTER,
                0f, 81f, 0f, 0f, 1f, 0f, 1.0f, 2, null
        ));
        assertTrue(state.isDefenseExhausted());
        assertEquals(0.0f, state.getDefenseRatio(), 1e-4f);
        assertEquals(2, state.getHitstopTicksRemaining());
    }

    @Test
    void testPvpInsightStageFilteringAndImmediateClearOnLeaveOrSwitch() {
        ClientCombatState state = new ClientCombatState();
        state.applySnapshot(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                199L, 1, 5L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN,
                90f, 100f,
                1, 1, -1, -1, 0,
                90f, 100f, 95f, 100f, 0f, 100f,
                12f, 12f
        ));
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        // Stage 1: motion only -> HP & AGI/STR & skill must remain hidden and scrubbed
        state.applyPvpInsightSnapshot(new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                200L, 5L, a, 1,
                0.5f, 2,
                3, 2,
                "SHOULD_NOT_SHOW",
                11L, CombatChannelConstants.CIRCLE_ACTIVE, 0f, 81f, 0f, 6f
        ));
        PvpInsightState stage1 = state.getCurrentPvpInsight();
        assertNotNull(stage1);
        assertFalse(stage1.hasHp());
        assertEquals(-1.0f, stage1.hpRatio(), 1e-4f);
        assertEquals(0, stage1.hpBand());
        assertFalse(stage1.hasAgiStr());
        assertEquals(-1, stage1.agiGrade());
        assertEquals(-1, stage1.strGrade());
        assertFalse(stage1.hasSkill());
        assertEquals("", stage1.preparingSkillId());

        // Stage 2: HP only -> AGI/STR & skill scrubbed
        state.applyPvpInsightSnapshot(new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                201L, 5L, a, 2,
                0.5f, 2,
                3, 2,
                "SHOULD_NOT_SHOW",
                11L, CombatChannelConstants.CIRCLE_ACTIVE, 0f, 81f, 0f, 6f
        ));
        PvpInsightState stage2 = state.getCurrentPvpInsight();
        assertTrue(stage2.hasHp());
        assertEquals(0.5f, stage2.hpRatio(), 1e-4f);
        assertFalse(stage2.hasAgiStr());
        assertEquals(-1, stage2.agiGrade());
        assertEquals(-1, stage2.strGrade());
        assertFalse(stage2.hasSkill());
        assertEquals("", stage2.preparingSkillId());

        // Stage 3: HP + AGI/STR -> skill scrubbed
        state.applyPvpInsightSnapshot(new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                202L, 5L, a, 3,
                0.5f, 2,
                3, 2,
                "SHOULD_NOT_SHOW",
                11L, CombatChannelConstants.CIRCLE_ACTIVE, 0f, 81f, 0f, 6f
        ));
        PvpInsightState stage3 = state.getCurrentPvpInsight();
        assertTrue(stage3.hasHp());
        assertTrue(stage3.hasAgiStr());
        assertEquals(3, stage3.agiGrade());
        assertEquals(2, stage3.strGrade());
        assertFalse(stage3.hasSkill());
        assertEquals("", stage3.preparingSkillId());

        // Target switch to B Stage 4 -> replaces A cleanly
        state.applyPvpInsightSnapshot(new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                205L, 5L, b, 4,
                0.4f, 1,
                2, 3,
                "CURVED_SLASH",
                12L, CombatChannelConstants.CIRCLE_ACTIVE, 0f, 81f, 0f, 6f
        ));
        assertEquals(b, state.getCurrentPvpInsight().targetUuid());
        assertTrue(state.getCurrentPvpInsight().hasHp());
        assertTrue(state.getCurrentPvpInsight().hasAgiStr());
        assertTrue(state.getCurrentPvpInsight().hasSkill());
        assertEquals("CURVED_SLASH", state.getCurrentPvpInsight().preparingSkillId());

        // Stale episodeGenId must be ignored
        state.applyPvpInsightSnapshot(new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                205L, 4L, a, 4,
                0.9f, 4,
                1, 1,
                "STALE",
                9L, CombatChannelConstants.CIRCLE_ACTIVE, 0f, 81f, 0f, 6f
        ));
        assertEquals(b, state.getCurrentPvpInsight().targetUuid());

        // Circle ENDED clears insight immediately
        state.applyPvpInsightSnapshot(new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                206L, 5L, b, 4,
                -1f, 0,
                -1, -1,
                "",
                12L, CombatChannelConstants.CIRCLE_ENDED, 0f, 81f, 0f, 6f
        ));
        assertNull(state.getCurrentPvpInsight());
    }

    @Test
    void testTelegraphObserverVisibilityProgressAndLockonCoords() {
        ClientCombatState state = new ClientCombatState();
        S2cTelegraphEvent ev = new S2cTelegraphEvent(
                JointMotionSchema.SCHEMA_VERSION,
                77L, 1L, "SMASH", CombatChannelConstants.TELEGRAPH_SWEEP_ARC,
                0f, 81f, 0f, 0f, 4f, 3f, 120f,
                100L, 108L, 120L, 20,
                CombatChannelConstants.PARRY_INFO_TIER, 2, true, 1, false
        );
        state.applyTelegraphEvent(ev);
        ActiveTelegraph t = state.getActiveTelegraphs().iterator().next();

        // Before observerVisibleStartTick (Reaction delay), invisible
        assertFalse(t.isVisibleAt(105.0));
        // At tick 110, visible AND already 50% converged (110 - 100) / 20
        assertTrue(t.isVisibleAt(110.0));
        assertEquals(0.50f, t.progressAt(110.0), 1e-4f);
        // At activeTick 120, 100% converged
        assertEquals(1.00f, t.progressAt(120.0), 1e-4f);

        // Cancel clears immediately
        state.applyTelegraphEvent(new S2cTelegraphEvent(
                JointMotionSchema.SCHEMA_VERSION,
                77L, 1L, "SMASH", CombatChannelConstants.TELEGRAPH_SWEEP_ARC,
                0f, 81f, 0f, 0f, 4f, 3f, 120f,
                100L, 108L, 120L, 20,
                CombatChannelConstants.PARRY_INFO_TIER, 2, true, 1, true
        ));
        assertTrue(state.getActiveTelegraphs().isEmpty());

        // Lock-on stores coords and auto-releases when ticks expire
        UUID target = UUID.randomUUID();
        state.applyLockonResult(new S2cLockonResult(
                JointMotionSchema.SCHEMA_VERSION,
                1, 1L, target, true, 3, 12.5f, 82.0f, -4.5f, 0
        ));
        assertTrue(state.hasLockonCoords());
        assertEquals(target, state.getLockonTargetUuid());
        assertEquals(12.5f, state.getLockonTargetX(), 1e-4f);
        for (int i = 0; i < 3; i++) {
            state.tick(125 + i);
        }
        assertFalse(state.hasLockonCoords());
        assertNull(state.getLockonTargetUuid());
    }

    @Test
    void testStrictEpisodeGenIdRejectsStaleLockonBackwardSnapshotAndZeroWildcard() {
        ClientSyncController sync = new ClientSyncController();
        ClientCombatState state = sync.combatState();

        // Advance to episodeGenId = 5
        sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 10L, 1, 5L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN,
                90f, 100f, 1, 1, -1, -1, 0,
                80f, 100f, 95f, 100f, 0f, 100f, 12f, 12f
        ))), 0L);
        assertEquals(5L, state.getEpisodeGenId());
        assertEquals(5L, sync.getEpisodeGenId());

        // Populate current episode telegraph
        sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(new S2cTelegraphEvent(
                JointMotionSchema.SCHEMA_VERSION, 99L, 5L, "GEN5_ARC", CombatChannelConstants.TELEGRAPH_SWEEP_ARC,
                1f, 81f, 1f, 0f, 4f, 3f, 120f,
                10L, 10L, 30L, 20, CombatChannelConstants.PARRY_INFO_TIER, 1, true, 1, false
        ))), 0L);
        assertEquals(1, state.getActiveTelegraphs().size());

        // Stale gen=4 lockon rejected via ClientSyncController and directly
        UUID staleTarget = UUID.randomUUID();
        sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(new S2cLockonResult(
                JointMotionSchema.SCHEMA_VERSION, 2, 4L, staleTarget, true, 10, 5f, 81f, 5f, 0
        ))), 0L);
        assertNull(state.getLockonTargetUuid());
        assertFalse(state.hasLockonCoords());

        // 0L wildcard bypass removed: gen=0 events must be rejected when state.episodeGenId=5
        state.applyTelegraphEvent(new S2cTelegraphEvent(
                JointMotionSchema.SCHEMA_VERSION, 100L, 0L, "ZERO_GEN", CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR,
                0f, 81f, 0f, 0f, 4f, 2f, 90f,
                10L, 10L, 30L, 20, CombatChannelConstants.PARRY_INFO_TIER, 0, false, 0, false
        ));
        assertEquals(1, state.getActiveTelegraphs().size());
        state.applyPvpInsightSnapshot(new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 11L, 0L, UUID.randomUUID(), 4,
                0.5f, 2, 3, 2, "ZERO_SKILL", 1L, CombatChannelConstants.CIRCLE_ACTIVE, 0f, 81f, 0f, 5f
        ));
        assertNull(state.getCurrentPvpInsight());
        assertFalse(state.applyVfxEvent(new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION, 11L, 0L, CombatChannelConstants.VFX_DEFENSE_SHATTER,
                0f, 81f, 0f, 0f, 1f, 0f, 1f, 3, null
        )));
        assertFalse(state.isDefenseExhausted());
        state.applyLockonResult(new S2cLockonResult(
                JointMotionSchema.SCHEMA_VERSION, 3, 0L, staleTarget, true, 10, 1f, 2f, 3f, 0
        ));
        assertNull(state.getLockonTargetUuid());

        // Backward snapshot (gen=4 < 5) must NOT regress episodeGenId or wipe gen=5 telegraphs
        sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 12L, 2, 4L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN,
                40f, 100f, 2, 2, -1, -1, 0,
                50f, 100f, 50f, 100f, 20f, 100f, 10f, 10f
        ))), 0L);
        assertEquals(5L, state.getEpisodeGenId());
        assertEquals(5L, sync.getEpisodeGenId());
        assertEquals(0.95f, state.getHpRatio(), 1e-4f);
        assertEquals(0.90f, state.getStaminaRatio(), 1e-4f);
        assertEquals(1, state.getActiveTelegraphs().size());

        // Forward snapshot (gen=6 > 5) advances monotonically and resets prior episode state
        sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 15L, 3, 6L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN,
                100f, 100f, 1, 1, -1, -1, 0,
                100f, 100f, 100f, 100f, 0f, 100f, 12f, 12f
        ))), 0L);
        assertEquals(6L, state.getEpisodeGenId());
        assertEquals(6L, sync.getEpisodeGenId());
        assertTrue(state.getActiveTelegraphs().isEmpty());
    }

    @Test
    void testCriticalStaggerWipesBufferAndBlocksLocalPreview() {
        ClientCombatState state = new ClientCombatState();
        state.triggerLocalGearBufferPreview(3, 2, 4);
        assertEquals(4, state.getBufRemTicks());
        assertEquals(3, state.getBufSpeedGear());
        assertEquals(2, state.getBufPowerGear());

        // SNAP_FLAG_CRITICAL_STAGGER wipes buffer immediately
        state.applySnapshot(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 50L, 1, 1L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN | CombatChannelConstants.SNAP_FLAG_CRITICAL_STAGGER,
                60f, 100f, 1, 1, 3, 2, 4,
                50f, 100f, 50f, 100f, 100f, 100f, 10f, 10f
        ));
        assertTrue(state.isCriticallyStaggered());
        assertEquals(0, state.getBufRemTicks());
        assertEquals(-1, state.getBufSpeedGear());
        assertEquals(-1, state.getBufPowerGear());

        // Local buffer preview must be blocked while critically staggered
        state.triggerLocalGearBufferPreview(2, 3, 4);
        assertEquals(0, state.getBufRemTicks());
        assertEquals(-1, state.getBufSpeedGear());
        assertEquals(-1, state.getBufPowerGear());

        // Also verify threshold-based stagger (>= staggerThresh without flag) wipes buffer & blocks preview
        state.applySnapshot(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 51L, 2, 1L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN,
                60f, 100f, 1, 1, -1, -1, 0,
                50f, 100f, 50f, 100f, 0f, 100f, 10f, 10f
        ));
        assertFalse(state.isCriticallyStaggered());
        state.triggerLocalGearBufferPreview(3, -1, 4);
        assertEquals(4, state.getBufRemTicks());

        state.applySnapshot(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 52L, 3, 1L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN,
                60f, 100f, 1, 1, 2, 1, 4,
                50f, 100f, 50f, 100f, 100f, 100f, 10f, 10f
        ));
        assertTrue(state.isCriticallyStaggered());
        assertEquals(0, state.getBufRemTicks());
        assertEquals(-1, state.getBufSpeedGear());
        assertEquals(-1, state.getBufPowerGear());
    }

    @Test
    void testNonFiniteFloatsSanitizedAcrossAllReceivers() {
        ClientCombatState state = new ClientCombatState();
        state.applySnapshot(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 10L, 1, 1L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN,
                Float.NaN, Float.POSITIVE_INFINITY,
                1, 1, -1, -1, 0,
                Float.NEGATIVE_INFINITY, Float.NaN,
                Float.NaN, Float.POSITIVE_INFINITY,
                Float.POSITIVE_INFINITY, Float.NaN,
                Float.NaN, Float.NEGATIVE_INFINITY
        ));
        assertTrue(Float.isFinite(state.getHpRatio()));
        assertTrue(Float.isFinite(state.getStaminaRatio()));
        assertTrue(Float.isFinite(state.getDefenseRatio()));
        assertTrue(Float.isFinite(state.getStaggerRatio()));
        assertTrue(Float.isFinite(state.getEngagementAgi()));
        assertTrue(Float.isFinite(state.getCtrlEffective()));

        state.applyTelegraphEvent(new S2cTelegraphEvent(
                JointMotionSchema.SCHEMA_VERSION, 7L, 1L, "NAN_TEL", CombatChannelConstants.TELEGRAPH_SWEEP_ARC,
                Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY,
                Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NaN,
                10L, 10L, 30L, 20, CombatChannelConstants.PARRY_INFO_TIER, 1, true, 1, false
        ));
        ActiveTelegraph t = state.getActiveTelegraphs().iterator().next();
        assertTrue(Float.isFinite(t.ox));
        assertTrue(Float.isFinite(t.oy));
        assertTrue(Float.isFinite(t.oz));
        assertTrue(Float.isFinite(t.facingYaw));
        assertTrue(Float.isFinite(t.reach));
        assertTrue(Float.isFinite(t.width));
        assertTrue(Float.isFinite(t.arcDeg));
        assertEquals(0.0f, t.progressAt(Double.NaN), 1e-4f);

        state.applyPvpInsightSnapshot(new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 12L, 1L, UUID.randomUUID(), 2,
                Float.NaN, 3, 1, 1, "",
                5L, CombatChannelConstants.CIRCLE_ACTIVE,
                Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN
        ));
        PvpInsightState ins = state.getCurrentPvpInsight();
        assertNotNull(ins);
        assertFalse(ins.hasHp());
        assertTrue(Float.isFinite(ins.hpRatio()));
        assertTrue(Float.isFinite(ins.cx()));
        assertTrue(Float.isFinite(ins.cy()));
        assertTrue(Float.isFinite(ins.cz()));
        assertTrue(Float.isFinite(ins.circleRadius()));

        state.spawnForgeSparks(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY,
                Float.NaN, Float.NaN, Float.POSITIVE_INFINITY, 8, Float.NaN);
        List<ForgeSpark> sparks = state.getSparksSnapshot();
        assertEquals(8, sparks.size());
        for (ForgeSpark s : sparks) {
            assertTrue(Float.isFinite(s.x) && Float.isFinite(s.y) && Float.isFinite(s.z));
            assertTrue(Float.isFinite(s.vx) && Float.isFinite(s.vy) && Float.isFinite(s.vz));
            assertTrue(Float.isFinite(s.maxLifeTicks));
        }

        state.applyLockonResult(new S2cLockonResult(
                JointMotionSchema.SCHEMA_VERSION, 1, 1L, UUID.randomUUID(), true, 4,
                Float.NaN, Float.POSITIVE_INFINITY, 1.0f, 0
        ));
        assertFalse(state.hasLockonCoords());
        assertTrue(Float.isFinite(state.getLockonTargetX()));
        assertTrue(Float.isFinite(state.getLockonTargetY()));
        assertTrue(Float.isFinite(state.getLockonTargetZ()));
    }

    @Test
    void testShowcaseBlocksLivePacketsAndVfxAudioRejection() {
        ClientSyncController sync = new ClientSyncController();
        ClientCombatState state = sync.combatState();
        CombatVfxAndAudioPlayer vfxPlayer = sync.vfxAudioPlayer();

        // Confirm normal matching VFX returns true
        assertTrue(vfxPlayer.onVfxEvent(null, new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION, 5L, 1L, CombatChannelConstants.VFX_GRAZE,
                1f, 81f, 1f, 0f, 1f, 0f, 1f, 1, null
        )));
        // Stale gen=4 returns false
        assertFalse(vfxPlayer.onVfxEvent(null, new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION, 6L, 4L, CombatChannelConstants.VFX_DEFENSE_SHATTER,
                1f, 81f, 1f, 0f, 1f, 0f, 1f, 5, null
        )));
        assertFalse(state.isDefenseExhausted());

        // Enter showcase mode -> live 0x83, 0x86..0x89 must be blocked and episodeGenId untouched
        state.setShowcaseMode(ShowcaseMode.IN_COMBAT, 0.0, 81.0, 0.0, 0.0f);
        sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 20L, 1, 99L,
                CombatChannelConstants.SNAP_FLAG_CRITICAL_STAGGER,
                10f, 100f, 0, 0, -1, -1, 0,
                0f, 100f, 0f, 100f, 100f, 100f, 5f, 5f
        ))), 0L);
        assertEquals(1L, sync.getEpisodeGenId());
        assertEquals(1L, state.getEpisodeGenId());

        state.applyTelegraphEvent(new S2cTelegraphEvent(
                JointMotionSchema.SCHEMA_VERSION, 200L, 1L, "LEAK", CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR,
                0f, 81f, 0f, 0f, 4f, 2f, 90f,
                90L, 90L, 120L, 30, CombatChannelConstants.PARRY_INFO_TIER, 1, true, 1, false
        ));
        assertTrue(state.getActiveTelegraphs().isEmpty());

        state.applyPvpInsightSnapshot(new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 21L, 1L, UUID.randomUUID(), 4,
                0.2f, 1, 3, 3, "LEAK_SKILL",
                9L, CombatChannelConstants.CIRCLE_ACTIVE, 0f, 81f, 0f, 5f
        ));
        assertNull(state.getCurrentPvpInsight());

        assertFalse(vfxPlayer.onVfxEvent(null, new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION, 22L, 1L, CombatChannelConstants.VFX_DEFENSE_SHATTER,
                0f, 81f, 0f, 0f, 1f, 0f, 1f, 4, null
        )));
        assertFalse(state.isDefenseExhausted());

        state.applyLockonResult(new S2cLockonResult(
                JointMotionSchema.SCHEMA_VERSION, 9, 1L, UUID.randomUUID(), true, 8, 2f, 81f, 2f, 0
        ));
        assertNull(state.getLockonTargetUuid());
    }

    @Test
    void testRapidMultiStepLocalBufferPreviewChaining() {
        ClientCombatState state = new ClientCombatState();
        // Default speedGear=1, powerGear=1
        CombatInputController.stepLocalGearBufferPreview(state, +1, 0);
        assertEquals(2, state.getBufSpeedGear());
        assertEquals(-1, state.getBufPowerGear());
        assertEquals(4, state.getBufRemTicks());

        // Second rapid press chains from buffered 2 -> 3
        CombatInputController.stepLocalGearBufferPreview(state, +1, 0);
        assertEquals(3, state.getBufSpeedGear());
        assertEquals(-1, state.getBufPowerGear());

        // Power step chains independently while preserving speed buffer
        CombatInputController.stepLocalGearBufferPreview(state, 0, +1);
        assertEquals(3, state.getBufSpeedGear());
        assertEquals(2, state.getBufPowerGear());

        // Down-step chains from buffered 3 -> 2
        CombatInputController.stepLocalGearBufferPreview(state, -1, 0);
        assertEquals(2, state.getBufSpeedGear());
        assertEquals(2, state.getBufPowerGear());
    }

    @Test
    void test0x88TargetUuidFilteringOnlyMutatesLocalPlayerState() {
        ClientCombatState state = new ClientCombatState();
        UUID localId = UUID.randomUUID();
        UUID enemyId = UUID.randomUUID();

        // Enemy shatter & stagger VFX must spawn sparks but MUST NOT shatter or stagger local player
        assertTrue(state.applyVfxEvent(new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION, 10L, 1L, CombatChannelConstants.VFX_DEFENSE_SHATTER,
                1f, 81f, 2f, 0f, 1f, 0f, 1.0f, 2, enemyId
        ), localId));
        assertFalse(state.isDefenseExhausted());
        assertEquals(1.0f, state.getDefenseRatio(), 1e-4f);
        assertFalse(state.getSparksSnapshot().isEmpty());

        assertTrue(state.applyVfxEvent(new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION, 11L, 1L, CombatChannelConstants.VFX_CRITICAL_STAGGER,
                1f, 81f, 2f, 0f, 1f, 0f, 1.0f, 2, enemyId
        ), localId));
        assertFalse(state.isCriticallyStaggered());

        // Local player shatter & stagger VFX mutates local state
        assertTrue(state.applyVfxEvent(new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION, 12L, 1L, CombatChannelConstants.VFX_DEFENSE_SHATTER,
                0f, 81f, 0f, 0f, 1f, 0f, 1.0f, 3, localId
        ), localId));
        assertTrue(state.isDefenseExhausted());
        assertEquals(0.0f, state.getDefenseRatio(), 1e-4f);
    }

    @Test
    void test0x84PoseStreamGuardsAndEpisodeGenIdCleanupAndV1Isolation() {
        ClientSyncController sync = new ClientSyncController();
        // Calling onServerPacket with null Minecraft (or mc.player == null) MUST NOT throw on 0x84 S2cPoseStream
        assertDoesNotThrow(() -> sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(
                new CombatPacketCodec.S2cPoseStream(JointMotionSchema.SCHEMA_VERSION, 50L, List.of(
                        new CombatPacketCodec.PoseEntityEntry(
                                UUID.randomUUID(), com.isekai.combat.shared.joint.SkeletonType.PLAYER,
                                "BASIC_SLASH_HORIZ", 3.0f, com.isekai.combat.shared.joint.MotionPhase.ACTIVE,
                                0, 81, 0, 0f, 0f, 0f, 0f, CombatChannelConstants.POSE_FLAG_VISIBLE, 0,
                                0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f
                        )
                ))
        )), 0L));
        assertTrue(sync.trackedEntities().isEmpty());

        // Apply episodeGenId=2 snapshot after debug blade & inputSeq increment -> resets client sync caches cleanly
        sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(
                new CombatPacketCodec.S2cDebugBladeState(
                        JointMotionSchema.SCHEMA_VERSION, 40L, 1L, 1, UUID.randomUUID(),
                        0f, 81f, 0f, 0f, 82f, 1f, 0f, 82f, 0f, true, 0f, 82f, 1f, 40L, 0
                )
        )), 0L);
        assertNotNull(sync.getLatestDebugBlade());

        sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION, 60L, 5, 2L, CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN,
                100f, 100f, 0, 0, -1, -1, 0, 100f, 100f, 50f, 50f, 0f, 100f, 10f, 10f
        ))), 0L);
        assertEquals(2L, sync.getEpisodeGenId());
        assertNull(sync.getLatestDebugBlade());
        assertTrue(sync.trackedEntities().isEmpty());

        // V1DiagnosticState stays isolated from ClientCombatState and clears on disconnect
        sync.onServerPacket(null, new CombatPayload(CombatPacketCodec.encode(new CombatPacketCodec.S2cV1TrialState(
                JointMotionSchema.SCHEMA_VERSION, 2L, true, true, "GOLEM_PVE", "apprentice_swordsman",
                1, 115L, 120L, "baseline", null, 0, true,
                List.of(10d, 10d, 10d, 10d, 10d, 10d, 10d, 10d),
                List.of(10d, 10d, 10d, 10d, 10d, 10d, 10d, 10d),
                10d, 10d, 10d, false, false, 16d,
                List.of(10d, 10d, 10d, 10d, 10d, 10d, 10d, 10d), 10d, 10d,
                "", -1, -1, false, false, false, false, "AUTO", 120d, 0.45, 100d, 1.5, 0,
                List.of(10d, 10d, 10d, 10d, 10d, 10d, 10d), 0, 0, "ok"
        ))), 0L);
        assertTrue(sync.v1DiagnosticState().isAuthorizedAndEnabled());
        sync.onDisconnect();
        assertNull(sync.v1DiagnosticState().getLatestTrialState());
        assertFalse(sync.v1DiagnosticState().isAuthorizedAndEnabled());
    }
}
