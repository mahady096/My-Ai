# My-Ai (Jarvis)

Personal Bangla/English voice assistant for Android.

## Important: reconstruct main service source

If `app/src/main/java/com/mahady/jarvis/JarvisService.kt` looks wrong, rebuild it:

```bash
bash build-helpers/assemble-jarvis-service.sh
```

This writes the **v0.9.0 intent-router** version (system commands vs AI chat).

## Build APK

GitHub Actions builds on every push to `main` (after assembling the service file).

Or open the project in Android Studio after running the assemble script.
