# 📷 SonyTransfer

**Lightweight, Material You Android app to transfer photos & videos from Sony cameras via Wi-Fi (PTP/IP).**

Built as a reliable replacement for Sony's Imaging Edge Mobile (IEM), which suffers from severe background crash bugs on modern Android / ColorOS / HyperOS devices.

## ✨ Features

- 🎨 **Material You (Material 3)** — Android 12+ wallpaper Dynamic Color, Light/Dark/System themes, Edge-to-Edge layout
- 🌍 **Multi-Language** — Follows system language by default (English, 简体中文, 繁體中文, 日本語) with in-app switcher
- 📱 **In-App QR Connect & Auto-Connect** — Scan the camera's QR code once (`W01:` & standard `WIFI:` supported) to save credentials; auto-detects nearby saved camera hotspots and cleanly releases camera Wi-Fi on disconnect so your phone regains internet immediately
- 🖼️ **Full-Screen Photo Viewer + EXIF** — Swipeable viewer with pinch-to-zoom, Sony `.ARW` embedded preview extraction, and full shooting EXIF (aperture, shutter speed, ISO, focal length, camera/lens)
- 📅 **Date Grouping & Smart Selection** — Grouped by capture date with per-day toggle, format filter chips (`All / New / JPG / RAW / Video`), one-tap **Select Undownloaded**, and type-specific selection
- ✅ **Dual-Layer Deduplication** — Automatically dims already-downloaded items by checking both download history and your destination folder
- 🚀 **Per-File Speed, ETA & Resilient Streaming** — Live per-file speed & remaining time, 2GB+ streaming downloads without OOM, Foreground Service + WakeLock/WifiLock keep-alive, anti-mistouch cancellation ("Stop After Current File"), 12s stall watchdog, and automatic reconnect & queue resumption
- 📁 **Custom Download Location** — Default `DCIM/SonyTransfer` (preserving original `DATE_TAKEN`), presets (`Pictures/SonyTransfer`, `DCIM/Camera`), optional `YYYY-MM-DD` subfolders, and arbitrary SAF folders
- 🔐 **Permission & Background Keep-Alive Center** — Built-in status indicators and direct system triggers (including OEM "Unrestricted Background Activity" / ignore battery optimizations)

## 📱 Supported Cameras

Any Sony camera supporting **"Send to Smartphone"** over **PTP/IP (ISO 15740, port 15740)**:

- **ZV-E10** (original, firmware v2.02) — primary target & test platform
- ZV-1, ZV-1F
- α6000 / α6100 / α6300 / α6400 / α6500 / α6600
- α7 / α7R / α7S / α9 series (with Send to Smartphone over Wi-Fi)
- RX100 / RX10 series

> **Note:** ZV-E10 II and newer cameras using Creators' App may not need this tool.

## 🏗️ Clean Reference Architecture

Designed so each subsystem lives in a clean, readable, self-contained Kotlin file:

- `ptp/SonyCameraClient.kt` — Priority-scheduled PTP/IP client with streaming `GetObject`
- `ptp/ExifHelper.kt` — JPEG & Sony `.ARW` EXIF parser + embedded RAW preview extractor
- `wifi/SonyQrParser.kt` — Sony `W01:` & standard `WIFI:` QR payload parser
- `wifi/CameraWifiManager.kt` — `WifiNetworkSpecifier` direct connect, nearby detection & clean Wi-Fi release
- `storage/MediaSaver.kt` — Unified MediaStore + SAF streaming writer & destination scanner
- `storage/DownloadHistoryStore.kt` & `PendingQueueStore.kt` — Dual-layer dedup & crash/disconnect queue resume
- `service/DownloadForegroundService.kt` — Foreground progress notification + WakeLock/WifiLock keep-alive
- `ui/` — Material You screens (`ConnectScreen`, `QrScannerScreen`, `GalleryScreen`, `PhotoViewerScreen`, `TransferSheet`, `SettingsScreen`)

## 📚 Third-Party Libraries

This project incorporates modified source code from:

- **[libptp](https://github.com/Fimagena/libptp)** — Java implementation of PTP/IP protocol (ISO 15740).  
  Copyright (C) 2017 Fimagena. Licensed under **GNU LGPL v2.1** (see [`libptp-LGPL-2.1.txt`](libptp-LGPL-2.1.txt)).  
  Located in `app/src/main/java/com/fimagena/libptp/`, modified for streaming `GetObject` and clean timeout/cancellation handling. All libptp modifications are released under LGPL v2.1.

## 🛠️ Local Build & Signing

```bash
# Run JVM unit tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Build signed release APK (requires local keystore.properties, gitignored)
./gradlew assembleRelease
```

## 📄 License

MIT (application code); LGPL 2.1 (`libptp` directory).
