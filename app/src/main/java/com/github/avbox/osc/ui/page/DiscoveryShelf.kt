package com.github.avbox.osc.ui.page

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.ui.theme.ControlSizeState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.util.ShelfArea
import com.github.avbox.osc.util.shelfSize
import com.github.avbox.osc.util.HomeShelf
import com.github.avbox.osc.util.ShelfPlacement
import com.github.avbox.osc.util.TmdbImages

internal data class PlatformMark(val path: String, val accent: Color, val lightenFrom: Float? = null)

internal val platformMarks = mapOf(
    ChartFeed.NETFLIX to PlatformMark("/wwemzKWzjKYJFfCeiB57q3r4Bcm.png", Color(0xFFE82C46)),
    ChartFeed.DISNEY to PlatformMark("/1edZOYAfoyZyZ3rklNSiUpXX30Q.png", Color(0xFF4985F5), 0f),
    ChartFeed.APPLE to PlatformMark("/bngHRFi794mnMq34gfVcm9nDxN1.png", Color(0xFF808CBB), 0f),
    ChartFeed.HBO to PlatformMark("/tuomPhY2UtuPTqqFnKMVHvSb724.png", Color(0xFFAA73F8), 0f),
    ChartFeed.PRIME to PlatformMark("/w7HfLNm9CWwRmAMU58udl2L7We7.png", Color(0xFF38ACF0)),
    ChartFeed.PARAMOUNT to PlatformMark("/fi83B1oztoS47xxcemFdPMhIzK.png", Color(0xFF4672EC)),
    ChartFeed.TENCENT to PlatformMark("/6Lfll43wYG2eyereOBjpYFRSGs4.png", Color(0xFF38ACF0), .27f),
    ChartFeed.IQIYI to PlatformMark("/fNxBFqWr7eWEgNeBDvvCxsSItXx.png", Color(0xFF15BC5D)),
    ChartFeed.YOUKU to PlatformMark("/w2TeR3fvPZ9a617tNIF1oOfyPtk.png", Color(0xFF18A5FD), .24f),
    ChartFeed.MANGO to PlatformMark("/iE3rtBcUfWGiJosaZv2TroBxEZz.png", Color(0xFFFF8C43), .28f),
    ChartFeed.BILIBILI to PlatformMark("/cdRh1NZIUaqDUhwjgqWbp6zhWHK.png", Color(0xFF38B5E3)),
    ChartFeed.HULU to PlatformMark("/pqUTCleNUiTLAVlelGxUgWn1ELh.png", Color(0xFF1BE392)),
    ChartFeed.HUNAN to PlatformMark("/zJQHSCwHcIGNQlHptJRZpUX88Ro.png", Color(0xFFFF9511), .24f),
    ChartFeed.DRAGON to PlatformMark("/neufSFU0ZrXxA3c0JRNpuNXzLdx.png", Color(0xFFE94445), 0f),
    ChartFeed.TVB to PlatformMark("/v78f4q6DYdRB8dLj4rQBpqQG8pW.png", Color(0xFF2A94CF), .4f),
    ChartFeed.TVN to PlatformMark("/4iJILrndsUAvriueBVHe8u0nVqo.png", Color(0xFFFF4851)),
    ChartFeed.JTBC to PlatformMark("/44I4aVlasm8Blb8WPGXTkMYuZJF.png", Color(0xFFAD7ED2)),
    ChartFeed.SBS to PlatformMark("/uHQFPvRTlpgaIFQVN8eKWEnFOll.png", Color(0xFF009BE5), .47f),
    ChartFeed.TVTOKYO to PlatformMark("/jnuO8pZNEBLEq5YaOP1f5OkmG91.png", Color(0xFF1689E3), 0f),
    ChartFeed.FUJI to PlatformMark("/4x4GsmRmSLLL0RVNKsoqAVH43tz.png", Color(0xFFF33D39), 0f),
    ChartFeed.TBS to PlatformMark("/lUACMATs6jcscXIrzNCQzbvNVN5.png", Color(0xFF3585F0)),
    ChartFeed.NHK to PlatformMark("/3E5bxm9VfOU9LkAX545jtpKAe6Z.png", Color(0xFF4A95CE)),
    ChartFeed.BBC to PlatformMark("/uJjcCg3O4DMEjM0xtno9OWFciRP.png", Color(0xFFC22F49)),
    ChartFeed.AMC to PlatformMark("/pmvRmATOCaDykE6JrVoeYxlFHw3.png", Color(0xFFE79246), 0f),
    ChartFeed.FX to PlatformMark("/aexGjtcs42DgRtZh7zOxayiry4J.png", Color(0xFF819CBE), 0f),
    ChartFeed.MAX to PlatformMark("/rAb4M1LjGpWASxpk6Va791A7Nkw.png", Color(0xFF405CFF), 0f),
    ChartFeed.PEACOCK to PlatformMark("/gIAcGTjKKr0KOHL5s4O36roJ8p7.png", Color(0xFFB680F2), 0f),
)

internal fun PlatformMark.imageUrl() = TmdbImages.stillUrl(TmdbImages.discoveryBase(), path)

@Composable
internal fun HomeShelfRow(
    home: HomeViewModel, shelf: HomeShelf, settings: ShelfPlacement, open: (ChartFeed, Boolean) -> Unit,
    modifier: Modifier = Modifier, edge: Dp = 0.dp, customTitle: String? = null,
) {
    val area = when (shelf) {
        HomeShelf.PLATFORMS -> ShelfArea.PLATFORMS
        HomeShelf.POPULAR -> ShelfArea.POPULAR
        HomeShelf.STREAMING -> ShelfArea.STREAMING
        HomeShelf.CATEGORIES, HomeShelf.ANIME -> return
    }
    DiscoveryShelf(home, settings.feeds(shelf), shelf.labelRes(), area, modifier, edge, customTitle = customTitle) {
        open(it, area == ShelfArea.PLATFORMS)
    }
}

@Composable
internal fun DiscoveryShelf(
    home: HomeViewModel, feeds: List<ChartFeed>, heading: Int, area: ShelfArea,
    modifier: Modifier = Modifier, edge: Dp = 0.dp, platformStart: Int = 0, customTitle: String? = null, open: (ChartFeed) -> Unit,
) {
    val config by home.cardLayoutConfig.collectAsStateWithLifecycle()
    val size = remember(config, area) { shelfSize(config, area) }
    val ranked = area != ShelfArea.PLATFORMS
    DiscoveryRow(customTitle ?: stringResource(heading), feeds, ranked, ControlSizeState.iconGap.dp, modifier, edge, platformStart, size) { feed ->
        val vm = chartModel(feed)
        val state = rememberChart(feed, vm, preview = true)
        val fallback = if (state.items.isEmpty()) chartAlternative(home, vm, feed) else ChartAlternative()
        val covers = remember(state.items, fallback.videos, fallback.picks, ranked) {
            val limit = if (ranked) 3 else 4
            if (fallback.videos.isNotEmpty()) fallback.videos.take(limit).map { Cover(it.name.orEmpty(), picture = it.pic) }
            else state.items.ifEmpty { fallback.picks }.take(limit).map { Cover(it.name, it.poster, still = it.still) }
        }
        val title = when {
            !ranked -> feed.title()
            feed.network > 0 -> stringResource(
                if (state.items.isEmpty()) R.string.discovery_picks_by else R.string.discovery_hot_by, feed.title())
            feed == ChartFeed.TODAY -> stringResource(R.string.discovery_trending)
            else -> feed.title()
        }
        val hint = when {
            !ranked -> null
            state.status == ChartStatus.STALE -> stringResource(R.string.discovery_last)
            state.items.isNotEmpty() || feed.network > 0 -> null
            fallback.videos.isNotEmpty() -> stringResource(R.string.discovery_site)
            fallback.picks.isNotEmpty() -> stringResource(R.string.discovery_preview)
            else -> null
        }
        val mark = platformMarks[feed]
        val logo = if (ranked) null else mark?.imageUrl()
        DiscoveryCard(title, covers, mark, logo, hint, state.items.isNotEmpty()) { open(feed) }
    }
}
