package net.tjalp.nexus.server

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.SetArgs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import net.tjalp.nexus.redis.RedisController
import net.tjalp.nexus.redis.Signals

/**
 * Redis-backed implementation of [ServerRegistry].
 *
 * Uses two complementary structures:
 * - `nexus:network:servers` (Hash): persistent known-server records so offline servers retain metadata and stay visible in admin overviews.
 * - `nexus:network:server:alive:{id}` (String with TTL): ephemeral heartbeat lease used for crash detection without Redis keyspace notifications.
 */
@OptIn(ExperimentalLettuceCoroutinesApi::class)
class RedisServerRegistry(
    private val redis: RedisController,
    scope: CoroutineScope
) : ServerRegistry {

    private val json = Json { ignoreUnknownKeys = true }
    private val _serverEvents = MutableSharedFlow<ServerLifecycleEvent>(extraBufferCapacity = 64)

    override val serverEvents: Flow<ServerLifecycleEvent> = _serverEvents.asSharedFlow()

    companion object {
        private const val SERVERS_HASH_KEY = "nexus:network:servers"
        private const val ALIVE_KEY_PREFIX = "nexus:network:server:alive:"
        private const val OFFLINE_LOCK_PREFIX = "nexus:network:lock:offline:"
    }

    init {
        scope.launch {
            redis.subscribe(Signals.NETWORK_SERVER_EVENT).collect { event ->
                _serverEvents.emit(event)
            }
        }
    }

    override suspend fun getServer(serverId: String): ServerRecord? {
        val raw = redis.query.hget(SERVERS_HASH_KEY, serverId) ?: return null
        return decodeRecord(raw)
    }

    override suspend fun getKnownServers(): Collection<ServerRecord> {
        val records = mutableListOf<ServerRecord>()
        redis.query.hgetall(SERVERS_HASH_KEY).collect { entry ->
            if (entry.hasValue()) {
                decodeRecord(entry.value)?.let { records += it }
            }
        }
        return records
    }

    override suspend fun getOnlineServers(): Collection<ServerRecord> =
        getKnownServers().filter { it.status != ServerHealthStatus.OFFLINE }

    override suspend fun getHealthyServers(): Collection<ServerRecord> =
        getKnownServers().filter { it.status == ServerHealthStatus.HEALTHY }

    override suspend fun getServersByType(type: ServerType): Collection<ServerRecord> =
        getOnlineServers().filter { it.info.type == type }

    override suspend fun registerOnline(record: ServerRecord, ttlSeconds: Long) {
        val previous = getServer(record.info.id)
        val restarted = previous != null &&
            previous.status != ServerHealthStatus.OFFLINE &&
            previous.instanceId != record.instanceId

        val encoded = json.encodeToString(ServerRecord.serializer(), record)
        redis.query.hset(SERVERS_HASH_KEY, record.info.id, encoded)
        redis.query.set(ALIVE_KEY_PREFIX + record.info.id, record.instanceId, SetArgs.Builder.ex(ttlSeconds))

        redis.publish(
            Signals.NETWORK_SERVER_EVENT,
            ServerLifecycleEvent.Online(record = record, restarted = restarted)
        )
    }

    override suspend fun updateHeartbeat(record: ServerRecord, ttlSeconds: Long) {
        val previous = getServer(record.info.id)
        val encoded = json.encodeToString(ServerRecord.serializer(), record)

        redis.query.hset(SERVERS_HASH_KEY, record.info.id, encoded)
        redis.query.set(ALIVE_KEY_PREFIX + record.info.id, record.instanceId, SetArgs.Builder.ex(ttlSeconds))

        if (previous != null && previous.instanceId == record.instanceId && previous.status != record.status) {
            when (record.status) {
                ServerHealthStatus.UNHEALTHY -> redis.publish(
                    Signals.NETWORK_SERVER_EVENT,
                    ServerLifecycleEvent.Degraded(record, record.healthReason ?: "Degraded performance")
                )

                ServerHealthStatus.HEALTHY -> if (previous.status == ServerHealthStatus.UNHEALTHY) {
                    redis.publish(
                        Signals.NETWORK_SERVER_EVENT,
                        ServerLifecycleEvent.Recovered(record)
                    )
                }

                ServerHealthStatus.OFFLINE -> Unit
            }
        } else if (previous == null || previous.status == ServerHealthStatus.OFFLINE) {
            redis.publish(
                Signals.NETWORK_SERVER_EVENT,
                ServerLifecycleEvent.Online(record = record, restarted = false)
            )
        }
    }

    override suspend fun unregisterGracefully(serverId: String, instanceId: String, cleanedUpPlayers: Int) {
        val current = getServer(serverId) ?: return
        if (current.instanceId != instanceId) return

        val now = System.currentTimeMillis()
        val offlineRecord = current.copy(
            status = ServerHealthStatus.OFFLINE,
            offlineReason = OfflineReason.GRACEFUL,
            healthReason = null,
            metrics = current.metrics.copy(playerCount = 0),
            statusChangedAtMillis = now
        )

        redis.query.hset(SERVERS_HASH_KEY, serverId, json.encodeToString(ServerRecord.serializer(), offlineRecord))
        redis.query.del(ALIVE_KEY_PREFIX + serverId)

        if (current.status != ServerHealthStatus.OFFLINE) {
            redis.publish(
                Signals.NETWORK_SERVER_EVENT,
                ServerLifecycleEvent.Offline(
                    record = offlineRecord,
                    reason = OfflineReason.GRACEFUL,
                    cleanedUpPlayers = cleanedUpPlayers
                )
            )
        }
    }

    override suspend fun reconcileTimedOutServers(
        cleanupPlayers: suspend (String) -> Int
    ): List<ServerLifecycleEvent.Offline> {
        val events = mutableListOf<ServerLifecycleEvent.Offline>()
        val known = getKnownServers()

        for (candidate in known) {
            if (candidate.status == ServerHealthStatus.OFFLINE) continue

            val aliveExists = (redis.query.exists(ALIVE_KEY_PREFIX + candidate.info.id) ?: 0L) > 0L
            if (aliveExists) continue

            val lockKey = OFFLINE_LOCK_PREFIX + candidate.info.id + ":" + candidate.instanceId
            val lockResult = redis.query.set(lockKey, "1", SetArgs.Builder.nx().ex(30))
            if (lockResult != "OK") continue

            // Re-read after acquiring lock to ensure no concurrent heartbeat or shutdown beat us.
            val latest = getServer(candidate.info.id) ?: continue
            if (latest.status == ServerHealthStatus.OFFLINE || latest.instanceId != candidate.instanceId) continue
            val recheckAlive = (redis.query.exists(ALIVE_KEY_PREFIX + candidate.info.id) ?: 0L) > 0L
            if (recheckAlive) continue

            val cleanedPlayers = try {
                cleanupPlayers(candidate.info.id)
            } catch (_: Exception) {
                0
            }

            val now = System.currentTimeMillis()
            val offlineRecord = latest.copy(
                status = ServerHealthStatus.OFFLINE,
                offlineReason = OfflineReason.TIMEOUT,
                healthReason = "Heartbeat timeout",
                metrics = latest.metrics.copy(playerCount = 0),
                statusChangedAtMillis = now
            )

            redis.query.hset(
                SERVERS_HASH_KEY,
                candidate.info.id,
                json.encodeToString(ServerRecord.serializer(), offlineRecord)
            )

            val event = ServerLifecycleEvent.Offline(
                record = offlineRecord,
                reason = OfflineReason.TIMEOUT,
                cleanedUpPlayers = cleanedPlayers
            )
            redis.publish(Signals.NETWORK_SERVER_EVENT, event)
            events += event
        }

        return events
    }

    override suspend fun forgetServer(serverId: String): Boolean {
        val deleted = (redis.query.hdel(SERVERS_HASH_KEY, serverId) ?: 0L) > 0L
        redis.query.del(ALIVE_KEY_PREFIX + serverId)
        if (deleted) {
            redis.publish(Signals.NETWORK_SERVER_EVENT, ServerLifecycleEvent.Forgotten(serverId))
        }
        return deleted
    }

    private fun decodeRecord(raw: String): ServerRecord? = try {
        json.decodeFromString(ServerRecord.serializer(), raw)
    } catch (_: Exception) {
        null
    }
}
