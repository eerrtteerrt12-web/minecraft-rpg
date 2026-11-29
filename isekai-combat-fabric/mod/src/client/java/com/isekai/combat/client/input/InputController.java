package com.isekai.combat.client.input;

import com.isekai.combat.client.IsekaiCombatClientMod;
import com.isekai.combat.client.config.ClientConfig;
import com.isekai.combat.client.net.ClientNet;
import com.isekai.combat.client.net.ClientState;
import com.isekai.combat.client.ui.StatusScreen;
import com.isekai.combat.client.ui.TrainingScreen;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.shared.rules.CombatRules;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.option.Perspective;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 01번 입력 처리: 전투 모드 안에서만 키 의미가 바뀐다. 휘기 창(2~4틱) 동안 마우스는 카메라 대신 칼로.
 * 실제 판정·버퍼·콤보는 서버가 하고, 여기서는 입력을 보내고 화면 쪽 처리(카메라·이동·락온)만 한다.
 */
public final class InputController {

    public static final Identifier SWORD_MODEL = Identifier.of("isekaicombat", "apprentice_sword");
    public static final Identifier POTION_MODEL = Identifier.of("isekaicombat", "healing_potion");

    private static final Deque<int[]> pressed = new ArrayDeque<>(); // {type 0 키/1 마우스, code, scancode}
    private static ClientState st;

    // 휘기 창
    public static int curveWindowLeft, curveWindowTotal;
    public static double curveYaw, curvePitch;
    private static long curveClickAttackId;
    // 초고속 베기 형태 선택 / 전진 찌르기 겨눔
    private static double aimYaw, aimPitch;
    private static boolean aiming;
    private static int lastKeys = -1;
    private static boolean wasOnGround = true;
    private static Perspective savedPerspective;
    private static int prevStance;
    public static int quickIndex;
    private static double lastDashVx, lastDashVz;
    private static int moveTickIndex;
    private static final double[] DASH_PROFILE = {1.0, 1.4, 1.6, 1.6, 1.3, 0.9, 0.5, 0.2};

    private InputController() {}

    public static void register(ClientState state) {
        st = state;
        ClientTickEvents.END_CLIENT_TICK.register(InputController::tick);
    }

    /** KeyboardMixin / MouseMixin 이 실제 누름을 넣는다(20틱보다 짧은 누름도 놓치지 않음) */
    public static void onRawPress(int type, int code, int scancode) {
        synchronized (pressed) { pressed.add(new int[]{type, code, scancode}); }
    }

    public static boolean inCombat() { return st != null && st.self.stance != 0; }

    /** 마우스 이동을 칼 쪽으로 가져가는 중인가(카메라 고정) */
    public static boolean capturingMouse() {
        return curveWindowLeft > 0 || aiming;
    }

    /** MouseMixin: 이번 프레임 마우스 이동(카메라 각도 단위, 도) */
    public static void captureMouse(double yawDeg, double pitchDeg) {
        if (curveWindowLeft > 0) {
            curveYaw += yawDeg;
            curvePitch += -pitchDeg;
        }
        if (aiming) {
            aimYaw += yawDeg;
            aimPitch += -pitchDeg;
        }
    }

    public static void onScroll(double vertical) {
        if (!inCombat()) return;
        int d = (int) Math.signum(vertical) * (ClientConfig.get().invertWheel ? -1 : 1);
        if (d != 0) ClientNet.input(Proto.IN_GEAR, d, 0);
    }

    private static boolean matches(KeyBinding kb, int[] p) {
        return p[0] == 0 ? kb.matchesKey(p[1], p[2]) : kb.matchesMouse(p[1]);
    }

    private static void tick(MinecraftClient client) {
        st.tick();
        ClientPlayerEntity player = client.player;
        if (player == null) { synchronized (pressed) { pressed.clear(); } return; }
        boolean combat = inCombat();

        // 전투 모드 진입/해제: 어깨 너머 3인칭 자동 전환
        if (st.self.stance != prevStance) {
            if (prevStance == 0 && st.self.stance != 0) {
                savedPerspective = client.options.getPerspective();
                client.options.setPerspective(Perspective.THIRD_PERSON_BACK);
            } else if (st.self.stance == 0 && savedPerspective != null) {
                client.options.setPerspective(savedPerspective);
                savedPerspective = null;
            }
            prevStance = st.self.stance;
        }

        List<int[]> presses = new ArrayList<>();
        synchronized (pressed) { presses.addAll(pressed); pressed.clear(); }
        boolean screenOpen = client.currentScreen != null;
        if (!screenOpen) {
            for (int[] p : presses) handlePress(client, player, p, combat);
        }

        // 키 상태(앞/뒤/옆/막기/달리기) 변화 전송
        int keys = 0;
        if (!screenOpen) {
            if (client.options.forwardKey.isPressed()) keys |= Proto.KEY_FORWARD;
            if (client.options.backKey.isPressed()) keys |= Proto.KEY_BACK;
            if (client.options.leftKey.isPressed()) keys |= Proto.KEY_LEFT;
            if (client.options.rightKey.isPressed()) keys |= Proto.KEY_RIGHT;
            if (combat && client.options.useKey.isPressed()) keys |= Proto.KEY_BLOCK;
            if (player.isSprinting() || client.options.sprintKey.isPressed()) keys |= Proto.KEY_SPRINT;
            if (client.options.jumpKey.isPressed()) keys |= Proto.KEY_JUMP_HELD;
        }
        if (keys != lastKeys) {
            ClientNet.send(new Proto.Writer(Proto.C2S_KEYS).i(keys));
            lastKeys = keys;
        }

        // 점프·착지(대시→점프 / 점프→대시 연결)
        boolean onGround = player.isOnGround();
        if (wasOnGround && !onGround && player.getVelocity().y > 0.1) ClientNet.input(Proto.IN_JUMP);
        if (!wasOnGround && onGround) ClientNet.input(Proto.IN_LANDED);
        wasOnGround = onGround;

        // 휘기 창 진행 → 끝나면 서버로
        if (curveWindowLeft > 0 && --curveWindowLeft == 0) {
            double max = st.self.curveMax;
            double y = curveYaw * ClientConfig.get().curveSensitivity, pt = curvePitch * ClientConfig.get().curveSensitivity;
            double len = Math.hypot(y, pt);
            if (len > max) { y *= max / len; pt *= max / len; }
            long aid = st.self.attackId;
            if (aid != 0 && st.self.curveAllowed) ClientNet.send(new Proto.Writer(Proto.C2S_CURVE).i((int) aid).f(y).f(pt));
        }

        // 초고속 베기 형태 선택 / 전진 찌르기 겨눔
        ClientState.Anim my = st.actions.get(player.getId());
        boolean thrustAim = my != null && "forward_thrust".equals(my.clip) && my.t < 6;
        boolean wantAim = st.self.chogoSelecting || thrustAim;
        if (wantAim && !aiming) { aimYaw = 0; aimPitch = 0; }
        aiming = wantAim;
        if (aiming) {
            if (st.self.chogoSelecting) ClientNet.send(new Proto.Writer(Proto.C2S_AIM).f(aimYaw).f(0));
            else ClientNet.send(new Proto.Writer(Proto.C2S_AIM).f(aimYaw * ClientConfig.get().curveSensitivity).f(aimPitch * ClientConfig.get().curveSensitivity));
        }

        applyMove(player);
        applyLockOn(client, player);
        CameraCtl.tick(client, st);
        if (combat) player.bodyYaw = player.getYaw(); // 전투 모드: 몸통이 바라보는 방향(서버 판정 기준과 같게)
    }

    private static void handlePress(MinecraftClient client, ClientPlayerEntity player, int[] p, boolean combat) {
        if (matches(Keys.toggleCombat, p)) { ClientNet.input(Proto.IN_TOGGLE_COMBAT); return; }
        if (matches(Keys.status, p)) {
            if (combat) { player.sendMessage(net.minecraft.text.Text.literal("전투 중에는 볼 수 없습니다"), true); return; }
            ClientNet.command("ui status");
            client.setScreen(new StatusScreen(st));
            return;
        }
        if (matches(Keys.training, p)) {
            ClientNet.command("ui train");
            client.setScreen(new TrainingScreen(st));
            return;
        }
        if (matches(Keys.quickPrev, p)) { cycleQuick(player, -1); return; }
        if (matches(Keys.quickNext, p)) { cycleQuick(player, 1); return; }
        if (!combat) return;
        if (matches(Keys.lockOn, p)) { CameraCtl.toggleLock(st); return; }
        if (matches(Keys.quickUse, p)) {
            int slot = quickSlot(player);
            if (slot >= 0) ClientNet.input(Proto.IN_QUICK_USE, slot, 0);
            return;
        }
        if (p[0] == 1 && p[1] == 0) { // 좌클릭: 베기 (세로·가로 베기는 조준점 쪽으로 몸을 돌림, 대각·이동 뒤 공격은 그대로)
            sendAttack(Proto.IN_ATTACK, CameraCtl.faceForAttack(predictAimed(player)));
            if (st.self.stance == 1) {
                curveWindowTotal = CombatRules.curveWindowTicks(st.self.control);
                curveWindowLeft = curveWindowTotal;
                curveYaw = 0;
                curvePitch = 0;
            }
            return;
        }
        if (matches(Keys.thrust, p)) { sendAttack(Proto.IN_THRUST, CameraCtl.faceForAttack(true)); return; }
        if (matches(Keys.dash, p) || matches(Keys.roll, p)) {
            int dx = 0, dz = 0;
            if (client.options.forwardKey.isPressed()) dz += 1;
            if (client.options.backKey.isPressed()) dz -= 1;
            if (client.options.rightKey.isPressed()) dx += 1;
            if (client.options.leftKey.isPressed()) dx -= 1;
            ClientNet.input(matches(Keys.dash, p) ? Proto.IN_DASH : Proto.IN_ROLL, dx, dz);
            return;
        }
        if (matches(Keys.powerUp, p)) { ClientNet.input(Proto.IN_GEAR, 0, 1); return; }
        if (matches(Keys.powerDown, p)) { ClientNet.input(Proto.IN_GEAR, 0, -1); return; }
        for (int i = 0; i < Keys.skill.length; i++) {
            KeyBinding kb = Keys.skill[i];
            if (!kb.isUnbound() && matches(kb, p)) { ClientNet.input(Proto.IN_SKILL, i, 0); return; }
        }
    }

    /** 서버로 공격 입력 + (있으면) 몸 방향. a = 1,000,000 + yaw×100 */
    public static final int AIM_FLAG = 1_000_000;
    private static void sendAttack(int kind, float yaw) {
        if (Float.isNaN(yaw)) { ClientNet.input(kind); return; }
        ClientNet.input(kind, AIM_FLAG + Math.round(MathHelper.wrapDegrees(yaw) * 100f), 0);
    }

    /** 이번 좌클릭이 서버에서 어떤 공격이 될지 예상: 조준점을 따르는 공격(1타 내려베기·3타 가로베기)인가 */
    static boolean predictAimed(ClientPlayerEntity player) {
        ClientState.Anim my = st.actions.get(player.getId());
        if (my != null && my.kind == 3 && my.clip != null) {
            if (my.clip.equals("slash_1")) return false;   // 다음 = 2타 대각 올려베기(조준 무시)
            if (my.clip.equals("slash_2")) return true;    // 다음 = 3타 가로베기
            return true;
        }
        if (!player.isOnGround()) return false;            // 점프 내려베기
        if (my != null && (my.kind == 6 || my.kind == 7)) return false; // 대시·구르기 베기
        if (player.isSprinting()) return false;            // 달리기 베기
        return true;
    }

    /** 내 공격 동작 중인가(몸을 이동 방향으로 돌리지 않음) */
    public static boolean attackingNow() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || st == null) return false;
        ClientState.Anim my = st.actions.get(mc.player.getId());
        return my != null && my.kind == 3 && my.clip != null && !my.clip.isEmpty();
    }

    // ------------------------------------------------------------ 이동 지시
    private static void applyMove(ClientPlayerEntity player) {
        if (st.moveKind == Proto.MOVE_DASH_JUMP && st.moveTicks == 0 && st.moveVx != 0) {
            // 대시 → 점프: 수평 속도의 90% 이어받기
            Vec3d v = player.getVelocity();
            player.setVelocity(lastDashVx * 0.9 * 1.8, Math.max(v.y, 0.42), lastDashVz * 0.9 * 1.8);
            st.moveVx = 0;
            st.moveVz = 0;
            return;
        }
        if (st.moveDelay > 0) { st.moveDelay--; moveTickIndex = 0; return; }
        if (st.moveTicks <= 0) { moveTickIndex = 0; return; }
        double vx = st.moveVx, vz = st.moveVz;
        if (st.moveKind == Proto.MOVE_DASH) {
            int total = st.moveTicks + moveTickIndex;
            double w = DASH_PROFILE[Math.min(DASH_PROFILE.length - 1, moveTickIndex)] * (DASH_PROFILE.length / 8.5);
            vx *= w;
            vz *= w;
            lastDashVx = vx;
            lastDashVz = vz;
        }
        Vec3d v = player.getVelocity();
        // 지면 마찰(0.546)을 보정해 지정 거리만큼 움직이게
        double comp = player.isOnGround() ? 1.0 / 0.546 * 0.546 : 1.0;
        player.setVelocity(vx * comp, v.y, vz * comp);
        st.moveTicks--;
        moveTickIndex++;
    }

    private static void applyLockOn(MinecraftClient client, ClientPlayerEntity player) {
        if (st.lockOnTicks <= 0 || client.world == null) return;
        Entity e = client.world.getEntityById(st.lockOnEntity);
        if (e == null) { st.lockOnTicks = 0; return; }
        Vec3d to = e.getPos().add(0, e.getHeight() * 0.6, 0).subtract(player.getEyePos());
        float wantYaw = (float) (MathHelper.atan2(to.z, to.x) * 57.2957795) - 90f;
        float wantPitch = (float) -(MathHelper.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)) * 57.2957795);
        float k = 1f / st.lockOnTicks;
        player.setYaw(player.getYaw() + MathHelper.wrapDegrees(wantYaw - player.getYaw()) * k);
        player.setPitch(player.getPitch() + (wantPitch - player.getPitch()) * k);
        st.lockOnTicks--;
    }

    // ------------------------------------------------------------ 퀵 아이템 (01번: ←/→ 바꾸기, 4 사용)
    public static List<Integer> quickList(ClientPlayerEntity player) {
        List<Integer> out = new ArrayList<>();
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (!s.isEmpty() && POTION_MODEL.equals(s.get(DataComponentTypes.ITEM_MODEL))) out.add(i);
        }
        return out;
    }

    public static int quickSlot(ClientPlayerEntity player) {
        List<Integer> l = quickList(player);
        if (l.isEmpty()) return -1;
        quickIndex = Math.floorMod(quickIndex, l.size());
        return l.get(quickIndex);
    }

    private static void cycleQuick(ClientPlayerEntity player, int d) {
        List<Integer> l = quickList(player);
        if (l.isEmpty()) return;
        quickIndex = Math.floorMod(quickIndex + d, l.size());
    }

    public static boolean isSword(ItemStack s) {
        return !s.isEmpty() && SWORD_MODEL.equals(s.get(DataComponentTypes.ITEM_MODEL));
    }

    public static ClientState state() { return st; }

    public static boolean physicalDown(KeyBinding kb) {
        InputUtil.Key k = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.getBoundKeyOf(kb);
        long h = MinecraftClient.getInstance().getWindow().getHandle();
        if (k.getCategory() == InputUtil.Type.MOUSE) return org.lwjgl.glfw.GLFW.glfwGetMouseButton(h, k.getCode()) == 1;
        return k.getCode() >= 0 && InputUtil.isKeyPressed(h, k.getCode());
    }

    static { IsekaiCombatClientMod.touch(); }
}
