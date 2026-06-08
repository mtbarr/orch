package io.github.mtbarr.orch.discord

import dev.minn.jda.ktx.coroutines.await
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteAction
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteType
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction
import io.github.mtbarr.orch.i18n.I18n
import io.github.mtbarr.orch.i18n.M
import io.github.mtbarr.orch.persistence.SoftDeletedChannel
import io.github.mtbarr.orch.server.ServerProfileStore
import io.github.mtbarr.orch.util.isAdminOrOwner
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import net.dv8tion.jda.api.entities.Role
import net.dv8tion.jda.api.entities.UserSnowflake
import net.dv8tion.jda.api.entities.channel.attribute.ICategorizableChannel
import net.dv8tion.jda.api.entities.channel.concrete.Category
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel
import java.util.concurrent.TimeUnit

class DiscordAdminService {
    suspend fun execute(
        guild: Guild,
        actor: Member,
        command: DiscordCommand,
    ): String = DiscordActionQueue.run {
        requireAllowedActor(actor)
        requireBotPermission(guild, command.requiredPermission)
        dispatchCommand(guild, command)
    }

    private suspend fun dispatchCommand(
        guild: Guild,
        command: DiscordCommand,
    ): String {
        val outcome = when (command) {
            is DiscordCommand.CreateTextChannel -> createTextChannel(guild, command.name, command.categoryName)
            is DiscordCommand.CreateVoiceChannel -> createVoiceChannel(guild, command.name, command.categoryName)
            is DiscordCommand.CreateForumChannel -> createForumChannel(guild, command.name, command.categoryName)
            is DiscordCommand.CreateCategory -> createCategory(guild, command.name)
            is DiscordCommand.CreateGroup -> createGroup(guild, command.name)
            is DiscordCommand.BanMember -> banMember(guild, command.userId, command.reason)
            is DiscordCommand.EditRoleColor -> editRoleColor(guild, command.roleName, command.hexColor)
            is DiscordCommand.EditRolePermissions -> editRolePermissions(
                guild, command.roleName,
                command.permissionsToGrant, command.permissionsToRevoke,
            )
            is DiscordCommand.EditChannel -> editChannel(guild, command)
            is DiscordCommand.EditCategory -> editCategory(guild, command)
            is DiscordCommand.RestrictCategoryMessagingToAdmins -> restrictCategoryMessagingToAdmins(guild, command.categoryName)
        }

        val warning = PostExecutionChecker.verify(guild, command) ?: return outcome
        return "$outcome\n$warning"
    }

    suspend fun executeDelete(
        guild: Guild,
        actor: Member,
        action: PendingDeleteAction,
    ): String = DiscordActionQueue.run {
        requireAllowedActor(actor)
        val requiredPermission = when (action.type) {
            PendingDeleteType.CHANNEL, PendingDeleteType.CATEGORY -> listOf(Permission.MANAGE_CHANNEL, Permission.MANAGE_PERMISSIONS)
            PendingDeleteType.ROLE -> listOf(Permission.MANAGE_ROLES)
        }
        requireBotPermissions(guild, requiredPermission)
        require(action.guildId == guild.id) { I18n.message(guild.id, M.err_confirm_wrong_guild) }
        require(action.actorId == actor.id) { I18n.message(guild.id, M.err_delete_owner_only) }

        when (action.type) {
            PendingDeleteType.CHANNEL -> {
                val channels = action.targetIds.mapNotNull { guild.getGuildChannelById(it) }
                require(channels.isNotEmpty()) { I18n.message(guild.id, M.err_no_targets) }
                val trash = ensureTrashCategory(guild)
                channels.forEach { channel ->
                    softDeleteGuildChannel(guild, channel, trash, actor.id)
                }
            }

            PendingDeleteType.CATEGORY -> {
                val categories = action.targetIds.mapNotNull { guild.getCategoryById(it) }
                require(categories.isNotEmpty()) { I18n.message(guild.id, M.err_no_targets) }
                categories.forEach { category ->
                    hardDeleteCategory(guild, category, actor.id)
                }
            }

            PendingDeleteType.ROLE -> {
                val roles = action.targetIds.mapNotNull(guild::getRoleById)
                require(roles.isNotEmpty()) { I18n.message(guild.id, M.err_no_targets) }

                roles.forEach { role ->
                    require(!role.isManaged && !role.isPublicRole) { I18n.message(guild.id, M.err_role_not_editable, role.name) }
                    require(guild.selfMember.canInteract(role)) { I18n.message(guild.id, M.err_cannot_interact_role, role.name) }
                    role.delete().reason("Delete confirmado via /prompt").await()
                }
            }
        }

        I18n.message(guild.id, M.trash_soft_delete_result, action.description)
    }

    suspend fun executeRoleReorder(
        guild: Guild,
        actor: Member,
        action: PendingRoleReorderAction,
    ): String = DiscordActionQueue.run {
        requireAllowedActor(actor)
        requireBotPermission(guild, Permission.MANAGE_ROLES)
        require(action.guildId == guild.id) { I18n.message(guild.id, M.err_confirm_wrong_guild) }
        require(action.actorId == actor.id) { I18n.message(guild.id, M.err_reorder_owner_only) }

        val roles = action.roleIdsTopToBottom.map { roleId ->
            guild.getRoleById(roleId) ?: error(I18n.message(guild.id, M.err_role_missing_reorder))
        }
        roles.forEach { role -> requireEditableRole(role, guild) }

        val order = guild.modifyRolePositions()
        roles.zipWithNext { upper, lower ->
            order.selectPosition(upper).moveAbove(lower)
        }
        order.await()

        I18n.message(guild.id, M.reorder_result, action.roleNamesTopToBottom.joinToString(" > ") { "`$it`" })
    }

    fun findDeletableChannel(
        guild: Guild,
        name: String,
    ): GuildChannel? {
        val normalized = name.trim()
        return guild.channels.firstOrNull {
            it !is Category && it.name.equals(normalized, ignoreCase = true)
        }
    }

    fun findDeletableCategory(
        guild: Guild,
        name: String,
    ): Category? = findCategory(guild, name)

    fun listDeletableChannels(
        guild: Guild,
    ): List<GuildChannel> = guild.channels.filter { it !is Category }

    fun listEditableRoles(
        guild: Guild,
    ): List<Role> = guild.roles
        .filterNot { it.isPublicRole || it.isManaged }
        .sortedByDescending { it.position }

    fun findEditableRole(
        guild: Guild,
        name: String,
    ): Role? {
        val normalized = name.trim()
        return listEditableRoles(guild).firstOrNull { it.name.equals(normalized, ignoreCase = true) }
    }

    private suspend fun createTextChannel(
        guild: Guild,
        name: String,
        categoryName: String?,
    ): String {
        val category = resolveCategory(guild, categoryName)
        val channel = if (category == null) guild.createTextChannel(name).await()
        else guild.createTextChannel(name, category).await()
        return I18n.message(guild.id, M.tool_create_text, channel.asMention)
    }

    private suspend fun createVoiceChannel(
        guild: Guild,
        name: String,
        categoryName: String?,
    ): String {
        val category = resolveCategory(guild, categoryName)
        val channel = if (category == null) guild.createVoiceChannel(name).await()
        else guild.createVoiceChannel(name, category).await()
        return I18n.message(guild.id, M.tool_create_voice, channel.name)
    }

    private suspend fun createForumChannel(
        guild: Guild,
        name: String,
        categoryName: String?,
    ): String {
        val category = resolveCategory(guild, categoryName)
        val channel = if (category == null) guild.createForumChannel(name).await()
        else guild.createForumChannel(name, category).await()
        return I18n.message(guild.id, M.tool_create_forum, channel.name)
    }

    private fun resolveCategory(
        guild: Guild,
        categoryName: String?,
    ): Category? {
        if (categoryName == null) return null
        return findCategory(guild, categoryName)
            ?: throw IllegalArgumentException(I18n.message(guild.id, M.err_category_not_found_create, categoryName))
    }

    private suspend fun createCategory(
        guild: Guild,
        name: String,
    ): String {
        val category = guild.createCategory(name).await()
        return I18n.message(guild.id, M.tool_create_category, category.name)
    }

    private suspend fun createGroup(
        guild: Guild,
        name: String,
    ): String {
        val role = guild.createRole()
            .setName(name)
            .setMentionable(true)
            .await()
        return I18n.message(guild.id, M.tool_create_group, role.asMention)
    }

    private suspend fun banMember(
        guild: Guild,
        userId: String,
        reason: String?,
    ): String {
        guild.ban(UserSnowflake.fromId(userId), 0, TimeUnit.SECONDS)
            .reason(reason ?: "Ban solicitado por prompt")
            .await()
        return I18n.message(guild.id, M.tool_ban, userId)
    }

    private suspend fun editRoleColor(
        guild: Guild,
        roleName: String,
        hexColor: String,
    ): String {
        val role = findRole(guild, roleName)
            ?: return I18n.message(guild.id, M.err_role_not_found_server, roleName)
        requireEditableRole(role, guild)
        val color = parseHexColor(hexColor)
        runCatching {
            role.manager.setColor(color).await()
        }.onFailure { err ->
            throw RuntimeException(I18n.message(guild.id, M.err_generic, err.message ?: "Erro ao alterar cor do cargo"))
        }
        return I18n.message(guild.id, M.tool_role_color, role.name, hexColor)
    }

    private suspend fun editRolePermissions(
        guild: Guild,
        roleName: String,
        permissionsToGrant: List<String>,
        permissionsToRevoke: List<String>,
    ): String {
        val role = findRole(guild, roleName)
            ?: return I18n.message(guild.id, M.err_role_not_found_server, roleName)
        requireEditableRole(role, guild)
        val roleManager = role.manager
        val granted = mutableListOf<String>()
        val revoked = mutableListOf<String>()
        val unknown = mutableListOf<String>()

        permissionsToGrant.forEach { name ->
            val perm = resolvePermission(name)
            if (perm != null) {
                roleManager.givePermissions(perm)
                granted.add(perm.name)
            } else {
                unknown.add(name)
            }
        }

        permissionsToRevoke.forEach { name ->
            val perm = resolvePermission(name)
            if (perm != null) {
                roleManager.revokePermissions(perm)
                revoked.add(perm.name)
            } else {
                unknown.add(name)
            }
        }

        runCatching {
            roleManager.await()
        }.onFailure { err ->
            throw RuntimeException(I18n.message(guild.id, M.err_generic, err.message ?: "Erro ao salvar permissoes"))
        }

        return buildString {
            append(I18n.message(guild.id, M.tool_role_perms, role.name))
            if (granted.isNotEmpty()) append(" Concedidas: ${granted.joinToString()}.")
            if (revoked.isNotEmpty()) append(" Revogadas: ${revoked.joinToString()}.")
            if (unknown.isNotEmpty()) append(" Nao reconhecidas: ${unknown.joinToString()}.")
        }
    }

    private suspend fun editChannel(
        guild: Guild,
        command: DiscordCommand.EditChannel,
    ): String {
        val channel = guild.channels.firstOrNull {
            it !is Category && it.name.equals(command.channelName, ignoreCase = true)
        } ?: return I18n.message(guild.id, M.err_channel_not_found, command.channelName)

        val channelManager = channel.manager
        val changes = mutableListOf<String>()

        command.newName?.let {
            channelManager.setName(it)
            changes.add("nome → `$it`")
        }

        if (channel is TextChannel) {
            command.newTopic?.let {
                channel.manager.setTopic(it)
                changes.add("topico → `$it`")
            }
            command.isNsfw?.let {
                channel.manager.setNSFW(it)
                changes.add("nsfw → `$it`")
            }
            command.slowmodeSeconds?.let { seconds ->
                channel.manager.setSlowmode(seconds.coerceIn(0, 21600))
                changes.add("slowmode → `${seconds}s`")
            }
        } else if (command.newTopic != null || command.isNsfw != null || command.slowmodeSeconds != null) {
            changes.add("aviso: topico, nsfw e slowmode sao ignorados porque este canal nao e de texto")
        }

        command.newCategoryName?.let { catName ->
            val category = findCategory(guild, catName)
            if (category != null) {
                val categorizable = channel as? ICategorizableChannel
                if (categorizable != null) {
                    categorizable.manager.setParent(category).await()
                    changes.add("categoria → `${category.name}`")
                } else {
                    changes.add("aviso: este canal nao suporta categorias")
                }
            } else {
                changes.add("aviso: categoria `$catName` nao encontrada")
            }
        }

        if (changes.isEmpty()) return I18n.message(guild.id, M.err_no_changes, "canal", channel.name)

        runCatching {
            channelManager.await()
        }.onFailure { err ->
            throw RuntimeException(I18n.message(guild.id, M.err_generic, err.message ?: "Erro ao editar canal"))
        }
        return I18n.message(guild.id, M.tool_channel_edit, channel.name, changes.joinToString(", "))
    }

    private suspend fun editCategory(
        guild: Guild,
        command: DiscordCommand.EditCategory,
    ): String {
        val category = findCategory(guild, command.categoryName)
            ?: return "Categoria `${command.categoryName}` não encontrada."

        val changes = mutableListOf<String>()

        command.newName?.let {
            category.manager.setName(it).await()
            changes.add("nome → `$it`")
        }

        if (changes.isEmpty()) return I18n.message(guild.id, M.err_no_changes, "categoria", category.name)

        return I18n.message(guild.id, M.tool_category_edit, category.name, changes.joinToString(", "))
    }

    private suspend fun restrictCategoryMessagingToAdmins(
        guild: Guild,
        categoryName: String,
    ): String {
        val category = findCategory(guild, categoryName)
            ?: return "Categoria `$categoryName` não encontrada."

        val denied = listOf(
            Permission.MESSAGE_SEND,
            Permission.MESSAGE_SEND_IN_THREADS,
            Permission.CREATE_PUBLIC_THREADS,
            Permission.CREATE_PRIVATE_THREADS,
        )

        category.upsertPermissionOverride(guild.publicRole)
            .setDenied(denied)
            .reason("Restringir fala da categoria a administradores via /prompt")
            .await()

        return I18n.message(guild.id, M.tool_restrict_category, category.name)
    }

    private suspend fun softDeleteGuildChannel(
        guild: Guild,
        channel: GuildChannel,
        trash: Category,
        actorId: String,
    ) {
        if (channel.type.isAudio) {
            ServerProfileStore.addSoftDeleted(
                guild.id,
                SoftDeletedChannel(
                    channelId = channel.id,
                    guildId = guild.id,
                    channelName = channel.name,
                    channelType = channel.type.name,
                    deletedById = actorId,
                ),
            )
            channel.delete().reason("Hard-delete via /prompt").await()
            return
        }

        val categorizable = channel as? ICategorizableChannel
        ServerProfileStore.addSoftDeleted(
            guild.id,
            SoftDeletedChannel(
                channelId = channel.id,
                guildId = guild.id,
                channelName = channel.name,
                channelType = channel.type.name,
                originalCategoryId = categorizable?.parentCategory?.id,
            ),
        )
        categorizable?.manager?.setParent(trash)?.await()
    }

    private suspend fun hardDeleteCategory(
        guild: Guild,
        category: Category,
        actorId: String,
    ) {
        ServerProfileStore.addSoftDeleted(
            guild.id,
            SoftDeletedChannel(
                channelId = category.id,
                guildId = guild.id,
                channelName = category.name,
                channelType = "CATEGORY",
                deletedById = actorId,
            ),
        )
        category.delete().reason("Hard-delete via /prompt").await()
    }

    suspend fun restoreChannel(
        guild: Guild,
        snapshot: SoftDeletedChannel,
    ): String {
        guild.getGuildChannelById(snapshot.channelId)?.let { channel ->
            return restoreGuildChannel(guild, channel, snapshot)
        }
        guild.getCategoryById(snapshot.channelId)?.let { category ->
            return restoreCategory(guild, category, snapshot)
        }
        return I18n.message(guild.id, M.trash_not_found_restore, snapshot.channelName)
    }

    private suspend fun restoreGuildChannel(
        guild: Guild,
        channel: GuildChannel,
        snapshot: SoftDeletedChannel,
    ): String {
        if (channel is ICategorizableChannel) {
            val targetCategory = snapshot.originalCategoryId?.let { guild.getCategoryById(it) }
            if (channel.parentCategory?.id != snapshot.originalCategoryId) {
                channel.manager.setParent(targetCategory).await()
            }
        }
        ServerProfileStore.removeSoftDeleted(guild.id, snapshot.channelId)
        return I18n.message(guild.id, M.trash_restore_success, snapshot.channelName)
    }

    private suspend fun restoreCategory(
        guild: Guild,
        category: Category,
        snapshot: SoftDeletedChannel,
    ): String {
        ServerProfileStore.removeSoftDeleted(guild.id, snapshot.channelId)
        return I18n.message(guild.id, M.trash_restore_category_success, snapshot.channelName)
    }

    suspend fun purgeTrash(
        guild: Guild,
    ): Int = DiscordActionQueue.run {
        var count = 0
        val trash = guild.categories.firstOrNull { it.name.equals("_trash", ignoreCase = true) }
        if (trash != null) {
            trash.channels.toList().forEach { channel ->
                channel.delete().reason("Purged via /trash purge").await()
                ServerProfileStore.removeSoftDeleted(guild.id, channel.id)
                count++
            }
            trash.delete().reason("Purged via /trash purge").await()
            count++
        }
        ServerProfileStore.getSoftDeleted(guild.id).forEach {
            ServerProfileStore.removeSoftDeleted(guild.id, it.channelId)
        }
        count
    }

    private suspend fun ensureTrashCategory(
        guild: Guild,
    ): Category {
        val existing = guild.categories.firstOrNull { it.name.equals("_trash", ignoreCase = true) }
        if (existing != null) return existing
        val trash = guild.createCategory("_trash").reason("Criado para canais soft-deletados").await()
        trash.upsertPermissionOverride(guild.publicRole)
            .setDenied(Permission.VIEW_CHANNEL)
            .reason("Esconder trash de usuarios comuns")
            .await()
        return trash
    }

    private fun findCategory(
        guild: Guild,
        name: String,
    ): Category? = guild.categories.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun findRole(
        guild: Guild,
        name: String,
    ): Role? = guild.roles.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun parseHexColor(
        hex: String,
    ): Int {
        val stripped = hex.trimStart('#')
        require(stripped.length == 6) { I18n.message("", M.err_invalid_color_format, hex) }
        return stripped.toInt(16)
    }

    private fun requireEditableRole(
        role: Role,
        guild: Guild,
    ) {
        require(!role.isManaged && !role.isPublicRole) { I18n.message(guild.id, M.err_role_not_editable, role.name) }
        require(guild.selfMember.canInteract(role)) { I18n.message(guild.id, M.err_cannot_interact_role, role.name) }
    }

    private fun requireAllowedActor(
        actor: Member,
    ) {
        require(actor.isAdminOrOwner) {
            I18n.message(actor.guild.id, M.err_admin_only)
        }
    }

    private fun requireBotPermissions(
        guild: Guild,
        required: List<Permission>,
    ) {
        val missing = required.filterNot { guild.selfMember.hasPermission(it) }
        require(missing.isEmpty()) {
            I18n.message(guild.id, M.trash_bot_perms, missing.joinToString { "`${it.name}`" })
        }
    }

    private fun requireBotPermission(
        guild: Guild,
        permission: Permission,
    ) = requireBotPermissions(guild, listOf(permission))
}

internal fun resolvePermission(name: String): Permission? = runCatching {
    Permission.valueOf(name.uppercase().replace(' ', '_'))
}.getOrNull()
