"""Loopback TCP coverage with the production ASGI interface and a fake existing Live route."""
import asyncio
import json
import socket
import unittest
from urllib.parse import parse_qs

import aiohttp
import uvicorn
from starlette.applications import Starlette
from starlette.routing import WebSocketRoute
from starlette.websockets import WebSocketDisconnect

from gateway.orange import Orange
from gateway.test_orange import fixture_env, HELLO, HOST, IP


class TCPTest(unittest.IsolatedAsyncioTestCase):
    async def test_upgrade_denial_internal_dispatch_and_silent_resume(self):
        env = fixture_env()
        seen = []
        finished = asyncio.Event()

        async def live(ws):
            # Check dispatch without logging any query string or authentication data.
            seen.append(parse_qs(ws.scope['query_string'].decode()) == {'key': [env['ORANGE_LIVE_TOKEN']]})
            seen.append('authorization' not in ws.headers and 'cookie' not in ws.headers)
            await ws.accept()
            try:
                while True:
                    msg = await ws.receive_json()
                    seen.append(msg)
                    if 'setup' in msg:
                        await ws.send_json({'setupComplete': {}})
                    elif 'realtimeInput' in msg:
                        await ws.send_bytes(b'{"serverContent":{"turnComplete":true}}')
            except WebSocketDisconnect:
                finished.set()

        app = Orange(Starlette(routes=[WebSocketRoute('/v1beta/live', live)]), env)
        config = uvicorn.Config(app, log_config=None, access_log=False, lifespan='off',
                                proxy_headers=False)
        server = uvicorn.Server(config)
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as listener:
            listener.bind(('127.0.0.1', 0))
            base = f'http://127.0.0.1:{listener.getsockname()[1]}/orange'
            task = asyncio.create_task(server.serve(sockets=[listener]))
            try:
                async with asyncio.timeout(8):
                    while not server.started:
                        if task.done():
                            await task
                            self.fail('Loopback server stopped during startup')
                        await asyncio.sleep(.01)
                    headers = {'Host': HOST, 'X-Forwarded-For': IP}
                    async with aiohttp.ClientSession(headers=headers, trust_env=False) as client:
                        async with client.post(base+'/session') as r:
                            self.assertEqual(r.status, 200)
                            ticket = (await r.json())['access']
                        with self.assertRaises(aiohttp.WSServerHandshakeError) as denied:
                            await client.ws_connect(base+'/live')
                        self.assertEqual(denied.exception.status, 401)
                        self.assertFalse(seen)
                        auth = {'Authorization': 'Bearer '+ticket, 'X-Orange-History': '1', 'X-Orange-Mode': 'deep'}
                        async with client.ws_connect(base+'/live', headers=auth) as ws:
                            await ws.send_json(HELLO)
                            self.assertEqual(await ws.receive_json(), {'setupComplete': {}})
                            await ws.send_json({'clientContent': {'turns': [
                                {'role': 'user', 'parts': [{'text': '你好'}]},
                                {'role': 'model', 'parts': [{'text': '早上好'}]}], 'turnComplete': False}})
                            await ws.send_json({'realtimeInput': {'text': '继续'}})
                            self.assertTrue(json.loads(await ws.receive_bytes())['serverContent']['turnComplete'])
                        await finished.wait()
                    self.assertEqual(seen[:2], [True, True])
                    self.assertTrue(seen[2]['setup']['historyConfig']['initialHistoryInClientContent'])
                    self.assertTrue(seen[3]['clientContent']['turnComplete'])
                    self.assertEqual(seen[4], {'realtimeInput': {'text': '继续'}})
            finally:
                server.should_exit = True
                await asyncio.wait_for(task, 4)
