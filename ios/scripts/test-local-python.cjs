'use strict';
// Run after prepare-python.py with playwright-core and its WebKit installed.
// Use the packaged page unchanged. Only the synthetic Spiders below are loaded.
const assert = require('node:assert/strict');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { webkit } = require('playwright-core');

const fixture = String.raw`
from base.spider import Spider as Base
import json, requests
from urllib.parse import quote

initializations = 0
class Spider(Base):
    def init(self, extend):
        global initializations
        initializations += 1
        self.extend = extend
        self.session = requests.Session()
        self.session.headers["X-Session"] = "fixture"

    def homeContent(self, filter):
        return {"class":[{"type_id":"7", "type_name":"动画"}],
                "initialized":initializations, "extend":self.extend, "filter":filter}

    def homeVideoContent(self):
        return json.dumps({"list":[{"vod_id":"影片一","vod_name":"中文首页"}]},
                          ensure_ascii=False).encode()

    def categoryContent(self, tid, pg, filter, extend):
        return {"id":tid, "page":pg, "filter":filter, "extend":extend}

    def searchContent(self, key, quick, pg):
        if key == "bad":
            raise RuntimeError("private-message-must-not-leak")
        if key == "blocked":
            self.fetch("https://bridge.invalid/blocked").raise_for_status()
        res = self.session.get("https://bridge.invalid/search?lang=zh",
                               params={"wd":key, "pg":pg}, headers={"X-Request":"search"})
        res.raise_for_status()
        return {"list":res.json()["list"], "quick":quick, "mime":res.headers["Content-Type"]}

    def detailContent(self, ids):
        with self.post("https://bridge.invalid/detail", data={"ids":ids}) as res:
            res.raise_for_status()
            return res.text

    def playerContent(self, flag, id, vipFlags):
        res = requests.post("https://bridge.invalid/play", json={"flag":flag, "id":id, "vip":vipFlags})
        res.raise_for_status()
        return res.json()
` + '\n# ' + '占'.repeat(34000) + '\n';

const shortSignatures = String.raw`
from base.spider import Spider as Base
class Spider(Base):
    def init(self):
        self.marker = "新站"
    def homeContent(self):
        return {"name":self.marker}
    def searchContent(self, key):
        return {"keyword":key}
    def playerContent(self, flag, id):
        return {"flag":flag, "id":id}
`;

const htmlSpider = String.raw`
from base.spider import Spider as Base
from requests.exceptions import RequestException
class Spider(Base):
    def homeContent(self, flag):
        el = self.html('<a href="../vod/42">  视频 &amp; 测试 </a>').xpath('//a')[0]
        url = self.fixUrl(el.get('href'), 'https://media.invalid/s/list')
        assert url == self.joinUrl('https://media.invalid', '/vod/42')
        assert self.isVideoFormat(url + '.M3U8?ts=2') and not self.manualVideoCheck()
        title = self.cleanText(el.text)
        assert self.removeHtmlTags('<b>视频</b> &amp; <i>测试</i><script>noise</script>') == title
        assert self.removeHtmlTag('<b>片名</b><i>去掉</i>尾', 'i') == '<b>片名</b>尾'
        self.setCache('site', self.json2str({'vod_id':url, 'vod_name':title}))
        assert Base().getCache('site') is None
        return self.page([self.str2json(self.getCache('site'))], '1', 20, 21)
    def detailContent(self, ids):
        name = self.str2json(self.getCache('site'))['vod_name']
        self.delCache('site')
        assert self.getCache('site') is None
        return {'name':name}
`;

const encode = value => Buffer.from(JSON.stringify(value)).toString('base64');
const card = { vod_id: '影片一', vod_name: '中文首页' };
const detail = { ...card, vod_play_from: '主线', vod_play_url: '正片$片段+1' };
const video = { parse: 0, url: 'https://media.invalid/test.m3u8', header: {} };

// WebKit's prompt imitates the native request/response boundary, without
// forwarding a single URL to an HTTP client.
function response(dialog, calls) {
    assert.equal(dialog.type(), 'prompt');
    assert.equal(dialog.message(), 'cat-http');
    const { method, url, headers, body } = JSON.parse(dialog.defaultValue());
    const address = new URL(url);
    assert.equal(address.origin, 'https://bridge.invalid');
    const payload = Buffer.from(body, 'base64').toString('utf8');
    calls.push(method + ' ' + address.pathname);
    let result, status = 200;
    switch (address.pathname) {
        case '/search':
            assert.equal(method, 'GET');
            assert.equal(payload, '');
            assert.deepEqual(Object.fromEntries(address.searchParams), { lang: 'zh', wd: '中文 + 1', pg: '3' });
            assert.equal(headers['X-Session'], 'fixture');
            assert.equal(headers['X-Request'], 'search');
            result = { list: [card] };
            break;
        case '/detail':
            assert.equal(method, 'POST');
            assert.equal(headers['Content-Type'], 'application/x-www-form-urlencoded');
            assert.deepEqual([...new URLSearchParams(payload)], [['ids', card.vod_id]]);
            result = { list: [detail] };
            break;
        case '/play':
            assert.equal(method, 'POST');
            assert.equal(headers['Content-Type'], 'application/json');
            assert.deepEqual(JSON.parse(payload), { flag: '主线', id: '片段+1', vip: [] });
            result = video;
            break;
        case '/blocked':
            status = 403;
            result = { message: 'private-response-must-not-leak' };
            break;
        default:
            assert.fail('Unexpected bridge request');
    }
    return JSON.stringify({ status, mime: 'application/json', body: encode(result) });
}

async function main() {
    const browser = await webkit.launch({ headless: true });
    const timeout = setTimeout(() => {
        console.error('WebKit local Python regression timed out.');
        browser.close().catch(() => {});
        process.exitCode = 1;
    }, 90000);
    try {
        const page = await browser.newPage({ serviceWorkers: 'block' });
        const calls = [];
        let external = 0, failure;
        await page.route(/^https?:/i, route => {
            ++external;
            return route.abort();
        });
        page.on('pageerror', () => { failure ??= new Error('Unexpected WebKit runtime error'); });
        page.on('dialog', async dialog => {
            try {
                await dialog.accept(response(dialog, calls));
            } catch (error) {
                failure ??= error;
                await dialog.dismiss().catch(() => {});
            }
        });
        const index = path.join(__dirname, '../build/PythonRuntime/index.html');
        await page.goto(pathToFileURL(index).href);
        async function invoke(payload, expected) {
            const raw = await page.evaluate(arg => globalThis.catCall(arg), payload);
            if (failure) throw failure;
            assert.deepEqual(JSON.parse(raw), expected, payload.method);
        }
        const load = (source, result = { value: {} }) => invoke({ method: 'load', source }, result);
        const call = (method, parameters, value) => invoke({ method, parameters }, { value });
        const bytes = Buffer.byteLength(fixture);
        assert.ok(bytes > 96 * 1024);
        await load(fixture);
        const home = { class: [{ type_id: '7', type_name: '动画' }], initialized: 1, extend: '', filter: true };
        await call('homeContent', {}, home);
        await call('homeVideoContent', {}, { list: [card] });
        const filters = { area: '中国', year: '2026' };
        await call('categoryContent', { t: '7', pg: '2', ext: encode(filters) },
                   { id: '7', page: '2', filter: true, extend: filters });
        await call('categoryContent', { t: '7' }, { id: '7', page: '1', filter: true, extend: {} });
        await call('searchContent', { wd: '中文 + 1', pg: '3' },
                   { list: [card], quick: false, mime: 'application/json' });
        await call('detailContent', { ids: card.vod_id }, { list: [detail] });
        await call('playerContent', { flag: '主线', play: '片段+1' }, video);
        await invoke({ method: 'searchContent', parameters: { wd: 'bad' } }, { error: 'script' });
        await invoke({ method: 'searchContent', parameters: { wd: 'blocked' } }, { error: 'network' });
        await call('homeContent', {}, home);
        assert.deepEqual(calls, ['GET /search', 'POST /detail', 'POST /play', 'GET /blocked']);
        await load("import ssl, Crypto, cryptography, lxml.etree, bs4, urllib.request, urllib.error\nclass Spider:\n def homeContent(self):\n  try: urllib.request.urlopen('https://bridge.invalid/blocked')\n  except urllib.error.HTTPError as exc: return {'status':exc.code}");
        await call('homeContent', {}, { status: 403 });
        assert.equal(calls.at(-1), 'GET /blocked');
        await load(htmlSpider);
        await call('homeContent', {}, { page: 1, pagecount: 2, limit: 20, total: 21,
            list: [{ vod_id: 'https://media.invalid/vod/42', vod_name: '视频 & 测试' }] });
        await call('detailContent', { ids: '42' }, { name: '视频 & 测试' });
        await load(shortSignatures);
        await call('homeContent', {}, { name: '新站' });
        await call('homeVideoContent', {}, { list: [] });
        await call('searchContent', { wd: '首页' }, { keyword: '首页' });
        await call('playerContent', { flag: '线路', play: '正片' }, { flag: '线路', id: '正片' });
        await load('import missing_fixture_dependency\n', { error: 'dependency', module: 'missing_fixture_dependency' });
        await invoke({ method: 'homeContent' }, { error: 'script' });
        await load('class Spider(:\n', { error: 'syntax', line: 1 });
        const maxBytes = 2 * 1024 * 1024;
        const boundary = shortSignatures + '\n#' + 'x'.repeat(maxBytes - Buffer.byteLength(shortSignatures) - 2);
        assert.equal(Buffer.byteLength(boundary), maxBytes);
        await load(boundary);
        await call('homeContent', {}, { name: '新站' });
        assert.equal(external, 0);
        console.log('PASS: WebKit ' + browser.version() + ', local Python Spider ' + bytes +
            ' bytes, init once, home/homeVideo/category/search/detail/player, GET + form/JSON POST,' +
            ' HTML/XPath, text, URL, JSON, pagination, isolated cache, error redaction, dependency/syntax,' +
            ' reload and 2 MiB boundary checks. Zero outbound HTTP requests.');
    } finally {
        clearTimeout(timeout);
        await browser.close();
    }
}

main().catch(error => {
    console.error(error);
    process.exitCode = 1;
});
