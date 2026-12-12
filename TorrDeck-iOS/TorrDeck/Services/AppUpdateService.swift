import Foundation

struct GitHubReleaseInfo: Equatable, Sendable {
    let tagName: String
    let name: String
    let body: String
    let htmlURL: URL
    let publishedAt: String?
    let ipaDownloadURL: URL?

    var displayTitle: String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? tagName : trimmed
    }
}

enum AppUpdateCheckResult: Equatable, Sendable {
    case upToDate(currentVersion: String, latestTag: String)
    case updateAvailable(currentVersion: String, release: GitHubReleaseInfo)
    case noReleasesYet(currentVersion: String)
}

enum AppUpdateCheckError: LocalizedError, Sendable {
    case rateLimited
    case invalidResponse(Int)
    case decodingFailed
    case network(String)

    var errorDescription: String? {
        switch self {
        case .rateLimited:
            "GitHub API 访问受限，请稍后重试或直接前往仓库查看"
        case .invalidResponse(let code):
            "检查更新失败（HTTP \(code)）"
        case .decodingFailed:
            "解析发行版本信息失败"
        case .network(let msg):
            "网络连接失败：\(msg)"
        }
    }
}

enum AppUpdateService {
    static let repositoryOwner = "Almighty-ap"
    static let repositoryName = "TorrDeck"
    static let repositoryPath = "\(repositoryOwner)/\(repositoryName)"
    static let repositoryURL = URL(string: "https://github.com/\(repositoryOwner)/\(repositoryName)")!
    static let releasesPageURL = URL(string: "https://github.com/\(repositoryOwner)/\(repositoryName)/releases")!
    static let latestReleaseAPIURL = URL(string: "https://api.github.com/repos/\(repositoryOwner)/\(repositoryName)/releases/latest")!

    static var currentAppVersion: String {
        let raw = (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if let raw, !raw.isEmpty {
            return raw
        }
        return "1.0.1"
    }

    static var formattedCurrentVersion: String {
        Formatters.serverVersion(currentAppVersion)
    }

    /// 语义化版本号比较：支持 `v1.2.3`、`1.2`、`1.2.0-beta.1` 等常见 GitHub tag 格式。
    static func compareVersions(_ lhs: String, _ rhs: String) -> ComparisonResult {
        let left = parseVersion(lhs)
        let right = parseVersion(rhs)

        let maxCount = max(left.numbers.count, right.numbers.count)
        for idx in 0..<maxCount {
            let l = idx < left.numbers.count ? left.numbers[idx] : 0
            let r = idx < right.numbers.count ? right.numbers[idx] : 0
            if l < r { return .orderedAscending }
            if l > r { return .orderedDescending }
        }

        switch (left.prerelease, right.prerelease) {
        case (nil, nil):
            return .orderedSame
        case (nil, .some):
            return .orderedDescending
        case (.some, nil):
            return .orderedAscending
        case (.some(let lp), .some(let rp)):
            return lp.localizedStandardCompare(rp)
        }
    }

    static func parseLatestReleaseJSON(_ data: Data) throws -> GitHubReleaseInfo {
        struct RawAsset: Decodable {
            let name: String
            let browserDownloadURL: String

            enum CodingKeys: String, CodingKey {
                case name
                case browserDownloadURL = "browser_download_url"
            }
        }

        struct RawRelease: Decodable {
            let tagName: String
            let name: String?
            let body: String?
            let htmlURL: String
            let publishedAt: String?
            let assets: [RawAsset]?

            enum CodingKeys: String, CodingKey {
                case tagName = "tag_name"
                case name
                case body
                case htmlURL = "html_url"
                case publishedAt = "published_at"
                case assets
            }
        }

        guard let raw = try? JSONDecoder().decode(RawRelease.self, from: data),
              let pageURL = URL(string: raw.htmlURL) else {
            throw AppUpdateCheckError.decodingFailed
        }

        let ipaURL = raw.assets?
            .first(where: { $0.name.lowercased().hasSuffix(".ipa") })
            .flatMap { URL(string: $0.browserDownloadURL) }

        return GitHubReleaseInfo(
            tagName: raw.tagName.trimmingCharacters(in: .whitespacesAndNewlines),
            name: raw.name ?? raw.tagName,
            body: (raw.body ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
            htmlURL: pageURL,
            publishedAt: raw.publishedAt,
            ipaDownloadURL: ipaURL
        )
    }

    static func evaluate(release: GitHubReleaseInfo, currentVersion: String) -> AppUpdateCheckResult {
        if compareVersions(release.tagName, currentVersion) == .orderedDescending {
            return .updateAvailable(currentVersion: currentVersion, release: release)
        }
        return .upToDate(currentVersion: currentVersion, latestTag: release.tagName)
    }

    static func checkForUpdates(
        currentVersion: String = currentAppVersion,
        session: URLSession = .shared
    ) async throws -> AppUpdateCheckResult {
        var request = URLRequest(url: latestReleaseAPIURL)
        request.httpMethod = "GET"
        request.timeoutInterval = 12
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        request.setValue("2022-11-28", forHTTPHeaderField: "X-GitHub-Api-Version")
        request.setValue("TorrDeck-iOS/\(currentVersion)", forHTTPHeaderField: "User-Agent")

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch {
            throw AppUpdateCheckError.network(error.localizedDescription)
        }

        guard let http = response as? HTTPURLResponse else {
            throw AppUpdateCheckError.invalidResponse(-1)
        }

        switch http.statusCode {
        case 200:
            let release = try parseLatestReleaseJSON(data)
            return evaluate(release: release, currentVersion: currentVersion)
        case 404:
            return .noReleasesYet(currentVersion: currentVersion)
        case 403, 429:
            throw AppUpdateCheckError.rateLimited
        default:
            throw AppUpdateCheckError.invalidResponse(http.statusCode)
        }
    }

    private struct ParsedVersion {
        let numbers: [Int]
        let prerelease: String?
    }

    private static func parseVersion(_ raw: String) -> ParsedVersion {
        var cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.lowercased().hasPrefix("v") {
            cleaned.removeFirst()
        }
        if let plusIdx = cleaned.firstIndex(of: "+") {
            cleaned = String(cleaned[..<plusIdx])
        }
        let corePart: String
        let prePart: String?
        if let dashIdx = cleaned.firstIndex(of: "-") {
            corePart = String(cleaned[..<dashIdx])
            let tail = String(cleaned[cleaned.index(after: dashIdx)...])
            prePart = tail.isEmpty ? nil : tail
        } else {
            corePart = cleaned
            prePart = nil
        }

        let nums = corePart.split(separator: ".").map { segment -> Int in
            let digits = segment.prefix { $0.isNumber }
            return Int(digits) ?? 0
        }
        return ParsedVersion(numbers: nums.isEmpty ? [0] : nums, prerelease: prePart)
    }
}
