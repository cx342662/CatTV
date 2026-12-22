package com.github.avbox.osc.bean

import java.util.Locale

internal enum class ShareDrive { QUARK, UC, ALI, BAIDU, PAN115, PAN123, XUNLEI, TIAN_YI }

internal class DriveShare private constructor(val drive: ShareDrive, val url: String, val code: String) {
    companion object {
        private val hosts = mapOf(
            "pan.quark.cn" to ShareDrive.QUARK,
            "drive.uc.cn" to ShareDrive.UC,
            "fast.uc.cn" to ShareDrive.UC,
            "www.alipan.com" to ShareDrive.ALI,
            "alipan.com" to ShareDrive.ALI,
            "www.aliyundrive.com" to ShareDrive.ALI,
            "aliyundrive.com" to ShareDrive.ALI,
            "pan.baidu.com" to ShareDrive.BAIDU,
            "115.com" to ShareDrive.PAN115,
            "115cdn.com" to ShareDrive.PAN115,
            "anxia.com" to ShareDrive.PAN115,
            "www.123pan.com" to ShareDrive.PAN123,
            "www.123865.com" to ShareDrive.PAN123,
            "www.123912.com" to ShareDrive.PAN123,
            "pan.xunlei.com" to ShareDrive.XUNLEI,
            "cloud.189.cn" to ShareDrive.TIAN_YI,
        )
        private val address = Regex(
            """(?i)https?://([a-z0-9.-]{3,50})/([ts])/([a-z0-9_-]{4,128})(?=$|[/?#&$\s"'<>，。；,;)）】\]])"""
        )

        fun find(text: String?): Sequence<DriveShare> {
            var plain = text?.take(32_768) ?: return emptySequence()
            if (!plain.contains("http", ignoreCase = true)) return emptySequence()
            if ('\\' in plain) plain = plain.replace("\\/", "/")
            if ('%' in plain) plain = plain.replace("%3A", ":", true).replace("%2F", "/", true)
            if ("/s/" !in plain && "/t/" !in plain) return emptySequence()
            return address.findAll(plain).mapNotNull { match ->
                val host = match.groupValues[1].lowercase(Locale.ROOT)
                val drive = hosts[host] ?: return@mapNotNull null
                val path = match.groupValues[2]
                if (path != (if (drive == ShareDrive.TIAN_YI) "t" else "s")) return@mapNotNull null
                val code = match.groupValues[3]
                DriveShare(drive, "https://$host/$path/$code", code)
            }
        }
    }
}

internal data class ShareEntry(val link: DriveShare, val label: String)

internal enum class ShareStatus { WAITING, REACHABLE, EXPIRED, PASSWORD, RESTRICTED, UNKNOWN, TIMEOUT, NETWORK }

internal data class ShareRow(val entry: ShareEntry, val status: ShareStatus = ShareStatus.WAITING)
