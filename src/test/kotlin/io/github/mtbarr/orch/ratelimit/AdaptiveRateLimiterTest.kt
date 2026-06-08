package io.github.mtbarr.orch.ratelimit

import kotlinx.coroutines.test.runTest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdaptiveRateLimiterTest {

    private fun fixedClock(instant: Instant): Clock = Clock.fixed(instant, ZoneId.of("UTC"))

    @Test
    fun `acquire returns Allowed when under limits`() = runTest {
        val clock = fixedClock(Instant.ofEpochMilli(0))
        val limiter = AdaptiveRateLimiter(rpm = 13, dailyCap = 900, clock = clock)

        val result = limiter.acquire()
        assertTrue(result is RateLimitResult.Allowed, "Expected Allowed but got $result")
    }

    @Test
    fun `acquire returns Throttled when sliding window full`() = runTest {
        val base = Instant.ofEpochMilli(0)
        val clock = fixedClock(base)
        val limiter = AdaptiveRateLimiter(rpm = 2, dailyCap = 900, clock = clock)

        assertEquals(RateLimitResult.Allowed, limiter.acquire())
        assertEquals(RateLimitResult.Allowed, limiter.acquire())

        val result = limiter.acquire()
        assertTrue(result is RateLimitResult.Throttled, "Expected Throttled but got $result")
        val throttled = result as RateLimitResult.Throttled
        assertTrue(throttled.retryAfterSeconds > 0, "retryAfter should be positive")
    }

    @Test
    fun `daily count increments on Allowed`() = runTest {
        val clock = fixedClock(Instant.ofEpochMilli(0))
        val limiter = AdaptiveRateLimiter(rpm = 13, dailyCap = 5, clock = clock)

        repeat(5) {
            assertTrue(limiter.acquire() is RateLimitResult.Allowed)
        }

        assertEquals(5, limiter.dailyCount())

        val result = limiter.acquire()
        assertTrue(result is RateLimitResult.DailyCapExhausted, "Expected DailyCapExhausted but got $result")
    }

    @Test
    fun `cooldown escalates on consecutive 429s`() = runTest {
        val clock = fixedClock(Instant.ofEpochMilli(0))
        val limiter = AdaptiveRateLimiter(rpm = 13, dailyCap = 900, clock = clock)

        limiter.onQuotaExceeded()
        val first = limiter.acquire()
        assertTrue(first is RateLimitResult.Cooldown)
        assertEquals(30L, (first as RateLimitResult.Cooldown).retryAfterSeconds)

        val clock2 = fixedClock(Instant.ofEpochMilli(31_000))
        val limiter2 = AdaptiveRateLimiter(rpm = 13, dailyCap = 900, clock = clock2)

        limiter2.onQuotaExceeded()
        val second = limiter2.acquire()
        assertTrue(second is RateLimitResult.Cooldown)
        assertEquals(60L, (second as RateLimitResult.Cooldown).retryAfterSeconds)
    }

    @Test
    fun `acquire respects cooldown period`() = runTest {
        val clock = fixedClock(Instant.ofEpochMilli(0))
        val limiter = AdaptiveRateLimiter(rpm = 13, dailyCap = 900, clock = clock)

        assertTrue(limiter.acquire() is RateLimitResult.Allowed)

        limiter.onQuotaExceeded()

        val result = limiter.acquire()
        assertTrue(result is RateLimitResult.Cooldown, "Expected Cooldown but got $result")
    }

    @Test
    fun `throttled is not counted toward daily cap`() = runTest {
        val base = Instant.ofEpochMilli(0)
        val clock = fixedClock(base)
        val limiter = AdaptiveRateLimiter(rpm = 1, dailyCap = 900, clock = clock)

        assertTrue(limiter.acquire() is RateLimitResult.Allowed)
        assertEquals(1, limiter.dailyCount())

        assertTrue(limiter.acquire() is RateLimitResult.Throttled)
        assertEquals(1, limiter.dailyCount())
    }
}