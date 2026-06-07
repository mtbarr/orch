package io.github.mtbarr.orch.config

import io.github.cdimascio.dotenv.Dotenv

object Env {
    private val dotenv = Dotenv.configure()
        .ignoreIfMalformed()
        .ignoreIfMissing()
        .load()

    fun get(name: String): String? =
        System.getenv(name)?.takeIf { it.isNotBlank() }
            ?: dotenv[name]?.takeIf { it.isNotBlank() }

    fun require(name: String, message: String): String =
        get(name) ?: error(message)
}
