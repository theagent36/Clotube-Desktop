# Clotube Desktop — `libmpv` Port Audit & Migration Plan

> **Audit Mode**: Read-only verification against the live repository (`com.clotube.desktop`, Kotlin / Compose Multiplatform for Windows 10/11 x64).  
> **Scope Boundary**: Android (`../Clotube/`) remains on LibVLC and shares only the Google Drive V2 sync contract (`clotube_active_sync.json`, `clotube_archive.json`, `clotube_watchlist.json`, `clotube_sequences.json`).

---

## 1. Executive Summary & Live-Repo Drift

### Snapshot & Build Baseline
- **Package Version**: `packageVersion = "2.3.0"` (`build.gradle.kts:L66`, `DEV_FALLBACK_VERSION` in `DesktopUpdateManager.kt:L28`). Note: Gradle `version` is still `"1.0.0"` (`build.gradle.kts:L10`).
- **Windows Installer Identity**: `upgradeUuid = "a6873bc0-9c17-4f62-b924-f7b5878d65a2"` (`build.gradle.kts:L82`), `perUserInstall = true`, `dirChooser = true`, `shortcut = true`.
- **Toolchain & Core Stack**:
  - JDK 21 (`jbr-21.0.11` in `gradle.properties:L3`, `jvmToolchain(21)` in `build.gradle.kts:L13`)
  - Kotlin `2.1.0`, Compose Multiplatform `1.7.3` (`build.gradle.kts:L4-L6`)
  - Media engine: `uk.co.caprica:vlcj:4.8.3` (`build.gradle.kts:L36`)
  - **JNA**: **Not explicitly declared** in `build.gradle.kts`; arrives transitively through `vlcj:4.8.3`. Must be pinned explicitly before `vlcj` is ever removed.
  - JVM memory & Skiko flags (`build.gradle.kts:L45-L59`): `-XX:+UseG1GC`, `-Xms256m`, `-Xmx960m`, `-XX:MaxGCPauseMillis=15`, `-XX:InitiatingHeapOccupancyPercent=40`, `-XX:G1ReservePercent=15`, `-XX:G1PeriodicGCInterval=3000`, `-Dskiko.renderApi=DIRECT3D`, `-Dskiko.vsync.enabled=true`, `-Dskiko.direct3d.waitVsync=true`, `-Dcompose.interop.blending=false`, `-Djava.net.preferIPv4Stack=true`, `-Dsun.awt.noerasebackground=true`.
- **Native Media Bundles on Disk**:
  - `package-resources/windows/vlc`: **365 files, 141.96 MB** (includes `libvlc.dll`, `libvlccore.dll`, `plugins/`).
  - `package-resources/windows/mpv`: **Does not exist yet**.
- **Target Abstractions / Chat Status**:
  - `VideoPlayer`, `VideoPlayerFactory`, `NativeD3D11VideoPlayer`, `LibMpvVideoPlayer`, and `VideoEngineType`: **None exist** (only `DirectMemoryVideoPlayer` exists).
  - Watch Party Live Chat / E2EE / Attachments: **Do not exist** — only an empty reserved Guest slot `Box(Modifier.weight(0.32f).fillMaxHeight())` in `DesktopMoviePlayerScreen.kt:L2616-L2622`.

### Top 3 Blockers & Findings
1. **Direct `.mediaPlayer` & `MediaPlayerEventAdapter` leakage across active screens**
   - `DesktopHomeScreen.kt:L438-L439, L623-L700` directly calls `pipPlayer.mediaPlayer.controls().play()/pause()/stop()`, bypassing `DirectMemoryVideoPlayer.desiredPlayingState`.
   - `DesktopMoviePlayerScreen.kt:L834-L835, L1150-L1195, L1257, L1259, L1697, L1700, L2208, L2211, L3054, L3076` reaches directly into `mediaPlayer` and instantiates `uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter`.
   - `DesktopSeriesPlayerScreen.kt:L506-L520, L1357, L1575` similarly instantiates `MediaPlayerEventAdapter` and reads `subpictures().trackDescriptions()` directly.
2. **Five existing native JVM crash logs (`hs_err_pid*.log`) in `skiko-windows-x64.dll`**
   - Files: `hs_err_pid3096.log`, `hs_err_pid6208.log`, `hs_err_pid13204.log`, `hs_err_pid25156.log`, `hs_err_pid35304.log`.
   - Every crash faults inside `skiko-windows-x64.dll` during `org.jetbrains.skiko.SkiaLayer.update$skiko` under `DIRECT3D` — a major baseline stability signal before introducing GL↔D3D11 shared textures (`WGL_NV_DX_interop2`).
3. **Unsafe `libvlccore` memory probing & dead legacy `SwingPanel` players**
   - `LibVlcLiveSubScale` (`DirectMemoryVideoPlayer.kt:L1024-L1154`) calls Win32 `IsBadReadPtr` and scans hardcoded struct offsets (`40L..224L step 8L`, `104L..224L step 8L`) to poke `sub-text-scale`.
   - Two unused legacy files still pull `SwingPanel` and `EmbeddedMediaPlayerComponent`: `DesktopInlinePlayerPanel.kt` and `DesktopVideoPlayerScreen.kt`.

### Live-Repo Drift vs Older Notes
| Item | Expected / Assumed | Actual Live Repo |
| :--- | :--- | :--- |
| VLC warm-up function | `warmUpVlcBinariesAsync` | `VlcWarmupManager.ensureWarmedUpAndVerified()` (`VlcWarmupManager.kt:L72`) |
| Motion files | `AppleTvMotion.kt` | `FluidMotionKit.kt`, `PosterZoomTransition.kt` |
| Spinner symbol | `PacedLoadingSpinner` | `PacedBufferingSpinner.kt` (plus `PacedAnimationUtils.kt`, `DesktopFramePacer.kt`) |
| Pixel upload API | `writePixels` | `writeBmp.installPixels(info, writeBytes, nativePitch)` (`DirectMemoryVideoPlayer.kt:L380`) |
| Subtitle sync offset | Existing `sub-delay`/offset | **Not implemented** anywhere in `src/main/kotlin/` |
| Library/Series cache TTL | 7-day SSD TTL expiration | **No TTL check** in `DesktopLibraryCache.kt` or `DesktopSeriesCache.kt` (timestamp stored, never expired on read) |
| HTTP client in `LocalStreamServer` | `OkHttpClient` pool | Raw `java.net.HttpURLConnection` (zero `okhttp3` imports in `src/main/kotlin/`, despite `coil-network-okhttp:3.0.4`) |
| `java.net.preferIPv4Stack` | `true` (from Gradle) | `build.gradle.kts:L57` sets `true`, but `Main.kt:L266` **overwrites it to `"false"`** |
| Workspace root contents | Kotlin-only project | Also contains an unrelated Figma Make / React+Vite scaffold (`src/App.tsx`, `AGENTS.md`, `package.json`, `vite.config.ts`) |
| `DesktopDetailScreen.kt` | Active screen | Unused (zero external callers in `src/main/kotlin/`) |
| `VideoPlayer` / `LibMpvVideoPlayer` | Partial draft / stub | Does not exist |
| Watch Party E2EE Chat | Possible landing | Not implemented; empty `0.32f` Guest `Box` placeholder only |

---

## 2. Feature & Subsystem Inventory

| # | Subsystem | Status | Key Verified Details | Key Files | LibVLC Coupled? |
| :-: | :--- | :--- | :--- | :--- | :---: |
| 1 | Onboarding, BYOC Auth & Multi-Profile | Exists (SHA-1 helper unconfirmed) | 5-step setup wizard, Error 403 Test User prompt, isolated `%APPDATA%\Clotube\profiles\<sanitized_email>\` (fallback `~/.clotube`), staged secrets migration | `auth/DesktopAuthManager.kt`, `data/DesktopProfileManager.kt`, `ui/screens/DesktopSetupWizardScreen.kt`, `ui/screens/DesktopLoginScreen.kt` | N |
| 2 | Startup, Boot Warm-Up, Snapshots & Image Cache | Exists | `DIRECT3D`, `compose.interop.blending=false`, Win32 borderless fullscreen (`SetWindowLong`/`SetWindowPos`/`DwmSetWindowAttribute`), exit watchdog + `flushBlockingOnWindowClose`, `cw_hero_snapshot.json` & `cw_shelf_snapshot.json` atomic `.tmp` rename (`ATOMIC_MOVE`), `HeroSlotState`, `DesktopCanonicalImageCache` | `Main.kt`, `ui/screens/DesktopBootScreen.kt`, `media/VlcWarmupManager.kt`, `data/DesktopContinueWatchingSnapshotStore.kt`, `ui/state/HeroSlotState.kt`, `image/DesktopCanonicalImageCache.kt` | **Y** |
| 3 | Media Library, Language Grouping & Drive Ingestion | Partial | Unified `clotube/` (`Movies/`, `Series/`, `History/`) + legacy folder aliases, `CHUNK_SIZE = 4` progressive scan, inherited folder language + metadata fallback, disk cache (**missing 7-day TTL check**) | `data/DesktopDriveDirectoryManager.kt`, `data/DesktopDriveScanner.kt`, `data/DesktopLibraryCache.kt`, `data/DesktopSeriesCache.kt` | N |
| 4 | Hybrid Global Search, Detail Views & Inline Trailers | Exists | 250 ms debounced search (`ONLINE_DEBOUNCE_MS = 250L`), IMDb/Cinemeta/TMDB/Collection/iTunes/Wikipedia providers, Roman-numeral normalization, `local_recent_searches.json` atomic write; trailers via IMDb GraphQL, InnerTube (`X-Goog-Visitor-Id`), Piped, Invidious, local `yt-dlp`, `failedQualityIndices` step-down | `data/DesktopGlobalSearchEngine.kt`, `data/DesktopSearchHistoryManager.kt`, `data/DesktopOnlineMetadataResolver.kt`, `ui/components/DesktopGlobalSearchOverlay.kt` | **Y** |
| 5 | Watchlist & Official Release Sequences | Exists | Tombstone `isDeleted`, atomic `.tmp` + `ATOMIC_MOVE`, built-in MCU/Star Wars slates, bidirectional `clotube/History/clotube_watchlist.json` (`NonCancellable`) and `clotube_sequences.json` sync | `ui/screens/DesktopWatchlistScreen.kt`, `data/DesktopWatchlistManager.kt`, `data/DesktopWatchlistSync.kt`, `data/DesktopSequenceManager.kt`, `data/DesktopSequenceSync.kt` | N |
| 6 | Watch History & Google Drive V2 Sync Contract | Exists | `clotube_active_sync.json` & `clotube_archive.json` (`v: 2`, `MAX_V2_PAYLOAD_BYTES = 28 * 1024`), `normalizeTimestampMs` -> `normalizeEpochMs`, readiness gate (`isTargetFrameReady` / `areVideoControlsReady`) | `data/DesktopHistoryModelsV2.kt`, `data/DesktopWatchHistoryManager.kt`, `data/DesktopWatchHistorySync.kt` | N |
| 7 | Discover, Home UI, Design System, Motion & Eco Lifecycle | Exists | `ClotubeStudioTokens`, `HeroStackedCarousel`, `DesktopDiscoverScreen`, `FluidMotionKit`, `PosterZoomTransition`, `PacedBufferingSpinner`, `PacedAnimationUtils`, `DesktopFramePacer`, `AppLifecycleManager` | `ui/theme/ClotubeStudioTokens.kt`, `ui/components/HeroStackedCarousel.kt`, `ui/screens/DesktopDiscoverScreen.kt`, `ui/motion/FluidMotionKit.kt`, `ui/motion/PosterZoomTransition.kt`, `ui/components/PacedBufferingSpinner.kt`, `ui/components/DesktopFramePacer.kt`, `lifecycle/AppLifecycleManager.kt` | N |
| 8 | Core Video Player, Overlays, Subtitles, Intro Skip & PiP | Partial | Adaptive DAR (`videoAspectRatio`), `LiveVideoAmbientProducer` (24×14, 400 ms, 42 ms 2-stage EMA), `DesktopPauseOverlay`, `CinemaColorFilter`, `Ctrl+Scroll` scale (25%–300%) + `SubtitleScaleOsdBadge`, `SubtitleCanvasOverlay`, `>= 90%` auto-completion, `SeriesUpNextPromptOverlay`, `introSkipSeconds`, `derivedStateOf` HUD, `WindowsScreenWakeLock`, hoisted `MoviePipSession` drag/4-corner resize. **Missing**: subtitle sync offset (`sub-delay`), `VideoPlayer` interface | `media/DirectMemoryVideoPlayer.kt`, `media/DesktopTrackPreferences.kt`, `media/WindowsScreenWakeLock.kt`, `ui/screens/DesktopMoviePlayerScreen.kt`, `ui/screens/DesktopSeriesDetailScreen.kt`, `ui/screens/DesktopSeriesPlayerScreen.kt`, `ui/components/DesktopMoviePipOverlay.kt`, `ui/components/YouTubeAmbientBackdrop.kt`, `ui/components/DesktopPauseOverlay.kt`, `ui/components/CinemaColorFilter.kt`, `ui/components/SubtitleZoomOverlay.kt` | **Y** |
| 9 | Watch Party / Watch Together (+ Chat Slot) | Exists (Chat unimplemented) | `/stream` + `/proxy` HTTP 206 (`LocalStreamServer`, client-matched UA/Referer, redirect following), `SharedFanOutBuffer` (32/64/128/160/192 MiB RAM tiers), `LanShareServer` (LAN + Tailscale `100.64.0.0/10`), pure-JDK RFC 6455 `/sync`, 120 ms deadzone / 120–200 ms hysteresis / `0.92x–1.08x` rate nudge / `>2500 ms` hard seek, `REQUEST_SYNC`, `syncAllGuests`, `META_UPDATE`, `SESSION_ENDED` modal, `boundMediaId` isolation, reserved `0.32f` empty Guest chat slot | `media/LocalStreamServer.kt`, `media/SharedFanOutBuffer.kt`, `media/LanShareServer.kt`, `media/WatchPartySyncController.kt` | N (control plane; UI player hooks are **Y**) |
| 10 | Settings Hub, Diagnostics, Updater & Packaging | Exists | 6 tabs (`ACCOUNT`, `PLAYBACK`, `DISPLAY`, `AUDIO_SUBS`, `STORAGE`, `ABOUT`), real cache bytes + clear, `groupMoviesByLanguage` toggle, subtitle presets (50/100/150%), 3-tier updater (`curl.exe -4 --ssl-no-revoke` -> JDK `HTTP_1_1` -> PowerShell `WebClient`), Skip / 24h Remind Later, rolling `clotube.log` (5 MB cap) | `data/DesktopAppSettings.kt`, `ui/screens/DesktopSettingsScreen.kt`, `update/DesktopUpdateManager.kt`, `ui/components/DesktopUpdateDialog.kt`, `build.gradle.kts` | N (`build.gradle.kts` **Y**) |
| 11 | **Extra / Unlisted**: Utilities, Dialogs & Dead Legacy Screens | Exists | Win32 dark COM file pickers, GitHub release-notes markdown dialog, network monitor + offline popup, 3 unused legacy screens/components (`DesktopDetailScreen`, `DesktopInlinePlayerPanel`, `DesktopVideoPlayerScreen`) | `ui/utils/NativeDarkFilePicker.kt`, `ui/utils/SubtitleFilePicker.kt`, `ui/components/DesktopReleaseNotesDialog.kt`, `network/DesktopNetworkMonitor.kt`, `ui/components/OfflineConnectionPopup.kt`, `ui/screens/DesktopDetailScreen.kt`, `ui/components/DesktopInlinePlayerPanel.kt`, `ui/screens/DesktopVideoPlayerScreen.kt` | **Y** (last 2 unused files) |

---

## 3. `vlcj` / `DirectMemoryVideoPlayer` Coupling Map

Every verified reference to `uk.co.caprica`, `vlcj`, `libvlc`/`libvlccore`, `DirectMemoryVideoPlayer`, `.mediaPlayer`, `currentFrame`/`frameTick`, `:input-slave`, `:http-reconnect`, `sub-text-scale`, `SwingPanel`, and `VlcWarmupManager`:

| File | Lines / Symbol | Coupled Symbol or Feature | Required Adapter Change |
| :--- | :--- | :--- | :--- |
| `build.gradle.kts` | L36, L57, L72–L74 | `uk.co.caprica:vlcj:4.8.3`, `-Dcompose.interop.blending=false`, `package-resources` | Keep `vlcj` during dual-engine rollout; add explicit `net.java.dev.jna:jna` + `jna-platform` before ever removing `vlcj`. |
| `Main.kt` | L3, L42–L43, L140–L166, L277, L296 | `setupLibVlcEnvironment()`, `VlcWarmupManager`, `RuntimeUtil`, `NativeDiscovery`, `compose.interop.blending=false` | Branch environment setup on `DesktopAppSettings.state.videoEngine`; add `setupLibMpvEnvironment()` without removing LibVLC path. |
| `ui/screens/DesktopBootScreen.kt` | L47, L188–L195 | `VlcWarmupManager.needsFirstBootSetup()` / `ensureWarmedUpAndVerified()` | Dispatch warm-up by active engine (`MpvWarmupManager` pages `libmpv-2.dll` + deps; skips `vlc-cache-gen.exe`). |
| `media/VlcWarmupManager.kt` | L9–L10, L19–L233 | `libvlc.dll`, `libvlccore`, `plugins.dat`, `vlc-cache-gen.exe`, `MediaPlayerFactory` probe | Preserve for `LIBVLC`; introduce parallel `MpvWarmupManager` for `LIBMPV`. |
| `media/DirectMemoryVideoPlayer.kt` | L19–L26, L62–L72, L380, L599–L610, L932–L944, L1024–L1154 | `MediaPlayerFactory`, `EmbeddedMediaPlayer`, `RV32` double-buffer `installPixels`, `:sub-text-scale`, `:http-reconnect`, `:input-slave`, `addSafeEventListener(MediaPlayerEventListener)`, `LibVlcLiveSubScale` | Implement `VideoPlayer` interface (or wrap via `LibVlcVideoPlayer`). Replace `LibVlcLiveSubScale` in mpv with `sub-scale`. |
| `media/DesktopTrackPreferences.kt` | L5–L6, L130–L170 | `applyStickyPreferences(mediaPlayer: MediaPlayer)`, `TrackDescription` | Change signature to `applyStickyPreferences(player: VideoPlayer)` backed by `getAudioTracks()` / `getSubtitleTracks()` + ISO-639 codes. |
| `ui/screens/DesktopHomeScreen.kt` | L122, L198–L199, L306–L309, **L438–L439, L623–L700**, L1289–L1509 | `ActiveMoviePlayerHolder`, `PipOwnerPlayerHolder`, 10 raw `pipPlayer.mediaPlayer.controls().play()/pause()/stop()` calls | Retype holders to `VideoPlayer?`; replace all raw `.mediaPlayer.controls()` calls with `VideoPlayer.play()/pause()/stop()` (also eliminates `desiredPlayingState` bypass). |
| `ui/screens/DesktopMoviePlayerScreen.kt` | L105, L115–L116, L199–L202, L470, **L834–L835**, L941, **L1150–L1195**, **L1257/L1259**, L1543–L1560, **L1697/L1700**, L2069–L2100, **L2208/L2211**, **L3054/L3076**, L3257–L3583, L4078–L4081 | `DirectMemoryVideoPlayer`, `MediaPlayerEventAdapter`, raw `p.mediaPlayer` control/track calls, inline `Canvas` drawing `frameTick`/`currentFrame` + `activeColorFilter` | Construct via `VideoPlayerFactory.create(...)`; switch to `addPlaybackListener`; use `getActive*TrackId()` / `get*Tracks()`; render via `player.RenderVideo(...)`. |
| `ui/screens/DesktopSeriesDetailScreen.kt` | L86, L115, L132–L137, L240, L845, L920, L1083 | `DirectMemoryVideoPlayer`, `pendingReleasePlayer`, `Clotube-VLC-Teardown` | Retype to `VideoPlayer` and construct via `VideoPlayerFactory.create(...)`. |
| `ui/screens/DesktopSeriesPlayerScreen.kt` | L70, L75–L76, L131–L338, L216, **L506–L520**, L910–L940, **L1357**, **L1575**, L1449–L2039 | `DirectMemoryVideoPlayer`, `MediaPlayerEventAdapter`, raw `subpictures().trackDescriptions()`, inline `Canvas` drawing `frameTick`/`currentFrame` | Retype to `VideoPlayer`; replace raw event/track calls; render via `player.RenderVideo(...)`. |
| `ui/components/DesktopMoviePipOverlay.kt` | L73, L162–L164, L308–L325 | `MoviePipSession.player: DirectMemoryVideoPlayer`, `Canvas` reading `frameTick`/`currentFrame` | Retype field to `VideoPlayer`; delegate drawing to `player.RenderVideo(...)`. |
| `ui/components/DesktopGlobalSearchOverlay.kt` | L119, L2254–L2266, L4223, L4412, L4477–L4506 | Hoisted `trailerPlayer: DirectMemoryVideoPlayer?`, `audioStreamUrl`, `TrailerPlayerViewport` `Canvas` | Instantiate via `VideoPlayerFactory.create(...)` (keep hoisted above inline↔fullscreen reparenting); render via `trailerPlayer.RenderVideo(...)`. |
| `ui/components/YouTubeAmbientBackdrop.kt` | L25, L32, L110, L158–L161 | `DirectMemoryVideoPlayer?`, `player.currentFrame.asSkiaBitmap()` | Change param to `VideoPlayer?`; sample via `player.sampleAmbientFrame(24, 14)` so GPU-resident mpv keeps ambient glow working. |
| `ui/components/DesktopInlinePlayerPanel.kt` | L31, L54–L58, L371 | Unused `SwingPanel` + `EmbeddedMediaPlayerComponent` | Keep untouched during dual-engine phase or remove in cleanup PR (zero callers). |
| `ui/screens/DesktopVideoPlayerScreen.kt` | L19, L35–L38, L306 | Unused `SwingPanel` + `EmbeddedMediaPlayerComponent` | Keep untouched during dual-engine phase or remove in cleanup PR (zero callers). |

> **Non-coupling note**: `LanShareServer.kt:L326`, `LocalStreamServer.kt:L351`, `WatchPartySyncController.kt:L708, L867`, and `WindowsScreenWakeLock.kt:L62` mention LibVLC only in comments — they have zero `vlcj` imports or runtime coupling.

---

## 4. `libmpv` Risk & Adaptation Matrix

### Rendering Path Comparison (Skiko Direct3D 11)
| Option | Airspace / Overlays / PiP | Inline Trailer & DPI (125%/150%) | Performance & HDR | Recommendation |
| :--- | :--- | :--- | :--- | :--- |
| **Option A**: Off-screen `mpv_render_context` (`MPV_RENDER_API_TYPE_OPENGL`) → `WGL_NV_DX_interop2` → Skia `BackendRenderTarget` | Zero occlusion — full Compose z-order for HUD, `DesktopPauseOverlay`, `WatchTogetherJoinPanel`, `SESSION_ENDED`, PiP drag/resize/rounded corners, future 32% chat panel, `SubtitleScaleOsdBadge` | Full support; zero fractional-DPI seams | Zero-copy GPU, `vo=gpu-next` HDR | **Target production path** — requires NVIDIA + AMD + Intel iGPU verification due to `WGL_NV_DX_interop2` quirks and the 5 existing `skiko-windows-x64.dll` crashes. |
| **Option B**: `--wid=<HWND>` + synchronized transparent overlay window | **Breaks** PiP rounded corners, dragging, 4-corner resize | **Breaks** scrollable inline trailer inside `DesktopGlobalSearchOverlay`, multi-monitor DPI scaling, Alt+Tab z-order, `KeyboardFocusManager` focus | Native swapchain | **Reject**. |
| **Option C**: `MPV_RENDER_API_TYPE_SW` → existing double-buffered `installPixels` Skia `Bitmap`s | Zero occlusion — identical Compose surface contract | Full support; zero DPI seams | CPU pixel copy; defers zero-copy HDR | **Use for Phase 1 bring-up & permanent fallback** if GPU interop init fails on a user's driver. |

### Subsystem Risk Matrix
| Area | Risk | Concrete Finding & Mitigation |
| :--- | :---: | :--- |
| **Rendering, PiP & Skiko Stability** | **HIGH** | Five `hs_err_pid*.log` crashes in `skiko-windows-x64.dll` (`SkiaLayer.update$skiko`). Ship Option C (`MPV_RENDER_API_TYPE_SW`) first to isolate demuxer/sync/libass regressions from D3D11/WGL interop faults; wrap Option A init in a runtime fallback to Option C. Preserve `compose.interop.blending=false`. |
| **Native C/JNA Threading & Teardown** | **HIGH** | Call `mpv_create` → pre-init options → `mpv_initialize`. Run a dedicated daemon `mpv_wait_event` loop; **never** invoke synchronous `mpv_command` inside the event callback thread. Guard every native call with `AtomicBoolean` + `nativeLifecycleLock`; invoke `mpv_terminate_destroy` on a daemon thread so EDT close and `Main.kt`'s exit watchdog never deadlock. Pin explicit JNA version in `build.gradle.kts`. |
| **HDR / `libplacebo` & `CinemaColorFilter`** | **HIGH** | `CinemaColorFilter.ToneMappedColorFilter` (`CinemaColorFilter.kt:L6-L24`) applies a hardcoded 8-bit BT.2020→Rec.709 matrix (`-0.065f` black crush, `1.22x` contrast, `1.35x` saturation). With `vo=gpu-next` (`tone-mapping=bt.2390` or `spline`, `target-prim=bt.709` SDR / `bt.2020` HDR), keeping `CinemaColorFilter` enabled **double-tone-maps and crushes blacks**. Pass `applyColorFilter = null` for `LIBMPV` (or map the Settings toggle to mpv properties). |
| **Ambient Glow (`LiveVideoAmbientProducer`)** | **MEDIUM** | `YouTubeAmbientBackdrop.kt:L158-L161` samples `player.currentFrame.asSkiaBitmap()` every `400 ms` into a `24×14` Skia `Surface` + 2-stage EMA (`42 ms` ticks, `0.045f` alpha, `0.015f` deadband). GPU-resident Option A yields `currentFrame == null`, silencing ambient glow unless `VideoPlayer.sampleAmbientFrame(24, 14)` provides an async low-res readback (or throttled `screenshot-raw`). |
| **Demuxer RAM Back-Buffer vs Quota & Watch Party** | **MEDIUM** | Auto-scale `demuxer-max-back-bytes` mirroring `SharedFanOutBuffer.recommendedWindowCapacityBytes()` (`SharedFanOutBuffer.kt:L692-L702`): **64 MiB** (≤8 GB RAM), **192 MiB** (≤16 GB), **256 MiB** (>16 GB) for `< 50 ms` in-RAM `-10s` rewinds (0 KB Drive traffic, 0 SSD wear). Cap `demuxer-max-bytes` at **64–128 MiB** (`cache=yes`, `cache-on-disk=no`) to protect Google Drive daily quotas and keep Watch Party Guests inside `SharedFanOutBuffer`'s live window. Use `absolute+keyframes` for `-10s/+10s` skips; `exact` for scrubber drags & Watch Party hard seeks. |
| **Watch Party Sync & Readiness Gate** | **MEDIUM** | `WatchPartySyncController.kt:L2158-L2167` invariants: `120 ms` deadzone, `120–200 ms` hysteresis, `0.92x–1.08x` temporary nudge (`speed` with `audio-pitch-correction=yes`, never altering `defaultSpeed`), `>2500 ms` hard seek, explicit `"pause"="yes"/"no"` writes (never `cycle pause`), `suppressDriftCorrectionFor(3_200L)` on `aid`/`sid` switches, `boundMediaId` isolation. Keep `isTargetFrameReady == false` until initial resume seek completes **and** post-seek frame renders. |
| **4K Trailers & `LocalStreamServer`** | **MEDIUM** | Replace `:input-slave` with mpv `audio-files` / `audio-file` pointing at `/proxy` URLs. Keep `LocalStreamServer.kt:L630-L668` UA/Referer/redirect/Range forwarding and enable mpv reconnect (`stream-lavf-o=reconnect=1,reconnect_streamed=1,reconnect_delay_max=5`). Add a singleton `OkHttpClient` pool in `LocalStreamServer.kt` (separate optimization) to eliminate cold-seek TLS handshakes. Wire `MPV_END_FILE_REASON_ERROR` → `hasPlaybackError = true` so `failedQualityIndices` steps down cleanly. |
| **`.msi` Packaging, Warm-Up & Licensing** | **MEDIUM** | Bundle `libmpv-2.dll` + all transitive runtime DLLs under `package-resources/windows/mpv` (~80–120 MB delta; preserve `upgradeUuid`). Add `MpvWarmupManager` (Standby RAM + Defender warm read; omit `vlc-cache-gen.exe`). **Licensing**: confirm the chosen Windows `libmpv-2.dll` binary is **LGPL** (`--disable-gpl`) vs **GPL** before distributing `.msi` installers; GPL requires corresponding source disclosure. |
| **Subtitles (`libass`) & Audio Preferences** | **LOW** | Replaces unsafe `LibVlcLiveSubScale` JNA probing with `mpv_set_property_string("sub-scale", ...)`. Native `libass` handles `.srt/.ass/.vtt/.sub/.ssa` via `sub-add` with full ASS/SSA styling (`SubtitleCanvasOverlay` remains only for `LIBVLC`/fallback). Expose `sub-delay` when implementing the currently absent subtitle sync offset control. Resolve ISO-639 sticky prefs via `track-list` → `aid`/`sid`. |
| **Android Scope Boundary** | **LOW** | Sibling `../Clotube/` stays on LibVLC; shared Google Drive V2 contract (`clotube_active_sync.json`, `clotube_archive.json`, `clotube_watchlist.json`, `clotube_sequences.json`, epoch-ms normalization, `< 28 KB` payload cap) requires zero changes. |

---

## 5. Target `VideoPlayer` Interface Delta

No `VideoPlayer` interface exists in the repo today. Extract one matching the exact surface required by `DesktopMoviePlayerScreen`, `DesktopSeriesDetailScreen`, `DesktopSeriesPlayerScreen`, `DesktopMoviePipOverlay`, `DesktopGlobalSearchOverlay` (trailers), `YouTubeAmbientBackdrop`, and `WatchPartySyncController`:

| Category | Required Members | `libmpv` Mapping / Notes |
| :--- | :--- | :--- |
| **Identity & State** | `mediaUrl`, `boundMediaId`, `isDisposed`, `isPlaying`, `isBuffering`, `hasPlaybackError`, `isFirstFrameRendered`, `isTargetFrameReady`, `isPlaybackFrameReady`, `intendedPlayingState`, `currentTimeMs`, `totalDurationMs`, `positionFraction` | `boundMediaId` preserves Guest history isolation & PiP ownership. `hasPlaybackError` fires on `MPV_END_FILE_REASON_ERROR` to trigger trailer `failedQualityIndices` step-down. Keep strict `isTargetFrameReady` latch before HUD reveal / watch-history writes. |
| **Adaptive DAR** | `videoAspectRatio: Float`, `hasDetectedAspectRatio: Boolean` | Read `video-params/aspect` (fallback SAR-aware `dwidth / dheight`). Preserves `animateFloatAsState` + `BoxWithConstraints` + `roundToInt()` flush normal-mode viewport. |
| **Playback & Sync** | `play()`, `pause()`, `stop()`, `togglePlayPause()`, `togglePlayPauseAndReturnTarget(notifyCallback = false): Boolean`, `onUserTogglePlayPause`, `seekToTime(timeMs, isUserScrub = true, exact = isUserScrub)`, `seekToFraction(fraction, isUserScrub = true)`, `playbackSpeed`, `setPlaybackRate(rate)`, `applyTemporarySyncRate(rate)` | Explicit `"pause"="no"/"yes"` writes (**never** `cycle pause`) backed by `desiredPlayingState`. Add `exact` flag (`false` → `absolute+keyframes` for `-10s/+10s`; `true` → `exact` for scrub & Watch Party hard seeks). `applyTemporarySyncRate` writes `speed` with `audio-pitch-correction=yes`, **never** mutating `playbackSpeed` or `defaultSpeed`. |
| **Track-Switch Guard** | `lastTrackSwitchEpochMs: Long`, `onLocalTrackSwitchStart: (() -> Unit)?` | Must fire on every `aid` / `sid` switch so `WatchPartySyncController.suppressDriftCorrectionFor(3_200L)` remains wired. |
| **Audio & Subtitles** | `volume`, `isMuted`, `setMuted`, `toggleMute`, `adjustVolume`, `setVolumeLevel`, `getAudioTracks()`, `getSubtitleTracks()`, `getActiveAudioTrackId()`, `getActiveSubtitleTrackId()`, `setAudioTrack(id, desc)`, `setSubtitleTrack(id, desc, isOff)`, `loadExternalSubtitle(path)`, `reactivateExternalSubtitle()`, `externalSubtitleName`, `externalSubtitleCues`, `currentSubtitleScalePercent`, `applySubtitleScale(percent)`, **new** `setSubtitleDelayMs(delayMs: Long)` | Use `track-list`, `aid`, `sid`, `sub-add`, `sub-scale`, and `sub-delay` (for future sync-offset UI). `externalSubtitleCues` returns empty when `libass` renders natively. |
| **Events & Reload** | `addPlaybackListener(VideoPlayerEventListener): Boolean`, `removePlaybackListener(VideoPlayerEventListener)`, `restartStream(newMediaUrl, seekMs = 0L, newAudioStreamUrl = null)`, `release()` | Replaces `uk.co.caprica.vlcj...MediaPlayerEventListener` for `onFinished` / `onError`. `restartStream` maps to `loadfile` + `audio-files` (replacing `:input-slave`). |
| **Render & Ambient** | `@Composable fun RenderVideo(modifier: Modifier, contentScale: ContentScale, applyColorFilter: ColorFilter?)`, `currentFrame: ImageBitmap?`, `frameTick: Int`, **new** `fun sampleAmbientFrame(width: Int = 24, height: Int = 14): ImageBitmap?` | Allows swapping SW `Canvas` ↔ GL/D3D11 Skia texture with zero screen changes. `sampleAmbientFrame` keeps `LiveVideoAmbientProducer` alive when `currentFrame == null`. |
| **Engine Toggle** | `enum class VideoEngineType { LIBVLC, LIBMPV }` in `DesktopAppSettings.kt` (default `LIBVLC`) + `VideoPlayerFactory.create(...)` | Enables instant rollback & side-by-side A/B validation in Settings → Playback Engine. |

---

## 6. Recommended Migration Order

Keep `VideoEngineType.LIBVLC` as default until all acceptance checks pass on real hardware (including NVIDIA + Intel iGPU):

| Step | Change Summary | Files (1–2 core files + call sites) | Acceptance Check |
| :-: | :--- | :--- | :--- |
| **1** | Extract `VideoPlayer` interface, `VideoPlayerEventListener`, and `VideoPlayerFactory` (zero behavior change) | New `media/VideoPlayer.kt`, `media/VideoPlayerFactory.kt`, update `media/DirectMemoryVideoPlayer.kt` | Project builds cleanly; `LIBVLC` runtime behavior identical. |
| **2** | Remove all direct `.mediaPlayer` & `MediaPlayerEventAdapter` leaks from active UI and track prefs | `ui/screens/DesktopHomeScreen.kt`, `ui/screens/DesktopMoviePlayerScreen.kt`, `ui/screens/DesktopSeriesPlayerScreen.kt`, `media/DesktopTrackPreferences.kt` | Zero `uk.co.caprica` imports outside `DirectMemoryVideoPlayer.kt`, `VlcWarmupManager.kt`, `Main.kt` (and 2 unused legacy files). |
| **3** | Add `VideoEngineType` toggle (`LIBVLC` default), `RenderVideo(...)`, and `sampleAmbientFrame(...)` | `data/DesktopAppSettings.kt`, `ui/screens/DesktopSettingsScreen.kt`, `ui/components/DesktopMoviePipOverlay.kt`, `ui/components/DesktopGlobalSearchOverlay.kt`, `ui/components/YouTubeAmbientBackdrop.kt`, player screens | `LIBVLC` matches baseline visually: PiP drag/resize, Trailers, Ambient Glow, `CinemaColorFilter`, adaptive DAR. |
| **4** | Pin explicit JNA; implement `LibMpvNative` + `LibMpvVideoPlayer` with **Option C (SW render)** first | `build.gradle.kts`, new `media/LibMpvNative.kt`, `media/LibMpvVideoPlayer.kt` (+ optional `package-resources/windows/mpv`) | `< 50 ms` `-10s` rewind with **0 KB/s Drive traffic**; clean mid-stream exit (`Esc`/window close, no hang or `hs_err`); Watch Party Host↔Guest (`0.92x–1.08x` nudge, `>2.5s` hard seek, `pause` lock, track-switch holdoff, `SESSION_ENDED`); PiP handoff; 4K YouTube trailer quality step-down; `.ass`/`.srt` via `libass` + live `sub-scale`. |
| **5** | Add `MpvWarmupManager` and branch `Main.kt` / `DesktopBootScreen.kt` startup by engine | New `media/MpvWarmupManager.kt`, `Main.kt`, `ui/screens/DesktopBootScreen.kt` | Cold post-reboot boot under `LIBMPV` loads `libmpv-2.dll` cleanly without invoking `vlc-cache-gen.exe`. |
| **6** | Upgrade `LibMpvVideoPlayer` to **Option A (`vo=libmpv` GL → D3D11 shared texture)** + `vo=gpu-next` HDR | `media/LibMpvVideoPlayer.kt`, `DesktopMoviePlayerScreen.kt` / `DesktopSeriesPlayerScreen.kt` (disable `CinemaColorFilter` under `LIBMPV`) | Accurate 4K HDR10 tone-mapping without shadow crush; Ambient Glow active via `sampleAmbientFrame`; zero airspace occlusion or 1px seam at 125%/150% DPI; automatic fallback to Option C if interop init fails on Intel/AMD/NVIDIA. |
| **7** | Post-soak cleanup & release readiness (separate milestone) | `build.gradle.kts`, `media/LocalStreamServer.kt`, remove dead `DesktopInlinePlayerPanel.kt` / `DesktopVideoPlayerScreen.kt` | Confirm LGPL build compliance for bundled `libmpv-2.dll`; optionally add singleton `OkHttpClient` keep-alive pool in `LocalStreamServer.kt`; flip default to `LIBMPV` only after soak. |
