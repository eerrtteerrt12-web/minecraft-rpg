package com.isekai.combat.client.hud;

import com.isekai.combat.client.config.ClientConfig;
import com.isekai.combat.client.input.InputController;
import com.isekai.combat.client.input.Keys;
import com.isekai.combat.client.net.ClientState;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;

import java.util.List;

/**
 * 05번 전투 HUD v5: 은빛 강철 레일 + 빛나는 채움(보석 쪽에서 바깥으로 줄어듦) + 가운데 기어 보석(숫자는 코드가 그림)
 * + 끝장식 + 퀵 아이템 한 칸·화살표 + 오른쪽 위 쿨타임 아이콘(재사용 대기 중인 스킬만) + 조준점 주변 표시 + 보스 바.
 * 그림 원본은 GUI 1단위 = 4픽셀. 위치는 기획서 이미지 HUD_스타일시험_v5 의 생성 스크립트와 같은 수치.
 * 바닐라 하트·갑옷·배고픔·경험치·레벨은 숨기고, 핫바는 전투 모드에서 숨긴다.
 */
public final class Hud {

    static Identifier t(String p) { return Identifier.of("isekaicombat", "textures/gui/" + p + ".png"); }

    static final Identifier RAIL_TL = t("hud/ui_01_rail_top_left"), RAIL_TR = t("hud/ui_01_rail_top_right"),
            RAIL_BL = t("hud/ui_01_rail_bottom_left"), RAIL_BR = t("hud/ui_01_rail_bottom_right"),
            HP = t("hud/ui_03_hp_fill"), HP_TRAIL = t("hud/ui_03_hp_trail"), DEF = t("hud/ui_02_defense_fill"),
            ST = t("hud/ui_04_stamina_fill"), ST_EX = t("hud/ui_04_stamina_exhausted"), SG = t("hud/ui_05_stagger_fill"),
            GEM = t("hud/ui_06_gear_gem"), FIN_L = t("hud/ui_06b_finial_left"), FIN_R = t("hud/ui_06b_finial_right"),
            SLOT = t("hud/ui_11_quick_slot"), CD = t("hud/ui_11_cooldown_frame"), AR_L = t("hud/ui_11b_arrow_left"),
            AR_R = t("hud/ui_11b_arrow_right"), CROSS = t("hud/ui_07_crosshair"), CROSS_BROKEN = t("hud/ui_08_crosshair_broken"),
            RING = t("hud/ui_09_cross_counter_ring"), VIGNETTE = t("hud/ui_14_hit_vignette"),
            BOSS_FRAME = t("boss/ui_13_boss_bar_frame"), BOSS_FILL = t("boss/ui_13_boss_bar_fill"), BOSS_TITLE = t("boss/ui_12_boss_title"),
            PANEL = t("screen/ui_20_status_panel");
    static final Identifier[] PHASE = {t("boss/ui_12_phase_1"), t("boss/ui_12_phase_2"), t("boss/ui_12_phase_3")};
    static final Identifier[] SHELL = {t("icons/ic_10_shell_head_4states"), t("icons/ic_11_shell_chest_4states"),
            t("icons/ic_12_shell_left_arm_4states"), t("icons/ic_13_shell_right_arm_4states"), t("icons/ic_14_shell_legs_4states")};
    static final Identifier[][] FORM = new Identifier[3][3];
    static {
        String[] f = {"left", "straight", "right"}, s = {"normal", "lit", "locked"};
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) FORM[i][j] = t("hud/ui_10_form_" + f[i] + "_" + s[j]);
    }

    public static Identifier skillIcon(String id) {
        return switch (id) {
            case "SWORD_MASTERY" -> t("icons/ic_01_sword_mastery");
            case "CHOGOSOK_SLASH" -> t("icons/ic_02_chogosok_slash");
            case "FORWARD_THRUST" -> t("icons/ic_03_forward_thrust");
            default -> t("icons/ic_04_tip_recovery");
        };
    }

    private static ClientState st;

    private Hud() {}

    private static boolean tutorialCleared;

    /** 우리 서버에 접속해 전투 HUD를 그리는 중인가(서버가 HUD 값을 한 번이라도 보냄) */
    public static boolean active() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return st != null && mc.player != null && mc.getNetworkHandler() != null && st.lastSelfServerTick > 0;
    }

    public static void register(ClientState state) {
        st = state;
        // 피드백 3: 우리 HUD가 켜져 있으면 바닐라 핫바를 항상 숨김(퀵 칸과 겹치던 문제)
        HudElementRegistry.replaceElement(VanillaHudElements.HOTBAR, old -> (c, tc) -> { if (!active()) old.render(c, tc); });
        HudElementRegistry.replaceElement(VanillaHudElements.HELD_ITEM_TOOLTIP, old -> (c, tc) -> { if (!active()) old.render(c, tc); });
        // 튜토리얼("나무를 찾으세요")·발전 과제 알림 끄기
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!active()) { tutorialCleared = false; return; }
            if (!tutorialCleared) {
                tutorialCleared = true;
                if (mc.options.tutorialStep != net.minecraft.client.tutorial.TutorialStep.NONE) mc.getTutorialManager().setStep(net.minecraft.client.tutorial.TutorialStep.NONE);
                mc.getToastManager().clear();
            }
        });
        HudElement none = (c, tc) -> {};
        HudElementRegistry.replaceElement(VanillaHudElements.HEALTH_BAR, old -> none);
        HudElementRegistry.replaceElement(VanillaHudElements.ARMOR_BAR, old -> none);
        HudElementRegistry.replaceElement(VanillaHudElements.FOOD_BAR, old -> none);
        HudElementRegistry.replaceElement(VanillaHudElements.INFO_BAR, old -> none);
        HudElementRegistry.replaceElement(VanillaHudElements.EXPERIENCE_LEVEL, old -> none);
        HudElementRegistry.replaceElement(VanillaHudElements.CROSSHAIR, old -> (c, tc) -> { if (!InputController.inCombat()) old.render(c, tc); else crosshair(c, tc); });
        HudElementRegistry.replaceElement(VanillaHudElements.BOSS_BAR, old -> (c, tc) -> { if (st.boss.entityId < 0) old.render(c, tc); });
        HudElementRegistry.addLast(Identifier.of("isekaicombat", "hud_v5"), Hud::render);
    }

    // ------------------------------------------------------------ 그리기 도구(4배 원본 → GUI)
    /** GUI 좌표(gx,gy)에 원본 픽셀 영역(u,v,w,h)을 1/4 크기로 */
    static void tex(DrawContext c, Identifier id, int texW, int texH, double gx, double gy, int u, int v, int w, int h, int argb) {
        if (w <= 0 || h <= 0) return;
        var m = c.getMatrices();
        m.pushMatrix();
        m.translate((float) gx, (float) gy);
        m.scale(0.25f, 0.25f);
        c.drawTexture(RenderPipelines.GUI_TEXTURED, id, 0, 0, u, v, w, h, w, h, texW, texH, argb);
        m.popMatrix();
    }

    static void texScaled(DrawContext c, Identifier id, int texW, int texH, double gx, double gy, double scale, int argb) {
        var m = c.getMatrices();
        m.pushMatrix();
        m.translate((float) gx, (float) gy);
        m.scale((float) scale, (float) scale);
        c.drawTexture(RenderPipelines.GUI_TEXTURED, id, 0, 0, 0, 0, texW, texH, texW, texH, texW, texH, argb);
        m.popMatrix();
    }

    /** 원본 픽셀 단위 좌표계에서 그리기 시작(px 좌표 = GUI × 4) */
    static void beginPx(DrawContext c) {
        c.getMatrices().pushMatrix();
        c.getMatrices().scale(0.25f, 0.25f);
    }

    static void endPx(DrawContext c) { c.getMatrices().popMatrix(); }

    // 3x5 픽셀 숫자(HUD v5 시안과 같은 글꼴)
    private static final String[][] FONT = new String[128][];
    static {
        FONT['0'] = new String[]{"###", "#.#", "#.#", "#.#", "###"}; FONT['1'] = new String[]{".#.", "##.", ".#.", ".#.", "###"};
        FONT['2'] = new String[]{"###", "..#", "###", "#..", "###"}; FONT['3'] = new String[]{"###", "..#", ".##", "..#", "###"};
        FONT['4'] = new String[]{"#.#", "#.#", "###", "..#", "..#"}; FONT['5'] = new String[]{"###", "#..", "###", "..#", "###"};
        FONT['6'] = new String[]{"###", "#..", "###", "#.#", "###"}; FONT['7'] = new String[]{"###", "..#", ".#.", ".#.", ".#."};
        FONT['8'] = new String[]{"###", "#.#", "###", "#.#", "###"}; FONT['9'] = new String[]{"###", "#.#", "###", "..#", "###"};
        FONT['/'] = new String[]{"..#", "..#", ".#.", "#..", "#.."}; FONT['.'] = new String[]{"...", "...", "...", "...", ".#."};
    }

    static int pxTextWidth(String s, int k) { return s.length() * 4 * k - k; }

    /** px 좌표계 안에서 호출 */
    static void pxText(DrawContext c, int x, int y, String s, int k, int color) {
        for (int pass = 0; pass < 2; pass++) {
            int cx = x;
            for (char ch : s.toCharArray()) {
                String[] g = ch < 128 ? FONT[ch] : null;
                if (g != null) {
                    for (int j = 0; j < 5; j++) for (int i = 0; i < 3; i++) {
                        if (g[j].charAt(i) != '#') continue;
                        int px = cx + i * k, py = y + j * k;
                        if (pass == 0) c.fill(px - 1, py - 1, px + k + 1, py + k + 1, 0xFF080608);
                        else c.fill(px, py, px + k, py + k, color);
                    }
                }
                cx += 4 * k;
            }
        }
    }

    // ------------------------------------------------------------ 본체
    private static void render(DrawContext c, RenderTickCounter tc) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.options.hudHidden) return;
        float delta = tc.getTickProgress(false);
        int sw = c.getScaledWindowWidth(), sh = c.getScaledWindowHeight();
        vignette(c, sw, sh);
        if (st.boss.entityId >= 0) bossBar(c, sw);
        bottomGroup(c, p, sw, sh, delta);
        cooldowns(c, sw);
        toasts(c, mc, sw, sh);
        keyCard(c, mc, sw, sh);
    }

    private static void vignette(DrawContext c, int sw, int sh) {
        if (st.heavyFlash > 0.01) {
            // 피드백 3: 무거운 타격이 들어가면 화면 가장자리가 금빛으로 번쩍
            int al = (int) (Math.min(1, st.heavyFlash) * 200);
            var m0 = c.getMatrices();
            m0.pushMatrix();
            m0.scale(sw / 1920f, sh / 1080f);
            c.drawTexture(RenderPipelines.GUI_TEXTURED, VIGNETTE, 0, 0, 0, 0, 1920, 1080, 1920, 1080, 1920, 1080, (al << 24) | 0xFFE6A0);
            m0.popMatrix();
        }
        double a = st.hitFlash;
        if (st.self.maxHp > 0 && st.self.hp / st.self.maxHp <= 0.3) a = Math.max(a, 0.25);
        if (a <= 0.01) return;
        int alpha = (int) (Math.min(1, a) * 255);
        var m = c.getMatrices();
        m.pushMatrix();
        m.scale(sw / 1920f, sh / 1080f);
        c.drawTexture(RenderPipelines.GUI_TEXTURED, VIGNETTE, 0, 0, 0, 0, 1920, 1080, 1920, 1080, 1920, 1080, (alpha << 24) | 0xFFFFFF);
        m.popMatrix();
    }

    /** 05번 2.1 아래 가운데 묶음(시안 수치: 보석 중심 = 아래에서 38 GUI) */
    private static void bottomGroup(DrawContext c, ClientPlayerEntity p, int sw, int sh, float delta) {
        ClientState.Self s = st.self;
        int cx = sw * 2, gcy = (sh - 38) * 4; // px 좌표
        boolean numbers = ClientConfig.get().hudNumbers;
        long tick = st.clientTick;
        // 레일
        tex(c, RAIL_TL, 293, 34, (cx - 341) / 4.0, (gcy - 31) / 4.0, 0, 0, 293, 34, -1);
        tex(c, RAIL_TR, 293, 34, (cx + 51) / 4.0, (gcy - 31) / 4.0, 0, 0, 293, 34, -1);
        tex(c, RAIL_BL, 277, 30, (cx - 333) / 4.0, (gcy + 1) / 4.0, 0, 0, 277, 30, -1);
        tex(c, RAIL_BR, 277, 30, (cx + 59) / 4.0, (gcy + 1) / 4.0, 0, 0, 277, 30, -1);
        // 체력(왼쪽 위): 보석 쪽(오른쪽)에서 바깥으로 줄어듦, 맞으면 연분홍 잔상 0.5초, 30% 이하 맥박
        double hpF = clamp01(s.hp / s.maxHp), trailF = clamp01(st.hpTrail / s.maxHp);
        int hpCol = -1;
        if (hpF <= 0.3) { double pulse = 0.75 + 0.25 * Math.sin(tick * 0.6); hpCol = argb(255, (int) (255 * pulse), (int) (255 * pulse), (int) (255 * pulse)); }
        if (trailF > hpF) fillLeft(c, HP_TRAIL, 281, 21, cx - 336, gcy - 26, trailF, 0xB0FFFFFF);
        fillLeft(c, HP, 281, 21, cx - 336, gcy - 26, hpF, hpCol);
        // 기력(왼쪽 아래): 고갈이면 잿빛, 자동 하락 직전 깜빡임
        double stF = clamp01(s.stamina / s.maxStamina);
        boolean blink = (s.autoDrop & 0xFF) > 0 && (tick / 3) % 2 == 0;
        fillLeft(c, s.exhausted ? ST_EX : ST, 265, 17, cx - 328, gcy + 6, stF, blink ? 0x80FFFFFF : -1);
        // 방어도(오른쪽 위): 8칸 눈금은 채움 그림에 포함, 줄어들 때 금 가며 떨어짐
        double defF = clamp01(s.def / s.maxDef);
        fillRight(c, DEF, 281, 21, cx + 56, gcy - 26, defF, st.defCrackTicks > 0 && (tick % 2 == 0) ? 0xC0FFFFFF : -1);
        // 경직(오른쪽 아래): 임계면 깜빡임
        double sgF = clamp01(s.stagger / Math.max(1, s.staggerMax));
        fillRight(c, SG, 265, 17, cx + 64, gcy + 6, sgF, s.critTicks > 0 && (tick / 2) % 2 == 0 ? 0x80FFFFFF : -1);
        // 끝장식
        tex(c, FIN_L, 49, 62, (cx - 385) / 4.0, (gcy - 29) / 4.0, 0, 0, 49, 62, -1);
        tex(c, FIN_R, 49, 62, (cx + 339) / 4.0, (gcy - 29) / 4.0, 0, 0, 49, 62, -1);
        // 기어 보석(흔들림: 올리기 실패)
        double shakeX = s.gearFail > 0 ? Math.sin(tick * 2.4) * 6 : 0;
        tex(c, GEM, 81, 82, (cx - 39 + shakeX) / 4.0, (gcy - 39) / 4.0, 0, 0, 81, 82, -1);
        beginPx(c);
        if (numbers) {
            barLabel(c, (cx - 336 + cx - 56) / 2, gcy - 26, 20, fmt(s.hp) + "/" + fmt(s.maxHp));
            barLabel(c, (cx - 328 + cx - 64) / 2, gcy + 6, 16, (int) Math.floor(s.stamina) + "/" + (int) s.maxStamina);
            barLabel(c, (cx + 56 + cx + 336) / 2, gcy - 26, 20, (int) Math.floor(s.def) + "/" + (int) s.maxDef);
            barLabel(c, (cx + 64 + cx + 328) / 2, gcy + 6, 16, String.valueOf((int) Math.floor(s.stagger)));
        }
        // 보석 숫자: 왼쪽 파랑 = 속도, 오른쪽 주황 = 힘. 예약 중이면 깜빡, 자동 하락이면 붉게, 상한이면 자물쇠
        int k = 3, r = 22;
        boolean spBlink = s.reserveSpeed >= 0 && (tick / 3) % 2 == 0, pwBlink = s.reservePower >= 0 && (tick / 3) % 2 == 0;
        int spCol = (s.autoDrop & 0x100) != 0 && (s.autoDrop & 0xFF) > 0 ? 0xFFFF4040 : 0xFFEEF8FF;
        int pwCol = (s.autoDrop & 0x200) != 0 && (s.autoDrop & 0xFF) > 0 ? 0xFFFF4040 : 0xFFFFF0E2;
        String sp = String.valueOf(s.reserveSpeed >= 0 ? s.reserveSpeed : s.speedGear), pw = String.valueOf(s.reservePower >= 0 ? s.reservePower : s.powerGear);
        if (!spBlink) pxText(c, (int) (cx - r * 0.52 - pxTextWidth(sp, k) / 2.0 + shakeX), gcy - 7, sp, k, spCol);
        if (!pwBlink) pxText(c, (int) (cx + r * 0.52 - pxTextWidth(pw, k) / 2.0 + 1 + shakeX), gcy - 7, pw, k, pwCol);
        if (s.speedGear >= s.speedCap) lock(c, cx - 24, gcy + 9);
        if (s.powerGear >= s.powerCap) lock(c, cx + 18, gcy + 9);
        endPx(c);
        // 퀵 아이템 칸 + 화살표
        int sxp = cx - 34, syp = gcy + 44;
        tex(c, SLOT, 77, 77, (sxp - 4) / 4.0, (syp - 4) / 4.0, 0, 0, 77, 77, s.quickCooldown > 0 ? 0xFF808080 : -1);
        tex(c, AR_L, 21, 30, (cx - 63) / 4.0, (syp + 34 - 13) / 4.0, 0, 0, 21, 30, -1);
        tex(c, AR_R, 21, 30, (cx + 45) / 4.0, (syp + 34 - 13) / 4.0, 0, 0, 21, 30, -1);
        int slot = InputController.quickSlot(p);
        if (slot >= 0) {
            ItemStack stack = p.getInventory().getStack(slot);
            var m = c.getMatrices();
            m.pushMatrix();
            m.translate((sxp + 12) / 4f, (syp + 12) / 4f);
            m.scale(11f / 16f, 11f / 16f);
            c.drawItem(stack, 0, 0);
            m.popMatrix();
            beginPx(c);
            String cnt = String.valueOf(stack.getCount());
            pxText(c, sxp + 68 - 8 - pxTextWidth(cnt, 2) - 2, syp + 68 - 8 - 12, cnt, 2, 0xFFF4EFE4);
            endPx(c);
        }
    }

    private static void barLabel(DrawContext c, int centerX, int y, int h, String s) {
        int k = 2;
        pxText(c, centerX - pxTextWidth(s, k) / 2, y + (h - 5 * k) / 2, s, k, 0xFFF4EFE4);
    }

    private static void lock(DrawContext c, int x, int y) {
        c.fill(x, y + 3, x + 7, y + 9, 0xFFC4943C);
        c.fill(x + 1, y, x + 2, y + 3, 0xFFC4943C);
        c.fill(x + 5, y, x + 6, y + 3, 0xFFC4943C);
        c.fill(x + 2, y, x + 5, y + 1, 0xFFC4943C);
        c.fill(x + 3, y + 5, x + 4, y + 7, 0xFF1C1206);
    }

    /** 왼쪽 막대: 오른쪽(보석 쪽) 끝에서 frac 만큼 */
    private static void fillLeft(DrawContext c, Identifier id, int w, int h, int x, int y, double frac, int col) {
        int vis = (int) Math.round(w * frac);
        if (vis <= 0) return;
        tex(c, id, w, h, (x + w - vis) / 4.0, y / 4.0, w - vis, 0, vis, h, col);
    }

    /** 오른쪽 막대: 왼쪽(보석 쪽) 끝에서 frac 만큼 */
    private static void fillRight(DrawContext c, Identifier id, int w, int h, int x, int y, double frac, int col) {
        int vis = (int) Math.round(w * frac);
        if (vis <= 0) return;
        tex(c, id, w, h, x / 4.0, y / 4.0, 0, 0, vis, h, col);
    }

    // ------------------------------------------------------------ 05번 2.2 오른쪽 위 쿨타임(재사용 대기 중인 스킬만)
    private static void cooldowns(DrawContext c, int sw) {
        List<Object[]> list = st.self.cooldowns;
        if (list.isEmpty()) return;
        int cw = 64;
        int x = sw * 4 - 40 - cw, y = 40;
        for (Object[] cd : list) {
            String id = (String) cd[0];
            int left = (int) cd[1], total = Math.max(1, (int) cd[2]);
            tex(c, CD, 72, 73, (x - 4) / 4.0, (y - 4) / 4.0, 0, 0, 72, 73, -1);
            tex(c, skillIcon(id), 64, 64, (x + 8) / 4.0, (y + 8) / 4.0, 0, 0, 64, 64, -1);
            beginPx(c);
            // 어두운 부채꼴이 시계방향으로 걷힘
            double frac = left / (double) total;
            pie(c, x + 32, y + 32, 24, frac);
            double sec = left / 20.0;
            String s = sec < 3 ? String.format("%.1f", sec) : String.valueOf((int) Math.ceil(sec));
            pxText(c, x + 32 - pxTextWidth(s, 2) / 2, y + cw + 8, s, 2, 0xFFFFE2A8);
            endPx(c);
            // 지정 키(2026-11-29 결정: 아이콘 아래 작은 글자)
            String key = keyForSkill(id);
            if (key != null) {
                var m = c.getMatrices();
                m.pushMatrix();
                m.translate((x + 4) / 4f, (y + 2) / 4f);
                m.scale(0.5f, 0.5f);
                c.drawTextWithShadow(MinecraftClient.getInstance().textRenderer, key, 0, 0, 0xFFF4EFE4);
                m.popMatrix();
            }
            x -= cw + 20;
        }
    }

    static String keyForSkill(String id) {
        if (st.status == null || !st.status.has("slots")) return null;
        var slots = st.status.getAsJsonArray("slots");
        for (int i = 0; i < slots.size() && i < Keys.skill.length; i++) {
            if (id.equals(slots.get(i).getAsString())) return Keys.label(Keys.skill[i]);
        }
        return null;
    }

    private static void pie(DrawContext c, int cx, int cy, int r, double frac) {
        if (frac <= 0) return;
        double end = frac * Math.PI * 2;
        for (int yy = -r; yy <= r; yy += 2) {
            for (int xx = -r; xx <= r; xx += 2) {
                if (xx * xx + yy * yy > r * r) continue;
                double ang = Math.atan2(xx, -yy);
                if (ang < 0) ang += Math.PI * 2;
                // 시계방향으로 걷힘: 남은 비율만큼 끝쪽이 어둡게
                if (ang >= Math.PI * 2 - end) c.fill(cx + xx, cy + yy, cx + xx + 2, cy + yy + 2, 0x96000000);
            }
        }
    }

    // ------------------------------------------------------------ 05번 2.3 조준점 주변
    private static void crosshair(DrawContext c, RenderTickCounter tc) {
        int sw = c.getScaledWindowWidth(), sh = c.getScaledWindowHeight();
        double cx = sw / 2.0, cy = sh / 2.0;
        ClientState.Self s = st.self;
        boolean crit = s.critTicks > 0;
        tex(c, crit ? CROSS_BROKEN : CROSS, 60, 60, cx - 7.5, cy - 7.5, 0, 0, 60, 60, -1);
        MinecraftClient mc = MinecraftClient.getInstance();
        if (crit) {
            String txt = "경직";
            c.drawTextWithShadow(mc.textRenderer, txt, (int) (cx - mc.textRenderer.getWidth(txt) / 2.0), (int) cy + 10, 0xFFFF8AD0);
        }
        // 경직 막대: 조준점 아래 12, 40×2 — 0보다 크면 나타남
        if (s.stagger > 0.5 && !crit) {
            double f = clamp01(s.stagger / Math.max(1, s.staggerMax));
            var m = c.getMatrices();
            m.pushMatrix();
            m.translate((float) (cx - 20), (float) (cy + 12));
            m.scale(40f / 265f * 4f / 4f, 2f / 17f);
            c.drawTexture(RenderPipelines.GUI_TEXTURED, SG, 0, 0, 0, 0, (int) (265 * f), 17, (int) (265 * f), 17, 265, 17, -1);
            m.popMatrix();
        }
        // 크로스 카운터 창: 금색 고리가 6틱 동안 안쪽으로 줄어듦
        if (s.crossTicks > 0) {
            double k = s.crossTicks / 6.0;
            double size = 10 + 22 * k;
            texScaled(c, RING, 128, 128, cx - size / 2, cy - size / 2, size / 128.0, 0xFFFFFFFF);
        }
        // 휘기 창: 얇은 원호가 2~4틱 동안 채워짐
        if (InputController.curveWindowLeft > 0 && ClientConfig.get().curveArc) {
            double prog = 1 - InputController.curveWindowLeft / (double) Math.max(1, InputController.curveWindowTotal);
            arc(c, cx, cy, 11, prog, 0xFFF2EDE4);
        }
        // 초고속 베기 형태 선택: 왼쪽 곡선 / 위 직선 / 오른쪽 곡선 + 남은 시간 원호
        if (s.chogoSelecting) {
            int sel = s.chogoDefault;
            for (int i = 0; i < 3; i++) {
                boolean locked = i != 1 && !s.curveUnlocked;
                int formIdx = i == 0 ? 1 : i == 1 ? 0 : 2; // 아이콘 순서 왼·직·오 ↔ 형태 번호 1·0·2
                int state = locked ? 2 : (sel == formIdx ? 1 : 0);
                double ox = i == 0 ? -20 : i == 1 ? -6 : 8, oy = i == 1 ? -22 : -6;
                tex(c, FORM[i][state], 48, 48, cx + ox, cy + oy, 0, 0, 48, 48, -1);
            }
            double prog = s.chogoTotal > 0 ? s.chogoLeft / (double) s.chogoTotal : 0;
            arc(c, cx, cy, 24, prog, 0xFFF5C451);
        }
        // 패링 결과 글자 0.6초
        if (st.parryTextTicks > 0 && ClientConfig.get().parryText) {
            c.drawTextWithShadow(mc.textRenderer, st.parryText, (int) cx + 12, (int) cy - 12, 0xFFF5C451);
        }
    }

    private static void arc(DrawContext c, double cx, double cy, double r, double prog, int col) {
        beginPx(c);
        int n = 64;
        for (int i = 0; i < n * prog; i++) {
            double a = -Math.PI / 2 + Math.PI * 2 * i / n;
            int x = (int) Math.round((cx + Math.cos(a) * r) * 4), y = (int) Math.round((cy + Math.sin(a) * r) * 4);
            c.fill(x - 1, y - 1, x + 2, y + 2, 0xFF0C1018);
            c.fill(x, y, x + 1, y + 1, col);
        }
        endPx(c);
    }

    // ------------------------------------------------------------ 05번 2.5 보스 바
    private static void bossBar(DrawContext c, int sw) {
        ClientState.Boss b = st.boss;
        MinecraftClient mc = MinecraftClient.getInstance();
        int alpha = (int) (255 * clamp01(b.intro));
        int a24 = (alpha << 24) | 0xFFFFFF;
        double cx = sw / 2.0;
        // 이름 글자(임시 이미지 글자) + 작은 글자
        double ts = 0.15;
        texScaled(c, BOSS_TITLE, 363, 83, cx - 363 * ts / 2, 0, ts, a24);
        String sub = "고대 철골렘";
        var m = c.getMatrices();
        m.pushMatrix();
        m.translate((float) (cx - mc.textRenderer.getWidth(sub) * 0.3), 11.5f);
        m.scale(0.6f, 0.6f);
        c.drawTextWithShadow(mc.textRenderer, sub, 0, 0, (alpha << 24) | 0xC9A45C);
        m.popMatrix();
        // 틀 + 채움(240×8) + 잔상
        double fx = cx - 120, fy = 18;
        tex(c, BOSS_FRAME, 1069, 66, fx - 53 / 4.0, fy - 17 / 4.0, 0, 0, 1069, 66, a24);
        double f = clamp01(b.hp / b.maxHp), tf = clamp01(b.hpTrail / b.maxHp);
        if (tf > f) tex(c, BOSS_FILL, 960, 32, fx, fy, 0, 0, (int) (960 * tf), 32, (alpha * 6 / 10 << 24) | 0xFFC0C0);
        tex(c, BOSS_FILL, 960, 32, fx, fy, 0, 0, (int) (960 * f), 32, a24);
        // 경직: 체력 막대 아래 2단위 얇은 줄(무릎 꿇음 중 금색)
        double sg = clamp01(b.stagger / Math.max(1, b.staggerMax));
        int sgCol = b.state == 10 ? 0xFFF5C451 : 0xFFFF8AD0;
        beginPx(c);
        int sx = (int) (fx * 4), sy = (int) ((fy + 10) * 4);
        c.fill(sx - 1, sy - 1, sx + 961, sy + 9, 0xC0121726);
        c.fill(sx, sy, sx + (int) (960 * sg), sy + 8, sgCol);
        endPx(c);
        // 페이즈 글자(전환 시 깨지듯 반짝)
        int ph = Math.max(1, Math.min(3, b.phase));
        double px = fx + 240 + 8, pyy = fy - 4;
        int phCol = b.phaseFlash > 0 && (st.clientTick / 2) % 2 == 0 ? 0x60FFFFFF : a24;
        texScaled(c, PHASE[ph - 1], 156, 60, px, pyy, 0.22, phCol);
        // 외피 아이콘 5개(각 14×14, 4상태)
        double ix = cx - (5 * 14 + 4 * 3) / 2.0, iy = fy + 14;
        for (int i = 0; i < 5; i++) {
            double frac = b.shellMax[i] > 0 ? b.shell[i] / b.shellMax[i] : 0;
            int state = frac <= 0 ? 3 : frac <= 0.33 ? 2 : frac <= 0.66 ? 1 : 0;
            tex(c, SHELL[i], 224, 56, ix + i * 17, iy, state * 56, 0, 56, 56, a24);
        }
    }

    // ------------------------------------------------------------ 안내·키 카드
    private static void toasts(DrawContext c, MinecraftClient mc, int sw, int sh) {
        int y = sh - 74;
        for (int i = st.toasts.size() - 1; i >= 0 && i >= st.toasts.size() - 3; i--) {
            ClientState.Toast t = st.toasts.get(i);
            int alpha = Math.min(255, t.life()[0] * 20);
            int col = t.kind() == 1 ? 0xFF8A80 : 0xF4EFE4;
            c.drawCenteredTextWithShadow(mc.textRenderer, t.text(), sw / 2, y, (alpha << 24) | col);
            y -= 10;
        }
    }

    private static void keyCard(DrawContext c, MinecraftClient mc, int sw, int sh) {
        if (!st.self.keyCard || !InputController.inCombat()) return;
        int w = 150, h = 118;
        int x = sw - w - 8, y = sh / 2 - h / 2;
        var m = c.getMatrices();
        m.pushMatrix();
        m.translate(x, y);
        m.scale(w / 1614f, h / 974f);
        c.drawTexture(RenderPipelines.GUI_TEXTURED, PANEL, 0, 0, 0, 0, 1614, 974, 1614, 974, 1614, 974, 0xE0FFFFFF);
        m.popMatrix();
        String[][] rows = {{"좌클릭", "베기(3연타)"}, {"우클릭", "막기(+S 전신)"}, {Keys.label(Keys.thrust), "찌르기"},
                {Keys.label(Keys.dash), "대시"}, {Keys.label(Keys.roll), "구르기"}, {"휠", "속도 기어"},
                {Keys.label(Keys.powerUp) + "/" + Keys.label(Keys.powerDown), "힘 기어"}, {Keys.label(Keys.skill[0]) + "·" + Keys.label(Keys.skill[1]) + "·" + Keys.label(Keys.skill[2]), "스킬"},
                {Keys.label(Keys.quickUse), "퀵 아이템"}, {Keys.label(Keys.toggleCombat), "납도"}};
        c.drawTextWithShadow(mc.textRenderer, "조작 안내", x + 8, y + 6, 0xFFC9A45C);
        for (int i = 0; i < rows.length; i++) {
            c.drawTextWithShadow(mc.textRenderer, rows[i][0], x + 8, y + 18 + i * 9, 0xFFF5C451);
            c.drawTextWithShadow(mc.textRenderer, rows[i][1], x + 72, y + 18 + i * 9, 0xFFF4EFE4);
        }
    }

    static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    static int argb(int a, int r, int g, int b) { return (a << 24) | (r << 16) | (g << 8) | b; }
    static String fmt(double v) { return v == Math.floor(v) ? String.valueOf((int) v) : String.valueOf((int) Math.floor(v)); }
}
