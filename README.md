# 📷 SonyTransfer

**English** | [简体中文](README_zh.md)

**Lightweight, Material You Android app to transfer photos & videos from Sony cameras via Wi-Fi (PTP/IP).**

Built as a reliable replacement for Sony's Imaging Edge Mobile (IEM), which suffers from severe background crash bugs on modern Android / ColorOS / HyperOS devices.

## ✨ Features

- 🎨 **Material You (Material 3)** — Android 12+ wallpaper Dynamic Color, Light/Dark/System themes, Edge-to-Edge layout
- 🌍 **Multi-Language** — Follows system language by default (English, 简体中文, 繁體中文, 日本語) with in-app switcher
- 📱 **In-App QR Connect & Auto-Connect** — Scan the camera's QR code once (`W01:` & standard `WIFI:` supported) to save credentials; auto-detects nearby saved camera hotspots and cleanly releases camera Wi-Fi on disconnect so your phone regains internet immediately
- 🖼️ **Offline Local Photo Manager & Viewer** — Bottom navigation (`Transfer / Photos / Settings`), date-grouped offline gallery with album switcher, Sony `.ARW` embedded preview extraction, pinch-to-zoom, full EXIF sheet, and Scoped-Storage safe delete (synced back to deduplication)
- 🧩 **Optional Codec Extension Packs (Keep Base APK ~2.8 MB)** — On-demand downloadable & 1-tap removable decoder packs from Official (`codecs-v1`), preset mirrors, or your own static HTTP/HTTPS server (all SHA-256 pinned in the main app):
  - **Enhanced Video (`libmpv` + FFmpeg)** — In-app playback for Sony 4K XAVC S (H.264 / 10-bit HEVC) and uncompressed `twos` LPCM audio with automatic HW/SW decode fallback
  - **High-Res RAW (`LibRaw`)** — Progressive full Bayer `.ARW` demosaicing with orientation correction when zooming past the embedded 1.7 MP JPEG
- 📅 **Date Grouping & Smart Selection** — Grouped by capture date with per-day toggle, format filter chips (`All / New / JPG / RAW / Video`), one-tap **Select Undownloaded**, and type-specific selection
- ✅ **Dual-Layer Deduplication & Preview Reuse** — Automatically dims already-downloaded items and copies full-res JPEG/RAW files already fetched during preview without re-transferring over Wi-Fi
- 🚀 **Per-File Speed, ETA & Resilient Streaming** — Live per-file speed & remaining time, 2GB+ streaming downloads without OOM, Foreground Service + WakeLock/WifiLock keep-alive, anti-mistouch cancellation ("Stop After Current File"), 12s stall watchdog, and automatic reconnect & queue resumption
- 📁 **Custom Download Location** — Default `DCIM/SonyTransfer` (preserving original `DATE_TAKEN`), presets (`Pictures/SonyTransfer`, `DCIM/Camera`), optional `YYYY-MM-DD` subfolders, and arbitrary SAF folders
- 🔐 **Permission & Background Keep-Alive Center** — Built-in status indicators and direct system triggers (including OEM "Unrestricted Background Activity" / ignore battery optimizations)

## 📱 Supported Cameras

Any Sony camera whose **"Send to Smartphone"** mode exposes **PTP/IP (ISO 15740, TCP port 15740)**:

- **Verified on real hardware:**
  - **ZV-E10** (original, firmware v2.02) — primary development & test camera
- **Expected compatible (PTP/IP port `15740`, community feedback welcome):**
  - Imaging Edge Mobile-era cameras using PTP/IP: ZV-1, α6100 / α6400 / α6600, α7C, α7 III (updated firmware) / α7R IV / α7S III, α9 II, RX100 VII
- **Not supported:**
  - Older Sony cameras using only legacy HTTP/UPnP APIs (ports `10000` / `64321`) without PTP/IP port `15740` (e.g. α6000, α6300, α7 / α7 II, early RX100 models)

> **Tips:**
> - **Auto-connect tip:** If you previously connected and saved the camera's `DIRECT-...` Wi-Fi manually in Android system WLAN settings, **forget that network** in system settings first and add it via QR scan inside SonyTransfer for reliable silent auto-connect.
> - **Newer models:** ZV-E10 II and newer cameras supported by Sony Creators' App generally do not need this tool.

## 🏗️ Clean Reference Architecture

Designed so each subsystem lives in a clean, readable, self-contained Kotlin file:

- `ptp/SonyCameraClient.kt` — Priority-scheduled PTP/IP client with streaming `GetObject` (>4 GB + Sony upright thumbnail support)
- `ptp/ExifHelper.kt` — JPEG & Sony `.ARW` EXIF parser + embedded RAW preview extractor
- `wifi/SonyQrParser.kt` — Sony `W01:` & standard `WIFI:` QR payload parser
- `wifi/CameraWifiManager.kt` — `WifiNetworkSpecifier` direct connect, nearby detection & clean Wi-Fi release
- `storage/MediaSaver.kt` — Unified MediaStore + SAF streaming writer & destination scanner
- `storage/DownloadHistoryStore.kt` & `PendingQueueStore.kt` — Dual-layer dedup & crash/disconnect queue resume
- `service/DownloadForegroundService.kt` — Foreground progress notification + WakeLock/WifiLock keep-alive
- `local/` — Decoupled offline photo/album browser (`LocalGalleryViewModel`, `LocalMediaRepository`, `LocalMediaModels`)
- `codec/` — Modular optional codec extension manager (`CodecPackManager`, `NativePackLoader`, `RawDecoderEngine`, `MpvPlayerController`, `CodecViewModel`)
- `ui/` — Material You screens (`ConnectScreen`, `QrScannerScreen`, `GalleryScreen`, `LocalGalleryScreen`, `PhotoViewerScreen`, `LocalPhotoViewerScreen`, `VideoPlayerScreen`, `ExtensionManagerScreen`, `TransferSheet`, `SettingsScreen`)

## 📚 Third-Party Libraries

See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for full open-source attributions and license terms, including:

- **[Fimagena/libptp](https://github.com/Fimagena/libptp)** — **LGPL-2.1-or-later** ([libptp-LGPL-2.1.txt](libptp-LGPL-2.1.txt)), located in `app/src/main/java/com/fimagena/libptp/`.
- **[AndroidLibRaw](https://github.com/dburckh/AndroidLibRaw)** / **[LibRaw](https://github.com/LibRaw/LibRaw)** — **LGPL-2.1** (optional `raw_libraw` pack & adapted JNI bridge).
- **[libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android)** — `MPVLib.kt` bridge is **MIT**; optional downloadable `video_mpv` binaries (`mpv` + GPL `FFmpeg`) are **GPL-3.0-or-later** (when loaded at runtime, combined work complies with GPL-3.0-or-later).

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

MIT (first-party application code); see [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for `libptp` (LGPL-2.1-or-later) and optional extension packs (`raw_libraw` LGPL-2.1 / `video_mpv` GPL-3.0-or-later).
