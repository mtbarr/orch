package io.github.mtbarr.orch.agent

import io.github.mtbarr.orch.agent.tools.DiscordServerTools
import io.github.mtbarr.orch.config.Env
import io.github.mtbarr.orch.discord.DiscordAdminService
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteAction
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteStore
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderStore
import io.github.mtbarr.orch.util.toPromptResult
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import org.bson.Document
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI

class GroqPromptAgent(
    private val adminService: DiscordAdminService,
    private val pendingDeleteStore: PendingDeleteStore,
    private val pendingRoleReorderStore: PendingRoleReorderStore,
) {
    private var keyIndex = 0

    fun isConfigured(): Boolean = groqKeys().isNotEmpty()

    suspend fun run(
        guild: Guild,
        actor: Member,
        prompt: String,
        currentChannelName: String? = null
    ): PromptAgentResult {
        val apiKey = nextApiKey()
        val model = Env.get("GROQ_MODEL") ?: "groq/compound-mini"
        val responseText = requestPlan(apiKey, model, buildPlannerPrompt(guild, prompt, currentChannelName))
        val plan = parsePlan(responseText)

        if (plan.toolCalls.isEmpty()) {
            return PromptAgentResult(plan.message.ifBlank { "Não consegui transformar esse pedido em uma ação local." })
        }

        val tools = DiscordServerTools(guild, actor, adminService, pendingDeleteStore, pendingRoleReorderStore, currentChannelName)
        val messages = mutableListOf<String>()
        val capturedToolCalls = mutableListOf<StoredToolCall>()
        var pendingDeleteAction: PendingDeleteAction? = null
        var pendingRoleReorderAction: PendingRoleReorderAction? = null

        for (toolCall in plan.toolCalls.take(8)) {
            capturedToolCalls.add(StoredToolCall(toolCall.toolName, toolCall.params))
            val result = executeTool(tools, toolCall.toolName, toolCall.params)
            pendingDeleteAction = pendingDeleteAction ?: result.pendingDeleteAction
            pendingRoleReorderAction = pendingRoleReorderAction ?: result.pendingRoleReorderAction
            messages.add(result.message)
        }

        return PromptAgentResult(
            message = messages.joinToString("\n").ifBlank { plan.message.ifBlank { "Processado via Groq." } },
            pendingDeleteAction = pendingDeleteAction,
            pendingRoleReorderAction = pendingRoleReorderAction,
            cacheable = false,
            toolCalls = capturedToolCalls,
        )
    }

    private fun nextApiKey(): String {
        val keys = groqKeys()
        require(keys.isNotEmpty()) { "Defina GROQ_API_KEY ou GROQ_API_KEYS para usar fallback Groq." }
        return synchronized(this) {
            val selected = keys[keyIndex % keys.size]
            keyIndex = (keyIndex + 1) % keys.size
            selected
        }
    }

    private fun groqKeys(): List<String> = buildList {
        Env.get("GROQ_API_KEYS")
            ?.split(',', ';', '\n')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.let(::addAll)
        Env.get("GROQ_API_KEY")?.trim()?.takeIf { it.isNotBlank() }?.let(::add)
    }.distinct()

    private fun requestPlan(apiKey: String, model: String, plannerPrompt: String): String {
        val body = Document().apply {
            put("model", model)
            put("temperature", 0)
            put("max_tokens", 700)
            put(
                "messages", listOf(
                    Document("role", "system").append("content", "Return only valid JSON. Do not use markdown."),
                    Document("role", "user").append("content", plannerPrompt),
                )
            )
        }.toJson()

        return try {
            val connection = URI.create("https://api.groq.com/openai/v1/chat/completions").toURL()
                .openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Authorization", "Bearer $apiKey")
            connection.setRequestProperty("Content-Type", "application/json")

            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (status !in 200..299) {
                val detail = raw.take(300).ifBlank { "sem corpo de resposta" }
                throw RuntimeException("Groq indisponível: HTTP $status — $detail")
            }

            val document = Document.parse(raw)
            val choices = document.getList("choices", Document::class.java)
                ?: document.getList("choices", Map::class.java)?.map { mapToDocument(it) }
            val first = choices?.firstOrNull()
                ?: return raw.take(500)
            val message = first.get("message", Document::class.java)
                ?: (first as? Map<*, *>)?.get("message")?.let { if (it is Map<*, *>) mapToDocument(it) else null }
                ?: return raw.take(500)
            message.getString("content") ?: raw.take(500)
        } catch (e: SocketTimeoutException) {
            throw RuntimeException("Groq indisponível: tempo limite excedido ao aguardar resposta da API.", e)
        } catch (e: RuntimeException) {
            throw e
        } catch (e: Exception) {
            throw RuntimeException("Groq indisponível: erro de rede — ${e.message ?: e::class.simpleName}", e)
        }
    }

    private fun buildPlannerPrompt(guild: Guild, prompt: String, currentChannelName: String?): String {
        val categories = guild.categories.take(20).joinToString(", ") { it.name }
        val channels = guild.channels.take(40).joinToString(", ") { it.name }
        val roles = adminService.listEditableRoles(guild).take(20).joinToString(", ") { it.name }
        return """
            Convert the user request into Discord admin tool calls.
            Supported tools and params:
            - createTextChannel: name, categoryName
            - createVoiceChannel: name, categoryName
            - createForumChannel: name, categoryName
            - createCategory: name
            - createGroup: name
            - listRoles: (no params)
            - editChannel: channelName, newName, newTopic, newCategoryName, isNsfw, slowmodeSeconds
            - editCategory: categoryName, newName
            - restrictCategoryMessagingToAdmins: categoryName
            - editRoleColor: roleName, hexOrColorName
            - editRolePermissions: roleName, permissionsToGrant, permissionsToRevoke
            - reorderRolesTopToBottom: roleNamesTopToBottom
            - autoReorderRolesByHeuristics: (no params)
            - banMember: userId, reason
            - deleteChannel: name
            - deleteCategory: name
            - deleteChannelsByNames: names
            - deleteChannelsContaining: nameContains, exceptNames
            - deleteAllChannelsExcept: exceptNames
            - deleteCategoriesByNames: names
            - deleteAllCategoriesExcept: exceptNames
            - deleteCategoriesContaining: nameContains, exceptNames

            Safety rules:
            - Never invent existing channel/category/role names. Use server context when editing/deleting.
            - For category with channels inside, call createCategory first, then createTextChannel for each child using categoryName.
            - If the user asks only administrators/admins to talk/send messages in a category, use restrictCategoryMessagingToAdmins.
            - Return only JSON in this shape: {"message":"short pt-BR response","toolCalls":[{"toolName":"createCategory","params":{"name":"Info"}}]}
            - If unsure, return {"message":"Não entendi o pedido sem IA principal.","toolCalls":[]}.

            Current channel: ${currentChannelName.orEmpty()}
            Existing categories: [$categories]
            Existing channels: [$channels]
            Editable roles: [$roles]

            User request: $prompt
        """.trimIndent()
    }

    private fun parsePlan(text: String): GroqPlan {
        val json = extractJsonObject(text)
        val document = runCatching { Document.parse(json) }.getOrElse {
            return GroqPlan(message = text.take(300), toolCalls = emptyList())
        }
        val message = document.getString("message") ?: "Processado via Groq."
        val calls = (document.getList("toolCalls", Document::class.java)
            ?: document.getList("toolCalls", Map::class.java)?.map { mapToDocument(it) })
            .orEmpty()
            .mapNotNull { item ->
                val call = if (item is Document) item else mapToDocument(item as Map<*, *>)
                val toolName = call.getString("toolName") ?: return@mapNotNull null
                val paramsDoc = call.get("params", Document::class.java)
                    ?: (call["params"] as? Map<*, *>)?.let { mapToDocument(it) }
                    ?: Document()
                GroqToolCall(
                    toolName = toolName,
                    params = paramsDoc.entries.associate { (key, value) -> key to (value?.toString() ?: "") },
                )
            }
        return GroqPlan(message, calls)
    }

    private fun extractJsonObject(text: String): String {
        val fencePattern = Regex("```(?:json)?\\s*([\\s\\S]*?)\\s*```")
        val fenceMatch = fencePattern.find(text)
        if (fenceMatch != null) {
            val inner = fenceMatch.groupValues[1].trim()
            if (inner.startsWith("{")) return inner
        }

        val firstBrace = text.indexOf('{')
        val lastBrace = text.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return text.substring(firstBrace, lastBrace + 1)
        }

        return text
    }

    private suspend fun executeTool(
        tools: DiscordServerTools,
        toolName: String,
        params: Map<String, String>
    ): PromptAgentResult {
        val result = when (toolName) {
            "createTextChannel" -> tools.createTextChannel(params.name(), params.opt("categoryName"))
            "createVoiceChannel" -> tools.createVoiceChannel(params.name(), params.opt("categoryName"))
            "createForumChannel" -> tools.createForumChannel(params.name(), params.opt("categoryName"))
            "createCategory" -> tools.createCategory(params.name())
            "createGroup" -> tools.createGroup(params.name())
            "listRoles" -> tools.listRoles()
            "editRoleColor" -> tools.editRoleColor(
                params.name("roleName"),
                params.opt("hexOrColorName") ?: params.name("hexColor")
            )

            "editRolePermissions" -> tools.editRolePermissions(
                params.name("roleName"),
                params.opt("permissionsToGrant"),
                params.opt("permissionsToRevoke")
            )

            "reorderRolesTopToBottom" -> tools.reorderRolesTopToBottom(params.name("roleNamesTopToBottom"))
            "autoReorderRolesByHeuristics" -> tools.autoReorderRolesByHeuristics()
            "banMember" -> tools.banMember(params.name("userId"), params.name("reason"))
            "editChannel" -> tools.editChannel(
                channelName = params.name("channelName"),
                newName = params.optBlank("newName"),
                newTopic = params.optBlank("newTopic"),
                newCategoryName = params.optBlank("newCategoryName"),
                isNsfw = params.optBlank("isNsfw")?.toBooleanStrictOrNull(),
                slowmodeSeconds = params.optBlank("slowmodeSeconds")?.toIntOrNull(),
            )

            "editCategory" -> tools.editCategory(params.name("categoryName"), params.name("newName"))
            "restrictCategoryMessagingToAdmins" -> tools.restrictCategoryMessagingToAdmins(params.name("categoryName"))
            "deleteChannel" -> tools.deleteChannel(params.name())
            "deleteCategory" -> tools.deleteCategory(params.name())
            "deleteChannelsByNames" -> tools.deleteChannelsByNames(params.name("names"))
            "deleteChannelsContaining" -> tools.deleteChannelsContaining(
                params.name("nameContains"),
                params.name("exceptNames")
            )

            "deleteAllChannelsExcept" -> tools.deleteAllChannelsExcept(params.name("exceptNames"))
            "deleteCategoriesByNames" -> tools.deleteCategoriesByNames(params.name("names"))
            "deleteAllCategoriesExcept" -> tools.deleteAllCategoriesExcept(params.name("exceptNames"))
            "deleteCategoriesContaining" -> tools.deleteCategoriesContaining(
                params.name("nameContains"),
                params.name("exceptNames")
            )

            else -> mapOf("status" to "error", "error" to "Tool `$toolName` nao suportada pelo fallback Groq.")
        }
        return result.toPromptResult(pendingDeleteStore, pendingRoleReorderStore, cacheable = false)
    }

    private fun Map<String, String>.name(key: String = "name"): String = this[key].orEmpty()
    private fun Map<String, String>.opt(key: String): String? = this[key]?.takeIf { it.isNotBlank() }
    private fun Map<String, String>.optBlank(key: String): String? = this[key]

    private fun mapToDocument(map: Map<*, *>): Document {
        val doc = Document()
        map.forEach { (k, v) -> doc.put(k.toString(), v) }
        return doc
    }

    private data class GroqPlan(val message: String, val toolCalls: List<GroqToolCall>)
    private data class GroqToolCall(val toolName: String, val params: Map<String, String>)
}