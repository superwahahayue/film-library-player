"""Manage remote plugin repositories and hot-updatable JSON / Python plugins."""

from dataclasses import dataclass
import hashlib
from http.client import HTTPException
import importlib.util
import json
from pathlib import Path
import re
from tempfile import NamedTemporaryFile
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin, urlsplit
from urllib.request import Request, build_opener

import catalog
import plugin_sdk
from web_catalog import SearchSite
from web_playback import USER_AGENT


DEFAULT_REPO_URL = 'https://raw.githubusercontent.com/superwahahayue/film-library-player/main/plugins/repo.json'
REPO_SHORTCODES = {
    'official': DEFAULT_REPO_URL,
    'default': DEFAULT_REPO_URL,
    '官方': DEFAULT_REPO_URL,
    'cxxx': DEFAULT_REPO_URL,
    'jav': DEFAULT_REPO_URL,
    'phisher': DEFAULT_REPO_URL,
    'phisherrepo': DEFAULT_REPO_URL,
}
GITHUB_SHORTHAND_RE = re.compile(r'^(?P<owner>[A-Za-z0-9_.-]+)/(?P<repo>[A-Za-z0-9_.-]+)(?:@(?P<branch>[A-Za-z0-9_./-]+))?$')
PLUGIN_ID_RE = re.compile(r'^[a-z0-9][a-z0-9_-]{0,47}$')
MAX_PLUGIN_BYTES = 1_000_000


def resolve_repo_candidates(value):
    text = str(value or '').strip()
    if not text:
        return ()
    lowered = text.lower()
    if lowered in REPO_SHORTCODES:
        return (REPO_SHORTCODES[lowered],)
    if text in REPO_SHORTCODES:
        return (REPO_SHORTCODES[text],)
    match = GITHUB_SHORTHAND_RE.fullmatch(text)
    if match:
        owner, repo = match['owner'], match['repo']
        branch = match['branch'] or 'main'
        return (
            f'https://raw.githubusercontent.com/{owner}/{repo}/{branch}/plugins/repo.json',
            f'https://raw.githubusercontent.com/{owner}/{repo}/{branch}/repo.json',
        )
    parts = urlsplit(text)
    if parts.scheme in ('https', 'http') and parts.hostname and not any(c.isspace() for c in text):
        return (text,)
    return ()


@dataclass(frozen=True)
class RepoPluginEntry:
    id: str
    name: str
    version: str
    category: str
    scope: str
    kind: str
    description: str
    download_url: str
    sha256: str
    repo_url: str
    repo_name: str


@dataclass(frozen=True)
class ScriptPlugin:
    id: str
    name: str
    url: str
    category: str
    scope: str
    module: object


def version_tuple(text):
    parts = [int(part) for part in re.findall(r'\d+', str(text or ''))]
    return tuple(parts) if parts else (0,)


def _download_bytes(url, *, timeout=10):
    parts = urlsplit(url)
    if parts.scheme not in ('https', 'http') or not parts.hostname:
        raise ValueError('只支持 HTTP 或 HTTPS 仓库与插件地址。')
    request = Request(url, headers={'User-Agent': USER_AGENT, 'Accept': 'application/json, text/plain, */*'})
    try:
        with build_opener().open(request, timeout=timeout) as response:
            data = response.read(MAX_PLUGIN_BYTES + 1)
        if len(data) > MAX_PLUGIN_BYTES:
            raise ValueError('仓库或插件文件超过 1 MB 限制。')
        return data
    except HTTPError as error:
        raise ValueError(f'下载失败（HTTP {error.code}）。') from error
    except (URLError, TimeoutError, OSError, HTTPException) as error:
        raise ValueError('无法连接仓库地址，请检查网络或代理设置。') from error


def parse_repo(raw_bytes, repo_url):
    try:
        data = json.loads(raw_bytes.decode('utf-8-sig'))
    except (UnicodeError, ValueError) as error:
        raise ValueError('仓库清单不是有效的 JSON 格式。') from error
    if not isinstance(data, dict):
        raise ValueError('仓库清单须为 JSON 对象。')
    if 'pluginLists' in data:
        raise ValueError('这是 CloudStream Android 扩展仓库（.cs3），本播放器使用独立的 repo.json 插件仓库格式。')
    raw_plugins = data.get('plugins')
    if not isinstance(raw_plugins, list):
        raise ValueError('仓库清单缺少 plugins 数组。')
    repo_name = str(data.get('name') or urlsplit(repo_url).hostname or '自定义仓库').strip()[:60]
    repo_desc = str(data.get('description') or '').strip()[:200]
    entries = []
    seen = set()
    for item in raw_plugins:
        if not isinstance(item, dict):
            continue
        pid = str(item.get('id') or '').strip().lower()
        name = str(item.get('name') or '').strip()[:80]
        kind = str(item.get('kind') or 'json_plugin').strip()
        raw_url = str(item.get('url') or '').strip()
        if not PLUGIN_ID_RE.match(pid) or not name or pid in seen or kind not in ('json_plugin', 'py_plugin') or not raw_url:
            continue
        download_url = urljoin(repo_url, raw_url)
        dp = urlsplit(download_url)
        if dp.scheme not in ('https', 'http') or not dp.hostname:
            continue
        scope = str(item.get('scope') or 'both').strip()
        if scope not in ('code', 'title', 'both'):
            scope = 'both'
        sha = str(item.get('sha256') or '').strip().lower()
        if sha and not re.fullmatch(r'[0-9a-f]{64}', sha):
            continue
        seen.add(pid)
        entries.append(RepoPluginEntry(
            id=pid,
            name=name,
            version=str(item.get('version') or '1.0.0').strip()[:24],
            category=str(item.get('category') or '网页片源').strip()[:24],
            scope=scope,
            kind=kind,
            description=str(item.get('description') or '').strip()[:160],
            download_url=download_url,
            sha256=sha,
            repo_url=repo_url,
            repo_name=repo_name,
        ))
    return {'name': repo_name, 'description': repo_desc, 'url': repo_url, 'plugins': entries}


def fetch_repo(repo_url):
    return parse_repo(_download_bytes(repo_url), repo_url)


def _atomic_write(path, data):
    temporary = None
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        with NamedTemporaryFile(mode='wb', suffix='.part', dir=path.parent, delete=False) as stream:
            temporary = Path(stream.name)
            stream.write(data)
        temporary.replace(path)
    finally:
        if temporary:
            temporary.unlink(missing_ok=True)


def _load_script_module(plugin_id, path):
    module_name = f'filmlibrary_plugin_{plugin_id}'
    spec = importlib.util.spec_from_file_location(module_name, str(path))
    if spec is None or spec.loader is None:
        raise ValueError('无法加载 Python 插件文件。')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    if not callable(getattr(module, 'search', None)) or not callable(getattr(module, 'resolve', None)):
        raise ValueError('Python 插件必须提供 search() 和 resolve() 函数。')
    return module


class PluginManager:
    def __init__(self, plugins_dir, bundled_dir=None):
        self.plugins_dir = Path(plugins_dir)
        self.bundled_dir = Path(bundled_dir) if bundled_dir else None
        self.index_path = self.plugins_dir / 'installed.json'
        self.installed = {}

    def load_bundled_repo(self):
        if not self.bundled_dir:
            return None
        repo_file = self.bundled_dir / 'repo.json'
        if not repo_file.is_file():
            return None
        try:
            return parse_repo(repo_file.read_bytes(), DEFAULT_REPO_URL)
        except (OSError, ValueError):
            return None

    def _save_index(self):
        data = json.dumps({'plugins': self.installed}, ensure_ascii=False, indent=2).encode('utf-8')
        _atomic_write(self.index_path, data)

    def _activate_record(self, pid, record):
        file_name = record.get('file')
        kind = record.get('kind')
        if not isinstance(file_name, str) or kind not in ('json_plugin', 'py_plugin'):
            return None
        path = self.plugins_dir / file_name
        if not path.is_file():
            return None
        if kind == 'json_plugin':
            payload = json.loads(path.read_text(encoding='utf-8-sig'))
            site = SearchSite.from_dict(payload, plugin_id=pid)
            old_url = catalog.register_web_site(site)
            return old_url, catalog.Source(site.name, site.origin + '/', 'web')
        module = _load_script_module(pid, path)
        meta = getattr(module, 'PLUGIN', {}) if isinstance(getattr(module, 'PLUGIN', None), dict) else {}
        name = str(meta.get('name') or record.get('name') or pid).strip()[:80]
        category = str(meta.get('category') or record.get('category') or '扩展插件').strip()[:24]
        scope = str(meta.get('scope') or record.get('scope') or 'both').strip()
        if scope not in ('code', 'title', 'both'):
            scope = 'both'
        source_url = f'https://plugin.local/{pid}/'
        plugin = ScriptPlugin(pid, name, source_url, category, scope, module)
        old_url = catalog.register_script_plugin(plugin)
        return old_url, catalog.Source(name, source_url, 'plugin')

    def load_installed(self):
        self.installed = {}
        if not self.index_path.is_file():
            return []
        try:
            raw = json.loads(self.index_path.read_text(encoding='utf-8-sig'))
            records = raw.get('plugins') if isinstance(raw, dict) else None
        except (OSError, ValueError):
            return []
        if not isinstance(records, dict):
            return []
        loaded_sources = []
        for pid, record in records.items():
            if not PLUGIN_ID_RE.match(str(pid)) or not isinstance(record, dict):
                continue
            try:
                activated = self._activate_record(pid, record)
            except Exception:
                continue
            if activated:
                self.installed[pid] = record
                loaded_sources.append(activated[1])
        return loaded_sources

    def install(self, entry):
        data = None
        if entry.repo_url == DEFAULT_REPO_URL and self.bundled_dir:
            local_name = Path(urlsplit(entry.download_url).path).name
            bundled = self.bundled_dir / local_name
            if bundled.is_file() and entry.sha256:
                candidate = bundled.read_bytes()
                if hashlib.sha256(candidate).hexdigest() == entry.sha256:
                    data = candidate
        if data is None:
            data = _download_bytes(entry.download_url)
        if entry.sha256 and hashlib.sha256(data).hexdigest() != entry.sha256:
            raise ValueError(f'插件 {entry.name} 校验失败（SHA-256 不匹配）。')
        suffix = '.json' if entry.kind == 'json_plugin' else '.py'
        file_name = f'{entry.id}{suffix}'
        target = self.plugins_dir / file_name
        if entry.kind == 'json_plugin':
            try:
                payload = json.loads(data.decode('utf-8-sig'))
            except (UnicodeError, ValueError) as error:
                raise ValueError(f'插件 {entry.name} 不是有效的 JSON。') from error
            SearchSite.from_dict(payload, plugin_id=entry.id)
        _atomic_write(target, data)
        record = {
            'id': entry.id,
            'name': entry.name,
            'version': entry.version,
            'kind': entry.kind,
            'category': entry.category,
            'scope': entry.scope,
            'file': file_name,
            'repo_url': entry.repo_url,
            'description': entry.description,
        }
        try:
            old_url, source = self._activate_record(entry.id, record)
        except Exception as error:
            target.unlink(missing_ok=True)
            raise ValueError(f'加载插件 {entry.name} 失败：{error}') from error
        record['source_url'] = source.url
        self.installed[entry.id] = record
        self._save_index()
        return old_url, source

    def uninstall(self, plugin_id):
        record = self.installed.pop(plugin_id, None)
        removed_url = ''
        if record:
            file_name = record.get('file')
            if isinstance(file_name, str):
                (self.plugins_dir / file_name).unlink(missing_ok=True)
            removed_url = str(record.get('source_url') or '')
            if record.get('kind') == 'py_plugin':
                catalog.unregister_script_plugin(removed_url)
            else:
                catalog.unregister_web_site(removed_url, plugin_id=plugin_id)
            self._save_index()
        else:
            removed_url = catalog.find_web_url_by_plugin_id(plugin_id)
        return removed_url


def run_script_search(plugin, source, query, code, stopped=None):
    rows = plugin.module.search(query, code, plugin_sdk, stopped=stopped)
    films = []
    for item in rows or ():
        if not isinstance(item, dict):
            continue
        title = str(item.get('title') or '').strip()
        page_url = catalog.http_url(item.get('page_url') or item.get('url') or '')
        item_id = str(item.get('id') or page_url or '').strip()
        if not title or not item_id:
            continue
        code_val = catalog.normalize_code(item.get('code'))
        poster = catalog.http_url(item.get('poster') or item.get('cover') or item.get('thumb') or '')
        films.append(catalog.Film(
            source, item_id, title,
            str(item.get('year') or '').strip(),
            str(item.get('category') or plugin.category).strip(),
            str(item.get('note') or '脚本插件').strip(),
            str(item.get('description') or '').strip(),
            (), code_val, page_url, poster=poster,
        ))
    return films


def run_script_resolve(plugin, film, stopped=None):
    streams = plugin.module.resolve(film.page_url or film.id, plugin_sdk, stopped=stopped)
    parsed = []
    for stream in streams or ():
        if isinstance(stream, plugin_sdk.Media):
            url = catalog.http_url(stream.url)
            if url:
                parsed.append((stream.label, url, stream.referer))
        elif isinstance(stream, dict):
            url = catalog.http_url(stream.get('url'))
            if url:
                parsed.append((str(stream.get('label') or '').strip(), url, str(stream.get('referer') or '').strip()))
    if not parsed:
        raise ValueError('该插件未返回可播放的线路。')
    lines = tuple((label or f'线路 {i}', (('正片', url),)) for i, (label, url, _) in enumerate(parsed, 1))
    referers = tuple((url, ref) for _, url, ref in parsed if ref)
    return lines, referers
