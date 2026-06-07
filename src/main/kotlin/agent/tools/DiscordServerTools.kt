package io.github.mtbarr.orch.agent.tools

import com.google.adk.kt.annotations.Param
import com.google.adk.kt.annotations.Tool
import io.github.mtbarr.orch.discord.DiscordAdminService
import io.github.mtbarr.orch.discord.DiscordCommand
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteStore
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteType
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderStore
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import net.dv8tion.jda.api.entities.Role
import net.dv8tion.jda.api.entities.channel.concrete.Category

class DiscordServerTools(
    private val guild: Guild,
    private val actor: Member,
    private val adminService: DiscordAdminService,
    private val pendingDeleteStore: PendingDeleteStore,
    private val pendingRoleReorderStore: PendingRoleReorderStore,
) {

    @Tool
    fun respondDirectly(
        @Param("Resposta curta em portugues quando nenhuma acao administrativa for necessária.") text: String,
    ): Map<String, String> = mapOf("status" to "success", "result" to text.take(500))

    // ── Create ───────────────────────────────────────────────────────────

    @Tool
    suspend fun createTextChannel(
        @Param("Nome do canal de texto a criar. Use nomes curtos, em minusculo, sem espacos.") name: String,
        @Param("Nome da categoria existente onde criar o canal. Use string vazia se nao houver categoria.") categoryName: String,
    ): Map<String, String> = execute(
        DiscordCommand.CreateTextChannel(
            name = name,
            categoryName = categoryName.ifBlank { null },
        )
    )

    @Tool
    suspend fun createVoiceChannel(
        @Param("Nome do canal de voz a criar.") name: String,
        @Param("Nome da categoria existente onde criar o canal. Use string vazia se nao houver categoria.") categoryName: String,
    ): Map<String, String> = execute(
        DiscordCommand.CreateVoiceChannel(
            name = name,
            categoryName = categoryName.ifBlank { null },
        )
    )

    @Tool
    suspend fun createCategory(
        @Param("Nome da categoria de canais a criar.") name: String,
    ): Map<String, String> = execute(DiscordCommand.CreateCategory(name))

    @Tool
    suspend fun createGroup(
        @Param("Nome do grupo/cargo a criar.") name: String,
    ): Map<String, String> = execute(DiscordCommand.CreateGroup(name))

    // ── Roles ────────────────────────────────────────────────────────────

    @Tool
    fun listRoles(): Map<String, String> {
        val roles = adminService.listEditableRoles(guild)
        if (roles.isEmpty()) {
            return mapOf("status" to "success", "result" to "Nenhum cargo customizado encontrado.")
        }

        val listing = roles.joinToString("\n") { role ->
            val colorHex = role.color?.let {
                "#%06X".format(it.rgb and 0xFFFFFF)
            } ?: "sem cor"
            val permissions = role.permissions
                .map { it.name }
                .sorted()
                .joinToString(", ")
                .ifBlank { "nenhuma" }
            "- ${role.name} | posicao: ${role.position} | cor: $colorHex | permissoes: $permissions"
        }
        return mapOf("status" to "success", "result" to "Ordem atual, de cima para baixo:\n$listing")
    }

    @Tool
    suspend fun editRoleColor(
        @Param("Nome do cargo cuja cor sera alterada.") roleName: String,
        @Param("Cor em hexadecimal no formato #RRGGBB. Ex: #FF5733") hexColor: String,
    ): Map<String, String> = execute(
        DiscordCommand.EditRoleColor(
            roleName = roleName,
            hexColor = hexColor,
        )
    )

    @Tool
    suspend fun editRolePermissions(
        @Param("Nome do cargo cujas permissoes serao alteradas.") roleName: String,
        @Param("Nomes das permissoes do Discord a conceder, separados por virgula. Exemplo: MANAGE_CHANNELS,SEND_MESSAGES. Use string vazia se nao houver.") permissionsToGrant: String,
        @Param("Nomes das permissoes do Discord a revogar, separados por virgula. Exemplo: BAN_MEMBERS. Use string vazia se nao houver.") permissionsToRevoke: String,
    ): Map<String, String> = execute(
        DiscordCommand.EditRolePermissions(
            roleName = roleName,
            permissionsToGrant = splitNames(permissionsToGrant),
            permissionsToRevoke = splitNames(permissionsToRevoke),
        )
    )

    @Tool
    fun reorderRolesTopToBottom(
        @Param("Nomes exatos dos cargos na ordem desejada, do mais alto para o mais baixo, separados por virgula ou quebra de linha.") roleNamesTopToBottom: String,
    ): Map<String, String> {
        val names = splitNames(roleNamesTopToBottom)
        if (names.size < 2) {
            return mapOf("status" to "error", "error" to "Informe ao menos dois cargos na ordem desejada.")
        }

        val roles = names.map { name ->
            adminService.findEditableRole(guild, name)
                ?: return mapOf("status" to "error", "error" to "Cargo `$name` não encontrado ou não editável.")
        }.distinctBy { it.id }

        if (roles.size < 2) {
            return mapOf("status" to "error", "error" to "Informe ao menos dois cargos distintos.")
        }

        val action = pendingRoleReorderStore.create(
            guildId = guild.id,
            actorId = actor.id,
            roleIdsTopToBottom = roles.map { it.id },
            roleNamesTopToBottom = roles.map { it.name },
        )

        return mapOf(
            "status" to "confirmation_required",
            "roleReorderConfirmationId" to action.id,
            "result" to "Confirmação necessária para ${action.description}.",
        )
    }

    @Tool
    fun autoReorderRolesByHeuristics(): Map<String, String> {
        val roles = adminService.listEditableRoles(guild)
        if (roles.size < 2) {
            return mapOf("status" to "error", "error" to "Não há cargos editáveis suficientes para reorganizar.")
        }

        val orderedRoles = roles.sortedWith(
            compareByDescending<Role> { roleScore(it) }
                .thenByDescending { it.position }
                .thenBy { it.name.lowercase() }
        )

        if (orderedRoles.map { it.id } == roles.map { it.id }) {
            return mapOf("status" to "success", "result" to "A hierarquia atual já parece consistente pela heurística do bot.")
        }

        val action = pendingRoleReorderStore.create(
            guildId = guild.id,
            actorId = actor.id,
            roleIdsTopToBottom = orderedRoles.map { it.id },
            roleNamesTopToBottom = orderedRoles.map { it.name },
        )

        return mapOf(
            "status" to "confirmation_required",
            "roleReorderConfirmationId" to action.id,
            "result" to "Confirmação necessária para ${action.description}.",
        )
    }

    // ── Edit channels / categories ───────────────────────────────────────

    @Tool
    suspend fun editChannel(
        @Param("Nome exato do canal a editar.") channelName: String,
        @Param("Novo nome do canal. Use string vazia para nao alterar.") newName: String,
        @Param("Novo topico do canal de texto. Use string vazia para nao alterar.") newTopic: String,
        @Param("Nome da categoria para mover o canal. Use string vazia para nao alterar.") newCategoryName: String,
        @Param("Marcar como NSFW? Use 'true', 'false' ou string vazia para nao alterar.") isNsfw: String,
        @Param("Segundos de slowmode (0-21600). Use string vazia para nao alterar.") slowmodeSeconds: String,
    ): Map<String, String> = execute(
        DiscordCommand.EditChannel(
            channelName = channelName,
            newName = newName.ifBlank { null },
            newTopic = newTopic.ifBlank { null },
            newCategoryName = newCategoryName.ifBlank { null },
            isNsfw = isNsfw.ifBlank { null }?.toBooleanStrictOrNull(),
            slowmodeSeconds = slowmodeSeconds.ifBlank { null }?.toIntOrNull(),
        )
    )

    @Tool
    suspend fun editCategory(
        @Param("Nome exato da categoria a editar.") categoryName: String,
        @Param("Novo nome da categoria. Use string vazia para nao alterar.") newName: String,
    ): Map<String, String> = execute(
        DiscordCommand.EditCategory(
            categoryName = categoryName,
            newName = newName.ifBlank { null },
        )
    )

    @Tool
    suspend fun editMultipleChannels(
        @Param("Nomes exatos dos canais a editar, separados por virgula.") channelNames: String,
        @Param("Novo nome-base para todos os canais. Use string vazia para nao alterar.") newName: String,
        @Param("Novo topico para todos os canais de texto. Use string vazia para nao alterar.") newTopic: String,
        @Param("Nome da categoria para mover todos os canais. Use string vazia para nao alterar.") newCategoryName: String,
        @Param("Marcar como NSFW? Use 'true', 'false' ou string vazia para nao alterar.") isNsfw: String,
        @Param("Segundos de slowmode (0-21600). Use string vazia para nao alterar.") slowmodeSeconds: String,
    ): Map<String, String> {
        val names = splitNames(channelNames)
        if (names.isEmpty()) {
            return mapOf("status" to "error", "error" to "Informe ao menos um nome de canal.")
        }

        val results = mutableListOf<String>()
        for (name in names) {
            val result = execute(
                DiscordCommand.EditChannel(
                    channelName = name,
                    newName = newName.ifBlank { null },
                    newTopic = newTopic.ifBlank { null },
                    newCategoryName = newCategoryName.ifBlank { null },
                    isNsfw = isNsfw.ifBlank { null }?.toBooleanStrictOrNull(),
                    slowmodeSeconds = slowmodeSeconds.ifBlank { null }?.toIntOrNull(),
                )
            )
            results.add(result["result"] ?: result["error"] ?: "Canal $name processado.")
        }

        return mapOf("status" to "success", "result" to results.joinToString("\n"))
    }

    @Tool
    suspend fun editMultipleCategories(
        @Param("Nomes exatos das categorias a editar, separados por virgula.") categoryNames: String,
        @Param("Novo nome-base para todas as categorias. Use string vazia para nao alterar.") newName: String,
    ): Map<String, String> {
        val names = splitNames(categoryNames)
        if (names.isEmpty()) {
            return mapOf("status" to "error", "error" to "Informe ao menos um nome de categoria.")
        }

        val results = mutableListOf<String>()
        for (name in names) {
            val result = execute(
                DiscordCommand.EditCategory(
                    categoryName = name,
                    newName = newName.ifBlank { null },
                )
            )
            results.add(result["result"] ?: result["error"] ?: "Categoria $name processada.")
        }

        return mapOf("status" to "success", "result" to results.joinToString("\n"))
    }

    // ── Ban ───────────────────────────────────────────────────────────────

    @Tool
    suspend fun banMember(
        @Param("ID numerico do usuario do Discord que sera banido.") userId: String,
        @Param("Motivo do banimento. Use uma frase curta.") reason: String,
    ): Map<String, String> = execute(
        DiscordCommand.BanMember(
            userId = userId.filter(Char::isDigit),
            reason = reason.ifBlank { null },
        )
    )

    // ── Delete single ────────────────────────────────────────────────────

    @Tool
    fun deleteChannel(
        @Param("Nome exato do canal a excluir. Nao use para categorias.") name: String,
    ): Map<String, String> {
        val channel = adminService.findDeletableChannel(guild, name)
            ?: return mapOf("status" to "error", "error" to "Canal `$name` não encontrado.")
        val action = pendingDeleteStore.create(
            guildId = guild.id,
            actorId = actor.id,
            targetId = channel.id,
            targetName = channel.name,
            type = PendingDeleteType.CHANNEL,
        )

        return confirmationResponse(action.id, action.description)
    }

    @Tool
    fun deleteCategory(
        @Param("Nome exato da categoria de canais a excluir.") name: String,
    ): Map<String, String> {
        val category = adminService.findDeletableCategory(guild, name)
            ?: return mapOf("status" to "error", "error" to "Categoria `$name` não encontrada.")
        val action = pendingDeleteStore.create(
            guildId = guild.id,
            actorId = actor.id,
            targetId = category.id,
            targetName = category.name,
            type = PendingDeleteType.CATEGORY,
        )

        return confirmationResponse(action.id, action.description)
    }

    // ── Delete bulk channels ─────────────────────────────────────────────

    @Tool
    fun deleteChannelsByNames(
        @Param("Nomes exatos dos canais a excluir, separados por virgula ou quebra de linha. Nao use para categorias.") names: String,
    ): Map<String, String> {
        val requestedNames = splitNames(names)
        if (requestedNames.isEmpty()) {
            return mapOf("status" to "error", "error" to "Informe ao menos um nome de canal.")
        }

        val channels = requestedNames.mapNotNull { adminService.findDeletableChannel(guild, it) }.distinctBy { it.id }
        if (channels.isEmpty()) {
            return mapOf("status" to "error", "error" to "Nenhum canal encontrado para os nomes informados.")
        }

        return prepareChannelBulkDelete(channels)
    }

    @Tool
    fun deleteChannelsContaining(
        @Param("Texto que deve aparecer no nome dos canais a excluir.") nameContains: String,
        @Param("Nomes exatos de canais que devem ser preservados, separados por virgula. Use string vazia se nao houver excecoes.") exceptNames: String,
    ): Map<String, String> {
        val contains = nameContains.trim()
        if (contains.isBlank()) {
            return mapOf("status" to "error", "error" to "Informe o texto que deve aparecer nos canais a excluir.")
        }

        val exceptions = splitNames(exceptNames).map { it.lowercase() }.toSet()
        val channels = adminService.listDeletableChannels(guild)
            .filter { channel -> channel.name.contains(contains, ignoreCase = true) }
            .filterNot { channel -> channel.name.lowercase() in exceptions }

        if (channels.isEmpty()) {
            return mapOf("status" to "error", "error" to "Nenhum canal encontrado com `$contains` após aplicar exceções.")
        }

        return prepareChannelBulkDelete(channels)
    }

    @Tool
    fun deleteAllChannelsExcept(
        @Param("Nomes exatos dos canais que devem ser preservados, separados por virgula ou quebra de linha.") exceptNames: String,
    ): Map<String, String> {
        val exceptions = splitNames(exceptNames).map { it.lowercase() }.toSet()
        if (exceptions.isEmpty()) {
            return mapOf("status" to "error", "error" to "Para deletar todos os canais, informe ao menos um canal de exceção.")
        }

        val channels = adminService.listDeletableChannels(guild)
            .filterNot { channel -> channel.name.lowercase() in exceptions }

        if (channels.isEmpty()) {
            return mapOf("status" to "error", "error" to "Nenhum canal sobrou para excluir após aplicar exceções.")
        }

        return prepareChannelBulkDelete(channels)
    }

    // ── Delete bulk categories ───────────────────────────────────────────

    @Tool
    fun deleteCategoriesByNames(
        @Param("Nomes exatos das categorias a excluir, separados por virgula ou quebra de linha.") names: String,
    ): Map<String, String> {
        val requestedNames = splitNames(names)
        if (requestedNames.isEmpty()) {
            return mapOf("status" to "error", "error" to "Informe ao menos um nome de categoria.")
        }

        val categories = requestedNames.mapNotNull { adminService.findDeletableCategory(guild, it) }.distinctBy { it.id }
        if (categories.isEmpty()) {
            return mapOf("status" to "error", "error" to "Nenhuma categoria encontrada para os nomes informados.")
        }

        return prepareCategoryBulkDelete(categories)
    }

    @Tool
    fun deleteAllCategoriesExcept(
        @Param("Nomes exatos das categorias que devem ser preservadas, separados por virgula ou quebra de linha.") exceptNames: String,
    ): Map<String, String> {
        val exceptions = splitNames(exceptNames).map { it.lowercase() }.toSet()
        if (exceptions.isEmpty()) {
            return mapOf("status" to "error", "error" to "Para deletar todas as categorias, informe ao menos uma categoria de exceção.")
        }

        val categories = guild.categories
            .filterNot { it.name.lowercase() in exceptions }

        if (categories.isEmpty()) {
            return mapOf("status" to "error", "error" to "Nenhuma categoria sobrou para excluir após aplicar exceções.")
        }

        return prepareCategoryBulkDelete(categories)
    }

    @Tool
    fun deleteCategoriesContaining(
        @Param("Texto que deve aparecer no nome das categorias a excluir.") nameContains: String,
        @Param("Nomes exatos de categorias que devem ser preservadas, separados por virgula. Use string vazia se nao houver excecoes.") exceptNames: String,
    ): Map<String, String> {
        val contains = nameContains.trim()
        if (contains.isBlank()) {
            return mapOf("status" to "error", "error" to "Informe o texto que deve aparecer nas categorias a excluir.")
        }

        val exceptions = splitNames(exceptNames).map { it.lowercase() }.toSet()
        val categories = guild.categories
            .filter { it.name.contains(contains, ignoreCase = true) }
            .filterNot { it.name.lowercase() in exceptions }

        if (categories.isEmpty()) {
            return mapOf("status" to "error", "error" to "Nenhuma categoria encontrada com `$contains` após aplicar exceções.")
        }

        return prepareCategoryBulkDelete(categories)
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private suspend fun execute(command: DiscordCommand): Map<String, String> = runCatching {
        adminService.execute(guild, actor, command)
    }.fold(
        onSuccess = { result -> mapOf("status" to "success", "result" to result) },
        onFailure = { error -> mapOf("status" to "error", "error" to (error.message ?: error::class.simpleName.orEmpty())) },
    )

    private fun confirmationResponse(id: String, description: String): Map<String, String> = mapOf(
        "status" to "confirmation_required",
        "confirmationId" to id,
        "result" to "Confirmação necessária para excluir $description.",
    )

    private fun prepareChannelBulkDelete(channels: List<net.dv8tion.jda.api.entities.channel.middleman.GuildChannel>): Map<String, String> {
        val action = pendingDeleteStore.create(
            guildId = guild.id,
            actorId = actor.id,
            targetIds = channels.map { it.id },
            targetNames = channels.map { it.name },
            type = PendingDeleteType.CHANNEL,
        )

        return confirmationResponse(action.id, action.description)
    }

    private fun prepareCategoryBulkDelete(categories: List<Category>): Map<String, String> {
        val action = pendingDeleteStore.create(
            guildId = guild.id,
            actorId = actor.id,
            targetIds = categories.map { it.id },
            targetNames = categories.map { it.name },
            type = PendingDeleteType.CATEGORY,
        )

        return confirmationResponse(action.id, action.description)
    }

    private fun roleScore(role: Role): Int {
        val name = role.name.lowercase()
        val permissionScore = role.permissions.sumOf { permission ->
            when (permission) {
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

        return permissionScore + roleNameScore(name)
    }

    private fun roleNameScore(name: String): Int = when {
        name.containsAny("dono", "fundador", "owner", "founder") -> 9_000
        name.containsAny("admin", "administrador", "administrator") -> 8_000
        name.containsAny("gerente", "manager", "gestor") -> 7_000
        name.containsAny("moderador", "moderação", "mod", "moderator") -> 6_000
        name.containsAny("suporte", "staff", "helper", "assistente") -> 5_000
        name.containsAny("bot", "automação", "automation") -> 4_000
        name.containsAny("vip", "premium", "booster", "apoiador", "patrocinador") -> 3_000
        name.containsAny("membro", "member", "player", "usuario", "usuário") -> 2_000
        name.containsAny("visitante", "guest", "novato", "newbie") -> 1_000
        else -> 1_500
    }

    private fun String.containsAny(vararg needles: String): Boolean =
        needles.any { contains(it) }

    private fun splitNames(value: String): List<String> =
        value.split(',', '\n')
            .map { it.trim().trim('`', '#') }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
}
