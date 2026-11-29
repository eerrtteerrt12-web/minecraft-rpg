package com.isekai.rpg.entity;

import com.isekai.rpg.core.JobClass;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.defense.HitLocation;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Manages apocalypse corrosion progression, 7 Angels of Doom, Scientist Boss 3-phase ritual,
 * loop termination, STAY/RETURN ending branches, and post-ending join closure per docs/RPG-세부-설계.md §6.
 */
public class EndgameService {

    public static final int TOTAL_ANGELS = 7;
    public static final double PHASE3_RESET_CHANT_SECONDS = 45.0;

    public enum ReturnResult {
        NOT_SELECTED, IN_PROGRESS, TRANSFER_FAILED, RETURNED, ALREADY_RETURNED
    }

    private final WorldDoomCounterService doomService;
    private final ProfileService profileService;

    private int corrosionStage = 0;
    private long apocalypseTriggeredAtEpochMs = 0L;
    private int remainingAngels = 0;
    private int defeatedAngelRemnants = 0;
    private boolean scientistSummoned = false;
    private boolean scientistDefeated = false;
    private int scientistPhase = 0;
    private boolean worldDamagePersisted = false;
    private boolean worldClosedToNewPlayers = false;
    private final Map<UUID, String> endingChoices = new LinkedHashMap<>();
    private final Set<UUID> cassianReturnSupport = new LinkedHashSet<>();
    private final Set<UUID> completedReturns = new LinkedHashSet<>();
    private final Set<UUID> returnsInProgress = new LinkedHashSet<>();

    // 3-Phase Scientist Boss combat tracking
    private final EnumMap<HitLocation, Double> bossLocationDamage = new EnumMap<>(HitLocation.class);
    private HitLocation bossAdaptiveBarrierLocation = null;
    private boolean bossPhase2TurretsActive = false;
    private double bossResetChantRemainingSeconds = PHASE3_RESET_CHANT_SECONDS;

    public EndgameService(WorldDoomCounterService doomService, ProfileService profileService) {
        this.doomService = Objects.requireNonNull(doomService, "doomService must not be null");
        this.profileService = profileService;
        this.doomService.linkEndgameService(this);
    }

    void onApocalypseTriggeredLocked() {
        if (corrosionStage == 0) {
            corrosionStage = 1;
        }
        if (apocalypseTriggeredAtEpochMs == 0L) {
            apocalypseTriggeredAtEpochMs = System.currentTimeMillis();
        }
        if (remainingAngels == 0 && defeatedAngelRemnants == 0 && !scientistSummoned && !scientistDefeated) {
            remainingAngels = TOTAL_ANGELS;
        }
    }

    void applyPersistedStateLocked(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        this.corrosionStage = Math.max(0, Math.min(3, asInt(raw.get("corrosionStage"), 0)));
        this.apocalypseTriggeredAtEpochMs = Math.max(0L, asLong(raw.get("apocalypseTriggeredAtEpochMs"), 0L));
        this.remainingAngels = Math.max(0, Math.min(TOTAL_ANGELS, asInt(raw.get("remainingAngels"), 0)));
        this.defeatedAngelRemnants = Math.max(0, Math.min(TOTAL_ANGELS, asInt(raw.get("defeatedAngelRemnants"), 0)));
        this.scientistSummoned = asBool(raw.get("scientistSummoned"), false);
        this.scientistDefeated = asBool(raw.get("scientistDefeated"), false);
        this.scientistPhase = Math.max(0, Math.min(3, asInt(raw.get("scientistPhase"), 0)));
        this.worldDamagePersisted = asBool(raw.get("worldDamagePersisted"), false);
        this.worldClosedToNewPlayers = asBool(raw.get("worldClosedToNewPlayers"), false);
        this.bossPhase2TurretsActive = asBool(raw.get("bossPhase2TurretsActive"), false);
        this.bossResetChantRemainingSeconds = Math.max(0.0, asDouble(raw.get("bossResetChantRemainingSeconds"), PHASE3_RESET_CHANT_SECONDS));

        Object barrierObj = raw.get("bossAdaptiveBarrierLocation");
        if (barrierObj != null) {
            try {
                this.bossAdaptiveBarrierLocation = HitLocation.valueOf(String.valueOf(barrierObj).trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                this.bossAdaptiveBarrierLocation = null;
            }
        }

        Object dmgObj = raw.get("bossLocationDamage");
        if (dmgObj instanceof Map<?, ?> dmgMap) {
            bossLocationDamage.clear();
            for (HitLocation loc : HitLocation.values()) {
                double val = asDouble(dmgMap.get(loc.name()), 0.0);
                if (Double.isFinite(val) && val > 0.0) {
                    bossLocationDamage.put(loc, val);
                }
            }
        }

        Object choicesObj = raw.get("endingChoices");
        if (choicesObj instanceof Map<?, ?> choicesMap) {
            endingChoices.clear();
            for (Map.Entry<?, ?> entry : choicesMap.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    try {
                        endingChoices.put(UUID.fromString(String.valueOf(entry.getKey())), String.valueOf(entry.getValue()));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        }
        readUuidSet(raw.get("cassianReturnSupport"), cassianReturnSupport);
        readUuidSet(raw.get("completedReturns"), completedReturns);
    }

    Map<String, Object> serializeStateLocked() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("corrosionStage", corrosionStage);
        out.put("apocalypseTriggeredAtEpochMs", apocalypseTriggeredAtEpochMs);
        out.put("remainingAngels", remainingAngels);
        out.put("defeatedAngelRemnants", defeatedAngelRemnants);
        out.put("scientistSummoned", scientistSummoned);
        out.put("scientistDefeated", scientistDefeated);
        out.put("scientistPhase", scientistPhase);
        out.put("worldDamagePersisted", worldDamagePersisted);
        out.put("worldClosedToNewPlayers", worldClosedToNewPlayers);
        out.put("bossPhase2TurretsActive", bossPhase2TurretsActive);
        out.put("bossResetChantRemainingSeconds", bossResetChantRemainingSeconds);
        if (bossAdaptiveBarrierLocation != null) {
            out.put("bossAdaptiveBarrierLocation", bossAdaptiveBarrierLocation.name());
        }
        Map<String, Object> dmgMap = new LinkedHashMap<>();
        for (Map.Entry<HitLocation, Double> e : bossLocationDamage.entrySet()) {
            dmgMap.put(e.getKey().name(), e.getValue());
        }
        out.put("bossLocationDamage", dmgMap);

        Map<String, Object> choicesMap = new LinkedHashMap<>();
        for (Map.Entry<UUID, String> e : endingChoices.entrySet()) {
            choicesMap.put(e.getKey().toString(), e.getValue());
        }
        out.put("endingChoices", choicesMap);
        if (!cassianReturnSupport.isEmpty()) {
            out.put("cassianReturnSupport", cassianReturnSupport.stream().map(UUID::toString).toList());
        }
        if (!completedReturns.isEmpty()) {
            out.put("completedReturns", completedReturns.stream().map(UUID::toString).toList());
        }
        return out;
    }

    private static void readUuidSet(Object raw, Set<UUID> destination) {
        destination.clear();
        if (raw instanceof Iterable<?> ids) {
            for (Object id : ids) {
                try {
                    destination.add(UUID.fromString(String.valueOf(id)));
                } catch (IllegalArgumentException ignored) {
                    // Skip malformed or unknown IDs from old state files.
                }
            }
        }
    }

    public double getCorrosionLevel() {
        synchronized (doomService) {
            DoomCounterSnapshot snap = doomService.getCounterSnapshot();
            if (!snap.apocalypseTriggered() || snap.loopStopped()) {
                return 0.0;
            }
            return corrosionStage;
        }
    }

    public int getCorrosionStage() {
        synchronized (doomService) {
            return corrosionStage;
        }
    }

    public int advanceCorrosionStage(long elapsedMinutes) {
        synchronized (doomService) {
            DoomCounterSnapshot snap = doomService.getCounterSnapshot();
            if (!snap.apocalypseTriggered() || snap.loopStopped()) {
                return 0;
            }
            int before = corrosionStage;
            if (corrosionStage < 1) {
                corrosionStage = 1;
            }
            if (elapsedMinutes >= 30L && remainingAngels >= 4 && corrosionStage < 2) {
                corrosionStage = 2;
            }
            if (elapsedMinutes >= 90L && remainingAngels > 0 && corrosionStage < 3) {
                corrosionStage = 3;
            }
            if (corrosionStage != before) {
                doomService.save();
            }
            return corrosionStage;
        }
    }

    public int tickCorrosionElapsed() {
        synchronized (doomService) {
            if (apocalypseTriggeredAtEpochMs <= 0L) {
                return getCorrosionStage();
            }
            long elapsedMinutes = Math.max(0L, (System.currentTimeMillis() - apocalypseTriggeredAtEpochMs) / 60000L);
            return advanceCorrosionStage(elapsedMinutes);
        }
    }

    public int getRemainingAngels() {
        synchronized (doomService) {
            return remainingAngels;
        }
    }

    public int getDefeatedAngelRemnants() {
        synchronized (doomService) {
            return defeatedAngelRemnants;
        }
    }

    public void defeatAngel() {
        synchronized (doomService) {
            DoomCounterSnapshot snap = doomService.getCounterSnapshot();
            if (!snap.apocalypseTriggered() || snap.loopStopped()) {
                return;
            }
            if (remainingAngels > 0) {
                remainingAngels--;
                defeatedAngelRemnants = Math.min(TOTAL_ANGELS, defeatedAngelRemnants + 1);
                doomService.save();
            }
        }
    }

    public boolean summonScientist(boolean hasRemnantsAndCore) {
        synchronized (doomService) {
            DoomCounterSnapshot snap = doomService.getCounterSnapshot();
            if (!snap.apocalypseTriggered() || snap.loopStopped() || remainingAngels != 0 || !hasRemnantsAndCore || scientistDefeated) {
                return false;
            }
            if (!scientistSummoned) {
                scientistSummoned = true;
                scientistPhase = 1;
                bossLocationDamage.clear();
                bossAdaptiveBarrierLocation = null;
                bossPhase2TurretsActive = false;
                bossResetChantRemainingSeconds = PHASE3_RESET_CHANT_SECONDS;
                doomService.save();
            }
            return true;
        }
    }

    public void defeatScientist() {
        synchronized (doomService) {
            DoomCounterSnapshot snap = doomService.getCounterSnapshot();
            if (!snap.apocalypseTriggered() || snap.loopStopped() || !scientistSummoned || remainingAngels > 0) {
                return;
            }
            scientistDefeated = true;
            scientistPhase = 0;
            worldDamagePersisted = true;
            worldClosedToNewPlayers = true;
            doomService.stopLoop();
        }
    }

    public boolean isScientistSummoned() {
        synchronized (doomService) {
            return scientistSummoned;
        }
    }

    public boolean isScientistDefeated() {
        synchronized (doomService) {
            return scientistDefeated;
        }
    }

    public boolean isWorldDamagePersisted() {
        synchronized (doomService) {
            return worldDamagePersisted;
        }
    }

    public boolean isWorldClosedToNewPlayers() {
        synchronized (doomService) {
            return worldClosedToNewPlayers;
        }
    }

    /** Persists Cassian's assistance from a trusted story or operator action. */
    public boolean grantCassianReturnSupport(UUID playerId) {
        if (playerId == null || profileService == null || !profileService.hasPersistedProfile(playerId)) {
            return false;
        }
        synchronized (doomService) {
            if (doomService.isReadOnlyNoop()) {
                return false;
            }
            if (cassianReturnSupport.add(playerId)) {
                doomService.save();
            }
            return true;
        }
    }

    public boolean hasEndingReturnAuthority(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        synchronized (doomService) {
            return cassianReturnSupport.contains(playerId) || playerIsSssArchmage(playerId);
        }
    }

    public boolean chooseEndingBranch(UUID playerId, String branch) {
        return chooseEndingBranch(playerId, branch, false);
    }

    /** A trusted caller may confirm that an eligible supporter is present for this choice. */
    public boolean chooseEndingBranch(UUID playerId, String branch, boolean hasSssArchmageAvailable) {
        if (playerId == null || branch == null || branch.isBlank()) {
            return false;
        }
        String norm = branch.trim().toUpperCase(Locale.ROOT);
        synchronized (doomService) {
            DoomCounterSnapshot snap = doomService.getCounterSnapshot();
            if (!snap.loopStopped() || doomService.isReadOnlyNoop() || returnsInProgress.contains(playerId)) {
                return false;
            }
            if (completedReturns.contains(playerId)) {
                return "RETURN".equals(norm);
            }
            if (!"STAY".equals(norm) && !"RETURN".equals(norm)) {
                return false;
            }
            if (norm.equals(endingChoices.get(playerId))) {
                return true;
            }
            if ("RETURN".equals(norm) && !hasSssArchmageAvailable && !hasEndingReturnAuthority(playerId)) {
                return false;
            }
            endingChoices.put(playerId, norm);
            doomService.save();
            return true;
        }
    }

    /** Executes a saved return choice once. The Paper adapter supplies the actual transfer. */
    public ReturnResult executeReturn(UUID playerId, BooleanSupplier transfer) {
        Objects.requireNonNull(transfer, "transfer");
        synchronized (doomService) {
            if (playerId == null || doomService.isReadOnlyNoop() || !doomService.getCounterSnapshot().loopStopped()
                    || !"RETURN".equals(endingChoices.get(playerId))) {
                return ReturnResult.NOT_SELECTED;
            }
            if (completedReturns.contains(playerId)) {
                return ReturnResult.ALREADY_RETURNED;
            }
            if (!returnsInProgress.add(playerId)) {
                return ReturnResult.IN_PROGRESS;
            }
            try {
                if (!transfer.getAsBoolean()) {
                    return ReturnResult.TRANSFER_FAILED;
                }
                completedReturns.add(playerId);
                doomService.save();
                return ReturnResult.RETURNED;
            } finally {
                returnsInProgress.remove(playerId);
            }
        }
    }

    public boolean hasReturned(UUID playerId) {
        synchronized (doomService) {
            return completedReturns.contains(playerId);
        }
    }

    public String getEndingChoice(UUID playerId) {
        if (playerId == null) {
            return null;
        }
        synchronized (doomService) {
            return endingChoices.get(playerId);
        }
    }

    public Map<UUID, String> getEndingChoices() {
        synchronized (doomService) {
            return Collections.unmodifiableMap(new LinkedHashMap<>(endingChoices));
        }
    }

    public boolean canPlayerJoin(UUID playerId) {
        boolean closed;
        synchronized (doomService) {
            closed = this.worldClosedToNewPlayers;
        }
        if (!closed) {
            return true;
        }
        return playerId != null && profileService != null && profileService.hasPersistedProfile(playerId);
    }

    // --- 3-Phase Scientist Boss Mechanics ---

    public int getScientistPhase() {
        synchronized (doomService) {
            return scientistPhase;
        }
    }

    public void setBossPhase(int phase) {
        synchronized (doomService) {
            if (!scientistSummoned || scientistDefeated) {
                return;
            }
            int clamped = Math.max(1, Math.min(3, phase));
            this.scientistPhase = clamped;
            if (clamped == 2) {
                this.bossPhase2TurretsActive = true;
            } else if (clamped == 3) {
                this.bossPhase2TurretsActive = true;
                this.bossResetChantRemainingSeconds = PHASE3_RESET_CHANT_SECONDS;
            }
            doomService.save();
        }
    }

    public HitLocation getBossAdaptiveBarrierLocation() {
        synchronized (doomService) {
            return bossAdaptiveBarrierLocation;
        }
    }

    public boolean isBossPhase2TurretsActive() {
        synchronized (doomService) {
            return bossPhase2TurretsActive;
        }
    }

    public double getBossResetChantRemainingSeconds() {
        synchronized (doomService) {
            return bossResetChantRemainingSeconds;
        }
    }

    /**
     * Records a hit against SCIENTIST_BOSS and returns effective damage after Phase 1 adaptive barrier.
     * In Phase 1, hits to the currently adapted HitLocation are reduced to 20% while alternating
     * HitLocations shifts the adaptive barrier once another zone exceeds it.
     */
    public double recordBossHit(HitLocation location, double rawDamage) {
        if (!Double.isFinite(rawDamage) || rawDamage <= 0.0) {
            return 0.0;
        }
        HitLocation hitLoc = location != null ? location : HitLocation.TORSO;
        synchronized (doomService) {
            if (!scientistSummoned || scientistDefeated) {
                return rawDamage;
            }
            if (scientistPhase == 1) {
                boolean resisted = (bossAdaptiveBarrierLocation == hitLoc);
                double effective = resisted ? rawDamage * 0.20 : rawDamage;
                double updated = bossLocationDamage.getOrDefault(hitLoc, 0.0) + effective;
                if (!Double.isFinite(updated)) {
                    updated = Double.MAX_VALUE;
                }
                bossLocationDamage.put(hitLoc, updated);

                HitLocation highestLoc = bossAdaptiveBarrierLocation;
                double highestVal = highestLoc != null ? bossLocationDamage.getOrDefault(highestLoc, 0.0) : -1.0;
                for (Map.Entry<HitLocation, Double> entry : bossLocationDamage.entrySet()) {
                    if (entry.getValue() > highestVal) {
                        highestVal = entry.getValue();
                        highestLoc = entry.getKey();
                    }
                }
                bossAdaptiveBarrierLocation = highestLoc;
                return effective;
            }
            return rawDamage;
        }
    }

    public void updateScientistBossHpRatio(double hpRatio) {
        if (!Double.isFinite(hpRatio)) {
            return;
        }
        synchronized (doomService) {
            if (!scientistSummoned || scientistDefeated) {
                return;
            }
            int before = scientistPhase;
            if (hpRatio <= 0.25 && scientistPhase < 3) {
                scientistPhase = 3;
                bossPhase2TurretsActive = true;
                bossResetChantRemainingSeconds = PHASE3_RESET_CHANT_SECONDS;
            } else if (hpRatio <= 0.65 && scientistPhase < 2) {
                scientistPhase = 2;
                bossPhase2TurretsActive = true;
            }
            if (scientistPhase != before) {
                doomService.save();
            }
        }
    }

    /**
     * Advances Phase 3 "Dimensional Reset" 45-second chant timer.
     * Returns true if the chant finished un-interrupted (reset reached 0.0).
     */
    public boolean tickPhase3ResetChant(double elapsedSeconds) {
        if (!Double.isFinite(elapsedSeconds) || elapsedSeconds <= 0.0) {
            return false;
        }
        synchronized (doomService) {
            if (!scientistSummoned || scientistDefeated || scientistPhase != 3) {
                return false;
            }
            bossResetChantRemainingSeconds = Math.max(0.0, bossResetChantRemainingSeconds - elapsedSeconds);
            return bossResetChantRemainingSeconds <= 0.0;
        }
    }

    private boolean playerIsSssArchmage(UUID playerId) {
        if (profileService == null || playerId == null) {
            return false;
        }
        Optional<PlayerRpgProfile> cached = profileService.find(playerId);
        if (cached.isPresent()) {
            return cached.get().getJobClass() == JobClass.SSS_ARCHMAGE;
        }
        if (profileService.hasPersistedProfile(playerId)) {
            return profileService.createOrLoad(playerId).getJobClass() == JobClass.SSS_ARCHMAGE;
        }
        return false;
    }

    private static int asInt(Object val, int fallback) {
        return val instanceof Number n ? n.intValue() : fallback;
    }

    private static long asLong(Object val, long fallback) {
        return val instanceof Number n ? n.longValue() : fallback;
    }

    private static double asDouble(Object val, double fallback) {
        return val instanceof Number n ? n.doubleValue() : fallback;
    }

    private static boolean asBool(Object val, boolean fallback) {
        return val instanceof Boolean b ? b : fallback;
    }
}
