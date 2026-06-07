package io.github.mtbarr.orch.discord.confirmation

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PendingDeleteStore(
    private val ttlMillis: Long = 5 * 60_000,
) {
    private val actions = ConcurrentHashMap<String, PendingDeleteAction>()

    fun create(
        guildId: String,
        actorId: String,
        targetId: String,
        targetName: String,
        type: PendingDeleteType,
    ): PendingDeleteAction = create(
        guildId = guildId,
        actorId = actorId,
        targetIds = listOf(targetId),
        targetNames = listOf(targetName),
        type = type,
    )

    fun create(
        guildId: String,
        actorId: String,
        targetIds: List<String>,
        targetNames: List<String>,
        type: PendingDeleteType,
    ): PendingDeleteAction {
        cleanup()
        require(targetIds.isNotEmpty()) { "A ação precisa ter ao menos um alvo." }
        require(targetIds.size == targetNames.size) { "IDs e nomes de alvos precisam ter o mesmo tamanho." }

        val action = PendingDeleteAction(
            id = UUID.randomUUID().toString(),
            guildId = guildId,
            actorId = actorId,
            targetIds = targetIds,
            targetNames = targetNames,
            type = type,
        )
        actions[action.id] = action
        return action
    }

    fun get(id: String): PendingDeleteAction? {
        cleanup()
        return actions[id]
    }

    fun remove(id: String): PendingDeleteAction? = actions.remove(id)

    private fun cleanup(nowMillis: Long = System.currentTimeMillis()) {
        actions.values.removeIf { nowMillis - it.createdAtMillis >= ttlMillis }
    }
}
