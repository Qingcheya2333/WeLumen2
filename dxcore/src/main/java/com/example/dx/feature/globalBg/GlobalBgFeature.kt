package com.example.dx.feature.globalBg

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.view.ViewOutlineProvider
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.text.Spannable
import android.text.TextPaint
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsetsController
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.example.dx.anchor.ModuleAssetLoader
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.infra.TabPurifyEngine
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.infra.DxLog
import com.example.dx.ui.SettingsEntry
import java.io.File
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

internal class FloatingNavState(
    var activityRef: WeakReference<Activity?> = WeakReference(null),
    var navBarRef: WeakReference<FloatingGoogleNavBarView?> = WeakReference(null),
    var bannerRef: WeakReference<HomeMonetBannerView?> = WeakReference(null),
    var filterBarRef: WeakReference<HomeConversationFilterBarView?> = WeakReference(null),
    var nativeTabRef: WeakReference<ViewGroup?> = WeakReference(null),
    var viewPagerRef: WeakReference<ViewGroup?> = WeakReference(null),
    var actionBarContainerRef: WeakReference<ViewGroup?> = WeakReference(null),
    var taskBarContainerRef: WeakReference<ViewGroup?> = WeakReference(null),
    var actionBarPlusRef: WeakReference<View>? = null,
    var taskBarPlusRef: WeakReference<View>? = null,
    var actionBarSearchRef: WeakReference<View>? = null,
    var chatHostRef: WeakReference<ViewGroup?> = WeakReference(null),
    var homeContainerRef: WeakReference<ViewGroup?> = WeakReference(null),
    var chatFooterRef: WeakReference<View?> = WeakReference(null),
    var isActivityResumed: Boolean = true,
    var lastActivityResumedMs: Long = 0L,
    var lastActivityPausedMs: Long = 0L,
    var wasChatOpen: Boolean = false,
    var wasHomeGoneInChat: Boolean = false,
    var isTouchDownInChat: Boolean = false,
    var didInteractiveSwipeDrag: Boolean = false,
    var chatEnteredAtMs: Long = 0L,
    var lastHandledAnimHash: Int = 0,
    var lastTappedCardRect: Rect? = null,
    var prevTappedCardRect: Rect? = null,
    var lastTappedCardRadiusPx: Float = 0f,
    var chatEnterAnimator: ValueAnimator? = null,
    var chatExitAnimator: ValueAnimator? = null,
    var chatEnterProgress: Float = 0f,
    var chatExitProgress: Float = 0f,
    var activeTransitionStyle: String = DxConfig.CHAT_ANIM_DEFAULT,
    var userRequestedExitAtMs: Long = 0L,
    var enterCancelReversing: Boolean = false,
    var persistentExitOverlayRef: WeakReference<ChatTransitionMaskView?> = WeakReference(null),
    var chatExitOverlayRef: WeakReference<ChatTransitionMaskView?> = WeakReference(null),
    var pendingExitSnapshot: Bitmap? = null,
    var pendingExitCapturedAtMs: Long = 0L,
    var selectedTab: Int = 0,
    var lastUserTabTapIdx: Int = -1,
    var lastUserTabTapMs: Long = 0L,
    var lastSysBarLight: Int = -1,
    var swipeDownX: Float = 0f,
    var swipeDownY: Float = 0f,
    var swipeEligible: Boolean = false,
    var swipeTriggered: Boolean = false,
    var lastProfileReadMs: Long = 0L,
    var cachedProfile: WeChatRealDataProvider.ProfileSnapshot? = null,
    var lastBadgeSyncMs: Long = 0L,
    var lastOverlayScanMs: Long = 0L,
    var cachedDesktopOverlayOpen: Boolean = false,
    var cachedSecondaryChatOverlay: Boolean = false,
    var lastChatHostScanMs: Long = 0L,
    var lastChatFooterSyncMs: Long = 0L,
    var lastSweptTab: Int = -1,
    var pendingTabSweep: Boolean = false,
    var lastPickupScanMs: Long = 0L,
    var lastExtraInsetMs: Long = 0L,
    var cachedExtraInsetPx: Int = 0,
    var cachedPositiveNavInsetPx: Int = 0,
    var lastAutoFadeWakeMs: Long = 0L,
    var lastDockPlusSyncMs: Long = 0L,
    var cachedDockPlusEnabled: Boolean = true,
    var pendingTabSweepRunnable: Runnable? = null,
    var lastMomentsAutoLaunchMs: Long = 0L,
    var lastNonDiscoverTab: Int = 0,
    var pendingSnapBackFromDiscover: Boolean = false,
    var convListRef: WeakReference<ViewGroup?> = WeakReference(null),
    var convListScrollPx: Int = 0
)

class GlobalBgFeature : BaseDxFeature() {
    override val key = "global_bg"
    override val displayName = "全局背景替换"
    override val description = "为微信首页、通讯录、发现、我、朋友圈及聊天页设置全局沉浸背景（内置默认插画，支持自定义图片热替换）"

    companion object {
        private const val TAG = "GlobalBg"
        internal const val REQ_PICK_CUSTOM_WALLPAPER = 0x4458
        internal const val REQ_PICK_BUBBLE_FROM = 0x4459
        internal const val REQ_PICK_BUBBLE_TO = 0x445A
        internal const val REQ_PICK_CUSTOM_FONT = 0x445B
        const val REQ_PICK_THEME_PACK = 0x5A63
        internal const val TAG_BG_LAYER = "dx_global_bg_layer"
        internal const val TAG_FLOATING_NAV = "dx_floating_google_nav"
        internal const val TAG_MONET_BANNER = "dx_home_monet_banner"
        internal const val TAG_HOME_FILTER_BAR = "dx_home_filter_bar"
        internal const val TAG_CONTACTS_SHORTCUT_BAR = "dx_contacts_shortcut_bar"
        internal const val TAG_CHAT_EXIT_MASK = "dx_chat_exit_mask"
        internal const val TAG_ME_CENTERED_HEADER = "dx_me_centered_header"
        internal const val TAG_KEY_ORIG_TOP_MARGIN = 0x5A584258
        internal const val TAG_KEY_ORIG_VIS = 0x5A584259
        internal const val TAG_KEY_ORIG_BG = 0x5A584247
        internal const val TAG_KEY_ORIG_TEXT = 0x5A584254
        internal const val TAG_KEY_ORIG_ALPHA = 0x5A584246
        internal const val TAG_KEY_ORIG_DRAWABLE = 0x5A584244
        internal const val TAG_KEY_ICON_TINTED = 0x5A584249
        internal const val TAG_KEY_ORIG_PADDING = 0x5A584245
        internal const val TAG_KEY_PLUS_HIDDEN = 0x5A584248
        private const val TAG_KEY_SEARCH_SHIFTED = 0x5A584253
        internal const val TAG_KEY_ORIG_DIVIDER = 0x5A584256
        internal const val TAG_KEY_FLUTTER_MOD = 0x5A58424B
        internal const val TAG_KEY_ORIG_PAINTS = 0x5A584250
        private const val TAG_KEY_WATCHED = 0x5A584257
        private const val TAG_KEY_LIST_REG = 0x5A58424C
        private const val TAG_KEY_BAR_REG = 0x5A584241
        internal const val TAG_KEY_ALPHA_PAINTS = 0x5A58424D
        internal const val TAG_KEY_AVATAR_MASK = 0x5A584252
        internal const val TAG_KEY_AVATAR_RAD = 0x5A584253
        internal const val TAG_KEY_ROW_STYLE_SIG = 0x5A58425A
        internal const val TAG_KEY_LIST_META = 0x5A58425B
        internal const val TAG_KEY_ORIG_BOTTOM_MARGIN = 0x5A58425C
        internal const val TAG_KEY_ORIG_CLIP_STATE = 0x5A58425D
        internal const val TAG_KEY_ORIG_TRANS_Z = 0x5A58425E
        internal const val TAG_KEY_PEEK_LAYOUT_WATCH = 0x5A58425F
        internal const val TAG_KEY_PEEK_EXPANDED = 0x5A584260
        internal const val TAG_KEY_CHAT_OVERLAY_SHIFT = 0x5A584261
        internal const val TAG_KEY_ORIG_SIZE = 0x5A584262
        internal const val TAG_KEY_ME_CENTERED_ORIG = 0x5A584263
        internal const val TAG_KEY_GLOBAL_RP_ALPHA = 0x5A584264
        internal const val TAG_KEY_AVATAR_SCALE = 0x5A584265
        internal const val TAG_KEY_ME_STATUS_ORIG_VIS = 0x5A584266
        internal const val TAG_KEY_ME_HEADER_ORIG_DIM = 0x5A584267
        internal const val TAG_KEY_FILTER_ORIG_HEIGHT = 0x5A584268
        internal const val TAG_KEY_FILTER_COLLAPSED = 0x5A584269
        internal const val TAG_KEY_SDK_ICON_APPLIED = 0x5A58426A
        internal const val TAG_KEY_FILTER_ORIG_MIN_HEIGHT = 0x5A58426B
        internal const val TAG_KEY_CONV_SCROLL_WATCHED = 0x5A58426C
        internal const val TAG_KEY_BUBBLE_RP_ALPHA = 0x5A585254

        internal const val RED_PACKET_TRANSPARENT_ALPHA = 0.78f

        @Volatile internal var cachedCardOpacityPct: Int = 88
        @Volatile internal var cachedDotLineStrokeLevel: Int = 1
        @Volatile internal var cachedChatCardMarginXPct: Int = 6
        @Volatile internal var cachedChatCardGapYPct: Int = 5
        @Volatile internal var cachedChatCardRadiusMode: Int = 1
        @Volatile internal var cachedPinnedStarEnabled: Boolean = true
        @Volatile internal var cachedLeftHanded: Boolean = false
        @Volatile internal var cachedUiScaleFactor: Float = 1.0f
        @Volatile internal var cachedRedPacketTransparent: Boolean = false
        @Volatile internal var cachedAppMsgFrosted: Boolean = false
        @Volatile internal var cachedHomeFilterEnabled: Boolean = false
        @Volatile internal var cachedHomeFilterTab: String = DxConfig.HOME_FILTER_ALL
        @Volatile internal var cachedMeAvatarCentered: Boolean = false
        @Volatile internal var cachedHideContactsTab: Boolean = false
        @Volatile internal var cachedHideDiscoverTab: Boolean = false
        @Volatile internal var cachedHideMeTab: Boolean = false
        @Volatile internal var cachedDiscoverDirectMoments: Boolean = false
        @Volatile private var lastConfigCacheSyncMs: Long = 0L
        @Volatile private var lastConfigChangeUptimeMs: Long = 0L
        @Volatile internal var lastTouchUptimeMs: Long = 0L
        @Volatile internal var lastPcBannerCaptureMs: Long = 0L
        @Volatile internal var cachedStatusBarHeightPx: Int = -1
        internal val resEntryNameCache = ConcurrentHashMap<Int, String>()
        internal val clipLocBuf = IntArray(2)
        internal val convLocBuf = IntArray(2)
        internal val hostLocBuf = IntArray(2)
        internal val decorLocBuf = IntArray(2)

        private val lastSysBarSyncByWindow: MutableMap<android.view.Window, Long> =
            Collections.synchronizedMap(WeakHashMap())
        private fun syncHotConfigCache(cfg: DxConfig?) {
            if (cfg == null) return
            val now = SystemClock.uptimeMillis()
            if (now - lastConfigCacheSyncMs < 250L) return
            lastConfigCacheSyncMs = now
            cachedCardOpacityPct = cfg.getMomentsCardOpacityPct().coerceIn(0, 100)
            cachedDotLineStrokeLevel = cfg.getDotLineStrokeLevel().coerceIn(0, 2)
            cachedChatCardMarginXPct = cfg.getChatCardMarginXPct()
            cachedChatCardGapYPct = cfg.getChatCardGapYPct()
            cachedChatCardRadiusMode = cfg.getChatCardRadiusMode()
            cachedPinnedStarEnabled = cfg.isPinnedStarEnabled()
            cachedLeftHanded = cfg.isGlobalBgLeftHanded()
            cachedGlobalCardRadiusDp = cfg.getGlobalCardRadiusDp()
            cachedGlobalAvatarRadiusPct = cfg.getGlobalAvatarRadiusPct()
            cachedChatCapsuleChrome = cfg.isChatCapsuleChromeEnabled()
            cachedChatCapsuleOpacityPct = cfg.getChatCapsuleOpacityPct().coerceIn(0, 100)
            cachedChatChromePeek = cfg.isChatChromePeekEnabled()
            cachedUiScaleFactor = cfg.uiScaleFactor().coerceIn(0.80f, 1.25f)
            cachedRedPacketTransparent = cfg.isRedPacketTransparentEnabled()
            cachedAppMsgFrosted = cfg.getAppMsgCardStyle() == DxConfig.APP_MSG_CARD_FROSTED
            cachedHomeFilterEnabled = cfg.isHomeFilterBarEnabled()
            cachedHomeFilterTab = ConversationFilterClassifier.normalizeTabId(cfg.getHomeFilterActiveTab())
            cachedMeAvatarCentered = cfg.isMeAvatarCentered()
            cachedHideContactsTab = cfg.isHideContactsTabEnabled()
            cachedHideDiscoverTab = cfg.isHideDiscoverTabEnabled()
            cachedHideMeTab = cfg.isHideMeTabEnabled()
            cachedDiscoverDirectMoments = cfg.isDiscoverDirectMomentsEnabled()
        }

        internal fun isTabHiddenByConfig(tabIdx: Int, cfg: DxConfig? = lastConfig): Boolean = when (tabIdx) {
            1 -> cfg?.isHideContactsTabEnabled() ?: cachedHideContactsTab
            2 -> cfg?.isHideDiscoverTabEnabled() ?: cachedHideDiscoverTab
            3 -> cfg?.isHideMeTabEnabled() ?: cachedHideMeTab
            else -> false
        }

        @Volatile internal var cachedGlobalCardRadiusDp: Int = 18
        @Volatile internal var cachedGlobalAvatarRadiusPct: Int = 50
        @Volatile internal var cachedChatCapsuleChrome: Boolean = true
        @Volatile internal var cachedChatCapsuleOpacityPct: Int = 82
        @Volatile internal var cachedChatChromePeek: Boolean = false

        internal fun computeEffectiveBannerHeightPx(screenH: Int, dp: Float, cfg: DxConfig? = lastConfig): Int {
            val uiScale = (cfg?.uiScaleFactor() ?: cachedUiScaleFactor).coerceIn(0.80f, 1.25f)
            val baseH = (screenH * 0.17f).toInt().coerceAtLeast((116f * dp).toInt())
            val pct = (cfg?.getBannerHeightPct() ?: 100).coerceIn(60, 160)
            val maxSafeH = (screenH * 0.28f).toInt().coerceAtLeast((156f * dp).toInt())
            val minSafeH = (64f * dp * uiScale).toInt().coerceAtLeast((52f * dp).toInt())
            return ((baseH * pct * uiScale) / 100f).toInt().coerceIn(minSafeH, maxSafeH)
        }

        internal fun computeBannerOffsetYPx(dp: Float, cfg: DxConfig? = lastConfig): Int =
            ((cfg?.getBannerOffsetYDp() ?: 0).coerceIn(-48, 64) * dp).toInt()

        internal fun computeEffectiveNavHostHeightPx(extraInset: Int, dp: Float, cfg: DxConfig? = lastConfig): Int {
            val uiScale = (cfg?.uiScaleFactor() ?: cachedUiScaleFactor).coerceIn(0.80f, 1.25f)
            val hDp = ((cfg?.getDockHeightDp() ?: 60) * uiScale).toInt().coerceIn(38, 88)
            val offY = (cfg?.getDockOffsetYDp() ?: 0).coerceIn(-24, 64)
            return ((hDp + 30 + offY.coerceAtLeast(0)) * dp).toInt() + extraInset
        }

        data class BgPack(
            val bitmap: Bitmap,
            val sourceLabel: String,
            val blurredBitmap: Bitmap? = null
        )

        @Volatile
        var currentPack: BgPack? = null
            internal set

        @Volatile
        internal var lastAssetLoader: ModuleAssetLoader? = null

        @Volatile
        internal var lastDataDir: File? = null

        @Volatile
        internal var lastConfig: DxConfig? = null

        @Volatile
        internal var activeHooker: com.example.dx.infra.DxHooker? = null

        internal val trackedActivities: MutableSet<Activity> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        internal val modifiedViews: MutableSet<View> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        private val extraBgHosts: MutableSet<ViewGroup> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        internal val listsByDecor: MutableMap<ViewGroup, MutableList<WeakReference<ViewGroup>>> =
            Collections.synchronizedMap(WeakHashMap())

        private val barsByDecor: MutableMap<ViewGroup, MutableList<Pair<WeakReference<View>, Int>>> =
            Collections.synchronizedMap(WeakHashMap())

        @Volatile
        private var securePayWindowActive: Boolean = false

        internal val navStateByDecor: MutableMap<ViewGroup, FloatingNavState> =
            Collections.synchronizedMap(WeakHashMap())

        internal const val BAR_KIND_FROSTED_CHROME = 1
        internal const val BAR_KIND_TRANSPARENT = 2
        internal const val BAR_KIND_HIDDEN = 3
        internal const val BAR_KIND_EDGE_TO_EDGE = 4
        internal const val BAR_KIND_FLUTTER_VIEW = 5

        fun triggerBannerWeatherAlertTest(ctx: Context): Boolean {
            val snap = WeChatRealDataProvider.triggerTestWeatherAlert(ctx)
            var hit = false
            val states = synchronized(navStateByDecor) { navStateByDecor.values.toList() }
            for (st in states) {
                val b = st.bannerRef.get() ?: continue
                b.post {
                    b.updateWeather(snap, alertEnabled = true, forceReplayAlert = true)
                }
                hit = true
            }
            return hit
        }

        fun registerLiveActivity(activity: Activity) {
            if (GlobalBgViewStylist.shouldApplyToActivity(activity)) {
                trackedActivities.add(activity)
            }
        }

        fun refreshAllLiveActivities(config: DxConfig? = lastConfig) {
            if (config != null) lastConfig = config
            val cfg = lastConfig ?: return
            lastConfigCacheSyncMs = 0L
            lastConfigChangeUptimeMs = SystemClock.uptimeMillis()
            GlobalBgWallpaperStore.cachedMonet = null
            syncHotConfigCache(cfg)
            lastSysBarSyncByWindow.clear()
            val acts = synchronized(trackedActivities) { trackedActivities.toList() }
            for (act in acts) {
                if (!act.isFinishing && !act.isDestroyed) {
                    act.runOnUiThread {
                        if (cfg.isFeatureEnabled("global_bg")) {
                            applyToActivity(act, cfg)
                        } else {
                            revertActivity(act)
                        }
                    }
                }
            }
        }

        internal fun refreshHomeFilterBarNow() {
            val cfg = lastConfig ?: return
            lastConfigCacheSyncMs = 0L
            lastConfigChangeUptimeMs = SystemClock.uptimeMillis()
            syncHotConfigCache(cfg)
            GlobalBgHomeChromeEngine.bumpHomeFilterVersion()
            val states = synchronized(navStateByDecor) { navStateByDecor.entries.toList() }
            for ((decor, state) in states) {
                decor.post {
                    try {
                        val darkCard = GlobalBgWallpaperStore.isDarkCardTheme(cfg)
                        val isNight = GlobalBgWallpaperStore.isEffectiveDarkMode(decor.context, cfg)
                        val scheme = if (darkCard) GlobalBgWallpaperStore.resolveMonetScheme(decor.context, cfg) else null
                        val dp = decor.resources.displayMetrics.density
                        GlobalBgHomeChromeEngine.notifyConversationListsFilterChanged(decor, dp, scrollToTop = true)
                        GlobalBgHomeChromeEngine.syncFloatingNavBar(decor, isNight, darkCard, preloadedScheme = scheme)
                        state.filterBarRef.get()?.invalidate()
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        internal fun isV2HeadlessActive(): Boolean = try {
            DxHostBaseSdk.isHeadlessTakeover()
        } catch (_: Throwable) {
            false
        }

        internal fun isV2SlotDisabled(slotKey: String): Boolean = try {
            DxHostBaseSdk.isSlotDisabledByV2(slotKey)
        } catch (_: Throwable) {
            false
        }

        private fun syncWindowSystemBars(
            activity: Activity,
            darkCard: Boolean,
            scheme: MaterialMonetScheme?,
            sysNight: Boolean,
            state: FloatingNavState? = null,
            force: Boolean = false
        ) {
            try {
                val win = activity.window ?: return
                val decor = win.decorView as? ViewGroup
                val navBgView = decor?.findViewById<View>(android.R.id.navigationBarBackground)
                val statusBgView = decor?.findViewById<View>(android.R.id.statusBarBackground)
                val wantLightBar = if (darkCard && scheme != null) !scheme.isDark else !sysNight
                val wantFlag = if (wantLightBar) 1 else 0
                val nowMs = SystemClock.uptimeMillis()

                @Suppress("DEPRECATION")
                val barsDirty = win.statusBarColor != Color.TRANSPARENT ||
                    win.navigationBarColor != Color.TRANSPARENT ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && win.navigationBarDividerColor != Color.TRANSPARENT) ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && win.isNavigationBarContrastEnforced) ||
                    (navBgView != null && navBgView.alpha > 0.01f) ||
                    (statusBgView != null && statusBgView.alpha > 0.01f)

                val packed = lastSysBarSyncByWindow[win]
                if (!force && !barsDirty && packed != null) {
                    val lastFlag = (packed and 1L).toInt()
                    val lastTs = packed ushr 1
                    if (lastFlag == wantFlag && (nowMs - lastTs) < 600L) {
                        return
                    }
                }
                lastSysBarSyncByWindow[win] = (nowMs shl 1) or wantFlag.toLong()

                val curFlags = win.attributes?.flags ?: 0
                if ((curFlags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) == 0) {
                    win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                }
                @Suppress("DEPRECATION")
                val translucentMask = WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION or
                    WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                if ((curFlags and translucentMask) != 0) {
                    win.clearFlags(translucentMask)
                }
                @Suppress("DEPRECATION")
                if (win.statusBarColor != Color.TRANSPARENT) {
                    win.statusBarColor = Color.TRANSPARENT
                }
                @Suppress("DEPRECATION")
                if (win.navigationBarColor != Color.TRANSPARENT) {
                    win.navigationBarColor = Color.TRANSPARENT
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && win.navigationBarDividerColor != Color.TRANSPARENT) {
                    win.navigationBarDividerColor = Color.TRANSPARENT
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    if (win.isNavigationBarContrastEnforced) {
                        win.isNavigationBarContrastEnforced = false
                    }
                    if (win.isStatusBarContrastEnforced) {
                        win.isStatusBarContrastEnforced = false
                    }
                }

                if (navBgView != null) {
                    if (navBgView.alpha != 0f) navBgView.alpha = 0f
                    if (navBgView.background !is TransparentSentinelDrawable) {
                        navBgView.background = TransparentSentinelDrawable(Color.TRANSPARENT)
                    }
                }
                if (statusBgView != null) {
                    if (statusBgView.alpha != 0f) statusBgView.alpha = 0f
                    if (statusBgView.background !is TransparentSentinelDrawable) {
                        statusBgView.background = TransparentSentinelDrawable(Color.TRANSPARENT)
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && decor != null && activity.javaClass.simpleName == "LauncherUI") {
                    val navBottom = decor.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
                    if (navBottom > 0) {
                        val content = decor.findViewById<View>(android.R.id.content)
                        if (content != null && decor.height > 0 && content.bottom > 0 && (decor.height - content.bottom) >= navBottom - 2) {
                            win.setDecorFitsSystemWindows(false)
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val controller = win.insetsController
                    if (controller != null) {
                        val lightFlags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                        val curAppearance = controller.systemBarsAppearance
                        val wantAppearance = if (wantLightBar) lightFlags else 0
                        if (force || state?.lastSysBarLight != wantFlag || (curAppearance and lightFlags) != wantAppearance) {
                            controller.setSystemBarsAppearance(wantAppearance, lightFlags)
                            state?.lastSysBarLight = wantFlag
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        private fun installOrUpdateWindowBackdrop(activity: Activity, config: DxConfig): Boolean {
            val win = activity.window ?: return false
            val decor = win.decorView as? ViewGroup ?: return false
            val darkCard = GlobalBgWallpaperStore.isDarkCardTheme(config)
            val pack = currentPack
            if (pack == null && !darkCard) return false

            val sysNight = GlobalBgWallpaperStore.isNightMode(activity)
            val scheme = if (darkCard) GlobalBgWallpaperStore.resolveMonetScheme(activity, config) else null
            val effectiveDark = scheme?.isDark ?: sysNight
            try { DxHostBaseSdk.updateEffectiveDarkMode(effectiveDark) } catch (_: Throwable) {}
            if (isV2HeadlessActive() || isV2SlotDisabled("wallpaper_backdrop")) {
                return false
            }
            val veilPct = config.getGlobalBgVeilPercent()
            val monetBmp = if (darkCard) GlobalBgWallpaperStore.resolveMonetBgBitmap(scheme) else null
            val edgeScrimOn = config.isWallpaperEdgeScrimEnabled()
            val blurLevel = config.getWallpaperBlurLevel()

            decor.findViewWithTag<View>(TAG_BG_LAYER)?.let { legacy ->
                if (legacy.parent === decor) decor.removeView(legacy)
            }

            val rootChild0 = if (decor.childCount > 0) decor.getChildAt(0) as? ViewGroup else null
            if (rootChild0 != null) {
                val existing0 = rootChild0.background as? GlobalBgBackdropDrawable
                val backdrop = existing0 ?: GlobalBgBackdropDrawable(activity.resources)
                backdrop.update(
                    bmp = pack?.bitmap,
                    night = effectiveDark,
                    veilPercent = veilPct,
                    darkCard = darkCard,
                    scheme = scheme,
                    monetBmp = monetBmp,
                    edgeScrim = edgeScrimOn,
                    wallpaperBlurLevel = blurLevel
                )

                if (rootChild0.background !== backdrop) {
                    if (rootChild0.getTag(TAG_KEY_ORIG_BG) == null && rootChild0.background !is GlobalBgBackdropDrawable) {
                        rootChild0.setTag(TAG_KEY_ORIG_BG, rootChild0.background ?: NullBgSentinel)
                        modifiedViews.add(rootChild0)
                    }
                    rootChild0.background = backdrop
                }
                if (rootChild0.willNotDraw()) {
                    rootChild0.setWillNotDraw(false)
                }

                val baseCol = backdrop.opaqueBaseColor()
                val curWinBg = decor.background
                if (curWinBg is GlobalBgBackdropDrawable || curWinBg == null ||
                    (curWinBg is ColorDrawable && curWinBg.color != baseCol)
                ) {
                    win.setBackgroundDrawable(ColorDrawable(baseCol))
                }
            } else {

                val existing = decor.background as? GlobalBgBackdropDrawable
                val backdrop = existing ?: GlobalBgBackdropDrawable(activity.resources)
                backdrop.update(
                    bmp = pack?.bitmap,
                    night = effectiveDark,
                    veilPercent = veilPct,
                    darkCard = darkCard,
                    scheme = scheme,
                    monetBmp = monetBmp,
                    edgeScrim = edgeScrimOn,
                    wallpaperBlurLevel = blurLevel
                )
                if (decor.background !== backdrop) {
                    win.setBackgroundDrawable(backdrop)
                }
                if (decor.willNotDraw()) {
                    decor.setWillNotDraw(false)
                }
            }
            return true
        }

        private fun ensurePreFrameBackdrop(activity: Activity, config: DxConfig) {
            if (!GlobalBgViewStylist.shouldApplyToActivity(activity)) return
            try {
                installOrUpdateWindowBackdrop(activity, config)
            } catch (_: Throwable) {
            }
        }

        private fun applyToActivity(activity: Activity, config: DxConfig) {
            if (!GlobalBgViewStylist.shouldApplyToActivity(activity)) return
            val darkCard = GlobalBgWallpaperStore.isDarkCardTheme(config)
            val pack = currentPack ?: GlobalBgWallpaperStore.reloadBackground()
            if (pack == null && !darkCard) return

            try {
                val sysNight = GlobalBgWallpaperStore.isNightMode(activity)
                val scheme = if (darkCard) GlobalBgWallpaperStore.resolveMonetScheme(activity, config) else null
                val effectiveDark = scheme?.isDark ?: sysNight
                try { DxHostBaseSdk.updateEffectiveDarkMode(effectiveDark) } catch (_: Throwable) {}
                val veilPct = config.getGlobalBgVeilPercent()

                val win = activity.window ?: return
                val decor = win.decorView as? ViewGroup ?: return
                PrivacyBlurEngine.registerActivity(activity)
                TabPurifyEngine.registerActivity(activity)
                MePersonalHubEngine.registerActivity(activity)
                syncWindowSystemBars(activity, darkCard, scheme, sysNight, navStateByDecor[decor])

                if (isV2HeadlessActive()) {
                    return
                }

                installOrUpdateWindowBackdrop(activity, config)

                val monetBmp = if (darkCard) GlobalBgWallpaperStore.resolveMonetBgBitmap(scheme) else null
                val edgeScrimOn = config.isWallpaperEdgeScrimEnabled()
                val blurLevel = config.getWallpaperBlurLevel()

                val hosts = synchronized(extraBgHosts) { extraBgHosts.toList() }
                for (h in hosts) {
                    for (i in 0 until h.childCount) {
                        val c = h.getChildAt(i)
                        if (c is GlobalBgCanvasView && c.tag == TAG_BG_LAYER) {
                            c.update(pack?.bitmap, effectiveDark, veilPct, darkCard, scheme, monetBmp, edgeScrimOn, blurLevel)
                        }
                    }
                }

                val dp = activity.resources.displayMetrics.density
                GlobalBgViewStylist.clearNeutralBackgrounds(decor, decor, effectiveDark, dp, depth = 0)

                if (com.example.dx.feature.profileId.FriendProfileEngine.isContactInfoActivity(activity)) {
                    com.example.dx.feature.profileId.FriendProfileEngine.applyIfEligible(
                        activity, config, scheme, effectiveDark
                    )
                }
                if (com.example.dx.feature.profileId.ChatroomInfoEngine.isChatroomInfoActivity(activity)) {
                    com.example.dx.feature.profileId.ChatroomInfoEngine.applyIfEligible(
                        activity, config, scheme, effectiveDark
                    )
                }

                installPreDrawWatcherOnce(activity, decor)
            } catch (t: Throwable) {
                DxLog.w(TAG, "applyToActivity(${activity.javaClass.simpleName}) failed: ${t.message}")
            }
        }

        internal fun isScrollableListViewGroup(v: View): Boolean {
            if (v is ListView) return true
            val name = v.javaClass.name
            return v is ViewGroup && (name.contains("RecyclerView") || name.endsWith("PullDownListView"))
        }

        internal fun registerListForDecor(decor: ViewGroup, listVg: ViewGroup) {
            if (listVg.getTag(TAG_KEY_LIST_REG) == true) return
            listVg.setTag(TAG_KEY_LIST_REG, true)
            val list = listsByDecor.computeIfAbsent(decor) { Collections.synchronizedList(ArrayList()) }
            list.add(WeakReference(listVg))

            val vgRef = WeakReference(listVg)
            listVg.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                override fun onChildViewAdded(parent: View?, child: View?) {
                    try {
                        val cfg = lastConfig ?: return
                        if (!cfg.isFeatureEnabled("global_bg")) return
                        val vg = vgRef.get() ?: return
                        if (child != null) {
                            val isNight = GlobalBgWallpaperStore.isEffectiveDark(vg.context)
                            val dp = vg.resources.displayMetrics.density
                            val actName = GlobalBgHomeChromeEngine.unwrapActivity(vg.context)?.javaClass?.simpleName.orEmpty()
                            if (actName.contains("MallIndex")) {
                                GlobalBgViewStylist.styleMallIndexListRow(child, dp)
                            } else {
                                GlobalBgViewStylist.clearRowSubtree(child, isNight, dp, depth = 0)
                            }
                        }
                    } catch (t: Throwable) {
                        DxLog.w(TAG, "onChildViewAdded skipped: ${t.message}")
                    }
                }

                override fun onChildViewRemoved(parent: View?, child: View?) = Unit
            })
        }

        internal fun registerBarForDecor(decor: ViewGroup, v: View, kind: Int) {
            if (v.getTag(TAG_KEY_BAR_REG) == kind) return
            v.setTag(TAG_KEY_BAR_REG, kind)
            val list = barsByDecor.computeIfAbsent(decor) { Collections.synchronizedList(ArrayList()) }
            list.add(WeakReference(v) to kind)
        }

        internal fun ensureBgCanvasInHost(host: ViewGroup, isNight: Boolean, alignToWindow: Boolean = false) {
            val darkCard = GlobalBgWallpaperStore.isDarkCardTheme()
            val scheme = if (darkCard) GlobalBgWallpaperStore.resolveMonetScheme(host.context) else null
            val pack = currentPack
            if (pack == null && !darkCard) return
            val veilPct = lastConfig?.getGlobalBgVeilPercent() ?: 35
            var bgLayer: GlobalBgCanvasView? = null
            for (i in 0 until host.childCount) {
                val c = host.getChildAt(i)
                if (c is GlobalBgCanvasView && c.tag == TAG_BG_LAYER) {
                    bgLayer = c
                    break
                }
            }
            if (bgLayer == null) {
                bgLayer = GlobalBgCanvasView(host.context).apply {
                    tag = TAG_BG_LAYER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                host.addView(bgLayer, 0)
                extraBgHosts.add(host)
            }
            bgLayer.setAlignToWindow(alignToWindow)
            val monetBmp = if (darkCard) GlobalBgWallpaperStore.resolveMonetBgBitmap(scheme) else null
            val edgeScrimOn = lastConfig?.isWallpaperEdgeScrimEnabled() ?: true
            val blurLevel = lastConfig?.getWallpaperBlurLevel() ?: DxConfig.DEFAULT_WALLPAPER_BLUR_LEVEL
            bgLayer.update(pack?.bitmap, isNight, veilPct, darkCard, scheme, monetBmp, edgeScrimOn, blurLevel)
        }

        internal fun watchOverlayContainerOnce(decor: ViewGroup, container: ViewGroup) {
            if (container.getTag(TAG_KEY_LIST_REG) == true) return
            container.setTag(TAG_KEY_LIST_REG, true)
            val decRef = WeakReference(decor)
            container.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                override fun onChildViewAdded(parent: View?, child: View?) {
                    try {
                        val cfg = lastConfig ?: return
                        if (!cfg.isFeatureEnabled("global_bg")) return
                        val dec = decRef.get() ?: return
                        if (child is ViewGroup && child.javaClass.name.endsWith("SwipeBackLayout")) {
                            val isNight = GlobalBgWallpaperStore.isEffectiveDark(child.context)
                            val dp = child.resources.displayMetrics.density
                            GlobalBgViewStylist.attachWallpaperToSwipeBackFrosted(child, isNight)
                            GlobalBgViewStylist.clearNeutralBackgrounds(dec, child, isNight, dp, depth = 1)
                            dec.post {
                                try {
                                    GlobalBgHomeChromeEngine.syncFloatingNavBar(dec, GlobalBgWallpaperStore.isEffectiveDark(dec.context), GlobalBgWallpaperStore.isDarkCardTheme())
                                } catch (_: Throwable) {
                                }
                            }
                        } else if (child != null && GlobalBgViewStylist.isPurePurpleBackdrop(child.javaClass.name)) {
                            GlobalBgViewStylist.hidePureBackdropView(child)
                            registerBarForDecor(dec, child, BAR_KIND_HIDDEN)
                        }
                    } catch (_: Throwable) {
                    }
                }

                override fun onChildViewRemoved(parent: View?, child: View?) {
                    try {
                        val dec = decRef.get() ?: return
                        dec.post {
                            try {
                                GlobalBgHomeChromeEngine.syncFloatingNavBar(dec, GlobalBgWallpaperStore.isEffectiveDark(dec.context), GlobalBgWallpaperStore.isDarkCardTheme())
                            } catch (_: Throwable) {
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            })
        }

        private fun installPreDrawWatcherOnce(activity: Activity, decor: ViewGroup) {
            if (decor.getTag(TAG_KEY_WATCHED) == true) return
            decor.setTag(TAG_KEY_WATCHED, true)
            val actRef = WeakReference(activity)
            val decRef = WeakReference(decor)
            val actName = activity.javaClass.name
            val actSimple = activity.javaClass.simpleName
            val isLauncherAct = actSimple == "LauncherUI"
            val isSnsAct = actSimple.contains("Sns")
            val isMomentsAct = com.example.dx.feature.sns.MomentsCardEngine.isMomentsActivityName(actName)
            val isWalletMirrorEligible = isLauncherAct || actSimple.contains("Wallet") || actSimple.contains("Mall") || actSimple.contains("Pay")
            val isFriendProfileAct = com.example.dx.feature.profileId.FriendProfileEngine.isContactInfoActivity(activity)
            val isChatroomInfoAct = com.example.dx.feature.profileId.ChatroomInfoEngine.isChatroomInfoActivity(activity)
            val visRect = Rect()
            val barBuf = ArrayList<Pair<WeakReference<View>, Int>>(32)
            val listBuf = ArrayList<WeakReference<ViewGroup>>(8)
            var lastFullSweepMs = 0L
            var lastAppliedSweepConfigTs = -1L
            var lastSweepChildCount = -1
            var lastBarReflectMs = 0L
            var lastWalletMirrorMs = 0L
            var lastPreDrawErrMs = 0L

            decor.viewTreeObserver.addOnPreDrawListener(ViewTreeObserver.OnPreDrawListener {
                try {
                val cfg = lastConfig ?: return@OnPreDrawListener true
                if (!cfg.isFeatureEnabled("global_bg")) return@OnPreDrawListener true
                val act = actRef.get() ?: return@OnPreDrawListener true
                if (act.isFinishing || act.isDestroyed) return@OnPreDrawListener true
                val dec = decRef.get() ?: return@OnPreDrawListener true

                if (isV2HeadlessActive()) {
                    val sysNightH = GlobalBgWallpaperStore.isNightMode(act)
                    val darkCardH = GlobalBgWallpaperStore.isDarkCardTheme(cfg)
                    val schemeH = if (darkCardH) GlobalBgWallpaperStore.resolveMonetScheme(act, cfg) else null
                    syncWindowSystemBars(act, darkCardH, schemeH, sysNightH, navStateByDecor[dec])
                    return@OnPreDrawListener true
                }

                val rootChild0 = if (dec.childCount > 0) dec.getChildAt(0) as? ViewGroup else null
                if (rootChild0 != null) {
                    if (rootChild0.background !is GlobalBgBackdropDrawable || rootChild0.willNotDraw()) {
                        installOrUpdateWindowBackdrop(act, cfg)
                    }
                } else if (dec.background !is GlobalBgBackdropDrawable || dec.willNotDraw()) {
                    installOrUpdateWindowBackdrop(act, cfg)
                }

                val nowUptime = SystemClock.uptimeMillis()

                val isFastSlide = if (isLauncherAct) {
                    val navSt = navStateByDecor[dec]
                    val scrubbing = navSt?.navBarRef?.get()?.isScrubbing() == true
                    val livePos = navSt?.viewPagerRef?.get()?.let { GlobalBgHomeChromeEngine.resolveLiveViewPagerScrollPos(it) }
                    val vpSliding = livePos != null && kotlin.math.abs(livePos - kotlin.math.round(livePos)) > 0.004f
                    if (scrubbing || vpSliding) {
                        GlobalBgHomeChromeEngine.syncFloatingNavBar(
                            dec,
                            isNight = GlobalBgWallpaperStore.isEffectiveDark(act, cfg),
                            darkCard = true,
                            fastSwipeOnly = true,
                            preloadedScrollPos = livePos
                        )
                        true
                    } else false
                } else false

                syncHotConfigCache(cfg)
                val darkCard = GlobalBgWallpaperStore.isDarkCardTheme(cfg)
                val scheme = if (darkCard) GlobalBgWallpaperStore.resolveMonetScheme(act, cfg) else null
                val sysNight = GlobalBgWallpaperStore.isNightMode(act)
                val isNight = scheme?.isDark ?: sysNight
                val dp = act.resources.displayMetrics.density
                val barTint = GlobalBgWallpaperStore.barTintFor(isNight, darkCard, scheme)

                if (!isFastSlide) {
                    syncWindowSystemBars(act, darkCard, scheme, sysNight, navStateByDecor[dec])
                }

                val doBarReflect = !isFastSlide && (nowUptime - lastBarReflectMs) >= 150L
                if (doBarReflect) lastBarReflectMs = nowUptime
                val trackedBars = barsByDecor[dec]
                if (trackedBars != null) {
                    barBuf.clear()
                    synchronized(trackedBars) {
                        var idx = trackedBars.size - 1
                        while (idx >= 0) {
                            if (trackedBars[idx].first.get() == null) {
                                trackedBars.removeAt(idx)
                            }
                            idx--
                        }
                        barBuf.addAll(trackedBars)
                    }
                    val momentsEnabled = isMomentsAct && com.example.dx.feature.sns.MomentsCardEngine.isEnabled()
                    for (i in 0 until barBuf.size) {
                        val entry = barBuf[i]
                        val v = entry.first.get() ?: continue
                        val kind = entry.second
                        if (kind == BAR_KIND_HIDDEN) {
                            if (v.alpha != 0f) v.alpha = 0f
                            val vn = v.javaClass.name
                            if (vn.endsWith("StoryMuteView")) {
                                if (v.visibility != View.GONE) v.visibility = View.GONE
                            } else if (v.visibility == View.VISIBLE) {
                                if (vn.contains("ActionBarContainer") || GlobalBgViewStylist.isPurePurpleBackdrop(vn) || v is android.view.SurfaceView) {
                                    v.visibility = View.INVISIBLE
                                }
                            }
                        } else if (kind == BAR_KIND_EDGE_TO_EDGE) {
                            if (doBarReflect) GlobalBgViewStylist.clearEdgeToEdgeSystemBars(v)
                            if (v.background !is TransparentSentinelDrawable) {
                                GlobalBgViewStylist.setSentinelBg(v, Color.TRANSPARENT)
                            }
                        } else if (kind == BAR_KIND_FLUTTER_VIEW) {
                            if (doBarReflect && v.isShown) {
                                GlobalBgViewStylist.applyFlutterWallpaperKey(v, isNight)
                            }
                        } else if (v.isShown) {
                            val cName = v.javaClass.name
                            if (doBarReflect) {
                                if (cName.endsWith("FrostedContentView")) {
                                    GlobalBgViewStylist.disableFrostedContentOverlay(v)
                                } else if (cName.endsWith("MMWeUIBounceView") || cName.endsWith("WeUIBounceViewV2")) {
                                    GlobalBgViewStylist.clearBounceViewColors(v)
                                }
                            }
                            val isMomentsBar = momentsEnabled &&
                                (cName.contains("ActionBarContainer") || cName.contains("ImproveActionBar") || cName.endsWith("SnsActionBar"))
                            val isChatCapBar = cachedChatCapsuleChrome && scheme != null &&
                                !isV2SlotDisabled("chat_top_capsule") &&
                                cName.contains("ActionBarContainer") && GlobalBgChatChromeEngine.isChatActionBar(v)
                            val wanted = if (kind == BAR_KIND_FROSTED_CHROME && !isMomentsBar && !isChatCapBar) barTint else Color.TRANSPARENT
                            val curBg = v.background

                            if (curBg !is ChatCapsulePillDrawable && curBg !is ChatFooterBtnCircleDrawable &&
                                (curBg !is TransparentSentinelDrawable || curBg.color != wanted)
                            ) {
                                GlobalBgViewStylist.setSentinelBg(v, wanted)
                            }
                            if (doBarReflect && cName.contains("ActionBarContainer")) {
                                GlobalBgViewStylist.setActionBarPrimaryBg(v, if (isMomentsBar || isChatCapBar) Color.TRANSPARENT else barTint)
                            }
                            if (isChatCapBar && doBarReflect && v is ViewGroup) {
                                GlobalBgChatChromeEngine.styleChatCapsuleActionBar(dec, v, scheme!!, isNight, dp)
                            }
                            if (isMomentsBar) {
                                com.example.dx.feature.sns.MomentsCardEngine.styleMomentsActionBar(v, isNight, dp)
                            }
                        }
                    }
                    barBuf.clear()
                }

                val trackedLists = listsByDecor[dec]
                if (trackedLists != null) {
                    listBuf.clear()
                    synchronized(trackedLists) {
                        var idx = trackedLists.size - 1
                        while (idx >= 0) {
                            if (trackedLists[idx].get() == null) {
                                trackedLists.removeAt(idx)
                            }
                            idx--
                        }
                        listBuf.addAll(trackedLists)
                    }
                    for (i in 0 until listBuf.size) {
                        val vg = listBuf[i].get() ?: continue
                        if (vg.isShown && vg.width > 0 && vg.height > 0 && vg.getGlobalVisibleRect(visRect)) {
                            GlobalBgViewStylist.clearVisibleListChildren(vg, isNight, dp, scheme)
                        }
                    }
                    listBuf.clear()
                }

                if (isFastSlide) {
                    return@OnPreDrawListener true
                }

                if (isLauncherAct) {
                    GlobalBgChatChromeEngine.syncChatTransitionAndFooter(dec, cfg, isNight, dp)
                    GlobalBgHomeChromeEngine.syncFloatingNavBar(dec, isNight, darkCard, preloadedScheme = scheme)
                } else if (doBarReflect && actSimple.contains("ChattingUI")) {
                    GlobalBgChatChromeEngine.syncChatTransparentChromePeek(dec, dec, dp)
                }

                if (isSnsAct &&
                    (!com.example.dx.feature.sns.MomentsCardEngine.isEnabled() ||
                        com.example.dx.feature.sns.MomentsCardEngine.isActionPopupWindowActive())
                ) {
                    GlobalBgViewStylist.sweepVisibleSnsActionPopups(dec, isNight, dp)
                }

                if (isFriendProfileAct) {
                    com.example.dx.feature.profileId.FriendProfileEngine.onPreDrawRefresh(act, cfg, scheme, isNight)
                }
                if (isChatroomInfoAct) {
                    com.example.dx.feature.profileId.ChatroomInfoEngine.onPreDrawRefresh(act, cfg, scheme, isNight)
                }

                val userScrolling = (nowUptime - lastTouchUptimeMs) < 900L
                val navStateForPerf = if (isLauncherAct) navStateByDecor[dec] else null
                val recentResumeOrTab = (navStateForPerf != null && (nowUptime - navStateForPerf.lastActivityResumedMs) < 1200L) ||
                    (navStateForPerf?.pendingTabSweep == true)
                val configDirty = lastAppliedSweepConfigTs != lastConfigChangeUptimeMs
                val hierarchyChanged = dec.childCount != lastSweepChildCount
                val fullSweepInterval = when {
                    configDirty || recentResumeOrTab || hierarchyChanged -> 600L
                    isMomentsAct -> 6000L
                    else -> 5000L
                }
                if (!userScrolling && (nowUptime - lastFullSweepMs) >= fullSweepInterval) {
                    lastFullSweepMs = nowUptime
                    lastAppliedSweepConfigTs = lastConfigChangeUptimeMs
                    lastSweepChildCount = dec.childCount
                    GlobalBgViewStylist.clearNeutralBackgrounds(dec, dec, isNight, dp, depth = 0)
                    if (isWalletMirrorEligible && (nowUptime - lastWalletMirrorMs) >= 8000L) {
                        lastWalletMirrorMs = nowUptime
                        WeChatRealDataProvider.mirrorWalletFromActivity(act, dec)
                    }
                }
                } catch (t: Throwable) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastPreDrawErrMs > 5000L) {
                        lastPreDrawErrMs = now
                        DxLog.e(TAG, "OnPreDraw isolated error: ${t.javaClass.simpleName}: ${t.message}", t)
                    }
                }
                true
            })
        }

        private fun revertActivity(activity: Activity) {
            try {
                MonetPlusSpeedDialOverlay.dismissIfShowing(activity)
                MinusOneDrawerOverlay.dismissIfShowing(activity)
                ContactsMoreOverlay.dismissIfShowing(activity)
                com.example.dx.feature.profileId.FriendProfileEngine.detach(activity)
                com.example.dx.feature.profileId.ChatroomInfoEngine.detach(activity)
                val decor = activity.window?.decorView as? ViewGroup
                if (decor?.background is GlobalBgBackdropDrawable) {
                    val fallbackBg = if (GlobalBgWallpaperStore.isNightMode(activity)) 0xFF111111.toInt() else Color.WHITE
                    activity.window?.setBackgroundDrawable(ColorDrawable(fallbackBg))
                }
                if (decor != null && decor.childCount > 0) {
                    val child0 = decor.getChildAt(0)
                    if (child0 != null && child0.background is GlobalBgBackdropDrawable) {
                        val orig0 = child0.getTag(TAG_KEY_ORIG_BG)
                        child0.background = if (orig0 is Drawable) orig0 else null
                        child0.setTag(TAG_KEY_ORIG_BG, null)
                    }
                }
                decor?.findViewWithTag<View>(TAG_BG_LAYER)?.let { decor.removeView(it) }
                decor?.findViewWithTag<View>(TAG_CONTACTS_SHORTCUT_BAR)?.let { bar ->
                    (bar.parent as? ViewGroup)?.removeView(bar)
                }
                decor?.findViewWithTag<View>(TAG_ME_CENTERED_HEADER)?.let { hdr ->
                    val parent = hdr.parent as? ViewGroup
                    parent?.removeView(hdr)
                    if (parent != null) {
                        GlobalBgHomeChromeEngine.restoreOuterNativeMeStatusContainers(parent)
                        @Suppress("UNCHECKED_CAST")
                        val savedVis = parent.getTag(TAG_KEY_ME_CENTERED_ORIG) as? Map<Int, Int>
                        if (savedVis != null) {
                            for (i in 0 until parent.childCount) {
                                val c = parent.getChildAt(i) ?: continue
                                savedVis[System.identityHashCode(c)]?.let { c.visibility = it }
                            }
                            parent.setTag(TAG_KEY_ME_CENTERED_ORIG, null)
                        }
                        val origDim = parent.getTag(TAG_KEY_ME_HEADER_ORIG_DIM) as? IntArray
                        if (origDim != null && origDim.size == 2) {
                            parent.minimumHeight = origDim[0]
                            parent.layoutParams?.let { lp ->
                                lp.height = origDim[1]
                                parent.layoutParams = lp
                            }
                            parent.setTag(TAG_KEY_ME_HEADER_ORIG_DIM, null)
                        }
                    }
                }
                if (decor != null) {
                    val navState = navStateByDecor.remove(decor)
                    navState?.chatEnterAnimator?.cancel()
                    navState?.chatExitAnimator?.cancel()
                    navState?.chatHostRef?.get()?.let { GlobalBgChatChromeEngine.resetChatHostMask(it) }
                    navState?.persistentExitOverlayRef?.get()?.let { ov ->
                        (ov.parent as? ViewGroup)?.removeView(ov)
                        ov.releaseBitmap()
                    }
                    decor.findViewWithTag<ChatTransitionMaskView>(TAG_CHAT_EXIT_MASK)?.let { ov ->
                        (ov.parent as? ViewGroup)?.removeView(ov)
                        ov.releaseBitmap()
                    }
                    navState?.pendingExitSnapshot?.let { if (!it.isRecycled) it.recycle() }
                    navState?.navBarRef?.get()?.let { nav ->
                        (nav.parent as? ViewGroup)?.removeView(nav)
                    }
                    navState?.bannerRef?.get()?.let { banner ->
                        (banner.parent as? ViewGroup)?.removeView(banner)
                    }
                    navState?.filterBarRef?.get()?.let { fb ->
                        (fb.parent as? ViewGroup)?.removeView(fb)
                    }
                }
                val hosts = synchronized(extraBgHosts) { extraBgHosts.toList() }
                for (h in hosts) {
                    if (decor != null && h.rootView !== decor) continue
                    for (i in h.childCount - 1 downTo 0) {
                        val c = h.getChildAt(i)
                        if (c is GlobalBgCanvasView && c.tag == TAG_BG_LAYER) {
                            h.removeViewAt(i)
                        }
                    }
                }
                val views = synchronized(modifiedViews) { modifiedViews.toList() }
                for (v in views) {
                    if (decor != null && v.rootView !== decor) continue
                    val origVis = v.getTag(TAG_KEY_ORIG_VIS) as? Int
                    if (origVis != null) {
                        v.visibility = origVis
                        v.setTag(TAG_KEY_ORIG_VIS, null)
                    }
                    val appliedOverlayShift = v.getTag(TAG_KEY_CHAT_OVERLAY_SHIFT) as? Float
                    if (appliedOverlayShift != null) {
                        v.translationY = v.translationY - appliedOverlayShift
                        v.setTag(TAG_KEY_CHAT_OVERLAY_SHIFT, null)
                    }
                    val origSize = v.getTag(TAG_KEY_ORIG_SIZE) as? IntArray
                    if (origSize != null && origSize.size == 4) {
                        v.layoutParams?.let { lp ->
                            lp.width = origSize[0]
                            lp.height = origSize[1]
                            if (lp is ViewGroup.MarginLayoutParams) {
                                lp.leftMargin = origSize[2]
                                lp.rightMargin = origSize[3]
                            }
                            v.layoutParams = lp
                        }
                        v.setTag(TAG_KEY_ORIG_SIZE, null)
                    }
                    val origTopMargin = v.getTag(TAG_KEY_ORIG_TOP_MARGIN) as? Int
                    if (origTopMargin != null) {
                        (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                            lp.topMargin = origTopMargin
                            v.layoutParams = lp
                        }
                        v.clipBounds = null
                        v.setTag(TAG_KEY_ORIG_TOP_MARGIN, null)
                    }
                    val origBotMargin = v.getTag(TAG_KEY_ORIG_BOTTOM_MARGIN) as? Int
                    if (origBotMargin != null) {
                        (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                            lp.bottomMargin = origBotMargin
                            v.layoutParams = lp
                        }
                        v.setTag(TAG_KEY_ORIG_BOTTOM_MARGIN, null)
                    }
                    val origClip = v.getTag(TAG_KEY_ORIG_CLIP_STATE) as? BooleanArray
                    if (origClip != null && origClip.size == 2 && v is ViewGroup) {
                        v.clipChildren = origClip[0]
                        v.clipToPadding = origClip[1]
                        v.setTag(TAG_KEY_ORIG_CLIP_STATE, null)
                    }
                    val origTransZ = v.getTag(TAG_KEY_ORIG_TRANS_Z) as? FloatArray
                    if (origTransZ != null && origTransZ.size == 2) {
                        v.translationZ = origTransZ[0]
                        v.elevation = origTransZ[1]
                        v.setTag(TAG_KEY_ORIG_TRANS_Z, null)
                    }
                    val origBg = v.getTag(TAG_KEY_ORIG_BG)
                    if (origBg != null) {
                        v.background = if (origBg === NullBgSentinel) null else origBg as? Drawable
                        v.setTag(TAG_KEY_ORIG_BG, null)
                    }
                    if (v.getTag(TAG_KEY_GLOBAL_RP_ALPHA) == true) {
                        v.alpha = 1f
                        v.setTag(TAG_KEY_GLOBAL_RP_ALPHA, null)
                    }
                    if (v.getTag(TAG_KEY_FILTER_COLLAPSED) == true ||
                        v.getTag(TAG_KEY_FILTER_ORIG_HEIGHT) != null ||
                        v.getTag(TAG_KEY_FILTER_ORIG_MIN_HEIGHT) != null
                    ) {
                        GlobalBgHomeChromeEngine.restoreFilteredConversationRow(v)
                        v.setTag(TAG_KEY_FILTER_ORIG_HEIGHT, null)
                        v.setTag(TAG_KEY_FILTER_ORIG_MIN_HEIGHT, null)
                    }
                    if (v.getTag(TAG_KEY_CONV_SCROLL_WATCHED) == true) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            v.setOnScrollChangeListener(null)
                        }
                        v.setTag(TAG_KEY_CONV_SCROLL_WATCHED, null)
                    }
                    if (v.getTag(TAG_KEY_SDK_ICON_APPLIED) != null) {
                        v.setTag(TAG_KEY_SDK_ICON_APPLIED, null)
                    }
                    if (v.getTag(TAG_KEY_AVATAR_SCALE) == true) {
                        v.scaleX = 1f
                        v.scaleY = 1f
                        v.setTag(TAG_KEY_AVATAR_SCALE, null)
                    }
                    if (v is ViewGroup && v.getTag(TAG_KEY_ME_CENTERED_ORIG) != null) {
                        v.findViewWithTag<View>(TAG_ME_CENTERED_HEADER)?.let { v.removeView(it) }
                        GlobalBgHomeChromeEngine.restoreOuterNativeMeStatusContainers(v)
                        @Suppress("UNCHECKED_CAST")
                        val savedVis = v.getTag(TAG_KEY_ME_CENTERED_ORIG) as? Map<Int, Int>
                        if (savedVis != null) {
                            for (i in 0 until v.childCount) {
                                val c = v.getChildAt(i) ?: continue
                                savedVis[System.identityHashCode(c)]?.let { c.visibility = it }
                            }
                        }
                        v.setTag(TAG_KEY_ME_CENTERED_ORIG, null)
                    }
                    val origStatusVis = v.getTag(TAG_KEY_ME_STATUS_ORIG_VIS) as? Int
                    if (origStatusVis != null) {
                        v.visibility = origStatusVis
                        v.setTag(TAG_KEY_ME_STATUS_ORIG_VIS, null)
                    }
                    val origHdrDim = v.getTag(TAG_KEY_ME_HEADER_ORIG_DIM) as? IntArray
                    if (origHdrDim != null && origHdrDim.size == 2) {
                        v.minimumHeight = origHdrDim[0]
                        v.layoutParams?.let { lp ->
                            lp.height = origHdrDim[1]
                            v.layoutParams = lp
                        }
                        v.setTag(TAG_KEY_ME_HEADER_ORIG_DIM, null)
                    }
                    val origAlpha = v.getTag(TAG_KEY_ORIG_ALPHA) as? Float
                    if (origAlpha != null) {
                        v.alpha = origAlpha
                        val vn = v.javaClass.name
                        if ((vn.contains("ActionBarContainer") || GlobalBgViewStylist.isPurePurpleBackdrop(vn) || v is android.view.SurfaceView) &&
                            v.visibility == View.INVISIBLE
                        ) {
                            v.visibility = View.VISIBLE
                        }
                        v.setTag(TAG_KEY_ORIG_ALPHA, null)
                    }
                    if (v.getTag(TAG_KEY_PLUS_HIDDEN) == true) {
                        v.alpha = 1f
                        v.isClickable = true
                        v.setTag(TAG_KEY_PLUS_HIDDEN, null)
                    }
                    if (v.getTag(TAG_KEY_SEARCH_SHIFTED) == true) {
                        v.translationX = 0f
                        v.setTag(TAG_KEY_SEARCH_SHIFTED, null)
                    }
                    val origPad = v.getTag(TAG_KEY_ORIG_PADDING) as? IntArray
                    if (origPad != null && origPad.size == 4) {
                        v.setPadding(origPad[0], origPad[1], origPad[2], origPad[3])
                        v.setTag(TAG_KEY_ORIG_PADDING, null)
                    }
                    if (v is ImageView && v.getTag(TAG_KEY_ICON_TINTED) == true) {
                        v.clearColorFilter()
                        v.setTag(TAG_KEY_ICON_TINTED, null)
                    }
                    val origDrawable = v.getTag(TAG_KEY_ORIG_DRAWABLE)
                    if (origDrawable != null && v is ImageView) {
                        v.setImageDrawable(if (origDrawable === NullBgSentinel) null else origDrawable as? Drawable)
                        v.clearColorFilter()
                        v.setTag(TAG_KEY_ORIG_DRAWABLE, null)
                    }
                    val origDivider = v.getTag(TAG_KEY_ORIG_DIVIDER) as? Drawable
                    if (origDivider != null && v is ListView) {
                        v.divider = origDivider
                        v.setTag(TAG_KEY_ORIG_DIVIDER, null)
                    }
                    @Suppress("UNCHECKED_CAST")
                    val origPaints = v.getTag(TAG_KEY_ORIG_PAINTS) as? List<Pair<Field, Paint>>
                    if (origPaints != null) {
                        for ((f, origPaint) in origPaints) {
                            try {
                                f.set(v, origPaint)
                            } catch (_: Throwable) {
                            }
                        }
                        v.setTag(TAG_KEY_ORIG_PAINTS, null)
                    }
                    if (v.getTag(TAG_KEY_FLUTTER_MOD) != null) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && v is TextureView) {
                            v.setRenderEffect(null)
                            v.isOpaque = true
                        } else if (v.javaClass.name == "io.flutter.embedding.android.FlutterView") {
                            try {
                                GlobalBgViewStylist.applyFlutterBoldAndScale(v, enable = false)
                                GlobalBgViewStylist.flutterSetEnableSwitch?.invoke(v, true)
                            } catch (_: Throwable) {
                            }
                        }
                        v.setTag(TAG_KEY_FLUTTER_MOD, null)
                    }
                    @Suppress("UNCHECKED_CAST")
                    val origAlphaPaints = v.getTag(TAG_KEY_ALPHA_PAINTS) as? List<Pair<Field, Paint>>
                    if (origAlphaPaints != null) {
                        for ((f, origPaint) in origAlphaPaints) {
                            try {
                                f.set(v, origPaint)
                            } catch (_: Throwable) {
                            }
                        }
                        v.setTag(TAG_KEY_ALPHA_PAINTS, null)
                        v.invalidate()
                    }
                    @Suppress("UNCHECKED_CAST")
                    val origAvatarMask = v.getTag(TAG_KEY_AVATAR_MASK) as? Pair<ViewOutlineProvider?, Boolean>
                    if (origAvatarMask != null) {
                        v.outlineProvider = origAvatarMask.first
                        v.clipToOutline = origAvatarMask.second
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && v.foreground is AvatarInnerEdgeFeatherDrawable) {
                            v.foreground = null
                        }
                        v.setTag(TAG_KEY_AVATAR_MASK, null)
                    }
                    val origColor = v.getTag(TAG_KEY_ORIG_TEXT) as? Int
                    if (origColor != null) {
                        val vClsName = v.javaClass.name
                        if (v is TextView) {
                            v.setTextColor(origColor)
                            v.setShadowLayer(0f, 0f, 0f, 0)
                        } else if (vClsName.endsWith("NoMeasuredTextView")) {
                            try {
                                GlobalBgViewStylist.nmSetColor?.invoke(v, origColor)
                                (GlobalBgViewStylist.nmGetPaint?.invoke(v) as? TextPaint)?.setShadowLayer(0f, 0f, 0f, 0)
                            } catch (_: Throwable) {
                            }
                        } else if (vClsName.endsWith("AddressView")) {
                            try {
                                val ref = GlobalBgViewStylist.getAddressViewReflect(v.javaClass)
                                val csl = android.content.res.ColorStateList.valueOf(origColor)
                                ref.setNickCsl?.invoke(v, csl) ?: ref.setTextColorInt?.invoke(v, origColor)
                                ref.paintFields.forEach { pf -> (pf.get(v) as? Paint)?.color = origColor }
                                v.invalidate()
                            } catch (_: Throwable) {
                            }
                        } else if (vClsName.contains("MMNeat7extView") || vClsName.endsWith("NeatTextView")) {
                            try {
                                GlobalBgViewStylist.neatSetColorCache[v.javaClass]?.orElse(null)?.invoke(v, origColor)
                                v.invalidate()
                            } catch (_: Throwable) {
                            }
                        }
                        v.setTag(TAG_KEY_ORIG_TEXT, null)
                    }
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "revertActivity failed: ${t.message}")
            }
        }

        internal fun computeBlurDownsampleSpec(srcW: Int, srcH: Int, blurLevel: Int): Triple<Int, Int, Float> =
            GlobalBgWallpaperStore.computeBlurDownsampleSpec(srcW, srcH, blurLevel)

        internal fun getOrBuildPreBlurredWallpaper(src: Bitmap, blurLevel: Int): Bitmap =
            GlobalBgWallpaperStore.getOrBuildPreBlurredWallpaper(src, blurLevel)

        internal fun fastSeparableBoxBlur(bmp: Bitmap, radius: Int, passes: Int = 3) =
            GlobalBgWallpaperStore.fastSeparableBoxBlur(bmp, radius, passes)

        internal val circularAvatarOutline: ViewOutlineProvider
            get() = com.example.dx.feature.globalBg.circularAvatarOutline

        internal fun applyUnifiedAvatarClip(iv: View) =
            com.example.dx.feature.globalBg.applyUnifiedAvatarClip(iv)

        fun backgroundsDir(baseDir: File?): File? =
            GlobalBgWallpaperStore.backgroundsDir(baseDir)

        fun reloadBackground(
            assetLoader: ModuleAssetLoader? = lastAssetLoader,
            dataDir: File? = lastDataDir
        ): BgPack? = GlobalBgWallpaperStore.reloadBackground(assetLoader, dataDir)

        internal fun hasCustomWallpaper(config: DxConfig?, dataDir: File? = lastDataDir): Boolean =
            GlobalBgWallpaperStore.hasCustomWallpaper(config, dataDir)

        internal fun loadCustomWallpaperThumbnail(config: DxConfig?, dataDir: File? = lastDataDir): Bitmap? =
            GlobalBgWallpaperStore.loadCustomWallpaperThumbnail(config, dataDir)

        internal fun clearCustomWallpaper(config: DxConfig, dataDir: File? = lastDataDir) =
            GlobalBgWallpaperStore.clearCustomWallpaper(config, dataDir)

        internal fun launchCustomWallpaperPicker(
            activity: Activity,
            config: DxConfig,
            dataDir: File? = lastDataDir,
            onApplied: (Int) -> Unit
        ) = GlobalBgWallpaperStore.launchCustomWallpaperPicker(activity, config, dataDir, onApplied)

        internal fun launchBubblePicker(
            activity: Activity,
            isSend: Boolean,
            dataDir: File? = lastDataDir,
            onImported: () -> Unit
        ) = GlobalBgWallpaperStore.launchBubblePicker(activity, isSend, dataDir, onImported)

        internal fun launchCustomFontPicker(
            activity: Activity,
            config: DxConfig,
            onImported: (String) -> Unit
        ) = GlobalBgWallpaperStore.launchCustomFontPicker(activity, config, onImported)

        fun launchThemePackPicker(activity: Activity, onImported: ((Boolean, String) -> Unit)? = null): Boolean =
            GlobalBgWallpaperStore.launchThemePackPicker(activity, onImported)

        internal fun handleWallpaperPickerResult(
            activity: Activity,
            requestCode: Int,
            resultCode: Int,
            data: Intent?
        ): Boolean = GlobalBgWallpaperStore.handleWallpaperPickerResult(activity, requestCode, resultCode, data)

        internal fun isSecurePayActivityDescriptor(name: String, extraStr: String = ""): Boolean =
            GlobalBgViewStylist.isSecurePayActivityDescriptor(name, extraStr)

        internal fun shouldApplyToActivity(activity: Activity): Boolean =
            GlobalBgViewStylist.shouldApplyToActivity(activity)

        internal fun resolveMonetScheme(ctx: Context, config: DxConfig? = lastConfig): MaterialMonetScheme =
            GlobalBgWallpaperStore.resolveMonetScheme(ctx, config)

        internal fun resolveMonetBgBitmap(
            scheme: MaterialMonetScheme?,
            assetLoader: ModuleAssetLoader? = lastAssetLoader,
            config: DxConfig? = lastConfig
        ): Bitmap? = GlobalBgWallpaperStore.resolveMonetBgBitmap(scheme, assetLoader, config)

        internal fun isEffectiveDarkMode(ctx: Context, config: DxConfig? = lastConfig): Boolean =
            GlobalBgWallpaperStore.isEffectiveDarkMode(ctx, config)
    }

    override fun installHooks(ctx: FeatureContext): Int {
        lastAssetLoader = ctx.assetLoader
        lastDataDir = ctx.dataDir
        lastConfig = ctx.config
        activeHooker = ctx.hooker
        ctx.hooker.registerOwnerResetCallback(key) {
            GlobalBgHomeChromeEngine.resetAdapterFilterHooksOnUnhook()
        }
        WeChatRealDataProvider.init(ctx.assetLoader, ctx.classLoader)
        if (currentPack == null) {
            GlobalBgWallpaperStore.reloadBackground(ctx.assetLoader, ctx.dataDir)
        }

        var hooks = 0

        ctx.anchor("global-bg.launcher-resume")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.global-bg.launcher-resume", exec) { chain ->
                val result = chain.proceed()
                val act = chain.thisObject as? Activity
                if (act != null && ctx.config.isFeatureEnabled(key)) {
                    trackedActivities.add(act)
                    act.window?.decorView?.post {
                        try {
                            if (!act.isFinishing && !act.isDestroyed) {
                                applyToActivity(act, ctx.config)
                            }
                        } catch (t: Throwable) {
                            DxLog.e(TAG, "launcher-resume post error: ${t.message}", t)
                        }
                    }
                }
                result
            }
            hooks++
        }

        ctx.anchor("global-bg.bottom-tab-set-to")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.global-bg.bottom-tab-set-to", exec) { chain ->
                val result = chain.proceed()
                val tabView = chain.thisObject as? View
                val tabIdx = (chain.args.getOrNull(0) as? Number)?.toInt() ?: -1
                val decor = tabView?.rootView as? ViewGroup
                if (tabView != null && decor != null) {
                    val cfg = ctx.config
                    val directMoments = cfg.isDiscoverDirectMomentsEnabled() && !cfg.isHideDiscoverTabEnabled()
                    val tabHidden = isTabHiddenByConfig(tabIdx, cfg)
                    val st = navStateByDecor.computeIfAbsent(decor) { FloatingNavState() }
                    if (tabIdx in 0..3 && tabIdx != 2 && !tabHidden) {
                        st.lastNonDiscoverTab = tabIdx
                    }

                    if (tabIdx == 2 && directMoments) {
                        val now = SystemClock.uptimeMillis()
                        if (now - st.lastMomentsAutoLaunchMs >= 1200L) {
                            st.lastMomentsAutoLaunchMs = now
                            st.pendingSnapBackFromDiscover = true
                            val act = GlobalBgHomeChromeEngine.resolveActivityForDecor(decor) ?: GlobalBgHomeChromeEngine.unwrapActivity(tabView.context)
                            if (act != null && GlobalBgHomeChromeEngine.launchMomentsDirect(act)) {
                                tabView.postDelayed({
                                    try {
                                        if (st.pendingSnapBackFromDiscover) {
                                            st.pendingSnapBackFromDiscover = false
                                            GlobalBgHomeChromeEngine.snapViewPagerToTabImmediate(decor, st, 0)
                                        }
                                    } catch (_: Throwable) {
                                    }
                                }, 120L)
                            } else {
                                st.pendingSnapBackFromDiscover = false
                            }
                        }
                    } else if (tabIdx in 1..3 && tabHidden) {

                        tabView.post {
                            try {
                                GlobalBgHomeChromeEngine.snapViewPagerToTabImmediate(decor, st, 0)
                            } catch (_: Throwable) {
                            }
                        }
                    }

                    if (cfg.isFeatureEnabled(key)) {
                        val isNight = GlobalBgWallpaperStore.isEffectiveDark(tabView.context)
                        val darkCard = GlobalBgWallpaperStore.isDarkCardTheme()
                        if (tabIdx in 0..3 && !(tabIdx == 2 && directMoments) && !tabHidden) {
                            st.selectedTab = tabIdx
                        }
                        st.navBarRef.get()?.notifyUserActivity()

                        val livePos = GlobalBgHomeChromeEngine.resolveLiveViewPagerScrollPos(st.viewPagerRef.get())
                        val isSliding = livePos != null && kotlin.math.abs(livePos - kotlin.math.round(livePos)) > 0.004f
                        GlobalBgHomeChromeEngine.syncFloatingNavBar(
                            decor,
                            isNight,
                            darkCard,
                            forcedTab = if (tabIdx == 2 && directMoments) st.selectedTab else tabIdx,
                            fastSwipeOnly = isSliding,
                            preloadedScrollPos = livePos
                        )

                        st.pendingTabSweepRunnable?.let { tabView.removeCallbacks(it) }
                        val dp = tabView.resources.displayMetrics.density
                        val settledSweep = Runnable {
                            try {
                                val vp = st.viewPagerRef.get()
                                if (vp != null && vp.isAttachedToWindow) {
                                    val posNow = GlobalBgHomeChromeEngine.resolveLiveViewPagerScrollPos(vp)
                                    val stillMoving = posNow != null && kotlin.math.abs(posNow - kotlin.math.round(posNow)) > 0.004f
                                    if (!stillMoving) {
                                        GlobalBgViewStylist.clearNeutralBackgrounds(decor, vp, isNight, dp, depth = 1)
                                    }
                                }
                            } catch (_: Throwable) {
                            }
                        }
                        st.pendingTabSweepRunnable = settledSweep
                        tabView.postDelayed(settledSweep, 110L)
                    }
                }
                result
            }
            hooks++
        }

        com.example.dx.infra.DxActivityLifecycleHub.ensureInstalled(ctx.hooker)

        com.example.dx.infra.DxActivityLifecycleHub.registerOnCreate(
            id = "global_bg.lifecycle",
            priority = com.example.dx.infra.DxActivityLifecycleHub.PRIORITY_BACKDROP
        ) { act, _ ->
            if (ctx.config.isFeatureEnabled(key)) {
                val isSecurePay = GlobalBgViewStylist.isSecurePayCodeActivity(act)
                if (isSecurePay) {
                    securePayWindowActive = true
                    GlobalBgViewStylist.ensureSolidOpaqueWalletBackdrop(act)
                    act.window?.decorView?.post {
                        try {
                            if (!act.isFinishing && !act.isDestroyed) {
                                GlobalBgViewStylist.ensureSolidOpaqueWalletBackdrop(act)
                            }
                        } catch (_: Throwable) {
                        }
                    }
                } else if (GlobalBgViewStylist.shouldApplyToActivity(act)) {
                    ensurePreFrameBackdrop(act, ctx.config)
                }
            }
        }

        com.example.dx.infra.DxActivityLifecycleHub.registerBeforeResume(
            id = "global_bg.lifecycle",
            priority = com.example.dx.infra.DxActivityLifecycleHub.PRIORITY_BACKDROP
        ) { actBefore ->
            if (ctx.config.isFeatureEnabled(key)) {
                securePayWindowActive = GlobalBgViewStylist.isSecurePayCodeActivity(actBefore)
                if (securePayWindowActive) {
                    GlobalBgViewStylist.ensureSolidOpaqueWalletBackdrop(actBefore)
                }
            }
        }

        com.example.dx.infra.DxActivityLifecycleHub.registerOnResume(
            id = "global_bg.lifecycle",
            priority = com.example.dx.infra.DxActivityLifecycleHub.PRIORITY_BACKDROP
        ) { act ->
            if (act.javaClass.simpleName == "LauncherUI") {
                (act.window?.decorView as? ViewGroup)?.let { d ->
                    navStateByDecor[d]?.let { st ->
                        if (st.pendingSnapBackFromDiscover) {
                            st.pendingSnapBackFromDiscover = false
                            st.lastMomentsAutoLaunchMs = SystemClock.uptimeMillis()
                            GlobalBgHomeChromeEngine.snapViewPagerToTabImmediate(d, st, 0)
                        }
                    }
                }
            }
            if (ctx.config.isFeatureEnabled(key)) {
                if (act.javaClass.simpleName == "LauncherUI") {
                    (act.window?.decorView as? ViewGroup)?.let { d ->
                        navStateByDecor[d]?.let { st ->
                            st.isActivityResumed = true
                            st.lastActivityResumedMs = SystemClock.uptimeMillis()
                            st.lastExtraInsetMs = 0L
                            st.navBarRef.get()?.notifyUserActivity()
                        }
                    }
                }
                val isSecurePay = GlobalBgViewStylist.isSecurePayCodeActivity(act)
                securePayWindowActive = isSecurePay
                if (isSecurePay) {
                    GlobalBgViewStylist.ensureSolidOpaqueWalletBackdrop(act)
                    act.window?.decorView?.post {
                        try {
                            if (!act.isFinishing && !act.isDestroyed) {
                                revertActivity(act)
                                GlobalBgViewStylist.ensureSolidOpaqueWalletBackdrop(act)
                            }
                        } catch (_: Throwable) {
                        }
                    }
                    act.window?.decorView?.postDelayed({
                        try {
                            if (!act.isFinishing && !act.isDestroyed) {
                                GlobalBgViewStylist.ensureSolidOpaqueWalletBackdrop(act)
                            }
                        } catch (_: Throwable) {
                        }
                    }, 150L)
                    if (GlobalBgViewStylist.isWalletOrPayActivity(act)) {
                        act.window?.decorView?.postDelayed({
                            try {
                                if (!act.isFinishing && !act.isDestroyed) {
                                    val dec = act.window?.decorView as? ViewGroup ?: return@postDelayed
                                    WeChatRealDataProvider.mirrorWalletFromActivity(act, dec)
                                }
                            } catch (_: Throwable) {
                            }
                        }, 650L)
                    }
                } else if (GlobalBgViewStylist.shouldApplyToActivity(act)) {
                    trackedActivities.add(act)

                    ensurePreFrameBackdrop(act, ctx.config)
                    act.window?.decorView?.post {
                        try {
                            if (act.isFinishing || act.isDestroyed) return@post
                            if (GlobalBgViewStylist.isSecurePayCodeActivity(act)) {
                                securePayWindowActive = true
                                revertActivity(act)
                                GlobalBgViewStylist.ensureSolidOpaqueWalletBackdrop(act)
                            } else {
                                applyToActivity(act, ctx.config)
                            }
                        } catch (t: Throwable) {
                            DxLog.e(TAG, "activity-resume post error (${act.javaClass.simpleName}): ${t.message}", t)
                        }
                    }
                }
            }
        }

        com.example.dx.infra.DxActivityLifecycleHub.registerOnPause(
            id = "global_bg.lifecycle",
            priority = com.example.dx.infra.DxActivityLifecycleHub.PRIORITY_BACKDROP
        ) { act ->
            if (act.javaClass.simpleName == "LauncherUI") {
                (act.window?.decorView as? ViewGroup)?.let { d ->
                    navStateByDecor[d]?.let { st ->
                        st.isActivityResumed = false
                        st.lastActivityPausedMs = SystemClock.uptimeMillis()

                        if (st.wasChatOpen) {
                            st.pendingExitSnapshot?.let { if (!it.isRecycled) it.recycle() }
                            st.pendingExitSnapshot = null
                        }
                    }
                }
            }
        }
        hooks++

        try {
            val actDispatch = Activity::class.java.getDeclaredMethod("dispatchTouchEvent", MotionEvent::class.java)
            actDispatch.isAccessible = true
            ctx.hooker.hook(key, "dx.global-bg.minus-one-swipe", actDispatch) { chain ->
                val act = chain.thisObject as? Activity
                val ev = chain.args.getOrNull(0) as? MotionEvent
                if (ev != null) {
                    lastTouchUptimeMs = SystemClock.uptimeMillis()
                }
                if (act != null && ev != null &&
                    ctx.config.isFeatureEnabled(key) &&
                    act.javaClass.simpleName == "LauncherUI" &&
                    !MinusOneDrawerOverlay.isShowing(act)
                ) {
                    val decor = act.window?.decorView as? ViewGroup
                    val state = decor?.let { navStateByDecor[it] }
                    if (decor != null && state != null) {
                        val dp = act.resources.displayMetrics.density

                        val actMasked = ev.actionMasked
                        if (actMasked == MotionEvent.ACTION_DOWN || actMasked == MotionEvent.ACTION_UP) {
                            state.lastAutoFadeWakeMs = lastTouchUptimeMs
                            state.navBarRef.get()?.notifyUserActivity()
                        } else if (actMasked == MotionEvent.ACTION_MOVE && (lastTouchUptimeMs - state.lastAutoFadeWakeMs) >= 160L) {
                            state.lastAutoFadeWakeMs = lastTouchUptimeMs
                            state.navBarRef.get()?.notifyUserActivity()
                        }
                        when (actMasked) {
                            MotionEvent.ACTION_DOWN -> {

                                val navBar = state.navBarRef.get()
                                val screenH = act.resources.displayMetrics.heightPixels
                                val inDockZone = (navBar != null && (navBar.isPointInDockExclusionZone(ev.rawX, ev.rawY) || navBar.isScrubbing())) ||
                                    (navBar != null && navBar.visibility == View.VISIBLE && ev.rawY >= screenH - 118f * dp)
                                state.swipeEligible = !inDockZone && GlobalBgViewStylist.isStrictlyOnHomeTab0(decor, state)
                                state.swipeDownX = ev.rawX
                                state.swipeDownY = ev.rawY
                                state.swipeTriggered = false

                                if (state.wasChatOpen) {
                                    state.isTouchDownInChat = true
                                    val sbId = act.resources.getIdentifier("status_bar_height", "dimen", "android")
                                    val sbH = if (sbId > 0) act.resources.getDimensionPixelSize(sbId) else (32f * dp).toInt()
                                    if (ev.rawX < 120f * dp && ev.rawY < sbH + 88f * dp) {
                                        GlobalBgChatChromeEngine.capturePendingChatExitSnapshot(state)
                                    }
                                }
                            }
                            MotionEvent.ACTION_MOVE -> {
                                val dockScrubbing = state.navBarRef.get()?.isScrubbing() == true
                                if (state.swipeEligible && !state.swipeTriggered && !dockScrubbing && GlobalBgViewStylist.isStrictlyOnHomeTab0(decor, state)) {
                                    val dx = ev.rawX - state.swipeDownX
                                    val dy = ev.rawY - state.swipeDownY

                                    if (dx > 48f * dp && dx > kotlin.math.abs(dy) * 1.55f) {
                                        state.swipeTriggered = true
                                        state.swipeEligible = false
                                        GlobalBgHomeChromeEngine.openMinusOneDrawer(decor)
                                        val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                                        try {
                                            chain.proceed(arrayOf<Any?>(cancel))
                                        } finally {
                                            cancel.recycle()
                                        }
                                        return@hook true
                                    }
                                }
                            }
                            MotionEvent.ACTION_UP -> {
                                val dx = kotlin.math.abs(ev.rawX - state.swipeDownX)
                                val dy = kotlin.math.abs(ev.rawY - state.swipeDownY)
                                val canCaptureCardTap = state.swipeEligible ||
                                    (state.selectedTab == 0 && state.chatExitOverlayRef.get() != null)
                                if (canCaptureCardTap && !state.swipeTriggered && dx < 24f * dp && dy < 24f * dp) {

                                    GlobalBgChatChromeEngine.captureTappedChatCardRect(decor, state, ev.rawX, ev.rawY, dp)
                                } else if (state.wasChatOpen && dx < 24f * dp && dy < 24f * dp) {

                                    val sbId = act.resources.getIdentifier("status_bar_height", "dimen", "android")
                                    val sbH = if (sbId > 0) act.resources.getDimensionPixelSize(sbId) else (32f * dp).toInt()
                                    val topBackLimitY = sbH + (72f * dp)
                                    if (ev.rawX < 108f * dp && ev.rawY < topBackLimitY) {
                                        state.userRequestedExitAtMs = SystemClock.uptimeMillis()
                                        GlobalBgChatChromeEngine.capturePendingChatExitSnapshot(state, force = state.chatEnterAnimator?.isRunning == true)
                                        if (state.chatEnterAnimator?.isRunning == true && state.chatExitOverlayRef.get() == null) {
                                            val activeHost = state.chatHostRef.get() ?: GlobalBgChatChromeEngine.findActiveTestTimeForChatting(decor)
                                            if (activeHost != null) {
                                                GlobalBgChatChromeEngine.triggerChatExitTransition(decor, activeHost, state, ctx.config.getChatTransitionStyle(), dp)
                                            }
                                        }
                                    }
                                }
                                state.swipeEligible = false
                                state.swipeTriggered = false
                                state.isTouchDownInChat = false
                            }
                            MotionEvent.ACTION_CANCEL -> {
                                state.swipeEligible = false
                                state.swipeTriggered = false
                                state.isTouchDownInChat = false

                                val activeHost = state.chatHostRef.get()
                                val frosted = activeHost?.let { GlobalBgChatChromeEngine.findChatFrostedChild(it) }
                                if (state.didInteractiveSwipeDrag && (frosted == null || frosted.left < (16 * dp).toInt())) {
                                    state.didInteractiveSwipeDrag = false
                                }
                            }
                        }
                    }
                }
                chain.proceed()
            }
            hooks++
        } catch (t: Throwable) {
            DxLog.w(TAG, "Activity.dispatchTouchEvent swipe hook skipped: ${t.message}")
        }

        try {
            val launcherCls = Class.forName("com.tencent.mm.ui.LauncherUI", false, ctx.classLoader)
            try {
                val lDispatch = launcherCls.getDeclaredMethod("dispatchKeyEvent", KeyEvent::class.java).apply {
                    isAccessible = true
                }
                ctx.hooker.hook(key, "dx.global-bg.minus-one-launcher-key", lDispatch) { chain ->
                    val act = chain.thisObject as? Activity
                    val ev = chain.args.getOrNull(0) as? KeyEvent
                    if (act != null && ev != null &&
                        ev.keyCode == KeyEvent.KEYCODE_BACK &&
                        ctx.config.isFeatureEnabled(key) &&
                        MinusOneDrawerOverlay.isShowing(act)
                    ) {
                        if (ev.action == KeyEvent.ACTION_UP) {
                            MinusOneDrawerOverlay.closeIfShowing(act)
                        }
                        return@hook true
                    }
                    chain.proceed()
                }
                hooks++
            } catch (t: Throwable) {
                DxLog.w(TAG, "LauncherUI.dispatchKeyEvent hook skipped: ${t.message}")
            }
            try {
                val lBack = launcherCls.getDeclaredMethod("onBackPressed").apply { isAccessible = true }
                ctx.hooker.hook(key, "dx.global-bg.minus-one-launcher-back", lBack) { chain ->
                    val act = chain.thisObject as? Activity
                    if (act != null &&
                        ctx.config.isFeatureEnabled(key) &&
                        MinusOneDrawerOverlay.isShowing(act)
                    ) {
                        MinusOneDrawerOverlay.closeIfShowing(act)
                        return@hook null
                    }
                    chain.proceed()
                }
                hooks++
            } catch (t: Throwable) {
                DxLog.w(TAG, "LauncherUI.onBackPressed hook skipped: ${t.message}")
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "LauncherUI back hook class load skipped: ${t.message}")
        }

        try {
            val actKey = Activity::class.java.getDeclaredMethod("dispatchKeyEvent", KeyEvent::class.java)
            actKey.isAccessible = true
            ctx.hooker.hook(key, "dx.global-bg.chat-exit-back", actKey) { chain ->
                val act = chain.thisObject as? Activity
                val ev = chain.args.getOrNull(0) as? KeyEvent
                if (act != null && ev != null &&
                    ev.keyCode == KeyEvent.KEYCODE_BACK &&
                    (ev.action == KeyEvent.ACTION_DOWN || ev.action == KeyEvent.ACTION_UP) &&
                    ctx.config.isFeatureEnabled(key) &&
                    act.javaClass.simpleName == "LauncherUI"
                ) {
                    if (MinusOneDrawerOverlay.isShowing(act)) {
                        if (ev.action == KeyEvent.ACTION_UP) {
                            MinusOneDrawerOverlay.closeIfShowing(act)
                        }
                        return@hook true
                    }
                    val decor = act.window?.decorView as? ViewGroup
                    val state = decor?.let { navStateByDecor[it] }
                    if (decor != null && state != null && state.wasChatOpen && state.chatExitOverlayRef.get() == null) {
                        state.userRequestedExitAtMs = SystemClock.uptimeMillis()
                        val enteringNow = state.chatEnterAnimator?.isRunning == true
                        GlobalBgChatChromeEngine.capturePendingChatExitSnapshot(state, force = enteringNow)
                        if (enteringNow && ev.action == KeyEvent.ACTION_UP) {
                            val activeHost = state.chatHostRef.get() ?: GlobalBgChatChromeEngine.findActiveTestTimeForChatting(decor)
                            if (activeHost != null) {
                                val dp = act.resources.displayMetrics.density
                                GlobalBgChatChromeEngine.triggerChatExitTransition(decor, activeHost, state, ctx.config.getChatTransitionStyle(), dp)
                            }
                        }
                    }
                }
                chain.proceed()
            }
            hooks++
        } catch (t: Throwable) {
            DxLog.w(TAG, "Activity.dispatchKeyEvent hook skipped: ${t.message}")
        }

        try {
            val actBack = Activity::class.java.getDeclaredMethod("onBackPressed")
            actBack.isAccessible = true
            ctx.hooker.hook(key, "dx.global-bg.chat-exit-onback", actBack) { chain ->
                val act = chain.thisObject as? Activity
                if (act != null &&
                    ctx.config.isFeatureEnabled(key) &&
                    act.javaClass.simpleName == "LauncherUI"
                ) {
                    if (MinusOneDrawerOverlay.isShowing(act)) {
                        MinusOneDrawerOverlay.closeIfShowing(act)
                        return@hook null
                    }
                    val decor = act.window?.decorView as? ViewGroup
                    val state = decor?.let { navStateByDecor[it] }
                    if (decor != null && state != null && state.wasChatOpen && state.chatExitOverlayRef.get() == null) {
                        state.userRequestedExitAtMs = SystemClock.uptimeMillis()
                        val enteringNow = state.chatEnterAnimator?.isRunning == true
                        GlobalBgChatChromeEngine.capturePendingChatExitSnapshot(state, force = enteringNow)
                        if (enteringNow) {
                            val activeHost = state.chatHostRef.get() ?: GlobalBgChatChromeEngine.findActiveTestTimeForChatting(decor)
                            if (activeHost != null) {
                                val dp = act.resources.displayMetrics.density
                                GlobalBgChatChromeEngine.triggerChatExitTransition(decor, activeHost, state, ctx.config.getChatTransitionStyle(), dp)
                            }
                        }
                    }
                }
                chain.proceed()
            }
            hooks++
        } catch (t: Throwable) {
            DxLog.w(TAG, "Activity.onBackPressed hook skipped: ${t.message}")
        }

        try {
            val startAnimM = View::class.java.getDeclaredMethod(
                "startAnimation",
                android.view.animation.Animation::class.java
            )
            startAnimM.isAccessible = true
            ctx.hooker.hook(key, "dx.global-bg.chat-start-anim", startAnimM) { chain ->
                val v = chain.thisObject as? View
                val anim = chain.args.getOrNull(0) as? android.view.animation.Animation
                if (v != null && anim != null && ctx.config.isFeatureEnabled(key)) {
                    val style = ctx.config.getChatTransitionStyle()
                    if (style != DxConfig.CHAT_ANIM_DEFAULT) {
                        val decor = v.rootView as? ViewGroup
                        val state = decor?.let { navStateByDecor[it] }
                        val isLauncher = decor != null && state != null &&
                            GlobalBgHomeChromeEngine.unwrapActivity(v.context)?.javaClass?.simpleName == "LauncherUI"
                        if (isLauncher && decor != null && state != null && state.isActivityResumed) {
                            val dp = v.resources.displayMetrics.density
                            val chatHost = GlobalBgChatChromeEngine.resolveChatHostFromAnimTarget(v)
                            if (chatHost != null) {

                                val isShellTarget = GlobalBgChatChromeEngine.isDirectChatShellView(v, chatHost)
                                val isLargeMeasured =
                                    v.width >= (decor.width * 0.85f).toInt() &&
                                    v.height >= (decor.height * 0.85f).toInt()
                                val isEnterSized =
                                    (v.width == 0 || v.width >= (decor.width * 0.85f).toInt()) &&
                                    (v.height == 0 || v.height >= (decor.height * 0.85f).toInt())
                                if (isShellTarget) {
                                    val now = SystemClock.uptimeMillis()
                                    val elapsed = now - state.chatEnteredAtMs
                                    val userAskedExit = (now - state.userRequestedExitAtMs) <= 650L
                                    if (!state.wasChatOpen && chatHost.visibility == View.VISIBLE && isEnterSized) {

                                        GlobalBgChatChromeEngine.zeroAnimationDuration(anim)
                                        GlobalBgChatChromeEngine.beginChatEnterTransition(decor, chatHost, state, style, dp)
                                    } else if (state.chatEnterAnimator?.isRunning == true) {

                                        if (isLargeMeasured &&
                                            GlobalBgChatChromeEngine.containsTranslateAnimation(anim) &&
                                            state.chatExitOverlayRef.get() == null &&
                                            !state.didInteractiveSwipeDrag &&
                                            (userAskedExit || elapsed > 200L)
                                        ) {
                                            if (GlobalBgChatChromeEngine.zeroAnimationDuration(anim)) {
                                                GlobalBgChatChromeEngine.triggerChatExitTransition(decor, chatHost, state, style, dp)
                                            }
                                        } else {

                                            GlobalBgChatChromeEngine.zeroAnimationDuration(anim)
                                        }
                                    } else if (state.wasChatOpen &&
                                        isLargeMeasured &&
                                        GlobalBgChatChromeEngine.containsTranslateAnimation(anim) &&
                                        state.chatExitOverlayRef.get() == null &&
                                        !state.didInteractiveSwipeDrag &&
                                        (userAskedExit || elapsed > 180L)
                                    ) {

                                        if (GlobalBgChatChromeEngine.zeroAnimationDuration(anim)) {
                                            GlobalBgChatChromeEngine.triggerChatExitTransition(decor, chatHost, state, style, dp)
                                        }
                                    }
                                }
                            } else if ((state.wasChatOpen || state.chatEnterAnimator?.isRunning == true || state.chatExitOverlayRef.get() != null) &&
                                GlobalBgChatChromeEngine.isHomeContainerAnimTarget(v, decor, state)
                            ) {

                                GlobalBgChatChromeEngine.zeroAnimationDuration(anim)
                                if (v.translationX != 0f) v.translationX = 0f

                                val now = SystemClock.uptimeMillis()
                                val canInterruptHome = (now - state.userRequestedExitAtMs) <= 650L || (now - state.chatEnteredAtMs) > 220L
                                if (state.wasChatOpen &&
                                    state.chatExitOverlayRef.get() == null &&
                                    !state.didInteractiveSwipeDrag &&
                                    GlobalBgChatChromeEngine.containsTranslateAnimation(anim) &&
                                    canInterruptHome
                                ) {
                                    val activeHost = state.chatHostRef.get() ?: GlobalBgChatChromeEngine.findActiveTestTimeForChatting(decor)
                                    if (activeHost != null) {
                                        GlobalBgChatChromeEngine.triggerChatExitTransition(decor, activeHost, state, style, dp)
                                    }
                                }
                            }
                        }
                    }
                }
                chain.proceed()
            }
            hooks++
        } catch (t: Throwable) {
            DxLog.w(TAG, "View.startAnimation chat hook skipped: ${t.message}")
        }

        try {
            val swipeCls = Class.forName("com.tencent.mm.ui.widget.SwipeBackLayout", false, ctx.classLoader)
            val computeScrollM = swipeCls.getDeclaredMethod("computeScroll")
            computeScrollM.isAccessible = true
            ctx.hooker.hook(key, "dx.global-bg.swipe-compute-scroll", computeScrollM) { chain ->
                val swipeView = chain.thisObject as? ViewGroup
                var decor: ViewGroup? = null
                var state: FloatingNavState? = null
                var chatHost: ViewGroup? = null
                if (swipeView != null && ctx.config.isFeatureEnabled(key)) {
                    val style = ctx.config.getChatTransitionStyle()
                    if (style != DxConfig.CHAT_ANIM_DEFAULT) {
                        val host = GlobalBgChatChromeEngine.resolveChatHostFromAnimTarget(swipeView)
                        if (host != null) {
                            val d = host.rootView as? ViewGroup
                            val st = d?.let { navStateByDecor[it] }
                            if (d != null && st != null && GlobalBgHomeChromeEngine.unwrapActivity(host.context)?.javaClass?.simpleName == "LauncherUI") {
                                decor = d
                                state = st
                                chatHost = host
                                val now = SystemClock.uptimeMillis()
                                val canInterruptSwipe = (now - st.userRequestedExitAtMs) <= 650L || (now - st.chatEnteredAtMs) > 160L
                                if (st.isActivityResumed &&
                                    st.wasChatOpen &&
                                    st.chatExitOverlayRef.get() == null &&
                                    !st.isTouchDownInChat &&
                                    !st.didInteractiveSwipeDrag &&
                                    canInterruptSwipe
                                ) {
                                    val frosted = GlobalBgChatChromeEngine.findChatFrostedChild(host)
                                    if (frosted != null && frosted.left > 0) {
                                        val dp = host.resources.displayMetrics.density
                                        GlobalBgChatChromeEngine.triggerChatExitTransition(d, host, st, style, dp)
                                    }
                                }
                            }
                        }
                    }
                }
                val res = chain.proceed()
                val d = decor
                val st = state
                if (d != null && st != null) {
                    val enterRunning = st.chatEnterAnimator?.isRunning == true
                    val exitRunning = st.chatExitOverlayRef.get() != null
                    if (enterRunning || exitRunning) {
                        GlobalBgChatChromeEngine.ensureHomeChainVisible(d, chatHost, st.nativeTabRef.get(), st)
                        GlobalBgChatChromeEngine.keepHomeChromeVisible(st)
                    } else if (st.isActivityResumed &&
                        st.wasChatOpen &&
                        !st.isTouchDownInChat &&
                        !st.didInteractiveSwipeDrag &&
                        ((SystemClock.uptimeMillis() - st.userRequestedExitAtMs) <= 650L ||
                            (SystemClock.uptimeMillis() - st.chatEnteredAtMs) > 160L)
                    ) {
                        val host = chatHost
                        val frosted = host?.let { GlobalBgChatChromeEngine.findChatFrostedChild(it) }
                        if (host != null && frosted != null && frosted.left > 0) {
                            val dp = host.resources.displayMetrics.density
                            GlobalBgChatChromeEngine.triggerChatExitTransition(d, host, st, ctx.config.getChatTransitionStyle(), dp)
                            GlobalBgChatChromeEngine.ensureHomeChainVisible(d, host, st.nativeTabRef.get(), st)
                            GlobalBgChatChromeEngine.keepHomeChromeVisible(st)
                        }
                    }
                }
                res
            }
            hooks++
        } catch (t: Throwable) {
            DxLog.d(TAG, "SwipeBackLayout.computeScroll hook skipped: ${t.message}")
        }

        try {
            val launcherCls = Class.forName("com.tencent.mm.ui.LauncherUI", false, ctx.classLoader)
            var curCls: Class<*>? = launcherCls
            var onSwipeM: Method? = null
            while (curCls != null && onSwipeM == null) {
                onSwipeM = try {
                    curCls.getDeclaredMethod("onSwipe", Float::class.javaPrimitiveType)
                } catch (_: NoSuchMethodException) {
                    null
                }
                curCls = curCls.superclass
            }
            if (onSwipeM != null) {
                onSwipeM.isAccessible = true
                ctx.hooker.hook(key, "dx.global-bg.launcher-onswipe", onSwipeM) { chain ->
                    val act = chain.thisObject as? Activity
                    val pct = (chain.args.getOrNull(0) as? Number)?.toFloat() ?: 1f
                    var decor: ViewGroup? = null
                    var state: FloatingNavState? = null
                    if (act != null && ctx.config.isFeatureEnabled(key) && act.javaClass.simpleName == "LauncherUI") {
                        val style = ctx.config.getChatTransitionStyle()
                        if (style != DxConfig.CHAT_ANIM_DEFAULT) {
                            val d = act.window?.decorView as? ViewGroup
                            val st = d?.let { navStateByDecor[it] }
                            if (d != null && st != null) {
                                decor = d
                                state = st
                                val now = SystemClock.uptimeMillis()
                                val canInterruptOnSwipe = (now - st.userRequestedExitAtMs) <= 650L || (now - st.chatEnteredAtMs) > 160L
                                if (st.isActivityResumed &&
                                    st.wasChatOpen &&
                                    st.chatExitOverlayRef.get() == null &&
                                    !st.isTouchDownInChat &&
                                    !st.didInteractiveSwipeDrag &&
                                    pct > 0.001f && pct < 0.999f &&
                                    canInterruptOnSwipe
                                ) {
                                    val host = st.chatHostRef.get() ?: GlobalBgChatChromeEngine.findActiveTestTimeForChatting(d)
                                    if (host != null) {
                                        val dp = act.resources.displayMetrics.density
                                        GlobalBgChatChromeEngine.triggerChatExitTransition(d, host, st, style, dp)
                                    }
                                }
                            }
                        }
                    }
                    val res = chain.proceed()
                    val d = decor
                    val st = state
                    if (d != null && st != null &&
                        (st.chatEnterAnimator?.isRunning == true || st.chatExitOverlayRef.get() != null)
                    ) {
                        GlobalBgChatChromeEngine.ensureHomeChainVisible(d, st.chatHostRef.get(), st.nativeTabRef.get(), st)
                        GlobalBgChatChromeEngine.keepHomeChromeVisible(st)
                    }
                    res
                }
                hooks++
            }
        } catch (t: Throwable) {
            DxLog.d(TAG, "LauncherUI.onSwipe hook skipped: ${t.message}")
        }

        try {
            val ttfcCls = Class.forName("com.tencent.mm.ui.tools.TestTimeForChatting", false, ctx.classLoader)
            val setVisM = ttfcCls.getDeclaredMethod("setVisibility", Int::class.javaPrimitiveType)
            setVisM.isAccessible = true
            ctx.hooker.hook(key, "dx.global-bg.chat-set-vis", setVisM) { chain ->
                val chatHost = chain.thisObject as? ViewGroup
                val newVis = (chain.args.getOrNull(0) as? Number)?.toInt() ?: View.VISIBLE
                if (chatHost != null && ctx.config.isFeatureEnabled(key)) {
                    val style = ctx.config.getChatTransitionStyle()
                    if (style != DxConfig.CHAT_ANIM_DEFAULT &&
                        newVis != View.VISIBLE &&
                        chatHost.visibility == View.VISIBLE &&
                        chatHost.childCount > 0
                    ) {
                        val decor = chatHost.rootView as? ViewGroup
                        val state = decor?.let { navStateByDecor[it] }
                        if (decor != null && state != null && state.isActivityResumed && state.wasChatOpen && state.chatExitOverlayRef.get() == null) {
                            val dp = chatHost.resources.displayMetrics.density
                            GlobalBgChatChromeEngine.triggerChatExitTransition(decor, chatHost, state, style, dp)
                        }
                    }
                }
                chain.proceed()
            }
            hooks++
        } catch (_: NoSuchMethodException) {

        } catch (t: Throwable) {
            DxLog.d(TAG, "TestTimeForChatting.setVisibility hook skipped: ${t.message}")
        }

        try {
            val muteCls = Class.forName("com.tencent.mm.plugin.story.ui.view.StoryMuteView", false, ctx.classLoader)
            val mSetVis = View::class.java.getDeclaredMethod("setVisibility", Int::class.javaPrimitiveType).apply { isAccessible = true }
            val ownSetVis = try {
                muteCls.getDeclaredMethod("setVisibility", Int::class.javaPrimitiveType).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                null
            }
            if (ownSetVis != null) {
                ctx.hooker.hook(key, "dx.global-bg.story-mute-vis", ownSetVis) { chain ->
                    if (ctx.config.isFeatureEnabled(key)) {
                        return@hook chain.proceed(arrayOf<Any?>(View.GONE))
                    }
                    chain.proceed()
                }
                hooks++
            }
            val ownDispatchDraw = try {
                muteCls.getDeclaredMethod("dispatchDraw", Canvas::class.java).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                null
            }
            if (ownDispatchDraw != null) {
                ctx.hooker.hook(key, "dx.global-bg.story-mute-draw", ownDispatchDraw) { chain ->
                    if (ctx.config.isFeatureEnabled(key)) {
                        (chain.thisObject as? View)?.let { v ->
                            if (v.alpha != 0f) v.alpha = 0f
                            if (v.visibility != View.GONE) v.visibility = View.GONE
                        }
                        return@hook null
                    }
                    chain.proceed()
                }
                hooks++
            }
            val ownOnDraw = try {
                muteCls.getDeclaredMethod("onDraw", Canvas::class.java).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                null
            }
            if (ownOnDraw != null) {
                ctx.hooker.hook(key, "dx.global-bg.story-mute-ondraw", ownOnDraw) { chain ->
                    if (ctx.config.isFeatureEnabled(key)) {
                        (chain.thisObject as? View)?.let { v ->
                            if (v.alpha != 0f) v.alpha = 0f
                            if (v.visibility != View.GONE) v.visibility = View.GONE
                        }
                        return@hook null
                    }
                    chain.proceed()
                }
                hooks++
            }

            val ownOnLayout = try {
                muteCls.getDeclaredMethod(
                    "onLayout",
                    Boolean::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                ).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                null
            }
            if (ownOnLayout != null) {
                ctx.hooker.hook(key, "dx.global-bg.story-mute-layout", ownOnLayout) { chain ->
                    val res = chain.proceed()
                    if (ctx.config.isFeatureEnabled(key)) {
                        (chain.thisObject as? View)?.let { v ->
                            if (v.alpha != 0f) v.alpha = 0f
                            if (v.visibility != View.GONE) v.visibility = View.GONE
                        }
                    }
                    res
                }
                hooks++
            }

            for ((idx, ctor) in muteCls.declaredConstructors.withIndex()) {
                ctor.isAccessible = true
                ctx.hooker.hook(key, "dx.global-bg.story-mute-ctor-$idx", ctor) { chain ->
                    val res = chain.proceed()
                    try {
                        if (ctx.config.isFeatureEnabled(key)) {
                            val v = chain.thisObject as? View
                            if (v != null) {
                                v.visibility = View.GONE
                                v.alpha = 0f
                                v.scaleX = 0f
                                v.scaleY = 0f
                            }
                        }
                    } catch (_: Throwable) {
                    }
                    res
                }
                hooks++
            }
        } catch (t: Throwable) {
            DxLog.d(TAG, "StoryMuteView hook skipped: ${t.message}")
        }

        try {
            val gradBgCls = Class.forName(
                "com.tencent.mm.dynamicbackground.view.GradientColorBackgroundView",
                false,
                ctx.classLoader
            )
            val mOnDraw = gradBgCls.getDeclaredMethod("onDraw", Canvas::class.java).apply { isAccessible = true }
            ctx.hooker.hook(key, "dx.global-bg.purple-grad-ondraw", mOnDraw) { chain ->
                if (ctx.config.isFeatureEnabled(key)) {
                    return@hook null
                }
                chain.proceed()
            }
            hooks++
        } catch (t: Throwable) {
            DxLog.d(TAG, "GradientColorBackgroundView#onDraw hook skipped: ${t.message}")
        }

        SettingsEntry.customPlusMenuPresenter = { act, entries, onSelect ->
            if (ctx.config.isFeatureEnabled(key)) {
                val darkCard = GlobalBgWallpaperStore.isDarkCardTheme(ctx.config)
                val scheme = if (darkCard) GlobalBgWallpaperStore.resolveMonetScheme(act, ctx.config) else null
                val effectiveDark = scheme?.isDark ?: GlobalBgWallpaperStore.isNightMode(act)
                val leftHanded = ctx.config.isGlobalBgLeftHanded()
                val augmented = ArrayList<SettingsEntry.PlusMenuEntry>(entries.size + 1)
                augmented.addAll(entries)
                if (augmented.none { it.nativeIndex == MonetPlusSpeedDialOverlay.MENU_ID_PRIVACY_BLUR }) {
                    augmented.add(GlobalBgHomeChromeEngine.buildPrivacyPlusEntry())
                }
                MonetPlusSpeedDialOverlay.show(act, augmented, scheme, effectiveDark, leftHanded) { chosen ->
                    if (chosen.nativeIndex == MonetPlusSpeedDialOverlay.MENU_ID_PRIVACY_BLUR) {
                        GlobalBgHomeChromeEngine.togglePrivacyBlurFromUi(act, ctx.config)
                    } else {
                        onSelect(chosen)
                    }
                }
            } else {
                false
            }
        }
        SettingsEntry.customNativePlusFallback = { act ->
            val decor = act.window?.decorView as? ViewGroup
            if (decor != null) GlobalBgHomeChromeEngine.triggerNativeHomePlus(decor, allowFallbackOverlay = false) else false
        }

        try {
            val phoneWinCls = Class.forName("com.android.internal.policy.PhoneWindow")
            val mSetNavColor = phoneWinCls.getDeclaredMethod("setNavigationBarColor", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
            ctx.hooker.hook(key, "dx.global-bg.phonewin-nav-color", mSetNavColor) { chain ->
                if (ctx.config.isFeatureEnabled(key) && !securePayWindowActive) {
                    val color = (chain.args.getOrNull(0) as? Number)?.toInt() ?: 0
                    if (color != Color.TRANSPARENT && GlobalBgViewStylist.isNeutralColor(color)) {
                        val win = chain.thisObject as? android.view.Window
                        val act = GlobalBgHomeChromeEngine.unwrapActivity(win?.context)
                        if (act == null || GlobalBgViewStylist.shouldApplyToActivity(act)) {
                            return@hook chain.proceed(arrayOf<Any?>(Color.TRANSPARENT))
                        }
                    }
                }
                chain.proceed()
            }
            hooks++
        } catch (t: Throwable) {
            DxLog.d(TAG, "PhoneWindow.setNavigationBarColor hook skipped: ${t.message}")
        }

        DotLinePopupMenuEngine.install(ctx.config, ctx.hooker)

        com.example.dx.feature.sns.MomentsCardEngine.install(ctx.config, ctx.hooker, ctx.classLoader)

        com.example.dx.feature.profileId.FriendProfileEngine.install(ctx.config, ctx.hooker, ctx.classLoader)
        com.example.dx.feature.profileId.ChatroomInfoEngine.install(ctx.config, ctx.hooker, ctx.classLoader)

        refreshAllLiveActivities(ctx.config)
        return hooks
    }

    override fun revert(ctx: FeatureContext) {
        com.example.dx.infra.DxActivityLifecycleHub.unregister("global_bg.lifecycle")
        SettingsEntry.customPlusMenuPresenter = null
        SettingsEntry.customNativePlusFallback = null
        activeHooker = null
        GlobalBgHomeChromeEngine.resetAdapterFilterHooksOnUnhook()
        super.revert(ctx)
        val acts = synchronized(trackedActivities) { trackedActivities.toList() }
        for (act in acts) {
            if (!act.isFinishing && !act.isDestroyed) {
                act.runOnUiThread { revertActivity(act) }
            }
        }
        modifiedViews.clear()
        extraBgHosts.clear()
        navStateByDecor.clear()
        listsByDecor.clear()
        barsByDecor.clear()
    }
}
