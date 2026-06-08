package io.github.mtbarr.orch.discord.confirmation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PendingActionStoreTest {

    private data class TestAction(
        override val id: String,
        override val guildId: String,
        override val actorId: String,
        override val createdAtMillis: Long = System.currentTimeMillis(),
        val value: String = "test",
    ) : PendingAction {
        override val description: String get() = "test action $id"
    }

    private class TestStore(ttlMillis: Long = 5000) : PendingActionStore<TestAction>(ttlMillis) {
        fun add(action: TestAction) {
            actions[action.id] = action
        }
    }

    @Test
    fun `get returns action by id`() {
        val store = TestStore()
        val action = TestAction(
            id = "abc-123",
            guildId = "guild-1",
            actorId = "actor-1",
        )
        store.add(action)

        val retrieved = store.get("abc-123")
        assertNotNull(retrieved)
        assertEquals("abc-123", retrieved.id)
        assertEquals("guild-1", retrieved.guildId)
        assertEquals("actor-1", retrieved.actorId)
    }

    @Test
    fun `get returns null for nonexistent id`() {
        val store = TestStore()
        assertNull(store.get("nonexistent"))
    }

    @Test
    fun `remove returns and deletes action`() {
        val store = TestStore()
        store.add(TestAction(id = "remove-me", guildId = "g", actorId = "a"))

        val removed = store.remove("remove-me")
        assertNotNull(removed)
        assertEquals("remove-me", removed.id)

        assertNull(store.get("remove-me"))
    }

    @Test
    fun `remove nonexistent returns null`() {
        val store = TestStore()
        assertNull(store.remove("nothing"))
    }

    @Test
    fun `entries returns all active ids`() {
        val store = TestStore()
        store.add(TestAction(id = "a", guildId = "g", actorId = "u"))
        store.add(TestAction(id = "b", guildId = "g", actorId = "u"))

        val entries = store.entries()
        assertEquals(setOf("a", "b"), entries)
    }

    @Test
    fun `ttl cleanup removes expired actions`() {
        val pastTime = System.currentTimeMillis() - 10_000
        val store = TestStore(ttlMillis = 1000)

        val expired = TestAction(
            id = "expired",
            guildId = "guild-1",
            actorId = "actor-1",
            createdAtMillis = pastTime,
        )
        store.add(expired)

        assertNull(store.get("expired"), "Expired action should have been cleaned up")
    }

    @Test
    fun `ttl cleanup keeps non-expired actions`() {
        val store = TestStore(ttlMillis = 60_000)
        val fresh = TestAction(
            id = "fresh",
            guildId = "guild-1",
            actorId = "actor-1",
            createdAtMillis = System.currentTimeMillis(),
        )
        store.add(fresh)

        val retrieved = store.get("fresh")
        assertNotNull(retrieved, "Fresh action should still exist")
    }

    @Test
    fun `multiple actions with same guild and actor`() {
        val store = TestStore()
        store.add(TestAction(id = "1", guildId = "g", actorId = "a"))
        store.add(TestAction(id = "2", guildId = "g", actorId = "a"))
        store.add(TestAction(id = "3", guildId = "g", actorId = "b"))

        assertEquals(3, store.entries().size)
    }

    @Test
    fun `remove expired action returns null`() {
        val pastTime = System.currentTimeMillis() - 10_000
        val store = TestStore(ttlMillis = 1000)

        val expired = TestAction(
            id = "expired-remove",
            guildId = "guild-1",
            actorId = "actor-1",
            createdAtMillis = pastTime,
        )
        store.add(expired)

        assertNull(store.remove("expired-remove"))
    }
}