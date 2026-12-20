import CoreLocation
import Foundation

final class LocationPushService: NSObject, CLLocationPushServiceExtension {
    private let lock = NSLock()
    private var completion: (@Sendable () -> Void)?
    private var work: Task<Void, Never>?

    func didReceiveLocationPushPayload(_ payload: [String: Any], completion: @escaping @Sendable () -> Void) {
        guard let id = payload["request_id"] as? String else {
            completion()
            return
        }
        lock.lock()
        guard work == nil else {
            lock.unlock()
            completion()
            return
        }
        self.completion = completion
        work = Task { @MainActor in
            defer { finish() }
            do {
                try Task.checkCancellation()
                try await LocationRefresh().respond(to: id)
            } catch {
                if !Task.isCancelled { NSLog("Location push could not be completed.") }
            }
        }
        lock.unlock()
    }

    func serviceExtensionWillTerminate() {
        finish()
    }

    private func finish() {
        lock.lock()
        let callback = completion
        completion = nil
        work?.cancel()
        work = nil
        lock.unlock()
        callback?()
    }
}
