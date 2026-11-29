package com.isekai.combat.client;

import com.isekai.combat.client.config.CombatClientConfig;
import com.isekai.combat.client.input.CombatInputController;
import com.isekai.combat.client.input.CombatKeybinds;
import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.client.net.ClientSyncController;
import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatSnapshot;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class CombatInputControllerTest {

    @Test
    void testSkillGestureWindowNoneInsideWindowAndDefaultFallbackOnFinalTick() {
        assertEquals(CombatChannelConstants.GESTURE_NONE,
                CombatInputController.quantizeGestureDir(0.0f, 10, false));
        assertEquals(CombatChannelConstants.GESTURE_LEFT,
                CombatInputController.quantizeGestureDir(-15.0f, 10, false));
        assertEquals(CombatChannelConstants.GESTURE_RIGHT,
                CombatInputController.quantizeGestureDir(15.0f, 10, false));
        assertEquals(CombatChannelConstants.GESTURE_DEFAULT,
                CombatInputController.quantizeGestureDir(0.0f, 1, true));
        assertEquals(CombatChannelConstants.GESTURE_NONE,
                CombatInputController.quantizeGestureDir(0.0f, 0, false));

        ClientSyncController sync = new ClientSyncController();
        CombatKeybinds keybinds = new CombatKeybinds(new CombatClientConfig(), Path.of("build", "tmp-keybinds.json"));
        CombatInputController ctrl = new CombatInputController(sync, keybinds);
        List<C2sInputFrame> frames = new ArrayList<>();
        sync.setTestInputSink(frames::add);

        ctrl.beginSkillWindowForTest(3);
        ctrl.tickCombatInputForTest(0);
        ctrl.tickCombatInputForTest(0);
        ctrl.tickCombatInputForTest(0);
        assertEquals(3, frames.size());
        assertEquals(CombatChannelConstants.GESTURE_NONE, frames.get(0).skillGestureDir());
        assertEquals(CombatChannelConstants.GESTURE_NONE, frames.get(1).skillGestureDir());
        assertEquals(CombatChannelConstants.GESTURE_DEFAULT, frames.get(2).skillGestureDir());
    }

    @Test
    void testMouseDeltaCurveSendsPerTickIncrementalDeltas() {
        ClientSyncController sync = new ClientSyncController();
        CombatClientConfig cfg = new CombatClientConfig();
        cfg.curveSensitivity = 1.0f;
        CombatKeybinds keybinds = new CombatKeybinds(cfg, Path.of("build", "tmp-keybinds-curve.json"));
        CombatInputController ctrl = new CombatInputController(sync, keybinds);
        List<C2sInputFrame> frames = new ArrayList<>();
        sync.setTestInputSink(frames::add);

        ctrl.beginCurveWindowForTest(3);
        ctrl.onPlayerMouseDelta(20.0, 0.0); // 20 * 0.15 = +3.0 deg
        ctrl.tickCombatInputForTest(0);
        ctrl.onPlayerMouseDelta(10.0, 0.0); // 10 * 0.15 = +1.5 deg incremental (NOT +4.5!)
        ctrl.tickCombatInputForTest(0);
        ctrl.tickCombatInputForTest(0);     // no mouse movement -> 0.0 incremental

        assertEquals(3, frames.size());
        assertEquals(3.0f, frames.get(0).mouseDeltaYaw(), 1e-4f);
        assertEquals(1.5f, frames.get(1).mouseDeltaYaw(), 1e-4f);
        assertEquals(0.0f, frames.get(2).mouseDeltaYaw(), 1e-4f);
    }

    @Test
    void testBuildFlagsOmitsAmbientDrawFlag() {
        int flags = CombatInputController.buildFlags(0, CombatChannelConstants.MOVE_MASK_BACK);
        assertEquals(0, flags & CombatChannelConstants.IN_FLAG_DRAW);
        assertNotEquals(0, flags & CombatChannelConstants.IN_FLAG_BACK_INPUT);
    }

    @Test
    void testSkillTriggerSuppressesSameTickActionNoneAndClearsPriorCurveWindow() {
        ClientSyncController sync = new ClientSyncController();
        CombatClientConfig cfg = new CombatClientConfig();
        cfg.curveSensitivity = 1.0f;
        CombatKeybinds keybinds = new CombatKeybinds(cfg, Path.of("build", "tmp-keybinds-skill.json"));
        CombatInputController ctrl = new CombatInputController(sync, keybinds);
        List<C2sInputFrame> frames = new ArrayList<>();
        sync.setTestInputSink(frames::add);

        // Simulate an active slash curve window before SKILL is triggered
        ctrl.beginCurveWindowForTest(3);
        ctrl.dispatchSkillTriggerForTest(0, true);
        // Same-tick window step must NOT emit a duplicate ACTION_NONE frame
        ctrl.tickClientWindowStepForTest(0);
        assertEquals(1, frames.size(), "trigger tick emits exactly 1 ACTION_SKILL frame");
        assertEquals(CombatChannelConstants.ACTION_SKILL, frames.get(0).attackAction());
        assertEquals(CombatChannelConstants.GESTURE_NONE, frames.get(0).skillGestureDir());

        // Subsequent 15 ticks emit 15 ACTION_NONE frames (14 NONE + final DEFAULT)
        for (int t = 1; t <= 15; t++) {
            ctrl.tickClientWindowStepForTest(0);
        }
        assertEquals(16, frames.size(), "1 ACTION_SKILL + 15 ACTION_NONE follow-up ticks");
        for (int i = 1; i <= 14; i++) {
            assertEquals(CombatChannelConstants.ACTION_NONE, frames.get(i).attackAction());
            assertEquals(CombatChannelConstants.GESTURE_NONE, frames.get(i).skillGestureDir());
        }
        assertEquals(CombatChannelConstants.ACTION_NONE, frames.get(15).attackAction());
        assertEquals(CombatChannelConstants.GESTURE_DEFAULT, frames.get(15).skillGestureDir());

        // Tick 16 emits nothing
        ctrl.tickClientWindowStepForTest(0);
        assertEquals(16, frames.size());
    }

    @Test
    void testMouseDeltaDuringSkillWindowScalesCameraAndTriggersLeftRightGesture() {
        ClientSyncController sync = new ClientSyncController();
        CombatClientConfig cfg = new CombatClientConfig();
        cfg.curveSensitivity = 1.0f;
        CombatKeybinds keybinds = new CombatKeybinds(cfg, Path.of("build", "tmp-keybinds-skill-gesture.json"));
        CombatInputController ctrl = new CombatInputController(sync, keybinds);
        List<C2sInputFrame> frames = new ArrayList<>();
        sync.setTestInputSink(frames::add);

        ctrl.dispatchSkillTriggerForTest(0, true);
        ctrl.tickClientWindowStepForTest(0); // same tick suppressed
        double scale = ctrl.onPlayerMouseDelta(-20.0, 0.0);
        assertEquals(0.45, scale, 1e-6, "mouse delta during skill gesture returns 0.45 scale");
        ctrl.tickClientWindowStepForTest(0);
        assertEquals(2, frames.size());
        assertEquals(CombatChannelConstants.GESTURE_LEFT, frames.get(1).skillGestureDir());

        ctrl.dispatchSkillTriggerForTest(0, true);
        ctrl.tickClientWindowStepForTest(0);
        ctrl.onPlayerMouseDelta(20.0, 0.0);
        ctrl.tickClientWindowStepForTest(0);
        assertEquals(CombatChannelConstants.GESTURE_RIGHT, frames.get(3).skillGestureDir());
    }

    @Test
    void testStepLocalGearBufferPreviewBlockedUnderCriticalStagger() {
        ClientCombatState st = new ClientCombatState();
        st.applySnapshot(new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                10L, 1, 1L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN | CombatChannelConstants.SNAP_FLAG_CRITICAL_STAGGER,
                100f, 100f,
                1, 1, -1, -1, 0,
                50f, 50f, 100f, 100f, 100f, 100f,
                10f, 16f
        ));
        assertTrue(st.isCriticallyStaggered());
        CombatInputController.stepLocalGearBufferPreview(st, +1, 0);
        assertEquals(0, st.getBufRemTicks(), "local gear buffer preview blocked during critical stagger");
        assertEquals(-1, st.getBufSpeedGear());
    }
}
