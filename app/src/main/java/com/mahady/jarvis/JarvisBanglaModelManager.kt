package com.mahady.jarvis

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** User-initiated installer for the Bengali sherpa-onnx streaming model. */
class JarvisBanglaModelManager(context: Context) {
    companion object {
        const val MODEL_NAME = "sherpa-onnx-streaming-zipformer-bn-vosk-2026-02-09"
        const val DOWNLOAD_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$MODEL_NAME.tar.bz2"
        private const val MAX_ARCHIVE_BYTES = 140L * 1024L * 1024L
        private const val MAX_EXTRACTED_BYTES = 220L * 1024L * 1024L
    }
    private val root = File(context.filesDir, "offline_voice")
    val modelDirectory: File get() = File(root, MODEL_NAME)
    val isInstalled: Boolean get() = JarvisBanglaOfflineAsr.isModelInstalled(modelDirectory)

    fun downloadAndInstall(onProgress: (Int) -> Unit, onComplete: (Result<File>) -> Unit) {
        Thread {
            try {
                root.mkdirs()
                val archive = File(root, "$MODEL_NAME.tar.bz2.part")
                val connection = (URL(DOWNLOAD_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Jarvis-Android")
                }
                try {
                    connection.connect()
                    if (connection.responseCode !in 200..299) throw IllegalStateException("Download HTTP ${connection.responseCode}")
                    val total = connection.contentLengthLong
                    if (total > MAX_ARCHIVE_BYTES) throw IllegalStateException("Model archive too large")
                    connection.inputStream.use { input ->
                        FileOutputStream(archive).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var copied = 0L
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                copied += n
                                if (copied > MAX_ARCHIVE_BYTES) throw IllegalStateException("Model archive too large")
                                output.write(buffer, 0, n)
                                if (total > 0) onProgress(((copied * 100) / total).toInt().coerceIn(0, 99))
                            }
                        }
                    }
                } finally { connection.disconnect() }

                val staging = File(root, "$MODEL_NAME.installing")
                staging.deleteRecursively()
                staging.mkdirs()
                var extracted = 0L
                File(archive.absolutePath).inputStream().buffered().use { buffered ->
                    BZip2CompressorInputStream(buffered, true).use { bz ->
                        TarArchiveInputStream(bz).use { tar ->
                            while (true) {
                                val entry = tar.nextTarEntry ?: break
                                val name = entry.name.replace('\\', '/')
                                if (name.startsWith("/") || name.split('/').any { it == ".." }) throw SecurityException("Unsafe archive entry")
                                if (!entry.isFile) continue
                                val out = File(staging, name).canonicalFile
                                if (!out.path.startsWith(staging.canonicalPath + File.separator)) throw SecurityException("Unsafe archive path")
                                out.parentFile?.mkdirs()
                                FileOutputStream(out).use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        val n = tar.read(buffer)
                                        if (n < 0) break
                                        extracted += n
                                        if (extracted > MAX_EXTRACTED_BYTES) throw IllegalStateException("Extracted model too large")
                                        output.write(buffer, 0, n)
                                    }
                                }
                            }
                        }
                    }
                }
                val candidate = File(staging, MODEL_NAME)
                val required = listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt", "bpe.model")
                if (!required.all { File(candidate, it).isFile && File(candidate, it).length() > 0 }) {
                    throw IllegalStateException("Model files are incomplete")
                }
                modelDirectory.deleteRecursively()
                if (!candidate.renameTo(modelDirectory)) throw IllegalStateException("Could not install model")
                staging.deleteRecursively()
                archive.delete()
                onProgress(100)
                onComplete(Result.success(modelDirectory))
            } catch (e: Exception) { onComplete(Result.failure(e)) }
        }.start()
    }
}
