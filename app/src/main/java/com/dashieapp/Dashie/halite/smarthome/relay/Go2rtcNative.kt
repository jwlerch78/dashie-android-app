package com.dashieapp.Dashie.halite.smarthome.relay

/**
 * The c-shared go2rtc fork (dashie-android go2rtc/, built by scripts/build-go2rtc.sh into app/src/go2rtcEngine). Its
 * JNI symbol is `Java_com_dashieapp_Dashie_halite_smarthome_relay_Go2rtcNative_start` (go2rtc/dashie/jni.go): renaming
 * this object or its package breaks the call, not the load.
 * 🔴 Loaded ONLY inside [Go2rtcService]'s own process (`:go2rtc`), never in Dashie's: go2rtc has paths that end the
 * whole process, and a Go runtime cannot be unloaded (relay structure §4, own-process CONSTRAINT).
 */
object Go2rtcNative {
    /** Load the library; false (never a throw) when this APK was built without it. */
    fun load(): Boolean = runCatching { System.loadLibrary("go2rtc") }.isSuccess

    /** Start go2rtc with [configYaml] (raw YAML/JSON, never a file). 0 = started, 1 = already started in this process. */
    @JvmStatic external fun start(configYaml: String): Int
}
