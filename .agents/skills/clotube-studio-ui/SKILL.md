---
name: clotube-studio-ui
description: Autonomous UI/UX designer for Clotube Desktop. Designs and builds Compose Multiplatform pages, grids, filters, and navigation matching Clotube's Studio Obsidian design system without needing external Figma files.
---

# Clotube Desktop Autonomous UI/UX Design Skill

Whenever asked to design, create, or update a desktop page or UI component in `com.clotube.desktop`:

## 1. Visual Design System (`ClotubeStudioTokens`)
- **Canvas & Surfaces:**
  - `VoidCanvas` (`#07090E`) for the main workspace background.
  - `RecessedChrome` (`#0A0D14`) for the slide-in sidebar drawer and chrome containers.
  - `ElevatedSurface` (`#10141E`) for search pills, inactive filter chips, and surface cards.
  - `ElevatedHover` (`#161C29`) for hover states on cards, rows, and chips.
- **Accents & Interactive Controls:**
  - `StudioWhite` (`#F8FAFC`) fill with `StudioWhiteInk` (`#090C12`) text for selected genre/filter capsules and primary CTAs.
  - `CinemaCobalt` (`#5B9BF8`) for active navigation rail bars, focus outlines, and interactive links.
  - Strictly avoid `1.dp` wireframe outlines around poster cards, neon cyan (`#00E5FF`), or generic SaaS boilerplate subtitles.

## 2. Standard Page Layout Blueprints
- **Catalog & Discovery Grids:**
  - Top section: Clean typographic page title (`26.sp–30.sp`, Bold, `Color.White`) + horizontal scrollable capsule filter strip (`RoundedCornerShape(20.dp)`).
  - Media Cards: Full-bleed `2:3` portrait poster artwork (`RoundedCornerShape(10.dp)`) using `rememberCanonicalArtwork`, subtle corner status badges (`In Drive` vs. `Not in Drive`, Watchlist status), and crisp title + tabular-numeral (`fontFeatureSettings = "tnum"`) release year directly below the poster on `VoidCanvas`.
- **Navigation & Search Behavior:**
  - Every sidebar destination in `DesktopNavSection` renders as a full workspace page inside `DesktopHomeScreen`.
  - Clicking the top search bar or pressing `Ctrl+K` navigates directly to `DesktopNavSection.DISCOVER` and focuses search.
  - Selecting any other sidebar tab immediately switches to that page and clears active search overlays/queries.

## 3. Architecture & Verification Rules
- Bind UI components directly to real models (`DesktopMediaItem`, `GlobalSearchResult`, `DesktopGlobalSearchEngine`, `DesktopDriveCatalogMatcher`, `DesktopSearchHistoryManager`).
- Never alter `DirectMemoryVideoPlayer`, `LocalStreamServer`, `DesktopDriveScanner`, or `Main.kt` unless explicitly instructed.
- Always verify edits by running `.\gradlew.bat compileKotlin` until `BUILD SUCCESSFUL`.