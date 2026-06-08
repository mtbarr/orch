package io.github.mtbarr.orch.agent

data class StoredToolCall(
    val toolName: String,
    val params: Map<String, String>,
)