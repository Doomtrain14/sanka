import Foundation
import UIKit
import UserNotifications

/// Routes Sanka's local notifications: shows banners while the app is open and turns taps into
/// "open this chat" / "open the inbox" actions.
final class SankaNotificationManager: NSObject, UNUserNotificationCenterDelegate {
    static let shared = SankaNotificationManager()

    enum Route: Equatable {
        case chat(String)
        case inbox
    }

    private let lock = NSLock()
    private var pendingRoute: Route?
    private var routeHandler: ((Route) -> Void)?

    /// Installs the handler and replays a tap that launched the app before the UI was ready.
    func setRouteHandler(_ handler: @escaping (Route) -> Void) {
        lock.lock()
        routeHandler = handler
        let pending = pendingRoute
        pendingRoute = nil
        lock.unlock()
        if let pending { handler(pending) }
    }

    func requestAuthorization(completion: ((Bool) -> Void)? = nil) {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { granted, _ in
            if granted {
                DispatchQueue.main.async {
                    UIApplication.shared.registerForRemoteNotifications()
                }
            }
            DispatchQueue.main.async {
                completion?(granted)
            }
        }
    }

    /// Registers for APNs on launch if the user has already granted notifications.
    func registerIfAuthorized() {
        UNUserNotificationCenter.current().getNotificationSettings { settings in
            if settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional {
                DispatchQueue.main.async {
                    UIApplication.shared.registerForRemoteNotifications()
                }
            }
        }
    }

    private static func chatThreadIdentifier(_ threadId: String) -> String { "sanka.chat.\(threadId)" }

    func postChat(threadId: String, messageId: String, senderName: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = senderName
        content.body = body
        content.sound = .default
        content.threadIdentifier = Self.chatThreadIdentifier(threadId)
        content.userInfo = ["sanka_route": "chat", "thread_id": threadId]
        if #available(iOS 15.0, *) { content.interruptionLevel = .active }
        let req = UNNotificationRequest(identifier: "sanka.chat.\(threadId).\(messageId)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }

    func postActivity(id: String, title: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.threadIdentifier = "sanka.activity"
        content.userInfo = ["sanka_route": "inbox"]
        let req = UNNotificationRequest(identifier: "sanka.activity.\(id)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }

    /// Removes a conversation's delivered alerts once it has been read.
    func clearChat(threadId: String) {
        let center = UNUserNotificationCenter.current()
        let thread = Self.chatThreadIdentifier(threadId)
        center.getDeliveredNotifications { delivered in
            let ids = delivered.filter { $0.request.content.threadIdentifier == thread }.map { $0.request.identifier }
            if !ids.isEmpty { center.removeDeliveredNotifications(withIdentifiers: ids) }
        }
    }

    func clearActivity(id: String) {
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: ["sanka.activity.\(id)"])
    }

    func clearAllInboxAlerts() {
        let center = UNUserNotificationCenter.current()
        center.getDeliveredNotifications { delivered in
            let ids = delivered.map { $0.request.identifier }.filter { $0.hasPrefix("sanka.chat.") || $0.hasPrefix("sanka.activity.") }
            if !ids.isEmpty { center.removeDeliveredNotifications(withIdentifiers: ids) }
        }
    }

    // MARK: UNUserNotificationCenterDelegate

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let info = response.notification.request.content.userInfo
        var route: Route?
        if let threadId = info["thread_id"] as? String, !threadId.isEmpty {
            route = .chat(threadId)
        } else if (info["sanka_route"] as? String) == "inbox" {
            route = .inbox
        }
        if let route {
            lock.lock()
            let handler = routeHandler
            if handler == nil { pendingRoute = route }
            lock.unlock()
            if let handler {
                DispatchQueue.main.async { handler(route) }
            }
        }
        completionHandler()
    }
}
