import SwiftUI
import CatTVCore

struct LocalPythonReviewSheet: View {
    let review: PythonReview
    let installed: () -> Void
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @State private var approved: Set<String> = []
    @State private var running: Task<Void, Never>?
    @State private var problem: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(review.title).font(.headline)
                    Text("本地 Python · \(review.source.utf8.count) 字节")
                    Text("导入后，打开这个站点时会运行脚本。只运行你信任的文件。脚本保存在本机，删除配置时一并移除。")
                }
                Section {
                    if review.domains.isEmpty {
                        Text("未发现可授权的 HTTPS 域名，将离线运行。")
                    }
                    ForEach(review.domains, id: \.self) { domain in
                        Toggle(domain, isOn: Binding(get: { approved.contains(domain) }, set: { allow in
                            if allow { approved.insert(domain) } else { approved.remove(domain) }
                        }))
                    }
                } header: { Text("允许访问的域名") } footer: {
                    Text("默认离线。脚本可以向选中的域名发送数据，包括搜索词和选集信息。不要运行含私人密钥、账号或 Cookie 的文件。")
                }
                if let problem { Text(problem).foregroundStyle(.red) }
                if running != nil { ProgressView("正在检查 Spider 和依赖") }
                Button("信任并运行此 PY") {
                    problem = nil
                    running = Task { @MainActor in
                        defer { running = nil }
                        do {
                            try await library.installLocalPython(review, domains: approved)
                            installed()
                        } catch is CancellationError {
                            problem = "导入已取消。如已切换配置，请重新选择脚本。"
                        } catch {
                            problem = ConfigurationImport.errorMessage(error)
                        }
                    }
                }.accessibilityIdentifier("python-run-approved")
            }.disabled(running != nil)
                .navigationTitle("运行本地 PY")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("取消") { running?.cancel(); dismiss() }
                    }
                }
                .onDisappear { running?.cancel() }
        }
    }
}
