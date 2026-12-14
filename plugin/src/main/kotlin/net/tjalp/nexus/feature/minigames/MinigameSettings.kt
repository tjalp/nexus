package net.tjalp.nexus.feature.minigames

import io.papermc.paper.dialog.Dialog

interface MinigameSettings {

    var maxPlayers: Int
    var minPlayers: Int
    var allowEntities: Boolean

    fun dialog(): Dialog
}
