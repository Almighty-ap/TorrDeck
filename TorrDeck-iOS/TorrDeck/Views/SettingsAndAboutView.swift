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
                        Text("版本: v1.0.0")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.vertical, 6)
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
    }
}
