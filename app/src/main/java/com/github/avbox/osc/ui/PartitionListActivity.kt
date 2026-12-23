@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.github.avbox.osc.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.github.avbox.osc.ui.theme.enableTransparentEdgeToEdge
import androidx.activity.OnBackPressedCallback
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.github.avbox.osc.ui.components.HomeBackdrop
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.base.BaseActivity
import com.github.avbox.osc.ui.components.SheetHostScaffold
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.ui.components.FilterSheet
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.ProvideTmdbPosterLookup
import com.github.avbox.osc.util.PosterEffect
import com.github.avbox.osc.util.PosterMotion
import com.github.avbox.osc.util.posterMotionPreference
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.VodCard
import com.github.avbox.osc.ui.components.VodCardMenu
import com.github.avbox.osc.ui.components.VodCardStyle
import com.github.avbox.osc.ui.components.glassTopBarSurface
import com.github.avbox.osc.ui.components.rememberVodCardMenuState
import com.github.avbox.osc.ui.WindowSize
import com.github.avbox.osc.ui.page.PartitionListViewModel
import com.github.avbox.osc.ui.page.dispatchVodCardClick
import com.github.avbox.osc.ui.page.openVodCardOrDetail
import com.github.avbox.osc.ui.page.shouldPrefetchNextPage
import com.github.avbox.osc.ui.theme.AVBoxTheme
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.avbox.osc.ui.page.jumpToSearch

class PartitionListActivity : BaseActivity() {

    private val vm: PartitionListViewModel by lazy {
        ViewModelProvider(this)[PartitionListViewModel::class.java]
    }

    private var mode by mutableStateOf(MODE_PARTITION)
    private var entryMode by mutableStateOf(MODE_PARTITION)
    private var rowEffect by mutableStateOf<PosterEffect?>(null)
    private var searchVideosJson by mutableStateOf<String?>(null)
    private var categorySurface by mutableStateOf<Color?>(null)

    companion object {
        private const val EXTRA_MOTION = "poster_motion"
        private const val EXTRA_CATEGORY_COLOR = "category_color"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SORT = "sort_json"
        private const val EXTRA_VIDEOS = "videos_json"
        private const val EXTRA_SOURCE = "source_key"
        const val MODE_PARTITION = "partition"
        const val MODE_SEARCH = "search"
        const val MODE_FOLDER = "folder"

        fun startForPartition(context: Context, sort: MovieSort.SortData, motion: String? = null) {
            context.startActivity(Intent(context, PartitionListActivity::class.java).apply {
                val seed = HomeBackdrop.seedOf(HomeCanvas.poster) ?: HomeBackdrop.seedOf(HomeCanvas.fallback)
                val surface = seed?.let { HomeBackdrop.categoryColor(it, HomeCanvas.ink == Color.White) }
                    ?: HomeCanvas.surface.toArgb()
                putExtra(EXTRA_MOTION, motion)
                putExtra(EXTRA_CATEGORY_COLOR, surface)
                putExtra(EXTRA_MODE, MODE_PARTITION)
                putExtra(EXTRA_TITLE, sort.name ?: "")
                putExtra(EXTRA_SORT, Gson().toJson(sort))
            })
        }

        fun startForFolder(context: Context, folderId: String, folderName: String, sourceKey: String?) {
            val sort = MovieSort.SortData(folderId, folderName)
            context.startActivity(Intent(context, PartitionListActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_FOLDER)
                putExtra(EXTRA_TITLE, folderName)
                putExtra(EXTRA_SORT, Gson().toJson(sort))
                putExtra(EXTRA_SOURCE, sourceKey)
            })
        }

        fun startForSearch(context: Context, videos: List<Movie.Video>, title: String, motion: String? = null) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                val videosJson = Gson().toJson(videos)
                withContext(Dispatchers.Main) {
                    context.startActivity(Intent(context, PartitionListActivity::class.java).apply {
                        putExtra(EXTRA_MOTION, motion)
                        putExtra(EXTRA_MODE, MODE_SEARCH)
                        putExtra(EXTRA_TITLE, title)
                        putExtra(EXTRA_VIDEOS, videosJson)
                    })
                }
            }
        }
    }

    override fun shouldRefreshAutoSize(): Boolean = true

    override fun hideSysBar() {
    }

    override fun init() {
        enableTransparentEdgeToEdge()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                goBack()
            }
        })
        entryMode = intent.getStringExtra(EXTRA_MODE) ?: MODE_PARTITION
        mode = entryMode
        openFromIntent(intent)
        findViewById<ComposeView>(R.id.compose_view).setContent {
            AVBoxTheme {
                SheetHostScaffold {
                    PartitionListScreen(
                        mode = mode,
                        categorySurface = categorySurface,
                        videosJson = searchVideosJson,
                        rowEffect = rowEffect,
                        onBack = { goBack() },
                        vm = vm,
                    )
                }
            }
        }
    }

    private fun goBack() {
        if (!vm.back()) {
            finish()
            return
        }
        mode = if (vm.isRoot() && entryMode != MODE_SEARCH) entryMode else MODE_FOLDER
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        entryMode = intent.getStringExtra(EXTRA_MODE) ?: MODE_PARTITION
        mode = entryMode
        openFromIntent(intent)
    }

    private fun openFromIntent(intent: Intent?) {
        val data = intent ?: return
        rowEffect = PosterEffect.decode(data.getStringExtra(EXTRA_MOTION))
        searchVideosJson = data.getStringExtra(EXTRA_VIDEOS)
        categorySurface = if (entryMode == MODE_PARTITION)
            Color(data.getIntExtra(EXTRA_CATEGORY_COLOR, HomeCanvas.surface.toArgb())) else null
        if ((data.getStringExtra(EXTRA_MODE) ?: MODE_PARTITION) == MODE_SEARCH) {
            vm.setStaticTitle(data.getStringExtra(EXTRA_TITLE) ?: "")
            return
        }
        val sortJson = data.getStringExtra(EXTRA_SORT) ?: return
        vm.open(
            Gson().fromJson(sortJson, MovieSort.SortData::class.java),
            data.getStringExtra(EXTRA_SOURCE),
            data.getStringExtra(EXTRA_TITLE) ?: "",
        )
    }
}

@Composable
private fun PartitionListScreen(
    mode: String, categorySurface: Color?, videosJson: String?, rowEffect: PosterEffect?,
    onBack: () -> Unit, vm: PartitionListViewModel,
) {
    val context = LocalContext.current
    var filterOpen by remember { mutableStateOf(false) }
    val ui by vm.ui.collectAsState()
    val title by vm.title.collectAsState()
    val level by vm.level.collectAsState()
    val entrance = rememberPosterEntrance(PosterMotion.Orbit, rowEffect ?: posterMotionPreference())
    val vodMenu = rememberVodCardMenuState(
        lookupCollected = vm::isVideoCollected,
        onCollectToggle = vm::toggleVideoCollect,
    )

    LaunchedEffect(vm) {
        vm.actionMessages.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }
    val searchVideos by produceState<List<Movie.Video>>(emptyList(), videosJson) {
        val json = videosJson ?: return@produceState
        value = withContext(Dispatchers.IO) {
            val type = object : TypeToken<List<Movie.Video>>() {}.type
            Gson().fromJson<List<Movie.Video>>(json, type)
        }
    }

    val layout by com.github.avbox.osc.util.HomeSettings.layoutFlow.collectAsState()
    val ordinary = categorySurface == null && layout == com.github.avbox.osc.util.HomeSettings.HomeLayout.Vertical
    val poster = remember { HomeCanvas.poster.ifBlank { HomeCanvas.fallback.orEmpty() } }
    val fallback = remember { HomeCanvas.fallback }
    val ink = when {
        categorySurface != null -> if (categorySurface.luminance() < .4f) Color.White else Color.Black
        ordinary -> Color.White
        else -> HomeCanvas.ink
    }
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(onSurface = ink, onSurfaceVariant = ink)) {
    AppTopBarScaffold(
        topScrimEnabled = false,
        modifier = if (ordinary) Modifier.background(HomeCanvas.mist) else Modifier,
        containerColor = categorySurface ?: if (ordinary) Color.Transparent else HomeCanvas.surface,
        titleContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            BarActionBox(R.drawable.ic_arrow_left, stringResource(R.string.common_back)) { onBack() }
        },
        actions = {
            if (mode == PartitionListActivity.MODE_PARTITION) {
                val selectedCount = vm.sort?.filterSelectCount() ?: 0
                BarActionBox(
                    R.drawable.ic_filter,
                    stringResource(R.string.common_filter),
                    tint = if (selectedCount > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                ) { filterOpen = true }
            }
        },
    ) { topPad, _ ->
        if (categorySurface == null && !ordinary && poster.isNotBlank()) {
            com.github.avbox.osc.ui.components.AmbientPoster(poster, Modifier.fillMaxSize(), home = true, fallback = fallback)
            Box(Modifier.fillMaxSize().background(if (ink == Color.White) Color.Black.copy(alpha = .45f) else Color.White.copy(alpha = .62f)))
        }
        when {
            mode == PartitionListActivity.MODE_SEARCH -> ProvideTmdbPosterLookup(vm) {
                VideoGrid(
                    videos = searchVideos,
                    entrance = if (rowEffect != null) entrance else null,
                    onCardClick = { video -> context.openVodCardOrDetail(video) },
                    onCardLongClick = { video -> vodMenu.show(video) },
                    onLoadMore = {},
                    topPadding = topPad - 20.dp,
                )
            }

            ui.state == PartitionListViewModel.State.Loading -> LoadStateBox(
                state = LoadState.Loading,
                emptyText = "",
                errorText = "",
                retryText = "",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topPad),
                loadingContent = { ContainedLoadingIndicator(Modifier.size(64.dp)) },
            )

            ui.state == PartitionListViewModel.State.Empty -> LoadStateBox(
                state = LoadState.Empty,
                emptyText = stringResource(R.string.common_empty_content),
                errorText = "",
                retryText = "",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topPad),
            )

            else -> ProvideTmdbPosterLookup(vm) {
                VideoGrid(
                    videos = ui.videos,
                    fileList = remember(mode, ui.videos) {
                        isDiskFileList(ui.videos, mode == PartitionListActivity.MODE_FOLDER)
                    },
                    topic = title,
                    topicLogo = vm.sort?.topicLogo,
                    topicCover = vm.sort?.topicCover,
                    onCardClick = { video -> context.dispatchVodCardClick(video, onAction = { vm.runAction(it) }) },
                    onCardLongClick = { video -> vodMenu.show(video) },
                    onLoadMore = { vm.loadMore() },
                    enableLoadMore = true,
                    topPadding = topPad - 20.dp,
                    resetKey = level,
                    entrance = entrance,
                )
            }
        }
    }

    }
    val menuContext = LocalContext.current
    VodCardMenu(vodMenu) { menuContext.jumpToSearch(it) }

    if (filterOpen) {
        vm.sort?.let { sort ->
            FilterSheet(
                sort = sort,
                onDismiss = { filterOpen = false },
                onConfirm = { selection ->
                    vm.applyFilter(selection)
                },
            )
        }
    }
}

@Composable
private fun BarActionBox(
    iconRes: Int,
    contentDescription: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .glassTopBarSurface(CircleShape, MaterialTheme.colorScheme.surfaceBright)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun VideoGrid(
    topic: String = "",
    topicLogo: String? = null,
    topicCover: String? = null,
    videos: List<Movie.Video>,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit,
    onLoadMore: () -> Unit = {},
    enableLoadMore: Boolean = false,
    topPadding: Dp = 0.dp,
    resetKey: Any? = null,
    entrance: PosterEntrance? = null,
    fileList: Boolean = false,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val layout = adaptive()
    val showTopic = layout.tablet && !layout.split && !topicCover.isNullOrBlank() && topic.isNotBlank() && videos.isNotEmpty()
    @Composable fun cover(modifier: Modifier) {
        androidx.compose.material3.Surface(modifier, shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)) {
            androidx.compose.foundation.layout.Box {
                com.github.avbox.osc.ui.components.CollectionPicture(topicCover, Modifier.fillMaxSize())
                if (topicLogo != null) coil3.compose.AsyncImage(
                    model = topicLogo, contentDescription = topic,
                    modifier = Modifier.align(androidx.compose.ui.Alignment.Center).fillMaxSize(.7f),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit
                )
                androidx.compose.material3.Surface(
                    Modifier.align(androidx.compose.ui.Alignment.BottomStart),
                    color = androidx.compose.ui.graphics.Color.Black.copy(alpha = .62f)
                ) {
                    androidx.compose.material3.Text(topic, Modifier.padding(16.dp), color = androidx.compose.ui.graphics.Color.White,
                        style = androidx.compose.material3.MaterialTheme.typography.titleLarge, maxLines = 3)
                }
            }
        }
    }
    val layoutMode by com.github.avbox.osc.util.HomeSettings.layoutFlow.collectAsState()
    val gridColumns = if (fileList) diskFileColumns(maxWidth.value.toInt()) else libraryColumns((maxWidth - 32.dp).value.toInt())
    val gridState = rememberLazyGridState()
    LaunchedEffect(resetKey) {
        if (resetKey != null) gridState.scrollToItem(0)
    }
    val animation = if (fileList) null else entrance?.bind(gridState, videos.size, headers = if (showTopic) 1 else 0)
    LazyVerticalGrid(
        columns = GridCells.Fixed(gridColumns),
        state = gridState,
        contentPadding = PaddingValues(top = topPadding + 28.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(if (fileList) 8.dp else 16.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp).then(animation?.backdrop() ?: Modifier),
    ) {
        if (showTopic) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
            cover(Modifier.height(minOf(maxWidth * .34f, 300.dp)))
        }
        itemsIndexed(videos, key = { i, video -> "${i}_${video.id}_${video.name}" }) { index, video ->
            if (fileList) {
                DiskFileRow(video, { onCardClick(video) }, { onCardLongClick(video) })
            } else VodCard(
                video = video,
                modifier = animation?.card(index) ?: Modifier,
                caption = animation?.caption(index) ?: Modifier,
                onClick = { onCardClick(video) },
                onLongClick = { onCardLongClick(video) },
                style = VodCardStyle.Stacked, compactGrid = layoutMode == com.github.avbox.osc.util.HomeSettings.HomeLayout.Vertical,
            )
        }
        if (enableLoadMore) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                LaunchedEffect(videos.size) { onLoadMore() }
            }
        }
    }
    if (enableLoadMore) {
        LaunchedEffect(gridState, videos.size, gridColumns) {
            snapshotFlow { gridState.layoutInfo }
                .first { info ->
                    val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@first false
                    shouldPrefetchNextPage(last, info.totalItemsCount, gridColumns)
                }
            onLoadMore()
        }
    }
    }
}
