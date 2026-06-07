package io.github.mtbarr.orch.discord.confirmation

data class PendingDeleteAction(
    val id: String,
    val guildId: String,
    val actorId: String,
    val targetIds: List<String>,
    val targetNames: List<String>,
    val type: PendingDeleteType,
    val createdAtMillis: Long = System.currentTimeMillis(),
) {
    val description: String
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
