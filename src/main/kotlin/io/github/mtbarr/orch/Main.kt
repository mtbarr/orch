package io.github.mtbarr.orch

import dev.minn.jda.ktx.jdabuilder.light
import io.github.mtbarr.orch.agent.DiscordPromptAgent
import io.github.mtbarr.orch.agent.GroqPromptAgent
import io.github.mtbarr.orch.config.Env
import io.github.mtbarr.orch.discord.DiscordAdminService
import io.github.mtbarr.orch.discord.OrchEvents
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteStore
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderStore
import io.github.mtbarr.orch.discord.inviteUrl
import io.github.mtbarr.orch.discord.registerOrchCommands
import io.github.mtbarr.orch.discord.session.PromptSessionStore
import io.github.mtbarr.orch.discord.session.SessionManager
import io.github.mtbarr.orch.persistence.restorePersistedState
import io.github.mtbarr.orch.ratelimit.AdaptiveRateLimiter
import io.github.mtbarr.orch.server.ServerProfileStore
import net.dv8tion.jda.api.OnlineStatus
import net.dv8tion.jda.api.requests.GatewayIntent

fun main() {
    val token = Env.require("DISCORD_TOKEN", "Defina DISCORD_TOKEN com o token do bot do Discord.")

    val adminService = DiscordAdminService()
    val deleteStore = PendingDeleteStore()
    val reorderStore = PendingRoleReorderStore()
    val sessionStore = PromptSessionStore()
    val promptAgent = DiscordPromptAgent(adminService, deleteStore, reorderStore)
    val groqAgent = GroqPromptAgent(adminService, deleteStore, reorderStore)
    val rateLimiter = AdaptiveRateLimiter()

    restorePersistedState(deleteStore, reorderStore, sessionStore)
    ServerProfileStore.loadAll()

    val jda = light(token = token) {
        setStatus(OnlineStatus.ONLINE)
        enableIntents(
            GatewayIntent.GUILD_MESSAGES,
            GatewayIntent.MESSAGE_CONTENT
        )
    }

    jda.awaitReady()
    println("Invite do bot: ${inviteUrl(jda)}")
    jda.registerOrchCommands()

    OrchEvents(
        promptAgent = promptAgent,
        groqAgent = groqAgent,
        rateLimiter = rateLimiter,
        deleteStore = deleteStore,
        reorderStore = reorderStore,
        sessionStore = sessionStore,
        sessionManager = SessionManager(sessionStore),
        adminService = adminService,
        helpText = {
            """
            Commands:
            `/prompt request:crie um canal de texto chamado anuncios`
            `/prompt request:crie um canal de voz chamado reuniao`
            `/channel create <name> [category]`
            `/channel delete <name>`
            `/channel edit <name> [new-name] [topic] [nsfw] [slowmode]`
            `/category create <name>`
            `/category rename <name> <new-name>`
            `/category delete <name>`
            `/role create <name>`
            `/role color <name> <color>`
            `/role permissions <name> [grant] [revoke]`
            `/role list`
            `/ban <user-id> [reason]`
            `/sessao start` to open a private channel.
            """.trimIndent()
        },
    ).register(jda)

    println("Bot connected as ${jda.selfUser.asTag}. Commands: /prompt, /channel, /category, /role, /ban, /sessao, /idioma")
}