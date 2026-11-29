package com.isekai.rpg.combat.pvp;

import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.rpg.combat.CombatStateService.CombatMode;
import com.isekai.rpg.combat.DirectDamageRouter;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.defense.VitalZoneResolver;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.movement.CombatMovementState;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService.NpcCombatStats;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.entity.StarterZoneEntityTagger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Husk;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure-Java + Paper adapter Server-Controlled Articulated Humanoid PvP Opponent Service (E1).
 *
 * Guarantees:
 * - Zero players/<bot-uuid>.yml creation (uses CombatStatService.registerNpcStatSheet + TargetDefenseRegistry + StaggerService)
 * - Exact same player combat/movement/gear/sweep/clash/defense/stagger pipeline via C2sInputFrame -> CombatEngineService
 * - ZERO fake scheduled direct-damage shortcuts
 * - Supports PRIMARY, THIRD_PARTY, and arbitrary humanoid bots with single-shot & repeatable scripted sequences
 */
public final class HumanoidPvpOpponentService implements DirectDamageRouter.NonPlayerHpHandler {

    public static final String ENTITY_KEY_HUMANOID_OPPONENT = "TRIAL_HUMANOID_OPPONENT";

    public enum ScriptActionType {
        WAIT,
        DRAW_WEAPON,
        SHEATHE_WEAPON,
        SET_GEARS,
        SLASH,
        FAST_THRUST,
        SKILL,
        DEFLECT_BACK,
        ROLL,
        DASH,
        JUMP,
        MOVE_TO,
        JOIN_CIRCLE,
        LEAVE_CIRCLE,
        AMBUSH_STRIKE
    }

    public record ScriptedStep(
            ScriptActionType actionType,
            int durationTicks,
            int moveMask,
            int dashDir,
            int jumpHoldTicks,
            int speedGear,
            int powerGear,
            int skillGestureDir,
            float curveYaw,
            float curvePitch,
            double targetX,
            double targetZ,
            long circleId,
            UUID targetEntityId
    ) {
        public static ScriptedStep waitTicks(int ticks) {
            return new ScriptedStep(ScriptActionType.WAIT, Math.max(1, ticks), 0, 0, 0, -1, -1, 0, 0f, 0f, 0, 0, 0L, null);
        }

        public static ScriptedStep setGears(int speedGear, int powerGear) {
            return new ScriptedStep(ScriptActionType.SET_GEARS, 1, 0, 0, 0, speedGear, powerGear, 0, 0f, 0f, 0, 0, 0L, null);
        }

        public static ScriptedStep slash(int moveMask, float curveYaw, float curvePitch) {
            return new ScriptedStep(ScriptActionType.SLASH, 1, moveMask, 0, 0, -1, -1, 0, curveYaw, curvePitch, 0, 0, 0L, null);
        }

        public static ScriptedStep fastThrust(int moveMask) {
            return new ScriptedStep(ScriptActionType.FAST_THRUST, 1, moveMask, 0, 0, -1, -1, 0, 0f, 0f, 0, 0, 0L, null);
        }

        public static ScriptedStep skill(int gestureDir, float curveYaw) {
            return new ScriptedStep(ScriptActionType.SKILL, 1, 0, 0, 0, -1, -1, gestureDir, curveYaw, 0f, 0, 0, 0L, null);
        }

        public static ScriptedStep deflectBack(int downshiftToPowerTier) {
            return new ScriptedStep(ScriptActionType.DEFLECT_BACK, 1, CombatChannelConstants.MOVE_MASK_BACK,
                    0, 0, -1, downshiftToPowerTier, 0, 0f, 0f, 0, 0, 0L, null);
        }

        public static ScriptedStep roll(int moveMask) {
            return new ScriptedStep(ScriptActionType.ROLL, 1, moveMask, 0, 0, -1, -1, 0, 0f, 0f, 0, 0, 0L, null);
        }

        public static ScriptedStep dash(int dashDir, int moveMask) {
            return new ScriptedStep(ScriptActionType.DASH, 1, moveMask, dashDir, 0, -1, -1, 0, 0f, 0f, 0, 0, 0L, null);
        }

        public static ScriptedStep moveTo(double tx, double tz, int ticks) {
            return new ScriptedStep(ScriptActionType.MOVE_TO, Math.max(1, ticks), CombatChannelConstants.MOVE_MASK_FORWARD,
                    0, 0, -1, -1, 0, 0f, 0f, tx, tz, 0L, null);
        }

        public static ScriptedStep joinCircle(long circleId) {
            return new ScriptedStep(ScriptActionType.JOIN_CIRCLE, 1, 0, 0, 0, -1, -1, 0, 0f, 0f, 0, 0, circleId, null);
        }

        public static ScriptedStep leaveCircle() {
            return new ScriptedStep(ScriptActionType.LEAVE_CIRCLE, 1, 0, 0, 0, -1, -1, 0, 0f, 0f, 0, 0, 0L, null);
        }

        public static ScriptedStep ambushStrike(UUID targetId) {
            return new ScriptedStep(ScriptActionType.AMBUSH_STRIKE, 1, 0, 0, 0, -1, -1, 0, 0f, 0f, 0, 0, 0L, targetId);
        }
    }

    public enum ReactivePolicy {
        NONE,
        COUNTER_SLASH,
        DEFLECT_BACK
    }

    public static final class HumanoidOpponentConfig {
        private final UUID opponentId;
        private final String role;
        private final String displayName;
        private final double startX;
        private final double startY;
        private final double startZ;
        private final float startYaw;
        private final float startPitch;
        private final NpcCombatStats stats;
        private final ArmorGrade armorGrade;
        private final boolean hasDefensePool;
        private final double maxDefense;
        private final double shellHardness;
        private final int exposedVitalMask;
        private final double staggerResistance;
        private final double staggerThreshold;
        private final UUID partyId;
        private final int partySize;
        private final ReactivePolicy reactivePolicy;

        public HumanoidOpponentConfig(
                UUID opponentId,
                String role,
                String displayName,
                double startX,
                double startY,
                double startZ,
                float startYaw,
                float startPitch,
                NpcCombatStats stats,
                ArmorGrade armorGrade,
                boolean hasDefensePool,
                double maxDefense,
                double shellHardness,
                int exposedVitalMask,
                double staggerResistance,
                double staggerThreshold,
                UUID partyId,
                int partySize,
                ReactivePolicy reactivePolicy
        ) {
            this.opponentId = opponentId != null ? opponentId : UUID.randomUUID();
            this.role = (role == null || role.isBlank()) ? "PRIMARY" : role.trim();
            this.displayName = (displayName == null || displayName.isBlank()) ? ("훈련 상대 (" + this.role + ")") : displayName;
            this.startX = startX;
            this.startY = startY;
            this.startZ = startZ;
            this.startYaw = startYaw;
            this.startPitch = startPitch;
            this.stats = stats != null ? stats : new NpcCombatStats();
            this.armorGrade = armorGrade != null ? armorGrade : ArmorGrade.LIGHT;
            this.hasDefensePool = hasDefensePool;
            this.maxDefense = maxDefense > 0.0 ? maxDefense : 50.0;
            this.shellHardness = Math.max(0.0, Math.min(0.85, shellHardness));
            this.exposedVitalMask = exposedVitalMask;
            this.staggerResistance = staggerResistance > 0.0 ? staggerResistance : 1.0;
            this.staggerThreshold = staggerThreshold > 0.0 ? staggerThreshold : CombatBalanceConfig.STAGGER_THRESHOLD_BASE;
            this.partyId = partyId;
            this.partySize = Math.max(1, partySize);
            this.reactivePolicy = reactivePolicy != null ? reactivePolicy : ReactivePolicy.NONE;
        }

        public static HumanoidOpponentConfig basicPrimary(UUID id, double x, double y, double z, float yaw) {
            return new HumanoidOpponentConfig(
                    id, "PRIMARY", "인간형 대련 상대", x, y, z, yaw, 0f,
                    new NpcCombatStats(), ArmorGrade.LIGHT, true, 50.0, 0.10,
                    VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO,
                    1.0, CombatBalanceConfig.STAGGER_THRESHOLD_BASE, null, 1, ReactivePolicy.NONE
            );
        }

        public UUID opponentId() { return opponentId; }
        public String role() { return role; }
        public String displayName() { return displayName; }
        public double startX() { return startX; }
        public double startY() { return startY; }
        public double startZ() { return startZ; }
        public float startYaw() { return startYaw; }
        public float startPitch() { return startPitch; }
        public NpcCombatStats stats() { return stats; }
        public ArmorGrade armorGrade() { return armorGrade; }
        public boolean hasDefensePool() { return hasDefensePool; }
        public double maxDefense() { return maxDefense; }
        public double shellHardness() { return shellHardness; }
        public int exposedVitalMask() { return exposedVitalMask; }
        public double staggerResistance() { return staggerResistance; }
        public double staggerThreshold() { return staggerThreshold; }
        public UUID partyId() { return partyId; }
        public int partySize() { return partySize; }
        public ReactivePolicy reactivePolicy() { return reactivePolicy; }
    }

    public static final class HumanoidOpponentState {
        private final HumanoidOpponentConfig config;
        private final AtomicInteger inputSeq = new AtomicInteger(0);
        private final Deque<ScriptedStep> activeQueue = new ArrayDeque<>();
        private List<ScriptedStep> templateSequence = List.of();
        private boolean repeatableSequence;
        private int remainingStepTicks;
        private ScriptedStep currentStep;

        private double x;
        private double y;
        private double z;
        private float yaw;
        private float pitch;
        private double currentHp;
        private final double maxHp;
        private boolean alive = true;
        private UUID focusTargetId;
        private long lastReactiveTick = -100L;

        HumanoidOpponentState(HumanoidOpponentConfig config) {
            this.config = config;
            this.x = config.startX();
            this.y = config.startY();
            this.z = config.startZ();
            this.yaw = config.startYaw();
            this.pitch = config.startPitch();
            double vit = config.stats().vit();
            double bonus = Math.min(20.0, Math.max(0.0, (vit - 10.0) * 0.4));
            this.maxHp = Math.min(PlayerRpgProfile.HUMAN_HP_CAP, PlayerRpgProfile.HUMAN_HP_BASE + bonus);
            this.currentHp = this.maxHp;
        }

        public HumanoidOpponentConfig config() { return config; }
        public UUID opponentId() { return config.opponentId(); }
        public String role() { return config.role(); }
        public double x() { return x; }
        public double y() { return y; }
        public double z() { return z; }
        public float yaw() { return yaw; }
        public float pitch() { return pitch; }
        public double currentHp() { return currentHp; }
        public double maxHp() { return maxHp; }
        public boolean alive() { return alive; }
        public UUID focusTargetId() { return focusTargetId; }
        public void setFocusTargetId(UUID targetId) { this.focusTargetId = targetId; }

        public void setPosition(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public void setRotation(float yaw, float pitch) {
            this.yaw = yaw;
            this.pitch = pitch;
        }

        public void resetHp() {
            this.currentHp = this.maxHp;
            this.alive = true;
        }
    }

    private final CombatEngineService engine;
    private final CombatCircleService circleService;
    private final Map<UUID, HumanoidOpponentState> opponents = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> paperEntityToOpponent = new ConcurrentHashMap<>();
    private volatile Plugin plugin;

    public HumanoidPvpOpponentService(CombatEngineService engine, CombatCircleService circleService) {
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        this.circleService = Objects.requireNonNull(circleService, "circleService must not be null");
    }

    public void attachPlugin(Plugin plugin) {
        this.plugin = plugin;
    }

    public boolean hasOpponent(UUID id) {
        return id != null && opponents.containsKey(id);
    }

    public boolean isOpponentAlive(UUID id) {
        HumanoidOpponentState st = id == null ? null : opponents.get(id);
        return st != null && st.alive();
    }

    public HumanoidOpponentState getOpponent(UUID id) {
        return id == null ? null : opponents.get(id);
    }

    public List<HumanoidOpponentState> allOpponents() {
        return List.copyOf(opponents.values());
    }

    public HumanoidOpponentState spawnHeadless(HumanoidOpponentConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        UUID id = config.opponentId();
        despawn(id);

        HumanoidOpponentState state = new HumanoidOpponentState(config);
        opponents.put(id, state);
        registerIntoCombatServices(state);
        return state;
    }

    public HumanoidOpponentState spawnInPaper(World world, HumanoidOpponentConfig config) {
        Objects.requireNonNull(world, "world must not be null");
        Objects.requireNonNull(config, "config must not be null");
        if (Bukkit.getServer() == null) {
            return spawnHeadless(config);
        }
        despawn(config.opponentId());
        Location loc = new Location(world, config.startX(), config.startY(), config.startZ(), config.startYaw(), config.startPitch());
        Husk husk = world.spawn(loc, Husk.class, mob -> {
            mob.setAdult();
            mob.setShouldBurnInDay(false);
            mob.setSilent(true);
            mob.setPersistent(false);
            mob.setRemoveWhenFarAway(false);
            mob.customName(Component.text(config.displayName()));
            mob.setCustomNameVisible(true);
            StarterZoneEntityTagger.tagCustomEntity(mob, ENTITY_KEY_HUMANOID_OPPONENT);
            mob.getPersistentDataContainer().set(
                    ArmorGradeResolver.KEY_ARMOR_GRADE,
                    PersistentDataType.STRING,
                    config.armorGrade().name()
            );
            AttributeInstance kbAttr = mob.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (kbAttr != null) {
                kbAttr.setBaseValue(0.0);
            }
            Plugin active = this.plugin;
            if (active != null) {
                active.getServer().getMobGoals().removeAllGoals(mob);
            }
            EntityEquipment eq = mob.getEquipment();
            if (eq != null) {
                eq.setItemInMainHand(new ItemStack(Material.IRON_SWORD));
            }
        });

        UUID entityId = husk.getUniqueId();
        HumanoidOpponentConfig boundCfg = new HumanoidOpponentConfig(
                entityId, config.role(), config.displayName(),
                config.startX(), config.startY(), config.startZ(),
                config.startYaw(), config.startPitch(),
                config.stats(), config.armorGrade(), config.hasDefensePool(),
                config.maxDefense(), config.shellHardness(), config.exposedVitalMask(),
                config.staggerResistance(), config.staggerThreshold(),
                config.partyId(), config.partySize(), config.reactivePolicy()
        );
        HumanoidOpponentState state = new HumanoidOpponentState(boundCfg);
        AttributeInstance maxHpAttr = husk.getAttribute(Attribute.MAX_HEALTH);
        if (maxHpAttr != null) {
            maxHpAttr.setBaseValue(state.maxHp());
        }
        husk.setHealth(state.currentHp());

        opponents.put(entityId, state);
        paperEntityToOpponent.put(entityId, entityId);
        registerIntoCombatServices(state);
        return state;
    }

    private void registerIntoCombatServices(HumanoidOpponentState state) {
        UUID id = state.opponentId();
        HumanoidOpponentConfig cfg = state.config();
        engine.statService().registerNpcStatSheet(id, cfg.stats());
        TargetDefenseRegistry reg = engine.targetDefenseRegistry();
        if (reg != null) {
            if (cfg.hasDefensePool()) {
                reg.register(new TargetCombatProfile(
                        id, true, cfg.maxDefense(), cfg.maxDefense(),
                        cfg.armorGrade(), cfg.shellHardness(), cfg.exposedVitalMask(), cfg.staggerResistance()
                ));
            } else {
                reg.register(TargetCombatProfile.softDirectHp(id));
            }
        }
        StaggerService stagger = engine.staggerService();
        if (stagger != null) {
            stagger.setThreshold(id, cfg.staggerThreshold());
        }
        engine.setEntitySkeletonType(id, SkeletonType.HUMANOID_OPPONENT);
        engine.combatStateService().setMode(id, CombatMode.DRAWN);
        engine.setBodyYaw(id, cfg.startYaw());
        circleService.setPartyInfo(id, cfg.partyId(), cfg.partySize());
        circleService.recordCombatantPosition(id, state.x(), state.y(), state.z());
    }

    public void setScriptedSequence(UUID opponentId, List<ScriptedStep> steps, boolean repeatable) {
        HumanoidOpponentState st = opponentId == null ? null : opponents.get(opponentId);
        if (st == null) {
            return;
        }
        st.templateSequence = steps != null ? List.copyOf(steps) : List.of();
        st.repeatableSequence = repeatable;
        st.activeQueue.clear();
        st.activeQueue.addAll(st.templateSequence);
        st.currentStep = null;
        st.remainingStepTicks = 0;
    }

    public void enqueueSingleStep(UUID opponentId, ScriptedStep step) {
        HumanoidOpponentState st = opponentId == null ? null : opponents.get(opponentId);
        if (st != null && step != null) {
            st.activeQueue.addLast(step);
        }
    }

    public void despawn(UUID opponentId) {
        if (opponentId == null) {
            return;
        }
        HumanoidOpponentState removed = opponents.remove(opponentId);
        paperEntityToOpponent.remove(opponentId);
        if (removed != null) {
            circleService.unregisterCombatant(opponentId);
            engine.statService().unregisterNpcStatSheet(opponentId);
            engine.onPlayerDisconnect(opponentId);
        }
        if (Bukkit.getServer() != null) {
            Entity e = Bukkit.getEntity(opponentId);
            if (e != null && e.isValid()) {
                e.remove();
            }
        }
    }

    public void despawnAll() {
        for (UUID id : new ArrayList<>(opponents.keySet())) {
            despawn(id);
        }
    }

    @Override
    public double[] applyHpDamage(UUID targetId, double hpDamage) {
        HumanoidOpponentState st = targetId == null ? null : opponents.get(targetId);
        if (st == null) {
            return null;
        }
        double hpPre = st.currentHp;
        double safeDmg = Double.isFinite(hpDamage) && hpDamage > 0.0 ? hpDamage : 0.0;
        st.currentHp = Math.max(0.0, st.currentHp - safeDmg);
        boolean lethal = st.currentHp <= 0.0;
        if (lethal) {
            st.alive = false;
        }
        return new double[]{hpPre, st.currentHp, lethal ? 1.0 : 0.0};
    }

    @Override
    public double getHp(UUID targetId) {
        HumanoidOpponentState st = targetId == null ? null : opponents.get(targetId);
        return st != null ? st.currentHp : -1.0;
    }

    public double[] getHpAndMaxForInsight(UUID targetId) {
        HumanoidOpponentState st = targetId == null ? null : opponents.get(targetId);
        return st != null ? new double[]{st.currentHp, st.maxHp} : null;
    }

    /**
     * Syncs all alive bots' live Paper locations into HumanoidOpponentState and CombatCircleService
     * (marking dead/invalid Paper entities as dead) prior to circleSvc.tick.
     */
    public void syncAllPaperPositions() {
        for (HumanoidOpponentState st : new ArrayList<>(opponents.values())) {
            if (!st.alive()) {
                continue;
            }
            UUID botId = st.opponentId();
            LivingEntity paperMob = resolveLivePaperEntity(botId);
            if (paperMob != null) {
                if (paperMob.isDead() || !paperMob.isValid()) {
                    st.alive = false;
                    continue;
                }
                Location l = paperMob.getLocation();
                st.setPosition(l.getX(), l.getY(), l.getZ());
            }
            circleService.recordCombatantPosition(botId, st.x(), st.y(), st.z());
        }
    }

    /**
     * Advances scripted/reactive inputs, engine entity state, and movement for all live bots
     * without stepping weapon sweeps (used when caller separates circle tick / pose assembly / sweeps).
     */
    public void tickInputsAndMovementOnly(long serverTick, long episodeGenId) {
        for (HumanoidOpponentState st : new ArrayList<>(opponents.values())) {
            if (!st.alive()) {
                continue;
            }
            UUID botId = st.opponentId();
            LivingEntity paperMob = resolveLivePaperEntity(botId);
            if (paperMob != null) {
                if (paperMob.isDead() || !paperMob.isValid()) {
                    st.alive = false;
                    continue;
                }
                Location l = paperMob.getLocation();
                st.setPosition(l.getX(), l.getY(), l.getZ());
                circleService.recordCombatantPosition(botId, st.x(), st.y(), st.z());
            }

            C2sInputFrame frame = nextInputFrame(st, serverTick, episodeGenId);
            if (frame != null) {
                engine.processInputFrame(botId, frame, serverTick, episodeGenId);
            }
            engine.tickEntityState(botId, serverTick, episodeGenId, st.yaw());
            applyBotMovement(st, paperMob);
            circleService.recordCombatantPosition(botId, st.x(), st.y(), st.z());
        }
    }

    /**
     * Steps active weapon sweeps for all alive bots.
     */
    public List<SweepTickEvent> stepAllSweeps(
            long serverTick,
            Map<UUID, List<ArticulatedTargetVolume>> externalTargetsByBot
    ) {
        List<SweepTickEvent> allEvents = new ArrayList<>();
        for (HumanoidOpponentState st : new ArrayList<>(opponents.values())) {
            if (!st.alive()) {
                continue;
            }
            UUID botId = st.opponentId();
            List<ArticulatedTargetVolume> targets = externalTargetsByBot != null
                    ? externalTargetsByBot.getOrDefault(botId, List.of())
                    : List.of();
            if (engine.getActiveAttack(botId) != null) {
                List<SweepTickEvent> evs = engine.stepActiveAttackSweep(
                        botId, SkeletonType.HUMANOID_OPPONENT,
                        serverTick, st.x(), st.y(), st.z(), st.yaw(), st.pitch(),
                        targets, Integer.MAX_VALUE, null
                );
                allEvents.addAll(evs);
            }
        }
        return allEvents;
    }

    /**
     * Advances all active humanoid opponents by 1 server tick (20 TPS) using the exact
     * C2sInputFrame -> CombatEngineService.processInputFrame -> tickEntityState -> stepActiveAttackSweep pipeline.
     */
    public List<SweepTickEvent> tickAll(
            long serverTick,
            long episodeGenId,
            Map<UUID, List<ArticulatedTargetVolume>> externalTargetsByBot
    ) {
        tickInputsAndMovementOnly(serverTick, episodeGenId);
        return stepAllSweeps(serverTick, externalTargetsByBot);
    }

    private C2sInputFrame nextInputFrame(HumanoidOpponentState st, long tick, long episodeGenId) {
        UUID botId = st.opponentId();
        if (st.currentStep == null || st.remainingStepTicks <= 0) {
            if (st.activeQueue.isEmpty() && st.repeatableSequence && !st.templateSequence.isEmpty()) {
                st.activeQueue.addAll(st.templateSequence);
            }
            st.currentStep = st.activeQueue.pollFirst();
            st.remainingStepTicks = st.currentStep != null ? st.currentStep.durationTicks() : 0;
        }

        ScriptedStep step = st.currentStep;
        if (step == null) {
            return maybeReactiveFrame(st, tick, episodeGenId);
        }
        boolean firstTickOfStep = (st.remainingStepTicks == step.durationTicks());
        st.remainingStepTicks--;
        if (st.remainingStepTicks <= 0) {
            st.currentStep = null;
        }

        int moveMask = step.moveMask();
        int dashDir = 0;
        int jumpHold = 0;
        int speedCmd = 0;
        int powerCmd = 0;
        int action = CombatChannelConstants.ACTION_NONE;
        float dYaw = 0f;
        float dPitch = 0f;
        int gestureDir = 0;
        int flags = 0;

        switch (step.actionType()) {
            case WAIT -> {
            }
            case DRAW_WEAPON -> flags |= CombatChannelConstants.IN_FLAG_DRAW;
            case SHEATHE_WEAPON -> flags |= CombatChannelConstants.IN_FLAG_SHEATHE;
            case SET_GEARS -> {
                GearStaminaState gear = engine.gearService().get(botId);
                int curS = gear != null ? gear.speedGear() : 0;
                int curP = gear != null ? gear.powerGear() : 0;
                if (step.speedGear() >= 0) speedCmd = step.speedGear() - curS;
                if (step.powerGear() >= 0) powerCmd = step.powerGear() - curP;
            }
            case SLASH -> {
                if (firstTickOfStep) {
                    action = CombatChannelConstants.ACTION_SLASH;
                    dYaw = step.curveYaw();
                    dPitch = step.curvePitch();
                }
            }
            case FAST_THRUST -> {
                if (firstTickOfStep) {
                    action = CombatChannelConstants.ACTION_THRUST;
                }
            }
            case SKILL -> {
                if (firstTickOfStep) {
                    action = CombatChannelConstants.ACTION_SKILL;
                    gestureDir = step.skillGestureDir();
                    dYaw = step.curveYaw();
                }
            }
            case DEFLECT_BACK -> {
                // Downshift power gear + back input + DEFLECT_BACK action
                flags |= CombatChannelConstants.IN_FLAG_BACK_INPUT;
                moveMask |= CombatChannelConstants.MOVE_MASK_BACK;
                GearStaminaState gear = engine.gearService().get(botId);
                int curP = gear != null ? gear.powerGear() : 0;
                int targetP = step.powerGear() >= 0 ? step.powerGear() : Math.max(0, curP - 1);
                if (curP > targetP) {
                    powerCmd = targetP - curP;
                }
                if (firstTickOfStep) {
                    action = CombatChannelConstants.ACTION_DEFLECT_BACK;
                }
            }
            case ROLL -> {
                if (firstTickOfStep) {
                    action = CombatChannelConstants.ACTION_ROLL;
                    flags |= CombatChannelConstants.IN_FLAG_ROLL;
                }
            }
            case DASH -> {
                if (firstTickOfStep) {
                    dashDir = step.dashDir() != 0 ? step.dashDir() : CombatChannelConstants.DASH_FORWARD;
                }
            }
            case JUMP -> {
                if (firstTickOfStep) {
                    moveMask |= CombatChannelConstants.MOVE_MASK_JUMP;
                    flags |= CombatChannelConstants.IN_FLAG_JUMP;
                    jumpHold = Math.max(1, step.jumpHoldTicks());
                }
            }
            case MOVE_TO -> {
                double dx = step.targetX() - st.x();
                double dz = step.targetZ() - st.z();
                double dist = Math.hypot(dx, dz);
                if (dist > 0.15) {
                    float yawTo = (float) Math.toDegrees(Math.atan2(-dx, dz));
                    st.setRotation(yawTo, st.pitch());
                    double stepDist = Math.min(dist, 0.25);
                    st.setPosition(st.x() + (dx / dist) * stepDist, st.y(), st.z() + (dz / dist) * stepDist);
                    moveMask |= CombatChannelConstants.MOVE_MASK_FORWARD;
                } else {
                    st.remainingStepTicks = 0;
                    st.currentStep = null;
                }
            }
            case JOIN_CIRCLE -> {
                if (firstTickOfStep) {
                    circleService.tryJoinCircle(botId, step.circleId(), tick);
                }
            }
            case LEAVE_CIRCLE -> {
                if (firstTickOfStep) {
                    circleService.leaveCircle(botId, tick);
                }
            }
            case AMBUSH_STRIKE -> {
                if (firstTickOfStep) {
                    if (step.targetEntityId() != null) {
                        st.setFocusTargetId(step.targetEntityId());
                    }
                    action = CombatChannelConstants.ACTION_SLASH;
                }
            }
        }

        // If bot already has an active skill awaiting gesture and step specifies gestureDir, send curve
        ActiveAttackState active = engine.getActiveAttack(botId);
        if (active != null && active.awaitingGesture() && step.actionType() == ScriptActionType.SKILL) {
            gestureDir = step.skillGestureDir();
            dYaw = step.curveYaw();
        }

        return new C2sInputFrame(
                1,
                st.inputSeq.incrementAndGet(),
                tick,
                tick,
                episodeGenId,
                moveMask,
                dashDir,
                jumpHold,
                speedCmd,
                powerCmd,
                action,
                dYaw,
                dPitch,
                gestureDir,
                flags,
                0
        );
    }

    private C2sInputFrame maybeReactiveFrame(HumanoidOpponentState st, long tick, long episodeGenId) {
        if (st.config().reactivePolicy() == ReactivePolicy.NONE || tick - st.lastReactiveTick < 8L) {
            return null;
        }
        UUID targetId = st.focusTargetId();
        if (targetId == null) {
            PvpCircleState circle = circleService.getActiveCircleFor(st.opponentId());
            if (circle != null) {
                for (UUID m : circle.participantsView()) {
                    if (!m.equals(st.opponentId())) {
                        targetId = m;
                        break;
                    }
                }
            }
        }
        if (targetId == null) {
            return null;
        }
        ActiveAttackState oppAtk = engine.getActiveAttack(targetId);
        if (oppAtk == null) {
            return null;
        }
        st.lastReactiveTick = tick;
        if (st.config().reactivePolicy() == ReactivePolicy.DEFLECT_BACK) {
            return new C2sInputFrame(
                    1, st.inputSeq.incrementAndGet(), tick, tick, episodeGenId,
                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -1,
                    CombatChannelConstants.ACTION_DEFLECT_BACK, 0f, 0f, 0,
                    CombatChannelConstants.IN_FLAG_BACK_INPUT, 0
            );
        }
        return new C2sInputFrame(
                1, st.inputSeq.incrementAndGet(), tick, tick, episodeGenId,
                0, 0, 0, 0, 0,
                CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
        );
    }

    private void applyBotMovement(HumanoidOpponentState st, LivingEntity paperMob) {
        UUID botId = st.opponentId();
        CombatMovementState.PaperImpulse impulse = engine.movementService().consumePendingPaperImpulse(botId);
        if (paperMob != null) {
            paperMob.setRotation(st.yaw(), st.pitch());
            if (impulse != null) {
                paperMob.setVelocity(new Vector(
                        impulse.vx(),
                        Math.max(paperMob.getVelocity().getY(), impulse.vy()),
                        impulse.vz()
                ));
            }
            Location cur = paperMob.getLocation();
            if (Math.hypot(st.x() - cur.getX(), st.z() - cur.getZ()) > 0.05 && impulse == null) {
                paperMob.teleport(new Location(cur.getWorld(), st.x(), st.y(), st.z(), st.yaw(), st.pitch()));
            }
        } else if (impulse != null) {
            st.setPosition(st.x() + impulse.vx(), st.y() + Math.max(0.0, impulse.vy()), st.z() + impulse.vz());
        }
    }

    private LivingEntity resolveLivePaperEntity(UUID botId) {
        if (Bukkit.getServer() == null || !paperEntityToOpponent.containsKey(botId)) {
            return null;
        }
        Entity e = Bukkit.getEntity(botId);
        return e instanceof LivingEntity le ? le : null;
    }

    public void teleportOpponent(UUID id, double x, double y, double z) {
        HumanoidOpponentState st = id == null ? null : opponents.get(id);
        if (st != null) {
            st.setPosition(x, y, z);
            engine.recordWorldPosition(id, x, y, z);
            LivingEntity paperMob = resolveLivePaperEntity(id);
            if (paperMob != null) {
                Location cur = paperMob.getLocation();
                World world = paperMob.getWorld() != null ? paperMob.getWorld() : (cur != null ? cur.getWorld() : null);
                float yaw = cur != null ? cur.getYaw() : st.yaw();
                float pitch = cur != null ? cur.getPitch() : st.pitch();
                paperMob.teleport(new Location(world, x, y, z, yaw, pitch));
            }
        }
    }

    public void onAutoDodged(UUID botId, double nx, double ny, double nz) {
        HumanoidOpponentState st = botId == null ? null : opponents.get(botId);
        if (st != null) {
            st.setPosition(nx, ny, nz);
            LivingEntity paperMob = resolveLivePaperEntity(botId);
            if (paperMob != null) {
                Location cur = paperMob.getLocation();
                paperMob.teleport(new Location(cur.getWorld(), nx, ny, nz, st.yaw(), st.pitch()));
            }
        }
    }

    public void onEpisodeReset() {
        despawnAll();
    }

    public List<ArticulatedTargetVolume> buildHeadlessTargetsFor(UUID attackerId, long serverTick) {
        List<ArticulatedTargetVolume> list = new ArrayList<>();
        for (HumanoidOpponentState st : opponents.values()) {
            UUID tid = st.opponentId();
            if (!st.alive() || tid.equals(attackerId)) {
                continue;
            }
            list.add(buildArticulatedTarget(tid, SkeletonType.HUMANOID_OPPONENT,
                    st.config().armorGrade(), st.config().hasDefensePool(),
                    st.x(), st.y(), st.z(), st.yaw(), st.pitch(), serverTick));
        }
        return list;
    }

    public ArticulatedTargetVolume buildArticulatedTarget(
            UUID targetId,
            SkeletonType skel,
            ArmorGrade grade,
            boolean hasDefensePool,
            double x, double y, double z,
            float yaw, float pitch,
            long serverTick
    ) {
        ActiveAttackState oppAtk = engine.getActiveAttack(targetId);
        if (oppAtk != null) {
            var oppPhase = com.isekai.combat.shared.joint.JointPoseEvaluator.phaseForClip(oppAtk.clipId(), oppAtk.clipTick());
            boolean oppBladeActive = oppPhase == com.isekai.combat.shared.joint.MotionPhase.ACTIVE && !oppAtk.awaitingGesture();
            var oppPose = com.isekai.combat.shared.joint.JointPoseEvaluator.evaluate(
                    skel, oppAtk.clipId(), oppPhase, oppAtk.clipTick(), serverTick,
                    x, y, z, yaw, pitch,
                    oppAtk.curveYaw(), oppAtk.curvePitch(),
                    oppAtk.pelvisOverride(), oppAtk.wristOverride()
            );
            var currBase = oppPose.bladeBase();
            var currTip = oppPose.bladeTip();
            var prevBase = oppAtk.prevBase() != null ? oppAtk.prevBase() : currBase;
            var prevTip = oppAtk.prevTip() != null ? oppAtk.prevTip() : currTip;
            return ArticulatedTargetVolume.fromPoseSample(
                    targetId, oppPose, grade, hasDefensePool,
                    oppBladeActive, oppAtk.attackId(),
                    prevBase, prevTip, currBase, currTip,
                    oppAtk.snapshotPowerGear(), oppAtk.isBackInput()
            );
        }
        return ArticulatedTargetVolume.fromFallbackAabb(targetId, skel, grade, hasDefensePool, x, y, z, 0.30f, 1.80f);
    }
}
