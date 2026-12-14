"""Shared media helpers and playback worker with libmpv and legacy PyAV engines."""

from collections import deque
import ctypes as c
from ctypes import wintypes as w
from fractions import Fraction
from pathlib import Path
from queue import Empty, Full, Queue, SimpleQueue
from threading import Event, Thread
import time
import os
from urllib.parse import quote, urlsplit, urlunsplit
from urllib.request import getproxies, proxy_bypass

from hls_relay import HlsRelay, is_surrit
from web_playback import USER_AGENT

import av

try:
    from av.codec.hwaccel import HWAccel, hwdevices_available
    _AVAILABLE_HW = frozenset(hwdevices_available())
except Exception:
    HWAccel = None
    _AVAILABLE_HW = frozenset()


HDR_TRC_VALUES = frozenset({16, 18})  # AVCOL_TRC_SMPTE2084 (HDR10 PQ), AVCOL_TRC_ARIB_STD_B67 (HLG)
OPEN_TIMEOUT = 20.0
# HLS seeks on slow CDNs (1-2s segments, 2-4s per request, ad discontinuities) routinely need 10-30s before the
# first packet arrives; a short read timeout makes FFmpeg silently end the stream and playback fails.
NETWORK_READ_TIMEOUT = 45.0
MAX_RECONNECTS = 3


class StreamInterrupted(Exception):
    """The network stream ended before its known duration; playback should reconnect at `position`."""

    def __init__(self, position):
        super().__init__(position)
        self.position = position


class HardwareDecodeFallback(Exception):
    """Hardware decoder failed to produce any video frames; retry with software decoding."""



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


def _preferred_hwaccel():
    if HWAccel is None:
        return None
    for dev in ('d3d11va', 'd3d12va', 'dxva2', 'cuda'):
        if dev in _AVAILABLE_HW:
            try:
                return HWAccel(device_type=dev, allow_software_fallback=True)
            except Exception:
                continue
    return None


def open_media(address, local, referer='', hwaccel=False, timeout=None):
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
    hw = _preferred_hwaccel() if hwaccel else None
    timeout = timeout or (OPEN_TIMEOUT, NETWORK_READ_TIMEOUT)
    try:
        if hw is not None:
            try:
                container = av.open(address, timeout=timeout, options=options, hwaccel=hw)
            except Exception:
                container = av.open(address, timeout=timeout, options=options)
        else:
            container = av.open(address, timeout=timeout, options=options)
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
        self._last_volume = max(0, min(100, int(volume)))
        self._paused = True
        self._open_device()

    def _open_device(self):
        spec = WaveFormat(1, 2, 48000, 192000, 4, 16, 0)
        status = self.api.waveOutOpen(c.byref(self.handle), w.UINT(0xFFFFFFFF), c.byref(spec), 0, 0, 0)
        if status:
            raise OSError(f'Windows 音频设备错误 {status}')
        self.api.waveOutPause(self.handle)
        self._paused = True
        self.volume(self._last_volume)

    def _reopen_on_hotplug(self):
        try:
            self.reset()
            self.api.waveOutClose(self.handle)
        except Exception:
            pass
        self.handle = c.c_void_p()
        self._open_device()
        if not self._paused:
            self.api.waveOutRestart(self.handle)

    def volume(self, value):
        self._last_volume = max(0, min(100, int(value)))
        level = int(self._last_volume * 65535 / 100)
        self.api.waveOutSetVolume(self.handle, w.DWORD(level | (level << 16)))

    def pause(self):
        self._paused = True
        self.api.waveOutPause(self.handle)

    def resume(self):
        self._paused = False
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
            self._reopen_on_hotplug()
            if self.api.waveOutPrepareHeader(self.handle, c.byref(header), c.sizeof(header)):
                raise OSError('无法准备音频缓冲区。')
        if self.api.waveOutWrite(self.handle, c.byref(header), c.sizeof(header)):
            self.api.waveOutUnprepareHeader(self.handle, c.byref(header), c.sizeof(header))
            self._reopen_on_hotplug()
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


class FilterPipe(tuple):
    """2-tuple (source, sink) that retains a strong reference to its owning av.filter.Graph."""
    def __new__(cls, graph, source, sink):
        obj = super().__new__(cls, (source, sink))
        obj._graph = graph
        return obj


def build_tempo_filter(rate, boost=1.0):
    need_tempo = abs(rate - 1.0) >= 0.01
    need_boost = abs(boost - 1.0) >= 0.02
    if not need_tempo and not need_boost:
        return None
    graph = av.filter.Graph()
    source = graph.add_abuffer(format='s16', sample_rate=48000, layout='stereo')
    prev = source
    if need_tempo:
        tempo = graph.add('atempo', f'{rate:.2f}')
        prev.link_to(tempo)
        prev = tempo
    if need_boost:
        vol = graph.add('volume', f'{boost:.2f}')
        prev.link_to(vol)
        prev = vol
    sink = graph.add('abuffersink')
    prev.link_to(sink)
    graph.configure()
    return FilterPipe(graph, source, sink)


def _build_hdr_tonemap_graph(frame, out_w, out_h):
    graph = av.filter.Graph()
    src = graph.add_buffer(template=frame, time_base=frame.time_base or Fraction(1, 1000))
    scale = graph.add('scale', f'{out_w}:{out_h}')
    fmt_float = graph.add('format', 'gbrpf32le')
    tonemap = graph.add('tonemap', 'tonemap=hable:desat=0')
    fmt_rgb = graph.add('format', 'rgb24')
    sink = graph.add('buffersink')
    src.link_to(scale)
    scale.link_to(fmt_float)
    fmt_float.link_to(tonemap)
    tonemap.link_to(fmt_rgb)
    fmt_rgb.link_to(sink)
    graph.configure()
    return FilterPipe(graph, src, sink)


def _describe_audio_stream(stream, idx):
    meta = stream.metadata or {}
    lang = (meta.get('language') or '').strip()
    title = (meta.get('title') or '').strip()
    codec = getattr(stream.codec_context, 'name', '') or ''
    channels = getattr(stream.codec_context, 'channels', 0) or 0
    ch_label = f'{channels}ch' if channels else ''
    parts = [p for p in (title, lang.upper() if lang and lang.lower() != 'und' else '', codec.upper(), ch_label) if p]
    return f'音轨 {idx + 1}' + (f' · {" / ".join(parts)}' if parts else '')


class Playback:
    def __init__(self, address, start=0, volume=75, local=False, referer='', rate=1.0, hwaccel=True):
        self.address = address
        self.start_at = start
        self.volume = max(0, min(200, int(volume)))
        self.local = local
        self.referer = referer
        self.rate = max(0.5, min(3.0, float(rate)))
        self.use_hwaccel = bool(hwaccel)
        self.events = SimpleQueue()
        self.frames = Queue(maxsize=1)
        self.commands = SimpleQueue()
        self.stopped = Event()
        self.address_expired = False
        self.requested_pause = False
        self.engine = 'PyAV' if os.environ.get('VESPER_ENGINE') == 'pyav' else 'libmpv'
        self.mpv_version = ''
        self.frame_notify = None
        self.cache_speed = -1
        self.bytes_read = 0
        self.retries = 0
        self.frames_since_open = 0
        self.audio_index = 0
        self.duration = 0.0
        self._tonemap_key = None
        self._tonemap_graph = None
        self.thread = Thread(target=self.run, name='film-playback', daemon=True)

    def start(self):
        self.thread.start()

    def stop(self):
        self.frame_notify = None
        self.stopped.set()

    def _boost_gain(self, vol):
        return max(1.0, min(2.0, float(vol) / 100.0))

    def run(self):
        if self.engine == 'PyAV':
            return self.run_legacy()
        try:
            from mpv_backend import MpvSession
            MpvSession(self).run()
        except OSError:
            self.report_error('无法加载 libmpv，请检查播放器安装文件。')
        except RuntimeError as error:
            self.report_error(str(error))
        except Exception as error:
            self.report_error(f'libmpv 播放失败（{type(error).__name__}）。')

    def run_legacy(self):
        audio = None
        resume = False
        audio_pref = 0
        reconnects = 0
        hw_tried_fallback = False
        try:
            while True:
                try:
                    with open_media(self.address, self.local, self.referer, hwaccel=self.use_hwaccel) as media:
                        if self.stopped.is_set():
                            return
                        video_streams = list(media.streams.video)
                        audio_streams = list(media.streams.audio)
                        if not video_streams:
                            raise ValueError('地址没有可解码的视频轨道。')
                        video = max(
                            video_streams,
                            key=lambda s: ((s.width or 0) * (s.height or 0), s.bit_rate or 0),
                        )
                        if not getattr(video.codec_context, 'is_hwaccel', False):
                            try:
                                video.codec_context.thread_type = 'AUTO'
                            except Exception:
                                pass
                        audio_idx = min(audio_pref, len(audio_streams) - 1) if audio_streams else -1
                        if audio_streams and audio is None and not resume:
                            try:
                                audio = AudioOutput(min(100, self.volume))
                            except OSError:
                                self.events.put(('warning', 'Windows 音频设备无法打开，正在静音播放。'))
                        if not resume:
                            is_hw = bool(getattr(video.codec_context, 'is_hwaccel', False))
                            self.events.put(('tracks', {
                                'hwaccel': is_hw,
                                'resolution': f'{video.width}×{video.height}' if video.width and video.height else '',
                                'audioTracks': [_describe_audio_stream(s, i) for i, s in enumerate(audio_streams)],
                                'audioIndex': audio_idx if audio else -1,
                            }))
                        self.frames_since_open = 0
                        self.decode(media, video, audio_streams, audio_idx if audio else -1, audio, resume=resume)
                    return
                except HardwareDecodeFallback:
                    if self.stopped.is_set() or hw_tried_fallback or not self.use_hwaccel:
                        raise ValueError('未取得可播放的视频帧。') from None
                    hw_tried_fallback = True
                    self.use_hwaccel = False
                    resume = False
                    continue
                except StreamInterrupted as interruption:
                    if self.stopped.is_set():
                        return
                    reconnects = 0 if self.frames_since_open > 0 else reconnects + 1
                    if reconnects >= MAX_RECONNECTS:
                        if self.duration and interruption.position >= self.duration * 0.97:
                            self.events.put(('ended', interruption.position))
                            return
                        raise TimeoutError from None
                    audio_pref = max(0, self.audio_index)
                    self.start_at = interruption.position
                    resume = True
                    self.events.put(('buffering', True))
                    self.retries += 1
                    self.events.put(('reconnecting', interruption.position))
                    self.stopped.wait(min(4.0, 0.8 * (reconnects + 1)))
                    if self.stopped.is_set():
                        return
        except av.HTTPNotFoundError:
            self.address_expired = not self.local
            self.report_error('播放地址已失效（HTTP 404）。可以切换线路。')
        except av.HTTPForbiddenError:
            self.address_expired = not self.local
            self.report_error('上游拒绝了本次播放请求（HTTP 403）。可以切换线路。')
        except (TimeoutError, av.ExitError):
            self.address_expired = not self.local
            self.report_error('等待视频响应超时。可以重试或切换线路。')
        except (OSError, av.FFmpegError):
            self.address_expired = not self.local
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

    def decode(self, media, video, audio_streams, audio_idx, audio, resume=False):
        self.audio_index = audio_idx
        track = audio_streams[audio_idx] if (audio and 0 <= audio_idx < len(audio_streams)) else None
        streams = (video, track) if track else (video,)
        origin = (media.start_time or 0) / av.time_base
        duration = max(0, (media.duration or 0) / av.time_base)
        self.duration = duration
        rate = self.rate
        vol = self.volume
        boost = self._boost_gain(vol)
        position = 0.0
        buffered_pos = 0.0
        clock_base_pos = 0.0
        clock_base_time = None
        clock_starts = 0.0
        paused = False
        requested_pause = self.requested_pause if resume else False
        waiting_for_seek_frame = False
        audio_started = False
        end_of_input = False
        buffering = False
        last_frame_time = time.monotonic()
        last_notice = -1.0
        last_video = None
        last_media = 0.0
        cutoff = 0.0
        hw_decode_errors = 0
        is_hw_video = bool(getattr(video.codec_context, 'is_hwaccel', False))
        packet_queue = deque()
        inbox = deque()
        pictures = deque()
        packets = media.demux(*streams)
        resampler = av.AudioResampler(format='s16', layout='stereo', rate=48000) if audio else None
        tempo = build_tempo_filter(rate, boost) if audio else None
        if audio:
            audio.reset()
            audio.pause()
        if not resume:
            self.events.put(('ready', duration))
        pending_start = self.start_at if duration and 0 < self.start_at < duration - 1 else None
        if resume and pending_start is None:
            # Reconnected before the first seekable position: just start over from the beginning.
            buffering = True
            self.events.put(('buffering', True))
        network = not self.local

        def premature_end():
            """True when a network stream stopped delivering data well before its advertised duration."""
            reached = max(position, last_media)
            return network and duration > 0 and reached < duration - 5.0

        def pull_packet():
            nonlocal end_of_input, buffered_pos
            if end_of_input:
                return False
            try:
                pkt = next(packets)
                self.bytes_read += pkt.size
            except (StopIteration, av.FFmpegError, OSError, TimeoutError):
                # PyAV ends `demux()` quietly on read timeouts/EOF; network errors may also surface as exceptions.
                end_of_input = True
                if duration:
                    buffered_pos = duration
                return False
            if pkt.dts is None and pkt.pts is None:
                return True
            ts = pkt.pts if pkt.pts is not None else pkt.dts
            if ts is not None and pkt.time_base is not None:
                pkt_sec = max(0.0, float(ts * pkt.time_base) - origin)
                if pkt_sec > buffered_pos:
                    buffered_pos = min(duration, pkt_sec) if duration else pkt_sec
            packet_queue.append(pkt)
            return True

        while not self.stopped.is_set():
            now = time.monotonic()
            if clock_base_time is not None and not paused:
                position = max(position, clock_base_pos + (now - clock_base_time) * rate)
            seek = None
            if pending_start is not None:
                seek, pending_start = pending_start, None
            while True:
                try:
                    command, value = self.commands.get_nowait()
                except Empty:
                    break
                if command == 'pause':
                    requested_pause = value
                    self.requested_pause = bool(value)
                    if not waiting_for_seek_frame and paused != value:
                        paused = value
                        last_frame_time = now
                        if buffering and paused:
                            buffering = False
                            self.events.put(('buffering', False))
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
                elif command == 'volume':
                    vol = max(0, min(200, int(value)))
                    self.volume = vol
                    new_boost = self._boost_gain(vol)
                    if audio:
                        audio.volume(min(100, vol))
                        if abs(new_boost - boost) >= 0.02:
                            boost = new_boost
                            tempo = build_tempo_filter(rate, boost)
                        else:
                            boost = new_boost
                elif command == 'rate':
                    new_rate = max(0.5, min(3.0, float(value)))
                    if abs(new_rate - rate) >= 0.01:
                        rate = new_rate
                        self.rate = rate
                        if clock_base_time is not None and not paused:
                            clock_base_pos = position
                            clock_base_time = now
                        if audio:
                            audio.reset()
                            if paused or not audio_started:
                                audio.pause()
                            tempo = build_tempo_filter(rate, boost)
                elif command == 'audio_track' and audio and audio_streams:
                    new_idx = int(value)
                    if 0 <= new_idx < len(audio_streams) and new_idx != audio_idx:
                        audio_idx = new_idx
                        self.audio_index = audio_idx
                        track = audio_streams[audio_idx]
                        streams = (video, track)
                        self.events.put(('audio_selected', audio_idx))
                        if duration:
                            seek = max(0, min(duration - 0.05, position))

            if seek is not None:
                try:
                    media.seek(int((seek + origin) * av.time_base), backward=True)
                except (ValueError, av.FFmpegError):
                    self.events.put(('seek_failed', (seek, position)))
                else:
                    packets = media.demux(*streams)
                    packet_queue.clear()
                    inbox.clear()
                    pictures.clear()
                    while True:
                        try:
                            self.frames.get_nowait()
                        except Empty:
                            break
                    if audio:
                        audio.reset()
                        audio.pause()
                        resampler = av.AudioResampler(format='s16', layout='stereo', rate=48000)
                        tempo = build_tempo_filter(rate, boost)
                    clock_base_time = None
                    audio_started = False
                    end_of_input = False
                    waiting_for_seek_frame = True
                    paused = True
                    position = seek
                    buffered_pos = seek
                    cutoff = seek
                    last_media = seek
                    last_video = None
                    last_frame_time = now
                    if network and not buffering:
                        # Network seeks can take many seconds; tell the UI right away instead of staying silent.
                        buffering = True
                        self.events.put(('buffering', True))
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
                last_frame_time = now
                self.frames_since_open += 1
                if buffering:
                    buffering = False
                    self.events.put(('buffering', False))
                self.show_frame(current)
                if waiting_for_seek_frame:
                    waiting_for_seek_frame = False
                    paused = requested_pause
                    if not paused:
                        clock_starts = now + 0.15
                        clock_base_pos = position
                        clock_base_time = clock_starts
            elif (
                not paused
                and not end_of_input
                and not waiting_for_seek_frame
                and last_video is not None
                and not pictures
                and (now - last_frame_time) >= 1.35
                and not buffering
            ):
                buffering = True
                self.events.put(('buffering', True))

            # Opportunistically read ahead a few packets per cycle to smooth network jitter & update buffered bar.
            if not end_of_input and len(packet_queue) < 96 and (buffered_pos - position) < 12.0:
                pull_packet()

            if now - last_notice >= 0.08:
                clamped_pos = min(position, duration) if duration else position
                self.events.put(('position', clamped_pos))
                self.events.put(('buffered', max(clamped_pos, buffered_pos)))
                last_notice = now

            if paused and last_video is not None:
                if not end_of_input and len(packet_queue) < 160 and (buffered_pos - position) < 18.0:
                    pull_packet()
                else:
                    self.stopped.wait(0.02)
                continue
            if not inbox:
                if not packet_queue and not end_of_input:
                    pull_packet()
                if packet_queue:
                    pkt = packet_queue.popleft()
                    if pkt.stream == video or (track is not None and pkt.stream == track):
                        try:
                            inbox.extend(pkt.decode())
                        except av.FFmpegError:
                            if is_hw_video and self.frames_since_open == 0 and pkt.stream == video:
                                hw_decode_errors += 1
                                if hw_decode_errors >= 24:
                                    raise HardwareDecodeFallback from None
                            pass
                    continue
            if end_of_input and not packet_queue and not inbox:
                if not pictures and premature_end():
                    raise StreamInterrupted(position)
                if last_video is None and not pictures:
                    if is_hw_video and self.frames_since_open == 0:
                        raise HardwareDecodeFallback from None
                    raise ValueError('未取得可播放的视频帧。')
                if audio:
                    audio.clean()
                if not pictures and position >= last_media and (not audio or not audio.buffers):
                    self.events.put(('ended', min(position, duration) if duration else position))
                    return
                self.stopped.wait(0.01)
                continue
            if not inbox:
                continue

            frame = inbox[0]
            timestamp = max(0, float(frame.time) - origin) if frame.time is not None else position
            if timestamp + 0.035 < cutoff:
                inbox.popleft()
                continue
            if clock_base_time is None:
                position = max(position, timestamp)
                buffered_pos = max(buffered_pos, position)
                clock_starts = now + 0.15
                clock_base_pos = position
                clock_base_time = clock_starts
            if not paused and timestamp > position + 0.35 * max(1.0, rate):
                if not end_of_input and len(packet_queue) < 120 and (buffered_pos - position) < 15.0:
                    pull_packet()
                else:
                    self.stopped.wait(0.008)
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
        rgb = None
        if getattr(frame, 'color_trc', 0) in HDR_TRC_VALUES:
            key = (frame.width, frame.height, frame.format.name, width, height)
            try:
                if self._tonemap_key != key or self._tonemap_graph is None:
                    self._tonemap_graph = _build_hdr_tonemap_graph(frame, width, height)
                    self._tonemap_key = key
                self._tonemap_graph[0].push(frame)
                rgb = self._tonemap_graph[1].pull()
            except Exception:
                self._tonemap_graph = None
                self._tonemap_key = None
                rgb = None
        if rgb is None:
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
