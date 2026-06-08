package io.github.mtbarr.orch.agent

import io.github.mtbarr.orch.config.Env
import io.github.mtbarr.orch.ratelimit.AdaptiveRateLimiter
import io.github.mtbarr.orch.ratelimit.RateLimitResult
import io.github.mtbarr.orch.util.userMessage
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member

class PromptOrchestrator(
    private val promptAgent: DiscordPromptAgent,
    private val groqAgent: GroqPromptAgent,
    private val rateLimiter: AdaptiveRateLimiter,
) {
    suspend fun execute(
        guild: Guild, member: Member, prompt: String, channelName: String, llmContext: String?,
    ): PromptAgentResult {
        val mode = if (llmContext.isNullOrBlank()) "slash" else "session"
        val llmPrompt = buildLlmPrompt(prompt, llmContext)
        val primary = resolveProvider()

        return if (primary == "groq" && groqAgent.isConfigured()) {
            runCatching { callGroq(guild, member, llmPrompt, channelName, mode, prompt) }
                .getOrElse { e ->
                    log(guild.id, member.id, channelName, mode, "GROQ", prompt, "failed: ${e.userMessage} -> Gemini fallback")
                    runCatching { callGemini(guild, member, llmPrompt, channelName, mode, prompt) }
                        .getOrElse { geminiError ->
                            log(guild.id, member.id, channelName, mode, "GEMINI", prompt, "fallback also failed: ${geminiError.userMessage}")
                            PromptAgentResult("Ambos provedores de IA falharam. Tente novamente mais tarde.")
                        }
                }
        } else {
            callGeminiWithGroqFallback(guild, member, llmPrompt, channelName, mode, prompt)
        }
    }

    private suspend fun callGroq(
        guild: Guild, member: Member, llmPrompt: String, channelName: String,
        mode: String, prompt: String,
    ): PromptAgentResult = groqAgent.run(guild, member, llmPrompt, channelName).also {
        log(guild.id, member.id, channelName, mode, "GROQ", prompt)
    }

    private suspend fun callGemini(
        guild: Guild, member: Member, llmPrompt: String, channelName: String,
        mode: String, prompt: String,
    ): PromptAgentResult = promptAgent.run(guild, member, llmPrompt, channelName).also {
        log(guild.id, member.id, channelName, mode, "GEMINI", prompt)
    }

    private suspend fun callGeminiWithGroqFallback(
        guild: Guild, member: Member, llmPrompt: String, channelName: String,
        mode: String, prompt: String,
    ): PromptAgentResult {
        return when (val rl = rateLimiter.acquire()) {
            RateLimitResult.Allowed -> {
                runCatching {
                    callGemini(guild, member, llmPrompt, channelName, mode, prompt)
                }.getOrElse { e ->
                    val msg = e.message.orEmpty()
                    if ("Quota" in msg || "429" in msg || "cota" in msg.lowercase()) {
                        rateLimiter.onQuotaExceeded()
                    }
                    log(guild.id, member.id, channelName, mode, "GEMINI", prompt, "error: ${e.userMessage} -> Groq fallback")
                    groqFallback(guild, member, llmPrompt, channelName, mode, prompt, "IA temporariamente indisponível.")
                }
            }
            is RateLimitResult.Throttled -> {
                log(guild.id, member.id, channelName, mode, "RATE_LIMIT", prompt, "throttled retryAfter=${rl.retryAfterSeconds}s -> Groq fallback")
                groqFallback(guild, member, llmPrompt, channelName, mode, prompt, "Muitas chamadas a IA. Tente novamente em ${rl.retryAfterSeconds}s.")
            }
            is RateLimitResult.Cooldown -> {
                log(guild.id, member.id, channelName, mode, "COOLDOWN", prompt, "retryAfter=${rl.retryAfterSeconds}s -> Groq fallback")
                groqFallback(guild, member, llmPrompt, channelName, mode, prompt, "IA em pausa por ${rl.retryAfterSeconds}s. Use comandos diretos.")
            }
            is RateLimitResult.DailyCapExhausted -> {
                log(guild.id, member.id, channelName, mode, "DAILY_CAP", prompt)
                groqFallback(guild, member, llmPrompt, channelName, mode, prompt, "Limite diario de IA atingido. Tente amanha.")
            }
        }
    }

    private suspend fun groqFallback(
        guild: Guild, member: Member, llmPrompt: String, channelName: String,
        mode: String, prompt: String, rateLimitMessage: String,
    ): PromptAgentResult {
        if (!groqAgent.isConfigured()) return PromptAgentResult(rateLimitMessage)
        log(guild.id, member.id, channelName, mode, "FALLBACK", prompt, "gemini->groq")
        return runCatching {
            groqAgent.run(guild, member, llmPrompt, channelName)
        }.getOrElse { groqError ->
            log(guild.id, member.id, channelName, mode, "ERROR", prompt, "groqFallback also failed: ${groqError.userMessage}")
            PromptAgentResult(rateLimitMessage)
        }
    }

    private fun buildLlmPrompt(prompt: String, llmContext: String?): String {
        if (llmContext.isNullOrBlank()) return prompt
        return "Contexto recente da sessao privada:\n$llmContext\n\nMensagem atual do usuario:\n$prompt"
    }

    private fun resolveProvider(): String {
        val defaultProvider = if (groqAgent.isConfigured()) "groq" else "gemini"
        return (Env.get("LLM_PROVIDER") ?: Env.get("AI_PROVIDER") ?: defaultProvider).lowercase()
    }

    companion object {
        fun log(
            guildId: String, actorId: String, channelName: String, mode: String,
            source: String, prompt: String, detail: String = "",
        ) {
            val promptPreview = prompt.replace(Regex("\\s+"), " ").trim().take(180)
            val detailSuffix = detail.takeIf { it.isNotBlank() }
                ?.let { " detail=${it.replace(Regex("\\s+"), " ").take(180)}" } ?: ""
            println("[PromptRoute] source=$source mode=$mode guild=$guildId actor=$actorId channel=$channelName$detailSuffix prompt=\"$promptPreview\"")
        }
    }
}
