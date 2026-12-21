package org.stypox.dicio.eval

import android.content.Context
import androidx.datastore.core.DataStore
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.dicio.skill.skill.SkillInfo
import org.stypox.dicio.ai.UniversalAppPilot
import org.stypox.dicio.di.LocaleManager
import org.stypox.dicio.di.SkillContextImpl
import org.stypox.dicio.di.SkillContextInternal
import org.stypox.dicio.di.SttInputDeviceWrapper
import org.stypox.dicio.io.adaptive.AdaptiveVoiceMemory
import org.stypox.dicio.settings.datastore.UserSettings
import org.stypox.dicio.settings.datastore.UserSettingsModule
import org.stypox.dicio.skills.calculator.CalculatorInfo
import org.stypox.dicio.skills.chatgpt.ChatGptVoiceInfo
import org.stypox.dicio.skills.current_time.CurrentTimeInfo
import org.stypox.dicio.skills.driving.DrivingInfo
import org.stypox.dicio.skills.driving.DrivingNotesRepository
import org.stypox.dicio.skills.fallback.text.TextFallbackInfo
import org.stypox.dicio.skills.fluffychat.FluffyChatInfo
import org.stypox.dicio.skills.listening.ListeningInfo
import org.stypox.dicio.skills.lyrics.LyricsInfo
import org.stypox.dicio.skills.media.MediaInfo
import org.stypox.dicio.skills.media.MediaSessionHelper
import org.stypox.dicio.skills.navigation.MapsDrivingInfo
import org.stypox.dicio.skills.navigation.NavigationInfo
import org.stypox.dicio.skills.navigation.SavedPlacesRepository
import org.stypox.dicio.skills.notify.NotifyInfo
import org.stypox.dicio.skills.open.OpenInfo
import org.stypox.dicio.skills.screen.ScreenControlInfo
import org.stypox.dicio.skills.search.SearchInfo
import org.stypox.dicio.skills.telephone.TelephoneInfo
import org.stypox.dicio.skills.timer.TimerInfo
import org.stypox.dicio.skills.translation.TranslationInfo
import org.stypox.dicio.skills.volume.VolumeInfo
import org.stypox.dicio.skills.weather.WeatherInfo
import org.stypox.dicio.skills.joke.JokeInfo
import org.stypox.dicio.skills.flashlight.FlashlightInfo
import org.stypox.dicio.skills.pipepipe.PipePipeInfo
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SkillHandler internal constructor(
    private val dataStore: DataStore<UserSettings>,
    private val localeManager: LocaleManager,
    private val skillContext: SkillContextInternal,
    mediaSessionHelper: MediaSessionHelper?,
    savedPlacesRepository: SavedPlacesRepository?,
    drivingNotesRepository: DrivingNotesRepository?,
    adaptiveVoiceMemory: AdaptiveVoiceMemory?,
    universalAppPilot: UniversalAppPilot?,
    sttInputDevice: Lazy<SttInputDeviceWrapper>?,
    @Suppress("UNUSED_PARAMETER") previewMarker: Boolean,
) {
    @Inject
    constructor(
        dataStore: DataStore<UserSettings>,
        localeManager: LocaleManager,
        skillContext: SkillContextInternal,
        mediaSessionHelper: MediaSessionHelper,
        savedPlacesRepository: SavedPlacesRepository,
        drivingNotesRepository: DrivingNotesRepository,
        adaptiveVoiceMemory: AdaptiveVoiceMemory,
        universalAppPilot: UniversalAppPilot,
        sttInputDevice: Lazy<SttInputDeviceWrapper>,
    ) : this(
        dataStore = dataStore,
        localeManager = localeManager,
        skillContext = skillContext,
        mediaSessionHelper = mediaSessionHelper,
        savedPlacesRepository = savedPlacesRepository,
        drivingNotesRepository = drivingNotesRepository,
        adaptiveVoiceMemory = adaptiveVoiceMemory,
        universalAppPilot = universalAppPilot,
        sttInputDevice = sttInputDevice,
        previewMarker = false,
    )

    // TODO improve id handling (maybe just use an int that can point to an Android resource)
    val allSkillInfoList = listOf(
        WeatherInfo,
        SearchInfo,
        LyricsInfo,
        OpenInfo,
        CalculatorInfo,
        NavigationInfo,
        MapsDrivingInfo,
        TelephoneInfo,
        TimerInfo,
        CurrentTimeInfo,
        MediaInfo,
        PipePipeInfo,
        FluffyChatInfo,
        ChatGptVoiceInfo,
        VolumeInfo,
        DrivingInfo,
        ScreenControlInfo,
        JokeInfo,
        ListeningInfo(dataStore),
        TranslationInfo,
        NotifyInfo,
        FlashlightInfo,
    )

    private val fallbackSkillInfoList = listOf(
        TextFallbackInfo,
    )

    private val scope = CoroutineScope(Dispatchers.Default)

    // will be null when it has not been initialized yet
    private val _enabledSkillsInfo: MutableStateFlow<List<SkillInfo>?> = MutableStateFlow(null)
    val enabledSkillsInfo: StateFlow<List<SkillInfo>?> = _enabledSkillsInfo

    private val _skillRanker = MutableStateFlow(
        // an initial dummy value, will be overwritten directly by the launched job
        SkillRanker(listOf(), fallbackSkillInfoList[0].build(skillContext)!!)
    )
    val skillRanker: StateFlow<SkillRanker> = _skillRanker

    init {
        PipePipeInfo.mediaSessionHelper = mediaSessionHelper
        NavigationInfo.savedPlacesRepository = savedPlacesRepository
        NavigationInfo.adaptiveVoiceMemory = adaptiveVoiceMemory
        MapsDrivingInfo.savedPlacesRepository = savedPlacesRepository
        MapsDrivingInfo.adaptiveVoiceMemory = adaptiveVoiceMemory
        DrivingInfo.notesRepository = drivingNotesRepository
        DrivingInfo.adaptiveVoiceMemory = adaptiveVoiceMemory
        ScreenControlInfo.universalAppPilot = universalAppPilot
        ChatGptVoiceInfo.onReleaseMic = { sttInputDevice?.get()?.stopListening() }

        scope.launch {
            localeManager.locale
                .combine(dataStore.data) { locale, data -> Pair(locale, data.enabledSkillsMap) }
                .distinctUntilChanged()
                .collectLatest { (_, enabledSkills) ->
                    // locale is not used here, because the skills directly use the sections locale

                    val newEnabledSkillsInfo = allSkillInfoList
                        .filter { enabledSkills.getOrDefault(it.id, true) }
                        .mapNotNull { info -> info.build(skillContext)?.let { skill -> Pair(info, skill) } }

                    _enabledSkillsInfo.value = newEnabledSkillsInfo.map { (info, _skill) -> info }
                    _skillRanker.value = SkillRanker(
                        newEnabledSkillsInfo.map { (_info, skill) -> skill },
                        fallbackSkillInfoList[0].build(skillContext)!!,
                    )
                }
        }
    }

    companion object {
        fun newForPreviews(context: Context): SkillHandler {
            return SkillHandler(
                dataStore = UserSettingsModule.newDataStoreForPreviews(),
                localeManager = LocaleManager.newForPreviews(context),
                skillContext = SkillContextImpl.newForPreviews(context),
                mediaSessionHelper = null,
                savedPlacesRepository = null,
                drivingNotesRepository = null,
                adaptiveVoiceMemory = null,
                universalAppPilot = null,
                sttInputDevice = null,
                previewMarker = true,
            )
        }
    }
}
