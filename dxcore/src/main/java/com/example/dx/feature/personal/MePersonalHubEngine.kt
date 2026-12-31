package com.example.dx.feature.personal

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.RelativeLayout
import android.widget.Toast
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.feature.globalBg.MaterialMonetPalette
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

object MePersonalHubEngine {
    private const val TAG = "DxMePersonalHub"
    private const val OWNER_KEY = "infra_me_personal_hub"
    private const val TAG_KEY_PREDRAW = 0x5A584D50
    private const val TAG_KEY_HUB_REF = 0x5A584D48
    private const val TAG_KEY_SYNC_SIG = 0x5A584D53
    private const val MAX_WALK_DEPTH = 26

    internal const val REQ_PICK_SCHEDULE_FILE = 0x445C

    private const val ACTION_HUB_SYNC = "io.github.fllbyx.dxwechat.ACTION_HUB_SYNC"
    private const val EXTRA_HUB_SYNC_JSON = "dx_hub_sync_json"

    @Volatile private var configRef: DxConfig? = null
    @Volatile private var hooksInstalled: Boolean = false
    @Volatile private var pendingImportCallback: (() -> Unit)? = null
    @Volatile private var syncEpoch: Int = 1
    @Volatile private var lastProviderPullMs: Long = 0L

    private val trackedActivities: MutableSet<Activity> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    fun registerActivity(act: Activity) {
        if (!act.javaClass.name.contains("LauncherUI")) return
        trackedActivities.add(act)
        act.window?.decorView?.let { attachPreDrawIfNeeded(act, it) }
    }

    fun install(
        appContext: Context,
        config: DxConfig,
        hooker: DxHooker
    ) {
        configRef = config
        if (hooksInstalled) return
        hooksInstalled = true
        hooker.registerOwnerResetCallback(OWNER_KEY) { hooksInstalled = false }

        registerHubBridgeReceiver(appContext)
        pullPendingBridgeAsync(appContext)

        try {
            com.example.dx.infra.DxActivityLifecycleHub.ensureInstalled(hooker)
            com.example.dx.infra.DxActivityLifecycleHub.registerOnResume(
                id = "infra.me_hub",
                priority = com.example.dx.infra.DxActivityLifecycleHub.PRIORITY_FEATURE
            ) { act ->
                if (act.javaClass.name.contains("LauncherUI")) {
                    trackedActivities.add(act)
                    pullPendingBridgeAsync(appContext)
                    if (config.isMeHubEnabled() && config.isMeHubPickupEnabled() && config.isPickupAutoWeChatScanEnabled()) {
                        com.example.dx.feature.globalBg.WeChatRealDataProvider.scanRecentWeChatPickupCodesAsync(appContext) { added ->
                            if (added > 0) refreshAllLiveActivities(config, force = true)
                        }
                    }
                    act.window?.decorView?.let { decor ->
                        attachPreDrawIfNeeded(act, decor)
                        if (config.isMeHubEnabled()) {
                            decor.post {
                                try {
                                    if (!act.isFinishing && !act.isDestroyed) {
                                        syncActivity(act)
                                    }
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    }
                }
            }

            val onActResult = Activity::class.java.getDeclaredMethod(
                "onActivityResult",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Intent::class.java
            )
            onActResult.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.me-hub.activity-result", onActResult) { chain ->
                val reqCode = (chain.args.getOrNull(0) as? Int) ?: -1
                val resCode = (chain.args.getOrNull(1) as? Int) ?: Activity.RESULT_CANCELED
                val data = chain.args.getOrNull(2) as? Intent
                val act = chain.thisObject as? Activity
                if (act != null && reqCode == REQ_PICK_SCHEDULE_FILE) {
                    handleScheduleFileResult(act, resCode, data)
                    return@hook null
                }
                chain.proceed()
            }

            DxLog.i(TAG, "MePersonalHubEngine installed (enabled=${config.isMeHubEnabled()})")
        } catch (t: Throwable) {
            DxLog.w(TAG, "MePersonalHubEngine hook skipped: ${t.message}")
        }
    }

    private fun registerHubBridgeReceiver(appContext: Context) {
        try {
            val rx = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    val json = intent?.getStringExtra(EXTRA_HUB_SYNC_JSON) ?: return
                    Thread({
                        try {
                            if (PersonalDataStore.applyBridgeDeltaJson(appContext, json)) {
                                DxLog.i(TAG, "Applied live hub sync broadcast from DX App")
                                refreshAllLiveActivities(force = true)
                            }
                        } catch (_: Throwable) {
                        }
                    }, "dx-hub-rx").start()
                }
            }
            val filter = IntentFilter(ACTION_HUB_SYNC)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(rx, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(rx, filter)
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "registerHubBridgeReceiver skipped: ${t.message}")
        }
    }

    private fun pullPendingBridgeAsync(appContext: Context) {
        val now = SystemClock.uptimeMillis()
        if (now - lastProviderPullMs < 1500L) return
        lastProviderPullMs = now
        Thread({
            try {
                if (PersonalDataStore.pullPendingFromDxAppProvider(appContext)) {
                    refreshAllLiveActivities(force = true)
                }
            } catch (_: Throwable) {
            }
        }, "dx-hub-pull").start()
    }

    @Suppress("DEPRECATION")
    fun launchScheduleImportPicker(activity: Activity, onImported: (() -> Unit)? = null) {
        pendingImportCallback = onImported
        val intents = listOf(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            },
            Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
        )
        for (intent in intents) {
            try {
                activity.startActivityForResult(intent, REQ_PICK_SCHEDULE_FILE)
                return
            } catch (_: Throwable) {
            }
        }
        pendingImportCallback = null
        Toast.makeText(activity, "无法拉起系统文件管理器", Toast.LENGTH_SHORT).show()
    }

    private fun handleScheduleFileResult(activity: Activity, resultCode: Int, data: Intent?) {
        val cb = pendingImportCallback
        pendingImportCallback = null
        val uri: Uri? = data?.data ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (resultCode != Activity.RESULT_OK || uri == null) return

        val appCtx = activity.applicationContext ?: activity
        Thread({
            val msg = try {
                val rawText = appCtx.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.readBytes().toString(Charsets.UTF_8)
                }.orEmpty()
                val curMeta = PersonalDataStore.load(appCtx).timetableMeta
                val res = ScheduleImportParser.parseAuto(rawText, curMeta)
                if (res.courses.isNotEmpty()) {
                    PersonalDataStore.replaceSchedule(appCtx, res.courses, res.meta)
                    res.message
                } else {
                    res.message
                }
            } catch (t: Throwable) {
                DxLog.e(TAG, "Schedule import failed: ${t.message}", t)
                "导入失败：${t.message}"
            }
            Handler(Looper.getMainLooper()).post {
                try {
                    Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show()
                    refreshAllLiveActivities(configRef, force = true)
                    cb?.invoke()
                } catch (_: Throwable) {
                }
            }
        }, "dx-schedule-import").start()
    }

    fun syncMeTabList(
        listVg: ViewGroup,
        activity: Activity,
        config: DxConfig? = configRef,
        scheme: MaterialMonetScheme? = null,
        force: Boolean = false
    ) {
        val cfg = config ?: configRef ?: return
        val lv = listVg as? ListView ?: return
        val enabled = cfg.isMeHubEnabled() &&
            (cfg.isMeHubScheduleEnabled() || cfg.isMeHubPickupEnabled() || cfg.isMeHubAnniversaryEnabled() || cfg.isMeHubNotesEnabled())

        val existing = lv.getTag(TAG_KEY_HUB_REF) as? MePersonalHubView
        if (!enabled) {
            if (existing != null) {
                try {
                    lv.removeFooterView(existing)
                } catch (_: Throwable) {
                }
                lv.setTag(TAG_KEY_HUB_REF, null)
                lv.setTag(TAG_KEY_SYNC_SIG, null)
            }
            return
        }

        val minuteBucket = (System.currentTimeMillis() / 60000L).toInt()
        val centeredMe = cfg.isMeAvatarCentered()
        val uiScalePct = cfg.getUiScalePct()
        val marginXPct = cfg.getChatCardMarginXPct()
        val fastSig = (syncEpoch shl 20) xor
            (PersonalDataStore.dataVersion.toInt() shl 10) xor
            (if (cfg.isMeHubScheduleEnabled()) 1 else 0) xor
            (if (cfg.isMeHubPickupEnabled()) 8 else 0) xor
            (if (cfg.isMeHubAnniversaryEnabled()) 2 else 0) xor
            (if (cfg.isMeHubNotesEnabled()) 4 else 0) xor
            (if (centeredMe) 0x40000 else 0) xor
            (uiScalePct shl 11) xor
            (marginXPct shl 15) xor
            (cfg.getMeHubCardRadiusDp() shl 4) xor
            ((scheme?.cardSurface ?: 0) and 0xFFFFFF) xor
            ((scheme?.primary ?: 0) shl 3) xor
            minuteBucket
        if (!force && existing != null && lv.getTag(TAG_KEY_SYNC_SIG) == fastSig) {
            return
        }

        val hub = existing ?: MePersonalHubView(activity).also { created ->
            try {
                lv.addFooterView(created, null, false)
                lv.setTag(TAG_KEY_HUB_REF, created)
                DxLog.i(TAG, "Mounted MePersonalHubView as Me-tab ListView footer")
            } catch (t: Throwable) {
                DxLog.w(TAG, "Failed mounting MePersonalHubView footer: ${t.message}")
                return
            }
        }

        applyHubContainerSpacing(hub, cfg)

        val resolvedScheme = scheme ?: run {
            val isDark = try {
                GlobalBgFeature.isEffectiveDarkMode(activity, cfg)
            } catch (_: Throwable) {
                DxHostBaseSdk.isEffectiveDarkMode(activity)
            }
            MaterialMonetPalette.resolve(
                ctx = activity,
                presetId = cfg.getDotLineAccent(),
                isDark = isDark,
                customSeedArgb = cfg.getDotLineCustomAccentRgb()
            )
        }
        hub.refresh(activity, cfg, resolvedScheme, force = force)
        lv.setTag(TAG_KEY_SYNC_SIG, fastSig)
    }

    private fun applyHubContainerSpacing(hub: MePersonalHubView, cfg: DxConfig) {
        val dm = hub.resources.displayMetrics
        val dp = dm.density
        val uiScale = cfg.uiScaleFactor().coerceIn(0.80f, 1.25f)
        val centered = cfg.isMeAvatarCentered()
        val sideRatio = if (centered) {
            (cfg.getChatCardMarginXPct().coerceIn(0, 18) / 100f).coerceIn(0.036f, 0.14f)
        } else {
            0.041f
        }
        val sidePad = (dm.widthPixels * sideRatio).toInt().coerceAtLeast((14f * dp * uiScale).toInt())
        val topPad = if (centered) (12f * dp * uiScale).toInt() else (2f * dp * uiScale).toInt()
        val bottomPad = ((if (centered) 124f else 112f) * dp * uiScale).toInt()
        if (hub.paddingLeft != sidePad || hub.paddingTop != topPad ||
            hub.paddingRight != sidePad || hub.paddingBottom != bottomPad
        ) {
            hub.setPadding(sidePad, topPad, sidePad, bottomPad)
        }
    }

    fun refreshAllLiveActivities(config: DxConfig? = configRef, force: Boolean = false) {
        if (config != null) configRef = config
        syncEpoch++
        val acts = synchronized(trackedActivities) { trackedActivities.toList() }
        for (act in acts) {
            if (act.isFinishing || act.isDestroyed) continue
            act.runOnUiThread {
                try {
                    syncActivity(act, force = force)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun attachPreDrawIfNeeded(act: Activity, decor: View) {
        if (decor.getTag(TAG_KEY_PREDRAW) == true) return
        decor.setTag(TAG_KEY_PREDRAW, true)
        val actRef = WeakReference(act)
        var lastMs = 0L
        decor.viewTreeObserver.addOnPreDrawListener {
            try {
                val cfg = configRef

                if (cfg != null && cfg.isMeHubEnabled() && !cfg.isFeatureEnabled("global_bg")) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastMs >= 700L) {
                        lastMs = now
                        val a = actRef.get()
                        if (a != null && !a.isFinishing && !a.isDestroyed) {
                            syncActivity(a)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
            true
        }
    }

    private fun syncActivity(act: Activity, force: Boolean = false) {
        val decor = act.window?.decorView ?: return
        val dp = decor.resources.displayMetrics.density
        walkForMeList(decor, dp, 0) { lv ->
            syncMeTabList(lv, act, configRef, scheme = null, force = force)
        }
    }

    private fun walkForMeList(node: View, dp: Float, depth: Int, onFound: (ListView) -> Unit) {
        if (depth > MAX_WALK_DEPTH || node.visibility != View.VISIBLE) return
        val clsName = node.javaClass.name
        if (clsName.startsWith("com.example.dx.") || clsName.startsWith("c0.")) return
        if (node is ListView && !clsName.contains("Conversation") && isMeTabList(node, dp)) {
            onFound(node)
            return
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                val c = node.getChildAt(i) ?: continue
                walkForMeList(c, dp, depth + 1, onFound)
            }
        }
    }

    private fun isMeTabList(lv: ListView, dp: Float): Boolean {
        if (lv.childCount == 0) return false
        val first = lv.getChildAt(0) ?: return false
        return com.example.dx.infra.TabPurifyEngine.isMeProfileHeader(first, dp)
    }
}
