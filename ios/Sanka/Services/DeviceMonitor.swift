import CoreLocation
import CoreTelephony
import Foundation
import Network
import UIKit

final class DeviceMonitor {
    private let monitor = NWPathMonitor()
    private let queue = DispatchQueue(label: "com.sanka.device.network")
    private var currentNetwork = "unknown"
    private let telephony = CTTelephonyNetworkInfo()
    /// Called (on a background queue) when the phone gets a connection back after being offline.
    var onBackOnline: (() -> Void)?

    init() {
        UIDevice.current.isBatteryMonitoringEnabled = true
        monitor.pathUpdateHandler = { [weak self] path in
            if path.status == .satisfied && self?.currentNetwork == "offline" {
                self?.onBackOnline?()
            }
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
            networkType: currentNetwork == "cellular" ? cellularType() : currentNetwork,
            locationPermission: perm,
            updatedAt: nil
        )
    }

    /// Radio generation of the active data SIM (5G/4G/3G/E), falling back to plain "cellular".
    private func cellularType() -> String {
        let radios = telephony.serviceCurrentRadioAccessTechnology ?? [:]
        let tech = telephony.dataServiceIdentifier.flatMap { radios[$0] } ?? radios.values.first
        return Self.classifyRadio(tech)
    }

    static func classifyRadio(_ tech: String?) -> String {
        guard let tech else { return "cellular" }
        switch tech {
        case CTRadioAccessTechnologyNR, CTRadioAccessTechnologyNRNSA:
            return "cellular_5g"
        case CTRadioAccessTechnologyLTE:
            return "cellular_lte"
        case CTRadioAccessTechnologyWCDMA, CTRadioAccessTechnologyHSDPA, CTRadioAccessTechnologyHSUPA,
             CTRadioAccessTechnologyCDMAEVDORev0, CTRadioAccessTechnologyCDMAEVDORevA,
             CTRadioAccessTechnologyCDMAEVDORevB, CTRadioAccessTechnologyeHRPD:
            return "cellular_3g"
        case CTRadioAccessTechnologyEdge, CTRadioAccessTechnologyGPRS, CTRadioAccessTechnologyCDMA1x:
            return "cellular_2g"
        default:
            return "cellular"
        }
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
