package org.stypox.dicio.ui.driving

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.stypox.dicio.di.SpeechOutputDeviceWrapper
import org.stypox.dicio.di.SttInputDeviceWrapper
import org.stypox.dicio.eval.SkillEvaluator
import org.stypox.dicio.io.input.InputEvent
import org.stypox.dicio.skills.media.MediaSessionHelper
import org.stypox.dicio.skills.media.NowPlayingInfo
import org.stypox.dicio.skills.pipepipe.PipePipeSkill
import javax.inject.Inject

@HiltViewModel
class DrivingHudViewModel @Inject constructor(
    application: Application,
    val sttInputDevice: SttInputDeviceWrapper,
    val speechOutputDevice: SpeechOutputDeviceWrapper,
    val skillEvaluator: SkillEvaluator,
    private val mediaSessionHelper: MediaSessionHelper,
) : AndroidViewModel(application) {

    private val _nowPlaying = MutableStateFlow<NowPlayingInfo?>(null)
    val nowPlaying: StateFlow<NowPlayingInfo?> = _nowPlaying

    init {
        viewModelScope.launch {
            while (isActive) {
                _nowPlaying.value = mediaSessionHelper.getNowPlaying(PipePipeSkill.PACKAGE_NAME)
                delay(1_000L)
            }
        }
    }

    fun onMicClick() {
        sttInputDevice.onClick(skillEvaluator::processInputEvent)
    }

    fun runVoiceCommand(command: String) {
        skillEvaluator.processInputEvent(InputEvent.Final(listOf(command to 1.0f)))
    }

    fun mediaPrev() {
        mediaSessionHelper.skipToPrevious(PipePipeSkill.PACKAGE_NAME)
        refreshNowPlaying()
    }

    fun mediaSeekBack() {
        mediaSessionHelper.seekRelative(-30_000L, PipePipeSkill.PACKAGE_NAME)
        refreshNowPlaying()
    }

    fun mediaTogglePlayPause() {
        mediaSessionHelper.togglePlayPause(PipePipeSkill.PACKAGE_NAME)
        refreshNowPlaying()
    }

    fun mediaSeekForward() {
        mediaSessionHelper.seekRelative(30_000L, PipePipeSkill.PACKAGE_NAME)
        refreshNowPlaying()
    }

    fun mediaNext() {
        mediaSessionHelper.skipToNext(PipePipeSkill.PACKAGE_NAME)
        refreshNowPlaying()
    }

    private fun refreshNowPlaying() {
        _nowPlaying.value = mediaSessionHelper.getNowPlaying(PipePipeSkill.PACKAGE_NAME)
    }
}
