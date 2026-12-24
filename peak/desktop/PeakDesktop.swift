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

    func valid(now: Date, front: pid_t, screen: CGDirectDisplayID, rect: CGRect) -> Bool {
        (0..<6).contains(now.timeIntervalSince(time)) && pid == front && display == screen && bounds == rect
    }
}

func token() -> String { UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased() }

func excludeWindow(_ window: CGWindowID, owner: pid_t?, selfPID: pid_t, panel: Set<CGWindowID>) -> Bool {
    owner == selfPID || panel.contains(window)
}

// Only a fresh, local launch can request this mode. Never restore it from preferences,
// a previous window, a URL or a Hub request.
struct ViewRequest {
    let until: Date
    static func parse(_ args: [String], now: Date) -> ViewRequest? {
        guard args.count == 4, args[1] == "--view-once",
              let start = Int64(args[2]), let end = Int64(args[3]) else { return nil }
        let age = now.timeIntervalSince1970 - Double(start)
        let duration = Double(end) - Double(start)
        guard age >= 0, age < 90, duration > age, duration <= 12 * 3600 else { return nil }
        return ViewRequest(until: Date(timeIntervalSince1970: Double(end)))
    }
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
    private var checkedLaunch = false
    private var expiry: Task<Void,Never>?
    private var awake: NSObjectProtocol?
    @Published private(set) var timedView = false
    @Published var longView = false
    @Published private(set) var needsRecording = false

    private func unavailable(_ reason: String) {
        guard let gateway = try? Gateway() else { return }
        Task {
            defer { gateway.session.finishTasksAndInvalidate() }
            _ = try? await gateway.post(["op":"availability","reason":reason])
        }
    }

    func checkLaunch() {
        guard !checkedLaunch else { return }
        checkedLaunch = true
        let args = CommandLine.arguments
        guard args.contains("--view-once") else { return }
        guard let request = ViewRequest.parse(args, now: Date()) else {
            message = "限时查看请求已过期或无效"
            report("invalid-request")
            return
        }
        longView = true
        start(viewUntil: request.until)
    }

    private func report(_ state: String) {
        guard CommandLine.arguments.contains("--view-once") else { return }
        // No tokens, window titles, file names or image data.
        FileHandle.standardOutput.write(Data(("peak-view " + state + "\n").utf8))
    }

    func start() {
        start(viewUntil: longView ? Date().addingTimeInterval(12 * 3600) : nil)
    }

    private func start(viewUntil: Date?) {
        guard !active else { return }
        guard unlocked() else {
            message = "请先解锁 Mac"
            report("locked")
            unavailable("locked")
            return
        }
        if viewUntil != nil {
            control = false
            extraScreens = false
            files = false
            sound = false
        }
        if !CGPreflightScreenCaptureAccess() {
            message = "请在系统设置中允许录屏，然后重新打开本应用"
            report("screen-permission-required")
            needsRecording = true
            guard CGRequestScreenCaptureAccess(), CGPreflightScreenCaptureAccess() else {
                unavailable("permission")
                return
            }
        }
        needsRecording = false
        if control && !AXIsProcessTrusted() {
            _ = AXIsProcessTrustedWithOptions(["AXTrustedCheckOptionPrompt": true] as CFDictionary)
            message = "请允许辅助功能，或取消「允许操作」仅查看画面"
            unavailable("accessibility")
            return
        }
        guard let gateway = try? Gateway() else {
            message = "请先完成 Peak Remote 的 Mac 配对"
            report("pairing-required")
            return
        }
        let deadline = viewUntil ?? Date().addingTimeInterval(4 * 3600)
        let remaining = deadline.timeIntervalSinceNow
        guard remaining > 0, remaining <= 43200, unlocked() else {
            message = "共享请求已过期或 Mac 已锁定"
            report("expired-or-locked")
            return
        }
        self.gateway = gateway
        pin = String(Int.random(in: 10000000...99999999))
        share = token()
        let id = share
        until = deadline
        timedView = viewUntil != nil
        if timedView {
            awake = ProcessInfo.processInfo.beginActivity(
                options: [.idleSystemSleepDisabled, .idleDisplaySleepDisabled],
                reason: "Peak Remote 限时只读共享")
        }
        active = true
        message = "正在连接 Hub…"
        report("starting")
        // Also stop on a monotonic deadline when a network request stalls or the clock moves back.
        expiry = Task { [weak self] in
            do { try await Task.sleep(nanoseconds: UInt64(remaining * 1_000_000_000)) }
            catch { return }
            guard self?.share == id else { return }
            self?.stop(reason:"expired")
        }
        task = Task { await loop(gateway, id) }
    }

    func stop(reason: String = "stopped") {
        guard active else { return }
        active = false
        expiry?.cancel()
        expiry = nil
        if let awake { ProcessInfo.processInfo.endActivity(awake) }
        awake = nil
        timedView = false
        longView = false
        report("stopped")
        endViewer()
        task?.cancel()
        task = nil
        let body: Object = ["share": share, "pin": pin, "stop": true, "reason":reason]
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
    private var ack: Object = [:]
    private var video: Task<Void, Never>?
    private var windows: [Object] = []
    private var media: DesktopMedia?
    @Published var files = false
    @Published var sound = false
    @Published var lan = true
    @Published var extraScreens = false
    private var offerKey: String?
    private var relayKey: String?
    private var relayTask: Task<Void,Never>?
    private var lastRelay = Date.distantPast
    private var streaming: Task<Void,Never>?
    private var lastVideo: Snapshot?
    private var captureGeneration = 0
    private var live: ScreenVideo?
    @Published var incoming: Object?
    @Published var activity = ""
    @Published var watching = false

    private func stopVideo() {
        captureGeneration += 1
        relayTask?.cancel()
        relayTask = nil
        relayKey = nil
        lastRelay = .distantPast
        streaming?.cancel()
        streaming = nil
        live?.stop()
        live = nil
        lastVideo = nil
        direct = false
    }

    private func endViewer() {
        stopVideo()
        offerKey = nil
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
        let virtualMic = sound && AudioIO.hasVirtualMic
        var online = false
        while active && share == id && !Task.isCancelled {
            guard Date() < until, unlocked() else { stop(reason: Date() >= until ? "expired" : "locked"); return }
            let allow = !timedView && control && AXIsProcessTrusted()
            var body: Object = ["share": id, "pin": pin, "control": allow, "files": files, "sound": sound, "virtualMic":virtualMic]
            body["remaining"] = max(1, min(43200, Int(ceil(until.timeIntervalSinceNow))))
            if let viewer {
                body["client"] = viewer
                body["windows"] = windows
                body["answer"] = peer?.answer
                body["offerKey"] = offerKey
                body["window"] = window
                if direct, let frame = lastVideo, Date().timeIntervalSince(frame.time) < 1.3 {
                    // Signaling carries a short-lived input reference, never the video bytes.
                    body["frame"] = frame.id
                    remember(frame)
                }
            }
            body.merge(ack) { _, new in new }
            ack = [:]
            do {
                let response = try await gateway.post(body)
                guard share == id && !Task.isCancelled else { return }
                guard Date() < until && unlocked() else { stop(reason: Date() >= until ? "expired" : "locked"); return }
                if !online { report("online"); online = true }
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
                incoming = response["incoming"] as? Object
                let target = response["window"] as? String ?? ""
                if window != target {
                    ack = [:]
                    stopVideo()
                    peer?.close()
                    offerKey = nil
                    window = target
                    frames.removeAll()
                }
                if let offer = response["offer"] as? String, let key = response["offerKey"] as? String {
                    if key != offerKey {
                        stopVideo()
                        peer?.close()
                        offerKey = key
                    }
                    peer?.accept(offer)
                }
                let requested = response["relayKey"] as? String
                if requested != relayKey, requested != nil {
                    stopVideo()
                }
                relayKey = requested
                if (peer?.ready == true || relayKey != nil), let viewer {
                    if streaming == nil { beginVideo(gateway, id, viewer) }
                    direct = peer?.ready == true && response["direct"] as? Bool == true && lastVideo != nil
                } else if streaming != nil { stopVideo() }
                let listen = sound && response["listen"] as? Bool == true
                let mic = sound && allow && response["mic"] as? Bool == true
                media?.audio(listen: listen, mic: mic)
                message = viewer == nil ? "等待手机连接" : (direct ? "H.264 直连" : Date().timeIntervalSince(lastRelay) < 1.5 ? "H.264 中转" : "Hub 预览") + (allow && window.isEmpty ? " · 可操作" : " · 只读") + (listen ? " · 传音中" : "") + (mic ? " · 无线麦" : "")
                if let cmd = response["command"] as? Object, let request = cmd["id"] as? String,
                   done.insert(request).inserted {
                    let result = window.isEmpty ? execute(cmd) : "denied"
                    ack = ["ack":request, "result":result]
                }
            } catch {
                if share != id { return }
                if online { report("reconnecting"); online = false }
                message = "Hub 暂时断开，正在重新连接…"
                ack = [:]
                endViewer()
            }
            try? await Task.sleep(nanoseconds: viewer == nil ? 800_000_000 : 200_000_000)
        }
    }

    private func remember(_ snapshot: Snapshot) {
        frames.removeAll { $0.id == snapshot.id || Date().timeIntervalSince($0.time) >= 6 }
        frames.append(snapshot)
    }

    private func beginVideo(_ gateway: Gateway, _ id: String, _ client: String) {
        let selected = window, generation = captureGeneration
        let capture = ScreenVideo()
        let encoder = RelayEncoder()
        var nextSend = Date.distantPast
        live = capture
        streaming = Task {
            defer {
                if generation == captureGeneration {
                    capture.stop()
                    streaming = nil
                    live = nil
                    lastVideo = nil
                    direct = false
                }
            }
            do {
                let (filter, config) = try await plan(selected,compact:false)
                try await capture.start(filter,config)
                let fullWidth = config.width, fullHeight = config.height
                var reduced = false
                let display = CGMainDisplayID(), bounds = CGDisplayBounds(display)
                let started = Date()
                while share == id && viewer == client && !Task.isCancelled && generation == captureGeneration {
                    guard unlocked(), Date() < until else { stop(reason: Date() >= until ? "expired" : "locked"); return }
                    guard CGMainDisplayID() == display, CGDisplayBounds(display) == bounds else { return }
                    let reduce = !direct && relayKey != nil && encoder.compact
                    if reduced != reduce && relayTask == nil {
                        let scale = reduce ? min(1.0, 1024.0 / Double(max(fullWidth, fullHeight))) : 1.0
                        try await capture.resize(config, width:Int(Double(fullWidth)*scale), height:Int(Double(fullHeight)*scale))
                        reduced = reduce
                        continue
                    }
                    if let pixel = try capture.take(), let front = NSWorkspace.shared.frontmostApplication {
                        peer?.publish(pixel)
                        let frame = Snapshot(id:token(),time:Date(),pid:front.processIdentifier,display:display,bounds:bounds)
                        lastVideo = frame
                        // One in flight. Capture continues during network delays and drops obsolete frames.
                        if let key = relayKey, !direct, relayTask == nil, Date() >= nextSend {
                            nextSend = Date().addingTimeInterval(encoder.interval)
                            relayTask = Task {
                                defer { if generation == captureGeneration { relayTask = nil } }
                                do {
                                    let (packet,isKey) = try await encoder.encode(pixel)
                                    guard !Task.isCancelled, generation == captureGeneration, viewer == client,
                                          key == relayKey, !direct, unlocked(), Date() < until else { return }
                                    remember(frame)
                                    let reply = try await gateway.post(["op":"avc","share":id,"pin":pin,"client":client,
                                        "window":selected,"relayKey":key,"frame":frame.id,
                                        "video":packet.base64EncodedString(),"key":isKey])
                                    guard !Task.isCancelled, generation == captureGeneration else { return }
                                    if reply["ok"] as? Bool == true {
                                        lastRelay = Date()
                                        encoder.observe(Date().timeIntervalSince(frame.time))
                                    }
                                    else { encoder.refresh() }
                                } catch { encoder.refresh() }
                            }
                        }
                    }
                    if Date().timeIntervalSince(lastVideo?.time ?? started) > 3 { return }
                    try await Task.sleep(nanoseconds:36_000_000)
                }
            } catch { return }
        }
    }

    private func stream(_ gateway: Gateway, _ id: String, _ client: String) async {
        var errors = 0
        var compact = false
        var fastFrames = 0
        var refreshed = Date.distantPast
        while active && share == id && viewer == client && !Task.isCancelled {
            guard unlocked(), Date() < until else { stop(reason: Date() >= until ? "expired" : "locked"); return }
            let selected = window
            if direct || Date().timeIntervalSince(lastRelay) < 1.5 {
                if Date().timeIntervalSince(refreshed) > 2 {
                    refreshed = Date()
                    do { _ = try await plan(selected, compact:false) }
                    catch { if selected == window && !Task.isCancelled { stopVideo() } }
                }
                try? await Task.sleep(nanoseconds:150_000_000)
                continue
            }
            do {
                let (frame,image) = try await capture(selected, compact:compact && !direct)
                guard share == id, viewer == client, !Task.isCancelled else { return }
                guard unlocked(), Date() < until else { stop(reason: Date() >= until ? "expired" : "locked"); return }
                if selected != window || direct || Date().timeIntervalSince(lastRelay) < 1.5 { continue }
                remember(frame)
                let payload: Object = ["op":"frame","share":id,"pin":pin,"client":client,"window":selected,
                                       "frame":frame.id,"image":image]
                errors = 0
                do {
                    // Only registered frames can generate a command, even on a direct connection.
                    let start = ProcessInfo.processInfo.systemUptime
                    _ = try await gateway.post(payload)
                    let elapsed = ProcessInfo.processInfo.systemUptime - start
                    if !direct {
                        fastFrames = elapsed < 0.22 ? fastFrames + 1 : 0
                        if elapsed > 0.55 { compact = true }
                        if fastFrames >= 8 { compact = false }
                    }
                } catch { direct = false }
            } catch {
                if Task.isCancelled || share != id || viewer != client { return }
                errors += 1
                if selected.isEmpty && (errors >= 3 || !CGPreflightScreenCaptureAccess()) {
                    stop(reason:"capture")
                    message = "无法读取主屏幕，请检查录屏权限后重新共享"
                    return
                }
                try? await Task.sleep(nanoseconds: 400_000_000)
            }
            try? await Task.sleep(nanoseconds: 230_000_000)
        }
    }

    private func plan(_ selected: String, compact: Bool) async throws -> (SCContentFilter, SCStreamConfiguration) {
        let content = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: false)
        let primary = CGMainDisplayID()
        let displayID = selected.hasPrefix("d") && extraScreens ? UInt32(selected.dropFirst()) ?? 0 : primary
        guard let screen = content.displays.first(where: { $0.displayID == displayID }) else { throw URLError(.cannotDecodeContentData) }
        if selected.hasPrefix("d") && (!extraScreens || displayID == primary) { throw URLError(.resourceUnavailable) }
        let pid = ProcessInfo.processInfo.processIdentifier
        let filter: SCContentFilter
        let available = content.windows.filter {
            $0.isOnScreen && $0.windowLayer == 0 && $0.frame.width >= 100 && $0.frame.height >= 60 &&
                $0.owningApplication != nil && $0.owningApplication?.processID != pid
        }.prefix(50)
        let displays: [Object] = extraScreens ? content.displays.filter { $0.displayID != primary }
            .enumerated().map { index, screen in
                ["id":"d\(screen.displayID)", "name":"显示器 \(index + 2) · \(screen.width) × \(screen.height)"]
            } : []
        windows = displays + available.map { w in
            ["id":String(w.windowID), "name":String(((w.owningApplication?.applicationName ?? "") + " · " + (w.title ?? "")).prefix(86))]
        }
        var width = screen.width, height = screen.height
        if !selected.isEmpty && !selected.hasPrefix("d") {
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
        return (filter, config)
    }

    private func capture(_ selected:String,compact:Bool) async throws -> (Snapshot,String) {
        let (filter, config) = try await plan(selected,compact:compact)
        try Task.checkCancellation()
        guard let front = NSWorkspace.shared.frontmostApplication, unlocked(), Date() < until else { throw URLError(.cancelled) }
        let displayID = CGMainDisplayID()
        let frame = Snapshot(id: token(), time: Date(), pid: front.processIdentifier,
                             display: displayID, bounds: CGDisplayBounds(displayID))
        let image = try await SCScreenshotManager.captureImage(contentFilter: filter, configuration: config)
        let rep = NSBitmapImageRep(cgImage: image)
        for quality in [compact ? 0.5 : 0.68, 0.45, 0.25] {
            if let jpg = rep.representation(using: .jpeg, properties: [.compressionFactor: quality]), jpg.count < 670000 {
                return (frame, jpg.base64EncodedString())
            }
        }
        throw URLError(.dataLengthExceedsMaximum)
    }

    private func execute(_ cmd: Object) -> String {
        guard !Task.isCancelled && active && !timedView && Date() < until && window.isEmpty && control && AXIsProcessTrusted() && unlocked() else { return "denied" }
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
        case "click", "rightClick", "doubleClick":
            guard let x = cmd["x"] as? Double, let y = cmd["y"] as? Double,
                  (0...1).contains(x), (0...1).contains(y) else { return "failed" }
            let p = CGPoint(x: f.bounds.minX + x * (f.bounds.width - 1), y: f.bounds.minY + y * (f.bounds.height - 1))
            let right = kind == "rightClick"
            let button: CGMouseButton = right ? .right : .left
            guard let down = CGEvent(mouseEventSource: nil, mouseType: right ? .rightMouseDown : .leftMouseDown,
                                     mouseCursorPosition: p, mouseButton: button),
                  let up = CGEvent(mouseEventSource: nil, mouseType: right ? .rightMouseUp : .leftMouseUp,
                                   mouseCursorPosition: p, mouseButton: button) else { return "failed" }
            for count in 1...(kind == "doubleClick" ? 2 : 1) {
                for event in [down, up] {
                    event.setIntegerValueField(.mouseEventClickState, value: Int64(count))
                    event.post(tap: .cghidEventTap)
                }
            }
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
            let keys: [String: CGKeyCode] = ["enter": 36, "escape": 53, "save": 1, "refresh": 15,
                "left":123, "right":124, "arrowDown":125, "arrowUp":126, "tab":48, "backspace":51,
                "undo":6, "lineStart":123, "lineEnd":124]
            guard let code = keys[kind],
                  let down = CGEvent(keyboardEventSource: nil, virtualKey: code, keyDown: true),
                  let up = CGEvent(keyboardEventSource: nil, virtualKey: code, keyDown: false) else { return "failed" }
            if ["save", "refresh", "undo", "lineStart", "lineEnd"].contains(kind) { down.flags = .maskCommand; up.flags = .maskCommand }
            down.postToPid(f.pid)
            up.postToPid(f.pid)
        }
        return "done"
    }
}
