package io.github.almightymutsum1.torrdeck.e2e

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import io.github.almightymutsum1.torrdeck.MainActivity
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.TorrDeckApplication
import io.github.almightymutsum1.torrdeck.widget.TorrDeckOverviewWidgetReceiver
import io.github.almightymutsum1.torrdeck.widget.TorrDeckServerWidgetReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManifestAndPackagingE2ETest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun f01_t1_01_manifestDeclaresSdk29To35AndApplicationId() {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(context.packageName, 0)
        val appInfo = pkgInfo.applicationInfo!!
        assertEquals("io.github.almightymutsum1.torrdeck", pkgInfo.packageName)
        assertEquals(29, appInfo.minSdkVersion)
        assertEquals(35, appInfo.targetSdkVersion)
        assertTrue(context.applicationContext is TorrDeckApplication)
    }

    @Test
    fun f01_t1_02_manifestRegistersDeepLinkSchemes() {
        val pm = context.packageManager

        val magnetIntent = Intent(Intent.ACTION_VIEW, Uri.parse("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567")).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val magnetMatches = pm.queryIntentActivities(magnetIntent, 0)
        assertTrue(
            "MainActivity must resolve magnet:// ACTION_VIEW",
            magnetMatches.any { it.activityInfo.name == MainActivity::class.java.name }
        )

        val torrdeckIntent = Intent(Intent.ACTION_VIEW, Uri.parse("torrdeck://overview")).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val torrdeckMatches = pm.queryIntentActivities(torrdeckIntent, 0)
        assertTrue(
            "MainActivity must resolve torrdeck:// ACTION_VIEW",
            torrdeckMatches.any { it.activityInfo.name == MainActivity::class.java.name }
        )
    }

    @Test
    fun f01_t1_03_manifestRegistersTorrentMimeAndExtension() {
        val pm = context.packageManager
        val mimeIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("file:///tmp/test.torrent"), "application/x-bittorrent")
            addCategory(Intent.CATEGORY_DEFAULT)
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val mimeMatches = pm.queryIntentActivities(mimeIntent, 0)
        assertTrue(
            "MainActivity must resolve application/x-bittorrent",
            mimeMatches.any { it.activityInfo.name == MainActivity::class.java.name }
        )

        val extIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("file:///tmp/sample.torrent"), "application/octet-stream")
            addCategory(Intent.CATEGORY_DEFAULT)
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val extMatches = pm.queryIntentActivities(extIntent, 0)
        assertTrue(
            "MainActivity must resolve .torrent path pattern",
            extMatches.any { it.activityInfo.name == MainActivity::class.java.name }
        )

        val providerInfo = pm.resolveContentProvider("${context.packageName}.fileprovider", 0)
        assertNotNull("FileProvider authority must be declared in manifest", providerInfo)
    }

    @Test
    fun f01_t1_04_brandDrawableAssetsExistAndLoad() {
        val ids = listOf(
            R.drawable.app_logo,
            R.drawable.empty,
            R.drawable.qbittorrent,
            R.drawable.transmission,
            R.mipmap.ic_launcher,
            R.mipmap.ic_launcher_round
        )
        for (resId in ids) {
            val drawable = ContextCompat.getDrawable(context, resId)
            assertNotNull("Drawable $resId must resolve", drawable)
            assertTrue("Drawable $resId width must be > 0", drawable!!.intrinsicWidth > 0)
            assertTrue("Drawable $resId height must be > 0", drawable.intrinsicHeight > 0)
        }
    }

    @Test
    fun f01_t1_05_simplifiedChineseStringsAndWidgetReceiversPresent() {
        assertEquals("TorrDeck", context.getString(R.string.app_name))
        assertEquals("全服速率总览", context.getString(R.string.widget_overview_name))
        assertEquals("单服务器状态", context.getString(R.string.widget_server_name))

        val pm = context.packageManager
        val overviewInfo = pm.getReceiverInfo(ComponentName(context, TorrDeckOverviewWidgetReceiver::class.java), 0)
        val serverInfo = pm.getReceiverInfo(ComponentName(context, TorrDeckServerWidgetReceiver::class.java), 0)
        assertNotNull(overviewInfo)
        assertNotNull(serverInfo)
        assertEquals("全服速率总览", overviewInfo.loadLabel(pm).toString())
        assertEquals("单服务器状态", serverInfo.loadLabel(pm).toString())

        val appWidgetManager = AppWidgetManager.getInstance(context)
        assertNotNull(appWidgetManager)
    }

    @Test
    fun f01_t2_01_manifestAllowsCleartextLanHttpConnections() {
        val appInfo = context.applicationInfo
        assertTrue(
            "FLAG_USES_CLEARTEXT_TRAFFIC must be enabled for LAN qB/TR HTTP servers",
            (appInfo.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0
        )
    }

    @Test
    fun f01_t2_02_unrecognizedUrlSchemeDoesNotMatchMainActivity() {
        val pm = context.packageManager
        for (url in listOf("ftp://example.com/file.iso", "https://example.com/page", "http://example.com/page")) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            val matches = pm.queryIntentActivities(intent, 0)
            assertFalse(
                "MainActivity must NOT intercept generic URL $url",
                matches.any { it.activityInfo.name == MainActivity::class.java.name }
            )
        }
    }

    @Test
    fun f01_t2_03_emptyTorrentContentUriHandledGracefully() {
        val emptyFile = File(context.cacheDir, "empty_test_${System.nanoTime()}.torrent").apply {
            writeBytes(ByteArray(0))
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.fromFile(emptyFile), "application/x-bittorrent")
            }
            val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
            val activity = controller.get()
            assertNotNull(activity)
            val app = activity.application as TorrDeckApplication
            assertFalse(
                "Empty 0-byte .torrent file must not open AddTorrentSheet",
                app.appState.showAddTorrentSheet
            )
        } finally {
            emptyFile.delete()
        }
    }

    @Test
    fun f01_t2_04_releaseProguardAvoidsWholePackageKeepsAndCompressesDex() {
        val proguardFile = locateProjectFile("app/proguard-rules.pro")
            ?: locateProjectFile("proguard-rules.pro")
        assertNotNull("proguard-rules.pro must exist", proguardFile)
        val rules = proguardFile!!.readText()
        assertFalse(
            "proguard-rules.pro must not whole-package keep androidx.glance.**",
            rules.contains("-keep class androidx.glance.**")
        )
        assertFalse(
            "proguard-rules.pro must not whole-package keep androidx.work.**",
            rules.contains("-keep class androidx.work.**")
        )
        assertFalse(
            "proguard-rules.pro must not whole-package keep kotlinx.serialization.**",
            rules.contains("-keep class kotlinx.serialization.**")
        )
        assertFalse(
            "proguard-rules.pro must not whole-package keep androidx.security.crypto.**",
            rules.contains("-keep class androidx.security.crypto.**")
        )

        val gradleFile = locateProjectFile("app/build.gradle.kts")
            ?: locateProjectFile("build.gradle.kts")
        assertNotNull("app/build.gradle.kts must exist", gradleFile)
        val gradle = gradleFile!!.readText()
        assertTrue(gradle.contains("useLegacyPackaging = true"))
        assertFalse(gradle.contains("material-icons-extended"))
        assertTrue(gradle.contains("versionName = \"1.0.1\""))
    }

    @Test
    fun f01_t2_05_repoBoundaryFilesUntouchedCheck() {
        val repoRoot = locateRepoRoot() ?: return
        val proc = ProcessBuilder(
            "git", "status", "--porcelain", "--",
            "TorrDeck-iOS", "LICENSE", ".gitignore"
        )
            .directory(repoRoot)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText().trim()
        val exit = proc.waitFor()
        assertEquals("git status check should succeed", 0, exit)
        assertTrue(
            "Protected repo boundary files must remain untouched, found:\n$output",
            output.isEmpty()
        )
    }

    private fun locateProjectFile(relative: String): File? {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            if (dir != null) {
                val candidate = File(dir, relative)
                if (candidate.exists()) return candidate
                dir = dir?.parentFile
            }
        }
        return null
    }

    private fun locateRepoRoot(): File? {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(6) {
            if (dir != null) {
                if (File(dir, ".git").exists() && File(dir, "TorrDeck-Android").exists()) {
                    return dir
                }
                dir = dir?.parentFile
            }
        }
        return null
    }
}
