package com.example.dx.infra

import com.example.dx.api.BuildConfig
import java.lang.reflect.Executable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

interface DxChain {
    val thisObject: Any?
    val args: List<Any?>

    @Throws(Throwable::class)
    fun proceed(): Any?

    @Throws(Throwable::class)
    fun proceed(newArgs: Array<Any?>): Any?
}

fun interface DxHookCallback {
    @Throws(Throwable::class)
    fun intercept(chain: DxChain): Any?
}

interface DxHookHandle {
    val id: String
    fun unhook()
}

interface DxHookBackend {
    val backendName: String

    fun hook(
        executable: Executable,
        hookId: String,
        priority: Int,
        callback: DxHookCallback
    ): DxHookHandle
}

class DxHooker(val backend: DxHookBackend) {

    companion object {
        private const val TAG = "DxHooker"
        const val PRIORITY_DEFAULT = 50
    }

    private val handlesByOwner = ConcurrentHashMap<String, CopyOnWriteArrayList<DxHookHandle>>()
    private val resetCallbacksByOwner = ConcurrentHashMap<String, CopyOnWriteArrayList<() -> Unit>>()

    fun registerOwnerResetCallback(ownerKey: String, callback: () -> Unit) {
        require(ownerKey.isNotBlank()) { "Owner key must not be blank" }
        resetCallbacksByOwner
            .computeIfAbsent(ownerKey) { CopyOnWriteArrayList() }
            .add(callback)
    }

    fun hook(
        ownerKey: String,
        hookId: String,
        executable: Executable,
        priority: Int = PRIORITY_DEFAULT,
        hooker: DxHookCallback
    ): DxHookHandle {
        require(hookId.isNotBlank()) { "Hook id must not be blank (owner=$ownerKey)" }
        return try {
            val handle = backend.hook(executable, hookId, priority, hooker)
            handlesByOwner
                .computeIfAbsent(ownerKey) { CopyOnWriteArrayList() }
                .add(handle)
            if (BuildConfig.DX_SENSITIVE_LOG) {
                DxLog.i(TAG, "Hooked [$hookId] (${backend.backendName}) -> ${executable.declaringClass.name}#${executable.name}")
            } else {
                DxLog.i(TAG, "Hooked [$hookId] (${backend.backendName})")
            }
            handle
        } catch (t: Throwable) {
            if (BuildConfig.DX_SENSITIVE_LOG) {
                DxLog.e(
                    TAG,
                    "Hook install failed [$hookId] (${backend.backendName}) -> ${executable.declaringClass.name}#${executable.name}: ${t.message}",
                    t
                )
            } else {
                DxLog.e(TAG, "Hook install failed [$hookId] (${backend.backendName}): ${t.message}")
            }
            throw t
        }
    }

    fun unhookOwner(ownerKey: String): Int {
        val list = handlesByOwner.remove(ownerKey)
        val callbacks = resetCallbacksByOwner.remove(ownerKey)
        var count = 0
        if (list != null) {
            for (h in list) {
                try {
                    h.unhook()
                    count++
                } catch (t: Throwable) {
                    DxLog.w(TAG, "Unhook failed [${h.id}]: ${t.message}", t)
                }
            }
        }
        if (callbacks != null) {
            for (cb in callbacks) {
                try {
                    cb.invoke()
                } catch (t: Throwable) {
                    DxLog.w(TAG, "Owner reset callback failed [$ownerKey]: ${t.message}", t)
                }
            }
        }
        if (count > 0) {
            DxLog.i(TAG, "Unhooked $count hook(s) for owner [$ownerKey]")
        }
        return count
    }

    fun activeHookCount(ownerKey: String): Int = handlesByOwner[ownerKey]?.size ?: 0

    fun totalActiveHooks(): Int = handlesByOwner.values.sumOf { it.size }

    fun activeOwners(): Set<String> = handlesByOwner.keys.toSet()

    fun unhookAll(excludeOwners: Set<String> = emptySet()): Int {
        var total = 0
        val owners = (handlesByOwner.keys + resetCallbacksByOwner.keys).toSet()
        for (owner in owners) {
            if (owner in excludeOwners) continue
            total += unhookOwner(owner)
        }
        return total
    }
}
