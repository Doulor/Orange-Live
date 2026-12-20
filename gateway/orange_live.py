#!/usr/bin/env python3
"""Orange Live 直连准入（西安网关 /orange/*，2026-12-20）。

协议逐项对齐 Orange-Live 仓库 worker/index.mjs（备用入口）：
  POST /orange/session  公开准入发票 {model, voices, access, expiresIn}
  GET  /orange/config   仅 APP_TOKEN，{model, voices}
  GET  /orange/live     WebSocket，Bearer 票据或 APP_TOKEN

票据 v1.<过期unix秒>.<uuid>.<base64 HMAC-SHA256>，签名绑定票据 id、
origin 与客户端 IP；票据会话上限 SESSION_CAP_MIN 分钟，APP_TOKEN 不限时。
setup 帧服务端重建（音色/语言白名单、模式模型映射与 Worker 一致），
setup 后只转发三种 realtimeInput；上游 error 帧脱敏。
上游复用网关现有 Live 路径：渠道 687 AQ 密钥池 + GEMINI-LB 出口
（由 app.py 传入 official_conn 与 key_pool 回调），不扣任何用户专属额度。

配置读同目录 orange-live.env（600 权限，不进仓库）：
  ORANGE_APP_TOKEN / ORANGE_TICKET_SECRET 必填，缺失 fail closed 503
  ORANGE_ACCESS=on|off（默认 off）、ORANGE_MODEL、ORANGE_VOICES、
  ORANGE_ASR_HINTS=on|off、ORANGE_TICKET_TTL、ORANGE_SESSION_CAP_MIN、
  ORANGE_RATE_LIMIT_PER_MIN
日志只记元数据，绝不记帧、票据、token、音频与转写。
"""
import base64
import hashlib
import hmac
import json
import os
import random
import re
import select
import threading
import time
import uuid

ENV_FILE = os.environ.get(
    "ORANGE_LIVE_ENV",
    os.path.join(os.path.dirname(os.path.abspath(__file__)),
                 "orange-live.env"))
ORIGIN = "https://api.wnykrlly.cn"
LOCALES = ["zh-CN", "zh-TW", "en-US", "ja-JP", "ko-KR", "es-ES",
           "fr-FR", "de-DE", "pt-BR", "it-IT", "ru-RU"]
PROFILES = ("standard", "deep", "companion")
PROFILE_MODELS = {
    "deep": "gemini-3.8-live-extended-thinking",
    "companion": "gemini-2.5-flash-native-audio-preview-12-2025",
}
MAX_FRAME = 65536

_cfg_cache = {"mtime": 0.0, "cfg": None}
_rate_lock = threading.Lock()
_rate_hits = {}


def config():
    try:
        mtime = os.path.getmtime(ENV_FILE)
    except OSError:
        return None
    if _cfg_cache["cfg"] is not None and _cfg_cache["mtime"] == mtime:
        return _cfg_cache["cfg"]
    raw = {}
    try:
        with open(ENV_FILE, encoding="utf-8") as fh:
            for line in fh:
                line = line.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                k, v = line.split("=", 1)
                raw[k.strip()] = v.strip().strip('"').strip("'")
    except OSError:
        return None
    def _int(name, default, lo, hi):
        try:
            return min(hi, max(lo, int(raw.get(name, default))))
        except (TypeError, ValueError):
            return default
    voices = []
    for v in (raw.get("ORANGE_VOICES")
              or "Kore,Puck,Aoede,Charon,Fenrir,Zephyr").split(","):
        v = v.strip()
        if v and v not in voices:
            voices.append(v)
    cfg = {
        "app_token": raw.get("ORANGE_APP_TOKEN") or "",
        "ticket_secret": raw.get("ORANGE_TICKET_SECRET") or "",
        "access": (raw.get("ORANGE_ACCESS") or "off").lower(),
        "model": (raw.get("ORANGE_MODEL") or "gemini-4-live")
                 .removeprefix("models/"),
        "voices": voices,
        "asr_hints": (raw.get("ORANGE_ASR_HINTS") or "on").lower(),
        "ticket_ttl": _int("ORANGE_TICKET_TTL", 300, 60, 900),
        "session_cap_min": _int("ORANGE_SESSION_CAP_MIN", 15, 1, 120),
        "rate_limit": _int("ORANGE_RATE_LIMIT_PER_MIN", 8, 1, 120),
    }
    if not cfg["app_token"] or not cfg["ticket_secret"] or not voices:
        return None
    _cfg_cache.update(mtime=mtime, cfg=cfg)
    return cfg


def client_ip(handler):
    xff = handler.headers.get("X-Forwarded-For") or ""
    first = xff.split(",")[0].strip()
    if first and re.fullmatch(r"[0-9a-fA-F.:]{3,45}", first):
        return first
    return None


def rate_limited(scope, ip, limit):
    now = time.time()
    key = (scope, ip)
    with _rate_lock:
        hits = [t for t in _rate_hits.get(key, []) if t > now - 60]
        if len(hits) >= limit:
            _rate_hits[key] = hits
            return True
        hits.append(now)
        _rate_hits[key] = hits
        if len(_rate_hits) > 20000:
            for k in [k for k, v in _rate_hits.items()
                      if not v or v[-1] <= now - 60]:
                _rate_hits.pop(k, None)
    return False


def _sign(secret, ticket_id, ip):
    msg = "\n".join(["orange-live-admission/v1", ORIGIN, ip or "",
                     ticket_id]).encode()
    mac = hmac.new(secret.encode(), msg, hashlib.sha256).digest()
    return base64.b64encode(mac).decode()


def issue_ticket(cfg, ip):
    ticket_id = "v1.%d.%s" % (int(time.time()) + cfg["ticket_ttl"],
                              uuid.uuid4())
    return ticket_id + "." + _sign(cfg["ticket_secret"], ticket_id, ip)


_TICKET_RE = re.compile(
    r"^(v1\.(\d{10})\.[0-9a-f-]{36})\.([A-Za-z0-9+/]{43}=)$")


def ticket_ok(cfg, token, ip):
    m = _TICKET_RE.match(token or "")
    if not m:
        return False
    now = int(time.time())
    if int(m.group(2)) <= now or int(m.group(2)) > now + 900:
        return False
    return hmac.compare_digest(
        _sign(cfg["ticket_secret"], m.group(1), ip), m.group(3))


def bearer(handler):
    auth = handler.headers.get("Authorization") or ""
    return auth[7:] if auth.startswith("Bearer ") else ""


def public_config(cfg):
    return {"model": cfg["model"], "voices": cfg["voices"]}


def forward(msg, cfg, profile, history, configured):
    """与 worker/index.mjs forward() 语义一致；非法抛 ValueError。"""
    if not isinstance(msg, dict) or len(msg) != 1:
        raise ValueError("one operation per frame")
    if not configured:
        setup = msg.get("setup") or {}
        try:
            voice = (setup["generationConfig"]["speechConfig"]
                     ["voiceConfig"]["prebuiltVoiceConfig"]["voiceName"])
        except (KeyError, TypeError):
            raise ValueError("voice")
        if voice not in cfg["voices"]:
            raise ValueError("voice")
        hints = (setup.get("inputAudioTranscription") or {}).get(
            "languageCodes")
        if hints is not None and not (
                isinstance(hints, list) and len(hints) == 1
                and hints[0] in LOCALES):
            raise ValueError("language")
        locale = hints[0] if hints else None
        if profile not in PROFILES:
            raise ValueError("profile")
        model = PROFILE_MODELS.get(profile, cfg["model"])
        gen = {"responseModalities": ["AUDIO"],
               "speechConfig": {"voiceConfig": {
                   "prebuiltVoiceConfig": {"voiceName": voice}}}}
        if profile == "deep":
            gen["thinkingConfig"] = {"thinkingLevel": "MEDIUM"}
        if profile == "companion":
            gen["enableAffectiveDialog"] = True
        out = {"model": "models/" + model, "generationConfig": gen}
        if profile == "companion":
            out["proactivity"] = {"proactiveAudio": True}
        if profile == "deep" and history:
            out["historyConfig"] = {"initialHistoryInClientContent": True}
        if locale:
            out["systemInstruction"] = {"parts": [{"text":
                "The user's preferred spoken and written language is %s. "
                "Respond in this language unless the user asks otherwise. "
                "Keep proper nouns and intentional code-switching intact."
                % locale}]}
        out["inputAudioTranscription"] = (
            {"languageCodes": [locale]}
            if locale and profile != "companion"
            and cfg["asr_hints"] != "off" else {})
        out["outputAudioTranscription"] = {}
        return {"setup": out}
    inp = msg.get("realtimeInput")
    if not isinstance(inp, dict) or len(inp) != 1:
        raise ValueError("input")
    if inp.get("audioStreamEnd") is True:
        return {"realtimeInput": {"audioStreamEnd": True}}
    text = inp.get("text")
    if isinstance(text, str) and text.strip() and len(text) <= 8000:
        return {"realtimeInput": {"text": text}}
    audio = inp.get("audio") or {}
    data = audio.get("data")
    if (audio.get("mimeType") == "audio/pcm;rate=16000"
            and isinstance(data, str) and len(data) <= 48000
            and re.fullmatch(r"[A-Za-z0-9+/]+={0,2}", data)):
        return {"realtimeInput": {"audio": {
            "mimeType": audio["mimeType"], "data": data}}}
    raise ValueError("unsupported input")


def history_frame(msg, deep):
    """与 worker historyFrame() 一致：重连首帧种子历史。"""
    if not isinstance(msg, dict) or len(msg) != 1:
        raise ValueError("history")
    inp = msg.get("clientContent") or {}
    turns = inp.get("turns")
    if (inp.get("turnComplete") is not False or len(inp) != 2
            or not isinstance(turns, list) or not turns
            or len(turns) > 16 or len(turns) % 2):
        raise ValueError("history")
    remaining = 4800
    clean = []
    for i, turn in enumerate(turns):
        if not isinstance(turn, dict) or set(turn) != {"role", "parts"}:
            raise ValueError("turn")
        parts = turn["parts"]
        if (turn["role"] != ("model" if i % 2 else "user")
                or not isinstance(parts, list) or len(parts) != 1
                or not isinstance(parts[0], dict)
                or set(parts[0]) != {"text"}):
            raise ValueError("turn")
        text = parts[0]["text"]
        if not isinstance(text, str) or not text.strip():
            raise ValueError("turn")
        remaining -= len(text)
        if remaining < 0:
            raise ValueError("turn")
        clean.append({"role": turn["role"], "parts": [{"text": text}]})
    return {"clientContent": {"turns": clean, "turnComplete": bool(deep)}}


def safe_reply(raw):
    try:
        msg = json.loads(raw)
    except Exception:
        return raw
    if isinstance(msg, dict) and msg.get("error"):
        return json.dumps(
            {"error": {"message": "Upstream rejected the request"}})
    return raw


# ---------- WebSocket 帧编解码 ----------
def ws_encode(opcode, payload, mask=False):
    """mask=True 用于发往上游（网关在上游眼里是 WS 客户端，必须掩码）。"""
    if isinstance(payload, str):
        payload = payload.encode()
    head = bytes([0x80 | opcode])
    n = len(payload)
    mask_bit = 0x80 if mask else 0
    if n < 126:
        head += bytes([mask_bit | n])
    elif n < 65536:
        head += bytes([mask_bit | 126]) + n.to_bytes(2, "big")
    else:
        head += bytes([mask_bit | 127]) + n.to_bytes(8, "big")
    if mask:
        key = os.urandom(4)
        payload = bytes(b ^ key[i % 4] for i, b in enumerate(payload))
        return head + key + payload
    return head + payload


class WSReader:
    """增量帧解析：处理分片、掩码；消息上限 MAX_FRAME（客户端）。"""

    def __init__(self, sock, rest=b"", max_message=MAX_FRAME):
        self.sock = sock
        self.buf = bytearray(rest)
        self.max_message = max_message
        self.frag_op = None
        self.frag = bytearray()

    def _fill(self, n):
        while len(self.buf) < n:
            chunk = self.sock.recv(65536)
            if not chunk:
                return False
            self.buf += chunk
        return True

    def read_message(self):
        """返回 (opcode, payload)；控制帧原样返回；EOF 返回 None。
        消息超限抛 OverflowError，协议错误抛 ValueError。"""
        while True:
            if not self._fill(2):
                return None
            b0, b1 = self.buf[0], self.buf[1]
            fin, opcode = bool(b0 & 0x80), b0 & 0x0F
            masked, length = bool(b1 & 0x80), b1 & 0x7F
            pos = 2
            if length == 126:
                if not self._fill(pos + 2):
                    return None
                length = int.from_bytes(self.buf[pos:pos + 2], "big")
                pos += 2
            elif length == 127:
                if not self._fill(pos + 8):
                    return None
                length = int.from_bytes(self.buf[pos:pos + 8], "big")
                pos += 8
            if length > self.max_message:
                raise OverflowError("frame too large")
            mask = b""
            if masked:
                if not self._fill(pos + 4):
                    return None
                mask = bytes(self.buf[pos:pos + 4])
                pos += 4
            if not self._fill(pos + length):
                return None
            payload = bytes(self.buf[pos:pos + length])
            del self.buf[:pos + length]
            if masked:
                payload = bytes(b ^ mask[i % 4]
                                for i, b in enumerate(payload))
            if opcode >= 0x8:  # close/ping/pong
                return opcode, payload
            if opcode == 0x0:
                if self.frag_op is None:
                    raise ValueError("unexpected continuation")
                self.frag += payload
                if len(self.frag) > self.max_message:
                    raise OverflowError("message too large")
                if fin:
                    op, data = self.frag_op, bytes(self.frag)
                    self.frag_op, self.frag = None, bytearray()
                    return op, data
                continue
            if opcode in (0x1, 0x2):
                if fin:
                    return opcode, payload
                self.frag_op, self.frag = opcode, bytearray(payload)
                continue
            raise ValueError("bad opcode")


# ---------- HTTP 端点 ----------
def handle_session(handler, log):
    cfg = config()
    if cfg is None:
        return handler._send(503, {"error": "Not configured"})
    if cfg["access"] != "on":
        return handler._send(403, {"error": "Access disabled"})
    ip = client_ip(handler)
    if ip is None:
        return handler._send(503, {"error": "无法确认来源地址"})
    if rate_limited("issue", ip, cfg["rate_limit"]):
        return handler._send(429, {"error": "操作太频繁，请稍后再试"})
    body = public_config(cfg)
    body["access"] = issue_ticket(cfg, ip)
    body["expiresIn"] = cfg["ticket_ttl"]
    return handler._send(200, body)


def handle_config(handler, log):
    cfg = config()
    if cfg is None:
        return handler._send(503, {"error": "Not configured"})
    if not hmac.compare_digest(bearer(handler), cfg["app_token"]):
        return handler._send(401, {"error": "Unauthorized"})
    return handler._send(200, public_config(cfg))


def _upstream_connect(official_conn, key_pool, ws_key, log):
    """经 GEMINI-LB 出口连 Google BidiGenerateContent，换 key/出口重试。
    返回 (sock, rest_bytes) 或 None。"""
    keys = key_pool() or []
    if not keys:
        log("orange live 渠道密钥池为空")
        return None
    for _ in range(3):
        aq_key = random.choice(keys)
        conn = None
        try:
            conn = official_conn()
            sock = conn.sock
            sock.settimeout(30)
            req = (
                "GET /ws/google.ai.generativelanguage.v1beta."
                "GenerativeService.BidiGenerateContent?key=%s HTTP/1.1\r\n"
                "Host: generativelanguage.googleapis.com\r\n"
                "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                "Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n"
                "x-goog-api-key: %s\r\n\r\n" % (aq_key, ws_key, aq_key))
            sock.sendall(req.encode())
            buf = b""
            while b"\r\n\r\n" not in buf and len(buf) < 65536:
                chunk = sock.recv(4096)
                if not chunk:
                    break
                buf += chunk
            head, _, rest = buf.partition(b"\r\n\r\n")
            status = head.split(b"\r\n", 1)[0].decode("latin1", "replace")
            if " 101" not in status:
                log("orange live 上游握手失败 %s，换 key/出口重试" % status)
                sock.close()
                continue
            return sock, rest
        except Exception as e:
            log("orange live 上游连接失败 %r，换出口重试" % e)
            try:
                if conn is not None and conn.sock:
                    conn.sock.close()
            except Exception:
                pass
    return None


def handle_live(handler, log, official_conn, key_pool):
    cfg = config()
    if cfg is None:
        return handler._send(503, {"error": "Not configured"})
    token = bearer(handler)
    full = bool(token) and hmac.compare_digest(token, cfg["app_token"])
    ip = client_ip(handler)
    temporary = not full
    if temporary:
        if cfg["access"] != "on" or ip is None \
                or not ticket_ok(cfg, token, ip):
            return handler._send(401, {"error": "Unauthorized"})
        if rate_limited("live", ip, cfg["rate_limit"]):
            return handler._send(429, {"error": "操作太频繁，请稍后再试"})
    profile = handler.headers.get("X-Orange-Mode") or "standard"
    if profile not in PROFILES:
        return handler._send(400, {"error": "Unsupported mode"})
    history = handler.headers.get("X-Orange-History") == "1" and (
        profile != "standard" or cfg["model"] == "gemini-4-live")
    ws_key = handler.headers.get("Sec-WebSocket-Key") or ""
    if not ws_key or "websocket" not in (
            handler.headers.get("Upgrade") or "").lower():
        return handler._send(426, {"error": "WebSocket required"})

    upstream = _upstream_connect(official_conn, key_pool, ws_key, log)
    if upstream is None:
        return handler._send(502, {"error": "Provider unavailable"})
    sock, rest = upstream
    client = handler.connection
    accept = base64.b64encode(hashlib.sha1(
        (ws_key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()
    ).digest()).decode()

    # 提前 setup（与 Worker earlySetup 一致）：头里带音色/语言就先发
    initial = None
    voice = handler.headers.get("X-Orange-Voice")
    locale = handler.headers.get("X-Orange-Language")
    if voice and locale:
        try:
            initial = forward({"setup": {
                "generationConfig": {"speechConfig": {"voiceConfig": {
                    "prebuiltVoiceConfig": {"voiceName": voice}}}},
                "inputAudioTranscription": {"languageCodes": [locale]}}},
                cfg, profile, history, False)
        except ValueError:
            initial = None
    resp = ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"
            "Connection: Upgrade\r\nSec-WebSocket-Accept: %s\r\n" % accept)
    if initial:
        resp += "X-Orange-Setup: 1\r\n"
    if profile != "standard":
        resp += "X-Orange-Mode: %s\r\n" % profile
    if history:
        resp += "X-Orange-History: 1\r\n"
    resp += "\r\n"
    started = time.time()
    close_code = 1000
    configured = False
    ready = False
    first_input = True
    try:
        client.settimeout(30)
        client.sendall(resp.encode())
        if initial:
            sock.sendall(ws_encode(0x1, json.dumps(initial), mask=True))
            configured = True
        log("orange live 会话开始 %s profile=%s" % (
            "全权" if full else "票据", profile))
        client.settimeout(None)
        sock.settimeout(None)
        creader = WSReader(client)
        ureader = WSReader(sock, rest, max_message=1 << 20)
        deadline = (started + cfg["session_cap_min"] * 60
                    if temporary else None)
        while True:
            wait = 60.0
            if deadline is not None:
                wait = min(wait, deadline - time.time())
                if wait <= 0:
                    close_code = 1000
                    break
            # 已缓冲的帧先处理，避免 select 看不见 buf 里的数据
            pending = []
            if creader.buf:
                pending.append(client)
            if ureader.buf:
                pending.append(sock)
            if pending:
                readable = pending
            else:
                readable, _, _ = select.select([client, sock], [], [],
                                               wait)
                if not readable:
                    if deadline is not None and time.time() >= deadline:
                        close_code = 1000
                        break
                    continue
            done = False
            for src in readable:
                if src is client:
                    try:
                        item = creader.read_message()
                    except OverflowError:
                        close_code = 1009
                        done = True
                        break
                    except (ValueError, OSError):
                        close_code = 1008
                        done = True
                        break
                    if item is None:
                        done = True
                        break
                    opcode, payload = item
                    if opcode == 0x8:
                        done = True
                        break
                    if opcode == 0x9:
                        client.sendall(ws_encode(0xA, payload))
                        continue
                    if opcode != 0x1:
                        close_code = 1008
                        done = True
                        break
                    try:
                        msg = json.loads(payload.decode("utf-8"))
                        seed = (history and configured and ready
                                and first_input
                                and isinstance(msg, dict)
                                and "clientContent" in msg)
                        frame = (history_frame(msg, profile == "deep")
                                 if seed else forward(
                                     msg, cfg, profile, history,
                                     configured))
                    except Exception:
                        close_code = 1008
                        done = True
                        break
                    if configured:
                        first_input = False
                    sock.sendall(ws_encode(0x1, json.dumps(frame), mask=True))
                    configured = True
                else:
                    try:
                        item = ureader.read_message()
                    except Exception:
                        close_code = 1011
                        done = True
                        break
                    if item is None:
                        close_code = 1011
                        done = True
                        break
                    opcode, payload = item
                    if opcode == 0x8:
                        log("orange live 上游关闭 payload=%r" % payload[:120])
                        done = True
                        break
                    if opcode == 0x9:
                        sock.sendall(ws_encode(0xA, payload, mask=True))
                        continue
                    if opcode == 0x1:
                        text = safe_reply(payload.decode(
                            "utf-8", "replace"))
                        if '"setupComplete"' in text \
                                or '"setup_complete"' in text:
                            ready = True
                        client.sendall(ws_encode(0x1, text))
                    elif opcode == 0x2:
                        # Google 下行是二进制帧装 JSON；能解成文本就按
                        # 文本帧转发（与 Worker safeReply 行为一致），
                        # 否则原样透传二进制。
                        try:
                            text = payload.decode("utf-8")
                            json.loads(text)
                        except Exception:
                            client.sendall(ws_encode(0x2, payload))
                        else:
                            text = safe_reply(text)
                            if '"setupComplete"' in text \
                                    or '"setup_complete"' in text:
                                ready = True
                            client.sendall(ws_encode(0x1, text))
            if done:
                break
    except Exception as e:
        close_code = 1011
        log("orange live 会话异常 %r" % e)
    finally:
        log("orange live 会话结束 时长 %.0fs 关闭码 %d" % (
            time.time() - started, close_code))
        handler.close_connection = True
        for sk, mk in ((client, False), (sock, True)):
            try:
                sk.sendall(ws_encode(
                    0x8, close_code.to_bytes(2, "big"), mask=mk))
            except Exception:
                pass
            try:
                sk.close()
            except Exception:
                pass
