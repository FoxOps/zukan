package fr.zukan.app.log

import android.util.Log
import fr.zukan.app.BuildConfig

/**
 * The app's log, read with `adb logcat` (docs/android-logging.md). One call per event,
 * through [ZLog] only: no direct android.util.Log in the app.
 *
 * Levels and builds:
 * - VERBOSE, DEBUG: dev builds only (debug build type). The message is a lambda, never
 *   built in release builds, where [DEV] is a constant false and R8 removes the call.
 * - INFO: dev builds; in release only when the call says `release = true` (app start).
 * - WARN, ERROR: every build.
 *
 * Every message and stack trace goes through [Redact] first: tokens, passwords, keys,
 * authorization headers, cookies, server addresses, query strings and e-mail addresses
 * never reach the log, in any build.
 */
object ZLog {
    /** Dev build: detailed logging on. Read where used: the literal false of release builds
     * lets the compiler drop the dev-only code. */
    val DEV: Boolean
        inline get() = BuildConfig.DEBUG

    inline fun v(tag: String, message: () -> String) {
        if (DEV) emit(Log.VERBOSE, tag, message(), null)
    }

    inline fun d(tag: String, message: () -> String) {
        if (DEV) emit(Log.DEBUG, tag, message(), null)
    }

    /** [release]: also written by release builds (keep those few). */
    inline fun i(tag: String, release: Boolean = false, message: () -> String) {
        if (DEV || release) emit(Log.INFO, tag, message(), null)
    }

    fun w(tag: String, message: String, error: Throwable? = null) = emit(Log.WARN, tag, message, error)

    fun e(tag: String, message: String, error: Throwable? = null) = emit(Log.ERROR, tag, message, error)

    /**
     * Runs [block] and, in dev builds, writes its duration to [ZTag.PERF] (DEBUG, or WARN
     * past [slowMs]). Release builds only run the block.
     */
    inline fun <T> time(what: String, slowMs: Long = 500, block: () -> T): T {
        if (!DEV) return block()
        val start = nowMs()
        try {
            return block()
        } finally {
            val took = nowMs() - start
            if (took > slowMs) emit(Log.WARN, ZTag.PERF, "slow: $what took=${took}ms limit=${slowMs}ms", null)
            else emit(Log.DEBUG, ZTag.PERF, "$what took=${took}ms", null)
        }
    }

    /** Monotonic milliseconds for durations (also on the JVM, where SystemClock is a stub). */
    fun nowMs(): Long = System.nanoTime() / 1_000_000

    @PublishedApi
    internal fun emit(priority: Int, tag: String, message: String, error: Throwable?) {
        val text = Redact.text(message) + (error?.let { "\n" + Redact.text(it.stackTraceToString()) } ?: "")
        try {
            Log.println(priority, tag, text)
        } catch (_: RuntimeException) {
            // JVM unit tests: android.util.Log is a stub.
        }
    }
}

/** Log tags: one per part of the app (filter with `-s 'Zukan.API:*'`). */
object ZTag {
    /** Start, foreground / background, activity lifecycle, memory pressure. */
    const val APP = "Zukan.App"
    /** Each server call: method, path, status, duration. */
    const val API = "Zukan.API"
    /** Connection, login, token refresh, session expiry, logout. */
    const val AUTH = "Zukan.Auth"
    /** Camera, text recognition, scanner reads and identification. */
    const val OCR = "Zukan.OCR"
    /** The phone's own storage (DataStore): settings and session, never their secrets. */
    const val DATABASE = "Zukan.Database"
    /** Card picture caches (memory and disk). */
    const val CACHE = "Zukan.Cache"
    /** Screens loading and refreshing server data: pages, reloads, account. */
    const val SYNC = "Zukan.Sync"
    /** Collection changes: adds, removals, undo. */
    const val STOCK = "Zukan.Stock"
    /** Navigation, card pages, messages shown. */
    const val UI = "Zukan.UI"
    /** Durations of costly work. */
    const val PERF = "Zukan.Performance"
    /** Errors shown to the user and crashes, with their stack traces. */
    const val ERROR = "Zukan.Error"
}
