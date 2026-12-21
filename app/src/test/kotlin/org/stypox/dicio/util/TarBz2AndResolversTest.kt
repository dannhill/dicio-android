package org.stypox.dicio.util

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.stypox.dicio.io.input.sherpa.resolveAsrModelFiles
import org.stypox.dicio.io.speech.ItalianTtsPronunciationFixer
import org.stypox.dicio.io.speech.resolveTtsModelFiles
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.io.path.createTempDirectory

class TarBz2AndResolversTest : StringSpec({

    "extractTarBz2 extracts nested Sherpa model structure and rejects path traversal" {
        val dir = createTempDirectory("dicio-tar").toFile()
        try {
            val archive = File(dir, "model.tar.bz2")
            TarArchiveOutputStream(BZip2CompressorOutputStream(BufferedOutputStream(FileOutputStream(archive)))).use { tos ->
                fun addFile(name: String, content: String) {
                    val bytes = content.toByteArray()
                    val entry = TarArchiveEntry(name)
                    entry.size = bytes.size.toLong()
                    tos.putArchiveEntry(entry)
                    tos.write(bytes)
                    tos.closeArchiveEntry()
                }
                addFile("vits-piper-it/it_IT-paola-medium.onnx", "onnx-bytes")
                addFile("vits-piper-it/tokens.txt", "a 0\nb 1")
                addFile("vits-piper-it/espeak-ng-data/it_dict", "dict-bytes")
            }

            val dest = File(dir, "extracted")
            runBlocking { extractTarBz2(archive, dest) }

            val ttsFiles = resolveTtsModelFiles(dest)
            ttsFiles.shouldNotBeNull()
            ttsFiles.modelOnnx.readText() shouldBe "onnx-bytes"
            ttsFiles.tokens.name shouldBe "tokens.txt"
            File(ttsFiles.espeakDataDir, "it_dict").readText() shouldBe "dict-bytes"

            shouldThrow<IOException> {
                resolveTarDestination(dest, "wrapper/../../evil.sh")
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    "resolveAsrModelFiles prefers int8 onnx and finds optional bpe.vocab" {
        val dir = createTempDirectory("dicio-asr-res").toFile()
        try {
            File(dir, "encoder.onnx").writeText("fp32")
            File(dir, "encoder.int8.onnx").writeText("int8")
            File(dir, "decoder.int8.onnx").writeText("dec")
            File(dir, "joiner.int8.onnx").writeText("joi")
            File(dir, "tokens.txt").writeText("tok")
            File(dir, "bpe.vocab").writeText("bpe")

            val resolved = resolveAsrModelFiles(dir)
            resolved.shouldNotBeNull()
            resolved.encoder.name shouldBe "encoder.int8.onnx"
            resolved.bpeVocab?.name shouldBe "bpe.vocab"
        } finally {
            dir.deleteRecursively()
        }
    }

    "ItalianTtsPronunciationFixer rewrites brand names for natural Piper synthesis" {
        ItalianTtsPronunciationFixer.fix("Cerco su PipePipe e apro FluffyChat o ChatGPT") shouldBe
            "Cerco su Paip Paip e apro Flaffi Ciat o Ciat Gi Pi Ti"
    }
})
