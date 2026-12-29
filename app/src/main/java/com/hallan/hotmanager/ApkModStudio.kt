package com.hallan.hotmanager

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/**
 * Pure-Kotlin helper engine for legitimate APK Studio modding workflows:
 * - Automatic original APK backup & restore
 * - Workspace asset/icon browser & atomic replacement
 * - Decoded AndroidManifest.xml / apktool.yml quick-edit helpers
 * - Workspace-wide text/XML/JSON search & batch replacement (skips binary AXML/ARSC)
 * - CRC32-aware APK Diff & Compare report builder
 * - Split APK bundle (.apks / .xapk / .apkm) inspector
 * - Post-build 4-byte STORED zip-alignment verifier
 */
object ApkModStudio {

    val TEXT_EXTS = setOf(
        "xml", "json", "txt", "properties", "html", "htm",
        "js", "css", "yml", "yaml", "csv", "svg", "smali", "cfg", "ini"
    )
    private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    private val MEDIA_FONT_EXTS = setOf("mp3", "ogg", "wav", "m4a", "flac", "ttf", "otf", "woff", "woff2")

    data class AssetEntry(
        val relPath: String,
        val file: File,
        val category: String,
        val size: Long
    )

    data class ManifestFields(
        val versionName: String,
        val versionCode: String,
        val appLabel: String,
        val minSdk: String,
        val targetSdk: String,
        val debuggable: Boolean?,
        val allowBackup: Boolean?,
        val usesCleartextTraffic: Boolean?
    )

    data class ReplaceHit(val relPath: String, val file: File, val count: Int)

    data class ReplaceResult(
        val filesScanned: Int,
        val filesChanged: Int,
        val totalMatches: Int,
        val hits: List<ReplaceHit>,
        val dryRun: Boolean
    )

    data class ZipMeta(val name: String, val size: Long, val crc: Long)

    data class DiffReport(
        val nameA: String,
        val nameB: String,
        val sizeA: Long,
        val sizeB: Long,
        val verA: String,
        val verB: String,
        val dexA: Int,
        val dexB: Int,
        val entryCountA: Int,
        val entryCountB: Int,
        val addedEntries: List<String>,
        val removedEntries: List<String>,
        val changedEntries: List<String>,
        val addedPerms: List<String>,
        val removedPerms: List<String>
    )

    data class SplitEntry(
        val name: String,
        val role: String,
        val compressedSize: Long,
        val uncompressedSize: Long
    )

    data class BundleReport(
        val file: File,
        val packageName: String,
        val appName: String,
        val versionName: String,
        val versionCode: String,
        val minSdk: String,
        val totalApkBytes: Long,
        val totalObbCount: Int,
        val splits: List<SplitEntry>,
        val otherCount: Int
    )

    data class AlignCheck(val checked: Int, val unaligned: List<String>) {
        val ok: Boolean get() = unaligned.isEmpty()
    }

    // ---------- Automatic Backup & Restore ----------

    fun backupDir(ws: File): File = File(ws, "backup").apply { mkdirs() }

    fun findBackup(ws: File): File? {
        val dir = File(ws, "backup")
        if (!dir.isDirectory) return null
        return dir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".orig.apk") }
    }

    fun ensureBackup(origApk: File?, ws: File): File? {
        findBackup(ws)?.let { return it }
        if (origApk == null || !origApk.exists() || !origApk.isFile) return null
        val safe = origApk.nameWithoutExtension
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .ifEmpty { "original" }
        val dst = File(backupDir(ws), "$safe.orig.apk")
        return runCatching {
            origApk.inputStream().use { inp ->
                FileOutputStream(dst).use { out -> inp.copyTo(out, 64 * 1024) }
            }
            dst
        }.getOrNull()
    }

    fun restoreBackupToRaw(ws: File): Result<Int> = runCatching {
        val bak = findBackup(ws) ?: error("No original APK backup found in workspace")
        val rawDir = File(ws, "raw")
        if (rawDir.exists()) rawDir.deleteRecursively()
        rawDir.mkdirs()
        var count = 0
        ZipFile(bak).use { zf ->
            val en = zf.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (e.isDirectory || e.name.contains("..")) continue
                val out = File(rawDir, e.name)
                if (!out.canonicalPath.startsWith(rawDir.canonicalPath)) continue
                out.parentFile?.mkdirs()
                zf.getInputStream(e).use { inp ->
                    FileOutputStream(out).use { it.write(inp.readBytes()) }
                }
                count++
            }
        }
        count
    }

    // ---------- Asset & Icon Swapper ----------

    fun classifyAssetCategory(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            ext in IMAGE_EXTS -> "Images"
            ext in TEXT_EXTS -> "Text & XML"
            ext in MEDIA_FONT_EXTS -> "Audio & Font"
            else -> "Other"
        }
    }

    fun listWorkspaceAssets(ws: File, category: String = "All", query: String = ""): List<AssetEntry> {
        val rawDir = File(ws, "raw")
        if (!rawDir.isDirectory) return emptyList()
        val roots = listOf(File(rawDir, "res"), File(rawDir, "assets")).filter { it.isDirectory }
        val q = query.trim().lowercase()
        val out = mutableListOf<AssetEntry>()
        for (r in roots) {
            r.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(rawDir).path.replace('\\', '/')
                val cat = classifyAssetCategory(f.name)
                if (category != "All" && cat != category) return@forEach
                if (q.isNotEmpty() && !rel.lowercase().contains(q)) return@forEach
                out.add(AssetEntry(rel, f, cat, f.length()))
            }
        }
        out.sortBy { it.relPath.lowercase() }
        return out
    }

    fun replaceWorkspaceAsset(
        ws: File,
        targetFile: File,
        srcStream: InputStream,
        origApk: File?
    ): Result<Long> = runCatching {
        ensureBackup(origApk, ws)
        val tmp = File(targetFile.parentFile ?: ws, ".${targetFile.name}.swap_tmp")
        var bytes = 0L
        try {
            FileOutputStream(tmp).use { out ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = srcStream.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    bytes += n
                }
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tmp.renameTo(targetFile)) {
                tmp.copyTo(targetFile, overwrite = true)
                tmp.delete()
            }
        } catch (e: Throwable) {
            runCatching { tmp.delete() }
            throw e
        }
        bytes
    }

    // ---------- Manifest & Version Quick Editor ----------

    private fun readBoolAttr(xml: String, attr: String): Boolean? {
        val m = Regex("""\bandroid:$attr\s*=\s*"(true|false)"""").find(xml) ?: return null
        return m.groupValues[1].equals("true", ignoreCase = true)
    }

    fun parseManifestFieldsText(xmlText: String): ManifestFields {
        val verName = Regex("""\bandroid:versionName\s*=\s*"([^"]*)"""").find(xmlText)?.groupValues?.get(1).orEmpty()
        val verCode = Regex("""\bandroid:versionCode\s*=\s*"([^"]*)"""").find(xmlText)?.groupValues?.get(1).orEmpty()
        val appBlock = Regex("""<application\b[^>]*>""").find(xmlText)?.value.orEmpty()
        val appLabel = Regex("""\bandroid:label\s*=\s*"([^"]*)"""").find(appBlock)?.groupValues?.get(1).orEmpty()
        val minSdk = Regex("""\bandroid:minSdkVersion\s*=\s*"([^"]*)"""").find(xmlText)?.groupValues?.get(1).orEmpty()
        val targetSdk = Regex("""\bandroid:targetSdkVersion\s*=\s*"([^"]*)"""").find(xmlText)?.groupValues?.get(1).orEmpty()
        return ManifestFields(
            versionName = verName,
            versionCode = verCode,
            appLabel = appLabel,
            minSdk = minSdk,
            targetSdk = targetSdk,
            debuggable = readBoolAttr(appBlock, "debuggable"),
            allowBackup = readBoolAttr(appBlock, "allowBackup"),
            usesCleartextTraffic = readBoolAttr(appBlock, "usesCleartextTraffic")
        )
    }

    private fun xmlEscapeAttr(v: String): String =
        v.replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

    private fun setOrInsertTagAttr(tag: String, attrName: String, rawValue: String): String {
        val escaped = xmlEscapeAttr(rawValue)
        val rx = Regex("""\bandroid:$attrName\s*=\s*"[^"]*"""")
        return if (rx.containsMatchIn(tag)) {
            rx.replaceFirst(tag) { "android:$attrName=\"$escaped\"" }
        } else {
            val closeIdx = if (tag.endsWith("/>")) tag.length - 2 else tag.length - 1
            tag.substring(0, closeIdx) + " android:$attrName=\"$escaped\"" + tag.substring(closeIdx)
        }
    }

    fun applyManifestFieldsText(xmlText: String, fields: ManifestFields): String {
        var out = xmlText
        val manifestRx = Regex("""<manifest\b[^>]*>""")
        manifestRx.find(out)?.let { m ->
            var tag = m.value
            if (fields.versionName.isNotEmpty()) tag = setOrInsertTagAttr(tag, "versionName", fields.versionName)
            if (fields.versionCode.isNotEmpty()) tag = setOrInsertTagAttr(tag, "versionCode", fields.versionCode)
            out = out.replaceRange(m.range, tag)
        }

        val appRx = Regex("""<application\b[^>]*>""")
        appRx.find(out)?.let { m ->
            var tag = m.value
            if (fields.appLabel.isNotEmpty()) tag = setOrInsertTagAttr(tag, "label", fields.appLabel)
            fields.debuggable?.let { tag = setOrInsertTagAttr(tag, "debuggable", it.toString()) }
            fields.allowBackup?.let { tag = setOrInsertTagAttr(tag, "allowBackup", it.toString()) }
            fields.usesCleartextTraffic?.let { tag = setOrInsertTagAttr(tag, "usesCleartextTraffic", it.toString()) }
            out = out.replaceRange(m.range, tag)
        }

        val sdkRx = Regex("""<uses-sdk\b[^>]*/?>""")
        val sdkMatch = sdkRx.find(out)
        if (sdkMatch != null) {
            var tag = sdkMatch.value
            if (fields.minSdk.isNotEmpty()) tag = setOrInsertTagAttr(tag, "minSdkVersion", fields.minSdk)
            if (fields.targetSdk.isNotEmpty()) tag = setOrInsertTagAttr(tag, "targetSdkVersion", fields.targetSdk)
            out = out.replaceRange(sdkMatch.range, tag)
        } else if (fields.minSdk.isNotEmpty() || fields.targetSdk.isNotEmpty()) {
            val attrs = buildString {
                if (fields.minSdk.isNotEmpty()) append(" android:minSdkVersion=\"").append(xmlEscapeAttr(fields.minSdk)).append('"')
                if (fields.targetSdk.isNotEmpty()) append(" android:targetSdkVersion=\"").append(xmlEscapeAttr(fields.targetSdk)).append('"')
            }
            val manifestEnd = manifestRx.find(out)?.range?.last
            if (manifestEnd != null) {
                out = out.substring(0, manifestEnd + 1) + "\n    <uses-sdk$attrs />" + out.substring(manifestEnd + 1)
            }
        }
        return out
    }

    fun updateApktoolYml(ymlFile: File, fields: ManifestFields) {
        if (!ymlFile.exists()) return
        var text = ymlFile.readText(Charsets.UTF_8)
        if (fields.minSdk.isNotEmpty()) {
            text = text.replace(Regex("""(minSdkVersion:\s*)'?[^'\r\n]*'?"""), "$1'${fields.minSdk}'")
        }
        if (fields.targetSdk.isNotEmpty()) {
            text = text.replace(Regex("""(targetSdkVersion:\s*)'?[^'\r\n]*'?"""), "$1'${fields.targetSdk}'")
        }
        if (fields.versionCode.isNotEmpty()) {
            text = text.replace(Regex("""(versionCode:\s*)'?[^'\r\n]*'?"""), "$1'${fields.versionCode}'")
        }
        if (fields.versionName.isNotEmpty()) {
            text = text.replace(Regex("""(versionName:\s*)'?[^'\r\n]*'?"""), "$1'${fields.versionName}'")
        }
        ymlFile.writeText(text, Charsets.UTF_8)
    }

    // ---------- Workspace String Search & Batch Replace ----------

    private fun isBinaryHeader(bytes: ByteArray): Boolean {
        if (bytes.size >= 4 && bytes[0] == 0x03.toByte() && bytes[1] == 0x00.toByte() && bytes[2] == 0x08.toByte()) {
            return true // Android binary XML (AXML)
        }
        val checkLen = minOf(bytes.size, 512)
        for (i in 0 until checkLen) {
            if (bytes[i] == 0.toByte()) return true
        }
        return false
    }

    fun replaceLiteralCount(
        text: String,
        query: String,
        replacement: String,
        caseSensitive: Boolean
    ): Pair<String, Int> {
        if (query.isEmpty()) return text to 0
        val opts = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        val rx = Regex(Regex.escape(query), opts)
        var count = 0
        val replaced = rx.replace(text) {
            count++
            replacement
        }
        return replaced to count
    }

    fun searchAndReplaceInWorkspace(
        ws: File,
        query: String,
        replacement: String,
        exts: Set<String> = TEXT_EXTS,
        caseSensitive: Boolean = true,
        dryRun: Boolean = true,
        origApk: File? = null
    ): ReplaceResult {
        if (query.isEmpty()) return ReplaceResult(0, 0, 0, emptyList(), dryRun)
        if (!dryRun) ensureBackup(origApk, ws)

        val scanRoots = listOf(
            File(ws, "raw/assets"),
            File(ws, "raw/res"),
            File(ws, "decoded"),
            File(ws, "apktool_src")
        ).filter { it.isDirectory }

        val maxFileBytes = 2L * 1024L * 1024L
        var scanned = 0
        var changed = 0
        var total = 0
        val hits = mutableListOf<ReplaceHit>()
        val seen = HashSet<String>()

        for (root in scanRoots) {
            root.walkTopDown().filter { it.isFile && it.length() <= maxFileBytes }.forEach { f ->
                val canon = runCatching { f.canonicalPath }.getOrDefault(f.path)
                if (!seen.add(canon)) return@forEach
                val ext = f.extension.lowercase()
                if (ext !in exts) return@forEach
                val bytes = runCatching { f.readBytes() }.getOrNull() ?: return@forEach
                if (isBinaryHeader(bytes)) return@forEach
                scanned++
                val content = bytes.toString(Charsets.UTF_8)
                val (next, cnt) = replaceLiteralCount(content, query, replacement, caseSensitive)
                if (cnt > 0) {
                    val rel = f.relativeTo(ws).path.replace('\\', '/')
                    hits.add(ReplaceHit(rel, f, cnt))
                    total += cnt
                    if (!dryRun) {
                        val tmp = File(f.parentFile ?: ws, ".${f.name}.rep_tmp")
                        runCatching {
                            tmp.writeText(next, Charsets.UTF_8)
                            if (f.exists()) f.delete()
                            if (!tmp.renameTo(f)) {
                                tmp.copyTo(f, overwrite = true)
                                tmp.delete()
                            }
                            changed++
                        }.onFailure { runCatching { tmp.delete() } }
                    }
                }
            }
        }
        hits.sortByDescending { it.count }
        return ReplaceResult(scanned, changed, total, hits, dryRun)
    }

    // ---------- APK Diff & Compare (CRC32-aware) ----------

    fun readZipMetas(apk: File): List<ZipMeta> {
        val list = mutableListOf<ZipMeta>()
        ZipFile(apk).use { zf ->
            val en = zf.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (!e.isDirectory) list.add(ZipMeta(e.name, e.size, e.crc))
            }
        }
        list.sortBy { it.name }
        return list
    }

    fun computeDiff(
        nameA: String,
        sizeA: Long,
        verA: String,
        dexA: Int,
        entriesA: List<ZipMeta>,
        permsA: Set<String>,
        nameB: String,
        sizeB: Long,
        verB: String,
        dexB: Int,
        entriesB: List<ZipMeta>,
        permsB: Set<String>
    ): DiffReport {
        val mapA = entriesA.associateBy { it.name }
        val mapB = entriesB.associateBy { it.name }
        val added = (mapB.keys - mapA.keys).sorted()
        val removed = (mapA.keys - mapB.keys).sorted()
        val changed = (mapA.keys intersect mapB.keys).filter { k ->
            val a = mapA[k]!!
            val b = mapB[k]!!
            a.size != b.size || (a.crc >= 0 && b.crc >= 0 && a.crc != b.crc)
        }.sorted()
        val addedPerms = (permsB - permsA).sorted()
        val removedPerms = (permsA - permsB).sorted()
        return DiffReport(
            nameA = nameA,
            nameB = nameB,
            sizeA = sizeA,
            sizeB = sizeB,
            verA = verA,
            verB = verB,
            dexA = dexA,
            dexB = dexB,
            entryCountA = entriesA.size,
            entryCountB = entriesB.size,
            addedEntries = added,
            removedEntries = removed,
            changedEntries = changed,
            addedPerms = addedPerms,
            removedPerms = removedPerms
        )
    }

    fun formatDiffReport(r: DiffReport, fmtSize: (Long) -> String): String {
        val sb = StringBuilder()
        val delta = r.sizeB - r.sizeA
        sb.append("APK DIFF REPORT\n")
        sb.append("A (Base):  ").append(r.nameA).append(" — ").append(r.verA.ifEmpty { "n/a" }).append(" · ").append(fmtSize(r.sizeA)).append('\n')
        sb.append("B (Other): ").append(r.nameB).append(" — ").append(r.verB.ifEmpty { "n/a" }).append(" · ").append(fmtSize(r.sizeB)).append('\n')
        sb.append("Size Delta: ").append(if (delta >= 0) "+" else "-").append(fmtSize(kotlin.math.abs(delta))).append('\n')
        sb.append("DEX Count:  ").append(r.dexA).append(" -> ").append(r.dexB).append('\n')
        sb.append("Entries:    ").append(r.entryCountA).append(" -> ").append(r.entryCountB).append("\n\n")

        sb.append("=== PERMISSIONS ADDED (+").append(r.addedPerms.size).append(") ===\n")
        if (r.addedPerms.isEmpty()) sb.append("None\n") else r.addedPerms.forEach { sb.append("+ ").append(it).append('\n') }
        sb.append("=== PERMISSIONS REMOVED (-").append(r.removedPerms.size).append(") ===\n")
        if (r.removedPerms.isEmpty()) sb.append("None\n") else r.removedPerms.forEach { sb.append("- ").append(it).append('\n') }

        sb.append("\n=== FILES (CRC32 + SIZE) ===\n")
        sb.append("Added: ").append(r.addedEntries.size)
            .append(" · Removed: ").append(r.removedEntries.size)
            .append(" · Changed: ").append(r.changedEntries.size).append("\n\n")
        r.addedEntries.take(80).forEach { sb.append("+ ").append(it).append('\n') }
        if (r.addedEntries.size > 80) sb.append("… +").append(r.addedEntries.size - 80).append(" more added\n")
        r.removedEntries.take(80).forEach { sb.append("- ").append(it).append('\n') }
        if (r.removedEntries.size > 80) sb.append("… -").append(r.removedEntries.size - 80).append(" more removed\n")
        r.changedEntries.take(80).forEach { sb.append("~ ").append(it).append('\n') }
        if (r.changedEntries.size > 80) sb.append("… ~").append(r.changedEntries.size - 80).append(" more changed\n")
        return sb.toString()
    }

    // ---------- Split Bundle Inspector (.apks / .xapk / .apkm) ----------

    fun classifySplitRole(name: String): String {
        val low = name.substringAfterLast('/').lowercase()
        return when {
            low == "base.apk" || low.startsWith("base-master") -> "Base APK"
            Regex("""(arm64|armeabi|x86_64|x86|mips)""").containsMatchIn(low) -> "ABI Split"
            Regex("""(ldpi|mdpi|hdpi|xhdpi|xxhdpi|xxxhdpi|tvdpi|nodpi)""").containsMatchIn(low) -> "Density Split"
            Regex("""split_config\.[a-z]{2}(_r?[a-z]{2})?\.apk|config\.[a-z]{2}\.apk""").containsMatchIn(low) -> "Language Split"
            low.contains("config.") -> "Config Split"
            else -> "Feature / App Split"
        }
    }

    fun inspectSplitBundle(bundle: File): BundleReport {
        var pkg = ""
        var appName = bundle.nameWithoutExtension
        var verName = ""
        var verCode = ""
        var minSdk = ""
        val splits = mutableListOf<SplitEntry>()
        var obbCount = 0
        var otherCount = 0

        ZipFile(bundle).use { zf ->
            val entries = zf.entries().asSequence().toList()
            for (e in entries) {
                if (e.isDirectory) continue
                val norm = e.name.replace('\\', '/')
                val low = norm.lowercase()
                when {
                    low.endsWith(".apk") -> {
                        splits.add(
                            SplitEntry(
                                name = norm.substringAfterLast('/'),
                                role = classifySplitRole(norm),
                                compressedSize = e.compressedSize.coerceAtLeast(0L),
                                uncompressedSize = e.size.coerceAtLeast(0L)
                            )
                        )
                    }
                    low.contains("android/obb/") -> obbCount++
                    low == "manifest.json" || low == "info.json" -> {
                        runCatching {
                            val json = JSONObject(zf.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) })
                            if (pkg.isEmpty()) pkg = json.optString("package_name", json.optString("pname", ""))
                            val n = json.optString("name", json.optString("app_name", ""))
                            if (n.isNotEmpty()) appName = n
                            if (verName.isEmpty()) verName = json.optString("version_name", json.optString("release_version", ""))
                            if (verCode.isEmpty()) verCode = json.optString("version_code", json.optString("versioncode", ""))
                            if (minSdk.isEmpty()) minSdk = json.optString("min_sdk_version", json.optString("min_api", ""))
                        }
                    }
                    else -> otherCount++
                }
            }
        }
        splits.sortWith(compareBy({ it.role != "Base APK" }, { it.role }, { it.name.lowercase() }))
        val totalApk = splits.sumOf { it.uncompressedSize }
        return BundleReport(
            file = bundle,
            packageName = pkg,
            appName = appName,
            versionName = verName,
            versionCode = verCode,
            minSdk = minSdk,
            totalApkBytes = totalApk,
            totalObbCount = obbCount,
            splits = splits,
            otherCount = otherCount
        )
    }

    // ---------- 4-Byte ZIP Alignment Verifier ----------

    private fun readLe16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun readLe32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or
            ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or
            ((b[o + 3].toLong() and 0xFF) shl 24)

    fun verifyZipAlignment(apk: File): AlignCheck {
        var checked = 0
        val unaligned = mutableListOf<String>()
        runCatching {
            val fileLen = apk.length()
            RandomAccessFile(apk, "r").use { raf ->
                var offset = 0L
                val hdr = ByteArray(30)
                while (offset + 30L <= fileLen) {
                    raf.seek(offset)
                    if (raf.read(hdr) != 30) break
                    val sig = readLe32(hdr, 0)
                    if (sig != 0x04034b50L) break // Reached Central Directory or APK Signing Block
                    val flags = readLe16(hdr, 6)
                    val method = readLe16(hdr, 8)
                    val compSize = readLe32(hdr, 18)
                    if ((flags and 0x08) != 0 && compSize == 0L) break
                    val nameLen = readLe16(hdr, 26)
                    val extraLen = readLe16(hdr, 28)
                    val nameBytes = ByteArray(nameLen)
                    if (nameLen > 0) raf.readFully(nameBytes)
                    val name = nameBytes.toString(Charsets.UTF_8)
                    val dataOffset = offset + 30L + nameLen + extraLen
                    if (method == 0 && (name == "resources.arsc" || name.endsWith(".so"))) {
                        checked++
                        if (dataOffset % 4L != 0L) unaligned.add("$name (offset $dataOffset)")
                    }
                    offset = dataOffset + compSize
                }
            }
        }
        return AlignCheck(checked, unaligned)
    }

    fun readEntryPreviewBytes(f: File, maxBytes: Int = 64 * 1024): ByteArray {
        val out = ByteArrayOutputStream()
        FileInputStream(f).use { inp ->
            val buf = ByteArray(8 * 1024)
            var left = maxBytes
            while (left > 0) {
                val n = inp.read(buf, 0, minOf(buf.size, left))
                if (n <= 0) break
                out.write(buf, 0, n)
                left -= n
            }
        }
        return out.toByteArray()
    }
}
