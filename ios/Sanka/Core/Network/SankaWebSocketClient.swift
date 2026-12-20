import Foundation

struct SankaRealtimeEvent {
    let type: String
    let payload: [String: Any]
}

/// Realtime connection. Each (re)connect reads the current access token; a rejected handshake asks
/// the app to refresh its session first, and reconnects back off up to 30 seconds. After every
/// successful connect a synthetic `connectedEventType` event lets listeners catch up.
final class SankaWebSocketClient: NSObject, URLSessionWebSocketDelegate, @unchecked Sendable {
    static let connectedEventType = "ws.connected"

    private let lock = NSLock()
    private var task: URLSessionWebSocketTask?
    private lazy var session: URLSession = URLSession(configuration: .default, delegate: self, delegateQueue: nil)
    private var baseURL: String = ""
    private var shouldRun = false
    private var attempt = 0
    /// The app isn't on screen: the server then skips live map traffic (see `setBackground`).
    private var background = false
    private var openTask: URLSessionWebSocketTask?

    var tokenProvider: (() -> String?)?
    var deviceID: String?
    var onEvent: ((SankaRealtimeEvent) -> Void)?
    var onConnectionChange: ((Bool) -> Void)?
    /// Invoked after a 401 handshake so the API client can rotate the access token.
    var onAuthRejected: (() async -> Void)?

    func connect(baseURL: String) {
        guard !baseURL.isEmpty, let token = tokenProvider?(), !token.isEmpty else { return }
        lock.lock()
        let alreadyRunning = shouldRun && self.baseURL == baseURL && task != nil
        self.baseURL = baseURL
        shouldRun = true
        attempt = 0
        lock.unlock()
        if !alreadyRunning { open() }
    }

    /// Tells the server whether the app is on screen. In the background it stops sending other
    /// members' moves and battery changes; chats and alerts still arrive.
    func setBackground(_ inBackground: Bool) {
        lock.lock()
        let changed = background != inBackground
        background = inBackground
        let ws = openTask
        lock.unlock()
        if changed, let ws { sendPresence(ws) }
    }

    private func sendPresence(_ ws: URLSessionWebSocketTask) {
        lock.lock()
        let state = background ? "background" : "foreground"
        lock.unlock()
        ws.send(.string("{\"type\":\"presence\",\"payload\":{\"state\":\"\(state)\"}}")) { _ in }
    }

    func disconnect() {
        lock.lock()
        shouldRun = false
        let old = task
        task = nil
        openTask = nil
        lock.unlock()
        old?.cancel(with: .goingAway, reason: nil)
        onConnectionChange?(false)
    }

    private func open() {
        guard let token = tokenProvider?(), !token.isEmpty else { return }
        lock.lock()
        let base = baseURL
        let old = task
        lock.unlock()
        old?.cancel()

        var wsString = base
        if wsString.hasPrefix("https://") {
            wsString = "wss://" + wsString.dropFirst("https://".count)
        } else if wsString.hasPrefix("http://") {
            wsString = "ws://" + wsString.dropFirst("http://".count)
        }
        guard let url = URL(string: wsString + "/api/v1/ws") else { return }

        var req = URLRequest(url: url)
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.setValue(deviceID, forHTTPHeaderField: "X-Sanka-Device-ID")

        let ws = session.webSocketTask(with: req)
        lock.lock()
        task = ws
        openTask = nil
        lock.unlock()
        ws.resume()
        receiveLoop(ws)
    }

    private func isCurrent(_ ws: URLSessionWebSocketTask) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return ws === task
    }

    private func receiveLoop(_ ws: URLSessionWebSocketTask) {
        ws.receive { [weak self] result in
            guard let self else { return }
            switch result {
            case .success(let message):
                if case .string(let text) = message,
                   let data = text.data(using: .utf8),
                   let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let type = obj["type"] as? String {
                    let payload = obj["payload"] as? [String: Any] ?? [:]
                    self.onEvent?(SankaRealtimeEvent(type: type, payload: payload))
                }
                self.receiveLoop(ws)
            case .failure:
                guard self.isCurrent(ws) else { return }
                let status = (ws.response as? HTTPURLResponse)?.statusCode
                self.scheduleReconnect(authRejected: status == 401)
            }
        }
    }

    private func scheduleReconnect(authRejected: Bool) {
        onConnectionChange?(false)
        lock.lock()
        guard shouldRun else { lock.unlock(); return }
        let wait = min(30.0, 2.0 * pow(2.0, Double(min(attempt, 4))))
        attempt += 1
        lock.unlock()
        Task { [weak self] in
            if authRejected { await self?.onAuthRejected?() }
            try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
            guard let self else { return }
            self.lock.lock()
            let run = self.shouldRun
            self.lock.unlock()
            if run { self.open() }
        }
    }

    // MARK: URLSessionWebSocketDelegate

    func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask, didOpenWithProtocol protocol: String?) {
        guard isCurrent(webSocketTask) else { return }
        lock.lock()
        attempt = 0
        openTask = webSocketTask
        lock.unlock()
        sendPresence(webSocketTask)
        onConnectionChange?(true)
        onEvent?(SankaRealtimeEvent(type: Self.connectedEventType, payload: [:]))
    }

    func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask, didCloseWith closeCode: URLSessionWebSocketTask.CloseCode, reason: Data?) {
        guard isCurrent(webSocketTask) else { return }
        onConnectionChange?(false)
    }
}
