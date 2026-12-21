package org.stypox.dicio.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.stypox.dicio.ui.util.Progress
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

private const val TAR_CHUNK_SIZE = 1024 * 64 // 64 KB

/**
 * Extracts a `.tar.bz2` archive into [destinationDirectory], stripping the single top-level
 * directory prefix used by Sherpa-ONNX model tarballs while preserving nested directories such as
 * `espeak-ng-data/...`.
 *
 * Symlinks and special entries are skipped, and every resolved path is checked against
 * [destinationDirectory]'s canonical path to prevent path traversal (Zip Slip).
 */
suspend fun extractTarBz2(
    sourceArchive: File,
    destinationDirectory: File,
    progressCallback: (Progress) -> Unit = {},
) {
    withContext(Dispatchers.IO) {
        if (!destinationDirectory.exists() && !destinationDirectory.mkdirs()) {
            throw IOException("Cannot create destination directory: $destinationDirectory")
        }
        val totalArchiveBytes = sourceArchive.length().coerceAtLeast(0L)
        var extractedFiles = 0
        var totalEntryBytesWritten = 0L

        CountingInputStream(BufferedInputStream(FileInputStream(sourceArchive), TAR_CHUNK_SIZE)).use { counting ->
            BZip2CompressorInputStream(counting, true).use { bz2 ->
                TarArchiveInputStream(bz2).use { tar ->
                    val buffer = ByteArray(TAR_CHUNK_SIZE)
                    while (true) {
                        val entry = tar.nextEntry ?: break
                        yield()

                        if (entry.isSymbolicLink || entry.isLink || (!entry.isFile && !entry.isDirectory)) {
                            continue
                        }

                        val destinationFile = resolveTarDestination(destinationDirectory, entry.name)
                            ?: continue

                        if (entry.isDirectory) {
                            if (!destinationFile.exists() && !destinationFile.mkdirs()) {
                                throw IOException("mkdirs failed: $destinationFile")
                            }
                            continue
                        }

                        val parent = destinationFile.parentFile
                        if (parent != null && !parent.exists() && !parent.mkdirs()) {
                            throw IOException("mkdirs failed for parent: $parent")
                        }

                        BufferedOutputStream(FileOutputStream(destinationFile), TAR_CHUNK_SIZE).use { out ->
                            var read = tar.read(buffer)
                            while (read > 0) {
                                yield()
                                out.write(buffer, 0, read)
                                totalEntryBytesWritten += read
                                progressCallback(
                                    Progress(
                                        currentCount = extractedFiles,
                                        totalCount = 0,
                                        currentBytes = counting.bytesRead.coerceAtMost(totalArchiveBytes),
                                        totalBytes = totalArchiveBytes,
                                    )
                                )
                                read = tar.read(buffer)
                            }
                            out.flush()
                        }
                        extractedFiles += 1
                    }
                }
            }
        }

        progressCallback(
            Progress(
                currentCount = extractedFiles,
                totalCount = extractedFiles,
                currentBytes = totalArchiveBytes,
                totalBytes = totalArchiveBytes,
            )
        )
    }
}

/**
 * Resolves a tar [entryName] safely inside [destinationDirectory], stripping the leading archive
 * folder segment (e.g. `sherpa-onnx-model/espeak-ng-data/it_dict` -> `espeak-ng-data/it_dict`).
 * Returns `null` if [entryName] represents only the root directory itself.
 * Throws [IOException] if the resolved path escapes [destinationDirectory].
 */
@Throws(IOException::class)
fun resolveTarDestination(destinationDirectory: File, entryName: String): File? {
    val normalized = entryName.replace('\\', '/').trimStart('/')
    if (normalized.isBlank() || normalized == "." || normalized == "./") {
        return null
    }
    val withoutDotPrefix = if (normalized.startsWith("./")) normalized.removePrefix("./") else normalized
    if (withoutDotPrefix.isBlank()) {
        return null
    }

    // Explicitly reject any parent traversal segment even before stripping the top folder
    val rawSegments = withoutDotPrefix.split('/')
    if (rawSegments.any { it == ".." }) {
        throw IOException("Tar entry contains path traversal: $entryName")
    }

    val slashIdx = withoutDotPrefix.indexOf('/')
    val relativePath = if (slashIdx >= 0) {
        withoutDotPrefix.substring(slashIdx + 1)
    } else {
        // Entry sits directly at archive root with no wrapper directory
        withoutDotPrefix
    }
    if (relativePath.isBlank()) {
        return null
    }

    val canonicalBase = destinationDirectory.canonicalFile
    val destinationFile = File(canonicalBase, relativePath).canonicalFile
    val basePath = canonicalBase.path
    val targetPath = destinationFile.path
    if (targetPath != basePath && !targetPath.startsWith(basePath + File.separator)) {
        throw IOException("Tar entry is outside of target dir: $entryName")
    }
    return destinationFile
}

private class CountingInputStream(
    private val delegate: java.io.InputStream,
) : java.io.FilterInputStream(delegate) {
    @Volatile
    var bytesRead: Long = 0L
        private set

    override fun read(): Int {
        val b = delegate.read()
        if (b >= 0) bytesRead += 1L
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = delegate.read(b, off, len)
        if (n > 0) bytesRead += n.toLong()
        return n
    }
}
