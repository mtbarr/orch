package io.github.mtbarr.orch.discord.session

import org.bson.codecs.pojo.annotations.BsonId

data class PromptSession(
    val guildId: String,
    @field:BsonId
    val channelId: String,
    val actorId: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
)
