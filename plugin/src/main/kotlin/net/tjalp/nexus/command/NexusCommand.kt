package net.tjalp.nexus.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.advancement.AdvancementDisplay
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
import io.papermc.paper.command.brigadier.MessageComponentSerializer
import kotlinx.coroutines.isActive
import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor.*
import net.kyori.adventure.text.minimessage.translation.Argument
import net.tjalp.nexus.Constants.PRIMARY_COLOR
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.command.argument.FeatureDefinitionArgument
import net.tjalp.nexus.feature.FeatureDefinition
import net.tjalp.nexus.lang.Lang
import net.tjalp.nexus.scheduler.Scheduler
import net.tjalp.nexus.util.AdvancementMessage
import org.bukkit.entity.Player

object NexusCommand {

    private val ERROR_FEATURE_ALREADY_IN_STATE = SimpleCommandExceptionType(
        MessageComponentSerializer.message().serialize(
            translatable("nexus.command.feature.error.already_in_state")
        )
    )

    fun create(): LiteralCommandNode<CommandSourceStack> {
        val featureNode = literal("feature")

        featureNode
            .then(argument("feature", FeatureDefinitionArgument)
                .then(literal("enable")
                    .executes { context ->
                        val definition = context.getArgument("feature", FeatureDefinition::class.java)
                        val feature = NexusPlugin.features.getFeature(definition.featureClass)

                        if (feature?.isEnabled == true) throw ERROR_FEATURE_ALREADY_IN_STATE.create()

                        NexusPlugin.features.enableFeature(definition)

                        context.source.sender.server.onlinePlayers.forEach { it.updateCommands() }
                        context.source.sender.sendMessage(translatable(
                            "nexus.command.feature.enabled",
                            Argument.string("feature", definition.id)
                        ))

                        return@executes Command.SINGLE_SUCCESS
                    })
                .then(literal("disable")
                    .executes { context ->
                        val definition = context.getArgument("feature", FeatureDefinition::class.java)
                        val feature = NexusPlugin.features.getFeature(definition.featureClass)
                            ?: throw ERROR_FEATURE_ALREADY_IN_STATE.create()

                        feature.dispose()

                        context.source.sender.server.onlinePlayers.forEach { it.updateCommands() }
                        context.source.sender.sendMessage(translatable(
                            "nexus.command.feature.disabled",
                            Argument.string("feature", feature.id)
                        ))

                        return@executes Command.SINGLE_SUCCESS
                    })
                .then(literal("reload")
                    .executes { context ->
                        val definition = context.getArgument("feature", FeatureDefinition::class.java)
                        val feature = NexusPlugin.features.getFeature(definition.featureClass)

                        feature?.dispose()

                        NexusPlugin.features.enableFeature(definition)

                        context.source.sender.server.onlinePlayers.forEach { it.updateCommands() }
                        context.source.sender.sendMessage(translatable(
                            "nexus.command.feature.reloaded",
                            Argument.string("feature", definition.id)
                        ))

                        return@executes Command.SINGLE_SUCCESS
                    }))

        return literal("nexus")
            .requires(Commands.restricted { source -> source.sender.hasPermission("nexus.command.nexus") })
            .then(literal("reload")
                .executes { context ->
                    NexusPlugin.reloadConfiguration()
                    Lang.reload()
                    NexusPlugin.features.disposeAll()
                    NexusPlugin.features.enableFeatures()
                    context.source.sender.server.onlinePlayers.forEach { it.updateCommands() }
                    context.source.sender.sendMessage(translatable("nexus.command.reload"))
                    return@executes Command.SINGLE_SUCCESS
                })
            .then(literal("schedulers")
                .executes(::listSchedulers))
            .then(featureNode)
            .then(literal("test")
                .executes { context ->
                    context.source.sender.sendMessage("test 1")
                    AdvancementMessage(
                        text("Title"),
                        text("Description"),
                        frame = AdvancementDisplay.Frame.GOAL
                    )
                        .toast(context.source.executor as? Player ?: return@executes Command.SINGLE_SUCCESS)
                    context.source.sender.sendMessage("test 2")
                    return@executes Command.SINGLE_SUCCESS
                })
            .build()
    }

    private fun listSchedulers(context: CommandContext<CommandSourceStack>): Int {
        fun constructComponent(
            builder: TextComponent.Builder,
            scheduler: Scheduler,
            indent: Int,
            isLast: Boolean,
            activeLines: Set<Int> = emptySet()
        ) {
            val prefix = if (indent == 0) "" else {
                val parts = mutableListOf<String>()
                var currentIndent = 0
                while (currentIndent <= indent - 3) {
                    if (currentIndent / 3 in activeLines) parts.add( "│ ")
                    currentIndent += 3
                }
                val connector = if (isLast) "└ " else "├ "
                parts.add(connector)
                parts.joinToString("")
            }

            val color = if (scheduler.isActive) PRIMARY_COLOR else RED
            val line = text().append(text(prefix, DARK_GRAY), text(scheduler.id, color))

            if (!scheduler.isActive) {
                line.append(text(" (inactive)", DARK_RED))
            }

            if (indent != 0) builder.appendNewline()
            builder.append(line)

            val children = scheduler.children
            val nextActiveLines = activeLines.toMutableSet()
            if (!isLast) nextActiveLines.add(indent / 3)

            children.forEachIndexed { index, child ->
                val isLastChild = index == children.size - 1
                val nextIndent = indent + 3
                constructComponent(builder, child, nextIndent, isLastChild, nextActiveLines)
            }
        }

        val builder = text()
        constructComponent(builder, NexusPlugin.scheduler, 0, true)
        context.source.sender.sendMessage(builder)

        return Command.SINGLE_SUCCESS
    }
}