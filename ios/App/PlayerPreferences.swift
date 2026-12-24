import SwiftUI

struct PlayerPreferences: View {
    @EnvironmentObject private var playback: PlaybackModel
    @AppStorage("CatTV.prepareNext") private var prepareNext = 0
    @AppStorage("CatTV.playNext") private var playNext = true
    @AppStorage("CatTV.autoAddress") private var autoAddress = true
    @AppStorage("CatTV.autoKernel") private var autoKernel = true
    @AppStorage("CatTV.autoLine") private var autoLine = true
    @AppStorage("CatTV.autoSource") private var autoSource = true
    @AppStorage("CatTV.defaultSpeed") private var normal = 1.0
    @AppStorage("CatTV.holdSpeed") private var accelerated = 2.0
    @AppStorage("CatTV.swipeEpisodes") private var swipe = true
    @AppStorage("CatTV.mirrorControls") private var mirror = false
    @AppStorage("CatTV.rememberBrightness") private var brightness = true
    @AppStorage("CatTV.miniProgress") private var mini = true
    @AppStorage("CatTV.doubleTapSeek") private var quickSeek = false
    @AppStorage("CatTV.episodeDescending") private var descending = false

    @AppStorage("CatTV.featureLandscape") private var landscape = true
    @AppStorage("CatTV.rememberProgress") private var remember = true
    @AppStorage("CatTV.cornerTitle") private var cornerTitle = false
    @AppStorage("CatTV.showStreamInfo") private var showStreamInfo = true

    var body: some View {
        Form {
            Section {
                Toggle("正片默认横屏播放", isOn: $landscape)
                Toggle("记忆播放进度", isOn: $remember)
                Toggle("隐藏控制栏后保留片名", isOn: $cornerTitle)
                Toggle("控制栏显示媒体信息", isOn: $showStreamInfo)
                NavigationLink("解码与内核") { DecoderPreferences() }
                NavigationLink("缓存管理") { CacheSettingsView() }
            } header: { Text("播放体验") } footer: {
                Text("关闭记忆后不再记录或恢复点播进度。已保存的记录会保留。")
            }
            Section {
                Toggle("先尝试同集备用地址", isOn: $autoAddress)
                Toggle("打开失败时切换内核", isOn: $autoKernel)
                Toggle("自动切换同集线路", isOn: $autoLine)
                Toggle("自动在其他站点查找同一集", isOn: $autoSource)
            } header: { Text("播放失败时") } footer: {
                Text("全屏临时切换的内核会保持到本次播放结束。换站只在当前配置的可搜索站点中按片名查找，找不到同集就停止。")
            }
            Section {
                Toggle("连续播放下一集", isOn: $playNext)
                    .onChange(of: playNext) { _ in playback.clearPreload() }
                Picker("提前准备下一集", selection: $prepareNext) {
                    Text("关闭").tag(0)
                    ForEach([30, 60, 120], id: \.self) { Text("提前 \($0) 秒").tag($0) }
                }.disabled(!playNext).onChange(of: prepareNext) { _ in playback.clearPreload() }
                if let name = playback.preparedEpisode { Text("已准备好 " + name).font(.footnote) }
            } header: { Text("连播") } footer: {
                Text("AVPlayer 可为直连视频提前读取下一集的媒体信息，会使用网络流量。")
            }
            Section("倍速与选集") {
                Picker("默认倍速", selection: $normal) {
                    ForEach(PlaybackModel.speeds, id: \.self) { rate in
                        Text(String(format: "%g×", Double(rate))).tag(Double(rate))
                    }
                }
                Picker("长按临时倍速", selection: $accelerated) {
                    ForEach([1.5, 2.0, 2.5, 3.0], id: \.self) { rate in
                        Text(String(format: "%g×", rate)).tag(rate)
                    }
                }
                Toggle("选集倒序显示", isOn: $descending)
                Text("单片记忆的倍速优先。倒序只改变列表显示，连续播放顺序不变。")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Section {
                Toggle("中央上下滑动换集", isOn: $swipe)
                Toggle("双击两侧快退或快进 10 秒", isOn: $quickSeek)
                Toggle("交换亮度与音量手势", isOn: $mirror)
                Toggle("记住每部影片的亮度", isOn: $brightness)
                Toggle("隐藏控件时显示细进度条", isOn: $mini)
            } header: { Text("全屏手势") } footer: {
                Text("长按加速，松手恢复。左右滑动调整进度。中间上滑下一集，下滑上一集。AVPlayer 可从画面上方中央下拉进入画中画。" +
                     (mirror ? "左侧调音量，右侧调亮度。" : "左侧调亮度，右侧调音量。") + "退出全屏后恢复原亮度。")
            }
        }.navigationTitle("播放与手势").navigationBarTitleDisplayMode(.inline)
    }
}

struct EpisodeOrderButton: View {
    @Binding var descending: Bool
    var body: some View {
        Button { descending.toggle() } label: {
            Label(descending ? "倒序" : "正序", systemImage: descending ? "arrow.down" : "arrow.up")
                .font(.subheadline.weight(.medium))
        }
    }
}
