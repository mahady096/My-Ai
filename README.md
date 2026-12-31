# My-Ai (Jarvis)

Personal Bangla/English voice assistant for Android.

## Build APK

GitHub Actions builds a debug APK on every push to `main`.

1. Wait for the **Build Jarvis APK** workflow to finish.
2. Open the workflow run → **Artifacts** → download `Jarvis-AI-debug-APK`.

You can also open the project in Android Studio and run **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

## Intent router (v0.9.0)

See [docs/INTENT_ROUTER.md](docs/INTENT_ROUTER.md) for how system commands are separated from AI chat.
\n\n## Notification assistant (v0.9.7)\n\nEnable **নোটিফিকেশন পড়ার অনুমতি** in Jarvis, then say **নোটিফিকেশন পড়ো**. Notification summaries are processed locally and are not sent to the AI backend.\n

## Local notes and reminders (v0.9.8)

- Say “মনে রাখো: ...” to store a private note on-device.
- Say “আমার নোট কী কী?” to hear recent notes.
- Say “সব নোট মুছে দাও” to clear saved notes.
- Say “১০ মিনিট পর পানি খেতে মনে করিয়ে দাও” to schedule a local reminder notification. Reminders are scheduled locally and do not need AI or network access.


## Communication and Accessibility improvements (v0.9.8)

- Contact-aware SMS drafts: say “Happy কে SMS কর তুমি কেমন আছো”. Jarvis resolves the saved contact and opens the SMS draft; the user reviews and taps Send.
- Bengali future-tense variants are accepted for combined WhatsApp requests. WhatsApp messages still require spoken confirmation and a manual Send tap inside WhatsApp.
- Scrolling first uses Android accessibility scroll actions, then falls back to a visible swipe gesture when an app does not expose a scroll container.
- Existing wake words, foreground microphone service, lock-screen behavior, Bangla voice, and offline device commands remain the foundation.


## Offline to-do manager (v0.9.9)

- Say “কাজ যোগ করো বাজার করা” to save a task on the phone.
- Say “আমার কাজ কী?” to hear pending tasks.
- Say “কাজ শেষ” to mark the oldest pending task complete.
- Say “সম্পন্ন কাজ মুছে দাও” to remove completed task records.
- Tasks are stored in app-private storage and work without network access.


## Floating Orb and accessibility controls (v1.0.0)

- Enable the optional **Display over other apps** permission from Jarvis settings to show the draggable floating shortcut.
- Tap the orb to open Jarvis; drag it to move; hold it briefly to hide it.
- The orb does not start microphone listening or capture the screen by itself.
- With Android Accessibility enabled, voice commands can read visible screen text, tap a visible label, type into the currently focused/editable field, scroll, go Back, and go Home.
- Accessibility actions depend on the app exposing accessible labels and controls. Some protected or custom-drawn screens may not be readable or tappable.
- Do not use voice tapping for banking, payment, passwords, OTPs, or other sensitive actions. Review the screen before confirming or sending anything.


## Additional offline utilities (v1.0.1)

- Age from a birth date: `বয়স ১৭-০৯-২০২৪`
- Difference between two dates: `দিনের পার্থক্য ০১-০১-২০২৬ ৩১-১২-২০২৬`
- Count words and non-whitespace characters: `শব্দ গণনা কর এখানে আপনার লেখা`
- These calculations run locally on the device and do not require internet.


## Numbered screen understanding (v1.1.0)

- Say “স্ক্রিনের বাটন দেখাও” or “স্ক্রিনের অপশন দেখাও” to hear a short numbered map of visible text and controls.
- Then say “২ নম্বর বাটনে চাপ দাও” to select a visible item by its number.
- Password-field contents are excluded from screen summaries.
- Numbered taps and text-based taps block obvious Send, Delete, Payment, Purchase, OTP, PIN and Password labels. Review sensitive actions yourself on screen.
- This is the first local screen-agent foundation; full AI planning and screenshot-based vision are separate future stages.

## Safe multi-step offline agent (v1.2.0)

- Say: পরিকল্পনা করে করো কাজ যোগ করো বাজার করা তারপর আমার কাজ কী to ask Jarvis to validate and run a short sequence.
- Supports 2–4 steps per plan, separated by তারপর, এরপর, or then.
- The first version only sequences existing local to-do and offline calculation/date/text tools. Unsupported steps are rejected before any step runs.
- Steps are spoken one at a time; no arbitrary code, banking, payment, OTP, password, or automatic message sending is part of this planner.
- Wake-word and background listening behavior are unchanged.


## Voice fallback hardening (v1.2.2)

- If Android's on-device speech recognizer returns any recognition error, including `ERROR_NO_MATCH`, Jarvis switches to the regular Android speech recognizer for the rest of that service session.
- This avoids repeatedly selecting an on-device engine that may not support the configured Bengali locale. The fallback depends on the speech services installed on the phone and may use network access.
- Wake-word aliases are kept specific; generic words such as “service” are not treated as wake words.
