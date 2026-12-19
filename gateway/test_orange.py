"""Run: python -m unittest gateway.test_orange -v. Local ASGI fixture, no external calls."""
import asyncio
import json
import secrets
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs

from starlette.applications import Starlette
from starlette.routing import Route, WebSocketRoute
from starlette.responses import PlainTextResponse
from starlette.testclient import TestClient
from starlette.websockets import WebSocketDisconnect
from starlette.testclient import WebSocketDenialResponse

from gateway.orange import Orange, forward, verify, issue, Quota, CAP_SECONDS

HOST = 'api.wnykrlly.cn'
BASE = 'https://' + HOST
IP = '192.0.2.35'
HEADERS = {'X-Forwarded-For': IP + ', 10.10.0.5'}
HELLO = {'setup': {'model': 'ignored', 'tools': [{}], 'generationConfig': {'speechConfig': {
    'voiceConfig': {'prebuiltVoiceConfig': {'voiceName': 'Kore'}}}},
    'inputAudioTranscription': {'languageCodes': ['zh-CN']}}}


def fixture_env():
    return {'ORANGE_APP_TOKEN': secrets.token_urlsafe(36), 'ORANGE_TICKET_SECRET': secrets.token_urlsafe(36),
            'ORANGE_LIVE_TOKEN': secrets.token_urlsafe(36), 'ORANGE_ACCESS': 'on',
            'ORANGE_TRUSTED_PROXY': '127.0.0.1/32'}


class GatewayTest(unittest.TestCase):
    def setUp(self):
        self.env = fixture_env()
        self.upstream = []

        async def live(ws):
            self.upstream.append(('connect', parse_qs(ws.scope['query_string'].decode()).get('key') == [self.env['ORANGE_LIVE_TOKEN']]))
            await ws.accept()
            while True:
                event = await ws.receive()
                if event['type'] == 'websocket.disconnect':
                    self.upstream.append(('close', event['code']))
                    return
                obj = json.loads(event['text'])
                self.upstream.append(obj)
                if 'setup' in obj:
                    await ws.send_json({'setupComplete': {}})
                elif 'clientContent' in obj:
                    continue
                elif obj['realtimeInput'].get('text') == 'error':
                    await ws.send_json({'error': {'message': self.env['ORANGE_LIVE_TOKEN']}})
                elif obj['realtimeInput'].get('text') == 'bye':
                    await ws.close(1000)
                    return
                else:
                    await ws.send_bytes(b'{"serverContent":{"turnComplete":true}}')

        async def other(request):
            return PlainTextResponse('unchanged')

        self.app = Orange(Starlette(routes=[WebSocketRoute('/v1beta/live', live), Route('/api/status', other)]), self.env)
        self.http = TestClient(self.app, base_url=BASE, headers=HEADERS, client=('127.0.0.1', 10001))
        self.addCleanup(self.http.close)

    def auth(self, token):
        return {**HEADERS, 'Authorization': 'Bearer ' + token}

    def ticket(self):
        return self.http.post('/orange/session').json()['access']

    def live(self, token):
        return self.http.websocket_connect('wss://' + HOST + '/orange/live', headers=self.auth(token))

    def test_closed_unconfigured_and_preserves_other_routes(self):
        self.assertEqual(self.http.get('/api/status').text, 'unchanged')
        for name in ['ORANGE_LIVE_TOKEN', 'ORANGE_APP_TOKEN', 'ORANGE_TICKET_SECRET', 'ORANGE_TRUSTED_PROXY']:
            with patch.dict(self.env, {name: ''}):
                self.assertEqual(self.http.post('/orange/session').status_code, 503)
        with patch.dict(self.env, {'ORANGE_TRUSTED_PROXY': '10.0.0.9'}):
            self.assertEqual(self.http.post('/orange/session').status_code, 503)
        for bad in ['', 'not-an-ip', 'bad, 192.0.2.1']:
            self.assertEqual(self.http.post('/orange/session', headers={'X-Forwarded-For': bad}).status_code, 503)

    def test_contract_and_auth(self):
        self.assertEqual(self.http.get('/orange/session').status_code, 405)
        r = self.http.post('/orange/session'); data = r.json()
        self.assertEqual(r.headers['cache-control'], 'no-store')
        self.assertEqual(set(data), {'model', 'voices', 'access', 'expiresIn'})
        self.assertEqual(data['model'], 'gemini-4-live'); self.assertEqual(data['expiresIn'], 300)
        self.assertEqual(data['voices'], ['Kore', 'Puck', 'Aoede', 'Charon', 'Fenrir', 'Zephyr'])
        for name in ['ORANGE_APP_TOKEN', 'ORANGE_TICKET_SECRET', 'ORANGE_LIVE_TOKEN']:
            self.assertNotIn(self.env[name], r.text)
        for token in ['', 'invalid', data['access']]:
            self.assertEqual(self.http.get('/orange/config', headers=self.auth(token)).status_code, 401)
        self.assertEqual(self.http.get('/orange/config', headers=self.auth(self.env['ORANGE_APP_TOKEN'])).status_code, 200)
        self.assertEqual(self.http.get('/orange/live', headers=self.auth(data['access'])).status_code, 426)
        with self.assertRaises(WebSocketDenialResponse) as rejected:
            with self.live('invalid'): pass
        self.assertEqual(rejected.exception.status_code, 401); self.assertFalse(self.upstream)

    def test_scope_expiry_and_changes(self):
        secret = self.env['ORANGE_TICKET_SECRET']; t = issue(secret, BASE, IP, 1800000000)
        self.assertTrue(verify(secret, t, BASE, IP, 1800000299))
        for origin, addr, seconds in [(BASE, '192.0.2.1', 1), ('https://other.example', IP, 1), (BASE, IP, 300)]:
            self.assertFalse(verify(secret, t, origin, addr, 1800000000 + seconds))
        for index in (0, 4, 17, -12, -2, -1):
            changed = list(t); changed[index] = 'B' if changed[index] == 'A' else 'A'
            self.assertFalse(verify(secret, ''.join(changed), BASE, IP, 1800000001))

    def test_disabled_public_access(self):
        ticket = self.ticket(); self.env['ORANGE_ACCESS'] = 'off'
        self.assertEqual(self.http.post('/orange/session').status_code, 403)
        self.assertEqual(self.http.get('/orange/live', headers=self.auth(ticket)).status_code, 401)
        self.assertEqual(self.http.get('/orange/live', headers=self.auth(self.env['ORANGE_APP_TOKEN'])).status_code, 426)

    def test_independent_limits_and_failure(self):
        token = self.ticket()
        for _ in range(7): self.assertEqual(self.http.post('/orange/session').status_code, 200)
        self.assertEqual(self.http.post('/orange/session').status_code, 429)
        for _ in range(8): self.assertEqual(self.http.get('/orange/live', headers=self.auth(token)).status_code, 426)
        self.assertEqual(self.http.get('/orange/live', headers=self.auth(token)).status_code, 429)
        with patch.object(Quota, 'allow', side_effect=RuntimeError()):
            self.assertEqual(self.http.post('/orange/session').status_code, 503)

    def test_setup_is_server_owned(self):
        s = forward(HELLO, False)['setup']
        self.assertEqual(s['model'], 'models/gemini-4-live'); self.assertNotIn('tools', s)
        self.assertEqual(s['generationConfig']['responseModalities'], ['AUDIO'])
        self.assertEqual(s['inputAudioTranscription'], {'languageCodes': ['zh-CN']})
        self.assertEqual(s['systemInstruction']['parts'][0]['text'], "The user's preferred spoken and written language is zh-CN. Respond in this language unless the user asks otherwise. Keep proper nouns and intentional code-switching intact.")
        fallback = forward(HELLO, False, hints=False)['setup']
        self.assertEqual(fallback['inputAudioTranscription'], {}); self.assertIn('systemInstruction', fallback)
        for code in ['other', ['invalid'], ['en-US', 'zh-CN'], [], None]:
            with self.assertRaises(ValueError): forward({'setup': {**HELLO['setup'], 'inputAudioTranscription': {'languageCodes': code}}}, False)
        with self.assertRaises(ValueError): forward(json.loads(json.dumps(HELLO).replace('Kore', 'unknown')), False)

    def test_explicit_profiles_keep_default_setup_unmodified(self):
        default = forward(HELLO, False)['setup']
        deep = forward(HELLO, False, profile='deep')['setup']
        companion = forward(HELLO, False, profile='companion')['setup']
        self.assertEqual(deep['model'], 'models/gemini-3.8-live-extended-thinking')
        self.assertEqual(deep['generationConfig']['thinkingConfig'], {'thinkingLevel': 'MEDIUM'})
        self.assertEqual(companion['model'], 'models/gemini-2.5-flash-native-audio-preview-12-2025')
        self.assertEqual(companion['inputAudioTranscription'], {})
        self.assertTrue(companion['generationConfig']['enableAffectiveDialog'])
        self.assertTrue(companion['proactivity']['proactiveAudio'])
        for config in [default, deep]:
            self.assertNotIn('enableAffectiveDialog', config['generationConfig'])
            self.assertNotIn('proactivity', config)
        self.assertNotIn('thinkingConfig', default['generationConfig'])
        with self.assertRaises(ValueError):
            forward(HELLO, False, profile='client-specified')

    def test_rejected_frames(self):
        for first, data, code in [(True, '{"realtimeInput":{"text":"before"}}', 1008), (True, '大' * 22000, 1009),
                                  (True, '{}', 1008), (False, json.dumps(HELLO), 1008), (False, '{"realtimeInput":{"video":{}}}', 1008)]:
            with self.live(self.ticket()) as client:
                if not first: client.send_json(HELLO); client.receive_json()
                client.send_text(data)
                with self.assertRaises(WebSocketDisconnect) as closed: client.receive_text()
                self.assertEqual(closed.exception.code, code)

    def test_inputs_and_utf16_limits(self):
        for data in [{'audioStreamEnd': True}, {'text': '好'}, {'audio': {'data': 'AQI=', 'mimeType': 'audio/pcm;rate=16000'}}]:
            self.assertEqual(forward({'realtimeInput': data}, True), {'realtimeInput': data})
        for data in [{'text': ' '}, {'text': '🍊' * 4001}, {'text': 'ok', 'audioStreamEnd': True}, {'audio': {'data': 'bad!', 'mimeType': 'audio/pcm;rate=16000'}}]:
            with self.assertRaises(ValueError): forward({'realtimeInput': data}, True)

    def test_reuse_original_route_redact_and_close(self):
        with self.live(self.ticket()) as ws:
            ws.send_json(HELLO); self.assertEqual(ws.receive_json(), {'setupComplete': {}})
            self.assertEqual(self.upstream[:2], [('connect', True), forward(HELLO, False)])
            ws.send_json({'realtimeInput': {'text': 'test'}}); self.assertTrue(json.loads(ws.receive_bytes())['serverContent']['turnComplete'])
            ws.send_json({'realtimeInput': {'text': 'error'}})
            self.assertEqual(ws.receive_json(), {'error': {'message': 'Upstream rejected the request'}})
            ws.send_json({'realtimeInput': {'text': 'bye'}})
            with self.assertRaises(WebSocketDisconnect) as closed: ws.receive_text()
            self.assertEqual(closed.exception.code, 1000)

    def test_ticket_deadline_and_unlimited_full_access(self):
        self.assertEqual(CAP_SECONDS, 900)
        with patch('gateway.orange.CAP_SECONDS', 0.04):
            with self.live(self.ticket()) as ws:
                with self.assertRaises(WebSocketDisconnect) as closed: ws.receive_text()
                self.assertEqual(closed.exception.code, 1000)
            with self.live(self.env['ORANGE_APP_TOKEN']) as ws:
                import time
                time.sleep(.06)
                ws.send_json(HELLO); self.assertEqual(ws.receive_json(), {'setupComplete': {}})

    def test_single_silent_history_at_connection_start(self):
        pair = [{'role': 'user', 'parts': [{'text': '你好'}]}, {'role': 'model', 'parts': [{'text': '早'}]}]
        seed = {'clientContent': {'turns': pair, 'turnComplete': False}}
        headers = {**self.auth(self.ticket()), 'X-Orange-History': '1'}
        with self.http.websocket_connect('wss://' + HOST + '/orange/live', headers=headers) as ws:
            self.assertIn((b'x-orange-history', b'1'), ws.extra_headers)
            ws.send_json(HELLO); ws.receive_json(); ws.send_json(seed)
            ws.send_json({'realtimeInput': {'text': 'now'}}); ws.receive_bytes()
            self.assertEqual(self.upstream[2], seed)
            ws.send_json(seed)
            with self.assertRaises(WebSocketDisconnect) as closed: ws.receive_text()
            self.assertEqual(closed.exception.code, 1008)
        bad = [{'turnComplete': True}, {'turns': pair[::-1]}, {'turns': pair * 9},
               {'turns': [{'role': 'user', 'parts': [{'text': '🍊' * 2400}]}, pair[1]]},
               {'turns': [{'role': 'user', 'parts': [{'text': 'x', 'inlineData': {}}]}, pair[1]]}]
        for changes in [None, *bad]:
            with self.http.websocket_connect('wss://' + HOST + '/orange/live', headers=headers if changes else self.auth(self.ticket())) as ws:
                ws.send_json(HELLO); ws.receive_json()
                ws.send_json({'clientContent': {**seed['clientContent'], **(changes or {})}})
                with self.assertRaises(WebSocketDisconnect) as closed: ws.receive_text()
                self.assertEqual(closed.exception.code, 1008)
