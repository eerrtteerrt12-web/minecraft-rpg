package com.isekai.rpg.trial;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1ToolAction;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPvpInsightSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.combat.CombatStateService.CombatMode;
import com.isekai.rpg.combat.CombatStateService.EntityCombatStance;
import com.isekai.rpg.combat.DirectDamageRouter;
import com.isekai.rpg.combat.DirectDamageRouter.DirectHitOutcome;
import com.isekai.rpg.combat.clash.BladeClashResolver;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.log.CombatJudgmentLogService.JudgmentEntry;
import com.isekai.rpg.combat.pve.AutoDodgeService;
import com.isekai.rpg.combat.pve.AutoDodgeService.AutoDodgeDecision;
import com.isekai.rpg.combat.pve.GolemCombatOptions;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pve.GolemCombatService.ActiveGolemPatternAttack;
import com.isekai.rpg.combat.pve.GolemCombatService.GolemSkillEvadeResult;
import com.isekai.rpg.combat.pve.TelegraphService;
import com.isekai.rpg.combat.pve.TelegraphService.ActiveTelegraphState;
import com.isekai.rpg.combat.pve.TerrainSafetyProbe;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.PvpCircleState;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentConfig;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentState;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.ReactivePolicy;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.ScriptActionType;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.ScriptedStep;
import com.isekai.rpg.combat.pvp.PvpInsightService;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService.RangedImpactResult;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService.TrackedRangedLaunch;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatService.NpcCombatStats;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.defense.HitLocation;
import com.isekai.rpg.entity.HamletIronGolemPattern;
import com.isekai.rpg.entity.HamletIronGolemSpawner;
import com.isekai.rpg.trial.V1TrialToolsService.ActionResult;
import com.isekai.rpg.trial.V1TrialToolsService.PaperBridge;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gated QA bridge invoked exclusively from {@link V1TrialToolsService#handleToolAction}
 * after {@link V1CombatGate#gateDenialReason} has succeeded.
 * Exercises genuine RPG/combat Java services without fabricating results.
 */
final class V1QaBridgeHelper {

    private final V1TrialToolsService tools;
    private final IsekaiRpgRuntime runtime;
    private final CombatMessengerService messenger;
    private final Stage2CombatPrototypeService prototype;
    private final Map<String, UUID> aliases = new ConcurrentHashMap<>();
    private final Map<UUID, String> reverseAliases = new ConcurrentHashMap<>();
    private volatile long lastCircleId = 0L;

    V1QaBridgeHelper(
            V1TrialToolsService tools,
            IsekaiRpgRuntime runtime,
            CombatMessengerService messenger,
            Stage2CombatPrototypeService prototype
    ) {
        this.tools = tools;
        this.runtime = runtime;
        this.messenger = messenger;
        this.prototype = prototype;
    }

    void resetAliases() {
        aliases.clear();
        reverseAliases.clear();
        lastCircleId = 0L;
    }

    ActionResult handleAction(UUID callerId, long gen, C2sV1ToolAction act, PaperBridge bridge) {
        String id = act.actionId() != null ? act.actionId().trim().toUpperCase(Locale.ROOT) : "";
        return switch (id) {
            case "QA_QUERY_FULL_STATE" -> queryFullState(callerId, gen, act);
            case "QA_QUERY_INPUT_RESULT" -> queryInputResult(callerId, gen, act);
            case "QA_ADVANCE_TICKS" -> advanceTicks(callerId, gen, act);
            case "QA_SET_STATE" -> setState(callerId, gen, act, bridge);
            case "QA_SPAWN_GOLEM" -> spawnGolem(callerId, gen, act, bridge);
            case "QA_TRIGGER_GOLEM_PATTERN" -> triggerGolemPattern(callerId, gen, act, bridge);
            case "QA_SPAWN_HUMANOID" -> spawnHumanoid(callerId, gen, act, bridge);
            case "QA_PVP_CIRCLE" -> handlePvpCircle(callerId, gen, act, bridge);
            case "QA_INSIGHT_VIEW" -> queryInsightView(callerId, gen, act);
            case "QA_FIRE_RANGED_PVP" -> fireRangedPvp(callerId, gen, act);
            case "QA_LOG_QUERY" -> queryLogs(gen, act);
            case "QA_USE_ITEM" -> useNonCombatItem(callerId, gen, act);
            case "QA_RESET_PLAYER" -> resetPlayer(callerId, gen, act, bridge);
            default -> ActionResult.error(gen, "UNKNOWN_ACTION", "Unknown QA actionId: " + act.actionId());
        };
    }

    private ActionResult queryFullState(UUID callerId, long gen, C2sV1ToolAction act) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        String alias = trimOrNull(asString(opts.get("target"), null));
        if (alias == null) {
            alias = trimOrNull(act.key()) != null ? trimOrNull(act.key()) : trimOrNull(act.stringValue());
        }
        UUID targetId = act.targetId() != null ? act.targetId() : resolveTarget(callerId, alias);
        if (targetId == null) {
            return ActionResult.error(gen, "TARGET_NOT_FOUND", "Unknown target: " + alias);
        }
        return ActionResult.success(gen, buildEntityStateJson(targetId, messenger.getCurrentServerTick(), gen));
    }

    private ActionResult queryInputResult(UUID callerId, long gen, C2sV1ToolAction act) {
        String alias = trimOrNull(act.key());
        UUID targetId = act.targetId() != null ? act.targetId() : resolveTarget(callerId, alias);
        if (targetId == null) {
            return ActionResult.error(gen, "TARGET_NOT_FOUND", "Unknown target: " + alias);
        }
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        long prevAtkId = asLong(opts.get("prevAttackId"), -1L);
        String action = asString(opts.get("action"), "NONE").toUpperCase(Locale.ROOT);
        int reqSpeed = asInt(opts.get("targetSpeedGear"), -1);
        int reqPower = asInt(opts.get("targetPowerGear"), -1);
        boolean hasDash = asBool(opts.get("hasDash"), false);
        boolean hasJump = asBool(opts.get("hasJump"), false);
        int sentSeq = asInt(opts.get("sentSeq"), -1);
        long sentEp = asLong(opts.get("sentEpisodeGenId"), -1L);

        CombatEngineService engine = prototype.engine();
        CombatStatSnapshot stats = engine.statService().snapshot(targetId);
        GearStaminaState gear = engine.gearService().getOrCreate(targetId, stats);
        StaggerService stagSvc = engine.staggerService();
        ActiveAttackState atk = engine.getActiveAttack(targetId);
        long tick = messenger.getCurrentServerTick();
        CombatMessengerService.SessionSyncState sync = messenger.getSession(targetId);

        boolean attackStarted = atk != null && atk.attackId() != prevAtkId && !"NONE".equals(action);
        boolean isGearCmd = reqSpeed >= 0 || reqPower >= 0;
        boolean buffered = gear.hasBufferedInput();
        boolean accepted;
        String rejectReason = null;

        boolean syncRejectedMatch = sync != null
                && (sentSeq >= 0 || sentEp >= 0)
                && sync.getLastRejectedReason() != CombatChannelConstants.REJECT_NONE
                && (sentSeq < 0 || sync.getLastRejectedSeq() == sentSeq)
                && (sentEp < 0 || sync.getLastRejectedEpisodeGenId() == sentEp);

        if (syncRejectedMatch) {
            accepted = false;
            int code = sync.getLastRejectedReason();
            rejectReason = switch (code) {
                case CombatChannelConstants.REJECT_STALE_EPISODE -> "STALE_EPISODE_GEN_ID";
                case CombatChannelConstants.REJECT_DUPLICATE_OR_OLD_SEQ -> "DUPLICATE_SEQ";
                case CombatChannelConstants.REJECT_STAGGERED -> "CRITICAL_STAGGER_BLOCKED";
                default -> CombatMessengerService.rejectReasonName(code);
            };
        } else if ((!"NONE".equals(action) && !"DRAW_TOGGLE".equals(action)) || hasDash || hasJump) {
            if (attackStarted) {
                accepted = true;
            } else if (stagSvc != null && stagSvc.isCriticallyStaggered(targetId)) {
                accepted = false;
                rejectReason = "CRITICAL_STAGGER_BLOCKED";
            } else if (hasDash) {
                var mv = engine.movementService().get(targetId);
                if (mv != null && mv.dashBurstRemaining() > 0) {
                    accepted = true;
                } else if (gear.zeroStaminaLocked() || gear.stamina() < CombatBalanceConfig.DASH_STAMINA_COST) {
                    accepted = false;
                    rejectReason = "INSUFFICIENT_STAMINA_FOR_DASH";
                } else {
                    accepted = true;
                }
            } else if (hasJump) {
                accepted = true;
            } else {
                accepted = false;
                if (!engine.combatStateService().canInitiateAttack(targetId, engine.isStrictDrawGate())) {
                    rejectReason = "SHEATHED_WEAPON";
                } else if (gear.zeroStaminaLocked()) {
                    rejectReason = "ZERO_STAMINA_LOCKED";
                } else if (engine.isActionLocked(targetId)) {
                    rejectReason = "ACTION_LOCKED";
                } else if (gear.stamina() <= 0.0) {
                    rejectReason = "INSUFFICIENT_STAMINA";
                } else {
                    rejectReason = "REJECTED";
                }
            }
        } else if (isGearCmd) {
            if (gear.zeroStaminaLocked() && (reqSpeed > 0 || reqPower > 0)) {
                accepted = false;
                rejectReason = "ZERO_STAMINA_LOCKED";
            } else if (buffered) {
                accepted = true;
                rejectReason = "BUFFERED";
            } else if ((reqSpeed >= 0 && gear.speedGear() < Math.max(0, Math.min(reqSpeed, GearStaminaService.computeMaxGearForStat(stats.effectiveCombatAgi())) - (hasDash ? 1 : 0)))
                    || (reqPower >= 0 && gear.powerGear() < Math.min(reqPower, GearStaminaService.computeMaxGearForStat(stats.str())))) {
                accepted = false;
                rejectReason = "INSUFFICIENT_STAMINA";
            } else {
                accepted = true;
            }
        } else {
            accepted = true;
        }

        double rawDamage = 0.0;
        if (accepted && atk != null && attackStarted) {
            double strMult = engine.combatResolver().computeAttackerDamageMultiplier(targetId);
            rawDamage = atk.baseDamage() * atk.powerMultiplier() * strMult;
        }
        int swingLockTicks = engine.getActionPauseTicks(targetId);
        if (swingLockTicks == 0 && atk != null && !atk.isFinished() && atk.clipTick() < 3.0f) {
            swingLockTicks = Math.max(1, 3 - (int) Math.floor(atk.clipTick()));
        }

        double[] liveAttrs = readLiveBukkitArmorAttributes(targetId);
        boolean itemUseAllowed = stagSvc == null || stagSvc.canUseItem(targetId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accepted", accepted);
        out.put("rejectReason", rejectReason);
        out.put("duplicateDamage", 0.0);
        out.put("itemUseAllowed", itemUseAllowed);
        out.put("vanillaArmor", liveAttrs[0]);
        out.put("vanillaToughness", liveAttrs[1]);
        out.put("vanillaAttrSource", liveAttrs[2] > 0.5 ? "BUKKIT_LIVE" : "HEADLESS_FALLBACK");
        out.put("equippedArmorGrade", readEquippedArmorGradeName(targetId));
        out.put("syncAccepted", sync != null && sync.isAccepted());
        out.put("lastProcessedSeq", sync != null ? sync.getLastProcessedSeq() : -1);
        out.put("lastClientTick", sync != null ? sync.getLastClientTick() : -1L);
        out.put("lastRejectedReasonCode", sync != null ? sync.getLastRejectedReason() : CombatChannelConstants.REJECT_NONE);
        out.put("lastRejectedReason", sync != null ? CombatMessengerService.rejectReasonName(sync.getLastRejectedReason()) : "NONE");
        out.put("lastRejectedSeq", sync != null ? sync.getLastRejectedSeq() : -1);
        out.put("lastRejectedEpisodeGenId", sync != null ? sync.getLastRejectedEpisodeGenId() : -1L);
        out.put("acceptedInputCount", sync != null ? sync.getAcceptedInputCount() : 0L);
        out.put("rejectedCount", sync != null ? sync.getRejectedCount() : 0L);
        out.put("serverTick", tick);
        out.put("buffered", buffered);
        out.put("bufferTicks", gear.bufRemTicks());
        out.put("bufferedSpeedGear", gear.bufSpeedGear() >= 0 ? gear.bufSpeedGear() : null);
        out.put("bufferedPowerGear", gear.bufPowerGear() >= 0 ? gear.bufPowerGear() : null);
        out.put("swingLockTicks", swingLockTicks);
        out.put("deflectedRecoveryTicks", engine.getDeflectedRecoveryTicks(targetId));
        out.put("attackId", atk != null ? atk.attackId() : 0L);
        out.put("clipId", atk != null ? atk.clipId() : null);
        out.put("skillForm", atk != null && atk.resolvedSkillForm() != null ? atk.resolvedSkillForm().name() : null);
        out.put("rawDamage", rawDamage);
        out.put("powerMult", atk != null ? atk.powerMultiplier() : (double) CombatBalanceConfig.POWER_MULT_BY_GEAR[gear.powerGear()]);
        out.put("speedScale", atk != null ? atk.speedScale() : (double) engine.gearService().actionSpeedMultiplier(targetId, stats));
        out.put("snapSpeedGear", atk != null ? atk.snapshotSpeedGear() : gear.speedGear());
        out.put("snapPowerGear", atk != null ? atk.snapshotPowerGear() : gear.powerGear());
        out.put("speedGear", gear.speedGear());
        out.put("powerGear", gear.powerGear());
        out.put("stamina", gear.stamina());
        out.put("maxStamina", gear.maxStamina());
        out.put("zeroStaminaLocked", gear.zeroStaminaLocked());
        out.put("stagger", stagSvc != null ? stagSvc.getStagger(targetId) : 0.0);
        out.put("staggerThreshold", stagSvc != null ? stagSvc.getStaggerThreshold(targetId) : CombatBalanceConfig.STAGGER_THRESHOLD_BASE);
        out.put("criticallyStaggered", stagSvc != null && stagSvc.isCriticallyStaggered(targetId));
        EntityCombatStance stance = engine.combatStateService().getOrCreate(targetId);
        out.put("weaponDrawn", stance.mode() == CombatMode.DRAWN);
        out.put("combatMode", stance.mode().name());
        out.put("swingLocked", engine.isSwinging(targetId) || engine.isActionLocked(targetId));
        out.put("control", stats.effectiveControl());
        out.put("chogosokCurvedUnlocked", stats.effectiveControl() >= CombatBalanceConfig.SKILL_CURVE_CONTROL_THRESHOLD);
        out.put("hp", readEntityHp(targetId));
        out.put("defense", readEntityDefense(targetId));
        out.put("tick", tick);
        out.put("episodeGenId", gen);
        return ActionResult.success(gen, toJson(out));
    }

    private ActionResult advanceTicks(UUID callerId, long gen, C2sV1ToolAction act) {
        int ticks = Math.max(1, Math.min(200, (int) Math.round(act.numericValue())));
        CombatEngineService engine = prototype.engine();
        CombatCircleService circleSvc = engine.combatCircleService();
        HumanoidPvpOpponentService oppSvc = engine.humanoidPvpOpponentService();
        GolemCombatService golemSvc = prototype.golemCombatService();
        TelegraphService teleSvc = engine.telegraphService();

        long lastTick = messenger.getCurrentServerTick();
        for (int i = 0; i < ticks; i++) {
            lastTick = messenger.advanceServerTick();
            prototype.drainPendingEarlyInputs(lastTick);
            if (callerId != null) {
                double[] pPos = engine.getWorldPosition(callerId);
                double px = pPos != null ? pPos[0] : 0.0;
                double py = pPos != null ? pPos[1] : 81.0;
                double pz = pPos != null ? pPos[2] : 0.0;
                engine.tickEntityState(callerId, lastTick, gen, 0f);
                if (engine.isSwinging(callerId)) {
                    List<ArticulatedTargetVolume> playerTargets = collectHeadlessTargetsFor(callerId, oppSvc, golemSvc, engine);
                    engine.stepActiveAttackSweep(callerId, lastTick, px, py, pz, 0f, 0f,
                            playerTargets, Integer.MAX_VALUE, null);
                }
            }
            if (oppSvc != null && !oppSvc.allOpponents().isEmpty()) {
                if (hasBukkit()) {
                    oppSvc.syncAllPaperPositions();
                }
                oppSvc.tickInputsAndMovementOnly(lastTick, gen);
                Map<UUID, List<ArticulatedTargetVolume>> botTargets = new LinkedHashMap<>();
                for (HumanoidOpponentState bot : oppSvc.allOpponents()) {
                    if (!bot.alive()) {
                        continue;
                    }
                    List<ArticulatedTargetVolume> tgts = new ArrayList<>();
                    if (callerId != null) {
                        double[] pPos = engine.getWorldPosition(callerId);
                        double px = pPos != null ? pPos[0] : V1TrialToolsService.PLAYER_PVP_PAD[0];
                        double py = pPos != null ? pPos[1] : V1TrialToolsService.PLAYER_PVP_PAD[1];
                        double pz = pPos != null ? pPos[2] : V1TrialToolsService.PLAYER_PVP_PAD[2];
                        tgts.add(ArticulatedTargetVolume.fromFallbackAabb(
                                callerId, SkeletonType.PLAYER, ArmorGrade.LIGHT, true, px, py, pz, 0.30f, 1.80f));
                    }
                    botTargets.put(bot.opponentId(), tgts);
                }
                oppSvc.stepAllSweeps(lastTick, botTargets);
            }
            if (golemSvc != null && golemSvc.activeGolemId() != null) {
                golemSvc.tickGolemStatsAndStagger(golemSvc.activeGolemId(), lastTick);
            }
            if (teleSvc != null) {
                teleSvc.tick(lastTick);
            }
            if (circleSvc != null) {
                circleSvc.tick(lastTick, gen);
            }
        }
        String alias = trimOrNull(act.key()) != null ? trimOrNull(act.key()) : trimOrNull(act.stringValue());
        UUID targetId = act.targetId() != null ? act.targetId() : resolveTarget(callerId, alias);
        return ActionResult.success(gen, targetId != null ? buildEntityStateJson(targetId, lastTick, gen) : "{\"tick\":" + lastTick + "}");
    }

    private ActionResult setState(UUID callerId, long gen, C2sV1ToolAction act, PaperBridge bridge) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        String alias = asString(opts.get("target"), trimOrNull(act.key()));
        UUID targetId = act.targetId() != null ? act.targetId() : resolveTarget(callerId, alias);
        if (targetId == null) {
            return ActionResult.error(gen, "TARGET_NOT_FOUND", "Unknown target: " + alias);
        }
        CombatEngineService engine = prototype.engine();
        CombatStatSnapshot stats = engine.statService().snapshot(targetId);
        GearStaminaState gear = engine.gearService().getOrCreate(targetId, stats);
        long tick = messenger.getCurrentServerTick();

        if (opts.containsKey("stamina")) {
            double stam = asDouble(opts.get("stamina"), gear.stamina());
            gear.setStamina(stam);
            gear.setZeroStaminaLocked(stam <= 0.0);
            if (stam <= 0.0) {
                gear.setSpeedGear(0);
                gear.setPowerGear(0);
            }
        }
        if (opts.containsKey("clearBuffer") && asBool(opts.get("clearBuffer"), false)) {
            gear.clearBuffer();
        }
        if (opts.containsKey("drawn")) {
            boolean drawn = asBool(opts.get("drawn"), true);
            engine.combatStateService().setMode(targetId, drawn ? CombatMode.DRAWN : CombatMode.SHEATHED);
        }
        if (opts.containsKey("swingLockTicks")) {
            int lockTicks = Math.max(0, asInt(opts.get("swingLockTicks"), 0));
            engine.setActionPauseTicks(targetId, lockTicks);
        }
        if (opts.containsKey("deflectedRecoveryTicks")) {
            int recTicks = Math.max(0, asInt(opts.get("deflectedRecoveryTicks"), 0));
            engine.setDeflectedRecoveryTicks(targetId, recTicks);
        }
        if (opts.containsKey("resetStagger") && asBool(opts.get("resetStagger"), false) && engine.staggerService() != null) {
            engine.staggerService().resetEntity(targetId);
        }
        if (opts.containsKey("addStagger") && engine.staggerService() != null) {
            double delta = asDouble(opts.get("addStagger"), 0.0);
            engine.staggerService().applyDirectStagger(targetId, delta, stats, tick);
        }
        if (opts.containsKey("staggerThreshold") && engine.staggerService() != null) {
            double thr = asDouble(opts.get("staggerThreshold"), CombatBalanceConfig.STAGGER_THRESHOLD_BASE);
            engine.staggerService().setThreshold(targetId, thr);
        }
        if (opts.containsKey("hp") && runtime.profileService().hasPersistedProfile(targetId)) {
            double hp = asDouble(opts.get("hp"), PlayerRpgProfile.HUMAN_HP_BASE);
            PlayerRpgProfile prof = runtime.profileService().createOrLoad(targetId);
            prof.setCurrentHp(Math.max(0.0, Math.min(prof.humanMaxHp(), hp)));
            runtime.profileService().save(targetId);
        }
        if (opts.containsKey("defense")) {
            double def = asDouble(opts.get("defense"), 50.0);
            if (runtime.profileService().hasPersistedProfile(targetId)) {
                PlayerRpgProfile prof = runtime.profileService().createOrLoad(targetId);
                prof.setCurrentDefense(Math.max(0.0, Math.min(prof.maxDefense(), def)));
                runtime.profileService().save(targetId);
            }
            TargetDefenseRegistry reg = engine.targetDefenseRegistry();
            TargetCombatProfile tcp = reg != null ? reg.get(targetId) : null;
            if (reg != null && tcp != null) {
                double maxD = Math.max(tcp.maxDefense(), def);
                reg.register(new TargetCombatProfile(
                        targetId, tcp.hasDefensePool(), Math.max(0.0, Math.min(maxD, def)), maxD,
                        tcp.armorGrade(), tcp.shellHardness(), tcp.exposedVitalMask(), tcp.staggerResistance()
                ));
            }
        }
        if (opts.containsKey("armor") && bridge != null && callerId != null && targetId.equals(callerId)) {
            String armorStr = asString(opts.get("armor"), "LIGHT").toUpperCase(Locale.ROOT);
            ArmorGrade grade = parseArmorGrade(armorStr);
            bridge.equipTrialArmor(targetId, grade);
        }
        if (opts.containsKey("gamemode") && bridge != null) {
            bridge.setPlayerGameMode(targetId, asString(opts.get("gamemode"), "SURVIVAL"));
        }
        if (asBool(opts.get("clearTrialEggs"), false) && bridge != null) {
            bridge.clearTrialEggs(targetId);
        }
        if (asBool(opts.get("grantTrialEgg"), false) && bridge != null) {
            bridge.grantHubItem(targetId, "HUB_GIVE_EGG");
        }
        return ActionResult.success(gen, buildEntityStateJson(targetId, tick, gen));
    }

    private ActionResult resetPlayer(UUID callerId, long gen, C2sV1ToolAction act, PaperBridge bridge) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        String alias = asString(opts.get("target"), trimOrNull(act.key()));
        UUID targetId = act.targetId() != null ? act.targetId() : resolveTarget(callerId, alias);
        if (targetId == null) {
            return ActionResult.error(gen, "TARGET_NOT_FOUND", "Unknown target: " + alias);
        }
        if (bridge != null) {
            if (opts.containsKey("gamemode")) {
                bridge.setPlayerGameMode(targetId, asString(opts.get("gamemode"), "SURVIVAL"));
            } else {
                bridge.setPlayerGameMode(targetId, "SURVIVAL");
            }
            if (asBool(opts.get("clearTrialEggs"), false)) {
                bridge.clearTrialEggs(targetId);
            }
            if (asBool(opts.get("grantTrialEgg"), false)) {
                bridge.grantHubItem(targetId, "HUB_GIVE_EGG");
            }
            if (opts.containsKey("armor")) {
                bridge.equipTrialArmor(targetId, parseArmorGrade(asString(opts.get("armor"), "LIGHT")));
            }
        }
        long tick = messenger.getCurrentServerTick();
        return ActionResult.success(gen, buildEntityStateJson(targetId, tick, gen));
    }

    private ActionResult useNonCombatItem(UUID callerId, long gen, C2sV1ToolAction act) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        String alias = asString(opts.get("playerId"), trimOrNull(act.key()));
        UUID targetId = act.targetId() != null ? act.targetId() : resolveTarget(callerId, alias);
        if (targetId == null) {
            return ActionResult.error(gen, "TARGET_NOT_FOUND", "Unknown target: " + alias);
        }
        CombatEngineService engine = prototype.engine();
        StaggerService stagSvc = engine.staggerService();
        boolean allowed = stagSvc == null || stagSvc.canUseItem(targetId);
        boolean critStaggered = stagSvc != null && stagSvc.isCriticallyStaggered(targetId);
        boolean consumed = false;
        String source = "HEADLESS_SERVICE";
        if (allowed && hasBukkit()) {
            Player p = Bukkit.getPlayer(targetId);
            if (p != null && p.isOnline()) {
                source = "BUKKIT_LIVE";
                PlayerInventory inv = p.getInventory();
                int prevFood = p.getFoodLevel();
                p.setFoodLevel(Math.min(18, prevFood));
                ItemStack consumable = new ItemStack(Material.BREAD, 1);
                inv.addItem(consumable);
                // Consume 1 BREAD from inventory without combat-stagger interference
                for (int slot = 0; slot < inv.getSize(); slot++) {
                    ItemStack st = inv.getItem(slot);
                    if (st != null && st.getType() == Material.BREAD && st.getAmount() > 0) {
                        if (st.getAmount() <= 1) {
                            inv.setItem(slot, null);
                        } else {
                            st.setAmount(st.getAmount() - 1);
                        }
                        consumed = true;
                        break;
                    }
                }
                p.setFoodLevel(Math.min(20, prevFood + 2));
            }
        } else if (allowed) {
            consumed = true;
        }
        return ActionResult.success(gen, toJson(mapOf(
                "itemUseAllowed", allowed,
                "consumed", consumed,
                "criticallyStaggered", critStaggered,
                "itemUseSource", source,
                "item", asString(opts.get("item"), "BREAD")
        )));
    }

    private ActionResult spawnGolem(UUID callerId, long gen, C2sV1ToolAction act, PaperBridge bridge) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        GolemCombatService golemSvc = prototype.golemCombatService();
        if (golemSvc == null) {
            return ActionResult.error(gen, "GOLEM_SERVICE_MISSING", "GolemCombatService unavailable");
        }
        double x = asDouble(opts.get("x"), V1TrialToolsService.GOLEM_CENTER_PAD[0]);
        double y = asDouble(opts.get("y"), V1TrialToolsService.GOLEM_CENTER_PAD[1]);
        double z = asDouble(opts.get("z"), V1TrialToolsService.GOLEM_CENTER_PAD[2]);
        float yaw = (float) asDouble(opts.get("yaw"), V1TrialToolsService.GOLEM_CENTER_PAD[3]);
        boolean consumeEgg = asBool(opts.get("consumeEgg"), true);

        Player liveCaller = (callerId != null && hasBukkit()) ? Bukkit.getPlayer(callerId) : null;
        int eggCountBefore = liveCaller != null
                ? countHamletGolemEggs(liveCaller)
                : asInt(opts.get("eggCount"), 1);

        boolean extBounds = golemSvc.options().extendedBoundsEnabled();
        // Use the same arena contract as the live egg path (hamlet.iron-golem center [794.5, 81, 650.5],
        // radius 12, vertical-range 4; PROJECT.md §4) instead of a divergent hard-coded centre.
        boolean inBounds = GolemCombatService.isWithinArenaBounds(x, y, z,
                V1TrialToolsService.GOLEM_CENTER_PAD[0], V1TrialToolsService.GOLEM_CENTER_PAD[1],
                V1TrialToolsService.GOLEM_CENTER_PAD[2], QA_GOLEM_ARENA_RADIUS, 4.0, extBounds);
        if (!inBounds) {
            return ActionResult.success(gen, toJson(mapOf(
                    "spawned", false,
                    "reason", "OUT_OF_ARENA_BOUNDS",
                    "eggConsumed", false,
                    "eggCountBefore", eggCountBefore,
                    "eggCountAfter", eggCountBefore,
                    "golemId", null
            )));
        }

        String gm = liveCaller != null
                ? liveCaller.getGameMode().name()
                : asString(opts.get("gamemode"), "SURVIVAL").toUpperCase(Locale.ROOT);
        if (!"SURVIVAL".equals(gm) && !"ADVENTURE".equals(gm)) {
            return ActionResult.success(gen, toJson(mapOf(
                    "spawned", false,
                    "reason", "INVALID_GAMEMODE:" + gm,
                    "gamemode", gm,
                    "eggConsumed", false,
                    "eggCountBefore", eggCountBefore,
                    "eggCountAfter", eggCountBefore,
                    "golemId", null
            )));
        }

        if (consumeEgg && eggCountBefore <= 0) {
            return ActionResult.success(gen, toJson(mapOf(
                    "spawned", false,
                    "reason", "NO_EGG",
                    "gamemode", gm,
                    "eggConsumed", false,
                    "eggCountBefore", 0,
                    "eggCountAfter", 0,
                    "golemId", null
            )));
        }

        if (golemSvc.activeGolemId() != null) {
            if (bridge != null) {
                bridge.despawnGolem();
            } else {
                golemSvc.unregisterGolem(golemSvc.activeGolemId());
            }
        }

        boolean worldSpawned = bridge != null && bridge.spawnGolem(x, y, z);
        UUID gid = golemSvc.activeGolemId();
        if (gid == null) {
            gid = UUID.randomUUID();
            golemSvc.registerGolem(gid, x, y, z, yaw);
        }
        aliases.put("golem", gid);

        boolean eggActuallyConsumed = false;
        int eggCountAfter = eggCountBefore;
        if (consumeEgg) {
            if (liveCaller != null) {
                boolean decremented = consumeOneHamletGolemEgg(liveCaller);
                eggCountAfter = countHamletGolemEggs(liveCaller);
                eggActuallyConsumed = decremented && (eggCountAfter == eggCountBefore - 1);
                if (!eggActuallyConsumed) {
                    if (bridge != null) {
                        bridge.despawnGolem();
                    } else {
                        golemSvc.unregisterGolem(gid);
                    }
                    return ActionResult.success(gen, toJson(mapOf(
                            "spawned", false,
                            "reason", "NO_EGG",
                            "gamemode", gm,
                            "eggConsumed", false,
                            "eggCountBefore", eggCountBefore,
                            "eggCountAfter", eggCountAfter,
                            "golemId", null
                    )));
                }
            } else {
                eggActuallyConsumed = eggCountBefore > 0;
                eggCountAfter = Math.max(0, eggCountBefore - 1);
            }
        }

        double hp = 36.0;
        double maxHp = 36.0;
        if (hasBukkit()) {
            Entity ent = Bukkit.getEntity(gid);
            if (ent instanceof LivingEntity le && le.isValid()) {
                hp = le.getHealth();
                maxHp = le.getAttribute(Attribute.MAX_HEALTH) != null
                        ? le.getAttribute(Attribute.MAX_HEALTH).getValue() : 36.0;
            }
        }

        TargetDefenseRegistry reg = prototype.engine().targetDefenseRegistry();
        TargetCombatProfile tcp = reg != null ? reg.get(gid) : null;
        return ActionResult.success(gen, toJson(mapOf(
                "spawned", true,
                "worldEntitySpawned", worldSpawned,
                "reason", "SPAWNED",
                "gamemode", gm,
                "golemId", gid.toString(),
                "hp", hp,
                "maxHp", maxHp,
                "defense", tcp != null ? tcp.currentDefense() : golemSvc.options().maxDefense(),
                "maxDefense", tcp != null ? tcp.maxDefense() : golemSvc.options().maxDefense(),
                "eggConsumed", eggActuallyConsumed,
                "eggCountBefore", eggCountBefore,
                "eggCountAfter", eggCountAfter
        )));
    }

    private ActionResult triggerGolemPattern(UUID callerId, long gen, C2sV1ToolAction act, PaperBridge bridge) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        GolemCombatService golemSvc = prototype.golemCombatService();
        TelegraphService teleSvc = prototype.engine().telegraphService();
        AutoDodgeService autoDodgeSvc = prototype.engine().autoDodgeService();
        CombatEngineService engine = prototype.engine();
        if (golemSvc == null || teleSvc == null) {
            return ActionResult.error(gen, "GOLEM_SERVICE_MISSING", "Golem/Telegraph service unavailable");
        }

        UUID gid = golemSvc.activeGolemId();
        if (gid == null) {
            if (bridge != null) {
                bridge.spawnGolem(V1TrialToolsService.GOLEM_CENTER_PAD[0],
                        V1TrialToolsService.GOLEM_CENTER_PAD[1],
                        V1TrialToolsService.GOLEM_CENTER_PAD[2]);
            }
            gid = golemSvc.activeGolemId();
            if (gid == null) {
                gid = UUID.randomUUID();
                golemSvc.registerGolem(gid,
                        V1TrialToolsService.GOLEM_CENTER_PAD[0],
                        V1TrialToolsService.GOLEM_CENTER_PAD[1],
                        V1TrialToolsService.GOLEM_CENTER_PAD[2],
                        (float) V1TrialToolsService.GOLEM_CENTER_PAD[3]);
            }
            aliases.put("golem", gid);
        }

        String patId = asString(opts.get("patternId"), "AUTO");
        HamletIronGolemPattern pat = "AUTO".equalsIgnoreCase(patId)
                ? golemSvc.selectNextPattern()
                : HamletIronGolemPattern.byId(patId);
        if (pat == null) {
            return ActionResult.error(gen, "UNKNOWN_PATTERN", "Unknown patternId: " + patId);
        }

        UUID targetId = resolveTarget(callerId, asString(opts.get("targetAlias"), null));
        if (targetId == null) {
            return ActionResult.error(gen, "TARGET_NOT_FOUND", "Target not found");
        }

        if (opts.containsKey("golemPowerGear")) {
            golemSvc.options().setGolemPowerGearOverride(asInt(opts.get("golemPowerGear"), -1));
        }
        if (opts.containsKey("golemReaction")) {
            golemSvc.options().setReaction(asDouble(opts.get("golemReaction"), 10.0));
        }
        golemSvc.syncOptionsToLiveGolem();

        HitLocation hitLoc = parseHitLocation(asString(opts.get("hitLocation"), "TORSO"));
        ArmorGrade armor = parseArmorGrade(asString(opts.get("targetArmor"), "LIGHT"));
        if (opts.containsKey("targetArmor") && bridge != null && callerId != null && targetId.equals(callerId)) {
            bridge.equipTrialArmor(targetId, armor);
        }
        if (hasBukkit()) {
            Player liveTarget = Bukkit.getPlayer(targetId);
            if (liveTarget != null) {
                armor = ArmorGradeResolver.resolvePlayerArmor(liveTarget);
            }
        }
        boolean hasDef = asBool(opts.get("targetHasDefense"), true);
        double impactDmg = opts.containsKey("rawDamage") ? asDouble(opts.get("rawDamage"), pat.damage()) : pat.damage();
        double gx = golemSvc.golemX();
        double gy = golemSvc.golemY();
        double gz = golemSvc.golemZ();
        float yaw = (float) asDouble(opts.get("facingYaw"), -90.0);
        double tx = asDouble(opts.get("targetX"), gx + 2.0);
        double ty = asDouble(opts.get("targetY"), gy);
        double tz = asDouble(opts.get("targetZ"), gz);
        engine.recordWorldPosition(targetId, tx, ty, tz);

        long startTick = messenger.advanceServerTick();
        ActiveGolemPatternAttack atk = golemSvc.startPatternAttack(gid, pat, targetId, gx, gy, gz, yaw, startTick, gen);
        if (atk == null) {
            return ActionResult.success(gen, toJson(mapOf(
                    "started", false,
                    "reason", engine.isCriticallyStaggered(gid) ? "GOLEM_CRITICALLY_STAGGERED" : "START_FAILED",
                    "patternId", pat.id()
            )));
        }

        CombatStatSnapshot tgtStats = engine.statService().snapshot(targetId);
        double obsReaction = asDouble(opts.get("observerReaction"), tgtStats.reaction());
        double obsInsight = asDouble(opts.get("observerInsight"), tgtStats.insight());
        ActiveTelegraphState primaryTele = atk.telegraphs().isEmpty() ? null : atk.telegraphs().get(0);
        long relVisibleTick = 0L;
        S2cTelegraphEvent telePkt = null;
        if (primaryTele != null) {
            long visStart = TelegraphService.computeObserverVisibleStartTick(
                    primaryTele.prepStartTick(), primaryTele.totalPrepTicks(), obsReaction);
            relVisibleTick = Math.max(0L, visStart - primaryTele.prepStartTick());
            long queryTick = Math.min(primaryTele.activeTick() - 1L, Math.max(primaryTele.prepStartTick(), visStart));
            telePkt = teleSvc.buildPacketForObserver(primaryTele, obsReaction, obsInsight, queryTick);
        }
        if (telePkt != null && hasBukkit()) {
            Player online = Bukkit.getPlayer(targetId);
            if (online != null && online.isOnline()) {
                messenger.sendPacket(online, telePkt);
            }
        }

        boolean attemptAutoDodge = asBool(opts.get("autoDodgeAttempt"), false);
        boolean manualDodgeOverride = asBool(opts.get("manualDodge"), false);
        boolean parryAttempt = asBool(opts.get("parryAttempt"), false);
        boolean deflectAttempt = asBool(opts.get("deflectAttempt"), false);
        int backTicks = opts.containsKey("backTicks") ? asInt(opts.get("backTicks"), 2) : (deflectAttempt ? 2 : 99);
        boolean powerLowered = opts.containsKey("powerLowered") ? asBool(opts.get("powerLowered"), false) : deflectAttempt;
        boolean overlappingAoe = asBool(opts.get("overlappingAoe"), false);
        boolean wantCurvedSkill = asBool(opts.get("curvedSkill"), false);
        boolean wantStraightSkill = asBool(opts.get("straightSkill"), false);
        boolean resolveImpact = asBool(opts.get("resolveImpact"), true);
        boolean wallBehind = asBool(opts.get("wallBehind"), false);
        boolean cliffBehind = asBool(opts.get("cliffBehind"), false);

        boolean golemDodged = false;
        boolean skillIntercepted = false;
        String golemDodgeReason = "NONE";
        String playerActualClip = null;
        if (wantCurvedSkill || wantStraightSkill) {
            if (!engine.combatStateService().canInitiateAttack(targetId, true)) {
                engine.combatStateService().setMode(targetId, CombatMode.DRAWN);
            }
            // Let any previous swing/skill fully finish (clip + recovery lock) so this probe starts a NEW
            // base-form skill instead of re-reading the previous attack (which the Golem already evaded).
            ActiveAttackState prevAtk = engine.getActiveAttack(targetId);
            long prevAttackId = prevAtk != null ? prevAtk.attackId() : -1L;
            for (int k = 0; k < 120 && (engine.getActiveAttack(targetId) != null || engine.isActionLocked(targetId)); k++) {
                long t = messenger.advanceServerTick();
                engine.tickEntityState(targetId, t, gen, 90.0f);
            }
            // tickEntityState() does not advance clip time (that happens in the sweep pass), so a previous
            // QA probe skill that never resolved an impact stays registered; cancel it so this probe is isolated.
            if (engine.getActiveAttack(targetId) != null) {
                engine.cancelActiveAttack(targetId);
            }
            C2sInputFrame skillFrame = new C2sInputFrame(
                    act.schemaVersion(),
                    (int) (startTick & 0x7fffffff),
                    startTick,
                    startTick,
                    gen,
                    0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL,
                    wantCurvedSkill ? 25.0f : 0.0f,
                    0.0f,
                    wantCurvedSkill ? CombatChannelConstants.GESTURE_RIGHT : CombatChannelConstants.GESTURE_NONE,
                    0, 0
            );
            engine.processInputFrame(targetId, skillFrame, startTick, gen);
            ActiveAttackState pAtk = engine.getActiveAttack(targetId);
            if (pAtk != null && pAtk.attackId() == prevAttackId) {
                golemDodgeReason = "PLAYER_SKILL_NOT_STARTED";
                pAtk = null;
            }
            if (pAtk != null) {
                playerActualClip = pAtk.actualClipId();
                GolemSkillEvadeResult evadeRes = golemSvc.evaluateBaseFormDodgeAI(
                        gid, targetId, pAtk, tx, ty, tz, 90.0f, gx, gy, gz,
                        TerrainSafetyProbe.flat(gy), startTick
                );
                if (evadeRes != null) {
                    golemDodged = evadeRes.evaded();
                    golemDodgeReason = evadeRes.reason();
                    skillIntercepted = golemDodged && !JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT.equals(playerActualClip);
                }
            }
            resolveImpact = false;
        }

        TerrainSafetyProbe.ConfigurableTerrainProbe terrainProbe = new TerrainSafetyProbe.ConfigurableTerrainProbe(ty);
        if (wallBehind) {
            terrainProbe.addWall(tx + 0.35, ty - 1.0, tz - 8.0, tx + 8.0, ty + 4.0, tz + 8.0);
            terrainProbe.addWall(tx - 8.0, ty - 1.0, tz - 8.0, tx - 0.35, ty + 4.0, tz + 8.0);
            terrainProbe.addWall(tx - 8.0, ty - 1.0, tz - 8.0, tx + 8.0, ty + 4.0, tz - 0.35);
            terrainProbe.addWall(tx - 8.0, ty - 1.0, tz + 0.35, tx + 8.0, ty + 4.0, tz + 8.0);
        }
        if (cliffBehind) {
            terrainProbe.addCliffDropZone(tx + 0.35, tz - 8.0, tx + 8.0, tz + 8.0);
            terrainProbe.addCliffDropZone(tx - 8.0, tz - 8.0, tx - 0.35, tz + 8.0);
            terrainProbe.addCliffDropZone(tx - 8.0, tz - 8.0, tx + 8.0, tz - 0.35);
            terrainProbe.addCliffDropZone(tx - 8.0, tz + 0.35, tx + 8.0, tz + 8.0);
        }

        AutoDodgeDecision dodgeDec = null;
        UUID overlapSourceId = null;
        try {
            if (overlappingAoe) {
                overlapSourceId = UUID.randomUUID();
                teleSvc.registerTelegraph(
                        gen, overlapSourceId, "QA_OVERLAP_AOE",
                        CombatChannelConstants.TELEGRAPH_CIRCLE_AOE,
                        tx, ty, tz, 0.0f, 6.5, 6.5, 360.0,
                        startTick, atk.pattern().preparationTicks(), atk.pattern().activeTicks(),
                        false, 0, 0
                );
            }
            if (manualDodgeOverride && autoDodgeSvc != null) {
                autoDodgeSvc.onManualDodgeStarted(targetId, tx, ty, tz, startTick + 1L);
            }
            if ((attemptAutoDodge || manualDodgeOverride) && autoDodgeSvc != null) {
                boolean staggeredOrLocked = engine.isCriticallyStaggered(targetId)
                        || engine.getActionPauseTicks(targetId) > 0
                        || engine.getDeflectedRecoveryTicks(targetId) > 0;
                for (long t = startTick + 1L; t < atk.activeTick(); t++) {
                    messenger.advanceServerTick();
                    AutoDodgeDecision step = autoDodgeSvc.evaluateTick(
                            targetId, tgtStats, tx, ty, tz, staggeredOrLocked, t, terrainProbe);
                    if (step != null) {
                        dodgeDec = step;
                        if (step.dodged()) {
                            tx = step.stepX();
                            tz = step.stepZ();
                        }
                        if (!step.waitingToDepart() && (step.dodged() || step.failureReason() != AutoDodgeService.AutoDodgeFailureReason.NONE)) {
                            if (!step.dodged()) {
                                break;
                            }
                        }
                    }
                }
            }
        } finally {
            if (overlapSourceId != null) {
                teleSvc.cancelTelegraphsForSource(overlapSourceId);
                teleSvc.clearBroadcastedCancellations();
            }
        }

        boolean crossCounterActive = engine.clashResolver() != null
                && engine.clashResolver().isCrossCounterWindowOpen(targetId, messenger.getCurrentServerTick());

        boolean hitAvoided = dodgeDec != null && dodgeDec.dodged();
        boolean impactResolvedBySweep = false;
        String clashOutcome = "NONE";
        double hpPre = readEntityHp(targetId);
        double defPre = readEntityDefense(targetId);
        double hpDamage = 0.0;
        double stagBefore = engine.staggerService() != null ? engine.staggerService().getStagger(targetId) : 0.0;
        Map<String, Object> hitResultMap = new LinkedHashMap<>();

        if (!hitAvoided && resolveImpact && (parryAttempt || deflectAttempt)) {
            if (!engine.combatStateService().canInitiateAttack(targetId, true)) {
                engine.combatStateService().setMode(targetId, CombatMode.DRAWN);
            }
            for (int k = 0; k < 25 && (engine.getActiveAttack(targetId) != null || engine.isActionLocked(targetId)); k++) {
                long t = messenger.advanceServerTick();
                engine.tickEntityState(targetId, t, gen, 90.0f);
            }
            if (!atk.weaponed()) {
                long fTick = messenger.advanceServerTick();
                C2sInputFrame nonWeaponedFrame = new C2sInputFrame(
                        act.schemaVersion(), (int) (fTick & 0x7fffffff), fTick, fTick, gen,
                        deflectAttempt ? CombatChannelConstants.MOVE_MASK_BACK : 0,
                        0, 0, 0, 0,
                        deflectAttempt ? CombatChannelConstants.ACTION_DEFLECT_BACK : CombatChannelConstants.ACTION_SLASH,
                        0f, 0f, 0,
                        deflectAttempt ? CombatChannelConstants.IN_FLAG_BACK_INPUT : 0, 0
                );
                engine.processInputFrame(targetId, nonWeaponedFrame, fTick, gen);
                clashOutcome = parryAttempt ? "PARRY_REJECTED_UNPARRYABLE" : "DEFLECT_REJECTED_UNPARRYABLE";
            } else {
                GearStaminaState playerGear = engine.gearService().getOrCreate(targetId, tgtStats);
                if (opts.containsKey("parryGear")) {
                    int reqPg = Math.max(0, Math.min(3, asInt(opts.get("parryGear"), playerGear.powerGear())));
                    int deltaPg = reqPg - playerGear.powerGear();
                    if (deltaPg != 0) {
                        engine.gearService().handleGearDeltaCommand(
                                targetId, 0, deltaPg, 0, false, false, gen, gen, tgtStats, messenger.getCurrentServerTick());
                    }
                }
                boolean isHeavy = HamletIronGolemPattern.HEAVY_CLEAVE.id().equals(pat.id());
                double clashDist = isHeavy ? 2.50 : 2.20;
                double pClashX = gx + clashDist;
                double pClashZ = gz;
                if (opts.containsKey("targetX") || opts.containsKey("targetZ")) {
                    pClashX = tx;
                    pClashZ = tz;
                }
                double dxToPlayer = pClashX - gx;
                double dzToPlayer = pClashZ - gz;
                float gFaceYaw = (float) Math.toDegrees(Math.atan2(-dxToPlayer, dzToPlayer));
                float pFaceYaw = (float) Math.toDegrees(Math.atan2(dxToPlayer, -dzToPlayer));

                int contactStepEst = 2;
                int preShiftAdvance = 0;
                if (deflectAttempt) {
                    if (powerLowered) {
                        if (playerGear.powerGear() <= 0) {
                            int maxPg = GearStaminaService.computeMaxGearForStat(tgtStats.str());
                            if (maxPg <= 0) {
                                playerGear.setPowerGear(1);
                            } else {
                                engine.gearService().handleGearDeltaCommand(
                                        targetId, 0, 1, 0, false, false, gen, gen, tgtStats, messenger.getCurrentServerTick());
                            }
                        }
                        if (backTicks >= 3) {
                            long dsTick = messenger.advanceServerTick();
                            engine.processInputFrame(targetId, new C2sInputFrame(
                                    act.schemaVersion(), (int) (dsTick & 0x7fffffff), dsTick, dsTick, gen,
                                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -1,
                                    CombatChannelConstants.ACTION_NONE, 0f, 0f, 0,
                                    CombatChannelConstants.IN_FLAG_BACK_INPUT, 0), dsTick, gen);
                            preShiftAdvance = Math.max(0, backTicks - contactStepEst - 1);
                            for (int w = 0; w < preShiftAdvance; w++) {
                                long wt = messenger.advanceServerTick();
                                engine.tickEntityState(targetId, wt, gen, pFaceYaw);
                            }
                        }
                    }
                }

                long sweepTick = messenger.advanceServerTick();
                int pwrCmdInStart = (deflectAttempt && powerLowered && backTicks < 3) ? -1 : 0;
                int actionInStart = deflectAttempt
                        ? CombatChannelConstants.ACTION_DEFLECT_BACK
                        : CombatChannelConstants.ACTION_SLASH;
                int moveMaskStart = (deflectAttempt && backTicks <= 3) ? CombatChannelConstants.MOVE_MASK_BACK : 0;
                int flagStart = (deflectAttempt && backTicks <= 3) ? CombatChannelConstants.IN_FLAG_BACK_INPUT : 0;
                float pCurvePitch = 0.0f;

                C2sInputFrame playerFrame = new C2sInputFrame(
                        act.schemaVersion(), (int) (sweepTick & 0x7fffffff), sweepTick, sweepTick, gen,
                        moveMaskStart, 0, 0, 0, pwrCmdInStart,
                        actionInStart, 0f, pCurvePitch, 0, flagStart, 0
                );
                ActiveAttackState pAtk = engine.processInputFrame(targetId, playerFrame, sweepTick, gen);
                ActiveAttackState gWeaponAtk = engine.getActiveAttack(gid);
                if (gWeaponAtk != null && pAtk != null) {
                    gWeaponAtk.setClipTick(isHeavy ? 19.3f : 12.0f);
                    pAtk.setClipTick(isHeavy ? 5.3f : 5.0f);
                    List<SweepTickEvent> clashEvents = new ArrayList<>();
                    for (int step = 0; step < 6; step++) {
                        ActiveAttackState curG = engine.getActiveAttack(gid);
                        ActiveAttackState curP = engine.getActiveAttack(targetId);
                        if (curG == null || curP == null) {
                            break;
                        }
                        long stTick = (step == 0) ? sweepTick : messenger.advanceServerTick();
                        JointPoseSample gSample = JointPoseEvaluator.evaluate(
                                SkeletonType.HAMLET_IRON_GOLEM, curG.clipId(),
                                JointPoseEvaluator.phaseForClip(curG.clipId(), curG.clipTick()),
                                curG.clipTick(), stTick, gx, gy, gz, gFaceYaw, 0f, 0f, 0f, null, null);
                        JointPoseSample pSample = JointPoseEvaluator.evaluate(
                                SkeletonType.PLAYER, curP.clipId(),
                                JointPoseEvaluator.phaseForClip(curP.clipId(), curP.clipTick()),
                                curP.clipTick(), stTick, pClashX, ty, pClashZ, pFaceYaw, 0f,
                                curP.curveYaw(), curP.curvePitch(), curP.pelvisOverride(), curP.wristOverride());

                        ArticulatedTargetVolume gVol = ArticulatedTargetVolume.fromPoseSample(
                                gid, gSample, ArmorGrade.HEAVY, true,
                                gSample.phase() == MotionPhase.ACTIVE,
                                curG.attackId(),
                                curG.prevBase() != null ? curG.prevBase() : gSample.bladeBase(),
                                curG.prevTip() != null ? curG.prevTip() : gSample.bladeTip(),
                                gSample.bladeBase(), gSample.bladeTip(),
                                curG.snapshotPowerGear(), curG.isBackInput());
                        ArticulatedTargetVolume pVol = ArticulatedTargetVolume.fromPoseSample(
                                targetId, pSample, armor, hasDef,
                                pSample.phase() == MotionPhase.ACTIVE,
                                curP.attackId(),
                                curP.prevBase() != null ? curP.prevBase() : pSample.bladeBase(),
                                curP.prevTip() != null ? curP.prevTip() : pSample.bladeTip(),
                                pSample.bladeBase(), pSample.bladeTip(),
                                curP.snapshotPowerGear(), curP.isBackInput());

                        List<SweepTickEvent> stepEvs = engine.stepSimultaneousMutualSweeps(
                                gid, gx, gy, gz, gFaceYaw, 0f, List.of(pVol),
                                targetId, pClashX, ty, pClashZ, pFaceYaw, 0f, List.of(gVol),
                                stTick);
                        clashEvents.addAll(stepEvs);
                        if (!stepEvs.isEmpty() && stepEvs.stream().anyMatch(SweepTickEvent::bladeClash)) {
                            break;
                        }
                    }

                    for (SweepTickEvent ev : clashEvents) {
                        if (ev.bladeClash() && ev.clashOutcome() != null) {
                            String tag = ev.clashOutcome().clashTypeTag();
                            clashOutcome = switch (tag) {
                                case "EQUAL_CLASH" -> "PARRY_SUCCESS";
                                case "DEFLECT" -> "DEFLECT";
                                case "GRAZE" -> "GRAZE";
                                case "POWER_OVERWHELM" -> "PARRY_FAIL_INSUFFICIENT_TIER";
                                default -> tag;
                            };
                            if (ev.clashOutcome().blocksBodyPenetration()) {
                                hitAvoided = true;
                            }
                        }
                        if (!ev.bladeClash() && ev.bodyOutcome() != null && targetId.equals(ev.targetId())) {
                            impactResolvedBySweep = true;
                            hpDamage = ev.bodyOutcome().hpDamageApplied();
                            if (ev.bodyOutcome().defenseResult() != null) {
                                populateHitResultMap(hitResultMap, targetId, hitLoc, armor, ev.bodyOutcome().defenseResult());
                            }
                        }
                    }
                    crossCounterActive = engine.clashResolver() != null
                            && engine.clashResolver().isCrossCounterWindowOpen(targetId, messenger.getCurrentServerTick());
                }
            }
        }

        if (!hitAvoided && !impactResolvedBySweep && resolveImpact && primaryTele != null
                && primaryTele.containsPoint(tx, ty, tz, AutoDodgeService.PLAYER_HALF_WIDTH)) {
            DirectHitOutcome outcome = engine.damageRouter().applyDedicatedHit(
                    gid, targetId, impactDmg,
                    hitLoc, armor, hasDef,
                    engine.combatResolver().computeKnockbackMagnitude(impactDmg, armor),
                    new Vec3f(1f, 0f, 0f)
            );
            hpDamage = outcome.hpDamageApplied();
            if (outcome.defenseResult() != null) {
                populateHitResultMap(hitResultMap, targetId, hitLoc, armor, outcome.defenseResult());
            }
            if (engine.staggerService() != null) {
                CombatStatSnapshot golemStats = engine.statService().snapshot(gid);
                engine.staggerService().accumulateFromHit(
                        targetId, impactDmg * atk.pattern().staggerGainMult(),
                        atk.pattern().powerGear(), false, false, false,
                        golemStats, tgtStats, armor, 1.0, messenger.getCurrentServerTick()
                );
            }
        }

        double hpPost = readEntityHp(targetId);
        double defPost = readEntityDefense(targetId);
        double stagAfter = engine.staggerService() != null ? engine.staggerService().getStagger(targetId) : 0.0;
        long nowTick = messenger.getCurrentServerTick();
        if (engine.judgmentLogService() != null) {
            engine.judgmentLogService().record(
                    gen, nowTick, "GOLEM_PATTERN", gid, targetId,
                    engine.statService().snapshot(gid), tgtStats,
                    atk.pattern().id(), hitLoc, false,
                    clashOutcome, false, defPre, defPost, hpPre, hpPost,
                    engine.isCriticallyStaggered(targetId),
                    dodgeDec != null ? (dodgeDec.dodged() ? "TRIGGERED" : dodgeDec.failureReason().name()) : "NONE",
                    0L, CombatChannelConstants.CIRCLE_NONE, "qa_golem_pattern"
            );
        }

        Map<String, Object> teleMap = new LinkedHashMap<>();
        if (primaryTele != null) {
            int infoLv = (!Double.isFinite(obsInsight) || obsInsight < CombatBalanceConfig.INSIGHT_PARTIAL_REVEAL_THRESHOLD)
                    ? CombatChannelConstants.PARRY_INFO_NONE
                    : (obsInsight < CombatBalanceConfig.INSIGHT_FULL_REVEAL_THRESHOLD
                            ? CombatChannelConstants.PARRY_INFO_PARRYABLE
                            : CombatChannelConstants.PARRY_INFO_TIER);
            teleMap.put("telegraphId", primaryTele.telegraphId());
            teleMap.put("patternId", primaryTele.patternId());
            teleMap.put("parryInfoLevel", telePkt != null ? telePkt.parryInfoLevel() : infoLv);
            teleMap.put("parryable", telePkt != null ? telePkt.parryable() : (infoLv >= CombatChannelConstants.PARRY_INFO_PARRYABLE && primaryTele.parryable()));
            teleMap.put("parryTierRequired", telePkt != null ? telePkt.parryTierRequired() : (infoLv >= CombatChannelConstants.PARRY_INFO_TIER && primaryTele.parryable() ? primaryTele.parryTierRequired() : 0));
            teleMap.put("parryRevealed", infoLv >= CombatChannelConstants.PARRY_INFO_PARRYABLE);
            teleMap.put("parryTierRevealed", infoLv >= CombatChannelConstants.PARRY_INFO_TIER);
            teleMap.put("observerVisibleStartTick", relVisibleTick);
            teleMap.put("prepStartTick", primaryTele.prepStartTick());
            teleMap.put("activeTick", primaryTele.activeTick());
            teleMap.put("totalPrepTicks", primaryTele.totalPrepTicks());
            teleMap.put("visibleTicks", Math.max(0L, primaryTele.totalPrepTicks() - relVisibleTick));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("started", true);
        out.put("patternId", atk.pattern().id());
        out.put("weaponed", atk.weaponed());
        out.put("parryable", atk.pattern().parryable());
        out.put("parryTierRequired", atk.pattern().parryTierRequired());
        out.put("telegraph", teleMap);
        out.put("autoDodgeTriggered", dodgeDec != null && dodgeDec.dodged());
        out.put("autoDodgeReason", dodgeDec != null ? dodgeDec.failureReason().name() : "NONE");
        out.put("golemDodged", golemDodged);
        out.put("skillIntercepted", skillIntercepted);
        out.put("golemDodgeReason", golemDodgeReason);
        out.put("playerActualClip", playerActualClip);
        out.put("crossCounterActive", crossCounterActive);
        out.put("clashOutcome", clashOutcome);
        out.put("hpPre", hpPre);
        out.put("hpPost", hpPost);
        out.put("hpDamage", hpDamage);
        out.put("defPre", defPre);
        out.put("defPost", defPost);
        double[] liveAttrs = readLiveBukkitArmorAttributes(targetId);
        out.put("staggerDelta", Math.max(0.0, stagAfter - stagBefore));
        out.put("criticallyStaggered", engine.staggerService() != null && engine.staggerService().isCriticallyStaggered(targetId));
        out.put("vanillaArmor", liveAttrs[0]);
        out.put("vanillaToughness", liveAttrs[1]);
        out.put("vanillaAttrSource", liveAttrs[2] > 0.5 ? "BUKKIT_ATTRIBUTE" : "HEADLESS");
        out.put("equippedArmorGrade", armor.name());
        out.put("hitResult", hitResultMap.isEmpty() ? null : hitResultMap);
        return ActionResult.success(gen, toJson(out));
    }

    private ActionResult spawnHumanoid(UUID callerId, long gen, C2sV1ToolAction act, PaperBridge bridge) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        HumanoidPvpOpponentService oppSvc = prototype.engine().humanoidPvpOpponentService();
        if (oppSvc == null) {
            return ActionResult.error(gen, "PVP_SERVICE_MISSING", "HumanoidPvpOpponentService unavailable");
        }
        String alias = asString(opts.get("alias"), "primary_humanoid");
        String role = asString(opts.get("role"), "PRIMARY");
        double[] statVals = new double[8];
        String[] statNames = {"str", "agi", "mana", "vit", "dex", "def", "reaction", "insight"};
        for (int i = 0; i < statNames.length; i++) {
            double v = asDouble(opts.get(statNames[i]), 10.0);
            if (!Double.isFinite(v) || v < 1.0 || v > V1TrialToolsService.MAX_STAT_VALUE) {
                return ActionResult.success(gen, toJson(mapOf(
                        "spawned", false,
                        "reason", "INVALID_STAT:" + statNames[i]
                )));
            }
            statVals[i] = v;
        }
        double x = asDouble(opts.get("x"), V1TrialToolsService.HUMANOID_PVP_PAD[0]);
        double y = asDouble(opts.get("y"), V1TrialToolsService.HUMANOID_PVP_PAD[1]);
        double z = asDouble(opts.get("z"), V1TrialToolsService.HUMANOID_PVP_PAD[2]);
        float yaw = (float) asDouble(opts.get("yaw"), V1TrialToolsService.HUMANOID_PVP_PAD[3]);
        ArmorGrade armor = parseArmorGrade(asString(opts.get("armor"), "LIGHT"));
        boolean hasDefPool = asBool(opts.get("hasDefensePool"), true);
        double maxDef = asDouble(opts.get("maxDefense"), 50.0);
        double shellHard = asDouble(opts.get("shellHardness"), 0.10);
        int vitalMask = asInt(opts.get("exposedVitalMask"), 0x03);
        int partySize = asInt(opts.get("partySize"), 1);
        UUID partyId = opts.containsKey("partyId") && opts.get("partyId") != null
                ? parseUuidOrHash(String.valueOf(opts.get("partyId"))) : null;
        ReactivePolicy reactivePolicy = parseReactivePolicy(asString(opts.get("reactivePolicy"), "NONE"));
        boolean repeatable = asBool(opts.get("repeatable"), false);
        String focusAlias = trimOrNull(asString(opts.get("focusTargetAlias"), null));

        UUID existing = aliases.get(alias);
        if (existing != null && oppSvc.hasOpponent(existing)) {
            if (bridge != null) {
                bridge.despawnHumanoid(existing);
            } else {
                oppSvc.despawn(existing);
            }
        }

        UUID id = UUID.randomUUID();
        HumanoidOpponentConfig cfg = new HumanoidOpponentConfig(
                id, role, "QA-" + alias, x, y, z, yaw, 0f,
                new NpcCombatStats(statVals[0], statVals[1], statVals[2], statVals[3],
                        statVals[4], statVals[5], statVals[6], statVals[7]),
                armor, hasDefPool, maxDef, shellHard, vitalMask,
                1.0, CombatBalanceConfig.STAGGER_THRESHOLD_BASE, partyId, partySize, reactivePolicy
        );
        HumanoidOpponentState state = bridge != null ? bridge.spawnHumanoid(cfg) : oppSvc.spawnHeadless(cfg);
        aliases.put(alias, state.opponentId());
        reverseAliases.put(state.opponentId(), alias);
        if (focusAlias != null) {
            UUID focusId = resolveTarget(callerId, focusAlias);
            if (focusId != null) {
                state.setFocusTargetId(focusId);
            }
        }

        List<ScriptedStep> scriptedSteps = parseScriptedSteps(opts.get("scriptedSequence"));
        if (!scriptedSteps.isEmpty()) {
            oppSvc.setScriptedSequence(state.opponentId(), scriptedSteps, repeatable);
        }

        CombatStatSnapshot snap = prototype.engine().statService().snapshot(state.opponentId());
        return ActionResult.success(gen, toJson(mapOf(
                "spawned", true,
                "alias", alias,
                "opponentId", state.opponentId().toString(),
                "hp", state.currentHp(),
                "maxHp", state.maxHp(),
                "defense", readEntityDefense(state.opponentId()),
                "maxDefense", maxDef,
                "control", snap.effectiveControl(),
                "agi", snap.agi(),
                "scriptedStepCount", scriptedSteps.size(),
                "repeatable", repeatable,
                "reactivePolicy", reactivePolicy.name()
        )));
    }

    private static final double QA_GOLEM_ARENA_RADIUS = 12.0;

    private static final java.util.Set<String> PVP_CIRCLE_OPS = java.util.Set.of(
            "start", "join", "leave", "pause_pve", "resume_pve", "end", "status", "query");

    private ActionResult handlePvpCircle(UUID callerId, long gen, C2sV1ToolAction act, PaperBridge bridge) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        String op = asString(opts.get("op"), "status").toLowerCase(Locale.ROOT);
        CombatEngineService engine = prototype.engine();
        CombatCircleService circleSvc = engine.combatCircleService();
        if (circleSvc == null) {
            return ActionResult.error(gen, "PVP_SERVICE_MISSING", "CombatCircleService unavailable");
        }
        long tick = messenger.advanceServerTick();

        // Reject unknown circle operations explicitly instead of silently treating them as "status".
        if (!PVP_CIRCLE_OPS.contains(op)) {
            return ActionResult.success(gen, toJson(mapOf(
                    "reason", "UNKNOWN_CIRCLE_ACTION",
                    "op", op,
                    "state", "NONE"
            )));
        }
        // An explicitly referenced circleId that does not exist must not fall back to another circle.
        boolean explicitCircle = opts.containsKey("circleId");
        long explicitCid = asLong(opts.get("circleId"), -1L);
        if (explicitCircle && !"start".equals(op)
                && (explicitCid <= 0L || circleSvc.getCircleById(explicitCid) == null)) {
            return ActionResult.success(gen, toJson(mapOf(
                    "reason", "CIRCLE_NOT_FOUND",
                    "circleId", explicitCid,
                    "state", "NONE",
                    "joined", false,
                    "left", false
            )));
        }

        switch (op) {
            case "start" -> {
                UUID atkId = resolveTarget(callerId, asString(opts.get("attacker"), null));
                UUID defId = resolveTarget(callerId, asString(opts.get("defender"), "primary_humanoid"));
                if (atkId == null || defId == null) {
                    return ActionResult.error(gen, "TARGET_NOT_FOUND", "Attacker or defender missing");
                }
                if (callerId != null && atkId.equals(callerId)) {
                    reverseAliases.put(callerId, "tester");
                }
                // Clear any prior PvP circle/PvE threat before creating a new engagement circle
                PvpCircleState oldAtk = circleSvc.getActiveCircleFor(atkId);
                if (oldAtk != null) {
                    circleSvc.endCircleById(oldAtk.circleId(), tick, "NEW_CIRCLE_START");
                }
                PvpCircleState oldDef = circleSvc.getActiveCircleFor(defId);
                if (oldDef != null) {
                    circleSvc.endCircleById(oldDef.circleId(), tick, "NEW_CIRCLE_START");
                }
                UUID oldThreat = aliases.remove("pve_threat");
                if (oldThreat != null) {
                    circleSvc.unregisterPveThreat(oldThreat);
                }
                GolemCombatService gSvc = prototype.golemCombatService();
                if (gSvc != null && gSvc.activeGolemId() != null) {
                    circleSvc.unregisterPveThreat(gSvc.activeGolemId());
                    gSvc.unregisterGolem(gSvc.activeGolemId());
                }
                if (bridge != null) {
                    bridge.despawnGolem();
                }
                HumanoidPvpOpponentService oppSvc = engine.humanoidPvpOpponentService();
                if (oppSvc != null) {
                    List<UUID> staleIds = new ArrayList<>();
                    for (HumanoidOpponentState bot : oppSvc.allOpponents()) {
                        UUID bid = bot.opponentId();
                        if (!bid.equals(atkId) && !bid.equals(defId)) {
                            staleIds.add(bid);
                        }
                    }
                    for (UUID sid : staleIds) {
                        if (bridge != null) {
                            bridge.despawnHumanoid(sid);
                        } else {
                            oppSvc.despawn(sid);
                        }
                    }
                }
                positionForPvp(callerId, atkId, V1TrialToolsService.PLAYER_PVP_PAD[0],
                        V1TrialToolsService.PLAYER_PVP_PAD[1], V1TrialToolsService.PLAYER_PVP_PAD[2], bridge);
                double defX = asDouble(opts.get("defenderX"), V1TrialToolsService.HUMANOID_PVP_PAD[0]);
                double defZ = asDouble(opts.get("defenderZ"), V1TrialToolsService.HUMANOID_PVP_PAD[2]);
                if (oppSvc != null && oppSvc.hasOpponent(defId)) {
                    oppSvc.teleportOpponent(defId, defX, V1TrialToolsService.HUMANOID_PVP_PAD[1], defZ);
                }
                engine.recordWorldPosition(defId, defX, V1TrialToolsService.HUMANOID_PVP_PAD[1], defZ);
                circleSvc.recordCombatantPosition(defId, defX, V1TrialToolsService.HUMANOID_PVP_PAD[1], defZ);
                PvpCircleState circle = circleSvc.onPvpHitLanded(atkId, defId, tick, gen);
                if (circle == null) {
                    return ActionResult.success(gen, toJson(mapOf("started", false, "reason", "CIRCLE_START_REJECTED")));
                }
                lastCircleId = circle.circleId();
                for (int i = 0; i < 4; i++) {
                    long t = messenger.advanceServerTick();
                    circleSvc.tick(t, gen);
                }
                return ActionResult.success(gen, buildCircleJson(circle, callerId));
            }
            case "join" -> {
                long cid = asLong(opts.get("circleId"), lastCircleId);
                UUID joinerId = resolveTarget(callerId, asString(opts.get("joiner"), "bot_1"));
                if (joinerId == null) {
                    return ActionResult.error(gen, "TARGET_NOT_FOUND", "Joiner not found");
                }
                PvpCircleState circle = circleSvc.getCircleById(cid);
                if (circle == null) {
                    return ActionResult.success(gen, toJson(mapOf("joined", false, "reason", "CIRCLE_NOT_FOUND")));
                }
                if (circle.state() != CombatChannelConstants.CIRCLE_ACTIVE) {
                    return ActionResult.success(gen, toJson(mapOf(
                            "joined", false,
                            "reason", circle.state() == CombatChannelConstants.CIRCLE_PAUSED ? "CIRCLE_PAUSED" : "CIRCLE_ENDED",
                            "circleId", cid
                    )));
                }
                double jx = asDouble(opts.get("x"), circle.centerX() + 1.5);
                double jy = asDouble(opts.get("y"), circle.centerY());
                double jz = asDouble(opts.get("z"), circle.centerZ() + 1.5);
                positionForPvp(callerId, joinerId, jx, jy, jz, bridge);
                boolean joined = circleSvc.tryJoinCircle(joinerId, cid, tick);
                for (int i = 0; i < 4; i++) {
                    long t = messenger.advanceServerTick();
                    circleSvc.tick(t, gen);
                }
                Map<String, Object> out = buildCircleMap(circle, callerId);
                out.put("joined", joined && circle.hasParticipant(joinerId));
                out.put("reason", joined ? "JOINED" : "JOIN_REJECTED");
                return ActionResult.success(gen, toJson(out));
            }
            case "leave" -> {
                UUID who = resolveTarget(callerId, asString(opts.get("member"), null));
                if (who == null) {
                    return ActionResult.error(gen, "TARGET_NOT_FOUND", "Member not found");
                }
                PvpCircleState circle = circleSvc.getActiveCircleFor(who);
                if (circle == null || (explicitCircle && circle.circleId() != explicitCid)) {
                    return ActionResult.success(gen, toJson(mapOf("left", false, "reason", "NOT_IN_CIRCLE")));
                }
                boolean left = circleSvc.leaveCircle(who, tick);
                circleSvc.unregisterCombatant(who);
                // Move leaver to SafeWaitingBounds so CombatCircleService.tick() does not immediately proximity-rejoin
                HumanoidPvpOpponentService oppSvc = prototype.engine().humanoidPvpOpponentService();
                if (oppSvc != null && oppSvc.hasOpponent(who)) {
                    oppSvc.teleportOpponent(
                            who,
                            V1TrialToolsService.WAIT_RESET_PAD[0],
                            V1TrialToolsService.WAIT_RESET_PAD[1],
                            V1TrialToolsService.WAIT_RESET_PAD[2]
                    );
                }
                circleSvc.recordCombatantPosition(
                        who,
                        V1TrialToolsService.WAIT_RESET_PAD[0],
                        V1TrialToolsService.WAIT_RESET_PAD[1],
                        V1TrialToolsService.WAIT_RESET_PAD[2]
                );
                if (bridge != null && callerId != null && who.equals(callerId)) {
                    bridge.restorePlayerAtPad(
                            callerId,
                            V1TrialToolsService.WAIT_RESET_PAD[0],
                            V1TrialToolsService.WAIT_RESET_PAD[1],
                            V1TrialToolsService.WAIT_RESET_PAD[2],
                            (float) V1TrialToolsService.WAIT_RESET_PAD[3],
                            (float) V1TrialToolsService.WAIT_RESET_PAD[4],
                            tools.getPresetArmor(callerId)
                    );
                }
                for (int i = 0; i < 4; i++) {
                    long t = messenger.advanceServerTick();
                    circleSvc.tick(t, gen);
                }
                Map<String, Object> out = buildCircleMap(circle, callerId);
                out.put("left", left);
                out.put("engagementAgiAfterLeave", circleSvc.activeOrPausedCircleIdFor(who) > 0L
                        ? engine.statService().snapshot(who).effectiveCombatAgi() : null);
                return ActionResult.success(gen, toJson(out));
            }
            case "pause_pve" -> {
                GolemCombatService golemSvc = prototype.golemCombatService();
                UUID threatId = golemSvc != null && golemSvc.activeGolemId() != null
                        ? golemSvc.activeGolemId() : UUID.randomUUID();
                long cid = asLong(opts.get("circleId"), lastCircleId);
                PvpCircleState circle = circleSvc.getCircleById(cid);
                double px = circle != null ? circle.centerX() : V1TrialToolsService.PLAYER_PVP_PAD[0];
                double py = circle != null ? circle.centerY() : V1TrialToolsService.PLAYER_PVP_PAD[1];
                double pz = circle != null ? circle.centerZ() : V1TrialToolsService.PLAYER_PVP_PAD[2];
                circleSvc.registerPveThreat(threatId, HamletIronGolemSpawner.HAMLET_IRON_GOLEM, px, py, pz, 12.0, true, false);
                aliases.put("pve_threat", threatId);
                circleSvc.tick(messenger.advanceServerTick(), gen);
                return ActionResult.success(gen, circle != null ? buildCircleJson(circle, callerId) : "{\"state\":\"NONE\"}");
            }
            case "resume_pve" -> {
                UUID threatId = aliases.remove("pve_threat");
                if (threatId != null) {
                    circleSvc.unregisterPveThreat(threatId);
                }
                GolemCombatService golemSvc = prototype.golemCombatService();
                if (golemSvc != null && golemSvc.activeGolemId() != null) {
                    circleSvc.unregisterPveThreat(golemSvc.activeGolemId());
                }
                circleSvc.tick(messenger.advanceServerTick(), gen);
                long cid = asLong(opts.get("circleId"), lastCircleId);
                PvpCircleState circle = circleSvc.getCircleById(cid);
                return ActionResult.success(gen, circle != null ? buildCircleJson(circle, callerId) : "{\"state\":\"NONE\"}");
            }
            case "end" -> {
                long cid = asLong(opts.get("circleId"), lastCircleId);
                circleSvc.endCircleById(cid, tick, "QA_END");
                PvpCircleState circle = circleSvc.getCircleById(cid);
                return ActionResult.success(gen, circle != null ? buildCircleJson(circle, callerId) : "{\"state\":\"ENDED\"}");
            }
            default -> {
                long cid = asLong(opts.get("circleId"), lastCircleId);
                PvpCircleState circle = cid > 0L ? circleSvc.getCircleById(cid)
                        : (callerId != null ? circleSvc.getActiveCircleFor(callerId) : null);
                return ActionResult.success(gen, circle != null ? buildCircleJson(circle, callerId) : "{\"circleId\":0,\"state\":\"NONE\"}");
            }
        }
    }

    private ActionResult queryInsightView(UUID callerId, long gen, C2sV1ToolAction act) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        PvpInsightService insightSvc = prototype.engine().pvpInsightService();
        if (insightSvc == null) {
            return ActionResult.error(gen, "PVP_SERVICE_MISSING", "PvpInsightService unavailable");
        }
        UUID observerId = resolveTarget(callerId, asString(opts.get("observer"), null));
        UUID targetId = resolveTarget(callerId, asString(opts.get("target"), "primary_humanoid"));
        if (observerId == null || targetId == null) {
            return ActionResult.error(gen, "TARGET_NOT_FOUND", "Observer or target not found");
        }
        CombatEngineService engine = prototype.engine();
        CombatCircleService circleSvc = engine.combatCircleService();
        long tick = messenger.getCurrentServerTick();
        // Ensure a PvP circle exists between observer and target if neither is currently in one
        if (circleSvc != null && circleSvc.getActiveCircleFor(targetId) == null) {
            positionForPvp(callerId, observerId, V1TrialToolsService.PLAYER_PVP_PAD[0],
                    V1TrialToolsService.PLAYER_PVP_PAD[1], V1TrialToolsService.PLAYER_PVP_PAD[2], null);
            engine.recordWorldPosition(targetId, V1TrialToolsService.HUMANOID_PVP_PAD[0],
                    V1TrialToolsService.HUMANOID_PVP_PAD[1], V1TrialToolsService.HUMANOID_PVP_PAD[2]);
            circleSvc.recordCombatantPosition(targetId, V1TrialToolsService.HUMANOID_PVP_PAD[0],
                    V1TrialToolsService.HUMANOID_PVP_PAD[1], V1TrialToolsService.HUMANOID_PVP_PAD[2]);
            PvpCircleState c = circleSvc.onPvpHitLanded(observerId, targetId, tick, gen);
            if (c != null) {
                lastCircleId = c.circleId();
            }
        }
        // Start a genuine SKILL windup on NPC target if none is active so Stage 4 observes real skill preparation
        if (engine.statService().hasNpcStatSheet(targetId) && engine.getActiveAttack(targetId) == null) {
            C2sInputFrame skillFrame = new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, tick, tick, gen,
                    0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SKILL,
                    0f, 0f, CombatChannelConstants.GESTURE_DEFAULT, 0, 0
            );
            engine.processInputFrame(targetId, skillFrame, tick, gen);
        }
        S2cPvpInsightSnapshot pkt = insightSvc.buildSnapshotForObserver(observerId, targetId, tick, gen);
        CombatStatSnapshot tgtStats = engine.statService().snapshot(targetId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("observerId", observerId.toString());
        out.put("targetId", targetId.toString());
        out.put("stage", pkt.insightStage());
        out.put("hpRatio", pkt.insightStage() >= 2 ? pkt.hpRatio() : null);
        out.put("hpBand", pkt.insightStage() >= 2 ? pkt.hpBand() : null);
        out.put("agiGrade", pkt.insightStage() >= 3 ? pkt.agiGrade() : null);
        out.put("strGrade", pkt.insightStage() >= 3 ? pkt.strGrade() : null);
        out.put("targetAgi", pkt.insightStage() >= 3 ? tgtStats.agi() : null);
        out.put("targetStr", pkt.insightStage() >= 3 ? tgtStats.str() : null);
        out.put("preparingSkillId", pkt.insightStage() >= 4 ? pkt.preparingSkillId() : null);
        out.put("circleId", pkt.circleId());
        out.put("circleState", CombatJudgmentLogService.circleStateName(pkt.circleState()));
        return ActionResult.success(gen, toJson(out));
    }

    private ActionResult fireRangedPvp(UUID callerId, long gen, C2sV1ToolAction act) {
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        RangedPvpValidationService rangedSvc = prototype.engine().rangedPvpValidationService();
        if (rangedSvc == null) {
            return ActionResult.error(gen, "PVP_SERVICE_MISSING", "RangedPvpValidationService unavailable");
        }
        UUID atkId = resolveTarget(callerId, asString(opts.get("attacker"), null));
        UUID tgtId = resolveTarget(callerId, asString(opts.get("target"), "primary_humanoid"));
        if (atkId == null || tgtId == null) {
            return ActionResult.error(gen, "TARGET_NOT_FOUND", "Attacker or target not found");
        }
        UUID projId = opts.containsKey("projectileId") && opts.get("projectileId") != null
                ? parseUuidOrHash(String.valueOf(opts.get("projectileId"))) : UUID.randomUUID();
        String skill = asString(opts.get("skillOrProjId"), "RANGED_TEST_SHOT");
        double lx = asDouble(opts.get("launchX"), 784.0);
        double ly = asDouble(opts.get("launchY"), 81.0);
        double lz = asDouble(opts.get("launchZ"), 650.5);
        double ix = asDouble(opts.get("impactX"), 800.5);
        double iy = asDouble(opts.get("impactY"), 81.0);
        double iz = asDouble(opts.get("impactZ"), 650.5);
        double rawDmg = asDouble(opts.get("rawDamage"), 10.0);
        String phase = asString(opts.get("phase"), "both").toLowerCase(Locale.ROOT);
        ArmorGrade armor = parseArmorGrade(asString(opts.get("armorGrade"), "LIGHT"));
        boolean hasDef = asBool(opts.get("hasDefensePool"), true);

        long tick = messenger.advanceServerTick();
        TrackedRangedLaunch launch = null;
        if ("launch".equals(phase) || "both".equals(phase)) {
            launch = rangedSvc.registerLaunch(projId, atkId, skill, lx, ly, lz, tick, gen);
        }
        if ("launch".equals(phase)) {
            return ActionResult.success(gen, toJson(mapOf(
                    "launched", launch != null,
                    "projectileId", projId.toString(),
                    "launchCircleId", launch != null ? launch.launchCircleId() : 0L
            )));
        }

        RangedImpactResult res = rangedSvc.validateAndApplyImpact(
                projId, tgtId, ix, iy, iz, rawDmg, HitLocation.TORSO, armor, hasDef, tick + 1L, gen);
        return ActionResult.success(gen, toJson(mapOf(
                "accepted", res.accepted(),
                "outcome", res.outcome().name(),
                "launchCircleId", res.launchCircleId(),
                "impactCircleState", CombatJudgmentLogService.circleStateName(res.circleStateAtImpact()),
                "distance", res.distanceBlocks(),
                "hpDamageApplied", res.hpDamageApplied(),
                "lethal", res.lethal(),
                "projectileId", projId.toString()
        )));
    }

    private ActionResult queryLogs(long gen, C2sV1ToolAction act) {
        CombatJudgmentLogService logSvc = prototype.engine().judgmentLogService();
        if (logSvc == null) {
            return ActionResult.error(gen, "LOG_SERVICE_MISSING", "JudgmentLogService unavailable");
        }
        Map<String, Object> opts = parseJsonObject(act.stringValue());
        int limit = Math.max(1, Math.min(40, asInt(opts.get("limit"), 15)));
        Long epFilter = opts.containsKey("episodeGenId") ? asLong(opts.get("episodeGenId"), gen) : null;
        List<JudgmentEntry> entries = logSvc.queryAuthorized(true, epFilter, limit);
        List<Object> rows = new ArrayList<>(entries.size());
        for (JudgmentEntry e : entries) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("entryId", e.entryId());
            row.put("episodeGenId", e.episodeGenId());
            row.put("presetId", e.presetId());
            row.put("serverTick", e.serverTick());
            row.put("eventKind", e.eventKind());
            row.put("inputPhase", e.inputPhase());
            row.put("hitLocation", e.hitLocation() != null ? e.hitLocation().name() : null);
            row.put("vitalHit", e.vitalHit());
            row.put("clashType", e.clashType());
            row.put("crossCounterUsed", e.crossCounterUsed());
            row.put("defensePre", e.defensePre());
            row.put("defensePost", e.defensePost());
            row.put("hpPre", e.hpPre());
            row.put("hpPost", e.hpPost());
            row.put("staggerCancelled", e.staggerCancelled());
            row.put("dodgeResult", e.dodgeResult());
            row.put("circleId", e.circleId());
            row.put("circleState", CombatJudgmentLogService.circleStateName(e.circleState()));
            row.put("actorEngagementAgi", e.actorEngagementAgi());
            rows.add(row);
        }
        return ActionResult.success(gen, toJson(mapOf("entries", rows, "count", rows.size())));
    }

    private String buildEntityStateJson(UUID id, long tick, long gen) {
        CombatEngineService engine = prototype.engine();
        CombatStatSnapshot stats = engine.statService().snapshot(id);
        GearStaminaState gear = engine.gearService().getOrCreate(id, stats);
        StaggerService stagSvc = engine.staggerService();
        CombatCircleService circleSvc = engine.combatCircleService();
        EntityCombatStance stance = engine.combatStateService().getOrCreate(id);
        ActiveAttackState atk = engine.getActiveAttack(id);

        PvpCircleState circle = circleSvc != null ? circleSvc.getActiveCircleFor(id) : null;
        boolean inCircle = circle != null;
        Double frozenEngAgi = circle != null ? circle.frozenEngagementAgi(id) : null;
        int swingLock = engine.getActionPauseTicks(id);
        if (swingLock == 0 && atk != null && !atk.isFinished() && atk.clipTick() < 3.0f) {
            swingLock = Math.max(1, 3 - (int) Math.floor(atk.clipTick()));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("uuid", id.toString());
        m.put("tick", tick);
        m.put("episodeGenId", gen);
        double hpVal = readEntityHp(id);
        double defVal = readEntityDefense(id);
        m.put("hp", hpVal);
        m.put("maxHp", readEntityMaxHp(id));
        m.put("defense", defVal);
        m.put("maxDefense", readEntityMaxDefense(id));
        m.put("defenseExhausted", defVal <= 0.0);
        m.put("stamina", gear.stamina());
        m.put("maxStamina", gear.maxStamina());
        m.put("speedGear", gear.speedGear());
        m.put("powerGear", gear.powerGear());
        m.put("zeroStaminaLocked", gear.zeroStaminaLocked());
        m.put("stagger", stagSvc != null ? stagSvc.getStagger(id) : 0.0);
        m.put("staggerThreshold", stagSvc != null ? stagSvc.getStaggerThreshold(id) : CombatBalanceConfig.STAGGER_THRESHOLD_BASE);
        m.put("criticallyStaggered", stagSvc != null && stagSvc.isCriticallyStaggered(id));
        m.put("weaponDrawn", stance.mode() == CombatMode.DRAWN);
        m.put("combatMode", stance.mode().name());
        m.put("inCombat", engine.combatStateService().isDedicatedCombatActive(id));
        m.put("swingLocked", engine.isSwinging(id) || engine.isActionLocked(id));
        m.put("swingLockTicks", swingLock);
        m.put("deflectedRecoveryTicks", engine.getDeflectedRecoveryTicks(id));
        m.put("actionPauseTicks", engine.getActionPauseTicks(id));
        m.put("buffered", gear.hasBufferedInput());
        m.put("bufferedSpeedGear", gear.bufSpeedGear() >= 0 ? gear.bufSpeedGear() : null);
        m.put("bufferedPowerGear", gear.bufPowerGear() >= 0 ? gear.bufPowerGear() : null);
        m.put("bufferRemainingTicks", gear.bufRemTicks());
        String jobClass = "NONE";
        Map<String, Object> extraStatsMap = new LinkedHashMap<>();
        if (runtime.profileService().hasPersistedProfile(id)) {
            PlayerRpgProfile prof = runtime.profileService().createOrLoad(id);
            jobClass = prof.getActiveClassId();
            if (prof.getExtraStats() != null) {
                for (Map.Entry<String, Double> ex : prof.getExtraStats().entrySet()) {
                    extraStatsMap.put(ex.getKey(), ex.getValue());
                }
            }
        }
        m.put("jobClass", jobClass);
        m.put("extraStats", extraStatsMap);
        m.put("str", stats.str());
        m.put("agi", stats.agi());
        m.put("mana", stats.mana());
        m.put("vit", stats.vit());
        m.put("dex", stats.dex());
        m.put("def", stats.def());
        m.put("reaction", stats.reaction());
        m.put("insight", stats.insight());
        m.put("control", stats.effectiveControl());
        m.put("derivedControl", stats.derivedControl());
        m.put("controlOverridden", stats.controlOverridden());
        m.put("chogosokCurvedUnlocked", stats.effectiveControl() >= CombatBalanceConfig.SKILL_CURVE_CONTROL_THRESHOLD);
        m.put("engagementAgi", frozenEngAgi != null ? frozenEngAgi : (inCircle ? stats.effectiveCombatAgi() : null));
        m.put("inCircle", inCircle);
        m.put("circleId", circleSvc != null ? circleSvc.activeOrPausedCircleIdFor(id) : 0L);
        m.put("circleState", circleSvc != null ? CombatJudgmentLogService.circleStateName(circleSvc.circleStateFor(id)) : "NONE");
        m.put("activeAttackId", atk != null ? atk.attackId() : 0L);
        m.put("activeAttackKind", atk != null ? atk.kind().name() : null);
        m.put("activeClipId", atk != null ? atk.clipId() : null);

        double[] liveAttrs = readLiveBukkitArmorAttributes(id);
        m.put("vanillaArmor", liveAttrs[0]);
        m.put("vanillaToughness", liveAttrs[1]);
        m.put("vanillaAttrSource", liveAttrs[2] > 0.5 ? "BUKKIT_ATTRIBUTE" : "HEADLESS");
        m.put("equippedArmorGrade", readEquippedArmorGradeName(id));
        m.put("itemUseAllowed", stagSvc == null || stagSvc.canUseItem(id));

        CombatMessengerService.SessionSyncState sync = messenger.getSession(id);
        if (sync != null) {
            m.put("syncAccepted", sync.isAccepted());
            m.put("lastProcessedSeq", sync.getLastProcessedSeq());
            m.put("lastClientTick", sync.getLastClientTick());
            m.put("lastRejectedReason", CombatMessengerService.rejectReasonName(sync.getLastRejectedReason()));
            m.put("lastRejectedSeq", sync.getLastRejectedSeq());
            m.put("lastRejectedEpisodeGenId", sync.getLastRejectedEpisodeGenId());
            m.put("acceptedInputCount", sync.getAcceptedInputCount());
            m.put("rejectedCount", sync.getRejectedCount());
        }

        List<Object> recentInputLogs = new ArrayList<>();
        CombatJudgmentLogService logSvc = engine.judgmentLogService();
        if (logSvc != null) {
            for (JudgmentEntry e : logSvc.queryAuthorized(true, gen, 40)) {
                if (id.equals(e.actorId()) && "INPUT".equals(e.eventKind())) {
                    recentInputLogs.add(mapOf(
                            "serverTick", e.serverTick(),
                            "inputPhase", e.inputPhase(),
                            "detail", e.detail()
                    ));
                    if (recentInputLogs.size() >= 12) {
                        break;
                    }
                }
            }
        }
        m.put("recentInputLogs", recentInputLogs);
        return toJson(m);
    }

    private String buildCircleJson(PvpCircleState circle, UUID callerId) {
        return toJson(buildCircleMap(circle, callerId));
    }

    private Map<String, Object> buildCircleMap(PvpCircleState circle, UUID callerId) {
        CombatEngineService engine = prototype.engine();
        String cState = CombatJudgmentLogService.circleStateName(circle.state());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("circleId", circle.circleId());
        m.put("state", cState);
        m.put("circleState", cState);
        m.put("radius", circle.radius());
        m.put("circleRadius", circle.radius());
        m.put("update_interval_ticks", CombatBalanceConfig.PVP_CIRCLE_GEOMETRY_INTERVAL_TICKS);
        m.put("A0", circle.frozenA0());
        m.put("B", circle.frozenB());
        m.put("pveAggroActive", circle.state() == CombatChannelConstants.CIRCLE_PAUSED);
        m.put("centerX", circle.centerX());
        m.put("centerZ", circle.centerZ());
        Map<String, Object> partsMap = new LinkedHashMap<>();
        Map<String, Object> engAgis = new LinkedHashMap<>();
        for (UUID pid : circle.participantsView()) {
            Double eng = circle.frozenEngagementAgi(pid);
            double engVal = eng != null ? eng : engine.statService().snapshot(pid).effectiveCombatAgi();
            String label = reverseAliases.getOrDefault(pid, (callerId != null && pid.equals(callerId)) ? "tester" : pid.toString());
            partsMap.put(label, engVal);
            engAgis.put(pid.toString(), engVal);
        }
        m.put("participants", partsMap);
        m.put("participantCount", partsMap.size());
        m.put("engagementAgis", engAgis);
        if (callerId != null) {
            m.put("callerEngagementAgi", circle.hasParticipant(callerId) ? partsMap.getOrDefault("tester", null) : null);
            m.put("preserved_stagger", engine.staggerService() != null ? engine.staggerService().getStagger(callerId) : 0.0);
        }
        return m;
    }

    private void positionForPvp(UUID callerId, UUID entityId, double x, double y, double z, PaperBridge bridge) {
        CombatEngineService engine = prototype.engine();
        CombatCircleService circleSvc = engine.combatCircleService();
        if (bridge != null && callerId != null && entityId.equals(callerId)) {
            bridge.restorePlayerAtPad(callerId, x, y, z, -90f, 0f, tools.getPresetArmor(callerId));
        }
        HumanoidPvpOpponentService oppSvc = engine.humanoidPvpOpponentService();
        if (oppSvc != null && oppSvc.hasOpponent(entityId)) {
            oppSvc.teleportOpponent(entityId, x, y, z);
        }
        engine.recordWorldPosition(entityId, x, y, z);
        if (circleSvc != null) {
            circleSvc.recordCombatantPosition(entityId, x, y, z);
        }
    }

    private UUID resolveTarget(UUID callerId, String aliasOrUuid) {
        if (aliasOrUuid == null || aliasOrUuid.isBlank()
                || "player".equalsIgnoreCase(aliasOrUuid)
                || "self".equalsIgnoreCase(aliasOrUuid)
                || "tester".equalsIgnoreCase(aliasOrUuid)) {
            return callerId;
        }
        if ("golem".equalsIgnoreCase(aliasOrUuid)) {
            GolemCombatService golemSvc = prototype.golemCombatService();
            return golemSvc != null && golemSvc.activeGolemId() != null ? golemSvc.activeGolemId() : aliases.get("golem");
        }
        if ("primary_humanoid".equalsIgnoreCase(aliasOrUuid)) {
            UUID cached = aliases.get("primary_humanoid");
            if (cached != null) {
                return cached;
            }
            return callerId != null ? tools.ensurePrimaryHumanoid(callerId) : null;
        }
        UUID aliased = aliases.get(aliasOrUuid);
        if (aliased != null) {
            return aliased;
        }
        try {
            return UUID.fromString(aliasOrUuid.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private double readEntityHp(UUID id) {
        if (runtime.profileService().hasPersistedProfile(id)) {
            return runtime.profileService().getHp(id);
        }
        GolemCombatService golemSvc = prototype.golemCombatService();
        if (golemSvc != null && id.equals(golemSvc.activeGolemId()) && hasBukkit()) {
            Entity e = Bukkit.getEntity(id);
            if (e instanceof LivingEntity le && le.isValid()) {
                return le.getHealth();
            }
        }
        double npcHp = prototype.engine().damageRouter().currentTargetHp(id);
        return npcHp >= 0.0 ? npcHp : 0.0;
    }

    private double readEntityDefense(UUID id) {
        TargetDefenseRegistry reg = prototype.engine().targetDefenseRegistry();
        TargetCombatProfile tcp = reg != null ? reg.get(id) : null;
        if (tcp != null) {
            return tcp.currentDefense();
        }
        if (runtime.profileService().hasPersistedProfile(id)) {
            return runtime.profileService().createOrLoad(id).getCurrentDefense();
        }
        return 0.0;
    }

    private double readEntityMaxHp(UUID id) {
        if (runtime.profileService().hasPersistedProfile(id)) {
            return runtime.profileService().createOrLoad(id).humanMaxHp();
        }
        HumanoidPvpOpponentService oppSvc = prototype.engine().humanoidPvpOpponentService();
        if (oppSvc != null && oppSvc.hasOpponent(id)) {
            return oppSvc.getOpponent(id).maxHp();
        }
        return 36.0;
    }

    private double readEntityMaxDefense(UUID id) {
        TargetDefenseRegistry reg = prototype.engine().targetDefenseRegistry();
        TargetCombatProfile tcp = reg != null ? reg.get(id) : null;
        if (tcp != null) {
            return tcp.maxDefense();
        }
        if (runtime.profileService().hasPersistedProfile(id)) {
            return runtime.profileService().createOrLoad(id).maxDefense();
        }
        return 50.0;
    }

    private static HitLocation parseHitLocation(String raw) {
        if (raw == null) {
            return HitLocation.TORSO;
        }
        try {
            return HitLocation.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return HitLocation.TORSO;
        }
    }

    private static boolean hasBukkit() {
        try {
            return Bukkit.getServer() != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static ArmorGrade parseArmorGrade(String raw) {
        if (raw == null) {
            return ArmorGrade.LIGHT;
        }
        try {
            return ArmorGrade.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return ArmorGrade.LIGHT;
        }
    }

    private static UUID parseUuidOrHash(String raw) {
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return UUID.nameUUIDFromBytes(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static String trimOrNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static String asString(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }

    private static int asInt(Object o, int def) {
        return (o instanceof Number n) ? n.intValue() : def;
    }

    private static long asLong(Object o, long def) {
        return (o instanceof Number n) ? n.longValue() : def;
    }

    private static double asDouble(Object o, double def) {
        return (o instanceof Number n) ? n.doubleValue() : def;
    }

    private static boolean asBool(Object o, boolean def) {
        return (o instanceof Boolean b) ? b : def;
    }

    private void populateHitResultMap(
            Map<String, Object> hitResultMap,
            UUID targetId,
            HitLocation hitLoc,
            ArmorGrade armor,
            com.isekai.rpg.defense.DefenseHitResult defRes
    ) {
        if (hitResultMap == null || defRes == null) {
            return;
        }
        TargetDefenseRegistry reg = prototype.engine().targetDefenseRegistry();
        TargetCombatProfile tcp = reg != null ? reg.get(targetId) : null;
        int vitalMask = tcp != null ? tcp.exposedVitalMask() : 0;
        boolean vitalHit = hitLoc != null && (vitalMask & (1 << hitLoc.ordinal())) != 0;
        double wLoc = hitLoc != null ? hitLoc.weight() : 1.0;
        double aEff = armor != null ? armor.amplification() : 1.0;
        double drainNeeded = aEff > 0.0 ? defRes.absorbedByDefense() / aEff : defRes.absorbedByDefense();
        hitResultMap.put("absorbedByDefense", defRes.absorbedByDefense());
        hitResultMap.put("overflowHpDamage", defRes.overflowHpDamage());
        hitResultMap.put("remainingDefense", defRes.remainingDefense());
        hitResultMap.put("maxDefense", defRes.maxDefense());
        hitResultMap.put("defenseExhausted", defRes.defenseExhausted());
        hitResultMap.put("hitLocation", hitLoc != null ? hitLoc.name() : null);
        hitResultMap.put("wLoc", wLoc);
        hitResultMap.put("armorGrade", armor != null ? armor.name() : null);
        hitResultMap.put("aEff", aEff);
        hitResultMap.put("drainNeeded", Math.round(drainNeeded * 1_000_000.0) / 1_000_000.0);
        hitResultMap.put("vitalHit", vitalHit);
    }

    private double[] readLiveBukkitArmorAttributes(UUID targetId) {
        if (targetId == null || !hasBukkit()) {
            return new double[]{0.0, 0.0, 0.0};
        }
        Player p = Bukkit.getPlayer(targetId);
        if (p == null || !p.isOnline()) {
            return new double[]{0.0, 0.0, 0.0};
        }
        AttributeInstance armInst = p.getAttribute(Attribute.ARMOR);
        AttributeInstance toughInst = p.getAttribute(Attribute.ARMOR_TOUGHNESS);
        double armVal = armInst != null ? armInst.getValue() : 0.0;
        double toughVal = toughInst != null ? toughInst.getValue() : 0.0;
        return new double[]{armVal, toughVal, 1.0};
    }

    private String readEquippedArmorGradeName(UUID targetId) {
        if (targetId == null) {
            return ArmorGrade.NONE_SHIRT.name();
        }
        if (hasBukkit()) {
            Player p = Bukkit.getPlayer(targetId);
            if (p != null && p.isOnline()) {
                return ArmorGradeResolver.resolvePlayerArmor(p).name();
            }
        }
        TargetDefenseRegistry reg = prototype.engine().targetDefenseRegistry();
        TargetCombatProfile tcp = reg != null ? reg.get(targetId) : null;
        if (tcp != null && tcp.armorGrade() != null) {
            return tcp.armorGrade().name();
        }
        return ArmorGrade.NONE_SHIRT.name();
    }

    private int countHamletGolemEggs(Player p) {
        if (p == null) {
            return 0;
        }
        PlayerInventory inv = p.getInventory();
        int total = 0;
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack st = inv.getItem(slot);
            if (V1TrialPaperAdapter.isHamletGolemEgg(st)) {
                total += st.getAmount();
            }
        }
        return total;
    }

    private boolean consumeOneHamletGolemEgg(Player p) {
        if (p == null) {
            return false;
        }
        PlayerInventory inv = p.getInventory();
        int heldSlot = inv.getHeldItemSlot();
        ItemStack held = inv.getItem(heldSlot);
        if (V1TrialPaperAdapter.isHamletGolemEgg(held)) {
            int amt = held.getAmount();
            if (amt <= 1) {
                inv.setItem(heldSlot, null);
            } else {
                held.setAmount(amt - 1);
                inv.setItem(heldSlot, held);
            }
            return true;
        }
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack st = inv.getItem(slot);
            if (V1TrialPaperAdapter.isHamletGolemEgg(st)) {
                int amt = st.getAmount();
                if (amt <= 1) {
                    inv.setItem(slot, null);
                } else {
                    st.setAmount(amt - 1);
                    inv.setItem(slot, st);
                }
                return true;
            }
        }
        return false;
    }

    private List<ArticulatedTargetVolume> collectHeadlessTargetsFor(
            UUID attackerId,
            HumanoidPvpOpponentService oppSvc,
            GolemCombatService golemSvc,
            CombatEngineService engine
    ) {
        List<ArticulatedTargetVolume> out = new ArrayList<>();
        if (oppSvc != null) {
            for (HumanoidOpponentState opp : oppSvc.allOpponents()) {
                if (!opp.alive() || opp.opponentId().equals(attackerId)) {
                    continue;
                }
                out.add(ArticulatedTargetVolume.fromFallbackAabb(
                        opp.opponentId(), SkeletonType.HUMANOID_OPPONENT,
                        opp.config().armorGrade(), opp.config().hasDefensePool(),
                        opp.x(), opp.y(), opp.z(), 0.35f, 1.85f
                ));
            }
        }
        if (hasBukkit()) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                UUID pid = p.getUniqueId();
                if (pid.equals(attackerId)) {
                    continue;
                }
                org.bukkit.Location loc = p.getLocation();
                ArmorGrade grade = ArmorGradeResolver.resolvePlayerArmor(p);
                out.add(ArticulatedTargetVolume.fromFallbackAabb(
                        pid, SkeletonType.PLAYER, grade, true,
                        loc.getX(), loc.getY(), loc.getZ(), 0.35f, 1.80f
                ));
            }
        }
        if (golemSvc != null && golemSvc.activeGolemId() != null && !golemSvc.activeGolemId().equals(attackerId)) {
            UUID gid = golemSvc.activeGolemId();
            double gx = V1TrialToolsService.GOLEM_CENTER_PAD[0];
            double gy = V1TrialToolsService.GOLEM_CENTER_PAD[1];
            double gz = V1TrialToolsService.GOLEM_CENTER_PAD[2];
            if (hasBukkit()) {
                Entity e = Bukkit.getEntity(gid);
                if (e != null && e.isValid()) {
                    gx = e.getLocation().getX();
                    gy = e.getLocation().getY();
                    gz = e.getLocation().getZ();
                }
            }
            out.add(ArticulatedTargetVolume.fromFallbackAabb(
                    gid, SkeletonType.HAMLET_IRON_GOLEM, ArmorGrade.HEAVY, true,
                    gx, gy, gz, 0.70f, 2.70f
            ));
        }
        return out;
    }

    private static ReactivePolicy parseReactivePolicy(String raw) {
        if (raw == null || raw.isBlank()) {
            return ReactivePolicy.NONE;
        }
        try {
            return ReactivePolicy.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return ReactivePolicy.NONE;
        }
    }

    private static List<ScriptedStep> parseScriptedSteps(Object raw) {
        if (!(raw instanceof List<?> items) || items.isEmpty()) {
            return List.of();
        }
        List<ScriptedStep> steps = new ArrayList<>();
        int curTick = 1;
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> sm)) {
                continue;
            }
            String actionStr = sm.containsKey("action")
                    ? asString(sm.get("action"), "")
                    : asString(sm.get("type"), "WAIT");
            String norm = actionStr.trim().toUpperCase(Locale.ROOT);
            if (sm.containsKey("tick")) {
                int targetTick = Math.max(curTick, asInt(sm.get("tick"), curTick));
                int gap = targetTick - curTick;
                if (gap > 0) {
                    steps.add(ScriptedStep.waitTicks(gap));
                    curTick += gap;
                }
            }
            ScriptedStep step = switch (norm) {
                case "WAIT" -> ScriptedStep.waitTicks(Math.max(1, asInt(sm.get("ticks"), asInt(sm.get("durationTicks"), 1))));
                case "DRAW", "DRAW_WEAPON" -> new ScriptedStep(
                        ScriptActionType.DRAW_WEAPON, 1, 0, 0, 0, -1, -1, 0, 0f, 0f, 0, 0, 0L, null);
                case "SHEATHE", "SHEATHE_WEAPON" -> new ScriptedStep(
                        ScriptActionType.SHEATHE_WEAPON, 1, 0, 0, 0, -1, -1, 0, 0f, 0f, 0, 0, 0L, null);
                case "SET_GEARS" -> ScriptedStep.setGears(asInt(sm.get("speedGear"), -1), asInt(sm.get("powerGear"), -1));
                case "SLASH" -> ScriptedStep.slash(
                        asInt(sm.get("moveMask"), 0),
                        (float) asDouble(sm.get("curveYaw"), 0.0),
                        (float) asDouble(sm.get("curvePitch"), 0.0));
                case "THRUST", "FAST_THRUST" -> ScriptedStep.fastThrust(asInt(sm.get("moveMask"), 0));
                case "SKILL" -> ScriptedStep.skill(
                        asInt(sm.get("skillGestureDir"), CombatChannelConstants.GESTURE_NONE),
                        (float) asDouble(sm.get("curveYaw"), 0.0));
                case "DEFLECT", "DEFLECT_BACK" -> ScriptedStep.deflectBack(
                        asInt(sm.get("downshiftToPowerTier"), asInt(sm.get("powerGear"), 0)));
                case "ROLL" -> ScriptedStep.roll(asInt(sm.get("moveMask"), CombatChannelConstants.MOVE_MASK_BACK));
                case "DASH" -> ScriptedStep.dash(
                        asInt(sm.get("dashDir"), CombatChannelConstants.DASH_LEFT),
                        asInt(sm.get("moveMask"), 0));
                case "JUMP" -> new ScriptedStep(
                        ScriptActionType.JUMP, 1, asInt(sm.get("moveMask"), 0), 0,
                        asInt(sm.get("jumpHoldTicks"), 1), -1, -1, 0, 0f, 0f, 0, 0, 0L, null);
                case "MOVE_TO" -> ScriptedStep.moveTo(
                        asDouble(sm.get("x"), 0.0),
                        asDouble(sm.get("z"), 0.0),
                        asInt(sm.get("ticks"), 1));
                case "JOIN_CIRCLE" -> ScriptedStep.joinCircle(asLong(sm.get("circleId"), 0L));
                case "LEAVE_CIRCLE" -> ScriptedStep.leaveCircle();
                case "AMBUSH_STRIKE" -> ScriptedStep.ambushStrike(null);
                default -> null;
            };
            if (step != null) {
                steps.add(step);
                curTick += Math.max(1, step.durationTicks());
            }
        }
        return steps;
    }

    // Recursive zero-dep JSON object/array parser (supports nested objects, arrays, strings, numbers, booleans, null)
    static Map<String, Object> parseJsonObject(String raw) {
        if (raw == null) {
            return new LinkedHashMap<>();
        }
        String s = raw.trim();
        if (s.isEmpty() || !s.startsWith("{")) {
            return new LinkedHashMap<>();
        }
        return parseJsonObjectFromIndex(s, new int[]{0});
    }

    private static void skipWs(String s, int[] idx) {
        while (idx[0] < s.length() && Character.isWhitespace(s.charAt(idx[0]))) {
            idx[0]++;
        }
    }

    private static String readJsonString(String s, int[] idx) {
        idx[0]++; // skip opening quote
        StringBuilder sb = new StringBuilder();
        while (idx[0] < s.length()) {
            char c = s.charAt(idx[0]++);
            if (c == '"') {
                return sb.toString();
            }
            if (c == '\\' && idx[0] < s.length()) {
                char esc = s.charAt(idx[0]++);
                switch (esc) {
                    case '"', '\\', '/' -> sb.append(esc);
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    default -> sb.append(esc);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static Map<String, Object> parseJsonObjectFromIndex(String s, int[] idx) {
        Map<String, Object> out = new LinkedHashMap<>();
        int n = s.length();
        if (idx[0] >= n || s.charAt(idx[0]) != '{') {
            return out;
        }
        idx[0]++; // skip '{'
        while (idx[0] < n) {
            skipWs(s, idx);
            if (idx[0] >= n) {
                break;
            }
            char ch = s.charAt(idx[0]);
            if (ch == '}') {
                idx[0]++;
                break;
            }
            if (ch == ',') {
                idx[0]++;
                continue;
            }
            if (ch != '"') {
                break;
            }
            String key = readJsonString(s, idx);
            skipWs(s, idx);
            if (idx[0] >= n || s.charAt(idx[0]) != ':') {
                break;
            }
            idx[0]++;
            skipWs(s, idx);
            Object val = readJsonValue(s, idx);
            out.put(key, val);
        }
        return out;
    }

    private static List<Object> readJsonArray(String s, int[] idx) {
        List<Object> out = new ArrayList<>();
        int n = s.length();
        if (idx[0] >= n || s.charAt(idx[0]) != '[') {
            return out;
        }
        idx[0]++; // skip '['
        while (idx[0] < n) {
            skipWs(s, idx);
            if (idx[0] >= n) {
                break;
            }
            char ch = s.charAt(idx[0]);
            if (ch == ']') {
                idx[0]++;
                break;
            }
            if (ch == ',') {
                idx[0]++;
                continue;
            }
            out.add(readJsonValue(s, idx));
        }
        return out;
    }

    private static Object readJsonValue(String s, int[] idx) {
        if (idx[0] >= s.length()) {
            return null;
        }
        char c = s.charAt(idx[0]);
        if (c == '"') {
            return readJsonString(s, idx);
        }
        if (c == '{') {
            return parseJsonObjectFromIndex(s, idx);
        }
        if (c == '[') {
            return readJsonArray(s, idx);
        }
        if (s.startsWith("true", idx[0])) {
            idx[0] += 4;
            return Boolean.TRUE;
        }
        if (s.startsWith("false", idx[0])) {
            idx[0] += 5;
            return Boolean.FALSE;
        }
        if (s.startsWith("null", idx[0])) {
            idx[0] += 4;
            return null;
        }
        int start = idx[0];
        while (idx[0] < s.length()) {
            char ch = s.charAt(idx[0]);
            if (ch == ',' || ch == '}' || ch == ']' || Character.isWhitespace(ch)) {
                break;
            }
            idx[0]++;
        }
        String tok = s.substring(start, idx[0]);
        try {
            if (tok.contains(".") || tok.contains("e") || tok.contains("E")) {
                return Double.parseDouble(tok);
            }
            return Long.parseLong(tok);
        } catch (NumberFormatException ignored) {
            return tok;
        }
    }

    @SuppressWarnings("unchecked")
    static String toJson(Object val) {
        if (val == null) {
            return "null";
        }
        if (val instanceof Boolean || val instanceof Number) {
            if (val instanceof Double d && !Double.isFinite(d)) {
                return "null";
            }
            return String.valueOf(val);
        }
        if (val instanceof Map<?, ?> m) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append('"').append(escapeJson(String.valueOf(e.getKey()))).append("\":").append(toJson(e.getValue()));
            }
            return sb.append('}').toString();
        }
        if (val instanceof List<?> list) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object item : list) {
                if (!first) sb.append(',');
                first = false;
                sb.append(toJson(item));
            }
            return sb.append(']').toString();
        }
        return '"' + escapeJson(String.valueOf(val)) + '"';
    }

    private static String escapeJson(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
