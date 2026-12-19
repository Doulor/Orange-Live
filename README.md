# Orange Live · Android 0.4.0 / Worker

原生 Kotlin + Jetpack Compose，Android 8.0（API 26）及以上，包名 `live.orange`，versionCode 4。此 APK 是同签名的侧载调试版，不是应用商店发行包。支持 arm64-v8a、armeabi-v7a 和 x86_64；因包含离线识别模型，安装包较大。

## 先看这里

- **手机用户**：可直接覆盖安装 `Orange-Live-0.4.0-debug.apk`，不要卸载旧版。首次打开时选择语言，以后直接进入聊天。默认服务为 `https://orangelive.doulor.cn`。服务端更新后，普通用户不需要注册、复制密钥或配对。应用启动不会自动开麦或连接 AI。
- **服务维护者**：要让新安装的手机直接使用，必须先把下方的 **Worker 代码、`AUTO_ACCESS` 变量和 `ACCESS_LIMIT` 限流绑定一起更新**。只换 APK 或只粘贴脚本不够。已有私有配对继续兼容；旧版未保存的聊天无法从内存追溯恢复。压缩包中不含生产密钥，解压不会自动部署。

## 更新已有 Cloudflare Worker（维护者，只需一次）

1. 解压并进入 `worker` 目录。先在 Cloudflare 确认账号、已有 Worker 名称、域名和路由。核对 `wrangler.toml` 的 `name`、上游参数和既有绑定，保留实际部署的自定义域名与其他设置。若原来用 Wrangler 管理，在原配置中合并 `[vars]` 和 `[[ratelimits]]`，不要用示例配置覆盖其他绑定。`namespace_id` 是账号内的正整数标识，若已被其他限流器占用，请换一个未使用的值。
2. 在原服务保留 Secret `UPSTREAM_KEY` 和 `APP_TOKEN`。二者必须不同；后者应为至少 32 字节的高强度随机值。若此前已公开过，先轮换，再启用匿名接入。不要把任何实际值写进脚本、配置文件、命令行参数、日志或 APK。
3. 建议使用支持 Rate Limiting 绑定的新版 Wrangler 4。下面的 `deploy` 是维护者确认目标环境后才执行的发布动作：

```powershell
cd worker
node --test test.mjs
npx wrangler@4 login
npx wrangler@4 whoami
npx wrangler@4 deploy --dry-run
# 核对 dry-run 输出有 ACCESS_LIMIT、AUTO_ACCESS 和正确的目标服务后再发布
npx wrangler@4 deploy
```

若是**新建**的 Worker，首次创建后通过控制台 Secret 或以下交互式命令设置两个值，再将实际 HTTPS 域名绑定到该 Worker。缺少任何一项时服务拒绝连接。已有两项 Secret 的服务不必重新填写。

```powershell
npx wrangler@4 secret put UPSTREAM_KEY
npx wrangler@4 secret put APP_TOKEN
```

| 项目 | 类型 | 说明 |
| --- | --- | --- |
| `UPSTREAM_URL` | 变量 | `wss://api.wnykrlly.cn/v1beta/live`，不带密钥 |
| `MODEL` | 变量 | `gemini-4-live`，转发时自动补全 `models/` 前缀 |
| `VOICES` | 变量 | 服务支持的音色列表，逗号分隔 |
| `AUTO_ACCESS` | 变量 | 配套配置为 `on`。改为 `off` 或移除即关闭新的匿名授权与匿名握手，保留私有配对 |
| `ACCESS_LIMIT` | Rate Limiting 绑定 | 见 `[[ratelimits]]`，不是文本变量。按来源 IP 分别限制签发和建连，各 8 次/60 秒；没有绑定时不放行匿名接入 |
| `ASR_HINTS` | 可选变量 | 上游不支持 `inputAudioTranscription.languageCodes` 时设 `off`，保留回复语言提示 |
| `UPSTREAM_KEY` | Secret | 只在 Worker 与上游握手时使用，不下发 |
| `APP_TOKEN` | Secret | 服务端签发临时准入凭证，同时兼容原设备私有配对。不要分发给普通用户 |

**费用边界**：开启自动接入意味着任何能访问该端点的客户端都可以申请临时凭证并消耗上游额度，不等同于账号认证或设备验证。Cloudflare 限流按边缘位置执行，不能替代账户总预算。公开分发前应在上游设置硬额度、费用告警和必要的用户配额；不希望公开使用时关闭 `AUTO_ACCESS`。详见 [Cloudflare Rate Limiting bindings](https://developers.cloudflare.com/workers/runtime-apis/bindings/rate-limit/)。

### 接口及排查

- 新安装在需要联网时 `POST /session`（空请求体），获得公开模型、音色、`expiresIn: 300` 和临时 `access`。凭证只用于同一来源网络和域名的 `WSS /live` 握手，手机不把它写入偏好设置。每次新建连接按需重新申请；临时连接最长约 15 分钟。五分钟是握手有效期，不是要求用户每五分钟重新输入。切换网络时如握手失败，重新发送即可。
- 旧配对继续使用 Bearer `GET /config` 和 `WSS /live`。旧凭证被拒绝时，应用在发送第一帧前尝试自动接入。成功握手后，Worker 重建受限的 Gemini Live setup，只允许已配置的模型、音色和语言。上行定稿 `realtimeInput.text` 或 PCM16 LE 16 kHz 单声道，下行 PCM16 24 kHz。不能将不兼容的协议自动转换成 Gemini Live。
- 新安装显示暂不可用：检查实际域名是否仍指向旧版、`AUTO_ACCESS` 和限流绑定是否生效、变量和 Secret 是否齐全。429 请稍后再试。502 或建连即断开：检查上游地址、密钥、模型、音色及协议；必要时尝试 `ASR_HINTS=off`。不要记录带查询密钥的完整上游地址、凭证或会话帧。

## 在手机上使用

- **语言**：上下滑动，刻度中央一项立即选中，松手吸附，切换有咔哒声和触感。点语言也可切换。英语、简繁中文、日语、韩语、西班牙语、法语、德语、葡萄牙语、意大利语、俄语共 11 项。地图按官方语言或使用占比至少 20% 着色，不再把零星使用地区也点亮。
- **听写**：点输入栏右侧声波按钮，授权后说话，文字逐步出现并可随识别修正。停顿到判定结束或点 ✓ 后才发送定稿；点 × 取消。“语音 → 发送前校对”可把定稿留在输入框中编辑。失败、过长或不确定的结果可能需确认。中英夹杂、口音、同音词和专名仍可能误识别。模型首次加载会有延迟，不能保证每个字实时、准确。
- **语音路径**：普通话和英语默认使用内置离线模型，发送的是文字而非麦克风音频。其他语言尝试系统的设备端识别（Android 12+，需手机支持对应语言），不可用时不会静默改用云端。普通聊天可在语音设置中主动选择直接传输音频，此模式边录边发，不经过定稿校对。仅本地识别不代表 AI 回答离线可用。
- **全屏通话**：点右上角展开图标，当前说话人的字幕逐字出现，AI 开始回答时替换用户字幕。回答和播放结束后继续听下一句；可打断、点红色挂断键或按返回。启用校对时会回到输入框确认。打开侧栏、设置或切到后台停止当前音频和连接；取消不能撤回已发出的内容。
- **历史会话**：从左侧边缘右滑或点菜单打开侧栏。点底部新建按钮或输入栏「＋ → 新对话」保留当前会话并另起一段。点历史标题切回，恢复消息和草稿，不会因查看历史自动联网。搜索定位当前对话最近 50 条匹配消息，点堆叠气泡展开，长按删除该组。设置 → 隐私与数据 → 清空对话仅清空当前会话及其草稿，不影响其他会话。
- **隐私**：定稿、已显示的对话文字和草稿保存在 Android 应用私有存储；不保存录音，不做云端历史同步，不等同于独立加密保险箱。草稿在离开聊天或切后台等时机保存，强行终止可能丢失尚未保存的编辑。旧配对凭证由 Android Keystore AES-GCM 加密。重新以文字或默认听写继续时，首条消息可附当前会话同一服务最近至多 16 条、4,800 个 UTF-16 单元的已结束文本，受 8,000 单元消息上限约束；不附未发草稿、其他会话或本地预览内容。直接音频重连不会重放历史。删除本机记录不删除已发往服务商的数据。卸载或清除应用数据将丢失本机历史。
- **小橙**：轻点单次震动，连续点从当前角度继续转动，拖动持续轻震，松手、取消或离开页面停止。设备和系统触感设置会影响实际表现。“声音与触感”可独立开关音效与触感；“外观”提供六种颜色、系统/日间/夜间、纯净/透镜、减弱动态和省电绘制。静止时不显示语音点阵。
- **开发者选项**：设置 → 关于 Orange Live → 连点版本号七次。可改 HTTPS 根地址、选择本地预览或为私有服务手动配对，换站不转发旧凭证。预览模式不请求 AI，点标题下的 × 退出。项目：[Doulor/Orange-Live](https://github.com/Doulor/Orange-Live)。

## 从完整源码构建

JDK 17 或 21、Android SDK Platform 34、Build Tools 35.0.0、Gradle Wrapper 8.14.3、Python 3、Node.js 22。配置 `ANDROID_HOME` 或 `local.properties`。首次准备模型和构建依赖需要联网。Worker ZIP 只含说明、Worker 代码、测试和配置，不是 Android 源码包。

```powershell
python tools/prepare_speech.py
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
node --test worker/test.mjs
# 可选：离线检查透镜折射
npm install --prefix .reference/skia --no-fund --no-audit --ignore-scripts canvaskit-wasm@0.40.0
node tools/check-glass.cjs --preview
```

默认产物 `app/build/outputs/apk/debug/app-debug.apk`。语音准备脚本校验已固定的 [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 2.0.4 和 [X-ASR](https://github.com/Gilgamesh-J/X-ASR) 双语流式模型，许可与 ONNX Runtime 第三方声明随 APK 提供。构建时从用户自备的 `spin-to-reveal.zip` 提取着色器，缺少时可用 Canvas。不要单独分发模板或提取物。

视觉参考：[Spin to Reveal](https://uimaxx.ing/gacha)、[Compact Ask Bar](https://uimaxx.ing/r/compact-ask-bar.json)、[Voice](https://libraries.dev/voice)、[Beam](https://libraries.dev/beam)、[Fabric Kit Globe](https://fabrickit.org/docs/globe)。OpenGL ES 使用透明纹理，低内存或图形初始化失败时用 Canvas；透镜在合适的 Android 13+ 硬件上用 AGSL，旧系统采用兼容绘制。离线地图来自 [Natural Earth 50m](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_50m_admin_0_countries.geojson) 和 [Unicode CLDR](https://raw.githubusercontent.com/unicode-org/cldr-json/main/cldr-json/cldr-core/supplemental/territoryInfo.json)。重建时把上述数据和 [CLDR 许可](https://raw.githubusercontent.com/unicode-org/cldr-json/main/LICENSE) 保存到 `.reference/countries50.json`、`.reference/territories.json` 和 `.reference/cldr-license.txt`，安装 Pillow 后运行 `python tools/globe.py`。

测试使用 Robolectric、软件绘制、模拟 WebSocket、合成数据或公开样音，不代表已实测手机麦克风、触感强度、GPU 帧率、真实上游可用性或用户本人的语音准确率。