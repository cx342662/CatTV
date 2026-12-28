import CatTVCore
import SwiftUI

enum LibraryShortcut: String, Identifiable {
    case cloud, emby, scope, settings
    var id: String { rawValue }
}

struct LibraryShortcuts: View {
    @State private var selection: LibraryShortcut?

    var body: some View {
        HStack(spacing: 6) {
            shortcut(.cloud, "我的网盘", "icloud")
            shortcut(.emby, "添加 Emby", "server.rack")
            shortcut(.scope, "搜索来源", "checklist")
        }.font(.subheadline.weight(.medium))
            .sheet(item: $selection) { LibraryShortcutView(item: $0) }
    }

    private func shortcut(_ type: LibraryShortcut, _ title: String, _ image: String) -> some View {
        Button { selection = type } label: {
            VStack(spacing: 6) {
                Image(systemName: image).font(.title3).foregroundStyle(Color.accentColor)
                Text(title).lineLimit(1).minimumScaleFactor(0.72).foregroundStyle(Color(uiColor: .label))
            }.frame(maxWidth: .infinity, minHeight: 58).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityIdentifier("shortcut-" + type.rawValue)
    }
}

struct LibraryShortcutView: View {
    let item: LibraryShortcut
    @EnvironmentObject private var library: LibraryModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        switch item {
        case .settings:
            NavigationStack {
                DriveCenter(panel: .configuration).toolbar { Button("完成") { dismiss() } }
            }
        case .cloud:
            NavigationStack { DriveCenter().toolbar { Button("关闭") { dismiss() }.accessibilityIdentifier("drive-center-close") } }
        case .emby:
            LocalSourceView(site: nil, action: .emby)
        case .scope:
            SearchSources(sites: library.searchSites)
        }
    }
}
