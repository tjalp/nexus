package net.tjalp.nexus.feature.servers

import io.netty.channel.Channel
import io.netty.util.concurrent.ScheduledFuture
import kotlinx.coroutines.*
import net.minecraft.network.protocol.cookie.ClientboundCookieRequestPacket
import net.minecraft.network.protocol.cookie.ServerboundCookieResponsePacket
import net.minecraft.network.protocol.login.ClientboundKeyPacket
import net.minecraft.resources.Identifier
import net.minecraft.server.network.ServerLoginPacketListenerImpl
import net.tjalp.nexus.Feature
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.feature.FeatureKeys.SERVERS
import net.tjalp.nexus.player.PlayerInfo
import net.tjalp.nexus.player.PlayerNetworkEvent
import net.tjalp.nexus.player.PlayerRegistry
import net.tjalp.nexus.player.RedisPlayerRegistry
import net.tjalp.nexus.redis.RedisController
import net.tjalp.nexus.server.*
import net.tjalp.nexus.transfer.TransferToken
import net.tjalp.nexus.transfer.TransferTokenSigner
import net.tjalp.nexus.util.PacketAction
import net.tjalp.nexus.util.PacketContext
import net.tjalp.nexus.util.register
import net.tjalp.nexus.util.unregister
import org.bukkit.NamespacedKey
import org.bukkit.craftbukkit.util.CraftNamespacedKey
import org.bukkit.entity.Player
import org.spongepowered.configurate.reactive.Disposable
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import net.minecraft.network.Connection as MinecraftConnection

/**
 * Coordinates independent server networking, health monitoring, global chat,
 * signed proxy-less transfers, and graceful shutdown evacuation via Redis.
 */
class ServersFeature : Feature(SERVERS) {

    sealed interface TransferResult {
        data class Success(val target: ServerRecord) : TransferResult
        data object NetworkDegraded : TransferResult
        data object TargetNotFound : TransferResult
        data class TargetOffline(val target: ServerRecord) : TransferResult
        data class AlreadyOnServer(val target: ServerRecord) : TransferResult
    }

    sealed interface EvacuationResult {
        data class Evacuated(val count: Int, val target: ServerRecord) : EvacuationResult
        data object NoPlayers : EvacuationResult
        data object NoTargetAvailable : EvacuationResult
    }

    var networkState: NetworkState = NetworkState.DEGRADED
        private set

    var serverRegistry: ServerRegistry? = null
        private set

    var playerRegistry: PlayerRegistry? = null
        private set

    lateinit var serverInfo: ServerInfo
        private set

    lateinit var tokenSigner: TransferTokenSigner
        private set

    lateinit var transferCookieKey: NamespacedKey
        private set

    private lateinit var transferCookieIdentifier: Identifier

    val instanceId: String = UUID.randomUUID().toString()
    var heartbeatTtl: Long = 20
        private set

    @Volatile
    var localRecord: ServerRecord? = null
        private set

    private val knownServersCache = ConcurrentHashMap<String, ServerRecord>()
    private val onlinePlayersCache = ConcurrentHashMap<UUID, PlayerInfo>()

    private var initialConnectJob: Job? = null
    private var redisConnectionEventsJob: Job? = null
    private var pendingOnlineTransitionJob: Job? = null
    private var pendingDegradedTransitionJob: Job? = null
    private val networkTransitionInProgress = AtomicBoolean(false)
    private var hasConnectedOnce = false
    private val startedAtMillis = System.currentTimeMillis()

    private var healthMonitor: ServerHealthMonitor? = null
    private var announcementHandler: NetworkAnnouncementHandler? = null
    private var globalChat: GlobalChatHandler? = null
    private lateinit var listener: ServersListener
    private var packetListeners: List<Disposable> = emptyList()
    private val pendingLoginKeys = ConcurrentHashMap<Channel, PendingLoginKey>()

    companion object {
        private val CONNECTION_STATE_STABILIZATION_DELAY = 1.seconds
        private const val COOKIE_RESPONSE_TIMEOUT_SECONDS = 2L
    }

    override fun onEnable() {
        val config = NexusPlugin.configuration.features.servers

        if (config.transfer.cookieSecret == TransferTokenSigner.DEFAULT_SECRET) {
            NexusPlugin.logger.warning(
                "[Servers] features.servers.transfer.cookie_secret is set to the default value! " +
                    "Change it in config.yml to a unique shared secret across your network."
            )
        }

        val serverType = try {
            ServerType.valueOf(config.serverType.uppercase())
        } catch (_: IllegalArgumentException) {
            NexusPlugin.logger.warning("[Servers] Invalid server type '${config.serverType}', defaulting to OTHER")
            ServerType.OTHER
        }

        serverInfo = ServerInfo(
            id = config.serverId,
            name = config.serverName,
            type = serverType,
            host = config.host,
            port = config.port,
            maxPlayers = config.maxPlayers
        )

        heartbeatTtl = config.health.heartbeatTimeoutSeconds.coerceAtLeast(5)
        tokenSigner = TransferTokenSigner(config.transfer.cookieSecret)
        transferCookieKey = NamespacedKey(NexusPlugin, "transfer_token")
        transferCookieIdentifier = CraftNamespacedKey.toMinecraft(transferCookieKey)

        listener = ServersListener(this).also { it.register() }

        // Edit the services field to use our custom session service.
        // This is required to allow for quick server transfers
        // TODO figure this out lol
//        val servicesField = MinecraftServer::class.java.getDeclaredField("services").apply { isAccessible = true }
//        val discoveryServiceField = MinecraftServicesSessionService::class.java.getDeclaredField("discoveryService").apply { isAccessible = true }
//        val services = servicesField.get(MinecraftServer.getServer()) as Services
//        val discoveryService = discoveryServiceField.get(services.sessionService) as PaperServicesDiscoveryService
//        val newServices = Services(
//            NexusMinecraftSessionService(discoveryService),
//            services.servicesKeySet,
//            services.profileRepository,
//            services.nameToIdCache,
//            services.profileResolver,
//            services.paper
//        )
//        servicesField.set(MinecraftServer.getServer(), newServices)
//
//        packetListeners = listOf(
//            PacketManager.addPacketListener(ClientboundKeyPacket::class) { packet, context: PacketContext ->
//                interceptClientboundKeyPacket(packet, context)
//            },
//            PacketManager.addPacketListener(ServerboundCookieResponsePacket::class) { packet, context: PacketContext ->
//                interceptCookieResponse(packet, context)
//            }
//        )

        val currentRedis = NexusPlugin.redis
        if (currentRedis != null) {
            watchRedisConnection(currentRedis)
            initialConnectJob = scheduler.launch(Dispatchers.Default) {
                if (currentRedis.isReachable()) {
                    goOnline(currentRedis)
                } else {
                    NexusPlugin.logger.warning(
                        "[Servers] Redis unreachable at startup – network state: DEGRADED. " +
                            "Retrying every ${config.redisReconnectIntervalSeconds}s."
                    )
                    currentRedis.close()
                    NexusPlugin.redis = null
                    initialConnectLoop(config.redisReconnectIntervalSeconds)
                }
            }
        } else {
            NexusPlugin.logger.info(
                "[Servers] Redis unavailable at startup – network state: DEGRADED. " +
                    "Retrying every ${config.redisReconnectIntervalSeconds}s."
            )
            initialConnectJob = scheduler.launch(Dispatchers.Default) {
                initialConnectLoop(config.redisReconnectIntervalSeconds)
            }
        }
    }

    override fun onDisposed() {
        packetListeners.forEach(Disposable::dispose)
        packetListeners = emptyList()
        releasePendingLoginKeys()
        listener.unregister()

        initialConnectJob?.cancel()
        initialConnectJob = null
        redisConnectionEventsJob?.cancel()
        redisConnectionEventsJob = null
        pendingOnlineTransitionJob?.cancel()
        pendingOnlineTransitionJob = null
        pendingDegradedTransitionJob?.cancel()
        pendingDegradedTransitionJob = null

        if (networkState == NetworkState.ONLINE) {
            val config = NexusPlugin.configuration.features.servers
            runBlocking {
                if (config.features.evacuateOnShutdown &&
                    NexusPlugin.server.isStopping &&
                    NexusPlugin.server.onlinePlayers.isNotEmpty()
                ) {
                    evacuatePlayers(waitForFlush = true)
                }
                shutdownNetwork()
            }
        }

        goDegraded(notifyAdmins = false)
    }

    private fun interceptClientboundKeyPacket(
        packet: ClientboundKeyPacket,
        context: PacketContext
    ): PacketAction {
        val channel = context.channel ?: return PacketAction.Continue
        val pending = pendingLoginKeys[channel]

        if (pending != null) {
            val cookieValid = pending.cookieValid ?: return PacketAction.Cancel
            if (!pendingLoginKeys.remove(channel, pending)) return PacketAction.Cancel

            pending.timeoutTask?.cancel(false)
            return if (cookieValid) {
                PacketAction.Replace(
                    ClientboundKeyPacket(
                        packet.salt(),
                        packet.serverId(),
                        packet.serverKey(),
                        false
                    )
                )
            } else {
                PacketAction.Continue
            }
        }

        val connection = channel.pipeline().get("packet_handler") as? MinecraftConnection
            ?: return PacketAction.Continue
        val login = connection.packetListener as? ServerLoginPacketListenerImpl
            ?: return PacketAction.Continue
        val playerId = login.requestedUuid ?: return PacketAction.Continue
        val state = PendingLoginKey(packet, playerId, connection)

        if (pendingLoginKeys.putIfAbsent(channel, state) != null) return PacketAction.Cancel

        channel.closeFuture().addListener {
            pendingLoginKeys.remove(channel, state)
            state.timeoutTask?.cancel(false)
        }
        state.timeoutTask = channel.eventLoop().schedule({
            if (pendingLoginKeys[channel] === state && state.cookieValid == null) {
                state.cookieValid = false
                state.connection.send(state.keyPacket)
            }
        }, COOKIE_RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        connection.send(ClientboundCookieRequestPacket(transferCookieIdentifier))
        return PacketAction.Cancel
    }

    private fun interceptCookieResponse(
        packet: ServerboundCookieResponsePacket,
        context: PacketContext
    ): PacketAction {
        val channel = context.channel ?: return PacketAction.Continue
        if (packet.key() != transferCookieIdentifier) return PacketAction.Continue

        val pending = pendingLoginKeys[channel] ?: return PacketAction.Continue
        if (pending.cookieValid != null) return PacketAction.Continue

        pending.cookieValid = tokenSigner.decode(
            cookieBytes = packet.payload(),
            expectedPlayerId = pending.playerId.toString(),
            expectedToServerId = serverInfo.id
        ) != null
        pending.connection.send(pending.keyPacket)
        return PacketAction.Cancel
    }

    private fun releasePendingLoginKeys() {
        for ([channel, pending] in pendingLoginKeys.entries) {
            if (!pendingLoginKeys.remove(channel, pending)) continue

            pending.timeoutTask?.cancel(false)
            if (channel.isActive) pending.connection.send(pending.keyPacket)
        }
    }

    private class PendingLoginKey(
        val keyPacket: ClientboundKeyPacket,
        val playerId: UUID,
        val connection: MinecraftConnection
    ) {
        @Volatile
        var cookieValid: Boolean? = null

        @Volatile
        var timeoutTask: ScheduledFuture<*>? = null
    }

    // ── Network lifecycle ────────────────────────────────────────────────────

    private suspend fun goOnline(redis: RedisController) {
        if (!networkTransitionInProgress.compareAndSet(false, true)) return
        try {
            if (networkState == NetworkState.ONLINE) return

            NexusPlugin.logger.info("[Servers] Connecting to Redis...")

            val newServerRegistry = RedisServerRegistry(redis, scheduler)
            val newPlayerRegistry = RedisPlayerRegistry(redis, scheduler)

            serverRegistry = newServerRegistry
            playerRegistry = newPlayerRegistry

            val monitor = ServerHealthMonitor(this, newServerRegistry, newPlayerRegistry, startedAtMillis)
            val announcements = NetworkAnnouncementHandler(this, newServerRegistry, newPlayerRegistry)
            healthMonitor = monitor
            announcementHandler = announcements
            announcements.start()

            val initialRecord = monitor.buildInitialRecord()
            localRecord = initialRecord

            try {
                newServerRegistry.registerOnline(initialRecord, heartbeatTtl)
                NexusPlugin.logger.info("[Servers] Registered '${serverInfo.name}' (${serverInfo.id}) as HEALTHY")
            } catch (e: Exception) {
                if (e is CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
                NexusPlugin.logger.severe("[Servers] Failed to register server: ${e.message}")
            }

            // Resync currently-online players into Redis
            for (player in NexusPlugin.server.onlinePlayers) {
                try {
                    newPlayerRegistry.registerPlayer(player.uniqueId, player.name, serverInfo.id, heartbeatTtl)
                } catch (e: Exception) {
                    if (e is CancellationException) {
                        currentCoroutineContext().ensureActive()
                    }
                    NexusPlugin.logger.warning("[Servers] Failed to resync player ${player.name}: ${e.message}")
                }
            }

            refreshSnapshots()

            networkState = NetworkState.ONLINE
            monitor.start()

            if (NexusPlugin.configuration.features.servers.features.globalChat && globalChat == null) {
                globalChat = GlobalChatHandler(this, redis)
            }

            if (hasConnectedOnce) {
                announcements.notifyTransportOnline()
            }
            hasConnectedOnce = true

            NexusPlugin.logger.info("[Servers] Network state: ONLINE")
        } finally {
            networkTransitionInProgress.set(false)
        }
    }

    internal fun handleTransportFailure() {
        goDegraded(notifyAdmins = true)
    }

    private fun goDegraded(notifyAdmins: Boolean) {
        if (!networkTransitionInProgress.compareAndSet(false, true)) return
        try {
            if (networkState == NetworkState.DEGRADED) return
            networkState = NetworkState.DEGRADED

            if (notifyAdmins) {
                announcementHandler?.notifyTransportDegraded()
            }

            healthMonitor?.dispose()
            healthMonitor = null
            announcementHandler?.dispose()
            announcementHandler = null
            globalChat?.dispose()
            globalChat = null

            serverRegistry = null
            playerRegistry = null

            NexusPlugin.logger.warning("[Servers] Network state: DEGRADED (Redis unreachable). Standalone mode active.")
        } finally {
            networkTransitionInProgress.set(false)
        }
    }

    private suspend fun shutdownNetwork() {
        healthMonitor?.dispose()
        healthMonitor = null

        val registry = serverRegistry ?: return
        val playerReg = playerRegistry ?: return

        try {
            val cleaned = playerReg.cleanupServerPlayers(serverInfo.id, crashed = false)
            registry.unregisterGracefully(serverInfo.id, instanceId, cleaned)
            NexusPlugin.logger.info("[Servers] Unregistered server '${serverInfo.name}' (${serverInfo.id}) gracefully")
        } catch (e: Exception) {
            if (e is CancellationException) {
                currentCoroutineContext().ensureActive()
            }
            NexusPlugin.logger.severe("[Servers] Failed to unregister server cleanly: ${e.message}")
        }
    }

    private suspend fun initialConnectLoop(reconnectIntervalSeconds: Long) = coroutineScope {
        (val host, val port, val password) = NexusPlugin.configuration.redis
        while (isActive && NexusPlugin.redis == null) {
            val redis = try {
                RedisController(
                    host = host,
                    port = port,
                    password = password
                )
            } catch (_: Exception) {
                delay(reconnectIntervalSeconds.seconds)
                continue
            }

            if (!redis.isReachable()) {
                redis.close()
                delay(reconnectIntervalSeconds.seconds)
                continue
            }

            NexusPlugin.redis = redis
            NexusPlugin.profiles.connectRedis(redis)
            watchRedisConnection(redis)
            goOnline(redis)
            return@coroutineScope
        }
    }

    private fun watchRedisConnection(redis: RedisController) {
        redisConnectionEventsJob?.cancel()
        redisConnectionEventsJob = scheduler.launch(Dispatchers.Default) {
            while (isActive) {
                try {
                    redis.connectionStates().collect { state ->
                        when (state) {
                            RedisController.ConnectionState.CONNECTED -> {
                                pendingDegradedTransitionJob?.cancel()
                                pendingDegradedTransitionJob = null

                                pendingOnlineTransitionJob?.cancel()
                                pendingOnlineTransitionJob = scheduler.launch(Dispatchers.Default) {
                                    try {
                                        delay(CONNECTION_STATE_STABILIZATION_DELAY)
                                        if (redis.isReachable()) {
                                            goOnline(redis)
                                        }
                                    } catch (_: CancellationException) {
                                        return@launch
                                    }
                                }
                            }

                            RedisController.ConnectionState.DISCONNECTED -> {
                                pendingOnlineTransitionJob?.cancel()
                                pendingOnlineTransitionJob = null

                                pendingDegradedTransitionJob?.cancel()
                                pendingDegradedTransitionJob = scheduler.launch(Dispatchers.Default) {
                                    try {
                                        delay(CONNECTION_STATE_STABILIZATION_DELAY)
                                        if (!redis.isReachable()) {
                                            goDegraded(notifyAdmins = true)
                                        }
                                    } catch (_: CancellationException) {
                                        return@launch
                                    }
                                }
                            }
                        }
                    }
                    break
                } catch (e: Exception) {
                    if (e is CancellationException) {
                        ensureActive()
                    }
                    NexusPlugin.logger.warning("[Servers] Redis connection stream error: ${e.message}")
                    delay(1.seconds)
                }
            }
        }
    }

    // ── Snapshot cache management ────────────────────────────────────────────

    internal fun updateLocalRecord(record: ServerRecord) {
        localRecord = record
        knownServersCache[record.info.id] = record
    }

    internal suspend fun refreshSnapshots() {
        val srvReg = serverRegistry ?: return
        val plyReg = playerRegistry ?: return

        val servers = srvReg.getKnownServers()
        val serverMap = servers.associateBy { it.info.id }
        knownServersCache.keys.retainAll(serverMap.keys)
        knownServersCache.putAll(serverMap)

        val players = plyReg.getOnlinePlayers()
        val playerMap = players.associateBy { it.id }
        onlinePlayersCache.keys.retainAll(playerMap.keys)
        onlinePlayersCache.putAll(playerMap)
    }

    internal fun applyServerEvent(event: ServerLifecycleEvent) {
        when (event) {
            is ServerLifecycleEvent.Online -> knownServersCache[event.record.info.id] = event.record
            is ServerLifecycleEvent.Degraded -> knownServersCache[event.record.info.id] = event.record
            is ServerLifecycleEvent.Recovered -> knownServersCache[event.record.info.id] = event.record
            is ServerLifecycleEvent.Offline -> knownServersCache[event.record.info.id] = event.record
            is ServerLifecycleEvent.Forgotten -> knownServersCache.remove(event.serverId)
        }
    }

    internal fun applyPlayerEvent(event: PlayerNetworkEvent) {
        when (event) {
            is PlayerNetworkEvent.Joined -> onlinePlayersCache[event.player.id] = event.player
            is PlayerNetworkEvent.Left -> {
                safeUuid(event.playerId)?.let { onlinePlayersCache.remove(it) }
            }
            is PlayerNetworkEvent.Transferred -> {
                safeUuid(event.playerId)?.let { uuid ->
                    val existing = onlinePlayersCache[uuid]
                    if (existing != null) {
                        onlinePlayersCache[uuid] = existing.copy(serverId = event.toServerId, targetServerId = null)
                    }
                }
            }
        }
    }

    internal fun resolveServerDisplayName(serverId: String): String =
        knownServersCache[serverId]?.info?.name ?: serverId

    // ── Public API ───────────────────────────────────────────────────────────

    suspend fun transferPlayer(player: Player, serverIdOrName: String): TransferResult {
        if (networkState == NetworkState.DEGRADED) return TransferResult.NetworkDegraded

        val reg = serverRegistry ?: return TransferResult.NetworkDegraded
        val playerReg = playerRegistry ?: return TransferResult.NetworkDegraded

        val servers = reg.getKnownServers()
        val target = servers.find {
            it.info.id.equals(serverIdOrName, ignoreCase = true) ||
                it.info.name.equals(serverIdOrName, ignoreCase = true)
        } ?: return TransferResult.TargetNotFound

        if (target.info.id == serverInfo.id) return TransferResult.AlreadyOnServer(target)
        if (target.status == ServerHealthStatus.OFFLINE) return TransferResult.TargetOffline(target)

        val config = NexusPlugin.configuration.features.servers
        val transferId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val tokenTtlSeconds = config.transfer.tokenTtlSeconds.coerceAtLeast(3)

        playerReg.markTransferring(
            playerId = player.uniqueId,
            targetServerId = target.info.id,
            transferId = transferId,
            tokenTtlSeconds = tokenTtlSeconds,
            playerTtlSeconds = heartbeatTtl
        )

        val token = TransferToken(
            transferId = transferId,
            playerId = player.uniqueId.toString(),
            fromServerId = serverInfo.id,
            toServerId = target.info.id,
            issuedAtMillis = now,
            expiresAtMillis = now + tokenTtlSeconds * 1000L
        )
        val cookieBytes = tokenSigner.encode(token)
        player.storeCookie(transferCookieKey, cookieBytes)
        player.transfer(target.info.host, target.info.port)

        return TransferResult.Success(target)
    }

    suspend fun evacuatePlayers(
        targetServerId: String? = null,
        waitForFlush: Boolean = false
    ): EvacuationResult {
        val online = NexusPlugin.server.onlinePlayers.toList()
        if (online.isEmpty()) return EvacuationResult.NoPlayers

        val reg = serverRegistry ?: return EvacuationResult.NoTargetAvailable
        (val features, val transfer) = NexusPlugin.configuration.features.servers
        val known = reg.getKnownServers().filter { (val info, val status) ->
            info.id != serverInfo.id && status != ServerHealthStatus.OFFLINE
        }

        val target = if (!targetServerId.isNullOrBlank()) {
            known.find {
                it.info.id.equals(targetServerId, ignoreCase = true) ||
                    it.info.name.equals(targetServerId, ignoreCase = true)
            }
        } else {
            known.find { it.info.id.equals(features.fallbackServerId, ignoreCase = true) }
                ?: known.filter { (val info, val status) -> status == ServerHealthStatus.HEALTHY && info.type == ServerType.LOBBY }
                    .minByOrNull { it.metrics.playerCount }
                ?: known.filter { it.status == ServerHealthStatus.HEALTHY }
                    .minByOrNull { it.metrics.playerCount }
                ?: known.minByOrNull { it.metrics.playerCount }
        } ?: return EvacuationResult.NoTargetAvailable

        var transferred = 0
        for (player in online) {
            if (transferPlayer(player, target.info.id) is TransferResult.Success) {
                transferred++
            }
        }

        if (waitForFlush && transferred > 0) {
            delay(transfer.shutdownEvacuationDelayMillis.coerceIn(100L, 5000L).milliseconds)
        }

        return EvacuationResult.Evacuated(transferred, target)
    }

    suspend fun getKnownServers(): Collection<ServerRecord> {
        return serverRegistry?.getKnownServers() ?: knownServersCache.values.toList()
    }

    suspend fun getOnlineServers(): Collection<ServerRecord> {
        return getKnownServers().filter { it.status != ServerHealthStatus.OFFLINE }
    }

    fun getKnownServersSnapshot(): Collection<ServerRecord> = knownServersCache.values.toList()

    fun getOnlinePlayersSnapshot(): Collection<PlayerInfo> = onlinePlayersCache.values.toList()

    suspend fun getRedisLatencyMs(): Long? = NexusPlugin.redis?.pingLatencyMs()

    private fun safeUuid(str: String): UUID? = try {
        UUID.fromString(str)
    } catch (_: Exception) {
        null
    }
}
