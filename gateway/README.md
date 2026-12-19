# Orange Live 0.6.0 · 西安网关接入与回滚

**交付范围：待对接的 ASGI 适配层，不是生产网关的替代品。** 截至本次验收，公开 `POST https://api.wnykrlly.cn/orange/session` 返回 `200 text/html`，并非票据。当前没有已授权的服务器工作区，尚未读取生产实现、做备份、分配专用令牌、改路由、重启或验证真实计费。安装 APK 或发布备用 Worker 都不会安装此适配层。网关不提供 `/admin`，也不读取 Workers KV。

## 先在本地验证

从解压目录（含 `gateway/`、`tools/`）运行。适配层本身只依赖 Python 标准库；测试使用 Python 3.13、Starlette 0.49、httpx 0.28、Uvicorn 0.38、aiohttp 3.13 和 websockets 15。在隔离环境安装测试依赖，不改变生产依赖。

```sh
python -m py_compile gateway/orange.py gateway/test_orange.py gateway/test_tcp.py
python -m unittest gateway.test_orange gateway.test_tcp -v
```

单元测试和回环 TCP 测试中的 `/v1beta/live` 是替身；后者只监听 `127.0.0.1` 的随机端口，验证 HTTP 取票、WebSocket 401/101、内部转发、深度模式历史、二进制下行及关闭。测试不会请求 Google。15 分钟上限在测试中以常量断言和缩短的计时器验证，不是 15 分钟线上实测。

## 生产前置条件（任一不满足即停止）

1. 仅从受信任的运维入口检查 `/opt/doulor-stack/gateway/app.py` 的实际入口、认证、日志、异常和 `/v1beta/live` 处理链；检查 `/opt/doulor-stack/router/Caddyfile` 与两个服务的挂载、启动参数、真实网络对端。不要输出环境变量值。确认普通 API 和 Live 的回归用例在变更前就通过，记录版本、状态码、首帧耗时，不保留请求正文或令牌。
2. 当前适配层假定已有 Live 处理器接受内部 ASGI 派发、读取服务端 `key` 查询参数、支持 JSON 文本输入和文本或二进制 JSON 输出。确认它会沿用原认证、Google 转发和出口池，且没有中间件记录查询参数、凭据、帧或错误原文。**若现网契约不同，先按实际处理函数适配并复测，不能盲装。** 不从 Python 再发一条 Google 请求，不让同一次通话进入两条计费路径。
3. 须有经过核准的专用 Gemini Live 令牌，确认所属 ∞ 组免扣费及允许的模型，不能以普通用户令牌代替。不要更改 NewAPI 数据库、用户组、渠道、配额、支付、宝塔、nginx、MySQL 或无关容器。没有专用令牌或无法核对费用时停止。
4. 在服务器的受限备份目录以同一时间戳分别备份网关入口、Caddyfile 和将要修改的启动/环境配置，记录原始权限、校验和与镜像版本。备份须在仓库外并限制访问。准备好恢复命令和变更前的验收记录，才允许写入。

## 配置和挂接

沿用现有网关的服务端环境注入机制。`ORANGE_TICKET_SECRET` 与 `ORANGE_APP_TOKEN` 在服务器上分别用安全随机源生成（各至少 32 字节，编码为 ASCII），`ORANGE_LIVE_TOKEN` 使用上述专用令牌，三者必须不同。只写入受限的服务环境或属主独享的 0600 文件；不要放在命令参数、配置样例、Git、日志或 APK 中。仅通过私密运维渠道交付全权令牌给所有者。手机公众模式不需要它。

- `ORANGE_TRUSTED_PROXY`：真实 Caddy 对端 IP 或最小必要网段。ASGI 的 `scope['client']` 必须是实际 TCP 对端。若 Uvicorn / 中间件提前将它改成用户 IP，先为这条路径安排可信的原始对端传递，不要放宽到所有地址，也不要为此破坏其他服务的代理头行为。
- `ORANGE_ACCESS=on` 才允许签发和使用短期票据，`off` 只允许全权访问。`ASR_HINTS=off` 省略转写语言代码，但保留回复语言提示。
- 将 `orange.py` 放进实际网关可导入的位置，在原应用、路由及中间件完整构造后，仅对原始 ASGI 对象包一层 `Orange(original_app)`。不可让内部目标再次指向包装器、Caddy 或公网。仅拦截 `/orange/session`、`/orange/config`、`/orange/live` 三个精确路径；其他路径及 lifespan 原样委托。
- 只在既有 `api.wnykrlly.cn` 站点将这三个请求置于 SPA 兜底之前，保留 `/orange` 前缀，复用原网关的实际 upstream。Caddy 使用原 Host 并**覆盖** `X-Forwarded-For` 为经验证的真实对端 IP（直连接入时是 `{remote_host}`），不能拼接用户提供的头。若之前还有代理，先验证可信链。避免 `handle_path` 剥离前缀。不要改原 `/v1beta/live` 路由。
- 在实际容器/镜像内执行 `python -m py_compile`（入口及适配层）和 `caddy validate --config <实际挂载的配置路径> --adapter caddyfile`，验证导入与依赖后才可按原运维方式仅重启 `doulor-gateway`、`doulor-router`。不要重建全栈。保留不含密钥的生产差异并与部署版本对应。

## 协议与验收

`POST /orange/session` 返回 JSON，字段为 `model`、`voices`、`access`、`expiresIn`（300 秒），`GET` 同路径 405。签名域为 `orange-live-admission/v1`、HTTPS origin、客户端 IP 和 `v1.<expiry>.<uuid>` 以换行拼接。票据只在同一来源和 IP 的有效期内用于 `/orange/live`。`GET /orange/config` 仅全权 Bearer 可用；无效凭据访问配置或握手为 401。合法凭据未升级为 WebSocket 则返回 426。公开签发与升级按 IP 分别滚动限制 8 次/分钟/进程，超限 429，无法确认配置、可信地址或配额时 503；临时连接 900 秒到期以 1000 结束，全权连接无此计时器。多个进程不共享内存限流。

手机在 `101` 后发普通 setup，网关重建白名单模型、音色、音频格式和语言。可选 `X-Orange-Mode` 为 `deep` 或 `companion`，需要响应确认；可选 `X-Orange-History: 1` 只允许在 `setupComplete` 之后、第一帧新输入之前补一次历史。其余输入仍是 `realtimeInput.audio` / `audioStreamEnd` / `text` 三选一，单帧最大 65536 字节。禁止将手机的授权、查询或 Cookie 传给处理器。日志仅限时间、IP、认证类型、时长、关闭码和初始化状态。

变更前后都需无代理验证 `/api/status` 返回正常 JSON、授权 `/v1/models`、一次普通 chat completion、原 `/v1beta/live` 专用令牌握手和出口池/计费行为。`401` 不能代替授权的模型列表测试。部署后再验证上述 `/orange` 状态码及以下实际通话检查（会发出短测试请求，可能产生费用）：

```sh
python tools/live_smoke.py direct --text
python tools/live_smoke.py direct --mode deep --history
python tools/live_smoke.py direct --mode companion --text
```

只认 JSON 准入、中文 `setupComplete`、`serverContent` 及可解码的 PCM，不能只看 200 或 101。另在手机上验证静音、打断、移动网络切换、超过 15 分钟续连和历史保留。

**回滚：** 任何原服务红线失败时立即停止发布，恢复同一时间戳备份的入口、路由和服务环境（或原镜像），重新编译、校验 Caddy，仅重启这两个服务，再逐项复测原服务。`ORANGE_ACCESS=off` 只能临时关闭公众准入，不能代替回滚。从 0.6.0 第 7 版起，直连不可用时手机会自动尝试 Cloudflare 备用线路，手动切换仅在开发者选项中。本轮未执行西安生产改动，无本轮服务器备份可供恢复。
