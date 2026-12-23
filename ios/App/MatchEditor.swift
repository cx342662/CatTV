import SwiftUI
import CatTVCore

@MainActor
struct MatchEditor: View {
    private struct Request: Hashable {
        let target: TMDBRef?
        let revision: Int
    }

    @ObservedObject private var info: MediaInformation
    @Environment(\.dismiss) private var dismiss
    @AppStorage("CatTV.tmdbRevision") private var revision = 0
    @State private var draft: MatchDraft
    @State private var query: String
    @State private var results = [TMDBItem]()
    @State private var working = false
    @State private var loading = false
    @State private var searchError: String?
    @State private var detailError: String?
    @State private var kind: TMDBRef.Kind
    @State private var manual: String
    @State private var seasonInput = ""
    @State private var enteringSeason = false
    @State private var specifyID = false
    @State private var searchTask: Task<Void, Never>?
    @FocusState private var writing: Bool

    init(item: Video, info: MediaInformation) {
        self.info = info
        let state = MatchDraft(item: item, info: info)
        _draft = State(initialValue: state)
        _query = State(initialValue: MediaSeason.title(item.name))
        _kind = State(initialValue: state.target?.kind ?? item.suggestedKind ?? .tv)
        _manual = State(initialValue: (state.target?.number ?? item.tmdbID).map(String.init) ?? "")
    }

    private func search() {
        writing = false
        searchTask?.cancel()
        working = false
        results = []
        guard let client = info.client() else {
            searchError = "联网查找需要 TMDB 读取令牌。也可在下方直接指定编号或季数。"
            return
        }
        working = true
        searchError = nil
        let word = query
        searchTask = Task {
            defer { if !Task.isCancelled { working = false } }
            do {
                let items = try await client.search(word)
                try Task.checkCancellation()
                results = items
                if items.isEmpty { searchError = "没有结果，可尝试原名或直接指定编号。" }
            } catch {
                if !Task.isCancelled { searchError = ConfigurationImport.errorMessage(error) }
            }
        }
    }

    private func load(_ request: Request) async {
        loading = false
        detailError = nil
        guard let ref = request.target, ref.kind == .tv, draft.preview?.id != ref else { return }
        guard let client = info.client() else {
            detailError = "未设置读取令牌。可以先保存编号和季数。"
            return
        }
        loading = true
        defer { if !Task.isCancelled && draft.target == ref { loading = false } }
        do {
            let detail = try await client.detail(ref)
            guard !Task.isCancelled, draft.target == ref else { return }
            draft.accept(detail)
            if detail.seasons.isEmpty { detailError = "TMDB 没有返回季表，可手动指定季数。" }
        } catch {
            if !Task.isCancelled && draft.target == ref {
                detailError = "暂时无法读取季表。" + ConfigurationImport.errorMessage(error)
            }
        }
    }

    private func pick(_ ref: TMDBRef, entry: TMDBItem?, in proxy: ScrollViewProxy) {
        writing = false
        kind = ref.kind
        manual = String(ref.number)
        draft.pick(ref, result: entry)
        specifyID = false
        Task { @MainActor in
            await Task.yield()
            withAnimation { proxy.scrollTo("target", anchor: .top) }
        }
    }

    private var searchBar: some View {
        HStack(spacing: 10) {
            HStack(spacing: 9) {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                TextField("影片或剧集名称", text: $query)
                    .focused($writing).submitLabel(.search).onSubmit(search)
                    .autocorrectionDisabled()
                if !query.isEmpty {
                    Button { query = "" } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                    }.accessibilityLabel("清空片名")
                }
            }.padding(.horizontal, 13).frame(minHeight: 46)
                .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14))
            Button("查找", action: search).buttonStyle(.bordered).buttonBorderShape(.capsule)
                .disabled(working || query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }

    private func poster(_ url: URL?) -> some View {
        AsyncImage(url: url) { result in
            if let image = result.image { image.resizable().scaledToFill() }
            else { Image(systemName: "film").font(.title2).foregroundStyle(.secondary) }
        }
        .frame(width: 46, height: 67)
        .background(Color(uiColor: .tertiarySystemFill))
        .clipShape(RoundedRectangle(cornerRadius: 7))
        .accessibilityHidden(true)
    }

    private var target: some View {
        HStack(spacing: 12) {
            if draft.poster != nil { poster(draft.poster) }
            VStack(alignment: .leading, spacing: 5) {
                Text(draft.title).font(.headline).lineLimit(2)
                if let ref = draft.target {
                    Text("\(ref.kind.label) · TMDB #\(ref.number)").font(.subheadline).foregroundStyle(.secondary)
                } else {
                    Text(draft.selection.originalOnly ? "使用片源资料" : "按片源识别").font(.footnote).foregroundStyle(.secondary)
                }
            }
            Spacer()
            if loading { ProgressView().controlSize(.small) }
        }
    }

    private func option(_ number: Int?) -> some View {
        let selected = draft.selected == number
        let title = number.map(MediaSeason.caption) ?? "全部季"
        return Button { draft.chooseSeason(number) } label: {
            VStack(spacing: 4) {
                HStack(spacing: 4) {
                    if selected { Image(systemName: "checkmark.circle.fill").font(.caption) }
                    Text(title).font(.subheadline.weight(.semibold))
                }
                Text(number.map { draft.subtitle($0) } ?? "全部线路").font(.caption).foregroundStyle(.secondary)
            }.lineLimit(1).minimumScaleFactor(0.75).padding(.horizontal, 6)
                .frame(maxWidth: .infinity, minHeight: 58)
                .background(Color.blue.opacity(selected ? 0.18 : 0.045), in: RoundedRectangle(cornerRadius: 14))
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(selected ? Color.blue : Color.secondary.opacity(0.2)))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("match-season-" + (number.map(String.init) ?? "all"))
    }

    private var seasonGrid: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("选择季数").font(.headline)
                Spacer()
                Button("手动指定") {
                    seasonInput = draft.selected.map(String.init) ?? ""
                    enteringSeason = true
                }.font(.subheadline).frame(minHeight: 38).accessibilityIdentifier("enter-season")
            }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 95), spacing: 9)], spacing: 9) {
                option(nil)
                ForEach(draft.options, id: \.self) { number in option(number) }
            }
            if let note = draft.note {
                Text(note).font(.footnote).foregroundStyle(.secondary)
            } else if draft.options.isEmpty && !loading {
                Text("尚未识别季号，可以手动指定。0 表示特别篇。").font(.footnote).foregroundStyle(.secondary)
            }
            if let detailError { Text(detailError).font(.footnote).foregroundStyle(.secondary) }
        }
    }

    private func candidateRow(_ entry: TMDBItem, proxy: ScrollViewProxy) -> some View {
        let chosen = draft.target == entry.id
        let subtitle = [entry.year, entry.id.kind.label, "TMDB #\(entry.id.number)"]
            .filter { !$0.isEmpty }.joined(separator: " · ")
        return Button { pick(entry.id, entry: entry, in: proxy) } label: {
            HStack(spacing: 12) {
                poster(entry.poster)
                VStack(alignment: .leading, spacing: 5) {
                    Text(entry.title).font(.headline).lineLimit(2)
                    Text(subtitle).font(.footnote).foregroundStyle(.secondary)
                    if !entry.overview.isEmpty {
                        Text(entry.overview).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                    }
                }.multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                if chosen { Image(systemName: "checkmark.circle.fill").foregroundStyle(Color.blue) }
            }.padding(10).frame(maxWidth: .infinity, alignment: .leading)
                .background(chosen ? Color.blue.opacity(0.14) : Color(uiColor: .secondarySystemGroupedBackground),
                            in: RoundedRectangle(cornerRadius: 15))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(chosen ? .isSelected : [])
        .accessibilityIdentifier("match-result-\(entry.id.kind.rawValue)-\(entry.id.number)")
    }

    private var manualID: Int? {
        guard let value = Int(manual.trimmingCharacters(in: .whitespacesAndNewlines)),
              (1...Int(Int32.max)).contains(value) else { return nil }
        return value
    }

    private func manualPicker(_ proxy: ScrollViewProxy) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            DisclosureGroup("指定 TMDB 编号", isExpanded: $specifyID) {
                VStack(spacing: 14) {
                    Picker("类型", selection: $kind) {
                        Text("剧集").tag(TMDBRef.Kind.tv)
                        Text("电影").tag(TMDBRef.Kind.movie)
                    }.pickerStyle(.segmented)
                    HStack {
                        TextField("TMDB 编号", text: $manual).keyboardType(.numberPad)
                            .textFieldStyle(.roundedBorder)
                        Button("使用此编号") {
                            if let value = manualID {
                                pick(TMDBRef(kind: kind, number: value), entry: nil, in: proxy)
                            }
                        }.disabled(manualID == nil)
                    }
                }.padding(.top, 12)
            }
            Divider()
            NavigationLink("TMDB 读取令牌") { TMDBSettings() }
            Divider()
            Button("仅使用片源资料") { info.select(nil); dismiss() }
        }.padding(16)
            .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18))
    }

    private var actions: some View {
        HStack(spacing: 12) {
            Button("恢复自动匹配") { info.select(nil, reset: true); dismiss() }
                .buttonStyle(.bordered)
            Spacer(minLength: 0)
            Button {
                info.confirm(draft)
                dismiss()
            } label: {
                Text("确认匹配" + (draft.isSeries ? " · " + draft.seasonTitle : ""))
                    .fontWeight(.semibold)
            }
            .buttonStyle(.borderedProminent).accessibilityIdentifier("match-confirm")
        }
        .buttonBorderShape(.capsule).lineLimit(1).minimumScaleFactor(0.75)
        .padding(.horizontal, 16).padding(.vertical, 12).background(.ultraThinMaterial)
    }

    private var request: Request { Request(target: draft.target, revision: revision) }

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        searchBar
                        VStack(alignment: .leading, spacing: 10) {
                            target
                            if draft.isSeries {
                                Divider()
                                seasonGrid
                            }
                        }
                        .padding(15).frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18))
                        .id("target")
                        if working { ProgressView("正在查找").frame(maxWidth: .infinity) }
                        if let searchError { Text(searchError).font(.footnote).foregroundStyle(.secondary) }
                        if !results.isEmpty {
                            Text("匹配结果").font(.headline)
                            ForEach(results) { result in candidateRow(result, proxy: proxy) }
                        }
                        manualPicker(proxy)
                        TMDBCredit()
                    }
                    .padding(16)
                }
                .scrollDismissesKeyboard(.interactively)
                .background(Color(uiColor: .systemGroupedBackground))
            }
            .navigationTitle("匹配 TMDB")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }.accessibilityIdentifier("match-cancel")
                }
            }
            .safeAreaInset(edge: .bottom) { actions }
        }
        .tint(.blue)
        .task(id: request) { await load(request) }
        .onDisappear { searchTask?.cancel() }
        .alert("指定季数", isPresented: $enteringSeason) {
            TextField("0–999", text: $seasonInput).keyboardType(.numberPad)
            Button("确定") {
                if let season = Int(seasonInput) { draft.chooseSeason(season) }
            }.disabled(!(0...999).contains(Int(seasonInput) ?? -1))
            Button("取消", role: .cancel) {}
        } message: {
            Text("请输入 0 到 999 的季号，0 表示特别篇。")
        }
    }
}
