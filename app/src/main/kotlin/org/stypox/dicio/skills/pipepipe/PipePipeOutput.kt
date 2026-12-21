package org.stypox.dicio.skills.pipepipe

import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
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

sealed interface PipePipeOutput : HeadlineSpeechSkillOutput {

    data class SearchTriggered(val query: String) : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_searching, query)
    }

    object SubscriptionsOpened : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_subscriptions_opened)
    }

    object SubscriptionsPlaying : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_subscriptions_playing)
    }

    object SubscriptionsListening : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_subscriptions_listening)
    }

    object SubscriptionsRefreshing : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_subscriptions_refreshing)
    }

    data class SearchResultsPlaying(private val count: Int) : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            if (count == 1) {
                ctx.getString(R.string.skill_pipepipe_playing_one_result)
            } else {
                ctx.getString(R.string.skill_pipepipe_playing_results, count)
            }
    }

    /**
     * The accessibility service is not running, so nothing can be automated. On Android 13+ (and
     * therefore on GrapheneOS) a sideloaded app also needs "Allow restricted settings" before its
     * accessibility toggle can be turned on at all, hence the explicit hint and shortcut.
     */
    object AccessibilityServiceDisabled : PipePipeOutput {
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
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = ctx.getString(R.string.skill_pipepipe_open_accessibility_settings))
                }
            }
        }
    }

    /**
     * PipePipe was opened but the automation could not complete. [snapshot] describes what was on
     * screen instead and can be shared, which is the only way to correct the selectors when no
     * device is attached to a computer.
     */
    data class AutomationFailed(
        @StringRes private val messageRes: Int,
        private val snapshot: String,
    ) : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String = ctx.getString(messageRes)

        @Composable
        override fun GraphicalOutput(ctx: SkillContext) {
            val context = LocalContext.current
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Headline(text = getSpeechOutput(ctx))
                Body(text = snapshot)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextButton(onClick = { ShareUtils.copyToClipboard(context, snapshot) }) {
                        Text(text = ctx.getString(R.string.skill_pipepipe_copy_report))
                    }
                    TextButton(
                        onClick = {
                            ShareUtils.shareText(
                                context,
                                ctx.getString(R.string.skill_pipepipe_report_title),
                                snapshot,
                            )
                        },
                    ) {
                        Text(text = ctx.getString(R.string.skill_pipepipe_share_report))
                    }
                }
            }
        }
    }

    object Skipped : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_skipped)
    }

    object Rewound : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_rewound)
    }

    object Paused : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_paused)
    }

    object Resumed : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_resumed)
    }

    object Previous : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_previous)
    }

    data class SoughtForward(private val seconds: Int) : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_seek_forward, seconds)
    }

    data class SoughtBackward(private val seconds: Int) : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_seek_backward, seconds)
    }

    object Restarted : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_restarted)
    }

    data class SpokenText(private val text: String) : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String = text
    }

    data class EnqueuedResults(private val count: Int) : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_enqueued, count)
    }

    object PlayModeChanged : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_play_mode_changed)
    }

    object PlayerClosed : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_player_closed)
    }
}
