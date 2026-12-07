"""Relay a single CDN's HLS resources to FFmpeg through a Keep-Alive HTTPS connection pool."""

from collections import deque
from hashlib import sha256
from http.client import BadStatusLine, HTTPException, HTTPSConnection, RemoteDisconnected
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import PurePosixPath
import re
from secrets import token_urlsafe
from shutil import copyfileobj
import ssl
from threading import Lock, Thread
from urllib.error import HTTPError
from urllib.parse import urljoin, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener, getproxies, proxy_bypass

from web_playback import USER_AGENT


def is_surrit(url):
    parts = urlsplit(url)
    host = parts.hostname or ''
    return (parts.scheme == 'https' and (host == 'surrit.com' or host.endswith('.surrit.com'))
            and not parts.username and not parts.password and parts.port in (None, 443))


class CDNRedirect(HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, msg, headers, newurl):
        if not is_surrit(newurl):
            raise HTTPError(newurl, 502, 'Unexpected CDN host', headers, fp)
        return super().redirect_request(request, fp, code, msg, headers, newurl)


class _RelayServer(ThreadingHTTPServer):
    daemon_threads = True
    block_on_close = False
    allow_reuse_address = True


class _KeepAlivePool:
    """Thread-safe per-host Keep-Alive HTTPS connection pool with HTTP-CONNECT proxy support."""

    def __init__(self, max_per_host=4, timeout=12):
        self._max = max(1, int(max_per_host))
        self._timeout = timeout
        self._lock = Lock()
        self._idle = {}  # host -> deque[HTTPSConnection]
        self._ssl_ctx = ssl.create_default_context()
        self._closed = False

    def _new_connection(self, host):
        proxy_url = getproxies().get('https') or getproxies().get('http') or ''
        if proxy_url and not proxy_bypass(host):
            parsed = urlsplit(proxy_url if '://' in proxy_url else f'http://{proxy_url}')
            if parsed.hostname:
                proxy_port = parsed.port or (443 if parsed.scheme == 'https' else 80)
                conn = HTTPSConnection(parsed.hostname, proxy_port, timeout=self._timeout, context=self._ssl_ctx)
                conn.set_tunnel(host, 443)
                return conn
        return HTTPSConnection(host, 443, timeout=self._timeout, context=self._ssl_ctx)

    def acquire(self, host):
        with self._lock:
            bucket = self._idle.get(host)
            while bucket:
                conn = bucket.popleft()
                if conn.sock is not None:
                    return conn
                try:
                    conn.close()
                except Exception:
                    pass
        return self._new_connection(host)

    def release(self, host, conn):
        if conn is None:
            return
        with self._lock:
            if self._closed or conn.sock is None:
                try:
                    conn.close()
                except Exception:
                    pass
                return
            bucket = self._idle.setdefault(host, deque())
            if len(bucket) < self._max:
                bucket.append(conn)
                return
        try:
            conn.close()
        except Exception:
            pass

    def discard(self, conn):
        if conn is None:
            return
        try:
            conn.close()
        except Exception:
            pass

    def close(self):
        with self._lock:
            self._closed = True
            buckets = list(self._idle.values())
            self._idle.clear()
        for bucket in buckets:
            for conn in bucket:
                try:
                    conn.close()
                except Exception:
                    pass


class HlsRelay:
    def __init__(self, referer):
        self.token = token_urlsafe(20)
        self.urls = {}
        self.lock = Lock()
        self.referer = referer
        page = urlsplit(referer)
        self.origin = f'{page.scheme}://{page.netloc}'
        self.opener = build_opener(CDNRedirect())
        self.pool = _KeepAlivePool(max_per_host=4, timeout=12)
        relay = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_GET(self):
                relay.serve(self)

        self.server = _RelayServer(('127.0.0.1', 0), Handler)
        self.thread = Thread(target=self.server.serve_forever, kwargs={'poll_interval': 0.1}, daemon=True)
        self.thread.start()

    def link(self, url):
        if not is_surrit(url):
            raise ValueError('播放清单引用了未知的媒体服务器。')
        extension = PurePosixPath(urlsplit(url).path).suffix
        extension = extension if re.fullmatch(r'\.[a-zA-Z0-9]{1,8}', extension) else '.bin'
        path = f'/{self.token}/{sha256(url.encode()).hexdigest()}{extension}'
        with self.lock:
            self.urls[path] = url
        return f'http://127.0.0.1:{self.server.server_port}{path}'

    def manifest(self, body, base):
        def replace_uri(match):
            return 'URI="' + self.link(urljoin(base, match[1])) + '"'

        lines = []
        for line in body.decode('utf-8-sig').splitlines():
            if line.startswith('#'):
                line = re.sub(r'\bURI="([^"]+)"', replace_uri, line)
            elif line.strip():
                line = self.link(urljoin(base, line.strip()))
            lines.append(line)
        return ('\n'.join(lines) + '\n').encode()

    def _open_pooled(self, url, headers):
        """Fetch an upstream surrit.com HTTPS URL using Keep-Alive connection reuse."""
        current = url
        req_headers = {**headers, 'Connection': 'keep-alive'}
        for _ in range(5):
            if not is_surrit(current):
                raise HTTPError(current, 502, 'Unexpected CDN host', None, None)
            parts = urlsplit(current)
            host = parts.hostname
            target = parts.path or '/'
            if parts.query:
                target += '?' + parts.query
            last_err = None
            for attempt in range(2):
                conn = self.pool.acquire(host)
                try:
                    conn.request('GET', target, headers=req_headers)
                    resp = conn.getresponse()
                except (RemoteDisconnected, BadStatusLine, ConnectionError, OSError, HTTPException) as err:
                    self.pool.discard(conn)
                    last_err = err
                    if attempt == 0:
                        continue
                    raise
                if resp.status in (301, 302, 303, 307, 308):
                    loc = resp.getheader('Location')
                    resp.read()
                    keep = not resp.will_close
                    if keep:
                        self.pool.release(host, conn)
                    else:
                        self.pool.discard(conn)
                    if not loc:
                        raise HTTPError(current, 502, 'Empty redirect location', resp.headers, None)
                    current = urljoin(current, loc)
                    break
                if resp.status >= 400:
                    resp.read()
                    if not resp.will_close:
                        self.pool.release(host, conn)
                    else:
                        self.pool.discard(conn)
                    raise HTTPError(current, resp.status, resp.reason, resp.headers, None)
                return host, conn, resp, current
            else:
                if last_err:
                    raise last_err
        raise HTTPError(current, 502, 'Too many redirects', None, None)

    def serve(self, handler):
        with self.lock:
            upstream = self.urls.get(handler.path)
        if not upstream:
            handler.send_error(404)
            return
        headers = {'User-Agent': USER_AGENT, 'Referer': self.referer, 'Origin': self.origin}
        byte_range = handler.headers.get('Range')
        if byte_range and not urlsplit(upstream).path.lower().endswith('.m3u8'):
            headers['Range'] = byte_range
        sent_headers = False
        host = conn = resp = None
        try:
            host, conn, resp, final_url = self._open_pooled(upstream, headers)
            content_type = (resp.getheader('Content-Type') or '').lower()
            playlist = (urlsplit(final_url).path.lower().endswith('.m3u8') or 'mpegurl' in content_type)
            if playlist:
                data = resp.read(2_000_001)
                if len(data) > 2_000_000 or not data.lstrip(b'\xef\xbb\xbf').startswith(b'#EXTM3U'):
                    raise ValueError('无效的 HLS 清单。')
                data = self.manifest(data, final_url)
                handler.send_response(200)
                handler.send_header('Content-Type', 'application/vnd.apple.mpegurl')
                handler.send_header('Content-Length', str(len(data)))
            else:
                handler.send_response(resp.status)
                for name in ('Content-Type', 'Content-Length', 'Content-Range', 'Accept-Ranges'):
                    val = resp.getheader(name)
                    if val is not None:
                        handler.send_header(name, val)
            handler.end_headers()
            sent_headers = True
            if playlist:
                handler.wfile.write(data)
            else:
                copyfileobj(resp, handler.wfile, length=65536)
            if not resp.will_close:
                self.pool.release(host, conn)
                conn = None
            else:
                self.pool.discard(conn)
                conn = None
        except HTTPError as error:
            self.pool.discard(conn)
            if not sent_headers:
                handler.send_error(error.code)
        except (ValueError, OSError, HTTPException):
            self.pool.discard(conn)
            if not sent_headers:
                handler.send_error(502)

    def close(self):
        self.pool.close()
        self.server.shutdown()
        self.server.server_close()
