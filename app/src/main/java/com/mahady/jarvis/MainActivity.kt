package com.mahady.jarvis

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var accessibilityStatus: TextView
    private lateinit var toggle: TextView
    private lateinit var contactStatus: TextView
    private val contactsRequest = 74
    private val audioRequest = 71
    private val notificationRequest = 72
    private val cameraRequest = 73
    private val smsRequest = 75
    private val bg = Color.rgb(7, 14, 29)
    private val panel = Color.rgb(17, 29, 49)
    private val cyan = Color.rgb(77, 215, 255)
    private val muted = Color.rgb(159, 178, 202)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0

        val scroll = ScrollView(this).apply { setBackgroundColor(bg); isFillViewport = true }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(30))
        }
        scroll.addView(root)

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val mark = TextView(this).apply {
            text = "✦"
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(bg)
            background = rounded(cyan, 18)
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(13), 0, 0, 0) }
        brand.addView(label("JARVIS", 24f, Color.WHITE, true))
        brand.addView(label("PERSONAL AI ASSISTANT", 10f, muted, true))
        top.addView(mark)
        top.addView(brand)
        root.addView(top)
        root.addView(space(24))

        val hero = card()
        hero.setPadding(dp(20), dp(20), dp(20), dp(20))
        hero.addView(label("আপনার ব্যক্তিগত সহকারী", 21f, Color.WHITE, true))
        hero.addView(label("কথা বলুন, নির্দেশ দিন—Jarvis সাহায্য করবে।", 13f, muted, false).apply { setPadding(0, dp(7), 0, 0) })
        val state = TextView(this).apply {
            text = "●  VOICE ASSISTANT"
            textSize = 11f
            letterSpacing = .08f
            setTextColor(cyan)
            background = rounded(Color.rgb(24, 55, 76), 30)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val stateRow = LinearLayout(this).apply { gravity = Gravity.START; setPadding(0, dp(17), 0, 0) }
        stateRow.addView(state)
        hero.addView(stateRow)
        root.addView(hero)
        root.addView(space(14))

        val control = card()
        control.addView(label("ভয়েস কন্ট্রোল", 17f, Color.WHITE, true))
        status = label("Jarvis চালু করতে নিচের বাটনে চাপ দিন।", 13f, muted, false)
        status.setPadding(0, dp(8), 0, dp(14))
        control.addView(status)
        toggle = actionButton("🎙  Hey Jarvis চালু করুন", cyan, bg) { startJarvisService() }
        control.addView(toggle)
        val stop = actionButton("■  Jarvis বন্ধ করুন", Color.rgb(39, 52, 73), Color.WHITE) {
            stopService(Intent(this, JarvisService::class.java))
            status.text = "Jarvis বন্ধ করা হয়েছে।"
            toggle.text = "🎙  Hey Jarvis চালু করুন"
        }
        val stopParams = LinearLayout.LayoutParams(-1, dp(50))
        stopParams.topMargin = dp(9)
        control.addView(stop, stopParams)
        root.addView(control)
        root.addView(space(14))

        val smartCall = card()
        smartCall.addView(label("✦  স্মার্ট কলিং", 18f, Color.WHITE, true))
        smartCall.addView(label("নাম বলেই ফোনের কন্টাক্ট খুঁজুন। কল করার আগে ডায়ালার খুলবে—শেষ সিদ্ধান্ত আপনার।", 13f, muted, false).apply { setPadding(0, dp(7), 0, dp(10)) })
        contactStatus = label("", 12f, cyan, true)
        smartCall.addView(contactStatus)
        val contacts = actionButton("♧  কন্টাক্ট অনুমতি দিন", Color.rgb(31, 48, 72), Color.WHITE) {
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) refreshContactStatus()
            else requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), contactsRequest)
        }
        contacts.layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) }
        smartCall.addView(contacts)
        smartCall.addView(label("বলুন: “হাসানকে কল কর” অথবা “কল কর 01XXXXXXXXX”", 11f, muted, false).apply { setPadding(0, dp(10), 0, 0) })
        root.addView(smartCall)
        root.addView(space(14))

        val voiceCard = card()
        voiceCard.addView(label("কণ্ঠ নির্বাচন", 17f, Color.WHITE, true))
        voiceCard.addView(label("Jarvis কোন ধরনের কণ্ঠে কথা বলবে তা বেছে নিন।", 13f, muted, false).apply {
            setPadding(0, dp(7), 0, dp(12))
        })
        val voicePrefs = getSharedPreferences("jarvis_settings", MODE_PRIVATE)
        val selectedVoice = voicePrefs.getString("voice_gender", "female") ?: "female"
        val voiceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val male = actionButton("♂  পুরুষ কণ্ঠ", if (selectedVoice == "male") cyan else Color.rgb(31, 48, 72),
            if (selectedVoice == "male") bg else Color.WHITE) {
            voicePrefs.edit().putString("voice_gender", "male").apply()
            restartJarvisForVoiceChange("পুরুষ")
        }
        val female = actionButton("♀  মহিলা কণ্ঠ", if (selectedVoice == "female") cyan else Color.rgb(31, 48, 72),
            if (selectedVoice == "female") bg else Color.WHITE) {
            voicePrefs.edit().putString("voice_gender", "female").apply()
            restartJarvisForVoiceChange("মহিলা")
        }
        val maleParams = LinearLayout.LayoutParams(0, dp(50), 1f)
        maleParams.marginEnd = dp(6)
        male.layoutParams = maleParams
        val femaleParams = LinearLayout.LayoutParams(0, dp(50), 1f)
        femaleParams.marginStart = dp(6)
        female.layoutParams = femaleParams
        voiceRow.addView(male)
        voiceRow.addView(female)
        voiceCard.addView(voiceRow)
        val testVoice = actionButton("▶  নির্বাচিত কণ্ঠ পরীক্ষা", Color.rgb(31, 48, 72), Color.WHITE) {
            try {
                startJarvisService()
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    startService(Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_UPDATE_VOICE))
                }, 1500)
            } catch (_: Exception) { status.text = "Jarvis চালু করা যায়নি। আবার চেষ্টা করুন।" }
        }
        val testParams = LinearLayout.LayoutParams(-1, dp(46))
        testParams.topMargin = dp(10)
        voiceCard.addView(testVoice, testParams)
        val ttsSettings = actionButton("⚙  ফোনের TTS ভয়েজ সেটিংস", Color.rgb(31, 48, 72), Color.WHITE) {
            // ACTION_TTS_SETTINGS is not a public Settings constant on all API levels
            try {
                startActivity(Intent("com.android.settings.TTS_SETTINGS"))
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Exception) {
                    status.text = "TTS সেটিংস খোলা যায়নি।"
                }
            }
        }
        val ttsParams = LinearLayout.LayoutParams(-1, dp(46))
        ttsParams.topMargin = dp(8)
        voiceCard.addView(ttsSettings, ttsParams)
        voiceCard.addView(label("আসল মহিলা কণ্ঠ পেতে ফোনের Text-to-Speech সেটিংসে বাংলা Female voice ইনস্টল/নির্বাচন করতে হবে। ফোনে আলাদা মহিলা ভয়েজ না থাকলে শুধু পিচ বদলে আসল মহিলা কণ্ঠ তৈরি করা যায় না।", 11f, muted, false).apply {
            setPadding(0, dp(10), 0, 0)
        })
        root.addView(voiceCard)
        root.addView(space(14))

        val offlineCard = card()
        offlineCard.addView(label("বাংলা Offline Voice", 17f, Color.WHITE, true))
        offlineCard.addView(label(
            "মডেল একবার ডাউনলোড করলে বাংলা কথাকে ফোনেই লেখায় রূপান্তর করবে। প্রায় ৯০ MB ডেটা লাগতে পারে। AI প্রশ্ন ও ইন্টারনেট-নির্ভর কাজের জন্য নেট লাগবে।",
            12f, muted, false
        ).apply { setPadding(0, dp(7), 0, dp(10)) })
        val offlinePrefs = getSharedPreferences("jarvis_settings", MODE_PRIVATE)
        val offlineStatus = label(
            if (JarvisBanglaModelManager(this).isInstalled) "মডেল ইনস্টল করা আছে।" else "মডেল এখনো ডাউনলোড হয়নি।",
            12f, cyan, false
        )
        offlineCard.addView(offlineStatus)
        lateinit var offlineDownload: TextView
        offlineDownload = actionButton("⬇  বাংলা Offline Model ডাউনলোড", Color.rgb(31, 48, 72), Color.WHITE) {
            offlineDownload.isEnabled = false
            offlineStatus.text = "মডেল ডাউনলোড হচ্ছে: 0%"
            val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
            JarvisBanglaModelManager(this).downloadAndInstall(
                onProgress = { progress -> mainHandler.post { offlineStatus.text = "মডেল ডাউনলোড হচ্ছে: $progress%" } },
                onComplete = { result -> mainHandler.post {
                    offlineDownload.isEnabled = true
                    if (result.isSuccess) {
                        offlineStatus.text = "মডেল ইনস্টল হয়েছে। Offline Voice চালু করতে নিচের বাটনে চাপ দিন।"
                    } else {
                        offlineStatus.text = "ডাউনলোড ব্যর্থ: ${result.exceptionOrNull()?.message ?: "আবার চেষ্টা করুন"}"
                    }
                } }
            )
        }
        offlineCard.addView(offlineDownload)
        lateinit var offlineToggle: TextView
        offlineToggle = actionButton(
            if (offlinePrefs.getBoolean("offline_bangla_enabled", false)) "✓  Offline Voice চালু আছে" else "Offline Voice চালু করুন",
            cyan, bg
        ) {
            val manager = JarvisBanglaModelManager(this)
            if (!manager.isInstalled) {
                offlineStatus.text = "আগে বাংলা Offline Model ডাউনলোড করুন।"
            } else {
                val enabled = !offlinePrefs.getBoolean("offline_bangla_enabled", false)
                offlinePrefs.edit().putBoolean("offline_bangla_enabled", enabled).apply()
                offlineToggle.text = if (enabled) "✓  Offline Voice চালু আছে" else "Offline Voice বন্ধ আছে"
                val serviceIntent = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_RESTART_VOICE)
                try {
                    startService(serviceIntent)
                    offlineStatus.text = if (enabled) "Offline Voice চালু করার চেষ্টা হচ্ছে। নোটিফিকেশনে অবস্থা দেখুন।" else "সাধারণ ভয়েস ইঞ্জিন চালু করার চেষ্টা হচ্ছে।"
                } catch (_: Exception) {
                    offlineStatus.text = "Jarvis আগে চালু করুন, তারপর আবার চেষ্টা করুন।"
                }
            }
        }
        val offlineToggleParams = LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) }
        offlineCard.addView(offlineToggle, offlineToggleParams)
        offlineCard.addView(label(
            "মডেল ডাউনলোডের সময় ইন্টারনেট চালু রাখুন। Offline Voice চালু থাকলে এটি মাইক্রোফোন ব্যবহার করবে; একই সময়ে Android SpeechRecognizer বন্ধ থাকবে।",
            11f, muted, false
        ).apply { setPadding(0, dp(9), 0, 0) })
        root.addView(offlineCard)
        root.addView(space(14))

        val permissions = card()
        permissions.addView(label("ফোন কন্ট্রোল", 17f, Color.WHITE, true))
        permissions.addView(label("স্ক্রিন পড়া, স্ক্রল করা ও দৃশ্যমান বাটনে চাপ দেওয়ার জন্য Accessibility অনুমতি প্রয়োজন।", 13f, muted, false).apply { setPadding(0, dp(7), 0, dp(12)) })
        accessibilityStatus = label("", 13f, cyan, true)
        permissions.addView(accessibilityStatus)
        val access = actionButton("⚙  Accessibility সেটিংস", Color.rgb(31, 48, 72), Color.WHITE) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        val accessParams = LinearLayout.LayoutParams(-1, dp(48))
        accessParams.topMargin = dp(12)
        permissions.addView(access, accessParams)
        val notificationAccess = actionButton("🔔  নোটিফিকেশন পড়ার অনুমতি", Color.rgb(31, 48, 72), Color.WHITE) {
            try {
                startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            } catch (_: Exception) {
                status.text = "নোটিফিকেশন অ্যাক্সেস সেটিংস খোলা যায়নি।"
            }
        }
        val notificationParams = LinearLayout.LayoutParams(-1, dp(48))
        notificationParams.topMargin = dp(9)
        permissions.addView(notificationAccess, notificationParams)
        permissions.addView(label("অনুমতি দিলে Jarvis সাম্প্রতিক নোটিফিকেশন ফোনেই রাখবে; ক্লাউডে পাঠাবে না। লক স্ক্রিনে শুধু অ্যাপের নাম বলবে।", 11f, muted, false).apply {
            setPadding(0, dp(8), 0, 0)
        })
        root.addView(permissions)
        root.addView(space(14))

        val orbCard = card()
        orbCard.addView(label("Floating Orb", 17f, Color.WHITE, true))
        orbCard.addView(label("স্ক্রিনের ওপর ছোট Jarvis বাটন দেখাবে। টেনে সরাতে পারবেন; চাপ দিলে Jarvis অ্যাপ খুলবে। এটি নিজে থেকে স্ক্রিন রেকর্ড বা মাইক্রোফোন চালু করে না।", 13f, muted, false).apply {
            setPadding(0, dp(7), 0, dp(12))
        })
        val startOrb = actionButton("✦  Floating Orb চালু করুন", Color.rgb(31, 48, 72), Color.WHITE) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + packageName)))
                    status.text = "Jarvis-এর ওপর অন্য অ্যাপের উপরে দেখানোর অনুমতি দিন, তারপর আবার চালু করুন।"
                } catch (_: Exception) {
                    status.text = "Overlay অনুমতির সেটিংস খোলা যায়নি।"
                }
            } else {
                try {
                    startService(Intent(this, JarvisFloatingOrbService::class.java))
                    status.text = "Floating Orb চালু হয়েছে।"
                } catch (_: Exception) {
                    status.text = "Floating Orb চালু করা যায়নি।"
                }
            }
        }
        orbCard.addView(startOrb)
        val stopOrb = actionButton("Floating Orb বন্ধ করুন", Color.rgb(83, 45, 52), Color.WHITE) {
            stopService(Intent(this, JarvisFloatingOrbService::class.java))
            status.text = "Floating Orb বন্ধ করা হয়েছে।"
        }
        stopOrb.layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) }
        orbCard.addView(stopOrb)
        root.addView(orbCard)
        root.addView(space(14))

        val memoryCard = card()
        memoryCard.addView(label("স্থানীয় মেমোরি", 17f, Color.WHITE, true))
        val savedNotes = JarvisLocalStore.listNotes(this)
        memoryCard.addView(label(
            if (savedNotes.isEmpty()) "এখনো কোনো নোট নেই। ভয়েসে বলুন: মনে রাখো ..." 
            else savedNotes.takeLast(5).joinToString("\n") { "•  " + it },
            13f, Color.rgb(218, 228, 241), false
        ).apply { setPadding(0, dp(9), 0, dp(4)) })
        val clearNotes = actionButton("সব নোট মুছে ফেলুন", Color.rgb(83, 45, 52), Color.WHITE) {
            android.app.AlertDialog.Builder(this)
                .setTitle("সব নোট মুছবেন?")
                .setMessage("Jarvis-এর ফোনে সংরক্ষিত সব ব্যক্তিগত নোট মুছে যাবে।")
                .setNegativeButton("বাতিল", null)
                .setPositiveButton("মুছে ফেলুন") { _, _ ->
                    JarvisLocalStore.clearNotes(this)
                    status.text = "স্থানীয় নোটগুলো মুছে ফেলা হয়েছে।"
                    recreate()
                }.show()
        }
        val clearParams = LinearLayout.LayoutParams(-1, dp(44))
        clearParams.topMargin = dp(10)
        memoryCard.addView(clearNotes, clearParams)
        root.addView(memoryCard)
        root.addView(space(14))

        val smsQueueCard = card()
        smsQueueCard.addView(label("SMS Offline Queue", 17f, Color.WHITE, true))
        smsQueueCard.addView(label("ভয়েসে SMS বলুন। Jarvis প্রাপক ও লেখা পড়ে নিশ্চিতকরণ নেবে। অনুমতি থাকলে নেটওয়ার্ক ফিরে এলে Queue থেকে পাঠানোর চেষ্টা করবে।", 12f, muted, false).apply {
            setPadding(0, dp(7), 0, dp(10))
        })
        val smsPermissionStatus = label(
            if (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) "● SMS পাঠানোর অনুমতি চালু" else "○ SMS পাঠানোর অনুমতি প্রয়োজন",
            12f, cyan, false
        )
        smsQueueCard.addView(smsPermissionStatus)
        val smsPermissionButton = actionButton("SMS পাঠানোর অনুমতি দিন", Color.rgb(31, 48, 72), Color.WHITE) {
            if (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
                JarvisSmsQueue.schedule(this)
                smsPermissionStatus.text = "● SMS পাঠানোর অনুমতি চালু"
            } else requestPermissions(arrayOf(Manifest.permission.SEND_SMS), smsRequest)
        }
        smsPermissionButton.layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(9) }
        smsQueueCard.addView(smsPermissionButton)
        val smsQueueStatus = label(JarvisSmsQueue.summary(this), 12f, Color.rgb(218, 228, 241), false)
        smsQueueStatus.setPadding(0, dp(10), 0, dp(4))
        smsQueueCard.addView(smsQueueStatus)
        val refreshSmsQueue = actionButton("Queue-এর অবস্থা রিফ্রেশ", Color.rgb(31, 48, 72), Color.WHITE) {
            smsQueueStatus.text = JarvisSmsQueue.summary(this)
            smsPermissionStatus.text = if (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) "● SMS পাঠানোর অনুমতি চালু" else "○ SMS পাঠানোর অনুমতি প্রয়োজন"
        }
        refreshSmsQueue.layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) }
        smsQueueCard.addView(refreshSmsQueue)
        root.addView(smsQueueCard)
        root.addView(space(14))

        val taskCard = card()
        taskCard.addView(label("কাজের তালিকা", 17f, Color.WHITE, true))
        val pendingTasks = JarvisTaskStore.list(this)
        taskCard.addView(label(
            if (pendingTasks.isEmpty()) "এখনো কোনো অসম্পন্ন কাজ নেই। ভয়েসে বলুন: কাজ যোগ করো বাজার করা"
            else pendingTasks.takeLast(8).mapIndexed { i, task -> "${i + 1}. ${task.title}" }.joinToString("\n"),
            13f, Color.rgb(218, 228, 241), false
        ).apply { setPadding(0, dp(9), 0, dp(4)) })
        val taskHint = label("ভয়েস কমান্ড: “আমার কাজ কী?” · “কাজ শেষ” · “সম্পন্ন কাজ মুছে দাও”", 11f, muted, false)
        taskHint.setPadding(0, dp(7), 0, 0)
        taskCard.addView(taskHint)
        root.addView(taskCard)
        root.addView(space(14))

        val commands = card()
        commands.addView(label("যেভাবে নির্দেশ দেবেন", 17f, Color.WHITE, true))
        val examples = listOf(
            "“হেই জার্ভিস” — সহকারীকে ডাকুন",
            "“ফেসবুক খোলো” — অ্যাপ চালু করুন",
            "“নিচে স্ক্রল কর” — স্ক্রিন স্ক্রল করুন",
            "“৫ মিনিট টাইমার” — টাইমার চালু করুন",
            "“মনে রাখো: ...” — ব্যক্তিগত নোট সংরক্ষণ করুন",
            "“১০ মিনিট পর পানি খেতে মনে করিয়ে দাও” — রিমাইন্ডার দিন",
            "“আমার নোট কী কী?” — সংরক্ষিত নোট শুনুন",
            "“কাজ যোগ করো বাজার করা” — অফলাইন To-do তালিকায় যোগ করুন",
            "“আমার কাজ কী?” / “কাজ শেষ” — কাজ দেখুন ও সম্পন্ন করুন",
            "“Happy-কে SMS কর ...” — SMS খসড়া খুলুন, Send আপনি চাপুন",
            "“ভলিউম ৫০” — শব্দের মাত্রা ঠিক করুন",
            "“ব্রাইটনেস ৫০” — স্ক্রিনের আলো ৫০% করুন",
            "“স্ক্রিনে কী লেখা আছে?” — দৃশ্যমান লেখা শুনুন",
            "“চাপ দাও Search” — দৃশ্যমান লেখা/বোতাম খুঁজে চাপ দিন",
            "“টাইপ কর হ্যালো” — সক্রিয় লেখার ঘরে লিখুন",
            "“Floating Orb চালু করুন” — স্ক্রিনে ভাসমান Jarvis বাটন দেখান (অনুমতি প্রয়োজন)",
            "“হোমে যাও” / “ব্যাক যাও” — নেভিগেশন"
        )
        examples.forEach { item ->
            val line = label("•  $item", 13f, Color.rgb(218, 228, 241), false)
            line.setPadding(0, dp(9), 0, dp(3))
            commands.addView(line)
        }
        root.addView(commands)
        root.addView(space(18))
        root.addView(label("Jarvis AI  •  Version 1.4.2", 11f, muted, false).apply { gravity = Gravity.CENTER })
        root.addView(label("কিছু কাজের জন্য ইন্টারনেট প্রয়োজন। ফোন নিয়ন্ত্রণে দেওয়া অনুমতিগুলো আপনার নিয়ন্ত্রণে থাকবে।", 11f, muted, false).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), 0)
        })
        setContentView(scroll)
        refreshAccessibilityStatus()
        refreshContactStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::accessibilityStatus.isInitialized) refreshAccessibilityStatus()
        if (::contactStatus.isInitialized) refreshContactStatus()
    }

    private fun refreshAccessibilityStatus() {
        val component = ComponentName(this, JarvisAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.any { it.equals(component.flattenToString(), ignoreCase = true) } == true
        accessibilityStatus.text = if (enabled) "●  অনুমতি চালু আছে" else "○  অনুমতি এখনো চালু হয়নি"
    }

    private fun refreshContactStatus() {
        contactStatus.text = if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) "● কন্টাক্ট অনুমতি চালু আছে" else "○ কন্টাক্ট অনুমতি প্রয়োজন"
    }

    private fun restartJarvisForVoiceChange(gender: String) {
        status.text = "$gender কণ্ঠ সেট করা হয়েছে। Jarvis নতুন কণ্ঠে চালু হচ্ছে..."
        stopService(Intent(this, JarvisService::class.java))
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val intent = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_START)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                status.text = "$gender কণ্ঠ নির্বাচন করা হয়েছে।"
            } catch (e: Exception) {
                status.text = "কণ্ঠ পরিবর্তন হয়েছে। Jarvis চালু করতে বাটনে চাপ দিন।"
            }
        }, 500)
    }

    private fun startJarvisService() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), audioRequest)
            return
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), cameraRequest)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), notificationRequest)
            return
        }
        try {
            val intent = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            status.text = "Jarvis চালু হচ্ছে। নোটিফিকেশন থেকে অবস্থা দেখুন।"
            toggle.text = "✓  Jarvis চালু করার অনুরোধ পাঠানো হয়েছে"
        } catch (e: Exception) {
            status.text = "চালু করা যায়নি: ${e.message}"
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == contactsRequest) { refreshContactStatus() }
        else if ((requestCode == audioRequest || requestCode == notificationRequest) &&
            grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startJarvisService()
        } else if (requestCode == cameraRequest) {
            // Camera permission is optional; start voice assistant even if it is denied.
            try {
                val intent = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_START)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                status.text = "Jarvis চালু হচ্ছে। টর্চের জন্য ক্যামেরা অনুমতি প্রয়োজন।"
                toggle.text = "✓  Jarvis চালু করার অনুরোধ পাঠানো হয়েছে"
            } catch (_: Exception) {
                status.text = "Jarvis চালু করা যায়নি। আবার চেষ্টা করুন।"
            }
        } else if (requestCode == audioRequest || requestCode == notificationRequest) {
            status.text = "Jarvis চালাতে প্রয়োজনীয় অনুমতি দিন।"
        }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(17), dp(17), dp(17), dp(17))
        background = rounded(panel, 20)
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun actionButton(value: String, color: Int, textColor: Int, action: () -> Unit): TextView =
        TextView(this).apply {
            text = value
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            setTypeface(typeface, Typeface.BOLD)
            background = rounded(color, 15)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(52))
        }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun space(height: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
