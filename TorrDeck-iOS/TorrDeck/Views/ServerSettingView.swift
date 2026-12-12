import SwiftUI

struct ServerSettingView: View {
    @Environment(AppState.self) private var appState

    @State private var selectedTargetServerID: UUID? = nil
    @State private var prefs = ServerPreferences()
    @State private var isLoading: Bool = false
    @State private var dlKBText: String = "0"
    @State private var ulKBText: String = "0"
    @State private var altDlKBText: String = "0"
    @State private var altUpKBText: String = "0"
    @State private var ratioText: String = "-1"
    @State private var idleMinText: String = "-1"

    private var targetServer: ServerConfig? {
        if let id = selectedTargetServerID,
           let matched = appState.servers.first(where: { $0.id == id }) {
            return matched
        }
        return appState.activeServer ?? appState.servers.first
    }

    var body: some View {
        Group {
            if let srv = targetServer {
                Form {
                    Section("当前服务器: \(srv.name) (\(srv.type.displayName))") {
                        Toggle("启用备用限速", isOn: $prefs.altSpeedEnabled)
                        LabeledContent("全局下载限速 (KB/s, 0=不限)") {
                            TextField("0", text: $dlKBText)
                                .keyboardType(.numberPad)
                                .multilineTextAlignment(.trailing)
                        }
                        LabeledContent("全局上传限速 (KB/s, 0=不限)") {
                            TextField("0", text: $ulKBText)
                                .keyboardType(.numberPad)
                                .multilineTextAlignment(.trailing)
                        }
                        LabeledContent("备用下载限速 (KB/s)") {
                            TextField("0", text: $altDlKBText)
                                .keyboardType(.numberPad)
                                .multilineTextAlignment(.trailing)
                        }
                        LabeledContent("备用上传限速 (KB/s)") {
                            TextField("0", text: $altUpKBText)
                                .keyboardType(.numberPad)
                                .multilineTextAlignment(.trailing)
                        }
                    }

                    Section("保存路径与文件选项") {
                        TextField("默认保存路径", text: $prefs.savePath)
                            .textInputAutocapitalization(.never)
                        Toggle("启用临时路径", isOn: $prefs.tempPathEnabled)
                        if prefs.tempPathEnabled {
                            TextField("临时保存路径", text: $prefs.tempPath)
                                .textInputAutocapitalization(.never)
                        }
                        Toggle(srv.type == .qbittorrent ? "未完成文件添加扩展名 .!qB" : "未完成文件添加扩展名 .part", isOn: $prefs.incompleteFilesExt)
                        if srv.type == .qbittorrent {
                            Toggle("为文件预分配磁盘空间", isOn: $prefs.preallocateAll)
                        }
                    }

                    Section("连接限制 (-1 表示无限制)") {
                        Stepper("全局最大连接数: \(prefs.maxConnec)", value: $prefs.maxConnec, in: -1...5000, step: 10)
                        Stepper("单种最大连接数: \(prefs.maxConnecPerTorrent)", value: $prefs.maxConnecPerTorrent, in: -1...1000, step: 5)
                        if srv.type == .qbittorrent {
                            Stepper("全局上传连接数: \(prefs.maxUploads)", value: $prefs.maxUploads, in: -1...1000, step: 2)
                            Stepper("单种上传连接数: \(prefs.maxUploadsPerTorrent)", value: $prefs.maxUploadsPerTorrent, in: -1...500, step: 1)
                        }
                    }

                    Section("队列限制") {
                        Toggle("启用队列限制", isOn: $prefs.queueingEnabled)
                        if prefs.queueingEnabled {
                            Stepper("最大活动下载数: \(prefs.maxActiveDownloads)", value: $prefs.maxActiveDownloads, in: -1...100)
                            Stepper("最大活动上传数: \(prefs.maxActiveUploads)", value: $prefs.maxActiveUploads, in: -1...100)
                            if srv.type == .qbittorrent {
                                Stepper("最大活动种子数: \(prefs.maxActiveTorrents)", value: $prefs.maxActiveTorrents, in: -1...200)
                            }
                        }
                    }

                    Section("做种限制 (任何一个限制达到标准即停止做种)") {
                        Toggle("启用最大分享比率", isOn: $prefs.maxRatioEnabled)
                        if prefs.maxRatioEnabled {
                            LabeledContent("最大分享比率") {
                                TextField("-1", text: $ratioText)
                                    .keyboardType(.decimalPad)
                                    .multilineTextAlignment(.trailing)
                            }
                        }
                        Toggle("启用最长做种时间", isOn: $prefs.maxSeedingTimeEnabled)
                        if prefs.maxSeedingTimeEnabled {
                            LabeledContent("最长做种时间 (分钟)") {
                                TextField("-1", text: $idleMinText)
                                    .keyboardType(.numberPad)
                                    .multilineTextAlignment(.trailing)
                            }
                        }
                    }

                    Section {
                        Button {
                            Task { await save(srv) }
                        } label: {
                            HStack(spacing: 8) {
                                if isLoading {
                                    ProgressView()
                                        .tint(.white)
                                        .controlSize(.small)
                                } else {
                                    Image(systemName: "checkmark.circle.fill")
                                }
                                Text("保存服务器设置")
                                    .fontWeight(.semibold)
                            }
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                        }
                        .buttonStyle(.glassProminent)
                        .disabled(isLoading)
                        .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                        .listRowBackground(Color.clear)
                    }
                }
                .scrollContentBackground(.hidden)
                .scrollEdgeEffectStyle(.soft, for: .vertical)
                .task(id: srv.id) {
                    await load(srv)
                }
            } else {
                ContentUnavailableView(
                    "暂无下载服务器",
                    systemImage: "server.rack",
                    description: Text("请先添加服务器后再调整下载器设置")
                )
            }
        }
        .navigationTitle("服务器设置")
        .navigationSubtitle(targetServer?.name ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if appState.servers.count > 1 {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        ForEach(appState.servers) { srv in
                            Button {
                                selectedTargetServerID = srv.id
                                appState.selectedServerID = srv.id
                            } label: {
                                if targetServer?.id == srv.id {
                                    Label(srv.name, systemImage: "checkmark")
                                } else {
                                    Text(srv.name)
                                }
                            }
                        }
                    } label: {
                        Image(systemName: "server.rack")
                    }
                    .accessibilityLabel("切换服务器")
                }
            }
        }
        .onAppear {
            if selectedTargetServerID == nil {
                selectedTargetServerID = appState.activeServer?.id ?? appState.servers.first?.id
            }
        }
    }

    private func load(_ srv: ServerConfig) async {
        guard let cli = appState.client(for: srv.id) else { return }
        isLoading = true
        defer { isLoading = false }
        do {
            let loaded = try await cli.fetchPreferences()
            prefs = loaded
            dlKBText = "\(loaded.dlLimit / 1024)"
            ulKBText = "\(loaded.upLimit / 1024)"
            altDlKBText = "\(loaded.altDlLimit / 1024)"
            altUpKBText = "\(loaded.altUpLimit / 1024)"
            ratioText = String(loaded.maxRatio)
            idleMinText = "\(loaded.maxSeedingTime)"
        } catch {
            AppLogger.shared.error("ServerSetting[\(srv.name)]", "获取服务器设置失败: \(error.localizedDescription)")
            appState.showToast("获取服务器设置失败: \(error.localizedDescription)", isError: true)
        }
    }

    private func save(_ srv: ServerConfig) async {
        guard let cli = appState.client(for: srv.id) else { return }
        prefs.dlLimit = (Int64(dlKBText) ?? 0) * 1024
        prefs.upLimit = (Int64(ulKBText) ?? 0) * 1024
        prefs.altDlLimit = (Int64(altDlKBText) ?? 0) * 1024
        prefs.altUpLimit = (Int64(altUpKBText) ?? 0) * 1024
        prefs.maxRatio = Double(ratioText) ?? -1
        prefs.maxSeedingTime = Int(idleMinText) ?? -1

        isLoading = true
        defer { isLoading = false }
        do {
            try await cli.updatePreferences(prefs)
            AppLogger.shared.info("ServerSetting[\(srv.name)]", "保存服务器设置成功")
            appState.showToast("保存服务器设置成功")
        } catch {
            AppLogger.shared.error("ServerSetting[\(srv.name)]", "保存服务器设置失败: \(error.localizedDescription)")
            appState.showToast("保存失败: \(error.localizedDescription)", isError: true)
        }
    }
}
