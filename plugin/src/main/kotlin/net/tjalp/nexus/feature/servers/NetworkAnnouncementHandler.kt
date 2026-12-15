package net.tjalp.nexus.feature.servers

import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.format.NamedTextColor.*
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.translation.Argument
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.feature.chat.listener.ChatListener
import net.tjalp.nexus.player.PlayerNetworkEvent
import net.tjalp.nexus.player.PlayerRegistry
import net.tjalp.nexus.server.OfflineReason
import net.tjalp.nexus.server.ServerLifecycleEvent
import net.tjalp.nexus.server.ServerRegistry
import net.tjalp.nexus.util.miniMessage
import org.spongepowered.configurate.reactive.Disposable
import java.util.Locale

/**
 * Routes server health and player session events to either public audiences or
 * permission-gated administrators (`nexus.network.alerts`).
 */
class NetworkAnnouncementHandler(
    private val feature: ServersFeature,
    private val serverRegistry: ServerRegistry,
    private val playerRegistry: PlayerRegistry
) : Disposable {

    companion object {
        const val ALERTS_PERMISSION = "nexus.network.alerts"
    }

    private val scheduler = feature.scheduler.fork("announcements")

    fun start() {
        scheduler.launch {
            serverRegistry.serverEvents.collect(::handleServerEvent)
        }
        scheduler.launch {
            playerRegistry.playerEvents.collect(::handlePlayerEvent)
        }
    }

    fun notifyTransportDegraded() {
        val config = NexusPlugin.configuration.features.servers
        if (!config.features.adminHealthAlerts) return
        broadcastAdmins(translatable("network.alert.transport.degraded", RED))
    }

    fun notifyTransportOnline() {
        val config = NexusPlugin.configuration.features.servers
        if (!config.features.adminHealthAlerts) return
        broadcastAdmins(translatable("network.alert.transport.online", GREEN))
    }

    private fun handleServerEvent(event: ServerLifecycleEvent) {
        feature.applyServerEvent(event)

        val config = NexusPlugin.configuration.features.servers
        val features = config.features
        val messages = config.messages

        when (event) {
            is ServerLifecycleEvent.Online -> {
                val info = event.record.info
                if (info.id == feature.serverInfo.id) return

                NexusPlugin.logger.info("[Servers] Server '${info.name}' (${info.id}) came online (restarted=${event.restarted})")

                if (features.serverUpDownBroadcasts) {
                    broadcastPublic(
                        miniMessage.deserialize(
                            messages.serverUpBroadcast,
                            Placeholder.parsed("server_name", info.name),
                            Placeholder.unparsed("server_id", info.id)
                        )
                    )
                }

                if (features.adminHealthAlerts) {
                    val key = if (event.restarted) "network.alert.server.restarted" else "network.alert.server.online"
                    broadcastAdmins(
                        translatable(
                            key,
                            GREEN,
                            Argument.string("server_name", info.name),
                            Argument.string("server_id", info.id)
                        )
                    )
                }
            }

            is ServerLifecycleEvent.Degraded -> {
                val info = event.record.info
                val metrics = event.record.metrics
                NexusPlugin.logger.warning("[Servers] Server '${info.name}' (${info.id}) is unhealthy: ${event.reason}")

                if (features.adminHealthAlerts) {
                    broadcastAdmins(
                        translatable(
                            "network.alert.server.degraded",
                            GOLD,
                            Argument.string("server_name", info.name),
                            Argument.string("server_id", info.id),
                            Argument.string("reason", event.reason),
                            Argument.string("tps", String.format(Locale.ROOT, "%.1f", metrics.tps1m)),
                            Argument.string("mspt", String.format(Locale.ROOT, "%.1f", metrics.mspt))
                        )
                    )
                }
            }

            is ServerLifecycleEvent.Recovered -> {
                val info = event.record.info
                val metrics = event.record.metrics
                NexusPlugin.logger.info("[Servers] Server '${info.name}' (${info.id}) recovered (healthy)")

                if (features.adminHealthAlerts) {
                    broadcastAdmins(
                        translatable(
                            "network.alert.server.recovered",
                            GREEN,
                            Argument.string("server_name", info.name),
                            Argument.string("server_id", info.id),
                            Argument.string("tps", String.format(Locale.ROOT, "%.1f", metrics.tps1m)),
                            Argument.string("mspt", String.format(Locale.ROOT, "%.1f", metrics.mspt))
                        )
                    )
                }
            }

            is ServerLifecycleEvent.Offline -> {
                val info = event.record.info
                if (info.id == feature.serverInfo.id) return

                NexusPlugin.logger.info("[Servers] Server '${info.name}' (${info.id}) went offline (${event.reason}, cleaned=${event.cleanedUpPlayers})")

                if (features.serverUpDownBroadcasts) {
                    broadcastPublic(
                        miniMessage.deserialize(
                            messages.serverDownBroadcast,
                            Placeholder.parsed("server_name", info.name),
                            Placeholder.unparsed("server_id", info.id)
                        )
                    )
                }

                if (features.adminHealthAlerts) {
                    val alert = when (event.reason) {
                        OfflineReason.TIMEOUT -> translatable(
                            "network.alert.server.offline.timeout",
                            RED,
                            Argument.string("server_name", info.name),
                            Argument.string("server_id", info.id),
                            Argument.numeric("players", event.cleanedUpPlayers)
                        )

                        OfflineReason.GRACEFUL, OfflineReason.UNKNOWN -> translatable(
                            "network.alert.server.offline.graceful",
                            YELLOW,
                            Argument.string("server_name", info.name),
                            Argument.string("server_id", info.id)
                        )
                    }
                    broadcastAdmins(alert)
                }
            }

            is ServerLifecycleEvent.Forgotten -> {
                NexusPlugin.logger.info("[Servers] Server '${event.serverId}' was removed from known servers registry")
            }
        }
    }

    private fun handlePlayerEvent(event: PlayerNetworkEvent) {
        feature.applyPlayerEvent(event)

        val config = NexusPlugin.configuration.features.servers
        val features = config.features

        when (event) {
            is PlayerNetworkEvent.Joined -> {
                if (!features.globalJoinQuitMessages) return
                broadcastPublic(
                    ChatListener.eventMessage(
                        NexusPlugin.configuration.features.chat.joinMessage,
                        translatable("multiplayer.player.joined", text(event.player.username)),
                        text(event.player.username)
                    )
                )
            }

            is PlayerNetworkEvent.Left -> {
                if (!features.globalJoinQuitMessages) return
                broadcastPublic(
                    ChatListener.eventMessage(
                        NexusPlugin.configuration.features.chat.quitMessage,
                        translatable("multiplayer.player.left", text(event.username)),
                        text(event.username)
                    )
                )
            }

            is PlayerNetworkEvent.Transferred -> {
                if (!features.globalTransferMessages) return
                val fromName = event.fromServerId?.let { feature.resolveServerDisplayName(it) } ?: "unknown"
                val toName = feature.resolveServerDisplayName(event.toServerId)
                broadcastPublic(
                    miniMessage.deserialize(
                        config.messages.playerTransferredBroadcast,
                        Placeholder.unparsed("player_name", event.username),
                        Placeholder.parsed("from_server_name", fromName),
                        Placeholder.parsed("to_server_name", toName),
                        Placeholder.unparsed("to_server_id", event.toServerId)
                    )
                )
            }
        }
    }

    private fun broadcastPublic(component: Component) {
        NexusPlugin.server.sendMessage(component)
    }

    private fun broadcastAdmins(component: Component) {
        val server = NexusPlugin.server
        server.consoleSender.sendMessage(component)
        for (player in server.onlinePlayers) {
            if (player.hasPermission(ALERTS_PERMISSION)) {
                player.sendMessage(component)
            }
        }
    }

    override fun dispose() {
        scheduler.dispose()
    }
}
