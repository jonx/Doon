# Doon

**Doom on the Nothing Phone (3) Glyph Matrix.**

Play Doom on the 25x25 LED grid on the back of your Nothing Phone (3). The game renders on the rear Glyph Matrix while you control it from the front touchscreen — or just play normally on the phone screen with the Glyph showing your status.

## Glyph Modes

| Mode | Phone Screen | Glyph Matrix (back) |
|------|-------------|---------------------|
| **OFF** | Doom gameplay | Nothing |
| **FACE** | Doom gameplay | Player face sprite from the status bar |
| **MAP** | Doom gameplay | Game viewport cropped to your selection |
| **FULLGLYPH** | Virtual controls only | Full Doom rendered to 25x25 LEDs |

Tap the **GLYPH** button to cycle through modes. Use **CROP** to select exactly which part of the game frame goes to the matrix.

## Controls

- **D-pad** (left): Move forward/backward, turn left/right
- **FIRE / USE / WPN** (right): Shoot, open doors, switch weapons
- **JUMP**: Run (classic Doom has no jump)
- **DUCK**: Toggle automap (classic Doom has no duck)
- **Gyroscope**: Turn left/right by rotating the phone
- **ESC**: Open Doom menu
- **OPTS**: Render settings (contrast, dithering, gamma, etc.)
- **CROP**: Drag a rectangle to select what region goes to the Glyph
- **ROTATE**: Cycle screen orientation

## Glyph Rendering

The 320x200 Doom framebuffer is converted to 25x25 brightness values (0-255) using:

- Luminance conversion with configurable contrast and gamma
- Bayer 4x4 ordered dithering for sub-level detail
- Aspect-ratio-preserving downscale (no stretching)
- Automatic rotation to match device orientation
- Viewport cropping (saved between sessions)

## Building

### Requirements

- Android Studio
- Android NDK (any recent version)
- CMake (via SDK Manager)
- Nothing Phone (3) with system version >= 2025-08-01

### Setup

1. Clone the repo
2. Download `glyph-matrix-sdk-2.0.aar` from [Nothing's GlyphMatrix Developer Kit](https://github.com/Nothing-Developer-Programme/GlyphMatrix-Developer-Kit) and place it in `app/libs/`
3. Download `freedoom1.wad` from [Freedoom releases](https://github.com/freedoom/freedoom/releases) and place it in `app/src/main/assets/`
4. Open in Android Studio, build and run on your Nothing Phone (3)

### From command line

```bash
./gradlew installDebug
adb shell am start -n com.doon.app/.DoonActivity
```

## Architecture

```
app/src/main/
├── cpp/
│   ├── PureDOOM.h          # Single-header Doom engine
│   ├── doom_jni.c          # JNI bridge (init, tick, framebuffer, input, state)
│   └── CMakeLists.txt
├── java/com/doon/app/
│   ├── DoonActivity.kt     # Main activity, game loop, mode switching
│   ├── doom/
│   │   ├── DoomEngine.kt   # Kotlin wrapper around JNI
│   │   └── GlyphMode.kt    # OFF / FACE / MAP / FULLGLYPH
│   ├── glyph/
│   │   └── GlyphController.kt  # Nothing Glyph Matrix SDK wrapper
│   ├── render/
│   │   ├── MatrixRenderer.kt       # Bitmap → 25x25 with dithering
│   │   ├── GlyphFaceRenderer.kt    # Pixel art face (unused, real sprite used instead)
│   │   └── RenderSettingsView.kt   # Settings panel with toggles + sliders
│   ├── input/
│   │   ├── GyroController.kt       # Gyroscope turning
│   │   ├── HeadingController.kt    # Magnetometer heading
│   │   └── HapticController.kt     # Vibration feedback
│   └── ui/
│       ├── ControlOverlay.kt   # RadialGamePad-based touch controls
│       └── CropFrameView.kt    # Draggable crop rectangle
└── assets/
    └── freedoom1.wad        # Open-source Doom WAD (not in repo)
```

## Credits

- **[PureDOOM](https://github.com/Daivuk/PureDOOM)** by David St-Louis — single-header Doom engine
- **[Freedoom](https://freedoom.github.io/)** — open-source game data (BSD license)
- **[RadialGamePad](https://github.com/Swordfish90/RadialGamePad)** by Filippo Scognamiglio — virtual gamepad library
- **[Nothing Glyph Matrix SDK](https://github.com/Nothing-Developer-Programme/GlyphMatrix-Developer-Kit)** — LED matrix API

## License

GPL-2.0 — see [LICENSE](LICENSE).

## Author

John Knipper — [code@jkn.me](mailto:code@jkn.me)
