import Foundation

struct SankaRealtimeEvent {
    let type: String
    let payload: [String: Any]
}

final class SankaWebSocketClient {
    private var task: URLSessionWebSocketTask?
    private var session: URLSession = URLSession(configuration: .default)
    private var baseURL: String = ""
    private var token: String = ""
    private var shouldRun = false
    var onEvent: ((SankaRealtimeEvent) -> Void)?

    func connect(baseURL: String, accessToken: String) {
        guard !baseURL.isEmpty, !accessToken.isEmpty else { return }
        self.baseURL = baseURL
        self.token = accessToken
        self.shouldRun = true
        open()
    }

    func disconnect() {
        shouldRun = false
        task?.cancel(with: .goingAway, reason: nil)
        task = nil
    }

    private func open() {
        task?.cancel()
        var wsString = baseURL
        if wsString.hasPrefix("https://") {
            wsString = "wss://" + wsString.dropFirst("https://".count)
        } else if wsString.hasPrefix("http://") {
            wsString = "ws://" + wsString.dropFirst("http://".count)
        }
        guard let url = URL(string: wsString + "/api/v1/ws") else { return }

        var req = URLRequest(url: url)
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")

        let ws = session.webSocketTask(with: req)
        task = ws
        ws.resume()
        receiveLoop(ws)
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
                guard self.shouldRun else { return }
                DispatchQueue.global().asyncAfter(deadline: .now() + 4.0) { [weak self] in
                    guard let self, self.shouldRun else { return }
                    self.open()
                }
            }
        }
    }
}
