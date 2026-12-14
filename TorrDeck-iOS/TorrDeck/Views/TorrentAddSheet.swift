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

    var body: some View {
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
                            if !newValue.isEmpty && autoTMM {
                                autoTMM = false
                            }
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
                if !appState.pendingMagnetOrURLText.isEmpty {
                    urlsText = appState.pendingMagnetOrURLText
                    appState.pendingMagnetOrURLText = ""
                }
                if !appState.pendingTorrentFiles.isEmpty {
                    torrentFiles = appState.pendingTorrentFiles
                    appState.pendingTorrentFiles = []
                }
            }
        }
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
