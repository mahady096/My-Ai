package com.mahady.jarvis

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var accessibilityStatus: TextView
    private lateinit var toggle: Button
    private val audioRequest = 71
    private val notificationRequest = 72

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(28, 36, 28, 36)
            setBackgroundColor(0xFF07111F.toInt())
        }
        val title = TextView(this).apply {
            text = "J A R V I S"
            textSize = 30f
            setTextColor(0xFF54D6FF.toInt())
            gravity = android.view.Gravity.CENTER
        }
        status = TextView(this).apply {
            text = "Jarvis প্রস্তুত।"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = android.view.Gravity.CENTER
            setPadding(0, 28, 0, 20)
        }
        toggle = Button(this).apply {
            text = "🎧 Hey Jarvis চালু করুন"
            textSize = 18f
            setOnClickListener { startJarvisService() }
        }
        val stop = Button(this).apply {
            text = "⏹ Jarvis বন্ধ করুন"
            setOnClickListener {
                stopService(Intent(this@MainActivity, JarvisService::class.java))
                status.text = "Jarvis বন্ধ করা হয়েছে।"
                toggle.text = "🎧 Hey Jarvis চালু করুন"
            }
        }
        val accessibilityTitle = TextView(this).apply {
            text = "ফোন কন্ট্রোল অনুমতি"
            textSize = 18f
            setTextColor(0xFF54D6FF.toInt())
            gravity = android.view.Gravity.CENTER
            setPadding(0, 28, 0, 8)
        }
        accessibilityStatus = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = android.view.Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }
        val accessibilityButton = Button(this).apply {
            text = "Accessibility সেটিংস খুলুন"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        val help = TextView(this).apply {
            text = "অনুমতি চালু করলে Jarvis দৃশ্যমান স্ক্রিনের লেখা পড়তে, স্ক্রল করতে এবং আপনার নির্দেশে দৃশ্যমান বোতামে ক্লিক করতে পারবে। সংবেদনশীল কাজের জন্য আলাদা নিশ্চিতকরণ লাগবে।"
            textSize = 14f
            setTextColor(0xFFB8C7D9.toInt())
            gravity = android.view.Gravity.CENTER
            setPadding(0, 20, 0, 0)
        }
        root.addView(title)
        root.addView(status)
        root.addView(toggle)
        root.addView(stop)
        root.addView(accessibilityTitle)
        root.addView(accessibilityStatus)
        root.addView(accessibilityButton)
        root.addView(help)
        setContentView(root)
        refreshAccessibilityStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::accessibilityStatus.isInitialized) refreshAccessibilityStatus()
    }

    private fun refreshAccessibilityStatus() {
        val component = ComponentName(this, JarvisAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')
            ?.any { it.equals(component.flattenToString(), ignoreCase = true) } == true
        accessibilityStatus.text = if (enabled) "অনুমতি চালু আছে।" else "এখনো অনুমতি চালু করা হয়নি।"
    }

    private fun startJarvisService() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), audioRequest)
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
            toggle.text = "Jarvis চালু আছে"
        } catch (e: Exception) {
            status.text = "চালু করা যায়নি: ${e.message}"
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if ((requestCode == audioRequest || requestCode == notificationRequest) &&
            grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startJarvisService()
        } else if (requestCode == audioRequest || requestCode == notificationRequest) {
            status.text = "Jarvis চালাতে প্রয়োজনীয় অনুমতি দিন।"
        }
    }
}