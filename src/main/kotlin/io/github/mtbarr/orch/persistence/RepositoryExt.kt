package io.github.mtbarr.orch.persistence

import com.mongodb.client.MongoCollection
import com.mongodb.client.model.ReplaceOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bson.Document

suspend inline fun <T> MongoCollection<T>?.insert(entity: T) {
    this ?: return
    withContext(Dispatchers.IO) {
        runCatching {
            entity?.let { insertOne(it) }
        }.onFailure { }
    }
}

suspend inline fun <T> MongoCollection<T>?.deleteById(id: String) {
    this ?: return
    withContext(Dispatchers.IO) {
        runCatching { deleteOne(Document("_id", id)) }.onFailure { }
    }
}

suspend inline fun <T> MongoCollection<T>?.upsert(id: String, entity: T) {
    this ?: return
    withContext(Dispatchers.IO) {
        runCatching {
            replaceOne(Document("_id", id), entity, ReplaceOptions().upsert(true))
        }.onFailure { }
    }
}

suspend inline fun <T> MongoCollection<T>?.fetchAll(): List<T> {
    this ?: return emptyList()
    return withContext(Dispatchers.IO) {
        runCatching { find().toList() }.getOrDefault(emptyList())
    }
}
