package io.github.mtbarr.orch.persistence

import com.mongodb.ConnectionString
import com.mongodb.MongoClientSettings
import com.mongodb.client.MongoClient
import com.mongodb.client.MongoClients
import com.mongodb.client.MongoCollection
import com.mongodb.client.MongoDatabase
import io.github.mtbarr.orch.config.Env
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bson.Document
import org.bson.codecs.configuration.CodecRegistries
import org.bson.codecs.pojo.PojoCodecProvider

object MongoConfig {
    val isEnabled: Boolean by lazy {
        !Env.get("MONGO_URI").isNullOrBlank()
    }

    private val codecRegistry by lazy {
        CodecRegistries.fromRegistries(
            MongoClientSettings.getDefaultCodecRegistry(),
            CodecRegistries.fromProviders(
                PojoCodecProvider.builder().automatic(true).build()
            ),
        )
    }

    private val mongoClient: MongoClient? by lazy {
        if (isEnabled) {
            val settings = MongoClientSettings.builder()
                .applyConnectionString(ConnectionString(Env.get("MONGO_URI")!!))
                .codecRegistry(codecRegistry)
                .build()
            MongoClients.create(settings)
        } else null
    }

    val database: MongoDatabase? by lazy {
        mongoClient?.getDatabase(Env.get("MONGO_DB") ?: "orch")
    }

    inline fun <reified T> collection(name: String): MongoCollection<T>? =
        database?.getCollection(name, T::class.java)

    suspend fun ensureIndexes() = withContext(Dispatchers.IO) {
        if (!isEnabled) return@withContext

        database?.getCollection("pending_deletes")?.let { col ->
            runCatching { col.createIndex(Document("createdAtMillis", 1)) }.onFailure { }
        }
        database?.getCollection("pending_reorders")?.let { col ->
            runCatching { col.createIndex(Document("createdAtMillis", 1)) }.onFailure { }
        }
        database?.getCollection("sessions")?.let { col ->
            runCatching { col.createIndex(Document("createdAtMillis", 1)) }.onFailure { }
        }
    }
}
