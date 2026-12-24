import SwiftUI
import CatTVCore

struct CacheSettingsView: View {
    @AppStorage("CatTV.clearOnStop") private var clearOnStop = false
    @State private var disk = 0
    @State private var memory = 0
    @State private var segments = 0
    @AppStorage("CatTV.segmentMB") private var limit = 0
    var body: some View {
        Form {
            Section("点播分片缓存") {
                Picker("磁盘上限", selection: $limit) {
                    Text("关闭").tag(0)
                    ForEach([128, 256, 512, 1024], id: \.self) { Text("\($0) MB").tag($0) }
                }.onChange(of: limit) { value in
                    SegmentCache.store.diskCapacity = value * 1024 * 1024
                    if value == 0 { SegmentCache.store.removeAllCachedResponses() }
                    refresh()
                }
                LabeledContent("已使用", value: ByteCountFormatter.string(fromByteCount: Int64(segments), countStyle: .file))
                Toggle("停止播放时清理分片", isOn: $clearOnStop)
                Button("清理分片缓存") { SegmentCache.store.removeAllCachedResponses(); refresh() }
                Text("下次播放生效。仅缓存允许缓存的公开 TS 和 M4S 分片。直连 HLS 启用缓存后通过本机代理播放，可能影响 AirPlay。").font(.caption)
            }
            LabeledContent("网络磁盘缓存", value: ByteCountFormatter.string(fromByteCount: Int64(disk), countStyle: .file))
            LabeledContent("网络内存缓存", value: ByteCountFormatter.string(fromByteCount: Int64(memory), countStyle: .memory))
            Button("清理网络缓存") {
                URLCache.shared.removeAllCachedResponses()
                refresh()
            }
        }.navigationTitle("缓存管理").onAppear { refresh() }
    }
    private func refresh() {
        segments = SegmentCache.store.currentDiskUsage
        disk = URLCache.shared.currentDiskUsage
        memory = URLCache.shared.currentMemoryUsage
    }
}
