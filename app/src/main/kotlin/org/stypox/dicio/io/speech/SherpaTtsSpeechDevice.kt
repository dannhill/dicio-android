package org.stypox.dicio.io.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.datastore.core.DataStore
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.dicio.skill.context.SpeechOutputDevice
import org.stypox.dicio.io.audio.AudioFocusHelper
import org.stypox.dicio.settings.datastore.UserSettings
import org.stypox.dicio.ui.util.Progress
import org.stypox.dicio.util.FileToDownload
import org.stypox.dicio.util.downloadBinaryFilesWithPartial
import org.stypox.dicio.util.extractTarBz2
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class SherpaTtsVoiceSpec(
    val id: String,
    val displayName: String,
    val archiveUrl: String,
    val approxSizeMb: Int,
) {
    PAOLA_INT8(
        id = "piper-it-paola-medium-int8",
        displayName = "Piper Paola (IT, femminile, veloce)",
        archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-it_IT-paola-medium-int8.tar.bz2",
        approxSizeMb = 21,
    ),
    MIRO_INT8(
        id = "piper-it-miro-high-int8",
        displayName = "Piper Miro (IT, maschile, alta qualità)",
        archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-it_IT-miro-high-int8.tar.bz2",
        approxSizeMb = 21,
    ),
}

sealed interface TtsModelState {
    data object NotDownloaded : TtsModelState
    data class Downloading(val progress: Progress) : TtsModelState
    data class Extracting(val progress: Progress) : TtsModelState
    data object Loading : TtsModelState
    data object Ready : TtsModelState
    data class Error(val message: String) : TtsModelState
}

data class ResolvedTtsFiles(
    val modelOnnx: File,
    val tokens: File,
    val espeakDataDir: File,
)

/**
 * Pure helper locating Piper VITS files inside [modelDir] regardless of exact model filename.
 */
fun resolveTtsModelFiles(modelDir: File): ResolvedTtsFiles? {
    if (!modelDir.isDirectory) return null
    val children = modelDir.listFiles() ?: return null
    val onnxFiles = children.filter { it.isFile && it.name.endsWith(".onnx", ignoreCase = true) }
    val modelOnnx = onnxFiles.firstOrNull { it.name.contains("int8", ignoreCase = true) }
        ?: onnxFiles.firstOrNull()
        ?: return null
    val tokens = children.firstOrNull { it.isFile && it.name.equals("tokens.txt", ignoreCase = true) }
        ?: return null
    val espeakDir = children.firstOrNull { it.isDirectory && it.name.equals("espeak-ng-data", ignoreCase = true) }
        ?: return null
    return ResolvedTtsFiles(
        modelOnnx = modelOnnx,
        tokens = tokens,
        espeakDataDir = espeakDir,
    )
}

/**
 * Built-in offline neural Italian TTS powered by Sherpa-ONNX `v1.13.8` (`OfflineTts` with
 * embedded `espeak-ng-data` + Piper VITS INT8). Features:
 * - Streaming playback via `generateWithCallback` straight into `AudioTrack` (`HayaiTTS` pattern)
 *   for low time-to-first-audio.
 * - Instant PCM16 phrase cache (`cacheDir/tts_cache/`, LRU 64 entries) for short confirmations.
 * - Audio ducking via [AudioFocusHelper] (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`).
 * - Transparent fallback to [AndroidTtsSpeechDevice] before the model is downloaded.
 */
class SherpaTtsSpeechDevice(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val dataStore: DataStore<UserSettings>,
    private val audioFocusHelper: AudioFocusHelper,
    private val voiceSpec: SherpaTtsVoiceSpec,
    locale: Locale,
) : SpeechOutputDevice {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fallbackAndroidTts = AndroidTtsSpeechDevice(context, locale, audioFocusHelper)

    private val baseDir = File(context.filesDir, "sherpa-tts")
    private val modelDir = File(baseDir, voiceSpec.id)
    private val archiveFile = File(baseDir, "${voiceSpec.id}.tar.bz2")
    private val urlCheckFile = File(baseDir, "${voiceSpec.id}.url.txt")
    private val cacheDir = File(context.cacheDir, "tts_cache")

    private val _modelState = MutableStateFlow<TtsModelState>(
        if (resolveTtsModelFiles(modelDir) != null) TtsModelState.Loading else TtsModelState.NotDownloaded
    )
    val modelState: StateFlow<TtsModelState> = _modelState

    private val speechQueue = Channel<String>(Channel.UNLIMITED)
    private val cancelPlayback = AtomicBoolean(false)
    private val speakingFlag = AtomicBoolean(false)
    private val runnablesWhenFinished = ArrayList<Runnable>()
    private val finishedLock = Any()

    @Volatile
    private var ttsEngine: OfflineTts? = null
    @Volatile
    private var activeTrack: AudioTrack? = null

    init {
        if (resolveTtsModelFiles(modelDir) != null) {
            scope.launch { loadEngine() }
        }
        scope.launch { processQueue() }
    }

    fun downloadModel() {
        val st = _modelState.value
        if (st is TtsModelState.Downloading || st is TtsModelState.Extracting || st is TtsModelState.Loading) {
            return
        }
        _modelState.value = TtsModelState.Downloading(Progress.UNKNOWN)
        scope.launch {
            try {
                baseDir.mkdirs()
                downloadBinaryFilesWithPartial(
                    urlsFiles = listOf(FileToDownload(voiceSpec.archiveUrl, archiveFile, urlCheckFile)),
                    httpClient = okHttpClient,
                    cacheDir = context.cacheDir,
                ) { progress ->
                    _modelState.value = TtsModelState.Downloading(progress)
                }
                _modelState.value = TtsModelState.Extracting(Progress.UNKNOWN)
                if (modelDir.exists()) modelDir.deleteRecursively()
                extractTarBz2(archiveFile, modelDir) { progress ->
                    _modelState.value = TtsModelState.Extracting(progress)
                }
                if (resolveTtsModelFiles(modelDir) == null) {
                    throw IOException("Missing Piper model files after extraction")
                }
                archiveFile.delete()
                loadEngine()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Failed downloading/extracting Piper voice ${voiceSpec.id}", t)
                _modelState.value = TtsModelState.Error(t.message ?: t::class.java.simpleName)
            }
        }
    }

    private fun loadEngine() {
        _modelState.value = TtsModelState.Loading
        try {
            val files = resolveTtsModelFiles(modelDir)
                ?: throw IOException("Piper files missing in $modelDir")
            ttsEngine?.release()
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = files.modelOnnx.absolutePath,
                        tokens = files.tokens.absolutePath,
                        dataDir = files.espeakDataDir.absolutePath,
                        noiseScale = 0.667f,
                        noiseScaleW = 0.8f,
                        lengthScale = 1.0f,
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu",
                ),
                maxNumSentences = 1,
                silenceScale = 0.15f,
            )
            ttsEngine = OfflineTts(assetManager = null, config = config)
            _modelState.value = TtsModelState.Ready
            Log.i(TAG, "Loaded Piper Italian voice: ${voiceSpec.id}")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed loading Piper TTS engine", t)
            _modelState.value = TtsModelState.Error(t.message ?: t::class.java.simpleName)
        }
    }

    override fun speak(speechOutput: String) {
        val text = speechOutput.trim()
        if (text.isEmpty()) return
        if (ttsEngine == null) {
            fallbackAndroidTts.speak(text)
            return
        }
        cancelPlayback.set(false)
        speechQueue.trySend(text)
    }

    override fun stopSpeaking() {
        cancelPlayback.set(true)
        while (speechQueue.tryReceive().isSuccess) {
            // drain queued utterances
        }
        try {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.stop()
        } catch (_: Throwable) {
        }
        fallbackAndroidTts.stopSpeaking()
        speakingFlag.set(false)
    }

    override val isSpeaking: Boolean
        get() = speakingFlag.get() || fallbackAndroidTts.isSpeaking

    override fun runWhenFinishedSpeaking(runnable: Runnable) {
        if (ttsEngine == null) {
            fallbackAndroidTts.runWhenFinishedSpeaking(runnable)
            return
        }
        val runNow = synchronized(finishedLock) {
            if (speakingFlag.get()) {
                runnablesWhenFinished.add(runnable)
                false
            } else {
                true
            }
        }
        if (runNow) {
            mainHandler.post(runnable)
        }
    }

    override fun cleanup() {
        stopSpeaking()
        ttsEngine?.release()
        ttsEngine = null
        fallbackAndroidTts.cleanup()
        scope.cancel()
    }

    private suspend fun processQueue() {
        for (rawText in speechQueue) {
            val engine = ttsEngine
            if (engine == null) {
                fallbackAndroidTts.speak(rawText)
                continue
            }
            cancelPlayback.set(false)
            speakingFlag.set(true)
            audioFocusHelper.requestTtsDuckFocus()
            try {
                val fixedText = ItalianTtsPronunciationFixer.fix(rawText)
                val cacheEnabled = try {
                    !dataStore.data.first().disableTtsPhraseCache
                } catch (_: Throwable) {
                    true
                }
                val cacheable = cacheEnabled && fixedText.length <= MAX_CACHE_TEXT_LEN
                val cached = if (cacheable) readCachedPcm(fixedText) else null
                if (cached != null) {
                    playPcmBuffer(cached.first, cached.second)
                } else {
                    synthesizeAndStream(engine, fixedText, cacheResult = cacheable)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Error during Sherpa TTS playback", t)
            } finally {
                audioFocusHelper.abandonFocus()
                speakingFlag.set(false)
                notifyFinishedIfIdle()
            }
        }
    }

    private fun synthesizeAndStream(engine: OfflineTts, text: String, cacheResult: Boolean) {
        val sampleRate = engine.sampleRate().coerceAtLeast(16_000)
        val track = createAudioTrack(sampleRate) ?: return
        activeTrack = track
        val cacheStream = if (cacheResult) ByteArrayOutputStream() else null

        try {
            track.play()
            engine.generateWithCallback(text = text, sid = 0, speed = 1.0f) { samples ->
                if (cancelPlayback.get()) {
                    return@generateWithCallback 0
                }
                val pcmBytes = floatArrayToPcm16Le(samples)
                cacheStream?.write(pcmBytes)
                var offset = 0
                while (offset < pcmBytes.size && !cancelPlayback.get()) {
                    val written = track.write(pcmBytes, offset, pcmBytes.size - offset)
                    if (written <= 0) break
                    offset += written
                }
                if (cancelPlayback.get()) 0 else 1
            }

            if (!cancelPlayback.get() && cacheStream != null && cacheStream.size() > 0) {
                writeCachedPcm(text, sampleRate, cacheStream.toByteArray())
            }
        } finally {
            try {
                track.stop()
            } catch (_: Throwable) {
            }
            track.release()
            if (activeTrack === track) {
                activeTrack = null
            }
        }
    }

    private fun playPcmBuffer(sampleRate: Int, pcmBytes: ByteArray) {
        val track = createAudioTrack(sampleRate) ?: return
        activeTrack = track
        try {
            track.play()
            var offset = 0
            while (offset < pcmBytes.size && !cancelPlayback.get()) {
                val chunk = minOf(STREAM_WRITE_BYTES, pcmBytes.size - offset)
                val written = track.write(pcmBytes, offset, chunk)
                if (written <= 0) break
                offset += written
            }
        } finally {
            try {
                track.stop()
            } catch (_: Throwable) {
            }
            track.release()
            if (activeTrack === track) {
                activeTrack = null
            }
        }
    }

    private fun createAudioTrack(sampleRate: Int): AudioTrack? {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)
        return try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create AudioTrack", t)
            null
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun notifyFinishedIfIdle() {
        val callbacks = synchronized(finishedLock) {
            if (runnablesWhenFinished.isEmpty() || !speechQueue.isEmpty) {
                emptyList()
            } else {
                val copy = runnablesWhenFinished.toList()
                runnablesWhenFinished.clear()
                copy
            }
        }
        for (r in callbacks) {
            mainHandler.post(r)
        }
    }

    private fun cacheFileFor(text: String): File {
        val key = sha256Hex("${voiceSpec.id}:$text")
        return File(cacheDir, "$key.pcm")
    }

    private fun readCachedPcm(text: String): Pair<Int, ByteArray>? {
        val file = cacheFileFor(text)
        if (!file.exists() || file.length() <= 4L) return null
        return try {
            file.setLastModified(System.currentTimeMillis())
            DataInputStream(FileInputStream(file)).use { input ->
                val sampleRate = input.readInt()
                val pcm = input.readBytes()
                if (sampleRate in 8000..48000 && pcm.isNotEmpty()) sampleRate to pcm else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeCachedPcm(text: String, sampleRate: Int, pcmBytes: ByteArray) {
        try {
            cacheDir.mkdirs()
            val target = cacheFileFor(text)
            val tmp = File(cacheDir, "${target.name}.tmp")
            DataOutputStream(FileOutputStream(tmp)).use { out ->
                out.writeInt(sampleRate)
                out.write(pcmBytes)
            }
            if (target.exists()) target.delete()
            tmp.renameTo(target)
            trimCache()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed writing TTS cache entry", t)
        }
    }

    private fun trimCache() {
        val files = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".pcm") } ?: return
        if (files.size <= MAX_CACHE_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHE_FILES)
            .forEach { it.delete() }
    }

    companion object {
        private const val TAG = "SherpaTts"
        private const val MAX_CACHE_TEXT_LEN = 80
        private const val MAX_CACHE_FILES = 64
        private const val STREAM_WRITE_BYTES = 4096

        private fun floatArrayToPcm16Le(samples: FloatArray): ByteArray {
            val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (s in samples) {
                val clamped = s.coerceIn(-1.0f, 1.0f)
                buf.putShort((clamped * 32767.0f).toInt().toShort())
            }
            return buf.array()
        }

        private fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
