import Foundation

actor OfflineLocationQueue {
    private let fileURL: URL
    private var buffer: [PointInputDto] = []

    init() {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        self.fileURL = dir.appendingPathComponent("sanka_offline_points.json")
        if let data = try? Data(contentsOf: fileURL),
           let decoded = try? JSONDecoder().decode([PointInputDto].self, from: data) {
            self.buffer = decoded
        }
    }

    func enqueue(_ point: PointInputDto) {
        buffer.append(point)
        if buffer.count > 2000 {
            buffer.removeFirst(buffer.count - 2000)
        }
        persist()
    }

    func peekBatch(limit: Int = 100) -> [PointInputDto] {
        Array(buffer.prefix(limit))
    }

    func removeFirst(_ count: Int) {
        guard count > 0 else { return }
        buffer.removeFirst(min(count, buffer.count))
        persist()
    }

    func count() -> Int {
        buffer.count
    }

    private func persist() {
        if let data = try? JSONEncoder().encode(buffer) {
            try? data.write(to: fileURL, options: .atomic)
        }
    }
}
