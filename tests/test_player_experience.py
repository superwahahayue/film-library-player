import os
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
import time
import unittest
from unittest.mock import patch

import av
from PySide6.QtGui import QGuiApplication
from PySide6.QtCore import QObject, Qt
from PySide6.QtTest import QTest
from app import EpisodeRoute, FrameProvider, Library, create_engine
from catalog import Film, Source
from media_tools import source_key, thumbnail
from playback import Playback


def film(name, episodes=(1, 2, 3), year='2024', url=''):
    items = tuple((f'第{n}集', url or f'https://{name}.example.com/{n}.mp4') for n in episodes)
    return Film(Source(name, 'https://' + name + '.example.com/api'), '1', 'Test',
                year, '剧集', '', '', (('main', items),))


class PlayerExperience(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        os.environ.setdefault('QT_QPA_PLATFORM', 'offscreen')
        cls.app = QGuiApplication.instance() or QGuiApplication([])

    def setUp(self):
        temp = TemporaryDirectory(dir=Path.cwd())
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / 'settings.json'
        self.c = Library(FrameProvider(), settings_path=self.path)
        self.addCleanup(self.c.shutdown)

    def start(self, *providers):
        c = self.c
        c._results.groups['test'] = list(providers)
        c.selectFilm('test')
        c.playEpisode(1)
        c.playback_event('ready', 1200)
        c.playback_event('position', 155)
        return c

    @patch.object(Playback, 'start')
    def test_missing_episode_and_failed_switch_preserve_original(self, _):
        c = self.start(film('a'), film('b', (1, 3)), film('c'))
        original = c.player
        c.switchSource(1)
        self.assertIs(c.player, original)
        self.assertEqual((c.source_index, c.episode_index), (0, 1))
        c.switchSource(2)
        c._candidate[0].events.put(('error', '404'))
        c.poll()
        self.assertIs(c.player, original)
        self.assertFalse(original.stopped.is_set())
        self.assertEqual(c.position, 155)
        self.assertEqual(c.source_index, 0)
        c.switchSource(2)
        candidate = c._candidate[0]
        c.cancelSwitch()
        self.assertTrue(candidate.stopped.is_set())
        self.assertFalse(c.media['switching'])

    @patch.object(Playback, 'start')
    def test_history_roundtrip_search_and_clear(self, _):
        c = self.start(film('a'), film('b'))
        key = c.playing['key']
        c.clearSearch()
        self.assertEqual(len(c.selection['providers']), 2)
        c.closeVideo()
        d = Library(FrameProvider(), settings_path=self.path)
        self.addCleanup(d.shutdown)
        d.playRecent(key)
        self.assertEqual(d.player.start_at, 155)
        self.assertTrue(d.media['hasPrevEpisode'] and d.media['hasNextEpisode'])
        self.assertEqual(len(d.selection['providers']), 2)
        self.assertEqual(d.episode_index, 1)
        self.assertNotEqual(d._cross_episode_key(d.route), d._cross_episode_key(
            EpisodeRoute('x', film('a', year='2020'), 0, 1)))
        d.closeVideo()
        d.clearRecent()
        self.assertFalse(d.history or d.episode_positions or d.recent)

    @patch.object(Playback, 'start')
    def test_seek_stale_completion_and_failure(self, _):
        c = self.start(film('a'))
        c.seek(200)
        c.seek(600)
        c.playback_event('seeked', 200)
        c.playback_event('position', 201)
        self.assertEqual(c.position, 600)
        c.playback_event('seek_failed', (600, 201))
        self.assertEqual(c.position, 201)
        self.assertFalse(c.media['seeking'])

    @patch.object(Playback, 'start')
    def test_skip_and_next_episode(self, _):
        c = self.start(film('a'))
        c.configureSkip(True, 85, 60)
        c.playback_event('position', .2)
        self.assertEqual(c.position, 85)
        c.playback_event('seeked', 85)
        c.playback_event('position', 1141)
        self.assertEqual(c.route.episode_index, 2)

    @patch.object(Playback, 'start')
    def test_fastest_source_and_paused_handoff(self, _):
        c = self.start(film('a'), film('b'), film('c'))
        c.setPlaybackRate(1.5)
        c.set_paused(True)
        for f, speed in zip(c._group, (None, 3, .3)):
            c._samples[source_key(f), c._probe_key] = time.monotonic(), speed
        self.assertEqual(c.selection['providerIds'], [2, 1, 0])
        old = c.player
        c.bestSource()
        new = c._candidate[0]
        self.assertEqual(new.start_at, 155)
        self.assertEqual(new.rate, 1.5)
        new.events.put(('ready', 1200))
        c.poll()
        self.assertIs(c.player, old)
        new.frames.put((bytes(12), 2, 2, 6))
        c.poll()
        self.assertTrue(old.stopped.is_set())
        self.assertIs(c.player, new)
        self.assertEqual(c.state, 'paused')
        self.assertEqual(c.route.film.source.name, 'c')

    @patch.object(Playback, 'start')
    def test_shortcuts_mini_mode_and_panel(self, _):
        engine, ctrl = create_engine(self.app, self.path.parent / 'window.json')
        w = ctrl.window
        try:
            ctrl.openLink('https://example.com/video.mp4')
            ctrl.playback_event('ready', 1200)
            ctrl.setPlaybackRate(1.25)
            w.requestActivate()
            QTest.qWait(100)
            QTest.keyClick(w, Qt.Key.Key_Right)
            self.assertEqual(ctrl.position, 10)
            QTest.keyPress(w, Qt.Key.Key_Right)
            QTest.qWait(450)
            self.assertEqual(ctrl.media['rate'], 2)
            QTest.keyRelease(w, Qt.Key.Key_Right)
            self.assertEqual(ctrl.media['rate'], 1.25)
            self.assertEqual(ctrl.position, 10)
            QTest.keyClick(w, Qt.Key.Key_I, Qt.KeyboardModifier.ControlModifier)
            QTest.qWait(350)
            self.assertTrue(w.findChild(QObject, 'playbackPanel').property('opened'))
            QTest.keyClick(w, Qt.Key.Key_Escape)
            QTest.qWait(200)
            w.toggleMiniMode()
            self.assertTrue(w.property('miniMode'))
            self.assertTrue(w.flags() & Qt.WindowType.WindowStaysOnTopHint)
            w.toggleMiniMode()
            self.assertFalse(w.property('miniMode'))
        finally:
            ctrl.closeVideo()
            ctrl.shutdown()
            w.close()
            self.app.aboutToQuit.disconnect(ctrl.shutdown)

    @patch.object(Playback, 'start')
    def test_clear_during_playback_does_not_restore_history_on_close(self, _):
        c = self.start(film('a'))
        c.clearRecent()
        c.closeVideo()
        self.assertFalse(c.history or c.episode_positions or c.recent)

    @patch.object(Playback, 'start')
    def test_line_switch_strict_match(self, _):
        from dataclasses import replace
        a = film('a')
        c = self.start(replace(a, lines=a.lines + (('missing', (('第3集', 'https://example.com/x.mp4'),)),)))
        c.switchLine(1)
        self.assertFalse(c.media['switching'])
        self.assertEqual(c.line_index, 0)
        self.assertEqual(c.episode_index, 1)

    def test_video_preview_and_network_failover(self):
        root = self.path.parent
        path = root / 'video.mp4'
        with av.open(str(path), 'w', options={'movflags': 'faststart'}) as mux:
            stream = mux.add_stream('libx264', rate=12)
            stream.width = stream.height = 64
            stream.pix_fmt = 'yuv420p'
            for _ in range(120):
                for packet in stream.encode(av.VideoFrame(64, 64, 'yuv420p')):
                    mux.mux(packet)
            for packet in stream.encode(None):
                mux.mux(packet)
        self.assertEqual(thumbnail(str(path), True, '', 3)[1:3], (240, 136))

        class Handler(SimpleHTTPRequestHandler):
            def log_message(self, *args):
                pass

        server = ThreadingHTTPServer(('127.0.0.1', 0), partial(Handler, directory=str(root)))
        Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        url = f'http://127.0.0.1:{server.server_port}/video.mp4'
        c = self.c
        c._results.groups['test'] = [film('a', url=url), film('b', url=url+'?b'), film('c', url=url+'missing')]
        c.selectFilm('test')
        c.playEpisode(1)

        def wait(check):
            end = time.monotonic() + 6
            while not check() and time.monotonic() < end:
                c.poll()
                time.sleep(.015)
            self.assertTrue(check(), (c.state, c.playback_message))

        wait(lambda: c.frameUrl and c.position > .1)
        c.set_paused(True)
        c.switchSource(2)
        wait(lambda: not c.media['switching'])
        self.assertEqual(c.route.film.source.name, 'a')
        c.switchSource(1)
        wait(lambda: not c.media['switching'])
        self.assertEqual(c.route.film.source.name, 'b')
        self.assertEqual(c.state, 'paused')
        c.previewAt(2)
        wait(lambda: c.thumbnailUrl)
        wait(lambda: len(c._samples) == 3)
        self.assertGreater(c.player.bytes_read, 0)
        c.closeVideo()
        self.assertFalse(c.thumbnailUrl)

