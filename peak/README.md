# Peak Remote 私人会话索引

适用于单用户、单 Mac 和 HAPI 默认命名空间。请在受信任的个人 Hub 使用。配对令牌持有人能请求恢复本机索引中的会话。不要分享二维码。

- Mac 用户登录后启动 worker.py，每四秒通过 HTTPS 发送心跳，目录变化时上传未归档的用户会话 ID 和名称。没有名称时使用标题，可能含首条提问。17 秒未收到心跳即显示离线。
- 手机进入「Mac 会话」搜索并恢复。worker 仅接受当前索引中的 ID，通过本机 Codex 控制套接字加载，再交给 hapi attach。没有自动全量上传。重启 ChatGPT 后再同时使用桌面和手机，避免在独立的旧进程中并发编辑同一对话。
- 「移除同步」调用 Hub 归档和删除接口，保留标题和本机历史。此操作不会清理服务器历史备份、导出的附件或设备缓存。未发送的草稿不属于 Codex 历史。
- server.py 只监听回环端口 3016。将 /api/peak/ 经 HTTPS 反代到该端口，Hub 位于本机 3006。服务目录存放独立的 worker.key 和 titles.json。Mac 使用同一密钥，部署在 ~/.hapi/peak，依赖 websockets 17.4。密钥、凭证和签名文件始终留在仓库外。
- 在 peak 目录执行 python3 -B test_index.py 运行离线回归。真实恢复测试请使用独立的 CODEX_HOME 和虚构会话。

## 发布更新

使用已有签名配置构建 Android release，传入递增的 -PpeakVersionCode 和 -PhapiVersionName。用 apksigner 验证证书与已发布版本一致。先将签名包写入 /opt/peak-hapi/releases/版本号.apk（这里的版本号是数字 versionCode），再以原子替换方式发布同目录的 latest.json。字段为 code（整数）、name、sha256（小写十六进制）、notes。客户端进入已配对主页后检查，也可手动检查。下载安装包需要有效 Hub 登录，安装前核对哈希、包名、版本号和签名，最终由 Android 确认安装。

### 长会话恢复

Mac 桥接优先使用 ~/.hapi/peak/cli/bun-darwin-arm64/hapi。用 v0.37.3 的单独工作树应用 peak/bridge-timeouts.patch，在仓库根目录使用 Bun 1.4.4 执行 `bun install --frozen-lockfile --ignore-scripts --filter ./cli`，进入 cli 目录执行 `bun run scripts/build-executable.ts --outdir "$HOME/.hapi/peak/cli"`。该构建只用于 attach，不包含内嵌中继等资源，保留官方 hapi。长历史回放允许 60 秒等待元数据和消息确认。客户端首次连接超时后会检查本地运行记录并复用已分配的 Hub ID，无法确认归属时停止创建新副本。

### 共享启动与释放

完全退出 ChatGPT 后，使用 shared-desktop.command 启动，尝试让本机客户端直接连接同一用户的 Codex Unix 套接字。仅该进程使用此配置，不开放 TCP 端口。普通启动仍然可用。由于桌面端可能跳过默认共享选项，需要用真机确认桌面功能与当前版本兼容。

安卓 peak.4 的「释放」保留 Hub 消息。独立模式下只在唯一加载的线程空闲时停止并重新启动专用 daemon。共享启动器仍在运行时仅断开 HAPI 连接。其他会话有任务时不会强制停止。已移除原先的自动重试，避免用户释放后再次接管。

## 手机新建共享会话

将 mac_workspace.py 和 worker.py 一起安装到 Mac，重启索引进程后再升级 server.py。已配对的默认命名空间用户可以通过 /api/peak/mac 请求目录名、创建文件夹、注册原生项目和在选定位置启动会话。目录名和项目名按需经过 Hub，目录浏览不会上传文件内容。只允许从 ~/Documents/Codex 或用户主目录下的本机原生项目根开始浏览，不跟随符号链接，不列出隐藏目录、主目录下的 Library 和外接卷。这是选择工作目录的限制，具体会话的读写与执行权限仍由 Codex 控制。

Android 首页点「＋」打开 Mac 工作区。选中普通对话下的子文件夹后可将其设为 Codex 项目。新建对话会先命名并等待 Codex 保存会话，再连接 HAPI，不自动发送首条消息。无需在 Mac 上启动独立 Runner。其他运行器仍使用原有表单。

执行 python3 -B -m unittest test_index test_workspace 运行离线测试。
