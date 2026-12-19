"""Opt-in live smoke check; never store/print tickets, upstream errors, audio or transcripts."""
import argparse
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


async def smoke(site, mode, text):
    start = time.monotonic()
    info = get_pass(site)
    headers = {'Authorization': 'Bearer ' + info['access'], 'X-Orange-Voice': 'Kore', 'X-Orange-Language': 'zh-CN'}
    if mode != 'standard':
        headers['X-Orange-Mode'] = mode
    ws_start = time.monotonic()
    async with websockets.connect(site.replace('https:', 'wss:') + '/live', additional_headers=headers,
                                  proxy=None, open_timeout=12, close_timeout=2, max_size=4194304) as ws:
        h = ws.response.headers
        print('WSS /live', ws.response.status_code, ms(ws_start), 'ms', 'early=', h.get('X-Orange-Setup') == '1')
        if mode != 'standard' and h.get('X-Orange-Mode') != mode:
            raise ValueError('profile not confirmed')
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
        if not text:
            return
        sent = time.monotonic()
        await ws.send(json.dumps({'realtimeInput': {'text': '请只回答一个字：好。'}}, ensure_ascii=False))
        async with asyncio.timeout(30):
            async for raw in ws:
                msg = json.loads(raw)
                if 'error' in msg:
                    raise RuntimeError('reply')
                if msg.get('serverContent') or msg.get('server_content'):
                    print('first serverContent', ms(sent), 'ms from text,', ms(start), 'ms total')
                    return
        raise RuntimeError('no serverContent')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('site', choices=SITES)
    parser.add_argument('--mode', choices=['standard', 'deep', 'companion'], default='standard')
    parser.add_argument('--text', action='store_true', help='also send one short test utterance')
    args = parser.parse_args()
    print(args.site, args.mode, 'proxy=off')
    try:
        asyncio.run(smoke(SITES[args.site], args.mode, args.text))
    except Exception as exc:
        print('FAILED:', type(exc).__name__, 'status:', getattr(getattr(exc, 'response', None), 'status_code', None))
        raise SystemExit(1)
