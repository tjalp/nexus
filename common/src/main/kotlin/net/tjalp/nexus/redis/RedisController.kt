package net.tjalp.nexus.redis

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.RedisClient
import io.lettuce.core.RedisURI
import io.lettuce.core.api.coroutines
import io.lettuce.core.api.coroutines.RedisCoroutinesCommands
import io.lettuce.core.event.connection.ConnectedEvent
import io.lettuce.core.event.connection.DisconnectedEvent
import io.lettuce.core.pubsub.RedisPubSubAdapter
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.future.await
import kotlinx.coroutines.reactive.asFlow
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * A controller for managing Redis connections and pub/sub operations.
 *
 * @param uri The Redis URI for connecting to the Redis server.
 */
@OptIn(ExperimentalLettuceCoroutinesApi::class)
class RedisController(
    uri: RedisURI
) : AutoCloseable {

    enum class ConnectionState {
        CONNECTED,
        DISCONNECTED
    }

    /**
     * Creates a controller for the given Redis host, port, and optional password.
     */
    constructor(host: String, port: Int, password: String? = null) : this(
        RedisURI.builder()
            .withHost(host)
            .withPort(port)
            .apply {
                if (!password.isNullOrEmpty()) {
                    withPassword(password.toCharArray())
                }
            }
            .build()
    )

    /**
     * Creates a controller from a Redis URI string.
     */
    constructor(uri: String) : this(RedisURI.create(uri))

    private val json = Json {
        ignoreUnknownKeys = true
    }

    private val client: RedisClient = RedisClient.create(uri)
    private val connection = try {
        client.connect()
    } catch (e: Exception) {
        client.shutdown()
        throw e
    }
    private val pubSub = try {
        client.connectPubSub()
    } catch (e: Exception) {
        connection.close()
        client.shutdown()
        throw e
    }

    private val subscribedChannels = ConcurrentHashMap.newKeySet<String>()
    private val pubSubMessages = MutableSharedFlow<Pair<String, String>>(
        replay = 0,
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    init {
        pubSub.addListener(object : RedisPubSubAdapter<String, String>() {
            override fun message(channel: String, message: String) {
                pubSubMessages.tryEmit(channel to message)
            }
        })
    }

    /**
     * The Redis commands interface for executing commands on the Redis server.
     */
    val query: RedisCoroutinesCommands<String, String> get() = connection.coroutines()

    /**
     * A flow of Redis transport connection state transitions from Lettuce's event bus.
     */
    fun connectionStates(): Flow<ConnectionState> {
        return client.resources.eventBus().get().asFlow().mapNotNull { event ->
            when (event) {
                is ConnectedEvent -> ConnectionState.CONNECTED
                is DisconnectedEvent -> ConnectionState.DISCONNECTED
                else -> null
            }
        }
    }

    /**
     * Returns whether Redis appears reachable from this controller at the moment.
     */
    suspend fun isReachable(): Boolean = try {
        query.ping().equals("PONG", ignoreCase = true)
    } catch (_: Exception) {
        false
    }

    /**
     * Measures round-trip ping latency to Redis in milliseconds, or returns null if unreachable.
     */
    suspend fun pingLatencyMs(): Long? = try {
        val startNanos = System.nanoTime()
        val pong = query.ping()
        if (pong.equals("PONG", ignoreCase = true)) {
            ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Publishes a message to a Redis channel corresponding to the given signal key.
     */
    suspend fun <T : Any> publish(key: SignalKey<T>, message: SignalMessage<T>) {
        val messageSerializer = SignalMessage.serializer(key.serializer)
        query.publish(key.namespace.value, json.encodeToString(messageSerializer, message))
    }

    /**
     * Publishes a signal to a Redis channel corresponding to the given signal key.
     */
    suspend fun <T : Any> publish(key: SignalKey<T>, signal: T) =
        publish(key, SignalMessage(signal))

    /**
     * Subscribes to a Redis channel corresponding to the given signal key and returns a flow of
     * messages received on that channel.
     */
    fun <T : Any> subscribe(key: SignalKey<T>): Flow<T> {
        val channel = key.namespace.value
        val messageSerializer = SignalMessage.serializer(key.serializer)

        return pubSubMessages
            .onStart {
                if (subscribedChannels.add(channel)) {
                    try {
                        pubSub.async().subscribe(channel).await()
                    } catch (_: Exception) {
                        subscribedChannels.remove(channel)
                    }
                }
            }
            .filter { it.first == channel }
            .mapNotNull { (_, raw) ->
                try {
                    json.decodeFromString(messageSerializer, raw).data
                } catch (_: Exception) {
                    null
                }
            }
    }

    override fun close() {
        try { pubSub.close() } catch (_: Exception) {}
        try { connection.close() } catch (_: Exception) {}
        try { client.shutdown() } catch (_: Exception) {}
    }
}
