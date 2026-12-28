import SwiftUI
import CatTVCore

struct CSPCenter: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var playback: PlaybackModel
    @StateObject private var check = SourceCheck()
    @State private var all = false
    @State private var unresolvedOnly = false
    @State private var scan = false
    @State private var keyword = ""
    @State private var code = ""
    @State private var address = ""
    @State private var targets: [SourceSite] = []
    @State private var selected: SourceSite?
    @State private var message: String?
    @State private var job: Task<Void, Never>?
    @State private var loading = false

    private func status(_ current: SourceSite) -> String {
        if current.isCompanion { return "连接助手" }
        if current.publicCSPHome != nil { return "网页入口" }
        if current.isCatPawServer { return "猫爪服务" }
        if current.isCatPawDirectory { return current.catPawHasEpisodes ? "猫源选集" : "猫源网盘" }
        if current.drivePanel == .configuration { return "网盘授权" }
        if current.nativePlugin || current.localAction != nil { return "本机入口" }
        return current.canLoadCatalog ? "点播接口" : "需要插件"
    }

    var body: some View {
        let originals = library.cspSources
        let active = library.configuration?.sites ?? []
        let map = Dictionary(uniqueKeysWithValues: active.map { ($0.key,$0) })
        let missing = originals.filter { map[$0.key]?.needsPlugin == true }.count
        List {
            Section {
                Text("共 \(originals.count) 个站点 · \(missing) 个仍需要插件")
                    .font(.headline).foregroundStyle(.primary)
                Text("入口数不代表可播放数量。检测首页可查看哪些站点实际返回了内容。")
                    .font(.footnote).foregroundStyle(.secondary)
                SourceCheckBar(sites: originals.compactMap { map[$0.key] }, check: check, onlyReturned: $onlyReturned)
                Toggle("只看需要插件的站点", isOn: $unresolvedOnly)
                    .onChange(of: unresolvedOnly) { value in if value { onlyReturned = false } }
                if let message { Text(message).font(.footnote).foregroundStyle(.secondary) }
            }
            if library.pairedCount > 0 {
                Section {
                    Text("助手已接入 \(library.pairedCount) 个站点")
                    Button("断开并恢复本机线路", role: .destructive) {
                        playback.stop()
                        check.cancel()
                        library.disconnectCompanion()
                        message = nil
                    }
                }
            } else {
                Section {
                    Picker("匹配范围", selection: $all) {
                        Text("补齐缺少的站点").tag(false)
                        Text("全部 CSP").tag(true)
                    }.pickerStyle(.segmented)
                    Button { scan = true } label: { Label("扫描助手配对码", systemImage: "qrcode.viewfinder") }
                    DisclosureGroup("粘贴配对码") {
                        SecureField("连接助手配对码", text: $code).textInputAutocapitalization(.never).autocorrectionDisabled()
                        Button("配对并匹配") { pair(code) }.disabled(code.isEmpty)
                    }
                    Text("仅连接你信任的助手。只接入标识与名称都吻合的站点，未匹配的保持原样。")
                        .font(.footnote).foregroundStyle(.secondary)
                } header: { Text("连接助手") }
                .disabled(library.importing || library.updatingCatPaw || loading)
                endpointSection
            }
            Section("站点") {
                ForEach(originals) { original in
                    if let site = map[original.key],
                       (!unresolvedOnly || site.needsPlugin),
                       (!onlyReturned || check.results[site.key]?.returnedItems == true),
                       (keyword.isEmpty || original.name.localizedCaseInsensitiveContains(keyword) || original.api.localizedCaseInsensitiveContains(keyword)) {
                        Button { selected = original } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(original.name).foregroundStyle(.primary)
                                    if original.api.range(of: #"^csp_[a-zA-Z0-9_]{1,80}$"#, options: .regularExpression) != nil {
                                        Text(original.api).font(.caption2).foregroundStyle(.secondary)
                                    }
                                }
                                Spacer()
                                VStack(alignment: .trailing) {
                                    Text(status(site)).font(.caption).foregroundStyle(.secondary)
                                    if let result = check.results[site.key] {
                                        Text(result.label).font(.caption2).foregroundStyle(.secondary)
                                    }
                                }
                                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.secondary)
                            }.contentShape(Rectangle())
                        }.buttonStyle(.plain).accessibilityIdentifier("csp-site-" + site.key)
                    }
                }
            }
        }
        .navigationTitle("CSP 站点").navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button("完成") { dismiss() }.accessibilityIdentifier("close-csp-center")
            }
        }
        .searchable(text: $keyword, prompt: "站点名称或 CSP 类名")
        .sheet(isPresented: $scan) { QRScannerSheet { pair($0) } }
        .sheet(item: $selected) { site in
            NavigationStack { CSPEndpointView(site: site, targets: targets) }
        }
        .onChange(of: onlyReturned) { value in if value { unresolvedOnly = false } }
        .onChange(of: active) { _ in check.reset(); onlyReturned = false }
        .onChange(of: library.collection.activeID) { _ in targets = []; selected = nil }
        .onDisappear { job?.cancel(); check.cancel() }
    }

    @State private var onlyReturned = false

    private var endpointSection: some View {
        let matches = library.cspMatches(targets: targets, includeNative: all)
        return Section {
            Menu("从已保存配置匹配") {
                ForEach(library.collection.documents) { doc in
                    Button(doc.name) {
                        targets = ((try? doc.configuration().sites) ?? []).filter(\.isCSPEndpoint)
                        message = targets.isEmpty ? "所选配置里没有兼容点播接口。" : nil
                    }
                }
            }
            TextField("猫爪 /config 或点播配置地址", text: $address)
                .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button("读取接口") { load() }.disabled(address.isEmpty || loading)
            if loading { ProgressView("正在读取") }
            if !targets.isEmpty {
                DisclosureGroup("可匹配 \(matches.count) 个 · 可选接口 \(targets.count) 个") {
                    ForEach(matches) { row in
                        VStack(alignment: .leading) {
                            Text(row.source.name)
                            Text("→ " + row.target.name).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                }
                if matches.isEmpty {
                    Text("未找到唯一匹配。可在下方点选站点，手动指定对应接口。")
                        .font(.footnote).foregroundStyle(.secondary)
                } else {
                    Button("应用 \(matches.count) 个匹配") {
                        do {
                            try library.changeCSP { try $0.bindCSP(matches) }
                            message = "已匹配 \(matches.count) 个站点，原配置已保留。"
                            targets = []
                        } catch { message = error.localizedDescription }
                    }
                }
            }
            if let doc = library.collection.active, library.cspSources.contains(where: { doc.boundEndpoint(for: $0) != nil }) {
                Button("恢复订阅中的所有接口", role: .destructive) {
                    do { try library.changeCSP { $0.resetCSP() }; message = "已恢复订阅中的站点。" }
                    catch { message = error.localizedDescription }
                }
            }
        } header: { Text("兼容接口") } footer: {
            Text("只添加你信任的服务。匹配后会向该接口发送片名和播放请求，不会上传原始订阅。")
        }
        .disabled(library.importing || library.updatingCatPaw || loading)
    }


    private func pair(_ text: String) {
        code = ""
        message = nil
        job?.cancel()
        job = Task { @MainActor in
            do {
                try await library.pairCurrentSubscription(code: text, all: all)
                message = "已连接 \(library.pairedCount) 个站点，可检查首页和搜索结果。"
                targets = []
            } catch { if !Task.isCancelled { message = error.localizedDescription } }
        }
    }

    private func load() {
        let expected = library.collection.activeID
        loading = true
        message = nil
        targets = []
        job?.cancel()
        job = Task { @MainActor in
            defer { loading = false }
            do {
                let sites = try await library.loadCSPList(address)
                try Task.checkCancellation()
                guard library.collection.activeID == expected else { return }
                targets = sites
                address = ""
            } catch { if !Task.isCancelled { message = error.localizedDescription } }
        }
    }
}

struct CSPEndpointView: View {
    let site: SourceSite
    let targets: [SourceSite]
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @State private var address = ""
    @State private var type = 1
    @State private var message: String?
    @State private var job: Task<Void, Never>?
    @State private var loading = false

    var body: some View {
        List {
            if let panel = site.drivePanel {
                NavigationLink {
                    DriveCenter(panel: panel)
                } label: {
                    Label(panel == .configuration ? "网盘授权与线路排序" : "我的网盘", systemImage: "icloud")
                }
            }
            Section("订阅站点") {
                if let current = library.configuration?.sites.first(where: { $0.key == site.key }),
                   let home = current.publicCSPHome {
                    NavigationLink("在应用内查看网盘线路") { CSPWebsite(home: home, title: site.name) }
                    Link("在浏览器中打开", destination: home)
                }
                Text(site.pluginDiagnostic).font(.footnote).textSelection(.enabled)
                if let current = library.configuration?.sites.first(where: { $0.key == site.key }), current.isCompanion {
                    Text("当前由连接助手提供。断开助手后可更换接口。")
                }
                if let target = library.collection.active?.boundEndpoint(for: site) {
                    Text("已绑定 · " + target.name)
                    Button("恢复订阅接口", role: .destructive) {
                        do {
                            try library.changeCSP { try $0.bindCSP(site, to: nil) }
                            dismiss()
                        } catch { message = error.localizedDescription }
                    }.disabled(loading || library.pairedCount > 0)
                }
                if let message { Text(message).font(.footnote).foregroundStyle(.red) }
                if loading { ProgressView("正在验证接口") }
            }
            if library.pairedCount == 0 {
                Section {
                    TextField("点播接口或 /spider/模块/3", text: $address)
                        .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                    Picker("接口类型", selection: $type) {
                        Text("JSON").tag(1)
                        Text("XML").tag(0)
                        Text("Type 4").tag(4)
                    }.pickerStyle(.segmented)
                    Button("验证并绑定") {
                        do {
                            let url = try ConfigurationImport.address(address)
                            bind(try CSPRouting.direct(url, type: type, name: site.name))
                        } catch { message = error.localizedDescription }
                    }.disabled(address.isEmpty)
                } header: { Text("单站接口") } footer: {
                    Text("仅使用可信接口。首页返回影片或分类后才会保存，原始订阅保持不变。")
                }.disabled(loading)
                if !targets.isEmpty {
                    Section("选择接口并验证") {
                        ForEach(targets) { target in Button(target.name) { bind(target) } }
                    }.disabled(loading)
                }
            }
        }
        .navigationTitle(site.name).navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } } }
        .onDisappear { job?.cancel() }
    }

    private func bind(_ target: SourceSite) {
        guard !loading, let expected = library.collection.active else { return }
        loading = true
        message = nil
        job = Task { @MainActor in
            defer { loading = false }
            do {
                let page = try await CatalogRepository().request(site: target, query: CatalogQuery())
                try Task.checkCancellation()
                guard !page.categories.isEmpty || !page.videos.isEmpty else {
                    message = "该接口没有返回影片或分类，未修改站点。"
                    return
                }
                guard library.collection.active == expected else {
                    message = "配置已更改，请重新选择站点。"
                    return
                }
                try library.changeCSP { try $0.bindCSP(site, to: target) }
                dismiss()
            } catch { if !Task.isCancelled { message = error.localizedDescription } }
        }
    }
}
