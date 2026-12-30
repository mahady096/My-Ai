# Jarvis vs Maya Ai — realistic parity plan

Maya Ai (getmaya.online) is a commercial product with cloud agentic automation,
many prebuilt tools, Hindi/English UX, optional Termux coding, vision, and paid
licensing. Jarvis is your open project focused on **Bangla + English**, offline
device control first, and Gemini only for questions.

Full 1:1 parity in one update is not realistic. The goal is **Maya-like usefulness
for daily phone control**, not copying every marketing feature.

## Already in Jarvis (≈ v0.9.6+)

- Wake word + foreground mic service
- Time, date, battery, volume, brightness (with WRITE_SETTINGS)
- Flashlight, alarm, timer
- Smart call via contacts + dialer confirmation
- WhatsApp contact/message flow (Accessibility assist)
- SMS draft intent
- Open installed apps by name (launcher search)
- Scroll / back / home via Accessibility
- Cloud AI for general questions (Supabase + Gemini)

## Added in this Maya-step update

- **Read screen** (Accessibility text snapshot) — BN/EN
- **Click by visible text** — BN/EN
- **Type into focused field** — BN/EN
- **Silent / vibrate / ringer** modes
- **Maps navigation** to a place name
- **YouTube / music search & play** intent
- Broader direct-command keywords so wake word is less required

## Still not Maya (later phases)

| Maya-style feature | Why it is hard | Jarvis path |
|---|---|---|
| Auto answer calls by voice | Needs Telephony + careful UX | Optional later with CALL permissions |
| Deep multi-step agent (Instagram automation etc.) | Fragile Accessibility scripts | User macros + confirm each step |
| Screen/camera vision understanding | Needs vision model + privacy UX | Explicit photo → AI only when asked |
| Long-term cloud memory UI | Product + server | Local notes/preferences first |
| Build apps via Termux | External toolchain | Out of scope unless you want it |
| 450+ tools | Years of product work | Grow suite by suite |

## Principles (do not break)

1. Offline for device actions; AI only for questions.
2. Confirm before call/send.
3. Bangla and English aliases for every new command.
4. Never claim success unless Android reports it.
