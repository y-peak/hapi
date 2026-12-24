import Foundation
import VideoToolbox

/// One encoder per selected surface. No frame reordering and no unbounded encoder queue.
final class RelayEncoder {
    private var session: VTCompressionSession?
    private var width = 0, height = 0
    private var lastKey = -Double.infinity
    private var force = true
    private var pressure = 0
    private(set) var compact = false
    var interval: TimeInterval { compact ? 0.166 : 0.083 }

    // Use separate enter/exit thresholds so one late frame cannot cause flapping.
    func observe(_ elapsed: TimeInterval) {
        if compact {
            pressure = elapsed < 0.12 ? pressure + 1 : 0
            if pressure >= 18 { compact = false; pressure = 0; refresh() }
        } else {
            pressure = elapsed > 0.24 ? pressure + 1 : 0
            if pressure >= 4 { compact = true; pressure = 0; refresh() }
        }
    }
    func refresh() { force = true }
    deinit { if let session { VTCompressionSessionInvalidate(session) } }

    private func prepare(_ image: CVPixelBuffer) throws -> VTCompressionSession {
        let w = CVPixelBufferGetWidth(image), h = CVPixelBufferGetHeight(image)
        if let session, width == w && height == h { return session }
        if let session { VTCompressionSessionInvalidate(session) }
        session = nil
        var created: VTCompressionSession?
        guard VTCompressionSessionCreate(allocator:nil, width:Int32(w), height:Int32(h),
                codecType:kCMVideoCodecType_H264,encoderSpecification:nil,imageBufferAttributes:nil,
                compressedDataAllocator:nil,outputCallback:nil,refcon:nil,compressionSessionOut:&created) == noErr,
              let codec = created else { throw URLError(.cannotCreateFile) }
        let properties: [CFString:Any] = [
            kVTCompressionPropertyKey_RealTime:true,
            kVTCompressionPropertyKey_AllowFrameReordering:false,
            kVTCompressionPropertyKey_ProfileLevel:kVTProfileLevel_H264_Baseline_AutoLevel,
            kVTCompressionPropertyKey_AverageBitRate:compact ? 780_000 : 1_900_000,
            kVTCompressionPropertyKey_ExpectedFrameRate:compact ? 6 : 12,
            kVTCompressionPropertyKey_MaxKeyFrameInterval:12,
        ]
        guard VTSessionSetProperties(codec,propertyDictionary:properties as CFDictionary) == noErr else {
            VTCompressionSessionInvalidate(codec)
            throw URLError(.cannotDecodeRawData)
        }
        session = codec
        width = w
        height = h
        force = true
        return codec
    }

    func encode(_ pixel: CVPixelBuffer) async throws -> (Data,Bool) {
        let codec = try prepare(pixel)
        let now = ProcessInfo.processInfo.systemUptime
        let options = force || now - lastKey >= 1.1 ? [kVTEncodeFrameOptionKey_ForceKeyFrame:true] as CFDictionary : nil
        let result: (Data,Bool) = try await withCheckedThrowingContinuation { continuation in
            let status = VTCompressionSessionEncodeFrame(codec, imageBuffer:pixel,
                presentationTimeStamp:CMTime(seconds:now,preferredTimescale:90000), duration:.invalid,
                frameProperties:options,infoFlagsOut:nil) { error, flags, sample in
                guard error == noErr, !flags.contains(.frameDropped), let sample,
                      let packet = Self.annexB(sample) else {
                    continuation.resume(throwing:URLError(.cannotDecodeRawData))
                    return
                }
                continuation.resume(returning:packet)
            }
            if status != noErr { continuation.resume(throwing:URLError(.cannotDecodeRawData)) }
        }
        if result.1 { lastKey = now; force = false }
        return result
    }

    // Annex B keeps the parameter sets with every keyframe so a late viewer can restart.
    private static func annexB(_ sample: CMSampleBuffer) -> (Data,Bool)? {
        guard let format = sample.formatDescription, let block = sample.dataBuffer,
              block.dataLength > 4, block.dataLength < 650000 else { return nil }
        let info = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary:false) as? [[CFString:Any]]
        let key = info?.first?[kCMSampleAttachmentKey_NotSync] as? Bool != true
        var result = Data()
        let start: [UInt8] = [0,0,0,1]
        if key {
            for index in 0...1 {
                var ptr: UnsafePointer<UInt8>?
                var length = 0, header: Int32 = 0
                guard CMVideoFormatDescriptionGetH264ParameterSetAtIndex(format,parameterSetIndex:index,
                    parameterSetPointerOut:&ptr,parameterSetSizeOut:&length,
                    parameterSetCountOut:nil,nalUnitHeaderLengthOut:&header) == noErr,
                    let ptr, header == 4 else { return nil }
                result.append(contentsOf:start)
                result.append(ptr,count:length)
            }
        }
        var bytes = Data(count:block.dataLength)
        let status = bytes.withUnsafeMutableBytes {
            CMBlockBufferCopyDataBytes(block, atOffset:0, dataLength:block.dataLength, destination:$0.baseAddress!)
        }
        guard status == noErr else { return nil }
        var i = 0
        while i + 4 <= bytes.count {
            let n = bytes[i..<(i+4)].reduce(0) { ($0 << 8) | Int($1) }
            i += 4
            guard n > 0 && n <= bytes.count-i else { return nil }
            result.append(contentsOf:start)
            result.append(bytes[i..<(i+n)])
            i += n
        }
        return i == bytes.count ? (result,key) : nil
    }
}
