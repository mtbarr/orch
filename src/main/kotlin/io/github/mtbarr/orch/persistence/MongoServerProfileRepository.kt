package io.github.mtbarr.orch.persistence

import com.mongodb.client.MongoCollection
import io.github.mtbarr.orch.server.ServerProfile

object MongoServerProfileRepository {

    private val serverProfiles: MongoCollection<ServerProfile>? by lazy {
        MongoConfig.collection("server_profiles")
    }

    suspend fun save(profile: ServerProfile) = serverProfiles.upsert(profile.guildId, profile)
    suspend fun loadAll(): List<ServerProfile> = serverProfiles.fetchAll()
}
