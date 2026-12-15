package net.tjalp.nexus.command

import com.ibm.icu.text.ListFormatter
import com.mojang.brigadier.Command
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.literal
import io.papermc.paper.command.brigadier.MessageComponentSerializer
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import net.kyori.adventure.identity.Identity
import net.kyori.adventure.text.Component.*
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY
import net.kyori.adventure.text.minimessage.translation.Argument
import net.tjalp.nexus.Constants.MONOCHROME_COLOR
import net.tjalp.nexus.Constants.PRIMARY_COLOR
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.feature.servers.NetworkState
import net.tjalp.nexus.util.miniMessage
import net.tjalp.nexus.util.mmStrict
import java.util.*

object GlobalListCommand {

    private val ERROR_DEGRADED_STATE = SimpleCommandExceptionType(
        MessageComponentSerializer.message().serialize(
            translatable("command.globallist.error.degraded_state")
        )
    )

    val aliases = setOf("glist")

    fun create(): LiteralCommandNode<CommandSourceStack> {
        return literal("globallist")
            .requires { NexusPlugin.servers != null }
            .executes { context -> listPlayers(context.source) }
            .build()
    }

    private fun listPlayers(source: CommandSourceStack): Int {
        val feature = NexusPlugin.servers!!

        if (feature.networkState == NetworkState.DEGRADED) throw ERROR_DEGRADED_STATE.create()

        feature.scheduler.launch {
            val serversDeferred = async { feature.getKnownServers() }
            val playersDeferred = async { feature.playerRegistry?.getOnlinePlayers() ?: emptyList() }

            val serversById = serversDeferred.await().associateBy { it.info.id }
            val players = playersDeferred.await()
            val playersByServer = players.groupBy { it.serverId ?: "unknown" }

            val formatter = ListFormatter.getInstance(source.sender.getOrDefault(Identity.LOCALE, Locale.US))
            val entries = playersByServer.map { (serverId, serverPlayers) ->
                val serverInfo = serversById[serverId]?.info
                val playerNames = serverPlayers.map {
                    val component = text(it.username, MONOCHROME_COLOR)
                    mmStrict.serialize(component)
                }
                val formattedPlayers = formatter.format(playerNames)
                val coloredPlayers = miniMessage.deserialize(formattedPlayers).colorIfAbsent(PRIMARY_COLOR)

                textOfChildren(
                    text("▶ ", DARK_GRAY),
                    translatable(
                        "command.globallist.entry",
                        PRIMARY_COLOR,
                        Argument.numeric("player_count", serverPlayers.size),
                        Argument.component("server_name", miniMessage.deserialize(serverInfo?.name ?: serverId)),
                        Argument.string("server_id", serverInfo?.id ?: serverId),
                        Argument.component("players", coloredPlayers)
                    )
                )
            }

            source.sender.sendMessage(
                translatable(
                    "command.globallist.list",
                    PRIMARY_COLOR,
                    Argument.numeric("player_count", players.size)
                ).appendNewline().append(join(JoinConfiguration.newlines(), entries))
            )
        }

        return Command.SINGLE_SUCCESS
    }
}
