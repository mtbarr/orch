package io.github.mtbarr.orch.discord

import dev.minn.jda.ktx.coroutines.await
import dev.minn.jda.ktx.events.listener
import io.github.mtbarr.orch.agent.DiscordPromptAgent
import io.github.mtbarr.orch.agent.GroqPromptAgent
import io.github.mtbarr.orch.agent.PromptOrchestrator
import io.github.mtbarr.orch.discord.confirmation.*
import io.github.mtbarr.orch.discord.UserPromptQueue
import io.github.mtbarr.orch.discord.session.PromptSessionStore
import io.github.mtbarr.orch.discord.session.SessionManager
import io.github.mtbarr.orch.i18n.I18n
import io.github.mtbarr.orch.i18n.M
import io.github.mtbarr.orch.ratelimit.AdaptiveRateLimiter
import io.github.mtbarr.orch.server.ServerProfileStore
import io.github.mtbarr.orch.discord.voice.VoiceChannelOwnerStore
import io.github.mtbarr.orch.util.isAdminOrOwner
import io.github.mtbarr.orch.util.splitNames
import io.github.mtbarr.orch.util.userMessage
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.components.actionrow.ActionRow
import net.dv8tion.jda.api.components.buttons.Button
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent
import net.dv8tion.jda.api.events.message.MessageReceivedEvent
import net.dv8tion.jda.api.interactions.InteractionHook
import java.util.concurrent.TimeUnit

class OrchEvents(
    private val promptAgent: DiscordPromptAgent,
    private val groqAgent: GroqPromptAgent,
    private val rateLimiter: AdaptiveRateLimiter,
    private val deleteStore: PendingDeleteStore,
    private val reorderStore: PendingRoleReorderStore,
    private val sessionStore: PromptSessionStore,
    private val sessionManager: SessionManager,
    private val adminService: DiscordAdminService,
    private val helpText: () -> String,
) {
    private val orchestrator = PromptOrchestrator(promptAgent, groqAgent, rateLimiter)

    fun register(jda: JDA) {
        registerSlashListener(jda)
        registerSessionListener(jda)
        registerButtonListener(jda)
    }

    private val knownCommands = setOf("prompt", "sessao", "idioma", "channel", "category", "role", "ban", "voice", "config", "trash")

    private fun requireAdmin(member: Member?, hook: InteractionHook, guildId: String): Boolean {
        if (member == null || !member.isAdminOrOwner) {
            hook.editOriginal(I18n.message(guildId, M.err_admin_only)).queue { scheduleDeletion(it, 10) }
            return false
        }
        return true
    }

    private fun registerSlashListener(jda: JDA) {
        jda.listener<SlashCommandInteractionEvent> { event ->
            if (event.name !in knownCommands) return@listener

            val hook = event.deferReply(false).await()
            val guild = event.guild
            val member = event.member

            if (guild == null || member == null) {
                hook.editOriginal(I18n.message("", M.err_guild_only)).queue { scheduleDeletion(it, 10) }
                return@listener
            }

            when (event.name) {
                "prompt", "sessao", "channel", "category", "role", "ban", "config", "trash" -> {
                    if (!requireAdmin(member, hook, guild.id)) return@listener
                }
            }

            when (event.name) {
                "prompt" -> handleSlashPrompt(event, hook, guild, member)
                "sessao" -> handleSlashSession(event, hook, guild, member)
                "idioma" -> handleLangCommand(event, hook, guild)
                "channel" -> handleChannelCommand(event, hook, guild, member)
                "category" -> handleCategoryCommand(event, hook, guild, member)
                "role" -> handleRoleCommand(event, hook, guild, member)
                "ban" -> handleBanCommand(event, hook, guild, member)
                "voice" -> handleVoiceCommand(event, hook, guild, member)
                "config" -> handleConfigCommand(event, hook, guild, member)
                "trash" -> handleLixeiraCommand(event, hook, guild, member)
            }
        }
    }

    private fun handleLangCommand(
        event: SlashCommandInteractionEvent, hook: InteractionHook, guild: Guild,
    ) {
        val code = event.getOption("codigo")?.asString?.trim()?.lowercase() ?: "pt-br"
        val normalized = when (code) {
            "en", "english", "inglês", "ingles" -> "en"
            "pt", "pt-br", "pt_br", "portugues", "português" -> "pt-BR"
            else -> code
        }
        if (normalized !in I18n.availableLocales()) {
            val list = I18n.availableLocales().joinToString(", ")
            hook.editOriginal(I18n.message(guild.id, M.lang_available, list)).queue { msg -> scheduleDeletion(msg, 10) }
            return
        }
        ServerProfileStore.set(guild.id, normalized)
        hook.editOriginal(I18n.message(guild.id, M.lang_changed, normalized)).queue { msg -> scheduleDeletion(msg, 10) }
    }

    private suspend fun handleSlashPrompt(
        event: SlashCommandInteractionEvent, hook: InteractionHook, guild: Guild, member: Member,
    ) {
        val prompt = (event.getOption("request") ?: event.getOption("prompt"))?.asString?.trim().orEmpty()
        if (prompt.isBlank()) {
            hook.editOriginal(helpText()).queue { msg -> scheduleDeletion(msg, 15) }
            return
        }
        if (!UserPromptQueue.tryAcquire(member.id)) {
            hook.editOriginal(I18n.message(guild.id, M.err_user_busy)).queue { msg -> scheduleDeletion(msg, 5) }
            return
        }
        runCatching {
            orchestrator.execute(guild, member, prompt, event.channel.name, null)
        }.onSuccess { result ->
            UserPromptQueue.release(member.id)
            hook.sendPromptResult(result, guild.id)
        }.onFailure { error ->
            UserPromptQueue.release(member.id)
            PromptOrchestrator.log(guild.id, member.id, event.channel.name, "slash", "ERROR", prompt, error.userMessage)
            hook.editOriginal(I18n.message(guild.id, M.err_generic, error.userMessage)).queue { msg -> scheduleDeletion(msg, 10) }
        }
    }

    private suspend fun handleSlashSession(
        event: SlashCommandInteractionEvent, hook: InteractionHook, guild: Guild, member: Member,
    ) {
        when (event.subcommandName) {
            "start" -> runCatching {
                sessionManager.getOrCreateChannel(guild, member)
            }.onSuccess { channelMention ->
                hook.editOriginal(I18n.message(guild.id, M.session_started, channelMention)).queue { msg -> scheduleDeletion(msg, 10) }
            }.onFailure { error ->
                hook.editOriginal(I18n.message(guild.id, M.err_generic, error.userMessage)).queue { msg -> scheduleDeletion(msg, 10) }
            }
            "end" -> runCatching {
                sessionManager.close(guild, member)
            }.onSuccess { message ->
                hook.editOriginal(message).queue { msg -> scheduleDeletion(msg, 10) }
            }.onFailure { error ->
                hook.editOriginal(I18n.message(guild.id, M.err_generic, error.userMessage)).queue { msg -> scheduleDeletion(msg, 10) }
            }
        }
    }

    private fun registerSessionListener(jda: JDA) {
        jda.listener<MessageReceivedEvent> { event ->
            if (event.author.isBot) return@listener
            val session = sessionStore.getByChannel(event.channel.id) ?: return@listener
            if (event.author.id != session.actorId) return@listener

            val guild = event.guild
            val member = event.member ?: return@listener
            if (!member.isAdminOrOwner) {
                event.channel.sendMessage(I18n.message(session.guildId, M.session_closed_no_perms)).queue()
                sessionStore.removeByChannel(event.channel.id)
                return@listener
            }

            val prompt = event.message.contentRaw.trim()
            if (prompt.isBlank()) {
                event.channel.sendMessage(I18n.message(session.guildId, M.err_no_message_content)).queue()
                return@listener
            }

            val isCloseCommand = prompt.equals("encerrar", ignoreCase = true) ||
                prompt.equals("encerrar sessao", ignoreCase = true) ||
                prompt.equals("encerrar sessão", ignoreCase = true) ||
                prompt.equals("end", ignoreCase = true) ||
                prompt.equals("end session", ignoreCase = true)

            if (isCloseCommand) {
                sessionStore.removeByChannel(event.channel.id)
                event.channel.sendMessage(I18n.message(session.guildId, M.session_closing)).queue { _ ->
                    event.channel.asTextChannel().delete().queueAfter(5, TimeUnit.SECONDS)
                }
                return@listener
            }

            event.channel.sendTyping().queue()
            val sessionContext = sessionStore.context(event.channel.id)
            if (!UserPromptQueue.tryAcquire(member.id)) {
                event.channel.sendMessage(I18n.message(session.guildId, M.err_user_busy)).queue()
                return@listener
            }
            runCatching {
                orchestrator.execute(guild, member, prompt, event.channel.name, sessionContext)
            }.onSuccess { result ->
                UserPromptQueue.release(member.id)
                sessionStore.appendMessage(event.channel.id, I18n.message(session.guildId, M.session_user_msg), prompt)
                sessionStore.appendMessage(event.channel.id, I18n.message(session.guildId, M.session_bot_msg), result.message)
                event.channel.asTextChannel().sendPromptResult(result, session.guildId)
            }.onFailure { error ->
                UserPromptQueue.release(member.id)
                event.channel.sendMessage(I18n.message(session.guildId, M.err_generic, error.userMessage)).queue { msg -> scheduleDeletion(msg, 10) }
            }
        }
    }

    private fun registerButtonListener(jda: JDA) {
        jda.listener<ButtonInteractionEvent> { event ->
            when {
                event.componentId.startsWith("delete-confirm:") -> handleConfirm(
                    event, "delete-confirm:", deleteStore, "exclusão"
                ) { guild, member, action ->
                    val primary = adminService.executeDelete(guild, member, action)
                    val chained = executeChainedDeletes(guild, member, action)
                    if (chained.isNotEmpty()) "$primary\n$chained" else primary
                }
                event.componentId.startsWith("delete-cancel:") -> handleCancel(
                    event, "delete-cancel:", deleteStore, "exclusão", "Exclusão cancelada."
                )
                event.componentId.startsWith("role-reorder-confirm:") -> handleConfirm(
                    event, "role-reorder-confirm:", reorderStore, "reorganização"
                ) { guild, member, action -> adminService.executeRoleReorder(guild, member, action) }
                event.componentId.startsWith("role-reorder-cancel:") -> handleCancel(
                    event, "role-reorder-cancel:", reorderStore, "reorganização", "Reorganização de cargos cancelada."
                )
                event.componentId == "trash-purge-confirm:${event.guild?.id}" -> handlePurgeConfirm(event)
                event.componentId == "trash-purge-cancel:${event.guild?.id}" -> handlePurgeCancel(event)
            }
        }
    }

    private suspend fun handlePurgeConfirm(
        event: ButtonInteractionEvent,
    ) {
        val guild = event.guild ?: return
        val guildId = guild.id
        val hook = event.deferEdit().await()
        runCatching {
            val count = adminService.purgeTrash(guild)
            I18n.message(guildId, M.trash_purge_done, count.toString())
        }.onSuccess { msg ->
            hook.editOriginal(msg).setComponents(emptyList()).queue { scheduleDeletion(it, 10) }
        }.onFailure { e ->
            hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).setComponents(emptyList()).queue { scheduleDeletion(it, 10) }
        }
    }

    private suspend fun handlePurgeCancel(
        event: ButtonInteractionEvent,
    ) {
        val guildId = event.guild?.id ?: return
        event.editMessage(I18n.message(guildId, M.trash_purge_cancelled)).setComponents(emptyList()).queue { hook ->
            hook.deleteOriginal().queueAfter(10, TimeUnit.SECONDS)
        }
    }

    private suspend fun <T : PendingAction> handleConfirm(
        event: ButtonInteractionEvent, prefix: String, store: PendingActionStore<T>,
        actionName: String, execute: suspend (Guild, Member, T) -> String,
    ) {
        val actionId = event.componentId.substringAfter(prefix)
        val action = store.get(actionId)
        if (action == null) {
            event.editMessage("Esta confirmação expirou ou já foi usada.").setComponents(emptyList()).queue()
            return
        }
        if (event.user.id != action.actorId) {
            event.reply("Apenas quem pediu a $actionName pode confirmá-la.").setEphemeral(true).queue()
            return
        }
        val guild = event.guild ?: run {
            event.reply("Use esta confirmação dentro de um servidor.").setEphemeral(true).queue()
            return
        }
        val member = event.member ?: return

        val hook = event.deferEdit().await()
        runCatching {
            store.remove(actionId) ?: error("Esta confirmação expirou ou já foi usada.")
        }.mapCatching { confirmedAction ->
            execute(guild, member, confirmedAction)
        }.onSuccess { result ->
            hook.editOriginal(result).setComponents(emptyList()).queue { msg -> scheduleDeletion(msg, 10) }
        }.onFailure { error ->
            hook.editOriginal("Erro: ${error.userMessage}").setComponents(emptyList()).queue { msg -> scheduleDeletion(msg, 10) }
        }
    }

    private fun <T : PendingAction> handleCancel(
        event: ButtonInteractionEvent, prefix: String, store: PendingActionStore<T>,
        actionName: String, cancelledMessage: String,
    ) {
        val actionId = event.componentId.substringAfter(prefix)
        val action = store.get(actionId)
        if (action != null && event.user.id != action.actorId) {
            event.reply("Apenas quem pediu a $actionName pode cancelá-la.").setEphemeral(true).queue()
            return
        }
        store.remove(actionId)
        event.editMessage(cancelledMessage).setComponents(emptyList()).queue { hook ->
            hook.deleteOriginal().queueAfter(10, TimeUnit.SECONDS)
        }
    }

    private suspend fun executeChainedDeletes(
        guild: Guild, member: Member, completedAction: PendingDeleteAction,
    ): String = deleteStore.entries()
        .mapNotNull { deleteStore.get(it) }
        .filter { it.id != completedAction.id && it.guildId == guild.id && it.actorId == member.id }
        .mapNotNull { action ->
            runCatching { deleteStore.remove(action.id)?.let { adminService.executeDelete(guild, member, it) } }.getOrNull()
        }
        .joinToString("\n")

    private suspend fun handleChannelCommand(
        event: SlashCommandInteractionEvent, hook: InteractionHook, guild: Guild, member: Member,
    ) {
        val sub = event.subcommandName ?: return
        val guildId = guild.id
        when (sub) {
            "create" -> {
                val name = event.getOption("name")?.asString ?: return
                val category = event.getOption("category")?.asString
                runCatching { adminService.execute(guild, member, DiscordCommand.CreateTextChannel(name, category)) }
                    .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
                    .onFailure { e -> hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
            }
            "create-voice" -> {
                val name = event.getOption("name")?.asString ?: return
                val category = event.getOption("category")?.asString
                runCatching { adminService.execute(guild, member, DiscordCommand.CreateVoiceChannel(name, category)) }
                    .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
                    .onFailure { e -> hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
            }
            "create-forum" -> {
                val name = event.getOption("name")?.asString ?: return
                val category = event.getOption("category")?.asString
                runCatching { adminService.execute(guild, member, DiscordCommand.CreateForumChannel(name, category)) }
                    .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
                    .onFailure { e -> hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
            }
            "edit" -> {
                val name = event.getOption("name")?.asString ?: return
                val newName = event.getOption("new-name")?.asString
                val topic = event.getOption("topic")?.asString
                val nsfw = event.getOption("nsfw")?.asBoolean
                val slowmode = event.getOption("slowmode")?.asLong?.toInt()
                runCatching { adminService.execute(guild, member, DiscordCommand.EditChannel(name, newName, topic, null, nsfw, slowmode)) }
                    .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
                    .onFailure { e -> hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
            }
            "delete" -> {
                val name = event.getOption("name")?.asString ?: return
                val target = adminService.findDeletableChannel(guild, name)
                if (target == null) { hook.editOriginal(I18n.message(guildId, M.direct_not_found, "Channel", name)).queue { scheduleDeletion(it, 10) }; return }
                val action = deleteStore.create(guildId, member.id, target.id, target.name, PendingDeleteType.CHANNEL)
                hook.editOriginal(I18n.message(guildId, M.direct_delete_pending, "`${target.name}`"))
                    .setComponents(deleteConfirmationRow(action, guildId)).queue { msg -> scheduleDeletion(msg, 30) }
            }
        }
    }

    private suspend fun handleCategoryCommand(
        event: SlashCommandInteractionEvent, hook: InteractionHook, guild: Guild, member: Member,
    ) {
        val sub = event.subcommandName ?: return
        val guildId = guild.id
        when (sub) {
            "create" -> {
                val name = event.getOption("name")?.asString ?: return
                runCatching { adminService.execute(guild, member, DiscordCommand.CreateCategory(name)) }
                    .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
                    .onFailure { e -> hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
            }
            "rename" -> {
                val name = event.getOption("name")?.asString ?: return
                val newName = event.getOption("new-name")?.asString ?: return
                runCatching { adminService.execute(guild, member, DiscordCommand.EditCategory(name, newName)) }
                    .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
                    .onFailure { e -> hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
            }
            "delete" -> {
                val name = event.getOption("name")?.asString ?: return
                val target = adminService.findDeletableCategory(guild, name)
                if (target == null) { hook.editOriginal(I18n.message(guildId, M.direct_not_found, "Category", name)).queue { scheduleDeletion(it, 10) }; return }
                val action = deleteStore.create(guildId, member.id, target.id, target.name, PendingDeleteType.CATEGORY)
                hook.editOriginal(I18n.message(guildId, M.direct_delete_pending, "`${target.name}`"))
                    .setComponents(deleteConfirmationRow(action, guildId)).queue { msg -> scheduleDeletion(msg, 30) }
            }
        }
    }

    private suspend fun handleRoleCommand(
        event: SlashCommandInteractionEvent, hook: InteractionHook, guild: Guild, member: Member,
    ) {
        val sub = event.subcommandName ?: return
        val guildId = guild.id
        when (sub) {
            "create" -> {
                val name = event.getOption("name")?.asString ?: return
                runCatching { adminService.execute(guild, member, DiscordCommand.CreateGroup(name)) }
                    .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
                    .onFailure { e -> hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
            }
            "color" -> {
                val name = event.getOption("name")?.asString ?: return
                val color = event.getOption("color")?.asString ?: return
                runCatching { adminService.execute(guild, member, DiscordCommand.EditRoleColor(name, color)) }
                    .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
                    .onFailure { e -> hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
            }
            "permissions" -> {
                val name = event.getOption("name")?.asString ?: return
                val grant = event.getOption("grant")?.asString?.splitNames()
                val revoke = event.getOption("revoke")?.asString?.splitNames()
                runCatching { adminService.execute(guild, member, DiscordCommand.EditRolePermissions(name, grant ?: emptyList(), revoke ?: emptyList())) }
                    .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
                    .onFailure { e -> hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
            }
            "list" -> {
                val roles = adminService.listEditableRoles(guild)
                if (roles.isEmpty()) { hook.editOriginal(I18n.message(guildId, M.tool_list_roles_empty)).queue { scheduleDeletion(it, 10) }; return }
                val lines = roles.joinToString("") { role ->
                    val hex = if (role.colorRaw == net.dv8tion.jda.api.entities.Role.DEFAULT_COLOR_RAW) "none" else "#%06X".format(role.colorRaw and 0xFFFFFF)
                    I18n.message(guildId, M.direct_role_list_entry, "`$hex`", role.asMention, role.permissions.size.toString())
                }
                hook.editOriginal(I18n.message(guildId, M.direct_role_list_header, roles.size) + lines).queue { scheduleDeletion(it, 30) }
            }
        }
    }

    private suspend fun handleBanCommand(
        event: SlashCommandInteractionEvent, hook: InteractionHook, guild: Guild, member: Member,
    ) {
        val userId = event.getOption("user-id")?.asString ?: return
        val reason = event.getOption("reason")?.asString
        runCatching { adminService.execute(guild, member, DiscordCommand.BanMember(userId, reason)) }
            .onSuccess { msg -> hook.editOriginal(msg).queue { scheduleDeletion(it, 15) } }
            .onFailure { e -> hook.editOriginal(I18n.message(guild.id, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) } }
    }

    private suspend fun handleVoiceCommand(
        event: SlashCommandInteractionEvent, hook: InteractionHook, guild: Guild, member: Member,
    ) {
        val sub = event.subcommandName ?: return
        val guildId = guild.id
        val lobbyId = ServerProfileStore.getLobbyChannelId(guildId)

        if (lobbyId == null && sub != "disband") { hook.editOriginal(I18n.message(guildId, M.voice_lobby_not_set)).queue { scheduleDeletion(it, 10) }; return }

        val voiceState = member.voiceState ?: return
        val connectedChannel = voiceState.channel as? net.dv8tion.jda.api.entities.channel.concrete.VoiceChannel
        val isInOwnedChannel = connectedChannel != null && VoiceChannelOwnerStore.isOwner(connectedChannel.id, member.id)

        when (sub) {
            "create" -> handleVoiceCreate(hook, guild, member, guildId, lobbyId!!, voiceState, event.getOption("name")?.asString)
            "invite" -> {
                if (!isInOwnedChannel) { hook.editOriginal(I18n.message(guildId, M.voice_no_channel)).queue { scheduleDeletion(it, 10) }; return }
                val target = event.getOption("user")?.asMember ?: return
                connectedChannel!!.upsertPermissionOverride(target).grant(Permission.VIEW_CHANNEL, Permission.VOICE_CONNECT, Permission.VOICE_SPEAK).reason("Invited by channel owner").await()
                hook.editOriginal(I18n.message(guildId, M.voice_invited, target.asMention)).queue { scheduleDeletion(it, 10) }
            }
            "kick" -> {
                if (!isInOwnedChannel) { hook.editOriginal(I18n.message(guildId, M.voice_no_channel)).queue { scheduleDeletion(it, 10) }; return }
                val target = event.getOption("user")?.asMember ?: return
                connectedChannel!!.upsertPermissionOverride(target).deny(Permission.VIEW_CHANNEL, Permission.VOICE_CONNECT).reason("Kicked by channel owner").await()
                if (target.voiceState?.channel?.id == connectedChannel.id) { guild.moveVoiceMember(target, guild.getVoiceChannelById(lobbyId!!)).await() }
                hook.editOriginal(I18n.message(guildId, M.voice_kicked, target.asMention)).queue { scheduleDeletion(it, 10) }
            }
            "lock" -> {
                if (!isInOwnedChannel) { hook.editOriginal(I18n.message(guildId, M.voice_no_channel)).queue { scheduleDeletion(it, 10) }; return }
                connectedChannel!!.upsertPermissionOverride(guild.publicRole).deny(Permission.VOICE_CONNECT).reason("Locked by channel owner").await()
                hook.editOriginal(I18n.message(guildId, M.voice_locked)).queue { scheduleDeletion(it, 10) }
            }
            "unlock" -> {
                if (!isInOwnedChannel) { hook.editOriginal(I18n.message(guildId, M.voice_no_channel)).queue { scheduleDeletion(it, 10) }; return }
                connectedChannel!!.upsertPermissionOverride(guild.publicRole).grant(Permission.VOICE_CONNECT).reason("Unlocked by channel owner").await()
                hook.editOriginal(I18n.message(guildId, M.voice_unlocked)).queue { scheduleDeletion(it, 10) }
            }
            "limit" -> {
                if (!isInOwnedChannel) { hook.editOriginal(I18n.message(guildId, M.voice_no_channel)).queue { scheduleDeletion(it, 10) }; return }
                val limit = event.getOption("limit")?.asLong?.toInt()?.coerceAtLeast(0) ?: return
                connectedChannel!!.manager.setUserLimit(limit).reason("Set by channel owner").await()
                hook.editOriginal(I18n.message(guildId, M.voice_limit_set, limit.toString())).queue { scheduleDeletion(it, 10) }
            }
            "name" -> {
                if (!isInOwnedChannel) { hook.editOriginal(I18n.message(guildId, M.voice_no_channel)).queue { scheduleDeletion(it, 10) }; return }
                val newName = event.getOption("name")?.asString?.take(100) ?: return
                connectedChannel!!.manager.setName(newName).reason("Renamed by channel owner").await()
                hook.editOriginal(I18n.message(guildId, M.voice_renamed, newName)).queue { scheduleDeletion(it, 10) }
            }
            "disband" -> {
                if (connectedChannel != null && VoiceChannelOwnerStore.isOwner(connectedChannel.id, member.id)) {
                    VoiceChannelOwnerStore.unregister(connectedChannel.id)
                    connectedChannel.delete().reason("Disbanded by owner").await()
                    hook.editOriginal(I18n.message(guildId, M.voice_disbanded)).queue { scheduleDeletion(it, 10) }
                } else { hook.editOriginal(I18n.message(guildId, M.voice_no_channel)).queue { scheduleDeletion(it, 10) } }
            }
        }
    }

    private suspend fun handleVoiceCreate(
        hook: InteractionHook, guild: Guild, member: Member, guildId: String,
        lobbyId: String, voiceState: net.dv8tion.jda.api.entities.GuildVoiceState,
        customName: String?,
    ) {
        if (voiceState.channel?.id != lobbyId) { hook.editOriginal(I18n.message(guildId, M.voice_not_in_lobby)).queue { scheduleDeletion(it, 10) }; return }
        val channelName = customName?.take(100)?.replace(Regex("[^a-zA-Z0-9_ -]"), "")?.trim()
            ?: "${member.effectiveName}'s channel".take(100)
        val channel = guild.createVoiceChannel(channelName)
            .addPermissionOverride(guild.publicRole, emptyList(), listOf(Permission.VIEW_CHANNEL, Permission.VOICE_CONNECT))
            .addPermissionOverride(member, listOf(Permission.VIEW_CHANNEL, Permission.VOICE_CONNECT, Permission.VOICE_SPEAK, Permission.VOICE_MOVE_OTHERS, Permission.VOICE_MUTE_OTHERS), emptyList())
            .addPermissionOverride(guild.selfMember, listOf(Permission.VIEW_CHANNEL, Permission.VOICE_CONNECT, Permission.VOICE_SPEAK, Permission.MANAGE_CHANNEL, Permission.MANAGE_PERMISSIONS), emptyList())
            .reason("Private voice channel created").await()
        VoiceChannelOwnerStore.register(channel.id, member.id)
        guild.moveVoiceMember(member, channel).await()
        hook.editOriginal(I18n.message(guildId, M.voice_created, channel.name)).queue { scheduleDeletion(it, 15) }
    }

    private suspend fun handleConfigCommand(
        event: SlashCommandInteractionEvent, hook: InteractionHook, guild: Guild, member: Member,
    ) {
        val sub = event.subcommandName ?: return
        val guildId = guild.id
        when (sub) {
            "lobby" -> {
                val channel = event.getOption("channel")?.asChannel
                if (channel !is net.dv8tion.jda.api.entities.channel.concrete.VoiceChannel) {
                    hook.editOriginal(I18n.message(guildId, M.direct_not_found, "Voice channel", event.getOption("channel")?.asString ?: "")).queue { scheduleDeletion(it, 10) }
                    return
                }
                ServerProfileStore.setLobby(guildId, channel.id)
                hook.editOriginal(I18n.message(guildId, M.config_lobby_set, channel.asMention)).queue { scheduleDeletion(it, 10) }
            }
        }
    }

    private suspend fun handleLixeiraCommand(
        event: SlashCommandInteractionEvent,
        hook: InteractionHook,
        guild: Guild,
        member: Member,
    ) {
        val guildId = guild.id
        when (event.subcommandName) {
            "list", null -> handleLixeiraList(hook, guild, guildId)
            "restore" -> handleLixeiraRestore(event, hook, guild, guildId)
            "purge" -> handleLixeiraPurge(event, hook, guild, guildId)
        }
    }

    private suspend fun handleLixeiraList(
        hook: InteractionHook,
        guild: Guild,
        guildId: String,
    ) {
        val restorable = listOf("TEXT", "NEWS", "FORUM", "GUILD_FORUM", "GUILD_NEWS")
        val items = ServerProfileStore.getSoftDeleted(guildId).filter { it.channelType in restorable }
        if (items.isEmpty()) {
            hook.editOriginal(I18n.message(guildId, M.trash_empty)).queue { scheduleDeletion(it, 15) }
            return
        }
        val lines = items.take(20).joinToString("\n") { item ->
            val ago = (System.currentTimeMillis() - item.deletedAt) / 1000
            val time = when {
                ago < 60 -> "agora"
                ago < 3600 -> "${ago / 60}min atras"
                ago < 86400 -> "${ago / 3600}h atras"
                else -> "${ago / 86400}d atras"
            }
            "- ` ${item.channelName} ` (${time})"
        }
        val total = items.size
        hook.editOriginal(I18n.message(guildId, M.trash_list, total.toString(), lines)).queue { scheduleDeletion(it, 30) }
    }

    private suspend fun handleLixeiraRestore(
        event: SlashCommandInteractionEvent,
        hook: InteractionHook,
        guild: Guild,
        guildId: String,
    ) {
        val name = event.getOption("name")?.asString?.trim() ?: return
        val items = ServerProfileStore.getSoftDeleted(guildId)
        val match = items.firstOrNull { it.channelName.equals(name, ignoreCase = true) }
        if (match == null) {
            hook.editOriginal(I18n.message(guildId, M.trash_not_found, name)).queue { scheduleDeletion(it, 10) }
            return
        }
        runCatching {
            adminService.restoreChannel(guild, match)
        }.onSuccess { msg ->
            hook.editOriginal(msg).queue { scheduleDeletion(it, 15) }
        }.onFailure { e ->
            hook.editOriginal(I18n.message(guildId, M.err_generic, e.userMessage)).queue { scheduleDeletion(it, 10) }
        }
    }

    private suspend fun handleLixeiraPurge(
        event: SlashCommandInteractionEvent,
        hook: InteractionHook,
        guild: Guild,
        guildId: String,
    ) {
        val items = ServerProfileStore.getSoftDeleted(guildId)
        if (items.isEmpty()) {
            hook.editOriginal(I18n.message(guildId, M.trash_purge_empty)).queue { scheduleDeletion(it, 10) }
            return
        }
        hook.editOriginal(I18n.message(guildId, M.trash_purge_confirm, items.size.toString()))
            .setComponents(ActionRow.of(
                Button.danger("trash-purge-confirm:$guildId", I18n.message(guildId, M.trash_purge_yes)),
                Button.secondary("trash-purge-cancel:$guildId", I18n.message(guildId, M.trash_purge_cancel)),
            )).queue { msg -> scheduleDeletion(msg, 30) }
    }

}
