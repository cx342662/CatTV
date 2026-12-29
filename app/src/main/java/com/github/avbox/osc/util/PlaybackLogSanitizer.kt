package com.github.avbox.osc.util

object PlaybackLogSanitizer {
    private val pushHeaders = Regex("""@Headers=[^@\r\n]*@?""", RegexOption.IGNORE_CASE)
    private val url = Regex("""(?:https?|rtmps?|rtsps?|p[23]p|smb|ftp)://[^\s<>"\\]+""", RegexOption.IGNORE_CASE)
    private val userInfo = Regex("""(?i)([a-z0-9]+://)[^/@\s]+@""")
    private val pathSecret = Regex("""(?i)(/(?:key|auth|token|sign|session|password)/)[^/?#]+|(?<=/)[a-z0-9_+%=-]{24,}(?=[/?.#]|$)""")
    private val secret = Regex("""(?i)(["']?(?:cookie|set-cookie|authorization|proxy-authorization|[\w-]*(?:token|signature|secret|password|sign|auth|credential)[\w-]*)["']?\s*[:=]\s*)("[^"\r\n]*"|'[^'\r\n]*'|[^\r\n,}]+)""")

    fun redact(value: String): String {
        val urls = url.replace(pushHeaders.replace(value, "[headers]")) { match ->
            val text = match.value.substringBefore('?').substringBefore('#').replace(userInfo, "$1[redacted]@")
            pathSecret.replace(text, "$1[redacted]") + if ('?' in match.value) "?[redacted]" else ""
        }
        return secret.replace(urls) { it.groupValues[1] + "[redacted]" }
    }
}
