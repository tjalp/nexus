package net.tjalp.nexus.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.LongArgumentType
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
import io.papermc.paper.command.brigadier.MessageComponentSerializer
import io.papermc.paper.command.brigadier.argument.ArgumentTypes
import io.papermc.paper.command.brigadier.argument.resolvers.selector.EntitySelectorArgumentResolver
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component.*
import net.kyori.adventure.text.JoinConfiguration.commas
import net.kyori.adventure.text.event.HoverEvent.showText
import net.kyori.adventure.text.format.NamedTextColor.RED
import net.kyori.adventure.text.minimessage.translation.Argument
import net.tjalp.nexus.Constants.PRIMARY_COLOR
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.command.argument.GameArgument
import net.tjalp.nexus.feature.minigames.*
import net.tjalp.nexus.feature.minigames.phase.FinishablePhase
import net.tjalp.nexus.feature.minigames.phase.TimerPhase
import org.bukkit.entity.Player
import org.bukkit.entity.Snowman
import kotlin.time.Duration.Companion.seconds

object GameCommand {

    private val ERROR_NO_ACTIVE_PHASE = DynamicCommandExceptionType { gameId: Any? ->
        MessageComponentSerializer.message()
            .serialize(translatable("command.game.error.no_active_phase", RED, Argument.string("game_id", gameId.toString())))
    }

    private val ERROR_PHASE_NOT_FINISHABLE = DynamicCommandExceptionType { gameId: Any? ->
        MessageComponentSerializer.message()
            .serialize(translatable("command.game.error.not_finishable", RED, Argument.string("game_id", gameId.toString())))
    }

    private val ERROR_PHASE_HAS_NO_TIMER = DynamicCommandExceptionType { gameId: Any? ->
        MessageComponentSerializer.message()
            .serialize(translatable("command.game.error.no_timer", RED, Argument.string("game_id", gameId.toString())))
    }

    private val minigames
        get() = NexusPlugin.minigames ?: error("Minigames feature is not enabled")

    fun create(): LiteralCommandNode<CommandSourceStack> {
        val createNode = literal("create")

        for (type in MinigameType.entries) {
            createNode
                .then(literal(type.id)
                    .executes { context ->
                        val sender = context.source.sender
                        val host = if (sender is Player) MinigameHost.Player(sender.uniqueId) else MinigameHost.System
                        val game = minigames.createGame(type, host)

                        sender.sendMessage(translatable(
                            "command.game.created",
                            Argument.component("type", type.friendlyName),
                            Argument.string("game_id", game.id)
                        ))

                        return@executes Command.SINGLE_SUCCESS
                    })
        }

        return literal("game")
            .requires { NexusPlugin.minigames != null && it.sender.hasPermission("nexus.command.game") }
            .then(createNode)
            .then(literal("next")
                .then(argument("id", GameArgument)
                    .executes { context ->
                        val game = context.getArgument("id", Minigame::class.java)

                        NexusPlugin.scheduler.launch {
                            game.enterNextPhase()
                            context.source.sender.sendMessage(translatable(
                                "command.game.next",
                                Argument.string("game_id", game.id)
                            ))
                        }

                        return@executes Command.SINGLE_SUCCESS
                    }))
            .then(literal("end")
                .then(argument("id", GameArgument)
                    .executes { context ->
                        val game = context.getArgument("id", Minigame::class.java)

                        minigames.endGame(game)
                        context.source.sender.sendMessage(translatable(
                            "command.game.ended",
                            Argument.string("game_id", game.id)
                        ))

                        return@executes Command.SINGLE_SUCCESS
                    }))
            .then(literal("join")
                .then(argument("id", GameArgument)
                    .then(argument("targets", ArgumentTypes.entities())
                        .executes { context ->
                            val game = context.getArgument("id", Minigame::class.java)
                            val resolver = context.getArgument("targets", EntitySelectorArgumentResolver::class.java)
                            val entities = resolver.resolve(context.source)

                            game.scheduler.launch {
                                val joined = entities.map { entity ->
                                    async {
                                        when (val result = game.join(entity)) {
                                            is JoinResult.Success -> true
                                            is JoinResult.Failure -> {
                                                val msg = result.message ?: "Unknown reason (${result.reason})"
                                                context.source.sender.sendMessage(
                                                    translatable(
                                                        "command.game.join.failed",
                                                        RED,
                                                        Argument.string("entity", entity.name),
                                                        Argument.string("game_id", game.id),
                                                        Argument.string("reason", msg)
                                                    )
                                                )
                                                false
                                            }
                                        }
                                    }
                                }.awaitAll()

                                context.source.sender.sendMessage(translatable(
                                    "command.game.joined",
                                    Argument.string("count", joined.count { it }.toString()),
                                    Argument.string("game_id", game.id)
                                ))
                            }

                            return@executes Command.SINGLE_SUCCESS
                        })))
            .then(literal("leave")
                .then(argument("targets", ArgumentTypes.entities())
                    .executes { context ->
                        val resolver = context.getArgument("targets", EntitySelectorArgumentResolver::class.java)
                        val entities = resolver.resolve(context.source)

                        entities.forEach { entity ->
                            val game = entity.currentMinigame ?: return@forEach
                            game.leave(entity)
                        }

                        context.source.sender.sendMessage(translatable(
                            "command.game.left",
                            Argument.string("count", entities.size.toString())
                        ))

                        return@executes Command.SINGLE_SUCCESS
                    }))
            .then(literal("addbot")
                .then(argument("id", GameArgument)
                    .executes { context ->
                        val game = context.getArgument("id", Minigame::class.java)
                        val player = context.source.sender as? Player
                        val spawnLoc = player?.location?.clone()?.add(player.location.direction.multiply(3.0))
                            ?: player?.location ?: NexusPlugin.server.worlds.first().spawnLocation

                        val bot = game.spawnEntityParticipant(spawnLoc, Snowman::class.java) {
                            it.customName(text("Frost Bot", PRIMARY_COLOR))
                            it.isCustomNameVisible = true
                        }

                        context.source.sender.sendMessage(
                            text("Added AI bot participant (${bot.name}) to minigame ${game.id}", PRIMARY_COLOR)
                        )
                        return@executes Command.SINGLE_SUCCESS
                    }))
            .then(literal("timer")
                .then(argument("id", GameArgument)
                    .then(argument("remaining", LongArgumentType.longArg(0))
                        .executes { context ->
                            val game = context.getArgument("id", Minigame::class.java)
                            val remaining = context.getArgument("remaining", Long::class.java)
                            val phase = game.currentPhase ?: throw ERROR_NO_ACTIVE_PHASE.create(game.id)

                            if (phase !is TimerPhase) throw ERROR_PHASE_HAS_NO_TIMER.create(game.id)

                            val wasRunning = phase.timer.isRunning

                            phase.timer.pause()
                            phase.timer.remaining = remaining

                            if (wasRunning) phase.timer.start()

                            context.source.sender.sendMessage(translatable(
                                "command.game.timer.set",
                                Argument.string("game_id", game.id),
                                Argument.string("remaining", remaining.seconds.toString())
                            ))

                            return@executes Command.SINGLE_SUCCESS
                        })))
            .then(literal("info")
                .then(argument("id", GameArgument)
                    .executes { context ->
                        val game = context.getArgument("id", Minigame::class.java)
                        val participants = join(commas(true), game.participants.map { it.name() })

                        val phaseInfo = if (game.currentPhase != null) {
                            translatable(
                                "command.game.info.phase",
                                Argument.string("phase", game.currentPhase!!::class.simpleName.orEmpty())
                            )
                        } else translatable("command.game.info.no_phase")

                        context.source.sender.sendMessage(textOfChildren(
                            translatable("command.game.info.id", Argument.string("game_id", game.id)),
                            newline(), translatable("command.game.info.type").append(game.type.friendlyName),
                            newline(), translatable(
                                "command.game.info.participants",
                                Argument.string("count", game.participants.size.toString())
                            ).hoverEvent(showText(participants)),
                            newline(), phaseInfo
                        ))

                        return@executes Command.SINGLE_SUCCESS
                    }))
            .then(literal("finish")
                .then(argument("id", GameArgument)
                    .executes { context ->
                        val game = context.getArgument("id", Minigame::class.java)
                        val phase = game.currentPhase ?: throw ERROR_NO_ACTIVE_PHASE.create(game.id)

                        if (phase !is FinishablePhase) throw ERROR_PHASE_NOT_FINISHABLE.create(game.id)

                        NexusPlugin.scheduler.launch {
                            phase.finish()
                            context.source.sender.sendMessage(translatable(
                                "command.game.finished",
                                Argument.string("game_id", game.id)
                            ))
                        }

                        return@executes Command.SINGLE_SUCCESS
                    }))
            .then(literal("settings")
                .then(argument("id", GameArgument)
                    .executes { context ->
                        val game = context.getArgument("id", Minigame::class.java)
                        val settings = game.settings

                        context.source.sender.showDialog(settings.dialog())

                        return@executes Command.SINGLE_SUCCESS
                    }))
            .build()
    }
}