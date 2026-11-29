package com.isekai.combat.client.ui;

import com.isekai.combat.client.config.CombatClientConfig.InputBinding;
import com.isekai.combat.client.input.CombatKeybinds;
import com.isekai.combat.client.input.CombatKeybinds.Action;
import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.client.net.ClientSyncController;
import com.isekai.combat.client.net.V1DiagnosticState;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.JudgmentLogWireEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1ToolAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1TrialState;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Separated Black-Iron (#16181C), Weathered Brass (#9E8654), and Aged Parchment (#D8CFBE)
 * V1 Diagnostic & Keybind Configuration Screen.
 */
public final class V1DiagnosticScreen extends Screen {

    private static final int COL_IRON = 0xFF16181C;
    private static final int COL_IRON_INK = 0xFF2A2D34;
    private static final int COL_BRASS = 0xFF9E8654;
    private static final int COL_PARCHMENT = 0xFFD8CFBE;
    private static final int COL_CRIMSON_INK = 0xFF7A161E;

    public enum Tab {
        KEYBINDS("Keybinds"),
        STATS("Stats"),
        RESETS("Resets"),
        LOG("Logs");

        final String title;

        Tab(String title) {
            this.title = title;
        }
    }

    private static final String[] STAT_KEYS = {"STR", "AGI", "MANA", "VIT", "DEX", "DEF", "REACTION", "INSIGHT"};
    private static final String[] PRESET_IDS = {
            "baseline", "control_below", "control_at", "control_above",
            "str_low", "str_high", "agi_low", "agi_high",
            "vit_low", "vit_high", "dex_low", "dex_high",
            "def_low", "def_high", "reaction_below", "reaction_at", "reaction_above",
            "insight_below", "insight_at", "insight_above",
            "pvp_insight_s1", "pvp_insight_s2", "pvp_insight_s3", "pvp_insight_s4",
            "armor_none", "armor_light", "armor_medium", "armor_heavy",
            "golem_front_smash", "golem_blade_slash", "golem_heavy_cleave",
            "golem_wide_shockwave", "golem_dual_overlap"
    };
    private static final String[] GOLEM_PATTERNS = {
            "AUTO",
            "HAMLET_GOLEM_FRONT_SMASH",
            "HAMLET_GOLEM_BLADE_SLASH",
            "HAMLET_GOLEM_HEAVY_CLEAVE",
            "HAMLET_GOLEM_WIDE_SHOCKWAVE",
            "HAMLET_GOLEM_DUAL_OVERLAP"
    };

    private final ClientSyncController syncController;
    private final CombatKeybinds keybinds;
    private Tab activeTab = Tab.KEYBINDS;
    private Action capturingAction = null;
    private String statusMessage = "";

    private boolean targetOpponent = false;
    private int selectedStatIdx = 0;
    private int selectedPresetIdx = 0;
    private int selectedPatternIdx = 0;
    private int logScrollOffset = 0;
    private long lastOlderRequestMs = 0L;

    public V1DiagnosticScreen(ClientSyncController syncController, CombatKeybinds keybinds) {
        super(Component.literal("V1 Combat Diagnostic & Configuration"));
        this.syncController = syncController;
        this.keybinds = keybinds;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        super.init();
        clearWidgets();

        if (activeTab != Tab.KEYBINDS && syncController.isConnected() && syncController.isHandshakeAccepted()) {
            syncController.requestV1State(activeTab == Tab.LOG, CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES);
        }

        int x0 = Math.round(this.width * 0.19f);
        int y0 = Math.round(this.height * 0.14f);
        int x1 = Math.round(this.width * 0.81f);
        int y1 = Math.round(this.height * 0.72f);

        int margin = 12;
        int ix0 = x0 + margin + 6;
        int iy0 = y0 + margin + 20;
        int ix1 = x1 - margin - 6;
        int innerW = Math.max(120, ix1 - ix0);

        // Tab header buttons
        int tabCount = Tab.values().length;
        int tabW = (innerW - 60) / tabCount;
        for (int i = 0; i < tabCount; i++) {
            Tab tab = Tab.values()[i];
            String label = (tab == activeTab) ? ("[" + tab.title + "]") : tab.title;
            addRenderableWidget(Button.builder(Component.literal(label), b -> {
                this.activeTab = tab;
                this.capturingAction = null;
                this.init();
            }).bounds(ix0 + i * (tabW + 2), iy0, tabW, 16).build());
        }

        // Close button
        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
                .bounds(ix1 - 46, iy0, 46, 16).build());

        int bodyY = iy0 + 22;

        if (activeTab == Tab.KEYBINDS) {
            Action[] actions = Action.values();
            int colW = (innerW - 8) / 2;
            for (int i = 0; i < actions.length; i++) {
                Action act = actions[i];
                int col = i % 2;
                int row = i / 2;
                int bx = ix0 + col * (colW + 8);
                int by = bodyY + row * 19;
                String bindText = (capturingAction == act)
                        ? "<Press Key / Wheel / MB4..5>"
                        : act.label() + ": " + keybinds.getBinding(act).displayName();
                addRenderableWidget(Button.builder(Component.literal(bindText), b -> {
                    this.capturingAction = act;
                    this.statusMessage = "Waiting for input for " + act.label() + " (ESC cancels)";
                    this.init();
                }).bounds(bx, by, colW, 17).build());
            }

            int footerY = y1 - margin - 22;
            addRenderableWidget(Button.builder(
                    Component.literal("3rd-Person: " + (keybinds.config().thirdPersonInCombat ? "ON" : "OFF")),
                    b -> {
                        keybinds.config().thirdPersonInCombat = !keybinds.config().thirdPersonInCombat;
                        keybinds.save();
                        this.init();
                    }).bounds(ix0, footerY, 108, 16).build());

            addRenderableWidget(Button.builder(
                    Component.literal("Hide Nametags: " + (keybinds.config().hideNametagsInCombat ? "ON" : "OFF")),
                    b -> {
                        keybinds.config().hideNametagsInCombat = !keybinds.config().hideNametagsInCombat;
                        keybinds.save();
                        this.init();
                    }).bounds(ix0 + 112, footerY, 118, 16).build());

            addRenderableWidget(Button.builder(Component.literal("Reset Defaults"), b -> {
                keybinds.resetDefaults();
                this.capturingAction = null;
                this.statusMessage = "Restored default Wheel/MB4/MB5/Key bindings";
                this.init();
            }).bounds(ix1 - 92, footerY, 92, 16).build());
        } else if (activeTab == Tab.STATS) {
            initStatsTab(ix0, innerW, bodyY);
        } else if (activeTab == Tab.RESETS) {
            initResetsTab(ix0, innerW, bodyY);
        } else if (activeTab == Tab.LOG) {
            initLogsTab(ix0, innerW, bodyY);
        }
    }

    private void initStatsTab(int ix0, int innerW, int bodyY) {
        int r1 = bodyY + 30;
        int wScope = 80;
        int wStat = 90;
        int wStep = 34;
        addRenderableWidget(Button.builder(Component.literal("Who:" + (targetOpponent ? "Opp" : "Self")), b -> {
            targetOpponent = !targetOpponent;
            this.init();
        }).bounds(ix0, r1, wScope, 16).build());

        addRenderableWidget(Button.builder(Component.literal("Stat:" + STAT_KEYS[selectedStatIdx]), b -> {
            selectedStatIdx = (selectedStatIdx + 1) % STAT_KEYS.length;
            this.init();
        }).bounds(ix0 + wScope + 3, r1, wStat, 16).build());

        int sx = ix0 + wScope + wStat + 6;
        addRenderableWidget(Button.builder(Component.literal("-10"), b -> adjustSelectedStat(-10.0))
                .bounds(sx, r1, wStep, 16).build());
        addRenderableWidget(Button.builder(Component.literal("-1"), b -> adjustSelectedStat(-1.0))
                .bounds(sx + wStep + 2, r1, wStep, 16).build());
        addRenderableWidget(Button.builder(Component.literal("+1"), b -> adjustSelectedStat(+1.0))
                .bounds(sx + (wStep + 2) * 2, r1, wStep, 16).build());
        addRenderableWidget(Button.builder(Component.literal("+10"), b -> adjustSelectedStat(+10.0))
                .bounds(sx + (wStep + 2) * 3, r1, wStep, 16).build());

        // Row 2: Control override / Clear + Preset selector & Apply
        int r2 = bodyY + 49;
        addRenderableWidget(Button.builder(Component.literal("Ctrl-2"), b -> adjustControlOverride(-2.0))
                .bounds(ix0, r2, 48, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Ctrl+2"), b -> adjustControlOverride(+2.0))
                .bounds(ix0 + 50, r2, 48, 16).build());
        addRenderableWidget(Button.builder(Component.literal("ClrCtrl"), b -> {
            sendAction("CONTROL_CLEAR", "", currentTargetUuid(), 0.0, "", false);
        }).bounds(ix0 + 100, r2, 52, 16).build());

        String pId = PRESET_IDS[selectedPresetIdx];
        String pShort = pId.length() > 15 ? pId.substring(0, 15) : pId;
        int presetBtnW = Math.max(90, innerW - 216);
        addRenderableWidget(Button.builder(Component.literal("Pre:" + pShort), b -> {
            selectedPresetIdx = (selectedPresetIdx + 1) % PRESET_IDS.length;
            this.init();
        }).bounds(ix0 + 156, r2, presetBtnW, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Apply"), b -> {
            sendAction("PRESET_APPLY", PRESET_IDS[selectedPresetIdx], null, 0.0, PRESET_IDS[selectedPresetIdx], false);
        }).bounds(ix0 + 158 + presetBtnW, r2, 54, 16).build());

        // Row 3: Golem options + Refresh (fits innerW=322 cleanly)
        int r3 = bodyY + 68;
        String patShort = shortPatternLabel(GOLEM_PATTERNS[selectedPatternIdx]);
        addRenderableWidget(Button.builder(Component.literal("Pat:" + patShort), b -> {
            selectedPatternIdx = (selectedPatternIdx + 1) % GOLEM_PATTERNS.length;
            String pat = GOLEM_PATTERNS[selectedPatternIdx];
            b.setMessage(Component.literal("Pat:" + shortPatternLabel(pat)));
            sendAction("GOLEM_OPT_SET", "locked_pattern", null, 0.0, pat, false);
        }).bounds(ix0, r3, 94, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Wpn"), b -> {
            S2cV1TrialState ts = syncController.v1DiagnosticState().getLatestTrialState();
            boolean next = ts == null || !ts.golemWeaponed();
            sendAction("GOLEM_OPT_SET", "weaponed", null, 0.0, String.valueOf(next), next);
        }).bounds(ix0 + 96, r3, 32, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Ddg"), b -> {
            S2cV1TrialState ts = syncController.v1DiagnosticState().getLatestTrialState();
            boolean next = ts == null || !ts.golemBaseDodgeAi();
            sendAction("GOLEM_OPT_SET", "base_dodge_ai", null, 0.0, String.valueOf(next), next);
        }).bounds(ix0 + 130, r3, 36, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Pwr+"), b -> {
            S2cV1TrialState ts = syncController.v1DiagnosticState().getLatestTrialState();
            int next = ts == null ? 0 : ((ts.golemPowerGearOverride() + 2) % 5) - 1;
            sendAction("GOLEM_OPT_SET", "power_gear_override", null, next, String.valueOf(next), false);
        }).bounds(ix0 + 168, r3, 34, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Shl+"), b -> {
            S2cV1TrialState ts = syncController.v1DiagnosticState().getLatestTrialState();
            double cur = ts != null ? ts.golemShellHardness() : 0.45;
            double next = (cur + 0.15 > 0.85) ? 0.0 : cur + 0.15;
            sendAction("GOLEM_OPT_SET", "shell_hardness", null, next, String.valueOf(next), false);
        }).bounds(ix0 + 204, r3, 34, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Vit+"), b -> {
            S2cV1TrialState ts = syncController.v1DiagnosticState().getLatestTrialState();
            int next = ts == null ? 1 : (ts.golemExposedVitalMask() + 1) % 8;
            sendAction("GOLEM_OPT_SET", "vital_mask", null, next, String.valueOf(next), false);
        }).bounds(ix0 + 240, r3, 34, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Sync"), b -> {
            syncController.requestV1State(false, 0);
            statusMessage = "Requested V1 trial state";
        }).bounds(ix0 + 276, r3, Math.max(40, innerW - 276), 16).build());
    }

    private void initResetsTab(int ix0, int innerW, int bodyY) {
        // Row 1: Hub Mode / Kit / Swordsman (fits innerW=322 cleanly)
        int r1 = bodyY + 30;
        addRenderableWidget(Button.builder(Component.literal("Mode:Golem"), b ->
                sendAction("HUB_SELECT_MODE", "", null, 0.0, "GOLEM_PVE", false))
                .bounds(ix0, r1, 70, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Mode:PvP"), b ->
                sendAction("HUB_SELECT_MODE", "", null, 0.0, "HUMANOID_PVP", false))
                .bounds(ix0 + 73, r1, 62, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Give Kit"), b ->
                sendAction("HUB_GIVE_KIT", "", null, 0.0, "", false))
                .bounds(ix0 + 138, r1, 56, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Swordsman"), b ->
                sendAction("ADVANCE_SWORDSMAN", "", null, 0.0, "", false))
                .bounds(ix0 + 197, r1, 68, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Draw"), b ->
                sendAction("TOGGLE_COMBAT", "", null, 0.0, "", false))
                .bounds(ix0 + 268, r1, Math.max(46, innerW - 268), 16).build());

        // Row 2: 6 Independent Resource Resets
        int r2 = bodyY + 50;
        int rw = Math.max(46, (innerW - 15) / 6);
        String[] resKeys = {"hp", "defense", "stamina", "stagger", "speed_gear", "power_gear"};
        String[] resLabels = {"HP", "Def", "Stam", "Stag", "SpdG", "PwrG"};
        for (int i = 0; i < resKeys.length; i++) {
            String key = resKeys[i];
            addRenderableWidget(Button.builder(Component.literal("R:" + resLabels[i]), b ->
                    sendAction("RESOURCE_RESET", key, null, 0.0, key, false))
                    .bounds(ix0 + i * (rw + 3), r2, rw, 16).build());
        }

        // Row 3: Atomic Episode Reset vs Separate Unemployed Reset
        int r3 = bodyY + 70;
        int half = (innerW - 6) / 2;
        addRenderableWidget(Button.builder(Component.literal("Atomic Episode Reset (Gen++)"), b ->
                sendAction("EPISODE_RESET", "", null, 0.0, "", false))
                .bounds(ix0, r3, half, 17).build());
        addRenderableWidget(Button.builder(Component.literal("Return to Unemployed"), b ->
                sendAction("RESET_UNEMPLOYED", "", null, 0.0, "", false))
                .bounds(ix0 + half + 6, r3, half, 17).build());

        // Row 4: V1-4 Scenario Launcher
        int r4 = bodyY + 91;
        int sw = Math.max(60, (innerW - 12) / 5);
        addRenderableWidget(Button.builder(Component.literal("3rd Join"), b ->
                sendAction("SCENARIO_CMD", "3rd_join", null, 0.0, "3rd_join", false))
                .bounds(ix0, r4, sw, 16).build());
        addRenderableWidget(Button.builder(Component.literal("3rd Leave"), b ->
                sendAction("SCENARIO_CMD", "3rd_leave", null, 0.0, "3rd_leave", false))
                .bounds(ix0 + (sw + 3), r4, sw, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Golem Int"), b ->
                sendAction("SCENARIO_CMD", "golem_interrupt", null, 0.0, "golem_interrupt", false))
                .bounds(ix0 + (sw + 3) * 2, r4, sw, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Golem Res"), b ->
                sendAction("SCENARIO_CMD", "golem_resume", null, 0.0, "golem_resume", false))
                .bounds(ix0 + (sw + 3) * 3, r4, sw, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Sync"), b -> {
            syncController.requestV1State(false, 0);
            statusMessage = "Requested V1 trial state";
        }).bounds(ix0 + (sw + 3) * 4, r4, sw, 16).build());
    }

    private void initLogsTab(int ix0, int innerW, int bodyY) {
        addRenderableWidget(Button.builder(Component.literal("Refresh"), b -> {
            syncController.requestV1State(true, CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES);
            statusMessage = "Requested judgment log batch";
        }).bounds(ix0, bodyY + 2, 62, 16).build());

        addRenderableWidget(Button.builder(Component.literal("Clear"), b -> {
            this.logScrollOffset = 0;
            sendAction("LOG_CLEAR", "", null, 0.0, "", false);
        }).bounds(ix0 + 65, bodyY + 2, 52, 16).build());

        addRenderableWidget(Button.builder(Component.literal("Newer"), b -> {
            this.logScrollOffset = Math.max(0, this.logScrollOffset - 8);
        }).bounds(ix0 + 120, bodyY + 2, 48, 16).build());

        addRenderableWidget(Button.builder(Component.literal("Older"), b -> {
            V1DiagnosticState diag = syncController.v1DiagnosticState();
            List<JudgmentLogWireEntry> cached = diag.getJudgmentLogsSnapshot();
            int maxOff = Math.max(0, cached.size() - 8);
            this.logScrollOffset = Math.min(maxOff, this.logScrollOffset + 8);
            if (this.logScrollOffset + 8 >= cached.size() && diag.getOldestCachedLogSeq() > 1L) {
                syncController.requestOlderV1Logs(CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES);
                statusMessage = "Requested older judgment logs";
            }
        }).bounds(ix0 + 171, bodyY + 2, 48, 16).build());

        addRenderableWidget(Button.builder(Component.literal("Insight Filter"), b -> {
            ClientCombatState st = syncController.combatState();
            int next = (st.getLocalPlayerInsightLevel() % 3) + 1;
            st.setLocalPlayerInsightLevel(next);
            statusMessage = "Client Insight display tier = " + next;
        }).bounds(ix0 + 222, bodyY + 2, Math.max(76, innerW - 222), 16).build());
    }

    private UUID currentTargetUuid() {
        if (!targetOpponent) {
            return null;
        }
        S2cV1TrialState ts = syncController.v1DiagnosticState().getLatestTrialState();
        return ts != null ? ts.targetHumanoidId() : null;
    }

    private void adjustSelectedStat(double delta) {
        S2cV1TrialState ts = syncController.v1DiagnosticState().getLatestTrialState();
        double base = 10.0;
        if (ts != null) {
            List<Double> list = targetOpponent ? ts.humanoidStats() : ts.selfRawStats();
            if (list != null && selectedStatIdx < list.size()) {
                base = list.get(selectedStatIdx);
            }
        }
        double next = Math.max(1.0, Math.min(1000.0, Math.round((base + delta) * 100.0) / 100.0));
        sendAction("STAT_SET", STAT_KEYS[selectedStatIdx], currentTargetUuid(), next, "", false);
    }

    private void adjustControlOverride(double delta) {
        S2cV1TrialState ts = syncController.v1DiagnosticState().getLatestTrialState();
        double base = (ts != null) ? (targetOpponent ? ts.humanoidControl() : ts.selfEffControl()) : 16.0;
        double next = Math.max(0.0, Math.min(1000.0, Math.round((base + delta) * 100.0) / 100.0));
        sendAction("CONTROL_OVERRIDE", "CONTROL", currentTargetUuid(), next, "", false);
    }

    private void sendAction(String actionId, String key, UUID targetId, double num, String str, boolean bool) {
        if (!syncController.isConnected() || !syncController.isHandshakeAccepted()) {
            statusMessage = "Not connected to V1 combat server";
            return;
        }
        syncController.sendV1ToolAction(actionId, key, targetId, num, str, bool);
        syncController.requestV1State(activeTab == Tab.LOG, CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES);
        statusMessage = "Sent " + actionId + (key.isEmpty() ? "" : (" [" + key + "]"));
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Intentionally suppress full-screen blur/tint so gameplay silhouette remains unpolluted outside MENU_OVERLAY_ROI
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x0 = Math.round(this.width * 0.19f);
        int y0 = Math.round(this.height * 0.14f);
        int x1 = Math.round(this.width * 0.81f);
        int y1 = Math.round(this.height * 0.72f);
        int margin = 12;

        // Outer Oxidized Black-Iron Bezel (#16181C) + Brass Trim (#9E8654) + Corner Rivets
        graphics.fill(x0, y0, x1, y1, COL_IRON);
        drawOutline(graphics, x0, y0, x1, y1, 2, COL_BRASS);
        drawRivet(graphics, x0 + 5, y0 + 5);
        drawRivet(graphics, x1 - 7, y0 + 5);
        drawRivet(graphics, x0 + 5, y1 - 7);
        drawRivet(graphics, x1 - 7, y1 - 7);

        // Inner Aged Parchment Folio (#D8CFBE) + Dark Ink Rule (#2A2D34)
        int px0 = x0 + margin;
        int py0 = y0 + margin;
        int px1 = x1 - margin;
        int py1 = y1 - margin;
        graphics.fill(px0, py0, px1, py1, COL_PARCHMENT);
        drawOutline(graphics, px0, py0, px1, py1, 1, COL_IRON_INK);

        // Title header in dark iron ink (no drop shadow on parchment)
        graphics.drawString(this.font, "V1 COMBAT DIAGNOSTIC & CONTROL LEDGER", px0 + 8, py0 + 6, COL_IRON, false);
        graphics.fill(px0 + 6, py0 + 16, px1 - 6, py0 + 17, COL_IRON_INK);

        super.render(graphics, mouseX, mouseY, partialTick);

        int ix0 = px0 + 8;
        int bodyY = py0 + 44;
        ClientCombatState st = syncController.combatState();
        V1DiagnosticState diag = syncController.v1DiagnosticState();
        S2cV1TrialState ts = diag.getLatestTrialState();
        S2cV1ToolAck ack = diag.getLatestAck();

        if (activeTab == Tab.STATS) {
            if (ts == null) {
                graphics.drawString(this.font, String.format(Locale.ROOT,
                        "HP:%.0f%% Stam:%.0f%% Def:%.0f%% Stag:%.0f%%  Sync:%s RTT:%.1fms",
                        st.getHpRatio() * 100f, st.getStaminaRatio() * 100f,
                        st.getDefenseRatio() * 100f, st.getStaggerRatio() * 100f,
                        syncController.isHandshakeAccepted(), syncController.getMedianRttMs()), ix0, bodyY + 2, COL_IRON, false);
                graphics.drawString(this.font, "Waiting for S2C_V1_TRIAL_STATE (0x8B) or server V1 tools disabled.", ix0, bodyY + 14, COL_CRIMSON_INK, false);
            } else if (!ts.v1ToolsEnabled() || !ts.authorized()) {
                graphics.drawString(this.font, "V1 Tools Unavailable: " + ts.statusDetail(), ix0, bodyY + 2, COL_CRIMSON_INK, false);
                graphics.drawString(this.font, "v1ToolsEnabled=" + ts.v1ToolsEnabled() + " authorized=" + ts.authorized(), ix0, bodyY + 14, COL_IRON_INK, false);
            } else {
                String chogo = ts.chogosokUnlocked() ? "UNLOCKED" : "LOCKED";
                graphics.drawString(this.font, String.format(Locale.ROOT,
                        "Mode:%s Class:%s Lv%d(%d/%d) Pre:%s CHOGOSOK:%s",
                        ts.activeMode(), ts.jobClassId(), ts.level(), ts.xp(), ts.xpForNext(), ts.activePresetId(), chogo),
                        ix0, bodyY + 2, COL_IRON, false);
                double engAgi = targetOpponent ? ts.humanoidEngagementAgi() : ts.selfEngagementAgi();
                double effCtrl = targetOpponent ? ts.humanoidControl() : ts.selfEffControl();
                String ctrlTag = (!targetOpponent && ts.selfControlOverridden())
                        ? String.format(Locale.ROOT, "OVR(%.1f vs der %.1f)", ts.selfEffControl(), ts.selfDerivedControl())
                        : String.format(Locale.ROOT, "%.1f(thr %.0f)", effCtrl, ts.chogosokThreshold());
                graphics.drawString(this.font, String.format(Locale.ROOT,
                        "%s EngAGI:%.1f Ctrl:%s Opp:%s(n=%d)",
                        targetOpponent ? "Opp" : "Self", engAgi, ctrlTag,
                        ts.targetHumanoidId() != null ? "alive" : "none", ts.activeHumanoidCount()),
                        ix0, bodyY + 14, COL_IRON_INK, false);

                List<Double> raw = targetOpponent ? ts.humanoidStats() : ts.selfRawStats();
                List<Double> eff = targetOpponent ? ts.humanoidStats() : ts.selfEffStats();
                if (raw != null && raw.size() >= 8 && eff != null && eff.size() >= 8) {
                    graphics.drawString(this.font, String.format(Locale.ROOT,
                            "STR %.0f/%.0f AGI %.0f/%.0f MANA %.0f/%.0f VIT %.0f/%.0f",
                            raw.get(0), eff.get(0), raw.get(1), eff.get(1),
                            raw.get(2), eff.get(2), raw.get(3), eff.get(3)), ix0, bodyY + 88, COL_IRON, false);
                    graphics.drawString(this.font, String.format(Locale.ROOT,
                            "DEX %.0f/%.0f DEF %.0f/%.0f REA %.0f/%.0f INS %.0f/%.0f",
                            raw.get(4), eff.get(4), raw.get(5), eff.get(5),
                            raw.get(6), eff.get(6), raw.get(7), eff.get(7)), ix0, bodyY + 100, COL_IRON, false);
                }
                graphics.drawString(this.font, String.format(Locale.ROOT,
                        "Golem[%s] Wpn:%s Ddg:%s Pwr:%d Shl:%.2f Def:%.0f Vit:0x%X",
                        ts.golemLockedPatternId().isEmpty() ? "AUTO" : ts.golemLockedPatternId().replace("HAMLET_GOLEM_", ""),
                        ts.golemWeaponed(), ts.golemBaseDodgeAi(), ts.golemPowerGearOverride(),
                        ts.golemShellHardness(), ts.golemMaxDefense(), ts.golemExposedVitalMask()),
                        ix0, bodyY + 112, COL_IRON_INK, false);
            }
        } else if (activeTab == Tab.RESETS) {
            long gen = ts != null ? ts.episodeGenId() : st.getEpisodeGenId();
            String mode = ts != null ? ts.activeMode() : "UNKNOWN";
            String cls = ts != null ? ts.jobClassId() : "-";
            int cid = ts != null ? ts.circleId() : 0;
            int cst = ts != null ? ts.circleState() : 0;
            graphics.drawString(this.font, String.format(Locale.ROOT,
                    "EpisodeGen:%d  Mode:%s  Class:%s  Circle:%d(state=%d)",
                    gen, mode, cls, cid, cst), ix0, bodyY + 2, COL_IRON, false);
            graphics.drawString(this.font, String.format(Locale.ROOT,
                    "GolemAlive:%s  Humanoids:%d  HP:%.0f%% Def:%.0f%% Stam:%.0f%% Stag:%.0f%%",
                    ts != null && ts.golemAlive(), ts != null ? ts.activeHumanoidCount() : 0,
                    st.getHpRatio() * 100f, st.getDefenseRatio() * 100f,
                    st.getStaminaRatio() * 100f, st.getStaggerRatio() * 100f), ix0, bodyY + 14, COL_IRON_INK, false);
        } else if (activeTab == Tab.LOG) {
            List<JudgmentLogWireEntry> serverLogs = diag.getJudgmentLogsSnapshot();
            if (ts != null && (!ts.v1ToolsEnabled() || !ts.authorized())) {
                graphics.drawString(this.font, "Logs blocked: " + ts.statusDetail(), ix0, bodyY + 26, COL_CRIMSON_INK, false);
            } else if (serverLogs.isEmpty()) {
                graphics.drawString(this.font, "(No authorized V1 judgment logs yet; click Refresh)", ix0, bodyY + 26, COL_IRON_INK, false);
            } else {
                int clamped = clampLogScrollOffset(logScrollOffset, serverLogs.size(), 8);
                logScrollOffset = clamped;
                List<JudgmentLogWireEntry> page = sliceLogsForDisplay(serverLogs, clamped, 8);
                int total = Math.max(serverLogs.size(), diag.getTotalServerLogCount());
                int firstShown = clamped + 1;
                int lastShown = clamped + page.size();
                graphics.drawString(this.font, String.format(Locale.ROOT,
                        "Showing %d-%d / cached %d (server %d)",
                        firstShown, lastShown, serverLogs.size(), total), ix0, bodyY + 20, COL_IRON_INK, false);
                for (int row = 0; row < page.size(); row++) {
                    String line = formatLogLine(page.get(row));
                    graphics.drawString(this.font, line, ix0, bodyY + 31 + row * 10, COL_IRON, false);
                }
            }
        }

        String footerStatus = !statusMessage.isEmpty() ? statusMessage
                : (ack != null ? ((ack.ok() ? "OK: " : "ERR[" + ack.errorCode() + "]: ") + ack.detail()) : "");
        if (!footerStatus.isEmpty()) {
            if (footerStatus.length() > 74) {
                footerStatus = footerStatus.substring(0, 74);
            }
            graphics.drawString(this.font, footerStatus, ix0, py1 - 12, COL_CRIMSON_INK, false);
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (capturingAction != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                capturingAction = null;
                statusMessage = "Rebind cancelled";
                init();
                return true;
            }
            Action target = capturingAction;
            capturingAction = null;
            keybinds.setBinding(target, InputBinding.key(keyCode));
            statusMessage = target.label() + " bound to " + keybinds.getBinding(target).displayName();
            init();
            return true;
        }
        InputBinding menuBind = keybinds.getBinding(Action.V1_MENU);
        if (menuBind.kind == com.isekai.combat.client.config.CombatClientConfig.BindKind.KEY && keyCode == menuBind.code) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (capturingAction != null) {
            // Allow binding MB4/MB5/MMB directly while capturing; LMB only if outside close/reset
            if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                Action target = capturingAction;
                capturingAction = null;
                keybinds.setBinding(target, InputBinding.mouseButton(button));
                statusMessage = target.label() + " bound to " + keybinds.getBinding(target).displayName();
                init();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (capturingAction != null && scrollY != 0.0) {
            Action target = capturingAction;
            capturingAction = null;
            keybinds.setBinding(target, scrollY > 0.0 ? InputBinding.wheelUp() : InputBinding.wheelDown());
            statusMessage = target.label() + " bound to " + keybinds.getBinding(target).displayName();
            init();
            return true;
        }
        if (capturingAction == null && activeTab == Tab.LOG && scrollY != 0.0) {
            V1DiagnosticState diag = syncController.v1DiagnosticState();
            List<JudgmentLogWireEntry> cached = diag.getJudgmentLogsSnapshot();
            if (scrollY < 0.0) {
                int maxOff = Math.max(0, cached.size() - 8);
                logScrollOffset = Math.min(maxOff, logScrollOffset + 2);
                if (logScrollOffset + 8 >= cached.size() && diag.getOldestCachedLogSeq() > 1L) {
                    long now = System.currentTimeMillis();
                    if (now - lastOlderRequestMs >= 250L) {
                        lastOlderRequestMs = now;
                        syncController.requestOlderV1Logs(CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES);
                    }
                }
            } else {
                logScrollOffset = Math.max(0, logScrollOffset - 2);
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    public static String[] golemPatternsSnapshot() {
        return GOLEM_PATTERNS.clone();
    }

    public static String[] presetIdsSnapshot() {
        return PRESET_IDS.clone();
    }

    public static String shortPatternLabel(String patternId) {
        if (patternId == null || patternId.isBlank() || "AUTO".equalsIgnoreCase(patternId.trim())) {
            return "AUTO";
        }
        return switch (patternId.trim().toUpperCase(Locale.ROOT)) {
            case "HAMLET_GOLEM_FRONT_SMASH" -> "FRONT_SMASH";
            case "HAMLET_GOLEM_BLADE_SLASH" -> "BLADE_SLASH";
            case "HAMLET_GOLEM_HEAVY_CLEAVE" -> "HEAVY_CLEAVE";
            case "HAMLET_GOLEM_WIDE_SHOCKWAVE" -> "WIDE_SHOCK";
            case "HAMLET_GOLEM_DUAL_OVERLAP" -> "DUAL_OVERLAP";
            default -> {
                String stripped = patternId.trim().replace("HAMLET_GOLEM_", "");
                yield stripped.length() > 12 ? stripped.substring(0, 12) : stripped;
            }
        };
    }

    public static int clampLogScrollOffset(int offset, int cachedSize, int pageSize) {
        int safePage = Math.max(1, pageSize);
        int maxOff = Math.max(0, cachedSize - safePage);
        return Math.max(0, Math.min(maxOff, offset));
    }

    public static List<JudgmentLogWireEntry> sliceLogsForDisplay(
            List<JudgmentLogWireEntry> newestFirstLogs,
            int scrollOffset,
            int maxRows
    ) {
        if (newestFirstLogs == null || newestFirstLogs.isEmpty() || maxRows <= 0) {
            return List.of();
        }
        int clamped = clampLogScrollOffset(scrollOffset, newestFirstLogs.size(), maxRows);
        int end = Math.min(newestFirstLogs.size(), clamped + maxRows);
        return List.copyOf(newestFirstLogs.subList(clamped, end));
    }

    public static String formatLogLine(JudgmentLogWireEntry e) {
        if (e == null) {
            return "";
        }
        String line = String.format(Locale.ROOT,
                "#%d g%d t%d %s %s %s %s",
                e.entryId(), e.episodeGenId(), e.serverTick(),
                e.eventKind(), e.vitalHit() ? "VITAL" : "",
                e.clashType(), e.detail());
        return line.length() > 68 ? line.substring(0, 68) : line;
    }

    public static int computeInnerWidth(int screenWidth) {
        int x0 = Math.round(screenWidth * 0.19f);
        int x1 = Math.round(screenWidth * 0.81f);
        int margin = 12;
        int ix0 = x0 + margin + 6;
        int ix1 = x1 - margin - 6;
        return Math.max(120, ix1 - ix0);
    }

    public static int maxRightEdgeStatsRow1(int innerW) {
        return 80 + 90 + 6 + 34 * 4 + 2 * 3;
    }

    public static int maxRightEdgeStatsRow2(int innerW) {
        int presetBtnW = Math.max(90, innerW - 216);
        return 158 + presetBtnW + 54;
    }

    public static int maxRightEdgeStatsRow3(int innerW) {
        return 276 + Math.max(40, innerW - 276);
    }

    public static int maxRightEdgeResetsRow1(int innerW) {
        return 268 + Math.max(46, innerW - 268);
    }

    public static int maxRightEdgeLogsRow1(int innerW) {
        return 222 + Math.max(76, innerW - 222);
    }

    private void drawRivet(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 2, y + 2, COL_BRASS);
    }

    private static void drawOutline(GuiGraphics g, int x0, int y0, int x1, int y1, int t, int col) {
        g.fill(x0, y0, x1, y0 + t, col);
        g.fill(x0, y1 - t, x1, y1, col);
        g.fill(x0, y0, x0 + t, y1, col);
        g.fill(x1 - t, y0, x1, y1, col);
    }
}
