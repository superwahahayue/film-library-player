"""Search page layouts for built-in and hot-updatable JSON web catalog plugins.

Reference layouts: https://github.com/phisher98/CXXX
"""

from dataclasses import dataclass
import json
from urllib.parse import quote, urlsplit

from bs4 import BeautifulSoup


@dataclass(frozen=True)
class SearchSite:
    name: str
    origin: str
    search_path: str
    cards: str
    link: str
    title: str
    pages: int = 3
    ajax: bool = False
    search_origin: str = ''
    json_items: str = ''
    zero_based: bool = False
    scope: str = 'code'
    category: str = '番号检索'
    plugin_id: str = ''
    resolver: str = ''
    title_attr: str = ''
    regex_streams: tuple = ()
    trust_search: bool = False

    @classmethod
    def from_dict(cls, data, *, plugin_id=''):
        if not isinstance(data, dict):
            raise ValueError('插件配置文件须为 JSON 对象。')
        name = str(data.get('name') or '').strip()[:80]
        origin = str(data.get('origin') or '').strip().rstrip('/')
        search_path = str(data.get('search_path') or '').strip()
        parts = urlsplit(origin)
        if not name or parts.scheme not in ('https', 'http') or not parts.hostname or not search_path:
            raise ValueError('插件缺少有效的 name、origin 或 search_path。')
        search_origin = str(data.get('search_origin') or '').strip().rstrip('/')
        if search_origin:
            sp = urlsplit(search_origin)
            if sp.scheme not in ('https', 'http') or not sp.hostname:
                raise ValueError('插件 search_origin 地址无效。')
        scope = str(data.get('scope') or 'both').strip()
        if scope not in ('code', 'title', 'both'):
            scope = 'both'
        raw_pages = data.get('pages', 2)
        pages = max(1, min(5, int(raw_pages))) if isinstance(raw_pages, int) else 2
        raw_streams = data.get('regex_streams')
        regex_streams = tuple(
            {'pattern': str(item['pattern']), 'label': str(item.get('label') or '').strip()}
            for item in (raw_streams if isinstance(raw_streams, list) else ())
            if isinstance(item, dict) and isinstance(item.get('pattern'), str) and item['pattern']
        )
        return cls(
            name=name,
            origin=origin,
            search_path=search_path,
            cards=str(data.get('cards') or ''),
            link=str(data.get('link') or ''),
            title=str(data.get('title') or ''),
            pages=pages,
            ajax=bool(data.get('ajax', False)),
            search_origin=search_origin,
            json_items=str(data.get('json_items') or ''),
            zero_based=bool(data.get('zero_based', False)),
            scope=scope,
            category=str(data.get('category') or '网页片源').strip()[:24],
            plugin_id=str(plugin_id or data.get('id') or '').strip(),
            resolver=str(data.get('resolver') or '').strip(),
            title_attr=str(data.get('title_attr') or '').strip(),
            regex_streams=regex_streams,
            trust_search=bool(data.get('trust_search', False)),
        )

    def endpoint(self, query, page):
        page_number = page - 1 if self.zero_based else page
        prefix = '' if page == 1 else f'/page/{page}'
        suffix = '' if page == 1 else f'/{page}'
        return (self.search_origin or self.origin) + self.search_path.format(
            query=quote(query, safe=''), page=page_number, prefix=prefix, suffix=suffix,
        )

    def results(self, body):
        for title, href, _ in self.results_with_posters(body):
            yield title, href

    def results_with_posters(self, body):
        if self.json_items:
            try:
                response = json.loads(body)
            except (ValueError, UnicodeError) as error:
                raise ValueError('搜索接口未返回预期的 JSON。') from error
            rows = response.get(self.json_items) if isinstance(response, dict) else None
            if not isinstance(rows, list):
                raise ValueError('搜索接口未返回视频列表。')
            for item in rows:
                if not isinstance(item, dict):
                    continue
                title = str(item.get('title') or '').strip()
                href = str(item.get('url') or '').strip()
                poster = ''
                thumb = item.get('default_thumb')
                if isinstance(thumb, dict):
                    poster = str(thumb.get('src') or '').strip()
                if not poster:
                    for key in ('poster', 'thumb', 'cover', 'image', 'pic'):
                        val = item.get(key)
                        if isinstance(val, str) and val.strip():
                            poster = val.strip()
                            break
                if title and href:
                    yield title, href, poster
            return

        if self.ajax:
            try:
                response = json.loads(body)
            except (ValueError, UnicodeError) as error:
                raise ValueError('搜索接口未返回预期的 JSON。') from error
            body = response.get('html') if isinstance(response, dict) else None
            if not isinstance(body, str):
                raise ValueError('搜索接口未返回结果页面。')
        document = BeautifulSoup(body, 'html.parser')
        if document.select_one('#challenge-form, #cf-challenge-running'):
            raise ValueError('站点要求完成浏览器验证。')
        for card in document.select(self.cards):
            link = card.select_one(self.link) if self.link else None
            if not link and card.name == 'a' and card.has_attr('href'):
                link = card
            if not link:
                continue
            label = card.select_one(self.title) if self.title else None
            image = link.find('img') or card.find('img')
            attr_title = str(link.get(self.title_attr) or '') if self.title_attr else ''
            title = (
                (image.get('alt') if image and self.name in ('JavGuru', 'Javtiful') else '')
                or attr_title
                or (link.get('title') if self.name == 'Xvideos' else '')
                or (label.get_text(' ', strip=True) if label else '')
                or card.get('title') or link.get('title') or link.get_text(' ', strip=True)
            ).removeprefix('Thumbnail for ').strip()
            poster = ''
            if image:
                for attr in ('data-src', 'data-original', 'data-lazy-src', 'data-thumb', 'data-poster', 'src'):
                    raw = str(image.get(attr) or '').strip()
                    if raw and not raw.startswith('data:') and not raw.endswith(('blank.gif', 'spacer.gif')):
                        poster = raw
                        break
            if title:
                yield title, link['href'], poster


LEGACY_WEB_ORIGINS = (
    'https://javhd.today/',
    'https://jav.guru/',
    'https://javtiful.com/',
    'https://missav.ws/',
    'https://supjav.com/',
    'https://vlxx.sex/',
)

SITES = (
    SearchSite('JAVHd', 'https://javhd.today', '/search/video/?s={query}&page={page}&ajax=1',
               'div.video', 'a.thumbnail[href], a[href*="/video/"]', '.video-title, h3, h2', ajax=True,
               search_origin='https://javhd.name', plugin_id='javhd', resolver='JAVHd'),
    SearchSite('JavGuru', 'https://jav.guru', '{prefix}/?s={query}',
               'main.site-main div.inside-article, main.site-main div.row',
               'div.imgg a[href]', 'h2, h3', plugin_id='javguru', resolver='JavGuru'),
    SearchSite('Javtiful', 'https://javtiful.com', '/search?q={query}&page={page}',
               'article.video-card:not(.video-card--partner)',
               'a.video-card__thumbnail[href], a[href*="/video/"]', '.video-card__title, h2, h3, h4',
               plugin_id='javtiful', resolver='Javtiful'),
    SearchSite('MissAV', 'https://missav.ws', '/en/search/{query}?page={page}',
               '.thumbnail', 'a.text-secondary[href], .text-secondary a[href]', '.text-secondary',
               search_origin='https://missav.live', plugin_id='missav', resolver='MissAV'),
    SearchSite('SuperJav', 'https://supjav.com', '{prefix}/?s={query}',
               'div.post', 'h2 a[href], h3 a[href], a[href*="supjav"]', 'h2, h3',
               plugin_id='superjav', resolver='SuperJav'),
    SearchSite('Vlxx', 'https://vlxx.sex', '/search/{query}/',
               '#container .box .video-list', 'a[href]', '.video-name', pages=1,
               plugin_id='vlxx', resolver='Vlxx'),
    SearchSite('Eporner', 'https://www.eporner.com',
               '/api/v2/video/search/?query={query}&per_page=25&page={page}&format=json',
               '', '', '', pages=2, json_items='videos', scope='both', category='综合视频',
               plugin_id='eporner', resolver='Eporner'),
    SearchSite('Xvideos', 'https://www.xvideos.com', '/?k={query}&p={page}',
               'div.thumb-block', 'p.title a[href]', 'p.title a',
               pages=2, zero_based=True, scope='both', category='综合视频',
               plugin_id='xvideos', resolver='Xvideos', title_attr='title'),
    SearchSite('Hanime', 'https://hanime1.me', '/search?query={query}&page={page}',
               '.video-item-container, .home-rows-videos-wrapper > a[href*="/watch?v="]',
               'a[href*="/watch?v="]', '.title, .home-rows-videos-title',
               pages=2, scope='both', category='里番动漫',
               plugin_id='hanime', resolver='Hanime', trust_search=True),
    SearchSite('HentaiCity', 'https://www.hentaicity.com', '/search/video/{query}{suffix}',
               '.outer-item', 'a.video-title[href]', 'a.video-title',
               pages=2, scope='both', category='里番动漫',
               plugin_id='hentaicity', resolver='HentaiCity'),
)
