import SwiftUI
import CatTVCore
import UniformTypeIdentifiers
@main
@MainActor
struct CatTVApp: App {
    @UIApplicationDelegateAdaptor(PlayerAppDelegate.self) private var appDelegate
    @StateObject private var library: LibraryModel
    @StateObject private var userLibrary = UserLibrary()
    @StateObject private var playback: PlaybackModel

    init() {
        let catalog = CatalogRepository(localPython: LocalPythonRuntime.shared)
        _library = StateObject(wrappedValue: LibraryModel(catalog: catalog))
        _playback = StateObject(wrappedValue: PlaybackModel(resolver: PlaybackResolver(repository: catalog)))
    }

    @StateObject private var badges = BadgeStore()
    @StateObject private var chrome = NavigationChrome()
    var body: some Scene {
        WindowGroup {
            RootView().environmentObject(library).environmentObject(userLibrary).environmentObject(playback).environmentObject(badges).environmentObject(chrome)
                .onReceive(badges.$failure) { if let message = $0 { library.error = message } }
                .onReceive(userLibrary.$failure) { if let message = $0 { library.error = message } }
                .background {
                    if let page = playback.sniffer {
                        WebSnifferHost(sniffer: page).id(ObjectIdentifier(page)).frame(width: 1, height: 1)
                            .opacity(0.001).allowsHitTesting(false).accessibilityHidden(true)
                    }
                }
                .background { LocalPythonHost(runtime: .shared) }
                .onReceive(playback.$failure) { if let message = $0 { library.error = message } }
                .alert("提示", isPresented: Binding(get: { library.error != nil }, set: { if !$0 { library.error = nil } })) {
                    Button("确定") { library.error = nil }
                } message: { Text(library.error ?? "") }
        }
    }
}
private struct SourcePicker: View {
    @EnvironmentObject private var library: LibraryModel
    let sites: [SourceSite]
    let current: String?
    let updatingCatPaw: Bool
    let inspect: (SourceSite) -> Void
    let select: (SourceSite) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    private enum Scope: Hashable { case focused, local, all }
    @State private var chosenScope: Scope?
    @State private var onlyReturned = false
    @StateObject private var check = SourceCheck()
    @State private var browsing: SourceSite?

    static func status(_ site: SourceSite, updatingCatPaw: Bool, origin: URL?) -> String {
        if site.isCompanion { return site.canLoadCatalog ? "安卓助手" : "待配对" }
        if let platform = site.platform { return platform.rawValue }
        if site.drivePanel == .configuration { return "站源配置" }
        if site.isPythonSource {
            if site.isPythonCatalog { return site.executionMode }
            return site.pythonScriptURL(origin: origin) == nil ? "PY · 需兼容接口" : "PY · 待读取"
        }
        if let action = site.localAction { return action.rawValue }
        if updatingCatPaw && site.isCatPawCandidate { return "正在读取猫源…" }
        if site.publicCSPHome != nil { return "网页入口" }
        if site.isIndexSource && site.canLoadCatalog { return "片单 · 按片名查找" }
        if site.isCatPawModule && !site.canLoadCatalog { return "猫源 · 需接口" }
        if site.isDirectoryFeed { return "猫源 · 直连选集" }
        if site.isCatPawServer { return "猫爪服务" }
        if site.isCatPawDirectory { return site.catPawHasEpisodes ? "猫源 · 选集" : "猫源 · 网盘" }
        if site.isHuBan { return site.huBanHome == nil ? "需主页地址" : "网盘目录" }
        if site.isWidgetFeed { return "模块片单" }
        if site.htmlRuleSource && site.canLoadCatalog { return "网页规则" }
        if site.isDouban { return "豆瓣榜单" }
        if site.biliCategories != nil { return "哔哩分类" }
        return site.canLoadCatalog ? "直连" : "待适配"
    }

    private var scope: Scope {
        if !library.focusedSources { return chosenScope == .local ? .local : .all }
        return chosenScope ?? (library.usesCatPaw ? .all : .focused)
    }

    private var visibleSites: [SourceSite] {
        let shown = sites.filter { !$0.isHidden || $0.key == current }
        switch scope {
        case .all: return shown
        case .local: return shown.filter {
            !$0.isCompanion && ($0.canLoadCatalog || $0.nativePlugin || $0.localAction != nil || $0.publicCSPHome != nil)
        }
        case .focused: return shown.filter(\.isFocusedSource)
        }
    }

    private var matches: [SourceSite] {
        let word = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return visibleSites.filter { site in
            if onlyReturned && site.drivePanel == nil && check.results[site.key]?.returnedItems != true { return false }
            return word.isEmpty || site.name.localizedCaseInsensitiveContains(word)
                || site.key.localizedCaseInsensitiveContains(word) || status(site).localizedCaseInsensitiveContains(word)
        }
    }

    private func status(_ site: SourceSite) -> String {
        Self.status(site, updatingCatPaw: updatingCatPaw, origin: library.collection.active?.origin)
    }

    var body: some View {
        NavigationStack {
            List {
                NavigationLink {
                    DriveCenter(panel: .configuration)
                } label: {
                    HStack {
                        Label("本机网盘设置", systemImage: "slider.horizontal.3")
                    }
                }.accessibilityIdentifier("local-drive-settings")
                LibraryShortcuts()
                if scope != .focused && !library.cspSources.isEmpty {
                    NavigationLink("CSP 站点") { CSPCenter() }.accessibilityIdentifier("source-csp-center")
                }
                if library.focusedSources || sites.contains(where: { $0.nativePlugin || $0.localAction != nil }) {
                    Picker("显示范围", selection: Binding(get: { scope }, set: { chosenScope = $0 })) {
                        if library.focusedSources { Text(library.focusName).tag(Scope.focused) }
                        Text("无需助手").tag(Scope.local)
                        Text("全部站点").tag(Scope.all)
                    }.pickerStyle(.segmented)
                }
                if visibleSites.contains(where: { $0.drivePanel == nil && ($0.canLoadCatalog || $0.nativePlugin) }) {
                    SourceCheckBar(sites: visibleSites.filter { $0.drivePanel == nil }, check: check, onlyReturned: $onlyReturned)
                }
                if updatingCatPaw { ProgressView("正在读取猫源目录") }
                if matches.isEmpty && !updatingCatPaw {
                    Text("没有匹配的影视源").foregroundStyle(.secondary)
                }
                ForEach(matches) { site in
                    Button {
                        if site.drivePanel != nil { inspect(site); dismiss() }
                        else if site.publicCSPHome != nil { browsing = site }
                        else { select(site); dismiss() }
                    } label: {
                        HStack {
                            Text(site.name).foregroundStyle(.primary)
                            Spacer()
                            VStack(alignment: .trailing, spacing: 3) {
                                Text(status(site)).font(.caption).foregroundStyle(.secondary)
                                if let result = check.results[site.key] {
                                    Text(result.label).font(.caption2)
                                        .foregroundStyle(result.returnedItems ? Color.accentColor : Color.secondary)
                                }
                            }
                            if site.key == current { Image(systemName: "checkmark").foregroundStyle(Color.accentColor) }
                        }.contentShape(Rectangle())
                    }.buttonStyle(.plain).accessibilityIdentifier("source-row-\(site.key)")
                        .disabled(updatingCatPaw && site.drivePanel == nil && site.isCatPawCandidate)
                        .contextMenu {
                            if site.cspBrowseHome != nil {
                                Button("在应用内打开网页") { browsing = site }
                                Button("站点信息") { inspect(site); dismiss() }
                            }
                            if site.isHuBan {
                                Button("虎斑网页入口") { inspect(site); dismiss() }
                            }
                        }
                }
            }
            .navigationTitle("影视源（\(visibleSites.count)）").navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "搜索影视源")
            .onChange(of: scope) { _ in check.cancel(); onlyReturned = false }
            .toolbar { Button("关闭") { dismiss() }.accessibilityIdentifier("source-close") }
            .sheet(item: $browsing) { site in
                if let url = site.cspBrowseHome {
                    NavigationStack {
                        CSPWebsite(home: url, title: site.name)
                            .toolbar { Button("关闭") { browsing = nil } }
                    }
                }
            }
            .onDisappear { check.cancel() }
        }
    }
}

struct RootView: View {
    @AppStorage("CatTV.layout") private var mode = "auto"
    @AppStorage("CatTV.homeColumns") private var posters = 0
    @EnvironmentObject var library: LibraryModel
    @EnvironmentObject var chrome: NavigationChrome
    @State private var selectedTab = 0
    @State private var brandSearch = false
    @State private var search = ""
    @State private var showFilters = false
    @State private var showSearch = false
    @State private var showLive = false
    @State private var showSources = false
    @State private var libraryShortcut: LibraryShortcut?
    @State private var pendingSite: SourceSite?
    @State private var configureSite: SourceSite?
    @State private var manageAfterPicker = false
    @AppStorage("CatTV.immersivePosters") private var immersive = true
    @AppStorage("CatTV.heroCount") private var heroCount = 7
    @State private var backdrop: UIImage?
    @State private var heroAtTop = true
    private var spotlightVideos: [Video] {
        guard immersive, library.showingHome else { return [] }
        return Array(library.videos.lazy.filter { !$0.poster.isEmpty }.prefix(max(1, min(10, heroCount))))
    }
    var body: some View {
        GeometryReader { proxy in
            tabs(WindowLayout(width: proxy.size.width, height: proxy.size.height, mode: mode, posters: posters), width: proxy.size.width, height: proxy.size.height + proxy.safeAreaInsets.top + proxy.safeAreaInsets.bottom)
        }
    }
    private func tabs(_ layout: WindowLayout, width: CGFloat, height: CGFloat) -> some View {
        let slides = spotlightVideos
        let slideIDs = [library.site?.key ?? "", library.site?.api ?? ""] + slides.flatMap { [$0.id, $0.poster] }
        let featured = !slides.isEmpty
        let heroHeight: CGFloat = layout.tablet ? min(530, height * 0.48) : min(560, max(360, height * 0.68))
        return ZStack {
            if selectedTab == 0 {
            NavigationStack {
                ScrollView {
                    VStack(spacing: 12) {
                        if featured {
                            HomeSpotlight(videos: slides, source: library.site, layout: layout, height: heroHeight, backdrop: $backdrop, atTop: $heroAtTop)
                                .id(slideIDs)
                                .mask(LinearGradient(stops: [.init(color: .white, location: 0.92), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom))
                            HomeCategories(inset: layout.inset)
                        } else if !immersive && library.showingHome && library.videos.contains(where: { !$0.poster.isEmpty }) {
                            Button { immersive = true } label: {
                                Label("开启沉浸式海报", systemImage: "rectangle.expand.vertical")
                            }.buttonStyle(.bordered).accessibilityIdentifier("enable-immersive")
                        }
                        if library.showingHome {
                            HomeRecentHistory(cardWidth: layout.tablet ? 200 : min(200, max(128, width * 0.36)))
                        }
                        if let platform = library.site?.platform {
                            Text(platform == .series ? "哔哩影视 · 支持应用内选集" : platform.rawValue + " · 官方页面播放").font(.footnote).foregroundStyle(.secondary)
                        }
                        if library.site?.biliCategories != nil, !library.busy, library.videos.isEmpty,
                           let word = library.query.category ?? library.categories.first?.id,
                           let url = BiliCatalog.search(word, web: true) {
                            PlatformButton(url: url) { Label("应用内查看官方搜索结果", systemImage: "magnifyingglass") }
                        }
                        if library.busy { ProgressView().padding() }
                        if library.configuration == nil {
                            Button("前往配置中心导入影视源") { selectedTab = 3 }.padding(24)
                        } else if library.configuration?.sites.isEmpty == true {
                            Text("当前配置为直播源，请打开直播").foregroundStyle(.secondary).padding(24)
                        } else if library.site == nil && library.busy {
                            Text("正在自动检测同源点播接口…").foregroundStyle(.secondary)
                        } else if library.site == nil && library.configuration?.sites.first?.isCompanion == true {
                            Text("安卓插件助手未连接，请在同一 Wi-Fi 下重新扫码。").foregroundStyle(.secondary).padding()
                            Button("打开配置中心") { selectedTab = 3 }
                        } else if library.site == nil {
                            Text("配置已保存，暂未找到可直接加载的点播接口。点选站点查看插件类型和可用地址。").foregroundStyle(.secondary).padding(.horizontal, 24)
                            ForEach(library.configuration?.sites ?? []) { site in
                                Button { library.select(site) } label: {
                                    HStack {
                                        Text(site.name).lineLimit(1)
                                        Spacer()
                                        Text(site.pluginKind).foregroundStyle(.secondary)
                                        Image(systemName: "chevron.right")
                                    }.padding(14).background(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
                                }.buttonStyle(.plain).padding(.horizontal, 16).accessibilityIdentifier("plugin-site-\(site.key)")
                            }
                            Button("打开配置中心") { selectedTab = 3 }
                        } else if let message = library.catalogFailure {
                            Text(message).foregroundStyle(.secondary).padding(.horizontal)
                            Button("重新加载") { library.load(category: library.query.category, search: library.query.search) }
                        } else if !library.busy && library.videos.isEmpty {
                            Text("暂无内容，请切换分类或影视源").foregroundStyle(.secondary).padding(24)
                        }
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12, alignment: .top), count: layout.columns), spacing: 16) {
                            ForEach(library.videos) { video in
                                CatalogTile(video: video, source: library.site)
                                    .onAppear { library.prefetchIfNeeded(visibleID: video.id) }
                            }
                        }.padding(.horizontal, layout.inset)
                        if library.canLoadMore { Button("加载更多") { library.loadMore() }.disabled(library.busy).padding() }
                        Color.clear.frame(height: 100)
                    }
                }
                .coordinateSpace(name: "home-scroll")
                .safeAreaInset(edge: .top, spacing: 0) {
                    if !featured { standardCategories }
                }
                .ignoresSafeArea(.container, edges: featured ? .top : [])
                .overlay(alignment: .top) {
                    if featured {
                        HStack {
                            sourceSelector
                            Spacer()
                            searchButton.frame(width: 42, height: 42).background { CatGlassSurface(shape: Circle()) }
                        }.padding(.horizontal, layout.inset).padding(.vertical, 4)
                            .background {
                                if !heroAtTop { Rectangle().fill(.ultraThinMaterial).ignoresSafeArea(edges: .top) }
                            }
                            .foregroundStyle(.white)
                    }
                }
                .background {
                    if featured { Color.black.ignoresSafeArea() }
                    if featured, let backdrop {
                        GeometryReader { geo in
                            Image(uiImage: backdrop).resizable().scaledToFill()
                                .frame(width: geo.size.width, height: geo.size.height)
                                .clipped().blur(radius: 55).scaleEffect(1.2)
                                .overlay(Color.black.opacity(0.52))
                                .mask(LinearGradient(colors: [.white, .white, .clear], startPoint: .top, endPoint: .bottom))
                        }.ignoresSafeArea().allowsHitTesting(false)
                    }
                }
                .environment(\.colorScheme, featured ? .dark : systemScheme)
                .toolbar(featured ? .hidden : .visible, for: .navigationBar)
                .preferredColorScheme(featured && !chrome.detailVisible ? .dark : nil)
                .tint(featured ? Color.white : Color.accentColor)
                .onChange(of: featured) { if !$0 { backdrop = nil; heroAtTop = true } }
                .sheet(isPresented: $showFilters) {
                    NavigationStack {
                        ScrollView { filterOptions.padding(.vertical) }
                            .navigationTitle("筛选").navigationBarTitleDisplayMode(.inline)
                            .toolbar { Button("完成") { showFilters = false } }
                    }.presentationDetents([.medium, .large])
                }.navigationTitle("").navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        if !featured {
                            ToolbarItem(placement: .navigationBarLeading) { sourceSelector }
                            ToolbarItem(placement: .navigationBarTrailing) { searchButton }
                        }
                    }
                    .refreshable { library.load() }
                    .task { if !library.busy && library.videos.isEmpty && library.catalogFailure == nil { library.load() } }
            }
            } else if selectedTab == 1 {
                NavigationStack { StudioCatalogView(searching: $brandSearch) }
            } else if selectedTab == 2 {
                NavigationStack { RecordsHub() }
            } else {
                NavigationStack { ConfigurationView(showHome: { selectedTab = 0 }) }
            }
        }.overlay(alignment: .bottom) {
            if !chrome.detailVisible {
                HStack(spacing: 12) {
                    if layout.navigationWidth != nil { Color.clear.frame(width: 64, height: 64).allowsHitTesting(false) }
                    FloatingNavigation(selection: $selectedTab) { showLive = true }
                        .frame(maxWidth: layout.navigationWidth.map { CGFloat($0) })
                    Button {
                        if selectedTab == 1 { brandSearch.toggle() }
                        else { search = ""; showSearch = true }
                    } label: {
                        Image(systemName: "magnifyingglass").font(.system(size: 22, weight: .medium))
                            .frame(width: width < 350 ? 48 : 64, height: width < 350 ? 48 : 64)
                            .background { CatGlassSurface(shape: Circle()) }
                    }.buttonStyle(.plain).accessibilityLabel(selectedTab == 1 ? "搜索厂牌" : "全局搜索").accessibilityIdentifier("nav-search")
                }.padding(.horizontal, 12).padding(.bottom, 12)
            }
        }.sheet(isPresented: $showLive) { LiveView() }
        .sheet(isPresented: $showSearch) { GlobalSearchView(initialQuery: search, sites: library.searchSites) }
        .sheet(item: $libraryShortcut) { LibraryShortcutView(item: $0) }
        .sheet(isPresented: $showSources, onDismiss: {
            if manageAfterPicker { manageAfterPicker = false; selectedTab = 3 }
            else if let inspected = configureSite { configureSite = nil; library.pluginToInspect = inspected }
            else if let selected = pendingSite { pendingSite = nil; library.select(selected) }
        }) {
            if library.showsCatPawSettings || library.usesCatPaw {
                CatPawResourceSwitch(manage: { manageAfterPicker = true }, inspect: { configureSite = $0 },
                                     select: { pendingSite = $0 }) {
                    SourcePicker.status($0, updatingCatPaw: library.updatingCatPaw, origin: library.collection.active?.origin)
                }
            } else {
                SourcePicker(sites: library.configuration?.sites ?? [], current: library.site?.key,
                             updatingCatPaw: library.updatingCatPaw, inspect: { configureSite = $0 }) { pendingSite = $0 }
            }
        }
        .sheet(item: $library.pluginToInspect) { site in
            if let panel = site.drivePanel {
                NavigationStack {
                    Group {
                        if panel == .configuration && library.showsCatPawSettings {
                            CatPawSettingsDestination()
                        } else { DriveCenter(panel: panel) }
                    }.toolbar { Button("关闭") { library.pluginToInspect = nil } }
                }
            } else if let action = site.localAction {
                LocalSourceView(site: site, action: action)
            } else {
                PluginSourceView(site: site) { selectedTab = 3 }
            }
        }
    }
    @Environment(\.colorScheme) private var systemScheme
    private var searchButton: some View {
        Button { search = ""; showSearch = true } label: {
            Image(systemName: "magnifyingglass").font(.system(size: 20)).frame(width: 42, height: 42).contentShape(Circle())
        }.accessibilityLabel("搜索")
    }
    private var standardCategories: some View {
        VStack(spacing: 0) {
            Divider()
            HStack(spacing: 0) {
                categoryTabs
                if let id = library.query.category, !(library.filters[id] ?? []).isEmpty {
                    Button { showFilters = true } label: {
                        Image(systemName: "line.3.horizontal.decrease").frame(width: 44, height: 44)
                    }.accessibilityLabel("筛选")
                }
            }
            Divider()
        }.background(Color(uiColor: .systemBackground))
    }
    private var categoryTabs: some View {
        ScrollView(.horizontal, showsIndicators: false) {
                            HStack {
                                Button("首页") { library.load() }.buttonStyle(HomeCategoryStyle(selected: library.showingHome))
                                ForEach(library.categories) { category in
                                    Button(category.name) { library.load(category: category.id) }.buttonStyle(HomeCategoryStyle(selected: !library.showingHome && library.query.category == category.id))
                                }
                            }.padding(.horizontal, 16)
                        }
    }
    @ViewBuilder private var filterOptions: some View {
        if let category = library.query.category {
                            ForEach(library.filters[category] ?? []) { filter in
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack { Text(filter.name); ForEach(filter.value) { option in
                                        Button(option.n) { library.selectFilter(key: filter.key, value: option.v) }
                                            .buttonStyle(.bordered).tint(library.query.filters[filter.key] == option.v ? .accentColor : .secondary)
                                    } }.padding(.horizontal, 16)
                                }
                            }
                        }
    }
    private var sourceSelector: some View {
        Group {
            if let configuration = library.configuration, !configuration.sites.isEmpty {
                Button { showSources = true } label: {
                    sourceLabel(library.site?.isDouban == true ? "豆瓣榜单" : (library.site?.name ?? "选择影视源"))
                }.accessibilityIdentifier("source-picker")
            } else {
                Menu {
                    Button("配置中心") { selectedTab = 3 }
                    Button("本机网盘设置") { libraryShortcut = .settings }
                    Button("我的网盘") { libraryShortcut = .cloud }
                    Button("添加 Emby") { libraryShortcut = .emby }
                } label: { sourceLabel("配置中心") }.accessibilityIdentifier("source-picker")
            }
        }
    }
    private func sourceLabel(_ name: String) -> some View {
        HStack(spacing: 0) {
            if let logo = UIImage(named: "cattv_logo_clear.webp") {
                Image(uiImage: logo).resizable().renderingMode(.original).scaledToFit()
                    .frame(width: 26, height: 26).padding(.trailing, 6).accessibilityHidden(true)
            }
            Text(name).font(.system(size: 14, weight: .medium)).lineLimit(1)
            Image(systemName: "chevron.down").font(.system(size: 9, weight: .semibold)).padding(.leading, 7)
        }.padding(.horizontal, 10).padding(.vertical, 6).background { CatGlassSurface(shape: Capsule()) }.foregroundStyle(.primary)
    }
}
struct ConfigurationView: View {
    let showHome: () -> Void
    init(showHome: @escaping () -> Void) { self.showHome = showHome }
    @State private var openingAlternative: SourceSite?
    @AppStorage("CatTV.immersivePosters") private var immersive = true
    @AppStorage("CatTV.heroCount") private var heroCount = 7
    @AppStorage("CatTV.heroRotate") private var heroRotate = true
    @AppStorage("CatTV.homeHistoryVisible") private var homeHistoryVisible = true
    @AppStorage("CatTV.layout") private var mode = "auto"
    @AppStorage("CatTV.homeColumns") private var posters = 0
    @AppStorage("CatTV.epgURL") private var epgURL = ""
    @EnvironmentObject var library: LibraryModel
    @EnvironmentObject var playback: PlaybackModel
    @State private var editor: ConfigurationDocument?
    @State private var showEditor = false
    @State private var showScanner = false
    @State private var showQRCode = false
    @State private var showFileImporter = false
    @State private var pendingImport: URL?
    @FocusState private var addressFocused: Bool
    var body: some View {
        Form {
            Section("配置中心") {
                TextField("配置地址", text: $library.configurationURL).focused($addressFocused).keyboardType(.URL)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                Button("导入配置") { addressFocused = false; Task { await library.importConfiguration(reviewLocal: true) } }.disabled(library.importing)
                if library.importing { ProgressView(openingAlternative == nil ? "正在识别接口" : "正在验证已保存的猫源") }
                if let message = library.importMessage {
                    Text(message).font(.footnote).foregroundStyle(.secondary).accessibilityIdentifier("import-status")
                }
                if let option = library.pythonAlternative {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("当前订阅另有同模块猫源，内容可能不同。").font(.footnote).foregroundStyle(.secondary)
                        Button("验证并打开猫源「\(option.name)」") { openingAlternative = option }
                            .disabled(library.importing || library.updatingCatPaw)
                            .accessibilityIdentifier("open-python-alternative")
                    }
                }
                if library.updatingCatPaw {
                    ProgressView("正在读取猫源目录")
                } else if let message = library.catPawStatus {
                    Text(message).font(.footnote).foregroundStyle(.secondary)
                    Button("更新猫源目录") { library.refreshCatPaw() }.disabled(library.importing)
                }
                ForEach(library.subscriptionChoices) { choice in
                    Button {
                        library.configurationURL = choice.url.absoluteString
                        Task { await library.importConfiguration() }
                    } label: {
                        VStack(alignment: .leading) {
                            Text(choice.name)
                            Text(choice.url.host ?? "").font(.caption).foregroundStyle(.secondary)
                        }
                    }.accessibilityLabel(choice.name)
                }
                Button("手动新增") { editor = nil; showEditor = true }
                Button {
                    addressFocused = false
                    showFileImporter = true
                } label: {
                    HStack {
                        Text("导入配置文件")
                        Spacer()
                        Text("JSON / PY（2 MB）").font(.caption).foregroundStyle(.secondary)
                    }
                }.disabled(library.importing)
                Button("扫描二维码") { showScanner = true }
                if library.showsCatPawSettings {
                    NavigationLink { CatPawSettingsDestination() } label: {
                        Label("猫源配置", systemImage: "slider.horizontal.3")
                    }.accessibilityIdentifier("settings-catpaw")
                }
                NavigationLink { DriveCenter(panel: .configuration) } label: {
                    Label("网盘授权与我的文件", systemImage: "icloud")
                }.accessibilityIdentifier("configuration-drive-center")
                if library.collection.active?.origin != nil { Button("配置二维码") { showQRCode = true } }
            }
            Section("已保存配置") {
                ForEach(library.collection.documents) { document in
                    HStack {
                        Button(document.name) { library.activate(document.id) }
                        if document.id == library.collection.activeID { Image(systemName: "checkmark").accessibilityLabel("当前配置").accessibilityIdentifier("active-configuration") }
                        Spacer()
                        if (try? document.configuration().sites.first?.isCompanion) == true {
                            Text("扫码更新").font(.caption).foregroundStyle(.secondary)
                        } else if document.localPython != nil {
                            Text("本地 PY").font(.caption).foregroundStyle(.secondary)
                        } else { Button("编辑") { editor = document; showEditor = true } }
                    }.swipeActions { Button("删除", role: .destructive) { library.removeConfiguration(document.id) } }
                }
            }
            Section("安卓插件助手") {
                if !library.cspSources.isEmpty {
                    NavigationLink("CSP 站点") { CSPCenter() }.accessibilityIdentifier("csp-center")
                }
                Button("扫描配对码") { addressFocused = false; showScanner = true }.disabled(library.importing)
                if library.companionProfile != nil {
                    if library.pairedCount > 0 {
                        Text("已在原配置中连接 \(library.pairedCount) 个插件站点").font(.footnote)
                    }
                    Button("断开助手", role: .destructive) { playback.stop(); library.disconnectCompanion() }
                }
                Text("在同一 Wi-Fi 下，用 CatTV 连接助手打开相同的可信配置，再扫码。逐站核对标识和名称，接入匹配的缺少插件站点。退出应用后需重新配对。请勿分享配对码。")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Section("AirPlay") {
                Toggle("允许局域网媒体代理", isOn: Binding(get: { playback.allowLANProxy }, set: { playback.setLANProxy($0) }))
                Text("用于让同一网络的 AirPlay 设备访问需请求头的媒体。开启后重新播放生效；关闭会停止当前局域网代理播放。").font(.caption).foregroundStyle(.secondary)
            }
            Section("偏好设置") {
                KernelPicker()
                NavigationLink("播放与手势") { PlayerPreferences() }
                NavigationLink("播放诊断") { PlaybackDiagnostics() }
                Picker("界面布局", selection: $mode) {
                    Text("自动适配").tag("auto")
                    Text("手机模式").tag("phone")
                    Text("平板模式").tag("tablet")
                }
                Toggle("首页历史观看", isOn: $homeHistoryVisible)
                Toggle("沉浸式海报", isOn: $immersive)
                if immersive {
                    Toggle("自动轮播", isOn: $heroRotate)
                    Picker("轮播张数", selection: $heroCount) {
                        ForEach([5, 7, 10], id: \.self) { count in Text("\(count) 张").tag(count) }
                    }
                }
                Picker("首页海报列数", selection: $posters) {
                    Text("自动适配").tag(0)
                    ForEach(2...6, id: \.self) { Text("每排 \($0) 张").tag($0) }
                }
                TextField("节目单地址", text: $epgURL).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                LibraryShortcuts()
                NavigationLink("TMDB 匹配") { TMDBSettings() }
                NavigationLink("媒体徽章") { BadgeSettingsView() }
                NavigationLink("缓存管理") { CacheSettingsView() }
                NavigationLink("关于 CatTV") { AboutView() }
            }
            Section("影视源") {
                ForEach(library.configuration?.sites ?? []) { site in
                    Button { library.select(site) } label: {
                        HStack { Text(site.name); Spacer(); if site.id == library.site?.id { Image(systemName: "checkmark") } }
                    }
                }
            }
            Color.clear.frame(height: 100).listRowBackground(Color.clear).listRowSeparator(.hidden)
        }.navigationTitle("设置").navigationBarTitleDisplayMode(.inline)
            .task(id: openingAlternative?.key) {
                guard let candidate = openingAlternative else { return }
                defer { openingAlternative = nil }
                do {
                    try await library.openPythonAlternative(candidate)
                    showHome()
                } catch is CancellationError {
                } catch {
                    if !Task.isCancelled {
                        library.error = (error as? SourceError)?.localizedDescription ?? "猫源首页请求失败，原配置已保留。"
                    }
                }
            }
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    NavigationLink { AboutView() } label: {
                        Text("Build " + (Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? ""))
                            .font(.footnote.weight(.medium))
                    }.accessibilityIdentifier("app-build")
                }
            }
            .sheet(isPresented: $showFileImporter, onDismiss: {
                // Present the trust sheet only after Files has finished dismissing.
                guard let url = pendingImport else { return }
                pendingImport = nil
                Task { await library.importFile(url, reviewLocal: true) }
            }) {
                ConfigurationFilePicker(presented: $showFileImporter) { pendingImport = $0 }
            }
            .sheet(isPresented: $showEditor) { ConfigurationEditor(document: editor) }
            .sheet(item: $library.pythonReview) { review in
                LocalPythonReviewSheet(review: review) {
                    if ConfigurationImport.recognizesPythonText(library.configurationURL) { library.configurationURL = "" }
                    library.pythonReview = nil
                }
            }
            .sheet(isPresented: $showScanner) {
                QRScannerSheet { code in
                    library.configurationURL = code
                    if ConfigurationImport.clean(code).hasPrefix("cattv-pair://") {
                        Task { await library.importConfiguration() }
                    }
                }
            }
            .sheet(isPresented: $showQRCode) { ConfigurationQRCode(text: library.collection.active?.origin?.absoluteString ?? "") }
    }
}
struct VideoDetails: View {
    let summary: Video
    let source: SourceSite?
    var chooser: FilmSources? = nil
    var matched = false
    @EnvironmentObject var userLibrary: UserLibrary
    @EnvironmentObject var library: LibraryModel
    @EnvironmentObject var playback: PlaybackModel
    @StateObject private var widgetArtwork = PosterModel()
    @State private var biliDetailFailed = false
    @State private var resolvedShare: DrivePresentation?
    private func presentResolvedShare() {
        if !expanded, let share = playback.takeDrives(for: navigationID) { resolvedShare = share }
    }
    @State private var loadedVideo: Video?
    @StateObject private var info = MediaInformation()
    @AppStorage("CatTV.tmdbRevision") private var revision = 0
    @AppStorage("CatTV.episodeDescending") private var descending = false
    private var detailSource: SourceSite? {
        if let active = playback.currentFeature, active.owner == navigationID { return active.site }
        return source
    }
    private var video: Video? {
        if let active = playback.currentFeature, active.owner == navigationID { return active.video }
        if chooser != nil && !matched && source?.isDouban == true { return chooser?.routes.metadata }
        return loadedVideo
    }
    @State private var lineIndex = 0
    @State private var selectedParser: ParserEndpoint?
    @State private var expanded = false
    @State private var showMediaTracks = false
    @EnvironmentObject var chrome: NavigationChrome
    @State private var navigationID = UUID()
    @AppStorage("CatTV.layout") private var mode = "auto"
    @ViewBuilder private func playerPane(height: CGFloat) -> some View {
        let source = detailSource
        let folders = (video ?? summary).cloudShares
        if (chooser != nil || !folders.isEmpty || source?.isHuBan == true) && playback.activeLineID == nil && playback.embeddedURL == nil {
            Color.black.frame(height: height)
                .overlay {
                    if let image = widgetArtwork.image {
                        Image(uiImage: image).resizable().scaledToFill().blur(radius: 20).opacity(0.55)
                        Image(uiImage: image).resizable().scaledToFit()
                    } else {
                        Image(systemName: "film").font(.largeTitle).foregroundStyle(.white)
                    }
                }.clipShape(RoundedRectangle(cornerRadius: 16))
                .overlay {
                    if matched, let source, let choice = summary.firstFeature {
                        Button { play(summary, source: source, line: choice.line, episode: choice.episode) } label: {
                            Label("播放 " + choice.episode.name, systemImage: "play.fill").lineLimit(1)
                                .padding(.horizontal, 18).padding(.vertical, 12)
                                .background(.black.opacity(0.68), in: Capsule()).foregroundStyle(.white)
                        }.accessibilityIdentifier("play-feature")
                    } else if !folders.isEmpty {
                        Label("选择网盘线路", systemImage: "icloud")
                            .font(.subheadline.weight(.medium)).foregroundStyle(.white)
                            .padding(.horizontal, 16).padding(.vertical, 9)
                            .background(.black.opacity(0.56), in: Capsule())
                    }
                }
                .task(id: summary.poster) { await widgetArtwork.load(address: summary.poster, source: source) }
        } else if let source, source.hasBiliPlayer {
            if let inline = playback.embeddedURL {
                OfficialBiliPlayer(url: inline, height: height).id(inline)
                    .overlay(alignment: .topLeading) {
                        Button { playback.stop() } label: {
                            Image(systemName: "xmark").foregroundStyle(.white).frame(width: 44, height: 44)
                                .background(.black.opacity(0.6), in: Circle())
                        }.accessibilityLabel("关闭播放").accessibilityIdentifier("close-embedded").padding(6)
                    }
            } else if playback.activeLineID != nil && !playback.isLive {
                nativePlayer(height: height)
            } else if let video, let line = video.lines.first,
                      let episode = line.episodes.first(where: { video.publicDurations?[$0.address] != nil })
                        ?? line.episodes.first(where: { !$0.name.contains("预告") }) {
                BiliStartCover(item: video, source: source, height: height) {
                    play(video, source: source, line: line, episode: episode)
                }
            } else if video == nil && !biliDetailFailed {
                ProgressView("正在加载选集").frame(maxWidth: .infinity).frame(height: height)
            } else if let url = BiliCatalog.player(summary.id) {
                BiliStartCover(item: summary, source: source, height: height) { playback.openPlatformPlayer(url) }
            } else {
                PlatformCover(item: summary, site: source, platform: .series, height: height)
            }
        } else if let source, let platform = source.platform {
            PlatformCover(item: video ?? summary, site: source, platform: platform, height: height)
        } else {
            nativePlayer(height: height)
        }
    }
    @ViewBuilder private func nativePlayer(height: CGFloat) -> some View {
        ZStack(alignment: .topTrailing) {
            Color.black
            if !expanded {
                PlaybackSurface()
                CommentDisplay()
                if let message = playback.retryMessage {
                    PlaybackRetry(message: message).frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            if playback.activeLineID != nil && !playback.isLive {
                Button { playback.stop() } label: {
                    Image(systemName: "xmark").foregroundStyle(.white).frame(width: 44, height: 44)
                        .background(.black.opacity(0.55), in: Circle())
                }.accessibilityLabel("关闭播放").accessibilityIdentifier("close-playback")
                    .padding(6).frame(maxWidth: .infinity, alignment: .leading)
                Button { expanded = true } label: {
                    Image(systemName: "arrow.up.left.and.arrow.down.right")
                        .foregroundStyle(.white).frame(width: 44, height: 44)
                        .background(.black.opacity(0.45), in: Circle())
                }.accessibilityLabel("全屏播放").padding(6)
            }
        }.frame(height: height)
        .onChange(of: playback.selectedParser) { selectedParser = $0 }
        .onChange(of: playback.activeLineID) { id in
            if let id, !playback.isLive { lineIndex = id }
        }
        if let notice = playback.recoveryNotice {
            Text(notice).lineLimit(2).font(.subheadline).foregroundStyle(.secondary)
        } else if playback.resolving { ProgressView("正在解析播放地址") }
        StreamSelector()
        Text("播放进度：\(Int(playback.elapsedSeconds))秒").font(.caption).foregroundStyle(.secondary).accessibilityIdentifier("playback-progress")
    }
    private func play(_ video: Video, source: SourceSite, line: PlaybackLine, episode: Episode) {
        let history = userLibrary
        let alternatives = PlaybackAlternatives(owner: navigationID, history: history, library: library, routes: chooser?.routes)
        let changingLine = playback.currentFeature?.owner == navigationID && playback.activeLineID != line.id
        let sameEpisode = playback.sameEpisode(on: line)?.address == episode.address
        let position = changingLine && sameEpisode ? playback.elapsedSeconds : nil
        playback.start(video: video, source: source, line: line, episode: episode, parser: selectedParser, alternatives: alternatives,
                       resume: { history.resumePosition(source: source, video: video, episode: $0) },
                       progress: { [weak player = playback] in history.record(source: source, video: video, episode: $0, position: $1, duration: player?.durationSeconds) },
                       inheritedPosition: position, season: info.filter)
    }
    @ViewBuilder private var details: some View {
        let source = detailSource
        if biliDetailFailed { Text("暂时无法加载选集，可以尝试平台播放器。").font(.footnote).foregroundStyle(.secondary) }
        if let chooser { chooser }
        if let video, !video.cloudShares.isEmpty {
            DriveOptions(links: video.cloudShares, playing: $expanded, source: source, video: video, resolve: { match in
                guard let source else { return }
                play(video, source: source, line: match.line, episode: match.episode)
            })
            if video.firstFeature == nil && chooser == nil {
                CloudFeaturePlay(item: video)
            }
        }
        VStack(alignment: .leading, spacing: 8) {
            Text((video ?? summary).name).font(.title3.bold())
            let item = video ?? summary
            Text([item.year, item.area, item.language, item.genre].filter { !$0.isEmpty && $0 != "0" }.joined(separator: " · ")).font(.subheadline).foregroundStyle(.secondary)
            if let source { Text(source.name).font(.caption).padding(.horizontal, 10).padding(.vertical, 4).background(Color.secondary.opacity(0.15), in: Capsule()) }
            Text(item.remarks).foregroundStyle(.secondary)
            if !item.director.isEmpty { Text("导演：" + item.director).font(.subheadline) }
            if !item.actors.isEmpty { Text("演员：" + item.actors).font(.subheadline) }
            MediaBadgeRow(text: (video ?? summary).name + " " + (video ?? summary).remarks, player: true)
            Text(HTMLSummary.plainText((video ?? summary).content)).font(.subheadline).textSelection(.enabled)
        }.padding(16).frame(maxWidth: .infinity, alignment: .leading).background(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
        if let video {
            let entries = video.playbackLines(season: info.filter).compactMap(\.mediaOnly)
            let active = entries.first { $0.id == lineIndex } ?? entries.first
            if let source, playback.activeLineID == nil,
               let saved = userLibrary.lastViewed(source: source, video: video, lines: entries) {
                ResumeCapsule(last: saved, percent: userLibrary.percent(source: source, video: video, episode: saved.episode)) {
                    lineIndex = saved.line.id
                    play(video, source: source, line: saved.line, episode: saved.episode)
                }.accessibilityIdentifier("continue-last-playback")
            }
            if let source {
                Button(userLibrary.isFavorite(source: source, video: video) ? "取消收藏" : "收藏") {
                    userLibrary.toggleFavorite(source: source, video: video)
                }
                Button(userLibrary.isFollowing(source: source, video: video) ? "取消追剧" : "追剧") { userLibrary.toggleFollowing(source: source, video: video) }
            }
            InfoControls(info: info, item: video)
            if !video.cloudShares.isEmpty && video.firstFeature == nil {
                EmptyView()
            } else if source?.isWidgetFeed == true && video.lines.isEmpty {
                Text("这条片单只提供资料，没有附带播放地址。").foregroundStyle(.secondary)
            } else if let source, source.hasBiliPlayer {
                BiliEpisodeList(source: source, video: video) { line, episode in
                    play(video, source: source, line: line, episode: episode)
                }
            } else if source?.platform != nil {
                Text("点击封面进入官方直播间。").font(.footnote).foregroundStyle(.secondary)
            } else {
            if source?.isDouban == true {
                if video.lines.isEmpty { Text("暂无预告片").foregroundStyle(.secondary) }
                if let id = video.id.split(separator: ":").last, id.allSatisfy(\.isNumber),
                   let url = URL(string: "https://movie.douban.com/subject/\(id)/") {
                    Link("在豆瓣查看详情与观看平台", destination: url)
                }
            } else if let parsers = source?.parsers, !parsers.isEmpty {
                Menu(selectedParser?.name ?? "自动解析") {
                    Button("自动解析") { selectedParser = nil }
                    ForEach(parsers) { parser in Button(parser.name) { selectedParser = parser } }
                }
            }
            Text(source?.isDouban == true ? "预告片" : "线路").font(.headline)
            ScrollView(.horizontal) {
                HStack {
                    ForEach(entries) { line in
                        Button(line.name) { lineIndex = line.id }.buttonStyle(CatalogChipStyle(selected: active?.id == line.id))
                    }
                }
            }
            HStack {
                Text("选集").font(.headline)
                Spacer()
                EpisodeOrderButton(descending: $descending)
                    .accessibilityIdentifier("detail-episode-order")
            }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 85))]) {
                ForEach(active?.displayedEpisodes(descending: descending) ?? []) { episode in
                    Button(info.caption(episode)) {
                        if let source, let line = active {
                            play(video, source: source, line: line, episode: episode)
                        }
                    }.buttonStyle(CatalogChipStyle(selected: playback.activeLineID == active?.id && playback.activeEpisodeID == episode.id))
                        .accessibilityIdentifier("episode-\(episode.id)")
                }
            }
            HStack {
                Button("上一集") { playback.advance(-1) }.disabled(!playback.hasAdjacent(-1))
                Button("下一集") { playback.advance(1) }.disabled(!playback.hasAdjacent(1))
                Button("停止播放") { playback.stop() }.disabled(playback.activeLineID == nil)
            }.buttonStyle(.bordered)
            Button("播放设置") { showMediaTracks = true }
            StopTimerButton()
            }
        }
    }
    var body: some View {
        GeometryReader { proxy in
            let size = proxy.size
            let layout = WindowLayout(width: size.width, height: size.height, mode: mode)
            if layout.split {
                HStack(alignment: .top, spacing: 16) {
                    let width = max(1, size.width * 0.61 - 16)
                    VStack(spacing: 12) {
                        playerPane(height: min(size.height - 70, width * 9 / 16))
                    }.frame(width: width)
                    ScrollView {
                        VStack(alignment: .leading, spacing: 12) { details }.padding(6)
                    }.frame(maxWidth: .infinity)
                }.padding(8)
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        playerPane(height: layout.tablet ? max(220, (size.width - 12) * 9 / 16) : 220)
                        details
                    }.padding(6)
                }
            }
        }.fullScreenCover(isPresented: $expanded, onDismiss: presentResolvedShare) { ExpandedPlayer() }
        .fullScreenCover(item: $resolvedShare) { route in DriveSheet(route: route) }
        .onChange(of: playback.pendingDrive?.route.id) { _ in presentResolvedShare() }
        .onChange(of: info.selected) { _ in lineIndex = 0 }
        .task(id: [detailSource.map(LibraryIdentity.source), video?.id]) {
            if let video {
                let recent = detailSource.flatMap { source in
                    userLibrary.history.first { $0.id == LibraryIdentity.video(source: source, videoID: video.id) }
                }
                info.attach(video, site: detailSource, recent: recent?.episodeAddress)
            }
        }
        .onChange(of: revision) { _ in info.reload() }
        .navigationBarTitleDisplayMode(.inline)
            .toolbar(.visible, for: .navigationBar)
            .sheet(isPresented: $showMediaTracks) { MediaTracksView() }
            .onAppear { chrome.enter(navigationID) }
            .onChange(of: playback.currentFeature?.site.key) { _ in
                selectedParser = nil
                lineIndex = playback.activeLineID ?? video?.firstFeature?.line.id ?? 0
            }
            .onDisappear {
                chrome.leave(navigationID)
                if !expanded && !showMediaTracks && !playback.isLive &&
                    (playback.currentFeature == nil || playback.currentFeature?.owner == navigationID) &&
                    (playback.activeLineID != nil || playback.embeddedURL != nil) {
                    playback.stop()
                }
            }
            .task {
                if chooser != nil && !matched && source?.isDouban == true { return }
                if matched {
                    loadedVideo = summary
                    lineIndex = summary.firstFeature?.line.id ?? 0
                    return
                }
                do {
                    let result = try await library.detail(summary, source: source)
                    try Task.checkCancellation()
                    loadedVideo = result
                    lineIndex = result.firstFeature?.line.id ?? result.lines.first?.id ?? 0
                } catch is CancellationError {} catch {
                    guard !Task.isCancelled else { return }
                    if source?.isDouban == true { loadedVideo = summary }
                    else if source?.hasBiliPlayer == true { biliDetailFailed = true }
                    else { library.error = error.localizedDescription }
                }
            }

    }
}

private struct RecordsHub: View {
    @State private var tab = 0

    var body: some View {
        VStack(spacing: 6) {
            HStack(spacing: 8) {
                Button("历史") { tab = 0 }.buttonStyle(CatalogChipStyle(selected: tab == 0))
                Button("收藏") { tab = 1 }.buttonStyle(CatalogChipStyle(selected: tab == 1))
                    .accessibilityIdentifier("nav-favorites")
                Button("追剧") { tab = 2 }.buttonStyle(CatalogChipStyle(selected: tab == 2))
                    .accessibilityIdentifier("nav-following")
            }.padding(.top, 8)
            SavedLibraryView(following: tab == 2, favorites: tab == 1).id(tab)
        }.navigationTitle("记录").navigationBarTitleDisplayMode(.inline)
    }
}

struct SavedLibraryView: View {
    let following: Bool
    var favorites = false
    private var removalTitle: String { favorites ? "取消收藏" : following ? "取消追剧" : "删除记录" }
    @EnvironmentObject var userLibrary: UserLibrary
    @Environment(\.dynamicTypeSize) private var typeSize

    private func remove(_ entry: LibraryEntry) {
        if favorites {
            guard userLibrary.isFavorite(source: entry.source, video: entry.video) else { return }
            userLibrary.toggleFavorite(source: entry.source, video: entry.video)
        } else if following {
            guard userLibrary.following.contains(where: { $0.id == entry.id }) else { return }
            userLibrary.toggleFollowing(source: entry.source, video: entry.video)
        } else if let index = userLibrary.history.firstIndex(where: { $0.id == entry.id }) {
            userLibrary.removeHistory(at: IndexSet(integer: index))
        }
    }

    private func card(_ entry: LibraryEntry) -> some View {
        NavigationLink {
            DetailView(summary: entry.video, source: entry.source)
        } label: {
            SavedPosterRow(entry: entry, following: following || favorites)
        }
        .buttonStyle(.plain)
        .contextMenu {
            Button(removalTitle, role: .destructive) { remove(entry) }
        }
    }

    var body: some View {
        let entries = favorites ? userLibrary.favorites : following ? userLibrary.following : userLibrary.history
        GeometryReader { geo in
            List {
                if following {
                    NavigationLink {
                        FollowCalendarView()
                    } label: {
                        Label("追更台历", systemImage: "calendar.badge.clock").font(.headline)
                            .foregroundStyle(Color.accentColor).padding(12)
                    }
                    .accessibilityIdentifier("following-calendar")
                    .listRowBackground(Color.clear).listRowSeparator(.hidden)
                }
                if entries.isEmpty {
                    Text(favorites ? "暂无收藏" : following ? "暂无追剧" : "暂无播放记录").foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity).padding(.vertical, 44)
                        .listRowBackground(Color.clear).listRowSeparator(.hidden)
                } else if geo.size.width >= 720 && !typeSize.isAccessibilitySize {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 320), spacing: 12)], spacing: 12) {
                        ForEach(entries) { entry in card(entry) }
                    }.listRowBackground(Color.clear).listRowSeparator(.hidden)
                } else {
                    ForEach(entries) { entry in
                        card(entry)
                            .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                            .listRowBackground(Color.clear).listRowSeparator(.hidden)
                            .swipeActions {
                                Button(removalTitle, role: .destructive) { remove(entry) }
                            }
                    }
                }
                Color.clear.frame(height: 100).listRowBackground(Color.clear).listRowSeparator(.hidden)
            }.listStyle(.plain)
        }
    }
}

private struct SavedPosterRow: View {
    let entry: LibraryEntry
    let following: Bool
    @EnvironmentObject private var library: UserLibrary

    var body: some View {
        let video = entry.video
        let last = library.lastViewed(source: entry.source, video: video, lines: video.lines)
        let percent = last.flatMap { library.percent(source: entry.source, video: video, episode: $0.episode) }
        let seconds = last?.seconds ?? entry.position
        HStack(spacing: 12) {
            SearchPoster(address: video.poster, site: entry.source)
                .frame(width: 64, height: 96).clipShape(RoundedRectangle(cornerRadius: 12))
                .overlay {
                    if !following {
                        Image(systemName: "play.fill").font(.system(size: 18)).foregroundStyle(.white)
                            .frame(width: 34, height: 34).background(.black.opacity(0.46), in: Circle())
                    }
                }
            VStack(alignment: .leading, spacing: 5) {
                Text(video.name).font(.headline).lineLimit(2)
                Text(entry.source.name).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                if following && !video.remarks.isEmpty {
                    Text(video.remarks).font(.caption).foregroundStyle(Color.accentColor).lineLimit(1)
                }
                if let last { Text(last.episode.name).font(.subheadline).lineLimit(1) }
                if let percent { ProgressView(value: Double(percent), total: 100) }
                if seconds.isFinite && seconds > 0 && seconds < 1e9 {
                    Text("播放至 \(Int(seconds)) 秒").font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 0)
        }.padding(12).background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 22))
            .contentShape(Rectangle())
    }
}
