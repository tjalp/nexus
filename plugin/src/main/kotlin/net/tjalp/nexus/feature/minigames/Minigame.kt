package net.tjalp.nexus.feature.minigames

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.audience.ForwardingAudience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.Component.textOfChildren
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY
import net.kyori.adventure.text.format.NamedTextColor.RED
import net.kyori.adventure.text.format.TextDecoration.BOLD
import net.kyori.adventure.text.minimessage.translation.Argument
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.util.asEntity
import net.tjalp.nexus.util.asPlayer
import net.tjalp.nexus.util.register
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.spongepowered.configurate.reactive.Disposable
import java.util.*
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Base class for all minigame instances.
 *
 * Supports both [Player] and non-player [Entity] participants (e.g. AI mobs, training dummies),
 * allowing players to play solo against entity opponents when nobody else is online.
 */
abstract class Minigame(
    val feature: MinigamesFeature,
    val id: String = List(6) {
        ('a'..'z') + ('A'..'Z') + ('0'..'9')
    }.flatten().shuffled().take(6).joinToString(""),
    val type: MinigameType,
    val host: MinigameHost = MinigameHost.System
) : Disposable, ForwardingAudience {

    val scheduler = feature.scheduler.fork("minigame/$id")
    val scoreboard = NexusPlugin.server.scoreboardManager.newScoreboard

    var currentPhase: MinigamePhase? = null; private set

    abstract val nextPhase: MinigamePhase
    abstract val settings: MinigameSettings

    private val _participants = CopyOnWriteArraySet<UUID>()

    /**
     * All entities currently participating in the minigame.
     */
    val participants: Set<Entity> get() = _participants.mapNotNull { it.asEntity() }.toSet()

    /**
     * All player participants in the minigame.
     */
    val playerParticipants: Set<Player> get() = _participants.mapNotNull { it.asPlayer() }.toSet()

    /**
     * All non-player entity participants in the minigame.
     */
    val entityParticipants: Set<Entity> get() = participants.filter { it !is Player }.toSet()

    /**
     * Tracks entities spawned specifically by this minigame instance (e.g. AI bots).
     * These will be cleanly despawned upon game termination.
     */
    val spawnedEntities = CopyOnWriteArraySet<UUID>()

    private val listeners = CopyOnWriteArraySet<Listener>()

    fun registerListener(listener: Listener) {
        listeners.add(listener)
        listener.register()
    }

    fun isParticipant(entity: Entity): Boolean = _participants.contains(entity.uniqueId)

    fun isParticipant(uuid: UUID): Boolean = _participants.contains(uuid)

    suspend fun enterPhase(phase: MinigamePhase) {
        require(phase != currentPhase) { "Cannot load the same phase twice: ${phase::class.simpleName}" }
        val previousPhase = currentPhase

        try {
            phase.load(previousPhase)
            participants.forEach { previousPhase?.onLeave(it) }
            previousPhase?.dispose()
            currentPhase = phase
            phase.start(previousPhase)

            runJoinsConcurrently(phase, participants)
        } catch (e: Exception) {
            NexusPlugin.logger.severe("Failed to load phase ${phase::class.simpleName} for minigame $id: ${e.message}")
            throw RuntimeException("Failed to load phase ${phase::class.simpleName} for minigame $id of type ${type.name}", e)
        }
    }

    suspend fun enterNextPhase() {
        enterPhase(nextPhase)
    }

    fun end() = feature.endGame(this)

    open suspend fun join(entity: Entity): JoinResult {
        if (entity.currentMinigame != null) {
            return JoinResult.Failure(JoinFailureReason.ALREADY_IN_GAME, "Entity is already in a minigame")
        }

        val phase = currentPhase
        val result = phase?.canJoin(entity) ?: JoinResult.Success
        if (result !is JoinResult.Success) return result

        if (entity is Player) {
            val saved = feature.stateController.saveAndPrepare(entity, id)
            if (!saved) {
                return JoinResult.Failure(JoinFailureReason.SAVE_FAILED, "Failed to create secure state backup")
            }
            entity.scoreboard = scoreboard
        }

        _participants.add(entity.uniqueId)
        phase?.onJoin(entity)
        return JoinResult.Success
    }

    private suspend fun runJoinsConcurrently(phase: MinigamePhase, entities: Set<Entity>) = coroutineScope {
        entities.map { entity ->
            async {
                val result = phase.canJoin(entity)
                if (result is JoinResult.Failure) {
                    leave(entity, LeaveReason.KICKED)
                    entity.sendMessage(
                        translatable(
                            "game.join.kicked",
                            RED,
                            Argument.string("reason", result.message ?: "Unknown reason (${result.reason})")
                        )
                    )
                    return@async result
                }
                phase.onJoin(entity)
                return@async result
            }
        }.awaitAll()
    }

    open fun leave(entity: Entity, reason: LeaveReason = LeaveReason.VOLUNTARY) {
        if (!_participants.contains(entity.uniqueId)) return

        _participants.remove(entity.uniqueId)
        currentPhase?.onLeave(entity)

        if (entity is Player) {
            entity.scoreboard = NexusPlugin.server.scoreboardManager.mainScoreboard
            feature.stateController.restorePlayerState(entity)
        }

        if (spawnedEntities.remove(entity.uniqueId)) {
            entity.remove()
        }
    }

    /**
     * Spawns an entity specifically for this minigame and adds it as an active participant.
     */
    fun <T : Entity> spawnEntityParticipant(location: Location, entityClass: Class<T>, consumer: (T) -> Unit = {}): T {
        val entity = location.world.spawn(location, entityClass) {
            consumer(it)
        }
        spawnedEntities.add(entity.uniqueId)
        _participants.add(entity.uniqueId)
        scheduler.launch {
            currentPhase?.onJoin(entity)
        }
        return entity
    }

    override fun dispose() {
        participants.forEach { leave(it, LeaveReason.GAME_ENDED) }
        spawnedEntities.forEach { uuid ->
            uuid.asEntity()?.remove()
        }
        spawnedEntities.clear()
        currentPhase?.dispose()
        listeners.forEach { HandlerList.unregisterAll(it) }
        listeners.clear()
        scheduler.dispose()
    }

    override fun audiences(): Iterable<Audience> = playerParticipants
}

val Entity.currentMinigame: Minigame?
    get() = NexusPlugin.minigames?.activeGames?.firstOrNull { it.isParticipant(this) }

val Minigame.prefix: Component
    get() = textOfChildren(
        type.friendlyName.decoration(BOLD, true),
        text(" → ", DARK_GRAY)
    )

fun Minigame.prefix(locale: Locale): Component {
    val formattedName = type.formattedName.invoke(locale)
    return textOfChildren(
        formattedName.decoration(BOLD, true),
        text(" → ", DARK_GRAY)
    )
}
