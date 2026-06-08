package io.github.mtbarr.orch.discord

import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.channel.attribute.ICategorizableChannel
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel

object PostExecutionChecker {

    fun verify(guild: Guild, command: DiscordCommand): String? {
        return when (command) {
            is DiscordCommand.CreateTextChannel -> checkChannelInCategory(
                guild,
                command.name,
                command.categoryName,
                "texto"
            )

            is DiscordCommand.CreateVoiceChannel -> checkChannelInCategory(
                guild,
                command.name,
                command.categoryName,
                "voz"
            )

            is DiscordCommand.EditChannel -> checkEditChannel(guild, command)
            is DiscordCommand.EditRoleColor -> checkRoleColor(guild, command)
            is DiscordCommand.EditRolePermissions -> checkRolePermissions(guild, command)
            else -> null
        }
    }

    private fun checkChannelInCategory(guild: Guild, name: String, categoryName: String?, kind: String): String? {
        val channel = guild.channels.firstOrNull {
            it.name.equals(name, ignoreCase = true)
        } ?: return null

        if (categoryName.isNullOrBlank()) return null

        val parent = (channel as? ICategorizableChannel)?.parentCategory
        val actualParentName = parent?.name
            ?: return "Aviso: o canal de $kind `#$name` foi criado, mas a categoria `$categoryName` não foi encontrada. O canal ficou na raiz do servidor."

        if (!actualParentName.equals(categoryName, ignoreCase = true)) {
            return "Aviso: o canal de $kind `#$name` foi criado dentro de `$actualParentName` em vez de `$categoryName`."
        }

        return null
    }

    private fun checkEditChannel(guild: Guild, command: DiscordCommand.EditChannel): String? {
        val channel = guild.channels.firstOrNull {
            it.name.equals(command.channelName, ignoreCase = true) ||
                    (command.newName != null && it.name.equals(command.newName, ignoreCase = true))
        } ?: return null

        val warnings = mutableListOf<String>()

        if (command.newName != null && !channel.name.equals(command.newName, ignoreCase = true)) {
            warnings.add("o nome não foi alterado para `${command.newName}`")
        }

        if (command.newCategoryName != null) {
            val parent = (channel as? ICategorizableChannel)?.parentCategory
            if (parent == null || !parent.name.equals(command.newCategoryName, ignoreCase = true)) {
                warnings.add("não foi movido para a categoria `${command.newCategoryName}`")
            }
        }

        if (channel is TextChannel && command.slowmodeSeconds != null) {
            if (channel.slowmode != command.slowmodeSeconds) {
                warnings.add("slowmode ficou ${channel.slowmode}s em vez de ${command.slowmodeSeconds}s")
            }
        }

        if (warnings.isEmpty()) return null
        return "Aviso na edição do canal `${channel.name}`: ${warnings.joinToString("; ")}."
    }

    private fun checkRoleColor(guild: Guild, command: DiscordCommand.EditRoleColor): String? {
        val role = guild.roles.firstOrNull { it.name.equals(command.roleName, ignoreCase = true) }
            ?: return null

        val expectedRgb = parseHexColor(command.hexColor)
        val actualRgb = role.colorRaw

        if (expectedRgb != null && expectedRgb != actualRgb) {
            return "Aviso: a cor do cargo `${role.name}` ficou `#${
                String.format(
                    "%06X",
                    actualRgb and 0xFFFFFF
                )
            }` em vez de `${command.hexColor}`."
        }

        return null
    }

    private fun checkRolePermissions(guild: Guild, command: DiscordCommand.EditRolePermissions): String? {
        val role = guild.roles.firstOrNull { it.name.equals(command.roleName, ignoreCase = true) }
            ?: return null

        val warnings = mutableListOf<String>()

        val currentPerms = role.permissions.map { it.name }.toSet()

        for (perm in command.permissionsToGrant) {
            val permName = resolvePermission(perm)?.name ?: continue
            if (permName !in currentPerms) {
                warnings.add("permissão `$permName` não foi concedida")
            }
        }

        for (perm in command.permissionsToRevoke) {
            val permName = resolvePermission(perm)?.name ?: continue
            if (permName in currentPerms) {
                warnings.add("permissão `$permName` não foi revogada")
            }
        }

        if (warnings.isEmpty()) return null
        return "Aviso nas permissões do cargo `${role.name}`: ${warnings.joinToString("; ")}."
    }

    private fun parseHexColor(hex: String): Int? = runCatching {
        val sanitized = hex.trimStart('#')
        if (sanitized.length != 6) return null
        sanitized.toInt(16)
    }.getOrNull()

}