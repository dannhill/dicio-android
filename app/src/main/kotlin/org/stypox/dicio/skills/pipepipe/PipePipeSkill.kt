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
import org.stypox.dicio.skills.media.MediaSessionHelper
import org.stypox.dicio.util.getString
import java.util.Locale

class PipePipeSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<Pipepipe>,
    private val mediaSessionHelper: MediaSessionHelper? = null,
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

            is Pipepipe.EnqueueSearch -> searchAndEnqueue(ctx, inputData.query?.trim().orEmpty())

            is Pipepipe.PlaySubscriptions -> startSubscriptions(ctx, background = false)

            is Pipepipe.ListenSubscriptions -> startSubscriptions(ctx, background = true)

            is Pipepipe.RefreshSubscriptions -> refreshSubscriptions(ctx)

            is Pipepipe.Skip -> {
                val handled = mediaSessionHelper?.skipToNext(PACKAGE_NAME) ?: false
                if (!handled) {
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
                }
                PipePipeOutput.Skipped
            }

            is Pipepipe.Previous -> {
                val handled = mediaSessionHelper?.skipToPrevious(PACKAGE_NAME) ?: false
                if (!handled) {
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
                }
                PipePipeOutput.Previous
            }

            is Pipepipe.Rewind -> {
                if (mediaSessionHelper != null) {
                    mediaSessionHelper.seekRelative(-DEFAULT_SEEK_SECONDS * 1000L, PACKAGE_NAME)
                } else {
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_REWIND))
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_REWIND))
                }
                PipePipeOutput.Rewound
            }

            is Pipepipe.SeekForward -> {
                val secs = inputData.duration?.toJavaDuration()?.seconds
                    ?.toInt()?.coerceIn(5, 3600) ?: DEFAULT_SEEK_FORWARD_SECONDS
                mediaSessionHelper?.seekRelative(secs * 1000L, PACKAGE_NAME)
                    ?: run {
                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
                    }
                PipePipeOutput.SoughtForward(secs)
            }

            is Pipepipe.SeekBackward -> {
                val secs = inputData.duration?.toJavaDuration()?.seconds
                    ?.toInt()?.coerceIn(5, 3600) ?: DEFAULT_SEEK_SECONDS
                mediaSessionHelper?.seekRelative(-secs * 1000L, PACKAGE_NAME)
                    ?: run {
                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_REWIND))
                        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_REWIND))
                    }
                PipePipeOutput.SoughtBackward(secs)
            }

            is Pipepipe.Restart -> {
                val ok = mediaSessionHelper?.seekToStart(PACKAGE_NAME) == true
                if (ok) PipePipeOutput.Restarted
                else PipePipeOutput.SpokenText(ctx.getString(R.string.skill_pipepipe_nothing_playing))
            }

            is Pipepipe.NowPlaying -> {
                val info = mediaSessionHelper?.getNowPlaying(PACKAGE_NAME)
                if (info == null || info.title.isBlank()) {
                    PipePipeOutput.SpokenText(ctx.getString(R.string.skill_pipepipe_nothing_playing))
                } else {
                    val text = if (info.artist.isNotBlank()) {
                        ctx.getString(R.string.skill_pipepipe_now_playing_with_artist, info.title, info.artist)
                    } else {
                        ctx.getString(R.string.skill_pipepipe_now_playing, info.title)
                    }
                    PipePipeOutput.SpokenText(text)
                }
            }

            is Pipepipe.SetSpeed -> {
                val parsed = PipePipeSpeedParser.parse(inputData.speed)
                if (parsed == null || mediaSessionHelper == null) {
                    return PipePipeOutput.SpokenText(ctx.getString(R.string.skill_pipepipe_speed_failed))
                }
                val targetSpeed = when (parsed) {
                    is PipePipeSpeedParser.ParsedSpeed.Absolute -> parsed.speed
                    is PipePipeSpeedParser.ParsedSpeed.RelativeDelta -> {
                        val curr = mediaSessionHelper.getNowPlaying(PACKAGE_NAME)?.playbackSpeed ?: 1.0f
                        (curr + parsed.delta).coerceIn(PipePipeSpeedParser.MIN_SPEED, PipePipeSpeedParser.MAX_SPEED)
                    }
                }
                val ok = mediaSessionHelper.setPlaybackSpeed(targetSpeed, PACKAGE_NAME)
                if (ok) {
                    val label = String.format(Locale.ITALIAN, "%.2gx", targetSpeed)
                    PipePipeOutput.SpokenText(ctx.getString(R.string.skill_pipepipe_speed_set, label))
                } else {
                    PipePipeOutput.SpokenText(ctx.getString(R.string.skill_pipepipe_speed_failed))
                }
            }

            is Pipepipe.ChangePlayMode -> {
                val ok = mediaSessionHelper?.sendCustomActionMatching(
                    PACKAGE_NAME,
                    listOf("ACTION_CHANGE_PLAY_MODE", "Shuffle", "Repeat"),
                ) == true
                if (ok) PipePipeOutput.PlayModeChanged
                else PipePipeOutput.SpokenText(ctx.getString(R.string.skill_pipepipe_action_failed))
            }

            is Pipepipe.ClosePlayer -> {
                val ok = mediaSessionHelper?.sendCustomActionMatching(
                    PACKAGE_NAME,
                    listOf("ACTION_CLOSE", "Close", "Chiudi"),
                ) == true || (mediaSessionHelper?.stop(PACKAGE_NAME) == true)
                if (ok) PipePipeOutput.PlayerClosed
                else PipePipeOutput.SpokenText(ctx.getString(R.string.skill_pipepipe_action_failed))
            }

            is Pipepipe.Pause -> {
                val handled = mediaSessionHelper?.pause(PACKAGE_NAME) ?: false
                if (!handled) {
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
                }
                PipePipeOutput.Paused
            }

            is Pipepipe.Resume -> {
                val handled = mediaSessionHelper?.play(PACKAGE_NAME) ?: false
                if (!handled) {
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                    audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
                }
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

            is AutomationResult.BlockedBySafetyPolicy -> PipePipeOutput.AutomationFailed(
                R.string.skill_pipepipe_play_failed,
                result.reason,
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

    /** Searches on PipePipe and appends the first video results to the existing play queue. */
    private suspend fun searchAndEnqueue(ctx: SkillContext, query: String): SkillOutput {
        ctx.android.startActivity(
            mainActivityIntent().apply {
                putExtra("key_open_search", true)
                putExtra("key_search_string", query)
            }
        )
        val service = awaitAccessibilityService(ctx)
            ?: return PipePipeOutput.AccessibilityServiceDisabled

        speakAcknowledgement(ctx, ctx.getString(R.string.skill_pipepipe_searching, query))

        return when (val result = service.enqueueSearchResults(ENQUEUE_RESULT_COUNT)) {
            is AutomationResult.QueueStarted -> PipePipeOutput.EnqueuedResults(result.count)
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
        private const val ENQUEUE_RESULT_COUNT = 3
        private const val DEFAULT_SEEK_SECONDS = 30
        private const val DEFAULT_SEEK_FORWARD_SECONDS = 45
    }
}
