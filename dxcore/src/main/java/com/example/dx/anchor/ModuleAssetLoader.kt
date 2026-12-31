package com.example.dx.anchor

import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxLog
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class ModuleAssetLoader(
    private val moduleApkPath: String?,
    inMemoryAssetsZip: ByteArray? = null
) {

    companion object {
        private const val TAG = "ModuleAssetLoader"
    }

    private val memoryEntries: Map<String, ByteArray>? = inMemoryAssetsZip?.let { parseZipInMemory(it) }

    private fun parseZipInMemory(zipBytes: ByteArray): Map<String, ByteArray> {
        val map = HashMap<String, ByteArray>(32)
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        map[entry.name] = zis.readBytes()
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed parsing in-memory assets zip: ${t.message}")
        }
        return map
    }

    fun readRawEntryBytes(entryPath: String): ByteArray? {
        memoryEntries?.get(entryPath)?.let { return it }
        val apk = moduleApkPath ?: return null
        val file = File(apk)
        if (!file.exists()) return null
        return try {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry(entryPath) ?: return null
                zip.getInputStream(entry).use { it.readBytes() }
            }
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed reading entry $entryPath: ${t.message}")
            null
        }
    }

    fun readAssetBytes(assetName: String): ByteArray? {
        memoryEntries?.get("assets/$assetName")?.let { return it }
        val apk = moduleApkPath ?: return null
        val file = File(apk)
        if (!file.exists()) return null
        return try {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("assets/$assetName") ?: return null
                zip.getInputStream(entry).use { it.readBytes() }
            }
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed reading asset $assetName: ${t.message}")
            null
        }
    }

    fun openAssetStream(assetName: String): InputStream? {
        memoryEntries?.get("assets/$assetName")?.let { return ByteArrayInputStream(it) }
        val apk = moduleApkPath ?: return null
        val file = File(apk)
        if (!file.exists()) return null
        return try {
            val zip = ZipFile(file)
            val entry = zip.getEntry("assets/$assetName")
            if (entry == null) {
                try { zip.close() } catch (_: Throwable) {}
                return null
            }
            val rawStream = zip.getInputStream(entry)
            object : FilterInputStream(rawStream) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        try { zip.close() } catch (_: Throwable) {}
                    }
                }
            }
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed opening asset stream $assetName: ${t.message}")
            null
        }
    }

    fun loadAnchorTable(): AnchorTable {
        val raw = readAssetBytes("targets.json")
        if (raw != null && raw.isNotEmpty()) {
            return AnchorTableParser.parseTargets(String(raw, Charsets.UTF_8))
        }
        return AnchorTable(
            schema = 2,
            hostPkg = DxConstants.hostPackage(),
            hostVersionName = "generic",
            hostVersionCode = 0L,
            anchors = emptyList()
        )
    }

    fun loadTagIndex(): TagIndex {
        val raw = readAssetBytes("tag_index.json") ?: return TagIndex.EMPTY
        return try {
            AnchorTableParser.parseTagIndex(String(raw, Charsets.UTF_8))
        } catch (_: Throwable) {
            TagIndex.EMPTY
        }
    }

    fun loadNonHookableFilter(): NonHookableFilter {
        val raw = readAssetBytes("nonhookable.bin") ?: return NonHookableFilter.EMPTY
        return try {
            NonHookableFilter.fromBinary(raw)
        } catch (_: Throwable) {
            NonHookableFilter.EMPTY
        }
    }

    fun loadBuiltinDexLibrary(): BuiltinDexLibrary {
        val tagIdx = loadTagIndex()
        if (tagIdx.tags.isEmpty()) return BuiltinDexLibrary.EMPTY
        return BuiltinDexLibrary(
            profileId = "opensource_plaintext_tag_index",
            source = "local_tag_index",
            hostVersionName = "generic",
            hostVersionCode = tagIdx.hostVersionCode,
            entries = emptyMap(),
            tagMap = tagIdx.tags,
            nativeTagCount = tagIdx.tags.size
        )
    }
}
