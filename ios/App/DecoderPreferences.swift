import SwiftUI

struct DecoderPreferences: View {
    @EnvironmentObject private var playback: PlaybackModel
    @AppStorage("CatTV.softwareDecode") private var software = false
    @AppStorage("CatTV.mpvCacheMB") private var forward = 0
    @AppStorage("CatTV.mpvBackMB") private var back = 0
    @AppStorage("CatTV.mpvDrop") private var drop = true

    var body: some View {
        Form {
            Section {
                Picker("默认内核", selection: Binding(get: { playback.defaultKernel }, set: playback.selectKernel)) {
                    ForEach(PlaybackModel.Kernel.allCases, id: \.self) { item in
                        Text(item.rawValue).tag(item)
                    }
                }.disabled(playback.resolving)
                Toggle("mpv 和 IJK 使用软件解码", isOn: $software)
            } footer: {
                Text("全屏切换只影响本次播放。解码及缓存选项在下次打开视频时生效。")
            }
            Section {
                capacity("向前缓存", $forward, [32, 64, 100, 150, 256])
                capacity("回看缓存", $back, [8, 16, 32, 64, 100])
                Toggle("允许丢帧以保持音画同步", isOn: $drop)
                Button("恢复解码与缓存默认值") {
                    software = false
                    forward = 0
                    back = 0
                    drop = true
                }
            } header: { Text("mpv") } footer: {
                Text("数值为每次播放的内存缓存上限。较大的缓存会增加内存占用。")
            }
        }.navigationTitle("解码与内核").navigationBarTitleDisplayMode(.inline)
    }

    private func capacity(_ name: String, _ selection: Binding<Int>, _ sizes: [Int]) -> some View {
        Picker(name, selection: selection) {
            Text("内核默认").tag(0)
            ForEach(sizes, id: \.self) { size in Text("\(size) MiB").tag(size) }
        }
    }
}
