# Clotube Desktop

`com.clotube.desktop` — A standalone **Windows 10/11 (64-bit)** OTT media client built with **Kotlin**, **Compose Multiplatform**, and a bundled **64-bit LibVLC** engine for streaming private Google Drive movie and TV series libraries.

**[Download Latest Release (`v2.3.0`)](https://github.com/theagent36/Clotube-Desktop/releases/latest)**

---

## Watch Together (New in v2.3.0)

- **1x LAN HTTP Chunk Relay:** Opt-in streaming over local Wi-Fi, Ethernet, or Mobile Hotspot at original quality (4K/HEVC/HDR10, all audio tracks, and embedded subtitles) with zero re-encoding and zero full-movie downloads. Uses an ephemeral bounded off-heap sliding window (`SharedFanOutBuffer`), 2 MB header/footer side caches, and RFC 9110 `206 Partial Content` responses.
- **Low-Latency Bidirectional Sync (`/sync`):** Pure-JDK RFC 6455 WebSocket sync keeps **Play**, **Pause**, **Seek**, and mid-movie `JOIN_STATE` aligned with host-authoritative sequencing and echo-loop prevention. Two-tier smooth drift correction (`0.92x–1.08x` rate nudging with `120–200 ms` hysteresis, plus hard-seek fallback above `2.5s`) targets `~100–250 ms` steady-state sync without altering the user's saved playback speed.
- **Single-URL Join & Adapter Picker:** Copy one URL containing `?sync=<port>` from **Watch Together Live**, paste it into the top-bar **Watch Party** dialog (`JoinWatchPartyDialog`), and pick between available network adapters (`Ethernet` → `Hotspot` → `Wi-Fi` → `Tailscale`) with clean 4-step teardown.
- **Guest Isolation & Security:** Guest playback never writes to the Guest's Google Drive watch history, Recents, or Watchlist. `127.0.0.1`, Drive file IDs, and OAuth tokens are never exposed over the network—Guests connect solely through an ephemeral 192-bit `/share/<token>` path.
- **Remote Cross-Home Streaming (Tailscale):** Two friends on separate home Wi-Fi networks can both install [Tailscale](https://tailscale.com/), use Tailscale **Share** to expose only the Host PC, pick the `Tailscale (100.x.y.z)` adapter inside **Watch Together Live**, and join with the exact same `?sync=` URL. *(The Host's internet upload speed must sustain ~1x the movie bitrate.)*

---

## Core Features

- **Self-Contained 64-bit LibVLC Engine:** Bundled `libvlc.dll` and `plugins.dat`, Direct3D 11 / NVDEC hardware decoding, Skia GPU `CinemaColorFilter`, Win32 borderless fullscreen, sticky ISO-639 audio/subtitle track preferences, `25%–300%` subtitle scaling, external subtitles (`.srt`, `.ass`, `.vtt`, `.sub`, `.ssa`), clickable elapsed/remaining timer, and display sleep prevention.
- **Google Drive Library, Language Shelves & Hybrid Search:** Unified `clotube/` folder layout (`Movies/`, `Series/`, `History/`), progressive chunked scanning, 7-day SSD metadata cache, OTT language grouping, and instant local + debounced online search (`Ctrl + K` — IMDb, TVMaze, TMDB, Cinemeta, iTunes, Wikipedia) with rich cast detail views.
- **Watchlist, Sequences & V2 Cross-Device Sync:** Compact `clotube_active_sync.json` (under 30 KB) + `clotube_archive.json` with priority-protected active-window pruning, sticky watched state, independent `clotube_watchlist.json` (off-Drive titles, `Watched` / `Watch Later` / `Rewatch`), and franchise **Sequences** (release-order presets & TMDB collections).
- **BYOC Setup Wizard, Multi-Profile & Auto-Updater:** 5-step Google Cloud OAuth setup wizard, per-account isolated `%APPDATA%\Clotube\profiles\<account>\` storage, resumable IPv4 GitHub Releases auto-updater with silent `wscript.exe` in-place upgrades, and post-update **What's New** dialog.
- **Performance & Diagnostics:** Bounded G1GC 960 MB heap ceiling, 0% minimized GPU frame pacing, Frame-1 Continue Watching snapshots, and rolling UTF-8 logs at `%APPDATA%\Clotube\logs\clotube.log` (5 MB rotation to `clotube.prev.log`).

---

## Installation & Quick Start

1. Download **`Clotube-2.3.0.msi`** (or the newest version) from [GitHub Releases](https://github.com/theagent36/Clotube-Desktop/releases/latest).
2. Run the installer for a fresh per-user install or an atomic in-place upgrade (no administrator prompt required; accounts, Watchlist entries, and watch history are preserved).
3. Complete the **5-step BYOC Setup Wizard** with your own Google Drive API `client_secrets.json` and launch **Clotube** from the Start Menu or Desktop shortcut.

### How to Start or Join a Watch Party

1. **Host:** Start playing a movie or episode and click the **Watch Together** button.
2. **Host:** Pick your network adapter (`Ethernet`, `Hotspot`, `Wi-Fi`, or `Tailscale`) if needed and click **Copy URL** (includes `?sync=<port>` automatically).
3. **Guest:** Click **Watch Party** in the top bar next to the Online/Offline badge.
4. **Guest:** Paste the single `?sync=` URL and click **Join Stream**.

---

## Build From Source

### Prerequisites

- Windows 10 or Windows 11 (64-bit / x64)
- JDK 21 (configured via `jvmToolchain(21)` in `build.gradle.kts`)
- [WiX Toolset v3.11+](https://wixtoolset.org/) (required only when packaging `.msi`)

### Commands

```powershell
# Run from source
.\gradlew.bat run

# Package standalone Windows installer (.msi)
.\gradlew.bat clean packageMsi
```

---

## Privacy & Security Note

Clotube Desktop ships with zero bundled credentials or API keys. User-owned Google Cloud OAuth credentials, tokens, and local caches remain strictly inside `%APPDATA%\Clotube\`.
