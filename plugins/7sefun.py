"""7sefun (七色番) Chinese anime adapter (ported from KazumiRules)."""

import base64
import json
import re
from urllib.parse import quote, unquote, urljoin

PLUGIN = {
    'id': '7sefun',
    'name': '七色番',
    'category': '中字番剧',
    'scope': 'title',
}

ORIGIN = 'https://www.7sefun.top'
PLAYER_RE = re.compile(r'player_aaaa\s*=\s*(\{.*?\})\s*</script>', re.S)
MEDIA_RE = re.compile(r'\.(?:mp4|m3u8)(?:[?#]|$)', re.I)


def _decode_player_url(html):
    match = PLAYER_RE.search(html)
    if not match:
        return '', ''
    try:
        data = json.loads(match.group(1))
    except ValueError:
        return '', ''
    raw = str(data.get('url') or '').strip()
    enc = data.get('encrypt', 0)
    if enc == 1:
        url = unquote(raw)
    elif enc == 2:
        try:
            padded = raw + '=' * (-len(raw) % 4)
            url = unquote(base64.b64decode(padded).decode('utf-8', 'ignore'))
        except Exception:
            url = ''
    else:
        url = raw
    return str(data.get('from') or '').strip(), url.strip()


def search(query, code, sdk, stopped=None):
    if stopped is not None and stopped.is_set():
        return []
    req = sdk.PlaybackPage()
    term = (query or code or '').strip()
    if not term:
        return []
    base, body = req.read(f'{ORIGIN}/vodsearch/-------------.html?wd={quote(term, safe="")}', ORIGIN + '/')
    soup = sdk.BeautifulSoup(body, 'html.parser')
    results = []
    seen = set()
    for card in soup.select('div.video'):
        link = card.select_one('a.video-wrapper[href], a[href*="/voddetail/"]')
        if not link:
            continue
        href = sdk.web_url(base, str(link.get('href') or ''))
        if not href or href in seen:
            continue
        img = card.select_one('img')
        title_el = card.select_one('.video-by')
        title = (
            (title_el.get_text(' ', strip=True) if title_el else '')
            or (str(img.get('alt') or '').strip() if img else '')
            or str(link.get('title') or '').strip()
        )
        if not title:
            continue
        raw_poster = str(img.get('data-src') or img.get('data-original') or img.get('src') or '').strip() if img else ''
        poster = urljoin(base, raw_poster) if raw_poster and not raw_poster.startswith('data:') else ''
        if not poster.startswith(('http://', 'https://')):
            poster = ''
        note_el = card.select_one('.video-time')
        raw_note = note_el.get_text(' ', strip=True) if note_el else ''
        note = f'共 {raw_note} 集' if raw_note.isdigit() else (raw_note or 'Kazumi 番剧')
        seen.add(href)
        results.append({
            'id': href,
            'title': title,
            'page_url': href,
            'poster': poster,
            'category': '中字番剧',
            'note': note,
        })
    return results[:25]


def resolve(page_url, sdk, stopped=None):
    if stopped is not None and stopped.is_set():
        return []
    req = sdk.PlaybackPage()
    base, body = req.read(page_url, ORIGIN + '/')
    soup = sdk.BeautifulSoup(body, 'html.parser')
    grouped = {}
    for a in soup.select('a[href*="/vodplay/"]'):
        href = sdk.web_url(base, str(a.get('href') or ''))
        m = re.search(r'/vodplay/\d+-(\d+)-(\d+)', href)
        if not href or not m:
            continue
        line_id = m.group(1)
        label = a.get_text(' ', strip=True) or f'第{m.group(2)}集'
        bucket = grouped.setdefault(line_id, [])
        if all(existing_url != href for _, existing_url in bucket):
            bucket.append((label, href))

    # Pick the line whose first episode returns a direct MP4/M3U8 URL
    direct_lines = []
    for line_id, eps in grouped.items():
        if stopped is not None and stopped.is_set():
            break
        if not eps:
            continue
        ep0_label, ep0_url = eps[0]
        try:
            _, phtml = req.read(ep0_url, base)
        except ValueError:
            continue
        src_from, media_url = _decode_player_url(phtml)
        if media_url.startswith(('http://', 'https://')) and MEDIA_RE.search(media_url):
            direct_lines.append((line_id, src_from, eps, (ep0_label, media_url)))

    streams = []
    for _, src_from, eps, first_hit in direct_lines[:1]:
        tag = f'{src_from} · ' if src_from else ''
        ep0_label, ep0_media = first_hit
        streams.append(sdk.Media(ep0_media, ORIGIN + '/', f'{tag}{ep0_label}'))
        # Resolve up to 7 more episodes cleanly (latest + early episodes)
        rest = eps[1:7]
        if len(eps) > 7:
            rest.append(eps[-1])
        for ep_label, ep_url in rest:
            if stopped is not None and stopped.is_set():
                break
            try:
                _, phtml = req.read(ep_url, base)
            except ValueError:
                continue
            _, media_url = _decode_player_url(phtml)
            if media_url.startswith(('http://', 'https://')) and MEDIA_RE.search(media_url):
                streams.append(sdk.Media(media_url, ORIGIN + '/', f'{tag}{ep_label}'))
    return streams
