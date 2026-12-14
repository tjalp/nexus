package net.tjalp.nexus.feature.minigames.frostball_frenzy

import io.papermc.paper.dialog.Dialog
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.kyori.adventure.identity.Identity
import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.Component.translatable
import net.kyori.adventure.text.event.ClickCallback
import net.tjalp.nexus.Constants.PRIMARY_COLOR
import net.tjalp.nexus.feature.minigames.*

class FrostballFrenzyGame(
    feature: MinigamesFeature,
    id: String = List(6) {
        ('a'..'z') + ('A'..'Z') + ('0'..'9')
    }.flatten().shuffled().take(6).joinToString(""),
    host: MinigameHost = MinigameHost.System
) : Minigame(feature = feature, id = id, type = MinigameType.FROSTBALL_FRENZY, host = host) {

    override val settings: Settings = Settings()

    override val nextPhase: MinigamePhase
        get() = if (currentPhase == null || currentPhase is FrostballFrenzyFightPhase) {
            FrostballFrenzyWaitingPhase(this)
        } else {
            FrostballFrenzyFightPhase(this)
        }

    inner class Settings : MinigameSettings {
        private val dialogAction: DialogAction
            get() = DialogAction.customClick({ view, audience ->
                minPlayers = view.getFloat("minPlayers")!!.toInt()
                maxPlayers = view.getFloat("maxPlayers")!!.toInt()

                audience.sendActionBar(
                    text()
                        .color(PRIMARY_COLOR)
                        .append(type.formattedName.invoke(audience.get(Identity.LOCALE).get()))
                        .append(text(" settings have been updated"))
                )
            }, ClickCallback.Options.builder().build())

        override var maxPlayers: Int = 16
        override var minPlayers: Int = 2
        override var allowEntities: Boolean = true

        override fun dialog() = Dialog.create { builder ->
            builder.empty()
                .base(
                    DialogBase.builder(text("Frostball Frenzy Settings"))
                        .inputs(
                            listOf(
                                DialogInput.numberRange("minPlayers", text("Minimum Player Count"), 1f, 10f)
                                    .step(1f)
                                    .initial(minPlayers.toFloat().coerceIn(1f, 10f))
                                    .build(),
                                DialogInput.numberRange("maxPlayers", text("Maximum Player Count"), 1f, 100f)
                                    .step(1f)
                                    .initial(maxPlayers.toFloat().coerceIn(1f, 100f))
                                    .build()
                            )
                        )
                        .build()
                )
                .type(
                    DialogType.confirmation(
                        ActionButton.builder(translatable("gui.cancel")).build(),
                        ActionButton.builder(translatable("gui.done"))
                            .action(dialogAction)
                            .build()
                    )
                )
        }
    }
}
