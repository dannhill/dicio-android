package org.stypox.dicio.skills.notify

import android.app.Notification as AndroidNotification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat

data class ChatMessage(
    val sender: String,
    val text: String,
    val timestampMs: Long,
    val isVoiceMessage: Boolean,
)

data class RichNotification(
    val key: String,
    val packageName: String,
    val appName: String,
    val postTimeMs: Long,
    val conversationTitle: String?,
    val sender: String,
    val messages: List<ChatMessage>,
    val isVoiceMessage: Boolean,
    val contentIntent: PendingIntent?,
    val replyAction: AndroidNotification.Action?,
    val markAsReadAction: AndroidNotification.Action?,
) {
    val latestText: String
        get() = messages.lastOrNull()?.text.orEmpty()
}

/** Pure-Kotlin semantic classifier helpers used by [NotifyHandler] and unit tests. */
object NotificationActionClassifier {
    private val REPLY_LABELS = listOf("rispondi", "reply")
    private val MARK_READ_LABELS = listOf("segna come letto", "segna letti", "mark as read", "read")

    fun isMarkAsReadLabel(title: CharSequence?): Boolean {
        val lower = title?.toString()?.trim()?.lowercase() ?: return false
        return MARK_READ_LABELS.any { lower == it || lower.contains(it) }
    }

    fun isReplyLabel(title: CharSequence?): Boolean {
        val lower = title?.toString()?.trim()?.lowercase() ?: return false
        return REPLY_LABELS.any { lower == it || lower.contains(it) }
    }
}

open class NotifyHandler : NotificationListenerService() {
    companion object Companion {
        private const val TAG: String = "NotifyHandler"
        private const val MAX_RECENT_CACHE = 40
        private const val DEDUPE_WINDOW_MS = 2_000L

        var Instance: NotifyHandler? = null

        /** Optional hook invoked when a messaging notification arrives (wired to AdaptiveVoiceMemory). */
        @Volatile
        var onSenderHeard: ((String) -> Unit)? = null

        private val FLUFFYCHAT_PREFIXES = listOf("chat.fluffy.fluffychat", "fluffychat")
        private val MESSAGING_PACKAGE_HINTS = listOf(
            "fluffychat", "whatsapp", "telegram", "signal", "simplex", "element", "messenger", "sms", "mms"
        )

        fun isFluffyChatPackage(packageName: String): Boolean {
            val lower = packageName.lowercase()
            return FLUFFYCHAT_PREFIXES.any { lower.contains(it) }
        }

        private fun isMessagingPackage(packageName: String): Boolean {
            val lower = packageName.lowercase()
            return MESSAGING_PACKAGE_HINTS.any { lower.contains(it) }
        }
    }

    private val recentLock = Any()
    private val recentByKey = LinkedHashMap<String, RichNotification>()
    private val lastFingerprints = HashMap<String, Long>()

    override fun onCreate() {
        super.onCreate()
        Instance = this
    }

    override fun onDestroy() {
        super.onDestroy()
        Instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        sbn ?: return
        val rich = parseStatusBarNotification(sbn) ?: return

        // Burst deduplication (same package + sender + text within 2s)
        val fingerprint = "${rich.packageName}|${rich.sender}|${rich.latestText}"
        val now = System.currentTimeMillis()
        val isDuplicate = synchronized(recentLock) {
            val last = lastFingerprints[fingerprint]
            lastFingerprints[fingerprint] = now
            last != null && (now - last) < DEDUPE_WINDOW_MS
        }
        if (isDuplicate) return

        synchronized(recentLock) {
            recentByKey.remove(rich.key)
            recentByKey[rich.key] = rich
            while (recentByKey.size > MAX_RECENT_CACHE) {
                recentByKey.iterator().let { it.next(); it.remove() }
            }
        }

        if (isMessagingPackage(rich.packageName)) {
            if (rich.sender.isNotBlank()) onSenderHeard?.invoke(rich.sender)
            rich.conversationTitle?.takeIf { it.isNotBlank() }?.let { onSenderHeard?.invoke(it) }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        sbn ?: return
        synchronized(recentLock) {
            recentByKey.remove(sbn.key)
        }
    }

    /**
     * Legacy method preserved for backward compatibility with existing callers.
     */
    fun getActiveNotificationsList(): List<Notification> {
        return getRichNotifications().map { rich ->
            val title = rich.conversationTitle?.takeIf { it.isNotBlank() }?.let { conv ->
                if (rich.sender.isNotBlank() && !conv.equals(rich.sender, ignoreCase = true)) {
                    "$conv — ${rich.sender}"
                } else {
                    conv
                }
            } ?: rich.sender
            val message = rich.latestText
            Notification(rich.appName, title, message)
        }
    }

    /**
     * Returns active notifications parsed with `MessagingStyle` support, voice-message detection,
     * and reply/mark-as-read actions, newest first.
     */
    fun getRichNotifications(
        packageFilter: ((String) -> Boolean)? = null,
    ): List<RichNotification> {
        val active = try {
            activeNotifications ?: emptyArray()
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to read activeNotifications", t)
            emptyArray()
        }
        return active.mapNotNull { sbn ->
            if (packageFilter != null && !packageFilter(sbn.packageName)) return@mapNotNull null
            parseStatusBarNotification(sbn)
        }.sortedByDescending { it.postTimeMs }
    }

    fun getRecentCachedNotifications(
        packageFilter: ((String) -> Boolean)? = null,
    ): List<RichNotification> = synchronized(recentLock) {
        recentByKey.values
            .filter { packageFilter == null || packageFilter(it.packageName) }
            .sortedByDescending { it.postTimeMs }
    }

    fun openNotification(notification: RichNotification): Boolean {
        val pi = notification.contentIntent ?: return false
        return try {
            pi.send()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed firing contentIntent for ${notification.packageName}", t)
            false
        }
    }

    fun sendDirectReply(notification: RichNotification, replyText: String): Boolean {
        val action = notification.replyAction ?: return false
        val remoteInputs = action.remoteInputs ?: return false
        if (remoteInputs.isEmpty() || replyText.isBlank()) return false

        val intent = Intent()
        val bundle = Bundle()
        for (input in remoteInputs) {
            bundle.putCharSequence(input.resultKey, replyText.trim())
        }
        RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
        return try {
            action.actionIntent.send(this, 0, intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed sending RemoteInput reply to ${notification.packageName}", t)
            false
        }
    }

    fun triggerMarkAsRead(notification: RichNotification): Boolean {
        val action = notification.markAsReadAction ?: return false
        return try {
            action.actionIntent.send()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed triggering mark-as-read for ${notification.packageName}", t)
            false
        }
    }

    private fun parseStatusBarNotification(sbn: StatusBarNotification): RichNotification? {
        val notif = sbn.notification ?: return null
        // Skip group summary placeholders
        if ((notif.flags and AndroidNotification.FLAG_GROUP_SUMMARY) != 0) return null

        val extras = notif.extras ?: Bundle.EMPTY
        val fallbackTitle = extras.getCharSequence(AndroidNotification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val fallbackText = (extras.getCharSequence(AndroidNotification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(AndroidNotification.EXTRA_TEXT))?.toString()?.trim().orEmpty()

        val messagingStyle = try {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notif)
        } catch (_: Throwable) {
            null
        }

        val messages: List<ChatMessage> = if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
            messagingStyle.messages.mapNotNull { m ->
                val txt = m.text?.toString()?.trim().orEmpty()
                if (txt.isEmpty()) return@mapNotNull null
                val sender = m.person?.name?.toString()?.trim()
                    ?: fallbackTitle
                val isVoice = NotificationTextSanitizer.isVoiceMessageText(txt) ||
                    (m.dataMimeType?.startsWith("audio/") == true)
                ChatMessage(
                    sender = sender,
                    text = txt,
                    timestampMs = m.timestamp,
                    isVoiceMessage = isVoice,
                )
            }
        } else if (fallbackTitle.isNotEmpty() || fallbackText.isNotEmpty()) {
            listOf(
                ChatMessage(
                    sender = fallbackTitle,
                    text = fallbackText,
                    timestampMs = sbn.postTime,
                    isVoiceMessage = NotificationTextSanitizer.isVoiceMessageText(fallbackText),
                )
            )
        } else {
            emptyList()
        }

        if (messages.isEmpty()) return null

        val actions = notif.actions ?: emptyArray()
        val replyAction = actions.firstOrNull { action ->
            val hasRemoteInput = !action.remoteInputs.isNullOrEmpty()
            hasRemoteInput && (
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                    action.semanticAction == AndroidNotification.Action.SEMANTIC_ACTION_REPLY) ||
                    NotificationActionClassifier.isReplyLabel(action.title) ||
                    hasRemoteInput
                )
        }
        val markAsReadAction = actions.firstOrNull { action ->
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                action.semanticAction == AndroidNotification.Action.SEMANTIC_ACTION_MARK_AS_READ) ||
                NotificationActionClassifier.isMarkAsReadLabel(action.title)
        }

        val appName = try {
            val appInfo = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            ""
        }

        val conversationTitle = messagingStyle?.conversationTitle?.toString()?.takeIf { it.isNotBlank() }
        val latestSender = messages.last().sender.ifBlank { fallbackTitle }
        val hasVoice = messages.any { it.isVoiceMessage }

        return RichNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            appName = appName,
            postTimeMs = sbn.postTime,
            conversationTitle = conversationTitle,
            sender = latestSender,
            messages = messages,
            isVoiceMessage = hasVoice,
            contentIntent = notif.contentIntent,
            replyAction = replyAction,
            markAsReadAction = markAsReadAction,
        )
    }
}

/**
 * Either [message] or [title] will be non-empty
 */
data class Notification(
    val appName: String,
    val title: String,
    val message: String,
)
