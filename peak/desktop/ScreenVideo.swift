import ScreenCaptureKit
import AVFoundation

/// Keep only the latest capture. The UI and the network must not back up ScreenCaptureKit.
final class ScreenVideo: NSObject, SCStreamOutput, SCStreamDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private var latest: CVPixelBuffer?
    private var failed = false
    private var changed = false
    private var lastArrival: TimeInterval = 0
    private var lastOutput: TimeInterval = 0
    private var capture: SCStream?

    func start(_ filter: SCContentFilter, _ config: SCStreamConfiguration) async throws {
        config.width = max(2, config.width & ~1)
        config.height = max(2, config.height & ~1)
        config.pixelFormat = kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
        config.minimumFrameInterval = CMTime(value:1,timescale:24)
        config.queueDepth = 4
        let stream = SCStream(filter:filter, configuration:config, delegate:self)
        try stream.addStreamOutput(self,type:.screen,sampleHandlerQueue:DispatchQueue(label:"peak.screen",qos:.userInteractive))
        try Task.checkCancellation()
        capture = stream
        try await stream.startCapture()
        if Task.isCancelled { try? await stream.stopCapture() }
    }

    func resize(_ config: SCStreamConfiguration, width: Int, height: Int) async throws {
        guard let capture else { throw CancellationError() }
        config.width = max(2, width & ~1)
        config.height = max(2, height & ~1)
        try await capture.updateConfiguration(config)
    }

    func stop() {
        capture?.stopCapture(completionHandler:nil)
        capture = nil
        lock.lock()
        failed = true
        latest = nil
        lock.unlock()
    }

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        lock.lock()
        failed = true
        latest = nil
        lock.unlock()
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sample: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .screen, sample.isValid,
              let info = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary:false) as? [[SCStreamFrameInfo:Any]],
              let raw = info.first?[.status] as? Int, let status = SCFrameStatus(rawValue:raw) else { return }
        lock.lock()
        defer { lock.unlock() }
        guard !failed else { return }
        lastArrival = ProcessInfo.processInfo.systemUptime
        switch status {
        case .complete:
            latest = sample.imageBuffer
            changed = true
        case .idle: break
        default: latest = nil
        }
    }

    func take() throws -> CVPixelBuffer? {
        lock.lock()
        defer { lock.unlock() }
        let now = ProcessInfo.processInfo.systemUptime
        if failed || (lastArrival > 0 && now-lastArrival > 3) { throw URLError(.timedOut) }
        // Refresh a stationary desktop without encoding identical frames at the motion rate.
        guard let latest, changed || now-lastOutput > 0.42 else { return nil }
        changed = false
        lastOutput = now
        return latest
    }
}
