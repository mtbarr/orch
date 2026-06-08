package io.github.mtbarr.orch.persistence

/** Represents a channel that was hidden (moved to _trash) instead of hard-deleting it. */
data class SoftDeletedChannel(
    val channelId: String = "",
    val guildId: String = "",
    val channelName: String = "",
    val channelType: String = "",
    val originalCategoryId: String? = null,
    val deletedAt: Long = System.currentTimeMillis(),
    val deletedById: String = "",
)
