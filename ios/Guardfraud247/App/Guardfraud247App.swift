import SwiftUI

@main
struct GuardFraud247App: App {
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var vault = VaultModel()

    var body: some Scene {
        WindowGroup {
            TabView {
                HealthView()
                    .tabItem { Label("Home", systemImage: "shield.lefthalf.filled") }
                VaultView()
                    .tabItem { Label("Vault", systemImage: "lock.fill") }
                GuideView()
                    .tabItem { Label("Scam guide", systemImage: "phone.down.fill") }
                AboutView()
                    .tabItem { Label("About", systemImage: "info.circle") }
            }
            .environmentObject(vault)
            .tint(Color(red: 0.11, green: 0.49, blue: 0.50)) // Newsoft teal
        }
        .onChange(of: scenePhase) { phase in
            // The vault locks as soon as Guard Eye leaves the screen.
            if phase != .active { vault.lock() }
        }
    }
}

struct AboutView: View {
    var body: some View {
        NavigationStack {
            List {
                Section("What this edition does") {
                    Text("Checks this iPhone's safety settings, keeps a private vault, and guides you through a suspected scam.")
                }
                Section("What it cannot do on iPhone") {
                    Text("Apple does not let one app see or block other apps, so Guard Eye for iPhone has no app scan and no Shield firewall. Those are in the Android edition.")
                    Text("iOS does not let an app block screenshots. Guard Eye hides the vault while the screen is being recorded or mirrored, and tells you when a screenshot was taken.")
                }
                Section("Privacy") {
                    Text("Everything stays on this iPhone. Guard Eye has no account and collects no personal data.")
                }
                Section("Newsoft") {
                    Text("enquiry@new-soft-group.net")
                    Text("")
                    Text("new-soft-group.net")
                }
            }
            .navigationTitle("About")
        }
    }
}
