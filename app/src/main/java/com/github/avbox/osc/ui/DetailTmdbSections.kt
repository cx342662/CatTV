package com.github.avbox.osc.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.TmdbCastMember
import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.util.TmdbImages

private val CastAvatarSize = 80.dp

private val CastItemWidth = 104.dp

internal fun firstCastPaths(cast: List<TmdbCastMember>): List<String> =
    cast.take(4).map { it.profilePath }.filter { it.isNotBlank() }.distinct()

@Composable
internal fun rememberCastPortraits(detail: TmdbDetail?): Map<String, Painter> {
    val context = LocalContext.current
    val pixels = with(LocalDensity.current) { CastAvatarSize.roundToPx() }
    val epoch by TmdbImages.configEpoch.collectAsState()
    val paths = remember(detail?.cast) { firstCastPaths(detail?.cast.orEmpty()) }
    val portraits = mutableMapOf<String, Painter>()
    for (path in paths) {
        androidx.compose.runtime.key(path, epoch) {
            val request = remember(context, pixels) {
                ImageRequest.Builder(context).data(TmdbImages.profileUrl(path)).size(pixels, pixels).build()
            }
            portraits[path] = rememberAsyncImagePainter(request, contentScale = ContentScale.Crop)
        }
    }
    return portraits
}

@Composable
internal fun TmdbCastSection(detail: TmdbDetail?, portraits: Map<String, Painter>, fallbackActors: String?) {
    val fallback = remember(fallbackActors) {
        sourceCastNames(fallbackActors).map { TmdbCastMember(0, it, "", "") }
    }
    val cast = remember(detail, fallback) {
        val members = detail?.cast.orEmpty()
        members + fallback.filterNot { actor -> members.any { it.name == actor.name } }
    }
    if (cast.isNotEmpty()) TmdbCastBlock(cast, portraits)
}

internal fun sourceCastNames(raw: String?): List<String> = raw.orEmpty()
    .split(Regex("[,，、/|;；]"))
    .map { it.trim() }
    .filter { it.isNotEmpty() && it !in setOf("暂无", "未知", "不详", "内详", "N/A") }
    .distinct()


@Composable
internal fun TmdbGenreSection(vm: DetailViewModel, name: String?, altName: String?, year: Int) {
    val detail = rememberTmdbDetail(vm, name, altName, year) ?: return
    if (detail.genres.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        ) {
            SectionTitleIcon(painterResource(R.drawable.ic_detail_genres))
            Text(
                text = stringResource(R.string.detail_genres),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(detail.genres) { genre -> TmdbGenreChip(genre) }
        }
    }
}

@Composable
private fun TmdbGenreChip(label: String) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = detailCardColor(),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

@Composable
internal fun rememberTmdbDetail(vm: DetailViewModel, name: String?, altName: String?, year: Int): TmdbDetail? {
    if (name.isNullOrBlank()) return null
    val epoch by TmdbImages.configEpoch.collectAsState()
    LaunchedEffect(vm, name, altName, year, epoch, vm.artworkIdentity(vm.vodUi.collectAsState().value?.info)) {
        vm.ensureTmdbDetail(name, altName, year)
    }
    val detail by vm.tmdbDetail.collectAsState()
    return detail
}

@Composable
private fun TmdbCastBlock(cast: List<TmdbCastMember>, portraits: Map<String, Painter>) {
    var selected by remember { mutableStateOf<TmdbCastMember?>(null) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.detail_cast),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(cast) { member ->
                TmdbCastItem(member, portraits[member.profilePath], onClick = { selected = member })
            }
        }
    }
    selected?.let { member ->
        ActorTimeline(member, onDismiss = { selected = null })
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TmdbCastItem(member: TmdbCastMember, portrait: Painter?, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(CastItemWidth).clickable(onClick = onClick),
    ) {
        if (member.profilePath.isBlank()) {
            Box(Modifier.size(CastAvatarSize).clip(CircleShape).background(detailCardColor()), contentAlignment = Alignment.Center) {
                Text(member.name.take(1), style = MaterialTheme.typography.headlineSmall)
            }
        } else {
            val avatar = Modifier.size(CastAvatarSize).clip(CircleShape).background(detailCardColor())
            if (portrait != null) {
                Image(portrait, member.name, avatar, contentScale = ContentScale.Crop)
            } else {
                AsyncImage(TmdbImages.profileUrl(member.profilePath), member.name, avatar, contentScale = ContentScale.Crop)
            }
        }
        Text(
            text = member.name,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
        )
        if(member.character.isNotBlank()) Text(
            text = "饰演 ${member.character.trim()}",
            style = MaterialTheme.typography.bodySmall,
            color = LocalContentColor.current.copy(alpha = .72f),
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top=4.dp),
        )
    }
}
