package com.isekai.combat.server.combat;

import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.HurtboxRig;
import com.isekai.combat.server.platform.GameWorld;

import java.util.List;
import java.util.UUID;

/** 플레이어 공격을 받을 수 있는 대상(허수아비·골렘) */
public interface Target {

    record TBox(HurtboxRig.Hurtbox box, GolemDefs.GBox golem) {}

    UUID uuid();
    int entityId();
    String korean();
    GameWorld world();
    Vec3 feet();
    boolean alive();

    /** rewind 틱 전 자세의 피격 상자(02번 7장 5항 지연 보정) */
    List<TBox> boxes(int rewind);

    /** 지금 유효 구간인 "패링 가능" 무기 부위(칼날·주먹). 없으면 빈 목록 */
    List<GolemDefs.Capsule> parryShapes(int rewind);

    /** 막기 자세의 막는 면(허수아비 '막기 자세 유지') */
    GolemDefs.Capsule blockSurface();

    /** 이번 공격의 패턴 수치(패링 계산용 Q 등). 없으면 null */
    GolemDefs.Window activeWindow();

    double radius();
}
