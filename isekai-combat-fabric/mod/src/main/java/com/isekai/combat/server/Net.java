package com.isekai.combat.server;

import com.isekai.combat.server.platform.GamePlayer;
import com.isekai.combat.server.platform.GameServer;
import com.isekai.combat.server.platform.GameWorld;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.protocol.Proto;

/** S2C 전송 도우미 */
public final class Net {
    private static GameServer server;

    private Net() {}

    public static void init(GameServer s) { server = s; }

    public static void send(GamePlayer p, Proto.Writer w) {
        if (p != null && p.online()) p.send(w.bytes());
    }

    /** 같은 월드 64블록 안 모든 플레이어에게 */
    public static void near(GameWorld world, Vec3 pos, Proto.Writer w) {
        if (world == null) return;
        byte[] b = w.bytes();
        for (GamePlayer p : world.players()) {
            if (p.feet().distanceTo(pos) < 64) p.send(b);
        }
    }

    public static void all(Proto.Writer w) {
        if (server == null) return;
        byte[] b = w.bytes();
        for (GamePlayer p : server.online()) p.send(b);
    }

    public static void toast(GamePlayer p, String text, int kind) {
        send(p, new Proto.Writer(Proto.S2C_TOAST).s(text).b(kind));
    }

    public static void fx(GameWorld w, int kind, Vec3 pos, Vec3 dir, double strength) {
        near(w, pos, new Proto.Writer(Proto.S2C_FX).b(kind).v(pos).v(dir).f(strength));
    }

    /** 07번 9장 효과음(사용자 제공 24개, 이벤트 이름 = 파일 이름). 이제 정식 등록된 소리(isekaicombat:이름) */
    public static void sound(GameWorld w, Vec3 pos, String name, float vol, float pitch) {
        if (w != null) w.playSound(pos, "isekaicombat:" + name, vol, pitch);
    }

    /** 바닐라 소리. name 은 소리 이름(예: entity.generic.drink) */
    public static void vanillaSound(GameWorld w, Vec3 pos, String name, float vol, float pitch) {
        if (w != null) w.playSound(pos, "minecraft:" + name, vol, pitch);
    }
}
