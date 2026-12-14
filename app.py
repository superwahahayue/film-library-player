"""Qt Quick desktop frontend for the film catalog and FFmpeg player."""

from bisect import bisect_left
from collections import deque
from dataclasses import asdict, dataclass, field
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
from queue import Empty, SimpleQueue
import sys
from time import monotonic
from media_tools import MediaWorkers, episode_key, matching_index, source_key, pack_route, unpack_film
from tempfile import NamedTemporaryFile
from threading import Event, Thread
from urllib.parse import urlsplit

from PySide6.QtCore import QEvent, QAbstractListModel, QModelIndex, QObject, Property, Qt, QTimer, QUrl, Signal, Slot
from PySide6.QtGui import QDesktopServices, QGuiApplication, QIcon, QImage
from PySide6.QtQml import QQmlApplicationEngine
from PySide6.QtQuick import QQuickImageProvider
from PySide6.QtQuickControls2 import QQuickStyle

from catalog import (
    Film, LEGACY_WEB_ORIGINS, SCRIPT_PLUGINS, Source, WEB_SITES, WEB_SOURCES, clean_query, details,
    fetch_manifest, find_web_url_by_plugin_id, http_url, import_sources, is_direct_media,
    match_relevance, normalize_code, probe_source, search, title_key,
)
from dlna import cast_to_renderer, discover_renderers
from downloader import DownloadManager, default_download_dir, reveal_in_explorer
from playback import Playback
from plugin_manager import DEFAULT_REPO_URL, PluginManager, fetch_repo, resolve_repo_candidates, version_tuple
from poster_cache import PosterCache
from subtitle_models import SubtitleRuntime, models_ready
from subtitles import BLOCK_SECONDS, SubtitleSession, export_srt, parse_subtitle_file


HERE = Path(__file__).resolve().parent
DATA = Path(os.environ.get('LOCALAPPDATA', Path.home())) / 'FilmLibrary' / 'settings.json'
RETIRED_LEGACY_URLS = frozenset({
    'http://vod-demo.onrender.com/pubdovod.php',
    'http://39kan.com/api.php/provide/vod',
    'http://vipmv.cc/api.php/provide/vod',
    'http://tangrenjie.tv/api.php/provide/vod',
    'http://tangrenjie.tv/api.php/provide/vod/at/xm',
    'http://api.kuapi.cc/api.php/provide/vod',
    'http://kudian10.com/api.php/provide/vod',
    'http://collect.wolongzyw.com/api.php/provide/vod',
    'http://api.ykapi.net/api.php/provide/vod',
    'http://apittzy.com/api.php/provide/vod',
    'http://sdzyapi.com/api.php/provide/vod/from/sdm3u8',
    'http://sdzyapi.com/api.php/provide/vod',
    'http://aosikazy.com/api.php/provide/vod',
    'http://api.apilyzy.com/api.php/provide/vod',
    'http://m3u8.bdxzyapi.com/api.php/provide/vod',
    'http://m3u8.apiyhzy.com/api.php/provide/vod',
    'http://feisuzy.com/api.php/provide/vod',
    'http://api.apibdzy.com/api.php/provide/vod',
    'http://www.zzrhgg.com/api.php/provide/vod',
    'http://prinevillesda.org/api.php/provide/vod',
    'http://hongniuzy2.com/api.php/provide/vod/from/hnm3u8',
    'http://cj.lziapi.com/api.php/provide/vod/from/lzm3u8',
    'http://jyzyapi.com/provide/vod/from/jinyingm3u8',
    'http://api.guangsuapi.com/api.php/provide/vod/from/gsm3u8',
    'https://api.guangsuapi.com/api.php/provide/vod/from/gsm3u8',
    'http://slapibf.com/api.php/provide/vod',
})

ADULT_HOSTS = frozenset({
    '155api.com',
    'xingba111.com',
    '91md.me',
    'jkunzyapi.com',
    'beiyong.slapibf.com',
    'slapibf.com',
    'lbapi9.com',
    'apiyutu.com',
    'hsckzy.xyz',
    'apilj.com',
    'javhd.today',
    'jav.guru',
    'javtiful.com',
    'missav.ws',
    'missav.live',
    'www.eporner.com',
    'eporner.com',
    'www.xvideos.com',
    'xvideos.com',
    'hanime1.me',
    'supjav.com',
    'vlxx.sex',
    'www.hentaicity.com',
})

ADULT_KEYWORDS = ('番号', '里番', '成人', '伦理', '18+', '麻豆', '杏吧', '黄色仓库', '玉兔', '辣椒', '森林资源', '乐播', '155资源', 'jkun', 'hentai', 'jav', 'porn', 'xvideos')


def is_adult_source(source, category='', scope='both'):
    if scope == 'code':
        return True
    host = (urlsplit(str(getattr(source, 'url', '') or '')).hostname or '').lower()
    if host in ADULT_HOSTS:
        return True
    haystack = f'{getattr(source, "name", "")} {category}'.lower()
    return any(tok in haystack for tok in ADULT_KEYWORDS)


def subtitle_model_path(settings_path, custom_dir=''):
    if path := os.environ.get('FILMLIBRARY_MODELS_DIR', '').strip():
        return Path(path)
    if custom := str(custom_dir or '').strip():
        return Path(custom)
    location = Path(sys.executable).parent if getattr(sys, 'frozen', False) else HERE
    portable = location / 'subtitle-models'
    if models_ready(portable):
        return portable
    legacy = location / 'subtitle-cuda' / 'subtitle-models'
    return legacy if models_ready(legacy) else settings_path.parent / 'subtitle-models'


def load_data(path):
    try:
        data = json.loads(path.read_text(encoding='utf-8-sig'))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


class ResultsModel(QAbstractListModel):
    FilmKey, FilmTitle, FilmYear, FilmKind, ProviderCount, FilmCode, FilmPoster = range(
        Qt.ItemDataRole.UserRole + 1, Qt.ItemDataRole.UserRole + 8,
    )

    def __init__(self, parent, poster_resolver=None):
        super().__init__(parent)
        self.rows = []
        self.ordering = []
        self.all_rows = []
        self.all_ordering = []
        self.groups = {}
        self.query = ''
        self.code = ''
        self.filter_name = '全部'
        self._poster_resolver = poster_resolver

    def roleNames(self):
        return {self.FilmKey: b'filmKey', self.FilmTitle: b'filmTitle', self.FilmYear: b'filmYear',
                self.FilmKind: b'filmKind', self.ProviderCount: b'providerCount', self.FilmCode: b'filmCode',
                self.FilmPoster: b'filmPoster'}

    def rowCount(self, parent=QModelIndex()):
        return 0 if parent.isValid() else len(self.rows)

    def _group_poster_source(self, group):
        for item in group:
            if item.poster:
                return item.poster, item.page_url or item.source.url
        return '', ''

    def data(self, index, role):
        if not index.isValid() or not 0 <= index.row() < len(self.rows):
            return None
        key = self.rows[index.row()]
        group = self.groups[key]
        first = group[0]
        if role == self.FilmPoster:
            poster_url, referer = self._group_poster_source(group)
            if not poster_url:
                return ''
            return self._poster_resolver(poster_url, referer) if self._poster_resolver else poster_url
        return {self.FilmKey: key, self.FilmTitle: first.title, self.FilmYear: first.year,
                self.FilmKind: first.category, self.ProviderCount: len(group), self.FilmCode: first.code}.get(role)

    def notify_poster_ready(self, raw_url):
        for i, key in enumerate(self.rows):
            group = self.groups.get(key, ())
            if any(item.poster == raw_url for item in group):
                idx = self.index(i, 0)
                self.dataChanged.emit(idx, idx, [self.FilmPoster])

    def _matches_filter(self, key):
        if self.filter_name == '全部':
            return True
        group = self.groups.get(key, ())
        if not group:
            return False
        if self.filter_name == '仅多源':
            return len(group) > 1
        return any((item.category or '').strip() == self.filter_name for item in group)

    def available_filters(self):
        if not self.all_rows:
            return ['全部']
        out = ['全部']
        if any(len(self.groups.get(k, ())) > 1 for k in self.all_rows):
            out.append('仅多源')
        counts = {}
        for k in self.all_rows:
            group = self.groups.get(k, ())
            cat = (group[0].category or '').strip() if group else ''
            if cat:
                counts[cat] = counts.get(cat, 0) + 1
        for cat, _ in sorted(counts.items(), key=lambda kv: (-kv[1], kv[0]))[:8]:
            out.append(cat)
        return out

    def set_filter(self, name):
        target = str(name or '全部').strip() or '全部'
        if target == self.filter_name:
            return
        self.beginResetModel()
        self.filter_name = target
        self.rows = []
        self.ordering = []
        for order, key in zip(self.all_ordering, self.all_rows):
            if self._matches_filter(key):
                self.ordering.append(order)
                self.rows.append(key)
        self.endResetModel()

    def reset(self, query, code):
        self.beginResetModel()
        self.rows.clear()
        self.ordering.clear()
        self.all_rows.clear()
        self.all_ordering.clear()
        self.groups.clear()
        self.filter_name = '全部'
        self.raw_query = query
        self.query = title_key(query)
        self.code = code
        self.endResetModel()

    def add(self, film):
        name = title_key(film.title)
        key = f'code:{film.code}' if self.code and film.code else json.dumps((name, film.year), ensure_ascii=False)
        if key in self.groups:
            group = self.groups[key]
            if not any(item.source.url == film.source.url and item.id == film.id for item in group):
                had_poster = any(item.poster for item in group)
                group.append(film)
                if key in self.rows:
                    row = self.index(self.rows.index(key), 0)
                    roles = [self.ProviderCount]
                    if not had_poster and film.poster:
                        roles.append(self.FilmPoster)
                    self.dataChanged.emit(row, row, roles)
                elif self._matches_filter(key):
                    all_idx = self.all_rows.index(key)
                    order = self.all_ordering[all_idx]
                    row = bisect_left(self.ordering, order)
                    self.beginInsertRows(QModelIndex(), row, row)
                    self.ordering.insert(row, order)
                    self.rows.insert(row, key)
                    self.endInsertRows()
        else:
            tier = match_relevance(film.title, getattr(self, 'raw_query', self.query),
                                   code=self.code, film_code=film.code)
            rank = tier if tier is not None else 4
            order = (rank, len(name), name, film.year)
            all_pos = bisect_left(self.all_ordering, order)
            self.all_ordering.insert(all_pos, order)
            self.all_rows.insert(all_pos, key)
            self.groups[key] = [film]
            if self._matches_filter(key):
                row = bisect_left(self.ordering, order)
                self.beginInsertRows(QModelIndex(), row, row)
                self.ordering.insert(row, order)
                self.rows.insert(row, key)
                self.endInsertRows()


class FrameProvider(QQuickImageProvider):
    def __init__(self):
        super().__init__(QQuickImageProvider.ImageType.Image)
        self.image = QImage()

    def update(self, frame):
        if isinstance(frame, QImage):
            self.image = frame
            return
        if isinstance(frame, tuple):
            data, width, height, stride = frame
        else:
            data, width, height, stride = frame.tobytes(), frame.width, frame.height, frame.width * 3
        self.image = QImage(data, width, height, stride, QImage.Format.Format_RGB888).copy()

    def clear(self):
        self.image = QImage()

    def requestImage(self, _identifier, size, _requested):
        if size is not None and not self.image.isNull():
            size.setWidth(self.image.width())
            size.setHeight(self.image.height())
        return self.image


@dataclass(frozen=True)
class EpisodeRoute:
    film_key: str
    film: Film
    line_index: int
    episode_index: int

    @property
    def episode(self):
        return self.film.lines[self.line_index][1][self.episode_index]


@dataclass
class Recovery:
    film_key: str
    episode: tuple
    selection: tuple
    position: float
    pending: int
    seen: set
    candidates: deque = field(default_factory=deque)
    attempts: int = 0
    trying: bool = False


class Library(QObject):
    metricsChanged = Signal()
    thumbnailChanged = Signal()
    sourcesChanged = Signal()
    sourceFeedbackChanged = Signal()
    searchChanged = Signal()
    selectionChanged = Signal()
    mediaChanged = Signal()
    positionChanged = Signal()
    volumeChanged = Signal()
    frameChanged = Signal()
    frameAvailable = Signal()
    subtitlesChanged = Signal()
    pluginsChanged = Signal()
    recentChanged = Signal()
    favoritesChanged = Signal()
    downloadsChanged = Signal()
    dlnaChanged = Signal()
    adultModeChanged = Signal()
    notice = Signal(str)

    def __init__(self, frame_provider, settings_path=DATA):
        super().__init__()
        self.settings_path = settings_path
        self.store = load_data(settings_path)
        self.plugin_manager = PluginManager(settings_path.parent / 'plugins', HERE / 'plugins')
        self.plugin_manager.load_installed()
        self._sources, _, _ = import_sources(json.dumps(self.store.get('sources', [])))
        migrated_sources = False
        if not self.store.get('sources_preset_v3'):
            before = len(self._sources)
            self._sources = [s for s in self._sources if s.url not in RETIRED_LEGACY_URLS]
            pruned = len(self._sources) != before
            preset_path = HERE / 'sources.json'
            if preset_path.is_file():
                try:
                    added, _, _ = import_sources(preset_path.read_text(encoding='utf-8-sig'), self._sources)
                    if added:
                        self._sources = added + self._sources
                        migrated_sources = True
                except (OSError, ValueError):
                    pass
            if pruned:
                migrated_sources = True
            self.store['sources_cleanup_v1'] = True
            self.store['sources_cleanup_v2'] = True
            self.store['sources_preset_v3'] = True
        raw_known = self.store.get('known_web_sources')
        known_web = {url for url in raw_known if isinstance(url, str)} if isinstance(raw_known, list) else set()
        if not known_web and self.store.get('web_search_sources_added'):
            known_web.update(LEGACY_WEB_ORIGINS)
        existing_urls = {source.url for source in self._sources}
        for source in WEB_SOURCES:
            if source.url not in known_web:
                if source.url not in existing_urls:
                    self._sources.append(source)
                    existing_urls.add(source.url)
                known_web.add(source.url)
        self.store['known_web_sources'] = sorted(known_web)
        self.store['web_search_sources_added'] = True
        raw_repos = self.store.get('plugin_repos')
        self._repo_urls = [url for url in raw_repos if isinstance(url, str) and http_url(url)] if isinstance(raw_repos, list) else []
        if not self._repo_urls:
            self._repo_urls = [DEFAULT_REPO_URL]
        self._repo_cache = {}
        self._repo_errors = {}
        bundled = self.plugin_manager.load_bundled_repo()
        if bundled and DEFAULT_REPO_URL in self._repo_urls:
            self._repo_cache[DEFAULT_REPO_URL] = bundled
        self._plugin_feedback = ''
        self._plugin_busy = False
        old_disabled = self.store.get('disabled')
        self.disabled = {value for value in old_disabled if isinstance(value, str)} if isinstance(old_disabled, list) else set()
        old_history = self.store.get('history')
        self.history = {key: value for key, value in old_history.items() if isinstance(value, (int, float)) and value > 0} if isinstance(old_history, dict) else {}
        old_recent = self.store.get('recent')
        self.recent = [
            item for item in (old_recent if isinstance(old_recent, list) else ())
            if isinstance(item, dict) and isinstance(item.get('key'), str)
            and isinstance(item.get('title'), str) and isinstance(item.get('address'), str)
        ][:16]
        old_favorites = self.store.get('favorites')
        self.favorites = [
            item for item in (old_favorites if isinstance(old_favorites, list) else ())
            if isinstance(item, dict) and isinstance(item.get('key'), str)
            and isinstance(item.get('title'), str) and isinstance(item.get('source'), dict)
        ][:48]
        old_volume = self.store.get('volume')
        self._volume = max(0, min(200, old_volume)) if isinstance(old_volume, int) else 75
        self._rate = 1.0
        self.auto_next = bool(self.store.get('auto_next', True))
        self._adult_mode = bool(self.store.get('adult_mode', False))
        self._buffering = False
        self._seeking = False
        self._pending_seek = None
        self._buffering_label = ''
        self._auto_play_detail_id = 0
        self._pending_switch_episode = None
        positions = self.store.get('episode_positions', {})
        self.episode_positions = {k: v for k, v in positions.items() if isinstance(v, (float, int)) and v > 0} if isinstance(positions, dict) else {}
        self.auto_skip = bool(self.store.get('auto_skip', False))
        def skip_seconds(key, default):
            value = self.store.get(key)
            return value if isinstance(value, int) and 0 <= value <= 300 else default
        self.intro = skip_seconds('intro', 85)
        self.outro = skip_seconds('outro', 60)
        self.skip_done = set()
        self._group = []
        self._suppress_history = False
        self._history_route = None
        self._candidate = None
        self._switching = False
        self._switch_started = 0
        self._samples = {}
        self._probed = set()
        self._probe_key = None
        self._probe_at = 0
        self._thumb_token = 0
        self._thumb_url = ''
        self.thumbs = FrameProvider()
        self._fps = self._speed = self._frame_count = self._last_bytes = 0
        self._sample_at = monotonic()
        self._opened_at = self._sample_at
        self._dlna = {'busy': False, 'devices': [], 'feedback': ''}
        self._source_feedback = ''
        self._manifest_busy = False
        self._health = {'busy': False, 'done': 0, 'total': 0, 'ok': 0, 'failed': 0}
        self._health_failed_urls = set()
        self.stop_health = Event()
        self._telemetry = {'busy': False, 'done': 0, 'total': 0, 'errors': 0, 'searched': False, 'code': '', 'failures': {}}
        self.mailbox = SimpleQueue()
        self.workers = MediaWorkers(self.mailbox)
        self.poster_cache = PosterCache(
            settings_path.parent / 'poster-cache',
            lambda raw_url, local_uri: self.mailbox.put(('poster', (raw_url, local_uri))),
        )
        self._results = ResultsModel(self, self.poster_cache.resolve)
        self.search_id = 0
        self.stop_search = Event()
        self.detail_id = 0
        self.stop_detail = Event()
        self.selected_key = ''
        self.source_index = -1
        self.line_index = -1
        self.episode_index = -1
        self.film = None
        self.lines = ()
        self.detail_status = ''
        self.detail_pending = False
        self.provider = frame_provider
        self._frame_url = ''
        self.frame_sequence = 0
        self.player = None
        self.playing = None
        self.route = None
        self.route_selection = None
        self.recovery = None
        self._position = 0.0
        self._buffered_position = 0.0
        self.duration = 0.0
        self.last_saved = 0.0
        self.state = 'idle'
        self.playback_message = ''
        self.track_info = {'hwaccel': False, 'resolution': '', 'audioTracks': [], 'audioIndex': -1}
        settings = self.store.get('subtitles')
        settings = settings if isinstance(settings, dict) else {}
        self.subtitle_mode = settings.get('mode') if settings.get('mode') in ('auto', 'cpu', 'cuda') else 'auto'
        self.subtitle_language = settings.get('language') if settings.get('language') in ('', 'ja', 'en', 'ko', 'zh') else ''
        self.subtitle_models_custom_dir = str(settings.get('models_dir') or '').strip()
        raw_scale = settings.get('font_scale')
        self.subtitle_scale = float(raw_scale) if isinstance(raw_scale, (int, float)) and 0.7 <= float(raw_scale) <= 1.6 else 1.0
        self.subtitle_offset = 0.0
        self.subtitle_runtime = SubtitleRuntime(subtitle_model_path(settings_path, self.subtitle_models_custom_dir))
        self.subtitle_models_ready = models_ready(self.subtitle_runtime.root)
        self.subtitle_cache = settings_path.parent / 'subtitle-cache'
        self.subtitle_enabled = False
        self.subtitle_session = self.subtitle_hold = None
        self.subtitle_blocks = {}
        self.external_cues = ()
        self.subtitle_text = self.subtitle_status = self.subtitle_device = ''
        self.subtitle_error = False
        self.subtitle_busy = False
        self.subtitle_covered = False
        dl_settings = self.store.get('downloads')
        dl_settings = dl_settings if isinstance(dl_settings, dict) else {}
        self.download_custom_dir = str(dl_settings.get('dir') or '').strip()
        effective_dl_dir = Path(self.download_custom_dir) if self.download_custom_dir else default_download_dir()
        self.downloader = DownloadManager(
            effective_dl_dir,
            lambda event, payload: self.mailbox.put(('download', (event, payload))),
        )
        self.downloader.load_completed(dl_settings.get('completed'))
        self.window = None
        if migrated_sources:
            self.save()
        self.timer = QTimer(self)
        self.timer.setTimerType(Qt.TimerType.PreciseTimer)
        self.timer.setInterval(16)
        self.timer.timeout.connect(self.poll)
        self.frameAvailable.connect(self.poll, Qt.ConnectionType.QueuedConnection)
        self.timer.start()
        self._right_down = False
        self._normal_rate = None
        self._hold_timer = QTimer(self)
        self._hold_timer.setSingleShot(True)
        self._hold_timer.timeout.connect(self.boost)

    def boost(self):
        if self._right_down and self.state == 'playing':
            self._normal_rate = self._rate
            self.setPlaybackRate(max(self._rate, 2.0))
            self.notice.emit(f'临时 {self._rate:g}× · 松开恢复')

    def release_right(self, jump=False):
        self._hold_timer.stop()
        self._right_down = False
        if self._normal_rate is not None:
            self.setPlaybackRate(self._normal_rate)
            self._normal_rate = None
            self.notice.emit(f'已恢复 {self._rate:g}×')
        elif jump:
            self.seekBy(10)
            self.notice.emit('快进 10 秒')

    def eventFilter(self, obj, event):
        if obj is self.window:
            if event.type() == QEvent.Type.WindowDeactivate:
                self.release_right()
            elif event.type() in (QEvent.Type.KeyPress, QEvent.Type.KeyRelease) and event.key() == Qt.Key.Key_Right:
                if self._right_down:
                    if event.type() == QEvent.Type.KeyRelease and not event.isAutoRepeat():
                        self.release_right(jump=True)
                    return True
                if (event.type() == QEvent.Type.KeyPress and not event.modifiers()
                        and self.window.property('playerKeys') and self.state in ('playing', 'paused')):
                    self._right_down = True
                    self._hold_timer.start(350)
                    return True
        return super().eventFilter(obj, event)

    @Property(QObject, constant=True)
    def results(self):
        return self._results

    def _source_category(self, source):
        if source.kind == 'web' and source.url in WEB_SITES:
            return WEB_SITES[source.url].category
        if source.kind == 'plugin' and source.url in SCRIPT_PLUGINS:
            return SCRIPT_PLUGINS[source.url].category
        if source.kind == 'json':
            return 'JSON 扩展'
        return '成人影视' if is_adult_source(source) else '影视动漫'

    def _source_is_adult(self, source):
        return is_adult_source(source, self._source_category(source), self._source_scope(source))

    @Property(bool, notify=adultModeChanged)
    def adultMode(self):
        return self._adult_mode

    @Slot(bool)
    def setAdultMode(self, enabled):
        flag = bool(enabled)
        if flag == self._adult_mode:
            return
        self._adult_mode = flag
        self.adultModeChanged.emit()
        self.sourcesChanged.emit()
        self.save()
        if not flag:
            self.notice.emit('已切换至「普通模式」：仅检索常规影视与动漫片源')
        else:
            self.notice.emit('已切换至「完整模式」：已解锁全部片源与番号检索')

    @Property('QVariantList', notify=sourcesChanged)
    def sources(self):
        rows = []
        for source in self._sources:
            adult = self._source_is_adult(source)
            if adult and not self._adult_mode:
                continue
            rows.append({
                'name': source.name,
                'url': source.url,
                'kind': source.kind,
                'category': self._source_category(source),
                'adult': adult,
                'enabled': source.url not in self.disabled,
            })
        return rows

    @Property('QVariantList', notify=pluginsChanged)
    def pluginRepos(self):
        rows = []
        for url in self._repo_urls:
            cached = self._repo_cache.get(url)
            rows.append({
                'url': url,
                'name': cached['name'] if cached else (url.rsplit('/', 1)[-1] or url),
                'description': cached['description'] if cached else '',
                'count': len(cached['plugins']) if cached else 0,
                'error': self._repo_errors.get(url, ''),
                'isDefault': url == DEFAULT_REPO_URL,
            })
        return rows

    def _installed_version(self, plugin_id):
        record = self.plugin_manager.installed.get(plugin_id)
        if record:
            return str(record.get('version') or '1.0.0')
        builtin_url = find_web_url_by_plugin_id(plugin_id)
        if builtin_url and any(source.url == builtin_url for source in self._sources):
            return '1.0.0'
        return ''

    @Property('QVariantList', notify=pluginsChanged)
    def repoPlugins(self):
        rows = []
        seen = set()
        for url in self._repo_urls:
            cached = self._repo_cache.get(url)
            if not cached:
                continue
            for entry in cached['plugins']:
                if entry.id in seen:
                    continue
                seen.add(entry.id)
                installed_ver = self._installed_version(entry.id)
                has_update = bool(installed_ver) and version_tuple(entry.version) > version_tuple(installed_ver)
                rows.append({
                    'id': entry.id,
                    'name': entry.name,
                    'version': entry.version,
                    'installedVersion': installed_ver,
                    'installed': bool(installed_ver),
                    'hasUpdate': has_update,
                    'category': entry.category,
                    'scope': entry.scope,
                    'kind': entry.kind,
                    'description': entry.description,
                    'repoUrl': entry.repo_url,
                    'repoName': entry.repo_name,
                })
        for pid, record in self.plugin_manager.installed.items():
            if pid in seen:
                continue
            rows.append({
                'id': pid,
                'name': str(record.get('name') or pid),
                'version': str(record.get('version') or '1.0.0'),
                'installedVersion': str(record.get('version') or '1.0.0'),
                'installed': True,
                'hasUpdate': False,
                'category': str(record.get('category') or '扩展插件'),
                'scope': str(record.get('scope') or 'both'),
                'kind': str(record.get('kind') or 'json_plugin'),
                'description': str(record.get('description') or '已安装的本地插件'),
                'repoUrl': str(record.get('repo_url') or ''),
                'repoName': '本地已安装',
            })
        return rows

    @Property(int, notify=pluginsChanged)
    def updatablePluginCount(self):
        return sum(1 for item in self.repoPlugins if item['hasUpdate'])

    @Property(str, notify=pluginsChanged)
    def pluginFeedback(self):
        return self._plugin_feedback

    @Property(bool, notify=pluginsChanged)
    def pluginBusy(self):
        return self._plugin_busy

    @Property(int, notify=sourcesChanged)
    def enabledCount(self):
        return sum(
            source.url not in self.disabled
            for source in self._sources
            if self._adult_mode or not self._source_is_adult(source)
        )

    @Property(str, notify=sourceFeedbackChanged)
    def sourceFeedback(self):
        return self._source_feedback

    @Property(bool, notify=sourceFeedbackChanged)
    def manifestBusy(self):
        return self._manifest_busy

    @Property('QVariantMap', notify=searchChanged)
    def searchState(self):
        return dict(self._telemetry)

    @Property('QVariantList', notify=searchChanged)
    def resultFilters(self):
        return self._results.available_filters()

    @Property(str, notify=searchChanged)
    def resultFilter(self):
        return self._results.filter_name

    @Slot(str)
    def setResultFilter(self, name):
        self._results.set_filter(name)
        self.searchChanged.emit()

    def _favorite_identity(self, film):
        if not film:
            return ''
        if film.code:
            return f'fav:code:{film.code}'
        return f'fav:{film.source.url}|{film.id or title_key(film.title)}'

    @Property('QVariantMap', notify=selectionChanged)
    def selection(self):
        group = self._group
        episodes = self.lines[self.line_index][1] if self.line_index >= 0 else ()
        film = self.film
        raw_poster = (film.poster if film and film.poster else next((item.poster for item in group if item.poster), ''))
        poster_ref = (film.page_url or film.source.url) if film else ''
        poster_uri = self.poster_cache.resolve(raw_poster, poster_ref) if raw_poster else ''
        fav_id = self._favorite_identity(film)
        is_fav = bool(fav_id and any(item.get('key') == fav_id for item in self.favorites))
        cast_url = ''
        if 0 <= self.episode_index < len(episodes):
            cast_url = http_url(episodes[self.episode_index][1])
        order = self.provider_order()
        return {'key': self.selected_key, 'title': film.title if film else '',
                'code': film.code if film else '', 'year': film.year if film else '',
                'category': film.category if film else '', 'note': film.note if film else '',
                'description': film.description if film else '', 'poster': poster_uri,
                'meta': '  ·  '.join(value for value in (film.code, film.year, film.category, film.note) if value) if film else '',
                'providers': [self.provider_label(group[i]) for i in order],
                'providerIds': order, 'providerId': self.source_index,
                'sourceIndex': order.index(self.source_index) if 0 <= self.source_index < len(group) else -1,
                'lines': [name for name, _ in self.lines], 'lineIndex': self.line_index,
                'episodes': [name for name, _ in episodes], 'episodeIndex': self.episode_index,
                'pending': self.detail_pending, 'status': self.detail_status,
                'pageUrl': film.page_url if film else '',
                'isFavorite': is_fav, 'canCast': bool(cast_url)}

    @Property('QVariantMap', notify=sourceFeedbackChanged)
    def healthState(self):
        return {**self._health, 'failedCount': len(self._health_failed_urls)}

    @Property('QVariantList', notify=recentChanged)
    def recentItems(self):
        return [{k: v for k, v in entry.items() if k not in ('route', 'episode_key')} for entry in self.recent]

    @Property('QVariantList', notify=favoritesChanged)
    def favoriteItems(self):
        rows = []
        for item in self.favorites:
            raw_poster = str(item.get('poster') or '')
            src = item.get('source') or {}
            ref = str(item.get('page_url') or src.get('url') or '')
            poster_uri = self.poster_cache.resolve(raw_poster, ref) if raw_poster else ''
            rows.append({
                'key': item['key'],
                'title': item['title'],
                'note': str(item.get('note') or item.get('category') or src.get('name') or ''),
                'code': str(item.get('code') or ''),
                'poster': poster_uri,
                'sourceName': str(src.get('name') or ''),
            })
        return rows

    @Property('QVariantMap', notify=dlnaChanged)
    def dlnaState(self):
        return dict(self._dlna)

    @Property('QVariantMap', notify=mediaChanged)
    def media(self):
        stream_url = http_url(self.playing.get('address', '')) if (self.playing and not self.playing.get('local')) else ''
        can_download = bool(stream_url)
        route = self.route
        route_episodes = ()
        route_ep_idx = -1
        if route and 0 <= route.line_index < len(route.film.lines):
            route_episodes = route.film.lines[route.line_index][1]
            route_ep_idx = route.episode_index
        has_prev = len(route_episodes) > 1 and route_ep_idx > 0
        has_next = len(route_episodes) > 1 and 0 <= route_ep_idx < len(route_episodes) - 1
        next_name = route_episodes[route_ep_idx + 1][0] if has_next else ''
        return {'title': self.playing['title'] if self.playing else '', 'state': self.state,
                'duration': self.duration, 'message': self.playback_message,
                'recovering': self.recovery is not None, 'buffering': self._buffering,
                'seeking': self._seeking, 'bufferingText': self._buffering_label or '正在缓冲…',
                'engine': self.player.engine if self.player else 'libmpv',
                'decoder': self.track_info.get('decoder', ''),
                'rate': self._rate, 'switching': self._switching,
                'canSwitch': bool(route and (len(self._group) > 1 or len(route.film.lines) > 1)),
                'autoSkip': self.auto_skip, 'intro': self.intro, 'outro': self.outro,
                'canDownload': can_download, 'canCast': bool(stream_url), 'streamUrl': stream_url,
                'hasPrevEpisode': has_prev, 'hasNextEpisode': has_next,
                'nextEpisodeName': next_name,
                'episodes': [name for name, _ in route_episodes],
                'episodeIndex': route_ep_idx,
                'autoNext': self.auto_next,
                'hwaccel': bool(self.track_info.get('hwaccel')),
                'resolution': str(self.track_info.get('resolution') or ''),
                'audioTracks': list(self.track_info.get('audioTracks') or ()),
                'audioIndex': int(self.track_info.get('audioIndex', -1))}

    @Property('QVariantList', notify=downloadsChanged)
    def downloads(self):
        return self.downloader.snapshot()

    @Property(int, notify=downloadsChanged)
    def activeDownloadCount(self):
        return self.downloader.active_count()

    @Property('QVariantMap', notify=downloadsChanged)
    def downloadConfig(self):
        root = self.downloader.target_dir
        browse = root if root.is_dir() else root.parent
        return {
            'dir': str(root),
            'dirUrl': QUrl.fromLocalFile(str(browse)).toString(),
            'custom': bool(self.download_custom_dir),
        }

    @Property('QVariantMap', notify=subtitlesChanged)
    def subtitles(self):
        can_export = bool(self.external_cues or any(block.cues for block in self.subtitle_blocks.values()))
        models_dir = self.subtitle_runtime.root
        browse_dir = models_dir if models_dir.is_dir() else models_dir.parent
        return {'active': self.subtitle_enabled, 'busy': self.subtitle_busy, 'covered': self.subtitle_covered,
                'text': self.subtitle_text, 'status': self.subtitle_status, 'device': self.subtitle_device,
                'error': self.subtitle_error, 'mode': self.subtitle_mode, 'language': self.subtitle_language,
                'modelsReady': self.subtitle_models_ready, 'canExport': can_export,
                'modelsDir': str(models_dir), 'modelsDirUrl': QUrl.fromLocalFile(str(browse_dir)).toString(),
                'modelsCustom': bool(self.subtitle_models_custom_dir),
                'modelsLockedByEnv': bool(os.environ.get('FILMLIBRARY_MODELS_DIR', '').strip()),
                'offset': round(self.subtitle_offset, 2), 'fontScale': round(self.subtitle_scale, 2)}

    @Property(float, notify=positionChanged)
    def position(self):
        return self._position

    @Property(float, notify=positionChanged)
    def bufferedPosition(self):
        return self._buffered_position

    @Property(int, notify=volumeChanged)
    def volume(self):
        return self._volume

    @Property(str, notify=frameChanged)
    def frameUrl(self):
        return self._frame_url

    @Property(str, constant=True)
    def coverUrl(self):
        return QUrl.fromLocalFile(str(HERE / 'cover.png')).toString()

    @Property(str, constant=True)
    def logoUrl(self):
        return QUrl.fromLocalFile(str(HERE / 'logo.png')).toString()

    def show_feedback(self, text):
        self._source_feedback = text
        self.sourceFeedbackChanged.emit()

    @Slot(result=str)
    def providedSources(self):
        return (HERE / 'sources.json').read_text(encoding='utf-8')

    @Slot(str)
    def importSources(self, text):
        try:
            added, invalid, duplicates = import_sources(text, self._sources)
        except ValueError as error:
            self.show_feedback(str(error))
            return
        if added:
            self._sources.extend(added)
            self.sourcesChanged.emit()
            self.save()
        self.show_feedback(f'已导入 {len(added)} 个，跳过 {invalid} 个无效条目和 {duplicates} 个重复地址。')

    @Slot(str)
    def importManifest(self, value):
        if self._manifest_busy:
            return
        url = http_url(value)
        if not url:
            self.show_feedback('请输入 HTTP 或 HTTPS 清单地址。')
            return
        self._manifest_busy = True
        self.show_feedback('正在下载片源清单…')

        def download():
            try:
                self.mailbox.put(('manifest', (fetch_manifest(url), '')))
            except (ValueError, OSError) as error:
                self.mailbox.put(('manifest', ('', str(error))))

        Thread(target=download, daemon=True).start()

    @Slot('QVariantList')
    def toggleSources(self, urls):
        selected = {source.url for source in self._sources if source.url in urls}
        if selected:
            if selected <= self.disabled:
                self.disabled.difference_update(selected)
            else:
                self.disabled.update(selected)
            self.sourcesChanged.emit()
            self.save()

    @Slot('QVariantList')
    def removeSources(self, urls):
        targets = set(urls)
        for pid, record in list(self.plugin_manager.installed.items()):
            if record.get('source_url') in targets:
                self.plugin_manager.uninstall(pid)
        self._sources = [source for source in self._sources if source.url not in targets]
        self.disabled.difference_update(targets)
        self.sourcesChanged.emit()
        self.pluginsChanged.emit()
        self.save()

    @Slot(str)
    def probeSource(self, url):
        source = next((item for item in self._sources if item.url == url), None)
        if source is None:
            self.show_feedback('请选中一个片源后再检测。')
            return
        self.show_feedback(f'正在检测 {source.name}…')

        def probe():
            try:
                text = f'{source.name} · {probe_source(source)}'
            except (ValueError, OSError) as error:
                text = f'{source.name} · {error}'
            self.mailbox.put(('probe', text))

        Thread(target=probe, daemon=True).start()

    @Slot()
    def probeAllSources(self):
        if self._health['busy']:
            return
        active = [source for source in self._sources if source.url not in self.disabled]
        if not active:
            self.show_feedback('当前没有已启用的片源可检测。')
            return
        self.stop_health.set()
        self.stop_health = Event()
        stopped = self.stop_health
        self._health_failed_urls.clear()
        self._health = {'busy': True, 'done': 0, 'total': len(active), 'ok': 0, 'failed': 0}
        self.show_feedback(f'正在批量检测 {len(active)} 个已启用片源…')
        pending = SimpleQueue()
        for source in active:
            pending.put(source)

        def worker():
            while not stopped.is_set():
                try:
                    source = pending.get_nowait()
                except Empty:
                    return
                try:
                    probe_source(source)
                    error = ''
                except (ValueError, OSError) as failure:
                    error = str(failure)
                except Exception:
                    error = '接口检测遇到异常。'
                if not stopped.is_set():
                    self.mailbox.put(('health_item', (stopped, source.url, error)))

        for _ in range(min(6, len(active))):
            Thread(target=worker, daemon=True).start()

    @Slot()
    def disableFailedSources(self):
        targets = {url for url in self._health_failed_urls if url not in self.disabled}
        if not targets:
            self.show_feedback('当前没有需要停用的失效片源。')
            return
        self.disabled.update(targets)
        self._health_failed_urls.clear()
        self.sourcesChanged.emit()
        self.save()
        self.show_feedback(f'已一键停用 {len(targets)} 个失效片源，搜索将明显更快。')

    def show_plugin_feedback(self, text):
        self._plugin_feedback = text
        self.pluginsChanged.emit()

    @Slot()
    def refreshRepos(self):
        if self._plugin_busy:
            return
        urls = list(self._repo_urls)
        if not urls:
            self.show_plugin_feedback('请先添加插件仓库地址。')
            return
        self._plugin_busy = True
        self.show_plugin_feedback('正在同步插件仓库…')

        def worker():
            results = {}
            errors = {}
            for url in urls:
                try:
                    results[url] = fetch_repo(url)
                except ValueError as error:
                    errors[url] = str(error)
            self.mailbox.put(('repos_refreshed', (results, errors)))

        Thread(target=worker, daemon=True).start()

    @Slot(str)
    def addRepo(self, value):
        if self._plugin_busy:
            return
        candidates = resolve_repo_candidates(value)
        if not candidates:
            self.show_plugin_feedback('请输入仓库短代码（如 official、cxxx）、GitHub 仓库（作者/仓库名）或 repo.json 链接。')
            return
        for candidate in candidates:
            if candidate in self._repo_urls:
                self.show_plugin_feedback('该插件仓库已存在，正在同步最新插件…')
                self.refreshRepos()
                return
        self._plugin_busy = True
        self.show_plugin_feedback('正在解析并拉取插件仓库…')

        def worker():
            last_error = '无法读取该插件仓库。'
            for candidate in candidates:
                try:
                    repo = fetch_repo(candidate)
                    self.mailbox.put(('repo_added', (candidate, repo, '')))
                    return
                except ValueError as error:
                    last_error = str(error)
            self.mailbox.put(('repo_added', (candidates[0], None, last_error)))

        Thread(target=worker, daemon=True).start()

    @Slot(str)
    def removeRepo(self, url):
        if url == DEFAULT_REPO_URL or url not in self._repo_urls:
            return
        self._repo_urls = [item for item in self._repo_urls if item != url]
        self._repo_cache.pop(url, None)
        self._repo_errors.pop(url, None)
        self.save()
        self.show_plugin_feedback('已移除该插件仓库。')

    def _find_repo_entry(self, repo_url, plugin_id):
        cached = self._repo_cache.get(repo_url)
        if cached:
            for entry in cached['plugins']:
                if entry.id == plugin_id:
                    return entry
        for data in self._repo_cache.values():
            for entry in data['plugins']:
                if entry.id == plugin_id:
                    return entry
        return None

    @Slot(str, str)
    def installPlugin(self, repo_url, plugin_id):
        if self._plugin_busy:
            return
        entry = self._find_repo_entry(repo_url, plugin_id)
        if entry is None:
            self.show_plugin_feedback('未找到对应的插件信息，请先刷新仓库。')
            return
        self._plugin_busy = True
        self.show_plugin_feedback(f'正在安装 {entry.name} v{entry.version}…')

        def worker():
            try:
                old_url, source = self.plugin_manager.install(entry)
                self.mailbox.put(('plugin_installed', (entry, old_url, source, '')))
            except (OSError, ValueError) as error:
                self.mailbox.put(('plugin_installed', (entry, '', None, str(error))))

        Thread(target=worker, daemon=True).start()

    @Slot()
    def updateAllPlugins(self):
        if self._plugin_busy:
            return
        entries = []
        for item in self.repoPlugins:
            if item['hasUpdate']:
                entry = self._find_repo_entry(item['repoUrl'], item['id'])
                if entry:
                    entries.append(entry)
        if not entries:
            self.show_plugin_feedback('所有已安装插件均为最新版本。')
            return
        self._plugin_busy = True
        self.show_plugin_feedback(f'正在更新 {len(entries)} 个插件…')

        def worker():
            updated = []
            failures = []
            for entry in entries:
                try:
                    old_url, source = self.plugin_manager.install(entry)
                    updated.append((entry, old_url, source))
                except (OSError, ValueError) as error:
                    failures.append(f'{entry.name}：{error}')
            self.mailbox.put(('plugins_updated', (updated, failures)))

        Thread(target=worker, daemon=True).start()

    @Slot(str)
    def uninstallPlugin(self, plugin_id):
        if self._plugin_busy:
            return
        removed_url = self.plugin_manager.uninstall(plugin_id)
        if removed_url:
            self._sources = [source for source in self._sources if source.url != removed_url]
            self.disabled.discard(removed_url)
            self.sourcesChanged.emit()
            self.save()
        self.show_plugin_feedback(f'已卸载插件 {plugin_id}。')

    def _upsert_plugin_source(self, old_url, source):
        if old_url and old_url != source.url:
            if old_url in self.disabled:
                self.disabled.discard(old_url)
                self.disabled.add(source.url)
            self._sources = [item for item in self._sources if item.url != old_url]
        replaced = False
        for i, existing in enumerate(self._sources):
            if existing.url == source.url:
                self._sources[i] = source
                replaced = True
                break
        if not replaced:
            self._sources.append(source)
        self.disabled.discard(source.url)

    def _source_scope(self, source):
        if source.kind == 'web' and source.url in WEB_SITES:
            return WEB_SITES[source.url].scope
        if source.kind == 'plugin' and source.url in SCRIPT_PLUGINS:
            return SCRIPT_PLUGINS[source.url].scope
        return 'both'

    @Slot(str, result=bool)
    @Slot(str, str, result=bool)
    def runSearch(self, query, mode='auto'):
        query = clean_query(query)
        if not title_key(query):
            self.notice.emit('请输入片名。' if not self._adult_mode else '请输入片名或番号。')
            return False
        if not self._adult_mode and mode == 'code':
            mode = 'auto'
        code = normalize_code(query) if (self._adult_mode and mode != 'title') else ''
        if mode == 'code' and not code:
            self.notice.emit('请输入完整番号，例如 ABC-123。')
            return False
        if mode == 'auto' and not query.isupper() and any(char.isspace() for char in query) and not code.startswith('FC2-PPV-'):
            code = ''
        active = [
            source for source in self._sources
            if source.url not in self.disabled
            and (self._adult_mode or not self._source_is_adult(source))
            and (
                source.kind not in ('web', 'plugin')
                or (code and self._source_scope(source) in ('code', 'both'))
                or (not code and self._source_scope(source) in ('title', 'both'))
            )
        ]
        if code:
            active.sort(key=lambda source: (source.kind not in ('web', 'plugin'), self._source_scope(source) != 'code'))
        if not active:
            self.notice.emit('请先启用至少一个片源。')
            return False
        self.stop_search.set()
        self.stop_search = Event()
        self.search_id += 1
        self._results.reset(query, code)
        if not self.route:
            self.selectFilm('')
        self._telemetry = {'busy': True, 'done': 0, 'total': len(active), 'errors': 0,
                           'searched': True, 'code': self._results.code, 'failures': {}}
        self.searchChanged.emit()
        pending = SimpleQueue()
        for source in active:
            pending.put(source)
        for _ in range(min(6, len(active))):
            Thread(target=self.search_queue, args=(pending, query, code, self.search_id, self.stop_search), daemon=True).start()
        return True

    @Slot()
    def clearSearch(self):
        self.stop_search.set()
        self.stop_search = Event()
        self.search_id += 1
        self._results.reset('', '')
        if not self.route:
            self.selectFilm('')
        self._telemetry = {'busy': False, 'done': 0, 'total': 0, 'errors': 0,
                           'searched': False, 'code': '', 'failures': {}}
        self.searchChanged.emit()

    def search_queue(self, pending, query, code, search_id, stopped):
        while not stopped.is_set():
            try:
                source = pending.get_nowait()
            except Empty:
                return
            try:
                films, error = search(source, query, code=code, stopped=stopped), ''
            except (OSError, ValueError) as failure:
                films, error = [], str(failure)
            except Exception:
                films, error = [], '片源查询遇到异常。'
            self.mailbox.put(('results', (search_id, source.url, films, error)))

    def accept_results(self, search_id, source_url, films, error):
        if search_id != self.search_id:
            return
        for film in films:
            self._results.add(film)
        state = self._telemetry
        state['done'] += 1
        if error:
            state['errors'] += 1
            state['failures'][source_url] = error
        state['busy'] = state['done'] < state['total']
        self.searchChanged.emit()
        if self.selected_key:
            self.selectionChanged.emit()
            self.schedule_probes()

    @Slot(str)
    def selectFilm(self, key):
        self.cancelSwitch()
        self.workers.generation += 1
        self._probed.clear()
        self._probe_at = 0
        self._auto_play_detail_id = 0
        self._pending_switch_episode = None
        self.selected_key = key if key in self._results.groups else ''
        self._group = self._results.groups.get(self.selected_key, [])
        group = self._group
        preferred = next((index for index, film in enumerate(group) if not film.page_url), 0)
        self.selectSource(preferred if group else -1)

    @Slot(int)
    def selectSource(self, index):
        if not self._group:
            self._group = self._results.groups.get(self.selected_key, [])
        group = self._group
        self.stop_detail.set()
        self.stop_detail = Event()
        self.detail_id += 1
        if self._auto_play_detail_id != self.detail_id:
            self._auto_play_detail_id = 0
            self._pending_switch_episode = None
        self.source_index = index if 0 <= index < len(group) else -1
        self.film = group[index] if self.source_index >= 0 else None
        self.lines = ()
        self.line_index = self.episode_index = -1
        self.detail_status = ''
        self.detail_pending = False
        if self.film:
            if self.film.lines:
                self.accept_detail(self.detail_id, self.film, '')
                return
            self.detail_pending = True
            Thread(target=self.load_detail, args=(self.detail_id, self.film, self.stop_detail), daemon=True).start()
        self.selectionChanged.emit()

    @Slot(int)
    def switchSource(self, index):
        group = self._group
        if not (0 <= index < len(group)):
            return
        if self.state == 'idle':
            self.selectSource(index)
            return
        if not self.route or self._switching or self.recovery:
            return
        self.begin_switch()
        self._pending_switch_episode = episode_key(self.route.episode[0])
        self._auto_play_detail_id = self.detail_id + 1
        self.selectSource(index)

    @Slot(int)
    def switchLine(self, index):
        if self.state == 'idle':
            self.selectLine(index)
            return
        if not self.route or self._switching or self.recovery or not 0 <= index < len(self.lines):
            return
        matched = matching_index(self.lines[index][1], episode_key(self.route.episode[0]))
        if matched < 0:
            self.notice.emit('线路缺少当前集，已保留原线路。')
            self.selectionChanged.emit()
            return
        self.begin_switch()
        self.line_index, self.episode_index = index, matched
        self.selectionChanged.emit()
        self.playSelection()

    @Slot()
    def openSourcePage(self):
        if self.film and self.film.page_url:
            if not QDesktopServices.openUrl(QUrl(self.film.page_url)):
                self.notice.emit('无法打开来源网页。')

    def load_detail(self, detail_id, film, stopped):
        try:
            updated = details(film, stopped=stopped)
            if not stopped.is_set():
                self.mailbox.put(('detail', (detail_id, updated, '')))
        except (ValueError, OSError) as error:
            if not stopped.is_set():
                self.mailbox.put(('detail', (detail_id, None, str(error))))
        except Exception:
            if not stopped.is_set():
                self.mailbox.put(('detail', (detail_id, None, '获取播放线路时遇到异常。')))

    def accept_detail(self, detail_id, film, error):
        if detail_id != self.detail_id:
            return
        auto_play = (self._auto_play_detail_id == detail_id)
        ep_key = self._pending_switch_episode if auto_play else None
        self.detail_pending = False
        self.detail_status = error
        self._auto_play_detail_id = 0
        self._pending_switch_episode = None
        if film:
            self.film = film
            self.lines = film.lines
            if 0 <= self.source_index < len(self._group):
                self._group[self.source_index] = film
            choices = [(i, matching_index(episodes, ep_key)) for i, (_, episodes) in enumerate(self.lines)]
            choices = [(i, j) for i, j in choices if j >= 0]
            if choices:
                self.line_index, self.episode_index = min(choices, key=lambda pair:
                    not is_direct_media(self.lines[pair[0]][1][pair[1]][1]))
                self.schedule_probes()
                self.selectionChanged.emit()
                if auto_play:
                    self.playSelection()
                return
        self.detail_status = error or ('该片源缺少当前集。' if auto_play else '暂无可播放线路。')
        if auto_play:
            self.cancelSwitch(self.detail_status)
        self.selectionChanged.emit()

    @Slot(int)
    def selectLine(self, index):
        self.line_index = index if 0 <= index < len(self.lines) else -1
        self.episode_index = 0 if self.line_index >= 0 and self.lines[self.line_index][1] else -1
        self.schedule_probes()
        self.selectionChanged.emit()

    @Slot(int)
    def selectEpisode(self, index):
        if self.line_index >= 0 and 0 <= index < len(self.lines[self.line_index][1]):
            self.episode_index = index
            self.schedule_probes()
            self.selectionChanged.emit()

    @Slot(int)
    def playEpisode(self, index):
        if self.line_index >= 0 and 0 <= index < len(self.lines[self.line_index][1]):
            self.episode_index = index
            self.schedule_probes()
            self.selectionChanged.emit()
            self.playSelection()

    @Slot()
    def playSelection(self):
        if self.film is None or min(self.line_index, self.episode_index) < 0:
            return
        self.play_route(EpisodeRoute(self.selected_key, self.film, self.line_index, self.episode_index))

    @Slot(int)
    def playRouteEpisode(self, index):
        self.cancelSwitch()
        route = self.route
        if not route or not (0 <= route.line_index < len(route.film.lines)):
            return
        episodes = route.film.lines[route.line_index][1]
        if not (0 <= index < len(episodes)):
            return
        if self.film == route.film and self.line_index == route.line_index:
            self.episode_index = index
            self.schedule_probes()
            self.selectionChanged.emit()
        self.play_route(EpisodeRoute(route.film_key, route.film, route.line_index, index))

    @Slot()
    def playNextEpisode(self):
        if self.route:
            self.playRouteEpisode(self.route.episode_index + 1)

    @Slot()
    def playPrevEpisode(self):
        if self.route:
            self.playRouteEpisode(self.route.episode_index - 1)

    @Slot(bool)
    def setAutoNextEnabled(self, enabled):
        self.auto_next = bool(enabled)
        self.save()
        self.mediaChanged.emit()

    @Slot()
    def toggleFavorite(self):
        film = self.film
        if not film:
            return
        key = self._favorite_identity(film)
        if any(item.get('key') == key for item in self.favorites):
            self.favorites = [item for item in self.favorites if item.get('key') != key]
            self.notice.emit(f'已取消收藏 · {film.title}')
        else:
            group = self._group
            poster = film.poster or next((item.poster for item in group if item.poster), '')
            record = {
                'key': key,
                'title': film.title,
                'id': film.id,
                'year': film.year,
                'category': film.category,
                'note': film.note,
                'description': film.description,
                'code': film.code,
                'page_url': film.page_url,
                'poster': poster,
                'source': asdict(film.source),
            }
            self.favorites = [record, *(item for item in self.favorites if item.get('key') != key)][:48]
            self.notice.emit(f'已加入收藏 · {film.title}')
        self.favoritesChanged.emit()
        self.selectionChanged.emit()
        self.save()

    @Slot(str)
    def openFavorite(self, fav_key):
        record = next((item for item in self.favorites if item.get('key') == fav_key), None)
        if not record:
            return
        src_data = record.get('source') or {}
        url = str(src_data.get('url') or '').strip()
        name = str(src_data.get('name') or '').strip()
        if not url or not name:
            return
        source = next((s for s in self._sources if s.url == url), None) or Source(
            name=name,
            url=url,
            kind=str(src_data.get('kind') or 'maccms'),
            detail_url=str(src_data.get('detail_url') or ''),
        )
        film = Film(
            source=source,
            id=str(record.get('id') or ''),
            title=str(record.get('title') or ''),
            year=str(record.get('year') or ''),
            category=str(record.get('category') or ''),
            note=str(record.get('note') or ''),
            description=str(record.get('description') or ''),
            lines=(),
            code=str(record.get('code') or ''),
            page_url=str(record.get('page_url') or ''),
            poster=str(record.get('poster') or ''),
        )
        group_key = f'code:{film.code}' if film.code else json.dumps((title_key(film.title), film.year), ensure_ascii=False)
        if group_key not in self._results.groups:
            self._results.groups[group_key] = [film]
        elif not any(item.source.url == film.source.url and item.id == film.id for item in self._results.groups[group_key]):
            self._results.groups[group_key].insert(0, film)
        self.selected_key = group_key
        self._group = self._results.groups[group_key]
        idx = next((i for i, item in enumerate(self._results.groups[group_key]) if item.source.url == film.source.url and item.id == film.id), 0)
        self.selectSource(idx)

    @Slot(str)
    def removeFavorite(self, fav_key):
        self.favorites = [item for item in self.favorites if item.get('key') != fav_key]
        self.favoritesChanged.emit()
        self.selectionChanged.emit()
        self.save()

    @Slot()
    def clearFavorites(self):
        if not self.favorites:
            return
        self.favorites = []
        self.favoritesChanged.emit()
        self.selectionChanged.emit()
        self.save()

    def _current_cast_target(self):
        if self.playing and not self.playing.get('local'):
            url = http_url(self.playing.get('address', ''))
            if url:
                return url, str(self.playing.get('title') or 'Vesper')
        if self.film and 0 <= self.line_index < len(self.lines):
            episodes = self.lines[self.line_index][1]
            if 0 <= self.episode_index < len(episodes):
                ep_label, raw_url = episodes[self.episode_index]
                url = http_url(raw_url)
                if url:
                    title = self.film.title if len(episodes) <= 1 else f'{self.film.title} · {ep_label}'
                    return url, title
        return '', ''

    @Slot()
    def copyCurrentStreamUrl(self):
        url, _ = self._current_cast_target()
        if not url:
            self.notice.emit('当前没有可复制的在线视频流直链。')
            return
        clipboard = QGuiApplication.clipboard()
        if clipboard:
            clipboard.setText(url)
            self.notice.emit('已复制视频流直链到剪贴板')

    @Slot()
    def discoverDlnaDevices(self):
        if self._dlna['busy']:
            return
        self._dlna = {**self._dlna, 'busy': True, 'feedback': '正在扫描局域网电视 / 投屏设备…'}
        self.dlnaChanged.emit()

        def worker():
            try:
                devices = [d.to_dict() for d in discover_renderers(timeout=1.8)]
                self.mailbox.put(('dlna_devices', (devices, '')))
            except Exception as error:
                self.mailbox.put(('dlna_devices', ([], str(error) or '扫描投屏设备失败')))

        Thread(target=worker, daemon=True).start()

    @Slot(str)
    def castCurrentToDlna(self, control_url):
        url, title = self._current_cast_target()
        if not url:
            self.notice.emit('请先选择或播放在线剧集后再投屏。')
            return
        target = next((d for d in self._dlna['devices'] if d['controlUrl'] == control_url), None)
        dev_name = target['name'] if target else '投屏设备'
        self._dlna = {**self._dlna, 'busy': True, 'feedback': f'正在推送视频流至 {dev_name}…'}
        self.dlnaChanged.emit()

        def worker():
            try:
                cast_to_renderer(control_url, url, title)
                self.mailbox.put(('dlna_cast', (dev_name, '')))
            except Exception as error:
                self.mailbox.put(('dlna_cast', (dev_name, str(error) or '投屏发送失败')))

        Thread(target=worker, daemon=True).start()

    def _cross_episode_key(self, route):
        if not route:
            return ''
        ep_label = route.episode[0]
        film = route.film
        return json.dumps([film.code or title_key(film.title), film.year, episode_key(ep_label)], ensure_ascii=False)

    def play_route(self, route, recovery=None):
        film = route.film
        episode, url = route.episode
        line = film.lines[route.line_index][0]
        identity = '|'.join((film.source.url, film.id or film.title, line, str(route.episode_index), episode))
        resume_at = None
        if recovery is None:
            cross_key = self._cross_episode_key(route)
            if self._switching and self.route:
                resume_at = self._position
            elif cross_key in self.episode_positions:
                resume_at = self.episode_positions[cross_key]
        self.start_playback(
            url, f'{film.title} · {episode}',
            identity=identity, route=route, recovery=recovery, resume_at=resume_at,
        )

    @Slot()
    def downloadSelection(self):
        if not (self.film and 0 <= self.line_index < len(self.lines)):
            return
        episodes = self.lines[self.line_index][1]
        if not (0 <= self.episode_index < len(episodes)):
            return
        ep_label, url = episodes[self.episode_index]
        clean_url = http_url(url)
        if not clean_url:
            self.notice.emit('当前剧集没有可下载的 HTTP(S) 播放地址。')
            return
        referer = dict(self.film.stream_referers).get(url, '') or self.film.page_url or ''
        title = self.film.title if len(episodes) <= 1 else f'{self.film.title} - {ep_label}'
        _, added = self.downloader.enqueue(title, clean_url, referer)
        self.notice.emit(f'已加入下载队列 · {title}' if added else f'该视频已在下载队列中 · {title}')

    @Slot('QVariantList')
    def downloadEpisodes(self, indices):
        if not (self.film and 0 <= self.line_index < len(self.lines)):
            return
        episodes = self.lines[self.line_index][1]
        added_count = 0
        skipped = 0
        seen = set()
        for raw in indices or ():
            try:
                idx = int(raw)
            except (TypeError, ValueError):
                continue
            if idx in seen or not (0 <= idx < len(episodes)):
                continue
            seen.add(idx)
            ep_label, url = episodes[idx]
            clean_url = http_url(url)
            if not clean_url:
                continue
            referer = dict(self.film.stream_referers).get(url, '') or self.film.page_url or ''
            title = self.film.title if len(episodes) <= 1 else f'{self.film.title} - {ep_label}'
            _, added = self.downloader.enqueue(title, clean_url, referer)
            if added:
                added_count += 1
            else:
                skipped += 1
        if added_count:
            extra = f'（{skipped} 集已在队列中）' if skipped else ''
            self.notice.emit(f'已将 {added_count} 集加入下载队列{extra}')
        elif skipped:
            self.notice.emit(f'所选 {skipped} 集均已在下载队列中')
        else:
            self.notice.emit('未找到可下载的有效剧集地址。')

    @Slot()
    def downloadPlaying(self):
        if not self.playing or self.playing.get('local'):
            self.notice.emit('本地视频无需下载。')
            return
        clean_url = http_url(self.playing.get('address', ''))
        if not clean_url:
            self.notice.emit('当前播放地址不支持下载。')
            return
        title = self.playing.get('title') or '未命名视频'
        referer = str(self.playing.get('referer') or '')
        _, added = self.downloader.enqueue(title, clean_url, referer)
        self.notice.emit(f'已加入下载队列 · {title}' if added else f'该视频已在下载队列中 · {title}')

    @Slot(str, str, result=bool)
    def downloadUrl(self, value, title=''):
        clean_url = http_url(value)
        if not clean_url:
            self.notice.emit('请输入有效的 HTTP 或 HTTPS 视频地址。')
            return False
        name = str(title or '').strip() or Path(clean_url.split('?', 1)[0]).stem or '下载视频'
        _, added = self.downloader.enqueue(name, clean_url)
        self.notice.emit(f'已加入下载队列 · {name}' if added else f'该链接已在下载队列中 · {name}')
        return True

    @Slot(str)
    def cancelDownload(self, item_id):
        if self.downloader.cancel(item_id):
            self.notice.emit('已取消下载任务。')

    @Slot(str)
    def retryDownload(self, item_id):
        if self.downloader.retry(item_id):
            self.notice.emit('已重新加入下载队列。')

    @Slot(str)
    def removeDownload(self, item_id):
        if self.downloader.remove(item_id):
            self.save()

    @Slot()
    def clearFinishedDownloads(self):
        self.downloader.clear_finished()
        self.save()

    @Slot(str, result=bool)
    def setDownloadDir(self, value):
        raw = str(value or '').strip()
        if raw.startswith('file:'):
            raw = QUrl(raw).toLocalFile().strip()
        if not raw:
            self.notice.emit('下载目录路径不能为空。')
            return False
        try:
            target = Path(raw).expanduser()
            if target.exists() and not target.is_dir():
                self.notice.emit('请选择文件夹路径，而不是单个文件。')
                return False
            target = target.resolve() if target.exists() else target
        except OSError:
            self.notice.emit('下载目录路径无效。')
            return False
        self.download_custom_dir = str(target)
        self.downloader.set_target_dir(target)
        self.save()
        self.downloadsChanged.emit()
        self.notice.emit(f'下载目录已设为：{target}')
        return True

    @Slot()
    def resetDownloadDir(self):
        self.download_custom_dir = ''
        target = default_download_dir()
        self.downloader.set_target_dir(target)
        self.save()
        self.downloadsChanged.emit()
        self.notice.emit(f'已恢复默认下载目录：{target}')

    @Slot()
    def openDownloadDir(self):
        root = self.downloader.target_dir
        try:
            root.mkdir(parents=True, exist_ok=True)
            QDesktopServices.openUrl(QUrl.fromLocalFile(str(root)))
        except OSError:
            self.notice.emit(f'无法创建或打开目录：{root}')

    @Slot(str)
    def revealDownloadedFile(self, path):
        if not path or not reveal_in_explorer(path):
            self.openDownloadDir()

    @Slot(str)
    def playDownloadedFile(self, path):
        target = Path(str(path or ''))
        if not target.is_file():
            self.notice.emit('文件已不存在或已移动。')
            return
        self.start_playback(str(target), target.stem, local=True)

    @Slot(QUrl)
    def openFile(self, url):
        path = url.toLocalFile()
        if path:
            self.start_playback(path, Path(path).stem, local=True)

    @Slot(str, result=bool)
    def openLink(self, value):
        url = http_url(value)
        if not url:
            return False
        self.start_playback(url, '播放链接')
        return True

    @Slot(QUrl)
    def exportConfig(self, url):
        path = url.toLocalFile() if isinstance(url, QUrl) else str(url or '')
        if not path:
            return
        payload = {
            'schema': 'muvio_backup_v1',
            'exportedAt': datetime.now(timezone.utc).isoformat(),
            'adultMode': self._adult_mode,
            'sources': [
                {
                    **asdict(source),
                    'category': self._source_category(source),
                    'scope': self._source_scope(source),
                    'enabled': source.url not in self.disabled,
                }
                for source in self._sources
            ],
            'disabled': sorted(self.disabled),
            'favorites': self.favorites[:48],
            'recent': self.recent[:16],
            'history': dict(list(self.history.items())[-300:]),
        }
        try:
            target = Path(path)
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding='utf-8')
            self.notice.emit(f'已导出配置备份 · {target.name}')
        except OSError as error:
            self.notice.emit(f'导出配置失败：{error}')

    @Slot(QUrl)
    def importConfig(self, url):
        path = url.toLocalFile() if isinstance(url, QUrl) else str(url or '')
        if not path:
            return
        try:
            data = json.loads(Path(path).read_text(encoding='utf-8-sig'))
            if not isinstance(data, dict):
                raise ValueError('备份文件格式无效。')
        except (OSError, ValueError) as error:
            self.notice.emit(f'导入配置失败：{error}')
            return

        added_sources = 0
        raw_sources = data.get('sources')
        if isinstance(raw_sources, list) and raw_sources:
            try:
                added, _, _ = import_sources(json.dumps({'sources': raw_sources}, ensure_ascii=False), self._sources)
                if added:
                    self._sources.extend(added)
                    added_sources = len(added)
            except ValueError:
                pass
            for item in raw_sources:
                if isinstance(item, dict) and isinstance(item.get('url'), str):
                    clean = http_url(item['url'])
                    if clean and item.get('enabled') is False:
                        self.disabled.add(clean)
        raw_disabled = data.get('disabled')
        if isinstance(raw_disabled, list):
            for u in raw_disabled:
                if isinstance(u, str) and u.strip():
                    self.disabled.add(u.strip())

        added_favs = 0
        raw_favs = data.get('favorites')
        if isinstance(raw_favs, list):
            existing_favs = {item.get('key') for item in self.favorites}
            merged_favs = list(self.favorites)
            for item in raw_favs:
                if not isinstance(item, dict):
                    continue
                key = str(item.get('key') or '').strip()
                title = str(item.get('title') or '').strip()
                src = item.get('source')
                if key and title and isinstance(src, dict) and key not in existing_favs:
                    existing_favs.add(key)
                    merged_favs.insert(0, {
                        'key': key,
                        'title': title,
                        'id': str(item.get('id') or item.get('filmId') or ''),
                        'year': str(item.get('year') or ''),
                        'category': str(item.get('category') or ''),
                        'note': str(item.get('note') or ''),
                        'description': str(item.get('description') or ''),
                        'code': str(item.get('code') or ''),
                        'page_url': str(item.get('page_url') or item.get('pageUrl') or ''),
                        'poster': str(item.get('poster') or ''),
                        'source': {
                            'name': str(src.get('name') or ''),
                            'url': str(src.get('url') or ''),
                            'kind': str(src.get('kind') or 'maccms'),
                            'detail_url': str(src.get('detail_url') or src.get('detailUrl') or ''),
                        },
                    })
                    added_favs += 1
            self.favorites = merged_favs[:48]

        raw_hist = data.get('history')
        if isinstance(raw_hist, dict):
            for k, v in raw_hist.items():
                if isinstance(k, str) and isinstance(v, (int, float)) and v > 0:
                    self.history[k] = float(v)
        raw_recent = data.get('recent')
        if isinstance(raw_recent, list):
            seen_recent = {item.get('key') for item in self.recent}
            for item in raw_recent:
                if isinstance(item, dict) and isinstance(item.get('key'), str) and isinstance(item.get('title'), str) and isinstance(item.get('address'), str):
                    if item['key'] not in seen_recent:
                        seen_recent.add(item['key'])
                        self.recent.append(item)
            self.recent = self.recent[:16]

        if isinstance(data.get('adultMode'), bool):
            self._adult_mode = data['adultMode']
            self.adultModeChanged.emit()

        self.sourcesChanged.emit()
        self.favoritesChanged.emit()
        self.recentChanged.emit()
        self.save()
        self.notice.emit(f'已导入配置：新增 {added_sources} 个片源、{added_favs} 条收藏')

    @Slot(str, result='QVariantMap')
    def inspectFilm(self, key):
        group = self._results.groups.get(key, [])
        if not group:
            return {}
        film = group[0]
        return dict(title=film.title, meta=' · '.join(filter(None, [film.year, film.category, film.note])),
                    description=next((f.description for f in group if f.description), ''),
                    providers='、'.join(item.source.name for item in group))

    def schedule_probes(self):
        if self.film and self.line_index >= 0 and self.episode_index >= 0:
            key = episode_key(self.lines[self.line_index][1][self.episode_index][0])
            if self._probe_key != key:
                self._probe_key = key
                self.workers.generation += 1
                self._probed.clear()
            self._probe_at = monotonic() + .65

    def probe_batch(self):
        self._probe_at = 0
        self._samples = {k: v for k, v in self._samples.items() if monotonic() - v[0] <= 300}
        for film in self._group:
            k = source_key(film)
            if k in self._probed or film.source.url in self.disabled:
                continue
            if self.route and k == source_key(self.route.film) and self.state in ('playing', 'paused'):
                continue
            self._probed.add(k)
            self.workers.submit(self.workers.probes, (self.workers.generation, film, self._probe_key))

    def provider_order(self):
        def rank(i):
            stamp, delay = self._samples.get((source_key(self._group[i]), self._probe_key), (0, None))
            if monotonic() - stamp > 300 or not stamp:
                return 1, 0
            return (2, 0) if delay is None else (0, delay)
        return sorted(range(len(self._group)), key=rank)

    def provider_label(self, film):
        stamp, delay = self._samples.get((source_key(film), self._probe_key), (0, None))
        if not stamp or monotonic() - stamp > 300:
            return film.source.name
        return film.source.name + (' · 未通过' if delay is None else f' · {delay:.1f}s')

    @Slot()
    def bestSource(self):
        if not self.route or self._switching:
            return
        for i in self.provider_order():
            film = self._group[i]
            if film.source.url in self.disabled or source_key(film) == source_key(self.route.film):
                continue
            stamp, delay = self._samples.get((source_key(film), self._probe_key), (0, None))
            if stamp and monotonic() - stamp < 300 and delay is None:
                continue
            self.switchSource(i)
            return
        for i, (_, episodes) in enumerate(self.route.film.lines):
            if i != self.route.line_index and matching_index(episodes, episode_key(self.route.episode[0])) >= 0:
                self.switchLine(i)
                return
        self.notice.emit('没有其他可用的同集线路。')

    def restore_selection(self, route):
        self.selected_key = route.film_key
        self.film, self.lines = route.film, route.film.lines
        self.line_index, self.episode_index = route.line_index, route.episode_index
        self.source_index = next((i for i, f in enumerate(self._group)
                                  if source_key(f) == source_key(route.film)), -1)
        self.detail_status, self.detail_pending = '', False
        self.route_selection = self.selection_stamp()
        self.schedule_probes()
        self.selectionChanged.emit()

    def begin_switch(self):
        self._switching = True
        self._switch_started = monotonic()
        if self.player and self.state == 'playing':
            self.player.commands.put(('pause', True))
        self.mediaChanged.emit()

    @Slot()
    def cancelSwitch(self, reason=''):
        if not self._switching:
            return
        self._switching = False
        self.stop_detail.set()
        self.detail_id += 1
        self._auto_play_detail_id = 0
        if self._candidate:
            self._candidate[0].stop()
            self._candidate = None
        if reason and self.film:
            self._samples[source_key(self.film), self._probe_key] = monotonic(), None
        if self.route:
            self.restore_selection(self.route)
        if self.player and self.state == 'playing':
            self.player.commands.put(('pause', False))
        self.mediaChanged.emit()
        if reason:
            self.notice.emit(reason + ' 已保留原线路。')

    def poll_switch(self):
        if monotonic() - self._switch_started > 25:
            self.cancelSwitch('切换超时。')
            return
        if not self._candidate:
            return
        player, params, events = self._candidate
        while not player.events.empty():
            kind, value = player.events.get_nowait()
            if kind in ('error', 'ended', 'seek_failed'):
                self.cancelSwitch('新线路无法在当前进度播放。')
                return
            if kind == 'ready' and player.start_at > 0 and player.start_at >= value - 1:
                self.cancelSwitch('新线路时长不足。')
                return
            events.append((kind, value))
        if player.frames.empty():
            return
        paused = self.state == 'paused'
        self._switching = False
        self._candidate = None
        if player.volume != self._volume:
            player.commands.put(('volume', self._volume))
        if player.rate != self._rate:
            player.commands.put(('rate', self._rate))
        self.start_playback(**params, prepared=player)
        self._opened_at = self._switch_started
        self._samples[source_key(self.route.film), self._probe_key] = monotonic(), monotonic() - self._opened_at
        for kind, value in events:
            self.playback_event(kind, value)
        if paused:
            self.set_paused(True)
        elif self.state == 'playing':
            player.commands.put(('pause', False))
        self.restore_selection(self.route)
        self.notice.emit(f'已切换至 {self.film.source.name} · {self.route.episode[0]}')

    @Property(str, notify=thumbnailChanged)
    def thumbnailUrl(self):
        return self._thumb_url

    @Slot()
    def hideThumbnail(self):
        self._thumb_token += 1
        if self._thumb_url:
            self._thumb_url = ''
            self.thumbnailChanged.emit()

    @Slot(float)
    def previewAt(self, target):
        if not self.playing or not self.duration:
            return
        self.hideThumbnail()
        data = self.playing
        self.workers.submit(self.workers.previews, (self._thumb_token, (
            data['address'], data['local'], data.get('referer', ''), min(target, self.duration - .1))))

    @Property('QVariantMap', notify=metricsChanged)
    def metrics(self):
        return dict(speed=f'{self._speed / 1048576:.2f} MB/s' if self._speed >= 1048576 else f'{self._speed / 1024:.0f} KB/s',
                    fps=round(self._fps, 1), retries=self.player.retries if self.player else 0,
                    buffer=round(max(0, self._buffered_position - self._position), 1),
                    local=bool(self.playing and self.playing['local']))

    def sample_metrics(self, now):
        delta = now - self._sample_at
        if delta < 1 or not self.player:
            return
        self._sample_at = now
        count = self.player.bytes_read
        self._speed = self.player.cache_speed if self.player.cache_speed >= 0 else (count - self._last_bytes) / delta
        self._last_bytes = count
        self._fps = self._frame_count / delta
        self._frame_count = 0
        self.metricsChanged.emit()

    @Slot(bool, int, int)
    def configureSkip(self, enabled, intro, outro):
        self.auto_skip = enabled
        self.intro, self.outro = max(0, min(300, intro)), max(0, min(300, outro))
        self.save()
        self.mediaChanged.emit()

    def check_skip(self, pos):
        if not self.auto_skip or self.state != 'playing' or self._switching or self.duration < 600:
            return False
        if not self.route or len(self.route.film.lines[self.route.line_index][1]) < 2:
            return False
        if 'intro' not in self.skip_done:
            self.skip_done.add('intro')
            if pos < 2 and self.intro:
                self.seek(self.intro)
                self.notice.emit('已跳过片头')
                return True
        if self.outro and 'outro' not in self.skip_done and pos >= self.duration - self.outro:
            self.skip_done.add('outro')
            self.player.commands.put(('pause', True))
            self.playback_event('ended', self.duration)
            return True
        return False

    def start_playback(self, address, title, local=False, identity=None, key=None, restart=False,
                       route=None, recovery=None, referer='', resume_at=None, prepared=None):
        if self._switching and route and self.route and route.film_key == self.route.film_key and not recovery:
            ref = referer or dict(route.film.stream_referers).get(address, '')
            candidate = Playback(address, start=resume_at or 0, volume=self._volume, local=local,
                                 referer=ref, rate=self._rate)
            candidate.commands.put(('pause', True))
            self._candidate = (candidate, dict(address=address, title=title, identity=identity,
                                              route=route, resume_at=resume_at, referer=ref), [])
            candidate.frame_notify = self.frameAvailable.emit
            candidate.start()
            return
        self.release_right()
        self.cancelSwitch()
        self.hideThumbnail()
        self._history_route = None
        self._suppress_history = False
        self._opened_at = self._sample_at = monotonic()
        self._fps = self._speed = self._frame_count = self._last_bytes = 0
        self.metricsChanged.emit()
        if not prepared and not recovery:
            self.skip_done.clear()
        self.reset_subtitles()
        if self.player:
            self.remember()
            self.player.stop()
        key = key or hashlib.sha256((identity or address).encode()).hexdigest()
        effective_referer = referer or (dict(route.film.stream_referers).get(address, '') if route else '')
        self.playing = {'address': address, 'title': title, 'local': local, 'key': key, 'referer': effective_referer}
        self.route, self.recovery = route, recovery
        if not recovery:
            self.route_selection = self.selection_stamp() if route else None
        initial = self.history.get(key, 0) if not restart else 0
        if recovery:
            initial = recovery.position
        elif resume_at is not None and not restart:
            initial = max(0.0, float(resume_at))
        if not route and self.selected_key:
            self.selectFilm('')
        self.player = prepared or Playback(address, start=initial, volume=self._volume, local=local,
                               referer=effective_referer, rate=self._rate)
        self.state = 'loading'
        self._buffering = False
        self._seeking = False
        self._pending_seek = None
        self._buffering_label = ''
        self.playback_message = f'正在尝试 {route.film.source.name} 的同一集…' if recovery else ''
        if not prepared:
            self._frame_url = ''
        self._position = initial if prepared else 0.0
        self._buffered_position = self.duration = self.last_saved = 0.0
        self.track_info = {'hwaccel': False, 'resolution': '', 'audioTracks': [], 'audioIndex': -1}
        self.subtitle_offset = 0.0
        self.mediaChanged.emit()
        self.positionChanged.emit()
        self.frameChanged.emit()
        if not prepared:
            self.player.frame_notify = self.frameAvailable.emit
            self.player.start()

    @Slot(str)
    def playRecent(self, key):
        entry = next((item for item in self.recent if item['key'] == key), None)
        if not entry:
            return
        if entry.get('local') and not Path(entry['address']).is_file():
            self.notice.emit('该本地视频文件已不存在或已移动。')
            return
        self.closeVideo()
        route = None
        if entry.get('route'):
            try:
                data = entry['route']
                film = unpack_film(data['film'])
                candidate = EpisodeRoute(data['key'], film, int(data['line']), int(data['episode']))
                if candidate.episode[1] == entry['address']:
                    self._group = [film] + [unpack_film(other) for other in data['others']]
                    route = candidate
                    self.restore_selection(route)
            except (TypeError, ValueError, KeyError, IndexError, AttributeError):
                self.notice.emit('旧记录仅能恢复播放地址。')
        self.start_playback(
            entry['address'], entry['title'],
            local=bool(entry.get('local')), key=entry['key'], route=route,
            referer=str(entry.get('referer') or ''),
        )

    @Slot(str)
    def removeRecent(self, key):
        for item in self.recent:
            if item['key'] == key:
                self.episode_positions.pop(item.get('episode_key'), None)
        self.recent = [item for item in self.recent if item['key'] != key]
        self.history.pop(key, None)
        self.recentChanged.emit()
        self.save()

    @Slot()
    def clearRecent(self):
        self.recent = []
        self.history.clear()
        self._suppress_history = True
        self.episode_positions.clear()
        self.recentChanged.emit()
        self.save()

    @Slot()
    def togglePause(self):
        if self._switching:
            self.cancelSwitch()
        if self.state == 'ended':
            self.start_playback(**self.playing, restart=True, route=self.route)
        elif self.player and self.state in ('playing', 'paused'):
            self.subtitle_hold = None
            self.set_paused(self.state == 'playing')

    def set_paused(self, paused):
        self.state = 'paused' if paused else 'playing'
        self.player.commands.put(('pause', paused))
        self.mediaChanged.emit()

    @Slot()
    def retry(self):
        if self.playing and self.state == 'error':
            self.start_playback(**self.playing, route=self.route)

    @Slot()
    def stopPlayback(self):
        self.release_right()
        self.cancelSwitch()
        self.hideThumbnail()
        self._history_route = None
        self.subtitle_enabled = False
        self.reset_subtitles()
        if self.player:
            self.remember()
            self.player.stop()
        self.player = self.playing = None
        self.route = self.route_selection = self.recovery = None
        self.state, self.playback_message = 'idle', ''
        self._buffering = False
        self._seeking = False
        self._pending_seek = None
        self._buffering_label = ''
        self._auto_play_detail_id = 0
        self._pending_switch_episode = None
        self.provider.clear()
        self._frame_url = ''
        self._position = self._buffered_position = self.duration = self.last_saved = 0.0
        self.track_info = {'hwaccel': False, 'resolution': '', 'audioTracks': [], 'audioIndex': -1}
        self.frameChanged.emit()
        self.positionChanged.emit()
        self.mediaChanged.emit()

    @Slot()
    def closeVideo(self):
        self.stopPlayback()
        self.selectFilm('')

    @staticmethod
    def _format_time(seconds):
        total = max(0, int(seconds))
        hours, rem = divmod(total, 3600)
        mins, secs = divmod(rem, 60)
        return f'{hours}:{mins:02d}:{secs:02d}' if hours else f'{mins:02d}:{secs:02d}'

    @Slot(float)
    def seek(self, position):
        if self._switching:
            self.cancelSwitch()
        if self.player and self.duration and self.state in ('playing', 'paused'):
            target = max(0, min(self.duration - .05, float(position)))
            self._position = self._buffered_position = target
            self._pending_seek = target
            self._seeking = True
            if self.playing and not self.playing.get('local'):
                self._buffering = True
                self._buffering_label = f'正在跳转至 {self._format_time(target)}，缓冲中…'
            else:
                self._buffering_label = f'正在跳转至 {self._format_time(target)}…'
            self.player.commands.put(('seek', target))
            self.positionChanged.emit()
            self.mediaChanged.emit()

    @Slot(float)
    def seekBy(self, delta):
        if self.player and self.duration and self.state in ('playing', 'paused'):
            self.seek(self._position + delta)

    @Slot(float)
    def setPlaybackRate(self, rate):
        clamped = round(max(0.5, min(3.0, float(rate))), 2)
        if abs(clamped - self._rate) < 0.01:
            return
        self._rate = clamped
        if self.player:
            self.player.commands.put(('rate', self._rate))
        self.mediaChanged.emit()

    @Slot(int)
    def selectAudioTrack(self, index):
        tracks = self.track_info.get('audioTracks') or ()
        if self.player and 0 <= index < len(tracks):
            self.player.commands.put(('audio_track', index))

    @Slot(float)
    def adjustSubtitleOffset(self, delta):
        self.subtitle_offset = round(max(-30.0, min(30.0, self.subtitle_offset + float(delta))), 2)
        self.update_caption(self._position)
        self.subtitlesChanged.emit()
        sign = '+' if self.subtitle_offset >= 0 else ''
        self.notice.emit(f'字幕时间偏移：{sign}{self.subtitle_offset:.1f}s')

    @Slot()
    def resetSubtitleOffset(self):
        if abs(self.subtitle_offset) < 0.01:
            return
        self.subtitle_offset = 0.0
        self.update_caption(self._position)
        self.subtitlesChanged.emit()
        self.notice.emit('字幕时间偏移已重置为 0.0s')

    @Slot(float)
    def setSubtitleScale(self, scale):
        clamped = round(max(0.75, min(1.5, float(scale))), 2)
        if abs(clamped - self.subtitle_scale) < 0.01:
            return
        self.subtitle_scale = clamped
        self.save()
        self.subtitlesChanged.emit()

    @Slot(QUrl)
    def loadSubtitleFile(self, url):
        path = url.toLocalFile()
        if not path:
            return
        try:
            cues = parse_subtitle_file(path)
        except (OSError, ValueError) as error:
            self.notice.emit(str(error))
            return
        self.resume_after_subtitles()
        self.reset_subtitles()
        self.external_cues = cues
        self.subtitle_enabled = True
        self.subtitle_device = '外挂'
        self.subtitle_covered = True
        self.subtitle_status = f'已加载 {Path(path).name}（{len(cues)} 条）'
        self.update_caption(self._position)
        self.subtitlesChanged.emit()
        self.notice.emit(f'已加载外挂字幕 · {len(cues)} 条')

    @Slot(QUrl)
    def exportSubtitles(self, url):
        path = url.toLocalFile()
        if not path:
            return
        if self.external_cues:
            cues = self.external_cues
        else:
            cues = tuple(cue for _, block in sorted(self.subtitle_blocks.items()) for cue in block.cues)
        try:
            export_srt(cues, path)
        except (OSError, ValueError) as error:
            self.notice.emit(str(error))
            return
        self.notice.emit(f'已导出 SRT 字幕 · {Path(path).name}')

    @Slot(str, result=bool)
    def setSubtitleModelsDir(self, value):
        if self.subtitle_busy:
            self.notice.emit('字幕正在下载或生成中，请先关闭字幕后再更改模型目录。')
            return False
        raw = str(value or '').strip()
        if raw.startswith('file:'):
            raw = QUrl(raw).toLocalFile().strip()
        if not raw:
            self.notice.emit('模型目录路径不能为空。')
            return False
        try:
            target = Path(raw).expanduser()
            if target.exists() and not target.is_dir():
                self.notice.emit('请选择文件夹路径，而不是单个文件。')
                return False
            if not models_ready(target) and models_ready(target / 'subtitle-models'):
                target = target / 'subtitle-models'
            target = target.resolve() if target.exists() else target
        except OSError:
            self.notice.emit('模型目录路径无效。')
            return False
        if self.subtitle_session:
            self.disableSubtitles()
        self.subtitle_models_custom_dir = str(target)
        effective = subtitle_model_path(self.settings_path, self.subtitle_models_custom_dir)
        self.subtitle_runtime.set_root(effective)
        self.subtitle_models_ready = models_ready(self.subtitle_runtime.root)
        self.save()
        self.subtitlesChanged.emit()
        if os.environ.get('FILMLIBRARY_MODELS_DIR', '').strip():
            self.notice.emit('已保存设置，但当前受环境变量 FILMLIBRARY_MODELS_DIR 覆盖。')
        elif self.subtitle_models_ready:
            self.notice.emit(f'模型目录已切换并检测到完整模型：{effective}')
        else:
            self.notice.emit(f'模型目录已设为：{effective}（首次生成时自动下载）')
        return True

    @Slot()
    def resetSubtitleModelsDir(self):
        if self.subtitle_busy:
            self.notice.emit('字幕正在下载或生成中，请先关闭字幕后再重置模型目录。')
            return
        if self.subtitle_session:
            self.disableSubtitles()
        self.subtitle_models_custom_dir = ''
        effective = subtitle_model_path(self.settings_path, '')
        self.subtitle_runtime.set_root(effective)
        self.subtitle_models_ready = models_ready(self.subtitle_runtime.root)
        self.save()
        self.subtitlesChanged.emit()
        self.notice.emit(f'已恢复默认模型目录：{effective}')

    @Slot()
    def openSubtitleModelsDir(self):
        root = self.subtitle_runtime.root
        try:
            root.mkdir(parents=True, exist_ok=True)
            QDesktopServices.openUrl(QUrl.fromLocalFile(str(root)))
        except OSError:
            self.notice.emit(f'无法创建或打开目录：{root}')

    @Slot(str, str)
    def enableSubtitles(self, mode, language):
        if not self.playing or self.state not in ('playing', 'paused'):
            return
        if mode not in ('auto', 'cpu', 'cuda') or language not in ('', 'ja', 'en', 'ko', 'zh'):
            return
        self.subtitle_mode, self.subtitle_language = mode, language
        self.subtitle_enabled = True
        self.save()
        self.start_subtitles(self._position, wait_for_first=True)

    @Slot()
    def disableSubtitles(self):
        self.subtitle_enabled = False
        self.resume_after_subtitles()
        self.reset_subtitles()

    def reset_subtitles(self):
        if self.subtitle_session:
            self.subtitle_session.stopped.set()
        self.subtitle_session = self.subtitle_hold = None
        self.subtitle_blocks.clear()
        self.external_cues = ()
        self.subtitle_text = self.subtitle_status = self.subtitle_device = ''
        self.subtitle_busy = self.subtitle_error = self.subtitle_covered = False
        self.subtitlesChanged.emit()

    def start_subtitles(self, position, wait_for_first=False):
        hold = self.subtitle_hold is self.player
        blocks = self.subtitle_blocks.copy() if not wait_for_first else {}
        self.reset_subtitles()
        self.subtitle_blocks.update(blocks)
        index = int(position // BLOCK_SECONDS)
        if wait_for_first and self.state == 'playing' and index not in blocks:
            self.set_paused(True)
            hold = True
        if hold:
            self.subtitle_hold = self.player
        self.subtitle_busy = True
        self.subtitle_status = '正在准备字幕…'
        media = self.playing
        session = SubtitleSession(self.subtitle_runtime, self.subtitle_cache, media['address'], media['local'],
                                  media['key'], position, self.subtitle_mode, self.subtitle_language,
                                  lambda *event: self.mailbox.put(('subtitle', event)),
                                  referer=self.player.referer if self.player else '')
        self.subtitle_session = session
        self.update_caption(position)
        self.subtitlesChanged.emit()
        session.thread.start()

    def resume_after_subtitles(self):
        if self.player and self.subtitle_hold is self.player and self.state == 'paused':
            self.set_paused(False)
        self.subtitle_hold = None

    def update_caption(self, position):
        shifted = max(0.0, position - self.subtitle_offset)
        if self.external_cues:
            text = next((cue_text for start, end, cue_text in reversed(self.external_cues) if start <= shifted < end), '')
            covered = True
        else:
            block = self.subtitle_blocks.get(int(shifted // BLOCK_SECONDS))
            covered = block is not None and shifted <= block.end
            text = next((cue_text for start, end, cue_text in reversed(block.cues) if start <= shifted < end), '') if covered else ''
        if text != self.subtitle_text or covered != self.subtitle_covered:
            self.subtitle_text, self.subtitle_covered = text, covered
            self.subtitlesChanged.emit()

    def accept_subtitles(self, session, event, value):
        if session is not self.subtitle_session:
            return
        if event == 'status':
            self.subtitle_busy = True
            self.subtitle_status = value
        elif event == 'block':
            index, block, device = value
            self.subtitle_blocks[index] = block
            self.subtitle_busy = False
            self.subtitle_device = device or self.subtitle_device
            if not self.subtitle_models_ready and device in ('CPU', 'CUDA'):
                self.subtitle_models_ready = True
            self.subtitle_status = '中文字幕已就绪'
            self.update_caption(self._position)
            self.resume_after_subtitles()
        elif event == 'error':
            self.subtitle_busy = False
            self.subtitle_error = True
            self.subtitle_status = value
            self.subtitle_models_ready = models_ready(self.subtitle_runtime.root)
            self.resume_after_subtitles()
            self.notice.emit(value)
        elif event == 'end':
            self.subtitle_busy = False
            self.subtitle_status = '字幕已处理到音轨末尾' if self.subtitle_blocks else '这段音轨没有可生成的字幕'
            self.resume_after_subtitles()
        self.subtitlesChanged.emit()

    @Slot(int)
    def setVolume(self, volume):
        self._volume = max(0, min(200, volume))
        if self.player:
            self.player.commands.put(('volume', self._volume))
        self.volumeChanged.emit()

    @Slot()
    def moveWindow(self):
        if self.window:
            self.window.startSystemMove()

    @Slot(int)
    def resizeWindow(self, edges):
        if self.window:
            self.window.startSystemResize(Qt.Edge(edges))

    def selection_stamp(self):
        return self.selected_key, self.detail_id, self.line_index, self.episode_index

    def refresh_expired_route(self):
        route = self.route
        key = episode_key(route.episode[0]) if route else None
        if key is None:
            return False
        original = route.film
        group = self._group if route.film_key == self.selected_key else []
        active = {source.url for source in self._sources if source.url not in self.disabled}
        seen_urls = {route.episode[1]}
        immediate_candidates = deque()
        for l_idx, (_, episodes) in enumerate(original.lines):
            if l_idx == route.line_index:
                continue
            for ep_idx, (label, url) in enumerate(episodes):
                if episode_key(label) == key and is_direct_media(url) and url not in seen_urls:
                    seen_urls.add(url)
                    immediate_candidates.append(EpisodeRoute(route.film_key, original, l_idx, ep_idx))
        sources = [(original, True)] if original.source.url in active else []
        others = [group[i] for i in self.provider_order() if group and group[i].source.url != original.source.url
                  and group[i].source.url in active]
        sources.extend((film, False) for film in others[:7])
        if not sources and not immediate_candidates:
            return False
        self.remember()
        self.player.stop()
        self.reset_subtitles()
        self.player = None
        recovery = Recovery(route.film_key, key, self.route_selection, self._position, len(sources), seen_urls, immediate_candidates)
        self.recovery = recovery
        self.state, self.playback_message = 'loading', '当前线路异常，正在自动切换备用线路/片源…'
        self._frame_url = ''
        self.frameChanged.emit()
        self.mediaChanged.emit()
        if immediate_candidates:
            self.try_alternative()
        pending = SimpleQueue()
        for source in sources:
            pending.put(source)
        for _ in range(min(4, len(sources))):
            Thread(target=self.load_alternatives, args=(recovery, pending), daemon=True).start()
        return True

    def load_alternatives(self, recovery, pending):
        while self.recovery is recovery:
            try:
                film, refresh = pending.get_nowait()
            except Empty:
                return
            original = film
            try:
                film = details(film, refresh=refresh)
            except Exception:
                pass  # Known alternates remain usable even when refreshing the detail fails.
            same_title = title_key(film.title) == title_key(original.title)
            same_year = not original.year or film.year == original.year
            same_code = recovery.film_key.startswith('code:') and film.code == original.code
            routes = []
            if same_code or (same_title and same_year):
                routes = [EpisodeRoute(recovery.film_key, film, line_index, episode_index)
                          for line_index, (_, episodes) in enumerate(film.lines)
                          for episode_index, (label, url) in enumerate(episodes)
                          if episode_key(label) == recovery.episode and is_direct_media(url)]
            self.mailbox.put(('alternatives', (recovery, routes)))

    def accept_alternatives(self, recovery, routes):
        if self.recovery is not recovery:
            return
        recovery.pending -= 1
        for route in routes:
            url = route.episode[1]
            if url not in recovery.seen:
                recovery.seen.add(url)
                recovery.candidates.append(route)
        self.try_alternative()

    def try_alternative(self):
        recovery = self.recovery
        if recovery.trying:
            return
        while recovery.attempts < 4 and recovery.candidates:
            route = recovery.candidates.popleft()
            if not any(source.url == route.film.source.url and source.url not in self.disabled for source in self._sources):
                continue
            recovery.attempts += 1
            recovery.trying = True
            self.play_route(route, recovery)
            return
        if recovery.pending and recovery.attempts < 4:
            self.state, self.playback_message = 'loading', '正在查找同一集的其他线路…'
        else:
            self.recovery = None
            self.state, self.playback_message = 'error', '原地址已失效，暂未找到同一集的可播放线路。'
        self.mediaChanged.emit()

    def finish_recovery(self):
        recovery = self.recovery
        route = self.route
        self.recovery = None
        if self.state != 'paused':
            self.state = 'playing'
        if self.playback_message.startswith('正在尝试'):
            self.playback_message = ''
        if self.selection_stamp() == recovery.selection and self.selected_key == route.film_key:
            group = self._group
            index = next((i for i, film in enumerate(group) if film.source == route.film.source and film.id == route.film.id), -1)
            if index >= 0:
                self.detail_id += 1
                self.source_index, self.film, self.lines = index, route.film, route.film.lines
                self.line_index, self.episode_index = route.line_index, route.episode_index
                self.detail_pending, self.detail_status = False, ''
                self.route_selection = self.selection_stamp()
                self.selectionChanged.emit()
        self.mediaChanged.emit()
        self.notice.emit(f'已恢复播放 · {route.film.source.name} / {route.film.lines[route.line_index][0]}')

    def playback_event(self, kind, value):
        if kind == 'position':
            if self._pending_seek is not None or self.state in ('error', 'ended'):
                return
            if self.check_skip(value):
                return
            self._position = value
            if self.subtitle_session:
                self.subtitle_session.position = value
            if self.subtitle_session or self.external_cues:
                self.update_caption(value)
            self.positionChanged.emit()
            if abs(value - self.last_saved) >= 10:
                self.remember()
            return
        if kind == 'buffered':
            if self._pending_seek is not None:
                return
            if abs(value - self._buffered_position) >= 0.25:
                self._buffered_position = value
                self.positionChanged.emit()
            return
        if kind == 'buffering':
            flag = bool(value)
            if not flag and self._pending_seek is not None:
                return
            changed = (flag != self._buffering)
            self._buffering = flag
            if not flag:
                if self._seeking:
                    self._seeking = False
                    changed = True
                if self._buffering_label:
                    self._buffering_label = ''
                    changed = True
            elif not self._buffering_label:
                self._buffering_label = '正在缓冲…'
                changed = True
            if changed:
                self.mediaChanged.emit()
            return
        if kind == 'reconnecting':
            self._buffering = True
            self._buffering_label = '连接中断，正在重新缓冲…'
            self.mediaChanged.emit()
            return
        if kind == 'tracks':
            self.track_info = dict(value)
            self.mediaChanged.emit()
            return
        if kind == 'audio_selected':
            self.track_info = {**self.track_info, 'audioIndex': int(value)}
            self.mediaChanged.emit()
            tracks = self.track_info.get('audioTracks') or ()
            if 0 <= int(value) < len(tracks):
                self.notice.emit(f'已切换至 {tracks[int(value)]}')
            return
        if kind == 'seek_failed':
            target, position = value
            if self._pending_seek is not None and abs(target - self._pending_seek) > .001:
                return
            self._position = position
            self.positionChanged.emit()
            self.playback_event('warning', '这条线路暂不支持拖动进度。')
            return
        if kind == 'seeked':
            if self._pending_seek is not None and abs(float(value) - self._pending_seek) > .001:
                return
            self._pending_seek = None
            self._position = float(value)
            self.positionChanged.emit()
            if self.external_cues:
                self.update_caption(value)
            elif self.subtitle_enabled:
                index = int(value // BLOCK_SECONDS)
                session = self.subtitle_session
                if session and not self.subtitle_error and (session.covers(index) or index == int(self._position // BLOCK_SECONDS)):
                    session.position = value
                    self.update_caption(value)
                else:
                    self.start_subtitles(value)
            return
        if kind == 'ready':
            self.duration = value
            self.state = 'playing'
            if self.subtitle_enabled and not self.recovery:
                start = self.player.start_at if 0 < self.player.start_at < self.duration - 1 else 0
                self.start_subtitles(start, wait_for_first=True)
        elif kind == 'warning':
            self.playback_message = value
            if self._pending_seek is not None or self._seeking:
                self._pending_seek = None
                self._seeking = False
                self._buffering = False
                self._buffering_label = ''
            self.notice.emit(value)
        elif kind == 'error':
            if self.route:
                self._samples[source_key(self.route.film), episode_key(self.route.episode[0])] = monotonic(), None
                self.selectionChanged.emit()
            self._buffering = False
            self._seeking = False
            self._pending_seek = None
            self._buffering_label = ''
            if self.recovery:
                self.player.stop()
                self.reset_subtitles()
                self.player = None
                self.recovery.trying = False
                self.try_alternative()
                return
            if self.player.address_expired and self.refresh_expired_route():
                return
            self.reset_subtitles()
            self.state, self.playback_message = 'error', value
        elif kind == 'ended':
            self._buffering = False
            self._seeking = False
            self._pending_seek = None
            self._buffering_label = ''
            self.state, self._position = 'ended', value
            self.positionChanged.emit()
            self.remember()
            route = self.route
            if self.auto_next and route and 0 <= route.line_index < len(route.film.lines):
                episodes = route.film.lines[route.line_index][1]
                next_idx = route.episode_index + 1
                if 0 <= next_idx < len(episodes):
                    next_label = episodes[next_idx][0]
                    self.notice.emit(f'正在自动连播 · {next_label}')
                    self.playRouteEpisode(next_idx)
                    return
        self.mediaChanged.emit()

    def poll(self):
        now = monotonic()
        if self._probe_at and now >= self._probe_at:
            self.probe_batch()
        self.sample_metrics(now)
        while True:
            try:
                kind, value = self.mailbox.get_nowait()
            except Empty:
                break
            if kind == 'preview':
                token, frame = value
                if token == self._thumb_token and frame:
                    self.thumbs.update(frame)
                    self._thumb_url = f'image://preview/{token}'
                    self.thumbnailChanged.emit()
            elif kind == 'probe':
                generation, key, elapsed = value
                if generation == self.workers.generation:
                    self._samples[key, self._probe_key] = monotonic(), elapsed
                    self.selectionChanged.emit()
            elif kind == 'results':
                self.accept_results(*value)
            elif kind == 'detail':
                self.accept_detail(*value)
            elif kind == 'probe':
                self.show_feedback(value)
            elif kind == 'health_item':
                stopped, source_url, error = value
                if stopped is not self.stop_health:
                    continue
                self._health['done'] += 1
                if error:
                    self._health['failed'] += 1
                    self._health_failed_urls.add(source_url)
                    self._telemetry['failures'][source_url] = error
                else:
                    self._health['ok'] += 1
                    self._telemetry['failures'].pop(source_url, None)
                done, total = self._health['done'], self._health['total']
                self._health['busy'] = done < total
                if self._health['busy']:
                    self.show_feedback(f'批量测活中 {done} / {total}（可用 {self._health["ok"]}，失效 {self._health["failed"]}）…')
                else:
                    self.show_feedback(f'测活完成：可用 {self._health["ok"]} 个，失效 {self._health["failed"]} 个。')
                self.searchChanged.emit()
            elif kind == 'manifest':
                self._manifest_busy = False
                manifest, error = value
                if error:
                    self.show_feedback(error)
                else:
                    self.importSources(manifest)
            elif kind == 'alternatives':
                self.accept_alternatives(*value)
            elif kind == 'subtitle':
                self.accept_subtitles(*value)
            elif kind == 'repos_refreshed':
                self._plugin_busy = False
                results, errors = value
                self._repo_cache.update(results)
                self._repo_errors = errors
                if errors and not results:
                    self.show_plugin_feedback(next(iter(errors.values())))
                elif errors:
                    self.show_plugin_feedback(f'已刷新 {len(results)} 个仓库，{len(errors)} 个仓库连接失败。')
                else:
                    total = len(self.repoPlugins)
                    updates = self.updatablePluginCount
                    extra = f'，发现 {updates} 个可更新' if updates else ''
                    self.show_plugin_feedback(f'已同步仓库（共 {total} 个插件{extra}）。')
            elif kind == 'repo_added':
                self._plugin_busy = False
                url, repo, error = value
                if error:
                    self.show_plugin_feedback(error)
                else:
                    self._repo_urls.append(url)
                    self._repo_cache[url] = repo
                    self._repo_errors.pop(url, None)
                    self.save()
                    self.show_plugin_feedback(f'已添加仓库「{repo["name"]}」（{len(repo["plugins"])} 个插件）。')
            elif kind == 'plugin_installed':
                self._plugin_busy = False
                entry, old_url, source, error = value
                if error:
                    self.show_plugin_feedback(error)
                else:
                    self._upsert_plugin_source(old_url, source)
                    self.sourcesChanged.emit()
                    self.save()
                    self.show_plugin_feedback(f'已安装 {entry.name} v{entry.version}，已加入片源列表。')
            elif kind == 'plugins_updated':
                self._plugin_busy = False
                updated, failures = value
                for _, old_url, source in updated:
                    self._upsert_plugin_source(old_url, source)
                if updated:
                    self.sourcesChanged.emit()
                    self.save()
                if failures:
                    self.show_plugin_feedback(f'已更新 {len(updated)} 个插件，失败 {len(failures)} 个。')
                else:
                    self.show_plugin_feedback(f'已成功更新 {len(updated)} 个插件。')
            elif kind == 'download':
                event, payload = value
                self.downloadsChanged.emit()
                if event == 'done' and payload:
                    self.save()
                    self.notice.emit(f'下载完成 · {payload["title"]}')
                elif event == 'error' and payload:
                    self.notice.emit(f'下载失败 · {payload["title"]}')
            elif kind == 'poster':
                raw_url, _ = value
                self._results.notify_poster_ready(raw_url)
                group = self._group
                if (self.film and self.film.poster == raw_url) or any(item.poster == raw_url for item in group):
                    self.selectionChanged.emit()
                if any(item.get('poster') == raw_url for item in self.favorites):
                    self.favoritesChanged.emit()
            elif kind == 'dlna_devices':
                devices, error = value
                if error:
                    self._dlna = {'busy': False, 'devices': [], 'feedback': error}
                elif not devices:
                    self._dlna = {'busy': False, 'devices': [], 'feedback': '未发现局域网电视/盒子，请确认与电脑处于同一 Wi-Fi 并已开启 DLNA'}
                else:
                    self._dlna = {'busy': False, 'devices': devices, 'feedback': f'发现 {len(devices)} 台可投屏设备'}
                self.dlnaChanged.emit()
            elif kind == 'dlna_cast':
                dev_name, error = value
                if error:
                    self._dlna = {**self._dlna, 'busy': False, 'feedback': f'投屏失败：{error}'}
                    self.notice.emit(f'投屏失败：{error}')
                else:
                    self._dlna = {**self._dlna, 'busy': False, 'feedback': f'已投屏至 {dev_name}'}
                    self.notice.emit(f'已发送投屏至 {dev_name}')
                self.dlnaChanged.emit()
        if self._switching:
            self.poll_switch()
            if self._switching:
                return
        player = self.player
        if player:
            while True:
                try:
                    kind, value = player.events.get_nowait()
                except Empty:
                    break
                self.playback_event(kind, value)
                if self.player is not player:
                    return
            try:
                image = player.frames.get_nowait()
            except Empty:
                return
            if self._pending_seek is not None:
                return
            if not self._frame_url and self.route:
                self._samples[source_key(self.route.film), episode_key(self.route.episode[0])] = monotonic(), monotonic() - self._opened_at
                self.selectionChanged.emit()
            self._frame_count += 1
            self.provider.update(image)
            self.frame_sequence += 1
            self._frame_url = f'image://video/{self.frame_sequence}'
            self.frameChanged.emit()
            if self._pending_seek is None and (self._seeking or self._buffering):
                self._seeking = False
                self._buffering = False
                self._buffering_label = ''
                self.mediaChanged.emit()
            if self.recovery:
                self.finish_recovery()
                if self.subtitle_enabled and not self.subtitle_session:
                    self.start_subtitles(self._position, wait_for_first=True)

    def remember(self):
        if not self.playing or self._suppress_history or self._pending_seek is not None:
            return
        key = self.playing['key']
        finished = self.state == 'ended' or (self.duration and self._position >= self.duration - 3)
        if finished:
            self.history.pop(key, None)
            if self.route:
                self.episode_positions.pop(self._cross_episode_key(self.route), None)
            saved_pos = 0.0
        elif self._position > 2:
            self.history.pop(key, None)
            self.history[key] = round(self._position, 2)
            if self.route:
                self.episode_positions[self._cross_episode_key(self.route)] = round(self._position, 2)
            saved_pos = round(self._position, 2)
        else:
            return
        entry = {
            'key': key,
            'title': self.playing['title'],
            'address': self.playing['address'],
            'local': bool(self.playing.get('local')),
            'referer': str(self.playing.get('referer') or ''),
            'position': saved_pos,
            'duration': round(self.duration, 2) if self.duration else 0.0,
        }
        if self.route:
            if self._history_route is None or self._history_route[0] is not self.route or self._history_route[1] != len(self._group):
                self._history_route = (self.route, len(self._group), pack_route(self.route, self._group))
            entry['route'] = self._history_route[2]
            entry['episode_key'] = self._cross_episode_key(self.route)
        self.recent = [entry, *(item for item in self.recent if item['key'] != key)][:16]
        self.recentChanged.emit()
        self.last_saved = self._position
        self.save()

    def save(self):
        self.store.update(sources=[asdict(source) for source in self._sources], disabled=sorted(self.disabled),
                          volume=self._volume, auto_next=self.auto_next, adult_mode=self._adult_mode,
                          history=dict(list(self.history.items())[-300:]),
                          episode_positions=dict(list(self.episode_positions.items())[-300:]),
                          auto_skip=self.auto_skip, intro=self.intro, outro=self.outro,
                          recent=self.recent[:16],
                          favorites=self.favorites[:48],
                          subtitles={
                              'mode': self.subtitle_mode,
                              'language': self.subtitle_language,
                              'models_dir': self.subtitle_models_custom_dir,
                              'font_scale': self.subtitle_scale,
                          },
                          downloads={
                              'dir': self.download_custom_dir,
                              'completed': self.downloader.completed_records(),
                          },
                          plugin_repos=list(self._repo_urls))
        temporary = None
        try:
            self.settings_path.parent.mkdir(parents=True, exist_ok=True)
            with NamedTemporaryFile(mode='w', encoding='utf-8', suffix='.tmp', dir=self.settings_path.parent, delete=False) as file:
                temporary = Path(file.name)
                json.dump(self.store, file, ensure_ascii=False, indent=2)
            temporary.replace(self.settings_path)
        except OSError:
            self.notice.emit('无法保存本地设置。')
        finally:
            if temporary:
                temporary.unlink(missing_ok=True)

    def shutdown(self):
        self.timer.stop()
        self.workers.closed = True
        self.workers.generation += 1
        self.cancelSwitch()
        self.stop_search.set()
        self.stop_detail.set()
        self.stop_health.set()
        self.poster_cache.shutdown()
        self.downloader.stop_all()
        self.reset_subtitles()
        if self.player:
            self.remember()
            self.player.stop()
            if self.player.thread.is_alive():
                self.player.thread.join(timeout=1.5)
        self.save()


def apply_window_frame(window):
    if sys.platform != 'win32':
        return
    import ctypes
    from PySide6.QtGui import QWindow

    try:
        dwmapi = ctypes.windll.dwmapi
    except OSError:
        return

    def update_corners(*_args):
        try:
            hwnd = int(window.winId())
            if not hwnd:
                return
            windowed = window.visibility() == QWindow.Visibility.Windowed
            preference = ctypes.c_int(2 if windowed else 1)  # DWMWCP_ROUND / DWMWCP_DONOTROUND
            dwmapi.DwmSetWindowAttribute(hwnd, 33, ctypes.byref(preference), ctypes.sizeof(preference))
            border = ctypes.c_int(0x00221c19 if windowed else 0xFFFFFFFE)  # Subtle dark border / DWMWA_COLOR_NONE
            dwmapi.DwmSetWindowAttribute(hwnd, 34, ctypes.byref(border), ctypes.sizeof(border))
        except Exception:
            pass

    window.visibilityChanged.connect(update_corners)
    QTimer.singleShot(0, update_corners)


def create_engine(application, settings_path=DATA):
    QQuickStyle.setStyle('Basic')
    engine = QQmlApplicationEngine()
    provider = FrameProvider()
    library = Library(provider, settings_path)
    engine.addImageProvider('video', provider)
    engine.addImageProvider('preview', library.thumbs)
    engine.rootContext().setContextProperty('library', library)
    engine.load(QUrl.fromLocalFile(str(HERE / 'qml' / 'Main.qml')))
    if not engine.rootObjects():
        raise RuntimeError('Qt Quick interface failed to load')
    library.window = engine.rootObjects()[0]
    library.window.installEventFilter(library)
    apply_window_frame(library.window)
    application.aboutToQuit.connect(library.shutdown)
    return engine, library


def main():
    application = QGuiApplication(sys.argv)
    application.setApplicationName('Vesper')
    application.setWindowIcon(QIcon(str(HERE / 'icon.ico')))
    if len(sys.argv) == 3 and sys.argv[1] == '--check-playback':
        # Validate the packaged Qt engine, codec and thumbnail provider in isolation.
        from tempfile import TemporaryDirectory
        with TemporaryDirectory() as directory:
            engine, library = create_engine(application, Path(directory) / 'settings.json')
            path = Path(sys.argv[2]).resolve()
            if not path.is_file():
                return 2
            requested = False

            def check():
                nonlocal requested
                if library.state == 'error':
                    application.exit(3)
                elif library.frameUrl and library.duration and not requested:
                    requested = True
                    library.previewAt(library.duration * .5)
                elif library.thumbnailUrl and library.position > .1:
                    application.exit(0)
            timer = QTimer(application)
            timer.timeout.connect(check)
            timer.start(50)
            QTimer.singleShot(20000, lambda: application.exit(4))
            library.openFile(QUrl.fromLocalFile(str(path)))
            return application.exec()
    engine, library = create_engine(application)
    return application.exec()


if __name__ == '__main__':
    sys.exit(main())
