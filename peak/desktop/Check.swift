import Foundation
import CoreGraphics

@main struct Check {
    static func main() {
        let now = Date()
        let issued = Int(now.timeIntervalSince1970)
        let expires = issued + 10 * 3600
        let args = ["PeakDesktop", "--view-once", String(issued), String(expires)]
        precondition(ViewRequest.parse(args, now: now)?.until == Date(timeIntervalSince1970: Double(expires)))
        precondition(ViewRequest.parse(["PeakDesktop"], now: now) == nil)
        precondition(ViewRequest.parse(args + ["--control"], now: now) == nil)
        precondition(ViewRequest.parse(args, now: now.addingTimeInterval(-5)) == nil)
        precondition(ViewRequest.parse(args, now: now.addingTimeInterval(100)) == nil)
        precondition(ViewRequest.parse(["app","--view-once",String(issued),String(issued + 43201)], now: now) == nil)
        precondition(ViewRequest.parse(["app","--view-once",String(issued),String(issued)], now: now) == nil)
        precondition(ViewRequest.parse(["app","--view-once",String(issued),"nan"], now: now) == nil)
        precondition(ViewRequest.parse(["app","--view-once",String(issued),"9223372036854775807"], now: now) == nil)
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
        print("Frame, window and message checks passed")
    }
}
