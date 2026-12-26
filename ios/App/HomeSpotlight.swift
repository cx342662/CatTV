import SwiftUI
import CatTVCore

struct HomeSpotlight: View {
    let videos: [Video]
    let source: SourceSite?
    let layout: WindowLayout
    let height: CGFloat
    @Binding var backdrop: UIImage?
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @State private var index = 0
    @State private var images: [String: UIImage] = [:]
    @State private var failed = Set<String>()
    @State private var visible = false
    @Binding var atTop: Bool
    @GestureState private var touching = false
    @AppStorage("CatTV.heroRotate") private var rotate = true

    private var running: Bool {
        guard rotate, visible, atTop, !touching, !reduceMotion, !voiceOver,
              phase == .active, videos.count > 1, videos.indices.contains(index) else { return false }
        let address = videos[index].poster
        return images[address] != nil || failed.contains(address)
    }

    @MainActor
    private func preparePosters(at current: Int) async {
        guard videos.indices.contains(current) else { return }
        let positions = [current, (current + 1) % videos.count, (current + videos.count - 1) % videos.count]
        let addresses = positions.map { videos[$0].poster }
        images = images.filter { addresses.contains($0.key) }
        failed.formIntersection(addresses)
        for address in addresses {
            guard !Task.isCancelled, current == index else { return }
            if images[address] == nil && !failed.contains(address) {
                let model = PosterModel()
                await model.load(address: address, source: source)
                guard !Task.isCancelled, current == index else { return }
                if let image = model.image { images[address] = image }
                else { failed.insert(address) }
            }
            if address == videos[current].poster { backdrop = images[address] }
        }
    }

    var body: some View {
        TabView(selection: $index) {
            ForEach(Array(videos.enumerated()), id: \.element.id) { offset, video in
                SpotlightPage(video: video, source: source, layout: layout, image: images[video.poster], failed: failed.contains(video.poster))
                    .tag(offset)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .frame(height: height)
        .overlay(alignment: layout.split ? .bottomLeading : .bottom) {
            if videos.count > 1 {
                HStack(spacing: 6) {
                    ForEach(videos.indices, id: \.self) { n in
                        Capsule().fill(n == index ? Color.white : Color.white.opacity(0.32))
                            .frame(width: n == index ? 20 : 7, height: 7)
                    }
                }.padding(.bottom, 24).padding(.leading, layout.split ? layout.inset + 8 : 0)
                    .allowsHitTesting(false).accessibilityHidden(true)
            }
        }
        .background {
            GeometryReader { proxy in
                let y = proxy.frame(in: .named("home-scroll")).minY
                Color.clear.onAppear { atTop = y > -42 }
                    .onChange(of: y > -42) { atTop = $0 }
            }
        }
        .simultaneousGesture(DragGesture(minimumDistance: 4).updating($touching) { _, state, _ in state = true })
        .onAppear { visible = true }
        .onDisappear { visible = false }
        .task(id: index) { await preparePosters(at: index) }
        .task(id: running ? index : -1) {
            guard running else { return }
            do { try await Task.sleep(nanoseconds: 5_000_000_000) } catch { return }
            guard !Task.isCancelled, running else { return }
            withAnimation(.easeInOut(duration: 0.45)) { index = (index + 1) % videos.count }
        }
    }
}

private struct SpotlightPage: View {
    let video: Video
    let source: SourceSite?
    let layout: WindowLayout
    let image: UIImage?
    let failed: Bool

    var body: some View {
        NavigationLink { DetailView(summary: video, source: source) } label: {
            GeometryReader { proxy in
                let size = proxy.size
                ZStack(alignment: layout.split ? .bottomLeading : .bottom) {
                    Color.black.opacity(0.5)
                    if let image {
                        Image(uiImage: image).resizable().scaledToFill()
                            .frame(width: size.width, height: size.height)
                            .clipped().blur(radius: 34).scaleEffect(1.15)
                        Image(uiImage: image).resizable().scaledToFill()
                            .frame(width: layout.tablet ? size.height * 0.73 : size.width, height: size.height)
                            .clipped()
                            .mask(LinearGradient(colors: layout.tablet ? [.clear,.white,.white,.white,.clear] : [.white,.white], startPoint: .leading, endPoint: .trailing))
                            .frame(width: size.width, alignment: layout.split ? .trailing : .center)
                    } else if !failed {
                        ProgressView().tint(.white).frame(maxWidth: .infinity, maxHeight: .infinity)
                    } else {
                        Label("海报加载失败", systemImage: "photo").foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    LinearGradient(stops: [.init(color: .black.opacity(0.34), location: 0),
                                           .init(color: .clear, location: 0.26),
                                           .init(color: .black.opacity(0.08), location: 0.53),
                                           .init(color: .black.opacity(0.84), location: 0.97)],
                                   startPoint: .top, endPoint: .bottom)
                    if layout.split {
                        LinearGradient(colors: [.black.opacity(0.65), .clear], startPoint: .leading, endPoint: .trailing)
                    }
                    caption.frame(width: layout.split ? size.width * 0.44 : size.width, alignment: layout.split ? .leading : .center)
                }.frame(width: size.width, height: size.height).clipped().contentShape(Rectangle())
            }
        }.buttonStyle(.plain)
        .accessibilityLabel(video.name).accessibilityIdentifier("spotlight-\(video.id)")
        .accessibilityValue(image != nil ? "海报已加载" : (failed ? "海报加载失败" : "正在加载"))
    }

    private var caption: some View {
        VStack(alignment: layout.split ? .leading : .center, spacing: 7) {
            Text(video.name).font(.system(size: layout.split ? 36 : 31, weight: .heavy)).lineLimit(2).minimumScaleFactor(0.72)
            let meta = [video.year, video.area, video.genre].filter { !$0.isEmpty && $0 != "0" }.joined(separator: " · ")
            if !meta.isEmpty { Text(meta).font(.subheadline).lineLimit(1) }
            if !video.remarks.isEmpty {
                if video.remarks.hasPrefix("豆瓣 ") {
                    HStack(spacing: 6) {
                        Text("豆").font(.caption.bold()).padding(3).background(Color(red: 0.06, green: 0.64, blue: 0.27), in: RoundedRectangle(cornerRadius: 4))
                        Text(video.remarks.dropFirst(3)).font(.headline.bold())
                    }
                } else {
                    Text(video.remarks).font(.subheadline.weight(.semibold)).lineLimit(1)
                        .padding(.horizontal, 10).padding(.vertical, 4).background(.ultraThinMaterial, in: Capsule())
                }
            }
            if !video.content.isEmpty {
                Text(HTMLSummary.plainText(video.content)).font(.subheadline).lineLimit(2)
            }
        }.multilineTextAlignment(layout.split ? .leading : .center).foregroundStyle(.white)
            .shadow(color: .black.opacity(0.6), radius: 3, y: 1)
            .padding(.horizontal, layout.split ? layout.inset + 8 : 24).padding(.bottom, 53)
    }
}

private struct HomeRecentCard: View {
    @EnvironmentObject private var library: UserLibrary
    let entry: LibraryEntry
    let width: CGFloat

    var body: some View {
        let video = entry.video
        let last = library.lastViewed(source: entry.source, video: video, lines: video.lines)
        let percent = last.flatMap { library.percent(source: entry.source, video: video, episode: $0.episode) }
        NavigationLink {
            DetailView(summary: video, source: entry.source)
        } label: {
            VStack(alignment: .leading, spacing: 6) {
                ZStack {
                    SearchPoster(address: video.poster, site: entry.source)
                    LinearGradient(colors: [.black.opacity(0.58), .clear, .black.opacity(0.72)], startPoint: .top, endPoint: .bottom)
                    VStack(alignment: .trailing, spacing: 4) {
                        HStack {
                            Text(entry.source.name)
                            Spacer(minLength: 4)
                            if let last { Text(last.episode.name).frame(maxWidth: width * 0.43) }
                        }.lineLimit(1)
                        Spacer()
                        if let percent {
                            Text("\(percent)%")
                            ProgressView(value: Double(percent), total: 100).tint(.white)
                        } else if entry.position > 0 { Text(ProgressClock.label(entry.position)) }
                    }.font(.system(size: 11, weight: .medium)).foregroundStyle(.white).padding(9)
                }.frame(width: width, height: width * 0.6).clipShape(RoundedRectangle(cornerRadius: 12))
                Text(video.name).font(.subheadline.weight(.medium)).lineLimit(1)
            }.frame(width: width, alignment: .leading)
        }.buttonStyle(.plain)
    }
}

struct HomeRecentHistory: View {
    let cardWidth: CGFloat
    @EnvironmentObject private var library: UserLibrary
    @AppStorage("CatTV.homeHistoryVisible") private var visible = true
    @AppStorage("CatTV.rememberProgress") private var remember = true

    var body: some View {
        if visible && remember && !library.history.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text("历史观看").font(.title2.bold()).padding(.horizontal, 16)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(spacing: 12) {
                        ForEach(Array(library.history.prefix(12))) { entry in
                            HomeRecentCard(entry: entry, width: cardWidth)
                        }
                    }.padding(.horizontal, 16)
                }
            }
        }
    }
}
