package com.isekai.combat.client.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.isekai.combat.client.config.ClientConfig;
import com.isekai.combat.client.input.Keys;
import com.isekai.combat.client.net.ClientNet;
import com.isekai.combat.client.net.ClientState;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Locale;

/**
 * 05번 4장 훈련장 메뉴(J, 권한 있는 사람만): 붉은 쇠 테두리, 왼쪽 세로 탭 6개(캐릭터·보스·허수아비·표시·기록·조작).
 * 모든 버튼은 /train 명령을 서버에 보내고, 결과 한 줄을 아래에 표시한다.
 */
public final class TrainingScreen extends Screen {

    private static final String[] TABS = {"캐릭터", "보스", "허수아비", "표시", "기록", "조작"};
    private static final String[] STATS = {"STR", "AGI", "VIT", "DEX", "DEF", "INSIGHT"};
    private static final String[] STAT_KO = {"힘", "민첩", "체력", "손재주", "방어도", "통찰"};
    private static final String[] SKILLS = {"SWORD_MASTERY", "CHOGOSOK_SLASH", "FORWARD_THRUST", "TIP_RECOVERY"};
    private static final String[] SKILL_KO = {"검류 숙련", "초고속 베기", "전진 찌르기", "검끝 회수"};

    private final ClientState st;
    private static int tab;

    /** 개발용 자동 시연에서 탭 고르기 */
    public static void setTab(int t) { tab = t; }
    private final UiKit.Widgets w = new UiKit.Widgets();
    private boolean down;
    private int logFilter; // 0 전체 1 나 2 보스
    private int logScroll;
    private KeyBinding rebinding;
    private int sliderDrag = -1;

    public TrainingScreen(ClientState st) {
        super(Text.literal("훈련장"));
        this.st = st;
    }

    /** 피드백 3: 화면이 작거나 GUI 배율이 크면(3·4) 메뉴 전체를 줄여서 넘치지 않게 */
    private float ui = 1f;
    private int keyScroll;
    private static final int KEY_ROWS = 10;

    private void updateScale() { ui = Math.min(1f, Math.min((width - 8) / 400f, (height - 8) / 260f)); }
    private int vw() { return (int) Math.floor(width / ui); }
    private int vh() { return (int) Math.floor(height / ui); }
    int left() { return (vw() - 400) / 2; }
    int top() { return (vh() - 260) / 2; }

    private void cmd(String c) { ClientNet.command(c); }

    @Override
    protected void init() { updateScale(); rebuild(); }

    @Override
    public void tick() { super.tick(); updateScale(); rebuild(); }

    private UiKit.Button btn(int x, int y, int ww, String label, Runnable r) { return w.add(new UiKit.Button(x, y, ww, 16, label, r)); }

    private UiKit.Button tog(int x, int y, int ww, String label, boolean on, Runnable r) {
        UiKit.Button b = btn(x, y, ww, label, r);
        b.toggle = true;
        b.on = on;
        return b;
    }

    private void rebuild() {
        w.clear();
        int x = left() + 84, y = top() + 30;
        JsonObject t = st.train;
        switch (tab) {
            case 0 -> {
                int lv = t == null ? 1 : t.get("level").getAsInt();
                btn(x, y, 20, "−", () -> cmd("level " + Math.max(1, lv - 1)));
                btn(x + 74, y, 20, "+", () -> cmd("level " + Math.min(50, lv + 1)));
                btn(x + 96, y, 30, "10", () -> cmd("level 10"));
                boolean sw = t != null && "APPRENTICE_SWORDSMAN".equals(t.get("jobId").getAsString());
                btn(x + 132, y, 90, sw ? "직업: 견습검사" : "직업: 무직", () -> cmd("class " + (sw ? "none" : "swordsman")));
                btn(x + 226, y, 82, "기본 장비 다시 받기", () -> cmd("kit"));
                for (int i = 0; i < 6; i++) {
                    final String id = STATS[i];
                    int v = statBase(i);
                    int ry = y + 22 + i * 17;
                    btn(x + 160, ry, 18, "−", () -> cmd("stat " + id + " " + Math.max(1, v - 1)));
                    btn(x + 180, ry, 18, "+", () -> cmd("stat " + id + " " + Math.min(100, v + 1)));
                }
                btn(x + 204, y + 22, 50, "모두 10", () -> cmd("stat all 10"));
                btn(x + 204, y + 40, 50, "모두 20", () -> cmd("stat all 20"));
                btn(x + 256, y + 22, 54, "스탯 되돌리기", () -> cmd("statsreset"));
                btn(x + 256, y + 40, 54, "포인트 +5/+1", () -> cmd("points " + (pts("statPoints") + 5) + " " + (pts("skillPoints") + 1)));
                for (int i = 0; i < 4; i++) {
                    final String id = SKILLS[i];
                    int lvS = t == null || !t.has("skillLevels") ? 0 : t.getAsJsonObject("skillLevels").get(id).getAsInt();
                    int ry = y + 128 + i * 17;
                    btn(x + 90, ry, 18, "−", () -> cmd("skill " + id + " " + Math.max(0, lvS - 1)));
                    btn(x + 110, ry, 18, "+", () -> cmd("skill " + id + " " + Math.min(5, lvS + 1)));
                    btn(x + 130, ry, 44, "숙련 150", () -> cmd("prof " + id + " 150"));
                }
                btn(x + 180, y + 128, 64, "가득 채우기", () -> cmd("fill"));
                JsonObject dbg = t == null ? null : t.getAsJsonObject("debug");
                boolean god = dbg != null && dbg.get("god").getAsBoolean();
                tog(x + 246, y + 128, 64, "무적", god, () -> cmd("god " + (god ? "off" : "on")));
                boolean lock = t != null && t.getAsJsonObject("conditions").get("locked").getAsBoolean();
                tog(x + 180, y + 146, 130, "인간 조건 고정", lock, () -> cmd("lockcond " + (lock ? "off" : "on")));
                btn(x + 180, y + 164, 64, "스태미나 5", () -> cmd("stamina 5"));
                btn(x + 246, y + 164, 64, "숙련 검술 150", () -> cmd("prof SWORDSMANSHIP 150"));
                for (int i = 0; i < 3; i++) {
                    final int n = i + 1;
                    btn(x + 180 + i * 44, y + 182, 42, "저장 " + n, () -> cmd("preset save " + n));
                    btn(x + 180 + i * 44, y + 200, 42, "불러오기 " + n, () -> cmd("preset load " + n));
                }
            }
            case 1 -> {
                for (int p = 1; p <= 3; p++) { final int pp = p; btn(x + (p - 1) * 76, y, 72, "소환 · 페이즈 " + p, () -> cmd("boss spawn " + pp)); }
                btn(x + 228, y, 70, "제거", () -> cmd("boss remove"));
                JsonObject b = t == null ? null : t.getAsJsonObject("boss");
                boolean ai = b == null || b.get("ai").getAsBoolean();
                tog(x, y + 20, 100, "AI 정지(서 있기만)", !ai, () -> cmd("boss ai " + (ai ? "off" : "on")));
                boolean inv = b != null && b.get("invuln").getAsBoolean();
                tog(x + 104, y + 20, 90, "보스 무적", inv, () -> cmd("boss invuln " + (inv ? "off" : "on")));
                double[] sp = {0.25, 0.5, 0.75, 1.0};
                for (int i = 0; i < 4; i++) {
                    final double v = sp[i];
                    UiKit.Button bb = btn(x + i * 56, y + 40, 54, "속도 " + (v == 1.0 ? "1.0" : String.valueOf(v)), () -> cmd("boss speed " + v));
                    if (b != null && Math.abs(b.get("speed").getAsDouble() - v) < 1e-6) bb.label = "[속도 " + (v == 1.0 ? "1.0" : String.valueOf(v)) + "]";
                }
                String[][] pats = {{"front_smash", "양팔 내려찍기"}, {"blade_slash", "칼날 베기"}, {"heavy_cleave", "대각 내려베기"}, {"wide_shockwave", "짓밟기 충격파"},
                        {"charge", "어깨 돌진"}, {"dual_overlap", "칼날·주먹 연계"}, {"rear_stomp", "뒤 짓밟기"}};
                for (int i = 0; i < pats.length; i++) {
                    final String id = pats[i][0];
                    btn(x + (i % 4) * 76, y + 64 + (i / 4) * 18, 74, pats[i][1], () -> cmd("boss pattern " + id));
                }
                String[][] parts = {{"head", "머리"}, {"chest", "가슴"}, {"left_arm", "왼팔"}, {"right_arm", "오른팔"}, {"legs", "다리"}, {"all", "전부"}};
                for (int i = 0; i < parts.length; i++) {
                    final String id = parts[i][0];
                    btn(x + i * 51, y + 106, 49, parts[i][1] + " 리셋", () -> cmd("boss shell " + id + " reset"));
                    btn(x + i * 51, y + 124, 49, parts[i][1] + " 파괴", () -> cmd("boss shell " + id + " break"));
                }
                btn(x, y + 150, 100, "경기장 짓기", () -> cmd("arena build"));
                btn(x + 104, y + 150, 100, "경기장 입구로", () -> cmd("tp"));
                btn(x + 208, y + 150, 100, "수문장의 핵 받기", () -> cmd("core"));
            }
            case 2 -> {
                btn(x, y, 220, "허수아비 소환: 가만히", () -> cmd("dummy still"));
                btn(x, y + 20, 220, "허수아비 소환: 막기 자세 유지", () -> cmd("dummy block"));
                btn(x, y + 40, 220, "허수아비 소환: 2초마다 칼 휘두름", () -> cmd("dummy swing"));
                btn(x, y + 66, 220, "허수아비 모두 제거", () -> cmd("clear"));
                btn(x, y + 92, 220, "견습 직검 받기", () -> cmd("sword"));
            }
            case 3 -> {
                JsonObject d = t == null ? null : t.getAsJsonObject("debug");
                boolean blade = d != null && d.get("blade").getAsBoolean(), hb = d != null && d.get("hurtbox").getAsBoolean();
                boolean ct = d != null && d.get("contact").getAsBoolean(), path = d != null && d.get("path").getAsBoolean();
                tog(x, y, 230, "판정 칼날 (서버 빨강 / 화면 초록)", blade, () -> cmd("debug blade " + (blade ? "off" : "on")));
                tog(x, y + 18, 230, "피격 상자 (노랑 / 급소 주황)", hb, () -> cmd("debug hurtbox " + (hb ? "off" : "on")));
                tog(x, y + 36, 230, "접촉 지점 (흰 X + 글자)", ct, () -> cmd("debug contact " + (ct ? "off" : "on")));
                tog(x, y + 54, 230, "칼끝 경로 (파랑 점 / 하늘색 선)", path, () -> cmd("debug path " + (path ? "off" : "on")));
                btn(x + 234, y, 76, "모두 켜기", () -> cmd("debug all on"));
                btn(x + 234, y + 18, 76, "모두 끄기", () -> cmd("debug all off"));
                boolean dn = d != null && d.get("damageNumbers").getAsBoolean(), ins = d != null && d.get("insightMax").getAsBoolean();
                tog(x, y + 80, 150, "피해 숫자", dn, () -> cmd("dmgnum " + (dn ? "off" : "on")));
                tog(x + 154, y + 80, 156, "통찰 최대처럼 보기", ins, () -> cmd("insight " + (ins ? "off" : "on")));
                int lag = d == null ? 0 : d.get("lag").getAsInt();
                int[] lags = {0, 50, 100, 150};
                for (int i = 0; i < 4; i++) {
                    final int l = lags[i];
                    btn(x + i * 78, y + 106, 74, (lag == l ? "[" : "") + "지연 " + l + "ms" + (lag == l ? "]" : ""), () -> cmd("lag " + l));
                }
            }
            case 4 -> {
                String[] f = {"전체", "나", "보스"};
                for (int i = 0; i < 3; i++) { final int ff = i; btn(x + i * 52, y, 50, (logFilter == i ? "[" : "") + f[i] + (logFilter == i ? "]" : ""), () -> logFilter = ff); }
                btn(x + 166, y, 70, "파일로 저장", () -> cmd("log save"));
                btn(x + 240, y, 70, "기록 비우기", () -> { cmd("log clear"); st.log.clear(); });
            }
            case 5 -> {
                // 피드백 3: 두 칸 × 10줄만 보이고 나머지는 휠로 넘김(겹치거나 패널 밖으로 넘치지 않게)
                List<KeyBinding> keys = Keys.ALL;
                int perCol = (keys.size() + 1) / 2;
                keyScroll = Math.max(0, Math.min(Math.max(0, perCol - KEY_ROWS), keyScroll));
                for (int i = 0; i < keys.size(); i++) {
                    KeyBinding kb = keys.get(i);
                    int col = i / perCol, row = i % perCol - keyScroll;
                    if (row < 0 || row >= KEY_ROWS) continue;
                    String name = Text.translatable(kb.getTranslationKey()).getString();
                    String lab = rebinding == kb ? "> 키를 누르세요 <" : name + ": " + Keys.label(kb);
                    btn(x + col * 156, y + row * 15, 152, lab, () -> rebinding = kb);
                }
                ClientConfig c = ClientConfig.get();
                int yy = y + KEY_ROWS * 15 + 14;
                btn(x, yy, 70, "기본값으로", () -> {
                    for (KeyBinding kb : Keys.ALL) kb.setBoundKey(kb.getDefaultKey());
                    KeyBinding.updateKeysByCode();
                    client.options.write();
                    ClientConfig.reset();
                });
                btn(x + 74, yy, 56, String.format(Locale.ROOT, "거리 %.1f", c.cameraDistance), () -> { c.cameraDistance = c.cameraDistance >= 6 ? 2 : c.cameraDistance + 0.2; ClientConfig.save(); });
                btn(x + 132, yy, 56, String.format(Locale.ROOT, "어깨 %.2f", c.shoulderRight), () -> { c.shoulderRight = c.shoulderRight >= 1 ? 0 : c.shoulderRight + 0.05; ClientConfig.save(); });
                tog(x + 190, yy, 60, "흔들림", c.cameraShake, () -> { c.cameraShake = !c.cameraShake; ClientConfig.save(); });
                btn(x + 252, yy, 58, String.format(Locale.ROOT, "휘기 %.2f", c.curveSensitivity), () -> { c.curveSensitivity = c.curveSensitivity >= 0.5 ? 0.1 : c.curveSensitivity + 0.05; ClientConfig.save(); });
                tog(x + 74, yy + 17, 76, "HUD 숫자", c.hudNumbers, () -> { c.hudNumbers = !c.hudNumbers; ClientConfig.save(); });
                tog(x + 152, yy + 17, 76, "휠 반전", c.invertWheel, () -> { c.invertWheel = !c.invertWheel; ClientConfig.save(); });
                tog(x + 230, yy + 17, 80, "잔혹 표현", c.gore, () -> { c.gore = !c.gore; ClientConfig.save(); });
                tog(x, yy + 17, 72, "분리 카메라", c.decoupledCamera, () -> { c.decoupledCamera = !c.decoupledCamera; ClientConfig.save(); });
            }
            default -> {}
        }
    }

    private int statBase(int i) {
        if (st.train == null) return 10;
        JsonArray a = st.train.getAsJsonArray("stats");
        return a.get(i).getAsJsonObject().get("base").getAsInt();
    }

    private int pts(String k) { return st.train == null ? 0 : st.train.get(k).getAsInt(); }

    @Override
    public void render(DrawContext c, int rmx, int rmy, float delta) {
        updateScale();
        int mx = (int) (rmx / ui), my = (int) (rmy / ui);
        c.getMatrices().pushMatrix();
        c.getMatrices().scale(ui, ui);
        renderScaled(c, mx, my);
        c.getMatrices().popMatrix();
    }

    private void renderScaled(DrawContext c, int mx, int my) {
        int x = left(), y = top();
        UiKit.panel(c, true, x, y, 400, 260);
        c.drawTextWithShadow(textRenderer, "훈련장", x + 16, y + 10, 0xFFE07060);
        for (int i = 0; i < TABS.length; i++) {
            int tx = x + 10, ty = y + 30 + i * 22;
            boolean hover = mx >= tx && mx < tx + 66 && my >= ty && my < ty + 18;
            UiKit.stretch(c, i == tab ? UiKit.TAB_S : hover ? UiKit.TAB_H : UiKit.TAB_N, 285, 70, tx, ty, 66, 18, -1);
            c.drawCenteredTextWithShadow(textRenderer, TABS[i], tx + 33, ty + 5, i == tab ? 0xFFF5C451 : 0xFFF4EFE4);
        }
        int cx = x + 84, cy = y + 30;
        JsonObject t = st.train;
        if (tab == 0 && t != null) {
            c.drawTextWithShadow(textRenderer, "레벨 " + t.get("level").getAsInt(), cx + 24, cy + 4, 0xFFF4EFE4);
            for (int i = 0; i < 6; i++) {
                int ry = cy + 22 + i * 17;
                JsonObject o = t.getAsJsonArray("stats").get(i).getAsJsonObject();
                c.drawTextWithShadow(textRenderer, STAT_KO[i], cx, ry + 4, 0xFFC9A45C);
                // 슬라이더(1~100)
                UiKit.stretch(c, UiKit.SLIDER, 484, 29, cx + 40, ry + 4, 90, 6, -1);
                double f = (o.get("base").getAsInt() - 1) / 99.0;
                UiKit.stretch(c, UiKit.KNOB, 28, 53, cx + 40 + f * 86, ry + 1, 5, 11, -1);
                c.drawTextWithShadow(textRenderer, String.valueOf(o.get("base").getAsInt()), cx + 136, ry + 4, 0xFFF4EFE4);
            }
            c.drawTextWithShadow(textRenderer, "스탯 포인트 " + t.get("statPoints").getAsInt() + " · 스킬 포인트 " + t.get("skillPoints").getAsInt(), cx + 204, cy + 62, 0xFFF5C451);
            c.drawTextWithShadow(textRenderer, String.format(Locale.ROOT, "통제력 %s", StatusScreen.fmt(t.getAsJsonObject("derived").get("control").getAsDouble())), cx + 204, cy + 76, 0xFFF4EFE4);
            for (int i = 0; i < 4; i++) {
                int lvS = t.getAsJsonObject("skillLevels").get(SKILLS[i]).getAsInt();
                c.drawTextWithShadow(textRenderer, SKILL_KO[i] + " " + lvS, cx, cy + 132 + i * 17, 0xFFF4EFE4);
            }
        } else if (tab == 4) {
            int ly = cy + 22;
            int shown = 0;
            List<ClientState.LogLine> lines = st.log;
            int start = Math.max(0, lines.size() - 15 - logScroll);
            for (int i = start; i < lines.size() - logScroll && shown < 15; i++) {
                ClientState.LogLine l = lines.get(i);
                if (logFilter == 1 && l.boss() || logFilter == 2 && !l.boss()) continue;
                var m = c.getMatrices();
                m.pushMatrix();
                m.translate(cx, ly + shown * 12);
                m.scale(0.66f, 0.66f);
                c.drawTextWithShadow(textRenderer, l.time() + " " + l.text(), 0, 0, l.boss() ? 0xFFFFB0A0 : 0xFFF4EFE4);
                m.popMatrix();
                shown++;
            }
            if (lines.isEmpty()) c.drawTextWithShadow(textRenderer, "아직 판정 기록이 없습니다. 허수아비를 베어 보세요.", cx, ly, 0xFFB0B0B0);
        } else if (tab == 5) {
            int perCol = (Keys.ALL.size() + 1) / 2;
            if (perCol > KEY_ROWS) {
                String hint = "마우스 휠: 키 목록 넘기기 (" + (keyScroll + 1) + "~" + Math.min(perCol, keyScroll + KEY_ROWS) + " / " + perCol + "줄)";
                var m = c.getMatrices();
                m.pushMatrix();
                m.translate(cx, cy + KEY_ROWS * 15 + 2);
                m.scale(0.66f, 0.66f);
                c.drawTextWithShadow(textRenderer, hint, 0, 0, 0xFFB0B0B0);
                m.popMatrix();
            }
        }
        w.render(c, textRenderer, mx, my, down);
        c.drawTextWithShadow(textRenderer, st.trainFeedback, x + 16, y + 244, 0xFF80FFAA);
    }

    @Override
    public boolean mouseClicked(double rmx, double rmy, int button) {
        double mx = rmx / ui, my = rmy / ui;
        down = true;
        int x = left(), y = top();
        if (rebinding != null) {
            rebinding.setBoundKey(InputUtil.Type.MOUSE.createFromCode(button));
            finishRebind();
            return true;
        }
        for (int i = 0; i < TABS.length; i++) {
            int tx = x + 10, ty = y + 30 + i * 22;
            if (mx >= tx && mx < tx + 66 && my >= ty && my < ty + 18) { tab = i; UiKit.tabSound(); rebuild(); return true; }
        }
        if (tab == 0) {
            int cx = x + 84, cy = y + 30;
            for (int i = 0; i < 6; i++) {
                int ry = cy + 22 + i * 17;
                if (mx >= cx + 40 && mx < cx + 130 && my >= ry && my < ry + 12) { sliderDrag = i; return true; }
            }
        }
        if (w.click(mx, my)) return true;
        return super.mouseClicked(rmx, rmy, button);
    }

    @Override
    public boolean mouseReleased(double rmx, double rmy, int button) {
        double mx = rmx / ui;
        down = false;
        if (sliderDrag >= 0) {
            int cx = left() + 84;
            int v = (int) Math.round(1 + Math.max(0, Math.min(1, (mx - cx - 40) / 90.0)) * 99);
            cmd("stat " + STATS[sliderDrag] + " " + v);
            sliderDrag = -1;
        }
        return super.mouseReleased(rmx, rmy, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        if (tab == 4) { logScroll = Math.max(0, Math.min(Math.max(0, st.log.size() - 15), logScroll + (v > 0 ? 1 : -1))); return true; }
        if (tab == 5) { keyScroll += v > 0 ? -1 : 1; rebuild(); return true; }
        return super.mouseScrolled(mx, my, h, v);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (rebinding != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) rebinding.setBoundKey(InputUtil.UNKNOWN_KEY);
            else rebinding.setBoundKey(InputUtil.fromKeyCode(key, scan));
            finishRebind();
            return true;
        }
        if (Keys.training.matchesKey(key, scan)) { close(); return true; }
        return super.keyPressed(key, scan, mods);
    }

    private void finishRebind() {
        rebinding = null;
        KeyBinding.updateKeysByCode();
        client.options.write();
        rebuild();
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    public void renderBackground(DrawContext c, int mx, int my, float delta) { c.fill(0, 0, width, height, 0x80000000); }

    static InputUtil.Key bound(KeyBinding kb) { return KeyBindingHelper.getBoundKeyOf(kb); }
}
