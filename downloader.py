"""Background video downloader supporting direct HTTP streams and lossless HLS-to-MP4 remuxing."""

from dataclasses import dataclass
from http.client import HTTPException
import os
from pathlib import Path
import re
import subprocess
import sys
from threading import Event, Lock, Thread
import time
from urllib.parse import urlsplit
from urllib.request import Request, urlopen

import av

from playback import open_media
from web_playback import USER_AGENT


INVALID_FILENAME = re.compile(r'[<>:"/\\|?*\x00-\x1f]+')
RESERVED_NAMES = frozenset({
    'CON', 'PRN', 'AUX', 'NUL',
    *(f'COM{i}' for i in range(1, 10)),
    *(f'LPT{i}' for i in range(1, 10)),
})
DIRECT_EXTS = {'.mp4', '.mkv', '.mov', '.webm', '.avi', '.flv', '.ts', '.m4v'}


class DownloadCancelled(Exception):
    pass


def default_download_dir():
    downloads = Path.home() / 'Downloads'
    return (downloads / 'FilmLibrary') if downloads.is_dir() else (Path.home() / 'FilmLibraryDownloads')


def safe_filename(title, ext='.mp4'):
    ext = ext if ext.startswith('.') else f'.{ext}'
    cleaned = INVALID_FILENAME.sub(' ', str(title or '').strip())
    cleaned = re.sub(r'\s+', ' ', cleaned).strip(' .')
    if not cleaned:
        cleaned = 'video'
    if len(cleaned) > 96:
        cleaned = cleaned[:96].rstrip(' .')
    if cleaned.upper() in RESERVED_NAMES:
        cleaned = f'_{cleaned}'
    return f'{cleaned}{ext}'


def unique_target_path(directory, title, ext='.mp4'):
    root = Path(directory)
    base_name = safe_filename(title, ext)
    candidate = root / base_name
    stem = candidate.stem
    suffix = candidate.suffix
    index = 2
    while candidate.exists() or candidate.with_suffix(suffix + '.part').exists():
        candidate = root / f'{stem} ({index}){suffix}'
        index += 1
    return candidate


def is_hls_url(url):
    path = urlsplit(str(url or '')).path.lower()
    return path.endswith('.m3u8') or '.m3u8' in path


def guess_direct_ext(url, content_type=''):
    path = urlsplit(str(url or '')).path.lower()
    suffix = Path(path).suffix
    if suffix in DIRECT_EXTS:
        return suffix
    ctype = str(content_type or '').split(';', 1)[0].strip().lower()
    return {
        'video/mp4': '.mp4',
        'video/webm': '.webm',
        'video/x-matroska': '.mkv',
        'video/quicktime': '.mov',
        'video/x-flv': '.flv',
        'video/mp2t': '.ts',
    }.get(ctype, '.mp4')


def _build_headers(referer=''):
    headers = {'User-Agent': USER_AGENT}
    if referer:
        page = urlsplit(referer)
        headers['Referer'] = referer
        if page.scheme and page.netloc:
            headers['Origin'] = f'{page.scheme}://{page.netloc}'
    return headers


def _check_cancel(stopped):
    if stopped.is_set():
        raise DownloadCancelled()


def download_direct_http(url, target_dir, title, referer, stopped, on_progress):
    """Stream-download a direct HTTP(S) video. Returns final Path or None if URL is actually HLS."""
    request = Request(url, headers=_build_headers(referer))
    with urlopen(request, timeout=20) as response:
        content_type = response.headers.get('Content-Type', '')
        lower_ct = content_type.lower()
        if 'mpegurl' in lower_ct or 'm3u8' in lower_ct:
            return None
        if lower_ct.startswith('text/html'):
            raise OSError('链接返回的是网页而非视频流，无法直接下载。')
        total = 0
        try:
            total = max(0, int(response.headers.get('Content-Length') or 0))
        except ValueError:
            total = 0

        Path(target_dir).mkdir(parents=True, exist_ok=True)
        ext = guess_direct_ext(response.geturl() or url, content_type)
        final_path = unique_target_path(target_dir, title, ext)
        part_path = final_path.with_suffix(final_path.suffix + '.part')

        received = 0
        started = time.monotonic()
        last_report = 0.0
        on_progress(0.0 if total else -1.0, 0, total, 0.0, str(final_path))
        try:
            with part_path.open('wb') as out:
                while chunk := response.read(1 << 18):
                    _check_cancel(stopped)
                    out.write(chunk)
                    received += len(chunk)
                    now = time.monotonic()
                    if now - last_report >= 0.25:
                        elapsed = max(0.05, now - started)
                        ratio = min(0.999, received / total) if total else -1.0
                        on_progress(ratio, received, total, received / elapsed, str(final_path))
                        last_report = now
            _check_cancel(stopped)
            if total and received < total:
                raise OSError('视频下载不完整，连接提前中断。')
            part_path.replace(final_path)
            elapsed = max(0.05, time.monotonic() - started)
            on_progress(1.0, received, received, received / elapsed, str(final_path))
            return final_path
        except Exception:
            part_path.unlink(missing_ok=True)
            raise


def _pick_streams(container):
    selected = []
    if container.streams.video:
        best_video = max(
            container.streams.video,
            key=lambda s: ((s.width or 0) * (s.height or 0), s.bit_rate or 0),
        )
        selected.append(best_video)
    if container.streams.audio:
        best_audio = max(container.streams.audio, key=lambda s: (s.bit_rate or 0, s.rate or 0))
        selected.append(best_audio)
    return selected


def download_hls_remux(url, target_dir, title, referer, stopped, on_progress):
    """Losslessly remux an HLS or FFmpeg-readable stream into a local MP4 file."""
    Path(target_dir).mkdir(parents=True, exist_ok=True)
    final_path = unique_target_path(target_dir, title, '.mp4')
    part_path = final_path.with_name(f'{final_path.stem}.part.mp4')

    started = time.monotonic()
    last_report = 0.0
    on_progress(-1.0, 0, 0, 0.0, str(final_path))
    try:
        with open_media(url, local=False, referer=referer) as inp:
            _check_cancel(stopped)
            in_streams = _pick_streams(inp)
            if not in_streams:
                raise OSError('未检测到可下载的视频或音频轨道。')
            duration = (inp.duration / av.time_base) if inp.duration and inp.duration > 0 else 0.0
            origin = (inp.start_time / av.time_base) if inp.start_time is not None else 0.0
            video_idx = next((s.index for s in in_streams if s.type == 'video'), in_streams[0].index)

            with av.open(str(part_path), 'w', format='mp4', options={'movflags': '+faststart'}) as out:
                mapping = {}
                for stream in in_streams:
                    mapping[stream.index] = out.add_stream_from_template(stream)
                last_dts = {}
                packets = 0
                for packet in inp.demux(in_streams):
                    _check_cancel(stopped)
                    if packet.dts is None:
                        continue
                    idx = packet.stream.index
                    prev = last_dts.get(idx)
                    if prev is not None and packet.dts <= prev:
                        delta = prev + 1 - packet.dts
                        packet.dts += delta
                        if packet.pts is not None:
                            packet.pts = max(packet.pts + delta, packet.dts)
                    last_dts[idx] = packet.dts
                    pts_sec = None
                    if idx == video_idx and packet.pts is not None and packet.time_base is not None:
                        pts_sec = float(packet.pts * packet.time_base) - origin
                    packet.stream = mapping[idx]
                    out.mux(packet)
                    packets += 1
                    now = time.monotonic()
                    if now - last_report >= 0.35:
                        written = part_path.stat().st_size if part_path.is_file() else 0
                        elapsed = max(0.05, now - started)
                        ratio = min(0.99, max(0.0, pts_sec / duration)) if (duration > 0 and pts_sec is not None) else -1.0
                        on_progress(ratio, written, 0, written / elapsed, str(final_path))
                        last_report = now
                if packets == 0:
                    raise OSError('视频流未返回任何有效数据。')
        _check_cancel(stopped)
        part_path.replace(final_path)
        size = final_path.stat().st_size if final_path.is_file() else 0
        elapsed = max(0.05, time.monotonic() - started)
        on_progress(1.0, size, size, size / elapsed, str(final_path))
        return final_path
    except Exception:
        part_path.unlink(missing_ok=True)
        raise


def download_video(url, target_dir, title, referer, stopped, on_progress):
    """Download an HTTP(S) direct video or HLS (.m3u8) stream to target_dir."""
    if not is_hls_url(url):
        result = download_direct_http(url, target_dir, title, referer, stopped, on_progress)
        if result is not None:
            return result
    return download_hls_remux(url, target_dir, title, referer, stopped, on_progress)


def reveal_in_explorer(path):
    target = Path(path)
    if sys.platform == 'win32':
        if target.is_file():
            subprocess.Popen(['explorer', f'/select,{target}'])
            return True
        if target.is_dir():
            subprocess.Popen(['explorer', str(target)])
            return True
        if target.parent.is_dir():
            subprocess.Popen(['explorer', str(target.parent)])
            return True
    return False


@dataclass
class DownloadItem:
    id: str
    title: str
    url: str
    referer: str
    path: str = ''
    status: str = 'queued'  # queued | downloading | done | error | cancelled
    progress: float = 0.0
    downloaded: int = 0
    total: int = 0
    speed: float = 0.0
    error: str = ''

    def to_dict(self):
        return {
            'id': self.id,
            'title': self.title,
            'url': self.url,
            'referer': self.referer,
            'path': self.path,
            'status': self.status,
            'progress': self.progress,
            'downloaded': self.downloaded,
            'total': self.total,
            'speed': self.speed,
            'error': self.error,
        }


class DownloadManager:
    def __init__(self, target_dir, notify, max_concurrent=2):
        self.target_dir = Path(target_dir)
        self.notify = notify
        self.max_concurrent = max(1, int(max_concurrent))
        self.lock = Lock()
        self.items = []
        self._stops = {}
        self._seq = 0

    def set_target_dir(self, directory):
        with self.lock:
            self.target_dir = Path(directory)

    def load_completed(self, records):
        with self.lock:
            for row in records or ():
                if not isinstance(row, dict):
                    continue
                path = str(row.get('path') or '').strip()
                title = str(row.get('title') or '').strip()
                url = str(row.get('url') or '').strip()
                if not (path and title and Path(path).is_file()):
                    continue
                self._seq += 1
                size = Path(path).stat().st_size
                self.items.append(DownloadItem(
                    id=f'dl-{self._seq}',
                    title=title,
                    url=url,
                    referer=str(row.get('referer') or ''),
                    path=path,
                    status='done',
                    progress=1.0,
                    downloaded=size,
                    total=size,
                ))

    def completed_records(self, limit=30):
        with self.lock:
            return [
                {'title': item.title, 'url': item.url, 'referer': item.referer, 'path': item.path}
                for item in self.items
                if item.status == 'done' and item.path
            ][:limit]

    def snapshot(self):
        with self.lock:
            return [item.to_dict() for item in self.items]

    def active_count(self):
        with self.lock:
            return sum(1 for item in self.items if item.status in ('queued', 'downloading'))

    def enqueue(self, title, url, referer=''):
        with self.lock:
            for existing in self.items:
                if existing.url == url and existing.status in ('queued', 'downloading'):
                    return existing, False
            self._seq += 1
            item = DownloadItem(
                id=f'dl-{self._seq}',
                title=str(title or '未命名视频').strip() or '未命名视频',
                url=url,
                referer=str(referer or ''),
                status='queued',
            )
            self.items.insert(0, item)
            self._stops[item.id] = Event()
        self._pump()
        self.notify('changed', None)
        return item, True

    def cancel(self, item_id):
        with self.lock:
            item = self._find(item_id)
            if not item or item.status not in ('queued', 'downloading'):
                return False
            stop = self._stops.get(item_id)
            if stop:
                stop.set()
            if item.status == 'queued':
                item.status = 'cancelled'
                item.speed = 0.0
                item.error = '已取消'
        self._pump()
        self.notify('changed', None)
        return True

    def retry(self, item_id):
        with self.lock:
            item = self._find(item_id)
            if not item or item.status not in ('error', 'cancelled'):
                return False
            item.status = 'queued'
            item.progress = 0.0
            item.downloaded = 0
            item.total = 0
            item.speed = 0.0
            item.error = ''
            self._stops[item.id] = Event()
        self._pump()
        self.notify('changed', None)
        return True

    def remove(self, item_id):
        with self.lock:
            item = self._find(item_id)
            if not item:
                return False
            if item.status in ('queued', 'downloading'):
                stop = self._stops.get(item_id)
                if stop:
                    stop.set()
            self.items = [x for x in self.items if x.id != item_id]
            self._stops.pop(item_id, None)
        self._pump()
        self.notify('changed', None)
        return True

    def clear_finished(self):
        with self.lock:
            self.items = [x for x in self.items if x.status in ('queued', 'downloading')]
        self.notify('changed', None)

    def stop_all(self):
        with self.lock:
            for stop in self._stops.values():
                stop.set()

    def _find(self, item_id):
        return next((item for item in self.items if item.id == item_id), None)

    def _pump(self):
        to_start = []
        with self.lock:
            running = sum(1 for item in self.items if item.status == 'downloading')
            if running >= self.max_concurrent:
                return
            for item in reversed(self.items):
                if running >= self.max_concurrent:
                    break
                if item.status == 'queued':
                    item.status = 'downloading'
                    stop = self._stops.setdefault(item.id, Event())
                    to_start.append((item, stop, self.target_dir))
                    running += 1
        for item, stop, target_dir in to_start:
            Thread(target=self._run_item, args=(item, stop, target_dir), name=f'film-dl-{item.id}', daemon=True).start()

    def _run_item(self, item, stop, target_dir):
        def report(progress, downloaded, total, speed, path):
            with self.lock:
                item.progress = progress
                item.downloaded = downloaded
                item.total = total
                item.speed = speed
                if path:
                    item.path = path
            self.notify('changed', None)

        try:
            final_path = download_video(item.url, target_dir, item.title, item.referer, stop, report)
            with self.lock:
                item.path = str(final_path)
                item.status = 'done'
                item.progress = 1.0
                item.speed = 0.0
                item.error = ''
            self.notify('done', item.to_dict())
        except DownloadCancelled:
            with self.lock:
                item.status = 'cancelled'
                item.speed = 0.0
                item.error = '已取消'
            self.notify('changed', None)
        except (OSError, HTTPException, av.FFmpegError, ValueError) as error:
            with self.lock:
                item.status = 'error'
                item.speed = 0.0
                item.error = str(error) or '下载失败，请检查网络或线路是否有效。'
            self.notify('error', item.to_dict())
        finally:
            self._pump()
