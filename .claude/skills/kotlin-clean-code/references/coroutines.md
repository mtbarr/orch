# Kotlin Coroutines — Reference

## Dispatchers: choose by workload

| Dispatcher | Use for | Never use for |
|---|---|---|
| `Dispatchers.Default` | CPU: sorting, parsing, crypto | IO, blocking calls |
| `Dispatchers.IO` | Blocking IO: DB, network, files | CPU-heavy work |
| `Dispatchers.Unconfined` | Unit tests only | Production code |

```kotlin
// Always expose suspend, always hide the dispatcher
suspend fun fetchUser(id: UserId): User = withContext(Dispatchers.IO) {
    userRepository.findById(id)
}
```

---

## Structured Concurrency

```kotlin
// Parallel decomposition — both fail together, scope is contained
suspend fun loadDashboard(userId: UserId): Dashboard = coroutineScope {
    val profile = async { profileService.load(userId) }
    val stats   = async { statsService.load(userId) }
    Dashboard(
        profile = profile.await(),
        stats = stats.await(),
    )
}

// Fire-and-forget: scope always from the caller, never GlobalScope
class SyncService(private val scope: CoroutineScope) {
    fun scheduleSync(item: Item) = scope.launch { sync(item) }
}
```

---

## Error Handling

```kotlin
// Recoverable errors as values
suspend fun tryFetchUser(id: UserId): Result<User> = runCatching { fetchUser(id) }

// Railway-oriented: chain operations that can fail
suspend fun processPayment(orderId: OrderId): Result<Receipt> =
    runCatching { fetchOrder(orderId) }
        .mapCatching { validateOrder(it) }
        .mapCatching { chargePayment(it) }

// Fold at the boundary (don't propagate Result everywhere)
processPayment(id).fold(
    onSuccess = { sendConfirmation(it) },
    onFailure = { notifyFailure(it.message) },
)

// SupervisorJob: sibling failures don't cancel each other
val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

// Unhandled errors in fire-and-forget
val errorHandler = CoroutineExceptionHandler { _, e -> logger.error("Unhandled", e) }
scope.launch(errorHandler) { riskyWork() }
```

---

## Flow

```kotlin
// Cold stream — each collector gets its own execution
fun priceUpdates(symbol: String): Flow<Price> = flow {
    while (true) {
        emit(priceApi.fetch(symbol))
        delay(1_000)
    }
}

// Operator chain
priceUpdates("BTC")
    .filter    { it.changePercent > 0 }
    .map       { it.toDisplayModel() }
    .catch     { e -> emit(Price.error(e)) }
    .collect   { render(it) }

// StateFlow: hot, always has a value, for UI state
private val _uiState = MutableStateFlow<UiState>(UiState.Loading)
val uiState: StateFlow<UiState> = _uiState.asStateFlow()

// SharedFlow: hot, for events (no replay by default)
private val _events = MutableSharedFlow<Event>()
val events: SharedFlow<Event> = _events.asSharedFlow()
```

---

## Cancellation: respect it always

```kotlin
// CPU loops must check cancellation
suspend fun processAll(items: List<Item>) {
    for (item in items) {
        ensureActive() // throws CancellationException if cancelled
        processItem(item)
    }
}

// Cleanup always runs — even on cancellation
suspend fun withResource(block: suspend (Resource) -> Unit) {
    val resource = acquire()
    try {
        block(resource)
    } finally {
        resource.release() // guaranteed
    }
}

// Timeout
val result = withTimeoutOrNull(5_000) { fetchData() } ?: fallback()
```

---

## Testing

```kotlin
// runTest: virtual time, no real delays
@Test
fun `retries three times before failing`() = runTest {
    val result = withRetry(maxAttempts = 3) { flakyCall() }
    assertEquals(expected, result)
}

// Inject TestDispatcher for deterministic scheduling
class ServiceTest {
    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun `processes in order`() = runTest(testDispatcher) {
        val service = MyService(testDispatcher)
        service.process()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(expected, service.state)
    }
}
```

---

## Flow vs Channel

| | Flow | Channel |
|---|---|---|
| Nature | Cold, per-collector | Hot, shared buffer |
| Back-pressure | Built-in (suspend) | Manual (capacity param) |
| Best for | Data streams, transformations | Producer-consumer pipelines |

```kotlin
// Channel: producer-consumer with buffering
val pipeline = Channel<WorkItem>(capacity = Channel.BUFFERED)
launch { for (item in pipeline) process(item) }
launch { items.forEach { pipeline.send(it) }; pipeline.close() }
```
