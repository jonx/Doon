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
    private var audioTrack: AudioTrack? = null

    private var initialized = false

    /** True once the engine has quit or failed. The process has to end before Doom can run again. */
    @Volatile var stopped = false
        private set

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
        if (!initialized || stopped) return framebuffer
        if (!nativeTick()) {
            // Quit from the menu, or a fatal engine error. The C state cannot be reused.
            stopped = true
            return framebuffer
        }
        nativeGetFramebuffer(pixelBuffer)
        framebuffer.setPixels(pixelBuffer, 0, DOOM_WIDTH, 0, 0, DOOM_WIDTH, DOOM_HEIGHT)
        // Audio pumped on separate thread — never block the game loop
        return framebuffer
    }

    private var audioThread: Thread? = null
    @Volatile private var audioRunning = false
    @Volatile private var audioPaused = false

    /** Silence while the app is in the background. */
    fun pauseAudio() {
        audioPaused = true
        try { audioTrack?.pause() } catch (_: Exception) {}
    }

    fun resumeAudio() {
        audioPaused = false
        try { audioTrack?.play() } catch (_: Exception) {}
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

            // Pump audio on its own thread so it never blocks rendering
            audioRunning = true
            audioThread = Thread({
                val localBuffer = ShortArray(SOUND_SAMPLES * 2)
                while (audioRunning) {
                    try {
                        if (audioPaused || stopped) {
                            Thread.sleep(20)
                            continue
                        }
                        val written = nativeGetSoundBuffer(localBuffer, SOUND_SAMPLES)
                        if (written > 0) {
                            audioTrack?.write(localBuffer, 0, written)
                        } else {
                            Thread.sleep(5)
                        }
                    } catch (e: Exception) {
                        Thread.sleep(10)
                    }
                }
            }, "DoomAudio").apply {
                isDaemon = true
                start()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Audio init failed", e)
            audioTrack = null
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
        audioRunning = false
        audioThread?.join(500)
        audioThread = null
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
        // Copy to a temporary name first: an interrupted copy must never pass for the WAD.
        val partial = File(context.filesDir, "$targetName.part")
        context.assets.open(assetName).use { input ->
            FileOutputStream(partial).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
        if (!partial.renameTo(outFile)) throw java.io.IOException("Could not move the WAD into place")
        Log.i(TAG, "WAD extracted: ${outFile.length()} bytes")
        return outFile
    }

    // ── JNI Declarations ─────────────────────────────────

    private external fun nativeInit(wadPath: String): Boolean
    private external fun nativeTick(): Boolean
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
