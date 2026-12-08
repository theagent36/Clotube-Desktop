# Clotube Desktop

A private OTT desktop media client for **Windows 10 & 11 (x64)** built with **Kotlin**, **Jetpack Compose Multiplatform**, and a self-contained **64-bit LibVLC** engine to stream personal movie and TV series libraries directly from Google Drive.

---

## Key Features

- **Self-Contained 64-Bit LibVLC & Skia Direct-Memory Player**
  - Hardware-accelerated video decoding (`--avcodec-hw=any`) rendered into a Skia direct-memory surface with a GPU `CinemaColorFilter` and borderless Win32 fullscreen support.
  - External `.srt` subtitle overlay with live `Ctrl + Scroll` font scaling.
  - Full keyboard playback controls:
    - `Space`: Play / Pause
    - `←` / `→`: Seek backward / forward
    - `↑` / `↓`: Volume up / down
    - `M`: Mute / Unmute
    - `F`: Toggle fullscreen
    - `N` / `P`: Next / Previous episode (series player)
    - `Esc`: Close popups, exit fullscreen, or return to details

- **Private Google Drive Library & Folder Isolation**
  - Indexes `clotube/Movies/` and `clotube/Series/` with progressive chunked ingestion and persistent local SSD caching so your media library loads smoothly across sessions.

- **Cross-Device V2 Watch History & Watchlist Sync**
  - Bidirectional Last-Write-Wins (LWW) synchronization via `clotube/History/` (`clotube_active_sync.json`, `clotube_archive.json`, `clotube_watchlist.json`) shared seamlessly with Clotube Android, including off-Drive watchlist tracking.

- **Hybrid Global Search (`Ctrl + K`) & Online Metadata**
  - Instant local Drive catalog filtering paired with live IMDb, TMDB, Cinemeta, TVMaze, and Wikipedia resolution backed by a 7-day disk metadata cache.

- **Bring Your Own Credentials (BYOC) & Multi-Profile Isolation**
  - Built-in 5-step Google Cloud Setup Wizard with a native Windows 11 dark-mode file picker for importing your own Google Drive API `client_secrets.json`.
  - Isolated per-account profiles, OAuth tokens, and caches stored under `%APPDATA%\Clotube\profiles\`.

- **In-App GitHub Auto-Updater**
  - Per-user `.msi` installation (no UAC admin prompts required), silent background upgrades from GitHub Releases, and an in-app **What's New** release showcase.

---

## Installation (End Users)

1. Download the latest `Clotube-<version>.msi` installer from [GitHub Releases](https://github.com/theagent36/Clotube-Desktop/releases).
2. Double-click the `.msi` to install (or upgrade an existing installation in place) — **no separate VLC or Java installation is required**.
3. On first launch, follow the built-in **5-step Google Cloud Setup Wizard** to import your own Google Drive API `client_secrets.json` and sign in with your Google account.

---

## Building from Source (Developers)

### Requirements

- Windows 10 or Windows 11 (64-bit / x64)
- JDK 17 or newer
- [WiX Toolset v3.11+](https://wixtoolset.org/) (required only for `.msi` installer packaging)

### Gradle Commands

- **Run the desktop app from source:**
  ```powershell
  .\gradlew.bat run
  ```

- **Compile Kotlin sources:**
  ```powershell
  .\gradlew.bat compileKotlin
  ```

- **Package the standalone Windows `.msi` installer:**
  ```powershell
  .\gradlew.bat clean packageMsi
  ```

---

## Credits

Created by **Angshuman Mondal** ([github.com/theagent36](https://github.com/theagent36)).
