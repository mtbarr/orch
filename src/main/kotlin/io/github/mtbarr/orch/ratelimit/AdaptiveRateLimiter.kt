package io.github.mtbarr.orch.ratelimit

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock

class AdaptiveRateLimiter(
    private val rpm: Int = 13,
    private val dailyCap: Int = 900,
    private val clock: Clock = Clock.systemUTC(),
) {

    private val mutex = Mutex()
    private var dailyCount = 0
    private var last429At: Long = 0
    private var cooldownSeconds: Long = 0
    private var cooldownUntil: Long = 0
    private val sliding = SlidingWindowLimiter(rpm, 60_000, clock)

    suspend fun acquire(): RateLimitResult = mutex.withLock {
        val now = clock.millis()
        if (now < cooldownUntil) {
            val remaining = (cooldownUntil - now) / 1000 + 1
            return RateLimitResult.Cooldown(remaining)
        }

        if (dailyCount >= dailyCap) {
            return RateLimitResult.DailyCapExhausted
        }

        when (val windowResult = sliding.tryAcquire(now)) {
            is SlidingWindowResult.Wait -> {
                val waitSec = (windowResult.waitMillis / 1000) + 1
                return RateLimitResult.Throttled(waitSec)
            }

            is SlidingWindowResult.Ok -> {
                dailyCount++
                return RateLimitResult.Allowed
            }
        }
    }

    suspend fun onQuotaExceeded() {
        mutex.withLock {
            val now = clock.millis()
            last429At = now
            cooldownSeconds = when {
                cooldownSeconds == 0L -> 30
                cooldownSeconds <= 60 -> 60
                cooldownSeconds <= 120 -> 180
                else -> 300
            }
            cooldownUntil = now + cooldownSeconds * 1000
            println("[RateLimiter] 429 detectado! Cooldown de ${cooldownSeconds}s ativado. Daily count: $dailyCount")
        }
    }

    suspend fun resetCooldownIfStale() {
        mutex.withLock {
            val now = clock.millis()
            if (last429At > 0 && now - last429At > 300_000) {
                cooldownSeconds = 0
                cooldownUntil = 0
                println("[RateLimiter] Cooldown resetado após 5min sem 429.")
            }
        }
    }

    fun dailyCount(): Int = dailyCount
}

sealed interface RateLimitResult {
    data object Allowed : RateLimitResult
    data class Throttled(val retryAfterSeconds: Long) : RateLimitResult
    data class Cooldown(val retryAfterSeconds: Long) : RateLimitResult
    data object DailyCapExhausted : RateLimitResult
}

private class SlidingWindowLimiter(
    private val max: Int,
    private val windowMillis: Long,
    private val clock: Clock,
) {
    private val timestamps = ArrayDeque<Long>()

    fun tryAcquire(now: Long): SlidingWindowResult {
        while (timestamps.isNotEmpty() && now - timestamps.first() >= windowMillis) {
            timestamps.removeFirst()
        }
        if (timestamps.size >= max) {
            val waitMs = timestamps.first() + windowMillis - now
            if (waitMs > 0) return SlidingWindowResult.Wait(waitMs)
        }
        timestamps.addLast(now)
        return SlidingWindowResult.Ok
    }
}

private sealed interface SlidingWindowResult {
    data object Ok : SlidingWindowResult
    data class Wait(val waitMillis: Long) : SlidingWindowResult
}