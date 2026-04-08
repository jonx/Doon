package com.doon.app.doom

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/**
 * Kotlin wrapper around PureDOOM via JNI.
 *
 * Handles WAD extraction from assets, engine lifecycle,
 * framebuffer access, input, and game state queries.
 */
class DoomEngine {

    companion object {
        private const val TAG = "DoomEngine"
        const val DOOM_WIDTH = 320
        const val DOOM_HEIGHT = 200
        const val FRAME_SIZE = DOOM_WIDTH * DOOM_HEIGHT

        // PureDOOM key constants — must match doom_key_t enum in PureDOOM.h
        const val KEY_LEFT = 0xac        // DOOM_KEY_LEFT_ARROW
        const val KEY_UP = 0xad          // DOOM_KEY_UP_ARROW
        const val KEY_RIGHT = 0xae       // DOOM_KEY_RIGHT_ARROW
        const val KEY_DOWN = 0xaf        // DOOM_KEY_DOWN_ARROW
        const val KEY_FIRE = 0x9d        // DOOM_KEY_CTRL (0x80 + 0x1d)
        const val KEY_USE = 0x20         // DOOM_KEY_SPACE
        const val KEY_STRAFE_L = 0x2c    // DOOM_KEY_COMMA
        const val KEY_STRAFE_R = 0x2e    // DOOM_KEY_PERIOD
        const val KEY_ENTER = 0x0d       // DOOM_KEY_ENTER
        const val KEY_ESCAPE = 0x1b      // DOOM_KEY_ESCAPE
        const val KEY_SHIFT = 0xb6       // DOOM_KEY_SHIFT (0x80 + 0x36) = run
        const val KEY_TAB = 0x09         // DOOM_KEY_TAB = automap
        const val KEY_1 = 0x31
        const val KEY_2 = 0x32
        const val KEY_3 = 0x33
        const val KEY_4 = 0x34
        const val KEY_5 = 0x35
        const val KEY_6 = 0x36
        const val KEY_7 = 0x37

        init {
            System.loadLibrary("doomcore")
        }
    }

    // Pixel buffer reused every frame (ARGB_8888)
    private val pixelBuffer = IntArray(FRAME_SIZE)
    private val framebuffer = Bitmap.createBitmap(DOOM_WIDTH, DOOM_HEIGHT, Bitmap.Config.ARGB_8888)

    // Audio: PureDOOM outputs 11025 Hz stereo 16-bit
    private val SAMPLE_RATE = 11025
    private val SOUND_SAMPLES = 512 // samples per call
    private val soundBuffer = ShortArray(SOUND_SAMPLES * 2) // stereo
    private var audioTrack: AudioTrack? = null

    private var initialized = false

    /**
     * Extract WAD from assets and initialize the engine.
     */
    fun init(context: Context, wadAssetName: String = "freedoom1.wad"): Boolean {
        try {
            // Extract as "doom1.wad" because PureDOOM searches by hardcoded names
            val wadFile = extractWad(context, wadAssetName, "doom1.wad")
            val result = nativeInit(wadFile.absolutePath)
            initialized = result
            if (result) {
                Log.i(TAG, "DOOM engine initialized with ${wadFile.name}")
                initAudio()
            } else {
                Log.e(TAG, "DOOM engine init failed")
            }
            return result
        } catch (e: Exception) {
            Log.e(TAG, "Init error", e)
            return false
        }
    }

    /**
     * Run one game tick and return the rendered frame.
     */
    fun tick(): Bitmap {
        if (!initialized) return framebuffer
        nativeTick()
        nativeGetFramebuffer(pixelBuffer)
        framebuffer.setPixels(pixelBuffer, 0, DOOM_WIDTH, 0, 0, DOOM_WIDTH, DOOM_HEIGHT)
        pumpAudio()
        return framebuffer
    }

    private fun initAudio() {
        try {
            val bufSize = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(bufSize.coerceAtLeast(SOUND_SAMPLES * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack?.play()
            Log.i(TAG, "Audio initialized: ${SAMPLE_RATE}Hz stereo")
        } catch (e: Exception) {
            Log.e(TAG, "Audio init failed", e)
            audioTrack = null
        }
    }

    private fun pumpAudio() {
        val track = audioTrack ?: return
        try {
            val written = nativeGetSoundBuffer(soundBuffer, SOUND_SAMPLES)
            if (written > 0) {
                track.write(soundBuffer, 0, written)
            }
        } catch (e: Exception) {
            // Don't crash the game loop over audio issues
        }
    }

    // ── Input ────────────────────────────────────────────

    fun keyDown(key: Int) { if (initialized) nativeKeyDown(key) }
    fun keyUp(key: Int) { if (initialized) nativeKeyUp(key) }
    fun mouseMove(dx: Int, dy: Int) { if (initialized) nativeMouseMove(dx, dy) }
    fun mouseButton(button: Int, pressed: Boolean) { if (initialized) nativeMouseButton(button, pressed) }

    // ── Game State ───────────────────────────────────────

    data class GameState(
        val health: Int,
        val armor: Int,
        val ammo: Int,
        val weapon: Int,
        val episode: Int,
        val map: Int,
        val isDead: Boolean,
    )

    fun getGameState(): GameState {
        if (!initialized) return GameState(100, 0, 50, 0, 1, 1, false)
        return GameState(
            health = nativeGetHealth(),
            armor = nativeGetArmor(),
            ammo = nativeGetAmmo(),
            weapon = nativeGetWeapon(),
            episode = nativeGetEpisode(),
            map = nativeGetMapNumber(),
            isDead = nativeIsPlayerDead(),
        )
    }

    fun shutdown() {
        if (initialized) {
            nativeShutdown()
            initialized = false
        }
        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null
    }

    fun isInitialized() = initialized

    // ── Asset Extraction ─────────────────────────────────

    private fun extractWad(context: Context, assetName: String, targetName: String = assetName): File {
        val outFile = File(context.filesDir, targetName)
        if (outFile.exists() && outFile.length() > 0) {
            Log.i(TAG, "WAD already extracted: ${outFile.absolutePath}")
            return outFile
        }
        Log.i(TAG, "Extracting WAD from assets: $assetName")
        context.assets.open(assetName).use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output, bufferSize = 8192)
            }
        }
        Log.i(TAG, "WAD extracted: ${outFile.length()} bytes")
        return outFile
    }

    // ── JNI Declarations ─────────────────────────────────

    private external fun nativeInit(wadPath: String): Boolean
    private external fun nativeTick()
    private external fun nativeGetFramebuffer(pixels: IntArray)
    private external fun nativeKeyDown(key: Int)
    private external fun nativeKeyUp(key: Int)
    private external fun nativeMouseMove(dx: Int, dy: Int)
    private external fun nativeMouseButton(button: Int, pressed: Boolean)
    private external fun nativeGetSoundBuffer(buffer: ShortArray, samples: Int): Int
    private external fun nativeGetHealth(): Int
    private external fun nativeGetArmor(): Int
    private external fun nativeGetAmmo(): Int
    private external fun nativeGetWeapon(): Int
    private external fun nativeGetMapNumber(): Int
    private external fun nativeGetEpisode(): Int
    private external fun nativeIsPlayerDead(): Boolean
    private external fun nativeShutdown()
}
