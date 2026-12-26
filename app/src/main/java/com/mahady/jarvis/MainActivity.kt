package com.mahady.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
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
            text = "আমি প্রস্তুত। কথা বলতে মাইক্রোফোন চাপুন।"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 24)
        }
        heard = TextView(this).apply {
            text = "আপনার নির্দেশ এখানে দেখা যাবে"
            textSize = 16f
            setTextColor(0xFFB8C7D9.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 32)
        }
        mic = Button(this).apply {
            text = "🎙 কথা বলুন"
            textSize = 20f
            setOnClickListener { startListening() }
        }
        val settings = Button(this).apply {
            text = "ফোনের Settings খুলুন"
            setOnClickListener { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
        }
        root.addView(title)
        root.addView(status)
        root.addView(heard)
        root.addView(mic)
        root.addView(settings)
        setContentView(root)
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), requestAudio)
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "আপনার নির্দেশ বলুন")
        }
        try {
            startActivityForResult(intent, 42)
        } catch (_: Exception) {
            speak("দুঃখিত, এই ফোনে ভয়েস রিকগনিশন পাওয়া যাচ্ছে না।")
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
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            }
            c.contains("ইউটিউব") || c.contains("youtube") -> {
                speak("ইউটিউব খোলার চেষ্টা করছি")
                openUrl("https://www.youtube.com")
            }
            c.contains("গুগল") || c.contains("google") || c.contains("সার্চ") -> {
                speak("গুগল খুলছি")
                openUrl("https://www.google.com")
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
                if (code !in 200..299) {
                    throw Exception(json.optString("error", "সার্ভার থেকে উত্তর পাওয়া যায়নি।"))
                }
                val reply = json.optString("reply", "দুঃখিত, উত্তর পাওয়া যায়নি।")
                runOnUiThread { speak(reply) }
            } catch (e: Exception) {
                val messageText = e.message ?: "ইন্টারনেট বা সার্ভার সংযোগে সমস্যা হয়েছে।"
                runOnUiThread { speak("দুঃখিত, $messageText") }
            } finally {
                connection?.disconnect()
                runOnUiThread { mic.isEnabled = true }
            }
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
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        super.onDestroy()
    }
}
