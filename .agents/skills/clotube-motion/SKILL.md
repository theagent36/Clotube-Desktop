---
name: clotube-motion
description: Design and implement GPU-accelerated transitions, micro-interactions, and screen animations for Clotube Desktop (Jetpack Compose Multiplatform on Windows 10/11). Use whenever adding or modifying page transitions, popups, modals, card animations, carousels, or loading indicators.
---

# Clotube Desktop Motion & Transition Skill

## Core Architecture Rules
1. **Zero Layout Re-measurement:** Run all scale, translation, rotation, and alpha animations strictly inside `Modifier.graphicsLayer { ... }` or `Modifier.drawWithContent { ... }`. Never animate layout padding, width, or height at 60–165 FPS.
2. **Reuse `FluidMotionKit` Tokens:** Always import and use `com.clotube.desktop.ui.motion.FluidMotionKit`:
   - `CinemaDecel = CubicBezierEasing(0.12f, 1f, 0.2f, 1f)` for smooth entrances and border blooms.
   - `SilkSpring = spring<Float>(dampingRatio = 0.78f, stiffness = 380f)` for spatial movement and hover lifts.
   - `TactilePress = spring<Float>(dampingRatio = 0.85f, stiffness = 500f)` for click/press compression.
3. **Focus & Refresh-Rate Safety:** Never use unthrottled `CircularProgressIndicator` or unbounded `rememberInfiniteTransition` loops. Gate continuous animations on `AppLifecycleManager.isAppActive` and use `PacedLoadingSpinner` / `PacedBufferingSpinner` or coroutine-driven `Animatable` progress bars.
4. **No Native `Dialog` / `DropdownMenu` for Animated Popups:** Native AWT/Swing dialog windows bypass Skia `graphicsLayer` transitions. Render modals and popovers as root-layered Compose overlays (`.zIndex(50f)`) using a content-retention buffer so exit animations complete before unmounting.

## Transition Recipes by Pattern
- **Top-Level & Settings Tab Navigation:** Use `AnimatedContent` with Direction-Aware Horizon Slide & Depth Cross-Dissolve (`64px` directional horizontal slide + `0.985f -> 1.0f` scale + `300ms` enter / `220ms` exit).
- **Button-Anchored Popups & Context Menus:** Use `scaleIn` + `fadeIn` (`240ms`, `CubicBezierEasing(0.16f, 1f, 0.3f, 1f)`) and `scaleOut` + `fadeOut` (`190ms`, `FastOutLinearInEasing`) with `TransformOrigin` pinned to the trigger button (`pivotY = 1.0f`) or cursor (`TransformOrigin(0f, 0f)`).
- **Card Grids & Lists:** Wrap items with `FluidEntranceContainer(index)` (capped stagger delay) and apply `Modifier.fluidInteractiveCard(...)` for GPU hover scale and cyan border bloom.
- **Video Player Overlays:** Keep `enter = EnterTransition.None` on initial load overlays so Frame 1 is instantaneous, and animate `exit = fadeOut(tween(320, easing = FastOutSlowInEasing))` once the first frame renders.