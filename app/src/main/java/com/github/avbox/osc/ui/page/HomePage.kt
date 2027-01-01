@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.github.avbox.osc.ui.page

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll

import com.github.avbox.osc.api.SearchSourcesState
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import com.github.avbox.osc.bean.ChartFeed
import com.github.avbox.osc.util.ShelfPlacement
import com.github.avbox.osc.util.discoverySlots
import com.github.avbox.osc.util.homeShelves
import com.github.avbox.osc.ui.LocalPosterEffect
import com.github.avbox.osc.util.posterMotionPreference
import com.github.avbox.osc.util.HomeRow
import com.github.avbox.osc.util.HomeShelf
import com.github.avbox.osc.util.ShelfArea
import com.github.avbox.osc.util.ShelfSize
import com.github.avbox.osc.util.shelfSize
import com.github.avbox.osc.util.defaultHomeRows
import com.github.avbox.osc.util.orderedHomeRows
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.LocalAnimeArtwork
import com.github.avbox.osc.ui.components.rememberAnimeArtwork
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.net.SiteSearch
import com.github.avbox.osc.ui.ConfigManageActivity
import com.github.avbox.osc.ui.PartitionListActivity
import com.github.avbox.osc.ui.SearchActivity
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.AVBoxOptionMenuAction
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.HeroSpotlight
import com.github.avbox.osc.ui.components.HomeBackdrop
import com.github.avbox.osc.ui.components.homeShelfGap
import com.github.avbox.osc.ui.components.rememberPosterRowState
import com.github.avbox.osc.ui.components.shelfPosterMotion
import com.github.avbox.osc.ui.components.shelfPosterWidth
import com.github.avbox.osc.ui.HomePosterPreference
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.ProvideTmdbPosterLookup
import com.github.avbox.osc.ui.components.homeHeroBackdropSupported
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.LocalSheetDismiss
import com.github.avbox.osc.ui.components.SearchField
import com.github.avbox.osc.ui.components.SearchSettingsSheet
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionRow
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SkeletonBox
import com.github.avbox.osc.ui.components.VodCard
import com.github.avbox.osc.ui.components.VodCardMenu
import com.github.avbox.osc.ui.components.VodCardStyle
import com.github.avbox.osc.ui.components.clearFocusOnDrag
import com.github.avbox.osc.ui.components.glassTopBarSurface
import com.github.avbox.osc.ui.components.responsiveHeroHeight
import com.github.avbox.osc.ui.components.rememberVodCardMenuState
import com.github.avbox.osc.ui.page.jumpToSearch
import com.github.avbox.osc.ui.theme.cardContainer
import com.github.avbox.osc.util.HomeSettings
import com.kyant.capsule.ContinuousCapsule
import kotlin.math.roundToInt

private val HomeSourceCapsuleMaxWidth = 240.dp

private const val CapsuleLogoZoom = 1.0f

private val HomeTopBarControlSpacing = 8.dp



@Composable
internal fun HomePage(
    vm: HomeViewModel,
    contentPadding: PaddingValues,
    hidden: androidx.compose.runtime.MutableState<Boolean>,
    onBackground: (HomeBackground) -> Unit,
    openFavorites: () -> Unit,
    openBrand: (String) -> Unit,
) {
    val navStart = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val navBottom = contentPadding.calculateBottomPadding()
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val context = LocalContext.current
    val currentSource by vm.currentSource.collectAsStateWithLifecycle()
    val subscriptionIcon by vm.subscriptionIcon.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val rec by vm.rec.collectAsStateWithLifecycle()
    val tablet = com.github.avbox.osc.ui.adaptive().tablet
    val partitions by vm.partitions.collectAsStateWithLifecycle()
    val sorts by vm.sorts.collectAsStateWithLifecycle()
    val animePictures = remember(partitions) {
        val anime = partitions.firstOrNull { it.sort.id == com.github.avbox.osc.sourcedata.ANIME_ID }
            ?: partitions.firstOrNull { it.sort.isAnimeCategory() }
        anime?.videos.orEmpty().mapNotNull { it.pic }.take(20)
    }
    val animeArtwork = rememberAnimeArtwork(animePictures)
    val animeImages = remember(animeArtwork) { animeArtwork.keys.toList() }
    val collectionEntries = remember(partitions, animeImages) { partitions.map { partition ->
        val pictures = if (partition.sort.isAnimeCategory()) animeImages.take(3) else
            (listOfNotNull(partition.sort.topicCover).asSequence() + partition.videos.asSequence().mapNotNull { it.pic })
                .filter(String::isNotBlank).distinct().take(3).toList()
        com.github.avbox.osc.ui.components.CardCollectionEntry(partition.sort.id.orEmpty(),
            partition.sort.name.orEmpty(), pictures, partition.videos.size, partition.sort.topicLogo)
    } }
    val vodMenu = rememberVodCardMenuState(
        lookupCollected = vm::isVideoCollected,
        onCollectToggle = vm::toggleVideoCollect,
    )

    val limit by HomeSettings.heroCount.collectAsStateWithLifecycle()
    val showFilter by HomeSettings.filterVisible.collectAsStateWithLifecycle()
    val sourceKey = currentSource?.key.orEmpty()
    val selected = remember(sourceKey) { androidx.compose.runtime.mutableStateOf(HomeSettings.heroList(sourceKey)) }
    val choices = listOf(
        HERO_DOUBAN to stringResource(R.string.film_douban),
        HERO_TMDB to stringResource(R.string.film_tmdb),
    ) + partitions.mapNotNull { part ->
        val id = part.sort.id.orEmpty()
        if (id.isBlank() || part.sort.name.isNullOrBlank()) null else id to part.sort.name.orEmpty()
    }.distinctBy { it.first }
    val preferredLayout by HomeSettings.layoutFlow.collectAsStateWithLifecycle()
    val manualHome = currentSource?.manualOnly == true
    val musicHome by vm.musicHome.collectAsStateWithLifecycle()
    val panelHome = currentSource?.configurationCenter == true
    // The grid has no recommendation row. Keep panel actions available in either layout.
    val homeLayout = if (manualHome || musicHome) HomeSettings.HomeLayout.Horizontal else preferredLayout
    val cardConfig by vm.cardLayoutConfig.collectAsStateWithLifecycle()
    val showHero = !musicHome && sourceKey.isNotBlank() && (!manualHome || panelHome) && homeLayout == HomeSettings.HomeLayout.Horizontal &&
        com.github.avbox.osc.util.homeHeroVisible(cardConfig)
    val selection = if (panelHome) "" else selected.value
    val chosen = if (showHero && selection.isNotEmpty()) partitions.firstOrNull { it.sort.id == selection } else null
    LaunchedEffect(sourceKey, chosen?.sort?.id, chosen?.state) {
        if (chosen?.state == HomeViewModel.PartitionState.Idle) vm.ensureHeroLoaded(selection)
    }
    var heroRefresh by remember(sourceKey, selection) { androidx.compose.runtime.mutableIntStateOf(0) }
    val epoch by com.github.avbox.osc.util.TmdbImages.configEpoch.collectAsStateWithLifecycle()
    val external = androidx.compose.runtime.key(sourceKey, selection, tablet, epoch) {
        if (showHero && (selection == HERO_TMDB || selection == HERO_DOUBAN)) {
            val refresh = heroRefresh
            val picks by androidx.compose.runtime.produceState<List<Movie.Video>>(emptyList(), vm, refresh) {
                val result = vm.heroRecommendations(selection, tablet, epoch, refresh > 0)
                if (result.isNotEmpty()) value = result
                else if (value.isEmpty()) Toast.makeText(context, R.string.film_no_picks, Toast.LENGTH_SHORT).show()
            }
            picks
        } else emptyList()
    }
    val custom = external.takeIf { it.isNotEmpty() } ?: chosen?.videos?.takeIf { it.isNotEmpty() }
    val (heroVideos, recommendations) = remember(showHero, rec.videos, custom, limit, panelHome) {
        homeHeroRows(showHero, rec.videos, custom, limit, fixedPoster = panelHome)
    }
    val hasHero = heroVideos.isNotEmpty()
    val heroSession = if (tablet && hasHero) {
        val titles by HomeSettings.artTitles.collectAsStateWithLifecycle()
        androidx.compose.runtime.remember(currentSource?.key, heroVideos, titles) {
            com.github.avbox.osc.ui.components.HeroSession()
        }
    } else null
    val heroPager = if (hasHero) androidx.compose.runtime.key(sourceKey, selection, heroVideos.first().id, heroVideos.size, panelHome) {
        if (panelHome) androidx.compose.foundation.pager.rememberPagerState { 1 }
        else com.github.avbox.osc.ui.components.rememberHeroPager(heroVideos.size)
    } else null
    val historyVisible by HomeSettings.historyVisible.collectAsStateWithLifecycle()
    val listState = androidx.compose.runtime.key(sourceKey) { rememberLazyListState() }

    val pullState = rememberPullToRefreshState()

    val pageLoading by vm.pageLoading.collectAsStateWithLifecycle()
    val sortLoadFailed by vm.sortLoadFailed.collectAsStateWithLifecycle()
    var selectedChart by rememberSaveable { mutableStateOf<ChartFeed?>(null) }
    var latest by rememberSaveable { mutableStateOf(false) }
    val showChart: (ChartFeed, Boolean) -> Unit = { feed, newest ->
        latest = newest
        selectedChart = feed
    }
    val wideHome = com.github.avbox.osc.ui.adaptive().split && homeLayout == HomeSettings.HomeLayout.Horizontal
    val preferredStyle = com.github.avbox.osc.util.CategoryPreferences.style
    val categoryStyle = remember(cardConfig, preferredStyle) {
        com.github.avbox.osc.util.categoryDisplayStyle(cardConfig, preferredStyle)
    }
    val shelfSettings = remember(cardConfig, sourceKey, homeLayout, preferredStyle) {
        homeShelves(cardConfig, sourceKey, homeLayout == HomeSettings.HomeLayout.Horizontal, preferredStyle)
    }
    val allSorts by vm.allSorts.collectAsStateWithLifecycle()
    val defaultRows = remember(allSorts) { defaultHomeRows(homeCategories(allSorts)) }
    val homeRows = remember(defaultRows, cardConfig, sourceKey, shelfSettings) {
        orderedHomeRows(cardConfig, sourceKey, defaultRows, shelfSettings)
    }
    val categoryEffect = homeRows.firstOrNull { it.shelf == HomeShelf.CATEGORIES }?.motion
    val recommendedEffect = homeRows.firstOrNull { it.key == HomeRow.RECOMMENDED }?.motion
    fun openCategory(sort: MovieSort.SortData) {
        val effect = homeRows.firstOrNull { it.categoryId == sort.id.orEmpty() }?.motion
        PartitionListActivity.startForPartition(context, sort, effect?.encode())
    }
    val openCollection: (com.github.avbox.osc.ui.components.CardCollectionEntry) -> Unit = { entry ->
        sorts.firstOrNull { it.id == entry.key }?.let { openCategory(it) }
    }
    val byCategory = remember(partitions) { partitions.associateBy { it.sort.id.orEmpty() } }
    var editingLayout by rememberSaveable(sourceKey) { mutableStateOf(false) }
    val cardPercents by vm.cardPlayedPercents.collectAsStateWithLifecycle()
    LaunchedEffect(homeLayout) { vm.onLayoutChanged() }
    LaunchedEffect(vm) {
        vm.pageErrorEvents.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(vm) {
        vm.actionMessages.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            vm.refreshPartitions()
        }
    }

    var showSourceSheet by remember { mutableStateOf(false) }
    var showSearchSettings by remember { mutableStateOf(false) }
    var showBrowsePanel by remember { mutableStateOf(false) }
    val categorySize = remember(cardConfig) { shelfSize(cardConfig, ShelfArea.CATEGORIES) }
    val categoryStrip: @Composable (Modifier) -> Unit = { categoryModifier ->
        HomeCategoryChips(
            style = categoryStyle,
            size = categorySize,
            sorts = sorts,
            animeImages = animeImages,
            covers = remember(partitions) { partitions.associate { part ->
                part.sort.id.orEmpty() to (part.videos.mapNotNull { it.pic } + listOfNotNull(part.sort.topicCover))
                    .filter { it.isNotBlank() }.distinct().take(5)
            } },
            fallback = remember(rec.videos) { rec.videos.mapNotNull { it.pic }.filter { it.isNotBlank() }.distinct() },
            showAll = { showBrowsePanel = true },
            onOpenSort = { sort -> PartitionListActivity.startForPartition(context, sort, categoryEffect?.encode()) },
            modifier = categoryModifier,
            customTitle = homeRows.firstOrNull { it.shelf == HomeShelf.CATEGORIES }?.customTitle,
        )
    }

    var backdropSeed by remember(sourceKey, selection, hasHero) { mutableStateOf<Int?>(null) }
    var sitePic by remember(sourceKey, selection, hasHero) { mutableStateOf<String?>(null) }
    var backdropPic by remember(sourceKey, selection, hasHero) { mutableStateOf("") }
    val dualAtmosphere by com.github.avbox.osc.util.HomeSettings.dualAtmosphere.collectAsStateWithLifecycle()
    val heroBackdropEnabled = showHero && homeHeroBackdropSupported
    val ordinary = homeLayout == HomeSettings.HomeLayout.Vertical
    val whiteText by com.github.avbox.osc.util.HomeSettings.whiteText.collectAsStateWithLifecycle()
    val immersiveContainer by animateColorAsState(
        targetValue = backdropSeed
            ?.takeIf { hasHero }
            ?.let { Color(HomeBackdrop.surfaceOf(it, whiteText)) }
            ?: if (whiteText) Color(0xFF101216) else Color(0xFFF4F4F6),
        animationSpec = tween(200),
        label = "homeBackdrop",
    )

    val quickMenuScheme = MaterialTheme.colorScheme
    val background = if (musicHome) HomeBackground(surface = Color(0xFF150E10), whiteText = true) else HomeBackground(
        surface = immersiveContainer, whiteText = whiteText, grid = ordinary,
        poster = backdropPic.takeIf { !wideHome && heroBackdropEnabled && it.isNotBlank() },
        fallback = sitePic, immersive = dualAtmosphere,
    )
    val backdropContainer = background.container
    val foreground = background.ink
    androidx.compose.runtime.SideEffect {
        onBackground(background)
        com.github.avbox.osc.ui.HomeCanvas.poster = backdropPic
        com.github.avbox.osc.ui.HomeCanvas.fallback = sitePic
        com.github.avbox.osc.ui.HomeCanvas.surface = background.surface
        com.github.avbox.osc.ui.HomeCanvas.ink = foreground
    }
    val homeScheme = quickMenuScheme.copy(
        onSurface = foreground, onSurfaceVariant = foreground, onBackground = foreground,
        onSecondaryContainer = foreground, onPrimaryContainer = foreground)
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.material3.LocalContentColor provides foreground,
        LocalAnimeArtwork provides animeArtwork,
        com.github.avbox.osc.ui.components.LocalCardTypes provides remember(rec.videos, partitions) {
            recommendationHints(rec.videos, partitions.flatMap { it.videos })
        },
    ) {
    MaterialTheme(colorScheme = homeScheme) {
    val window = LocalConfiguration.current
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { 14.dp.toPx() }
    val scroll = remember(hidden, threshold, window.screenWidthDp, window.screenHeightDp, currentSource?.key) {
        ChromeScroll(hidden, threshold)
    }
    LaunchedEffect(scroll) { hidden.value = false }
    val topSlide = androidx.compose.animation.core.animateFloatAsState(
        if (hidden.value) 1f else 0f, androidx.compose.animation.core.tween(190), label = "homeControls")
    val capsuleDensity = androidx.compose.ui.platform.LocalDensity.current
    var capsuleWidth by remember { mutableStateOf(172.dp) }
    AppTopBarScaffold(
        topBarVerticalInset = if (hasHero) 8.dp else 0.dp,
        modifier = (if (ordinary) background.base(Modifier) else Modifier).nestedScroll(scroll).dramaEntrySwipe { vm.showDrama(true) },
        topMotion = Modifier.graphicsLayer { translationY = -size.height * topSlide.value },
        collapseEnabled = false,
        topBarStartInset = navStart,
        topScrimEnabled = false,
        containerColor = backdropContainer,
        floatingBottomInset = navBottom,
        floatingActions = {
            androidx.compose.animation.AnimatedVisibility(
                visible = showFilter && sorts.isNotEmpty() && !hidden.value,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = navBottom + 20.dp),
                enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(190)),
                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(190)),
            ) {
                com.github.avbox.osc.ui.components.CloverBrowseButton(
                onClick = { showBrowsePanel = true },
                modifier = Modifier,
                )
            }
        },
        titleContent = {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .widthIn(
                            max = minOf(
                                HomeSourceCapsuleMaxWidth,
                                (maxWidth - HomeTopBarControlSpacing).coerceAtLeast(0.dp),
                            ),
                        )
                        .onSizeChanged { capsuleWidth = with(capsuleDensity) { it.width.toDp() } }
                        .then(if (musicHome) Modifier else Modifier.glassTopBarSurface(ContinuousCapsule, MaterialTheme.colorScheme.cardContainer))
                        .heightIn(min = (40.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0)))
                        .clickable {
                            vm.refreshSubscribes()
                            showSourceSheet = true
                        }
                        .padding(horizontal = 12.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0), vertical = 8.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val icon = currentSource?.icon.orEmpty().ifBlank { subscriptionIcon }
                    var unavailable by remember(icon) { mutableStateOf(false) }
                    val logoSize = 26.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0)
                    if (icon.isNotEmpty() && !unavailable) {
                        coil3.compose.AsyncImage(model = icon, contentDescription = null,
                            modifier = Modifier.size(logoSize).clip(androidx.compose.foundation.shape.CircleShape),
                            onError = { unavailable = true })
                    } else {
                        val capsuleLogo = remember { ContextCompat.getDrawable(context, R.drawable.cattv_logo_clear) }
                        Box(
                            modifier = Modifier
                                .size(logoSize)
                                .drawBehind {
                                    capsuleLogo?.let { drawable ->
                                        val w = size.width
                                        val h = size.height
                                        drawable.setBounds(
                                            (w / 2 - w * CapsuleLogoZoom / 2).roundToInt(),
                                            (h / 2 - h * CapsuleLogoZoom / 2).roundToInt(),
                                            (w / 2 + w * CapsuleLogoZoom / 2).roundToInt(),
                                            (h / 2 + h * CapsuleLogoZoom / 2).roundToInt(),
                                        )
                                        drawable.draw(drawContext.canvas.nativeCanvas)
                                    }
                                },
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0)))
                    Text(
                        text = remember(vm.siteRevision.intValue, currentSource) { currentSource?.name }?.takeIf { it.isNotEmpty() } ?: stringResource(R.string.home_subscription_source),
                        style = if (musicHome) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0)),
                        fontWeight = if (musicHome) FontWeight.Bold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(modifier = Modifier.width(2.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0)))
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_down),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size((20.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0))),
                    )
                }
            }
        },
        actions = {
            if (musicHome) {
                MusicHomeActions(onSearch = { context.jumpToSearch("") }, onFavorites = openFavorites)
            } else HomeMoreButton(stringResource(R.string.search_settings), { showSearchSettings = true }) {
                HomeQuickMenu(showSearchSettings, { showSearchSettings = false }, quickMenuScheme, choices, selected.value,
                    openDrama = { vm.showDrama(true) },
                    editLayout = if (!ordinary && currentSource != null) ({ editingLayout = true }) else null) { id ->
                    if (id == selection) heroRefresh++
                    else if (HomeSettings.setHeroList(sourceKey, id)) selected.value = id
                }
            }
        },
    ) { topPad, _ ->
        background.Artwork()
        when {
            pageLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    ContainedLoadingIndicator(Modifier.size(64.dp))
                }
            }
            sources.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = navStart, top = topPad, bottom = navBottom),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            painter = painterResource(R.drawable.ic_empty_record),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(64.dp),
                        )
                        Spacer(Modifier.size(12.dp))
                        Text(
                            text = stringResource(R.string.home_no_source),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { ConfigManageActivity.start(context) }) {
                            Text(stringResource(R.string.config_add_subscribe))
                        }
                        val emptySlots = discoverySlots(shelfSettings, 0, 0)
                        for (shelf in emptySlots[0].orEmpty() + emptySlots[ShelfPlacement.END].orEmpty()) {
                            HomeShelfRow(vm, shelf, shelfSettings.getValue(shelf), showChart,
                                Modifier.padding(top = 16.dp), 16.dp)
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
            sourceKey.isBlank() && sources.all { it.manualOnly } -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { showSourceSheet = true }) { Text(stringResource(R.string.short_switch_site)) }
                }
            }
            musicHome -> androidx.compose.runtime.key(sourceKey) {
                if (partitions.isEmpty() && rec.videos.isEmpty() &&
                    (sortLoadFailed || rec.state == HomeViewModel.PartitionState.Error)
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = { vm.reload() }) { Text(stringResource(R.string.common_retry), color = Color.White) }
                    }
                } else if (partitions.isEmpty() && rec.state == HomeViewModel.PartitionState.Loading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ContainedLoadingIndicator(Modifier.size(64.dp))
                    }
                } else MusicSiteHome(
                    rec = rec.videos, partitions = partitions, topPadding = topPad, bottomPadding = navBottom,
                    onClick = { handleCardClick(vm, it, context) }, onLongClick = { vodMenu.show(it) },
                    onCategory = ::openCategory,
                    onLoadMore = vm::loadMorePartition,
                    onLoad = { id ->
                        val part = partitions.firstOrNull { it.sort.id == id }
                        if (part?.state == HomeViewModel.PartitionState.Error) vm.retryPartition(part)
                        else vm.ensureHeroLoaded(id)
                    },
                    modifier = Modifier.fillMaxSize().padding(start = navStart)
                        .pullToRefresh(isRefreshing = false, state = pullState, onRefresh = { vm.reload() }),
                )
            }
            else -> {
            if (homeLayout == HomeSettings.HomeLayout.Vertical) {
                ProvideTmdbPosterLookup(vm) {
                    HomeGridLayout(
                        vm = vm,
                        onChart = showChart,
                        shelfSettings = shelfSettings,
                        homeRows = homeRows,
                        categoryStrip = categoryStrip,
                        topPadding = topPad,
                        contentPadding = contentPadding,
                        pullState = pullState,
                        onCardClick = { video -> handleCardClick(vm, video, context) },
                        onCardLongClick = { video -> vodMenu.show(video) },
                    )
                }
            } else LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .pullToRefresh(
                        isRefreshing = false,
                        state = pullState,
                        onRefresh = {
                            heroRefresh++
                            vm.reload()
                        },
                    ),
                contentPadding = PaddingValues(
                    start = 0.dp,
                    top = 0.dp,
                    bottom = 88.dp + navBottom,
                ),
            ) {
                item(key = "hero") {
                    when {
                        !showHero -> Spacer(Modifier.height(topPad + 12.dp))
                        heroPager != null -> {
                            Box {
                                ProvideTmdbPosterLookup(vm) {
                                    HeroSpotlight(
                                        session = heroSession,
                                        pagerState = heroPager,
                                        videos = heroVideos,
                                        sitePosterOnly = panelHome,
                                        backdropColor = backdropContainer,
                                        onBackdropSeed = { argb -> backdropSeed = argb },
                                        onPosterPic = { pic, site -> backdropPic = pic; sitePic = site },
                                        onCardClick = { video -> handleCardClick(vm, video, context) },
                                        fadeToBackdrop = heroBackdropEnabled && !wideHome,
                                        scrollOffset = { if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset else 0 },
                                        loadDoubanRating = vm::heroDoubanRating,
                                        loadRatings = vm::heroRatings,
                                        loadLogo = vm::heroLogo,
                                        loadArtwork = { vm.heroArtwork(it, tablet) },
                                        cachedOverview = vm::heroOverview,
                                    )
                                }
                                // Keep the site selector and borderless notice readable across rotating artwork.
                                val shade = if (foreground.luminance() > .5f) Color.Black else Color.White
                                Spacer(Modifier.fillMaxWidth().height(topPad + 88.dp).background(
                                    Brush.verticalGradient(
                                        0f to shade.copy(alpha = .48f),
                                        .5f to shade.copy(alpha = .42f),
                                        1f to shade.copy(alpha = 0f),
                                    )
                                ))
                                Box(Modifier.padding(start = navStart + 16.dp, top = (topPad - 20.dp).coerceAtLeast(0.dp))) {
                                    BulletinStrip(capsuleWidth)
                                }
                            }
                        }
                        rec.state == HomeViewModel.PartitionState.Loading ||
                            (panelHome && rec.videos.isEmpty() && partitions.any { it.state == HomeViewModel.PartitionState.Loading }) -> {
                            SkeletonBox(
                                modifier = Modifier
                                    .fillParentMaxWidth()
                                    .height(responsiveHeroHeight(screenHeightDp, dualAtmosphere && heroBackdropEnabled)),
                            )
                        }
                        rec.state == HomeViewModel.PartitionState.Error -> {
                            Box(
                                modifier = Modifier
                                    .fillParentMaxWidth()
                                    .height(responsiveHeroHeight(screenHeightDp, dualAtmosphere && heroBackdropEnabled))
                                    .background(MaterialTheme.colorScheme.surfaceContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                LoadStateBox(
                                    state = LoadState.Error(),
                                    emptyText = "",
                                    errorText = stringResource(R.string.home_load_timeout),
                                    retryText = stringResource(R.string.common_retry),
                                    onRetry = { vm.loadHome() },
                                )
                            }
                        }
                        else -> {
                            Spacer(modifier = Modifier.height(topPad + 8.dp))
                        }
                    }
                    if (!hasHero) Box(Modifier.padding(start = navStart + 16.dp)) { BulletinStrip() }
                }
                fun androidx.compose.foundation.lazy.LazyListScope.shortcuts() {
                if (historyVisible) item(key = "recent_history") {
                    HomeRecentHistory(modifier = Modifier.padding(start = navStart))
                }
                if (vm.cardLayout("@navigation", cardConfig) >= 15) {
                    item(key = "navigation_components") {
                        com.github.avbox.osc.ui.components.HomeCardCollection(
                            vm.cardLayout("@navigation", cardConfig), emptyList(), { null }, {},
                            collections = collectionEntries, onCollectionClick = openCollection,
                        )
                    }
                }
                }
                if (!manualHome) shortcuts()
                fun androidx.compose.foundation.lazy.LazyListScope.recommended(customTitle: String?) {
                    val openAll: () -> Unit = {
                        PartitionListActivity.startForSearch(
                            context, rec.videos, customTitle ?: context.getString(R.string.home_recommend),
                            (recommendedEffect ?: posterMotionPreference()).encode(),
                        )
                    }
                    if (rec.state == HomeViewModel.PartitionState.Ready && rec.videos.isNotEmpty() && vm.cardLayout("@recommendations", cardConfig) >= 0) {
                        item(key = "custom_recommendations") {
                            ProvideTmdbPosterLookup(vm) {
                                Column(Modifier.padding(start = navStart, top = 12.dp, bottom = 12.dp)) {
                                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(customTitle ?: stringResource(R.string.home_recommend), Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleLarge)
                                        HomeMoreArrow(openAll)
                                    }
                                    com.github.avbox.osc.ui.components.HomeCardCollection(
                                        vm.cardLayout("@recommendations", cardConfig), rec.videos,
                                        { vm.cardPlayedPercent(it, cardPercents) }, { handleCardClick(vm, it, context) }, { vodMenu.show(it) },
                                        presentation = vm.cardPresentation("@recommendations", cardConfig),
                                        collections = collectionEntries, onCollectionClick = openCollection,
                                    )
                                }
                            }
                        }
                    }
                    if (vm.cardLayout("@recommendations", cardConfig) < 0 && rec.state != HomeViewModel.PartitionState.Empty &&
                        (rec.state == HomeViewModel.PartitionState.Loading ||
                            recommendations.isNotEmpty())
                    ) {
                        item(key = "rec") {
                            ProvideTmdbPosterLookup(vm) {
                                PartitionSection(
                                    title = customTitle ?: stringResource(R.string.home_recommend),
                                    state = rec.state,
                                    videos = if (wideHome) rec.videos else recommendations,
                                    onOpenAll = openAll.takeIf { rec.videos.isNotEmpty() },
                                    onLoadMore = {},
                                    onCardClick = { video -> handleCardClick(vm, video, context) },
                                    onCardLongClick = { video -> vodMenu.show(video) },
                                    modifier = Modifier.padding(start = navStart),
                                )
                            }
                        }
                    }
                }
                if (sortLoadFailed) {
                    item(key = "sort_error") {
                        Row(
                            modifier = Modifier
                                .fillParentMaxWidth()
                                .padding(start = navStart)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.common_load_failed_network),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { vm.reloadSubscription() }) { Text("重载接口") }
                            TextButton(onClick = { vm.retrySort() }) {
                                Text(text = stringResource(R.string.common_retry))
                            }
                        }
                    }
                }
                fun androidx.compose.foundation.lazy.LazyListScope.section(p: HomeViewModel.Partition, customTitle: String?) {
                    item(key = "category:${p.sort.id}", contentType = "partition") {
                        ProvideTmdbPosterLookup(vm) {
                            PartitionSection(
                                title = customTitle ?: p.sort.name.orEmpty(),
                                state = p.state,
                                videos = p.videos,
                                cardLayout = vm.cardLayout(p.sort.id.orEmpty(), cardConfig),
                                presentation = vm.cardPresentation(p.sort.id.orEmpty(), cardConfig),
                                collections = collectionEntries, onCollectionClick = openCollection,
                                cardProgress = { vm.cardPlayedPercent(it, cardPercents) },
                                onLoadMore = { vm.loadMorePartition(p) },
                                onCardClick = { video -> handleCardClick(vm, video, context) },
                                onCardLongClick = { video -> vodMenu.show(video) },
                                onOpenAll = {
                                    openCategory(p.sort)
                                },
                                onRetry = { vm.retryPartition(p) },
                                modifier = Modifier.padding(start = navStart).then(
                                    if (panelHome && p.state == HomeViewModel.PartitionState.Idle)
                                        Modifier.clickable { openCategory(p.sort) }
                                    else Modifier,
                                ),
                            )
                        }
                    }
                }
                val shelfModifier = Modifier.padding(start = navStart, top = 16.dp)
                if (panelHome) {
                    if (sorts.isNotEmpty()) item(key = "panel-categories") {
                        categoryStrip(Modifier.padding(start = navStart))
                    }
                    recommended(null)
                    partitions.forEach { section(it, null) }
                } else if (manualHome) {
                    manualSourceCards(
                        categories = partitions.map { it.sort },
                        availableWidth = window.screenWidthDp.dp - navStart,
                        startInset = navStart,
                        onOpen = ::openCategory,
                    )
                    recommended(currentSource?.name)
                } else for (row in homeRows) {
                    if (!row.visible) continue
                    val shelf = row.shelf
                    when {
                        shelf == HomeShelf.CATEGORIES && sorts.isNotEmpty() -> {
                            item(key = row.key) { categoryStrip(Modifier.padding(start = navStart)) }
                        }
                        row.key == HomeRow.RECOMMENDED -> recommended(row.customTitle)
                        row.key == HomeRow.BRANDS -> item(key = "brand-selection") { BrandStrip(vm, openBrand, row.customTitle) }
                        row.categoryId != null -> byCategory[row.categoryId]?.let { section(it, row.customTitle) }
                        shelf != null && shelfSettings.getValue(shelf).feeds(shelf).isNotEmpty() -> {
                            item(key = row.key) { HomeShelfRow(vm, shelf, shelfSettings.getValue(shelf), showChart, shelfModifier, 16.dp, row.customTitle) }
                        }
                    }
                }
            }
        }
        }

        HolidayLayer()
        if (sources.isNotEmpty() && homeLayout == HomeSettings.HomeLayout.Horizontal) {
            HomePullRefreshIndicator(
                state = pullState,
                isRefreshing = false,
                topPadding = topPad,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }

    }
    }
    if (editingLayout) {
        HomeLayoutEditor(sourceKey, homeRows, defaultRows, { editingLayout = false }) { rows, reset ->
            com.github.avbox.osc.util.HomeCardSettings.setRows(sourceKey, rows, reset)
            editingLayout = false
        }
    }
    selectedChart?.let { feed ->
        val shelf = when {
            latest -> HomeShelf.PLATFORMS
            feed.network > 0 -> HomeShelf.STREAMING
            else -> HomeShelf.POPULAR
        }
        val effect = homeRows.firstOrNull { it.shelf == shelf }?.motion
        androidx.compose.runtime.CompositionLocalProvider(LocalPosterEffect provides effect) {
            ChartSheet(feed, vm, background, dismiss = { selectedChart = null }, latest = latest)
        }
    }
    if (showBrowsePanel) {
        com.github.avbox.osc.ui.components.HomeBrowsePanel(
            sorts = sorts,
            onDismiss = { showBrowsePanel = false },
            onView = { sort, filters ->
                val request = MovieSort.SortData(sort.id, sort.name).also {
                    it.filters = ArrayList(sort.filters)
                    it.filterSelect = HashMap(filters)
                    it.flag = sort.flag
                    it.topicCover = sort.topicCover
                    it.topicLogo = sort.topicLogo
                }
                showBrowsePanel = false
                PartitionListActivity.startForPartition(context, request, categoryEffect?.encode())
            },
        )
    }

    if (showSourceSheet) {
        ResourceSwitchCenter(vm, sources, currentSource,
            onDismiss = { showSourceSheet = false },
            onManage = { showSourceSheet = false; ConfigManageActivity.start(context) },
            onCat = { showSourceSheet = false; com.github.avbox.osc.ui.NodeConfigActivity.start(context) })
    }

    val menuContext = LocalContext.current
    VodCardMenu(vodMenu) { menuContext.jumpToSearch(it) }
}

@Composable
fun HomePullRefreshIndicator(
    state: PullToRefreshState,
    isRefreshing: Boolean,
    topPadding: Dp,
    modifier: Modifier = Modifier,
) {
    PullToRefreshDefaults.IndicatorBox(
        state = state,
        isRefreshing = isRefreshing,
        modifier = modifier
            .offset(y = topPadding)
            .size(48.dp),
        shape = RectangleShape,
        containerColor = Color.Transparent,
        elevation = 0.dp,
    ) {
        Crossfade(targetState = isRefreshing) { refreshing ->
            if (refreshing) {
                ContainedLoadingIndicator(modifier = Modifier.size(48.dp))
            } else {
                ContainedLoadingIndicator(
                    progress = { state.distanceFraction },
                    modifier = Modifier
                        .size(48.dp)
                        .drawWithContent {
                            val progress = state.distanceFraction
                            if (progress > 1f) {
                                rotate(degrees = -(progress - 1f) * 180f) {
                                    this@drawWithContent.drawContent()
                                }
                            } else {
                                drawContent()
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun MusicHomeActions(onSearch: () -> Unit, onFavorites: () -> Unit) {
    val circle = androidx.compose.foundation.shape.CircleShape
    val fill = Color.White.copy(.12f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.height(46.dp).clip(circle).clickable(onClick = onSearch), contentAlignment = Alignment.Center) {
            Row(
                Modifier.height(32.dp).background(fill, circle).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_home_search), null, Modifier.size(16.dp), tint = Color.White)
                Text(stringResource(R.string.common_search), color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
        Box(Modifier.size(46.dp).clip(circle).clickable(onClick = onFavorites), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_tab_collect), stringResource(R.string.common_collect),
                Modifier.size(32.dp).background(fill, circle).padding(7.dp), tint = Color.White)
        }
    }
}

internal fun handleCardClick(vm: HomeViewModel, video: Movie.Video, context: android.content.Context) {
    vm.rememberCardDouban(video)
    context.dispatchHomeCardClick(video, onAction = { vm.handleAction(it) })
}

@Composable
internal fun PartitionSection(
    collections: List<com.github.avbox.osc.ui.components.CardCollectionEntry> = emptyList(),
    onCollectionClick: (com.github.avbox.osc.ui.components.CardCollectionEntry) -> Unit = {},
    presentation: com.github.avbox.osc.util.CardPresentation = com.github.avbox.osc.util.CardPresentation(),
    title: String,
    state: HomeViewModel.PartitionState,
    videos: List<Movie.Video>,
    onLoadMore: () -> Unit,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit,
    onOpenAll: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    cardLayout: Int = -1,
    cardProgress: (Movie.Video) -> Int? = { null },
    modifier: Modifier = Modifier,
) {
    val layout = com.github.avbox.osc.ui.adaptive()
    val inset = layout.homeInset.dp
    Column(modifier = modifier.padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = inset, end = inset - 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (onOpenAll != null) {
                HomeMoreArrow(onOpenAll)
            }
        }
        when (state) {
            HomeViewModel.PartitionState.Idle -> Unit

            HomeViewModel.PartitionState.Loading -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    repeat(3) {
                        SkeletonBox(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(16.dp)),
                            shape = RoundedCornerShape(16.dp),
                        )
                    }
                }
            }

            HomeViewModel.PartitionState.Empty -> Text(
                text = stringResource(R.string.common_empty_content),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            HomeViewModel.PartitionState.Error -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.common_load_failed_network),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onRetry?.invoke() }) {
                        Text(text = stringResource(R.string.common_retry))
                    }
                }
            }

            HomeViewModel.PartitionState.Ready -> if (cardLayout >= 0) {
                com.github.avbox.osc.ui.components.HomeCardCollection(cardLayout, videos, cardProgress, onCardClick, onCardLongClick, presentation = presentation, collections = collections, onCollectionClick = onCollectionClick)
            } else BoxWithConstraints(Modifier.fillMaxWidth()) {
                val row = rememberPosterRowState()
                val width = shelfPosterWidth(maxWidth, inset, HomePosterPreference.count,
                    if (layout.tablet) layout.card().dp else null)
                LazyRow(
                    state = row,
                    contentPadding = PaddingValues(horizontal = inset),
                    horizontalArrangement = Arrangement.spacedBy(homeShelfGap),
                ) {
                    itemsIndexed(videos) { index, video ->
                        VodCard(
                            video = video,
                            onClick = { onCardClick(video) },
                            onLongClick = { onCardLongClick(video) },
                            modifier = Modifier.width(width).shelfPosterMotion(row, index),
                            style = VodCardStyle.Stacked,
                            reserveSecondTitleLine = true,
                        )
                    }
                    item(key = "more_$title") {
                        LaunchedEffect(videos.size) { onLoadMore() }
                    }
                }
            }
        }
    }
}

private fun MovieSort.SortData.isAnimeCategory() =
    id == com.github.avbox.osc.sourcedata.ANIME_ID ||
        listOf("动漫", "动画", "番剧").any { it in name.orEmpty() }

@Composable
internal fun HomeCategoryChips(
    style: com.github.avbox.osc.util.CategoryStyle, size: ShelfSize,
    sorts: List<MovieSort.SortData>,
    animeImages: List<String>,
    covers: Map<String,List<String>>,
    fallback: List<String>,
    showAll: () -> Unit,
    onOpenSort: (MovieSort.SortData) -> Unit,
    modifier: Modifier = Modifier,
    customTitle: String? = null,
) {
    if (sorts.isEmpty()) return
    val gap = com.github.avbox.osc.ui.theme.ControlSizeState.iconGap
    val tablet = com.github.avbox.osc.ui.adaptive().tablet
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = categoryCardWidth(maxWidth, gap.dp, tablet, size)
        Column(Modifier.padding(top = 14.dp, bottom = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp), verticalAlignment=Alignment.CenterVertically) {
                Text(customTitle ?: stringResource(R.string.home_all_categories), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                HomeMoreArrow(showAll)
            }
            LazyRow(contentPadding=PaddingValues(horizontal=16.dp), horizontalArrangement=Arrangement.spacedBy(gap.dp)) {
                items(sorts.size) { index ->
                    val sort = sorts[index]
                    val own = covers[sort.id.orEmpty()].orEmpty()
                    val images = if (sort.isAnimeCategory()) {
                        animeImages.take(style.pictureLimit).ifEmpty { listOf("") }
                    } else remember(style, own, fallback, index, sort.topicCover, sort.id) {
                        val shift = (index*4) % fallback.size.coerceAtLeast(1)
                        val coversForSort = (own + listOfNotNull(sort.topicCover) + fallback.drop(shift) + fallback.take(shift))
                            .filter { it.isNotBlank() }.distinct().take(style.pictureLimit)
                        List(style.pictureLimit) { slot ->
                            coversForSort.getOrNull(slot) ?: "cattv-local-category:${sort.id}:$slot"
                        }
                    }
                    com.github.avbox.osc.ui.components.CategoryTile(
                        style, sort.name.orEmpty(), images, index, width
                    ) { onOpenSort(sort) }
                }
            }
        }
    }
}

@Composable
private fun HomeMoreArrow(onClick: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onClick) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = stringResource(R.string.common_all),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}


@Composable
internal fun HomeMoreButton(label:String,onClick:()->Unit,menu:@Composable ()->Unit = {}) {
            Row(
                modifier = Modifier
                    .height((40.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0)))
                    .glassTopBarSurface(ContinuousCapsule, MaterialTheme.colorScheme.surfaceBright),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size((40.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0)))
                        .clickable { onClick() },
                    contentAlignment = Alignment.Center,
                ) {
                    menu()
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = label,
                        modifier = Modifier.size(24.dp * com.github.avbox.osc.ui.theme.ControlSizeState.scale(0)).graphicsLayer { rotationZ = 90f },
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }

            }
}
