---
name: kotlin-clean-code
description: >
  Generates idiomatic, minimal, production-grade Kotlin (pure Kotlin, no Android/framework bias).
  Use this skill whenever the user asks to write, improve, refactor, optimize, review, or generate
  any Kotlin code — even casually ("make this better", "this is ugly", "how would you write this",
  "refactor this class", "clean this up"). Triggers on any Kotlin snippet or Kotlin task. Always
  apply proactively: produce the least code possible, best names, best structure, best coroutine
  usage, and maximum readability. Never produce Java-style Kotlin.
---

# Kotlin Clean Code Skill

> One rule above all: **write code the way a senior Kotlin developer would be proud to review.**
> Less code, clearer intent, zero noise.

---

## The 6 Laws (non-negotiable)

1. **`val` by default** — `var` requires justification. Immutability is not optional.
2. **One responsibility per class** — if you need "and" to describe a class, split it.
3. **Parameters on separate lines** when there are 2+, always trailing comma.
4. **Default values replace overloads** — never write two functions when one with defaults works.
5. **Names tell the story** — no `manager`, `helper`, `data`, `info`, `temp`, `obj`, `result`, `res`.
6. **The stdlib probably already does it** — check before writing anything from scratch.

---

## Naming: The Most Important Thing

```kotlin
// ❌ meaningless, abbreviated, noisy
fun procUsrDt(d: UserData, f: Boolean): List<Any>

// ✅ reads like a sentence
fun filterActiveUsers(users: List<User>, includeGuests: Boolean = false): List<User>
```

| Element | Rule | ✅ Good | ❌ Bad |
|---|---|---|---|
| Class | Noun, PascalCase | `OrderProcessor` | `OrderManager`, `OrderHelper` |
| Function | Verb, camelCase | `calculateDiscount()` | `discount()`, `doCalc()` |
| Boolean | Question form | `isExpired`, `hasAccess`, `canRetry` | `expired`, `access`, `retry` |
| `const val` | SCREAMING_SNAKE | `MAX_RETRIES` | `maxRetries`, `MAX_RETRY` |
| Lambda param | Expressive, not `it` when type isn't obvious | `users.filter { user -> user.isActive }` | `users.filter { it.x }` |
| Collections | Plural noun | `activeOrders`, `pendingUsers` | `list`, `data`, `items` |

---

## Function Signatures: One Param Per Line

```kotlin
// ❌ wall of parameters — impossible to read, diff, or review
fun createOrder(userId: String, productId: String, quantity: Int, discount: Double, isUrgent: Boolean): Order

// ✅ each param on its own line, trailing comma always
fun createOrder(
    userId: UserId,
    productId: ProductId,
    quantity: Int,
    discount: Double = 0.0,
    isUrgent: Boolean = false,
): Order

// ❌ multiple overloads for optional params
fun send(message: String) = send(message, false)
fun send(message: String, isUrgent: Boolean) = send(message, isUrgent, 3)
fun send(message: String, isUrgent: Boolean, maxRetries: Int) { ... }

// ✅ one function with defaults
fun send(
    message: String,
    isUrgent: Boolean = false,
    maxRetries: Int = 3,
) { ... }
```

---

## Class Cohesion: Small, Focused, Composed

```kotlin
// ❌ god class — does everything, cohesion zero
class UserService {
    fun register(email: String, password: String) { ... }
    fun login(email: String, password: String) { ... }
    fun sendWelcomeEmail(user: User) { ... }
    fun generateInvoice(user: User) { ... }
    fun validatePassword(password: String) { ... }
    fun hashPassword(password: String) { ... }
}

// ✅ each class owns one thing
class UserRegistrar(
    private val userRepository: UserRepository,
    private val passwordHasher: PasswordHasher,
    private val emailSender: EmailSender,
) {
    suspend fun register(
        email: EmailAddress,
        rawPassword: String,
    ): User {
        val user = User(email, passwordHasher.hash(rawPassword))
        userRepository.save(user)
        emailSender.sendWelcome(user)
        return user
    }
}

class PasswordHasher {
    fun hash(raw: String): HashedPassword = ...
    fun verify(raw: String, hashed: HashedPassword): Boolean = ...
}
```

---

## Null Safety: Elegant, Not Defensive

```kotlin
// ❌ Java-style null checks
if (user != null) {
    if (user.address != null) {
        sendTo(user.address!!)
    }
}

// ✅ safe-call chain
user?.address?.let { sendTo(it) }

// ✅ takeIf — filter with intent
val vipDiscount = order.takeIf { it.total > 500.0 }?.applyVipDiscount()

// ✅ Elvis for early return (prefer over nested ifs)
fun process(order: Order?) {
    val validOrder = order?.takeIf { it.isValid } ?: return
    // validOrder is non-null and valid here
}

// ✅ mapNotNull — filter + transform in one pass
val emails = users.mapNotNull { it.email }
```

---

## Coroutines: Structured, Non-Blocking, Scoped

```kotlin
// ❌ blocking inside a coroutine
suspend fun loadReport(): Report = heavyService.get().blockingGet()

// ❌ GlobalScope — unstructured, leaks
fun start() = GlobalScope.launch { doWork() }

// ❌ Thread.sleep inside coroutine
suspend fun poll() { while(true) { check(); Thread.sleep(1000) } }

// ✅ non-blocking IO
suspend fun loadReport(): Report = withContext(Dispatchers.IO) {
    heavyService.get()
}

// ✅ structured: scope comes from caller
class ReportScheduler(private val scope: CoroutineScope) {
    fun start() = scope.launch { poll() }
    private suspend fun poll() {
        while (isActive) {
            refresh()
            delay(1_000)
        }
    }
}

// ✅ parallel work with structured concurrency
suspend fun loadDashboard(userId: UserId): Dashboard = coroutineScope {
    val profile = async { profileService.load(userId) }
    val stats   = async { statsService.load(userId) }
    Dashboard(
        profile = profile.await(),
        stats = stats.await(),
    )
}

// ✅ errors as values
suspend fun safeLoad(id: UserId): Result<User> = runCatching { fetchUser(id) }
```

---

## Data Modelling: Sealed + Data Classes

```kotlin
// ❌ nullable fields to represent state — ambiguous, error-prone
class ApiResponse {
    var data: User? = null
    var error: String? = null
    var isLoading: Boolean = false
}

// ✅ sealed class — exhaustive, self-documenting
sealed class ApiResponse<out T> {
    data object Loading : ApiResponse<Nothing>()
    data class Success<T>(val data: T) : ApiResponse<T>()
    data class Error(val message: String, val cause: Throwable? = null) : ApiResponse<Nothing>()
}

// Exhaustive when — compiler catches missing cases
fun render(response: ApiResponse<User>) = when (response) {
    is ApiResponse.Loading        -> showSpinner()
    is ApiResponse.Success        -> showUser(response.data)
    is ApiResponse.Error          -> showError(response.message)
}
```

---

## Collections: Declarative Pipelines

```kotlin
// ❌ imperative mutation
val activeUserNames = mutableListOf<String>()
for (user in users) {
    if (user.isActive && user.age >= 18) {
        activeUserNames.add(user.name.uppercase())
    }
}

// ✅ pipeline — reads like the requirement
val activeUserNames = users
    .filter { it.isActive && it.age >= 18 }
    .map { it.name.uppercase() }

// ✅ sequence for large datasets (avoids intermediate lists)
val result = users
    .asSequence()
    .filter { it.isActive }
    .map { it.name }
    .take(100)
    .toList()

// ✅ groupBy, associate, partition — stdlib over manual loops
val byRole      = users.groupBy { it.role }
val idToUser    = users.associate { it.id to it }
val (admins, regular) = users.partition { it.isAdmin }
```

---

## Extension Functions: Add Behaviour, Not Inheritance

```kotlin
// ❌ utility object (Java mindset)
object StringUtils {
    fun toSlug(input: String) = input.lowercase().replace(' ', '-')
    fun isValidEmail(input: String) = input.contains('@')
}

// ✅ extensions — discoverable, composable
fun String.toSlug() = lowercase().replace(' ', '-')
fun String.isValidEmail() = contains('@') && contains('.')

// Extension on domain type
fun List<Order>.totalRevenue() = sumOf { it.total }
fun User.isEligibleForPromotion() = isActive && loyaltyPoints > 1000
```

---

## Anti-Patterns: Never Do These

```kotlin
// ❌ !! is almost always a design smell
val name = user!!.name                   // crash waiting to happen

// ❌ Boolean return with if/else
fun isAdult(age: Int): Boolean {
    return if (age >= 18) true else false
}
// ✅
fun isAdult(age: Int) = age >= 18

// ❌ redundant type annotation
val users: List<User> = listOf(alice, bob)
// ✅
val users = listOf(alice, bob)

// ❌ try/catch wrapping stdlib that already handles it
fun toInt(s: String) = try { s.toInt() } catch (e: Exception) { null }
// ✅
fun toInt(s: String) = s.toIntOrNull()

// ❌ Unit-returning lambda stored as variable (noise)
val action: () -> Unit = { doSomething() }
// ✅ just pass the reference
val action = ::doSomething

// ❌ object with only static-like functions
object MathHelper { fun square(n: Int) = n * n }
// ✅ top-level function
fun Int.squared() = this * this
```

---

## Pre-Submit Checklist

Before finalizing any Kotlin output, verify:

- [ ] Any `var`? Could it be `val`?
- [ ] Any `!!`? Replace with safe call, Elvis, or redesign.
- [ ] Function has 2+ params? Each on its own line with trailing comma.
- [ ] Multiple overloads? Collapse with default values.
- [ ] Any loop? Could it be a collection pipeline?
- [ ] Class does more than one thing? Split it.
- [ ] Any null-check with `if`? Replace with `?.let`, `?.takeIf`, or Elvis.
- [ ] Names contain: `manager`, `helper`, `data`, `info`, `util`, `temp`, `result`, `res`, single letters? Rename.
- [ ] Any coroutine blocking (`blockingGet`, `Thread.sleep`, `runBlocking` inside `suspend`)? Fix it.
- [ ] Could the stdlib already do this? (`runCatching`, `mapNotNull`, `firstOrNull`, `partition`, `associate`, `buildString`, `buildList`, `getOrElse`, `getOrPut`, `takeIf`, `takeUnless`…)

---

## Reference Files

- **`references/coroutines.md`** — Dispatchers, Flow, structured concurrency, cancellation, testing.
- **`references/patterns.md`** — Value classes, DSL builders, delegation, sealed state machines, reified generics.

Read when the task involves deep async work or structural design decisions.
