package net.tjalp.nexus.server

import kotlinx.coroutines.flow.Flow

/**
 * Registry for tracking servers, their runtime health, and known offline entries across the network.
 */
interface ServerRegistry {

    /**
     * Get the persisted record for a server by its ID, including offline servers.
     */
    suspend fun getServer(serverId: String): ServerRecord?

    /**
     * Get all known servers (healthy, unhealthy, and offline).
     */
    suspend fun getKnownServers(): Collection<ServerRecord>

    /**
     * Get all currently online servers (healthy or unhealthy).
     */
    suspend fun getOnlineServers(): Collection<ServerRecord>

    /**
     * Get all currently healthy servers.
     */
    suspend fun getHealthyServers(): Collection<ServerRecord>

    /**
     * Get all online servers matching [type].
     */
    suspend fun getServersByType(type: ServerType): Collection<ServerRecord>

    /**
     * Register this server as online with its initial record and liveness TTL.
     */
    suspend fun registerOnline(record: ServerRecord, ttlSeconds: Long)

    /**
     * Publish a heartbeat update for this server and refresh its liveness TTL.
     */
    suspend fun updateHeartbeat(record: ServerRecord, ttlSeconds: Long)

    /**
     * Mark this server offline cleanly during graceful shutdown or feature disable.
     */
    suspend fun unregisterGracefully(serverId: String, instanceId: String, cleanedUpPlayers: Int = 0)

    /**
     * Detect servers whose liveness key has expired and atomically transition them to [ServerHealthStatus.OFFLINE].
     *
     * @param cleanupPlayers Callback invoked for a timed-out server to clean up orphaned players, returning the count removed.
     * @return The offline events produced by this reconciliation pass.
     */
    suspend fun reconcileTimedOutServers(cleanupPlayers: suspend (String) -> Int): List<ServerLifecycleEvent.Offline>

    /**
     * Permanently remove a server record from the known-servers registry.
     */
    suspend fun forgetServer(serverId: String): Boolean

    /**
     * Stream of server lifecycle events across the network.
     */
    val serverEvents: Flow<ServerLifecycleEvent>
}
