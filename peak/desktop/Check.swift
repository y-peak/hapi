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
        print("Frame and shared window checks passed")
    }
}
