"""Lightweight UPnP / DLNA MediaRenderer discovery and AVTransport video casting."""

from dataclasses import dataclass
from html import escape as xml_escape
import re
import socket
import time
from urllib.parse import urljoin, urlsplit
from urllib.request import Request, urlopen
import xml.etree.ElementTree as ET


SSDP_ADDR = ('239.255.255.250', 1900)
SEARCH_TARGETS = (
    'urn:schemas-upnp-org:service:AVTransport:1',
    'urn:schemas-upnp-org:device:MediaRenderer:1',
)
AV_TRANSPORT_NS = 'urn:schemas-upnp-org:service:AVTransport:1'
LOCATION_RE = re.compile(r'^location\s*:\s*(.+)$', re.IGNORECASE | re.MULTILINE)


@dataclass(frozen=True)
class DlnaDevice:
    name: str
    location: str
    control_url: str

    def to_dict(self):
        return {
            'name': self.name,
            'location': self.location,
            'controlUrl': self.control_url,
        }


def _build_msearch(target):
    lines = (
        'M-SEARCH * HTTP/1.1',
        f'HOST: {SSDP_ADDR[0]}:{SSDP_ADDR[1]}',
        'MAN: "ssdp:discover"',
        'MX: 2',
        f'ST: {target}',
        '',
        '',
    )
    return '\r\n'.join(lines).encode('ascii')


def _local_name(tag):
    return tag.rsplit('}', 1)[-1] if '}' in tag else tag


def parse_device_description(xml_text, location):
    """Extract DlnaDevice from UPnP device description XML, or None if not an AVTransport renderer."""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return None
    friendly_name = ''
    control_path = ''
    for elem in root.iter():
        lname = _local_name(elem.tag)
        if lname == 'friendlyName' and not friendly_name and (elem.text or '').strip():
            friendly_name = elem.text.strip()
        elif lname == 'service':
            stype = ''
            ctrl = ''
            for child in elem:
                cname = _local_name(child.tag)
                if cname == 'serviceType' and child.text:
                    stype = child.text.strip()
                elif cname == 'controlURL' and child.text:
                    ctrl = child.text.strip()
            if 'AVTransport:' in stype and ctrl:
                control_path = ctrl
                break
    if not control_path:
        return None
    control_url = urljoin(location, control_path)
    host = urlsplit(location).hostname or 'DLNA 设备'
    return DlnaDevice(name=friendly_name or f'电视/盒子 ({host})', location=location, control_url=control_url)


def discover_renderers(timeout=1.8):
    """Discover LAN DLNA / UPnP MediaRenderer devices via SSDP multicast."""
    locations = []
    seen_loc = set()
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    try:
        sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 2)
        sock.settimeout(0.25)
        for target in SEARCH_TARGETS:
            try:
                sock.sendto(_build_msearch(target), SSDP_ADDR)
            except OSError:
                pass
        deadline = time.monotonic() + max(0.4, float(timeout))
        while time.monotonic() < deadline:
            try:
                raw, _ = sock.recvfrom(4096)
            except socket.timeout:
                continue
            except OSError:
                break
            text = raw.decode('utf-8', errors='ignore')
            match = LOCATION_RE.search(text)
            if not match:
                continue
            loc = match.group(1).strip()
            if loc.startswith(('http://', 'https://')) and loc not in seen_loc:
                seen_loc.add(loc)
                locations.append(loc)
    finally:
        sock.close()

    devices = []
    seen_ctrl = set()
    for loc in locations:
        try:
            req = Request(loc, headers={'User-Agent': 'Muvio-DLNA/1.0'})
            with urlopen(req, timeout=2.5) as resp:
                xml_text = resp.read(262144).decode('utf-8', errors='replace')
        except OSError:
            continue
        dev = parse_device_description(xml_text, loc)
        if dev and dev.control_url not in seen_ctrl:
            seen_ctrl.add(dev.control_url)
            devices.append(dev)
    return devices


def _didl_metadata(media_url, title):
    lower = urlsplit(media_url).path.lower()
    mime = 'application/vnd.apple.mpegurl' if '.m3u8' in lower else 'video/mp4'
    safe_title = xml_escape(str(title or 'Muvio Video'))
    safe_url = xml_escape(media_url)
    return (
        '<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" '
        'xmlns:dc="http://purl.org/dc/elements/1.1/" '
        'xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">'
        '<item id="0" parentID="-1" restricted="1">'
        f'<dc:title>{safe_title}</dc:title>'
        '<upnp:class>object.item.videoItem</upnp:class>'
        f'<res protocolInfo="http-get:*:{mime}:*">{safe_url}</res>'
        '</item></DIDL-Lite>'
    )


def _soap_call(control_url, action, inner_xml, timeout=5.0):
    envelope = (
        '<?xml version="1.0" encoding="utf-8"?>'
        '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
        's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">'
        f'<s:Body><u:{action} xmlns:u="{AV_TRANSPORT_NS}">'
        f'{inner_xml}'
        f'</u:{action}></s:Body></s:Envelope>'
    ).encode('utf-8')
    req = Request(
        control_url,
        data=envelope,
        method='POST',
        headers={
            'Content-Type': 'text/xml; charset="utf-8"',
            'SOAPAction': f'"{AV_TRANSPORT_NS}#{action}"',
            'User-Agent': 'Muvio-DLNA/1.0',
        },
    )
    with urlopen(req, timeout=timeout) as resp:
        resp.read(65536)


def cast_to_renderer(control_url, media_url, title='Muvio'):
    """Push an HTTP(S) media stream URL to a DLNA AVTransport control endpoint and trigger Play."""
    parts = urlsplit(str(media_url or '').strip())
    if parts.scheme not in ('http', 'https') or not parts.netloc:
        raise ValueError('DLNA 投屏仅支持 HTTP / HTTPS 在线视频流地址。')
    if parts.hostname in ('127.0.0.1', 'localhost', '::1'):
        raise ValueError('本地回环地址无法被局域网电视访问。')

    safe_url = xml_escape(media_url)
    meta = xml_escape(_didl_metadata(media_url, title))
    try:
        _soap_call(
            control_url,
            'SetAVTransportURI',
            f'<InstanceID>0</InstanceID><CurrentURI>{safe_url}</CurrentURI>'
            f'<CurrentURIMetaData>{meta}</CurrentURIMetaData>',
        )
    except OSError:
        # Some smart TVs reject DIDL-Lite metadata; retry with empty metadata.
        _soap_call(
            control_url,
            'SetAVTransportURI',
            f'<InstanceID>0</InstanceID><CurrentURI>{safe_url}</CurrentURI>'
            '<CurrentURIMetaData></CurrentURIMetaData>',
        )

    _soap_call(
        control_url,
        'Play',
        '<InstanceID>0</InstanceID><Speed>1</Speed>',
    )
