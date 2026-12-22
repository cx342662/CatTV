package com.github.avbox.osc.player.danmu

import android.content.ContentResolver
import android.net.Uri
import com.github.avbox.osc.bean.Danmu
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object DanmuFile {
    private const val MAX_BYTES = 8 * 1024 * 1024

    suspend fun read(resolver: ContentResolver, uri: Uri): String? = withContext(Dispatchers.IO) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return@withContext null
        try {
            resolver.openInputStream(uri)?.use { parse(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    internal fun parse(stream: InputStream): String? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            if (n == 0 || output.size() + n > MAX_BYTES) return null
            output.write(buffer, 0, n)
        }
        val text = output.toString("UTF-8").trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        // A document is always inline data, never a URL or a file path to resolve.
        if (!text.startsWith("<") && !text.startsWith("{") && !text.startsWith("[")) return null
        return text.takeIf {
            Danmu.fromXml(text).getData().any { row ->
                val fields = row.getParam().split(',', limit = 5)
                fields.size >= 4 && fields[0].toDoubleOrNull()?.let { it.isFinite() && it >= 0 } == true &&
                    fields[1].toIntOrNull() in 1..7 && (fields[2].toFloatOrNull() ?: 0f) > 0f &&
                    fields[3].toLongOrNull() != null && row.getText().isNotBlank()
            }
        }
    }
}
