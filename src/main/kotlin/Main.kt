package io.github.mtbarr.orch

import dev.minn.jda.ktx.coroutines.await
import dev.minn.jda.ktx.events.listener
import dev.minn.jda.ktx.jdabuilder.light
import io.github.mtbarr.orch.agent.DiscordPromptAgent
import io.github.mtbarr.orch.config.Env
import io.github.mtbarr.orch.discord.DiscordAdminService
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteAction
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteStore
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderStore
import io.github.mtbarr.orch.prompt.DebounceResult
import io.github.mtbarr.orch.prompt.FastPromptProcessor
import io.github.mtbarr.orch.prompt.PromptDebouncer
import io.github.mtbarr.orch.prompt.PromptResponseCache
import io.github.mtbarr.orch.ratelimit.PromptRateLimiter
import io.github.mtbarr.orch.ratelimit.RateLimitResult
import net.dv8tion.jda.api.components.actionrow.ActionRow
import net.dv8tion.jda.api.components.buttons.Button
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.OnlineStatus
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.interactions.InteractionHook
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions
import net.dv8tion.jda.api.interactions.commands.OptionType
import net.dv8tion.jda.api.interactions.commands.build.Commands

fun main() {
    val token = Env.require(
        "DISCORD_TOKEN",
        "Defina DISCORD_TOKEN com o token do bot do Discord."
    )

    val adminService = DiscordAdminService()
    val pendingDeleteStore = PendingDeleteStore()
    val pendingRoleReorderStore = PendingRoleReorderStore()
    val promptAgent = DiscordPromptAgent(adminService, pendingDeleteStore, pendingRoleReorderStore)
    val fastPromptProcessor = FastPromptProcessor(adminService, pendingDeleteStore, pendingRoleReorderStore)
    val promptDebouncer = PromptDebouncer()
    val promptResponseCache = PromptResponseCache()
    val rateLimiter = PromptRateLimiter()

    val jda = light(token = token) {
        setStatus(OnlineStatus.ONLINE)
    }

    jda.awaitReady()
    println("Invite do bot: ${createInviteUrl(jda)}")
    registerPromptCommand(jda)

    jda.listener<SlashCommandInteractionEvent> { event ->
        if (event.name != "prompt") return@listener

        val hook = event.deferReply(true).await()
        val guild = event.guild
        val member = event.member

        if (guild == null || member == null) {
            hook.editOriginal("Use este comando dentro de um servidor.").queue()
            return@listener
        }

        if (!member.hasPermission(Permission.ADMINISTRATOR) && !member.isOwner) {
            hook.editOriginal("Você precisa ser administrador para executar comandos deste bot.").queue()
            return@listener
        }

        val prompt = (event.getOption("pedido") ?: event.getOption("prompt"))?.asString?.trim().orEmpty()
        if (prompt.isBlank()) {
            hook.editOriginal(help()).queue()
            return@listener
        }

        val debounced = promptDebouncer.collect(member.id, prompt)
        if (debounced is DebounceResult.Superseded) {
            hook.editOriginal("Agrupei este pedido com o próximo /prompt para economizar chamadas da IA.").queue()
            return@listener
        }
        val effectivePrompt = (debounced as DebounceResult.Ready).prompt
        val currentChannelName = event.channel.name

        promptResponseCache.get(guild.id, member.id, effectivePrompt)?.let { cachedResult ->
            hook.sendPromptResult(cachedResult)
            return@listener
        }

        runCatching {
            fastPromptProcessor.tryRun(guild, member, effectivePrompt, currentChannelName)
        }.onSuccess { fastResult ->
            if (fastResult != null) {
                promptResponseCache.put(guild.id, member.id, effectivePrompt, fastResult)
                hook.sendPromptResult(fastResult)
                return@listener
            }
        }.onFailure { error ->
            hook.editOriginal("Erro: ${error.message ?: error::class.simpleName}").queue()
            return@listener
        }

        when (val rateLimit = rateLimiter.tryAcquire()) {
            RateLimitResult.Allowed -> Unit
            is RateLimitResult.Limited -> {
                hook.editOriginal(
                    "Rate limit atingido: tente novamente em ${rateLimit.retryAfterSeconds}s. " +
                        "Limite atual: 10 prompts por minuto."
                ).queue()
                return@listener
            }
        }

        runCatching {
            promptAgent.run(guild, member, effectivePrompt, currentChannelName = currentChannelName)
        }.onSuccess { result ->
            promptResponseCache.put(guild.id, member.id, effectivePrompt, result)
            hook.sendPromptResult(result)
        }.onFailure { error ->
            hook.editOriginal("Erro: ${error.message ?: error::class.simpleName}").queue()
        }
    }

    jda.listener<ButtonInteractionEvent> { event ->
        val componentId = event.componentId
        when {
            componentId.startsWith("delete-confirm:") -> handleDeleteConfirmButton(event, pendingDeleteStore, adminService)
            componentId.startsWith("delete-cancel:") -> handleDeleteCancelButton(event, pendingDeleteStore)
            componentId.startsWith("role-reorder-confirm:") -> handleRoleReorderConfirmButton(event, pendingRoleReorderStore, adminService)
            componentId.startsWith("role-reorder-cancel:") -> handleRoleReorderCancelButton(event, pendingRoleReorderStore)
        }
    }

    println("Bot conectado como ${jda.selfUser.asTag}. Slash command: /prompt")
}

private fun InteractionHook.sendPromptResult(result: io.github.mtbarr.orch.agent.PromptAgentResult) {
    val pendingDelete = result.pendingDeleteAction
    val pendingRoleReorder = result.pendingRoleReorderAction
    when {
        pendingDelete != null -> editOriginal(deleteConfirmationMessage(pendingDelete))
            .setComponents(deleteConfirmationRow(pendingDelete))
            .queue()

        pendingRoleReorder != null -> editOriginal(roleReorderConfirmationMessage(pendingRoleReorder))
            .setComponents(roleReorderConfirmationRow(pendingRoleReorder))
            .queue()

        else -> editOriginal(result.message).queue()
    }
}

private fun deleteConfirmationRow(action: PendingDeleteAction): ActionRow = ActionRow.of(
    Button.danger("delete-confirm:${action.id}", "Sim, excluir"),
    Button.secondary("delete-cancel:${action.id}", "Não"),
)

private fun deleteConfirmationMessage(action: PendingDeleteAction): String = """
    A IA preparou uma ação destrutiva:
    Excluir ${action.description}

    Você quer executar essa exclusão agora?
""".trimIndent()

private fun roleReorderConfirmationRow(action: PendingRoleReorderAction): ActionRow = ActionRow.of(
    Button.primary("role-reorder-confirm:${action.id}", "Sim, reorganizar"),
    Button.secondary("role-reorder-cancel:${action.id}", "Não"),
)

private fun roleReorderConfirmationMessage(action: PendingRoleReorderAction): String = """
    A IA preparou uma alteração na hierarquia de cargos:
    ${action.description}

    Você quer aplicar essa reorganização agora?
""".trimIndent()

private suspend fun handleDeleteConfirmButton(
    event: ButtonInteractionEvent,
    pendingDeleteStore: PendingDeleteStore,
    adminService: DiscordAdminService,
) {
    val actionId = event.componentId.substringAfter("delete-confirm:")
    val action = pendingDeleteStore.get(actionId)
    if (action == null) {
        event.editMessage("Esta confirmação expirou ou já foi usada.").setComponents(emptyList()).queue()
        return
    }

    if (event.user.id != action.actorId) {
        event.reply("Apenas quem pediu a exclusão pode confirmá-la.").setEphemeral(true).queue()
        return
    }

    val guild = event.guild
    val member = event.member
    if (guild == null || member == null) {
        event.reply("Use esta confirmação dentro de um servidor.").setEphemeral(true).queue()
        return
    }

    val hook = event.deferEdit().await()
    runCatching {
        val confirmedAction = pendingDeleteStore.remove(actionId)
            ?: error("Esta confirmação expirou ou já foi usada.")
        adminService.executeDelete(guild, member, confirmedAction)
    }.onSuccess { result ->
        hook.editOriginal(result).setComponents(emptyList()).queue()
    }.onFailure { error ->
        hook.editOriginal("Erro: ${error.message ?: error::class.simpleName}").setComponents(emptyList()).queue()
    }
}

private fun handleDeleteCancelButton(event: ButtonInteractionEvent, pendingDeleteStore: PendingDeleteStore) {
    val actionId = event.componentId.substringAfter("delete-cancel:")
    val action = pendingDeleteStore.get(actionId)
    if (action != null && event.user.id != action.actorId) {
        event.reply("Apenas quem pediu a exclusão pode cancelá-la.").setEphemeral(true).queue()
        return
    }

    pendingDeleteStore.remove(actionId)
    event.editMessage("Exclusão cancelada.").setComponents(emptyList()).queue()
}

private suspend fun handleRoleReorderConfirmButton(
    event: ButtonInteractionEvent,
    pendingRoleReorderStore: PendingRoleReorderStore,
    adminService: DiscordAdminService,
) {
    val actionId = event.componentId.substringAfter("role-reorder-confirm:")
    val action = pendingRoleReorderStore.get(actionId)
    if (action == null) {
        event.editMessage("Esta confirmação expirou ou já foi usada.").setComponents(emptyList()).queue()
        return
    }

    if (event.user.id != action.actorId) {
        event.reply("Apenas quem pediu a reorganização pode confirmá-la.").setEphemeral(true).queue()
        return
    }

    val guild = event.guild
    val member = event.member
    if (guild == null || member == null) {
        event.reply("Use esta confirmação dentro de um servidor.").setEphemeral(true).queue()
        return
    }

    val hook = event.deferEdit().await()
    runCatching {
        val confirmedAction = pendingRoleReorderStore.remove(actionId)
            ?: error("Esta confirmação expirou ou já foi usada.")
        adminService.executeRoleReorder(guild, member, confirmedAction)
    }.onSuccess { result ->
        hook.editOriginal(result).setComponents(emptyList()).queue()
    }.onFailure { error ->
        hook.editOriginal("Erro: ${error.message ?: error::class.simpleName}").setComponents(emptyList()).queue()
    }
}

private fun handleRoleReorderCancelButton(event: ButtonInteractionEvent, pendingRoleReorderStore: PendingRoleReorderStore) {
    val actionId = event.componentId.substringAfter("role-reorder-cancel:")
    val action = pendingRoleReorderStore.get(actionId)
    if (action != null && event.user.id != action.actorId) {
        event.reply("Apenas quem pediu a reorganização pode cancelá-la.").setEphemeral(true).queue()
        return
    }

    pendingRoleReorderStore.remove(actionId)
    event.editMessage("Reorganização de cargos cancelada.").setComponents(emptyList()).queue()
}

private fun createInviteUrl(jda: JDA): String {
    val permissions = Permission.getRaw(
        Permission.MANAGE_CHANNEL,
        Permission.MANAGE_ROLES,
        Permission.BAN_MEMBERS,
    )

    return "https://discord.com/oauth2/authorize" +
        "?client_id=${jda.selfUser.id}" +
        "&permissions=$permissions" +
        "&scope=bot%20applications.commands"
}

private fun registerPromptCommand(jda: JDA) {
    val command = Commands.slash("prompt", "Executa um prompt administrativo com tools do Google ADK")
        .addOption(OptionType.STRING, "pedido", "Pedido para o LLM executar via tool calling", true)
        .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.ADMINISTRATOR))

    deleteGlobalCommandNamed(jda, "orch")
    jda.upsertCommand(command).queue()

    val guildId = Env.get("DISCORD_GUILD_ID")
    if (!guildId.isNullOrBlank()) {
        val guild = jda.getGuildById(guildId)
            ?: error("Não encontrei o servidor DISCORD_GUILD_ID=$guildId para registrar /prompt.")
        upsertGuildPromptCommand(guild, command)
        return
    }

    require(jda.guilds.isNotEmpty()) {
        "O bot não está em nenhum servidor. Use o link de invite impresso no console."
    }

    jda.guilds.forEach { guild -> upsertGuildPromptCommand(guild, command) }
}

private fun upsertGuildPromptCommand(guild: net.dv8tion.jda.api.entities.Guild, command: net.dv8tion.jda.api.interactions.commands.build.SlashCommandData) {
    guild.upsertCommand(command).queue()
    guild.retrieveCommands().queue { commands ->
        commands.filter { it.name == "orch" }.forEach { it.delete().queue() }
    }
}

private fun deleteGlobalCommandNamed(jda: JDA, name: String) {
    jda.retrieveCommands().queue { commands ->
        commands.filter { it.name == name }.forEach { it.delete().queue() }
    }
}

private fun help(): String = """
    Exemplos:
    `/prompt pedido:crie um canal de texto chamado anuncios`
    `/prompt pedido:crie um canal de voz chamado reuniao`
    `/prompt pedido:crie uma categoria chamada Projetos`
    `/prompt pedido:crie um grupo chamado Moderadores`
    `/prompt pedido:bana o usuario 123456789012345678 por spam`
    `/prompt pedido:mude a cor do cargo Moderadores para #FF5733`
    `/prompt pedido:dê permissão MANAGE_CHANNELS ao cargo Moderadores`
    `/prompt pedido:renomeie o canal geral para chat-geral`
    `/prompt pedido:delete todas as categorias exceto Geral`
""".trimIndent()
