package net.tjalp.nexus.util

import io.netty.channel.Channel
import io.netty.channel.ChannelDuplexHandler
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelPromise
import io.papermc.paper.network.ChannelInitializeListenerHolder
import net.kyori.adventure.key.Key
import net.minecraft.network.protocol.Packet
import org.apache.commons.collections4.MultiValuedMap
import org.apache.commons.collections4.multimap.ArrayListValuedHashMap
import org.bukkit.craftbukkit.entity.CraftPlayer
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.spongepowered.configurate.reactive.Disposable
import kotlin.reflect.KClass

data class PacketContext(
    val player: Player?,
    val channel: Channel?
)

typealias PacketListener<T> = (T, Player?) -> PacketAction
typealias ContextPacketListener<T> = (T, PacketContext) -> PacketAction

/**
 * Action to take on a packet
 */
sealed class PacketAction {
    data object Cancel : PacketAction()
    data object Continue : PacketAction()
    data class Replace<T : Packet<*>>(val packet: T) : PacketAction()
}

/**
 * Packet manager for handling incoming and outgoing packets
 */
object PacketManager {

    private val listeners: MultiValuedMap<Any, Any> = ArrayListValuedHashMap()

    /**
     * Initialize the packet manager. Should be called once on plugin startup.
     */
    fun init() {
        // Add before Minecraft's packet handler
        ChannelInitializeListenerHolder.addListener(Key.key("nexus")) { channel ->
            channel.pipeline().addBefore("packet_handler", "nexus_packet_interceptor", PacketInterceptor())
        }

        LoginListener().register()
    }

    /**
     * Add a packet listener
     *
     * @param packet The packet class to add
     * @param callback The callback
     *
     * @return A disposable to remove the listener
     */
    fun <T : Packet<*>> addPacketListener(packet: KClass<T>, callback: PacketListener<T>): Disposable {
        return addPacketListener(packet) { pkt, context: PacketContext -> callback(pkt, context.player) }
    }

    /**
     * Add a packet listener with full connection context
     *
     * @param packet The packet class to add
     * @param callback The callback receiving the packet and [PacketContext]
     *
     * @return A disposable to remove the listener
     */
    @JvmName("addPacketListenerWithContext")
    fun <T : Packet<*>> addPacketListener(packet: KClass<T>, callback: ContextPacketListener<T>): Disposable {
        listeners.put(packet, callback)

        return Disposable {
            listeners.removeMapping(packet, callback)
        }
    }

    /**
     * Send a packet to a specific player.
     */
    fun sendPacket(player: Player, packet: Packet<*>) {
        player.asServerPlayer().connection.send(packet)
    }

    private data class InterceptResponse(
        val cancel: Boolean,
        val packet: Packet<*>
    )

    @Suppress("UNCHECKED_CAST")
    private class PacketInterceptor : ChannelDuplexHandler() {
        // will be updated by the player join event
        // There might be an earlier event, but you'll have to look into that
        // PlayerLoginEvent gave NPE on connection.connection
        var player: Player? = null

//        private val mutedPackets = setOf(
//            ClientboundSystemChatPacket::class,
//            ClientboundRotateHeadPacket::class,
//            ClientboundMoveEntityPacket::class,
//            ServerboundMovePlayerPacket::class,
//            ServerboundClientTickEndPacket::class,
//            ClientboundSetEntityMotionPacket::class,
//            ClientboundEntityEventPacket::class,
//            ClientboundEntityPositionSyncPacket::class,
//            ServerboundKeepAlivePacket::class,
//            ClientboundKeepAlivePacket::class,
//            ClientboundSetTimePacket::class,
//            ClientboundBlockUpdatePacket::class,
//            ClientboundBundlePacket::class
//        )

        private fun intercept(msg: Packet<*>, channel: Channel?): InterceptResponse {
            var cancel = false
            var packet = msg
            val context = PacketContext(player, channel)

//            NexusPlugin.scheduler.launch {
//                if (msg::class in mutedPackets || msg::class.allSuperclasses.any { it in mutedPackets }) return@launch
//
//                val json = try {
//                    Gson().toJson(msg)
//                } catch (e: Exception) {
//                    "unknown (failed to serialize)"
//                }
//
//                Bukkit.broadcastMessage("Intercepted packet: ${msg.javaClass.simpleName}. Data: $json")
//            }

            for (listener in listeners[msg::class]) {
                listener as ContextPacketListener<Packet<*>>

                when (val result = listener(msg, context)) {
                    PacketAction.Cancel -> {
                        cancel = true
                    }
                    is PacketAction.Replace<*> -> {
                        packet = result.packet
                    }
                    PacketAction.Continue -> continue
                }
            }

            return InterceptResponse(cancel, packet)
        }

        override fun channelRead(ctx: ChannelHandlerContext?, msg: Any?) {
            if (msg !is Packet<*>) return super.channelRead(ctx, msg)

            val (cancel, packet) = intercept(msg, ctx?.channel())

            if (!cancel) super.channelRead(ctx, packet)
        }

        override fun write(ctx: ChannelHandlerContext?, msg: Any?, promise: ChannelPromise?) {
            if (msg !is Packet<*>) return super.write(ctx, msg, promise)

            val (cancel, packet) = intercept(msg, ctx?.channel())

            if (!cancel) super.write(ctx, packet, promise)
        }
    }

    private class LoginListener : Listener {

        @EventHandler(priority = EventPriority.LOWEST)
        fun onJoin(event: PlayerJoinEvent) {
            val player = event.player
            val channel = (player as CraftPlayer).handle.connection.connection.channel

            // inject the player into the packet interceptor
            (channel.pipeline().get("nexus_packet_interceptor") as PacketInterceptor?)?.player = player
        }
    }
}