'use strict';
// Exercise only the parser bundled in CatTVCore. Fixtures are parser inputs;
// they are never interpreted, imported, or sent to a network endpoint.
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const swift = fs.readFileSync(path.join(__dirname, '../Sources/CatTVCore/PythonSpiderParser.swift'), 'utf8');
const program = /static let program = #"""\r?\n([\s\S]*?)\r?\n    """#/.exec(swift)[1];
const context = vm.createContext(Object.create(null), {codeGeneration:{strings:false, wasm:false}});
vm.runInContext(program, context, {timeout:500});
const parse = source => JSON.parse(context.parsePythonSpider(source));

const source = String.raw`from base.spider import Spider as BaseSpider
import requests
import json
class Spider(BaseSpider):
    host = "https://catalog.invalid"
    def getName(self): return '测试#1'  # ignored
    def init(self, extend=''):
        pass
    def homeContent(self, filter):
        return self.fetch(self.host + '/home', params={'filter':filter}).json()
    def homeVideoContent(self):
        return requests.get(self.host+'/latest').text
    def categoryContent(self, tid, pg, filter, extend):
        page = self.host + '/category'
        params = {
            "type": tid, 'page': pg, # regular comments
            "ac": "detail",
        }
        result = self.fetch(page, params=params)
        return result.json()
    def searchContent(self, key, quick, pg=1):
        return requests.get(self.host + "/search", params={'wd':key,'pg':pg,'quick':quick}).json()
    def detailContent(self, ids):
        return requests.post(
            self.host + "/detail",
            json={"ids":ids[0]},
        ).json()
    def playerContent(self, flag, id, vipFlags):
        return self.fetch(self.host + '/play',params={'id':id, 'flag':flag}).json()
    def destroy(self): pass`;
const parsed = parse(source);
const base = 'https://catalog.invalid';
assert.deepEqual(parsed, {name:'测试#1',routes:{
    homeContent:{url:base+'/home',method:'GET',params:{filter:'$filter'}},
    homeVideoContent:{url:base+'/latest',method:'GET',params:{}},
    categoryContent:{url:base+'/category',method:'GET',params:{type:'$t',page:'$pg',ac:'=detail'}},
    searchContent:{url:base+'/search',method:'GET',params:{wd:'$wd',pg:'$pg',quick:'$quick'}},
    detailContent:{url:base+'/detail',method:'POST',params:{ids:'$ids'}},
    playerContent:{url:base+'/play',method:'GET',params:{id:'$play',flag:'$flag'}}
}});
assert.deepEqual(parse(source.replace(/\n/g, '\r\n')),parsed);
const tabbed = source.replace(/^(?:    )+/gm, spaces => '\t'.repeat(spaces.length / 4));
assert.deepEqual(parse(tabbed),parsed);
assert.deepEqual(parse(tabbed.replace(/\n/g, '\r\n')),parsed);
assert.equal(parse(tabbed.replace('测试#1','测试    #1')).name,'测试    #1');
const player = "return self.fetch(self.host + '/play',params={'id':id, 'flag':flag}).json()";
const direct = source.replace(player,"return {'parse':0, 'url':id, 'jx':0}");
assert.deepEqual(parse(direct).routes.playerContent,{method:'DIRECT',url:'',params:{}});
const simple = source.replace(' as BaseSpider','').replace('Spider(BaseSpider)','Spider(Spider)')
    .replace('quick, pg=1', 'quick').replace("'pg':pg,",'');
assert.deepEqual(parse(simple).routes.searchContent.params, {wd:'$wd',quick:'$quick'});
const tags = source.replace("'flag':flag", "'flag':flag, 'constant':'$flag'");
assert.equal(parse(tags).routes.playerContent.params.constant,'=$flag');

const rejects = [
    ['import json','import os'],
    ['import requests','from socket import socket'],
    ['class Spider(BaseSpider):','class Spider(BaseSpider):\n    import xyz'],
    ['pass','self.setConfig(extend)'],
    ['pass','print("private_value")'],
    ['pass','while True: pass'],
    ['pass','return __import__("os")'],
    ['pass','pass; hidden()'],
    ["'测试#1'","'value' + hidden()"],
    ['self.host + "/detail"','ids[0]'],
    ['ids[0]','ids[1]'],
    ['ids[0]','"0001"'],
    ['ids[0]','flag'],
    ['ids[0]','ids[0], "ids":ids[0]'],
    ["'pg':pg","'pg':pg, 'token':'private_value'"],
    ["'pg':pg","'pg':pg, '__proto__':'private_value'"],
    ["'pg':pg","'pg':pg, 'is_vip':1"],
    ["'pg':pg","'pg':pg, 'constructor':'private_value'"],
    ["'id':id", "'id':id + '/other'"],
    ["'id':id", "'id':'$play'"],
    ['params=params','headers=params'],
    ['params=params','params=params, headers={}'],
    ['return result.json()', 'return result.json()["data"]'],
    ['return result.json()', 'return requests.get("https://other.invalid/").json()'],
    ['return result.json()', 'if False: return result.json()'],
    ['return result.json()', '    return result.json()'],
    ['return result.json()', 'return result.json()\n        pass'],
    ['https://catalog.invalid','file:///private'],
    ['https://catalog.invalid','https://catalog.invalid?token=private_value'],
    ['host = ', 'host = None or '],
    ['homeContent(self','other(self'],
    ['def destroy(self): pass','def homeContent(self, filter): pass'],
    ['def destroy(self): pass','def localProxy(self, params): pass'],
    ['def destroy(self): pass','def destroy(self):'],
    [player,"return {'url':id,'parse':1}"],
    [player,"return {'url':id,'parse':0,'pay':1}"],
    [player,"return {'url':id,'parse':0,'header':flag}"],
    [player,"return {'url':flag,'parse':0}"],
    [player,"return {'url':'https://fixed.invalid/','parse':0}"],
    [player,"return self.fetch(self.host + '/play', params={'flag':flag}).json()"],
    [player,"return self.fetch(self.host + '/play' + id).json()"]
];
const bad = rejects.map(([before,after])=>{
    assert.ok(source.includes(before),before);
    return source.replace(before,after);
});
bad.push('',source.slice(0,source.indexOf('    def playerContent')),source+'\ncall()',
    source+'\n    #'+ 'x'.repeat(2048),source+'\n'+'#\n'.repeat(33000),
    tabbed.replace('\tdef getName','        def getName'),
    tabbed.replace('\t\tpass','\t        pass'),
    tabbed.replace('\t\tpass',' \t\tpass'),
    tabbed.replace('\t\tpass','\t\t\tpass'),
    tabbed.replace('host =','host\t='),
    tabbed.replace('测试#1','测试\t#1'),
    tabbed.replace(/^\t\t/gm,'\t'.repeat(5)),
    source.replace('self.host','('.repeat(204)+'self.host'+')'.repeat(204)));
for (const [index,fixture] of bad.entries()) {
    const result = parse(fixture);
    assert.deepEqual(Object.keys(result),['error'],'unexpected acceptance at index '+index);
    assert.ok(!result.error.includes('private_value'));
}
assert.deepEqual(parse(source),parsed,'calls must not share state');
console.log('PASS: 9 valid recipe checks, '+bad.length+' rejected inputs. No Python execution or network.');
