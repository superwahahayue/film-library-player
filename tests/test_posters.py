from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from io import BytesIO
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Event, Thread
import unittest

from PIL import Image

from catalog import Source, make_film, make_json_film, parse_payload
from poster_cache import PosterCache
from web_catalog import SITES


class PosterTests(unittest.TestCase):
    def test_maccms_json_xml_and_custom_json_extract_poster(self):
        src = Source('Demo', 'https://demo.example/api')
        film = make_film(src, {'vod_id': '1', 'vod_name': '电影A', 'vod_pic': 'https://img.example/a.jpg'})
        self.assertEqual(film.poster, 'https://img.example/a.jpg')

        xml_body = b'<rss><list><video><id>2</id><name>B</name><pic>https://img.example/b.png</pic></video></list></rss>'
        rows = parse_payload(xml_body)
        self.assertEqual(rows[0]['vod_pic'], 'https://img.example/b.png')

        jfilm = make_json_film(src, {'id': '3', 'title': 'C', 'cover': 'https://img.example/c.webp'})
        self.assertEqual(jfilm.poster, 'https://img.example/c.webp')

    def test_web_catalog_extracts_html_and_eporner_json_posters(self):
        eporner = next(s for s in SITES if s.name == 'Eporner')
        body = '{"videos":[{"title":"Clip","url":"https://www.eporner.com/v/1","default_thumb":{"src":"https://cdn.eporner.com/t1.jpg"}}]}'
        rows = list(eporner.results_with_posters(body))
        self.assertEqual(rows, [('Clip', 'https://www.eporner.com/v/1', 'https://cdn.eporner.com/t1.jpg')])

        hanime = next(s for s in SITES if s.name == 'Hanime')
        html = '<div class="video-item-container"><a href="/watch?v=9"><img data-src="https://img.hanime1.me/9.jpg"><div class="title">番剧</div></a></div>'
        rows = list(hanime.results_with_posters(html))
        self.assertEqual(rows, [('番剧', '/watch?v=9', 'https://img.hanime1.me/9.jpg')])

    def test_poster_cache_downloads_normalizes_and_caches_to_disk(self):
        buf = BytesIO()
        Image.new('RGBA', (800, 1200), (240, 150, 90, 255)).save(buf, format='PNG')
        png_bytes = buf.getvalue()

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(200)
                self.send_header('Content-Type', 'image/png')
                self.send_header('Content-Length', str(len(png_bytes)))
                self.end_headers()
                self.wfile.write(png_bytes)

            def log_message(self, *args):
                pass

        server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        port = server.server_address[1]
        Thread(target=server.serve_forever, daemon=True).start()
        try:
            with TemporaryDirectory(dir=Path.cwd()) as tmp:
                ready = Event()
                got = {}

                def on_ready(raw, uri):
                    got[raw] = uri
                    ready.set()

                cache = PosterCache(tmp, on_ready, workers=1)
                try:
                    url = f'http://127.0.0.1:{port}/cover.png'
                    self.assertEqual(cache.resolve(url), '')
                    self.assertTrue(ready.wait(5))
                    uri = got[url]
                    self.assertTrue(uri.startswith('file:///'))
                    # Second resolve hits memory/disk cache immediately
                    self.assertEqual(cache.resolve(url), uri)
                finally:
                    cache.shutdown()
        finally:
            server.shutdown()
            server.server_close()


if __name__ == '__main__':
    unittest.main()
