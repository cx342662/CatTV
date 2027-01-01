package com.github.avbox.osc.player

import com.github.avbox.osc.R
import com.github.avbox.osc.player.core.RetryPolicy.Transport

internal fun playbackFailureHint(code: String?, track: Int, transport: Transport): Int {
    if (code == "ISO_RANGE_UNSUPPORTED") return R.string.player_iso_range_unsupported
    return when (transport) {
        Transport.DNS -> R.string.playback_dns
        Transport.TLS -> R.string.playback_tls
        Transport.TIMEOUT -> R.string.playback_timeout
        Transport.CONNECTION -> R.string.playback_connection
        Transport.INVALID_CONTENT -> R.string.playback_content
        else -> when {
            code == null -> 0
            code.startsWith("ERROR_CODE_AUDIO_TRACK_") -> R.string.playback_audio_output
            code.startsWith("ERROR_CODE_DECOD") -> when (track) {
                ExoPlayer.ERROR_TRACK_AUDIO -> R.string.playback_audio_decode
                ExoPlayer.ERROR_TRACK_VIDEO -> R.string.playback_video_decode
                else -> R.string.playback_decode
            }
            code.startsWith("ERROR_CODE_PARSING_MANIFEST") -> R.string.playback_manifest
            code.startsWith("ERROR_CODE_PARSING_CONTAINER") -> R.string.playback_content
            code == "ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT" || code == "ERROR_CODE_TIMEOUT" -> R.string.playback_timeout
            code == "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED" -> R.string.playback_connection
            code == "ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE" -> R.string.playback_content
            else -> 0
        }
    }
}

internal fun httpFailureHint(status: Int): Int = when (status) {
    in 300..399 -> R.string.playback_redirect
    401, 403 -> R.string.playback_denied
    404, 410 -> R.string.playback_missing
    416 -> R.string.playback_range
    429 -> R.string.playback_busy
    in 500..599 -> R.string.playback_server
    else -> R.string.player_error_play_http
}
