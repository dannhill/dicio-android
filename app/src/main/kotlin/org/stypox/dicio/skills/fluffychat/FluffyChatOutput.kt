package org.stypox.dicio.skills.fluffychat

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.dicio.skill.context.SkillContext
import org.stypox.dicio.R
import org.stypox.dicio.io.graphical.Body
import org.stypox.dicio.io.graphical.Headline
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.util.ShareUtils
import org.stypox.dicio.util.getString

sealed interface FluffyChatOutput : HeadlineSpeechSkillOutput {
    data class Spoken(val message: String) : FluffyChatOutput {
        override fun getSpeechOutput(ctx: SkillContext): String = message
    }

    data class AutomationFailed(
        private val message: String,
        private val snapshot: String,
    ) : FluffyChatOutput {
        override fun getSpeechOutput(ctx: SkillContext): String = message

        @Composable
        override fun GraphicalOutput(ctx: SkillContext) {
            val context = LocalContext.current
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Headline(text = message)
                Body(text = snapshot)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextButton(onClick = { ShareUtils.copyToClipboard(context, snapshot) }) {
                        Text(ctx.getString(R.string.skill_pipepipe_copy_report))
                    }
                    TextButton(
                        onClick = {
                            ShareUtils.shareText(context, "Report schermata FluffyChat", snapshot)
                        }
                    ) {
                        Text(ctx.getString(R.string.skill_pipepipe_share_report))
                    }
                }
            }
        }
    }

    data object AccessibilityDisabled : FluffyChatOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_accessibility_disabled)

        @Composable
        override fun GraphicalOutput(ctx: SkillContext) {
            val context = LocalContext.current
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Headline(text = getSpeechOutput(ctx))
                Body(text = ctx.getString(R.string.skill_pipepipe_accessibility_disabled_hint))
                TextButton(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                ) {
                    Text(ctx.getString(R.string.skill_pipepipe_open_accessibility_settings))
                }
            }
        }
    }
}
