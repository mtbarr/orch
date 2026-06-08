package io.github.mtbarr.orch.util

import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.Member

fun String.containsAny(vararg needles: String, ignoreCase: Boolean = true): Boolean =
    needles.any { contains(it, ignoreCase = ignoreCase) }

fun String.splitNames(): List<String> =
    split(',', '\n')
        .map { it.trim().trim('`', '#') }
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }

val Throwable.userMessage: String
    get() = message ?: this::class.simpleName.orEmpty()

val Member.isAdminOrOwner: Boolean
    get() = hasPermission(Permission.ADMINISTRATOR) || isOwner
