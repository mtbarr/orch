package io.github.mtbarr.orch.agent

import com.google.adk.kt.agents.Instruction
import com.google.adk.kt.agents.LlmAgent
import com.google.adk.kt.models.Gemini
import com.google.adk.kt.runners.InMemoryRunner
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.Role
import io.github.mtbarr.orch.agent.tools.DiscordServerTools
import io.github.mtbarr.orch.agent.tools.generatedTools
import io.github.mtbarr.orch.config.Env
import io.github.mtbarr.orch.discord.DiscordAdminService
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteAction
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteStore
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderStore
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import java.util.*

class DiscordPromptAgent(
    private val adminService: DiscordAdminService,
    private val pendingDeleteStore: PendingDeleteStore,
    private val pendingRoleReorderStore: PendingRoleReorderStore,
) {
    suspend fun run(guild: Guild, actor: Member, prompt: String, currentChannelName: String? = null): PromptAgentResult {
        val tools = DiscordServerTools(guild, actor, adminService, pendingDeleteStore, pendingRoleReorderStore)
        val agent = LlmAgent(
            name = "discord_server_admin",
            description = "Administra um servidor Discord usando tools JDA.",
            model = Gemini(
                name = Env.get("GEMINI_MODEL") ?: "gemini-2.5-flash-lite",
                apiKey = Env.require("GOOGLE_API_KEY", "Defina GOOGLE_API_KEY para usar o Google ADK/Gemini."),
            ),
            instruction = Instruction(
                """
                Voce administra um servidor Discord usando apenas as tools disponiveis.
                Interprete o pedido do usuario e chame a tool correta.
                Voce pode criar canais de texto, canais de voz, categorias, grupos/cargos, banir usuarios, editar cargos, editar canais/categorias e preparar exclusao de canais/categorias.
                Se nenhuma acao administrativa for necessária, use respondDirectly com uma resposta curta.

                == Exclusao de canais ==
                Ao excluir um ou varios canais/categorias, use a tool de delete apropriada. A exclusao nao acontece imediatamente: o usuario precisa confirmar em uma etapa separada.
                Para pedidos como "delete todos os canais exceto X", use deleteAllChannelsExcept com o nome exato das excecoes.
                Para pedidos como "delete canais que contem X exceto Y", use deleteChannelsContaining.
                Para pedidos com uma lista de canais, use deleteChannelsByNames.

                == Exclusao de categorias ==
                Para pedidos como "delete todas as categorias exceto X", use deleteAllCategoriesExcept com o nome exato das excecoes.
                Para pedidos como "delete categorias que contem X exceto Y", use deleteCategoriesContaining.
                Para pedidos com uma lista de categorias, use deleteCategoriesByNames.

                == Edicao de cargos ==
                Antes de editar um cargo, chame listRoles para ver os cargos existentes, suas cores atuais e permissoes.
                Para mudar a cor de um cargo, use editRoleColor com o nome do cargo e a cor em formato #RRGGBB.
                Quando o usuario pedir uma cor pelo nome (ex: "vermelho", "azul", "verde", "roxo", "laranja", "rosa", "amarelo", "branco", "preto"),
                voce DEVE converter para hexadecimal sozinho. Exemplos: vermelho=#E74C3C, azul=#3498DB, verde=#2ECC71, roxo=#9B59B6,
                laranja=#E67E22, rosa=#E91E63, amarelo=#F1C40F, branco=#FFFFFF, preto=#010101, ciano=#1ABC9C, dourado=#F1C40F, prata=#95A5A6.
                Nunca pergunte o hex ao usuario se ele ja descreveu a cor desejada.
                Para conceder ou revogar permissoes de um cargo, use editRolePermissions. As permissoes usam nomes do Discord como MANAGE_CHANNELS, SEND_MESSAGES, BAN_MEMBERS, etc.
                Para modificar a hierarquia/ordem dos cargos com uma ordem explicitamente informada, use reorderRolesTopToBottom com os cargos do mais alto para o mais baixo.
                Se o usuario pedir para voce decidir/inferir/organizar uma hierarquia que faca sentido, NAO analise manualmente e NAO chame listRoles: chame diretamente autoReorderRolesByHeuristics. Essa tool aplica uma heuristica em codigo e exige confirmação do usuario.

                == Edicao de canais e categorias ==
                Para editar um unico canal (nome, topico, NSFW, slowmode, categoria), use editChannel.
                Para editar uma unica categoria (nome), use editCategory.
                Para editar varios canais de uma vez com as mesmas alteracoes, use editMultipleChannels.
                Para editar varias categorias de uma vez com as mesmas alteracoes, use editMultipleCategories.

                == Regras gerais ==
                Priorize latencia baixa: nao explique raciocinio, nao faca analise passo a passo e use no maximo uma frase curta depois das tools.
                Se o usuario disser "este canal", "esse canal" ou "desse canal", use o canal atual informado no contexto como excecao ou alvo, conforme o pedido.
                Nunca invente IDs de usuarios, nomes de canais ou categorias.
                Para banir, use apenas IDs numericos explicitamente fornecidos pelo usuario.
                Se o pedido for ambiguo ou perigoso, explique o que falta em vez de chamar tools.
                Depois de chamar uma tool, responda em portugues com um resumo curto do resultado.
                """.trimIndent()
            ),
            tools = tools.generatedTools(),
            includeContents = LlmAgent.IncludeContents.NONE,
        )
        val runner = InMemoryRunner(agent, appName = "orch-discord")

        var lastText: String? = null
        var finalText: String? = null
        val toolResults = mutableListOf<String>()
        var pendingDeleteAction: PendingDeleteAction? = null
        var pendingRoleReorderAction: PendingRoleReorderAction? = null

        runner.runAsync(
            userId = actor.id,
            sessionId = UUID.randomUUID().toString(),
            newMessage = Content.fromText(Role.USER, buildPrompt(prompt, currentChannelName)),
        ).collect { event ->
            event.content?.parts?.forEach { part ->
                part.text?.takeIf { it.isNotBlank() }?.let { text ->
                    lastText = text
                    if (event.isFinalResponse) finalText = text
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
        )
    }

    private fun buildPrompt(prompt: String, currentChannelName: String?): String {
        if (currentChannelName.isNullOrBlank()) return prompt

        return """
            Contexto do Discord:
            - Canal atual onde o comando foi executado: $currentChannelName

            Pedido do usuario:
            $prompt
        """.trimIndent()
    }

    private fun findString(value: Any?, key: String): String? {
        if (value !is Map<*, *>) return null

        (value[key] as? String)?.let { return it }

        return value.values.firstNotNullOfOrNull { nested -> findString(nested, key) }
    }
}

data class PromptAgentResult(
    val message: String,
    val pendingDeleteAction: PendingDeleteAction? = null,
    val pendingRoleReorderAction: PendingRoleReorderAction? = null,
    val cacheable: Boolean = false,
)
