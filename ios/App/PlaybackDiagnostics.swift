import SwiftUI
import UniformTypeIdentifiers
import CatTVCore

private struct TraceDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.plainText] }
    var text: String
    init(_ text: String) { self.text = text }
    init(configuration: ReadConfiguration) throws {
        text = String(decoding: configuration.file.regularFileContents ?? Data(), as: UTF8.self)
    }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: Data(text.utf8))
    }
}

struct PlaybackDiagnostics: View {
    @EnvironmentObject private var playback: PlaybackModel
    @State private var exporting = false
    @State private var document = TraceDocument("")
    @State private var status = ""
    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { _ in
            let report = playback.trace.report
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 18) {
                    Button("复制") {
                        UIPasteboard.general.setItems([[UTType.utf8PlainText.identifier: report]],
                                                       options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(600)])
                        status = "已复制脱敏日志"
                    }
                    Button("导出 TXT") { document = TraceDocument(report); exporting = true }
                    Spacer()
                    Button("清除", role: .destructive) { playback.trace.clear(); status = "已清除本次日志" }
                }.disabled(report.isEmpty)
                Text(status.isEmpty ? "仅保留最近一次播放，不含媒体地址和凭据。未知表示内核未报告。" : status)
                    .font(.footnote).foregroundStyle(.secondary)
                Divider()
                ScrollView {
                    Text(report.isEmpty ? "暂无播放记录" : report)
                        .font(.system(.footnote, design: .monospaced))
                        .textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
                }
            }.padding()
        }
        .navigationTitle("播放诊断").navigationBarTitleDisplayMode(.inline)
        .fileExporter(isPresented: $exporting, document: document, contentType: .plainText,
                      defaultFilename: "CatTV-" + playback.trace.id.uuidString) { result in
            switch result {
            case .success: status = "已导出脱敏日志"
            case .failure: status = "导出失败，请重试"
            }
        }
    }
}
