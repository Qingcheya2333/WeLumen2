package com.example.dx

import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxLog
import com.example.dx.infra.LibXposedHookBackend
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

class DxModule : XposedModule() {

    companion object {
        const val MODULE_VERSION = DxConstants.MODULE_VERSION
        private const val TAG = "DxModule"
    }

    @Volatile
    private var processName: String = ""

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        processName = param.processName
        DxLog.attachSink { priority, tag, msg, throwable ->
            if (throwable != null) log(priority, tag, msg, throwable) else log(priority, tag, msg)
        }
        DxLog.i(TAG, "API 102 loaded: api=$apiVersion, fw=$frameworkName $frameworkVersion")
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        if (!DxConstants.isHostPackage(param.packageName)) return
        DxLog.s(TAG, "onPackageLoaded: loader=${param.defaultClassLoader}")
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!DxConstants.isHostPackage(param.packageName)) return
        val modAppInfo = try {
            moduleApplicationInfo
        } catch (_: Throwable) {
            null
        }
        val core = DxRuntimeBootstrap()
        val fwLabel = "$frameworkName $frameworkVersion (API $apiVersion)"
        core.onHostPackageReady(
            packageName = param.packageName,
            processName = processName,
            classLoader = param.classLoader,
            hostAppInfo = param.applicationInfo,
            moduleApkPath = modAppInfo?.sourceDir,
            moduleNativeLibDir = modAppInfo?.nativeLibraryDir,
            frameworkLabel = fwLabel,
            backend = LibXposedHookBackend(this)
        )
    }
}
