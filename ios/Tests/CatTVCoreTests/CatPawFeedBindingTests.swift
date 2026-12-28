import XCTest
@testable import CatTVCore

final class CatPawFeedBindingTests: XCTestCase {
    private let address = "https://catalog.invalid/api.php/provide/vod"
    private let script = #"""
    const root="https://catalog.invalid/api.php/provide/vod",agent="Unused";
    function anime(options={}) {
        const defaults={};
        return {meta:{key:"AnimeModu",name:"测试动漫",type:3},
            async init(){ throw "must not run" },
            async category(id){return await query(`?ac=detail&t=${id}&pg=1`)},
            async search(word){return await query(`?ac=detail&pg=1&wd=${word}`)},
            async detail(id){return await query(`?ac=detail&ids=${id}`)}
        }
    }
    async function query(params){return (await client.get(`${root}${params}`,{})).data}
    """#

    func testBindsOnlyTheVerifiedEndpointWithItsOriginalSpelling() throws {
        let url = try XCTUnwrap(URL(string: address))
        let other = try XCTUnwrap(URL(string: address + "/"))
        XCTAssertEqual(CatPawFeedBinding.matches(in: script, verified: [url, other]), ["animemodu": url])
        XCTAssertTrue(CatPawFeedBinding.matches(in: script, verified: [other]).isEmpty)
        XCTAssertTrue(CatPawFeedBinding.matches(in: script, verified: []).isEmpty)
        let variant = script.replacingOccurrences(of: "AnimeModu", with: "Other_2")
            .replacingOccurrences(of: "client.get", with: "fetch")
        XCTAssertEqual(CatPawFeedBinding.matches(in: variant, verified: [url]), ["other_2": url])
    }

    func testRejectsAmbiguousOrUnrelatedDeclarations() throws {
        let url = try XCTUnwrap(URL(string: address))
        for (old, new) in [
            ("type:3", "type:4"),
            ("&wd=", "&other="),
            ("query(`?ac=detail&ids=", "alternate(`?ac=detail&ids="),
            ("${root}", "${other}"),
            ("${params}", "${replacement}"),
            ("client.get", "client.post"),
            ("async function query", "root=another; async function query"),
            ("async function query", #"const next={meta:{key:"neighbor"}}; async function query"#),
            ("const root=", "const root=untrusted + ")
        ] {
            let changed = script.replacingOccurrences(of: old, with: new)
            XCTAssertTrue(CatPawFeedBinding.matches(in: changed, verified: [url]).isEmpty, old)
        }
        let conflict = script + script.replacingOccurrences(of: "AnimeModu", with: "Other")
        XCTAssertTrue(CatPawFeedBinding.matches(in: conflict, verified: [url]).isEmpty)
        let duplicate = script + #";const next={meta:{key:"animemodu"}}"#
        XCTAssertTrue(CatPawFeedBinding.matches(in: duplicate, verified: [url]).isEmpty)
    }

    func testRejectsUnsafeEndpointEvenIfCallerPassesIt() throws {
        for bad in ["http://catalog.invalid/api.php/provide/vod",
                    "https://127.0.0.1/api.php/provide/vod", address + "?extra=1"] {
            let url = try XCTUnwrap(URL(string: bad))
            let changed = script.replacingOccurrences(of: address, with: bad)
            XCTAssertTrue(CatPawFeedBinding.matches(in: changed, verified: [url]).isEmpty)
        }
    }
}
