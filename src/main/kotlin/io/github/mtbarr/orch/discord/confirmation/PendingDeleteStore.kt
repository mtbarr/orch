package io.github.mtbarr.orch.discord.confirmation

import io.github.mtbarr.orch.persistence.MongoPendingActionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

class PendingDeleteStore(
    ttlMillis: Long = 5 * 60_000,
) : PendingActionStore<PendingDeleteAction>(ttlMillis) {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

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
        onPersistedSave(action)
        return action
    }

    override fun onPersistedSave(action: PendingDeleteAction) {
        scope.launch { MongoPendingActionRepository.saveDelete(action) }
    }

    override fun onPersistedRemove(id: String) {
        scope.launch { MongoPendingActionRepository.deleteDelete(id) }
    }

}
