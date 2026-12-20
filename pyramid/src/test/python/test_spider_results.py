import ast
import json
import unittest
from pathlib import Path

APP = Path(__file__).resolve().parents[2] / 'python' / 'app.py'
NAMES = {'_optional_last', 'encodeSpiderResult', 'homeContent', 'homeVideoContent', 'categoryContent', 'detailContent', 'playerContent', 'searchContent', 'liveContent'}
TREE = ast.parse(APP.read_text(encoding='utf-8'))
MODULE = ast.Module(body=[node for node in TREE.body if isinstance(node, ast.FunctionDef) and node.name in NAMES], type_ignores=[])
BRIDGE = {'json': json, 'str2json': json.loads}
exec(compile(MODULE, str(APP), 'exec'), BRIDGE)


class SpiderResultTests(unittest.TestCase):
    def test_live_json_containers_are_serialized(self):
        payload = [{'name': 'Live', 'channels': [{'name': 'One', 'urls': ['https://example.invalid/1.m3u8']}]}]
        class Spider:
            def liveContent(self, url):
                return payload
        self.assertEqual(payload, json.loads(BRIDGE['liveContent'](Spider(), 'source.py')))

    def test_live_text_and_bytes_keep_original_format(self):
        payload = '#EXTM3U\n#EXTINF:-1,One\nhttps://example.invalid/1.m3u8\n'
        class Spider:
            def __init__(self, result):
                self.result = result
            def liveContent(self, url):
                return self.result
        for result in (payload, payload.encode('utf-8')):
            self.assertEqual(payload, BRIDGE['liveContent'](Spider(result), 'source.py'))

    def test_dictionary_and_serialized_json_have_same_shape(self):
        value = {'list': [{'vod_name': '测试', 'url': 'https://example.invalid/v.m3u8'}]}
        for result in (value, json.dumps(value, ensure_ascii=False), json.dumps(value).encode('utf-8')):
            self.assertEqual(value, json.loads(BRIDGE['encodeSpiderResult'](result)))

    def test_array_and_bom_are_supported(self):
        self.assertEqual([{'id': 1}], json.loads(BRIDGE['encodeSpiderResult']('\ufeff [{"id":1}]')))
        self.assertEqual([], json.loads(BRIDGE['encodeSpiderResult']([])))

    def test_malformed_and_scalar_json_are_rejected(self):
        for result in ('<html>error</html>', '"wrapped"', '123', ''):
            with self.assertRaises(ValueError):
                BRIDGE['encodeSpiderResult'](result)

    def test_all_vod_methods_preserve_existing_json_response(self):
        payload = {'list': [], 'parse': 0, 'url': 'https://example.invalid/v.mp4'}
        class Spider:
            def __getattr__(self, name):
                return lambda *args: json.dumps(payload)
        spider = Spider()
        calls = {'homeContent': (True,), 'homeVideoContent': (), 'categoryContent': ('1', '1', True, '{}'), 'detailContent': ('["id"]',), 'playerContent': ('line', 'id', '[]'), 'searchContent': ('test', False)}
        for name, args in calls.items():
            with self.subTest(method=name):
                self.assertEqual(payload, json.loads(BRIDGE[name](spider, *args)))


if __name__ == '__main__':
    unittest.main()
