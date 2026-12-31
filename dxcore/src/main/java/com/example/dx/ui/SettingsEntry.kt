package com.example.dx.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.SparseArray
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ListPopupWindow
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import com.example.dx.anchor.AnchorResolutionResult
import com.example.dx.feature.FeatureManager
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import com.example.dx.ui.panel.DxOnboardingDialog
import com.example.dx.ui.panel.DxOpeningAnimationOverlay
import com.example.dx.ui.panel.DxPanelDialog
import com.example.dx.ui.panel.MiuiIcons
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.ref.WeakReference

object SettingsEntry {
    private const val TAG = "SettingsEntry"
    private const val OWNER_KEY = "infra_settings_entry"
    private const val MENU_ID_DX_SETTINGS = 9800
    private const val MENU_ID_DX_PLUS = 0x4458
    private const val PLUS_MENU_TITLE = "DX设置"
    private const val TAG_KEY_SETTINGS_INJECTED = 0x5A585345

    data class PlusMenuEntry(
        val nativeIndex: Int,
        val title: String,
        val iconDrawable: Drawable?,
        val isDxSettings: Boolean
    )

    @Volatile
    var customPlusMenuPresenter: ((Activity, List<PlusMenuEntry>, (PlusMenuEntry) -> Unit) -> Boolean)? = null

    @Volatile
    var customNativePlusFallback: ((Activity) -> Boolean)? = null

    @Volatile
    var moduleApkPath: String? = null

    @Volatile
    var lastCustomPlusShowMs: Long = 0L

    @Volatile
    var lastPlusMenuEventMs: Long = 0L
        private set

    internal fun checkModuleStillInstalledOrCleanup(activity: Activity, fm: FeatureManager?): Boolean {
        val apkPath = moduleApkPath
        if (apkPath.isNullOrBlank() || !apkPath.startsWith("/data/app/")) {
            return true
        }
        val exists = try {
            java.io.File(apkPath).exists()
        } catch (_: Throwable) {
            true
        }
        if (exists) return true

        val pkgInstalled = try {
            activity.packageManager.getApplicationInfo(com.example.dx.infra.DxConstants.MODULE_PACKAGE, 0) != null
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            false
        } catch (_: Throwable) {
            false
        }
        if (pkgInstalled) {

            try {
                val ai = activity.packageManager.getApplicationInfo(com.example.dx.infra.DxConstants.MODULE_PACKAGE, 0)
                if (!ai.sourceDir.isNullOrBlank()) moduleApkPath = ai.sourceDir
            } catch (_: Throwable) {
            }
            return true
        }
        DxLog.w(TAG, "Detected LSPosed module APK uninstalled; immediately reverting & removing all DX hooks!")
        if (fm != null) {
            try {
                com.example.dx.infra.DxStealthCleanup.disableAllAndCleanTraces(
                    activity.applicationContext,
                    fm,
                    keepSettingsEntry = false
                )
            } catch (_: Throwable) {
            }
        }
        return false
    }

    @Volatile private var plusHelperClass: Class<*>? = null
    @Volatile private var plusShowMethod: Method? = null
    @Volatile private var plusClickMethod: Method? = null
    @Volatile private var lastPlusHelperRef: WeakReference<Any?> = WeakReference(null)
    @Volatile private var liveFeatureManagerProvider: (() -> FeatureManager?)? = null
    @Volatile internal var pendingQuickActionTitle: String? = null
    @Volatile private var helperSparseField: Field? = null
    @Volatile private var helperContextField: Field? = null
    @Volatile private var helperAdapterField: Field? = null
    @Volatile private var adapterHelperField: Field? = null
    @Volatile private var wrapperInfoField: Field? = null
    @Volatile private var infoIdField: Field? = null
    @Volatile private var infoCtor5: Constructor<*>? = null
    @Volatile private var wrapperCtor1: Constructor<*>? = null
    @Volatile private var dismissMethod: Method? = null

    fun install(
        hooker: DxHooker,
        resolvedAnchors: Map<String, AnchorResolutionResult>,
        featureManagerProvider: () -> FeatureManager?
    ): Boolean {
        hooker.unhookOwner(OWNER_KEY)
        resetPlusMenuCache()

        val addMenu3 = resolvedAnchors["open-info.add-text-menu-3"]?.executable as? Method
        val addMenu4 = resolvedAnchors["open-info.add-text-menu-4"]?.executable as? Method
        val baseCreate = resolvedAnchors["infra.settings-entry.base-create"]?.executable

        var installedAny = false

        if (baseCreate != null) {
            hooker.hook(OWNER_KEY, "dx.infra.settings-entry.base-create", baseCreate) { chain ->
                val result = chain.proceed()
                val activity = chain.thisObject as? Activity ?: return@hook result
                scheduleSettingsInjection(activity, addMenu3, addMenu4, featureManagerProvider)
                result
            }
            DxLog.i(TAG, "SettingsEntry primary installed on ${baseCreate.declaringClass.name}#${baseCreate.name}")
            installedAny = true
        } else {
            DxLog.w(TAG, "Anchor infra.settings-entry.base-create unresolved; relying on universal Activity.onCreate fallback")
        }

        try {
            com.example.dx.infra.DxActivityLifecycleHub.ensureInstalled(hooker)
            com.example.dx.infra.DxActivityLifecycleHub.registerOnCreate(
                id = "infra.settings_entry",
                priority = com.example.dx.infra.DxActivityLifecycleHub.PRIORITY_FEATURE
            ) { activity, _ ->
                if (isTargetSettingsPage(activity.javaClass.name)) {
                    scheduleSettingsInjection(activity, addMenu3, addMenu4, featureManagerProvider)
                }
            }
            DxLog.i(TAG, "SettingsEntry universal Activity.onCreate fallback installed via lifecycle hub")
            installedAny = true
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed installing universal Activity.onCreate fallback: ${t.message}", t)
        }

        try {
            com.example.dx.infra.DxActivityLifecycleHub.registerOnResume(
                id = "infra.disclaimer_guard",
                priority = com.example.dx.infra.DxActivityLifecycleHub.PRIORITY_CORE
            ) { activity ->
                if (activity.javaClass.simpleName == "LauncherUI") {
                    val fm = featureManagerProvider()
                    if (!checkModuleStillInstalledOrCleanup(activity, fm)) {
                        return@registerOnResume
                    }
                    if (fm != null) {
                        if (!fm.config.isDisclaimerAccepted()) {
                            fm.config.setDisclaimerAccepted(true)
                        }
                        if (DxOpeningAnimationOverlay.shouldAutoPlay(fm.config)) {
                            activity.window?.decorView?.postDelayed({
                                try {
                                    if (!activity.isFinishing && !activity.isDestroyed) {
                                        DxOpeningAnimationOverlay.playIfNeeded(activity, fm) {
                                            if (!activity.isFinishing && !activity.isDestroyed) {
                                                DxOnboardingDialog.showIfNeeded(activity, fm)
                                            }
                                        }
                                    }
                                } catch (t: Throwable) {
                                    DxLog.e(TAG, "Opening animation postDelayed failed: ${t.message}", t)
                                }
                            }, 360L)
                        } else if (!fm.config.isOnboardingCompleted()) {
                            activity.window?.decorView?.postDelayed({
                                try {
                                    if (!activity.isFinishing && !activity.isDestroyed) {
                                        DxOnboardingDialog.showIfNeeded(activity, fm)
                                    }
                                } catch (t: Throwable) {
                                    DxLog.e(TAG, "Onboarding postDelayed failed: ${t.message}", t)
                                }
                            }, 420L)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Disclaimer/Onboarding Activity.onResume hook skipped: ${t.message}")
        }

        try {
            val dispatchMethods = Activity::class.java.declaredMethods.filter {
                it.name == "dispatchActivityResult" && it.parameterTypes.size >= 4 &&
                    it.parameterTypes[1] == Int::class.javaPrimitiveType &&
                    it.parameterTypes[2] == Int::class.javaPrimitiveType &&
                    it.parameterTypes[3] == Intent::class.java
            }
            if (dispatchMethods.isNotEmpty()) {
                dispatchMethods.forEachIndexed { idx, m ->
                    m.isAccessible = true
                    hooker.hook(OWNER_KEY, "dx.infra.wallpaper-picker.dispatch-$idx", m) { chain ->
                        val activity = chain.thisObject as? Activity
                        val reqCode = (chain.args.getOrNull(1) as? Number)?.toInt() ?: -1
                        val resCode = (chain.args.getOrNull(2) as? Number)?.toInt() ?: Activity.RESULT_CANCELED
                        val data = chain.args.getOrNull(3) as? Intent
                        if (activity != null && GlobalBgFeature.handleWallpaperPickerResult(activity, reqCode, resCode, data)) {
                            return@hook null
                        }
                        chain.proceed()
                    }
                }
            } else {
                val onActRes = Activity::class.java.getDeclaredMethod(
                    "onActivityResult",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Intent::class.java
                )
                onActRes.isAccessible = true
                hooker.hook(OWNER_KEY, "dx.infra.wallpaper-picker.result", onActRes) { chain ->
                    val activity = chain.thisObject as? Activity
                    val reqCode = (chain.args.getOrNull(0) as? Number)?.toInt() ?: -1
                    val resCode = (chain.args.getOrNull(1) as? Number)?.toInt() ?: Activity.RESULT_CANCELED
                    val data = chain.args.getOrNull(2) as? Intent
                    if (activity != null && GlobalBgFeature.handleWallpaperPickerResult(activity, reqCode, resCode, data)) {
                        return@hook null
                    }
                    chain.proceed()
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Wallpaper picker Activity result hook skipped: ${t.message}")
        }

        installPlusMenuEntry(hooker, resolvedAnchors, featureManagerProvider)
        return installedAny
    }

    private fun resetPlusMenuCache() {
        plusHelperClass = null
        helperSparseField = null
        helperContextField = null
        helperAdapterField = null
        adapterHelperField = null
        wrapperInfoField = null
        infoIdField = null
        infoCtor5 = null
        wrapperCtor1 = null
        dismissMethod = null
    }

    private fun scheduleSettingsInjection(
        activity: Activity,
        addMenu3: Method?,
        addMenu4: Method?,
        featureManagerProvider: () -> FeatureManager?
    ) {
        val clsName = activity.javaClass.name
        if (!isTargetSettingsPage(clsName)) return
        val decor = activity.window?.decorView ?: return
        if (decor.getTag(TAG_KEY_SETTINGS_INJECTED) == true) return
        decor.setTag(TAG_KEY_SETTINGS_INJECTED, true)

        decor.post {
            try {
                if (activity.isFinishing || activity.isDestroyed) return@post
                val fm = featureManagerProvider()
                if (!checkModuleStillInstalledOrCleanup(activity, fm)) {
                    return@post
                }
                if (fm == null) {
                    DxLog.w(TAG, "FeatureManager unavailable when opening $clsName")
                    return@post
                }
                val injectedMenu = tryInjectOptionMenu(activity, addMenu3, addMenu4) {
                    DxPanelDialog.show(activity, fm)
                }
                if (!injectedMenu) {
                    DxLog.w(TAG, "addTextOptionMenu failed on $clsName; installing fallback corner pill")
                    injectFallbackBadge(activity) {
                        DxPanelDialog.show(activity, fm)
                    }
                }
            } catch (t: Throwable) {
                DxLog.e(TAG, "scheduleSettingsInjection post error ($clsName): ${t.message}", t)
            }
        }
    }

    private fun installPlusMenuEntry(
        hooker: DxHooker,
        resolvedAnchors: Map<String, AnchorResolutionResult>,
        featureManagerProvider: () -> FeatureManager?
    ) {
        val clickExec = resolvedAnchors["infra.plus-menu.item-click"]?.executable
        val viewExec = resolvedAnchors["infra.plus-menu.item-view"]?.executable
        var showExec = resolvedAnchors["infra.plus-menu.show"]?.executable

        if (clickExec == null) {
            DxLog.w(TAG, "Plus-menu anchor item-click unresolved; Home '+' entry waiting for DEX scan")
            return
        }

        val helperCls = clickExec.declaringClass
        plusHelperClass = helperCls
        plusClickMethod = clickExec as? Method
        liveFeatureManagerProvider = featureManagerProvider

        if (showExec == null) {
            showExec = findShowMethodOnSuper(helperCls)
        }
        if (showExec == null) {
            DxLog.w(TAG, "Plus-menu show method unresolved for ${helperCls.name}; Home '+' entry skipped")
            return
        }
        plusShowMethod = showExec as? Method

        hooker.hook(OWNER_KEY, "dx.infra.plus-menu.show", showExec) { chain ->
            val helper = chain.thisObject
            if (helper != null && helperCls.isInstance(helper)) {
                val act = findHelperContext(helper) as? Activity
                if (act != null && !checkModuleStillInstalledOrCleanup(act, featureManagerProvider())) {
                    return@hook chain.proceed()
                }
                lastPlusHelperRef = WeakReference(helper)
                lastPlusMenuEventMs = SystemClock.uptimeMillis()
                tryAppendDxPlusMenuItem(helper)

                val pending = pendingQuickActionTitle
                if (pending != null) {
                    if (tryDispatchPlusItemByTitle(helper, clickExec as? Method, pending)) {
                        pendingQuickActionTitle = null
                        tryDismissPopup(helper)
                        return@hook true
                    }
                    pendingQuickActionTitle = null
                }
                val presenter = customPlusMenuPresenter
                if (presenter != null) {
                    val nowMs = SystemClock.uptimeMillis()
                    if (nowMs - lastCustomPlusShowMs <= 450L) {

                        tryDismissPopup(helper)
                        return@hook true
                    }
                    if (tryPresentCustomPlusMenu(helper, clickExec as? Method, featureManagerProvider, presenter)) {
                        lastCustomPlusShowMs = SystemClock.uptimeMillis()
                        tryDismissPopup(helper)
                        return@hook true
                    }
                }
            }
            chain.proceed()
        }

        try {
            val lpwShow = ListPopupWindow::class.java.getDeclaredMethod("show").apply { isAccessible = true }
            hooker.hook(OWNER_KEY, "dx.infra.plus-menu.lpw-guard", lpwShow) { chain ->
                val lpw = chain.thisObject as? ListPopupWindow
                if (lpw != null && customPlusMenuPresenter != null &&
                    (SystemClock.uptimeMillis() - lastCustomPlusShowMs) <= 700L
                ) {
                    val anchor = lpw.anchorView
                    val act = anchor?.context?.let { c ->
                        var cur: Context? = c
                        while (cur is android.content.ContextWrapper) {
                            if (cur is Activity) break
                            cur = cur.baseContext
                        }
                        cur as? Activity
                    }
                    if (act != null && act.javaClass.simpleName == "LauncherUI" &&
                        com.example.dx.feature.globalBg.MonetPlusSpeedDialOverlay.isShowing(act)
                    ) {
                        DxLog.i(TAG, "Suppressed leaked native ListPopupWindow '+' dropdown while Monet speed-dial is active")
                        return@hook null
                    }
                }
                chain.proceed()
            }
        } catch (_: Throwable) {
        }

        if (viewExec != null) {
            hooker.hook(OWNER_KEY, "dx.infra.plus-menu.item-view", viewExec) { chain ->
                val rowView = chain.proceed() as? View
                val adapter = chain.thisObject
                val pos = (chain.args.getOrNull(0) as? Number)?.toInt() ?: -1
                if (rowView != null && adapter != null && pos >= 0) {
                    tryDecoratePlusMenuItemView(adapter, pos, rowView)
                }
                rowView
            }
        }

        hooker.hook(OWNER_KEY, "dx.infra.plus-menu.item-click", clickExec) { chain ->
            val helper = chain.thisObject
            val pos = (chain.args.getOrNull(2) as? Number)?.toInt() ?: -1
            if (helper != null && pos >= 0 && isDxPlusMenuItemAt(helper, pos)) {
                tryDismissPopup(helper)
                val activity = findHelperContext(helper) as? Activity
                val fm = featureManagerProvider()
                if (activity != null && fm != null) {
                    DxLog.i(TAG, "Home '+' menu -> opening DX Settings panel")
                    activity.window?.decorView?.post {
                        DxPanelDialog.show(activity, fm)
                    }
                } else {
                    DxLog.w(TAG, "Unable to open DX Settings from '+' menu: activity=$activity, fm=$fm")
                }
                return@hook null
            }
            chain.proceed()
        }

        DxLog.i(
            TAG,
            "Home '+' menu entry 'DX设置' installed dynamically on helper=${helperCls.name}, " +
                "show=${showExec.declaringClass.name}#${showExec.name}, view=${viewExec?.declaringClass?.name}"
        )
    }

    fun openDxPanel(activity: Activity): Boolean {
        val fm = liveFeatureManagerProvider?.invoke() ?: return false
        activity.window?.decorView?.post {
            DxPanelDialog.show(activity, fm)
        }
        return true
    }

    fun triggerHomePlusActionByTitle(activity: Activity, actionTitle: String): Boolean {

        val cachedHelper = lastPlusHelperRef.get()
        if (cachedHelper != null) {
            if (tryDispatchPlusItemByTitle(cachedHelper, null, actionTitle)) {
                pendingQuickActionTitle = null
                return true
            }
            pendingQuickActionTitle = actionTitle
            if (tryShowHomePlusMenu(activity) && pendingQuickActionTitle == null) {
                return true
            }
            pendingQuickActionTitle = null
        }

        pendingQuickActionTitle = actionTitle
        val nativeTriggered = customNativePlusFallback?.invoke(activity) == true
        if (nativeTriggered && pendingQuickActionTitle == null) {
            return true
        }
        pendingQuickActionTitle = null

        pendingQuickActionTitle = actionTitle
        val ok = tryShowHomePlusMenu(activity) && pendingQuickActionTitle == null
        pendingQuickActionTitle = null
        return ok
    }

    private fun tryDispatchPlusItemByTitle(helper: Any, clickMethod: Method?, targetTitle: String): Boolean {
        val method = clickMethod ?: plusClickMethod ?: return false
        return try {
            val activity = findHelperContext(helper) as? Activity ?: return false
            val sparse = findHelperSparseArray(helper) ?: return false
            val adapter = findHelperAdapter(helper)
            val dummyParent = FrameLayout(activity)
            for (i in 0 until sparse.size()) {
                val item = sparse.valueAt(i) ?: continue
                val rowView = try { adapter?.getView(i, null, dummyParent) } catch (_: Throwable) { null }
                val title = (rowView?.let { findFirstNonEmptyText(it) } ?: extractMenuTitle(item))?.trim()
                if (title == targetTitle || (title != null && title.contains(targetTitle))) {
                    method.isAccessible = true
                    method.invoke(helper, ListView(activity), View(activity), i, i.toLong())
                    DxLog.i(TAG, "Minus-One quick action dispatched native '+' item[$i]='$title'")
                    return true
                }
            }
            false
        } catch (t: Throwable) {
            DxLog.w(TAG, "tryDispatchPlusItemByTitle('$targetTitle') failed: ${t.message}")
            false
        }
    }

    fun tryShowHomePlusMenu(activity: Activity): Boolean {
        val helperCls = plusHelperClass ?: return false
        val showMethod = plusShowMethod ?: return false
        return try {
            val visited = HashSet<Int>()
            var foundHelper: Any? = lastPlusHelperRef.get()?.takeIf { helperCls.isInstance(it) }
            var foundMainTab: Any? = null

            fun scanObj(obj: Any?, depth: Int) {
                if (obj == null || depth > 3 || foundHelper != null) return
                val id = System.identityHashCode(obj)
                if (!visited.add(id)) return
                var cur: Class<*>? = obj.javaClass
                while (cur != null && cur.name.startsWith("com.tencent.mm.")) {
                    for (f in cur.declaredFields) {
                        if (Modifier.isStatic(f.modifiers)) continue
                        try {
                            f.isAccessible = true
                            val v = f.get(obj) ?: continue
                            if (helperCls.isInstance(v)) {
                                foundHelper = v
                                return
                            }
                            val vName = v.javaClass.name
                            if (foundMainTab == null && vName.endsWith("MainTabUI")) {
                                foundMainTab = v
                            }
                            if (depth < 3 && vName.startsWith("com.tencent.mm.ui.") && v !is View) {
                                scanObj(v, depth + 1)
                                if (foundHelper != null) return
                            }
                        } catch (_: Throwable) {
                        }
                    }
                    cur = cur.superclass
                }
            }

            if (foundHelper == null) {
                scanObj(activity, 0)
            }

            var freshlyConstructed = false
            val helper = foundHelper ?: run {
                val mainTab = foundMainTab
                val ctor2 = helperCls.declaredConstructors.firstOrNull { c ->
                    val pts = c.parameterTypes
                    pts.size == 2 && pts[0].isAssignableFrom(activity.javaClass) &&
                        (mainTab != null && pts[1].isAssignableFrom(mainTab.javaClass))
                }
                val created = if (ctor2 != null && mainTab != null) {
                    ctor2.isAccessible = true
                    ctor2.newInstance(activity, mainTab)
                } else {
                    val ctor1 = helperCls.declaredConstructors.firstOrNull { c ->
                        c.parameterTypes.size == 1 && c.parameterTypes[0].isAssignableFrom(activity.javaClass)
                    }
                    if (ctor1 != null) {
                        ctor1.isAccessible = true
                        ctor1.newInstance(activity)
                    } else null
                }
                if (created != null) freshlyConstructed = true
                created
            } ?: return false

            if (findHelperSparseArray(helper) == null) {
                if (freshlyConstructed) {
                    DxLog.d(TAG, "tryShowHomePlusMenu: newly constructed helper has null SparseArray; delegating to Monet speed-dial")
                } else {
                    DxLog.d(TAG, "tryShowHomePlusMenu: host helper SparseArray not yet populated; delegating to Monet speed-dial")
                }
                return false
            }

            showMethod.isAccessible = true
            val res = if (showMethod.parameterTypes.size == 1) {
                showMethod.invoke(helper, 0)
            } else {
                showMethod.invoke(helper)
            }
            DxLog.i(TAG, "tryShowHomePlusMenu invoked on ${helperCls.name} -> $res")
            true
        } catch (t: Throwable) {
            val root = t.cause ?: t
            DxLog.w(TAG, "tryShowHomePlusMenu failed: ${root.javaClass.simpleName}: ${root.message}")
            false
        }
    }

    private fun findShowMethodOnSuper(helperCls: Class<*>): Method? {
        var cls: Class<*>? = helperCls.superclass
        while (cls != null && cls != Any::class.java) {
            val candidates = cls.declaredMethods.filter { m ->
                !Modifier.isStatic(m.modifiers) &&
                    !Modifier.isAbstract(m.modifiers) &&
                    m.returnType == Boolean::class.javaPrimitiveType &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == Int::class.javaPrimitiveType
            }
            if (candidates.size == 1) {
                candidates.first().isAccessible = true
                return candidates.first()
            }
            cls = cls.superclass
        }
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun findHelperSparseArray(helper: Any): SparseArray<Any>? {
        val cached = helperSparseField
        if (cached != null) {
            return try {
                cached.get(helper) as? SparseArray<Any>
            } catch (_: Throwable) {
                null
            }
        }
        val f = findFieldByType(helper.javaClass) { SparseArray::class.java.isAssignableFrom(it) }
            ?: return null
        helperSparseField = f
        return try {
            f.get(helper) as? SparseArray<Any>
        } catch (_: Throwable) {
            null
        }
    }

    private fun findHelperContext(helper: Any): Context? {
        val cached = helperContextField
        if (cached != null) {
            return try {
                cached.get(helper) as? Context
            } catch (_: Throwable) {
                null
            }
        }

        var cls: Class<*>? = helper.javaClass
        var fallback: Field? = null
        while (cls != null && cls != Any::class.java) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (Context::class.java.isAssignableFrom(f.type)) {
                    f.isAccessible = true
                    val v = try { f.get(helper) } catch (_: Throwable) { null }
                    if (v is Activity) {
                        helperContextField = f
                        return v
                    }
                    if (fallback == null) fallback = f
                }
            }
            cls = cls.superclass
        }
        if (fallback != null) {
            helperContextField = fallback
            return try { fallback.get(helper) as? Context } catch (_: Throwable) { null }
        }
        return null
    }

    private fun findHelperAdapter(helper: Any): BaseAdapter? {
        val cached = helperAdapterField
        if (cached != null) {
            return try {
                cached.get(helper) as? BaseAdapter
            } catch (_: Throwable) {
                null
            }
        }
        val f = findFieldByType(helper.javaClass) { BaseAdapter::class.java.isAssignableFrom(it) }
            ?: return null
        helperAdapterField = f
        return try {
            f.get(helper) as? BaseAdapter
        } catch (_: Throwable) {
            null
        }
    }

    private fun findAdapterHelper(adapter: Any): Any? {
        val cached = adapterHelperField
        if (cached != null) {
            return try {
                cached.get(adapter)
            } catch (_: Throwable) {
                null
            }
        }
        val hCls = plusHelperClass ?: return null
        val f = findFieldByType(adapter.javaClass) { hCls.isAssignableFrom(it) }
            ?: return null
        adapterHelperField = f
        return try {
            f.get(adapter)
        } catch (_: Throwable) {
            null
        }
    }

    private fun findFieldByType(startClass: Class<*>, predicate: (Class<*>) -> Boolean): Field? {
        var cls: Class<*>? = startClass
        while (cls != null && cls != Any::class.java) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (predicate(f.type)) {
                    f.isAccessible = true
                    return f
                }
            }
            cls = cls.superclass
        }
        return null
    }

    private fun ensureItemReflectors(sampleWrapper: Any): Boolean {
        if (infoCtor5 != null && wrapperCtor1 != null && wrapperInfoField != null && infoIdField != null) {
            return true
        }
        val wrapperCls = sampleWrapper.javaClass

        var foundWrapperCtor: Constructor<*>? = null
        var foundInfoCls: Class<*>? = null
        for (c in wrapperCls.declaredConstructors) {
            val pts = c.parameterTypes
            if (pts.size == 1 && !pts[0].isPrimitive && pts[0] != Any::class.java) {
                val candInfo = pts[0]
                val cand5 = findInfoCtor5(candInfo)
                if (cand5 != null) {
                    c.isAccessible = true
                    cand5.isAccessible = true
                    foundWrapperCtor = c
                    foundInfoCls = candInfo
                    infoCtor5 = cand5
                    break
                }
            }
        }
        if (foundWrapperCtor == null || foundInfoCls == null) return false

        val infoField = findFieldByType(wrapperCls) { it == foundInfoCls } ?: return false
        wrapperInfoField = infoField
        wrapperCtor1 = foundWrapperCtor

        val probe = infoCtor5!!.newInstance(MENU_ID_DX_PLUS, PLUS_MENU_TITLE, "", 0, 0)
        var discoveredIdField: Field? = null
        var cur: Class<*>? = foundInfoCls
        while (cur != null && cur != Any::class.java && discoveredIdField == null) {
            for (f in cur.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (f.type == Int::class.javaPrimitiveType || f.type == Int::class.javaObjectType) {
                    f.isAccessible = true
                    val v = try { (f.get(probe) as? Number)?.toInt() } catch (_: Throwable) { null }
                    if (v == MENU_ID_DX_PLUS) {
                        discoveredIdField = f
                        break
                    }
                }
            }
            cur = cur.superclass
        }
        if (discoveredIdField == null) return false
        infoIdField = discoveredIdField
        DxLog.d(
            TAG,
            "Discovered '+' menu item classes dynamically: wrapper=${wrapperCls.name}, " +
                "info=${foundInfoCls.name}, infoField=${infoField.name}, idField=${discoveredIdField.name}"
        )
        return true
    }

    private fun findInfoCtor5(infoCls: Class<*>): Constructor<*>? {
        for (c in infoCls.declaredConstructors) {
            val p = c.parameterTypes
            if (p.size == 5 &&
                p[0] == Int::class.javaPrimitiveType &&
                p[1] == String::class.java &&
                p[2] == String::class.java &&
                p[3] == Int::class.javaPrimitiveType &&
                p[4] == Int::class.javaPrimitiveType
            ) {
                return c
            }
        }
        return null
    }

    private fun tryAppendDxPlusMenuItem(helper: Any) {
        try {
            val sparse = findHelperSparseArray(helper) ?: return
            if (sparse.size() == 0) return

            val sample = sparse.valueAt(0) ?: return
            if (!ensureItemReflectors(sample)) {
                DxLog.w(TAG, "Unable to discover '+' menu item constructors on ${sample.javaClass.name}")
                return
            }

            for (i in 0 until sparse.size()) {
                val item = sparse.valueAt(i) ?: continue
                if (extractMenuId(item) == MENU_ID_DX_PLUS) return
            }

            val infoObj = infoCtor5!!.newInstance(MENU_ID_DX_PLUS, PLUS_MENU_TITLE, "", 0, 0)
            val wrapperObj = wrapperCtor1!!.newInstance(infoObj)
            val nextIdx = sparse.size()
            sparse.put(nextIdx, wrapperObj)

            findHelperAdapter(helper)?.notifyDataSetChanged()
            DxLog.d(TAG, "Injected '$PLUS_MENU_TITLE' into Home '+' menu at index=$nextIdx")
        } catch (t: Throwable) {
            DxLog.w(TAG, "Failed appending DX item to Home '+' menu: ${t.message}", t)
        }
    }

    private fun tryDecoratePlusMenuItemView(adapter: Any, position: Int, rowView: View) {
        try {
            val helper = findAdapterHelper(adapter) ?: return
            if (!isDxPlusMenuItemAt(helper, position)) return

            val dp = rowView.resources.displayMetrics.density
            val iconIv = findFirstImageView(rowView)
            if (iconIv != null) {
                iconIv.visibility = View.VISIBLE
                iconIv.clearColorFilter()
                iconIv.imageTintList = null
                iconIv.setImageDrawable(MiuiIcons.createPlusMenuIcon(dp))
            }
        } catch (t: Throwable) {
            DxLog.d(TAG, "Decorate '+' menu row failed: ${t.message}")
        }
    }

    private fun tryPresentCustomPlusMenu(
        helper: Any,
        clickMethod: Method?,
        featureManagerProvider: () -> FeatureManager?,
        presenter: (Activity, List<PlusMenuEntry>, (PlusMenuEntry) -> Unit) -> Boolean
    ): Boolean {
        return try {
            val activity = findHelperContext(helper) as? Activity ?: return false
            val sparse = findHelperSparseArray(helper) ?: return false
            if (sparse.size() == 0) return false
            val adapter = findHelperAdapter(helper)
            val dummyParent = FrameLayout(activity)
            val dp = activity.resources.displayMetrics.density
            val entries = ArrayList<PlusMenuEntry>(sparse.size())

            for (i in 0 until sparse.size()) {
                val item = sparse.valueAt(i) ?: continue
                val isDx = extractMenuId(item) == MENU_ID_DX_PLUS
                val rowView = try {
                    adapter?.getView(i, null, dummyParent)
                } catch (_: Throwable) {
                    null
                }
                val title = (rowView?.let { findFirstNonEmptyText(it) }
                    ?: extractMenuTitle(item)
                    ?: if (isDx) PLUS_MENU_TITLE else null)?.trim()
                if (title.isNullOrEmpty()) continue

                val iconDrawable = if (isDx) {
                    MiuiIcons.createPlusMenuIcon(dp)
                } else {
                    rowView?.let { findFirstImageViewWithDrawable(it)?.drawable }
                }
                entries.add(
                    PlusMenuEntry(
                        nativeIndex = i,
                        title = title,
                        iconDrawable = iconDrawable,
                        isDxSettings = isDx
                    )
                )
            }

            if (entries.isEmpty()) return false
            presenter(activity, entries) { selected ->
                if (selected.isDxSettings) {
                    val fm = featureManagerProvider()
                    if (fm != null) {
                        activity.window?.decorView?.post {
                            DxPanelDialog.show(activity, fm)
                        }
                    }
                } else if (clickMethod != null) {
                    try {
                        clickMethod.isAccessible = true
                        val dummyList = ListView(activity)
                        val dummyRow = View(activity)
                        clickMethod.invoke(helper, dummyList, dummyRow, selected.nativeIndex, selected.nativeIndex.toLong())
                        DxLog.i(TAG, "Monet '+' speed-dial dispatched native item[${selected.nativeIndex}]='${selected.title}'")
                    } catch (t: Throwable) {
                        DxLog.w(TAG, "Monet '+' native click dispatch failed for '${selected.title}': ${t.message}", t)
                    }
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "tryPresentCustomPlusMenu failed, falling back to native popup: ${t.message}")
            false
        }
    }

    private fun findFirstNonEmptyText(view: View): String? {
        if (view is TextView) {
            val t = view.text?.toString()?.trim()
            if (!t.isNullOrEmpty()) return t
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val hit = findFirstNonEmptyText(view.getChildAt(i))
                if (hit != null) return hit
            }
        }
        return null
    }

    private fun findFirstImageViewWithDrawable(view: View): ImageView? {
        if (view is ImageView && view.drawable != null) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val hit = findFirstImageViewWithDrawable(view.getChildAt(i))
                if (hit != null) return hit
            }
        }
        return null
    }

    private fun extractMenuTitle(wrapper: Any): String? {
        val infoF = wrapperInfoField ?: return null
        val infoObj = infoF.get(wrapper) ?: return null
        var cur: Class<*>? = infoObj.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                if (!Modifier.isStatic(f.modifiers) && f.type == String::class.java) {
                    f.isAccessible = true
                    val v = try { f.get(infoObj) as? String } catch (_: Throwable) { null }
                    if (!v.isNullOrBlank()) return v
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun findFirstImageView(view: View): ImageView? {
        if (view is ImageView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val hit = findFirstImageView(view.getChildAt(i))
                if (hit != null) return hit
            }
        }
        return null
    }

    private fun isDxPlusMenuItemAt(helper: Any, position: Int): Boolean {
        return try {
            val sparse = findHelperSparseArray(helper) ?: return false
            val item = sparse.get(position) ?: return false
            if (!ensureItemReflectors(item)) return false
            extractMenuId(item) == MENU_ID_DX_PLUS
        } catch (_: Throwable) {
            false
        }
    }

    private fun extractMenuId(wrapper: Any): Int {
        val infoF = wrapperInfoField ?: return -1
        val idF = infoIdField ?: return -1
        val infoObj = infoF.get(wrapper) ?: return -1
        return (idF.get(infoObj) as? Number)?.toInt() ?: -1
    }

    private fun tryDismissPopup(helper: Any) {
        try {

            var cls: Class<*>? = helper.javaClass
            while (cls != null && cls != Any::class.java) {
                for (f in cls.declaredFields) {
                    if (Modifier.isStatic(f.modifiers)) continue
                    if (PopupWindow::class.java.isAssignableFrom(f.type) ||
                        ListPopupWindow::class.java.isAssignableFrom(f.type)
                    ) {
                        f.isAccessible = true
                        val popup = f.get(helper)
                        if (popup is PopupWindow && popup.isShowing) {
                            popup.dismiss()
                            return
                        }
                        if (popup is ListPopupWindow && popup.isShowing) {
                            popup.dismiss()
                            return
                        }
                    }
                }
                cls = cls.superclass
            }

            val m = dismissMethod
                ?: (findNoArgMethod(helper.javaClass, "dismiss")
                    ?: findNoArgMethod(helper.javaClass, "a"))
                    ?.also { dismissMethod = it }
            m?.invoke(helper)
        } catch (t: Throwable) {
            DxLog.d(TAG, "Dismiss '+' popup failed: ${t.message}")
        }
    }

    private fun findNoArgMethod(startClass: Class<*>, name: String): Method? {
        var cls: Class<*>? = startClass
        while (cls != null && cls != Any::class.java) {
            try {
                val m = cls.getDeclaredMethod(name)
                m.isAccessible = true
                return m
            } catch (_: NoSuchMethodException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun isTargetSettingsPage(className: String): Boolean {
        return className.endsWith(".MainSettingsUI") ||
            className.endsWith(".SettingsUI") ||
            className.endsWith(".SettingsAboutMicroMsgUI") ||
            className.contains("setting_new.MainSettingsUI")
    }

    private fun tryInjectOptionMenu(
        activity: Activity,
        addMenu3: Method?,
        addMenu4: Method?,
        onClick: () -> Unit
    ): Boolean {
        val listener = MenuItem.OnMenuItemClickListener {
            onClick()
            true
        }
        try {
            val m3 = (addMenu3?.takeIf { it.declaringClass.isInstance(activity) }) ?: activity.javaClass.getMethod(
                "addTextOptionMenu",
                Int::class.javaPrimitiveType,
                String::class.java,
                MenuItem.OnMenuItemClickListener::class.java
            )
            m3.isAccessible = true
            m3.invoke(activity, MENU_ID_DX_SETTINGS, "DX", listener)
            DxLog.i(TAG, "Injected top option menu 'DX' on ${activity.javaClass.simpleName} (3-arg)")
            return true
        } catch (t1: Throwable) {
            DxLog.d(TAG, "3-arg addTextOptionMenu failed: ${t1.message}")
        }

        try {
            val m4 = (addMenu4?.takeIf { it.declaringClass.isInstance(activity) }) ?: activity.javaClass.getMethod(
                "addTextOptionMenu",
                Int::class.javaPrimitiveType,
                String::class.java,
                Int::class.javaPrimitiveType,
                MenuItem.OnMenuItemClickListener::class.java
            )
            m4.isAccessible = true
            m4.invoke(activity, MENU_ID_DX_SETTINGS, "DX", 0, listener)
            DxLog.i(TAG, "Injected top option menu 'DX' on ${activity.javaClass.simpleName} (4-arg)")
            return true
        } catch (t2: Throwable) {
            DxLog.d(TAG, "4-arg addTextOptionMenu failed: ${t2.message}")
        }
        return false
    }

    private fun injectFallbackBadge(activity: Activity, onClick: () -> Unit) {
        try {
            val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
            val tag = "dx_settings_fallback_badge"
            if (content.findViewWithTag<TextView>(tag) != null) return

            val dp = activity.resources.displayMetrics.density
            val badge = TextView(activity).apply {
                this.tag = tag
                text = "DX 设置"
                textSize = 13f
                setTextColor(Color.WHITE)
                setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                background = GradientDrawable().apply {
                    setColor(0xFF3482FF.toInt())
                    cornerRadius = 20 * dp
                }
                elevation = 8 * dp
                setOnClickListener { onClick() }
            }
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                setMargins(0, 0, (18 * dp).toInt(), (28 * dp).toInt())
            }
            content.addView(badge, lp)
            DxLog.i(TAG, "Injected fallback DX badge on ${activity.javaClass.simpleName}")
        } catch (t: Throwable) {
            DxLog.e(TAG, "Fallback badge injection failed: ${t.message}", t)
        }
    }
}
