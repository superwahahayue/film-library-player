from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Event, Thread
import time
import unittest

import av
import numpy as np

from downloader import (
    DownloadCancelled, DownloadManager, download_direct_http, download_hls_remux,
    download_video, is_hls_url, safe_filename, unique_target_path,
)


def _create_sample_ts(path):
    with av.open(str(path), 'w', format='mpegts') as out:
        vs = out.add_stream('libx264', rate=24)
        vs.width, vs.height, vs.pix_fmt = 64, 64, 'yuv420p'
        as_ = out.add_stream('aac', rate=48000, layout='stereo')
        for _ in range(12):
            frame = av.VideoFrame(64, 64, 'yuv420p')
            for pkt in vs.encode(frame):
                out.mux(pkt)
        for pkt in vs.encode(None):
            out.mux(pkt)
        for i in range(10):
            af = av.AudioFrame.from_ndarray(np.zeros((1, 1024 * 2), dtype=np.int16), format='s16', layout='stereo')
            af.sample_rate = 48000
            af.pts = i * 1024
            for pkt in as_.encode(af):
                out.mux(pkt)
        for pkt in as_.encode(None):
            out.mux(pkt)


class DownloaderTests(unittest.TestCase):
    def test_safe_filename_and_unique_path(self):
        self.assertEqual(safe_filename('ABC:123/测试?*<>|"'), 'ABC 123 测试.mp4')
        self.assertEqual(safe_filename('CON'), '_CON.mp4')
        self.assertEqual(safe_filename('   ...  '), 'video.mp4')
        self.assertTrue(is_hls_url('https://cdn.example/video/playlist.m3u8?token=1'))
        self.assertFalse(is_hls_url('https://cdn.example/video/clip.mp4'))

        with TemporaryDirectory(dir=Path.cwd()) as tmp:
            root = Path(tmp)
            p1 = unique_target_path(root, 'demo')
            self.assertEqual(p1.name, 'demo.mp4')
            p1.write_bytes(b'x')
            p2 = unique_target_path(root, 'demo')
            self.assertEqual(p2.name, 'demo (2).mp4')

    def test_direct_http_download_sends_referer_and_tracks_progress(self):
        payload = b'0123456789ABCDEF' * 1024
        seen_headers = {}

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                seen_headers['referer'] = self.headers.get('Referer')
                seen_headers['origin'] = self.headers.get('Origin')
                self.send_response(200)
                self.send_header('Content-Type', 'video/mp4')
                self.send_header('Content-Length', str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

            def log_message(self, *args):
                pass

        server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        port = server.server_address[1]
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            with TemporaryDirectory(dir=Path.cwd()) as tmp:
                events = []
                out = download_direct_http(
                    f'http://127.0.0.1:{port}/movie.mp4',
                    tmp, '示例影片', 'https://source.example/watch/1',
                    Event(), lambda *args: events.append(args),
                )
                self.assertEqual(out.read_bytes(), payload)
                self.assertEqual(seen_headers['referer'], 'https://source.example/watch/1')
                self.assertEqual(seen_headers['origin'], 'https://source.example')
                self.assertEqual(events[-1][0], 1.0)
                self.assertEqual(events[-1][1], len(payload))
        finally:
            server.shutdown()
            server.server_close()

    def test_hls_lossless_remux_preserves_video_and_audio(self):
        with TemporaryDirectory(dir=Path.cwd()) as tmp:
            root = Path(tmp)
            seg_path = root / 'seg0.ts'
            _create_sample_ts(seg_path)
            seg_bytes = seg_path.read_bytes()
            m3u8 = (
                '#EXTM3U\n'
                '#EXT-X-VERSION:3\n'
                '#EXT-X-TARGETDURATION:2\n'
                '#EXT-X-MEDIA-SEQUENCE:0\n'
                '#EXTINF:0.5,\n'
                'seg0.ts\n'
                '#EXT-X-ENDLIST\n'
            ).encode('utf-8')

            class Handler(BaseHTTPRequestHandler):
                def do_GET(self):
                    if self.path.endswith('.m3u8'):
                        data, ct = m3u8, 'application/vnd.apple.mpegurl'
                    elif self.path.endswith('.ts'):
                        data, ct = seg_bytes, 'video/mp2t'
                    else:
                        self.send_error(404)
                        return
                    self.send_response(200)
                    self.send_header('Content-Type', ct)
                    self.send_header('Content-Length', str(len(data)))
                    self.end_headers()
                    self.wfile.write(data)

                def log_message(self, *args):
                    pass

            server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
            port = server.server_address[1]
            Thread(target=server.serve_forever, daemon=True).start()
            try:
                out_dir = root / 'out'
                saved = download_video(
                    f'http://127.0.0.1:{port}/index.m3u8',
                    out_dir, 'HLS 测试片', '', Event(), lambda *_: None,
                )
                self.assertTrue(saved.is_file())
                self.assertEqual(saved.suffix, '.mp4')
                with av.open(str(saved), 'r') as check:
                    vframes = sum(1 for _ in check.decode(video=0))
                with av.open(str(saved), 'r') as check:
                    aframes = sum(1 for _ in check.decode(audio=0))
                self.assertEqual(vframes, 12)
                self.assertEqual(aframes, 11)
            finally:
                server.shutdown()
                server.server_close()

    def test_download_manager_lifecycle_and_dedup(self):
        payload = b'MP4DATA' * 512

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(200)
                self.send_header('Content-Type', 'video/mp4')
                self.send_header('Content-Length', str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

            def log_message(self, *args):
                pass

        server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        port = server.server_address[1]
        Thread(target=server.serve_forever, daemon=True).start()
        try:
            with TemporaryDirectory(dir=Path.cwd()) as tmp:
                done_event = Event()

                def notify(kind, payload_item):
                    if kind == 'done':
                        done_event.set()

                mgr = DownloadManager(tmp, notify, max_concurrent=1)
                item, added = mgr.enqueue('测试下载', f'http://127.0.0.1:{port}/clip.mp4')
                self.assertTrue(added)
                self.assertTrue(done_event.wait(5))
                snap = mgr.snapshot()
                self.assertEqual(snap[0]['status'], 'done')
                self.assertTrue(Path(snap[0]['path']).is_file())

                records = mgr.completed_records()
                self.assertEqual(len(records), 1)
                mgr2 = DownloadManager(tmp, lambda *_: None)
                mgr2.load_completed(records)
                self.assertEqual(len(mgr2.snapshot()), 1)
                self.assertEqual(mgr2.snapshot()[0]['status'], 'done')
        finally:
            server.shutdown()
            server.server_close()


if __name__ == '__main__':
    unittest.main()
