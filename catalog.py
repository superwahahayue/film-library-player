"""Import and query MacCMS-compatible catalog endpoints."""

from dataclasses import dataclass
import json
import re
import unicodedata
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit
from urllib.request import Request, urlopen
import xml.etree.ElementTree as ET


@dataclass(frozen=True)
class Source:
    name: str
    url: str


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
        url = http_url(entry.get('url') or entry.get('api') or entry.get('endpoint')) if isinstance(entry, dict) else ''
        if not url:
            invalid += 1
        elif url in seen:
            duplicates += 1
        else:
            name = str(entry.get('name') or '').strip() or urlsplit(url).hostname
            added.append(Source(name[:80], url))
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
                   'type': 'type_name', 'note': 'vod_remarks', 'des': 'vod_content'}
        items = []
        for item in root.iter('video'):
            values = {field: item.findtext(tag, '') for tag, field in aliases.items()}
            lines = item.findall('dl/dd')
            values['vod_play_from'] = '$$$'.join(line.attrib.get('flag', '') for line in lines)
            values['vod_play_url'] = '$$$'.join(line.text or '' for line in lines)
            items.append(values)
        return items
    raise ValueError('接口未返回片库 JSON 或 XML。')


def fetch_items(source, *, fresh=False, **params):
    parts = urlsplit(source.url)
    query = [(key, value) for key, value in parse_qsl(parts.query, keep_blank_values=True) if key not in params]
    url = urlunsplit(parts._replace(query=urlencode(query + list(params.items()))))
    headers = {'Accept': 'application/json, application/xml, text/xml, */*', 'User-Agent': 'FilmLibrary/1.0'}
    if fresh:
        headers['Cache-Control'] = 'no-cache'
    request = Request(url, headers=headers)
    try:
        with urlopen(request, timeout=6) as response:
            body = response.read(2_000_001)
        if len(body) > 2_000_000:
            raise ValueError('接口响应超过 2 MB。')
        return parse_payload(body)
    except HTTPError as error:
        raise ValueError(f'HTTP {error.code}') from error
    except (URLError, TimeoutError, OSError) as error:
        raise ValueError('连接失败或超时。') from error
    except (ET.ParseError, UnicodeError, json.JSONDecodeError) as error:
        raise ValueError('片库数据格式有误。') from error


def title_key(value):
    return re.sub(r'[^\w]+', '', unicodedata.normalize('NFKC', value).casefold())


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
    return Film(source, str(item.get('vod_id') or ''), str(item.get('vod_name') or '').strip(),
                str(item.get('vod_year') or '').strip(), str(item.get('type_name') or '').strip(),
                str(item.get('vod_remarks') or '').strip(), str(item.get('vod_content') or item.get('vod_blurb') or ''),
                parse_lines(item))


def search(source, query):
    query_key = title_key(query)
    last_error = None
    succeeded = False
    for action in ('videolist', 'list'):
        try:
            rows = fetch_items(source, ac=action, wd=query)
        except ValueError as error:
            last_error = error
            continue
        succeeded = True
        matches = [make_film(source, item) for item in rows
                   if query_key in title_key(str(item.get('vod_name') or '')) and item.get('vod_name')]
        if matches:
            return matches[:40]
    if not succeeded and last_error:
        raise last_error
    return []


def details(film, *, refresh=False):
    if film.lines and not refresh:
        return film
    if not film.id:
        raise ValueError('该条目缺少影片 ID 和播放地址。')
    for action in ('detail', 'videolist'):
        try:
            matches = fetch_items(film.source, fresh=refresh, ac=action, ids=film.id)
        except ValueError:
            continue
        for item in matches:
            if str(item.get('vod_id') or '') == film.id:
                updated = make_film(film.source, item)
                if updated.lines:
                    return Film(film.source, film.id, updated.title or film.title, updated.year or film.year,
                                updated.category or film.category, updated.note or film.note,
                                updated.description or film.description, updated.lines)
    raise ValueError('这个源返回了片目，但详情没有可用的播放地址。')
