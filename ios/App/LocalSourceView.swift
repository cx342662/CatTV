import SwiftUI
import UniformTypeIdentifiers
import CatTVCore

@MainActor
struct LocalSourceView: View {
    let site: SourceSite
    let action: LocalSourceAction
    @EnvironmentObject private var playback: PlaybackModel
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @State private var address = ""
    @State private var user = ""
    @State private var secret = ""
    @State private var connection: FileLibrary?
    @State private var path = "/"
    @State private var files = [LibraryFile]()
    @State private var more = false
    @State private var page = 1
    @State private var problem: String?
    @State private var working = false
    @State private var job: Task<Void, Never>?
    @State private var playerOpen = false
    @State private var pickerOpen = false
    @State private var filter = ""

    var body: some View {
        NavigationStack {
            List {
                if connection == nil { credentials } else { listing }
                if working { ProgressView("正在加载") }
                if let problem { Text(problem).font(.footnote).foregroundStyle(.red) }
            }
            .navigationTitle(site.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { job?.cancel(); dismiss() } }
                if connection != nil {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("断开") {
                            job?.cancel()
                            connection = nil
                            files = []
                            path = "/"
                            problem = nil
                            secret = ""
                            filter = ""
                            working = false
                        }
                    }
                }
            }
            .task { if address.isEmpty { address = site.libraryAddress ?? "" } }
            .fileImporter(isPresented: $pickerOpen, allowedContentTypes: [.movie, .video, .audio]) { result in
                do { try start(try result.get()) }
                catch { problem = error.localizedDescription }
            }
            .fullScreenCover(isPresented: $playerOpen, onDismiss: { playback.stop() }) { ExpandedPlayer() }
            .onDisappear { if !playerOpen { job?.cancel() } }
        }
    }

    @ViewBuilder private var credentials: some View {
        Section(action.rawValue) {
            if action == .personal {
                Button("选择本地视频或音频") { pickerOpen = true }
            }
            TextField(action == .personal ? "视频或音频直链" : "服务地址", text: $address)
                .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            if action == .alist || action == .webdav {
                if action == .webdav {
                    TextField("用户名（可选）", text: $user).textInputAutocapitalization(.never).autocorrectionDisabled()
                }
                SecureField(action == .webdav ? "密码（可选）" : "访问令牌（可选）", text: $secret)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                Text("凭据仅在本次连接中使用。请确认服务器地址，登录需使用 HTTPS。")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Button(action == .personal ? "播放" : action == .catalog ? "导入接口" : "连接") { submit() }
                .disabled(working || ConfigurationImport.clean(address).isEmpty)
        }
    }

    @ViewBuilder private var listing: some View {
        Section(path) {
            if path != "/" {
                Button("返回上一级") {
                    let parent = (path as NSString).deletingLastPathComponent
                    browse(parent.isEmpty ? "/" : parent)
                }
            }
            TextField("筛选当前目录已加载的文件", text: $filter)
            ForEach(files.filter { filter.isEmpty || $0.name.localizedCaseInsensitiveContains(filter) }) { file in
                Button {
                    if file.directory { browse(file.path) } else { open(file) }
                } label: {
                    Label(file.name, systemImage: file.directory ? "folder" : "play.circle")
                }
            }
            if files.isEmpty && !working { Text("此目录没有可显示的媒体文件。").foregroundStyle(.secondary) }
            if more { Button("加载更多") { browse(path, page: page + 1) } }
        }.disabled(working)
    }

    private func submit() {
        problem = nil
        do {
            switch action {
            case .personal:
                try start(ConfigurationImport.address(address))
            case .catalog:
                let url = try ConfigurationImport.address(address)
                perform {
                    let data = try await ConfigurationRepository().loadData(from: url)
                    let imported = try ConfigurationImport.prepare(data, origin: url)
                    let parsed = try SourceConfiguration.decode(imported.data, baseURL: url)
                    guard parsed.sites.contains(where: \.canLoadCatalog) else { throw SourceError.invalidConfiguration("未发现兼容的采集接口。") }
                    try Task.checkCancellation()
                    try library.save(ConfigurationDocument(name: url.host ?? site.name, origin: url, data: imported.data))
                    dismiss()
                }
            case .webdav, .alist:
                let server = try FileLibrary(action: action, address: address, user: user, secret: secret)
                browse("/", using: server)
            }
        } catch { problem = error.localizedDescription }
    }

    private func start(_ url: URL) throws {
        try playback.playPersonalMedia(url, title: url.lastPathComponent.isEmpty ? site.name : url.lastPathComponent)
        playerOpen = true
    }

    private func browse(_ folder: String, page requested: Int = 1, using candidate: FileLibrary? = nil) {
        guard let server = candidate ?? connection else { return }
        perform {
            let result = try await server.list(folder, page: requested)
            try Task.checkCancellation()
            connection = server
            secret = ""
            path = folder
            page = requested
            more = result.more
            if requested == 1 { filter = ""; files = [] }
            var seen = Set(files.map(\.id))
            files.append(contentsOf: result.files.filter { seen.insert($0.id).inserted })
        }
    }

    private func open(_ file: LibraryFile) {
        guard let connection else { return }
        perform {
            let media = try await connection.play(file)
            try Task.checkCancellation()
            try await playback.playLibraryMedia(media, title: file.name)
            playerOpen = true
        }
    }

    private func perform(_ action: @escaping @MainActor () async throws -> Void) {
        job?.cancel()
        working = true
        problem = nil
        job = Task { @MainActor in
            defer { if !Task.isCancelled { working = false } }
            do { try await action() }
            catch { if !Task.isCancelled { problem = ConfigurationImport.errorMessage(error) } }
        }
    }
}
