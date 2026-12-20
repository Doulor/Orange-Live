# Orange Live 0.6.0 automatic routing and Web orb implementation plan

**Goal:** Open the installed app without a route prompt or public configuration, prefer direct and use the existing Worker when unavailable. Use the Web admin sphere as the Android icon.

**Architecture:** Keep the preferred server separate from the active transport in `Session.kt`. Pin custom or paired connections. Only an unpaired official direct connection may switch to the official Worker, before sending business frames. Bind the ticket, configuration and context to the destination. Preserve the recorder, gated PCM and staged text across a switch. Use the existing developer page, accessible via seven taps. Render the existing `.orb` CSS into a transparent drawable and adaptive launcher foreground with a warm background.

**Stack:** Compose, Kotlin, OkHttp, Robolectric, Android adaptive icons, local Chromium.

- [x] Replace the old upgrade prompt assertions in `OrangeUiTest.kt` and `HistoryTest.kt`. In `DictationTest.kt` verify that an invalid 200 admission, socket failure and direct timeout start a single Worker attempt; 401/403/429, custom servers and manual Worker selection never redirect. Check that late callbacks cannot reopen a closed call or send a message twice. Run `:app:testDebugUnitTest` for the affected classes and confirm the old implementation fails.
- [x] Update `Session.kt`, `Chat.kt`, `Settings.kt` and `Language.kt`. Eliminate the route prompt, public settings row and stale troubleshooting copy; retain explicit developer overrides. Handle direct transport failures without retrying submitted messages. Bound the new fallback and microphone buffer together.
- [x] Read `.orb` from `worker/admin.mjs`, render locally, and use the result in `AndroidManifest.xml` and the about screen. Increment the build code without changing 0.6.0. Check adaptive crop and launcher package resource.
- [x] Run `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug`, validate the live route responses, scan before committing, package and verify signing and the upgrade. Preserve the previous APK and both server archives. No production infrastructure changes for this UI update.

## 2026-12-20 西安上线后验收（北京时间）

**当前默认线路为西安直连，Cloudflare 为备用。** 运维方已部署 [西安模块](../../../gateway/orange_live.py)，见[部署和回滚说明](../../../gateway/README.md)。下面只计入 `https://api.wnykrlly.cn/orange` 的请求，不含 Worker。原先的自动回退结果保留为历史记录。

| 检查 | 取票 | 初始化（含取票） | 结果 |
| --- | ---: | ---: | --- |
| 02:39:51 起，deep | 143 ms | 4,171 ms | WSS 101，模式回显、提前 setup 和 `setupComplete` 均确认 |
| 02:39:56 起，companion | 119 ms | 1,754 ms | WSS 101，模式回显、提前 setup 和 `setupComplete` 均确认 |
| 标准，Android Session / OkHttp，完整句 | 317 ms | 1,763 ms | 一条文字帧，144,000 字节 PCM，49,299 个有效采样点，5,588 ms 完成 |
| 标准，约 14:37 / 14:45，Android Session 完整句复测 | 859 / 357 ms | 未完成 | 两次 WSS 101、提前 setup 已确认，分别在 3,038 / 2,678 ms 内、`setupComplete` 前收到下游关闭码 1000；未发文字、未联系备用。仅凭下游码不能判断上游原因，须按时间查网关 `profile=standard` 上游关闭记录 |
| 标准，14:46:39，Python 独立对照 | 420 ms | 3,882 ms | 同一西安入口、Kore、zh-CN，3,173 ms 收到 101，随后收到 `setupComplete`，未发文字。非同一连接，无法排除出口或上游的间歇性差异 |
| 标准，Android Session / OkHttp，单字 | 448 / 284 / 388 ms | 1,748 / 2,008 / 1,944 ms | 三次均有文字，均为 0 字节 PCM，**未通过音频验收**。第三次逐帧观察未见 `inlineData`，不能据此断定原因 |

**同一条标准连接，Python 合成输入**：111 ms 取票，2,897 ms 完成初始化。四轮全部有输出转写、有效 24 kHz PCM 和 `turnComplete`，无中断事件，无换站。下表计时从发送文字或合成音频流结束开始，不是从人声停顿到扬声器播放的延时。

| 轮次 | 输入 | 首段有效音频 | 回合结束 | PCM 字节 | 最长音频收包间隔 |
| --- | --- | ---: | ---: | ---: | ---: |
| 1 | 单字提示 | 697 ms | 1,416 ms | 37,440 | 206 ms |
| 2 | 完整句提示 | 652 ms | 3,133 ms | 120,962 | 234 ms |
| 3 | 普通话合成 PCM 16 kHz | 845 ms | 9,224 ms | 402,240 | 585 ms |
| 4 | 普通话合成 PCM 16 kHz | 889 ms | 10,779 ms | 475,202 | 575 ms |

Android 检查使用电脑上的 Robolectric，强制 `direct`，一旦请求备用就失败。真机在验证前断开 ADB；本机没有 Android 模拟器。**未验证**真机连续播放的流畅度、麦克风和打断延迟。不能把收包间隔等同于扬声器卡顿。手机端和 Python 的单字结果有差异，保留两个提示分别复测，不放宽有效 PCM 门槛。

```powershell
.\gradlew.bat -I tools/route-smoke.gradle -PorangeRoute=direct -PorangePrompt=short :app:testDebugUnitTest --offline
.\gradlew.bat -I tools/route-smoke.gradle -PorangeRoute=direct -PorangePrompt=sentence :app:testDebugUnitTest --offline
```

## Build 7 acceptance evidence (historical, before Xi'an rollout)

- The prior client failed 8 of the 29 selected checks. The complete updated offline suite passed 63 tests with no skips. Lint reported 21 UseKtx warnings, no errors. The packaged icon uses the Web orb, a background and a monochrome layer.
- A separate opt-in Robolectric check used the Android Session with the real public endpoints and a synthetic keyboard message, no microphone or saved credentials. Direct returned HTTP 200 without a ticket at 512 ms. Backup returned a ticket at 3,063 ms, setup completed at 10,252 ms and a reply was observed at 11,626 ms. Exactly one user message was submitted. This is not a device latency test.
- On the restored Worker, one synthetic Mandarin PCM run completed two turns in deep mode on one socket and recalled the first answer. A standard PCM test timed out; standard text-to-audio had worked. Companion still closed before setup. No evidence of provider policy or key status can be inferred from a generic close.

## 2026-12-20 复验（北京时间）

**手机实装。** 00:07 在 vivo V2425A 的用户 0 上，以同签名覆盖安装 `cec6e5e` 的第 7 版。安装前校验第 6 版摘要并确认应用不在前台、未录音。安装用时 20.09 秒；读回版本为 0.6.0（7），手机、交付文件和复验构建的 APK SHA-256 均为 `e915b48926ae44e8279d40d4c4deeca8a2addd11af1e943e68a8aaa79f932fe1`。冷启动 912 毫秒，应用在前台且未录音。系统触摸反馈为关闭状态，未修改系统设置。未检查用户聊天记录，未使用真机麦克风。

**生产环境。** 本轮实测时 Worker 100% 流量指向 `cb878d1e-fe13-4b0f-b26d-f5db6c1ef54d`，脚本标识与此前的 `c53233dc-a6d4-462c-be5b-298546b19c5a` 不同。本轮未发布、回滚或修改 KV，不能把本地源码包当成当前生产版本的备份。西安 `POST /orange/session` 返回 200 HTML，不是票据。单独验收西安时，工具在准备改用 CF 时失败，未请求备用站。管理页返回 200，未登录的管理配置接口返回 401。这不代表已验证登录后的写入、恢复或上游探测。

**完整回合。** 下面是电脑发往公开服务的合成短句，不是手机录音或扬声器测试。此前首包检查可被 2 字节单采样点误触发，旧的首包成功记录不代表完整音频回合。

| 检查 | 取票与初始化 | 同一条连接的结果 |
| --- | --- | --- |
| Android Session（Robolectric，标准） | 470 ms 直连无票据；2,769 ms CF 有票据；9,200 ms 初始化完成 | 发出 1 条文字帧；收到文字、36,482 字节 PCM、10,186 个有效采样点及结束帧，总计 12,241 ms |
| Python → CF 标准 | 5,481 ms 初始化完成 | 发出短句后 1,402 ms 首段 PCM，1,912 ms 回合完成，42,240 字节、9,180 个有效采样点 |
| Python → CF 深度、陪伴 | 两者均取票成功、WSS 101 | 均在 `setupComplete` 前收到 1011，未通过，不推断上游拒绝原因 |

### 复现方法

在项目根目录操作。Python 检查使用 Python 3.11+、websockets 15。Android 检查需完整的 Android 源码、依赖和本地字幕资源。普通 Gradle 构建不加载联网测试。只有以下显式联网检查消耗服务配额；Gradle 的 `--offline` 只限制依赖解析，不会拦截测试代码的请求。

```powershell
# 离线反例：过短、全静音、单次尖峰、错误采样率、中断、未完成和跨回合拼接
python -m unittest tools.test_live_smoke
.\gradlew.bat -I tools/route-smoke.gradle -PorangeRoute=auto :app:testDebugUnitTest --tests live.orange.PublicRouteCheck.offlineAudioEvidence --offline

# 显式联网：auto 接受任一成功路径；direct 禁止备用；backup 必须实际发生直连到 CF 的切换
.\gradlew.bat -I tools/route-smoke.gradle -PorangeRoute=auto :app:testDebugUnitTest --offline
python tools/live_smoke.py worker --mode standard --text
python tools/live_smoke.py worker --mode deep --text
python tools/live_smoke.py worker --mode companion --text
```

单次回复须收到 `turnComplete`，包含至少 4,800 字节 PCM16（24 kHz 单声道 100 ms），且至少 240 个采样点的绝对幅值达到 128。空回合边界不计，遇到中断、短回合或静音即失败；不保存语音、正文或凭据。该门槛检查有效信号，不判断语义、自然度或听感。普通回归另跑：Android 63 项、Worker 22 项、Python 19 项均通过；Lint 无错误，21 条 UseKtx 警告。

**仍需现场或授权验收。** 西安已由运维方部署并提供回滚备份，上线后直连结果见本文首个验收表。备用 Worker 生产管理页仍需所有者授权登录并做可恢复的音色顺序验证。真机仍需在系统触感开启时检查长按、全屏边缘、连续对话、打断延迟、移动网络切换和 15 分钟续连。不得以本表替代这些验收。
