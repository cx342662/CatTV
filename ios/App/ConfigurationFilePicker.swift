import CatTVCore
import SwiftUI
import UniformTypeIdentifiers
import UIKit

// Providers need not tag a .py as plain text. Ask Files for an import copy
// even when the provider doesn't support opening documents in place.
struct ConfigurationFilePicker: UIViewControllerRepresentable {
    @Binding var presented: Bool
    let picked: (URL) -> Void

    static var contentTypes: [UTType] {
        var types: [UTType] = [.item, .data, .plainText, .json, .sourceCode]
        if let python = UTType(filenameExtension: "py"), !types.contains(python) {
            types.append(python)
        }
        return types
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: Self.contentTypes, asCopy: true)
        picker.allowsMultipleSelection = false
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ picker: UIDocumentPickerViewController, context: Context) {
        context.coordinator.parent = self
    }

    @MainActor
    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        var parent: ConfigurationFilePicker
        init(_ parent: ConfigurationFilePicker) { self.parent = parent }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            parent.presented = false
        }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            parent.presented = false
            if let url = urls.first { parent.picked(url) }
        }
    }
}

enum ConfigurationFileReader {
    // Scope access to the selected document, never to its containing folder.
    private static func contents(_ url: URL, python: Bool) throws -> Data {
        guard url.isFileURL else { throw SourceError.invalidURL }
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        do { return try read(url, python: python) }
        catch let error as SourceError { throw error }
        catch { throw SourceError.invalidConfiguration("无法读取所选文件。请先在「文件」中下载到本机，再重新选择。") }
    }

    private static func read(_ url: URL, python: Bool) throws -> Data {
        let values = try url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
        guard values.isRegularFile == true, values.isSymbolicLink != true else {
            throw SourceError.invalidConfiguration("请选择单个配置文件，不能导入文件夹或链接。")
        }
        let limit = python ? ConfigurationImport.pythonFileLimit : 8 * 1024 * 1024
        let tooLarge = python ? ConfigurationImport.pythonTooLarge : SourceError.invalidConfiguration("配置文件超过 8 MB。")
        guard (values.fileSize ?? 0) <= limit else { throw tooLarge }
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var bytes = Data()
        while let chunk = try handle.read(upToCount: min(65536, limit + 1 - bytes.count)), !chunk.isEmpty {
            bytes.append(chunk)
            guard bytes.count <= limit else { throw tooLarge }
        }
        return bytes
    }

    static func pythonText(at url: URL) throws -> String {
        guard url.pathExtension.lowercased() == "py" else {
            throw SourceError.invalidConfiguration("请选择扩展名为 .py 的文件。")
        }
        return try ConfigurationImport.pythonText(contents(url, python: true))
    }

    static func data(at url: URL) throws -> Data {
        if url.pathExtension.lowercased() == "py" {
            return try ConfigurationImport.localPythonConfiguration(pythonText(at: url))
        }
        return try contents(url, python: false)
    }
}
