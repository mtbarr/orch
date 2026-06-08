package io.github.mtbarr.orch.agent

import io.github.mtbarr.orch.discord.confirmation.PendingDeleteAction
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction

data class PromptAgentResult(
    val message: String,
    val pendingDeleteAction: PendingDeleteAction? = null,
    val pendingRoleReorderAction: PendingRoleReorderAction? = null,
    val cacheable: Boolean = false,
    val toolCalls: List<StoredToolCall> = emptyList(),
)