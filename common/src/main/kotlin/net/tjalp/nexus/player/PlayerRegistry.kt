package net.tjalp.nexus.player

import kotlinx.coroutines.flow.Flow
import java.util.*

/**
 * Registry for tracking player sessions and transfer nonces across the network.
 */
interface PlayerRegistry {

    suspend fun getPlayer(playerId: UUID): PlayerInfo?

    suspend fun getOnlinePlayers(): Collection<PlayerInfo>

    suspend fun getPlayersByServer(serverId: String): Collection<PlayerInfo>

    suspend fun getPlayerCount(): Int

    suspend fun getPlayerCountOnServer(serverId: String): Long

    suspend fun registerPlayer(playerId: UUID, username: String, serverId: String, ttlSeconds: Long = 60)

    suspend fun markTransferring(
        playerId: UUID,
        targetServerId: String,
        transferId: String,
        tokenTtlSeconds: Long = 15,
        playerTtlSeconds: Long = 30
    )

    /**
     * Atomically consumes a one-time transfer nonce. Returns `true` if valid and unused, `false` otherwise.
     */
    suspend fun consumeTransferNonce(transferId: String): Boolean

    suspend fun removePlayer(playerId: UUID)

    /**
     * Removes all players still attributed to [serverId] and emits offline events with preserved usernames.
     *
     * @return Number of player records cleaned up.
     */
    suspend fun cleanupServerPlayers(serverId: String, crashed: Boolean = true): Int

    /**
     * Refreshes TTLs only for players physically online on [serverId].
     */
    suspend fun refreshServerPlayersTtl(serverId: String, ttlSeconds: Long, onlinePlayerIds: Set<UUID>)

    val playerEvents: Flow<PlayerNetworkEvent>
}
