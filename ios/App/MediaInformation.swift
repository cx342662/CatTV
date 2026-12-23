import CatTVCore
import SwiftUI

@MainActor
final class MediaInformation: ObservableObject {
    struct Selection: Codable {
        var ref: TMDBRef?
        var season: Int?
        var originalOnly = false
        var manualSeason = false
    }
    @Published private(set) var choice = Selection()
    @Published private(set) var details: TMDBItem?
    @Published private(set) var episodeNames = [Int: String]()
    @Published private(set) var seasons = [Int]()
    @Published private(set) var issue: String?
    @Published private(set) var busy = false
    private var key = ""
    private var video: Video?
    private var generation = UUID()
    private var worker: Task<Void, Never>?
    private let preferences: UserDefaults
    static let account = "tmdb.token"

    init(preferences: UserDefaults = .standard) { self.preferences = preferences }

    var selected: Int? { choice.season }
    var filter: Int? { seasons.isEmpty ? nil : selected }
    var options: [Int] { Set(seasons + (details?.seasons.map(\.id) ?? [])).sorted() }
    var seasonInfo: TMDBItem.Season? { details?.seasons.first { $0.id == selected } }

    func attach(_ item: Video, site: SourceSite?, recent: String?) {
        let id = PrivateSettings.key([site.map(LibraryIdentity.source) ?? "", item.id])
        let storage = "CatTV.metadata." + id
        if key == storage, video == item { return }
        key = storage
        video = item
        seasons = item.availableSeasons
        choice = preferences.data(forKey: storage).flatMap { try? JSONDecoder().decode(Selection.self, from: $0) } ?? Selection()
        if !choice.manualSeason {
            let last: Int? = item.lines.lazy.compactMap { line -> Int? in
                guard let episode = line.episodes.first(where: { $0.address == recent }) else { return nil }
                return item.seasonNumber(of: episode, in: line)
            }.first
            choice.season = last ?? item.seasonHint ?? MediaSeason.number(item.name) ?? (seasons.count == 1 ? seasons.first : nil)
        }
        details = nil
        reload()
    }

    func select(_ reference: TMDBRef?, reset: Bool = false) {
        if choice.ref != reference {
            choice.manualSeason = false
            choice.season = video?.seasonHint ?? (seasons.count == 1 ? seasons.first : nil)
        }
        choice.ref = reference
        choice.originalOnly = reference == nil && !reset
        details = nil
        store()
        reload()
    }

    func selectSeason(_ number: Int?) {
        choice.season = number
        choice.manualSeason = true
        store()
        reload()
    }

    private func store() {
        if !key.isEmpty { preferences.set(try? JSONEncoder().encode(choice), forKey: key) }
    }

    func caption(_ episode: Episode) -> String {
        guard let part = MediaSeason.part(episode.name), let name = episodeNames[part],
              !name.isEmpty, !episode.name.contains(name) else { return episode.name }
        return episode.name + " · " + name
    }

    func reload() {
        generation = UUID()
        let expected = generation
        worker?.cancel()
        issue = nil
        busy = false
        episodeNames = [:]
        guard let item = video, !choice.originalOnly, let token = PrivateSettings.load(Self.account) else {
            details = nil
            return
        }
        let client = TMDBClient(token: token)
        busy = true
        worker = Task { [weak self] in
            guard let self else { return }
            defer { if generation == expected { busy = false } }
            do {
                var ref = choice.ref ?? details?.id ?? item.automaticTMDB([])
                if ref == nil {
                    let hits = try await client.search(MediaSeason.title(item.name))
                    guard generation == expected else { return }
                    ref = item.automaticTMDB(hits)
                }
                guard let ref else { issue = "没有唯一匹配，请手动选择"; return }
                if details?.id != ref {
                    let loaded = try await client.detail(ref)
                    guard generation == expected else { return }
                    details = loaded
                }
                guard let season = selected, ref.kind == .tv, seasonInfo != nil else { return }
                let loaded = try await client.episodes(series: ref.number, season: season)
                guard generation == expected else { return }
                episodeNames = loaded
            } catch {
                if generation == expected && !Task.isCancelled { issue = ConfigurationImport.errorMessage(error) }
            }
        }
    }
}

struct InfoControls: View {
    @ObservedObject var info: MediaInformation
    let item: Video
    @State private var edit = false

    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack(spacing: 8) {
                Button { edit = true } label: {
                    Label(info.details == nil ? "TMDB 匹配" : "改匹配", systemImage: "text.magnifyingglass")
                        .font(.subheadline).frame(minHeight: 38)
                }.accessibilityIdentifier("match-tmdb")
                if info.busy { ProgressView().controlSize(.small) }
                Spacer()
                if !info.options.isEmpty {
                    Menu {
                        Button("全部季") { info.selectSeason(nil) }
                        ForEach(info.options, id: \.self) { number in
                            Button(MediaSeason.caption(number)) { info.selectSeason(number) }
                        }
                    } label: {
                        Label(info.selected.map(MediaSeason.caption) ?? "全部季", systemImage: "chevron.up.chevron.down")
                            .font(.subheadline).frame(minHeight: 38)
                    }.accessibilityIdentifier("season-picker")
                }
            }.buttonStyle(.plain)
            if let details = info.details {
                let title = details.title + " · " + details.id.kind.label + " " + details.year
                if let page = details.page { Link(title, destination: page).font(.subheadline.bold()) }
                let note = info.seasonInfo?.overview ?? ""
                if !note.isEmpty || !details.overview.isEmpty {
                    Text(note.isEmpty ? details.overview : note).font(.footnote).foregroundStyle(.secondary).lineLimit(5)
                }
                if let season = info.seasonInfo {
                    Text("TMDB · " + season.name + " · 资料共 \(season.count) 集").font(.caption).foregroundStyle(.secondary)
                }
                if info.selected != nil && info.seasons.isEmpty {
                    Text("片源未标季，选季只切换资料，播放列表按源站原样显示。").font(.caption)
                }
            }
            if let issue = info.issue { Text(issue).font(.footnote).foregroundStyle(.secondary) }
            if let number = info.filter, !info.seasons.contains(number) {
                Text("本站未提供这一季的选集。切到「全部季」可查看所有线路。").font(.footnote)
            }
        }
        .sheet(isPresented: $edit) { MatchEditor(item: item, info: info) }
    }
}

private struct MatchEditor: View {
    let item: Video
    @ObservedObject var info: MediaInformation
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var results: [TMDBItem] = []
    @State private var working = false
    @State private var error: String?
    @State private var ref: TMDBRef.Kind = .tv
    @State private var manual = ""
    @State private var request: Task<Void, Never>?

    private func search() {
        guard let token = PrivateSettings.load(MediaInformation.account) else {
            error = "请先在「读取令牌」中配置 TMDB。"
            return
        }
        request?.cancel()
        working = true
        error = nil
        results = []
        let word = query
        request = Task {
            defer { if !Task.isCancelled { working = false } }
            do {
                let list = try await TMDBClient(token: token).search(word)
                try Task.checkCancellation()
                results = list
                if list.isEmpty { error = "没有结果，可尝试原名或直接指定编号。" }
            } catch let problem {
                if !Task.isCancelled { error = ConfigurationImport.errorMessage(problem) }
            }
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("按片名重新匹配") {
                    TextField("影片或剧集名称", text: $query).onSubmit(search)
                    Button("搜索 TMDB", action: search).disabled(working || query.isEmpty)
                    if working { ProgressView() }
                    if let error { Text(error).foregroundStyle(.secondary) }
                    ForEach(results) { entry in
                        Button {
                            info.select(entry.id)
                            dismiss()
                        } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(entry.title).font(.headline)
                                Text("\(entry.id.kind.label) · \(entry.year) · #\(entry.id.number)").font(.caption)
                                if entry.original != entry.title { Text(entry.original).font(.caption) }
                                Text(entry.overview).font(.footnote).lineLimit(3)
                            }.foregroundStyle(Color(uiColor: .label))
                        }
                    }
                }
                Section("指定 TMDB 编号") {
                    Picker("类型", selection: $ref) {
                        Text("剧集").tag(TMDBRef.Kind.tv)
                        Text("电影").tag(TMDBRef.Kind.movie)
                    }.pickerStyle(.segmented)
                    TextField("TMDB ID", text: $manual).keyboardType(.numberPad)
                    Button("使用此编号") {
                        guard let number = Int(manual), number > 0 else { return }
                        info.select(TMDBRef(kind: ref, number: number))
                        dismiss()
                    }.disabled((Int(manual) ?? 0) <= 0)
                    Text("编号可以先保存。联网加载资料需要 TMDB 读取令牌。").font(.footnote).foregroundStyle(.secondary)
                }
                Section {
                    Button("恢复自动匹配") { info.select(nil, reset: true); dismiss() }
                    Button("仅使用片源资料") { info.select(nil); dismiss() }
                    NavigationLink("读取令牌") { TMDBSettings() }
                }
            }
            .navigationTitle("修正 TMDB 匹配").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } } }
            .task {
                query = MediaSeason.title(item.name)
                ref = info.choice.ref?.kind ?? item.suggestedKind ?? .tv
                manual = (info.choice.ref?.number ?? item.tmdbID).map { String($0) } ?? ""
            }
            .onDisappear { request?.cancel() }
        }
    }
}

struct TMDBCredit: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Image("TMDBAttribution").resizable().scaledToFit().frame(width: 96)
            Text("This product uses the TMDB API but is not endorsed or certified by TMDB.").font(.caption)
        }
    }
}

struct TMDBSettings: View {
    @State private var input = ""
    @State private var saved = false
    @State private var message: String?
    @AppStorage("CatTV.tmdbRevision") private var revision = 0

    var body: some View {
        Form {
            Section("API 读取访问令牌") {
                Text(saved ? "已配置" : "未配置")
                SecureField("API Read Access Token", text: $input)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                Button("保存读取令牌") {
                    do {
                        var token = input.trimmingCharacters(in: .whitespacesAndNewlines)
                        if token.lowercased().hasPrefix("bearer ") { token = String(token.dropFirst(7)) }
                        guard !token.isEmpty, token.utf8.count <= 4095, !token.contains(where: \.isWhitespace) else {
                            message = "请填入有效的读取令牌。"
                            return
                        }
                        try PrivateSettings.save(token, for: MediaInformation.account)
                        input = ""
                        revision += 1
                        saved = true
                        message = "令牌已保存，匹配时将验证是否有效。"
                    } catch { message = error.localizedDescription }
                }.disabled(input.isEmpty)
                if saved {
                    Button("移除读取令牌", role: .destructive) {
                        do {
                            try PrivateSettings.remove(MediaInformation.account)
                            revision += 1
                            input = ""
                            saved = false
                            message = nil
                        } catch { message = error.localizedDescription }
                    }
                }
                if let message { Text(message).font(.footnote) }
                Text("配置后，查看详情时会向 TMDB 查询片名或编号。令牌只保存在本机钥匙串中。不配置也可以按片源季号选集。")
                    .font(.footnote).foregroundStyle(.secondary)
                Link("前往 TMDB API 设置", destination: URL(string: "https://www.themoviedb.org/settings/api")!)
            }
            Section("资料来源") { TMDBCredit() }
        }.navigationTitle("TMDB 匹配").navigationBarTitleDisplayMode(.inline)
            .onAppear { saved = PrivateSettings.load(MediaInformation.account) != nil }
    }
}
