package com.isekai.combat.client;

import com.isekai.combat.client.ui.V1DiagnosticScreen;
import com.isekai.combat.shared.protocol.CombatPacketCodec.JudgmentLogWireEntry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class V1DiagnosticScreenLogicTest {

    @Test
    void testGolemPatternsAndPresetsAlignedToCanonicalFive() {
        List<String> patterns = Arrays.asList(V1DiagnosticScreen.golemPatternsSnapshot());
        assertEquals(List.of(
                "AUTO",
                "HAMLET_GOLEM_FRONT_SMASH",
                "HAMLET_GOLEM_BLADE_SLASH",
                "HAMLET_GOLEM_HEAVY_CLEAVE",
                "HAMLET_GOLEM_WIDE_SHOCKWAVE",
                "HAMLET_GOLEM_DUAL_OVERLAP"
        ), patterns);
        assertFalse(patterns.contains("HAMLET_GOLEM_WIDE_QUAKE"));

        for (String pat : patterns) {
            String label = V1DiagnosticScreen.shortPatternLabel(pat);
            assertNotNull(label);
            assertFalse(label.isBlank());
            assertTrue(label.length() <= 12, "compact label fits button width: " + label);
        }

        Set<String> presets = Set.of(V1DiagnosticScreen.presetIdsSnapshot());
        assertTrue(presets.contains("golem_wide_shockwave"));
        assertTrue(presets.contains("golem_dual_overlap"));
        assertFalse(presets.contains("golem_wide_quake"));
    }

    @Test
    void testLayoutFitsInnerWidthAt1152x720GuiScale2() {
        int scaledWidth = 576; // 1152 / guiScale 2
        int innerW = V1DiagnosticScreen.computeInnerWidth(scaledWidth);
        assertEquals(322, innerW);

        assertTrue(V1DiagnosticScreen.maxRightEdgeStatsRow1(innerW) <= innerW, "Stats Row 1 fits innerW");
        assertTrue(V1DiagnosticScreen.maxRightEdgeStatsRow2(innerW) <= innerW, "Stats Row 2 fits innerW");
        assertTrue(V1DiagnosticScreen.maxRightEdgeStatsRow3(innerW) <= innerW, "Stats Row 3 fits innerW (no Sync overflow)");
        assertTrue(V1DiagnosticScreen.maxRightEdgeResetsRow1(innerW) <= innerW, "Resets Row 1 fits innerW (no Draw overflow)");
        assertTrue(V1DiagnosticScreen.maxRightEdgeLogsRow1(innerW) <= innerW, "Logs Row 1 fits innerW");
    }

    @Test
    void testLogScrollClampingAndNewestFirstForwardSlicing() {
        List<JudgmentLogWireEntry> newestFirst = new ArrayList<>();
        for (long id = 52; id >= 35; id--) {
            newestFirst.add(new JudgmentLogWireEntry(
                    id, 2L, "baseline", 200L + id, "HIT_" + id,
                    UUID.randomUUID(), UUID.randomUUID(), "ACTIVE", "HEAD",
                    true, "NONE", false, 50.0, 40.0, 100.0, 90.0,
                    false, "NONE", 1L, 1, 10.0, 16.0, "ok"
            ));
        }

        assertEquals(0, V1DiagnosticScreen.clampLogScrollOffset(-5, 18, 8));
        assertEquals(10, V1DiagnosticScreen.clampLogScrollOffset(99, 18, 8));
        assertEquals(0, V1DiagnosticScreen.clampLogScrollOffset(4, 5, 8));

        List<JudgmentLogWireEntry> page0 = V1DiagnosticScreen.sliceLogsForDisplay(newestFirst, 0, 8);
        assertEquals(8, page0.size());
        assertEquals(52L, page0.get(0).entryId(), "row 0 is newest #52");
        assertEquals(45L, page0.get(7).entryId(), "row 7 is #45");

        List<JudgmentLogWireEntry> page1 = V1DiagnosticScreen.sliceLogsForDisplay(newestFirst, 8, 8);
        assertEquals(8, page1.size());
        assertEquals(44L, page1.get(0).entryId());
        assertEquals(37L, page1.get(7).entryId());

        List<JudgmentLogWireEntry> tail = V1DiagnosticScreen.sliceLogsForDisplay(newestFirst, 99, 8);
        assertEquals(8, tail.size());
        assertEquals(42L, tail.get(0).entryId());
        assertEquals(35L, tail.get(7).entryId());

        String formatted = V1DiagnosticScreen.formatLogLine(page0.get(0));
        assertTrue(formatted.startsWith("#52 g2 t252 HIT_52"));
        assertTrue(formatted.length() <= 68);
    }
}
