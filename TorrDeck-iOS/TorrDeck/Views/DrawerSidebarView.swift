import SwiftUI

struct DrawerSidebarContent: View {
    @Environment(AppState.self) private var appState
    @Environment(\.horizontalSizeClass) private var sizeClass

    private var isCompact: Bool { sizeClass == .compact }

    var body: some View {
        List {
            if isCompact {
                Section {
                    headerRow
                }
            }

            Section {
                if appState.servers.isEmpty {
                    addServerRow
                } else {
                    allServersRow
                    ForEach(appState.servers) { srv in
                        serverRow(srv)
                    }
                }
            } header: {
                Text("服务器")
            }

            Section {
                ForEach([RootDestination.overview, .torrents]) { dest in
                    navigationRow(dest)
                }
            } header: {
                Text("浏览")
            }

            Section {
                ForEach([RootDestination.trackerDiagnostics, .qbLogs, .appLogs]) { dest in
                    navigationRow(dest)
                }
            } header: {
                Text("工具")
            }

            Section {
                ForEach([RootDestination.theme, .settings, .about]) { dest in
                    navigationRow(dest)
                }
            } header: {
                Text("设置")
            }
        }
        .listStyle(.sidebar)
        .scrollContentBackground(.hidden)
        .scrollEdgeEffectStyle(.soft, for: .vertical)
    }

    // MARK: - Rows

    private var headerRow: some View {
        Button {
            selectDestination(.overview)
        } label: {
            HStack(spacing: 12) {
                Image("app_logo")
                    .resizable()
                    .frame(width: 40, height: 40)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                VStack(alignment: .leading, spacing: 2) {
                    Text("TorrDeck")
                        .font(.headline)
                        .foregroundStyle(.primary)
                    Text("v1.0.0 · 本地下载器远程管理")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .listRowInsets(EdgeInsets(top: 6, leading: 10, bottom: 2, trailing: 10))
        .listRowBackground(Color.clear)
        .listRowSeparator(.hidden)
    }

    private var allServersRow: some View {
        let isSelected = appState.selectedServerID == nil && appState.activeDestination == .torrents
        return Button {
            if isSelected {
                appState.popToRoot()
            } else {
                appState.selectedServerID = nil
                appState.activeDestination = .torrents
            }
            appState.closeDrawer()
        } label: {
            HStack(spacing: 10) {
                Image(systemName: "rectangle.stack")
                    .frame(width: 22)
                    .foregroundStyle(isSelected ? Color.white : Color.secondary)

                VStack(alignment: .leading, spacing: 1) {
                    Text("全部服务器")
                        .font(.body.weight(isSelected ? .semibold : .regular))
                        .foregroundStyle(isSelected ? Color.white : Color.primary)
                    Text("汇总所有下载器")
                        .font(.caption)
                        .foregroundStyle(isSelected ? Color.white.opacity(0.8) : Color.secondary)
                }
                Spacer(minLength: 0)
            }
            .modifier(SidebarRowChrome(isSelected: isSelected, accent: appState.settings.accentColor))
        }
        .buttonStyle(.plain)
        .listRowInsets(EdgeInsets(top: 1, leading: 8, bottom: 1, trailing: 8))
        .listRowBackground(Color.clear)
        .listRowSeparator(.hidden)
    }

    private func serverRow(_ srv: ServerConfig) -> some View {
        let isSelected = appState.selectedServerID == srv.id && appState.activeDestination == .torrents
        let conn = appState.connectionStates[srv.id] ?? .idle

        return Button {
            if isSelected {
                appState.popToRoot()
            } else {
                appState.selectedServerID = srv.id
                appState.activeDestination = .torrents
                Task { await appState.refreshServer(srv, reset: true) }
            }
            appState.closeDrawer()
        } label: {
            HStack(spacing: 10) {
                Image(srv.type.assetImageName)
                    .resizable()
                    .frame(width: 22, height: 22)
                    .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))

                VStack(alignment: .leading, spacing: 1) {
                    Text(srv.name)
                        .font(.body.weight(isSelected ? .semibold : .regular))
                        .foregroundStyle(isSelected ? Color.white : Color.primary)
                        .lineLimit(1)
                    Text(appState.settings.isHideAddress ? srv.maskedDisplayAddress : srv.normalizedBaseURL)
                        .font(.caption)
                        .foregroundStyle(isSelected ? Color.white.opacity(0.8) : Color.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 0)

                Circle()
                    .fill(isSelected ? Color.white : (conn.isConnected ? Color.green : Color.orange))
                    .frame(width: 7, height: 7)
            }
            .modifier(SidebarRowChrome(isSelected: isSelected, accent: appState.settings.accentColor))
        }
        .buttonStyle(.plain)
        .listRowInsets(EdgeInsets(top: 1, leading: 8, bottom: 1, trailing: 8))
        .listRowBackground(Color.clear)
        .listRowSeparator(.hidden)
    }

    private var addServerRow: some View {
        Button {
            selectDestination(.servers)
        } label: {
            HStack(spacing: 10) {
                Image(systemName: "plus.circle")
                    .frame(width: 22)
                    .foregroundStyle(appState.settings.accentColor)
                Text("添加首个下载服务器")
                    .font(.body)
                    .foregroundStyle(appState.settings.accentColor)
                Spacer(minLength: 0)
            }
            .modifier(SidebarRowChrome(isSelected: false, accent: appState.settings.accentColor))
        }
        .buttonStyle(.plain)
        .listRowInsets(EdgeInsets(top: 1, leading: 8, bottom: 1, trailing: 8))
        .listRowBackground(Color.clear)
        .listRowSeparator(.hidden)
    }

    private func navigationRow(_ dest: RootDestination) -> some View {
        let isSelected = appState.activeDestination == dest
        return Button {
            selectDestination(dest)
        } label: {
            HStack(spacing: 10) {
                Image(systemName: dest.systemImage)
                    .frame(width: 22)
                    .foregroundStyle(isSelected ? Color.white : Color.secondary)
                Text(dest.title)
                    .font(.body.weight(isSelected ? .semibold : .regular))
                    .foregroundStyle(isSelected ? Color.white : Color.primary)
                Spacer(minLength: 0)
                if dest == .trackerDiagnostics, appState.trackerDiagnosticBadgeCount > 0 {
                    Text("\(appState.trackerDiagnosticBadgeCount)")
                        .font(.caption2.weight(.bold).monospacedDigit())
                        .foregroundStyle(isSelected ? appState.settings.accentColor : Color.white)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(isSelected ? Color.white : Color.red, in: Capsule())
                }
            }
            .modifier(SidebarRowChrome(isSelected: isSelected, accent: appState.settings.accentColor))
        }
        .buttonStyle(.plain)
        .listRowInsets(EdgeInsets(top: 1, leading: 8, bottom: 1, trailing: 8))
        .listRowBackground(Color.clear)
        .listRowSeparator(.hidden)
    }

    private func selectDestination(_ dest: RootDestination) {
        if appState.activeDestination == dest {
            appState.popToRoot()
        } else {
            appState.activeDestination = dest
        }
        appState.closeDrawer()
    }
}

private struct SidebarRowChrome: ViewModifier {
    let isSelected: Bool
    let accent: Color
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        let base = content
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(shape)

        if isSelected {
            if reduceTransparency {
                base.background(shape.fill(accent))
            } else {
                base.glassEffect(.regular.tint(accent.opacity(0.9)).interactive(), in: shape)
            }
        } else {
            base
        }
    }
}

struct PrivacyPolicySheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    @State private var contentHeight: CGFloat = 320

    var body: some View {
        ViewThatFits(in: .vertical) {
            privacyContent
            ScrollView(.vertical) {
                privacyContent
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .frame(idealWidth: 420, maxWidth: 460)
        .presentationDetents([.height(contentHeight)])
        .presentationDragIndicator(appState.settings.agreedPrivacyPolicy ? .visible : .hidden)
        .presentationSizing(.fitted)
    }

    private var privacyContent: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("隐私说明")
                .font(.title2.bold())

            Text("TorrDeck 尊重并保护用户隐私。所有下载服务器配置与登录凭证均仅保存在本地设备中，不会上传到任何服务器。Peer 归属地查询仅会将目标 IP 发送至第三方公共查询接口，用于展示归属地信息。")
                .font(.body)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            Text("本应用不包含账号系统、订阅或任何付费功能，所有功能均可离线使用。")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            Button {
                appState.settings.agreedPrivacyPolicy = true
                appState.saveSettings()
                dismiss()
            } label: {
                Text("同意并继续")
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
            }
            .buttonStyle(.glassProminent)
            .padding(.top, 6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 24)
        .padding(.top, 24)
        .padding(.bottom, 20)
        .onGeometryChange(for: CGFloat.self) { proxy in
            proxy.size.height
        } action: { newHeight in
            let rounded = ceil(newHeight)
            if rounded > 0, abs(rounded - contentHeight) >= 1 {
                contentHeight = rounded
            }
        }
    }
}
