package net.tjalp.nexus.feature

import net.tjalp.nexus.Feature
import net.tjalp.nexus.NexusPlugin
import net.tjalp.nexus.config.FeaturesConfig
import net.tjalp.nexus.feature.FeatureKeys.CHAT
import net.tjalp.nexus.feature.FeatureKeys.DISGUISES
import net.tjalp.nexus.feature.FeatureKeys.GAMERULES
import net.tjalp.nexus.feature.FeatureKeys.MINIGAMES
import net.tjalp.nexus.feature.FeatureKeys.NOTICES
import net.tjalp.nexus.feature.FeatureKeys.PARKOUR
import net.tjalp.nexus.feature.FeatureKeys.PHYSICAL_SPECTATOR
import net.tjalp.nexus.feature.FeatureKeys.PLAYER_LIST
import net.tjalp.nexus.feature.FeatureKeys.PUNISHMENTS
import net.tjalp.nexus.feature.FeatureKeys.SEASONS
import net.tjalp.nexus.feature.FeatureKeys.SERVERS
import net.tjalp.nexus.feature.FeatureKeys.TELEPORT_REQUESTS
import net.tjalp.nexus.feature.FeatureKeys.WAYPOINTS
import net.tjalp.nexus.feature.chat.ChatFeature
import net.tjalp.nexus.feature.disguises.DisguiseFeature
import net.tjalp.nexus.feature.gamerules.GameRulesFeature
import net.tjalp.nexus.feature.minigames.MinigamesFeature
import net.tjalp.nexus.feature.notices.NoticesFeature
import net.tjalp.nexus.feature.parkour.ParkourFeature
import net.tjalp.nexus.feature.physicalspectator.PhysicalSpectatorFeature
import net.tjalp.nexus.feature.playerlist.PlayerListFeature
import net.tjalp.nexus.feature.punishments.PunishmentsFeature
import net.tjalp.nexus.feature.seasons.SeasonsFeature
import net.tjalp.nexus.feature.servers.ServersFeature
import net.tjalp.nexus.feature.teleportrequests.TeleportRequestsFeature
import net.tjalp.nexus.feature.waypoints.WaypointsFeature
import kotlin.reflect.KClass

data class FeatureDefinition(
    val id: String,
    val featureClass: KClass<out Feature>,
    val create: () -> Feature,
    val shouldEnable: (FeaturesConfig) -> Boolean
)

object FeatureRegistry {
    val definitions = listOf(
        FeatureDefinition(
            CHAT,
            ChatFeature::class,
            { ChatFeature() },
            { it.chat.enable }
        ),
        FeatureDefinition(
            DISGUISES,
            DisguiseFeature::class,
            { DisguiseFeature() },
            { it.disguises.enable }
        ),
        FeatureDefinition(
            GAMERULES,
            GameRulesFeature::class,
            { GameRulesFeature() },
            { it.gamerules.enable }
        ),
        FeatureDefinition(
            MINIGAMES,
            MinigamesFeature::class,
            { MinigamesFeature() },
            { it.minigames.enable }
        ),
        FeatureDefinition(
            NOTICES,
            NoticesFeature::class,
            { NoticesFeature() },
            { it.notices.enable }
        ),
        FeatureDefinition(
            PHYSICAL_SPECTATOR,
            PhysicalSpectatorFeature::class,
            { PhysicalSpectatorFeature() },
            { it.physicalSpectator.enable }
        ),
        FeatureDefinition(
            PLAYER_LIST,
            PlayerListFeature::class,
            { PlayerListFeature() },
            { it.playerList.enable }
        ),
        FeatureDefinition(
            PUNISHMENTS,
            PunishmentsFeature::class,
            { PunishmentsFeature() },
            { it.punishments.enable }
        ),
        FeatureDefinition(
            SEASONS,
            SeasonsFeature::class,
            { SeasonsFeature() },
            { it.seasons.enable }
        ),
        FeatureDefinition(
            SERVERS,
            ServersFeature::class,
            { ServersFeature() },
            { it.servers.enable }
        ),
        FeatureDefinition(
            TELEPORT_REQUESTS,
            TeleportRequestsFeature::class,
            { TeleportRequestsFeature() },
            { it.teleportRequests.enable }
        ),
        FeatureDefinition(
            WAYPOINTS,
            WaypointsFeature::class,
            { WaypointsFeature() },
            { it.waypoints.enable }
        ),
        FeatureDefinition(
            PARKOUR,
            ParkourFeature::class,
            { ParkourFeature() },
            { it.parkour.enable }
        )
    )
}

/**
 * Get the feature instance for this definition, if it exists
 */
val FeatureDefinition.asFeature: Feature? get() = NexusPlugin.features.getFeature(this.featureClass)