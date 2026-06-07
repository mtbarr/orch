package io.github.mtbarr.orch.discord.confirmation

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PendingRoleReorderStore(
    private val ttlMillis: Long = 5 * 60_000,
) {
    private val actions = ConcurrentHashMap<String, PendingRoleReorderAction>()

    fun create(
        guildId: String,
        actorId: String,
        roleIdsTopToBottom: List<String>,
        roleNamesTopToBottom: List<String>,
    ): PendingRoleReorderAction {
        cleanup()
        require(roleIdsTopToBottom.size >= 2) { "Informe ao menos dois cargos para reorganizar." }
        require(roleIdsTopToBottom.size == roleNamesTopToBottom.size) { "IDs e nomes de cargos precisam ter o mesmo tamanho." }

        val action = PendingRoleReorderAction(
            id = UUID.randomUUID().toString(),
            guildId = guildId,
            actorId = actorId,
            roleIdsTopToBottom = roleIdsTopToBottom,
            roleNamesTopToBottom = roleNamesTopToBottom,
        )
        actions[action.id] = action
        return action
    }

    fun get(id: String): PendingRoleReorderAction? {
        cleanup()
        return actions[id]
    }

    fun remove(id: String): PendingRoleReorderAction? = actions.remove(id)

    private fun cleanup(nowMillis: Long = System.currentTimeMillis()) {
        actions.values.removeIf { nowMillis - it.createdAtMillis >= ttlMillis }
    }
}
