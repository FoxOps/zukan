package fr.zukan.app.log

import coil3.EventListener
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dev builds: card picture cache efficiency (Zukan.Cache). Each picture at VERBOSE with where
 * it came from; every [EVERY] pictures a DEBUG summary (memory / disk / network shares and
 * cache fill); failures at WARN. Paths only (no host, no query).
 */
class ImageCacheLog(private val memory: () -> MemoryCache?, private val disk: () -> DiskCache?) : EventListener() {
    private val memoryHits = AtomicInteger()
    private val diskHits = AtomicInteger()
    private val network = AtomicInteger()
    private val failed = AtomicInteger()

    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
        when (result.dataSource) {
            DataSource.MEMORY_CACHE, DataSource.MEMORY -> memoryHits.incrementAndGet()
            DataSource.DISK -> diskHits.incrementAndGet()
            DataSource.NETWORK -> network.incrementAndGet()
        }
        ZLog.v(ZTag.CACHE) { "picture ${path(request)} from=${result.dataSource}" }
        summary()
    }

    override fun onError(request: ImageRequest, result: ErrorResult) {
        failed.incrementAndGet()
        ZLog.w(ZTag.CACHE, "picture failed ${path(request)}: ${result.throwable}")
        summary()
    }

    private fun summary() {
        val total = memoryHits.get() + diskHits.get() + network.get() + failed.get()
        if (total % EVERY != 0) return
        ZLog.d(ZTag.CACHE) {
            val m = memory()
            val d = disk()
            "pictures=$total memory=${memoryHits.get()} disk=${diskHits.get()} network=${network.get()} failed=${failed.get()} " +
                "memoryCache=${(m?.size ?: 0) / 1024}/${(m?.maxSize ?: 0) / 1024}KB diskCache=${(d?.size ?: 0) / 1024 / 1024}/${(d?.maxSize ?: 0) / 1024 / 1024}MB"
        }
    }

    private fun path(request: ImageRequest) =
        "/" + request.data.toString().substringAfter("://").substringAfter('/').substringBefore('?')

    private companion object {
        const val EVERY = 25
    }
}
