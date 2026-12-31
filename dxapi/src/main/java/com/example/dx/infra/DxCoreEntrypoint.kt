package com.example.dx.infra

import android.content.Context
import android.content.pm.ApplicationInfo

interface DxCoreEntrypoint {
    fun onHostPackageReady(
        packageName: String,
        processName: String,
        classLoader: ClassLoader,
        hostAppInfo: ApplicationInfo?,
        moduleApkPath: String?,
        moduleNativeLibDir: String?,
        frameworkLabel: String,
        backend: DxHookBackend
    )

    fun onZygiskApplicationAttached(
        appContext: Context,
        processName: String,
        classLoader: ClassLoader,
        hostAppInfo: ApplicationInfo,
        inMemoryAssetsZip: ByteArray?,
        frameworkLabel: String,
        hooker: DxHooker
    )
}
