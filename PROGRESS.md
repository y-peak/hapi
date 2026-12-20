# Peak Remote进度

## 2026-12-20 接手状态

- 项目分支为 peak-android。最近发布的安卓版本为 0.37.3-peak.30，版本码 2239。对应功能提交 b488e83a，发布提交 fd98f2a5。
- 已完成分支来源识别、单独确认归档、勾选后保留红色「移除同步」按钮。已在隔离环境验证原会话归档后分支可读。
- 已核对更新接口、安装包签名和摘要。小米真机完整流程待用户反馈。

## 2026-12-20 手机项目登记

- Mac 已部署 [项目登记](peak/project_sidebar.py) 和 [工作目录选择](peak/mac_workspace.py)。原四个项目已核对，Peak Remote 的桌面 ID 与接口 ID 通过本机映射关联。安卓安装包与 Hub 均未改动。
- 33 个离线测试通过。隔离的 Codex app-server 验证了空项目、重复创建和两个独立会话。线上手机接口重复提交同一 Peak Remote 后仍为四个项目，原有设置和项目 ID 保持不变。
- Mac 已经打开的窗口可能要重启应用才能加载新登记。未在用户真实项目栏创建测试项目。桌面升级后需复核设置格式和刷新行为。

## 2026-12-20 首页与 Mac 项目同步

- 已发布 0.37.3-peak.31（2242）。Mac 和 Hub 已部署项目索引，首页按项目折叠会话并使用 Codex 图标。清理首页显示的过期缓存时不删除 Mac 或 Hub 数据。
- 线上接口核对到 4 个项目、6 条会话，5 条已同步，1 条仅本地。35 项 Python 测试和 225 项 Android 首页与会话测试通过。已检查明暗预览、版本与签名，并经应用更新接口下载校验 APK。
- 待用户小米真机确认首页列表和折叠体验。

## 2026-12-20 Android 界面与动效（本地）

- 在 `android/app/src/main/kotlin/app/hapi/companion/` 下，`feature/home/HomeTopBar.kt` 和 `feature/settings/SettingsHubScreen.kt` 统一 Hub 菜单和设置图标。项目、聊天、文件和其他页面复用 `ui/components/ActionGlyph.kt` 与 `res/drawable` 里的操作图标。
- 首页保留会话卡片和边框。侧滑只展开一条，搜索和常规列表分别保存折叠状态。项目折叠时优先提示待回复。保留原有移除同步和 Mac 确认流程。聊天保留顶部指标与发送箭头，`ui/markdown/Markdown.kt` 对助手回答中单独成段的受支持文件链接显示卡片，沿用原文件查看器和路径规则。
- `ui/components/PeakAtmosphere.kt`、`PeakLandscape.kt` 保留本地 24 小时渐变和按日期估算的月相。星空、月光、湖面独立绘制，标题及在线标识固定。`feature/home/UpdateProgress.kt` 在首页底部呈现下载、校验与通过，使用实际传输状态，未改动更新校验规则。
- Debug 构建通过。工作区相关 1,364 项测试通过，含 `PeakInteractionTest.kt` 的 6 项回归。用虚构数据在 Robolectric 检查明暗与 1.45 倍字号，组件预览在本机 `localdocs/peak-ui-preview/`，未纳入 Git。
- 隔离目录仅用待提交代码构建也通过。完整应用测试中仅 `SocketIoClientTest.kt:378` 的重连事件顺序断言失败，实际多收到一次 engine-open。该项在原提交和本次代码上分别单跑均通过，未修改终端逻辑。保留工作区原有首页紧凑布局、测试和版本号改动。未推送或发版。小米真机仍需确认动效流畅度、手势和实际更新体验。

## 2026-12-20 已发布 0.37.3-peak.32（2244）

- 界面提交 30729e6d，Mac 提示转发 e5fd2042，安卓发布 b436f30a。包含上一轮预览的紧凑首页和大字号适配。GitHub 私仓 master 与 peak-android 已同步。线上从 peak.31（2242）升级，跳过本机预构建使用的 2243。
- `cli/src/codex/shared/projection.ts` 仅在当前主线程转发实时重连、模型变化及已确认的 MCP 界面发布提示。按 [Mac 桥接步骤](peak/README.md) 打包并原子替换，未打断已连接的进程。正在用旧版桥接的会话需下次重新附加才有新增的原生提示。安卓 `feature/chat/CodexNotices.kt` 可在旧连接中根据 Hub 会话摘要提示模型变化。
- 当前分支 CLI 类型检查通过，相关测试 453 项通过。部署基线 v0.37.3 加补丁后类型检查通过，451 项通过。两次均有 22 项可选集成测试跳过。安卓最终相关测试 1,141 项通过，Release 构建及签名检查通过。此前全量测试的终端时序问题见上节。
- 已从手机同一登录入口读取更新清单并下载 `/api/peak/apk/2244`，HTTP 200，7,661,435 字节，与本地包逐字节一致。包名 io.github.ypeak.remote，证书与线上旧包相同，SHA-256 为 `ac63b853d2701f7355618a536123f3ceaf56b49bcaa6b28d102fbdbb3bab7eee`。构建归档在外接盘 AndroidTools/peak32，混淆映射在 AndroidTools/peak-mappings/peak32.txt.gz。
- 小米真机安装、动画观感和真实 Codex 提示仍待验证。此次只更新 Mac 桥接可执行文件、安卓安装包和更新清单，未重启 Hub 或桌面会话。

## 2026-12-20 私有改造与语音部署

- 统一入口为 [部署与迁移](peak/deploy/README.md)。Mac 索引工作脚本、Hub 的 server.py、语音服务和 systemd 语音单元已与线上核对。补齐 Hub 与索引单元、通用 Nginx 规则、Mac 桥接构建、启动项、SenseVoice Small INT8 以及依赖和模型校验。未复制临时配对、下载地址或其他站点配置。
- 本机 ~/.hapi/peak/offline 为 Ubuntu 24.04 x86_64 的服务端离线包，7 个文件 SHA-256 校验通过。可通过 bundle.sh 重新生成。凭据、配对信息和历史数据需独立迁移。
- 隔离网络和目录中启动空白 Hub、索引及语音服务，首次与重复绑定、合成中文 M4A 转写、索引状态均通过。线上只读自检通过。Nginx 模板、systemd 单元、离线依赖、Mac 桥接重新构建、暂存启动项和 35 项 Python 回归已检查。未在全新服务器完整切换 DNS、证书或生产数据，未重载现有 Mac 启动项。
- 安卓仍为 peak.32。当前录音结束后转写，未更改声波动画、发送偏好或实现流式转写。

## 2026-12-20 上传恢复与安卓 peak.33（2245）

- 15:03 在服务器上用 root 校验独立的 Nginx 模板时，共用的五个临时目录属主变为 nobody，线上 www-data 无法写入请求体。外网 M4A 返回 Nginx HTTP 500。使用实际配置检查恢复目录属主和 0700 权限，未重启 Hub。用户已通过附件回传截图。约 6 秒与 39 秒合成中文录音经公网 Hub 成功转写。peak/deploy/check-nginx.sh 仅允许非 root 并隔离临时路径，实测线上目录属主、权限和 ctime 未变化。
- 9c384d4d 将录音声波改为读取真实峰值，转写独立显示进度，过滤网关 HTML 报错。90 项安卓测试通过，含明暗面板和 ApiError。已通过应用更新入口发布并登录回下载验证 0.37.3-peak.33（2245），SHA-256 e013008937bcd04f01ce12bfa85007ac5916dd115b5c2c5f4d0578565cfb1c51，包名、签名、版本与文件一致。小米真机音量阈值和录音仍待体验确认。
