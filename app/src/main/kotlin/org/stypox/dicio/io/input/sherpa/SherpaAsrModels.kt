package org.stypox.dicio.io.input.sherpa

import java.io.File

enum class SherpaAsrModelSpec(
    val id: String,
    val displayName: String,
    val archiveUrl: String,
    val modelType: String,
    val approxSizeMb: Int,
) {
    PARAKEET_TDT_V3_INT8(
        id = "parakeet-tdt-0.6b-v3-int8",
        displayName = "Parakeet TDT 0.6B v3 (INT8, IT/EU)",
        archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
        modelType = "nemo_transducer",
        approxSizeMb = 488,
    ),
    FASTCONFORMER_MULTILINGUAL_INT8(
        id = "fastconformer-multi-20k-int8",
        displayName = "FastConformer 20k (INT8, compatto)",
        archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-fast-conformer-transducer-be-de-en-es-fr-hr-it-pl-ru-uk-20k-int8.tar.bz2",
        modelType = "nemo_transducer",
        approxSizeMb = 107,
    ),
}

const val SILERO_VAD_V5_URL =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad_v5.onnx"

data class ResolvedAsrFiles(
    val encoder: File,
    val decoder: File,
    val joiner: File,
    val tokens: File,
    val bpeVocab: File?,
)

/**
 * Dynamically discovers Sherpa-ONNX transducer model files inside [modelDir] so both INT8
 * (`encoder.int8.onnx`) and FP32 (`encoder.onnx`) packages work without hardcoding exact names.
 */
fun resolveAsrModelFiles(modelDir: File): ResolvedAsrFiles? {
    if (!modelDir.isDirectory) return null
    val files = modelDir.listFiles()?.filter { it.isFile } ?: return null

    fun pickOnnx(prefix: String): File? {
        val candidates = files.filter {
            it.name.startsWith(prefix, ignoreCase = true) && it.name.endsWith(".onnx", ignoreCase = true)
        }
        return candidates.firstOrNull { it.name.contains("int8", ignoreCase = true) }
            ?: candidates.firstOrNull()
    }

    val encoder = pickOnnx("encoder") ?: return null
    val decoder = pickOnnx("decoder") ?: return null
    val joiner = pickOnnx("joiner") ?: return null
    val tokens = files.firstOrNull { it.name.equals("tokens.txt", ignoreCase = true) } ?: return null
    val bpeVocab = files.firstOrNull { it.name.equals("bpe.vocab", ignoreCase = true) }

    return ResolvedAsrFiles(
        encoder = encoder,
        decoder = decoder,
        joiner = joiner,
        tokens = tokens,
        bpeVocab = bpeVocab,
    )
}
