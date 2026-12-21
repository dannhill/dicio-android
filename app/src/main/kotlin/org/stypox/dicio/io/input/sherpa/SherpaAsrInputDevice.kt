package org.stypox.dicio.io.input.sherpa

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.datastore.core.DataStore
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.stypox.dicio.io.adaptive.AdaptiveVoiceMemory
import org.stypox.dicio.io.audio.AudioFocusHelper
import org.stypox.dicio.io.input.InputEvent
import org.stypox.dicio.io.input.SttInputDevice
import org.stypox.dicio.io.input.SttState
import org.stypox.dicio.settings.datastore.UserSettings
import org.stypox.dicio.ui.util.Progress
import org.stypox.dicio.util.FileToDownload
import org.stypox.dicio.util.downloadBinaryFilesWithPartial
import org.stypox.dicio.util.extractTarBz2
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Offline Italian/multilingual ASR powered by Sherpa-ONNX (NVIDIA Parakeet TDT 0.6B v3 INT8 or
 * compact NeMo FastConformer INT8) with Silero VAD v5, RMS fallback + 320 ms pre-roll ring buffer
 * (inspired by `minburg/outspoke`), and per-utterance dynamic hotword biasing fed from
 * [AdaptiveVoiceMemory].
 */
class SherpaAsrInputDevice(
    private val appContext: Context,
    private val okHttpClient: OkHttpClient,
    private val dataStore: DataStore<UserSettings>,
    private val silencesBeforeStop: StateFlow<Int>,
    private val adaptiveVoiceMemory: AdaptiveVoiceMemory,
    private val audioFocusHelper: AudioFocusHelper,
    private val modelSpec: SherpaAsrModelSpec,
) : SttInputDevice {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _uiState: MutableStateFlow<SttState>
    override val uiState: StateFlow<SttState>

    private val baseDir = File(appContext.filesDir, "sherpa-asr")
    private val modelDir = File(baseDir, modelSpec.id)
    private val archiveFile = File(baseDir, "${modelSpec.id}.tar.bz2")
    private val archiveUrlCheckFile = File(baseDir, "${modelSpec.id}.url.txt")
    private val vadFile = File(baseDir, "silero_vad_v5.onnx")
    private val vadUrlCheckFile = File(baseDir, "silero_vad_v5.url.txt")

    private var operationsJob: Job? = null
    private var listenJob: Job? = null
    private val stopRequested = AtomicBoolean(false)

    @Volatile
    private var recognizer: OfflineRecognizer? = null
    @Volatile
    private var vad: Vad? = null
    @Volatile
    private var hotwordsSupported: Boolean = false

    init {
        val initial = computeInitialState()
        _uiState = MutableStateFlow(initial)
        uiState = _uiState
    }

    private fun computeInitialState(): SttState {
        return when {
            archiveFile.exists() -> SttState.Downloaded
            resolveAsrModelFiles(modelDir) != null && vadFile.exists() -> SttState.NotLoaded
            else -> SttState.NotDownloaded
        }
    }

    override fun tryLoad(thenStartListeningEventListener: ((InputEvent) -> Unit)?): Boolean {
        return when (_uiState.value) {
            SttState.NotLoaded, is SttState.ErrorLoading -> {
                loadModel(thenStartListeningEventListener)
                true
            }
            SttState.Loaded -> {
                if (thenStartListeningEventListener != null) {
                    startListening(thenStartListeningEventListener)
                    true
                } else {
                    false
                }
            }
            is SttState.Loading -> {
                if (thenStartListeningEventListener != null) {
                    pendingStartListener = thenStartListeningEventListener
                }
                true
            }
            else -> false
        }
    }

    @Volatile
    private var pendingStartListener: ((InputEvent) -> Unit)? = null

    override fun onClick(eventListener: (InputEvent) -> Unit) {
        when (_uiState.value) {
            SttState.NotDownloaded, is SttState.ErrorDownloading -> downloadAndExtract()
            SttState.Downloaded, is SttState.ErrorUnzipping -> extractArchive()
            SttState.NotLoaded, is SttState.ErrorLoading -> loadModel(eventListener)
            is SttState.Loading -> {
                pendingStartListener = if (pendingStartListener == null) eventListener else null
            }
            SttState.Loaded -> startListening(eventListener)
            SttState.Listening -> stopListening()
            else -> {}
        }
    }

    override fun stopListening() {
        stopRequested.set(true)
    }

    private fun downloadAndExtract() {
        _uiState.value = SttState.Downloading(Progress.UNKNOWN)
        operationsJob?.cancel()
        operationsJob = scope.launch(Dispatchers.IO) {
            try {
                baseDir.mkdirs()
                val files = listOf(
                    FileToDownload(SILERO_VAD_V5_URL, vadFile, vadUrlCheckFile),
                    FileToDownload(modelSpec.archiveUrl, archiveFile, archiveUrlCheckFile),
                )
                downloadBinaryFilesWithPartial(
                    urlsFiles = files,
                    httpClient = okHttpClient,
                    cacheDir = appContext.cacheDir,
                ) { progress ->
                    _uiState.value = SttState.Downloading(progress)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Failed downloading Sherpa ASR model ${modelSpec.id}", t)
                _uiState.value = SttState.ErrorDownloading(t)
                return@launch
            }
            extractImpl()
        }
    }

    private fun extractArchive() {
        _uiState.value = SttState.Unzipping(Progress.UNKNOWN)
        operationsJob?.cancel()
        operationsJob = scope.launch(Dispatchers.IO) {
            extractImpl()
        }
    }

    private suspend fun extractImpl() {
        _uiState.value = SttState.Unzipping(Progress.UNKNOWN)
        try {
            if (modelDir.exists()) {
                modelDir.deleteRecursively()
            }
            extractTarBz2(archiveFile, modelDir) { progress ->
                _uiState.value = SttState.Unzipping(progress)
            }
            if (resolveAsrModelFiles(modelDir) == null) {
                throw IOException("Extracted Sherpa ASR model is missing required ONNX/tokens files")
            }
            if (!archiveFile.delete()) {
                Log.w(TAG, "Could not delete archive file $archiveFile")
            }
            _uiState.value = SttState.NotLoaded
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Failed extracting Sherpa ASR model ${modelSpec.id}", t)
            _uiState.value = SttState.ErrorUnzipping(t)
        }
    }

    private fun loadModel(thenStartListeningEventListener: ((InputEvent) -> Unit)?) {
        pendingStartListener = thenStartListeningEventListener
        _uiState.value = SttState.Loading(thenStartListeningEventListener != null)
        operationsJob?.cancel()
        operationsJob = scope.launch(Dispatchers.IO) {
            try {
                val files = resolveAsrModelFiles(modelDir)
                    ?: throw IOException("Model files not found in $modelDir")
                val threads = min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))

                releaseNative()

                val rec = buildRecognizer(files, threads)
                val loadedVad = tryLoadVad(threads = 1)

                recognizer = rec
                vad = loadedVad
                _uiState.value = SttState.Loaded

                val listener = pendingStartListener
                pendingStartListener = null
                if (listener != null) {
                    startListening(listener)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                pendingStartListener = null
                Log.e(TAG, "Failed loading Sherpa ASR model ${modelSpec.id}", t)
                _uiState.value = SttState.ErrorLoading(t)
            }
        }
    }

    private fun buildRecognizer(files: ResolvedAsrFiles, threads: Int): OfflineRecognizer {
        val baseModelConfig = OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = files.encoder.absolutePath,
                decoder = files.decoder.absolutePath,
                joiner = files.joiner.absolutePath,
            ),
            tokens = files.tokens.absolutePath,
            numThreads = threads,
            debug = false,
            provider = "cpu",
            modelType = modelSpec.modelType,
        )

        val bpeVocab = files.bpeVocab
        if (bpeVocab != null && bpeVocab.exists()) {
            try {
                val beamConfig = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                    modelConfig = baseModelConfig.copy(
                        modelingUnit = "bpe",
                        bpeVocab = bpeVocab.absolutePath,
                    ),
                    decodingMethod = "modified_beam_search",
                    maxActivePaths = 4,
                    hotwordsScore = 1.5f,
                )
                val rec = OfflineRecognizer(assetManager = null, config = beamConfig)
                hotwordsSupported = true
                Log.i(TAG, "Loaded ${modelSpec.id} with modified_beam_search + BPE hotwords")
                return rec
            } catch (t: Throwable) {
                Log.w(TAG, "modified_beam_search failed for ${modelSpec.id}, falling back to greedy_search", t)
            }
        }

        hotwordsSupported = false
        val greedyConfig = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = baseModelConfig,
            decodingMethod = "greedy_search",
        )
        return OfflineRecognizer(assetManager = null, config = greedyConfig)
    }

    private fun tryLoadVad(threads: Int): Vad? {
        if (!vadFile.exists()) return null
        return try {
            val minSilenceSec = (silencesBeforeStop.value * 0.45f).coerceIn(0.65f, 1.8f)
            Vad(
                assetManager = null,
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = vadFile.absolutePath,
                        threshold = 0.45f,
                        minSilenceDuration = minSilenceSec,
                        minSpeechDuration = 0.20f,
                        windowSize = VAD_WINDOW_SAMPLES,
                        maxSpeechDuration = MAX_SPEECH_SECONDS,
                    ),
                    sampleRate = SAMPLE_RATE,
                    numThreads = threads,
                    provider = "cpu",
                    debug = false,
                ),
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Silero VAD failed to initialize; will use RMS energy VAD fallback", t)
            null
        }
    }

    private fun startListening(eventListener: (InputEvent) -> Unit) {
        val activeRecognizer = recognizer ?: run {
            loadModel(eventListener)
            return
        }
        stopRequested.set(false)
        listenJob?.cancel()
        _uiState.value = SttState.Listening

        listenJob = scope.launch(Dispatchers.IO) {
            val captured = captureSpeechSegment()
            if (captured == null || captured.isEmpty()) {
                _uiState.value = SttState.Loaded
                eventListener(InputEvent.None)
                return@launch
            }

            _uiState.value = SttState.WaitingForResult
            try {
                val transcript = decodeSamples(activeRecognizer, captured)
                _uiState.value = SttState.Loaded
                if (transcript.isBlank()) {
                    eventListener(InputEvent.None)
                } else {
                    eventListener(InputEvent.Final(listOf(transcript to 1.0f)))
                }
            } catch (e: CancellationException) {
                _uiState.value = SttState.Loaded
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Error decoding Sherpa ASR utterance", t)
                _uiState.value = SttState.Loaded
                eventListener(InputEvent.Error(t))
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun captureSpeechSegment(): FloatArray? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(VAD_WINDOW_SAMPLES * 4)

        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create AudioRecord", t)
            return null
        }
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            return null
        }

        val activeVad = vad
        activeVad?.reset()
        audioFocusHelper.requestSttExclusiveFocus()

        val pcmBuffer = ShortArray(VAD_WINDOW_SAMPLES)
        val preRoll = ArrayDeque<FloatArray>(PRE_ROLL_FRAMES + 1)
        val fallbackSpeech = ArrayList<FloatArray>()
        var speechDetected = false
        var silenceFramesAfterSpeech = 0

        val startMs = System.currentTimeMillis()
        val noSpeechTimeoutMs = (silencesBeforeStop.value * 2_500L).coerceIn(4_500L, 15_000L)
        val maxUtteranceMs = (MAX_SPEECH_SECONDS * 1000f).toLong()
        val maxTrailingSilenceFrames = ((silencesBeforeStop.value * 0.45f).coerceIn(0.75f, 1.8f) *
            SAMPLE_RATE / VAD_WINDOW_SAMPLES).toInt()

        try {
            audioRecord.startRecording()
            while (!stopRequested.get()) {
                val read = audioRecord.read(pcmBuffer, 0, pcmBuffer.size)
                if (read <= 0) {
                    continue
                }
                val chunk = FloatArray(read) { i -> pcmBuffer[i] / 32768.0f }

                if (activeVad != null && read == VAD_WINDOW_SAMPLES) {
                    val wasSpeaking = speechDetected
                    activeVad.acceptWaveform(chunk)
                    if (!wasSpeaking) {
                        preRoll.addLast(chunk.copyOf())
                        while (preRoll.size > PRE_ROLL_FRAMES) {
                            preRoll.removeFirst()
                        }
                    }
                    if (activeVad.isSpeechDetected()) {
                        speechDetected = true
                    }
                    if (!activeVad.empty()) {
                        val segment = activeVad.front()
                        activeVad.pop()
                        return prependPreRoll(preRoll, segment.samples)
                    }
                } else {
                    // Energy-based RMS VAD fallback (keeps working even if Silero VAD failed to load)
                    val rms = computeRms(chunk)
                    if (!speechDetected) {
                        preRoll.addLast(chunk.copyOf())
                        while (preRoll.size > PRE_ROLL_FRAMES) {
                            preRoll.removeFirst()
                        }
                        if (rms >= RMS_SPEECH_THRESHOLD) {
                            speechDetected = true
                            fallbackSpeech.addAll(preRoll)
                            fallbackSpeech.add(chunk)
                            silenceFramesAfterSpeech = 0
                        }
                    } else {
                        fallbackSpeech.add(chunk)
                        if (rms < RMS_SPEECH_THRESHOLD * 0.65f) {
                            silenceFramesAfterSpeech += 1
                            if (silenceFramesAfterSpeech >= maxTrailingSilenceFrames) {
                                return flatten(fallbackSpeech)
                            }
                        } else {
                            silenceFramesAfterSpeech = 0
                        }
                    }
                }

                val elapsed = System.currentTimeMillis() - startMs
                if (!speechDetected && elapsed > noSpeechTimeoutMs) {
                    return null
                }
                if (speechDetected && elapsed > maxUtteranceMs) {
                    break
                }
            }

            if (activeVad != null) {
                activeVad.flush()
                if (!activeVad.empty()) {
                    val segment = activeVad.front()
                    activeVad.pop()
                    return prependPreRoll(preRoll, segment.samples)
                }
            }
            return if (fallbackSpeech.isNotEmpty()) flatten(fallbackSpeech) else null
        } finally {
            try {
                audioRecord.stop()
            } catch (_: Throwable) {
            }
            audioRecord.release()
            audioFocusHelper.abandonFocus()
        }
    }

    private suspend fun decodeSamples(rec: OfflineRecognizer, samples: FloatArray): String {
        val adaptiveEnabled = try {
            !dataStore.data.first().disableAdaptiveVoiceMemory
        } catch (_: Throwable) {
            true
        }
        val hotwords = if (hotwordsSupported && adaptiveEnabled) {
            adaptiveVoiceMemory.buildDynamicHotwords()
        } else {
            ""
        }

        val stream = if (hotwords.isNotBlank()) {
            try {
                rec.createStream(hotwords)
            } catch (t: Throwable) {
                Log.w(TAG, "createStream(hotwords) failed, retrying without hotwords", t)
                rec.createStream()
            }
        } else {
            rec.createStream()
        }

        return try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            rec.decode(stream)
            val rawText = rec.getResult(stream).text
            cleanTranscript(rawText)
        } finally {
            stream.release()
        }
    }

    private fun releaseNative() {
        recognizer?.release()
        recognizer = null
        vad?.release()
        vad = null
    }

    override suspend fun destroy() {
        stopRequested.set(true)
        operationsJob?.cancel()
        listenJob?.cancel()
        releaseNative()
        scope.cancel()
    }

    companion object {
        private const val TAG = "SherpaAsrInput"
        private const val SAMPLE_RATE = 16_000
        private const val VAD_WINDOW_SAMPLES = 512 // 32 ms @ 16 kHz
        private const val PRE_ROLL_FRAMES = 10 // ~320 ms pre-roll to avoid clipping first syllable
        private const val MAX_SPEECH_SECONDS = 15.0f
        private const val RMS_SPEECH_THRESHOLD = 0.022f

        internal fun cleanTranscript(raw: String): String =
            raw.trim()
                .replace(Regex("^[\\p{Punct}\\s]+|[\\p{Punct}\\s]+$"), "")
                .replace(Regex("\\s+"), " ")
                .trim()

        private fun computeRms(samples: FloatArray): Float {
            if (samples.isEmpty()) return 0f
            var sum = 0.0
            for (s in samples) {
                sum += s * s
            }
            return sqrt(sum / samples.size).toFloat()
        }

        private fun prependPreRoll(preRoll: ArrayDeque<FloatArray>, segment: FloatArray): FloatArray {
            if (preRoll.isEmpty()) return segment
            // Avoid duplicating samples if Silero already included pre-roll audio
            if (segment.size > SAMPLE_RATE * 2) return segment
            val preSize = preRoll.sumOf { it.size }
            // Keep pre-roll concise (only ~128 ms extra) when Silero triggers
            val maxExtra = VAD_WINDOW_SAMPLES * 4
            val trimPre = (preSize - maxExtra).coerceAtLeast(0)
            val preFlat = flatten(preRoll)
            val offset = trimPre.coerceAtMost(preFlat.size)
            val out = FloatArray((preFlat.size - offset) + segment.size)
            System.arraycopy(preFlat, offset, out, 0, preFlat.size - offset)
            System.arraycopy(segment, 0, out, preFlat.size - offset, segment.size)
            return out
        }

        private fun flatten(chunks: Collection<FloatArray>): FloatArray {
            val total = chunks.sumOf { it.size }
            val out = FloatArray(total)
            var pos = 0
            for (c in chunks) {
                System.arraycopy(c, 0, out, pos, c.size)
                pos += c.size
            }
            return out
        }
    }
}
