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
