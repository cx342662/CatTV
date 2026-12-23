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
    @State private var folderNames: [String: String] = [:]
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
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { disconnect(); dismiss() } }
                if connection != nil {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("断开") { disconnect() }
                    }
                }
            }
            .task { if address.isEmpty { address = site.libraryAddress ?? "" } }
            .fileImporter(isPresented: $pickerOpen, allowedContentTypes: UTType.catTVMedia, allowsMultipleSelection: true) { result in
                do { try playback.playFiles(try result.get()); playerOpen = true }
                catch { problem = error.localizedDescription }
            }
            .fullScreenCover(isPresented: $playerOpen, onDismiss: { playback.stop() }) { ExpandedPlayer() }
            .onDisappear { if !playerOpen { disconnect() } }
        }
    }

    @ViewBuilder private var credentials: some View {
        Section(action.rawValue) {
            if action == .personal {
                Button("选择本地视频或音频") { pickerOpen = true }
            }
            TextField(action == .personal ? "视频、音频或网盘分享" : "服务地址", text: $address)
                .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            if action == .alist || action == .webdav || action == .emby {
                if action == .emby {
                    Text("请输入自己的 Emby 服务器 HTTPS 地址。支持浏览媒体库、选集和原文件直放，格式需与系统播放器兼容。")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                if action != .alist {
                    TextField(action == .emby ? "用户名" : "用户名（可选）", text: $user)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                }
                SecureField(action == .alist ? "访问令牌（可选）" : "密码（可选）", text: $secret)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                Text("凭据仅在本次连接中使用。请确认服务器地址，登录需使用 HTTPS。")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            let links = action == .personal ? CloudShare.extract(address) : []
            if !links.isEmpty {
                DriveOptions(links: links, playing: $playerOpen)
            } else {
                Button(action == .personal ? "播放" : action == .catalog ? "导入接口" : "连接") { submit() }
                    .disabled(working || ConfigurationImport.clean(address).isEmpty)
            }
        }
    }

    @ViewBuilder private var listing: some View {
        Section(folderNames[path] ?? (action == .emby ? "媒体库" : path)) {
            if path != "/" {
                Button("返回上一级") {
                    let parent = (path as NSString).deletingLastPathComponent
                    browse(parent.isEmpty ? "/" : parent)
                }
            }
            TextField("筛选当前目录已加载的文件", text: $filter)
            ForEach(files.filter { filter.isEmpty || $0.name.localizedCaseInsensitiveContains(filter) }) { file in
                Button {
                    if file.directory {
                        if action == .emby { folderNames[file.path] = file.name }
                        browse(file.path)
                    } else { open(file) }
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
            case .personal, .shares:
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
            case .emby:
                let target = address
                let name = user
                let password = secret
                secret = ""
                perform {
                    let server = try await FileLibrary.connectEmby(address: target, user: name, password: password)
                    guard !Task.isCancelled else {
                        Task { await server.disconnect() }
                        return
                    }
                    connection = server
                    do {
                        let result = try await server.list()
                        try Task.checkCancellation()
                        files = result.files
                        more = result.more
                    } catch {
                        if !Task.isCancelled {
                            connection = nil
                            Task { await server.disconnect() }
                        }
                        throw error
                    }
                }
            }
        } catch { problem = error.localizedDescription }
    }

    private func disconnect() {
        job?.cancel()
        if let previous = connection { Task { await previous.disconnect() } }
        connection = nil
        files = []
        path = "/"
        folderNames = [:]
        problem = nil
        secret = ""
        filter = ""
        working = false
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
            catch SourceError.httpStatus(401) where self.action == .emby {
                if !Task.isCancelled {
                    disconnect()
                    problem = "Emby 登录失败或登录已过期，请检查账号后重新连接。"
                }
            }
            catch { if !Task.isCancelled { problem = ConfigurationImport.errorMessage(error) } }
        }
    }
}
