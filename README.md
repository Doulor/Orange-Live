# Orange Live · Android 0.2.0

原生 Kotlin / Compose，最低 Android 8.0（API 26），包名 `live.orange`，版本号 2。供个人侧载体验的 debug 包，不是商店发布包。APK 不内置上游地址、模型 ID 或供应商密钥。

## 安装与使用

安装 `Orange-Live-0.2.0-debug.apk`。已安装同一调试签名的 0.1 版时可直接覆盖；不需要清空数据或卸载。若系统报告签名不一致，先核对安装来源，卸载会丢失本地设置和访问令牌。

1. **小橙**：首次进入时轻点小橙或“开始对话”，之后直接进入聊天页。平时是完整的小球，轻点会转圈，拖动松手会回弹。聆听、思考、说话和待机有不同表情；已有消息时会缩小到顶部。
2. **导航**：点左上角菜单、输入栏的加号或从左侧边缘向右滑，聊天页会跟着移开。侧栏底部是设置、搜索和新对话。设置是整页，返回聊天保留当前草稿。搜索只查本次对话，列出最近 50 条匹配结果，点选会跳到消息并展开所在组。连续气泡点按展开或收起，长按删除整组。已有消息时，新对话需要先确认清空。
3. **本地预览**：不配置 Worker 即可使用。键盘消息只在本机显示，不会生成 AI 回复。轻点麦克风、授权后可看本机音量响应，再点停止；本地预览不保存或上传录音。拒绝麦克风权限不影响文字输入。只想看动效可到“外观与动效”查看模拟波形，无须麦克风权限。
4. **连接 AI**：侧栏 → 模型与连接（或点顶部模型名），填写自己的 **Worker HTTPS 根地址** 和 **APP_TOKEN**，点“验证并保存”。不要填写上游密钥。验证成功只表示可读取配置，首次发送文字或开启语音才建立上游 WebSocket。
5. **单击语音**：输入框为空时，点麦克风启动，看到“正在聆听”再说话；不需要按住或上滑。点停止键关麦，在线时仍能接收回答。连接中可取消，播放中可打断。点“结束会话”、打开侧栏、进入设置或切到后台会停止录音、播放和实时连接。切换音色在下次会话生效。
6. **外观和隐私**：在“外观与动效”切换棱镜、透镜、水晶、霜雾，拖动示例透镜对比条纹；可调点阵、减弱动态和省电。设置还可切换按键音、触感、双向转写和播放。“隐私与数据”可清空对话或移除连接。聊天仅存在于应用内存中，不是跨会话历史。联网时声音和文字会经你的 Worker 发往上游，清空本机不会删除服务商可能留存的数据。

## 部署个人 Cloudflare Worker

需 Node.js、Cloudflare 账户和支持 Gemini Live 双向流协议的供应商。可使用 Cloudflare 控制台，新建模块 Worker，粘贴 `worker/index.mjs`，添加以下三项文本变量与两项 Secret，部署并复制 HTTPS 域名。也可在本项目中用 Wrangler：

```powershell
cd worker
node --test test.mjs
npx wrangler@4 login
npx wrangler@4 deploy
npx wrangler@4 secret put UPSTREAM_KEY
npx wrangler@4 secret put APP_TOKEN
```

| 名称 | 类型 | 配置方式 |
| --- | --- | --- |
| `UPSTREAM_URL` | 变量 | `wss://api.wnykrlly.cn/v1beta/live`，不带 key |
| `MODEL` | 变量 | `gemini-4-live`（按用户指定，实际可用性由上游决定）；若上游要求 `models/` 前缀，就填完整 ID |
| `VOICES` | 变量 | 逗号分隔、上游实际支持的音色名，例如 `Kore,Puck,Aoede` |
| `UPSTREAM_KEY` | Secret | 供应商令牌，仅服务端使用，Worker 在上游握手时添加 `?key=` |
| `APP_TOKEN` | Secret | 单独生成的高强度随机访问令牌，只给自己的手机使用，不要与上游令牌相同 |

Wrangler 部署使用 `worker/wrangler.toml` 的变量；用控制台修改后若再次通过 CLI 发布，请同步配置，避免覆盖。没有配全变量前返回 503。地址只填例如 `https://orange-live.example.workers.dev`，不附 `/config`、`/live` 和参数。手机令牌使用 Android Keystore AES-GCM 加密。服务端不接收用户自选的上游域名，拒绝未授权的请求并重建 setup 帧。轮换 APP_TOKEN 后需在手机上重新验证。公开运营前应替换个人共享令牌，增加用户级认证、配额、限流和成本监控；勿记录包含上游查询参数的 URL 或完整会话帧。

- `GET /config`：Bearer 鉴权，返回 `{model,voices}`，在启动与新会话前获取，不传上游密钥。
- `WSS /live`：同一 Bearer 鉴权。首帧 `setup`，收到 `setupComplete` 才开始发送 `realtimeInput.audio`（PCM16 LE 单声道 16 kHz），下行 24 kHz，文字使用 `realtimeInput.text`。处理转写、`interrupted` 和 `turnComplete`。这里是协议代理，不负责把 OpenAI Realtime 等其他协议转换为 Gemini Live。
- 401：核对 APP_TOKEN；503：核对五项变量；502 或连接后断开：核对服务商路径、key、模型 ID、音色与 Live 帧格式。若无法访问 workers.dev，可用自己的 HTTPS 域名绑定 Worker。

## 本地构建与验证

JDK 17 或 21，Android SDK Platform 34、Build Tools 35.0.0，配置 `ANDROID_HOME` 或本机 `local.properties`。Gradle Wrapper 8.14.3。首次下载需要能访问 Google Maven、Maven Central 和 Gradle。Robolectric 首次运行还需下载 Android 14 测试运行时。

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
node --test worker/test.mjs
```

产物：`app/build/outputs/apk/debug/app-debug.apk`。包名 `live.orange`。直接安装调试包即可，不要把开发机的调试签名当成正式发布签名。构建脚本会从根目录的用户自备 `spin-to-reveal.zip` 读取角色着色器，生成应用资源与按键音。不包含该包时可用 Canvas 简化角色构建。原模板、提取物、密钥和本地调试输出不提交 Git。请遵守原始模板许可，不公开再分发模板源包。

## 视觉对照与验证边界

- 小橙使用用户提供的 [Yogi Suria · Spin to Reveal](https://uimaxx.ing/gacha) 球面着色器改编，采用 TextureView + OpenGL ES。省电、低内存、减弱动态或图形初始化失败时改用 Canvas，外观更简洁。
- Android 13 及以上、硬件加速且未开省电绘制时，输入栏和顶部玻璃按钮采样其下方独立录制的聊天图层。AGSL 按胶囊曲面的法线改变采样坐标，分别采样 RGB 通道并加入边缘高光，文字和图标在透镜之后绘制。Android 12/12L 与省电模式采用背景放大和按样式模糊；更早的系统或特效初始化失败时使用放大与着色。软件画布只使用着色和描边。参考 [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 和 [Cloudy](https://github.com/skydoves/Cloudy)。
- 语音动效参考 [Voice Glow](https://libraries.dev/voice) 及其[公开代码](https://github.com/Jakubantalik/Libraries.dev/tree/HEAD/packages/voice-glow/src)。实时波形来自输入或播放的低、中、高三段 PCM 能量；等待响应时收束成光束。设置页使用模拟信号，不启动录音。连续消息交互参考 [Matteo 的展示](https://x.com/matteodotsui/status/2127423983351922744)，在 Compose 中独立实现。
- `LayoutTest` 生成 `app/build/reports/orange-layout/` 下的本地软件绘制快照。`GlassTest` 检查着色器编译与输入绑定；独立像素测试使用相同着色器、四套参数和两条移动样本，验证背景位置改变会影响投影。完整工程根目录可选运行（不随 Worker 压缩包分发）：

```powershell
npm install --prefix .reference/skia --no-fund --no-audit --ignore-scripts canvaskit-wasm@0.40.0
node tools/check-glass.cjs --preview
```

`out/glass-profiles.png` 从左上到右下依次为棱镜、透镜、水晶、霜雾。该图是 Skia 离线对照，模糊为近似模拟，不是手机截图。Worker 测试用模拟 WebSocket 验证双向消息、打断与断开后的迟到帧，不调用上游。上述测试不证明真实设备的 GPU 合成、麦克风、服务商可用性、音质、回声抑制、蓝牙路由或持续帧率。此版本不支持后台通话、持久聊天历史或断线续传。
