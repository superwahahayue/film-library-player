"""Resolve media published by the six web catalogs without executing page scripts."""

from base64 import b64decode
from dataclasses import dataclass
from http.client import HTTPException
from http.cookiejar import CookieJar
import json
import re
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urljoin, urlsplit
from urllib.request import HTTPCookieProcessor, Request, build_opener

from bs4 import BeautifulSoup


USER_AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36'
MEDIA_PATH = re.compile(r'\.(?:m3u8|mpd|mp4|webm)$', re.I)
MEDIA_VALUE = re.compile(
    r'''(?:["']?(?:file|src|source[\w]*|hls[24])["']?)\s*[:=]\s*\\?["']([^"'\\\s]+)''', re.I)
PACKED = re.compile(
    r"""eval\(function\(p,a,c,k,e,[rd]\).*?\}\('((?:\\.|[^'\\])*)',\s*(\d+),\s*(\d+),"""
    r"""\s*'((?:\\.|[^'\\])*)'\.split\('\|'\)""", re.S)
PLAYER_HOSTS = (
    'vide0.net', 'streamtape.com', 'watchadsontape.com', 'stbturbo.xyz', 'turbovid.xyz',
    'turbovid.vip', 'mycloudz.cc', 'cloudwish.xyz', 'streambeast.upn.one', 'luminscdn.xyz',
    'emturbovid.com', 'fc2stream.tv', 'voe.sx', 'doodstream.com', 'dood.watch', 'streamwish.to',
)
SUPREME = 'https://lk1.supremejav.com/supjav.php'


def web_url(base, value):
    if not value or any(char.isspace() or ord(char) < 32 for char in value):
        return ''
    try:
        url = urljoin(base, value)
        parts = urlsplit(url)
        if parts.scheme == 'https' and parts.hostname and not parts.username and not parts.password:
            return parts._replace(fragment='').geturl()
    except ValueError:
        pass
    return ''


def unpacked_scripts(body):
    alphabet = '0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ'
    for match in list(PACKED.finditer(body))[:8]:
        script, radix, count, data = match.groups()
        radix, count = int(radix), int(count)
        words = data.split('|')
        if not 2 <= radix <= 62 or count > 10000 or len(script) > 300000:
            continue

        def substitute(token):
            value = token.group()
            if len(value) > 8:
                return value
            index = 0
            for char in value:
                digit = alphabet.find(char)
                if digit < 0 or digit >= radix:
                    return value
                index = index * radix + digit
            return words[index] or value if index < min(count, len(words)) else value

        yield re.sub(r'\b[0-9a-zA-Z]+\b', substitute, script).replace(r'\/', '/')


def decoded_url(value):
    value = value.strip()
    if value.startswith(('https://', '/', '//')):
        return value
    cleaned = re.sub(r'\s+', '', value)
    if not cleaned:
        return ''
    padded = cleaned + '=' * (-len(cleaned) % 4)
    try:
        return b64decode(padded, validate=True).decode('utf-8')
    except (ValueError, UnicodeError):
        return ''


@dataclass(frozen=True)
class Media:
    url: str
    referer: str
    label: str = ''


class PlaybackPage:
    def __init__(self):
        self.opener = build_opener(HTTPCookieProcessor(CookieJar()))

    def read(self, url, referer, fields=None):
        headers = {'User-Agent': USER_AGENT, 'Referer': referer}
        data = None
        if fields is not None:
            data = urlencode(fields).encode()
            headers['X-Requested-With'] = 'XMLHttpRequest'
        try:
            with self.opener.open(Request(url, data=data, headers=headers), timeout=6) as response:
                body = response.read(2_000_001)
                if len(body) > 2_000_000:
                    raise ValueError('播放页面响应过大。')
                return response.geturl(), body.decode('utf-8', errors='replace')
        except HTTPError as error:
            if error.headers.get('cf-mitigated') == 'challenge':
                raise ValueError('该来源要求在浏览器中完成验证。') from error
            raise ValueError(f'播放接口返回 HTTP {error.code}。') from error
        except (URLError, TimeoutError, OSError, HTTPException) as error:
            raise ValueError('连接播放接口失败或超时。') from error


def direct_media(base, body, document):
    for node in document.select('video[src], video source[src], meta[property="og:video:url"]'):
        url = web_url(base, node.get('src') or node.get('content'))
        if url:
            yield Media(url, base, node.get('label', ''))
    normalized = body.replace(r'\/', '/').replace(r'\u0026', '&')
    for script in (*unpacked_scripts(normalized), normalized):
        for match in MEDIA_VALUE.finditer(script):
            url = web_url(base, match[1])
            if url and MEDIA_PATH.search(urlsplit(url).path):
                yield Media(url, base)


def player_links(document, body, base, site, request):
    if site == 'JAVHd':
        for button in document.select('.button_choice_server[data-embed]'):
            yield decoded_url(button['data-embed'])
    if site == 'JavGuru':
        for token in re.findall(r'"iframe_url"\s*:\s*"([A-Za-z0-9+/=]+)"', body):
            yield decoded_url(token)
        container = re.search(r"cid:\s*'([a-z0-9]+)'", body)
        route = re.search(r"rtype:\s*'([a-z]+)'", body)
        keys = re.findall(r"'(data-[a-z0-9]+)'", body)[:3]
        node = document.find(id=container[1]) if container else None
        if route and node and len(keys) == 3:
            token = ''.join(node.get(key, '') for key in keys)
            if len(token) >= 6:
                yield '/searcho/?' + urlencode({route[1] + 'r': token[::-1]})
    if site == 'SuperJav':
        for button in document.select('a.btn-server[data-link]')[:3]:
            gate = SUPREME + '?' + urlencode({'l': button['data-link']})
            try:
                _, reply = request.read(gate, base)
            except ValueError:
                continue
            token = re.search(r"""var\s+OLID\s*=\s*['"]([^'"]+)""", reply)
            if token:
                yield SUPREME + '?' + urlencode({'c': token[1][::-1]})
    for frame in document.select('iframe[src]'):
        yield frame['src']


def site_api(site, base, body, request):
    if site == 'Javtiful':
        endpoint = re.search(r'"endpoint"\s*:\s*"(/video/\d+/playback)"', body)
        ticket = re.search(r'"ticket"\s*:\s*"([^"]+)"', body)
        if not endpoint or not ticket:
            return
        _, reply = request.read(urljoin(base, endpoint[1]), base, {'ticket': ticket[1]})
        result = json.loads(reply)
        for row in (result.get('sources') or ()) if isinstance(result, dict) else ():
            if isinstance(row, dict) and isinstance(row.get('src'), str):
                url = web_url(base, row['src'].replace(r'\/', '/'))
                if url:
                    yield Media(url, base, str(row.get('label') or ''))
    elif site == 'Vlxx':
        identifier = urlsplit(base).path.rstrip('/').rsplit('/', 1)[-1]
        if identifier.isdecimal():
            _, reply = request.read(urljoin(base, '/ajax.php'), base,
                                    {'vlxx_server': '1', 'id': identifier, 'server': '1'})
            decoded = reply.replace(r'\"', '"').replace(r'\/', '/').replace(r'\\/', '/')
            yield from direct_media(base, decoded, BeautifulSoup(decoded, 'html.parser'))


def resolve_media(site, page_url, *, stopped=None):
    if stopped is not None and stopped.is_set():
        return ()
    request = PlaybackPage()
    base, body = request.read(page_url, page_url)
    document = BeautifulSoup(body, 'html.parser')
    streams = list(direct_media(base, body, document))
    error = None
    try:
        if stopped is None or not stopped.is_set():
            streams.extend(site_api(site, base, body, request))
    except ValueError as problem:
        error = problem
    if not streams and site in ('JAVHd', 'JavGuru', 'SuperJav', 'Vlxx'):
        pending = [(x, base, 0) for x in list(player_links(document, body, base, site, request))[:8]]
        base_host = (urlsplit(base).hostname or '').removeprefix('www.')
        hosts = {host.removeprefix('www.') for host in (*PLAYER_HOSTS, base_host, 'lk1.supremejav.com') if host}
        seen = {base}
        for value, referer, depth in pending:
            if stopped is not None and stopped.is_set():
                return ()
            url = web_url(referer, value)
            if not url or url in seen:
                continue
            if MEDIA_PATH.search(urlsplit(url).path):
                streams.append(Media(url, referer))
                break
            host = (urlsplit(url).hostname or '').removeprefix('www.')
            if host not in hosts:
                continue
            seen.add(url)
            try:
                embed, markup = request.read(url, referer)
            except ValueError as problem:
                error = problem
                continue
            embedded = BeautifulSoup(markup, 'html.parser')
            streams.extend(direct_media(embed, markup, embedded))
            if streams:
                break
            if depth == 0:
                for link in player_links(embedded, markup, embed, 'JavGuru' if site == 'JavGuru' else '', request):
                    if len(pending) < 8:
                        pending.append((link, embed, 1))
    unique = {stream.url: stream for stream in reversed(streams)}
    if not unique:
        raise error or ValueError('该来源未提供可在播放器中打开的线路。')
    return tuple(reversed(unique.values()))[:8]
