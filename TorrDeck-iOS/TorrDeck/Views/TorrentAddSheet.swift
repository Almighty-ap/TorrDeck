import SwiftUI
import UniformTypeIdentifiers

struct TorrentAddSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var targetServerID: UUID?
    @State private var urlsText: String = ""
    @State private var torrentFiles: [(filename: String, data: Data)] = []
    @State private var savePath: String = ""
    @State private var category: String = ""
    @State private var tagsText: String = ""
    @State private var autoTMM: Bool = false
    @State private var startPaused: Bool = false
    @State private var skipHashCheck: Bool = false
    @State private var sequentialDownload: Bool = false
    @State private var firstLastPiecePrio: Bool = false
    @State private var dlLimitKBText: String = ""
    @State private var upLimitKBText: String = ""

    @State private var showFileImporter: Bool = false
    @State private var isSubmitting: Bool = false
    @State private var selectedPresetID: String? = nil
    @State private var showSavePresetSheet: Bool = false
    @State private var showManagePresetsSheet: Bool = false
    @State private var isApplyingPreset: Bool = false
    @State private var cachedPathSuggestions: [PathSuggestionEngine.PathSuggestion] = []

    private var resolvedTargetServerID: UUID? {
        targetServerID ?? appState.servers.first?.id
    }

    var body: some View {
        let currentServerIdString = resolvedTargetServerID?.uuidString

        NavigationStack {
            Form {
                if !appState.servers.isEmpty {
                    Section("目标服务器") {
                        Picker("服务器", selection: $targetServerID) {
                            ForEach(appState.servers) { srv in
                                Text("\(srv.name) (\(srv.type.displayName))").tag(Optional(srv.id))
                            }
                        }
                    }
                }

                Section("快捷添加预设") {
                    AddPresetSelectorRow(
                        presets: appState.settings.addTorrentPresets,
                        selectedPresetId: selectedPresetID,
                        currentServerId: currentServerIdString,
                        accentColor: appState.settings.accentColor,
                        onSelectPreset: { preset in
                            applyAddPreset(preset)
                        },
                        onRequestSaveCurrent: {
                            showSavePresetSheet = true
                        },
                        onManagePresets: {
                            showManagePresetsSheet = true
                        }
                    )
                    .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
                    .listRowBackground(Color.clear)
                }

                Section {
                    TextEditor(text: $urlsText)
                        .frame(minHeight: 90)
                        .textInputAutocapitalization(.never)
                        .overlay(alignment: .topLeading) {
                            if urlsText.isEmpty {
                                Text("输入磁力链接或 HTTP(S) 链接，添加多个时请换行")
                                    .font(.subheadline)
                                    .foregroundStyle(.tertiary)
                                    .padding(.top, 8)
                                    .padding(.leading, 4)
                                    .allowsHitTesting(false)
                            }
                        }

                    Button {
                        showFileImporter = true
                    } label: {
                        Label("选取 .torrent 种子文件", systemImage: "doc.badge.plus")
                    }

                    ForEach(Array(torrentFiles.enumerated()), id: \.offset) { idx, file in
                        HStack {
                            Image(systemName: "doc.fill")
                                .foregroundStyle(Color.accentColor)
                            Text(file.filename)
                                .font(.subheadline)
                                .lineLimit(1)
                            Spacer()
                            Button(role: .destructive) {
                                torrentFiles.remove(at: idx)
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                            }
                        }
                    }
                } header: {
                    Text("种子链接 / 文件")
                }

                Section("保存路径与分类") {
                    Toggle("自动种子管理 (AutoTMM)", isOn: $autoTMM)
                    TextField("保存路径 (留空使用默认路径)", text: $savePath)
                        .textInputAutocapitalization(.never)
                        .onChange(of: savePath) { _, newValue in
                            guard !isApplyingPreset else { return }
                            if !newValue.isEmpty && autoTMM {
                                autoTMM = false
                            }
                        }

                    if !cachedPathSuggestions.isEmpty {
                        SmartPathPickerChips(
                            suggestions: cachedPathSuggestions,
                            currentPath: savePath,
                            accentColor: appState.settings.accentColor
                        ) { path in
                            autoTMM = false
                            savePath = path
                        }
                        .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                    }

                    if !appState.scopedSavePaths.isEmpty {
                        DisclosureGroup("从已有路径快速填入") {
                            ForEach(appState.scopedSavePaths, id: \.self) { path in
                                Button(path) {
                                    autoTMM = false
                                    savePath = path
                                }
                            }
                        }
                    }

                    TextField("分类 (仅 qBittorrent)", text: $category)
                        .textInputAutocapitalization(.never)

                    if !appState.scopedCategories.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack {
                                ForEach(appState.scopedCategories) { cat in
                                    Button(cat.name) {
                                        category = cat.name
                                        if autoTMM && !cat.savePath.isEmpty {
                                            savePath = cat.savePath
                                        }
                                    }
                                    .buttonStyle(.glass)
                                }
                            }
                        }
                    }

                    TextField("标签 (多个使用英文逗号 , 分隔)", text: $tagsText)
                        .textInputAutocapitalization(.never)
                }

                Section("下载选项与限速 (KB/s)") {
                    Toggle("添加后暂停", isOn: $startPaused)
                    Toggle("跳过哈希校验", isOn: $skipHashCheck)
                    Toggle("按顺序下载", isOn: $sequentialDownload)
                    Toggle("先下载首尾文件块", isOn: $firstLastPiecePrio)

                    LabeledContent("下载限速") {
                        TextField("0 表示不限制", text: $dlLimitKBText)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                    }
                    LabeledContent("上传限速") {
                        TextField("0 表示不限制", text: $upLimitKBText)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                    }
                }
            }
            .navigationTitle("添加种子")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("添加") {
                        Task { await submit() }
                    }
                    .disabled(isSubmitting || appState.servers.isEmpty)
                }
            }
            .documentCopyImporter(
                isPresented: $showFileImporter,
                allowedContentTypes: [UTType(filenameExtension: "torrent") ?? .data],
                allowsMultipleSelection: true
            ) { urls in
                var failedCount = 0
                var lastErrorMessage = ""
                for url in urls {
                    do {
                        let data = try DocumentCopyImportHelper.readDataAndCleanupTemporaryCopy(from: url)
                        torrentFiles.append((url.lastPathComponent, data))
                    } catch {
                        failedCount += 1
                        lastErrorMessage = error.localizedDescription
                        AppLogger.shared.error("AddTorrent", "读取种子文件失败 (\(url.lastPathComponent)): \(error.localizedDescription)")
                    }
                }
                if failedCount > 0 {
                    appState.showToast("读取 \(failedCount) 个种子文件失败: \(lastErrorMessage)", isError: true)
                }
            }
            .onAppear {
                targetServerID = appState.activeServer?.id ?? appState.servers.first?.id
                refreshPathSuggestions()
                if !appState.pendingMagnetOrURLText.isEmpty {
                    urlsText = appState.pendingMagnetOrURLText
                    appState.pendingMagnetOrURLText = ""
                }
                if !appState.pendingTorrentFiles.isEmpty {
                    torrentFiles = appState.pendingTorrentFiles
                    appState.pendingTorrentFiles = []
                }
            }
            .onChange(of: targetServerID) { _, _ in
                refreshPathSuggestions()
            }
            .onChange(of: appState.settings.addTorrentPresets) { _, _ in
                refreshPathSuggestions()
            }
            .sheet(isPresented: $showSavePresetSheet) {
                let targetServerName = appState.servers.first(where: { $0.id == resolvedTargetServerID })?.name
                let previewPreset = makeDraftPreset(name: "", bindCurrentServer: false)
                SaveAddPresetSheet(
                    currentServerName: targetServerName,
                    summaryTags: AddTorrentPresetSummary.tags(for: previewPreset),
                    onSave: { name, bindCurrentServer in
                        let preset = makeDraftPreset(name: name, bindCurrentServer: bindCurrentServer)
                        appState.saveAddTorrentPreset(preset)
                        selectedPresetID = preset.id
                    }
                )
            }
            .sheet(isPresented: $showManagePresetsSheet) {
                let serverNameById = Dictionary(
                    uniqueKeysWithValues: appState.servers.map { ($0.id.uuidString, $0.name) }
                )
                ManageAddPresetsSheet(
                    presets: appState.settings.addTorrentPresets,
                    serverNameById: serverNameById,
                    accentColor: appState.settings.accentColor,
                    onDelete: { preset in
                        if selectedPresetID == preset.id {
                            selectedPresetID = nil
                        }
                        appState.deleteAddTorrentPreset(id: preset.id)
                    },
                    onSelect: { preset in
                        applyAddPreset(preset)
                    }
                )
            }
        }
    }

    private func refreshPathSuggestions() {
        cachedPathSuggestions = appState.pathSuggestions(for: resolvedTargetServerID?.uuidString)
    }

    private func applyAddPreset(_ preset: AddTorrentPreset) {
        isApplyingPreset = true
        selectedPresetID = preset.id
        savePath = preset.savePath
        category = preset.category
        tagsText = preset.tags.joined(separator: ", ")
        startPaused = preset.paused
        skipHashCheck = preset.skipHashCheck
        if let presetAutoTmm = preset.autoTmm {
            autoTMM = presetAutoTmm
        } else if !preset.savePath.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            autoTMM = false
        }
        sequentialDownload = preset.sequentialDownload
        firstLastPiecePrio = preset.firstLastPiecePrio
        dlLimitKBText = preset.downloadLimitBytes > 0 ? "\(preset.downloadLimitBytes / 1024)" : ""
        upLimitKBText = preset.uploadLimitBytes > 0 ? "\(preset.uploadLimitBytes / 1024)" : ""
        Task { @MainActor in
            isApplyingPreset = false
        }
    }

    private func makeDraftPreset(name: String, bindCurrentServer: Bool) -> AddTorrentPreset {
        let tags = tagsText
            .split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        let dlBytes = max(0, (Int64(dlLimitKBText.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0) * 1024)
        let upBytes = max(0, (Int64(upLimitKBText.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0) * 1024)
        let boundServerId: String? = bindCurrentServer ? resolvedTargetServerID?.uuidString : nil

        return AddTorrentPreset(
            name: name,
            savePath: savePath.trimmingCharacters(in: .whitespacesAndNewlines),
            category: category.trimmingCharacters(in: .whitespacesAndNewlines),
            tags: tags,
            paused: startPaused,
            skipHashCheck: skipHashCheck,
            autoTmm: autoTMM,
            sequentialDownload: sequentialDownload,
            firstLastPiecePrio: firstLastPiecePrio,
            downloadLimitBytes: dlBytes,
            uploadLimitBytes: upBytes,
            serverId: boundServerId
        )
    }

    private func submit() async {
        guard !urlsText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !torrentFiles.isEmpty else {
            appState.showToast("未添加种子链接或种子文件", isError: true)
            return
        }
        guard let sid = targetServerID ?? appState.servers.first?.id,
              let cli = appState.client(for: sid) else {
            appState.showToast("请先选择服务器以添加种子", isError: true)
            return
        }
        isSubmitting = true
        defer { isSubmitting = false }

        let tags = tagsText.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let req = AddTorrentRequest(
            urlsText: urlsText,
            torrentFiles: torrentFiles,
            savePath: savePath.trimmingCharacters(in: .whitespacesAndNewlines),
            category: category.trimmingCharacters(in: .whitespacesAndNewlines),
            tags: tags,
            startPaused: startPaused,
            skipHashCheck: skipHashCheck,
            autoTMM: autoTMM,
            sequentialDownload: sequentialDownload,
            firstLastPiecePrio: firstLastPiecePrio,
            dlLimitBytesPerSec: (Int64(dlLimitKBText) ?? 0) * 1024,
            upLimitBytesPerSec: (Int64(upLimitKBText) ?? 0) * 1024
        )

        do {
            try await cli.addTorrents(req)
            if let srv = appState.servers.first(where: { $0.id == sid }) {
                AppLogger.shared.info("AddTorrent", "向 \(srv.name) 提交添加种子请求 (文件 \(torrentFiles.count) 个)")
                await appState.refreshServer(srv, reset: false)
            }
            appState.showToast("添加种子成功")
            dismiss()
        } catch {
            AppLogger.shared.error("AddTorrent", error.localizedDescription)
            appState.showToast("添加种子失败: \(error.localizedDescription)", isError: true)
        }
    }
}
