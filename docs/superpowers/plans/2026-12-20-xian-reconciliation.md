# 2026-12-20 · 西安 /orange 对账记录

## 代码与部署边界

- [x] 以运维方已部署、同步的 [orange_live.py](../../../gateway/orange_live.py) 为准，移除未部署的 `gateway/orange.py` ASGI 原型。原件 SHA-256：`8a0fc9dac63e1b82d3c7dc61f84fe4606abdbab66fc96e19d0901cdf820ea76c`，Git blob：`1df24e298e6f0fb1e547cd6d94a81278a55defee`。
- [x] 排除私有配置及备份。宿主入口、配置和 Caddyfile 留在服务器；本轮未改服务、密钥、Worker 或 KV。见[部署和回滚说明](../../../gateway/README.md)。
- [x] 迁移协议及真实 TCP 回环测试。隔离临时配置和模拟上游，覆盖两种权限、独立限流、模式、历史首帧、上行掩码、二进制 JSON 转文字、错误脱敏、超时和拒绝路径。测试用空闲等待推进时钟，超长帧只发长度声明以验证拒绝时机，避免 Windows 上未读数据触发连接重置。

## 验证结果

- [x] 离线：网关 16 项，其中 TCP 六项连续跑 20 轮；工具 10 项；Worker 22 项；Android 14 套件、67 项，打包通过，Lint 仅 22 条 UseKtx 警告。
- [x] [西安独立实测](2026-12-19-orange-automatic-route.md)：深度和陪伴各测一次，均确认模式及初始化；标准模式独立客户端同一连接完成两轮文字和两轮合成语音，均有有效音频。未以备用站代测。
- [x] 在桌面以 Android Session / OkHttp 强制直连，同一套非静音 PCM 判定分别验证 `-PorangePrompt=short` 和 `-PorangePrompt=sentence`。完整句一次通过，另两次在初始化前关闭；单字三次收到文字但无音频。独立客户端随后初始化成功。未获取上游关闭元数据，不能从下游码推断原因。
- [ ] 真机 / Android 模拟器端到端验收：设备已断开，本机无可用模拟器。仍须验证实际录放音、打断、续连和切网表现。

## 发布检查

限定文件暂存后，核对原件摘要、`git diff --cached --check`、工作树和待发布历史的凭据模式扫描。确认两个远端分支都可快进，原子推送 `main` 与 `feature/orange-live`，再从 GitHub 读取两个分支的提交号核对。仓库同步不等于重新部署。
