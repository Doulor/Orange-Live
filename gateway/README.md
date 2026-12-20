# Orange Live · 西安直连网关

**已上线，Android 默认入口为 `https://api.wnykrlly.cn/orange`。** `https://orangelive.doulor.cn` 是备用 Worker。这里的 [orange_live.py](./orange_live.py) 是运维方从西安同步的线上模块，不是独立 HTTP 服务。入口 `app.py`、代理配置和私有配置留在服务器。本站没有 Worker 管理页，不读取 `CONFIG_KV`。

## 三条路由

| 请求 | 权限与结果 |
| --- | --- |
| `POST /orange/session` | 空请求体；公开准入开启时返回 JSON `model`、`voices`、`access`、`expiresIn`。同路径 GET 为 405。关闭公开准入为 403，缺配置或无法判定来源为 503，超限为 429。 |
| `GET /orange/config` | 仅全权 Bearer，返回 `model`、`voices`。无凭据或使用临时票据为 401。 |
| `GET /orange/live` | WebSocket 升级，地址 `wss://api.wnykrlly.cn/orange/live`。使用票据或全权 Bearer；认证失败为 401，合法身份缺升级头为 426，未知模式为 400，上游握手不可用为 502。101 不等于初始化成功，等待 `setupComplete`。 |

票据格式为 `v1.<过期秒>.<uuid>.<base64 HMAC>`，绑定服务 origin 与客户端 IP。上线策略为签发后 300 秒内可握手；临时会话从升级开始最多 15 分钟，全权连接不受此计时器限制。签发与票据升级分开按 IP 滚动计数，各为每 60 秒 8 次；进程之间不共享计数。HTTP 分流、方法检查由宿主负责。代理必须用可信来源覆盖 `X-Forwarded-For`，模块只读取首项并检查字符格式；不要向公网直接暴露后端端口。

### 初始化与双向转发

- 同时提供 `X-Orange-Voice` 和 `X-Orange-Language` 且符合白名单时，服务端提前发送 setup 并回 `X-Orange-Setup: 1`。未确认则客户端发一次普通 setup。服务端重建生成配置，而不是转发客户端指定的模型、工具或指令。
- `X-Orange-Mode` 缺省为 `standard`，使用当前标准模型；`deep` 选 `gemini-3.8-live-extended-thinking`，`thinkingConfig.thinkingLevel` 为 `MEDIUM`；`companion` 选 `gemini-2.5-flash-native-audio-preview-12-2025`，启用 `generationConfig.enableAffectiveDialog` 和 `setup.proactivity.proactiveAudio`，保留语言指令但不带转写语言代码。非标准模式须核对响应头回显，不静默降级。
- 双向确认 `X-Orange-History: 1` 后，可在 `setupComplete` 后、首个新输入前发一次 `clientContent`，只含最多 8 对交替的纯文字问答。客户端发送 `turnComplete: false`，深度模式由网关重建为 `true`，并设置 `historyConfig.initialHistoryInClientContent`。其余只允许 `realtimeInput.audio`（16 kHz 单声道 PCM16）、`audioStreamEnd`、`text` 三选一。客户端消息上限 65,536 字节。App 按 UTF-16 单元限制文本和历史，网关按 Python 字符数校验，非 BMP 字符的计数方式不同。
- **发往 Google 的帧必须掩码。** 网关在上游眼里是 WebSocket 客户端，提前 setup、普通数据、pong 和 close 都要掩码；发往 App 的服务端帧不掩码。
- **Google 可能用二进制帧装 UTF-8 JSON。** 网关识别后按文本帧转给 App，文本与二进制 JSON 走同一套错误脱敏。非 JSON 二进制数据才原样透传。不能拿二进制帧直接当 PCM。
- 区分上游 close 和下游结束码。若初始化失败，按时间和 `profile` 在受限网关日志关联 `上游关闭` 事件，前两字节为大端关闭码（若存在）；下游 1000 或 1011 不能独立说明模型权限或协议问题。仅对外报告码和脱敏结论，不复制原始关闭负载、请求头、含密钥的 URL、正文、票据或录音。

## 生产配置（只列名称）

同目录的 `orange-live.env` 仅属主可读写（0600），不入库、不入 APK。配置按文件修改时间刷新；既有会话保留原始快照。表中最后一项是宿主进程的可选环境变量，不是文件内字段。

| 名称 | 用途 |
| --- | --- |
| `ORANGE_APP_TOKEN` | 必填，全权认证。此次部署与 Worker 的 `APP_TOKEN` 一致，后续轮换须分别协调，两个配置源不会自动同步。 |
| `ORANGE_TICKET_SECRET` | 必填，独立生成的签票密钥，不与全权令牌混用。 |
| `ORANGE_ACCESS` | 公开签发与票据升级开关，不控制全权连接。 |
| `ORANGE_MODEL` | 标准模式模型。 |
| `ORANGE_VOICES` | 逗号分隔的音色白名单。 |
| `ORANGE_ASR_HINTS` | 转写语言代码开关。 |
| `ORANGE_TICKET_TTL` | 签票有效期（秒）。 |
| `ORANGE_SESSION_CAP_MIN` | 临时连接上限（分钟）。 |
| `ORANGE_RATE_LIMIT_PER_MIN` | 每 IP 的单项分钟限额。 |
| `ORANGE_LIVE_ENV` | 私有配置文件路径覆盖。 |

## 部署方式

1. 在西安机核对当前版本、挂载、入口和变更窗口。按同一时间戳在仓库外备份 `/opt/doulor-stack/gateway/app.py`、`/opt/doulor-stack/router/Caddyfile`，更新既有模块时也要备份旧模块。保留权限，记录校验和；勿用新备份覆盖首次上线备份。
2. 将审核过的模块放在 `/opt/doulor-stack/gateway/orange_live.py`。宿主仅增加导入和 `do_GET` / `do_POST` 的精确分流：调用 `handle_session(handler, log)`、`handle_config(handler, log)` 或 `handle_live(handler, log, official_conn, key_pool)`。保留原有 `_send`、日志、异常处理和其他路由。上游复用既有渠道 687 AQ 密钥池和 GEMINI-LB 出口；按部署方确认不扣用户 Gemini 专属额度，不另开计费路径。
3. 在既有站点、网页兜底前配置 `handle /orange/*` 转到 `127.0.0.1:3071`，保留前缀（不用 `handle_path`），保留升级头并确保来源地址可信。不得覆盖原 `/v1beta/live`。
4. 在实际运行环境验证 `python -m py_compile app.py orange_live.py`，对实际挂载的路由配置执行 `caddy validate --config /opt/doulor-stack/router/Caddyfile --adapter caddyfile`（容器内使用对应挂载路径）。校验通过后仅重启 `doulor-gateway` 和 `doulor-router`。不修改其他服务、数据库或 Worker。
5. 对照下方验收，确认 `/api/status` 为 200、`/live-test` 为 404；同时回归原有业务。仓库同步本身不需要重新部署。

## 验证

从仓库根运行。模块及网关测试仅用 Python 标准库，临时配置与模拟提供方不读取生产密钥。回环测试不代表公网或真机验收。

```sh
python -m py_compile gateway/orange_live.py gateway/test_orange.py gateway/test_tcp.py
python -m unittest gateway.test_orange gateway.test_tcp -v
```

以下是显式联网检查（Python 3.11+、websockets 15），只走西安，消耗公开额度。`--text` 还要求单轮完整、非静音 PCM，不能用一条字幕替代。Android 专项使用真实 Session 和 OkHttp，但运行在电脑上的 Robolectric，不是 Android 设备。

```sh
python tools/live_smoke.py direct --text
python tools/live_smoke.py direct --mode deep
python tools/live_smoke.py direct --mode companion
./gradlew -I tools/route-smoke.gradle -PorangeRoute=direct :app:testDebugUnitTest --offline
```

**2026-12-20 北京时间对账。** 部署方已验证全权配置 200、票据配置 401、无效令牌拒绝、标准票据通话与文字回复。本次独立检查 `GET /orange/session` 405、无凭据配置 401、`/api/status` 200、`/live-test` 404。深度和陪伴各一次，取票分别 143 / 119 ms，WSS 101、提前 setup、模式回显和 `setupComplete` 均成功，含取票分别 4,171 / 1,754 ms。未用备用线路结果替代。另一次标准连接 2,897 ms 完成初始化，连续两轮文字及两轮合成语音均收到有效 PCM 和结束帧。详细数据见[验收记录](../docs/superpowers/plans/2026-12-19-orange-automatic-route.md)。

## 回滚

首次上线备份为 `/opt/doulor-stack/gateway/app.py.bak-20261220-orange` 与 `/opt/doulor-stack/router/Caddyfile.bak-20261220-orange`。若需撤销此次上线，先确认两份备份完整且不会覆盖后续独立改动，保留当前版本，再分别恢复到原目录的 `app.py` 和 `Caddyfile`。复核权限、Python 编译和 Caddy 校验后，仅重启 `doulor-gateway` 与 `doulor-router`。恢复后检查原路由、状态接口和既有 Live 业务。若仅撤销后续模块更新，应使用该次部署的成套备份。关闭公开准入不是回滚；403 也不会触发 App 自动切备用。
