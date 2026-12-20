import AppKit
import CoreVideo

@main @MainActor struct PeerProbe {
    static func main() {
        let app = NSApplication.shared
        let root = URL(fileURLWithPath:CommandLine.arguments[1])
        let peer = PreviewPeer()
        Task {
            let encoder = RelayEncoder()
            var packets = [[String:Any]]()
            for frame in 0..<500 {
                if let offer = try? String(contentsOf:root.appendingPathComponent("offer"), encoding:.utf8) {
                    peer.accept(offer)
                }
                if let answer = peer.answer {
                    try? answer.write(to:root.appendingPathComponent("answer"), atomically:true, encoding:.utf8)
                }
                if peer.ready {
                    var buffer: CVPixelBuffer?
                    CVPixelBufferCreate(nil,640,360,kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,nil,&buffer)
                    if let buffer {
                        CVPixelBufferLockBaseAddress(buffer,[])
                        let base = CVPixelBufferGetBaseAddressOfPlane(buffer,0)!
                        let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer,0)
                        memset(CVPixelBufferGetBaseAddressOfPlane(buffer,1)!,128,CVPixelBufferGetBytesPerRowOfPlane(buffer,1)*180)
                        memset(base,32,stride*360)
                        for y in 40..<320 {
                            memset(base.advanced(by:y*stride+(frame*8%540)),220,75)
                        }
                        CVPixelBufferUnlockBaseAddress(buffer,[])
                        if packets.count < 9, let (data,key) = try? await encoder.encode(buffer) {
                            packets.append(["id":String(packets.count),"key":key,"data":data.base64EncodedString()])
                            if packets.count == 9 {
                                try? JSONSerialization.data(withJSONObject:packets).write(to:root.appendingPathComponent("packets"),options:.atomic)
                            }
                        }
                        peer.publish(buffer)
                    }
                }
                if FileManager.default.fileExists(atPath:root.appendingPathComponent("ok").path) { peer.close(); exit(0) }
                try? await Task.sleep(nanoseconds:50_000_000)
            }
            peer.close()
            exit(2)
        }
        app.run()
    }
}
