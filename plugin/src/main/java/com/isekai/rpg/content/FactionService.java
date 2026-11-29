package com.isekai.rpg.content;

import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Native continent faction and reputation service per docs/RPG-세부-설계.md §1.2.
 */
public final class FactionService {

    public static final int MIN_REPUTATION = -1000;
    public static final int MAX_REPUTATION = 1000;

    public static final String FACTION_VALENTIA_CROWN = "valentia_crown";
    public static final String FACTION_ORDEN_THEOCRACY = "orden_theocracy";
    public static final String FACTION_VARKA_LEAGUE = "varka_league";
    public static final String FACTION_DRAKENGARD_MARCH = "drakengard_march";
    public static final String FACTION_SKALKIN_TRIBES = "skalkin_tribes";
    public static final String FACTION_ELEMENTAL_CONCLAVE = "elemental_conclave";
    public static final String FACTION_PIONEER_GUILD = "pioneer_guild";

    public enum ReputationTier {
        HOSTILE("적대", -1000, -300, 1.50),
        WARY("경계", -299, -50, 1.25),
        NEUTRAL("중립", -49, 49, 1.00),
        FRIENDLY("우호", 50, 299, 0.90),
        TRUSTED("신뢰", 300, 699, 0.85),
        ALLIED("동맹", 700, 1000, 0.80);

        private final String koreanName;
        private final int minRep;
        private final int maxRep;
        private final double merchantPriceMultiplier;

        ReputationTier(String koreanName, int minRep, int maxRep, double merchantPriceMultiplier) {
            this.koreanName = koreanName;
            this.minRep = minRep;
            this.maxRep = maxRep;
            this.merchantPriceMultiplier = merchantPriceMultiplier;
        }

        public String koreanName() {
            return koreanName;
        }

        public int minRep() {
            return minRep;
        }

        public int maxRep() {
            return maxRep;
        }

        public double merchantPriceMultiplier() {
            return merchantPriceMultiplier;
        }

        public static ReputationTier fromReputation(int rep) {
            int clamped = clampReputation(rep);
            for (ReputationTier tier : values()) {
                if (clamped >= tier.minRep && clamped <= tier.maxRep) {
                    return tier;
                }
            }
            return NEUTRAL;
        }
    }

    private static final Map<String, String> FACTION_NAMES;
    static {
        Map<String, String> names = new LinkedHashMap<>();
        names.put(FACTION_VALENTIA_CROWN, "발렌티아 왕국 (2번 왕국)");
        names.put(FACTION_ORDEN_THEOCRACY, "오르덴 신성교국 (1번 왕국)");
        names.put(FACTION_VARKA_LEAGUE, "바르카 상업연방 (3번 왕국)");
        names.put(FACTION_DRAKENGARD_MARCH, "드라켄가드 산악령 (4번 변경)");
        names.put(FACTION_SKALKIN_TRIBES, "스칼-킨 부족연합");
        names.put(FACTION_ELEMENTAL_CONCLAVE, "에테르 정령회");
        names.put(FACTION_PIONEER_GUILD, "이방인 개척자 길드");
        FACTION_NAMES = Collections.unmodifiableMap(names);
    }

    private final ProfileService profileService;

    public FactionService(ProfileService profileService) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
    }

    public static String normalizeFactionId(String rawFactionId) {
        if (rawFactionId == null || rawFactionId.isBlank()) {
            return null;
        }
        String norm = rawFactionId.trim().toLowerCase(Locale.ROOT);
        switch (norm) {
            case "kingdom_2":
            case "valentia":
            case "valentia_crown":
                return FACTION_VALENTIA_CROWN;
            case "kingdom_1":
            case "orden_theocracy":
                return FACTION_ORDEN_THEOCRACY;
            case "kingdom_3":
            case "varka_league":
                return FACTION_VARKA_LEAGUE;
            case "kingdom_4":
            case "drakengard_march":
                return FACTION_DRAKENGARD_MARCH;
            case "skalkin_tribes":
                return FACTION_SKALKIN_TRIBES;
            case "elemental_conclave":
                return FACTION_ELEMENTAL_CONCLAVE;
            case "pioneer_guild":
                return FACTION_PIONEER_GUILD;
            default:
                return null;
        }
    }

    public static Map<String, String> allFactions() {
        return FACTION_NAMES;
    }

    public static int clampReputation(int value) {
        return Math.max(MIN_REPUTATION, Math.min(MAX_REPUTATION, value));
    }

    public int getReputation(UUID playerId, String factionId) {
        String canonical = normalizeFactionId(factionId);
        if (canonical == null) {
            return 0;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        return profile.getFactionReputations().getOrDefault(canonical, 0);
    }

    public int adjustReputation(UUID playerId, String factionId, int delta) {
        String canonical = normalizeFactionId(factionId);
        if (canonical == null) {
            return 0;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        int current = profile.getFactionReputations().getOrDefault(canonical, 0);
        int updated = clampReputation(current + delta);
        profile.getFactionReputations().put(canonical, updated);
        profileService.save(playerId);
        return updated;
    }

    public ReputationTier getTier(UUID playerId, String factionId) {
        return ReputationTier.fromReputation(getReputation(playerId, factionId));
    }

    public double getMerchantPriceMultiplier(UUID playerId, String factionId) {
        return getTier(playerId, factionId).merchantPriceMultiplier();
    }
}
