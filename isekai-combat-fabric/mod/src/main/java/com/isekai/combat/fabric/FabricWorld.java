package com.isekai.combat.fabric;

import com.isekai.combat.server.platform.GameEntity;
import com.isekai.combat.server.platform.GamePlayer;
import com.isekai.combat.server.platform.GameWorld;
import com.isekai.combat.shared.math.Vec3;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.GameRules;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** GameWorld 의 Fabric 구현(ServerWorld 하나) */
final class FabricWorld implements GameWorld {

    final FabricServer server;
    final ServerWorld world;

    FabricWorld(FabricServer server, ServerWorld world) {
        this.server = server;
        this.world = world;
    }

    @Override
    public String id() { return world.getRegistryKey().getValue().toString(); }

    @Override
    public boolean isSolid(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        return !world.getBlockState(pos).getCollisionShape(world, pos).isEmpty();
    }

    @Override
    public boolean pointInSolid(double x, double y, double z) {
        BlockPos pos = BlockPos.ofFloored(x, y, z);
        VoxelShape shape = world.getBlockState(pos).getCollisionShape(world, pos);
        if (shape.isEmpty()) return false;
        double lx = x - pos.getX(), ly = y - pos.getY(), lz = z - pos.getZ();
        for (Box b : shape.getBoundingBoxes()) if (b.contains(lx, ly, lz)) return true;
        return false;
    }

    @Override
    public void setBlock(int x, int y, int z, ArenaBlock block) {
        BlockState st = switch (block) {
            case AIR -> Blocks.AIR.getDefaultState();
            case STONE_BRICKS -> Blocks.STONE_BRICKS.getDefaultState();
            case CRACKED_STONE_BRICKS -> Blocks.CRACKED_STONE_BRICKS.getDefaultState();
            case MOSSY_STONE_BRICKS -> Blocks.MOSSY_STONE_BRICKS.getDefaultState();
            case CHISELED_STONE_BRICKS -> Blocks.CHISELED_STONE_BRICKS.getDefaultState();
            case POLISHED_ANDESITE -> Blocks.POLISHED_ANDESITE.getDefaultState();
            case STONE_BRICK_WALL -> Blocks.STONE_BRICK_WALL.getDefaultState();
            case GOLD_BLOCK -> Blocks.GOLD_BLOCK.getDefaultState();
        };
        // 예전 setType(..., false) 와 같게: 이웃 블록 갱신 없이 클라이언트에만 알림
        world.setBlockState(new BlockPos(x, y, z), st, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
    }

    @Override
    public void playSound(Vec3 pos, String soundId, float volume, float pitch) {
        SoundEvent s = ModSounds.get(soundId);
        if (s == null) return;
        world.playSound((Entity) null, pos.x(), pos.y(), pos.z(), s, SoundCategory.PLAYERS, volume, pitch);
    }

    @Override
    public List<GamePlayer> players() {
        List<GamePlayer> out = new ArrayList<>();
        for (PlayerEntity p : world.getPlayers()) {
            if (p instanceof ServerPlayerEntity sp) out.add(server.wrap(sp));
        }
        return out;
    }

    @Override
    public GameEntity spawnGolem(Vec3 pos, float yaw) { return spawn(ModEntities.RUSTED_WARDEN, pos, yaw); }

    @Override
    public GameEntity spawnDummy(Vec3 pos, float yaw) { return spawn(ModEntities.TRAINING_DUMMY, pos, yaw); }

    private GameEntity spawn(EntityType<ModEntities.PropEntity> type, Vec3 pos, float yaw) {
        ModEntities.PropEntity e = type.create(world, SpawnReason.COMMAND);
        if (e == null) throw new IllegalStateException("개체를 만들 수 없습니다: " + type);
        e.refreshPositionAndAngles(pos.x(), pos.y(), pos.z(), yaw, 0);
        e.setHeadYaw(yaw);
        e.setBodyYaw(yaw);
        world.spawnEntity(e);
        return new Prop(e);
    }

    @Override
    public void setSpawn(Vec3 pos, float yaw) {
        world.setSpawnPos(BlockPos.ofFloored(pos.x(), pos.y(), pos.z()), yaw);
    }

    @Override
    public void fixClearDay() {
        world.setWeather(1_000_000, 0, false, false);
        world.setTimeOfDay(6000);
        GameRules rules = world.getGameRules();
        rules.get(GameRules.DO_WEATHER_CYCLE).set(false, world.getServer());
        rules.get(GameRules.DO_DAYLIGHT_CYCLE).set(false, world.getServer());
    }

    @Override
    public boolean equals(Object o) { return o instanceof FabricWorld w && w.world == world; }

    @Override
    public int hashCode() { return System.identityHashCode(world); }

    /** 골렘·허수아비 개체 */
    static final class Prop implements GameEntity {
        final ModEntities.PropEntity entity;

        Prop(ModEntities.PropEntity entity) { this.entity = entity; }

        @Override public UUID uuid() { return entity.getUuid(); }
        @Override public int entityId() { return entity.getId(); }
        @Override public boolean valid() { return entity.isAlive() && !entity.isRemoved(); }

        @Override
        public void moveTo(Vec3 pos, float yaw) {
            entity.refreshPositionAndAngles(pos.x(), pos.y(), pos.z(), yaw, 0);
            entity.setHeadYaw(yaw);
            entity.setBodyYaw(yaw);
        }

        @Override public void remove() { entity.discard(); }
    }
}
