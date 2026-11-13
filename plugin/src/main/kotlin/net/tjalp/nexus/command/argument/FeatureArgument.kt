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
import net.tjalp.nexus.Feature
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.feature.FeatureRegistry
import java.util.concurrent.CompletableFuture

object FeatureArgument : CustomArgumentType.Converted<Feature, String> {

    private val ERROR_INVALID_FEATURE: DynamicCommandExceptionType = DynamicCommandExceptionType { feature: Any? ->
        MessageComponentSerializer.message().serialize(translatable(
            "command.argument.unknown_feature",
            Argument.string("feature", feature.toString())
        ))
    }

    override fun convert(nativeType: String): Feature {
        val definition = FeatureRegistry.definitions.find { it.id.equals(nativeType, ignoreCase = true) }
            ?: throw ERROR_INVALID_FEATURE.create(nativeType)

        return NexusPlugin.features.getFeature(definition.featureClass)
            ?: throw ERROR_INVALID_FEATURE.create(nativeType)
    }

    override fun getNativeType(): ArgumentType<String> = StringArgumentType.string()

    override fun <S : Any> listSuggestions(
        context: CommandContext<S>,
        builder: SuggestionsBuilder
    ): CompletableFuture<Suggestions> {
        FeatureRegistry.definitions
            .map { it.id }
            .filter { it.startsWith(builder.remaining, ignoreCase = true) }
            .sorted()
            .forEach { builder.suggest(it) }

        return builder.buildFuture()
    }
}