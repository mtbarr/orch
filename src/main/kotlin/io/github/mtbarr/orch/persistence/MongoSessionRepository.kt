package io.github.mtbarr.orch.persistence

import com.mongodb.client.MongoCollection
import io.github.mtbarr.orch.discord.session.PromptSession

object MongoSessionRepository {

    private val sessions: MongoCollection<PromptSession>? by lazy {
        MongoConfig.collection("sessions")
    }

    suspend fun save(session: PromptSession) = sessions.upsert(session.channelId, session)
    suspend fun delete(channelId: String) = sessions.deleteById(channelId)
    suspend fun loadAll(): List<PromptSession> = sessions.fetchAll()
}
