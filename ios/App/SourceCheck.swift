import SwiftUI
import CatTVCore

@MainActor
final class SourceCheck: ObservableObject {
    enum Result: Equatable, Sendable {
        case videos(Int)
        case categories(Int)
        case empty
        case failed(String)
        var label: String {
            switch self {
            case .videos(let count): return "首页 \(count) 项"
            case .categories(let count): return "分类 \(count) 个"
            case .empty: return "首页无数据"
            case .failed(let reason): return reason
            }
        }
        var returnedItems: Bool {
            switch self {
            case .videos, .categories: return true
            default: return false
            }
        }
    }

    @Published private(set) var results: [String: Result] = [:]
    @Published private(set) var durations: [String: Int] = [:]
    @Published private(set) var busy = false
    @Published private(set) var total = 0
    private let repository = CatalogRepository(localPython: LocalPythonRuntime.shared)
    private var job: Task<Void, Never>?
    private var generation = UUID()

    func start(_ sites: [SourceSite]) {
        cancel()
        let sources = sites.filter { $0.canLoadCatalog || $0.nativePlugin }
        results = [:]
        durations = [:]
        total = sources.count
        guard total > 0 else { return }
        busy = true
        let expected = generation
        let catalog = repository
        job = Task { [weak self] in
            await withTaskGroup(of: (String, Result, Int).self) { group in
                let limit = min(2, sources.count)
                for site in sources.prefix(limit) {
                    group.addTask { await Self.measure(site, catalog) }
                }
                var next = limit
                for await (key, result, milliseconds) in group {
                    guard !Task.isCancelled, let self, self.generation == expected else {
                        group.cancelAll()
                        break
                    }
                    self.durations[key] = milliseconds
                    self.results[key] = result
                    if next < sources.count {
                        let site = sources[next]
                        next += 1
                        group.addTask { await Self.measure(site, catalog) }
                    }
                }
            }
            if let self, self.generation == expected { self.busy = false }
        }
    }

    func reset() {
        cancel()
        results = [:]
        durations = [:]
        total = 0
    }

    func cancel() {
        generation = UUID()
        job?.cancel()
        job = nil
        busy = false
    }

    nonisolated private static func measure(_ site: SourceSite, _ catalog: CatalogRepository) async -> (String, Result, Int) {
        let started = ProcessInfo.processInfo.systemUptime
        let (key, result) = await inspect(site, catalog)
        let elapsed = ProcessInfo.processInfo.systemUptime - started
        return (key, result, max(1, Int((elapsed * 1000).rounded())))
    }

    nonisolated private static func inspect(_ site: SourceSite, _ catalog: CatalogRepository) async -> (String, Result) {
        do {
            try Task.checkCancellation()
            var checked = site
            checked.timeout = min(site.timeout ?? 10, 10)
            let response = try await catalog.request(site: checked, query: CatalogQuery())
            if !response.videos.isEmpty { return (site.key, .videos(response.videos.count)) }
            if !response.categories.isEmpty { return (site.key, .categories(response.categories.count)) }
            return (site.key, .empty)
        } catch SourceError.httpStatus(let status) {
            return (site.key, .failed("HTTP \(status)"))
        } catch let error as URLError where error.code == .timedOut {
            return (site.key, .failed("连接超时"))
        } catch {
            return (site.key, .failed("读取失败"))
        }
    }
}

struct SourceCheckBar: View {
    let sites: [SourceSite]
    @ObservedObject var check: SourceCheck
    @Binding var onlyReturned: Bool
    @State private var confirm = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Button { if check.busy { check.cancel() } else { confirm = true } } label: {
                    Label(check.busy ? "停止检查" : "检查站点首页", systemImage: check.busy ? "stop.circle" : "checkmark.circle")
                }.buttonStyle(.borderless)
                if check.total > 0 {
                    Spacer()
                    Text("\(check.results.count)/\(check.total)").font(.caption.monospacedDigit())
                }
            }
            if check.busy { ProgressView(value: Double(check.results.count), total: Double(check.total)) }
            if check.total > 0 {
                Toggle("只看返回内容的站点", isOn: $onlyReturned)
                    .font(.subheadline)
                Text("有片单或分类 \(check.results.values.filter(\.returnedItems).count) 个。尚未测试每部影片的播放。")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .confirmationDialog("检查当前配置的站点首页？", isPresented: $confirm, titleVisibility: .visible) {
            Button("开始检查") {
                onlyReturned = false
                check.start(sites)
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("将逐个访问支持的站点，已配对的站点会调用连接助手。只读取首页，不会自动播放。")
        }
    }
}
