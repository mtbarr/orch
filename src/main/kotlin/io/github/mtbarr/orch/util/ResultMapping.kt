package io.github.mtbarr.orch.util

import io.github.mtbarr.orch.agent.PromptAgentResult
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteStore
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderStore

fun Map<String, String>.toPromptResult(
    pendingDeleteStore: PendingDeleteStore? = null,
    pendingRoleReorderStore: PendingRoleReorderStore? = null,
    cacheable: Boolean = false,
): PromptAgentResult {
    val pendingDeleteAction = get("confirmationId")?.let { pendingDeleteStore?.get(it) }
    val pendingRoleReorderAction = get("roleReorderConfirmationId")?.let { pendingRoleReorderStore?.get(it) }
    return PromptAgentResult(
        message = get("result") ?: get("error")?.let { "Erro: $it" } ?: "Pedido processado.",
        pendingDeleteAction = pendingDeleteAction,
        pendingRoleReorderAction = pendingRoleReorderAction,
        cacheable = cacheable && pendingDeleteAction == null && pendingRoleReorderAction == null,
    )
}

fun Map<String, String>.resultText(): String =
    get("result") ?: get("error")?.let { "Erro: $it" } ?: "Processado."