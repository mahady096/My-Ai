package com.mahady.jarvis

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import kotlin.concurrent.thread

/**
 * Local Bengali streaming ASR engine.
 *
 * The caller must already hold RECORD_AUDIO permission and run from the
 * microphone foreground service. It owns AudioRecord exclusively while active;
 * do not run Android SpeechRecognizer at the same time.
 */
class JarvisBanglaOfflineAsr(
    private val modelDirectory: File,
    private val onFinalText: (String) -> Unit,
    private val onStatus: (String) -> Unit = {},
    private val onError: (String) -> Unit = {},
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT

        fun isModelInstalled(directory: File): Boolean {
            return listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt")
                .all { File(directory, it).isFile && File(directory, it).length() > 0L }
        }
    }

    @Volatile private var running = false
    @Volatile private var recorder: AudioRecord? = null
    private var worker: Thread? = null
    private var recognizer: OnlineRecognizer? = null

    @Synchronized
    fun start(): Boolean {
        if (running) return true
        if (!isModelInstalled(modelDirectory)) {
            onStatus("বাংলা Offline Model ইনস্টল করা নেই")
            return false
        }

        return try {
            val model = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = File(modelDirectory, "encoder.onnx").absolutePath,
                    decoder = File(modelDirectory, "decoder.onnx").absolutePath,
                    joiner = File(modelDirectory, "joiner.onnx").absolutePath,
                ),
                tokens = File(modelDirectory, "tokens.txt").absolutePath,
                numThreads = 2,
                provider = "cpu",
                modelType = "zipformer2",
                modelingUnit = "cjkchar",
                bpeVocab = File(modelDirectory, "bpe.model").takeIf { it.isFile }?.absolutePath ?: "",
            )
            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = model,
                enableEndpoint = true,
            )
            recognizer = OnlineRecognizer(config = config)

            val minBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT
            )
            if (minBytes <= 0) throw IllegalStateException("AudioRecord buffer unavailable")
            val audio = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                maxOf(minBytes * 2, SAMPLE_RATE * 2),
            )
            if (audio.state != AudioRecord.STATE_INITIALIZED) {
                audio.release()
                throw IllegalStateException("Microphone could not be initialized")
            }
            recorder = audio
            running = true
            audio.startRecording()
            worker = thread(name = "Jarvis-Bangla-ASR") { readAudioLoop(audio) }
            onStatus("বাংলা Offline Voice চালু")
            true
        } catch (e: Exception) {
            running = false
            try { recorder?.release() } catch (_: Exception) {}
            recorder = null
            try { recognizer?.release() } catch (_: Exception) {}
            recognizer = null
            onStatus("Offline Voice চালু হয়নি: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun readAudioLoop(audio: AudioRecord) {
        val asr = recognizer ?: return
        val stream = asr.createStream()
        val buffer = ShortArray(1_600) // 100 ms at 16 kHz
        try {
            while (running) {
                val count = audio.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (count < 0) throw IllegalStateException("AudioRecord read failed: $count")
                if (count == 0) continue
                val samples = FloatArray(count) { buffer[it] / 32768.0f }
                stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                while (asr.isReady(stream)) asr.decode(stream)
                if (asr.isEndpoint(stream)) {
                    val text = asr.getResult(stream).text.trim()
                    asr.reset(stream)
                    if (text.isNotBlank()) onFinalText(text)
                }
            }
        } catch (e: Exception) {
            if (running) {
                running = false
                val reason = "Offline Voice মাইক্রোফোন/ইঞ্জিন সমস্যা: ${e.javaClass.simpleName}"
                onStatus(reason)
                onError(reason)
            }
        } finally {
            try { stream.release() } catch (_: Exception) {}
        }
    }

    @Synchronized
    fun stop() {
        running = false
        try { recorder?.stop() } catch (_: Exception) {}
        try { worker?.join(700) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        worker = null
        try { recognizer?.release() } catch (_: Exception) {}
        recognizer = null
        onStatus("বাংলা Offline Voice বন্ধ")
    }
}
