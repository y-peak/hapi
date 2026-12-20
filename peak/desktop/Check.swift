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
        print("Frame checks passed")
    }
}
