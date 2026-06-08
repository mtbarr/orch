package io.github.mtbarr.orch.agent

import com.google.adk.kt.agents.Instruction
import com.google.adk.kt.agents.LlmAgent
import com.google.adk.kt.models.Gemini
import com.google.adk.kt.runners.InMemoryRunner
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.GenerateContentConfig
import com.google.adk.kt.types.Role
import com.google.adk.kt.types.ThinkingConfig
import io.github.mtbarr.orch.agent.tools.DiscordServerTools
import io.github.mtbarr.orch.agent.tools.generatedTools
import io.github.mtbarr.orch.config.Env
import io.github.mtbarr.orch.discord.DiscordAdminService
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteAction
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteStore
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderStore
import io.github.mtbarr.orch.util.containsAny
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import net.dv8tion.jda.api.entities.Role as JdaRole
import net.dv8tion.jda.api.entities.channel.concrete.Category
import java.util.UUID
import kotlinx.coroutines.delay

class DiscordPromptAgent(
    private val adminService: DiscordAdminService,
    private val pendingDeleteStore: PendingDeleteStore,
    private val pendingRoleReorderStore: PendingRoleReorderStore,
) {
    suspend fun run(guild: Guild, actor: Member, prompt: String, currentChannelName: String? = null): PromptAgentResult {
        val tools = DiscordServerTools(guild, actor, adminService, pendingDeleteStore, pendingRoleReorderStore, currentChannelName)
        val agent = LlmAgent(
            name = "discord_server_admin",
            description = "Administra um servidor Discord usando tools JDA.",
            model = Gemini(
                name = Env.get("GEMINI_MODEL") ?: "gemini-2.5-flash-lite",
                apiKey = Env.require("GOOGLE_API_KEY", "Defina GOOGLE_API_KEY para usar o Google ADK/Gemini."),
            ),
            instruction = Instruction(
                """
                Adm Discord via tools. Use tools para toda acao administrativa.
                - Criacao: createTextChannel/VoiceChannel requer categoryName vazio se sem categoria; OBRIGATORIO se houver.
                - Delecao: ferramentas de delete geram confirmacao.
                - Permissoes de categoria: se pedirem para somente admins/administradores falarem numa categoria, use restrictCategoryMessagingToAdmins.
                - Cargos: chame listRoles antes de editar. Cores: converta nome>hex sozinho, nunca pergunte hex.
                - Ordem: explicita=reorderRoles, heuristica=autoReorderRolesByHeuristics.
                - Edicao: use editChannel/editCategory com params vazios para o que nao alterar.
                - Resposta curta em portugues, sem explicar raciocinio.
                - Seguranca: nao invente nomes/IDs. Ban exige ID numerico.
                """.trimIndent()
            ),
            tools = tools.generatedTools(),
            generateContentConfig = GenerateContentConfig(
                maxOutputTokens = 300,
                thinkingConfig = ThinkingConfig(
                    includeThoughts = false,
                    thinkingBudget = 0,
                ),
            ),
            includeContents = LlmAgent.IncludeContents.NONE,
        )
        val runner = InMemoryRunner(agent, appName = "orch-discord")

        var attempts = 0
        val maxAttempts = 2
        var lastException: Exception? = null

        while (attempts < maxAttempts) {
            attempts++
            var lastText: String? = null
            var finalText: String? = null
            val toolResults = mutableListOf<String>()
            val capturedToolCalls = mutableListOf<StoredToolCall>()
            var pendingDeleteAction: PendingDeleteAction? = null
            var pendingRoleReorderAction: PendingRoleReorderAction? = null

            try {
                runner.runAsync(
                    userId = actor.id,
                    sessionId = UUID.randomUUID().toString(),
                    newMessage = Content.fromText(Role.USER, buildPromptWithContext(guild, prompt, currentChannelName)),
                ).collect { event ->
                    event.content?.parts?.forEach { part ->
                        part.text?.takeIf { it.isNotBlank() }?.let { text ->
                            lastText = text
                            if (event.isFinalResponse) finalText = text
                        }
                        part.functionCall?.let { fc ->
                            capturedToolCalls.add(
                                StoredToolCall(
                                    toolName = fc.name,
                                    params = fc.args.entries.associate { (k, v) ->
                                        k to (v?.toString() ?: "")
                                    }
                                )
                            )
                        }
                        part.functionResponse?.response?.let { response ->
                            findString(response, "result")?.let(toolResults::add)
                            findString(response, "error")?.let { toolResults.add("Erro: $it") }
                            findString(response, "confirmationId")
                                ?.let(pendingDeleteStore::get)
                                ?.let { pendingDeleteAction = it }
                            findString(response, "roleReorderConfirmationId")
                                ?.let(pendingRoleReorderStore::get)
                                ?.let { pendingRoleReorderAction = it }
                        }
                    }
                }

                return PromptAgentResult(
                    message = finalText ?: lastText ?: toolResults.lastOrNull() ?: "Prompt processado sem resposta textual.",
                    pendingDeleteAction = pendingDeleteAction,
                    pendingRoleReorderAction = pendingRoleReorderAction,
                    cacheable = toolResults.isEmpty() && pendingDeleteAction == null && pendingRoleReorderAction == null,
                    toolCalls = capturedToolCalls,
                )
            } catch (e: RuntimeException) {
                lastException = e
                val msg = e.message ?: ""
                val isQuota = msg.contains("Quota Exceeded", ignoreCase = true) ||
                        msg.contains("quota limit", ignoreCase = true) ||
                        msg.contains("Resource has been exhausted", ignoreCase = true) ||
                        msg.contains("rate limit", ignoreCase = true) ||
                        msg.contains("429", ignoreCase = true)

                if (isQuota) {
                    val retrySeconds = extractRetrySeconds(msg)
                    System.err.println("[Gemini Rate Limit] Quota exceeded. retryAfter=${retrySeconds}s. Tentativa $attempts/$maxAttempts")
                    if (retrySeconds > 10 || attempts >= maxAttempts) {
                        throw RuntimeException("IA indisponível. Cota do Google excedida. Tente novamente em ${retrySeconds.toInt()}s.")
                    }
                    delay((retrySeconds * 1000).toLong() + 500L)
                    continue
                }
                throw e
            }
        }

        throw lastException ?: RuntimeException("O serviço de inteligência artificial está temporariamente indisponível. Por favor, tente novamente em alguns instantes.")
    }

    private fun buildPromptWithContext(guild: Guild, prompt: String, currentChannelName: String?): String {
        val norm = prompt.lowercase()
        val contextParts = mutableListOf<String>()

        currentChannelName?.let { contextParts.add("canal atual = $it") }
        injectRolesContext(contextParts, norm, guild)
        injectChannelContext(contextParts, norm, guild)

        if (contextParts.size == 1 && currentChannelName != null) {
            return "Contexto do Servidor:\n${contextParts[0]}\n\nPedido do usuário: $prompt"
        }
        if (contextParts.isEmpty()) return prompt
        return "Contexto do Servidor:\n${contextParts.joinToString("\n")}\n\nPedido do usuário: $prompt"
    }

    private fun injectRolesContext(parts: MutableList<String>, norm: String, guild: Guild) {
        if (!norm.containsAny("cargo", "cargos", "role", "roles", "permissao", "permissão", "permissoes", "permissões", "hierarquia", "cor", "cores", "color")) return
        val roles = adminService.listEditableRoles(guild)
        if (roles.isEmpty()) return
        val rolesStr = roles.take(15).joinToString(", ") { role ->
            val colorHex = if (role.colorRaw == JdaRole.DEFAULT_COLOR_RAW) "sem cor" else "#%06X".format(role.colorRaw)
            "${role.name} (pos:${role.position}, cor:$colorHex)"
        }
        parts.add("Cargos editáveis (topo>base): [$rolesStr]")
    }

    private fun injectChannelContext(parts: MutableList<String>, norm: String, guild: Guild) {
        if (!norm.containsAny("canal", "canais", "categoria", "categorias", "channel", "channels", "category", "categories", "renomeie", "renomear", "deletar", "excluir", "apagar", "mova", "mover", "slowmode")) return
        val categories = guild.categories.take(10).joinToString(", ") { it.name }
        val channels = guild.channels.filter { it !is Category }.take(20).joinToString(", ") {
            val prefix = if (it.type.isAudio) "🔊" else "#"
            "$prefix${it.name}"
        }
        if (categories.isNotEmpty()) parts.add("Categorias: [$categories]")
        if (channels.isNotEmpty()) parts.add("Canais: [$channels]")
    }

    private fun findString(value: Any?, key: String): String? {
        if (value !is Map<*, *>) return null

        (value[key] as? String)?.let { return it }

        return value.values.firstNotNullOfOrNull { nested -> findString(nested, key) }
    }

    private fun extractRetrySeconds(msg: String): Double {
        val match = Regex("retry in (\\d+(?:\\.\\d+)?)\\s*s", RegexOption.IGNORE_CASE).find(msg)
        return match?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 3.0
    }
}