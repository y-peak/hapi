import WebKit

@MainActor final class PreviewPeer: NSObject, WKScriptMessageHandler {
    private let page = WKWebView()
    private(set) var answer: String?
    private(set) var ready = false
    private var offer = ""
    override init() {
        super.init()
        guard let url = Bundle.main.url(forResource: "peak-peer", withExtension: "html"),
              let html = try? String(contentsOf: url, encoding: .utf8) else { return }
        page.configuration.userContentController.add(self, name: "peak")
        page.loadHTMLString(html, baseURL: URL(string: "https://peak.invalid/"))
    }
    func accept(_ sdp: String) {
        guard offer != sdp, sdp.count <= 32768, !page.isLoading else { return }
        offer = sdp
        ready = false
        answer = nil
        page.callAsyncJavaScript("await start(sdp)", arguments: ["sdp":sdp], in: nil, in: .page) { [weak self] result in
            if case .failure = result { self?.offer = "" }
        }
    }
    func publish(_ frame: Object) {
        if ready { page.callAsyncJavaScript("publish(frame)", arguments: ["frame":frame], in: nil, in: .page, completionHandler: nil) }
    }
    func close() {
        ready = false
        page.configuration.userContentController.removeScriptMessageHandler(forName: "peak")
        page.evaluateJavaScript("reset()")
    }
    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let body = message.body as? Object else { return }
        if body["kind"] as? String == "answer" { answer = (body["value"] as? String).map { LocalRoute.withLAN($0, hosts:LocalRoute.addresses()) } }
        if body["kind"] as? String == "open" { ready = true }
    }
}

// Publish this host's LAN candidates alongside WebKit's mDNS names only to the
// authenticated viewer. Isolated Wi-Fi networks often cannot resolve .local.
enum LocalRoute {
    static func addresses() -> [String] {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let first = list else { return [] }
        defer { freeifaddrs(first) }
        var result: [String] = []
        for item in sequence(first:first,next: { $0.pointee.ifa_next }) {
            let device = item.pointee
            guard String(cString:device.ifa_name).hasPrefix("en"), let sa = device.ifa_addr,
                  Int32(sa.pointee.sa_family) == AF_INET else { continue }
            let host = sa.withMemoryRebound(to:sockaddr_in.self,capacity:1) { ptr in
                String(cString:inet_ntoa(ptr.pointee.sin_addr))
            }
            let octets = host.split(separator:".").compactMap { Int($0) }
            if octets.count == 4 && (octets[0] == 10 || (octets[0] == 192 && octets[1] == 168) ||
                (octets[0] == 172 && (16...31).contains(octets[1]))) {
                result.append(host)
            }
        }
        return Array(result.prefix(3))
    }

    static func withLAN(_ sdp: String, hosts: [String]) -> String {
        let lines = sdp.components(separatedBy:"\r\n")
        var out: [String] = []
        for line in lines {
            out.append(line)
            let fields = line.components(separatedBy:" ")
            guard fields.count >= 8, line.hasPrefix("a=candidate:"), fields[2].lowercased() == "udp",
                  fields[4].hasSuffix(".local"), fields[7] == "host" else { continue }
            for (i, host) in hosts.enumerated() {
                var copy = fields
                copy[0] = "a=candidate:peak\(i)\(out.count)"
                copy[4] = host
                out.append(copy.joined(separator:" "))
            }
        }
        return out.joined(separator:"\r\n")
    }
}
