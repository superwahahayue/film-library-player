import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import av

from app import is_adult_source
from catalog import Source
from dlna import cast_to_renderer, parse_device_description
from hls_relay import _KeepAlivePool
from playback import Playback, build_tempo_filter


SAMPLE_DLNA_XML = """<?xml version="1.0" encoding="utf-8"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <device>
    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
    <friendlyName>客厅小米电视</friendlyName>
    <serviceList>
      <service>
        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
        <controlURL>/upnp/control/AVTransport1</controlURL>
      </service>
    </serviceList>
  </device>
</root>
"""


class DlnaAndPlaybackUpgradeTests(unittest.TestCase):
    def test_parse_device_description_extracts_name_and_resolved_control_url(self):
        dev = parse_device_description(SAMPLE_DLNA_XML, 'http://192.168.1.55:49152/description.xml')
        self.assertIsNotNone(dev)
        self.assertEqual(dev.name, '客厅小米电视')
        self.assertEqual(dev.control_url, 'http://192.168.1.55:49152/upnp/control/AVTransport1')
        self.assertIsNone(parse_device_description('<root><device><friendlyName>Router</friendlyName></device></root>', 'http://192.168.1.1/'))

    def test_cast_to_renderer_retries_without_metadata_and_validates_url(self):
        with self.assertRaises(ValueError):
            cast_to_renderer('http://192.168.1.55/ctrl', 'http://127.0.0.1:8080/a.m3u8', 'Test')
        with self.assertRaises(ValueError):
            cast_to_renderer('http://192.168.1.55/ctrl', 'C:/video.mp4', 'Test')

        calls = []

        def fake_soap(ctrl, action, inner, timeout=5.0):
            calls.append((action, 'DIDL-Lite' in inner))
            if action == 'SetAVTransportURI' and 'DIDL-Lite' in inner:
                raise OSError('HTTP 500')

        with patch('dlna._soap_call', side_effect=fake_soap):
            cast_to_renderer('http://192.168.1.55/ctrl', 'https://cdn.example.com/movie.m3u8', '测试影片')

        self.assertEqual(calls, [
            ('SetAVTransportURI', True),
            ('SetAVTransportURI', False),
            ('Play', False),
        ])

    def test_audio_boost_filter_graph_and_hdr_tonemap(self):
        self.assertIsNone(build_tempo_filter(1.0, 1.0))
        self.assertIsNotNone(build_tempo_filter(1.0, 1.5))
        self.assertIsNotNone(build_tempo_filter(1.5, 2.0))

        hdr_frame = av.VideoFrame(320, 180, 'p010le')
        hdr_frame.color_trc = 16
        hdr_frame.color_primaries = 9
        hdr_frame.colorspace = 9
        for plane in hdr_frame.planes:
            plane.update(bytes(plane.buffer_size))

        player = Playback('unused', local=True)
        player.show_frame(hdr_frame)
        data, width, height, stride = player.frames.get_nowait()
        self.assertEqual((width, height), (320, 180))
        self.assertGreaterEqual(stride, width * 3)
        self.assertEqual(len(data), stride * height)

    def test_adult_source_classification_and_hls_pool_reuse(self):
        normal_src = Source('量子资源', 'https://cj.lziapi.com/api.php/provide/vod/from/lzm3u8')
        anime_src = Source('Donghuastream', 'https://donghuastream.org/', 'web')
        adult_maccms = Source('杏吧资源', 'https://xingba111.com/api.php/provide/vod')
        adult_web = Source('MissAV', 'https://missav.ws/', 'web')
        self.assertFalse(is_adult_source(normal_src, '影视动漫', 'both'))
        self.assertFalse(is_adult_source(anime_src, '国漫动画', 'title'))
        self.assertTrue(is_adult_source(adult_maccms, '成人影视', 'both'))
        self.assertTrue(is_adult_source(adult_web, '番号检索', 'code'))

        pool = _KeepAlivePool(max_per_host=2)
        try:
            class FakeConn:
                def __init__(self):
                    self.sock = object()
                    self.closed = False
                def close(self):
                    self.closed = True
                    self.sock = None

            c1 = FakeConn()
            pool.release('cdn.surrit.com', c1)
            self.assertIs(pool.acquire('cdn.surrit.com'), c1)
            pool.release('cdn.surrit.com', c1)
            pool.close()
            self.assertTrue(c1.closed)
        finally:
            pool.close()


if __name__ == '__main__':
    unittest.main()
