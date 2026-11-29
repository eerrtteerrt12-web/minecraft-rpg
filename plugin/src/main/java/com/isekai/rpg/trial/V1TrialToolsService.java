package com.isekai.rpg.trial;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1ToolAction;
import com.isekai.combat.shared.protocol.CombatPacketCodec.JudgmentLogWireEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1JudgmentLogBatch;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1ToolAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1TrialState;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.log.CombatJudgmentLogService.JudgmentEntry;
import com.isekai.rpg.combat.pve.GolemCombatOptions;
import com.isekai.rpg.combat.pve.GolemCombatOptions.EvadeLateralBias;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentConfig;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentState;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.ReactivePolicy;
import com.isekai.rpg.combat.pvp.PvpCircleState;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatService.NpcCombatStats;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.StatType;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.entity.HamletIronGolemPattern;
import com.isekai.rpg.entity.HamletIronGolemSpawner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java V1 Solo Combat Test Tools Service (RPG 총괄-19 V1-1..V1-4 / G1..G4):
 * - Entry Hub mode selection, Swordsman & kit state
 * - 8-stat editor for Self & Humanoid without leveling + strict finite/bounds validation
 * - Control derived vs temporary override & CHOGOSOK unlock tracking
 * - Full GolemCombatOptions editor & single-variable Comparison Presets
 * - 6 independent resource resets, Atomic Full Episode Reset (episodeGenId++), and separate Unemployed reset
 * - Authorized Judgment Log queries & Solo Scenario Launcher (3rd joiner / Golem PvE interruption)
 */
public final class V1TrialToolsService {

    public static final double MIN_STAT_VALUE = 1.0;
    public static final double MAX_STAT_VALUE = 1000.0;

    public static final double[] WAIT_RESET_PAD = {777.5, 81.0, 646.5, -75.0, 0.0};
    public static final double[] PLAYER_GOLEM_PAD = {787.5, 81.0, 650.5, -90.0, 0.0};
    public static final double[] GOLEM_CENTER_PAD = {794.5, 81.0, 650.5, 90.0, 0.0};
    public static final double[] PLAYER_PVP_PAD = {794.5, 81.0, 650.5, -90.0, 0.0};
    public static final double[] HUMANOID_PVP_PAD = {800.5, 81.0, 650.5, 90.0, 0.0};
    public static final double[] THIRD_HUMANOID_PAD = {797.5, 81.0, 654.5, 180.0, 0.0};

    public enum TrialMode {
        NONE,
        GOLEM_PVE,
        HUMANOID_PVP
    }

    public record ComparisonPreset(
            String presetId,
            String description,
            String targetScope,
            CombatStatType statType,
            double statValue,
            Double controlOverride,
            ArmorGrade armorGrade,
            double startDistance,
            float facingYaw,
            String patternId,
            long seed,
            Boolean golemWeaponed,
            Boolean golemBaseDodgeAi
    ) {
    }

    public record ActionResult(
            boolean ok,
            String errorCode,
            String detail,
            long episodeGenId
    ) {
        public static ActionResult success(long gen, String detail) {
            return new ActionResult(true, "", detail != null ? detail : "OK", gen);
        }

        public static ActionResult error(long gen, String errorCode, String detail) {
            return new ActionResult(false, errorCode, detail != null ? detail : errorCode, gen);
        }
    }

    public interface PaperBridge {
        HumanoidOpponentState spawnHumanoid(HumanoidOpponentConfig config);
        void despawnHumanoid(UUID opponentId);
        boolean spawnGolem(double x, double y, double z);
        void despawnGolem();
        void restorePlayerAtPad(UUID playerId, double x, double y, double z, float yaw, float pitch, ArmorGrade armorGrade);
        void equipTrialArmor(UUID playerId, ArmorGrade armorGrade);
        void grantHubItem(UUID playerId, String itemKind);
        default void setPlayerGameMode(UUID playerId, String gameMode) {}
        default void clearTrialEggs(UUID playerId) {}
        void clearArenaProjectiles();
        void broadcastTrialSync(long newEpisodeGenId);
    }

    private final IsekaiRpgRuntime runtime;
    private final CombatMessengerService messenger;
    private final Stage2CombatPrototypeService prototype;
    private final Map<UUID, TrialMode> playerModes = new ConcurrentHashMap<>();
    private final Map<UUID, ArmorGrade> playerPresetArmor = new ConcurrentHashMap<>();
    private final Map<String, ComparisonPreset> presets;

    private volatile UUID primaryHumanoidId;
    private volatile UUID thirdHumanoidId;
    private volatile NpcCombatStats primaryHumanoidStats = new NpcCombatStats();
    private volatile String activePresetId = "baseline";
    private volatile long activeSeed = 0L;
    private volatile double activeStartDistance = 6.0;
    private volatile float activeFacingYaw = -90.0f;
    private volatile PaperBridge paperBridge;
    private final V1QaBridgeHelper qaBridge;

    public V1TrialToolsService(
            IsekaiRpgRuntime runtime,
            CombatMessengerService messenger,
            Stage2CombatPrototypeService prototype
    ) {
        this.runtime = Objects.requireNonNull(runtime, "runtime must not be null");
        this.messenger = Objects.requireNonNull(messenger, "messenger must not be null");
        this.prototype = Objects.requireNonNull(prototype, "prototype must not be null");
        this.presets = buildPresets();
        this.qaBridge = new V1QaBridgeHelper(this, runtime, messenger, prototype);
    }

    public void setPaperBridge(PaperBridge paperBridge) {
        this.paperBridge = paperBridge;
    }

    public CombatEngineService engine() {
        return prototype.engine();
    }

    public Map<String, ComparisonPreset> presets() {
        return presets;
    }

    public String activePresetId() {
        return activePresetId;
    }

    public long activeSeed() {
        return activeSeed;
    }

    public double activeStartDistance() {
        return activeStartDistance;
    }

    public float activeFacingYaw() {
        return activeFacingYaw;
    }

    public TrialMode getMode(UUID playerId) {
        return playerId == null ? TrialMode.NONE : playerModes.getOrDefault(playerId, TrialMode.NONE);
    }

    public UUID primaryHumanoidId() {
        return primaryHumanoidId;
    }

    public UUID thirdHumanoidId() {
        return thirdHumanoidId;
    }

    public ArmorGrade getPresetArmor(UUID playerId) {
        return playerId == null ? ArmorGrade.LIGHT : playerPresetArmor.getOrDefault(playerId, ArmorGrade.LIGHT);
    }

    public ActionResult setMode(UUID playerId, String modeRaw) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (playerId == null) {
            return ActionResult.error(gen, "INVALID_PLAYER", "Missing playerId");
        }
        String norm = modeRaw == null ? "NONE" : modeRaw.trim().toUpperCase(Locale.ROOT);
        TrialMode mode;
        try {
            mode = TrialMode.valueOf(norm);
        } catch (IllegalArgumentException ex) {
            return ActionResult.error(gen, "UNKNOWN_MODE", "Unknown mode: " + modeRaw);
        }
        playerModes.put(playerId, mode);
        if (mode == TrialMode.GOLEM_PVE) {
            despawnAllHumanoids();
            spawnOrResetGolem();
        } else if (mode == TrialMode.HUMANOID_PVP) {
            despawnGolemOnly();
            runtime.profileService().createOrLoad(playerId);
            runtime.profileService().save(playerId);
            ensurePrimaryHumanoid(playerId);
        } else {
            despawnAllHumanoids();
            despawnGolemOnly();
        }
        return ActionResult.success(gen, "Mode=" + mode.name());
    }

    public ActionResult setStatFromString(UUID targetId, String statKey, String rawValue) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (rawValue == null || rawValue.isBlank()) {
            return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Empty stat value");
        }
        double parsed;
        try {
            parsed = Double.parseDouble(rawValue.trim());
        } catch (NumberFormatException ex) {
            return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Non-numeric stat value: " + rawValue);
        }
        return setStat(targetId, statKey, parsed);
    }

    public ActionResult setStat(UUID targetId, String statKey, double value) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (targetId == null) {
            return ActionResult.error(gen, "NO_TARGET", "No target specified");
        }
        if (!Double.isFinite(value) || value < MIN_STAT_VALUE || value > MAX_STAT_VALUE) {
            return ActionResult.error(gen, "OUT_OF_RANGE_STAT",
                    "Stat value must be finite in [" + MIN_STAT_VALUE + ", " + MAX_STAT_VALUE + "]: " + value);
        }
        CombatStatType stat = parseCombatStat(statKey);
        if (stat == null || stat == CombatStatType.CONTROL) {
            return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Unsupported editable stat key: " + statKey);
        }
        CombatEngineService engine = prototype.engine();
        CombatStatService statSvc = engine.statService();
        if (!statSvc.hasNpcStatSheet(targetId) && !runtime.profileService().hasPersistedProfile(targetId)
                && !isKnownPlayer(targetId)) {
            // Allow creating player profile cleanly if it's a player UUID
        }
        statSvc.setTrialBaseStat(targetId, stat, value);
        // Refresh stamina max if VIT changed
        CombatStatSnapshot snap = statSvc.snapshot(targetId);
        engine.gearService().getOrCreate(targetId, snap);
        // Refresh humanoid max HP / defense if target is a humanoid bot
        HumanoidPvpOpponentService oppSvc = engine.humanoidPvpOpponentService();
        if (oppSvc != null && oppSvc.hasOpponent(targetId)) {
            HumanoidOpponentState bot = oppSvc.getOpponent(targetId);
            if (bot != null) {
                if (stat == CombatStatType.DEF) {
                    TargetDefenseRegistry reg = engine.targetDefenseRegistry();
                    TargetCombatProfile oldP = reg != null ? reg.get(targetId) : null;
                    if (reg != null && oldP != null) {
                        double newMaxDef = Math.max(20.0, 50.0 + (value - 10.0) * 10.0);
                        reg.register(new TargetCombatProfile(
                                targetId, oldP.hasDefensePool(), Math.min(newMaxDef, oldP.currentDefense()), newMaxDef,
                                oldP.armorGrade(), oldP.shellHardness(), oldP.exposedVitalMask(), oldP.staggerResistance()
                        ));
                    }
                }
                if (targetId.equals(primaryHumanoidId) || "PRIMARY".equals(bot.role())) {
                    syncPrimaryHumanoidStatsFromService(targetId);
                }
            }
        }
        return ActionResult.success(gen, stat.name() + "=" + value);
    }

    public ActionResult setControlOverride(UUID targetId, double value) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (targetId == null) {
            return ActionResult.error(gen, "NO_TARGET", "Missing targetId");
        }
        if (!Double.isFinite(value) || value < 0.0 || value > MAX_STAT_VALUE) {
            return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Control override out of range: " + value);
        }
        prototype.engine().statService().setTempControlOverride(targetId, value);
        return ActionResult.success(gen, "ControlOverride=" + value);
    }

    public ActionResult clearControlOverride(UUID targetId) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (targetId == null) {
            return ActionResult.error(gen, "NO_TARGET", "Missing targetId");
        }
        prototype.engine().statService().clearTempControlOverride(targetId);
        return ActionResult.success(gen, "ControlOverride cleared");
    }

    public ActionResult setGolemOption(String key, double numVal, String strVal, boolean boolVal) {
        long gen = messenger.getCurrentEpisodeGenId();
        GolemCombatService golemSvc = prototype.golemCombatService();
        if (golemSvc == null) {
            return ActionResult.error(gen, "GOLEM_SERVICE_MISSING", "GolemCombatService unavailable");
        }
        GolemCombatOptions opts = golemSvc.options();
        String norm = key == null ? "" : key.trim().toLowerCase(Locale.ROOT);
        switch (norm) {
            case "locked_pattern", "pattern", "pattern_id" -> {
                if (strVal == null || strVal.isBlank() || "NONE".equalsIgnoreCase(strVal.trim()) || "AUTO".equalsIgnoreCase(strVal.trim())) {
                    opts.setLockedPatternId(null);
                } else {
                    HamletIronGolemPattern p = HamletIronGolemPattern.byId(strVal.trim());
                    if (p == null) {
                        return ActionResult.error(gen, "UNKNOWN_PATTERN", "Unknown golem pattern: " + strVal);
                    }
                    opts.setLockedPatternId(p.id());
                }
            }
            case "heavy_parry_tier", "heavy_cleave_parry_tier" -> {
                if (!Double.isFinite(numVal) || numVal < -1 || numVal > 3) {
                    return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid heavy parry tier: " + numVal);
                }
                opts.setHeavyCleaveParryTierOverride((int) Math.round(numVal));
            }
            case "power_gear", "golem_power_gear", "power_gear_override" -> {
                if (!Double.isFinite(numVal) || numVal < -1 || numVal > 3) {
                    return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid golem power gear: " + numVal);
                }
                opts.setGolemPowerGearOverride((int) Math.round(numVal));
            }
            case "weaponed", "weaponed_variant" -> opts.setWeaponedVariant(boolVal);
            case "base_dodge_ai", "base_form_dodge_ai" -> opts.setBaseFormDodgeAiEnabled(boolVal);
            case "auto_attack" -> opts.setAutoAttackEnabled(boolVal);
            case "extended_bounds" -> opts.setExtendedBoundsEnabled(boolVal);
            case "evade_bias" -> {
                try {
                    opts.setEvadeLateralBias(EvadeLateralBias.valueOf(strVal.trim().toUpperCase(Locale.ROOT)));
                } catch (Exception ex) {
                    return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid evade bias: " + strVal);
                }
            }
            case "max_defense" -> {
                if (!Double.isFinite(numVal) || numVal <= 0.0 || numVal > 10000.0) {
                    return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid golem maxDefense: " + numVal);
                }
                opts.setMaxDefense(numVal);
            }
            case "shell_hardness" -> {
                if (!Double.isFinite(numVal) || numVal < 0.0 || numVal > 0.85) {
                    return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid shellHardness [0..0.85]: " + numVal);
                }
                opts.setShellHardness(numVal);
            }
            case "stagger_threshold" -> {
                if (!Double.isFinite(numVal) || numVal <= 0.0 || numVal > 10000.0) {
                    return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid staggerThreshold: " + numVal);
                }
                opts.setStaggerThreshold(numVal);
            }
            case "stagger_resistance" -> {
                if (!Double.isFinite(numVal) || numVal < 0.5 || numVal > 20.0) {
                    return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid staggerResistance [0.5..20]: " + numVal);
                }
                opts.setStaggerResistance(numVal);
            }
            case "exposed_vital_mask", "vital_mask" -> {
                int mask = (int) Math.round(numVal);
                if (!Double.isFinite(numVal) || mask < 0 || mask > 7) {
                    return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid vital mask [0..7]: " + numVal);
                }
                opts.setExposedVitalMask(mask);
            }
            case "str" -> {
                if (!isValidStat(numVal)) return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid golem STR");
                opts.setStr(numVal);
            }
            case "agi" -> {
                if (!isValidStat(numVal)) return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid golem AGI");
                opts.setAgi(numVal);
            }
            case "vit" -> {
                if (!isValidStat(numVal)) return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid golem VIT");
                opts.setVit(numVal);
            }
            case "dex" -> {
                if (!isValidStat(numVal)) return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid golem DEX");
                opts.setDex(numVal);
            }
            case "def" -> {
                if (!isValidStat(numVal)) return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid golem DEF");
                opts.setDef(numVal);
            }
            case "reaction" -> {
                if (!isValidStat(numVal)) return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid golem REACTION");
                opts.setReaction(numVal);
            }
            case "insight" -> {
                if (!isValidStat(numVal)) return ActionResult.error(gen, "OUT_OF_RANGE_STAT", "Invalid golem INSIGHT");
                opts.setInsight(numVal);
            }
            case "seed" -> {
                long seed = (long) Math.round(numVal);
                this.activeSeed = seed;
                golemSvc.setPatternSeed(seed);
            }
            default -> {
                return ActionResult.error(gen, "UNKNOWN_GOLEM_OPTION", "Unknown Golem option: " + key);
            }
        }
        golemSvc.syncOptionsToLiveGolem();
        return ActionResult.success(gen, "Golem option " + norm + " updated");
    }

    public ActionResult applyPreset(UUID playerId, String presetId) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (playerId == null || presetId == null || presetId.isBlank()) {
            return ActionResult.error(gen, "UNKNOWN_PRESET", "Missing presetId");
        }
        String key = presetId.trim().toLowerCase(Locale.ROOT);
        if ("golem_wide_quake".equals(key)) {
            key = "golem_wide_shockwave";
        }
        ComparisonPreset preset = presets.get(key);
        if (preset == null) {
            return ActionResult.error(gen, "UNKNOWN_PRESET", "Unknown preset: " + presetId);
        }

        CombatEngineService engine = prototype.engine();
        CombatStatService statSvc = engine.statService();
        GolemCombatService golemSvc = prototype.golemCombatService();

        // Single-variable preset isolation: unconditionally reset Self baseline, armor, and Golem defaults first
        for (CombatStatType st : new CombatStatType[]{
                CombatStatType.STR, CombatStatType.AGI, CombatStatType.MANA, CombatStatType.VIT,
                CombatStatType.DEX, CombatStatType.DEF, CombatStatType.REACTION, CombatStatType.INSIGHT
        }) {
            statSvc.setTrialBaseStat(playerId, st, PlayerRpgProfile.BASE_STAT_VALUE);
        }
        statSvc.clearTempControlOverride(playerId);
        engine.gearService().getOrCreate(playerId, statSvc.snapshot(playerId));

        ArmorGrade targetArmor = preset.armorGrade() != null ? preset.armorGrade() : ArmorGrade.LIGHT;
        playerPresetArmor.put(playerId, targetArmor);
        if (paperBridge != null) {
            paperBridge.equipTrialArmor(playerId, targetArmor);
        }

        if (golemSvc != null) {
            golemSvc.options().resetDefaults();
            if (preset.patternId() != null) {
                golemSvc.options().setLockedPatternId(preset.patternId());
            }
            if (preset.golemWeaponed() != null) {
                golemSvc.options().setWeaponedVariant(preset.golemWeaponed());
            }
            if (preset.golemBaseDodgeAi() != null) {
                golemSvc.options().setBaseFormDodgeAiEnabled(preset.golemBaseDodgeAi());
            }
            golemSvc.setPatternSeed(preset.seed());
            golemSvc.syncOptionsToLiveGolem();
        }

        if ("baseline".equals(key) || "HUMANOID".equals(preset.targetScope())) {
            this.primaryHumanoidStats = new NpcCombatStats();
            if (primaryHumanoidId != null && statSvc.hasNpcStatSheet(primaryHumanoidId)) {
                for (CombatStatType st : new CombatStatType[]{
                        CombatStatType.STR, CombatStatType.AGI, CombatStatType.MANA, CombatStatType.VIT,
                        CombatStatType.DEX, CombatStatType.DEF, CombatStatType.REACTION, CombatStatType.INSIGHT
                }) {
                    statSvc.setTrialBaseStat(primaryHumanoidId, st, PlayerRpgProfile.BASE_STAT_VALUE);
                }
                statSvc.clearTempControlOverride(primaryHumanoidId);
                engine.gearService().getOrCreate(primaryHumanoidId, statSvc.snapshot(primaryHumanoidId));
                TargetDefenseRegistry reg = engine.targetDefenseRegistry();
                TargetCombatProfile oldP = reg != null ? reg.get(primaryHumanoidId) : null;
                if (reg != null && oldP != null) {
                    reg.register(new TargetCombatProfile(
                            primaryHumanoidId, oldP.hasDefensePool(), 50.0, 50.0,
                            oldP.armorGrade(), oldP.shellHardness(), oldP.exposedVitalMask(), oldP.staggerResistance()
                    ));
                }
            }
        }

        if (preset.statType() != null) {
            UUID target = "HUMANOID".equals(preset.targetScope()) ? ensurePrimaryHumanoid(playerId) : playerId;
            if (target != null) {
                setStat(target, preset.statType().name(), preset.statValue());
            }
        }
        if (preset.controlOverride() != null) {
            statSvc.setTempControlOverride(playerId, preset.controlOverride());
        }

        this.activePresetId = preset.presetId();
        this.activeSeed = preset.seed();
        this.activeStartDistance = preset.startDistance();
        this.activeFacingYaw = preset.facingYaw();
        if (engine.judgmentLogService() != null) {
            engine.judgmentLogService().setActivePresetId(preset.presetId());
        }
        return ActionResult.success(gen, "Preset=" + preset.presetId());
    }

    public ActionResult resetResources(UUID playerId, List<String> resources) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (playerId == null) {
            return ActionResult.error(gen, "INVALID_PLAYER", "Missing playerId");
        }
        if (resources == null || resources.isEmpty()) {
            return ActionResult.error(gen, "EMPTY_RESOURCE_LIST", "Resource list must not be empty");
        }
        List<String> normalized = new ArrayList<>(resources.size());
        for (String r : resources) {
            if (r == null || r.isBlank()) {
                return ActionResult.error(gen, "UNKNOWN_RESOURCE", "Blank resource key");
            }
            String k = r.trim().toLowerCase(Locale.ROOT);
            switch (k) {
                case "all", "hp", "defense", "stamina", "stagger", "speed_gear", "power_gear" -> normalized.add(k);
                case "speed" -> normalized.add("speed_gear");
                case "power" -> normalized.add("power_gear");
                default -> {
                    return ActionResult.error(gen, "UNKNOWN_RESOURCE", "Unknown resource key: " + r);
                }
            }
        }
        boolean doAll = normalized.contains("all");
        boolean doHp = doAll || normalized.contains("hp");
        boolean doDef = doAll || normalized.contains("defense");
        boolean doStam = doAll || normalized.contains("stamina");
        boolean doStag = doAll || normalized.contains("stagger");
        boolean doSpeed = doAll || normalized.contains("speed_gear");
        boolean doPower = doAll || normalized.contains("power_gear");

        CombatEngineService engine = prototype.engine();
        CombatStatSnapshot stats = engine.statService().snapshot(playerId);
        PlayerRpgProfile profile = runtime.profileService().createOrLoad(playerId);

        if (doHp) {
            profile.setCurrentHp(profile.humanMaxHp());
            runtime.profileService().save(playerId);
        }
        if (doDef) {
            profile.setCurrentDefense(profile.maxDefense());
            profile.setCombatCooldownSeconds(0.0);
            runtime.profileService().save(playerId);
            if (engine.targetDefenseRegistry() != null) {
                engine.targetDefenseRegistry().resetTarget(playerId);
            }
        }
        if (doStam || doSpeed || doPower) {
            GearStaminaService gearSvc = engine.gearService();
            GearStaminaState gs = gearSvc.getOrCreate(playerId, stats);
            if (doStam) {
                gs.setStamina(gs.maxStamina());
                gs.setZeroStaminaLocked(false);
            }
            if (doSpeed && doPower) {
                gs.setSpeedGear(0);
                gs.setPowerGear(0);
                gs.clearBuffer();
                gs.resetDownshiftTracking();
            } else if (doSpeed) {
                gs.setSpeedGear(0);
                int remPower = gs.bufPowerGear();
                if (remPower >= 0) {
                    gs.setBuffer(-1, remPower, gs.bufRemTicks(), gs.bufEpisodeGenId(), gs.lastReboundMeta());
                } else {
                    gs.clearBuffer();
                }
            } else if (doPower) {
                gs.setPowerGear(0);
                gs.resetDownshiftTracking();
                int remSpeed = gs.bufSpeedGear();
                if (remSpeed >= 0) {
                    gs.setBuffer(remSpeed, -1, gs.bufRemTicks(), gs.bufEpisodeGenId(), gs.lastReboundMeta());
                } else {
                    gs.clearBuffer();
                }
            }
        }
        if (doStag && engine.staggerService() != null) {
            engine.staggerService().resetEntity(playerId);
        }

        return ActionResult.success(gen, "Reset resources: " + String.join(",", normalized));
    }

    /**
     * Atomic Full Episode Reset (V1-3 / G3):
     * - Increments episodeGenerationId (resets server lastProcessedSeq = -1 across sessions)
     * - Purges circles, active attacks, buffers, telegraphs, projectiles, and temporary combat entities
     * - Restores HP/Defense/Stamina/Stagger/Gears, positions/facing, idempotent equipment, pattern & RNG seed
     * - Preserves jobClass and V1 edited base stats
     */
    public ActionResult resetEpisode(UUID callerId) {
        CombatEngineService engine = prototype.engine();
        if (primaryHumanoidId != null && engine.statService().hasNpcStatSheet(primaryHumanoidId)) {
            syncPrimaryHumanoidStatsFromService(primaryHumanoidId);
        }
        long newGen = messenger.incrementEpisodeGenId();
        GolemCombatService golemSvc = prototype.golemCombatService();
        if (golemSvc != null) {
            golemSvc.setPatternSeed(activeSeed);
        }

        // Preserve player's jobClass & edited base stats while restoring full HP/Defense/Stamina/Stagger
        for (PlayerRpgProfile p : runtime.profileService().loadedProfiles()) {
            p.setCurrentHp(p.humanMaxHp());
            p.setCurrentDefense(p.maxDefense());
            p.setCombatCooldownSeconds(0.0);
            runtime.profileService().save(p.getPlayerId());
        }
        if (callerId != null) {
            PlayerRpgProfile callerProf = runtime.profileService().createOrLoad(callerId);
            callerProf.setCurrentHp(callerProf.humanMaxHp());
            callerProf.setCurrentDefense(callerProf.maxDefense());
            callerProf.setCombatCooldownSeconds(0.0);
            runtime.profileService().save(callerId);
        }

        TrialMode mode = getMode(callerId);
        ArmorGrade armor = getPresetArmor(callerId);

        if (paperBridge != null) {
            paperBridge.clearArenaProjectiles();
            if (primaryHumanoidId != null) {
                paperBridge.despawnHumanoid(primaryHumanoidId);
            }
            if (thirdHumanoidId != null) {
                paperBridge.despawnHumanoid(thirdHumanoidId);
            }
            paperBridge.despawnGolem();
        } else {
            HumanoidPvpOpponentService oppSvc = engine.humanoidPvpOpponentService();
            if (oppSvc != null) {
                oppSvc.despawnAll();
            }
        }
        primaryHumanoidId = null;
        thirdHumanoidId = null;

        if (mode == TrialMode.GOLEM_PVE) {
            spawnOrResetGolem();
            if (paperBridge != null && callerId != null) {
                paperBridge.restorePlayerAtPad(callerId,
                        PLAYER_GOLEM_PAD[0], PLAYER_GOLEM_PAD[1], PLAYER_GOLEM_PAD[2],
                        (float) PLAYER_GOLEM_PAD[3], (float) PLAYER_GOLEM_PAD[4], armor);
            }
        } else if (mode == TrialMode.HUMANOID_PVP) {
            ensurePrimaryHumanoid(callerId);
            if (paperBridge != null && callerId != null) {
                paperBridge.restorePlayerAtPad(callerId,
                        PLAYER_PVP_PAD[0], PLAYER_PVP_PAD[1], PLAYER_PVP_PAD[2],
                        (float) PLAYER_PVP_PAD[3], (float) PLAYER_PVP_PAD[4], armor);
            }
        } else {
            if (paperBridge != null && callerId != null) {
                paperBridge.restorePlayerAtPad(callerId,
                        WAIT_RESET_PAD[0], WAIT_RESET_PAD[1], WAIT_RESET_PAD[2],
                        (float) WAIT_RESET_PAD[3], (float) WAIT_RESET_PAD[4], armor);
            }
        }

        qaBridge.resetAliases();
        if (paperBridge != null) {
            paperBridge.broadcastTrialSync(newGen);
        }
        return ActionResult.success(newGen, "Episode reset complete (gen=" + newGen + ")");
    }

    public ActionResult resetToUnemployed(UUID playerId) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (playerId == null) {
            return ActionResult.error(gen, "INVALID_PLAYER", "Missing playerId");
        }
        runtime.classService().resetToUnemployed(playerId);
        return ActionResult.success(gen, "Reset jobClass to NONE (무직)");
    }

    public ActionResult advanceSwordsman(UUID playerId) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (playerId == null) {
            return ActionResult.error(gen, "INVALID_PLAYER", "Missing playerId");
        }
        boolean ok = runtime.classService().learnTrialSwordsman(playerId);
        if (!ok) {
            PlayerRpgProfile p = runtime.profileService().createOrLoad(playerId);
            if (p.getJobClass() != null) {
                return ActionResult.error(gen, "ALREADY_ADVANCED", "Already advanced: " + p.getActiveClassId());
            }
            return ActionResult.error(gen, "CANNOT_ADVANCE", "Requires Unemployed Lv.1+");
        }
        return ActionResult.success(gen, "Advanced to SWORDSMAN");
    }

    public ActionResult launchScenario(UUID playerId, String scenarioRaw, UUID explicitJoinerId, double joinerAgi) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (scenarioRaw == null || scenarioRaw.isBlank()) {
            return ActionResult.error(gen, "MISSING_SCENARIO_NAME", "Scenario name must not be empty");
        }
        String scenario = scenarioRaw.trim().toLowerCase(Locale.ROOT);
        CombatEngineService engine = prototype.engine();
        CombatCircleService circleSvc = engine.combatCircleService();
        HumanoidPvpOpponentService oppSvc = engine.humanoidPvpOpponentService();
        long tick = messenger.getCurrentServerTick();

        switch (scenario) {
            case "3rd_join", "3rd_joiner", "join_third_humanoid" -> {
                if (playerId == null) {
                    return ActionResult.error(gen, "INVALID_PLAYER", "Missing playerId");
                }
                if (circleSvc == null || oppSvc == null) {
                    return ActionResult.error(gen, "PVP_SERVICE_MISSING", "PvP services unavailable");
                }
                playerModes.put(playerId, TrialMode.HUMANOID_PVP);
                PvpCircleState circle = circleSvc.getActiveCircleFor(playerId);
                if (circle == null) {
                    UUID primary = ensurePrimaryHumanoid(playerId);
                    if (paperBridge != null) {
                        paperBridge.restorePlayerAtPad(playerId,
                                PLAYER_PVP_PAD[0], PLAYER_PVP_PAD[1], PLAYER_PVP_PAD[2],
                                (float) PLAYER_PVP_PAD[3], (float) PLAYER_PVP_PAD[4],
                                getPresetArmor(playerId));
                    }
                    engine.recordWorldPosition(playerId, PLAYER_PVP_PAD[0], PLAYER_PVP_PAD[1], PLAYER_PVP_PAD[2]);
                    circleSvc.recordCombatantPosition(playerId, PLAYER_PVP_PAD[0], PLAYER_PVP_PAD[1], PLAYER_PVP_PAD[2]);
                    if (primary != null) {
                        circleSvc.recordCombatantPosition(primary, HUMANOID_PVP_PAD[0], HUMANOID_PVP_PAD[1], HUMANOID_PVP_PAD[2]);
                    }
                    circle = circleSvc.onPvpHitLanded(playerId, primary, tick, gen);
                }
                if (circle == null) {
                    return ActionResult.error(gen, "CIRCLE_CREATE_FAILED", "Could not initialize PvP circle");
                }
                if (thirdHumanoidId != null) {
                    circleSvc.leaveCircle(thirdHumanoidId, tick);
                    despawnHumanoidEntity(thirdHumanoidId);
                    thirdHumanoidId = null;
                }
                double jx = THIRD_HUMANOID_PAD[0];
                double jy = THIRD_HUMANOID_PAD[1];
                double jz = THIRD_HUMANOID_PAD[2];
                float jyaw = (float) THIRD_HUMANOID_PAD[3];
                double maxSafeDist = Math.min(4.0, Math.max(2.0, circle.radius() - 0.5));
                if (Math.hypot(jx - circle.centerX(), jz - circle.centerZ()) > maxSafeDist) {
                    jx = circle.centerX();
                    jy = circle.centerY();
                    jz = circle.centerZ() + maxSafeDist;
                    jyaw = 180.0f;
                }
                UUID joinerUuid = explicitJoinerId != null ? explicitJoinerId : UUID.randomUUID();
                double agi = Double.isFinite(joinerAgi) && joinerAgi >= 1.0 ? joinerAgi : 22.0;
                HumanoidOpponentConfig cfg = new HumanoidOpponentConfig(
                        joinerUuid, "THIRD_PARTY", "제3 훈련 상대",
                        jx, jy, jz, jyaw, 0f,
                        new NpcCombatStats(12.0, agi, 10.0, 12.0, 12.0, 10.0, 12.0, 10.0),
                        ArmorGrade.LIGHT, true, 50.0, 0.10,
                        0x03, 1.0, CombatBalanceConfig.STAGGER_THRESHOLD_BASE,
                        null, 1, ReactivePolicy.NONE
                );
                HumanoidOpponentState spawned = spawnHumanoidEntity(cfg);
                this.thirdHumanoidId = spawned.opponentId();
                circleSvc.recordCombatantPosition(spawned.opponentId(), jx, jy, jz);
                boolean joined = circleSvc.tryJoinCircle(spawned.opponentId(), circle.circleId(), tick);
                circleSvc.tick(tick, gen);
                if (!joined || !circle.hasParticipant(spawned.opponentId())
                        || circle.state() != CombatChannelConstants.CIRCLE_ACTIVE) {
                    return ActionResult.error(gen, "CIRCLE_JOIN_FAILED",
                            "3rd humanoid failed to remain in circle " + circle.circleId()
                                    + " state=" + CombatJudgmentLogService.circleStateName(circle.state()));
                }
                return ActionResult.success(gen, "3rd_joiner active circleId=" + circle.circleId()
                        + " participants=" + circle.participantsView().size()
                        + " radius=" + String.format(Locale.ROOT, "%.2f", circle.radius()));
            }
            case "3rd_leave", "leave_3rd_joiner", "leave_third_humanoid" -> {
                if (circleSvc != null && thirdHumanoidId != null) {
                    circleSvc.leaveCircle(thirdHumanoidId, tick);
                    despawnHumanoidEntity(thirdHumanoidId);
                    thirdHumanoidId = null;
                    circleSvc.tick(tick, gen);
                }
                return ActionResult.success(gen, "3rd humanoid left & despawned");
            }
            case "golem_interrupt", "golem_interruption", "trigger_pve_interruption" -> {
                if (playerId == null) {
                    return ActionResult.error(gen, "INVALID_PLAYER", "Missing playerId");
                }
                if (circleSvc == null || oppSvc == null) {
                    return ActionResult.error(gen, "PVP_SERVICE_MISSING", "PvP services unavailable");
                }
                PvpCircleState circle = circleSvc.getActiveCircleFor(playerId);
                if (circle == null) {
                    playerModes.put(playerId, TrialMode.HUMANOID_PVP);
                    UUID primary = ensurePrimaryHumanoid(playerId);
                    if (paperBridge != null) {
                        paperBridge.restorePlayerAtPad(playerId,
                                PLAYER_PVP_PAD[0], PLAYER_PVP_PAD[1], PLAYER_PVP_PAD[2],
                                (float) PLAYER_PVP_PAD[3], (float) PLAYER_PVP_PAD[4],
                                getPresetArmor(playerId));
                    }
                    engine.recordWorldPosition(playerId, PLAYER_PVP_PAD[0], PLAYER_PVP_PAD[1], PLAYER_PVP_PAD[2]);
                    circleSvc.recordCombatantPosition(playerId, PLAYER_PVP_PAD[0], PLAYER_PVP_PAD[1], PLAYER_PVP_PAD[2]);
                    if (primary != null) {
                        circleSvc.recordCombatantPosition(primary, HUMANOID_PVP_PAD[0], HUMANOID_PVP_PAD[1], HUMANOID_PVP_PAD[2]);
                    }
                    circle = circleSvc.onPvpHitLanded(playerId, primary, tick, gen);
                }
                if (circle == null) {
                    return ActionResult.error(gen, "CIRCLE_CREATE_FAILED", "Could not initialize PvP circle");
                }
                UUID golemId = spawnOrResetGolem();
                if (golemId == null && prototype.golemCombatService() != null) {
                    golemId = UUID.randomUUID();
                    prototype.golemCombatService().registerGolem(
                            golemId, GOLEM_CENTER_PAD[0], GOLEM_CENTER_PAD[1], GOLEM_CENTER_PAD[2],
                            (float) GOLEM_CENTER_PAD[3]);
                }
                if (golemId != null) {
                    engine.recordWorldPosition(playerId, PLAYER_PVP_PAD[0], PLAYER_PVP_PAD[1], PLAYER_PVP_PAD[2]);
                    circleSvc.recordCombatantPosition(playerId, PLAYER_PVP_PAD[0], PLAYER_PVP_PAD[1], PLAYER_PVP_PAD[2]);
                    circleSvc.registerPveThreat(
                            golemId,
                            HamletIronGolemSpawner.HAMLET_IRON_GOLEM,
                            GOLEM_CENTER_PAD[0], GOLEM_CENTER_PAD[1], GOLEM_CENTER_PAD[2],
                            12.0, true, false
                    );
                    circleSvc.tick(tick, gen);
                }
                return ActionResult.success(gen, "golem_interruption circleId=" + circle.circleId()
                        + " state=" + CombatJudgmentLogService.circleStateName(circle.state()));
            }
            case "golem_resume", "clear_pve_interruption", "resume_pvp" -> {
                UUID gid = prototype.golemCombatService() != null ? prototype.golemCombatService().activeGolemId() : null;
                if (circleSvc != null && gid != null) {
                    circleSvc.unregisterPveThreat(gid);
                }
                despawnGolemOnly();
                if (circleSvc != null) {
                    circleSvc.tick(tick, gen);
                }
                return ActionResult.success(gen, "PvE interruption cleared; PvP resumed");
            }
            case "clear_scenario" -> {
                despawnAllHumanoids();
                despawnGolemOnly();
                if (circleSvc != null) {
                    circleSvc.onEpisodeReset();
                }
                return ActionResult.success(gen, "Scenario cleared");
            }
            default -> {
                return ActionResult.error(gen, "UNKNOWN_SCENARIO", "Unknown scenario: " + scenarioRaw);
            }
        }
    }

    public S2cV1ToolAck handleToolAction(UUID playerId, boolean v1ToolsEnabled, boolean authorized, C2sV1ToolAction act) {
        long gen = messenger.getCurrentEpisodeGenId();
        long reqId = act != null ? act.requestId() : 0L;
        if (!v1ToolsEnabled) {
            return new S2cV1ToolAck(JointMotionSchema.SCHEMA_VERSION, reqId, gen, false,
                    V1CombatGate.REASON_V1_DISABLED, "V1 combat tools are disabled on this server.");
        }
        if (!authorized) {
            return new S2cV1ToolAck(JointMotionSchema.SCHEMA_VERSION, reqId, gen, false,
                    V1CombatGate.REASON_MISSING_PERMISSION, "isekai.rpg.dev permission required.");
        }
        if (act == null || act.actionId() == null) {
            return new S2cV1ToolAck(JointMotionSchema.SCHEMA_VERSION, reqId, gen, false,
                    "UNKNOWN_ACTION", "Null V1 tool action.");
        }

        String action = act.actionId().trim().toUpperCase(Locale.ROOT);
        UUID target = act.targetId() != null ? act.targetId() : playerId;
        ActionResult res = switch (action) {
            case "HUB_SELECT_MODE" -> setMode(playerId, act.stringValue());
            case "HUB_GIVE_KIT", "HUB_GIVE_BOOK", "HUB_GIVE_EGG" -> {
                if (paperBridge != null) {
                    paperBridge.grantHubItem(playerId, action);
                }
                yield ActionResult.success(gen, "Granted " + action);
            }
            case "HUB_XP" -> {
                int xpAmt = (int) Math.round(act.numericValue());
                if (xpAmt < 1 || xpAmt > 10000) {
                    yield ActionResult.error(gen, "OUT_OF_RANGE_STAT", "XP must be 1..10000");
                }
                runtime.profileService().grantXp(playerId, xpAmt);
                yield ActionResult.success(gen, "Granted +" + xpAmt + " XP");
            }
            case "ADVANCE_SWORDSMAN" -> advanceSwordsman(playerId);
            case "STAT_SET" -> {
                if (act.stringValue() != null && !act.stringValue().isBlank()) {
                    yield setStatFromString(target, act.key(), act.stringValue());
                }
                yield setStat(target, act.key(), act.numericValue());
            }
            case "CONTROL_OVERRIDE" -> setControlOverride(target, act.numericValue());
            case "CONTROL_CLEAR" -> clearControlOverride(target);
            case "PRESET_APPLY" -> applyPreset(playerId, !act.stringValue().isBlank() ? act.stringValue() : act.key());
            case "GOLEM_OPT_SET" -> setGolemOption(act.key(), act.numericValue(), act.stringValue(), act.boolValue());
            case "RESOURCE_RESET" -> {
                String raw = !act.stringValue().isBlank() ? act.stringValue() : act.key();
                List<String> keys = new ArrayList<>();
                for (String tok : raw.split(",")) {
                    if (!tok.isBlank()) keys.add(tok.trim());
                }
                yield resetResources(playerId, keys);
            }
            case "EPISODE_RESET" -> resetEpisode(playerId);
            case "RESET_UNEMPLOYED" -> resetToUnemployed(playerId);
            case "SCENARIO_CMD" -> launchScenario(playerId, !act.stringValue().isBlank() ? act.stringValue() : act.key(),
                    act.targetId(), act.numericValue());
            case "LOG_CLEAR" -> {
                CombatJudgmentLogService log = prototype.judgmentLogService();
                if (log != null) {
                    log.clearAuthorized(true);
                }
                yield ActionResult.success(gen, "Judgment log cleared");
            }
            case "TOGGLE_COMBAT" -> {
                CombatStatSnapshot snap = prototype.engine().statService().snapshot(playerId);
                boolean nowDrawn = prototype.engine().combatStateService().toggleDrawSheathe(playerId, snap.effectiveCombatAgi());
                yield ActionResult.success(gen, "Combat stance toggled (transitioning=" + nowDrawn + ")");
            }
            default -> {
                if (action.startsWith("QA_")) {
                    yield qaBridge.handleAction(playerId, gen, act, paperBridge);
                }
                yield ActionResult.error(gen, "UNKNOWN_ACTION", "Unknown actionId: " + act.actionId());
            }
        };
        return new S2cV1ToolAck(JointMotionSchema.SCHEMA_VERSION, reqId, res.episodeGenId(),
                res.ok(), res.errorCode(), res.detail());
    }

    public S2cV1TrialState buildTrialStatePacket(
            UUID playerId,
            boolean v1ToolsEnabled,
            boolean authorized,
            String statusDetail
    ) {
        long gen = messenger.getCurrentEpisodeGenId();
        if (!v1ToolsEnabled || !authorized || playerId == null) {
            return new S2cV1TrialState(
                    JointMotionSchema.SCHEMA_VERSION, gen, v1ToolsEnabled, authorized,
                    "NONE", "NONE", 1, 0L, PlayerRpgProfile.xpForNext(1),
                    activePresetId, null, 0, false,
                    zeros(8), zeros(8), 10.0, 10.0, 10.0, false, false, CombatBalanceConfig.SKILL_CURVE_CONTROL_THRESHOLD,
                    zeros(8), 10.0, 10.0,
                    "", -1, -1, false, false, false, false, "AUTO", 120.0, 0.45, 100.0, 1.5, 0, zeros(7),
                    0, CombatChannelConstants.CIRCLE_NONE,
                    statusDetail != null ? statusDetail : (v1ToolsEnabled ? V1CombatGate.REASON_MISSING_PERMISSION : V1CombatGate.REASON_V1_DISABLED)
            );
        }

        CombatEngineService engine = prototype.engine();
        CombatStatService statSvc = engine.statService();
        PlayerRpgProfile profile = runtime.profileService().createOrLoad(playerId);
        CombatStatSnapshot selfSnap = statSvc.snapshot(playerId);

        List<Double> selfRaw = List.of(
                profile.getBaseStat(StatType.STR),
                profile.getBaseStat(StatType.AGI),
                profile.getBaseStat(StatType.MANA),
                profile.getBaseStat(StatType.VIT),
                profile.getBaseStat(StatType.DEX),
                profile.getBaseStat(StatType.DEF),
                profile.getReaction(),
                profile.getInsight()
        );
        List<Double> selfEff = List.of(
                selfSnap.str(),
                selfSnap.agi(),
                selfSnap.mana(),
                selfSnap.vit(),
                selfSnap.dex(),
                selfSnap.def(),
                selfSnap.reaction(),
                selfSnap.insight()
        );
        boolean chogosokUnlocked = selfSnap.effectiveControl() >= CombatBalanceConfig.SKILL_CURVE_CONTROL_THRESHOLD;

        HumanoidPvpOpponentService oppSvc = engine.humanoidPvpOpponentService();
        UUID humId = primaryHumanoidId;
        if ((humId == null || oppSvc == null || !oppSvc.hasOpponent(humId)) && oppSvc != null && !oppSvc.allOpponents().isEmpty()) {
            humId = oppSvc.allOpponents().get(0).opponentId();
        }
        List<Double> humStats = zeros(8);
        double humEngAgi = 10.0;
        double humCtrl = 10.0;
        if (humId != null && oppSvc != null && oppSvc.hasOpponent(humId)) {
            CombatStatSnapshot hSnap = statSvc.snapshot(humId);
            humStats = List.of(
                    hSnap.str(), hSnap.agi(), hSnap.mana(), hSnap.vit(),
                    hSnap.dex(), hSnap.def(), hSnap.reaction(), hSnap.insight()
            );
            humEngAgi = hSnap.effectiveCombatAgi();
            humCtrl = hSnap.effectiveControl();
        }

        GolemCombatService golemSvc = prototype.golemCombatService();
        GolemCombatOptions opts = golemSvc != null ? golemSvc.options() : new GolemCombatOptions();
        boolean golemAlive = golemSvc != null && golemSvc.activeGolemId() != null;
        List<Double> gStats = List.of(
                opts.str(), opts.agi(), opts.vit(), opts.dex(),
                opts.def(), opts.reaction(), opts.insight()
        );

        CombatCircleService circleSvc = engine.combatCircleService();
        int cid = circleSvc != null ? (int) circleSvc.activeOrPausedCircleIdFor(playerId) : 0;
        int cstate = circleSvc != null ? circleSvc.circleStateFor(playerId) : CombatChannelConstants.CIRCLE_NONE;
        int humCount = oppSvc != null ? (int) oppSvc.allOpponents().stream().filter(HumanoidOpponentState::alive).count() : 0;

        return new S2cV1TrialState(
                JointMotionSchema.SCHEMA_VERSION,
                gen,
                true,
                true,
                getMode(playerId).name(),
                profile.getActiveClassId(),
                profile.getLevel(),
                profile.getXp(),
                PlayerRpgProfile.xpForNext(profile.getLevel()),
                activePresetId,
                humId,
                humCount,
                golemAlive,
                selfRaw,
                selfEff,
                selfSnap.effectiveCombatAgi(),
                selfSnap.derivedControl(),
                selfSnap.effectiveControl(),
                selfSnap.controlOverridden(),
                chogosokUnlocked,
                CombatBalanceConfig.SKILL_CURVE_CONTROL_THRESHOLD,
                humStats,
                humEngAgi,
                humCtrl,
                opts.lockedPatternId() != null ? opts.lockedPatternId() : "",
                opts.heavyCleaveParryTierOverride(),
                opts.golemPowerGearOverride(),
                opts.weaponedVariant(),
                opts.baseFormDodgeAiEnabled(),
                opts.autoAttackEnabled(),
                opts.extendedBoundsEnabled(),
                opts.evadeLateralBias().name(),
                opts.maxDefense(),
                opts.shellHardness(),
                opts.staggerThreshold(),
                opts.staggerResistance(),
                opts.exposedVitalMask(),
                gStats,
                cid,
                cstate,
                statusDetail != null ? statusDetail : ""
        );
    }

    public S2cV1JudgmentLogBatch buildJudgmentLogBatchPacket(
            boolean v1ToolsEnabled,
            boolean authorized,
            long sinceLogSeq,
            int maxEntries,
            boolean cleared
    ) {
        long gen = messenger.getCurrentEpisodeGenId();
        CombatJudgmentLogService log = prototype.judgmentLogService();
        if (!v1ToolsEnabled || !authorized || log == null) {
            return new S2cV1JudgmentLogBatch(JointMotionSchema.SCHEMA_VERSION, gen, false, 0, List.of());
        }
        int limit = Math.max(1, Math.min(CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES, maxEntries));
        List<JudgmentEntry> rawEntries = log.queryAuthorized(true, null, CombatJudgmentLogService.DEFAULT_MAX_ENTRIES);
        List<JudgmentEntry> selected;
        if (sinceLogSeq == 0L) {
            int end = Math.min(limit, rawEntries.size());
            selected = rawEntries.subList(0, end);
        } else if (sinceLogSeq > 0L) {
            List<JudgmentEntry> unseen = new ArrayList<>();
            for (JudgmentEntry e : rawEntries) {
                if (e.entryId() > sinceLogSeq) {
                    unseen.add(e);
                }
            }
            if (unseen.size() > limit) {
                selected = unseen.subList(unseen.size() - limit, unseen.size());
            } else {
                selected = unseen;
            }
        } else {
            long beforeId = (sinceLogSeq == Long.MIN_VALUE) ? 0L : -sinceLogSeq;
            List<JudgmentEntry> older = new ArrayList<>(limit);
            for (JudgmentEntry e : rawEntries) {
                if (e.entryId() < beforeId) {
                    older.add(e);
                    if (older.size() >= limit) {
                        break;
                    }
                }
            }
            selected = older;
        }
        List<JudgmentLogWireEntry> wire = new ArrayList<>(selected.size());
        for (JudgmentEntry e : selected) {
            wire.add(new JudgmentLogWireEntry(
                    e.entryId(),
                    e.episodeGenId(),
                    e.presetId(),
                    e.serverTick(),
                    e.eventKind(),
                    e.actorId(),
                    e.targetId(),
                    e.inputPhase(),
                    e.hitLocation() != null ? e.hitLocation().name() : "",
                    e.vitalHit(),
                    e.clashType(),
                    e.crossCounterUsed(),
                    e.defensePre(),
                    e.defensePost(),
                    e.hpPre(),
                    e.hpPost(),
                    e.staggerCancelled(),
                    e.dodgeResult(),
                    e.circleId(),
                    e.circleState(),
                    e.actorEngagementAgi(),
                    e.actorControl(),
                    e.detail()
            ));
        }
        return new S2cV1JudgmentLogBatch(
                JointMotionSchema.SCHEMA_VERSION,
                gen,
                cleared,
                log.sizeAuthorized(true),
                List.copyOf(wire)
        );
    }

    private void syncPrimaryHumanoidStatsFromService(UUID targetId) {
        if (targetId == null) {
            return;
        }
        CombatStatSnapshot hs = prototype.engine().statService().snapshot(targetId);
        this.primaryHumanoidStats = new NpcCombatStats(
                hs.str(), hs.agi(), hs.mana(), hs.vit(),
                hs.dex(), hs.def(), hs.reaction(), hs.insight()
        );
    }

    public UUID ensurePrimaryHumanoid(UUID playerId) {
        HumanoidPvpOpponentService oppSvc = prototype.engine().humanoidPvpOpponentService();
        if (oppSvc == null) {
            return null;
        }
        if (primaryHumanoidId != null && oppSvc.isOpponentAlive(primaryHumanoidId)) {
            return primaryHumanoidId;
        }
        UUID botId = primaryHumanoidId != null ? primaryHumanoidId : UUID.randomUUID();
        NpcCombatStats saved = this.primaryHumanoidStats;
        NpcCombatStats copy = new NpcCombatStats(
                saved.str(), saved.agi(), saved.mana(), saved.vit(),
                saved.dex(), saved.def(), saved.reaction(), saved.insight()
        );
        double maxDef = Math.max(20.0, 50.0 + (copy.def() - 10.0) * 10.0);
        HumanoidOpponentConfig cfg = new HumanoidOpponentConfig(
                botId, "PRIMARY", "인간형 대련 상대",
                HUMANOID_PVP_PAD[0], HUMANOID_PVP_PAD[1], HUMANOID_PVP_PAD[2],
                (float) HUMANOID_PVP_PAD[3], (float) HUMANOID_PVP_PAD[4],
                copy, ArmorGrade.LIGHT, true, maxDef, 0.10,
                0x03, 1.0, CombatBalanceConfig.STAGGER_THRESHOLD_BASE,
                null, 1, ReactivePolicy.NONE
        );
        HumanoidOpponentState st = spawnHumanoidEntity(cfg);
        primaryHumanoidId = st.opponentId();
        return primaryHumanoidId;
    }

    private HumanoidOpponentState spawnHumanoidEntity(HumanoidOpponentConfig cfg) {
        if (paperBridge != null) {
            return paperBridge.spawnHumanoid(cfg);
        }
        return prototype.engine().humanoidPvpOpponentService().spawnHeadless(cfg);
    }

    private void despawnHumanoidEntity(UUID id) {
        if (id == null) return;
        if (paperBridge != null) {
            paperBridge.despawnHumanoid(id);
        } else if (prototype.engine().humanoidPvpOpponentService() != null) {
            prototype.engine().humanoidPvpOpponentService().despawn(id);
        }
    }

    private void despawnAllHumanoids() {
        if (primaryHumanoidId != null) {
            despawnHumanoidEntity(primaryHumanoidId);
            primaryHumanoidId = null;
        }
        if (thirdHumanoidId != null) {
            despawnHumanoidEntity(thirdHumanoidId);
            thirdHumanoidId = null;
        }
        if (paperBridge == null && prototype.engine().humanoidPvpOpponentService() != null) {
            prototype.engine().humanoidPvpOpponentService().despawnAll();
        }
    }

    private UUID spawnOrResetGolem() {
        GolemCombatService golemSvc = prototype.golemCombatService();
        if (golemSvc == null) {
            return null;
        }
        if (paperBridge != null) {
            paperBridge.despawnGolem();
            paperBridge.spawnGolem(GOLEM_CENTER_PAD[0], GOLEM_CENTER_PAD[1], GOLEM_CENTER_PAD[2]);
            return golemSvc.activeGolemId();
        }
        UUID id = golemSvc.activeGolemId() != null ? golemSvc.activeGolemId() : UUID.randomUUID();
        golemSvc.registerGolem(id, GOLEM_CENTER_PAD[0], GOLEM_CENTER_PAD[1], GOLEM_CENTER_PAD[2], (float) GOLEM_CENTER_PAD[3]);
        return id;
    }

    private void despawnGolemOnly() {
        GolemCombatService golemSvc = prototype.golemCombatService();
        if (paperBridge != null) {
            paperBridge.despawnGolem();
        } else if (golemSvc != null && golemSvc.activeGolemId() != null) {
            UUID gid = golemSvc.activeGolemId();
            CombatCircleService circleSvc = prototype.engine().combatCircleService();
            if (circleSvc != null) {
                circleSvc.unregisterPveThreat(gid);
            }
            golemSvc.unregisterGolem(gid);
        }
    }

    private boolean isKnownPlayer(UUID id) {
        return playerModes.containsKey(id);
    }

    private static boolean isValidStat(double v) {
        return Double.isFinite(v) && v >= MIN_STAT_VALUE && v <= MAX_STAT_VALUE;
    }

    public static CombatStatType parseCombatStat(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "STR" -> CombatStatType.STR;
            case "AGI" -> CombatStatType.AGI;
            case "MANA" -> CombatStatType.MANA;
            case "VIT" -> CombatStatType.VIT;
            case "DEX" -> CombatStatType.DEX;
            case "DEF" -> CombatStatType.DEF;
            case "REACTION" -> CombatStatType.REACTION;
            case "INSIGHT" -> CombatStatType.INSIGHT;
            case "CONTROL" -> CombatStatType.CONTROL;
            default -> null;
        };
    }

    private static List<Double> zeros(int n) {
        return Collections.nCopies(n, 0.0);
    }

    private static Map<String, ComparisonPreset> buildPresets() {
        Map<String, ComparisonPreset> m = new LinkedHashMap<>();
        addPreset(m, "baseline", "Baseline (all 10, LIGHT armor, 6m)", "SELF", null, 10.0, null, ArmorGrade.LIGHT, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "control_below", "Control below CHOGOSOK (DEX=18 -> Ctrl=15.6)", "SELF", CombatStatType.DEX, 18.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "control_at", "Control at CHOGOSOK (DEX=18.57 -> Ctrl=16.0)", "SELF", CombatStatType.DEX, 18.571428571428573, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "control_above", "Control above CHOGOSOK (DEX=20 -> Ctrl=17.0)", "SELF", CombatStatType.DEX, 20.0, null, null, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "str_low", "STR low (8)", "SELF", CombatStatType.STR, 8.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "str_baseline", "STR baseline (10)", "SELF", CombatStatType.STR, 10.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "str_high", "STR high (24)", "SELF", CombatStatType.STR, 24.0, null, null, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "agi_low", "AGI low (8)", "SELF", CombatStatType.AGI, 8.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "agi_baseline", "AGI baseline (10)", "SELF", CombatStatType.AGI, 10.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "agi_high", "AGI high (24)", "SELF", CombatStatType.AGI, 24.0, null, null, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "vit_low", "VIT low (8)", "SELF", CombatStatType.VIT, 8.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "vit_baseline", "VIT baseline (10)", "SELF", CombatStatType.VIT, 10.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "vit_high", "VIT high (30)", "SELF", CombatStatType.VIT, 30.0, null, null, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "dex_low", "DEX low (8)", "SELF", CombatStatType.DEX, 8.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "dex_baseline", "DEX baseline (10)", "SELF", CombatStatType.DEX, 10.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "dex_high", "DEX high (24)", "SELF", CombatStatType.DEX, 24.0, null, null, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "def_low", "DEF low (8)", "SELF", CombatStatType.DEF, 8.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "def_baseline", "DEF baseline (10)", "SELF", CombatStatType.DEF, 10.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "def_high", "DEF high (24)", "SELF", CombatStatType.DEF, 24.0, null, null, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "reaction_below", "REACTION below (10)", "SELF", CombatStatType.REACTION, 10.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "reaction_at", "REACTION at (14)", "SELF", CombatStatType.REACTION, 14.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "reaction_above", "REACTION above (22)", "SELF", CombatStatType.REACTION, 22.0, null, null, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "insight_below", "INSIGHT below partial (11.9)", "SELF", CombatStatType.INSIGHT, 11.9, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "insight_at", "INSIGHT at partial (12.0)", "SELF", CombatStatType.INSIGHT, 12.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "insight_above", "INSIGHT full reveal (18.0)", "SELF", CombatStatType.INSIGHT, 18.0, null, null, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "pvp_insight_s1", "PvP Insight Stage 1 (10)", "SELF", CombatStatType.INSIGHT, 10.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "pvp_insight_s2", "PvP Insight Stage 2 (14)", "SELF", CombatStatType.INSIGHT, 14.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "pvp_insight_s3", "PvP Insight Stage 3 (18)", "SELF", CombatStatType.INSIGHT, 18.0, null, null, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "pvp_insight_s4", "PvP Insight Stage 4 (24)", "SELF", CombatStatType.INSIGHT, 24.0, null, null, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "armor_none", "Armor NONE_SHIRT (stagger comparison)", "SELF", null, 0.0, null, ArmorGrade.NONE_SHIRT, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "armor_light", "Armor LIGHT (stagger comparison)", "SELF", null, 0.0, null, ArmorGrade.LIGHT, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "armor_medium", "Armor MEDIUM (stagger comparison)", "SELF", null, 0.0, null, ArmorGrade.MEDIUM, 6.0, -90f, null, 0L, null, null);
        addPreset(m, "armor_heavy", "Armor HEAVY (stagger comparison)", "SELF", null, 0.0, null, ArmorGrade.HEAVY, 6.0, -90f, null, 0L, null, null);

        addPreset(m, "golem_front_smash", "Golem lock FRONT_SMASH", "GOLEM", null, 0.0, null, null, 6.0, -90f, "HAMLET_GOLEM_FRONT_SMASH", 0L, false, true);
        addPreset(m, "golem_blade_slash", "Golem lock BLADE_SLASH (weaponed)", "GOLEM", null, 0.0, null, null, 6.0, -90f, "HAMLET_GOLEM_BLADE_SLASH", 0L, true, true);
        addPreset(m, "golem_heavy_cleave", "Golem lock HEAVY_CLEAVE", "GOLEM", null, 0.0, null, null, 6.0, -90f, "HAMLET_GOLEM_HEAVY_CLEAVE", 0L, true, true);
        addPreset(m, "golem_wide_shockwave", "Golem lock WIDE_SHOCKWAVE (unparryable AoE)", "GOLEM", null, 0.0, null, null, 6.0, -90f, "HAMLET_GOLEM_WIDE_SHOCKWAVE", 0L, false, true);
        addPreset(m, "golem_dual_overlap", "Golem lock DUAL_OVERLAP (dual AoE)", "GOLEM", null, 0.0, null, null, 6.0, -90f, "HAMLET_GOLEM_DUAL_OVERLAP", 0L, false, true);
        return Collections.unmodifiableMap(m);
    }

    private static void addPreset(
            Map<String, ComparisonPreset> m,
            String id,
            String desc,
            String scope,
            CombatStatType stat,
            double val,
            Double ctrlOverride,
            ArmorGrade armor,
            double dist,
            float yaw,
            String patternId,
            long seed,
            Boolean golemWeaponed,
            Boolean golemBaseDodgeAi
    ) {
        m.put(id, new ComparisonPreset(id, desc, scope, stat, val, ctrlOverride, armor, dist, yaw, patternId, seed, golemWeaponed, golemBaseDodgeAi));
    }
}
