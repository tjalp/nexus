package net.tjalp.nexus.player

import kotlinx.serialization.Serializable
import net.tjalp.nexus.serializer.UUIDAsStringSerializer
import java.util.*

/**
 * The status of a player in the network.
 */
@Serializable
enum class PlayerStatus {
    /** Player is online and connected to a server. */
    ONLINE,

    /** Player is in the middle of transferring to another server. */
    TRANSFERRING
}

/**
 * Information about a player in the network.
 */
@Serializable
data class PlayerInfo(
    @Serializable(with = UUIDAsStringSerializer::class)
    val id: UUID,
    val username: String,
    val serverId: String? = null,
    val targetServerId: String? = null,
    val status: PlayerStatus = PlayerStatus.ONLINE,
    val connectedAtMillis: Long,
    val lastSeenMillis: Long
)

/**
 * Network-wide player session events.
 */
@Serializable
sealed interface PlayerNetworkEvent {

    @Serializable
    data class Joined(
        val player: PlayerInfo
    ) : PlayerNetworkEvent

    @Serializable
    data class Left(
        val playerId: String,
        val username: String,
        val lastServerId: String?,
        val crashed: Boolean = false
    ) : PlayerNetworkEvent

    @Serializable
    data class Transferred(
        val playerId: String,
        val username: String,
        val fromServerId: String?,
        val toServerId: String
    ) : PlayerNetworkEvent
}
