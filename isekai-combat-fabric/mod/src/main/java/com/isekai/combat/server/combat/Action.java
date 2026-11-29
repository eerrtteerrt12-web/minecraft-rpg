package com.isekai.combat.server.combat;

import com.isekai.combat.shared.math.Vec3;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** 플레이어가 지금 하고 있는 동작 하나 */
public final class Action {

    public enum Kind {
        DRAW, SHEATHE, RAISE, ATTACK, BLOCK, DASH, DASH_JUMP, ROLL, HIT, CRIT_STAGGER, KNOCKDOWN,
        PARRY_STUN, RECOIL, GUARD_PUSH, GUARD_BREAK, DEFLECT, CHOGO_STANCE, TIP_RECOVERY, READY_GUARD
    }

    public final Kind kind;
    public String clip;
    public double t;            // 모션 시각(틱)
    public double speed = 1.0;  // 행동 속도
    public double length;       // 끝 시각(틱)
    public boolean loop;
    public int hitstop;
    public long startTick;
    public double yaw;
    public float visYaw;        // 구르기·대시 방향(그림 회전)

    // 공격 전용
    public AttackDef def;
    public long attackId;
    public double curveYaw, curvePitch, wobbleYaw, wobblePitch;
    public final Set<UUID> hitTargets = new HashSet<>();
    public boolean anyHit;
    public boolean ended;       // 유효 구간 강제 종료(벽·패링)
    public double extraRecovery;
    public boolean startedInCrossWindow;
    public Vec3 origin;         // 돌진형 공격의 시작 발 위치
    public Vec3 lungeDir;
    public double lungeDone;
    public boolean comboQueued;
    public String queuedDef;

    // 이동·막기·쓰러짐
    public double dirX, dirZ;
    public boolean fullBlock;
    public int stage;           // 쓰러짐 단계 1~3
    public int stageTicks;
    public boolean invulnerableRise;
    public boolean nearMissChecked;
    public int chogoWindow;
    public int chogoForm = -1;   // 0 직선 1 좌 2 우
    public double aimYaw, aimPitch;

    public Action(Kind kind, String clip, double length) {
        this.kind = kind;
        this.clip = clip;
        this.length = length;
    }

    public boolean isAttack() { return kind == Kind.ATTACK; }
    public boolean finished() { return !loop && t >= length + extraRecovery; }
}
