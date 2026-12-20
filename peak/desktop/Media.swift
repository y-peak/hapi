import AppKit
import ScreenCaptureKit
import AVFoundation

@MainActor final class DesktopMedia {
    private let gateway: Gateway
    private let base: Object
    private var transfer: Task<Void,Never>?
    private var audioTask: Task<Void,Never>?
    private var audioMode = 0
    private var audioIO: AudioIO?
    var report: (String) -> Void = { _ in }
    init(_ gateway: Gateway,_ base: Object) {
        self.gateway = gateway
        self.base = base
    }
    func close() {
        transfer?.cancel()
        audio(listen:false,mic:false)
    }
    private func post(_ fields: Object) async throws -> Object {
        try Task.checkCancellation()
        let response = try await gateway.post(base.merging(fields) { _, new in new })
        try Task.checkCancellation()
        guard response["ok"] as? Bool == true else { throw URLError(.badServerResponse) }
        return response
    }

    func send(_ url: URL) {
        guard transfer == nil else { return }
        transfer = Task {
            defer { transfer = nil }
            do {
                let handle = try FileHandle(forReadingFrom: url)
                defer { try? handle.close() }
                let length = try handle.seekToEnd()
                guard length > 0 && length <= 12582912 else { report("请选择非空且不超过 12 MiB 的文件"); return }
                try handle.seek(toOffset:0)
                let count = (Int(length)+98303)/98304, id = token()
                for i in 0..<count {
                    let n = min(98304, Int(length)-i*98304)
                    guard let data = try handle.read(upToCount:n), data.count == n else { throw URLError(.cannotOpenFile) }
                    report("正在传输 · \(i+1)/\(count)")
                    _ = try await post(["op":"file","id":id,"name":url.lastPathComponent,"index":i,"count":count,
                                        "put":data.base64EncodedString()])
                }
                report("已上传，请在手机接收")
            } catch { report("文件未发送，请检查文件名或待接收文件") }
        }
    }

    func receive(_ info:Object, save:Bool) {
        guard transfer == nil, let id = info["id"] as? String, let name = info["name"] as? String,
              let count = info["count"] as? Int, (1...128).contains(count), !name.hasPrefix("."),
              !name.contains("/"), !name.contains(":") else { return }
        transfer = Task {
            defer { transfer = nil }
            do {
                if save {
                    var data = Data()
                    for i in 0..<count {
                        let block = try await post(["op":"file","get":id,"index":i])
                        guard let raw = block["data"] as? String, raw.count <= 131072,
                              let bytes = Data(base64Encoded: raw) else { throw URLError(.cannotDecodeRawData) }
                        data.append(bytes)
                        report("接收中 · \(i+1)/\(count)")
                    }
                    let dir = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Downloads/Peak Remote")
                    try FileManager.default.createDirectory(at:dir,withIntermediateDirectories:true)
                    try data.write(to:dir.appendingPathComponent(name),options:.withoutOverwriting)
                    report("已保存到下载文件夹的 Peak Remote")
                }
                _ = try await post(["op":"file","get":id,"done":true])
            } catch { report("接收失败，请检查是否存在同名文件") }
        }
    }

    func audio(listen:Bool, mic:Bool) {
        let mode = (listen ? 1 : 0) + (mic ? 2 : 0)
        if audioMode == mode { return }
        audioMode = mode
        audioTask?.cancel()
        audioIO?.stop()
        audioIO = nil
        guard mode != 0 else { return }
        let io = AudioIO()
        audioIO = io
        audioTask = Task {
            do {
                if mic && !io.openVirtualMic() { report("无线麦需要 BlackHole 2ch 虚拟声卡") }
                if listen { try await io.start() }
                while !Task.isCancelled {
                    var body: Object = ["op":"audio"]
                    if listen { body["speaker"] = io.drain() }
                    let response = try await post(body)
                    if mic { for packet in response["mic"] as? [String] ?? [] { io.play(packet) } }
                    try await Task.sleep(nanoseconds:65_000_000)
                }
            } catch {
                if !Task.isCancelled {
                    report("音频已中断，正在重连")
                    try? await Task.sleep(nanoseconds:600_000_000)
                    if !Task.isCancelled { audio(listen:false,mic:false) }
                }
            }
            io.stop()
        }
    }
}

// PCM16 mono, 16 kHz. Neither system output nor the Mac microphone is changed.
final class AudioIO: NSObject, SCStreamOutput {
    private let lock = NSLock()
    private var data = Data()
    private var stream: SCStream?
    private let engine = AVAudioEngine()
    private let player = AVAudioPlayerNode()
    private let format = AVAudioFormat(standardFormatWithSampleRate:16000,channels:1)!
    static var hasVirtualMic: Bool { deviceID() != nil }
    private static func deviceID() -> AudioDeviceID? {
        var uid = "BlackHole2ch_UID" as CFString
        var address = AudioObjectPropertyAddress(mSelector:kAudioHardwarePropertyTranslateUIDToDevice,
                        mScope:kAudioObjectPropertyScopeGlobal,mElement:kAudioObjectPropertyElementMain)
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        var id = AudioDeviceID(0)
        let code = withUnsafePointer(to:&uid) { ptr in
            AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject),&address,
                                  UInt32(MemoryLayout<CFString>.size),ptr,&size,&id)
        }
        return code == noErr && id != 0 ? id : nil
    }
    func openVirtualMic() -> Bool {
        let size = UInt32(MemoryLayout<AudioDeviceID>.size)
        guard var id = Self.deviceID(), let unit = engine.outputNode.audioUnit,
              AudioUnitSetProperty(unit,kAudioOutputUnitProperty_CurrentDevice,
                kAudioUnitScope_Global,0,&id,size) == noErr else { return false }
        engine.attach(player)
        engine.connect(player,to:engine.mainMixerNode,format:format)
        do { try engine.start(); player.play(); return true } catch { return false }
    }
    func play(_ packet:String) {
        guard engine.isRunning, let bytes = Data(base64Encoded:packet), bytes.count >= 2, bytes.count <= 32000,
              let buf = AVAudioPCMBuffer(pcmFormat:format,frameCapacity:UInt32(bytes.count/2)) else { return }
        buf.frameLength = buf.frameCapacity
        bytes.withUnsafeBytes { data in
            for i in 0..<Int(buf.frameLength) {
                buf.floatChannelData![0][i] = Float(data.loadUnaligned(fromByteOffset:2*i,as:Int16.self))/32768
            }
        }
        player.scheduleBuffer(buf)
    }
    func stop() {
        if let stream { stream.stopCapture(completionHandler:nil) }
        stream = nil
        if engine.isRunning { player.stop(); engine.stop() }
    }
    func start() async throws {
        let content = try await SCShareableContent.excludingDesktopWindows(true,onScreenWindowsOnly:true)
        guard let display = content.displays.first(where:{ $0.displayID == CGMainDisplayID() }) else { throw URLError(.resourceUnavailable) }
        let cfg = SCStreamConfiguration()
        cfg.width = 4
        cfg.height = 4
        cfg.minimumFrameInterval = CMTime(value:1,timescale:1)
        cfg.capturesAudio = true
        cfg.excludesCurrentProcessAudio = true
        cfg.sampleRate = 16000
        cfg.channelCount = 1
        let s = SCStream(filter: SCContentFilter(display:display,excludingWindows:[]),configuration:cfg,delegate:nil)
        try s.addStreamOutput(self,type:.audio,sampleHandlerQueue:DispatchQueue(label:"peak.pcm"))
        try Task.checkCancellation()
        stream = s
        try await s.startCapture()
        if Task.isCancelled { try? await s.stopCapture() }
    }
    func stream(_ stream: SCStream, didOutputSampleBuffer buffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .audio, let block = buffer.dataBuffer, let fmt = buffer.formatDescription?.audioStreamBasicDescription,
              fmt.mSampleRate == 16000, fmt.mChannelsPerFrame == 1, fmt.mBitsPerChannel == 32 else { return }
        let n = buffer.numSamples
        var samples = [Float](repeating:0,count:n)
        guard CMBlockBufferCopyDataBytes(block,atOffset:0,dataLength:n*4,destination:&samples) == noErr else { return }
        let pcm = samples.map { Int16(min(1,max(-1,$0))*32767) }
        lock.lock()
        pcm.withUnsafeBytes { data.append(contentsOf:$0) }
        if data.count > 16000 { data = data.suffix(16000) }
        lock.unlock()
    }
    func drain() -> String? {
        lock.lock()
        defer { lock.unlock() }
        guard !data.isEmpty else { return nil }
        defer { data.removeAll(keepingCapacity:true) }
        return data.base64EncodedString()
    }
}
