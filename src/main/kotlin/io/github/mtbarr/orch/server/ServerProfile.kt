package io.github.mtbarr.orch.server

import io.github.mtbarr.orch.persistence.SoftDeletedChannel
import org.bson.codecs.pojo.annotations.BsonId

data class ServerProfile(
    @field:BsonId
    val guildId: String,
    val locale: String = "pt-BR",
    val lobbyChannelId: String? = null,
    val softDeletedChannels: List<SoftDeletedChannel> = emptyList(),
)
