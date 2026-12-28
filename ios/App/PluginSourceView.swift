import SwiftUI
import CatTVCore

struct PluginSourceView: View {
    let site: SourceSite
    let openSettings: () -> Void
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @State private var scan = false
    @State private var home = ""
    @State private var sharing = ""
    @State private var playing = false
    @EnvironmentObject private var playback: PlaybackModel
    @State private var checking = false
    @State private var problem: String?
    @State private var job: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            List {
                if site.isHuBan {
                    Section("虎斑网页入口") {
                        TextField("站点主页地址", text: $home)
                            .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                            .accessibilityIdentifier("huban-home")
                        Button("验证主页并打开") { bind(home) }
                            .disabled(checking || ConfigurationImport.clean(home).isEmpty)
                        if site.huBanHome != nil {
                            Button("恢复订阅中的地址") { bind(nil) }.disabled(checking)
                        }
                        if checking { ProgressView("正在检查首页和影片目录") }
                        if let problem { Text(problem).foregroundStyle(.red).font(.footnote) }
                        Text("使用站点提供的主页地址，仅保存在此配置。请勿填写账号、密码或订阅密钥。")
                            .foregroundStyle(.secondary).font(.footnote)
                    }
                    Section("网盘分享") {
                        TextField("粘贴网盘分享链接", text: $sharing, axis: .vertical)
                            .textInputAutocapitalization(.never).autocorrectionDisabled().lineLimit(1...3)
                        let links = CloudShare.extract(sharing)
                        DriveOptions(links: links, playing: $playing)
                        if links.isEmpty && !sharing.isEmpty { Text("没有识别到支持的网盘分享地址。").font(.footnote) }
                    }
                }
                Section("站点依赖") {
                    Text(site.pluginKind)
                    if site.isPythonSource {
                        if let url = site.pythonScriptURL(origin: library.collection.active?.origin) {
                            Text("只读取 \(url.host ?? "本站") 的 PY 文本，识别同源 HTTPS 请求规则。请仅使用你信任的站点。")
                                .font(.footnote).foregroundStyle(.secondary)
                            Button("读取规则并验证首页") {
                                checking = true
                                problem = nil
                                job = Task { @MainActor in
                                    defer { checking = false }
                                    do {
                                        try await library.openPython(site)
                                        dismiss()
                                    } catch {
                                        if !Task.isCancelled { problem = ConfigurationImport.errorMessage(error) }
                                    }
                                }
                            }.disabled(checking || library.importing || library.updatingCatPaw)
                            if checking { ProgressView("正在检查 PY 规则和首页") }
                            if let problem { Text(problem).foregroundStyle(.red).font(.footnote) }
                        } else {
                            Text("此 PY 源需要额外依赖或其他服务。可导入站点提供的兼容接口。")
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                    } else if site.type == 3 && !site.isHuBan {
                        Text("网盘扫码只授权访问文件。插件站点还需要兼容的播放接口或已配对的助手。")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                    if let url = site.publicCSPHome {
                        NavigationLink("在应用内查看网盘线路") { CSPWebsite(home: url, title: site.name) }
                        Link(destination: url) { Label("在浏览器中打开", systemImage: "safari") }
                        Text("可从网页打开公开分享。选集与播放取决于网盘授权。")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                    if site.needsPlugin {
                        savedRoutes
                        NavigationLink("匹配兼容接口") { CSPCenter() }
                        if let original = library.cspSources.first(where: { $0.key == site.key }) {
                            NavigationLink("手动绑定点播接口") { CSPEndpointView(site: original, targets: []) }
                        }
                        Text("请在同一 Wi-Fi 下用 CatTV 连接助手打开相同配置，扫码后直接进入此站点。")
                        Button { scan = true } label: { Label("连接并打开站点", systemImage: "qrcode.viewfinder") }
                            .disabled(library.importing).accessibilityIdentifier("pair-plugin")
                        if library.importing { ProgressView("正在核对站点") }
                        if !site.isHuBan, let problem { Text(problem).foregroundStyle(.red) }
                    } else if !site.isHuBan && !site.isPythonSource {
                        Text("本站需要插件解析影片。iOS 当前没有对应的执行环境，登录网盘不能启用插件。请在配置中心导入站点提供的兼容接口。")
                    }
                    Text(site.pluginDiagnostic).font(.footnote).textSelection(.enabled)
                    ShareLink(item: site.pluginDiagnostic) { Label("分享格式信息（不含地址）", systemImage: "square.and.arrow.up") }
                }
                let links = site.endpointCandidates(baseURL: library.collection.active?.origin)
                if !links.isEmpty {
                    Section("候选接口") {
                        Text("点选后会访问所示服务器。仅在确认是兼容配置或采集接口后保存，原配置会保留。").font(.footnote)
                        ForEach(Array(links.enumerated()), id: \.offset) { index, url in
                            Button("检测地址 \(index + 1) · \(url.host ?? "")") { check(url) }
                                .accessibilityIdentifier("plugin-check-\(index)")
                                .disabled(checking)
                        }
                        if checking { ProgressView("正在检测") }
                        if !site.needsPlugin, let problem { Text(problem).foregroundStyle(.red) }
                    }
                }
                Button("前往配置中心") { dismiss(); openSettings() }
            }.navigationTitle(site.name).navigationBarTitleDisplayMode(.inline)
                .toolbar { Button("关闭") { dismiss() } }
                .fullScreenCover(isPresented: $playing, onDismiss: { playback.stop() }) { ExpandedPlayer() }
                .sheet(isPresented: $scan) {
                    QRScannerSheet { code in
                        job?.cancel()
                        problem = nil
                        job = Task { @MainActor in
                            do {
                                try await library.pairCurrentSubscription(code: code, requiring: site.key)
                                guard let route = library.configuration?.sites.first(where: { $0.key == site.key && $0.isCompanion }) else { return }
                                library.select(route)
                                dismiss()
                            } catch { if !Task.isCancelled { problem = error.localizedDescription } }
                        }
                    }
                }
                .onAppear { if home.isEmpty { home = site.huBanHome?.absoluteString ?? "" } }
                .onDisappear { if !scan { job?.cancel() } }
        }
    }

    @ViewBuilder private var savedRoutes: some View {
        let options = library.collection.savedEndpoints(for: site)
        if options.isEmpty {
            Text("其他已保存配置中未找到同站点的兼容接口。").font(.footnote).foregroundStyle(.secondary)
        } else {
            ForEach(options.map { $0.document }) { document in
                Button("验证并使用「" + document.name + "」的同站接口") {
                    job?.cancel()
                    checking = true
                    problem = nil
                    job = Task { @MainActor in
                        defer { checking = false }
                        do {
                            try await library.openSavedEndpoint(for: site, documentID: document.id)
                            dismiss()
                        } catch {
                            if !Task.isCancelled { problem = ConfigurationImport.errorMessage(error) }
                        }
                    }
                }.disabled(checking || library.importing || library.updatingCatPaw)
            }
            if checking && !site.isHuBan { ProgressView("正在验证站点目录") }
        }
    }

    private func bind(_ value: String?) {
        checking = true
        problem = nil
        job = Task { @MainActor in
            defer { checking = false }
            do {
                try await library.setHuBanHome(value, for: site)
                dismiss()
            } catch is CancellationError {} catch {
                problem = ConfigurationImport.errorMessage(error)
            }
        }
    }

    private func check(_ url: URL) {
        checking = true
        problem = nil
        job = Task { @MainActor in
            defer { checking = false }
            do {
                let data = try await ConfigurationRepository().loadData(from: url)
                let result = try ConfigurationImport.prepare(data, origin: url)
                let config = try SourceConfiguration.decode(result.data, baseURL: url)
                guard config.sites.contains(where: \.canLoadCatalog) else {
                    throw SourceError.invalidConfiguration("该地址未返回可用的点播接口。")
                }
                try Task.checkCancellation()
                let name = site.name + " · 直连"
                try library.save(ConfigurationDocument(name: name, origin: url, data: result.data))
                dismiss()
            } catch {
                if !Task.isCancelled { problem = ConfigurationImport.errorMessage(error) }
            }
        }
    }
}
