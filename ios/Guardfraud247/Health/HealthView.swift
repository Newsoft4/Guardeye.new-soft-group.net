import SwiftUI
import UIKit

struct HealthView: View {
    @State private var report = DeviceHealth.report()
    @Environment(\.scenePhase) private var scenePhase

    private var headline: (String, Color) {
        switch report.worst {
        case .good: return ("Protected", .green)
        case .warning: return ("Check needed", .orange)
        case .risk: return ("At risk", .red)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 16) {
                        Text("\(report.score)")
                            .font(.system(size: 44, weight: .bold, design: .rounded))
                            .foregroundStyle(headline.1)
                        VStack(alignment: .leading) {
                            Text(headline.0).font(.title2.bold()).foregroundStyle(headline.1)
                            Text("Safety score out of 100").font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 6)
                }
                Section("Checks") {
                    ForEach(report.items) { item in
                        HStack(alignment: .top, spacing: 12) {
                            Image(systemName: icon(item.state))
                                .foregroundStyle(color(item.state))
                                .accessibilityHidden(true)
                            VStack(alignment: .leading, spacing: 4) {
                                Text(item.title).font(.headline)
                                Text(item.detail).font(.subheadline).foregroundStyle(.secondary)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
                Section {
                    Button("Check again") { report = DeviceHealth.report() }
                }
            }
            .navigationTitle("Guard Eye")
        }
        .onChange(of: scenePhase) { phase in
            if phase == .active { report = DeviceHealth.report() }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIScreen.capturedDidChangeNotification)) { _ in
            report = DeviceHealth.report()
        }
    }

    private func icon(_ s: HealthItem.State) -> String {
        switch s {
        case .good: return "checkmark.circle.fill"
        case .warning: return "exclamationmark.triangle.fill"
        case .risk: return "xmark.octagon.fill"
        }
    }

    private func color(_ s: HealthItem.State) -> Color {
        switch s {
        case .good: return .green
        case .warning: return .orange
        case .risk: return .red
        }
    }
}
