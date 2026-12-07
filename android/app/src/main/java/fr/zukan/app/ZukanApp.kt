package fr.zukan.app

import android.app.Application
import android.content.Context
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import fr.zukan.app.data.ApiClient
import fr.zukan.app.log.ZLog
import fr.zukan.app.log.ZTag
import fr.zukan.app.data.AppLanguage
import fr.zukan.app.data.SessionStore
import kotlinx.coroutines.flow.MutableStateFlow

/** Application-wide objects: stored settings/tokens and the client of the current server. */
class ZukanApp : Application() {
    lateinit var store: SessionStore
        private set
    val client = MutableStateFlow<ApiClient?>(null)
    /** Set from OkHttp threads when the refresh token is no longer accepted. */
    val sessionExpired = MutableStateFlow(false)

    /** Card pictures in memory and on disk, kept when the server or account changes (the
     * image loader is rebuilt then). Lists ask for small pictures, so these go far. */
    val imageMemory: MemoryCache by lazy { MemoryCache.Builder().maxSizePercent(this, 0.15).build() }
    val imageDisk: DiskCache by lazy {
        DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(IMAGE_DISK_BYTES).build()
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate() {
        super.onCreate()
        ZLog.i(ZTag.APP, release = true) {
            "start version=${BuildConfig.VERSION_NAME} versionCode=${BuildConfig.VERSION_CODE} build=${BuildConfig.BUILD_TYPE} " +
                "android=${android.os.Build.VERSION.RELEASE} api=${android.os.Build.VERSION.SDK_INT} " +
                "device=\"${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\" locale=${java.util.Locale.getDefault().toLanguageTag()}"
        }
        // Every build: an uncaught exception under Zukan.Error (redacted), then Android's own
        // handling (crash dialog, AndroidRuntime trace).
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            ZLog.e(ZTag.ERROR, "crash thread=${thread.name}", error)
            previous?.uncaughtException(thread, error)
        }
        store = ZLog.time("session store opened") { SessionStore(this) }
        if (ZLog.DEV) registerActivityLifecycleCallbacks(LifecycleLog)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // RUNNING_MODERATE / LOW / CRITICAL (5–15): the phone is short of memory while the app
        // is in use. UI_HIDDEN (20) and the background levels are routine.
        @Suppress("DEPRECATION")
        if (level in TRIM_MEMORY_RUNNING_MODERATE..TRIM_MEMORY_RUNNING_CRITICAL) ZLog.w(ZTag.APP, "low memory while in use: trim level=$level")
        else ZLog.d(ZTag.APP) { "memory trim level=$level (routine)" }
    }

    /** Dev builds: activities created, in front or not, destroyed (configuration changes). */
    private object LifecycleLog : ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: android.app.Activity, saved: android.os.Bundle?) {
            ZLog.d(ZTag.APP) { "${activity.javaClass.simpleName} created restored=${saved != null}" }
            // Cold start: from the process start to the first activity.
            if (saved == null) ZLog.d(ZTag.PERF) {
                "cold start to ${activity.javaClass.simpleName}: took=${android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()}ms"
            }
        }
        override fun onActivityStarted(activity: android.app.Activity) = ZLog.i(ZTag.APP) { "in front" }
        override fun onActivityResumed(activity: android.app.Activity) = Unit
        override fun onActivityPaused(activity: android.app.Activity) = Unit
        override fun onActivityStopped(activity: android.app.Activity) = ZLog.i(ZTag.APP) { "in the background" }
        override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) = Unit
        override fun onActivityDestroyed(activity: android.app.Activity) =
            ZLog.d(ZTag.APP) { "${activity.javaClass.simpleName} destroyed configurationChange=${activity.isChangingConfigurations}" }
    }

    /** The current session ([SessionStore.generation]): what is shown for one account or
     * server (scanner result, lists, undo) goes when it changes. */
    val session = MutableStateFlow(0L)

    /** The client of [baseUrl]. Another server ends the current session first: its tokens
     * never go to the new server, and the old server's calls are cancelled. */
    suspend fun connect(baseUrl: String): ApiClient {
        val current = client.value
        if (current != null && current.baseUrl == baseUrl && current.generation == store.generation) return current
        if (current != null && current.baseUrl != baseUrl) store.invalidate()
        return replaceClient(baseUrl)
    }

    /** Logout, expiry or disconnection: the session's tokens go and its calls stop; the same
     * server gets a fresh client (none without [baseUrl]). */
    suspend fun endSession(baseUrl: String? = client.value?.baseUrl) {
        store.invalidate()
        if (baseUrl == null) {
            client.value?.close()
            client.value = null
            session.value = store.generation
        } else {
            replaceClient(baseUrl)
        }
    }

    private fun replaceClient(baseUrl: String): ApiClient {
        val old = client.value
        val generation = store.generation
        val fresh = ApiClient(baseUrl, store, generation = generation) {
            if (store.generation == generation) sessionExpired.value = true
        }
        client.value = fresh
        session.value = generation
        ZLog.d(ZTag.AUTH) { "new server client generation=$generation previousClosed=${old != null}" }
        old?.close()
        return fresh
    }

    private companion object {
        const val IMAGE_DISK_BYTES = 100L * 1024 * 1024
    }
}
