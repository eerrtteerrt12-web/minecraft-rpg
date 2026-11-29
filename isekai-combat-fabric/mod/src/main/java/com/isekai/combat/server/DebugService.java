package com.isekai.combat.server;

import com.isekai.combat.server.combat.Action;
import com.isekai.combat.server.combat.CombatSystem;
import com.isekai.combat.server.combat.Fighter;
import com.isekai.combat.server.combat.Sweeper;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.server.platform.GamePlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 02번 9장 디버그 표시 4종(판정 칼날·피격 상자·접촉 지점·칼끝 경로). 기본 전부 꺼짐 */
public final class DebugService {

    public static final class Toggles {
        public boolean blade, hurtbox, contact, path;
    }

    private final Map<UUID, Toggles> toggles = new HashMap<>();
    private CombatSystem cs;

    public void init(CombatSystem cs) { this.cs = cs; }

    public Toggles of(UUID id) { return toggles.computeIfAbsent(id, k -> new Toggles()); }

    public void sync(GamePlayer p) {
        Toggles t = of(p.uuid());
        Net.send(p, new Proto.Writer(Proto.S2C_DEBUG_TOGGLES).bool(t.blade).bool(t.hurtbox).bool(t.contact).bool(t.path));
    }

    public boolean wantsContact(Fighter f) { return of(f.id).contact; }

    /** 서버가 판정에 쓴 칼날(빨강 선) — 같은 공격의 같은 시각을 클라이언트가 초록 선과 겹쳐 그림 */
    public void serverBlade(Fighter f, Action a) {
        Toggles t = of(f.id);
        if (!t.blade && !t.path) return;
        Vec3 feet = f.feet();
        Sweeper.Weapon w = Sweeper.weaponAt(a, a.t, a.def.lungeDistance() > 0 ? a.origin.add(a.lungeDir.scale(0)) : feet, a.yaw);
        if (a.def.lungeDistance() > 0) w = Sweeper.weaponAt(a, a.t, lungeFeet(f, a), a.yaw);
        Net.send(f.player, new Proto.Writer(Proto.S2C_DEBUG_BLADE).i(f.player.entityId()).l(a.attackId).f(a.t).v(w.a()).v(w.b()));
    }

    private Vec3 lungeFeet(Fighter f, Action a) {
        double from = a.def.lungeFrom(), to = a.def.lungeTo();
        double prog = a.t <= from ? 0 : a.t >= to ? 1 : (a.t - from) / (to - from);
        return a.origin.add(a.lungeDir.scale(prog * a.def.lungeDistance()));
    }

    public void contact(Fighter f, Vec3 point, String label) {
        if (!of(f.id).contact) return;
        Net.send(f.player, new Proto.Writer(Proto.S2C_DEBUG_CONTACT).v(point).s(label));
    }
}
