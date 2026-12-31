package com.example.dx.infra

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import java.lang.reflect.Executable
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Member
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class LegacyXposedHookBackend : DxHookBackend {

    companion object {
        private const val TAG = "LegacyHook"
        private val seqGenerator = AtomicLong(0L)
    }

    override val backendName: String = "Legacy API 82"

    private class OriginalThrowableWrapper(val original: Throwable) : RuntimeException(null, null, false, false)

    internal data class HookEntry(
        val hookId: String,
        val priority: Int,
        val seq: Long,
        val callback: DxHookCallback
    ) : Comparable<HookEntry> {
        override fun compareTo(other: HookEntry): Int {

            val p = other.priority.compareTo(this.priority)
            return if (p != 0) p else this.seq.compareTo(other.seq)
        }
    }

    private class ChainedDispatcher(
        private val member: Member
    ) {
        private val lock = Any()
        private val entries = CopyOnWriteArrayList<HookEntry>()
        @Volatile
        private var bridgeUnhook: XC_MethodHook.Unhook? = null

        fun add(entry: HookEntry) {
            synchronized(lock) {
                entries.add(entry)
                val sorted = entries.sorted()
                entries.clear()
                entries.addAll(sorted)
                if (bridgeUnhook == null) {
                    bridgeUnhook = XposedBridge.hookMethod(
                        member,
                        object : XC_MethodReplacement() {
                            @Throws(Throwable::class)
                            override fun replaceHookedMethod(param: MethodHookParam): Any? {
                                val snapshot = entries.toList()
                                val origArgs = param.args ?: emptyArray()
                                if (snapshot.isEmpty()) {
                                    return invokeOriginalDirect(param.method, param.thisObject, origArgs)
                                }
                                return try {
                                    invokeAt(snapshot, 0, param.method, param.thisObject, origArgs)
                                } catch (w: OriginalThrowableWrapper) {
                                    throw w.original
                                }
                            }
                        }
                    )
                }
            }
        }

        fun remove(entry: HookEntry): Boolean {
            synchronized(lock) {
                entries.remove(entry)
                if (entries.isEmpty()) {
                    try {
                        bridgeUnhook?.unhook()
                    } catch (t: Throwable) {
                        DxLog.w(TAG, "Bridge unhook failed for ${member.declaringClass.name}#${member.name}: ${t.message}")
                    } finally {
                        bridgeUnhook = null
                    }
                    return true
                }
                return false
            }
        }

        private fun invokeAt(
            snapshot: List<HookEntry>,
            index: Int,
            method: Member,
            thisObj: Any?,
            args: Array<Any?>
        ): Any? {
            if (index >= snapshot.size) {
                return invokeOriginalWrapped(method, thisObj, args)
            }
            val entry = snapshot[index]
            var proceeded = false
            var lastProceedResult: Any? = null

            val chain = object : DxChain {
                override val thisObject: Any? = thisObj
                override val args: List<Any?> = args.asList()

                override fun proceed(): Any? {
                    proceeded = true
                    val res = invokeAt(snapshot, index + 1, method, thisObj, args)
                    lastProceedResult = res
                    return res
                }

                override fun proceed(newArgs: Array<Any?>): Any? {
                    proceeded = true
                    val res = invokeAt(snapshot, index + 1, method, thisObj, newArgs)
                    lastProceedResult = res
                    return res
                }
            }

            return try {
                entry.callback.intercept(chain)
            } catch (w: OriginalThrowableWrapper) {

                throw w
            } catch (t: Throwable) {

                DxLog.e(
                    TAG,
                    "Protected hook [${entry.hookId}] threw on ${method.declaringClass.name}#${method.name}: ${t.message}",
                    t
                )
                if (proceeded) {
                    lastProceedResult
                } else {
                    invokeAt(snapshot, index + 1, method, thisObj, args)
                }
            }
        }

        private fun invokeOriginalWrapped(method: Member, thisObj: Any?, args: Array<Any?>): Any? {
            return try {
                XposedBridge.invokeOriginalMethod(method, thisObj, args)
            } catch (ite: InvocationTargetException) {
                throw OriginalThrowableWrapper(ite.targetException ?: ite)
            } catch (t: Throwable) {
                throw OriginalThrowableWrapper(t)
            }
        }

        private fun invokeOriginalDirect(method: Member, thisObj: Any?, args: Array<Any?>): Any? {
            return try {
                XposedBridge.invokeOriginalMethod(method, thisObj, args)
            } catch (ite: InvocationTargetException) {
                throw ite.targetException ?: ite
            }
        }
    }

    private val dispatchers = ConcurrentHashMap<Executable, ChainedDispatcher>()

    override fun hook(
        executable: Executable,
        hookId: String,
        priority: Int,
        callback: DxHookCallback
    ): DxHookHandle {
        val entry = HookEntry(hookId, priority, seqGenerator.incrementAndGet(), callback)
        val dispatcher = dispatchers.computeIfAbsent(executable) { ChainedDispatcher(it) }
        dispatcher.add(entry)
        val unhooked = AtomicBoolean(false)
        return object : DxHookHandle {
            override val id: String = hookId
            override fun unhook() {
                if (unhooked.compareAndSet(false, true)) {
                    val empty = dispatcher.remove(entry)
                    if (empty) {
                        dispatchers.remove(executable, dispatcher)
                    }
                }
            }
        }
    }
}
