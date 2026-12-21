import XCTest
@testable import CatTVCore
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

private final class SubscriptionProtocol: URLProtocol {
    private static let lock = NSLock()
    private static var calls: [URL: Int] = [:]

    static func attempts(_ url: URL, increment: Bool = false) -> Int {
        lock.lock()
        defer { lock.unlock() }
        if increment { calls[url, default: 0] += 1 }
        return calls[url] ?? 0
    }

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "test.invalid" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        guard let url = request.url else { return }
        let index = Self.attempts(url, increment: true)
        if url.path != "/reject" && (index == 1 || url.path == "/never") {
            client?.urlProtocol(self, didFailWithError: URLError(.timedOut))
            return
        }
        guard let reply = HTTPURLResponse(url: url, statusCode: url.path == "/reject" ? 403 : 200,
                                           httpVersion: "HTTP/1.1", headerFields: nil) else { return }
        client?.urlProtocol(self, didReceive: reply, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data("ok".utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}

final class SubscriptionRequestTests: XCTestCase {
    private func session() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [SubscriptionProtocol.self]
        return URLSession(configuration: configuration)
    }

    func testRecoverOnceAndRespectDenial() async throws {
        let session = session()
        defer { session.invalidateAndCancel() }
        let repository = ConfigurationRepository(session: session, retryTransientErrors: true)
        let slow = try XCTUnwrap(URL(string: "https://test.invalid/slow"))
        let data = try await repository.loadData(from: slow)
        XCTAssertEqual(data, Data("ok".utf8))
        XCTAssertEqual(SubscriptionProtocol.attempts(slow), 2)
        let reject = try XCTUnwrap(URL(string: "https://test.invalid/reject"))
        do {
            _ = try await repository.loadData(from: reject)
            XCTFail("HTTP 403 must not succeed")
        } catch SourceError.httpStatus(403) {}
        XCTAssertEqual(SubscriptionProtocol.attempts(reject), 1)
    }

    func testSubscriptionCannotLoopAndProbeDoesNotRetry() async throws {
        let session = session()
        defer { session.invalidateAndCancel() }
        for (path, retry) in [("never", true), ("probe", false)] {
            let url = try XCTUnwrap(URL(string: "https://test.invalid/" + path))
            let repository = ConfigurationRepository(session: session, retryTransientErrors: retry)
            do {
                _ = try await repository.loadData(from: url)
                XCTFail("Timed out request must fail")
            } catch let error as URLError { XCTAssertEqual(error.code, .timedOut) }
            XCTAssertEqual(SubscriptionProtocol.attempts(url), retry ? 2 : 1)
        }
    }
}
