import CatTVCore
import SwiftUI

/// The subscription defines the order of the home grid. Availability is
/// evaluated on selection and never decides whether a declaration is listed.
@MainActor
struct CatPawResourceSwitch: View {
    let manage: () -> Void
    let inspect: (SourceSite) -> Void
    let select: (SourceSite) -> Void
    let status: (SourceSite) -> String
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.horizontalSizeClass) private var width
    @StateObject private var check = SourceCheck()
    @State private var browsing: SourceSite?
    @State private var shortcut: LibraryShortcut?
    @State private var panel: Panel?
    @State private var afterPanel: NextAction?
    @State private var index = CatPawHomeIndex(sites: [])
    @State private var tab = Tab.homes
    @State private var scope = Scope.all
    @State private var query = ""
    @FocusState private var searchFocused: Bool
    @State private var onlyReturned = false
    @State private var checkedKeys = Set<String>()
    @State private var confirm = false

    private enum Panel: String, Identifiable {
        case settings, options
        var id: String { rawValue }
    }
    private enum NextAction { case manage, check }
    private enum Tab: Hashable { case homes, modules }
    private enum Scope: String, Hashable {
        case all = "全部", cat = "猫源", searchable = "可搜片", local = "无需助手", unresolved = "需接口"
    }
    private var columns: [GridItem] {
        let count = textSize.isAccessibilitySize ? 1 : (width == .regular ? 3 : 2)
        return Array(repeating: GridItem(.flexible(minimum: 0), spacing: 6), count: count)
    }

    private var sites: [SourceSite] {
        (tab == .homes ? index.homes : index.modules).filter { !$0.isHidden || $0.key == library.site?.key }
    }

    private func includes(_ site: SourceSite, in filter: Scope) -> Bool {
        switch filter {
        case .all: return true
        case .cat: return site.isFocusedSource && (!site.isPythonSource || site.isCatPawDeclared)
        case .searchable: return site.canFindEpisodes
        case .local: return !site.isCompanion && (site.canLoadCatalog || site.nativePlugin ||
            site.localAction != nil || site.publicCSPHome != nil)
        case .unresolved: return site.isCatPawModule && !site.canLoadCatalog && site.publicCSPHome == nil
        }
    }

    private var queried: [SourceSite] {
        sites.filter { index.matches($0, query: query) }
    }

    private var testable: [SourceSite] {
        // Include previous failures on a retry, even while they are filtered out.
        queried.filter {
            includes($0, in: scope) && $0.drivePanel == nil && !$0.isCompanion && ($0.canLoadCatalog || $0.nativePlugin)
        }
    }

    var body: some View {
        // The grid owns its header. Keep system navigation bars in a separate
        // presentation so a popped bar cannot cover the first row of controls.
        picker
            .sheet(item: $panel, onDismiss: finishPanel) { current in
                NavigationStack {
                    switch current {
                    case .settings:
                        CatPawSettingsDestination(close: { panel = nil })
                            .toolbar {
                                ToolbarItem(placement: .confirmationAction) {
                                    if library.stationSettingsURL == nil { Button("完成") { panel = nil } }
                                }
                            }
                    case .options:
                        optionsList
                    }
                }
            }
            .sheet(item: $browsing) { site in
                if let url = site.cspBrowseHome {
                    NavigationStack {
                        CSPWebsite(home: url, title: site.name)
                            .toolbar { Button("关闭") { browsing = nil } }
                    }
                }
            }
            .confirmationDialog("检查当前范围的站点首页？", isPresented: $confirm, titleVisibility: .visible) {
                Button("开始检查") {
                    let targets = testable
                    checkedKeys = Set(targets.map(\.key))
                    onlyReturned = false
                    check.start(targets)
                }
                Button("取消", role: .cancel) {}
            } message: {
                Text("只访问能独立读取的站点。耗时指首页请求，不代表影片能播放。")
            }
            .presentationDragIndicator(.visible)
            .onAppear { rebuildIndex() }
            .onChange(of: library.configuration?.sites) { _ in rebuildIndex() }
            .onChange(of: library.collection.activeID) { _ in
                afterPanel = nil
                panel = nil
                query = ""
                scope = .all
                tab = .homes
                rebuildIndex()
            }
            .onChange(of: tab) { _ in searchFocused = false; scope = .all; query = ""; resetChecks() }
            .onChange(of: scope) { _ in searchFocused = false; resetChecks() }
            .onChange(of: query) { _ in onlyReturned = false }
            .onChange(of: library.updatingCatPaw) { _ in resetChecks() }
            .onDisappear { check.cancel() }
    }

    private func rebuildIndex() {
        index = CatPawHomeIndex(sites: library.configuration?.sites ?? [])
        resetChecks()
    }

    private func resetChecks() {
        check.reset()
        checkedKeys.removeAll()
        onlyReturned = false
    }

    private var picker: some View {
        let candidates = queried
        let shown = candidates.filter {
            includes($0, in: scope) && (!onlyReturned || check.results[$0.key]?.returnedItems == true)
        }
        return VStack(spacing: 0) {
            header
            Picker("首页类型", selection: $tab) {
                Text("猫源首页").tag(Tab.homes)
                Text("模块首页").tag(Tab.modules)
            }.pickerStyle(.segmented).padding(.horizontal, 4)
                .accessibilityIdentifier("catpaw-tabs")
            search.padding(.top, 14).padding(.bottom, 10)
            filters(candidates)
            ScrollView {
                VStack(alignment: .leading, spacing: 9) {
                    progress
                    HStack {
                        Text(tab == .homes ? "VIDEO" : "MODULE")
                            .font(.caption2.weight(.semibold)).foregroundStyle(.white.opacity(0.62))
                            .accessibilityAddTraits(.isHeader)
                        Spacer()
                        if check.total > 0 {
                            Button(onlyReturned ? "显示全部" : "只看有内容") { onlyReturned.toggle() }
                                .frame(minHeight: 44)
                        }
                        if check.busy || !testable.isEmpty {
                            Button(check.busy ? "停止检查" : "检查首页") { requestCheck() }
                                .frame(minHeight: 44)
                                .disabled(!check.busy && library.updatingCatPaw)
                                .accessibilityIdentifier("catpaw-check-direct")
                        }
                    }.font(.subheadline.weight(.medium))
                    if !shown.isEmpty {
                        LazyVGrid(columns: columns, spacing: 6) {
                            ForEach(shown) { site in card(site) }
                        }
                    } else if !library.updatingCatPaw {
                        Text(onlyReturned ? "暂时没有返回内容的站点" : (sites.isEmpty && tab == .modules ? "当前接口没有额外模块" : "没有匹配的首页"))
                            .font(.subheadline).foregroundStyle(.white.opacity(0.75))
                    }
                    if let note = library.catPawStatus, tab == .homes, !library.catPawRefreshFailed {
                        Text(note).font(.footnote).foregroundStyle(.white.opacity(0.72)).padding(.top, 8)
                    }
                }.frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, 4).padding(.bottom, 16)
            }
            .scrollDismissesKeyboard(.immediately)
            .id(tab)
        }
        .padding(.horizontal, 16)
        .foregroundStyle(.white)
        .background(
            LinearGradient(colors: [Color(red: 0.32, green: 0.18, blue: 0.25),
                                    Color(red: 0.18, green: 0.20, blue: 0.27),
                                    Color(red: 0.10, green: 0.17, blue: 0.20)],
                           startPoint: .leading, endPoint: .trailing).ignoresSafeArea()
        )
        .environment(\.colorScheme, .dark)
    }

    private var header: some View {
        HStack(spacing: 4) {
            if library.showsCatPawSettings {
                Button("猫源配置") { navigate(to: .settings) }
                    .font(.subheadline.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.8)
                    .frame(minHeight: 44).accessibilityIdentifier("catpaw-settings-direct")
            } else {
                Button("关闭") { dismiss() }.frame(minHeight: 44)
            }
            Spacer(minLength: 0)
            Text("选择首页").font(.headline.bold()).accessibilityAddTraits(.isHeader)
                .lineLimit(1).minimumScaleFactor(0.75)
            Spacer(minLength: 0)
            HStack(spacing: 0) {
                if library.catPawURL != nil {
                    Button { library.refreshCatPaw() } label: {
                        Image(systemName: "arrow.clockwise").frame(width: 44, height: 44)
                    }.disabled(library.updatingCatPaw || library.importing)
                        .accessibilityLabel("刷新猫源目录").accessibilityIdentifier("catpaw-refresh")
                }
                Button { navigate(to: .options) } label: {
                    Image(systemName: "gearshape").font(.title3.weight(.medium))
                        .frame(width: 44, height: 44).contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityLabel("首页设置").accessibilityIdentifier("catpaw-options")
                if library.showsCatPawSettings {
                    Button { dismiss() } label: {
                        Image(systemName: "xmark").frame(width: 44, height: 44)
                    }.accessibilityLabel("关闭").accessibilityIdentifier("catpaw-close-direct")
                }
            }
        }.padding(.top, 12).padding(.bottom, 10)
    }

    private var search: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(.white.opacity(0.55)).accessibilityHidden(true)
            TextField("搜索名称、拼音或首字母", text: $query,
                      prompt: Text("搜索名称、拼音或首字母").foregroundColor(.white.opacity(0.58)))
                .textInputAutocapitalization(.never).autocorrectionDisabled()
                .focused($searchFocused).onSubmit { searchFocused = false }
                .submitLabel(.search).tint(.white).accessibilityIdentifier("catpaw-search")
            if !query.isEmpty {
                Button { query = "" } label: {
                    Image(systemName: "xmark.circle.fill").frame(width: 32, height: 44)
                }.accessibilityLabel("清空").accessibilityIdentifier("catpaw-clear")
            }
        }.padding(.horizontal, 12).frame(minHeight: 46)
            .background(.white.opacity(0.075), in: RoundedRectangle(cornerRadius: 11))
    }

    private func filters(_ candidates: [SourceSite]) -> some View {
        let primary: Scope = tab == .homes ? .cat : .local
        let standard: [Scope] = [.all, primary, .searchable]
        let groups = standard.contains(scope) ? standard : standard + [scope]
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 0) {
                ForEach(groups, id: \.self) { group in
                    let count = candidates.filter { includes($0, in: group) }.count
                    Button { scope = group } label: {
                        Text("\(group.rawValue) \(count)").font(.subheadline.weight(.medium)).monospacedDigit()
                            .padding(.horizontal, 13).frame(minHeight: 44)
                            .background(scope == group ? Color.black.opacity(0.64) : .clear,
                                        in: RoundedRectangle(cornerRadius: 10))
                            .contentShape(Rectangle())
                    }.buttonStyle(.plain).accessibilityAddTraits(scope == group ? .isSelected : [])
                        .accessibilityIdentifier("catpaw-count-\(group.rawValue)")
                }
            }.padding(3)
        }.background(.black.opacity(0.16), in: RoundedRectangle(cornerRadius: 12))
    }

    private var optionsList: some View {
        List {
            Section {
                if library.showsCatPawSettings {
                    NavigationLink { CatPawSettingsDestination() } label: {
                        Label("猫源配置", systemImage: "slider.horizontal.3")
                    }.accessibilityIdentifier("catpaw-station-settings")
                } else {
                    NavigationLink("本机网盘设置") { DriveCenter(panel: .configuration) }
                        .accessibilityIdentifier("local-drive-settings")
                }
                NavigationLink { CatPawSubscriptions() } label: {
                    Label("切换接口", systemImage: "arrow.left.arrow.right")
                }.accessibilityIdentifier("catpaw-interfaces")
                Button("管理") { afterPanel = .manage; panel = nil }
            }
            Section {
                Button("我的网盘") { shortcut = .cloud }.accessibilityIdentifier("shortcut-cloud")
                Button("添加 Emby") { shortcut = .emby }.accessibilityIdentifier("shortcut-emby")
                Button("搜索来源") { shortcut = .scope }.accessibilityIdentifier("shortcut-scope")
                if !library.cspSources.isEmpty {
                    NavigationLink("CSP 站点") { CSPCenter() }.accessibilityIdentifier("source-csp-center")
                }
            }
            Section {
                Picker("显示范围", selection: $scope) {
                    Text("全部").tag(Scope.all)
                    if tab == .homes { Text("猫源").tag(Scope.cat) }
                    Text("可搜片").tag(Scope.searchable)
                    Text("无需助手").tag(Scope.local)
                    Text("已识别但需要接口").tag(Scope.unresolved)
                }
                if check.total > 0 { Toggle("只看返回内容的站点", isOn: $onlyReturned) }
                Button(check.busy ? "停止检查" : "检查站点首页") {
                    if check.busy { check.cancel() }
                    else { afterPanel = .check; panel = nil }
                }.disabled(!check.busy && (testable.isEmpty || library.updatingCatPaw)).accessibilityIdentifier("catpaw-check")
                if library.catPawURL != nil {
                    Button("更新猫源目录") { library.refreshCatPaw() }
                        .disabled(library.updatingCatPaw || library.importing)
                }
            }
        }
        .navigationTitle("首页设置").navigationBarTitleDisplayMode(.inline)
        .toolbar { Button("关闭") { panel = nil }.accessibilityIdentifier("catpaw-options-close") }
        .sheet(item: $shortcut) { LibraryShortcutView(item: $0) }
    }

    private func finishPanel() {
        let action = afterPanel
        afterPanel = nil
        switch action {
        case .manage: manage(); dismiss()
        case .check: requestCheck()
        case nil: break
        }
    }

    @ViewBuilder private var progress: some View {
        if library.updatingCatPaw { ProgressView("正在读取猫源目录") }
        if library.catPawRefreshFailed, let note = library.catPawStatus {
            HStack(spacing: 8) {
                Text(note).font(.footnote).frame(maxWidth: .infinity, alignment: .leading)
                Button("重试") { library.refreshCatPaw() }.disabled(library.importing)
                    .frame(minHeight: 44).accessibilityIdentifier("catpaw-retry")
            }
        }
        if check.total > 0 {
            Text("首页已检查 \(check.results.count)/\(check.total) · 返回内容 \(check.results.values.filter(\.returnedItems).count) 个")
                .font(.caption).foregroundStyle(.white.opacity(0.8))
            if check.busy { ProgressView(value: Double(check.results.count), total: Double(check.total)) }
        }
    }

    private func requestCheck() {
        searchFocused = false
        if check.busy { check.cancel() } else { confirm = true }
    }

    private func navigate(to destination: Panel) {
        searchFocused = false
        panel = destination
    }

    private func open(_ site: SourceSite) {
        searchFocused = false
        if site.drivePanel == .configuration && library.showsCatPawSettings {
            navigate(to: .settings)
        } else if site.drivePanel != nil {
            inspect(site)
            dismiss()
        } else if site.publicCSPHome != nil {
            browsing = site
        } else {
            select(site)
            dismiss()
        }
    }

    private func card(_ site: SourceSite) -> some View {
        let selected = site.key == library.site?.key
        let information = detail(site)
        return Button { open(site) } label: {
            HStack(spacing: 6) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: site.name).font(.footnote).lineLimit(2).multilineTextAlignment(.leading)
                    if check.total > 0 || includes(site, in: .unresolved) || site.publicCSPHome != nil {
                        Text(information).font(.caption2.monospacedDigit()).lineLimit(2)
                            .foregroundStyle(statusColor(site))
                    }
                }.frame(maxWidth: .infinity, alignment: .leading)
                if selected { Image(systemName: "checkmark").font(.subheadline.bold()).accessibilityHidden(true) }
            }
            .padding(.horizontal, 9).padding(.vertical, 6)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .background(.white.opacity(selected ? 0.16 : 0.065), in: RoundedRectangle(cornerRadius: 7))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("source-row-\(site.key)")
        .accessibilityLabel(Text(verbatim: site.name))
        .accessibilityValue(Text(information))
        .accessibilityAddTraits(selected ? .isSelected : [])
        .disabled(library.updatingCatPaw && site.drivePanel == nil && site.isCatPawCandidate)
        .contextMenu {
            Text(information)
            if site.cspBrowseHome != nil {
                Button("在应用内打开网页") { browsing = site }
                Button("站点信息") { inspect(site); dismiss() }
            }
            if site.isHuBan { Button("虎斑网页入口") { inspect(site); dismiss() } }
            Button("打开") { open(site) }
        }
    }

    private func statusColor(_ site: SourceSite) -> Color {
        guard let result = check.results[site.key] else { return .white.opacity(0.74) }
        guard result.returnedItems, let ms = check.durations[site.key] else { return .orange }
        return ms < 500 ? .mint : (ms < 1_500 ? .yellow : .orange)
    }

    private func detail(_ site: SourceSite) -> String {
        if let result = check.results[site.key] {
            if result.returnedItems, let ms = check.durations[site.key] { return "首页 \(ms) ms" }
            return result.label
        }
        if check.busy && checkedKeys.contains(site.key) {
            return "检查中"
        }
        return status(site)
    }
}

private struct CatPawSubscriptions: View {
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""

    private var documents: [ConfigurationDocument] {
        let word = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return library.collection.documents.filter {
            word.isEmpty || $0.name.localizedCaseInsensitiveContains(word) ||
                $0.origin?.host?.localizedCaseInsensitiveContains(word) == true
        }
    }

    var body: some View {
        List {
            if documents.isEmpty { Text("没有匹配的接口").foregroundStyle(.secondary) }
            ForEach(documents) { doc in
                Button {
                    if library.collection.activeID == doc.id { dismiss() }
                    else { library.activate(doc.id) }
                } label: {
                    HStack {
                        Label(displayName(doc), systemImage: "link").lineLimit(2)
                        Spacer()
                        if library.collection.activeID == doc.id { Image(systemName: "checkmark") }
                    }
                }.disabled(library.updatingCatPaw)
            }
        }
        .searchable(text: $query, prompt: "搜索接口名称或域名")
        .navigationTitle("切换接口").navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
    }

    private func displayName(_ doc: ConfigurationDocument) -> String {
        if doc.name.isEmpty || doc.name.contains("://") { return doc.origin?.host ?? "当前接口" }
        return doc.name
    }
}
