# Doon

**Doom on the Glyph Matrix of the Nothing Phone (3) and Phone (4a) Pro.**

Doon runs the real Doom engine on your phone and sends the picture to the LED
matrix on the back. Play on the screen with your status on the Glyph, or turn
the phone over and play on the LEDs alone.

![The phone screen next to a simulation of the Glyph Matrix](docs/demo.gif)

The recording starts in FACE mode: while you play on the screen, whoever is in
front of you sees your marine's face react on the back of the phone. It then
switches to MAP mode, which sends the game itself to the matrix, and opens the
automap.

The matrix on the right is a simulation: it draws, LED by LED, the frames the
app sends to the Glyph during a real play session. It is not a photo of a
phone. The same recording as a video, for both matrix sizes, is attached to
each [release](https://github.com/jonx/Doon/releases).

## Supported phones

| Phone | Matrix | Status |
|-------|--------|--------|
| Nothing Phone (3) | 25x25 | Developed and played on this phone |
| Nothing Phone (4a) Pro | 13x13 | Implemented from the SDK documentation, not yet tested on hardware |
| Any other arm64 phone, Android 14+ | none | The game runs on the screen, with an on-screen preview of the matrix |

If you own a Phone (4a) Pro, a report in the
[issues](https://github.com/jonx/Doon/issues) on what the matrix shows is
welcome.

## Install

1. Download `doon-<version>.apk` from the
   [releases page](https://github.com/jonx/Doon/releases).
2. Open it on the phone and allow the installation from your browser or file
   manager when Android asks.

The APK is not on Google Play, so Android shows its usual warning for apps
installed from a file. Each release lists the SHA-256 of the APK and a link to
its antivirus report, so you can check that the file you downloaded is the one
that was scanned:

```bash
shasum -a 256 doon-<version>.apk
```

### What the app can access

Doon asks for two permissions: vibration, and Nothing's permission to drive the
Glyph Matrix. It has no network permission, so it cannot send or receive
anything. It reads the gyroscope to turn the player. It does not ask for
storage, location, contacts, camera or microphone.

## Glyph modes

Tap **GLYPH** to cycle through the modes. The square in the top left corner of
the screen previews what the matrix shows.

| Mode | Phone screen | Glyph Matrix |
|------|--------------|--------------|
| **OFF** | The game | Nothing |
| **FACE** | The game | The player's face from the status bar |
| **MAP** | The game | The part of the picture you selected with CROP |
| **FULLGLYPH** | Large touch zones only | The game |

In FULLGLYPH you hold the phone with its back towards you. The screen is split
into large zones you find by feel: fire, use, weapon, menu. You walk and turn by
tilting the phone. **EXIT GLYPH** at the top returns to the normal view.

| FACE: the player's face | The same frame on the 25x25 matrix (simulated) | A frame on the 13x13 matrix (simulated) |
|---|---|---|
| ![FACE mode](docs/screen-face.png) | ![Face on the matrix](docs/glyph-face.png) | ![13x13 matrix](docs/glyph-13.gif) |

Honest expectations: 25 LEDs across is very little. Faces, doors, corridors and
muzzle flashes read well; a wall of textures seen up close is a field of dots.
On 13x13 you get light, movement and large shapes, not detail.

## Screenshots

| MAP mode | CROP: choose what goes to the matrix |
|---|---|
| ![MAP mode](docs/screen-map.png) | ![Crop](docs/screen-crop.png) |

| OPTS: rendering settings, with the live preview below the panel |
|---|
| ![Settings](docs/screen-settings.png) |

## Controls

- **Direction pad** (left): walk forward and backward, turn left and right
- **FIRE**, **USE**, **WPN**: shoot, open doors, next weapon
- **RUN**: hold to run
- **MAP**: toggle the automap
- **Gyroscope**: rotate the phone to turn
- **ESC**: the Doom menu
- **OPTS**: rendering settings for the matrix
- **CROP**: drag a rectangle over the part of the picture sent to the matrix
- **ROTATE**: change the screen orientation

## Matrix rendering

The engine draws a 320x200 picture. `MatrixRenderer` reduces it to one
brightness value per LED:

- crop to the selected region, keeping the aspect ratio
- luminance with adjustable contrast, gamma and brightness
- ordered dithering (Bayer 4x4), so that 25 LEDs across suggest more shades
- optional edge sharpening
- rotation to follow the orientation of the phone

The default crop is the central square of the 3D view, which fills the matrix.
On the 13x13 matrix there are too few LEDs for dithering to help, so it is off
by default there, with edge sharpening and a stronger contrast instead. All of
this can be changed under **OPTS**, where **LED Power** also sets the overall
brightness of the matrix.

## Build from source

### Requirements

- JDK 17
- Android SDK with platform 35, the NDK and CMake 3.22 (Android Studio installs all three)

### Steps

1. Clone the repository.
2. Download `glyph-matrix-sdk-2.0.aar` from Nothing's
   [GlyphMatrix Developer Kit](https://github.com/Nothing-Developer-Programme/GlyphMatrix-Developer-Kit)
   and place it in `app/libs/`.
3. Download `freedoom1.wad` from the
   [Freedoom releases](https://github.com/freedoom/freedoom/releases) and place
   it in `app/src/main/assets/`.
4. Build and install:

```bash
./gradlew installDebug
adb shell am start -n com.doon.app/.DoonActivity
```

`./gradlew assembleRelease` produces an unsigned APK, or a signed one if a
`keystore.properties` file with `storeFile`, `storePassword`, `keyAlias` and
`keyPassword` exists at the root of the project.

## Source layout

```
app/src/main/
├── cpp/
│   ├── PureDOOM.h          # Single-header Doom engine
│   ├── doom_jni.c          # JNI bridge: init, tick, framebuffer, input, sound
│   └── CMakeLists.txt
├── java/com/doon/app/
│   ├── DoonActivity.kt     # Activity, game loop, mode switching
│   ├── doom/
│   │   ├── DoomEngine.kt   # Kotlin wrapper around the JNI bridge, audio thread
│   │   └── GlyphMode.kt    # OFF / FACE / MAP / FULLGLYPH
│   ├── glyph/
│   │   └── GlyphController.kt  # Glyph Matrix SDK wrapper, device detection
│   ├── render/
│   │   └── MatrixRenderer.kt   # Picture to LED brightness values
│   ├── input/
│   │   ├── GyroController.kt   # Gyroscope turning and tilt
│   │   └── HapticController.kt # Vibration feedback
│   └── ui/
│       ├── ControlOverlay.kt     # Toolbar and game pad container
│       ├── GamePadView.kt        # Multi-touch direction pad and buttons
│       ├── BlindControlView.kt   # Touch zones for FULLGLYPH
│       ├── CropFrameView.kt      # Draggable crop rectangle
│       └── RenderSettingsView.kt # Rendering settings panel
└── assets/
    └── freedoom1.wad       # Game data, not in the repository
```

## Credits

- [PureDOOM](https://github.com/Daivuk/PureDOOM) by David St-Louis, a single-header port of the Doom source code released by id Software
- [Freedoom](https://freedoom.github.io/), the free game data
- [Glyph Matrix SDK](https://github.com/Nothing-Developer-Programme/GlyphMatrix-Developer-Kit) by Nothing

## License

GPL-2.0, see [LICENSE](LICENSE). The licences of the engine, the game data and
the Glyph SDK are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Doon is a hobby project. It is not affiliated with or endorsed by id Software,
Bethesda or Nothing. DOOM is a registered trademark of id Software LLC.

## Author

John Knipper, [code@jkn.me](mailto:code@jkn.me)
