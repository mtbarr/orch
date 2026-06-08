package io.github.mtbarr.orch.agent.tools

import com.google.adk.kt.annotations.Param
import com.google.adk.kt.annotations.Tool
import io.github.mtbarr.orch.discord.DiscordAdminService
import io.github.mtbarr.orch.discord.DiscordCommand
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteStore
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteType
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderStore
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import net.dv8tion.jda.api.entities.Role
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel
import io.github.mtbarr.orch.i18n.I18n
import io.github.mtbarr.orch.i18n.M
import io.github.mtbarr.orch.util.ColorResolver
import io.github.mtbarr.orch.util.splitNames
import io.github.mtbarr.orch.util.userMessage

class DiscordServerTools(
    private val guild: Guild,
    private val actor: Member,
    private val adminService: DiscordAdminService,
    private val pendingDeleteStore: PendingDeleteStore,
    private val pendingRoleReorderStore: PendingRoleReorderStore,
    private val currentChannelName: String? = null,
) {

    @Tool
    suspend fun createTextChannel(
        @Param("Nome do canal (minusculo, sem espacos)") name: String,
        @Param("Categoria pai (opcional)") categoryName: String? = null,
    ): Map<String, String> = execute(
        DiscordCommand.CreateTextChannel(name, categoryName?.takeIf { it.isNotBlank() })
    )

    @Tool
    suspend fun createVoiceChannel(
        @Param("Nome do canal de voz") name: String,
        @Param("Categoria pai (opcional)") categoryName: String? = null,
    ): Map<String, String> = execute(
        DiscordCommand.CreateVoiceChannel(name, categoryName?.takeIf { it.isNotBlank() })
    )

    @Tool
    suspend fun createForumChannel(
        @Param("Nome do canal de forum") name: String,
        @Param("Categoria pai (opcional)") categoryName: String? = null,
    ): Map<String, String> = execute(
        DiscordCommand.CreateForumChannel(name, categoryName?.takeIf { it.isNotBlank() })
    )

    @Tool
    suspend fun createCategory(
        @Param("Nome da categoria") name: String,
    ): Map<String, String> = execute(DiscordCommand.CreateCategory(name))

    @Tool
    suspend fun createGroup(
        @Param("Nome do cargo") name: String,
    ): Map<String, String> = execute(DiscordCommand.CreateGroup(name))

    @Tool
    fun listRoles(): Map<String, String> {
        val roles = adminService.listEditableRoles(guild)
        if (roles.isEmpty()) return mapOf("status" to "success", "result" to "Nenhum cargo customizado.")

        val listing = roles.joinToString("\n") { role ->
            val colorHex = if (role.colorRaw == Role.DEFAULT_COLOR_RAW) "sem cor" else "#%06X".format(role.colorRaw)
            val permissions = role.permissions.map { it.name }.sorted().joinToString(", ").ifBlank { "nenhuma" }
            "- ${role.name} | pos:${role.position} | cor:$colorHex | perms:$permissions"
        }
        return mapOf("status" to "success", "result" to "Ordem topo>base:\n$listing")
    }

    @Tool
    suspend fun editRoleColor(
        @Param("Nome do cargo") roleName: String,
        @Param("Cor hex #RRGGBB ou nome da cor (ex: vermelho, azul)") hexOrColorName: String,
    ): Map<String, String> = runCatching {
        val resolvedHex = ColorResolver.resolveToHex(hexOrColorName)
        execute(DiscordCommand.EditRoleColor(roleName, resolvedHex))
    }.getOrElse { error ->
        mapOf("status" to "error", "error" to (error.message ?: "Erro desconhecido ao resolver cor"))
    }

    @Tool
    suspend fun editRolePermissions(
        @Param("Nome do cargo") roleName: String,
        @Param("Perms a CONCEDER (virgula, opcional)") permissionsToGrant: String? = null,
        @Param("Perms a REVOGAR (virgula, opcional)") permissionsToRevoke: String? = null,
    ): Map<String, String> = execute(
        DiscordCommand.EditRolePermissions(
            roleName,
            permissionsToGrant?.splitNames() ?: emptyList(),
            permissionsToRevoke?.splitNames() ?: emptyList(),
        )
    )

    @Tool
    fun reorderRolesTopToBottom(
        @Param("Ordem topo>base (virgula)") roleNamesTopToBottom: String,
    ): Map<String, String> {
        val names = roleNamesTopToBottom.splitNames()
        if (names.size < 2) return mapOf("status" to "error", "error" to "Informe ao menos 2 cargos.")
        val roles = names.map { name ->
            adminService.findEditableRole(guild, name)
                ?: return mapOf("status" to "error", "error" to "Cargo `$name` nao encontrado.")
        }.distinctBy { it.id }
        if (roles.size < 2) return mapOf("status" to "error", "error" to "Informe cargos distintos.")

        val action = pendingRoleReorderStore.create(guild.id, actor.id, roles.map { it.id }, roles.map { it.name })
        return reorderConfirmed(action)
    }

    @Tool
    fun autoReorderRolesByHeuristics(): Map<String, String> {
        val roles = adminService.listEditableRoles(guild)
        if (roles.size < 2) return mapOf("status" to "error", "error" to "Sem cargos suficientes.")

        val orderedRoles = roles.sortedWith(
            compareByDescending<Role> { roleScore(it) }
                .thenByDescending { it.position }
                .thenBy { it.name.lowercase() }
        )
        if (orderedRoles.map { it.id } == roles.map { it.id })
            return mapOf("status" to "success", "result" to "Hierarquia ja consistente.")

        val action = pendingRoleReorderStore.create(guild.id, actor.id, orderedRoles.map { it.id }, orderedRoles.map { it.name })
        return reorderConfirmed(action)
    }

    @Tool
    suspend fun editChannel(
        @Param("Nome do canal (virgula para multiplos)") channelName: String,
        @Param("Novo nome (opcional)") newName: String? = null,
        @Param("Novo topico (opcional)") newTopic: String? = null,
        @Param("Mover para categoria (opcional)") newCategoryName: String? = null,
        @Param("NSFW? true/false (opcional)") isNsfw: Boolean? = null,
        @Param("Slowmode segundos (opcional)") slowmodeSeconds: Int? = null,
    ): Map<String, String> {
        val names = channelName.splitNames().ifEmpty { listOf(channelName) }
        val effectiveNewName = newName?.takeIf { it.isNotBlank() }
        val effectiveTopic = newTopic?.takeIf { it.isNotBlank() }
        val effectiveCategory = newCategoryName?.takeIf { it.isNotBlank() }
        require(names.any { adminService.findDeletableChannel(guild, it) != null }) { "Nenhum canal encontrado." }
        val results = names.mapNotNull { name ->
            runCatching {
                adminService.execute(guild, actor, DiscordCommand.EditChannel(name, effectiveNewName, effectiveTopic, effectiveCategory, isNsfw, slowmodeSeconds))
            }.fold(
                onSuccess = { result -> "`$name`: $result" },
                onFailure = { "`$name`: erro - ${it.userMessage}" },
            )
        }
        return mapOf("status" to "success", "result" to results.joinToString("\n"))
    }

    @Tool
    suspend fun editCategory(
        @Param("Nome exato da categoria") categoryName: String,
        @Param("Novo nome (opcional)") newName: String? = null,
    ): Map<String, String> = execute(
        DiscordCommand.EditCategory(categoryName, newName?.takeIf { it.isNotBlank() })
    )

    @Tool
    suspend fun restrictCategoryMessagingToAdmins(
        @Param("Nome exato da categoria") categoryName: String,
    ): Map<String, String> = execute(
        DiscordCommand.RestrictCategoryMessagingToAdmins(categoryName)
    )

    @Tool
    suspend fun banMember(
        @Param("ID numerico do usuario") userId: String,
        @Param("Motivo do ban") reason: String,
    ): Map<String, String> = execute(
        DiscordCommand.BanMember(userId.filter(Char::isDigit), reason.ifBlank { null })
    )

    @Tool
    fun deleteChannel(
        @Param("Nome do canal") name: String,
    ): Map<String, String> {
        val channel = adminService.findDeletableChannel(guild, name)
            ?: return mapOf("status" to "error", "error" to I18n.message(guild.id, M.direct_not_found, "Canal", name))
        if (isInsideTrash(channel))
            return mapOf("status" to "error", "error" to I18n.message(guild.id, M.trash_protected_channel, name))
        return prepareSingleDelete(channel, PendingDeleteType.CHANNEL)
    }

    @Tool
    fun deleteCategory(
        @Param("Nome da categoria") name: String,
    ): Map<String, String> {
        val category = adminService.findDeletableCategory(guild, name)
            ?: return mapOf("status" to "error", "error" to I18n.message(guild.id, M.direct_not_found, "Categoria", name))
        return prepareSingleDelete(category, PendingDeleteType.CATEGORY)
    }

    @Tool
    fun deleteChannelsByNames(
        @Param("Nomes (virgula)") names: String,
    ): Map<String, String> = deleteByNames(names, "canal", { adminService.findDeletableChannel(guild, it) }, PendingDeleteType.CHANNEL)

    @Tool
    fun deleteChannelsContaining(
        @Param("Texto contido nos nomes") nameContains: String,
        @Param("Nomes a PRESERVAR (virgula, vazio=nenhum)") exceptNames: String,
    ): Map<String, String> = deleteContaining(nameContains, exceptNames, "canal", { adminService.listDeletableChannels(guild) }, PendingDeleteType.CHANNEL)

    @Tool
    fun deleteAllChannelsExcept(
        @Param("Nomes a PRESERVAR (virgula)") exceptNames: String,
    ): Map<String, String> = deleteAllExcept(exceptNames, "canal", { adminService.listDeletableChannels(guild) }, PendingDeleteType.CHANNEL)

    @Tool
    fun deleteCategoriesByNames(
        @Param("Nomes (virgula)") names: String,
    ): Map<String, String> = deleteByNames(names, "categoria", { adminService.findDeletableCategory(guild, it) }, PendingDeleteType.CATEGORY)

    @Tool
    fun deleteAllCategoriesExcept(
        @Param("Nomes a PRESERVAR (virgula)") exceptNames: String,
    ): Map<String, String> = deleteAllExcept(exceptNames, "categoria", { guild.categories }, PendingDeleteType.CATEGORY)

    @Tool
    fun deleteCategoriesContaining(
        @Param("Texto contido nos nomes") nameContains: String,
        @Param("Nomes a PRESERVAR (virgula, vazio=nenhum)") exceptNames: String,
    ): Map<String, String> = deleteContaining(nameContains, exceptNames, "categoria", { guild.categories }, PendingDeleteType.CATEGORY)

    private suspend fun execute(command: DiscordCommand): Map<String, String> = runCatching {
        adminService.execute(guild, actor, command)
    }.fold(
        onSuccess = { result -> mapOf("status" to "success", "result" to result) },
        onFailure = { error -> mapOf("status" to "error", "error" to error.userMessage) },
    )

    private fun reorderConfirmed(action: PendingRoleReorderAction): Map<String, String> =
        mapOf("status" to "confirmation_required", "roleReorderConfirmationId" to action.id, "result" to "Confirme: ${action.description}")

    private fun confirmationResponse(id: String, description: String): Map<String, String> = mapOf(
        "status" to "confirmation_required", "confirmationId" to id,
        "result" to "Confirme: excluir $description",
    )

    private fun prepareSingleDelete(
        target: GuildChannel, type: PendingDeleteType,
    ): Map<String, String> {
        val action = pendingDeleteStore.create(guild.id, actor.id, target.id, target.name, type)
        return confirmationResponse(action.id, action.description)
    }

    private fun prepareBulkDelete(
        targets: List<GuildChannel>, type: PendingDeleteType,
    ): Map<String, String> {
        val action = pendingDeleteStore.create(guild.id, actor.id, targets.map { it.id }, targets.map { it.name }, type)
        return confirmationResponse(action.id, action.description)
    }

    private fun roleScore(role: Role): Int = role.permissions.sumOf {
        when (it) {
            Permission.ADMINISTRATOR -> 10_000
            Permission.MANAGE_ROLES -> 8_000
            Permission.MANAGE_SERVER -> 7_000
            Permission.MANAGE_CHANNEL -> 6_000
            Permission.BAN_MEMBERS -> 5_000
            Permission.KICK_MEMBERS -> 4_500
            Permission.MODERATE_MEMBERS -> 4_000
            Permission.MESSAGE_MANAGE -> 3_000
            else -> 0
        }
    }

    private fun deleteByNames(
        namesString: String,
        typeLabel: String,
        findDeletable: (String) -> GuildChannel?,
        type: PendingDeleteType,
    ): Map<String, String> {
        val requestedNames = namesString.splitNames()
        if (requestedNames.isEmpty()) return mapOf("status" to "error", "error" to "Informe nomes de $typeLabel.")
        val targets = requestedNames.mapNotNull(findDeletable).distinctBy { it.id }
            .filterNot { isInsideTrash(it) }
        if (targets.isEmpty()) return mapOf("status" to "error", "error" to I18n.message(guild.id, M.trash_filtered_out, typeLabel))
        return prepareBulkDelete(targets, type)
    }

    private fun deleteContaining(
        nameContains: String,
        exceptNames: String,
        typeLabel: String,
        listAll: () -> List<GuildChannel>,
        type: PendingDeleteType,
    ): Map<String, String> {
        val contains = nameContains.trim()
        if (contains.isBlank()) return mapOf("status" to "error", "error" to "Informe texto para filtrar.")
        val exceptions = buildSet {
            exceptNames.splitNames().map { it.lowercase() }.let { addAll(it) }
            currentChannelName?.lowercase()?.let { add(it) }
            add(TRASH.lowercase())
        }
        val targets = listAll()
            .filter { it.name.contains(contains, ignoreCase = true) }
            .filterNot { it.name.lowercase() in exceptions || isInsideTrash(it) }
        if (targets.isEmpty()) return mapOf("status" to "error", "error" to I18n.message(guild.id, M.trash_filtered_out, typeLabel))
        return prepareBulkDelete(targets, type)
    }

    private fun deleteAllExcept(
        exceptNames: String,
        typeLabel: String,
        listAll: () -> List<GuildChannel>,
        type: PendingDeleteType,
    ): Map<String, String> {
        val exceptions = buildSet {
            exceptNames.splitNames().map { it.lowercase() }.let { addAll(it) }
            currentChannelName?.lowercase()?.let { add(it) }
            add(TRASH.lowercase())
        }
        if (exceptions.isEmpty()) return mapOf("status" to "error", "error" to "Informe ao menos 1 excecao.")
        val targets = listAll()
            .filterNot { it.name.lowercase() in exceptions || isInsideTrash(it) }
        if (targets.isEmpty()) return mapOf("status" to "error", "error" to I18n.message(guild.id, M.trash_filtered_out, typeLabel))
        return prepareBulkDelete(targets, type)
    }

    private fun isInsideTrash(channel: GuildChannel): Boolean {
        val categorizable = channel as? net.dv8tion.jda.api.entities.channel.attribute.ICategorizableChannel
        return categorizable?.parentCategory?.name?.equals(TRASH, ignoreCase = true) == true
    }

    companion object {
        const val TRASH = "_trash"
    }
}