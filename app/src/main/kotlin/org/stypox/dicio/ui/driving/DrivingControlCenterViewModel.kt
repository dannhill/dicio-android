package org.stypox.dicio.ui.driving

import android.app.Application
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.stypox.dicio.accessibility.DicioAccessibilityService
import org.stypox.dicio.ai.ConnectionTestResult
import org.stypox.dicio.ai.DEFAULT_LOCAL_LLM_URL
import org.stypox.dicio.ai.LocalLlmClient
import org.stypox.dicio.di.SpeechOutputDeviceWrapper
import org.stypox.dicio.io.adaptive.AdaptiveVoiceMemory
import org.stypox.dicio.io.speech.TtsModelState
import org.stypox.dicio.settings.datastore.UserSettings
import org.stypox.dicio.skills.driving.DrivingNote
import org.stypox.dicio.skills.driving.DrivingNotesRepository
import org.stypox.dicio.skills.navigation.SavedPlacesRepository
import org.stypox.dicio.util.toStateFlowDistinctBlockingFirst
import javax.inject.Inject

data class PermissionStatus(
    val accessibilityConnected: Boolean,
    val accessibilityEnabledInSettings: Boolean,
    val notificationListenerEnabled: Boolean,
    val batteryUnrestricted: Boolean,
)

@HiltViewModel
class DrivingControlCenterViewModel @Inject constructor(
    application: Application,
    private val dataStore: DataStore<UserSettings>,
    private val speechOutputDevice: SpeechOutputDeviceWrapper,
    private val localLlmClient: LocalLlmClient,
    private val savedPlacesRepository: SavedPlacesRepository,
    private val adaptiveVoiceMemory: AdaptiveVoiceMemory,
    private val drivingNotesRepository: DrivingNotesRepository,
) : AndroidViewModel(application) {

    val settingsState = dataStore.data.toStateFlowDistinctBlockingFirst(viewModelScope)
    val ttsModelState: StateFlow<TtsModelState> = speechOutputDevice.ttsModelState

    private val _llmTestStatus = MutableStateFlow<String?>(null)
    val llmTestStatus: StateFlow<String?> = _llmTestStatus

    private val _savedPlaces = MutableStateFlow(savedPlacesRepository.getAllPlaces())
    val savedPlaces: StateFlow<Map<String, String>> = _savedPlaces

    private val _aliases = MutableStateFlow(adaptiveVoiceMemory.listAliases())
    val aliases: StateFlow<Map<String, String>> = _aliases

    private val _hotwordsPreview = MutableStateFlow(adaptiveVoiceMemory.buildDynamicHotwords(maxHotwords = 40))
    val hotwordsPreview: StateFlow<String> = _hotwordsPreview

    private val _notes = MutableStateFlow(drivingNotesRepository.getNotes())
    val notes: StateFlow<List<DrivingNote>> = _notes

    private val _uiDump = MutableStateFlow<String?>(null)
    val uiDump: StateFlow<String?> = _uiDump

    private val _permStatus = MutableStateFlow(checkPermissions())
    val permStatus: StateFlow<PermissionStatus> = _permStatus

    fun refreshStatus() {
        _permStatus.value = checkPermissions()
        _savedPlaces.value = savedPlacesRepository.getAllPlaces()
        _aliases.value = adaptiveVoiceMemory.listAliases()
        _hotwordsPreview.value = adaptiveVoiceMemory.buildDynamicHotwords(maxHotwords = 40)
        _notes.value = drivingNotesRepository.getNotes()
    }

    private fun checkPermissions(): PermissionStatus {
        val ctx = getApplication<Application>()
        val accEnabled = Settings.Secure.getString(
            ctx.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )?.contains(DicioAccessibilityService::class.java.name) == true
        val notifEnabled = Settings.Secure.getString(
            ctx.contentResolver,
            "enabled_notification_listeners",
        )?.contains(ctx.packageName) == true
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryFree = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        return PermissionStatus(
            accessibilityConnected = DicioAccessibilityService.isEnabled,
            accessibilityEnabledInSettings = accEnabled,
            notificationListenerEnabled = notifEnabled,
            batteryUnrestricted = batteryFree,
        )
    }

    private fun updateSettings(transform: (UserSettings.Builder) -> Unit) {
        viewModelScope.launch {
            dataStore.updateData { it.toBuilder().apply(transform).build() }
        }
    }

    fun downloadTtsModel() = speechOutputDevice.downloadActiveTtsModel()

    fun testTtsVoice() {
        speechOutputDevice.speak("Ciao, Dicio è pronto per la guida su Pixel 9 Pro XL.")
    }

    fun setTtsPhraseCacheEnabled(enabled: Boolean) =
        updateSettings { it.setDisableTtsPhraseCache(!enabled) }

    fun setAdaptiveMemoryEnabled(enabled: Boolean) =
        updateSettings { it.setDisableAdaptiveVoiceMemory(!enabled) }

    fun setLocalLlmEnabled(enabled: Boolean) =
        updateSettings { it.setLocalLlmEnabled(enabled) }

    fun setLocalLlmUrl(url: String) =
        updateSettings { it.setLocalLlmUrl(url.trim()) }

    fun setLocalLlmBackend(backend: String) =
        updateSettings { it.setLocalLlmBackend(backend) }

    fun setLocalLlmModel(model: String) =
        updateSettings { it.setLocalLlmModel(model.trim()) }

    fun setLocalLlmMaxSteps(steps: Int) =
        updateSettings { it.setLocalLlmMaxSteps(steps.coerceIn(1, 10)) }

    fun testLocalLlm() {
        val s = settingsState.value
        val url = s.localLlmUrl.ifBlank { DEFAULT_LOCAL_LLM_URL }
        val backend = s.localLlmBackend.ifBlank { "auto" }
        _llmTestStatus.value = "Connessione a $url…"
        viewModelScope.launch {
            _llmTestStatus.value = when (val res = localLlmClient.testConnection(url, backend, s.localLlmModel)) {
                is ConnectionTestResult.Connected ->
                    "Connesso (${res.detectedBackend}) in ${res.latencyMs} ms"
                is ConnectionTestResult.Failed ->
                    "Errore: ${res.message}"
            }
        }
    }

    fun captureUiTree() {
        _uiDump.value = DicioAccessibilityService.instance?.dumpAnyActiveTree()
            ?: "Servizio di accessibilità non attivo"
    }

    fun addPlace(alias: String, address: String) {
        if (savedPlacesRepository.savePlace(alias, address)) {
            adaptiveVoiceMemory.recordPlaceAlias(alias)
            refreshStatus()
        }
    }

    fun removePlace(alias: String) {
        savedPlacesRepository.removePlace(alias)
        refreshStatus()
    }

    fun addAlias(from: String, to: String) {
        if (adaptiveVoiceMemory.addAlias(from, to)) {
            refreshStatus()
        }
    }

    fun removeAlias(from: String) {
        adaptiveVoiceMemory.removeAlias(from)
        refreshStatus()
    }

    fun deleteNote(id: String) {
        drivingNotesRepository.deleteNote(id)
        refreshStatus()
    }

    fun clearNotes() {
        drivingNotesRepository.clearNotes()
        refreshStatus()
    }
}
