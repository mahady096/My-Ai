# My-Ai full assistant integration

Updated: 2026-12-28

## Starting point

The existing My-Ai Android app is retained as the base. Its foreground
microphone service, Bangla/English wake-word aliases, Gemini Edge Function
connection, local command handlers, and continuous-conversation work must
not be replaced without a tested migration.

Upstream reference: https://github.com/judejulius/jarvis
License: GPL-3.0-only. See the repository NOTICE for attribution.

## Integration sequence

1. **Phone-control foundation**
   - Port the upstream Accessibility service and its screen observation/action
     layer as a coherent module, not as isolated snippets.
   - Add a setup screen that explains and links to Android's Accessibility
     settings. The user must enable the service manually.
   - Keep sensitive actions (sending messages, placing calls, payments,
     deleting content) behind an explicit confirmation.

2. **Agent and AI tools**
   - Adapt the upstream tool-calling agent to the existing Gemini backend.
   - Keep the current Supabase Edge Function as the secret-safe gateway.
   - Add bounded steps, cancellation, action logs, and failure recovery.

3. **Memory and context**
   - Add local, user-controlled memory with review, edit, and delete controls.
   - Do not store passwords, API keys, or sensitive personal information.
   - Ask before sending stored personal context to a cloud model.

4. **Voice and conversation**
   - Preserve the working wake-word and foreground service.
   - Add interruption, follow-up context, and configurable conversation timeout.

5. **Web and app workflows**
   - Add web search and multi-step app workflows through explicit tools.
   - Clearly report when Android permissions or app restrictions prevent an action.

## Notification assistant (v0.9.7)\n\n- Optional Android Notification Listener permission; user enables it manually.\n- Recent notification summaries stay in memory on-device and are not sent to the cloud.\n- Sensitive-looking notification content is hidden; while the phone is locked, only app names are announced.\n- WhatsApp message text is opened as a draft; Jarvis does not press Send automatically.\n\n## Build and verification

Every integration step must build in GitHub Actions before an APK is offered.
A successful build is not proof that phone-control permissions or real-device
workflows function; those require a device test.

## Safety and Android limitations

Android Accessibility access is powerful and must be enabled by the user.
Some operations require the phone to be unlocked, may be blocked by the target
app, or require confirmation. The assistant must never claim an action succeeded
unless Android or the target app confirms it.


## v0.9.8 additions

- Local notes: “মনে রাখো ...”, “আমার নোট কী কী?”, and “সব নোট মুছে দাও”. Notes use app-private SharedPreferences and are not uploaded.
- Local relative reminders: “১০ মিনিট পর পানি খেতে মনে করিয়ে দাও”. Android AlarmManager schedules a local notification; it does not require cloud AI or network.
- Dashboard includes a local-memory preview and a clear-all button with a confirmation dialog.
- SMS contact resolution opens an SMS draft only. It never sends automatically.
- Accessibility scrolling has a gesture fallback for apps without scrollable accessibility nodes.
