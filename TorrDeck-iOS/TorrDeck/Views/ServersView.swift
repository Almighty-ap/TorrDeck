import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

struct ServersView: View {
    @Environment(AppState.self) private var appState

    @State private var editingServer: ServerConfig? = nil
    @State private var showAddSheet: Bool = false
    @State private var serverToDelete: ServerConfig? = nil
    @State private var showCatTagManager: Bool = false
    @State private var isReorderingServer: Bool = false

    private var orderedGroupNames: [String] {
        var seen = Set<String>()
        return appState.servers.map(\.group).filter { seen.insert($0).inserted }
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if appState.servers.isEmpty {
                    GlassContentCard(cornerRadius: 22) {
                        VStack(spacing: 12) {
                            Image(systemName: "server.rack")
                                .font(.largeTitle)
                                .foregroundStyle(Color.accentColor)
                            Text("点击右上角 + 添加 qBittorrent 或 Transmission 服务器")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.center)
                            Button {
                                showAddSheet = true
                            } label: {
                                Label("添加服务器", systemImage: "plus.circle.fill")
                            }
                            .buttonStyle(.glassProminent)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 20)
                    }
                } else if appState.settings.displayGroup {
                    let grouped = Dictionary(grouping: appState.servers, by: \.group)
                    ForEach(orderedGroupNames, id: \.self) { groupName in
                        GroupSectionCard(
                            groupName: groupName,
                            servers: grouped[groupName] ?? [],
                            initiallyExpanded: appState.settings.displayGroupExpand,
                            isReordering: $isReorderingServer,
                            onSelect: { srv in
                                appState.selectedServerID = srv.id
                                appState.activeDestination = .torrents
                                Task { await appState.refreshServer(srv, reset: true) }
                            },
                            onEdit: { srv in editingServer = srv },
                            onSettings: { srv in
                                appState.selectedServerID = srv.id
                                appState.activeDestination = .serverSettings
                            },
                            onDelete: { srv in serverToDelete = srv },
                            onMoveStep: { srv, step in
                                withAnimation(.snappy(duration: 0.22)) {
                                    appState.moveServer(id: srv.id, step: step)
                                }
                            },
                            onMoveToTarget: { fromID, toID in
                                appState.moveServer(fromID: fromID, toID: toID, persist: false)
                            },
                            onCommitOrder: {
                                appState.commitServerOrder()
                            }
                        )
                    }
                } else {
                    ReorderableServerStack(
                        servers: appState.servers,
                        spacing: 12,
                        coordinateSpaceName: "servers-flat-reorder",
                        isReordering: $isReorderingServer,
                        onSelect: { srv in
                            appState.selectedServerID = srv.id
                            appState.activeDestination = .torrents
                            Task { await appState.refreshServer(srv, reset: true) }
                        },
                        onEdit: { srv in editingServer = srv },
                        onSettings: { srv in
                            appState.selectedServerID = srv.id
                            appState.activeDestination = .serverSettings
                        },
                        onMoveStep: { srv, step in
                            withAnimation(.snappy(duration: 0.22)) {
                                appState.moveServer(id: srv.id, step: step)
                            }
                        },
                        onMoveToTarget: { fromID, toID in
                            appState.moveServer(fromID: fromID, toID: toID, persist: false)
                        },
                        onCommitOrder: {
                            appState.commitServerOrder()
                        },
                        onDelete: { srv in serverToDelete = srv }
                    )
                }
            }
            .padding(14)
        }
        .scrollDisabled(isReorderingServer)
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .navigationTitle("服务器管理")
        .toolbar {
            if appState.activeServer?.type == .qbittorrent {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showCatTagManager = true
                    } label: {
                        Image(systemName: "folder.badge.gearshape")
                    }
                    .accessibilityLabel("管理分类与标签")
                }

                ToolbarSpacer(.fixed, placement: .topBarTrailing)
            }

            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    showAddSheet = true
                } label: {
                    Image(systemName: "plus")
                }
                .accessibilityLabel("添加服务器")
            }
        }
        .sheet(isPresented: $showAddSheet) {
            ServerEditorSheet(initial: ServerConfig(name: "", url: ""))
        }
        .sheet(item: $editingServer) { srv in
            ServerEditorSheet(initial: srv)
        }
        .sheet(isPresented: $showCatTagManager) {
            CategoryAndTagManagerSheet()
        }
        .alert("确认删除该服务器？", isPresented: Binding(
            get: { serverToDelete != nil },
            set: { if !$0 { serverToDelete = nil } }
        )) {
            Button("删除", role: .destructive) {
                if let srv = serverToDelete {
                    appState.deleteServer(srv)
                }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text(serverToDelete?.name ?? "")
        }
    }
}

private struct GroupSectionCard: View {
    let groupName: String
    let servers: [ServerConfig]
    let initiallyExpanded: Bool
    @Binding var isReordering: Bool
    let onSelect: (ServerConfig) -> Void
    let onEdit: (ServerConfig) -> Void
    let onSettings: (ServerConfig) -> Void
    let onDelete: (ServerConfig) -> Void
    let onMoveStep: (ServerConfig, Int) -> Void
    let onMoveToTarget: (UUID, UUID) -> Void
    let onCommitOrder: () -> Void

    @State private var expanded: Bool = true

    init(
        groupName: String,
        servers: [ServerConfig],
        initiallyExpanded: Bool,
        isReordering: Binding<Bool>,
        onSelect: @escaping (ServerConfig) -> Void,
        onEdit: @escaping (ServerConfig) -> Void,
        onSettings: @escaping (ServerConfig) -> Void,
        onDelete: @escaping (ServerConfig) -> Void,
        onMoveStep: @escaping (ServerConfig, Int) -> Void,
        onMoveToTarget: @escaping (UUID, UUID) -> Void,
        onCommitOrder: @escaping () -> Void
    ) {
        self.groupName = groupName
        self.servers = servers
        self.initiallyExpanded = initiallyExpanded
        self._isReordering = isReordering
        self.onSelect = onSelect
        self.onEdit = onEdit
        self.onSettings = onSettings
        self.onDelete = onDelete
        self.onMoveStep = onMoveStep
        self.onMoveToTarget = onMoveToTarget
        self.onCommitOrder = onCommitOrder
        _expanded = State(initialValue: initiallyExpanded)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button {
                withAnimation(.snappy) { expanded.toggle() }
            } label: {
                HStack {
                    Text(groupName)
                        .font(.subheadline.weight(.semibold))
                    Spacer()
                    Text("\(servers.count)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Image(systemName: expanded ? "chevron.down" : "chevron.right")
                        .font(.caption)
                }
                .padding(.horizontal, 6)
            }
            .buttonStyle(.plain)

            if expanded {
                ReorderableServerStack(
                    servers: servers,
                    spacing: 8,
                    coordinateSpaceName: "servers-group-reorder-\(groupName)",
                    isReordering: $isReordering,
                    onSelect: onSelect,
                    onEdit: onEdit,
                    onSettings: onSettings,
                    onMoveStep: onMoveStep,
                    onMoveToTarget: onMoveToTarget,
                    onCommitOrder: onCommitOrder,
                    onDelete: onDelete
                )
            }
        }
    }
}

private struct ReorderableServerStack: View {
    @Environment(AppState.self) private var appState

    let servers: [ServerConfig]
    let spacing: CGFloat
    let coordinateSpaceName: String
    @Binding var isReordering: Bool
    let onSelect: (ServerConfig) -> Void
    let onEdit: (ServerConfig) -> Void
    let onSettings: (ServerConfig) -> Void
    let onMoveStep: (ServerConfig, Int) -> Void
    let onMoveToTarget: (UUID, UUID) -> Void
    let onCommitOrder: () -> Void
    let onDelete: (ServerConfig) -> Void

    @State private var draggingServerID: UUID? = nil
    @State private var dragOffsetY: CGFloat = 0
    @State private var grabOffsetFromMidY: CGFloat = 0
    @State private var activeLayoutMidY: CGFloat = 0
    @State private var activeDragSlots: [ServerDragLayoutSlot] = []
    @State private var cardFrames: [UUID: CGRect] = [:]
    @State private var hasReorderedDuringDrag: Bool = false

    var body: some View {
        VStack(spacing: spacing) {
            ForEach(servers) { srv in
                let globalIdx = appState.servers.firstIndex(where: { $0.id == srv.id }) ?? 0
                let isDragging = (draggingServerID == srv.id)

                ServerItemCard(
                    server: srv,
                    connection: appState.connectionStates[srv.id] ?? .idle,
                    activeRoute: appState.activeRouteByServer[srv.id],
                    hideAddress: appState.settings.isHideAddress,
                    canDragReorder: servers.count > 1,
                    canMoveUp: globalIdx > 0,
                    canMoveDown: globalIdx < appState.servers.count - 1,
                    isDragging: isDragging,
                    dragOffsetY: isDragging ? dragOffsetY : 0,
                    coordinateSpaceName: coordinateSpaceName,
                    onFrameChange: { frame in
                        cardFrames[srv.id] = frame
                    },
                    onDragChanged: { fingerY in
                        handleDragChanged(for: srv.id, fingerY: fingerY)
                    },
                    onDragEnded: {
                        handleDragEnded(for: srv.id)
                    },
                    onSelect: { onSelect(srv) },
                    onEdit: { onEdit(srv) },
                    onSettings: { onSettings(srv) },
                    onMoveUp: { onMoveStep(srv, -1) },
                    onMoveDown: { onMoveStep(srv, 1) },
                    onDelete: { onDelete(srv) }
                )
            }
        }
        .coordinateSpace(name: coordinateSpaceName)
        .onDisappear {
            if let activeID = draggingServerID {
                handleDragEnded(for: activeID)
            }
        }
    }

    private func handleDragChanged(for serverID: UUID, fingerY: CGFloat) {
        guard servers.count > 1 else { return }

        if draggingServerID == nil {
            let slots: [ServerDragLayoutSlot] = servers.compactMap { srv in
                guard let frame = cardFrames[srv.id], frame.height > 0 else { return nil }
                return ServerDragLayoutSlot(
                    id: srv.id,
                    minY: Double(frame.minY),
                    height: Double(frame.height)
                )
            }
            guard let initialSlot = slots.first(where: { $0.id == serverID }) else { return }

            draggingServerID = serverID
            isReordering = true
            activeDragSlots = slots
            activeLayoutMidY = CGFloat(initialSlot.midY)
            grabOffsetFromMidY = fingerY - activeLayoutMidY
            dragOffsetY = 0
            hasReorderedDuringDrag = false
            triggerImpact(.medium)
            return
        }

        guard draggingServerID == serverID else { return }

        let desiredMidY = fingerY - grabOffsetFromMidY
        if let decision = TorrentEngine.evaluateServerDragReorder(
            orderedSlots: activeDragSlots,
            draggingID: serverID,
            desiredMidY: Double(desiredMidY),
            spacing: Double(spacing)
        ) {
            activeDragSlots = decision.updatedSlots
            activeLayoutMidY = CGFloat(decision.predictedMidY)
            hasReorderedDuringDrag = true
            triggerSelectionFeedback()
            withAnimation(.snappy(duration: 0.22)) {
                onMoveToTarget(serverID, decision.targetID)
                dragOffsetY = desiredMidY - activeLayoutMidY
            }
        } else {
            dragOffsetY = desiredMidY - activeLayoutMidY
        }
    }

    private func handleDragEnded(for serverID: UUID) {
        guard draggingServerID == serverID else { return }
        let shouldCommit = hasReorderedDuringDrag
        activeDragSlots = []
        hasReorderedDuringDrag = false
        isReordering = false
        withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) {
            draggingServerID = nil
            dragOffsetY = 0
        }
        if shouldCommit {
            triggerImpact(.light)
            onCommitOrder()
        }
    }

    #if canImport(UIKit)
    private func triggerImpact(_ style: UIImpactFeedbackGenerator.FeedbackStyle) {
        let generator = UIImpactFeedbackGenerator(style: style)
        generator.impactOccurred()
    }

    private func triggerSelectionFeedback() {
        let generator = UISelectionFeedbackGenerator()
        generator.selectionChanged()
    }
    #else
    private enum StubImpactStyle { case light, medium }
    private func triggerImpact(_ style: StubImpactStyle) {}
    private func triggerSelectionFeedback() {}
    #endif
}

private struct ServerItemCard: View {
    let server: ServerConfig
    let connection: ServerConnectionState
    let activeRoute: ServerEndpointRoute?
    let hideAddress: Bool
    let canDragReorder: Bool
    let canMoveUp: Bool
    let canMoveDown: Bool
    let isDragging: Bool
    let dragOffsetY: CGFloat
    let coordinateSpaceName: String
    let onFrameChange: (CGRect) -> Void
    let onDragChanged: (CGFloat) -> Void
    let onDragEnded: () -> Void
    let onSelect: () -> Void
    let onEdit: () -> Void
    let onSettings: () -> Void
    let onMoveUp: () -> Void
    let onMoveDown: () -> Void
    let onDelete: () -> Void

    @GestureState private var isHandlePressed: Bool = false

    var body: some View {
        GlassContentCard(cornerRadius: 20) {
            HStack(spacing: 10) {
                reorderHandle

                Button(action: onSelect) {
                    HStack(spacing: 12) {
                        Image(server.type.assetImageName)
                            .resizable()
                            .frame(width: 40, height: 40)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                        VStack(alignment: .leading, spacing: 4) {
                            HStack(spacing: 6) {
                                Text(server.name)
                                    .font(.headline)
                                if server.isDefault {
                                    Text("默认")
                                        .font(.caption2.bold())
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Color.accentColor.opacity(0.2), in: Capsule())
                                }
                                if connection.isConnected, server.hasLocalURL, let activeRoute {
                                    Text(activeRoute.badgeLabel)
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(activeRoute == .local ? .teal : .indigo)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background((activeRoute == .local ? Color.teal : Color.indigo).opacity(0.16), in: Capsule())
                                }
                            }
                            Text(server.displayAddress(for: activeRoute, hideAddress: hideAddress))
                                .font(.caption.monospaced())
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                            HStack(spacing: 6) {
                                Text(connection.label)
                                    .font(.caption2)
                                    .foregroundStyle(connection.isConnected ? .green : .orange)
                                if server.hasLocalURL {
                                    Text("双线路")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                                if !server.customHeaders.isEmpty {
                                    Text("Header ×\(server.customHeaders.count)")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                                if server.allowInvalidTLS {
                                    Text("自签TLS")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }

                        Spacer(minLength: 4)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(isDragging)

                Menu {
                    Button("进入种子列表", systemImage: "arrow.right.circle", action: onSelect)
                    Button("编辑服务器", systemImage: "pencil", action: onEdit)
                    Button("服务器设置", systemImage: "slider.horizontal.3", action: onSettings)
                    if canMoveUp || canMoveDown {
                        Divider()
                        if canMoveUp {
                            Button("上移一位", systemImage: "arrow.up", action: onMoveUp)
                        }
                        if canMoveDown {
                            Button("下移一位", systemImage: "arrow.down", action: onMoveDown)
                        }
                    }
                    Divider()
                    Button("删除服务器", systemImage: "trash", role: .destructive, action: onDelete)
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .font(.title3)
                        .frame(width: 32, height: 40)
                        .contentShape(Rectangle())
                }
                .disabled(isDragging)
            }
        }
        .onGeometryChange(for: CGRect.self) { proxy in
            proxy.frame(in: .named(coordinateSpaceName))
        } action: { frame in
            onFrameChange(frame)
        }
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .strokeBorder(Color.accentColor.opacity(isDragging ? 0.55 : 0), lineWidth: 1.5)
        )
        .scaleEffect(isDragging ? 1.02 : 1.0)
        .shadow(color: .black.opacity(isDragging ? 0.16 : 0), radius: isDragging ? 14 : 0, y: isDragging ? 6 : 0)
        .offset(y: dragOffsetY)
        .zIndex(isDragging ? 100 : 0)
        .animation(.snappy(duration: 0.18), value: isDragging)
    }

    private var reorderHandle: some View {
        Image(systemName: "line.3.horizontal")
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(isDragging ? Color.accentColor : .secondary)
            .frame(width: 34, height: 44)
            .background(
                (isDragging ? Color.accentColor.opacity(0.16) : Color.primary.opacity(0.06)),
                in: RoundedRectangle(cornerRadius: 9, style: .continuous)
            )
            .opacity(canDragReorder ? 1 : 0.35)
            .contentShape(Rectangle())
            .accessibilityLabel("按住上下拖动调整顺序")
            .highPriorityGesture(
                DragGesture(minimumDistance: 0, coordinateSpace: .named(coordinateSpaceName))
                    .updating($isHandlePressed) { _, state, _ in
                        state = true
                    }
                    .onChanged { value in
                        guard canDragReorder else { return }
                        onDragChanged(value.location.y)
                    }
                    .onEnded { _ in
                        onDragEnded()
                    }
            )
            .onChange(of: isHandlePressed) { _, pressed in
                if !pressed, isDragging {
                    onDragEnded()
                }
            }
    }
}

struct ServerEditorSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var draft: ServerConfig
    @State private var isTesting: Bool = false
    @State private var testResultLines: [(text: String, isSuccess: Bool)] = []
    @State private var isAdvancedExpanded: Bool = false

    init(initial: ServerConfig) {
        _draft = State(initialValue: initial)
        _isAdvancedExpanded = State(
            initialValue: initial.allowInvalidTLS || !initial.customHeaders.isEmpty
        )
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("服务器类型") {
                    Picker("客户端类型", selection: $draft.type) {
                        ForEach(ServerType.allCases) { type in
                            Text(type.displayName).tag(type)
                        }
                    }
                    .pickerStyle(.segmented)
                }

                Section {
                    TextField("服务器名称", text: $draft.name)
                    TextField("主地址 / 公网地址（如 https://qb.example.com）", text: $draft.url)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                    TextField("局域网首选地址（可选，如 http://192.168.1.10:8080）", text: $draft.localURL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                    if !draft.localURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Toggle("局域网优先连接（不可达自动切主地址）", isOn: $draft.preferLocalURL)
                    }
                    TextField("用户名", text: $draft.username)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("密码", text: $draft.password)
                } header: {
                    Text("连接配置")
                } footer: {
                    if !draft.localURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text("Wi-Fi / VPN 下优先探测局域网地址，超时自动回退公网主地址；纯蜂窝流量将直连主地址。")
                    }
                }

                Section("高级网络与反代") {
                    DisclosureGroup("自签证书与自定义请求头", isExpanded: $isAdvancedExpanded) {
                        Toggle("允许自签 HTTPS 证书（仅限本服务器）", isOn: $draft.allowInvalidTLS)

                        VStack(alignment: .leading, spacing: 8) {
                            Text("快捷模板")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                            HStack(spacing: 8) {
                                Button("+ Cloudflare Access") {
                                    appendCloudflareAccessPreset()
                                }
                                .font(.caption)
                                .buttonStyle(.bordered)

                                Button("+ Bearer") {
                                    draft.customHeaders.append(
                                        ServerCustomHeader(key: "Authorization", value: "Bearer ", isSensitive: true, scope: .remoteOnly)
                                    )
                                }
                                .font(.caption)
                                .buttonStyle(.bordered)

                                Button("+ 自定义") {
                                    draft.customHeaders.append(
                                        ServerCustomHeader(key: "", value: "", isSensitive: false, scope: .all)
                                    )
                                }
                                .font(.caption)
                                .buttonStyle(.bordered)
                            }
                        }
                        .padding(.vertical, 4)

                        if draft.hasTransmissionAuthConflict {
                            Label(
                                "已同时配置 Transmission 账号密码与自定义 Authorization 请求头，生效线路将优先使用自定义 Authorization。",
                                systemImage: "exclamationmark.triangle.fill"
                            )
                            .font(.caption)
                            .foregroundStyle(.orange)
                        }

                        ForEach($draft.customHeaders) { $header in
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    TextField("Header 名称（如 CF-Access-Client-Id）", text: $header.key)
                                        .textInputAutocapitalization(.never)
                                        .autocorrectionDisabled()
                                        .font(.subheadline.monospaced())
                                    Button(role: .destructive) {
                                        let targetID = header.id
                                        draft.customHeaders.removeAll { $0.id == targetID }
                                    } label: {
                                        Image(systemName: "trash")
                                            .font(.caption)
                                    }
                                    .buttonStyle(.borderless)
                                }

                                if header.isSensitive {
                                    SecureField("Header 值（加密存入 Keychain）", text: $header.value)
                                        .textInputAutocapitalization(.never)
                                        .autocorrectionDisabled()
                                        .font(.subheadline.monospaced())
                                } else {
                                    TextField("Header 值", text: $header.value)
                                        .textInputAutocapitalization(.never)
                                        .autocorrectionDisabled()
                                        .font(.subheadline.monospaced())
                                }

                                HStack {
                                    Picker("生效线路", selection: $header.scope) {
                                        ForEach(HeaderScope.allCases) { scope in
                                            Text(scope.displayName).tag(scope)
                                        }
                                    }
                                    .pickerStyle(.menu)
                                    .labelsHidden()

                                    Spacer()

                                    Toggle("敏感", isOn: $header.isSensitive)
                                        .labelsHidden()
                                    Text("敏感加密")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .padding(.vertical, 4)
                        }
                    }
                }

                Section("分组与默认") {
                    TextField("请输入分组名称", text: $draft.group)
                    Toggle("设为默认服务器", isOn: $draft.isDefault)
                }

                Section {
                    Button {
                        Task { await runConnectionTest() }
                    } label: {
                        HStack {
                            Text(draft.hasLocalURL ? "测试双线路连接" : "测试连接")
                            Spacer()
                            if isTesting {
                                ProgressView()
                            }
                        }
                    }
                    .disabled(isTesting || draft.url.trimmingCharacters(in: .whitespaces).isEmpty)

                    ForEach(Array(testResultLines.enumerated()), id: \.offset) { _, line in
                        Text(line.text)
                            .font(.caption)
                            .foregroundStyle(line.isSuccess ? .green : .red)
                    }
                }
            }
            .navigationTitle(draft.name.isEmpty ? "添加服务器" : "编辑服务器")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        let trimmedName = draft.name.trimmingCharacters(in: .whitespacesAndNewlines)
                        let trimmedUrl = draft.url.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !trimmedName.isEmpty else {
                            appState.showToast("请输入服务器名称", isError: true)
                            return
                        }
                        guard !trimmedUrl.isEmpty else {
                            appState.showToast("请输入地址", isError: true)
                            return
                        }
                        draft.name = trimmedName
                        draft.url = trimmedUrl
                        draft.localURL = draft.localURL.trimmingCharacters(in: .whitespacesAndNewlines)
                        draft.customHeaders = draft.customHeaders.compactMap { header in
                            let cleanKey = header.key.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !cleanKey.isEmpty else { return nil }
                            return ServerCustomHeader(
                                id: header.id,
                                key: cleanKey,
                                value: header.value,
                                isSensitive: header.isSensitive,
                                scope: header.scope
                            )
                        }
                        appState.saveServer(draft)
                        dismiss()
                    }
                }
            }
        }
    }

    private func appendCloudflareAccessPreset() {
        let existingKeys = Set(draft.customHeaders.map { $0.key.lowercased() })
        if !existingKeys.contains("cf-access-client-id") {
            draft.customHeaders.append(
                ServerCustomHeader(key: "CF-Access-Client-Id", value: "", isSensitive: true, scope: .remoteOnly)
            )
        }
        if !existingKeys.contains("cf-access-client-secret") {
            draft.customHeaders.append(
                ServerCustomHeader(key: "CF-Access-Client-Secret", value: "", isSensitive: true, scope: .remoteOnly)
            )
        }
    }

    private func probeEndpoint(_ route: ServerEndpointRoute, config: ServerConfig) async -> (text: String, isSuccess: Bool) {
        let cli = AppState.makeClient(for: config)
        let start = ContinuousClock.now
        let routePrefix = draft.hasLocalURL ? "[\(route.badgeLabel)] " : ""
        do {
            let ver = try await cli.testConnection()
            let elapsed = start.duration(to: .now)
            let ms = Int(elapsed.components.seconds * 1000) + Int(elapsed.components.attoseconds / 1_000_000_000_000_000)
            let formattedVer = Formatters.serverVersion(ver)
            if formattedVer.isEmpty {
                return ("\(routePrefix)连接成功 (\(ms)ms)", true)
            }
            return ("\(routePrefix)连接成功 · \(formattedVer) (\(ms)ms)", true)
        } catch {
            return ("\(routePrefix)连接失败: \(error.localizedDescription)", false)
        }
    }

    private func runConnectionTest() async {
        isTesting = true
        testResultLines = []
        defer { isTesting = false }

        let label = draft.name.isEmpty ? draft.url : draft.name
        let localCfg = draft.probeConfig(for: .local)
        let remoteCfg = draft.probeConfig(for: .remote)

        var results: [(text: String, isSuccess: Bool)] = []
        if let localCfg, let remoteCfg {
            async let localRes = probeEndpoint(.local, config: localCfg)
            async let remoteRes = probeEndpoint(.remote, config: remoteCfg)
            let (l, r) = await (localRes, remoteRes)
            results = [l, r]
        } else if let remoteCfg {
            results = [await probeEndpoint(.remote, config: remoteCfg)]
        }

        testResultLines = results
        let summary = results.map(\.text).joined(separator: " | ")
        if results.contains(where: \.isSuccess) {
            AppLogger.shared.info("Test[\(label)]", summary)
        } else {
            AppLogger.shared.error("Test[\(label)]", summary)
        }
    }
}

struct CategoryAndTagManagerSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var newCatName: String = ""
    @State private var newCatPath: String = ""
    @State private var newTagsInput: String = ""

    var body: some View {
        NavigationStack {
            List {
                Section("创建分类") {
                    TextField("分类名称", text: $newCatName)
                    TextField("保存路径 (可选)", text: $newCatPath)
                        .textInputAutocapitalization(.never)
                    Button("添加分类") {
                        Task {
                            guard let srv = appState.activeServer, let cli = appState.client(for: srv.id) else { return }
                            do {
                                try await cli.createCategory(name: newCatName, savePath: newCatPath)
                                AppLogger.shared.info("Category", "创建分类: \(newCatName)")
                                await appState.refreshServer(srv, reset: false)
                                newCatName = ""
                                newCatPath = ""
                                appState.showToast("已创建分类")
                            } catch {
                                AppLogger.shared.error("Category", "创建分类失败: \(error.localizedDescription)")
                                appState.showToast("创建分类失败: \(error.localizedDescription)", isError: true)
                            }
                        }
                    }
                    .disabled(newCatName.trimmingCharacters(in: .whitespaces).isEmpty)
                }

                if !appState.scopedCategories.isEmpty {
                    Section("现有分类") {
                        ForEach(appState.scopedCategories) { cat in
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(cat.name)
                                    if !cat.savePath.isEmpty {
                                        Text(cat.savePath)
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                                Spacer()
                                Button(role: .destructive) {
                                    Task {
                                        guard let srv = appState.activeServer, let cli = appState.client(for: srv.id) else { return }
                                        do {
                                            try await cli.removeCategories([cat.name])
                                            AppLogger.shared.info("Category", "删除分类: \(cat.name)")
                                            await appState.refreshServer(srv, reset: false)
                                            appState.showToast("已删除所选分类")
                                        } catch {
                                            AppLogger.shared.error("Category", "删除分类失败: \(error.localizedDescription)")
                                            appState.showToast("删除分类失败: \(error.localizedDescription)", isError: true)
                                        }
                                    }
                                } label: {
                                    Image(systemName: "trash")
                                }
                            }
                        }
                    }
                }

                Section("创建标签 (多个使用英文逗号 , 分隔)") {
                    TextField("标签1, 标签2", text: $newTagsInput)
                    Button("添加标签") {
                        let tags = newTagsInput.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                        Task {
                            guard let srv = appState.activeServer, let cli = appState.client(for: srv.id) else { return }
                            do {
                                try await cli.createTags(tags)
                                AppLogger.shared.info("Tag", "创建标签: \(tags.joined(separator: ", "))")
                                await appState.refreshServer(srv, reset: false)
                                newTagsInput = ""
                                appState.showToast("已创建标签")
                            } catch {
                                AppLogger.shared.error("Tag", "创建标签失败: \(error.localizedDescription)")
                                appState.showToast("创建标签失败: \(error.localizedDescription)", isError: true)
                            }
                        }
                    }
                    .disabled(newTagsInput.trimmingCharacters(in: .whitespaces).isEmpty)
                }

                if !appState.scopedTags.isEmpty {
                    Section("现有标签") {
                        ForEach(appState.scopedTags, id: \.self) { tag in
                            HStack {
                                Text(tag)
                                Spacer()
                                Button(role: .destructive) {
                                    Task {
                                        guard let srv = appState.activeServer, let cli = appState.client(for: srv.id) else { return }
                                        do {
                                            try await cli.deleteTags([tag])
                                            AppLogger.shared.info("Tag", "删除标签: \(tag)")
                                            await appState.refreshServer(srv, reset: false)
                                            appState.showToast("已删除标签")
                                        } catch {
                                            AppLogger.shared.error("Tag", "删除标签失败: \(error.localizedDescription)")
                                            appState.showToast("删除标签失败: \(error.localizedDescription)", isError: true)
                                        }
                                    }
                                } label: {
                                    Image(systemName: "trash")
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("管理分类与标签")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}
