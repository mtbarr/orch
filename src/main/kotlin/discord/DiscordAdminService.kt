package io.github.mtbarr.orch.discord

import dev.minn.jda.ktx.coroutines.await
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import net.dv8tion.jda.api.entities.Role
import net.dv8tion.jda.api.entities.UserSnowflake
import net.dv8tion.jda.api.entities.channel.concrete.Category
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteAction
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteType
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction
import java.util.concurrent.TimeUnit

class DiscordAdminService {
    suspend fun execute(guild: Guild, actor: Member, command: DiscordCommand): String {
        requireAllowedActor(actor)
        requireBotPermission(guild, command.requiredPermission)

        return when (command) {
            is DiscordCommand.CreateTextChannel -> createTextChannel(guild, command.name, command.categoryName)
            is DiscordCommand.CreateVoiceChannel -> createVoiceChannel(guild, command.name, command.categoryName)
            is DiscordCommand.CreateCategory -> createCategory(guild, command.name)
            is DiscordCommand.CreateGroup -> createGroup(guild, command.name)
            is DiscordCommand.BanMember -> banMember(guild, command.userId, command.reason)
            is DiscordCommand.EditRoleColor -> editRoleColor(guild, command.roleName, command.hexColor)
            is DiscordCommand.EditRolePermissions -> editRolePermissions(guild, command.roleName, command.permissionsToGrant, command.permissionsToRevoke)
            is DiscordCommand.EditChannel -> editChannel(guild, command)
            is DiscordCommand.EditCategory -> editCategory(guild, command)
        }
    }

    suspend fun executeDelete(guild: Guild, actor: Member, action: PendingDeleteAction): String {
        requireAllowedActor(actor)
        val requiredPermission = when (action.type) {
            PendingDeleteType.CHANNEL, PendingDeleteType.CATEGORY -> Permission.MANAGE_CHANNEL
            PendingDeleteType.ROLE -> Permission.MANAGE_ROLES
        }
        requireBotPermission(guild, requiredPermission)
        require(action.guildId == guild.id) { "Esta confirmação pertence a outro servidor." }
        require(action.actorId == actor.id) { "Apenas quem pediu a exclusão pode confirmá-la." }

        when (action.type) {
            PendingDeleteType.CHANNEL, PendingDeleteType.CATEGORY -> {
                val channels = action.targetIds.mapNotNull { targetId ->
                    when (action.type) {
                        PendingDeleteType.CHANNEL -> guild.getGuildChannelById(targetId)
                        PendingDeleteType.CATEGORY -> guild.getCategoryById(targetId)
                        PendingDeleteType.ROLE -> null
                    }
                }
                require(channels.isNotEmpty()) { "Nenhum alvo desta confirmação existe mais." }

                channels.forEach { channel ->
                    channel.delete().reason("Delete confirmado via /prompt").await()
                }
            }

            PendingDeleteType.ROLE -> {
                val roles = action.targetIds.mapNotNull(guild::getRoleById)
                require(roles.isNotEmpty()) { "Nenhum alvo desta confirmação existe mais." }

                roles.forEach { role ->
                    require(!role.isManaged && !role.isPublicRole) { "Não posso excluir o cargo `${role.name}`." }
                    require(guild.selfMember.canInteract(role)) { "O bot não consegue interagir com o cargo `${role.name}`." }
                    role.delete().reason("Delete confirmado via /prompt").await()
                }
            }
        }

        return "Excluído: ${action.description}"
    }

    suspend fun executeRoleReorder(guild: Guild, actor: Member, action: PendingRoleReorderAction): String {
        requireAllowedActor(actor)
        requireBotPermission(guild, Permission.MANAGE_ROLES)
        require(action.guildId == guild.id) { "Esta confirmação pertence a outro servidor." }
        require(action.actorId == actor.id) { "Apenas quem pediu a reorganização pode confirmá-la." }

        val roles = action.roleIdsTopToBottom.map { roleId ->
            guild.getRoleById(roleId) ?: error("Um dos cargos da confirmação não existe mais.")
        }
        roles.forEach { role ->
            require(!role.isManaged && !role.isPublicRole) { "Não posso reorganizar o cargo `${role.name}`." }
            require(guild.selfMember.canInteract(role)) { "O bot não consegue interagir com o cargo `${role.name}`." }
        }

        val order = guild.modifyRolePositions()
        roles.zipWithNext { upper, lower ->
            order.selectPosition(upper).moveAbove(lower)
        }
        order.await()

        return "Cargos reorganizados: ${action.roleNamesTopToBottom.joinToString(" > ") { "`$it`" }}"
    }

    fun findDeletableChannel(guild: Guild, name: String): GuildChannel? {
        val normalized = name.trim()
        return guild.channels.firstOrNull {
            it !is Category && it.name.equals(normalized, ignoreCase = true)
        }
    }

    fun findDeletableCategory(guild: Guild, name: String): Category? = findCategory(guild, name)

    fun listDeletableChannels(guild: Guild): List<GuildChannel> =
        guild.channels.filter { it !is Category }

    fun listEditableRoles(guild: Guild): List<net.dv8tion.jda.api.entities.Role> =
        guild.roles
            .filterNot { it.isPublicRole || it.isManaged }
            .sortedByDescending { it.position }

    fun findEditableRole(guild: Guild, name: String): net.dv8tion.jda.api.entities.Role? {
        val normalized = name.trim()
        return listEditableRoles(guild).firstOrNull { it.name.equals(normalized, ignoreCase = true) }
    }

    private suspend fun createTextChannel(guild: Guild, name: String, categoryName: String?): String {
        val category = categoryName?.let { findCategory(guild, it) }
        val channel = if (category == null) {
            guild.createTextChannel(name).await()
        } else {
            guild.createTextChannel(name, category).await()
        }

        return "Canal de texto criado: ${channel.asMention}"
    }

    private suspend fun createVoiceChannel(guild: Guild, name: String, categoryName: String?): String {
        val category = categoryName?.let { findCategory(guild, it) }
        val channel = if (category == null) {
            guild.createVoiceChannel(name).await()
        } else {
            guild.createVoiceChannel(name, category).await()
        }

        return "Canal de voz criado: ${channel.name}"
    }

    private suspend fun createCategory(guild: Guild, name: String): String {
        val category = guild.createCategory(name).await()

        return "Categoria criada: ${category.name}"
    }

    private suspend fun createGroup(guild: Guild, name: String): String {
        val role = guild.createRole()
            .setName(name)
            .setMentionable(true)
            .await()

        return "Grupo/cargo criado: ${role.asMention}"
    }

    private suspend fun banMember(guild: Guild, userId: String, reason: String?): String {
        guild.ban(UserSnowflake.fromId(userId), 0, TimeUnit.SECONDS)
            .reason(reason ?: "Ban solicitado por prompt")
            .await()

        return "Membro banido: `$userId`"
    }

    private suspend fun editRoleColor(guild: Guild, roleName: String, hexColor: String): String {
        val role = findRole(guild, roleName)
            ?: return "Cargo `$roleName` não encontrado."
        val color = parseHexColor(hexColor)
        role.manager.setColor(color).await()
        return "Cor do cargo `${role.name}` alterada para `$hexColor`."
    }

    private suspend fun editRolePermissions(
        guild: Guild,
        roleName: String,
        permissionsToGrant: List<String>,
        permissionsToRevoke: List<String>,
    ): String {
        val role = findRole(guild, roleName)
            ?: return "Cargo `$roleName` não encontrado."
        val manager = role.manager
        val granted = mutableListOf<String>()
        val revoked = mutableListOf<String>()
        val unknown = mutableListOf<String>()

        permissionsToGrant.forEach { name ->
            val perm = resolvePermission(name)
            if (perm != null) {
                manager.givePermissions(perm)
                granted.add(perm.name)
            } else {
                unknown.add(name)
            }
        }

        permissionsToRevoke.forEach { name ->
            val perm = resolvePermission(name)
            if (perm != null) {
                manager.revokePermissions(perm)
                revoked.add(perm.name)
            } else {
                unknown.add(name)
            }
        }

        manager.await()
        val parts = mutableListOf<String>()
        if (granted.isNotEmpty()) parts.add("Concedidas: ${granted.joinToString()}")
        if (revoked.isNotEmpty()) parts.add("Revogadas: ${revoked.joinToString()}")
        if (unknown.isNotEmpty()) parts.add("Não reconhecidas (ignoradas): ${unknown.joinToString()}")
        return "Permissões do cargo `${role.name}` atualizadas. ${parts.joinToString(". ")}"
    }

    private suspend fun editChannel(guild: Guild, command: DiscordCommand.EditChannel): String {
        val channel = guild.channels.firstOrNull {
            it !is Category && it.name.equals(command.channelName, ignoreCase = true)
        } ?: return "Canal `${command.channelName}` não encontrado."

        val manager = channel.manager
        val changes = mutableListOf<String>()

        command.newName?.let {
            manager.setName(it)
            changes.add("nome → `$it`")
        }

        if (channel is TextChannel) {
            command.newTopic?.let {
                channel.manager.setTopic(it)
                changes.add("tópico → `$it`")
            }
            command.isNsfw?.let {
                channel.manager.setNSFW(it)
                changes.add("nsfw → `$it`")
            }
            command.slowmodeSeconds?.let { seconds ->
                channel.manager.setSlowmode(seconds.coerceIn(0, 21600))
                changes.add("slowmode → `${seconds}s`")
            }
        }

        command.newCategoryName?.let { catName ->
            val category = findCategory(guild, catName)
            if (category != null) {
                val categorizable = channel as? net.dv8tion.jda.api.entities.channel.attribute.ICategorizableChannel
                if (categorizable != null) {
                    categorizable.manager.setParent(category).await()
                    changes.add("categoria → `${category.name}`")
                } else {
                    changes.add("este tipo de canal não suporta mover para categoria (ignorado)")
                }
            } else {
                changes.add("categoria `$catName` não encontrada (ignorada)")
            }
        }

        if (changes.isEmpty()) return "Nenhuma alteração solicitada para o canal `${channel.name}`."

        manager.await()
        return "Canal `${channel.name}` editado: ${changes.joinToString(", ")}."
    }

    private suspend fun editCategory(guild: Guild, command: DiscordCommand.EditCategory): String {
        val category = findCategory(guild, command.categoryName)
            ?: return "Categoria `${command.categoryName}` não encontrada."

        val changes = mutableListOf<String>()

        command.newName?.let {
            category.manager.setName(it).await()
            changes.add("nome → `$it`")
        }

        if (changes.isEmpty()) return "Nenhuma alteração solicitada para a categoria `${category.name}`."

        return "Categoria `${category.name}` editada: ${changes.joinToString(", ")}."
    }

    private fun findCategory(guild: Guild, name: String): Category? =
        guild.categories.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun findRole(guild: Guild, name: String): Role? =
        guild.roles.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun resolvePermission(name: String): Permission? = runCatching {
        Permission.valueOf(name.uppercase().replace(' ', '_'))
    }.getOrNull()

    private fun parseHexColor(hex: String): Int {
        val sanitized = hex.trimStart('#')
        require(sanitized.length == 6) { "Cor hex inválida: `$hex`. Use formato #RRGGBB." }
        return sanitized.toInt(16)
    }

    private fun requireAllowedActor(actor: Member) {
        require(actor.hasPermission(Permission.ADMINISTRATOR) || actor.isOwner) {
            "Você precisa ser administrador para executar comandos deste bot."
        }
    }

    private fun requireBotPermission(guild: Guild, permission: Permission) {
        require(guild.selfMember.hasPermission(permission)) {
            "O bot precisa da permissão `${permission.name}` nesse servidor."
        }
    }
}
