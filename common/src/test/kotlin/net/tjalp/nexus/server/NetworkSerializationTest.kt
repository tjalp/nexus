package net.tjalp.nexus.server

import kotlinx.serialization.json.Json
import net.tjalp.nexus.chat.ChatMessageSignal
import net.tjalp.nexus.player.PlayerInfo
import net.tjalp.nexus.player.PlayerNetworkEvent
import net.tjalp.nexus.player.PlayerStatus
import net.tjalp.nexus.redis.SignalMessage
import net.tjalp.nexus.redis.Signals
import java.util.*
import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkSerializationTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `server lifecycle events roundtrip via SignalMessage`() {
        val record = ServerRecord(
            info = ServerInfo("survival", "Survival", ServerType.SURVIVAL, "localhost", 25566, 100),
            instanceId = "inst-1",
            status = ServerHealthStatus.UNHEALTHY,
            metrics = ServerMetrics(12, 100, 15.2, 61.5, 1000L, 2000L),
            healthReason = "Low TPS (15.2)",
            offlineReason = null,
            statusChangedAtMillis = 2000L
        )

        val events = listOf(
            ServerLifecycleEvent.Online(record, restarted = true),
            ServerLifecycleEvent.Degraded(record, "Low TPS (15.2)"),
            ServerLifecycleEvent.Recovered(record.copy(status = ServerHealthStatus.HEALTHY, healthReason = null)),
            ServerLifecycleEvent.Offline(record.copy(status = ServerHealthStatus.OFFLINE), OfflineReason.TIMEOUT, 5),
            ServerLifecycleEvent.Forgotten("survival")
        )

        val serializer = SignalMessage.serializer(Signals.NETWORK_SERVER_EVENT.serializer)
        for (event in events) {
            val encoded = json.encodeToString(serializer, SignalMessage(event))
            val decoded = json.decodeFromString(serializer, encoded)
            assertEquals(event, decoded.data)
        }
    }

    @Test
    fun `player network events and chat signals roundtrip via SignalMessage`() {
        val uuid = UUID.randomUUID()
        val info = PlayerInfo(
            id = uuid,
            username = "Steve",
            serverId = "lobby",
            targetServerId = "survival",
            status = PlayerStatus.TRANSFERRING,
            connectedAtMillis = 1000L,
            lastSeenMillis = 2000L
        )
        val events = listOf(
            PlayerNetworkEvent.Joined(info),
            PlayerNetworkEvent.Transferred(uuid.toString(), "Steve", "lobby", "survival"),
            PlayerNetworkEvent.Left(uuid.toString(), "Steve", "survival", crashed = true)
        )

        val playerSerializer = SignalMessage.serializer(Signals.NETWORK_PLAYER_EVENT.serializer)
        for (event in events) {
            val encoded = json.encodeToString(playerSerializer, SignalMessage(event))
            val decoded = json.decodeFromString(playerSerializer, encoded)
            assertEquals(event, decoded.data)
        }

        val chatSignal = ChatMessageSignal(
            origin = ServerInfo("lobby", "Lobby", ServerType.LOBBY, "localhost", 25565),
            playerId = uuid,
            playerName = "Steve",
            message = "{\"text\":\"hello\"}",
            timestampMillis = 3000L
        )
        val chatSerializer = SignalMessage.serializer(Signals.NETWORK_CHAT.serializer)
        val encodedChat = json.encodeToString(chatSerializer, SignalMessage(chatSignal))
        val decodedChat = json.decodeFromString(chatSerializer, encodedChat)
        assertEquals(chatSignal, decodedChat.data)
    }
}
