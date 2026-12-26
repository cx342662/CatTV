import SwiftUI

private struct StudioIndex: Decodable {
    struct Work: Decodable {
        let title: String
        let year: Int
        let mediaType: String
    }

    struct Studio: Decodable, Identifiable {
        let id: String
        let name: String
        let originalName: String
        let aliases: [String]
        let categories: [String]
        let themeColor: String
        let works: [Work]

        var color: Color {
            let rgb = Int(themeColor.dropFirst(), radix: 16) ?? 0x34487F
            return Color(red: Double(rgb >> 16 & 255) / 255,
                         green: Double(rgb >> 8 & 255) / 255,
                         blue: Double(rgb & 255) / 255)
        }

        func matches(_ text: String) -> Bool {
            let key = text.replacingOccurrences(of: " ", with: "")
            return key.isEmpty || ([name, originalName] + aliases).contains {
                $0.replacingOccurrences(of: " ", with: "").localizedCaseInsensitiveContains(key)
            }
        }
    }

    let categories: [String]
    let brands: [Studio]

    static let bundled: Self? = {
        guard let url = Bundle.main.url(forResource: "StudioIndex", withExtension: "json"),
              let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(StudioIndex.self, from: data)
    }()
}

struct StudioCatalogView: View {
    @Binding var searching: Bool
    @State private var query = ""
    @State private var category = "全部"
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if let index = StudioIndex.bundled {
                if searching {
                    TextField("搜索厂牌或别名", text: $query)
                        .textFieldStyle(.roundedBorder).focused($focused).padding(.horizontal)
                        .onAppear { focused = true }.onDisappear { query = "" }
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(["全部"] + index.categories, id: \.self) { value in
                            Button(value) { category = value }
                                .buttonStyle(CatalogChipStyle(selected: category == value))
                        }
                    }.padding(.horizontal)
                }
                let visible = index.brands.filter {
                    (category == "全部" || $0.categories.contains(category)) && $0.matches(query)
                }
                ScrollView {
                    if visible.isEmpty { Text("没有匹配的厂牌").foregroundStyle(.secondary) }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 142, maximum: 260), spacing: 12)], spacing: 12) {
                        ForEach(visible) { studio in
                            NavigationLink {
                                StudioWorks(studio: studio)
                            } label: {
                                VStack(alignment: .leading, spacing: 5) {
                                    Text(studio.name).font(.headline).lineLimit(2)
                                    Text(studio.originalName).font(.caption).lineLimit(1)
                                    Text("\(studio.works.count) 部作品").font(.caption2)
                                }.foregroundStyle(.white).padding(14)
                                    .frame(maxWidth: .infinity, minHeight: 116, alignment: .bottomLeading)
                                    .background(LinearGradient(colors: [studio.color, .black.opacity(0.88)],
                                                               startPoint: .topLeading, endPoint: .bottomTrailing),
                                                in: RoundedRectangle(cornerRadius: 18))
                            }.buttonStyle(.plain).accessibilityIdentifier("studio-" + studio.id)
                        }
                    }.padding(.horizontal, 16).padding(.bottom, 105)
                }.id(category)
            } else {
                Text("本地厂牌目录读取失败").foregroundStyle(.secondary).padding()
            }
        }.navigationTitle("厂牌").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(searching ? "取消" : "搜索") { searching.toggle() }
                }
            }
    }
}

private struct StudioWorks: View {
    let studio: StudioIndex.Studio
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var chrome: NavigationChrome
    @State private var page = UUID()
    @State private var selected: Int?

    var body: some View {
        List {
            Section("选择作品，在已启用的影视源中搜索") {
                ForEach(studio.works.indices, id: \.self) { i in
                    let work = studio.works[i]
                    Button {
                        selected = i
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 5) {
                                Text(work.title).font(.headline)
                                Text([work.mediaType == "tv" ? "剧集" : "电影",
                                      work.year > 0 ? String(work.year) : ""].joined(separator: " "))
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Image(systemName: "magnifyingglass")
                        }
                    }.buttonStyle(.plain)
                }
            }
        }.navigationTitle(studio.name)
            .onAppear { chrome.enter(page) }.onDisappear { chrome.leave(page) }
            .sheet(isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } })) {
                if let i = selected {
                    GlobalSearchView(initialQuery: studio.works[i].title, sites: library.searchSites)
                }
            }
    }
}
