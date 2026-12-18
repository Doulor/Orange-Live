# Orange Live · Android 0.1.0

原生 Kotlin / Compose，最低 Android 8.0（API 26）。这是供个人侧载测试的 debug 包，不是商店发布包。手机不内置模型名、上游地址或供应商密钥。

## 首次使用

1. 安装 APK，点小橙或“开始对话”。全屏欢迎仅首次显示。主界面点击小橙可再次转动。
2. 未配置 Worker 时处于**本地预览**：点按录音后可看到本机麦克风的波形，再点停止；键盘消息只显示在本机，不会生成 AI 回复。首次录音需要系统授权。拒绝后仍可使用文字。
3. 联网模式：顶部模型或右上角设置 → 模型与连接，填 **Worker HTTPS 根地址** 和 **APP_TOKEN**，验证并保存。不要填写供应商的密钥。连接成功表明读到了模型配置；发起第一轮对话才会建立上游 WebSocket。
4. 开始会话时等待“正在聆听”再说话。点按切换麦克风；已授权后长按录音，上滑后松开锁定，点按停止。在线停止麦克风仍可接收回答；结束会话或切到后台会关闭连接、录音与播放。播放时可打断。更换音色后重新连接。长按气泡组删除整组，点按展开连续消息。
5. 设置中可切换四种玻璃风格、点阵、减弱动态效果、省电、声音、触感、双向转写和语音播放。隐私页可清空本机对话、移除访问令牌。聊天不落盘；联网时音频和文字会发往你的 Worker 和所配置的上游，服务方的数据保留策略需另行核实。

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

## 设计与验证边界

- 角色基于用户提供的 [Yogi Suria · Spin to Reveal](https://uimaxx.ing/gacha)，通过原生 TextureView + OpenGL ES 实现，改变球面色相与尺寸，表情响应语音，非抽卡页面。低内存或省电模式为 Canvas 近似绘制。
- 玻璃、流光和透镜感通过 Compose 渐变、路径、裁剪和缩放实现，不是逐像素的背景折射。动效参考 [Liquid Glass](https://liquidglass.onemorethink.dev/docs)、[Voice Glow](https://libraries.dev/voice)、[Keyline](https://keylineicons.com/icons)、[Bluma](https://bluma.design)、[Transitions](https://transitions.dev) 和 [Bencho](https://bencho.dev)。应用控件有反馈，系统键盘、系统权限框和静音状态由系统控制。
- 单元测试不证明供应商模型可用、真实通话质量或 120 fps。需用实际 Worker、有效额度与真实设备验证双向打断、蓝牙路由、长期稳定性、回声与功耗。此版本不支持后台通话、持久聊天历史或断线续传。
