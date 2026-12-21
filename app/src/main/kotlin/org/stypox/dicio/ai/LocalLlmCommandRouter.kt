package org.stypox.dicio.ai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.first
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillOutput
import org.stypox.dicio.accessibility.AutomationResult
import org.stypox.dicio.accessibility.DicioAccessibilityService
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.settings.datastore.UserSettings
import org.stypox.dicio.skills.chatgpt.ChatGptVoiceLauncher
import org.stypox.dicio.skills.driving.DrivingNotesRepository
import org.stypox.dicio.skills.media.MediaSessionHelper
import org.stypox.dicio.skills.navigation.NavigationIntentBuilder
import org.stypox.dicio.skills.navigation.SavedPlacesRepository
import org.stypox.dicio.skills.notify.NotifyHandler
import org.stypox.dicio.skills.pipepipe.PipePipeSkill
import javax.inject.Inject
import javax.inject.Singleton

private class RouterSpeechOutput(private val text: String) : HeadlineSpeechSkillOutput {
    override fun getSpeechOutput(ctx: SkillContext): String = text
}

/**
 * Fallback router that converts free-form Italian/English utterances into deterministic actions
 * or multi-step screen piloting when a local LLM (Kev `/v1/systemone` or OpenAI-compatible
 * `llama-server`) is enabled and reachable on loopback.
 */
@Singleton
class LocalLlmCommandRouter @Inject constructor(
    private val localLlmClient: LocalLlmClient,
    private val universalAppPilot: UniversalAppPilot,
    private val dataStore: DataStore<UserSettings>,
    private val mediaSessionHelper: MediaSessionHelper,
    private val savedPlacesRepository: SavedPlacesRepository,
    private val drivingNotesRepository: DrivingNotesRepository,
) {
    suspend fun tryRoute(ctx: SkillContext, utterance: String): SkillOutput? {
        val settings = dataStore.data.first()
        if (!settings.localLlmEnabled) return null

        val baseUrl = settings.localLlmUrl.ifBlank { DEFAULT_LOCAL_LLM_URL }
        val backend = settings.localLlmBackend.ifBlank { BACKEND_AUTO }
        val model = settings.localLlmModel
        val activePkg = DicioAccessibilityService.instance?.getActiveForegroundPackage().orEmpty()

        val resolved = localLlmClient.resolveBackend(backend)
        if (resolved == BACKEND_OPENAI) {
            val cmd = localLlmClient.routeCommandWithOpenAi(
                baseUrl = baseUrl,
                model = model,
                systemPrompt = ROUTER_SYSTEM_PROMPT,
                userPrompt = "Foreground app: ${activePkg.ifBlank { "unknown" }}\nUser utterance: $utterance",
            )
            if (cmd != null) {
                return executeToolCommand(ctx, utterance, cmd)
            }
        }

        // Kev / Auto choice routing
        val criteria = buildKevIntentCriteria(activePkg)
        val decision = localLlmClient.chooseAction(
            baseUrl = baseUrl,
            backend = backend,
            model = model,
            state = "User spoken command (Italian/English): $utterance\nForeground app: ${activePkg.ifBlank { "none" }}",
            instructions = "Choose the single best action matching the user's command. Choose 'none' if unclear.",
            criteria = criteria,
            minProbability = 0.45,
        ) ?: return null

        return executeChoiceDecision(ctx, utterance, decision.choice)
    }

    private fun buildKevIntentCriteria(activePkg: String): Map<String, String> = linkedMapOf(
        "media_pause" to "Pause current audio or video",
        "media_play" to "Resume or play current audio or video",
        "media_next" to "Skip to next video or track",
        "media_prev" to "Go back to previous video or track",
        "pipepipe_subs_audio" to "Play PipePipe subscriptions in background audio",
        "fluffychat_read" to "Read new messages from FluffyChat",
        "fluffychat_voice" to "Play latest voice audio message on FluffyChat",
        "chatgpt_voice" to "Open ChatGPT voice call mode",
        "screen_read" to "Read text currently shown on screen",
        "screen_scroll_down" to "Scroll down on current app",
        "screen_scroll_up" to "Scroll up on current app",
        "screen_back" to "Go back one screen",
        "pilot_current_app" to if (activePkg.isNotBlank()) "Operate current app ($activePkg) toward the user's goal" else "Operate current app toward the user's goal",
        "none" to "Command does not match any safe action",
    )

    private suspend fun executeChoiceDecision(
        ctx: SkillContext,
        utterance: String,
        choice: String,
    ): SkillOutput? = when (choice) {
        "media_pause" -> {
            mediaSessionHelper.pause(PipePipeSkill.PACKAGE_NAME)
            RouterSpeechOutput("In pausa")
        }
        "media_play" -> {
            mediaSessionHelper.play(PipePipeSkill.PACKAGE_NAME)
            RouterSpeechOutput("Riprendo")
        }
        "media_next" -> {
            mediaSessionHelper.skipToNext(PipePipeSkill.PACKAGE_NAME)
            RouterSpeechOutput("Successivo")
        }
        "media_prev" -> {
            mediaSessionHelper.skipToPrevious(PipePipeSkill.PACKAGE_NAME)
            RouterSpeechOutput("Precedente")
        }
        "pipepipe_subs_audio" -> {
            val svc = DicioAccessibilityService.instance
                ?: return RouterSpeechOutput("Attiva l'accessibilità per PipePipe")
            val launch = Intent().apply {
                component = android.content.ComponentName(PipePipeSkill.PACKAGE_NAME, PipePipeSkill.MAIN_ACTIVITY)
                action = Intent.ACTION_MAIN
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            ctx.android.startActivity(launch)
            when (svc.playSubscriptions(background = true)) {
                is AutomationResult.Success -> RouterSpeechOutput("Ascolto le iscrizioni in sottofondo")
                else -> RouterSpeechOutput("Non riesco ad avviare le iscrizioni su PipePipe")
            }
        }
        "fluffychat_read" -> {
            val handler = NotifyHandler.Instance
                ?: return RouterSpeechOutput("Attiva l'accesso alle notifiche per FluffyChat")
            val unread = handler.getRichNotifications { NotifyHandler.isFluffyChatPackage(it) }
            if (unread.isEmpty()) {
                RouterSpeechOutput("Nessun nuovo messaggio su FluffyChat")
            } else {
                val n = unread.first()
                RouterSpeechOutput("Messaggio da ${n.sender}: ${n.latestText}")
            }
        }
        "fluffychat_voice" -> {
            val handler = NotifyHandler.Instance
            val voice = handler?.getRichNotifications { NotifyHandler.isFluffyChatPackage(it) }
                ?.firstOrNull { it.isVoiceMessage }
            val openedViaNotif = voice != null && handler.openNotification(voice)
            val svc = DicioAccessibilityService.instance
                ?: return RouterSpeechOutput("Attiva l'accessibilità per riprodurre il vocale")
            when (svc.playFluffyChatVoiceMessage(null, openedViaNotif)) {
                is AutomationResult.Success -> RouterSpeechOutput("Riproduco il messaggio vocale")
                else -> RouterSpeechOutput("Non ho trovato il messaggio vocale su FluffyChat")
            }
        }
        "chatgpt_voice" -> {
            val result = ChatGptVoiceLauncher.launch(ctx.android)
            RouterSpeechOutput(result.spokenFeedback)
        }
        "screen_read" -> {
            val summary = DicioAccessibilityService.instance?.readActiveScreenSummary()
            RouterSpeechOutput(summary ?: "Nessun testo leggibile sullo schermo")
        }
        "screen_scroll_down" -> {
            DicioAccessibilityService.instance?.scrollActiveApp(forward = true)
            RouterSpeechOutput("Scorro giù")
        }
        "screen_scroll_up" -> {
            DicioAccessibilityService.instance?.scrollActiveApp(forward = false)
            RouterSpeechOutput("Scorro su")
        }
        "screen_back" -> {
            DicioAccessibilityService.instance?.performNavigationAction(AccessibilityService.GLOBAL_ACTION_BACK)
            RouterSpeechOutput("Indietro")
        }
        "pilot_current_app" -> runPilot(ctx, utterance)
        else -> null
    }

    private suspend fun executeToolCommand(
        ctx: SkillContext,
        utterance: String,
        cmd: LlmToolCommand,
    ): SkillOutput? {
        return when (cmd.tool) {
        "media_control" -> {
            when (cmd.args["action"]?.lowercase()) {
                "play", "resume" -> mediaSessionHelper.play(PipePipeSkill.PACKAGE_NAME)
                "pause", "stop" -> mediaSessionHelper.pause(PipePipeSkill.PACKAGE_NAME)
                "next", "skip" -> mediaSessionHelper.skipToNext(PipePipeSkill.PACKAGE_NAME)
                "prev", "previous" -> mediaSessionHelper.skipToPrevious(PipePipeSkill.PACKAGE_NAME)
                "seek_forward" -> mediaSessionHelper.seekRelative(30_000L, PipePipeSkill.PACKAGE_NAME)
                "seek_backward" -> mediaSessionHelper.seekRelative(-30_000L, PipePipeSkill.PACKAGE_NAME)
                else -> return null
            }
            RouterSpeechOutput(cmd.say.ifBlank { "Fatto" })
        }
        "maps_navigate" -> {
            val dest = cmd.args["destination"]?.trim().orEmpty()
            if (dest.isEmpty()) return null
            val resolved = savedPlacesRepository.resolve(dest)?.second ?: dest
            val avoidTolls = cmd.args["avoid_tolls"]?.equals("true", ignoreCase = true) == true
            val uri = NavigationIntentBuilder.buildMapsNavigationUri(resolved, avoidTolls)
            NavigationIntentBuilder.launchMapsOrFallback(ctx.android, uri, resolved)
            RouterSpeechOutput(cmd.say.ifBlank { "Navigo verso $dest" })
        }
        "chatgpt_voice" -> {
            val launched = ChatGptVoiceLauncher.launch(ctx.android)
            RouterSpeechOutput(cmd.say.ifBlank { launched.spokenFeedback })
        }
        "screen_click" -> {
            val target = cmd.args["label"]?.trim().orEmpty()
            if (target.isEmpty()) return null
            val res = DicioAccessibilityService.instance?.clickElementByText(target)
            RouterSpeechOutput(
                if (res is AutomationResult.Success) cmd.say.ifBlank { "Tocco $target" }
                else "Non trovo $target sullo schermo"
            )
        }
        "screen_scroll" -> {
            val down = cmd.args["direction"]?.lowercase() != "up"
            DicioAccessibilityService.instance?.scrollActiveApp(forward = down)
            RouterSpeechOutput(cmd.say.ifBlank { if (down) "Scorro giù" else "Scorro su" })
        }
        "screen_back" -> {
            DicioAccessibilityService.instance?.performNavigationAction(AccessibilityService.GLOBAL_ACTION_BACK)
            RouterSpeechOutput(cmd.say.ifBlank { "Indietro" })
        }
        "screen_read" -> {
            val summary = DicioAccessibilityService.instance?.readActiveScreenSummary()
            RouterSpeechOutput(summary ?: "Nessun testo leggibile sullo schermo")
        }
        "save_note" -> {
            val text = cmd.args["text"]?.trim().orEmpty()
            if (text.isEmpty()) return null
            drivingNotesRepository.addNote(text)
            RouterSpeechOutput(cmd.say.ifBlank { "Nota salvata" })
        }
        "pilot_current_app" -> runPilot(ctx, cmd.args["goal"]?.ifBlank { utterance } ?: utterance)
        "fluffychat_read" -> executeChoiceDecision(ctx, utterance, "fluffychat_read")
        "fluffychat_voice" -> executeChoiceDecision(ctx, utterance, "fluffychat_voice")
        "speak" -> cmd.say.takeIf { it.isNotBlank() }?.let { RouterSpeechOutput(it) }
        else -> null
        }
    }

    private suspend fun runPilot(ctx: SkillContext, goal: String): SkillOutput {
        return when (val out = universalAppPilot.runGoal(ctx, goal)) {
            is PilotRunOutcome.Completed -> RouterSpeechOutput(out.summary)
            is PilotRunOutcome.Stopped -> RouterSpeechOutput(out.reason)
            PilotRunOutcome.AccessibilityDisabled ->
                RouterSpeechOutput("Attiva il servizio di accessibilità per controllare le app")
            PilotRunOutcome.LlmDisabled ->
                RouterSpeechOutput("Modello locale disattivato")
            is PilotRunOutcome.Blocked ->
                RouterSpeechOutput("Azione bloccata su app protetta")
        }
    }

    companion object {
        private val ROUTER_SYSTEM_PROMPT = """
            You are Dicio's local driving command router for Android.
            Return ONLY a single compact JSON object: {"tool":"<name>","args":{...},"say":"<brief Italian confirmation>"}.
            Available tools:
            - media_control: args {"action":"play|pause|next|prev|seek_forward|seek_backward"}
            - maps_navigate: args {"destination":"<place>","avoid_tolls":"true|false"}
            - chatgpt_voice: args {}
            - fluffychat_read: args {}
            - fluffychat_voice: args {}
            - screen_click: args {"label":"<visible button text>"}
            - screen_scroll: args {"direction":"down|up"}
            - screen_back: args {}
            - screen_read: args {}
            - save_note: args {"text":"<note>"}
            - pilot_current_app: args {"goal":"<goal>"}
            - none: args {}
            Keep "say" under 8 words in Italian. If unsure, return {"tool":"none","args":{},"say":""}.
        """.trimIndent()
    }
}
