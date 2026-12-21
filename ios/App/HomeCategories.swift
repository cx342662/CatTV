import SwiftUI
import CatTVCore

struct HomeCategories: View {
    let inset: CGFloat
    @EnvironmentObject private var library: LibraryModel
    @State private var showAll = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if !library.categories.isEmpty {
                Button { showAll = true } label: {
                    HStack {
                        Text("全部分类").font(.title3.bold())
                        Spacer()
                        Image(systemName: "chevron.right").font(.headline)
                    }.contentShape(Rectangle()).padding(.horizontal, inset)
                }.buttonStyle(.plain)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(spacing: 12) {
                        ForEach(library.categories) { category in
                            Button { library.load(category: category.id) } label: {
                                if let posters = library.categoryPosters[category.id], !posters.isEmpty {
                                    VStack(spacing: 6) {
                                        CategoryCovers(addresses: posters, source: library.site)
                                        Text(category.name).font(.subheadline.bold()).lineLimit(1)
                                    }
                                } else {
                                    Text(category.name).font(.subheadline.weight(.medium)).lineLimit(1)
                                        .padding(.horizontal, 16).frame(height: 40)
                                        .background { CatGlassSurface(shape: Capsule()) }
                                }
                            }.buttonStyle(.plain).accessibilityIdentifier("category-" + category.id)
                        }
                    }.padding(.horizontal, inset)
                }.frame(height: library.categoryPosters.isEmpty ? 44 : 98)
            }
            Text("推荐").font(.title3.bold()).padding(.horizontal, inset)
        }.foregroundStyle(.white)
        .sheet(isPresented: $showAll) {
            NavigationStack {
                List(library.categories) { category in
                    Button(category.name) {
                        showAll = false
                        library.load(category: category.id)
                    }
                }.navigationTitle("全部分类").navigationBarTitleDisplayMode(.inline)
                    .toolbar { Button("关闭") { showAll = false } }
            }.presentationDetents([.medium, .large])
        }
    }
}

private struct CategoryCovers: View {
    let addresses: [String]
    let source: SourceSite?

    var body: some View {
        ZStack {
            Color.white.opacity(0.08)
            ForEach(Array(addresses.enumerated()), id: \.offset) { index, address in
                let offset = CGFloat(index) - CGFloat(addresses.count - 1) / 2
                Cover(address: address, source: source)
                    .frame(width: addresses.count == 1 ? 126 : 56, height: 78)
                    .rotationEffect(.degrees(Double(offset) * 9))
                    .offset(x: offset * 44, y: abs(offset) * 5)
                    .zIndex(index == 1 ? 1 : 0)
            }
        }.frame(width: 118, height: 66)
            .overlay(LinearGradient(colors: [.clear, .black.opacity(0.62)], startPoint: .center, endPoint: .bottom))
            .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private struct Cover: View {
        let address: String
        let source: SourceSite?
        @StateObject private var poster = PosterModel()
        var body: some View {
            GeometryReader { geometry in
                if let image = poster.image {
                    Image(uiImage: image).resizable().scaledToFill()
                        .frame(width: geometry.size.width, height: geometry.size.height)
                        .clipShape(RoundedRectangle(cornerRadius: 6))
                }
            }.task(id: address) { await poster.load(address: address, source: source) }
        }
    }
}
