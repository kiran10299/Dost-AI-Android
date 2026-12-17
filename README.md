# DostAI-Assistant (Native Kotlin Android Digital Assistant & Multi-Device OS)

<div align="center">

[![Download Latest APK](https://img.shields.io/badge/Download_APK-v1.8_Signed_Release-10b981?style=for-the-badge&logo=android&logoColor=white)](https://github.com/kiran10299/Dost-AI-Android/releases/latest/download/DostAI-Assistant.apk)
[![Build APK CI](https://github.com/kiran10299/Dost-AI-Android/actions/workflows/build-apk.yml/badge.svg)](https://github.com/kiran10299/Dost-AI-Android/actions/workflows/build-apk.yml)
[![Launch Web OS](https://img.shields.io/badge/Web_OS-Dost.ai_Live-38bdf8?style=for-the-badge&logo=googlechrome&logoColor=white)](https://kiran10299.github.io/dost-ai.html)
[![Kotlin Android](https://img.shields.io/badge/Kotlin-Android_8--14-7f52ff?style=for-the-badge&logo=kotlin&logoColor=white)](https://github.com/kiran10299/Dost-AI-Android)

</div>

A native Kotlin Android Digital Assistant (`com.kiran.dostai`) that replaces the default system assistant, wakes hands-free via voice or **Long-Press Volume Up**, launches native OTT/messaging apps first with automatic browser fallback, controls device hardware settings, learns custom spoken shortcuts over time, and syncs memories and commands across your **Phone, Windows PC, Web Browser, and Smart Speakers**.

---

## Multi-Device Fleet Architecture

```mermaid
flowchart LR
    Phone["Android App (Kotlin)\nDefault Assistant + Vol-Up Accessibility\nCall-Safe Wake Listener + HUD"]
    Bus["ntfy.sh Fleet Bus\nSHA-256 Topic: dost_fleet_..."]
    PC["Windows / Linux Agent (Python)\ndost_device_agent.py\nApp Launcher + Antigravity SDK"]
    Worker["Cloudflare Edge Worker\ndost-proxy-worker.js\nLLM Proxy + /api/spotify + /api/sync"]
    WebOS["Web Dost.ai OS\nkiran10299.github.io/dost-ai.html\nKnowledge Graph + Oscilloscope"]

    Phone <-->|"SSE / HTTPS"| Bus
    Bus <-->|"SSE / HTTPS"| PC
    Bus <-->|"SSE / HTTPS"| WebOS
    Phone <-->|"/api/sync & /api/spotify"| Worker
    WebOS <-->|"/api/sync & /api/spotify"| Worker
```

---

## Key Capabilities & Voice Commands

| Module | What It Does | Example Voice / Tap Commands |
| :--- | :--- | :--- |
| **Animated Holographic HUD & Widget** | Custom 60 fps canvas **`VoiceOrbView`** reactive voice visualizer popup (`AssistActivity`), sleek dark-glass cards, Home Screen Quick-Ask widget (`DostWidgetProvider`), and visual Memory & Shortcut Vault manager. | Tap Home Widget / Hold Vol-Up |
| **Auto-OTA & Morning Briefing** | Automatically checks GitHub Releases `version.json` on app open, downloads updates with notification + progress bar, and launches the installer (`FileProvider`). Say `"Good morning"` for spoken Weather + Battery + Headlines. | *"Good morning"* / Automatic OTA |
| **Phone ↔ PC Remote Control** | Remotely lock your Windows workstation, toggle media play/pause/mute/volume, and sync clipboards bidirectionally between Phone and PC over your `dost_fleet_` bus. | *"Lock my PC"* · *"Push clipboard to PC"* |
| **Native Triggers** | Registers as Android **Default Digital Assistant** (`VoiceInteractionService`), **Quick Settings Tile**, floating dark-glass overlay (`AssistActivity`), and **Long-Press Volume Up (`520ms`)** Accessibility trigger with silent audio-focus management. | Hold Power / Swipe Corner / Hold Vol-Up / Say *"Hey Dost"* |
| **App-First OTT Launcher** | Checks installed native Android packages (`Netflix`, `Amazon Prime Video`, `YouTube`, `JioHotstar`, `Disney+`, `SonyLIV`, `ZEE5`, `Spotify`, `WhatsApp`, `Telegram`) before falling back cleanly to browser search/playback. Resolves YouTube `watch?v=...` directly. | *"Open Netflix and play India's Got Latent"* · *"Play lo-fi on YouTube"* |
| **Hardware & Settings Control** | Hands-free system settings control including lock screen via Accessibility, alarms (`9 p.m.` / `07:30`), countdown timers, brightness `%`, volume `%`, silent/vibrate/ring, torch, Wi-Fi/Bluetooth/Battery panels, and recursive-descent math. | *"Set alarm at 9 pm"* · *"Reduce brightness to 30%"* · *"Lock my phone"* |
| **Contacts, Calls & Email** | Looks up device contacts cleanly to place phone calls, start WhatsApp chats/calls, compose Gmail/Email drafts, and announce on Google Home / Nest speakers via Home Assistant TTS or Spotify Connect. | *"Call Mom"* · *"Email Rahul about meeting"* · *"Play chill mix on Google Home"* |
| **Self-Learning Memory & Cloud Sync** | Saves explicit notes, passive personal preferences, custom spoken shortcuts (`"whenever I say X do Y"`), and usage-ranked Quick Chips. Syncs bi-directionally with PC & Web (`dost-ai.html`) via `/api/sync`. | *"Whenever I say focus mode set brightness to 40%"* · *"Remember that..."* · *"Sync memory"* |
| **Call-Safe & Battery Saver** | Event-driven `BroadcastReceiver` automatically pauses background speech capture when the screen turns off, during active phone calls, or when battery drops ≤ 15% without charging. Zero looping beeps. | Automatic zero-drain standby |

---

## Direct APK Download & 3-Step Setup

1. **Install Signed Release APK on Android (8.0+ / API 26–34):**  
   Download **[DostAI-Assistant.apk (v1.8 Signed Release)](https://github.com/kiran10299/Dost-AI-Android/releases/latest/download/DostAI-Assistant.apk)** *(if upgrading from an older debug v1.x build, uninstall that debug app once first — every v1.8+ build uses the same persistent Release certificate for smooth in-place Auto-OTA)*.
2. **Allow Restricted Settings Once (Android 13–15) & Grant Permissions:**  
   Open **Dost.ai OS** → tap **0. Allow Restricted Settings** (tap `⋮` → **Allow restricted settings** in Android App Info), then enable **1. Vol-Up Hold**, **2. Default Assist**, **3. Overlay**, **4. Unrestricted**, **5. Brightness**, and **6. Contacts/Call**.
3. **Link Your Multi-Device Fleet (`kiran10299.github.io` ↔ PC ↔ Phone):**  
   Enter your Account Email (`kiran10299@gmail.com`), Private Fleet Sync Passphrase, optional Groq/Gemini key, and your Cloudflare Worker URL → tap **Save Fleet & AI Settings** → tap **Sync Memories with PC & Web**.

> Compiled cleanly via GitHub Actions (`.github/workflows/build-apk.yml`) with JDK 17 + Gradle 8.7. See [kiran10299.github.io/dost-ai.html](https://kiran10299.github.io/dost-ai.html) for the matching Web OS, Windows Python Fleet Agent (`device-agent/`), and Cloudflare Worker proxy (`cloudflare-worker/`).
