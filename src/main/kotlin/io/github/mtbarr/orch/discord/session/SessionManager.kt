package io.github.mtbarr.orch.discord.session

import dev.minn.jda.ktx.coroutines.await
import io.github.mtbarr.orch.discord.session.PromptSession
import io.github.mtbarr.orch.discord.session.PromptSessionStore
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member

class SessionManager(private val store: PromptSessionStore) {

    suspend fun getOrCreateChannel(guild: Guild, member: Member): String {
        store.getByActor(guild.id, member.id)?.let { existing ->
            guild.getTextChannelById(existing.channelId)?.let { return it.asMention }
            store.removeByActor(guild.id, member.id)
        }

        val channelName = member.effectiveName
            .lowercase()
            .replace(Regex("[^a-z0-9_-]"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
            .ifBlank { "sessao" }
            .take(80)

        val allowMember = listOf(
            Permission.VIEW_CHANNEL,
            Permission.MESSAGE_SEND,
            Permission.MESSAGE_HISTORY,
            Permission.USE_APPLICATION_COMMANDS,
        )
        val allowBot = allowMember + Permission.MANAGE_CHANNEL
        val denyEveryone = listOf(Permission.VIEW_CHANNEL)

        val channel = guild.createTextChannel(channelName)
            .addPermissionOverride(guild.publicRole, emptyList(), denyEveryone)
            .addPermissionOverride(member, allowMember, emptyList())
            .addPermissionOverride(guild.selfMember, allowBot, emptyList())
            .setTopic("Sessão privada do Orch com ${member.effectiveName}. Digite `encerrar` para finalizar.")
            .reason("Sessão privada iniciada via /sessao")
            .await()

        store.put(
            PromptSession(
                guildId = guild.id,
                channelId = channel.id,
                actorId = member.id,
            )
        )

        channel.sendMessage(
            "Sessão iniciada. Converse comigo neste canal; vou usar atalhos locais quando possível e chamar a IA só quando necessário.\n" +
                    "Para terminar, digite `encerrar` ou use `/sessao encerrar`."
        ).queue()

        return channel.asMention
    }

    suspend fun close(guild: Guild, member: Member): String {
        val session = store.removeByActor(guild.id, member.id)
            ?: return "Você não tem uma sessão aberta neste servidor."
        val channel = guild.getTextChannelById(session.channelId)
            ?: return "Sessão encerrada; o canal já não existe."

        channel.delete().reason("Sessão privada encerrada via /sessao").await()
        return "Sessão encerrada e canal apagado."
    }
}