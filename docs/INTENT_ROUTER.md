# Intent router improvements (v0.9.0)

## Problem
Previously Jarvis used a long, fragile `when` of `contains(...)` checks.
Natural Bangla/English commands often missed the system branch and were
sent to the cloud AI, which then invented answers instead of controlling
the phone. The reverse also happened: chat questions sometimes matched a
device keyword accidentally.

## Fix
`handleCommand()` now routes in three clear layers:

1. **Strong system intents** (time, battery, volume, call, scroll, back,
   home, timer, alarm, settings pages, Wi‑Fi, Bluetooth, SMS).
2. **App / messaging** (WhatsApp flow, YouTube, Chrome, Camera, generic
   "খোলো …" / "open …").
3. **Cloud AI fallback** only for real questions/chat.

Additional safeguards:
- `looksLikeFailedSystemCommand()` — if the phrase clearly sounds like a
  phone action but no handler matched, Jarvis says so instead of asking
  the LLM to invent a device action.
- AI requests now send `mode=chat` + a hint that device control is
  already handled on-device.
- More Bangla aliases for common commands (কয়টা বাজে, চার্জ কতটুকু, …).
- Camera/Gallery try multiple package names (OEM differences).

## Still recommended next steps
- Teach the Supabase Edge Function to return structured tool calls
  (e.g. `{ "action": "open_app", "name": "…" }`) so the LLM can request
  device actions safely.
- Expand Accessibility actions (tap by text, type into fields) and wire
  them only behind confirmation for sensitive steps.
