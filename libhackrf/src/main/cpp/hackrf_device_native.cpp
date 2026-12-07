#include <jni.h>
#include <string>
#include <cstring>
#include <cstdint>
#include <atomic>
#include <mutex>
#include <android/log.h>
#include <libusb.h>
#include "libhackrf/hackrf.h"
#include "sample_handoff.h"

/**
 * <h1>RF Analyzer - hackrf device native code</h1>
 *
 * Module:      hackrf_device_native.cpp
 * Description: The native jni code which is used by HackrfDevice.kt
 *
 * @author Dennis Mantz
 *
 * Copyright (C) 2025 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public
 * License as published by the Free Software Foundation; either
 * version 2 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA
 */

#define LOG_TAG "NativeLibHackRF"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// ============================================================
// Globals
// ============================================================
// Hands the transfers of the RX callback to HackrfDevice (bound at start, released at stop/close).
static SampleHandoff g_handoff;

// Serializes lifecycle/state transitions for the single native device handle.
static std::mutex g_nativeStateMutex;

// Makes nativeClose() idempotent across threads.
static std::atomic<bool> g_nativeCloseStarted{false};

static inline bool is_close_started() {
    return g_nativeCloseStarted.load(std::memory_order_acquire);
}

// ============================================================
// JNI: Cache JavaVM
// ============================================================
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    g_handoff.init(vm);
    return JNI_VERSION_1_6;
}

// Helper to cast long to hackrf_device*
static inline hackrf_device* get_device_ptr(jlong nativePtr) {
    return reinterpret_cast<hackrf_device*>(nativePtr);
}

// ============================================================
// JNI: get library version string
// Java: public static native String getLibraryVersionString();
// ============================================================
extern "C" JNIEXPORT jstring JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_getLibraryVersionString(
        JNIEnv* env,
        jclass) {

    const char* ver = hackrf_library_version();
    const char* rel = hackrf_library_release();

    const libusb_version* usb_version = libusb_get_version();

    char version_str[256];
    snprintf(version_str, sizeof(version_str),
             "HackRF lib: %s (%s) | libusb: %d.%d.%d.%d%s",
             ver ? ver : "unknown",
             rel ? rel : "unknown",
             usb_version->major, usb_version->minor, usb_version->micro, usb_version->nano,
             usb_version->rc ? usb_version->rc : "");
    return env->NewStringUTF(version_str);
}

// ============================================================
// JNI: Open device by FD
// Java: private static native long nativeOpenFd(int fd);
// Returns: jlong pointer on success OR error code (negative) on failure (same pattern as Airspy wrapper)
// ============================================================
extern "C" JNIEXPORT jlong JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeOpenFd(
        JNIEnv* env,
        jclass /* clazz */,
        jint fd) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    hackrf_device* device = nullptr;
    LOGI("Attempting to open HackRF device with fd: %d", fd);

    // Ensure library initialised
    // LibUSB does not support device discovery on android
    libusb_set_option(NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY, NULL);
    int r = hackrf_init();
    if (r != HACKRF_SUCCESS) {
        LOGE("hackrf_init failed: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(r)), r);
        return static_cast<jlong>(r);
    }

    int result = hackrf_open_fd(fd, &device);
    if (result != HACKRF_SUCCESS) {
        LOGE("hackrf_open_fd failed: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);
        return static_cast<jlong>(result);
    }

    if (device == nullptr) {
        LOGE("nativeOpenFd: hackrf_open_fd returned success but device is null");
        return static_cast<jlong>(HACKRF_ERROR_OTHER);
    }

    // Allow a later close for this newly opened device.
    g_nativeCloseStarted.store(false, std::memory_order_release);

    LOGI("HackRF device opened successfully, pointer: %p", device);
    return reinterpret_cast<jlong>(device);
}

// ============================================================
// JNI: Read version string
// Java: private native String nativeVersionStringRead(long nativePtr);
// ============================================================
extern "C" JNIEXPORT jstring JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeVersionStringRead(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeVersionStringRead: device is closing/closed");
        return nullptr;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeVersionStringRead: Invalid native pointer");
        return nullptr;
    }

    // hackrf_version_string_read terminates the string at version[length]: one byte is kept for
    // that (a device answering with the full length would otherwise write past the buffer).
    char version[128] = {};
    int result = hackrf_version_string_read(device, reinterpret_cast<char *>(&version), sizeof(version) - 1);
    if (result != HACKRF_SUCCESS) {
        LOGE("Failed to read hackrf version string, error: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);
        return nullptr;
    }
    return env->NewStringUTF(version);
}

// ============================================================
// JNI: What the log needs to know about the device: board, revision, firmware, USB API
// Java: private native String nativeDeviceInfo(long nativePtr);
// Returns "<board name>|<details>", or null.
// ============================================================
extern "C" JNIEXPORT jstring JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeDeviceInfo(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);
    if (is_close_started()) return nullptr;
    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) return nullptr;

    char buf[96];
    std::string name;
    std::string details;
    uint8_t boardId = BOARD_ID_UNDETECTED;
    int r = hackrf_board_id_read(device, &boardId);
    bool knownBoard = false;
    if (r == HACKRF_SUCCESS) {
        // The board's name (shown in the app) only for a board libhackrf knows: a clone may
        // report an ID it calls "unrecognized" or "unknown"
        const char* idName = hackrf_board_id_name(static_cast<hackrf_board_id>(boardId));
        knownBoard = hackrf_board_id_platform(static_cast<hackrf_board_id>(boardId)) != 0;
        name = knownBoard ? idName : "HackRF";
        if (knownBoard) snprintf(buf, sizeof(buf), "board ID %u", boardId);
        else snprintf(buf, sizeof(buf), "board ID %u (%s)", boardId, idName);
        details = buf;
    } else {
        name = "HackRF";
        details = std::string("board ID unreadable (") + hackrf_error_name(static_cast<hackrf_error>(r)) + ")";
    }
    uint8_t rev = BOARD_REV_UNDETECTED;
    if (hackrf_board_rev_read(device, &rev) == HACKRF_SUCCESS && rev != BOARD_REV_UNDETECTED) {
        details += std::string(", ") + hackrf_board_rev_name(static_cast<hackrf_board_rev>(rev));
    }
    char version[128] = {};
    r = hackrf_version_string_read(device, version, sizeof(version) - 1);
    details += std::string(", firmware ") + (r == HACKRF_SUCCESS ? version : "unreadable");
    uint16_t usbApi = 0;
    if (hackrf_usb_api_version_read(device, &usbApi) == HACKRF_SUCCESS) {
        snprintf(buf, sizeof(buf), ", USB API %x.%02x", (usbApi >> 8) & 0xFF, usbApi & 0xFF);
        details += buf;
    }
    // A firmware built for another board (hackrf_info reports the same mismatch)
    uint32_t platform = 0;
    if (knownBoard && hackrf_supported_platform_read(device, &platform) == HACKRF_SUCCESS
            && (platform & hackrf_board_id_platform(static_cast<hackrf_board_id>(boardId))) == 0) {
        details += ", FIRMWARE DOES NOT SUPPORT THIS BOARD";
    }
    return env->NewStringUTF((name + "|" + details).c_str());
}

// ============================================================
// JNI: State of the M0 core's sample loop (for the log when samples are missing)
// Java: private native long[] nativeM0State(long nativePtr);
// Returns [requested_mode, request_flag, active_mode, m0_count, m4_count, num_shortfalls,
// longest_shortfall, shortfall_limit, threshold, next_mode, error], or [-1, hackrf_error] if
// the firmware can't tell (USB API before 1.06).
// ============================================================
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeM0State(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);
    if (is_close_started()) return nullptr;
    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) return nullptr;

    hackrf_m0_state st = {};
    int r = hackrf_get_m0_state(device, &st);
    jlong values[11];
    jsize count = 11;
    if (r != HACKRF_SUCCESS) {
        values[0] = -1;
        values[1] = r;
        count = 2;
    } else {
        values[0] = st.requested_mode;
        values[1] = st.request_flag;
        values[2] = st.active_mode;
        values[3] = st.m0_count;
        values[4] = st.m4_count;
        values[5] = st.num_shortfalls;
        values[6] = st.longest_shortfall;
        values[7] = st.shortfall_limit;
        values[8] = st.threshold;
        values[9] = st.next_mode;
        values[10] = st.error;
    }
    jlongArray result = env->NewLongArray(count);
    if (result != nullptr) env->SetLongArrayRegion(result, 0, count, values);
    return result;
}

// ============================================================
// JNI: Name of a hackrf_error (for the Kotlin side's log)
// Java: private static native String nativeErrorName(int error);
// ============================================================
extern "C" JNIEXPORT jstring JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeErrorName(
        JNIEnv* env,
        jclass /* clazz */,
        jint error) {
    return env->NewStringUTF(hackrf_error_name(static_cast<hackrf_error>(error)));
}

// ============================================================
// JNI: Close device
// Java: private native int nativeClose(long nativePtr);
// ============================================================
extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeClose(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGI("nativeClose: close already in progress or already done, skipping");
        return HACKRF_SUCCESS;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeClose: Invalid native pointer or device already closed");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    g_nativeCloseStarted.store(true, std::memory_order_release);

    // Release the Java object before closing: waits for a delivery in progress, later ones are ignored.
    g_handoff.unbind(env);

    LOGI("Closing HackRF device, pointer: %p", device);
    int result = hackrf_close(device);
    if (result != HACKRF_SUCCESS) {
        LOGE("Failed to close HackRF device, error: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);
    }
    // No hackrf_exit(): the libusb context of hackrf_init() stays for the process and is reused
    return result;
}

// ============================================================
// JNI: Is streaming
// Java: private native boolean nativeIsStreaming(long nativePtr);
// ============================================================
extern "C" JNIEXPORT jboolean JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeIsStreaming(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeIsStreaming: device is closing/closed");
        return JNI_FALSE;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeIsStreaming: Invalid native pointer");
        return JNI_FALSE;
    }

    int streaming_status = hackrf_is_streaming(device);
    return (streaming_status == HACKRF_TRUE) ? JNI_TRUE : JNI_FALSE;
}

// ============================================================
// JNI: Set frequency (Hz)
// Java: private native int nativeSetFrequency(long nativePtr, long freqHz);
// ============================================================
extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeSetFrequency(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr,
        jlong freq_hz) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeSetFrequency: device is closing/closed");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeSetFrequency: Invalid native pointer");
        return HACKRF_ERROR_INVALID_PARAM;
    }
    uint64_t freq = static_cast<uint64_t>(freq_hz);
    // Not logged on success: every retune (dragging the spectrum) comes through here.
    int result = hackrf_set_freq(device, freq);
    if (result != HACKRF_SUCCESS) {
        LOGE("Failed to set frequency %llu Hz, error: %s (%d)", (unsigned long long)freq, hackrf_error_name(static_cast<hackrf_error>(result)), result);
    }
    return result;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeSetBasebandFilterBandwidth(
        JNIEnv* env,
        jobject thiz,
        jlong device_ptr,
        jint bandwidth)
{
    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeSetBasebandFilterBandwidth: device is closing/closed");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    hackrf_device* device = reinterpret_cast<hackrf_device*>(device_ptr);

    if(device == nullptr)
        return HACKRF_ERROR_INVALID_PARAM;

    uint32_t bw = hackrf_compute_baseband_filter_bw_round_down_lt((uint32_t)bandwidth);

    return hackrf_set_baseband_filter_bandwidth(device, bw);
}

// ============================================================
// JNI: Set sample rate (double)
// Java: private native int nativeSetSampleRate(long nativePtr, double sampleRate);
// ============================================================
extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeSetSampleRate(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr,
        jdouble samplerate) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeSetSampleRate: device is closing/closed");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeSetSampleRate: Invalid native pointer");
        return HACKRF_ERROR_INVALID_PARAM;
    }
    double rate = static_cast<double>(samplerate);
    LOGI("Setting HackRF sample rate to %f for device %p", rate, device);
    int result = hackrf_set_sample_rate(device, rate);
    if (result != HACKRF_SUCCESS) {
        LOGE("Failed to set sample rate, error: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);
    }
    return result;
}

// ============================================================
// JNI: Set LNA/VGA gains
// Java: private native int nativeSetLnaGain(long nativePtr, int gain);
// Java: private native int nativeSetVgaGain(long nativePtr, int gain);
// ============================================================
extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeSetLnaGain(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr,
        jint value) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeSetLnaGain: device is closing/closed");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeSetLnaGain: Invalid native pointer");
        return HACKRF_ERROR_INVALID_PARAM;
    }
    uint32_t gain_value = static_cast<uint32_t>(value);
    LOGI("Setting HackRF LNA gain to %u for device %p", gain_value, device);
    int result = hackrf_set_lna_gain(device, gain_value);
    if (result != HACKRF_SUCCESS) {
        LOGE("Failed to set LNA gain, error: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);
    }
    return result;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeSetVgaGain(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr,
        jint value) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeSetVgaGain: device is closing/closed");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeSetVgaGain: Invalid native pointer");
        return HACKRF_ERROR_INVALID_PARAM;
    }
    uint32_t gain_value = static_cast<uint32_t>(value);
    LOGI("Setting HackRF VGA gain to %u for device %p", gain_value, device);
    int result = hackrf_set_vga_gain(device, gain_value);
    if (result != HACKRF_SUCCESS) {
        LOGE("Failed to set VGA gain, error: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);
    }
    return result;
}

// ============================================================
// JNI: Enable / Disable RF Amplifier
// Java: private native int nativeSetAmpEnable(long nativePtr, boolean enable);
// ============================================================
extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeSetAmpEnable(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr,
        jboolean value) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeSetAmpEnable: device is closing/closed");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeSetAmpEnable: Invalid native pointer");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    uint8_t enable = (value == JNI_TRUE) ? 1 : 0;
    LOGI("Setting HackRF amplifier to %d for device %p", enable, device);

    int result = hackrf_set_amp_enable(device, enable);
    if (result != HACKRF_SUCCESS) {
        LOGE("Failed to set amplifier state, error: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);
    }

    return result;
}

// ============================================================
// JNI: Enable / Disable Antenna Port Power (Bias-T)
// Java: private native int nativeSetAntennaEnable(long nativePtr, boolean enable);
// ============================================================
extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeSetAntennaEnable(
        JNIEnv* env,
        jobject /* this */,
        jlong nativePtr,
        jboolean value) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeSetAntennaEnable: device is closing/closed");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeSetAntennaEnable: Invalid native pointer");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    uint8_t enable = (value == JNI_TRUE) ? 1 : 0;
    LOGI("Setting HackRF antenna bias power to %d for device %p", enable, device);

    int result = hackrf_set_antenna_enable(device, enable);
    if (result != HACKRF_SUCCESS) {
        LOGE("Failed to set antenna power state, error: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);
    }

    return result;
}

// ============================================================
// HackRF RX callback (runs on hackrf/libusb thread)
// callback signature: int (*hackrf_sample_block_cb_fn)(hackrf_transfer* transfer)
// ============================================================
static int hackrf_callback(hackrf_transfer* transfer) {
    if (is_close_started()) {
        return 0;
    }
    // libhackrf reports no dropped samples
    g_handoff.deliver(transfer->buffer, static_cast<size_t>(transfer->valid_length), 0);
    return 0;
}
// ============================================================
// JNI: Start RX
// Java: private native int nativeStartRX(long nativePtr);
// ============================================================
extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeStartRX(
        JNIEnv* env,
        jobject thiz,
        jlong nativePtr) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGE("nativeStartRX: device is closing/closed");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeStartRX: Invalid native pointer");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    if (!g_handoff.bind(env, thiz)) {
        LOGE("nativeStartRX: HackrfDevice lacks the sample callbacks");
        return HACKRF_ERROR_OTHER;
    }

    // With hardware sync on, the HackRF waits for a trigger pulse before it sends a sample - a mode
    // another program may have left set. hackrf_transfer switches it off before every start, too.
    int syncResult = hackrf_set_hw_sync_mode(device, 0);
    if (syncResult != HACKRF_SUCCESS) {
        LOGW("nativeStartRX: hackrf_set_hw_sync_mode(off) failed: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(syncResult)), syncResult);
    }

    int result = hackrf_start_rx(device, hackrf_callback, nullptr);
    if (result != HACKRF_SUCCESS) {
        LOGE("hackrf_start_rx() failed: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);

        // The device stays open: nativeStopRX()/nativeClose() own its lifecycle, and the Kotlin
        // side still holds the pointer.
        g_handoff.unbind(env);
        return result;
    }

    LOGI("nativeStartRX: HackRF streaming started");
    return result;
}

// ============================================================
// JNI: Stop RX
// Java: private native int nativeStopRX(long nativePtr);
// ============================================================
extern "C" JNIEXPORT jint JNICALL
Java_com_mantz_1it_libhackrf_HackrfDevice_nativeStopRX(
        JNIEnv* env,
        jobject /* thiz */,
        jlong nativePtr) {

    std::lock_guard<std::mutex> lock(g_nativeStateMutex);

    if (is_close_started()) {
        LOGI("nativeStopRX: device is closing/closed");
        return HACKRF_SUCCESS;
    }

    hackrf_device* device = get_device_ptr(nativePtr);
    if (device == nullptr) {
        LOGE("nativeStopRX: Invalid native pointer");
        return HACKRF_ERROR_INVALID_PARAM;
    }

    int result = hackrf_stop_rx(device);

    g_handoff.unbind(env);

    if (result == HACKRF_SUCCESS) LOGI("nativeStopRX: HackRF streaming stopped");
    else LOGW("nativeStopRX: hackrf_stop_rx failed: %s (%d)", hackrf_error_name(static_cast<hackrf_error>(result)), result);
    return (result == HACKRF_SUCCESS) ? HACKRF_SUCCESS : result;
}