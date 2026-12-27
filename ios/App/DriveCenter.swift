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
    @State private var visit: DriveVisit?
    @State private var logout: CloudShare.Provider?
    @State private var login: CloudShare.Provider?

    var body: some View {
        let links = CloudShare.extract(text)
        ScrollView {
            VStack(alignment: .leading, spacing: 13) {
                ForEach([CloudShare.Provider.quark, .uc, .baidu, .ali], id: \.self) { card($0) }
                Text("扩展网盘").font(.headline).padding(.top, 5)
                card(.drive115)
                card(.pan123)
                card(.tianyi)
                card(.xunlei)
                Text("「登录」打开网盘官网，扫码方式以官网提供为准。「我的文件」使用同一网盘的网页会话。状态仅表示本机是否保留会话，访问权限由网盘确认。")
                    .font(.footnote).foregroundStyle(.secondary)
                if #unavailable(iOS 17.0) {
                    Text("在当前系统上仅在应用运行期间保留登录。").font(.footnote).foregroundStyle(.secondary)
                }
                Text("分享与本地文件").font(.headline).padding(.top, 6)
                TextField("粘贴一个或多个分享链接", text: $text, axis: .vertical)
                    .textInputAutocapitalization(.never).autocorrectionDisabled().lineLimit(2...5).privacySensitive()
                    .padding(14).background { CatGlassSurface(shape: RoundedRectangle(cornerRadius: 15)) }
                if !text.isEmpty && links.isEmpty { Text("未识别到支持的网盘分享链接").foregroundStyle(.secondary) }
                DriveOptions(links: links, playing: $playing)
            }.padding(16).frame(maxWidth: 680).frame(maxWidth: .infinity)
        }
        .background(Color(uiColor: .systemGroupedBackground).ignoresSafeArea())
        .navigationTitle("我的网盘").navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(item: $visit) { DrivePortal(visit: $0) }
        .fullScreenCover(isPresented: $playing, onDismiss: { playback.stop() }) { ExpandedPlayer() }
        .confirmationDialog("在 CatTV 内保留该网盘的网页登录状态？", isPresented: Binding(
            get: { login != nil }, set: { if !$0 { login = nil } }
        ), titleVisibility: .visible, presenting: login) { provider in
            Button("保留并打开登录页") {
                accounts.set(true, for: provider)
                visit = DriveVisit(provider: provider, desktop: true)
            }
            Button("只打开临时会话") { visit = DriveVisit(provider: provider, desktop: true) }
        }
        .confirmationDialog("清除此网盘在 CatTV 中的网页数据？", isPresented: Binding(
            get: { logout != nil }, set: { if !$0 { logout = nil } }
        ), titleVisibility: .visible, presenting: logout) { provider in
            Button("退出本机会话", role: .destructive) { accounts.set(false, for: provider) }
        }
    }

    private func card(_ provider: CloudShare.Provider) -> some View {
        let active = accounts.enabled(provider)
        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 11) {
                Image(systemName: active ? "icloud" : "qrcode")
                    .font(.title3).foregroundStyle(active ? Color.teal : Color.blue)
                    .frame(width: 44, height: 44)
                    .background((active ? Color.teal : Color.blue).opacity(0.12), in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 3) {
                    Text(provider.rawValue).font(.headline)
                    Text(active ? "已启用会话保留" : "使用临时会话").font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if active {
                    Button("退出", role: .destructive) { logout = provider }.buttonStyle(.bordered).buttonBorderShape(.capsule)
                }
            }
            Divider()
            HStack(spacing: 10) {
                Button {
                    if active { visit = DriveVisit(provider: provider, desktop: true) } else { login = provider }
                } label: {
                    Label(active ? "重新登录" : "登录 / 扫码", systemImage: "qrcode").frame(maxWidth: .infinity, minHeight: 32)
                }.buttonStyle(.bordered).buttonBorderShape(.capsule)
                Button { visit = DriveVisit(provider: provider, desktop: false) } label: {
                    Label("我的文件", systemImage: "folder").frame(maxWidth: .infinity, minHeight: 32)
                }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
            }.font(.subheadline.weight(.medium)).lineLimit(1).minimumScaleFactor(0.75)
        }.padding(16)
            .background { CatGlassSurface(shape: RoundedRectangle(cornerRadius: 22)) }
    }
}
