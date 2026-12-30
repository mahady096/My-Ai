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