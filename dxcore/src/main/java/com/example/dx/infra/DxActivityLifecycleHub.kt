package com.example.dx.infra

import android.app.Activity
import android.os.Bundle
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

object DxActivityLifecycleHub {
    private const val TAG = "DxLifecycleHub"
    private const val OWNER_KEY = "infra_lifecycle_hub"

    const val PRIORITY_CORE = 10
    const val PRIORITY_BACKDROP = 20
    const val PRIORITY_THEME = 30
    const val PRIORITY_FEATURE = 40

    internal data class ListenerEntry<T>(
        val id: String,
        val priority: Int,
        val callback: T
    )

    private val hooksInstalled = AtomicBoolean(false)

    private val onCreateListeners = CopyOnWriteArrayList<ListenerEntry<(Activity, Bundle?) -> Unit>>()
    private val onBeforeResumeListeners = CopyOnWriteArrayList<ListenerEntry<(Activity) -> Unit>>()
    private val onResumeListeners = CopyOnWriteArrayList<ListenerEntry<(Activity) -> Unit>>()
    private val onPauseListeners = CopyOnWriteArrayList<ListenerEntry<(Activity) -> Unit>>()
    private val onDestroyListeners = CopyOnWriteArrayList<ListenerEntry<(Activity) -> Unit>>()

    fun ensureInstalled(hooker: DxHooker) {
        if (!hooksInstalled.compareAndSet(false, true)) return
        hooker.registerOwnerResetCallback(OWNER_KEY) { hooksInstalled.set(false) }

        try {
            val mOnCreate = Activity::class.java.getDeclaredMethod("onCreate", Bundle::class.java)
            mOnCreate.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.hub.activity-on-create", mOnCreate) { chain ->
                val result = chain.proceed()
                val act = chain.thisObject as? Activity
                val bundle = chain.args.getOrNull(0) as? Bundle
                if (act != null) {
                    dispatchOnCreate(act, bundle)
                }
                result
            }
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed hooking Activity.onCreate: ${t.message}", t)
        }

        try {
            val mOnResume = Activity::class.java.getDeclaredMethod("onResume")
            mOnResume.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.hub.activity-on-resume", mOnResume) { chain ->
                val actBefore = chain.thisObject as? Activity
                if (actBefore != null) {
                    dispatchBeforeResume(actBefore)
                }
                val result = chain.proceed()
                val act = chain.thisObject as? Activity
                if (act != null) {
                    dispatchOnResume(act)
                }
                result
            }
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed hooking Activity.onResume: ${t.message}", t)
        }

        try {
            val mOnPause = Activity::class.java.getDeclaredMethod("onPause")
            mOnPause.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.hub.activity-on-pause", mOnPause) { chain ->
                val act = chain.thisObject as? Activity
                if (act != null) {
                    dispatchOnPause(act)
                }
                chain.proceed()
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Activity.onPause hook skipped: ${t.message}")
        }

        try {
            val mOnDestroy = Activity::class.java.getDeclaredMethod("onDestroy")
            mOnDestroy.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.hub.activity-on-destroy", mOnDestroy) { chain ->
                val act = chain.thisObject as? Activity
                if (act != null) {
                    dispatchOnDestroy(act)
                }
                chain.proceed()
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Activity.onDestroy hook skipped: ${t.message}")
        }

        DxLog.i(TAG, "Unified Activity lifecycle hub installed (4 hooks total)")
    }

    fun registerOnCreate(id: String, priority: Int, callback: (Activity, Bundle?) -> Unit) {
        putSorted(onCreateListeners, ListenerEntry(id, priority, callback))
    }

    fun registerBeforeResume(id: String, priority: Int, callback: (Activity) -> Unit) {
        putSorted(onBeforeResumeListeners, ListenerEntry(id, priority, callback))
    }

    fun registerOnResume(id: String, priority: Int, callback: (Activity) -> Unit) {
        putSorted(onResumeListeners, ListenerEntry(id, priority, callback))
    }

    fun registerOnPause(id: String, priority: Int, callback: (Activity) -> Unit) {
        putSorted(onPauseListeners, ListenerEntry(id, priority, callback))
    }

    fun registerOnDestroy(tag: String, callback: (Activity) -> Unit) {
        registerOnDestroy(tag, PRIORITY_FEATURE, callback)
    }

    fun registerOnDestroy(tag: String, priority: Int, callback: (Activity) -> Unit) {
        putSorted(onDestroyListeners, ListenerEntry(tag, priority, callback))
    }

    fun unregisterOnDestroy(tag: String) {
        onDestroyListeners.removeAll { it.id == tag }
    }

    fun unregister(id: String) {
        onCreateListeners.removeAll { it.id == id }
        onBeforeResumeListeners.removeAll { it.id == id }
        onResumeListeners.removeAll { it.id == id }
        onPauseListeners.removeAll { it.id == id }
        onDestroyListeners.removeAll { it.id == id }
    }

    internal fun clearAllForTest() {
        onCreateListeners.clear()
        onBeforeResumeListeners.clear()
        onResumeListeners.clear()
        onPauseListeners.clear()
        onDestroyListeners.clear()
    }

    internal fun dispatchOnCreate(act: Activity, bundle: Bundle?) {
        for (entry in onCreateListeners) {
            try {
                entry.callback(act, bundle)
            } catch (t: Throwable) {
                DxLog.w(TAG, "onCreate listener [${entry.id}] isolated error: ${t.message}")
            }
        }
    }

    internal fun dispatchBeforeResume(act: Activity) {
        for (entry in onBeforeResumeListeners) {
            try {
                entry.callback(act)
            } catch (t: Throwable) {
                DxLog.w(TAG, "beforeResume listener [${entry.id}] isolated error: ${t.message}")
            }
        }
    }

    internal fun dispatchOnResume(act: Activity) {
        for (entry in onResumeListeners) {
            try {
                entry.callback(act)
            } catch (t: Throwable) {
                DxLog.w(TAG, "onResume listener [${entry.id}] isolated error: ${t.message}")
            }
        }
    }

    internal fun dispatchOnPause(act: Activity) {
        for (entry in onPauseListeners) {
            try {
                entry.callback(act)
            } catch (t: Throwable) {
                DxLog.w(TAG, "onPause listener [${entry.id}] isolated error: ${t.message}")
            }
        }
    }

    internal fun dispatchOnDestroy(act: Activity) {
        for (entry in onDestroyListeners) {
            try {
                entry.callback(act)
            } catch (t: Throwable) {
                DxLog.w(TAG, "onDestroy listener [${entry.id}] isolated error: ${t.message}")
            }
        }
    }

    private fun <T> putSorted(list: CopyOnWriteArrayList<ListenerEntry<T>>, entry: ListenerEntry<T>) {
        synchronized(this) {
            val next = list.filter { it.id != entry.id }.toMutableList()
            next.add(entry)
            next.sortBy { it.priority }
            list.clear()
            list.addAll(next)
        }
    }
}
