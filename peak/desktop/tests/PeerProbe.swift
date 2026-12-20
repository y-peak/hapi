import WebKit

typealias Object = [String: Any]

@main @MainActor struct PeerProbe {
    static func main() {
        let app = NSApplication.shared
        let peer = PreviewPeer()
        let root = URL(fileURLWithPath: CommandLine.arguments[1])
        Task {
            let image = String(repeating: "X", count: 210000)
            for frame in 0..<180 {
                if let offer = try? String(contentsOf: root.appendingPathComponent("offer"), encoding: .utf8) {
                    peer.accept(offer)
                }
                if let answer = peer.answer {
                    try? answer.write(to: root.appendingPathComponent("answer"), atomically: true, encoding: .utf8)
                }
                if peer.ready { peer.publish(["frame": String(frame), "image": image, "window": ""]) }
                if FileManager.default.fileExists(atPath: root.appendingPathComponent("ok").path) {
                    peer.close()
                    exit(0)
                }
                try? await Task.sleep(nanoseconds: 100_000_000)
            }
            peer.close()
            exit(2)
        }
        app.run()
    }
}
