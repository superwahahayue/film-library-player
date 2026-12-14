"""libmpv 2.x playback. One worker owns the client, renderer and render buffers."""
import ctypes as C
from functools import lru_cache
from pathlib import Path
from queue import Empty, Full
import sys
from time import monotonic
from urllib.parse import urlsplit
from urllib.request import getproxies, proxy_bypass

from PySide6.QtGui import QImage

from hls_relay import HlsRelay, is_surrit
from web_playback import USER_AGENT


# libmpv client.h and render.h. The layouts and values below are part of the 2.x ABI.
SHUTDOWN, COMMAND_REPLY, END_FILE, FILE_LOADED = 1, 5, 7, 8
VIDEO_RECONFIG, SEEK, PLAYBACK_RESTART = 17, 20, 21
API_TYPE, SW_SIZE, SW_FORMAT, SW_STRIDE, SW_POINTER = 1, 17, 18, 19, 20


class Event(C.Structure):
    _fields_ = [('id', C.c_int), ('error', C.c_int), ('tag', C.c_uint64), ('data', C.c_void_p)]


class Param(C.Structure):
    _fields_ = [('type', C.c_int), ('data', C.c_void_p)]


def ptr(obj):
    return C.cast(obj, C.c_void_p)


@lru_cache(maxsize=1)
def library():
    root = Path(__file__).resolve().parent
    path = root / 'libmpv-2.dll' if getattr(sys, 'frozen', False) else root / 'build/libmpv/libmpv-2.dll'
    dll = C.CDLL(str(path))
    p, i, s = C.c_void_p, C.c_int, C.c_char_p

    def bind(name, result, *args):
        fn = getattr(dll, 'mpv_' + name)
        fn.restype, fn.argtypes = result, args

    bind('client_api_version', C.c_ulong)
    if dll.mpv_client_api_version() >> 16 != 2:
        raise RuntimeError('不兼容的 libmpv 版本')
    bind('create', p)
    bind('initialize', i, p)
    bind('set_option_string', i, p, s, s)
    bind('command_async', i, p, C.c_uint64, C.POINTER(s))
    bind('get_property_string', p, p, s)
    bind('free', None, p)
    bind('wait_event', C.POINTER(Event), p, C.c_double)
    bind('terminate_destroy', None, p)
    bind('error_string', s, i)
    bind('render_context_create', i, C.POINTER(p), p, C.POINTER(Param))
    bind('render_context_update', C.c_uint64, p)
    bind('render_context_render', i, p, C.POINTER(Param))
    bind('render_context_free', None, p)
    return dll


class MpvSession:
    def __init__(self, player):
        self.p = player
        self.dll = library()
        self.ctx = C.c_void_p()
        self.client = None
        self.relay = None
        self.loaded = self.restart = self.paused = self.buffering = False
        self.position = self.last_tick = self.last_tracks = 0
        self.target = None
        self.seek_id = 10
        self.tracks = None
        self.audio_ids = []
        self.size = None
        self.read_base = 0
        self.last_progress = None
        self.seek_time = 0
        self.saw_seek = False

    def check(self, code):
        if code < 0:
            raise RuntimeError(self.dll.mpv_error_string(code).decode('utf8', 'replace'))

    def get(self, name, default=''):
        value = self.dll.mpv_get_property_string(self.client, name.encode())
        if not value:
            return default
        try:
            return C.string_at(value).decode('utf8', 'replace')
        finally:
            self.dll.mpv_free(value)

    def number(self, name, default=0.0):
        try:
            return float(self.get(name))
        except ValueError:
            return default

    def command(self, *args, tag=0):
        cmd = (C.c_char_p * (len(args) + 1))(*(str(x).encode() for x in args))
        self.check(self.dll.mpv_command_async(self.client, tag, cmd))

    def configure(self):
        p = self.p
        options = {
            'config': 'no', 'load-scripts': 'no', 'ytdl': 'no', 'osc': 'no',
            'input-default-bindings': 'no', 'input-vo-keyboard': 'no',
            'terminal': 'no', 'vo': 'libmpv', 'osd-level': '0', 'sub-auto': 'no',
            'sid': 'no', 'audio-file-auto': 'no', 'idle': 'yes',
            'hwdec': 'auto-copy' if p.use_hwaccel else 'no',
            'volume-max': '200', 'volume': p.volume, 'speed': p.rate,
            'video-sync': 'audio', 'framedrop': 'vo',
            'cache': 'yes', 'cache-secs': '25', 'demuxer-max-bytes': '96MiB',
            'demuxer-max-back-bytes': '24MiB', 'cache-pause': 'yes',
            'cache-pause-wait': '1.5', 'network-timeout': '12',
        }
        if p.local:
            self.address = str(Path(p.address).resolve())
        else:
            from playback import _safe_media_url
            self.address = _safe_media_url(p.address)
            url = urlsplit(self.address)
            if url.scheme not in ('http', 'https'):
                raise RuntimeError('仅支持 HTTP 或 HTTPS 视频地址')
            options['user-agent'] = USER_AGENT
            if p.referer and is_surrit(self.address) and url.path.lower().endswith('.m3u8'):
                self.relay = HlsRelay(p.referer)
                self.address = self.relay.link(self.address)
                options['demuxer-lavf-o'] = 'allowed_extensions=ALL,extension_picky=0'
            else:
                if p.referer:
                    page = urlsplit(p.referer)
                    options['referrer'] = p.referer
                    options['http-header-fields'] = f'Origin: {page.scheme}://{page.netloc}'
                if url.hostname not in ('localhost', '127.0.0.1', '::1'):
                    proxy = getproxies().get(url.scheme)
                    if proxy and not proxy_bypass(url.netloc):
                        options['http-proxy'] = proxy
        for name, value in options.items():
            code = self.dll.mpv_set_option_string(self.client, name.encode(), str(value).encode())
            if code < 0:
                raise RuntimeError('无法配置 libmpv 参数 ' + name)
        self.check(self.dll.mpv_initialize(self.client))
        self.p.mpv_version = self.get('mpv-version')
        api = C.create_string_buffer(b'sw')
        params = (Param * 2)(Param(API_TYPE, ptr(api)), Param())
        self.check(self.dll.mpv_render_context_create(C.byref(self.ctx), self.client, params))

    def load(self, position):
        self.loaded = self.restart = False
        self.p.frames_since_open = 0
        self.read_base = self.p.bytes_read
        self.command('loadfile', self.address, 'replace', -1, f'start={position:.4f}', tag=1)

    def update_tracks(self):
        audio, self.audio_ids = [], []
        active = -1
        for i in range(int(self.number('track-list/count'))):
            prefix = f'track-list/{i}/'
            if self.get(prefix + 'type') != 'audio':
                continue
            if self.get(prefix + 'selected') == 'yes':
                active = len(audio)
            self.audio_ids.append(self.get(prefix + 'id'))
            fields = [self.get(prefix + x) for x in ('title', 'lang', 'codec')]
            audio.append(' · '.join(filter(None, fields)) or f'音轨 {len(audio) + 1}')
        width, height = int(self.number('dwidth')), int(self.number('dheight'))
        if width and height:
            scale = min(1, 1920 / width, 1080 / height)
            self.size = max(1, round(width * scale)), max(1, round(height * scale))
        decoder = self.get('hwdec-current')
        info = {'hwaccel': decoder not in ('', 'no', 'none'), 'decoder': decoder,
                'resolution': f'{width}×{height}' if width else '',
                'audioTracks': audio, 'audioIndex': active}
        if info != self.tracks:
            self.tracks = info
            self.p.events.put(('tracks', info))
        self.last_tracks = monotonic()

    def render(self):
        # libmpv SW output writes into Qt-owned storage. No RGB bytes conversion
        # or second copy on the GUI thread. Keep the image alive through render().
        w, h = self.size
        image = QImage(w, h, QImage.Format.Format_RGB32)
        size = (C.c_int * 2)(w, h)
        fmt = C.create_string_buffer(b'bgr0')
        stride = C.c_size_t(image.bytesPerLine())
        data = C.c_ubyte.from_buffer(image.bits())
        params = (Param * 5)(Param(SW_SIZE, ptr(size)), Param(SW_FORMAT, ptr(fmt)),
                             Param(SW_STRIDE, C.addressof(stride)), Param(SW_POINTER, C.addressof(data)), Param())
        self.check(self.dll.mpv_render_context_render(self.ctx, params))
        if not self.loaded or self.p.stopped.is_set():
            return
        self.p.frames_since_open += 1
        try:
            self.p.frames.put_nowait(image)
        except Full:
            try:
                self.p.frames.get_nowait()
            except Empty:
                pass
            self.p.frames.put_nowait(image)
        notify = self.p.frame_notify
        if notify and not self.p.stopped.is_set():
            notify()

    def controls(self):
        seek = None
        while True:
            try:
                key, value = self.p.commands.get_nowait()
            except Empty:
                break
            if key == 'seek':
                seek = value
            elif key == 'pause':
                self.paused = value
                self.command('set', 'pause', 'yes' if value else 'no')
            elif key == 'rate':
                self.command('set', 'speed', value)
            elif key == 'volume':
                self.command('set', 'volume', value)
            elif key == 'audio_track' and 0 <= value < len(self.audio_ids):
                self.command('set', 'aid', self.audio_ids[value])
                self.last_tracks = 0
                self.p.events.put(('audio_selected', value))
        if seek is not None:
            self.target = seek
            self.seek_id += 1
            self.saw_seek = False
            self.seek_time = monotonic()
            self.command('seek', seek, 'absolute+exact', tag=self.seek_id)

    def fail_seek(self):
        self.p.events.put(('seek_failed', (self.target, self.position)))
        self.target = None

    def tick(self, now):
        self.last_tick = now
        self.position = self.number('time-pos', self.position)
        if self.target is not None and now - self.seek_time > 15:
            self.fail_seek()
        if self.target is None and self.position != self.last_progress:
            self.p.events.put(('position', self.position))
            self.last_progress = self.position
        self.p.events.put(('buffered', self.position + self.number('demuxer-cache-duration')))
        buffering = self.get('paused-for-cache') == 'yes'
        if buffering != self.buffering:
            self.buffering = buffering
            self.p.events.put(('buffering', buffering))
        self.p.bytes_read = max(self.p.bytes_read, self.read_base + int(self.number('stream-pos')))
        self.p.cache_speed = self.number('cache-speed', -1)
        if now - self.last_tracks > 2:
            self.update_tracks()

    def end(self, reason):
        p = self.p
        if p.stopped.is_set() or reason in (2, 3):
            return False
        if reason == 5:  # redirect
            return True
        premature = not p.local and self.position > 0 and p.duration > self.position + 5
        if premature and p.retries < 3:
            p.retries += 1
            p.events.put(('reconnecting', self.position))
            if p.stopped.wait(.4 * p.retries):
                return False
            self.load(self.position)
            return True
        if reason == 0 and p.frames_since_open and not premature:
            p.events.put(('ended', p.duration or self.position))
        else:
            p.address_expired = not p.local
            p.report_error('无法读取视频，请切换片源或重试。' if not p.local else '文件无法解码或播放已中断。')
        return False

    def loop(self):
        p = self.p
        self.controls()
        self.load(p.start_at)
        while not p.stopped.is_set():
            self.controls()
            event = self.dll.mpv_wait_event(self.client, .003 if not self.paused else .012).contents
            if event.id == SHUTDOWN:
                break
            if event.id == COMMAND_REPLY and event.error < 0:
                if event.tag == 1:
                    self.check(event.error)
                if event.tag == self.seek_id and self.target is not None:
                    self.fail_seek()
            elif event.id == END_FILE:
                reason = C.cast(event.data, C.POINTER(C.c_int))[0]
                if not self.end(reason):
                    break
            elif event.id == FILE_LOADED:
                self.loaded = True
                p.duration = self.number('duration')
                if self.get('vid') in ('no', ''):
                    p.report_error('未发现可解码的视频轨道。')
                    break
                self.update_tracks()
                if not p.retries:
                    p.events.put(('ready', p.duration))
                else:
                    p.events.put(('buffering', False))
            elif event.id == VIDEO_RECONFIG and self.loaded:
                self.update_tracks()
            elif event.id == SEEK and self.target is not None:
                self.saw_seek = True
            elif event.id == PLAYBACK_RESTART:
                self.restart = True
                self.last_progress = None
                if self.target is not None and self.saw_seek:
                    self.p.events.put(('seeked', self.target))
                    self.target = None
                self.update_tracks()
            if self.size and self.dll.mpv_render_context_update(self.ctx) & 1:
                self.render()
            now = monotonic()
            if self.loaded and self.restart and now - self.last_tick >= .08:
                self.tick(now)

    def run(self):
        self.client = self.dll.mpv_create()
        if not self.client:
            raise RuntimeError('无法创建 libmpv 播放器')
        try:
            self.configure()
            self.loop()
        finally:
            if self.ctx:
                self.dll.mpv_render_context_free(self.ctx)
            self.dll.mpv_terminate_destroy(self.client)
            if self.relay:
                self.relay.close()

