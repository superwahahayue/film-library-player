"""Search page layouts for the built-in web catalog adapters.

Reference layouts: https://github.com/phisher98/CXXX
"""

from dataclasses import dataclass
import json
from urllib.parse import quote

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

    def endpoint(self, query, page):
        page_number = page - 1 if self.zero_based else page
        prefix = '' if page == 1 else f'/page/{page}'
        suffix = '' if page == 1 else f'/{page}'
        return (self.search_origin or self.origin) + self.search_path.format(
            query=quote(query, safe=''), page=page_number, prefix=prefix, suffix=suffix,
        )

    def results(self, body):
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
                if title and href:
                    yield title, href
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
            link = card.select_one(self.link)
            if not link:
                continue
            label = card.select_one(self.title)
            image = link.find('img')
            title = (
                (image.get('alt') if image and self.name in ('JavGuru', 'Javtiful') else '')
                or (link.get('title') if self.name == 'Xvideos' else '')
                or (label.get_text(' ', strip=True) if label else '')
                or link.get('title') or link.get_text(' ', strip=True)
            ).removeprefix('Thumbnail for ').strip()
            if title:
                yield title, link['href']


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
               search_origin='https://javhd.name'),
    SearchSite('JavGuru', 'https://jav.guru', '{prefix}/?s={query}',
               'main.site-main div.inside-article, main.site-main div.row',
               'div.imgg a[href]', 'h2, h3'),
    SearchSite('Javtiful', 'https://javtiful.com', '/search?q={query}&page={page}',
               'article.video-card:not(.video-card--partner)',
               'a.video-card__thumbnail[href], a[href*="/video/"]', '.video-card__title, h2, h3, h4'),
    SearchSite('MissAV', 'https://missav.ws', '/en/search/{query}?page={page}',
               '.thumbnail', 'a.text-secondary[href], .text-secondary a[href]', '.text-secondary',
               search_origin='https://missav.live'),
    SearchSite('SuperJav', 'https://supjav.com', '{prefix}/?s={query}',
               'div.post', 'h2 a[href], h3 a[href], a[href*="supjav"]', 'h2, h3'),
    SearchSite('Vlxx', 'https://vlxx.sex', '/search/{query}/',
               '#container .box .video-list', 'a[href]', '.video-name', pages=1),
    SearchSite('Eporner', 'https://www.eporner.com',
               '/api/v2/video/search/?query={query}&per_page=25&page={page}&format=json',
               '', '', '', pages=2, json_items='videos', scope='both', category='综合视频'),
    SearchSite('Xvideos', 'https://www.xvideos.com', '/?k={query}&p={page}',
               'div.thumb-block', 'p.title a[href]', 'p.title a',
               pages=2, zero_based=True, scope='both', category='综合视频'),
    SearchSite('Hanime', 'https://hanime1.me', '/search?query={query}&page={page}',
               '.video-item-container', 'a[href*="/watch?v="]', '.title',
               pages=2, scope='both', category='里番动漫'),
    SearchSite('HentaiCity', 'https://www.hentaicity.com', '/search/video/{query}{suffix}',
               '.outer-item', 'a.video-title[href]', 'a.video-title',
               pages=2, scope='both', category='里番动漫'),
)
