import CryptoKit
import Foundation
import LocalAuthentication
import Security

struct VaultNote: Identifiable, Codable, Equatable {
    let id: UUID
    var title: String
    var text: String
    var created: Date
}

/// Encrypted notes. The AES-256 key lives in the Keychain and never leaves this iPhone.
enum VaultStore {
    private static let service = "com.newsoftplc.guardfraud247.vault"
    private static let account = "vault-key-v1"

    private static var fileURL: URL {
        get throws {
            var dir = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
            // Keep the vault out of iCloud and computer backups.
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? dir.setResourceValues(values)
            return dir.appendingPathComponent("vault.bin")
        }
    }

    private static func key() throws -> SymmetricKey {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
        ]
        var out: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &out)
        if status == errSecSuccess, let data = out as? Data {
            return SymmetricKey(data: data)
        }
        guard status == errSecItemNotFound else { throw VaultError.keychain(status) }

        let fresh = SymmetricKey(size: .bits256)
        let data = fresh.withUnsafeBytes { Data($0) }
        let add: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecValueData as String: data,
            // Readable only while the iPhone is unlocked, and never copied to another device or backup.
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
        ]
        let added = SecItemAdd(add as CFDictionary, nil)
        guard added == errSecSuccess else { throw VaultError.keychain(added) }
        return fresh
    }

    static func load() throws -> [VaultNote] {
        let url = try fileURL
        guard FileManager.default.fileExists(atPath: url.path) else { return [] }
        let box = try AES.GCM.SealedBox(combined: Data(contentsOf: url))
        let plain = try AES.GCM.open(box, using: key())
        return try JSONDecoder().decode([VaultNote].self, from: plain)
    }

    static func save(_ notes: [VaultNote]) throws {
        let plain = try JSONEncoder().encode(notes)
        guard let combined = try AES.GCM.seal(plain, using: key()).combined else { throw VaultError.seal }
        try combined.write(to: fileURL, options: [.atomic, .completeFileProtection])
    }
}

enum VaultError: Error {
    case keychain(OSStatus)
    case seal
}

@MainActor
final class VaultModel: ObservableObject {
    @Published private(set) var unlocked = false
    @Published private(set) var notes: [VaultNote] = []
    @Published var message: String?

    func unlock() {
        let context = LAContext()
        var error: NSError?
        // Face ID or Touch ID, falling back to the iPhone passcode.
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) else {
            message = "Set a passcode on this iPhone first. The vault opens with it."
            return
        }
        context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: "Unlock your vault") { ok, _ in
            Task { @MainActor in
                guard ok else { return }
                do {
                    self.notes = try VaultStore.load().sorted { $0.created > $1.created }
                    self.unlocked = true
                    self.message = nil
                } catch {
                    self.message = "The vault could not be opened."
                }
            }
        }
    }

    func lock() {
        unlocked = false
        notes = []
    }

    func add(title: String, text: String) {
        let note = VaultNote(id: UUID(), title: title.isEmpty ? "Untitled" : title, text: text, created: Date())
        persist([note] + notes)
    }

    func delete(_ note: VaultNote) {
        persist(notes.filter { $0.id != note.id })
    }

    private func persist(_ updated: [VaultNote]) {
        do {
            try VaultStore.save(updated)
            notes = updated
        } catch {
            message = "The change could not be saved."
        }
    }
}
