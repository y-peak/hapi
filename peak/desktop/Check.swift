import Foundation
import CoreGraphics

@main struct Check {
    static func main() {
        let now = Date()
        let rect = CGRect(x: 0, y: 0, width: 1440, height: 900)
        let frame = Snapshot(id: token(), time: now, pid: 1, display: 2, bounds: rect)
        precondition(frame.valid(now: now, front: 1, screen: 2, rect: rect))
        precondition(!frame.valid(now: now, front: 3, screen: 2, rect: rect))
        precondition(!frame.valid(now: now, front: 1, screen: 3, rect: rect))
        precondition(!frame.valid(now: now, front: 1, screen: 2, rect: .zero))
        precondition(!frame.valid(now: now.addingTimeInterval(7), front: 1, screen: 2, rect: rect))
        // A minimized panel may disappear from the shareable applications list.
        let panel: Set<CGWindowID> = [70]
        precondition(excludeWindow(70, owner: nil, selfPID: 8, panel: panel))
        precondition(excludeWindow(71, owner: 8, selfPID: 8, panel: panel))
        precondition(!excludeWindow(72, owner: 9, selfPID: 8, panel: panel))
        precondition(!excludeWindow(72, owner: nil, selfPID: 8, panel: []))
        precondition(Gateway.validReply(["ok":true], for:["op":"frame"]))
        precondition(Gateway.validReply(["ok":true], for:["op":"audio"]))
        precondition(Gateway.validReply(["ok":false], for:["op":"file"]))
        precondition(!Gateway.validReply(["ok":true], for:[:]))
        precondition(Gateway.validReply(["watch":false], for:[:]))
        let labels: [(String,CGRect)] = [("Save",CGRect(x:0.2,y:0.1,width:0.1,height:0.2))]
        precondition(DesktopLabel.unique("save",labels) == CGPoint(x:0.25,y:0.8))
        precondition(DesktopLabel.unique("save",labels+labels) == nil)
        precondition(DesktopLabel.unique("Sa",labels) == nil)
        let candidate = "a=candidate:1 1 udp 2122260223 name.local 5555 typ host\r\n"
        precondition(LocalRoute.withLAN(candidate, hosts:["192.168.1.2"]).contains("192.168.1.2 5555"))
        precondition(LocalRoute.withLAN(candidate, hosts:[]) == candidate)
        print("Frame and shared window checks passed")
    }
}
