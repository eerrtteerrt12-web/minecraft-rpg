package com.isekai.combat.fabric;

import com.isekai.combat.server.platform.GamePlayer;
import com.isekai.combat.server.platform.GameServer;
import com.isekai.combat.server.platform.GameWorld;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.world.GameRules;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** GameServer 의 Fabric 구현 */
final class FabricServer implements GameServer {

    final MinecraftServer mc;
    private final Logger logger;
    private final Map<UUID, FabricPlayer> players = new HashMap<>();
    private final Map<ServerWorld, FabricWorld> worlds = new HashMap<>();
    private final List<Task> tasks = new ArrayList<>();
    private long now;

    private record Task(long due, Runnable run) {}

    FabricServer(MinecraftServer mc, Logger logger) {
        this.mc = mc;
        this.logger = logger;
    }

    /** 같은 플레이어는 항상 같은 GamePlayer(판정 코드가 == 로 비교하는 곳이 있음) */
    FabricPlayer wrap(ServerPlayerEntity p) {
        return players.computeIfAbsent(p.getUuid(), k -> new FabricPlayer(this, p));
    }

    FabricWorld wrap(ServerWorld w) {
        return worlds.computeIfAbsent(w, k -> new FabricWorld(this, w));
    }

    void forget(UUID id) { players.remove(id); }

    /** 매 틱 끝: 미뤄 둔 일 실행 */
    void tick() {
        now++;
        if (tasks.isEmpty()) return;
        List<Task> due = new ArrayList<>();
        for (Iterator<Task> it = tasks.iterator(); it.hasNext(); ) {
            Task t = it.next();
            if (t.due() <= now) { due.add(t); it.remove(); }
        }
        for (Task t : due) {
            try {
                t.run().run();
            } catch (Exception e) {
                logger.warn("미뤄 둔 작업 오류: {}", e.toString());
            }
        }
    }

    @Override
    public Collection<GamePlayer> online() {
        List<GamePlayer> out = new ArrayList<>();
        for (ServerPlayerEntity p : mc.getPlayerManager().getPlayerList()) out.add(wrap(p));
        return out;
    }

    @Override
    public GamePlayer player(String name) {
        ServerPlayerEntity p = mc.getPlayerManager().getPlayer(name);
        return p == null ? null : wrap(p);
    }

    @Override
    public GamePlayer player(UUID id) {
        ServerPlayerEntity p = mc.getPlayerManager().getPlayer(id);
        return p == null ? null : wrap(p);
    }

    @Override
    public GameWorld world(String id) {
        Identifier key = Identifier.tryParse(id);
        if (key == null) return null;
        ServerWorld w = mc.getWorld(RegistryKey.of(RegistryKeys.WORLD, key));
        return w == null ? null : wrap(w);
    }

    @Override
    public GameWorld defaultWorld() { return wrap(mc.getOverworld()); }

    @Override
    public Path configDir() { return FabricLoader.getInstance().getConfigDir().resolve(IsekaiCombatMod.MOD_ID); }

    @Override
    public Path gameDir() { return mc.getRunDirectory(); }

    @Override
    public void later(int ticks, Runnable task) { tasks.add(new Task(now + Math.max(1, ticks), task)); }

    @Override
    public void quietWorlds() {
        GameRules r = mc.getGameRules();
        r.get(GameRules.DO_MOB_SPAWNING).set(false, mc);
        r.get(GameRules.DO_INSOMNIA).set(false, mc);
        r.get(GameRules.DO_PATROL_SPAWNING).set(false, mc);
        r.get(GameRules.DO_TRADER_SPAWNING).set(false, mc);
        r.get(GameRules.ANNOUNCE_ADVANCEMENTS).set(false, mc);
        r.get(GameRules.SPAWN_RADIUS).set(0, mc);
    }

    @Override
    public int removeStrayMobs(Predicate<UUID> keep) {
        int n = 0;
        for (ServerWorld w : mc.getWorlds()) {
            List<Entity> remove = new ArrayList<>();
            for (Entity e : w.iterateEntities()) {
                if (!(e instanceof LivingEntity) || e instanceof PlayerEntity || e instanceof ArmorStandEntity) continue;
                if (e instanceof ModEntities.PropEntity || keep.test(e.getUuid())) continue;
                remove.add(e);
            }
            for (Entity e : remove) { e.discard(); n++; }
        }
        return n;
    }

    private final Log log = new Log() {
        @Override public void info(String msg) { logger.info(msg); }
        @Override public void warn(String msg) { logger.warn(msg); }
    };

    @Override
    public Log log() { return log; }
}
