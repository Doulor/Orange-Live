"""Exercise the deployed Live handler over two loopback TCP connections, without Google."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import base64
import json
import secrets
import socket
from types import SimpleNamespace
from unittest.mock import patch

from gateway import orange_live as live
from gateway.test_orange import GatewayCase, Handler, HELLO, SEED


def pair():
    with socket.create_server(('127.0.0.1', 0)) as listener:
        client = socket.create_connection(listener.getsockname(), timeout=4)
        peer, _ = listener.accept()
    peer.settimeout(4)
    return client, peer


def headers(sock):
    data = bytearray()
    while not data.endswith(b'\r\n\r\n'):
        b = sock.recv(1)
        if not b or len(data) >= 16384:
            raise ValueError('incomplete handshake')
        data.extend(b)
    return bytes(data)


def read_frame(sock, masked):
    # Independent wire reader: using WSReader here would hide a missing mask bit.
    def take(n):
        buf = bytearray()
        while len(buf) < n:
            chunk = sock.recv(n - len(buf))
            if not chunk:
                raise EOFError('incomplete WebSocket frame')
            buf.extend(chunk)
        return bytes(buf)
    first, second = take(2)
    if not first & 128 or bool(second & 128) != masked:
        raise AssertionError('unexpected FIN or mask bit')
    n = second & 127
    if n >= 126:
        n = int.from_bytes(take(2 if n == 126 else 8), 'big')
    if n > 1 << 20:
        raise ValueError('unexpected frame size')
    mask = take(4) if masked else bytes(4)
    payload = bytes(b ^ mask[i % 4] for i, b in enumerate(take(n)))
    return first & 15, payload


def send_json(sock, obj, upstream=False):
    # Google sends UTF-8 JSON in binary frames, the phone uses masked text.
    sock.sendall(live.ws_encode(2 if upstream else 1, json.dumps(obj), mask=not upstream))


class TCPTest(GatewayCase):
    @contextmanager
    def bridge(self, *, full=False, initial=b'', **options):
        token = self.cfg['app_token'] if full else self.ticket()
        provider_key = secrets.token_urlsafe(30)
        ws_key = base64.b64encode(secrets.token_bytes(16)).decode()
        handler = Handler(token, Upgrade='websocket', **{'Sec-WebSocket-Key': ws_key, **options})
        with ThreadPoolExecutor(max_workers=1) as pool:
            phone, downstream = pair()
            provider, upstream = pair()
            handler.connection = downstream
            future = pool.submit(live.handle_live, handler, self.logs.append,
                                 lambda: SimpleNamespace(sock=upstream), lambda: [provider_key])
            try:
                request = headers(provider)
                self.assertTrue(request.startswith(b'GET /ws/google.ai.generativelanguage.v1beta.'))
                self.assertTrue(b'x-goog-api-key: ' + provider_key.encode() in request)
                self.assertFalse(token.encode() in request or b'Authorization:' in request)
                provider.sendall(b'HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n\r\n' + initial)
                response = headers(phone)
                self.assertTrue(response.startswith(b'HTTP/1.1 101 '))
                yield phone, provider, response
            finally:
                for sock in (phone, provider):
                    sock.close()
                try:
                    future.result(timeout=5)
                finally:
                    downstream.close()
                    upstream.close()
            self.assertTrue(handler.close_connection)
            for private in (token, provider_key, self.cfg['ticket_secret']):
                self.assertFalse(any(private in line for line in self.logs))

    def receive(self, sock, provider=False):
        opcode, payload = read_frame(sock, provider)
        self.assertEqual(opcode, 1)
        return json.loads(payload)

    def test_early_setup_binary_json_ping_redaction_and_close(self):
        ready = {'setupComplete': {}}
        with self.bridge(initial=live.ws_encode(2, json.dumps(ready)), **{
                'X-Orange-Voice': 'Kore', 'X-Orange-Language': 'zh-CN',
                'X-Orange-Mode': 'companion'}) as (phone, provider, response):
            self.assertIn(b'X-Orange-Setup: 1', response)
            self.assertIn(b'X-Orange-Mode: companion', response)
            setup = self.receive(provider, True)['setup']
            self.assertTrue(setup['generationConfig']['enableAffectiveDialog'])
            self.assertEqual(self.receive(phone), ready)
            for sock, masked in ((phone, False), (provider, True)):
                sock.sendall(live.ws_encode(9, b'ping', mask=not masked))
                self.assertEqual(read_frame(sock, masked), (10, b'ping'))
            # The same sanitization must apply to either wire representation.
            for op in (1, 2):
                provider.sendall(live.ws_encode(op, json.dumps({'error': {'message': self.cfg['ticket_secret']}})))
                self.assertEqual(self.receive(phone), {'error': {'message': 'Upstream rejected the request'}})
            provider.sendall(live.ws_encode(2, b'\xff\x00'))
            self.assertEqual(read_frame(phone, False), (2, b'\xff\x00'))
            phone.sendall(live.ws_encode(8, b'\x03\xe8', mask=True))
            self.assertEqual(read_frame(provider, True), (8, b'\x03\xe8'))
            self.assertEqual(read_frame(phone, False), (8, b'\x03\xe8'))

    def test_explicit_setup_binary_ready_and_once_only_seed(self):
        for mode in ('deep', 'standard'):
            with self.subTest(mode=mode), self.bridge(**{
                    'X-Orange-History': '1', 'X-Orange-Mode': mode}) as (phone, provider, response):
                self.assertNotIn(b'X-Orange-Setup', response)
                self.assertIn(b'X-Orange-History: 1', response)
                send_json(phone, HELLO)
                setup = self.receive(provider, True)['setup']
                self.assertEqual('historyConfig' in setup, mode == 'deep')
                send_json(provider, {'setupComplete': {}}, True)
                self.assertEqual(self.receive(phone), {'setupComplete': {}})
                send_json(phone, SEED)
                seed = self.receive(provider, True)['clientContent']
                self.assertEqual(seed['turns'], SEED['clientContent']['turns'])
                self.assertIs(seed['turnComplete'], mode == 'deep')
                msg = {'realtimeInput': {'text': '继续'}}
                send_json(phone, msg)
                self.assertEqual(self.receive(provider, True), msg)
                reply = {'serverContent': {'turnComplete': True}}
                send_json(provider, reply, True)
                self.assertEqual(self.receive(phone), reply)
                send_json(phone, SEED)
                self.assertEqual(read_frame(phone, False), (8, (1008).to_bytes(2, 'big')))

    def test_oversize_rejected_before_body(self):
        # The reader must reject the 64-bit size before waiting for a mask or
        # payload. Sending the body can leave unread bytes and cause a TCP reset.
        with self.bridge() as (phone, _, _):
            phone.sendall(b'\x81\xff' + (65537).to_bytes(8, 'big'))
            self.assertEqual(read_frame(phone, False), (8, (1009).to_bytes(2, 'big')))

    def test_rejected_frames(self):
        for op, payload, code in ((1, b'{}', 1008), (2, b'{}', 1008),
                                  (1, json.dumps(SEED), 1008),
                                  (1, '{"realtimeInput":{"text":"before"}}', 1008)):
            with self.subTest(op=op, size=len(payload)), self.bridge() as (phone, _, response):
                phone.sendall(live.ws_encode(op, payload, mask=True))
                self.assertEqual(read_frame(phone, False), (8, code.to_bytes(2, 'big')))

    def test_client_fragment_and_interleaved_ping(self):
        with self.bridge() as (phone, provider, _):
            raw = json.dumps(HELLO).encode()
            first = live.ws_encode(1, raw[:31], mask=True)
            phone.sendall(b'\x01' + first[1:] + live.ws_encode(9, b'p', mask=True)
                          + live.ws_encode(0, raw[31:], mask=True))
            self.assertEqual(read_frame(phone, False), (10, b'p'))
            self.assertIn('setup', self.receive(provider, True))

    def test_ticket_expiry_timer_excludes_full_access(self):
        self.assertEqual(self.cfg['session_cap_min'], 15)
        real_select = live.select.select
        for full in (False, True):
            now = 1800000000

            def advance_idle(readers, writers, errors, timeout):
                nonlocal now
                # Simulate idle select timeouts on the gateway thread. Never race a
                # client write against a socket closing with unread data on Windows.
                if now < 1800000900:
                    now += timeout
                    return [], [], []
                return real_select(readers, writers, errors, timeout)

            with self.subTest(full=full), \
                    patch.object(live, 'time', SimpleNamespace(time=lambda: now)), \
                    patch.object(live, 'select', SimpleNamespace(select=advance_idle)):
                with self.bridge(full=full, **{'X-Orange-Voice': 'Kore',
                                               'X-Orange-Language': 'zh-CN'}) as (phone, provider, _):
                    self.receive(provider, True)
                    if full:
                        phone.sendall(live.ws_encode(9, b'after', mask=True))
                        self.assertEqual(read_frame(phone, False), (10, b'after'))
                    else:
                        self.assertEqual(read_frame(phone, False), (8, b'\x03\xe8'))
                    self.assertEqual(now, 1800000900)
