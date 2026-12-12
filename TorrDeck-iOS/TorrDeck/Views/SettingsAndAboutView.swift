import SwiftUI
import UniformTypeIdentifiers

struct SettingsView: View {
    @Environment(AppState.self) private var appState

    @State private var showExporter: Bool = false
    @State private var showImporter: Bool = false
    @State private var exportData: Data = Data()

    var body: some View {
        @Bindable var state = appState

        Form {
            Section("数据轮询") {
                Stepper(
                    "自动刷新间隔: \(Int(appState.settings.pollingIntervalSeconds)) 秒",
                    value: $state.settings.pollingIntervalSeconds,
                    in: 1...60,
                    step: 1
                )
                .onChange(of: state.settings.pollingIntervalSeconds) { _, _ in
                    appState.saveSettings()
                    appState.startPolling()
                }
            }

            Section("界面与统计显示") {
                Toggle("显示汇总速度面板", isOn: $state.settings.displayTotalSpeed)
                Toggle("显示统计扩展指标", isOn: $state.settings.displayStatistical)
                Toggle("隐藏服务器真实地址/域名", isOn: $state.settings.isHideAddress)
                Toggle("启用服务器分组", isOn: $state.settings.displayGroup)
                Toggle("服务器分组默认展开", isOn: $state.settings.displayGroupExpand)
                Toggle("图表按 Tracker 站点统计", isOn: $state.settings.displayBarChartTrackers)
                Toggle("筛选项交叉计算数量", isOn: $state.settings.crossCalculation)
                Toggle("筛选项显示总体积", isOn: $state.settings.displayFilterSize)
            }
            .onChange(of: state.settings) { _, _ in
                appState.saveSettings()
            }

            Section("删种默认策略") {
                Toggle("删种默认勾选删除文件", isOn: $state.settings.deleteDefaultFiles)
                Toggle("删种默认勾选无辅种则删除文件", isOn: $state.settings.deleteDataIfNotCrossSeed)
                Toggle("删种默认勾选同时删除辅种", isOn: $state.settings.deleteDefaultCrossSeed)
                Toggle("删除前重新汇报", isOn: $state.settings.reannounceBeforeDelete)
            }
            .onChange(of: state.settings) { _, _ in
                appState.saveSettings()
            }

            Section {
                Picker("红种底部栏角标", selection: $state.settings.redTorrentBadgeMode) {
                    ForEach(RedTorrentBadgeMode.allCases) { mode in
                        Text(mode.displayName).tag(mode)
                    }
                }
                .onChange(of: state.settings.redTorrentBadgeMode) { _, newMode in
                    if newMode == .newOnly {
                        appState.acknowledgeTrackerDiagnostics()
                    }
                    appState.saveSettings()
                }
            } header: {
                Text("红种提醒策略")
            } footer: {
                Text("日常保种中少量红种难以避免，默认关闭底部栏红点以免长期干扰；设为「仅新增异常」时，进入红种诊断即标记已阅，仅出现新增红种时提示。")
            }

            Section {
                Picker("剪贴板磁力/种子嗅探", selection: $state.settings.clipboardSniffMode) {
                    ForEach(ClipboardSniffMode.allCases) { mode in
                        Text(mode.displayName).tag(mode)
                    }
                }
                .onChange(of: state.settings.clipboardSniffMode) { _, newMode in
                    if newMode == .disabled {
                        appState.dismissClipboardPrompt()
                    }
                    appState.saveSettings()
                }
            } header: {
                Text("剪贴板智能嗅探")
            } footer: {
                Text("「静默胶囊」会在底部显示系统 PasteButton，回到前台不触发“允许粘贴”弹窗；「自动解析」会在回到前台检测到磁力链、InfoHash 或种子时直接呼出添加种子页面。")
            }

            Section("桌面与锁屏小组件") {
                Button {
                    appState.syncWidgetSnapshot(forceReload: true)
                    appState.showToast("已同步主屏与锁屏小组件数据")
                } label: {
                    Label("立即同步小组件数据", systemImage: "rectangle.3.group.fill")
                }

                Text("支持添加「全服速率总览」与「单服务器状态」主屏及锁屏小组件，自动适配 iOS 26 液态玻璃（透明/色调/全彩）外观；长按「单服务器状态」小组件可切换监控目标。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            Section {
                Button {
                    do {
                        exportData = try PersistenceService.exportBackupData(
                            servers: appState.servers,
                            settings: appState.settings,
                            includeSecrets: true
                        )
                        showExporter = true
                    } catch {
                        appState.showToast("生成备份文件失败: \(error.localizedDescription)", isError: true)
                    }
                } label: {
                    Label("完整导出备份 (含密码与敏感头)", systemImage: "square.and.arrow.up")
                }

                Button {
                    do {
                        exportData = try PersistenceService.exportBackupData(
                            servers: appState.servers,
                            settings: appState.settings,
                            includeSecrets: false
                        )
                        showExporter = true
                    } catch {
                        appState.showToast("生成脱敏备份失败: \(error.localizedDescription)", isError: true)
                    }
                } label: {
                    Label("脱敏导出备份 (不含密码与敏感头)", systemImage: "lock.doc")
                }

                Button {
                    showImporter = true
                } label: {
                    Label("恢复备份 (JSON)", systemImage: "square.and.arrow.down")
                }
            } header: {
                Text("配置备份与恢复")
            } footer: {
                Text("完整备份 JSON 含明文服务器密码与敏感请求头，请妥善保管；跨设备共享结构时可使用脱敏导出。")
            }
        }
        .scrollContentBackground(.hidden)
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .navigationTitle("应用设置")
        .navigationBarTitleDisplayMode(.inline)
        .fileExporter(
            isPresented: $showExporter,
            document: BackupDocument(data: exportData),
            contentType: .json,
            defaultFilename: "TorrDeck-serversBackup.json"
        ) { result in
            switch result {
            case .success:
                AppLogger.shared.info("Backup", "导出配置备份成功 (\(appState.servers.count) 台服务器)")
                appState.showToast("导出备份文件成功!")
            case .failure(let err):
                AppLogger.shared.error("Backup", "导出配置备份失败: \(err.localizedDescription)")
                appState.showToast("导出备份失败: \(err.localizedDescription)", isError: true)
            }
        }
        .fileImporter(
            isPresented: $showImporter,
            allowedContentTypes: [.json],
            allowsMultipleSelection: false
        ) { result in
            switch result {
            case .success(let urls):
                guard let url = urls.first else { return }
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                do {
                    let data = try Data(contentsOf: url)
                    let archive = try PersistenceService.importBackupData(data)
                    PersistenceService.saveServers(archive.savedServers)
                    PersistenceService.saveGlobalSettings(archive.savedGlobalData)
                    appState.servers = PersistenceService.loadServers()
                    appState.settings = archive.savedGlobalData
                    if let first = archive.savedServers.first(where: \.isDefault) ?? archive.savedServers.first {
                        appState.selectedServerID = first.id
                    }
                    appState.syncWidgetSnapshot(forceReload: true)
                    AppLogger.shared.info("Backup", "恢复配置备份成功，已恢复 \(archive.savedServers.count) 台服务器")
                    appState.showToast("恢复配置文件成功, 已恢复服务器: \(archive.savedServers.count) 台")
                    Task { await appState.refreshAllServers(reset: true) }
                } catch {
                    AppLogger.shared.error("Backup", "恢复配置备份失败: \(error.localizedDescription)")
                    appState.showToast("恢复配置文件失败: \(error.localizedDescription)", isError: true)
                }
            case .failure(let err):
                AppLogger.shared.error("Backup", "读取备份文件出错: \(err.localizedDescription)")
                appState.showToast("读取备份文件出错: \(err.localizedDescription)", isError: true)
            }
        }
    }
}

struct AboutShareView: View {
    @Environment(AppState.self) private var appState

    private enum UpdateCheckUIState: Equatable {
        case idle
        case checking
        case upToDate(latestTag: String)
        case updateAvailable(GitHubReleaseInfo)
        case noReleasesYet
        case failed(String)
    }

    @State private var updateState: UpdateCheckUIState = .idle

    var body: some View {
        Form {
            Section {
                HStack(spacing: 14) {
                    Image("app_logo")
                        .resizable()
                        .frame(width: 60, height: 60)
                        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                    VStack(alignment: .leading, spacing: 4) {
                        Text("TorrDeck")
                            .font(.headline)
                        Text("当前版本 \(AppUpdateService.formattedCurrentVersion)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.vertical, 6)
            }

            Section {
                Link(destination: AppUpdateService.repositoryURL) {
                    HStack {
                        Label("GitHub 公开仓库", systemImage: "chevron.left.forwardslash.chevron.right")
                            .foregroundStyle(.primary)
                        Spacer()
                        Text(AppUpdateService.repositoryPath)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Image(systemName: "arrow.up.right")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                }

                Button {
                    Task { await checkForUpdates() }
                } label: {
                    HStack {
                        Label("检查更新", systemImage: "arrow.triangle.2.circlepath")
                            .foregroundStyle(.primary)
                        Spacer()
                        switch updateState {
                        case .idle:
                            EmptyView()
                        case .checking:
                            ProgressView()
                                .controlSize(.small)
                        case .upToDate(let latestTag):
                            Text("已是最新 (\(latestTag))")
                                .font(.caption)
                                .foregroundStyle(.green)
                        case .updateAvailable(let release):
                            Text("发现 \(release.tagName)")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(appState.settings.accentColor)
                        case .noReleasesYet:
                            Text("暂无发行版")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        case .failed:
                            Text("点击重试")
                                .font(.caption)
                                .foregroundStyle(.orange)
                        }
                    }
                }
                .disabled(updateState == .checking)

                switch updateState {
                case .updateAvailable(let release):
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 6) {
                            Image(systemName: "sparkles")
                                .foregroundStyle(appState.settings.accentColor)
                            Text("新版本可用：\(release.displayTitle)")
                                .font(.subheadline.weight(.semibold))
                        }

                        if !release.body.isEmpty {
                            Text(release.body)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(6)
                        }

                        HStack(spacing: 10) {
                            Link(destination: release.htmlURL) {
                                Label("前往发布页", systemImage: "safari")
                                    .font(.caption.weight(.semibold))
                            }
                            .buttonStyle(.glassProminent)

                            if let ipaURL = release.ipaDownloadURL {
                                Link(destination: ipaURL) {
                                    Label("下载 IPA", systemImage: "arrow.down.circle")
                                        .font(.caption.weight(.semibold))
                                }
                                .buttonStyle(.glass)
                            }
                        }
                        .padding(.top, 2)
                    }
                    .padding(.vertical, 4)

                case .failed(let message):
                    Text(message)
                        .font(.caption)
                        .foregroundStyle(.orange)

                default:
                    EmptyView()
                }
            } header: {
                Text("开源仓库与更新")
            } footer: {
                Text("检查更新仅在你手动点击时请求 GitHub 公开仓库 Releases 接口，平时不会在后台联网。")
            }

            Section("说明") {
                Text("TorrDeck 是一个本地优先的 qBittorrent 与 Transmission 远程管理客户端，所有服务器配置与凭证仅保存在本机。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                Text("当前版本不包含账号系统、订阅或任何付费功能。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            Section {
                Button {
                    appState.showPrivacySheet = true
                } label: {
                    Label("隐私说明", systemImage: "hand.raised")
                }
            }
        }
        .scrollContentBackground(.hidden)
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .navigationTitle("关于")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func checkForUpdates() async {
        updateState = .checking
        do {
            let result = try await AppUpdateService.checkForUpdates()
            switch result {
            case .upToDate(_, let latestTag):
                updateState = .upToDate(latestTag: latestTag)
                AppLogger.shared.info("Update", "当前已是最新版本 (\(latestTag))")
            case .updateAvailable(_, let release):
                updateState = .updateAvailable(release)
                AppLogger.shared.info("Update", "检测到新版本: \(release.tagName)")
            case .noReleasesYet:
                updateState = .noReleasesYet
                AppLogger.shared.info("Update", "公开仓库尚未发布发行版本")
            }
        } catch {
            let msg = error.localizedDescription
            updateState = .failed(msg)
            AppLogger.shared.warn("Update", "检查更新失败: \(msg)")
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
