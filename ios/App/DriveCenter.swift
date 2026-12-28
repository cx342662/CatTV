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
    @EnvironmentObject private var playback: PlaybackModel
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
        let links = CloudShare.extract(text)
        ScrollView {
            VStack(alignment: .leading, spacing: 13) {
                if panel == .configuration {
                    Text("综合设置").font(.headline)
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
                    Text("网盘授权").font(.headline).padding(.top, 5)
                    Text("每个网盘分别登录。其他站点打开同一网盘分享时沿用官网会话，登录信息不会交给影视站点。扫码方式以官网为准。")
                        .font(.footnote).foregroundStyle(.secondary)
                    if #unavailable(iOS 17.0) {
                        Text("iOS 16 只能在本次运行期间共用登录。").font(.footnote).foregroundStyle(.secondary)
                    }
                    ForEach(accounts.displayOrder, id: \.self) { card($0) }
                } else {
                    ForEach([CloudShare.Provider.quark, .uc, .baidu, .ali], id: \.self) { card($0) }
                    Text("扩展网盘").font(.headline).padding(.top, 5)
                    card(.drive115)
                    card(.pan123)
                    card(.tianyi)
                    card(.xunlei)
                }
                Text("「登录」打开网盘官网，扫码方式以官网提供为准。「我的文件」使用同一网盘的网页会话。状态仅表示本机是否保留会话，访问权限由网盘确认。")
                    .font(.footnote).foregroundStyle(.secondary)
                if panel == .files {
                    if #unavailable(iOS 17.0) {
                        Text("在当前系统上仅在应用运行期间保留登录。").font(.footnote).foregroundStyle(.secondary)
                    }
                }
                Text("分享与本地文件").font(.headline).padding(.top, 6)
                TextField("粘贴一个或多个分享链接", text: $text, axis: .vertical)
                    .textInputAutocapitalization(.never).autocorrectionDisabled().lineLimit(2...5).privacySensitive()
                    .padding(14).background { CatGlassSurface(shape: RoundedRectangle(cornerRadius: 15)) }
                if !text.isEmpty && links.isEmpty { Text("未识别到支持的网盘分享链接").foregroundStyle(.secondary) }
                DriveOptions(links: links, playing: $playing)
            }.padding(16).frame(maxWidth: 680).frame(maxWidth: .infinity)
        }
        .background(Color(uiColor: .systemGroupedBackground).ignoresSafeArea())
        .navigationTitle(panel == .configuration ? "配置中心" : "我的网盘").navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(item: $visit) { DrivePortal(visit: $0) }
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
            Button("退出本机会话", role: .destructive) { accounts.set(false, for: provider) }
        }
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
                    Text(active ? "站点间共用会话已开启" : "未开启共用").font(.caption).foregroundStyle(.secondary)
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
            .background { CatGlassSurface(shape: RoundedRectangle(cornerRadius: 22)) }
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
