package io.github.mtbarr.orch.discord

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serialises all Discord API operations to avoid rate limits. */
object DiscordActionQueue {
    private val mutex = Mutex()

    /** Runs [action] exclusively, with a 350ms gap after each operation. */
    suspend fun <T> run(action: suspend () -> T): T = mutex.withLock {
        val result = action()
        delay(350)
        result
    }
}
