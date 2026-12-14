<p align="center">
  <img src="assets/freaky-logo.svg" width="96" height="96" alt="Freaky">
</p>

<h1 align="center">Freaky</h1>

<p align="center">
  An Android assistant that actually uses your phone.<br>
  Talk or type. Freaky opens the app, taps through it, and tells you the result.
</p>

<p align="center">
  <a href="#getting-started">Getting started</a> ·
  <a href="#what-it-can-do">Features</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#requirements">Requirements</a>
</p>

---

Freaky is a voice and chat assistant for Android. It answers questions, controls device
settings and works inside other apps the way you would: it reads the screen through the
Accessibility service, decides the next step with Gemini, and taps, types and scrolls until
the job is done. Simple commands run on the device with no network call.

> **Work in progress.** Freaky is developed and tested on a single vivo phone running
> Android 17. Expect rough edges on other devices and launchers.

## What it can do

- **Power button and "Hey Freaky".** Long-press power or say the wake word; a glowing overlay
  opens over whatever you are doing and starts listening. The wake word runs offline (Vosk).
- **Works inside apps.** "Open Smart Remote, select the Blue Star AC and switch it on" is
  carried out step by step, with a Dynamic Island style card showing progress and a Stop button.
- **Remembers routes.** A task that worked once is replayed next time, checked against the
  screen; if something changed, Freaky re-plans and saves the corrected route.
- **Asks only when it matters.** Sending, paying, deleting and account changes need your OK,
  by voice or with Yes/No buttons. A message is confirmed right before Send is tapped.
- **Calls the right person.** If a name matches several contacts, Freaky lists them and
  listens for "the second one" or a name.
- **Reads your chats.** "Open WhatsApp and summarise my unread messages" opens the Unread
  filter and gives a short summary. Notifications can be read and replied to in the background.
- **Device control.** Wi-Fi, Bluetooth, data, hotspot, airplane mode, flashlight, volume,
  brightness, DND, alarms, timers, screenshots and screen recording.
- **Live answers.** Questions about current events are answered from web search, not from
  stale model memory.
- **Memory.** "My name is ..." and other facts are kept across restarts and used in answers.
- **English, Tamil and Thanglish.** Replies follow the language of each message. Tamil and
  Thanglish are spoken by the native Tamil voice; English uses a deep British male voice.
- **Chat history.** Conversations are saved with AI-written titles and can be searched.

## How it works

- **Fast path:** `FreakyCommandHandler` recognises common commands on the device (toggles,
  alarms, calls, memory) with no API cost.
- **Routing:** anything else goes to `FreakyGeminiClient.routeCommand`, which must return one
  strict JSON action from a fixed list. Model output is validated and never executed as code.
- **Automation:** `FreakyAutomationAgent` captures the accessibility tree and a screenshot,
  asks the planner for one action, performs it, and repeats - with a goal check every step,
  a progress note, a stuck detector and a step limit.
- **Safety:** `FreakySafety` decides what needs confirmation; a question never changes device
  state.
- **Overlay:** `FreakyVoiceInteractionService` hosts the power-button overlay; the same
  controller drives the main app, so both behave identically.

## Requirements

| Requirement | Details |
| --- | --- |
| **Android** | 8.0 (API 26) or newer; developed on Android 17 |
| **Gemini API key** | Pasted in Settings > AI brain. A Groq or second Gemini key can be added as backup |
| **Accessibility** | "Freaky Device Control" must be enabled for in-app automation |
| **Default assistant** | Optional, for the power-button overlay |
| **Microphone** | For voice input and the offline wake word |

## Getting started

1. **Build:** open the project in Android Studio, or run

   ```sh
   ./gradlew assembleDebug
   ```

   The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
2. **Install:** `adb install -r -t app-debug.apk`.
3. **Enable Device Control:** Settings > Accessibility > Freaky Device Control. Sideloaded
   apps may first need "Allow restricted settings" from the app info page.
4. **Add your key:** open Freaky > Settings > AI brain and paste a Gemini API key.
5. **Optional:** set Freaky as the default digital assistant and turn on "Hey Freaky".

### Troubleshooting

- After every reinstall, Android turns Device Control off again; re-enable it.
- If a task stops early, the last run is traced in the app's `files/last_task.txt`.

## Legal

Freaky is an independent project, not affiliated with or endorsed by Google, vivo, Meta or
any app it can control. App names are used only to describe compatibility.

## License

No license has been chosen yet. All rights reserved by the Freaky authors until one is added.
