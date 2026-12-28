package com.mahady.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.AlarmClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class JarvisService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_START = "com.mahady.jarvis.START"
        const val ACTION_STOP = "com.mahady.jarvis.STOP"
        const val ACTION_UPDATE_VOICE = "com.mahady.jarvis.UPDATE_VOICE"
        private const val CHANNEL_ID = "jarvis_voice_assistant"
        private const val NOTIFICATION_ID = 4101
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech
    private var active = false
    private var waitingForWakeWord = true
    private var waitingForCommand = false
    // After one wake word, accept follow-up commands until a listening timeout.
    private var conversationMode = false
    private var listening = false
    private var recognitionWatchdog: Runnable? = null
    private var processingCommand = false
    private var ttsReady = false
    private var selectedVoiceStatus = ""
    private var pendingSpeech: String? = null
    private var whatsAppFlowActive = false
    private var awaitingWhatsAppMessage = false
    private var awaitingWhatsAppSendConfirmation = false
    private var pendingWhatsAppContact = ""
    private var pendingWhatsAppMessage = ""
    private val supabasePublishableKey = "sb_publishable_uQoUykHcgOREOLADbFNALw_k7iWbrBH"
    private val jarvisFunctionUrl = "https://kkocmncleozesuvaumoz.supabase.co/functions/v1/jarvis-ai"

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (active && !processingCommand) handler.postDelayed({ startListening() }, 600)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (active && !processingCommand) handler.postDelayed({ startListening() }, 900)
            }
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAssistant()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_UPDATE_VOICE) {
            if (ttsReady) {
                selectedVoiceStatus = applySelectedVoice()
                speak(selectedVoiceStatus)
            }
            return START_STICKY
        }
        if (!active) {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            active = true
            waitingForWakeWord = true
            startListening()
        }
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Jarvis voice assistant", NotificationManager.IMPORTANCE_LOW)
            channel.description = "Keeps Hey Jarvis voice detection active"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String = "বলুন: Hey Jarvis"): Notification {
        val openApp = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 2, Intent(this, JarvisService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        builder.setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis সক্রিয়")
            .setContentText(message)
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "বন্ধ করুন", stopIntent)
        return builder.build()
    }

    private fun startListening() {
        if (!active || listening || processingCommand) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speak("এই ফোনে ভয়েস রিকগনিশন পাওয়া যাচ্ছে না।")
            return
        }
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { sr ->
                    sr.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            listening = true
                            updateNotification("মাইক্রোফোন চালু — Hey Jarvis বলুন")
                        }
                        override fun onBeginningOfSpeech() {
                            updateNotification("আপনার কথা শুনছি...")
                        }
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {
                            updateNotification("কথা শনাক্ত করছি...")
                        }
                        override fun onError(error: Int) {
                            listening = false
                            if (conversationMode) {
                                conversationMode = false
                                waitingForWakeWord = true
                                waitingForCommand = false
                                updateNotification("কথোপকথন শেষ — আবার Hey Jarvis বলুন")
                            }
                            recognitionWatchdog?.let { handler.removeCallbacks(it) }
                            updateNotification("ভয়েস ত্রুটি ($error) — আবার চেষ্টা করছি")
                            resetRecognizer()
                            if (active) handler.postDelayed({ startListening() }, 1200)
                        }
                        override fun onResults(results: Bundle?) {
                            listening = false
                            recognitionWatchdog?.let { handler.removeCallbacks(it) }
                            val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull().orEmpty()
                            updateNotification(if (words.isBlank()) "কথা বোঝা যায়নি — আবার শুনছি" else "শোনা গেছে: $words")
                            processWords(words)
                        }
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }
            }
            val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            listening = true
            recognizer?.startListening(speechIntent)
            recognitionWatchdog?.let { handler.removeCallbacks(it) }
            recognitionWatchdog = Runnable {
                if (active && listening) {
                    listening = false
                    conversationMode = false
                    waitingForWakeWord = true
                    waitingForCommand = false
                    updateNotification("কথোপকথনের সময় শেষ — আবার Hey Jarvis বলুন")
                    resetRecognizer()
                    startListening()
                }
            }
            handler.postDelayed(recognitionWatchdog!!, 18000)
        } catch (e: Exception) {
            listening = false
            updateNotification("শুরু করতে সমস্যা: ${e.javaClass.simpleName}")
            resetRecognizer()
            if (active) handler.postDelayed({ startListening() }, 1500)
        }
    }

    private fun updateNotification(message: String) {
        if (!active) return
        val notification = buildNotification(message)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun resetRecognizer() {
        try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
    }

    private fun processWords(words: String) {
        if (!active) return
        if (words.isBlank()) {
            handler.postDelayed({ startListening() }, 400)
            return
        }
        val normalized = words.lowercase(Locale.ROOT)
            .replace(Regex("[.,!?;:।]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (conversationMode && !waitingForWakeWord) {
            updateNotification("পরের কমান্ড পেয়েছি: $words")
            waitingForCommand = false
            handleCommand(normalized)
            return
        }
        if (waitingForWakeWord) {
            val wakeWords = listOf("hey jarvis", "hi jarvis", "হেয় জার্ভিস", "হেয় জারভিস", "হেয় সার্ভিস", "হায় জার্ভিস", "হায় জারভিস", "হায় সার্ভিস", "হাই জার্ভিস", "হাই জারভিস", "হাই সার্ভিস", "হেই জার্ভিস", "হেই জারভিস", "হেই সার্ভিস", "হে জার্ভিস", "হে জারভিস", "হে সার্ভিস", "জার্ভিস", "সার্ভিস")
            val wake = wakeWords.firstOrNull { normalized.contains(it) }
            if (wake == null) {
                updateNotification("শোনা গেছে: $words — Hey Jarvis বলুন")
                handler.postDelayed({ startListening() }, 350)
                return
            }
            waitingForWakeWord = false
            conversationMode = true
            updateNotification("জি, শুনছি...")
            val command = normalized.substringAfter(wake, "").trim()
            if (command.isNotBlank()) {
                handleCommand(command)
            } else {
                waitingForCommand = true
                speak("জি, বলুন।")
            }
        } else {
            waitingForWakeWord = true
            waitingForCommand = false
            updateNotification("কমান্ড পেয়েছি: $words")
            handleCommand(words)
        }
    }

    private fun handleCommand(raw: String) {
        val command = raw.trim()
        val c = command.lowercase(Locale.ROOT)
        val compact = c.replace(Regex("[\\s\\u200B]+"), "")

        if (awaitingWhatsAppSendConfirmation) {
            if (listOf("হ্যাঁ", "হ্যা", "পাঠাও", "সেন্ড কর", "send", "yes", "ঠিক আছে").any { c == it || c.contains(it) }) {
                awaitingWhatsAppSendConfirmation = false
                sendWhatsAppMessage()
            } else if (listOf("না", "বাদ", "বাতিল", "cancel", "থামো").any { c == it || c.contains(it) }) {
                awaitingWhatsAppSendConfirmation = false
                pendingWhatsAppMessage = ""
                speak("মেসেজ পাঠানো বাতিল করেছি।")
            } else {
                speak("মেসেজ পাঠাতে হলে হ্যাঁ বলুন, অথবা বাতিল করতে না বলুন।")
            }
            return
        }

        if (awaitingWhatsAppMessage) {
            val directMessage = extractMessageToSend(command)
            val message = if (directMessage.isNotBlank()) directMessage else command
            if (message.isNotBlank()) {
                pendingWhatsAppMessage = message
                awaitingWhatsAppMessage = false
                awaitingWhatsAppSendConfirmation = true
                speak("আপনি ${pendingWhatsAppContact}-কে পাঠাতে চাচ্ছেন: $message । পাঠাবো?")
            } else {
                speak("মেসেজটি বলুন।")
            }
            return
        }

        if (whatsAppFlowActive && (c.contains("নাম খোলো") || c.contains("নাম খুলে") || c.contains("চ্যাট খোলো") || c.contains("চ্যাট খুলে"))) {
            val contact = command
                .replace(Regex("নাম খোলো|নাম খুলে দাও|চ্যাট খোলো|চ্যাট খুলে দাও|খোলো|খুলে দাও"), " ")
                .replace(Regex("\\s+"), " ").trim()
            if (contact.isNotBlank()) openWhatsAppContact(contact) else speak("কার নামের চ্যাট খুলব?")
            return
        }

        val directMessageRequest = extractMessageToSend(command)
        if (directMessageRequest.isNotBlank() && pendingWhatsAppContact.isNotBlank()) {
            pendingWhatsAppMessage = directMessageRequest
            awaitingWhatsAppSendConfirmation = true
            speak("আপনি ${pendingWhatsAppContact}-কে পাঠাতে চাচ্ছেন: $directMessageRequest । পাঠাবো?")
            return
        }

        when {
            c.contains("সময়") || c.contains("সময়") || c.contains("time") -> {
                val now = java.text.SimpleDateFormat("hh:mm a", Locale("bn", "BD")).format(java.util.Date())
                speak("এখন সময় $now")
            }
            c.contains("তারিখ") || c.contains("আজ কত") || c.contains("date") -> {
                val today = java.text.SimpleDateFormat("EEEE, dd MMMM yyyy", Locale("bn", "BD")).format(java.util.Date())
                speak("আজ $today")
            }
            c.contains("ব্যাটারি") || c.contains("battery") || c.contains("চার্জ কত") -> {
                val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
                val percent = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
                val plugged = battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
                speak(if (percent >= 0) "ব্যাটারি $percent শতাংশ" + if (plugged != 0) ", চার্জ হচ্ছে।" else "।" else "ব্যাটারির তথ্য পাওয়া যায়নি।")
            }
            Regex("(?:ভলিউম|volume|শব্দ)\\s*[০-৯0-9]{1,3}").containsMatchIn(c) -> {
                val digits = c.replace('০', '0').replace('১', '1').replace('২', '2').replace('৩', '3')
                    .replace('৪', '4').replace('৫', '5').replace('৬', '6').replace('৭', '7')
                    .replace('৮', '8').replace('৯', '9')
                val percent = Regex("[0-9]{1,3}").find(digits)?.value?.toIntOrNull() ?: -1
                if (percent !in 0..100) speak("ভলিউম ০ থেকে ১০০ শতাংশের মধ্যে বলুন।")
                else {
                    val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max * percent / 100f).toInt(), AudioManager.FLAG_SHOW_UI)
                    speak("ভলিউম " + percent + " শতাংশ করেছি।")
                }
            }
            c.contains("ভলিউম বাড়াও") || c.contains("ভলিউম বাড়াও") || c.contains("volume up") || c.contains("শব্দ বাড়াও") -> {
                val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                speak("ভলিউম বাড়িয়েছি")
            }
            c.contains("ভলিউম কমাও") || c.contains("volume down") || c.contains("শব্দ কমাও") -> {
                val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                speak("ভলিউম কমিয়েছি")
            }
            c.startsWith("কল ") || c.startsWith("call ") || c.startsWith("ডায়াল ") || c.startsWith("ডায়াল ") -> {
                val number = command.substringAfter(' ').filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
                if (number.isBlank()) speak("ফোন নম্বরটি আবার বলুন।")
                else {
                    speak("ডায়ালার খুলছি")
                    handler.postDelayed({
                        val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(dial)
                    }, 700)
                }
            }
            c.contains("স্ক্রিন পড়") || c.contains("স্ক্রিন পড়") || c.contains("স্ক্রিনে কি লেখা") || c.contains("স্ক্রিনে কী লেখা") || c.contains("স্ক্রিনে কি লিখা") || c.contains("স্ক্রিনে কী লিখা") || c.contains("কি লেখা আছে") || c.contains("কী লেখা আছে") || c.contains("কি লিখা আছে") || c.contains("কী লিখা আছে") || c.contains("পর্দায় কি আছে") || c.contains("পর্দায় কী আছে") || c.contains("read screen") -> {
                val snapshot = JarvisAccessibilityService.instance?.readVisibleScreen()
                speak(snapshot?.take(3500) ?: "Accessibility চালু নেই অথবা স্ক্রিনের তথ্য পাওয়া যাচ্ছে না।")
            }
            c.contains("স্ক্রল নিচে") || c.contains("নিচে স্ক্রল") || c.contains("নিচে কর") || c.contains("নিচে যাও") || c.contains("আরও নিচে") || c.contains("আরো নিচে") || c.contains("scroll down") || c.contains("scroll lower") -> {
                speak(if (JarvisAccessibilityService.instance?.scrollForward() == true) "নিচে স্ক্রল করেছি।" else "স্ক্রল করা যায়নি।")
            }
            c.contains("স্ক্রল উপরে") || c.contains("উপরে স্ক্রল") || c.contains("উপরে কর") || c.contains("উপরে যাও") || c.contains("আরও উপরে") || c.contains("আরো উপরে") || c.contains("scroll up") || c.contains("scroll higher") -> {
                speak(if (JarvisAccessibilityService.instance?.scrollBackward() == true) "উপরে স্ক্রল করেছি।" else "স্ক্রল করা যায়নি।")
            }
            c == "পেছনে যাও" || c == "পিছনে যাও" || c == "ব্যাক যাও" ||
                c == "ব্যাক" || c == "back" || c == "go back" ||
                c.contains("ব্যাক যাও") || c.contains("পেছনে ফিরে যাও") ||
                c.contains("আগের পেজে যাও") || c.contains("আগের পাতায় যাও") -> {
                speak(if (JarvisAccessibilityService.instance?.goBack() == true) "পেছনে যাচ্ছি।" else "কাজটি করা যায়নি।")
            }
            c == "হোমে যাও" || c == "home" -> {
                speak(if (JarvisAccessibilityService.instance?.goHome() == true) "হোমে যাচ্ছি।" else "কাজটি করা যায়নি।")
            }
            c.startsWith("মেসেজ ") || c.startsWith("message ") || c.startsWith("sms ") ||
                c.contains("এসএমএস খোলো") || c.contains("মেসেজ অ্যাপ খোলো") -> {
                val body = if (c.startsWith("মেসেজ ")) command.removePrefix("মেসেজ ").trim()
                    else if (c.startsWith("message ")) command.removePrefix("message ").trim()
                    else if (c.startsWith("sms ")) command.removePrefix("sms ").trim() else ""
                speak("মেসেজ লেখার অ্যাপ খুলছি। পাঠানোর আগে দেখে নিন।")
                handler.postDelayed({
                    try {
                        val messaging = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        messaging.putExtra("sms_body", body)
                        startActivity(messaging)
                    } catch (_: Exception) {
                        try {
                            val sms = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
                                .putExtra("sms_body", body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(sms)
                        } catch (_: Exception) { speak("SMS অ্যাপ পাওয়া যায়নি।") }
                    }
                }, 700)
            }
            c.contains("টাইমার") || c.contains("timer") -> setTimerFromCommand(command)
            c.contains("অ্যালার্ম") || c.contains("alarm") -> setAlarmFromCommand(command)
            c.contains("সেটিং") || c.contains("settings") -> openSystemPage(android.provider.Settings.ACTION_SETTINGS, "সেটিংস খুলছি")
            c.contains("ওয়াইফাই") || c.contains("ওয়াইফাই") || c.contains("wifi") -> openSystemPage(android.provider.Settings.ACTION_WIFI_SETTINGS, "ওয়াইফাই সেটিংস খুলছি")
            c.contains("ব্লুটুথ") || c.contains("bluetooth") -> openSystemPage(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, "ব্লুটুথ সেটিংস খুলছি")
            isWhatsAppCommand(compact) && extractWhatsAppContact(command).isNotBlank() -> {
                whatsAppFlowActive = true
                openWhatsAppContact(extractWhatsAppContact(command))
            }
            c.contains("ইউটিউব") || c.contains("youtube") -> openApp("com.google.android.youtube", "ইউটিউব")
            isWhatsAppCommand(compact) -> {
                whatsAppFlowActive = true
                openApp("com.whatsapp", "হোয়াটসঅ্যাপ")
                handler.postDelayed({ speak("কার চ্যাট খুলব? নামটি বলুন।") }, 1200)
            }
            c.contains("ফেসবুক") || c.contains("facebook") -> openApp("com.facebook.katana", "ফেসবুক")
            c.contains("ক্রোম") || c.contains("ক্রম") || c.contains("chrome") -> openApp("com.android.chrome", "ক্রোম")
            c.contains("ক্যামেরা") || c.contains("camera") -> openApp("com.android.camera2", "ক্যামেরা")
            c.startsWith("খোলো ") || c.startsWith("open ") || c.startsWith("চালু কর ") -> {
                val name = command.substringAfter(' ').trim()
                openInstalledAppByName(name)
            }
            c.contains("গুগল") || c.contains("google") || c.contains("সার্চ") -> {
                speak("গুগল খুলছি")
                handler.postDelayed({ openUrl("https://www.google.com") }, 700)
            }
            else -> askJarvisAI(command)
        }
    }

    private fun setTimerFromCommand(command: String) {
        val normalized = command
            .replace('০', '0').replace('১', '1').replace('২', '2').replace('৩', '3')
            .replace('৪', '4').replace('৫', '5').replace('৬', '6').replace('৭', '7')
            .replace('৮', '8').replace('৯', '9')
        val match = Regex("(\\d{1,3})\\s*(সেকেন্ড|সেকেন্ডের|মিনিট|মিনিটের|ঘণ্টা|ঘন্টা|hour|hours|min|minutes|sec|seconds)", RegexOption.IGNORE_CASE)
            .find(normalized)
        if (match == null) {
            speak("কত সময়ের টাইমার দেব? যেমন ৫ মিনিট বা ৩০ সেকেন্ড।")
            return
        }
        val amount = match.groupValues[1].toIntOrNull() ?: 0
        val unit = match.groupValues[2].lowercase(Locale.ROOT)
        val seconds = when {
            unit.startsWith("ঘ") || unit.startsWith("hour") -> amount * 3600
            unit.startsWith("ম") || unit.startsWith("min") -> amount * 60
            else -> amount
        }
        if (seconds !in 1..86400) {
            speak("টাইমারের সময় ১ সেকেন্ড থেকে ২৪ ঘণ্টার মধ্যে দিন।")
            return
        }
        val timer = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis Timer")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        speak(amount.toString() + " " + match.groupValues[2] + " টাইমার চালু করছি।")
        handler.postDelayed({
            try { startActivity(timer) } catch (_: Exception) { speak("এই ফোনে টাইমার অ্যাপ পাওয়া যায়নি।") }
        }, 500)
    }

    private fun setAlarmFromCommand(command: String) {
        val match = Regex("(\\d{1,2})[:.](\\d{2})").find(command)
        if (match == null) {
            speak("অ্যালার্মের সময়টি বলুন। যেমন সকাল ৭টা ৩০ মিনিট।")
            return
        }
        val hour = match.groupValues[1].toIntOrNull() ?: return
        val minute = match.groupValues[2].toIntOrNull() ?: return
        if (hour !in 0..23 || minute !in 0..59) {
            speak("সময়টি সঠিক নয়।")
            return
        }
        val alarm = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis Alarm")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        speak("অ্যালার্ম সেট করার স্ক্রিন খুলছি")
        handler.postDelayed({ startActivity(alarm) }, 700)
    }

    private fun openSystemPage(action: String, message: String) {
        speak(message)
        handler.postDelayed({
            try { startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (_: Exception) { speak("সেটিংস খোলা যায়নি।") }
        }, 700)
    }

    private fun isWhatsAppCommand(compact: String): Boolean {
        return compact.contains("whatsapp") ||
            compact.contains("হোয়াটসঅ্যাপ") ||
            compact.contains("হোয়াটসঅ্যাপ") ||
            compact.contains("হোয়াটসঅ্যাপ") ||
            compact.contains("হোয়াটসঅ্যাপ")
    }

    private fun extractWhatsAppContact(command: String): String {
        return command
            .replace(Regex("(?i)whats?\\s*app|হোয়াটস\\s*অ্যাপ|হোয়াটস\\s*অ্যাপ|হোয়াটসঅ্যাপ|হোয়াটসঅ্যাপ"), " ")
            .replace(Regex("খোলো|খুলে দাও|ওপেন করো|open|open chat|চ্যাট করো|চ্যাট খোলো|নাম"), " ")
            .replace(Regex("তাকে.*"), " ")
            .replace(Regex("\\s+"), " ").trim(' ', ',', '।')
    }

    private fun extractMessageToSend(command: String): String {
        val match = Regex("(?i)(?:তাকে|ওকে)?\\s*(.+?)\\s*(?:মেসেজ|message)\\s*(?:সেন্ড কর|পাঠাও|পাঠিয়ে দাও|পাঠিয়ে দাও|send(?: কর)?)$").find(command.trim())
        return match?.groupValues?.getOrNull(1)?.trim()?.trim(' ', ',', '।').orEmpty()
    }

    private fun sendWhatsAppMessage() {
        val accessibility = JarvisAccessibilityService.instance
        val message = pendingWhatsAppMessage
        if (message.isBlank()) {
            speak("মেসেজটি পাওয়া যায়নি। আবার বলুন।")
            awaitingWhatsAppMessage = true
            return
        }
        val entered = accessibility?.enterTextInVisibleField("message", message) == true ||
            accessibility?.enterTextInVisibleField("type a message", message) == true ||
            accessibility?.enterTextInVisibleField("মেসেজ", message) == true ||
            accessibility?.enterTextInVisibleField("", message) == true
        if (!entered) {
            speak("মেসেজ লেখার ঘর খুঁজে পাইনি। WhatsApp চ্যাটে গিয়ে আবার চেষ্টা করুন।")
            return
        }
        handler.postDelayed({
            val sent = accessibility?.clickVisibleText("Send") == true ||
                accessibility?.clickVisibleText("পাঠান") == true ||
                accessibility?.clickVisibleText("সেন্ড") == true
            if (sent) {
                speak("${pendingWhatsAppContact}-কে মেসেজ পাঠানো হয়েছে।")
                pendingWhatsAppMessage = ""
            } else {
                speak("মেসেজ লেখা হয়েছে, কিন্তু পাঠানোর বোতাম খুঁজে পাইনি। WhatsApp-এ দেখে নিজে পাঠান।")
            }
        }, 500)
    }

    private fun openWhatsAppContact(contactName: String) {
        val launch = packageManager.getLaunchIntentForPackage("com.whatsapp")
        if (launch == null) {
            speak("হোয়াটসঅ্যাপ ফোনে পাওয়া যায়নি।")
            return
        }
        speak("$contactName-এর WhatsApp চ্যাট খুঁজছি।")
        handler.postDelayed({
            try {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
                handler.postDelayed({
                    val accessibility = JarvisAccessibilityService.instance
                    val searchOpened = accessibility?.clickVisibleText("Search") == true ||
                        accessibility?.clickVisibleText("সার্চ") == true ||
                        accessibility?.clickVisibleText("খুঁজুন") == true
                    handler.postDelayed({
                        val entered = accessibility?.enterTextInVisibleField("search", contactName) == true ||
                            accessibility?.enterTextInVisibleField("খুঁজুন", contactName) == true ||
                            accessibility?.enterTextInVisibleField("", contactName) == true
                        if (!searchOpened || !entered) {
                            speak("WhatsApp খুলেছি। সার্চে $contactName লিখে চ্যাটটি খুলুন।")
                        } else {
                            handler.postDelayed({
                                val opened = accessibility?.clickVisibleText(contactName) == true
                                if (opened) {
                                    pendingWhatsAppContact = contactName
                                    awaitingWhatsAppMessage = true
                                    speak("$contactName-এর চ্যাট খুলেছি। কী মেসেজ পাঠাবেন?")
                                } else {
                                    speak("$contactName খুঁজেছি। তালিকা থেকে সঠিক চ্যাটে চাপ দিন। তারপর মেসেজ বলুন।")
                                }
                            }, 1000)
                        }
                    }, 500)
                }, 1200)
            } catch (_: Exception) {
                speak("WhatsApp খুলতে সমস্যা হয়েছে।")
            }
        }, 500)
    }

    private fun openApp(packageName: String, label: String) {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch == null) {
            speak("$label অ্যাপটি ফোনে পাওয়া যায়নি।")
            return
        }
        speak("$label খুলছি")
        handler.postDelayed({ launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(launch) }, 700)
    }

    private fun openInstalledAppByName(requestedName: String) {
        val query = requestedName.lowercase(Locale.ROOT).trim()
        val aliases = mapOf(
            "বিকাশ" to listOf("bKash", "বিকাশ"),
            "নগদ" to listOf("Nagad", "নগদ"),
            "ইমো" to listOf("imo"),
            "গ্যালারি" to listOf("Gallery", "Photos", "গ্যালারি"),
            "ক্যালকুলেটর" to listOf("Calculator", "ক্যালকুলেটর"),
            "প্লে স্টোর" to listOf("Play Store", "Google Play")
        )
        val candidates = aliases.entries.firstOrNull { query.contains(it.key) }?.value ?: listOf(requestedName)
        val launchable = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val match = launchable.firstOrNull { info ->
            val label = info.loadLabel(packageManager).toString().lowercase(Locale.ROOT)
            candidates.any { label.contains(it.lowercase(Locale.ROOT)) || it.lowercase(Locale.ROOT).contains(label) }
        }
        if (match == null) {
            speak("$requestedName নামে অ্যাপ খুঁজে পাইনি।")
            return
        }
        val launch = packageManager.getLaunchIntentForPackage(match.activityInfo.packageName)
        if (launch == null) { speak("অ্যাপটি খোলা যাচ্ছে না।"); return }
        speak("${match.loadLabel(packageManager)} খুলছি।")
        handler.postDelayed({ launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(launch) }, 700)
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { speak("লিংক খোলা যায়নি।") }
    }

    private fun askJarvisAI(message: String) {
        if (processingCommand) return
        processingCommand = true
        speak("একটু ভাবছি")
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
                handler.post {
                    processingCommand = false
                    speak(reply)
                }
            } catch (e: Exception) {
                handler.post {
                    processingCommand = false
                    speak("ইন্টারনেট বা AI সার্ভারে সংযোগ নেই। এই কাজটি অফলাইনে করতে পারছি না। সময়, তারিখ, ব্যাটারি, ভলিউম, অ্যাপ খোলা, ডায়ালার এবং অ্যালার্ম অফলাইনে ব্যবহার করতে পারবেন।")
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun applySelectedVoice(): String {
        val gender = getSharedPreferences("jarvis_settings", MODE_PRIVATE)
            .getString("voice_gender", "female") ?: "female"
        val wantedFemale = gender != "male"

        // Google Bengali India voice packs commonly identify Voice I / Voice II
        // with the bnf (female) / bnm (male) voice-name codes.
        val allBengaliVoices = tts.voices
            ?.filter { it.locale.language.equals("bn", ignoreCase = true) }
            .orEmpty()

        fun isFemaleVoice(voice: android.speech.tts.Voice): Boolean {
            val name = voice.name.lowercase(Locale.ROOT)
            val features = voice.features.joinToString(" ").lowercase(Locale.ROOT)
            return name.contains("bnf") ||
                name.contains("female") ||
                features.contains("gender=female") ||
                features.contains("female")
        }

        fun isMaleVoice(voice: android.speech.tts.Voice): Boolean {
            val name = voice.name.lowercase(Locale.ROOT)
            val features = voice.features.joinToString(" ").lowercase(Locale.ROOT)
            return (name.contains("bnm") && !name.contains("bnf")) ||
                (name.contains("male") && !name.contains("female")) ||
                features.contains("gender=male")
        }

        // Prefer Bangla (India), where the user confirmed Voice I is female.
        val indiaVoices = allBengaliVoices.filter {
            it.locale.country.equals("IN", ignoreCase = true) ||
                it.name.lowercase(Locale.ROOT).contains("bn-in")
        }
        val preferredPool = if (indiaVoices.isNotEmpty()) indiaVoices else allBengaliVoices
        val chosen = if (wantedFemale) {
            preferredPool.firstOrNull { isFemaleVoice(it) }
                ?: allBengaliVoices.firstOrNull { isFemaleVoice(it) }
        } else {
            preferredPool.firstOrNull { isMaleVoice(it) }
                ?: allBengaliVoices.firstOrNull { isMaleVoice(it) }
        }

        if (chosen != null) {
            try {
                tts.voice = chosen
                // Avoid pitch-shifting the real installed voice.
                tts.setPitch(1.0f)
                tts.setSpeechRate(0.94f)
                return if (wantedFemale) {
                    "বাংলা (ভারত) মহিলা ভয়েজ চালু করেছি।"
                } else {
                    "বাংলা পুরুষ ভয়েজ চালু করেছি।"
                }
            } catch (_: Exception) {
                // Continue to the safe language fallback below.
            }
        }

        val fallback = allBengaliVoices.firstOrNull()
        if (fallback != null) {
            try { tts.voice = fallback } catch (_: Exception) {}
            tts.setPitch(if (wantedFemale) 1.12f else 0.92f)
            tts.setSpeechRate(0.94f)
        }
        return if (wantedFemale) {
            "ইনস্টল করা বাংলা মহিলা ভয়েজটি শনাক্ত করতে পারিনি। ফোনের TTS ভয়েজ তালিকা থেকে Voice I নির্বাচন করা আছে কি না দেখুন।"
        } else {
            "আলাদা বাংলা পুরুষ ভয়েজ শনাক্ত করতে পারিনি। ইনস্টল করা বাংলা ভয়েজ ব্যবহার করছি।"
        }
    }

    private fun speak(message: String) {
        updateNotification(message)
        if (::tts.isInitialized && ttsReady) {
            tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
        } else {
            pendingSpeech = message
        }
    }

    private fun stopAssistant() {
        active = false
        listening = false
        processingCommand = false
        conversationMode = false
        waitingForWakeWord = true
        waitingForCommand = false
        ttsReady = false
        pendingSpeech = null
        handler.removeCallbacksAndMessages(null)
        recognitionWatchdog?.let { handler.removeCallbacks(it) }
        resetRecognizer()
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale("bn", "BD"))
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale("en", "US"))
            }
            selectedVoiceStatus = applySelectedVoice()
            ttsReady = true
            pendingSpeech?.let {
                pendingSpeech = null
                speak(it)
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the foreground voice assistant alive when the app is swiped away.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        active = false
        processingCommand = false
        conversationMode = false
        handler.removeCallbacksAndMessages(null)
        recognitionWatchdog?.let { handler.removeCallbacks(it) }
        try { recognizer?.destroy() } catch (_: Exception) {}
        if (::tts.isInitialized) tts.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
