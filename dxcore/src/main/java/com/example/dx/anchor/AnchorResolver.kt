package com.example.dx.anchor

import com.example.dx.core.BuildConfig
import com.example.dx.infra.DxLog

import org.json.JSONObject
import java.io.File
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

class AnchorResolver(
    private val classLoader: ClassLoader,
    private val tagIndex: TagIndex = TagIndex.EMPTY,
    private val nonHookableFilter: NonHookableFilter = NonHookableFilter.EMPTY,
    private val shapeSearcher: ShapeSearcher = NoOpShapeSearcher,
    private val retryAttempts: Int = 3,
    private val retryDelayMs: Long = 50L,
    private val cacheFile: File? = null,
    private val cacheFingerprint: String = "",
    val profileStore: DexProfileStore? = null,
    private val hostVersionCode: Long = 0L
) {
    companion object {
        private const val TAG = "AnchorResolver"
        private const val COLD_START_TIER2_BUDGET_MS = 350L
        private const val MAX_COLD_START_TIER2_CANDIDATES = 24
    }

    data class DexScanSummary(
        val results: List<AnchorResolutionResult>,
        val resolvedCount: Int,
        val totalCount: Int,
        val elapsedMs: Long,
        val savedProfileFile: File?,
        val dexCount: Int = 0,
        val nativeEngineError: String? = null
    )

    private val memoryCache = ConcurrentHashMap<String, AnchorResolutionResult>()
    private val diskHints = ConcurrentHashMap<String, Triple<String, String, String>>()
    private val mergedTagMap: Map<String, List<String>>

    @Volatile
    var activeProfileLabel: String = "内置跨版本预置库 (8.0.79–8.0.81)"
        private set

    init {
        mergedTagMap = buildMergedTagMap()
        loadDiskCacheHints()
        loadExternalProfileHints()
    }

    private fun buildMergedTagMap(): Map<String, List<String>> {
        val out = LinkedHashMap<String, LinkedHashSet<String>>()
        for ((tag, list) in tagIndex.tags) {
            out.computeIfAbsent(tag) { LinkedHashSet() }.addAll(list)
        }
        profileStore?.builtinLibrary?.tagMap?.forEach { (tag, list) ->
            out.computeIfAbsent(tag) { LinkedHashSet() }.addAll(list)
        }
        return out.mapValues { it.value.toList() }
    }

    fun mergedTagCount(): Int {
        val nativeCnt = profileStore?.builtinLibrary?.effectiveTagCount ?: 0
        return if (nativeCnt > 0) nativeCnt else mergedTagMap.size
    }

    private fun tagCandidatesFor(tag: String): List<String> {
        val fromIndex = tagIndex.candidatesFor(tag)
        if (fromIndex.isNotEmpty()) return fromIndex
        return mergedTagMap[tag].orEmpty()
    }

    fun clearCache() {
        memoryCache.clear()
        diskHints.clear()
        try {
            cacheFile?.delete()
        } catch (_: Throwable) {
        }
        profileStore?.deleteHostProfile()
        activeProfileLabel = profileStore?.builtinLibrary?.source ?: "内置跨版本预置库 (8.0.79–8.0.81)"
    }

    fun reloadExternalProfile(): Boolean {
        memoryCache.clear()
        diskHints.clear()
        loadDiskCacheHints()
        return loadExternalProfileHints()
    }

    private fun loadExternalProfileHints(): Boolean {
        val prof = profileStore?.loadMatchingExternalProfile() ?: return false
        for ((id, entry) in prof.entries) {
            diskHints[id] = Triple(entry.cls, entry.method, entry.desc)
        }
        activeProfileLabel = "${prof.sourceLabel} (${prof.entries.size} 锚点)"
        return true
    }

    fun resolveAll(
        specs: List<AnchorSpec>,
        forceRefresh: Boolean = false,
        allowDexKitFallback: Boolean = true
    ): List<AnchorResolutionResult> {
        if (forceRefresh) {
            memoryCache.clear()
        }
        val tier2DeadlineNs = if (!allowDexKitFallback) {
            System.nanoTime() + COLD_START_TIER2_BUDGET_MS * 1_000_000L
        } else {
            Long.MAX_VALUE
        }
        val results = specs.map {
            resolve(
                spec = it,
                forceRefresh = forceRefresh,
                allowDexKitFallback = allowDexKitFallback,
                tier2DeadlineNs = tier2DeadlineNs
            )
        }
        saveDiskCacheHints(results)
        updateActiveProfileLabel(results)
        return results
    }

    fun fullDexScan(
        specs: List<AnchorSpec>,
        onProgress: ((done: Int, total: Int, anchorId: String) -> Unit)? = null
    ): DexScanSummary {
        val startNs = System.nanoTime()
        memoryCache.clear()
        diskHints.clear()

        val dkSearcher = shapeSearcher as? DexKitShapeSearcher
        dkSearcher?.resetForRescan()
        val dexCount = dkSearcher?.openAndGetDexCount() ?: 0
        val engineErr = dkSearcher?.lastInitError

        val results = ArrayList<AnchorResolutionResult>(specs.size)
        specs.forEachIndexed { index, spec ->
            onProgress?.invoke(index + 1, specs.size, spec.id)
            val r = resolve(spec, forceRefresh = true, allowDexKitFallback = true)
            results.add(r)
        }
        dkSearcher?.close()

        saveDiskCacheHints(results)
        val savedFile = profileStore?.saveScannedProfile(results, "本机 DexKit 扫描库")
        for (r in results) {
            if (r.status.isHookable && r.resolvedClass != null && r.resolvedMethod != null && r.resolvedDesc != null) {
                diskHints[r.spec.id] = Triple(r.resolvedClass, r.resolvedMethod, r.resolvedDesc)
            }
        }
        val resolvedCount = results.count { it.status.isHookable }
        val elapsed = elapsedMs(startNs)
        activeProfileLabel = if (savedFile != null) {
            "本机 DEX 扫描库 ($resolvedCount/${specs.size} · ${dexCount} DEX · ${elapsed}ms)"
        } else {
            "实时 DEX 扫描 ($resolvedCount/${specs.size} · ${dexCount} DEX · ${elapsed}ms)"
        }
        DxLog.i(
            TAG,
            "Full DEX scan finished: $resolvedCount/${specs.size} hookable (dexCount=$dexCount, err=$engineErr) in ${elapsed}ms -> ${savedFile?.name}"
        )
        return DexScanSummary(results, resolvedCount, specs.size, elapsed, savedFile, dexCount, engineErr)
    }

    private fun updateActiveProfileLabel(results: List<AnchorResolutionResult>) {
        val staticHits = results.count { it.status == AnchorStatus.RESOLVED && it.tier == ResolutionTier.STATIC }
        val totalHookable = results.count { it.status.isHookable }
        val libTagCnt = mergedTagCount()
        activeProfileLabel = when {
            staticHits == results.size && results.isNotEmpty() ->
                "内置跨版本预置库 ($staticHits/${results.size} 精确命中 · $libTagCnt TAG)"
            results.any { it.tier == ResolutionTier.DEXKIT_SHAPE } ->
                "本机 DEX 扫描库 ($totalHookable/${results.size} 命中)"
            diskHints.isNotEmpty() && totalHookable > staticHits ->
                "缓存/外部 DEX 库 ($totalHookable/${results.size} 命中)"
            else ->
                "内置跨版本预置库 ($totalHookable/${results.size} 命中 · 建议扫描 DEX)"
        }
    }

    fun resolve(
        spec: AnchorSpec,
        forceRefresh: Boolean = false,
        allowDexKitFallback: Boolean = true,
        tier2DeadlineNs: Long = Long.MAX_VALUE
    ): AnchorResolutionResult {
        if (!forceRefresh) {
            memoryCache[spec.id]?.let { return it }
        }
        val startNs = System.nanoTime()
        val result = try {
            resolveInternal(spec, startNs, allowDexKitFallback, tier2DeadlineNs)
        } catch (t: Throwable) {
            val elapsed = elapsedMs(startNs)
            DxLog.e(TAG, "Unexpected resolver error for [${spec.id}]: ${t.message}", t)
            AnchorResolutionResult(
                spec = spec,
                status = AnchorStatus.MISSING,
                tier = ResolutionTier.NONE,
                reason = "解析异常: ${t.javaClass.simpleName}: ${t.message}",
                elapsedMs = elapsed
            )
        }

        memoryCache[spec.id] = result
        logResolution(result)
        return result
    }

    private fun resolveInternal(
        spec: AnchorSpec,
        startNs: Long,
        allowDexKitFallback: Boolean,
        tier2DeadlineNs: Long = Long.MAX_VALUE
    ): AnchorResolutionResult {
        var sawNonHookable = false
        var nonHookableReason: String? = null

        val exactVariant = if (hostVersionCode > 0L) spec.variantFor(hostVersionCode) else null
        val staticTarget: AnchorVariant? = when {
            exactVariant != null -> exactVariant
            hostVersionCode <= 0L || spec.variants.isEmpty() -> AnchorVariant(spec.cls, spec.method, spec.desc)
            !isLikelyObfuscatedClass(spec.cls) -> AnchorVariant(spec.cls, spec.method, spec.desc)
            else -> null
        }

        var staticClass: Class<*>? = null
        if (staticTarget != null) {

            if (exactVariant == null) {
                val staticCheck = nonHookableFilter.checkClass(staticTarget.cls)
                if (staticCheck.blocked) {
                    return AnchorResolutionResult(
                        spec = spec,
                        status = AnchorStatus.SKIPPED,
                        tier = ResolutionTier.STATIC,
                        reason = staticCheck.reason ?: "命中 nonhookable 清单",
                        elapsedMs = elapsedMs(startNs)
                    )
                }
            }

            staticClass = loadClassWithRetry(staticTarget.cls)
            if (staticClass != null) {
                val clsNameForCheck = if (exactVariant != null) "" else staticTarget.cls
                val runtimeClsCheck = nonHookableFilter.checkClass(clsNameForCheck, staticClass)
                if (runtimeClsCheck.blocked) {
                    return AnchorResolutionResult(
                        spec = spec,
                        status = AnchorStatus.SKIPPED,
                        tier = ResolutionTier.STATIC,
                        reason = runtimeClsCheck.reason ?: "类结构不可 hook",
                        elapsedMs = elapsedMs(startNs)
                    )
                }
                val exactExec = findExactExecutable(staticClass, staticTarget.method, staticTarget.desc)
                if (exactExec != null) {
                    val execCheck = nonHookableFilter.checkExecutable(exactExec)
                    if (execCheck.blocked) {
                        return AnchorResolutionResult(
                            spec = spec,
                            status = AnchorStatus.SKIPPED,
                            tier = ResolutionTier.STATIC,
                            reason = execCheck.reason ?: "方法不可 hook",
                            elapsedMs = elapsedMs(startNs)
                        )
                    }
                    val verNote = if (exactVariant != null) " ($hostVersionCode)" else ""
                    return AnchorResolutionResult(
                        spec = spec,
                        status = AnchorStatus.RESOLVED,
                        tier = ResolutionTier.STATIC,
                        executable = exactExec,
                        resolvedClass = staticClass.name,
                        resolvedMethod = JvmDescriptor.executableName(exactExec),
                        resolvedDesc = JvmDescriptor.executableDescriptor(exactExec),
                        reason = "内置跨版本预置库精确命中$verNote",
                        elapsedMs = elapsedMs(startNs)
                    )
                }
            }
        }

        diskHints[spec.id]?.let { (hintCls, hintMethod, hintDesc) ->
            if (!nonHookableFilter.checkClass(hintCls).blocked) {
                val c = loadClassFast(hintCls)
                val exec = if (c != null) findExactExecutable(c, hintMethod, hintDesc) else null
                if (exec != null && !nonHookableFilter.checkExecutable(exec).blocked) {
                    return AnchorResolutionResult(
                        spec = spec,
                        status = AnchorStatus.RESOLVED_DEGRADED,
                        tier = ResolutionTier.TAG_INDEX,
                        executable = exec,
                        resolvedClass = hintCls,
                        resolvedMethod = hintMethod,
                        resolvedDesc = hintDesc,
                        reason = "本机 DEX 库缓存命中（已复验签名）",
                        elapsedMs = elapsedMs(startNs)
                    )
                }
            }
        }

        val tier2Matches = LinkedHashMap<String, Executable>()
        val tier2CandidateClasses = LinkedHashSet<String>()
        var tier2BudgetDeferred = false
        if (spec.tags.isNotEmpty() && spec.shapes.isNotEmpty()) {
            val isColdFastPath = !allowDexKitFallback && tier2DeadlineNs != Long.MAX_VALUE
            var inspectedCount = 0
            tagLoop@ for (tag in spec.tags) {
                for (candClsName in tagCandidatesFor(tag)) {
                    if (isColdFastPath) {
                        if (inspectedCount >= MAX_COLD_START_TIER2_CANDIDATES || System.nanoTime() >= tier2DeadlineNs) {
                            tier2BudgetDeferred = true
                            DxLog.i(
                                TAG,
                                "Cold-start Tier-2 budget cap reached for [${spec.id}] (inspected=$inspectedCount); deferring to async DEX scan"
                            )
                            break@tagLoop
                        }
                        inspectedCount++
                    }
                    if (candClsName.startsWith("com.tencent.mm.plugin.repairer.")) continue
                    val nh = nonHookableFilter.checkClass(candClsName)
                    if (nh.blocked) {
                        sawNonHookable = true
                        nonHookableReason = nh.reason
                        continue
                    }

                    val loaded = loadClassFast(candClsName) ?: continue
                    val rtNh = nonHookableFilter.checkClass(candClsName, loaded)
                    if (rtNh.blocked) {
                        sawNonHookable = true
                        nonHookableReason = rtNh.reason
                        continue
                    }
                    tier2CandidateClasses.add(candClsName)
                    val matched = findByShapes(loaded, spec.shapes)
                    for (m in matched) {
                        val mCheck = nonHookableFilter.checkExecutable(m)
                        if (mCheck.blocked) {
                            sawNonHookable = true
                            nonHookableReason = mCheck.reason
                            continue
                        }
                        val sig = "${loaded.name}#${JvmDescriptor.executableName(m)}${JvmDescriptor.executableDescriptor(m)}"
                        tier2Matches[sig] = m
                    }
                }
            }
        }

        if (tier2Matches.size == 1) {
            val (sig, exec) = tier2Matches.entries.first()
            return AnchorResolutionResult(
                spec = spec,
                status = AnchorStatus.RESOLVED_DEGRADED,
                tier = ResolutionTier.TAG_INDEX,
                executable = exec,
                resolvedClass = exec.declaringClass.name,
                resolvedMethod = JvmDescriptor.executableName(exec),
                resolvedDesc = JvmDescriptor.executableDescriptor(exec),
                reason = "按预置 TAG(${spec.tags.joinToString(",")}) 命中: $sig",
                elapsedMs = elapsedMs(startNs)
            )
        }

        if (allowDexKitFallback) {
            val restrictClasses = if (tier2Matches.size > 1) tier2CandidateClasses else emptySet()
            val dexCandidates = shapeSearcher.search(spec, restrictToClasses = restrictClasses)
            val tier3Matches = LinkedHashMap<String, Executable>()

            for (cand in dexCandidates) {
                val nh = nonHookableFilter.checkClass(cand.className)
                if (nh.blocked) {
                    sawNonHookable = true
                    nonHookableReason = nh.reason
                    continue
                }
                val loaded = loadClassFast(cand.className) ?: continue
                val rtNh = nonHookableFilter.checkClass(cand.className, loaded)
                if (rtNh.blocked) {
                    sawNonHookable = true
                    nonHookableReason = rtNh.reason
                    continue
                }
                val exact = findExactExecutable(loaded, cand.methodName, cand.descriptor) ?: continue
                val execCheck = nonHookableFilter.checkExecutable(exact)
                if (execCheck.blocked) {
                    sawNonHookable = true
                    nonHookableReason = execCheck.reason
                    continue
                }
                val sig = "${loaded.name}#${JvmDescriptor.executableName(exact)}${JvmDescriptor.executableDescriptor(exact)}"
                tier3Matches[sig] = exact
            }

            if (tier3Matches.size == 1) {
                val (sig, exec) = tier3Matches.entries.first()
                return AnchorResolutionResult(
                    spec = spec,
                    status = AnchorStatus.RESOLVED_DEGRADED,
                    tier = ResolutionTier.DEXKIT_SHAPE,
                    executable = exec,
                    resolvedClass = exec.declaringClass.name,
                    resolvedMethod = JvmDescriptor.executableName(exec),
                    resolvedDesc = JvmDescriptor.executableDescriptor(exec),
                    reason = "DexKit 扫描命中: $sig",
                    elapsedMs = elapsedMs(startNs)
                )
            }

            if (tier3Matches.size > 1) {
                return AnchorResolutionResult(
                    spec = spec,
                    status = AnchorStatus.AMBIGUOUS,
                    tier = ResolutionTier.DEXKIT_SHAPE,
                    reason = "DexKit 扫描命中 ${tier3Matches.size} 个候选，拒绝盲挂",
                    candidates = tier3Matches.keys.toList(),
                    elapsedMs = elapsedMs(startNs)
                )
            }
        }

        if (tier2Matches.size > 1) {
            return AnchorResolutionResult(
                spec = spec,
                status = AnchorStatus.AMBIGUOUS,
                tier = ResolutionTier.TAG_INDEX,
                reason = "TAG 兜底命中 ${tier2Matches.size} 个候选，形状收敛失败，拒绝盲挂",
                candidates = tier2Matches.keys.toList(),
                elapsedMs = elapsedMs(startNs)
            )
        }

        if (sawNonHookable) {
            return AnchorResolutionResult(
                spec = spec,
                status = AnchorStatus.SKIPPED,
                tier = ResolutionTier.NONE,
                reason = nonHookableReason ?: "候选均命中 nonhookable 规则",
                elapsedMs = elapsedMs(startNs)
            )
        }

        val detail = when {
            tier2BudgetDeferred -> "冷启动预算保护已延迟耗时反射，后台 DEX 扫描将自动补齐"
            staticClass == null -> "静态类 ${spec.cls} 未找到，需在体检页点击「扫描本机 DEX 库」适配当前微信版本"
            else -> "静态类 ${spec.cls} 存在但方法 ${spec.method}${spec.desc} 失配，建议扫描本机 DEX 库"
        }
        return AnchorResolutionResult(
            spec = spec,
            status = AnchorStatus.MISSING,
            tier = ResolutionTier.NONE,
            reason = detail,
            elapsedMs = elapsedMs(startNs)
        )
    }

    internal fun loadClassFast(className: String): Class<*>? {
        return try {
            Class.forName(className, false, classLoader)
        } catch (_: ClassNotFoundException) {
            null
        } catch (_: LinkageError) {
            null
        } catch (t: Throwable) {
            DxLog.d(TAG, "loadClassFast($className) skipped: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    private fun isOnMainThread(): Boolean {
        return try {
            android.os.Looper.getMainLooper()?.thread === Thread.currentThread()
        } catch (_: Throwable) {
            false
        }
    }

    internal fun loadClassWithRetry(className: String): Class<*>? {

        val onMain = isOnMainThread()
        val attempts = if (onMain) 1 else retryAttempts.coerceAtLeast(1)
        for (i in 0 until attempts) {
            try {
                return Class.forName(className, false, classLoader)
            } catch (_: ClassNotFoundException) {
            } catch (_: LinkageError) {
            } catch (t: Throwable) {
                DxLog.w(TAG, "Class.forName($className) failed: ${t.javaClass.simpleName}: ${t.message}")
                return null
            }
            if (!onMain && i + 1 < attempts && retryDelayMs > 0L) {
                try {
                    Thread.sleep(retryDelayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
            }
        }
        return null
    }

    private fun findExactExecutable(clazz: Class<*>, methodName: String, desc: String): Executable? {
        return try {
            if (methodName == "<init>") {
                clazz.declaredConstructors.firstOrNull {
                    JvmDescriptor.executableDescriptor(it) == desc
                }
            } else {
                clazz.declaredMethods.firstOrNull {
                    it.name == methodName && JvmDescriptor.executableDescriptor(it) == desc
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Failed inspecting declared members of ${clazz.name}: ${t.message}")
            null
        }
    }

    private fun findByShapes(clazz: Class<*>, shapes: List<AnchorShape>): List<Executable> {
        if (clazz.name.startsWith("com.tencent.mm.plugin.repairer.")) return emptyList()
        val candidates = ArrayList<Executable>()
        try {
            val allExecs = ArrayList<Executable>()
            allExecs.addAll(clazz.declaredMethods)
            allExecs.addAll(clazz.declaredConstructors)
            for (exec in allExecs) {
                if (Modifier.isAbstract(exec.modifiers)) continue
                if (shapes.any { JvmDescriptor.matchesShape(exec, it) }) {
                    candidates.add(exec)
                }
            }
        } catch (le: LinkageError) {

            DxLog.d(TAG, "Skipped unloadable candidate ${clazz.name}: ${le.message}")
        } catch (t: Throwable) {
            DxLog.w(TAG, "Shape inspection failed on ${clazz.name}: ${t.message}")
        }
        val nonBridge = candidates.filter { exec ->
            exec !is Method || (!exec.isBridge && !exec.isSynthetic)
        }
        return if (nonBridge.isNotEmpty()) nonBridge else candidates
    }

    private fun loadDiskCacheHints() {
        val file = cacheFile ?: return
        if (!file.exists() || cacheFingerprint.isBlank()) return
        try {
            val text = String(file.readBytes(), Charsets.UTF_8)
            val root = JSONObject(text)
            if (root.optString("fingerprint") != cacheFingerprint) return
            val entries = root.optJSONObject("entries") ?: return
            val keys = entries.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val obj = entries.optJSONObject(id) ?: continue
                val cls = obj.optString("cls")
                val method = obj.optString("method")
                val desc = obj.optString("desc")
                if (cls.isNotBlank() && method.isNotBlank() && desc.isNotBlank()) {
                    diskHints[id] = Triple(cls, method, desc)
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Ignoring invalid anchor cache ${file.name}: ${t.message}")
        }
    }

    private fun saveDiskCacheHints(results: List<AnchorResolutionResult>) {
        val file = cacheFile ?: return
        if (cacheFingerprint.isBlank()) return
        try {
            val entries = JSONObject()
            for (r in results) {
                if (r.status == AnchorStatus.RESOLVED_DEGRADED &&
                    r.resolvedClass != null &&
                    r.resolvedMethod != null &&
                    r.resolvedDesc != null
                ) {
                    entries.put(
                        r.spec.id,
                        JSONObject()
                            .put("cls", r.resolvedClass)
                            .put("method", r.resolvedMethod)
                            .put("desc", r.resolvedDesc)
                    )
                }
            }
            file.parentFile?.mkdirs()
            val doc = JSONObject()
                .put("fingerprint", cacheFingerprint)
                .put("entries", entries)
            file.writeBytes(doc.toString(2).toByteArray(Charsets.UTF_8))
        } catch (t: Throwable) {
            DxLog.w(TAG, "Failed saving anchor cache: ${t.message}")
        }
    }

    private fun logResolution(r: AnchorResolutionResult) {

        val target = r.resolvedSignature ?: "${r.spec.cls}#${r.spec.method}${r.spec.desc}"
        val msg = "[${r.status.name}][${r.tier.name}] ${r.spec.id} -> $target (${r.elapsedMs}ms) | ${r.reason}"
        when (r.status) {
            AnchorStatus.RESOLVED -> DxLog.i(TAG, msg)
            AnchorStatus.RESOLVED_DEGRADED -> DxLog.w(TAG, msg)
            AnchorStatus.AMBIGUOUS, AnchorStatus.MISSING, AnchorStatus.SKIPPED -> {
                if (r.spec.required) DxLog.e(TAG, msg) else DxLog.w(TAG, msg)
            }
        }
    }

    private fun isLikelyObfuscatedClass(className: String): Boolean {
        val simple = className.substringAfterLast('.')
        if (simple.length <= 3) return true
        val firstPkg = className.substringBefore('.')
        if (firstPkg != "com" && firstPkg != "android" && firstPkg != "androidx" && firstPkg != "java") {
            return true
        }
        return false
    }

    private fun elapsedMs(startNs: Long): Long = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
}
