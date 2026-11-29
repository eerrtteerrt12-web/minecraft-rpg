package com.isekai.combat.client.net;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cLockonResult;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPvpInsightSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Authoritative client-side combat presentation state bound directly to shared/ CombatPacketCodec
 * and CombatChannelConstants, plus isolated QA visual showcase driver.
 */
public final class ClientCombatState {

    public enum ShowcaseMode {
        OFF,
        IN_COMBAT,
        OUT_OF_COMBAT,
        DEFENSE_SHATTER,
        GEAR_BUFFER,
        TELEGRAPH_UNPARRYABLE,
        TELEGRAPH_PARRYABLE,
        TELEGRAPH_HEAVY,
        TELEGRAPH_EARLY,
        TELEGRAPH_LATE,
        V1_MENU,
        HIGH_INSIGHT
    }

    public static final class ActiveTelegraph {
        public final long telegraphId;
        public final long episodeGenId;
        public final String patternId;
        public final int shapeType;
        public final float ox;
        public final float oy;
        public final float oz;
        public final float facingYaw;
        public final float reach;
        public final float width;
        public final float arcDeg;
        public final long prepStartTick;
        public final long observerVisibleStartTick;
        public final long activeTick;
        public final int totalPrepTicks;
        public final int parryInfoLevel;
        public final int parryTierRequired;
        public final boolean parryable;
        public final int vitalMask;
        public volatile boolean cancelled;

        public ActiveTelegraph(S2cTelegraphEvent ev) {
            this.telegraphId = ev.telegraphId();
            this.episodeGenId = ev.episodeGenId();
            this.patternId = ev.patternId() != null ? ev.patternId() : "";
            this.shapeType = ev.shapeType();
            this.ox = sanitizeCoord(ev.originX(), 0.0f);
            this.oy = sanitizeCoord(ev.originY(), 0.0f);
            this.oz = sanitizeCoord(ev.originZ(), 0.0f);
            this.facingYaw = sanitizeFinite(ev.facingYaw(), 0.0f);
            this.reach = sanitizeNonNeg(ev.reach(), 0.5f, 3.0f);
            this.width = sanitizeNonNeg(ev.width(), 0.2f, 2.0f);
            this.arcDeg = Float.isFinite(ev.arcDeg()) ? Math.max(1.0f, Math.min(360.0f, ev.arcDeg())) : 120.0f;
            this.prepStartTick = ev.prepStartTick();
            this.observerVisibleStartTick = ev.observerVisibleStartTick();
            this.activeTick = ev.activeTick();
            this.totalPrepTicks = Math.max(1, ev.totalPrepTicks());
            this.parryInfoLevel = ev.parryInfoLevel();
            this.parryTierRequired = ev.parryTierRequired();
            this.parryable = ev.parryable();
            this.vitalMask = ev.vitalMask();
            this.cancelled = ev.cancelled();
        }

        public boolean isVisibleAt(double serverTick) {
            return !cancelled
                    && Double.isFinite(serverTick)
                    && serverTick >= observerVisibleStartTick
                    && serverTick <= activeTick + 2.0;
        }

        public float progressAt(double serverTick) {
            if (!Double.isFinite(serverTick)) {
                return 0.0f;
            }
            double raw = (serverTick - prepStartTick) / (double) totalPrepTicks;
            return Double.isFinite(raw) ? (float) Math.max(0.0, Math.min(1.0, raw)) : 0.0f;
        }
    }

    public record PvpInsightState(
            UUID targetUuid,
            int insightStage,
            boolean hasHp,
            float hpRatio,
            int hpBand,
            boolean hasAgiStr,
            int agiGrade,
            int strGrade,
            boolean hasSkill,
            String preparingSkillId,
            long circleId,
            int circleState,
            float cx,
            float cy,
            float cz,
            float circleRadius,
            long lastServerTick
    ) {
    }

    public static final class ForgeSpark {
        public float x, y, z;
        public float vx, vy, vz;
        public float ageTicks;
        public float maxLifeTicks;
        public boolean hotCore;

        public ForgeSpark(float x, float y, float z, float vx, float vy, float vz, float maxLifeTicks, boolean hotCore) {
            this.x = sanitizeCoord(x, 0.0f);
            this.y = sanitizeCoord(y, 0.0f);
            this.z = sanitizeCoord(z, 0.0f);
            this.vx = sanitizeCoord(vx, 0.0f);
            this.vy = sanitizeCoord(vy, 0.0f);
            this.vz = sanitizeCoord(vz, 0.0f);
            this.maxLifeTicks = sanitizeNonNeg(maxLifeTicks, 1.0f, 8.0f);
            this.hotCore = hotCore;
        }
    }

    public record BladeTrailSample(Vec3f base, Vec3f tip, long tickStamp) {
    }

    // Core combat HUD state
    private float hp = 100.0f;
    private float maxHp = 100.0f;
    private float stamina = 100.0f;
    private float maxStamina = 100.0f;
    private float defense = 100.0f;
    private float maxDefense = 100.0f;
    private float stagger = 0.0f;
    private float staggerThresh = 100.0f;
    private int speedGear = 1;
    private int powerGear = 1;
    private int bufSpeedGear = -1;
    private int bufPowerGear = -1;
    private int bufRemTicks = 0;
    private int snapshotFlags = 0;
    private float engagementAgi = 10.0f;
    private float ctrlEffective = 10.0f;
    private long episodeGenId = 1L;

    private boolean weaponDrawn = false;
    private boolean serverInCombat = false;
    private int recentCombatTicks = 0;
    private boolean defenseExhausted = false;
    private int shatterPulseTicks = 0;
    private boolean criticallyStaggered = false;
    private boolean staminaLocked = false;
    private boolean skillWindowOpen = false;
    private float hudFadeAlpha = 0.0f;

    // Insight & telegraphs
    private final Map<Long, ActiveTelegraph> activeTelegraphs = new ConcurrentHashMap<>();
    private volatile PvpInsightState currentPvpInsight;
    private volatile int localPlayerInsightLevel = 3; // 1=Low, 2=Mid, 3=High

    // VFX & hitstop & lock-on
    private final List<ForgeSpark> sparks = new ArrayList<>();
    private final Map<UUID, Deque<BladeTrailSample>> bladeTrails = new ConcurrentHashMap<>();
    private final Deque<String> localJudgmentLog = new ArrayDeque<>();
    private int hitstopTicksRemaining = 0;

    private UUID lockonTargetUuid;
    private float lockonTargetX, lockonTargetY, lockonTargetZ;
    private boolean hasLockonCoords;
    private int lockonTicksRemaining = 0;
    private int lockonTotalTicks = 0;

    // Isolated QA showcase override
    private ShowcaseMode showcaseMode = ShowcaseMode.OFF;
    private float showcasePlayerX, showcasePlayerY, showcasePlayerZ, showcasePlayerYaw;

    public synchronized void reset() {
        hp = 100.0f;
        maxHp = 100.0f;
        stamina = 100.0f;
        maxStamina = 100.0f;
        defense = 100.0f;
        maxDefense = 100.0f;
        stagger = 0.0f;
        staggerThresh = 100.0f;
        speedGear = 1;
        powerGear = 1;
        bufSpeedGear = -1;
        bufPowerGear = -1;
        bufRemTicks = 0;
        snapshotFlags = 0;
        episodeGenId = 1L;
        weaponDrawn = false;
        serverInCombat = false;
        recentCombatTicks = 0;
        defenseExhausted = false;
        shatterPulseTicks = 0;
        criticallyStaggered = false;
        staminaLocked = false;
        skillWindowOpen = false;
        hudFadeAlpha = 0.0f;
        activeTelegraphs.clear();
        currentPvpInsight = null;
        sparks.clear();
        bladeTrails.clear();
        hitstopTicksRemaining = 0;
        lockonTargetUuid = null;
        hasLockonCoords = false;
        lockonTicksRemaining = 0;
        lockonTotalTicks = 0;
        showcaseMode = ShowcaseMode.OFF;
    }

    public synchronized void applySnapshot(S2cCombatSnapshot snap) {
        if (snap == null || this.showcaseMode != ShowcaseMode.OFF) {
            return;
        }
        if (snap.episodeGenId() < this.episodeGenId) {
            return;
        }
        if (snap.episodeGenId() > this.episodeGenId) {
            // Atomic episode reset: purge stale buffers/telegraphs/insight/VFX/lock-on
            activeTelegraphs.clear();
            currentPvpInsight = null;
            sparks.clear();
            bladeTrails.clear();
            bufRemTicks = 0;
            bufSpeedGear = -1;
            bufPowerGear = -1;
            hitstopTicksRemaining = 0;
            lockonTargetUuid = null;
            hasLockonCoords = false;
            lockonTicksRemaining = 0;
            lockonTotalTicks = 0;
            this.episodeGenId = snap.episodeGenId();
        }
        this.snapshotFlags = snap.flags();
        this.hp = sanitizeNonNeg(snap.hp(), 0.0f, 0.0f);
        this.maxHp = sanitizeNonNeg(snap.maxHp(), 1.0f, 100.0f);
        this.stamina = sanitizeNonNeg(snap.stamina(), 0.0f, 0.0f);
        this.maxStamina = sanitizeNonNeg(snap.maxStamina(), 1.0f, 100.0f);
        this.defense = sanitizeNonNeg(snap.defense(), 0.0f, 0.0f);
        this.maxDefense = sanitizeNonNeg(snap.maxDefense(), 1.0f, 100.0f);
        this.stagger = sanitizeNonNeg(snap.stagger(), 0.0f, 0.0f);
        this.staggerThresh = sanitizeNonNeg(snap.staggerThresh(), 1.0f, 100.0f);
        this.speedGear = clampGear(snap.speedGear());
        this.powerGear = clampGear(snap.powerGear());
        this.bufSpeedGear = snap.bufSpeedGear();
        this.bufPowerGear = snap.bufPowerGear();
        this.bufRemTicks = Math.max(0, snap.bufRemTicks());
        this.engagementAgi = sanitizeNonNeg(snap.engagementAgi(), 0.0f, 10.0f);
        this.ctrlEffective = sanitizeNonNeg(snap.ctrlEffective(), 0.0f, 10.0f);

        boolean drawnNow = (snapshotFlags & (CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN
                | CombatChannelConstants.SNAP_FLAG_DRAWING)) != 0;
        boolean sheathingNow = (snapshotFlags & CombatChannelConstants.SNAP_FLAG_SHEATHING) != 0;
        if (drawnNow) {
            this.weaponDrawn = true;
        } else if (sheathingNow || (snapshotFlags & CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN) == 0) {
            this.weaponDrawn = false;
        }
        boolean swingActive = (snapshotFlags & CombatChannelConstants.SNAP_FLAG_SWING_ACTIVE) != 0;
        this.skillWindowOpen = (snapshotFlags & CombatChannelConstants.SNAP_FLAG_SKILL_WINDOW_OPEN) != 0;
        this.staminaLocked = (snapshotFlags & CombatChannelConstants.SNAP_FLAG_ZERO_STAMINA_LOCK) != 0
                || this.stamina <= 0.01f;
        this.serverInCombat = drawnNow || swingActive || skillWindowOpen;

        boolean nowExhausted = this.defense <= 0.001f;
        if (nowExhausted && !this.defenseExhausted) {
            this.shatterPulseTicks = 16;
        }
        this.defenseExhausted = nowExhausted;
        this.criticallyStaggered = (snapshotFlags & CombatChannelConstants.SNAP_FLAG_CRITICAL_STAGGER) != 0
                || this.stagger >= this.staggerThresh;
        if (this.criticallyStaggered) {
            this.bufRemTicks = 0;
            this.bufSpeedGear = -1;
            this.bufPowerGear = -1;
        }
        if (serverInCombat || weaponDrawn || defenseExhausted || stagger > 0.5f) {
            this.recentCombatTicks = Math.max(this.recentCombatTicks, 40);
        }
    }

    public synchronized void applyTelegraphEvent(S2cTelegraphEvent ev) {
        if (ev == null || this.showcaseMode != ShowcaseMode.OFF) {
            return;
        }
        if (ev.episodeGenId() != this.episodeGenId) {
            return;
        }
        if (ev.cancelled()) {
            activeTelegraphs.remove(ev.telegraphId());
        } else {
            activeTelegraphs.put(ev.telegraphId(), new ActiveTelegraph(ev));
            this.recentCombatTicks = Math.max(this.recentCombatTicks, 40);
        }
    }

    public synchronized void applyPvpInsightSnapshot(S2cPvpInsightSnapshot snap) {
        if (snap == null || this.showcaseMode != ShowcaseMode.OFF) {
            return;
        }
        if (snap.episodeGenId() != this.episodeGenId) {
            return;
        }
        if (snap.targetUuid() == null
                || snap.circleState() == CombatChannelConstants.CIRCLE_ENDED
                || snap.circleState() == CombatChannelConstants.CIRCLE_NONE
                || snap.insightStage() <= 0) {
            this.currentPvpInsight = null;
            return;
        }
        PvpInsightState prev = this.currentPvpInsight;
        if (prev != null && !Objects.equals(prev.targetUuid(), snap.targetUuid())) {
            this.currentPvpInsight = null;
        }
        int stage = Math.max(1, Math.min(4, snap.insightStage()));
        boolean hasHp = stage >= 2 && Float.isFinite(snap.hpRatio()) && snap.hpRatio() >= 0.0f;
        float safeHpRatio = hasHp ? sanitizeRatio(snap.hpRatio(), 0.0f) : -1.0f;
        int safeHpBand = hasHp ? snap.hpBand() : 0;

        boolean hasAgiStr = stage >= 3 && snap.agiGrade() >= 0 && snap.strGrade() >= 0;
        int safeAgiGrade = hasAgiStr ? snap.agiGrade() : -1;
        int safeStrGrade = hasAgiStr ? snap.strGrade() : -1;

        String prepSkill = snap.preparingSkillId() != null ? snap.preparingSkillId() : "";
        boolean hasSkill = stage >= 4 && !prepSkill.isEmpty();
        String safeSkill = hasSkill ? prepSkill : "";

        this.currentPvpInsight = new PvpInsightState(
                snap.targetUuid(),
                stage,
                hasHp,
                safeHpRatio,
                safeHpBand,
                hasAgiStr,
                safeAgiGrade,
                safeStrGrade,
                hasSkill,
                safeSkill,
                snap.circleId(),
                snap.circleState(),
                sanitizeCoord(snap.circleCenterX(), 0.0f),
                sanitizeCoord(snap.circleCenterY(), 0.0f),
                sanitizeCoord(snap.circleCenterZ(), 0.0f),
                sanitizeNonNeg(snap.circleRadius(), 0.0f, 0.0f),
                snap.serverTick()
        );
    }

    public synchronized void clearPvpInsight() {
        this.currentPvpInsight = null;
    }

    public synchronized boolean applyVfxEvent(S2cCombatVfxEvent ev) {
        return applyVfxEvent(ev, null);
    }

    public synchronized boolean applyVfxEvent(S2cCombatVfxEvent ev, UUID localPlayerUuid) {
        if (ev == null || this.showcaseMode != ShowcaseMode.OFF) {
            return false;
        }
        if (ev.episodeGenId() != this.episodeGenId) {
            return false;
        }
        this.recentCombatTicks = Math.max(this.recentCombatTicks, 40);
        if (ev.hitstopTicks() > 0) {
            this.hitstopTicksRemaining = Math.max(this.hitstopTicksRemaining, ev.hitstopTicks());
        }
        int evType = ev.eventType();
        boolean targetsLocalPlayer = (ev.targetUuid() == null) || ev.targetUuid().equals(localPlayerUuid);
        if (evType == CombatChannelConstants.VFX_DEFENSE_SHATTER) {
            if (targetsLocalPlayer) {
                this.defenseExhausted = true;
                this.defense = 0.0f;
                this.shatterPulseTicks = 20;
            }
        } else if (evType == CombatChannelConstants.VFX_CRITICAL_STAGGER) {
            if (targetsLocalPlayer) {
                this.criticallyStaggered = true;
                this.bufRemTicks = 0;
                this.bufSpeedGear = -1;
                this.bufPowerGear = -1;
            }
        }

        int sparkCount = switch (evType) {
            case CombatChannelConstants.VFX_GRAZE -> 6;
            case CombatChannelConstants.VFX_EQUAL_CLASH -> 16;
            case CombatChannelConstants.VFX_POWER_OVERWHELM -> 14;
            case CombatChannelConstants.VFX_DEFLECT -> 12;
            case CombatChannelConstants.VFX_CROSS_COUNTER -> 18;
            case CombatChannelConstants.VFX_VITAL_HIT -> 8;
            case CombatChannelConstants.VFX_DEFENSE_SHATTER -> 14;
            default -> 4;
        };
        float px = sanitizeCoord(ev.posX(), 0.0f);
        float py = sanitizeCoord(ev.posY(), 0.0f);
        float pz = sanitizeCoord(ev.posZ(), 0.0f);
        float dx = sanitizeCoord(ev.dirX(), 0.0f);
        float dy = sanitizeCoord(ev.dirY(), 0.0f);
        float dz = sanitizeCoord(ev.dirZ(), 0.0f);
        float safeIntensity = sanitizeFinite(ev.intensity(), 1.0f);
        spawnForgeSparks(px, py, pz, dx, dy, dz, sparkCount, safeIntensity);
        recordJudgmentLog(String.format(
                Locale.ROOT,
                "[t=%d] vfx=%d intensity=%.2f hitstop=%d",
                ev.serverTick(), evType, safeIntensity, ev.hitstopTicks()
        ));
        return true;
    }

    public synchronized void applyLockonResult(S2cLockonResult res) {
        if (res == null || this.showcaseMode != ShowcaseMode.OFF) {
            return;
        }
        if (res.episodeGenId() != this.episodeGenId) {
            return;
        }
        if (!res.accepted() || res.targetUuid() == null) {
            this.lockonTargetUuid = null;
            this.lockonTargetX = 0.0f;
            this.lockonTargetY = 0.0f;
            this.lockonTargetZ = 0.0f;
            this.hasLockonCoords = false;
            this.lockonTicksRemaining = 0;
            this.lockonTotalTicks = 0;
            return;
        }
        int ticks = Math.max(1, res.cameraReturnTicks());
        boolean finiteCoords = Float.isFinite(res.targetX()) && Float.isFinite(res.targetY()) && Float.isFinite(res.targetZ());
        this.lockonTargetUuid = res.targetUuid();
        this.lockonTargetX = finiteCoords ? res.targetX() : 0.0f;
        this.lockonTargetY = finiteCoords ? res.targetY() : 0.0f;
        this.lockonTargetZ = finiteCoords ? res.targetZ() : 0.0f;
        this.hasLockonCoords = finiteCoords;
        this.lockonTicksRemaining = ticks;
        this.lockonTotalTicks = ticks;
    }

    public synchronized void setWeaponDrawn(boolean drawn) {
        this.weaponDrawn = drawn;
        if (drawn) {
            this.recentCombatTicks = Math.max(this.recentCombatTicks, 40);
        }
    }

    public synchronized void markCombatActivity(int ticks) {
        this.recentCombatTicks = Math.max(this.recentCombatTicks, ticks);
    }

    public synchronized void triggerLocalGearBufferPreview(int newBufSpeed, int newBufPower, int ticks) {
        if (this.criticallyStaggered) {
            return;
        }
        if (newBufSpeed >= 0 && newBufSpeed <= 3) {
            this.bufSpeedGear = newBufSpeed;
        }
        if (newBufPower >= 0 && newBufPower <= 3) {
            this.bufPowerGear = newBufPower;
        }
        this.bufRemTicks = Math.max(1, ticks);
        this.recentCombatTicks = Math.max(this.recentCombatTicks, 40);
    }

    public synchronized void tick(double currentServerTick) {
        double effectiveTick = (showcaseMode != ShowcaseMode.OFF) ? 100.0 : currentServerTick;

        if (showcaseMode == ShowcaseMode.OFF) {
            if (recentCombatTicks > 0) {
                recentCombatTicks--;
            }
            if (shatterPulseTicks > 0) {
                shatterPulseTicks--;
            }
            if (hitstopTicksRemaining > 0) {
                hitstopTicksRemaining--;
            }
            if (lockonTicksRemaining > 0) {
                lockonTicksRemaining--;
                if (lockonTicksRemaining == 0) {
                    lockonTargetUuid = null;
                    hasLockonCoords = false;
                    lockonTotalTicks = 0;
                }
            }
            if (bufRemTicks > 0) {
                bufRemTicks--;
                if (bufRemTicks == 0) {
                    bufSpeedGear = -1;
                    bufPowerGear = -1;
                }
            }
        }

        activeTelegraphs.entrySet().removeIf(e -> e.getValue().cancelled || effectiveTick > e.getValue().activeTick + 2.0);

        Iterator<ForgeSpark> it = sparks.iterator();
        while (it.hasNext()) {
            ForgeSpark s = it.next();
            s.x += s.vx;
            s.y += s.vy;
            s.z += s.vz;
            s.vy -= 0.012f;
            s.vx *= 0.92f;
            s.vz *= 0.92f;
            s.ageTicks += 1.0f;
            if (s.ageTicks >= s.maxLifeTicks) {
                it.remove();
            }
        }

        boolean active = isInCombatState();
        if (showcaseMode == ShowcaseMode.OUT_OF_COMBAT) {
            hudFadeAlpha = 0.0f;
        } else if (showcaseMode != ShowcaseMode.OFF) {
            hudFadeAlpha = 1.0f;
        } else if (active) {
            hudFadeAlpha = Math.min(1.0f, hudFadeAlpha + 0.18f);
        } else {
            hudFadeAlpha = Math.max(0.0f, hudFadeAlpha - 0.05f);
        }
    }

    public synchronized void recordBladeSample(UUID entityId, Vec3f base, Vec3f tip, long tickStamp) {
        if (entityId == null || base == null || tip == null) {
            return;
        }
        Deque<BladeTrailSample> dq = bladeTrails.computeIfAbsent(entityId, k -> new ArrayDeque<>());
        dq.addLast(new BladeTrailSample(base, tip, tickStamp));
        while (dq.size() > 6) {
            dq.removeFirst();
        }
    }

    public synchronized void clearBladeTrail(UUID entityId) {
        if (entityId != null) {
            bladeTrails.remove(entityId);
        }
    }

    public synchronized List<BladeTrailSample> getBladeTrail(UUID entityId) {
        Deque<BladeTrailSample> dq = bladeTrails.get(entityId);
        return dq == null ? List.of() : List.copyOf(dq);
    }

    public synchronized void spawnForgeSparks(float px, float py, float pz, float dx, float dy, float dz, int count, float intensity) {
        float sx = sanitizeCoord(px, 0.0f);
        float sy = sanitizeCoord(py, 0.0f);
        float sz = sanitizeCoord(pz, 0.0f);
        float sdx = sanitizeCoord(dx, 0.0f);
        float sdy = sanitizeCoord(dy, 0.0f);
        float sdz = sanitizeCoord(dz, 0.0f);
        float safeIntensity = sanitizeFinite(intensity, 1.0f);
        float scale = Math.max(0.5f, Math.min(2.0f, safeIntensity));
        int safeCount = Math.max(0, Math.min(160, count));
        for (int i = 0; i < safeCount; i++) {
            double ang = (Math.PI * 2.0 * i) / Math.max(1, safeCount) + (i % 3) * 0.27;
            float speed = (0.045f + (i % 4) * 0.022f) * scale;
            float vx = (float) Math.cos(ang) * speed + sdx * 0.04f;
            float vz = (float) Math.sin(ang) * speed + sdz * 0.04f;
            float vy = 0.03f + ((i % 5) * 0.014f) + sdy * 0.02f;
            sparks.add(new ForgeSpark(sx, sy, sz, vx, vy, vz, 6.0f + (i % 5), (i % 2 == 0)));
        }
        while (sparks.size() > 160) {
            sparks.remove(0);
        }
    }

    public synchronized void setShowcaseMode(ShowcaseMode mode, double px, double py, double pz, float yaw) {
        this.showcaseMode = mode == null ? ShowcaseMode.OFF : mode;
        this.showcasePlayerX = (float) px;
        this.showcasePlayerY = (float) py;
        this.showcasePlayerZ = (float) pz;
        this.showcasePlayerYaw = yaw;
        activeTelegraphs.clear();
        sparks.clear();

        if (this.showcaseMode == ShowcaseMode.OFF) {
            currentPvpInsight = null;
            defenseExhausted = false;
            bufRemTicks = 0;
            bufSpeedGear = -1;
            bufPowerGear = -1;
            return;
        }

        this.hp = 82.0f;
        this.maxHp = 100.0f;
        this.stamina = 70.0f;
        this.maxStamina = 100.0f;
        this.defense = 84.0f;
        this.maxDefense = 100.0f;
        this.stagger = 36.0f;
        this.staggerThresh = 100.0f;
        this.speedGear = 2;
        this.powerGear = 2;
        this.bufSpeedGear = -1;
        this.bufPowerGear = -1;
        this.bufRemTicks = 0;
        this.weaponDrawn = true;
        this.serverInCombat = true;
        this.recentCombatTicks = 200;
        this.defenseExhausted = false;
        this.criticallyStaggered = false;
        this.staminaLocked = false;
        this.hudFadeAlpha = 1.0f;
        this.localPlayerInsightLevel = 3;
        this.currentPvpInsight = null;

        double yawRad = Math.toRadians(-yaw);
        float fwdX = (float) Math.sin(yawRad);
        float fwdZ = (float) Math.cos(yawRad);
        float tx = showcasePlayerX + fwdX * 5.8f;
        float ty = showcasePlayerY;
        float tz = showcasePlayerZ + fwdZ * 5.8f;

        switch (this.showcaseMode) {
            case OUT_OF_COMBAT -> {
                this.weaponDrawn = false;
                this.serverInCombat = false;
                this.recentCombatTicks = 0;
                this.stagger = 0.0f;
                this.hudFadeAlpha = 0.0f;
            }
            case DEFENSE_SHATTER -> {
                this.defense = 0.0f;
                this.defenseExhausted = true;
                this.shatterPulseTicks = 20;
                this.hp = 44.0f;
            }
            case GEAR_BUFFER -> {
                this.speedGear = 2;
                this.powerGear = 1;
                this.bufSpeedGear = 3;
                this.bufPowerGear = 3;
                this.bufRemTicks = 4;
            }
            case TELEGRAPH_UNPARRYABLE -> addShowcaseTelegraph(1001L, CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR, tx, ty, tz, yaw + 180f, 0, false, 55);
            case TELEGRAPH_PARRYABLE -> addShowcaseTelegraph(1002L, CombatChannelConstants.TELEGRAPH_SWEEP_ARC, tx, ty, tz, yaw + 180f, 1, true, 55);
            case TELEGRAPH_HEAVY -> addShowcaseTelegraph(1003L, CombatChannelConstants.TELEGRAPH_CIRCLE_AOE, tx, ty, tz, yaw + 180f, 3, true, 55);
            case TELEGRAPH_EARLY -> addShowcaseTelegraph(1004L, CombatChannelConstants.TELEGRAPH_SWEEP_ARC, tx, ty, tz, yaw + 180f, 1, true, 15);
            case TELEGRAPH_LATE -> addShowcaseTelegraph(1005L, CombatChannelConstants.TELEGRAPH_SWEEP_ARC, tx, ty, tz, yaw + 180f, 1, true, 92);
            case HIGH_INSIGHT -> {
                this.currentPvpInsight = new PvpInsightState(
                        UUID.nameUUIDFromBytes("ShowcaseOpponent".getBytes()),
                        4,
                        true,
                        0.62f,
                        2,
                        true,
                        3,
                        2,
                        true,
                        "CURVED_REND",
                        77L,
                        CombatChannelConstants.CIRCLE_ACTIVE,
                        tx, ty, tz,
                        6.5f,
                        100L
                );
            }
            case IN_COMBAT, V1_MENU -> spawnForgeSparks(
                    showcasePlayerX + fwdX * 1.45f,
                    showcasePlayerY + 1.25f,
                    showcasePlayerZ + fwdZ * 1.45f,
                    fwdX, 0.2f, fwdZ, 12, 1.1f
            );
            case OFF -> {
            }
        }
        recordJudgmentLog("[SHOWCASE] Activated state=" + this.showcaseMode.name());
    }

    private void addShowcaseTelegraph(long id, int shapeType, float tx, float ty, float tz, float facingYaw, int parryTier, boolean parryable, int fillPct) {
        long baseTick = 100L;
        int total = 100;
        long prepStart = baseTick - fillPct;
        long active = prepStart + total;
        activeTelegraphs.put(id, new ActiveTelegraph(new S2cTelegraphEvent(
                JointMotionSchema.SCHEMA_VERSION,
                id,
                this.episodeGenId,
                "SHOWCASE_PATTERN",
                shapeType,
                tx, ty + 0.03f, tz,
                facingYaw,
                shapeType == CombatChannelConstants.TELEGRAPH_CIRCLE_AOE ? 3.5f : 4.8f,
                4.0f,
                155.0f,
                prepStart,
                prepStart,
                active,
                total,
                CombatChannelConstants.PARRY_INFO_TIER,
                parryTier,
                parryable,
                0x07,
                false
        )));
    }

    public synchronized void recordJudgmentLog(String entry) {
        if (entry == null || entry.isBlank()) {
            return;
        }
        localJudgmentLog.addFirst(entry);
        while (localJudgmentLog.size() > 64) {
            localJudgmentLog.removeLast();
        }
    }

    public synchronized List<String> getJudgmentLog() {
        return List.copyOf(localJudgmentLog);
    }

    public synchronized boolean isInCombatState() {
        if (showcaseMode == ShowcaseMode.OUT_OF_COMBAT) {
            return false;
        }
        if (showcaseMode != ShowcaseMode.OFF) {
            return true;
        }
        return weaponDrawn || serverInCombat || recentCombatTicks > 0
                || !activeTelegraphs.isEmpty() || defenseExhausted || stagger > 0.5f;
    }

    public synchronized float getHpRatio() {
        return sanitizeRatio(hp / Math.max(1.0f, maxHp), 0.0f);
    }

    public synchronized float getStaminaRatio() {
        return sanitizeRatio(stamina / Math.max(1.0f, maxStamina), 0.0f);
    }

    public synchronized float getDefenseRatio() {
        return sanitizeRatio(defense / Math.max(1.0f, maxDefense), 0.0f);
    }

    public synchronized float getStaggerRatio() {
        return sanitizeRatio(stagger / Math.max(1.0f, staggerThresh), 0.0f);
    }

    public synchronized boolean isStaminaLocked() {
        return staminaLocked;
    }

    public synchronized boolean isSkillWindowOpen() {
        return skillWindowOpen;
    }

    public synchronized int getSpeedGear() {
        return speedGear;
    }

    public synchronized int getPowerGear() {
        return powerGear;
    }

    public synchronized int getBufSpeedGear() {
        return bufSpeedGear;
    }

    public synchronized int getBufPowerGear() {
        return bufPowerGear;
    }

    public synchronized int getBufRemTicks() {
        return bufRemTicks;
    }

    public synchronized boolean isWeaponDrawn() {
        return weaponDrawn;
    }

    public synchronized boolean isDefenseExhausted() {
        return defenseExhausted;
    }

    public synchronized boolean isCriticallyStaggered() {
        return criticallyStaggered;
    }

    public synchronized float getHudFadeAlpha() {
        return hudFadeAlpha;
    }

    public synchronized long getEpisodeGenId() {
        return episodeGenId;
    }

    public synchronized float getEngagementAgi() {
        return engagementAgi;
    }

    public synchronized float getCtrlEffective() {
        return ctrlEffective;
    }

    public synchronized int getHitstopTicksRemaining() {
        return hitstopTicksRemaining;
    }

    public synchronized UUID getLockonTargetUuid() {
        return lockonTargetUuid;
    }

    public synchronized boolean hasLockonCoords() {
        return hasLockonCoords;
    }

    public synchronized float getLockonTargetX() {
        return lockonTargetX;
    }

    public synchronized float getLockonTargetY() {
        return lockonTargetY;
    }

    public synchronized float getLockonTargetZ() {
        return lockonTargetZ;
    }

    public synchronized int getLockonTicksRemaining() {
        return lockonTicksRemaining;
    }

    public synchronized int getLockonTotalTicks() {
        return lockonTotalTicks;
    }

    public synchronized int getLocalPlayerInsightLevel() {
        return localPlayerInsightLevel;
    }

    public synchronized void setLocalPlayerInsightLevel(int level) {
        this.localPlayerInsightLevel = Math.max(1, Math.min(3, level));
    }

    public synchronized PvpInsightState getCurrentPvpInsight() {
        return currentPvpInsight;
    }

    public Collection<ActiveTelegraph> getActiveTelegraphs() {
        return activeTelegraphs.values();
    }

    public synchronized List<ForgeSpark> getSparksSnapshot() {
        return List.copyOf(sparks);
    }

    public synchronized ShowcaseMode getShowcaseMode() {
        return showcaseMode;
    }

    public synchronized float getShowcasePlayerX() {
        return showcasePlayerX;
    }

    public synchronized float getShowcasePlayerY() {
        return showcasePlayerY;
    }

    public synchronized float getShowcasePlayerZ() {
        return showcasePlayerZ;
    }

    public synchronized float getShowcasePlayerYaw() {
        return showcasePlayerYaw;
    }

    private static int clampGear(int g) {
        return Math.max(0, Math.min(3, g));
    }

    private static float sanitizeFinite(float v, float fallback) {
        return Float.isFinite(v) ? v : fallback;
    }

    private static float sanitizeNonNeg(float v, float minVal, float fallback) {
        return Float.isFinite(v) ? Math.max(minVal, v) : fallback;
    }

    private static float sanitizeRatio(float v, float fallback) {
        return Float.isFinite(v) ? Math.max(0.0f, Math.min(1.0f, v)) : fallback;
    }

    private static float sanitizeCoord(float v, float fallback) {
        return Float.isFinite(v) ? v : fallback;
    }
}
