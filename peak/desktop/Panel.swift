import SwiftUI

@main struct PeakDesktop: App {
    @StateObject private var desktop = Desktop()
    var body: some Scene {
        Window("Peak Remote · Mac 共享", id: "share") {
            VStack(alignment: .leading, spacing: 13) {
                HStack(spacing: 14) {
                    Image(systemName: "display")
                        .font(.title2.weight(.semibold)).foregroundStyle(.tint)
                        .frame(width: 46,height: 46).background(.tint.opacity(0.12), in: RoundedRectangle(cornerRadius: 14))
                    VStack(alignment: .leading, spacing: 4) {
                        Text("共享主屏幕").font(.title2.bold())
                        Text("手机打开「远控」即可连接。共享时会显示桌面通知。")
                            .font(.callout).foregroundStyle(.secondary).fixedSize(horizontal:false,vertical:true)
                    }
                }
                VStack(alignment: .leading, spacing: 10) {
                    Toggle("限时只读查看", isOn: $desktop.longView)
                    if desktop.longView {
                        Text(desktop.active ? "共享期间 Mac 保持亮屏。操作、文件和声音已关闭。" :
                            "开启后保持亮屏 12 小时。仅查看主屏幕与可见窗口，操作、文件和声音将关闭。")
                            .font(.callout).foregroundStyle(.secondary).fixedSize(horizontal:false,vertical:true)
                    } else {
                        Toggle("允许手机操作电脑", isOn: $desktop.control)
                        Toggle("允许查看其他显示器（只读）", isOn: $desktop.extraScreens)
                    }
                    Toggle("尝试局域网直连", isOn: $desktop.lan)
                    if desktop.lan {
                        Text("只向已连接的手机提供局域网候选地址。").font(.caption).foregroundStyle(.secondary)
                    }
                    if !desktop.longView {
                        Divider()
                        Toggle("允许收发文件（每个文件最多 12 MiB）", isOn: $desktop.files)
                        Toggle("允许传输电脑声音及无线麦", isOn: $desktop.sound)
                    }
                    if desktop.sound && !desktop.longView {
                        Text("电脑声音包含其他应用。无线麦需允许操作，并在目标应用选择 BlackHole 2ch。")
                            .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal:false,vertical:true)
                        if !AudioIO.hasVirtualMic {
                            Label("未检测到 BlackHole 2ch。已安装时请先重启 Mac。", systemImage:"info.circle")
                                .font(.caption).foregroundStyle(.orange)
                        }
                    }
                }
                .disabled(desktop.active)
                .padding(16).background(.quaternary.opacity(0.45), in: RoundedRectangle(cornerRadius: 16))
                if desktop.watching && desktop.files {
                    HStack {
                        Button("发送文件到手机") { desktop.sendFile() }
                        if let name = desktop.incoming?["name"] as? String {
                            Text(name).lineLimit(1)
                            Button("接收") { desktop.receiveFile(true) }
                            Button("拒绝") { desktop.receiveFile(false) }
                        }
                    }
                }
                if !desktop.activity.isEmpty { Text(desktop.activity).font(.caption) }
                if desktop.needsRecording {
                    VStack(alignment: .leading, spacing: 6) {
                        Label("需要屏幕录制权限", systemImage:"exclamationmark.triangle")
                            .font(.headline)
                        Text("在「系统设置 → 隐私与安全性 → 屏幕与系统音频录制」允许 Peak Desktop。若升级后已勾选仍无效，请移除旧条目，重新添加当前应用，退出并重新打开后再点开始共享。")
                            .font(.callout).fixedSize(horizontal:false,vertical:true)
                        Button("在访达中显示当前应用") {
                            NSWorkspace.shared.activateFileViewerSelecting([Bundle.main.bundleURL])
                        }
                    }.padding(12).background(.orange.opacity(0.10), in: RoundedRectangle(cornerRadius: 12))
                }
                if desktop.active {
                    Text("可最小化此窗口。更改权限前请先停止共享。").font(.callout)
                    Text("最迟于 \(desktop.until.formatted(date: .abbreviated, time: .shortened)) 结束。锁屏、休眠或关闭窗口会停止共享。")
                        .font(.callout).fixedSize(horizontal:false,vertical:true)
                }
                HStack {
                    Circle().fill(desktop.active ? Color.green : .secondary).frame(width: 8, height: 8)
                    Text(desktop.message).font(.callout).fixedSize(horizontal:false,vertical:true)
                    Spacer()
                    Button(desktop.active ? "停止共享" : "开始共享") {
                        if desktop.active { desktop.stop() } else { desktop.start() }
                    }.buttonStyle(.borderedProminent).tint(desktop.active ? .red : .accentColor)
                }
            }.padding(24).frame(width: 480)
            .onAppear { desktop.checkLaunch() }
            .onDisappear { desktop.stop() }
            .onReceive(NSWorkspace.shared.notificationCenter.publisher(for: NSWorkspace.willSleepNotification)) { _ in desktop.stop(reason:"sleep") }
            .onReceive(NSWorkspace.shared.notificationCenter.publisher(for: NSWorkspace.sessionDidResignActiveNotification)) { _ in desktop.stop(reason:"locked") }
            .onReceive(DistributedNotificationCenter.default().publisher(for: .init("com.apple.screenIsLocked"))) { _ in desktop.stop(reason:"locked") }
        }.windowResizability(.contentSize)
    }
}
