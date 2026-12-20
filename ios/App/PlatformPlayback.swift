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

struct PlatformEpisodes: View {
    let platform: PlatformCatalog
    let video: Video

    var body: some View {
        Text("播放、会员权限和可看范围由平台提供。点左上角关闭可返回详情。")
            .font(.footnote).foregroundStyle(.secondary)
        if platform == .series, let line = video.lines.first, !line.episodes.isEmpty {
            Text("选集").font(.headline)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 110))]) {
                ForEach(line.episodes) { episode in
                    if let url = platform.watch(video.id, episode: episode.address) {
                        PlatformButton(url: url) {
                            Text(episode.name).font(.subheadline).lineLimit(2)
                                .frame(maxWidth: .infinity, minHeight: 42)
                        }.buttonStyle(.bordered)
                    }
                }
            }
        }
    }
}
