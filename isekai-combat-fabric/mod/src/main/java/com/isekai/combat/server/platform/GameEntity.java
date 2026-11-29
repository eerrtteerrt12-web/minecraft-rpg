package com.isekai.combat.server.platform;

import com.isekai.combat.shared.math.Vec3;

import java.util.UUID;

/** 우리가 직접 움직이는 개체(골렘·허수아비). 판정·이동은 서버 코드가 하고, 개체는 위치만 따라간다 */
public interface GameEntity {

    UUID uuid();

    int entityId();

    /** 아직 월드에 있는가 */
    boolean valid();

    void moveTo(Vec3 pos, float yaw);

    void remove();
}
