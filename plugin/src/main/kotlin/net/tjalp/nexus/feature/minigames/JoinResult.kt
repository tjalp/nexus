package net.tjalp.nexus.feature.minigames

/**
 * Reasons for failure when attempting to join a minigame.
 */
enum class JoinFailureReason {
    OUT_OF_BOUNDS,
    WRONG_PHASE,
    GAME_FULL,
    ALREADY_IN_GAME,
    SAVE_FAILED,
    REQUIRES_EMPTY_INVENTORY,
    REQUIRES_EMPTY_SLOT,
    WRONG_ENTITY_TYPE,
    UNKNOWN
}

/**
 * Result of an attempt to join a minigame.
 */
sealed class JoinResult {
    data object Success : JoinResult()
    data class Failure(val reason: JoinFailureReason, val message: String? = null) : JoinResult()
}
