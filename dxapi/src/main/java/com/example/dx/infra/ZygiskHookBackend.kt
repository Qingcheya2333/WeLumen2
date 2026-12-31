package com.example.dx.infra

import java.lang.reflect.Executable
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class ZygiskHookBackend : DxHookBackend {

    override val backendName: String = "Zygisk-LSPlant"

    companion object {
        private const val TAG = "ZygiskHookBackend"

        @JvmStatic
        external fun nativeHook(target: Executable, hookerObj: Any, callbackMethod: Method): Method?

        @JvmStatic
        external fun nativeUnhook(target: Executable): Boolean

        @JvmStatic
        external fun nativeDeoptimize(target: Executable): Boolean

        @Volatile
        var nativeBridgeReady: Boolean = false

        private val DISPATCH_METHOD: Method =
            HookSlot::class.java.getDeclaredMethod("dispatch", Array<Any>::class.java).apply {
                isAccessible = true
            }

        private val deoptimizedGroups = ConcurrentHashMap.newKeySet<String>()

        internal fun deoptimizeBootCallersFor(target: Executable) {
            if (!nativeBridgeReady) return
            val clsName = target.declaringClass.name
            val mName = target.name
            when {
                clsName == "android.app.Activity" ||
                    (!clsName.startsWith("android.") && !clsName.startsWith("java.") &&
                        !clsName.startsWith("com.example.dx.") &&
                        (mName == "onCreate" || mName == "onResume" || mName == "onDestroy")) -> {
                    deoptimizeGroupOnce("framework.activity") {
                        deoptimizeMethods(
                            "android.app.Activity",
                            setOf(
                                "performCreate", "performStart", "performResume",
                                "performPause", "performStop", "performDestroy",
                                "performRestart", "performConfigurationChanged",
                                "dispatchActivityResult", "onBackPressed", "finish"
                            )
                        )
                        deoptimizeMethods(
                            "android.app.Instrumentation",
                            setOf(
                                "callActivityOnCreate", "callActivityOnResume",
                                "callActivityOnStart", "callActivityOnPause",
                                "callActivityOnStop", "callActivityOnDestroy",
                                "callActivityOnPostCreate", "callActivityOnRestart"
                            )
                        )
                        deoptimizeMethods(
                            "android.app.ActivityThread",
                            setOf("performLaunchActivity", "handleResumeActivity", "deliverResults")
                        )
                    }
                }
                clsName == "android.view.View" && mName.startsWith("setBackground") -> {
                    deoptimizeGroupOnce("framework.view.bg") {
                        deoptimizeMethods(
                            "android.view.View",
                            setOf("setBackground", "setBackgroundDrawable", "setBackgroundResource", "setBackgroundColor")
                        )
                    }
                }
                clsName == "android.widget.TextView" && mName.startsWith("setTypeface") -> {
                    deoptimizeGroupOnce("framework.textview.typeface") {
                        deoptimizeMethods(
                            "android.widget.TextView",
                            setOf("setTypeface", "setTypefaceFromAttrs", "applyTextAppearance", "setTextAppearance")
                        )
                    }
                }
                clsName == "android.app.Dialog" -> {
                    deoptimizeGroupOnce("framework.dialog") {
                        deoptimizeMethods("android.app.Dialog", setOf("show", "dismiss", "dispatchOnCreate"))
                    }
                }
            }
        }

        private fun deoptimizeGroupOnce(groupKey: String, block: () -> Unit) {
            if (!deoptimizedGroups.add(groupKey)) return
            try {
                block()
            } catch (_: Throwable) {
            }
        }

        private fun deoptimizeMethods(className: String, methodNames: Set<String>) {
            try {
                val cls = Class.forName(className)
                for (m in cls.declaredMethods) {
                    if (m.name in methodNames) {
                        try {
                            m.isAccessible = true
                            nativeDeoptimize(m)
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    internal data class CallbackEntry(
        val id: String,
        val priority: Int,
        val callback: DxHookCallback
    )

    class HookSlot(
        val executable: Executable,
        val isStatic: Boolean
    ) {
        @Volatile
        internal var backup: Method? = null

        internal val entries = CopyOnWriteArrayList<CallbackEntry>()

        internal fun addSorted(entry: CallbackEntry) {
            synchronized(this) {
                val merged = ArrayList<CallbackEntry>(entries.size + 1)
                merged.addAll(entries)
                merged.add(entry)
                merged.sortByDescending { it.priority }
                entries.clear()
                entries.addAll(merged)
            }
        }

        internal fun removeById(id: String): Boolean {
            synchronized(this) {
                return entries.removeIf { it.id == id }
            }
        }

        @Suppress("unused")
        @Throws(Throwable::class)
        fun dispatch(rawArgs: Array<Any?>?): Any? {
            val allArgs = rawArgs ?: emptyArray()
            val thisObj: Any?
            val methodArgs: Array<Any?>
            if (isStatic) {
                thisObj = null
                methodArgs = allArgs
            } else {
                thisObj = if (allArgs.isNotEmpty()) allArgs[0] else null
                methodArgs = if (allArgs.size > 1) allArgs.copyOfRange(1, allArgs.size) else emptyArray()
            }
            val snapshot = entries.toTypedArray()
            return invokeChain(snapshot, 0, thisObj, methodArgs)
        }

        @Throws(Throwable::class)
        private fun invokeChain(
            snapshot: Array<CallbackEntry>,
            index: Int,
            thisObj: Any?,
            currentArgs: Array<Any?>
        ): Any? {
            if (index >= snapshot.size) {
                val orig = backup
                    ?: throw IllegalStateException("LSPlant backup missing for ${executable.declaringClass.name}#${executable.name}")
                return try {
                    orig.invoke(thisObj, *currentArgs)
                } catch (ite: InvocationTargetException) {
                    throw ite.targetException ?: ite
                }
            }

            val entry = snapshot[index]
            var proceeded = false
            var proceedResult: Any? = null
            var proceedThrown: Throwable? = null

            val chain = object : DxChain {
                override val thisObject: Any? = thisObj
                override val args: List<Any?> = currentArgs.asList()

                override fun proceed(): Any? = proceed(currentArgs)

                override fun proceed(newArgs: Array<Any?>): Any? {
                    proceeded = true
                    return try {
                        val r = invokeChain(snapshot, index + 1, thisObj, newArgs)
                        proceedResult = r
                        r
                    } catch (t: Throwable) {
                        proceedThrown = t
                        throw t
                    }
                }
            }

            return try {
                entry.callback.intercept(chain)
            } catch (t: Throwable) {

                if (proceeded && t === proceedThrown) {
                    throw t
                }

                DxLog.e(
                    TAG,
                    "Protective catch in [${entry.id}] (${executable.declaringClass.name}#${executable.name}): ${t.message}",
                    t
                )
                if (proceeded) {
                    if (proceedThrown != null) throw proceedThrown!!
                    proceedResult
                } else {
                    invokeChain(snapshot, index + 1, thisObj, currentArgs)
                }
            }
        }
    }

    private val slots = ConcurrentHashMap<Executable, HookSlot>()

    override fun hook(
        executable: Executable,
        hookId: String,
        priority: Int,
        callback: DxHookCallback
    ): DxHookHandle {
        check(nativeBridgeReady) { "Zygisk native LSPlant bridge is not initialized" }
        executable.isAccessible = true

        val entry = CallbackEntry(hookId, priority, callback)
        val slot = slots.compute(executable) { _, existing ->
            if (existing != null) {
                existing.addSorted(entry)
                existing
            } else {
                val isStatic = Modifier.isStatic(executable.modifiers)
                val created = HookSlot(executable, isStatic)
                created.addSorted(entry)
                val backup = nativeHook(executable, created, DISPATCH_METHOD)
                    ?: throw IllegalStateException(
                        "LSPlant Hook returned null for ${executable.declaringClass.name}#${executable.name}"
                    )
                backup.isAccessible = true
                created.backup = backup
                deoptimizeBootCallersFor(executable)
                created
            }
        }!!

        return object : DxHookHandle {
            override val id: String = hookId
            override fun unhook() {
                slot.removeById(hookId)
                slots.computeIfPresent(executable) { _, cur ->
                    if (cur.entries.isEmpty()) {
                        try {
                            nativeUnhook(executable)
                        } catch (t: Throwable) {
                            DxLog.w(TAG, "LSPlant unhook warning [$hookId]: ${t.message}")
                        }
                        null
                    } else {
                        cur
                    }
                }
            }
        }
    }
}
