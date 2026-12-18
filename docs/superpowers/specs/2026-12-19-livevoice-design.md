# LiveVoice · 0.1 首版设计 / 2026-12-19

目标：一份可安装的 Android 调试 APK 和一份用户自行部署的 Cloudflare Worker。首选 Worker 代理 + 本地体验，而不是将上游密钥发给手机，也不让未配置的安装包卡在登录页。无子代理。不代为部署或索取真实密钥。

## 体验

- Kotlin + Compose 单 Activity，深色背景、暖橙焦点、留白和轻层次。首次启动复用用户提供的 Spin to Reveal 球面、眼睛、微点与涟漪着色器，改为橙色；拖动或点按旋转，收至聊天页。首次标记持久化，此后小宠物空闲眨眼呼吸、听时歪头、说话张嘴、触碰转动。在低端设备或渲染失败时以 Canvas 简化。保留用户的源包在本地，不公开分发原模板，借用角色而非抽卡业务。
- 顶部模型/音色，信息区随会话从问候转为可滚动的转写，连续同侧消息可折叠，长按删除粒子消散。底部以录音为主、文字为辅，按下膨胀、点击切换或长按上滑锁定，播放时可打断。应用操作共用 SoundPool 和缩放反馈，可关闭声音。提供玻璃四种视觉样式、七彩边缘、底部彩点和音量点阵、透镜 Tab、玻璃开关、堆叠菜单。按显示节拍绘制，不将着色器、波形逐帧状态扩散到列表；120 Hz 是目标，非未测量的承诺。
- 未配置显示本地预览，录音只显示本地音量，文字仅本地显示，绝不伪装成 AI。拒绝麦克风可打字。无后台录音，退出前台、断线或错误即释放资源。聊天仅存内存。

## 接入

- 手机保存 Worker HTTPS 根地址；应用访问令牌只保留在内存或由 Android Keystore 加密。鉴权后 GET /config 读取当前模型、音色；WSS /live 用 Authorization 连接。模型 ID 由服务端决定，App 不包含模型常量；切换音色下次建连生效。Worker 从配置读取上游 wss://api.wnykrlly.cn/v1beta/live、模型 gemini-4-live，使用 Secret 注入 key。只暴露安全元数据，不给客户端返回上游密钥或允许客户端指定上游 URL。单用户测试版，公开运营前需用户级鉴权与配额。
- setup 只允许服务端的模型与可用音色，等待 setupComplete 后上传单声道 16 kHz PCM16，接收 24 kHz PCM16，在独立音频线程播放。解析双向转写、轮次结束和 interrupted；打断清空旧音频。错误文本不含请求 URL 或密钥。无可用上游时可在本地验证界面及协议逻辑。

## 验收

运行协议及状态单元测试、Worker 本地测试和 Gradle assembleDebug，检查签名、包名、权限与产物；有可用模拟器才做安装启动测试。实际部署、真实上游音频和 120 Hz 测量按条件明确报告，不能将本地测试视作线上通过。

## 参考核对

- [Spin to Reveal](https://uimaxx.ing/gacha)：浏览器 414×890 观察，核验用户上传模板的片元与交互接口。只在终端产品集成；不把源码包和提取物加入 Git。
- [Liquid Glass](https://github.com/bilalgursen/liquid-glass/tree/main/src/components/liquid-glass)：Tabs、Switch、Menu、Button 的移动透镜、回弹与锚点。[Voice Glow](https://github.com/Jakubantalik/Libraries.dev/tree/main/packages/voice-glow/src)：音量包络与像素网格。[Keyline](https://github.com/keyline-icons/keyline-icons)：24 单位圆端点描边。[Transitions](https://github.com/Jakubantalik/transitions.dev) 与 [Bencho](https://github.com/cabralorenzo/bencho)：切换与粒子衰减。参考公开实现，原生重写，非 WebView。
- 逐项检查了所给 X 帖与站点入口；[Inspora](https://inspora.design)、[Figma](https://www.figma.com/design/BSDh5hOKuN9qnhm00WLiAQ/Community-X)、[Bluma](https://bluma.design)、[菜单](https://bestdesignsonx.com)、[消息](https://x.com/matteodotsui/status/2127423983351922744)、[长按](https://x.com/ozkanhancioglu/status/2126973093071724560) 等作为设计参考，不宣称获得未公开的源文件或付费资源。
