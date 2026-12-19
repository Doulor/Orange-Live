# Orange Live · Android 0.6.0 / 直连适配层 / 备用 Worker

**安装后直接发消息或开始语音，无需选线路、配对或填写令牌。** 默认使用 Gemini 4 Live。每次新建公开连接先尝试西安 `https://api.wnykrlly.cn/orange`，若取票返回网页、服务不可用或握手超时，自动尝试 `https://orangelive.doulor.cn`。西安本轮仍返回 HTML；已用 Android 客户端代码验证自动转到备用 Worker 并收到回复。

## 安装与升级

- 原生 Kotlin + Jetpack Compose，包名 `live.orange`，versionCode 7，Android 8.0（API 26）以上，支持 arm64-v8a、armeabi-v7a、x86_64。`Orange-Live-0.6.0-build7-debug.apk` 为调试签名侧载包，内含中英字幕模型。直接覆盖安装同签名旧版，不要卸载或清数据。启动不自动开麦。
- 从 0.5 或 0.6.0 第 6 版升级时，旧的公开 Worker 默认值自动迁移为直连优先，不再询问。原来的自定义地址及私有配对保留。桌面和「关于」页使用管理网页的橙色圆球，支持自适应和单色主题图标。自定义地址仅接受 HTTPS 根地址或 `/orange` 前缀，不带用户信息、查询或片段。各站点独立保存加密凭据。
- 「语音与音色 → 语音模型」中切换，下次新连接生效。标准为 `gemini-4-live`，不带情感对话和思考开关；深度为 `gemini-3.8-live-extended-thinking`，使用 `MEDIUM` 推理，可能较慢。两者都在备用域名收到过 PCM 及正确的合成历史回答，不能保证每次握手都赶得上手机时限。
- 陪伴模式使用 `gemini-2.5-flash-native-audio-preview-12-2025`，只在此模式启用情感对话和主动音频，保留语言指令，省略转写语言代码。**本轮未通过线上验收**：曾在 101 后、`setupComplete` 前收到 1011。常规握手、提前握手和去除语言提示三种对照都在初始化完成前断开。1011 由转发层统一返回，不能据此断定是权限、网络或参数问题。[官方停用表](https://ai.google.dev/gemini-api/docs/deprecations)列出的日期为 2027-03-31。失败时请切回标准，不会静默改用其他模型。模型参考：[Live 指南](https://ai.google.dev/gemini-api/docs/live-guide)、[深度模式](https://ai.google.dev/gemini-api/docs/models/gemini-3.8-live-extended-thinking)、[2.5 原生音频](https://ai.google.dev/gemini-api/docs/models/gemini-2.5-flash-native-audio-preview-12-2025)。

## 在手机上使用

1. **点输入栏右侧声波键或右上角全屏键**，授予麦克风权限后直接说话。语音以 PCM 传入 Live，停顿由上游判断，不必按发送或确认。AI 返回音频，下一轮继续用同一条连接。说话时可以插话，收到上游中断事件后会停止旧回复的播放。
2. **字幕不是待发送的消息**。开启「双向实时转写」后，中英文可先显示本机流式字幕，再由 Live 转写校正；其他语言使用 Live 返回的转写。字幕会逐字显示，也可能修正、延迟或缺失。关字幕、字幕引擎失败或本地检测到停顿，都不会把声音改成文字消息。只有手动发送的键盘消息走文字通道。未发草稿保留。
3. **通话控制**：普通语音时点右上角放大，全屏左上角下箭头或系统返回键收起，切换画面不重连。全屏只显示当前说话人的字幕。全屏右上角的麦克风键静音或恢复，红色电话键挂断。长按小橙时全屏背景不缩放。自动续连失败后释放麦克风、留在全屏页，可手动重连；不会重发上一句音频。打开侧栏或设置、切到后台会结束通话。无法撤回已经发送的声音。
4. **音色**：点当前音色进入「语音与音色」。点名称选用并播放，点右侧播放键只试听，不改当前选择；再点停止。切换样音、离开页面或应用暂停会释放播放器。Kore、Puck、Aoede、Charon、Fenrir、Zephyr 使用本地的普通话参考样音，不调用 AI，不另开麦克风。自定义音色没有匹配样音时仅提供选择。
5. **语言**：中间偏左的一条短横线对准选中行，滑动切换时有齿轮声和触感，松手吸附；也可搜索或点击。提供英语、简繁中文、日语、韩语、西班牙语、法语、德语、葡萄牙语、意大利语、俄语共 11 项。点阵地图按官方语言或使用占比至少 20% 着色。
6. **小橙**：默认鲜橙色。轻点单次震动，连点从当前角度继续转；按住约 180 ms 或拖动启动持续触感，松手、取消、离开页面即停。若出现系统触感关闭的提示，点「系统声音与振动设置」并自行开启触摸振动，返回后提示会刷新。应用不代替用户修改系统设置；设备和省电策略也可能影响实际震感。「声音与触感」可分别开关音效和触感；「外观」提供六种颜色、系统/日间/夜间、纯净/透镜、减弱动态和省电绘制。
7. **历史会话**：左侧边缘右滑或点菜单打开侧栏。侧栏的新建按钮或「＋ → 新对话」保留当前会话并另起一段。点历史标题恢复消息和草稿，不会自动联网。搜索定位当前会话最近 50 条匹配消息。点堆叠气泡展开，长按可删除该组。「隐私与数据 → 清空对话」只清空当前会话和草稿。
8. **开发者选项**：设置 → 关于 Orange Live → 连点版本号七次。只有这里能手动固定 Cloudflare 备用线路、更改 HTTPS 地址、选择本地预览或为私有服务配对。选直连并在未配对时保存可恢复自动选线。不转发旧站凭证。本地预览不请求 AI，没有在线回答；若只看到「本地预览」，点标题下的 × 退出。项目：[Doulor/Orange-Live](https://github.com/Doulor/Orange-Live)。

## 连接与数据边界

| 服务 | 取票（空 POST） | 配置（全权 GET） | 通话（WSS） |
| --- | --- | --- | --- |
| 西安直连 | `/orange/session` | `/orange/config` | `/orange/live` |
| 备用 Worker | `/session` | `/config` | `/live` |

- 协议字段为 `model`、`voices`、`access` 和 `expiresIn`，全权配置只返回前两项。匿名票据绑定来源和 IP，默认 300 秒内可握手，提前 20 秒停止复用，只存在内存。首次握手被拒绝时可刷新一次；过期不等于已建立的通话要在 5 分钟时中断。
- `X-Orange-Voice` / `X-Orange-Language` 可协商提前初始化，101 未确认 `X-Orange-Setup: 1` 时由手机发送一次 setup。可选模式通过 `X-Orange-Mode` 协商，服务端重建模型、白名单音色和语言，客户端不能指定任意上游。只有 `setupComplete` 才算已连接。
- 开麦和建连并行。直连和自定义地址单次等待最多 8 秒，备用 Worker 最多 20 秒。公开直连在初始化完成前遇到无效的取票响应、超时或网络故障时，最多切一次备用线路。401、403、429 不触发换站，私有配对和自定义服务不自动切换。每条线路独立校验票据和历史来源，不跨站重发已提交的消息。请求时限包含准入和初始化，运维脚本超时较宽，脚本成功不保证手机成功。默认选线期间开头最多 28 秒 PCM 仅在内存排队，握手前静音或挂断会丢弃缓存。收到 `setupComplete` 后按序发送，每批最多 200 ms；随后 `realtimeInput.audio` 为 PCM16 LE、16 kHz 单声道、20 ms 一帧。拥塞时额外实时队列最多保留约 1 秒，超限丢最早帧。下行 PCM16 24 kHz 按 20 ms 切片，启动目标 400 ms，随到包间隔在 250–800 ms 调整，短句结束即排空。打断时停止并清空旧播放。
- 公开通话默认 15 分钟。到期、网络切换或符合条件的意外断开时，手机尝试重新取票；保留当前会话、全屏、静音、未发草稿，忽略旧连接的迟到帧。不会重放已发送的 PCM。频繁失败时停止自动续连。
- 只有手动输入才走 `realtimeInput.text`。重开文字连接时，可附本会话同站点最近 16 条、最多 4,800 个 UTF-16 单元的已结束文字，总消息不超过 8,000 单元。开字幕的语音通话自动续连时，经 `X-Orange-History: 1` 双向确认，仅在新音频前补一次本次通话已完成的问答（最多 8 对、共 4,800 单元），不包括未完成转写、草稿或其他站点的内容。旧服务不确认就不发历史。详见 [Live 历史协议](https://ai.google.dev/api/live)。
- 文字与草稿在应用私有存储，不保存录音，不做整库同步。切后台、切会话等时机保存，强制终止可能丢失最近编辑。配对令牌由 Android Keystore AES-GCM 加密。删除本机记录不会删除已发给服务商的数据。卸载或清除应用数据会丢失本机历史。

## 备用 Worker 管理页

[中文管理页](https://orangelive.doulor.cn/admin) 只管备用 Worker，不管理西安。用当前 `APP_TOKEN` 在 HTTPS 页面登录，切勿放进 URL、日志、仓库、命令参数或 APK。登录每 IP 每分钟最多 5 次；`__Host-orange-admin` 是两小时签名 Cookie，HttpOnly、Secure、SameSite=Strict。管理接口不接受公开票据或 Bearer 代替 Cookie。数据不缓存，页面不使用 localStorage 存令牌。

- `POST /admin/login` 登录，`GET/PUT /admin/api/config` 读配置或保存改动项，`POST /admin/api/test-upstream` 用已保存参数验证 `setupComplete` 和耗时，`POST /admin/api/logout` 清除 Cookie。页面标出各项来自 KV、环境还是默认值。
- `POST /admin/api/secret` 每次只改一项。`UPSTREAM_KEY` 仅用于上游，`APP_TOKEN` 同时用于登录、私有访问和签票。只显示是否设置和修改时间，留空不改，令牌至少 32 个可见 ASCII 字符；使用安全随机值，二者不得相同。更改上游主机或端口后不转发旧密钥，请为新站点单独设置密钥。轮换管理令牌后重新登录，旧签名在新值生效的节点失效。
- 每个新请求读 `CONFIG_KV`，优先级为 KV → 环境 → 代码默认；已有连接沿用当时快照。`orange:config:v1` 保存普通配置和版本，两项密钥按 `orange:secret:` 前缀独立存放。KV 不是密钥保险库，须限制账号和命名空间访问。跨节点最终一致，保存后可能短期读到旧值；读取失败时公开服务回退环境，管理操作不可用。原环境凭据可能再次生效，泄露时要同步处理环境 Secret，不能只换 KV。
- `POST /admin/api/reset` 要求 `confirm: true`，会清空本应用三项覆盖并恢复环境值，包括原始令牌。先保证仍持有原令牌。正常回退只需还原具体字段，不要用全量重置代替撤销一次改动。

| 字段 | 本次部署值 / 限制 |
| --- | --- |
| `UPSTREAM_URL` | `wss://api.wnykrlly.cn/v1beta/live`，不含凭据、查询或片段 |
| `MODEL` / `VOICES` | `gemini-4-live` / 六种英文音色，逗号分隔；上游测试用首个音色 |
| `AUTO_ACCESS` / `ASR_HINTS` | `on` / `on`。关闭公开准入阻止新签发和票据升级；关闭转写语言代码仍保留语言指令 |
| `TICKET_TTL` | 300 秒，允许 60–900 |
| `SESSION_CAP_MIN` | 15 分钟，允许 1–120，全权连接不受此项限制 |
| `RATE_LIMIT_PER_MIN` | 8，允许 1–120。每 IP 的取票与升级分别计数；有 KV 时是单个 Worker 实例内的滑动窗口，不是全局配额。无 KV 旧部署使用 `ACCESS_LIMIT` 绑定 |

**费用边界：** 公开取票不等于用户认证，任何人都可能消耗上游额度。应另设预算与告警。不要记录密钥、含 key 的上游 URL 或任何会话正文。

## 运维、验收与回滚

1. 仅维护者使用 Node 22、Wrangler 4。核对 `worker/wrangler.toml` 中服务名、所属账号、域名路由和绑定。其他账号须自行建立独立 KV 并替换 ID，配置不同的两个 Worker Secret。`node --test worker/test.mjs` 与 `wrangler deploy --dry-run --config worker/wrangler.toml` 不会发布。记录 `wrangler deployments status --config worker/wrangler.toml`，核准后才执行 `wrangler deploy --keep-vars --config worker/wrangler.toml`。
2. 线上检查：未登录管理接口、无凭据配置和无效票据握手应为 401；GET 取票为 405。所有者登录后先记下原音色顺序，仅交换两种音色，保存、刷新、确认 `/config` 和新连接生效，立即恢复并复核，再测上游和退出。此次已验证线上登录页和未登录状态，**生产登录、写入还原和后台探测尚未执行**。本地浏览器验证使用隔离的内存 KV 和模拟上游。
3. 真实请求可用 Python 3.11+、websockets 15 运行 `python tools/live_smoke.py worker --text`、`python tools/live_smoke.py worker --mode deep --history`、`python tools/live_smoke.py worker --mode companion --text`。不经过代理，使用公开票据，`--text` 要求可解码 PCM，`--history` 额外验证合成内容召回；会消耗上游资源。脚本不打印正文或票据。
4. 本轮前的 Worker 版本为 `604b2579-ceab-409c-a381-f88fa9ffe0d0`。需要撤销整轮发布时，确认账号、目标与原 Secret 后用 `wrangler rollback 604b2579-ceab-409c-a381-f88fa9ffe0d0 --config worker/wrangler.toml`。这不会清空 KV；原版不读 KV，也不提供管理页或模式协商。回滚后选标准模式复测。手机在公开直连不可用时自动尝试备用线路，勿卸载降级；需要回退客户端代码时用同签名、更高版本号重建。
5. 西安适配层需先核对实际 `/v1beta/live`、出口池、免扣费专用令牌、可信代理与日志，详见网关压缩包的 `gateway/README.md`。本轮未修改西安服务器。只安装此 APK 不会部署服务。
6. 真机验收：保留 0.5 历史覆盖安装；试听六种声音；确认系统触感开启后长按、拖动、松手；检查全屏右上角控制、四周无白边；连续对话 5 分钟并测打断至停播是否低于 300 ms；在有未发草稿时静音并从 Wi‑Fi 切换至移动数据；跨越 15 分钟续连，确认无重复播放和意外开麦。以上须在真实设备上另外验证。

## 从完整源码构建

需要 JDK 17 或 21、Android SDK Platform 34、Build Tools 35.0.0、Gradle Wrapper 8.14.3、Python 3、Node.js 22。配置 `ANDROID_HOME` 或 `local.properties`。首次准备模型和构建依赖需要联网。Worker ZIP 含本说明、Worker 代码、测试、配置及验收脚本，不是 Android 源码包。

```powershell
python tools/prepare_speech.py
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
node --test worker/test.mjs
# 可选：检查透镜折射
npm install --prefix .reference/skia --no-fund --no-audit --ignore-scripts canvaskit-wasm@0.40.0
node tools/check-glass.cjs --preview
```

默认产物 `app/build/outputs/apk/debug/app-debug.apk`。准备脚本校验已固定的 [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 2.0.4 和 [X-ASR](https://github.com/Gilgamesh-J/X-ASR) 双语流式模型，许可与 ONNX Runtime 第三方声明随 APK 提供。构建时从用户自备的 `spin-to-reveal.zip` 提取着色器，缺少时可用 Canvas。不要单独分发模板或提取物。

**参考样音署名**：Google Cloud，[Supported voices and languages](https://docs.cloud.google.com/text-to-speech/docs/list-voices-and-types)，Chirp 3 HD，cmn-CN，按原始 WAV 保存，文件仅缩短名称。来源：[Kore](https://docs.cloud.google.com/static/text-to-speech/docs/audio/cmn-CN-Chirp3-HD-Kore.wav)、[Puck](https://docs.cloud.google.com/static/text-to-speech/docs/audio/cmn-CN-Chirp3-HD-Puck.wav)、[Aoede](https://docs.cloud.google.com/static/text-to-speech/docs/audio/cmn-CN-Chirp3-HD-Aoede.wav)、[Charon](https://docs.cloud.google.com/static/text-to-speech/docs/audio/cmn-CN-Chirp3-HD-Charon.wav)、[Fenrir](https://docs.cloud.google.com/static/text-to-speech/docs/audio/cmn-CN-Chirp3-HD-Fenrir.wav)、[Zephyr](https://docs.cloud.google.com/static/text-to-speech/docs/audio/cmn-CN-Chirp3-HD-Zephyr.wav)。文档页面标示 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)，另行注明的内容以来源条款为准。这些是同名声音的参考样音，并非从当前 Live 服务生成，实际音色可能不同。

视觉参考：[Spin to Reveal](https://uimaxx.ing/gacha)、[Compact Ask Bar](https://uimaxx.ing/r/compact-ask-bar.json)、[Voice](https://libraries.dev/voice)、[Beam](https://libraries.dev/beam)、[Fabric Kit Globe](https://fabrickit.org/docs/globe)。OpenGL ES 使用透明纹理，低内存或图形初始化失败时用 Canvas；透镜在合适的 Android 13+ 硬件上用 AGSL，旧系统采用兼容绘制。离线地图来自 [Natural Earth 50m](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_50m_admin_0_countries.geojson) 和 [Unicode CLDR](https://raw.githubusercontent.com/unicode-org/cldr-json/main/cldr-json/cldr-core/supplemental/territoryInfo.json)。重建时把上述数据和 [CLDR 许可](https://raw.githubusercontent.com/unicode-org/cldr-json/main/LICENSE) 保存到 `.reference/countries50.json`、`.reference/territories.json` 和 `.reference/cldr-license.txt`，安装 Pillow 后运行 `python tools/globe.py`。

Android 单测使用 Robolectric、软件绘制、模拟 WebSocket、合成数据或公开样音。线上脚本验证网络和上游，不能替代真实手机麦克风、触感、GPU 帧率或打断延迟测试。
