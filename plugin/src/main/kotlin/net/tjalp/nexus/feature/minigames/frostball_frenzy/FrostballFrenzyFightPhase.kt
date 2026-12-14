package net.tjalp.nexus.feature.minigames.frostball_frenzy

import io.papermc.paper.scoreboard.numbers.NumberFormat.styled
import kotlinx.coroutines.launch
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.key.Key.key
import net.kyori.adventure.sound.Sound
import net.kyori.adventure.sound.Sound.sound
import net.kyori.adventure.text.Component.*
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor.RED
import net.kyori.adventure.text.format.NamedTextColor.WHITE
import net.kyori.adventure.text.format.Style.style
import net.kyori.adventure.text.format.TextColor.color
import net.kyori.adventure.text.format.TextDecoration.BOLD
import net.kyori.adventure.title.Title.Times.times
import net.kyori.adventure.title.Title.title
import net.tjalp.nexus.Constants.PRIMARY_COLOR
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.feature.minigames.Minigame
import net.tjalp.nexus.feature.minigames.MinigamePhase
import net.tjalp.nexus.feature.minigames.phase.FinishablePhase
import net.tjalp.nexus.feature.minigames.phase.TimerPhase
import net.tjalp.nexus.util.SecondCountdownTimer
import net.tjalp.nexus.util.miniMessage
import org.bukkit.Material
import org.bukkit.entity.*
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.ProjectileHitEvent
import org.bukkit.event.entity.ProjectileLaunchEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.scoreboard.Criteria
import org.bukkit.scoreboard.DisplaySlot
import org.bukkit.scoreboard.Objective
import org.bukkit.util.Vector
import java.util.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

class FrostballFrenzyFightPhase(override val minigame: Minigame) : MinigamePhase, FinishablePhase, TimerPhase, Listener {

    val scheduler = minigame.scheduler.fork("phase/fight")

    lateinit var snowballHitsObjective: Objective; private set

    override lateinit var timer: SecondCountdownTimer
    private lateinit var bossBar: BossBar

    override suspend fun start(previous: MinigamePhase?) {
        minigame.registerListener(this)
        snowballHitsObjective = minigame.scoreboard.registerNewObjective(
            "snowball_fight_hits",
            Criteria.DUMMY,
            null
        ).apply {
            displaySlot = DisplaySlot.SIDEBAR
            numberFormat(styled(style(PRIMARY_COLOR, BOLD)))
        }

        timer = SecondCountdownTimer(scheduler, 10.minutes.inWholeSeconds, onTick = ::onTimerTick) {
            scheduler.launch {
                finish()
            }
        }.also { it.start() }

        bossBar = BossBar.bossBar(
            text("⌚ ${timer.remaining.seconds}", WHITE),
            1f,
            BossBar.Color.WHITE,
            BossBar.Overlay.PROGRESS
        )

        var offset = 0f
        scheduler.repeat(interval = 1) {
            val title = miniMessage.deserialize("<bold><gradient:#D4F1F8:#71A6D1:$offset>FROSTBALL FRENZY")
            snowballHitsObjective.displayName(title)
            offset = ((offset + 1f + 0.02f) % 2f) - 1f
        }

        val initialTitleText = miniMessage.deserialize("<bold><gradient:#D4F1F8:#71A6D1>FIGHT!")
        val initialSubtitleText = text("Throw snowballs at your opponents to score hits!", color(0x71A6D1))
        val initialTitle = title(
            initialTitleText,
            initialSubtitleText,
            times(0.seconds.toJavaDuration(), 2.seconds.toJavaDuration(), 500.milliseconds.toJavaDuration())
        )
        minigame.showTitle(initialTitle)
        minigame.playSound(
            sound(key("item.goat_horn.sound.1"), Sound.Source.MASTER, 1f, 1f),
            Sound.Emitter.self()
        )

        // Setup existing participants
        minigame.participants.forEach { onJoin(it) }
    }

    override suspend fun onJoin(entity: Entity) {
        if (entity is Player) {
            bossBar.addViewer(entity)
            entity.inventory.setItem(0, ItemStack(Material.SNOWBALL, 16))
        }

        val score = snowballHitsObjective.getScoreFor(entity)
        if (!score.isScoreSet) score.score = 0

        if (entity is Mob) {
            NexusPlugin.server.mobGoals.addGoal(entity, -1, FrostballFrenzyGoal(entity))
        }
    }

    override fun onLeave(entity: Entity) {
        if (entity is Player) {
            bossBar.removeViewer(entity)
        }

        if (entity is Mob) {
            NexusPlugin.server.mobGoals.removeGoal(entity, FrostballFrenzyGoal.KEY)
        }
    }

    private fun onTimerTick(remainingSeconds: Long) {
        var progress = (remainingSeconds.toFloat() / timer.initialTime.toFloat()).coerceIn(0f, 1f)
        val nameText = text().content("⌚ ${remainingSeconds.seconds}").color(WHITE)
        val warningThreshold = 10

        if (remainingSeconds <= warningThreshold) {
            val isEven = remainingSeconds % 2 == 0L
            val bossBarColor = if (isEven) BossBar.Color.RED else BossBar.Color.WHITE
            val textColor = if (isEven) RED else WHITE

            progress = (remainingSeconds.toFloat() / warningThreshold.toFloat()).coerceIn(0f, 1f)
            bossBar.color(bossBarColor)
            bossBar.addFlag(BossBar.Flag.DARKEN_SCREEN)
            nameText.color(textColor)

            minigame.participants.forEach { player ->
                player.playSound(
                    sound(
                        key("block.note_block.cow_bell"),
                        Sound.Source.MASTER,
                        .5f,
                        if (isEven) 1.1f else .9f
                    ),
                    Sound.Emitter.self()
                )
            }
        } else {
            bossBar.color(BossBar.Color.WHITE)
            bossBar.removeFlag(BossBar.Flag.DARKEN_SCREEN)
        }

        bossBar.name(nameText)
        bossBar.progress(progress)
    }

    override suspend fun finish() {
        val scores = minigame.scoreboard.entries
            .filter { snowballHitsObjective.getScore(it).isScoreSet }
            .groupBy { snowballHitsObjective.getScore(it).score }

        val highestScore = scores.maxByOrNull { it.key }
        val winnerNames = highestScore?.value?.map { entry ->
            val entity = try {
                UUID.fromString(entry).let { NexusPlugin.server.getEntity(it) }
            } catch (e: IllegalArgumentException) {
                NexusPlugin.server.getPlayerExact(entry)
            }
            entity?.name() ?: text(entry)
        } ?: listOf(text("No one"))

        val winnersComponent = join(
            JoinConfiguration.builder()
                .separator(text(", "))
                .lastSeparator(text(" and "))
                .parentStyle(style(color(0x71A6D1))),
            winnerNames.map { it.colorIfAbsent(WHITE) }
        )
        val titleText = miniMessage.deserialize("<bold><gradient:#D4F1F8:#71A6D1>FIGHT OVER!")
        val subtitle = text().color(color(0x71A6D1)).append(winnersComponent)
            .append(text(" win${if (winnerNames.size == 1) "s" else ""} the snowball fight!")).build()
        val times = times(0.seconds.toJavaDuration(), 4.seconds.toJavaDuration(), 1.seconds.toJavaDuration())
        val finishedTitle = title(titleText, subtitle, times)

        minigame.participants.forEach {
            it.showTitle(finishedTitle)
            it.playSound(sound(key("block.note_block.bit"), Sound.Source.MASTER, 1f, 1f), Sound.Emitter.self())
        }

        minigame.scheduler.launch {
            minigame.enterNextPhase()
        }
    }

    override fun dispose() {
        if (this::snowballHitsObjective.isInitialized) snowballHitsObjective.unregister()
        scheduler.dispose()
    }

    @EventHandler
    fun onProjectileLaunch(event: ProjectileLaunchEvent) {
        val projectile = event.entity
        val shooter = projectile.shooter as? Entity ?: return

        if (projectile.type != EntityType.SNOWBALL || !minigame.isParticipant(shooter)) return

        if (shooter is Player) {
            shooter.setCooldown(Material.SNOWBALL, 6)
            scheduler.delay(1) {
                if (minigame.isParticipant(shooter) && !shooter.inventory.contains(Material.SNOWBALL)) {
                    shooter.inventory.setItem(0, ItemStack(Material.SNOWBALL, 16))
                }
            }
        }
    }

    @EventHandler
    fun onProjectileHit(event: ProjectileHitEvent) {
        val projectile = event.entity
        val shooter = projectile.shooter as? Entity ?: return
        val hitEntity = event.hitEntity ?: return

        if (projectile.type != EntityType.SNOWBALL) return
        if (!minigame.isParticipant(shooter) || !minigame.isParticipant(hitEntity)) return
        if (shooter == hitEntity) return

        // Score point for shooter
        val score = snowballHitsObjective.getScoreFor(shooter)
        score.score += 1

        // Knockback hit entity
        val knockbackVector = projectile.velocity.clone().normalize().multiply(0.4).setY(0.25)
        hitEntity.velocity = knockbackVector

        hitEntity.world.playSound(
            sound(key("entity.snowball.throw"), Sound.Source.NEUTRAL, 1f, 1.5f),
            hitEntity
        )
    }
}
