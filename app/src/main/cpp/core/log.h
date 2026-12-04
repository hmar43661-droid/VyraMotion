#pragma once

// Thin wrapper around Android logcat. View the output with:  adb logcat -s VyraEngine
#include <android/log.h>

#define VYRA_LOG_TAG "VyraEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, VYRA_LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, VYRA_LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, VYRA_LOG_TAG, __VA_ARGS__)
