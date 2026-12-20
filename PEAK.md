# Peak Remote

这是基于 [HAPI](https://github.com/tiann/hapi) 的非官方 Android 客户端分支，遵循 [AGPL-3.0-only](LICENSE)。上游同步基线为 `133b4f53`。原有许可和署名保留。

## 与上游的区别

- 独立应用标识 `io.github.ypeak.remote`，可与官方客户端分别安装和存储数据。
- 自适应山峰图标和简体中文配对引导。
- 离线与重连提示显示已持续的秒数。它从提示出现时开始，离开页面或切换状态会重新计时。它衡量客户端到 Hub 的状态，不代表电脑是否开机，也不修改重试策略。

## 连接

在自己信任的 HAPI 网页设置中打开伴侣应用配对，使用应用内扫码。手动连接时填写可达的 HTTPS Hub 地址和令牌。两款客户端共存时建议在目标应用内扫码，避免系统将配对链接交给另一款应用。不要分享配对二维码、令牌或私钥。

## 构建与更新

参见 [Android 开发说明](android/README.md)。使用 JDK 21、Android SDK 36，在 android 目录运行：

    ./gradlew :app:assembleRelease
    ./gradlew :app:testDebugUnitTest --tests '*ConnectionChromeTest*'
    ./gradlew :core:data:testDebugUnitTest --tests '*ReconnectPolicyTest*'

未配置签名时 Release 输出为未签名 APK。自行签名后安装，并保留原签名密钥以便升级。无需 Firebase 即可编译，原生后台推送需要自行配置。不要使用上游商店发布流程。

上述命令用于本地构建和测试。私有发布请按 [发布更新](peak/README.md#发布更新) 显式传入版本码和版本名。未传版本码时 Gradle 取源码下限与 Git 提交数的较大值，同一版本名可能生成不同版本码。安装过较高版本码的设备无法按正常更新流程降到较低版本码。

私有功能在 `hapi` 的 `peak-android` 分支开发，发布时同步到私有 `master`，`main` 留给上游同步。`hapi-bridge` 是单独的桥接构建工作树。跨机部署见 [私有改造与部署](peak/deploy/README.md)。
