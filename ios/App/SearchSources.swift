import SwiftUI
import CatTVCore

enum SearchScope {
    static let key = "CatTV.excludedSearchSites"

    static func identity(_ site: SourceSite) -> String {
        var copy = site
        if let split = site.key.firstIndex(of: "/"), UUID(uuidString: String(site.key[..<split])) != nil {
            copy.key = String(site.key[site.key.index(after: split)...])
        }
        return LibraryIdentity.source(copy)
    }

    static func available(_ sites: [SourceSite]) -> [SourceSite] {
        var seen = Set<String>()
        return sites.filter { $0.permitsSearch && seen.insert(identity($0)).inserted }
    }

    static func filtered(_ sites: [SourceSite], defaults: UserDefaults = .standard) -> [SourceSite] {
        let excluded = Set(defaults.stringArray(forKey: key) ?? [])
        return available(sites).filter { !excluded.contains(identity($0)) }
    }

    static func apply(_ excluded: Set<String>, defaults: UserDefaults = .standard) {
        defaults.set(excluded.sorted(), forKey: key)
    }
}

struct SearchSources: View {
    private struct Row: Identifiable {
        let id: String
        let title: String
    }
    private let rows: [Row]
    private let applied: () -> Void
    private let defaults: UserDefaults
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @State private var draft: Set<String>
    @State private var query = ""

    init(sites: [SourceSite], defaults: UserDefaults = .standard, applied: @escaping () -> Void = {}) {
        rows = SearchScope.available(sites).map { Row(id: SearchScope.identity($0), title: $0.name) }
        _draft = State(initialValue: Set(defaults.stringArray(forKey: SearchScope.key) ?? []))
        self.defaults = defaults
        self.applied = applied
    }

    var body: some View {
        let word = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let visible = rows.filter { word.isEmpty || $0.title.localizedCaseInsensitiveContains(word) }
        let selected = rows.filter { !draft.contains($0.id) }.count
        NavigationStack {
            VStack(alignment: .leading, spacing: 12) {
                TextField("查找站点，如音乐、短视频", text: $query,
                          prompt: Text("查找站点，如音乐、短视频").foregroundColor(Color(uiColor: .secondaryLabel)))
                    .foregroundStyle(Color(uiColor: .label))
                    .autocorrectionDisabled().textInputAutocapitalization(.never)
                    .padding(13).background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 12))
                HStack(spacing: 24) {
                    Button("全选") { draft.subtract(visible.map(\.id)) }
                    Button("全不选") { draft.formUnion(visible.map(\.id)) }
                    Spacer()
                    Text("\(selected) / \(rows.count)").foregroundStyle(Color(uiColor: .secondaryLabel))
                }.frame(minHeight: 40)
                ScrollView {
                    LazyVStack(spacing: 0) {
                        if visible.isEmpty {
                            Text(rows.isEmpty ? "暂无可搜索的站点" : "没有匹配的站点")
                                .foregroundStyle(Color(uiColor: .secondaryLabel)).padding()
                        }
                        ForEach(visible) { row in
                            let active = !draft.contains(row.id)
                            Button {
                                if active { draft.insert(row.id) } else { draft.remove(row.id) }
                            } label: {
                                HStack(spacing: 10) {
                                    Text(row.title).multilineTextAlignment(.leading).foregroundStyle(Color(uiColor: .label))
                                    Spacer()
                                    Image(systemName: active ? "checkmark.square.fill" : "square")
                                        .font(.title3).foregroundStyle(active ? Color(uiColor: .systemBlue) : Color(uiColor: .secondaryLabel))
                                }.frame(minHeight: 50).contentShape(Rectangle())
                            }.buttonStyle(.plain).accessibilityLabel(row.title)
                                .accessibilityAddTraits(active ? .isSelected : [])
                            Divider()
                        }
                    }
                }.scrollDismissesKeyboard(.interactively)
                Text("仅影响搜索和同名查找，首页仍可正常使用。").font(.footnote)
                    .foregroundStyle(Color(uiColor: .secondaryLabel))
                Button {
                    SearchScope.apply(draft, defaults: defaults)
                    dismiss()
                    applied()
                } label: {
                    Text("应用 · 已选 \(selected) / \(rows.count)").font(.headline)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .foregroundStyle(Color(uiColor: .label))
                        .background(Color(uiColor: .systemBlue).opacity(scheme == .dark ? 0.38 : 0.21), in: Capsule())
                        .contentShape(Capsule())
                }.buttonStyle(.plain)
                    .accessibilityIdentifier("scope-apply")
            }.padding(.horizontal, 16).padding(.bottom, 8)
                .background(Color(uiColor: .systemGroupedBackground).ignoresSafeArea())
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .principal) {
                        Text("搜索来源").font(.headline).foregroundStyle(Color(uiColor: .label))
                    }
                    ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                }
                .toolbarColorScheme(scheme, for: .navigationBar)
        }.tint(Color(uiColor: .systemBlue))
    }
}
