import Foundation

/// Pure helpers for ordering, grouping and labelling chat messages.
enum ChatLogic {
    static let reactionChoices = ["👍", "❤️", "😂", "😮", "😢", "🙏"]

    struct ReactionChip: Identifiable, Equatable {
        let emoji: String
        let count: Int
        let selected: Bool
        var id: String { emoji }
    }

    static func reactionChips(_ reactions: [ChatReactionDto]?, myId: String?) -> [ReactionChip] {
        guard let reactions, !reactions.isEmpty else { return [] }
        let grouped = Dictionary(grouping: reactions, by: \.emoji)
        return reactionChoices.compactMap { emoji in
            guard let people = grouped[emoji] else { return nil }
            return ReactionChip(emoji: emoji, count: people.count, selected: people.contains { $0.userId == myId })
        }
    }

    static func reactionValue(_ emoji: String, on message: ChatMessageDto, myId: String) -> String {
        message.reactions?.first { $0.userId == myId }?.emoji == emoji ? "" : emoji
    }

    static func senderLabel(_ message: ChatMessageDto) -> String {
        let name = message.senderName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return name.isEmpty ? "Member" : name
    }

    static func locationSummary(_ location: ChatLocationDto) -> String {
        let label = location.label?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return label.isEmpty ? "📍 Shared location" : "📍 \(label)"
    }

    static func messageSummary(_ message: ChatMessageDto) -> String {
        if !message.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return message.body
        }
        if let loc = message.location {
            return locationSummary(loc)
        }
        return ""
    }

    static func replyPreviewSummary(_ preview: ChatReplyPreviewDto) -> String {
        if !preview.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return preview.body
        }
        if preview.hasLocation == true {
            return "📍 Shared location"
        }
        return ""
    }

    static func coordinateLabel(latitude: Double, longitude: Double) -> String {
        String(format: "%.5f, %.5f", locale: Locale(identifier: "en_US_POSIX"), latitude, longitude)
    }

    static func preview(_ thread: ChatThreadDto, myId: String?) -> String {
        guard let last = thread.lastMessage else { return thread.isGroup ? "Start the group chat" : "Say hi 👋" }
        let content = messageSummary(last)
        if last.senderId == myId { return "You: \(content)" }
        return thread.isGroup ? "\(senderLabel(last)): \(content)" : content
    }

    static func date(_ iso: String?) -> Date? {
        SankaFormatting.parseISO(iso)
    }

    /// One entry per id (incoming copies win) in chronological order. String timestamps can't be
    /// compared lexically because the server trims trailing zeros from fractional seconds.
    static func merge(_ existing: [ChatMessageDto], _ incoming: [ChatMessageDto]) -> [ChatMessageDto] {
        guard !incoming.isEmpty else { return existing }
        var byId: [String: ChatMessageDto] = [:]
        for m in existing { byId[m.id] = m }
        for m in incoming { byId[m.id] = m }
        return byId.values.sorted { a, b in
            let da = date(a.createdAt) ?? .distantPast
            let db = date(b.createdAt) ?? .distantPast
            return da == db ? a.id < b.id : da < db
        }
    }

    static func needsDaySeparator(_ previous: ChatMessageDto?, _ current: ChatMessageDto, calendar: Calendar = .current) -> Bool {
        guard let cur = date(current.createdAt) else { return previous == nil }
        guard let previous, let prev = date(previous.createdAt) else { return true }
        return !calendar.isDate(prev, inSameDayAs: cur)
    }

    /// Messages from the same sender within five minutes are grouped visually.
    static func sameCluster(_ previous: ChatMessageDto?, _ current: ChatMessageDto, window: TimeInterval = 300) -> Bool {
        guard let previous, previous.senderId == current.senderId,
              let a = date(previous.createdAt), let b = date(current.createdAt) else { return false }
        let gap = b.timeIntervalSince(a)
        return gap >= 0 && gap <= window
    }

    /// Whether the peer's read watermark covers this message ("Seen" receipt).
    static func isSeen(_ message: ChatMessageDto, peerLastReadAt: String?) -> Bool {
        guard let read = date(peerLastReadAt), let sent = date(message.createdAt) else { return false }
        return read >= sent
    }

    static func dayLabel(_ day: Date, now: Date = Date(), calendar: Calendar = .current) -> String {
        if calendar.isDate(day, inSameDayAs: now) { return "Today" }
        let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: day), to: calendar.startOfDay(for: now)).day ?? 0
        if days == 1 { return "Yesterday" }
        let f = DateFormatter()
        f.calendar = calendar
        f.timeZone = calendar.timeZone
        if days >= 2 && days <= 6 {
            f.dateFormat = "EEEE"
        } else if calendar.component(.year, from: day) == calendar.component(.year, from: now) {
            f.dateFormat = "EEE, MMM d"
        } else {
            f.dateFormat = "MMM d, yyyy"
        }
        return f.string(from: day)
    }

    static func clockTime(_ iso: String?) -> String {
        guard let d = date(iso) else { return "" }
        let f = DateFormatter()
        f.timeStyle = .short
        f.dateStyle = .none
        return f.string(from: d)
    }

    /// Time today, "Yesterday", weekday this week, else a short date.
    static func listTimestamp(_ iso: String?, now: Date = Date(), calendar: Calendar = .current) -> String {
        guard let d = date(iso) else { return "" }
        if calendar.isDate(d, inSameDayAs: now) { return clockTime(iso) }
        let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: d), to: calendar.startOfDay(for: now)).day ?? 0
        if days == 1 { return "Yesterday" }
        let f = DateFormatter()
        f.dateFormat = days < 7 ? "EEE" : "MMM d"
        return f.string(from: d)
    }
}

/// Insertion-ordered set of recent ids persisted in UserDefaults (notification de-duplication).
struct BoundedIdSet {
    private let key: String
    private let capacity: Int
    private var order: [String]
    private var members: Set<String>

    init(key: String, capacity: Int) {
        self.key = key
        self.capacity = capacity
        let saved = UserDefaults.standard.stringArray(forKey: key) ?? []
        self.order = saved
        self.members = Set(saved)
    }

    /// Returns true when the id was not seen before.
    mutating func insert(_ id: String) -> Bool {
        guard !members.contains(id) else { return false }
        order.append(id)
        members.insert(id)
        if order.count > capacity {
            let drop = order.count - capacity
            for old in order.prefix(drop) { members.remove(old) }
            order.removeFirst(drop)
        }
        UserDefaults.standard.set(order, forKey: key)
        return true
    }
}
