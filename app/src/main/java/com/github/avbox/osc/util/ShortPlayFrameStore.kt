// 原始路径: app/src/main/java/com/github/avbox/osc/util/ShortPlayFrameStore.kt

package com.github.avbox.osc.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 短剧「真实首帧」图库。
 *
 * 上滑换部时，跟手上来的预览层原来贴的是竖版海报：海报是构图完全不同的另一张图，
 * 落位后才换成横向视频画面，观感就是「滑动过程中还是封面」。
 *
 * 这里在预热阶段（下一部直链刚解析好、还没滑到它的时候）就把这一部的第一帧抓下来
 * 存成 JPEG。预览层改贴它，于是滑动中看到的画面和落位后播的第一帧是同一张，
 * 视觉上直接接上，不再有海报→视频的那一跳。
 */
object ShortPlayFrameStore {

    private const val DIR = "short_frames"

    /** 存多少张：一部一张，200 张足够覆盖很长一段滑动历史。 */
    private const val MAX_FILES = 200

    /** 超过一周的首帧图基本不会再被滑到，清掉省空间。 */
    private const val MAX_AGE_MS = 7L * 24 * 3600 * 1000

    /** 首帧只当过渡画面用，720 宽够清楚，再大只是白占内存和磁盘。 */
    private const val DECODE_WIDTH = 720

    private fun dir(context: Context): File = File(context.cacheDir, DIR)

    /** 解码好的首帧：一张 720×1280 的 RGB_565 约 1.8MB，放 6 张够覆盖上下两三部。 */
    private val mem = object : android.util.LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun name(sourceKey: String, videoId: String): String {
        val raw = sourceKey + "|" + videoId
        val md = MessageDigest.getInstance("MD5").digest(raw.toByteArray())
        val sb = StringBuilder(md.size * 2)
        for (b in md) sb.append(String.format("%02x", b))
        return sb.toString() + ".jpg"
    }

    /** 组合期同步调用：只做一次 exists 检查，很轻。没有就返回 null，由调用方退回封面。 */
    fun cachedPath(context: Context, sourceKey: String?, videoId: String?): String? {
        if (sourceKey.isNullOrEmpty() || videoId.isNullOrEmpty()) return null
        val file = File(dir(context), name(sourceKey, videoId))
        return if (file.length() > 0L) file.absolutePath else null
    }

    /**
     * 组合期直接取解码好的首帧。
     *
     * 预热抓帧时就把图解码进了内存池，这里多数情况是一次 LRU 命中、零开销；
     * 只有没预热到（用户滑得比抓帧快）才会当场解一次，720 宽的 JPEG 十几毫秒。
     */
    fun cachedBitmap(context: Context, sourceKey: String?, videoId: String?): Bitmap? {
        val path = cachedPath(context, sourceKey, videoId) ?: return null
        mem.get(path)?.let { return it }
        val decoded = decode(path) ?: return null
        mem.put(path, decoded)
        return decoded
    }

    /** 按目标宽度解码首帧；宽高都做 2 的幂采样，避免整张大图进内存。 */
    fun decode(path: String?): Bitmap? {
        if (path.isNullOrEmpty()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= DECODE_WIDTH) sample *= 2
            BitmapFactory.decodeFile(
                path,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                },
            )
        } catch (th: Throwable) {
            null
        }
    }

    /**
     * 抓这一部的第一帧并存盘。
     *
     * 已经存过就直接返回；抓不到（源不支持 / 超时 / 防盗链）静默失败，预览层退回封面。
     */
    suspend fun ensure(
        context: Context,
        url: String,
        headers: Map<String, String>?,
        sourceKey: String?,
        videoId: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        if (url.isEmpty() || sourceKey.isNullOrEmpty() || videoId.isNullOrEmpty()) return@withContext false
        val target = File(dir(context), name(sourceKey, videoId))
        if (target.length() > 0L) return@withContext true
        val frame = runCatching { grab(url, headers) }.getOrNull() ?: return@withContext false
        val ok = runCatching {
            val folder = dir(context)
            if (!folder.exists()) folder.mkdirs()
            val tmp = File(folder, target.name + ".tmp")
            FileOutputStream(tmp).use { out ->
                frame.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            tmp.renameTo(target) || target.length() > 0L
        }.getOrDefault(false)
        frame.recycle()
        if (ok) {
            trim(context)
        }
        ok
    }

    /** 用系统取帧器直接对直链取首帧——它会自己发 range 请求拿 moov 和首个关键帧。 */
    private fun grab(url: String, headers: Map<String, String>?): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            if (headers.isNullOrEmpty()) {
                mmr.setDataSource(url)
            } else {
                mmr.setDataSource(url, HashMap(headers))
            }
            val raw = mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            scaleDown(raw)
        } catch (th: Throwable) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun scaleDown(src: Bitmap): Bitmap {
        if (src.width <= DECODE_WIDTH) return src
        val ratio = DECODE_WIDTH.toFloat() / src.width
        val height = max(1, (src.height * ratio).toInt())
        val scaled = Bitmap.createScaledBitmap(src, DECODE_WIDTH, height, true)
        if (scaled !== src) src.recycle()
        return scaled
    }

    /** 文件数 / 年龄双限：先删过期的，再删最旧的。 */
    private fun trim(context: Context) {
        val folder = dir(context)
        val files = folder.listFiles() ?: return
        val now = System.currentTimeMillis()
        var alive = 0
        for (file in files.sortedByDescending { it.lastModified() }) {
            val expired = now - file.lastModified() > MAX_AGE_MS
            if (expired || alive >= MAX_FILES) {
                runCatching { file.delete() }
            } else {
                alive++
            }
        }
    }
}
