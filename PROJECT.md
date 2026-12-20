# Peak Remote

主会话为「App 开发与产品优化」，负责安卓客户端、Mac 端与 Hub 的会话协作和发布。

## 文件与分工

- [PEAK.md](PEAK.md) 介绍客户端差异，[peak/README.md](peak/README.md) 记录私有索引、同步协议和更新步骤。
- 安卓应用位于 android/，主要页面在 app 模块的 feature/home、feature/sessions 和 feature/chat。CLI 在 cli/，Hub 在 hub/。
- peak/worker.py 负责 Mac 本机操作，peak/thread_actions.py 读取侧栏，peak/server.py 负责手机请求。部署凭据在仓库外。

[进展](PROGRESS.md) · [下一步](ROADMAP.md) · [决策记录](DECISIONS.md)

- [私有改造清单和部署入口](peak/deploy/README.md) 覆盖 Mac、Hub、索引、安卓更新与语音服务。
