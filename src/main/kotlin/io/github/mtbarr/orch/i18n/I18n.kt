package io.github.mtbarr.orch.i18n

import io.github.mtbarr.orch.server.ServerProfileStore
import java.text.MessageFormat
import java.util.*

object I18n {
    private val baseName = "i18n.messages"
    private val bundles = ConcurrentHashMap<String, ResourceBundle>()

    fun message(guildId: String, key: String, vararg args: Any): String {
        val locale = ServerProfileStore.get(guildId)?.locale?.let { parseLocale(it) } ?: Locale("en")
        val bundle = bundles.computeIfAbsent(localeKey(locale)) {
            runCatching { ResourceBundle.getBundle(baseName, locale) }.getOrDefault(fallbackBundle())
        }
        val pattern = runCatching { bundle.getString(key) }.getOrDefault(
            fallbackBundle().getString(key) ?: key
        )
        return if (args.isEmpty()) pattern else MessageFormat.format(pattern, *args)
    }

    fun availableLocales(): List<String> = listOf("pt-BR", "en")

    private fun parseLocale(raw: String): Locale {
        val parts = raw.split('-', '_')
        return if (parts.size >= 2) Locale(parts[0], parts[1]) else Locale(parts[0])
    }

    private fun localeKey(locale: Locale): String = "${locale.language}_${locale.country}"

    private fun fallbackBundle(): ResourceBundle =
        ResourceBundle.getBundle(baseName, Locale("en"))

    private class ConcurrentHashMap<K, V> : java.util.concurrent.ConcurrentHashMap<K, V>()
}
