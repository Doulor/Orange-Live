"""Opt-in live smoke check; never store/print tickets, upstream errors, audio or transcripts."""
import argparse
import base64
import secrets
import asyncio
import http.client
import json
import ssl
import time
from urllib.parse import urlsplit

import websockets

SITES = {'direct': 'https://api.wnykrlly.cn/orange', 'worker': 'https://orangelive.doulor.cn'}


def ms(start):
    return round((time.monotonic() - start) * 1000)


def get_pass(site):
    url = urlsplit(site)
    client = http.client.HTTPSConnection(url.hostname, context=ssl.create_default_context(), timeout=12)
    start = time.monotonic()
    try:
        client.request('POST', url.path + '/session', body=b'')
        response = client.getresponse()
        body = response.read(32769)
        print('POST /session', response.status, response.getheader('Content-Type', '').split(';')[0], ms(start), 'ms')
        if response.status != 200 or len(body) > 32768:
            raise ValueError('admission')
        data = json.loads(body)
        if not (isinstance(data, dict) and isinstance(data.get('access'), str) and data['access'].startswith('v1.')
                and isinstance(data.get('voices'), list) and 'Kore' in data['voices']
                and isinstance(data.get('model'), str) and 60 <= data.get('expiresIn', 0) <= 900):
            raise ValueError('schema')
        return data
    finally:
        client.close()


async def smoke(site, mode, text, history=False):
    start = time.monotonic()
    info = get_pass(site)
    headers = {'Authorization': 'Bearer ' + info['access'], 'X-Orange-Voice': 'Kore', 'X-Orange-Language': 'zh-CN'}
    if mode != 'standard':
        headers['X-Orange-Mode'] = mode
    if history:
        headers['X-Orange-History'] = '1'
    ws_start = time.monotonic()
    async with websockets.connect(site.replace('https:', 'wss:') + '/live', additional_headers=headers,
                                  proxy=None, open_timeout=22, close_timeout=2, max_size=4194304) as ws:
        h = ws.response.headers
        print('WSS /live', ws.response.status_code, ms(ws_start), 'ms', 'early=', h.get('X-Orange-Setup') == '1')
        if mode != 'standard' and h.get('X-Orange-Mode') != mode:
            raise ValueError('profile not confirmed')
        if history and h.get('X-Orange-History') != '1':
            raise ValueError('history not confirmed')
        if h.get('X-Orange-Setup') != '1':
            await ws.send(json.dumps({'setup': {'model': info['model'], 'generationConfig': {
                'speechConfig': {'voiceConfig': {'prebuiltVoiceConfig': {'voiceName': 'Kore'}}},
                'responseModalities': ['AUDIO']}, 'inputAudioTranscription': {'languageCodes': ['zh-CN']},
                'outputAudioTranscription': {}}}))
        async with asyncio.timeout(15):
            async for raw in ws:
                msg = json.loads(raw)
                if 'error' in msg:
                    raise RuntimeError('setup')
                if 'setupComplete' in msg or 'setup_complete' in msg:
                    print('setupComplete', ms(ws_start), 'ms from WSS,', ms(start), 'ms including admission')
                    break
            else:
                raise RuntimeError('closed before setup')
        prompt = '请只回答一个字：好。'
        if history:
            fruit = secrets.choice(['苹果', '香蕉', '柠檬', '荔枝', '西瓜', '桃子', '草莓', '葡萄'])
            turns = [{'role': 'user', 'parts': [{'text': '今天我的水果是' + fruit + '。'}]},
                     {'role': 'model', 'parts': [{'text': '记住了。'}]}]
            await ws.send(json.dumps({'clientContent': {'turns': turns, 'turnComplete': False}}))
            try:
                async with asyncio.timeout(1.5):
                    while True:
                        msg = json.loads(await ws.recv())
                        if 'error' in msg or msg.get('serverContent') or msg.get('server_content'):
                            raise RuntimeError('unexpected content during silent history')
            except TimeoutError:
                print('history acknowledged; no unsolicited content for 1500 ms')
            prompt = '我刚才说今天的水果是什么？只说水果名称。'
        if not (text or history):
            return
        sent = time.monotonic()
        await ws.send(json.dumps({'realtimeInput': {'text': prompt}}, ensure_ascii=False))
        first = audio = False
        transcript = ''
        async with asyncio.timeout(30):
            async for raw in ws:
                msg = json.loads(raw)
                if 'error' in msg:
                    raise RuntimeError('reply')
                content = msg.get('serverContent') or msg.get('server_content')
                if not content:
                    continue
                if not first:
                    print('first serverContent', ms(sent), 'ms from text,', ms(start), 'ms total')
                    first = True
                tr = content.get('outputTranscription') or content.get('output_transcription') or {}
                transcript += tr.get('text', '')
                turn = content.get('modelTurn') or content.get('model_turn') or {}
                for part in turn.get('parts', []):
                    data = part.get('inlineData') or part.get('inline_data') or {}
                    if not audio and data.get('mimeType', data.get('mime_type', '')).startswith('audio/pcm'):
                        n = len(base64.b64decode(data.get('data', ''), validate=True))
                        if n and not n % 2:
                            audio = True
                            print('first PCM', ms(sent), 'ms from text')
                if audio and (not history or fruit in transcript):
                    if history:
                        print('history recall verified')
                    return
        raise RuntimeError('no PCM or missing recall')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('site', choices=SITES)
    parser.add_argument('--mode', choices=['standard', 'deep', 'companion'], default='standard')
    parser.add_argument('--text', action='store_true', help='also send one short test utterance')
    parser.add_argument('--history', action='store_true', help='check silent seeding and recall with one synthetic exchange')
    args = parser.parse_args()
    print(args.site, args.mode, 'proxy=off')
    try:
        asyncio.run(smoke(SITES[args.site], args.mode, args.text, args.history))
    except Exception as exc:
        received = getattr(exc, 'rcvd', None)
        labels = {'setup:' + name for name in ('model', 'affective', 'proactivity', 'access', 'capacity',
                                               'parameters', 'policy', 'transport', 'unavailable')}
        reason = getattr(received, 'reason', '')
        print('FAILED:', type(exc).__name__, 'status:', getattr(getattr(exc, 'response', None), 'status_code', None),
              'close:', getattr(received, 'code', None), 'category:', reason if reason in labels else 'unknown')
        raise SystemExit(1)
