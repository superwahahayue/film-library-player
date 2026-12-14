"""Exercise the real libmpv DLL, without public streams or a sound card."""
from pathlib import Path
from queue import Empty
from tempfile import TemporaryDirectory
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from threading import Event, Thread
import time
import unittest
from unittest.mock import patch

import av
from PySide6.QtGui import QImage

from playback import Playback


def make_clip(path):
    with av.open(str(path), 'w') as mux:
        video = mux.add_stream('libx264', rate=24)
        video.width, video.height, video.pix_fmt = 320, 180, 'yuv420p'
        video.options = {'g': '24', 'sc_threshold': '0'}
        audio = [mux.add_stream('aac', rate=48000, layout='stereo') for _ in range(2)]
        for i in range(144):
            frame = av.VideoFrame(320, 180, 'yuv420p')
            for j, plane in enumerate(frame.planes):
                plane.update(bytes([60 + i if j == 0 else 128]) * plane.buffer_size)
            frame.pts = i
            for packet in video.encode(frame):
                mux.mux(packet)
            for stream in audio:
                silence = av.AudioFrame(format='s16', layout='stereo', samples=2000)
                silence.sample_rate = 48000
                silence.pts = i * 2000
                for plane in silence.planes:
                    plane.update(bytes(plane.buffer_size))
                for packet in stream.encode(silence):
                    mux.mux(packet)
        for stream in [video, *audio]:
            for packet in stream.encode(None):
                mux.mux(packet)


class LibmpvTests(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory(dir=Path.cwd())
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / '播放样片 01.mp4'
        make_clip(self.path)

    def start(self, position=0, paused=False):
        with patch.dict('os.environ', VESPER_ENGINE='mpv'):
            self.p = Playback(str(self.path), start=position, local=True, volume=0, hwaccel=False)
        if paused:
            self.p.commands.put(('pause', True))
        self.addCleanup(self.stop)
        self.p.start()
        self.assertEqual(self.p.engine, 'libmpv')

    def stop(self):
        self.p.stop()
        self.p.thread.join(4)
        self.assertFalse(self.p.thread.is_alive())

    def wait(self, kind, predicate=lambda value: True, timeout=6):
        start = time.monotonic()
        events = []
        while time.monotonic() - start < timeout:
            try:
                key, value = self.p.events.get(timeout=.1)
            except Empty:
                continue
            self.assertNotEqual(key, 'error', value)
            if key == kind and predicate(value):
                return value
            events.append((key, value))
        self.fail(f'No {kind}, last events: {events[-8:]}')

    def test_native_render_seek_resume_and_end(self):
        self.start(1.0, paused=True)
        self.assertAlmostEqual(self.wait('ready'), 6, delta=.2)
        self.assertIn('mpv', self.p.mpv_version)
        image = self.p.frames.get(timeout=5)
        self.assertIsInstance(image, QImage)
        self.assertEqual((image.width(), image.height()), (320, 180))
        self.wait('position', lambda pos: abs(pos - 1) < .15)
        self.p.commands.put(('seek', 2.1))
        self.p.commands.put(('seek', 4.0))
        self.wait('seeked', lambda target: target == 4)
        self.wait('position', lambda pos: abs(pos - 4) < .15)
        time.sleep(.2)
        new = self.p.frames.get(timeout=2)
        self.assertGreater(new.pixelColor(10, 10).red(), image.pixelColor(10, 10).red() + 30)
        self.p.commands.put(('rate', 2))
        start = time.monotonic()
        self.p.commands.put(('pause', False))
        self.assertAlmostEqual(self.wait('ended'), 6, delta=.2)
        self.assertLess(time.monotonic() - start, 1.85)

    def test_audio_track_change_and_shutdown(self):
        self.start()
        info = self.wait('tracks')
        self.assertEqual(len(info['audioTracks']), 2)
        self.p.commands.put(('audio_track', 1))
        self.wait('tracks', lambda info: info['audioIndex'] == 1)
        self.assertTrue(self.p.thread.is_alive())

    def test_hls_delayed_segment_does_not_stop_rendering(self):
        playlist = self.path.parent / 'check.m3u8'
        with av.open(str(self.path)) as src, av.open(
            str(playlist), 'w', format='hls', options={'hls_time': '1', 'hls_list_size': '0'}
        ) as dst:
            streams = {s.index: dst.add_stream_from_template(s) for s in list(src.streams)[:2]}
            for packet in src.demux():
                if packet.dts is not None and packet.stream.index in streams:
                    packet.stream = streams[packet.stream.index]
                    dst.mux(packet)
        delayed = Event()

        class Handler(SimpleHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_GET(self):
                if self.path == '/check4.ts':
                    time.sleep(.8)
                    delayed.set()
                super().do_GET()

        server = ThreadingHTTPServer(('127.0.0.1', 0), partial(Handler, directory=str(playlist.parent)))
        Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.p = Playback(f'http://127.0.0.1:{server.server_port}/check.m3u8', volume=0, hwaccel=False)
        times = []
        self.p.frame_notify = lambda: times.append(time.monotonic())
        self.addCleanup(self.stop)
        self.p.start()
        self.wait('ended', timeout=13)
        self.assertTrue(delayed.is_set())
        self.assertGreater(len(times), 100)
        self.assertLess(max(b-a for a, b in zip(times[10:], times[11:])), .5)

    def test_missing_file_reports_error(self):
        self.path.unlink()
        self.start()
        while True:
            event, message = self.p.events.get(timeout=4)
            if event == 'error':
                self.assertTrue(message)
                break

