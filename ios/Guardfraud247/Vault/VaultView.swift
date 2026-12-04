import SwiftUI
import UIKit

struct VaultView: View {
    @EnvironmentObject private var vault: VaultModel
    @State private var captured = UIScreen.main.isCaptured
    @State private var screenshotTaken = false
    @State private var adding = false

    var body: some View {
        NavigationStack {
            Group {
                if !vault.unlocked {
                    locked
                } else if captured {
                    // iOS cannot block recording, so the vault hides itself while the screen is being captured.
                    hidden
                } else {
                    list
                }
            }
            .navigationTitle("Vault")
        }
        .onReceive(NotificationCenter.default.publisher(for: UIScreen.capturedDidChangeNotification)) { _ in
            captured = UIScreen.main.isCaptured
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.userDidTakeScreenshotNotification)) { _ in
            if vault.unlocked { screenshotTaken = true }
        }
        .alert("A screenshot was taken", isPresented: $screenshotTaken) {
            Button("OK", role: .cancel) {}
        } message: {
            Text("iPhone does not let apps block screenshots. The image is now in Photos. Delete it there if you did not mean to take it.")
        }
        .sheet(isPresented: $adding) { NoteEditor().environmentObject(vault) }
    }

    private var locked: some View {
        VStack(spacing: 16) {
            Image(systemName: "lock.fill").font(.system(size: 44)).foregroundStyle(.secondary)
            Text("Keep private notes here. They are stored encrypted on this iPhone and hidden while the screen is being recorded or mirrored.")
                .multilineTextAlignment(.center)
            Text("The vault has no backup. Deleting Guard Eye deletes the vault.")
                .font(.footnote).foregroundStyle(.red).multilineTextAlignment(.center)
            Button("Unlock the vault") { vault.unlock() }.buttonStyle(.borderedProminent)
            if let message = vault.message { Text(message).font(.footnote).foregroundStyle(.secondary) }
        }
        .padding(24)
    }

    private var hidden: some View {
        VStack(spacing: 12) {
            Image(systemName: "eye.slash.fill").font(.system(size: 44)).foregroundStyle(.red)
            Text("Vault hidden").font(.title2.bold())
            Text("Your screen is being recorded or mirrored. Stop it to see the vault.")
                .multilineTextAlignment(.center).foregroundStyle(.secondary)
        }
        .padding(24)
    }

    private var list: some View {
        List {
            if vault.notes.isEmpty { Text("The vault is empty.").foregroundStyle(.secondary) }
            ForEach(vault.notes) { note in
                NavigationLink {
                    ScrollView { Text(note.text).frame(maxWidth: .infinity, alignment: .leading).padding() }
                        .navigationTitle(note.title)
                } label: {
                    VStack(alignment: .leading) {
                        Text(note.title).font(.headline)
                        Text(note.created, style: .date).font(.footnote).foregroundStyle(.secondary)
                    }
                }
            }
            .onDelete { offsets in
                for note in offsets.map({ vault.notes[$0] }) { vault.delete(note) }
            }
        }
        .toolbar {
            ToolbarItem(placement: .navigationBarLeading) { Button("Lock") { vault.lock() } }
            ToolbarItem(placement: .navigationBarTrailing) { Button("New note") { adding = true } }
        }
    }
}

private struct NoteEditor: View {
    @EnvironmentObject private var vault: VaultModel
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var text = ""

    var body: some View {
        NavigationStack {
            Form {
                TextField("Title", text: $title)
                TextEditor(text: $text).frame(minHeight: 220)
            }
            .navigationTitle("New note")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { vault.add(title: title, text: text); dismiss() }
                        .disabled(title.isEmpty && text.isEmpty)
                }
            }
        }
    }
}
