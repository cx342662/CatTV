import SwiftUI
import SafariServices
import CatTVCore

private struct PlatformPage: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> SFSafariViewController {
        let controller = SFSafariViewController(url: url)
        controller.dismissButtonStyle = .close
        return controller
    }
    func updateUIViewController(_ controller: SFSafariViewController, context: Context) {}
}

struct PlatformButton<Label: View>: View {
    let url: URL
    @ViewBuilder let label: () -> Label
    @State private var presented = false
    @EnvironmentObject private var playback: PlaybackModel

    var body: some View {
        Button {
            playback.stop()
            presented = true
        } label: { label() }
        .fullScreenCover(isPresented: $presented) { PlatformPage(url: url).ignoresSafeArea() }
    }
}

struct PlatformCover: View {
    let item: Video
    let site: SourceSite
    let platform: PlatformCatalog
    let height: CGFloat
    @StateObject private var artwork = PosterModel()

    var body: some View {
        if let url = platform.watch(item.id) {
            PlatformButton(url: url) {
                Color.black.frame(height: height)
                    .overlay {
                        if let image = artwork.image {
                            Image(uiImage: image).resizable().scaledToFill()
                                .overlay(.black.opacity(0.3))
                        }
                    }.clipped()
                    .overlay {
                        VStack(spacing: 8) {
                            Image(systemName: "play.circle.fill").font(.system(size: 46))
                            Text(platform == .series ? "进入哔哩哔哩播放页" : "进入官方直播间").font(.subheadline.bold())
                        }.foregroundStyle(.white).shadow(radius: 5)
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 16))
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("platform-watch")
            .task(id: item.poster) { await artwork.load(address: item.poster, source: site) }
        }
    }
}

struct BiliStartCover: View {
    let item: Video
    let source: SourceSite
    let height: CGFloat
    let start: () -> Void
    @StateObject private var artwork = PosterModel()

    var body: some View {
        Button(action: start) {
            Color.black.frame(height: height)
                .overlay {
                    if let image = artwork.image {
                        Image(uiImage: image).resizable().scaledToFill().overlay(.black.opacity(0.3))
                    }
                }.clipped()
                .overlay {
                    VStack(spacing: 8) {
                        Image(systemName: "play.circle.fill").font(.system(size: 46))
                        Text("播放").font(.subheadline.bold())
                    }.foregroundStyle(.white).shadow(radius: 5)
                }.clipShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("play-bili")
        .task(id: item.poster) { await artwork.load(address: item.poster, source: source) }
    }
}

struct BiliEpisodeList: View {
    let source: SourceSite
    let video: Video
    let select: (PlaybackLine, Episode) -> Void
    @EnvironmentObject private var playback: PlaybackModel
    @State private var settings = false

    private var page: URL? {
        if let selected = playback.officialEpisodePage { return selected }
        if source.platform == .series { return PlatformCatalog.series.watch(video.id) }
        guard BiliCatalog.player(video.id) != nil else { return nil }
        return URL(string: "https://www.bilibili.com/video/" + video.id)
    }

    var body: some View {
        if let line = video.lines.first, !line.episodes.isEmpty {
            HStack {
                Text("选集").font(.headline)
                Spacer()
                if let page { PlatformButton(url: page) { Text(playback.officialEpisodePage == nil ? "查看官方页面" : "在官网打开本集").font(.footnote) } }
            }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 110))]) {
                ForEach(line.episodes) { episode in
                    Button { select(line, episode) } label: {
                        Text(episode.name).font(.subheadline).lineLimit(2)
                            .frame(maxWidth: .infinity, minHeight: 42)
                    }.buttonStyle(.bordered).accessibilityIdentifier("bili-episode-\(episode.id)")
                }
            }
            if playback.activeLineID != nil && !playback.isLive {
                HStack {
                    Button("上一集") { playback.advance(-1) }.disabled(!playback.hasAdjacent(-1))
                    Button("下一集") { playback.advance(1) }.disabled(!playback.hasAdjacent(1))
                    Button("停止播放") { playback.stop() }
                }.buttonStyle(.bordered)
                Button("播放设置") { settings = true }
                    .sheet(isPresented: $settings) { MediaTracksView() }
                StopTimerButton()
            }
        } else if let page {
            PlatformButton(url: page) { Text("查看官方页面") }
        }
    }
}
