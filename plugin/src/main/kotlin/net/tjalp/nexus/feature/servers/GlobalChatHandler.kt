package net.tjalp.nexus.feature.servers

import io.papermc.paper.event.player.AsyncChatEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.chat.ChatMessageSignal
import net.tjalp.nexus.feature.chat.NexusChatRenderer
import net.tjalp.nexus.redis.RedisController
import net.tjalp.nexus.redis.Signals
import net.tjalp.nexus.util.register
import net.tjalp.nexus.util.unregister
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.spongepowered.configurate.reactive.Disposable

/**
 * Handles cross-server chat publishing and rendering when `features.servers.features.globalChat` is enabled.
 */
class GlobalChatHandler(
    private val feature: ServersFeature,
    private val redis: RedisController
) : Disposable, Listener {

    private val scheduler = feature.scheduler.fork("global_chat")

    init {
        register()
        scheduler.launch {
            redis.subscribe(Signals.NETWORK_CHAT).collect(::receiveMessage)
        }
    }

    private fun receiveMessage(signal: ChatMessageSignal) {
        if (!NexusPlugin.configuration.features.servers.features.globalChat) return
        if (signal.origin.id == feature.serverInfo.id) return

        val messageComponent = try {
            GsonComponentSerializer.gson().deserialize(signal.message)
        } catch (e: Exception) {
            NexusPlugin.logger.warning("[Servers] Error deserializing global chat message: ${e.message}")
            text(signal.message)
        }

        NexusPlugin.server.forEachAudience { audience ->
            val rendered = NexusChatRenderer.render(
                NexusPlugin.configuration.features.chat.format,
                text(signal.playerName)
                    .clickEvent(ClickEvent.suggestCommand("/tell ${signal.playerName} ")),
                messageComponent,
                audience,
                serverInfo = signal.origin
            )
            audience.sendMessage(rendered)
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    fun on(event: AsyncChatEvent) {
        if (!NexusPlugin.configuration.features.servers.features.globalChat) return
        if (feature.networkState != NetworkState.ONLINE) return

        val serialized = GsonComponentSerializer.gson().serialize(event.message())
        val signal = ChatMessageSignal(
            origin = feature.serverInfo,
            playerId = event.player.uniqueId,
            playerName = event.player.name,
            message = serialized
        )

        scheduler.launch(Dispatchers.Default) {
            try {
                redis.publish(Signals.NETWORK_CHAT, signal)
            } catch (e: Exception) {
                NexusPlugin.logger.warning("[Servers] Failed to publish global chat message: ${e.message}")
            }
        }
    }

    override fun dispose() {
        unregister()
        scheduler.dispose()
    }
}
