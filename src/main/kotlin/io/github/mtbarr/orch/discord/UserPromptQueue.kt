package io.github.mtbarr.orch.discord

import java.util.concurrent.ConcurrentHashMap

/** Per-user lock so no one can send a second prompt while one is still processing. */
object UserPromptQueue {
    private val pending = ConcurrentHashMap<String, Unit>()

    /** Returns true if the user may proceed, false if they already have a request running. */
    fun tryAcquire(userId: String): Boolean =
        pending.putIfAbsent(userId, Unit) == null

    /** Must be called when the user's request completes (success or error). */
    fun release(userId: String) {
        pending.remove(userId)
    }
}
