package com.isekai.combat.server.dummy;

import com.isekai.combat.server.CombatServer;
import com.isekai.combat.server.Net;
import com.isekai.combat.server.combat.Action;
import com.isekai.combat.server.combat.CombatSystem;
import com.isekai.combat.server.combat.Fighter;
import com.isekai.combat.server.combat.HitResolver;
import com.isekai.combat.server.combat.Target;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.BladeSample;
import com.isekai.combat.shared.motion.HurtboxRig;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.motion.RigPose;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.server.platform.GameEntity;
import com.isekai.combat.server.platform.GameWorld;
import com.isekai.combat.server.platform.GamePlayer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 05번 4장 허수아비 3종: 가만히 / 막기 자세 유지 / 2초마다 칼 휘두름(패링 연습).
 * 사람형 피격 상자(02번 6.1). 개체는 우리 개체 isekaicombat:training_dummy(예전: 투명 갑옷 거치대). 휘두르는 허수아비는 플레이어와 같은 베기 1타 모션 파일로 칼을 휘두른다(보이는 칼 = 판정 칼).
 */
public final class DummyManager implements CombatSystem.TargetProvider {

    public enum Mode {
        STILL("가만히"), BLOCK("막기 자세 유지"), SWING("2초마다 칼 휘두름");
        public final String korean;
        Mode(String k) { korean = k; }

        public static Mode of(String s) {
            return switch (s.toLowerCase()) {
                case "block", "막기" -> BLOCK;
                case "swing", "휘두름" -> SWING;
                default -> STILL;
            };
        }
    }

    /** [결정] 휘두르는 허수아비의 칼: 피해 4, 충격량 15, 필요 출력 Q 1.0(힘 기어 1단), 패링·받아넘기기·막기 가능 */
    static final GolemDefs.Window SWING_WINDOW = new GolemDefs.Window("active_start", "active_end", GolemDefs.ShapeKind.BLADE,
            4, 15, 1.0, true, true, true, false, false);

    public final class Dummy implements Target, HitResolver.Receiver, HitResolver.Striker {
        final GameEntity entity;
        final UUID uuid;
        final int entityId;
        final Mode mode;
        final GameWorld world;
        Vec3 feet;
        double yaw;
        long spawnTick;
        double swingT = -1;
        int pause;
        boolean swingEnded;
        final Set<UUID> swingHit = new HashSet<>();

        Dummy(GameEntity entity, GameWorld world, Vec3 feet, double yaw, Mode mode, long tick) {
            this.entity = entity;
            this.uuid = entity.uuid();
            this.entityId = entity.entityId();
            this.mode = mode;
            this.world = world;
            this.feet = feet;
            this.yaw = yaw;
            this.spawnTick = tick;
        }

        public String clip() {
            return switch (mode) {
                case BLOCK -> "block_one_mid";
                case SWING -> swingT >= 0 ? "slash_1" : "idle_chudan";
                default -> null;
            };
        }

        public double clipT() {
            if (mode == Mode.BLOCK) return 3;
            return Math.max(0, swingT);
        }

        RigPose pose() {
            String c = clip();
            if (c == null) return null;
            return MotionTrack.get(c).pose(clipT(), 0, 0, 0, 0);
        }

        @Override public UUID uuid() { return uuid; }
        @Override public int entityId() { return entityId; }
        @Override public String korean() { return "허수아비(" + mode.korean + ")"; }
        @Override public GameWorld world() { return world; }
        @Override public Vec3 feet() { return feet; }
        @Override public double yaw() { return yaw; }
        @Override public boolean alive() { return entity.valid(); }
        @Override public double radius() { return 1.2; }

        @Override
        public List<TBox> boxes(int rewind) {
            List<TBox> out = new ArrayList<>();
            for (HurtboxRig.Hurtbox b : HurtboxRig.humanoid(pose(), feet, yaw)) out.add(new TBox(b, null));
            return out;
        }

        @Override
        public List<GolemDefs.Capsule> parryShapes(int rewind) {
            if (mode != Mode.SWING || swingT < 0 || swingEnded) return List.of();
            MotionTrack tr = MotionTrack.get("slash_1");
            if (swingT < tr.activeStartTick() || swingT > tr.activeEndTick()) return List.of();
            return List.of(blade());
        }

        GolemDefs.Capsule blade() {
            MotionTrack tr = MotionTrack.get(clip());
            BladeSample b = tr.sampleAtAnimationTick(clipT(), 0, 0, 0, 0);
            return new GolemDefs.Capsule(Frame.toWorld(feet, yaw, b.hiltPos()), Frame.toWorld(feet, yaw, b.tipPos()), 0.05, "칼날", true);
        }

        @Override
        public GolemDefs.Capsule blockSurface() {
            if (mode != Mode.BLOCK) return null;
            GolemDefs.Capsule b = blade();
            return new GolemDefs.Capsule(b.a(), b.b(), 0.10, "막는 면", false);
        }

        @Override
        public GolemDefs.Window activeWindow() {
            return mode == Mode.SWING ? SWING_WINDOW : null;
        }

        @Override
        public Outcome takePlayerHit(Fighter f, Action a, TBox box, double damage, double staggerMult, boolean bare, Vec3 point, String breakdown) {
            return new Outcome("피해 기록", false, true, false);
        }

        @Override public void pauseForHitstop(int ticks) { pause = Math.max(pause, ticks); }
        @Override public int attackGrade() { return 0; }
        @Override public boolean isBoss() { return false; }
        @Override public String patternKorean() { return "칼 휘두르기"; }

        @Override
        public void onParried(Fighter by, int kind) {
            swingEnded = true;
            pause = Math.max(pause, kind == 0 ? 2 : 10);
        }

        void tick(long now) {
            if (mode != Mode.SWING) return;
            if (pause > 0) { pause--; return; }
            long cycle = (now - spawnTick) % 40;
            MotionTrack tr = MotionTrack.get("slash_1");
            if (cycle == 0) { swingT = 0; swingEnded = false; swingHit.clear(); broadcast(); }
            if (swingT < 0) return;
            double prev = swingT;
            swingT += 1;
            if (!swingEnded && swingT > tr.activeStartTick() && prev < tr.activeEndTick()) {
                for (int i = 1; i <= 3; i++) {
                    double t = prev + (swingT - prev) * i / 3.0;
                    if (t < tr.activeStartTick() || t > tr.activeEndTick()) continue;
                    double keep = swingT;
                    swingT = t;
                    GolemDefs.Capsule c = blade();
                    swingT = keep;
                    for (Fighter f : cs.all()) {
                        if (swingHit.contains(f.id) || !f.player.world().id().equals(world.id()) || f.feet().distanceTo(feet) > 4) continue;
                        HitResolver.StrikeResult r = cs.hits.strike(this, SWING_WINDOW, f, List.of(c), false);
                        if (r != HitResolver.StrikeResult.NONE) swingHit.add(f.id);
                        if (r == HitResolver.StrikeResult.CLASH_ENDED) swingEnded = true;
                    }
                    if (swingEnded) break;
                }
            }
            if (swingT >= tr.totalTicks()) { swingT = -1; broadcast(); }
        }

        void broadcast() {
            Net.near(world, feet, new Proto.Writer(Proto.S2C_DUMMY).b(1).i(entityId).b(mode.ordinal()).s(clip() == null ? "" : clip())
                    .f(clipT()).l(cs.tick).f(yaw));
        }
    }

    private final CombatServer plugin;
    private final CombatSystem cs;
    private final Map<UUID, Dummy> dummies = new LinkedHashMap<>();

    public DummyManager(CombatServer plugin, CombatSystem cs) {
        this.plugin = plugin;
        this.cs = cs;
    }

    public Dummy spawn(GameWorld world, Vec3 feet, float yaw, Mode mode) {
        GameEntity e = world.spawnDummy(feet, yaw);
        Dummy d = new Dummy(e, world, feet, yaw, mode, cs.tick);
        dummies.put(d.uuid, d);
        d.broadcast();
        return d;
    }

    public int clear() {
        int n = 0;
        for (Dummy d : dummies.values()) {
            if (d.entity.valid()) { d.entity.remove(); n++; }
            Net.near(d.world, d.feet, new Proto.Writer(Proto.S2C_DUMMY).b(0).i(d.entityId));
        }
        dummies.clear();
        return n;
    }

    public boolean isDummy(UUID id) { return dummies.containsKey(id); }

    public void tick() {
        dummies.values().removeIf(d -> !d.alive());
        for (Dummy d : dummies.values()) d.tick(cs.tick);
    }

    public void syncTo(GamePlayer p) {
        for (Dummy d : dummies.values()) {
            Net.send(p, new Proto.Writer(Proto.S2C_DUMMY).b(1).i(d.entityId).b(d.mode.ordinal()).s(d.clip() == null ? "" : d.clip())
                    .f(d.clipT()).l(cs.tick).f(d.yaw));
        }
    }

    /** 밀어내기(앞차기 등): 허수아비는 고정, 골렘은 넉백 면역 */
    public void push(Target t, Vec3 v) {}

    @Override
    public Collection<? extends Target> targets() { return dummies.values(); }

    public Collection<Dummy> all() { return dummies.values(); }
}
