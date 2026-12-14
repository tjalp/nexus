package net.tjalp.nexus.feature.minigames.phase

import net.tjalp.nexus.util.SecondCountdownTimer

/**
 * Represents a minigame phase with a countdown timer.
 */
interface TimerPhase {

    /**
     * The countdown timer for this phase.
     */
    val timer: SecondCountdownTimer
}
