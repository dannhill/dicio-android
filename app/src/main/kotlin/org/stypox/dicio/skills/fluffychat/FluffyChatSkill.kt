package org.stypox.dicio.skills.fluffychat

import android.content.Intent
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.R
import org.stypox.dicio.accessibility.AutomationResult
import org.stypox.dicio.accessibility.DicioAccessibilityService
import org.stypox.dicio.io.adaptive.ItalianPhoneticMatcher
import org.stypox.dicio.sentences.Sentences.Fluffychat
import org.stypox.dicio.skills.notify.NotificationTextSanitizer
import org.stypox.dicio.skills.notify.NotifyHandler
import org.stypox.dicio.skills.notify.RichNotification
import org.stypox.dicio.util.getString

class FluffyChatSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<Fluffychat>,
) : StandardRecognizerSkill<Fluffychat>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Fluffychat): SkillOutput {
        val italian = ctx.sentencesLanguage == "it"
        val handler = NotifyHandler.Instance

        return when (inputData) {
            is Fluffychat.ReadUnread -> readMessages(ctx, handler, senderQuery = null, italian = italian)
            is Fluffychat.ReadFrom -> readMessages(ctx, handler, inputData.sender?.trim(), italian)
            is Fluffychat.PlayVoice -> playVoiceMessage(ctx, handler, senderQuery = null)
            is Fluffychat.PlayVoiceFrom -> playVoiceMessage(ctx, handler, inputData.sender?.trim())
            is Fluffychat.Reply -> reply(ctx, handler, inputData.sender?.trim(), inputData.message?.trim().orEmpty())
            is Fluffychat.ReplyLast -> reply(ctx, handler, lastReadSender, inputData.message?.trim().orEmpty())
            is Fluffychat.MarkRead -> markRead(ctx, handler)
        }
    }

    private fun readMessages(
        ctx: SkillContext,
        handler: NotifyHandler?,
        senderQuery: String?,
        italian: Boolean,
    ): SkillOutput {
        if (handler == null) {
            return FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_no_listener))
        }
        val list = findFluffyNotifications(handler, senderQuery)
        if (list.isEmpty()) {
            return FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_no_unread))
        }

        val top = list.first()
        lastReadNotificationKey = top.key
        lastReadSender = top.sender

        val spoken = list.take(3).joinToString(". ") { notif ->
            val who = notif.conversationTitle?.takeIf { it.isNotBlank() && it != notif.sender }
                ?.let { "${notif.sender} in $it" }
                ?: notif.sender
            val recentMsgs = notif.messages.takeLast(2).joinToString(", ") { msg ->
                if (msg.isVoiceMessage) {
                    if (italian) "ha inviato un messaggio vocale" else "sent a voice message"
                } else {
                    NotificationTextSanitizer.sanitizeForSpeech(msg.text, italian = italian, maxChars = 160)
                }
            }
            if (italian) "$who dice: $recentMsgs" else "$who says: $recentMsgs"
        }
        return FluffyChatOutput.Spoken(spoken)
    }

    private suspend fun playVoiceMessage(
        ctx: SkillContext,
        handler: NotifyHandler?,
        senderQuery: String?,
    ): SkillOutput {
        val targetQuery = senderQuery?.takeIf { it.isNotBlank() } ?: lastReadSender
        var openedViaNotification = false

        if (handler != null) {
            val candidates = findFluffyNotifications(handler, targetQuery)
            val voiceNotif = candidates.firstOrNull { it.isVoiceMessage } ?: candidates.firstOrNull()
            if (voiceNotif != null) {
                lastReadNotificationKey = voiceNotif.key
                lastReadSender = voiceNotif.sender
                openedViaNotification = handler.openNotification(voiceNotif)
            }
        }

        if (!openedViaNotification) {
            val launch = findFluffyLaunchIntent(ctx)
                ?: return FluffyChatOutput.Spoken("FluffyChat non è installato")
            launch.flags = Intent.FLAG_ACTIVITY_NEW_TASK
            ctx.android.startActivity(launch)
        }

        val svc = awaitAccessibilityService(ctx) ?: return FluffyChatOutput.AccessibilityDisabled
        withContext(Dispatchers.Main) {
            ctx.speechOutputDevice.speak("Apro FluffyChat")
        }

        return when (val res = svc.playFluffyChatVoiceMessage(targetQuery, openedViaNotification)) {
            is AutomationResult.Success ->
                FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_voice_playing))
            is AutomationResult.TargetNotFound ->
                FluffyChatOutput.AutomationFailed(
                    ctx.getString(R.string.skill_fluffychat_voice_failed),
                    res.snapshot,
                )
            else -> FluffyChatOutput.AutomationFailed(
                ctx.getString(R.string.skill_fluffychat_voice_failed),
                svc.dumpAnyActiveTree(),
            )
        }
    }

    private fun reply(
        ctx: SkillContext,
        handler: NotifyHandler?,
        senderQuery: String?,
        message: String,
    ): SkillOutput {
        if (handler == null) {
            return FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_no_listener))
        }
        if (message.isBlank()) {
            return FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_reply_failed))
        }
        val target = findFluffyNotifications(handler, senderQuery).firstOrNull { it.replyAction != null }
            ?: return FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_reply_failed))
        val ok = handler.sendDirectReply(target, message)
        return if (ok) {
            FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_replied, target.sender))
        } else {
            FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_reply_failed))
        }
    }

    private fun markRead(ctx: SkillContext, handler: NotifyHandler?): SkillOutput {
        if (handler == null) {
            return FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_no_listener))
        }
        val notifications = handler.getRichNotifications { NotifyHandler.isFluffyChatPackage(it) }
        var count = 0
        for (n in notifications) {
            if (handler.triggerMarkAsRead(n)) count += 1
        }
        return if (count > 0) {
            FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_marked_read))
        } else {
            FluffyChatOutput.Spoken(ctx.getString(R.string.skill_fluffychat_mark_read_failed))
        }
    }

    private fun findFluffyNotifications(
        handler: NotifyHandler,
        senderQuery: String?,
    ): List<RichNotification> {
        val active = handler.getRichNotifications { NotifyHandler.isFluffyChatPackage(it) }
            .ifEmpty { handler.getRecentCachedNotifications { NotifyHandler.isFluffyChatPackage(it) } }
        if (senderQuery.isNullOrBlank()) {
            // If we just read a specific notification, keep continuity when playing voice / replying
            val lastKey = lastReadNotificationKey
            if (lastKey != null) {
                active.firstOrNull { it.key == lastKey }?.let { pinned ->
                    return listOf(pinned) + active.filterNot { it.key == lastKey }
                }
            }
            return active
        }
        val cleanQuery = ItalianPhoneticMatcher.clean(senderQuery)
        return active.filter { notif ->
            val senderScore = ItalianPhoneticMatcher.similarityScore(notif.sender, cleanQuery)
            val convScore = notif.conversationTitle?.let {
                ItalianPhoneticMatcher.similarityScore(it, cleanQuery)
            } ?: 0.0
            notif.sender.contains(senderQuery, ignoreCase = true) ||
                notif.conversationTitle?.contains(senderQuery, ignoreCase = true) == true ||
                maxOf(senderScore, convScore) >= 0.72
        }
    }

    private fun findFluffyLaunchIntent(ctx: SkillContext): Intent? {
        val pm = ctx.android.packageManager
        for (pkg in KNOWN_FLUFFYCHAT_PACKAGES) {
            pm.getLaunchIntentForPackage(pkg)?.let { return it }
        }
        return null
    }

    private suspend fun awaitAccessibilityService(ctx: SkillContext): DicioAccessibilityService? {
        DicioAccessibilityService.instance?.let { return it }
        val enabled = Settings.Secure.getString(
            ctx.android.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
        if (enabled?.contains(DicioAccessibilityService::class.java.name) != true) {
            return null
        }
        repeat(10) {
            delay(300L)
            DicioAccessibilityService.instance?.let { return it }
        }
        return null
    }

    companion object {
        private val KNOWN_FLUFFYCHAT_PACKAGES = listOf(
            "chat.fluffy.fluffychat",
            "chat.fluffy.fluffychat.fdroid",
        )

        @Volatile
        var lastReadNotificationKey: String? = null
        @Volatile
        var lastReadSender: String? = null
    }
}
