package com.example.dx

import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxLog
import com.example.dx.infra.LegacyXposedHookBackend
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File

class LegacyXposedEntry : IXposedHookZygoteInit, IXposedHookLoadPackage {

    companion object {
        private const val TAG = "DxLegacyEntry"

        @Volatile
        private var moduleApkPath: String? = null
    }

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        moduleApkPath = startupParam.modulePath
        DxLog.attachSink { _, tag, msg, throwable ->
            XposedBridge.log("$tag: $msg")
            if (throwable != null) XposedBridge.log(throwable)
        }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (!DxConstants.isHostPackage(lpparam.packageName)) return
        DxLog.attachSink { _, tag, msg, throwable ->
            XposedBridge.log("$tag: $msg")
            if (throwable != null) XposedBridge.log(throwable)
        }
        val apkPath = moduleApkPath
        val nativeDir = apkPath?.let { path ->
            File(File(path).parentFile, "lib/arm64").takeIf { it.isDirectory }?.absolutePath
        }
        val core = DxRuntimeBootstrap()
        val bridgeVer = try {
            XposedBridge.getXposedVersion()
        } catch (_: Throwable) {
            82
        }
        val fwLabel = "Xposed Legacy (API $bridgeVer)"
        core.onHostPackageReady(
            packageName = lpparam.packageName,
            processName = lpparam.processName ?: "",
            classLoader = lpparam.classLoader,
            hostAppInfo = lpparam.appInfo,
            moduleApkPath = apkPath,
            moduleNativeLibDir = nativeDir,
            frameworkLabel = fwLabel,
            backend = LegacyXposedHookBackend()
        )
    }
}
