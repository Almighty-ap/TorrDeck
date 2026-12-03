import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

struct QbLogsView: View {
    @Environment(AppState.self) private var appState

    @State private var logs: [QbLogEntry] = []
    @State private var levelFilter: Int = 0 // 0 = all
    @State private var isLoading: Bool = false

    var body: some View {
        let filtered = logs.filter { levelFilter == 0 || $0.type == levelFilter }

        Group {
            if appState.activeServer?.type != .qbittorrent {
                ContentUnavailableView("仅 qBittorrent 服务器支持实时日志", systemImage: "terminal")
            } else if filtered.isEmpty {
                ContentUnavailableView("暂无服务器日志", systemImage: "doc.text")
            } else {
                List(filtered.reversed()) { entry in
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text(entry.levelName)
                                .font(.caption2.bold())
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(badgeColor(entry.type).opacity(0.18), in: Capsule())
                                .foregroundStyle(badgeColor(entry.type))
                            Spacer()
                            Text(Formatters.timestamp(entry.timestamp / 1000 > 1_000_000_000 ? entry.timestamp / 1000 : entry.timestamp))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        Text(entry.message)
                            .font(.caption.monospaced())
                            .textSelection(.enabled)
                    }
                }
                .scrollContentBackground(.hidden)
                .scrollEdgeEffectStyle(.soft, for: .vertical)
            }
        }
        .safeAreaBar(edge: .top) {
            Picker("日志级别", selection: $levelFilter) {
                Text("全部").tag(0)
                Text("普通").tag(1)
                Text("信息").tag(2)
                Text("警告").tag(4)
                Text("严重").tag(8)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 14)
            .padding(.vertical, 6)
        }
        .navigationTitle("QB 实时日志")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    Task { await fetchLogs() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .disabled(isLoading)
            }
        }
        .task(id: appState.selectedServerID) {
            await fetchLogs()
        }
    }

    private func badgeColor(_ type: Int) -> Color {
        switch type {
        case 2: .blue
        case 4: .orange
        case 8: .red
        default: .secondary
        }
    }

    private func fetchLogs() async {
        guard let srv = appState.activeServer,
              srv.type == .qbittorrent,
              let cli = appState.client(for: srv.id) else { return }
        isLoading = true
        defer { isLoading = false }
        do {
            logs = try await cli.fetchServerLogs(lastKnownId: -1)
        } catch {
            appState.showToast("getQbLogs 获取日志失败: \(error.localizedDescription)", isError: true)
        }
    }
}

struct AppLogsView: View {
    @Environment(AppState.self) private var appState
    @State private var selectedSeverity: LogSeverity? = nil

    var body: some View {
        let entries = AppLogger.shared.entries.filter {
            selectedSeverity == nil || $0.severity == selectedSeverity
        }

        Group {
            if entries.isEmpty {
                ContentUnavailableView("暂无应用运行日志", systemImage: "doc.text.magnifyingglass")
            } else {
                List(entries) { item in
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text(item.severity.rawValue)
                                .font(.caption2.bold())
                                .foregroundStyle(color(for: item.severity))
                            Text(item.source)
                                .font(.caption2.weight(.semibold))
                            Spacer()
                            Text(item.timestamp.formatted(date: .omitted, time: .standard))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        Text(item.message)
                            .font(.caption.monospaced())
                            .textSelection(.enabled)
                    }
                }
                .scrollContentBackground(.hidden)
                .scrollEdgeEffectStyle(.soft, for: .vertical)
            }
        }
        .safeAreaBar(edge: .top) {
            Picker("级别", selection: $selectedSeverity) {
                Text("全部").tag(Optional<LogSeverity>.none)
                ForEach(LogSeverity.allCases, id: \.self) { sev in
                    Text(sev.rawValue).tag(Optional(sev))
                }
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 14)
            .padding(.vertical, 6)
        }
        .navigationTitle("应用日志")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            #if canImport(UIKit)
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    UIPasteboard.general.string = AppLogger.shared.formattedText(from: entries)
                    appState.showToast("已复制 \(entries.count) 条应用日志")
                } label: {
                    Image(systemName: "doc.on.doc")
                }
                .disabled(entries.isEmpty)
                .accessibilityLabel("复制日志")
            }

            ToolbarSpacer(.fixed, placement: .topBarTrailing)
            #endif

            ToolbarItem(placement: .topBarTrailing) {
                Button("清空", role: .destructive) {
                    AppLogger.shared.clear()
                }
                .disabled(AppLogger.shared.entries.isEmpty)
            }
        }
    }

    private func color(for severity: LogSeverity) -> Color {
        switch severity {
        case .debug: .secondary
        case .info: .blue
        case .warning: .orange
        case .error: .red
        }
    }
}
