package com.isekai.rpg.combat;

import com.isekai.rpg.IsekaiRpgPlugin;
import com.isekai.rpg.combat.clash.BladeClashResolver;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.log.CombatJudgmentLogService.JudgmentEntry;
import com.isekai.rpg.combat.movement.CombatMovementService;
import com.isekai.rpg.combat.pve.AutoDodgeService;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pve.TelegraphService;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.PvpInsightService;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService;
import com.isekai.rpg.combat.skill.SkillRegistry;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.sweep.BladeSweepEngine;
import com.isekai.rpg.core.CombatIntegrationHook;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.JobClass;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.RpgModuleHook;
import com.isekai.rpg.defense.UnifiedDefenseService;
import com.isekai.rpg.entity.EndgameJoinListener;
import com.isekai.rpg.entity.EndgameService;
import com.isekai.rpg.entity.EntityDeathListener;
import com.isekai.rpg.entity.EntityIntelligenceRegistry;
import com.isekai.rpg.entity.EntityIntelligenceService;
import com.isekai.rpg.entity.HamletIronGolemEncounter;
import com.isekai.rpg.entity.StarterZoneEntityTagger;
import com.isekai.rpg.entity.WorldDoomCounterService;
import com.isekai.rpg.trial.V1CombatGate;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Locale;

/**
 * ServiceLoader entry point for Milestone M3 combat, sentient death tracking, and endgame hooks.
 * onRegister(IsekaiRpgRuntime) is strictly pure-Java (zero Bukkit.* calls).
 */
public final class M3CombatModuleHook implements RpgModuleHook {

    private static final long CORROSION_TICK_PERIOD = 200L; // 10 seconds

    private IsekaiRpgRuntime runtime;
    private EntityIntelligenceRegistry registry;
    private WorldDoomCounterService doomCounterService;
    private EndgameService endgameService;
    private CombatResolverService combatResolverService;
    private CombatStatService combatStatService;
    private GearStaminaService gearStaminaService;
    private CombatMovementService combatMovementService;
    private CombatStateService combatStateService;
    private SkillRegistry skillRegistry;
    private BladeSweepEngine bladeSweepEngine;
    private DirectDamageRouter directDamageRouter;
    private TargetDefenseRegistry targetDefenseRegistry;
    private StaggerService staggerService;
    private BladeClashResolver bladeClashResolver;
    private M3bHitResolutionCoordinator hitResolutionCoordinator;
    private CombatEngineService combatEngineService;
    private TelegraphService telegraphService;
    private AutoDodgeService autoDodgeService;
    private GolemCombatService golemCombatService;
    private CombatJudgmentLogService judgmentLogService;
    private CombatCircleService combatCircleService;
    private PvpInsightService pvpInsightService;
    private HumanoidPvpOpponentService humanoidPvpOpponentService;
    private RangedPvpValidationService rangedPvpValidationService;
    private M3CombatIntegrationHook combatHook;
    private HamletIronGolemEncounter ironGolemEncounter;
    private BukkitTask corrosionTask;

    @Override
    public String id() {
        return "combat";
    }

    @Override
    public void onRegister(IsekaiRpgRuntime runtime) {
        this.runtime = runtime;
        this.registry = new EntityIntelligenceRegistry();
        java.nio.file.Path doomDir = runtime.isV1IsolatedMode()
                ? runtime.dataDir().resolve("v1-trial")
                : runtime.dataDir();
        this.doomCounterService = new WorldDoomCounterService(doomDir, registry, runtime.isV1IsolatedMode());
        this.endgameService = new EndgameService(doomCounterService, runtime.profileService());
        this.combatResolverService = new CombatResolverService(
                runtime.defenseService(),
                runtime.defaultDefenseService(),
                runtime.profileService()
        );
        this.combatStatService = new CombatStatService(runtime.profileService());
        this.gearStaminaService = new GearStaminaService();
        this.combatMovementService = new CombatMovementService();
        this.combatStateService = new CombatStateService();
        this.skillRegistry = new SkillRegistry();
        this.bladeSweepEngine = new BladeSweepEngine();
        this.directDamageRouter = new DirectDamageRouter(
                runtime.defenseService(),
                runtime.defaultDefenseService(),
                runtime.profileService(),
                combatResolverService
        );
        this.combatEngineService = new CombatEngineService(
                runtime.profileService(),
                combatStatService,
                gearStaminaService,
                combatMovementService,
                combatStateService,
                skillRegistry,
                bladeSweepEngine,
                directDamageRouter,
                combatResolverService
        );
        this.targetDefenseRegistry = new TargetDefenseRegistry();
        this.staggerService = new StaggerService();
        this.bladeClashResolver = new BladeClashResolver(
                runtime.profileService(),
                combatStatService,
                gearStaminaService,
                bladeSweepEngine,
                staggerService,
                targetDefenseRegistry
        );
        this.hitResolutionCoordinator = new M3bHitResolutionCoordinator(
                runtime.profileService(),
                runtime.defenseService(),
                combatStatService,
                gearStaminaService,
                combatResolverService,
                directDamageRouter,
                targetDefenseRegistry,
                bladeClashResolver,
                staggerService
        );
        this.combatEngineService.enableM3bModules(
                targetDefenseRegistry,
                staggerService,
                bladeClashResolver,
                hitResolutionCoordinator
        );
        this.telegraphService = new TelegraphService();
        this.autoDodgeService = new AutoDodgeService(gearStaminaService, telegraphService);
        this.golemCombatService = new GolemCombatService(combatEngineService, telegraphService, autoDodgeService);
        this.combatEngineService.enableM3cModules(telegraphService, autoDodgeService, golemCombatService);

        this.judgmentLogService = new CombatJudgmentLogService();
        this.combatCircleService = new CombatCircleService(combatEngineService, runtime.profileService());
        this.pvpInsightService = new PvpInsightService(combatEngineService, runtime.profileService(), combatCircleService);
        this.humanoidPvpOpponentService = new HumanoidPvpOpponentService(combatEngineService, combatCircleService);
        this.rangedPvpValidationService = new RangedPvpValidationService(
                combatEngineService, runtime.profileService(), combatCircleService, directDamageRouter, combatResolverService
        );
        this.combatEngineService.enableM3dModules(
                combatCircleService,
                pvpInsightService,
                humanoidPvpOpponentService,
                rangedPvpValidationService,
                judgmentLogService
        );
        this.combatHook = new M3CombatIntegrationHook(combatResolverService, runtime.profileService());

        runtime.registerCombatHook(combatHook);
        runtime.registerEntityIntelligenceService(doomCounterService);
        runtime.registerCombatService(combatResolverService);
        runtime.registerCombatEngineService(combatEngineService);
        runtime.registerEndgameService(endgameService);
    }

    @Override
    public void onEnable(IsekaiRpgPlugin plugin, IsekaiRpgRuntime runtime) {
        if (this.runtime == null) {
            onRegister(runtime);
        }
        if (V1CombatGate.isV1ToolsEnabled(plugin)) {
            doomCounterService.setReadOnlyNoop(true);
        }
        long configuredThreshold = plugin.getConfig().getLong(
                "doom.sentient-death-threshold",
                WorldDoomCounterService.DEFAULT_THRESHOLD
        );
        doomCounterService.syncConfiguredThreshold(configuredThreshold);
        combatHook.setPlugin(plugin);
        directDamageRouter.attachPlugin(plugin);
        if (humanoidPvpOpponentService != null) {
            humanoidPvpOpponentService.attachPlugin(plugin);
        }

        PluginManager pm = plugin.getServer().getPluginManager();
        CombatListener combatListener = new CombatListener(
                runtime.profileService(),
                runtime.defaultDefenseService(),
                endgameService,
                combatEngineService::isDedicatedCombatActive
        );
        combatListener.setTargetDefenseRegistry(targetDefenseRegistry);
        combatListener.setM3dServices(
                combatEngineService, combatCircleService, rangedPvpValidationService, humanoidPvpOpponentService
        );
        pm.registerEvents(combatListener, plugin);
        pm.registerEvents(
                new EntityDeathListener(doomCounterService, endgameService, runtime.questService()),
                plugin
        );
        pm.registerEvents(new StarterZoneEntityTagger(), plugin);
        pm.registerEvents(new EndgameJoinListener(endgameService), plugin);
        ironGolemEncounter = new HamletIronGolemEncounter(
                plugin, combatEngineService, golemCombatService, telegraphService, autoDodgeService
        );
        registerCombatLogCommand(plugin);

        this.corrosionTask = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            endgameService.tickCorrosionElapsed();
            double level = endgameService.getCorrosionLevel();
            if (level < 2.0) {
                return;
            }
            for (Player player : Bukkit.getOnlinePlayers()) {
                PlayerRpgProfile profile = runtime.profileService().createOrLoad(player.getUniqueId());
                double insightMitigation = profile.getJobClass() == JobClass.RELIC_SCHOLAR ? 0.50 : 1.0;
                double drain = (level >= 3.0 ? 24.0 : 16.0) * insightMitigation;
                double remaining = Math.max(0.0, profile.getCurrentDefense() - drain);
                profile.setCurrentDefense(remaining);
                if (level >= 3.0 && remaining <= 0.0) {
                    runtime.profileService().applyDirectHpDamage(player.getUniqueId(), 1.0 * insightMitigation);
                }
            }
        }, CORROSION_TICK_PERIOD, CORROSION_TICK_PERIOD);
    }

    private void registerCombatLogCommand(IsekaiRpgPlugin plugin) {
        PluginCommand cmd = plugin.getCommand("combatlog");
        if (cmd == null) {
            return;
        }
        cmd.setExecutor((sender, command, label, args) -> {
            String denial = V1CombatGate.gateDenialReason(plugin, sender);
            if (denial != null) {
                sender.sendMessage(V1CombatGate.denialMessage(denial));
                return true;
            }
            CombatJudgmentLogService log = this.judgmentLogService;
            if (log == null) {
                sender.sendMessage("[combatlog] CombatJudgmentLogService 비활성화 상태");
                return true;
            }
            if (args.length >= 1 && "clear".equalsIgnoreCase(args[0])) {
                log.clearAuthorized(true);
                sender.sendMessage("[combatlog] 로그를 초기화했습니다.");
                return true;
            }
            Long epFilter = null;
            int limit = 15;
            for (int i = 0; i < args.length; i++) {
                if ("episode".equalsIgnoreCase(args[i]) && i + 1 < args.length) {
                    try {
                        epFilter = Long.parseLong(args[++i]);
                    } catch (NumberFormatException ignored) {
                    }
                } else {
                    try {
                        limit = Integer.parseInt(args[i]);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            List<JudgmentEntry> entries = log.queryAuthorized(true, epFilter, limit);
            sender.sendMessage(String.format(Locale.ROOT,
                    "[combatlog] entries=%d (total=%d, preset=%s)",
                    entries.size(), log.sizeAuthorized(true), log.activePresetId()));
            for (JudgmentEntry e : entries) {
                sender.sendMessage(String.format(Locale.ROOT,
                        "#%d [ep=%d t=%d %s] %s->%s agi=%.1f(eng=%.1f) loc=%s vital=%s clash=%s cc=%s def=%.1f->%.1f hp=%.1f->%.1f stag=%s dodge=%s cid=%d(%s) %s",
                        e.entryId(), e.episodeGenId(), e.serverTick(), e.eventKind(),
                        e.actorId() != null ? e.actorId().toString().substring(0, 8) : "-",
                        e.targetId() != null ? e.targetId().toString().substring(0, 8) : "-",
                        e.actorAgi(), e.actorEngagementAgi(),
                        e.hitLocation() != null ? e.hitLocation().name() : "-",
                        e.vitalHit(), e.clashType().isEmpty() ? "-" : e.clashType(), e.crossCounterUsed(),
                        e.defensePre(), e.defensePost(), e.hpPre(), e.hpPost(),
                        e.staggerCancelled(), e.dodgeResult().isEmpty() ? "-" : e.dodgeResult(),
                        e.circleId(), CombatJudgmentLogService.circleStateName(e.circleState()),
                        e.detail()));
            }
            return true;
        });
    }

    @Override
    public void onDisable() {
        if (humanoidPvpOpponentService != null) {
            humanoidPvpOpponentService.despawnAll();
            humanoidPvpOpponentService.attachPlugin(null);
        }
        if (ironGolemEncounter != null) {
            ironGolemEncounter.stop();
            ironGolemEncounter = null;
        }
        if (corrosionTask != null) {
            corrosionTask.cancel();
            corrosionTask = null;
        }
        if (combatHook != null) {
            combatHook.setPlugin(null);
        }
        if (directDamageRouter != null) {
            directDamageRouter.attachPlugin(null);
        }
        if (doomCounterService != null) {
            doomCounterService.save();
        }
    }

    public CombatEngineService combatEngineService() {
        return combatEngineService;
    }

    public TelegraphService telegraphService() {
        return telegraphService;
    }

    public AutoDodgeService autoDodgeService() {
        return autoDodgeService;
    }

    public GolemCombatService golemCombatService() {
        return golemCombatService;
    }

    public HamletIronGolemEncounter ironGolemEncounter() {
        return ironGolemEncounter;
    }

    public CombatCircleService combatCircleService() {
        return combatCircleService;
    }

    public PvpInsightService pvpInsightService() {
        return pvpInsightService;
    }

    public HumanoidPvpOpponentService humanoidPvpOpponentService() {
        return humanoidPvpOpponentService;
    }

    public RangedPvpValidationService rangedPvpValidationService() {
        return rangedPvpValidationService;
    }

    public CombatJudgmentLogService judgmentLogService() {
        return judgmentLogService;
    }

    @Override
    public void registerCombatHook(CombatIntegrationHook hook) {
        if (runtime != null) {
            runtime.registerCombatHook(hook);
        }
    }

    @Override
    public UnifiedDefenseService defenseService() {
        return runtime != null ? runtime.defenseService() : null;
    }

    @Override
    public EntityIntelligenceService intelligenceService() {
        return doomCounterService;
    }
}
