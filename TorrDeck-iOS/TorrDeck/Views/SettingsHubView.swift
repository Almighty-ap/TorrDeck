import SwiftUI

struct SettingsHubView: View {
    @Environment(AppState.self) private var appState

    private var themeSummary: String {
        let mode = appState.settings.themeMode.displayName
        return appState.settings.backgroundMode == .customImage ? "\(mode) · 壁纸" : mode
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                brandHeaderCard

                VStack(alignment: .leading, spacing: 8) {
                    HubSectionHeader(title: "外观与偏好")
                    GlassContentCard(cornerRadius: 22, padding: 0) {
                        VStack(spacing: 0) {
                            NavigationLink(value: SettingsRoute.theme) {
                                HubRowLabel(
                                    title: "主题与背景",
                                    subtitle: "外观、强调色与壁纸",
                                    systemImage: "paintbrush.fill",
                                    tint: .pink,
                                    trailingText: themeSummary
                                )
                            }
                            .buttonStyle(.plain)

                            Divider()
                                .opacity(0.25)
                                .padding(.leading, 62)

                            NavigationLink(value: SettingsRoute.appSettings) {
                                HubRowLabel(
                                    title: "应用设置",
                                    subtitle: "轮询、删种与配置备份",
                                    systemImage: "gearshape.fill",
                                    tint: .blue,
                                    trailingText: "每 \(Int(appState.settings.pollingIntervalSeconds)) 秒"
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                VStack(alignment: .leading, spacing: 8) {
                    HubSectionHeader(title: "服务器")
                    GlassContentCard(cornerRadius: 22, padding: 0) {
                        NavigationLink(value: SettingsRoute.servers) {
                            HubRowLabel(
                                title: "服务器管理",
                                subtitle: "添加、编辑或排序服务器",
                                systemImage: "server.rack",
                                tint: .teal,
                                trailingText: "\(appState.servers.count) 台"
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }

                VStack(alignment: .leading, spacing: 8) {
                    HubSectionHeader(title: "关于")
                    GlassContentCard(cornerRadius: 22, padding: 0) {
                        NavigationLink(value: SettingsRoute.about) {
                            HubRowLabel(
                                title: "关于 TorrDeck",
                                subtitle: "版本、仓库与检查更新",
                                systemImage: "info.circle.fill",
                                tint: .indigo,
                                trailingText: AppUpdateService.formattedCurrentVersion
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 8)
            .padding(.bottom, 28)
        }
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .navigationTitle("设置")
        .navigationBarTitleDisplayMode(.inline)
    }

    private var brandHeaderCard: some View {
        GlassContentCard(cornerRadius: 22) {
            HStack(spacing: 12) {
                Image("app_logo")
                    .resizable()
                    .frame(width: 48, height: 48)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

                VStack(alignment: .leading, spacing: 3) {
                    Text("TorrDeck")
                        .font(.headline)
                    Text("\(AppUpdateService.formattedCurrentVersion) · 本地下载器管理")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                Spacer(minLength: 0)

                Text("本地优先")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(appState.settings.accentColor)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 4)
                    .background(appState.settings.accentColor.opacity(0.14), in: Capsule())
            }
        }
    }
}
