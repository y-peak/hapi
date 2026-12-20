import SwiftUI

@main struct PeakDesktop: App {
    @StateObject private var desktop = Desktop()
    var body: some Scene {
        Window("Peak Remote · Mac 共享", id: "share") {
            VStack(alignment: .leading, spacing: 13) {
                Label("共享主屏幕", systemImage: "display").font(.title2.bold())
                Text("手机打开「远控」即可连接。主屏幕的窗口和通知会出现在手机上。").foregroundStyle(.secondary).fixedSize(horizontal:false,vertical:true)
                Toggle("允许手机操作电脑", isOn: $desktop.control).disabled(desktop.active)
                Toggle("尝试局域网直连（向手机提供本机局域网地址）", isOn: $desktop.lan).disabled(desktop.active)
                if desktop.control && !desktop.active {
                    DisclosureGroup("识别方式 · " + desktop.vision.mode.rawValue) {
                        VStack(alignment:.leading,spacing:8) {
                            Picker("选择方式",selection:$desktop.vision.mode) {
                                ForEach(VisionService.Mode.allCases,id: \.self) { mode in Text(mode.rawValue).tag(mode) }
                            }.onChange(of:desktop.vision.mode) {
                                desktop.vision.consent = false
                                desktop.vision.key = ""
                            }
                            if desktop.vision.mode == .off {
                                Text("无需安装模型，可直接说「点击保存」或「帮我找设置」。").font(.caption)
                            } else {
                                if desktop.vision.usesEndpoint {
                                    TextField("接口地址，例如 https://example.com/v1",text:$desktop.vision.address)
                                        .onChange(of:desktop.vision.address) {
                                            desktop.vision.key = ""
                                            desktop.vision.consent = false
                                        }
                                    SecureField("接口密钥（仅本次共享）",text:$desktop.vision.key)
                                }
                                TextField("支持图片输入的模型 ID",text:$desktop.vision.model)
                                    .onChange(of:desktop.vision.model) { desktop.vision.consent = false }
                                Text("「帮我找」无法唯一匹配时，模型可建议一个按钮。仍需在手机确认点击。服务可能收费。")
                                    .font(.caption).fixedSize(horizontal:false,vertical:true)
                                Toggle("允许把画面、可见文字和指令发给所选服务",isOn:$desktop.vision.consent)
                            }
                        }.padding(.top,6)
                    }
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
                    Text(desktop.message).font(.callout).fixedSize(horizontal:false,vertical:true)
                    Spacer()
                    Button(desktop.active ? "停止共享" : "开始共享") {
                        if desktop.active { desktop.stop() } else { desktop.start() }
                    }.buttonStyle(.borderedProminent).tint(desktop.active ? .red : .accentColor)
                }
            }.padding(24).frame(width: 480)
            .onDisappear { desktop.stop() }
            .onReceive(NSWorkspace.shared.notificationCenter.publisher(for: NSWorkspace.willSleepNotification)) { _ in desktop.stop() }
            .onReceive(NSWorkspace.shared.notificationCenter.publisher(for: NSWorkspace.sessionDidResignActiveNotification)) { _ in desktop.stop() }
            .onReceive(DistributedNotificationCenter.default().publisher(for: .init("com.apple.screenIsLocked"))) { _ in desktop.stop() }
        }.windowResizability(.contentSize)
    }
}
