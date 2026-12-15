package net.tjalp.nexus.redis

import net.tjalp.nexus.chat.ChatMessageSignal
import net.tjalp.nexus.player.PlayerNetworkEvent
import net.tjalp.nexus.serializer.UUIDAsStringSerializer
import net.tjalp.nexus.server.ServerLifecycleEvent
import java.util.*

/**
 * Predefined signal keys for Redis pub/sub communication.
 */
object Signals {

    /**
     * Profile update signal key, used by both the plugin and backend.
     */
    val PROFILE_UPDATE = SignalKey(
        namespace = SignalNamespace("profile:update"),
        type = UUID::class,
        serializer = UUIDAsStringSerializer
    )

    /**
     * Network server lifecycle events (online, degraded, recovered, offline, forgotten).
     */
    val NETWORK_SERVER_EVENT = SignalKey(
        namespace = SignalNamespace("network:server:event"),
        type = ServerLifecycleEvent::class,
        serializer = ServerLifecycleEvent.serializer()
    )

    /**
     * Network player session events (joined, left, transferred).
     */
    val NETWORK_PLAYER_EVENT = SignalKey(
        namespace = SignalNamespace("network:player:event"),
        type = PlayerNetworkEvent::class,
        serializer = PlayerNetworkEvent.serializer()
    )

    /**
     * Global cross-server chat messages.
     */
    val NETWORK_CHAT = SignalKey(
        namespace = SignalNamespace("network:chat"),
        type = ChatMessageSignal::class,
        serializer = ChatMessageSignal.serializer()
    )
}
