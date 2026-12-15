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
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.Component.newline
import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor.*
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.translation.Argument
import net.tjalp.nexus.Constants.COMPLEMENTARY_COLOR
import net.tjalp.nexus.Constants.MONOCHROME_COLOR
import net.tjalp.nexus.Constants.PRIMARY_COLOR
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.feature.servers.NetworkState
import net.tjalp.nexus.feature.servers.ServersFeature
import net.tjalp.nexus.feature.servers.ServersFeature.EvacuationResult
import net.tjalp.nexus.feature.servers.ServersFeature.TransferResult
import net.tjalp.nexus.server.ServerHealthStatus
import net.tjalp.nexus.server.ServerRecord
import net.tjalp.nexus.server.ServerType
import org.bukkit.entity.Player
import java.util.Locale
import java.util.concurrent.CompletableFuture

object ServerCommand {

    val aliases = setOf("network")

    fun create(): LiteralCommandNode<CommandSourceStack> {
        return literal("server")
            .requires { it.sender.hasPermission("nexus.command.server") && NexusPlugin.servers != null }
            .executes { context ->
                if (context.source.sender.hasPermission("nexus.command.server.status")) {
                    showStatus(context.source)
                } else {
                    listServers(context.source)
                }
            }
            .then(literal("list")
                .executes { context -> listServers(context.source) })
            .then(literal("status")
                .requires { it.sender.hasPermission("nexus.command.server.status") }
                .executes { context -> showStatus(context.source) })
            .then(literal("info")
                .requires { it.sender.hasPermission("nexus.command.server.status") }
                .then(argument("server", StringArgumentType.string())
                    .suggests(::suggestKnownServers)
                    .executes { context ->
                        showServerInfo(context.source, context.getArgument("server", String::class.java))
                    }))
            .then(literal("transfer")
                .then(argument("server", StringArgumentType.string())
                    .suggests(::suggestTransferTargets)
                    .then(argument("targets", ArgumentTypes.players())
                        .requires { it.sender.hasPermission("nexus.command.server.transfer.others") }
                        .executes { context ->
                            val targets = context.getArgument("targets", PlayerSelectorArgumentResolver::class.java)
                                .resolve(context.source)
                            transfer(
                                context,
                                targets,
                                context.getArgument("server", String::class.java)
                            )
                        })
                    .executes { context ->
                        val executor = context.source.executor as? Player
                        if (executor == null) {
                            context.source.sender.sendMessage(translatable("command.parkour.error.not_player", RED))
                            return@executes Command.SINGLE_SUCCESS
                        }
                        transfer(
                            context,
                            setOf(executor),
                            context.getArgument("server", String::class.java)
                        )
                    }))
            .then(literal("evacuate")
                .requires { it.sender.hasPermission("nexus.command.server.evacuate") }
                .then(argument("target", StringArgumentType.string())
                    .suggests(::suggestTransferTargets)
                    .executes { context ->
                        evacuate(context.source, context.getArgument("target", String::class.java))
                    })
                .executes { context -> evacuate(context.source, null) })
            .then(literal("forget")
                .requires { it.sender.hasPermission("nexus.command.server.forget") }
                .then(argument("server", StringArgumentType.string())
                    .suggests(::suggestOfflineServers)
                    .executes { context ->
                        forgetServer(context.source, context.getArgument("server", String::class.java))
                    }))
            .build()
    }

    private fun listServers(source: CommandSourceStack): Int {
        val sender = source.sender
        val feature = NexusPlugin.servers ?: run {
            sender.sendMessage(translatable("command.server.feature_disabled", RED))
            return Command.SINGLE_SUCCESS
        }

        feature.scheduler.launch {
            val servers = feature.getOnlineServers()
                .sortedWith(compareBy<ServerRecord> { it.info.id != feature.serverInfo.id }.thenBy { it.info.name })

            if (servers.isEmpty()) {
                sender.sendMessage(translatable("command.server.list.empty", YELLOW))
                return@launch
            }

            sender.sendMessage(translatable("command.server.list.title", PRIMARY_COLOR, TextDecoration.BOLD))
            for (record in servers) {
                val info = record.info
                val isLocal = info.id == feature.serverInfo.id
                val statusDot = when (record.status) {
                    ServerHealthStatus.HEALTHY -> text("● ", GREEN)
                    ServerHealthStatus.UNHEALTHY -> text("▲ ", GOLD)
                    ServerHealthStatus.OFFLINE -> text("✖ ", RED)
                }
                val typeColor = typeColor(info.type)
                val playerText = if (info.maxPlayers > 0) {
                    "${record.metrics.playerCount}/${info.maxPlayers}"
                } else {
                    "${record.metrics.playerCount}"
                }

                val row = Component.text()
                    .append(text("  "))
                    .append(statusDot)
                    .append(text(info.name, PRIMARY_COLOR))
                    .append(text(" (", DARK_GRAY))
                    .append(text(info.id, GRAY))
                    .append(text(") ", DARK_GRAY))
                    .append(text("[${info.type.name}]", typeColor))
                    .append(text(" • ", DARK_GRAY))
                    .append(text("$playerText players", WHITE))

                if (isLocal) {
                    row.append(text(" (Current)", AQUA))
                } else {
                    row.append(
                        text(" [Join]", GREEN)
                            .hoverEvent(HoverEvent.showText(text("Click to transfer to ${info.name}", GRAY)))
                            .clickEvent(ClickEvent.runCommand("/server transfer ${info.id}"))
                    )
                }

                sender.sendMessage(row.build())
            }
        }

        return Command.SINGLE_SUCCESS
    }

    private fun showStatus(source: CommandSourceStack): Int {
        val sender = source.sender
        val feature = NexusPlugin.servers ?: run {
            sender.sendMessage(translatable("command.server.feature_disabled", RED))
            return Command.SINGLE_SUCCESS
        }

        feature.scheduler.launch {
            val serversDeferred = async { feature.getKnownServers() }
            val latencyDeferred = async { feature.getRedisLatencyMs() }

            val servers = serversDeferred.await().sortedWith(
                compareBy<ServerRecord> { it.info.id != feature.serverInfo.id }
                    .thenBy { statusSortOrder(it.status) }
                    .thenBy { it.info.name.lowercase() }
            )
            val latencyMs = latencyDeferred.await()
            val players = feature.getOnlinePlayersSnapshot()

            val healthyCount = servers.count { it.status == ServerHealthStatus.HEALTHY }
            val unhealthyCount = servers.count { it.status == ServerHealthStatus.UNHEALTHY }
            val offlineCount = servers.count { it.status == ServerHealthStatus.OFFLINE }

            val transportBadge = when (feature.networkState) {
                NetworkState.ONLINE -> text("ONLINE", GREEN, TextDecoration.BOLD)
                NetworkState.DEGRADED -> text("DEGRADED", RED, TextDecoration.BOLD)
            }
            val latencyBadge = latencyMs?.let { text("${it}ms", AQUA) } ?: text("n/a", RED)

            val out = Component.text()
                .append(translatable("command.server.status.title", PRIMARY_COLOR, TextDecoration.BOLD))
                .append(newline())
                .append(text("  Local: ", DARK_GRAY))
                .append(text(feature.serverInfo.id, WHITE))
                .append(text("  |  Transport: ", DARK_GRAY))
                .append(transportBadge)
                .append(text("  |  Redis RTT: ", DARK_GRAY))
                .append(latencyBadge)
                .append(newline())
                .append(text("  Servers: ", DARK_GRAY))
                .append(text("$healthyCount healthy", GREEN))
                .append(text(" · ", DARK_GRAY))
                .append(text("$unhealthyCount unhealthy", GOLD))
                .append(text(" · ", DARK_GRAY))
                .append(text("$offlineCount offline", RED))
                .append(text("  |  Players: ", DARK_GRAY))
                .append(text("${players.size}", MONOCHROME_COLOR))

            if (servers.isEmpty()) {
                out.append(newline()).append(text("  "))
                    .append(translatable("command.server.status.empty", YELLOW))
                sender.sendMessage(out.build())
                return@launch
            }

            val now = System.currentTimeMillis()
            for (record in servers) {
                out.append(newline()).append(formatAdminServerRow(feature, record, now))
            }

            sender.sendMessage(out.build())
        }

        return Command.SINGLE_SUCCESS
    }

    private fun formatAdminServerRow(
        feature: ServersFeature,
        record: ServerRecord,
        now: Long
    ): Component {
        val info = record.info
        val isLocal = info.id == feature.serverInfo.id

        val statusIcon = when (record.status) {
            ServerHealthStatus.HEALTHY -> text("● ", GREEN)
            ServerHealthStatus.UNHEALTHY -> text("▲ ", GOLD)
            ServerHealthStatus.OFFLINE -> text("✖ ", RED)
        }

        val playerStr = if (info.maxPlayers > 0) {
            "${record.metrics.playerCount}/${info.maxPlayers}"
        } else {
            "${record.metrics.playerCount}"
        }

        val detailsLine = when (record.status) {
            ServerHealthStatus.HEALTHY, ServerHealthStatus.UNHEALTHY -> {
                val tpsColor = if (record.metrics.tps1m >= 18.0) GREEN else if (record.metrics.tps1m >= 15.0) GOLD else RED
                val tps = String.format(Locale.ROOT, "%.1f", record.metrics.tps1m)
                val mspt = String.format(Locale.ROOT, "%.1f", record.metrics.mspt)
                val comp = Component.text()
                    .append(text("$playerStr ply", WHITE))
                    .append(text(" | ", DARK_GRAY))
                    .append(text("TPS $tps", tpsColor))
                    .append(text(" | ", DARK_GRAY))
                    .append(text("${mspt}ms", GRAY))
                if (record.status == ServerHealthStatus.UNHEALTHY && !record.healthReason.isNullOrBlank()) {
                    comp.append(text(" (${record.healthReason})", GOLD))
                }
                comp.build()
            }

            ServerHealthStatus.OFFLINE -> {
                val downAge = formatDuration(now - record.statusChangedAtMillis)
                val reason = record.offlineReason?.name?.lowercase() ?: "unknown"
                text("OFFLINE ($reason, $downAge ago)", RED)
            }
        }

        val hoverText = Component.text()
            .append(text("${info.name} (${info.id})", PRIMARY_COLOR, TextDecoration.BOLD))
            .append(newline())
            .append(text("Status: ", GRAY)).append(text(record.status.name, WHITE))
            .append(newline())
            .append(text("Type: ", GRAY)).append(text(info.type.name, typeColor(info.type)))
            .append(newline())
            .append(text("Address: ", GRAY)).append(text("${info.host}:${info.port}", WHITE))
            .append(newline())
            .append(text("Instance: ", GRAY)).append(text(record.instanceId.take(8), WHITE))
            .append(newline())
            .append(text("Last Heartbeat: ", GRAY))
            .append(text("${formatDuration(now - record.metrics.lastHeartbeatMillis)} ago", WHITE))
            .append(newline())
            .append(text("Click for full server details", COMPLEMENTARY_COLOR))
            .build()

        val row = Component.text()
            .append(text("  "))
            .append(statusIcon)
            .append(
                Component.text()
                    .append(text(info.name, if (record.status == ServerHealthStatus.OFFLINE) GRAY else PRIMARY_COLOR))
                    .append(text(" (${info.id})", DARK_GRAY))
                    .also { if (isLocal) it.append(text(" [LOCAL]", AQUA)) }
                    .append(text(" - ", DARK_GRAY))
                    .append(detailsLine)
                    .hoverEvent(HoverEvent.showText(hoverText))
                    .clickEvent(ClickEvent.runCommand("/server info ${info.id}"))
                    .build()
            )

        if (!isLocal && record.status != ServerHealthStatus.OFFLINE) {
            row.append(
                text(" [Transfer]", GREEN)
                    .hoverEvent(HoverEvent.showText(text("Transfer yourself to ${info.name}", GRAY)))
                    .clickEvent(ClickEvent.runCommand("/server transfer ${info.id}"))
            )
        } else if (record.status == ServerHealthStatus.OFFLINE) {
            row.append(
                text(" [Forget]", DARK_RED)
                    .hoverEvent(HoverEvent.showText(text("Remove ${info.id} from known servers", GRAY)))
                    .clickEvent(ClickEvent.runCommand("/server forget ${info.id}"))
            )
        }

        return row.build()
    }

    private fun showServerInfo(source: CommandSourceStack, serverIdOrName: String): Int {
        val sender = source.sender
        val feature = NexusPlugin.servers ?: run {
            sender.sendMessage(translatable("command.server.feature_disabled", RED))
            return Command.SINGLE_SUCCESS
        }

        feature.scheduler.launch {
            val record = feature.getKnownServers().find {
                it.info.id.equals(serverIdOrName, ignoreCase = true) ||
                    it.info.name.equals(serverIdOrName, ignoreCase = true)
            }

            if (record == null) {
                sender.sendMessage(
                    translatable("command.server.info.not_found", RED, Argument.string("server", serverIdOrName))
                )
                return@launch
            }

            val now = System.currentTimeMillis()
            val serverPlayers = feature.getOnlinePlayersSnapshot()
                .filter { it.serverId == record.info.id }
                .sortedBy { it.username.lowercase() }

            val statusColor = when (record.status) {
                ServerHealthStatus.HEALTHY -> GREEN
                ServerHealthStatus.UNHEALTHY -> GOLD
                ServerHealthStatus.OFFLINE -> RED
            }

            val out = Component.text()
                .append(text("Server: ", GRAY))
                .append(text(record.info.name, PRIMARY_COLOR, TextDecoration.BOLD))
                .append(text(" (${record.info.id})", DARK_GRAY))
                .append(newline())
                .append(text("  Status: ", GRAY)).append(text(record.status.name, statusColor))
                .also { builder ->
                    if (!record.healthReason.isNullOrBlank()) {
                        builder.append(text(" (${record.healthReason})", GOLD))
                    } else if (record.offlineReason != null) {
                        builder.append(text(" (${record.offlineReason})", RED))
                    }
                }
                .append(newline())
                .append(text("  Type: ", GRAY)).append(text(record.info.type.name, typeColor(record.info.type)))
                .append(text("  |  Address: ", GRAY)).append(text("${record.info.host}:${record.info.port}", WHITE))
                .append(newline())
                .append(text("  Instance: ", GRAY)).append(text(record.instanceId, WHITE))
                .append(newline())
                .append(text("  TPS (1m): ", GRAY)).append(text(String.format(Locale.ROOT, "%.2f", record.metrics.tps1m), WHITE))
                .append(text("  |  MSPT: ", GRAY)).append(text("${String.format(Locale.ROOT, "%.2f", record.metrics.mspt)}ms", WHITE))
                .append(newline())
                .append(text("  Last Heartbeat: ", GRAY))
                .append(text("${formatDuration(now - record.metrics.lastHeartbeatMillis)} ago", WHITE))
                .append(text("  |  State Age: ", GRAY))
                .append(text(formatDuration(now - record.statusChangedAtMillis), WHITE))
                .append(newline())
                .append(text("  Players (${serverPlayers.size}): ", GRAY))
                .append(
                    if (serverPlayers.isEmpty()) {
                        text("none", DARK_GRAY)
                    } else {
                        text(serverPlayers.joinToString(", ") { it.username }, WHITE)
                    }
                )

            sender.sendMessage(out.build())
        }

        return Command.SINGLE_SUCCESS
    }

    private fun transfer(
        context: CommandContext<CommandSourceStack>,
        players: Collection<Player>,
        serverIdOrName: String
    ): Int {
        val sender = context.source.sender
        val feature = NexusPlugin.servers ?: run {
            sender.sendMessage(translatable("command.server.feature_disabled", RED))
            return Command.SINGLE_SUCCESS
        }

        if (players.isEmpty()) {
            sender.sendMessage(translatable("command.server.transfer.no_targets", RED))
            return Command.SINGLE_SUCCESS
        }

        if (feature.networkState == NetworkState.DEGRADED) {
            sender.sendMessage(translatable("command.server.transfer.network_degraded", RED))
            return Command.SINGLE_SUCCESS
        }

        feature.scheduler.launch {
            for (player in players) {
                when (val result = feature.transferPlayer(player, serverIdOrName)) {
                    is TransferResult.Success -> {
                        player.sendActionBar(
                            translatable(
                                "command.server.transfer.starting",
                                GRAY,
                                Argument.string("server", result.target.info.name)
                            )
                        )
                    }

                    TransferResult.NetworkDegraded -> {
                        sender.sendMessage(translatable("command.server.transfer.network_degraded", RED))
                        return@launch
                    }

                    TransferResult.TargetNotFound -> {
                        sender.sendMessage(
                            translatable("command.server.transfer.not_found", RED, Argument.string("server", serverIdOrName))
                        )
                        return@launch
                    }

                    is TransferResult.TargetOffline -> {
                        sender.sendMessage(
                            translatable("command.server.transfer.offline", RED, Argument.string("server", result.target.info.name))
                        )
                        return@launch
                    }

                    is TransferResult.AlreadyOnServer -> {
                        sender.sendMessage(
                            translatable("command.server.transfer.already_there", RED, Argument.string("server", result.target.info.name))
                        )
                        return@launch
                    }
                }
            }
        }

        return Command.SINGLE_SUCCESS
    }

    private fun evacuate(source: CommandSourceStack, targetServer: String?): Int {
        val sender = source.sender
        val feature = NexusPlugin.servers ?: run {
            sender.sendMessage(translatable("command.server.feature_disabled", RED))
            return Command.SINGLE_SUCCESS
        }

        if (feature.networkState == NetworkState.DEGRADED) {
            sender.sendMessage(translatable("command.server.transfer.network_degraded", RED))
            return Command.SINGLE_SUCCESS
        }

        feature.scheduler.launch {
            when (val result = feature.evacuatePlayers(targetServer)) {
                is EvacuationResult.Evacuated -> sender.sendMessage(
                    translatable(
                        "command.server.evacuate.starting",
                        GREEN,
                        Argument.numeric("count", result.count),
                        Argument.string("server", result.target.info.name)
                    )
                )

                EvacuationResult.NoPlayers -> sender.sendMessage(
                    translatable("command.server.evacuate.no_players", YELLOW)
                )

                EvacuationResult.NoTargetAvailable -> sender.sendMessage(
                    translatable("command.server.evacuate.no_target", RED)
                )
            }
        }

        return Command.SINGLE_SUCCESS
    }

    private fun forgetServer(source: CommandSourceStack, serverId: String): Int {
        val sender = source.sender
        val feature = NexusPlugin.servers ?: run {
            sender.sendMessage(translatable("command.server.feature_disabled", RED))
            return Command.SINGLE_SUCCESS
        }

        val reg = feature.serverRegistry ?: run {
            sender.sendMessage(translatable("command.server.transfer.network_degraded", RED))
            return Command.SINGLE_SUCCESS
        }

        feature.scheduler.launch {
            val record = reg.getServer(serverId)
            if (record == null) {
                sender.sendMessage(
                    translatable("command.server.forget.not_found", RED, Argument.string("server", serverId))
                )
                return@launch
            }
            if (record.status != ServerHealthStatus.OFFLINE) {
                sender.sendMessage(
                    translatable("command.server.forget.must_be_offline", RED, Argument.string("server", record.info.id))
                )
                return@launch
            }

            reg.forgetServer(record.info.id)
            sender.sendMessage(
                translatable("command.server.forget.success", GREEN, Argument.string("server", record.info.id))
            )
        }

        return Command.SINGLE_SUCCESS
    }

    private fun suggestTransferTargets(
        context: CommandContext<CommandSourceStack>,
        builder: SuggestionsBuilder
    ): CompletableFuture<Suggestions> {
        val feature = NexusPlugin.servers ?: return builder.buildFuture()
        val input = builder.remaining.lowercase()

        feature.getKnownServersSnapshot()
            .filter {
                it.status != ServerHealthStatus.OFFLINE &&
                    it.info.id != feature.serverInfo.id &&
                    (it.info.id.startsWith(input, ignoreCase = true) || it.info.name.startsWith(input, ignoreCase = true))
            }
            .sortedBy { it.info.id }
            .forEach { builder.suggest(it.info.id) }

        return builder.buildFuture()
    }

    private fun suggestKnownServers(
        context: CommandContext<CommandSourceStack>,
        builder: SuggestionsBuilder
    ): CompletableFuture<Suggestions> {
        val feature = NexusPlugin.servers ?: return builder.buildFuture()
        val input = builder.remaining.lowercase()

        feature.getKnownServersSnapshot()
            .filter { it.info.id.startsWith(input, ignoreCase = true) || it.info.name.startsWith(input, ignoreCase = true) }
            .sortedBy { it.info.id }
            .forEach { builder.suggest(it.info.id) }

        return builder.buildFuture()
    }

    private fun suggestOfflineServers(
        context: CommandContext<CommandSourceStack>,
        builder: SuggestionsBuilder
    ): CompletableFuture<Suggestions> {
        val feature = NexusPlugin.servers ?: return builder.buildFuture()
        val input = builder.remaining.lowercase()

        feature.getKnownServersSnapshot()
            .filter { it.status == ServerHealthStatus.OFFLINE && it.info.id.startsWith(input, ignoreCase = true) }
            .sortedBy { it.info.id }
            .forEach { builder.suggest(it.info.id) }

        return builder.buildFuture()
    }

    private fun statusSortOrder(status: ServerHealthStatus): Int = when (status) {
        ServerHealthStatus.HEALTHY -> 0
        ServerHealthStatus.UNHEALTHY -> 1
        ServerHealthStatus.OFFLINE -> 2
    }

    private fun typeColor(type: ServerType) = when (type) {
        ServerType.CREATIVE -> AQUA
        ServerType.SURVIVAL -> GREEN
        ServerType.MINIGAMES -> GOLD
        ServerType.LOBBY -> LIGHT_PURPLE
        ServerType.OTHER -> GRAY
    }

    private fun formatDuration(millis: Long): String {
        val totalSeconds = (millis.coerceAtLeast(0L)) / 1000L
        val days = totalSeconds / 86_400L
        val hours = (totalSeconds % 86_400L) / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L

        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }
}
