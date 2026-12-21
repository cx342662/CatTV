import SwiftUI
import CatTVCore

struct PluginSourceView: View {
    let site: SourceSite
    let openSettings: () -> Void
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @State private var scan = false
    @State private var checking = false
    @State private var problem: String?
    @State private var job: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            List {
                Section("站点依赖") {
                    Text(site.pluginKind)
                    if site.needsPlugin {
                        Text("请在同一 Wi-Fi 下用 CatTV 连接助手打开相同配置，扫码后直接进入此站点。")
                        Button { scan = true } label: { Label("连接并打开站点", systemImage: "qrcode.viewfinder") }
                            .disabled(library.importing).accessibilityIdentifier("pair-plugin")
                        if library.importing { ProgressView("正在核对站点") }
                        if let problem { Text(problem).foregroundStyle(.red) }
                    } else {
                        Text("当前版本无法执行此插件。可导入站点提供的兼容接口或配置文件。")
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
                .onDisappear { if !scan { job?.cancel() } }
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
