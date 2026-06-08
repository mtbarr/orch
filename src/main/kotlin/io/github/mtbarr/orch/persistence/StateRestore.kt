package io.github.mtbarr.orch.persistence

import io.github.mtbarr.orch.discord.confirmation.PendingDeleteStore
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderStore
import io.github.mtbarr.orch.discord.session.PromptSessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

fun restorePersistedState(
    deleteStore: PendingDeleteStore,
    reorderStore: PendingRoleReorderStore,
    sessionStore: PromptSessionStore,
) = runBlocking(Dispatchers.IO) {
    MongoConfig.ensureIndexes()
    if (!MongoConfig.isEnabled) return@runBlocking

    println("[Persistencia] MongoDB conectado. Restaurando estado...")
    runCatching {
        val deletes = MongoPendingActionRepository.loadAllDeletes()
        val reorders = MongoPendingActionRepository.loadAllReorders()
        deletes.forEach { deleteStore.restore(it) }
        reorders.forEach { reorderStore.restore(it) }
        deletes.size + reorders.size
    }.onSuccess { count -> println("[Persistencia] $count acoes pendentes restauradas.") }
        .onFailure { error -> System.err.println("[Persistencia] Falha ao restaurar acoes: ${error.message}") }

    runCatching {
        val sessions = MongoSessionRepository.loadAll()
        sessions.forEach { sessionStore.put(it) }
        sessions.size
    }.onSuccess { count ->
        println("[Persistencia] $count sessoes restauradas.")
    }.onFailure { error ->
        System.err.println("[Persistencia] Falha ao restaurar sessoes: ${error.message}")
    }

    runCatching {
        val allProfiles = MongoServerProfileRepository.loadAll()
        val total = allProfiles.sumOf { it.softDeletedChannels.size }
        println("[Persistencia] $total canais soft-deletados registrados em ${allProfiles.size} servidores.")
    }.onFailure { error ->
        System.err.println("[Persistencia] Falha ao carregar soft-deletes: ${error.message}")
    }
}
