# Clotube Desktop — LAN HTTP Chunk Relay (1× Fan-Out) Implementation Plan

## 1. Goal & Scope
Enable **same-LAN Watch Together** between a Host running **Clotube Desktop** and one or more Guest Clotube players (Desktop or Android) while keeping:
- **Host ISP Download at ~1×** (fetching each byte from Google Drive once and teeing chunks in RAM).
- **Host ISP Upload & Guest Playback Internet at ~0 MB**.
- **Original Lossless Quality** (4K/HEVC/HDR10, all audio tracks, and embedded subtitles).
- **Zero Full-Movie Downloads & Zero SSD Wear** (small ephemeral off-heap sliding window only while sharing is active).
- **Bidirectional Play / Pause / Seek Sync** via a lightweight LAN WebSocket control channel.
- **Zero Changes to Solo Playback** (`127.0.0.1` loopback path stays isolated and untouched when sharing is off).

---

## 2. Target Architecture

```text
                       [Google Drive API]
                               │
                 (1× ISP download, Host OAuth only)
                               ▼
    ┌──────────────────────────────────────────────────────────┐
    │ Host PC: LocalStreamServer + LanShareServer              │
    │  • SharedFanOutBuffer (RAM-scaled ByteBuffer.allocateDirect)│
    │  • Header/Footer Cache (first ~2 MB + last ~2 MB slice)  │
    │  • Ephemeral single-movie route: /share/<sessionToken>   │
    │  • Optional LAN WebSocket: /sync (PLAY/PAUSE/SEEK/READY) │
    └──────────────┬───────────────────────────┬───────────────┘
                   │                           │
        127.0.0.1 loopback          Direct Wi-Fi / Hotspot / LAN
        HTTP 206 Byte Ranges        HTTP 206 Byte Ranges
                   │                           │
                   ▼                           ▼
    [Host DirectMemoryVideoPlayer]   [Friend DirectMemoryVideoPlayer]
                   ▲                           ▲
                   └─── Bidirectional Control Channel (/sync) ──┘
                        PLAY / PAUSE / SEEK / BUFFERING / READY
```

---

## 3. New & Modified Files

| File | Role | Status |
| :--- | :--- | :--- |
| `src/main/kotlin/com/clotube/desktop/media/SharedFanOutBuffer.kt` | Ephemeral off-heap `ByteBuffer.allocateDirect` sliding window + ~2 MB header/footer cache for `.mkv`/`.mp4` join probes | **New** |
| `src/main/kotlin/com/clotube/desktop/media/LanShareServer.kt` | Separate opt-in HTTP listener bound to LAN/Hotspot IP with token-gated `/share/<token>` route & interface selector | **New** |
| `src/main/kotlin/com/clotube/desktop/media/WatchPartySyncController.kt` | Host WebSocket server + Guest client for bidirectional `PLAY`, `PAUSE`, `SEEK`, `READY`, and drift heartbeats | **New** |
| `src/main/kotlin/com/clotube/desktop/media/LocalStreamServer.kt` | Tee incoming 64 KB Drive chunks into `SharedFanOutBuffer` when sharing is active; keep `127.0.0.1` loopback path unchanged otherwise | **Update** |
| `src/main/kotlin/com/clotube/desktop/ui/screens/DesktopMoviePlayerScreen.kt` | Add **Watch Together** toggle button, join URL / QR display, guest-mode history suppression, and sync hooks | **Update** |
| `src/main/kotlin/com/clotube/desktop/ui/screens/DesktopSeriesDetailScreen.kt` | Same **Watch Together** hooks & guest-mode history suppression for TV series episodes | **Update** |

---

## 4. Detailed Component Design

### 4.1 `SharedFanOutBuffer.kt` (Off-Heap Sliding Window)
- **Do NOT raise `-Xmx960m`** in `build.gradle.kts`. JVM heap is fixed at launch and raising it brings back the G1GC sawtooth pattern.
- Allocate fixed direct buffers (`ByteBuffer.allocateDirect`) **only while sharing is active**, and explicitly release/drop references when sharing ends.
- **Auto-scale window size** using `OperatingSystemMXBean.totalMemorySize`:
  - `<= 8 GB RAM`: `32–64 MB`
  - `16 GB RAM`: `128 MB`
  - `>= 32 GB RAM`: `192–256 MB`
- **Header/Footer Side Cache (~2 MB start + ~2 MB end):**
  - Cache the opening header slice and trailing index slice (Matroska `Cues` / MP4 `moov`) once when a movie opens.
  - When a Guest joins mid-movie, LibVLC probes hit RAM instantly without evicting the active playhead window or hitting Google Drive.
- **Decoupled Client Read Cursors:**
  - Never write sequentially to Host loopback and Guest Wi-Fi sockets on the same thread.
  - The single Google Drive reader writes incoming 64 KB chunks into the ring window; Host and Guest HTTP handlers read independently from their own byte offset cursors.
- **Strict Sync vs. Independent Fallback:**
  - *Strict Sync (default, strictly 1× ISP):* If the Guest cursor lags near the trailing edge of the ring window, briefly pause the Host until the Guest catches up.
  - *Optional Fallback:* Only if explicitly enabled, allow a lagging Guest to open a second upstream Drive `Range` request (temporarily 2× ISP).

### 4.2 `LanShareServer.kt` (Token-Gated LAN Listener)
- Keep `LocalStreamServer`'s `127.0.0.1:0` server strictly private so your Google OAuth access token and raw Drive `fileId` are never exposed on the LAN.
- Bind an opt-in `HttpServer` to the chosen LAN/Hotspot IPv4 interface (preferring Ethernet if both Ethernet and Wi-Fi are connected) on an ephemeral port.
- Expose only:
  - `GET /share/<ephemeralSessionToken>` — serves HTTP `206 Partial Content` with exact `Accept-Ranges: bytes`, `Content-Range`, `Content-Length`, and `Content-Type` headers from `SharedFanOutBuffer`.
  - Optional `GET /sync` (or separate WebSocket port) — control channel.
- Generate a cryptographically random `sessionToken` per share session (bound strictly to **one active `fileId`**).
- Register a clean teardown hook (`stop()`, cancel executor via `shutdownNow()`, close all sockets, release `SharedFanOutBuffer`) when sharing toggles off, player exits, or app closes.

### 4.3 `WatchPartySyncController.kt` (Bidirectional Control Sync)
Lightweight JSON messages (~100–200 bytes each):
- `PLAY` / `PAUSE`: `{"type":"PAUSE","posMs":1423500,"seq":12,"origin":"guest"}`
- `SEEK`: `{"type":"SEEK","posMs":1800000,"seq":13,"origin":"guest"}`
- `BUFFERING` / `READY`: `{"type":"READY","posMs":1800000,"origin":"host"}`
- `HEARTBEAT`: `{"type":"HEARTBEAT","posMs":1425600,"isPlaying":true,"ts":...}` (every 2–3s)

**Required Safeguards:**
1. **Echo-loop guard (`isApplyingRemoteAction`):** Remote `play()`/`pause()`/`seek()` calls must not emit another event back to the sender.
2. **Seek debouncing:** Only send `SEEK` on scrubber thumb release or `-10s`/`+10s` clicks—never during drag.
3. **Host-authoritative `seq`:** Host assigns canonical sequence numbers so simultaneous Pause/Seek inputs converge to the same state.
4. **Ready-gate resume:** After any synced seek, wait until both Host and Guest report `READY` (reusing `isTargetFrameReady`) before resuming together.
5. **Drift tolerance:** Only auto-correct playback drift when the gap exceeds `1.5–2.0s`.

### 4.4 Player Integration (Host & Guest)
- **Host:** Toggle **Watch Together** in the player toolbar → starts `LanShareServer` + `SharedFanOutBuffer` → displays a join URL (`http://<host-ip>:<port>/share/<token>`) and optional QR code.
- **Guest:** Opens the join URL / scans QR → bypasses Stage 1 personal Drive watch-history lookup → starts `DirectMemoryVideoPlayer` at Host's live `initialSeekMs` → suppresses `DesktopWatchHistorySync` (`clotube_active_sync.json`) and automatic `≥ 90%` Watchlist completion (`clotube_watchlist.json`) for the duration of the session.
- **Pre-Roll / Caching:** During active shared sessions, optionally bump LibVLC `:network-caching` from `bufferDepthMs` toward `2500–3500 ms` to absorb Wi-Fi jitter.

---

## 5. Phased Implementation Order

1. **Phase 1 — Minimal LAN Share + Sync Prototype**
   - Build `LanShareServer.kt` (token-gated `/share/<token>`, clean shutdown, Guest history suppression) and `WatchPartySyncController.kt` (WebSocket `PLAY`/`PAUSE`/`SEEK`/`READY` with echo-loop guard).
   - Test with two Clotube PCs on the same **Private** Wi-Fi network.
2. **Phase 2 — `SharedFanOutBuffer` (1× ISP Guarantee)**
   - Add the RAM-scaled `ByteBuffer.allocateDirect` ring window + ~2 MB header/footer metadata cache in `LocalStreamServer.kt`.
   - Decouple Host and Guest read cursors so a slow Guest never freezes Host playback.
   - Verify Task Manager download speed stays at **~1×** movie bitrate.
3. **Phase 3 — Discovery & Usability Polish**
   - Add QR code display (for Clotube Android/Desktop joining) and Ethernet vs. Wi-Fi interface picker.
   - Add an optional **Pre-Download for Watch Party** button (save one movie to temp SSD folder before movie night) for connections slower than 1× bitrate.
   - Add optional `OkHttpClient` keep-alive connection pool in `LocalStreamServer.kt` to trim the 150–300 ms TLS handshake on cold seeks.

---

## 6. Verification Checklist
- [ ] **Solo Regression:** With sharing OFF, `LocalStreamServer` binds strictly to `127.0.0.1` and RAM stays in Clotube's flat `~650–950 MB` band.
- [ ] **1× ISP Bandwidth:** With 1 Host + 1 Guest streaming the same movie, Windows Task Manager / router monitor shows **~1×** download bitrate (not 2×).
- [ ] **Slow Guest Isolation:** Briefly throttling or disconnecting Guest Wi-Fi does not crash or stall the Host's socket thread.
- [ ] **Bidirectional Controls:** Pause, Play, and Seek initiated from either Host or Guest converge on both players with no ping-pong loops.
- [ ] **Guest History Isolation:** Playing a movie as Guest writes nothing to the Guest's `clotube_active_sync.json` or `clotube_watchlist.json`.
- [ ] **Clean Teardown:** Closing the player or toggling sharing OFF closes the LAN port, stops the executor (`shutdownNow()`), and releases the off-heap buffer immediately.

---

## 7. Key Caveats to Keep in Mind

1. **ISP Ceiling Still Applies:** `SharedFanOutBuffer` eliminates the *second* download, not the *first*. A 4K Blu-ray remux (`40–80 Mbps`, peaks up to `128 Mbps`) still needs ~100+ Mbps ISP download to stream live; otherwise use lighter 1080p files (`~5–10 Mbps`) or Pre-Download mode.
2. **Wi-Fi Hairpinning:** On wireless, the Host simultaneously receives from the router and transmits back out over the same channel, roughly halving usable airtime. Use **Ethernet** on the Host or a **5 GHz Windows Mobile Hotspot** for high-bitrate 4K files.
3. **Exact HTTP 206 `Range` Math:** Off-by-one `Content-Range` or `Content-Length` calculations break Matroska (`.mkv`) seeking and cause premature EOF stalls in LibVLC. Always validate exact byte boundaries.
4. **Windows Firewall & Public Networks:** Binding a LAN port triggers a Windows Defender Firewall prompt on first share. If Wi-Fi is set to **Public** instead of **Private**, or if a cafe/dorm router enables **AP/Client Isolation**, Guest connections will silently time out.
5. **No Automatic Transcoding:** Raw pass-through assumes the Guest device can decode the movie's codec (e.g., 10-bit HEVC, TrueHD/DTS audio).
6. **Hardened Multi-Client Sockets:** Always disconnect abandoned upstream `HttpURLConnection` objects before retrying, propagate `InterruptedException`, and keep `server != null` guards in any retry loop so abrupt Guest disconnects never leave zombie threads.
7. **Host Lifecycle Coupling:** If the Host PC sleeps, closes Clotube, or switches episodes, the Guest stream ends immediately.
8. **LAN Security Hygiene:** Never expose Google OAuth tokens or raw Drive `fileId`s in LAN URLs or logs; enforce high-entropy per-session tokens and immediately shut down the share listener when finished.