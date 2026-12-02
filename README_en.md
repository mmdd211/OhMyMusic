<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="OhMyMusic Icon" width="128">
</p>

<h1 align="center"><strong>OhMyMusic</strong></h1>

<p align="center">An open-source local and cloud (NetEase Cloud Music / QQ Music) player for Android built with MIUIX and Backdrop.</p>

<p align="center">
  <a href="README.md">简体中文</a> |
  <strong>English</strong> |
  <a href="README_ja.md">日本語</a>
</p>

<p align="center">
  <a href="https://github.com/mmdd211/OhMyMusic/releases">Releases</a> |
  <a href="https://github.com/mmdd211/OhMyMusic/issues/new/choose">Report an issue</a>
</p>

<p align="center">
  <img src="https://img.shields.io/github/v/release/mmdd211/OhMyMusic?style=flat-square" alt="Release">
  <img src="https://img.shields.io/badge/Platform-Android-green?style=flat-square&logo=android" alt="Platform">
  <img src="https://img.shields.io/badge/minSdk-33-blue?style=flat-square" alt="Minimum SDK">
  <img src="https://img.shields.io/badge/targetSdk-37-blue?style=flat-square" alt="Target SDK">
  <img src="https://img.shields.io/badge/License-AGPL--3.0--or--later-yellow?style=flat-square" alt="License">
</p>

## Overview

OhMyMusic is an open-source Android music player based on [AuraPlayer](https://github.com/ColdP/AuraPlayer). It uses the application ID `btm.m.ohmymusic` and runs on ARM64 devices with Android 13 or later. It combines MIUIX, Backdrop, and Media3 with local playback, NetEase Cloud Music and QQ Music sign-in, anonymous multi-platform search, an independent library, LX-compatible sources, and playback source switching.

Published builds are listed under [Releases](https://github.com/mmdd211/OhMyMusic/releases). See [app/build.gradle.kts](app/build.gradle.kts) for the source version, [AGENTS.md](AGENTS.md) for repository conventions, and [TESTING.md](TESTING.md) and [PROGRESS.md](PROGRESS.md) for build and verification notes.

The [AuraPlayer 1.0.1 release notes](RELEASE_NOTES_1.0.1.md) document the upstream features in Simplified Chinese.

## Features

### Local Library and Home

- MediaStore local music scanning and permission handling with Songs, Local Playlists, Albums, Artists, Favorites, and Playback History.
- Retro Music-inspired home layout: greeting header, quick shortcuts, recently added, cover collage suggestions, and top/recent artists and albums, with customizable home section ordering and irregular cover aspect-ratio adaptation.
- Customizable Home banner supporting image, video, and Motion Photo playback and export, with banner theme color extraction and overview overlay.
- Folder blacklist/whitelist, filename block rules & blocked songs management, minimum-duration filter, manual audio file import via Android SAF (up to 20 files at once), full or folder-scoped scanning, persistent sorting, pull-to-refresh, and categorized search.
- Adaptive responsive layout: compact track rows with `44dp` covers, freeform/multi-window and landscape split-pane Now Playing scaling, multi-column grids on large screens, and preserved system font scaling.

### Cloud Music (NetEase / QQ Music) and Downloads

- **Official Direct Sign-In and Multi-Account Switching**: Both NetEase Cloud Music (`music.163.com`) and QQ Music (`y.qq.com`) support signing in directly via their official HTTPS login pages by default with no self-hosted backend or manual cookie copying required; session cookies are encrypted via Android Keystore, with multi-account saving, switching, deletion, and per-line cookie inspection/copying for both providers, and active credentials cleared on logout or service URL change.
- **Optional Custom APIs**: Advanced connection settings support connecting to a self-hosted [NeteaseCloudMusicApiEnhanced](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced) server (including SMS verification login, with ready-to-run Node.js and Docker Compose files in `server/`) or [jsososo/QQMusicApi](https://github.com/jsososo/QQMusicApi).
- **Cloud Home and Heartbeat**: Choose Aggregated, Local, NetEase, or QQ Music for Home. Both cloud home pages offer refreshable song recommendations. NetEase also offers a Following page and a Heartbeat repeat mode that restores the previous queue and position when turned off. The Heartbeat option can be disabled in NetEase settings.
- **Cloud Source Filter and Pure Local Mode**: Under Settings → Features, **Cloud content display** selects `NetEase Cloud Music / QQ Music / Show All`, while the independent **Cloud search content** dropdown selects `NetEase Cloud Music / QQ Music`. QQ Music's personal playlists appear above recommendations. **Disable all cloud features** hides cloud UI entries, cancels cloud jobs, and strips cloud tracks from the queue to use OhMyMusic as a local player.
- **Cloud Browsing and Details**: Cloud recommendations, NetEase Listen Report (horizontal period swipe & pull-to-refresh), NetEase discover albums & categorized charts (unified chart cards & VIP song badge switch), paginated playlists and tracks, categorized search, album and artist detail pages, and audio quality selection (with extended features subject to NetEase API support).
- **Downloads and Tagging**: Downloads selected qualities via the Android system downloader; WorkManager decodes NCM containers in the background and writes FLAC/MP3 tags and artwork to `Music/Aura Player` (subject to NetEase account and regional rights).
- **Cache and Data-Saver Management**: Artwork cache up to `128 MiB`, metadata cache up to `16 MiB`, and cloud playback audio cache up to `512 MiB`, with cloud network policy and preload optimizations to reduce mobile data usage. View and clear each category under Settings → NetEase Music → Cache.

### Now Playing, Lyrics, and Lyric Sharing

- **Media3 Playback and Gestures**: Background playback with media notifications, 0.5–3x playback speed, sleep timer, volume controls, blurred drag-to-reorder queue, horizontal swipe track switching, mini-player to full-screen continuous morphing, swipe-down collapse, and predictive back.
- **Desktop Widgets & Cutout Ring Indicator**: `2x2`, `4x1`, `4x2`, `4x3`, `4x4` player widgets and `4x4` cover widget with theme color extraction and MIUI widget updates; camera Cutout Ring Indicator displaying song progress, volume, audio level, or sleep timer with optional outside-app overlay and landscape auto-hide.
- **Player Appearance and Cover Themes**: Aurora, Blurred Aurora, Blur, Solid Color, Full-Screen, Material, and One themes; snow and rain effects; glow progress bars (`Hyper` / `One`); **Square / 3D Coverflow / Tiled cover wall** themes (landscape auto-Coverflow option, adjustable center-hold duration in Tiled mode, and model-free gyroscope 3D tilt parallax with sensitivity sliders); Immersive Cover (bottom feather mask and screen-corner collapse morphing); **Apple Music animated artwork & artist visuals** (motion covers on Now Playing/albums/artists, high-res artist portraits, and artist wordmark logos); 8 cover transitions; keep-screen-on in lyrics mode; and auto-hiding immersive controls.
- **12 Stylized Lyric Themes & 3D Tokyo Cityscape**: Reworked AGSL shader backgrounds plus a Cel-Shaded **3D Tokyo** theme with seamless **City Walk** auto-transitions across Shibuya Crossing, Tokyo Tower, Shinjuku Neon Street, Asakusa Nakamise, and Odaiba Rainbow Bay with 6 time-of-day presets or system-time sync.
- **Experimental Features**:
  - **Spatial Lyrics**: gyroscope-driven multi-layer 3D depth parallax in lyric view with tilt sensitivity slider.
  - **Spatial Cover**: on-device depth estimation + foreground matting rendered into gyroscope-driven 3D parallax covers with tilt sensitivity slider, **hardware acceleration switch** (Snapdragon 8 Elite+ QNN NPU / GPU support), and **album-scoped cache sharing** (keyed by album title and album artist), cache inspection/full-screen preview, and optional on-demand downloads for the `arm64-v8a` ONNX Runtime / QNN packs and models (kept out of the base APK).
  - **Aura Sing (On-Device Vocal / Instrumental Separation)**: streaming zero-OOM vocal and instrumental stem separation powered by shared `ONNX Runtime 1.31.0`, offering fast lightweight MDX-Net models (`KUIELab B Vocals`, `UVR Inst HQ 4`, `Kim Vocal 2`) alongside `HTDemucs INT8 / FP16` for on-demand download, live Now Playing vocal mix slider and dual-track spectrum visualizer, **hardware acceleration switch** with Snapdragon 8 Elite+ QNN NPU/GPU auto-benchmarking, and multi-select batch WAV / ZIP stem cache export.
  - **Rear Display Mode**: optional secondary rear-screen Now Playing & lyrics display powered by Root or Shizuku (with AMOLED pure black mode, lyric spacing, and screen-awake toggle).
- **Multi-Source & LLM AI Lyrics**: Fetches from NetEase, QQ Music, Kuwo, Kugou, LrcLib, AMLL, and TTML Hub; supports word-by-word timing, translations, pronunciation, duet alignment, edge fade/blur shader, tap-to-seek, 3-second browse focus auto-return, independent main/secondary lyric scaling, and built-in **OpenAI-compatible LLM lyric translation** (auto-language skip rules, cache editor, and raw response history inspector).
- **Lyric Share Studio**: 12 classic card templates (Aura Mesh, Cinema, Paper, Polaroid, Vinyl, Swiss, etc.) plus all **12 Now Playing lyric themes** (24 templates total; frameless/pill-free lyric theme layouts) with light/dark mode, fonts, custom backgrounds, film filters, line spacing, corner radius, export quality, and blur-animated time-of-day, landmark, and snow/rain weather dropdowns for the **3D Tokyo** template.

### Audio Effects and Tag Editor

- **Built-In DSP Engine**: 15 built-in presets (Reference, Warmth, Clarity, Deep Bass, etc.), per-band EQ presets, and real-time custom tuning (multi-band EQ, preamp, automatic gain protection, stereo width, low-frequency crossfeed, harmonic coloration, and dynamics compressor) with custom effect visualizers, alongside fade-in/out, Always Play, Android native Previous Track behavior (rewind past 3s), and **USB Exclusive Output** (bypasses the system mixer and resampler to stream PCM directly to external UAC 1.0 / UAC 2.0 USB DACs via native `usbdevfs` isochronous transfers).
- **Preset Sharing**: Import, export, and share audio presets via Aura JSON files, JSON text, or ZXing QR codes.
- **Local Tag Editor & Audio Info**: Powered by `jaudiotagger` to inspect audio codec, format, sample rate, bit depth, and bitrate, and edit title, artist, album, album artist, release date, year, track number, composer, lyricist, comment, and embedded artwork with system write confirmation.

### Visual Customization and Localization

- Three interface styles (**Hyper**, **Material**, and **One**) built across MIUIX 0.9.4, Material 3 Expressive, and OneUI_Kit; light, dark, and system themes, Monet color generation (Classic 2021 / Expressive 2025 specs, Monet curve theming, app-wide Oklab color mode, per-theme player color themes, One UI CIELAB semantic tones, multiple palettes, and custom colors), animated OOBE onboarding cards, and a global **Disable advanced materials** solid-color fallback switch.
- Floating HyperOS, floating HarmonyOS, Liquid Glass, Material, and One UI bottom navigation styles, with customizable blur, opacity, refraction, highlight, and dispersion parameters for glass styles.
- Built-in Simplified Chinese, English, and Japanese interfaces and localized legal documents (User Agreement, Disclaimer, Privacy Policy), extensible via [languages/example.json](languages/example.json).

## Compatibility and Requirements

| Item | Details |
| --- | --- |
| Minimum Android version | Android 13 (API 33) |
| Compile / target SDK | API 37 |
| Supported ABI | `arm64-v8a` (optional Spatial Cover & Aura Sing ONNX Runtime, QNN NPU pack & models downloaded on demand) |
| Permissions | `READ_MEDIA_AUDIO` (local library and tag editing), `INTERNET` (streaming, lyrics, and optional animated/spatial artwork downloads), `MODIFY_AUDIO_SETTINGS` (audio effects), `POST_NOTIFICATIONS` and foreground media playback service (controls and download alerts) |

## Build from Source

Requirements: JDK 21 (matching CI; source/target compatibility Java 17+), Android SDK 37, and Android Studio or the Gradle Wrapper (9.6.1). Set `sdk.dir` in `local.properties`, then run:

```bash
git clone https://github.com/mmdd211/OhMyMusic.git
cd OhMyMusic
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Windows PowerShell:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`. See [.github/workflows/android.yml](.github/workflows/android.yml) for the CI workflow.

## Optional Self-Hosted NetEase API

If you prefer a custom API endpoint, use [NeteaseCloudMusicApiEnhanced](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced). The [server/](server) directory pins dependencies and provides a startup script (Node.js 22+):

```powershell
cd server
npm ci
npm start
```

The default port is `3000` (configurable via `PORT`), or run `docker compose up -d` inside `server/`. Enter your LAN or HTTPS URL under Settings → NetEase Music → Advanced connection settings.

## Project Structure

```text
OhMyMusic/
|-- app/
|   |-- src/main/java/       Kotlin / Java app, player, lyrics, DSP, and UI sources
|   |-- src/main/assets/     Language packs, trilingual legal docs, licenses, and NOTICE
|   |-- src/main/res/        Android resources and adaptive launcher icons
|   `-- src/test/java/       Local unit tests
|-- languages/example.json   Language-pack template
|-- server/                  Optional NeteaseCloudMusicApiEnhanced setup and Docker Compose
|-- tools/                   Localization helper script
|-- gradle/                  Gradle Wrapper
|-- README.md                Primary Chinese README
|-- README_en.md             English README
|-- README_ja.md             Japanese README
|-- RELEASE_NOTES_1.0.1.md   1.0.1 upstream release notes
|-- RELEASE_NOTES_1.0.0.md   1.0.0 upstream release notes
|-- CONTRIBUTING_zh.md       Chinese contributing guide
|-- CONTRIBUTING.md          English contributing guide
|-- CONTRIBUTING_ja.md       Japanese contributing guide
|-- NOTICE.md                Upstream sources and attribution
`-- LICENSE
```

## Contributing

Use the [GitHub issue forms](https://github.com/mmdd211/OhMyMusic/issues/new/choose) to report a bug or request a feature. Pull requests are welcome. Read the [English contributing guide](CONTRIBUTING.md), [Chinese contributing guide](CONTRIBUTING_zh.md), or [Japanese contributing guide](CONTRIBUTING_ja.md) before contributing.

## License and Acknowledgments

This project is distributed under the [GNU AGPL-3.0-or-later](LICENSE) license. Ported components and third-party dependencies retain their respective licenses; see [NOTICE.md](NOTICE.md) for complete attribution and modification notes:

- UI styling, glass components, navigation motion, and About/Donate layouts from [HyperChanger](https://github.com/ColdP/HyperChanger) (AGPL-3.0-or-later); Spatial Cover on-device inference, model catalog, and layered parallax pipeline adapted from [HyperChanger Depth Wallpaper](https://github.com/ColdP/HyperChanger-Depth-Wallpaper) (AGPL-3.0-or-later) with dual-layer parallax references from [HyperExtreme](https://github.com/22Frederic/HyperExtreme) (AGPL-3.0).
- Home structure and MediaStore sorting adapted from [Retro Music](https://github.com/RetroMusicPlayer/RetroMusicPlayer) (GPL-3.0-or-later).
- UI widgets and visual systems powered by [MIUIX 0.9.4](https://github.com/compose-miuix-ui/miuix) (Apache-2.0) and [Backdrop / Shapes](https://github.com/Kyant0/AndroidLiquidGlass) (Apache-2.0); playlist title-bar search uses [COUI-Kit](https://github.com/ItosEO/COUI-Kit) (MPL-2.0); the `One` interface style and native interactive widgets (`MonetTones`, `OneUiPalette`, `BoSwitchView`, `DragOnlySeekBar`) adapt [OneUI_Kit](https://github.com/TGP258/OneUI_Kit) (MIT, originating from [OneUIProject/oneui-design](https://github.com/OneUIProject/oneui-design) & [OneUIProject/oneui-core](https://github.com/OneUIProject/oneui-core)).
- Lyric fetching, matching, rendering, and Apple Music motion cover pipeline from [HyperMusicCover](https://github.com/zyl6932/HyperMusicCover) (AGPL-3.0), [HyperLyrics Enhanced](https://github.com/juren233/HyperLyrics-Enhanced) (GPL-3.0 / Apache-2.0), and [Accompanist Lyrics Core](https://github.com/6xingyv/Accompanist-Lyrics) (Apache-2.0).
- Optional on-device AI runtime & models: [ONNX Runtime](https://github.com/microsoft/onnxruntime) (MIT, downloaded on demand), Qualcomm AI Engine Direct (QNN) 2.51.0 acceleration pack (optional on-demand download, subject to Qualcomm proprietary SDK license), [Depth Anything V2](https://github.com/DepthAnything/Depth-Anything-V2) / [Depth Anything 3](https://github.com/ByteDance-Seed/depth-anything-3) (Apache-2.0), [MiDaS](https://github.com/isl-org/MiDaS) (MIT), [U2Net / DIS (rembg)](https://github.com/danielgatis/rembg) (MIT / Apache-2.0), [BiRefNet](https://github.com/ZhengPeng7/BiRefNet) (MIT), [Demucs v4 (HTDemucs)](https://github.com/facebookresearch/demucs) (MIT), and [UVR / MDX-Net](https://github.com/Anjok07/ultimatevocalremovergui) / [KUIELab](https://github.com/kuielab/sdx23) (MIT).
- Additional dependencies: [Media3](https://developer.android.com/media/media3), [Coil](https://github.com/coil-kt/coil), [OkHttp](https://github.com/square/okhttp), [jaudiotagger](https://github.com/Adonai/jaudiotagger-android) (LGPL-2.1), [MaterialKolor](https://github.com/jordond/MaterialKolor) (MIT), [ZXing](https://github.com/zxing/zxing) (Apache-2.0), [Shizuku](https://github.com/RikkaApps/Shizuku) (Apache-2.0), [decent-player](https://github.com/Ma145/decent-player) (MIT, USB exclusive audio driver and Media3 pipeline adaptation), [NeteaseCloudMusicApiEnhanced](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced) (MIT), and [jsososo/QQMusicApi](https://github.com/jsososo/QQMusicApi) (GPL-3.0).

## Star History

<a href="https://www.star-history.com/?repos=mmdd211%2FOhMyMusic&type=date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=mmdd211/OhMyMusic&type=date&theme=dark" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=mmdd211/OhMyMusic&type=date" />
    <img alt="Star History chart" src="https://api.star-history.com/chart?repos=mmdd211/OhMyMusic&type=date" />
  </picture>
</a>
