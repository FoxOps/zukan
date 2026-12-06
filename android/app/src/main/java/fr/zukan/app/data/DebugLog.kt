package fr.zukan.app.data

import android.util.Log
import fr.zukan.app.BuildConfig

/**
 * Dev builds' log (`adb logcat -v threadtime | grep " Zukan"`). Release builds write nothing:
 * [BuildConfig.DEBUG] is a constant false there and the calls are removed. On the JVM (unit
 * tests, where android.util.Log is a stub that throws) lines are dropped.
 *
 * Never logged: tokens, passwords, headers, query strings (typed searches), card pictures.
 */
object LogTag {
    const val APP = "ZukanApp"
    const val NAV = "ZukanNav"
    const val HTTP = "ZukanHttp"
    const val SESSION = "ZukanSession"
    const val ERROR = "ZukanError"
    const val SCAN = "ZukanScan"
    const val IMAGE = "ZukanImage"
    const val HOME = "ZukanHome"
}

/** A step: what happens, in a line. */
fun debugLog(tag: String, text: String) {
    if (!BuildConfig.DEBUG) return
    try {
        Log.d(tag, text)
    } catch (_: RuntimeException) {
        // Not on a device.
    }
}

/** Something that went wrong, with the stack trace of [error] when there is one. */
fun debugWarn(tag: String, text: String, error: Throwable? = null) {
    if (!BuildConfig.DEBUG) return
    try {
        Log.w(tag, text, error)
    } catch (_: RuntimeException) {
        // Not on a device.
    }
}
