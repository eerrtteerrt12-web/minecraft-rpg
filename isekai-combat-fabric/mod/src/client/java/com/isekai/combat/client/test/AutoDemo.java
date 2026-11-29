package com.isekai.combat.client.test;

import com.isekai.combat.client.IsekaiCombatClientMod;
import com.isekai.combat.client.input.CameraCtl;
import com.isekai.combat.client.net.ClientNet;
import com.isekai.combat.client.net.ClientState;
import com.isekai.combat.client.ui.TrainingScreen;
import com.isekai.combat.shared.protocol.Proto;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.entity.Entity;
import net.minecraft.network.message.ChatVisibility;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 개발용 자동 시연(-Disekaicombat.autodemo=true 일 때만). 피드백 3 확인용 장면:
 * 전신 걷기/달리기(옆·앞), 콤보 3종(옆), 겹친 검기·히트스톱, 칼날 가운데 판정(디버그), 락온, 골렘 상대 막기 타이밍 패링,
 * 바닐라 핫바·알림 없음, 훈련장 조작 탭(GUI 배율 3·4), 골렘 처치. 결과 기록 = run-demo/autodemo_report.txt
 */
public final class AutoDemo {

    private record Step(int delay, Consumer<MinecraftClient> run) {}

    private static final List<Step> steps = new ArrayList<>();
    private static int idx, timer = 200;
    private static ClientState st;
    private static int attackEvery;
    private static boolean faceGolem, faceDummy, walkToGolem, parryMode;
    private static final List<String> report = new ArrayList<>();
    private static final Set<String> handledTelegraphs = new HashSet<>();
    private static int blockRelease;
    private static int parryAttempts, parrySuccess;
    private static String lastParryText = "";
    private static int lastParryTicks;
    private static long killWaitStart = -1;
    private static boolean camSide;
    private static float camOffset;

    private AutoDemo() {}

    public static void registerIfEnabled(ClientState state) {
        if (!Boolean.getBoolean("isekaicombat.autodemo")) return;
        st = state;
        build();
        ClientTickEvents.END_CLIENT_TICK.register(AutoDemo::tick);
        IsekaiCombatClientMod.LOG.info("자동 시연 켜짐: 단계 {}개", steps.size());
    }

    private static void cmd(String c) { ClientNet.command(c); }
    private static void in(int k) { ClientNet.input(k); }

    private static void shot(MinecraftClient mc, String name) {
        ScreenshotRecorder.saveScreenshot(mc.runDirectory, name + ".png", mc.getFramebuffer(), 1, t -> {});
        IsekaiCombatClientMod.LOG.info("자동 시연 스크린샷: {}", name);
        log("스크린샷 " + name);
    }

    private static void log(String s) {
        report.add(String.format("[%d] %s", st == null ? 0 : st.clientTick, s));
        IsekaiCombatClientMod.LOG.info("자동 시연: {}", s);
    }

    private static void add(int wait, Consumer<MinecraftClient> r) { steps.add(new Step(wait, r)); }

    private static void press(KeyBinding kb, boolean down) { kb.setPressed(down); }

    private static void releaseAll(MinecraftClient mc) {
        press(mc.options.forwardKey, false); press(mc.options.backKey, false); press(mc.options.leftKey, false);
        press(mc.options.rightKey, false); press(mc.options.sprintKey, false); press(mc.options.useKey, false);
    }

    /** 카메라를 플레이어 몸 기준 yaw 오프셋으로(옆 = −90, 앞 = 180) */
    private static void cam(MinecraftClient mc, float offset, boolean follow) {
        camOffset = offset;
        camSide = follow;
        CameraCtl.camYaw = mc.player.getYaw() + offset;
        CameraCtl.camPitch = 12;
    }

    private static void build() {
        add(1, mc -> {
            mc.options.getChatVisibility().setValue(ChatVisibility.HIDDEN);
            mc.options.hudHidden = false;
            cmd("arena build");
        });
        add(20, mc -> { cmd("tp"); cmd("clear"); cmd("boss remove"); cmd("class swordsman"); cmd("level 10"); cmd("stat all 20"); cmd("lockcond on"); cmd("fill"); cmd("god on"); cmd("kit"); cmd("debug all off"); });
        add(30, mc -> { mc.player.getInventory().setSelectedSlot(0); mc.player.setYaw(0); mc.player.setPitch(5); });
        // 1) 전투 모드: HUD(바닐라 핫바 없음·알림 없음·몹 없음), 카메라 4.3
        add(20, mc -> in(Proto.IN_TOGGLE_COMBAT));
        add(40, mc -> { log("바닐라 핫바 숨김=" + com.isekai.combat.client.hud.Hud.active() + ", 분리 카메라=" + CameraCtl.active()); shot(mc, "01_HUD_핫바없음_카메라4_3"); });
        // 2) 전신 걷기·달리기: 카메라를 고정하고 오른쪽(D)으로 움직이면 몸이 이동 방향으로 돌아 옆모습이 보임
        add(5, mc -> { CameraCtl.camYaw = mc.player.getYaw(); CameraCtl.camPitch = 10; press(mc.options.rightKey, true); });
        add(14, mc -> shot(mc, "02_걷기_옆_전신"));
        add(4, mc -> shot(mc, "03_걷기_옆_전신_2"));
        add(2, mc -> press(mc.options.sprintKey, true));
        add(14, mc -> shot(mc, "04_달리기_옆_상체숙임"));
        add(4, mc -> shot(mc, "05_달리기_옆_2"));
        add(2, mc -> { press(mc.options.sprintKey, false); press(mc.options.rightKey, false); press(mc.options.leftKey, true); });
        add(16, mc -> { press(mc.options.leftKey, false); press(mc.options.backKey, true); });
        add(10, mc -> shot(mc, "06_걷기_앞모습"));
        add(4, mc -> { releaseAll(mc); });
        // 3) 허수아비 + 디버그(판정 칼날·접촉 구역) + 콤보 3종 옆모습
        add(20, mc -> { cmd("tp"); });
        add(10, mc -> { mc.player.setYaw(0); cmd("dummy still Tester 1.7"); cmd("debug blade on"); cmd("debug contact on"); });
        add(20, mc -> { faceDummy = true; cam(mc, -90, true); });
        add(10, mc -> in(Proto.IN_ATTACK));
        add(4, mc -> shot(mc, "07_1타_내려베기_준비_옆"));
        add(3, mc -> shot(mc, "08_1타_내려베기_유효_옆_검기"));
        add(4, mc -> { in(Proto.IN_ATTACK); });
        add(4, mc -> shot(mc, "09_1타_마무리"));
        add(5, mc -> shot(mc, "10_2타_올려베기_준비_옆"));
        add(3, mc -> shot(mc, "11_2타_올려베기_유효_옆_검기"));
        add(4, mc -> in(Proto.IN_ATTACK));
        add(9, mc -> shot(mc, "12_3타_가로베기_감기_옆"));
        add(3, mc -> shot(mc, "13_3타_가로베기_유효_히트스톱"));
        add(30, mc -> { cam(mc, 160, true); in(Proto.IN_ATTACK); });
        add(7, mc -> shot(mc, "14_1타_앞모습"));
        add(6, mc -> in(Proto.IN_ATTACK));
        add(8, mc -> shot(mc, "15_2타_앞모습"));
        add(6, mc -> in(Proto.IN_ATTACK));
        add(11, mc -> shot(mc, "16_3타_앞모습"));
        add(30, mc -> { cam(mc, -90, true); in(Proto.IN_THRUST); });
        add(6, mc -> shot(mc, "17_찌르기_런지_옆"));
        // 4) 칼날 가운데 판정: 허수아비를 아주 가까이(0.9블록) 두면 칼끝이 아니라 칼날 가운데·밑동이 닿음
        add(25, mc -> { cmd("clear"); cmd("dummy still Tester 0.9"); cam(mc, -60, true); });
        add(20, mc -> in(Proto.IN_ATTACK));
        add(8, mc -> shot(mc, "18_가까운허수아비_칼날가운데_접촉"));
        add(25, mc -> { camSide = false; cmd("clear"); cmd("debug blade off"); cmd("debug contact off"); faceDummy = false; });
        // 5) 훈련장 메뉴 조작 탭 GUI 배율 3·4
        add(10, mc -> { in(Proto.IN_TOGGLE_COMBAT); });
        add(20, mc -> { mc.options.getGuiScale().setValue(3); mc.onResolutionChanged(); TrainingScreen.setTab(5); cmd("ui train"); mc.setScreen(new TrainingScreen(st)); });
        add(20, mc -> shot(mc, "19_조작탭_GUI배율3"));
        add(2, mc -> { mc.setScreen(null); mc.options.getGuiScale().setValue(4); mc.onResolutionChanged(); mc.setScreen(new TrainingScreen(st)); });
        add(20, mc -> shot(mc, "20_조작탭_GUI배율4"));
        add(2, mc -> { mc.setScreen(null); mc.options.getGuiScale().setValue(0); mc.onResolutionChanged(); TrainingScreen.setTab(0); });
        // 6) 골렘: 락온 카메라 + 막기 타이밍 패링 + 처치
        add(10, mc -> { cmd("tp"); cmd("insight on"); cmd("fill"); cmd("god on"); });
        add(20, mc -> { in(Proto.IN_TOGGLE_COMBAT); cmd("boss spawn 1"); cmd("boss speed 0.75"); });
        add(70, mc -> { faceGolem = true; CameraCtl.toggleLock(st); log("락온 대상=" + CameraCtl.lockTarget + " (골렘 " + st.boss.entityId + ")"); });
        add(10, mc -> shot(mc, "21_락온_카메라_골렘"));
        add(10, mc -> { walkToGolem = true; parryMode = true; });
        add(500, mc -> { log(String.format("패링 시도 %d / 성공 %d", parryAttempts, parrySuccess)); });
        add(1, mc -> { attackEvery = 12; parryMode = true; cmd("boss shell all break"); cmd("boss hp 45"); killWaitStart = st.clientTick; });
        add(900, mc -> { log("처치 대기 끝: 골렘 체력 " + st.boss.hp + " 상태 " + st.boss.state); shot(mc, "24_골렘_처치_또는_마지막"); });
        add(60, mc -> {
            attackEvery = 0; walkToGolem = false; parryMode = false; releaseAll(mc);
            log(String.format("최종: 패링 시도 %d / 성공 %d, 골렘 체력 %.1f", parryAttempts, parrySuccess, st.boss.hp));
            try {
                Files.writeString(new File(mc.runDirectory, "autodemo_report.txt").toPath(), String.join("\n", report), StandardCharsets.UTF_8);
                Files.writeString(new File(mc.runDirectory, "autodemo_done.txt").toPath(), "ok");
            } catch (Exception ignored) {}
            IsekaiCombatClientMod.LOG.info("자동 시연 끝");
        });
        add(40, mc -> mc.scheduleStop());
    }

    private static void tick(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null) return;
        if (faceGolem && st.boss.entityId >= 0 && !CameraCtl.locked()) face(mc, mc.world.getEntityById(st.boss.entityId), 1.6);
        if (faceDummy && !st.dummies.isEmpty()) face(mc, mc.world.getEntityById(st.dummies.keySet().iterator().next()), 1.2);
        if (camSide) { CameraCtl.camYaw = p.getYaw() + camOffset; CameraCtl.camPitch = 12; }
        if (walkToGolem && st.boss.entityId >= 0) {
            Entity g = mc.world.getEntityById(st.boss.entityId);
            if (g != null) {
                Vec3d d = g.getPos().subtract(p.getPos());
                p.setYaw((float) (MathHelper.atan2(d.z, d.x) * 57.2957795) - 90f);
                if (d.horizontalLength() > 3.1) {
                    Vec3d v = d.normalize().multiply(0.13);
                    p.setVelocity(v.x, p.getVelocity().y, v.z);
                }
            }
        }
        // 막기 타이밍 패링: 예고 띠의 유효 구간 시작 3틱 전에 막기를 눌렀다가 14틱 뒤 뗌
        if (blockRelease > 0 && --blockRelease == 0) press(mc.options.useKey, false);
        if (parryMode) {
            double now = st.serverTickNow(0);
            for (ClientState.Telegraph tg : st.telegraphs) {
                String key = tg.clip + "@" + tg.startT + "@" + tg.activeStart;
                if (!tg.parryable || handledTelegraphs.contains(key)) continue;
                double animT = (now - tg.startT) * tg.speed;
                if (animT >= tg.activeStart - 3 * tg.speed) {
                    handledTelegraphs.add(key);
                    press(mc.options.useKey, true);
                    blockRelease = 14;
                    parryAttempts++;
                    log("패링 시도: " + tg.clip + " 유효 시작까지 " + String.format("%.1f", (tg.activeStart - animT) / tg.speed) + "틱");
                }
            }
        }
        if (st.parryTextTicks > 0 && (!st.parryText.equals(lastParryText) || st.parryTextTicks > lastParryTicks)) {
            log("판정 문구: " + st.parryText);
            if (st.parryText.startsWith("패링")) {
                parrySuccess++;
                if (parrySuccess == 1) shot(mc, "22_패링_성공");
                if (parrySuccess == 3) shot(mc, "23_패링_성공_3회");
            }
        }
        lastParryText = st.parryTextTicks > 0 ? st.parryText : "";
        lastParryTicks = st.parryTextTicks;
        if (attackEvery > 0 && blockRelease == 0 && st.clientTick % attackEvery == 0) in(Proto.IN_ATTACK);
        if (killWaitStart >= 0 && (st.boss.entityId < 0 || st.boss.hp <= 0) && idx < steps.size() && steps.get(idx).delay() > 100) {
            log("골렘 처치 확인(체력 " + st.boss.hp + ")");
            shot(mc, "24_골렘_처치");
            killWaitStart = -1;
            timer = 1;
        }
        if (idx >= steps.size()) return;
        if (--timer > 0) return;
        Step s = steps.get(idx++);
        try { s.run().accept(mc); } catch (Exception e) { IsekaiCombatClientMod.LOG.warn("자동 시연 단계 오류", e); }
        timer = idx < steps.size() ? steps.get(idx).delay() : 0;
    }

    private static void face(MinecraftClient mc, Entity e, double h) {
        if (e == null) return;
        Vec3d to = e.getPos().add(0, h, 0).subtract(mc.player.getEyePos());
        float yaw = (float) (MathHelper.atan2(to.z, to.x) * 57.2957795) - 90f;
        float pitch = (float) -(MathHelper.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)) * 57.2957795);
        mc.player.setYaw(yaw);
        mc.player.setPitch(MathHelper.clamp(pitch, -30, 30));
    }
}
