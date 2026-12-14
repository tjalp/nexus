package net.tjalp.nexus.feature.minigames

import org.bukkit.entity.Entity
import org.spongepowered.configurate.reactive.Disposable

/**
 * Represents a phase within a minigame, handling loading, starting, and participant management.
 */
interface MinigamePhase : Disposable {

    /**
     * The minigame instance this phase belongs to.
     */
    val minigame: Minigame

    /**
     * Loads the phase, preparing resources before starting.
     */
    suspend fun load(previous: MinigamePhase?) {}

    /**
     * Starts the phase, activating timers, objectives, and listeners.
     */
    suspend fun start(previous: MinigamePhase?)

    /**
     * Checks if an entity can join during this phase.
     */
    suspend fun canJoin(entity: Entity): JoinResult = JoinResult.Success

    /**
     * Handles an entity joining this phase.
     */
    suspend fun onJoin(entity: Entity)

    /**
     * Handles an entity leaving this phase.
     */
    fun onLeave(entity: Entity)

    override fun dispose() {}
}
