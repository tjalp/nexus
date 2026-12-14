package net.tjalp.nexus.feature.minigames.phase

/**
 * Indicates that a minigame phase can be manually or automatically finished.
 */
interface FinishablePhase {

    /**
     * Finishes the phase, performing calculations and advancing the minigame.
     */
    suspend fun finish()
}
