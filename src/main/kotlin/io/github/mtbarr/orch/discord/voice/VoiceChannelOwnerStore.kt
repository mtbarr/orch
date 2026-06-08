package io.github.mtbarr.orch.discord.voice

import java.util.concurrent.ConcurrentHashMap

object VoiceChannelOwnerStore {
    private val owners = ConcurrentHashMap<String, String>()

    fun isOwner(channelId: String, userId: String): Boolean =
        owners[channelId] == userId

    fun ownerOf(channelId: String): String? = owners[channelId]

    fun register(channelId: String, userId: String) {
        owners[channelId] = userId
    }

    fun unregister(channelId: String) {
        owners.remove(channelId)
    }

    fun cleanup(guild: net.dv8tion.jda.api.entities.Guild) {
        val dead = owners.keys.filter { guild.getVoiceChannelById(it) == null }
        dead.forEach(owners::remove)
    }
}
