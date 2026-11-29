package com.isekai.combat.server.golem;

import com.isekai.combat.server.ServerConfig;
import com.isekai.combat.server.platform.GameServer;
import com.isekai.combat.server.platform.GameWorld;
import com.isekai.combat.server.platform.GameWorld.ArenaBlock;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.rules.Tuning;

/**
 * 06번 1장 경기장: 반지름 14블록 원형. 중심·월드는 config/isekaicombat/config.json(arena)에서 바꿀 수 있다.
 * 어깨 돌진 기절 시험용 기둥 4개(반지름 9)를 세운다.
 */
public final class Arena {
    private final GameServer server;
    private String worldName;
    private double cx, cy, cz;

    /** 경기장 안의 한 지점(부활·이동용) */
    public record Spot(GameWorld world, Vec3 pos, float yaw, float pitch) {}

    public Arena(GameServer server, ServerConfig cfg) {
        this.server = server;
        reload(cfg);
    }

    public void reload(ServerConfig cfg) {
        worldName = cfg.arena.world;
        cx = cfg.arena.x;
        cy = cfg.arena.y;
        cz = cfg.arena.z;
    }

    public GameWorld world() {
        GameWorld w = server.world(worldName);
        return w != null ? w : server.defaultWorld();
    }

    public Vec3 center() { return new Vec3(cx, cy, cz); }

    public double radius() { return Tuning.get().arenaRadius; }

    public boolean inside(Vec3 p, double margin) {
        return Math.hypot(p.x() - cx, p.z() - cz) <= radius() + margin;
    }

    /** 경기장 입구(부활 지점) */
    public Spot entrance() {
        return new Spot(world(), new Vec3(cx, cy, cz - radius() + 2.5), 0, 0);
    }

    public int build() {
        GameWorld w = world();
        int r = (int) Math.ceil(radius());
        int y = (int) Math.floor(cy);
        int n = 0;
        for (int dx = -r - 2; dx <= r + 2; dx++) {
            for (int dz = -r - 2; dz <= r + 2; dz++) {
                double d = Math.hypot(dx, dz);
                int x = (int) Math.floor(cx) + dx, z = (int) Math.floor(cz) + dz;
                if (d <= r + 0.5) {
                    w.setBlock(x, y - 1, z, ((dx + dz) & 3) == 0 ? ArenaBlock.CRACKED_STONE_BRICKS : ArenaBlock.STONE_BRICKS);
                    for (int h = 0; h < 6; h++) w.setBlock(x, y + h, z, ArenaBlock.AIR);
                    n++;
                } else if (d <= r + 1.5) {
                    w.setBlock(x, y - 1, z, ArenaBlock.POLISHED_ANDESITE);
                    w.setBlock(x, y, z, ArenaBlock.STONE_BRICK_WALL);
                    n++;
                }
            }
        }
        // 기둥 4개(2x2, 높이 5)
        for (int k = 0; k < 4; k++) {
            double a = Math.toRadians(45 + 90 * k);
            int px = (int) Math.floor(cx + Math.sin(a) * 9), pz = (int) Math.floor(cz + Math.cos(a) * 9);
            for (int ox = 0; ox < 2; ox++) for (int oz = 0; oz < 2; oz++) for (int h = 0; h < 5; h++) {
                w.setBlock(px + ox, y + h, pz + oz, h == 4 ? ArenaBlock.CHISELED_STONE_BRICKS : ArenaBlock.MOSSY_STONE_BRICKS);
            }
        }
        // 입구 표시
        w.setBlock((int) Math.floor(cx), y - 1, (int) Math.floor(cz - radius() + 1), ArenaBlock.GOLD_BLOCK);
        return n;
    }
}
