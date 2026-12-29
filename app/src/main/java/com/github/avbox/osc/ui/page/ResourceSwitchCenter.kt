package com.github.avbox.osc.ui.page

import androidx.compose.foundation.combinedClickable
import kotlinx.coroutines.ensureActive
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.bean.SourceBean

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ResourceSwitchCenter(
    vm: HomeViewModel, sources: List<SourceBean>, current: SourceBean?,
    onDismiss: () -> Unit, onManage: () -> Unit, onCat: () -> Unit, startInterfaces: Boolean = false,
    group: Set<SubscribeSource>? = null, groupTitle: String? = null,
) {
    var showEmby by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (showEmby) {
        EmbyServers({ account, root ->
            vm.switchLibrary(account, root)
            onDismiss()
        }, vm::forgetLibrary) { showEmby = false }
        return
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val subscriptions by vm.subscribeItems.collectAsStateWithLifecycle()
    val active by vm.activeSubscribeIndex.collectAsStateWithLifecycle()
    var interfaces by remember { mutableStateOf(startInterfaces) }
    var query by remember { mutableStateOf("") }
    val cat = vm.isCatSubscription(sources)
    var editing by remember { mutableStateOf<SourceBean?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val timings = remember(sources, active, refresh) { mutableStateMapOf<SourceBean, String>() }
    val configVm: ConfigManageViewModel = androidx.lifecycle.viewmodel.compose.viewModel(factory = ConfigManageViewModel.defaultFactory())
    val stats by configVm.sourceStats.collectAsStateWithLifecycle()
    val pending by configVm.probingUrls.collectAsStateWithLifecycle()
    var ordering by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val local by produceState(emptyMap<String, LocalSubscription>(), subscriptions, active, refresh, interfaces) {
        if (interfaces) value = configVm.localSubscriptions(subscriptions.map { it.url })
    }
    val sites = remember(sources, query, vm.siteRevision.intValue) { vm.filterResourceSites(sources, query) }
    val configs = remember(subscriptions, query, group) {
        subscriptions.filter { (group == null || it in group) && (it.name.contains(query, true) || it.url.contains(query, true)) }
    }
    LaunchedEffect(interfaces, configs, refresh) {
        if (interfaces) configVm.ensureSourceStats(configs.map { it.url }, force = refresh > 0)
    }
    if (ordering) {
        val entries = remember { configVm.vodOrderSnapshot(configs) }
        SubscriptionOrderSheet(entries, subscriptions.getOrNull(active)?.url.orEmpty(),
            { url -> subscriptionIcon(url, stats, local) }, { ordering = false }) {
            configVm.saveOrder(SubscribeMode.Vod, it)
            vm.refreshSubscribes()
            ordering = false
        }
    }
    editing?.let { site ->
        var name by remember(site) { mutableStateOf(site.name.orEmpty()) }
        var deleting by remember(site) { mutableStateOf(false) }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        AlertDialog(onDismissRequest = { editing = null },
            title = { Text(if (deleting) "删除站点？" else "编辑站点名称") },
            text = {
                if (deleting) Text("从当前接口的本机列表删除「${site.name}」，不会修改远端订阅。")
                else OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("站点名称") })
            },
            dismissButton = {
                if (!deleting) TextButton(onClick = { deleting = true }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = { editing = null }) { Text("取消") }
            },
            confirmButton = {
                TextButton(enabled = deleting || name.isNotBlank(), onClick = {
                    if (vm.editSite(site, if (deleting) null else name.trim())) {
                        query = ""
                        editing = null
                    } else android.widget.Toast.makeText(ctx, "无法保存，请至少保留一个可用站点", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text(if (deleting) "确认删除" else "保存") }
            })
    }
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 500
    val list = rememberLazyGridState()
    LaunchedEffect(interfaces, query, current?.key, active, sites.size, configs.size) {
        val index = if (interfaces) configs.indexOfFirst { it == subscriptions.getOrNull(active) }
            else sites.indexOfFirst { it.key == current?.key }
        list.scrollToItem(index.coerceAtLeast(0))
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetMaxWidth = 640.dp,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = false, dragHandle = null) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(if(compact) 1f else .84f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(if(compact) 4.dp else 10.dp)) {
            Row(Modifier.fillMaxWidth().padding(top=8.dp), verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(groupTitle ?: "资源切换", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines=1, overflow=TextOverflow.Ellipsis)
                if (cat) TextButton(onClick = onCat) { Text("猫源配置") }
                TextButton(onClick = onManage) { Text("管理") }
                IconButton(onClick=onDismiss){ Text("×",style=MaterialTheme.typography.headlineSmall) }
            }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                listOf("站点", "接口", "Emby").forEachIndexed { index, label ->
                    val selected = index == (if (interfaces) 1 else 0)
                    Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(24.dp))
                        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable {
                            when (index) {
                                2 -> showEmby = true
                                else -> { interfaces = index == 1; query = "" }
                            }
                        }, contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelLarge,
                            color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                leadingIcon = if (interfaces && configs.size > 1) ({
                    IconButton(onClick = { ordering = true }) {
                        Icon(androidx.compose.ui.res.painterResource(com.github.avbox.osc.R.drawable.ic_episode_reverse),
                            androidx.compose.ui.res.stringResource(com.github.avbox.osc.R.string.subscription_sort))
                    }
                }) else null,
                placeholder = { Text(if (interfaces) "搜索接口名称或地址" else "搜索站点名称或地址") },
                trailingIcon = if (interfaces || sites.any { it.passiveProbeUrl() != null }) ({
                    TextButton(onClick = {
                        refresh++
                        if (interfaces) vm.refreshSubscribes()
                    }) { Text("刷新") }
                }) else null,
                shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth())
            if (!compact) Text((subscriptions.getOrNull(active)?.displayTitle() ?: "当前接口") + " · " +
                (if (interfaces) "${configs.size} 个接口" else "${sites.size} 个站点"),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            LazyVerticalGrid(columns = GridCells.Fixed(if(interfaces) 1 else 2),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                state = list, modifier = Modifier.weight(1f).fillMaxWidth()
                .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow),
                contentPadding = PaddingValues(8.dp)) {
                if (interfaces) itemsIndexed(configs) { _, sub ->
                    val result = stats[sub.url]
                    val latency = when {
                        sub.url in pending -> "测速中"
                        result?.success == true -> "${result.latencyMs} ms"
                        result != null -> "未测通"
                        else -> ""
                    }
                    ResourceRow(sub.displayTitle(), sub == subscriptions.getOrNull(active), latency,
                        subscriptionIcon(sub.url, stats, local), edit = {
                            onDismiss()
                            com.github.avbox.osc.ui.ConfigManageActivity.editSubscription(context, sub.url)
                        }, small = false) {
                        if (sub != subscriptions.getOrNull(active) && !vm.isSubscribeDisabled(sub)) { vm.switchSubscribe(sub); onDismiss() }
                    }
                } else itemsIndexed(sites) { _, site ->
                    val probeUrl = site.passiveProbeUrl()
                    if (probeUrl != null) {
                        LaunchedEffect(site, probeUrl, sources, active, refresh) {
                            if (site !in timings) {
                                val result = vm.siteLatency(probeUrl)
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                timings[site] = result
                            }
                        }
                    }
                    val latency = if (probeUrl == null) "" else timings[site] ?: "测速中"
                    ResourceRow(site.name ?: site.key.orEmpty(), site.key == current?.key,
                        latency, site.icon, { editing = site }) {
                        if (site.key != current?.key) vm.switchSource(site)
                        onDismiss()
                    }
                }
                if ((interfaces && configs.isEmpty()) || (!interfaces && sites.isEmpty())) item {
                    Text("没有匹配的资源", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun ResourceRow(name: String, selected: Boolean, latency: String, icon: String?, edit: (() -> Unit)? = null, small: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(14.dp))
        .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
        .combinedClickable(onClick = onClick, onLongClick = edit).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SourceAvatar(name, icon, small = small)
        Column(Modifier.weight(1f)) {
        Text(name, style = MaterialTheme.typography.bodyMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
        val ms = latency.substringBefore(" ").toLongOrNull()
        if (latency.isNotEmpty()) Text(latency, style = MaterialTheme.typography.labelSmall, color = when {
            selected -> MaterialTheme.colorScheme.onPrimary
            ms == null -> MaterialTheme.colorScheme.onSurfaceVariant
            ms < 500 -> androidx.compose.ui.graphics.Color(0xFF258548)
            ms < 1500 -> androidx.compose.ui.graphics.Color(0xFF9A7400)
            else -> MaterialTheme.colorScheme.error
        })
        }
        if (selected) Text("✓", color = MaterialTheme.colorScheme.onPrimary)
    }
}
