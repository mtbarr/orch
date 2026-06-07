package io.github.mtbarr.orch.ratelimit

import java.util.ArrayDeque

class PromptRateLimiter(
    private val maxRequests: Int = 10,
    private val windowMillis: Long = 60_000,
) {
    private val timestamps = ArrayDeque<Long>()

    @Synchronized
    fun tryAcquire(nowMillis: Long = System.currentTimeMillis()): RateLimitResult {
        removeExpired(nowMillis)

        if (timestamps.size < maxRequests) {
            timestamps.addLast(nowMillis)
            return RateLimitResult.Allowed
        }

        val oldest = timestamps.peekFirst() ?: nowMillis
        val retryAfterMillis = (oldest + windowMillis - nowMillis).coerceAtLeast(1)
        return RateLimitResult.Limited(retryAfterSeconds = ceilSeconds(retryAfterMillis))
    }

    private fun removeExpired(nowMillis: Long) {
        while (timestamps.isNotEmpty() && nowMillis - timestamps.peekFirst() >= windowMillis) {
            timestamps.removeFirst()
        }
    }

    private fun ceilSeconds(millis: Long): Long = (millis + 999) / 1_000
}

sealed interface RateLimitResult {
    data object Allowed : RateLimitResult

    data class Limited(
        val retryAfterSeconds: Long,
    ) : RateLimitResult
}
