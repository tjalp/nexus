package net.tjalp.nexus.command.argument

import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import io.papermc.paper.command.brigadier.MessageComponentSerializer
import io.papermc.paper.command.brigadier.argument.CustomArgumentType
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.minimessage.translation.Argument
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.feature.minigames.Minigame
import java.util.concurrent.CompletableFuture

object GameArgument : CustomArgumentType.Converted<Minigame, String> {

    private val ERROR_INVALID_GAME_ID: DynamicCommandExceptionType = DynamicCommandExceptionType { feature: Any? ->
        MessageComponentSerializer.message().serialize(translatable(
            "command.argument.unknown_game",
            Argument.string("game_id", feature.toString())
        ))
    }

    override fun convert(nativeType: String): Minigame {
        return NexusPlugin.minigames?.activeGames?.find { it.id.equals(nativeType, ignoreCase = true) }
            ?: throw ERROR_INVALID_GAME_ID.create(nativeType)
    }

    override fun getNativeType(): ArgumentType<String> = StringArgumentType.string()

    override fun <S : Any> listSuggestions(
        context: CommandContext<S>,
        builder: SuggestionsBuilder
    ): CompletableFuture<Suggestions> {
        NexusPlugin.minigames?.activeGames
            ?.map { it.id }
            ?.filter { it.startsWith(builder.remaining, ignoreCase = true) }
            ?.sorted()
            ?.forEach { builder.suggest(it) }

        return builder.buildFuture()
    }
}