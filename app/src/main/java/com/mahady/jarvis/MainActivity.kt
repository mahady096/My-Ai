package com.mahady.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var status: TextView
    private lateinit var heard: TextView
    private lateinit var tts: TextToSpeech
    private lateinit var mic: Button
    private lateinit var handsFreeButton: Button
    private var recognizer: SpeechRecognizer? = null
    private var handsFree = false
    private var waitingForWakeWord = true
    private var recognitionRunning = false
    private val handler = Handler(Looper.getMainLooper())
    private val requestAudio = 41

    // Supabase publishable key (public client key, not the Gemini secret).
    private val supabasePublishableKey = "sb_publishable_uQoUykHcgOREOLADbFNALw_k7iWbrBH"
    private val jarvisFunctionUrl = "https://kkocmncleozesuvaumoz.supabase.co/functions/v1/jarvis-ai"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 36, 28, 36)
            setBackgroundColor(0xFF07111F.toInt())
        }
        val title = TextView(this).apply {
            text = "J A R V I S"
            textSize = 30f
            setTextColor(0xFF54D6FF.toInt())
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            text = "আমি প্রস্তুত।"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 24)
        }
        heard = TextView(this).apply {
            text = "হ্যান্ডস-ফ্রি চালু করলে বলুন: Hey Jarvis"
            textSize = 16f
            setTextColor(0xFFB8C7D9.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 24)
        }
        handsFreeButton = Button(this).apply {
            text = "🎧 Hey Jarvis চালু করুন"
            textSize = 18f
            setOnClickListener { toggleHandsFree() }
        }
        mic = Button(this).apply {
            text = "🎙 একবার কথা বলুন"
            textSize = 18f
            setOnClickListener { startListeningOnce() }
        }
        val settings = Button(this).apply {
            text = "ফোনের Settings খুলুন"
            setOnClickListener { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
        }
        root.addView(title)
        root.addView(status)
        root.addView(heard)
        root.addView(handsFreeButton)
        root.addView(mic)
        root.addView(settings)
        setContentView(root)

        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (handsFree) handler.postDelayed({ startContinuousRecognition() }, 500)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (handsFree) handler.postDelayed({ startContinuousRecognition() }, 700)
            }
        })
    }

    private fun hasAudioPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun toggleHandsFree() {
        if (handsFree) {
            stopHandsFree()
            return
        }
        if (!hasAudioPermission()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), requestAudio)
            return
        }
        startHandsFree()
    }

    private fun startHandsFree() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "এই ফোনে Speech Recognition পাওয়া যাচ্ছে না।"
            return
        }
        handsFree = true
        waitingForWakeWord = true
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handsFreeButton.text = "⏹ Hey Jarvis বন্ধ করুন"
        mic.isEnabled = false
        status.text = "আমি শুনছি। বলুন: Hey Jarvis"
        heard.text = "অ্যাপ খোলা ও স্ক্রিন চালু রাখুন"
        startContinuousRecognition()
    }

    private fun stopHandsFree() {
        handsFree = false
        recognitionRunning = false
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handsFreeButton.text = "🎧 Hey Jarvis চালু করুন"
        mic.isEnabled = true
        status.text = "হ্যান্ডস-ফ্রি বন্ধ আছে।"
    }

    private fun startContinuousRecognition() {
        if (!handsFree || isFinishing || recognitionRunning) return
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { sr ->
                    sr.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            recognitionRunning = true
                            status.text = if (waitingForWakeWord) "Hey Jarvis বলার অপেক্ষায়..." else "জি, বলুন..."
                        }
                        override fun onBeginningOfSpeech() { status.text = "শুনছি..." }
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() { recognitionRunning = false }
                        override fun onError(error: Int) {
                            recognitionRunning = false
                            if (handsFree) handler.postDelayed({ startContinuousRecognition() }, 900)
                        }
                        override fun onResults(results: Bundle?) {
                            recognitionRunning = false
                            val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull().orEmpty()
                            processHandsFreeWords(words)
                        }
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            recognitionRunning = true
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            recognitionRunning = false
            if (handsFree) handler.postDelayed({ startContinuousRecognition() }, 1500)
        }
    }

    private fun processHandsFreeWords(words: String) {
        if (!handsFree) return
        if (words.isBlank()) {
            handler.postDelayed({ startContinuousRecognition() }, 500)
            return
        }
        heard.text = "শোনা গেছে: $words"
        val normalized = words.lowercase(Locale.ROOT)
        val wakeWords = listOf("hey jarvis", "হেই জার্ভিস", "হে জার্ভিস", "হে জারভিস", "হেই জারভিস", "জার্ভিস")
        val wake = wakeWords.firstOrNull { normalized.contains(it) }
        if (waitingForWakeWord) {
            if (wake != null) {
                waitingForWakeWord = false
                val command = normalized.substringAfter(wake, "").trim()
                if (command.isNotBlank()) {
                    handleCommand(command)
                } else {
                    speak("জি, বলুন।")
                }
            } else {
                handler.postDelayed({ startContinuousRecognition() }, 350)
            }
        } else {
            waitingForWakeWord = true
            handleCommand(words)
        }
    }

    private fun startListeningOnce() {
        if (!hasAudioPermission()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), requestAudio)
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "আপনার নির্দেশ বলুন")
        }
        try { startActivityForResult(intent, 42) }
        catch (_: Exception) { speak("দুঃখিত, এই ফোনে ভয়েস রিকগনিশন পাওয়া যাচ্ছে না।") }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == requestAudio && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startHandsFree()
        } else if (requestCode == requestAudio) {
            status.text = "Jarvis চালাতে মাইক্রোফোনের অনুমতি দিতে হবে।"
        }
    }

    @Deprecated("Using activity result for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42 && resultCode == RESULT_OK) {
            val words = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (words.isNotBlank()) {
                heard.text = "আপনি বলেছেন: $words"
                handleCommand(words)
            }
        }
    }

    private fun handleCommand(command: String) {
        val c = command.lowercase(Locale.ROOT)
        when {
            c.contains("সেটিং") || c.contains("settings") -> {
                speak("ফোনের সেটিংস খুলছি")
                handler.postDelayed({ startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }, 900)
            }
            c.contains("ইউটিউব") || c.contains("youtube") -> {
                speak("ইউটিউব খোলার চেষ্টা করছি")
                handler.postDelayed({ openUrl("https://www.youtube.com") }, 900)
            }
            c.contains("গুগল") || c.contains("google") || c.contains("সার্চ") -> {
                speak("গুগল খুলছি")
                handler.postDelayed({ openUrl("https://www.google.com") }, 900)
            }
            c.contains("সময়") || c.contains("সময়") || c.contains("time") -> {
                val now = java.text.SimpleDateFormat("hh:mm a", Locale("bn", "BD")).format(java.util.Date())
                speak("এখন সময় $now")
            }
            else -> askJarvisAI(command)
        }
    }

    private fun askJarvisAI(message: String) {
        status.text = "Jarvis ভাবছে..."
        mic.isEnabled = false
        thread {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(jarvisFunctionUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 45000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("apikey", supabasePublishableKey)
                }
                val body = JSONObject().put("message", message).toString()
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val responseText = stream.bufferedReader().use { it.readText() }
                val json = JSONObject(responseText)
                if (code !in 200..299) throw Exception(json.optString("error", "সার্ভার থেকে উত্তর পাওয়া যায়নি।"))
                val reply = json.optString("reply", "দুঃখিত, উত্তর পাওয়া যায়নি।")
                runOnUiThread { mic.isEnabled = true; speak(reply) }
            } catch (e: Exception) {
                val messageText = e.message ?: "ইন্টারনেট বা সার্ভার সংযোগে সমস্যা হয়েছে।"
                runOnUiThread { mic.isEnabled = true; speak("দুঃখিত, $messageText") }
            } finally { connection?.disconnect() }
        }
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: Exception) { speak("অ্যাপটি খোলা যায়নি।") }
    }

    private fun speak(message: String) {
        status.text = message
        if (::tts.isInitialized) tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
    }

    override fun onInit(statusCode: Int) {
        if (statusCode == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale("bn", "BD"))
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale("en", "US"))
            }
        }
    }

    override fun onDestroy() {
        stopHandsFree()
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        super.onDestroy()
    }
}
