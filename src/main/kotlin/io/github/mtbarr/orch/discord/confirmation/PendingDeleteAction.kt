package io.github.mtbarr.orch.discord.confirmation

import org.bson.codecs.pojo.annotations.BsonId

data class PendingDeleteAction(
    @field:BsonId
    override val id: String,
    override val guildId: String,
    override val actorId: String,
    val targetIds: List<String>,
    val targetNames: List<String>,
    val type: PendingDeleteType,
    override val createdAtMillis: Long = System.currentTimeMillis(),
) : PendingAction {
    override val description: String
        get() {
            val label = when (type) {
                PendingDeleteType.CHANNEL -> if (targetNames.size == 1) "canal" else "canais"
                PendingDeleteType.CATEGORY -> if (targetNames.size == 1) "categoria" else "categorias"
                PendingDeleteType.ROLE -> if (targetNames.size == 1) "cargo" else "cargos"
            }
            val preview = targetNames.take(15).joinToString { "`$it`" }
            val remaining = targetNames.size - 15
            val suffix = if (remaining > 0) " e mais $remaining" else ""
            return "$label $preview$suffix"
        }
}

enum class PendingDeleteType {
    CHANNEL,
    CATEGORY,
    ROLE,
}
