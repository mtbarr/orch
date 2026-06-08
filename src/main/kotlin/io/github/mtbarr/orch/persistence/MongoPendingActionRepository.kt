package io.github.mtbarr.orch.persistence

import com.mongodb.client.MongoCollection
import io.github.mtbarr.orch.discord.confirmation.PendingAction
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteAction
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MongoPendingActionRepository {

    private val pendingDeletes: MongoCollection<PendingDeleteAction>? by lazy {
        MongoConfig.collection("pending_deletes")
    }
    private val pendingReorders: MongoCollection<PendingRoleReorderAction>? by lazy {
        MongoConfig.collection("pending_reorders")
    }

    suspend fun saveDelete(action: PendingDeleteAction) = pendingDeletes.insert(action)
    suspend fun deleteDelete(id: String) = pendingDeletes.deleteById(id)
    suspend fun loadAllDeletes(): List<PendingDeleteAction> = loadNotExpired(pendingDeletes)

    suspend fun saveReorder(action: PendingRoleReorderAction) = pendingReorders.insert(action)
    suspend fun deleteReorder(id: String) = pendingReorders.deleteById(id)
    suspend fun loadAllReorders(): List<PendingRoleReorderAction> = loadNotExpired(pendingReorders)

    private suspend fun <T : PendingAction> loadNotExpired(collection: MongoCollection<T>?): List<T> =
        withContext(Dispatchers.IO) {
            val col = collection ?: return@withContext emptyList()
            val now = System.currentTimeMillis()
            runCatching {
                col.find().filter { now - it.createdAtMillis < 5 * 60_000L }.toList()
            }.getOrDefault(emptyList())
        }
}
