// 原始路径: app/src/main/java/com/github/avbox/osc/util/DramaCoverCache.kt

package com.github.avbox.osc.util

import android.content.Context
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 短剧封面内存池。
 *
 * 为什么不用 AsyncImage 直接画：
 * 1. 每换一次 model，Coil 都要重新走一遍请求，最先画的那一帧是空的——屏幕上就是黑一下；
 * 2. 全局 ImageLoader 开了 crossfade，新图从 0 透明度淡入，在黑底上就是「先暗再亮」。
 * 两点叠在一起，换部时封面就会闪。
 *
 * 这里自己按 URL 存解码好的 Bitmap，组合期同步取：命中就这一帧直接画出来，
 * 不命中则先留着上一张顶着，解码完再换，永远不会出现空帧。
 */
object DramaCoverCache {

    /** 缓存上限：一张 640×1140 约 2.8MB，够放当前部 + 上下各一部再留两个余量。 */
    private const val MAX_BYTES = 20 * 1024 * 1024

    /** 解码尺寸：封面是全屏铺底 + 压暗，640 宽在 1080p 上也够看，再大只是白占内存。 */
    private const val DECODE_WIDTH = 640
    private const val DECODE_HEIGHT = 1140

    private val cache = object : LruCache<String, ImageBitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    /** 同一个 URL 并发请求只解一次，别让上滑连点把同一张图解三遍。 */
    private val gates = ConcurrentHashMap<String, Mutex>()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** 同步取：组合期调用，命中就能当场画。 */
    fun peek(url: String?): ImageBitmap? {
        if (url.isNullOrEmpty()) return null
        return runCatching { cache.get(url) }.getOrNull()
    }

    /** 已经在内存里就别说了，省得重复排任务。 */
    fun has(url: String?): Boolean = peek(url) != null

    /**
     * 取图：命中直接返回，否则解码（磁盘缓存 -> 网络），失败返回 null。
     *
     * 解码期间会刻意关掉 Coil 自己的内存缓存——图归这里管，不然同一张图存两份。
     */
    suspend fun load(context: Context, url: String?): ImageBitmap? {
        if (url.isNullOrEmpty()) return null
        peek(url)?.let { return it }
        val app = context.applicationContext
        val fresh = Mutex()
        val exist = gates.putIfAbsent(url, fresh)
        val gate = exist ?: fresh
        val out = gate.withLock {
            peek(url) ?: decode(app, url)?.also { cache.put(url, it) }
        }
        gates.remove(url, gate)
        return out
    }

    /** 等这张图进内存；超时就当没等到，调用方自己决定要不要先继续。 */
    suspend fun await(context: Context, url: String?, timeoutMs: Long = 300L): Boolean {
        if (url.isNullOrEmpty()) return true
        if (has(url)) return true
        return withTimeoutOrNull(timeoutMs) { load(context, url) != null } ?: false
    }

    /** 后台预热：换部前把上下几部的封面先解出来，归位那一帧才有图可贴。 */
    fun prefetch(context: Context, urls: List<String?>) {
        val app = context.applicationContext
        urls.forEach { url ->
            if (url.isNullOrEmpty() || has(url)) return@forEach
            scope.launch { load(app, url) }
        }
    }

    private suspend fun decode(context: Context, url: String): ImageBitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(url)
                    .size(DECODE_WIDTH, DECODE_HEIGHT)
                    // Compose 的 Image 只吃软件位图
                    .allowHardware(false)
                    // 内存缓存由本对象接管，这里只借磁盘缓存省流量
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .build()
                val result = SingletonImageLoader.get(context).execute(request)
                (result as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
            }.getOrNull()
        }
}
