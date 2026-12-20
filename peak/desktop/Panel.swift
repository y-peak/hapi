import SwiftUI

@main struct PeakDesktop: App {
    @StateObject private var desktop = Desktop()
    var body: some Scene {
        Window("Peak Remote · Mac 共享", id: "share") {
            VStack(alignment: .leading, spacing: 18) {
                Label("共享主屏幕", systemImage: "display").font(.title2.bold())
                Text("开启后，在安卓端「远控」输入连接码。画面经你的 Hub 转发，包含主屏幕上的窗口和通知。").foregroundStyle(.secondary)
                Toggle("允许手机操作电脑", isOn: $desktop.control).disabled(desktop.active)
                if desktop.active {
                    Text(desktop.pin).font(.system(size: 32, weight: .medium, design: .monospaced)).textSelection(.enabled)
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
