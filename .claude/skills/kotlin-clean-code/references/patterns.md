# Kotlin Patterns — Reference

## Value Classes: domain safety, zero runtime cost

```kotlin
// Primitive obsession — compiler can't catch swapped arguments
fun transfer(fromId: String, toId: String, amount: Double) // from and to easy to swap

// ✅ compiler enforces correct usage
@JvmInline value class AccountId(val raw: String)
@JvmInline value class Cents(val amount: Long) {
    operator fun plus(other: Cents)  = Cents(amount + other.amount)
    operator fun minus(other: Cents) = Cents(amount - other.amount)
    operator fun compareTo(other: Cents) = amount.compareTo(other.amount)
}

fun transfer(
    from: AccountId,
    to: AccountId,
    amount: Cents,
) // passing them swapped won't compile
```

---

## Delegation: compose, don't inherit

```kotlin
// Interface delegation — override only what differs
class CachingUserRepository(
    private val source: UserRepository,
    private val cache: Cache<UserId, User>,
) : UserRepository by source {
    override suspend fun findById(id: UserId): User? =
        cache.getOrPut(id) { source.findById(id) }
}

// Property delegation
class AppConfig {
    val databaseUrl: String by lazy { System.getenv("DB_URL") ?: error("DB_URL not set") }
    var featureFlags: Set<String> by Delegates.observable(emptySet()) { _, old, new ->
        logger.info("Feature flags changed: $old → $new")
    }
}
```

---

## Sealed Classes for State Machines

```kotlin
sealed class OrderState {
    data object Draft      : OrderState()
    data object Submitted  : OrderState()
    data class Processing(val trackingId: String) : OrderState()
    data class Delivered(val at: Instant)         : OrderState()
    data class Cancelled(val reason: String)      : OrderState()
}

// Transitions are explicit — illegal states unrepresentable
fun OrderState.submit(): OrderState = when (this) {
    is OrderState.Draft       -> OrderState.Submitted
    is OrderState.Submitted   -> error("Already submitted")
    else                      -> error("Cannot submit from $this")
}

// when is exhaustive — add a state and it breaks all switches
fun OrderState.label() = when (this) {
    is OrderState.Draft       -> "Draft"
    is OrderState.Submitted   -> "Submitted"
    is OrderState.Processing  -> "Processing (${trackingId})"
    is OrderState.Delivered   -> "Delivered"
    is OrderState.Cancelled   -> "Cancelled: $reason"
}
```

---

## DSL Builders: config that reads like prose

```kotlin
data class RetryPolicy(
    val maxAttempts: Int,
    val initialDelay: Duration,
    val multiplier: Double,
    val maxDelay: Duration,
)

@DslMarker annotation class RetryDsl

@RetryDsl
class RetryPolicyBuilder {
    var maxAttempts: Int     = 3
    var initialDelay: Duration = 100.milliseconds
    var multiplier: Double   = 2.0
    var maxDelay: Duration   = 30.seconds

    fun build() = RetryPolicy(maxAttempts, initialDelay, multiplier, maxDelay)
}

fun retryPolicy(block: RetryPolicyBuilder.() -> Unit) =
    RetryPolicyBuilder().apply(block).build()

// Usage — reads like intent, not construction
val policy = retryPolicy {
    maxAttempts  = 5
    initialDelay = 200.milliseconds
    maxDelay     = 1.minutes
}
```

---

## Reified Generics: no Class<T> parameters

```kotlin
// ❌ caller must pass the class
fun <T> deserialize(json: String, type: Class<T>): T = mapper.readValue(json, type)
val user = deserialize(json, User::class.java)

// ✅ type is known at call site
inline fun <reified T> deserialize(json: String): T = mapper.readValue(json, T::class.java)
val user = deserialize<User>(json)

// ✅ type-safe event bus
inline fun <reified T : Event> EventBus.on(crossinline handler: (T) -> Unit) =
    subscribe(T::class) { handler(it as T) }
```

---

## Stdlib You Should Know by Heart

```kotlin
// Builders — no mutableListOf + toList() dance
val names  = buildList  { add("Alice"); addAll(others) }
val lookup = buildMap   { put("key", "value") }
val label  = buildString { append("Hello, "); append(name); append("!") }

// Conditionals as expressions
val fee = if (user.isPremium) 0.0 else basePrice * 0.1

// Safe transformations
val port   = rawPort.toIntOrNull() ?: DEFAULT_PORT
val email  = input.takeIf { it.contains('@') } ?: throw InvalidEmailException(input)
val admins = users.mapNotNull { if (it.isAdmin) it else null }   // or:
val admins = users.filter { it.isAdmin }

// Splitting / grouping
val (active, inactive) = users.partition { it.isActive }
val byDepartment       = employees.groupBy { it.department }
val idToUser           = users.associate { it.id to it }

// Aggregation
val total    = orders.sumOf { it.amount }
val average  = scores.average()
val earliest = events.minByOrNull { it.timestamp }

// Accumulation
val runningTotals = amounts.runningFold(0.0) { acc, v -> acc + v }

// Sequences for lazy, large, or infinite data
generateSequence(1) { it + 1 }     // infinite: 1, 2, 3, ...
    .filter { it % 2 == 0 }
    .take(10)
    .toList()

// Repeat
repeat(3) { attempt -> retry(attempt) }

// Resource timing
val elapsed = measureTimeMillis { heavyWork() }

// Cache with computation
val cache = mutableMapOf<Key, Value>()
val value = cache.getOrPut(key) { computeExpensiveValue(key) }
```
