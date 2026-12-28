import Foundation
import XCTest
@testable import CatTVCore

final class PythonFileSizeTests: XCTestCase {
    private let source = """
    from base.spider import Spider
    class Spider(Spider):
        host = 'https://catalog.invalid'
        def homeContent(self, filter):
            return self.fetch(self.host + '/home').json()
        def detailContent(self, ids):
            return self.fetch(self.host + '/detail', params={'ids':ids[0]}).json()
        def playerContent(self, flag, id, vipFlags):
            return self.fetch(self.host + '/play', params={'id':id}).json()
    """

    private func expectSizeError(_ action: () throws -> Void, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertThrowsError(try action(), file: file, line: line) { error in
            XCTAssertEqual(error.localizedDescription, ConfigurationImport.pythonTooLarge.localizedDescription,
                           file: file, line: line)
        }
    }

    func testSourceBytesAndNormalizedUTF8UseTheSameBoundary() throws {
        let boundary = ConfigurationImport.pythonFileLimit
        XCTAssertEqual(boundary, 2 * 1024 * 1024)
        let exact = source + "\n#" + String(repeating: "x", count: boundary - source.utf8.count - 2)
        XCTAssertEqual(try ConfigurationImport.pythonText(Data(exact.utf8)).utf8.count, boundary)
        let oversized = exact + "x"
        let bytes = Data(oversized.utf8)
        let url = try XCTUnwrap(URL(string: "https://catalog.invalid/library.py"))
        expectSizeError { _ = try ConfigurationImport.pythonText(bytes) }
        expectSizeError { _ = try ConfigurationImport.localPythonConfiguration(oversized) }
        expectSizeError { _ = try ConfigurationImport.prepare(bytes, origin: url) }
        expectSizeError { _ = try ConfigurationImport.prepare(bytes, origin: nil) }
        expectSizeError { _ = try ConfigurationImport.editorInput(name: "", origin: "", text: oversized) }
        var wide = Data([0xff, 0xfe])
        let script = source + "\n#" + String(repeating: "文", count: 710_000)
        wide.append(try XCTUnwrap(script.data(using: .utf16LittleEndian)))
        XCTAssertLessThan(wide.count, boundary)
        XCTAssertGreaterThan(script.utf8.count, boundary)
        expectSizeError { _ = try ConfigurationImport.pythonText(wide) }
        expectSizeError { _ = try ConfigurationImport.prepare(wide, origin: url) }
    }

    func testSavedRulesKeepTheirOriginalSizeBudget() throws {
        func configuration(width: Int) throws -> Data {
            var routes = [String: Any]()
            let required = ["homeContent": "", "categoryContent": "$t", "detailContent": "$ids",
                            "searchContent": "$wd", "playerContent": "$play"]
            for (method, token) in required {
                var params = [String: String]()
                for i in 0..<21 { params["arg\(i)"] = "=" + String(repeating: "a", count: width) }
                if !token.isEmpty { params["identifier"] = token }
                routes[method] = ["url":"https://catalog.invalid/api", "method":"GET", "params":params] as [String: Any]
            }
            let ext: [String: Any] = ["format": PythonSpiderPlan.format, "routes": routes]
            let row: [String: Any] = ["type": 4, "key": "local", "api": "https://catalog.invalid/api", "ext": ext]
            return try JSONSerialization.data(withJSONObject: ["sites": [row]])
        }
        XCTAssertNoThrow(try SourceConfiguration.decode(configuration(width: 32)))
        let oversized = try configuration(width: 1000)
        XCTAssertGreaterThan(oversized.count, 96 * 1024)
        XCTAssertLessThan(oversized.count, ConfigurationImport.pythonFileLimit)
        XCTAssertThrowsError(try SourceConfiguration.decode(oversized))
    }

    func testClientHintCannotAuthorizeOrCreateAnAlternative() throws {
        let failure = PythonClientRequired(hint: "guazi")
        let url = try XCTUnwrap(URL(string: "https://catalog.invalid/config"))
        func alternatives(_ rows: String) throws -> [SourceSite] {
            let source = Data((#"{"sites":["# + rows + "]}").utf8)
            let data = try ConfigurationImport.prepare(source, origin: url).data
            return try SourceConfiguration.decode(data, baseURL: url).sites
        }
        let one = #"{"key":"a","api":"/spider/guazi/3"}"#
        let other = #"{"key":"b","api":"/spider/other/3","name":"guazi"}"#
        let external = #"{"key":"c","api":"https://outside.invalid/spider/guazi/3","type":1}"#
        let disabled = #"{"key":"d","api":"/spider/guazi/3","hide":1}"#
        let another = #"{"key":"e","api":"/spider/guazi/3"}"#
        let index = #"{"key":"f","api":"/spider/guazi/3","indexs":1}"#
        let inactive = try alternatives([other,external,disabled,index].joined(separator: ","))
        XCTAssertNil(failure.alternative(in: inactive))
        let possible = try alternatives(one + "," + other)
        XCTAssertEqual(failure.alternative(in: possible)?.key, "a")
        XCTAssertNil(PythonClientRequired(hint: "unknown").alternative(in: possible))
        XCTAssertNil(failure.alternative(in: try alternatives(one + "," + another)))
    }

    #if canImport(JavaScriptCore)
    func testFormattedURLKeepsTheOpaqueEpisodeAndFlagInsideSeparateParameters() throws {
        let script = source.replacingOccurrences(
            of: "return self.fetch(self.host + '/play', params={'id':id}).json()",
            with: "episode = id\n        return self.fetch(f'{self.host}/play?id={episode}&line={flag}').json()"
        )
        let data = try ConfigurationImport.localPythonConfiguration(script)
        let site = try XCTUnwrap(SourceConfiguration.decode(data).sites.first)
        let plan = try PythonSpiderPlan(site: site)
        let token = "s 01+2&x=3%2F#四"
        let line = "线路 1+原画"
        let action = try plan.action(.playerContent, parameters: ["play": token, "flag": line])
        guard case .fetch(let request) = action else { return XCTFail("Expected playerContent request") }
        let url = try XCTUnwrap(request.url)
        XCTAssertEqual(url.host, "catalog.invalid")
        XCTAssertEqual(url.path, "/play")
        XCTAssertNil(url.fragment)
        let args = try XCTUnwrap(URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems)
        XCTAssertEqual(args.count, 2)
        XCTAssertEqual(args.first { $0.name == "id" }?.value, token)
        XCTAssertEqual(args.first { $0.name == "line" }?.value, line)
        XCTAssertFalse(url.absoluteString.contains("+"))
    }

    func testLargeFileAndPastedAndRemoteContentProduceTheSameSmallPlan() throws {
        let script = String(repeating: "# metadata\n", count: 12_000) + source
        let bytes = Data(script.utf8)
        XCTAssertGreaterThan(bytes.count, 96 * 1024)
        let local = try ConfigurationImport.localPythonConfiguration(ConfigurationImport.pythonText(bytes))
        let editor = try ConfigurationImport.editorInput(name: "Library", origin: "", text: script)
        let pasted = try ConfigurationImport.prepare(XCTUnwrap(editor.inline), origin: nil).data
        let url = try XCTUnwrap(URL(string: "https://catalog.invalid/library.py"))
        let downloaded = try ConfigurationImport.prepare(bytes, origin: url).data
        XCTAssertEqual(local, pasted)
        XCTAssertLessThan(local.count, 96 * 1024)
        let localSite = try XCTUnwrap(SourceConfiguration.decode(local).sites.first)
        let remoteSite = try XCTUnwrap(SourceConfiguration.decode(downloaded, baseURL: url).sites.first)
        XCTAssertTrue(localSite.isPythonCatalog)
        XCTAssertEqual(localSite.ext, remoteSite.ext)
        XCTAssertFalse(String(decoding: local, as: UTF8.self).contains("# metadata"))
        let other = try XCTUnwrap(URL(string: "https://foreign.invalid/library.py"))
        XCTAssertThrowsError(try ConfigurationImport.prepare(bytes, origin: other))
    }
    #endif
}
