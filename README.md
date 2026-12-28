<p align="center">
  <img src="assets/freaky-logo.svg" width="112" height="112" alt="Freaky">
</p>

<h1 align="center">Freaky</h1>

<p align="center">
  <b>An Android assistant that actually uses your phone.</b><br>
  Talk or type. Freaky opens the app, taps through it, and tells you the result.
</p>

<p align="center">
  <a href="https://github.com/sharvan-m/FREAKYYY/releases/latest"><img src="https://img.shields.io/badge/version-3.0-8E7CFF?style=flat-square" alt="Version 3.0"></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+"></a>
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.2"></a>
  <a href="https://developer.android.com/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-UI-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose"></a>
  <a href="https://ai.google.dev"><img src="https://img.shields.io/badge/Gemini-powered-FF7AD9?style=flat-square&logo=googlegemini&logoColor=white" alt="Gemini powered"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-5CE1FF?style=flat-square" alt="MIT License"></a>
</p>

<p align="center">
  <a href="https://github.com/sharvan-m/FREAKYYY/releases/latest/download/Freaky.apk"><b>⬇ Download APK (v3.0, 43 MB)</b></a>
</p>

<p align="center">
  <a href="#download">Download</a> ·
  <a href="#features">Features</a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#privacy--safety">Privacy</a> ·
  <a href="#roadmap">Roadmap</a> ·
  <a href="#contributing">Contributing</a>
</p>

---

Most phone assistants stop at "here's a web result". Freaky keeps going: it reads the screen
through Android's Accessibility service, decides the next step with Gemini, and taps, types and
scrolls inside real apps until the job is done, then answers in a few words.

```text
You:     Open Smart Remote, select the Blue Star AC and turn it on
Freaky:  AC turned on.

You:     Summarise my unread WhatsApp messages
Freaky:  4 unread chats. Mum asked about dinner, the team moved the meeting to 5.

You:     Call Arun
Freaky:  I found 3 contacts named Arun. Which one?
```

> **Work in progress.** Freaky is built and tested on one vivo phone running Android 17.
> Other phones and launchers may have rough edges; issue reports are welcome.

## Download

**[Download Freaky v3.0 (APK, 43 MB)](https://github.com/sharvan-m/FREAKYYY/releases/latest/download/Freaky.apk)**

One APK for every Android phone running Android 8.0 or newer (ARM and x86, 32- and 64-bit).

1. Download the APK on your phone and open it. Allow "Install unknown apps" for your browser
   or file manager if asked.
2. Open Freaky. A short setup walks you through permissions and the AI key.
3. If Android blocks Device control, open Freaky's App info, tap ⋮ and choose
   **Allow restricted settings**, then try again.

The APK is signed with the project's own release key and contains no API key; you paste your
own free Gemini key during setup.

SHA-256: `c6d588a9b27bb60df1063fe7b3abddb0542c58291e43286f9325a774b0b8e3db`

## Table of contents

- [Download](#download)
- [Features](#features)
- [Getting started](#getting-started)
- [Usage](#usage)
- [How it works](#how-it-works)
- [Project structure](#project-structure)
- [Privacy & safety](#privacy--safety)
- [Roadmap](#roadmap)
- [FAQ](#faq)
- [Contributing](#contributing)
- [License](#license)

## Features

| Feature | What it does |
| --- | --- |
| **Hands-free wake** | Long-press power or say "Hey Freaky". The wake word runs offline (Vosk). |
| **Works inside apps** | Multi-step tasks in any app, with a Dynamic Island style pill around the camera showing progress and a Stop button. |
| **Route memory** | A task that worked is saved by meaning and replayed next time; if the app changed, Freaky re-plans and updates the route. |
| **Asks only when it matters** | Sending, paying, deleting and account changes need a spoken "yes" or a tap. Messages are confirmed right before Send. |
| **Smart calling** | Several contacts with one name? Freaky lists them and listens for "the second one". |
| **Chat summaries** | Unread WhatsApp and SMS conversations summarised in a sentence or two. |
| **Device control** | Wi-Fi, Bluetooth, data, hotspot, airplane mode, flashlight, volume, brightness, DND, alarms, timers, screenshots, screen recording, system update check. |
| **Live answers** | Current facts come from several independent live sources at once, not stale model memory. If one is down, the others answer. |
| **Updates itself** | Freaky looks for new versions, installs them while you are not using it, or shows "New update available". |
| **Memory** | Remembers facts you tell it ("my name is ...") across restarts. |
| **Three languages** | English, Tamil and Thanglish, chosen per message, with natural Tamil voices and a deep English voice. |
| **Chat history** | Saved conversations with AI-written titles and search. |

## Getting started

### Requirements

| Requirement | Details |
| --- | --- |
| **Android** | 8.0 (API 26) or newer; developed on Android 17 (API 37) |
| **Gemini API key** | Free from Google AI Studio; a backup Groq or Gemini key is optional |
| **Accessibility** | "Freaky Device Control" for in-app automation |
| **Microphone** | For voice input and the wake word |
| **Build tools** | Android Studio (its bundled JDK) |

### Build and install

```sh
git clone https://github.com/sharvan-m/FREAKYYY.git
cd FREAKYYY
./gradlew assembleDebug
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
```

`assembleRelease` needs a `keystore.properties` file (not in the repo) with `storeFile`,
`storePassword`, `keyAlias` and `keyPassword`; without it the release APK is built unsigned.

### First run

On first launch Freaky shows a five-step setup: welcome, how it works, permissions,
the AI key, and language. Everything can be changed later in Settings.

## Usage

| Say or type | What happens |
| --- | --- |
| `turn on wifi` | Toggled instantly on the device, no AI call |
| `set an alarm for 6:30` | Alarm created |
| `open Instagram and switch to my other account` | Opens Instagram, switches, stops there |
| `message Priya on WhatsApp saying I'm late` | Writes the message, asks before sending |
| `check for system update` | Opens the updater and reads the result |
| `what's the latest news on ISRO` | Answers from live search |

Tap the island pill while a task runs to see each step; tap outside or swipe up to shrink it.

## How it works

```text
 voice / text
      │
      ▼
 FreakyCommandHandler ──► on-device fast path (toggles, alarms, calls, memory)
      │ not matched
      ▼
 FreakyGeminiClient ────► one strict JSON action from a fixed list
      │
      ▼
 FreakyActionExecutor ──► system action ───┐
      │ UI task                            │
      ▼                                    │
 FreakyAutomationAgent                     │
   loop: screen tree + screenshot          │
         → planner picks one step          │
         → tap / type / scroll             │
         → goal check, progress note       │
      │                                    │
      ▼                                    ▼
 short answer, spoken by FreakySpeaker ◄───┘
```

- Model output is validated JSON and is **never executed as code**.
- The agent checks the goal every step, detects when it is stuck, and stops after 25 steps.
- Successful routes are stored in `FreakyRouteStore` and replayed with a screen check.

## Project structure

```text
app/src/main/java/com/freaky/assistant/
├── FreakyAssistantController.kt      shared brain for app and overlay
├── FreakyAutomationAgent.kt          screen-reading task loop
├── FreakyAccessibilityService.kt     gestures, screen tree, island overlay
├── FreakyGeminiClient.kt             routing, planning, summaries
├── FreakyCommandHandler.kt           on-device command parsing
├── FreakyActionExecutor.kt           carries out routed actions
├── FreakySystemActions.kt            calls, chats, settings, updates
├── FreakyRouteStore.kt               remembered task routes
├── FreakyWakeWordService.kt          offline "Hey Freaky"
├── FreakyVoiceInteractionService.kt  power-button overlay
├── FreakyLanguage.kt, FreakyVoices.kt, FreakySpeaker.kt
└── ui/                               Compose screens and design system
```

## Privacy & safety

- **Your key stays on your phone.** The API key lives only in the app's private storage and is
  sent only to the AI provider.
- **Wake word is offline.** Speech is sent for recognition only after Freaky is woken.
- **No silent sends.** Messages, payments, deletions and account changes always ask first.
- **Approximate location only, and only for the weather.** Asked for the first time you need it, read
  once per question, never kept. Naming a city works without it.
- **No passwords.** Freaky never types passwords or PINs; lock screens are yours to unlock.
- Freaky does not yet recognise *whose* voice it hears; anyone saying the wake word can use it.

See the full [privacy policy](PRIVACY.md).

## Roadmap

- [x] An on/off switch for every permission, and tasks Freaky learns once and repeats faster
- [x] Wake word, power-button overlay, Dynamic Island progress
- [x] Route memory and replay
- [x] English, Tamil and Thanglish
- [ ] Voice lock (respond only to the owner's voice)
- [x] Downloadable APK for every device
- [x] First-launch setup with permissions
- [ ] Testing on more devices and launchers

## FAQ

**Does it need root?** No. It uses the Accessibility service and standard Android APIs.

**Why did Device control turn off?** Some phones, such as vivo, switch it off themselves. Only you can
switch it on again, in Android's Accessibility settings. Freaky never opens or changes Accessibility,
Developer options or similar safety settings during a task.

**Bank or payment app not working?** Some of them refuse to run while any app like Freaky has
Accessibility access. Freaky switches Device control off by itself when one opens. Android lets only you
switch it on again: open Freaky and tap Turn on. If the app still complains, close it from recent apps first.

**Can it be a real system island?** No. Only system apps can draw inside the status bar, so
Freaky draws a compact pill around the camera instead.

## Contributing

Issues and pull requests are welcome. In bug reports, include the phone model, Android version
and what you said or typed. Never put API keys in issues, logs or commits.

## Legal

Freaky is an independent project, not affiliated with or endorsed by Google, vivo, Meta or any
app it can control. App names are used only to describe compatibility.

## License

Freaky is released under the [MIT License](LICENSE).

Copyright (c) 2026 Sharvan M
