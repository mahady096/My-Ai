# Jarvis development roadmap

This roadmap grows Jarvis incrementally while preserving the currently working wake-word, locked-screen foreground service, and existing command routing.

## Product principles

- Offline-first for device actions: do not send local device commands to the AI backend.
- Use Gemini through the existing Supabase Edge Function only for questions and tasks that need online reasoning.
- Ask for confirmation before sending messages, placing calls, deleting files, or performing other consequential actions.
- Never claim an action succeeded unless Android reports success or the user confirms it.
- Keep permissions minimal and explain why each permission is needed.
- Ship small changes; build and test after each phase.

## Phase 0 — stability and diagnostics

- Preserve wake words: হেই জার্ভিস, হায় জার্ভিস, জার্ভিস, Hey Jarvis, Hi Jarvis.
- Preserve foreground microphone service and locked-screen behavior.
- Add clear diagnostics for speech recognition, TTS voice selection, and Accessibility availability.
- Test Bengali and English command variants and invalid inputs.

## Phase 1 — offline device control

- Improve app launching by resolving installed launcher activities rather than maintaining a short hard-coded app list.
- Add offline commands for flashlight, volume, brightness settings page, Wi-Fi/Bluetooth settings pages, battery status, date/time, timer, and alarm where Android permits.
- Add contacts lookup and open the dialer with a selected contact; require explicit confirmation before a call.
- Keep unsupported settings changes as guided Android Settings actions instead of silently pretending they were changed.

## Phase 2 — communication

- Improve WhatsApp contact search and voice-message composition.\n- Added future-tense Bengali parsing for combined WhatsApp requests; send remains user-confirmed.\n- Added contact-aware SMS draft flow; user manually taps Send.
- Add SMS composition and open the system messaging app with recipient and draft text prefilled where supported.
- Read back message content and require confirmation before sending.
- Do not silently send or expose message contents in logs.

## Phase 3 — notification assistant

- Add an opt-in Notification Listener service.
- Let the user choose which apps can be read aloud.
- Provide private mode, sender-only announcements, and a spoken pause/stop command.
- Never read sensitive notification content aloud by default while the phone is locked.

## Phase 4 — memory and personal secretary\n\nImplemented initial local notes and relative-time reminders in v0.9.8: notes use app-private storage; reminders use Android AlarmManager and local notifications. The next increment should add a notes management screen, edit/delete individual notes, calendar-time reminders, and boot rescheduling.

- Added local user-approved notes, relative-time reminders, dashboard preview, and clear-all confirmation in v0.9.8.\n- Still planned: individual note edit/delete, calendar-time reminders, reminder rescheduling after reboot, routine builder, floating assistant, and preferences UI.
- Store local data on-device; provide view, edit, export, and delete controls.
- Use Android AlarmManager/notifications for reminders; do not depend on AI or network for scheduled local reminders.
- Ask before storing personal details or creating recurring actions.

## Phase 5 — routines and automation

- Add user-created routines such as “অফিসে যাচ্ছি” with a preview of each action.
- Support only bounded, understandable actions; require confirmation for sensitive actions.
- Use Accessibility only for user-requested visible UI actions and report when an app blocks automation.

## Phase 6 — camera and files

- Add explicit camera capture/image selection and online image understanding when requested.
- Add local file search and document opening with user-granted access.
- Keep file contents local unless the user explicitly asks to send them to online AI.

## Phase 7 — floating assistant and polish

- Add an optional floating shortcut with a clear on/off control.
- Improve dashboard, language/voice settings, diagnostics, and battery-use controls.
- Keep background microphone behavior transparent through the foreground notification.

## Validation checklist for every release

1. Build succeeds in GitHub Actions.
2. App installs and opens on the user's Android phone.
3. Wake words work with app open, minimized, and screen locked.
4. Existing commands still work.
5. New command works in Bengali and English where applicable.
6. Offline actions work with mobile data and Wi-Fi disabled.
7. Sensitive actions request confirmation.
8. No secrets or private message content are committed to the repository.


## Phase 4.5 — offline task manager (v0.9.9)

- Added app-private to-do storage, bounded to 100 tasks.
- Added Bengali/English voice commands to add, list, complete-next, and clear completed tasks.
- Added pending task preview to the dashboard.
- No cloud or plugin runtime is involved; commands stay local.
