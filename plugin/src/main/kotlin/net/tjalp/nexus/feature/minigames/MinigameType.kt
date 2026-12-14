package net.tjalp.nexus.feature.minigames

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText
import net.tjalp.nexus.util.miniMessage
import net.tjalp.nexus.util.translate
import java.util.*

/**
 * Types of minigames available in the Nexus system.
 */
enum class MinigameType(
    val id: String,
    val friendlyName: Component,
    val formattedName: (Locale) -> Component = { friendlyName }
) {
    FROSTBALL_FRENZY(
        "frostball_frenzy",
        translatable("game.frostball_frenzy.name"),
        { locale ->
            val plain = plainText().serialize(translatable("game.frostball_frenzy.name").translate(locale))
            miniMessage.deserialize("<gradient:#D4F1F8:#71A6D1>$plain")
        }
    );

    companion object {
        fun byId(id: String): MinigameType? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true) }
    }
}
