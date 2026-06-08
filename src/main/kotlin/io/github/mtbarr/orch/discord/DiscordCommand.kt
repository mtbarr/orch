package io.github.mtbarr.orch.discord

import net.dv8tion.jda.api.Permission

sealed interface DiscordCommand {
    val requiredPermission: Permission

    data class CreateTextChannel(
        val name: String,
        val categoryName: String? = null,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_CHANNEL
    }

    data class CreateVoiceChannel(
        val name: String,
        val categoryName: String? = null,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_CHANNEL
    }

    data class CreateForumChannel(
        val name: String,
        val categoryName: String? = null,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_CHANNEL
    }

    data class CreateCategory(
        val name: String,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_CHANNEL
    }

    data class CreateGroup(
        val name: String,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_ROLES
    }

    data class EditRoleColor(
        val roleName: String,
        val hexColor: String,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_ROLES
    }

    data class EditRolePermissions(
        val roleName: String,
        val permissionsToGrant: List<String>,
        val permissionsToRevoke: List<String>,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_ROLES
    }

    data class BanMember(
        val userId: String,
        val reason: String? = null,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.BAN_MEMBERS
    }

    data class EditChannel(
        val channelName: String,
        val newName: String?,
        val newTopic: String?,
        val newCategoryName: String?,
        val isNsfw: Boolean?,
        val slowmodeSeconds: Int?,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_CHANNEL
    }

    data class EditCategory(
        val categoryName: String,
        val newName: String?,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_CHANNEL
    }

    data class RestrictCategoryMessagingToAdmins(
        val categoryName: String,
    ) : DiscordCommand {
        override val requiredPermission: Permission = Permission.MANAGE_CHANNEL
    }
}