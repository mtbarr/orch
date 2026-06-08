package io.github.mtbarr.orch.discord.confirmation

import java.util.concurrent.ConcurrentHashMap

interface PendingAction {
    val id: String
    val guildId: String
    val actorId: String
    val createdAtMillis: Long
    val description: String
}

open class PendingActionStore<T : PendingAction>(
    private val ttlMillis: Long = 5 * 60_000,
) {
    protected val actions = ConcurrentHashMap<String, T>()

    fun get(id: String): T? {
        cleanup()
        return actions[id]
    }

    fun remove(id: String): T? {
        val removed = actions.remove(id)
        if (removed != null) onPersistedRemove(id)
        return removed
    }

    fun restore(action: T) {
        actions[action.id] = action
    }

    fun entries(): Set<String> {
        cleanup()
        return actions.keys.toSet()
    }

    protected open fun onPersistedSave(action: T) {}

    protected open fun onPersistedRemove(id: String) {}

    protected fun cleanup(nowMillis: Long = System.currentTimeMillis()) {
        actions.values.removeIf { nowMillis - it.createdAtMillis >= ttlMillis }
    }
}