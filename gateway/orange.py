"""ASGI adapter. Wrap the existing Live app, never create a second provider client.

Mount outside the original app. The socket peer must be the trusted Caddy peer
(run without automatic proxy-header rewriting). Caddy must overwrite XFF.
"""
import asyncio
import base64
import binascii
from collections import deque
import hashlib
import hmac
import ipaddress
import json
import logging
import os
import re
import time
from urllib.parse import urlencode
import uuid

CAP_SECONDS = 900
MODEL = 'gemini-4-live'
VOICES = ('Kore', 'Puck', 'Aoede', 'Charon', 'Fenrir', 'Zephyr')
LOCALES = ('zh-CN', 'zh-TW', 'en-US', 'ja-JP', 'ko-KR', 'es-ES', 'fr-FR', 'de-DE', 'pt-BR', 'it-IT', 'ru-RU')
LOG = logging.getLogger('orange.live')


def _signature(secret, origin, address, ident):
    scope = '\n'.join(('orange-live-admission/v1', origin, address, ident))
    return base64.b64encode(hmac.digest(secret.encode(), scope.encode(), hashlib.sha256)).decode('ascii')


def issue(secret, origin, address, now):
    ident = f'v1.{int(now) + 300}.{uuid.uuid4()}'
    return ident + '.' + _signature(secret, origin, address, ident)


def verify(secret, token, origin, address, now):
    parts = re.fullmatch(r'(v1\.([0-9]{10})\.[a-f0-9-]{36})\.([a-zA-Z0-9+/]{43}=)', token)
    if not parts or not int(now) < int(parts[2]) <= int(now) + 300:
        return False
    return hmac.compare_digest(parts[3], _signature(secret, origin, address, parts[1]))


class Quota:
    """One bounded sliding window per IP and operation, per gateway process."""
    def __init__(self):
        self.entries = {}
        self.sweep = 0

    def allow(self, address, operation):
        now = time.monotonic()
        if now >= self.sweep:
            self.entries = {k: v for k, v in self.entries.items() if v and v[-1] > now - 60}
            self.sweep = now + 30
        key = address, operation
        if key not in self.entries and len(self.entries) >= 32768:
            raise RuntimeError('quota unavailable')
        q = self.entries.setdefault(key, deque())
        while q and q[0] <= now - 60:
            q.popleft()
        if len(q) >= 8:
            return False
        q.append(now)
        return True


def _object(value):
    if not isinstance(value, dict):
        raise ValueError('object required')
    return value


def _history(frame, deep):
    content = _object(frame['clientContent'])
    turns = content.get('turns')
    if (len(frame) != 1 or len(content) != 2 or content.get('turnComplete') is not False or
            not isinstance(turns, list) or not 0 < len(turns) <= 16 or len(turns) % 2):
        raise ValueError('history')
    remaining, clean = 4800, []
    for index, turn in enumerate(turns):
        role = 'model' if index % 2 else 'user'
        parts = _object(turn).get('parts')
        if len(turn) != 2 or turn.get('role') != role or not isinstance(parts, list) or len(parts) != 1:
            raise ValueError('turn')
        text = _object(parts[0]).get('text')
        if len(parts[0]) != 1 or not isinstance(text, str) or not text.strip():
            raise ValueError('part')
        remaining -= len(text.encode('utf-16-le')) // 2
        if remaining < 0:
            raise ValueError('history limit')
        clean.append({'role': role, 'parts': [{'text': text}]})
    # Deep mode requires a terminator inside the non-generating initial-history phase.
    return {'clientContent': {'turns': clean, 'turnComplete': deep}}


def forward(msg, configured, *, hints=True, profile='standard', history=False):
    if len(_object(msg)) != 1:
        raise ValueError('single operation required')
    if not configured:
        setup = _object(msg.get('setup'))
        v = setup
        for key in ('generationConfig', 'speechConfig', 'voiceConfig', 'prebuiltVoiceConfig', 'voiceName'):
            v = _object(v).get(key)
        if v not in VOICES:
            raise ValueError('voice')
        trans = _object(setup.get('inputAudioTranscription', {}))
        config = {'responseModalities': ['AUDIO'], 'speechConfig': {'voiceConfig': {'prebuiltVoiceConfig': {'voiceName': v}}}}
        out = {'model': 'models/' + MODEL, 'generationConfig': config,
               'inputAudioTranscription': {}, 'outputAudioTranscription': {}}
        if 'languageCodes' in trans:
            codes = trans['languageCodes']
            if not isinstance(codes, list) or len(codes) != 1 or codes[0] not in LOCALES:
                raise ValueError('language')
            if hints and profile != 'companion':
                out['inputAudioTranscription'] = {'languageCodes': codes}
            text = f"The user's preferred spoken and written language is {codes[0]}. Respond in this language unless the user asks otherwise. Keep proper nouns and intentional code-switching intact."
            out['systemInstruction'] = {'parts': [{'text': text}]}
        if profile == 'deep':
            out['model'] = 'models/gemini-3.8-live-extended-thinking'
            config['thinkingConfig'] = {'thinkingLevel': 'MEDIUM'}
            if history:
                out['historyConfig'] = {'initialHistoryInClientContent': True}
        elif profile == 'companion':
            out['model'] = 'models/gemini-2.5-flash-native-audio-preview-12-2025'
            config['enableAffectiveDialog'] = True
            out['proactivity'] = {'proactiveAudio': True}
        elif profile != 'standard':
            raise ValueError('profile')
        return {'setup': out}
    payload = _object(msg.get('realtimeInput'))
    if len(payload) != 1:
        raise ValueError('input')
    if payload.get('audioStreamEnd') is True:
        return {'realtimeInput': {'audioStreamEnd': True}}
    text = payload.get('text')
    if isinstance(text, str) and text.strip() and len(text.encode('utf-16-le')) <= 16000:
        return {'realtimeInput': {'text': text}}
    audio = _object(payload.get('audio'))
    data = audio.get('data')
    if audio.get('mimeType') != 'audio/pcm;rate=16000' or not isinstance(data, str) or not 0 < len(data) <= 48000:
        raise ValueError('audio')
    try:
        base64.b64decode(data, validate=True)
    except binascii.Error as exc:
        raise ValueError('audio') from exc
    return {'realtimeInput': {'audio': {'mimeType': 'audio/pcm;rate=16000', 'data': data}}}


def _encode(obj):
    return json.dumps(obj, separators=(',', ':'), ensure_ascii=False)


class Orange:
    def __init__(self, app, env=None):
        self.app = app
        self.env = os.environ if env is None else env
        self.quota = Quota()

    async def __call__(self, scope, receive, send):
        path = scope.get('path')
        if path not in ('/orange/session', '/orange/config', '/orange/live') or scope['type'] not in ('http', 'websocket'):
            return await self.app(scope, receive, send)
        ws = scope['type'] == 'websocket'
        if ws and (await receive())['type'] != 'websocket.connect':
            return

        async def respond(status, obj=None):
            if ws and 'websocket.http.response' not in scope.get('extensions', {}):
                await send({'type': 'websocket.close', 'code': 1008})
                return
            prefix = 'websocket.http.response' if ws else 'http.response'
            await send({'type': prefix + '.start', 'status': status, 'headers': [
                (b'content-type', b'application/json'), (b'cache-control', b'no-store')]})
            await send({'type': prefix + '.body', 'body': _encode(obj or {'error': 'Request refused'}).encode()})

        env = self.env
        app_token, secret, dedicated = (env.get(k) for k in ('ORANGE_APP_TOKEN', 'ORANGE_TICKET_SECRET', 'ORANGE_LIVE_TOKEN'))
        if not (app_token and secret and dedicated and len({app_token, secret, dedicated}) == 3 and self.app):
            return await respond(503)
        headers = {}
        for k, value in scope['headers']:
            name = k.lower()
            if name in headers and name in (b'x-forwarded-for', b'host', b'authorization', b'x-orange-mode', b'x-orange-history'):
                return await respond(503)
            headers[name] = value.decode('latin1')
        try:
            trusted = ipaddress.ip_network(env.get('ORANGE_TRUSTED_PROXY', ''))
            if ipaddress.ip_address(scope['client'][0]) not in trusted:
                return await respond(503)
            first = headers[b'x-forwarded-for'].split(',')[0].strip()
            if '%' in first:
                return await respond(503)
            ip = str(ipaddress.ip_address(first))
        except (KeyError, TypeError, IndexError, ValueError):
            return await respond(503)
        if headers.get(b'host', '').lower() not in ('api.wnykrlly.cn', 'api.wnykrlly.cn:443'):
            return await respond(401)
        origin = 'https://api.wnykrlly.cn'
        public = env.get('ORANGE_ACCESS') == 'on'
        method = scope.get('method', 'GET')
        config = {'model': MODEL, 'voices': VOICES}
        admission = path == '/orange/session'
        if admission:
            if method != 'POST':
                return await respond(405)
            if not public:
                return await respond(403)
            temporary = True
        else:
            auth = headers.get(b'authorization', '')
            if not auth.startswith('Bearer ') or not auth.isascii():
                return await respond(401)
            token = auth[7:]
            temporary = not hmac.compare_digest(app_token, token)
            if temporary and (not public or path != '/orange/live' or not verify(secret, token, origin, ip, time.time())):
                return await respond(401)
            if method != 'GET':
                return await respond(405)
            if path == '/orange/config':
                return await respond(405 if ws else 200, config if not ws else None)
        if temporary:
            try:
                allowed = self.quota.allow(ip, path)
            except Exception:
                return await respond(503)
            if not allowed:
                return await respond(429)
        if admission:
            return await respond(200, dict(config, access=issue(secret, origin, ip, time.time()), expiresIn=300))
        if not ws:
            return await respond(426)
        profile = headers.get(b'x-orange-mode', 'standard')
        if profile not in ('standard', 'deep', 'companion'):
            return await respond(400)
        # Internal ASGI dispatch only. Never forward the phone's auth, query string, cookies or request state.
        clean = [(n, v) for n, v in scope['headers'] if n.lower() in (b'host', b'x-forwarded-for', b'x-forwarded-proto', b'upgrade', b'connection', b'sec-websocket-key', b'sec-websocket-version')]
        target = dict(scope, path='/v1beta/live', raw_path=b'/v1beta/live', headers=clean,
                      query_string=urlencode({'key': dedicated}).encode(), subprotocols=[])
        history = headers.get(b'x-orange-history') == '1'
        await self.bridge(target, receive, send, temporary, profile, ip, history)

    async def bridge(self, target, receive, send, temporary, profile, ip, history):
        first_input = True
        start = time.monotonic()
        first, configured, accepted, closed, ready = True, False, False, False, False
        code = 1011
        hints = self.env.get('ASR_HINTS') != 'off'

        async def close(status):
            nonlocal code, closed
            if not closed:
                closed, code = True, status
                await send({'type': 'websocket.close', 'code': status})

        async def upstream_receive():
            nonlocal first, configured, closed, code, first_input
            if first:
                first = False
                return {'type': 'websocket.connect'}
            if not closed:
                event = await receive()
                if event['type'] == 'websocket.disconnect':
                    closed = True
                    code = 1000 if event.get('code') == 1000 else 1011
                else:
                    raw = event.get('text')
                    if len(raw.encode() if isinstance(raw, str) else event.get('bytes') or b'') > 65536:
                        await close(1009)
                    elif not isinstance(raw, str):
                        await close(1008)
                    else:
                        try:
                            frame = _object(json.loads(raw))
                            if history and configured and ready and first_input and 'clientContent' in frame:
                                message = _history(frame, profile == 'deep')
                            else:
                                message = forward(frame, configured, hints=hints, profile=profile, history=history)
                            if configured:
                                first_input = False
                        except (ValueError, RecursionError, TypeError):
                            await close(1008)
                        else:
                            configured = True
                            return {'type': 'websocket.receive', 'text': _encode(message)}
            return {'type': 'websocket.disconnect', 'code': code}

        async def upstream_send(event):
            nonlocal accepted, ready
            if closed:
                return
            if event['type'] == 'websocket.accept':
                accepted = True
                extra = [] if profile == 'standard' else [(b'x-orange-mode', profile.encode())]
                if history:
                    extra.append((b'x-orange-history', b'1'))
                await send({'type': 'websocket.accept', 'headers': extra})
            elif event['type'] == 'websocket.send':
                raw = event.get('text') or event.get('bytes')
                try:
                    data = _object(json.loads(raw))
                except (ValueError, TypeError, RecursionError):
                    return await close(1011)
                if 'error' in data:
                    await send({'type': 'websocket.send', 'text': _encode({'error': {'message': 'Upstream rejected the request'}})})
                else:
                    ready |= 'setupComplete' in data or 'setup_complete' in data
                    await send(event)
            else:
                await close(1000 if event.get('code') == 1000 else 1011)

        try:
            await asyncio.wait_for(self.app(target, upstream_receive, upstream_send), CAP_SECONDS if temporary else None)
            if not closed:
                await close(1011)
        except asyncio.TimeoutError:
            await close(1000 if temporary and time.monotonic() - start >= CAP_SECONDS else 1011)
        except Exception:
            await close(1011)
        finally:
            LOG.info('orange_live time=%d ip=%s auth=%s seconds=%.3f close=%d setup=%s', int(time.time()), ip,
                     'ticket' if temporary else 'full', time.monotonic() - start, code, accepted and ready)
