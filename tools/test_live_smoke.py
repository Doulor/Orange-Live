"""Offline regression cases for the live audio acceptance check; never contacts either site."""
import base64
import contextlib
import io
import json
import unittest
from types import SimpleNamespace
from unittest.mock import patch

from tools import live_smoke


# 50 ms of signed 24 kHz mono PCM16 with alternating polarity.
BLOCK = b'\x00\x04\x00\xfc' * 600


def content(pcm=b'', *, end=False, rate=24000, interrupted=False):
    part = {'inlineData': {'mimeType': f'audio/pcm;rate={rate}',
                           'data': base64.b64encode(pcm).decode('ascii')}}
    return {'serverContent': {'modelTurn': {'parts': [part] if pcm else []},
                              'turnComplete': end, 'interrupted': interrupted}}


class Replies:
    response = SimpleNamespace(status_code=101, headers={'X-Orange-Setup': '1'})

    def __init__(self, frames):
        self.frames = iter([{'setupComplete': {}}, *frames])
        self.submissions = 0

    async def __aenter__(self):
        return self

    async def __aexit__(self, *args):
        pass

    async def send(self, frame):
        if 'text' in json.loads(frame).get('realtimeInput', {}):
            self.submissions += 1

    def __aiter__(self):
        return self

    async def __anext__(self):
        frame = next(self.frames, None)
        if frame is None:
            raise StopAsyncIteration
        return json.dumps(frame)


class LiveSmokeTest(unittest.IsolatedAsyncioTestCase):
    async def check_frames(self, *frames):
        replies = Replies(frames)
        stream = io.StringIO()
        with patch.object(live_smoke, 'get_pass', return_value={'access': 'offline'}), \
                patch.object(live_smoke.websockets, 'connect', return_value=replies), \
                contextlib.redirect_stdout(stream):
            await live_smoke.smoke('https://example.invalid', 'standard', True)
        self.assertEqual(1, replies.submissions)
        self.assertTrue(next(replies.frames, None) is None, 'Exited before turnComplete')
        return stream.getvalue()

    async def test_reject_single_sample(self):
        with self.assertRaises(RuntimeError):
            await self.check_frames(content(b'\x00\x04', end=True))

    async def test_reject_silence_and_single_click(self):
        for pcm in (bytes(4800), b'\x00\x04' + bytes(4798)):
            with self.subTest(), self.assertRaises(RuntimeError):
                await self.check_frames(content(pcm, end=True))

    async def test_reject_missing_completion(self):
        with self.assertRaises(RuntimeError):
            await self.check_frames(content(BLOCK * 2))

    async def test_reject_wrong_rate(self):
        with self.assertRaises(RuntimeError):
            await self.check_frames(content(BLOCK * 2, rate=16000, end=True))

    async def test_do_not_combine_turns_or_ignore_interruption(self):
        for frames in ([content(BLOCK, end=True), content(BLOCK, end=True)],
                       [content(BLOCK * 2), content(end=True, interrupted=True)]):
            with self.subTest(), self.assertRaises(RuntimeError):
                await self.check_frames(*frames)

    async def test_complete_segmented_turn_after_empty_boundary(self):
        await self.check_frames(content(end=True), content(BLOCK), content(BLOCK), content(end=True))
