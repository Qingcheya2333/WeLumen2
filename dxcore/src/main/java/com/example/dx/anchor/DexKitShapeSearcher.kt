package com.example.dx.anchor

import com.example.dx.infra.DxLog
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.ClassMatcher
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.io.Closeable
import java.io.File
import java.util.zip.ZipFile

data class ShapeCandidate(
    val className: String,
    val methodName: String,
    val descriptor: String
)

interface ShapeSearcher : Closeable {
    fun search(spec: AnchorSpec, restrictToClasses: Set<String> = emptySet()): List<ShapeCandidate>
}

object NoOpShapeSearcher : ShapeSearcher {
    override fun search(spec: AnchorSpec, restrictToClasses: Set<String>): List<ShapeCandidate> = emptyList()
    override fun close() = Unit
}

class DexKitShapeSearcher(
    private val hostApkPath: String,
    private val moduleApkPath: String?,
    private val moduleNativeLibDir: String?,
    private val hostClassLoader: ClassLoader? = null,
    private val extractCacheDir: File? = null,
    private val inMemoryDexKitProvider: (() -> ByteArray?)? = null
) : ShapeSearcher {

    companion object {
        private const val TAG = "DexKitSearcher"

        @Volatile
        private var nativeLoaded = false
    }

    private val lock = Any()
    private var bridge: DexKitBridge? = null
    private var initFailed = false

    fun isAvailable(): Boolean = ensureBridge() != null

    fun openAndGetDexCount(): Int = ensureBridge()?.getDexNum() ?: 0

    @Volatile
    var lastInitError: String? = null
        private set

    private fun ensureBridge(): DexKitBridge? {
        synchronized(lock) {
            if (bridge != null) return bridge
            if (initFailed) return null
            return try {
                lastInitError = null
                ensureNativeLibLoaded(forceExtractFallback = false)
                val b = openBridgeWithRetry()
                if (b == null) {
                    initFailed = true
                    lastInitError = "DexKitBridge 返回空（宿主 APK 路径无效）"
                    return null
                }
                b.setThreadNum(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
                bridge = b
                DxLog.i(TAG, "DexKitBridge opened for $hostApkPath (dexNum=${b.getDexNum()})")
                b
            } catch (t: Throwable) {
                initFailed = true
                lastInitError = "${t.javaClass.simpleName}: ${t.message}"
                DxLog.e(TAG, "DexKitBridge init failed for $hostApkPath: ${t.message}", t)
                null
            }
        }
    }

    private fun openBridgeWithRetry(): DexKitBridge? {
        return try {
            createBridgeOnce()
        } catch (err: Throwable) {
            if (err !is UnsatisfiedLinkError && err !is SecurityException) throw err

            DxLog.w(TAG, "DexKitBridge ${err.javaClass.simpleName} (${err.message}), retrying via read-only extracted .so")
            nativeLoaded = false
            ensureNativeLibLoaded(forceExtractFallback = true)
            createBridgeOnce()
        }
    }

    private fun isTinkerPatchedLoader(cl: ClassLoader?): Boolean {
        val desc = cl?.toString() ?: return false
        return desc.contains("tinker_classN", ignoreCase = true) ||
            desc.contains("tinker/patch-", ignoreCase = true) ||
            desc.contains("DelegateLastClassLoader")
    }

    private fun createBridgeOnce(): DexKitBridge? {
        val cl = hostClassLoader

        if (cl != null && isTinkerPatchedLoader(cl)) {
            try {
                val b = DexKitBridge.create(cl, true)
                if (b != null) {
                    DxLog.i(TAG, "Opened live Tinker-aware DexKitBridge via ClassLoader (${b.getDexNum()} DEXs)")
                    return b
                }
            } catch (first: Throwable) {
                if (first is UnsatisfiedLinkError) throw first
                DxLog.w(TAG, "Tinker ClassLoader DexKitBridge fallback to base APK: ${first.message}")
            }
        }
        return try {
            if (hostApkPath.isNotBlank() && File(hostApkPath).isFile) {
                DexKitBridge.create(hostApkPath)
            } else if (cl != null) {
                DexKitBridge.create(cl, true)
            } else {
                null
            }
        } catch (first: Throwable) {
            if (first is UnsatisfiedLinkError) throw first
            DxLog.w(
                TAG,
                "DexKitBridge.create(apk) failed (${first.javaClass.simpleName}: ${first.message}), trying in-memory ClassLoader bridge"
            )
            if (cl != null) DexKitBridge.create(cl, true) else throw first
        }
    }

    fun resetForRescan() {
        synchronized(lock) {
            close()
            initFailed = false
        }
    }

    private fun loadIntoDexKitLoader(path: String) {
        System.load(path)
    }

    private fun loadDexKitLibIntoLoader() {
        System.loadLibrary("dexkit")
    }

    private fun enforceReadOnly(file: File) {
        try {
            file.setReadable(true, false)
            file.setWritable(false, false)
            file.setReadOnly()
        } catch (_: Throwable) {
        }
        try {

            android.system.Os.chmod(file.absolutePath, 292)
        } catch (_: Throwable) {
        }
    }

    private fun ensureNativeLibLoaded(forceExtractFallback: Boolean = false) {
        if (nativeLoaded) return
        val errors = ArrayList<String>(5)

        val apkPath = moduleApkPath
        if (!forceExtractFallback && !apkPath.isNullOrBlank()) {
            val zipEntryLib = "$apkPath!/lib/arm64-v8a/libdexkit.so"
            try {
                loadIntoDexKitLoader(zipEntryLib)
                nativeLoaded = true
                DxLog.i(TAG, "Loaded libdexkit.so directly from APK entry into DexKitBridge ClassLoader")
                return
            } catch (t: Throwable) {
                errors.add("apk-entry: ${t.message}")
            }
        }

        val dir = moduleNativeLibDir
        if (!forceExtractFallback && !dir.isNullOrBlank()) {
            val candidate = File(dir, "libdexkit.so")
            if (candidate.exists()) {
                try {
                    loadIntoDexKitLoader(candidate.absolutePath)
                    nativeLoaded = true
                    DxLog.i(TAG, "Loaded libdexkit.so from nativeLibraryDir into DexKitBridge ClassLoader")
                    return
                } catch (t: Throwable) {
                    errors.add("nativeLibDir: ${t.message}")
                }
            }
        }

        if (!apkPath.isNullOrBlank() && extractCacheDir != null) {
            try {
                val extracted = extractNativeLib(apkPath, extractCacheDir)
                if (extracted != null && extracted.isFile) {
                    enforceReadOnly(extracted)
                    loadIntoDexKitLoader(extracted.absolutePath)
                    nativeLoaded = true
                    DxLog.i(TAG, "Loaded libdexkit.so via read-only codeCache extract: ${extracted.absolutePath}")
                    return
                }
            } catch (t: Throwable) {
                errors.add("extract: ${t.message}")
            }
        }

        val memProvider = inMemoryDexKitProvider
        if (memProvider != null && extractCacheDir != null) {
            try {
                val bytes = memProvider()
                if (bytes != null && bytes.size > 100_000) {
                    val target = File(extractCacheDir, "dx_libdexkit_mem_${bytes.size}.so")
                    if (!target.isFile || target.length() != bytes.size.toLong()) {
                        extractCacheDir.mkdirs()
                        val tmp = File(extractCacheDir, "${target.name}.tmp")
                        if (tmp.exists()) tmp.delete()
                        tmp.writeBytes(bytes)
                        enforceReadOnly(tmp)
                        if (target.exists()) target.delete()
                        if (!tmp.renameTo(target)) {
                            tmp.delete()
                            throw IllegalStateException("renameTo failed for ${target.name}")
                        }
                    }
                    enforceReadOnly(target)
                    loadIntoDexKitLoader(target.absolutePath)
                    nativeLoaded = true
                    DxLog.i(TAG, "Loaded libdexkit.so via read-only Zygisk in-memory extract: ${target.absolutePath}")
                    return
                }
            } catch (t: Throwable) {
                errors.add("mem-extract: ${t.message}")
            }
        }

        try {
            loadDexKitLibIntoLoader()
            nativeLoaded = true
            return
        } catch (t: Throwable) {
            errors.add("loadLibrary: ${t.message}")
            throw UnsatisfiedLinkError("Unable to load libdexkit.so (${errors.joinToString("; ")})")
        }
    }

    private fun extractNativeLib(apkPath: String, cacheDir: File): File? {
        val apkFile = File(apkPath)
        if (!apkFile.isFile) return null
        val target = File(cacheDir, "dx_libdexkit_${apkFile.length()}.so")
        if (target.isFile && target.length() > 100_000L) {
            enforceReadOnly(target)
            return target
        }
        cacheDir.mkdirs()
        ZipFile(apkFile).use { zip ->
            val entry = zip.getEntry("lib/arm64-v8a/libdexkit.so") ?: return null
            val tmp = File(cacheDir, "${target.name}.tmp")
            if (tmp.exists()) tmp.delete()
            zip.getInputStream(entry).use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            enforceReadOnly(tmp)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                return null
            }
        }
        enforceReadOnly(target)
        return target
    }

    override fun search(spec: AnchorSpec, restrictToClasses: Set<String>): List<ShapeCandidate> {
        val b = ensureBridge() ?: return emptyList()
        if (spec.shapes.isEmpty()) return emptyList()

        val pass1 = runQueryPass(b, spec, restrictToClasses, useClassTag = true, requireStrings = true)
        if (pass1.isNotEmpty()) return pass1

        val hasStrings = spec.shapes.any { it.strings.isNotEmpty() }
        if (hasStrings && spec.tags.isNotEmpty() && restrictToClasses.isEmpty()) {
            val pass2 = runQueryPass(b, spec, restrictToClasses, useClassTag = false, requireStrings = true)
            if (pass2.isNotEmpty()) return pass2
        }

        if (spec.tags.isNotEmpty() && !hasStrings) {
            val pass3 = runQueryPass(b, spec, restrictToClasses, useClassTag = true, requireStrings = false)
            if (pass3.isNotEmpty()) return pass3
        }

        return emptyList()
    }

    private fun runQueryPass(
        b: DexKitBridge,
        spec: AnchorSpec,
        restrictToClasses: Set<String>,
        useClassTag: Boolean,
        requireStrings: Boolean
    ): List<ShapeCandidate> {
        val found = LinkedHashMap<String, ShapeCandidate>()
        for (shape in spec.shapes) {
            if (requireStrings && shape.strings.isEmpty() && shape.methodName.isNullOrBlank()) {
                continue
            }
            try {
                val matcher = MethodMatcher.create()
                    .paramCount(shape.params)

                val retJava = JvmDescriptor.jvmToJavaTypeName(shape.ret)
                if (retJava != "*") {
                    matcher.returnType(retJava)
                }

                if (!shape.methodName.isNullOrBlank() && shape.methodName != "<init>") {
                    matcher.name(shape.methodName)
                }

                if (shape.strings.isNotEmpty()) {
                    matcher.usingStrings(shape.strings)
                }

                if (useClassTag && spec.tags.isNotEmpty() && restrictToClasses.isEmpty()) {
                    val classMatcher = ClassMatcher.create()
                        .usingStrings(listOf(spec.tags.first()))
                    matcher.declaredClass(classMatcher)
                } else if (restrictToClasses.isEmpty() && !shape.methodName.isNullOrBlank() && shape.strings.isEmpty() && spec.tags.isEmpty()) {

                    matcher.declaredClass(spec.cls)
                }

                val query = FindMethod.create().matcher(matcher)
                val results = b.findMethod(query)
                for (md in results) {
                    val clsName = md.declaredClassName
                    if (restrictToClasses.isNotEmpty() && clsName !in restrictToClasses) {
                        continue
                    }
                    val mName = md.methodName
                    if (!JvmDescriptor.matchesShapeSignature(
                            methodName = mName,
                            paramJavaTypes = md.paramTypeNames,
                            returnJavaType = md.returnTypeName,
                            shape = shape
                        )
                    ) {
                        continue
                    }
                    val arrowIdx = md.methodSign.indexOf("->")
                    val memberPart = if (arrowIdx >= 0) md.methodSign.substring(arrowIdx + 2) else md.methodSign
                    val parenIdx = memberPart.indexOf('(')
                    val desc = if (parenIdx >= 0) memberPart.substring(parenIdx) else ""
                    if (desc.isEmpty()) continue
                    val key = "$clsName#$mName$desc"
                    found[key] = ShapeCandidate(clsName, mName, desc)
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "DexKit query failed for ${spec.id}: ${t.message}", t)
            }
        }
        return found.values.toList()
    }

    override fun close() {
        synchronized(lock) {
            try {
                bridge?.close()
            } catch (_: Throwable) {
            } finally {
                bridge = null
            }
        }
    }
}
