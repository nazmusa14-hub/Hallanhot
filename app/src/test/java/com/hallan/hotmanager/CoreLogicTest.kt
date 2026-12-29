package com.hallan.hotmanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CoreLogicTest {
    @Test
    fun vaultPbkdf2IsDeterministicAndSalted() {
        val h1 = Vault.hashPbkdf2("0011223344556677", "pin", "1234")
        val h2 = Vault.hashPbkdf2("0011223344556677", "pin", "1234")
        val h3 = Vault.hashPbkdf2("ffeeddccbbaa9988", "pin", "1234")
        val h4 = Vault.hashPbkdf2("0011223344556677", "pattern", "1234")

        assertTrue(h1.startsWith("v2:"))
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
        assertNotEquals(h1, h4)
    }

    @Test
    fun hexDumpFormatsPrintableAndBinaryBytes() {
        val data = byteArrayOf(0x48, 0x69, 0x00, 0x0A, 0x7F, 0x21)
        val dump = HexViewerActivity.formatHexDump(data, 0x10L, 8)
        assertTrue(dump.startsWith("00000010  48 69 00 0A 7F 21       "))
        assertTrue(dump.endsWith("Hi...!"))
    }

    @Test
    fun formatSizeHandlesUnits() {
        assertEquals("512 B", U.size(512))
        assertEquals("1.0 KB", U.size(1024))
        assertEquals("1.0 MB", U.size(1024L * 1024L))
        assertEquals("1.0 GB", U.size(1024L * 1024L * 1024L))
    }

    @Test
    fun formatTimeHandlesShortAndLongDurations() {
        assertEquals("0:05", U.time(5_000L))
        assertEquals("2:15", U.time(135_000L))
        assertEquals("1:01:05", U.time(3_665_000L))
    }

    @Test
    fun extLowercasesAndHandlesNoExtension() {
        assertEquals("pdf", U.ext("Report.PDF"))
        assertEquals("gz", U.ext("backup.tar.gz"))
        assertEquals("", U.ext("README"))
    }

    @Test
    fun archiveBaseNameStripsCompoundExtensions() {
        assertEquals("backup", ArchiveExtractor.baseName("backup.tar.gz"))
        assertEquals("photos", ArchiveExtractor.baseName("photos.zip"))
        assertEquals("bundle", ArchiveExtractor.baseName("bundle.7z"))
    }

    @Test
    fun smartIndexClassifiesCommonDocumentAndMediaTypes() {
        assertEquals("Screenshot", SmartIndexDb.classifyTag("Screenshot_20261229.png", "png", "/sdcard/Pictures/Screenshots/Screenshot_20261229.png"))
        assertEquals("Receipt", SmartIndexDb.classifyTag("supermarket_receipt.jpg", "jpg", "/sdcard/Download/supermarket_receipt.jpg"))
        assertEquals("ID & Docs", SmartIndexDb.classifyTag("passport_scan.jpg", "jpg", "/sdcard/Documents/passport_scan.jpg"))
        assertEquals("PDF", SmartIndexDb.classifyTag("report.pdf", "pdf", "/sdcard/Documents/report.pdf"))
        assertEquals("APK", SmartIndexDb.classifyTag("app.apk", "apk", "/sdcard/Download/app.apk"))
    }

    @Test
    fun vpnDomainNormalizationAndIpv4Validation() {
        assertEquals("example.com", MwcVpnEngine.normalizeDomain("https://EXAMPLE.COM/path"))
        assertNull(MwcVpnEngine.normalizeDomain("not a domain"))
        assertTrue(MwcVpnEngine.isValidIpv4("1.1.1.1"))
        assertFalse(MwcVpnEngine.isValidIpv4("999.1.1.1"))
    }

    @Test
    fun mwcShareRoutesReceivedFilesToCategoryFolders() {
        assertEquals("Apps", ShareHub.categoryFolder("game.apk"))
        assertEquals("Apps", ShareHub.categoryFolder("bundle.xapk"))
        assertEquals("Music", ShareHub.categoryFolder("song.mp3"))
        assertEquals("Video", ShareHub.categoryFolder("movie.mp4"))
        assertEquals("Image", ShareHub.categoryFolder("photo.jpg"))
        assertEquals("Others", ShareHub.categoryFolder("archive.zip"))
    }

    @Test
    fun apkModStudioComputesCrcAwareDiff() {
        val a = listOf(
            ApkModStudio.ZipMeta("classes.dex", 1000L, 111L),
            ApkModStudio.ZipMeta("res/old.png", 200L, 222L),
            ApkModStudio.ZipMeta("assets/cfg.json", 50L, 333L)
        )
        val b = listOf(
            ApkModStudio.ZipMeta("classes.dex", 1000L, 999L),
            ApkModStudio.ZipMeta("res/new.png", 300L, 444L),
            ApkModStudio.ZipMeta("assets/cfg.json", 50L, 333L)
        )
        val diff = ApkModStudio.computeDiff(
            "a.apk", 1250L, "1.0", 1, a, setOf("INTERNET"),
            "b.apk", 1350L, "1.1", 1, b, setOf("INTERNET", "CAMERA")
        )
        assertEquals(listOf("res/new.png"), diff.addedEntries)
        assertEquals(listOf("res/old.png"), diff.removedEntries)
        assertEquals(listOf("classes.dex"), diff.changedEntries)
        assertEquals(listOf("CAMERA"), diff.addedPerms)
    }

    @Test
    fun apkModStudioParsesAndUpdatesManifestFields() {
        val xml = """<manifest xmlns:android="http://schemas.android.com/apk/res/android" android:versionCode="1" android:versionName="1.0"><uses-sdk android:minSdkVersion="24" android:targetSdkVersion="34" /><application android:label="OldApp" android:debuggable="false"></application></manifest>"""
        val parsed = ApkModStudio.parseManifestFieldsText(xml)
        assertEquals("1.0", parsed.versionName)
        assertEquals("1", parsed.versionCode)
        assertEquals("OldApp", parsed.appLabel)
        val updated = ApkModStudio.applyManifestFieldsText(
            xml,
            parsed.copy(versionName = "2.0", versionCode = "2", appLabel = "NewApp", minSdk = "26", debuggable = true)
        )
        val reparsed = ApkModStudio.parseManifestFieldsText(updated)
        assertEquals("2.0", reparsed.versionName)
        assertEquals("2", reparsed.versionCode)
        assertEquals("NewApp", reparsed.appLabel)
        assertEquals("26", reparsed.minSdk)
        assertEquals(true, reparsed.debuggable)
    }

    @Test
    fun apkModStudioClassifiesSplitsAndReplacesStrings() {
        assertEquals("Base APK", ApkModStudio.classifySplitRole("base.apk"))
        assertEquals("ABI Split", ApkModStudio.classifySplitRole("split_config.arm64_v8a.apk"))
        assertEquals("Density Split", ApkModStudio.classifySplitRole("split_config.xxhdpi.apk"))
        assertEquals("Language Split", ApkModStudio.classifySplitRole("split_config.en.apk"))
        assertEquals("Images", ApkModStudio.classifyAssetCategory("ic_launcher.webp"))
        assertEquals("Text & XML", ApkModStudio.classifyAssetCategory("strings.xml"))
        val (out, count) = ApkModStudio.replaceLiteralCount("Hello old, hello OLD", "old", "new", false)
        assertEquals("Hello new, hello new", out)
        assertEquals(2, count)
    }

    @Test
    fun videoMakerResolvesAlignedSizesAndTimeline() {
        val (w9, h9) = MwcVideoMakerEngine.resolveOutputSize(0, 1)
        assertTrue(w9 % 16 == 0 && h9 % 16 == 0 && h9 > w9)
        val (w16, h16) = MwcVideoMakerEngine.resolveOutputSize(1, 2)
        assertTrue(w16 % 16 == 0 && h16 % 16 == 0 && w16 > h16)

        val proj = MwcVideoMakerEngine.MovieProject(
            clips = mutableListOf(
                MwcVideoMakerEngine.MovieClip(1L, "/a.jpg", isVideo = false, durationMs = 3000L),
                MwcVideoMakerEngine.MovieClip(2L, "/b.jpg", isVideo = false, durationMs = 3000L)
            ),
            globalTransitionIdx = 1,
            transitionDurationMs = 500L,
            introEnabled = true,
            introTitle = "Hello",
            introDurationMs = 2000L
        )
        val layout = MwcVideoMakerEngine.computeTimeline(proj)
        assertEquals(7500L, layout.totalMs)
        assertEquals("intro", MwcVideoMakerEngine.sampleAt(layout, 500L).phase)
        assertEquals("clip", MwcVideoMakerEngine.sampleAt(layout, 2500L).phase)
        val tr = MwcVideoMakerEngine.sampleAt(layout, 4750L)
        assertEquals("transition", tr.phase)
        assertEquals(0, tr.primaryIdx)
        assertEquals(1, tr.secondaryIdx)
        assertEquals("01:05", MwcVideoMakerEngine.formatTime(65_000L))
    }

    @Test
    fun videoMakerKenBurnsAndEaseProduceValidBounds() {
        assertEquals(0f, MwcVideoMakerEngine.easeInOut(0f), 0.001f)
        assertEquals(1f, MwcVideoMakerEngine.easeInOut(1f), 0.001f)
        val rect = MwcVideoMakerEngine.computeKenBurnsRect(9, 0, 0.5f, 1000f, 1000f, 720f, 1280f, coverMode = true)
        assertTrue(rect.width() > 0f && rect.height() > 0f)
    }

    @Test
    fun assistivePrefsGeometryAndClampingWork() {
        assertEquals(40, AssistivePrefs.clampSizeDp(12))
        assertEquals(72, AssistivePrefs.clampSizeDp(120))
        assertEquals(0.35f, AssistivePrefs.clampOpacity(10), 0.001f)
        assertEquals(1.0f, AssistivePrefs.clampOpacity(150), 0.001f)
        assertEquals(16, AssistivePrefs.snapToEdgeX(100, 100, 1080, 16))
        assertEquals(964, AssistivePrefs.snapToEdgeX(800, 100, 1080, 16))
        assertEquals(48, AssistivePrefs.clampY(-20, 100, 1920, 48, 48))
        assertEquals(1772, AssistivePrefs.clampY(2500, 100, 1920, 48, 48))
    }
}
