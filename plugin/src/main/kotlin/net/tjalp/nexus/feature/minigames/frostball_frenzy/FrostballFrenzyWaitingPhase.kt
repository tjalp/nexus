package net.tjalp.nexus.feature.minigames.frostball_frenzy

import kotlinx.coroutines.launch
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.bossbar.BossBar.bossBar
import net.kyori.adventure.identity.Identity
import net.kyori.adventure.key.Key.key
import net.kyori.adventure.sound.Sound
import net.kyori.adventure.sound.Sound.sound
import net.kyori.adventure.text.Component.*
import net.kyori.adventure.text.format.NamedTextColor.*
import net.kyori.adventure.title.Title.Times.times
import net.kyori.adventure.title.Title.title
import net.tjalp.nexus.Constants.PRIMARY_COLOR
import net.tjalp.nexus.feature.minigames.Minigame
import net.tjalp.nexus.feature.minigames.MinigamePhase
import net.tjalp.nexus.feature.minigames.phase.TimerPhase
import net.tjalp.nexus.feature.minigames.phase.WaitingPhase
import net.tjalp.nexus.feature.minigames.prefix
import net.tjalp.nexus.util.SecondCountdownTimer
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.Snowman
import java.util.*
import kotlin.jvm.optionals.getOrDefault
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

class FrostballFrenzyWaitingPhase(override val minigame: Minigame) : WaitingPhase(minigame), TimerPhase {

    private val scheduler = minigame.scheduler.fork("phase/waiting")

    override var timer: SecondCountdownTimer = SecondCountdownTimer(scheduler, 30, onTick = { remaining ->
        updateBossBar(remaining)

        if (remaining <= 5L || remaining == 10L || remaining == 20L) {
            val titleText = text(remaining.toString(), PRIMARY_COLOR)
            val title = title(titleText, empty(), times(0.seconds.toJavaDuration(), 1.5.seconds.toJavaDuration(), 1.seconds.toJavaDuration()))

            minigame.showTitle(title)
            minigame.playSound(
                sound(key("block.note_block.bell"), Sound.Source.MASTER, .5f, 1f),
                Sound.Emitter.self()
            )
        }
    }) {
        // Solo check: If only 1 player is online/in-game and allowEntities is true, auto-spawn an AI Snowman bot
        if (minigame.playerParticipants.size == 1 && minigame.entityParticipants.isEmpty() && minigame.settings.allowEntities) {
            val player = minigame.playerParticipants.first()
            val spawnLoc = player.location.clone().add(player.location.direction.multiply(4.0))
            spawnLoc.y = player.location.y
            minigame.spawnEntityParticipant(spawnLoc, Snowman::class.java) { bot ->
                bot.customName(text("Frost Bot", PRIMARY_COLOR))
                bot.isCustomNameVisible = true
            }
        }

        minigame.scheduler.launch {
            minigame.enterNextPhase()
        }
    }

    private val bossBar = bossBar(empty(), 1f, BossBar.Color.WHITE, BossBar.Overlay.PROGRESS)

    override suspend fun start(previous: MinigamePhase?) {
        updateBossBar()
        super.start(previous)
    }

    override suspend fun onJoin(entity: Entity) {
        super.onJoin(entity)

        if (minigame.participants.size >= minigame.settings.minPlayers && !timer.isRunning) {
            minigame.participants.forEach { participant ->
                participant.sendMessage(
                    minigame.prefix(participant.get(Identity.LOCALE).getOrDefault(Locale.US)).append(
                        translatable("game.waiting.playercount.minimum.reached", PRIMARY_COLOR)
                    )
                )
            }
            timer.start()
        }

        if (entity is Player) {
            bossBar.addViewer(entity)
        }
        updateBossBar()
    }

    override fun onLeave(entity: Entity) {
        if (entity is Player) {
            bossBar.removeViewer(entity)
        }

        if (minigame.participants.size < minigame.settings.minPlayers && timer.isRunning) {
            minigame.participants.forEach { participant ->
                participant.sendMessage(
                    minigame.prefix(participant.get(Identity.LOCALE).get()).append(
                        translatable("game.waiting.playercount.minimum.under", RED)
                    )
                )
            }
            timer.pause()
            timer.reset()
        }

        updateBossBar()
        super.onLeave(entity)
    }

    private fun updateBossBar(remaining: Long = timer.remaining) {
        val progress = remaining.toDouble() / timer.initialTime.toDouble()
        val nameColor = if (timer.isRunning) WHITE else YELLOW
        val bossBarColor = if (timer.isRunning) BossBar.Color.WHITE else BossBar.Color.YELLOW
        val name = text().color(nameColor).content("⌚ ${remaining.seconds}")

        if (!timer.isRunning) {
            val current = minigame.participants.size
            val min = minigame.settings.minPlayers
            name.append(text(" | Waiting for players... ($current/$min)", nameColor))
        }

        bossBar.progress(progress.toFloat().coerceIn(0f, 1f))
        bossBar.name(name)
        bossBar.color(bossBarColor)
    }

    override fun dispose() {
        scheduler.dispose()
        super.dispose()
    }
}
