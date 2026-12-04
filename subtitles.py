"""Read audio ahead of playback and cache time-aligned Chinese captions."""

from dataclasses import dataclass
import hashlib
import json
import math
from pathlib import Path
import re
from tempfile import NamedTemporaryFile
from threading import Event, Thread

import av

from playback import open_media
from subtitle_models import CUDA_ERROR, Cancelled, SubtitleError, check_cancel


BLOCK_SECONDS = 30
LOOKAHEAD = 60
SAMPLE_RATE = 16000
OVERLAP = SAMPLE_RATE
DEVICE_LABEL = {'cpu': 'CPU', 'cuda': 'CUDA'}


@dataclass(frozen=True)
class CaptionBlock:
    end: float
    cues: tuple
    final: bool


class AudioReader:
    def __init__(self, container, start, stopped):
        import numpy as np

        stream = next(iter(container.streams.audio), None)
        if stream is None:
            raise SubtitleError('这个视频没有可识别的音轨。')
        self.np = np
        self.origin = (container.start_time or 0) / av.time_base
        self.stopped = stopped
        if start > 1:
            try:
                container.seek(int((self.origin + start - 1) * av.time_base), backward=True)
            except (ValueError, av.FFmpegError):
                pass  # A non-seekable stream can still be read sequentially.
        self.frames = self.read_frames(container, stream)
        self.pending = None
        self.tail = None
        self.reached_end = False
        self.decoded_end = 0

    def read_frames(self, container, stream):
        resampler = av.AudioResampler(format='fltp', layout='mono', rate=SAMPLE_RATE)
        cursor = 0
        for packet in container.demux(stream):
            check_cancel(self.stopped)
            for frame in packet.decode():
                for audio in resampler.resample(frame):
                    cursor = round((float(audio.time) - self.origin) * SAMPLE_RATE) if audio.time is not None else cursor
                    yield cursor, audio.to_ndarray()[0]
                    cursor += audio.samples
        for audio in resampler.resample(None):
            yield cursor, audio.to_ndarray()[0]
            cursor += audio.samples

    @staticmethod
    def copy_audio(output, start, frame):
        offset, samples = frame
        left = max(start, offset)
        right = min(start + len(output), offset + len(samples))
        if left < right:
            output[left - start:right - start] = samples[left - offset:right - offset]

    def read(self, block):
        block_start = block * BLOCK_SECONDS * SAMPLE_RATE
        block_end = block_start + BLOCK_SECONDS * SAMPLE_RATE
        start = max(0, block_start - OVERLAP)
        end = block_end + OVERLAP
        output = self.np.zeros(end - start, dtype=self.np.float32)
        if self.tail is not None:
            self.copy_audio(output, start, self.tail)
        while not self.reached_end:
            check_cancel(self.stopped)
            if self.pending is None:
                self.pending = next(self.frames, None)
            if self.pending is None:
                self.reached_end = True
                break
            offset, samples = self.pending
            if offset >= end:
                break
            frame_end = offset + len(samples)
            self.decoded_end = max(self.decoded_end, frame_end)
            self.copy_audio(output, start, self.pending)
            if frame_end >= end:
                break
            self.pending = None
        self.tail = (end - OVERLAP * 2, output[-OVERLAP * 2:])
        final = self.reached_end and self.decoded_end <= block_end
        available = min(end, self.decoded_end) if self.reached_end else end
        return start / SAMPLE_RATE, output[:max(0, available - start)], min(block_end, available) / SAMPLE_RATE, final


def cache_key(address, local, media_key, language):
    stamp = ''
    if local:
        stat = Path(address).stat()
        stamp = f'{stat.st_size}:{stat.st_mtime_ns}'
    data = json.dumps(('whisper-small+m2m100:v1', address, media_key, language, stamp), ensure_ascii=False)
    return hashlib.sha256(data.encode()).hexdigest()


def read_block(path, index):
    try:
        if path.stat().st_size > 256_000:
            return None
        data = json.loads(path.read_text(encoding='utf-8'))
        end, cues, final = data['end'], data['cues'], data['final']
        start = index * BLOCK_SECONDS
        if not isinstance(final, bool) or not start <= end <= start + BLOCK_SECONDS:
            return None
        if any(not (start <= left < right <= end and isinstance(text, str)) for left, right, text in cues):
            return None
        return CaptionBlock(end, tuple(tuple(cue) for cue in cues), final)
    except (OSError, ValueError, KeyError, TypeError):
        return None


def save_block(path, block):
    temporary = None
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        with NamedTemporaryFile(mode='w', encoding='utf-8', suffix='.part', dir=path.parent, delete=False) as stream:
            temporary = Path(stream.name)
            json.dump({'end': block.end, 'cues': block.cues, 'final': block.final}, stream, ensure_ascii=False)
        temporary.replace(path)
    except OSError:
        pass  # Captions can still be displayed when the cache directory is read-only.
    finally:
        if temporary:
            temporary.unlink(missing_ok=True)


def align_cues(rows, offset, start, end):
    result = []
    for left, right, text in rows:
        left = max(start, offset + left)
        right = min(end, offset + right)
        if left < right and text:
            result.append((left, right, text))
    return tuple(result)


TIMECODE_RE = re.compile(
    r'(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})'
)
TAG_RE = re.compile(r'<[^>]+>')


def _parse_time(hours, minutes, seconds, millis):
    h = int(hours) if hours else 0
    ms = int(millis.ljust(3, '0')[:3])
    return h * 3600 + int(minutes) * 60 + int(seconds) + ms / 1000.0


def parse_subtitle_file(path):
    file_path = Path(path)
    if file_path.stat().st_size > 4_000_000:
        raise ValueError('字幕文件超过 4 MB 限制。')
    raw = file_path.read_bytes()
    text = None
    for encoding in ('utf-8-sig', 'gb18030', 'utf-16'):
        try:
            text = raw.decode(encoding)
            break
        except UnicodeError:
            continue
    if text is None:
        text = raw.decode('utf-8', errors='replace')
    cues = []
    for block in re.split(r'\r?\n\s*\r?\n', text.strip()):
        lines = [line.strip() for line in block.splitlines() if line.strip()]
        if not lines:
            continue
        match = None
        start_line = 0
        for idx, line in enumerate(lines):
            found = TIMECODE_RE.search(line)
            if found:
                match = found
                start_line = idx + 1
                break
        if not match or start_line >= len(lines):
            continue
        left = _parse_time(*match.groups()[:4])
        right = _parse_time(*match.groups()[4:])
        body = '\n'.join(TAG_RE.sub('', line).strip() for line in lines[start_line:])
        body = body.strip()
        if left < right and body:
            cues.append((left, right, body))
    if not cues:
        raise ValueError('未在文件中解析到有效字幕条目（支持 .srt / .vtt）。')
    cues.sort(key=lambda item: item[0])
    return tuple(cues)


def _format_srt_time(seconds):
    total_ms = max(0, round(seconds * 1000))
    hours, rem = divmod(total_ms, 3_600_000)
    minutes, rem = divmod(rem, 60_000)
    secs, ms = divmod(rem, 1000)
    return f'{hours:02d}:{minutes:02d}:{secs:02d},{ms:03d}'


def export_srt(cues, path):
    if not cues:
        raise ValueError('当前没有可导出的字幕内容。')
    lines = []
    for index, (start, end, text) in enumerate(sorted(cues, key=lambda item: item[0]), 1):
        lines.append(f'{index}\n{_format_srt_time(start)} --> {_format_srt_time(end)}\n{text}\n')
    target = Path(path)
    temporary = None
    try:
        target.parent.mkdir(parents=True, exist_ok=True)
        with NamedTemporaryFile(mode='w', encoding='utf-8', suffix='.part', dir=target.parent, delete=False) as stream:
            temporary = Path(stream.name)
            stream.write('\n'.join(lines))
        temporary.replace(target)
    finally:
        if temporary:
            temporary.unlink(missing_ok=True)


class SubtitleSession:
    def __init__(self, runtime, cache, address, local, key, position, mode, language, post, referer=''):
        self.runtime = runtime
        self.cache = cache
        self.address = address
        self.local = local
        self.referer = referer
        self.key = key
        self.position = position
        self.start_index = max(0, math.floor(position / BLOCK_SECONDS))
        self.next_index = self.start_index
        self.mode = mode
        self.language = language
        self.post = post
        self.stopped = Event()
        self.device = ''
        self.download_percent = -1
        self.thread = Thread(target=self.run, name='film-subtitles', daemon=True)

    def covers(self, index):
        return not self.stopped.is_set() and self.start_index <= index <= self.next_index

    def send(self, event, value=None):
        if not self.stopped.is_set():
            self.post(self, event, value)

    def model_progress(self, fraction):
        percent = min(100, int(fraction * 100))
        if percent != self.download_percent:
            self.download_percent = percent
            self.send('status', f'正在下载字幕模型 · {percent}%')

    def recognize(self, audio):
        if not self.device:
            self.send('status', '正在准备本地字幕模型…')
            self.device = self.runtime.choose_device(self.mode)
            self.runtime.ensure_models(self.stopped, self.model_progress)
        self.send('status', f'{DEVICE_LABEL[self.device]} 正在生成字幕…')
        try:
            return self.runtime.generate(audio, self.language, self.device, self.stopped)
        except (OSError, RuntimeError, ValueError) as error:
            if self.device != 'cuda':
                raise SubtitleError('本地字幕推理失败。请检查模型文件是否完整。') from error
            if self.mode != 'auto':
                raise SubtitleError(CUDA_ERROR) from error
            self.device = 'cpu'
            self.send('status', 'CUDA 启动失败，正在用 CPU 继续生成…')
            try:
                return self.runtime.generate(audio, self.language, self.device, self.stopped)
            except (OSError, RuntimeError, ValueError) as cpu_error:
                raise SubtitleError('CPU 字幕推理也未完成。请检查模型文件是否完整。') from cpu_error

    def run(self):
        container = audio = None
        try:
            fingerprint = cache_key(self.address, self.local, self.key, self.language)
            index = self.start_index
            while not self.stopped.is_set():
                self.next_index = index
                start = index * BLOCK_SECONDS
                while start >= self.position + LOOKAHEAD:
                    if self.stopped.wait(.2):
                        return
                path = self.cache / fingerprint / f'{index}.json'
                block = read_block(path, index)
                if block is None:
                    if container is None:
                        self.send('status', '正在读取当前视频的音轨…')
                        container = open_media(self.address, self.local, self.referer)
                        audio = AudioReader(container, start, self.stopped)
                    offset, samples, end, final = audio.read(index)
                    if end <= start:
                        if not index:
                            raise SubtitleError('当前音轨为空。')
                        self.send('end')
                        return
                    rows = self.recognize(samples) if len(samples) and audio.np.max(audio.np.abs(samples)) > .002 else ()
                    block = CaptionBlock(end, align_cues(rows, offset, start, end), final)
                    check_cancel(self.stopped)
                    save_block(path, block)
                    device = DEVICE_LABEL.get(self.device, '')
                else:
                    device = '缓存'
                self.send('block', (index, block, device))
                if block.final:
                    self.send('end')
                    return
                index += 1
                self.next_index = index
        except Cancelled:
            pass
        except SubtitleError as error:
            self.send('error', str(error))
        except (OSError, av.FFmpegError, ValueError):
            self.send('error', '无法读取字幕模型或当前音轨。可尝试其他线路后重试。')
        except Exception:
            self.send('error', '本地字幕生成遇到错误。可切换到 CPU 后重试。')
        finally:
            if container is not None:
                container.close()
