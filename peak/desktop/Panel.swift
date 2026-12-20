import SwiftUI

@main struct PeakDesktop: App {
    @StateObject private var desktop = Desktop()
    var body: some Scene {
        Window("Peak Remote · Mac 共享", id: "share") {
            VStack(alignment: .leading, spacing: 18) {
                Label("共享主屏幕", systemImage: "display").font(.title2.bold())
                Text("开启后，用已配对的 Hub 主账号打开手机「远控」。画面经你的 Hub 转发，包含主屏幕上的窗口和通知。").foregroundStyle(.secondary)
                Toggle("允许手机操作电脑", isOn: $desktop.control).disabled(desktop.active)
                Toggle("尝试局域网直连（向手机提供本机局域网地址）", isOn: $desktop.lan).disabled(desktop.active)
                if desktop.control {
                    TextField("可选 · 本机 Ollama 视觉模型名称", text:$desktop.model).disabled(desktop.active)
                    Text("留空使用本地文字识别。填写后「帮我找」可将当前画面交给本机模型提议按钮，点击前需要确认。").font(.caption)
                }
                Toggle("允许文件收发（每个文件最多 12 MiB）", isOn: $desktop.files).disabled(desktop.active)
                Toggle("允许传输电脑声音及无线麦", isOn: $desktop.sound).disabled(desktop.active)
                if desktop.sound {
                    Text("电脑声音包含其他应用。无线麦需启用手机操作并在目标应用选择 BlackHole 2ch。").font(.caption)
                }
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
                if desktop.active {
                    Text("可最小化此窗口，手机无需再输入连接码。").font(.callout)
                    Text("最迟于 \(desktop.until.formatted(date: .omitted, time: .shortened)) 结束，锁屏或关闭此窗口会停止共享。").font(.callout)
                }
                HStack {
                    Circle().fill(desktop.active ? Color.green : .secondary).frame(width: 8, height: 8)
                    Text(desktop.message).font(.callout)
                    Spacer()
                    Button(desktop.active ? "停止共享" : "开始共享") {
                        if desktop.active { desktop.stop() } else { desktop.start() }
                    }.buttonStyle(.borderedProminent).tint(desktop.active ? .red : .accentColor)
                }
            }.padding(26).frame(width: 430)
            .onDisappear { desktop.stop() }
            .onReceive(NSWorkspace.shared.notificationCenter.publisher(for: NSWorkspace.willSleepNotification)) { _ in desktop.stop() }
            .onReceive(NSWorkspace.shared.notificationCenter.publisher(for: NSWorkspace.sessionDidResignActiveNotification)) { _ in desktop.stop() }
            .onReceive(DistributedNotificationCenter.default().publisher(for: .init("com.apple.screenIsLocked"))) { _ in desktop.stop() }
        }.windowResizability(.contentSize)
    }
}
