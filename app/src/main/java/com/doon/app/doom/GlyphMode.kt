package com.doon.app.doom

/**
 * The four Glyph Matrix display modes.
 *
 * OFF        — Normal Doom on screen, Glyph Matrix off
 * FACE       — Doom on screen, player face/status on back (for spectators)
 * MAP        — Doom on screen, automap on back
 * FULLGLYPH  — Doom rendered on Glyph Matrix, virtual controls on screen
 */
enum class GlyphMode {
    OFF,
    FACE,
    MAP,
    FULLGLYPH,
}
