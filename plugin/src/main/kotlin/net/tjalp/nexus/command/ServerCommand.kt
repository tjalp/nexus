package net.tjalp.nexus.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
import io.papermc.paper.command.brigadier.argument.ArgumentTypes
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver
import kotlinx.coroutines.future.future
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.minimessage.translation.Argument
import net.tjalp.nexus.Constants.PRIMARY_COLOR
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.feature.servers.NetworkState
import net.tjalp.nexus.server.ServerType
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture

object ServerCommand {

    fun create(): LiteralCommandNode<CommandSourceStack> {
        return literal("server")
            .requires { it.sender.hasPermission("nexus.command.server") && NexusPlugin.servers != null }
            .then(literal("list")
                .executes { context -> listServers(context.source) })
            .then(literal("transfer")
                .then(argument("server", StringArgumentType.string())
                    .suggests(::suggestServers)
                    .then(argument("targets", ArgumentTypes.players())
                        .executes { context ->
                            val targets = context.getArgument("targets", PlayerSelectorArgumentResolver::class.java)
                                .resolve(context.source)
                            transfer(
                                context,
                                targets,
                                context.getArgument("server",String::class.java)
                            )
                        })
                    .executes { context ->
                        transfer(
                            context,
                            setOf(context.source.executor as? Player ?: return@executes 0), // todo actual error
                            context.getArgument("server", String::class.java)
                        )
                    }))
            .build()
    }

    private fun listServers(source: CommandSourceStack): Int {
        val sender = source.sender
        val serversFeature = NexusPlugin.servers

        if (serversFeature == null) {
            sender.sendMessage(translatable("command.server.feature_disabled", NamedTextColor.RED))
            return Command.SINGLE_SUCCESS
        }

        serversFeature.scheduler.launch {
            val servers = serversFeature.getOnlineServers()

            if (servers.isEmpty()) {
                sender.sendMessage(translatable("command.server.list.empty", NamedTextColor.YELLOW))
                return@launch
            }

            sender.sendMessage(translatable("command.server.list.title", PRIMARY_COLOR))
            servers.forEach { server ->
                val typeColor = when (server.type) {
                    ServerType.CREATIVE -> NamedTextColor.AQUA
                    ServerType.SURVIVAL -> NamedTextColor.GREEN
                    ServerType.MINIGAMES -> NamedTextColor.GOLD
                    ServerType.LOBBY -> NamedTextColor.LIGHT_PURPLE
                    ServerType.OTHER -> NamedTextColor.GRAY
                }

                sender.sendMessage(
                    Component.text("  • ", NamedTextColor.DARK_GRAY)
                        .append(Component.text(server.name, PRIMARY_COLOR))
                        .append(Component.text(" (", NamedTextColor.DARK_GRAY))
                        .append(Component.text(server.id, NamedTextColor.GRAY))
                        .append(Component.text(") - ", NamedTextColor.DARK_GRAY))
                        .append(Component.text(server.type.name, typeColor))
                        .append(Component.text(" - ", NamedTextColor.DARK_GRAY))
                        .append(Component.text("${server.host}:${server.port}", NamedTextColor.GRAY))
                )
            }
        }

        return Command.SINGLE_SUCCESS
    }

    private fun suggestServers(context: CommandContext<CommandSourceStack>, builder: SuggestionsBuilder): CompletableFuture<Suggestions> {
        val serversFeature = NexusPlugin.servers ?: return builder.buildFuture()

        val future = serversFeature.scheduler.future {
            val servers = serversFeature.getOnlineServers()
            val input = builder.remaining.lowercase()

            servers
                .filter { it.id.startsWith(input, ignoreCase = true) || it.name.startsWith(input, ignoreCase = true) }
                .sortedBy { it.name }
                .forEach { server ->
                    builder.suggest(server.id)
                }

            builder.build()
        }

        return future
    }

    private fun transfer(context: CommandContext<CommandSourceStack>, players: Collection<Player>, serverIdOrName: String): Int {
        val sender = context.source.sender
        val serversFeature = NexusPlugin.servers

        if (serversFeature == null) {
            sender.sendMessage(translatable("command.server.feature_disabled", NamedTextColor.RED))
            return Command.SINGLE_SUCCESS
        }

        if (serversFeature.networkState == NetworkState.DEGRADED) {
            sender.sendMessage(
                translatable("command.server.transfer.network_degraded", NamedTextColor.RED)
            )
            return Command.SINGLE_SUCCESS
        }

        serversFeature.scheduler.launch {
            val servers = serversFeature.getOnlineServers()
            val targetServer = servers.find {
                it.id.equals(serverIdOrName, ignoreCase = true) ||
                it.name.equals(serverIdOrName, ignoreCase = true)
            }

            if (targetServer == null) {
                sender.sendMessage(translatable(
                    "command.server.transfer.not_found",
                    NamedTextColor.RED,
                    Argument.string("server", serverIdOrName)
                ))
                return@launch
            }

            if (targetServer.id == serversFeature.serverInfo.id) {
                sender.sendMessage(translatable(
                    "command.server.transfer.already_there",
                    NamedTextColor.RED,
                    Argument.string("server", targetServer.name)
                ))
                return@launch
            }

            players.forEach { player ->
                launch {
                    player.sendActionBar(translatable(
                        "command.server.transfer.starting",
                        NamedTextColor.GRAY,
                        Argument.string("server", targetServer.name)
                    ))

                    val success = serversFeature.transferPlayer(player, targetServer.id)

                    if (!success) {
                        player.sendMessage(translatable("command.server.transfer.failed", NamedTextColor.RED))
                    }
                }
            }
        }

        return Command.SINGLE_SUCCESS
    }
}


