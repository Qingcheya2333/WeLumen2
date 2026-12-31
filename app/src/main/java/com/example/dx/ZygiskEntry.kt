package com.example.dx

import android.app.Application
import android.content.Context
import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import com.example.dx.infra.ZygiskHookBackend
import java.util.concurrent.atomic.AtomicBoolean

object ZygiskEntry {
    private const val TAG = "DxZygiskEntry"
    private val entryHooked = AtomicBoolean(false)

    @Volatile
    private var cachedAssetsZip: ByteArray? = null

    @JvmStatic
    fun onZygiskPostSpecialize(
        processName: String,
        assetsZipBytes: ByteArray?,
        nativeReady: Boolean
    ): Boolean {
        if (!nativeReady) return false
        if (!DxConstants.isHostPackage(processName) && !DxConstants.isPushProcess(processName)) {
            return false
        }
        if (!entryHooked.compareAndSet(false, true)) return true

        ZygiskHookBackend.nativeBridgeReady = true
        cachedAssetsZip = assetsZipBytes

        return try {
            val backend = ZygiskHookBackend()
            val hooker = DxHooker(backend)
            val deoptCount = deoptimizeBootCallers()

            val triggerBootstrap: (Application?, Context?) -> Unit = { app, fallbackCtx ->
                val ctx = app?.applicationContext ?: fallbackCtx
                if (app != null && ctx != null && DxConstants.isHostPackage(ctx.packageName)) {
                    val core = DxRuntimeBootstrap()
                    val hostLoader = app.classLoader ?: ctx.classLoader
                    val assets = cachedAssetsZip
                    cachedAssetsZip = null
                    core.onZygiskApplicationAttached(
                        appContext = ctx,
                        processName = processName,
                        classLoader = hostLoader,
                        hostAppInfo = ctx.applicationInfo,
                        inMemoryAssetsZip = assets,
                        frameworkLabel = "Zygisk",
                        hooker = hooker
                    )
                }
            }

            val attachMethod = Application::class.java.getDeclaredMethod("attach", Context::class.java)
            attachMethod.isAccessible = true
            hooker.hook(
                ownerKey = "zygisk-bootstrap",
                hookId = "dx.zygisk.application-attach",
                executable = attachMethod
            ) { chain ->
                val result = chain.proceed()
                val app = chain.thisObject as? Application
                val baseCtx = chain.args.firstOrNull() as? Context
                triggerBootstrap(app, baseCtx)
                result
            }

            try {
                val callOnCreate = android.app.Instrumentation::class.java.getDeclaredMethod(
                    "callApplicationOnCreate",
                    Application::class.java
                )
                callOnCreate.isAccessible = true
                hooker.hook(
                    ownerKey = "zygisk-bootstrap",
                    hookId = "dx.zygisk.instrumentation-call-oncreate",
                    executable = callOnCreate
                ) { chain ->
                    val app = chain.args.firstOrNull() as? Application
                    triggerBootstrap(app, app?.baseContext)
                    chain.proceed()
                }
            } catch (_: Throwable) {
            }

            DxLog.i(TAG, "Zygisk shell armed (deopt=$deoptCount)")
            true
        } catch (t: Throwable) {
            DxLog.e(TAG, "Zygisk shell failed: ${t.message}")
            false
        }
    }

    private fun deoptimizeBootCallers(): Int {
        var count = 0
        val targets = listOf(
            "android.app.Instrumentation" to setOf("newApplication", "callApplicationOnCreate"),
            "android.app.LoadedApk" to setOf("makeApplication", "makeApplicationInner"),
            "android.app.ActivityThread" to setOf("handleBindApplication")
        )
        for ((clsName, methodNames) in targets) {
            try {
                val cls = Class.forName(clsName)
                for (m in cls.declaredMethods) {
                    if (m.name in methodNames) {
                        try {
                            m.isAccessible = true
                            if (ZygiskHookBackend.nativeDeoptimize(m)) count++
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return count
    }
}
