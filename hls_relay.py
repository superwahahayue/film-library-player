"""Relay a single CDN's HLS resources to FFmpeg through the app's HTTP client."""

from hashlib import sha256
from http.client import HTTPException
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import PurePosixPath
import re
from secrets import token_urlsafe
from shutil import copyfileobj
from threading import Lock, Thread
from urllib.error import HTTPError
from urllib.parse import urljoin, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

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


class HlsRelay:
    def __init__(self, referer):
        self.token = token_urlsafe(20)
        self.urls = {}
        self.lock = Lock()
        self.referer = referer
        page = urlsplit(referer)
        self.origin = f'{page.scheme}://{page.netloc}'
        self.opener = build_opener(CDNRedirect())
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
        try:
            with self.opener.open(Request(upstream, headers=headers), timeout=12) as response:
                content_type = (response.headers.get('Content-Type') or '').lower()
                playlist = (urlsplit(response.geturl()).path.lower().endswith('.m3u8')
                            or 'mpegurl' in content_type)
                if playlist:
                    data = response.read(2_000_001)
                    if len(data) > 2_000_000 or not data.lstrip(b'\xef\xbb\xbf').startswith(b'#EXTM3U'):
                        raise ValueError('无效的 HLS 清单。')
                    data = self.manifest(data, response.geturl())
                    handler.send_response(200)
                    handler.send_header('Content-Type', 'application/vnd.apple.mpegurl')
                    handler.send_header('Content-Length', str(len(data)))
                else:
                    handler.send_response(response.status)
                    for name in ('Content-Type', 'Content-Length', 'Content-Range', 'Accept-Ranges'):
                        if name in response.headers:
                            handler.send_header(name, response.headers[name])
                handler.end_headers()
                sent_headers = True
                if playlist:
                    handler.wfile.write(data)
                else:
                    copyfileobj(response, handler.wfile, length=65536)
        except HTTPError as error:
            if not sent_headers:
                handler.send_error(error.code)
        except (ValueError, OSError, HTTPException):
            if not sent_headers:
                handler.send_error(502)

    def close(self):
        self.server.shutdown()
        self.server.server_close()
