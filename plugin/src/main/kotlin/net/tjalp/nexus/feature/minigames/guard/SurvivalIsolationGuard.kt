package net.tjalp.nexus.feature.minigames.guard

import net.tjalp.nexus.feature.minigames.MinigamesFeature
import net.tjalp.nexus.feature.minigames.currentMinigame
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerDropItemEvent

class SurvivalIsolationGuard(private val feature: MinigamesFeature) : Listener {

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockBreak(event: BlockBreakEvent) {
        if (event.player.currentMinigame != null) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockPlace(event: BlockPlaceEvent) {
        if (event.player.currentMinigame != null) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onItemDrop(event: PlayerDropItemEvent) {
        if (event.player.currentMinigame != null) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onItemPickup(event: EntityPickupItemEvent) {
        if (event.entity.currentMinigame != null) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInventoryOpen(event: InventoryOpenEvent) {
        val player = event.player as? Player ?: return
        if (player.currentMinigame == null) return

        val type = event.inventory.type
        val blockedTypes = setOf(
            InventoryType.CHEST,
            InventoryType.BARREL,
            InventoryType.SHULKER_BOX,
            InventoryType.ENDER_CHEST,
            InventoryType.FURNACE,
            InventoryType.BLAST_FURNACE,
            InventoryType.SMOKER,
            InventoryType.DISPENSER,
            InventoryType.DROPPER,
            InventoryType.HOPPER,
            InventoryType.WORKBENCH,
            InventoryType.ANVIL,
            InventoryType.SMITHING,
            InventoryType.ENCHANTING,
            InventoryType.BREWING,
            InventoryType.BEACON,
            InventoryType.LOOM,
            InventoryType.CARTOGRAPHY,
            InventoryType.GRINDSTONE,
            InventoryType.STONECUTTER
        )

        if (type in blockedTypes) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onEntityDamageByEntity(event: EntityDamageByEntityEvent) {
        val victim = event.entity
        val attacker = resolveAttacker(event.damager) ?: return

        val victimGame = victim.currentMinigame
        val attackerGame = attacker.currentMinigame

        // Attacker is in game, victim is not -> prevent griefing bystanders
        if (attackerGame != null && victimGame == null) {
            event.isCancelled = true
            return
        }

        // Victim is in game, attacker is not -> prevent bystanders interfering
        if (victimGame != null && attackerGame == null) {
            event.isCancelled = true
            return
        }

        // Both in games, but different games -> prevent cross-game interference
        if (victimGame != null && attackerGame != null && victimGame != attackerGame) {
            event.isCancelled = true
            return
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onLethalDamage(event: EntityDamageEvent) {
        val player = event.entity as? Player ?: return
        if (player.currentMinigame == null) return

        // Intercept lethal damage inside minigames so players never trigger vanilla death drops
        if (player.health - event.finalDamage <= 0.0) {
            event.isCancelled = true
            player.health = 1.0
        }
    }

    private fun resolveAttacker(damager: Entity): Entity? {
        if (damager is Projectile) {
            return damager.shooter as? Entity
        }
        return damager
    }
}
