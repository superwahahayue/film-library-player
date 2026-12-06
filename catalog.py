"""Import source configurations and query catalog providers."""

from dataclasses import dataclass, replace
from http.client import HTTPException
import json
import re
import unicodedata
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qsl, unquote, urlencode, urljoin, urlsplit, urlunsplit
from urllib.request import Request, build_opener
import xml.etree.ElementTree as ET

from web_catalog import LEGACY_WEB_ORIGINS, SITES
from web_playback import USER_AGENT, resolve_media
from zh_fold import fold_cjk


@dataclass(frozen=True)
class Source:
    name: str
    url: str
    kind: str = 'maccms'
    detail_url: str = ''


@dataclass(frozen=True)
class Film:
    source: Source
    id: str
    title: str
    year: str
    category: str
    note: str
    description: str
    lines: tuple
    code: str = ''
    page_url: str = ''
    stream_referers: tuple = ()
    poster: str = ''


BUILTIN_WEB_SITES = {site.origin + '/': site for site in SITES}
WEB_SITES = dict(BUILTIN_WEB_SITES)
WEB_SOURCES = tuple(Source(site.name, url, 'web') for url, site in BUILTIN_WEB_SITES.items())
SCRIPT_PLUGINS = {}


def find_web_url_by_plugin_id(plugin_id):
    if not plugin_id:
        return ''
    for url, site in WEB_SITES.items():
        if site.plugin_id == plugin_id:
            return url
    return ''


def register_web_site(site):
    new_url = site.origin.rstrip('/') + '/'
    old_url = ''
    if site.plugin_id:
        for url, existing in list(WEB_SITES.items()):
            if existing.plugin_id == site.plugin_id and url != new_url:
                old_url = url
                WEB_SITES.pop(url, None)
    WEB_SITES[new_url] = site
    return old_url


def unregister_web_site(url, plugin_id=''):
    if url in WEB_SITES and url not in BUILTIN_WEB_SITES:
        WEB_SITES.pop(url, None)
    elif url in BUILTIN_WEB_SITES:
        WEB_SITES[url] = BUILTIN_WEB_SITES[url]
    if plugin_id:
        for existing_url, existing_site in list(WEB_SITES.items()):
            if existing_site.plugin_id == plugin_id and existing_url not in BUILTIN_WEB_SITES:
                WEB_SITES.pop(existing_url, None)


def register_script_plugin(plugin):
    old_url = ''
    for url, existing in list(SCRIPT_PLUGINS.items()):
        if existing.id == plugin.id and url != plugin.url:
            old_url = url
            SCRIPT_PLUGINS.pop(url, None)
    SCRIPT_PLUGINS[plugin.url] = plugin
    return old_url


def unregister_script_plugin(url):
    SCRIPT_PLUGINS.pop(url, None)


def http_url(value):
    if not isinstance(value, str):
        return ''
    value = value.strip()
    if any(c.isspace() or ord(c) < 32 for c in value) or '\\' in value:
        return ''
    try:
        url = urlsplit(value)
        if url.scheme not in ('https', 'http') or not url.hostname or url.username or url.password:
            return ''
        host = url.hostname.lower()
        port = url.port
    except ValueError:
        return ''
    if ':' in host:
        host = f'[{host}]'
    if port is not None and (url.scheme, port) not in (('http', 80), ('https', 443)):
        host = f'{host}:{port}'
    return urlunsplit((url.scheme, host, url.path or '/', url.query, ''))


def source_entries(raw):
    raw = raw.strip().lstrip('\ufeff')
    if not raw:
        raise ValueError('请输入片源清单或接口地址。')
    if raw.startswith(('{', '[')):
        try:
            data = json.loads(raw)
        except ValueError:
            repaired = re.sub(r'\\(?=\r?$)', '', raw, flags=re.MULTILINE)
            repaired = repaired.translate(str.maketrans({'“': '"', '”': '"'}))
            repaired = repaired.replace(r'\://', '://').replace(r'\.', '.')
            try:
                data = json.loads(repaired)
            except ValueError as error:
                raise ValueError(f'JSON 格式有误（第 {error.lineno} 行）。') from error
        if isinstance(data, list):
            return data
        if isinstance(data, dict):
            if 'pluginLists' in data:
                raise ValueError('这是 CloudStream 扩展仓库，请导入本播放器的 JSON 片源清单。')
            if isinstance(data.get('sources'), list):
                return data['sources']
            if isinstance(data.get('sites'), list):
                return [item if isinstance(item, dict) and str(item.get('type')) == '1' else None
                        for item in data['sites']]
            return [data]
        raise ValueError('需要包含片源对象的 JSON 或分行清单。')
    entries = []
    for line in raw.splitlines():
        line = line.strip()
        if line and not line.startswith(('#', '//')):
            if '|' in line:
                name, url, *_ = line.split('|')
                entries.append({'name': name, 'url': url})
            else:
                entries.append({'url': line})
    return entries


def import_sources(raw, existing=()):
    added, invalid, duplicates = [], 0, 0
    seen = {source.url for source in existing}
    for entry in source_entries(raw):
        if isinstance(entry, str):
            entry = {'url': entry}
        if not isinstance(entry, dict):
            invalid += 1
            continue
        url = http_url(entry.get('url') or entry.get('api') or entry.get('endpoint'))
        kind = entry.get('kind', 'maccms')
        detail_url = http_url(entry.get('detail_url'))
        if (not url or kind not in ('maccms', 'json', 'web', 'plugin') or
                (kind == 'web' and url not in WEB_SITES) or
                (kind == 'plugin' and url not in SCRIPT_PLUGINS) or
                (entry.get('detail_url') and (not detail_url or kind != 'json'))):
            invalid += 1
        elif url in seen:
            duplicates += 1
        else:
            name = str(entry.get('name') or '').strip() or urlsplit(url).hostname
            added.append(Source(name[:80], url, kind, detail_url))
            seen.add(url)
    return added, invalid, duplicates


def parse_payload(body):
    stripped = body.lstrip(b'\xef\xbb\xbf \t\r\n')
    if stripped.startswith((b'{', b'[')):
        data = json.loads(body.decode('utf-8-sig'))
        if isinstance(data, dict) and isinstance(data.get('list'), list):
            return [item for item in data['list'] if isinstance(item, dict)]
        if isinstance(data, list):
            return [item for item in data if isinstance(item, dict)]
        raise ValueError('接口响应缺少片库列表。')
    if stripped.startswith((b'<?xml', b'<rss', b'<list')) and b'<!DOCTYPE' not in body.upper():
        root = ET.fromstring(body)
        if root.tag not in ('rss', 'list'):
            raise ValueError('接口未返回点播 XML。')
        aliases = {'id': 'vod_id', 'name': 'vod_name', 'year': 'vod_year',
                   'type': 'type_name', 'note': 'vod_remarks', 'des': 'vod_content',
                   'pic': 'vod_pic', 'code': 'vod_code', 'number': 'vod_number'}
        items = []
        for item in root.iter('video'):
            values = {field: item.findtext(tag, '') for tag, field in aliases.items()}
            lines = item.findall('dl/dd')
            values['vod_play_from'] = '$$$'.join(line.attrib.get('flag', '') for line in lines)
            values['vod_play_url'] = '$$$'.join(line.text or '' for line in lines)
            items.append(values)
        return items
    raise ValueError('接口未返回片库 JSON 或 XML。')


def fetch_body(endpoint, *, fresh=False, accept=None, user_agent=None, **params):
    parts = urlsplit(endpoint)
    query = [(key, value) for key, value in parse_qsl(parts.query, keep_blank_values=True) if key not in params]
    url = urlunsplit(parts._replace(query=urlencode(query + list(params.items()))))
    headers = {
        'Accept': accept or 'application/json, application/xml, text/xml, */*',
        'User-Agent': user_agent or 'FilmLibrary/1.0',
    }
    if user_agent:
        headers['Accept-Language'] = 'zh-CN,zh;q=0.9,en;q=0.8'
    if fresh:
        headers['Cache-Control'] = 'no-cache'
    request = Request(url, headers=headers)
    try:
        with build_opener().open(request, timeout=12) as response:
            body = response.read(2_000_001)
        if len(body) > 2_000_000:
            raise ValueError('接口响应超过 2 MB。')
        return body
    except HTTPError as error:
        if error.headers.get('cf-mitigated') == 'challenge':
            raise ValueError('站点要求浏览器验证（HTTP 403）。') from error
        raise ValueError(f'HTTP {error.code}') from error
    except (URLError, TimeoutError, OSError, HTTPException) as error:
        reason = error.reason if isinstance(error, URLError) else error
        if isinstance(reason, TimeoutError):
            raise ValueError('连接超时。') from error
        raise ValueError(f'连接失败（{reason}）。') from error


def fetch_items(source, *, fresh=False, **params):
    parts = urlsplit(source.url)
    endpoints = [source.url]
    if parts.scheme == 'http' and parts.port is None:
        endpoints.append(urlunsplit(parts._replace(scheme='https')))
    for endpoint in endpoints:
        try:
            return parse_payload(fetch_body(endpoint, fresh=fresh, **params))
        except (ET.ParseError, UnicodeError, json.JSONDecodeError) as error:
            failure = ValueError('片库数据格式有误。')
            failure.__cause__ = error
        except ValueError as error:
            failure = error
        if endpoint == source.url:
            first_failure = failure
    raise first_failure


def fetch_json(endpoint, *, fresh=False, **params):
    try:
        return json.loads(fetch_body(endpoint, fresh=fresh, **params).decode('utf-8-sig'))
    except (UnicodeError, json.JSONDecodeError) as error:
        raise ValueError('接口未返回有效的 JSON。') from error


def fetch_manifest(url):
    data = fetch_json(url)
    if isinstance(data, dict) and 'pluginLists' in data:
        raise ValueError('这是 CloudStream 扩展仓库，请使用本播放器的 JSON 片源清单。')
    if not isinstance(data, list) and not (isinstance(data, dict) and
            (isinstance(data.get('sources'), list) or isinstance(data.get('sites'), list))):
        raise ValueError('清单链接须返回 JSON 片源数组、sources 清单或 TVBox 清单。')
    return json.dumps(data, ensure_ascii=False)


def title_key(value):
    return re.sub(r'[^\w]+', '', fold_cjk(unicodedata.normalize('NFKC', value or '')).casefold())


SITE_SUFFIX_RE = re.compile(
    r'\s*[-|–—]\s*(?:H[動动]漫/裏番/[線线]上看\s*[-|–—]\s*)?'
    r'(?:Hanime1?\.me|Hanime|MissAV|JAVHd|JavGuru|Javtiful|SuperJav|Vlxx|Eporner|Xvideos|HentaiCity|七色番)\s*$',
    re.I,
)
NOISE_TAG_RE = re.compile(
    r'[\[\【(（]\s*(?:中文字幕|中字[后後][补補]|中字|无修正|無修正|无修|無修|步兵|骑兵|騎兵|'
    r'生肉|熟肉|未[删刪][减減]|完[结結]|全集|高清|蓝光|藍光|国语|國語|粤语|粵語|双语|雙語|'
    r'uncensored|chinese|sub(?:bed)?|raw|hd|fhd|4k|1080p|720p|480p|ai)\s*[\]\】)）]',
    re.I,
)
ANY_BRACKET_RE = re.compile(r'[\[\【][^\]\】]{1,24}[\]\】]')
ANIME_FORMAT_RE = re.compile(r'(?:^\s*(?:OVA|OAD)\b\s*|\s*\bTHE\s+ANIMATION\b\s*$)', re.I)
QUERY_SPLIT = re.compile(r'[\s·\-_/|:：,，、()（）\[\]【】《》「」『』～~!！?？]+')


def clean_query(value):
    text = (value or '').strip()
    while True:
        updated = SITE_SUFFIX_RE.sub('', text).strip()
        if updated == text:
            break
        text = updated
    return re.sub(r'\s+', ' ', text).strip()


def core_title(value):
    text = clean_query(value)
    stripped = NOISE_TAG_RE.sub(' ', text)
    stripped = ANIME_FORMAT_RE.sub(' ', stripped)
    stripped = re.sub(r'\s+', ' ', stripped).strip()
    return stripped if title_key(stripped) else text


def search_queries(query, code):
    if code:
        return code_spellings(query, code)
    primary = clean_query(query)
    if not primary:
        return ()
    candidates = [primary]
    core = core_title(primary)
    if core and core != primary:
        candidates.append(core)
    no_brackets = re.sub(r'\s+', ' ', ANIME_FORMAT_RE.sub(' ', ANY_BRACKET_RE.sub(' ', primary))).strip()
    if no_brackets and len(title_key(no_brackets)) >= 2 and no_brackets not in candidates:
        candidates.append(no_brackets)
    return tuple(candidates)


def query_tokens(value):
    return tuple(dict.fromkeys(tok for part in QUERY_SPLIT.split(value or '') if (tok := title_key(part))))


def match_relevance(title, query, *, code='', film_code=''):
    """Return relevance tier (0=best .. 3=token/prefix match) or None if irrelevant."""
    if not title:
        return None
    if code:
        if film_code == code:
            return 0
        if not film_code and code in title_codes(title):
            return 1
        return None
    cleaned_q = clean_query(query)
    q_key = title_key(cleaned_q)
    if not q_key:
        return None
    t_key = title_key(title)
    if not t_key:
        return None
    cq_key = title_key(core_title(cleaned_q))
    ct_key = title_key(core_title(title))
    if t_key == q_key or (cq_key and ct_key == cq_key):
        return 0
    if t_key.startswith(q_key) or (cq_key and ct_key.startswith(cq_key)):
        return 1
    if q_key in t_key or (cq_key and cq_key in ct_key):
        return 2
    if cq_key and len(ct_key) >= 4 and ct_key in cq_key:
        return 2
    tokens = query_tokens(core_title(cleaned_q))
    if len(tokens) > 1 and all(tok in t_key for tok in tokens):
        return 3
    if cq_key and len(ct_key) >= 3 and cq_key.startswith(ct_key) and len(ct_key) * 2 >= len(cq_key):
        return 3
    return None


CODE_SEPARATOR = r'[\s_\-‐‑‒–—―−]*'
CODE_BODY = (
    rf'(?P<fc2>FC2){CODE_SEPARATOR}(?:PPV{CODE_SEPARATOR})?(?P<ppv>[0-9]{{4,10}})'
    rf'|(?P<prefix>[0-9]?[A-Z]{{2,12}}){CODE_SEPARATOR}(?P<serial>[0-9]{{3,8}})'
    rf'|(?P<date>[0-9]{{6}})[_\-‐‑‒–—―−](?P<dated_serial>[0-9]{{3,5}})'
)
CATALOG_CODE = re.compile(rf'(?<![A-Z0-9])(?:{CODE_BODY})(?![A-Z0-9])')


def format_code(match):
    if match['fc2']:
        return f"FC2-PPV-{match['ppv']}"
    if match['date']:
        return f"{match['date']}-{match['dated_serial']}"
    return f"{match['prefix']}-{match['serial']}"


def normalize_code(value):
    if isinstance(value, str):
        match = CATALOG_CODE.fullmatch(unicodedata.normalize('NFKC', value).strip().upper())
        if match:
            return format_code(match)
    return ''


def title_codes(title):
    normalized = unicodedata.normalize('NFKC', title).upper()
    return (format_code(match) for match in CATALOG_CODE.finditer(normalized))


def code_spellings(query, code):
    if not code:
        return (query,)
    compact = code.replace('-', '')
    if code.startswith('FC2-PPV-'):
        alternative = code.replace('-PPV', '')
    elif code[0].isdigit():
        alternative = code.replace('-', '_')
    else:
        alternative = code.replace('-', ' ')
    return tuple(dict.fromkeys((code, unicodedata.normalize('NFKC', query).upper(), compact, alternative)))


def is_direct_media(url):
    path = urlsplit(url).path.lower()
    return path.endswith(('.m3u8', '.mpd', '.mp4', '.m4v', '.mov', '.webm', '.mkv', '.avi', '.flv', '.ts'))


def episode_identity(label):
    text = re.sub(r'\s+', '', unicodedata.normalize('NFKC', label).casefold())
    match = re.fullmatch(r's(\d+)e(\d+)', text)
    if match:
        return ('season', int(match[1]), int(match[2]))
    match = re.fullmatch(r'(?:第|ep(?:isode)?|e)?(\d+)(?:[集话話期])?', text)
    if match:
        return ('episode', int(match[1]))
    if text in ('正片', '电影正片', '全片', 'feature'):
        return ('feature',)
    return None


def parse_lines(item):
    names = str(item.get('vod_play_from') or item.get('play_from') or '').split('$$$')
    groups = str(item.get('vod_play_url') or item.get('play_url') or '').split('$$$')
    lines = []
    for i, group in enumerate(groups):
        episodes = []
        for part in group.split('#'):
            label = ''
            url = http_url(part)
            if not url and '$' in part:
                label, raw_url = part.split('$', 1)
                url = http_url(raw_url)
            if url:
                episodes.append((label.strip() or f'播放 {len(episodes) + 1}', url))
        if episodes:
            name = names[i].strip() if i < len(names) else ''
            lines.append((name or f'线路 {i + 1}', tuple(episodes)))
    return tuple(lines)


def make_film(source, item):
    code = normalize_code(item.get('vod_code')) or normalize_code(item.get('vod_number'))
    poster = http_url(item.get('vod_pic') or item.get('pic') or '')
    return Film(source, str(item.get('vod_id') or ''), str(item.get('vod_name') or '').strip(),
                str(item.get('vod_year') or '').strip(), str(item.get('type_name') or '').strip(),
                str(item.get('vod_remarks') or '').strip(), str(item.get('vod_content') or item.get('vod_blurb') or ''),
                parse_lines(item), code, poster=poster)


def make_json_film(source, item):
    def field(name):
        value = item.get(name)
        return str(value).strip() if isinstance(value, (str, int)) else ''

    lines = []
    for line in object_list(item.get('lines')):
        episodes = []
        for episode in object_list(line.get('episodes')):
            address = http_url(episode.get('url'))
            if address:
                name = str(episode.get('name') or f'第{len(episodes) + 1}集').strip()
                episodes.append((name, address))
        if episodes:
            name = str(line.get('name') or f'线路 {len(lines) + 1}').strip()
            lines.append((name, tuple(episodes)))
    address = http_url(item.get('play_url'))
    if not lines and address:
        lines.append(('默认线路', (('正片', address),)))
    code = normalize_code(field('code')) or normalize_code(field('number'))
    poster = http_url(field('poster') or field('cover') or field('thumb') or field('pic') or field('image'))
    return Film(source, field('id'), field('title') or code, field('year'), field('category'),
                field('note'), field('description'), tuple(lines), code, poster=poster)


def object_list(value):
    return [item for item in value if isinstance(item, dict)] if isinstance(value, list) else []


class MacCMSProvider:
    @staticmethod
    def search_pages(source, query):
        for action in ('videolist', 'list'):
            yield lambda action=action: [make_film(source, item) for item in fetch_items(source, ac=action, wd=query)]

    @staticmethod
    def detail_pages(film, refresh):
        for action in ('detail', 'videolist'):
            yield lambda action=action: [make_film(film.source, item) for item in
                                         fetch_items(film.source, fresh=refresh, ac=action, ids=film.id)]

    @staticmethod
    def probe(source):
        return f'目录可读取（当前页 {len(fetch_items(source, ac="list"))} 条）'


class JsonProvider:
    @staticmethod
    def search_page(source, query, *, fresh=False):
        data = fetch_json(source.url, q=query, fresh=fresh)
        rows = data.get('items') if isinstance(data, dict) else data
        if not isinstance(rows, list):
            raise ValueError('扩展接口的搜索响应须包含 items 数组。')
        return [make_json_film(source, item) for item in object_list(rows)]

    @classmethod
    def search_pages(cls, source, query):
        yield lambda: cls.search_page(source, query)

    @classmethod
    def detail_pages(cls, film, refresh):
        source = film.source
        if source.detail_url:
            def fetch_detail():
                data = fetch_json(source.detail_url, fresh=refresh, id=film.id)
                item = data.get('item', data) if isinstance(data, dict) else None
                if not isinstance(item, dict):
                    raise ValueError('扩展接口的详情响应须包含影片对象。')
                return [make_json_film(source, item)]
            yield fetch_detail
        else:
            yield lambda: cls.search_page(source, film.code or film.title, fresh=refresh)

    @classmethod
    def probe(cls, source):
        return f'搜索接口可读取（测试返回 {len(cls.search_page(source, "ABC-123"))} 条）'


class WebProvider:
    @staticmethod
    def search_pages(source, query):
        site = WEB_SITES[source.url]
        seen = set()
        new_results = True

        def load(page):
            nonlocal new_results
            endpoint = site.endpoint(query, page)
            body = fetch_body(endpoint, accept='text/html, application/json, */*;q=0.8', user_agent=USER_AGENT)
            films = []
            allowed_hosts = {
                (urlsplit(endpoint).hostname or '').removeprefix('www.'),
                (urlsplit(site.origin).hostname or '').removeprefix('www.'),
            }
            for title, href, raw_poster in site.results_with_posters(body):
                url = http_url(urljoin(endpoint, href)) if href else ''
                host = (urlsplit(url).hostname or '').removeprefix('www.') if url else ''
                if not url or url in seen or host not in allowed_hosts:
                    continue
                seen.add(url)
                poster = http_url(urljoin(endpoint, raw_poster)) if raw_poster else ''
                slug = unquote(urlsplit(url).path).rstrip('/').rsplit('/', 1)[-1]
                codes = tuple(dict.fromkeys((*title_codes(title), *title_codes(slug))))
                films.append(Film(source, url, title, '', site.category, '站内播放', '', (),
                                  codes[0] if len(codes) == 1 else '', url, poster=poster))
            new_results = bool(films)
            return films

        for page in range(1, site.pages + 1):
            if not new_results:
                break
            new_results = False
            yield lambda page=page: load(page)

    @staticmethod
    def probe(source):
        site = WEB_SITES[source.url]
        sample = 'ABC-123' if site.scope == 'code' else 'test'
        load = next(WebProvider.search_pages(source, sample))
        return f'搜索接口可读取（测试返回 {len(load())} 条）'

    @staticmethod
    def detail_pages(film, refresh):
        return ()


class ScriptPluginProvider:
    @staticmethod
    def search_pages(source, query):
        from plugin_manager import run_script_search

        plugin = SCRIPT_PLUGINS.get(source.url)
        if plugin is None:
            raise ValueError('该脚本插件尚未安装或已被卸载。')
        yield lambda: run_script_search(plugin, source, query, normalize_code(query))

    @staticmethod
    def probe(source):
        plugin = SCRIPT_PLUGINS.get(source.url)
        if plugin is None:
            raise ValueError('该脚本插件尚未安装。')
        sample = 'ABC-123' if plugin.scope == 'code' else 'test'
        load = next(ScriptPluginProvider.search_pages(source, sample))
        return f'脚本插件可读取（测试返回 {len(load())} 条）'

    @staticmethod
    def detail_pages(film, refresh):
        return ()


PROVIDERS = {'maccms': MacCMSProvider, 'json': JsonProvider, 'web': WebProvider, 'plugin': ScriptPluginProvider}


def probe_source(source):
    return PROVIDERS[source.kind].probe(source)


def search(source, query, *, code=None, stopped=None):
    cleaned = clean_query(query)
    if code is None:
        code = normalize_code(cleaned)
    provider = PROVIDERS[source.kind]
    site = WEB_SITES.get(source.url) if source.kind == 'web' else None
    trust_search = bool(not code and site and site.trust_search)
    last_error = None
    succeeded = False
    for spelling in search_queries(cleaned, code):
        for load in provider.search_pages(source, spelling):
            if stopped is not None and stopped.is_set():
                return []
            try:
                films = load()
            except ValueError as error:
                last_error = error
                continue
            succeeded = True
            ranked = []
            for idx, film in enumerate(films):
                tier = match_relevance(film.title, cleaned, code=code, film_code=film.code)
                if tier is None:
                    if trust_search and film.title:
                        tier = 4
                    else:
                        continue
                matched = replace(film, code=code) if code else film
                # For server-matched alias results (tier 4), preserve server order; otherwise prefer shorter exact titles.
                secondary = idx if tier == 4 else len(title_key(matched.title))
                ranked.append((tier, secondary, idx, matched))
            if ranked:
                ranked.sort(key=lambda item: (item[0], item[1], item[2]))
                return [item[3] for item in ranked[:40]]
        if not succeeded and last_error:
            raise last_error
    return []


def details(film, *, refresh=False, stopped=None):
    if film.lines and not refresh:
        return film
    if film.source.kind == 'plugin':
        from plugin_manager import run_script_resolve

        plugin = SCRIPT_PLUGINS.get(film.source.url)
        if plugin is None:
            raise ValueError('该脚本插件尚未安装。')
        lines, referers = run_script_resolve(plugin, film, stopped=stopped)
        return replace(film, lines=lines, stream_referers=referers)
    if film.page_url and film.source.kind == 'web':
        site = WEB_SITES[film.source.url]
        streams = resolve_media(
            site.name, film.page_url, stopped=stopped,
            resolver=site.resolver, regex_streams=site.regex_streams,
        )
        lines = tuple((stream.label or f'线路 {number}', (('正片', stream.url),))
                      for number, stream in enumerate(streams, 1))
        return replace(film, lines=lines, stream_referers=tuple((s.url, s.referer) for s in streams))
    if not film.id:
        raise ValueError('该条目缺少影片 ID 和播放地址。')
    for load in PROVIDERS[film.source.kind].detail_pages(film, refresh):
        try:
            matches = load()
        except ValueError:
            continue
        for updated in matches:
            if updated.id == film.id and updated.lines and (not film.code or not updated.code or updated.code == film.code):
                return Film(film.source, film.id, updated.title or film.title, updated.year or film.year,
                            updated.category or film.category, updated.note or film.note,
                            updated.description or film.description, updated.lines, updated.code or film.code,
                            film.page_url, film.stream_referers, updated.poster or film.poster)
    raise ValueError('这个源返回了片目，但详情没有可用的播放地址。')
