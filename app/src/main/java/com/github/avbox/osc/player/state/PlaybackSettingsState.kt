package com.github.avbox.osc.player.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.avbox.osc.player.effect.anime4k.Anime4kTier
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV

// Values are persisted. Keep previous choices stable when changing the order in the picker.
internal enum class OpeningStyle(val id: Int) {
    Original(0), Curtain(1), Tiles(2), Iris(3), Blinds(4), Cinema(5), Focus(6), Leak(7),
    Cat(8), Aurora(9), Warp(10), Ink(11), Shutter(12), Disc(13), Card(14), Reel(15);

    val posterMotion: Boolean get() = this == Disc || this == Card || this == Reel

    companion object {
        val default = Ink
        fun stored(id: Int) = entries.firstOrNull { it.id == id } ?: default
    }
}

internal val DEFAULT_POSTER_TRANSITION = OpeningStyle.default.id
internal const val DEFAULT_OPENING_MS = 900
internal val openingDurations = listOf(400, 680, DEFAULT_OPENING_MS, 1200)

enum class PlayerLogoPosition(val id: Int) {
    TopLeft(0), TopRight(1), BottomLeft(2), BottomRight(3);

    companion object {
        fun stored(id: Int) = entries.firstOrNull { it.id == id } ?: TopLeft
    }
}

data class PlayerCorner(
    val clock: Boolean = false,
    val battery: Boolean = false,
    val progress: Boolean = false,
    val persistentLogo: Boolean = false,
    val logoPosition: PlayerLogoPosition = PlayerLogoPosition.TopLeft,
)

data class PlaybackSettingsConfig(
    val playType: Int,
    val playRender: Int,
    val playScale: Int,
    val exoDecode: String,
    val anime4kTier: String,
    val kernelPrewarm: Boolean,
    val playTunnel: Boolean,
    val preferAac: Boolean,
    val autoSwitchLine: Boolean,
    val m3u8Purify: Boolean,
    val bufferTimes: Int,
    val playCache: Boolean,
    val exoCacheSizeMb: Int,
    val seamlessNext: Boolean = false,
    val preloadNextEpisode: Boolean,
    val preloadDuration: Int,
    val anime4kEnabled: Boolean,
    val anime4kDeblur: Boolean,
    val subtitleTextStyle: Int,
    val nativeAss: Boolean = true,
    val corner: PlayerCorner = PlayerCorner(),
    val cinemaLayout: String = "",
    val posterTransition: Int = DEFAULT_POSTER_TRANSITION,
    val posterTransitionMs: Int = DEFAULT_OPENING_MS,
    val assCompat: Boolean = false,
    val pcmOnly: Boolean = false,
    val seamlessFrameRate: Boolean = false,
    val uhdRecovery: Boolean = true,
    val smartBuffer: Boolean = true,
    val hdrMode: Int = 0,
    val autoExitPip: Boolean = false,
    val backgroundPlayback: Boolean = false,
    val shortDramaMode: Boolean = false,
    val rotateAutoFullscreen: Boolean = false,
    val followDeviceFullscreen: Boolean = false,
    val detailPlayFullscreen: Boolean = true,
    val swipeDownFullscreen: Boolean = false,
    val autoDeinterlace: Boolean = false,
)

object PlaybackSettingsState {

    private var current by mutableStateOf(load())

    val config: PlaybackSettingsConfig get() = current

    private fun load(): PlaybackSettingsConfig = PlaybackSettingsConfig(
        playType = KV.get(KVKeys.PLAY_TYPE, 2),
        playRender = KV.get(KVKeys.PLAY_RENDER, 1),
        playScale = KV.get(KVKeys.PLAY_SCALE, 0),
        exoDecode = KV.get(KVKeys.EXO_DECODE, "硬解码"), // i18n: keep
        anime4kTier = Anime4kTier.byName(KV.get(KVKeys.ANIME4K_TIER, Anime4kTier.default.name)).name,
        kernelPrewarm = KV.get(KVKeys.KERNEL_PREWARM, KVKeys.KERNEL_PREWARM_DEFAULT),
        nativeAss = KV.get(KVKeys.NATIVE_ASS, true),
        corner = PlayerCorner(
            clock = KV.get("player.clock.persistent", false),
            battery = KV.get("player.battery.persistent", false),
            progress = KV.get("player.progress.persistent", false),
            persistentLogo = KV.get("player.logo.persistent", false),
            logoPosition = PlayerLogoPosition.stored(KV.get("player.logo.position", 0)),
        ),
        cinemaLayout = KV.get("player.cinema.layout", ""),
        posterTransition = OpeningStyle.stored(KV.get("player.poster.transition", DEFAULT_POSTER_TRANSITION)).id,
        posterTransitionMs = KV.get("player.poster.transition.ms", DEFAULT_OPENING_MS)
            .takeIf { it in openingDurations } ?: DEFAULT_OPENING_MS,
        assCompat = KV.get("player.ass.compat", false),
        pcmOnly = KV.get(KVKeys.EXO_PCM_ONLY, false),
        seamlessFrameRate = KV.get(KVKeys.EXO_SEAMLESS_FRAMERATE, false),
        uhdRecovery = KV.get(KVKeys.EXO_UHD_RECOVERY, true),
        smartBuffer = KV.get(KVKeys.SMART_BUFFER, true),
        hdrMode = KV.get(KVKeys.HDR_MODE, 0),
        playTunnel = KV.get(KVKeys.PLAY_TUNNEL, false),
        preferAac = KV.get(KVKeys.PLAY_PREFER_AAC, false),
        autoSwitchLine = KV.get(KVKeys.AUTO_SWITCH_LINE, KVKeys.AUTO_SWITCH_LINE_DEFAULT),
        m3u8Purify = KV.get(KVKeys.M3U8_PURIFY, false),
        bufferTimes = KV.get(KVKeys.BUFFER_TIMES, KVKeys.BUFFER_TIMES_DEFAULT),
        playCache = KV.get(KVKeys.PLAY_CACHE, false),
        exoCacheSizeMb = KV.get(KVKeys.EXO_CACHE_SIZE_MB, KVKeys.EXO_CACHE_SIZE_MB_DEFAULT),
        seamlessNext = KV.get(KVKeys.SEAMLESS_NEXT, false),
        preloadNextEpisode = KV.get(KVKeys.PRELOAD_NEXT_EPISODE, false),
        preloadDuration = KV.get(KVKeys.PRELOAD_DURATION, KVKeys.PRELOAD_DURATION_DEFAULT),
        anime4kEnabled = KV.get(KVKeys.ANIME4K_ENABLED, false),
        autoDeinterlace = KV.get(KVKeys.AUTO_DEINTERLACE, false),
        anime4kDeblur = KV.get(KVKeys.ANIME4K_DEBLUR, false),
        autoExitPip = KV.get(KVKeys.AUTO_EXIT_PIP, false),
        backgroundPlayback = KV.get("background_playback", false),
        shortDramaMode = KV.get("short_drama_mode", false),
        rotateAutoFullscreen = KV.get("rotate_auto_fullscreen", false),
        followDeviceFullscreen = KV.get("follow_device_fullscreen", false),
        detailPlayFullscreen = KV.get("detail_play_fullscreen", true),
        swipeDownFullscreen = KV.get("swipe_down_fullscreen", false),
        subtitleTextStyle = KV.get(KVKeys.SUBTITLE_TEXT_STYLE, 0),
    )

    var autoDeinterlace: Boolean
        get() = current.autoDeinterlace
        set(value) {
            check(KV.put(KVKeys.AUTO_DEINTERLACE, value))
            current = current.copy(autoDeinterlace = value)
        }

    var backgroundPlayback: Boolean
        get() = current.backgroundPlayback
        set(value) {
            check(KV.put("background_playback", value))
            current = current.copy(backgroundPlayback = value)
        }

    var detailPlayFullscreen: Boolean
        get() = current.detailPlayFullscreen
        set(value) {
            check(KV.put("detail_play_fullscreen", value))
            current = current.copy(detailPlayFullscreen = value)
        }
    var swipeDownFullscreen: Boolean
        get() = current.swipeDownFullscreen
        set(value) {
            check(KV.put("swipe_down_fullscreen", value))
            current = current.copy(swipeDownFullscreen = value)
        }

    var followDeviceFullscreen: Boolean
        get() = current.followDeviceFullscreen
        set(value) {
            if (KV.put("follow_device_fullscreen", value)) current = current.copy(followDeviceFullscreen = value)
        }

    var rotateAutoFullscreen: Boolean
        get() = current.rotateAutoFullscreen
        set(value) {
            check(KV.put("rotate_auto_fullscreen", value))
            current = current.copy(rotateAutoFullscreen = value)
        }

    var shortDramaMode: Boolean
        get() = current.shortDramaMode
        set(value) {
            check(KV.put("short_drama_mode", value))
            current = current.copy(shortDramaMode = value)
        }

    var autoExitPip: Boolean
        get() = current.autoExitPip
        set(value) {
            KV.put(KVKeys.AUTO_EXIT_PIP, value)
            current = current.copy(autoExitPip = value)
        }

    var playType: Int
        get() = current.playType
        set(value) {
            KV.put(KVKeys.PLAY_TYPE, value)
            current = current.copy(playType = value)
        }

    var playRender: Int
        get() = current.playRender
        set(value) {
            KV.put(KVKeys.PLAY_RENDER, value)
            current = current.copy(playRender = value)
        }

    var playScale: Int
        get() = current.playScale
        set(value) {
            KV.put(KVKeys.PLAY_SCALE, value)
            current = current.copy(playScale = value)
        }

    var exoDecode: String
        get() = current.exoDecode
        set(value) {
            KV.put(KVKeys.EXO_DECODE, value)
            current = current.copy(exoDecode = value)
        }

    var anime4kTier: String
        get() = current.anime4kTier
        set(value) {
            KV.put(KVKeys.ANIME4K_TIER, value)
            current = current.copy(anime4kTier = value)
        }

    var kernelPrewarm: Boolean
        get() = current.kernelPrewarm
        set(value) {
            KV.put(KVKeys.KERNEL_PREWARM, value)
            current = current.copy(kernelPrewarm = value)
        }

    var cinemaLayout: String
        get() = current.cinemaLayout
        set(value) {
            if (KV.put("player.cinema.layout", value)) current = current.copy(cinemaLayout = value)
        }

    var posterTransition: Int
        get() = current.posterTransition
        set(value) {
            if (OpeningStyle.entries.any { it.id == value } && KV.put("player.poster.transition", value)) {
                current = current.copy(posterTransition = value)
            }
        }

    var posterTransitionMs: Int
        get() = current.posterTransitionMs
        set(value) {
            if (value in openingDurations && KV.put("player.poster.transition.ms", value)) {
                current = current.copy(posterTransitionMs = value)
            }
        }

    fun updateCorner(value: PlayerCorner) {
        val old = current.corner
        fun save(key: String, previous: Boolean, next: Boolean): Boolean =
            if (previous == next || KV.put(key, next)) next else previous
        current = current.copy(corner = PlayerCorner(
            clock = save("player.clock.persistent", old.clock, value.clock),
            battery = save("player.battery.persistent", old.battery, value.battery),
            progress = save("player.progress.persistent", old.progress, value.progress),
            persistentLogo = save("player.logo.persistent", old.persistentLogo, value.persistentLogo),
            logoPosition = if (old.logoPosition == value.logoPosition || KV.put("player.logo.position", value.logoPosition.id)) {
                value.logoPosition
            } else old.logoPosition,
        ))
    }

    var assCompat: Boolean
        get() = current.assCompat
        set(value) {
            KV.put("player.ass.compat",value)
            current = current.copy(assCompat = value)
        }

    var nativeAss: Boolean
        get() = current.nativeAss
        set(value) {
            KV.put(KVKeys.NATIVE_ASS, value)
            current = current.copy(nativeAss = value)
        }

    var pcmOnly: Boolean
        get() = current.pcmOnly
        set(value) {
            KV.put(KVKeys.EXO_PCM_ONLY, value)
            current = current.copy(pcmOnly = value)
        }

    var seamlessFrameRate: Boolean
        get() = current.seamlessFrameRate
        set(value) {
            KV.put(KVKeys.EXO_SEAMLESS_FRAMERATE, value)
            current = current.copy(seamlessFrameRate = value)
        }

    var uhdRecovery: Boolean
        get() = current.uhdRecovery
        set(value) {
            KV.put(KVKeys.EXO_UHD_RECOVERY, value)
            current = current.copy(uhdRecovery = value)
        }

    var smartBuffer: Boolean
        get() = current.smartBuffer
        set(value) {
            KV.put(KVKeys.SMART_BUFFER, value)
            current = current.copy(smartBuffer = value)
        }

    var hdrMode: Int
        get() = current.hdrMode
        set(value) {
            KV.put(KVKeys.HDR_MODE, value)
            current = current.copy(hdrMode = value)
        }

    var playTunnel: Boolean
        get() = current.playTunnel
        set(value) {
            KV.put(KVKeys.PLAY_TUNNEL, value)
            current = current.copy(playTunnel = value)
        }

    var preferAac: Boolean
        get() = current.preferAac
        set(value) {
            KV.put(KVKeys.PLAY_PREFER_AAC, value)
            current = current.copy(preferAac = value)
        }

    var autoSwitchLine: Boolean
        get() = current.autoSwitchLine
        set(value) {
            KV.put(KVKeys.AUTO_SWITCH_LINE, value)
            current = current.copy(autoSwitchLine = value)
        }

    var m3u8Purify: Boolean
        get() = current.m3u8Purify
        set(value) {
            KV.put(KVKeys.M3U8_PURIFY, value)
            current = current.copy(m3u8Purify = value)
        }

    var bufferTimes: Int
        get() = current.bufferTimes
        set(value) {
            KV.put(KVKeys.BUFFER_TIMES, value)
            current = current.copy(bufferTimes = value)
        }

    var playCache: Boolean
        get() = current.playCache
        set(value) {
            KV.put(KVKeys.PLAY_CACHE, value)
            current = current.copy(playCache = value)
        }

    var exoCacheSizeMb: Int
        get() = current.exoCacheSizeMb
        set(value) {
            KV.put(KVKeys.EXO_CACHE_SIZE_MB, value)
            current = current.copy(exoCacheSizeMb = value)
        }

    var seamlessNext: Boolean
        get() = current.seamlessNext
        set(value) {
            KV.put(KVKeys.SEAMLESS_NEXT, value)
            current = current.copy(seamlessNext = value)
            if (!value) com.github.avbox.osc.util.PlaybackPressure.cancelPreload()
        }

    var preloadNextEpisode: Boolean
        get() = current.preloadNextEpisode
        set(value) {
            KV.put(KVKeys.PRELOAD_NEXT_EPISODE, value)
            current = current.copy(preloadNextEpisode = value)
            if (!value) com.github.avbox.osc.util.PlaybackPressure.cancelPreload()
        }

    var preloadDuration: Int
        get() = current.preloadDuration
        set(value) {
            KV.put(KVKeys.PRELOAD_DURATION, value)
            current = current.copy(preloadDuration = value)
        }

    var anime4kEnabled: Boolean
        get() = current.anime4kEnabled
        set(value) {
            KV.put(KVKeys.ANIME4K_ENABLED, value)
            current = current.copy(anime4kEnabled = value)
        }

    var anime4kDeblur: Boolean
        get() = current.anime4kDeblur
        set(value) {
            KV.put(KVKeys.ANIME4K_DEBLUR, value)
            current = current.copy(anime4kDeblur = value)
        }

    var subtitleTextStyle: Int
        get() = current.subtitleTextStyle
        set(value) {
            KV.put(KVKeys.SUBTITLE_TEXT_STYLE, value)
            current = current.copy(subtitleTextStyle = value)
        }

    fun reloadSubtitleTextStyle() {
        current = current.copy(subtitleTextStyle = KV.get(KVKeys.SUBTITLE_TEXT_STYLE, 0))
    }
}
