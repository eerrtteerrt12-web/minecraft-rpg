package com.isekai.combat.server.platform;

import com.isekai.combat.shared.math.Vec3;

import java.util.List;

/** 서버 판정 코드가 월드에 하는 일 전부(구현: fabric 패키지 FabricWorld) */
public interface GameWorld {

    /** 차원 이름, 예: minecraft:overworld */
    String id();

    /** 이 칸의 블록이 몸을 막는가(충돌 모양이 있음) */
    boolean isSolid(int x, int y, int z);

    /** 이 점이 블록의 충돌 모양 안인가(칼이 벽에 걸림) */
    boolean pointInSolid(double x, double y, double z);

    void setBlock(int x, int y, int z, ArenaBlock block);

    /** soundId: isekaicombat:이름 또는 minecraft:이름 */
    void playSound(Vec3 pos, String soundId, float volume, float pitch);

    List<GamePlayer> players();

    /** 녹슨 수문장 개체(isekaicombat:rusted_warden) */
    GameEntity spawnGolem(Vec3 pos, float yaw);

    /** 훈련 허수아비 개체(isekaicombat:training_dummy) */
    GameEntity spawnDummy(Vec3 pos, float yaw);

    void setSpawn(Vec3 pos, float yaw);

    /** 시험 서버: 맑은 낮 고정 */
    void fixClearDay();

    /** 경기장 블록(Arena.build) */
    enum ArenaBlock { AIR, STONE_BRICKS, CRACKED_STONE_BRICKS, MOSSY_STONE_BRICKS, CHISELED_STONE_BRICKS, POLISHED_ANDESITE, STONE_BRICK_WALL, GOLD_BLOCK }
}
