package io.github.mtbarr.orch.discord.confirmation

import org.bson.codecs.pojo.annotations.BsonId

data class PendingRoleReorderAction(
    @field:BsonId
    override val id: String,
    override val guildId: String,
    override val actorId: String,
    val roleIdsTopToBottom: List<String>,
    val roleNamesTopToBottom: List<String>,
    override val createdAtMillis: Long = System.currentTimeMillis(),
) : PendingAction {
    override val description: String
        get() = "reorganizar cargos: " + roleNamesTopToBottom.joinToString(" > ") { "`$it`" }
}
