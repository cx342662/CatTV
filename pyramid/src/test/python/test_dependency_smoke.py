"""Optional host integration test. Uses only local fixtures and the build's Python dependencies."""
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import types
import unittest
from unittest.mock import patch

SOURCE = Path(__file__).resolve().parents[2] / 'python'
DEPENDENCIES = ('bs4', 'cachetools', 'Crypto', 'jsonpath', 'lxml', 'pyquery', 'requests', 'ujson')


@unittest.skipUnless(all(importlib.util.find_spec(name) for name in DEPENDENCIES),
                     'Install the Pyramid runtime dependencies for the host integration test')
class DependencySmoke(unittest.TestCase):
    def test_local_tvbox_spider(self):
        # Only the Android Proxy import is replaced. The fixture has no external network calls.
        package = types.ModuleType('com.github.catvod')
        package.Proxy = object
        with patch.dict(sys.modules, {'com.github.catvod': package}), tempfile.TemporaryDirectory() as folder:
            with patch.object(sys, 'path', [str(SOURCE), *sys.path]):
                import app
                script = Path(folder, 'fixture_vod.py')
                script.write_text("""
from base.spider import Spider as Base
from bs4 import BeautifulSoup
from cachetools import LRUCache
from Crypto.Hash import SHA256
from jsonpath import jsonpath
from lxml import etree
from pyquery import PyQuery
import requests
import ujson

class Spider(Base):
    def init(self, extend):
        self.cache = LRUCache(1)
        self.cache["name"] = PyQuery("<b>Example</b>")("b").text()
        assert len(SHA256.new(b'test').digest()) == 32
        assert BeautifulSoup("<b>Example</b>", 'html.parser').b.text == self.cache["name"]
        assert etree.fromstring(b"<b>Example</b>").text == self.cache["name"]
    def homeContent(self, filter):
        return {"class": [{"type_id": "a"}]}
    def categoryContent(self, tid, pg, filter, extend):
        return ujson.dumps({"list": [{"vod_id": tid, "vod_name": self.cache["name"]}], "page": pg})
    def searchContent(self, key, quick, pg):
        return {"page": pg, "list": jsonpath({"results": [key]}, "$.results[*]")}
    def detailContent(self, ids):
        return {"list": [{"vod_id": ids[0]}]}
    def playerContent(self, flag, id, vipFlags):
        return {"url": requests.Request("GET", "https://example.invalid/"+id).prepare().url, "parse": 0}
    def liveContent(self, url):
        return b"#EXTM3U\\nhttps://example.invalid/channel"
""", encoding='utf8')
                downloaded = app.downloadPlugin(folder, 'file://' + script.as_posix() + '?extend=demo')
                spider = app.loadFromDisk(downloaded)
                try:
                    app.init(spider, 'demo')
                    self.assertEqual('demo', spider.extend)
                    self.assertEqual('a', json.loads(app.homeContent(spider, True))['class'][0]['type_id'])
                    category = json.loads(app.categoryContent(spider, 'a', '2', True, '{}'))
                    self.assertEqual('Example', category['list'][0]['vod_name'])
                    self.assertEqual({'page': '2', 'list': ['Example']},
                                     json.loads(app.searchContent(spider, 'Example', True, '2')))
                    self.assertEqual('1', json.loads(app.detailContent(spider, '["1"]'))['list'][0]['vod_id'])
                    self.assertEqual('https://example.invalid/1',
                                     json.loads(app.playerContent(spider, 'line', '1', '[]'))['url'])
                    self.assertTrue(app.liveContent(spider, 'live').startswith('#EXTM3U'))
                finally:
                    app.destroy(spider)
