package com.isekai.combat.plugin.golem;

import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.rules.Tuning;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * 06번 1장 경기장: 반지름 14블록 원형. 중심·월드는 config.yml(arena.*)에서 바꿀 수 있다.
 * 어깨 돌진 기절 시험용 기둥 4개(반지름 9)를 세운다.
 */
public final class Arena {
    private String worldName;
    private double cx, cy, cz;

    public Arena(FileConfiguration cfg) {
        reload(cfg);
    }

    public void reload(FileConfiguration cfg) {
        worldName = cfg.getString("arena.world", "world");
        cx = cfg.getDouble("arena.x", 0.5);
        cy = cfg.getDouble("arena.y", -60);
        cz = cfg.getDouble("arena.z", 0.5);
    }

    public World world() {
        World w = Bukkit.getWorld(worldName);
        return w != null ? w : Bukkit.getWorlds().get(0);
    }

    public Vec3 center() { return new Vec3(cx, cy, cz); }

    public double radius() { return Tuning.get().arenaRadius; }

    public boolean inside(Vec3 p, double margin) {
        return Math.hypot(p.x() - cx, p.z() - cz) <= radius() + margin;
    }

    /** 경기장 입구(부활 지점) */
    public Location entrance() {
        return new Location(world(), cx, cy, cz - radius() + 2.5, 0, 0);
    }

    public int build() {
        World w = world();
        int r = (int) Math.ceil(radius());
        int y = (int) Math.floor(cy);
        int n = 0;
        for (int dx = -r - 2; dx <= r + 2; dx++) {
            for (int dz = -r - 2; dz <= r + 2; dz++) {
                double d = Math.hypot(dx, dz);
                int x = (int) Math.floor(cx) + dx, z = (int) Math.floor(cz) + dz;
                if (d <= r + 0.5) {
                    w.getBlockAt(x, y - 1, z).setType(((dx + dz) & 3) == 0 ? Material.CRACKED_STONE_BRICKS : Material.STONE_BRICKS, false);
                    for (int h = 0; h < 6; h++) w.getBlockAt(x, y + h, z).setType(Material.AIR, false);
                    n++;
                } else if (d <= r + 1.5) {
                    w.getBlockAt(x, y - 1, z).setType(Material.POLISHED_ANDESITE, false);
                    w.getBlockAt(x, y, z).setType(Material.STONE_BRICK_WALL, false);
                    n++;
                }
            }
        }
        // 기둥 4개(2x2, 높이 5)
        for (int k = 0; k < 4; k++) {
            double a = Math.toRadians(45 + 90 * k);
            int px = (int) Math.floor(cx + Math.sin(a) * 9), pz = (int) Math.floor(cz + Math.cos(a) * 9);
            for (int ox = 0; ox < 2; ox++) for (int oz = 0; oz < 2; oz++) for (int h = 0; h < 5; h++) {
                w.getBlockAt(px + ox, y + h, pz + oz).setType(h == 4 ? Material.CHISELED_STONE_BRICKS : Material.MOSSY_STONE_BRICKS, false);
            }
        }
        // 입구 표시
        w.getBlockAt((int) Math.floor(cx), y - 1, (int) Math.floor(cz - radius() + 1)).setType(Material.GOLD_BLOCK, false);
        return n;
    }
}
