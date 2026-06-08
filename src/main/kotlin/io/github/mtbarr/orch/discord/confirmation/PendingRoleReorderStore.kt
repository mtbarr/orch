package io.github.mtbarr.orch.discord.confirmation

import io.github.mtbarr.orch.persistence.MongoPendingActionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

class PendingRoleReorderStore(
    ttlMillis: Long = 5 * 60_000,
) : PendingActionStore<PendingRoleReorderAction>(ttlMillis) {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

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
        onPersistedSave(action)
        return action
    }

    override fun onPersistedSave(action: PendingRoleReorderAction) {
        scope.launch { MongoPendingActionRepository.saveReorder(action) }
    }

    override fun onPersistedRemove(id: String) {
        scope.launch { MongoPendingActionRepository.deleteReorder(id) }
    }

}
