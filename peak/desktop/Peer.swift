import Foundation
import WebRTC

/// Receive-only phone, send-only Mac. No audio capture or desktop commands on this peer.
@MainActor final class PreviewPeer: NSObject, RTCPeerConnectionDelegate {
    private static let factory: RTCPeerConnectionFactory = {
        RTCInitializeSSL()
        return RTCPeerConnectionFactory(encoderFactory: RTCVideoEncoderFactoryH264(),
                                        decoderFactory: RTCVideoDecoderFactoryH264())
    }()
    private var pc: RTCPeerConnection?
    private var source: RTCVideoSource?
    private var capturer: RTCVideoCapturer?
    private(set) var answer: String?
    private(set) var ready = false
    private var offer = ""
    private let constraints = RTCMediaConstraints(mandatoryConstraints:nil,optionalConstraints:nil)
    private var gather: Task<Void,Never>?

    func accept(_ sdp: String) {
        guard offer != sdp, sdp.utf8.count <= 32768, sdp.contains("m=video "),
              sdp.contains("a=recvonly"), !sdp.contains("m=audio "), !sdp.contains("m=application ") else { return }
        close()
        offer = sdp
        let config = RTCConfiguration()
        config.sdpSemantics = .unifiedPlan
        config.continualGatheringPolicy = .gatherOnce
        let factory = Self.factory
        guard let connection = factory.peerConnection(with:config,constraints:constraints,delegate:self) else { return }
        pc = connection
        let source = factory.videoSource(forScreenCast:true)
        self.source = source
        capturer = RTCVideoCapturer(delegate:source)
        let track = factory.videoTrack(with:source,trackId:"screen")
        _ = connection.add(track,streamIds:["desktop"])
        gather = Task { [weak self] in
            do {
                try await connection.setRemoteDescription(RTCSessionDescription(type:.offer,sdp:sdp))
                let description = try await connection.answer(for:RTCMediaConstraints(mandatoryConstraints:nil,optionalConstraints:nil))
                try await connection.setLocalDescription(description)
                for _ in 0..<60 {
                    if connection.iceGatheringState == .complete { break }
                    try await Task.sleep(nanoseconds:50_000_000)
                }
                guard !Task.isCancelled, self?.pc === connection, let value = connection.localDescription?.sdp,
                      value.contains("H264/90000"), value.utf8.count <= 32768 else { return }
                self?.answer = value
            } catch { if self?.pc === connection { self?.close() } }
        }
    }

    func publish(_ pixel: CVPixelBuffer) {
        guard ready, let capturer, let source else { return }
        let frame = RTCVideoFrame(buffer: RTCCVPixelBuffer(pixelBuffer:pixel), rotation:._0,
                                  timeStampNs:Int64(DispatchTime.now().uptimeNanoseconds))
        source.capturer(capturer,didCapture:frame)
    }

    func close() {
        gather?.cancel()
        gather = nil
        pc?.delegate = nil
        pc?.close()
        pc = nil
        ready = false
        answer = nil
        offer = ""
        capturer = nil
        source = nil
    }

    nonisolated func peerConnection(_ pc: RTCPeerConnection, didChange state: RTCIceConnectionState) {
        Task { @MainActor [weak self] in
            guard self?.pc === pc else { return }
            self?.ready = state == .connected || state == .completed
        }
    }
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didChange state: RTCSignalingState) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didChange state: RTCIceGatheringState) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    nonisolated func peerConnection(_ pc: RTCPeerConnection, didOpen channel: RTCDataChannel) { channel.close() }
    nonisolated func peerConnectionShouldNegotiate(_ pc: RTCPeerConnection) {}
}
