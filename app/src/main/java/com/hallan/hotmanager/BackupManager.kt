package com.hallan.hotmanager

import android.content.Context
import android.os.Environment
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted cross-device backup & restore manager producing `.hmbak` archives
 * secured with PBKDF2WithHmacSHA256 (120,000 iterations) + AES-256-GCM.
 *
 * Includes:
 *  - Hallan Hot Manager prefs (Theme, Font, VPN nodes/rules/DNS, Browser bookmarks, Favorites)
 *  - MWCLauncher prefs (Theme, Font, Icon Styles, Grid, Dock, Hidden Apps, Favorites)
 *  - MWCvpn Xray Core key store (persistent 32-byte XUDP basekey)
 */
object BackupManager {
    private const val MAGIC = "HMBAK1"
    private const val ITERATIONS = 120_000
    private val PREF_FILES = listOf("hallan", "mwc_launcher", "mwc_vpn_core")

    fun backupDir(): File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
        "HallanBackups"
    ).apply { mkdirs() }

    /** Encrypts arbitrary UTF-8 JSON bytes with password using PBKDF2 + AES-256-GCM. */
    fun encryptPayload(plain: ByteArray, password: String): ByteArray {
        require(password.length >= 4) { "Password must be at least 4 characters" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plain)
        val envelope = JSONObject().apply {
            put("magic", MAGIC)
            put("iter", ITERATIONS)
            put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
        }
        return envelope.toString().toByteArray(Charsets.UTF_8)
    }

    /** Decrypts an `.hmbak` payload and throws on invalid password or tampered archive. */
    fun decryptPayload(blob: ByteArray, password: String): ByteArray {
        val envelope = JSONObject(String(blob, Charsets.UTF_8))
        require(envelope.optString("magic") == MAGIC) { "Not a valid Hallan .hmbak backup file" }
        val iter = envelope.optInt("iter", ITERATIONS).coerceAtLeast(10_000)
        val salt = Base64.decode(envelope.getString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)
        val ct = Base64.decode(envelope.getString("ct"), Base64.NO_WRAP)
        val key = deriveKey(password, salt, iter)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }

    private fun deriveKey(password: String, salt: ByteArray, iter: Int = ITERATIONS): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iter, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    fun exportBackup(c: Context, password: String): Result<File> = runCatching {
        val root = JSONObject().apply {
            put("app", "HallanHotManager")
            put("version", "7.5")
            put("exportedAt", System.currentTimeMillis())
            val prefsObj = JSONObject()
            for (name in PREF_FILES) {
                val sp = c.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
                val mapObj = JSONObject()
                for ((k, v) in sp.all) {
                    val entry = JSONObject()
                    when (v) {
                        is Boolean -> { entry.put("t", "b"); entry.put("v", v) }
                        is Int -> { entry.put("t", "i"); entry.put("v", v) }
                        is Long -> { entry.put("t", "l"); entry.put("v", v) }
                        is Float -> { entry.put("t", "f"); entry.put("v", v.toDouble()) }
                        is String -> { entry.put("t", "s"); entry.put("v", v) }
                        is Set<*> -> {
                            entry.put("t", "ss")
                            val arr = JSONArray()
                            v.forEach { if (it != null) arr.put(it.toString()) }
                            entry.put("v", arr)
                        }
                    }
                    if (entry.has("t")) mapObj.put(k, entry)
                }
                prefsObj.put(name, mapObj)
            }
            put("prefs", prefsObj)
        }
        val encrypted = encryptPayload(root.toString().toByteArray(Charsets.UTF_8), password)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(backupDir(), "HallanBackup_$stamp.hmbak")
        out.writeBytes(encrypted)
        U.prefs(c).edit().putLong("last_backup_ms", System.currentTimeMillis()).putString("last_backup_path", out.absolutePath).apply()
        out
    }

    fun inspectAndRestore(c: Context, blob: ByteArray, password: String): Result<String> = runCatching {
        val plain = decryptPayload(blob, password)
        val root = JSONObject(String(plain, Charsets.UTF_8))
        val prefsObj = root.getJSONObject("prefs")
        var keysRestored = 0
        val prefNames = prefsObj.keys()
        while (prefNames.hasNext()) {
            val name = prefNames.next()
            if (name !in PREF_FILES) continue
            val src = prefsObj.getJSONObject(name)
            val ed = c.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            val keys = src.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val e = src.getJSONObject(k)
                when (e.optString("t")) {
                    "b" -> ed.putBoolean(k, e.getBoolean("v"))
                    "i" -> ed.putInt(k, e.getInt("v"))
                    "l" -> ed.putLong(k, e.getLong("v"))
                    "f" -> ed.putFloat(k, e.getDouble("v").toFloat())
                    "s" -> ed.putString(k, e.getString("v"))
                    "ss" -> {
                        val arr = e.getJSONArray("v")
                        val set = HashSet<String>()
                        for (idx in 0 until arr.length()) set.add(arr.getString(idx))
                        ed.putStringSet(k, set)
                    }
                }
                keysRestored++
            }
            ed.apply()
        }
        val ver = root.optString("version", "?")
        "Restored $keysRestored settings from Hallan Backup v$ver"
    }

    fun listBackups(): List<File> =
        backupDir().listFiles()?.filter { it.extension.equals("hmbak", true) }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
