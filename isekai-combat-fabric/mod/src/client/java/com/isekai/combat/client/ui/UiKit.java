package com.isekai.combat.client.ui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/** 05번 화면 공통: 강철 패널(UI-20/30)·탭(UI-21)·버튼(UI-31)·슬라이더(UI-32)·토글(UI-33). 바닐라 회색 버튼을 쓰지 않는다 */
public final class UiKit {
    static Identifier t(String p) { return Identifier.of("isekaicombat", "textures/gui/screen/" + p + ".png"); }

    static final Identifier STATUS_PANEL = t("ui_20_status_panel"), TRAIN_PANEL = t("ui_30_training_panel");
    static final Identifier TAB_N = t("ui_21_tab_normal"), TAB_S = t("ui_21_tab_selected"), TAB_H = t("ui_21_tab_hover");
    static final Identifier BTN_N = t("ui_31_button_normal"), BTN_H = t("ui_31_button_hover"), BTN_P = t("ui_31_button_pressed"), BTN_D = t("ui_31_button_disabled");
    static final Identifier SLIDER = t("ui_32_slider_track"), KNOB = t("ui_32_slider_knob"), TOG_ON = t("ui_33_toggle_on"), TOG_OFF = t("ui_33_toggle_off");

    private UiKit() {}

    /** 원본 전체를 (x,y,w,h)에 늘려 그림 */
    public static void stretch(DrawContext c, Identifier id, int tw, int th, double x, double y, double w, double h, int argb) {
        var m = c.getMatrices();
        m.pushMatrix();
        m.translate((float) x, (float) y);
        m.scale((float) (w / tw), (float) (h / th));
        c.drawTexture(RenderPipelines.GUI_TEXTURED, id, 0, 0, 0, 0, tw, th, tw, th, tw, th, argb);
        m.popMatrix();
    }

    /** 9분할: 모서리 크기 corner(원본 px), 화면 모서리 = corner/4 GUI */
    public static void nine(DrawContext c, Identifier id, int tw, int th, int corner, double x, double y, double w, double h, int argb) {
        double cg = corner / 4.0;
        int[] us = {0, corner, tw - corner, tw};
        int[] vs = {0, corner, th - corner, th};
        double[] xs = {x, x + cg, x + w - cg, x + w};
        double[] ys = {y, y + cg, y + h - cg, y + h};
        var m = c.getMatrices();
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                int uw = us[i + 1] - us[i], vh = vs[j + 1] - vs[j];
                double dw = xs[i + 1] - xs[i], dh = ys[j + 1] - ys[j];
                if (uw <= 0 || vh <= 0 || dw <= 0 || dh <= 0) continue;
                m.pushMatrix();
                m.translate((float) xs[i], (float) ys[j]);
                m.scale((float) (dw / uw), (float) (dh / vh));
                c.drawTexture(RenderPipelines.GUI_TEXTURED, id, 0, 0, us[i], vs[j], uw, vh, uw, vh, tw, th, argb);
                m.popMatrix();
            }
        }
    }

    public static void panel(DrawContext c, boolean training, double x, double y, double w, double h) {
        nine(c, training ? TRAIN_PANEL : STATUS_PANEL, 1614, 974, 64, x, y, w, h, 0xF2FFFFFF);
    }

    public static void click() {
        MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.master(SoundEvent.of(Identifier.of("isekaicombat", "ui_click")), 1f));
    }

    public static void tabSound() {
        MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.master(SoundEvent.of(Identifier.of("isekaicombat", "ui_tab")), 1f));
    }

    /** 단순 위젯 묶음 */
    public static final class Button {
        public final int x, y, w, h;
        public String label;
        public final Runnable action;
        public boolean enabled = true;
        public boolean toggle, on;

        public Button(int x, int y, int w, int h, String label, Runnable action) {
            this.x = x; this.y = y; this.w = w; this.h = h; this.label = label; this.action = action;
        }

        public boolean hit(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }

        public void render(DrawContext c, TextRenderer tr, int mx, int my, boolean pressed) {
            Identifier tex = !enabled ? BTN_D : pressed && hit(mx, my) ? BTN_P : hit(mx, my) ? BTN_H : BTN_N;
            nine(c, tex, 324, 77, 20, x, y, w, h, -1);
            int col = !enabled ? 0xFF8A8A8A : 0xFFF4EFE4;
            String text = label;
            // 글자가 잘리지 않게: 넘치면 작게
            int tw = tr.getWidth(text);
            float avail = toggle ? w - 28 : w - 6;
            float sc = tw > avail ? avail / tw : 1f;
            var m = c.getMatrices();
            m.pushMatrix();
            // 피드백 3: 켜기/끄기 버튼은 글자를 스위치 왼쪽 공간 가운데에(겹침 방지)
            m.translate(toggle ? x + (w - 22) / 2f + 1 : x + w / 2f, y + h / 2f - 4 * sc);
            m.scale(sc, sc);
            c.drawTextWithShadow(tr, text, -tw / 2, 0, col);
            m.popMatrix();
            if (toggle) stretch(c, on ? TOG_ON : TOG_OFF, 100, 53, x + w - 22, y + (h - 10) / 2.0, 18, 9.5, -1);
        }
    }

    public static final class Widgets {
        public final List<Button> buttons = new ArrayList<>();
        public void clear() { buttons.clear(); }
        public Button add(Button b) { buttons.add(b); return b; }

        public boolean click(double mx, double my) {
            for (Button b : new ArrayList<>(buttons)) {
                if (b.enabled && b.hit(mx, my)) {
                    UiKit.click();
                    b.action.run();
                    return true;
                }
            }
            return false;
        }

        public void render(DrawContext c, TextRenderer tr, int mx, int my, boolean pressed) {
            for (Button b : buttons) b.render(c, tr, mx, my, pressed);
        }
    }
}
