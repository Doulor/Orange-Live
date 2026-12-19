"""Opt-in: generate offline previews from a fixed public phrase, never from user recordings.

Run from the repository root with python -m tools.voice_samples Kore Puck ...
This consumes public Live quota. Files are staged, never installed automatically.
"""
import argparse
import asyncio
import base64
import json
import math
import sys
import unicodedata
import wave
from array import array
from pathlib import Path

import websockets

from .live_smoke import SITES, get_pass

PHRASE = '你好呀，我是小橙。今天过得怎么样？慢慢说，我在听。'
PRESETS = ('Kore', 'Puck', 'Aoede', 'Charon', 'Fenrir', 'Zephyr')
RATE = 24000
STAGING = Path(__file__).resolve().parents[1] / '.reference' / 'voice08'


def words(text):
    return ''.join(c for c in text if not c.isspace() and not unicodedata.category(c).startswith('P'))


def balanced(pcm):
    """Apply one constant gain, using active 20 ms windows rather than boosting pauses."""
    if not 2 * RATE * 2 <= len(pcm) <= 12 * RATE * 2 or len(pcm) % 2:
        raise ValueError('duration')
    samples = array('h', pcm)
    if sys.byteorder != 'little':
        samples.byteswap()
    if sum(abs(x) >= 32767 for x in samples) * 1000 > len(samples):
        raise ValueError('clipping')
    energy = active = 0
    block = RATE // 50
    for pos in range(0, len(samples), block):
        window = samples[pos:pos + block]
        power = sum(x * x for x in window)
        if power >= len(window) * 180 ** 2:
            active += len(window)
            energy += power
    if active < RATE:
        raise ValueError('silent')
    gain = min(2.0, 3277 / math.sqrt(energy / active), 29200 / max(map(abs, samples)))
    result = array('h', (round(x * gain) for x in samples))
    if sys.byteorder != 'little':
        result.byteswap()
    return result.tobytes()


async def receive(ws):
    pcm = bytearray()
    transcript = ''
    async for raw in ws:
        event = json.loads(raw)
        if 'error' in event:
            raise ValueError('provider')
        content = event.get('serverContent') or event.get('server_content') or {}
        if content.get('interrupted'):
            raise ValueError('interrupted')
        caption = content.get('outputTranscription') or content.get('output_transcription') or {}
        transcript += caption.get('text', '')
        if len(transcript) > 512:
            raise ValueError('caption length')
        turn = content.get('modelTurn') or content.get('model_turn') or {}
        for part in turn.get('parts', []):
            data = part.get('inlineData') or part.get('inline_data')
            if data is None:
                continue
            mime = data.get('mimeType', data.get('mime_type', '')).lower().split(';')
            params = dict(p.strip().split('=', 1) for p in mime[1:] if '=' in p)
            if (mime[0].strip() != 'audio/pcm' or params.get('rate') != str(RATE)
                    or params.get('channels', '1') != '1'):
                raise ValueError('format')
            chunk = base64.b64decode(data['data'], validate=True)
            if len(chunk) % 2 or len(pcm) + len(chunk) > 12 * RATE * 2:
                raise ValueError('invalid PCM')
            pcm.extend(chunk)
        if content.get('turnComplete') or content.get('turn_complete'):
            if words(transcript) != words(PHRASE):
                raise ValueError('phrase mismatch')
            return balanced(pcm)
    raise ValueError('incomplete')


async def capture(name):
    site = SITES['worker']
    ticket = get_pass(site)
    if name not in ticket['voices'] or ticket['model'].removeprefix('models/') != 'gemini-4-live':
        raise ValueError('preset unavailable')
    headers = {'Authorization': 'Bearer ' + ticket['access'], 'X-Orange-Voice': name,
               'X-Orange-Language': 'zh-CN'}
    async with websockets.connect(site.replace('https:', 'wss:') + '/live', additional_headers=headers,
                                  proxy=None, open_timeout=22, close_timeout=2, max_size=4194304) as ws:
        if ws.response.headers.get('X-Orange-Setup') != '1':
            raise ValueError('early setup not confirmed')
        async with asyncio.timeout(18):
            while True:
                event = json.loads(await ws.recv())
                if 'error' in event:
                    raise ValueError('setup')
                if 'setupComplete' in event or 'setup_complete' in event:
                    break
        prompt = '请用亲切、自然的普通话，像朋友一样，只逐字朗读引号内的内容，不要增删、解释或回应：“' + PHRASE + '”'
        await ws.send(json.dumps({'realtimeInput': {'text': prompt}}, ensure_ascii=False))
        async with asyncio.timeout(35):
            return await receive(ws)


async def main(names):
    STAGING.mkdir(parents=True, exist_ok=True)
    failed = False
    for name in dict.fromkeys(names):
        path = STAGING / (name + '.wav')
        if path.exists():
            print(name, 'already staged')
            continue
        try:
            pcm = await capture(name)
        except Exception as exc:
            # Never echo a provider message, URL, transcript, ticket or response body.
            status = getattr(getattr(exc, 'response', None), 'status_code', None)
            close = getattr(getattr(exc, 'rcvd', None), 'code', None)
            reason = str(exc) if type(exc) is ValueError else ''
            safe = {'interrupted', 'format', 'invalid PCM', 'phrase mismatch', 'duration', 'clipping',
                    'silent', 'incomplete', 'setup', 'provider', 'admission', 'preset unavailable'}
            print(name, reason if reason in safe else type(exc).__name__, 'http', status, 'close', close)
            failed = True
            if status in (401, 403, 429) or reason in ('admission', 'preset unavailable'):
                break
            continue
        with path.open('xb') as f, wave.open(f, 'wb') as wav:
            wav.setparams((1, 2, RATE, 0, 'NONE', 'not compressed'))
            wav.writeframes(pcm)
        print(name, 'verified, seconds:', round(len(pcm) / (2 * RATE), 3))
    return int(failed)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('voices', nargs='+', choices=PRESETS)
    raise SystemExit(asyncio.run(main(parser.parse_args().voices)))
