import CatTVCore
import SwiftUI
import WebKit

@MainActor
final class DriveAccounts: ObservableObject {
    typealias Provider = CloudShare.Provider
    static let shared = DriveAccounts()
    @Published private var identifiers: [Provider: UUID] = [:]
    private var stores: [Provider: WKWebsiteDataStore] = [:]
    private let preferences: UserDefaults
    private static let priorityKey = "CatTV.drivePriority"
    @Published private(set) var manualOrder: [Provider] = []

    private static let standardOrder: [Provider] = [
        .quark, .uc, .baidu, .ali, .drive115, .pan123, .tianyi, .xunlei
    ]

    var displayOrder: [Provider] {
        if !manualOrder.isEmpty { return manualOrder }
        return Self.standardOrder.filter { enabled($0) } + Self.standardOrder.filter { !enabled($0) }
    }

    private static func normalizedOrder(_ providers: [Provider]) -> [Provider] {
        guard !providers.isEmpty else { return [] }
        var seen = Set<Provider>()
        return (providers + standardOrder).filter { seen.insert($0).inserted }
    }

    func setOrder(_ providers: [Provider]) {
        manualOrder = Self.normalizedOrder(providers)
        if manualOrder.isEmpty { preferences.removeObject(forKey: Self.priorityKey) }
        else { preferences.set(manualOrder.map(\.rawValue), forKey: Self.priorityKey) }
    }

    // Only change the order of choices. Retain the provider's line numbers,
    // episode flags and the exact selection, including protected shares.
    func ordered<T>(_ items: [T], by provider: (T) -> Provider) -> [T] {
        let order = manualOrder
        func priority(_ item: T) -> Int {
            let key = provider(item)
            if order.isEmpty { return enabled(key) ? 0 : 1 }
            return order.firstIndex(of: key) ?? order.count
        }
        return items.enumerated().sorted { lhs, rhs in
            let a = priority(lhs.element)
            let b = priority(rhs.element)
            return a == b ? lhs.offset < rhs.offset : a < b
        }.map(\.element)
    }

    func ordered(_ shares: [CloudShare]) -> [CloudShare] {
        ordered(shares, by: { $0.provider })
    }

    // Quick Play may pick a provider, never a different episode, edition
    // or an arbitrary file. The source must implement its own play endpoint.
    func preferredSiteShare(for video: Video, site: SourceSite) -> (line: PlaybackLine, episode: Episode)? {
        if let single = video.singleSiteShare(for: site) { return single }
        guard site.isCatPawServer || site.isPythonCatalog, site.usesPlayerEndpoint else { return nil }
        let shares = video.cloudShares
        guard shares.count > 1, shares.count <= 32 else { return nil }
        let choices = ordered(shares.filter { enabled($0.provider) })
        guard let preferred = choices.first, !manualOrder.isEmpty || choices.count == 1,
              choices.filter({ $0.provider == preferred.provider }).count == 1 else { return nil }
        let routes = video.siteShareRoutes(for: site, links: shares)
        guard routes.count == shares.count, let match = routes.uniqueRoute(for: preferred) else { return nil }
        let target = video.target(for: preferred)
        for option in shares {
            guard let route = routes.uniqueRoute(for: option) else { return nil }
            if let target {
                guard target.season != nil, video.target(for: option) == target else { return nil }
            } else {
                guard video.suggestedKind != .tv, PlaybackLine.isMovieFeatureLabel(route.episode.name),
                      video.seasonNumber(of: route.episode, in: route.line) == nil else { return nil }
            }
        }
        return (match.line, match.episode)
    }

    func preferredShare(for request: DrivePlaybackRequest, episode: Episode) -> CloudShare {
        // An explicit share is a user selection. Only reorder alternatives
        // returned together by the resolver for this episode.
        if CloudShare(String(episode.address.prefix { $0 != "|" })) != nil { return request.share }
        return ordered(request.shares).first ?? request.share
    }

    private func key(_ provider: Provider) -> String {
        "CatTV.webProfile." + provider.rawValue
    }

    init(preferences: UserDefaults = .standard) {
        self.preferences = preferences
        let savedOrder = preferences.stringArray(forKey: Self.priorityKey) ?? []
        let providers = savedOrder.compactMap { Provider(rawValue: $0) }
        manualOrder = Self.normalizedOrder(providers)
        for provider in Provider.allCases {
            if let saved = preferences.string(forKey: key(provider)), let uuid = UUID(uuidString: saved) {
                identifiers[provider] = uuid
            }
        }
    }

    func enabled(_ provider: Provider) -> Bool { identifiers[provider] != nil }

    // All official file, login and share pages resolve the same provider
    // profile. Never pass this store to a catalog, script, parser or HTTP API.
    func store(for provider: Provider, temporary: WKWebsiteDataStore? = nil) -> WKWebsiteDataStore {
        guard let uuid = identifiers[provider] else { return temporary ?? .nonPersistent() }
        if let data = stores[provider] { return data }
        let data: WKWebsiteDataStore
        if #available(iOS 17.0, *) { data = WKWebsiteDataStore(forIdentifier: uuid) }
        else { data = .nonPersistent() }
        stores[provider] = data
        return data
    }

    func set(_ enabled: Bool, for provider: Provider) {
        guard self.enabled(provider) != enabled else { return }
        if enabled {
            let uuid = UUID()
            preferences.set(uuid.uuidString, forKey: key(provider))
            identifiers[provider] = uuid
        } else {
            let data = store(for: provider)
            preferences.removeObject(forKey: key(provider))
            identifiers.removeValue(forKey: provider)
            stores.removeValue(forKey: provider)
            data.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast, completionHandler: {})
        }
    }
}

@MainActor
struct DriveCenter: View {
    var panel: DrivePanel = .files
    @ObservedObject private var accounts = DriveAccounts.shared
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var playback: PlaybackModel
    @Environment(\.colorScheme) private var colorScheme
    @State private var section = StationSection.login
    @State private var showScope = false
    @State private var sessionData: [CloudShare.Provider: Bool] = [:]
    @State private var revision = UUID()
    @State private var refreshed: Date?
    @State private var text = ""
    @State private var playing = false
    @State private var visit: DriveVisit?
    @State private var logout: CloudShare.Provider?
    @State private var login: DriveVisit?

    private func open(_ provider: CloudShare.Provider, desktop: Bool) {
        let destination = DriveVisit(provider: provider, desktop: desktop)
        if accounts.enabled(provider) { visit = destination }
        else { login = destination }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 13) {
                if panel == .configuration {
                    StationHeader(section: $section)
                    switch section {
                    case .login: loginSettings
                    case .sources: sourceSettings
                    case .general: generalSettings
                    case .backup: SitePreferenceBackup()
                    }
                } else {
                    ForEach([CloudShare.Provider.quark, .uc, .baidu, .ali], id: \.self) { card($0) }
                    Text("扩展网盘").font(.headline).padding(.top, 5)
                    card(.drive115)
                    card(.pan123)
                    card(.tianyi)
                    card(.xunlei)
                    Text("「登录」打开网盘官网，扫码方式以官网提供为准。「我的文件」使用同一网盘的网页会话。状态仅表示本机是否保留会话，访问权限由网盘确认。")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                if panel == .files || section == .login {
                    if #unavailable(iOS 17.0) {
                        Text("在当前系统上仅在应用运行期间保留登录。").font(.footnote).foregroundStyle(.secondary)
                    }
                    shareFiles
                }
            }.padding(16).frame(maxWidth: 680).frame(maxWidth: .infinity)
        }
        .background {
            if panel == .configuration && colorScheme == .dark {
                LinearGradient(colors: [Color(red: 0.12, green: 0.25, blue: 0.42),
                                        Color(red: 0.04, green: 0.08, blue: 0.14)],
                               startPoint: .topLeading, endPoint: .bottomTrailing).ignoresSafeArea()
            } else {
                Color(uiColor: .systemGroupedBackground).ignoresSafeArea()
            }
        }
        .navigationTitle(panel == .configuration ? (library.showsCatPawSettings ? "配置中心" : "本机网盘设置") : "我的网盘")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showScope) { SearchSources(sites: library.searchSites) }
        .fullScreenCover(item: $visit, onDismiss: { revision = UUID() }) { DrivePortal(visit: $0) }
        .fullScreenCover(isPresented: $playing, onDismiss: { playback.stop() }) { ExpandedPlayer() }
        .confirmationDialog("在 CatTV 的其他站点共用此网盘登录？", isPresented: Binding(
            get: { login != nil }, set: { if !$0 { login = nil } }
        ), titleVisibility: .visible, presenting: login) { destination in
            Button("共用并打开官网") {
                accounts.set(true, for: destination.provider)
                visit = destination
            }
            Button("仅本次使用") { visit = destination }
        }
        .confirmationDialog("清除此网盘在 CatTV 中的网页数据？", isPresented: Binding(
            get: { logout != nil }, set: { if !$0 { logout = nil } }
        ), titleVisibility: .visible, presenting: logout) { provider in
            Button("退出本机会话", role: .destructive) {
                accounts.set(false, for: provider)
                sessionData[provider] = nil
                revision = UUID()
            }
        }
    }

    @ViewBuilder private var shareFiles: some View {
        let links = CloudShare.extract(text)
        Text("分享与本地文件").font(.headline).padding(.top, 6)
        TextField("粘贴一个或多个分享链接", text: $text, axis: .vertical)
            .textInputAutocapitalization(.never).autocorrectionDisabled().lineLimit(2...5).privacySensitive()
            .padding(14).background { CatGlassSurface(shape: RoundedRectangle(cornerRadius: 15)) }
        if !text.isEmpty && links.isEmpty { Text("未识别到支持的网盘分享链接").foregroundStyle(.secondary) }
        DriveOptions(links: links, playing: $playing)
    }

    @ViewBuilder private var loginSettings: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("网盘登录").font(.title2.bold())
                Spacer()
                Button("刷新状态") { revision = UUID() }.buttonStyle(.bordered)
                    .accessibilityIdentifier("pan-refresh")
            }
            Text("同一网盘的官网会话可在不同站点间共用。本站点和脚本均无法读取登录信息。")
                .font(.subheadline)
            if let refreshed {
                Text("上次检查 \(refreshed.formatted(date: .omitted, time: .standard)) · 是否登录以网盘官网为准")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }.task(id: revision) { await refreshSessions() }
        ForEach(accounts.displayOrder, id: \.self) { card($0) }
    }

    // Read WebKit's website summary only. Never extract a cookie, pass it to
    // a source, or equate an anonymous session with an authenticated account.
    private func refreshSessions() async {
        let requested = revision
        var states: [CloudShare.Provider: Bool] = [:]
        for provider in accounts.displayOrder where accounts.enabled(provider) {
            let store = accounts.store(for: provider)
            guard let host = DriveVisit(provider: provider, desktop: true).origin.host?.lowercased() else { continue }
            let found: Bool = await withCheckedContinuation { continuation in
                store.fetchDataRecords(ofTypes: [WKWebsiteDataTypeCookies]) { records in
                    continuation.resume(returning: records.contains { record in
                        let domain = record.displayName.lowercased()
                        return domain.contains(".") && (host == domain || host.hasSuffix("." + domain))
                    })
                }
            }
            guard requested == revision, !Task.isCancelled else { return }
            guard accounts.enabled(provider), accounts.store(for: provider) === store else { continue }
            states[provider] = found
        }
        guard requested == revision, !Task.isCancelled else { return }
        sessionData = states
        refreshed = Date()
    }

    private func status(for provider: CloudShare.Provider) -> String {
        let enabled = accounts.enabled(provider)
        if panel == .files { return enabled ? "站点间共用会话已开启" : "未开启共用" }
        guard enabled else { return "未配置" }
        guard let found = sessionData[provider] else { return "已开启共用" }
        return found ? "已开启共用 · 有官网会话数据" : "已开启共用 · 未检测到官网会话"
    }

    @ViewBuilder private var sourceSettings: some View {
        let available = SearchScope.available(library.searchSites)
        Text("站源设置").font(.title2.bold())
        if let current = library.site { Text("首页站点 · \(current.name)").font(.subheadline) }
        Button { showScope = true } label: {
            Label("搜索来源（\(available.count)）", systemImage: "checklist")
        }.buttonStyle(.bordered).disabled(available.isEmpty)
            .accessibilityIdentifier("pan-search-sources")
        if library.catPawURL != nil {
            Button { library.refreshCatPaw() } label: {
                Label(library.updatingCatPaw ? "正在读取猫源目录" : "更新猫源目录", systemImage: "arrow.clockwise")
            }.buttonStyle(.bordered).disabled(library.updatingCatPaw || library.importing)
        }
        if let status = library.catPawStatus { Text(status).font(.footnote).foregroundStyle(.secondary) }
        if library.configuration?.sites.isEmpty != false {
            Text("请在「我的」导入站源配置。").foregroundStyle(.secondary)
        } else if library.stationSettingsURL == nil {
            Text("当前配置没有可打开的同源配置页。这里的设置只保存在 CatTV 本机。")
                .font(.footnote).foregroundStyle(.secondary)
        }
    }

    @ViewBuilder private var generalSettings: some View {
        Text("综合设置").font(.title2.bold())
        NavigationLink {
            DrivePriorityView()
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "arrow.up.arrow.down").foregroundStyle(Color.accentColor)
                VStack(alignment: .leading, spacing: 4) {
                    Text("网盘线路排序").font(.headline)
                    Text(accounts.manualOrder.isEmpty ? "自动优先显示已启用共用的网盘" : "按自定顺序显示")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Image(systemName: "chevron.right").foregroundStyle(.secondary)
            }.padding(16).background { CatGlassSurface(shape: RoundedRectangle(cornerRadius: 18)) }
        }.buttonStyle(.plain).accessibilityIdentifier("pan-config-priority")
        NavigationLink("播放与手势") { PlayerPreferences() }.buttonStyle(.bordered)
    }

    private func card(_ provider: CloudShare.Provider) -> some View {
        let active = accounts.enabled(provider)
        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 11) {
                Image(systemName: active ? "icloud" : "qrcode")
                    .font(.title3).foregroundStyle(active ? Color.teal : Color.blue)
                    .frame(width: 44, height: 44)
                    .background((active ? Color.teal : Color.blue).opacity(0.12), in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 3) {
                    Text(provider.rawValue).font(.headline)
                    Text(status(for: provider)).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if active {
                    Button("退出", role: .destructive) { logout = provider }.buttonStyle(.bordered).buttonBorderShape(.capsule)
                }
            }
            Divider()
            HStack(spacing: 10) {
                Button {
                    if panel == .configuration {
                        accounts.set(true, for: provider)
                        visit = DriveVisit(provider: provider, desktop: true)
                    } else { open(provider, desktop: true) }
                } label: {
                    Label(active ? "查看登录页" : (panel == .configuration ? "扫码登录并共用" : "登录 / 扫码"), systemImage: "qrcode")
                        .frame(maxWidth: .infinity, minHeight: 32)
                }.buttonStyle(.bordered).buttonBorderShape(.capsule)
                    .accessibilityIdentifier("drive-login-" + provider.rawValue)
                Button { open(provider, desktop: false) } label: {
                    Label("我的文件", systemImage: "folder").frame(maxWidth: .infinity, minHeight: 32)
                }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
            }.font(.subheadline.weight(.medium)).lineLimit(1).minimumScaleFactor(0.75)
        }.padding(16)
            .background {
                if panel == .configuration && colorScheme == .dark {
                    RoundedRectangle(cornerRadius: 16).fill(Color(red: 0.05, green: 0.10, blue: 0.17))
                        .overlay { RoundedRectangle(cornerRadius: 16).stroke(active ? Color.orange.opacity(0.6) : Color.white.opacity(0.13)) }
                } else {
                    CatGlassSurface(shape: RoundedRectangle(cornerRadius: 22))
                }
            }
    }
}

private enum StationSection: String, CaseIterable {
    case login = "网盘登录"
    case sources = "站源设置"
    case general = "综合设置"
    case backup = "备份数据"
}

@MainActor
private struct StationHeader: View {
    @Binding var section: StationSection
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(library.showsCatPawSettings ? "配置中心" : "本机配置").font(.largeTitle.bold()).accessibilityAddTraits(.isHeader)
            if !library.usesCatPaw {
                Text("CatTV 本机配置 · \(library.configuration?.sites.count ?? 0) 个站点")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            if library.catPawSettings == .scriptIndex {
                if let status = library.catPawStatus {
                    Text(status).font(.subheadline).accessibilityIdentifier("catpaw-catalog-counts")
                }
                Text("当前版本读取了猫源目录，未运行该脚本的本地配置服务。下方设置仅在 CatTV 生效。")
                    .font(.footnote).foregroundStyle(.secondary)
            } else if library.catPawSettings == .serviceWithoutPage {
                Text("接口没有提供可打开的同源配置页。下方设置仅在 CatTV 生效。")
                    .font(.footnote).foregroundStyle(.secondary)
            } else if let url = library.stationSettingsURL {
                NavigationLink {
                    CatPawSettingsPage(url: url)
                } label: {
                    Label("打开站源自带配置页", systemImage: "globe")
                }.buttonStyle(.bordered).accessibilityIdentifier("catpaw-web-settings")
                Text("该页面由站源提供，登录状态与下方本机网盘分开管理。")
                    .font(.caption).foregroundStyle(.secondary)
            }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 5),
                                     count: typeSize.isAccessibilitySize ? 2 : 4), spacing: 5) {
                ForEach(StationSection.allCases, id: \.self) { item in
                    let selected = section == item
                    Button { section = item } label: {
                        Text(item.rawValue).font(.subheadline.bold()).multilineTextAlignment(.center)
                            .foregroundStyle(selected ? Color.black : Color.white)
                            .padding(.vertical, 9).frame(maxWidth: .infinity, minHeight: 48)
                            .background(selected ? Color(red: 0.97, green: 0.71, blue: 0.25) : Color.white.opacity(0.07),
                                        in: RoundedRectangle(cornerRadius: 8))
                    }.buttonStyle(.plain)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                        .accessibilityIdentifier("pan-tab-" + item.rawValue)
                }
            }.padding(5).background(Color(red: 0.055, green: 0.11, blue: 0.19), in: RoundedRectangle(cornerRadius: 12))
        }
    }
}

@MainActor
private struct DrivePriorityView: View {
    @ObservedObject private var accounts = DriveAccounts.shared

    var body: some View {
        List {
            Section {
                ForEach(accounts.displayOrder, id: \.self) { provider in
                    HStack {
                        Text(provider.rawValue)
                        Spacer()
                        if accounts.enabled(provider) {
                            Text("共用已开启").font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }.onMove { indices, destination in
                    var order = accounts.displayOrder
                    order.move(fromOffsets: indices, toOffset: destination)
                    accounts.setOrder(order)
                }
            } footer: {
                Text("拖动调整各站点网盘线路的显示顺序。同一网盘内的线路编号保持不变。")
            }
            Button("恢复自动排序") { accounts.setOrder([]) }.disabled(accounts.manualOrder.isEmpty)
        }
        .environment(\.editMode, .constant(.active))
        .navigationTitle("网盘线路排序").navigationBarTitleDisplayMode(.inline)
    }
}
