package com.example.dx.anchor

import com.example.dx.infra.DxLog

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32

data class DexAnchorEntry(
    val cls: String,
    val method: String,
    val desc: String,
    val tier: String = "DEXKIT_SHAPE"
)

data class BuiltinDexLibrary(
    val profileId: String,
    val source: String,
    val hostVersionName: String,
    val hostVersionCode: Long,
    val entries: Map<String, DexAnchorEntry>,
    val tagMap: Map<String, List<String>>,
    val nativeTagCount: Int = 0
) {
    val effectiveTagCount: Int
        get() = if (nativeTagCount > 0) nativeTagCount else tagMap.size
    companion object {
        val EMPTY = BuiltinDexLibrary(
            profileId = "none",
            source = "未加载预置库",
            hostVersionName = "",
            hostVersionCode = 0L,
            entries = emptyMap(),
            tagMap = emptyMap()
        )

        fun parseJson(jsonText: String): BuiltinDexLibrary {
            val root = JSONObject(jsonText)
            val entriesObj = root.optJSONObject("entries") ?: JSONObject()
            val entries = LinkedHashMap<String, DexAnchorEntry>(entriesObj.length())
            val ek = entriesObj.keys()
            while (ek.hasNext()) {
                val id = ek.next()
                val o = entriesObj.optJSONObject(id) ?: continue
                val cls = o.optString("cls")
                val method = o.optString("method")
                val desc = o.optString("desc")
                if (cls.isNotBlank() && method.isNotBlank() && desc.isNotBlank()) {
                    entries[id] = DexAnchorEntry(cls, method, desc, "BUILTIN_8080")
                }
            }
            val tagsObj = root.optJSONObject("tagMap") ?: JSONObject()
            val tagMap = LinkedHashMap<String, List<String>>(tagsObj.length())
            val tk = tagsObj.keys()
            while (tk.hasNext()) {
                val tag = tk.next()
                val arr: JSONArray = tagsObj.optJSONArray(tag) ?: continue
                val list = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val c = arr.optString(i, "")
                    if (c.isNotEmpty()) list.add(c)
                }
                if (list.isNotEmpty()) tagMap[tag] = list
            }
            return BuiltinDexLibrary(
                profileId = root.optString("profileId", "builtin_wechat_cross_version"),
                source = root.optString("source", "内置跨版本预置库 (8.0.79–8.0.81)"),
                hostVersionName = root.optString("hostVersionName", "8.0.79-8.0.81"),
                hostVersionCode = root.optLong("hostVersionCode", 3240L),
                entries = entries,
                tagMap = tagMap
            )
        }
    }
}

data class HostApkFingerprint(
    val versionName: String,
    val versionCode: Long,
    val apkSize: Long,
    val quickHash: String,
    val tinkerPatchTag: String = ""
) {
    val profileKey: String
        get() = if (tinkerPatchTag.isNotBlank()) "${versionCode}_${quickHash}_t${tinkerPatchTag}" else "${versionCode}_${quickHash}"

    fun shortLabel(): String = if (tinkerPatchTag.isNotBlank()) {
        "微信 $versionName ($versionCode) · #$quickHash [tinker:$tinkerPatchTag]"
    } else {
        "微信 $versionName ($versionCode) · #$quickHash"
    }
}

data class DexProfile(
    val profileKey: String,
    val sourceLabel: String,
    val hostVersionName: String,
    val hostVersionCode: Long,
    val scannedAtMs: Long,
    val entries: Map<String, DexAnchorEntry>
)

class DexProfileStore(
    val profilesDir: File,
    val hostFingerprint: HostApkFingerprint,
    val builtinLibrary: BuiltinDexLibrary
) {
    companion object {
        private const val TAG = "DexProfileStore"

        fun computeHostFingerprint(
            apkPath: String?,
            versionName: String,
            versionCode: Long,
            tinkerPatchTag: String = ""
        ): HostApkFingerprint {
            val file = apkPath?.let { File(it) }
            if (file == null || !file.isFile) {
                return HostApkFingerprint(versionName, versionCode, 0L, "unknown", tinkerPatchTag)
            }
            val size = file.length()
            val crc = CRC32()
            crc.update(versionCode.toString().toByteArray(Charsets.UTF_8))
            crc.update(size.toString().toByteArray(Charsets.UTF_8))
            try {
                RandomAccessFile(file, "r").use { raf ->
                    val chunk = 65536
                    val buf = ByteArray(chunk)
                    val n1 = raf.read(buf, 0, minOf(chunk.toLong(), size).toInt())
                    if (n1 > 0) crc.update(buf, 0, n1)
                    if (size > chunk) {
                        raf.seek((size - chunk).coerceAtLeast(0L))
                        val n2 = raf.read(buf, 0, chunk)
                        if (n2 > 0) crc.update(buf, 0, n2)
                    }
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "Fingerprint read fallback for $apkPath: ${t.message}")
            }
            val hex = java.lang.Long.toHexString(crc.value).padStart(8, '0')
            return HostApkFingerprint(versionName, versionCode, size, hex, tinkerPatchTag)
        }

        fun extractTinkerPatchTag(classLoader: ClassLoader?): String {
            val desc = classLoader?.toString() ?: return ""
            val m = Regex("patch-([0-9a-fA-F]{6,16})").find(desc)
            if (m != null) return m.groupValues[1].lowercase()
            if (desc.contains("tinker_classN", ignoreCase = true) || desc.contains("DelegateLastClassLoader")) {
                return "live"
            }
            return ""
        }
    }

    fun hostProfileFile(): File = File(profilesDir, "${hostFingerprint.profileKey}.json")

    fun customImportFile(): File = File(profilesDir, "custom.json")

    fun loadMatchingExternalProfile(): DexProfile? {
        val candidates = ArrayList<Pair<File, String>>()
        val exact = hostProfileFile()
        if (exact.isFile) candidates.add(exact to "本机 DEX 扫描库 (${exact.name})")
        val custom = customImportFile()
        if (custom.isFile) candidates.add(custom to "外部导入 DEX 库 (custom.json)")
        if (profilesDir.isDirectory) {
            val prefix = "${hostFingerprint.versionCode}_"
            profilesDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith(prefix) && it.name.endsWith(".json") && it != exact }
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { f -> candidates.add(f to "同版本外部 DEX 库 (${f.name})") }
        }
        for ((f, label) in candidates) {
            val parsed = parseProfileFile(f, label)
            if (parsed != null && parsed.entries.isNotEmpty()) {
                DxLog.i(TAG, "Loaded DEX profile: $label (${parsed.entries.size} entries)")
                return parsed
            }
        }
        return null
    }

    fun saveScannedProfile(results: List<AnchorResolutionResult>, label: String = "本机 DexKit 扫描库"): File? {
        return try {
            profilesDir.mkdirs()
            val entriesObj = JSONObject()
            var count = 0
            for (r in results) {
                if (r.status.isHookable && r.resolvedClass != null && r.resolvedMethod != null && r.resolvedDesc != null) {
                    entriesObj.put(
                        r.spec.id,
                        JSONObject()
                            .put("cls", r.resolvedClass)
                            .put("method", r.resolvedMethod)
                            .put("desc", r.resolvedDesc)
                            .put("tier", r.tier.name)
                    )
                    count++
                }
            }
            val doc = JSONObject()
                .put("schema", 1)
                .put("profileKey", hostFingerprint.profileKey)
                .put("sourceLabel", label)
                .put("hostVersionName", hostFingerprint.versionName)
                .put("hostVersionCode", hostFingerprint.versionCode)
                .put("apkSize", hostFingerprint.apkSize)
                .put("quickHash", hostFingerprint.quickHash)
                .put("scannedAtMs", System.currentTimeMillis())
                .put("anchorCount", count)
                .put("entries", entriesObj)
            val out = hostProfileFile()
            out.writeBytes(doc.toString(2).toByteArray(Charsets.UTF_8))
            DxLog.i(TAG, "Saved DEX profile ($count anchors)")
            out
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed saving DEX profile: ${t.message}", t)
            null
        }
    }

    fun deleteHostProfile(): Boolean {
        return try {
            val f = hostProfileFile()
            if (f.exists()) f.delete() else true
        } catch (_: Throwable) {
            false
        }
    }

    fun listSavedProfileFiles(): List<File> {
        if (!profilesDir.isDirectory) return emptyList()
        return profilesDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    private fun parseProfileFile(file: File, fallbackLabel: String): DexProfile? {
        return try {
            val jsonText = String(file.readBytes(), Charsets.UTF_8)
            val root = JSONObject(jsonText)
            val entriesObj = root.optJSONObject("entries") ?: return null
            val entries = LinkedHashMap<String, DexAnchorEntry>(entriesObj.length())
            val keys = entriesObj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val o = entriesObj.optJSONObject(id) ?: continue
                val cls = o.optString("cls")
                val method = o.optString("method")
                val desc = o.optString("desc")
                val tier = o.optString("tier", "DEX_PROFILE")
                if (cls.isNotBlank() && method.isNotBlank() && desc.isNotBlank()) {
                    entries[id] = DexAnchorEntry(cls, method, desc, tier)
                }
            }
            DexProfile(
                profileKey = root.optString("profileKey", file.nameWithoutExtension),
                sourceLabel = root.optString("sourceLabel", fallbackLabel),
                hostVersionName = root.optString("hostVersionName", hostFingerprint.versionName),
                hostVersionCode = root.optLong("hostVersionCode", hostFingerprint.versionCode),
                scannedAtMs = root.optLong("scannedAtMs", file.lastModified()),
                entries = entries
            )
        } catch (t: Throwable) {
            DxLog.w(TAG, "Ignoring invalid DEX profile ${file.name}: ${t.message}")
            null
        }
    }
}
