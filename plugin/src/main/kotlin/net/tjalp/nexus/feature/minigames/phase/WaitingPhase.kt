package net.tjalp.nexus.feature.minigames.phase

import net.tjalp.nexus.feature.minigames.Minigame
import net.tjalp.nexus.feature.minigames.MinigamePhase
import org.bukkit.entity.Entity

/**
 * A generic waiting phase for minigames.
 */
open class WaitingPhase(override val minigame: Minigame) : MinigamePhase {

    override suspend fun load(previous: MinigamePhase?) {}

    override suspend fun start(previous: MinigamePhase?) {}

    override suspend fun onJoin(entity: Entity) {}

    override fun onLeave(entity: Entity) {}

    override fun dispose() {}
}
