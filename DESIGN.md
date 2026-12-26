# Peak Remote · 让待处理的会话先被看到

开发者在手机上找 Mac 会话、继续对话或处理询问。第一眼辨认项目、标题与正在等我的事，第二眼看设备和同步状态。工作台采用 [Material 3 自适应布局](https://developer.android.com/develop/ui/compose/layouts/adaptive/canonical-layouts)，借用 [Apple 的内容优先与安全区](https://developer.apple.com/design/human-interface-guidelines/layout)、[Fluent 图标对齐](https://fluent2.microsoft.design/layout)。保留已认可的聊天输入与滚动行为。

## 组件与尺寸

- Android 主线是 Compose。首页以 [PeakListTokens](android/app/src/main/kotlin/app/hapi/companion/feature/home/PeakListTokens.kt) 为准，[PeakDesign](android/app/src/main/kotlin/app/hapi/companion/feature/home/PeakDesign.kt) 消费角色。布局用 dp，字阶与行高用 sp。页面边距 pageInset 16，山景圆角 heroRadius 23，列表圆角 rowRadius 16，行高下限 rowMin 56，动作圆角 actionRadius 12。山景、分段栏、项目列共用左右基线，计数右对齐。图标 icon 24，独立热区至少 48。给恢复按钮留固定位置，标题最多两行，先折行再省略。
- titleSize / titleLeading 为 15/21；聊天正文与代码用 [HapiTypography](android/app/src/main/kotlin/app/hapi/companion/ui/theme/HapiTypography.kt)，常规正文 16/24、说明 12/16。阅读区沿用上限 752，避免会话气泡撑满宽屏。
- 新页面从 MaterialTheme.colorScheme 取背景、表面和文字，参照 [PeakStyle](android/app/src/main/kotlin/app/hapi/companion/ui/theme/PeakStyle.kt) 与 [Daylight](android/app/src/main/kotlin/app/hapi/companion/ui/theme/Daylight.kt)。自然主题保留逐时过渡，03:00 查暗底与月亮，12:00 查日景。危险色只给移除和删除，恢复与同步分开。已完成且已读不占标签位。
- iOS 用 HapiTheme.swift 与动态字体，44 pt 触控起点。网页沿用其主题，窄屏先保留输入和操作栏。两者需补对应渲染，Android 截图无法代验。

## 窗口与状态

小于 600 dp 保持单列。小于 340 dp 或字体比例大于 1.2 时避免将标题、状态和动作挤在一行。600–839 优先放宽正文，840 起且高度足够时新页面才考虑列表与详情并排。横屏高度不足 480 保留单任务视图，键盘与系统边距只消费一次。跨栏保留会话、草稿与阅读锚点。

恢复只影响所选行，折叠不跳转，过期问题不能显示待回复。同步完成不发任务完成提醒。左滑删除保留回退路径，连同 Mac 删除需再次确认。减少动态时用静态文案，长按选字和返回取消须保留。

## 验收

运行 `./design/check`，复测用 `./design/check --strict --base 改前报告目录`。见 [场景](design/visual.json)。Robolectric 运行真实项目组件，390 dp 日间、320 dp 凌晨与 1.4 倍字、两种展开状态，另有 412 dp 明暗输入组件和项目标题断言。核对空项目、恢复按钮、输入中止图标。此处是组件画布。涉及切后台、软键盘、手势取消、长按选字或同步，另用隔离会话在设备上走通并录屏。首页以外按修改组件扩展测试。
