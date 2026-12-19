import Foundation

/// Points waiting to be sent (offline, in a tunnel, or between batches), kept on disk so they
/// survive the app being closed, and sent oldest first once the network is back. One JSON point per
/// line: adding a point appends a line instead of rewriting the file, which only happens after an
/// upload or when trimming.
actor OfflineLocationQueue {
    /// About a day of driving without signal.
    static let maxPoints = 10_000

    private let fileURL: URL
    private var buffer: [PointInputDto] = []
    private let encoder = JSONEncoder()

    init() {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        try? FileManager.default.createDirectory(
            at: dir,
            withIntermediateDirectories: true,
            attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
        )
        let fileURL = dir.appendingPathComponent("sanka_offline_points.jsonl")
        self.fileURL = fileURL
        if FileManager.default.fileExists(atPath: fileURL.path) {
            try? FileManager.default.setAttributes(
                [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
                ofItemAtPath: fileURL.path
            )
        }
        var loaded = Self.read(fileURL)
        // Before 0.1.28 the queue was a single JSON array.
        let legacyURL = dir.appendingPathComponent("sanka_offline_points.json")
        if let data = try? Data(contentsOf: legacyURL) {
            if let old = try? JSONDecoder().decode([PointInputDto].self, from: data) {
                loaded = old + loaded
                Self.write(loaded, to: fileURL)
            }
            try? FileManager.default.removeItem(at: legacyURL)
        }
        self.buffer = loaded
    }

    func enqueue(_ point: PointInputDto) {
        buffer.append(point)
        if buffer.count > Self.maxPoints + 200 {
            buffer.removeFirst(buffer.count - Self.maxPoints)
            Self.write(buffer, to: fileURL)
        } else {
            append(point)
        }
    }

    func peekBatch(limit: Int = 100) -> [PointInputDto] {
        Array(buffer.prefix(limit))
    }

    func removeFirst(_ count: Int) {
        guard count > 0 else { return }
        buffer.removeFirst(min(count, buffer.count))
        Self.write(buffer, to: fileURL)
    }

    func count() -> Int {
        buffer.count
    }

    private func append(_ point: PointInputDto) {
        guard var line = try? encoder.encode(point) else { return }
        line.append(0x0A)
        if let handle = try? FileHandle(forWritingTo: fileURL) {
            defer { try? handle.close() }
            _ = try? handle.seekToEnd()
            try? handle.write(contentsOf: line)
        } else {
            try? line.write(to: fileURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
    }

    private static func read(_ url: URL) -> [PointInputDto] {
        guard let data = try? Data(contentsOf: url), !data.isEmpty else { return [] }
        let decoder = JSONDecoder()
        return data.split(separator: 0x0A).compactMap { try? decoder.decode(PointInputDto.self, from: Data($0)) }
    }

    private static func write(_ points: [PointInputDto], to url: URL) {
        let encoder = JSONEncoder()
        var data = Data()
        for p in points {
            guard let line = try? encoder.encode(p) else { continue }
            data.append(line)
            data.append(0x0A)
        }
        try? data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }
}