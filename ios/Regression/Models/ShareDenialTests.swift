import XCTest
import WebKit
import CatTVCore
@testable import CatTV

final class ShareDenialTests: XCTestCase {
    private let denial = "链接中有违规或违法内容无法查看"
    private let baidu = "https://pan.baidu.com/s/sample01"

    // Supply HTML locally. No navigation to a provider or use of a saved login.
    @MainActor
    private func page(_ body: String, at url: URL) async throws -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 800), configuration: configuration)
        web.loadHTMLString("""
            <!doctype html><meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
            <title>Fixture</title><body>\(body)</body>
            """, baseURL: url)
        let deadline = ContinuousClock.now.advanced(by: .seconds(10))
        while web.isLoading || web.title != "Fixture" {
            guard ContinuousClock.now < deadline else { throw URLError(.timedOut) }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        return web
    }

    @MainActor
    func testBaiduStatusAndHiddenSignInTemplates() async throws {
        let share = try XCTUnwrap(CloudShare(baidu))
        let web = try await page("<p>\(denial)</p>", at: share.url)
        let recognized = await ShareDirectory.isUnavailable(web, at: share.url, share: share)
        XCTAssertTrue(recognized)

        let html = """
            <h1>百度网盘</h1><form hidden><input type="password"></form>
            <div style="opacity:0"><input type="password"></div>
            <div><span>链接中 有违规</span><br>或违法 内容，</div><p>无法查看！</p>
            <footer>帮助</footer>
            """
        let fragmented = try await page(html, at: share.url)
        let detected = await ShareDirectory.isUnavailable(fragmented, at: share.url, share: share)
        XCTAssertTrue(detected)
    }

    @MainActor
    func testVisiblePasswordOrUnrelatedContentDoesNotDenyAccess() async throws {
        let share = try XCTUnwrap(CloudShare(baidu))
        let web = try await page("<div>\(denial)</div><form><input type='password'></form>", at: share.url)
        let signIn = await ShareDirectory.isUnavailable(web, at: share.url, share: share)
        XCTAssertFalse(signIn)
        let html = """
            <div hidden>\(denial)</div><div style="display:none">分享已失效</div>
            <div style="opacity:0">分享已取消</div>
            <textarea>\(denial)</textarea><div contenteditable>该分享已失效</div>
            <p>若显示“\(denial)”请联系分享者</p><p>分享已取消.mp4</p><p>无法查看</p>
            """
        let files = try await page(html, at: share.url)
        let blocked = await ShareDirectory.isUnavailable(files, at: share.url, share: share)
        XCTAssertFalse(blocked)
    }

    @MainActor
    func testOnlyCurrentOfficialShareHostCanReportDenial() async throws {
        let share = try XCTUnwrap(CloudShare(baidu))
        let web = try await page("<p>该分享已失效。</p>", at: share.url)
        let current = await ShareDirectory.isUnavailable(web, at: share.url, share: share)
        XCTAssertTrue(current)
        let staleURL = share.url.appendingPathComponent("other")
        let stale = await ShareDirectory.isUnavailable(web, at: staleURL, share: share)
        XCTAssertFalse(stale)
        for host in ["passport.baidu.com", "pan.baidu.com.invalid", "pan.quark.cn"] {
            let url = try XCTUnwrap(URL(string: "https://\(host)/s/sample01"))
            let other = try await page("<div>\(denial)</div>", at: url)
            let blocked = await ShareDirectory.isUnavailable(other, at: url, share: share)
            XCTAssertFalse(blocked, host)
        }
    }
}
