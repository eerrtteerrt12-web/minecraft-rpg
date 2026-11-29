package com.isekai.rpg.core;

import com.isekai.rpg.content.FactionService;
import com.isekai.rpg.content.PrologueService;
import com.isekai.rpg.content.QuestService;
import com.isekai.rpg.content.TranslationService;
import com.isekai.rpg.defense.DefaultUnifiedDefenseService;
import com.isekai.rpg.defense.UnifiedDefenseService;
import com.isekai.rpg.entity.EntityIntelligenceService;
import com.isekai.rpg.ui.StatusUiService;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * Standalone & server-shared RPG runtime facade.
 * Works with zero Bukkit server mocks via IsekaiRpgRuntime.create(Path).
 */
public final class IsekaiRpgRuntime implements AutoCloseable, RpgModuleHook {

    private final Path dataDir;
    private final String playersSubdir;
    private final ProfileService profileService;
    private final InnerContentService innerContentService;
    private final ClassService classService;
    private final DefaultUnifiedDefenseService defenseService;
    private final TranslationService translationService;
    private final FactionService factionService;
    private final QuestService questService;
    private final PrologueService prologueService;
    private final StatusUiService statusUiService;

    private final List<RpgModuleHook> hooks = new ArrayList<>();
    private final Set<String> loadedHookIds = new LinkedHashSet<>();

    private volatile CombatIntegrationHook combatHook;
    private volatile EntityIntelligenceService entityIntelligenceService;
    private volatile Object combatService;
    private volatile Object combatEngineService;
    private volatile Object endgameService;

    private IsekaiRpgRuntime(Path dataDir, int maxLevel, ClassLoader hookLoader, String playersSubdir) {
        this.dataDir = Objects.requireNonNull(dataDir, "dataDir must not be null");
        this.playersSubdir = (playersSubdir == null || playersSubdir.isBlank()) ? "players" : playersSubdir.trim();
        this.profileService = new ProfileService(dataDir, maxLevel, this.playersSubdir);
        this.innerContentService = new InnerContentService(profileService);
        this.classService = new ClassService(profileService, innerContentService);
        this.defenseService = new DefaultUnifiedDefenseService(profileService);
        this.translationService = new TranslationService();
        this.factionService = new FactionService(profileService);
        this.questService = new QuestService(profileService, factionService, innerContentService);
        this.prologueService = new PrologueService(profileService, questService);
        this.statusUiService = new StatusUiService(profileService, defenseService, factionService, questService);

        discoverHooks(hookLoader);
    }

    public static IsekaiRpgRuntime create(Path dataDir) {
        return create(dataDir, PlayerRpgProfile.DEFAULT_MAX_LEVEL, IsekaiRpgRuntime.class.getClassLoader(), "players");
    }

    public static IsekaiRpgRuntime create(Path dataDir, ClassLoader hookLoader) {
        return create(dataDir, PlayerRpgProfile.DEFAULT_MAX_LEVEL, hookLoader, "players");
    }

    public static IsekaiRpgRuntime create(Path dataDir, int maxLevel, ClassLoader hookLoader) {
        return create(dataDir, maxLevel, hookLoader, "players");
    }

    public static IsekaiRpgRuntime create(Path dataDir, int maxLevel, ClassLoader hookLoader, String playersSubdir) {
        return new IsekaiRpgRuntime(dataDir, maxLevel, hookLoader, playersSubdir);
    }

    public boolean isV1IsolatedMode() {
        return !"players".equals(playersSubdir);
    }

    public String playersSubdir() {
        return playersSubdir;
    }

    private void discoverHooks(ClassLoader loader) {
        ClassLoader effective = loader != null ? loader : IsekaiRpgRuntime.class.getClassLoader();
        ServiceLoader<RpgModuleHook> serviceLoader = ServiceLoader.load(RpgModuleHook.class, effective);
        for (RpgModuleHook hook : serviceLoader) {
            if (hook == null) {
                continue;
            }
            hooks.add(hook);
            String id = hook.id();
            if (id != null && !id.isBlank()) {
                loadedHookIds.add(id.trim().toLowerCase(Locale.ROOT));
            }
            hook.onRegister(this);
        }
    }

    public Path dataDir() {
        return dataDir;
    }

    @Override
    public String id() {
        return "core";
    }

    @Override
    public UnifiedDefenseService defenseService() {
        return defenseService;
    }

    public DefaultUnifiedDefenseService defaultDefenseService() {
        return defenseService;
    }

    public ProfileService profileService() {
        return profileService;
    }

    public InnerContentService innerContentService() {
        return innerContentService;
    }

    public ClassService classService() {
        return classService;
    }

    public TranslationService translationService() {
        return translationService;
    }

    public FactionService factionService() {
        return factionService;
    }

    public QuestService questService() {
        return questService;
    }

    public PrologueService prologueService() {
        return prologueService;
    }

    public StatusUiService statusUiService() {
        return statusUiService;
    }

    @Override
    public void registerCombatHook(CombatIntegrationHook hook) {
        this.combatHook = hook;
    }

    public CombatIntegrationHook combatHook() {
        return combatHook;
    }

    public void registerEntityIntelligenceService(EntityIntelligenceService service) {
        this.entityIntelligenceService = service;
    }

    public EntityIntelligenceService entityIntelligenceService() {
        return entityIntelligenceService;
    }

    @Override
    public EntityIntelligenceService intelligenceService() {
        return entityIntelligenceService;
    }

    public void registerCombatService(Object combatService) {
        this.combatService = combatService;
    }

    public Object combatService() {
        return combatService;
    }

    public void registerCombatEngineService(Object combatEngineService) {
        this.combatEngineService = combatEngineService;
    }

    public Object combatEngineService() {
        return combatEngineService;
    }

    public void registerEndgameService(Object endgameService) {
        this.endgameService = endgameService;
    }

    public Object endgameService() {
        return endgameService;
    }

    public boolean hasCombatHook() {
        return combatHook != null || hasModuleHook("combat");
    }

    public boolean hasModuleHook(String hookId) {
        if (hookId == null || hookId.isBlank()) {
            return false;
        }
        return loadedHookIds.contains(hookId.trim().toLowerCase(Locale.ROOT));
    }

    public List<RpgModuleHook> hooks() {
        return Collections.unmodifiableList(hooks);
    }

    @Override
    public void close() {
        profileService.saveAll();
    }
}
