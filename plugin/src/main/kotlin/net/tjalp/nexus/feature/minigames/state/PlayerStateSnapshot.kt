package net.tjalp.nexus.feature.minigames.state

import kotlinx.serialization.Serializable

@Serializable
data class SavedPotionEffect(
    val type: String,
    val duration: Int,
    val amplifier: Int,
    val ambient: Boolean = false,
    val particles: Boolean = true,
    val icon: Boolean = true
)

@Serializable
data class SavedLocation(
    val worldName: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val yaw: Float,
    val pitch: Float
)

@Serializable
data class PlayerStateSnapshot(
    val uuid: String,
    val gameId: String,
    val timestamp: Long,
    val inventory: List<String>,
    val armor: List<String>,
    val extra: List<String>,
    val health: Double,
    val maxHealth: Double,
    val foodLevel: Int,
    val saturation: Float,
    val exhaustion: Float,
    val totalExperience: Int,
    val level: Int,
    val exp: Float,
    val gameMode: String,
    val allowFlight: Boolean,
    val isFlying: Boolean,
    val walkSpeed: Float,
    val flySpeed: Float,
    val fireTicks: Int,
    val remainingAir: Int,
    val potionEffects: List<SavedPotionEffect>,
    val returnLocation: SavedLocation
)
