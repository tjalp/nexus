package net.tjalp.nexus.server

import kotlinx.serialization.Serializable

/**
 * Represents the type of Minecraft server.
 */
@Serializable
enum class ServerType {
    CREATIVE,
    SURVIVAL,
    MINIGAMES,
    LOBBY,
    OTHER
}

/**
 * Operational health status of a server in the network.
 */
@Serializable
enum class ServerHealthStatus {
    /** Server is sending timely heartbeats with healthy TPS/MSPT. */
    HEALTHY,

    /** Server is sending heartbeats, but performance metrics are degraded. */
    UNHEALTHY,

    /** Server shut down gracefully or stopped sending heartbeats. */
    OFFLINE
}

/**
 * Reason why a server transitioned to [ServerHealthStatus.OFFLINE].
 */
@Serializable
enum class OfflineReason {
    GRACEFUL,
    TIMEOUT,
    UNKNOWN
}

/**
 * Identifying metadata for a Minecraft server.
 */
@Serializable
data class ServerInfo(
    val id: String,
    val name: String,
    val type: ServerType,
    val host: String,
    val port: Int,
    val maxPlayers: Int = -1
)

/**
 * Runtime performance and population metrics reported by a server.
 */
@Serializable
data class ServerMetrics(
    val playerCount: Int = 0,
    val maxPlayers: Int = -1,
    val tps1m: Double = 20.0,
    val mspt: Double = 0.0,
    val startedAtMillis: Long = 0L,
    val lastHeartbeatMillis: Long = 0L
)

/**
 * Authoritative persisted snapshot of a known server in the network.
 */
@Serializable
data class ServerRecord(
    val info: ServerInfo,
    val instanceId: String,
    val status: ServerHealthStatus,
    val metrics: ServerMetrics,
    val healthReason: String? = null,
    val offlineReason: OfflineReason? = null,
    val statusChangedAtMillis: Long
)

/**
 * Lifecycle events published across the network when server health or registration changes.
 */
@Serializable
sealed interface ServerLifecycleEvent {

    @Serializable
    data class Online(
        val record: ServerRecord,
        val restarted: Boolean = false
    ) : ServerLifecycleEvent

    @Serializable
    data class Degraded(
        val record: ServerRecord,
        val reason: String
    ) : ServerLifecycleEvent

    @Serializable
    data class Recovered(
        val record: ServerRecord
    ) : ServerLifecycleEvent

    @Serializable
    data class Offline(
        val record: ServerRecord,
        val reason: OfflineReason,
        val cleanedUpPlayers: Int = 0
    ) : ServerLifecycleEvent

    @Serializable
    data class Forgotten(
        val serverId: String
    ) : ServerLifecycleEvent
}
