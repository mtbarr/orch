package io.github.mtbarr.orch.server

import io.github.mtbarr.orch.persistence.MongoConfig
import io.github.mtbarr.orch.persistence.MongoServerProfileRepository
import io.github.mtbarr.orch.persistence.SoftDeletedChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap

object ServerProfileStore {
    private val profiles = ConcurrentHashMap<String, ServerProfile>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun get(guildId: String): ServerProfile? = profiles[guildId]

    fun getOrCreate(guildId: String): ServerProfile =
        profiles.getOrPut(guildId) { ServerProfile(guildId) }

    fun set(guildId: String, locale: String): ServerProfile {
        val profile = profiles[guildId]?.let { existing ->
            ServerProfile(guildId, locale, existing.lobbyChannelId, existing.softDeletedChannels)
        } ?: ServerProfile(guildId, locale)
        profiles[guildId] = profile
        scope.launch { MongoServerProfileRepository.save(profile) }
        return profile
    }

    fun setLobby(guildId: String, channelId: String?): ServerProfile {
        val current = getOrCreate(guildId)
        val profile = current.copy(lobbyChannelId = channelId)
        profiles[guildId] = profile
        scope.launch { MongoServerProfileRepository.save(profile) }
        return profile
    }

    fun getLobbyChannelId(guildId: String): String? = get(guildId)?.lobbyChannelId

    fun addSoftDeleted(guildId: String, channel: SoftDeletedChannel) {
        val current = getOrCreate(guildId)
        val updated = current.copy(softDeletedChannels = current.softDeletedChannels + channel)
        profiles[guildId] = updated
        scope.launch { MongoServerProfileRepository.save(updated) }
    }

    fun removeSoftDeleted(guildId: String, channelId: String) {
        val current = get(guildId) ?: return
        val updated = current.copy(softDeletedChannels = current.softDeletedChannels.filter { it.channelId != channelId })
        profiles[guildId] = updated
        scope.launch { MongoServerProfileRepository.save(updated) }
    }

    fun getSoftDeleted(guildId: String): List<SoftDeletedChannel> =
        get(guildId)?.softDeletedChannels ?: emptyList()

    fun loadAll() {
        if (!MongoConfig.isEnabled) return
        runBlocking(Dispatchers.IO) {
            runCatching {
                MongoServerProfileRepository.loadAll().forEach { profile ->
                    profiles[profile.guildId] = profile
                }
            }
        }
    }
}
