import os
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Event
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

import av

from app import subtitle_model_path
from playback import Playback, build_tempo_filter
from subtitle_models import (
    HF_MIRROR_ENDPOINT, HF_OFFICIAL_ENDPOINT, ModelFile, SubtitleError, SubtitleRuntime,
    download_from_endpoints, model_download_endpoints, model_download_url,
)
from subtitles import (
    CaptionBlock, SubtitleSession, align_cues, cache_key, export_srt, parse_subtitle_file,
    read_block, save_block,
)


class SubtitleDeviceTests(unittest.TestCase):
    def setUp(self):
        self.runtime = SubtitleRuntime(Path('unused'))
        self.backend = SimpleNamespace(get_cuda_device_count=Mock(return_value=1),
                                       get_supported_compute_types=Mock(return_value={'int8_float16', 'float16'}))
        self.runtime.dependencies = Mock(return_value=(self.backend, None, None))
        self.runtime.check_cuda_libraries = Mock()

    def test_auto_and_explicit_cuda_use_compatible_gpu(self):
        self.assertEqual(self.runtime.choose_device('auto'), 'cuda')
        self.assertEqual(self.runtime.choose_device('cuda'), 'cuda')
        self.backend.get_supported_compute_types.assert_called_with('cuda', 0)
        self.runtime.check_cuda_libraries.assert_called()

    def test_cpu_does_not_probe_gpu(self):
        self.assertEqual(self.runtime.choose_device('cpu'), 'cpu')
        self.backend.get_cuda_device_count.assert_not_called()

    def test_missing_cuda_runtime_falls_back_only_in_auto_mode(self):
        self.runtime.check_cuda_libraries.side_effect = OSError('cuDNN is unavailable')
        self.assertEqual(self.runtime.choose_device('auto'), 'cpu')
        with self.assertRaisesRegex(SubtitleError, 'CUDA'):
            self.runtime.choose_device('cuda')

    def test_inference_failure_retries_same_audio_on_cpu_in_auto_mode(self):
        self.runtime.ensure_models = Mock()
        expected = [(0, 1, '这是一条字幕')]
        self.runtime.generate = Mock(side_effect=[RuntimeError('CUDA out of memory'), expected])
        session = SubtitleSession(self.runtime, Path('unused'), 'unused', True, '', 0, 'auto', 'ja', Mock())
        audio = object()
        self.assertEqual(session.recognize(audio), expected)
        self.assertEqual([call.args[2] for call in self.runtime.generate.call_args_list], ['cuda', 'cpu'])
        self.assertTrue(all(call.args[0] is audio for call in self.runtime.generate.call_args_list))

    def test_explicit_cuda_does_not_silently_run_on_cpu(self):
        self.runtime.ensure_models = Mock()
        self.runtime.generate = Mock(side_effect=RuntimeError('CUDA device failed'))
        session = SubtitleSession(self.runtime, Path('unused'), 'unused', True, '', 0, 'cuda', 'ja', Mock())
        with self.assertRaisesRegex(SubtitleError, 'CUDA'):
            session.recognize(object())
        self.assertEqual(self.runtime.generate.call_count, 1)


class CaptionCacheTests(unittest.TestCase):
    def test_context_outside_a_chunk_cannot_move_the_caption_timeline(self):
        rows = [(0, .8, '前一段'), (.9, 2, '跨越片段开头'), (28, 33, '跨越片段结尾')]
        self.assertEqual(align_cues(rows, 29.0, 30, 60), ((30, 31, '跨越片段开头'), (57, 60, '跨越片段结尾')))

    def test_cache_is_specific_to_video_version_and_audio_language(self):
        key = cache_key('https://example.org/release-a', False, 'ABC-123', 'ja')
        self.assertNotEqual(key, cache_key('https://example.org/release-b', False, 'ABC-123', 'ja'))
        self.assertNotEqual(key, cache_key('https://example.org/release-a', False, 'ABC-123', 'en'))

    def test_cache_ignores_a_block_with_timestamps_from_a_different_position(self):
        with TemporaryDirectory(dir=Path.cwd()) as directory:
            path = Path(directory) / 'cache' / '1.json'
            block = CaptionBlock(44, ((32, 35, '一条缓存字幕'),), True)
            save_block(path, block)
            self.assertEqual(read_block(path, 1), block)
            self.assertIsNone(read_block(path, 0))


class SubtitleOptimizationTests(unittest.TestCase):
    def test_model_download_url_respects_hf_endpoint_and_proxy(self):
        with patch.dict(os.environ, {}, clear=False):
            os.environ.pop('HF_ENDPOINT', None)
            with patch('subtitle_models.getproxies', return_value={}):
                self.assertEqual(model_download_endpoints(), (HF_MIRROR_ENDPOINT, HF_OFFICIAL_ENDPOINT))
                self.assertEqual(
                    model_download_url('org/repo', 'rev', 'model.bin'),
                    'https://hf-mirror.com/org/repo/resolve/rev/model.bin',
                )
            with patch('subtitle_models.getproxies', return_value={'https': 'http://127.0.0.1:7890'}):
                self.assertEqual(model_download_endpoints(), (HF_OFFICIAL_ENDPOINT, HF_MIRROR_ENDPOINT))
                self.assertEqual(
                    model_download_url('org/repo', 'rev', 'model.bin'),
                    'https://huggingface.co/org/repo/resolve/rev/model.bin',
                )
        with patch.dict(os.environ, {'HF_ENDPOINT': 'https://custom.mirror/'}, clear=False):
            self.assertEqual(model_download_endpoints(), ('https://custom.mirror',))
            self.assertEqual(
                model_download_url('org/repo', 'rev', 'model.bin'),
                'https://custom.mirror/org/repo/resolve/rev/model.bin',
            )
        with patch.dict(os.environ, {'HF_ENDPOINT': 'not a url'}, clear=False):
            with patch('subtitle_models.getproxies', return_value={}):
                self.assertEqual(
                    model_download_url('org/repo', 'rev', 'model.bin'),
                    'https://hf-mirror.com/org/repo/resolve/rev/model.bin',
                )

    def test_download_from_endpoints_falls_back_on_error(self):
        calls = []

        def fake_download(url, path, file, stopped, progress, attempts=3):
            calls.append((url, attempts))
            if url.startswith(HF_MIRROR_ENDPOINT):
                raise SubtitleError('mirror down')

        with patch('subtitle_models.download_file', side_effect=fake_download):
            used = download_from_endpoints(
                [HF_MIRROR_ENDPOINT, HF_OFFICIAL_ENDPOINT],
                'org/repo', 'rev', Path('unused/model.bin'), ModelFile('model.bin', 10),
                Event(), lambda _: None,
            )
        self.assertEqual(used, HF_OFFICIAL_ENDPOINT)
        self.assertEqual(calls, [
            ('https://hf-mirror.com/org/repo/resolve/rev/model.bin', 2),
            ('https://huggingface.co/org/repo/resolve/rev/model.bin', 3),
        ])

    def test_subtitle_model_path_priority_and_runtime_set_root(self):
        settings = Path('D:/tmp/settings.json')
        with patch.dict(os.environ, {}, clear=False):
            os.environ.pop('FILMLIBRARY_MODELS_DIR', None)
            with patch('app.models_ready', return_value=False):
                self.assertEqual(subtitle_model_path(settings), settings.parent / 'subtitle-models')
                self.assertEqual(subtitle_model_path(settings, 'E:/my-models'), Path('E:/my-models'))
        with patch.dict(os.environ, {'FILMLIBRARY_MODELS_DIR': 'F:/env-models'}, clear=False):
            self.assertEqual(subtitle_model_path(settings, 'E:/my-models'), Path('F:/env-models'))

        runtime = SubtitleRuntime(Path('E:/a'))
        runtime.device = 'cuda'
        runtime.whisper = object()
        runtime.set_root(Path('E:/b'))
        self.assertEqual(runtime.root, Path('E:/b'))
        self.assertEqual(runtime.device, '')
        self.assertIsNone(runtime.whisper)

    def test_generate_handles_cantonese_aliases_and_unsupported_languages(self):
        runtime = SubtitleRuntime(Path('unused'))
        runtime.load = Mock()
        runtime.tokenizer = SimpleNamespace(
            encode=Mock(return_value=['tok']),
            decode=Mock(return_value='译文'),
        )
        runtime.translator = SimpleNamespace(
            translate_batch=Mock(return_value=[SimpleNamespace(hypotheses=[['__zh__', '译文']])]),
        )
        runtime.translator_languages = {'__jv__', '__zh__'}

        runtime.whisper = SimpleNamespace(
            transcribe=Mock(return_value=([SimpleNamespace(start=0.0, end=1.0, text='你好')], SimpleNamespace(language='yue'))),
        )
        self.assertEqual(runtime.generate(b'', '', 'cpu', Event()), [(0.0, 1.0, '你好')])
        runtime.translator.translate_batch.assert_not_called()

        runtime.whisper = SimpleNamespace(
            transcribe=Mock(return_value=([SimpleNamespace(start=0.0, end=1.0, text='halo')], SimpleNamespace(language='jw'))),
        )
        self.assertEqual(runtime.generate(b'', '', 'cpu', Event()), [(0.0, 1.0, '译文')])
        self.assertEqual(runtime.translator.translate_batch.call_args.args[0][0][0], '__jv__')

        runtime.translator.translate_batch.reset_mock()
        runtime.whisper = SimpleNamespace(
            transcribe=Mock(return_value=([SimpleNamespace(start=0.0, end=1.0, text='salve')], SimpleNamespace(language='la'))),
        )
        self.assertEqual(runtime.generate(b'', '', 'cpu', Event()), [(0.0, 1.0, 'salve')])
        runtime.translator.translate_batch.assert_not_called()

    def test_session_covers_blocks_within_processed_range(self):
        session = SubtitleSession(Mock(), Path('unused'), 'unused', True, '', 35, 'auto', 'ja', Mock())
        self.assertTrue(session.covers(1))
        self.assertFalse(session.covers(0))
        self.assertFalse(session.covers(2))
        session.next_index = 3
        self.assertTrue(session.covers(2))
        self.assertTrue(session.covers(3))
        self.assertFalse(session.covers(4))
        session.stopped.set()
        self.assertFalse(session.covers(2))

    def test_show_frame_emits_rgb24_tuple_capped_at_1080p(self):
        player = Playback('unused', local=True)
        player.show_frame(av.VideoFrame(1920, 1080, 'yuv420p'))
        data, width, height, stride = player.frames.get_nowait()
        self.assertEqual((width, height), (1920, 1080))
        self.assertGreaterEqual(stride, width * 3)
        self.assertEqual(len(data), stride * height)

        player.show_frame(av.VideoFrame(3840, 2160, 'yuv420p'))
        _, width, height, _ = player.frames.get_nowait()
        self.assertEqual((width, height), (1920, 1080))

    def test_srt_and_vtt_parse_and_export_roundtrip(self):
        with TemporaryDirectory(dir=Path.cwd()) as directory:
            root = Path(directory)
            vtt = root / 'sample.vtt'
            vtt.write_text('WEBVTT\n\n00:01.500 --> 00:04.250\n<i>第一行字幕</i>\n\n01:02:03.000 --> 01:02:05.500\n第二行\n', encoding='utf-8')
            parsed = parse_subtitle_file(vtt)
            self.assertEqual(parsed, ((1.5, 4.25, '第一行字幕'), (3723.0, 3725.5, '第二行')))

            out_srt = root / 'exported.srt'
            export_srt(parsed, out_srt)
            reparsed = parse_subtitle_file(out_srt)
            self.assertEqual(reparsed, parsed)

    def test_build_tempo_filter_returns_none_at_1x_and_graph_at_other_rates(self):
        self.assertIsNone(build_tempo_filter(1.0))
        flt = build_tempo_filter(1.5)
        self.assertIsNotNone(flt)
        self.assertEqual(len(flt), 2)


if __name__ == '__main__':
    unittest.main()
