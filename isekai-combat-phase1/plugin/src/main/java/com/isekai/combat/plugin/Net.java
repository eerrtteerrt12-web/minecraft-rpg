package com.isekai.combat.plugin;

import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.protocol.Proto;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** S2C 전송 도우미 */
public final class Net {
    private static Plugin plugin;

    private Net() {}

    public static void init(Plugin p) { plugin = p; }

    public static void send(Player p, Proto.Writer w) {
        if (p != null && p.isOnline()) p.sendPluginMessage(plugin, Proto.CHANNEL_S2C, w.bytes());
    }

    /** 같은 월드 64블록 안 모든 플레이어에게 */
    public static void near(World world, Vec3 pos, Proto.Writer w) {
        byte[] b = w.bytes();
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation();
            if (l.distanceSquared(new Location(world, pos.x(), pos.y(), pos.z())) < 64 * 64) {
                p.sendPluginMessage(plugin, Proto.CHANNEL_S2C, b);
            }
        }
    }

    public static void all(Proto.Writer w) {
        byte[] b = w.bytes();
        for (Player p : Bukkit.getOnlinePlayers()) p.sendPluginMessage(plugin, Proto.CHANNEL_S2C, b);
    }

    public static void toast(Player p, String text, int kind) {
        send(p, new Proto.Writer(Proto.S2C_TOAST).s(text).b(kind));
    }

    public static void fx(World w, int kind, Vec3 pos, Vec3 dir, double strength) {
        near(w, pos, new Proto.Writer(Proto.S2C_FX).b(kind).v(pos).v(dir).f(strength));
    }

    /** 07번 9장 효과음(사용자 제공 24개, 이벤트 이름 = 파일 이름) */
    public static void sound(World w, Vec3 pos, String name, float vol, float pitch) {
        w.playSound(new Location(w, pos.x(), pos.y(), pos.z()), "isekaicombat:" + name, SoundCategory.PLAYERS, vol, pitch);
    }

    public static void vanillaSound(World w, Vec3 pos, Sound s, float vol, float pitch) {
        w.playSound(new Location(w, pos.x(), pos.y(), pos.z()), s, SoundCategory.PLAYERS, vol, pitch);
    }

    public static Vec3 vec(Location l) { return new Vec3(l.getX(), l.getY(), l.getZ()); }
}
