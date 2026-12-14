package net.tjalp.nexus.feature.minigames

import java.util.*

/**
 * Represents the host of a minigame, which can either be a player or the system.
 */
sealed interface MinigameHost {

    /**
     * Represents a player host of the minigame, identified by their unique ID.
     */
    data class Player(val uniqueId: UUID) : MinigameHost

    /**
     * Represents the system as the host of the minigame.
     */
    data object System : MinigameHost
}
