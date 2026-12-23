import SwiftUI
import UniformTypeIdentifiers
import CatTVCore

@MainActor
struct LocalSourceView: View {
    let site: SourceSite?
    let action: LocalSourceAction
    @EnvironmentObject private var playback: PlaybackModel
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @State private var address = ""
    @State private var user = ""
    @State private var label = ""
    @State private var remember = false
    @State private var profiles = EmbyProfile.load()
    @State private var usingPassword: String?
    @State private var connectedProfile: EmbyProfile?
    @State private var pendingDelete: EmbyProfile?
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
                if connection == nil {
                    if action == .emby { savedServers }
                    credentials
                } else { listing }
                if working { ProgressView("正在加载") }
                if let problem { Text(problem).font(.footnote).foregroundStyle(.red) }
            }
            .navigationTitle(connectedProfile?.display ?? site?.name ?? "添加 Emby")
            .confirmationDialog("移除此服务器和本机保存的凭据？", isPresented: Binding(
                get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }
            ), titleVisibility: .visible, presenting: pendingDelete) { profile in
                Button("移除服务器", role: .destructive) {
                    do {
                        try profile.delete()
                        profiles = EmbyProfile.load()
                        if usingPassword == profile.id { usingPassword = nil; secret = ""; remember = false }
                    } catch { problem = error.localizedDescription }
                }
            }
            .onChange(of: address) { _ in resetStoredSecret() }
            .onChange(of: user) { _ in resetStoredSecret() }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { disconnect(); dismiss() } }
                if connection != nil {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("断开") { disconnect() }
                    }
                }
            }
            .task { if address.isEmpty { address = site?.libraryAddress ?? "" } }
            .fileImporter(isPresented: $pickerOpen, allowedContentTypes: UTType.catTVMedia, allowsMultipleSelection: true) { result in
                do { try playback.playFiles(try result.get()); playerOpen = true }
                catch { problem = error.localizedDescription }
            }
            .fullScreenCover(isPresented: $playerOpen, onDismiss: { playback.stop() }) { ExpandedPlayer() }
            .onDisappear { if !playerOpen { disconnect() } }
        }
    }

    private func resetStoredSecret() {
        guard let usingPassword else { return }
        if (try? EmbyProfile.make(address, name: label, user: user, remember: remember).id) != usingPassword {
            secret = ""
            self.usingPassword = nil
            remember = false
        }
    }

    private func use(_ profile: EmbyProfile) {
        address = profile.address
        user = profile.user
        label = profile.label
        remember = profile.remember
        secret = profile.remember ? (PrivateSettings.load(profile.account) ?? "") : ""
        usingPassword = profile.remember ? profile.id : nil
        problem = nil
    }

    @ViewBuilder private var savedServers: some View {
        if !profiles.isEmpty {
            Section("我的 Emby") {
                ForEach(profiles) { profile in
                    HStack {
                        Button {
                            use(profile)
                            if !secret.isEmpty { submit() }
                        } label: {
                            VStack(alignment: .leading) {
                                Label(profile.display, systemImage: "server.rack")
                                Text(profile.user + " · " + profile.address).lineLimit(1)
                                    .foregroundStyle(.secondary).font(.caption)
                            }.privacySensitive()
                        }.buttonStyle(.borderless)
                        Spacer()
                        Menu {
                            Button("编辑") { use(profile) }
                            Button("移除", role: .destructive) { pendingDelete = profile }
                        } label: { Image(systemName: "ellipsis.circle").frame(width: 42, height: 42) }
                    }
                }
            }.disabled(working)
        }
    }

    private func saveServer() {
        do {
            let profile = try EmbyProfile.make(address, name: label, user: user, remember: remember)
            try profile.put(password: secret)
            profiles = EmbyProfile.load()
            usingPassword = remember ? profile.id : nil
            problem = nil
        } catch { problem = error.localizedDescription }
    }

    @ViewBuilder private var credentials: some View {
        Section(action.rawValue) {
            if action == .emby { TextField("服务器名称（可选）", text: $label) }
            if action == .personal {
                Button("选择本地视频或音频") { pickerOpen = true }
            }
            TextField(action == .personal ? "视频、音频或网盘分享" : "服务地址", text: $address)
                .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            if action == .alist || action == .webdav || action == .emby {
                if action == .emby {
                    Text("支持 HTTPS 域名、端口和反向代理路径。浏览媒体库、分季选集和原文件直放。")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                if action != .alist {
                    TextField(action == .emby ? "用户名" : "用户名（可选）", text: $user)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                }
                SecureField(action == .alist ? "访问令牌（可选）" : "密码（可选）", text: $secret)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                if action == .emby {
                    Toggle("在系统钥匙串中记住密码", isOn: $remember)
                    Button("保存服务器") { saveServer() }.disabled(working)
                        .accessibilityIdentifier("save-emby")
                    Text("保存地址和用户名。默认不保存密码，连接时先核对服务器地址。").font(.footnote).foregroundStyle(.secondary)
                } else {
                    Text("凭据仅在本次连接中使用。请确认服务器地址，登录需使用 HTTPS。")
                        .font(.footnote).foregroundStyle(.secondary)
                }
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
                    HStack {
                        Label(file.name, systemImage: file.directory ? "folder" : "play.circle")
                        if !file.directory {
                            let position = ProgressClock.read(progressKey(file))
                            if position > 0 {
                                Spacer()
                                Text(ProgressClock.label(position)).monospacedDigit().font(.caption)
                                    .padding(.horizontal, 10).padding(.vertical, 5)
                                    .background { CatGlassSurface(shape: Capsule()) }
                            }
                        }
                    }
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
                    try library.save(ConfigurationDocument(name: url.host ?? site?.name ?? "CatTV", origin: url, data: imported.data))
                    dismiss()
                }
            case .webdav, .alist:
                let server = try FileLibrary(action: action, address: address, user: user, secret: secret)
                browse("/", using: server)
            case .emby:
                let profile = try EmbyProfile.make(address, name: label, user: user, remember: remember)
                let target = profile.address
                let name = profile.user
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
                        connectedProfile = profile
                        do {
                            try profile.put(password: password)
                            profiles = EmbyProfile.load()
                        } catch { problem = error.localizedDescription }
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
        connectedProfile = nil
        files = []
        path = "/"
        folderNames = [:]
        problem = nil
        secret = ""
        filter = ""
        working = false
    }

    private func start(_ url: URL) throws {
        try playback.playPersonalMedia(url, title: url.lastPathComponent.isEmpty ? (site?.name ?? "CatTV") : url.lastPathComponent)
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

    private func progressKey(_ file: LibraryFile) -> String {
        PrivateSettings.key([action.rawValue, connectedProfile?.id ?? address, user, file.path])
    }

    private func open(_ file: LibraryFile) {
        guard let connection else { return }
        perform {
            let media = try await connection.play(file)
            try Task.checkCancellation()
            try await playback.playLibraryMedia(media, title: file.name, progressKey: progressKey(file))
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
