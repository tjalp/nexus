package net.tjalp.nexus.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
import io.papermc.paper.command.brigadier.argument.ArgumentTypes
import io.papermc.paper.command.brigadier.argument.resolvers.selector.EntitySelectorArgumentResolver
import io.papermc.paper.registry.RegistryKey
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.minimessage.translation.Argument
import net.tjalp.nexus.NexusPlugin
import org.bukkit.entity.EntityType

object DisguiseCommand {

    fun create(): LiteralCommandNode<CommandSourceStack> {
        return literal("disguise")
            .requires { NexusPlugin.disguises != null && it.sender.hasPermission("nexus.command.disguise") }
            .then(literal("set")
                .then(argument("targets", ArgumentTypes.entities())
                    .then(argument("entity", ArgumentTypes.resource(RegistryKey.ENTITY_TYPE))
                        .executes { context ->
                            val targetResolver = context.getArgument("targets", EntitySelectorArgumentResolver::class.java)
                            val targets = targetResolver.resolve(context.source)
                            val entityType = context.getArgument("entity", EntityType::class.java)

                            for (target in targets) {
                                NexusPlugin.disguises?.provider?.disguise(target, entityType)
                            }

                            context.source.sender.sendMessage(translatable(
                                "command.disguise.set",
                                Argument.string("count", targets.size.toString()),
                                Argument.string("entity", entityType.name)
                            ))

                            return@executes Command.SINGLE_SUCCESS
                        })))
            .then(literal("reset")
                .then(argument("targets", ArgumentTypes.entities())
                    .executes { context ->
                        val targetResolver = context.getArgument("targets", EntitySelectorArgumentResolver::class.java)
                        val targets = targetResolver.resolve(context.source)

                        for (target in targets) {
                            NexusPlugin.disguises?.provider?.undisguise(target)
                        }

                        context.source.sender.sendMessage(translatable(
                            "command.disguise.reset",
                            Argument.string("count", targets.size.toString())
                        ))

                        return@executes Command.SINGLE_SUCCESS
                    }))
            .then(literal("query")
                .then(argument("target", ArgumentTypes.entity())
                    .executes { context ->
                        val targetResolver = context.getArgument("target", EntitySelectorArgumentResolver::class.java)
                        val target = targetResolver.resolve(context.source).firstOrNull() ?: run {
                            context.source.sender.sendMessage(translatable("command.disguise.query.not_found"))
                            return@executes Command.SINGLE_SUCCESS
                        }
                        val disguise = NexusPlugin.disguises?.provider?.getDisguise(target)

                        if (disguise != null) {
                            context.source.sender.sendMessage(translatable(
                                "command.disguise.query.disguised",
                                Argument.string("entity", disguise.name)
                            ))
                        } else {
                            context.source.sender.sendMessage(translatable("command.disguise.query.not_disguised"))
                        }

                        return@executes Command.SINGLE_SUCCESS
                    }))
            .build()
    }
}