package com.isekai.rpg.entity;

import com.destroystokyo.paper.entity.Pathfinder;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.pve.AutoDodgeService;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pve.GolemCombatService.ActiveGolemPatternAttack;
import com.isekai.rpg.combat.pve.GolemCombatService.GolemSkillEvadeResult;
import com.isekai.rpg.combat.pve.PaperTerrainSafetyProbe;
import com.isekai.rpg.combat.pve.TelegraphService;
import com.isekai.rpg.combat.pve.TelegraphService.ActiveTelegraphState;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeClashHook.BladeClashOutcome;
import com.isekai.rpg.combat.sweep.HitResolutionHook.BodyHitContext;
import com.isekai.rpg.core.CustomMonsterSpawner;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.defense.HitLocation;
import com.isekai.rpg.trial.V1CombatGate;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.EntityEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Paper Iron Golem trial encounter (D1, D2, D3, D4, D5):
 * - Preserves HAMLET_IRON_GOLEM PDC, MAX_HEALTH=36.0, Survival/Adventure gating,
 *   CustomMonsterSpawner, /hamletgolem spawn|reset, and arena containment.
 * - Delegates repeatable patterns, weaponed sweeps, telegraphs, stagger, and D5 Base-Form Dodge AI
 *   to pure-Java GolemCombatService / TelegraphService / AutoDodgeService when wired.
 */
public final class HamletIronGolemEncounter implements HamletIronGolemSpawner, CustomMonsterSpawner, Listener {

    private static final HamletIronGolemPattern FALLBACK_PATTERN = HamletIronGolemPattern.FRONT_SMASH;
    private static final double MAX_HEALTH = 36.0;
    private static final int PATH_REFRESH_TICKS = 10;

    private final JavaPlugin plugin;
    private final Arena arena;
    private final boolean logActions;
    private final CombatEngineService combatEngine;
    private final GolemCombatService golemCombatService;
    private final TelegraphService telegraphService;
    private final AutoDodgeService autoDodgeService;
    private final BukkitTask task;

    private IronGolem boss;
    private Location origin;
    private LegacyAttack legacyAttack;
    private Player pendingDamageTarget;
    private boolean spawning;
    private long tick;
    private long nextPathTick;
    private long legacyRecoveryEnds;
    private long attackSerial;

    public HamletIronGolemEncounter(JavaPlugin plugin) {
        this(plugin, null, null, null, null);
    }

    public HamletIronGolemEncounter(
            JavaPlugin plugin,
            CombatEngineService combatEngine,
            GolemCombatService golemCombatService,
            TelegraphService telegraphService,
            AutoDodgeService autoDodgeService
    ) {
        this.plugin = plugin;
        this.combatEngine = combatEngine;
        this.golemCombatService = golemCombatService;
        this.telegraphService = telegraphService;
        this.autoDodgeService = autoDodgeService;
        ConfigurationSection config = plugin.getConfig().getConfigurationSection("hamlet.iron-golem");
        this.arena = Arena.read(config);
        this.logActions = config != null && config.getBoolean("log-actions");
        if (arena == null && config != null && config.getBoolean("enabled")) {
            plugin.getLogger().warning("Invalid hamlet.iron-golem arena configuration. Encounter disabled.");
        }

        PluginCommand command = plugin.getCommand("hamletgolem");
        if (command != null) {
            command.setExecutor((sender, ignored, label, args) -> {
                String denial = V1CombatGate.gateDenialReason(plugin, sender);
                if (denial != null) {
                    sender.sendMessage(V1CombatGate.denialMessage(denial));
                    return true;
                }
                if (args.length != 1) {
                    return false;
                }
                if (args[0].equalsIgnoreCase("spawn")) {
                    Location center = arena == null ? null : arena.center();
                    boolean spawned = spawn(center).isPresent();
                    sender.sendMessage(spawned ? "시험 철골렘을 소환했습니다." : "시험 철골렘을 소환할 수 없습니다.");
                    return true;
                }
                if (args[0].equalsIgnoreCase("reset")) {
                    removeBoss();
                    sender.sendMessage("철골렘 시험장을 초기화했습니다.");
                    return true;
                }
                return false;
            });
        }
        plugin.getServer().getServicesManager().register(HamletIronGolemSpawner.class, this, plugin, ServicePriority.Normal);
        plugin.getServer().getServicesManager().register(CustomMonsterSpawner.class, this, plugin, ServicePriority.Normal);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        this.task = arena == null ? null : plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    @Override
    public boolean supports(String entityId) {
        return HAMLET_IRON_GOLEM.equals(entityId);
    }

    @Override
    public boolean spawn(String entityId, Location location) {
        return supports(entityId) && spawn(location).isPresent();
    }

    @Override
    public Optional<IronGolem> spawn(Location location) {
        boolean extended = golemCombatService != null && golemCombatService.options().extendedBoundsEnabled();
        if (!Bukkit.isPrimaryThread() || !plugin.isEnabled() || arena == null || spawning
                || !arena.contains(location, extended) || !canPlaceGolem(location) || (boss != null && boss.isValid())) {
            return Optional.empty();
        }

        Location spawnPoint = location.clone();
        spawning = true;
        try {
            IronGolem spawned = spawnPoint.getWorld().spawn(spawnPoint, IronGolem.class, golem -> {
                StarterZoneEntityTagger.tagCustomEntity(golem, HAMLET_IRON_GOLEM);
                golem.customName(Component.text("훈련용 철골렘"));
                golem.setCustomNameVisible(true);
                golem.setPersistent(false);
                golem.setRemoveWhenFarAway(false);
                Objects.requireNonNull(golem.getAttribute(Attribute.MAX_HEALTH)).setBaseValue(MAX_HEALTH);
                golem.setHealth(MAX_HEALTH);
                Objects.requireNonNull(golem.getAttribute(Attribute.KNOCKBACK_RESISTANCE)).setBaseValue(1.0);
                plugin.getServer().getMobGoals().removeAllGoals(golem);
            });
            if (!spawned.isValid()) {
                return Optional.empty();
            }
            if (!arena.contains(spawned.getLocation(), extended)) {
                spawned.remove();
                return Optional.empty();
            }
            boss = spawned;
            origin = spawnPoint;
            resetAttack();
            if (golemCombatService != null) {
                golemCombatService.registerGolem(
                        spawned.getUniqueId(),
                        spawnPoint.getX(),
                        spawnPoint.getY(),
                        spawnPoint.getZ(),
                        spawnPoint.getYaw()
                );
            }
            return Optional.of(spawned);
        } finally {
            spawning = false;
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
        }
        removeBoss();
        plugin.getServer().getServicesManager().unregister(CustomMonsterSpawner.class, this);
        plugin.getServer().getServicesManager().unregister(HamletIronGolemSpawner.class, this);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void restrictDamage(EntityDamageByEntityEvent event) {
        if (isTrialGolem(event.getDamager())) {
            if (boss != event.getDamager() || pendingDamageTarget != event.getEntity()) {
                event.setCancelled(true);
            } else {
                pendingDamageTarget = null;
            }
        }
        if (isTrialGolem(event.getEntity())
                && (boss != event.getEntity() || !(event.getDamager() instanceof Player player)
                || !canFight(player))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void removeTrialLoot(EntityDeathEvent event) {
        if (isTrialGolem(event.getEntity())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    @EventHandler
    public void unloadBoss(EntitiesUnloadEvent event) {
        if (boss != null && event.getEntities().contains(boss)) {
            removeBoss();
        }
    }

    private void tick() {
        tick = combatEngine != null ? combatEngine.advanceCanonicalPaperTick(tick + 1L) : (tick + 1L);
        if (boss == null) {
            return;
        }
        if (!boss.isValid() || boss.isDead()) {
            removeBoss();
            return;
        }
        boolean extended = golemCombatService != null && golemCombatService.options().extendedBoundsEnabled();
        Location position = boss.getLocation();
        if (!arena.contains(position, extended)) {
            boss.getPathfinder().stopPathfinding();
            resetAttack();
            if (!canPlaceGolem(origin) || !boss.teleport(origin)) {
                removeBoss();
            }
            return;
        }

        if (golemCombatService == null || combatEngine == null) {
            tickLegacy(position);
            return;
        }

        UUID bossId = boss.getUniqueId();
        golemCombatService.syncGolemTransform(bossId, position.getX(), position.getY(), position.getZ(), position.getYaw());
        golemCombatService.tickGolemStatsAndStagger(bossId, tick);

        if (combatEngine.isCriticallyStaggered(bossId)) {
            boss.getPathfinder().stopPathfinding();
            return;
        }

        // D5 Base-Form Dodge AI against active player CHOGOSOK skills
        if (golemCombatService.activeAttack() == null) {
            PaperTerrainSafetyProbe probe = new PaperTerrainSafetyProbe(position.getWorld());
            for (Player p : boss.getWorld().getPlayers()) {
                if (!canFight(p)) {
                    continue;
                }
                ActiveAttackState pAtk = combatEngine.getActiveAttack(p.getUniqueId());
                if (pAtk == null) {
                    continue;
                }
                Location pLoc = p.getLocation();
                GolemSkillEvadeResult evade = golemCombatService.evaluateBaseFormDodgeAI(
                        bossId,
                        p.getUniqueId(),
                        pAtk,
                        pLoc.getX(), pLoc.getY(), pLoc.getZ(),
                        pLoc.getYaw(),
                        position.getX(), position.getY(), position.getZ(),
                        probe,
                        tick
                );
                if (evade.evaded()) {
                    Location nextLoc = new Location(position.getWorld(), evade.newX(), evade.newY(), evade.newZ(), position.getYaw(), 0.0f);
                    if (arena.contains(nextLoc, extended) && canPlaceGolem(nextLoc)) {
                        boss.teleport(nextLoc);
                        position = nextLoc;
                    }
                    break;
                }
            }
        }

        ActiveGolemPatternAttack current = golemCombatService.activeAttack();
        if (current != null) {
            advanceM3cAttack(bossId, position, current);
            return;
        }
        if (tick < golemCombatService.recoveryEndsTick()) {
            return;
        }
        if (!golemCombatService.options().autoAttackEnabled()) {
            return;
        }

        Location bossPos = position;
        Player target = boss.getWorld().getPlayers().stream()
                .filter(this::canFight)
                .min(Comparator.comparingDouble(player -> bossPos.distanceSquared(player.getLocation())))
                .orElse(null);
        if (target == null) {
            boss.getPathfinder().stopPathfinding();
            nextPathTick = tick;
            return;
        }

        Location targetPosition = target.getLocation();
        double x = targetPosition.getX() - position.getX();
        double y = targetPosition.getY() - position.getY();
        double z = targetPosition.getZ() - position.getZ();
        HamletIronGolemPattern nextPattern = golemCombatService.selectNextPattern();
        if (nextPattern.inReach(x, y, z) && canSee(position, targetPosition, target)) {
            float facing = (float) Math.toDegrees(Math.atan2(-x, z));
            boss.getPathfinder().stopPathfinding();
            boss.setRotation(facing, 0.0f);
            long episodeGenId = combatEngine.currentEpisodeGenId();
            ActiveGolemPatternAttack started = golemCombatService.startPatternAttack(
                    bossId, nextPattern, target.getUniqueId(),
                    position.getX(), position.getY(), position.getZ(),
                    facing, tick, episodeGenId
            );
            if (started != null) {
                boss.playEffect(EntityEffect.ENTITY_ATTACK);
                position.getWorld().spawnParticle(Particle.CRIT, position.clone().add(0, 1.6, 0),
                        8, 0.35, 0.1, 0.35, 0.0);
                tracePattern(started, "PREPARATION", "");
            }
        } else if (tick >= nextPathTick) {
            nextPathTick = tick + PATH_REFRESH_TICKS;
            Pathfinder.PathResult path = boss.getPathfinder().findPath(target);
            if (path != null && path.getPoints().stream().allMatch(pt -> arena.contains(pt, extended))) {
                boss.getPathfinder().moveTo(path, 0.85);
            } else {
                boss.getPathfinder().stopPathfinding();
            }
        }
    }

    private void advanceM3cAttack(UUID bossId, Location position, ActiveGolemPatternAttack current) {
        boss.setRotation(current.facingYaw(), 0.0f);
        if (current.weaponed()) {
            if (tick < current.activeEndTick()) {
                List<ArticulatedTargetVolume> targets = collectArticulatedTargetsForGolem(position);
                golemCombatService.stepWeaponedSweep(bossId, tick, targets);
            }
        } else if (tick >= current.activeTick() && tick < current.activeEndTick()) {
            if (tick == current.activeTick()) {
                position.getWorld().playSound(position, Sound.BLOCK_ANVIL_LAND, 0.5f, 0.85f);
            }
            for (Player p : boss.getWorld().getPlayers()) {
                if (!canFight(p)) {
                    continue;
                }
                Location pLoc = p.getLocation();
                boolean inHazard = isPlayerInGolemTelegraphs(current, pLoc);
                if (!inHazard || !canSee(position, pLoc, p)) {
                    continue;
                }
                if (!current.markAoETargetResolved(p.getUniqueId())) {
                    continue;
                }
                if (autoDodgeService != null) {
                    if (autoDodgeService.hasAutoDodgedAny(p.getUniqueId(), current.telegraphs())) {
                        continue;
                    }
                    if (!autoDodgeService.wasPaperEvaluated(p.getUniqueId(), tick)) {
                        ActiveAttackState pAtk = combatEngine.getActiveAttack(p.getUniqueId());
                        boolean lockedOrStaggered = combatEngine.isCriticallyStaggered(p.getUniqueId())
                                || combatEngine.getActionPauseTicks(p.getUniqueId()) > 0
                                || combatEngine.getDeflectedRecoveryTicks(p.getUniqueId()) > 0
                                || (pAtk != null && !pAtk.canDodge());
                        var dec = autoDodgeService.evaluateTick(
                                p.getUniqueId(),
                                combatEngine.statService().snapshot(p.getUniqueId()),
                                pLoc.getX(), pLoc.getY(), pLoc.getZ(),
                                lockedOrStaggered,
                                tick,
                                new PaperTerrainSafetyProbe(p.getWorld())
                        );
                        autoDodgeService.markPaperEvaluated(p.getUniqueId(), tick);
                        if (dec != null && dec.dodged()) {
                            p.teleport(new Location(p.getWorld(), dec.stepX(), dec.stepY(), dec.stepZ(), pLoc.getYaw(), pLoc.getPitch()));
                            continue;
                        }
                    }
                }
                ArmorGrade grade = ArmorGradeResolver.resolvePlayerArmor(p);
                int powerGear = golemCombatService.options().effectivePowerGear(current.pattern());
                float powerMult = CombatBalanceConfig.POWER_MULT_BY_GEAR[Math.max(0, Math.min(3, powerGear))];
                combatEngine.activeHitResolutionHook().resolveBodyHit(new BodyHitContext(
                        tick,
                        bossId,
                        p.getUniqueId(),
                        current.serial(),
                        0,
                        HitLocation.TORSO,
                        false,
                        0.5,
                        new Vec3f((float) pLoc.getX(), (float) (pLoc.getY() + 1.0), (float) pLoc.getZ()),
                        grade,
                        true,
                        current.pattern().damage(),
                        powerMult,
                        false,
                        BladeClashOutcome.NO_CLASH
                ));
                tracePattern(current, "ACTIVE", "contact target=" + p.getUniqueId());
            }
        }
        if (tick >= current.activeEndTick()) {
            golemCombatService.cancelActiveAttack(bossId);
            nextPathTick = current.recoveryEndsTick();
            tracePattern(current, "RECOVERY", "until=" + current.recoveryEndsTick());
        }
    }

    private boolean isPlayerInGolemTelegraphs(ActiveGolemPatternAttack current, Location pLoc) {
        if (current.telegraphs().isEmpty()) {
            double x = pLoc.getX() - boss.getLocation().getX();
            double y = pLoc.getY() - boss.getLocation().getY();
            double z = pLoc.getZ() - boss.getLocation().getZ();
            return current.pattern().contains(x, y, z, current.facingYaw());
        }
        for (ActiveTelegraphState t : current.telegraphs()) {
            if (!t.cancelled() && t.containsPoint(pLoc.getX(), pLoc.getY(), pLoc.getZ(), AutoDodgeService.PLAYER_HALF_WIDTH)) {
                return true;
            }
        }
        return false;
    }

    private List<ArticulatedTargetVolume> collectArticulatedTargetsForGolem(Location golemPos) {
        List<ArticulatedTargetVolume> out = new ArrayList<>();
        for (LivingEntity le : golemPos.getWorld().getLivingEntities()) {
            if (le == boss || le.isDead() || le.getLocation().distanceSquared(golemPos) > 49.0) {
                continue;
            }
            if (le instanceof Player p && !canFight(p)) {
                continue;
            }
            Location lLoc = le.getLocation();
            float hw = (float) Math.max(0.25, le.getWidth() * 0.5);
            float h = (float) Math.max(0.5, le.getHeight());
            SkeletonType skel = le instanceof Player ? SkeletonType.PLAYER : SkeletonType.HUMANOID_OPPONENT;
            ArmorGrade grade = le instanceof Player p ? ArmorGradeResolver.resolvePlayerArmor(p) : ArmorGrade.NONE_SHIRT;
            ActiveAttackState oppAtk = combatEngine.getActiveAttack(le.getUniqueId());
            if (oppAtk != null) {
                MotionPhase oppPhase = JointPoseEvaluator.phaseForClip(oppAtk.clipId(), oppAtk.clipTick());
                boolean oppBladeActive = oppPhase == MotionPhase.ACTIVE && !oppAtk.awaitingGesture();
                JointPoseSample oppPose = JointPoseEvaluator.evaluate(
                        skel, oppAtk.clipId(), oppPhase, oppAtk.clipTick(), tick,
                        lLoc.getX(), lLoc.getY(), lLoc.getZ(), lLoc.getYaw(), lLoc.getPitch(),
                        oppAtk.curveYaw(), oppAtk.curvePitch(),
                        oppAtk.pelvisOverride(), oppAtk.wristOverride()
                );
                Vec3f currBase = oppPose.bladeBase();
                Vec3f currTip = oppPose.bladeTip();
                Vec3f prevBase = oppAtk.prevBase() != null ? oppAtk.prevBase() : currBase;
                Vec3f prevTip = oppAtk.prevTip() != null ? oppAtk.prevTip() : currTip;
                out.add(ArticulatedTargetVolume.fromPoseSample(
                        le.getUniqueId(), oppPose, grade, true,
                        oppBladeActive, oppAtk.attackId(),
                        prevBase, prevTip, currBase, currTip,
                        oppAtk.snapshotPowerGear(), oppAtk.isBackInput()
                ));
            } else {
                out.add(ArticulatedTargetVolume.fromFallbackAabb(
                        le.getUniqueId(), skel, grade, true,
                        lLoc.getX(), lLoc.getY(), lLoc.getZ(), hw, h
                ));
            }
        }
        return out;
    }

    private void tickLegacy(Location position) {
        if (legacyAttack != null) {
            advanceLegacyAttack(position);
            return;
        }
        if (tick < legacyRecoveryEnds) {
            return;
        }

        Player target = boss.getWorld().getPlayers().stream()
                .filter(this::canFight)
                .min(Comparator.comparingDouble(player -> position.distanceSquared(player.getLocation())))
                .orElse(null);
        if (target == null) {
            boss.getPathfinder().stopPathfinding();
            nextPathTick = tick;
            return;
        }
        Location targetPosition = target.getLocation();
        double x = targetPosition.getX() - position.getX();
        double y = targetPosition.getY() - position.getY();
        double z = targetPosition.getZ() - position.getZ();
        if (FALLBACK_PATTERN.inReach(x, y, z) && canSee(position, targetPosition, target)) {
            float facing = (float) Math.toDegrees(Math.atan2(-x, z));
            boss.getPathfinder().stopPathfinding();
            boss.setRotation(facing, 0.0f);
            legacyAttack = new LegacyAttack(++attackSerial, target, facing, tick);
            boss.playEffect(EntityEffect.ENTITY_ATTACK);
            position.getWorld().spawnParticle(Particle.CRIT, position.clone().add(0, 1.6, 0),
                    8, 0.35, 0.1, 0.35, 0.0);
            traceLegacy(legacyAttack, "PREPARATION", "");
        } else if (tick >= nextPathTick) {
            nextPathTick = tick + PATH_REFRESH_TICKS;
            Pathfinder.PathResult path = boss.getPathfinder().findPath(target);
            if (path != null && path.getPoints().stream().allMatch(pt -> arena.contains(pt, false))) {
                boss.getPathfinder().moveTo(path, 0.85);
            } else {
                boss.getPathfinder().stopPathfinding();
            }
        }
    }

    private void advanceLegacyAttack(Location position) {
        LegacyAttack current = legacyAttack;
        boss.setRotation(current.facing(), 0.0f);
        long activeTick = current.startTick() + FALLBACK_PATTERN.preparationTicks();
        if (tick < activeTick) {
            return;
        }
        legacyAttack = null;
        legacyRecoveryEnds = activeTick + FALLBACK_PATTERN.activeTicks() + FALLBACK_PATTERN.recoveryTicks();
        nextPathTick = legacyRecoveryEnds;

        Player target = current.target();
        Location targetPosition = target.getLocation();
        double x = targetPosition.getX() - position.getX();
        double y = targetPosition.getY() - position.getY();
        double z = targetPosition.getZ() - position.getZ();
        boolean contact = canFight(target) && FALLBACK_PATTERN.contains(x, y, z, current.facing())
                && canSee(position, targetPosition, target);
        position.getWorld().playSound(position, Sound.BLOCK_ANVIL_LAND, 0.5f, 0.85f);
        traceLegacy(current, "ACTIVE", contact ? "contact" : "miss");
        if (contact) {
            pendingDamageTarget = target;
            try {
                target.damage(FALLBACK_PATTERN.damage(), boss);
            } finally {
                pendingDamageTarget = null;
            }
        }
        traceLegacy(current, "RECOVERY", "until=" + legacyRecoveryEnds);
    }

    private boolean canFight(Player player) {
        boolean extended = golemCombatService != null && golemCombatService.options().extendedBoundsEnabled();
        return arena != null && player.isOnline() && !player.isDead()
                && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE)
                && arena.contains(player.getLocation(), extended);
    }

    private static boolean canSee(Location position, Location targetPosition, Player target) {
        return position.getWorld().lineOfSightExists(position.clone().add(0, 1.15, 0),
                targetPosition.clone().add(0, target.getHeight() * 0.5, 0));
    }

    private void resetAttack() {
        legacyAttack = null;
        pendingDamageTarget = null;
        legacyRecoveryEnds = tick;
        nextPathTick = tick;
        if (boss != null && golemCombatService != null) {
            golemCombatService.cancelActiveAttack(boss.getUniqueId());
        }
    }

    public Location arenaCenter() {
        return arena == null ? null : arena.center();
    }

    public boolean isWithinArena(Location loc) {
        boolean extended = golemCombatService != null && golemCombatService.options().extendedBoundsEnabled();
        return arena != null && arena.contains(loc, extended);
    }

    public boolean hasActiveBoss() {
        return boss != null && boss.isValid() && !boss.isDead();
    }

    public void removeBoss() {
        IronGolem previous = boss;
        boss = null;
        origin = null;
        resetAttack();
        if (previous != null) {
            if (golemCombatService != null) {
                golemCombatService.unregisterGolem(previous.getUniqueId());
            }
            if (previous.isValid()) {
                previous.remove();
            }
        }
    }

    private void traceLegacy(LegacyAttack current, String phase, String outcome) {
        if (logActions) {
            plugin.getLogger().info(FALLBACK_PATTERN.id() + " serial=" + current.serial() + " tick=" + tick
                    + " phase=" + phase + " target=" + current.target().getUniqueId()
                    + (outcome.isEmpty() ? "" : " " + outcome));
        }
    }

    private void tracePattern(ActiveGolemPatternAttack current, String phase, String outcome) {
        if (logActions) {
            plugin.getLogger().info(current.pattern().id() + " serial=" + current.serial() + " tick=" + tick
                    + " phase=" + phase + " target=" + current.targetId()
                    + (outcome.isEmpty() ? "" : " " + outcome));
        }
    }

    private static boolean isTrialGolem(Entity entity) {
        return entity instanceof IronGolem && HAMLET_IRON_GOLEM.equals(StarterZoneEntityTagger.readEntityKey(entity));
    }

    private static boolean canPlaceGolem(Location at) {
        if (at == null) {
            return false;
        }
        World world = at.getWorld();
        if (world == null || at.getY() <= world.getMinHeight() || at.getY() + 2.7 > world.getMaxHeight()
                || !world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
            return false;
        }
        if (!at.clone().subtract(0.0, 0.05, 0.0).getBlock().getType().isSolid()) {
            return false;
        }
        BoundingBox space = new BoundingBox(at.getX() - 0.7, at.getY(), at.getZ() - 0.7,
                at.getX() + 0.7, at.getY() + 2.7, at.getZ() + 0.7);
        return !at.getBlock().isLiquid() && !world.hasCollisionsIn(space);
    }

    private record LegacyAttack(long serial, Player target, float facing, long startTick) {
    }

    private record Arena(String world, double x, double y, double z, double radius, double verticalRange) {

        static Arena read(ConfigurationSection config) {
            if (config == null || !config.getBoolean("enabled")) {
                return null;
            }
            String worldName = config.getString("world", "").trim();
            List<Double> center = config.getDoubleList("center");
            double radius = config.getDouble("radius", 12.0);
            double verticalRange = config.getDouble("vertical-range", 4.0);
            if (worldName.isEmpty() || center.size() != 3 || !center.stream().allMatch(Double::isFinite)
                    || !Double.isFinite(radius) || radius <= 0.0
                    || !Double.isFinite(verticalRange) || verticalRange <= 0.0) {
                return null;
            }
            return new Arena(worldName, center.get(0), center.get(1), center.get(2), radius, verticalRange);
        }

        Location center() {
            World loadedWorld = Bukkit.getWorld(world);
            return loadedWorld == null ? null : new Location(loadedWorld, x, y, z);
        }

        boolean contains(Location at, boolean extendedBoundsEnabled) {
            return at != null && at.isWorldLoaded() && world.equals(at.getWorld().getName())
                    && GolemCombatService.isWithinArenaBounds(
                            at.getX(), at.getY(), at.getZ(),
                            x, y, z, radius, verticalRange, extendedBoundsEnabled
                    );
        }
    }
}
