package com.example.dx.feature.profileId

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Adapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.profileId.ChatroomInfoCardRenderer.ChatroomOverlayState
import com.example.dx.feature.profileId.ChatroomInfoCardRenderer.PrefEntry
import com.example.dx.infra.DxLog
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal object ChatroomPreferenceBridge {

    private const val TAG = "ChatroomInfo"

    internal fun triggerSearchAction(activity: Activity, state: ChatroomOverlayState) {
        val searchPref = state.lastData?.searchPref
        if (searchPref != null) {
            dispatchPreferenceClick(activity, state, searchPref)
            return
        }
        val ab = state.nativeActionBarRef?.get() as? ViewGroup
        val searchBtn = findNativeSearchActionView(ab)
        if (searchBtn != null) {
            try {
                if (searchBtn.performClick()) return
            } catch (_: Throwable) {
            }
        }
        Toast.makeText(activity, "未找到查找聊天记录入口", Toast.LENGTH_SHORT).show()
    }

    internal fun findNativeSearchActionView(actionBar: View?): View? {
        if (actionBar !is ViewGroup) return null
        val stack = ArrayDeque<View>()
        stack.addLast(actionBar)
        var rightmostClickable: View? = null
        var maxX = -1
        while (stack.isNotEmpty()) {
            val v = stack.removeFirst()
            val desc = v.contentDescription?.toString().orEmpty()
            if (desc.contains("搜索") || desc.contains("查找") || desc.contains("Search", ignoreCase = true)) {
                return v
            }
            if (v.isClickable && v.width > 0 && v.left > maxX) {
                maxX = v.left
                rightmostClickable = v
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) stack.addLast(v.getChildAt(i))
            }
        }
        return rightmostClickable
    }

    internal fun dispatchPreferenceClick(
        activity: Activity,
        state: ChatroomOverlayState,
        entry: PrefEntry
    ) {

        if (entry.isMoreMembers) {
            val roomId = state.lastData?.roomId
                ?: activity.intent?.getStringExtra("RoomInfo_Id")
                ?: activity.intent?.getStringExtra("Chat_User")
                ?: ""
            if (roomId.isNotBlank() && launchSeeRoomMemberUi(activity, roomId, state.lastData?.title.orEmpty())) {
                return
            }
        }

        val prefScreen = resolvePreferenceScreen(activity)
        val treeClick = findOnPreferenceTreeClickMethod(activity.javaClass, entry.prefObj.javaClass)
        if (treeClick != null && prefScreen != null) {
            try {
                treeClick.isAccessible = true
                val handled = treeClick.invoke(activity, prefScreen, entry.prefObj) as? Boolean ?: false
                if (handled) {
                    DxLog.i(TAG, "Dispatched '${entry.title}' via onPreferenceTreeClick(key=${entry.key})")
                    return
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "onPreferenceTreeClick('${entry.title}') failed: ${t.message}")
            }
        }

        val listView = state.nativeListRef?.get()
        if (listView != null && entry.position >= 0) {
            try {
                val id = listView.adapter?.getItemId(entry.position) ?: entry.position.toLong()
                val v = entry.rowViewRef?.get()
                    ?: listView.getChildAt(entry.position - listView.firstVisiblePosition)
                    ?: View(activity)
                val itemListener = listView.onItemClickListener
                if (itemListener != null) {
                    itemListener.onItemClick(listView, v, entry.position, id)
                    DxLog.i(TAG, "Dispatched '${entry.title}' via listView.onItemClickListener(pos=${entry.position})")
                    return
                }
                if (listView.performItemClick(v, entry.position, id)) {
                    DxLog.i(TAG, "Dispatched '${entry.title}' via listView.performItemClick")
                    return
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "performItemClick('${entry.title}') failed: ${t.message}")
            }
        }

        try {
            val rv = entry.rowViewRef?.get()
            if (rv != null) {
                if (rv.performClick()) return
                if (rv is ViewGroup) clickFirstClickableChild(rv)
            }
        } catch (_: Throwable) {
        }
    }

    private fun launchSeeRoomMemberUi(activity: Activity, roomId: String, title: String): Boolean {
        val candidates = listOf(
            "com.tencent.mm.chatroom.ui.SeeRoomMemberUI",
            "com.tencent.mm.chatroom.ui.ChatroomMemberSearchUI"
        )
        for (clsName in candidates) {
            try {
                val intent = Intent().setClassName(activity.packageName, clsName).apply {
                    putExtra("RoomInfo_Id", roomId)
                    putExtra("Chat_User", roomId)
                    putExtra("mRoomId", roomId)
                    putExtra("Is_Chatroom", true)
                    putExtra("fromChatting", true)
                    val countMatch = Regex("\\((\\d+)\\)").find(title)
                    val memberCount = countMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
                    if (memberCount != null) {
                        putExtra("RoomInfo_Count", memberCount)
                    }
                    activity.intent?.extras?.let { src ->
                        if (src.containsKey("Is_RoomOwner")) putExtra("Is_RoomOwner", src.getBoolean("Is_RoomOwner"))
                        if (src.containsKey("is_chatroom_owner")) putExtra("is_chatroom_owner", src.getBoolean("is_chatroom_owner"))
                    }
                }
                activity.startActivity(intent)
                DxLog.i(TAG, "Launched $clsName directly for roomId=$roomId")
                return true
            } catch (t: Throwable) {
                DxLog.w(TAG, "Direct $clsName launch failed: ${t.message}")
            }
        }
        return false
    }

    private fun clickFirstClickableChild(vg: ViewGroup): Boolean {
        for (i in 0 until vg.childCount) {
            val ch = vg.getChildAt(i)
            if (ch.hasOnClickListeners() && ch.performClick()) return true
            if (ch is ViewGroup && clickFirstClickableChild(ch)) return true
        }
        return false
    }

    internal fun toggleNativeCheckBoxPreference(
        activity: Activity,
        state: ChatroomOverlayState,
        entry: PrefEntry,
        targetChecked: Boolean,
        onPostSync: () -> Unit
    ) {
        val pref = entry.prefObj
        var dispatchedBy = ""

        val sp = try {
            activity.getSharedPreferences("${activity.packageName}_preferences", Context.MODE_PRIVATE)
        } catch (_: Throwable) {
            null
        }
        val spBefore = if (sp != null && entry.key.isNotBlank()) sp.getBoolean(entry.key, false) else false
        val prefSwBefore = findPrefBoundSwitchBtn(pref)
        val chkBefore = readPrefDirectIsChecked(pref)

        setPrefChecked(pref, targetChecked, entry.rowViewRef?.get())
        val chkAfterSet = readPrefDirectIsChecked(pref)

        if (invokePreferenceOnChangeListener(pref, targetChecked)) {
            dispatchedBy = "onPreferenceChangeListener"
        }

        if (dispatchedBy.isEmpty()) {
            val prefScreen = resolvePreferenceScreen(activity)
            val treeClick = findOnPreferenceTreeClickMethod(activity.javaClass, pref.javaClass)
            if (treeClick != null && prefScreen != null) {
                try {
                    treeClick.isAccessible = true
                    val handled = treeClick.invoke(activity, prefScreen, pref) as? Boolean ?: false
                    if (handled) dispatchedBy = "onPreferenceTreeClick"
                } catch (t: Throwable) {
                    DxLog.w(TAG, "onPreferenceTreeClick('${entry.title}') failed: ${t.message}")
                }
            }
        }

        if (dispatchedBy.isEmpty()) {
            val listView = state.nativeListRef?.get()
            val rowView = entry.rowViewRef?.get()
                ?: if (listView != null && entry.position in 0 until (listView.adapter?.count ?: 0)) {
                    try { listView.adapter.getView(entry.position, null, listView) } catch (_: Throwable) { null }
                } else {
                    null
                }
            val switchBtn = rowView?.let { findMmSwitchBtn(it) }
            if (switchBtn != null && invokeMmSwitchToggle(switchBtn, targetChecked)) {
                dispatchedBy = "MMSwitchBtn.onStatusChange"
            }
        }

        if (dispatchedBy.isEmpty()) {
            dispatchPreferenceClick(activity, state, entry)
            dispatchedBy = "dispatchPreferenceClick"
        }

        val spAfter = if (sp != null && entry.key.isNotBlank()) sp.getBoolean(entry.key, false) else false
        val chkAfterDispatch = readPrefDirectIsChecked(pref)
        DxLog.i(
            TAG,
            "Toggled '${entry.title}' (key=${entry.key}) -> $targetChecked via $dispatchedBy " +
                "[cls=${pref.javaClass.simpleName} hasSw=${prefSwBefore != null} " +
                "chk=$chkBefore->$chkAfterSet->$chkAfterDispatch sp=$spBefore->$spAfter]"
        )

        val decor = activity.window?.decorView
        decor?.postDelayed({
            if (!activity.isFinishing && !activity.isDestroyed) {
                state.switchAnimLockUntilMs = 0L
                onPostSync()
            }
        }, 360L)
        decor?.postDelayed({
            if (!activity.isFinishing && !activity.isDestroyed) {
                onPostSync()
            }
        }, 760L)
    }

    private fun invokePreferenceOnChangeListener(pref: Any, newValue: Boolean): Boolean {

        var c: Class<*>? = pref.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                try {
                    f.isAccessible = true
                    val listener = f.get(pref) ?: continue
                    if (listener === pref || listener is Context || listener is View || listener is CharSequence) continue
                    val cb = listener.javaClass.methods.firstOrNull { m ->
                        m.declaringClass != Any::class.java &&
                            m.parameterTypes.size == 2 &&
                            m.parameterTypes[0].isAssignableFrom(pref.javaClass) &&
                            m.parameterTypes[1] == Any::class.java &&
                            m.returnType == Boolean::class.javaPrimitiveType
                    }
                    if (cb != null) {
                        cb.isAccessible = true
                        val ok = cb.invoke(listener, pref, java.lang.Boolean.valueOf(newValue)) as? Boolean ?: false
                        if (ok) return true
                    }
                } catch (_: Throwable) {
                }
            }

            val callM = c.declaredMethods.firstOrNull { m ->
                !Modifier.isStatic(m.modifiers) &&
                    m.name == "callChangeListener" &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == Any::class.java &&
                    m.returnType == Boolean::class.javaPrimitiveType
            }
            if (callM != null) {
                try {
                    callM.isAccessible = true
                    val ok = callM.invoke(pref, java.lang.Boolean.valueOf(newValue)) as? Boolean ?: false
                    if (ok) return true
                } catch (_: Throwable) {
                }
            }
            c = c.superclass
        }
        return false
    }

    internal fun findMmSwitchBtn(root: View): View? {
        if (root.javaClass.simpleName.contains("SwitchBtn") || root is android.widget.Checkable) {
            return root
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findMmSwitchBtn(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun invokeMmSwitchToggle(switchBtn: View, targetChecked: Boolean): Boolean {
        val setCheck = findBooleanSetter(switchBtn.javaClass, listOf("setCheck", "setChecked"))
        if (setCheck != null) {
            try {
                setCheck.isAccessible = true
                setCheck.invoke(switchBtn, targetChecked)
            } catch (_: Throwable) {
            }
        }

        var c: Class<*>? = switchBtn.javaClass
        while (c != null && c != View::class.java && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                try {
                    f.isAccessible = true
                    val listener = f.get(switchBtn) ?: continue
                    val cb = listener.javaClass.methods.firstOrNull { m ->
                        m.declaringClass != Any::class.java &&
                            m.name == "onStatusChange" &&
                            m.parameterTypes.size == 1 &&
                            m.parameterTypes[0] == Boolean::class.javaPrimitiveType &&
                            m.returnType == Void.TYPE
                    }
                    if (cb != null) {
                        cb.isAccessible = true
                        cb.invoke(listener, targetChecked)
                        return true
                    }
                } catch (_: Throwable) {
                }
            }
            c = c.superclass
        }
        return false
    }

    private fun resolvePreferenceScreen(activity: Activity): Any? {
        var c: Class<*>? = activity.javaClass
        while (c != null && c != Activity::class.java && c != Any::class.java) {
            for (m in c.declaredMethods) {
                if (m.parameterTypes.isEmpty() &&
                    (m.name == "getPreferenceScreen" || m.returnType.name.endsWith("IPreferenceScreen") || m.returnType.simpleName == "q")
                ) {
                    try {
                        m.isAccessible = true
                        val v = m.invoke(activity)
                        if (v != null && (v is Adapter || v.javaClass.name.contains("preference", ignoreCase = true))) {
                            return v
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            c = c.superclass
        }
        return null
    }

    private fun findOnPreferenceTreeClickMethod(actCls: Class<*>, prefCls: Class<*>): Method? {
        var c: Class<*>? = actCls
        while (c != null && c != Activity::class.java && c != Any::class.java) {
            for (m in c.declaredMethods) {
                if (m.name == "onPreferenceTreeClick" && m.parameterTypes.size == 2 &&
                    m.parameterTypes[1].isAssignableFrom(prefCls)
                ) {
                    return m
                }
            }
            c = c.superclass
        }
        return null
    }

    internal fun readPrefKey(pref: Any): String {
        val m = findZeroArgStringMethod(pref.javaClass, listOf("getKey", "r"))
        if (m != null) {
            try {
                m.isAccessible = true
                val s = m.invoke(pref) as? String
                if (!s.isNullOrBlank()) return s
            } catch (_: Throwable) {
            }
        }

        var c: Class<*>? = pref.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (f.type == String::class.java && !Modifier.isStatic(f.modifiers)) {
                    try {
                        f.isAccessible = true
                        val s = f.get(pref) as? String ?: continue
                        if (s.length in 3..48 && s.all { it.isLowerCase() || it.isDigit() || it == '_' }) {
                            return s
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            c = c.superclass
        }
        return ""
    }

    internal fun readPrefTitle(pref: Any): String {
        val m = findZeroArgCharSeqMethod(pref.javaClass, listOf("getTitle", "s"))
        if (m != null) {
            try {
                m.isAccessible = true
                val cs = m.invoke(pref) as? CharSequence
                if (!cs.isNullOrBlank()) return cs.toString()
            } catch (_: Throwable) {
            }
        }
        return ""
    }

    internal fun readPrefSummary(pref: Any): String {
        val m = findZeroArgCharSeqMethod(pref.javaClass, listOf("getSummary", "y"))
        if (m != null) {
            try {
                m.isAccessible = true
                val cs = m.invoke(pref) as? CharSequence
                if (!cs.isNullOrBlank()) return cs.toString()
            } catch (_: Throwable) {
            }
        }
        return ""
    }

    internal fun scrapeLongCharSequenceField(pref: Any, exclude: String): String {
        var best = ""
        var c: Class<*>? = pref.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (CharSequence::class.java.isAssignableFrom(f.type)) {
                    try {
                        f.isAccessible = true
                        val s = (f.get(pref) as? CharSequence)?.toString()?.trim().orEmpty()
                        if (s.isNotBlank() && s != exclude && !s.startsWith("room_") && s.length > best.length) {
                            best = s
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            c = c.superclass
        }
        return best
    }

    internal fun isCheckBoxPreference(pref: Any, mountedRow: View?): Boolean {
        var c: Class<*>? = pref.javaClass
        while (c != null && c != Any::class.java) {
            if (c.simpleName.contains("CheckBoxPreference") || c.simpleName.contains("SwitchPreference")) {
                return true
            }
            c = c.superclass
        }
        if (mountedRow != null && findMmSwitchBtn(mountedRow) != null) return true
        return false
    }

    internal fun readPrefChecked(pref: Any, rowView: View?): Boolean {

        val sw = rowView?.let { findMmSwitchBtn(it) }
        if (sw != null) {
            val swM = findZeroArgBooleanMethod(sw.javaClass, listOf("isCheck", "isChecked"))
            if (swM != null) {
                try {
                    swM.isAccessible = true
                    return (swM.invoke(sw) as? Boolean) == true
                } catch (_: Throwable) {
                }
            }
            val desc = sw.contentDescription?.toString().orEmpty()
            if (desc.contains("已开启") || desc.contains("已打开") || desc.equals("ON", ignoreCase = true)) return true
            if (desc.contains("已关闭") || desc.equals("OFF", ignoreCase = true)) return false

            try {
                val f = sw.javaClass.declaredFields.firstOrNull {
                    !Modifier.isStatic(it.modifiers) &&
                        it.type == Boolean::class.javaPrimitiveType &&
                        (it.name == "x" || it.name.contains("check", ignoreCase = true))
                }
                if (f != null) {
                    f.isAccessible = true
                    return f.getBoolean(sw)
                }
            } catch (_: Throwable) {
            }
        }

        val prefSw = findPrefBoundSwitchBtn(pref)
        if (prefSw != null && prefSw !== sw) {
            readMmSwitchChecked(prefSw)?.let { return it }
        }

        readPrefDirectIsChecked(pref)?.let { return it }

        try {
            val cbCls = findCheckBoxPreferenceClass(pref.javaClass) ?: pref.javaClass
            val f = cbCls.declaredFields.firstOrNull {
                !Modifier.isStatic(it.modifiers) && it.type == Boolean::class.javaPrimitiveType
            }
            if (f != null) {
                f.isAccessible = true
                return f.getBoolean(pref)
            }
        } catch (_: Throwable) {
        }
        return false
    }

    private fun findCheckBoxPreferenceClass(cls: Class<*>): Class<*>? {
        var c: Class<*>? = cls
        while (c != null && c != Any::class.java) {
            if (c.simpleName.contains("CheckBoxPreference") || c.simpleName.contains("SwitchPreference")) {
                return c
            }
            c = c.superclass
        }
        return null
    }

    private fun readPrefDirectIsChecked(pref: Any): Boolean? {

        val cbCls = findCheckBoxPreferenceClass(pref.javaClass)
        if (cbCls != null) {
            val declaredGetter = cbCls.declaredMethods.firstOrNull { m ->
                !Modifier.isStatic(m.modifiers) &&
                    Modifier.isPublic(m.modifiers) &&
                    m.parameterTypes.isEmpty() &&
                    m.returnType == Boolean::class.javaPrimitiveType
            }
            if (declaredGetter != null) {
                try {
                    declaredGetter.isAccessible = true
                    return (declaredGetter.invoke(pref) as? Boolean) == true
                } catch (_: Throwable) {
                }
            }
        }
        val named = findZeroArgBooleanMethod(pref.javaClass, listOf("isChecked", "R", "V", "K", "S", "W"))
        if (named != null) {
            try {
                named.isAccessible = true
                return (named.invoke(pref) as? Boolean) == true
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun findPrefBoundSwitchBtn(pref: Any): View? {
        var c: Class<*>? = pref.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                try {
                    f.isAccessible = true
                    val v = f.get(pref) as? View ?: continue
                    if (v.javaClass.simpleName.contains("SwitchBtn") || v is android.widget.Checkable) {
                        return v
                    }
                } catch (_: Throwable) {
                }
            }
            c = c.superclass
        }
        return null
    }

    private fun readMmSwitchChecked(sw: View): Boolean? {
        val swM = findZeroArgBooleanMethod(sw.javaClass, listOf("isCheck", "isChecked"))
        if (swM != null) {
            try {
                swM.isAccessible = true
                return (swM.invoke(sw) as? Boolean) == true
            } catch (_: Throwable) {
            }
        }
        try {
            val f = sw.javaClass.declaredFields.firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.type == Boolean::class.javaPrimitiveType &&
                    (it.name == "x" || it.name.contains("check", ignoreCase = true))
            }
            if (f != null) {
                f.isAccessible = true
                return f.getBoolean(sw)
            }
        } catch (_: Throwable) {
        }
        return null
    }

    private fun syncMmSwitchChecked(sw: View, checked: Boolean) {
        val setCheck = findBooleanSetter(sw.javaClass, listOf("setCheck", "setChecked"))
        if (setCheck != null) {
            try {
                setCheck.isAccessible = true
                setCheck.invoke(sw, checked)
            } catch (_: Throwable) {
            }
        }

        try {
            val f = sw.javaClass.declaredFields.firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.type == Boolean::class.javaPrimitiveType &&
                    (it.name == "x" || it.name.contains("check", ignoreCase = true))
            }
            if (f != null) {
                f.isAccessible = true
                f.setBoolean(sw, checked)
            }
        } catch (_: Throwable) {
        }
    }

    private fun setPrefChecked(pref: Any, checked: Boolean, rowView: View? = null) {

        findPrefBoundSwitchBtn(pref)?.let { syncMmSwitchChecked(it, checked) }
        rowView?.let { findMmSwitchBtn(it) }?.let { syncMmSwitchChecked(it, checked) }

        val cbCls = findCheckBoxPreferenceClass(pref.javaClass)
        var invokedSetter = false
        if (cbCls != null) {
            for (m in cbCls.declaredMethods) {
                if (!Modifier.isStatic(m.modifiers) &&
                    Modifier.isPublic(m.modifiers) &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == Boolean::class.javaPrimitiveType &&
                    m.returnType == Void.TYPE
                ) {
                    try {
                        m.isAccessible = true
                        m.invoke(pref, checked)
                        invokedSetter = true
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        if (!invokedSetter || readPrefDirectIsChecked(pref) != checked) {
            try {
                val targetCls = cbCls ?: pref.javaClass
                val f = targetCls.declaredFields.firstOrNull {
                    !Modifier.isStatic(it.modifiers) && it.type == Boolean::class.javaPrimitiveType
                }
                if (f != null) {
                    f.isAccessible = true
                    f.setBoolean(pref, checked)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun findZeroArgStringMethod(cls: Class<*>, names: List<String>): Method? {
        for (n in names) {
            var c: Class<*>? = cls
            while (c != null && c != Any::class.java) {
                c.declaredMethods.firstOrNull {
                    it.name == n && it.parameterTypes.isEmpty() && it.returnType == String::class.java
                }?.let { return it }
                c = c.superclass
            }
        }
        return null
    }

    private fun findZeroArgCharSeqMethod(cls: Class<*>, names: List<String>): Method? {
        for (n in names) {
            var c: Class<*>? = cls
            while (c != null && c != Any::class.java) {
                c.declaredMethods.firstOrNull {
                    it.name == n && it.parameterTypes.isEmpty() &&
                        CharSequence::class.java.isAssignableFrom(it.returnType)
                }?.let { return it }
                c = c.superclass
            }
        }
        return null
    }

    private fun findZeroArgBooleanMethod(cls: Class<*>, names: List<String>): Method? {
        for (n in names) {
            var c: Class<*>? = cls
            while (c != null && c != Any::class.java) {
                c.declaredMethods.firstOrNull {
                    it.name == n && it.parameterTypes.isEmpty() &&
                        it.returnType == Boolean::class.javaPrimitiveType
                }?.let { return it }
                c = c.superclass
            }
        }
        return null
    }

    private fun findBooleanSetter(cls: Class<*>, names: List<String>): Method? {
        for (n in names) {
            var c: Class<*>? = cls
            while (c != null && c != Any::class.java) {
                c.declaredMethods.firstOrNull {
                    it.name == n && it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == Boolean::class.javaPrimitiveType
                }?.let { return it }
                c = c.superclass
            }
        }
        return null
    }

    internal fun findMethodInHierarchy(cls: Class<*>, name: String): Method? {
        var c: Class<*>? = cls
        while (c != null && c != Any::class.java) {
            c.declaredMethods.firstOrNull { it.name == name && it.parameterTypes.isEmpty() }?.let { return it }
            c = c.superclass
        }
        return null
    }

    internal fun findNativeListView(root: ViewGroup): ListView? {
        val byId = root.findViewById<View>(android.R.id.list)
        if (byId is ListView) return byId
        val stack = ArrayDeque<View>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val v = stack.removeFirst()
            if (v.tag == ChatroomInfoEngine.TAG_OVERLAY) continue
            if (v is ListView) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) stack.addLast(v.getChildAt(i))
            }
        }
        return null
    }

    internal fun findNativeActionBar(root: ViewGroup): View? =
        findFirstByClassName(root, "ActionBarContainer")

    internal fun findFirstByClassName(root: ViewGroup, simpleName: String): View? {
        val stack = ArrayDeque<View>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val v = stack.removeFirst()
            if (v.tag == ChatroomInfoEngine.TAG_OVERLAY) continue
            if (v.javaClass.simpleName == simpleName) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) stack.addLast(v.getChildAt(i))
            }
        }
        return null
    }

    internal fun collectVisibleTexts(root: View): List<String> {
        val out = ArrayList<String>()
        val stack = ArrayDeque<View>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val v = stack.removeFirst()
            if (v.visibility != View.VISIBLE) continue
            if (v is TextView) {
                val s = v.text?.toString()?.trim().orEmpty()
                if (s.isNotBlank()) out.add(s)
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) stack.addLast(v.getChildAt(i))
            }
        }
        return out
    }
}
