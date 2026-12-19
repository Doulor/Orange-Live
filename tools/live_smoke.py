"""Opt-in live smoke check; never store/print tickets, upstream errors, audio or transcripts."""
import argparse
import base64
import secrets
import asyncio
import http.client
import json
import ssl
import struct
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
        first = False
        pcm_bytes = active_samples = 0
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
                if content.get('interrupted'):
                    raise RuntimeError('interrupted reply')
                for part in turn.get('parts', []):
                    data = part.get('inlineData') or part.get('inline_data') or {}
                    mime = data.get('mimeType', data.get('mime_type', '')).lower().split(';')
                    if mime[0].strip() != 'audio/pcm':
                        continue
                    params = dict(p.strip().split('=', 1) for p in mime[1:] if '=' in p)
                    if params.get('rate', '24000') != '24000' or params.get('channels', '1') != '1':
                        raise RuntimeError('unexpected PCM format')
                    pcm = base64.b64decode(data.get('data', ''), validate=True)
                    if len(pcm) % 2:
                        raise RuntimeError('incomplete PCM sample')
                    if pcm and not pcm_bytes:
                        print('first PCM', ms(sent), 'ms from text,', len(pcm), 'bytes')
                    pcm_bytes += len(pcm)
                    active_samples += sum(abs(v) >= 128 for v, in struct.iter_unpack('<h', pcm))
                if not (content.get('turnComplete') or content.get('turn_complete')):
                    continue
                if not pcm_bytes and not transcript:
                    continue  # A silent history boundary is not the reply.
                # 100 ms of 24 kHz mono PCM16, including 10 ms above the noise floor.
                print('turnComplete', ms(sent), 'ms from text,', pcm_bytes, 'PCM bytes,', active_samples, 'active samples')
                if pcm_bytes < 4800 or active_samples < 240:
                    raise RuntimeError('short or silent reply')
                if history:
                    if fruit not in transcript:
                        raise RuntimeError('missing recall')
                    print('history recall verified')
                return
        raise RuntimeError('incomplete reply')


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
        print('FAILED:', type(exc).__name__, 'status:', getattr(getattr(exc, 'response', None), 'status_code', None),
              'close:', getattr(getattr(exc, 'rcvd', None), 'code', None))
        raise SystemExit(1)
