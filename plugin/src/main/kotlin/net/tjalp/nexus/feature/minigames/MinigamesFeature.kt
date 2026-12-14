package net.tjalp.nexus.feature.minigames

import net.tjalp.nexus.Feature
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.feature.FeatureKeys.MINIGAMES
import net.tjalp.nexus.feature.minigames.frostball_frenzy.FrostballFrenzyGame
import net.tjalp.nexus.feature.minigames.guard.SurvivalIsolationGuard
import net.tjalp.nexus.feature.minigames.state.PlayerStateController
import net.tjalp.nexus.util.register
import net.tjalp.nexus.util.unregister
import org.bukkit.entity.Entity
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import java.util.concurrent.CopyOnWriteArrayList

class MinigamesFeature : Feature(MINIGAMES), Listener {

    private val _activeGames = CopyOnWriteArrayList<Minigame>()

    /**
     * A list of currently active minigames.
     */
    val activeGames: List<Minigame>
        get() = _activeGames.toList()

    val stateController = PlayerStateController(NexusPlugin.dataPath)
    private val survivalGuard = SurvivalIsolationGuard(this)

    override fun onEnable() {
        register()
        survivalGuard.register()
    }

    /**
     * Creates a new minigame instance based on the provided [MinigameType].
     */
    fun createGame(type: MinigameType, host: MinigameHost = MinigameHost.System): Minigame {
        val game = when (type) {
            MinigameType.FROSTBALL_FRENZY -> FrostballFrenzyGame(this, host = host)
        }

        _activeGames.add(game)
        return game
    }

    /**
     * Ends the specified [game], removing it from the list of running games and disposing of its resources.
     */
    fun endGame(game: Minigame) {
        _activeGames.remove(game)
        game.dispose()
    }

    /**
     * Retrieves an active minigame by its ID.
     */
    fun getGame(id: String): Minigame? {
        return _activeGames.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }

    /**
     * Retrieves the active minigame that the given [entity] is participating in, if any.
     */
    fun getGameFor(entity: Entity): Minigame? {
        return _activeGames.firstOrNull { it.isParticipant(entity) }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onPlayerJoin(event: PlayerJoinEvent) {
        // Crash Recovery: automatically restore any un-restored state from a previous crash/reboot
        stateController.restorePendingBackup(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onPlayerQuit(event: PlayerQuitEvent) {
        val game = getGameFor(event.player)
        game?.leave(event.player, LeaveReason.DISCONNECT)
    }

    override fun onDisposed() {
        _activeGames.toList().forEach { endGame(it) }
        stateController.restoreAllActive()
        unregister()
        HandlerList.unregisterAll(survivalGuard)
    }
}
