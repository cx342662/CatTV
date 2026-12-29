import Foundation
import XCTest
@testable import CatTVCore

final class CatPawRegistryTests: XCTestCase {
    func testMixedRegistrationKeepsLiteralGroupsInOrderWithoutInvokingDynamicMembers() {
        let script = #"""
        function unrelated(){return {meta:{key:"unrelated",name:"Unused",type:3}}}
        function fast(){return {meta:{key:"fast",name:"Fast",type:3}}}
        const control = {meta:{key:"baseset",name:"Settings",type:3,searchable:0}}
        const group = [fast(), {meta:{key:"films",name:"Films",type:3}}]
        function all(user) { return [control,...group,...user.accounts(),{meta:{key:"books",name:"Books",type:3}}] }
        """#
        let items = CatPawManifest.entries(in: script)
        XCTAssertEqual(items.map(\.key), ["baseset", "fast", "films", "books"])
        XCTAssertEqual(items.first?.searchable, false)
    }

    func testControlRegexAndRecursiveSpreadDoNotPoisonOtherModules() {
        let script = #"""
        function unused(){return {meta:{key:"notListed",name:"Not listed",type:3}}}
        function one(){return {meta:{key:"first",name:"First",type:3}}}
        function two(){return {meta:{key:"second",name:"Second",type:3}}}
        function register(xs) {
            for (const x of xs) /\(/.test(x)
            const ratio=one()/2
            const cycle=[...cycle]
            return [one(),...cycle,maybe && unused(),two()]
        }
        """#
        XCTAssertEqual(CatPawManifest.entries(in: script).map(\.key), ["first", "second"])
    }

    func testOnlyRegisteredFactoriesInRegistrationOrder() throws {
        let script = #"""
        function unused() { return {meta:{key:"unused",name:"Outside",type:3}} }
        function a() { return {meta:{key:"CaseA",name:"\uD83C\uDFAC\u7535\u5F71",type:3,indexs:1}} }
        const b = () => ({meta:{key:'b',name:'Books',type:3,searchable:0,enable:false}})
        function p(){return {meta:{key:'push',name:'Push',type:4}}}
        function registry() { return [p(), b(), a()] }
        """#
        let items = CatPawManifest.entries(in: script)
        XCTAssertEqual(items, [
            .init(key: "push", name: "Push", type: 4),
            .init(key: "b", name: "Books", searchable: false, isHidden: true),
            .init(key: "CaseA", name: "🎬电影", isIndexSource: true)
        ])
        let stored = try JSONEncoder().encode(items)
        XCTAssertEqual(try JSONDecoder().decode([CatPawManifest.Entry].self, from: stored), items)
    }

    func testMappedFactoriesIncludeUnicodeKeysAndExcludeUserAccountsAndFilters() {
        let script = #"""
        const rows=[{key:"first",name:"A",filters:[{key:"year",name:"Year"}]},
                    {key:"\u5B66\u4E60",name:"B"}]
        const labels={third:{name:"C"}, fourth:{name:"D"}}
        function create(row) { return {meta:{key:row.key,name:row.name,type:3,searchable:0}} }
        function make(key, row) { return {meta:{key:key,name:row.name,type:3}} }
        function setA(){return rows.map(x=>create(x))}
        function setB(){return Object.entries(labels).map(([k, v])=>make(k,v))}
        function personal(config){return config.accounts.map(x=>create(x))}
        function registry(c){return [...setB(),...personal(c),...setA()]}
        """#
        let items = CatPawManifest.entries(in: script)
        XCTAssertEqual(items.map(\.key), ["third", "fourth", "first", "学习"])
        XCTAssertEqual(items.map(\.searchable), [true, true, false, false])
    }

    func testWrappedMetadataAndLastValueAtFirstPosition() {
        let script = #"""
        const SiteID = "same";
        function first(){return {meta:{key:SiteID,name:"Old",type:3}}}
        function alias(){let config={key:'local',name:'Local',type:3};return {meta:config}}
        function helper(o){return {meta:{key:o.key,name:o.name,type:3}}}
        function child(){return helper({key:"kid",name:"Children"})}
        function search(o){return {meta:{type:3,...o.meta}}}
        const onlySearch=search({meta:{key:"search",name:"Find"},searchImpl:fn});
        function last(){return {meta:{key:"same",name:"Updated",type:"3"}}}
        function all(){return [first(),alias(),child(),onlySearch(),last()]}
        """#
        let items = CatPawManifest.entries(in: script)
        XCTAssertEqual(items.map(\.key), ["same", "local", "kid", "search"])
        XCTAssertEqual(items.map(\.name), ["Updated", "Local", "Children", "Find"])
    }

    func testRejectsUntrustedFragmentsAndComputedExpressions() {
        let script = #"""
        /* {meta:{key:"comment",name:"Comment",type:3}} */
        // {meta:{key:"line",name:"Line",type:3}}
        const text = "{meta:{key:'quoted',name:'String',type:3}}"
        const re = /{meta:{key:"regex",name:"Not a site",type:3}}/g
        const filter = {key:"sort",name:"Order",type:3}
        const wrong = {meta:{key:"x",name:"Missing type"}}
        const dynamic = {meta:{key:"prefix"+id,name:"Dynamic",type:3}}
        const nested = {meta:{key:"y",other:{name:"Other",type:3}}}
        const unsafe = {meta:{key:"../other",name:"Bad name",type:3}}
        const real = {"meta":{"key":"actual","type":3,"name":"Valid","isHidden":true}}
        """#
        XCTAssertEqual(CatPawManifest.entries(in: script), [.init(key: "actual", name: "Valid", isHidden: true)])
        XCTAssertTrue(CatPawManifest.entries(in: "({meta:{key:'broken',name:'test',type:3").isEmpty)
    }

    func testAndroidHideAndSafeIdentifiers() {
        let script = #"""
        const ok = {meta:{key:"学习.01",name:"少儿·课堂",type:3,hide:1}}
        const bidi = {meta:{key:"test",name:"A\u202Ebyte",type:3}}
        const dot = {meta:{key:"..",name:"Parent",type:3}}
        const path = {meta:{key:"bad\\path",name:"Backslash",type:3}}
        const control = {meta:{key:"bad\u0000key",name:"Control",type:3}}
        """#
        XCTAssertEqual(CatPawManifest.entries(in: script), [.init(key: "学习.01", name: "少儿·课堂", isHidden: true)])
    }
}
