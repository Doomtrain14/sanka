import CoreLocation
import Foundation
import Network
import UIKit

final class DeviceMonitor {
    private let monitor = NWPathMonitor()
    private let queue = DispatchQueue(label: "com.sanka.device.network")
    private var currentNetwork = "unknown"

    init() {
        UIDevice.current.isBatteryMonitoringEnabled = true
        monitor.pathUpdateHandler = { [weak self] path in
            if path.status != .satisfied {
                self?.currentNetwork = "offline"
            } else if path.usesInterfaceType(.wifi) {
                self?.currentNetwork = "wifi"
            } else if path.usesInterfaceType(.cellular) {
                self?.currentNetwork = "cellular"
            } else {
                self?.currentNetwork = "unknown"
            }
        }
        monitor.start(queue: queue)
    }

    deinit {
        monitor.cancel()
    }

    @MainActor
    func collect(deviceID: String, authStatus: CLAuthorizationStatus) -> DeviceStatus {
        let dev = UIDevice.current
        dev.isBatteryMonitoringEnabled = true
        let rawLevel = dev.batteryLevel
        let batteryPct = rawLevel >= 0 ? Int((rawLevel * 100).rounded()) : -1
        let isCharging = dev.batteryState == .charging || dev.batteryState == .full
        let lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        let appVer = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0"

        let perm: String
        switch authStatus {
        case .authorizedAlways: perm = "always"
        case .authorizedWhenInUse: perm = "when_in_use"
        case .denied, .restricted: perm = "denied"
        default: perm = "unknown"
        }

        return DeviceStatus(
            userId: nil,
            deviceId: deviceID,
            deviceModel: hardwareModelName(),
            osName: dev.systemName,
            osVersion: dev.systemVersion,
            appVersion: appVer,
            batteryLevel: batteryPct,
            isCharging: isCharging,
            lowPowerMode: lowPower,
            networkType: currentNetwork,
            locationPermission: perm,
            updatedAt: nil
        )
    }

    private func hardwareModelName() -> String {
        var sys = utsname()
        uname(&sys)
        let mirror = Mirror(reflecting: sys.machine)
        let id = mirror.children.reduce("") { acc, element in
            guard let v = element.value as? Int8, v != 0 else { return acc }
            return acc + String(UnicodeScalar(UInt8(v)))
        }
        return id.isEmpty ? UIDevice.current.model : id
    }
}
