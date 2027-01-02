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
import android.provider.ContactsContract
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
        const val ACTION_RESTART_VOICE = "com.mahady.jarvis.RESTART_VOICE"
        private const val CHANNEL_ID = "jarvis_voice_assistant"
        private const val NOTIFICATION_ID = 4101
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var offlineAsr: JarvisBanglaOfflineAsr? = null
    @Volatile private var offlineMode = false
    private var usingOnDeviceRecognizer = false
    // Keep the fallback choice for this service session to avoid retrying a failed on-device engine.
    private var onDeviceRecognizerFailed = false
    private lateinit var tts: TextToSpeech
    private var active = false
    private var waitingForWakeWord = true
    private var waitingForCommand = false
    // After one wake word, accept follow-up commands until a listening timeout.
    private var conversationMode = false
    private var listening = false
    private var recognitionWatchdog: Runnable? = null
    private var processingCommand = false
    private val agentSteps = java.util.ArrayDeque<String>()
    private var agentRuntime: JarvisAgentRuntime? = null
    private var agentPausedForUser = false
    private var ttsReady = false
    private var selectedVoiceStatus = ""
    private var pendingSpeech: String? = null
    private var whatsAppFlowActive = false
    private var awaitingWhatsAppContact = false
    private var awaitingWhatsAppMessage = false
    private var awaitingWhatsAppSendConfirmation = false
    private var pendingWhatsAppContact = ""
    private var pendingWhatsAppMessage = ""
    private var awaitingAlarmTime = false
    private var awaitingClearNotesConfirmation = false
    private var awaitingCallConfirmation = false
    private var awaitingSmsQueueConfirmation = false
    private var pendingSmsQueueName = ""
    private var pendingSmsQueueNumber = ""
    private var pendingSmsQueueBody = ""
    private var pendingCallNumber = ""
    private var pendingCallName = ""
    private val supabasePublishableKey = "sb_publishable_uQoUykHcgOREOLADbFNALw_k7iWbrBH"
    private val jarvisFunctionUrl = "https://kkocmncleozesuvaumoz.supabase.co/functions/v1/jarvis-brain"

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (!active) return
                handler.post {
                    if (agentPausedForUser) {
                        handler.postDelayed({ startListening() }, 600)
                    } else if (agentRuntime != null && !processingCommand) {
                        if (agentRuntime?.state != JarvisAgentRuntime.State.RUNNING) {
                            // The initial plan announcement finishes before the first step starts.
                            runNextAgentStep()
                        } else {
                            // Allow launched apps and accessibility trees to settle before verification.
                            handler.postDelayed({
                                if (!active || agentRuntime == null || agentPausedForUser) return@postDelayed
                                val after = JarvisAccessibilityService.instance?.readVisibleScreen().orEmpty()
                                val verified = agentRuntime?.verifyCurrent(after)
                                if (verified == false) {
                                    agentRuntime?.completeCurrent(false, "স্ক্রিনে প্রত্যাশিত পরিবর্তন দেখা যায়নি")
                                    agentPausedForUser = true
                                    speak("এই ধাপের কাজ স্ক্রিনে নিশ্চিত করতে পারিনি। অ্যাপটি ঠিকমতো হয়েছে কি না দেখুন; চালিয়ে যেতে বলুন চালিয়ে যাও, অথবা থামতে বলুন থামো।")
                                } else {
                                    agentRuntime?.completeCurrent(true, if (verified == true) "স্ক্রিন পরিবর্তন যাচাই হয়েছে" else "স্থানীয় কমান্ড সম্পন্ন হয়েছে")
                                    runNextAgentStep()
                                }
                            }, 1000)
                        }
                    } else if (processingCommand) {
                        processingCommand = false
                        handler.postDelayed({ startListening() }, 600)
                    } else handler.postDelayed({ startListening() }, 600)
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (!active) return
                handler.post {
                    if (agentRuntime != null && !processingCommand) {
                        agentRuntime?.completeCurrent(false, "ভয়েস উত্তর সম্পন্ন হয়নি")
                        agentPausedForUser = true
                        speak("এই ধাপের ফল নিশ্চিত করতে পারিনি। পরের ধাপে যেতে চাইলে বলুন চালিয়ে যাও, বন্ধ করতে চাইলে বলুন থামো।")
                    } else if (processingCommand) {
                        processingCommand = false
                        handler.postDelayed({ startListening() }, 900)
                    } else handler.postDelayed({ startListening() }, 900)
                }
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
        if (intent?.action == ACTION_RESTART_VOICE && active) {
            resetRecognizer()
            offlineAsr?.stop()
            offlineAsr = null
            offlineMode = false
            startVoiceEngine()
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
            startVoiceEngine()
        }
        return START_STICKY
    }

    private fun startVoiceEngine() {
        val enabled = getSharedPreferences("jarvis_settings", MODE_PRIVATE)
            .getBoolean("offline_bangla_enabled", false)
        if (enabled) {
            val manager = JarvisBanglaModelManager(this)
            if (manager.isInstalled) {
                resetRecognizer()
                offlineAsr = JarvisBanglaOfflineAsr(
                    manager.modelDirectory,
                    onFinalText = { words -> handler.post { processWords(words) } },
                    onStatus = { message -> handler.post { updateNotification(message) } },
                    onError = { message ->
                        handler.post {
                            if (active && offlineMode) {
                                offlineMode = false
                                try { offlineAsr?.stop() } catch (_: Exception) {}
                                offlineAsr = null
                                updateNotification("$message — সাধারণ ভয়েসে ফিরে যাচ্ছি")
                                handler.postDelayed({ if (active) startListening() }, 500)
                            }
                        }
                    }
                )
                offlineMode = offlineAsr?.start() == true
                if (offlineMode) {
                    updateNotification("বাংলা Offline Voice চালু — Hey Jarvis বলুন")
                    return
                }
                offlineAsr?.stop()
                offlineAsr = null
                updateNotification("Offline Voice চালু হয়নি — সাধারণ ভয়েসে চেষ্টা করছি")
            } else {
                updateNotification("Offline Model ডাউনলোড হয়নি — সাধারণ ভয়েস চালু")
            }
        }
        offlineMode = false
        startListening()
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
        if (!active || offlineMode || listening || processingCommand) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speak("এই ফোনে ভয়েস রিকগনিশন পাওয়া যাচ্ছে না।")
            return
        }
        try {
            if (recognizer == null) {
                val canUseOnDevice = !onDeviceRecognizerFailed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
                usingOnDeviceRecognizer = canUseOnDevice
                recognizer = if (canUseOnDevice) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(this)
                }.also { sr ->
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
                            // Prefer on-device speech when the phone supports it; if the
                            // installed offline recognizer cannot handle this locale, fall
                            // back to Android's regular recognizer instead of getting stuck.
                            if (usingOnDeviceRecognizer) {
                                usingOnDeviceRecognizer = false
                                onDeviceRecognizerFailed = true
                                resetRecognizer()
                                updateNotification("অফলাইন ভয়েস শনাক্তকরণ পাওয়া যায়নি — সাধারণ ভয়েস ইঞ্জিনে চেষ্টা করছি")
                                if (active) handler.postDelayed({ startListening() }, 700)
                                return
                            }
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

        val wakeWords = listOf(
            "hey jarvis", "hi jarvis", "ok jarvis", "okay jarvis",
            "হেয় জার্ভিস", "হেয় জারভিস", "হেয় সার্ভিস",
            "হায় জার্ভিস", "হায় জারভিস", "হায় সার্ভিস",
            "হাই জার্ভিস", "হাই সার্ভিস",
            "হেই জার্ভিস", "হেই সার্ভিস",
            "হে জার্ভিস", "হে জারভিস", "হে সার্ভিস",
            "এই জার্ভিস", "ওই জার্ভিস",
            "জার্ভিস", "জারভিস", "jarvis"
        )

        // Direct system commands while service is active — no wake word required.
        if (looksLikeDirectCommand(normalized)) {
            waitingForWakeWord = false
            conversationMode = true
            waitingForCommand = false
            updateNotification("কমান্ড: $words")
            handleCommand(stripWakeWords(normalized, wakeWords))
            return
        }

        if (conversationMode && !waitingForWakeWord) {
            updateNotification("পরের কমান্ড: $words")
            waitingForCommand = false
            handleCommand(normalized)
            return
        }

        if (waitingForWakeWord) {
            val wake = wakeWords.firstOrNull { normalized.contains(it) }
            if (wake == null) {
                updateNotification("শুনেছি: $words — কমান্ড বুঝিনি। Hey Jarvis বলে আবার চেষ্টা করুন")
                handler.postDelayed({ startListening() }, 500)
                return
            }
            waitingForWakeWord = false
            conversationMode = true
            val command = stripWakeWords(normalized, wakeWords)
            updateNotification(if (command.isBlank()) "জি, শুনছি..." else "কমান্ড: $command")
            if (command.isNotBlank()) {
                handleCommand(command)
            } else {
                waitingForCommand = true
                speak("জি, বলুন।")
            }
        } else {
            conversationMode = true
            waitingForCommand = false
            updateNotification("কমান্ড: $words")
            handleCommand(normalized)
        }
    }

    private fun stripWakeWords(text: String, wakeWords: List<String>): String {
        var out = text
        for (w in wakeWords.sortedByDescending { it.length }) {
            out = out.replace(w, " ")
        }
        return out.replace(Regex("\\s+"), " ").trim()
    }

    /** Battery, volume, time, open-app, scroll, etc. — run without wake word. */
    private fun looksLikeDirectCommand(c: String): Boolean {
        if (c.isBlank()) return false
        val keys = listOf(
            "টর্চ", "ফ্ল্যাশ", "flashlight", "torch",
            "ব্যাটারি", "battery", "চার্জ",
            "ভলিউম", "volume", "শব্দ বাড়া", "শব্দ বাড়া", "শব্দ কমা",
            "ব্রাইটনেস", "brightness", "উজ্জ্বলতা",
            "সময়", "সময়", "কয়টা", "কতটা বাজে", "time",
            "তারিখ", "আজ কত", "date",
            "টাইমার", "timer", "অ্যালার্ম", "এলার্ম", "এলার্াম", "alarm", "alaram",
            "হোমে", "হোম এ", "home", "ব্যাক", "back",
            "স্ক্রল", "scroll",
            "খোলো", "খুলো", "open",
            "ওয়াইফাই", "wifi", "ব্লুটুথ", "bluetooth",
            "কল কর", "ডায়াল", "call", "এসএমএস", "এস এম এস", "sms",
            "হোয়াটসঅ্যাপ", "whatsapp", "ইউটিউব", "youtube",
            "ফেসবুক", "facebook", "ক্রোম", "chrome",
            "ক্যামেরা", "camera", "গ্যালারি", "gallery",
            "সেটিংস", "settings",
            "স্ক্রিনে", "স্ক্রিন পড়", "স্ক্রিনের বাটন", "স্ক্রিনের অপশন", "স্ক্রিনে কী কী", "read screen", "what’s on screen", "whats on screen",
            "নম্বরের বাটন", "নম্বর বাটন", "number button", "চাপ দাও", "ক্লিক কর", "click", "tap",
            "টাইপ কর", "লিখে দাও", "type ",
            "সাইলেন্ট", "নিঃশব্দ", "silent", "ভাইব্রেট", "vibrate", "রিংগার", "ringer",
            "নেভিগেট", "ম্যাপে", "maps", "navigate", "দিকনির্দেশ",
            "গান চালাও", "play song", "play music",
            "নোটিফিকেশন", "notification", "মনে রাখো", "মনে রেখো", "মনে করিয়ে", "মনে করিয়ে", "রিমাইন্ডার", "remind me", "remember",
            "কাজ যোগ", "কাজের তালিকা", "আমার কাজ", "কাজ শেষ", "to do", "todo", "add task", "list tasks",
            "ক্যালকুলেট", "হিসাব কর", "হিসাব করে", "শতাংশ", "পারসেন্ট", "গুণ", "ভাগ", "সরল সুদ", "simple interest", "ইএমআই", "emi", "পাওয়ার", "powers", "বয়স", "বয়স", "age ", "দিনের পার্থক্য", "date difference", "শব্দ গণনা কর", "word count", "পরিকল্পনা করে করো", "একাধিক কাজ করো", "plan and do"
        )
        return keys.any { c.contains(it) }
    }

    private fun handleCommand(raw: String) {
        val command = raw.trim()
        val c = command.lowercase(Locale.ROOT)
        val compact = c.replace(Regex("[\\s\\u200B]+"), "")

        if (agentPausedForUser) {
            when {
                hasAny(c, "চালিয়ে যাও", "চালিয়ে যাও", "চালু রাখো", "continue", "চালিয়ে", "চালিয়ে") -> {
                    agentRuntime?.skipCurrent()
                    agentPausedForUser = false
                    runNextAgentStep()
                }
                hasAny(c, "থামো", "বন্ধ কর", "বাতিল", "cancel", "stop") -> {
                    agentSteps.clear()
                    agentRuntime?.stop()
                    agentRuntime = null
                    agentPausedForUser = false
                    speak("Agent Mode থামিয়ে দিয়েছি।")
                }
                else -> speak("এই ধাপের ফল নিশ্চিত করতে পারিনি। চালিয়ে যেতে বলুন চালিয়ে যাও, অথবা থামতে বলুন থামো।")
            }
            return
        }

        if (!awaitingClearNotesConfirmation && !awaitingCallConfirmation && !awaitingAlarmTime &&
            !awaitingWhatsAppContact && !awaitingWhatsAppMessage && !awaitingWhatsAppSendConfirmation) {
            val plan = JarvisAgentPlanner.create(command)
            if (plan != null) {
                if (plan.steps.isEmpty()) speak(plan.explanation)
                else {
                    val runtime = JarvisAgentRuntime.create(command, plan.steps)
                    if (runtime == null) {
                        speak("নিরাপদ Agent পরিকল্পনা তৈরি করা যায়নি।")
                        return
                    }
                    agentRuntime?.stop()
                    agentRuntime = runtime
                    agentSteps.clear()
                    plan.steps.forEach { agentSteps.addLast(it) }
                    processingCommand = false
                    speak(plan.explanation + " Agent Mode চালু। প্রতিটি ধাপ ধারাবাহিকভাবে চালাব।")
                }
                return
            }
        }

        if (awaitingClearNotesConfirmation) {
            if (hasAny(c, "হ্যাঁ", "হ্যা", "yes", "মুছে ফেল", "ঠিক আছে")) {
                awaitingClearNotesConfirmation = false
                speak(if (JarvisLocalStore.clearNotes(this)) "সব সংরক্ষিত নোট মুছে দিয়েছি।" else "নোট মুছতে সমস্যা হয়েছে।")
            } else if (hasAny(c, "না", "বাতিল", "cancel", "থামো")) {
                awaitingClearNotesConfirmation = false
                speak("নোট মুছিনি।")
            } else {
                speak("সব নোট মুছতে হ্যাঁ বলুন, রাখতে চাইলে না বলুন।")
            }
            return
        }

        if (awaitingCallConfirmation) {
            if (hasAny(c, "হ্যাঁ", "হ্যা", "yes", "ঠিক আছে", "ডায়াল কর", "খোলো")) {
                awaitingCallConfirmation = false
                val number = pendingCallNumber
                val name = pendingCallName
                pendingCallNumber = ""; pendingCallName = ""
                speak("$name-এর নম্বর ডায়ালারে খুলছি। কল করতে সবুজ বাটনে চাপ দিন।")
                handler.postDelayed({
                    try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    catch (_: Exception) { speak("ডায়ালার খোলা যায়নি।") }
                }, 600)
            } else if (hasAny(c, "না", "বাতিল", "বাদ", "cancel", "থামো")) {
                awaitingCallConfirmation = false; pendingCallNumber = ""; pendingCallName = ""
                speak("কল করা বাতিল করেছি।")
            } else speak("ডায়ালার খুলতে হ্যাঁ বলুন, বাতিল করতে না বলুন।")
            return
        }

        if (awaitingSmsQueueConfirmation) {
            if (hasAny(c, "হ্যাঁ", "হ্যা", "yes", "ঠিক আছে", "পাঠাও", "জমা রাখো")) {
                awaitingSmsQueueConfirmation = false
                val saved = JarvisSmsQueue.enqueue(this, pendingSmsQueueName, pendingSmsQueueNumber, pendingSmsQueueBody)
                pendingSmsQueueName = ""; pendingSmsQueueNumber = ""; pendingSmsQueueBody = ""
                if (saved) {
                    JarvisSmsQueue.schedule(this)
                    speak("SMS অনুমোদনসহ Queue-তে রেখেছি। নেটওয়ার্ক থাকলে পাঠানোর চেষ্টা করব। পাঠানো হয়েছে কি না Queue-তে অবস্থা দেখুন।")
                } else speak("SMS Queue-তে সংরক্ষণ করা যায়নি।")
            } else if (hasAny(c, "না", "বাতিল", "বাদ", "cancel", "থামো")) {
                awaitingSmsQueueConfirmation = false
                pendingSmsQueueName = ""; pendingSmsQueueNumber = ""; pendingSmsQueueBody = ""
                speak("SMS Queue-তে রাখা বাতিল করেছি।")
            } else speak("SMS Queue-তে রাখতে হলে হ্যাঁ বলুন, বাতিল করতে না বলুন।")
            return
        }

        if (awaitingAlarmTime) {
            if (hasAny(c, "না", "বাতিল", "বাদ", "cancel", "থামো")) {
                awaitingAlarmTime = false
                speak("অ্যালার্ম সেট করা বাতিল করেছি।")
            } else {
                awaitingAlarmTime = false
                setAlarmFromCommand(command)
            }
            return
        }

        if (awaitingWhatsAppContact) {
            val reply = c.trim().trimEnd('।', '.', '!')
            if (reply in listOf("না", "নাহ", "বাতিল", "বাদ", "cancel", "stop", "থামো")) {
                awaitingWhatsAppContact = false
                whatsAppFlowActive = false
                pendingWhatsAppContact = ""
                pendingWhatsAppMessage = ""
                speak("ঠিক আছে, WhatsApp মেসেজের কাজ বাতিল করেছি।")
            } else if (reply in listOf("হ্যাঁ", "হ্যা", "yes", "হুম")) {
                speak("কার চ্যাট খুলব? ব্যক্তির নামটি বলুন।")
            } else if (reply.isBlank()) {
                speak("নামটি আবার বলুন, অথবা বাতিল করতে না বলুন।")
            } else {
                awaitingWhatsAppContact = false
                openWhatsAppContact(command)
            }
            return
        }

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

        // Combined WhatsApp request: "WhatsApp খুলে Happy-কে SMS কর তুমি কেমন আছো"
        if (handleCombinedWhatsAppRequest(command)) return
        if (handleCombinedSmsRequest(command)) return

        val directMessageRequest = extractMessageToSend(command)
        if (directMessageRequest.isNotBlank() && pendingWhatsAppContact.isNotBlank()) {
            pendingWhatsAppMessage = directMessageRequest
            awaitingWhatsAppSendConfirmation = true
            speak("আপনি ${pendingWhatsAppContact}-কে পাঠাতে চাচ্ছেন: $directMessageRequest । পাঠাবো?")
            return
        }

        // Offline calculations are handled locally before cloud AI.
        JarvisOfflinePowers.answer(command)?.let {
            speak(it)
            return
        }

        // ---------- Improved intent router ----------
        // 1) Strong system intents first (phone control)
        // 2) App open / messaging
        // 3) Only then fall back to cloud AI for questions/chat
        when {
            // ---- Flashlight / torch (offline) ----
            hasAny(c, "টর্চ চালু", "ফ্ল্যাশলাইট চালু", "ফ্ল্যাশ লাইট চালু", "লাইট জ্বালাও", "টর্চ অন", "flashlight on", "torch on", "turn on flashlight") -> {
                setFlashlight(true)
            }
            hasAny(c, "টর্চ বন্ধ", "ফ্ল্যাশলাইট বন্ধ", "ফ্ল্যাশ লাইট বন্ধ", "লাইট নেভাও", "টর্চ অফ", "flashlight off", "torch off", "turn off flashlight") -> {
                setFlashlight(false)
            }
            hasAny(c, "টর্চ", "ফ্ল্যাশলাইট", "ফ্ল্যাশ লাইট", "flashlight", "torch") -> {
                speak("টর্চ চালু করতে বলুন টর্চ চালু, বন্ধ করতে বলুন টর্চ বন্ধ।")
            }

            // ---- Time / Date ----
            hasAny(c, "এখন কয়টা", "এখন কতটা", "সময় কত", "সময় কত", "কয়টা বাজে", "কতটা বাজে", "time now", "what time") ||
                (hasAny(c, "সময়", "সময়", "time") && !hasAny(c, "টাইমার", "timer", "অ্যালার্ম", "alarm")) -> {
                val now = java.text.SimpleDateFormat("hh:mm a", Locale("bn", "BD")).format(java.util.Date())
                speak("এখন সময় $now")
            }
            hasAny(c, "তারিখ", "আজ কত", "আজকের তারিখ", "date today", "what date", "আজ কোন দিন") -> {
                val today = java.text.SimpleDateFormat("EEEE, dd MMMM yyyy", Locale("bn", "BD")).format(java.util.Date())
                speak("আজ $today")
            }

            // ---- Battery ----
            hasAny(c, "ব্যাটারি", "battery", "চার্জ কত", "চার্জ কতটুকু", "ব্যাটারি কত") -> {
                val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
                val percent = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
                val plugged = battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
                speak(
                    if (percent >= 0) "ব্যাটারি $percent শতাংশ" + if (plugged != 0) ", চার্জ হচ্ছে।" else "।"
                    else "ব্যাটারির তথ্য পাওয়া যায়নি।"
                )
            }

            // ---- Volume set to N% ----
            Regex("(?:ভলিউম|volume|শব্দ)\\s*[০-৯0-9]{1,3}").containsMatchIn(c) ||
                Regex("(?:ভলিউম|volume|শব্দ).{0,12}(?:শতাংশ|percent|%)").containsMatchIn(c) -> {
                val digits = bnDigitsToAscii(c)
                val percent = Regex("[0-9]{1,3}").find(digits)?.value?.toIntOrNull() ?: -1
                if (percent !in 0..100) speak("ভলিউম ০ থেকে ১০০ শতাংশের মধ্যে বলুন।")
                else {
                    val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max * percent / 100f).toInt(), AudioManager.FLAG_SHOW_UI)
                    speak("ভলিউম $percent শতাংশ করেছি।")
                }
            }
            // Volume up / down / mute
            hasAny(c, "ভলিউম বাড়াও", "ভলিউম বাড়াও", "শব্দ বাড়াও", "শব্দ বাড়াও", "volume up", "আরও জোরে", "আরো জোরে") -> {
                val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                speak("ভলিউম বাড়িয়েছি।")
            }
            hasAny(c, "ভলিউম কমাও", "শব্দ কমাও", "volume down", "আরও আস্তে", "আরো আস্তে", "শব্দ কম") -> {
                val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                speak("ভলিউম কমিয়েছি।")
            }
            hasAny(c, "মিউট", "mute", "নিঃশব্দ", "সাইলেন্ট", "শব্দ বন্ধ") -> {
                val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                speak("শব্দ মিউট করেছি।")
            }
            hasAny(c, "আনমিউট", "unmute", "শব্দ চালু") -> {
                val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                speak("শব্দ চালু করেছি।")
            }

            // ---- Brightness: direct percentage control when the user grants special access ----
            Regex("(?:ব্রাইটনেস|brightness|উজ্জ্বলতা)\\s*[০-৯0-9]{1,3}").containsMatchIn(c) ||
                Regex("(?:ব্রাইটনেস|brightness|উজ্জ্বলতা).{0,12}(?:শতাংশ|percent|%)").containsMatchIn(c) -> {
                val percent = Regex("[0-9]{1,3}").find(bnDigitsToAscii(c))?.value?.toIntOrNull() ?: -1
                if (percent !in 1..100) {
                    speak("ব্রাইটনেস ১ থেকে ১০০ শতাংশের মধ্যে বলুন।")
                } else if (!android.provider.Settings.System.canWrite(this)) {
                    speak("স্ক্রিনের উজ্জ্বলতা নিয়ন্ত্রণের অনুমতি দিন।")
                    handler.postDelayed({
                        try {
                            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                            openSystemPage(android.provider.Settings.ACTION_DISPLAY_SETTINGS, "ডিসপ্লে সেটিংস খুলছি।")
                        }
                    }, 700)
                } else {
                    val value = (percent * 255 / 100).coerceIn(1, 255)
                    val changed = try {
                        android.provider.Settings.System.putInt(contentResolver,
                            android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                            android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) &&
                        android.provider.Settings.System.putInt(contentResolver,
                            android.provider.Settings.System.SCREEN_BRIGHTNESS, value)
                    } catch (_: Exception) { false }
                    speak(if (changed) "স্ক্রিনের ব্রাইটনেস $percent শতাংশ করেছি।" else "ব্রাইটনেস পরিবর্তন করা যায়নি।")
                }
            }
            hasAny(c, "ব্রাইটনেস", "brightness", "উজ্জ্বলতা", "স্ক্রিন উজ্জ্বল") -> {
                openSystemPage(android.provider.Settings.ACTION_DISPLAY_SETTINGS, "ডিসপ্লে সেটিংস খুলছি।")
            }

            // ---- Smart Calling ----
            hasAny(c, "কল কর", "কল দাও", "ফোন কর", "ডায়াল", "dial", "call ") || c.startsWith("কল ") || c.startsWith("call ") -> {
                val number = Regex("[+0-9]{3,}").find(bnDigitsToAscii(command))?.value
                if (number != null) {
                    pendingCallNumber = number; pendingCallName = "এই নম্বর"
                    awaitingCallConfirmation = true
                    speak("$number নম্বরে ডায়ালার খুলব? হ্যাঁ বলুন।")
                } else {
                    val name = command.lowercase(Locale.ROOT)
                        .replace(Regex("কল কর|কল দাও|ফোন কর|ডায়াল কর|call|dial"), " ")
                        .replace(Regex("\\s+"), " ").trim()
                    if (name.isBlank()) speak("কাকে কল করব? নাম বলুন।") else findContactForCall(name)
                }
            }

            // ---- Scroll / Back / Home (Accessibility) ----
            hasAny(c, "স্ক্রল নিচে", "নিচে স্ক্রল", "নিচে কর", "নিচে যাও", "আরও নিচে", "আরো নিচে", "scroll down", "scroll lower") -> {
                speak(if (JarvisAccessibilityService.instance?.scrollForward() == true) "নিচে স্ক্রল করেছি।" else "স্ক্রল করা যায়নি। Accessibility চালু আছে কি না দেখুন।")
            }
            hasAny(c, "স্ক্রল উপরে", "উপরে স্ক্রল", "উপরে কর", "উপরে যাও", "আরও উপরে", "আরো উপরে", "scroll up", "scroll higher") -> {
                speak(if (JarvisAccessibilityService.instance?.scrollBackward() == true) "উপরে স্ক্রল করেছি।" else "স্ক্রল করা যায়নি। Accessibility চালু আছে কি না দেখুন।")
            }
            hasAny(c, "পেছনে যাও", "পিছনে যাও", "ব্যাক যাও", "go back") || c == "ব্যাক" || c == "back" ||
                hasAny(c, "আগের পেজে", "আগের পাতায়") -> {
                speak(if (JarvisAccessibilityService.instance?.goBack() == true) "পেছনে যাচ্ছি।" else "কাজটি করা যায়নি।")
            }
            c == "হোমে যাও" || c == "home" || hasAny(c, "হোমে যাও", "হোম স্ক্রিন", "go home") -> {
                speak(if (JarvisAccessibilityService.instance?.goHome() == true) "হোমে যাচ্ছি।" else "কাজটি করা যায়নি।")
            }

            // ---- Numbered screen map and guarded control ----
            hasAny(c, "স্ক্রিনের বাটন", "স্ক্রিনের অপশন", "স্ক্রিনে কী কী", "show screen buttons", "list screen options") -> {
                val accessibility = JarvisAccessibilityService.instance
                if (accessibility == null) {
                    speak("স্ক্রিন বুঝতে Accessibility চালু করুন।")
                } else {
                    val map = accessibility.describeVisibleElements(35)
                    speak("স্ক্রিনের উপাদানগুলো নম্বরসহ দিচ্ছি। " + map.replace("\n", "। ").take(650))
                }
            }
            hasAny(c, "নম্বরের বাটন", "নম্বর বাটনে", "নম্বর বাটন", "number button") -> {
                val index = Regex("[0-9]+").find(bnDigitsToAscii(c))?.value?.toIntOrNull()
                if (index == null) {
                    speak("কোন নম্বরের বাটনে চাপ দেবেন? আগে স্ক্রিনের বাটন দেখুন।")
                } else {
                    val ok = JarvisAccessibilityService.instance?.clickVisibleIndex(index) == true
                    speak(if (ok) "$index নম্বরের উপাদানে চাপ দিয়েছি।" else
                        "ওই উপাদানটি চাপা যায়নি। সংবেদনশীল Send, Delete, Payment, OTP বা Password কাজের জন্য নিজে স্ক্রিনে চাপ দিন।")
                }
            }

            // ---- Screen read / click / type (Accessibility) ----
            hasAny(c, "স্ক্রিনে কী", "স্ক্রিনে কি", "স্ক্রিন পড়", "স্ক্রিন পড়", "পর্দায় কী", "read screen", "what is on screen", "whats on the screen", "what's on the screen") -> {
                val accessibility = JarvisAccessibilityService.instance
                if (accessibility == null) {
                    speak("স্ক্রিন পড়তে Accessibility চালু করুন।")
                } else {
                    val snapshot = accessibility.readVisibleScreen()
                    val short = snapshot.lines().take(12).joinToString("। ").take(400)
                    speak(if (short.isBlank()) "স্ক্রিনে পড়ার মতো কিছু পাইনি।" else "স্ক্রিনে আছে: $short")
                }
            }
            hasAny(c, "চাপ দাও", "ক্লিক কর", "ক্লিক করো", "টাচ কর", "click ", "tap ") -> {
                val target = command
                    .replace(Regex("(?i)চাপ দাও|ক্লিক করো|ক্লিক কর|টাচ কর|click|tap"), " ")
                    .replace(Regex("\\s+"), " ").trim()
                if (target.isBlank()) {
                    speak("কোন বাটনে চাপ দেব? নাম বলুন।")
                } else {
                    val ok = JarvisAccessibilityService.instance?.clickVisibleText(target) == true
                    speak(if (ok) "“$target” এ চাপ দিয়েছি।" else "“$target” খুঁজে পাইনি। Accessibility চালু আছে কি না দেখুন।")
                }
            }
            hasAny(c, "টাইপ কর", "লিখে দাও", "লিখে দে", "type ") -> {
                val typed = command
                    .replace(Regex("(?i)টাইপ করো|টাইপ কর|লিখে দাও|লিখে দে|type"), " ")
                    .replace(Regex("\\s+"), " ").trim()
                if (typed.isBlank()) {
                    speak("কী লিখব?")
                } else {
                    val ok = JarvisAccessibilityService.instance?.enterTextInVisibleField("", typed) == true
                    speak(if (ok) "লেখা হয়েছে।" else "লেখার ঘর পাইনি। ইনপুট বক্সে কার্সর রেখে আবার বলুন।")
                }
            }

            // ---- Ringer / silent / vibrate ----
            hasAny(c, "সাইলেন্ট মোড", "নিঃশব্দ মোড", "সাইলেন্ট কর", "নিঃশব্দ কর", "silent mode", "put on silent", "phone on silent") -> {
                setRingerMode(android.media.AudioManager.RINGER_MODE_SILENT, "ফোন সাইলেন্ট করেছি।")
            }
            hasAny(c, "ভাইব্রেট মোড", "ভাইব্রেশন মোড", "ভাইব্রেট কর", "vibrate mode", "vibration mode") -> {
                setRingerMode(android.media.AudioManager.RINGER_MODE_VIBRATE, "ভাইব্রেট মোডে রেখেছি।")
            }
            hasAny(c, "রিংগার মোড", "সাউন্ড মোড", "শব্দ মোড", "normal mode", "ringer on", "sound on") -> {
                setRingerMode(android.media.AudioManager.RINGER_MODE_NORMAL, "রিংগার মোড চালু করেছি।")
            }

            // ---- Maps / navigation ----
            hasAny(c, "নেভিগেট", "দিকনির্দেশ", "ম্যাপে দেখাও", "ম্যাপে নিয়ে যাও", "navigate to", "directions to", "take me to") -> {
                val place = command
                    .replace(Regex("(?i)নেভিগেট করো|নেভিগেট কর|নেভিগেট|দিকনির্দেশ দাও|দিকনির্দেশ|ম্যাপে দেখাও|ম্যাপে নিয়ে যাও|navigate to|directions to|take me to|maps?"), " ")
                    .replace(Regex("\\s+"), " ").trim()
                if (place.isBlank()) {
                    speak("কোথায় যাবেন? জায়গার নাম বলুন।")
                } else {
                    openMapsNavigation(place)
                }
            }

            // ---- YouTube / music search ----
            hasAny(c, "গান চালাও", "গান বাজাও", "play song", "play music", "ইউটিউবে চালাও", "youtube play") -> {
                val q = command
                    .replace(Regex("(?i)গান চালাও|গান বাজাও|প্লে করো|play song|play music|ইউটিউবে চালাও|youtube play|play"), " ")
                    .replace(Regex("\\s+"), " ").trim()
                if (q.isBlank()) {
                    openAppByCandidates(listOf("com.google.android.youtube"), "YouTube")
                } else {
                    speak("$q খুঁজে চালাচ্ছি।")
                    handler.postDelayed({
                        try {
                            val yt = Intent(Intent.ACTION_SEARCH)
                                .setPackage("com.google.android.youtube")
                                .putExtra("query", q)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(yt)
                        } catch (_: Exception) {
                            openUrl("https://www.youtube.com/results?search_query=" + Uri.encode(q))
                        }
                    }, 600)
                }
            }

            // ---- SMS ----
            c.startsWith("মেসেজ ") || c.startsWith("message ") || c.startsWith("sms ") ||
                hasAny(c, "এসএমএস খোলো", "মেসেজ অ্যাপ খোলো", "sms খোলো") -> {
                val body = when {
                    c.startsWith("মেসেজ ") -> command.removePrefix("মেসেজ ").trim()
                    c.startsWith("message ") -> command.removePrefix("message ").trim()
                    c.startsWith("sms ") -> command.removePrefix("sms ").trim()
                    else -> ""
                }
                speak("মেসেজ লেখার অ্যাপ খুলছি। পাঠানোর আগে দেখে নিন।")
                handler.postDelayed({
                    try {
                        val messaging = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (body.isNotBlank()) messaging.putExtra("sms_body", body)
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

            // ---- Private notes and local reminders ----
            hasAny(c, "কি মনে রেখেছ", "কী মনে রেখেছ", "মনে রাখা কথা", "আমার নোট", "show my notes", "list notes") -> {
                val notes = JarvisLocalStore.listNotes(this)
                speak(if (notes.isEmpty()) "এখনো কোনো নোট সংরক্ষণ করা হয়নি।" else
                    "তোমার সংরক্ষিত নোট: " + notes.takeLast(8).joinToString("। "))
            }
            hasAny(c, "সব নোট মুছে", "সব মনে রাখা মুছে", "সব ভুলে যাও", "clear all notes", "forget all notes") -> {
                awaitingClearNotesConfirmation = true
                speak("সব সংরক্ষিত নোট মুছে ফেলব? নিশ্চিত হলে হ্যাঁ বলুন, বাতিল করতে না বলুন।")
            }
            hasAny(c, "মনে রাখো", "মনে রেখো", "এটা মনে রাখ", "remember that", "remember this") -> {
                val note = command.replace(Regex("(?i)মনে রাখো|মনে রেখো|এটা মনে রাখ|remember that|remember this"), "")
                    .trim().trimStart(':', ',', ' ')
                if (note.isBlank()) speak("কোন কথাটি মনে রাখব বলুন।")
                else speak(if (JarvisLocalStore.addNote(this, note)) "ঠিক আছে, কথাটি ফোনে ব্যক্তিগত নোট হিসেবে রেখেছি।"
                    else "নোট সংরক্ষণ করা যায়নি।")
            }
            hasAny(c, "মনে করিয়ে", "মনে করিয়ে", "রিমাইন্ডার", "remind me", "reminder") -> {
                createLocalReminder(command)
            }

            // ---- Offline task manager (AntiGem-inspired, app-private) ----
            hasAny(c, "আমার কাজ কী", "আমার কাজ কি", "কাজের তালিকা", "কী কী কাজ আছে", "কি কি কাজ আছে", "to do list", "todo list", "list tasks", "show tasks") -> {
                val tasks = JarvisTaskStore.list(this)
                speak(if (tasks.isEmpty()) "এখন কোনো অসম্পন্ন কাজ নেই। নতুন কাজ যোগ করতে বলুন: কাজ যোগ করো ..." else
                    "তোমার অসম্পন্ন কাজ: " + tasks.take(8).mapIndexed { i, task -> "${i + 1}. ${task.title}" }.joinToString("। "))
            }
            hasAny(c, "কাজ শেষ", "একটা কাজ সম্পন্ন", "পরের কাজ সম্পন্ন", "complete next task", "finish a task") -> {
                val done = JarvisTaskStore.completeNext(this)
                speak(if (done == null) "কোনো অসম্পন্ন কাজ নেই, অথবা কাজটি সংরক্ষণ করা যায়নি।" else "কাজটি সম্পন্ন হিসেবে চিহ্নিত করেছি: $done")
            }
            hasAny(c, "সম্পন্ন কাজ মুছে", "শেষ কাজগুলো মুছে", "clear completed tasks", "delete completed tasks") -> {
                val removed = JarvisTaskStore.clearCompleted(this)
                speak(if (removed == 0) "মুছে ফেলার মতো সম্পন্ন কাজ নেই।" else "${removed}টি সম্পন্ন কাজের রেকর্ড মুছে দিয়েছি।")
            }
            hasAny(c, "কাজ যোগ", "নতুন কাজ", "add task", "create task", "remind task") -> {
                val task = command.replace(Regex("(?i)কাজ যোগ করো?|নতুন কাজ যোগ করো?|নতুন কাজ|add task|create task|remind task"), "")
                    .trim().trimStart(':', ',', ' ')
                if (task.isBlank()) speak("কোন কাজটি তালিকায় রাখব?") else
                    speak(if (JarvisTaskStore.add(this, task)) "কাজের তালিকায় যোগ করেছি: $task" else "কাজটি সংরক্ষণ করা যায়নি।")
            }

            // ---- Opt-in notification briefing (kept on-device) ----
            hasAny(c, "নোটিফিকেশন পড়", "নোটিফিকেশন পড়", "নোটিফিকেশন দেখ", "কি নোটিফিকেশন", "কী নোটিফিকেশন", "read notifications", "read notification", "notification summary") -> {
                readRecentNotifications()
            }

            // ---- Timer / Alarm ----
            hasAny(c, "টাইমার", "timer") -> setTimerFromCommand(command)
            hasAny(c, "অ্যালার্ম", "এলার্ম", "এলার্াম", "অ্যালারাম", "alarm", "alaram") -> setAlarmFromCommand(command)

            // ---- System settings pages ----
            hasAny(c, "সেটিংস খোলো", "সেটিং খোলো", "settings open", "open settings") ||
                (hasAny(c, "সেটিং", "settings") && hasAny(c, "খোলো", "খুলো", "open", "চালু")) -> {
                openSystemPage(android.provider.Settings.ACTION_SETTINGS, "সেটিংস খুলছি")
            }
            hasAny(c, "ওয়াইফাই", "ওয়াইফাই", "wifi", "ওয়াই-ফাই") -> {
                openSystemPage(android.provider.Settings.ACTION_WIFI_SETTINGS, "ওয়াইফাই সেটিংস খুলছি")
            }
            hasAny(c, "ব্লুটুথ", "bluetooth") -> {
                openSystemPage(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, "ব্লুটুথ সেটিংস খুলছি")
            }
            hasAny(c, "মোবাইল ডাটা", "মোবাইল ডেটা", "mobile data", "নেটওয়ার্ক সেটিং") -> {
                openSystemPage(android.provider.Settings.ACTION_DATA_ROAMING_SETTINGS, "মোবাইল ডাটা সেটিংস খুলছি")
            }
            hasAny(c, "এয়ারপ্লেন", "airplane", "ফ্লাইট মোড") -> {
                openSystemPage(android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS, "এয়ারপ্লেন মোড সেটিংস খুলছি")
            }

            // ---- WhatsApp ----
            isWhatsAppCommand(compact) && extractWhatsAppContact(command).isNotBlank() -> {
                whatsAppFlowActive = true
                openWhatsAppContact(extractWhatsAppContact(command))
            }
            isWhatsAppCommand(compact) -> {
                whatsAppFlowActive = true
                openApp("com.whatsapp", "হোয়াটসঅ্যাপ")
                awaitingWhatsAppContact = true
                handler.postDelayed({ speak("কার চ্যাট খুলব? নামটি বলুন। বাতিল করতে না বলুন।") }, 1200)
            }

            // ---- Known apps ----
            hasAny(c, "ইউটিউব", "youtube") -> openApp("com.google.android.youtube", "ইউটিউব")
            hasAny(c, "ফেসবুক", "facebook") -> openApp("com.facebook.katana", "ফেসবুক")
            hasAny(c, "ক্রোম", "ক্রম", "chrome") -> openApp("com.android.chrome", "ক্রোম")
            hasAny(c, "ক্যামেরা", "camera", "ছবি তোল") -> openAppByCandidates(
                listOf("com.android.camera2", "com.android.camera", "com.sec.android.app.camera", "com.google.android.GoogleCamera"),
                "ক্যামেরা"
            )
            hasAny(c, "গ্যালারি", "gallery", "ফটো") -> openAppByCandidates(
                listOf("com.google.android.apps.photos", "com.sec.android.gallery3d", "com.miui.gallery"),
                "গ্যালারি"
            )
            hasAny(c, "প্লে স্টোর", "play store", "প্লেস্টোর") -> openApp("com.android.vending", "প্লে স্টোর")

            // ---- Generic open app ----
            c.startsWith("খোলো ") || c.startsWith("খুলো ") || c.startsWith("open ") ||
                c.startsWith("চালু কর ") || c.startsWith("অ্যাপ খোলো ") ||
                c.startsWith("অ্যাপ চালু ") ||
                (c.startsWith("অ্যাপ ") && (c.endsWith(" খোলো") || c.endsWith(" খুলে দাও"))) -> {
                val name = command
                    .replace(Regex("(?i)^\\s*(?:অ্যাপ\\s+)?(?:খোলো|খুলো|open|চালু কর)\\s*"), "")
                    .replace(Regex("(?i)^\\s*অ্যাপ\\s+"), "")
                    .replace(Regex("(?i)\\s+(?:খোলো|খুলো|খুলে দাও)$"), "")
                    .trim()
                if (name.isBlank()) speak("কোন অ্যাপ খুলব?") else openInstalledAppByName(name)
            }

            // ---- Web search (only when clearly a search intent) ----
            hasAny(c, "গুগলে সার্চ", "গুগল সার্চ", "search google", "সার্চ কর") ||
                (hasAny(c, "সার্চ") && !hasAny(c, "research", "রিসার্চ")) -> {
                val q = command
                    .replace(Regex("(?i)গুগলে?\\s*সার্চ(?:\\s*কর)?|search\\s*google|সার্চ\\s*কর"), " ")
                    .replace(Regex("\\s+"), " ").trim()
                if (q.isBlank()) {
                    speak("গুগল খুলছি")
                    handler.postDelayed({ openUrl("https://www.google.com") }, 700)
                } else {
                    speak("সার্চ করছি: $q")
                    handler.postDelayed({
                        openUrl("https://www.google.com/search?q=" + java.net.URLEncoder.encode(q, "UTF-8"))
                    }, 700)
                }
            }

            // ---- Stop / cancel conversation ----
            hasAny(c, "থামো", "বন্ধ কর", "stop listening", "quiet", "চুপ থাক") && c.length < 20 -> {
                conversationMode = false
                waitingForWakeWord = true
                waitingForCommand = false
                speak("ঠিক আছে, থেমে গেলাম। আবার প্রয়োজন হলে Hey Jarvis বলুন।")
            }

            // ---- Fallback: cloud AI for questions / general chat ----
            else -> {
                // If the phrase looks like a strong phone-control request we failed to parse,
                // tell the user clearly instead of inventing an AI answer.
                if (looksLikeFailedSystemCommand(c)) {
                    speak("এই কাজটা এখনো সিস্টেম কমান্ড হিসেবে যোগ করা হয়নি। আরেকভাবে বলুন, অথবা আমাকে প্রশ্ন করুন।")
                } else {
                    askJarvisAI(command)
                }
            }
        }
    }

    private fun runNextAgentStep() {
        if (!active) {
            agentSteps.clear()
            agentRuntime?.stop()
            agentRuntime = null
            processingCommand = false
            return
        }
        val runtime = agentRuntime
        if (runtime == null || agentSteps.isEmpty()) {
            agentSteps.clear()
            agentRuntime = null
            processingCommand = false
            speak("পরিকল্পনার ধাপগুলো শেষ হয়েছে। অ্যাপের ফলাফল একবার দেখে নিন।")
            return
        }
        val command = agentSteps.removeFirst()
        val screen = JarvisAccessibilityService.instance?.readVisibleScreen().orEmpty()
        val step = runtime.beginStep(command, screen)
        if (step == null) {
            agentRuntime = null
            agentSteps.clear()
            processingCommand = false
            speak("Agent Mode থামানো হয়েছে।")
            return
        }
        runtime.observe(screen)
        updateNotification("Jarvis Agent: ধাপ ${step.index} — ${step.command}")
        if (JarvisAccessibilityService.instance == null &&
            listOf("খোলো ", "খুলো ", "open ", "চালু কর ", "চাপ দাও", "ক্লিক কর", "টাচ কর",
                "টাইপ কর", "লিখে দাও", "স্ক্রল", "scroll ", "পেছনে যাও", "ব্যাক যাও", "go back",
                "হোমে যাও", "go home").any { step.command.lowercase().contains(it) }) {
            runtime.completeCurrent(false, "Accessibility Service চালু নেই")
            agentPausedForUser = true
            speak("ফোন কন্ট্রোলের Accessibility অনুমতি চালু নেই। Jarvis ফোন কন্ট্রোল চালু করে আবার চালিয়ে যেতে বলুন।")
            return
        }
        handleCommand(step.command)
    }

    /** True if any of the needles appear in the lowercased command. */
    private fun hasAny(haystack: String, vararg needles: String): Boolean =
        needles.any { haystack.contains(it) }

    private fun bnDigitsToAscii(s: String): String = s
        .replace('০', '0').replace('১', '1').replace('২', '2').replace('৩', '3')
        .replace('৪', '4').replace('৫', '5').replace('৬', '6').replace('৭', '7')
        .replace('৮', '8').replace('৯', '9')

    /**
     * Detect phrases that clearly sound like phone-control but didn't match
     * a known handler — avoid sending them to the LLM as if they were chat.
     */
    private fun looksLikeFailedSystemCommand(c: String): Boolean {
        val actionVerbs = listOf(
            "খোলো", "খুলো", "চালু কর", "বন্ধ কর", "বাড়াও", "বাড়াও", "কমাও",
            "স্ক্রল", "ডায়াল", "কল কর", "পাঠাও", "সেট কর", "অন কর", "অফ কর",
            "open", "close", "turn on", "turn off", "scroll", "call", "send", "set volume"
        )
        val deviceWords = listOf(
            "ফোন", "অ্যাপ", "স্ক্রিন", "ভলিউম", "ব্যাটারি", "ওয়াইফাই", "ব্লুটুথ",
            "ক্যামেরা", "সেটিং", "phone", "app", "wifi", "bluetooth", "volume", "brightness"
        )
        val hasVerb = actionVerbs.any { c.contains(it) }
        val hasDevice = deviceWords.any { c.contains(it) }
        return hasVerb && hasDevice
    }

    private fun openAppByCandidates(packages: List<String>, label: String) {
        for (pkg in packages) {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                speak("$label খুলছি।")
                handler.postDelayed({
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { startActivity(launch) } catch (_: Exception) { speak("$label খোলা যায়নি।") }
                }, 600)
                return
            }
        }
        // Fall back to label search
        openInstalledAppByName(label)
    }


    private fun readRecentNotifications() {
        if (!JarvisNotificationListenerService.connected) {
            speak("নোটিফিকেশন পড়ার অনুমতি চালু নেই। সেটিংস খুলছি; Jarvis-কে Notification access অনুমতি দিন।")
            handler.postDelayed({
                try {
                    startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                    speak("নোটিফিকেশন অ্যাক্সেস সেটিংস খোলা যায়নি।")
                }
            }, 700)
            return
        }
        val locked = try {
            (getSystemService(android.content.Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked
        } catch (_: Exception) { true }
        val summary = JarvisNotificationListenerService.latestForSpeech(locked)
        speak(if (locked) "ফোন লক আছে, তাই শুধু কোন অ্যাপ থেকে নোটিফিকেশন এসেছে তা বলছি। ফোন আনলক করে বিস্তারিত শুনুন।"
            else "সাম্প্রতিক নোটিফিকেশন: $summary")
    }

    private fun createLocalReminder(command: String) {
        val normalized = bnDigitsToAscii(command).lowercase(Locale.ROOT)
        val match = Regex("(\\d{1,4})\\s*(সেকেন্ড|সেকেন্ডের|মিনিট|মিনিটের|ঘণ্টা|ঘন্টা|ঘন্টার|hour|hours|min|minutes|sec|seconds)\\s*(পর|later)?")
            .find(normalized)
        if (match == null) {
            speak("কতক্ষণ পর মনে করাব? যেমন ১০ মিনিট পর পানি খেতে মনে করিয়ে দাও।")
            return
        }
        val amount = match.groupValues[1].toLongOrNull() ?: 0L
        val unit = match.groupValues[2]
        val multiplier = when {
            unit.startsWith("ঘ") || unit.startsWith("hour") -> 3_600_000L
            unit.startsWith("ম") || unit.startsWith("min") -> 60_000L
            else -> 1_000L
        }
        val delay = amount * multiplier
        val message = command.substring(match.range.last + 1)
            .replace(Regex("(?i)মনে করিয়ে দাও|মনে করিয়ে দাও|আমাকে|remind me|reminder"), "")
            .trim().trimStart(' ', 'ঃ', ':', ',')
            .ifBlank { "আপনার নির্ধারিত কাজটি মনে করার সময় হয়েছে।" }
        if (delay < 1_000L || delay > 30L * 24 * 60 * 60 * 1000L) {
            speak("রিমাইন্ডার ১ সেকেন্ড থেকে ৩০ দিনের মধ্যে দিতে পারবেন।")
            return
        }
        val ok = JarvisLocalStore.scheduleReminder(this, delay, message)
        speak(if (ok) "$amount $unit পর মনে করিয়ে দেব: $message" else "রিমাইন্ডার সেট করা যায়নি।")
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
        val normalized = bnDigitsToAscii(command).lowercase(Locale.ROOT)
        var hour: Int? = null
        var minute = 0

        // Formats: 7:30, 7.30, 07:05
        Regex("(\\d{1,2})[:.\\s](\\d{2})").find(normalized)?.let { m ->
            hour = m.groupValues[1].toIntOrNull()
            minute = m.groupValues[2].toIntOrNull() ?: 0
        }

        // Formats: ৮টা, 8 টা, 8টায়, সকাল ৮ টায়, 8 ta
        if (hour == null) {
            Regex("(\\d{1,2})\\s*(?:টা|টায়|টায়|ta|টে)?").find(normalized)?.let { m ->
                hour = m.groupValues[1].toIntOrNull()
            }
        }

        // Bare number near alarm words: "এলার্ম 8"
        if (hour == null) {
            Regex("(?:alarm|এলার্ম|অ্যালার্ম|এলার্াম).*?(\\d{1,2})|(\\d{1,2}).*?(?:alarm|এলার্ম|অ্যালার্ম)").find(normalized)?.let { m ->
                hour = m.groupValues[1].toIntOrNull() ?: m.groupValues[2].toIntOrNull()
            }
        }

        if (hour == null) {
            awaitingAlarmTime = true
            speak("কয়টায় অ্যালার্ম দেব? যেমন সকাল ৮টা, বা রাত ১০টা ৩০ মিনিট।")
            return
        }

        var h = hour!!
        if (minute !in 0..59) minute = 0

        // Period words
        val isMorning = hasAny(normalized, "সকাল", "morning", "am")
        val isAfternoon = hasAny(normalized, "দুপুর", "বিকাল", "afternoon")
        val isEvening = hasAny(normalized, "সন্ধ্যা", "সন্ধ্যে", "evening")
        val isNight = hasAny(normalized, "রাত", "রাত্র", "night", "pm")

        when {
            isMorning && h in 1..11 -> { /* already AM */ }
            isAfternoon && h in 1..11 -> h += 12
            isEvening && h in 1..11 -> h += 12
            isNight && h in 1..11 -> h += 12
            isNight && h == 12 -> h = 0 // midnight style rare; keep 12 as noon unless রাত ১২
            hasAny(normalized, "রাত") && h == 12 -> h = 0
        }

        // Default: if user said only "৮টা" without period, assume morning for 1-11
        // (common for wake-up alarms). 12 stays 12.
        if (!isMorning && !isAfternoon && !isEvening && !isNight) {
            if (h in 1..6) {
                // early hours without period → morning
            } else if (h in 7..11) {
                // still morning default for typical alarm
            }
        }

        if (h !in 0..23 || minute !in 0..59) {
            speak("সময়টি সঠিক নয়। আবার বলুন।")
            return
        }

        val alarm = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis Alarm")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val period = when {
            h == 0 -> "রাত ১২টা"
            h < 12 -> "সকাল ${if (h == 0) 12 else h}টা"
            h == 12 -> "দুপুর ১২টা"
            else -> "বিকাল/রাত ${h - 12}টা"
        }
        val minText = if (minute > 0) " ${minute} মিনিট" else ""
        awaitingAlarmTime = false
        speak("ঠিক আছে, $period$minText অ্যালার্ম সেট করছি।")
        handler.postDelayed({
            try {
                startActivity(alarm)
            } catch (_: Exception) {
                try {
                    val googleClockAlarm = Intent(AlarmClock.ACTION_SET_ALARM)
                        .setPackage("com.google.android.deskclock")
                        .putExtra(AlarmClock.EXTRA_HOUR, h)
                        .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis Alarm")
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(googleClockAlarm)
                } catch (_: Exception) {
                    try {
                        startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        speak("Clock অ্যাপ খুলেছি। অ্যালার্মটি হাতে সেট করুন।")
                    } catch (_: Exception) {
                        speak("অ্যালার্ম অ্যাপ খোলা যায়নি। ফোনে Clock অ্যাপ ইনস্টল আছে কি না দেখুন।")
                    }
                }
            }
        }, 700)
    }

    
    private fun setRingerMode(mode: Int, successMessage: String) {
        try {
            val audio = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
            audio.ringerMode = mode
            speak(successMessage)
        } catch (_: Exception) {
            speak("রিংগার মোড পরিবর্তন করা যায়নি। ডু নট ডিস্টার্ব চালু আছে কি না দেখুন।")
        }
    }

    private fun openMapsNavigation(place: String) {
        speak("$place এর দিকনির্দেশ খুলছি।")
        handler.postDelayed({
            try {
                val gmm = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(place)))
                    .setPackage("com.google.android.apps.maps")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(gmm)
            } catch (_: Exception) {
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place)))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Exception) {
                    speak("ম্যাপ অ্যাপ খোলা যায়নি।")
                }
            }
        }, 700)
    }

    private fun openSystemPage(action: String, message: String) {
        speak(message)
        handler.postDelayed({
            try { startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (_: Exception) { speak("সেটিংস খোলা যায়নি।") }
        }, 700)
    }

    private fun isWhatsAppCommand(compact: String): Boolean {
        val normalized = compact.lowercase(Locale.ROOT)
        return normalized.contains("whatsapp") ||
            normalized.contains("হোয়াটসঅ্যাপ") || normalized.contains("হোয়াটসঅ্যাপ") ||
            normalized.contains("হোয়াটসএপ") || normalized.contains("হোয়াটসএপ") ||
            normalized.contains("হোয়াটসঅ্যাপ") || normalized.contains("হোয়াটসঅ্যাপ")
    }

    private fun handleCombinedSmsRequest(command: String): Boolean {
        val patterns = listOf(
            Regex("(?i)^([\\p{L}0-9_ ]+?)\\s*কে\\s*(?:sms|এস\\s*এম\\s*এস|মেসেজ)\\s*(?:করো?|করবে|পাঠাও|পাঠাবে|পাঠাব|পাঠিয়ে দাও|পাঠিয়ে দাও|send)\\s+(.+)$"),
            Regex("(?i)(?:sms|এস\\s*এম\\s*এস|মেসেজ).*?(?:খুলে|খুল|করো?|পাঠাও|send)\\s+([\\p{L}0-9_ ]+?)\\s*কে\\s*(?:sms|এস\\s*এম\\s*এস|মেসেজ)?\\s*(?:করো?|পাঠাও|send)\\s+(.+)$")
        )
        val match = patterns.firstNotNullOfOrNull { it.find(command.trim()) } ?: return false
        val contact = match.groupValues[1].trim().trim(' ', ',', '।')
        val message = match.groupValues[2].trim().trim(' ', ',', '।')
        if (contact.isBlank() || message.isBlank()) return false
        queueSmsForContact(contact, message)
        return true
    }

    private fun queueSmsForContact(requested: String, message: String) {
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            speak("SMS-এর প্রাপক খুঁজতে কন্টাক্ট অনুমতি প্রয়োজন।")
            return
        }
        try {
            val query = requested.lowercase(Locale.ROOT)
                .replace("হ্যাপি", "happy").replace("হ্যাপী", "happy")
                .replace(Regex("[\\s\\u200B]+"), "")
            val matches = mutableListOf<Pair<String, String>>()
            val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
            contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null)?.use { cursor ->
                val ni = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val pi = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(ni) ?: continue
                    val number = cursor.getString(pi) ?: continue
                    val normalized = name.lowercase(Locale.ROOT).replace(Regex("[\\s\\u200B]+"), "")
                    if ((normalized == query || normalized.contains(query) || query.contains(normalized)) &&
                        matches.none { it.second == number }) matches.add(name to number)
                }
            }
            when (matches.size) {
                0 -> speak("$requested নামে কোনো কন্টাক্ট খুঁজে পাইনি।")
                1 -> {
                    val (name, number) = matches.first()
                    pendingSmsQueueName = name
                    pendingSmsQueueNumber = number
                    pendingSmsQueueBody = message
                    awaitingSmsQueueConfirmation = true
                    speak("$name-কে SMS পাঠানোর জন্য বলছেন: $message । নেটওয়ার্ক এলে পাঠানোর Queue-তে রাখব? নিশ্চিত হলে হ্যাঁ বলুন।")
                }
                else -> speak("$requested নামে একাধিক কন্টাক্ট পেয়েছি। পুরো নামটি বলুন।")
            }
        } catch (_: Exception) { speak("কন্টাক্ট তালিকা পড়তে সমস্যা হয়েছে।") }
    }

    private fun extractWhatsAppContact(command: String): String {
        return command
            .replace(Regex("(?i)whats?\\s*app|হোয়াটস\\s*(?:অ্যাপ|এপ)|হোয়াটস\\s*(?:অ্যাপ|এপ)|হোয়াটসঅ্যাপ|হোয়াটসঅ্যাপ"), " ")
            .replace(Regex("খোলো|খুলো|খুলে দাও|খুলে|ওপেন করো|open|open chat|চ্যাট করো|চ্যাট খোলো|নাম"), " ")
            .replace(Regex("\\s+"), " ").trim(' ', ',', '।')
    }

    private fun extractMessageToSend(command: String): String {
        val match = Regex("(?i)(?:তাকে|ওকে)?\\s*(.+?)\\s*(?:মেসেজ|message)\\s*(?:সেন্ড কর|পাঠাও|পাঠিয়ে দাও|পাঠিয়ে দাও|send(?: কর)?)$").find(command.trim())
        return match?.groupValues?.getOrNull(1)?.trim()?.trim(' ', ',', '।').orEmpty()
    }

    private fun handleCombinedWhatsAppRequest(command: String): Boolean {
        val pattern = Regex(
            "(?i)(?:whatsapp|হোয়াটস\\s*(?:অ্যাপ|এপ)|হোয়াটস\\s*(?:অ্যাপ|এপ)|হোয়াটসঅ্যাপ|হোয়াটসঅ্যাপ).*?(?:খুলে|খুল|খোলো|open).*?([\\p{L}0-9_ ]+?)\\s*কে\\s*(?:এস\\s*এম\\s*এস|sms|মেসেজ|message)\\s*(?:করো?|পাঠাও|send)\\s+(.+)$"
        )
        val match = pattern.find(command.trim()) ?: return false
        val contact = match.groupValues[1].trim().trim(' ', ',', '।')
        val message = match.groupValues[2].trim().trim(' ', ',', '।')
        if (contact.isBlank() || message.isBlank()) return false
        resolveWhatsAppContact(contact, message)
        return true
    }

    private fun resolveWhatsAppContact(requested: String, message: String) {
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            speak("হ্যাপির নম্বর খুঁজতে কন্টাক্ট অনুমতি প্রয়োজন। Jarvis অ্যাপের সেটিংস থেকে কন্টাক্ট অনুমতি দিন।")
            handler.postDelayed({ try { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }, 600)
            return
        }
        try {
            val query = requested.lowercase(Locale.ROOT).replace("হ্যাপি", "happy").replace("হ্যাপী", "happy").replace(Regex("[\\s\\u200B]+"), "")
            val matches = mutableListOf<Pair<String, String>>()
            val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
            contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null)?.use { cursor ->
                val ni = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val pi = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val display = cursor.getString(ni) ?: continue
                    val phone = cursor.getString(pi) ?: continue
                    val normalizedName = display.lowercase(Locale.ROOT).replace(Regex("[\\s\\u200B]+"), "")
                    if ((normalizedName == query || normalizedName.contains(query) || query.contains(normalizedName)) &&
                        matches.none { it.second == phone }) matches.add(display to phone)
                }
            }
            when (matches.size) {
                0 -> speak("$requested নামে কন্টাক্ট খুঁজে পাইনি। ফোনের Contacts-এ নাম ও নম্বর আছে কি না দেখুন।")
                1 -> {
                    pendingWhatsAppContact = matches[0].first
                    pendingWhatsAppMessage = message
                    awaitingWhatsAppSendConfirmation = true
                    speak("${matches[0].first}-কে WhatsApp-এ এই মেসেজটি পাঠাব: $message । পাঠাতে হলে হ্যাঁ বলুন, বাতিল করতে না বলুন।")
                }
                else -> speak("$requested নামে একাধিক নম্বর পেয়েছি। কন্টাক্টের পুরো নাম বলুন।")
            }
        } catch (_: Exception) {
            speak("কন্টাক্ট তালিকা পড়তে পারিনি। Jarvis-এর কন্টাক্ট অনুমতি পরীক্ষা করুন।")
        }
    }

    private fun sendWhatsAppMessage() {
        val message = pendingWhatsAppMessage.trim()
        val contact = pendingWhatsAppContact
        if (message.isBlank() || contact.isBlank()) {
            speak("প্রাপক বা মেসেজ পাওয়া যায়নি। আবার বলুন।")
            return
        }
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            speak("কন্টাক্ট অনুমতি ছাড়া WhatsApp চ্যাট খোলা যাচ্ছে না।")
            return
        }
        try {
            val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
            var phone = ""
            contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null)?.use { cursor ->
                val ni = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val pi = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(ni) ?: continue
                    if (name.equals(contact, ignoreCase = true)) { phone = cursor.getString(pi).orEmpty(); break }
                }
            }
            if (phone.isBlank()) {
                speak("$contact-এর নম্বর আর পাওয়া যাচ্ছে না।")
                return
            }
            var digits = phone.replace(Regex("[^0-9]"), "")
            if (digits.startsWith("0") && digits.length == 11) digits = "88" + digits
            if (digits.length < 10) {
                speak("$contact-এর নম্বরটি WhatsApp-এর জন্য সঠিক মনে হচ্ছে না।")
                return
            }
            val launch = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}")).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(launch)
            pendingWhatsAppMessage = ""
            awaitingWhatsAppSendConfirmation = false
            handler.postDelayed({
                speak("$contact-এর চ্যাটে মেসেজটি তৈরি করে খুলেছি। নিরাপত্তার জন্য আমি নিজে Send চাপছি না। নম্বর ও মেসেজ দেখে WhatsApp-এর Send বোতামে চাপ দিন।")
            }, 1200)
        } catch (_: Exception) {
            speak("WhatsApp চ্যাট খোলা যায়নি। WhatsApp ইনস্টল আছে কি না দেখুন।")
        }
    }

    private fun openWhatsAppContact(contactName: String) {
        awaitingWhatsAppContact = false
        whatsAppFlowActive = true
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

    private fun findContactForCall(requested: String) {
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            speak("কন্টাক্ট খুঁজতে অনুমতি প্রয়োজন। Jarvis অ্যাপ খুলে কন্টাক্ট অনুমতি দিন।")
            handler.postDelayed({ try { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }, 700)
            return
        }
        try {
            val matches = mutableListOf<Pair<String, String>>()
            val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
            contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")?.use { cursor ->
                val ni = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val pi = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val display = cursor.getString(ni) ?: continue
                    val phone = cursor.getString(pi) ?: continue
                    val d = display.lowercase(Locale.ROOT)
                    if ((d.contains(requested) || requested.contains(d)) && matches.none { it.second == phone }) matches.add(display to phone)
                }
            }
            when (matches.size) {
                0 -> speak("$requested নামে কন্টাক্ট খুঁজে পাইনি।")
                1 -> {
                    pendingCallName = matches[0].first; pendingCallNumber = matches[0].second
                    awaitingCallConfirmation = true
                    speak(matches[0].first + "-কে কল করার ডায়ালার খুলব? হ্যাঁ বলুন, না বললে বাতিল হবে।")
                }
                else -> speak("এই নামে একাধিক কন্টাক্ট পেয়েছি। আরও নির্দিষ্ট করে পুরো নাম বলুন।")
            }
        } catch (_: Exception) { speak("কন্টাক্ট পড়া যায়নি। অনুমতি পরীক্ষা করুন।") }
    }

    private fun setFlashlight(enabled: Boolean) {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            speak("টর্চ ব্যবহারের জন্য ক্যামেরা অনুমতি দিন। Jarvis অ্যাপ খুলে অনুমতি দিন, তারপর আবার বলুন।")
            handler.postDelayed({
                try { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (_: Exception) {}
            }, 700)
            return
        }
        try {
            val cameraManager = getSystemService(android.hardware.camera2.CameraManager::class.java)
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (cameraId == null) {
                speak("এই ফোনে ক্যামেরার ফ্ল্যাশ পাওয়া যায়নি।")
                return
            }
            cameraManager.setTorchMode(cameraId, enabled)
            speak(if (enabled) "টর্চ চালু করেছি।" else "টর্চ বন্ধ করেছি।")
        } catch (_: Exception) {
            speak("টর্চ পরিবর্তন করা যায়নি। ক্যামেরা অনুমতি ও অন্য কোনো ক্যামেরা অ্যাপ চালু আছে কি না দেখুন।")
        }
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
        updateNotification("Jarvis Brain-এর সঙ্গে সংযোগ করছি…")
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
                val body = JSONObject()
                    .put("message", message)
                    .put("locale", "bn-BD")
                    .put("hint", "Answer in the user's language. If phone actions are requested, return only supported safe commands in steps.")
                    .toString()
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val responseText = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val json = JSONObject(responseText.ifBlank { "{}" })
                if (code !in 200..299) throw Exception(json.optString("error", "সার্ভার থেকে উত্তর পাওয়া যায়নি।"))

                val reply = json.optString("reply", "").trim()
                val rawSteps = json.optJSONArray("steps")
                val proposedSteps = mutableListOf<String>()
                if (rawSteps != null) {
                    for (i in 0 until rawSteps.length()) {
                        val step = rawSteps.optString(i).trim()
                        if (step.isNotBlank()) proposedSteps.add(step)
                    }
                }

                // Validate every cloud-proposed action against the same local allow-list
                // used by explicit Agent Mode. Never execute arbitrary model output.
                val validatedPlan = if (proposedSteps.size in 2..6) {
                    JarvisAgentPlanner.create("agent mode " + proposedSteps.joinToString(" তারপর "))
                } else null
                val safeSteps = validatedPlan?.steps?.takeIf { it == proposedSteps }.orEmpty()

                handler.post {
                    processingCommand = false
                    if (safeSteps.size in 2..6) {
                        val runtime = JarvisAgentRuntime.create(message, safeSteps)
                        if (runtime == null) {
                            speak(reply.ifBlank { "নিরাপদ পরিকল্পনা তৈরি করা যায়নি।" })
                        } else {
                            agentRuntime?.stop()
                            agentRuntime = runtime
                            agentSteps.clear()
                            safeSteps.forEach { agentSteps.addLast(it) }
                            agentPausedForUser = false
                            speak((reply.ifBlank { "কাজের পরিকল্পনা তৈরি করেছি।" }) + " Agent Mode শুরু করছি।")
                        }
                    } else {
                        // A single or unsupported proposed action is not auto-executed.
                        val safeReply = if (proposedSteps.isNotEmpty() && reply.isBlank()) {
                            "কাজটি স্বয়ংক্রিয়ভাবে চালানোর জন্য নিরাপদ ধাপ যাচাই করতে পারিনি।"
                        } else reply.ifBlank { "দুঃখিত, উত্তর পাওয়া যায়নি।" }
                        speak(safeReply)
                    }
                }
            } catch (e: Exception) {
                handler.post {
                    processingCommand = false
                    speak("Jarvis Brain-এ সংযোগ করা যায়নি। ইন্টারনেট, Supabase Function এবং Gemini API Key পরীক্ষা করুন।")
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

        // The user selected Bangla (India) Voice I in Android's Google TTS
        // settings. Ask the engine for that locale first and preserve its
        // selected/default voice instead of guessing gender from opaque IDs.
        val locales = if (wantedFemale) {
            listOf(Locale("bn", "IN"), Locale("bn", "BD"))
        } else {
            listOf(Locale("bn", "IN"), Locale("bn", "BD"))
        }
        var languageReady = false
        for (locale in locales) {
            try {
                val result = tts.setLanguage(locale)
                if (result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED) {
                    languageReady = true
                    break
                }
            } catch (_: Exception) {
            }
        }

        val voices = try { tts.voices?.filter {
            it.locale.language.equals("bn", ignoreCase = true)
        }.orEmpty() } catch (_: Exception) { emptyList() }

        fun explicitlyMale(v: android.speech.tts.Voice): Boolean {
            val n = v.name.lowercase(Locale.ROOT)
            val f = v.features.joinToString(" ").lowercase(Locale.ROOT)
            return n.contains("bnm") || n.contains("male") || f.contains("gender=male")
        }
        fun explicitlyFemale(v: android.speech.tts.Voice): Boolean {
            val n = v.name.lowercase(Locale.ROOT)
            val f = v.features.joinToString(" ").lowercase(Locale.ROOT)
            return n.contains("bnf") || n.contains("female") || f.contains("gender=female")
        }

        val current = try { tts.voice } catch (_: Exception) { null }
        val selectedLocaleVoice = current?.takeIf {
            it.locale.language.equals("bn", ignoreCase = true) &&
                (it.locale.country.equals("IN", ignoreCase = true) ||
                 it.locale.country.equals("BD", ignoreCase = true))
        }

        // Only override the engine's selected voice when it exposes an
        // explicit gender marker. For female, preserve Voice I selected in
        // the system TTS voice-data screen (the labels are not exposed by API).
        val chosen = if (wantedFemale) {
            selectedLocaleVoice?.takeUnless { explicitlyMale(it) }
                ?: voices.firstOrNull { explicitlyFemale(it) }
        } else {
            voices.firstOrNull { explicitlyMale(it) }
        }

        if (chosen != null) {
            try { tts.voice = chosen } catch (_: Exception) {}
        }

        tts.setPitch(1.0f)
        tts.setSpeechRate(0.95f)

        val activeVoice = try { tts.voice } catch (_: Exception) { null }
        val localeName = activeVoice?.locale?.displayName ?: "বাংলা"
        return when {
            !languageReady -> "বাংলা ভয়েজ ডেটা পাওয়া যায়নি। ফোনের Text-to-speech সেটিংস পরীক্ষা করুন।"
            wantedFemale && activeVoice != null && !explicitlyMale(activeVoice) ->
                "ফোনের নির্বাচিত বাংলা ভয়েজ ব্যবহার করছি: $localeName"
            wantedFemale ->
                "বাংলা মহিলা ভয়েজ নিশ্চিত করা যায়নি। ফোনের TTS সেটিংসে Bangla India Voice I নির্বাচন করুন।"
            activeVoice != null && explicitlyMale(activeVoice) ->
                "বাংলা পুরুষ ভয়েজ চালু করেছি।"
            else -> "বাংলা ভয়েজ ব্যবহার করছি। আলাদা পুরুষ ভয়েজ পাওয়া যায়নি।"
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
        offlineAsr?.stop()
        offlineAsr = null
        offlineMode = false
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
        agentSteps.clear()
        conversationMode = false
        handler.removeCallbacksAndMessages(null)
        recognitionWatchdog?.let { handler.removeCallbacks(it) }
        try { recognizer?.destroy() } catch (_: Exception) {}
        try { offlineAsr?.stop() } catch (_: Exception) {}
        offlineAsr = null
        if (::tts.isInitialized) tts.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
