package io.github.mtbarr.orch.discord

import io.github.mtbarr.orch.config.Env
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions
import net.dv8tion.jda.api.interactions.commands.OptionType
import net.dv8tion.jda.api.interactions.commands.build.CommandData
import net.dv8tion.jda.api.interactions.commands.build.Commands
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData

private val ADMIN = DefaultMemberPermissions.enabledFor(Permission.ADMINISTRATOR)

fun JDA.registerOrchCommands() {
    val commands = listOf(
        Commands.slash("prompt", "Execute an admin prompt with Google ADK tools")
            .addOption(OptionType.STRING, "request", "Request for the LLM to execute via tool calling", true)
            .setDefaultPermissions(ADMIN),
        Commands.slash("sessao", "Create or end a private Orch session")
            .addSubcommands(
                SubcommandData("start", "Create a private channel to chat with the bot"),
                SubcommandData("end", "End your private session and delete the channel"),
            )
            .setDefaultPermissions(ADMIN),
        Commands.slash("idioma", "Change the bot language on this server")
            .addOption(OptionType.STRING, "codigo", "Language code (ex: pt-BR, en)", true)
            .setDefaultPermissions(ADMIN),
        channelCommand(),
        categoryCommand(),
        roleCommand(),
        banCommand(),
        voiceCommand(),
        configCommand(),
        trashCommand(),
    )

    deleteGlobalCommandNamed("orch")
    commands.forEach { upsertCommand(it).queue() }

    val guildId = Env.get("DISCORD_GUILD_ID")
    if (!guildId.isNullOrBlank()) {
        val guild = getGuildById(guildId)
            ?: error("Server DISCORD_GUILD_ID=$guildId not found for slash command registration.")
        upsertGuildCommands(guild, commands)
        return
    }

    require(guilds.isNotEmpty()) { "Bot is not in any server. Use the invite URL printed in the console." }
    guilds.forEach { guild -> upsertGuildCommands(guild, commands) }
}

private fun channelCommand(): SlashCommandData = Commands.slash("channel", "Manage text, voice, and forum channels")
    .addSubcommands(
        SubcommandData("create", "Create a text channel")
            .addOption(OptionType.STRING, "name", "Channel name", true)
            .addOption(OptionType.STRING, "category", "Parent category name", false),
        SubcommandData("create-voice", "Create a voice channel")
            .addOption(OptionType.STRING, "name", "Channel name", true)
            .addOption(OptionType.STRING, "category", "Parent category name", false),
        SubcommandData("create-forum", "Create a forum channel")
            .addOption(OptionType.STRING, "name", "Channel name", true)
            .addOption(OptionType.STRING, "category", "Parent category name", false),
        SubcommandData("edit", "Edit a channel")
            .addOption(OptionType.STRING, "name", "Current channel name", true)
            .addOption(OptionType.STRING, "new-name", "New channel name", false)
            .addOption(OptionType.STRING, "topic", "New channel topic", false)
            .addOption(OptionType.BOOLEAN, "nsfw", "Mark as NSFW", false)
            .addOption(OptionType.INTEGER, "slowmode", "Slowmode in seconds (0-21600)", false),
        SubcommandData("delete", "Delete a channel (requires confirmation)")
            .addOption(OptionType.STRING, "name", "Channel name to delete", true),
    )
    .setDefaultPermissions(ADMIN)

private fun categoryCommand(): SlashCommandData = Commands.slash("category", "Manage categories")
    .addSubcommands(
        SubcommandData("create", "Create a category")
            .addOption(OptionType.STRING, "name", "Category name", true),
        SubcommandData("rename", "Rename a category")
            .addOption(OptionType.STRING, "name", "Current category name", true)
            .addOption(OptionType.STRING, "new-name", "New category name", true),
        SubcommandData("delete", "Delete a category (requires confirmation)")
            .addOption(OptionType.STRING, "name", "Category name to delete", true),
    )
    .setDefaultPermissions(ADMIN)

private fun roleCommand(): SlashCommandData = Commands.slash("role", "Manage roles")
    .addSubcommands(
        SubcommandData("create", "Create a role")
            .addOption(OptionType.STRING, "name", "Role name", true),
        SubcommandData("color", "Change a role's color")
            .addOption(OptionType.STRING, "name", "Role name", true)
            .addOption(OptionType.STRING, "color", "Color in #RRGGBB or name (e.g. blue, red)", true),
        SubcommandData("permissions", "Grant or revoke permissions")
            .addOption(OptionType.STRING, "name", "Role name", true)
            .addOption(OptionType.STRING, "grant", "Permissions to grant (comma-separated)", false)
            .addOption(OptionType.STRING, "revoke", "Permissions to revoke (comma-separated)", false),
        SubcommandData("list", "List all editable roles with permissions"),
    )
    .setDefaultPermissions(ADMIN)

private fun banCommand(): SlashCommandData = Commands.slash("ban", "Ban a user by Discord ID")
    .addOption(OptionType.STRING, "user-id", "Discord user ID", true)
    .addOption(OptionType.STRING, "reason", "Ban reason", false)
    .setDefaultPermissions(ADMIN)

private fun voiceCommand(): SlashCommandData = Commands.slash("voice", "Manage your private voice channels")
    .addSubcommands(
        SubcommandData("create", "Create a private voice channel")
            .addOption(OptionType.STRING, "name", "Channel name (defaults to your name)", false),
        SubcommandData("invite", "Allow a user to join your private channel")
            .addOption(OptionType.USER, "user", "User to invite", true),
        SubcommandData("kick", "Remove a user from your private channel")
            .addOption(OptionType.USER, "user", "User to kick", true),
        SubcommandData("lock", "Only invited users can connect"),
        SubcommandData("unlock", "Anyone can connect to your channel"),
        SubcommandData("limit", "Set the user limit for your channel")
            .addOption(OptionType.INTEGER, "limit", "Max users (0 = unlimited)", true),
        SubcommandData("name", "Rename your private channel")
            .addOption(OptionType.STRING, "name", "New channel name", true),
        SubcommandData("disband", "Delete your private channel"),
    )

private fun configCommand(): SlashCommandData = Commands.slash("config", "Configure server settings")
    .addSubcommands(
        SubcommandData("lobby", "Set the voice channel lobby for private channels")
            .addOption(OptionType.CHANNEL, "channel", "Voice channel to use as lobby", true),
    )
    .setDefaultPermissions(ADMIN)

private fun trashCommand(): SlashCommandData = Commands.slash("trash", "Manage hidden channels")
    .addSubcommands(
        SubcommandData("list", "Show all hidden channels"),
        SubcommandData("restore", "Restore a hidden channel by name")
            .addOption(OptionType.STRING, "name", "Channel name to restore", true),
        SubcommandData("purge", "Permanently delete all hidden channels"),
    )
    .setDefaultPermissions(ADMIN)

private fun JDA.deleteGlobalCommandNamed(name: String) {
    retrieveCommands().queue { cmds -> cmds.filter { it.name == name }.forEach { it.delete().queue() } }
}

private fun upsertGuildCommands(guild: Guild, commands: List<CommandData>) {
    commands.forEach { guild.upsertCommand(it).queue() }
    guild.retrieveCommands().queue { cmds -> cmds.filter { it.name == "orch" }.forEach { it.delete().queue() } }
}

fun inviteUrl(jda: JDA): String {
    val permissions = Permission.getRaw(Permission.ADMINISTRATOR)
    return "https://discord.com/oauth2/authorize?client_id=${jda.selfUser.id}&permissions=$permissions&scope=bot%20applications.commands"
}
