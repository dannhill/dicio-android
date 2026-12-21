package org.stypox.dicio.di

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.dicio.skill.context.SpeechOutputDevice
import org.stypox.dicio.io.audio.AudioFocusHelper
import org.stypox.dicio.io.speech.AndroidTtsSpeechDevice
import org.stypox.dicio.io.speech.NothingSpeechDevice
import org.stypox.dicio.io.speech.SherpaTtsSpeechDevice
import org.stypox.dicio.io.speech.SherpaTtsVoiceSpec
import org.stypox.dicio.io.speech.SnackbarSpeechDevice
import org.stypox.dicio.io.speech.ToastSpeechDevice
import org.stypox.dicio.io.speech.TtsModelState
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_ANDROID_TTS
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_NOTHING
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_SHERPA_PIPER_MIRO
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_SHERPA_PIPER_PAOLA
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_SNACKBAR
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_TOAST
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_UNSET
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.UNRECOGNIZED
import org.stypox.dicio.settings.datastore.UserSettings
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpeechOutputDeviceWrapper @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dataStore: DataStore<UserSettings>,
    private val localeManager: LocaleManager,
    private val okHttpClient: OkHttpClient,
    private val audioFocusHelper: AudioFocusHelper,
    // this is always instantiated, but will do nothing if
    // it is not the speech device chosen by the user
    private val snackbarSpeechDevice: SnackbarSpeechDevice,
) : SpeechOutputDevice {

    // instantiate SpeechOutputDevices on the main thread
    private val scope = CoroutineScope(Dispatchers.Main)
    private var wrappedSpeechDevice: SpeechOutputDevice = NothingSpeechDevice()
    private var ttsStateJob: Job? = null

    private val _ttsModelState = MutableStateFlow<TtsModelState>(TtsModelState.Ready)
    val ttsModelState: StateFlow<TtsModelState> = _ttsModelState

    init {
        scope.launch {
            dataStore.data
                .combine(localeManager.locale) { userSettings, locale ->
                    Pair(userSettings.speechOutputDevice, locale)
                }
                .distinctUntilChanged()
                .collect { (setting, locale) ->
                    val prevDevice = wrappedSpeechDevice
                    val newDevice: SpeechOutputDevice = when (setting) {
                        null,
                        UNRECOGNIZED,
                        SPEECH_OUTPUT_DEVICE_UNSET,
                        SPEECH_OUTPUT_DEVICE_ANDROID_TTS ->
                            AndroidTtsSpeechDevice(context, locale, audioFocusHelper)
                        SPEECH_OUTPUT_DEVICE_SHERPA_PIPER_PAOLA -> SherpaTtsSpeechDevice(
                            context = context,
                            okHttpClient = okHttpClient,
                            dataStore = dataStore,
                            audioFocusHelper = audioFocusHelper,
                            voiceSpec = SherpaTtsVoiceSpec.PAOLA_INT8,
                            locale = locale,
                        )
                        SPEECH_OUTPUT_DEVICE_SHERPA_PIPER_MIRO -> SherpaTtsSpeechDevice(
                            context = context,
                            okHttpClient = okHttpClient,
                            dataStore = dataStore,
                            audioFocusHelper = audioFocusHelper,
                            voiceSpec = SherpaTtsVoiceSpec.MIRO_INT8,
                            locale = locale,
                        )
                        SPEECH_OUTPUT_DEVICE_NOTHING -> NothingSpeechDevice()
                        SPEECH_OUTPUT_DEVICE_TOAST -> ToastSpeechDevice(context)
                        SPEECH_OUTPUT_DEVICE_SNACKBAR -> snackbarSpeechDevice
                    }
                    wrappedSpeechDevice = newDevice
                    ttsStateJob?.cancel()
                    if (newDevice is SherpaTtsSpeechDevice) {
                        ttsStateJob = scope.launch {
                            newDevice.modelState.collect { _ttsModelState.value = it }
                        }
                    } else {
                        _ttsModelState.value = TtsModelState.Ready
                    }
                    prevDevice.cleanup()
                }
        }
    }

    fun downloadActiveTtsModel() {
        (wrappedSpeechDevice as? SherpaTtsSpeechDevice)?.downloadModel()
    }


    override fun speak(speechOutput: String) {
        wrappedSpeechDevice.speak(speechOutput)
    }

    override fun stopSpeaking() {
        wrappedSpeechDevice.stopSpeaking()
    }

    override val isSpeaking: Boolean
        get() = wrappedSpeechDevice.isSpeaking

    override fun runWhenFinishedSpeaking(runnable: Runnable) {
        wrappedSpeechDevice.runWhenFinishedSpeaking(runnable)
    }

    override fun cleanup() {
        // never called, nothing to do
        Log.w(TAG, "Unexpected call to SpeechOutputDeviceWrapper.cleanup()")
    }

    companion object {
        val TAG: String = SpeechOutputDeviceWrapper::class.simpleName!!
    }
}
