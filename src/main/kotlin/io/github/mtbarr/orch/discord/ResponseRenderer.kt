package io.github.mtbarr.orch.discord

import io.github.mtbarr.orch.agent.PromptAgentResult
import io.github.mtbarr.orch.discord.confirmation.PendingDeleteAction
import io.github.mtbarr.orch.discord.confirmation.PendingRoleReorderAction
import io.github.mtbarr.orch.i18n.I18n
import io.github.mtbarr.orch.i18n.M
import net.dv8tion.jda.api.components.actionrow.ActionRow
import net.dv8tion.jda.api.components.buttons.Button
import net.dv8tion.jda.api.entities.Message
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel
import net.dv8tion.jda.api.interactions.InteractionHook
import java.util.concurrent.TimeUnit

fun InteractionHook.sendPromptResult(result: PromptAgentResult, guildId: String) {
    val pendingDelete = result.pendingDeleteAction
    val pendingRoleReorder = result.pendingRoleReorderAction
    when {
        pendingDelete != null -> editOriginal(
            I18n.message(guildId, M.confirm_delete, pendingDelete.description)
        ).setComponents(deleteConfirmationRow(pendingDelete, guildId)).queue()

        pendingRoleReorder != null -> editOriginal(
            I18n.message(guildId, M.confirm_reorder, pendingRoleReorder.description)
        ).setComponents(roleReorderConfirmationRow(pendingRoleReorder, guildId)).queue()

        else -> editOriginal(result.message).queue { msg -> scheduleDeletion(msg, 15) }
    }
}

fun TextChannel.sendPromptResult(result: PromptAgentResult, guildId: String) {
    val pendingDelete = result.pendingDeleteAction
    val pendingRoleReorder = result.pendingRoleReorderAction
    when {
        pendingDelete != null -> sendMessage(
            I18n.message(guildId, M.confirm_delete, pendingDelete.description)
        ).setComponents(deleteConfirmationRow(pendingDelete, guildId)).queue()

        pendingRoleReorder != null -> sendMessage(
            I18n.message(guildId, M.confirm_reorder, pendingRoleReorder.description)
        ).setComponents(roleReorderConfirmationRow(pendingRoleReorder, guildId)).queue()

        else -> sendMessage(result.message.take(1_900)).queue { msg -> scheduleDeletion(msg, 15) }
    }
}

fun scheduleDeletion(message: Message, delaySeconds: Long) {
    if (message.isEphemeral) return
    message.delete().queueAfter(delaySeconds, TimeUnit.SECONDS)
}

fun scheduleDeletion(hook: InteractionHook, delaySeconds: Long) {
    hook.deleteOriginal().queueAfter(delaySeconds, TimeUnit.SECONDS)
}

fun deleteConfirmationRow(action: PendingDeleteAction, guildId: String): ActionRow = ActionRow.of(
    Button.danger("delete-confirm:${action.id}", I18n.message(guildId, M.confirm_delete_yes)),
    Button.secondary("delete-cancel:${action.id}", I18n.message(guildId, M.confirm_delete_no)),
)

fun roleReorderConfirmationRow(action: PendingRoleReorderAction, guildId: String): ActionRow = ActionRow.of(
    Button.primary("role-reorder-confirm:${action.id}", I18n.message(guildId, M.confirm_reorder_yes)),
    Button.secondary("role-reorder-cancel:${action.id}", I18n.message(guildId, M.confirm_reorder_no)),
)
