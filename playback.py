"""Decode video with FFmpeg and play PCM through the Windows audio API."""

from collections import deque
import ctypes as c
from ctypes import wintypes as w
from pathlib import Path
from queue import Empty, Full, Queue, SimpleQueue
from threading import Event, Thread
import time
from urllib.parse import quote, urlsplit, urlunsplit
from urllib.request import getproxies, proxy_bypass

from hls_relay import HlsRelay, is_surrit
from web_playback import USER_AGENT

import av


class MediaHandle:
    def __init__(self, container, relay=None):
        self._container = container
        self._relay = relay

    def __getattr__(self, name):
        return getattr(self._container, name)

    def __enter__(self):
        return self

    def __exit__(self, *args):
        self.close()

    def close(self):
        try:
            self._container.close()
        finally:
            if self._relay:
                self._relay.close()
                self._relay = None


def _safe_media_url(address):
    if address.isascii():
        return address
    parts = urlsplit(address)
    return urlunsplit((
        parts.scheme,
        parts.netloc,
        quote(parts.path, safe="/%:@!$&'()*+,;=-._~"),
        quote(parts.query, safe="=%&/:@!$'()*+,;-._~?"),
        parts.fragment,
    ))


def open_media(address, local, referer=''):
    relay = None
    protocols = 'file,crypto,data' if local else 'http,https,httpproxy,tcp,tls,crypto'
    address = str(Path(address).resolve()) if local else _safe_media_url(address)
    options = {'protocol_whitelist': protocols}
    if not local and referer and is_surrit(address) and urlsplit(address).path.lower().endswith('.m3u8'):
        relay = HlsRelay(referer)
        address = relay.link(address)
        options.update(allowed_extensions='ALL', extension_picky='0', http_proxy='')
    elif not local:
        options['user_agent'] = USER_AGENT
        if referer:
            page = urlsplit(referer)
            options.update(referer=referer, headers=f'Origin: {page.scheme}://{page.netloc}\r\n')
        media_url = urlsplit(address)
        if media_url.hostname not in ('127.0.0.1', 'localhost', '::1'):
            proxy = getproxies().get(media_url.scheme)
            if proxy and not proxy_bypass(media_url.netloc):
                options['http_proxy'] = proxy
    try:
        container = av.open(address, timeout=(15.0, 8.0), options=options)
    except Exception:
        if relay:
            relay.close()
        raise
    return MediaHandle(container, relay)


class WaveFormat(c.Structure):
    _pack_ = 1
    _fields_ = [('tag', w.WORD), ('channels', w.WORD), ('rate', w.DWORD),
                ('byte_rate', w.DWORD), ('block_align', w.WORD), ('bits', w.WORD), ('extra', w.WORD)]


class WaveHeader(c.Structure):
    _fields_ = [('data', c.c_void_p), ('length', w.DWORD), ('recorded', w.DWORD),
                ('user', c.c_size_t), ('flags', w.DWORD), ('loops', w.DWORD),
                ('next', c.c_void_p), ('reserved', c.c_size_t)]


class AudioOutput:
    def __init__(self, volume):
        self.api = c.WinDLL('winmm')
        self.handle = c.c_void_p()
        self.buffers = deque()
        spec = WaveFormat(1, 2, 48000, 192000, 4, 16, 0)
        status = self.api.waveOutOpen(c.byref(self.handle), w.UINT(0xFFFFFFFF), c.byref(spec), 0, 0, 0)
        if status:
            raise OSError(f'Windows 音频设备错误 {status}')
        self.pause()
        self.volume(volume)

    def volume(self, value):
        level = int(max(0, min(100, value)) * 65535 / 100)
        self.api.waveOutSetVolume(self.handle, w.DWORD(level | (level << 16)))

    def pause(self):
        self.api.waveOutPause(self.handle)

    def resume(self):
        self.api.waveOutRestart(self.handle)

    def clean(self):
        while self.buffers and self.buffers[0][0].flags & 1:  # WHDR_DONE
            header, _ = self.buffers.popleft()
            self.api.waveOutUnprepareHeader(self.handle, c.byref(header), c.sizeof(header))

    def write(self, data):
        if not data:
            return
        self.clean()
        buffer = c.create_string_buffer(data)
        header = WaveHeader(c.addressof(buffer), len(data))
        if self.api.waveOutPrepareHeader(self.handle, c.byref(header), c.sizeof(header)):
            raise OSError('无法准备音频缓冲区。')
        if self.api.waveOutWrite(self.handle, c.byref(header), c.sizeof(header)):
            self.api.waveOutUnprepareHeader(self.handle, c.byref(header), c.sizeof(header))
            raise OSError('无法写入 Windows 音频设备。')
        self.buffers.append((header, buffer))

    def reset(self):
        self.api.waveOutReset(self.handle)
        while self.buffers:
            header, _ = self.buffers.popleft()
            self.api.waveOutUnprepareHeader(self.handle, c.byref(header), c.sizeof(header))

    def close(self):
        self.reset()
        self.api.waveOutClose(self.handle)


def build_tempo_filter(rate):
    if abs(rate - 1.0) < 0.01:
        return None
    graph = av.filter.Graph()
    source = graph.add_abuffer(format='s16', sample_rate=48000, layout='stereo')
    tempo = graph.add('atempo', f'{rate:.2f}')
    sink = graph.add('abuffersink')
    source.link_to(tempo)
    tempo.link_to(sink)
    graph.configure()
    return source, sink


class Playback:
    def __init__(self, address, start=0, volume=75, local=False, referer='', rate=1.0):
        self.address = address
        self.start_at = start
        self.volume = volume
        self.local = local
        self.referer = referer
        self.rate = max(0.5, min(2.0, float(rate)))
        self.events = SimpleQueue()
        self.frames = Queue(maxsize=1)
        self.commands = SimpleQueue()
        self.stopped = Event()
        self.address_expired = False
        self.thread = Thread(target=self.run, name='film-playback', daemon=True)

    def start(self):
        self.thread.start()

    def stop(self):
        self.stopped.set()

    def run(self):
        audio = None
        try:
            with open_media(self.address, self.local, self.referer) as media:
                if self.stopped.is_set():
                    return
                video = next(iter(media.streams.video), None)
                track = next(iter(media.streams.audio), None)
                if video is None:
                    raise ValueError('地址没有可解码的视频轨道。')
                if track is not None:
                    try:
                        audio = AudioOutput(self.volume)
                    except OSError:
                        self.events.put(('warning', 'Windows 音频设备无法打开，正在静音播放。'))
                self.decode(media, video, track if audio else None, audio)
        except av.HTTPNotFoundError:
            self.address_expired = True
            self.report_error('播放地址已失效（HTTP 404）。可以切换线路。')
        except av.HTTPForbiddenError:
            self.report_error('上游拒绝了本次播放请求（HTTP 403）。可以切换线路。')
        except (TimeoutError, av.ExitError):
            self.report_error('等待视频响应超时。可以重试或切换线路。')
        except (OSError, av.FFmpegError):
            self.report_error('无法打开或读取视频。请检查地址，或切换线路。')
        except ModuleNotFoundError as error:
            self.report_error(f'播放器缺少组件 {error.name or "（名称未知）"}。请使用完整版本。')
        except ValueError as error:
            self.report_error(str(error))
        except Exception as error:
            self.report_error(f'播放器遇到错误（{type(error).__name__}）。')
        finally:
            if audio:
                audio.close()

    def report_error(self, message):
        if not self.stopped.is_set():
            self.events.put(('error', message))

    def decode(self, media, video, track, audio):
        streams = (video, track) if track else (video,)
        origin = (media.start_time or 0) / av.time_base
        duration = max(0, (media.duration or 0) / av.time_base)
        rate = self.rate
        position = 0.0
        clock_base_pos = 0.0
        clock_base_time = None
        clock_starts = 0.0
        paused = False
        requested_pause = False
        waiting_for_seek_frame = False
        audio_started = False
        end_of_input = False
        last_notice = -1.0
        last_video = None
        last_media = 0.0
        cutoff = 0.0
        inbox = deque()
        pictures = deque()
        packets = media.demux(*streams)
        resampler = av.AudioResampler(format='s16', layout='stereo', rate=48000) if audio else None
        tempo = build_tempo_filter(rate) if audio else None
        self.events.put(('ready', duration))
        if duration and 0 < self.start_at < duration - 1:
            self.commands.put(('seek', self.start_at))

        while not self.stopped.is_set():
            now = time.monotonic()
            if clock_base_time is not None and not paused:
                position = max(position, clock_base_pos + (now - clock_base_time) * rate)
            seek = None
            while True:
                try:
                    command, value = self.commands.get_nowait()
                except Empty:
                    break
                if command == 'pause':
                    requested_pause = value
                    if not waiting_for_seek_frame and paused != value:
                        paused = value
                        if not paused and clock_base_time is not None:
                            clock_starts = now + (0 if audio_started else 0.15)
                            clock_base_pos = position
                            clock_base_time = clock_starts
                        if audio and paused:
                            audio.pause()
                        elif audio and audio_started:
                            audio.resume()
                elif command == 'seek' and duration:
                    seek = max(0, min(duration - 0.05, value))
                elif command == 'volume' and audio:
                    audio.volume(value)
                elif command == 'rate':
                    new_rate = max(0.5, min(2.0, float(value)))
                    if abs(new_rate - rate) >= 0.01:
                        rate = new_rate
                        if clock_base_time is not None and not paused:
                            clock_base_pos = position
                            clock_base_time = now
                        if audio:
                            audio.reset()
                            if paused or not audio_started:
                                audio.pause()
                            tempo = build_tempo_filter(rate)

            if seek is not None:
                try:
                    media.seek(int((seek + origin) * av.time_base), backward=True)
                except (ValueError, av.FFmpegError):
                    self.events.put(('warning', '这条线路暂不支持拖动进度。'))
                else:
                    packets = media.demux(*streams)
                    inbox.clear()
                    pictures.clear()
                    if audio:
                        audio.reset()
                        audio.pause()
                        resampler = av.AudioResampler(format='s16', layout='stereo', rate=48000)
                        tempo = build_tempo_filter(rate)
                    clock_base_time = None
                    audio_started = False
                    end_of_input = False
                    # Prime one frame at the new position before starting the clock again.
                    waiting_for_seek_frame = True
                    paused = True
                    position = seek
                    cutoff = seek
                    last_media = seek
                    last_video = None
                    last_notice = -1.0
                    self.events.put(('seeked', seek))

            if audio and clock_base_time is not None and not audio_started and not paused and now >= clock_starts:
                audio.resume()
                audio_started = True

            current = None
            while pictures and pictures[0][0] <= position + 0.018 * max(1.0, rate):
                _, current = pictures.popleft()
            if current is not None:
                last_video = current
                self.show_frame(current)
                if waiting_for_seek_frame:
                    waiting_for_seek_frame = False
                    paused = requested_pause
                    if not paused:
                        clock_starts = now + 0.15
                        clock_base_pos = position
                        clock_base_time = clock_starts
            if now - last_notice >= 0.08:
                self.events.put(('position', min(position, duration) if duration else position))
                last_notice = now

            if paused and last_video is not None:
                self.stopped.wait(0.02)
                continue
            if not inbox and not end_of_input:
                try:
                    packet = next(packets)
                except StopIteration:
                    end_of_input = True
                else:
                    inbox.extend(packet.decode())
                    continue
            if end_of_input and not inbox:
                if last_video is None and not pictures:
                    raise ValueError('未取得可播放的视频帧。')
                if audio:
                    audio.clean()
                if not pictures and position >= last_media and (not audio or not audio.buffers):
                    self.events.put(('ended', min(position, duration) if duration else position))
                    return
                self.stopped.wait(0.01)
                continue

            frame = inbox[0]
            timestamp = max(0, float(frame.time) - origin) if frame.time is not None else position
            if timestamp + 0.035 < cutoff:
                inbox.popleft()
                continue
            if clock_base_time is None:
                position = max(position, timestamp)
                clock_starts = now + 0.15
                clock_base_pos = position
                clock_base_time = clock_starts
            if not paused and timestamp > position + 0.35 * max(1.0, rate):
                self.stopped.wait(0.01)
                continue
            inbox.popleft()
            last_media = max(last_media, timestamp)
            if isinstance(frame, av.VideoFrame):
                if paused and last_video is None:
                    position = max(position, timestamp)
                pictures.append((timestamp, frame))
            elif audio:
                for samples in resampler.resample(frame):
                    if tempo is None:
                        audio.write(bytes(samples.planes[0])[:samples.samples * 4])
                    else:
                        samples.sample_rate = 48000
                        tempo[0].push(samples)
                        while True:
                            try:
                                filtered = tempo[1].pull()
                            except (av.error.BlockingIOError, av.error.EOFError):
                                break
                            audio.write(bytes(filtered.planes[0])[:filtered.samples * 4])

    def show_frame(self, frame):
        scale = min(1, 1920 / frame.width, 1080 / frame.height)
        width = max(1, round(frame.width * scale)) if scale < 1 else frame.width
        height = max(1, round(frame.height * scale)) if scale < 1 else frame.height
        rgb = frame.reformat(width=width, height=height, format='rgb24')
        plane = rgb.planes[0]
        image = (bytes(plane), rgb.width, rgb.height, plane.line_size)
        try:
            self.frames.put_nowait(image)
        except Full:
            try:
                self.frames.get_nowait()
            except Empty:
                pass
            self.frames.put_nowait(image)
