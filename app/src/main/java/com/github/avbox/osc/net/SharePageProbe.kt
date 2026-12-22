package com.github.avbox.osc.net

import com.github.avbox.osc.bean.DriveShare
import com.github.avbox.osc.bean.ShareStatus
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal class SharePageProbe(private val client: OkHttpClient = publicPages) {
    private companion object {
        const val PAGE_BYTES = 64L * 1024
        val publicPages by lazy {
            OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                .connectTimeout(4, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).build()
        }
        val expired = Regex("分享(的文件)?(已被|已经|已)?(取消|失效|过期|删除|不存在)|链接(已|已经)?(失效|过期|不存在)|文件已被删除|来晚了.*分享|share (has )?expired", RegexOption.IGNORE_CASE)
        val password = Regex("请输入.{0,8}(提取码|访问码|密码)|输入提取码|提取码验证|需要提取码|enter (the )?(access code|password)", RegexOption.IGNORE_CASE)
        val restricted = Regex("请先登录|登录后(可|才)|访问受限|安全验证|人机验证|请完成验证|请求过于频繁|access denied|captcha", RegexOption.IGNORE_CASE)
    }

    suspend fun check(link: DriveShare): ShareStatus = withTimeoutOrNull(6_500L) {
        val request = Request.Builder().url(link.url).header("Accept", "text/html,application/xhtml+xml").build()
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resume(if (e is InterruptedIOException) ShareStatus.TIMEOUT else ShareStatus.NETWORK)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { classify(it) }
                    } catch (_: InterruptedIOException) {
                        ShareStatus.TIMEOUT
                    } catch (_: IOException) {
                        ShareStatus.NETWORK
                    } catch (_: IllegalArgumentException) {
                        ShareStatus.UNKNOWN
                    }
                    cont.resume(result)
                }
            })
        }
    } ?: ShareStatus.TIMEOUT

    private fun classify(response: Response): ShareStatus {
        when (response.code) {
            404, 410 -> return ShareStatus.EXPIRED
            401, 403, 429 -> return ShareStatus.RESTRICTED
            in 500..599 -> return ShareStatus.NETWORK
            in 300..399 -> {
                val path = response.header("Location").orEmpty().substringBefore('?')
                return if (path.contains("login", true)) ShareStatus.RESTRICTED else ShareStatus.UNKNOWN
            }
            200 -> Unit
            else -> return ShareStatus.UNKNOWN
        }
        val type = response.body?.contentType()
        if (type != null && type.type != "text" && type.subtype != "xhtml+xml") return ShareStatus.UNKNOWN
        val doc = Jsoup.parse(response.peekBody(PAGE_BYTES).string())
        doc.select("script,style,template,noscript").remove()
        val visible = doc.title() + " " + doc.body().text()
        return when {
            expired.containsMatchIn(visible) -> ShareStatus.EXPIRED
            password.containsMatchIn(visible) -> ShareStatus.PASSWORD
            restricted.containsMatchIn(visible) -> ShareStatus.RESTRICTED
            doc.body().text().isBlank() -> ShareStatus.UNKNOWN
            else -> ShareStatus.REACHABLE
        }
    }
}
