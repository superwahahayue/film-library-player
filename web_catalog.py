"""Search page layouts for the six Cloudstream catalog sources.

Endpoint and result markup reference: https://github.com/phisher98/CXXX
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

    def endpoint(self, query, page):
        prefix = '' if page == 1 else f'/page/{page}'
        return (self.search_origin or self.origin) + self.search_path.format(query=quote(query, safe=''), page=page, prefix=prefix)

    def results(self, body):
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
                or (label.get_text(' ', strip=True) if label else '')
                or link.get('title') or link.get_text(' ', strip=True)
            ).removeprefix('Thumbnail for ').strip()
            if title:
                yield title, link['href']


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
)
