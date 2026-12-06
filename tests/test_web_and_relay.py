from base64 import b64encode
from http.client import RemoteDisconnected
from threading import Event
import unittest
from unittest.mock import Mock, patch

import catalog
from hls_relay import HlsRelay, is_surrit
from web_catalog import SITES
from web_playback import Media, USER_AGENT, decoded_url, direct_media, eporner_hash, resolve_media, unpacked_scripts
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

    def test_eporner_search_and_xhr_resolution(self):
        site = next(s for s in SITES if s.name == 'Eporner')
        payload = '{"videos":[{"title":"Sample 4K","url":"https://www.eporner.com/video-abc/sample/"}]}'
        self.assertEqual(list(site.results(payload)), [('Sample 4K', 'https://www.eporner.com/video-abc/sample/')])
        hashed = eporner_hash('de4d873a13536ba5336d60ab649a74fb')
        self.assertTrue(hashed.isalnum() and hashed.islower() and len(hashed) >= 24)

        page_html = "EP.video.player.vid = 'ajVG2gR2vo7'; EP.video.player.hash = 'de4d873a13536ba5336d60ab649a74fb';"
        xhr_json = '{"sources":{"mp4":{"1080p HD":{"src":"https://cdn.eporner.com/v.mp4"}}}}'

        def fake_read(self, url, referer, fields=None):
            if '/xhr/video/' in url:
                return url, xhr_json
            return url, page_html

        with patch('web_playback.PlaybackPage.read', fake_read):
            streams = resolve_media('Eporner', 'https://www.eporner.com/video-ajVG2gR2vo7/sample/')
        self.assertEqual(streams, (Media('https://cdn.eporner.com/v.mp4', 'https://www.eporner.com/video-ajVG2gR2vo7/sample/', '1080p HD'),))

    def test_xvideos_hanime_and_hentaicity_adapters(self):
        xv = next(s for s in SITES if s.name == 'Xvideos')
        self.assertTrue(xv.endpoint('test', 1).endswith('p=0'))
        xv_html = '<div class="thumb-block"><p class="title"><a title="Full Title" href="/video.abc/full">Full...</a></p></div>'
        self.assertEqual(list(xv.results(xv_html)), [('Full Title', '/video.abc/full')])

        xv_watch = "html5player.setVideoHLS('https://cdn.xvideos-cdn.com/hls.m3u8'); html5player.setVideoUrlHigh('https://cdn.xvideos-cdn.com/hi.mp4');"
        with patch('web_playback.PlaybackPage.read', return_value=('https://www.xvideos.com/video.abc/full', xv_watch)):
            streams = resolve_media('Xvideos', 'https://www.xvideos.com/video.abc/full')
        self.assertEqual([s.label for s in streams], ['HLS 高清', 'MP4 高清'])

        hanime = next(s for s in SITES if s.name == 'Hanime')
        hanime_html = (
            '<div class="video-item-container"><a href="https://ads.example.com">Sponsor</a></div>'
            '<div class="video-item-container"><a href="https://hanime1.me/watch?v=42"><div class="title">Hanime Sample</div></a></div>'
        )
        self.assertEqual(list(hanime.results(hanime_html)), [('Hanime Sample', 'https://hanime1.me/watch?v=42')])
        hanime_watch = '<video><source src="https://vdownload.hembed.com/42-720p.mp4" size="720"></video>'
        with patch('web_playback.PlaybackPage.read', return_value=('https://hanime1.me/watch?v=42', hanime_watch)):
            streams = resolve_media('Hanime', 'https://hanime1.me/watch?v=42')
        self.assertEqual(streams[0].label, '720p')

        hc = next(s for s in SITES if s.name == 'HentaiCity')
        hc_html = '<div class="outer-item"><a class="video-title" href="/video/demo">Demo Hentai</a></div>'
        self.assertEqual(list(hc.results(hc_html)), [('Demo Hentai', '/video/demo')])
        hc_watch = '<video><source src="https://cdn.hentaicity.com/trailer.mp4"></video><script>var s="https://hls.hentaicity.com/_hls/demo/master.m3u8";</script>'
        with patch('web_playback.PlaybackPage.read', return_value=('https://www.hentaicity.com/video/demo', hc_watch)):
            streams = resolve_media('HentaiCity', 'https://www.hentaicity.com/video/demo')
        self.assertEqual(len(streams), 1)
        self.assertIn('master.m3u8', streams[0].url)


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


class SearchRelevanceTests(unittest.TestCase):
    def test_web_search_rejects_unrelated_fallback_items(self):
        eporner = next(src for src in catalog.WEB_SOURCES if src.name == 'Eporner')
        fake_json = (
            '{"videos":['
            '{"title":"Totally Unrelated English Clip","url":"https://www.eporner.com/video-1/clip"},'
            '{"title":"Another Random Video","url":"https://www.eporner.com/video-2/clip"}'
            ']}'
        ).encode('utf-8')
        with patch.object(catalog, 'fetch_body', return_value=fake_json):
            self.assertEqual(catalog.search(eporner, '凡人修仙传', code=''), [])

    def test_relevance_tiers_and_multitoken_matching(self):
        self.assertEqual(catalog.match_relevance('鬼灭之刃', '鬼灭之刃'), 0)
        self.assertEqual(catalog.match_relevance('鬼灭之刃 柱训练篇', '鬼灭之刃'), 1)
        self.assertEqual(catalog.match_relevance('剧场版 鬼灭之刃', '鬼灭之刃'), 2)
        self.assertEqual(catalog.match_relevance('鬼灭之刃 游郭篇', '鬼灭 游郭'), 3)
        self.assertIsNone(catalog.match_relevance('火影忍者', '鬼灭之刃'))
        self.assertIsNone(catalog.match_relevance('无番号推荐视频', 'ABC-123', code='ABC-123'))
        self.assertEqual(catalog.match_relevance('ABC-123 示例', 'ABC-123', code='ABC-123', film_code='ABC-123'), 0)

        src = catalog.Source('Demo', 'https://demo.example/api', 'maccms')
        payload = [
            {'vod_id': '1', 'vod_name': '完全无关的推荐片'},
            {'vod_id': '2', 'vod_name': '100个关于鬼灭之刃的冷知识'},
            {'vod_id': '3', 'vod_name': '鬼灭之刃 柱训练篇'},
            {'vod_id': '4', 'vod_name': '鬼灭之刃'},
        ]
        with patch.object(catalog, 'fetch_items', return_value=payload):
            films = catalog.search(src, '鬼灭之刃', code='')
        self.assertEqual([f.title for f in films], ['鬼灭之刃', '鬼灭之刃 柱训练篇', '100个关于鬼灭之刃的冷知识'])

    def test_traditional_simplified_noise_tags_and_hanime_copied_titles(self):
        # Traditional Chinese query matches Simplified Chinese title
        self.assertEqual(catalog.match_relevance('邻家的牺牲品 2', '鄰家的犧牲品 2'), 0)
        self.assertEqual(
            catalog.match_relevance('[中字后补] 个性认真的你与令人沉溺的身体', '[中字後補] 個性認真的你與令人沉溺的身體'),
            0,
        )
        # Mismatched subtitle bracket tags still match exact core title
        self.assertEqual(
            catalog.match_relevance('[中字后补] 个性认真的你与令人沉溺的身体', '个性认真的你与令人沉溺的身体 [中文字幕]'),
            0,
        )
        # Browser tab suffix from Hanime is stripped
        self.assertEqual(
            catalog.clean_query('OVA お隣の贄 ＃2 [中文字幕] - H動漫/裏番/線上看 - Hanime1.me'),
            'OVA お隣の贄 ＃2 [中文字幕]',
        )

        hanime = next(src for src in catalog.WEB_SOURCES if src.name == 'Hanime')
        # 1) Copied Japanese original watch-page title -> Hanime returns localized Chinese card
        jp_html = (
            b'<div class="video-item-container" title="\xe9\x82\xbb\xe5\xae\xb6\xe7\x9a\x84\xe7\x89\xba\xe7\x89\xb2\xe5\x93\x81 2">'
            b'<a href="https://hanime1.me/watch?v=408325"><div class="title">\xe9\x82\xbb\xe5\xae\xb6\xe7\x9a\x84\xe7\x89\xba\xe7\x89\xb2\xe5\x93\x81 2</div></a>'
            b'</div>'
        )
        with patch.object(catalog, 'fetch_body', return_value=jp_html):
            films = catalog.search(hanime, 'OVA お隣の贄 ＃2 [中文字幕] - H動漫/裏番/線上看 - Hanime1.me', code='')
        self.assertEqual([f.title for f in films], ['邻家的牺牲品 2'])

        # 2) Copied title with mismatched [中文字幕] tag retries stripped core title when raw returns 0 items
        calls = []
        hit_html = (
            b'<div class="video-item-container"><a href="https://hanime1.me/watch?v=409202">'
            b'<div class="title">[\xe4\xb8\xad\xe5\xad\x97\xe5\x90\x8e\xe8\xa1\xa5] \xe4\xb8\xaa\xe6\x80\xa7\xe8\xae\xa4\xe7\x9c\x9f\xe7\x9a\x84\xe4\xbd\xa0\xe4\xb8\x8e\xe4\xbb\xa4\xe4\xba\xba\xe6\xb2\x89\xe6\xba\xba\xe7\x9a\x84\xe8\xba\xab\xe4\xbd\x93</div></a></div>'
        )

        def fake_hanime_fetch(endpoint, **kwargs):
            calls.append(endpoint)
            if '%E4%B8%AD%E6%96%87%E5%AD%97%E5%B9%95' in endpoint:
                return b'<html><body></body></html>'
            return hit_html

        with patch.object(catalog, 'fetch_body', side_effect=fake_hanime_fetch):
            films = catalog.search(hanime, '个性认真的你与令人沉溺的身体 [中文字幕]', code='')
        self.assertEqual(len(calls), 2)
        self.assertEqual([f.title for f in films], ['[中字后补] 个性认真的你与令人沉溺的身体'])

        # 3) Vertical poster card layout (.home-rows-videos-wrapper > a) is also parsed
        vertical_html = (
            '<div class="home-rows-videos-wrapper">'
            '<a href="https://hanime1.me/watch?v=409202"><div class="home-rows-videos-title">邻家的牺牲品 1</div></a>'
            '</div>'
        )
        site = catalog.WEB_SITES[hanime.url]
        self.assertEqual(list(site.results(vertical_html)), [('邻家的牺牲品 1', 'https://hanime1.me/watch?v=409202')])


if __name__ == '__main__':
    unittest.main()
