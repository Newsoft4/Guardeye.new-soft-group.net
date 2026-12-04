import SwiftUI

/// What to do during a suspected scam. iOS gives Guard Eye no way to block other apps, so this edition guides.
struct GuideView: View {
    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text("Is someone on a call asking you to install an app or share your screen?")
                        .font(.title3.bold()).foregroundStyle(.red)
                    Text("Banks and government offices never ask for this. End the call.")
                }
                Section("If you think someone is inside your iPhone now") {
                    step(1, "Turn on Airplane Mode from Control Centre. This cuts every connection.")
                    step(2, "Delete any app you did not install yourself, especially remote-support apps such as AnyDesk or TeamViewer.")
                    step(3, "Call your bank on its official number from another phone.")
                    step(4, "Change your passwords from another device.")
                }
                Section("Check that nothing is still sharing your screen") {
                    step(1, "Look for a red or green pill at the top of the screen. It means recording or sharing is active.")
                    step(2, "Open Control Centre and stop Screen Mirroring and Screen Recording.")
                    step(3, "In Settings > General > VPN & Device Management, remove any profile you do not recognise.")
                }
                Section("Before you send money") {
                    Text("A caller who rushes you is the warning sign. Wait ten minutes and call the organisation back on a number you find yourself.")
                }
            }
            .navigationTitle("Scam guide")
        }
    }

    private func step(_ n: Int, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Text("\(n)").font(.headline).frame(width: 22)
            Text(text)
        }
    }
}
