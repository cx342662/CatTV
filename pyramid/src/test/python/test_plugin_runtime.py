import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import types
import unittest
from unittest.mock import Mock, patch


def load_bridge():
    path = Path(__file__).resolve().parents[2] / 'python' / 'app.py'
    spec = importlib.util.spec_from_file_location('test_bridge', path)
    module = importlib.util.module_from_spec(spec)
    # No site, network or Android SDK required for the protocol tests.
    with patch.dict(sys.modules, requests=Mock(), crypto_protocol_dh=types.ModuleType('crypto_protocol_dh')):
        spec.loader.exec_module(module)
    return module


def response(body=b'', status=200, location=None):
    result = Mock(status_code=status, is_redirect=bool(location), headers={'Location': location})
    result.iter_content.return_value = [body]
    result.__enter__ = Mock(return_value=result)
    result.__exit__ = Mock(return_value=False)
    return result


class PluginRuntimeTests(unittest.TestCase):
    def setUp(self):
        self.bridge = load_bridge()
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = temp.name
        self.addCleanup(sys.modules.pop, 'host_example', None)

    def base_modules(self):
        base_path = Path(__file__).resolve().parents[2] / 'python' / 'base' / 'spider.py'
        spec = importlib.util.spec_from_file_location('base.spider', base_path)
        base = importlib.util.module_from_spec(spec)
        modules = {'requests': Mock(), 'lxml': Mock(), 'base.localProxy': Mock(),
                   'base': types.ModuleType('base'), 'base.spider': base}
        with patch.dict(sys.modules, modules):
            spec.loader.exec_module(base)
        return modules

    def test_fongmi_single_file_and_optional_proxy(self):
        modules = self.base_modules()
        local = Path(self.folder, 'host_example.py')
        local.write_text('from base.spider import Spider as BaseSpider\n'
                         'class Spider(BaseSpider):\n'
                         '    def init(self, extend=""): self.extend = extend\n'
                         '    def proxy(self, params): return [200, "text/plain", params["id"]]\n'
                         '    def homeContent(self, filter): return {"class": []}\n', encoding='utf-8')
        with patch.dict(sys.modules, modules):
            spider = self.bridge.loadFromDisk(str(local))
            spider.siteKey = 'py_local'
            self.bridge.init(spider)
            self.assertEqual('py_local', self.bridge.getName(spider))
            self.assertEqual({'class': []}, json.loads(self.bridge.homeContent(spider, False)))
            self.assertEqual([200, 'text/plain', 'ok'], self.bridge.localProxy(spider, '{"id":"ok"}'))
        old = types.SimpleNamespace(proxy=Mock(), localProxy=lambda params: ['legacy'])
        self.assertEqual(['legacy'], self.bridge.localProxy(old, '{}'))
        old.proxy.assert_not_called()

    def test_spider_net_home_and_binary_search(self):
        modules = self.base_modules()
        request = modules['requests'].request
        home = response()
        home.content = '{"class":[{"type_name":"电影"}]}'.encode()
        search = response()
        search.content = b'{"list":[{"vod_id":"42"}]}'
        request.side_effect = [home, search]
        local = Path(self.folder, 'host_example.py')
        local.write_text("""from base.spider import Spider as BaseSpider
class Spider(BaseSpider):
    def init(self, extend=""): self.host = extend
    def query(self, path, **options):
        r = self.net.req(self.host + path, dict(timeout=8000, buffer=3, **options))
        if r.get('error') or r['code'] != 200: raise RuntimeError(r)
        return bytes(r['content'])
    def homeContent(self, filter): return self.query('/home')
    def searchContent(self, key, quick, pg):
        return self.query('/search', method='POST', body=[0, 128, 255], headers={'X-Page': pg})
""", encoding='utf-8')
        with patch.dict(sys.modules, modules):
            spider = self.bridge.loadFromDisk(str(local))
            self.bridge.init(spider, 'https://example.invalid')
            self.assertEqual('电影', json.loads(self.bridge.homeContent(spider, False))['class'][0]['type_name'])
            self.assertEqual('42', json.loads(self.bridge.searchContent(spider, '电影', False, '2'))['list'][0]['vod_id'])
        get, post = request.call_args_list
        self.assertEqual(('GET', 'https://example.invalid/home'), get.args)
        self.assertEqual(8, get.kwargs['timeout'])
        self.assertEqual(('POST', 'https://example.invalid/search'), post.args)
        self.assertEqual(bytes([0, 128, 255]), post.kwargs['data'])
        self.assertEqual({'X-Page': '2'}, post.kwargs['headers'])

    def test_spider_net_distinguishes_http_and_transport_errors(self):
        modules = self.base_modules()
        client = modules['requests']
        client.exceptions.RequestException = OSError
        net = modules['base.spider'].Spider.net
        missing = response(status=404)
        missing.text = 'not found'
        client.request.side_effect = [missing, OSError('private url')]
        result = net.req('https://example.invalid')
        self.assertEqual((404, 'not found'), (result['code'], result['content']))
        failure = net.req('https://example.invalid', {'buffer': 3})
        self.assertEqual((0, b''), (failure['code'], failure['content']))
        self.assertTrue(failure['error'])
        self.assertNotIn('private url', failure['error'])

    def test_old_and_paged_search_and_no_arg_live(self):
        old = types.SimpleNamespace(searchContent=lambda key, quick: {'q': key},
                                    liveContent=lambda: '#EXTM3U', init=lambda: None)
        self.bridge.init(old, 'extension')
        self.assertEqual('extension', old.extend)
        self.assertEqual({'q': 'a'}, json.loads(self.bridge.searchContent(old, 'a', False, '2')))
        self.assertEqual('#EXTM3U', self.bridge.liveContent(old, 'unused'))
        new = types.SimpleNamespace(searchContent=lambda key, quick, page: {'page': page})
        self.assertEqual({'page': '2'}, json.loads(self.bridge.searchContent(new, 'a', False, '2')))
        self.assertEqual({'page': '1'}, json.loads(self.bridge.searchContent(new, 'a', True)))

    def test_plugin_type_error_does_not_retry(self):
        method = Mock(side_effect=TypeError('inside the plugin'))
        with self.assertRaises(TypeError):
            self.bridge.searchContent(types.SimpleNamespace(searchContent=method), 'a', False, '3')
        method.assert_called_once()

    def test_bounded_redirects_keep_tls_and_do_not_log_or_overwrite(self):
        url = 'https://example.invalid/path/host_example.py'
        self.bridge.requests.get.side_effect = [
            response(status=302, location='../resolved.py'),
            response(b'class Spider: pass'),
            response(b'error', 502),
            response(status=302, location='http://example.invalid/a.py'),
            response(b'12345'),
        ]
        with patch('builtins.print') as output:
            file = Path(self.bridge.downloadPlugin(self.folder, url))
            self.assertEqual('https://example.invalid/resolved.py', self.bridge.requests.get.call_args.args[0])
            self.assertNotIn('verify', self.bridge.requests.get.call_args.kwargs)
            self.bridge.PLUGIN_MAX_BYTES = 4
            for _ in range(3):
                with self.assertRaises(ValueError):
                    self.bridge.downloadPlugin(self.folder, url)
                self.assertEqual(b'class Spider: pass', file.read_bytes())
                self.assertEqual([file], list(file.parent.iterdir()))
            output.assert_not_called()

    def test_same_name_sites_and_releasing_old_module(self):
        self.bridge.requests.get.side_effect = [response(b'class Spider: version = 1'),
                                                response(b'class Spider: version = 2')]
        a, b = [self.bridge.downloadPlugin(self.folder, f'https://{host}.invalid/host_example.py')
                for host in ('one', 'two')]
        self.assertNotEqual(a, b)
        first = self.bridge.loadFromDisk(a)
        second = self.bridge.loadFromDisk(b)
        self.bridge.destroy(first)
        self.assertIs(second, self.bridge.gParam['SpiderList']['host_example'])
        self.assertEqual(2, sys.modules['host_example'].Spider.version)
        self.bridge.destroy(second)
        self.assertNotIn('host_example', sys.modules)
        self.assertNotIn('host_example', self.bridge.gParam['SpiderList'])

    def test_broken_source_does_not_leave_a_module(self):
        path = Path(self.folder, 'host_example.py')
        path.write_text('raise RuntimeError("invalid")', encoding='utf8')
        with self.assertRaises(RuntimeError):
            self.bridge.loadFromDisk(str(path))
        self.assertNotIn('host_example', sys.modules)


if __name__ == '__main__':
    unittest.main()
