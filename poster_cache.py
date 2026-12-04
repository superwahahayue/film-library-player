"""Asynchronous, proxy- and Referer-aware disk-cached poster thumbnail loader."""

import hashlib
from http.client import HTTPException
from io import BytesIO
from pathlib import Path
from queue import Empty, Queue
from tempfile import NamedTemporaryFile
from threading import Event, Lock, Thread
from urllib.parse import urlsplit
from urllib.request import Request, build_opener

from PIL import Image, ImageOps

from web_playback import USER_AGENT


MAX_BYTES = 4_000_000
MAX_THUMB = (360, 520)


class PosterCache:
    def __init__(self, cache_dir, on_ready, workers=4):
        self.cache_dir = Path(cache_dir)
        self.on_ready = on_ready
        self.lock = Lock()
        self.resolved = {}
        self.pending = set()
        self.failed = set()
        self.stopped = Event()
        self.queue = Queue(maxsize=256)
        self.workers = [
            Thread(target=self._worker, name=f'film-poster-{i}', daemon=True)
            for i in range(max(1, workers))
        ]
        for thread in self.workers:
            thread.start()

    def _cache_file(self, url):
        digest = hashlib.sha256(url.encode('utf-8')).hexdigest()[:24]
        return self.cache_dir / f'{digest}.jpg'

    def resolve(self, url, referer=''):
        raw = str(url or '').strip()
        if not raw:
            return ''
        if raw.startswith('file:'):
            return raw
        if not raw.startswith(('http://', 'https://')):
            path = Path(raw)
            return path.as_uri() if path.is_file() else ''
        with self.lock:
            if raw in self.resolved:
                return self.resolved[raw]
            if raw in self.failed:
                return ''
            cached = self._cache_file(raw)
            if cached.is_file() and cached.stat().st_size > 128:
                uri = cached.as_uri()
                self.resolved[raw] = uri
                return uri
            if raw in self.pending:
                return ''
            self.pending.add(raw)
        try:
            self.queue.put_nowait((raw, str(referer or '')))
        except Exception:
            with self.lock:
                self.pending.discard(raw)
        return ''

    def shutdown(self):
        self.stopped.set()

    def _worker(self):
        opener = build_opener()
        while not self.stopped.is_set():
            try:
                url, referer = self.queue.get(timeout=0.5)
            except Empty:
                continue
            try:
                uri = self._fetch_and_store(opener, url, referer)
            except Exception:
                uri = ''
            with self.lock:
                self.pending.discard(url)
                if uri:
                    self.resolved[url] = uri
                else:
                    self.failed.add(url)
            if uri and not self.stopped.is_set():
                self.on_ready(url, uri)

    def _fetch_and_store(self, opener, url, referer):
        headers = {
            'User-Agent': USER_AGENT,
            'Accept': 'image/avif,image/webp,image/apng,image/*,*/*;q=0.8',
        }
        if referer:
            page = urlsplit(referer)
            headers['Referer'] = referer
            if page.scheme and page.netloc:
                headers['Origin'] = f'{page.scheme}://{page.netloc}'
        else:
            parts = urlsplit(url)
            if parts.scheme and parts.netloc:
                headers['Referer'] = f'{parts.scheme}://{parts.netloc}/'
        request = Request(url, headers=headers)
        try:
            with opener.open(request, timeout=8) as response:
                data = response.read(MAX_BYTES + 1)
        except (OSError, HTTPException, ValueError):
            return ''
        if not data or len(data) > MAX_BYTES:
            return ''
        try:
            with Image.open(BytesIO(data)) as img:
                img = ImageOps.exif_transpose(img)
                if img.mode in ('RGBA', 'LA', 'P'):
                    bg = Image.new('RGB', img.size, (18, 21, 28))
                    converted = img.convert('RGBA')
                    bg.paste(converted, mask=converted.split()[-1])
                    rgb = bg
                else:
                    rgb = img.convert('RGB')
                rgb.thumbnail(MAX_THUMB, Image.Resampling.LANCZOS)
                self.cache_dir.mkdir(parents=True, exist_ok=True)
                target = self._cache_file(url)
                tmp = None
                try:
                    with NamedTemporaryFile(suffix='.tmp', dir=self.cache_dir, delete=False) as f:
                        tmp = Path(f.name)
                        rgb.save(f, format='JPEG', quality=84, optimize=True)
                    tmp.replace(target)
                finally:
                    if tmp:
                        tmp.unlink(missing_ok=True)
                return target.as_uri()
        except Exception:
            return ''
