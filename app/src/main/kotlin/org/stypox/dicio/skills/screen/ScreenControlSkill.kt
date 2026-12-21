package org.stypox.dicio.skills.screen

import android.accessibilityservice.AccessibilityService
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.R
import org.stypox.dicio.accessibility.AutomationResult
import org.stypox.dicio.accessibility.DicioAccessibilityService
import org.stypox.dicio.ai.PilotRunOutcome
import org.stypox.dicio.ai.UniversalAppPilot
import org.stypox.dicio.io.graphical.Body
import org.stypox.dicio.io.graphical.Headline
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.sentences.Sentences.Screen
import org.stypox.dicio.util.ShareUtils
import org.stypox.dicio.util.getString

object ScreenControlInfo : SkillInfo("screen") {
    @Volatile
    var universalAppPilot: UniversalAppPilot? = null

    override fun name(context: Context) = context.getString(R.string.skill_name_screen)
    override fun sentenceExample(context: Context) = context.getString(R.string.skill_sentence_example_screen)

    @Composable
    override fun icon() = rememberVectorPainter(Icons.Default.TouchApp)

    override fun build(ctx: SkillContext): Skill<*>? {
        val data = Sentences.Screen[ctx.sentencesLanguage] ?: return null
        return ScreenControlSkill(ScreenControlInfo, data, universalAppPilot)
    }
}

class ScreenControlSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<Screen>,
    private val universalAppPilot: UniversalAppPilot? = null,
) : StandardRecognizerSkill<Screen>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Screen): SkillOutput {
        val svc = DicioAccessibilityService.instance
            ?: return ScreenOutput(ctx.getString(R.string.skill_screen_accessibility_disabled))

        return when (inputData) {
            is Screen.Click -> {
                val target = inputData.target?.trim().orEmpty()
                when (val res = svc.clickElementByText(target)) {
                    AutomationResult.Success ->
                        ScreenOutput(ctx.getString(R.string.skill_screen_clicked, target))
                    is AutomationResult.BlockedBySafetyPolicy ->
                        ScreenOutput(res.reason)
                    is AutomationResult.TargetNotFound ->
                        ScreenOutput(ctx.getString(R.string.skill_screen_failed), res.snapshot)
                    else -> ScreenOutput(ctx.getString(R.string.skill_screen_failed))
                }
            }

            is Screen.ScrollDown -> {
                when (val res = svc.scrollActiveApp(forward = true)) {
                    AutomationResult.Success -> ScreenOutput(ctx.getString(R.string.skill_screen_scrolled_down))
                    is AutomationResult.BlockedBySafetyPolicy -> ScreenOutput(res.reason)
                    else -> ScreenOutput(ctx.getString(R.string.skill_screen_failed))
                }
            }

            is Screen.ScrollUp -> {
                when (val res = svc.scrollActiveApp(forward = false)) {
                    AutomationResult.Success -> ScreenOutput(ctx.getString(R.string.skill_screen_scrolled_up))
                    is AutomationResult.BlockedBySafetyPolicy -> ScreenOutput(res.reason)
                    else -> ScreenOutput(ctx.getString(R.string.skill_screen_failed))
                }
            }

            is Screen.GoBack -> {
                svc.performNavigationAction(AccessibilityService.GLOBAL_ACTION_BACK)
                ScreenOutput(ctx.getString(R.string.skill_screen_back))
            }

            is Screen.GoHome -> {
                svc.performNavigationAction(AccessibilityService.GLOBAL_ACTION_HOME)
                ScreenOutput(ctx.getString(R.string.skill_screen_home))
            }

            is Screen.ReadScreen -> {
                val summary = svc.readActiveScreenSummary()
                ScreenOutput(summary ?: ctx.getString(R.string.skill_screen_empty))
            }

            is Screen.TypeText -> {
                val text = inputData.text?.trim().orEmpty()
                when (val res = svc.inputTextIntoFocusedField(text)) {
                    AutomationResult.Success -> ScreenOutput(ctx.getString(R.string.skill_screen_typed))
                    is AutomationResult.BlockedBySafetyPolicy -> ScreenOutput(res.reason)
                    else -> ScreenOutput(ctx.getString(R.string.skill_screen_failed))
                }
            }

            is Screen.PilotGoal -> {
                val goal = inputData.goal?.trim().orEmpty()
                val pilot = universalAppPilot
                    ?: return ScreenOutput("Pilota locale non disponibile")
                when (val outcome = pilot.runGoal(ctx, goal)) {
                    is PilotRunOutcome.Completed -> ScreenOutput(outcome.summary)
                    is PilotRunOutcome.Stopped -> ScreenOutput(outcome.reason)
                    PilotRunOutcome.AccessibilityDisabled ->
                        ScreenOutput(ctx.getString(R.string.skill_screen_accessibility_disabled))
                    PilotRunOutcome.LlmDisabled ->
                        ScreenOutput("Abilita il modello locale nelle impostazioni Guida AI")
                    is PilotRunOutcome.Blocked ->
                        ScreenOutput("Azione bloccata su app protetta")
                }
            }
        }
    }
}

private data class ScreenOutput(
    private val text: String,
    private val snapshot: String? = null,
) : HeadlineSpeechSkillOutput {
    override fun getSpeechOutput(ctx: SkillContext): String = text

    @Composable
    override fun GraphicalOutput(ctx: SkillContext) {
        if (snapshot == null) {
            Headline(text = text)
        } else {
            val context = LocalContext.current
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Headline(text = text)
                Body(text = snapshot)
                TextButton(onClick = { ShareUtils.copyToClipboard(context, snapshot) }) {
                    Text(context.getString(R.string.skill_pipepipe_copy_report))
                }
            }
        }
    }
}
