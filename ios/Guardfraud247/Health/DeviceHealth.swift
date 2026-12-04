import Foundation
import LocalAuthentication
import UIKit

/// One safety check on this iPhone.
struct HealthItem: Identifiable {
    enum State { case good, warning, risk }
    let id: String
    let title: String
    let detail: String
    let state: State
    /// Points taken off the score when the check fails.
    let penalty: Int
}

struct HealthReport {
    let items: [HealthItem]
    var score: Int { max(0, 100 - items.filter { $0.state != .good }.map(\.penalty).reduce(0, +)) }
    var worst: HealthItem.State {
        if items.contains(where: { $0.state == .risk }) { return .risk }
        if items.contains(where: { $0.state == .warning }) { return .warning }
        return .good
    }
}

enum DeviceHealth {
    /// The oldest iOS major version still treated as current. Raise this with each iOS release.
    static let minimumCurrentMajor = 17

    static func report() -> HealthReport {
        var items: [HealthItem] = []

        let passcode = passcodeSet()
        items.append(HealthItem(
            id: "passcode",
            title: passcode ? "Passcode is set" : "No passcode",
            detail: passcode ? "This iPhone locks with a passcode." : "Anyone who picks up this iPhone can open it. Set a passcode in Settings > Face ID & Passcode.",
            state: passcode ? .good : .risk, penalty: 30))

        let jail = jailbreakSigns()
        items.append(HealthItem(
            id: "jailbreak",
            title: jail ? "Signs of jailbreak" : "No signs of jailbreak",
            detail: jail ? "Protections inside apps can be bypassed on a jailbroken iPhone. Restore it with a computer." : "Guard Eye found none of the common signs. This does not prove the iPhone is untouched.",
            state: jail ? .risk : .good, penalty: 40))

        let major = ProcessInfo.processInfo.operatingSystemVersion.majorVersion
        let current = major >= minimumCurrentMajor
        items.append(HealthItem(
            id: "os",
            title: current ? "iOS is recent" : "iOS is out of date",
            detail: "This iPhone runs iOS \(UIDevice.current.systemVersion)." + (current ? "" : " Install the latest update in Settings > General > Software Update."),
            state: current ? .good : .warning, penalty: 15))

        let captured = UIScreen.main.isCaptured
        items.append(HealthItem(
            id: "capture",
            title: captured ? "Your screen is being recorded or mirrored" : "Screen is not being shared",
            detail: captured ? "Stop it from Control Centre if you did not start it. If a caller asked you to share your screen, end the call." : "No screen recording, AirPlay mirroring or screen sharing is active right now.",
            state: captured ? .risk : .good, penalty: 30))

        return HealthReport(items: items)
    }

    static func passcodeSet() -> Bool {
        var error: NSError?
        return LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: &error)
    }

    /// Common signs only. A determined attacker can hide all of them.
    static func jailbreakSigns() -> Bool {
        #if targetEnvironment(simulator)
        return false
        #else
        let paths = [
            "/Applications/Cydia.app", "/Applications/Sileo.app", "/Applications/Zebra.app",
            "/Library/MobileSubstrate/MobileSubstrate.dylib", "/usr/sbin/sshd", "/etc/apt",
            "/private/var/lib/apt", "/usr/bin/ssh", "/var/jb",
        ]
        if paths.contains(where: { FileManager.default.fileExists(atPath: $0) }) { return true }
        // An app in Apple's sandbox cannot write outside its own folders.
        let probe = "/private/guardfraud247-probe-\(UUID().uuidString)"
        do {
            try "x".write(toFile: probe, atomically: true, encoding: .utf8)
            try? FileManager.default.removeItem(atPath: probe)
            return true
        } catch {
            return false
        }
        #endif
    }
}
