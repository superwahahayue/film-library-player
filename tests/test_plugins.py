import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import catalog
from plugin_manager import (
    DEFAULT_REPO_URL, PluginManager, RepoPluginEntry, parse_repo, resolve_repo_candidates, version_tuple,
)


class PluginRepositoryTests(unittest.TestCase):
    def test_bundled_official_repo_loads_and_matches_checksums(self):
        bundled_dir = Path(__file__).resolve().parent.parent / 'plugins'
        manager = PluginManager(Path('unused'), bundled_dir)
        repo = manager.load_bundled_repo()
        self.assertIsNotNone(repo)
        self.assertEqual(len(repo['plugins']), 14)
        for entry in repo['plugins']:
            file_path = bundled_dir / Path(entry.download_url).name
            self.assertTrue(file_path.is_file(), f'Missing {file_path}')
            self.assertEqual(hashlib.sha256(file_path.read_bytes()).hexdigest(), entry.sha256)

    def test_parse_repo_rejects_cloudstream_cs3_repo_with_clear_message(self):
        cs_repo = json.dumps({'name': 'CXXX', 'pluginLists': ['https://example.org/plugins.json']}).encode()
        with self.assertRaisesRegex(ValueError, 'CloudStream'):
            parse_repo(cs_repo, 'https://example.org/repo.json')

    def test_version_tuple_comparison(self):
        self.assertGreater(version_tuple('1.10.0'), version_tuple('1.2.9'))
        self.assertEqual(version_tuple('v1.0.0'), (1, 0, 0))

    def test_resolve_repo_candidates_supports_shortcodes_and_github_shorthand(self):
        self.assertEqual(resolve_repo_candidates('cxxx'), (DEFAULT_REPO_URL,))
        self.assertEqual(resolve_repo_candidates('phisher'), (DEFAULT_REPO_URL,))
        self.assertEqual(resolve_repo_candidates('官方'), (DEFAULT_REPO_URL,))
        self.assertEqual(
            resolve_repo_candidates('alice/my-plugins'),
            (
                'https://raw.githubusercontent.com/alice/my-plugins/main/plugins/repo.json',
                'https://raw.githubusercontent.com/alice/my-plugins/main/repo.json',
            ),
        )
        self.assertEqual(resolve_repo_candidates('not valid with spaces'), ())

    def test_install_update_resolve_and_uninstall_json_rule_plugin(self):
        with TemporaryDirectory(dir=Path.cwd()) as tmp:
            manager = PluginManager(Path(tmp))
            plugin_v1 = {
                'id': 'demo_site',
                'name': 'DemoSite',
                'version': '1.0.0',
                'category': '电影剧集',
                'scope': 'both',
                'origin': 'https://demo-v1.example.org',
                'search_path': '/search?q={query}',
                'cards': 'article.item',
                'link': 'a[href]',
                'title': 'h2',
                'regex_streams': [{'pattern': r'streamUrl\s*=\s*"([^"]+\.m3u8)"', 'label': '主线路'}],
            }
            raw_v1 = json.dumps(plugin_v1).encode('utf-8')
            entry_v1 = RepoPluginEntry(
                id='demo_site', name='DemoSite', version='1.0.0', category='电影剧集', scope='both',
                kind='json_plugin', description='Demo', download_url='https://repo.example.org/demo_site.json',
                sha256=hashlib.sha256(raw_v1).hexdigest(), repo_url='https://repo.example.org/repo.json',
                repo_name='DemoRepo',
            )
            # SHA-256 mismatch must be rejected
            bad_entry = RepoPluginEntry(**{**entry_v1.__dict__, 'sha256': '0' * 64})
            with patch('plugin_manager._download_bytes', return_value=raw_v1):
                with self.assertRaisesRegex(ValueError, 'SHA-256'):
                    manager.install(bad_entry)

            # Valid install registers site dynamically
            with patch('plugin_manager._download_bytes', return_value=raw_v1):
                old_url, source = manager.install(entry_v1)
            try:
                self.assertEqual(old_url, '')
                self.assertEqual(source.url, 'https://demo-v1.example.org/')
                self.assertIn(source.url, catalog.WEB_SITES)

                search_html = b'<article class="item"><a href="/watch/1"><h2>Demo Movie</h2></a></article>'
                with patch('catalog.fetch_body', return_value=search_html):
                    films = catalog.search(source, 'Demo Movie', code='')
                self.assertEqual(len(films), 1)

                watch_html = '<script>var streamUrl = "https://cdn.example.org/live.m3u8";</script>'
                with patch('web_playback.PlaybackPage.read', return_value=('https://demo-v1.example.org/watch/1', watch_html)):
                    detailed = catalog.details(films[0])
                self.assertEqual(detailed.lines, (('主线路', (('正片', 'https://cdn.example.org/live.m3u8'),)),))

                # Hot-update changing domain replaces old URL cleanly
                plugin_v2 = {**plugin_v1, 'version': '1.1.0', 'origin': 'https://demo-v2.example.org'}
                raw_v2 = json.dumps(plugin_v2).encode('utf-8')
                entry_v2 = RepoPluginEntry(**{**entry_v1.__dict__, 'version': '1.1.0', 'sha256': hashlib.sha256(raw_v2).hexdigest()})
                with patch('plugin_manager._download_bytes', return_value=raw_v2):
                    old_url2, source2 = manager.install(entry_v2)
                self.assertEqual(old_url2, 'https://demo-v1.example.org/')
                self.assertEqual(source2.url, 'https://demo-v2.example.org/')
                self.assertNotIn('https://demo-v1.example.org/', catalog.WEB_SITES)
                self.assertIn('https://demo-v2.example.org/', catalog.WEB_SITES)
            finally:
                removed = manager.uninstall('demo_site')
                self.assertEqual(removed, 'https://demo-v2.example.org/')
                self.assertNotIn('https://demo-v2.example.org/', catalog.WEB_SITES)

    def test_install_and_run_python_script_plugin(self):
        script_code = (
            "PLUGIN = {'name': 'PyDemo', 'category': '动漫', 'scope': 'title'}\n"
            "def search(query, code, sdk, stopped=None):\n"
            "    return [{'id': 'ep1', 'title': f'{query} 第1集', 'page_url': 'https://pydemo.example.org/v/1'}]\n"
            "def resolve(page_url, sdk, stopped=None):\n"
            "    return [sdk.Media('https://cdn.example.org/ep1.m3u8', page_url, '1080p')]\n"
        ).encode('utf-8')
        with TemporaryDirectory(dir=Path.cwd()) as tmp:
            manager = PluginManager(Path(tmp))
            entry = RepoPluginEntry(
                id='py_demo', name='PyDemo', version='1.0.0', category='动漫', scope='title',
                kind='py_plugin', description='Python SDK plugin',
                download_url='https://repo.example.org/py_demo.py',
                sha256=hashlib.sha256(script_code).hexdigest(),
                repo_url='https://repo.example.org/repo.json', repo_name='DemoRepo',
            )
            with patch('plugin_manager._download_bytes', return_value=script_code):
                _, source = manager.install(entry)
            try:
                self.assertEqual(source.kind, 'plugin')
                films = catalog.search(source, '火影', code='')
                self.assertEqual(len(films), 1)
                self.assertEqual(films[0].title, '火影 第1集')
                detailed = catalog.details(films[0])
                self.assertEqual(detailed.lines, (('1080p', (('正片', 'https://cdn.example.org/ep1.m3u8'),)),))
                self.assertEqual(detailed.stream_referers, (('https://cdn.example.org/ep1.m3u8', 'https://pydemo.example.org/v/1'),))
            finally:
                removed = manager.uninstall('py_demo')
                self.assertEqual(removed, source.url)
                self.assertNotIn(source.url, catalog.SCRIPT_PLUGINS)


if __name__ == '__main__':
    unittest.main()
