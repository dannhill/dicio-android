package org.stypox.dicio.io.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates Android audio focus so TTS confirmations duck active playback (e.g. PipePipe)
 * instead of killing it, and STT captures get clean exclusive focus while listening.
 */
@Singleton
class AudioFocusHelper @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val audioManager: AudioManager? =
        ContextCompat.getSystemService(context, AudioManager::class.java)

    private val lock = Any()
    private var currentRequest: AudioFocusRequest? = null
    private var hasLegacyFocus: Boolean = false

    private val noopListener = AudioManager.OnAudioFocusChangeListener { /* handled by caller */ }

    fun requestTtsDuckFocus(): Boolean = requestFocus(
        focusGain = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
        contentType = AudioAttributes.CONTENT_TYPE_SPEECH,
    )

    fun requestSttExclusiveFocus(): Boolean = requestFocus(
        focusGain = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE,
        contentType = AudioAttributes.CONTENT_TYPE_SPEECH,
    )

    private fun requestFocus(focusGain: Int, contentType: Int): Boolean {
        val manager = audioManager ?: return false
        return synchronized(lock) {
            abandonFocusLocked(manager)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(contentType)
                        .build()
                    val request = AudioFocusRequest.Builder(focusGain)
                        .setAudioAttributes(attrs)
                        .setOnAudioFocusChangeListener(noopListener)
                        .setWillPauseWhenDucked(false)
                        .build()
                    val result = manager.requestAudioFocus(request)
                    if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                        currentRequest = request
                        true
                    } else {
                        Log.d(TAG, "Audio focus request denied (result=$result, gain=$focusGain)")
                        false
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val result = manager.requestAudioFocus(
                        noopListener,
                        AudioManager.STREAM_MUSIC,
                        focusGain,
                    )
                    hasLegacyFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                    hasLegacyFocus
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to request audio focus", t)
                false
            }
        }
    }

    fun abandonFocus() {
        val manager = audioManager ?: return
        synchronized(lock) {
            abandonFocusLocked(manager)
        }
    }

    private fun abandonFocusLocked(manager: AudioManager) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                currentRequest?.let {
                    manager.abandonAudioFocusRequest(it)
                    currentRequest = null
                }
            } else if (hasLegacyFocus) {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(noopListener)
                hasLegacyFocus = false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to abandon audio focus", t)
        }
    }

    companion object {
        private const val TAG = "AudioFocusHelper"
    }
}
