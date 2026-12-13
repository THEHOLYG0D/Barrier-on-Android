<div align="center">
  <img src="docs/icon.png" alt="Barrier Android Logo" width="110" />
  <h1>Barrier Android</h1>
  <p><strong>Native, low-latency Barrier / InputLeap / Deskflow client for rooted Android devices</strong></p>

  ![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)
  ![Root](https://img.shields.io/badge/Root-KernelSU%20%2F%20Magisk-blue?style=flat-square)
  ![Language](https://img.shields.io/badge/Kotlin%20%2B%20C-uinput-7F52FF?style=flat-square)
  ![Release](https://img.shields.io/badge/Release-v1.0-00D2FF?style=flat-square)
</div>

---

## Overview

**Barrier Android** lets you control your rooted Android device using your PC's mouse and keyboard over LAN—just like a second monitor—by speaking the Barrier TCP protocol and injecting hardware-level events directly through `/dev/uinput`.

## Features

- **Hardware-Level Input (`/dev/uinput`):** Real native Android mouse cursor (`EV_REL`), scroll wheel, and full keyboard + Numpad with automatic NumLock state syncing.
- **Orientation Modes:** `Auto`, `Portrait`, and `Landscape` toggles to keep X/Y coordinates aligned on rotation.
- **Scrcpy-Style Shortcuts:**
  | Input | Action |
  | :--- | :--- |
  | **Middle-click** / `Alt + H` | Home |
  | **Right-click** / `Alt + B` | Back |
  | **4th-click** / `Alt + S` | Recents / App Switch |
  | **5th-click** / `Alt + M` | Menu |
  | `Alt + P` | Power |
  | `Alt + Up` / `Alt + Down` | Volume Up / Down |
- **Clipboard Sync (`DCLP`):** Syncs copied text between your PC and Android.
- **Auto-Reconnect & Wake Options:** Automatically reconnects on drop, wakes the screen on cursor enter (`CINN`), or optionally keeps the screen on while connected.
- **Soft Keyboard Suppression:** Hides the on-screen keyboard while connected and restores your system setting on disconnect.
- **Copyable Logs:** Selectable log view with a one-tap **Copy** button.

## Screenshot

<div align="center">
  <img src="docs/screenshot.png" alt="Barrier Android UI" width="320" />
</div>

## Requirements

- Rooted Android device (KernelSU / Magisk) with `/dev/uinput` access
- **Barrier Server** (or InputLeap / Deskflow in Barrier-compatible mode) running on your PC (default port `24800`)

## Building from Source

```bash
./gradlew assembleDebug
```

The debug APK will be output to `app/build/outputs/apk/debug/app-debug.apk`.

## Known Issues & Limitations

- **Root Required:** Uses `/dev/uinput` via `su`, so a rooted device (KernelSU / Magisk) is required.
- **Android → PC Clipboard:** Android 10+ restricts background apps from reading the clipboard while another app is in focus. PC → Android clipboard sync works anywhere, whereas Android → PC only triggers when Barrier Android is in the foreground.
- **No Visual Edge-Back Arrow:** Android's predictive back arrow animation only renders for `SOURCE_TOUCHSCREEN` swipes. Mouse input (`SOURCE_MOUSE`) triggers `KEY_BACK` directly (via Right-click, `Alt + B`, or edge-drag) without the edge arrow animation.
- **Screen-Edge Jitter:** Resting your PC cursor right on the shared screen border can cause rapid enter/leave switches from minor mouse sensor jitter. Setting a small **Switch delay** in Barrier Server's *Configure Server → Advanced* settings resolves this.
