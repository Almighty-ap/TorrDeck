import SwiftUI
import UniformTypeIdentifiers

struct SettingsView: View {
    @Environment(AppState.self) private var appState

    @State private var showExporter: Bool = false
    @State private var showImporter: Bool = false
    @State private var exportData: Data = Data()
    @State private var exportFilename: String = "TorrDeck-serversBackup.json"
    @State private var showEncryptExportAlert: Bool = false
    @State private var encryptPassphrase: String = ""
    @State private var encryptPassphraseConfirm: String = ""
    @State private var pendingEncryptedImportData: Data? = nil
    @State private var importPassphrase: String = ""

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

            Section("删种默认策略与隐私") {
                Toggle("删种默认勾选删除文件", isOn: $state.settings.deleteDefaultFiles)
                Toggle("删种默认勾选无辅种则删除文件", isOn: $state.settings.deleteDataIfNotCrossSeed)
                Toggle("删种默认勾选同时删除辅种", isOn: $state.settings.deleteDefaultCrossSeed)
                Toggle("删除前重新汇报（等待约 3 秒生效）", isOn: $state.settings.reannounceBeforeDelete)
                Toggle("查询 Peer IP 归属地（公网 IP 发送至第三方）", isOn: $state.settings.enablePeerGeoLookup)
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
                Text("保种时偶发少量红种很常见，默认不显示底栏角标。设为「仅新增异常」时，打开一次诊断页即清零，之后有新增异常再提醒。")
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
                Text("剪贴板嗅探")
            } footer: {
                Text("「静默胶囊」在底部显示系统粘贴按钮，切回应用不弹“允许粘贴”提示；「自动解析」检测到磁力链、InfoHash 或种子链接时直接打开添加页。")
            }

            Section("桌面与锁屏小组件") {
                let channelStatus = WidgetDataStore.sharedChannelStatus()

                Button {
                    appState.syncWidgetSnapshot(forceReload: true)
                    if channelStatus.isAvailable {
                        AppLogger.shared.info("Widget", "手动触发小组件同步 — \(channelStatus.diagnosticLogText)")
                        appState.showToast("已同步主屏与锁屏小组件数据")
                    } else {
                        AppLogger.shared.warn("Widget", "手动同步但共享通道不可用 — \(channelStatus.diagnosticLogText)")
                        appState.showToast("当前签名缺少共享容器，小组件无法读取数据（详见应用日志）", isError: true)
                    }
                } label: {
                    Label("立即同步小组件数据", systemImage: "rectangle.3.group.fill")
                }

                Label {
                    Text(channelStatus.summaryText)
                        .font(.footnote)
                        .foregroundStyle(channelStatus.isAvailable ? Color.secondary : Color.orange)
                } icon: {
                    Image(systemName: channelStatus.isAvailable ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
                        .foregroundStyle(channelStatus.isAvailable ? Color.green : Color.orange)
                }

                Text(
                    channelStatus.isAvailable
                        ? "可在主屏或锁屏添加「全服速率总览」和「单服务器状态」小组件，长按「单服务器状态」可切换服务器。"
                        : "请使用支持 App Group 重签的工具（如 AltStore / SideStore），或在个人签名证书的描述文件中开启 App Groups 后重新签名安装。"
                )
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            Section {
                Button {
                    encryptPassphrase = ""
                    encryptPassphraseConfirm = ""
                    showEncryptExportAlert = true
                } label: {
                    Label("加密导出备份 (密码保护，推荐)", systemImage: "lock.shield")
                }

                Button {
                    do {
                        exportData = try PersistenceService.exportBackupData(
                            servers: appState.servers,
                            settings: appState.settings,
                            includeSecrets: true
                        )
                        exportFilename = "TorrDeck-serversBackup.json"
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
                        exportFilename = "TorrDeck-serversBackup-sanitized.json"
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
                    Label("恢复备份 (JSON / 加密备份)", systemImage: "square.and.arrow.down")
                }
            } header: {
                Text("配置备份与恢复")
            } footer: {
                Text("推荐使用「加密导出备份」（PBKDF2 + AES-256-GCM，iOS/Android 互通）；完整备份包含明文密码请妥善保管，只导出配置结构时请用脱敏导出。")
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
            defaultFilename: exportFilename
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
        .documentCopyImporter(
            isPresented: $showImporter,
            allowedContentTypes: [.json],
            allowsMultipleSelection: false
        ) { urls in
            guard let url = urls.first else { return }
            do {
                let data = try DocumentCopyImportHelper.readDataAndCleanupTemporaryCopy(from: url)
                if PersistenceService.isEncryptedBackup(data) {
                    pendingEncryptedImportData = data
                    importPassphrase = ""
                } else {
                    _ = try appState.importBackupData(data)
                }
            } catch {
                AppLogger.shared.error("Backup", "恢复配置备份失败: \(error.localizedDescription)")
                appState.showToast("恢复配置文件失败: \(error.localizedDescription)", isError: true)
            }
        }
        .alert("设置备份加密密码", isPresented: $showEncryptExportAlert) {
            SecureField("加密密码（至少 4 位）", text: $encryptPassphrase)
            SecureField("确认密码", text: $encryptPassphraseConfirm)
            Button("导出") {
                let pwd = encryptPassphrase
                let confirm = encryptPassphraseConfirm
                encryptPassphrase = ""
                encryptPassphraseConfirm = ""
                guard pwd.count >= 4 else {
                    appState.showToast("加密密码长度至少 4 位", isError: true)
                    return
                }
                guard pwd == confirm else {
                    appState.showToast("两次输入的密码不一致", isError: true)
                    return
                }
                do {
                    exportData = try PersistenceService.exportEncryptedBackupData(
                        servers: appState.servers,
                        settings: appState.settings,
                        passphrase: pwd
                    )
                    exportFilename = "TorrDeck-serversBackup.encrypted.json"
                    showExporter = true
                } catch {
                    appState.showToast("生成加密备份失败: \(error.localizedDescription)", isError: true)
                }
            }
            Button("取消", role: .cancel) {
                encryptPassphrase = ""
                encryptPassphraseConfirm = ""
            }
        } message: {
            Text("使用 PBKDF2-HMAC-SHA256 + AES-256-GCM 加密，请妥善记住密码。")
        }
        .alert("输入加密备份密码", isPresented: Binding(
            get: { pendingEncryptedImportData != nil },
            set: { if !$0 { pendingEncryptedImportData = nil; importPassphrase = "" } }
        )) {
            SecureField("解密密码", text: $importPassphrase)
            Button("解密并恢复") {
                guard let data = pendingEncryptedImportData else { return }
                let pwd = importPassphrase
                pendingEncryptedImportData = nil
                importPassphrase = ""
                do {
                    _ = try appState.importBackupData(data, passphrase: pwd)
                } catch {
                    AppLogger.shared.error("Backup", "恢复加密备份失败: \(error.localizedDescription)")
                    appState.showToast("恢复配置文件失败: \(error.localizedDescription)", isError: true)
                }
            }
            Button("取消", role: .cancel) {
                pendingEncryptedImportData = nil
                importPassphrase = ""
            }
        } message: {
            Text("检测到加密备份文件，请输入导出时设置的密码。")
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
                Text("仅在点击检查更新时访问 GitHub Releases，平时不会后台联网。")
            }

            Section("说明") {
                Text("用于远程管理 qBittorrent 和 Transmission，服务器配置和密码只保存在本地设备。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                Text("无账号系统、无广告、无订阅或付费功能。")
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

            Text("服务器地址、账号密码和自定义请求头只保存在本机，不会上传到任何服务器。查看 Peer 归属地时，仅会把公网 IP 发给第三方公共接口，内网地址只在本地识别。")
                .font(.body)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            Text("应用不含账号系统、统计埋点、广告或任何付费功能。")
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
