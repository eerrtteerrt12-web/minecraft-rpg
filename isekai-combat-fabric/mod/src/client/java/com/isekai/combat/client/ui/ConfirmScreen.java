package com.isekai.combat.client.ui;

import com.isekai.combat.client.net.ClientNet;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/** 확인 창: 전직서(04번 9장), 스탯 투자 첫 확인(05번 3.1, "다시 묻지 않기") */
public final class ConfirmScreen extends Screen {
    private final String kind, message;
    private final Screen parent;
    private final UiKit.Widgets w = new UiKit.Widgets();
    private boolean noAsk;

    public ConfirmScreen(String kind, String message) { this(kind, message, null); }

    public ConfirmScreen(String kind, String message, Screen parent) {
        super(Text.literal("확인"));
        this.kind = kind;
        this.message = message;
        this.parent = parent;
    }

    @Override
    protected void init() {
        int x = (width - 240) / 2, y = (height - 110) / 2;
        w.clear();
        w.add(new UiKit.Button(x + 30, y + 78, 80, 18, "확인", this::yes));
        w.add(new UiKit.Button(x + 130, y + 78, 80, 18, "취소", this::no));
        if (kind.startsWith("invest:")) {
            UiKit.Button b = w.add(new UiKit.Button(x + 40, y + 56, 160, 16, "다시 묻지 않기", () -> {}));
            b.toggle = true;
        }
    }

    private void yes() {
        if (kind.equals("class_change")) ClientNet.command("ui confirm class_change");
        if (parent instanceof StatusScreen s) s.confirmed(kind, noAsk);
        client.setScreen(parent);
    }

    private void no() { client.setScreen(parent); }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (UiKit.Button b : w.buttons) {
            if (b.toggle && b.hit(mx, my)) { noAsk = !noAsk; b.on = noAsk; UiKit.click(); return true; }
        }
        if (w.click(mx, my)) return true;
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        int x = (width - 240) / 2, y = (height - 110) / 2;
        UiKit.panel(c, false, x, y, 240, 110);
        c.drawWrappedText(textRenderer, Text.literal(message), x + 16, y + 16, 208, 0xFFF4EFE4, true);
        w.render(c, textRenderer, mx, my, false);
    }

    @Override
    public void renderBackground(DrawContext c, int mx, int my, float delta) { c.fill(0, 0, width, height, 0x90000000); }

    @Override
    public boolean shouldPause() { return false; }
}
