package org.stypox.dicio.skills.pipepipe

import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat.getSystemService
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
import org.stypox.dicio.sentences.Sentences.Pipepipe
import org.stypox.dicio.util.getString

class PipePipeSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<Pipepipe>
) : StandardRecognizerSkill<Pipepipe>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Pipepipe): SkillOutput {
        val audioManager = getSystemService(ctx.android, AudioManager::class.java)

        return when (inputData) {
            is Pipepipe.Search -> {
                val query = inputData.query?.trim().orEmpty()
                val intent = mainActivityIntent().apply {
                    putExtra("key_open_search", true)
                    putExtra("key_search_string", query)
                }
                ctx.android.startActivity(intent)
                PipePipeOutput.SearchTriggered(query)
            }

            is Pipepipe.OpenSubscriptions -> {
                ctx.android.startActivity(mainActivityIntent())
                val service = awaitAccessibilityService(ctx)
                when {
                    service == null -> PipePipeOutput.AccessibilityServiceDisabled
                    service.openSubscriptions() is AutomationResult.Success ->
                        PipePipeOutput.SubscriptionsOpened
                    else -> PipePipeOutput.AutomationFailed(
                        R.string.skill_pipepipe_open_failed,
                        service.dumpTree(),
                    )
                }
            }

            is Pipepipe.PlaySearch -> searchAndPlay(ctx, inputData.query?.trim().orEmpty())

            is Pipepipe.PlaySubscriptions -> startSubscriptions(ctx, background = false)

            is Pipepipe.ListenSubscriptions -> startSubscriptions(ctx, background = true)

            is Pipepipe.RefreshSubscriptions -> refreshSubscriptions(ctx)

            is Pipepipe.Skip -> {
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
                PipePipeOutput.Skipped
            }

            is Pipepipe.Rewind -> {
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_REWIND))
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_REWIND))
                PipePipeOutput.Rewound
            }

            is Pipepipe.Pause -> {
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
                PipePipeOutput.Paused
            }

            is Pipepipe.Resume -> {
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
                PipePipeOutput.Resumed
            }
        }
    }

    /**
     * Opens PipePipe and drives it until the subscription feed is actually playing, reporting what
     * really happened instead of claiming success unconditionally.
     */
    private suspend fun startSubscriptions(ctx: SkillContext, background: Boolean): SkillOutput {
        // open PipePipe in any case, so that the command is not a complete no-op when the
        // accessibility service turns out to be unavailable
        ctx.android.startActivity(mainActivityIntent())
        val service = awaitAccessibilityService(ctx)
            ?: return PipePipeOutput.AccessibilityServiceDisabled

        speakAcknowledgement(ctx, ctx.getString(R.string.skill_pipepipe_opening))

        return when (val result = service.playSubscriptions(background)) {
            is AutomationResult.Success ->
                if (background) {
                    PipePipeOutput.SubscriptionsListening
                } else {
                    PipePipeOutput.SubscriptionsPlaying
                }

            is AutomationResult.TargetNotFound -> PipePipeOutput.AutomationFailed(
                R.string.skill_pipepipe_play_failed,
                result.snapshot,
            )

            is AutomationResult.AppNotForeground -> PipePipeOutput.AutomationFailed(
                R.string.skill_pipepipe_play_failed,
                ctx.getString(R.string.skill_pipepipe_app_not_foreground),
            )

            is AutomationResult.FeedNotReachable -> PipePipeOutput.AutomationFailed(
                R.string.skill_pipepipe_play_failed,
                service.dumpTree(),
            )

            // only playSearchResults can report this
            is AutomationResult.QueueStarted -> PipePipeOutput.SearchResultsPlaying(result.count)
        }
    }

    /**
     * Searches on PipePipe and then starts the first [SEARCH_RESULT_COUNT] video results: the
     * first one plays right away and the others are appended to the queue.
     */
    private suspend fun searchAndPlay(ctx: SkillContext, query: String): SkillOutput {
        ctx.android.startActivity(
            mainActivityIntent().apply {
                putExtra("key_open_search", true)
                putExtra("key_search_string", query)
            }
        )
        val service = awaitAccessibilityService(ctx)
            ?: return PipePipeOutput.AccessibilityServiceDisabled

        speakAcknowledgement(ctx, ctx.getString(R.string.skill_pipepipe_searching, query))

        return when (val result = service.playSearchResults(SEARCH_RESULT_COUNT)) {
            is AutomationResult.QueueStarted -> PipePipeOutput.SearchResultsPlaying(result.count)

            is AutomationResult.TargetNotFound -> PipePipeOutput.AutomationFailed(
                R.string.skill_pipepipe_search_play_failed,
                result.snapshot,
            )

            else -> PipePipeOutput.AutomationFailed(
                R.string.skill_pipepipe_search_play_failed,
                service.dumpTree(),
            )
        }
    }

    /** Tells PipePipe to reload the subscription feed. */
    private suspend fun refreshSubscriptions(ctx: SkillContext): SkillOutput {
        ctx.android.startActivity(mainActivityIntent())
        val service = awaitAccessibilityService(ctx)
            ?: return PipePipeOutput.AccessibilityServiceDisabled

        speakAcknowledgement(ctx, ctx.getString(R.string.skill_pipepipe_opening))

        return when (service.refreshSubscriptions()) {
            is AutomationResult.Success -> PipePipeOutput.SubscriptionsRefreshing

            else -> PipePipeOutput.AutomationFailed(
                R.string.skill_pipepipe_refresh_failed,
                service.dumpTree(),
            )
        }
    }

    /**
     * Acknowledges the command right away, since driving PipePipe's UI takes several seconds.
     * Like `SkillEvaluator` does, speech output has to be triggered from the main thread.
     */
    private suspend fun speakAcknowledgement(ctx: SkillContext, text: String) {
        withContext(Dispatchers.Main) {
            ctx.speechOutputDevice.speak(text)
        }
    }

    /**
     * An explicit `ACTION_MAIN` intent *without* `CATEGORY_LAUNCHER`: PipePipe's `MainActivity` is
     * `singleTask` and its `onNewIntent` deliberately ignores launcher intents to preserve the
     * back stack, so `getLaunchIntentForPackage()` would just restore whatever screen the app was
     * left on. Without the launcher category the intent instead goes through `handleIntent()`,
     * which resets the app to its main page.
     */
    private fun mainActivityIntent(): Intent = Intent().apply {
        component = ComponentName(PACKAGE_NAME, MAIN_ACTIVITY)
        action = Intent.ACTION_MAIN
        flags = Intent.FLAG_ACTIVITY_NEW_TASK
    }

    /**
     * The running accessibility service, or `null` if it is not usable. When the service is enabled
     * in the system settings but has not connected yet (e.g. Dicio's process just started) it is
     * given a moment to come up, instead of immediately reporting it as disabled.
     */
    private suspend fun awaitAccessibilityService(ctx: SkillContext): DicioAccessibilityService? {
        DicioAccessibilityService.instance?.let { return it }
        if (!isAccessibilityServiceEnabled(ctx)) {
            return null
        }
        repeat(SERVICE_CONNECT_ATTEMPTS) {
            delay(SERVICE_CONNECT_POLL_MS)
            DicioAccessibilityService.instance?.let { return it }
        }
        return null
    }

    private fun isAccessibilityServiceEnabled(ctx: SkillContext): Boolean {
        val enabled = Settings.Secure.getString(
            ctx.android.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
        return enabled?.contains(DicioAccessibilityService::class.java.name) == true
    }

    companion object {
        const val PACKAGE_NAME = DicioAccessibilityService.PIPEPIPE_PACKAGE
        const val MAIN_ACTIVITY = "org.schabi.newpipe.MainActivity"

        private const val SERVICE_CONNECT_ATTEMPTS = 10
        private const val SERVICE_CONNECT_POLL_MS = 300L

        /** How many video results a search plays: the first one, plus four queued after it. */
        private const val SEARCH_RESULT_COUNT = 5
    }
}
