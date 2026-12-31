/**
 * JNI bridge between Android/Kotlin and PureDOOM.
 */

#include <jni.h>
#include <android/log.h>
#include <string.h>
#include <stdlib.h>
#include <stdio.h>
#include <time.h>
#include <setjmp.h>
#include <pthread.h>
#include <signal.h>
#include <unistd.h>

// Override exit/print BEFORE including PureDOOM
#define DOOM_IMPLEMENTATION
#include "PureDOOM.h"

#define LOG_TAG "DoomCore"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// ── Custom callbacks for PureDOOM ────────────────────────

static void my_doom_print(const char* str) {
    if (str) {
        __android_log_print(ANDROID_LOG_INFO, "DOOM", "%s", str);
    }
}

// PureDOOM ends by calling exit(), from its Quit menu or from I_Error. A jump back
// to the JNI entry point lets the app close its window instead of dying mid-frame.
// sigsetjmp/siglongjmp also restore the signal mask when the jump leaves a handler.
static sigjmp_buf exit_jump;
static int exit_code_saved = 0;

// Mutex: PureDOOM is NOT thread-safe. Every call into the engine takes it.
static pthread_mutex_t doom_mutex = PTHREAD_MUTEX_INITIALIZER;

// The engine keeps its whole state in C globals: it is initialised once per process,
// and once it has exited or crashed it is never called again.
static int doom_ready = 0;
static volatile int doom_stopped = 0;

// Only the thread that is inside doom_init/doom_update may jump back to exit_jump:
// the jump target is that thread's stack frame.
static struct sigaction old_sigsegv_action;
static volatile int in_doom_call = 0;
static pthread_t doom_thread;

static int on_doom_thread(void) {
    return in_doom_call && pthread_equal(pthread_self(), doom_thread);
}

static void sigsegv_handler(int sig, siginfo_t *info, void *context) {
    if (on_doom_thread()) {
        LOGE("SIGSEGV inside PureDOOM (addr=%p), stopping the engine", info->si_addr);
        in_doom_call = 0;
        siglongjmp(exit_jump, 2);
    }
    // Not our crash — forward to old handler
    if (old_sigsegv_action.sa_flags & SA_SIGINFO) {
        old_sigsegv_action.sa_sigaction(sig, info, context);
    } else if (old_sigsegv_action.sa_handler != SIG_DFL && old_sigsegv_action.sa_handler != SIG_IGN) {
        old_sigsegv_action.sa_handler(sig);
    } else {
        _exit(128 + sig);
    }
}

static void install_sigsegv_handler() {
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = sigsegv_handler;
    sa.sa_flags = SA_SIGINFO;
    sigaction(SIGSEGV, &sa, &old_sigsegv_action);
}

static void my_doom_exit(int code) {
    LOGI("DOOM exit called with code %d", code);
    exit_code_saved = code;
    if (on_doom_thread()) {
        in_doom_call = 0;
        siglongjmp(exit_jump, 1);
    }
    // No frame to return to on this thread.
    _exit(code);
}

// ── JNI Functions ────────────────────────────────────────

JNIEXPORT jboolean JNICALL
Java_com_doon_app_doom_DoomEngine_nativeInit(JNIEnv *env, jobject thiz, jstring wad_path) {
    const char *path = (*env)->GetStringUTFChars(env, wad_path, NULL);
    if (!path) {
        LOGE("Failed to get WAD path string");
        return JNI_FALSE;
    }

    pthread_mutex_lock(&doom_mutex);
    if (doom_ready) {
        // The activity was recreated inside the same process: the game is still there.
        (*env)->ReleaseStringUTFChars(env, wad_path, path);
        pthread_mutex_unlock(&doom_mutex);
        return doom_stopped ? JNI_FALSE : JNI_TRUE;
    }

    LOGI("Initializing DOOM with WAD: %s", path);

    // PureDOOM looks for WAD files in $DOOMWADDIR by hardcoded names
    // (doom1.wad, doom.wad, doom2.wad, etc.)
    // Extract the directory from the WAD path and set both HOME and DOOMWADDIR
    char wad_directory[512];
    strncpy(wad_directory, path, sizeof(wad_directory) - 1);
    wad_directory[sizeof(wad_directory) - 1] = '\0';
    char *last_slash = strrchr(wad_directory, '/');
    if (last_slash) *last_slash = '\0';

    setenv("HOME", wad_directory, 1);
    setenv("DOOMWADDIR", wad_directory, 1);
    LOGI("Set HOME=%s DOOMWADDIR=%s", wad_directory, wad_directory);

    // Set our custom callbacks BEFORE doom_init
    doom_set_print(my_doom_print);
    doom_set_exit(my_doom_exit);
    install_sigsegv_handler();

    char *argv[] = {
        "doon",
        NULL
    };
    int argc = 1;

    // Catch any exit() calls from PureDOOM
    if (sigsetjmp(exit_jump, 1) != 0) {
        LOGE("DOOM init called exit(%d)", exit_code_saved);
        doom_ready = 1;
        doom_stopped = 1;
        (*env)->ReleaseStringUTFChars(env, wad_path, path);
        pthread_mutex_unlock(&doom_mutex);
        return JNI_FALSE;
    }
    doom_thread = pthread_self();
    in_doom_call = 1;

    int flags = DOOM_FLAG_HIDE_MOUSE_OPTIONS
              | DOOM_FLAG_HIDE_SOUND_OPTIONS
              | DOOM_FLAG_HIDE_MUSIC_OPTIONS
              | DOOM_FLAG_MENU_DARKEN_BG;
    doom_init(argc, argv, flags);
    in_doom_call = 0;
    doom_ready = 1;

    (*env)->ReleaseStringUTFChars(env, wad_path, path);
    pthread_mutex_unlock(&doom_mutex);

    LOGI("DOOM initialized successfully");
    return JNI_TRUE;
}

// Returns JNI_FALSE once the engine has exited or crashed. It must not be ticked again.
JNIEXPORT jboolean JNICALL
Java_com_doon_app_doom_DoomEngine_nativeTick(JNIEnv *env, jobject thiz) {
    pthread_mutex_lock(&doom_mutex);
    if (!doom_ready || doom_stopped) {
        pthread_mutex_unlock(&doom_mutex);
        return JNI_FALSE;
    }
    if (sigsetjmp(exit_jump, 1) != 0) {
        LOGI("DOOM stopped (code=%d)", exit_code_saved);
        in_doom_call = 0;
        doom_stopped = 1;
        pthread_mutex_unlock(&doom_mutex);
        return JNI_FALSE;
    }
    doom_thread = pthread_self();
    in_doom_call = 1;
    doom_update();
    in_doom_call = 0;
    pthread_mutex_unlock(&doom_mutex);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_doon_app_doom_DoomEngine_nativeGetFramebuffer(JNIEnv *env, jobject thiz, jintArray pixels) {
    pthread_mutex_lock(&doom_mutex);
    const unsigned char *fb = (doom_ready && !doom_stopped) ? doom_get_framebuffer(4) : NULL; // RGBA
    if (!fb) {
        pthread_mutex_unlock(&doom_mutex);
        return;
    }

    jint *buf = (*env)->GetIntArrayElements(env, pixels, NULL);
    if (!buf) {
        pthread_mutex_unlock(&doom_mutex);
        return;
    }

    // Convert RGBA -> ARGB (Android Bitmap format)
    int total = 320 * 200;
    for (int i = 0; i < total; i++) {
        unsigned char r = fb[i * 4 + 0];
        unsigned char g = fb[i * 4 + 1];
        unsigned char b = fb[i * 4 + 2];
        unsigned char a = fb[i * 4 + 3];
        buf[i] = (a << 24) | (r << 16) | (g << 8) | b;
    }

    (*env)->ReleaseIntArrayElements(env, pixels, buf, 0);
    pthread_mutex_unlock(&doom_mutex);
}

// ── Input ────────────────────────────────────────────────

JNIEXPORT void JNICALL
Java_com_doon_app_doom_DoomEngine_nativeKeyDown(JNIEnv *env, jobject thiz, jint key) {
    pthread_mutex_lock(&doom_mutex);
    if (doom_ready && !doom_stopped) doom_key_down((doom_key_t)key);
    pthread_mutex_unlock(&doom_mutex);
}

JNIEXPORT void JNICALL
Java_com_doon_app_doom_DoomEngine_nativeKeyUp(JNIEnv *env, jobject thiz, jint key) {
    pthread_mutex_lock(&doom_mutex);
    if (doom_ready && !doom_stopped) doom_key_up((doom_key_t)key);
    pthread_mutex_unlock(&doom_mutex);
}

JNIEXPORT void JNICALL
Java_com_doon_app_doom_DoomEngine_nativeMouseMove(JNIEnv *env, jobject thiz, jint dx, jint dy) {
    pthread_mutex_lock(&doom_mutex);
    if (doom_ready && !doom_stopped) doom_mouse_move(dx, dy);
    pthread_mutex_unlock(&doom_mutex);
}

JNIEXPORT void JNICALL
Java_com_doon_app_doom_DoomEngine_nativeMouseButton(JNIEnv *env, jobject thiz, jint button, jboolean pressed) {
    pthread_mutex_lock(&doom_mutex);
    if (doom_ready && !doom_stopped) {
        if (pressed) {
            doom_button_down((doom_button_t)button);
        } else {
            doom_button_up((doom_button_t)button);
        }
    }
    pthread_mutex_unlock(&doom_mutex);
}

// ── Game State ───────────────────────────────────────────

JNIEXPORT jint JNICALL
Java_com_doon_app_doom_DoomEngine_nativeGetHealth(JNIEnv *env, jobject thiz) {
    return players[consoleplayer].health;
}

JNIEXPORT jint JNICALL
Java_com_doon_app_doom_DoomEngine_nativeGetArmor(JNIEnv *env, jobject thiz) {
    return players[consoleplayer].armorpoints;
}

JNIEXPORT jint JNICALL
Java_com_doon_app_doom_DoomEngine_nativeGetAmmo(JNIEnv *env, jobject thiz) {
    weapontype_t w = players[consoleplayer].readyweapon;
    ammotype_t ammo_type = weaponinfo[w].ammo;
    if (ammo_type == am_noammo) return -1;
    return players[consoleplayer].ammo[ammo_type];
}

JNIEXPORT jint JNICALL
Java_com_doon_app_doom_DoomEngine_nativeGetWeapon(JNIEnv *env, jobject thiz) {
    return (jint)players[consoleplayer].readyweapon;
}

JNIEXPORT jint JNICALL
Java_com_doon_app_doom_DoomEngine_nativeGetMapNumber(JNIEnv *env, jobject thiz) {
    return gamemap;
}

JNIEXPORT jint JNICALL
Java_com_doon_app_doom_DoomEngine_nativeGetEpisode(JNIEnv *env, jobject thiz) {
    return gameepisode;
}

JNIEXPORT jboolean JNICALL
Java_com_doon_app_doom_DoomEngine_nativeIsPlayerDead(JNIEnv *env, jobject thiz) {
    return players[consoleplayer].playerstate == PST_DEAD ? JNI_TRUE : JNI_FALSE;
}

// ── Sound ────────────────────────────────────────────────

// PureDOOM mixes a fixed block of 512 stereo frames (1024 shorts) per call.
#define DOOM_SOUND_FRAMES 512

JNIEXPORT jint JNICALL
Java_com_doon_app_doom_DoomEngine_nativeGetSoundBuffer(JNIEnv *env, jobject thiz, jshortArray buffer, jint len) {
    if (len > DOOM_SOUND_FRAMES) len = DOOM_SOUND_FRAMES;
    if (len <= 0 || (*env)->GetArrayLength(env, buffer) < len * 2) return 0;
    // The mixer reads the same channel tables the game tick writes.
    pthread_mutex_lock(&doom_mutex);
    const short *snd = (doom_ready && !doom_stopped) ? doom_get_sound_buffer() : NULL;
    if (snd) (*env)->SetShortArrayRegion(env, buffer, 0, len * 2, snd);
    pthread_mutex_unlock(&doom_mutex);
    return snd ? len * 2 : 0; // number of shorts written (interleaved stereo)
}

JNIEXPORT void JNICALL
Java_com_doon_app_doom_DoomEngine_nativeShutdown(JNIEnv *env, jobject thiz) {
    LOGI("DOOM shutdown");
}
