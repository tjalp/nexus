package net.tjalp.nexus.feature.servers

import com.destroystokyo.paper.event.server.PaperServerListPingEvent
import io.papermc.paper.connection.PlayerLoginConnection
import io.papermc.paper.event.connection.PlayerConnectionValidateLoginEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.future.await
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.format.NamedTextColor.RED
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.NexusPlugin.scheduler
import net.tjalp.nexus.player.PlayerStatus
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import kotlin.time.Duration.Companion.seconds

/**
 * Handles player session tracking, cross-server transfer validation, and non-blocking server list pings.
 */
@Suppress("UnstableApiUsage")
class ServersListener(
    private val feature: ServersFeature
) : Listener {

    @EventHandler(priority = EventPriority.LOW)
    fun onPlayerJoin(event: PlayerJoinEvent) {
        val config = NexusPlugin.configuration.features.servers
        if (feature.networkState == NetworkState.ONLINE && config.features.globalJoinQuitMessages) {
            event.joinMessage(null)
        }

        val reg = feature.playerRegistry ?: return
        val player = event.player
        scheduler.launch(Dispatchers.Default) {
            try {
                reg.registerPlayer(
                    playerId = player.uniqueId,
                    username = player.name,
                    serverId = feature.serverInfo.id,
                    ttlSeconds = feature.heartbeatTtl
                )
            } catch (e: Exception) {
                if (e is CancellationException) {
                    ensureActive()
                }
                NexusPlugin.logger.warning("[Servers] Failed to track player join for ${player.name}: ${e.message}")
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onConnectionValidate(event: PlayerConnectionValidateLoginEvent) {
        (val features, val transfer) = NexusPlugin.configuration.features.servers
        if (feature.networkState == NetworkState.DEGRADED || !features.sessionLock) return

        val reg = feature.playerRegistry ?: return
        val conn = event.connection as? PlayerLoginConnection ?: return

        runBlocking {
            val id = conn.authenticatedProfile?.id ?: run {
                event.kickMessage(translatable("multiserver.kick.profile_verification_failed", RED))
                return@runBlocking
            }

            // Bound Redis lookup so a stalled broker never freezes player authentication indefinitely.
            (val serverId, val targetServerId, val status) = withTimeoutOrNull(2.seconds) {
                try {
                    reg.getPlayer(id)
                } catch (_: Exception) {
                    ensureActive()
                    null
                }
            } ?: return@runBlocking

            if (serverId == feature.serverInfo.id) {
                return@runBlocking
            }

            if (status != PlayerStatus.TRANSFERRING && serverId != null) {
                event.kickMessage(translatable("multiserver.kick.already_online", RED))
                return@runBlocking
            }

            if (status == PlayerStatus.TRANSFERRING) {
                if (targetServerId != null && targetServerId != feature.serverInfo.id) {
                    event.kickMessage(translatable("multiserver.kick.invalid_transfer", RED))
                    return@runBlocking
                }

                val cookieBytes = try {
                    withTimeoutOrNull(2.seconds) {
                        conn.retrieveCookie(feature.transferCookieKey).await()
                    }
                } catch (_: Exception) {
                    ensureActive()
                    null
                }

                val token = feature.tokenSigner.decode(
                    cookieBytes = cookieBytes,
                    expectedPlayerId = id.toString(),
                    expectedToServerId = feature.serverInfo.id
                )

                if (token == null) {
                    event.kickMessage(translatable("multiserver.kick.invalid_transfer", RED))
                    return@runBlocking
                }

                if (transfer.singleUseTokens) {
                    val consumed = withTimeoutOrNull(2.seconds) {
                        try {
                            reg.consumeTransferNonce(token.transferId)
                        } catch (_: Exception) {
                            ensureActive()
                            false
                        }
                    } ?: false

                    if (!consumed) {
                        event.kickMessage(translatable("multiserver.kick.invalid_transfer", RED))
                        return@runBlocking
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onPlayerQuit(event: PlayerQuitEvent) {
        val config = NexusPlugin.configuration.features.servers
        if (feature.networkState == NetworkState.ONLINE && config.features.globalJoinQuitMessages) {
            event.quitMessage(null)
        }

        val reg = feature.playerRegistry ?: return
        val playerId = event.player.uniqueId
        scheduler.launch(Dispatchers.Default) {
            try {
                val player = reg.getPlayer(playerId)
                if (player != null && player.status == PlayerStatus.TRANSFERRING) return@launch
                reg.removePlayer(playerId)
            } catch (e: Exception) {
                if (e is CancellationException) {
                    ensureActive()
                }
                NexusPlugin.logger.warning("[Servers] Failed to track player quit for ${event.player.name}: ${e.message}")
            }
        }
    }

    @EventHandler
    fun onServerListPing(event: PaperServerListPingEvent) {
        val config = NexusPlugin.configuration.features.servers
        if (feature.networkState != NetworkState.ONLINE || !config.features.syncServerListPing) return

        val players = feature.getOnlinePlayersSnapshot()
        event.numPlayers = players.size
        event.listedPlayers.clear()
        event.listedPlayers += players.map { (val id, val username) ->
            PaperServerListPingEvent.ListedPlayerInfo(username, id)
        }
    }
}
