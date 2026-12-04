"""Donghuastream adapter (ported from Phisher Repo Animestream theme)."""

import html as _html
import json
import re
from urllib.parse import quote

PLUGIN = {
    'id': 'donghuastream',
    'name': 'Donghuastream',
    'category': '国漫动画',
    'scope': 'title',
}

ORIGIN = 'https://donghuastream.org'
QUALITY_LABEL = {'full': '1080p', 'hd': '720p', 'sd': '480p', 'low': '360p'}


def _extract_okru(embed_url, page_url, req, sdk, prefix):
    try:
        _, body = req.read(embed_url, page_url)
    except ValueError:
        return []
    match = re.search(r'data-options="([^"]+)"', body)
    if not match:
        return []
    try:
        opts = json.loads(_html.unescape(match.group(1)))
        meta = opts.get('flashvars', {}).get('metadata')
        if isinstance(meta, str):
            meta = json.loads(meta)
    except (ValueError, TypeError, AttributeError):
        return []
    if not isinstance(meta, dict):
        return []
    results = []
    videos = meta.get('videos') if isinstance(meta.get('videos'), list) else []
    for video in reversed(videos):
        if not isinstance(video, dict):
            continue
        q = str(video.get('name') or '').lower()
        if q not in QUALITY_LABEL:
            continue
        url = sdk.web_url('https://ok.ru/', str(video.get('url') or ''))
        if url:
            results.append(sdk.Media(url, 'https://ok.ru/', f'{prefix}OK.ru {QUALITY_LABEL[q]}'))
            if len(results) >= 2:
                break
    return results


def _resolve_episode(ep_url, req, sdk, prefix, stopped):
    if stopped is not None and stopped.is_set():
        return []
    try:
        base, body = req.read(ep_url, ORIGIN + '/')
    except ValueError:
        return []
    soup = sdk.BeautifulSoup(body, 'html.parser')
    candidates = []
    for opt in soup.select('select.mirror option[value]'):
        raw = str(opt.get('value') or '').strip()
        if not raw:
            continue
        decoded = sdk.decoded_url(raw) if not raw.startswith('<') else raw
        if decoded:
            candidates.append(decoded)
    for iframe in soup.select('.player-embed iframe[src], #embed_holder iframe[src]'):
        candidates.append(str(iframe.get('src') or ''))
    streams = []
    seen_embed = set()
    for snippet in candidates:
        if stopped is not None and stopped.is_set():
            break
        ok_match = re.search(r'(?:https?:)?//(?:www\.)?ok\.ru/videoembed/(\d+)', snippet)
        if ok_match:
            embed = f'https://ok.ru/videoembed/{ok_match.group(1)}'
            if embed not in seen_embed:
                seen_embed.add(embed)
                streams.extend(_extract_okru(embed, base, req, sdk, prefix))
                if len(streams) >= 2:
                    return streams
    return streams


def search(query, code, sdk, stopped=None):
    if stopped is not None and stopped.is_set():
        return []
    req = sdk.PlaybackPage()
    base, body = req.read(f'{ORIGIN}/?s={quote(query, safe="")}', ORIGIN + '/')
    soup = sdk.BeautifulSoup(body, 'html.parser')
    results = []
    seen = set()
    for card in soup.select('article.bs'):
        link = card.select_one('a[href]')
        if not link:
            continue
        href = sdk.web_url(base, str(link.get('href') or ''))
        if not href or href in seen:
            continue
        title_el = card.select_one('.tt, h2, h3')
        title = str(link.get('title') or (title_el.get_text(' ', strip=True) if title_el else '') or link.get_text(' ', strip=True)).strip()
        img = card.select_one('img')
        raw_poster = str(img.get('data-src') or img.get('data-lazy-src') or img.get('src') or '').strip() if img else ''
        poster = sdk.web_url(base, raw_poster) if raw_poster and not raw_poster.startswith('data:') else ''
        if title:
            seen.add(href)
            results.append({
                'id': href,
                'title': title,
                'page_url': href,
                'poster': poster,
                'category': '国漫动画',
                'note': 'Phisher 适配',
            })
    return results[:20]


def resolve(page_url, sdk, stopped=None):
    if stopped is not None and stopped.is_set():
        return []
    req = sdk.PlaybackPage()
    base, body = req.read(page_url, ORIGIN + '/')
    soup = sdk.BeautifulSoup(body, 'html.parser')
    ep_nodes = soup.select('.eplister li a[href]')
    if not ep_nodes:
        return _resolve_episode(base, req, sdk, '', stopped)
    picked = []
    seen = set()
    targets = [ep_nodes[0]] if len(ep_nodes) == 1 else [ep_nodes[-1], ep_nodes[0]]
    for node in targets:
        href = sdk.web_url(base, str(node.get('href') or ''))
        if not href or href in seen:
            continue
        seen.add(href)
        num_el = node.select_one('.epl-num')
        ep_label = num_el.get_text(' ', strip=True) if num_el else ''
        if ep_label and ep_label.isdigit():
            prefix = f'第{ep_label}集 · '
        elif ep_label:
            short = re.sub(r'\([^)]*\)', '', ep_label).strip()[:12]
            prefix = f'{short} · ' if short else ''
        else:
            prefix = ''
        picked.append((href, prefix))
    streams = []
    for href, prefix in picked:
        streams.extend(_resolve_episode(href, req, sdk, prefix, stopped))
    return streams[:6]
