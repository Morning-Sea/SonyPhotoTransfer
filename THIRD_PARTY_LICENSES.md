# Third-Party Open-Source Licenses & Attributions

SonyPhotoTransfer's first-party Kotlin/Compose application code is licensed under the [MIT License](LICENSE).

This repository and its optional downloadable codec extension packs include or integrate the following third-party open-source components:

---

## 1. Integrated Libraries (Included in Source Tree)

### Fimagena/libptp
- **Location:** `app/src/main/java/com/fimagena/libptp/`
- **License:** **GNU Lesser General Public License v2.1 or later (LGPL-2.1-or-later)**
- **Upstream:** https://github.com/Fimagena/libptp
- **Modifications:** Extended packet/stream handling in `SonyPhotoTransfer` for zero-OOM 64 KB socket-to-stream transfers and >4 GB PTP/IP support.

### libmpv-android JNI Bridge (`MPVLib.kt`)
- **Location:** `app/src/main/java/dev/jdtech/mpv/MPVLib.kt`
- **License:** **MIT License** (bridge source)
- **Upstream:** https://github.com/jarnedemeulemeester/libmpv-android (derived from `mpv-android`)
- **Modifications:** Replaced static `System.loadLibrary()` block with `loadFromDirectory()` so optional verified native libraries are loaded on demand.

### AndroidLibRaw JNI Bridge (`LibRaw.java`)
- **Location:** `app/src/main/java/com/homesoft/photo/libraw/LibRaw.java`
- **License:** **GNU Lesser General Public License v2.1 (LGPL-2.1)**
- **Upstream:** https://github.com/dburckh/AndroidLibRaw
- **Modifications:** Replaced static `System.loadLibrary("androidraw")` block with `loadFromDirectory()` for dynamic loading from verified read-only app storage.

### Jetpack / AndroidX / CameraX / ZXing / AppCompat
- **License:** **Apache License 2.0**
- **Components:** AndroidX Core, Lifecycle, Activity Compose, Material 3, ExifInterface, DocumentFile, CameraX (`1.4.0`), ZXing Core (`3.5.3`).

---

## 2. Optional Downloadable Codec Extension Packs (`codecs-v1`)

These native `.so` bundles are **not** included in the base SonyPhotoTransfer APK. They are optionally downloaded by users at runtime and distributed cleanly as standalone archives:

### Enhanced Video Decoder Pack (`video_mpv` v1.1.0)
- **Source & Build Scripts:** https://github.com/jarnedemeulemeester/libmpv-android (`v1.1.0`, `buildscripts/`)
- **Effective Binary License:** **GNU General Public License v3.0 or later (GPL-3.0-or-later)**
  - Bundled native binaries include **mpv 0.42.0** (GPL-2.0-or-later), **FFmpeg 9.0.2** (compiled with `--enable-gpl --enable-version3`, GPL-3.0-or-later), and companion libraries (`libplacebo`, `libass`, `dav1d`, `lua`, `curl`, `mbedtls`, etc.).
- **Combined Work Compliance (GPL-3.0-or-later):**
  - The core application code (MIT) is compatible with GPL-3.0-or-later.
  - When SonyPhotoTransfer loads the `video_mpv` extension pack into its process at runtime, the combined work is governed by **GPL-3.0-or-later** (`https://www.gnu.org/licenses/gpl-3.0.html`).
  - Full upstream source code and reproducible build scripts are available at the upstream link above and packaged reproducibly via [build_codec_packs.py](scripts/build_codec_packs.py).

### High-Res RAW Decoder Pack (`raw_libraw` v2.0.7)
- **Source & Build Scripts:** https://github.com/dburckh/AndroidLibRaw (`2.0.7`) wrapping **LibRaw `0.21.4`** (https://github.com/LibRaw/LibRaw)
- **Effective Binary License:** **GNU Lesser General Public License v2.1 (LGPL-2.1)** (`https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html`)
- **LGPL Compliance:** Users can inspect, replace, or uninstall the `.so` pack at any time from the Extension Manager screen.
