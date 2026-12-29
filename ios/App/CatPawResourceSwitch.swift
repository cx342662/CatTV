import CatTVCore
import SwiftUI

/// Display the active subscription, including declared modules without an iOS
/// adapter. Eligibility for search and playback is evaluated elsewhere.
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
    @Environment(\.colorScheme) private var scheme
    @StateObject private var check = SourceCheck()
    @State private var browsing: SourceSite?
    @State private var shortcut: LibraryShortcut?
    @State private var interfaces = false
    @State private var scope = Scope.all
    @State private var query = ""
    @State private var onlyReturned = false
    @State private var confirm = false

    private enum Scope: Hashable { case all, local, focused, unresolved }
    private var highlight: Color { Color(red: 0.31, green: 0.36, blue: 0.55) }
    private var foreground: Color { scheme == .dark ? .white : highlight }
    private var tintSurface: Color { Color.indigo.opacity(scheme == .dark ? 0.16 : 0.06) }
    private var columns: [GridItem] {
        let count = textSize.isAccessibilitySize ? 1 : (width == .regular ? 3 : 2)
        return Array(repeating: GridItem(.flexible(minimum: 0), spacing: 10), count: count)
    }
    private var word: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var sites: [SourceSite] {
        (library.configuration?.sites ?? []).filter { site in
            guard !site.isHidden || library.site?.key == site.key else { return false }
            switch scope {
            case .all: return true
            case .unresolved: return site.isCatPawModule && !site.canLoadCatalog && site.publicCSPHome == nil
            case .focused: return site.isFocusedSource
            case .local: return !site.isCompanion && (site.canLoadCatalog || site.nativePlugin ||
                site.localAction != nil || site.publicCSPHome != nil)
            }
        }
    }
    private var testable: [SourceSite] {
        sites.filter { $0.drivePanel == nil && !$0.isCompanion && ($0.canLoadCatalog || $0.nativePlugin) }
    }
    private var matches: [SourceSite] {
        let text = word
        return sites.filter { site in
            if onlyReturned && check.results[site.key]?.returnedItems != true { return false }
            return text.isEmpty || site.name.localizedCaseInsensitiveContains(text) ||
                site.key.localizedCaseInsensitiveContains(text) || status(site).localizedCaseInsensitiveContains(text) ||
                site.api.prefix(while: { $0 != "?" && $0 != "#" }).lowercased().contains(text.lowercased())
        }
    }
    private var documents: [ConfigurationDocument] {
        let text = word
        return library.collection.documents.filter {
            text.isEmpty || $0.name.localizedCaseInsensitiveContains(text) ||
                $0.origin?.host?.localizedCaseInsensitiveContains(text) == true
        }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                ViewThatFits(in: .horizontal) {
                    HStack { title; Spacer(minLength: 8); actions }
                    VStack(alignment: .leading) { title; HStack { actions } }
                }
                HStack(spacing: 0) {
                    tab("站点", active: !interfaces, id: "catpaw-sites") { interfaces = false }
                    tab("接口", active: interfaces, id: "catpaw-interfaces") { interfaces = true }
                    tab("我的网盘", active: false, id: "shortcut-cloud") { shortcut = .cloud }
                    tab("Emby", active: false, id: "shortcut-emby") { shortcut = .emby }
                }.padding(3).background(tintSurface, in: Capsule())
                search
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        if interfaces { subscriptions } else { stations }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }.scrollDismissesKeyboard(.immediately)
            }
            .padding(.horizontal, 18).padding(.top, 12)
            .background(tintSurface.ignoresSafeArea())
            .toolbar(.hidden, for: .navigationBar)
            .sheet(item: $shortcut) { LibraryShortcutView(item: $0) }
            .sheet(item: $browsing) { site in
                if let url = site.cspBrowseHome {
                    NavigationStack {
                        CSPWebsite(home: url, title: site.name)
                            .toolbar { Button("关闭") { browsing = nil } }
                    }
                }
            }
            .confirmationDialog("检查当前接口的站点首页？", isPresented: $confirm, titleVisibility: .visible) {
                Button("开始检查") { onlyReturned = false; check.start(testable) }
                Button("取消", role: .cancel) {}
            } message: {
                Text("只访问当前范围内可独立读取的站点。耗时指首页请求，不代表影片能播放。")
            }
            .onChange(of: interfaces) { _ in query = "" }
            .onChange(of: scope) { _ in resetChecks() }
            .onChange(of: library.collection.activeID) { _ in resetChecks() }
            .onChange(of: library.configuration?.sites) { _ in resetChecks() }
            .onChange(of: library.updatingCatPaw) { _ in resetChecks() }
            .onDisappear { check.cancel() }
        }
    }

    private func resetChecks() { check.reset(); onlyReturned = false }

    private var title: some View {
        Text("资源切换").font(.title3.bold()).fixedSize().accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder private var actions: some View {
        if library.showsCatPawSettings {
            NavigationLink {
                CatPawSettingsDestination()
            } label: {
                Text("猫源配置").fontWeight(.semibold).fixedSize()
            }.foregroundStyle(foreground).accessibilityIdentifier("catpaw-station-settings")
        } else {
            Button("本机网盘设置") { shortcut = .settings }.accessibilityIdentifier("local-drive-settings")
        }
        Spacer().frame(width: 6)
        Button("管理") { manage(); dismiss() }.foregroundStyle(foreground).fixedSize()
        Button { dismiss() } label: {
            Image(systemName: "xmark").font(.headline).frame(width: 40, height: 44)
        }.foregroundStyle(.primary).accessibilityLabel("关闭").accessibilityIdentifier("source-close")
    }

    private func tab(_ name: String, active: Bool, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(name).font(.subheadline.weight(.medium)).lineLimit(1).minimumScaleFactor(0.7)
                .foregroundStyle(active ? foreground : Color.primary)
                .frame(maxWidth: .infinity, minHeight: 44)
                .background(active ? Color.indigo.opacity(0.13) : Color.clear, in: Capsule())
                .contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityIdentifier(id).accessibilityAddTraits(active ? .isSelected : [])
    }

    private var search: some View {
        HStack {
            TextField(interfaces ? "搜索接口名称或域名" : "搜索站点名称或地址", text: $query)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
            if !query.isEmpty {
                Button { query = "" } label: { Image(systemName: "xmark.circle.fill") }.accessibilityLabel("清空")
            }
            if !interfaces {
                Button(check.busy ? "停止" : "刷新") {
                    if check.busy { check.cancel() } else { confirm = true }
                }.disabled(testable.isEmpty || library.updatingCatPaw)
                    .accessibilityIdentifier("catpaw-check")
            }
        }.padding(.horizontal, 16).frame(minHeight: 52)
            .overlay(Capsule().stroke(Color.secondary, lineWidth: 1))
    }

    @ViewBuilder private var subscriptions: some View {
        if documents.isEmpty { Text("没有匹配的接口").foregroundStyle(.secondary) }
        ForEach(documents) { doc in
            Button {
                if library.collection.activeID != doc.id { library.activate(doc.id) }
                dismiss()
            } label: {
                HStack {
                    Label(displayName(doc), systemImage: "link").lineLimit(2)
                    Spacer()
                    if library.collection.activeID == doc.id { Image(systemName: "checkmark") }
                }.padding().background(tintSurface, in: RoundedRectangle(cornerRadius: 16))
            }.buttonStyle(.plain).disabled(library.updatingCatPaw)
        }
    }

    private func displayName(_ document: ConfigurationDocument?) -> String {
        guard let doc = document else { return "当前接口" }
        if doc.name.isEmpty || doc.name.contains("://") { return doc.origin?.host ?? "当前接口" }
        return doc.name
    }

    @ViewBuilder private var stations: some View {
        let shown = matches
        HStack {
            Text("\(displayName(library.collection.active)) · \(shown.count) 个站点")
                .font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
            Spacer()
            Menu {
                Picker("显示范围", selection: $scope) {
                    Text("全部站点").tag(Scope.all)
                    Text(library.focusName).tag(Scope.focused)
                    Text("无需助手").tag(Scope.local)
                    Text("已识别但需要接口").tag(Scope.unresolved)
                }
                if check.total > 0 { Toggle("只看返回内容的站点", isOn: $onlyReturned) }
                Button("搜索来源") { shortcut = .scope }.accessibilityIdentifier("shortcut-scope")
            } label: {
                Image(systemName: scope == .all && !onlyReturned ? "line.3.horizontal.decrease.circle" :
                      "line.3.horizontal.decrease.circle.fill").font(.title3)
            }.accessibilityLabel("筛选与搜索来源")
        }
        if library.updatingCatPaw { ProgressView("正在读取猫源目录") }
        if check.total > 0 {
            Text("首页已检查 \(check.results.count)/\(check.total) · 返回内容 \(check.results.values.filter(\.returnedItems).count) 个")
                .font(.caption).foregroundStyle(.secondary)
            if check.busy { ProgressView(value: Double(check.results.count), total: Double(check.total)) }
        }
        if shown.isEmpty && !library.updatingCatPaw { Text("没有匹配的站点").foregroundStyle(.secondary) }
        LazyVGrid(columns: columns, spacing: 10) {
            ForEach(shown) { site in card(site) }
        }
        if library.catPawURL != nil {
            Button("更新猫源目录") { library.refreshCatPaw() }.disabled(library.updatingCatPaw || library.importing)
            if let note = library.catPawStatus { Text(note).font(.footnote).foregroundStyle(.secondary) }
        }
        if !library.cspSources.isEmpty {
            NavigationLink("CSP 站点") { CSPCenter().toolbar(.visible, for: .navigationBar) }
                .accessibilityIdentifier("source-csp-center")
        }
    }

    private func card(_ site: SourceSite) -> some View {
        let selected = site.key == library.site?.key
        let badge = site.name.first.flatMap { character -> String? in
            character.unicodeScalars.contains { $0.properties.isEmojiPresentation } ? String(character) : nil
        }
        let title = badge == nil || site.name.count == 1 ? site.name : String(site.name.dropFirst()).trimmingCharacters(in: .whitespaces)
        return Button {
            if site.drivePanel != nil { inspect(site); dismiss() }
            else if site.publicCSPHome != nil { browsing = site }
            else { select(site); dismiss() }
        } label: {
            HStack(spacing: 7) {
                Group {
                    if let badge { Text(badge) }
                    else { Image(systemName: site.drivePanel == nil ? "play.fill" : "icloud") }
                }.font(.callout).frame(width: 32, height: 32)
                    .background(Color.indigo.opacity(0.12), in: Circle()).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).font(.subheadline.weight(.medium)).lineLimit(2)
                    Text(detail(site)).font(.caption.monospacedDigit()).lineLimit(2)
                        .foregroundStyle(selected ? Color.white : Color.secondary)
                }.frame(maxWidth: .infinity, alignment: .leading)
                if selected { Image(systemName: "checkmark").font(.footnote.bold()) }
            }.padding(.horizontal, 9).padding(.vertical, 8)
                .frame(maxWidth: .infinity, minHeight: 66, alignment: .leading)
                .foregroundStyle(selected ? Color.white : Color.primary)
                .background(selected ? highlight : tintSurface, in: RoundedRectangle(cornerRadius: 17))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityIdentifier("source-row-\(site.key)")
        .accessibilityAddTraits(selected ? .isSelected : [])
        .disabled(library.updatingCatPaw && site.drivePanel == nil && site.isCatPawCandidate)
        .contextMenu {
            if site.cspBrowseHome != nil {
                Button("在应用内打开网页") { browsing = site }
                Button("站点信息") { inspect(site); dismiss() }
            }
            if site.isHuBan { Button("虎斑网页入口") { inspect(site); dismiss() } }
        }
    }

    private func detail(_ site: SourceSite) -> String {
        if let result = check.results[site.key] {
            if result.returnedItems, let ms = check.durations[site.key] { return "首页 \(ms) ms" }
            return result.label
        }
        if check.busy && site.drivePanel == nil && !site.isCompanion && (site.canLoadCatalog || site.nativePlugin) {
            return "检查中"
        }
        return status(site)
    }
}
