package org.stypox.dicio.skills.media

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import org.stypox.dicio.skills.notify.NotifyHandler
import javax.inject.Inject
import javax.inject.Singleton

data class NowPlayingInfo(
    val packageName: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val positionMs: Long,
    val isPlaying: Boolean,
    val playbackSpeed: Float,
    val queueSize: Int,
)

sealed interface SeekOutcome {
    data class Sought(val newPositionMs: Long, val durationMs: Long) : SeekOutcome
    data object DispatchedMediaKeyFallback : SeekOutcome
    data object NoActiveSession : SeekOutcome
}

/**
 * Unified MediaSession controller with graceful fallback to [AudioManager.dispatchMediaKeyEvent]
 * when Notification Listener permission is not granted (e.g. fresh GrapheneOS install).
 */
@Singleton
class MediaSessionHelper @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val audioManager: AudioManager? =
        ContextCompat.getSystemService(context, AudioManager::class.java)
    private val sessionManager: MediaSessionManager? =
        ContextCompat.getSystemService(context, MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(context, NotifyHandler::class.java)

    fun findController(preferredPackage: String? = null): MediaController? {
        val manager = sessionManager ?: return null
        val controllers = try {
            manager.getActiveSessions(listenerComponent)
        } catch (_: SecurityException) {
            // NotificationListener permission not granted yet
            return null
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to query active MediaSessions", t)
            return null
        }
        if (controllers.isEmpty()) return null

        if (!preferredPackage.isNullOrBlank()) {
            controllers.firstOrNull { it.packageName.equals(preferredPackage, ignoreCase = true) }
                ?.let { return it }
        }
        controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?.let { return it }
        return controllers.firstOrNull()
    }

    fun getNowPlaying(preferredPackage: String? = null): NowPlayingInfo? {
        val controller = findController(preferredPackage) ?: return null
        val meta = controller.metadata
        val pb = controller.playbackState
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))?.trim().orEmpty()
        val duration = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        val livePos = computeLivePositionMs(pb, duration)
        val speed = pb?.playbackSpeed?.takeIf { it > 0f } ?: 1.0f
        val isPlaying = pb?.state == PlaybackState.STATE_PLAYING || pb?.state == PlaybackState.STATE_BUFFERING
        val queueSize = try {
            controller.queue?.size ?: -1
        } catch (_: Throwable) {
            -1
        }
        return NowPlayingInfo(
            packageName = controller.packageName,
            title = title,
            artist = artist,
            durationMs = duration,
            positionMs = livePos,
            isPlaying = isPlaying,
            playbackSpeed = speed,
            queueSize = queueSize,
        )
    }

    fun play(preferredPackage: String? = null): Boolean {
        val c = findController(preferredPackage)
        if (c != null) {
            c.transportControls.play()
            return true
        }
        return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
    }

    fun pause(preferredPackage: String? = null): Boolean {
        val c = findController(preferredPackage)
        if (c != null) {
            c.transportControls.pause()
            return true
        }
        return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
    }

    fun togglePlayPause(preferredPackage: String? = null): Boolean {
        val c = findController(preferredPackage)
        if (c != null) {
            val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
            if (playing) c.transportControls.pause() else c.transportControls.play()
            return true
        }
        return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    }

    fun skipToNext(preferredPackage: String? = null): Boolean {
        val c = findController(preferredPackage)
        if (c != null) {
            c.transportControls.skipToNext()
            return true
        }
        return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun skipToPrevious(preferredPackage: String? = null): Boolean {
        val c = findController(preferredPackage)
        if (c != null) {
            c.transportControls.skipToPrevious()
            return true
        }
        return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun stop(preferredPackage: String? = null): Boolean {
        val c = findController(preferredPackage)
        if (c != null) {
            c.transportControls.stop()
            return true
        }
        return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_STOP)
    }

    fun seekToStart(preferredPackage: String? = null): Boolean {
        val c = findController(preferredPackage)
        if (c != null) {
            c.transportControls.seekTo(0L)
            return true
        }
        return false
    }

    fun seekRelative(deltaMs: Long, preferredPackage: String? = null): SeekOutcome {
        val c = findController(preferredPackage)
        if (c != null) {
            val pb = c.playbackState
            val duration = (c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
            val current = computeLivePositionMs(pb, duration)
            val rawTarget = (current + deltaMs).coerceAtLeast(0L)
            val target = if (duration > 0L) rawTarget.coerceAtMost(duration) else rawTarget
            c.transportControls.seekTo(target)
            return SeekOutcome.Sought(target, duration)
        }
        val key = if (deltaMs >= 0) KeyEvent.KEYCODE_MEDIA_FAST_FORWARD else KeyEvent.KEYCODE_MEDIA_REWIND
        return if (dispatchMediaKey(key)) {
            SeekOutcome.DispatchedMediaKeyFallback
        } else {
            SeekOutcome.NoActiveSession
        }
    }

    fun setPlaybackSpeed(speed: Float, preferredPackage: String? = null): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val c = findController(preferredPackage) ?: return false
        val clamped = speed.coerceIn(0.5f, 3.0f)
        return try {
            c.transportControls.setPlaybackSpeed(clamped)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "setPlaybackSpeed($clamped) failed on ${c.packageName}", t)
            false
        }
    }

    fun sendCustomActionMatching(
        preferredPackage: String? = null,
        candidates: List<String>,
    ): Boolean {
        val c = findController(preferredPackage) ?: return false
        val actions = c.playbackState?.customActions ?: return false
        val matched = actions.firstOrNull { ca ->
            val name = ca.action.orEmpty()
            val label = ca.name?.toString().orEmpty()
            candidates.any { cand ->
                name.endsWith(cand, ignoreCase = true) ||
                    name.contains(cand, ignoreCase = true) ||
                    label.contains(cand, ignoreCase = true)
            }
        } ?: return false
        c.transportControls.sendCustomAction(matched, null)
        return true
    }

    private fun dispatchMediaKey(keyCode: Int): Boolean {
        val am = audioManager ?: return false
        return try {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            true
        } catch (t: Throwable) {
            Log.w(TAG, "dispatchMediaKey($keyCode) failed", t)
            false
        }
    }

    companion object {
        private const val TAG = "MediaSessionHelper"

        internal fun computeLivePositionMs(pb: PlaybackState?, durationMs: Long): Long {
            pb ?: return 0L
            val base = pb.position.coerceAtLeast(0L)
            val interpolated = if (pb.state == PlaybackState.STATE_PLAYING && pb.lastPositionUpdateTime > 0L) {
                val elapsed = (SystemClock.elapsedRealtime() - pb.lastPositionUpdateTime).coerceAtLeast(0L)
                val speed = if (pb.playbackSpeed > 0f) pb.playbackSpeed else 1.0f
                base + (elapsed * speed).toLong()
            } else {
                base
            }
            return if (durationMs > 0L) interpolated.coerceAtMost(durationMs) else interpolated
        }
    }
}
