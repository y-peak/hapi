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
