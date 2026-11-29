package com.isekai.combat.client.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.isekai.combat.client.hud.Hud;
import com.isekai.combat.client.input.Keys;
import com.isekai.combat.client.net.ClientNet;
import com.isekai.combat.client.net.ClientState;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

/**
 * 05번 3장 상태창(K): 흑요석 유리판 + 금박 테두리, 탭 4개(능력치·스킬·숙련·몸 상태), 숫자키 1~4로 전환, K/Esc 닫기.
 * 모든 값은 서버가 보낸 것(04번 13장).
 */
public final class StatusScreen extends Screen {

    private static final String[] TABS = {"능력치", "스킬", "숙련", "몸 상태"};
    static final Identifier XP_FILL = Identifier.of("isekaicombat", "textures/gui/hud/ui_04_stamina_fill.png");
    static final Identifier PROF_FILL = Identifier.of("isekaicombat", "textures/gui/hud/ui_02_defense_fill.png");

    private final ClientState st;
    private int tab;
    private final UiKit.Widgets w = new UiKit.Widgets();
    private boolean mouseDown;
    private String dragSkill;
    private float spin = 200;
    private String pendingInvest;

    public StatusScreen(ClientState st) {
        super(Text.literal("상태창"));
        this.st = st;
    }

    /** 피드백 3: GUI 배율 3·4나 작은 창에서도 넘치지 않게 전체를 줄임 */
    private float ui = 1f;
    private void updateScale() { ui = Math.min(1f, Math.min((width - 8) / 400f, (height - 8) / 260f)); }
    int left() { return ((int) Math.floor(width / ui) - 400) / 2; }
    int top() { return ((int) Math.floor(height / ui) - 260) / 2; }

    @Override
    protected void init() { updateScale(); rebuild(); }

    private void rebuild() {
        w.clear();
        int x = left(), y = top();
        JsonObject s = st.status;
        if (s == null) return;
        if (tab == 0) {
            int pts = s.get("statPoints").getAsInt();
            JsonArray stats = s.getAsJsonArray("stats");
            for (int i = 0; i < stats.size(); i++) {
                JsonObject o = stats.get(i).getAsJsonObject();
                String id = o.get("id").getAsString();
                String name = o.get("name").getAsString();
                if (pts > 0) {
                    w.add(new UiKit.Button(x + 372, y + 46 + i * 15, 16, 13, "+", () -> invest(id, name)));
                }
            }
        } else if (tab == 1) {
            JsonArray skills = s.getAsJsonArray("skills");
            for (int i = 0; i < skills.size(); i++) {
                JsonObject o = skills.get(i).getAsJsonObject();
                String id = o.get("id").getAsString();
                int lv = o.get("level").getAsInt();
                boolean locked = o.get("locked").getAsBoolean();
                int cx = x + 12 + i * 95;
                if (lv < 5 && !locked) {
                    String lbl = (lv == 0 ? "배우기" : "올리기") + " (포인트 " + o.get("pointCost").getAsInt() + ")";
                    UiKit.Button b = w.add(new UiKit.Button(cx + 4, y + 146, 82, 15, lbl, () -> ClientNet.command("ui learn " + id)));
                    b.enabled = s.get("skillPoints").getAsInt() >= o.get("pointCost").getAsInt();
                }
                if (id.equals("CHOGOSOK_SLASH") && lv > 0) {
                    boolean unlocked = s.get("curveUnlocked").getAsBoolean();
                    int form = s.get("chogosokForm").getAsInt();
                    String[] fn = {"직선", "좌곡선", "우곡선"};
                    for (int f = 0; f < 3; f++) {
                        final int ff = f;
                        UiKit.Button b = w.add(new UiKit.Button(cx + 4 + f * 28, y + 128, 26, 14, fn[f], () -> ClientNet.command("ui form " + ff)));
                        b.enabled = f == 0 || unlocked;
                        b.toggle = false;
                        if (form == f) b.label = "[" + fn[f] + "]";
                    }
                }
            }
        }
    }

    private void invest(String id, String name) {
        JsonObject s = st.status;
        if (s != null && !s.get("investNoAsk").getAsBoolean()) {
            pendingInvest = id;
            client.setScreen(new ConfirmScreen("invest:" + id, name + "에 1포인트를 투자합니다. 되돌릴 수 없습니다(훈련장 메뉴에서만 되돌리기).", this));
            return;
        }
        ClientNet.command("ui invest " + id);
    }

    @Override
    public void tick() {
        super.tick();
        rebuild();
    }

    @Override
    public void render(DrawContext c, int rmx, int rmy, float delta) {
        updateScale();
        c.getMatrices().pushMatrix();
        c.getMatrices().scale(ui, ui);
        renderScaled(c, (int) (rmx / ui), (int) (rmy / ui), delta);
        c.getMatrices().popMatrix();
    }

    private void renderScaled(DrawContext c, int mx, int my, float delta) {
        int x = left(), y = top();
        UiKit.panel(c, false, x, y, 400, 260);
        // 탭
        for (int i = 0; i < 4; i++) {
            int tx = x + 16 + i * 74, ty = y + 8;
            boolean hover = mx >= tx && mx < tx + 70 && my >= ty && my < ty + 16;
            UiKit.stretch(c, i == tab ? UiKit.TAB_S : hover ? UiKit.TAB_H : UiKit.TAB_N, 285, 70, tx, ty, 70, 16, -1);
            c.drawCenteredTextWithShadow(textRenderer, (i + 1) + " " + TABS[i], tx + 35, ty + 4, i == tab ? 0xFFF5C451 : 0xFFF4EFE4);
        }
        JsonObject s = st.status;
        if (s == null) {
            c.drawCenteredTextWithShadow(textRenderer, "정보를 받아오는 중…", x + 200, y + 120, 0xFFF4EFE4);
        } else {
            switch (tab) {
                case 0 -> stats(c, s, x, y, mx, my);
                case 1 -> skills(c, s, x, y, mx, my);
                case 2 -> prof(c, s, x, y);
                default -> body(c, s, x, y);
            }
        }
        w.render(c, textRenderer, mx, my, mouseDown);
        if (dragSkill != null) {
            UiKit.stretch(c, Hud.skillIcon(dragSkill), 64, 64, mx - 8, my - 8, 16, 16, 0xC0FFFFFF);
        }
    }

    private void stats(DrawContext c, JsonObject s, int x, int y, int mx, int my) {
        // 왼쪽: 3D 미리보기(끌어서 회전) · 이름 · 직업 · 레벨 · 경험치
        if (client.player != null) {
            InventoryScreen.drawEntity(c, x + 16, y + 30, x + 140, y + 170, 55, 0.0625f, x + 78 + (spin - 200), y + 70, client.player);
        }
        c.drawCenteredTextWithShadow(textRenderer, s.get("name").getAsString(), x + 78, y + 176, 0xFFF4EFE4);
        c.drawCenteredTextWithShadow(textRenderer, s.get("job").getAsString() + "  ·  Lv " + s.get("level").getAsInt(), x + 78, y + 188, 0xFFC9A45C);
        double xp = s.get("xp").getAsDouble(), next = Math.max(1, s.get("xpNext").getAsDouble());
        UiKit.stretch(c, XP_FILL, 265, 17, x + 18, y + 202, 120 * Math.min(1, xp / next), 4, -1);
        c.drawCenteredTextWithShadow(textRenderer, String.format(Locale.ROOT, "경험치 %d / %d", (int) xp, (int) next), x + 78, y + 210, 0xFFB0B0B0);
        // 오른쪽 위: 기본 스탯 6줄
        c.drawTextWithShadow(textRenderer, "기본 스탯", x + 160, y + 32, 0xFFC9A45C);
        c.drawTextWithShadow(textRenderer, "남은 포인트 " + s.get("statPoints").getAsInt(), x + 300, y + 32, 0xFFF5C451);
        JsonArray stats = s.getAsJsonArray("stats");
        String tooltip = null;
        for (int i = 0; i < stats.size(); i++) {
            JsonObject o = stats.get(i).getAsJsonObject();
            int ry = y + 48 + i * 15;
            c.drawTextWithShadow(textRenderer, o.get("name").getAsString(), x + 160, ry, 0xFFF4EFE4);
            c.drawTextWithShadow(textRenderer, String.valueOf(o.get("base").getAsInt()), x + 210, ry, 0xFFF4EFE4);
            int bonus = o.get("bonus").getAsInt();
            if (bonus != 0) c.drawTextWithShadow(textRenderer, "+" + bonus + " (" + o.get("source").getAsString() + ")", x + 232, ry, 0xFF7CE07C);
            c.drawTextWithShadow(textRenderer, fmt(o.get("final").getAsDouble()), x + 340, ry, 0xFFFFFFFF);
            if (mx >= x + 158 && mx < x + 370 && my >= ry - 2 && my < ry + 11) tooltip = o.get("tooltip").getAsString();
        }
        // 오른쪽 아래: 파생 수치
        JsonObject d = s.getAsJsonObject("derived");
        String[][] rows = {
                {"통제력", fmt(d.get("control").getAsDouble())},
                {"최대 체력", fmt(d.get("maxHp").getAsDouble())},
                {"최대 방어도", fmt(d.get("maxDef").getAsDouble())},
                {"최대 스태미나", fmt(d.get("maxStamina").getAsDouble())},
                {"속도·힘 기어 상한", d.get("speedCap").getAsInt() + "단 · " + d.get("powerCap").getAsInt() + "단"},
                {"궤도 휘기 최대", fmt(d.get("curveMax").getAsDouble()) + "°"},
                {"예고가 보이는 시점", d.get("reveal").getAsString()},
                {"자동 회피", d.get("autoDodge").getAsString()},
                {"통찰 단계", d.get("insightTier").getAsInt() + " — " + insightDesc(d.get("insightTier").getAsInt())}};
        for (int i = 0; i < rows.length; i++) {
            int ry = y + 144 + i * 12;
            c.drawTextWithShadow(textRenderer, rows[i][0], x + 160, ry, 0xFFC9A45C);
            c.drawTextWithShadow(textRenderer, rows[i][1], x + 262, ry, 0xFFF4EFE4);
        }
        if (tooltip != null) c.drawTooltip(Text.literal(tooltip), mx, my);
    }

    static String insightDesc(int tier) {
        return switch (tier) {
            case 0 -> "예고 한 색";
            case 1 -> "패링 가능/불가 테두리";
            case 2 -> "급소 표식";
            case 3 -> "필요 힘 기어 숫자";
            default -> "숨은 균열";
        };
    }

    private void skills(DrawContext c, JsonObject s, int x, int y, int mx, int my) {
        c.drawTextWithShadow(textRenderer, "남은 스킬 포인트 " + s.get("skillPoints").getAsInt(), x + 290, y + 30, 0xFFF5C451);
        JsonArray skills = s.getAsJsonArray("skills");
        for (int i = 0; i < skills.size(); i++) {
            JsonObject o = skills.get(i).getAsJsonObject();
            int cx = x + 12 + i * 95, cy = y + 42;
            boolean locked = o.get("locked").getAsBoolean();
            UiKit.nine(c, UiKit.BTN_N, 324, 77, 20, cx, cy, 90, 124, locked ? 0xFF707070 : 0xFFFFFFFF);
            UiKit.stretch(c, Hud.skillIcon(o.get("id").getAsString()), 64, 64, cx + 4, cy + 4, 18, 18, locked ? 0xFF606060 : -1);
            c.drawTextWithShadow(textRenderer, o.get("name").getAsString(), cx + 25, cy + 5, 0xFFF4EFE4);
            c.drawTextWithShadow(textRenderer, "레벨 " + o.get("level").getAsInt() + "/5", cx + 25, cy + 15, 0xFFC9A45C);
            c.drawTextWithShadow(textRenderer, o.get("state").getAsString(), cx + 5, cy + 26, locked ? 0xFFFF8A80 : 0xFF7CE07C);
            small(c, "현재: " + o.get("current").getAsString(), cx + 5, cy + 38, 80);
            small(c, "다음: " + o.get("next").getAsString(), cx + 5, cy + 60, 80);
            small(c, o.get("cost").getAsString(), cx + 5, cy + 74, 80);
            if (o.get("id").getAsString().equals("CHOGOSOK_SLASH") && !s.get("curveUnlocked").getAsBoolean() && o.get("level").getAsInt() > 0) {
                small(c, String.format(Locale.ROOT, "곡선: 통제력 16 필요, 현재 %s", fmt(s.getAsJsonObject("derived").get("control").getAsDouble())), cx + 5, cy + 116, 84);
            }
        }
        // 슬롯: 공격 10칸(1 2 3 5 6 Q E G V B) + 보조 4칸
        JsonArray slots = s.getAsJsonArray("slots");
        c.drawTextWithShadow(textRenderer, "공격 스킬", x + 12, y + 172, 0xFFC9A45C);
        c.drawTextWithShadow(textRenderer, "보조", x + 300, y + 172, 0xFFC9A45C);
        for (int i = 0; i < 14; i++) {
            int[] r = slotRect(i);
            boolean hover = mx >= r[0] && mx < r[0] + 22 && my >= r[1] && my < r[1] + 22;
            UiKit.stretch(c, Identifier.of("isekaicombat", "textures/gui/hud/ui_11_cooldown_frame.png"), 72, 73, r[0], r[1], 22, 22, hover ? 0xFFFFE8A0 : -1);
            String id = i < slots.size() ? slots.get(i).getAsString() : "";
            if (!id.isEmpty()) UiKit.stretch(c, Hud.skillIcon(id), 64, 64, r[0] + 3, r[1] + 3, 16, 16, -1);
            String key = i < 10 ? Keys.label(Keys.skill[i]) : (Keys.skill[i].isUnbound() ? "-" : Keys.label(Keys.skill[i]));
            c.drawCenteredTextWithShadow(textRenderer, key, r[0] + 11, r[1] + 24, 0xFFF4EFE4);
        }
        small(c, "카드를 슬롯으로 끌어다 놓아 배치 · 슬롯 우클릭으로 비우기", x + 12, y + 246, 380);
    }

    private int[] slotRect(int i) {
        int x = left(), y = top();
        if (i < 10) return new int[]{x + 12 + i * 27, y + 184};
        return new int[]{x + 300 + (i - 10) % 2 * 27, y + 184 + (i - 10) / 2 * 34};
    }

    private void prof(DrawContext c, JsonObject s, int x, int y) {
        JsonArray arr = s.getAsJsonArray("proficiency");
        for (int i = 0; i < arr.size(); i++) {
            JsonObject o = arr.get(i).getAsJsonObject();
            int ry = y + 40 + i * 52;
            c.drawTextWithShadow(textRenderer, o.get("name").getAsString(), x + 20, ry, 0xFFF4EFE4);
            c.drawTextWithShadow(textRenderer, o.get("stageName").getAsString() + " (" + o.get("stage").getAsInt() + "단계)", x + 120, ry, 0xFFC9A45C);
            double score = o.get("score").getAsDouble(), prev = o.get("prev").getAsDouble(), next = o.get("next").getAsDouble();
            double f = next < 0 ? 1 : (score - prev) / Math.max(1, next - prev);
            UiKit.stretch(c, PROF_FILL, 281, 21, x + 20, ry + 13, 240 * Math.max(0, Math.min(1, f)), 5, -1);
            c.drawTextWithShadow(textRenderer, o.get("effect").getAsString(), x + 20, ry + 22, 0xFFB0B0B0);
            String rem = next < 0 ? "최고 단계" : String.format(Locale.ROOT, "다음 단계까지 %.2f점 (현재 %.2f)", next - score, score);
            c.drawTextWithShadow(textRenderer, rem, x + 200, ry + 22, 0xFFB0B0B0);
        }
    }

    private void body(DrawContext c, JsonObject s, int x, int y) {
        JsonObject o = s.getAsJsonObject("conditions");
        String[] names = {"포만감", "수분", "피로"};
        double[] vals = {o.get("food").getAsDouble() / 20.0, o.get("thirst").getAsDouble() / 100.0, o.get("fatigue").getAsDouble() / 100.0};
        String[] txt = {o.get("food").getAsInt() + " / 20", (int) o.get("thirst").getAsDouble() + " / 100", (int) o.get("fatigue").getAsDouble() + " / 100"};
        for (int i = 0; i < 3; i++) {
            int ry = y + 44 + i * 30;
            c.drawTextWithShadow(textRenderer, names[i], x + 20, ry, 0xFFF4EFE4);
            UiKit.stretch(c, i == 2 ? Identifier.of("isekaicombat", "textures/gui/hud/ui_05_stagger_fill.png") : XP_FILL, 265, 17, x + 80, ry + 1, 200 * Math.max(0, Math.min(1, vals[i])), 6, -1);
            c.drawTextWithShadow(textRenderer, txt[i], x + 290, ry, 0xFFB0B0B0);
        }
        if (o.get("locked").getAsBoolean()) c.drawTextWithShadow(textRenderer, "훈련장 메뉴에서 고정됨", x + 20, y + 136, 0xFFC9A45C);
        JsonArray pen = o.getAsJsonArray("penalties");
        c.drawTextWithShadow(textRenderer, "지금 걸린 불이익", x + 20, y + 152, 0xFFC9A45C);
        if (pen.isEmpty()) c.drawTextWithShadow(textRenderer, "없음", x + 20, y + 166, 0xFF7CE07C);
        int i = 0;
        for (JsonElement e : pen) c.drawTextWithShadow(textRenderer, e.getAsString(), x + 20, y + 166 + (i++) * 12, 0xFFFF8A80);
    }

    private void small(DrawContext c, String s, int x, int y, int maxW) {
        var m = c.getMatrices();
        m.pushMatrix();
        m.translate(x, y);
        m.scale(0.75f, 0.75f);
        c.drawWrappedText(textRenderer, Text.literal(s), 0, 0, (int) (maxW / 0.75f), 0xFFE0E0E0, true);
        m.popMatrix();
    }

    static String fmt(double v) {
        return Math.abs(v - Math.round(v)) < 1e-6 ? String.valueOf((long) Math.round(v)) : String.format(Locale.ROOT, "%.1f", v);
    }

    @Override
    public boolean mouseClicked(double rmx, double rmy, int button) {
        double mx = rmx / ui, my = rmy / ui;
        mouseDown = true;
        int x = left(), y = top();
        for (int i = 0; i < 4; i++) {
            int tx = x + 16 + i * 74, ty = y + 8;
            if (mx >= tx && mx < tx + 70 && my >= ty && my < ty + 16) { tab = i; UiKit.tabSound(); rebuild(); return true; }
        }
        if (w.click(mx, my)) return true;
        if (tab == 1 && st.status != null) {
            if (button == 1) {
                for (int i = 0; i < 14; i++) {
                    int[] r = slotRect(i);
                    if (mx >= r[0] && mx < r[0] + 22 && my >= r[1] && my < r[1] + 22) { ClientNet.command("ui slot " + i + " none"); return true; }
                }
            }
            JsonArray skills = st.status.getAsJsonArray("skills");
            for (int i = 0; i < skills.size(); i++) {
                int cx = x + 12 + i * 95, cy = y + 42;
                if (mx >= cx && mx < cx + 90 && my >= cy && my < cy + 100) {
                    JsonObject o = skills.get(i).getAsJsonObject();
                    if (o.get("level").getAsInt() > 0 && !o.get("passive").getAsBoolean()) dragSkill = o.get("id").getAsString();
                    return true;
                }
            }
            for (int i = 0; i < 14; i++) {
                int[] r = slotRect(i);
                JsonArray slots = st.status.getAsJsonArray("slots");
                if (mx >= r[0] && mx < r[0] + 22 && my >= r[1] && my < r[1] + 22 && !slots.get(i).getAsString().isEmpty()) {
                    dragSkill = slots.get(i).getAsString();
                    return true;
                }
            }
        }
        if (tab == 0 && mx >= x + 16 && mx < x + 140 && my >= y + 30 && my < y + 170) return true;
        return super.mouseClicked(rmx, rmy, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (tab == 0) spin += (float) dx;
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double rmx, double rmy, int button) {
        double mx = rmx / ui, my = rmy / ui;
        mouseDown = false;
        if (dragSkill != null) {
            for (int i = 0; i < 14; i++) {
                int[] r = slotRect(i);
                if (mx >= r[0] && mx < r[0] + 22 && my >= r[1] && my < r[1] + 22) {
                    ClientNet.command("ui slot " + i + " " + dragSkill);
                    UiKit.click();
                }
            }
            dragSkill = null;
        }
        return super.mouseReleased(rmx, rmy, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_4) { tab = key - GLFW.GLFW_KEY_1; UiKit.tabSound(); rebuild(); return true; }
        if (Keys.status.matchesKey(key, scan)) { close(); return true; }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    public void renderBackground(DrawContext c, int mx, int my, float delta) {
        c.fill(0, 0, width, height, 0x80000000);
    }

    public void confirmed(String kind, boolean noAsk) {
        if (kind.startsWith("invest:")) {
            if (noAsk) ClientNet.command("ui noask");
            ClientNet.command("ui invest " + kind.substring(7));
        }
    }
}
