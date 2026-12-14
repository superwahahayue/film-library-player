"""Bounded background work for thumbnail previews and first-frame measurements."""
from dataclasses import asdict
from queue import Empty, Queue
from threading import Thread
from time import monotonic

import av

from catalog import Film, Source, details, episode_identity, http_url
from playback import open_media


def episode_key(label):
    return episode_identity(label) or ('label', ''.join(label.casefold().split()))


def matching_index(episodes, key):
    return next((i for i, (label, _) in enumerate(episodes)
                 if key is None or episode_key(label) == key), -1)


def source_key(film):
    return film.source.url, film.id, film.title, film.year


def unpack_film(data):
    values = dict(data)
    values['source'] = Source(**values['source'])
    values['lines'] = tuple((name, tuple((label, url) for label, url in episodes if http_url(url)))
                            for name, episodes in values.get('lines', ()) if episodes)
    values['stream_referers'] = tuple(map(tuple, values.get('stream_referers', ())))
    film = Film(**values)
    if any(not episodes for _, episodes in film.lines):
        raise ValueError('invalid episode list')
    return film


def pack_route(route, group):
    return dict(key=route.film_key, line=route.line_index, episode=route.episode_index,
                film=asdict(route.film), others=[asdict(f) for f in group
                                                 if source_key(f) != source_key(route.film)])


def thumbnail(address, local, referer, target):
    with open_media(address, local, referer, timeout=(4, 5)) as media:
        video = media.streams.video[0]
        offset = (media.start_time or 0) / av.time_base
        media.seek(int((target + offset) * av.time_base), backward=True)
        for n, frame in enumerate(media.decode(video)):
            if frame.time is None or frame.time - offset >= target - .15 or n >= 150:
                rgb = frame.reformat(width=240, height=136, format='rgb24')
                return bytes(rgb.planes[0]), 240, 136, rgb.planes[0].line_size


class MediaWorkers:
    """Only the latest hover request and the current provider batch matter."""
    def __init__(self, mailbox):
        self.mailbox = mailbox
        self.previews = Queue(1)
        self.probes = Queue(16)
        self.closed = False
        self.generation = 0
        self.started = set()

    def submit(self, queue, job):
        if self.closed:
            return
        if queue not in self.started:
            self.started.add(queue)
            for _ in range(1 if queue is self.previews else 2):
                Thread(target=self.run, args=(queue,), daemon=True).start()
        if queue.full():
            try:
                queue.get_nowait()
            except Empty:
                pass
        queue.put_nowait(job)

    def run(self, queue):
        while not self.closed:
            try:
                job = queue.get(timeout=1)
            except Empty:
                continue
            if queue is self.previews:
                token, args = job
                try:
                    frame = thumbnail(*args)
                except Exception:
                    frame = None
                self.mailbox.put(('preview', (token, frame)))
                continue
            generation, film, key = job
            if generation != self.generation:
                continue
            elapsed = None
            try:
                resolved = details(film)
                for name, episodes in resolved.lines:
                    idx = matching_index(episodes, key)
                    if idx < 0:
                        continue
                    if generation != self.generation or self.closed:
                        break
                    url = episodes[idx][1]
                    if not http_url(url):
                        continue
                    started = monotonic()
                    with open_media(url, False, dict(resolved.stream_referers).get(url, ''),
                                    timeout=(5, 5)) as media:
                        next(media.decode(media.streams.video[0]))
                    elapsed = monotonic() - started
                    break
            except Exception:
                pass
            self.mailbox.put(('probe', (generation, source_key(film), elapsed)))
