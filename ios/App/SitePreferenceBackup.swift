import CatTVCore
import SwiftUI

@MainActor
struct SitePreferenceArchive {
    // Only these fields may leave their respective preference stores. In
    // particular, automatic provider order must not encode login state.
    private struct Record: Codable {
        let version: Int
        let savedAt: Date
        let manualOrder: [String]
        let immersivePosters: Bool
        let heroRotate: Bool
        let heroCount: Int
        let homeColumns: Int

        func validatedOrder() throws -> [CloudShare.Provider] {
            let providers = manualOrder.compactMap { CloudShare.Provider(rawValue: $0) }
            guard version == 1, [5, 7, 10].contains(heroCount), [0, 2, 3, 4, 5, 6].contains(homeColumns),
                  providers.count == manualOrder.count, Set(providers).count == providers.count else {
                throw CocoaError(.fileReadCorruptFile)
            }
            return providers
        }
    }

    let directory: URL
    let preferences: UserDefaults
    let accounts: DriveAccounts
    var file: URL { directory.appendingPathComponent("preferences.json") }

    private func read() throws -> Record {
        let info = try file.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
        guard info.isRegularFile == true, info.isSymbolicLink != true,
              let size = info.fileSize, (1...4096).contains(size) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        return try JSONDecoder().decode(Record.self, from: Data(contentsOf: file))
    }

    func savedAt() throws -> Date? {
        guard FileManager.default.fileExists(atPath: file.path) else { return nil }
        let record = try read()
        _ = try record.validatedOrder()
        return record.savedAt
    }

    func save() throws -> Date {
        let record = Record(
            version: 1, savedAt: Date(), manualOrder: accounts.manualOrder.map(\.rawValue),
            immersivePosters: preferences.object(forKey: "CatTV.immersivePosters") as? Bool ?? true,
            heroRotate: preferences.object(forKey: "CatTV.heroRotate") as? Bool ?? true,
            heroCount: preferences.object(forKey: "CatTV.heroCount") as? Int ?? 7,
            homeColumns: preferences.object(forKey: "CatTV.homeColumns") as? Int ?? 0
        )
        _ = try record.validatedOrder()
        var folder = directory
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try folder.setResourceValues(values)
        try JSONEncoder().encode(record).write(to: file, options: [.atomic, .completeFileProtection])
        return record.savedAt
    }

    func restore() throws {
        let record = try read()
        let providers = try record.validatedOrder()
        preferences.set(record.immersivePosters, forKey: "CatTV.immersivePosters")
        preferences.set(record.heroRotate, forKey: "CatTV.heroRotate")
        preferences.set(record.heroCount, forKey: "CatTV.heroCount")
        preferences.set(record.homeColumns, forKey: "CatTV.homeColumns")
        accounts.setOrder(providers)
    }
}

@MainActor
struct SitePreferenceBackup: View {
    private let archive = SitePreferenceArchive(
        directory: URL.applicationSupportDirectory.appendingPathComponent("CatTV/PreferenceBackup", isDirectory: true),
        preferences: .standard, accounts: .shared
    )
    private enum Confirmation: String, Identifiable {
        case overwrite, restore
        var id: String { rawValue }
    }
    @State private var confirmation: Confirmation?
    @State private var savedAt: Date?
    @State private var status: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Label("备份数据", systemImage: "externaldrive").font(.headline)
            Text("仅在本机保存网盘线路排序、首页海报与轮播偏好。不包含站点、账号或观看记录。")
                .font(.subheadline).foregroundStyle(.secondary)
            if let savedAt {
                Text("上次备份 \(savedAt.formatted(date: .abbreviated, time: .shortened))")
                    .font(.caption).foregroundStyle(.secondary)
            }
            HStack {
                Button("备份到本机") {
                    if FileManager.default.fileExists(atPath: archive.file.path) { confirmation = .overwrite }
                    else { save() }
                }.buttonStyle(.borderedProminent).accessibilityIdentifier("pan-backup-save")
                Button("恢复备份") { confirmation = .restore }
                    .buttonStyle(.bordered).disabled(savedAt == nil).accessibilityIdentifier("pan-backup-restore")
            }.buttonBorderShape(.capsule)
            if let status { Text(status).font(.footnote).accessibilityLabel(status) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background { CatGlassSurface(shape: RoundedRectangle(cornerRadius: 18)) }
        .onAppear {
            do { savedAt = try archive.savedAt() }
            catch { savedAt = nil; status = "无法读取本机备份，可重新备份。" }
        }
        .alert(item: $confirmation) { action in
            switch action {
            case .overwrite:
                return Alert(title: Text("覆盖上次本机备份？"),
                             primaryButton: .destructive(Text("覆盖")) { save() },
                             secondaryButton: .cancel(Text("取消")))
            case .restore:
                return Alert(title: Text("恢复网盘排序和首页偏好？"),
                             message: Text("当前设置会被上次备份覆盖，网盘登录和站点配置保持不变。"),
                             primaryButton: .default(Text("恢复")) {
                                 do { try archive.restore(); status = "已恢复本机偏好。" }
                                 catch { status = "恢复失败，当前设置未更改。" }
                             }, secondaryButton: .cancel(Text("取消")))
            }
        }
    }

    private func save() {
        do { savedAt = try archive.save(); status = "已备份到本机。" }
        catch { status = "备份失败，请检查本机可用空间和设置。" }
    }
}
