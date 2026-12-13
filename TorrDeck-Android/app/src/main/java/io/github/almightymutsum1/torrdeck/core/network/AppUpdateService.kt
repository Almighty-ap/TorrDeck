package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.BuildConfig
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.max

data class GitHubReleaseInfo(
    val tagName: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val publishedAt: String?,
    val apkDownloadUrl: String?
) {
    val displayTitle: String
        get() {
            val trimmed = name.trim()
            return trimmed.ifEmpty { tagName }
        }
}

sealed class AppUpdateCheckResult {
    data class UpToDate(val currentVersion: String, val latestTag: String) : AppUpdateCheckResult()
    data class UpdateAvailable(val currentVersion: String, val release: GitHubReleaseInfo) : AppUpdateCheckResult()
    data class NoReleasesYet(val currentVersion: String) : AppUpdateCheckResult()
}

sealed class AppUpdateCheckError(override val message: String) : Exception(message) {
    data object RateLimited : AppUpdateCheckError("GitHub API 访问受限，请稍后重试或直接前往仓库查看")
    data class InvalidResponse(val code: Int) : AppUpdateCheckError("检查更新失败（HTTP $code）")
    data object DecodingFailed : AppUpdateCheckError("解析发行版本信息失败")
    data class Network(val detail: String) : AppUpdateCheckError("网络连接失败：$detail")
}

object AppUpdateService {
    const val REPOSITORY_OWNER = "Almighty-ap"
    const val REPOSITORY_NAME = "TorrDeck"
    const val REPOSITORY_PATH = "$REPOSITORY_OWNER/$REPOSITORY_NAME"
    const val REPOSITORY_URL = "https://github.com/$REPOSITORY_OWNER/$REPOSITORY_NAME"
    const val RELEASES_PAGE_URL = "https://github.com/$REPOSITORY_OWNER/$REPOSITORY_NAME/releases"
    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$REPOSITORY_OWNER/$REPOSITORY_NAME/releases/latest"

    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    val currentAppVersion: String
        get() = BuildConfig.VERSION_NAME.trim().ifEmpty { "1.0.1" }

    val formattedCurrentVersion: String
        get() = Formatters.serverVersion(currentAppVersion)

    @Serializable
    private data class RawAsset(
        val name: String,
        @SerialName("browser_download_url")
        val browserDownloadUrl: String
    )

    @Serializable
    private data class RawRelease(
        @SerialName("tag_name")
        val tagName: String,
        val name: String? = null,
        val body: String? = null,
        @SerialName("html_url")
        val htmlUrl: String,
        @SerialName("published_at")
        val publishedAt: String? = null,
        val assets: List<RawAsset>? = null
    )

    /**
     * SemVer comparison supporting common GitHub tag formats such as
     * `v1.2.3`, `1.2`, `1.2.0-beta.1`, and `+build` metadata.
     * Returns negative if lhs < rhs, 0 if equal, positive if lhs > rhs.
     */
    fun compareVersions(lhs: String, rhs: String): Int {
        val left = parseVersion(lhs)
        val right = parseVersion(rhs)

        val maxCount = max(left.numbers.size, right.numbers.size)
        for (idx in 0 until maxCount) {
            val l = if (idx < left.numbers.size) left.numbers[idx] else 0
            val r = if (idx < right.numbers.size) right.numbers[idx] else 0
            if (l != r) return l.compareTo(r)
        }

        val lp = left.prerelease
        val rp = right.prerelease
        return when {
            lp == null && rp == null -> 0
            lp == null && rp != null -> 1
            lp != null && rp == null -> -1
            else -> naturalCompare(lp!!, rp!!)
        }
    }

    fun parseLatestReleaseJson(jsonText: String): GitHubReleaseInfo {
        val raw = try {
            TorrDeckJson.compact.decodeFromString(RawRelease.serializer(), jsonText)
        } catch (_: Exception) {
            throw AppUpdateCheckError.DecodingFailed
        }

        val htmlUrl = raw.htmlUrl.trim()
        if (!isValidHttpUrl(htmlUrl)) {
            throw AppUpdateCheckError.DecodingFailed
        }

        val apkUrl = raw.assets
            ?.firstOrNull { it.name.trim().lowercase().endsWith(".apk") }
            ?.browserDownloadUrl
            ?.trim()
            ?.takeIf { isValidHttpUrl(it) }

        val cleanTag = raw.tagName.trim()
        if (cleanTag.isEmpty()) {
            throw AppUpdateCheckError.DecodingFailed
        }

        return GitHubReleaseInfo(
            tagName = cleanTag,
            name = raw.name ?: cleanTag,
            body = (raw.body ?: "").trim(),
            htmlUrl = htmlUrl,
            publishedAt = raw.publishedAt,
            apkDownloadUrl = apkUrl
        )
    }

    fun evaluate(release: GitHubReleaseInfo, currentVersion: String): AppUpdateCheckResult {
        return if (compareVersions(release.tagName, currentVersion) > 0) {
            AppUpdateCheckResult.UpdateAvailable(currentVersion = currentVersion, release = release)
        } else {
            AppUpdateCheckResult.UpToDate(currentVersion = currentVersion, latestTag = release.tagName)
        }
    }

    suspend fun checkForUpdates(
        currentVersion: String = currentAppVersion,
        client: OkHttpClient = defaultHttpClient,
        apiUrl: String = LATEST_RELEASE_API_URL,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): AppUpdateCheckResult = withContext(ioDispatcher) {
        val request = Request.Builder()
            .url(apiUrl)
            .get()
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "TorrDeck-Android/$currentVersion")
            .build()

        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw AppUpdateCheckError.Network(e.message ?: "网络请求异常")
        } catch (e: Exception) {
            throw AppUpdateCheckError.Network(e.message ?: "网络请求异常")
        }

        response.use { resp ->
            when (resp.code) {
                200 -> {
                    val bodyText = resp.body?.string() ?: throw AppUpdateCheckError.DecodingFailed
                    val release = parseLatestReleaseJson(bodyText)
                    evaluate(release = release, currentVersion = currentVersion)
                }
                404 -> AppUpdateCheckResult.NoReleasesYet(currentVersion = currentVersion)
                403, 429 -> throw AppUpdateCheckError.RateLimited
                else -> throw AppUpdateCheckError.InvalidResponse(resp.code)
            }
        }
    }

    private data class ParsedVersion(
        val numbers: List<Int>,
        val prerelease: String?
    )

    private fun parseVersion(raw: String): ParsedVersion {
        var cleaned = raw.trim()
        if (cleaned.startsWith("v", ignoreCase = true)) {
            cleaned = cleaned.drop(1)
        }
        val plusIdx = cleaned.indexOf('+')
        if (plusIdx >= 0) {
            cleaned = cleaned.substring(0, plusIdx)
        }
        val dashIdx = cleaned.indexOf('-')
        val corePart: String
        val prePart: String?
        if (dashIdx >= 0) {
            corePart = cleaned.substring(0, dashIdx)
            val tail = cleaned.substring(dashIdx + 1)
            prePart = tail.ifEmpty { null }
        } else {
            corePart = cleaned
            prePart = null
        }

        val nums = corePart
            .split('.')
            .filter { it.isNotEmpty() }
            .map { segment ->
                val digits = segment.takeWhile { it.isDigit() }
                digits.toIntOrNull() ?: 0
            }

        return ParsedVersion(
            numbers = nums.ifEmpty { listOf(0) },
            prerelease = prePart
        )
    }

    private fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val startA = i
                while (i < a.length && a[i].isDigit()) i++
                val startB = j
                while (j < b.length && b[j].isDigit()) j++
                val numA = a.substring(startA, i).toBigInteger()
                val numB = b.substring(startB, j).toBigInteger()
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        return (a.length - i).compareTo(b.length - j)
    }

    private fun isValidHttpUrl(url: String): Boolean {
        val lower = url.lowercase()
        return (lower.startsWith("https://") || lower.startsWith("http://")) && url.length > 10
    }
}
