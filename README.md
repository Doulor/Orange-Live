# Orange Live · Android 0.3.0

原生 Kotlin / Jetpack Compose，Android 8.0（API 26）起，包名 `live.orange`，版本号 3。供个人侧载的 debug 版，非商店发布包。

## 从 0.2.0 升级

1. **直接覆盖安装** `Orange-Live-0.3.0-debug.apk`。无需卸载或清空数据；同签名覆盖可保留原有地址、Android Keystore 加密的配对信息和偏好。若提示签名不一致，先核对来源，卸载会丢失配对。
2. **首次选择语言**。已看过欢迎页的设备不会重新播放欢迎动画。初始选中系统语言，未支持的语言回退为英语。点语言后地球转向代表城市，可拖动查看其他地区；确认后保存。支持英语、简体和繁体中文、日语、韩语、西班牙语、法语、德语、葡萄牙语、意大利语和俄语。可在加号工具、侧栏或设置中更改。
3. **要启用语言提示，请更新现有 Worker**。在原 Worker 的控制台替换模块代码为 `worker/index.mjs`，保留原有域名、变量、Secret 和路由后部署。仅更新 APK 不会让旧 Worker 转发新字段。已配对且访问令牌未变时，不需要在手机上重新输入。下文有兼容开关和新建步骤。

## 在手机上使用

- **首次安装**：轻点小橙或“开始对话”，选好语言进入主页。默认服务为 `https://orangelive.doulor.cn`。未配对的设备首次尝试在线发送或通话时，需要输入个人 `APP_TOKEN`，不是供应商密钥。成功后再点发送或语音；配对不会自动开麦。启动应用不会预先建立 Live 会话。APK 不内置令牌，也不从公开接口领取长期令牌。
- **语音**：输入框为空时轻点麦克风，授权后即可说话，不需要长按、滑动或等待连接完成。连接阶段在内存中排队最多 12 秒的 PCM，握手完成后依序发送。超过容量或连接失败时停止并提示重试。点方形停止键结束收音；若还在握手，已收音的内容会在握手完成后发出。点 × 取消并丢弃尚未发出的音频，不会撤回已发送内容。开麦时可直接说话打断回答，实际打断由上游的检测和设备音频处理决定。只播放时可用输入栏内的停止键。打开侧栏、进入设置、切到后台或在会话中按系统返回会结束连接。关麦且无活动的连接约一分钟后释放。
- **转写与音色**：右上角选择音色，可开关双向实时转写和 AI 播放。显示上游实际返回的增量文字；网络首包、回复速度和识别准确度仍受服务商影响。选定语言是识别提示和默认回复语言，不是强制锁定。
- **主页**：小橙会漂移、跳动、转圈和回应语音；拖动后松手回弹，有消息时缩小。点左上角或从左边缘右滑推开聊天页，侧栏可搜索本次对话最近 50 条匹配结果。点结果跳转并展开，连续气泡点按展开/收起、长按删除整组。加号独立提供粘贴、语言、新对话；只有点粘贴时读取剪贴板。退出设置、取消连接或配对时保留未发送草稿。
- **外观与动效**：默认纯净，可选透镜。日夜默认跟随系统，也可以固定日间或夜间。静止时没有彩色描边和点阵条。设置中有模拟动效预览，不启用麦克风。按键音、触感、减弱动态和省电绘制可以单独切换。
- **本地预览**：未配对时可在配对页选择。本地文字仅在手机显示，不生成 AI 回复；点麦克风并授权后只显示本机音量，不上传或保存录音。点聊天标题下的“本地预览 ×”退出。
- **开发者选项**：侧栏 → 设置 → 关于 Orange Live → 连续点版本号 7 次。可更改 Worker 的 HTTPS 根地址、恢复默认地址、重新配对或切换预览。更换站点必须重新提供令牌，不会把原令牌转发到新地址。关于页也可打开 [Doulor/Orange-Live](https://github.com/Doulor/Orange-Live)。
- **隐私**：聊天和草稿只在应用内存中，不提供跨进程聊天历史。联网时声音和文字会经 Worker 发送给上游；本地清空不代表服务商删除。可从“隐私与数据”清空对话或移除配对。令牌使用 Android Keystore AES-GCM 加密。若令牌曾以明文分享，请在 Worker 轮换并在手机重新配对。

## 个人 Cloudflare Worker

使用支持 Gemini Live 双向协议的服务商。已有部署优先按上方升级步骤更新原 Worker。新建时可在 Cloudflare 控制台创建模块 Worker 并粘贴 `worker/index.mjs`，按表设置环境变量与 Secret。也可将压缩包解压后用 Node.js 和 Wrangler：

```powershell
cd worker
node --test test.mjs
npx wrangler@4 login
npx wrangler@4 deploy
npx wrangler@4 secret put UPSTREAM_KEY
npx wrangler@4 secret put APP_TOKEN
```

| 名称 | 类型 | 内容 |
| --- | --- | --- |
| `UPSTREAM_URL` | 变量 | `wss://api.wnykrlly.cn/v1beta/live`，不带 key |
| `MODEL` | 变量 | `gemini-4-live`，Worker 会自动补齐 `models/` 前缀，不重复添加 |
| `VOICES` | 变量 | 逗号分隔的可用音色，例如 `Kore,Puck,Aoede,Charon,Fenrir,Zephyr` |
| `ASR_HINTS` | 可选变量 | 默认开启。若上游不接受 `inputAudioTranscription.languageCodes`，设为 `off` 后重新部署；保留默认回复语言提示 |
| `UPSTREAM_KEY` | Secret | 仅服务端使用；由 Worker 在上游握手时添加到查询参数 |
| `APP_TOKEN` | Secret | 独立生成的高强度随机个人令牌，与上游密钥不同；仅在受信设备配对 |

请先核对 `worker/wrangler.toml` 中的服务名和变量，确保与目标环境一致。不要将 Secret 写入配置、代码、日志、APK 或公开下载接口。自定义域名需绑定在实际部署的 Worker 上；开发者选项只填 HTTPS 根地址，不带路径或参数。这里的个人令牌不是公开产品的用户认证机制，对外运营前需要用户级认证、配额、限流和成本监控。

- `GET /config`：Bearer 鉴权，返回 `{model,voices}`，不返回密钥。配对时验证，手机缓存解析后的公开配置；缺失时按需读取，握手异常后下次再刷新。
- `WSS /live`：同一 Bearer 鉴权。Worker 重建 setup，只允许配置内的音色及支持列表中的一个 BCP-47 语言标签。兼容不发送语言提示的旧客户端。收到 `setupComplete` 后发送 PCM16 LE 单声道 16 kHz；下行 24 kHz；文字用 `realtimeInput.text`。这是协议代理，不把其他语音协议转换为 Gemini Live。
- 401/403：核对访问令牌；503：核对三个必需变量和两项 Secret；502 或连接后断开：检查服务商路径、密钥、模型、音色和 Live 帧兼容性。若仅更新后出现断开，先尝试 `ASR_HINTS=off`。不要记录带查询密钥的上游 URL 或完整会话帧。

## 构建和离线验证（完整 Android 工程）

JDK 17 或 21，Android SDK Platform 34、Build Tools 35.0.0，配置 `ANDROID_HOME` 或本机 `local.properties`。Gradle Wrapper 8.14.3。首次构建及 Robolectric 测试需下载依赖。

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
node --test worker/test.mjs
# 可选的离线透镜像素检查
npm install --prefix .reference/skia --no-fund --no-audit --ignore-scripts canvaskit-wasm@0.40.0
node tools/check-glass.cjs --preview
```

默认产物 `app/build/outputs/apk/debug/app-debug.apk`。构建脚本从根目录用户自备的 `spin-to-reveal.zip` 读取角色着色器并生成应用资源、按键音；没有模板时可用 Canvas 角色构建。模板及其提取物不要作为独立素材提交或分发。Worker 压缩包仅含这份说明和 Worker 代码、测试、配置，不含 Android 工程或密钥。

### 视觉参考和数据

- 根据用户提供的 [Yogi Suria · Spin to Reveal](https://uimaxx.ing/gacha) 球面着色器改编。TextureView + OpenGL ES 使用跟随球体移动的透明纹理，光晕按半径淡出。低内存、省电绘制、减弱动态或图形初始化失败时使用 Canvas。透镜在 Android 13+ 的合适硬件上用 AGSL 采样聊天背景；旧系统使用放大、着色及系统支持的模糊。参考 [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 和 [Cloudy](https://github.com/skydoves/Cloudy)。
- 语言选择交互参考 [Fabric Kit Globe](https://fabrickit.org/docs/globe)，Compose 原生绘制。离线数据来自 [Natural Earth 50m](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_50m_admin_0_countries.geojson) 与 [Unicode CLDR territoryInfo](https://raw.githubusercontent.com/unicode-org/cldr-json/main/cldr-json/cldr-core/supplemental/territoryInfo.json)。深色高亮为官方语言或占比至少 20% 的地区，浅色高亮为其他有使用记录的地区。代表城市只决定朝向，不表示每名居民都使用该语言。重建时将上述两个数据文件和 [CLDR 许可](https://raw.githubusercontent.com/unicode-org/cldr-json/main/LICENSE) 分别保存到 `.reference/countries50.json`、`.reference/territories.json` 和 `.reference/cldr-license.txt`，安装 Pillow 后运行 `python tools/globe.py`。正常构建直接使用随工程提供的点阵和许可，无需联网下载地图。
- 原生语音动效参考 [Voice](https://libraries.dev/voice)、[Beam](https://libraries.dev/beam) 和 [Matteo 展示](https://x.com/matteodotsui/status/2127423983351922744)。音量和波形来自输入或播放 PCM 的低、中、高频能量；设置预览使用模拟信号。语言提示字段参考 [Google Gen AI SDK](https://github.com/googleapis/python-genai/blob/main/google/genai/types.py)，第三方上游的支持情况需单独验证。
- `LayoutTest` 生成 `app/build/reports/orange-layout/` 下的本地软件绘制快照，非手机截图。`GlassTest` 验证着色器编译与绑定，CanvasKit 脚本验证移动背景的折射投影。音频测试使用合成数据，Worker 测试使用模拟 WebSocket。以上均不代表真实网络延迟、识别准确率、设备 GPU 帧率、麦克风、回声抑制、蓝牙路由或上游可用性已经实测。此版本不支持后台通话、持久聊天历史或断线续传。
