# Orange Live 0.6.0 automatic routing and Web orb implementation plan

**Goal:** Open the installed app without a route prompt or public configuration, prefer direct and use the existing Worker when unavailable. Use the Web admin sphere as the Android icon.

**Architecture:** Keep the preferred server separate from the active transport in `Session.kt`. Pin custom or paired connections. Only an unpaired official direct connection may switch to the official Worker, before sending business frames. Bind the ticket, configuration and context to the destination. Preserve the recorder, gated PCM and staged text across a switch. Use the existing developer page, accessible via seven taps. Render the existing `.orb` CSS into a transparent drawable and adaptive launcher foreground with a warm background.

**Stack:** Compose, Kotlin, OkHttp, Robolectric, Android adaptive icons, local Chromium.

- [x] Replace the old upgrade prompt assertions in `OrangeUiTest.kt` and `HistoryTest.kt`. In `DictationTest.kt` verify that an invalid 200 admission, socket failure and direct timeout start a single Worker attempt; 401/403/429, custom servers and manual Worker selection never redirect. Check that late callbacks cannot reopen a closed call or send a message twice. Run `:app:testDebugUnitTest` for the affected classes and confirm the old implementation fails.
- [x] Update `Session.kt`, `Chat.kt`, `Settings.kt` and `Language.kt`. Eliminate the route prompt, public settings row and stale troubleshooting copy; retain explicit developer overrides. Handle direct transport failures without retrying submitted messages. Bound the new fallback and microphone buffer together.
- [x] Read `.orb` from `worker/admin.mjs`, render locally, and use the result in `AndroidManifest.xml` and the about screen. Increment the build code without changing 0.6.0. Check adaptive crop and launcher package resource.
- [x] Run `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug`, validate the live route responses, scan before committing, package and verify signing and the upgrade. Preserve the previous APK and both server archives. No production infrastructure changes for this UI update.

## Build 7 acceptance evidence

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

**仍需现场或授权验收。** 西安需要可信服务器入口以备份、核对现有转发路径和专用令牌、部署并读取脱敏上游错误；生产管理页需所有者授权登录并做可恢复的音色顺序验证。真机仍需在系统触感开启时检查长按、全屏边缘、连续对话、打断延迟、移动网络切换和 15 分钟续连。不得以本表替代这些验收。
