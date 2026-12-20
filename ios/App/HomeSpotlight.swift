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
    @State private var visible = false
    @State private var atTop = true
    @GestureState private var touching = false
    @AppStorage("CatTV.heroRotate") private var rotate = true

    private var running: Bool {
        rotate && visible && atTop && !touching && !reduceMotion && !voiceOver && phase == .active && videos.count > 1
    }

    var body: some View {
        TabView(selection: $index) {
            ForEach(Array(videos.enumerated()), id: \.element.id) { offset, video in
                SpotlightPage(video: video, source: source, layout: layout, selected: offset == index, backdrop: $backdrop)
                    .tag(offset)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .frame(height: height)
        .overlay(alignment: layout.split ? .bottomLeading : .bottom) {
            if videos.count > 1 {
                HStack(spacing: 6) {
                    ForEach(videos.indices, id: \.self) { n in
                        Capsule().fill(n == index ? Color.white : Color.white.opacity(0.38))
                            .frame(width: n == index ? 18 : 6, height: 6)
                    }
                }.padding(.bottom, 14).padding(.leading, layout.split ? layout.inset + 8 : 0)
                    .allowsHitTesting(false).accessibilityHidden(true)
            }
        }
        .background {
            GeometryReader { proxy in
                let y = proxy.frame(in: .named("catalog-scroll")).minY
                Color.clear.onAppear { atTop = y >= -2 }
                    .onChange(of: y >= -2) { atTop = $0 }
            }
        }
        .simultaneousGesture(DragGesture(minimumDistance: 4).updating($touching) { _, state, _ in state = true })
        .onAppear { visible = true }
        .onDisappear { visible = false }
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
    let selected: Bool
    @Binding var backdrop: UIImage?
    @StateObject private var poster = PosterModel()

    var body: some View {
        NavigationLink { DetailView(summary: video, source: source) } label: {
            GeometryReader { proxy in
                let size = proxy.size
                ZStack(alignment: layout.split ? .bottomLeading : .bottom) {
                    Color.black.opacity(0.5)
                    if let image = poster.image {
                        Image(uiImage: image).resizable().scaledToFill()
                            .frame(width: size.width, height: size.height)
                            .clipped().blur(radius: 34).scaleEffect(1.15)
                        Image(uiImage: image).resizable().scaledToFill()
                            .frame(width: layout.tablet ? size.height * 0.73 : size.width, height: size.height)
                            .clipped()
                            .mask(LinearGradient(colors: layout.tablet ? [.clear,.white,.white,.white,.clear] : [.white,.white], startPoint: .leading, endPoint: .trailing))
                            .frame(width: size.width, alignment: layout.split ? .trailing : .center)
                    } else if poster.failure == nil {
                        ProgressView().tint(.white).frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    LinearGradient(stops: [.init(color: .black.opacity(0.34), location: 0),
                                           .init(color: .clear, location: 0.26),
                                           .init(color: .black.opacity(0.08), location: 0.53),
                                           .init(color: .black.opacity(0.85), location: 1)],
                                   startPoint: .top, endPoint: .bottom)
                    if layout.split {
                        LinearGradient(colors: [.black.opacity(0.65), .clear], startPoint: .leading, endPoint: .trailing)
                    }
                    caption.frame(width: layout.split ? size.width * 0.44 : size.width, alignment: layout.split ? .leading : .center)
                }.frame(width: size.width, height: size.height).clipped().contentShape(Rectangle())
            }
        }.buttonStyle(.plain)
        .accessibilityLabel(video.name).accessibilityIdentifier("spotlight-\(video.id)")
        .accessibilityValue(poster.image == nil ? "正在加载" : "海报已加载")
        .task(id: video.poster) { await poster.load(address: video.poster, source: source) }
        .onReceive(poster.$image) { image in if selected, let image { backdrop = image } }
        .onChange(of: selected) { active in if active { backdrop = poster.image } }
    }

    private var caption: some View {
        VStack(alignment: layout.split ? .leading : .center, spacing: 7) {
            Text(video.name).font(.system(size: layout.split ? 36 : 24, weight: .bold)).lineLimit(2)
            let meta = [video.year, video.area, video.genre].filter { !$0.isEmpty && $0 != "0" }.joined(separator: " · ")
            if !meta.isEmpty { Text(meta).font(.subheadline).lineLimit(1) }
            if !video.remarks.isEmpty {
                Text(video.remarks).font(.subheadline.weight(.semibold)).lineLimit(1)
                    .padding(.horizontal, 10).padding(.vertical, 4).background(.ultraThinMaterial, in: Capsule())
            }
            if !video.content.isEmpty {
                Text(HTMLSummary.plainText(video.content)).font(.footnote).lineLimit(2)
            }
        }.multilineTextAlignment(layout.split ? .leading : .center).foregroundStyle(.white)
            .shadow(color: .black.opacity(0.6), radius: 3, y: 1)
            .padding(.horizontal, layout.split ? layout.inset + 8 : 24).padding(.bottom, 34)
    }
}
