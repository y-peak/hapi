# Peak Remote 部署与迁移

使用私仓完整克隆。换开发工具时，先读根目录 PROJECT.md、PROGRESS.md 和本页。开发工具只负责执行脚本，已运行的服务不依赖开发工具。仅更换编辑器或智能助手时，无需重装服务。

| 组件 | 私有改造和恢复入口 |
| --- | --- |
| 安卓 | android/，签名及升级流程见 [发布更新](../README.md#发布更新) |
| Mac 会话共享 | peak/ 下的 Python 脚本、start.sh、install_agent.py、deploy/mac.py |
| Mac 私有 CLI | deploy/bridge.sh 固定 0.37.3 基线，叠加 bridge-timeouts.patch 和 e5fd2042 的 Codex 进度补丁 |
| Hub | 官方 Linux 0.37.3 二进制，配套 peak/server.py、独立的 peak-index、peak-desktop 单元和 Nginx 路由 |
| 语音 | [服务源码](../voice/voice.py)、模型锁定文件、安装和 Hub 绑定脚本 |

## 准备服务器安装包

当前支持与线上一致的 Ubuntu 24.04 x86_64、Python 3.12、systemd。需预装 python3-venv、python3-pip、curl、iproute2、nginx。用普通用户在相同平台准备资源，安装时再用 root。请使用绝对路径。

```sh
bash peak/deploy/bundle.sh /path/to/offline
bash peak/deploy/verify.sh /path/to/offline
```

已有包时跳过下载。包内只有 hapi、model.int8.onnx、tokens.txt 和 wheels/。在新主机复制仓库和此目录即可离线安装上述服务。可从可信的 HF_ENDPOINT 和 PIP_INDEX_URL 下载，模型固定到特定提交，二进制、模型、词表和 Python 包都校验 SHA-256。升级版本需同时更新锁定值。其他架构需重新选择二进制和 wheel。

## 全新服务器

仅用于空主机，脚本检测到既有服务目录、单元或端口占用会停止。将示例地址换成配有可信证书的实际公网地址。

```sh
sudo bash peak/deploy/server.sh https://hub.example.com /path/to/offline
sudo systemctl is-active peak-hapi peak-index peak-desktop peak-voice
sudo python3 peak/voice/connect.py check
```

首次启动会创建新的 Hub 身份、索引配对密钥和语音凭据。四项服务分别只监听本机 3006、3016、3017、18752。脚本不会接管已有网站、签发证书或修改防火墙。将 peak-map.conf 安装至 Nginx 的 http 上下文，将 peak-routes.conf 放入对应 HTTPS server 块。使用专用域名，未匹配的路径返回 404。当前配置只放行 App 需要的接口，Web 管理通过 SSH 隧道访问。已有共享站点应沿用其私有请求头清理规则，避免透传其他站点凭据。

```sh
sudo install -m 644 peak/deploy/peak-map.conf /etc/nginx/conf.d/peak-map.conf
sudo install -m 644 peak/deploy/peak-routes.conf /etc/nginx/snippets/peak-routes.conf
# 在目标 HTTPS server 内加入 include /etc/nginx/snippets/peak-routes.conf;
sudo nginx -t && sudo systemctl reload nginx
```

新 Hub 需要重新配对。通过 SSH 隧道连接本机 3006 登录，按 [配对说明](../../PEAK.md) 添加手机。Mac 的 ~/.hapi/settings.json 需有 apiUrl 和 cliApiToken。通过受信任的 SSH 通道将 /var/lib/peak-index/worker.key 安装至 Mac 的 ~/.hapi/peak/worker.key，权限 0600。不要把密钥写进命令行、仓库、聊天或安装包。

## 保留历史的换机

1. 先在新机校验安装包。安排空闲窗口，暂停写入，停止旧机 peak-index、peak-desktop、peak-hapi 和 peak-voice。保留旧机作为回退，不让两个 Hub 同时写入。
2. 通过加密通道完整备份 /var/lib/peak-hapi、/var/lib/peak-index、/opt/peak-voice/token 和 /opt/peak-hapi/releases。包含数据库及 WAL、附件、Hub 身份、凭据、索引配对、更新包和清单。不要把这些数据混入通用离线包。保留 Mac 的 ~/.codex、~/.hapi、源码目录和原安卓签名材料。
3. 在空白新机按上节安装，暂不开放公网。停止四项服务，分别将刚生成的目录和 token 移到受限的临时备份位置，再把旧数据恢复到原路径。两个 /var/lib 目录归新机 peak-hapi 用户与组，语音 token 归 root 且权限 0600，发布目录保持服务可读。确认 /etc/peak-hapi.env 的地址。旧 Hub 凭据和旧语音 token 必须配套。
4. 启动四项服务，执行下方自检。恢复 TLS 和域名。如果地址变化，更新 Mac 和手机连接地址。手机验证登录、Mac 在线、项目索引、合成语音和更新下载，确认 APK 的版本、摘要和原签名。失败时停止新机服务，恢复旧地址和旧服务。切换期间避免产生两套新记录。

## Mac 部署

Apple Silicon，安装 ChatGPT、Bun 1.4.4 和可迁移的独立 CPython 3.12（本机实测 3.12.16）。安装需要 Xcode 命令行工具、pip、完整 Git 历史和依赖下载。使用包含 bin/python3.12 和 lib/python3.12 的独立发行包，例如解包后的 python-build-standalone install_only。验证发行包的上游校验值。若安装命令使用其他 Python 3.12，可显式传 --source 指向独立发行包根目录。普通 venv 仍引用原解释器，不能代替独立运行目录。

```sh
bash peak/deploy/bridge.sh "$HOME/.hapi/peak-build"
stage=$(mktemp -d)
python3.12 peak/deploy/mac.py "$HOME/.hapi/peak-build" --stage "$stage"
# 在配对后和空闲时执行。先备份 ~/.hapi/peak 和用户索引启动项。
python3.12 peak/deploy/mac.py "$HOME/.hapi/peak-build" --activate
/usr/bin/python3 -B peak/install_agent.py --check
launchctl print "gui/$(id -u)/com.ypeak.peak-index" | grep 'program ='
```

#### 已有安装怎样避免重复 Python

在已有 Mac 上，先从仓库根执行只读检查。使用工作室入口时，可将下例中的 `/usr/bin/python3` 替换为 `"$HOME/.local/bin/peak-python"`。后文的 `INDEX_PYTHON` 指检查通过的本机索引程序，运行前确认路径与本机预期相符。

```sh
/usr/bin/python3 -B peak/install_agent.py --check &&
  INDEX_PYTHON=$(/usr/bin/plutil -extract ProgramArguments.0 raw -o - "$HOME/Library/LaunchAgents/com.ypeak.peak-index.plist")
```

- 已经迁到 `PeakRuntime/3.12.x/bin/PeakStudioPython` 的索引，试装和正式更新均保留原来的版本、目录与启动参数。只有原登录项明确选择了它，才会复用。安装器核对文件所有者、权限、实际路径、签名、动态库以及隔离导入结果。保留索引自己的 `libs/websockets` 17.4，验证通过的正式更新跳过重复安装。已存在且内容相同、可以执行的 hapi 文件保留原位。
- 共享入口缺失、路径被重定向、校验不通过或安装期间登录项发生变化时，停止并核对原配置。不要删除登录项后重试。全新安装和原本就用独立目录的 Mac 继续使用 `~/.hapi/peak/python-3.12/bin/python3.12`，不会扫描并自动选用其他项目的 Python。
- 使用 `--stage` 时始终指定独立的空目录。共享模式的试装目录只在当前 Mac 验证，引用现有解释器，不能作为完整的离线发行包。`--check` 不会加载服务。`--activate` 和实际安装会重载指定启动项，需先备份并避开正在使用的任务。
- 更新启动项不会改变既有连接的权限归属。需要切换某一条时，先查对应 Mac 任务、待确认输入、消息队列和原绑定。确认旧连接已退出才从索引恢复原会话。遇到长会话超时，先核对实际进程、原绑定、连接日志和手机收发，避免再次发起恢复。不要批量撤销同名授权。

#### 仅迁移现有索引服务

1. 保留已配对的 `~/.hapi/peak`、原 `com.ypeak.peak-index.plist` 以及旧工作文件的私有备份。确认没有正在进行的恢复或归档。需要更新工作文件时，先验证共享入口和本机 `libs/websockets` 17.4。离线包须单独校验 SHA-256，排除配对文件。
2. 对已通过检查的共享安装，使用 `"$INDEX_PYTHON" -B peak/install_agent.py`。原独立安装可以用 `/usr/bin/python3 -B peak/install_agent.py --source "$stage/python-3.12"`，独立发行包应提供解释器、标准库和动态库。已验证的旧程序要保留以便回退。两种入口均禁用用户环境和 site 初始化。
3. 运行上述 --check 和 launchctl 进行检查。手机进入新建对话，选择项目，再分别点进 Codex 文件夹与外接盘。首次使用新路径时，macOS 可能分别询问对文稿和可移动宗卷的授权。只允许需要的目录。初次加载只返回项目和位置，显式点进文件夹才列目录。默认新对话的工作目录仍为 ~/Documents/Codex。
4. 若 bootstrap 失败，脚本尝试恢复旧启动项。若启动后需人工回退，先用 launchctl bootout 卸载该索引任务，还原已备份的 plist 和 mac_workspace.py，核实原解释器仍有效，再用 launchctl bootstrap 加载。整个过程不停止 Codex 共享守护进程。运行 `cd peak && python3.12 -B -m unittest discover` 验证离线回归。

完整部署时可在 mac.py 命令后追加 --tunnel SSH别名，生成本机 43061 到远端回环 3006 的隧道，主机、用户和密钥由 ~/.ssh/config 指定。先确认别名可免交互连接且主机指纹已验证。未指定时不变更隧道。安装会更新桌面和索引启动项，不强停已有 Codex 会话。Mac 本地项目和原生会话仍位于 Mac。

## 单独部署语音与自检

```sh
sudo bash peak/voice/install.sh /path/to/offline
sudo python3 peak/voice/connect.py check
sudo python3 peak/voice/connect.py check --sample /path/to/synthetic.m4a
```

省略安装目录参数时在线下载。安装会重启语音服务，保留已有 token。bind 只在 Hub 的兼容转写配置为空时写入，遇到其他配置会停止。check 只测试，不修改设置。默认合成静音 WAV 检查协议，额外的中文合成录音用于确认实际识别。仅输出字数。

### 分段语音和反馈归档（peak.35 起）

- peak.36 起普通聊天点对号只将最终转写填入可编辑草稿，再点箭头按原发送策略提交。录音时隐藏中间文字，问题卡片仅填入对应备注。小米输入法只提供文字。App 自带录音在 Peak 兼容服务下优先用 16 kHz 单声道 PCM，每约 2 秒向 /api/peak/voice 发送增量。服务器 voice_stream.py 对短暂停顿切段，累计稳定部分，滚动重识别尾段。最长 5 分钟。2026-12-23 起，线上由 Mac 的 Qwen3-ASR-1.7B 按常用词表识别。手机的整段重试仍由同一个模型处理。录音期间持续处理，客户端只采用最后一次返回的完整文本。弱网时可能积压，分段失败回退为普通整段 WAV 上传，录音器不兼容时回退为 M4A。
- 旧服务器需将 server.py 与 voice_stream.py 同时放入 /opt/peak-hapi，维护窗口重启 peak-index。已有 /api/peak/ 反代无需改变。只对已配对默认命名空间开放，Mac 拉取和确认使用单独的 worker.key。生产检查仅使用合成录音。
- 语音消息使用本次 App 进程内的消息 ID 和录音 ID 映射，约 30 分钟内评价。手机只在内存中暂存分段录音以便网络失败时整段重试。服务器 /var/lib/peak-index/voice 暂存原音、转写与分段位置。准确立即清理，未反馈约半小时清理。不准确会排队，Mac 离线时保留至确认。迁移备份要按私人录音的敏感程度保护该目录。系统听写、普通整段回退和没有关联消息的备注不会出现录音评价。
- Mac 在配对后运行下列命令。登录后每 30 秒拉取，已写入的内容回读核对，确认后服务器删除。外接盘可能受 macOS 后台写入限制，默认使用用户目录。用 launchctl 查看 com.ypeak.peak-voice-archive，检查 ~/.hapi/peak/voice-archive.status 和实际文件。每条在日期与时间编号目录中保存 original.wav、transcript.txt、correction.txt。在最后一个文件中填写正确拼写，不改动原文，不自动训练模型。归档后可自行删除样本目录。

```sh
mkdir -p -m 700 "$HOME/Peak-Voice"
/usr/bin/python3 peak/deploy/archive.py "$HOME/Peak-Voice"
```

### Mac 千问听写

共享语音入口继续校验原凭据。服务器解码到单声道 16 kHz PCM，通过仅限本机服务组的 Unix 套接字及 SSH 反向转发到 Mac 登录用户的私有套接字。两个 App 共享 18 个热词。Mac 不可达时返回 503，保留文字输入。无旧模型自动回退。分段缓存和明确反馈的归档规则不变。

- 在外接盘 03-AI/Models/ASR/PeakVoice 建立 Python 3.12 的 env，使用 peak/voice/mac-asr.lock。放置 [固定权重](https://huggingface.co/mlx-community/Qwen3-ASR-1.7B-4bit/tree/78a389c776a5483b2d0d4ea5494e11012e0d6159) 到 Qwen3-ASR-1.7B-4bit，复制 mac_asr.py 与 hotwords.txt 到 PeakVoice。词表每行一项，改完重启 com.ypeak.qwen-asr 生效。
- 复制 qwen_link.py 至登录用户的 ~/.hapi/peak，目录权限 700。用 setup_mac_asr.py 传入已有 SSH 目标和私钥路径，主机须已信任。当前转发要求目标可写 /run、切换套接字组为 peak-voice。使用 launchctl bootstrap 加载 com.ypeak.qwen-asr 和 com.ypeak.qwen-link 两个登录项。断线只回收已拒绝连接的旧套接字。不要把主机、密钥、生成的 plist 提交到仓库。
- 基础安装脚本部署旧服务。迁移时同步 peak/server.py 并重启 peak-index。将 qwen_bridge.py 和 connect.py 放入 /opt/peak-voice，将 qwen.conf 放入 /etc/systemd/system/peak-voice.service.d/。先核对 Mac 转发和权限，执行 systemctl daemon-reload 和 systemctl restart peak-voice。用 python3 connect.py bind --engine qwen3-asr-1.7b 切换，再以 check 同参数验证。现网连接工具文件名为 connect_qwen.py。安装后勿重复运行基础安装脚本。
- 离线测试在 peak/voice 下用已安装 av 和 numpy 的环境运行 python3 -B -m unittest test_qwen_bridge。线上只用合成 WAV 分段及 M4A 整段验证。紧急手动回滚需移走 qwen.conf、重载 systemd 并重启 peak-voice，再执行 python3 connect.py bind --engine sensevoice-small。

旧版模型来源见 [固定版本](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07) 和 [SenseVoice](https://github.com/QwenAudio/SenseVoice)。外部分发前核对模型许可。

### 单独检查 Nginx 模板

用普通用户在 Ubuntu 执行 `bash peak/deploy/check-nginx.sh`。脚本隔离前缀、PID、日志与五个临时目录。不要在生产机上用 root 对临时配置执行 `nginx -t -c`。即使没有 reload，Nginx 也可能按临时配置的默认用户重设线上请求体目录属主，导致较大的附件和语音请求返回 500。正式站点仅检查实际生效的完整配置，并确认工作进程用户可写 client_body_temp_path。上线验收需包含超过内存缓冲区的合成录音或测试附件。

## Mac 主屏幕共享与安卓远控

安卓 0.37.3-peak.43 起，首页的「远控」与「会话」并列。开发指令通过现有同步会话发送，可单独使用。画面和桌面操作需要另外开启 Peak Desktop。交互参考 Sharkode 的手机接管场景，使用本项目的原生实现。无需注册第三方账号。peak.47 和 Peak Desktop 1.4 支持 Mac 主屏幕、可见窗口和用户允许的其他显示器。

### 部署

1. Hub 的 peak-index 需要同一版本的 server.py、remote.py、voice_stream.py。已有部署先备份，放入 /opt/peak-hapi 后重启 peak-index，复查原会话索引。已有 /api/peak/ 反代可用。保持 HTTPS，禁用请求体与响应体日志，不要交给会缓存私有内容的代理。
2. 在已完成 Peak 绑定的 Apple Silicon Mac 上使用 macOS 14 或以上版本和 Swift 命令行工具，运行 `bash peak/desktop/build.sh`。首次构建从 [WebRTC 预编译包](https://github.com/stasel/WebRTC/releases/tag/159.0.0) 下载 macOS 框架，按 [脚本](../desktop/webrtc.sh) 中的 SHA-256 校验并缓存，构建时带入许可证。默认安装至 `~/Applications/Peak Desktop.app`。本地临时签名仅供自用，重新构建后 macOS 可能要求再次授权。沿用当前用户的 Hub 及 worker.key，常规打开应用时默认不共享。
3. 打开 Peak Desktop。仅查看需要屏幕录制权限。要操作电脑，先勾选「允许手机操作电脑」，并按系统提示授予辅助功能权限。macOS 提示退出重开时，重开后再点「开始共享」。保持窗口打开，可以切换到其他应用。从 peak.44 起，只需在手机首次配对时扫描 Hub 二维码。Mac 开始共享后，在同一主账号手机上打开「远控」会尝试连接。旧 Mac 面板的 8 位码仅供 peak.43 使用。常规模式最多共享 4 小时，限时只读模式最长 12 小时。锁屏、休眠、切换用户、停止共享和关闭窗口会终止共享。
4. 主屏幕上的窗口和通知可能出现在手机上。中转画面、声音、文件和指令走分段 HTTPS，服务器能读取中转内容。直连的视频数据在设备之间传输。请只连接可信 Hub。同一 Hub 默认命名空间主账号已登录的设备共享远控资格，同时只接入一个查看者。切后台或离开远控页会暂停接收和录音，返回会尝试恢复。手动断开后不会自动恢复，点「连接」重新查看。彻底关闭请在 Mac 点「停止共享」。

### 一次配对与断线恢复（peak.44）

- 先更新 peak-index 的 server.py 和 remote.py，再发布客户端。手机请求先由本机 Hub 验证登录身份，再核对默认命名空间和 /var/lib/peak-hapi/owner-id.json 中的主账号。缺少所有者信息会拒绝访问。Mac 端仍通过独立的 worker.key 身份验证，手机不持有这项凭据。
- Mac 本地控制共享、录屏和辅助功能许可。优先尝试局域网直连，也可通过可信 Hub 中转。App 允许截图，包括全屏画面，截图分享前请遮住敏感内容。
- 安卓单次远控请求超时为 4.5 秒，短于中转端 12 秒的查看连接有效期。远控页在前台会重试同一次共享，短暂中断后最多等待约 45 秒。失去画面时清空点按权限和未确认动作，不重发电脑操作。如果 Mac 重新开启了另一轮共享，点「连接」确认。
- 右上角「教程」加载 [离线练习](../../android/app/src/main/assets/peak-remote-guide.html)，可在浏览器独立打开。模拟数据不访问真实摄像头、麦克风或远控接口。

### 使用

- 在「发给 Codex」选择已连接会话。语音点对号转为草稿，确认后才提交，忙时排队。目标由所选会话决定，不依赖当前显示的窗口。若原副本已失效，需重新选择。会话切换不改变正在显示的 Mac 桌面。
- 「控制 Mac」支持切换到已打开的 Codex 或浏览器、切换应用、向上或向下滚动、输入指定文字、回车、Esc、刷新和保存。先查看动作预览，再确认。文字输入需要支持辅助功能写入的焦点字段，不自动回车。任意自然语言开发任务请发给指定 Codex 会话。
- 双指缩放，拖动查看。默认只看画面，开启「远程点按」后轻触会在 Mac 上发送一次点击。桌面回执只确认输入事件，操作效果以画面为准。超时不自动重试。切换窗口、刷新或界面延迟时先确认画面再操作。
- 主机地址和共享码都不写入仓库。服务端仅在内存保留当前连接、短时画面和操作状态。检查 `python3.12 -B -m unittest discover -s peak`，安卓运行 `:app:testDebugUnitTest --tests '*feature.remote.*'`，Mac 运行 `rtc=$(bash peak/desktop/webrtc.sh) && swiftc -swift-version 5 -target arm64-apple-macos14.0 -F "$rtc" -Xlinker -rpath -Xlinker "$rtc" peak/desktop/{PeakDesktop,Check,Peer,Media,ScreenVideo,RelayEncoder}.swift -o /tmp/peak-frame-check && /tmp/peak-frame-check`。使用合成画面和测试会话，勿在日常会话回放指令。

### peak.47 远控架构与使用

- **鉴权与状态**。保留 Hub 主账号、设备配对和现有会话协议。Mac 和安卓均通过原来的 HTTPS 入口交换连接信息。远控只允许一个查看者，共享关闭或查看者过期后清空窗口、连接信息、待接收文件和音频。不更改代理配置或开放新端口。先部署 peak/server.py 与 peak/remote.py，再构建 Mac 和手机。
- **采集**。ScreenCaptureKit 连续采集 NV12 画面，最长边不超过 1600 像素，配置上限 24 fps。待发送队列只保留最新采样，静止画面降低重复编码频率。帧率取决于设备和网络。
- **直连**。允许直连时 Mac 原生 WebRTC 和[手机的本地播放页](../../android/app/src/main/assets/peak-peer.html)协商单向 H.264 视频轨。只在手机确认已经呈现帧后暂停 Hub 视频。直连停帧约 1.3 秒后，手机在下一次读状态时重新协商。未接入第三方 STUN 或 TURN。
- **外网**。复用同一个 HTTPS 入口。Mac 使用 VideoToolbox 生成 H.264 Annex B，最多一个中转请求在途，慢网跳过尚未编码的采样。Hub 只保留一组关键帧和增量帧，最多 16 帧、150 万个 Base64 字符、2.5 秒。WebCodecs 解码成功后显示「H.264 中转」。启动、WebView 不支持视频解码或解码器不可用时显示「Hub 预览」，此时是 JPEG。控制信令独立于 Mac 视频上传。
- **操作**。开启「远程点按」后轻触单击，长按右键。「触摸板」用相对位移定位，支持单击、双击、右键。「键盘」有方向键、退格、Tab、回车、Esc、行首行尾、撤销与保存。竖屏输入框只送入文本，回车另按。语音操作按明确的动作分步确认。切换画面会清除旧连接及点按授权，主屏幕之外只读。可选显示器需要先在 Mac 勾选。
- **暂缓**。智能识屏和模型驱动的操作见 [路线图](../../ROADMAP.md)。本版不启用识屏、不向模型发送画面。
- **音频**。共享前在 Mac 单独勾选允许传音。手机「电脑声音」可播放系统音频。「无线麦」另需允许操作、手机麦克风许可和 Mac 的 [BlackHole 2ch](https://existential.audio/blackhole/) 虚拟声卡。按安装器要求重启后，在目标应用把输入选为 BlackHole 2ch，不需要改系统默认设备。音频用 16 kHz 单声道 PCM 单独传输，旧包过期即丢，离开远控页会关闭麦克风。
- **文件**。双方确认，单个文件 1 字节至 12 MiB，单向一次一份，手机接收需 Android 10 以上。Mac 主动选择发送或接收，不提供远程任意路径读写。分块经可信 Hub 内存转发，首块起 180 秒过期，断开即清除。文件保存到各设备下载目录的 Peak Remote 文件夹，同名文件不在 Mac 上覆盖。
- **任务**。在远控页选择已同步的 Codex 会话后沿用首页任务状态和已读逻辑。「查看会话」可进入已选会话处理回复或授权，使用原有 Codex 任务通知。未另行监视第三方应用窗口中的文字。离开远控页不会停止 Codex 任务。
- **验收边界**。按 [Sharkode Community](https://github.com/challmy/Sharkode/tree/68bb27c) 的个人远控场景独立实现。未打包其源码或官方服务。与原版在传输、语音规划和文件规格上仍有差异，适用组合为安卓手机与 Mac。
- **复测直连**。在已装 Chrome、Node、Playwright 的 Apple Silicon Mac 上运行 `bash peak/desktop/tests/check-peer.sh`。它使用临时目录交换连接信息，用合成 NV12 画面验证直连 video/H264 及中转编解码器连续输出，不访问 Hub 或用户桌面。

### peak.48 限时查看与故障定位

1. 先在服务器备份现有 `remote.py`。在隔离目录运行 `python3 -B -m unittest test_remote test_desktop_media`，核对 SHA-256，确认没有正在观看的设备，再替换文件并重启 `peak-index`。检查 Hub、索引和语音服务健康。无需改动网络入口或数据库。
2. 按上面的步骤安装 Peak Desktop 1.5.1。构建支持从环境变量 `PEAK_CODESIGN_IDENTITY` 读取本机已有的代码签名身份。不同版本应沿用同一个签名身份和应用路径。留空使用临时签名，升级后旧的录屏授权可能失效。用 `codesign --verify --deep --strict "$HOME/Applications/Peak Desktop.app"` 核对应用完整性，授权仍以实际开始共享结果为准。
3. 在 Mac 上解锁并打开 Peak Desktop。若系统提示需要录屏权限，在「系统设置 → 隐私与安全性 → 屏幕与系统音频录制」中允许该应用。如果旧条目已勾选却仍被拒绝，点应用内「在访达中显示当前应用」定位安装包，移除旧条目后添加当前版本。退出并重新打开，点「开始共享」。仅查看无需辅助功能。
4. 「限时只读查看」最多 12 小时。它会保持屏幕亮起，周围的人也可能看到桌面。手机可以查看主屏幕和可见窗口，电脑操作、其他显示器、文件和音频均关闭。用户主动锁屏、切换账户、休眠、关闭窗口或到期都会停止共享，解锁后需要重新开始。请在可信环境使用。
5. 在已解锁且应用已退出时，也可本地执行 [share-view.sh](../desktop/share-view.sh)，例如 `bash peak/desktop/share-view.sh 120` 限时两小时。接受 1 至 720 分钟，默认 240 分钟。脚本不会中断已打开的应用，也不安装启动项。启动请求只在 90 秒内有效，截止时间从发出请求起算。若命令超时，以 Mac 共享面板及手机实测为准。
6. 已配对的主账号打开「远控」。Mac 连接成功后显示预计结束时间，看到首帧再核对视频线路。权限不足、锁屏、休眠、到期、断开或失败时，手机显示上次报告的原因。状态只在服务器内存中保留，开始下一轮共享后清空，最长 12 小时。若心跳先中断，可能只能看到连接中断。验证断开后不可再下发操作。
7. 自托管安卓无 FCM 时，允许通知后可接收已关注 Codex 会话的待授权、待回复和完成提醒。远控页成功发出任务也会启动已有的跟踪服务。待回复需要当前 Mac 轮次和 Hub 未完成请求同时匹配。提醒不包含正文，点按打开会话。测试使用 `:app:testDebugUnitTest --tests '*feature.remote.*' --tests '*fcm.*'`，用模拟会话验证历史问题不提醒、回复后撤销提醒。

### Mac 会话历史校验

构建脚本直接使用仓库的 attachedHistory.ts 和 root.ts，bridge-compat.patch 只对齐固定版本的会话 ID 字段。用上述 bridge.sh 构建后检查产物的 --version 和 codesign -v。只更新桥接程序时，备份 ~/.hapi/peak/cli/bun-darwin-arm64/hapi 并在同目录原子替换。已有进程下次连接才加载新版。仅在会话空闲时重新连接原绑定，核对原同步 ID、待回复项及 active 和 frozen 状态。不要重发投递结果未知的消息。

### 快速模式确认

bridge.sh 同时复制 settings.ts 和包含设置同步逻辑的 root.ts。临时 CODEX_HOME 的独立 app-server 中创建 ephemeral 会话，交替写入 priority 与 null，核对 thread/settings/updated 分别返回 priority 与 default。重复选择相同档位可不产生事件。用 cli/src/codex/shared 下的 settings.test.ts 和 root.test.ts 验证匹配与重复选择。更新桥接程序后逐个重连，等旧进程释放锁再连接原绑定。

### 会话记忆（安卓 peak.54 起）

- 使用工作室 Peak Brain 工具仓库 1a8924d 或其后续版本、Skills 仓库 33514af 或后续版本。Mac 先部署工具与技能，合并工具仓库 codex-guidance.md 到用户 Codex 指引，保留其他条款。Mac 自带 Python 3 和 SQLite 即可执行策略工具。默认路径为 /Volumes/Mac数据盘/01-Workspace/MCP/peak-brain/session_policy.py，路径变更时通过 Mac worker 的 PEAK_MEMORY_POLICY 指定并同步调整技能和 Codex 指引。先用工具目录下的 /usr/bin/python3 -B session_policy.py current 验证。
- 本机策略库位于工具目录下 .runtime/capture/memory.sqlite。与其他私人工作室状态一起离线备份，不能入 Git。迁移时先恢复策略再启用整理。共享 Basic Memory MCP 由技能按轮次核验策略，不能作为文件访问权限隔离。
- Mac 部署 memory_policy.py、worker.py、mac_workspace.py、thread_actions.py 至 ~/.hapi/peak 并重启 com.ypeak.peak-index。Hub 仅更新 server.py 并重启 peak-index。沿用 /api/peak/mac 与原 worker 通道，仅主账号可配置记忆。先部署服务再发布 APK。回滚先保留策略库及采集过滤，旧 Hub 不支持带有 memory 的新建请求。
- 在 peak 目录执行 python3 -B -m unittest test_workspace test_thread_actions test_index。用主账号读取 memory-get，tid 为空表示全局，实际会话使用 tid 或已绑定 sid。写入需要返回的 revision。用虚构会话测试首轮及分支，不能用真实会话试改。

### DeepSeek 余额（peak.55）

- 服务器沿用 Ubuntu 24.04、systemd 255 和系统 Python 3 标准库。查询使用 [官方账户余额接口](https://api-docs.deepseek.com/zh-cn/api/get-user-balance/)。与记忆整理共用服务器端 RADAR_LLM_KEY。systemd 读取 /root/daily-radar/.env，也可由仅 root 可读的 /etc/peak-balance.env 提供该字段。不要提交或打包这些文件。手机和 Mac 不配置密钥。
- 更新已有服务器时，先安装 peak/balance.py 至 /opt/peak-hapi，安装 peak/deploy/peak-balance.socket 和 peak-balance@.service 至 /etc/systemd/system，文件均为 root 所有、0644。执行 systemctl daemon-reload 和 systemctl enable --now peak-balance.socket。核对 /run/peak-balance.sock 所有者 peak-hapi、模式 0600。备份并替换 /opt/peak-hapi/server.py，重启 peak-index。无需新增反代端口。回退时先还原 server.py 并重启，再停用套接字。
- 仅 Hub 主账号可 GET /api/peak/balance 或 /api/peak/balance/refresh。服务仅在请求时按固定地址查余额，不需要 Mac 在线。成功缓存 180 秒，失败缓存 30 秒，手动刷新最小间隔 10 秒。余额缓存仅在内存中。失败时 ok 为 false，snapshot 为上次成功值或空。不是记忆整理的专用预算，不估算剩余 Token。仅单人民币账户低于 5 元提示偏低，不跨币种合计。
- 在 peak 目录运行 python3 -B -m unittest test_balance test_index。部署后从无登录状态验证拒绝访问，主账号核对两条路由的 ok、时间和币种，不记录金额、请求头及第三方响应。若未配置，客户端显示查询失败，其他功能照常。

### 新建对话提示记忆读取超时

从已登录主账号的手机打开「新建对话」，检查会话记忆能否读到默认值。若终端执行策略工具正常而手机超时，检查运行 com.ypeak.peak-index 的 Mac 登录桌面。独立 python3.12 首次读取外接盘上的 Peak Brain 和浏览文稿时，分别确认对应的系统提示。曾拒绝时在「系统设置 → 隐私与安全性 → 文件与文件夹」核对相关授权。无需关闭记忆策略或授予完全磁盘访问权限。授权后点会话记忆「重试」，分别验证外接盘项目目录和文稿目录。项目列表成功不代表有目录读取权限。仍超时则检查磁盘挂载和策略工具是否阻塞。升级时替换 ~/.hapi/peak/memory_policy.py 并重启该 LaunchAgent，Hub 接口不变。

### Codex 后台重启后的会话重连

- 运行环境沿用 Mac 索引服务的 CPython 3.12、websockets 17.4 和系统自带的 pgrep、ps。用本目录 mac.py 部署，已有环境可一起备份和替换 ~/.hapi/peak 下的 reconnect.py、select_session.py、worker.py，再运行 `launchctl kickstart -k gui/$(id -u)/com.ypeak.peak-index`。无需重启 Codex 或更换 Hub 和安卓包。
- ~/.hapi/peak/reconnect.json 仅在绑定变化时原子写入会话 ID 对，权限 0600。首次升级前若已有在线连接，在项目 peak 目录用已核验的索引解释器执行 `"$INDEX_PYTHON" -B -c 'import reconnect as r, select_session as l; p=l.base/"reconnect.json"; assert not p.exists(); r.Recovery(p).observe(1,r.connections(l.base,r.running(l.hapi,l.sock)),0)'` 初始化。该文件仅留在本机。回退先恢复之前的两个脚本并重启索引，另存重连清单以免再次升级误用旧状态。
- 恢复依据为上次确认连接的进程、当前目录和原 Hub 绑定。控制套接字更换或索引服务启动时逐一核对。旧进程退出与新套接字出现允许相差 15 秒。临时失败最多尝试三次，间隔 10、20 秒。已移除、已冻结、身份不符或有待处理请求的副本不自动重建。显式释放成功时立即移出清单。
- 验证用 `cd peak && "$INDEX_PYTHON" -B -m unittest discover`。模拟新套接字与长会话，确认轮询没有停顿，并确认移除后不会重建。部署后核对 Hub 在线状态、活跃绑定与清单，检查手机项目列表和记忆设置。长会话的单次手动恢复请求仍受 Hub 23 秒等待限制，超时后可刷新查看后台结果。仅用隔离的 CODEX_HOME、测试 Hub 和虚构会话演练中断。

### ChatGPT 本期有效期与 Codex 额度（安卓 peak.59）

1. 先备份并更新 Hub 的 /opt/peak-hapi/server.py，重启 peak-index，确认主账号配置与余额接口一致。GET /api/peak/quota 的可选 subscriptionUntil 字段为 Unix 秒。只向主账号投递，其他账号继续接收原额度字段。沿用现有内存缓存。
2. 备份并更新 Mac 的 ~/.hapi/peak/quota.py，执行 `launchctl kickstart -k gui/$(id -u)/com.ypeak.peak-index`。沿用已验证的 CPython 3.12 和 websockets 17.4，无新依赖。Mac 只从本机 Codex 登录资料读取缓存的本期截止时间，与实时额度的账号 ID、套餐类型核对后附带日期。缓存资料仅用于展示，不参与认证。不要上传或输出登录文件、令牌和账号标识。此日期可能随登录资料刷新而变化，不推断自动续费或扣款。无资料、订阅周期结束、模式不支持或账号不符时省略日期。
3. 在 peak 目录运行 `"$INDEX_PYTHON" -B -m unittest discover`，安卓运行 :app:testDebugUnitTest --tests '*TokenMetersTest'。用主账号确认额度入口、每周窗口和本期日期。手机客户端按剩余秒数向上取整为天，日期按手机时区显示。回滚时先还原 Mac，再等 Hub 额度缓存过期后还原 Hub，防止旧服务直接返回未过滤的新增字段。

### 显示 ChatGPT 套餐名称（安卓 peak.60）

沿用上一节的部署顺序和运行环境，不增加依赖。先升级 Hub 的 server.py，让非主账号仅获得通用额度字段，再更新 Mac 的 quota.py。主账号的 /api/peak/quota 可选返回 subscriptionPlan，内容为套餐展示名称。它由实时额度响应中的 planType 映射，缺失时尝试 Codex 额度分组，不依据本期日期猜测套餐。名称与日期可独立缺失。未知套餐不透传内部标识。按 [Codex KnownPlan](https://github.com/openai/codex/blob/main/codex-rs/protocol/src/auth.rs) 维护映射。检查主账号卡片、缺少日期时的套餐标题，以及非主账号无套餐与日期。回退时先恢复 Mac 并等缓存过期，再还原 Hub。

### Codex 流式正文与空闲切换

bridge.sh 复制仓库中的 cli/src/codex/shared/projection.ts，使用原有的 Hub 文本流和安卓消息合并协议。Mac 主会话观察到 agentMessage 开始后，首段正文立即发送，之后按接收时间间隔至少 200 ms 合并。临时消息共享最终的流 ID，只有最终原文使用持久 localId。重连后漏掉开头的消息等待完整原文，避免把后半段当作开头。不转发思维片段、子线程或异步提问为实时正文。

- 用上文固定的 Bun 和 bridge.sh 构建、核对版本和签名，备份并原子替换 Mac 私有 CLI。Hub 需要支持 addMessageSweepingLiveSnapshots，安卓需要按 streamId 合并文本。
- 验证时在安装好 CLI、Hub 工作区依赖后进入 cli，设置 HAPI_RUN_SHARED_CODEX_TESTS=1 和 HAPI_CODEX_APP_SERVER_BIN 指向本机 Codex 可执行文件，运行 vitest run src/codex/shared/attached.frontend.integration.test.ts。测试使用隔离的 CODEX_HOME 和 Hub，本地模拟模型等首段出现在消息接口才结束。安卓运行 gradle :core:protocol:test。
- 现有连接需要重新加载时，可将 peak/deploy/reload_idle_bridge.py 安装至 ~/.hapi/peak/，以该目录的 Python 3.12 运行，依次传入已核对的原生线程 UUID、Hub 会话 UUID、旧 hapi attach PID。只用于原绑定的独立 attach 进程。等待中的任务按仓库约定用 hapi job run 注册。脚本最多等待一小时，检查当前轮次、权限、队列和绑定后切换，忙碌超时保留原进程。只对同一个 Hub ID 执行恢复，若恢复失败先核实状态，禁止重发排队消息。完成后核对 peak/status 的 sid、active、frozen。

## 运行监控（peak.63）

- Mac 沿用已验证的索引 Python 3.12 环境。把 `peak/monitor.py` 和 `peak/worker.py` 一起安装到 `~/.hapi/peak/` 后运行 `launchctl kickstart -k gui/$(id -u)/com.ypeak.peak-index`。全新部署的 mac.py 已包含两者。无需改动 Codex、模型或各会话的 attach 进程。
- Hub 备份并替换 `/opt/peak-hapi/server.py`，使用 `python3 -m py_compile server.py` 检查后运行 `systemctl restart peak-index`。重启会中断该进程持有的语音和远控连接，选空闲时操作。沿用现有 /api/peak/ 代理、只读 Hub 数据库和主账号校验。没有新端口、密钥、数据库迁移或第三方依赖。回滚时还原两个服务的上版文件并重启对应索引进程。
- 在 peak 目录用 `"$INDEX_PYTHON" -B -m unittest discover` 验证。主账号请求 GET /api/peak/monitor 时，冷启动可能先返回 loading，稍后应返回 ok、mac、hub 和 sessions。非主账号不可读取。断开 Mac 时应返回 offline。手机端在 android 目录运行 `gradle :app:testDebugUnitTest --tests '*MonitorTest'`。首页点击山景打开监控，点更新按钮走原下载流程，聊天页点击额度进入会话统计。
- 只统计已绑定且未冻结的原生 Codex 会话。Mac 对本地 sessions 下的 rollout 按文件增量读取，以线程和响应 ID 去重。只回传数字、模型、推理强度和模式等统计字段。Hub 补上已有的标题、项目和即时队列条数。按北京时间划分日期，缓存属于输入，推理属于输出。缺少 token_usage_record 的旧会话可能少计。速度按响应间隔扣除已记录工具区间后估算，其他等待仍可能影响结果。首个 Token 等待取自已结束轮次的原生计时。
- 前台打开面板每次请求完成约 3 秒后再刷新。应用内提醒开启时面板外约 90 秒检查一次，退到后台暂停。手机按 Hub 在私有偏好中记录最多 3 天的每小时周额度百分比、时间及重置时间，跨周期或额度回升重新积累。至少 3 个采样点且跨度满 24 小时才外推。DeepSeek 余额沿用原查询缓存。监控不额外发起推理。

## 会话图片恢复与 HTML 预览（peak.65）

使用现有索引 Python 3.12、安卓 WebView 和 /api/peak/ 反代，不增加运行依赖、端口和模型调用。

1. 升级前备份 Mac 的 worker.py 和 Hub 的 server.py。选择没有语音或远控传输时操作。先把 peak/preview.py 和 peak/worker.py 安装到 Mac 的 ~/.hapi/peak/，运行 `launchctl kickstart -k gui/$(id -u)/com.ypeak.peak-index`。只重载索引，保留 attach 进程。
2. 把 peak/preview.py 和 peak/server.py 安装到 Hub 的 /opt/peak-hapi/。在该目录运行 `python3 -m py_compile preview.py server.py` 和 `systemctl restart peak-index`。全新部署使用本目录 mac.py 和 server.sh 已包含所需模块。回滚先还原 Hub，再还原 Mac，重启对应索引服务。缓存不需要迁移。
3. 在 peak 目录执行 `"$INDEX_PYTHON" -B -m unittest discover`。在 android 目录执行 `gradle :app:testDebugUnitTest --tests '*PreviewTest' :core:data:testDebugUnitTest --tests '*HapiApiTest'`。检查主账号打开原图、同名覆盖提示、失败重试、会话 HTML 卡片、文件页预览及源码切换。不要把真实会话、图片、网页或令牌写进测试夹具。
4. 安卓先走原图片接口，失败时用主账号 POST /api/peak/preview 请求当前同步会话的图片编号。Hub 核对绑定，Mac 从对应会话的 ImageView 等事件按编号定位路径，只读取匹配的图片。恢复单图上限 10 MiB。取回时发现文件比原事件明显更新会标注。Mac 私有目录 ~/.hapi/peak/preview-cache 存放首次成功取回的图片，限 128 MiB，超过 7 天的快照不再复用，启动和写入时清理。安卓同一聊天内复用最多 16 MiB 的恢复数据。原文件已删除且尚无快照时无法恢复。
5. 点击 HTML 卡片才读取文件。支持会话工作目录及该会话助手明确引用的 Codex visualizations、下载和临时目录 HTML。主文件 UTF-8，最多 3 MiB。静态引用的同目录、子目录 CSS、JS、图片及字体按白名单打包，资源和页面总计最多 10 MiB。Hub 按一次请求临时接收分片，Mac 上传单片最多 1 MiB，沿用原代理设置。内嵌 HTML 直接在手机处理。每次预览使用独立离线域名，无原生脚本桥接。外部资源、动态请求、远程接口及依赖本地服务器的页面功能会受限。

## peak.67 起的部署与验证

本节取代旧版本中关于单个索引进程兼管远控、H.264 手机轮询和语音每次重识别尾段的说明。Hub 仍为官方 0.37.3，Mac 和服务端仍用 Python 3.12，无新增模型或三方依赖。

### 现有服务器

1. 确认没有正在执行的恢复、移除、录音和桌面共享。备份现有服务文件和反向代理配置。新机仍执行 server.sh。已有安装在 Linux 完整仓库运行下列命令，将路径换成实际 HTTPS 站点的 Peak 路由片段。脚本只插入远控路由，不替换其他站点规则。备份位置在输出中，切换失败自动恢复。

   ```sh
   (cd peak && python3 -B -m unittest discover)
   sudo bash peak/deploy/upgrade-services.sh /etc/nginx/snippets/peak-routes.conf
   sudo systemctl is-active peak-hapi peak-index peak-desktop peak-voice
   ```

2. 3016 负责索引、操作、预览、语音和更新。3017 只接收 /api/peak/desktop 前缀下的 Mac 与主账号请求，均仅监听回环。Nginx 关闭视频缓冲。后续只调整索引时单独重启 peak-index 即可。回滚时先恢复备份中的源文件和 site.conf，再重启原服务并检查 nginx -t 后重载。回滚到单进程版本时停用 peak-desktop。
3. 操作编号按 Hub 用户隔离。新手机提交 Mac 操作后通过 POST /api/peak/mac/result 查回结果，断线后仅重试查询。索引进程内保留编号 5 分钟。超时、重启或编号失效时，核对原会话和实际结果后再操作，不自动重放。验证同一编号只执行一次，归档和删除仍分别要求二次确认。首页、通知与远控共用按会话授权筛选的状态批次，待回复只认当前轮次。
4. 手机录音继续分块上传，服务端只在停顿、分段上限和收尾时送识别器。验证 60 秒样本累计送识别的 PCM 仍为 60 秒。只将标为不准确的录音送往 Mac 归档。

### Mac

1. 用 Bun 1.4.4 和 Node 运行 bridge.sh。脚本在固定基线中组装配套的 registry、runtime、设置和投影代码，执行 5 组回归，再编译、校验签名、生成 bridge-manifest.txt。mac.py 安装前复核二进制摘要。现有安装先备份，用同一目录的临时文件原子替换 ~/.hapi/peak/cli/bun-darwin-arm64/hapi，清单复制到 ~/.hapi/peak/cli/。运行中的 attach 下次连接加载新版。保留未结束任务。
2. 备份并同步 worker.py、preview.py、reconnect.py 至 ~/.hapi/peak/，运行 `launchctl kickstart -k gui/$(id -u)/com.ypeak.peak-index`。比较切换前后活跃绑定。登录后检查项目清单、并发任务状态和监控页。RSS 可能含共享页，不能作为独占内存。对活跃绑定约每 4 秒增量检查图片事件，保留已有 7 天、128 MiB 缓存限制。捕获前被覆盖的文件无法保证还原原始版本。
3. 用 peak/desktop/build.sh 构建 Peak Desktop 1.6.0，保留签名身份与原路径。临时签名升级后 macOS 可能要重新确认录屏和辅助功能。可在装有 Chrome、Node 和 Playwright 的 Mac 运行 `bash peak/desktop/tests/check-peer.sh` 检查合成帧。实际测试覆盖直连、弱网中继、窗口切换和退出。视频订阅按 7 秒周期续验，4 字节大端长度后跟 JSON 帧批次，零长度结束。切换窗口、断开及失去权限后停止旧订阅，视频请求不能续期控制权限。

### Android

先部署服务，再从 android/ 执行 README 中的单元及设备测试。验证黑白主题、授权、重连、附件和 HTML 刷新。用原签名显式指定递增的 peakVersionCode 与 hapiVersionName 构建 release。以下命令从项目根目录运行，依赖 Android Build Tools 的 apksigner 和 aapt。

在本机载入既有签名环境，设置下一版本码 PEAK_NEXT_CODE、版本名 PEAK_NEXT_NAME 和当前线上包的本地路径 PEAK_PREVIOUS_APK。2281 已用于 0.37.3-peak.69。修改跨文件的 Kotlin 函数类型别名后，旧版 release 编译结果可能仍引用之前的参数列表。可单次关闭构建缓存和 Kotlin 增量编译，保留日常调试构建的设置。

```sh
(
set -eu
code="${PEAK_NEXT_CODE:?请先设置下一版本码}"
name="${PEAK_NEXT_NAME:?请先设置下一版本名}"
previous="${PEAK_PREVIOUS_APK:?请先下载并核对当前线上包}"
test -s "$previous"
(cd android && ./gradlew --no-configuration-cache --no-build-cache -Pkotlin.incremental=false \
    -PpeakVersionCode="$code" -PhapiVersionName="$name" :app:assembleRelease)
# 构建成功后，将正式包放入全新的暂存目录，单独保管 android/app/build/outputs/mapping/release/mapping.txt
stage="$(mktemp -d)"
cp android/app/build/outputs/apk/release/app-release.apk "$stage/$code.apk"
python3 peak/deploy/android-release.py prepare "$previous" "$stage/$code.apk" '更新说明'
printf '本机暂存目录 %s\n' "$stage"
)
# 将数字命名的 APK 和同目录生成的 candidate.json 传到服务器私有暂存目录。服务器运行
sudo python3 peak/deploy/android-release.py publish /path/to/stage
```

previous.apk 应为登录后从当前更新入口下载并核对过的版本。脚本核对包名、证书、版本、旧摘要和新包内容，防止覆盖已发布文件。发布后再次通过手机使用的授权接口下载并与原包逐字节比较。回滚清单用 latest.before-版本码.json，已安装新版的手机需要更高版本码的新包。

## 消息回执与状态刷新

1. 先复核现有 worker.key、数据库只读路径及 /api/peak/ 反代。已有分离部署的 Linux Hub 使用 Python 3.12，在没有进行中的语音上传、文件传输或会话变更时，用管理员账号执行 `python3 -B peak/deploy/refresh_index.py --hub`。它只更新 server.py、preview.py、voice_stream.py 并重载 peak-index，保留官方 Hub 和桌面中继进程。保留原目录结构即可从只含这三个文件和更新脚本的临时目录运行。原 worker 仍可取任务。代理等待时间须大于 4.5 秒。用授权账号检查 status、monitor 和 tasks。
2. 按上文的 bridge.sh 构建。使用正常安装的 Node.js 22 或 24 运行 Vitest，应用内嵌的 Node 可能无法加载原生 Rollup。Mac 首次部署用 deploy/mac.py。原地更新用 `python3.12 -B peak/deploy/refresh_index.py --mac "$BRIDGE_DIR"`，传入 bridge.sh 产物目录。它检查既有解释器、签名和构建清单，替换 delivery.py、worker.py、preview.py、reconnect.py、select_session.py、空闲升级脚本、桥接及清单。只重载索引任务，保留原启动项和运行中的附加进程。两端都在安装目录生成私有 .index-before-* 备份，启动探测失败时还原原文件。之后仍须独立确认 Mac 在线、会话绑定不变和账号访问正常。
3. 取任务时最多等待 4 秒，有工作即唤醒。慢读取和回执分别使用有限线程，返回结果的连接不取下一条任务。手机用主账号请求 POST /api/peak/delivery，传入已绑定的 sid 和最多 32 个本地消息编号 ids。接口仅核对原编号，不触发发送。只有 Hub 的 invoked_at 是执行证据。没有回执时保留未确认状态。15 秒后或重连前仅检查对应工作目录，结果缓存 30 秒。明确拒绝、找不到目录、超时分别处理。自动重连只暂停受影响的目录，30 秒后再查，保留原投递状态。项目目录名和消息正文均不上传到诊断接口。
4. 确认 Mac 和 Hub 配套后，可对单个已空闲进程运行 `"$INDEX_PYTHON" -B peak/deploy/reload_idle_bridge.py "$tid" "$sid" "$pid" --if-idle`。此参数让仍在运行的会话立即跳过。只传入刚核对的原绑定。脚本二次检查 Hub 未确认输入、待授权、任务、原生回合和本地队列。未确认旧进程退出时不可强制重启或转发。检查旧 sid 仍在线、非冻结。重复上述步骤前先确认当前会话已经恢复。
5. 新连接的私有日志在当前视图 logs/peak-bridge.log，仅记录阶段、耗时和错误类别，单文件 2 MiB，保留两份轮转文件。旧日志不做清理。*.delivery.json 只存最近 64 个消息编号。请勿使用这些诊断文件恢复、清空或重发队列。正常运行中回合开始和结束会先验证轮次索引，再读尾部重叠内容。发生缺口、写入和重连时执行完整校验。
6. 回退时先恢复 Mac 旧脚本、二进制和清单，再恢复 Hub 备份。不得删除连接目录或重置数据库。离线测试可在 peak/ 运行 python3 -B -m unittest discover。检查断网、单个项目不可读以及两个会话并行时，使用隔离的测试目录与虚构数据。

## 端侧续传和预览验收

- 先升级 Hub，再更新 Mac，最后发布安卓。语音分段按录音编号、起始字节及原始 PCM 核对。服务端确认 nextOffset 和 final，只有结束分段返回 text。模拟丢失结束确认时，必须复用原分段，禁止将同一次录音重新作为完整文件发送。用户点对号后检查文字，再决定是否发送。断网时保留当前录音面板，支持继续或取消，不承诺杀进程后恢复录音。
- 图片及 HTML 仍沿用会话授权和原文件限制，编码响应上限 16 MiB，按会话分开读取。用测试文件验证权限、缺失、超限和中断，核对手机只显示原因与可执行提示。没有总大小的下载只展示已收字节。附件请求写完后仍要等上传成功回执。
- 远控通过已有播放器统计获取实际显示帧数与可用的视频链路往返时间。中转显示手机本地解码绘制耗时，小图模式只显示分辨率。测试用 `bash peak/desktop/tests/check-peer.sh`，依赖原有 WebRTC、Swift、Chrome 和 Playwright，使用合成视频，无需开启屏幕共享。
