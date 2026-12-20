"""Offline contract tests for the deployed Xi'an gateway. Never read real configuration."""
import json
from pathlib import Path
import secrets
import tempfile
import unittest
from unittest.mock import patch

from gateway import orange_live as live

IP = '192.0.2.35'
HELLO = {'setup': {'model': 'ignored', 'tools': [{}], 'generationConfig': {'speechConfig': {
    'voiceConfig': {'prebuiltVoiceConfig': {'voiceName': 'Kore'}}}},
    'inputAudioTranscription': {'languageCodes': ['zh-CN']}}}
PAIR = [{'role': 'user', 'parts': [{'text': '你好'}]}, {'role': 'model', 'parts': [{'text': '早'}]}]
SEED = {'clientContent': {'turns': PAIR, 'turnComplete': False}}


class Handler:
    def __init__(self, token=None, **headers):
        self.headers = {'X-Forwarded-For': IP + ', 10.10.0.5', **headers}
        if token:
            self.headers['Authorization'] = 'Bearer ' + token

    def _send(self, status, body):
        return status, body


class GatewayCase(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / 'fixture.conf'
        self.env = {'ORANGE_APP_TOKEN': secrets.token_urlsafe(36),
                    'ORANGE_TICKET_SECRET': secrets.token_urlsafe(36), 'ORANGE_ACCESS': 'on'}
        for name, value in [('ENV_FILE', self.path), ('_cfg_cache', {'mtime': 0, 'cfg': None}),
                            ('_rate_hits', {})]:
            stub = patch.object(live, name, value)
            stub.start()
            self.addCleanup(stub.stop)
        self.logs = []
        self.cfg = self.configure()

    def configure(self, **changes):
        values = {**self.env, **changes}
        self.path.write_text(''.join(f'{k}="{v}"\n' for k, v in values.items()), encoding='utf-8')
        # Filesystems do not all expose subsecond mtime changes.
        live._cfg_cache['mtime'] = -1
        return live.config()

    def admit(self, **headers):
        return live.handle_session(Handler(**headers), self.logs.append)

    def ticket(self):
        status, body = self.admit()
        self.assertEqual(status, 200)
        return body['access']

    def denied(self, token, **headers):
        def unused():
            self.fail('A rejected request must not contact the provider')
        return live.handle_live(Handler(token, **headers), self.logs.append, unused, unused)[0]


class GatewayTest(GatewayCase):
    def test_fail_closed(self):
        for key in ('ORANGE_APP_TOKEN', 'ORANGE_TICKET_SECRET', 'ORANGE_VOICES'):
            self.assertIsNone(self.configure(**{key: ',' if key == 'ORANGE_VOICES' else ''}))
            self.assertEqual(self.admit()[0], 503)
            self.assertEqual(self.denied(None), 503)
            self.assertEqual(live.handle_config(Handler(), self.logs.append)[0], 503)
        self.configure()
        # The router supplies the verified IP. This handler checks the first field's
        # character set, not the complete address grammar.
        for bad in ('', 'not-an-ip', 'unknown, 192.0.2.1'):
            with self.subTest(xff=bad):
                self.assertEqual(self.admit(**{'X-Forwarded-For': bad})[0], 503)
        with patch.object(live, 'ENV_FILE', self.path.with_name('absent.conf')):
            self.assertEqual(self.admit()[0], 503)

    def test_contract_and_auth(self):
        status, body = self.admit()
        self.assertEqual(status, 200)
        self.assertEqual(set(body), {'model', 'voices', 'access', 'expiresIn'})
        self.assertEqual(body['model'], 'gemini-4-live')
        self.assertEqual(body['expiresIn'], 300)
        self.assertEqual(body['voices'], ['Kore', 'Puck', 'Aoede', 'Charon', 'Fenrir', 'Zephyr'])
        for key in ('app_token', 'ticket_secret'):
            self.assertNotIn(self.cfg[key], json.dumps(body))
        for token in (None, 'invalid', body['access']):
            self.assertEqual(live.handle_config(Handler(token), self.logs.append)[0], 401)
        self.assertEqual(live.handle_config(Handler(self.cfg['app_token']), self.logs.append),
                         (200, {'model': body['model'], 'voices': body['voices']}))
        self.assertEqual(self.denied(body['access']), 426)
        self.assertEqual(self.denied('invalid'), 401)
        self.assertEqual(self.denied(body['access'], **{'X-Orange-Mode': 'unknown'}), 400)
        self.assertEqual(self.denied(body['access'], **{'X-Forwarded-For': '192.0.2.9'}), 401)

    def test_override_normalization_and_bounds(self):
        cfg = self.configure(ORANGE_VOICES='Puck, Kore, Puck', ORANGE_MODEL='models/fixture',
                             ORANGE_TICKET_TTL='2', ORANGE_RATE_LIMIT_PER_MIN='999',
                             ORANGE_SESSION_CAP_MIN='bad')
        self.assertEqual(live.public_config(cfg), {'model': 'fixture', 'voices': ['Puck', 'Kore']})
        self.assertEqual((cfg['ticket_ttl'], cfg['rate_limit'], cfg['session_cap_min']), (60, 120, 15))

    def test_scope_expiry_and_rotation(self):
        with patch.object(live.time, 'time', return_value=1800000000) as clock:
            ticket = self.ticket()
            self.assertTrue(ticket.startswith('v1.1800000300.'))
            clock.return_value += 299
            self.assertTrue(live.ticket_ok(self.cfg, ticket, IP))
            self.assertFalse(live.ticket_ok(self.cfg, ticket, '192.0.2.1'))
            with patch.object(live, 'ORIGIN', 'https://other.example'):
                self.assertFalse(live.ticket_ok(self.cfg, ticket, IP))
            rotated = self.configure(ORANGE_TICKET_SECRET=secrets.token_urlsafe(36))
            self.assertFalse(live.ticket_ok(rotated, ticket, IP))
            clock.return_value += 1
            self.assertFalse(live.ticket_ok(self.cfg, ticket, IP))

    def test_disabled_public_access(self):
        ticket = self.ticket()
        self.configure(ORANGE_ACCESS='off')
        self.assertEqual(self.admit()[0], 403)
        self.assertEqual(self.denied(ticket), 401)
        self.assertEqual(self.denied(self.cfg['app_token']), 426)

    def test_independent_rolling_limits(self):
        with patch.object(live.time, 'time', return_value=1800000000) as clock:
            ticket = self.ticket()
            for _ in range(7):
                self.assertEqual(self.admit()[0], 200)
            self.assertEqual(self.admit()[0], 429)
            self.assertEqual(self.admit(**{'X-Forwarded-For': '192.0.2.2'})[0], 200)
            for _ in range(8):
                self.assertEqual(self.denied(ticket), 426)
            self.assertEqual(self.denied(ticket), 429)
            clock.return_value += 60
            self.assertEqual(self.admit()[0], 200)
            self.assertEqual(self.denied(ticket), 426)

    def test_server_owned_setup(self):
        setup = live.forward(HELLO, self.cfg, 'standard', False, False)['setup']
        self.assertEqual(setup['model'], 'models/gemini-4-live')
        self.assertNotIn('tools', setup)
        self.assertEqual(setup['generationConfig']['responseModalities'], ['AUDIO'])
        self.assertEqual(setup['inputAudioTranscription'], {'languageCodes': ['zh-CN']})
        self.assertIn('zh-CN', setup['systemInstruction']['parts'][0]['text'])
        self.cfg['asr_hints'] = 'off'
        no_hint = live.forward(HELLO, self.cfg, 'standard', False, False)['setup']
        self.assertEqual(no_hint['inputAudioTranscription'], {})
        self.assertEqual(no_hint['systemInstruction'], setup['systemInstruction'])
        for code in ('other', ['invalid'], ['en-US', 'zh-CN'], []):
            msg = {'setup': {**HELLO['setup'], 'inputAudioTranscription': {'languageCodes': code}}}
            with self.assertRaises(ValueError):
                live.forward(msg, self.cfg, 'standard', False, False)
        self.cfg['voices'] = ['Puck']
        with self.assertRaises(ValueError):
            live.forward(HELLO, self.cfg, 'standard', False, False)

    def test_explicit_profiles(self):
        def setup(profile, history=False):
            return live.forward(HELLO, self.cfg, profile, history, False)['setup']
        standard, deep, companion = (setup(name) for name in ('standard', 'deep', 'companion'))
        self.assertNotIn('thinkingConfig', standard['generationConfig'])
        self.assertEqual(deep['model'], 'models/gemini-3.8-live-extended-thinking')
        self.assertEqual(deep['generationConfig']['thinkingConfig'], {'thinkingLevel': 'MEDIUM'})
        self.assertNotIn('historyConfig', deep)
        self.assertTrue(setup('deep', True)['historyConfig']['initialHistoryInClientContent'])
        self.assertEqual(companion['model'], 'models/gemini-2.5-flash-native-audio-preview-12-2025')
        self.assertEqual(companion['inputAudioTranscription'], {})
        self.assertTrue(companion['generationConfig']['enableAffectiveDialog'])
        self.assertTrue(companion['proactivity']['proactiveAudio'])
        for s in (standard, deep):
            self.assertNotIn('enableAffectiveDialog', s['generationConfig'])
            self.assertNotIn('proactivity', s)
        with self.assertRaises(ValueError):
            setup('unknown')

    def test_only_one_supported_realtime_input(self):
        def send(value):
            return live.forward({'realtimeInput': value}, self.cfg, 'standard', False, True)
        audio = {'data': 'AQI=', 'mimeType': 'audio/pcm;rate=16000'}
        for value in ({'audioStreamEnd': True}, {'text': '好' * 8000}, {'audio': audio}):
            self.assertEqual(send(value), {'realtimeInput': value})
        for bad in ({'text': ' '}, {'text': '好' * 8001}, {'text': 'ok', 'audioStreamEnd': True},
                    {'audio': {**audio, 'data': 'bad!'}}, {'audio': {**audio, 'mimeType': 'video/mp4'}},
                    {'audioStreamEnd': False}, {'video': {}}):
            with self.assertRaises(ValueError):
                send(bad)

    def test_single_history_shape_and_limits(self):
        self.assertEqual(live.history_frame(SEED, False), SEED)
        self.assertTrue(live.history_frame(SEED, True)['clientContent']['turnComplete'])
        self.assertFalse(SEED['clientContent']['turnComplete'])
        self.assertEqual(len(live.history_frame({'clientContent': {'turns': PAIR * 8, 'turnComplete': False}},
                                               False)['clientContent']['turns']), 16)
        for changes in ({'turnComplete': True}, {'turns': PAIR[::-1]}, {'turns': PAIR * 9}, {'turns': []},
                        {'turns': [{'role': 'user', 'parts': [{'text': '好' * 4800}]}, PAIR[1]]},
                        {'turns': [{'role': 'user', 'parts': [{'text': 'x', 'inlineData': {}}]}, PAIR[1]]}):
            with self.assertRaises(ValueError):
                live.history_frame({'clientContent': {**SEED['clientContent'], **changes}}, False)
