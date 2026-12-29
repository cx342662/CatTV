import SwiftUI
import CatTVCore

struct ConfigurationEditor: View {
    let document: ConfigurationDocument?
    @EnvironmentObject var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var origin = ""
    @State private var text = ""
    @State private var error: String?
    @State private var showError = false
    @State private var saving: Task<Void, Never>?
    @State private var choosingPython = false
    @State private var loaded = false
    @State private var review: PythonReview?
    private enum Field: Hashable { case name, origin, text }
    @FocusState private var editorFocused: Field?
    var body: some View {
        NavigationStack {
            Form {
                TextField("配置名称", text: $name).focused($editorFocused, equals: .name)
                TextField("接口地址", text: $origin).focused($editorFocused, equals: .origin)
                    .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                Text("有接口链接时，填入地址后直接保存即可。下方可留空，名称默认使用域名。").font(.footnote).foregroundStyle(.secondary)
                if saving != nil { ProgressView("正在识别配置") }
                Section("JSON 或 PY 文本（可选）") {
                    Text("可粘贴 JSON 或 PY，最大 PY 文件为 2 MB。新增本地 Spider 时，若需要执行代码，会先请你确认。远程 PY 仅支持静态规则。").font(.footnote).foregroundStyle(.secondary)
                    if document == nil && text.isEmpty && origin.isEmpty {
                        Button("从文件导入 PY") { editorFocused = nil; choosingPython = true }
                    }
                    TextEditor(text: $text).focused($editorFocused, equals: .text).font(.system(.caption, design: .monospaced)).frame(minHeight: 180)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                }
                if let error { Text(error).foregroundStyle(.red) }
            }.disabled(saving != nil).navigationTitle(document == nil ? "新增配置" : "编辑配置")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("取消") { saving?.cancel(); dismiss() } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("保存") {
                            editorFocused = nil
                            error = nil
                            saving = Task { @MainActor in
                                defer { saving = nil }
                                do {
                                    try await library.saveEditor(id: document?.id, name: name, origin: origin, text: text, reviewLocal: true)
                                    dismiss()
                                } catch let item as PythonReview {
                                    review = item
                                } catch {
                                    guard !Task.isCancelled else { return }
                                    self.error = ConfigurationImport.errorMessage(error)
                                    showError = true
                                }
                            }
                        }.disabled(saving != nil)
                    }
                }.alert("配置错误", isPresented: $showError) {
                    Button("确定", role: .cancel) {}
                } message: { Text(error ?? "配置无效") }
                .sheet(isPresented: $choosingPython) {
                    ConfigurationFilePicker(presented: $choosingPython) { url in
                        error = nil
                        saving = Task { @MainActor in
                            defer { saving = nil }
                            do {
                                let raw = try await Task.detached(priority: .userInitiated) {
                                    try ConfigurationFileReader.pythonText(at: url)
                                }.value
                                guard !Task.isCancelled else { return }
                                text = raw
                                if name.isEmpty { name = url.deletingPathExtension().lastPathComponent }
                            } catch {
                                guard !Task.isCancelled else { return }
                                self.error = ConfigurationImport.errorMessage(error)
                                showError = true
                            }
                        }
                    }
                }
                .sheet(item: $review) { item in
                    LocalPythonReviewSheet(review: item) { review = nil; dismiss() }
                }
                .onDisappear { saving?.cancel() }
                .onAppear {
                    guard !loaded else { return }
                    loaded = true
                    name = document?.name ?? ""
                    origin = document?.origin?.absoluteString ?? ""
                    text = document.map { String(decoding: $0.data, as: UTF8.self) } ?? ""
                }
        }
    }
}
