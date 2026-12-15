package net.tjalp.nexus.config

import org.geysermc.configurate.yaml.NodeStyle
import org.geysermc.configurate.yaml.YamlConfigurationLoader
import org.spongepowered.configurate.kotlin.extensions.get
import org.spongepowered.configurate.kotlin.extensions.set
import org.spongepowered.configurate.kotlin.objectMapperFactory
import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.objectmapping.meta.Setting
import java.nio.file.Path

@ConfigSerializable
data class NexusConfig(
    val database: DatabaseConfig,
    val redis: RedisConfig,
    val features: FeaturesConfig
) {

    companion object {

        fun loader(dataPath: Path): YamlConfigurationLoader = YamlConfigurationLoader.builder()
            .path(dataPath.resolve("config.yml"))
            .nodeStyle(NodeStyle.BLOCK)
            .indent(2)
            .defaultOptions { options ->
                options.serializers { builder ->
                    builder.registerAnnotatedObjects(objectMapperFactory())
                }
            }
            .build()

        /**
         * Reloads the configuration from disk.
         *
         * @param dataPath The path to the plugin's data folder.
         * @return The reloaded configuration.
         */
        fun reload(dataPath: Path): NexusConfig {
            val loader = loader(dataPath)
            val rootNode = loader.load()
            val configuration = rootNode.get<NexusConfig>() ?: error("Failed to load configuration")

            rootNode.set(NexusConfig::class, configuration)
            loader.save(rootNode)

            return configuration
        }
    }
}

@ConfigSerializable
data class DatabaseConfig(
    val url: String = "jdbc:postgresql://localhost:5432/postgres",
    val driver: String = "org.postgresql.Driver",
    val user: String = "postgres",
    val password: String = "postgres",
)

@ConfigSerializable
data class RedisConfig(
    val host: String = "localhost",
    val port: Int = 6379,
    val password: String = "",
)

@ConfigSerializable
data class FeaturesConfig(
    val chat: ChatConfig,
    val disguises: DisguisesConfig,
    val gamerules: GameRulesConfig,
    val minigames: MinigamesConfig = MinigamesConfig(),
    val notices: NoticesConfig,
    @Setting("physical_spectator") val physicalSpectator: PhysicalSpectatorConfig,
    @Setting("player_list") val playerList: PlayerListConfig,
    val punishments: PunishmentsConfig,
    val seasons: SeasonsConfig,
    val servers: ServersConfig,
    @Setting("teleport_requests") val teleportRequests: TeleportRequestsConfig,
    val waypoints: WaypointsConfig,
    val parkour: ParkourConfig
) {
    val games: MinigamesConfig get() = minigames
}

@ConfigSerializable
data class ChatConfig(
    val enable: Boolean = true,
    val modifySystemChatMessageStyle: Boolean = true,
    val defaultNameColorIsWaypointColor: Boolean = true,
    val defaultChatColorIsWaypointColor: Boolean = true,
    val format: String = "<<name>> <message>",
    val joinMessage: String = "<message>",
    val quitMessage: String = "<message>",
    val deathMessage: String = "<message>"
)

@ConfigSerializable
data class DisguisesConfig(
    val enable: Boolean = true
)

@ConfigSerializable
data class GameRulesConfig(
    val enable: Boolean = true,
    val creeperGrieving: Boolean = true,
    val cropTrampling: Boolean = true,
    val endermanGrieving: Boolean = true,
    val ghastGrieving: Boolean = true,
)

@ConfigSerializable
data class MinigamesConfig(
    val enable: Boolean = true
)

typealias GamesConfig = MinigamesConfig

@ConfigSerializable
data class NoticesConfig(
    val enable: Boolean = true,
    val recommendations: RecommendationsConfig,
    val rules: RulesConfig,
    val announcementFormat: String = "<message>"
)

@ConfigSerializable
data class RecommendationsConfig(
    val enable: Boolean = true,
    val showOnJoin: Boolean = true,
    val settings: List<SettingRecommendation> = emptyList(),
    val mods: List<ModRecommendation> = listOf(
        ModRecommendation(
            name = "Example",
            description = "Example description",
            link = "https://example.com"
        )
    )
)

@ConfigSerializable
data class SettingRecommendation(
    val name: String,
    val description: String,
    val value: String,
    val settingPath: String
)

@ConfigSerializable
data class ModRecommendation(
    val name: String,
    val description: String,
    val link: String
)

@ConfigSerializable
data class RulesConfig(
    val enable: Boolean = true,
    val rulesVersion: Int = 1,
    val rules: List<Rule> = listOf(
        Rule(
            title = "Be respectful",
            description = "Treat others with respect and kindness. Harassment, discrimination, and hate speech will not be tolerated."
        ),
        Rule(
            title = "No griefing",
            description = "Do not destroy or alter other players' builds without permission. Griefing ruins the experience for everyone."
        ),
        Rule(
            title = "No cheating",
            description = "Cheating, including using hacks or exploits, is strictly prohibited. Play fair and have fun!"
        )
    )
)

@ConfigSerializable
data class Rule(
    val title: String,
    val description: String
)

@ConfigSerializable
data class PhysicalSpectatorConfig(
    val enable: Boolean = true
)

@ConfigSerializable
data class PlayerListConfig(
    val enable: Boolean = true,
    val defaultColorIsWaypointColor: Boolean = true
)

@ConfigSerializable
data class PunishmentsConfig(
    val enable: Boolean = true,
)

@ConfigSerializable
data class SeasonsConfig(
    val enable: Boolean = true,
    val shouldTick: Boolean = true,
    val winter: SeasonWinterConfig
)

@ConfigSerializable
data class SeasonWinterConfig(
    val allowSnowFormation: Boolean = true,
    val allowIceFormation: Boolean = true,
    val iceFormationRequiresSurroundedByWater: Boolean = false,
    val foliageColor: String = "858780",
    val dryFoliageColor: String = "858780",
    val grassColor: String = "858780",
    val waterColor: String = "3d57d6",
    val waterFogColor: String = "050533"
)

@ConfigSerializable
data class ServersConfig(
    val enable: Boolean = false,
    val serverId: String = "server-1",
    val serverName: String = "Server 1",
    val serverType: String = "SURVIVAL",
    val host: String = "localhost",
    val port: Int = 25565,
    val maxPlayers: Int = -1,
    val redisReconnectIntervalSeconds: Long = 10,
    val features: ServerNetworkFeaturesConfig = ServerNetworkFeaturesConfig(),
    val health: ServerHealthConfig = ServerHealthConfig(),
    val transfer: ServerTransferConfig = ServerTransferConfig(),
    val messages: ServerMessagesConfig = ServerMessagesConfig()
)

@ConfigSerializable
data class ServerNetworkFeaturesConfig(
    val globalChat: Boolean = true,
    val globalJoinQuitMessages: Boolean = true,
    val globalTransferMessages: Boolean = true,
    val serverUpDownBroadcasts: Boolean = true,
    val adminHealthAlerts: Boolean = true,
    val syncServerListPing: Boolean = true,
    val sessionLock: Boolean = true,
    val evacuateOnShutdown: Boolean = false,
    val fallbackServerId: String = "lobby"
)

@ConfigSerializable
data class ServerHealthConfig(
    val heartbeatIntervalSeconds: Long = 5,
    val heartbeatTimeoutSeconds: Long = 20,
    val watchdogIntervalSeconds: Long = 5,
    val degradedTpsThreshold: Double = 17.0,
    val degradedMsptThreshold: Double = 55.0
)

@ConfigSerializable
data class ServerTransferConfig(
    val cookieSecret: String = "change-me-in-config",
    val tokenTtlSeconds: Long = 15,
    val singleUseTokens: Boolean = true,
    val shutdownEvacuationDelayMillis: Long = 750
)

@ConfigSerializable
data class ServerMessagesConfig(
    val serverUpBroadcast: String = "<gray>[<gold>Network</gold>]</gray> <white><server_name></white> <green>is now online.</green>",
    val serverDownBroadcast: String = "<gray>[<gold>Network</gold>]</gray> <white><server_name></white> <red>went offline.</red>",
    val playerTransferredBroadcast: String = "<gray><player_name> moved to <white><to_server_name></white></gray>"
)

@ConfigSerializable
data class TeleportRequestsConfig(
    val enable: Boolean = true,
    val requestTimeoutSeconds: Long = 90
)

@ConfigSerializable
data class WaypointsConfig(
    val enable: Boolean = true
)

@ConfigSerializable
data class ParkourConfig(
    val enable: Boolean = true
)