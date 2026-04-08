# Doon — Doom on Nothing Phone (3) Glyph Matrix

## What this is
An Android app that runs real Doom (via PureDOOM) on the Nothing Phone (3) with Glyph Matrix integration. Four display modes: normal screen play, player face on back, map on back, or full Doom on the 25x25 LED grid.

## Architecture
- `app/src/main/cpp/PureDOOM.h` — Single-header Doom engine (GPL-2.0)
- `app/src/main/cpp/doom_jni.c` — JNI bridge: init, tick, framebuffer, input, game state
- `app/src/main/java/com/doon/app/doom/DoomEngine.kt` — Kotlin wrapper around JNI
- `app/src/main/java/com/doon/app/doom/GlyphMode.kt` — OFF / FACE / MAP / FULLGLYPH
- `app/src/main/java/com/doon/app/glyph/GlyphController.kt` — Glyph Matrix SDK wrapper
- `app/src/main/java/com/doon/app/render/MatrixRenderer.kt` — Bitmap → 25x25 brightness
- `app/src/main/java/com/doon/app/input/` — Gyro, Haptic controllers
- `app/src/main/java/com/doon/app/ui/ControlOverlay.kt` — RadialGamePad-based controls
- `app/src/main/java/com/doon/app/ui/CropFrameView.kt` — Draggable crop rectangle
- `app/src/main/java/com/doon/app/ui/RenderSettingsView.kt` — Render options panel
- `app/src/main/java/com/doon/app/DoonActivity.kt` — Main activity, game loop, mode switching
- `app/src/main/assets/freedoom1.wad` — Open-source WAD (BSD license, not in repo)

## PureDOOM API
- `doom_init(argc, argv, flags)` → init with WAD path
- `doom_update()` → one game tick
- `doom_get_framebuffer(4)` → 320x200 RGBA pixels
- `doom_key_down/up(key)` → input
- `doom_mouse_move(dx, dy)` → turning
- `players[consoleplayer].health/armorpoints/ammo[]` → game state

## Glyph Modes
- **OFF**: Normal Doom on phone screen, glyph matrix off
- **FACE**: Doom on screen + player face sprite cropped from status bar shown on back
- **MAP**: Doom on screen + cropped viewport on back
- **FULLGLYPH**: Doom rendered to 25x25 glyph matrix, virtual controls cover the phone screen

## Build
- Android Studio, Kotlin + NDK (C), CMake
- Needs: GlyphMatrixSDK.aar in app/libs/, NDK installed
- Target: arm64-v8a (Nothing Phone 3)
- WAD: freedoom1.wad bundled in assets (28MB, BSD license, not in repo)
