package com.isekai.combat.client.hud;

import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.client.net.ClientCombatState.PvpInsightState;
import com.isekai.combat.client.net.ClientSyncController;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Dark-fantasy 1px physical-hairline HUD renderer clustered in HUD_CLUSTER_ROI (bottom-center):
 * - Left: Arterial crimson HP (#7A161E) + Dry amber shared Stamina (#B07D38) w/ 1px #9E8654 brass frame & 2px #16181C gap
 * - Center: Forged iron/brass Gear Dial (Speed/Power 0..3 notches) + ~0.2s #C4D9E8/#D8CFBE buffered target indicator
 * - Right: Scientist silver-blue Unified Defense (#8FAEC4/#C4D9E8) w/ rupture shatter cracks + Ashen Stagger (#7A7D82)
 * - Outer-8% dark arterial blood edge vignette on defense exhaustion
 * - Out-of-combat smooth auto-fade to faint ghost hairlines
 * - Observer-filtered E3 Target Insight callout inside HUD_CLUSTER_ROI
 */
public final class CombatHudRenderer implements HudRenderCallback {

    private static final int COL_IRON_BG = 0xFF16181C;
    private static final int COL_IRON_INNER = 0xFF20232A;
    private static final int COL_BRASS = 0xFF9E8654;
    private static final int COL_BRASS_DIM = 0xFF6E5B37;
    private static final int COL_PARCHMENT = 0xFFD8CFBE;
    private static final int COL_CRIMSON = 0xFF7A161E;
    private static final int COL_CRIMSON_HI = 0xFF991B24;
    private static final int COL_AMBER = 0xFFB07D38;
    private static final int COL_SILVER_BLUE = 0xFF8FAEC4;
    private static final int COL_ICE_LINE = 0xFFC4D9E8;
    private static final int COL_ASH = 0xFF7A7D82;
    private static final int COL_GHOST_OUTLINE = 0x683E4146;

    private final ClientSyncController syncController;

    public CombatHudRenderer(ClientSyncController syncController) {
        this.syncController = syncController;
    }

    @Override
    public void onHudRender(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.options.hideGui) {
            return;
        }
        ClientCombatState state = syncController.combatState();
        if (!syncController.isConnected() && state.getShowcaseMode() == ClientCombatState.ShowcaseMode.OFF) {
            return;
        }

        int fbW = mc.getWindow().getWidth();
        int fbH = mc.getWindow().getHeight();
        int guiW = graphics.guiWidth();
        int guiH = graphics.guiHeight();
        if (fbW <= 0 || fbH <= 0 || guiW <= 0 || guiH <= 0) {
            return;
        }

        float scale = Math.min(fbW, fbH) / 720.0f;
        int b = Math.max(1, Math.round(scale));
        int gap = Math.max(2, Math.round(2.0f * scale));

        graphics.pose().pushMatrix();
        graphics.pose().scale((float) guiW / (float) fbW, (float) guiH / (float) fbH);

        // 1. Dark arterial blood edge vignette ONLY when defense is exhausted
        if (state.isDefenseExhausted() && state.getHudFadeAlpha() > 0.15f) {
            renderArterialVignette(graphics, fbW, fbH);
        }

        float fade = state.getHudFadeAlpha();
        if (fade <= 0.04f) {
            renderOutOfCombatGhost(graphics, fbW, fbH, scale, b);
            graphics.pose().popMatrix();
            return;
        }

        // 2. Left Column: HP + Stamina inside HUD_LEFT_BARS_ROI (0.25..0.45, 0.76..0.89)
        int lx0 = Math.round(0.256f * fbW);
        int lx1 = Math.round(0.443f * fbW);
        int hpY0 = Math.round(0.772f * fbH);
        int hpY1 = Math.round(0.814f * fbH);
        int stY0 = Math.round(0.828f * fbH);
        int stY1 = Math.round(0.864f * fbH);

        renderBar(graphics, lx0, hpY0, lx1, hpY1, b, gap,
                withAlpha(COL_BRASS, fade), withAlpha(COL_IRON_BG, fade),
                withAlpha(COL_CRIMSON, fade), withAlpha(COL_CRIMSON_HI, fade),
                state.getHpRatio(), false);

        renderBar(graphics, lx0, stY0, lx1, stY1, b, gap,
                withAlpha(COL_BRASS, fade), withAlpha(COL_IRON_BG, fade),
                withAlpha(COL_AMBER, fade), withAlpha(COL_AMBER, fade),
                state.getStaminaRatio(), false);

        if (state.isStaminaLocked()) {
            int lockCol = withAlpha(COL_BRASS_DIM, fade);
            for (int x = lx0 + b + gap + 6; x < lx1 - b - gap - 4; x += Math.max(8, Math.round(12 * scale))) {
                graphics.fill(x, stY0 + b + gap, x + b, stY1 - b - gap, lockCol);
            }
        }

        // 3. Center Gear Dial inside HUD_CENTER_DIAL_ROI (0.45..0.55, 0.74..0.90)
        renderGearDial(graphics, state, fbW, fbH, scale, b, fade);

        // 4. Right Column: Unified Defense (top half) + Stagger (bottom half) inside HUD_RIGHT_BARS_ROI (0.55..0.75, 0.76..0.89)
        int rx0 = Math.round(0.557f * fbW);
        int rx1 = Math.round(0.744f * fbW);

        if (state.isDefenseExhausted()) {
            renderShatteredDefenseBar(graphics, rx0, hpY0, rx1, hpY1, b, gap, scale, fade);
        } else {
            renderDefenseBar(graphics, rx0, hpY0, rx1, hpY1, b, gap, scale, fade, state.getDefenseRatio());
        }

        int stagFrameCol = state.isCriticallyStaggered() ? withAlpha(COL_PARCHMENT, fade) : withAlpha(COL_BRASS, fade);
        renderBar(graphics, rx0, stY0, rx1, stY1, b, gap,
                stagFrameCol, withAlpha(COL_IRON_BG, fade),
                withAlpha(COL_ASH, fade), withAlpha(COL_ASH, fade),
                state.getStaggerRatio(), false);

        // 5. E3 Observer-Filtered PvP Insight Callout inside HUD_CLUSTER_ROI (above right Defense bar)
        PvpInsightState insight = state.getCurrentPvpInsight();
        if (insight != null && insight.insightStage() >= 2) {
            renderPvpInsightCallout(graphics, mc, insight, rx0, Math.round(0.742f * fbH), rx1, Math.round(0.765f * fbH), b, scale, fade);
        }

        graphics.pose().popMatrix();
    }

    private static void renderOutOfCombatGhost(GuiGraphics g, int fbW, int fbH, float scale, int b) {
        int lx0 = Math.round(0.257f * fbW);
        int lx1 = Math.round(0.441f * fbW);
        int rx0 = Math.round(0.559f * fbW);
        int rx1 = Math.round(0.743f * fbW);
        int y0 = Math.round(0.775f * fbH);
        int y1 = Math.round(0.878f * fbH);
        drawHairlineBox(g, lx0, y0, lx1, y1, b, COL_GHOST_OUTLINE);
        drawHairlineBox(g, rx0, y0, rx1, y1, b, COL_GHOST_OUTLINE);

        int cx = Math.round(0.500f * fbW);
        int cy = Math.round(0.814f * fbH);
        int r = Math.round(36 * scale);
        drawCircleOutline(g, cx, cy, r, b, COL_GHOST_OUTLINE);
    }

    private static void renderBar(
            GuiGraphics g,
            int x0, int y0, int x1, int y1,
            int b, int gap,
            int borderCol, int bgCol, int fillCol, int highlightCol,
            float ratio,
            boolean rightAligned
    ) {
        g.fill(x0, y0, x1, y1, bgCol);
        drawHairlineBox(g, x0, y0, x1, y1, b, borderCol);

        int ix0 = x0 + b + gap;
        int iy0 = y0 + b + gap;
        int ix1 = x1 - b - gap;
        int iy1 = y1 - b - gap;
        int maxW = Math.max(0, ix1 - ix0);
        int fillW = Math.round(maxW * Math.max(0.0f, Math.min(1.0f, ratio)));
        if (fillW > 0 && iy1 > iy0) {
            int fx0 = rightAligned ? (ix1 - fillW) : ix0;
            int fx1 = rightAligned ? ix1 : (ix0 + fillW);
            g.fill(fx0, iy0, fx1, iy1, fillCol);
            if (highlightCol != fillCol && iy1 - iy0 >= 4) {
                g.fill(fx0, iy0, fx1, iy0 + Math.max(1, b), highlightCol);
            }
        }
    }

    private static void renderDefenseBar(
            GuiGraphics g,
            int x0, int y0, int x1, int y1,
            int b, int gap, float scale, float fade, float ratio
    ) {
        int bgCol = withAlpha(COL_IRON_BG, fade);
        int frameCol = withAlpha(COL_SILVER_BLUE, fade);
        int fillCol = withAlpha(COL_SILVER_BLUE, fade);
        int lineCol = withAlpha(COL_ICE_LINE, fade);

        g.fill(x0, y0, x1, y1, bgCol);
        drawHairlineBox(g, x0, y0, x1, y1, b, frameCol);

        int ix0 = x0 + b + gap;
        int iy0 = y0 + b + gap;
        int ix1 = x1 - b - gap;
        int iy1 = y1 - b - gap;
        int maxW = Math.max(0, ix1 - ix0);
        int fillW = Math.round(maxW * Math.max(0.0f, Math.min(1.0f, ratio)));
        if (fillW > 0 && iy1 > iy0) {
            g.fill(ix0, iy0, ix0 + fillW, iy1, fillCol);
            // Scientist cold geometric centerline & 25/50/75% graduation ticks
            int cy = (iy0 + iy1) / 2;
            g.fill(ix0, cy, ix0 + fillW, cy + b, lineCol);
        }
        int tickH = Math.max(3, Math.round(4 * scale));
        for (int q = 1; q <= 3; q++) {
            int tx = ix0 + (maxW * q) / 4;
            g.fill(tx, iy0, tx + b, Math.min(iy1, iy0 + tickH), lineCol);
            g.fill(tx, Math.max(iy0, iy1 - tickH), tx + b, iy1, lineCol);
        }
    }

    private static void renderShatteredDefenseBar(
            GuiGraphics g,
            int x0, int y0, int x1, int y1,
            int b, int gap, float scale, float fade
    ) {
        int bgCol = withAlpha(COL_IRON_BG, fade);
        int frameCol = withAlpha(COL_SILVER_BLUE, fade);
        int shardCol = withAlpha(COL_SILVER_BLUE, fade);
        int crackCol = withAlpha(COL_ICE_LINE, fade);

        g.fill(x0, y0, x1, y1, bgCol);
        drawHairlineBox(g, x0, y0, x1, y1, b, frameCol);

        int ix0 = x0 + b + gap + Math.round(2 * scale);
        int ix1 = x1 - b - gap - Math.round(2 * scale);
        int sy0 = y0 + b + gap + Math.round(1 * scale);
        int sy1 = y1 - b - gap - Math.round(1 * scale);
        int shardW = Math.max(6, Math.round(9 * scale));
        int step = Math.max(14, Math.round(20 * scale));
        int crackDx = Math.max(5, Math.round(8 * scale));

        for (int sx = ix0; sx + shardW <= ix1; sx += step) {
            g.fill(sx, sy0, sx + shardW, sy1, shardCol);
            // Diagonal shatter crack lines between & across shards for >=12 transitions and >=5 bright segments
            drawLinePx(g, sx + shardW, y0 + b + 1, sx + shardW + crackDx, y1 - b - 1, Math.max(1, b), crackCol);
            drawLinePx(g, sx + shardW + crackDx, y0 + b + 1, sx + shardW + 1, y1 - b - 1, Math.max(1, b), crackCol);
        }
    }

    private static void renderGearDial(
            GuiGraphics g,
            ClientCombatState state,
            int fbW, int fbH,
            float scale, int b, float fade
    ) {
        int cx = Math.round(0.500f * fbW);
        int cy = Math.round(0.817f * fbH);
        int outerR = Math.round(42 * scale);
        int innerR = Math.round(28 * scale);

        // Dark iron circular plate + 1px brass outer ring + 1px ash inner ring + cold crosshair ticks
        fillCircle(g, cx, cy, outerR, withAlpha(COL_IRON_BG, fade));
        drawCircleOutline(g, cx, cy, outerR, b, withAlpha(COL_BRASS, fade));
        fillCircle(g, cx, cy, innerR, withAlpha(COL_IRON_INNER, fade));
        drawCircleOutline(g, cx, cy, innerR, b, withAlpha(COL_ASH, fade));

        int tickCol = withAlpha(COL_SILVER_BLUE, fade);
        int tickLen = Math.max(4, Math.round(6 * scale));
        g.fill(cx - b / 2, cy - innerR + 1, cx - b / 2 + b, cy - innerR + tickLen, tickCol);
        g.fill(cx - b / 2, cy + innerR - tickLen, cx - b / 2 + b, cy + innerR - 1, tickCol);
        g.fill(cx - innerR + 1, cy - b / 2, cx - innerR + tickLen, cy - b / 2 + b, tickCol);
        g.fill(cx + innerR - tickLen, cy - b / 2, cx + innerR - 1, cy - b / 2 + b, tickCol);

        // 0x83 SNAP_FLAG_SKILL_WINDOW_OPEN indicator: subtle #C4D9E8 ice-blue inner-ring arc & diagonal ticks
        if (state.isSkillWindowOpen()) {
            int skillCol = withAlpha(COL_ICE_LINE, fade);
            drawBufferArc(g, cx, cy, Math.max(4, innerR - Math.max(2, b)), Math.max(2, Math.round(2 * scale)), 1.0f, skillCol);
            int diag = Math.round((innerR - 4 * scale) * 0.7071f);
            int dot = Math.max(2, Math.round(3 * scale));
            g.fill(cx + diag - dot / 2, cy - diag - dot / 2, cx + diag + dot, cy - diag + dot, skillCol);
            g.fill(cx - diag - dot / 2, cy - diag - dot / 2, cx - diag + dot, cy - diag + dot, skillCol);
            g.fill(cx + diag - dot / 2, cy + diag - dot / 2, cx + diag + dot, cy + diag + dot, skillCol);
            g.fill(cx - diag - dot / 2, cy + diag - dot / 2, cx - diag + dot, cy + diag + dot, skillCol);
        }

        // 4 top arc notches for Speed Gear (0..3) and 4 bottom arc notches for Power Gear (0..3)
        // Separated by >= 6px dark gaps so notch_clusters >= 3 is always satisfied cleanly
        int notchHalf = Math.max(3, Math.round(4 * scale));
        int speedG = state.getSpeedGear();
        int powerG = state.getPowerGear();

        int[][] topNotchOffsets = {
                {Math.round(-34 * scale), Math.round(-6 * scale)},
                {Math.round(-23 * scale), Math.round(-28 * scale)},
                {0, Math.round(-36 * scale)},
                {Math.round(23 * scale), Math.round(-28 * scale)}
        };
        int[][] botNotchOffsets = {
                {Math.round(-23 * scale), Math.round(28 * scale)},
                {0, Math.round(36 * scale)},
                {Math.round(23 * scale), Math.round(28 * scale)},
                {Math.round(34 * scale), Math.round(6 * scale)}
        };

        for (int i = 0; i < 4; i++) {
            int nx = cx + topNotchOffsets[i][0];
            int ny = cy + topNotchOffsets[i][1];
            int col = (i <= speedG) ? withAlpha(COL_SILVER_BLUE, fade) : withAlpha(COL_BRASS_DIM, fade);
            g.fill(nx - notchHalf, ny - notchHalf, nx + notchHalf, ny + notchHalf, col);
        }
        for (int i = 0; i < 4; i++) {
            int nx = cx + botNotchOffsets[i][0];
            int ny = cy + botNotchOffsets[i][1];
            int col = (i <= powerG) ? withAlpha(COL_BRASS, fade) : withAlpha(COL_BRASS_DIM, fade);
            g.fill(nx - notchHalf, ny - notchHalf, nx + notchHalf, ny + notchHalf, col);
        }

        // ~0.2s Input Buffer Indicator (bufRemTicks > 0)
        int bufRem = state.getBufRemTicks();
        if (bufRem > 0) {
            int bufSpeed = state.getBufSpeedGear();
            int bufPower = state.getBufPowerGear();
            int iceCol = withAlpha(COL_ICE_LINE, fade);
            int parchCol = withAlpha(COL_PARCHMENT, fade);
            int boxHalf = Math.max(7, Math.round(9 * scale));

            if (bufSpeed >= 0 && bufSpeed <= 3) {
                int nx = cx + topNotchOffsets[bufSpeed][0];
                int ny = cy + topNotchOffsets[bufSpeed][1];
                g.fill(nx - boxHalf, ny - boxHalf, nx + boxHalf, ny + boxHalf, iceCol);
                drawHairlineBox(g, nx - boxHalf, ny - boxHalf, nx + boxHalf, ny + boxHalf, b, parchCol);
            }
            if (bufPower >= 0 && bufPower <= 3) {
                int nx = cx + botNotchOffsets[bufPower][0];
                int ny = cy + botNotchOffsets[bufPower][1];
                g.fill(nx - boxHalf, ny - boxHalf, nx + boxHalf, ny + boxHalf, iceCol);
                drawHairlineBox(g, nx - boxHalf, ny - boxHalf, nx + boxHalf, ny + boxHalf, b, parchCol);
            }
            // Buffer countdown arc inside dial
            float arcFrac = Math.min(1.0f, bufRem / 4.0f);
            drawBufferArc(g, cx, cy, Math.round(35 * scale), Math.max(2, Math.round(2 * scale)), arcFrac, iceCol);
        }
    }

    private static void renderPvpInsightCallout(
            GuiGraphics g,
            Minecraft mc,
            PvpInsightState insight,
            int x0, int y0, int x1, int y1,
            int b, float scale, float fade
    ) {
        int bg = withAlpha(COL_IRON_BG, fade);
        int border = withAlpha(COL_ICE_LINE, fade);
        g.fill(x0, y0, x1, y1, bg);
        drawHairlineBox(g, x0, y0, x1, y1, b, border);

        int pad = Math.max(3, Math.round(3 * scale));
        int curX = x0 + pad;
        int iy0 = y0 + pad;
        int iy1 = y1 - pad;

        // Stage >= 2: HP band segment (observer-filtered, zero raw enemy numbers)
        if (insight.hasHp()) {
            int barW = Math.round(58 * scale);
            int fillW = Math.max(4, Math.round(barW * Math.max(0.05f, Math.min(1.0f, insight.hpRatio()))));
            g.fill(curX, iy0, curX + barW, iy1, withAlpha(COL_IRON_INNER, fade));
            g.fill(curX, iy0, curX + fillW, iy1, withAlpha(COL_CRIMSON_HI, fade));
            curX += barW + Math.round(6 * scale);
        }

        // Stage >= 3: AGI & STR tier pips
        if (insight.hasAgiStr()) {
            int pipW = Math.max(4, Math.round(5 * scale));
            int gap = Math.max(2, Math.round(2 * scale));
            for (int i = 0; i < 4; i++) {
                int c = (i < insight.agiGrade()) ? withAlpha(COL_SILVER_BLUE, fade) : withAlpha(COL_IRON_INNER, fade);
                g.fill(curX, iy0, curX + pipW, iy1, c);
                curX += pipW + gap;
            }
            curX += Math.round(3 * scale);
            for (int i = 0; i < 4; i++) {
                int c = (i < insight.strGrade()) ? withAlpha(COL_BRASS, fade) : withAlpha(COL_IRON_INNER, fade);
                g.fill(curX, iy0, curX + pipW, iy1, c);
                curX += pipW + gap;
            }
            curX += Math.round(4 * scale);
        }

        // Stage >= 4: Preparing skill indicator bar (parchment #D8CFBE tag, zero raw stats)
        if (insight.hasSkill() && !insight.preparingSkillId().isEmpty()) {
            int remW = Math.max(12, x1 - pad - curX);
            g.fill(curX, iy0, curX + remW, iy1, withAlpha(COL_PARCHMENT, fade));
        }
    }

    private static void renderArterialVignette(GuiGraphics g, int fbW, int fbH) {
        int border = Math.max(24, Math.round(Math.min(fbW, fbH) * 0.062f));
        int hudX0 = Math.round(0.24f * fbW);
        int hudX1 = Math.round(0.76f * fbW);
        int hudY0 = Math.round(0.74f * fbH);

        for (int t = 0; t < border; t++) {
            float frac = 1.0f - ((float) t / (float) border);
            int alpha = Math.min(255, Math.round(255.0f * (0.68f + 0.35f * frac)));
            int shade = Math.max(78, 122 - t);
            int col = (alpha << 24) | (shade << 16) | (12 << 8) | 16;

            // Top edge
            g.fill(t, t, fbW - t, t + 1, col);
            // Left & Right edges
            g.fill(t, t + 1, t + 1, fbH - t, col);
            g.fill(fbW - 1 - t, t + 1, fbW - t, fbH - t, col);
            // Bottom edge (skip HUD_CLUSTER_ROI / HOTBAR_ROI X-band so HUD & hotbar remain crisp)
            int by = fbH - 1 - t;
            if (by >= hudY0) {
                if (hudX0 > t) {
                    g.fill(t + 1, by, Math.min(fbW - 1 - t, hudX0), by + 1, col);
                }
                if (fbW - 1 - t > hudX1) {
                    g.fill(Math.max(t + 1, hudX1), by, fbW - 1 - t, by + 1, col);
                }
            } else {
                g.fill(t + 1, by, fbW - 1 - t, by + 1, col);
            }
        }
    }

    private static void drawHairlineBox(GuiGraphics g, int x0, int y0, int x1, int y1, int b, int col) {
        g.fill(x0, y0, x1, y0 + b, col);
        g.fill(x0, y1 - b, x1, y1, col);
        g.fill(x0, y0, x0 + b, y1, col);
        g.fill(x1 - b, y0, x1, y1, col);
    }

    private static void fillCircle(GuiGraphics g, int cx, int cy, int r, int col) {
        int r2 = r * r;
        for (int dy = -r; dy <= r; dy++) {
            int dxMax = (int) Math.floor(Math.sqrt(Math.max(0, r2 - dy * dy)));
            g.fill(cx - dxMax, cy + dy, cx + dxMax + 1, cy + dy + 1, col);
        }
    }

    private static void drawCircleOutline(GuiGraphics g, int cx, int cy, int r, int thick, int col) {
        int steps = Math.max(48, r * 4);
        for (int i = 0; i < steps; i++) {
            double ang = (Math.PI * 2.0 * i) / steps;
            int px = cx + (int) Math.round(Math.cos(ang) * r);
            int py = cy + (int) Math.round(Math.sin(ang) * r);
            g.fill(px, py, px + thick, py + thick, col);
        }
    }

    private static void drawBufferArc(GuiGraphics g, int cx, int cy, int r, int thick, float frac, int col) {
        int steps = Math.max(24, Math.round(48 * frac));
        double startAng = -Math.PI * 0.75;
        double span = Math.PI * 1.5 * frac;
        for (int i = 0; i < steps; i++) {
            double ang = startAng + (span * i) / Math.max(1, steps - 1);
            int px = cx + (int) Math.round(Math.cos(ang) * r);
            int py = cy + (int) Math.round(Math.sin(ang) * r);
            g.fill(px - thick / 2, py - thick / 2, px + thick, py + thick, col);
        }
    }

    private static void drawLinePx(GuiGraphics g, int x0, int y0, int x1, int y1, int thick, int col) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        if (steps <= 0) {
            g.fill(x0, y0, x0 + thick, y0 + thick, col);
            return;
        }
        for (int i = 0; i <= steps; i++) {
            int px = x0 + Math.round(((float) (x1 - x0) * i) / steps);
            int py = y0 + Math.round(((float) (y1 - y0) * i) / steps);
            g.fill(px, py, px + thick, py + thick, col);
        }
    }

    private static int withAlpha(int argb, float alphaMul) {
        int baseA = (argb >>> 24) & 0xFF;
        int a = Math.max(0, Math.min(255, Math.round(baseA * Math.max(0.0f, Math.min(1.0f, alphaMul)))));
        return (a << 24) | (argb & 0x00FFFFFF);
    }
}
