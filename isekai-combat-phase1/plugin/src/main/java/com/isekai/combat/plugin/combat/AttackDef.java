package com.isekai.combat.plugin.combat;

import com.isekai.combat.shared.rules.Tuning;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 공격 하나의 규칙(모션 파일 클립 이름 + 04번 동작 배율·비용 + 02번 콤보 규칙).
 * 위치·궤적은 전부 모션 파일에서 온다.
 */
public record AttackDef(
        String id,
        String korean,
        String clip,
        double motionMult,
        boolean bare,
        Shape shape,
        String hitLocator,
        boolean thrustTipOnly,
        boolean heavy,
        double cost,
        boolean curveAllowed,
        String comboNext,
        double lungeDistance,
        double lungeFrom,
        double lungeTo,
        double pushOnHit,
        double moveMult,
        boolean tipRecoverable,
        String skillId
) {
    public enum Shape { BLADE, POINT }

    public static final Map<String, AttackDef> ALL = new LinkedHashMap<>();

    private static void add(AttackDef d) { ALL.put(d.id(), d); }

    public static AttackDef get(String id) { return ALL.get(id); }

    static {
        Tuning t = Tuning.get();
        // 02번 4.1~4.6, 04번 5.1 동작 배율·7장 행동 비용
        add(new AttackDef("slash_1", "베기 1타", "slash_1", 1.0, false, Shape.BLADE, null, false, false, t.costSlash12, true, "slash_2", 0, 0, 0, 0, 0.5, true, null));
        add(new AttackDef("slash_2", "베기 2타", "slash_2", 1.0, false, Shape.BLADE, null, false, false, t.costSlash12, true, "slash_3", 0, 0, 0, 0, 0.5, true, null));
        add(new AttackDef("slash_3", "베기 3타", "slash_3", 1.6, false, Shape.BLADE, null, false, true, t.costSlash3, false, null, 0, 0, 0, 0, 0.0, false, null));
        add(new AttackDef("thrust", "찌르기", "thrust", 1.1, false, Shape.BLADE, null, true, false, t.costThrust, false, null, 0, 0, 0, 0, 0.5, true, null));
        add(new AttackDef("roll_slash", "구르기 베기", "roll_slash", 0.8, false, Shape.BLADE, null, false, false, t.costPostMove, false, null, 0, 0, 0, 0, 0.5, true, null));
        add(new AttackDef("run_slash", "달리기 베기", "run_slash", 1.1, false, Shape.BLADE, null, false, false, t.costPostMove, false, null, 0.6, 4, 8, 0, 0.5, false, null));
        add(new AttackDef("dash_slash", "대시 베기", "dash_slash", 1.15, false, Shape.BLADE, null, false, false, t.costPostMove, false, null, 1.2, 0, 7, 0, 0.0, false, null));
        add(new AttackDef("jump_slash", "점프 내려베기", "jump_slash", 1.25, false, Shape.BLADE, null, false, true, t.costJumpSlash, false, null, 0, 0, 0, 0, 0.0, false, null));
        // 02번 4.7 맨손
        add(new AttackDef("bare_jab", "왼손 잽", "bare_jab", 0.8, true, Shape.POINT, "left_fist", false, false, t.costJab, false, "bare_straight", 0, 0, 0, 0, 0.5, false, null));
        add(new AttackDef("bare_straight", "오른손 스트레이트", "bare_straight", 1.0, true, Shape.POINT, "right_fist", false, false, t.costStraight, false, "bare_hook", 0, 0, 0, 0, 0.5, false, null));
        add(new AttackDef("bare_hook", "왼손 훅", "bare_hook", 1.4, true, Shape.POINT, "left_fist", false, false, t.costHook, false, null, 0, 0, 0, 0, 0.0, false, null));
        add(new AttackDef("bare_kick", "앞차기", "bare_kick", 1.2, true, Shape.POINT, "right_foot", false, false, t.costKick, false, null, 0, 0, 0, 1.0, 0.0, false, null));
        add(new AttackDef("bare_low_hook", "낮은 훅", "bare_low_hook", 1.0, true, Shape.POINT, "left_fist", false, false, t.costHook, false, null, 0, 0, 0, 0, 0.5, false, null));
        add(new AttackDef("bare_run_straight", "달리며 스트레이트", "bare_run_straight", 1.1, true, Shape.POINT, "right_fist", false, false, t.costStraight, false, null, 0.5, 3, 5, 0, 0.5, false, null));
        add(new AttackDef("bare_shoulder", "어깨 밀치기", "bare_shoulder", 1.2, true, Shape.POINT, "shoulder", false, false, t.costHook, false, null, 0.8, 0, 5, 0.8, 0.0, false, null));
        add(new AttackDef("bare_hammer", "내려찍는 주먹", "bare_hammer", 1.3, true, Shape.POINT, "right_fist", false, true, t.costHook, false, null, 0, 0, 0, 0, 0.0, false, null));
        // 03번 스킬(배율은 스킬 레벨로 바꿔 넣음)
        add(new AttackDef("chogosok_straight", "초고속 베기(직선)", "chogosok_straight", 1.8, false, Shape.BLADE, null, false, true, 0, false, null, 1.5, 2, 5, 0, 0.0, false, "CHOGOSOK_SLASH"));
        add(new AttackDef("chogosok_curve_l", "초고속 베기(좌곡선)", "chogosok_curve_l", 1.8, false, Shape.BLADE, null, false, true, 0, false, null, 1.5, 2, 5, 0, 0.0, false, "CHOGOSOK_SLASH"));
        add(new AttackDef("chogosok_curve_r", "초고속 베기(우곡선)", "chogosok_curve_r", 1.8, false, Shape.BLADE, null, false, true, 0, false, null, 1.5, 2, 5, 0, 0.0, false, "CHOGOSOK_SLASH"));
        add(new AttackDef("forward_thrust", "전진 찌르기", "forward_thrust", 1.7, false, Shape.BLADE, null, true, true, 0, false, null, 0.9, 6, 9, 0, 0.0, false, "FORWARD_THRUST"));
    }

    public AttackDef withMult(double m) {
        return new AttackDef(id, korean, clip, m, bare, shape, hitLocator, thrustTipOnly, heavy, cost, curveAllowed, comboNext,
                lungeDistance, lungeFrom, lungeTo, pushOnHit, moveMult, tipRecoverable, skillId);
    }
}
