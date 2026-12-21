package org.stypox.dicio.skills.chatgpt

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import org.stypox.dicio.accessibility.AutomationResult
import org.stypox.dicio.accessibility.ChatGptUiTargets
import org.stypox.dicio.accessibility.DicioAccessibilityService

data class ChatGptLaunchResult(
    val launched: Boolean,
    val usedAccessibility: Boolean,
    val spokenFeedback: String,
    val diagnosticSnapshot: String? = null,
)

/**
 * 3-tier resilient launcher for ChatGPT Voice Mode (`com.openai.chatgpt`):
 * 1. Direct exported voice activity (`AssistantActivity`, `VoiceModeActivity`)
 * 2. `ACTION_VOICE_COMMAND` targeted at `com.openai.chatgpt`
 * 3. Standard launcher intent + `DicioAccessibilityService.triggerChatGptVoiceMode()`
 */
object ChatGptVoiceLauncher {
    private const val TAG = "ChatGptVoiceLauncher"
    const val PACKAGE_NAME = ChatGptUiTargets.PACKAGE_NAME

    private val VOICE_ACTIVITIES = listOf(
        "com.openai.voice.assistant.AssistantActivity",
        "com.openai.voice.VoiceModeActivity",
    )

    suspend fun launch(context: Context): ChatGptLaunchResult {
        // Tier 1: direct voice mode activity (may be blocked if unexported in newer builds)
        for (activityClass in VOICE_ACTIVITIES) {
            try {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    component = ComponentName(PACKAGE_NAME, activityClass)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
                return ChatGptLaunchResult(
                    launched = true,
                    usedAccessibility = false,
                    spokenFeedback = "Apro ChatGPT vocale",
                )
            } catch (t: Throwable) {
                Log.d(TAG, "Direct launch failed for $activityClass: ${t.javaClass.simpleName}")
            }
        }

        // Tier 2: package-scoped ACTION_VOICE_COMMAND
        try {
            val intent = Intent(Intent.ACTION_VOICE_COMMAND).apply {
                `package` = PACKAGE_NAME
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                return ChatGptLaunchResult(
                    launched = true,
                    usedAccessibility = false,
                    spokenFeedback = "Avvio ChatGPT vocale",
                )
            }
        } catch (t: Throwable) {
            Log.d(TAG, "ACTION_VOICE_COMMAND failed: ${t.javaClass.simpleName}")
        }

        // Tier 3: open ChatGPT main screen and click the Voice Mode button via Accessibility
        val mainIntent = context.packageManager.getLaunchIntentForPackage(PACKAGE_NAME)
            ?: return ChatGptLaunchResult(
                launched = false,
                usedAccessibility = false,
                spokenFeedback = "ChatGPT non è installato",
            )
        mainIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        return try {
            context.startActivity(mainIntent)
            val svc = DicioAccessibilityService.instance
            if (svc == null) {
                ChatGptLaunchResult(
                    launched = true,
                    usedAccessibility = false,
                    spokenFeedback = "Ho aperto ChatGPT. Attiva l'accessibilità per il tocco automatico",
                )
            } else {
                when (val auto = svc.triggerChatGptVoiceMode()) {
                    is AutomationResult.Success -> ChatGptLaunchResult(
                        launched = true,
                        usedAccessibility = true,
                        spokenFeedback = "ChatGPT vocale pronto",
                    )
                    is AutomationResult.TargetNotFound -> ChatGptLaunchResult(
                        launched = true,
                        usedAccessibility = true,
                        spokenFeedback = "Ho aperto ChatGPT ma non trovo il pulsante vocale",
                        diagnosticSnapshot = auto.snapshot,
                    )
                    else -> ChatGptLaunchResult(
                        launched = true,
                        usedAccessibility = true,
                        spokenFeedback = "Ho aperto ChatGPT",
                    )
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed launching ChatGPT main activity", t)
            ChatGptLaunchResult(
                launched = false,
                usedAccessibility = false,
                spokenFeedback = "Impossibile aprire ChatGPT",
            )
        }
    }
}
