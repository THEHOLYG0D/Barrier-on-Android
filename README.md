# Barrier Android (Root)

A native Android client for [Barrier](https://github.com/debauchee/barrier) / InputLeap / Deskflow, using root (`/dev/uinput`) for low-latency, hardware-level mouse and keyboard input.

## Features

- **Native Mouse & Keyboard (`/dev/uinput`):** Real Android mouse cursor (`EV_REL`), full keyboard + Numpad with automatic NumLock sync, and scroll wheel.
- **Orientation Support:** `Auto`, `Portrait`, and `Landscape` modes to match X/Y screen dimensions.
- **Scrcpy-Style Shortcuts:**
  - **Middle-click** / `Alt + H` → Home
  - **Right-click** / `Alt + B` → Back
  - **4th-click** / `Alt + S` → Recents
  - **5th-click** / `Alt + M` → Menu
  - `Alt + P` → Power, `Alt + Up/Down` → Volume
- **Clipboard Sync (`DCLP`):** Syncs copied text between your PC and Android.
- **Auto-Reconnect & Wake Options:** Automatic reconnection on drop, wake-on-cursor-enter (`CINN`), or optional **Keep screen on while connected**.
- **Soft Keyboard Suppression:** Automatically hides the on-screen keyboard while connected and restores your setting on disconnect.

## Requirements

- Rooted Android device (KernelSU / Magisk) with `/dev/uinput` access
- Barrier Server running on your PC (port `24800` by default)

## Building

```bash
./gradlew assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
