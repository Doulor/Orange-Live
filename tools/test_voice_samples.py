"""Offline contract for the fixed, public Mandarin voice preview phrase."""
import base64
import importlib.util
import json
import struct
import unittest

PHRASE = '你好呀，我是小橙。今天过得怎么样？慢慢说，我在听。'
PCM = struct.pack('<hh', -2500, 2500) * 36000


async def stream(*events):
    for event in events:
        yield json.dumps(event)


def packet(audio=PCM, words=PHRASE, mime='audio/pcm;rate=24000', end=True, **flags):
    data = {'mimeType': mime, 'data': base64.b64encode(audio).decode('ascii')}
    return {'serverContent': {'modelTurn': {'parts': [{'inlineData': data}]},
                              'outputTranscription': {'text': words}, 'turnComplete': end, **flags}}


class SampleContract(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.assertIsNotNone(importlib.util.find_spec('tools.voice_samples'), 'no verified Live sample reader')
        from tools import voice_samples
        self.samples = voice_samples

    async def test_complete_phrase_and_split_audio_keep_all_samples(self):
        first = packet(PCM[:2], '你好呀，我是小橙！', end=False)
        second = packet(PCM[2:], '今天过得怎么样？ 慢慢说，我在听。')
        pcm = await self.samples.receive(stream(first, second))
        self.assertEqual(len(PCM), len(pcm))
        lo, hi = struct.unpack('<hh', pcm[:4])
        self.assertTrue(2500 < hi <= 30000 and lo == -hi)
        self.assertEqual(pcm, pcm[:4] * 36000)

    async def test_no_partial_or_cross_turn_audio(self):
        for events in [(packet(end=False),), (packet(interrupted=True),),
                       (packet(PCM[:2]), packet()), (packet(words=PHRASE + '好吗'),),
                       (packet(words=''),), (packet(words=PHRASE[:-4]),),
                       ({'error': {'message': 'secret dummy value'}},),
                       (packet(PCM, end=False), {'serverContent': {'interrupted': True}})]:
            with self.assertRaises(ValueError) as caught:
                await self.samples.receive(stream(*events))
            self.assertNotIn('secret dummy value', str(caught.exception))

    async def test_invalid_audio_is_not_a_sample(self):
        for bad in (packet(b'\x00' * len(PCM)), packet(b'\xff\x7f' * 72000),
                    packet(b'\x00\x80' * 72000), packet(PCM[:4800]), packet(PCM * 5),
                    packet(PCM[:-1]), packet(mime='audio/pcm;rate=16000'),
                    packet(mime='audio/pcm;rate=24000;channels=2'), packet(mime='audio/mpeg')):
            with self.assertRaises(ValueError):
                await self.samples.receive(stream(bad))

    async def test_single_gain_leaves_headroom_without_altering_silence(self):
        audio = bytes(1200) + PCM + struct.pack('<hh', 31400, -31400)
        out = await self.samples.receive(stream(packet(audio)))
        self.assertEqual(bytes(1200), out[:1200])
        self.assertTrue(27000 <= struct.unpack('<h', out[-4:-2])[0] <= 30000)
        self.assertEqual(len(audio), len(out))
