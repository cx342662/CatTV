import CatTVCore
import SwiftUI
import WebKit

@MainActor
final class DriveAccounts: ObservableObject {
    typealias Provider = CloudShare.Provider
    static let shared = DriveAccounts()
    @Published private var identifiers: [Provider: UUID] = [:]
    private var stores: [Provider: WKWebsiteDataStore] = [:]
    private let preferences: UserDefaults

    private func key(_ provider: Provider) -> String {
        "CatTV.webProfile." + provider.rawValue
    }

    init(preferences: UserDefaults = .standard) {
        self.preferences = preferences
        for provider in Provider.allCases {
            if let saved = preferences.string(forKey: key(provider)), let uuid = UUID(uuidString: saved) {
                identifiers[provider] = uuid
            }
        }
    }

    func enabled(_ provider: Provider) -> Bool { identifiers[provider] != nil }

    func store(for provider: Provider) -> WKWebsiteDataStore {
        guard let uuid = identifiers[provider] else { return .nonPersistent() }
        if let data = stores[provider] { return data }
        let data: WKWebsiteDataStore
        if #available(iOS 17.0, *) { data = WKWebsiteDataStore(forIdentifier: uuid) }
        else { data = .nonPersistent() }
        stores[provider] = data
        return data
    }

    func set(_ enabled: Bool, for provider: Provider) {
        guard self.enabled(provider) != enabled else { return }
        if enabled {
            let uuid = UUID()
            preferences.set(uuid.uuidString, forKey: key(provider))
            identifiers[provider] = uuid
        } else {
            let data = store(for: provider)
            preferences.removeObject(forKey: key(provider))
            identifiers.removeValue(forKey: provider)
            stores.removeValue(forKey: provider)
            data.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast, completionHandler: {})
        }
    }
}

struct DriveCenter: View {
    @ObservedObject private var accounts = DriveAccounts.shared
    @EnvironmentObject private var playback: PlaybackModel
    @State private var text = ""
    @State private var playing = false

    var body: some View {
        let links = CloudShare.extract(text)
        Form {
            Section("打开分享") {
                TextField("粘贴一个或多个分享链接", text: $text, axis: .vertical)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .lineLimit(2...5).privacySensitive()
                if !text.isEmpty && links.isEmpty { Text("未识别到支持的网盘分享链接").foregroundStyle(.secondary) }
                DriveOptions(links: links, playing: $playing).buttonStyle(.borderless)
            }
            Section {
                ForEach(CloudShare.Provider.allCases, id: \.self) { provider in
                    Toggle(provider.rawValue, isOn: Binding(
                        get: { accounts.enabled(provider) },
                        set: { accounts.set($0, for: provider) }
                    ))
                }
            } header: {
                Text("保留网页登录状态")
            } footer: {
                VStack(alignment: .leading, spacing: 6) {
                    Text("默认每次打开分享页都使用临时会话。开启后，请在对应网盘的官方分享页登录。各网盘分别保存网页数据，关闭开关会清除此网盘在 CatTV 内的网页数据。")
                    if #available(iOS 17.0, *) {
                        Text("登录是否有效由网盘决定。")
                    } else { Text("此系统仅在本次应用运行期间保留登录状态。") }
                }
            }
        }
        .navigationTitle("网盘分享与登录").navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(isPresented: $playing, onDismiss: { playback.stop() }) { ExpandedPlayer() }
    }
}
