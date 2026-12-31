package com.example.dx

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.example.dx.anchor.AnchorResolver
import com.example.dx.anchor.DexKitShapeSearcher
import com.example.dx.anchor.DexProfileStore
import com.example.dx.anchor.ModuleAssetLoader
import com.example.dx.feature.FeatureManager
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.infra.ChatInputEffectsEngine
import com.example.dx.infra.ChatSwipeQuoteEngine
import com.example.dx.infra.ChatVisualEffectsEngine
import com.example.dx.infra.Diagnostics
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxStealthCleanup
import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxCoreEntrypoint
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxHookBackend
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import com.example.dx.infra.DxV2ModulePackBridge
import com.example.dx.infra.FeatureState
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.infra.TabPurifyEngine
import com.example.dx.ui.SettingsEntry
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class DxRuntimeBootstrap : DxCoreEntrypoint {
    companion object {
        val HOST_PACKAGE: String get() = DxConstants.hostPackage()
        val PUSH_PROCESS: String get() = DxConstants.pushProcess()
        const val MODULE_PACKAGE = DxConstants.MODULE_PACKAGE
        const val MODULE_VERSION = DxConstants.MODULE_VERSION
        private const val TAG = "DxBootstrap"

        private val attachHookInstalled = AtomicBoolean(false)
        private val runtimeInitialized = AtomicBoolean(false)

        @Volatile
        var activeFeatureManager: FeatureManager? = null
            private set

        @Volatile
        var activeFrameworkLabel: String = "未挂载"
            private set

        private const val PROP_RUNTIME_OWNER = "dx.runtime.owner"
    }

    private enum class ProcessMode { FULL, PUSH_ONLY, SKIP }

    private fun tryClaimProcessRuntime(owner: String): Boolean {
        synchronized(Application::class.java) {
            val existing = try {
                System.getProperty(PROP_RUNTIME_OWNER)
            } catch (_: Throwable) {
                null
            }
            if (!existing.isNullOrBlank() && existing != owner) {
                DxLog.i(TAG, "Skipping duplicate DX attach ($owner); already claimed by $existing")
                return false
            }
            try {
                System.setProperty(PROP_RUNTIME_OWNER, owner)
            } catch (_: Throwable) {
            }
            return true
        }
    }

    override fun onHostPackageReady(
        packageName: String,
        processName: String,
        classLoader: ClassLoader,
        hostAppInfo: ApplicationInfo?,
        moduleApkPath: String?,
        moduleNativeLibDir: String?,
        frameworkLabel: String,
        backend: DxHookBackend
    ) {
        if (!DxConstants.isHostPackage(packageName)) return
        val mode = when {
            processName.isBlank() || DxConstants.isHostPackage(processName) -> ProcessMode.FULL
            DxConstants.isPushProcess(processName) -> ProcessMode.PUSH_ONLY
            else -> ProcessMode.SKIP
        }
        if (mode == ProcessMode.SKIP) {
            DxLog.d(TAG, "Skipping non-target process: $processName")
            return
        }
        if (!attachHookInstalled.compareAndSet(false, true)) {
            DxLog.d(TAG, "Skipping duplicate attach from $frameworkLabel (already attached via $activeFrameworkLabel)")
            return
        }
        if (!tryClaimProcessRuntime(frameworkLabel)) {
            return
        }
        activeFrameworkLabel = frameworkLabel
        SettingsEntry.moduleApkPath = moduleApkPath

        DxLog.i(
            TAG,
            "dx attached, mode=$mode, fw=$frameworkLabel, backend=${backend.backendName}, loader=$classLoader, pkg=$packageName"
        )

        val hooker = DxHooker(backend)
        installApplicationAttachHook(
            hooker = hooker,
            mode = mode,
            classLoader = classLoader,
            hostAppInfo = hostAppInfo,
            moduleApkPath = moduleApkPath,
            moduleNativeLibDir = moduleNativeLibDir,
            frameworkLabel = frameworkLabel
        )
    }

    override fun onZygiskApplicationAttached(
        appContext: Context,
        processName: String,
        classLoader: ClassLoader,
        hostAppInfo: ApplicationInfo,
        inMemoryAssetsZip: ByteArray?,
        frameworkLabel: String,
        hooker: DxHooker
    ) {
        val mode = when {
            processName.isBlank() || DxConstants.isHostPackage(processName) -> ProcessMode.FULL
            DxConstants.isPushProcess(processName) -> ProcessMode.PUSH_ONLY
            else -> ProcessMode.SKIP
        }
        if (mode == ProcessMode.SKIP) return
        if (!runtimeInitialized.compareAndSet(false, true)) {
            DxLog.d(TAG, "Skipping duplicate Zygisk init (already initialized via $activeFrameworkLabel)")
            return
        }
        if (!tryClaimProcessRuntime(frameworkLabel)) {
            return
        }
        attachHookInstalled.set(true)
        activeFrameworkLabel = frameworkLabel
        SettingsEntry.moduleApkPath = null
        DxLog.i(TAG, "dx attached via Zygisk, mode=$mode, fw=$frameworkLabel, loader=$classLoader")
        initializeRuntime(
            appContext = appContext,
            mode = mode,
            classLoader = classLoader,
            hostAppInfo = hostAppInfo,
            moduleApkPath = null,
            moduleNativeLibDir = null,
            inMemoryAssetsZip = inMemoryAssetsZip,
            frameworkLabel = frameworkLabel,
            hooker = hooker
        )
    }

    internal fun resolveLiveHostClassLoader(
        app: Application?,
        ctx: Context?,
        preAttachLoader: ClassLoader
    ): ClassLoader {
        val candidates = ArrayList<ClassLoader>(4)
        try { app?.classLoader?.let { candidates.add(it) } } catch (_: Throwable) {}
        try { ctx?.classLoader?.let { candidates.add(it) } } catch (_: Throwable) {}
        try { ctx?.applicationContext?.classLoader?.let { candidates.add(it) } } catch (_: Throwable) {}
        try { Thread.currentThread().contextClassLoader?.let { candidates.add(it) } } catch (_: Throwable) {}

        for (cl in candidates) {
            val desc = cl.toString()
            if (desc.contains("tinker_classN", ignoreCase = true) ||
                desc.contains("tinker/patch-", ignoreCase = true) ||
                cl.javaClass.name.contains("DelegateLastClassLoader")
            ) {
                return cl
            }
        }

        for (cl in candidates) {
            if (cl !== preAttachLoader && cl !== ClassLoader.getSystemClassLoader()) {
                return cl
            }
        }
        return app?.classLoader ?: ctx?.classLoader ?: preAttachLoader
    }

    private fun installApplicationAttachHook(
        hooker: DxHooker,
        mode: ProcessMode,
        classLoader: ClassLoader,
        hostAppInfo: ApplicationInfo?,
        moduleApkPath: String?,
        moduleNativeLibDir: String?,
        frameworkLabel: String
    ) {
        try {
            val attachMethod = Application::class.java.getDeclaredMethod("attach", Context::class.java)
            attachMethod.isAccessible = true
            hooker.hook(
                ownerKey = "core",
                hookId = "dx.core.application-attach",
                executable = attachMethod
            ) { chain ->
                val result = chain.proceed()
                val app = chain.thisObject as? Application
                val ctx = app?.applicationContext ?: (chain.args.firstOrNull() as? Context)
                if (ctx != null && runtimeInitialized.compareAndSet(false, true)) {
                    val liveClassLoader = resolveLiveHostClassLoader(app, ctx, classLoader)
                    if (liveClassLoader !== classLoader) {
                        DxLog.i(
                            TAG,
                            "Resolved live Tinker/post-attach ClassLoader: $liveClassLoader (replaced stale $classLoader)"
                        )
                    }
                    initializeRuntime(
                        appContext = ctx,
                        mode = mode,
                        classLoader = liveClassLoader,
                        hostAppInfo = hostAppInfo ?: ctx.applicationInfo,
                        moduleApkPath = moduleApkPath,
                        moduleNativeLibDir = moduleNativeLibDir,
                        inMemoryAssetsZip = null,
                        frameworkLabel = frameworkLabel,
                        hooker = hooker
                    )
                }
                result
            }
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed hooking Application.attach(Context): ${t.message}", t)
        }
    }

    private fun initializeRuntime(
        appContext: Context,
        mode: ProcessMode,
        classLoader: ClassLoader,
        hostAppInfo: ApplicationInfo,
        moduleApkPath: String?,
        moduleNativeLibDir: String?,
        inMemoryAssetsZip: ByteArray?,
        frameworkLabel: String,
        hooker: DxHooker
    ) {
        try {
            val isPushOnly = (mode == ProcessMode.PUSH_ONLY)
            val config = DxConfig.fromContext(appContext, readOnly = isPushOnly)
            if (!isPushOnly && config.runUpgradeMigrationsIfNeeded()) {
                DxLog.i(TAG, "Applied v1.0.3 upgrade migration: cleared prior onboarding/opening records while preserving personal config")
            }
            DxLog.configure(level = config.getLogLevel(), keepLogs = config.getKeepLogs())

            val baseDir = FeatureState.resolveBaseDir(appContext)
            val featureState = FeatureState.fromContext(appContext)

            val (hostVerName, hostVerCode, hostLastUpdate) = readHostPackageVersion(appContext)
            val (resolvedModApk, resolvedModNativeDir) = resolveModulePaths(
                appContext = appContext,
                providedApkPath = moduleApkPath,
                providedNativeDir = moduleNativeLibDir
            )
            if (resolvedModApk.isNullOrBlank() && inMemoryAssetsZip == null) {
                DxLog.e(TAG, "Unable to locate DX module APK path or in-memory Zygisk assets; aborting init")
                return
            }

            DxLog.i(
                TAG,
                "Runtime init: host=$HOST_PACKAGE $hostVerName ($hostVerCode), fw=$frameworkLabel, " +
                    "modApk=${resolvedModApk ?: "<in-memory-zygisk>"}, stateDir=${featureState.stateDir.absolutePath}"
            )

            val assetLoader = ModuleAssetLoader(resolvedModApk, inMemoryAssetsZip)
            val anchorTable = assetLoader.loadAnchorTable()
            val tagIndex = assetLoader.loadTagIndex()
            val nonHookableFilter = assetLoader.loadNonHookableFilter()
            val builtinDexLib = assetLoader.loadBuiltinDexLibrary()

            val hostApkPath = hostAppInfo.sourceDir ?: ""
            val tinkerPatchTag = DexProfileStore.extractTinkerPatchTag(classLoader)
            val hostFingerprint = DexProfileStore.computeHostFingerprint(
                apkPath = hostApkPath,
                versionName = hostVerName,
                versionCode = hostVerCode,
                tinkerPatchTag = tinkerPatchTag
            )
            val profileStore = DexProfileStore(
                profilesDir = File(baseDir, "dex_profiles"),
                hostFingerprint = hostFingerprint,
                builtinLibrary = builtinDexLib
            )

            DxLog.i(
                TAG,
                "Loaded native P4 vaults: ${anchorTable.anchors.size} anchors, " +
                    "${builtinDexLib.effectiveTagCount} TAGs, ${nonHookableFilter.size} nonhookables | " +
                    "hostFp=${hostFingerprint.shortLabel()}"
            )
            if (anchorTable.anchors.isEmpty()) {
                DxLog.e(
                    TAG,
                    "Target anchor vault is EMPTY or unavailable (anchorsTotal=0)! " +
                        "Anchor-dependent features cannot be verified until the target catalog loads."
                )
            }

            val dexKitSearcher = DexKitShapeSearcher(
                hostApkPath = hostApkPath,
                moduleApkPath = resolvedModApk,
                moduleNativeLibDir = resolvedModNativeDir,
                hostClassLoader = classLoader,
                extractCacheDir = appContext.codeCacheDir,
                inMemoryDexKitProvider = if (inMemoryAssetsZip != null) {
                    { assetLoader.readRawEntryBytes("lib/arm64-v8a/libdexkit.so") }
                } else {
                    null
                }
            )
            val cacheFile = File(appContext.cacheDir, "dx_anchor_cache.json")
            val fingerprint = "$HOST_PACKAGE:$hostVerCode:$hostLastUpdate:${hostFingerprint.quickHash}:$tinkerPatchTag:$MODULE_VERSION"
            val resolver = AnchorResolver(
                classLoader = classLoader,
                tagIndex = tagIndex,
                nonHookableFilter = nonHookableFilter,
                shapeSearcher = dexKitSearcher,
                retryAttempts = 1,
                retryDelayMs = 0L,
                cacheFile = cacheFile,
                cacheFingerprint = fingerprint,
                profileStore = profileStore,
                hostVersionCode = hostVerCode
            )

            val diagnostics = Diagnostics(
                hostPackage = HOST_PACKAGE,
                hostVersionName = hostVerName,
                hostVersionCode = hostVerCode,
                moduleVersion = MODULE_VERSION,
                frameworkLabel = frameworkLabel
            )

            lateinit var fm: FeatureManager
            fm = FeatureManager(
                appContext = appContext,
                classLoader = classLoader,
                config = config,
                featureState = featureState,
                hooker = hooker,
                anchorTable = anchorTable,
                anchorResolver = resolver,
                diagnostics = diagnostics,
                reportDir = baseDir,
                assetLoader = assetLoader,
                frameworkLabel = frameworkLabel,
                onAnchorsUpdated = {
                    if (mode == ProcessMode.FULL) {
                        SettingsEntry.install(
                            hooker = hooker,
                            resolvedAnchors = fm.resolvedById,
                            featureManagerProvider = { activeFeatureManager }
                        )
                        ChatSwipeQuoteEngine.install(
                            appContext = appContext,
                            config = config,
                            hooker = hooker,
                            resolvedAnchors = fm.resolvedById
                        )
                        ChatInputEffectsEngine.bindAnchors(
                            hooker = hooker,
                            resolvedAnchors = fm.resolvedById
                        )
                    }
                }
            )
            activeFeatureManager = fm

            if (mode == ProcessMode.PUSH_ONLY) {
                fm.initializePushAntiRevokeOnly()
                dexKitSearcher.close()
                DxLog.i(TAG, "PUSH_ONLY anti-revoke initialization complete")
                return
            }

            captureHistoricalExitReasons(appContext, baseDir)

            installUncaughtCrashRecorder(baseDir, fm)
            Handler(Looper.getMainLooper()).postDelayed({
                installUncaughtCrashRecorder(baseDir, fm)
            }, 1200L)

            val safeMode = checkAndArmBootWatchdog(baseDir, hooker)
            if (safeMode) {
                DxLog.w(
                    TAG,
                    "SAFE MODE ACTIVATED: WeChat crashed >=2 consecutive times before reaching Activity.onResume; " +
                        "skipping feature & UI hooks for this launch so user can export crash logs and inspect settings."
                )
                val report = fm.runDiagnostics(forceRefresh = false, allowDexKitFallback = false)
                dexKitSearcher.close()
                SettingsEntry.install(
                    hooker = hooker,
                    resolvedAnchors = fm.resolvedById,
                    featureManagerProvider = { activeFeatureManager }
                )
                fm.rebroadcastLatestStatus()
                showStartupToastSafe(
                    appContext,
                    "DX 安全模式：检测到连续启动闪退，已临时停用功能，请导出日志反馈",
                    1200L
                )
                return
            }

            val v2Outcome = DxV2ModulePackBridge.mountIfActiveAtColdBoot(
                appContext = appContext,
                config = config,
                baseDir = baseDir,
                frameworkLabel = frameworkLabel
            )
            if (v2Outcome.active) {
                DxLog.i(TAG, "Cold-boot V2 takeover active: ${v2Outcome.summary}")
            }

            val report = fm.initializeAtStartup(allowDexKitFallback = false)
            dexKitSearcher.close()

            if (config.isAutoCleanupTracesEnabled()) {
                DxStealthCleanup.cleanupTempArtifacts(appContext, baseDir)
            }

            if (DxConfig.ALL_FEATURE_KEYS.none { config.isFeatureEnabled(it) }) {
                val mountMsg = if (report.isTargetCatalogEmpty) {
                    "DX 已挂载，但目标锚点库为空 (0 锚点) · 请前往「DX设置 → 系统与关于」检查"
                } else {
                    "DX 已成功挂载 (${report.featureAnchorsResolvedCount}/${report.features.size}) · 请前往「我→设置→DX设置」或首页「+」开启功能"
                }
                showStartupToastSafe(appContext, mountMsg, 1800L)
            }

            try {
                val reqFilter = android.content.IntentFilter(DxConstants.ACTION_REQUEST_MOUNT_STATUS)
                val reqReceiver = object : android.content.BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: android.content.Intent?) {
                        if (intent?.action == DxConstants.ACTION_REQUEST_MOUNT_STATUS) {
                            fm.rebroadcastLatestStatus()
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext.registerReceiver(reqReceiver, reqFilter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    appContext.registerReceiver(reqReceiver, reqFilter)
                }
            } catch (_: Throwable) {
            }

            DxLog.i(
                TAG,
                "Startup diagnostics: ready=${report.featureAnchorsResolvedCount}/${report.features.size}, " +
                    "anchors=${report.anchors.size}, counts=${report.countsByStatus}, profile=${resolver.activeProfileLabel}"
            )

            SettingsEntry.install(
                hooker = hooker,
                resolvedAnchors = fm.resolvedById,
                featureManagerProvider = { activeFeatureManager }
            )

            DxFontManager.install(
                context = appContext,
                loader = assetLoader,
                config = config,
                hooker = hooker
            )

            ChatSwipeQuoteEngine.install(
                appContext = appContext,
                config = config,
                hooker = hooker,
                resolvedAnchors = fm.resolvedById
            )

            ChatInputEffectsEngine.install(
                appContext = appContext,
                config = config,
                hooker = hooker,
                resolvedAnchors = fm.resolvedById
            )

            ChatVisualEffectsEngine.install(
                appContext = appContext,
                classLoader = classLoader,
                config = config,
                hooker = hooker
            )

            PrivacyBlurEngine.install(
                appContext = appContext,
                config = config,
                hooker = hooker
            )

            TabPurifyEngine.install(
                appContext = appContext,
                config = config,
                hooker = hooker
            )

            MePersonalHubEngine.install(
                appContext = appContext,
                config = config,
                hooker = hooker
            )

            if (!resolvedModApk.isNullOrBlank() && resolvedModApk.startsWith("/data/app/")) {
                installLiveUninstallWatchdog(appContext, fm)
            }

            fm.rebroadcastLatestStatus()

            val anchorsTotal = report.anchors.size
            val emptyCatalog = anchorsTotal == 0
            val halfReady = report.features.size / 2
            val missingAnchors = report.countsByStatus[com.example.dx.anchor.AnchorStatus.MISSING] ?: 0
            val degradedInTinker = tinkerPatchTag.isNotBlank() &&
                report.featureAnchorsResolvedCount < report.features.size
            if (emptyCatalog) {
                DxLog.w(
                    TAG,
                    "Target vault empty/unavailable (anchorsTotal=0, ready=${report.featureAnchorsResolvedCount}/${report.features.size}); " +
                        "auto-DexKit scan will NOT be suppressed."
                )
            }
            val needsAutoScan = emptyCatalog ||
                ((report.featureAnchorsResolvedCount < halfReady || degradedInTinker || missingAnchors > 0) &&
                    !profileStore.hostProfileFile().isFile)
            if (needsAutoScan) {
                DxLog.w(
                    TAG,
                    "Host ${hostFingerprint.shortLabel()} matched ${report.featureAnchorsResolvedCount}/${report.features.size} features " +
                        "(anchorsTotal=$anchorsTotal, missing=$missingAnchors, tinker=$tinkerPatchTag); scheduling background DEX library scan..."
                )
                scheduleAutoDexScan(appContext, fm)
            }
        } catch (t: Throwable) {
            DxLog.e(TAG, "DX runtime initialization failed: ${t.message}", t)
        }
    }

    private fun installLiveUninstallWatchdog(appContext: Context, fm: FeatureManager) {

        try {
            val pkgFilter = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_PACKAGE_REMOVED)
                addAction(android.content.Intent.ACTION_PACKAGE_FULLY_REMOVED)
                addDataScheme("package")
            }
            val uninstallReceiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: android.content.Intent?) {
                    val pkg = intent?.data?.schemeSpecificPart ?: return
                    if (pkg != MODULE_PACKAGE) return
                    val replacing = intent.getBooleanExtra(android.content.Intent.EXTRA_REPLACING, false)
                    if (replacing) return
                    DxLog.w(TAG, "Received ${intent.action} for $MODULE_PACKAGE; immediately cleaning up all DX hooks & UI!")
                    Handler(Looper.getMainLooper()).post {
                        try {
                            DxStealthCleanup.disableAllAndCleanTraces(
                                appContext = appContext,
                                featureManager = fm,
                                keepSettingsEntry = false
                            )
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(uninstallReceiver, pkgFilter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(uninstallReceiver, pkgFilter)
            }
        } catch (t: Throwable) {
            DxLog.d(TAG, "Uninstall broadcast registration skipped: ${t.message}")
        }

        var lastCheckMs = 0L
        com.example.dx.infra.DxActivityLifecycleHub.registerOnResume(
            id = "infra.uninstall_guard",
            priority = com.example.dx.infra.DxActivityLifecycleHub.PRIORITY_CORE
        ) { act ->
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastCheckMs < 4000L) return@registerOnResume
            lastCheckMs = now
            SettingsEntry.checkModuleStillInstalledOrCleanup(act, activeFeatureManager)
        }
    }

    private class DxCrashRecorderHandler(
        private val baseDir: File,
        private val fm: FeatureManager,
        private val delegate: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            try {
                val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT)
                    .format(java.util.Date())
                val trace = buildString {
                    appendLine("[$ts] UncaughtException on thread=${thread.name}")
                    appendLine(throwable.stackTraceToString().take(8000))
                }
                DxLog.e("UncaughtCrash", "Fatal on ${thread.name}: ${throwable.javaClass.name}: ${throwable.message}", throwable)
                if (!baseDir.exists()) baseDir.mkdirs()
                File(baseDir, "last_crash.txt").writeText(trace, Charsets.UTF_8)
                fm.rebroadcastLatestStatus()
            } catch (_: Throwable) {
            }
            delegate?.uncaughtException(thread, throwable)
        }
    }

    private fun installUncaughtCrashRecorder(baseDir: File, fm: FeatureManager) {
        try {
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            if (prev is DxCrashRecorderHandler) return
            Thread.setDefaultUncaughtExceptionHandler(DxCrashRecorderHandler(baseDir, fm, prev))
        } catch (_: Throwable) {
        }
    }

    private fun captureHistoricalExitReasons(appContext: Context, baseDir: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return
            val reasons = am.getHistoricalProcessExitReasons(HOST_PACKAGE, 0, 6)
            if (reasons.isNullOrEmpty()) return
            val sdf = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT)
            val sb = StringBuilder()
            var attachedTrace = false
            for (info in reasons) {
                val rName = when (info.reason) {
                    android.app.ApplicationExitInfo.REASON_CRASH -> "CRASH(Java)"
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE(SIG)"
                    android.app.ApplicationExitInfo.REASON_ANR -> "ANR"
                    android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
                    android.app.ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                    android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
                    android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
                    else -> "REASON_${info.reason}"
                }
                val ts = sdf.format(java.util.Date(info.timestamp))
                sb.appendLine("[$ts] proc=${info.processName} pid=${info.pid} reason=$rName status=${info.status} desc=${info.description ?: "-"}")
                if (!attachedTrace && (
                        info.reason == android.app.ApplicationExitInfo.REASON_CRASH ||
                            info.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE ||
                            info.reason == android.app.ApplicationExitInfo.REASON_ANR
                        )
                ) {
                    val stream = try {
                        info.traceInputStream
                    } catch (_: Throwable) {
                        null
                    }
                    if (stream != null) {
                        attachedTrace = true
                        val traceText = try {
                            stream.use { ins ->
                                val buf = ByteArray(12_000)
                                val n = ins.read(buf)
                                if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
                            }
                        } catch (_: Throwable) {
                            ""
                        }
                        if (traceText.isNotBlank()) {

                            val readable = traceText.lineSequence()
                                .map { line -> line.filter { ch -> ch == '\t' || ch.code in 0x20..0x7E || ch.code >= 0x4E00 } }
                                .filter { it.length >= 4 }
                                .take(80)
                                .joinToString("\n")
                            if (readable.isNotBlank()) {
                                sb.appendLine("--- ExitTrace ($rName) ---")
                                sb.appendLine(readable.take(5000))
                            }
                        }
                    }
                }
            }
            if (!baseDir.exists()) baseDir.mkdirs()
            File(baseDir, "exit_reasons.txt").writeText(sb.toString(), Charsets.UTF_8)
        } catch (t: Throwable) {
            DxLog.d(TAG, "captureHistoricalExitReasons skipped: ${t.message}")
        }
    }

    private fun checkAndArmBootWatchdog(baseDir: File, hooker: DxHooker): Boolean {
        val watchdogFile = File(baseDir, "boot_watchdog.txt")
        val now = System.currentTimeMillis()
        var prevCount = 0
        var prevTs = 0L
        try {
            if (watchdogFile.isFile) {
                val parts = watchdogFile.readText(Charsets.UTF_8).trim().split("|")
                if (parts.size >= 2) {
                    prevCount = parts[0].toIntOrNull() ?: 0
                    prevTs = parts[1].toLongOrNull() ?: 0L
                }
            }
        } catch (_: Throwable) {
        }
        val withinWindow = (now - prevTs) in 0L..30_000L
        val nextCount = if (withinWindow) prevCount + 1 else 1
        if (nextCount >= 3) {

            try {
                watchdogFile.delete()
            } catch (_: Throwable) {
            }
            return true
        }
        try {
            if (!baseDir.exists()) baseDir.mkdirs()
            watchdogFile.writeText("$nextCount|$now", Charsets.UTF_8)
        } catch (_: Throwable) {
        }

        val cleared = AtomicBoolean(false)
        try {
            com.example.dx.infra.DxActivityLifecycleHub.ensureInstalled(hooker)
            com.example.dx.infra.DxActivityLifecycleHub.registerOnResume(
                id = "core.boot_watchdog",
                priority = com.example.dx.infra.DxActivityLifecycleHub.PRIORITY_CORE
            ) { _ ->
                if (cleared.compareAndSet(false, true)) {
                    Handler(Looper.getMainLooper()).postDelayed({
                        try {
                            watchdogFile.delete()
                        } catch (_: Throwable) {
                        }
                    }, 1200L)
                }
            }
        } catch (_: Throwable) {
            try {
                watchdogFile.delete()
            } catch (_: Throwable) {
            }
        }
        return false
    }

    private fun showStartupToastSafe(appContext: Context, message: String, delayMs: Long = 0L) {
        val showBlock = Runnable {
            try {
                val safeCtx = appContext.applicationContext ?: appContext
                Toast.makeText(safeCtx, message, Toast.LENGTH_LONG).show()
            } catch (_: android.view.WindowManager.BadTokenException) {
            } catch (_: Throwable) {
            }
        }
        val handler = Handler(Looper.getMainLooper())
        if (delayMs > 0L) {
            handler.postDelayed(showBlock, delayMs)
        } else {
            handler.post(showBlock)
        }
    }

    private fun scheduleAutoDexScan(appContext: Context, fm: FeatureManager) {
        val t = Thread({
            try {
                Thread.sleep(2500L)
            } catch (_: InterruptedException) {
                return@Thread
            }
            fm.scanHostDexAsync(
                onProgress = null,
                onComplete = { summary, report ->
                    val msg = if (summary.nativeEngineError != null && summary.dexCount == 0) {
                        "DX 自动扫描 DEX 失败：${summary.nativeEngineError}"
                    } else {
                        "DX 已自动适配当前微信 DEX：命中 ${summary.resolvedCount}/${summary.totalCount} 锚点，就绪 ${report.featureAnchorsResolvedCount}/${report.features.size}"
                    }
                    showStartupToastSafe(appContext, msg, 0L)
                }
            )
        }, "dx-auto-dex-scan")
        t.isDaemon = true
        t.start()
    }

    private fun resolveModulePaths(
        appContext: Context,
        providedApkPath: String?,
        providedNativeDir: String?
    ): Pair<String?, String?> {
        var apk = providedApkPath?.takeIf { it.isNotBlank() && File(it).isFile }
        var nativeDir = providedNativeDir?.takeIf { it.isNotBlank() }
        if (apk == null || nativeDir == null) {
            try {
                val ai = appContext.packageManager.getApplicationInfo(MODULE_PACKAGE, 0)
                if (apk == null) apk = ai.sourceDir
                if (nativeDir == null) nativeDir = ai.nativeLibraryDir
            } catch (t: Throwable) {
                DxLog.d(TAG, "PackageManager lookup for $MODULE_PACKAGE unavailable: ${t.message}")
            }
        }
        if (nativeDir == null && apk != null) {
            val guessed = File(File(apk).parentFile, "lib/arm64")
            if (guessed.isDirectory) nativeDir = guessed.absolutePath
        }
        return apk to nativeDir
    }

    @Suppress("DEPRECATION")
    private fun readHostPackageVersion(context: Context): Triple<String, Long, Long> {
        return try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            val verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                pi.versionCode.toLong()
            }
            Triple(pi.versionName ?: "unknown", verCode, pi.lastUpdateTime)
        } catch (t: Throwable) {
            DxLog.w(TAG, "Unable to read host package version: ${t.message}")
            Triple("unknown", 0L, 0L)
        }
    }
}
