package com.isekai.rpg.entity;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Canonical classification of sentient vs non-sentient entities per docs/RPG-세부-설계.md §5.2.
 * Unknown or blank entity keys default safely to non-sentient (false).
 */
public final class EntityIntelligenceRegistry {

    private static final Set<String> SENTIENT_KEYS;
    private static final Set<String> NON_SENTIENT_KEYS;

    static {
        Set<String> sentient = new LinkedHashSet<>();
        // Vanilla sentient (10)
        sentient.add("PLAYER");
        sentient.add("VILLAGER");
        sentient.add("WANDERING_TRADER");
        sentient.add("PILLAGER");
        sentient.add("VINDICATOR");
        sentient.add("EVOKER");
        sentient.add("ILLUSIONER");
        sentient.add("WITCH");
        sentient.add("PIGLIN");
        sentient.add("PIGLIN_BRUTE");
        // Custom RPG sentient (11)
        sentient.add("LIZARDMAN");
        sentient.add("SKALKIN_WARRIOR");
        sentient.add("SKALKIN_SHAMAN");
        sentient.add("SPIRIT");
        sentient.add("FOREST_SPIRIT");
        sentient.add("AETHER_SPIRIT");
        sentient.add("NPC_HUMAN");
        sentient.add("BANDIT");
        sentient.add("CULTIST");
        sentient.add("GOBLIN");
        sentient.add("ORC");
        SENTIENT_KEYS = Collections.unmodifiableSet(sentient);

        Set<String> nonSentient = new LinkedHashSet<>();
        // Non-sentient story entities and development fixtures.
        nonSentient.add("SLIME");
        nonSentient.add("KING_SLIME");
        nonSentient.add("MAGMA_CUBE");
        nonSentient.add("SILVERFISH");
        nonSentient.add("ENDERMITE");
        nonSentient.add("PHANTOM");
        nonSentient.add("SPIDER");
        nonSentient.add("CAVE_SPIDER");
        nonSentient.add("CREEPER");
        nonSentient.add("ZOMBIE");
        nonSentient.add("HUSK");
        nonSentient.add("DROWNED");
        nonSentient.add("SKELETON");
        nonSentient.add("STRAY");
        nonSentient.add("BOGGED");
        nonSentient.add("WITHER_SKELETON");
        nonSentient.add("BLAZE");
        nonSentient.add("GHAST");
        nonSentient.add("GUARDIAN");
        nonSentient.add("ELDER_GUARDIAN");
        nonSentient.add("SHULKER");
        nonSentient.add("WARDEN");
        nonSentient.add("IRON_GOLEM");
        nonSentient.add(HamletIronGolemSpawner.HAMLET_IRON_GOLEM);
        nonSentient.add("SNOW_GOLEM");
        nonSentient.add("COW");
        nonSentient.add("PIG");
        nonSentient.add("SHEEP");
        nonSentient.add("CHICKEN");
        nonSentient.add("HORSE");
        nonSentient.add("WOLF");
        nonSentient.add("WILD_BOAR");
        nonSentient.add("ANGEL_OF_DOOM");
        nonSentient.add("SCIENTIST_BOSS");
        nonSentient.add("TRIAL_HUMANOID_OPPONENT");
        NON_SENTIENT_KEYS = Collections.unmodifiableSet(nonSentient);
    }

    public static String normalizeKey(String entityKey) {
        if (entityKey == null) {
            return "";
        }
        String trimmed = entityKey.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        int colon = trimmed.indexOf(':');
        if (colon >= 0) {
            trimmed = trimmed.substring(colon + 1).trim();
        }
        if (trimmed.isEmpty()) {
            return "";
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }

    public boolean isSentient(String entityKey) {
        String norm = normalizeKey(entityKey);
        if (norm.isEmpty() || NON_SENTIENT_KEYS.contains(norm)) {
            return false;
        }
        return SENTIENT_KEYS.contains(norm);
    }

    public boolean isExplicitlyNonSentient(String entityKey) {
        String norm = normalizeKey(entityKey);
        return !norm.isEmpty() && NON_SENTIENT_KEYS.contains(norm);
    }

    public Set<String> sentientKeys() {
        return SENTIENT_KEYS;
    }

    public Set<String> nonSentientKeys() {
        return NON_SENTIENT_KEYS;
    }
}
