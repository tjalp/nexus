package net.tjalp.nexus.feature.minigames.state

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.tjalp.nexus.NexusPlugin
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Registry
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.*
import java.util.concurrent.ConcurrentHashMap

class PlayerStateController(dataPath: Path) {

    private val backupDir: Path = dataPath.resolve("data").resolve("minigame_backups")
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private val memorySnapshots = ConcurrentHashMap<UUID, PlayerStateSnapshot>()

    init {
        try {
            Files.createDirectories(backupDir)
        } catch (e: Exception) {
            NexusPlugin.logger.warning("Failed to create minigame backup directory: ${e.message}")
        }
    }

    fun saveAndPrepare(player: Player, gameId: String): Boolean {
        return try {
            val snapshot = captureSnapshot(player, gameId)
            writeSnapshotToDisk(snapshot)
            memorySnapshots[player.uniqueId] = snapshot

            // Clear survival state and prepare for minigame
            player.inventory.clear()
            player.activePotionEffects.forEach { player.removePotionEffect(it.type) }
            player.gameMode = GameMode.ADVENTURE
            val maxHp = player.getAttribute(Attribute.MAX_HEALTH)?.value ?: 20.0
            player.health = maxHp
            player.foodLevel = 20
            player.saturation = 5.0f
            player.exhaustion = 0.0f
            player.fireTicks = 0
            true
        } catch (e: Exception) {
            NexusPlugin.logger.severe("Failed to save state snapshot for player ${player.name} (${player.uniqueId}): ${e.message}")
            false
        }
    }

    fun restorePlayerState(player: Player): Boolean {
        val snapshot = memorySnapshots.remove(player.uniqueId) ?: readSnapshotFromDisk(player.uniqueId)
        if (snapshot == null) return false

        return try {
            applySnapshot(player, snapshot)
            deleteSnapshotFromDisk(player.uniqueId)
            true
        } catch (e: Exception) {
            NexusPlugin.logger.severe("Failed to restore state snapshot for player ${player.name} (${player.uniqueId}): ${e.message}")
            false
        }
    }

    fun hasPendingBackup(uuid: UUID): Boolean {
        return memorySnapshots.containsKey(uuid) || Files.exists(backupDir.resolve("$uuid.json"))
    }

    fun restorePendingBackup(player: Player): Boolean {
        if (!hasPendingBackup(player.uniqueId)) return false
        NexusPlugin.logger.info("Found pending minigame backup for ${player.name} (${player.uniqueId}). Restoring survival state...")
        return restorePlayerState(player)
    }

    fun restoreAllActive() {
        memorySnapshots.keys.forEach { uuid ->
            val player = Bukkit.getPlayer(uuid)
            if (player != null && player.isOnline) {
                restorePlayerState(player)
            }
        }
    }

    private fun captureSnapshot(player: Player, gameId: String): PlayerStateSnapshot {
        val encoder = Base64.getEncoder()

        val invBytes = player.inventory.storageContents.map { item ->
            item?.let { encoder.encodeToString(it.serializeAsBytes()) } ?: ""
        }
        val armorBytes = player.inventory.armorContents.map { item ->
            item?.let { encoder.encodeToString(it.serializeAsBytes()) } ?: ""
        }
        val extraBytes = player.inventory.extraContents.map { item ->
            item?.let { encoder.encodeToString(it.serializeAsBytes()) } ?: ""
        }

        val potionEffects = player.activePotionEffects.map { effect ->
            SavedPotionEffect(
                type = effect.type.key.asString(),
                duration = effect.duration,
                amplifier = effect.amplifier,
                ambient = effect.isAmbient,
                particles = effect.hasParticles(),
                icon = effect.hasIcon()
            )
        }

        val loc = player.location
        val savedLoc = SavedLocation(
            worldName = loc.world.name,
            x = loc.x,
            y = loc.y,
            z = loc.z,
            yaw = loc.yaw,
            pitch = loc.pitch
        )

        return PlayerStateSnapshot(
            uuid = player.uniqueId.toString(),
            gameId = gameId,
            timestamp = System.currentTimeMillis(),
            inventory = invBytes,
            armor = armorBytes,
            extra = extraBytes,
            health = player.health,
            maxHealth = player.getAttribute(Attribute.MAX_HEALTH)?.value ?: 20.0,
            foodLevel = player.foodLevel,
            saturation = player.saturation,
            exhaustion = player.exhaustion,
            totalExperience = player.totalExperience,
            level = player.level,
            exp = player.exp,
            gameMode = player.gameMode.name,
            allowFlight = player.allowFlight,
            isFlying = player.isFlying,
            walkSpeed = player.walkSpeed,
            flySpeed = player.flySpeed,
            fireTicks = player.fireTicks,
            remainingAir = player.remainingAir,
            potionEffects = potionEffects,
            returnLocation = savedLoc
        )
    }

    private fun applySnapshot(player: Player, snapshot: PlayerStateSnapshot) {
        val decoder = Base64.getDecoder()

        val storageItems = snapshot.inventory.map { str ->
            if (str.isNotEmpty()) ItemStack.deserializeBytes(decoder.decode(str)) else null
        }.toTypedArray()
        player.inventory.storageContents = storageItems

        val armorItems = snapshot.armor.map { str ->
            if (str.isNotEmpty()) ItemStack.deserializeBytes(decoder.decode(str)) else null
        }.toTypedArray()
        player.inventory.armorContents = armorItems

        val extraItems = snapshot.extra.map { str ->
            if (str.isNotEmpty()) ItemStack.deserializeBytes(decoder.decode(str)) else null
        }.toTypedArray()
        player.inventory.extraContents = extraItems

        // Restore vitals
        player.getAttribute(Attribute.MAX_HEALTH)?.baseValue = snapshot.maxHealth
        player.health = snapshot.health.coerceIn(0.1, snapshot.maxHealth)
        player.foodLevel = snapshot.foodLevel
        player.saturation = snapshot.saturation
        player.exhaustion = snapshot.exhaustion

        // Restore exp
        player.totalExperience = snapshot.totalExperience
        player.level = snapshot.level
        player.exp = snapshot.exp

        // Restore movement and flight
        player.gameMode = try { GameMode.valueOf(snapshot.gameMode) } catch (e: Exception) { GameMode.SURVIVAL }
        player.allowFlight = snapshot.allowFlight
        player.isFlying = snapshot.isFlying
        player.walkSpeed = snapshot.walkSpeed
        player.flySpeed = snapshot.flySpeed
        player.fireTicks = snapshot.fireTicks
        player.remainingAir = snapshot.remainingAir

        // Restore potion effects
        player.activePotionEffects.forEach { player.removePotionEffect(it.type) }
        snapshot.potionEffects.forEach { savedEffect ->
            val key = NamespacedKey.fromString(savedEffect.type)
            val type = if (key != null) {
                Registry.POTION_EFFECT_TYPE.get(key) ?: PotionEffectType.getByKey(key)
            } else null

            if (type != null) {
                player.addPotionEffect(
                    PotionEffect(
                        type,
                        savedEffect.duration,
                        savedEffect.amplifier,
                        savedEffect.ambient,
                        savedEffect.particles,
                        savedEffect.icon
                    )
                )
            }
        }

        // Restore location
        val world = Bukkit.getWorld(snapshot.returnLocation.worldName)
        if (world != null) {
            val returnLoc = Location(
                world,
                snapshot.returnLocation.x,
                snapshot.returnLocation.y,
                snapshot.returnLocation.z,
                snapshot.returnLocation.yaw,
                snapshot.returnLocation.pitch
            )
            player.teleport(returnLoc)
        }
    }

    private fun writeSnapshotToDisk(snapshot: PlayerStateSnapshot) {
        val targetPath = backupDir.resolve("${snapshot.uuid}.json")
        val tempPath = backupDir.resolve("${snapshot.uuid}.tmp")
        val serialized = json.encodeToString(snapshot)

        Files.writeString(tempPath, serialized)
        Files.move(tempPath, targetPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun readSnapshotFromDisk(uuid: UUID): PlayerStateSnapshot? {
        val path = backupDir.resolve("$uuid.json")
        if (!Files.exists(path)) return null
        return try {
            val content = Files.readString(path)
            json.decodeFromString<PlayerStateSnapshot>(content)
        } catch (e: Exception) {
            NexusPlugin.logger.severe("Failed to read backup from disk for $uuid: ${e.message}")
            null
        }
    }

    private fun deleteSnapshotFromDisk(uuid: UUID) {
        val path = backupDir.resolve("$uuid.json")
        try {
            Files.deleteIfExists(path)
        } catch (e: Exception) {
            NexusPlugin.logger.warning("Failed to delete backup file for $uuid: ${e.message}")
        }
    }
}
