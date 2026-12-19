# Peak Remote 私人会话索引

适用于单用户、单 Mac 和 HAPI 默认命名空间。请在受信任的个人 Hub 使用。配对令牌持有人能请求恢复本机索引中的会话。不要分享二维码。

- Mac 用户登录后启动 worker.py，每四秒通过 HTTPS 发送心跳，目录变化时上传未归档的用户会话 ID 和名称。没有名称时使用标题，可能含首条提问。17 秒未收到心跳即显示离线。
- 手机进入「Mac 会话」搜索并恢复。worker 仅接受当前索引中的 ID，通过本机 Codex 控制套接字加载，再交给 hapi attach。没有自动全量上传。重启 ChatGPT 后再同时使用桌面和手机，避免在独立的旧进程中并发编辑同一对话。
- 「移除同步」调用 Hub 归档和删除接口，保留标题和本机历史。此操作不会清理服务器历史备份、导出的附件或设备缓存。未发送的草稿不属于 Codex 历史。
- server.py 只监听回环端口 3016。将 /api/peak/ 经 HTTPS 反代到该端口，Hub 位于本机 3006。服务目录存放独立的 worker.key 和 titles.json。Mac 使用同一密钥，部署在 ~/.hapi/peak，依赖 websockets 17.4。密钥、凭证和签名文件始终留在仓库外。
- 在 peak 目录执行 python3 -B test_index.py 运行离线回归。真实恢复测试请使用独立的 CODEX_HOME 和虚构会话。

## 聊天页用量

安卓 0.37.3-peak.11 起，Codex 会话右上角的圆环显示当前上下文剩余 token，叠币显示账号周期剩余额度。点按分别查看明细和重置时间。账号接口仅返回额度比例，无法换算为精确 token 数。数据不可用时显示「—」。

部署时将 quota.py 与 worker.py 一起安装在 Mac 上，并更新 Hub 的 server.py。手机仅在聊天页处于前台时定期请求 /api/peak/quota。Mac 按需向本机 Codex 查询，向 Hub 回传剩余百分比、周期和重置时间，省略账号标识和登录凭证。Hub 仅在内存中短暂缓存查询结果。

## 发布更新

使用已有签名配置构建 Android release，传入递增的 -PpeakVersionCode 和 -PhapiVersionName。用 apksigner 验证证书与已发布版本一致。先将签名包写入 /opt/peak-hapi/releases/版本号.apk（这里的版本号是数字 versionCode），再以原子替换方式发布同目录的 latest.json。字段为 code（整数）、name、sha256（小写十六进制）、notes。客户端进入已配对主页后检查，也可手动检查。下载安装包需要有效 Hub 登录，安装前核对哈希、包名、版本号和签名，最终由 Android 确认安装。

### 长会话恢复

Mac 桥接优先使用 ~/.hapi/peak/cli/bun-darwin-arm64/hapi。用 v0.37.3 的单独工作树应用 peak/bridge-timeouts.patch，在仓库根目录使用 Bun 1.4.4 执行 `bun install --frozen-lockfile --ignore-scripts --filter ./cli`，进入 cli 目录执行 `bun run scripts/build-executable.ts --outdir "$HOME/.hapi/peak/cli"`。该构建只用于 attach，不包含内嵌中继等资源，保留官方 hapi。长历史回放允许 60 秒等待元数据和消息确认。客户端首次连接超时后会检查本地运行记录并复用已分配的 Hub ID，无法确认归属时停止创建新副本。

### 共享启动与释放

登录启动项 com.ypeak.peak-desktop 执行 start.sh，启动本机 Codex daemon 并在当前用户的 GUI 登录环境设置 CODEX_APP_SERVER_WS_URL。通过 Dock 启动的新进程可继承此地址。已有进程不会切换，已有自定义地址不会被覆盖。仅使用本机用户拥有的 Unix 套接字。该环境变量也可能影响同一用户下其他读取它的应用。桌面更新后若无法共享，保留 shared-desktop.command 供手动诊断。停用自动共享时，先撤销 start.sh 中设置地址的代码，再执行 launchctl unsetenv CODEX_APP_SERVER_WS_URL，并在任务结束后重新打开应用。

手机「释放」保留 Hub 消息，ChatGPT 运行期间仅断开 HAPI 连接。桌面关闭时只在唯一加载的线程空闲时重启专用 daemon。

## 手机新建共享会话

将 mac_workspace.py、worker.py 和 start.sh 一起部署到 Mac 后重启索引进程。默认命名空间的已配对客户端可经 /api/peak/mac 浏览个人目录和已挂载卷、创建文件夹、注册原生项目、在指定工作目录发起共享会话。目录名和项目名按需经过 Hub，浏览时不会上传文件内容。工作目录选择器排除隐藏目录、符号链接、系统和资源库等位置，每层最多显示 3000 项。不能直接以个人目录或卷的顶层启动任务。目录访问仍受 macOS 隐私设置约束，读取等待超过六秒会提示确认权限。目录选择范围不决定 Codex 在会话中的工具和文件权限。

Android 首页点「＋」，从「此计算机」浏览并选定仓库，或者从「选择项目」搜索、创建项目。每次新建项目绑定一个源文件夹。点击发送箭头时，手机先创建并连接共享会话，再通过聊天页发送首条消息。空输入时「开始对话」仅创建会话。其他运行器保留原有表单。

执行 python3 -B -m unittest test_index test_workspace 运行离线测试。

## 安卓 peak.9 会话管理

Mac 索引按原生最后活动时间排序，未同步会话和已同步会话在「全部会话」里共用这个顺序。左滑显示删除按钮，点击后默认只取消同步，清除该会话的手机附件缓存和 Hub 会话副本，保留 Mac 标题和记录。可通过「恢复」重新同步原生历史，未发送的草稿没有原生历史副本。手机附件缓存由 Android 管理，已发送图片的本机预览原图每个会话上限为 96 MiB。

同时删除 Mac 原记录需要明确勾选并再次确认。erase-request 仅签发绑定当前身份、会话 ID 和标题的 90 秒一次性凭证，erase 再校验并要求在线 Mac 通过原生 thread/delete 删除。忙碌会话不执行删除，Mac 拒绝后保留 Hub 副本。跨设备清理不具有事务性，网络错误后请先刷新。删除不会操作项目目录或既有备份。部署时先更新 Mac worker，再更新服务端，最后发布安卓包。

## Codex 会话分区与分支

安卓 0.37.3-peak.13 起，长按 Mac 索引中的会话可重命名、置顶、移动到已有分区或新建分区。置顶使用 Codex 的内置分区，取消后回到「最近」。在同一分区内沿用桌面顺序。手机选择「创建聊天分支」并确认后，Mac 通过 thread/fork 创建独立对话，再把新分支连接到 Hub。连接失败先刷新列表，避免重复创建。

部署时将 thread_actions.py 与 worker.py 放在同一目录，并更新 Hub 的 server.py。标题索引现在也会发送分区名称、标识和排序信息，分区信息仅在 Hub 内存中保留。重命名和移动不触发正文同步。编辑经本机 Codex 接口执行，索引只读访问 SQLite。运行 python3 -B -m unittest discover 检查离线用例。
