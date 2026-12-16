package net.tjalp.nexus.feature.servers

import com.destroystokyo.paper.profile.PaperMinecraftSessionService
import com.destroystokyo.paper.profile.PaperServicesDiscoveryService
import com.mojang.authlib.services.ProfileResult
import java.net.InetAddress

/**
 * Custom session service to allow for quick server transfers.
 */
class NexusMinecraftSessionService(discoveryService: PaperServicesDiscoveryService) : PaperMinecraftSessionService(
    discoveryService.servicesKeySet,
    discoveryService.proxy,
    discoveryService
) {

    override fun hasJoinedServer(profileName: String, serverId: String, address: InetAddress?): ProfileResult? {
        return super.hasJoinedServer(profileName, serverId, address)
//        val playerProfile = NexusPlugin.server.createProfileExact(null, profileName)
//        playerProfile.complete() // TODO cache this (like cookie on client or Redis)
//
//        return ProfileResult(CraftPlayerProfile.asAuthlibCopy(playerProfile))
    }
}