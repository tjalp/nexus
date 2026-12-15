package net.tjalp.nexus.player

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.ScanArgs
import io.lettuce.core.ScanCursor
import io.lettuce.core.SetArgs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import net.tjalp.nexus.redis.RedisController
import net.tjalp.nexus.redis.Signals
import java.util.*

/**
 * Redis-backed implementation of [PlayerRegistry].
 */
@OptIn(ExperimentalLettuceCoroutinesApi::class)
class RedisPlayerRegistry(
    private val redis: RedisController,
    scope: CoroutineScope
) : PlayerRegistry {

    private val json = Json { ignoreUnknownKeys = true }
    private val _playerEvents = MutableSharedFlow<PlayerNetworkEvent>(extraBufferCapacity = 128)

    override val playerEvents: Flow<PlayerNetworkEvent> = _playerEvents.asSharedFlow()

    companion object {
        private const val PLAYER_INFO_PREFIX = "nexus:network:player:"
        private const val SERVER_PLAYERS_PREFIX = "nexus:network:server:players:"
        private const val TRANSFER_NONCE_PREFIX = "nexus:network:transfer:"
    }

    init {
        scope.launch {
            redis.subscribe(Signals.NETWORK_PLAYER_EVENT).collect { event ->
                _playerEvents.emit(event)
            }
        }
    }

    override suspend fun getPlayer(playerId: UUID): PlayerInfo? {
        val raw = redis.query.get(PLAYER_INFO_PREFIX + playerId) ?: return null
        return decodePlayer(raw)
    }

    override suspend fun getOnlinePlayers(): Collection<PlayerInfo> {
        val players = mutableListOf<PlayerInfo>()
        val scanArgs = ScanArgs.Builder.matches("$PLAYER_INFO_PREFIX*").limit(100)
        var cursor = redis.query.scan(scanArgs)

        while (cursor != null) {
            for (key in cursor.keys) {
                val raw = redis.query.get(key) ?: continue
                decodePlayer(raw)?.let { players += it }
            }
            if (cursor.isFinished) break
            cursor = redis.query.scan(ScanCursor.of(cursor.cursor), scanArgs)
        }

        return players
    }

    override suspend fun getPlayersByServer(serverId: String): Collection<PlayerInfo> {
        val players = mutableListOf<PlayerInfo>()

        redis.query.smembers(SERVER_PLAYERS_PREFIX + serverId).collect { playerIdStr ->
            val uuid = safeUuid(playerIdStr)
            if (uuid == null) {
                redis.query.srem(SERVER_PLAYERS_PREFIX + serverId, playerIdStr)
                return@collect
            }

            val info = getPlayer(uuid)
            if (info != null && info.serverId == serverId) {
                players += info
            } else {
                redis.query.srem(SERVER_PLAYERS_PREFIX + serverId, playerIdStr)
            }
        }

        return players
    }

    override suspend fun getPlayerCount(): Int {
        var count = 0
        val scanArgs = ScanArgs.Builder.matches("$PLAYER_INFO_PREFIX*").limit(100)
        var cursor = redis.query.scan(scanArgs)

        while (cursor != null) {
            count += cursor.keys.size
            if (cursor.isFinished) break
            cursor = redis.query.scan(ScanCursor.of(cursor.cursor), scanArgs)
        }

        return count
    }

    override suspend fun getPlayerCountOnServer(serverId: String): Long =
        redis.query.scard(SERVER_PLAYERS_PREFIX + serverId) ?: 0L

    override suspend fun registerPlayer(playerId: UUID, username: String, serverId: String, ttlSeconds: Long) {
        val playerIdStr = playerId.toString()
        val now = System.currentTimeMillis()
        val current = getPlayer(playerId)

        val newInfo = PlayerInfo(
            id = playerId,
            username = username,
            serverId = serverId,
            targetServerId = null,
            status = PlayerStatus.ONLINE,
            connectedAtMillis = current?.connectedAtMillis ?: now,
            lastSeenMillis = now
        )

        redis.query.set(
            PLAYER_INFO_PREFIX + playerIdStr,
            json.encodeToString(PlayerInfo.serializer(), newInfo),
            SetArgs.Builder.ex(ttlSeconds)
        )

        if (current?.serverId != null && current.serverId != serverId) {
            redis.query.srem(SERVER_PLAYERS_PREFIX + current.serverId, playerIdStr)
        }
        redis.query.sadd(SERVER_PLAYERS_PREFIX + serverId, playerIdStr)
        redis.query.expire(SERVER_PLAYERS_PREFIX + serverId, ttlSeconds)

        if (current == null) {
            redis.publish(Signals.NETWORK_PLAYER_EVENT, PlayerNetworkEvent.Joined(newInfo))
        } else if (current.serverId != null && current.serverId != serverId) {
            redis.publish(
                Signals.NETWORK_PLAYER_EVENT,
                PlayerNetworkEvent.Transferred(
                    playerId = playerIdStr,
                    username = username,
                    fromServerId = current.serverId,
                    toServerId = serverId
                )
            )
        }
    }

    override suspend fun markTransferring(
        playerId: UUID,
        targetServerId: String,
        transferId: String,
        tokenTtlSeconds: Long,
        playerTtlSeconds: Long
    ) {
        val playerIdStr = playerId.toString()
        val current = getPlayer(playerId) ?: return

        val transferring = current.copy(
            status = PlayerStatus.TRANSFERRING,
            targetServerId = targetServerId,
            lastSeenMillis = System.currentTimeMillis()
        )

        redis.query.set(
            PLAYER_INFO_PREFIX + playerIdStr,
            json.encodeToString(PlayerInfo.serializer(), transferring),
            SetArgs.Builder.ex(playerTtlSeconds)
        )

        redis.query.set(
            TRANSFER_NONCE_PREFIX + transferId,
            playerIdStr,
            SetArgs.Builder.ex(tokenTtlSeconds)
        )
    }

    override suspend fun consumeTransferNonce(transferId: String): Boolean {
        return (redis.query.del(TRANSFER_NONCE_PREFIX + transferId) ?: 0L) > 0L
    }

    override suspend fun removePlayer(playerId: UUID) {
        val playerIdStr = playerId.toString()
        val current = getPlayer(playerId) ?: return

        if (current.serverId != null) {
            redis.query.srem(SERVER_PLAYERS_PREFIX + current.serverId, playerIdStr)
        }

        val deleted = (redis.query.del(PLAYER_INFO_PREFIX + playerIdStr) ?: 0L) > 0L
        if (deleted) {
            redis.publish(
                Signals.NETWORK_PLAYER_EVENT,
                PlayerNetworkEvent.Left(
                    playerId = playerIdStr,
                    username = current.username,
                    lastServerId = current.serverId,
                    crashed = false
                )
            )
        }
    }

    override suspend fun cleanupServerPlayers(serverId: String, crashed: Boolean): Int {
        val playerIds = mutableListOf<String>()
        redis.query.smembers(SERVER_PLAYERS_PREFIX + serverId).collect { playerIdStr ->
            playerIds += playerIdStr
        }

        var cleaned = 0
        for (playerIdStr in playerIds) {
            try {
                val uuid = safeUuid(playerIdStr) ?: continue
                val info = getPlayer(uuid) ?: continue
                // Guard against race where player already transferred to another server
                if (info.serverId != serverId) continue

                val deleted = (redis.query.del(PLAYER_INFO_PREFIX + playerIdStr) ?: 0L) > 0L
                if (deleted) {
                    cleaned++
                    redis.publish(
                        Signals.NETWORK_PLAYER_EVENT,
                        PlayerNetworkEvent.Left(
                            playerId = playerIdStr,
                            username = info.username,
                            lastServerId = serverId,
                            crashed = crashed
                        )
                    )
                }
            } catch (_: Exception) {
                // Best-effort cleanup per player
            }
        }

        redis.query.del(SERVER_PLAYERS_PREFIX + serverId)
        return cleaned
    }

    override suspend fun refreshServerPlayersTtl(serverId: String, ttlSeconds: Long, onlinePlayerIds: Set<UUID>) {
        redis.query.expire(SERVER_PLAYERS_PREFIX + serverId, ttlSeconds)

        redis.query.smembers(SERVER_PLAYERS_PREFIX + serverId).collect { playerIdStr ->
            try {
                val uuid = safeUuid(playerIdStr)
                if (uuid == null) {
                    redis.query.srem(SERVER_PLAYERS_PREFIX + serverId, playerIdStr)
                    return@collect
                }

                val key = PLAYER_INFO_PREFIX + playerIdStr
                if (uuid !in onlinePlayerIds) {
                    val exists = (redis.query.exists(key) ?: 0L) > 0L
                    if (!exists) {
                        redis.query.srem(SERVER_PLAYERS_PREFIX + serverId, playerIdStr)
                    }
                    return@collect
                }

                val info = getPlayer(uuid)
                if (info == null || info.serverId != serverId) {
                    redis.query.srem(SERVER_PLAYERS_PREFIX + serverId, playerIdStr)
                    return@collect
                }

                if (info.status == PlayerStatus.ONLINE) {
                    redis.query.expire(key, ttlSeconds)
                }
            } catch (_: Exception) {
                // Ignore individual refresh errors
            }
        }
    }

    private fun decodePlayer(raw: String): PlayerInfo? = try {
        json.decodeFromString(PlayerInfo.serializer(), raw)
    } catch (_: Exception) {
        null
    }

    private fun safeUuid(str: String): UUID? = try {
        UUID.fromString(str)
    } catch (_: Exception) {
        null
    }
}
