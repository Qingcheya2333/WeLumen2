package com.example.dx.infra

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable

class LibXposedHookBackend(
    private val xposed: XposedInterface
) : DxHookBackend {

    override val backendName: String = "API 102"

    private class Api102ChainAdapter(
        private val delegate: XposedInterface.Chain
    ) : DxChain {
        override val thisObject: Any? get() = delegate.thisObject
        override val args: List<Any?> get() = delegate.args
        override fun proceed(): Any? = delegate.proceed()
        override fun proceed(newArgs: Array<Any?>): Any? = delegate.proceed(newArgs)
    }

    override fun hook(
        executable: Executable,
        hookId: String,
        priority: Int,
        callback: DxHookCallback
    ): DxHookHandle {
        val handle = xposed.hook(executable)
            .setId(hookId)
            .setPriority(priority)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept { apiChain ->
                callback.intercept(Api102ChainAdapter(apiChain))
            }
        return object : DxHookHandle {
            override val id: String = hookId
            override fun unhook() = handle.unhook()
        }
    }
}
