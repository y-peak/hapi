import SwiftUI
import ScreenCaptureKit
import ApplicationServices

typealias Object = [String: Any]

struct Gateway {
    let endpoint: URL
    let key: String
    let session: URLSession
    init() throws {
        let dir = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent(".hapi")
        let data = try Data(contentsOf: dir.appendingPathComponent("settings.json"))
        let settings = try JSONSerialization.jsonObject(with: data) as? Object
        guard let origin = settings?["apiUrl"] as? String,
              let url = URL(string: origin), url.scheme == "https", url.host != nil,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil
        else { throw URLError(.badURL) }
        endpoint = url.appendingPathComponent("api/peak/desktop/mac")
        key = try String(contentsOf: dir.appendingPathComponent("peak/worker.key"), encoding: .utf8)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { throw URLError(.userAuthenticationRequired) }
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.timeoutIntervalForResource = 6
        session = URLSession(configuration: config, delegate: NoRedirect(), delegateQueue: nil)
    }

    final class NoRedirect: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask,
                        willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest,
                        completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    }

    static func validReply(_ reply: Object, for body: Object) -> Bool {
        reply[body["op"] == nil ? "watch" : "ok"] is Bool
    }

    func post(_ body: Object) async throws -> Object {
        var req = URLRequest(url: endpoint)
        req.httpMethod = "POST"
        req.setValue("Bearer " + key, forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: req)
        guard (response as? HTTPURLResponse)?.statusCode == 200,
              let reply = try JSONSerialization.jsonObject(with: data) as? Object,
              Self.validReply(reply, for: body) else { throw URLError(.badServerResponse) }
        return reply
    }
}

struct Snapshot {
    let id: String
    let time: Date
    let pid: pid_t
    let display: CGDirectDisplayID
    let bounds: CGRect
    var preview: Data? = nil

    func valid(now: Date, front: pid_t, screen: CGDirectDisplayID, rect: CGRect) -> Bool {
        (0..<6).contains(now.timeIntervalSince(time)) && pid == front && display == screen && bounds == rect
    }
}

func token() -> String { UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased() }

func excludeWindow(_ window: CGWindowID, owner: pid_t?, selfPID: pid_t, panel: Set<CGWindowID>) -> Bool {
    owner == selfPID || panel.contains(window)
}

@MainActor final class Desktop: ObservableObject {
    @Published var pin = ""
    @Published var message = "尚未共享"
    @Published var control = false
    @Published var until = Date()
    @Published var active = false
    private var share = ""
    private var gateway: Gateway?
    private var task: Task<Void, Never>?
    private var frames: [Snapshot] = []
    private var done: Set<String> = []

    func start() {
        guard !active else { return }
        guard CGPreflightScreenCaptureAccess() else {
            _ = CGRequestScreenCaptureAccess()
            message = "请在系统设置中允许录屏，然后重新打开本应用"
            return
        }
        if control && !AXIsProcessTrusted() {
            _ = AXIsProcessTrustedWithOptions(["AXTrustedCheckOptionPrompt": true] as CFDictionary)
            message = "请允许辅助功能，或取消「允许操作」仅查看画面"
            return
        }
        if control && vision.mode != .off && !vision.configured {
            message = "请检查视觉设置，或选择仅本机文字识别"
            return
        }
        guard let gateway = try? Gateway() else { message = "请先完成 Peak Remote 的 Mac 配对"; return }
        self.gateway = gateway
        pin = String(Int.random(in: 10000000...99999999))
        share = token()
        until = Date().addingTimeInterval(4 * 3600)
        active = true
        message = "正在连接 Hub…"
        task = Task { await loop(gateway, share) }
    }

    func stop() {
        guard active else { return }
        active = false
        vision.consent = false
        vision.key = ""
        endViewer()
        task?.cancel()
        task = nil
        let body: Object = ["share": share, "pin": pin, "stop": true]
        if let gateway {
            Task {
                _ = try? await gateway.post(body)
                gateway.session.invalidateAndCancel()
            }
        }
        gateway = nil
        frames.removeAll()
        done.removeAll()
        pin = ""
        share = ""
        message = "共享已结束"
    }

    private func unlocked() -> Bool {
        guard let session = CGSessionCopyCurrentDictionary() as? Object else { return false }
        return session["CGSSessionScreenIsLocked"] as? Bool != true &&
               session["kCGSSessionOnConsoleKey"] as? Bool != false
    }

    private var viewer: String?
    private var window = ""
    private var peer: PreviewPeer?
    private var direct = false
    private var commandJob: Task<Void, Never>?
    private var ack: Object = [:]
    private var video: Task<Void, Never>?
    private var windows: [Object] = []
    private var media: DesktopMedia?
    @Published var files = false
    @Published var sound = false
    @Published var lan = true
    @Published var vision = VisionService()
    @Published var incoming: Object?
    @Published var activity = ""
    @Published var watching = false

    private func endViewer() {
        commandJob?.cancel()
        commandJob = nil
        ack = [:]
        video?.cancel()
        video = nil
        media?.close()
        media = nil
        peer?.close()
        peer = nil
        incoming = nil
        viewer = nil
        window = ""
        windows.removeAll()
        direct = false
        watching = false
        frames.removeAll()
        activity = ""
    }

    func sendFile() {
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = false
        guard let media else { return }
        panel.begin { [weak self] response in
            guard response == .OK, let url = panel.url, self?.media === media else { return }
            media.send(url)
        }
    }
    func receiveFile(_ save: Bool) {
        guard let info = incoming else { return }
        media?.receive(info, save: save)
        incoming = nil
    }

    private func loop(_ gateway: Gateway, _ id: String) async {
        if control { DesktopLabel.warmUp() }
        let virtualMic = sound && AudioIO.hasVirtualMic
        while active && share == id && !Task.isCancelled {
            guard Date() < until, unlocked() else { stop(); return }
            let allow = control && AXIsProcessTrusted()
            var body: Object = ["share": id, "pin": pin, "control": allow, "files": files, "sound": sound, "virtualMic":virtualMic]
            if let viewer {
                body["client"] = viewer
                body["windows"] = windows
                body["answer"] = peer?.answer
            }
            body.merge(ack) { _, new in new }
            ack = [:]
            do {
                let response = try await gateway.post(body)
                guard share == id && !Task.isCancelled else { return }
                guard Date() < until && unlocked() else { stop(); return }
                let client = response["client"] as? String
                if viewer != client {
                    endViewer()
                    if let client {
                        viewer = client
                        watching = true
                        if lan { peer = PreviewPeer() }
                        let aux = DesktopMedia(gateway, ["share": id, "pin": pin, "client": client])
                        media = aux
                        aux.report = { [weak self,weak aux] value in
                            if let self, self.media === aux { self.activity = value }
                        }
                        video = Task { await stream(gateway, id, client) }
                    }
                }
                if let offer = response["offer"] as? String { peer?.accept(offer) }
                direct = response["direct"] as? Bool == true && peer?.ready == true
                incoming = response["incoming"] as? Object
                let target = response["window"] as? String ?? ""
                if window != target {
                    commandJob?.cancel()
                    ack = [:]
                    window = target
                    frames.removeAll()
                }
                let listen = sound && response["listen"] as? Bool == true
                let mic = sound && allow && response["mic"] as? Bool == true
                media?.audio(listen: listen, mic: mic)
                message = viewer == nil ? "等待手机连接" : (direct ? "WebRTC 直连" : "Hub 中转") + (allow && window.isEmpty ? " · 可操作" : " · 只读") + (listen ? " · 传音中" : "") + (mic ? " · 无线麦" : "")
                if let cmd = response["command"] as? Object, let request = cmd["id"] as? String,
                   done.insert(request).inserted {
                    // Recognition may take seconds on a cold system. Keep heartbeats running
                    // and discard its result if the viewer, target or command has changed.
                    commandJob?.cancel()
                    commandJob = Task {
                        guard !Task.isCancelled, viewer == client, share == id, unlocked() else { return }
                        var reply: Object
                        if cmd["kind"] as? String == "suggest", window.isEmpty, allow,
                           let name = cmd["text"] as? String, let frameID = cmd["frame"] as? String,
                           let frame = frames.first(where: { $0.id == frameID }) {
                            if let label = await DesktopLabel.suggest(name, in:frame, service:vision) {
                                reply = ["ack":request, "result":"done", "suggestion":label]
                            } else { reply = ["ack":request, "result":"missing"] }
                        } else {
                            let result = window.isEmpty ? await executeChecked(cmd) : "denied"
                            reply = ["ack": request, "result": result]
                        }
                        if !Task.isCancelled, viewer == client, share == id { ack = reply }
                    }
                }
            } catch {
                if share != id { return }
                message = "Hub 暂时断开，正在重新连接…"
                ack = [:]
                endViewer()
            }
            try? await Task.sleep(nanoseconds: viewer == nil ? 800_000_000 : 200_000_000)
        }
    }

    private func stream(_ gateway: Gateway, _ id: String, _ client: String) async {
        var errors = 0
        var compact = false
        var fastFrames = 0
        while active && share == id && viewer == client && !Task.isCancelled {
            guard unlocked(), Date() < until else { stop(); return }
            let selected = window
            do {
                let (frame,image) = try await capture(selected, compact:compact && !direct)
                guard share == id, viewer == client, !Task.isCancelled else { return }
                guard unlocked(), Date() < until else { stop(); return }
                if selected != window { continue }
                frames = frames.filter { Date().timeIntervalSince($0.time) < 6 }
                frames.append(frame)
                var payload: Object = ["op":"frame","share":id,"pin":pin,"client":client,"window":selected,"frame":frame.id]
                if !direct { payload["image"] = image }
                errors = 0
                do {
                    // Only registered frames can generate a command, even on a direct connection.
                    let start = ProcessInfo.processInfo.systemUptime
                    let r = try await gateway.post(payload)
                    let elapsed = ProcessInfo.processInfo.systemUptime - start
                    if !direct {
                        fastFrames = elapsed < 0.22 ? fastFrames + 1 : 0
                        if elapsed > 0.55 { compact = true }
                        if fastFrames >= 8 { compact = false }
                    }
                    if r["ok"] as? Bool == true, share == id, viewer == client, selected == window,
                       !Task.isCancelled, unlocked(), Date() < until {
                        peer?.publish(["image":image,"frame":frame.id,"window":selected])
                    }
                } catch { direct = false }
            } catch {
                if Task.isCancelled || share != id || viewer != client { return }
                errors += 1
                if selected.isEmpty && (errors >= 3 || !CGPreflightScreenCaptureAccess()) {
                    stop()
                    message = "无法读取主屏幕，请检查录屏权限后重新共享"
                    return
                }
                try? await Task.sleep(nanoseconds: 400_000_000)
            }
            try? await Task.sleep(nanoseconds: direct ? 75_000_000 : 230_000_000)
        }
    }

    private func capture(_ selected: String, compact: Bool) async throws -> (Snapshot, String) {
        let content = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: false)
        let displayID = CGMainDisplayID()
        guard let screen = content.displays.first(where: { $0.displayID == displayID }),
              let front = NSWorkspace.shared.frontmostApplication else { throw URLError(.cannotDecodeContentData) }
        let pid = ProcessInfo.processInfo.processIdentifier
        let filter: SCContentFilter
        let available = content.windows.filter {
            $0.isOnScreen && $0.windowLayer == 0 && $0.frame.width >= 100 && $0.frame.height >= 60 &&
                $0.owningApplication != nil && $0.owningApplication?.processID != pid
        }.prefix(50)
        windows = available.map { w in
            ["id":String(w.windowID), "name":String(((w.owningApplication?.applicationName ?? "") + " · " + (w.title ?? "")).prefix(86))]
        }
        var width = screen.width, height = screen.height
        if !selected.isEmpty {
            guard let target = available.first(where: { String($0.windowID) == selected }) else {
                throw URLError(.resourceUnavailable)
            }
            filter = SCContentFilter(desktopIndependentWindow: target)
            width = Int(target.frame.width)
            height = Int(target.frame.height)
        } else if let own = content.applications.first(where: { $0.processID == pid }) {
            filter = SCContentFilter(display: screen, excludingApplications: [own], exceptingWindows: [])
        } else {
            // ScreenCaptureKit can omit our process when its panel is hidden or on another Space.
            // Still exclude any known panel windows, including ones without owner metadata.
            let panel = Set(NSApp.windows.compactMap { CGWindowID(exactly: $0.windowNumber) })
            let windows = content.windows.filter {
                excludeWindow($0.windowID, owner: $0.owningApplication?.processID, selfPID: pid, panel: panel)
            }
            filter = SCContentFilter(display: screen, excludingWindows: windows)
        }
        let config = SCStreamConfiguration()
        let scale = min(1.0, (compact ? 1024.0 : 1600.0) / Double(max(width, height)))
        config.width = Int(Double(width) * scale)
        config.height = Int(Double(height) * scale)
        config.showsCursor = true
        var frame = Snapshot(id: token(), time: Date(), pid: front.processIdentifier,
                             display: displayID, bounds: CGDisplayBounds(displayID))
        let image = try await SCScreenshotManager.captureImage(contentFilter: filter, configuration: config)
        let rep = NSBitmapImageRep(cgImage: image)
        for quality in [compact ? 0.5 : 0.68, 0.45, 0.25] {
            if let jpg = rep.representation(using: .jpeg, properties: [.compressionFactor: quality]), jpg.count < 670000 {
                frame.preview = jpg
                return (frame, jpg.base64EncodedString())
            }
        }
        throw URLError(.dataLengthExceedsMaximum)
    }

    private func executeChecked(_ cmd: Object) async -> String {
        guard cmd["kind"] as? String == "pressLabel" else { return execute(cmd) }
        guard let name = cmd["text"] as? String, name.count <= 80,
              let id = cmd["frame"] as? String, let f = frames.first(where: { $0.id == id }),
              control, unlocked(), AXIsProcessTrusted(), window.isEmpty else { return "denied" }
        guard let point = await DesktopLabel.find(name, in: f) else { return "missing" }
        guard let current = frames.last, window.isEmpty, current.pid == f.pid,
              let verified = await DesktopLabel.find(name, in: current),
              abs(point.x - verified.x) < 0.006, abs(point.y - verified.y) < 0.006,
              Date() < until, !Task.isCancelled else { return "stale" }
        var click = cmd
        click["kind"] = "click"
        click["x"] = Double(point.x)
        click["y"] = Double(point.y)
        return execute(click)
    }

    private func execute(_ cmd: Object) -> String {
        guard !Task.isCancelled && active && Date() < until && window.isEmpty && control && AXIsProcessTrusted() && unlocked() else { return "denied" }
        guard let key = cmd["frame"] as? String, let f = frames.first(where: { $0.id == key }),
              let front = NSWorkspace.shared.frontmostApplication,
              f.valid(now: Date(), front: front.processIdentifier, screen: CGMainDisplayID(),
                      rect: CGDisplayBounds(CGMainDisplayID())),
              let kind = cmd["kind"] as? String else { return "stale" }
        if kind == "codex" || kind == "browser" || kind == "next" {
            let apps = NSWorkspace.shared.runningApplications.filter {
                $0.activationPolicy == .regular && $0.processIdentifier != ProcessInfo.processInfo.processIdentifier
            }
            let ids = kind == "codex" ? ["com.openai.codex", "com.openai.chat"] :
                ["com.apple.Safari", "com.google.Chrome", "org.mozilla.firefox", "com.microsoft.edgemac", "company.thebrowser.Browser"]
            var app = ids.compactMap { id in apps.first { $0.bundleIdentifier == id } }.first
            if kind == "next" {
                let i = apps.firstIndex(of: front) ?? -1
                app = apps.isEmpty ? nil : apps[(i + 1) % apps.count]
            }
            guard let app else { return "missing" }
            return app.activate(options: []) ? "done" : "failed"
        }
        guard front.processIdentifier != ProcessInfo.processInfo.processIdentifier else { return "denied" }
        switch kind {
        case "click":
            guard let x = cmd["x"] as? Double, let y = cmd["y"] as? Double,
                  (0...1).contains(x), (0...1).contains(y) else { return "failed" }
            let p = CGPoint(x: f.bounds.minX + x * (f.bounds.width - 1), y: f.bounds.minY + y * (f.bounds.height - 1))
            guard let down = CGEvent(mouseEventSource: nil, mouseType: .leftMouseDown, mouseCursorPosition: p, mouseButton: .left),
                  let up = CGEvent(mouseEventSource: nil, mouseType: .leftMouseUp, mouseCursorPosition: p, mouseButton: .left)
            else { return "failed" }
            down.post(tap: .cghidEventTap)
            up.post(tap: .cghidEventTap)
        case "up", "down":
            guard let event = CGEvent(scrollWheelEvent2Source: nil, units: .line, wheelCount: 1,
                                      wheel1: kind == "up" ? 7 : -7, wheel2: 0, wheel3: 0) else { return "failed" }
            event.post(tap: .cghidEventTap)
        case "type":
            guard let text = cmd["text"] as? String, !text.isEmpty, text.count <= 2000,
                  text.rangeOfCharacter(from: .controlCharacters) == nil else { return "failed" }
            var element: CFTypeRef?
            let app = AXUIElementCreateApplication(f.pid)
            guard AXUIElementCopyAttributeValue(app, kAXFocusedUIElementAttribute as CFString, &element) == .success,
                  let element, CFGetTypeID(element) == AXUIElementGetTypeID() else { return "missing" }
            let field = element as! AXUIElement
            var role: CFTypeRef?
            AXUIElementCopyAttributeValue(field, kAXSubroleAttribute as CFString, &role)
            guard role as? String != "AXSecureTextField",
                  AXUIElementSetAttributeValue(field, kAXSelectedTextAttribute as CFString, text as CFString) == .success
            else { return "denied" }
        default:
            let keys: [String: CGKeyCode] = ["enter": 36, "escape": 53, "save": 1, "refresh": 15]
            guard let code = keys[kind],
                  let down = CGEvent(keyboardEventSource: nil, virtualKey: code, keyDown: true),
                  let up = CGEvent(keyboardEventSource: nil, virtualKey: code, keyDown: false) else { return "failed" }
            if kind == "save" || kind == "refresh" { down.flags = .maskCommand; up.flags = .maskCommand }
            down.postToPid(f.pid)
            up.postToPid(f.pid)
        }
        return "done"
    }
}
