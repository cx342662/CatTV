import SwiftUI
import AVKit
import MediaPlayer
import CatTVCore

@MainActor
final class PlaybackModel: ObservableObject {
    @Published private(set) var comments: [TimedComment] = []
    @Published var commentOffset = 0.0
    func resetComments() { comments = []; commentOffset = 0 }
    func loadText(_ url: URL, comments: Bool, local: Bool) async throws {
        guard !resolving, hasItem else { throw SourceError.invalidConfiguration("请先开始播放") }
        let expected = token
        let data = try await Task.detached { () throws -> Data in
            let limit = 4194304
            if local {
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                let file = try FileHandle(forReadingFrom: url)
                defer { try? file.close() }
                return try file.read(upToCount: limit + 1) ?? Data()
            }
            var request = URLRequest(url: url, timeoutInterval: 20)
            request.httpShouldHandleCookies = false
            let (bytes, response) = try await URLSession.shared.bytes(for: request)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                throw SourceError.invalidConfiguration("下载失败，请检查地址或服务状态")
            }
            var body = Data()
            for try await byte in bytes {
                guard body.count < limit else { throw SourceError.invalidConfiguration("文件超过 4 MB") }
                body.append(byte)
            }
            return body
        }.value
        let decoded = try await Task.detached { () throws -> ([TimedComment], [SubtitleCue]) in
            if comments { return (try TimedComment.decode(data), []) }
            return ([], try SubtitleDocument.decode(data))
        }.value
        guard expected == token, hasItem else { throw SourceError.invalidConfiguration("播放内容已切换，请重新加载") }
        if comments { self.comments = decoded.0; commentOffset = 0 }
        else { setSubtitles(decoded.1, name: url.lastPathComponent.isEmpty ? "网络字幕" : url.lastPathComponent) }
    }
    @Published private(set) var subtitleCues: [SubtitleCue] = []
    @Published private(set) var subtitleName: String?
    @Published var subtitleOffset = 0.0
    func setSubtitles(_ cues: [SubtitleCue], name: String) { subtitleCues = cues; subtitleName = name; subtitleOffset = 0 }
    func clearSubtitles() { subtitleCues = []; subtitleName = nil; subtitleOffset = 0 }
    func importSubtitles(from url: URL) async throws {
        let expected = token
        guard hasItem else { throw SourceError.invalidConfiguration("请先开始播放") }
        let cues = try await Task.detached {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            return try SubtitleDocument.decode(Data(contentsOf: url))
        }.value
        guard expected == token, hasItem else { throw SourceError.invalidConfiguration("播放内容已经切换，请重新导入字幕") }
        setSubtitles(cues, name: url.lastPathComponent)
    }
    enum ScreenScale: String, CaseIterable {
        case fit = "适应画面"
        case stretch = "拉伸填满"
        case crop = "居中裁剪"

        var gravity: AVLayerVideoGravity {
            switch self {
            case .fit: return .resizeAspect
            case .stretch: return .resize
            case .crop: return .resizeAspectFill
            }
        }
    }
    @Published private(set) var screenScale: ScreenScale = .fit
    private var scaleKey: String? {
        guard !isLive, let source, let video else { return nil }
        return "CatTV.scale." + LibraryIdentity.video(source: source, videoID: video.id)
    }
    func selectScale(_ scale: ScreenScale) {
        guard !isLive else { return }
        screenScale = scale
        driver.applyScale(scale, host: inlineHost, canvas: fullCanvas)
        if let scaleKey { UserDefaults.standard.set(scale.rawValue, forKey: scaleKey) }
    }
    static let speeds: [Float] = [0.75, 1, 1.25, 1.5, 1.75, 2, 3]
    @Published private(set) var selectedSpeed: Float = 1
    private var speedKey: String? {
        guard !isLive, let source, let video else { return nil }
        return "CatTV.speed." + LibraryIdentity.video(source: source, videoID: video.id)
    }
    private weak var acceleratedItem: AVPlayerItem?
    func setTemporarySpeed(_ active: Bool) {
        if let engine {
            if !isLive { engine.speed = active && isPlaying ? temporarySpeed : selectedSpeed }
            return
        }
        if active {
            guard !isLive, player.rate > 0, let item = player.currentItem else { return }
            acceleratedItem = item
            player.rate = temporarySpeed
        } else {
            defer { acceleratedItem = nil }
            guard let acceleratedItem, acceleratedItem === player.currentItem, player.rate > 0 else { return }
            player.rate = selectedSpeed
        }
    }
    func selectSpeed(_ speed: Float) {
        guard !isLive, Self.speeds.contains(speed) else { return }
        selectedSpeed = speed
        driver.applySpeed(speed)
        if engine != nil { player.defaultRate = speed }
        if let speedKey { UserDefaults.standard.set(speed, forKey: speedKey) }
    }
    private func restoreSpeed() {
        let saved = speedKey.map { UserDefaults.standard.float(forKey: $0) } ?? 0
        let normal = UserDefaults.standard.float(forKey: "CatTV.defaultSpeed")
        selectedSpeed = Self.speeds.contains(saved) ? saved : (!isLive && Self.speeds.contains(normal) ? normal : 1)
        player.defaultRate = selectedSpeed
    }
    enum Kernel: String, CaseIterable {
        case system = "AVPlayer"
        case ijk = "IJK"
        case vlc = "VLC"
        case mpv = "mpv"
    }
    @Published private(set) var kernel = Kernel(rawValue: UserDefaults.standard.string(forKey: "CatTV.kernel") ?? "") ?? .system
    @Published private(set) var engine: CTVEngine?
    private var driver: any PlaybackDriver {
        if let engine { return engine }
        return player
    }
    private var trackSelections = [Bool:Int]()
    private var trackRestore: Task<Void, Never>?

    func rememberTrack(_ index: Int?, subtitle: Bool) { trackSelections[subtitle] = index }

    func chooseEmbeddedTrack(_ index: Int, subtitle: Bool) {
        if driver.selectTrack(index, subtitle: subtitle, group: nil) {
            rememberTrack(index, subtitle: subtitle)
            trace.mark(subtitle ? "切换字幕" : "切换音轨")
        }
    }

    private func restoreTrackSelections() {
        guard !trackSelections.isEmpty else { return }
        let expected = token
        let saved = trackSelections
        trackRestore?.cancel()
        trackRestore = Task { @MainActor [weak self] in
            for (subtitle, index) in saved {
                let group: AVMediaSelectionGroup?
                if let asset = self?.player.currentItem?.asset {
                    group = try? await asset.loadMediaSelectionGroup(for: subtitle ? .legible : .audible)
                } else { group = nil }
                guard let self, !Task.isCancelled, self.token == expected, self.trackSelections[subtitle] == index else { return }
                if !self.driver.selectTrack(index, subtitle: subtitle, group: group) {
                    self.trace.mark("新内核无对应轨道，使用默认轨道")
                }
            }
        }
    }
    var engineSurface: UIView? { engine?.surface }
    var displayedFrame: UIImage? { engine?.displayedFrame }
    weak var inlineHost: AVPlayerViewController?
    weak var fullCanvas: FullScreenCanvas?
    @Published private(set) var trace = PlaybackTrace()
    @Published private(set) var outputConfirmed = false
    private var bufferCount = 0
    private var refreshed = false
    private var renderAttached: Bool {
        if let engine { return engine.surface.window != nil }
        return fullCanvas?.window != nil || inlineHost?.viewIfLoaded?.window != nil
    }
    var hasVideoOutput: Bool {
        if let engine { return engine.videoOutput && engine.surface.window != nil && !engine.surface.bounds.isEmpty }
        guard player.currentItem?.status == .readyToPlay else { return false }
        if let view = fullCanvas, view.window != nil, view.videoLayer.player === player {
            return view.videoLayer.isReadyForDisplay && !view.bounds.isEmpty
        }
        guard let host = inlineHost, host.player === player, host.viewIfLoaded?.window != nil else { return false }
        return host.isReadyForDisplay && host.viewIfLoaded?.bounds.isEmpty == false
    }

    func beginSharePlayback(_ provider: CloudShare.Provider) {
        newTrace("网盘官网播放器")
        trace.set("网盘", provider.rawValue)
        trace.set("播放状态", "正在读取分享")
    }

    private func newTrace(_ kind: String, session: PlaybackTrace? = nil) {
        trace = session ?? PlaybackTrace()
        refreshed = false
        trackSelections.removeAll()
        bufferCount = 0
        trace.set("运行方式", kind)
        trace.set("播放状态", "准备中")
        trace.set("缓冲次数", "0")
        trace.mark("开始播放请求")
    }

    private func selectDefault(for url: URL, format: String? = nil) {
        guard sessionKernel == nil, UserDefaults.standard.object(forKey: "CatTV.kernel") == nil,
              recovery.kernels.isEmpty else { return }
        if ["mkv","webm","avi","flv","ass","mka"].contains(format ?? url.pathExtension.lowercased()) { kernel = .mpv }
    }
    private var polling: Task<Void, Never>?
    private var mediaURL: URL?
    private var wantedPosition: Double?
    private var seekID = UUID()
    private var pausedByUser = false
    private var hasItem: Bool { engine != nil || player.currentItem != nil }
    var currentSeconds: Double { engine?.position ?? player.currentTime().seconds }
    var volume: Float {
        get { player.volume }
        set { player.volume = newValue; engine?.applyVolume(newValue) }
    }
    var currentRate: Float { engine.map { $0.playing ? $0.speed : 0 } ?? player.rate }
    private var engineSizing: Int { screenScale == .fit ? 0 : (screenScale == .stretch ? 1 : 2) }
    private var recovery = PlaybackRecovery()
    private var opening: Task<Void, Never>?
    private var requestedPosition = 0.0
    private var preload: Task<Void, Never>?
    private var preloaded: AVURLAsset?
    private var preloadFor: String?
    @Published private(set) var preparedEpisode: String?

    func clearPreload() {
        preload?.cancel()
        preload = nil
        preloaded?.cancelLoading()
        preloaded = nil
        preloadFor = nil
        preparedEpisode = nil
    }

    private func prepareNext(after episode: Episode, seconds: Double, duration: Double) {
        let lead = UserDefaults.standard.integer(forKey: "CatTV.prepareNext")
        guard [30, 60, 120].contains(lead) else {
            if preloadFor != nil { clearPreload() }
            return
        }
        guard enabled("playNext"), kernel == .system, preferredKernel == .system,
              duration.isFinite, duration > 0, seconds > 0,
              duration - seconds - skipSettings.outro <= Double(lead), preloadFor == nil,
              let source, [0, 1].contains(source.type), !source.isDouban, source.platform == nil,
              source.headers.isEmpty, (source.playUrl ?? "").isEmpty, selectedParser == nil,
              let line, !PlaybackLine.isPreview(line.name),
              let index = line.episodes.firstIndex(where: { $0.id == episode.id }),
              line.episodes.indices.contains(index + 1) else { return }
        let next = line.episodes[index + 1]
        guard !PlaybackLine.isPreview(next.name), let url = URL(string: next.address),
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil,
              url.user == nil, url.password == nil, !next.address.contains("|"),
              ["mp4", "mov", "m4v", "m3u8"].contains(url.pathExtension.lowercased()),
              CloudShare(next.address) == nil else { return }
        let asset = AVURLAsset(url: url)
        preloadFor = next.address
        preloaded = asset
        preload = Task { @MainActor [weak self] in
            let canPlay = (try? await asset.load(.isPlayable)) == true
            guard let self, !Task.isCancelled, self.preloaded === asset else { return }
            if canPlay { self.preparedEpisode = next.name }
            else { self.preloaded = nil }
        }
    }

    private func takePreparedAsset(_ url: URL) -> AVURLAsset? {
        guard let asset = preloaded, preparedEpisode != nil, asset.url == url else {
            clearPreload()
            return nil
        }
        preloaded = nil
        clearPreload()
        return asset
    }

    private var expectsAudioOnly: Bool {
        ["mp3","m4a","aac","flac","wav","ogg","opus"].contains(mediaURL?.pathExtension.lowercased() ?? "")
    }

    private func didReachEnd(_ episode: Episode) {
        if !isLive && !outputConfirmed && !expectsAudioOnly && renderAttached && !hasVideoOutput &&
            UIApplication.shared.applicationState == .active && !player.isExternalPlaybackActive {
            let hasVideo = engine != nil || player.currentItem?.tracks.contains { $0.assetTrack?.mediaType == .video } == true
            if hasVideo {
                trace.failure("结束时仍未收到视频帧")
                recoverMedia(episode, message: "播放已结束，但未收到视频画面。")
                return
            }
        }
        trace.set("播放状态", "媒体结束")
        finishEpisode()
    }

    private func finishEpisode() {
        guard !skipEndApplied else { return }
        skipEndApplied = true
        trace.mark("播放结束")
        if enabled("playNext") && hasAdjacent(1) { advance(1) }
        else { stop() }
    }
    private var alternatives: PlaybackAlternatives?
    @Published private(set) var pendingDrive: (owner: UUID, route: DrivePresentation)?
    func takeDrives(for owner: UUID) -> DrivePresentation? {
        guard let pendingDrive, pendingDrive.owner == owner else { return nil }
        self.pendingDrive = nil
        return pendingDrive.route
    }
    func takeDrive(for owner: UUID) -> CloudShare? { takeDrives(for: owner)?.share }

    private var resources: [ResolvedPlayback] = []
    private var attempted = Set<Int>()
    @Published private(set) var qualityNames: [String] = []
    @Published private(set) var qualityIndex = 0

    private func releaseChoices() {
        resources = []
        attempted.removeAll()
        qualityIndex = 0
        qualityNames = []
    }

    private func accept(_ result: ResolvedPlayback) {
        resources = [result] + result.backups
        attempted = [0]
        if resources.count > 1 {
            qualityNames = resources.enumerated().map { offset, item in
                let raw = item.title.trimmingCharacters(in: .whitespacesAndNewlines)
                if raw.isEmpty { return offset == 0 ? "默认" : "备用 \(offset)" }
                return raw
            }
        }
    }

    func selectQuality(_ index: Int) {
        guard !resolving, let currentEpisode, resources.indices.contains(index), index != qualityIndex else { return }
        let position = isLive ? 0 : max(0, wantedPosition ?? (currentSeconds.isFinite ? currentSeconds : elapsedSeconds))
        attempted = []
        recovery.kernels.removeAll()
        open(currentEpisode, inheritedPosition: position, retrying: true, choice: index, paused: pausedByUser)
    }

    private func recoverAddress(_ episode: Episode, at seconds: Double) -> Bool {
        guard enabled("autoAddress"), recovery.remaining > 0, let next = resources.indices.first(where: { !attempted.contains($0) }) else { return false }
        recovery.remaining -= 1
        recoveryNotice = "正在尝试 " + qualityNames[next]
        open(episode, inheritedPosition: seconds, retrying: true, choice: next, paused: pausedByUser)
        return true
    }
    @Published private(set) var recoveryNotice: String?
    @Published private(set) var currentFeature: (owner: UUID, site: SourceSite, video: Video)?

    private var sessionKernel: Kernel?
    private var preferredKernel: Kernel {
        sessionKernel ?? defaultKernel
    }
    var defaultKernel: Kernel {
        Kernel(rawValue: UserDefaults.standard.string(forKey: "CatTV.kernel") ?? "") ?? .system
    }
    var temporarySpeed: Float {
        let speed = UserDefaults.standard.float(forKey: "CatTV.holdSpeed")
        return max(selectedSpeed, [1.5, 2, 2.5, 3].contains(speed) ? speed : 2)
    }
    var brightnessKey: String? {
        guard let source, let video, !isLive else { return nil }
        return "CatTV.brightness." + LibraryIdentity.video(source: source, videoID: video.id)
    }
    var bufferedSeconds: Double {
        guard engine == nil, let item = player.currentItem else { return 0 }
        let position = elapsedSeconds
        return item.loadedTimeRanges.map(\.timeRangeValue).filter {
            $0.start.seconds <= position + 0.5 && $0.end.seconds.isFinite && $0.end.seconds >= position
        }.map { $0.end.seconds }.max() ?? 0
    }
    private func enabled(_ key: String) -> Bool {
        UserDefaults.standard.object(forKey: "CatTV." + key) as? Bool ?? true
    }

    private func beginEpisode() {
        recovery = PlaybackRecovery()
        if let source, let video { recovery.beginSource(LibraryIdentity.video(source: source, videoID: video.id)) }
        if let line { recovery.beginLine(line.id) }
        kernel = preferredKernel
        recoveryNotice = nil
    }

    var waitingForFirstFrame: Bool {
        hasItem && !pausedByUser && !outputConfirmed && !hasVideoOutput && !isLive
    }

    private func monitorOpening(_ episode: Episode) {
        opening?.cancel()
        let expected = token
        let attempt = trace.elapsed
        var watchdog = FrameWatchdog()
        var rebuffers = RebufferWindow()
        var lastSeek = seekID
        opening = Task { @MainActor [weak self] in
            var loaded = false
            var buffering = false
            var lastSample = -2000
            var previous = ProcessInfo.processInfo.systemUptime
            var onlyAudio = false
            var softWarning = false
            var detached = 0.0
            var clockConfirmed = false
            while !Task.isCancelled {
                do { try await Task.sleep(nanoseconds: 200_000_000) } catch { return }
                guard let self, self.token == expected, self.hasItem else { return }
                let now = ProcessInfo.processInfo.systemUptime
                defer { previous = now }
                let item = self.player.currentItem
                let engine = self.engine
                if !loaded && (engine?.mediaLoaded == true || item?.status == .readyToPlay) {
                    self.trace.set("媒体打开耗时", String(self.trace.elapsed - attempt) + " ms")
                    self.trace.set("播放状态", "已打开，等待输出")
                    self.trace.mark("媒体已打开")
                    self.restoreTrackSelections()
                    loaded = true
                }
                if loaded && self.trace.elapsed - lastSample >= 1000 {
                    lastSample = self.trace.elapsed
                    if let engine {
                        let info = engine.metrics
                        for (key, value) in info { self.trace.set(key, value) }
                        if !softWarning && info["实际硬解"] == "no" && (Int(info["视频宽"] ?? "") ?? 0) >= 3840 {
                            self.trace.mark("高分辨率视频当前使用软解")
                            self.recoveryNotice = "4K 当前为软件解码，可能掉帧或发热"
                            softWarning = true
                        }
                    } else if let item {
                        let tracks = item.tracks.compactMap(\.assetTrack)
                        onlyAudio = tracks.contains { $0.mediaType == .audio } && !tracks.contains { $0.mediaType == .video } &&
                            self.mediaURL?.pathExtension != "m3u8" && !self.isLive
                        for track in tracks where track.mediaType == .audio || track.mediaType == .video {
                            if let formats = track.formatDescriptions as? [CMFormatDescription], let first = formats.first {
                                let number = CMFormatDescriptionGetMediaSubType(first)
                                let codec = String(bytes: [24,16,8,0].map { UInt8(truncatingIfNeeded: number >> $0) }, encoding: .ascii)
                                if let codec, ["avc1","avc3","hvc1","hev1","dvh1","dvhe","av01","vp09","aac ","mp4a","ac-3","ec-3","alac","flac","Opus"].contains(codec) {
                                    self.trace.set(track.mediaType == .video ? "视频编码" : "音频编码", codec)
                                }
                            }
                        }
                        if let entry = item.accessLog()?.events.last {
                            for (key, rate) in [("实测带宽 kbps", entry.observedBitrate), ("视频标称码率 kbps", entry.indicatedBitrate)]
                            where rate.isFinite && rate > 0 && rate < 1e12 {
                                self.trace.set(key, String(Int(rate / 1000)))
                            }
                            self.trace.set("掉帧", String(entry.numberOfDroppedVideoFrames))
                            self.trace.set("系统停滞次数", String(entry.numberOfStalls))
                        }
                    }
                }
                let audio = onlyAudio || self.expectsAudioOnly
                let inactive = self.pausedByUser || self.interruptedPlaying || self.player.isExternalPlaybackActive ||
                    UIApplication.shared.applicationState != .active
                let missingView = !audio && !self.renderAttached && self.isPlaying
                detached = missingView && !inactive ? detached + min(now - previous, 1) : 0
                if detached >= 3, detached - min(now - previous, 1) < 3 {
                    self.trace.mark("播放时未挂载渲染视图，等待恢复")
                }
                // A hidden view may be intentional (PiP or background audio).
                // Avoid spurious decoder changes; continue watching on reattach.
                let suspended = inactive || missingView
                let didSeek = lastSeek != self.seekID
                let state = watchdog.observe(interval: now - previous, running: self.isPlaying, time: self.currentSeconds,
                                              picture: self.hasVideoOutput, serial: engine?.frameSerial,
                                              audioOnly: audio, suspended: suspended, didSeek: didSeek)
                let waiting = item != nil ? self.player.timeControlStatus == .waitingToPlayAtSpecifiedRate : loaded && !self.isPlaying
                let reset = suspended || !self.outputConfirmed || self.isLive || self.resumeSeekPending ||
                    self.wantedPosition != nil || didSeek
                lastSeek = self.seekID
                let repeated = rebuffers.observe(interval: now - previous, buffering: waiting, reset: reset)
                if suspended || didSeek { continue }
                if repeated {
                    self.trace.mark("45 秒内至少三次持续缓冲，合计达到 12 秒")
                    let seconds = self.currentSeconds
                    let position = seconds.isFinite && seconds > 0 ? seconds : max(self.elapsedSeconds, self.requestedPosition)
                    // Don't tear down a working decoder or launch a new search
                    // when the user has no alternate URL or matching episode.
                    if self.recoverAddress(episode, at: position) || self.tryNextLine(episode, position: position) { return }
                    self.trace.mark("没有可自动切换的同集地址，保持当前播放")
                }
                if waiting != buffering {
                    buffering = waiting
                    if waiting {
                        self.bufferCount += 1
                        self.trace.set("缓冲次数", String(self.bufferCount))
                        self.trace.set("播放状态", "缓冲中")
                        self.trace.mark("开始缓冲")
                    } else { self.trace.mark("结束缓冲") }
                }
                switch state {
                case .firstVideo, .audioOnly:
                    self.outputConfirmed = true
                    if !softWarning { self.recoveryNotice = nil }
                    if state == .firstVideo {
                        self.trace.set("播放状态", "已输出视频帧，等待时钟推进")
                        self.trace.set("首帧总耗时", String(self.trace.elapsed) + " ms")
                        self.trace.set("本次内核首帧", "\(self.trace.elapsed - attempt) ms")
                        self.trace.mark("视频首帧输出")
                    } else {
                        self.trace.set("播放状态", "纯音频时钟推进")
                        self.trace.mark("纯音频时钟开始推进")
                    }
                case .playing:
                    self.trace.set("播放状态", audio ? "音频时钟推进" : "视频已输出，时钟推进")
                    if !clockConfirmed {
                        clockConfirmed = true
                        self.trace.mark("输出后播放时钟持续推进")
                    }
                case .noPicture, .stalled:
                    let reason = state == .noPicture ? "视频渲染未输出或画面停滞" : "媒体连接或播放停滞"
                    self.trace.failure(reason)
                    self.recoverMedia(episode, message: reason)
                    return
                default: break
                }
            }
        }
    }

    private func switchFailedKernel() -> Bool {
        guard enabled("autoKernel"), !player.isExternalPlaybackActive,
              let next = recovery.nextKernel(after: kernel) else { return false }
        trace.set("内核回退", kernel.rawValue + " → " + next.rawValue)
        trace.mark("内核恢复 " + kernel.rawValue + " → " + next.rawValue)
        recoveryNotice = "正在尝试 " + next.rawValue
        kernel = next
        return true
    }

    private func recoverMedia(_ episode: Episode, message: String) {
        guard let url = mediaURL, currentEpisode?.address == episode.address else { return }
        if useEmbeddedPlayer(episode) { return }
        let seconds = isLive ? 0 : max(0, wantedPosition ?? (elapsedSeconds > 0 ? elapsedSeconds : requestedPosition))
        let status = player.currentItem?.errorLog()?.events.last?.errorStatusCode
        let http = trace.failedHTTP ?? status.flatMap { (400...599).contains($0) ? $0 : nil }
        if let http {
            trace.failure("请求失败 HTTP \(http)")
            if [401,403,404,410].contains(http), !refreshed,
               source?.type == 4 || source?.isCatPawDirectory == true, recovery.remaining > 0,
               enabled("autoAddress") {
                refreshed = true
                recovery.remaining -= 1
                trace.mark("重新取得播放地址")
                open(episode, inheritedPosition: seconds, retrying: true, paused: pausedByUser)
                return
            }
            if recoverAddress(episode, at: seconds) { return }
            recoverRoute(episode, position: seconds, message: "媒体请求失败（HTTP \(http)），请检查线路或登录状态。")
            return
        }
        if let error = player.currentItem?.error as NSError? {
            trace.failure("系统播放错误", error: error)
            if error.domain == NSURLErrorDomain {
                if recoverAddress(episode, at: seconds) { return }
                recoverRoute(episode, position: seconds, message: message)
                return
            }
        } else { trace.mark("媒体打开、解码或渲染失败") }
        if recoverAddress(episode, at: seconds) { return }
        let external = player.allowsExternalPlayback
        if switchFailedKernel() {
            let paused = pausedByUser
            token = UUID()
            resolving = false
            do {
                try play(url: url, episode: episode, position: seconds)
                player.allowsExternalPlayback = external
                if paused { pauseMedia() }
                return
            } catch { trace.failure("回退内核初始化", error: error) }
        }
        recoverRoute(episode, position: seconds, message: message)
    }

    @Published private(set) var retryMessage: String?

    var retryShares: [CloudShare] {
        guard retryMessage != nil, !resolving, !isLive, alternatives != nil else { return [] }
        return recovery.originalDriveVideo?.cloudShares ?? []
    }

    func selectRetryShare(_ share: CloudShare) {
        guard retryMessage != nil, !resolving, !isLive, let owner = alternatives?.owner,
              let route = recovery.retryPresentation(for: share) else { return }
        trace.mark("用户改选原影片的网盘分享")
        stop()
        pendingDrive = (owner, route)
    }

    func retry() {
        guard retryMessage != nil, !resolving, let currentEpisode else { return }
        open(currentEpisode, inheritedPosition: elapsedSeconds)
    }

    private func offerRetry(_ episode: Episode, position: Double, message: String) {
        trace.finishFailure()
        trace.mark("没有更多可自动尝试的地址、内核或线路")
        guard !isLive, alternatives != nil else { stop(); failure = message; return }
        saveProgress()
        task?.cancel()
        task = nil
        token = UUID()
        resolving = false
        recoveryNotice = nil
        detachItem()
        clearPreload()
        cancelWebParsing()
        endAudio()
        currentEpisode = episode
        elapsedSeconds = position.isFinite ? max(0, position) : 0
        retryMessage = message
    }

    private func tryNextLine(_ episode: Episode, position: Double) -> Bool {
        guard enabled("autoLine"), !isLive, let video, let source, recovery.remaining > 0,
              !source.isDouban, !source.hasBiliPlayer, let line,
              line.equivalent(to: episode)?.address == episode.address else { return false }
        let season = video.seasonNumber(of: episode, in: line)
        for candidate in playbackLines where !recovery.lines.contains(candidate.id) {
            guard let same = video.equivalentEpisode(to: episode, season: season, on: candidate) else { continue }
            // Opaque IDs can legitimately be reused with a different type-4 flag.
            if same.address == episode.address && (source.type != 4 || candidate.name == line.name) { continue }
            recovery.remaining -= 1
            recovery.beginLine(candidate.id)
            self.line = candidate
            activeLineID = candidate.id
            recoveryNotice = "切换线路 · " + candidate.name + " · " + same.name
            trace.mark("切换到同集的另一条线路")
            open(same, inheritedPosition: position, retrying: true, paused: pausedByUser)
            return true
        }
        return false
    }

    private func recoverRoute(_ episode: Episode, position: Double, message: String) {
        guard !isLive, let video, let source, recovery.remaining > 0, !source.isDouban,
              !source.hasBiliPlayer, let line, !PlaybackLine.isPreview(line.name),
              line.equivalent(to: episode)?.address == episode.address else {
            offerRetry(episode, position: position, message: message)
            return
        }
        if tryNextLine(episode, position: position) { return }
        guard enabled("autoSource"), let alternatives, let history = alternatives.history else {
            offerRetry(episode, position: position, message: message)
            return
        }
        saveProgress()
        detachItem()
        task?.cancel()
        token = UUID()
        let expected = token
        resolving = true
        recoveryNotice = "正在查找同集的其他版本和站点"
        let attempted = recovery.sources
        let season = video.seasonNumber(of: episode, in: line)
        let chart = alternatives.chartMovie
        task = Task { @MainActor [weak self] in
            let candidates: ([SearchSourceResult]) -> [MatchingEpisode] = { results in
                MatchingEpisode.candidates(results, session: expected, video: video, episode: episode,
                                           season: season, excluding: attempted, chartMovie: chart)
            }
            let matches = await alternatives.choices(for: video) { !candidates($0).isEmpty }
            guard let self, !Task.isCancelled, self.token == expected else { return }
            if self.enabled("autoSource"), let candidate = candidates(matches).first {
                self.recovery.remaining -= 1
                self.useMatch(candidate, alternatives: alternatives, history: history, position: position)
                return
            }
            self.offerRetry(episode, position: position, message: message + "，未找到其他可用的同集线路。")
        }
    }

    var canFindSameEpisode: Bool {
        guard !resolving, !isLive, alternatives != nil, let source, let line, let currentEpisode,
              !source.hasBiliPlayer, !source.isDouban, !source.isWidgetFeed else { return false }
        return line.equivalent(to: currentEpisode)?.address == currentEpisode.address
    }

    func matchingEpisodes() async -> [MatchingEpisode] {
        guard canFindSameEpisode, let alternatives, let video, let source, let currentEpisode, let line else { return [] }
        let session = token
        let results = await alternatives.choices(for: video)
        guard !Task.isCancelled, session == token else { return [] }
        return MatchingEpisode.candidates(results, session: session, video: video, episode: currentEpisode,
                                           season: video.seasonNumber(of: currentEpisode, in: line), excluding: [LibraryIdentity.video(source: source, videoID: video.id)],
                                           chartMovie: alternatives.chartMovie)
    }

    func switchSource(_ candidate: MatchingEpisode) -> Bool {
        guard token == candidate.session, !resolving, let alternatives, let history = alternatives.history else { return false }
        let position = elapsedSeconds
        saveProgress()
        detachItem()
        recovery = PlaybackRecovery()
        useMatch(candidate, alternatives: alternatives, history: history, position: position)
        return true
    }

    private func useMatch(_ match: MatchingEpisode, alternatives: PlaybackAlternatives, history: UserLibrary, position: Double) {
        recovery.beginSource(match.id)
        recovery.beginLine(match.line.id)
        source = match.site
        video = match.video
        selectedSeason = match.video.seasonNumber(of: match.episode, in: match.line)
        title = match.video.name
        line = match.line
        currentFeature = (alternatives.owner, match.site, match.video)
        selectedParser = nil
        resume = { history.resumePosition(source: match.site, video: match.video, episode: $0) }
        onProgress = { [weak self] in history.record(source: match.site, video: match.video, episode: $0, position: $1, duration: self?.durationSeconds) }
        loadSkipSettings()
        activeLineID = match.line.id
        recoveryNotice = "切换站点 · " + match.site.name + " · " + match.episode.name
        open(match.episode, inheritedPosition: position, retrying: true)
    }

    private func detachItem() {
        if let timeObserver { player.removeTimeObserver(timeObserver); self.timeObserver = nil }
        observation = nil
        releaseEngine()
        player.pause()
        player.currentItem?.cancelPendingSeeks()
        player.replaceCurrentItem(with: nil)
        // Switching episodes and routes can spend time in a new resolver.
        // Stop stale segment requests now instead of after the new player opens.
        if let previous = proxy {
            proxy = nil
            usingLANProxy = false
            Task { await previous.stop() }
        }
        currentEpisode = nil
        isPlaying = false
    }

    func selectKernel(_ next: Kernel) {
        guard !resolving else { return }
        UserDefaults.standard.set(next.rawValue, forKey: "CatTV.kernel")
        sessionKernel = nil
        applyKernel(next)
    }

    var canSwitchKernel: Bool { !resolving && mediaURL != nil && currentEpisode != nil }

    func selectTemporaryKernel(_ next: Kernel) {
        guard canSwitchKernel else { return }
        sessionKernel = next
        applyKernel(next)
    }

    private func applyKernel(_ next: Kernel) {
        guard next != kernel else { return }
        if hasItem { trace.mark("手动切换内核 " + next.rawValue) }
        clearPreload()
        beginEpisode()
        kernel = next
        guard let url = mediaURL, let episode = currentEpisode else { return }
        let seconds = isLive ? 0 : (wantedPosition ?? currentSeconds)
        let paused = pausedByUser
        let external = player.allowsExternalPlayback
        saveProgress()
        token = UUID()
        do {
            try play(url: url, episode: episode, position: seconds)
            player.allowsExternalPlayback = external
            if paused { pauseMedia() }
        } catch { stop(); failure = error.localizedDescription }
    }
    private func pauseMedia() {
        pausedByUser = true
        trace.set("播放状态", "暂停")
        trace.mark("暂停播放")
        driver.pausePlayback()
        if engine != nil { isPlaying = false; updateNowPlaying() }
    }
    private func resumeMedia() {
        guard hasItem else { return }
        pausedByUser = false
        trace.set("播放状态", "恢复中")
        trace.mark("恢复播放")
        driver.startPlayback()
    }
    private func releaseEngine() {
        opening?.cancel()
        opening = nil
        polling?.cancel()
        polling = nil
        trackRestore?.cancel()
        trackRestore = nil
        engine?.disposePlayback()
        engine = nil
        seekID = UUID()
        resumeSeekPending = false
        mediaURL = nil
        wantedPosition = nil
        pausedByUser = false
    }
    private func watchEngine(_ current: CTVEngine, episode: Episode, position: Double) {
        wantedPosition = position.isFinite && position > 0 && !isLive ? position : nil
        current.speed = selectedSpeed
        current.volume = volume
        current.sizing = engineSizing
        polling = Task { @MainActor [weak self, weak current] in
            let start = Date()
            while !Task.isCancelled {
                do { try await Task.sleep(nanoseconds: 200_000_000) } catch { return }
                guard let self, let current, current === self.engine else { return }
                current.poll()
                if current.failed || (current.ended && current.duration <= 0 && current.position <= 0 && self.elapsedSeconds == 0) {
                    self.trace.failure(self.kernel.rawValue + " 内核返回失败")
                    self.recoverMedia(episode, message: self.kernel.rawValue + " 无法播放该媒体，请更换内核或线路。")
                    return
                }
                if current.ended {
                    self.didReachEnd(episode)
                    return
                }
                self.isPlaying = current.playing && !self.pausedByUser
                if let target = self.wantedPosition, current.duration > 0 {
                    self.seekID = UUID()
                    current.seek(min(target, max(0, current.duration - 0.25)))
                    self.wantedPosition = nil
                    continue
                }
                if self.wantedPosition != nil && Date().timeIntervalSince(start) < 6 { continue }
                self.wantedPosition = nil
                self.track(seconds: current.position, duration: current.duration, episode: episode, running: self.isPlaying)
            }
        }
    }
    private func track(seconds: Double, duration: Double, episode: Episode, running: Bool) {
        guard seconds.isFinite, !resumeSeekPending else { return }
        elapsedSeconds = seconds
        if !isLive, !resolving, !resumeSeekPending, running {
            if !skipIntroApplied, duration.isFinite, duration > 0 {
                skipIntroApplied = true
                if let target = skipSettings.introTarget(position: seconds, duration: duration) { seek(seconds: target) }
            }
            prepareNext(after: episode, seconds: seconds, duration: duration)
            if !skipEndApplied, skipSettings.shouldAdvance(position: seconds, duration: duration) {
                finishEpisode()
                return
            }
        }
        if !resumeSeekPending, wantedPosition == nil, abs(seconds - lastProgressSave) >= 5 {
            onProgress?(episode, seconds)
            lastProgressSave = seconds
        }
        updateNowPlaying()
    }
    let player = AVPlayer()
    @Published private(set) var sniffer: WebMediaSniffer?

    private func cancelWebParsing() {
        guard let active = sniffer else { return }
        sniffer = nil
        active.cancel()
    }

    private func resolvePage(_ resource: ResolvedPlayback, timeout: Int, expected: UUID) async throws -> ResolvedPlayback {
        let started = ContinuousClock.now
        // Do not consume a signed or dynamic URL just to see if it is HTML.
        if StaticMedia.canInspectPage(resource.url),
           resource.headers.isEmpty && resource.cookies.isEmpty && timeout > 3, let media = try? await StaticMedia.fallback(resource) {
            try Task.checkCancellation()
            guard token == expected else { throw CancellationError() }
            return media
        }
        try Task.checkCancellation()
        guard token == expected else { throw CancellationError() }
        let page = WebMediaSniffer()
        sniffer = page
        defer { if sniffer === page { sniffer = nil } }
        let remaining = max(1, timeout - Int(started.duration(to: .now).components.seconds))
        return try await page.sniff(resource, timeout: remaining, trace: trace)
    }
    @Published private(set) var failure: String?
    @Published private(set) var embeddedURL: URL?
    @Published private(set) var officialEpisodePage: URL?
    @Published private(set) var title = ""
    @Published private(set) var episodeName = ""
    @Published private(set) var isPlaying = false
    @Published private(set) var isLive = false
    @Published private(set) var allowLANProxy = UserDefaults.standard.bool(forKey: "CatTV.allowLANProxy")
    @Published private(set) var usingLANProxy = false
    @Published private(set) var elapsedSeconds = 0.0
    private var lastProgressSave = 0.0
    @Published private(set) var resolving = false
    @Published private(set) var activeEpisodeID: Int?
    @Published private(set) var activeLineID: Int?
    @Published private(set) var skipSettings = PlaybackSkipSettings()
    private var resumeSeekPending = false
    private var skipIntroApplied = false
    private var skipEndApplied = false
    private var skipKey: String? {
        guard let source, let video, !isLive else { return nil }
        return "CatTV.skip." + LibraryIdentity.video(source: source, videoID: video.id)
    }
    func setSkip(intro: Double, outro: Double) {
        guard let skipKey else { return }
        skipSettings = PlaybackSkipSettings(intro: intro, outro: outro)
        do { UserDefaults.standard.set(try JSONEncoder().encode(skipSettings), forKey: skipKey) }
        catch { failure = error.localizedDescription }
    }
    private func loadSkipSettings() {
        skipSettings = PlaybackSkipSettings()
        if let skipKey, let data = UserDefaults.standard.data(forKey: skipKey) {
            do {
                let saved = try JSONDecoder().decode(PlaybackSkipSettings.self, from: data)
                skipSettings = PlaybackSkipSettings(intro: saved.intro, outro: saved.outro)
            } catch { failure = "跳过设置读取失败：\(error.localizedDescription)" }
        }
    }
    private let resolver: PlaybackResolver
    private var proxy: MediaHTTPProxy?
    private var onProgress: ((Episode, Double) -> Void)?
    private var resume: ((Episode) -> Double)?
    private var video: Video?
    private var selectedSeason: Int?
    private var source: SourceSite?
    @Published private(set) var selectedParser: ParserEndpoint?
    var parserChoices: [ParserEndpoint] { source?.hasBiliPlayer == true ? [] : source?.parsers ?? [] }
    func switchParser(_ parser: ParserEndpoint?) {
        guard !resolving, !isLive, let currentEpisode, parser != selectedParser else { return }
        selectedParser = parser
        open(currentEpisode, inheritedPosition: currentSeconds)
    }
    private var line: PlaybackLine?
    private var task: Task<Void, Never>?
    private var token = UUID()
    var seekSession: UUID { token }
    private var timeObserver: Any?
    private var observation: NSKeyValueObservation?
    private var rateObservation: NSKeyValueObservation?
    private var notifications: [NSObjectProtocol] = []
    private var remoteTargets: [(MPRemoteCommand, Any)] = []
    private var timer: Task<Void, Never>?
    @Published private(set) var stopDeadline: PlaybackDeadline?
    private var currentEpisode: Episode?
    private var interruptedPlaying = false
    init(resolver: PlaybackResolver = PlaybackResolver()) {
        self.resolver = resolver
        let center = NotificationCenter.default
        notifications.append(center.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: nil, queue: .main) { [weak self] notification in
            guard let item = notification.object as? AVPlayerItem else { return }
            Task { @MainActor [weak self] in
                guard let self, item === self.player.currentItem else { return }
                if let episode = self.currentEpisode { self.didReachEnd(episode) }
            }
        })
        notifications.append(center.addObserver(forName: .AVPlayerItemFailedToPlayToEndTime, object: nil, queue: .main) { [weak self] notification in
            guard let item = notification.object as? AVPlayerItem else { return }
            Task { @MainActor [weak self] in
                guard let self, item === self.player.currentItem, let episode = self.currentEpisode else { return }
                self.recoverMedia(episode, message: "媒体播放中断")
            }
        })
        notifications.append(center.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] notification in
            let type = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            let options = notification.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
            Task { @MainActor [weak self] in self?.interruption(type: type, options: options) }
        })
        notifications.append(center.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] notification in
            let reason = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt
            Task { @MainActor [weak self] in
                if reason == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue { self?.pauseMedia() }
            }
        })
        rateObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            Task { @MainActor [weak self] in guard let self, self.engine == nil else { return }; self.isPlaying = self.player.timeControlStatus == .playing; self.updateNowPlaying() }
        }
        installRemoteCommands()
    }
    func start(video: Video, source: SourceSite, line: PlaybackLine, episode: Episode, parser: ParserEndpoint? = nil, isLive: Bool = false, alternatives: PlaybackAlternatives? = nil, resume: @escaping (Episode) -> Double, progress: @escaping (Episode, Double) -> Void, inheritedPosition: Double? = nil, season: Int? = nil) {
        embeddedURL = nil
        officialEpisodePage = nil
        if scopedFile != nil || selectedFiles != nil { stop() }
        if self.alternatives?.owner != alternatives?.owner || (alternatives == nil && self.video?.id != video.id) {
            sessionKernel = nil
        }
        saveProgress()
        detachItem()
        clearPreload()
        pendingDrive = nil
        self.alternatives = alternatives
        currentFeature = alternatives.map { (owner: $0.owner, site: source, video: video) }
        selectedSeason = season
        self.video = video; self.source = source; self.line = line.mediaOnly ?? line
        selectedParser = parser
        self.isLive = isLive
        screenScale = scaleKey.flatMap { UserDefaults.standard.string(forKey: $0) }.flatMap(ScreenScale.init(rawValue:)) ?? .fit
        restoreSpeed()
        loadSkipSettings()
        self.resume = resume; onProgress = progress
        title = source.isDouban ? video.name + " · 预告片" : video.name
        activeLineID = line.id
        clearSubtitles()
        open(episode, inheritedPosition: inheritedPosition)
    }
    private func open(_ episode: Episode, inheritedPosition: Double? = nil, retrying: Bool = false,
                      choice: Int? = nil, paused: Bool = false) {
        if let choice {
            guard resources.indices.contains(choice) else { return }
            qualityIndex = choice
            attempted.insert(choice)
        } else { releaseChoices() }
        if !retrying {
            beginEpisode()
            if currentEpisode?.address != episode.address { clearSubtitles(); resetComments() }
        } else if choice == nil { kernel = preferredKernel }
        retryMessage = nil
        if retrying || preloadFor != episode.address { clearPreload() }
        let position = inheritedPosition ?? resume?(episode) ?? 0
        task?.cancel()
        cancelWebParsing()
        token = UUID()
        let expected = token
        resolving = true
        failure = nil
        guard let source, let line, let video else { resolving = false; return }
        if !retrying {
            newTrace(source.executionMode)
            if source.supportsDriveEpisodes && !isLive && alternatives != nil &&
                !PlaybackLine.isPreview(line.name) && !PlaybackLine.isPreview(episode.name) {
                recovery.originalDriveVideo = video.cloudShares.isEmpty ? nil : video
                recovery.originalTarget = CloudEpisodeTarget(
                    episode: episode.name, season: video.seasonNumber(of: episode, in: line))
            }
        }
        trace.newAddress()
        trace.set("运行方式", source.executionMode)
        trace.set("站点类型", String(source.type))
        trace.set("配置识别", "类型 " + String(source.type) + " · " + source.executionMode)
        trace.set("插件初始化", source.isCatPawServer ? "等待初始化或复用" : "无独立初始化请求")
        trace.set("详情结果", "已有选集，未观测详情请求")
        let lineIndex = video.lines.firstIndex { $0.name == line.name }
        trace.set("当前线路", lineIndex.map { "序号 " + String($0 + 1) } ?? "自选")
        let episodeIndex = line.episodes.firstIndex { $0.address == episode.address }
        trace.set("当前选集", episodeIndex.map { "序号 " + String($0 + 1) + " / " + String(line.episodes.count) } ?? "自选")
        trace.set("直播", isLive ? "是" : "否")
        trace.set("取得地址", "否")
        CatalogTimings.shared.attach(trace, site: source, videoID: video.id)
        let resolvingAt = trace.elapsed
        trace.mark(choice == nil ? "解析播放地址" : "切换备用地址")
        saveProgress()
        detachItem()
        activeEpisodeID = episode.id
        episodeName = episode.name
        elapsedSeconds = 0
        let useLANProxy = allowLANProxy
        task = Task {
            var phase = "选集解析"
            do {
                var resource: ResolvedPlayback
                var playlists: [URL: Data] = [:]
                if let choice {
                    guard !Task.isCancelled, token == expected, resources.indices.contains(choice) else { return }
                    (resource, playlists) = try await resolver.prepareChoice(resources[choice], site: source, line: line.name, trace: trace)
                } else if source.hasBiliPlayer {
                    resource = try await BiliPlayback.resolve(video: video, episode: episode, series: source.platform == .series)
                } else {
                    (resource, playlists) = try await resolver.prepare(site: source, episode: episode, line: line.name, parser: selectedParser, trace: trace, allowBackup: enabled("autoAddress"))
                }
                guard !Task.isCancelled, token == expected else { return }
                CatalogTimings.shared.attach(trace, site: source, videoID: video.id)
                if let share = CloudShare(resource.url.absoluteString) { throw DrivePlaybackRequest(share: share) }
                if choice == nil { accept(resource) }
                trace.set("网页解析", resource.requiresWebParsing ? "是" : "否")
                if resource.requiresWebParsing {
                    phase = "网页解析"
                    trace.mark("开始网页解析")
                    resource = try await resolvePage(resource, timeout: source.timeout ?? 30, expected: expected)
                }
                guard !Task.isCancelled, token == expected else { return }
                resource.start = position
                resource.line = line.name
                resource.live = isLive
                trace.set("取得地址", "是")
                trace.set("解析耗时", "\(trace.elapsed - resolvingAt) ms")
                trace.set("备用地址数", String(max(0, resources.count - 1)))
                trace.describe(headers: resource.headers)
                trace.set("媒体 Cookie", resource.cookie == nil ? "无" : "有")
                trace.mark("取得媒体地址")
                trace.set("播放地址格式", resource.diagnosticFormat)
                trace.set("起播进度", position > 0 ? "续播" : "开头")
                phase = "代理初始化"
                if choice == nil { selectDefault(for: resource.url, format: resource.format) }
                let nextProxy: MediaHTTPProxy?
                let url: URL
                let limit = UserDefaults.standard.integer(forKey: "CatTV.segmentMB")
                let cache = !isLive && [128, 256, 512, 1024].contains(limit) && resource.url.pathExtension.lowercased() == "m3u8"
                if cache { SegmentCache.store.diskCapacity = limit * 1024 * 1024 }
                if !resource.needsProxy && !cache && playlists.isEmpty { nextProxy = nil; url = resource.url }
                else {
                    let created = MediaHTTPProxy(origin: resource.url, headers: resource.headers, exposure: useLANProxy ? .localNetwork : .loopback, cacheSegments: cache, initialPlaylists: playlists, trace: trace,
                                                 cacheScope: [source.key, source.api, resource.line, resource.url.absoluteString].joined(separator: "\n"),
                                                 cookies: resource.cookies, externalOnly: source.isCatPawDirectory || source.isDirectoryFeed,
                                                 detectedMP4: resource.detectedMP4, originFormat: resource.format)
                    do { url = try await created.start() }
                    catch { await created.stop(); throw error }
                    nextProxy = created
                }
                guard !Task.isCancelled, token == expected else { await nextProxy?.stop(); return }
                if nextProxy != nil && useLANProxy && !allowLANProxy { await nextProxy?.stop(); throw CancellationError() }
                trace.set("代理", nextProxy == nil ? "否" : useLANProxy ? "局域网" : "回环")
                phase = "内核初始化"
                do { try play(url: url, episode: episode, position: resource.start) }
                catch { await nextProxy?.stop(); throw error }
                if paused { pauseMedia() }
                usingLANProxy = nextProxy != nil && useLANProxy
                player.allowsExternalPlayback = nextProxy == nil || useLANProxy
                let previous = proxy
                proxy = nextProxy
                await previous?.stop()
            } catch let request as DrivePlaybackRequest {
                guard !Task.isCancelled, token == expected else { return }
                let owner = alternatives?.owner
                trace.set("播放状态", "需要选择网盘文件")
                trace.mark("网盘分享，转到文件选择")
                stop()
                if let owner {
                    let target = PlaybackLine.isPreview(line.name) ? nil : CloudEpisodeTarget(
                        episode: episode.name, season: video.seasonNumber(of: episode, in: line))
                    let choices = source.supportsDriveEpisodes ? request.choices(in: video) : request.shares
                    let preferred = DriveAccounts.shared.preferredShare(for: request, episode: episode)
                    let play = SharePlayAttempt.permits(video: video, line: line, episode: episode, target: target)
                    pendingDrive = (owner, DrivePresentation(share: preferred, shares: choices, target: target, play: play, video: video))
                } else { failure = request.localizedDescription }
            } catch {
                if !Task.isCancelled, token == expected, !useEmbeddedPlayer(episode) {
                    CatalogTimings.shared.attach(trace, site: source, videoID: video.id)
                    trace.set("失败阶段耗时", String(trace.elapsed - resolvingAt) + " ms（自开始解析）")
                    trace.failure(phase, error: error)
                    if recoverAddress(episode, at: position) { return }
                    recoverRoute(episode, position: position, message: error.localizedDescription)
                }
            }
            if token == expected { resolving = false; updateNowPlaying() }
        }
    }
    private func useEmbeddedPlayer(_ episode: Episode) -> Bool {
        guard let source, source.hasBiliPlayer, let video,
              let url = BiliPlayback.embedded(videoID: video.id, episode: episode.address, series: source.platform == .series)
        else { return false }
        let part = line?.episodes.firstIndex { $0.address == episode.address }.map { $0 + 1 } ?? 1
        let page = BiliPlayback.watch(videoID: video.id, episode: episode.address, series: source.platform == .series, part: part)
        openPlatformPlayer(url)
        officialEpisodePage = page
        return true
    }

    func openPlatformPlayer(_ url: URL) {
        guard url.scheme == "https", url.host == "player.bilibili.com", url.user == nil, url.password == nil else { return }
        stop()
        embeddedURL = url
    }

    private func play(url: URL, episode: Episode, position: Double) throws {
        outputConfirmed = false
        trace.set("内核", kernel.rawValue)
        trace.set("内核初始化", "开始")
        trace.set("播放状态", "建立连接")
        let openAt = trace.elapsed
        for field in ["实测带宽 kbps","视频标称码率 kbps","实际硬解","视频编码","音频编码","掉帧","本次内核首帧","视频宽","视频高","帧率","已显示帧","已播放音频缓冲","系统停滞次数"] {
            trace.set(field, "未知")
        }
        trace.mark("建立连接 " + kernel.rawValue)
        try AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try AVAudioSession.sharedInstance().setActive(true)
        if let timeObserver { player.removeTimeObserver(timeObserver); self.timeObserver = nil }
        releaseEngine()
        observation = nil
        player.pause()
        player.replaceCurrentItem(with: nil)
        mediaURL = url
        requestedPosition = position.isFinite ? max(0, position) : 0
        pausedByUser = false
        isPlaying = false
        skipIntroApplied = false; skipEndApplied = false
        elapsedSeconds = 0; lastProgressSave = 0
        currentEpisode = episode
        activeEpisodeID = episode.id
        episodeName = episode.name
        resumeSeekPending = false
        if kernel != .system {
            let current = CTVEngine(name: kernel.rawValue)
            guard current.openMedia(url, prepared: nil) else {
                current.close()
                trace.set("内核初始化", "失败")
                trace.failure(kernel.rawValue + " 初始化失败")
                if switchFailedKernel() {
                    try play(url: url, episode: episode, position: position)
                    return
                }
                throw SourceError.invalidConfiguration(kernel.rawValue + " 初始化失败，请更换播放内核。")
            }
            trace.set("内核初始化", "已提交 · " + String(trace.elapsed - openAt) + " ms")
            engine = current
            watchEngine(current, episode: episode, position: position)
            monitorOpening(episode)
            updateNowPlaying()
            return
        }
        let item = takePreparedAsset(url).map { AVPlayerItem(asset: $0) } ?? AVPlayerItem(url: url)
        if !isLive { item.preferredForwardBufferDuration = UserDefaults.standard.double(forKey: "CatTV.forwardBuffer") }
        observation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            if item.status == .failed {
                let message = item.error?.localizedDescription ?? "播放失败"
                Task { @MainActor [weak self] in
                    guard let self, self.player.currentItem === item else { return }
                    self.recoverMedia(episode, message: message)
                }
            }
        }
        guard player.openMedia(url, prepared: item) else {
            trace.set("内核初始化", "失败")
            throw SourceError.invalidURL
        }
        trace.set("内核初始化", "已绑定 · " + String(trace.elapsed - openAt) + " ms")
        monitorOpening(episode)
        if position.isFinite && position > 0 && !isLive { seekSystem(item, to: position) }
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 1, preferredTimescale: 1), queue: .main) { [weak self] time in
            Task { @MainActor [weak self] in
                guard let self, self.player.currentItem === item else { return }
                self.track(seconds: time.seconds, duration: item.duration.seconds, episode: episode, running: self.player.timeControlStatus == .playing)
            }
        }
        player.play()
        updateNowPlaying()
    }
    var currentLineName: String? { line?.name }
    var playbackLines: [PlaybackLine] {
        if let selectedFiles { return [selectedFiles.line] }
        return video?.playbackLines(season: selectedSeason).compactMap(\.mediaOnly) ?? []
    }
    var durationSeconds: Double {
        guard let duration = engine?.duration ?? player.currentItem?.duration.seconds,
              duration.isFinite, duration > 0 else { return 0 }
        return duration
    }
    private func seekSystem(_ item: AVPlayerItem, to target: Double) {
        let id = UUID()
        seekID = id
        resumeSeekPending = true
        wantedPosition = target
        item.cancelPendingSeeks()
        player.seek(to: CMTime(seconds: target, preferredTimescale: 600)) { [weak self] finished in
            Task { @MainActor [weak self] in
                guard let self, self.player.currentItem === item, self.seekID == id else { return }
                self.resumeSeekPending = false
                self.wantedPosition = nil
                if finished {
                    self.requestedPosition = target
                    let actual = item.currentTime().seconds
                    self.elapsedSeconds = actual.isFinite ? max(0, actual) : target
                }
                self.trace.mark(finished ? "定位完成" : "定位中断")
            }
        }
    }

    func seek(seconds: Double) {
        guard !isLive, !resolving, seconds.isFinite, durationSeconds > 0 else { return }
        let target = min(durationSeconds, max(0, seconds))
        wantedPosition = nil
        trace.mark("拖动至 " + String(Int(min(target, 1e9))) + " 秒")
        if engine == nil, let item = player.currentItem {
            seekSystem(item, to: target)
        } else {
            seekID = UUID()
            driver.jump(to: target)
        }
    }
    func sameEpisode(on target: PlaybackLine) -> Episode? {
        guard !isLive, selectedFiles == nil, let currentEpisode, let line, let video else { return nil }
        return video.equivalentEpisode(to: currentEpisode, season: video.seasonNumber(of: currentEpisode, in: line), on: target)
    }
    func choose(line: PlaybackLine, episode: Episode) {
        if selectedFiles != nil {
            playSelectedEpisode(episode.id)
            return
        }
        guard !isLive, let source, let video, let resume, let onProgress else { return }
        let switching = activeLineID != line.id && sameEpisode(on: line)?.address == episode.address
        let position = retryMessage == nil ? currentSeconds : elapsedSeconds
        start(video: video, source: source, line: line, episode: episode, parser: selectedParser,
              alternatives: alternatives, resume: resume, progress: onProgress, inheritedPosition: switching && position.isFinite ? position : nil,
              season: selectedSeason)
    }
    func hasAdjacent(_ direction: Int) -> Bool {
        guard !isLive, !resolving, let line, let currentEpisode,
              let index = line.episodes.firstIndex(where: { $0.id == currentEpisode.id }) else { return false }
        return line.episodes.indices.contains(index + direction)
    }
    func advance(_ direction: Int) {
        guard !isLive, !resolving else { return }
        guard let line, let currentEpisode, let index = line.episodes.firstIndex(where: { $0.id == currentEpisode.id }) else { return }
        let next = index + direction
        guard line.episodes.indices.contains(next) else { pauseMedia(); saveProgress(); return }
        if selectedFiles != nil { playSelectedEpisode(line.episodes[next].id) }
        else { open(line.episodes[next]) }
    }
    func toggle() {
        guard hasItem else { return }
        if pausedByUser || (engine == nil && player.rate == 0) { resumeMedia() } else { pauseMedia(); saveProgress() }
    }
    func setStopTimer(minutes: Int?) {
        let deadline = minutes.flatMap { PlaybackDeadline(minutes: $0) }
        guard minutes == nil || deadline != nil else { return }
        timer?.cancel()
        stopDeadline = deadline
        guard let deadline else { timer = nil; return }
        timer = Task { [weak self] in
            do { try await ContinuousClock().sleep(until: deadline.end, tolerance: .zero) }
            catch { return }
            guard !Task.isCancelled, self?.stopDeadline == deadline else { return }
            self?.stop()
        }
    }
    private func saveProgress() {
        let seconds = wantedPosition ?? currentSeconds
        if let currentEpisode, hasItem, seconds.isFinite, seconds > 0, !resumeSeekPending, wantedPosition == nil { onProgress?(currentEpisode, seconds) }
    }
    func setLANProxy(_ enabled: Bool) {
        allowLANProxy = enabled
        UserDefaults.standard.set(enabled, forKey: "CatTV.allowLANProxy")
        if !enabled && usingLANProxy { stop() }
    }
    private var scopedFile: URL?
    private var selectedFiles: SelectedFiles?

    func playFiles(_ urls: [URL]) throws {
        let batch = try SelectedFiles(urls)
        stop()
        failure = nil
        selectedFiles = batch
        line = batch.line
        activeLineID = batch.line.id
        screenScale = .fit
        restoreSpeed()
        skipSettings = PlaybackSkipSettings()
        player.allowsExternalPlayback = false
        title = batch.files.count > 1 ? "已选文件" : ""
        do { try loadSelectedEpisode(0) }
        catch { stop(); throw error }
    }

    private func playSelectedEpisode(_ index: Int) {
        do { try loadSelectedEpisode(index) }
        catch { stop(); failure = error.localizedDescription }
    }

    private func loadSelectedEpisode(_ index: Int) throws {
        guard let batch = selectedFiles, batch.files.indices.contains(index) else { throw SourceError.invalidURL }
        let file = batch.files[index]
        saveProgress()
        let previous = scopedFile
        scopedFile = file.startAccessingSecurityScopedResource() ? file : nil
        defer { previous?.stopAccessingSecurityScopedResource() }
        token = UUID()
        clearSubtitles()
        resetComments()
        beginEpisode()
        newTrace("本地文件")
        trace.set("取得地址", "是")
        trace.set("代理", "否")
        selectDefault(for: file)
        let key = PrivateSettings.key(["files", file.standardizedFileURL.path])
        onProgress = { _, seconds in ProgressClock.save(seconds, for: key) }
        try play(url: file, episode: batch.line.episodes[index], position: ProgressClock.read(key))
    }
    func playLibraryMedia(_ resource: ResolvedPlayback, title: String, progressKey: String? = nil, publicLink: Bool = false) async throws {
        guard resource.needsProxy else {
            try playPersonalMedia(resource.url, title: title, progressKey: progressKey)
            return
        }
        let expected = token
        let session = PlaybackTrace()
        session.describe(headers: resource.headers)
        session.mark("启动媒体库代理")
        let local = MediaHTTPProxy(origin: resource.url, headers: resource.headers, session: publicLink ? nil : FileLibrary.mediaSession(), trace: session, cookies: resource.cookies, externalOnly: publicLink, originFormat: resource.format)
        do {
            let url = try await local.start()
            try Task.checkCancellation()
            guard expected == token else { throw CancellationError() }
            try playPersonalMedia(url, title: title, progressKey: progressKey, session: session)
            proxy = local
            player.allowsExternalPlayback = false
        } catch {
            await local.stop()
            throw error
        }
    }
    func playPersonalMedia(_ url: URL, title: String, progressKey: String? = nil, session: PlaybackTrace? = nil) throws {
        guard url.isFileURL || (["https", "http"].contains(url.scheme?.lowercased() ?? "") && url.host != nil) else {
            throw SourceError.invalidURL
        }
        guard CloudShare(url.absoluteString) == nil else {
            throw SourceError.invalidConfiguration("这是网盘分享地址，请在网盘线路中打开。")
        }
        let label = url.isFileURL ? "本地视频" : "播放直链"
        let data = try JSONSerialization.data(withJSONObject: ["vod_id": UUID().uuidString, "vod_name": title,
            "vod_play_url": label + "$personal"])
        let item = try JSONDecoder().decode(Video.self, from: data)
        guard let episode = item.lines.first?.episodes.first else { throw SourceError.invalidURL }
        stop()
        if url.isFileURL && url.startAccessingSecurityScopedResource() { scopedFile = url }
        failure = nil
        screenScale = .fit
        restoreSpeed()
        self.title = title
        activeLineID = 0
        skipSettings = PlaybackSkipSettings()
        beginEpisode()
        newTrace(label, session: session)
        trace.set("取得地址", "是")
        trace.set("代理", session == nil ? "否" : "回环")
        selectDefault(for: url)
        player.allowsExternalPlayback = !url.isFileURL
        if let key = progressKey { onProgress = { _, seconds in ProgressClock.save(seconds, for: key) } }
        do { try play(url: url, episode: episode, position: progressKey.map(ProgressClock.read) ?? 0) }
        catch { stop(); throw error }
    }

    func stop() {
        if hasItem || resolving { trace.mark("停止并释放媒体") }
        opening?.cancel()
        outputConfirmed = false
        embeddedURL = nil
        officialEpisodePage = nil
        resetComments()
        clearSubtitles()
        usingLANProxy = false
        saveProgress()
        task?.cancel(); token = UUID(); resolving = false
        cancelWebParsing()
        let previousProxy = proxy; proxy = nil
        let shouldClear = UserDefaults.standard.bool(forKey: "CatTV.clearOnStop")
        Task {
            await previousProxy?.stop()
            if shouldClear { SegmentCache.store.removeAllCachedResponses() }
        }
        sessionKernel = nil
        if let timeObserver { player.removeTimeObserver(timeObserver); self.timeObserver = nil }
        setStopTimer(minutes: nil)
        releaseEngine()
        player.disposePlayback()
        scopedFile?.stopAccessingSecurityScopedResource()
        scopedFile = nil
        selectedFiles = nil
        task = nil
        interruptedPlaying = false
        selectedParser = nil
        elapsedSeconds = 0
        isLive = false
        isPlaying = false
        resumeSeekPending = false
        lastProgressSave = 0
        observation = nil; onProgress = nil; resume = nil
        selectedSeason = nil
        video = nil; source = nil; line = nil; currentEpisode = nil
        clearPreload()
        alternatives = nil
        pendingDrive = nil
        currentFeature = nil
        releaseChoices()
        beginEpisode()
        title = ""; episodeName = ""; activeEpisodeID = nil; activeLineID = nil
        retryMessage = nil
        endAudio()
    }

    private func endAudio() {
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        for (command, _) in remoteTargets { command.isEnabled = false }
        do { try AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
        catch { failure = error.localizedDescription }
    }
    private func updateNowPlaying() {
        guard hasItem else { return }
        var info: [String: Any] = [MPMediaItemPropertyTitle: title, MPMediaItemPropertyAlbumTitle: episodeName, MPNowPlayingInfoPropertyPlaybackRate: currentRate]
        if #available(iOS 18.0, *) { info[MPNowPlayingInfoPropertyExcludeFromSuggestions] = true }
        let elapsed = currentSeconds
        let duration = durationSeconds > 0 ? durationSeconds : Double.nan
        if elapsed.isFinite { info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = elapsed }
        if duration.isFinite { info[MPMediaItemPropertyPlaybackDuration] = duration }
        info[MPNowPlayingInfoPropertyIsLiveStream] = isLive
        let commands = MPRemoteCommandCenter.shared()
        for (command, _) in remoteTargets { command.isEnabled = true }
        commands.nextTrackCommand.isEnabled = hasAdjacent(1)
        commands.previousTrackCommand.isEnabled = hasAdjacent(-1)
        commands.changePlaybackPositionCommand.isEnabled = !isLive && duration.isFinite && duration > 0
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }
    private func interruption(type: UInt?, options: UInt) {
        if type == AVAudioSession.InterruptionType.began.rawValue {
            interruptedPlaying = currentRate != 0
            pauseMedia(); saveProgress()
        } else if type == AVAudioSession.InterruptionType.ended.rawValue, interruptedPlaying, AVAudioSession.InterruptionOptions(rawValue: options).contains(.shouldResume) {
            do { try AVAudioSession.sharedInstance().setActive(true); resumeMedia() }
            catch { failure = error.localizedDescription }
            interruptedPlaying = false
        }
    }
    private func installRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        func register(_ command: MPRemoteCommand, action: @escaping @MainActor (PlaybackModel) -> Void) {
            let target = command.addTarget { [weak self] _ in
                guard let self else { return .commandFailed }
                Task { @MainActor in action(self) }
                return .success
            }
            remoteTargets.append((command, target))
        }
        register(center.playCommand) { $0.resumeMedia() }
        register(center.pauseCommand) { $0.pauseMedia(); $0.saveProgress() }
        register(center.togglePlayPauseCommand) { $0.toggle() }
        register(center.stopCommand) { $0.stop() }
        register(center.nextTrackCommand) { $0.advance(1) }
        register(center.previousTrackCommand) { $0.advance(-1) }
        let target = center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let self, let event = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            let position = event.positionTime
            Task { @MainActor in self.seek(seconds: position); self.updateNowPlaying() }
            return .success
        }
        remoteTargets.append((center.changePlaybackPositionCommand, target))
    }
    deinit {
        task?.cancel(); timer?.cancel(); polling?.cancel(); opening?.cancel(); preload?.cancel()
        for notification in notifications { NotificationCenter.default.removeObserver(notification) }
        for (command, target) in remoteTargets { command.removeTarget(target) }
    }
}
struct PlayerHost: UIViewControllerRepresentable {
    let player: AVPlayer
    var playback: PlaybackModel? = nil
    var subtitles: [SubtitleCue] = []
    var subtitleOffset = 0.0
    var videoGravity: AVLayerVideoGravity = .resizeAspect
    var systemControls = true
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let controller = AVPlayerViewController()
        controller.player = player
        playback?.inlineHost = controller
        controller.showsPlaybackControls = systemControls
        controller.allowsPictureInPicturePlayback = true
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        controller.updatesNowPlayingInfoCenter = false
        controller.loadViewIfNeeded()
        context.coordinator.attach(to: controller, player: player)
        return controller
    }
    func updateUIViewController(_ controller: AVPlayerViewController, context: Context) {
        if controller.videoGravity != videoGravity { controller.videoGravity = videoGravity }
        if controller.player !== player { controller.player = player }
        context.coordinator.attach(to: controller, player: player)
        context.coordinator.cues = subtitles
        context.coordinator.offset = subtitleOffset
        context.coordinator.refresh()
    }
    static func dismantleUIViewController(_ controller: AVPlayerViewController, coordinator: Coordinator) { coordinator.detach() }
    final class Coordinator {
        let label = UILabel()
        var cues: [SubtitleCue] = []
        var offset = 0.0
        private var player: AVPlayer?
        private var observer: Any?
        func attach(to controller: AVPlayerViewController, player: AVPlayer) {
            if label.superview == nil, let overlay = controller.contentOverlayView {
                label.translatesAutoresizingMaskIntoConstraints = false
                label.numberOfLines = 0
                label.textAlignment = .center
                label.font = .boldSystemFont(ofSize: 18)
                label.textColor = .white
                label.layer.shadowColor = UIColor.black.cgColor
                label.layer.shadowOpacity = 1
                label.layer.shadowRadius = 3
                label.layer.shadowOffset = CGSize(width: 0, height: 1)
                label.isUserInteractionEnabled = false
                label.accessibilityIdentifier = "external-subtitle"
                overlay.addSubview(label)
                NSLayoutConstraint.activate([
                    label.leadingAnchor.constraint(equalTo: overlay.safeAreaLayoutGuide.leadingAnchor, constant: 20),
                    label.trailingAnchor.constraint(equalTo: overlay.safeAreaLayoutGuide.trailingAnchor, constant: -20),
                    label.bottomAnchor.constraint(equalTo: overlay.safeAreaLayoutGuide.bottomAnchor, constant: -48)
                ])
            }
            guard self.player !== player else { return }
            detachObserver()
            self.player = player
            observer = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.2, preferredTimescale: 600), queue: .main) { [weak self] _ in self?.refresh() }
        }
        func refresh() {
            let text = SubtitleDocument.text(at: player?.currentTime().seconds ?? 0, offset: offset, cues: cues)
            if label.text != text { label.text = text }
            label.isHidden = text.isEmpty
        }
        private func detachObserver() {
            if let observer { player?.removeTimeObserver(observer) }
            observer = nil
            player = nil
        }
        func detach() { detachObserver(); label.removeFromSuperview() }
        deinit { detachObserver() }
    }
}
