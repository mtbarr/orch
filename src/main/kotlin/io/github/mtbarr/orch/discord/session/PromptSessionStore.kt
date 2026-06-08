package io.github.mtbarr.orch.discord.session

import io.github.mtbarr.orch.persistence.MongoSessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class PromptSessionStore {
    private val byChannelId = ConcurrentHashMap<String, PromptSession>()
    private val channelIdByGuildAndActor = ConcurrentHashMap<String, String>()
    private val messagesByChannelId = ConcurrentHashMap<String, MutableList<SessionMessage>>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun put(session: PromptSession) {
        byChannelId[session.channelId] = session
        channelIdByGuildAndActor[key(session.guildId, session.actorId)] = session.channelId
        messagesByChannelId.putIfAbsent(session.channelId, mutableListOf())
        scope.launch { MongoSessionRepository.save(session) }
    }

    fun getByChannel(channelId: String): PromptSession? = byChannelId[channelId]

    fun getByActor(guildId: String, actorId: String): PromptSession? =
        channelIdByGuildAndActor[key(guildId, actorId)]?.let(byChannelId::get)

    fun removeByChannel(channelId: String): PromptSession? {
        val session = byChannelId.remove(channelId) ?: return null
        channelIdByGuildAndActor.remove(key(session.guildId, session.actorId), channelId)
        messagesByChannelId.remove(channelId)
        scope.launch { MongoSessionRepository.delete(channelId) }
        return session
    }

    fun removeByActor(guildId: String, actorId: String): PromptSession? {
        val channelId = channelIdByGuildAndActor.remove(key(guildId, actorId)) ?: return null
        messagesByChannelId.remove(channelId)
        scope.launch { MongoSessionRepository.delete(channelId) }
        return byChannelId.remove(channelId)
    }

    fun appendMessage(channelId: String, author: String, text: String) {
        val messages = messagesByChannelId.getOrPut(channelId) { mutableListOf() }
        synchronized(messages) {
            messages.add(SessionMessage(author, text.take(1_000)))
            while (messages.size > 12) messages.removeAt(0)
        }
    }

    fun context(channelId: String): String? {
        val messages = messagesByChannelId[channelId] ?: return null
        val snapshot = synchronized(messages) { messages.toList() }
        if (snapshot.isEmpty()) return null
        return snapshot.joinToString("\n") { "${it.author}: ${it.text}" }
    }

    private fun key(guildId: String, actorId: String): String = "$guildId:$actorId"

    private data class SessionMessage(val author: String, val text: String)
}
