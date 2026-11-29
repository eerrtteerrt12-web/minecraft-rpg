package com.isekai.rpg.entity;

import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

import java.util.Objects;

/**
 * Enforces post-ending new player join closure on AsyncPlayerPreLoginEvent while allowing
 * existing players with persisted RPG profiles to rejoin normally.
 */
public final class EndgameJoinListener implements Listener {

    private static final String LOOP_CLOSED_MESSAGE =
            "이 세계의 차원 루프가 정지되어 새로운 소환이 닫혔습니다.";

    private final EndgameService endgameService;

    public EndgameJoinListener(EndgameService endgameService) {
        this.endgameService = Objects.requireNonNull(endgameService, "endgameService must not be null");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAsyncPlayerPreLogin(AsyncPlayerPreLoginEvent event) {
        if (!endgameService.canPlayerJoin(event.getUniqueId())) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text(LOOP_CLOSED_MESSAGE));
        }
    }
}
