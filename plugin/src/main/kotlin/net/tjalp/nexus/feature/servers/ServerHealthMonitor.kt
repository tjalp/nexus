package net.tjalp.nexus.feature.servers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.player.PlayerRegistry
import net.tjalp.nexus.server.ServerHealthEvaluator
import net.tjalp.nexus.server.ServerHealthStatus
import net.tjalp.nexus.server.ServerMetrics
import net.tjalp.nexus.server.ServerRecord
import net.tjalp.nexus.server.ServerRegistry
import org.bukkit.scheduler.BukkitTask
import org.spongepowered.configurate.reactive.Disposable
import kotlin.time.Duration.Companion.seconds

/**
 * Periodically samples local server TPS/MSPT, publishes heartbeats to Redis,
 * and runs a peer-timeout watchdog to detect crashed servers without keyspace notifications.
 */
class ServerHealthMonitor(
    private val feature: ServersFeature,
    private val serverRegistry: ServerRegistry,
    private val playerRegistry: PlayerRegistry,
    private val startedAtMillis: Long
) : Disposable {

    private val scheduler = feature.scheduler.fork("health_monitor")
    private val healthConfig = NexusPlugin.configuration.features.servers.health
    private val evaluator = ServerHealthEvaluator(
        tpsThreshold = healthConfig.degradedTpsThreshold,
        msptThreshold = healthConfig.degradedMsptThreshold
    )

    @Volatile
    private var latestTps1m: Double = 20.0

    @Volatile
    private var latestMspt: Double = 0.0

    @Volatile
    private var lastTickSampleMillis: Long = System.currentTimeMillis()

    private var tickSamplerTask: BukkitTask? = null
    private var heartbeatJob: Job? = null
    private var watchdogJob: Job? = null

    fun start() {
        tickSamplerTask = scheduler.repeat(initialDelay = 20L, interval = 20L) {
            latestTps1m = NexusPlugin.server.tps.firstOrNull()?.coerceAtMost(20.0) ?: 20.0
            latestMspt = NexusPlugin.server.averageTickTime
            lastTickSampleMillis = System.currentTimeMillis()
        }

        heartbeatJob = scheduler.launch(Dispatchers.Default) {
            val interval = healthConfig.heartbeatIntervalSeconds.coerceAtLeast(1).seconds
            val ttl = healthConfig.heartbeatTimeoutSeconds.coerceAtLeast(5)

            while (isActive) {
                delay(interval)
                val now = System.currentTimeMillis()
                val stallMillis = now - lastTickSampleMillis
                if (stallMillis > ttl * 1000L) {
                    // Main thread appears deadlocked; intentionally let liveness lease expire so peers notice
                    NexusPlugin.logger.warning("[Servers] Main thread stalled for ${stallMillis}ms; skipping heartbeat refresh.")
                    continue
                }

                try {
                    val evaluation = evaluator.evaluate(latestTps1m, latestMspt)
                    val onlineIds = NexusPlugin.server.onlinePlayers.map { it.uniqueId }.toSet()
                    val metrics = currentMetrics(onlineIds.size, now)
                    val statusChangedAt = if (evaluation.changed) now else (feature.localRecord?.statusChangedAtMillis ?: startedAtMillis)

                    val record = ServerRecord(
                        info = feature.serverInfo,
                        instanceId = feature.instanceId,
                        status = evaluation.status,
                        metrics = metrics,
                        healthReason = evaluation.reason,
                        offlineReason = null,
                        statusChangedAtMillis = statusChangedAt
                    )

                    serverRegistry.updateHeartbeat(record, ttl)
                    playerRegistry.refreshServerPlayersTtl(feature.serverInfo.id, ttl, onlineIds)
                    feature.updateLocalRecord(record)
                } catch (e: Exception) {
                    NexusPlugin.logger.warning("[Servers] Heartbeat failed: ${e.message}. Transitioning to DEGRADED.")
                    feature.handleTransportFailure()
                    break
                }
            }
        }

        watchdogJob = scheduler.launch(Dispatchers.Default) {
            val interval = healthConfig.watchdogIntervalSeconds.coerceAtLeast(2).seconds
            while (isActive) {
                try {
                    serverRegistry.reconcileTimedOutServers { timedOutServerId ->
                        playerRegistry.cleanupServerPlayers(timedOutServerId, crashed = true)
                    }
                    feature.refreshSnapshots()
                } catch (e: Exception) {
                    NexusPlugin.logger.warning("[Servers] Watchdog check failed: ${e.message}")
                }
                delay(interval)
            }
        }
    }

    fun buildInitialRecord(): ServerRecord {
        val now = System.currentTimeMillis()
        return ServerRecord(
            info = feature.serverInfo,
            instanceId = feature.instanceId,
            status = ServerHealthStatus.HEALTHY,
            metrics = currentMetrics(NexusPlugin.server.onlinePlayers.size, now),
            healthReason = null,
            offlineReason = null,
            statusChangedAtMillis = now
        )
    }

    private fun currentMetrics(playerCount: Int, now: Long): ServerMetrics {
        return ServerMetrics(
            playerCount = playerCount,
            maxPlayers = feature.serverInfo.maxPlayers,
            tps1m = latestTps1m,
            mspt = latestMspt,
            startedAtMillis = startedAtMillis,
            lastHeartbeatMillis = now
        )
    }

    override fun dispose() {
        tickSamplerTask?.cancel()
        tickSamplerTask = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        scheduler.dispose()
    }
}
