package io.github.mtbarr.orch.discord.confirmation

data class PendingRoleReorderAction(
    val id: String,
    val guildId: String,
    val actorId: String,
    val roleIdsTopToBottom: List<String>,
    val roleNamesTopToBottom: List<String>,
    val createdAtMillis: Long = System.currentTimeMillis(),
) {
    val description: String
        get() = "reorganizar cargos: " + roleNamesTopToBottom.joinToString(" > ") { "`$it`" }
}
