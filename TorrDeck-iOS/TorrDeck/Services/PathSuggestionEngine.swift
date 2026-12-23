import Foundation

/// 智能保存路径推荐引擎（无状态纯函数，合并分类、添加预设与现有种子高频路径）
enum PathSuggestionEngine {
    struct PathSuggestion: Identifiable, Hashable, Sendable {
        var id: String { path }
        let path: String
        let torrentCount: Int
        let sourceLabel: String
    }

    private struct PathAccumulator {
        let path: String
        var torrentCount: Int = 0
        var hasPreset: Bool = false
        var hasCategory: Bool = false

        var isCurated: Bool {
            hasPreset || hasCategory
        }

        var sourceLabel: String {
            switch (hasPreset, hasCategory) {
            case (true, true): "预设 · 分类"
            case (true, false): "预设"
            case (false, true): "分类"
            case (false, false): "常用"
            }
        }
    }

    /// 规范化保存路径：裁剪空白与多余尾部 `/` / `\`，但保留 POSIX 根 `/` 与 Windows 盘符根（如 `C:\`、`C:/`）。
    static func normalizePath(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }

        // Windows 盘符路径（例如 C:\、C:/、D:\Downloads\）
        let chars = Array(trimmed)
        if chars.count >= 3,
           chars[0].isASCII && chars[0].isLetter,
           chars[1] == ":",
           (chars[2] == "\\" || chars[2] == "/") {
            let rootPrefix = String(chars[0...2])
            var rest = String(chars[3...])
            while rest.hasSuffix("\\") || rest.hasSuffix("/") {
                rest.removeLast()
            }
            return rest.isEmpty ? rootPrefix : rootPrefix + rest
        }

        // POSIX 根路径（"/" 或 "///"）
        if trimmed.allSatisfy({ $0 == "/" }) {
            return "/"
        }

        // 其余 POSIX / UNC 路径：剥离多余尾部路径分隔符，但至少保留 1 个字符
        var normalized = trimmed
        while normalized.count > 1, (normalized.hasSuffix("/") || normalized.hasSuffix("\\")) {
            normalized.removeLast()
        }
        return normalized
    }

    /// 计算去重并排序后的保存路径建议列表。
    /// - Parameters:
    ///   - torrents: 当前种子列表（若 `serverId` 为合法 UUID，会自动按对应服务器过滤）
    ///   - categories: 服务端分类列表（提供分类默认保存路径）
    ///   - presets: 用户保存的添加任务预设（按 `serverId` 过滤全局或匹配服务器的预设）
    ///   - serverId: 目标服务器 ID 字符串（nil 表示不限定服务器）
    ///   - limit: 返回条数上限，默认 12
    static func computeSuggestions(
        torrents: [TorrentItem],
        categories: [TorrentCategory] = [],
        presets: [AddTorrentPreset] = [],
        serverId: String? = nil,
        limit: Int = 12
    ) -> [PathSuggestion] {
        guard limit > 0 else { return [] }

        let trimmedServerId = serverId?.trimmingCharacters(in: .whitespacesAndNewlines)
        let targetServerId = (trimmedServerId?.isEmpty == false) ? trimmedServerId : nil
        let targetServerUUID = targetServerId.flatMap(UUID.init(uuidString:))

        var table: [String: PathAccumulator] = [:]
        table.reserveCapacity(categories.count + presets.count + 16)

        for torrent in torrents {
            if let targetServerUUID, torrent.serverID != targetServerUUID {
                continue
            }
            let normalized = normalizePath(torrent.savePath)
            guard !normalized.isEmpty else { continue }
            var acc = table[normalized] ?? PathAccumulator(path: normalized)
            acc.torrentCount += 1
            table[normalized] = acc
        }

        for category in categories {
            let normalized = normalizePath(category.savePath)
            guard !normalized.isEmpty else { continue }
            var acc = table[normalized] ?? PathAccumulator(path: normalized)
            acc.hasCategory = true
            table[normalized] = acc
        }

        for preset in presets {
            if let targetServerId,
               let presetServerId = preset.serverId?.trimmingCharacters(in: .whitespacesAndNewlines),
               !presetServerId.isEmpty,
               presetServerId.caseInsensitiveCompare(targetServerId) != .orderedSame {
                continue
            }
            let normalized = normalizePath(preset.savePath)
            guard !normalized.isEmpty else { continue }
            var acc = table[normalized] ?? PathAccumulator(path: normalized)
            acc.hasPreset = true
            table[normalized] = acc
        }

        guard !table.isEmpty else { return [] }

        let sorted = table.values.sorted { lhs, rhs in
            if lhs.isCurated != rhs.isCurated {
                return lhs.isCurated
            }
            if lhs.torrentCount != rhs.torrentCount {
                return lhs.torrentCount > rhs.torrentCount
            }
            if lhs.hasPreset != rhs.hasPreset {
                return lhs.hasPreset
            }
            return lhs.path < rhs.path
        }

        return sorted.prefix(limit).map { acc in
            PathSuggestion(
                path: acc.path,
                torrentCount: acc.torrentCount,
                sourceLabel: acc.sourceLabel
            )
        }
    }
}

typealias PathSuggestion = PathSuggestionEngine.PathSuggestion
