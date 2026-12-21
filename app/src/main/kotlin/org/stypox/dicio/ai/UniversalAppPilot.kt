package org.stypox.dicio.ai

import androidx.datastore.core.DataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.dicio.skill.context.SkillContext
import org.stypox.dicio.accessibility.AccessibilitySafetyPolicy
import org.stypox.dicio.accessibility.DicioAccessibilityService
import org.stypox.dicio.settings.datastore.UserSettings
import javax.inject.Inject
import javax.inject.Singleton

sealed interface PilotRunOutcome {
    data class Completed(val stepsTaken: Int, val summary: String) : PilotRunOutcome
    data class Stopped(val stepsTaken: Int, val reason: String) : PilotRunOutcome
    data object AccessibilityDisabled : PilotRunOutcome
    data object LlmDisabled : PilotRunOutcome
    data class Blocked(val packageName: String) : PilotRunOutcome
}

/**
 * Multi-step universal Android UI pilot powered by Kev 0.8B (`/v1/systemone`) or any local
 * OpenAI-compatible server on `127.0.0.1:8080`. Operates safely across ANY non-blocked app with:
 * - [AccessibilitySafetyPolicy] package/action denylists
 * - screen signature verification before executing each step
 * - confidence threshold (`>= 0.45`)
 * - concise spoken feedback per step (non-conversational)
 */
@Singleton
class UniversalAppPilot @Inject constructor(
    private val localLlmClient: LocalLlmClient,
    private val dataStore: DataStore<UserSettings>,
) {
    suspend fun runGoal(
        ctx: SkillContext,
        goal: String,
    ): PilotRunOutcome {
        val settings = dataStore.data.first()
        if (!settings.localLlmEnabled) return PilotRunOutcome.LlmDisabled

        val service = DicioAccessibilityService.instance
            ?: return PilotRunOutcome.AccessibilityDisabled

        val baseUrl = settings.localLlmUrl.ifBlank { DEFAULT_LOCAL_LLM_URL }
        val backend = settings.localLlmBackend.ifBlank { BACKEND_AUTO }
        val model = settings.localLlmModel
        val maxSteps = settings.localLlmMaxSteps.takeIf { it in 1..10 } ?: DEFAULT_MAX_STEPS

        var steps = 0
        repeat(maxSteps) { stepIdx ->
            val snapshot = service.capturePilotSnapshot()
                ?: return PilotRunOutcome.Blocked(service.getActiveForegroundPackage().orEmpty())

            if (AccessibilitySafetyPolicy.isPackageBlocked(snapshot.packageName)) {
                return PilotRunOutcome.Blocked(snapshot.packageName)
            }
            if (snapshot.candidates.size <= 2) {
                return PilotRunOutcome.Stopped(steps, "Nessun controllo leggibile sullo schermo")
            }

            val criteria = linkedMapOf<String, String>()
            val stateBuilder = StringBuilder()
                .append("User goal: ").append(goal)
                .append("\nCurrent app package: ").append(snapshot.packageName)
                .append("\nStep ").append(stepIdx + 1).append(" of ").append(maxSteps)
                .append("\nVisible candidate actions:\n")

            for (c in snapshot.candidates) {
                criteria[c.key] = c.title
                stateBuilder.append(c.key).append(": ").append(c.title).append('\n')
            }

            val decision = localLlmClient.chooseAction(
                baseUrl = baseUrl,
                backend = backend,
                model = model,
                state = stateBuilder.toString(),
                instructions = "Choose ONE next step towards the user's goal on this visible Android screen. " +
                    "Only choose a listed key. Choose finish if completed or uncertain.",
                criteria = criteria,
                minProbability = PILOT_MIN_CONFIDENCE,
            ) ?: return PilotRunOutcome.Stopped(steps, "Kev non ha risposto o la scelta è incerta")

            if (decision.choice == "finish") {
                return PilotRunOutcome.Completed(steps, "Obiettivo completato")
            }

            val candidate = snapshot.find(decision.choice)
                ?: return PilotRunOutcome.Stopped(steps, "Opzione non valida restituita dal modello")

            if (AccessibilitySafetyPolicy.isActionBlocked(candidate.title)) {
                return PilotRunOutcome.Stopped(steps, "Azione sensibile bloccata")
            }

            speakShort(ctx, describeStepItalian(candidate.title))

            val executed = service.executePilotCandidate(candidate, snapshot.screenSignature())
            if (!executed) {
                return PilotRunOutcome.Stopped(steps, "La schermata è cambiata prima dell'esecuzione")
            }
            steps += 1
            delay(SETTLE_AFTER_STEP_MS)
        }

        return PilotRunOutcome.Completed(steps, "Eseguiti $steps passaggi")
    }

    private suspend fun speakShort(ctx: SkillContext, text: String) {
        withContext(Dispatchers.Main) {
            ctx.speechOutputDevice.speak(text)
        }
    }

    private fun describeStepItalian(englishTitle: String): String = when {
        englishTitle.startsWith("Go back") -> "Torno indietro"
        englishTitle.startsWith("Scroll forward") -> "Scorro"
        englishTitle.startsWith("Tap '") -> "Tocco " + englishTitle.removePrefix("Tap '").removeSuffix("'")
        else -> "Eseguo"
    }

    companion object {
        private const val DEFAULT_MAX_STEPS = 4
        private const val PILOT_MIN_CONFIDENCE = 0.45
        private const val SETTLE_AFTER_STEP_MS = 750L
    }
}
