package com.isekai.rpg.entity;

import com.isekai.rpg.content.QuestService;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Listens to EntityDeathEvent (which also covers PlayerDeathEvent in Paper) to update
 * the global sentient death counter, advance Q001_SOLEIL_WELCOME PATROL_SLIME kills,
 * and trigger Angel/Scientist endgame transitions.
 */
public final class EntityDeathListener implements Listener {

    private static final int PATROL_SLIME_TARGET_KILLS = 3;

    private final EntityIntelligenceService intelligenceService;
    private final EndgameService endgameService;
    private final QuestService questService;
    private final Map<UUID, Integer> slimeKillsByPlayer = new ConcurrentHashMap<>();

    public EntityDeathListener(
            EntityIntelligenceService intelligenceService,
            EndgameService endgameService,
            QuestService questService
    ) {
        this.intelligenceService = Objects.requireNonNull(intelligenceService, "intelligenceService must not be null");
        this.endgameService = Objects.requireNonNull(endgameService, "endgameService must not be null");
        this.questService = questService;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityDeath(EntityDeathEvent event) {
        LivingEntity entity = event.getEntity();
        String entityKey = StarterZoneEntityTagger.readEntityKey(entity);

        intelligenceService.recordEntityDeath(entityKey);

        if ("ANGEL_OF_DOOM".equals(entityKey)) {
            endgameService.defeatAngel();
        } else if ("SCIENTIST_BOSS".equals(entityKey)) {
            endgameService.defeatScientist();
        }

        if ("SLIME".equals(entityKey) && questService != null) {
            Player killer = entity.getKiller();
            if (killer != null) {
                UUID killerId = killer.getUniqueId();
                String state = questService.getQuestState(killerId, QuestService.QUEST_FIRST);
                if ("ACTIVE".equalsIgnoreCase(state)) {
                    int kills = slimeKillsByPlayer.merge(killerId, 1, Integer::sum);
                    if (kills >= PATROL_SLIME_TARGET_KILLS) {
                        questService.markStepCompleted(killerId, QuestService.STEP_PATROL_SLIME);
                    }
                }
            }
        }
    }
}
