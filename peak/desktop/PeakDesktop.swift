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

    func post(_ body: Object) async throws -> Object {
        var req = URLRequest(url: endpoint)
        req.httpMethod = "POST"
        req.setValue("Bearer " + key, forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: req)
        guard (response as? HTTPURLResponse)?.statusCode == 200,
              let reply = try JSONSerialization.jsonObject(with: data) as? Object,
              reply["watch"] is Bool else { throw URLError(.badServerResponse) }
        return reply
    }
}

struct Snapshot {
    let id: String
    let time: Date
    let pid: pid_t
    let display: CGDirectDisplayID
    let bounds: CGRect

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

    private func loop(_ gateway: Gateway, _ id: String) async {
        var client: String?
        var ack: Object = [:]
        while active && share == id && !Task.isCancelled {
            guard Date() < until, unlocked() else { stop(); return }
            let allow = control && AXIsProcessTrusted()
            var body: Object = ["share": id, "pin": pin, "control": allow]
            if let client {
                do {
                    let (frame, image) = try await capture()
                    guard share == id, !Task.isCancelled, unlocked(), Date() < until else {
                        if share == id { stop() }
                        return
                    }
                    frames = frames.filter { Date().timeIntervalSince($0.time) < 6 }
                    frames.append(frame)
                    body["client"] = client
                    body["frame"] = frame.id
                    body["image"] = image
                } catch {
                    if share == id {
                        stop()
                        message = "无法读取主屏幕，请检查录屏权限后重新共享"
                    }
                    return
                }
            }
            body.merge(ack) { _, new in new }
            do {
                let response = try await gateway.post(body)
                guard share == id && !Task.isCancelled else { return }
                guard Date() < until && unlocked() else { stop(); return }
                ack = [:]
                let viewer = response["client"] as? String
                if viewer != client { frames.removeAll() }
                client = viewer
                message = viewer == nil ? "等待手机连接" : (allow ? "手机正在查看 · 可操作" : "手机正在查看 · 只读")
                if let cmd = response["command"] as? Object, let request = cmd["id"] as? String,
                   done.insert(request).inserted {
                    let result = execute(cmd)
                    ack = ["ack": request, "result": result]
                }
            } catch {
                if share != id { return }
                message = "Hub 暂时断开，正在重新连接…"
                client = nil
                frames.removeAll()
            }
            try? await Task.sleep(nanoseconds: client == nil ? 1_500_000_000 : 360_000_000)
        }
    }

    private func capture() async throws -> (Snapshot, String) {
        let content = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: false)
        let displayID = CGMainDisplayID()
        guard let screen = content.displays.first(where: { $0.displayID == displayID }),
              let front = NSWorkspace.shared.frontmostApplication else { throw URLError(.cannotDecodeContentData) }
        let pid = ProcessInfo.processInfo.processIdentifier
        let filter: SCContentFilter
        if let own = content.applications.first(where: { $0.processID == pid }) {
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
        let scale = min(1.0, 1600.0 / Double(max(screen.width, screen.height)))
        config.width = Int(Double(screen.width) * scale)
        config.height = Int(Double(screen.height) * scale)
        config.showsCursor = true
        let frame = Snapshot(id: token(), time: Date(), pid: front.processIdentifier,
                             display: displayID, bounds: CGDisplayBounds(displayID))
        let image = try await SCScreenshotManager.captureImage(contentFilter: filter, configuration: config)
        let rep = NSBitmapImageRep(cgImage: image)
        for quality in [0.68, 0.45, 0.25] {
            if let jpg = rep.representation(using: .jpeg, properties: [.compressionFactor: quality]), jpg.count < 670000 {
                return (frame, jpg.base64EncodedString())
            }
        }
        throw URLError(.dataLengthExceedsMaximum)
    }

    private func execute(_ cmd: Object) -> String {
        guard active && control && AXIsProcessTrusted() && unlocked() else { return "denied" }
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
