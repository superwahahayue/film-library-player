from base64 import b64encode
from http.client import RemoteDisconnected
from threading import Event
import unittest
from unittest.mock import Mock, patch

import catalog
from hls_relay import HlsRelay, is_surrit
from web_catalog import SITES
from web_playback import Media, USER_AGENT, decoded_url, direct_media, resolve_media, unpacked_scripts
from bs4 import BeautifulSoup


class WebCatalogAndSearchTests(unittest.TestCase):
    def test_search_stops_immediately_when_first_spelling_fails(self):
        source = catalog.Source('测试源', 'https://example.org/api', 'maccms')
        calls = []

        def fake_fetch(*args, **kwargs):
            calls.append(kwargs.get('wd'))
            raise ValueError('连接超时。')

        with patch('catalog.fetch_items', side_effect=fake_fetch):
            with self.assertRaisesRegex(ValueError, '连接超时'):
                catalog.search(source, 'ABC-123', code='ABC-123')
        self.assertEqual(len(calls), 2)  # Only videolist + list for the first spelling, not 3+ spellings.

    def test_web_provider_uses_browser_ua_and_accepts_both_search_and_site_origins(self):
        missav = next(source for source in catalog.WEB_SOURCES if source.name == 'MissAV')
        html = (
            b'<div class="thumbnail">'
            b'<a class="text-secondary" href="https://missav.ws/en/abc-123">ABC-123 Sample Title</a>'
            b'</div>'
        )
        captured = {}

        def fake_fetch(endpoint, *, fresh=False, accept=None, user_agent=None, **params):
            captured['endpoint'] = endpoint
            captured['user_agent'] = user_agent
            return html

        with patch('catalog.fetch_body', side_effect=fake_fetch):
            films = catalog.search(missav, 'ABC-123', code='ABC-123')

        self.assertEqual(captured['user_agent'], USER_AGENT)
        self.assertEqual(len(films), 1)
        self.assertEqual(films[0].page_url, 'https://missav.ws/en/abc-123')
        self.assertEqual(films[0].code, 'ABC-123')

    def test_fetch_body_converts_http_exception_to_value_error(self):
        opener = Mock()
        opener.open.side_effect = RemoteDisconnected('Remote end closed connection without response')
        with patch('catalog.build_opener', return_value=opener):
            with self.assertRaisesRegex(ValueError, '连接失败'):
                catalog.fetch_body('https://example.org/api')

    def test_search_site_detects_cloudflare_challenge(self):
        site = next(s for s in SITES if s.name == 'MissAV')
        with self.assertRaisesRegex(ValueError, '浏览器验证'):
            list(site.results(b'<html><form id="challenge-form"></form></html>'))


class WebPlaybackTests(unittest.TestCase):
    def test_decoded_url_handles_unpadded_base64_and_whitespace(self):
        raw = 'https://embed.example.com/v/12345'
        unpadded = b64encode(raw.encode()).decode().rstrip('=')
        self.assertEqual(decoded_url(f'  {unpadded}\n'), raw)
        self.assertEqual(decoded_url('https://direct.example.com/a'), 'https://direct.example.com/a')
        self.assertEqual(decoded_url('not-valid-base64!!!'), '')

    def test_unpacked_scripts_and_direct_media_extract_hls(self):
        packed = "eval(function(p,a,c,k,e,d){return p}('0=\"1://2.3/4.5\"',6,6,'source|https|cdn|surrit|video|m3u8'.split('|')))"
        unpacked = list(unpacked_scripts(packed))
        self.assertEqual(unpacked, ['source="https://cdn.surrit/video.m3u8"'])
        streams = list(direct_media('https://missav.ws/abc', packed, BeautifulSoup('', 'html.parser')))
        self.assertEqual(streams, [Media('https://cdn.surrit/video.m3u8', 'https://missav.ws/abc')])

    def test_resolve_media_respects_stopped_event_and_stops_after_first_embed_hit(self):
        stopped = Event()
        stopped.set()
        self.assertEqual(resolve_media('JAVHd', 'https://javhd.today/video/1', stopped=stopped), ())

        page_html = (
            '<iframe src="https://vide0.net/e/first"></iframe>'
            '<iframe src="https://vide0.net/e/second"></iframe>'
        )
        embed_html = '<script>var file = "https://cdn.example.com/play.m3u8";</script>'
        reads = []

        def fake_read(self, url, referer, fields=None):
            reads.append(url)
            if url == 'https://javhd.today/video/1':
                return url, page_html
            return url, embed_html

        with patch('web_playback.PlaybackPage.read', fake_read):
            streams = resolve_media('JAVHd', 'https://javhd.today/video/1')
        self.assertEqual(len(streams), 1)
        self.assertEqual(streams[0].url, 'https://cdn.example.com/play.m3u8')
        self.assertEqual(reads, ['https://javhd.today/video/1', 'https://vide0.net/e/first'])


class HlsRelayTests(unittest.TestCase):
    def test_is_surrit_validates_host_and_scheme(self):
        self.assertTrue(is_surrit('https://surrit.com/playlist.m3u8'))
        self.assertTrue(is_surrit('https://edge01.surrit.com/a/b.ts'))
        self.assertFalse(is_surrit('http://surrit.com/playlist.m3u8'))
        self.assertFalse(is_surrit('https://evil-surrit.com/playlist.m3u8'))
        self.assertFalse(is_surrit('https://surrit.com:8443/playlist.m3u8'))

    def test_relay_rewrites_manifest_and_configures_nonblocking_daemon_server(self):
        relay = HlsRelay('https://missav.ws/en/abc-123')
        try:
            self.assertTrue(relay.server.daemon_threads)
            self.assertFalse(relay.server.block_on_close)
            body = (
                b'#EXTM3U\n'
                b'#EXT-X-KEY:METHOD=AES-128,URI="key.bin"\n'
                b'seg001.ts\n'
            )
            rewritten = relay.manifest(body, 'https://cdn.surrit.com/dir/index.m3u8').decode()
            self.assertIn(f'http://127.0.0.1:{relay.server.server_port}/{relay.token}/', rewritten)
            self.assertIn('.bin"', rewritten)
            self.assertIn('.ts\n', rewritten)
            with self.assertRaises(ValueError):
                relay.link('https://other.example.com/video.m3u8')
        finally:
            relay.close()


if __name__ == '__main__':
    unittest.main()
