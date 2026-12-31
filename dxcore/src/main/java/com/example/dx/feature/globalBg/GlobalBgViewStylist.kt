package com.example.dx.feature.globalBg

import android.app.Activity
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.ColorStateListDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.NinePatchDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.SystemClock
import android.text.Spannable
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RelativeLayout
import android.widget.TextView
import com.example.dx.infra.DxConfig
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.infra.TabPurifyEngine
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.feature.personal.MePersonalHubView
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

internal object GlobalBgViewStylist {
    private const val TAG = "GlobalBg"
    private val SKIPPED_ACTIVITY_KEYWORDS = listOf(
        "ScanUI", "Gallery", "Voip", "Video", "Camera", "Record", "Sight",
        "AppBrand", "WebView", "SnsBrowse", "SnsUpload", "WalletPwd",
        "Lens", "ImagePreview", "CropImage", "Live", "Finder",
        "WebWX", "ExtDevice", "LoginDevice", "OnlineDevice", "MultiDevice",
        "Exdevice", "LiteApp",
        "ProfileHdHeadImg", "HdHeadImg", "GetHdHeadImage", "ShowHeadImg",
        "PreviewHdHeadImg", "AvatarPreview", "BigImage", "PhotoView"
    )

    private const val FLUTTER_LIGHT_KEY_AGSL = """
        uniform shader contents;
        half4 main(float2 coord) {
            half4 c = contents.eval(coord);
            half mx = max(c.r, max(c.g, c.b));
            half mn = min(c.r, min(c.g, c.b));
            half chroma = mx - mn;
            half lum = dot(c.rgb, half3(0.299, 0.587, 0.114));
            float isNeutral = 1.0 - smoothstep(0.02, 0.05, chroma);
            float isBg = smoothstep(0.85, 0.92, lum) * isNeutral;
            float outAlpha = 1.0 - isBg;
            return half4(c.rgb * outAlpha, c.a * outAlpha);
        }
    """

    private const val FLUTTER_DARK_KEY_AGSL = """
        uniform shader contents;
        half4 main(float2 coord) {
            half4 c = contents.eval(coord);
            half mx = max(c.r, max(c.g, c.b));
            half mn = min(c.r, min(c.g, c.b));
            half chroma = mx - mn;
            half lum = dot(c.rgb, half3(0.299, 0.587, 0.114));
            float isNeutral = 1.0 - smoothstep(0.02, 0.05, chroma);
            float isBg = (1.0 - smoothstep(0.10, 0.17, lum)) * isNeutral;
            float outAlpha = 1.0 - isBg;
            return half4(c.rgb * outAlpha, c.a * outAlpha);
        }
    """

    @Volatile private var nmGetColor: Method? = null
    @Volatile internal var nmSetColor: Method? = null
    @Volatile internal var nmGetPaint: Method? = null
    @Volatile private var frostedSetEnabled: Method? = null
    @Volatile private var frostedSetColor: Method? = null
    @Volatile private var frostedSetTopBlurH: Method? = null
    @Volatile private var frostedSetBottomBlurH: Method? = null
    @Volatile private var actionBarSetPrimaryBg: Method? = null
    @Volatile private var actionBarSetStackedBg: Method? = null
    @Volatile private var weImageSetIconColor: Method? = null
    private val edgeBarMethodsCache = ConcurrentHashMap<Class<*>, List<Pair<Method, Any>>>()
    @Volatile private var flutterIsInSwap: Method? = null
    @Volatile private var flutterSwitchSurface: Method? = null
    @Volatile internal var flutterSetEnableSwitch: Method? = null
    @Volatile private var bounceMethods: List<Method>? = null
    @Volatile private var kindaBgColorField: Field? = null
    @Volatile private var kindaInsetDrawableField: Field? = null
    @Volatile private var kindaBtnColorField: Field? = null

    private val spanIntFieldsCache = ConcurrentHashMap<Class<*>, List<Field>>()

    internal fun isSecurePayActivityDescriptor(name: String, extraStr: String = ""): Boolean {
        if (name.contains("Offline", ignoreCase = true) ||
            name.contains(".plugin.collect.", ignoreCase = true) ||
            name.contains("CollectMainUI", ignoreCase = true) ||
            name.contains("CollectHKMainUI", ignoreCase = true) ||
            name.contains("CollectQrCode", ignoreCase = true) ||
            name.contains("WalletBalance", ignoreCase = true) ||
            name.contains(".plugin.wallet.balance.", ignoreCase = true) ||
            name.contains("WalletIndexUI", ignoreCase = true) ||
            name.contains("WalletBaseUI", ignoreCase = true) ||
            name.contains("WalletLqt", ignoreCase = true) ||
            name.contains(".lqt.", ignoreCase = true) ||
            name.contains(".plugin.remittance.", ignoreCase = true) ||
            name.contains("Remittance", ignoreCase = true) ||
            name.contains("WalletPay", ignoreCase = true) ||
            name.contains("WalletCheckPwd", ignoreCase = true) ||
            name.contains("WalletOrderInfo", ignoreCase = true) ||
            name.contains("WalletBalanceFetch", ignoreCase = true) ||
            name.contains("WalletBalanceSave", ignoreCase = true) ||
            name.contains("F2fDynamicCode", ignoreCase = true) ||
            name.startsWith("com.tencent.kinda.") ||
            name.endsWith("UIPageFragmentActivity")
        ) {
            return true
        }
        if (extraStr.isNotEmpty() && (
            extraStr.contains("offline", ignoreCase = true) ||
            extraStr.contains("f2f", ignoreCase = true) ||
            extraStr.contains("qrcode", ignoreCase = true) ||
            extraStr.contains("qr_code", ignoreCase = true) ||
            extraStr.contains("coin_purse", ignoreCase = true) ||
            extraStr.contains("pay_code", ignoreCase = true) ||
            extraStr.contains("collect", ignoreCase = true) ||
            extraStr.contains("receive_qr", ignoreCase = true) ||
            extraStr.contains("remittance", ignoreCase = true) ||
            extraStr.contains("transfer", ignoreCase = true) ||
            extraStr.contains("lqt", ignoreCase = true)
        )) {
            return true
        }
        return false
    }

    internal fun isSecurePayCodeActivity(activity: Activity): Boolean {
        val name = activity.javaClass.name
        val flags = try {
            activity.window?.attributes?.flags ?: 0
        } catch (_: Throwable) {
            0
        }
        if ((flags and WindowManager.LayoutParams.FLAG_SECURE) != 0) return true
        val extraStr = if (name.endsWith("UIPageFragmentActivity")) {
            try {
                activity.intent?.extras?.let { b ->
                    b.keySet().joinToString(" ") { k -> "$k=${b.get(k)}" }
                }.orEmpty()
            } catch (_: Throwable) {
                ""
            }
        } else {
            ""
        }
        return isSecurePayActivityDescriptor(name, extraStr)
    }

    internal fun isWalletOrPayActivity(activity: Activity): Boolean {
        val name = activity.javaClass.name
        return isSecurePayCodeActivity(activity) ||
            name.contains("Wallet", ignoreCase = true) ||
            name.contains("Kinda", ignoreCase = true) ||
            name.contains("CollectMainUI", ignoreCase = true) ||
            name.contains("MallIndexUI", ignoreCase = true) ||
            name.contains(".plugin.wallet", ignoreCase = true) ||
            name.contains(".plugin.offline.", ignoreCase = true) ||
            name.contains(".plugin.collect.", ignoreCase = true) ||
            name.contains(".plugin.remittance.", ignoreCase = true) ||
            name.endsWith("PayUI")
    }

    internal fun ensureSolidOpaqueWalletBackdrop(activity: Activity) {
        try {
            val win = activity.window ?: return
            val attrs = win.attributes
            if (win.isFloating) return
            val isDimDialog = attrs != null &&
                ((attrs.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0) &&
                attrs.dimAmount > 0.05f &&
                attrs.height != WindowManager.LayoutParams.MATCH_PARENT
            if (isDimDialog) return

            val decor = win.decorView as? ViewGroup ?: return
            val solidColor = if (GlobalBgWallpaperStore.isNightMode(activity)) 0xFF111111.toInt() else Color.WHITE

            fun isTransparentOrStripped(bg: Drawable?): Boolean =
                bg == null ||
                    bg is TransparentSentinelDrawable ||
                    bg is GlobalBgBackdropDrawable ||
                    (bg is ColorDrawable && Color.alpha(bg.color) < 255)

            if (isTransparentOrStripped(decor.background)) {
                win.setBackgroundDrawable(ColorDrawable(solidColor))
            }
            if (decor.willNotDraw()) decor.setWillNotDraw(false)

            if (decor.childCount > 0) {
                val child0 = decor.getChildAt(0)
                if (child0 != null && isTransparentOrStripped(child0.background)) {
                    child0.setBackgroundColor(solidColor)
                }
            }

            val content = decor.findViewById<View>(android.R.id.content)
            if (content != null) {
                if (isTransparentOrStripped(content.background)) {
                    content.setBackgroundColor(solidColor)
                }
                if (content is ViewGroup && content.childCount > 0) {
                    val rootContent = content.getChildAt(0)
                    if (rootContent != null) {
                        if (isTransparentOrStripped(rootContent.background)) {
                            rootContent.setBackgroundColor(solidColor)
                        }
                        if (rootContent is ViewGroup && rootContent.javaClass.name.endsWith("SwipeBackLayout")) {
                            for (i in 0 until rootContent.childCount) {
                                val swChild = rootContent.getChildAt(i) ?: continue
                                if (isTransparentOrStripped(swChild.background)) {
                                    swChild.setBackgroundColor(solidColor)
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    internal fun shouldApplyToActivity(activity: Activity): Boolean {
        val name = activity.javaClass.name
        if (!name.startsWith("com.tencent.mm.")) return false
        if (SKIPPED_ACTIVITY_KEYWORDS.any { name.contains(it, ignoreCase = true) }) return false
        if (isSecurePayCodeActivity(activity)) return false
        return true
    }

    internal fun disableFrostedContentOverlay(v: View) {
        try {
            val mEnable = frostedSetEnabled
                ?: v.javaClass.getMethod("setFrostedEnabled", Boolean::class.javaPrimitiveType).also { frostedSetEnabled = it }
            val mColor = frostedSetColor
                ?: v.javaClass.getMethod("setFrostedColor", Int::class.javaPrimitiveType).also { frostedSetColor = it }
            mEnable.invoke(v, false)
            mColor.invoke(v, Color.TRANSPARENT)
        } catch (_: Throwable) {
        }
        try {
            val mTop = frostedSetTopBlurH
                ?: v.javaClass.getMethod("setTopBlurAreaHeight", Int::class.javaPrimitiveType).also { frostedSetTopBlurH = it }
            val mBot = frostedSetBottomBlurH
                ?: v.javaClass.getMethod("setBottomBlurAreaHeight", Int::class.javaPrimitiveType).also { frostedSetBottomBlurH = it }
            mTop.invoke(v, 0)
            mBot.invoke(v, 0)
        } catch (_: Throwable) {
        }
    }

    internal fun clearBounceViewColors(v: View) {
        try {
            val methods = bounceMethods ?: listOf(
                "setStart2EndBgColor",
                "setEnd2StartBgColor",
                "setStart2EndBgColorByActionBar",
                "setEnd2StartBgColorByNavigationBar",
                "setBgColor"
            ).mapNotNull { name ->
                try {
                    v.javaClass.getMethod(name, Int::class.javaPrimitiveType)
                } catch (_: Throwable) {
                    null
                }
            }.also { bounceMethods = it }
            for (m in methods) {
                m.invoke(v, Color.TRANSPARENT)
            }
        } catch (_: Throwable) {
        }
    }

    internal fun setActionBarPrimaryBg(v: View, color: Int) {
        try {
            val mPrimary = actionBarSetPrimaryBg
                ?: v.javaClass.getMethod("setPrimaryBackground", Drawable::class.java).also { actionBarSetPrimaryBg = it }
            mPrimary.invoke(v, TransparentSentinelDrawable(color))
            val mStacked = actionBarSetStackedBg
                ?: v.javaClass.getMethod("setStackedBackground", Drawable::class.java).also { actionBarSetStackedBg = it }
            mStacked.invoke(v, null)
        } catch (_: Throwable) {
        }
    }

    internal fun applyFlutterWallpaperKey(flutterView: View, isNight: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        try {
            try {
                val mInSwap = flutterIsInSwap
                    ?: flutterView.javaClass.getMethod("isInSwapSurface").also { flutterIsInSwap = it }
                val mSwitch = flutterSwitchSurface
                    ?: flutterView.javaClass.getMethod("switchSurface", Boolean::class.javaPrimitiveType).also { flutterSwitchSurface = it }
                val mEnable = flutterSetEnableSwitch
                    ?: flutterView.javaClass.getMethod("setEnableSwitchSurface", Boolean::class.javaPrimitiveType).also { flutterSetEnableSwitch = it }

                val inSwap = (mInSwap.invoke(flutterView) as? Boolean) == true
                if (inSwap) {

                    mEnable.invoke(flutterView, true)
                    mSwitch.invoke(flutterView, false)
                }
                mEnable.invoke(flutterView, false)
            } catch (_: Throwable) {
            }

            val modeTag = if (isNight) 2 else 1
            if (flutterView is ViewGroup) {
                for (i in 0 until flutterView.childCount) {
                    val child = flutterView.getChildAt(i) ?: continue
                    if (child is TextureView) {
                        if (child.isOpaque) {
                            child.isOpaque = false
                        }
                        if (child.getTag(GlobalBgFeature.TAG_KEY_FLUTTER_MOD) != modeTag) {
                            val agsl = if (isNight) FLUTTER_DARK_KEY_AGSL else FLUTTER_LIGHT_KEY_AGSL
                            val shader = RuntimeShader(agsl)
                            child.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "contents"))
                            child.setTag(GlobalBgFeature.TAG_KEY_FLUTTER_MOD, modeTag)
                            GlobalBgFeature.modifiedViews.add(child)
                        }
                    }
                }
            }
            if (flutterView.getTag(GlobalBgFeature.TAG_KEY_FLUTTER_MOD) == null) {
                flutterView.setTag(GlobalBgFeature.TAG_KEY_FLUTTER_MOD, modeTag)
                GlobalBgFeature.modifiedViews.add(flutterView)
                val ctxName = flutterView.context?.javaClass?.simpleName.orEmpty()
                val isBizTimeline = ctxName.contains("BizFlutter") || ctxName.contains("BrandService")
                if (isBizTimeline) {
                    applyFlutterBoldAndScale(flutterView, enable = true)
                    flutterView.postDelayed({
                        if (flutterView.getTag(GlobalBgFeature.TAG_KEY_FLUTTER_MOD) != null) {
                            applyFlutterBoldAndScale(flutterView, enable = true)
                        }
                    }, 400L)
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "applyFlutterWallpaperKey failed: ${t.message}")
        }
    }

    internal fun applyFlutterBoldAndScale(flutterView: View, enable: Boolean) {
        try {
            val cls = flutterView.javaClass
            val cl = cls.classLoader ?: return

            val delegateCls = Class.forName("io.flutter.embedding.android.FlutterView\$FontScaleDelegate", false, cl)
            val setDelegate = cls.getMethod("setFontScaleDelegate", delegateCls)
            val sendSettings = cls.getMethod("sendUserSettingsToFlutter")
            if (enable) {
                val baseScale = flutterView.resources.configuration.fontScale.coerceIn(0.8f, 1.4f)
                val boostedScale = (baseScale * 1.15f).coerceAtMost(1.40f)
                val proxy = Proxy.newProxyInstance(cl, arrayOf(delegateCls)) { _, method, _ ->
                    if (method.name == "getFontScale") boostedScale else null
                }
                setDelegate.invoke(flutterView, proxy)
            } else {
                setDelegate.invoke(flutterView, null)
            }
            sendSettings.invoke(flutterView)

            val getEngine = cls.getMethod("getAttachedFlutterEngine")
            val engine = getEngine.invoke(flutterView) ?: return
            val accChannel = engine.javaClass.getMethod("getAccessibilityChannel").invoke(engine) ?: return
            val setAccFlags = accChannel.javaClass.getMethod("setAccessibilityFeatures", Int::class.javaPrimitiveType)
            val boldFlag = if (enable) {
                try {
                    val featCls = Class.forName("io.flutter.view.AccessibilityBridge\$AccessibilityFeature", false, cl)
                    val boldEnum = featCls.getField("BOLD_TEXT").get(null)
                    val valField = featCls.declaredFields.firstOrNull { it.type == Int::class.javaPrimitiveType }
                    valField?.isAccessible = true
                    (valField?.getInt(boldEnum) ?: 8)
                } catch (_: Throwable) {
                    8
                }
            } else {
                0
            }
            setAccFlags.invoke(accChannel, boldFlag)
        } catch (t: Throwable) {
            DxLog.w(TAG, "applyFlutterBoldAndScale($enable) failed: ${t.message}")
        }
    }

    private fun neutralizeCanvasScrimPaints(targetView: View) {
        try {
            @Suppress("UNCHECKED_CAST")
            val saved = (targetView.getTag(GlobalBgFeature.TAG_KEY_ORIG_PAINTS) as? MutableList<Pair<Field, Paint>>)
                ?: ArrayList<Pair<Field, Paint>>()
            var replacedAny = false
            var cur: Class<*>? = targetView.javaClass
            while (cur != null && cur.name.startsWith("com.tencent.mm.")) {
                for (f in cur.declaredFields) {
                    if (!Modifier.isStatic(f.modifiers) && f.type == Paint::class.java) {
                        f.isAccessible = true
                        val orig = f.get(targetView) as? Paint
                        if (orig != null && orig !is LockedTransparentPaint) {
                            if (saved.none { it.first == f }) {
                                saved.add(f to orig)
                            }
                            f.set(targetView, LockedTransparentPaint())
                            replacedAny = true
                        }
                    }
                }
                cur = cur.superclass
            }
            if (replacedAny) {
                if (targetView.getTag(GlobalBgFeature.TAG_KEY_ORIG_PAINTS) == null) {
                    targetView.setTag(GlobalBgFeature.TAG_KEY_ORIG_PAINTS, saved)
                    GlobalBgFeature.modifiedViews.add(targetView)
                }
                targetView.invalidate()
            }
        } catch (_: Throwable) {
        }
    }

    internal fun clearEdgeToEdgeSystemBars(v: View) {
        val cls = v.javaClass
        val ops = edgeBarMethodsCache.computeIfAbsent(cls) { c ->
            val list = ArrayList<Pair<Method, Any>>(4)
            val candidates: List<Pair<String, Pair<Class<*>, Any>>> = listOf(
                "setStatusBarColor" to (Int::class.javaPrimitiveType!! to Color.TRANSPARENT),
                "setNavigationBarBackgroundColor" to (Int::class.javaPrimitiveType!! to Color.TRANSPARENT),
                "setNavigationBarColor" to (Int::class.javaPrimitiveType!! to Color.TRANSPARENT),
                "setDisableNavigationBarContrastEnforced" to (Boolean::class.javaPrimitiveType!! to true)
            )
            for ((name, spec) in candidates) {
                try {
                    val m = c.getMethod(name, spec.first)
                    list.add(m to spec.second)
                } catch (_: Throwable) {
                }
            }
            list
        }
        for ((m, arg) in ops) {
            try {
                m.invoke(v, arg)
            } catch (_: Throwable) {
            }
        }

        neutralizeCanvasScrimPaints(v)
    }

    internal fun isConversationListName(clsName: String): Boolean =
        clsName.endsWith("ConversationListView") || clsName.endsWith("ConversationRecyclerView")

    internal fun isPurePurpleBackdrop(clsName: String): Boolean =
        clsName.endsWith("DynamicBgContainer") ||
            clsName.endsWith("GradientColorBackgroundView") ||
            clsName.endsWith("DynamicBackgroundGLSurfaceView") ||
            clsName.endsWith("DynamicBgGLSurfaceView") ||
            clsName.endsWith("StoryMuteView")

    internal fun hidePureBackdropView(v: View) {
        if (v.getTag(GlobalBgFeature.TAG_KEY_ORIG_ALPHA) == null) {
            v.setTag(GlobalBgFeature.TAG_KEY_ORIG_ALPHA, v.alpha)
            GlobalBgFeature.modifiedViews.add(v)
        }
        if (v.alpha != 0f) {
            v.alpha = 0f
        }
        val cls = v.javaClass.name
        if (cls.endsWith("StoryMuteView")) {
            if (v.visibility != View.GONE) v.visibility = View.GONE
            if (v.scaleX != 0f) v.scaleX = 0f
            if (v.scaleY != 0f) v.scaleY = 0f
        } else if (isPurePurpleBackdrop(cls) || v is android.view.SurfaceView) {
            if (v.visibility == View.VISIBLE) {
                v.visibility = View.INVISIBLE
            }
        }
        if (v is ViewGroup && isPurePurpleBackdrop(cls)) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                hidePureBackdropView(c)
            }
        }
    }

    internal fun attachWallpaperToSwipeBackFrosted(root: ViewGroup, isNight: Boolean, depth: Int = 0): Boolean {
        if (depth > 3) return false
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i)
            if (c is ViewGroup && c.javaClass.name.endsWith("FrostedContentView")) {
                disableFrostedContentOverlay(c)
                setSentinelBg(c, Color.TRANSPARENT)
                GlobalBgFeature.ensureBgCanvasInHost(c, isNight)
                return true
            }
            if (c is ViewGroup && attachWallpaperToSwipeBackFrosted(c, isNight, depth + 1)) {
                return true
            }
        }
        return false
    }

    internal fun clearNeutralBackgrounds(
        decor: ViewGroup,
        v: View,
        isNight: Boolean,
        dp: Float,
        depth: Int
    ) {
        if (depth > 42) return
        if (v.tag == GlobalBgFeature.TAG_BG_LAYER || v.tag == GlobalBgFeature.TAG_ME_CENTERED_HEADER || v.tag == GlobalBgFeature.TAG_HOME_FILTER_BAR || v.tag == "dx_friend_profile_overlay" || v.tag == "dx_chatroom_info_overlay" || v.tag == "dx_moments_notify_btn" || v is MonetPlusSpeedDialOverlay || v is FloatingGoogleNavBarView || v is HomeMonetBannerView || v is HomeConversationFilterBarView || v is MinusOneDrawerOverlay || v is ContactsShortcutBarView || v is ContactsMoreOverlay) return
        if (v is EditText || v is Button || v is CompoundButton) return

        val clsName = v.javaClass.name
        if (clsName.contains("MMNeat7extView") || clsName.endsWith("NeatTextView")) {
            enhanceNeatTextContrast(v, isNight)
            return
        }
        if (clsName.endsWith("AddressView")) {
            enhanceAddressViewContrast(v, isNight)
            return
        }
        if (clsName.contains("BubbleCornorLayout")) {
            return
        }

        if (clsName.endsWith("TaskBarBottomView") ||
            clsName.endsWith("StoryMuteView") ||
            isPurePurpleBackdrop(clsName)
        ) {
            hidePureBackdropView(v)
            GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_HIDDEN)
            return
        }

        if (clsName.endsWith("TestTimeForChatting") && v is ViewGroup) {
            if (v.visibility == View.VISIBLE || GlobalBgChatChromeEngine.findSwipeChild(v) != null) {
                GlobalBgFeature.navStateByDecor[decor]?.chatHostRef = WeakReference(v)
            }
            GlobalBgFeature.watchOverlayContainerOnce(decor, v)
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i)
                if (c is ViewGroup && c.javaClass.name.endsWith("SwipeBackLayout")) {
                    attachWallpaperToSwipeBackFrosted(c, isNight)
                }
            }
            if (v.visibility != View.VISIBLE) {
                return
            }
        } else if ((clsName.endsWith("VASRootLayout") || clsName.endsWith("VASFragmentContainerView")) && v is ViewGroup) {

            GlobalBgFeature.watchOverlayContainerOnce(decor, v)
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i)
                if (c is ViewGroup && c.javaClass.name.endsWith("SwipeBackLayout")) {
                    attachWallpaperToSwipeBackFrosted(c, isNight)
                }
            }
            if (v.visibility != View.VISIBLE) {
                return
            }
        } else if (v.visibility != View.VISIBLE) {

            return
        }

        if (clsName.endsWith("ChatFooter")) {
            GlobalBgFeature.navStateByDecor[decor]?.chatFooterRef = WeakReference(v)
            GlobalBgChatChromeEngine.clearChatFooterInputRow(decor, v, isNight, dp)
            return
        }

        if (clsName == "io.flutter.embedding.android.FlutterView") {
            val hostActName = GlobalBgHomeChromeEngine.unwrapActivity(v.context)?.javaClass?.simpleName.orEmpty()
            val isVerifiedBizFlutter = hostActName.contains("BizFlutter") || hostActName.contains("BrandService")
            if (isVerifiedBizFlutter) {
                setSentinelBg(v, Color.TRANSPARENT)
                applyFlutterWallpaperKey(v, isNight)
                GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_FLUTTER_VIEW)
            }
            return
        }
        if (v is android.webkit.WebView ||
            v is android.view.SurfaceView ||
            clsName.contains("LiteApp", ignoreCase = true) ||
            clsName.contains("WebView", ignoreCase = true) ||
            clsName.endsWith("KindaPlatformLayout")
        ) {
            return
        }

        if (clsName.endsWith("EdgeToEdgeWrapperLayout") || clsName.endsWith("DrawStatusBarFrameLayout")) {
            clearEdgeToEdgeSystemBars(v)
            setSentinelBg(v, Color.TRANSPARENT)
            GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_EDGE_TO_EDGE)
        }

        if (clsName.endsWith("FirstScreenFrameLayout")) {
            setSentinelBg(v, Color.TRANSPARENT)
            GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_TRANSPARENT)
            if (v is ViewGroup) {
                GlobalBgFeature.watchOverlayContainerOnce(decor, v)
            }
        }

        if (clsName.endsWith("TaskBarContainer")) {
            if (v is ViewGroup) {
                GlobalBgFeature.watchOverlayContainerOnce(decor, v)
            }
            GlobalBgHomeChromeEngine.styleTaskBarContainer(decor, v, isNight, dp)
            return
        }

        if (clsName.endsWith("AppBrandDesktopContainerView") && v is ViewGroup) {
            GlobalBgHomeChromeEngine.styleAppBrandDesktopContainer(decor, v, isNight, dp)
            return
        }

        if (clsName.endsWith("FrostedContentView")) {
            disableFrostedContentOverlay(v)
            setSentinelBg(v, Color.TRANSPARENT)
            GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_TRANSPARENT)

            if (v is ViewGroup) {
                var swipeParent: ViewGroup? = null
                var anc = v.parent
                var hops = 0
                while (anc is ViewGroup && hops < 3) {
                    if (anc.javaClass.name.endsWith("SwipeBackLayout")) {
                        swipeParent = anc
                        break
                    }
                    anc = anc.parent
                    hops++
                }
                if (swipeParent != null) {
                    val grandParent = swipeParent.parent as? ViewGroup
                    val gpName = grandParent?.javaClass?.name.orEmpty()
                    val isChatSlideHost = gpName.endsWith("TestTimeForChatting")
                    val isVasSlideHost = gpName.endsWith("VASFragmentContainerView") || gpName.endsWith("VASRootLayout")
                    if (isChatSlideHost || isVasSlideHost) {
                        GlobalBgFeature.ensureBgCanvasInHost(v, isNight)
                        if (grandParent != null && isVasSlideHost) {
                            GlobalBgFeature.watchOverlayContainerOnce(decor, grandParent)
                        }
                    }
                }
            }
        }

        if (clsName.endsWith("MMWeUIBounceView") || clsName.endsWith("WeUIBounceViewV2")) {
            clearBounceViewColors(v)
            setSentinelBg(v, Color.TRANSPARENT)
            GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_TRANSPARENT)
        }

        if (clsName.endsWith("LauncherUIBottomTabView") && v is ViewGroup) {
            hidePureBackdropView(v)
            GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_HIDDEN)
            GlobalBgHomeChromeEngine.installOrSyncFloatingNavBar(decor, v, isNight, dp)
            return
        }

        if (clsName.contains("ActionBarContainer") ||
            clsName.contains("ImproveActionBar") ||
            clsName.endsWith("SnsActionBar")
        ) {
            if (clsName.contains("ActionBarContainer") && v is ViewGroup && GlobalBgHomeChromeEngine.isHomeTopActionBar(v)) {

                GlobalBgFeature.navStateByDecor.computeIfAbsent(decor) { FloatingNavState() }.actionBarContainerRef = WeakReference(v)
                GlobalBgHomeChromeEngine.relocateHomeTopPlusButton(decor, v, isTaskBar = false)
                hidePureBackdropView(v)
                if (v.visibility == View.VISIBLE) v.visibility = View.INVISIBLE
                GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_HIDDEN)
                return
            }
            val isMomentsBar = (clsName.contains("ImproveActionBar") || clsName.endsWith("SnsActionBar") ||
                com.example.dx.feature.sns.MomentsCardEngine.isMomentsActivityName(
                    GlobalBgHomeChromeEngine.unwrapActivity(v.context)?.javaClass?.name
                )) && com.example.dx.feature.sns.MomentsCardEngine.isEnabled()
            if (isMomentsBar) {
                setSentinelBg(v, Color.TRANSPARENT)
                if (clsName.contains("ActionBarContainer")) {
                    setActionBarPrimaryBg(v, Color.TRANSPARENT)
                }
                GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                com.example.dx.feature.sns.MomentsCardEngine.styleMomentsActionBar(v, isNight, dp)
                return
            }
            val darkCard = GlobalBgWallpaperStore.isDarkCardTheme()
            val scheme = if (darkCard) GlobalBgWallpaperStore.resolveMonetScheme(v.context) else null

            if (GlobalBgFeature.cachedChatCapsuleChrome && scheme != null && !GlobalBgFeature.isV2SlotDisabled("chat_top_capsule") && clsName.contains("ActionBarContainer") && GlobalBgChatChromeEngine.isChatActionBar(v)) {
                setSentinelBg(v, Color.TRANSPARENT)
                setActionBarPrimaryBg(v, Color.TRANSPARENT)
                GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                if (v is ViewGroup) {
                    GlobalBgChatChromeEngine.styleChatCapsuleActionBar(decor, v, scheme, isNight, dp)
                }
                return
            }
            val barTint = GlobalBgWallpaperStore.barTintFor(isNight, darkCard, scheme)
            setSentinelBg(v, barTint)
            if (clsName.contains("ActionBarContainer")) {
                setActionBarPrimaryBg(v, barTint)
            }
            GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_FROSTED_CHROME)
            if (v is ViewGroup) {
                clearBarInnerTree(decor, v, isNight, dp, depth = 0, iconTintColor = scheme?.onSurface)
            }
            return
        }

        if (clsName.endsWith("AlphabetScrollBar") || clsName.endsWith("VerticalScrollBar")) {
            styleAlphabetScrollBar(v, GlobalBgWallpaperStore.currentMonetIfSolid(v.context), isNight)
            return
        }

        if (clsName.endsWith("ImproveInteractionLayout")) {
            styleMomentsCommentContainer(v, isNight, dp)
            return
        }

        if (v is ViewGroup && isMomentsActionPopup(v, dp)) {
            styleMomentsActionPopup(decor, v, isNight)
            return
        }

        if (GlobalBgFeature.isScrollableListViewGroup(v)) {
            val vg = v as ViewGroup
            setSentinelBg(vg, Color.TRANSPARENT)
            val isConvList = isConversationListName(clsName)
            if (isConvList || clsName.endsWith("GradientBackgroundRecyclerView")) {
                neutralizeCanvasScrimPaints(vg)
            }
            if (vg is ListView) {
                vg.cacheColorHint = Color.TRANSPARENT

                val div = vg.divider
                if (div != null && div !is TransparentSentinelDrawable &&
                    (isConvList || (vg.dividerHeight > (2 * dp).toInt() && isNeutralDrawable(div, allowComplex = true)))
                ) {
                    if (vg.getTag(GlobalBgFeature.TAG_KEY_ORIG_DIVIDER) == null) {
                        vg.setTag(GlobalBgFeature.TAG_KEY_ORIG_DIVIDER, div)
                        GlobalBgFeature.modifiedViews.add(vg)
                    }
                    vg.divider = TransparentSentinelDrawable(Color.TRANSPARENT)
                }
            }
            GlobalBgFeature.registerListForDecor(decor, vg)
            clearVisibleListChildren(vg, isNight, dp)
            return
        }

        if (v is TextView) {
            if (v.text.isNullOrEmpty() && v.width > (100 * dp).toInt() && isNeutralDrawable(v.background, allowComplex = true)) {
                setSentinelBg(v, Color.TRANSPARENT)
            } else {
                enhanceTextContrast(v, isNight)
            }
            return
        }

        if (clsName.endsWith("NoMeasuredTextView")) {
            enhanceNoMeasuredTextContrast(v, isNight)
            return
        }

        if (v is ViewGroup) {

            if (isRedPacketOrTransferCardContainer(v, dp)) {
                handleRedPacketOrTransferCardSubtree(v, dp)
                return
            }
            val bg = v.background
            val minWidthDp = if (clsName.endsWith("YogaLayout")) 110f else 180f
            val isLargeContainer = v.width == 0 || v.width >= (minWidthDp * dp).toInt()
            if (bg != null &&
                bg !is TransparentSentinelDrawable &&
                bg !is FrostedCommentDrawable &&
                bg !is GlobalBgBackdropDrawable &&
                bg !is ChatCapsulePillDrawable &&
            bg !is ChatFooterBtnCircleDrawable &&
                bg !is MaterialListCardDrawable &&
                bg !is ConversationGlassCardDrawable
            ) {
                if (isLargeContainer && isNeutralDrawable(bg, allowComplex = depth >= 1)) {
                    setSentinelBg(v, Color.TRANSPARENT)

                    if (clsName.contains("ProfileDispatchTouchEventLayout") ||
                        clsName.contains("TouchableLayout") ||
                        clsName.endsWith("MainUIView") ||
                        v.height > (400 * dp).toInt()
                    ) {
                        GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                    }
                }
            }
            val isPager = clsName.contains("ViewPager")
            val pagerLeft = if (isPager) v.scrollX else 0
            val pagerRight = if (isPager) v.scrollX + v.width else 0
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (isPager && v.width > 0 && (c.right <= pagerLeft || c.left >= pagerRight)) {
                    continue
                }
                clearNeutralBackgrounds(decor, c, isNight, dp, depth + 1)
            }
        } else if (v !is ImageView) {

            if (v.height > (8 * dp).toInt() && v.width > (160 * dp).toInt()) {
                if (isNeutralDrawable(v.background, allowComplex = true)) {
                    setSentinelBg(v, Color.TRANSPARENT)
                    GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                }
            }
        }
    }

    internal fun clearBarInnerTree(
        decor: ViewGroup,
        v: View,
        isNight: Boolean,
        dp: Float,
        depth: Int,
        iconTintColor: Int? = null
    ) {
        if (depth > 10) return
        if (v is EditText || v is Button) return
        if (v is ImageView) {
            val clsName = v.javaClass.name
            val isAvatarLike = clsName.contains("Avatar", ignoreCase = true) ||
                v.outlineProvider === circularAvatarOutline ||
                v.getTag(GlobalBgFeature.TAG_KEY_AVATAR_MASK) != null
            val maxIconPx = (64 * dp).toInt()
            val withinIconBounds = (v.width == 0 || v.width <= maxIconPx) && (v.height == 0 || v.height <= maxIconPx)
            val isActionIcon = !isAvatarLike && withinIconBounds && (
                clsName.endsWith("WeImageView") ||
                    clsName.endsWith("WeImageButton") ||
                    clsName.endsWith("AppCompatImageView") ||
                    clsName.endsWith("AppCompatImageButton") ||
                    clsName.contains("OverflowMenuButton", ignoreCase = true) ||
                    v is android.widget.ImageButton ||
                    (v.drawable != null && (v.width in 1..maxIconPx && v.height in 1..maxIconPx))
                )
            if (isActionIcon) {
                if (iconTintColor != null) {
                    v.setTag(GlobalBgFeature.TAG_KEY_ICON_TINTED, true)
                    GlobalBgFeature.modifiedViews.add(v)
                    tintIconView(v, iconTintColor)
                } else if (v.getTag(GlobalBgFeature.TAG_KEY_ICON_TINTED) == true) {
                    v.clearColorFilter()
                    v.setTag(GlobalBgFeature.TAG_KEY_ICON_TINTED, null)
                }
            }
            return
        }
        if (v is TextView) {
            if (!isBadgeOrPillText(v, dp)) {
                enhanceTextContrast(v, isNight)
            }

            if (iconTintColor != null && v.javaClass.name.contains("ActionMenuItemView", ignoreCase = true)) {
                try {
                    v.compoundDrawablesRelative.forEach { d ->
                        d?.mutate()?.setColorFilter(iconTintColor, PorterDuff.Mode.SRC_IN)
                    }
                    v.compoundDrawables.forEach { d ->
                        d?.mutate()?.setColorFilter(iconTintColor, PorterDuff.Mode.SRC_IN)
                    }
                } catch (_: Throwable) {
                }
            }
            return
        }
        if (v is ViewGroup) {
            if (depth > 0 && v.background !is ChatCapsulePillDrawable && isNeutralDrawable(v.background, allowComplex = true)) {
                setSentinelBg(v, Color.TRANSPARENT)
                GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_TRANSPARENT)
            }
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                clearBarInnerTree(decor, c, isNight, dp, depth + 1, iconTintColor)
            }
        } else if (v.height > (4 * dp).toInt() && v.width > (120 * dp).toInt() && isNeutralDrawable(v.background, allowComplex = true)) {
            setSentinelBg(v, Color.TRANSPARENT)
            GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_TRANSPARENT)
        }
    }

    private fun styleAlphabetScrollBar(v: View, scheme: MaterialMonetScheme?, isNight: Boolean) {
        val targetColor = scheme?.onSurfaceVariant ?: if (isNight) 0xFFB8BAC0.toInt() else 0xFF374151.toInt()
        try {
            @Suppress("UNCHECKED_CAST")
            val saved = (v.getTag(GlobalBgFeature.TAG_KEY_ALPHA_PAINTS) as? MutableList<Pair<Field, Paint>>)
                ?: ArrayList<Pair<Field, Paint>>()
            var changed = false
            var cur: Class<*>? = v.javaClass
            while (cur != null && cur.name.startsWith("com.tencent.mm.")) {
                for (f in cur.declaredFields) {
                    if (!Modifier.isStatic(f.modifiers) && f.type == Paint::class.java) {
                        f.isAccessible = true
                        val p = f.get(v) as? Paint ?: continue
                        if (p is ColorLockedPaint) {
                            if (p.lockedColor != targetColor) {
                                p.updateLockedColor(targetColor)
                                changed = true
                            }
                        } else {
                            if (saved.none { it.first == f }) {
                                saved.add(f to p)
                            }
                            f.set(v, ColorLockedPaint(p, targetColor))
                            changed = true
                        }
                    }
                }
                cur = cur.superclass
            }
            if (saved.isNotEmpty() && v.getTag(GlobalBgFeature.TAG_KEY_ALPHA_PAINTS) == null) {
                v.setTag(GlobalBgFeature.TAG_KEY_ALPHA_PAINTS, saved)
                GlobalBgFeature.modifiedViews.add(v)
            }
            if (changed) v.invalidate()
        } catch (_: Throwable) {
        }
    }

    private fun isInHomeLauncherNotChat(v: View): Boolean {
        val actName = GlobalBgHomeChromeEngine.unwrapActivity(v.context)?.javaClass?.simpleName ?: return false
        if (actName != "LauncherUI") return false
        var p = v.parent
        while (p is View) {
            val n = p.javaClass.name
            if (n.endsWith("TestTimeForChatting") || n.endsWith("VASRootLayout") || n.endsWith("VASFragmentContainerView")) {
                return false
            }
            p = p.parent
        }
        return true
    }

    internal fun hasChildImageView(v: View, depth: Int = 0): Boolean {
        if (depth > 4) return false
        if (v is ImageView && v.visibility == View.VISIBLE && v.width >= 20) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (hasChildImageView(c, depth + 1)) return true
            }
        }
        return false
    }

    internal fun hasNonEmptyTextView(v: View, depth: Int = 0): Boolean {
        if (depth > 12) return false
        if (v is TextView && v.visibility == View.VISIBLE && !v.text.isNullOrBlank()) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (hasNonEmptyTextView(c, depth + 1)) return true
            }
        }
        return false
    }

    internal fun hasVisibleChattingContainer(v: View, depth: Int = 0): Boolean {
        if (depth > 14) return false
        val name = v.javaClass.name
        if ((name.endsWith("TestTimeForChatting") || name.contains("ChattingUI")) &&
            v.visibility == View.VISIBLE && v.isShown && v.width > 0 && v.alpha > 0.01f
        ) {
            return true
        }
        if (name.endsWith("VASFragmentContainerView") && v is ViewGroup &&
            v.visibility == View.VISIBLE && v.isShown && v.childCount > 0
        ) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (c.visibility == View.VISIBLE && c.width > 0 && c.alpha > 0.01f) {
                    return true
                }
            }
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (hasVisibleChattingContainer(c, depth + 1)) return true
            }
        }
        return false
    }

    internal fun isStrictlyOnHomeTab0(decor: ViewGroup, state: FloatingNavState): Boolean {
        if (state.selectedTab != 0) return false
        val nativeTab = state.nativeTabRef.get() ?: return false
        if (nativeTab.visibility != View.VISIBLE || !nativeTab.isShown || nativeTab.translationY > 4f) return false
        val banner = state.bannerRef.get() ?: return false
        if (banner.visibility != View.VISIBLE || !banner.isShown) return false
        if (isEmbeddedChatOpen(banner.parent as? ViewGroup)) return false
        if (hasVisibleChattingContainer(decor)) return false
        val act = GlobalBgHomeChromeEngine.resolveActivityForDecor(decor)
        if (act != null && MonetPlusSpeedDialOverlay.isShowing(act)) return false
        return true
    }

    internal fun isEmbeddedChatOpen(host: ViewGroup?): Boolean {
        if (host == null) return false
        for (i in 0 until host.childCount) {
            val c = host.getChildAt(i) ?: continue
            if (c.javaClass.name.endsWith("TestTimeForChatting") && c.visibility == View.VISIBLE) {
                return true
            }
        }
        return false
    }

    private data class CachedListMeta(
        val actName: String,
        val isHomeLauncherNotChat: Boolean,
        val isMallIndexList: Boolean,
        val isMomentsTimeline: Boolean
    )

    private fun resolveListMeta(listVg: ViewGroup): CachedListMeta {
        (listVg.getTag(GlobalBgFeature.TAG_KEY_LIST_META) as? CachedListMeta)?.let { return it }
        val actName = GlobalBgHomeChromeEngine.unwrapActivity(listVg.context)?.javaClass?.simpleName.orEmpty()
        val isHome = actName == "LauncherUI" && isInHomeLauncherNotChat(listVg)
        val meta = CachedListMeta(
            actName = actName,
            isHomeLauncherNotChat = isHome,
            isMallIndexList = actName.contains("MallIndex"),
            isMomentsTimeline = com.example.dx.feature.sns.MomentsCardEngine.isMomentsActivityName(actName)
        )
        listVg.setTag(GlobalBgFeature.TAG_KEY_LIST_META, meta)
        return meta
    }

    private fun computeFastRowFingerprint(
        row: View,
        themeSig: Int,
        extraSlot: Int = 0
    ): Int {
        var h = themeSig
        h = h * 31 + extraSlot
        h = h * 31 + row.width
        h = h * 31 + row.height
        h = h * 31 + System.identityHashCode(row.background)
        if (row is ViewGroup) {
            val cc = row.childCount
            h = h * 31 + cc
            val isFullInspectHeader = (row is LinearLayout &&
                row.findViewWithTag<View>(GlobalBgFeature.TAG_CONTACTS_SHORTCUT_BAR) != null) ||
                row.findViewWithTag<View>(GlobalBgFeature.TAG_ME_CENTERED_HEADER) != null ||
                row.getTag(GlobalBgFeature.TAG_KEY_ME_CENTERED_ORIG) != null
            val lim = if (isFullInspectHeader) cc else min(cc, 4)
            for (i in 0 until lim) {
                val c = row.getChildAt(i) ?: continue
                h = h * 31 + c.visibility
                if (isFullInspectHeader) h = h * 31 + c.height
                h = h * 31 + System.identityHashCode(c)
                h = h * 31 + System.identityHashCode(c.background)
                when (c) {
                    is TextView -> h = h * 31 + System.identityHashCode(c.text)
                    is ImageView -> h = h * 31 + System.identityHashCode(c.drawable)
                    is ViewGroup -> if (c.childCount > 0) {
                        val gc = c.getChildAt(0)
                        if (gc != null) {
                            h = h * 31 + gc.visibility
                            h = h * 31 + System.identityHashCode(gc.background)
                            when (gc) {
                                is TextView -> h = h * 31 + System.identityHashCode(gc.text)
                                is ImageView -> h = h * 31 + System.identityHashCode(gc.drawable)
                                else -> h = h * 31 + gc.visibility
                            }
                        }
                    }
                }
            }
        }
        return h
    }

    internal fun clearVisibleListChildren(
        listVg: ViewGroup,
        isNight: Boolean,
        dp: Float,
        preloadedScheme: MaterialMonetScheme? = null
    ) {
        if (listVg.background !is TransparentSentinelDrawable) {
            setSentinelBg(listVg, Color.TRANSPARENT)
        }
        val listName = listVg.javaClass.name
        val isConvList = isConversationListName(listName)
        val scheme = preloadedScheme ?: GlobalBgWallpaperStore.currentMonetIfSolid(listVg.context)
        val meta = resolveListMeta(listVg)
        val isHomeLauncherList = meta.isHomeLauncherNotChat && listVg.width > (280 * dp).toInt()
        val isHomeTabList = scheme != null && !isConvList && isHomeLauncherList
        val isContactsList = isHomeTabList && listName.endsWith("WxRecyclerView")
        val isDiscoverOrMeList = isHomeTabList && (listVg is ListView || listName.endsWith("PullDownListView"))

        if (isHomeLauncherList) {
            val screenH = listVg.resources.displayMetrics.heightPixels
            val bannerH = (GlobalBgFeature.computeEffectiveBannerHeightPx(screenH, dp, GlobalBgFeature.lastConfig) + GlobalBgFeature.computeBannerOffsetYPx(dp, GlobalBgFeature.lastConfig)).coerceAtLeast((84f * dp).toInt())
            val dec = listVg.rootView as? ViewGroup
            val navSt = dec?.let { GlobalBgFeature.navStateByDecor[it] }
            val bannerVis = navSt?.bannerRef?.get()?.visibility == View.VISIBLE &&
                (navSt.nativeTabRef.get()?.translationY ?: 0f) <= 4f
            if (isConvList) {
                navSt?.convListRef = WeakReference(listVg)
                GlobalBgHomeChromeEngine.ensureConversationAdapterFilterHooked(listVg)
                GlobalBgHomeChromeEngine.ensureConversationScrollTrackerAttached(listVg)
                val filterReservePx = if (GlobalBgHomeChromeEngine.isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)) {
                    HomeConversationFilterBarView.computeTotalReserveHeightPx(dp, GlobalBgFeature.cachedUiScaleFactor)
                } else 0
                val effectiveTopClearance = bannerH + filterReservePx
                GlobalBgHomeChromeEngine.applyConversationBannerTopMargin(listVg, effectiveTopClearance, dp)
                val dynamicClipBottom = if (dec != null && navSt != null && filterReservePx > 0) {
                    GlobalBgHomeChromeEngine.syncHomeFilterBarScrollState(dec, listVg, navSt, dp, updateClip = false)
                        .dynamicClearanceBottomPx
                } else {
                    effectiveTopClearance
                }
                GlobalBgHomeChromeEngine.applyConversationBannerClip(listVg, dynamicClipBottom, bannerVis)
                val nowMs = SystemClock.uptimeMillis()
                if (nowMs - GlobalBgFeature.lastPcBannerCaptureMs >= 3000L) {
                    GlobalBgFeature.lastPcBannerCaptureMs = nowMs
                    GlobalBgHomeChromeEngine.capturePcBannerIconFromConvList(listVg, dp)
                }
            } else if (listName.endsWith("WxRecyclerView") ||
                ((listVg is ListView || listName.endsWith("PullDownListView")) && !GlobalBgHomeChromeEngine.isMeTabPullDownList(listVg, dp))
            ) {
                val nativeBarPx = (88f * dp).toInt()
                val extraTop = (bannerH - nativeBarPx).coerceAtLeast(0)
                val origPad = (listVg.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
                    listVg.paddingLeft, listVg.paddingTop, listVg.paddingRight, listVg.paddingBottom
                ).also {
                    listVg.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
                    GlobalBgFeature.modifiedViews.add(listVg)
                }
                val wantTop = origPad[1] + extraTop
                if (listVg.paddingTop != wantTop || !listVg.clipToPadding) {
                    listVg.clipToPadding = true
                    listVg.setPadding(origPad[0], wantTop, origPad[2], origPad[3])
                }
            }
        }

        val isMallIndexList = meta.isMallIndexList
        val isMomentsTimeline = meta.isMomentsTimeline
        if (isMomentsTimeline) {
            com.example.dx.feature.sns.MomentsCardEngine.configureMomentsListContainer(listVg, dp)
        }

        val hideMeStatus = GlobalBgFeature.lastConfig?.isMeItemHidden(DxConfig.PURIFY_ME_STATUS) == true
        val themeSig = ((if (isNight) 1 else 0) shl 24) xor
            ((scheme?.cardSurface ?: 0) and 0xFFFFFF) xor
            (GlobalBgFeature.cachedCardOpacityPct shl 16) xor
            (GlobalBgFeature.cachedDotLineStrokeLevel shl 12) xor
            (GlobalBgFeature.cachedChatCardMarginXPct shl 8) xor
            (GlobalBgFeature.cachedChatCardGapYPct shl 4) xor
            (GlobalBgFeature.cachedChatCardRadiusMode shl 1) xor
            (GlobalBgFeature.cachedGlobalCardRadiusDp shl 20) xor
            (GlobalBgFeature.cachedGlobalAvatarRadiusPct shl 25) xor
            (GlobalBgFeature.cachedChatCapsuleOpacityPct shl 17) xor
            (((GlobalBgFeature.cachedUiScaleFactor * 100f).toInt()) shl 7) xor
            (if (GlobalBgFeature.cachedChatCapsuleChrome) 2 else 0) xor
            (if (GlobalBgFeature.cachedChatChromePeek) 4 else 0) xor
            (if (GlobalBgFeature.cachedRedPacketTransparent) 8 else 0) xor
            (if (GlobalBgFeature.cachedAppMsgFrosted) 1024 else 0) xor
            (if (GlobalBgFeature.cachedHomeFilterEnabled) 2048 else 0) xor
            (GlobalBgFeature.cachedHomeFilterTab.hashCode() shl 11) xor
            (if (GlobalBgFeature.cachedMeAvatarCentered) 16 else 0) xor
            (if (hideMeStatus) 32 else 0) xor
            (if (GlobalBgFeature.cachedHideContactsTab) 64 else 0) xor
            (if (GlobalBgFeature.cachedHideDiscoverTab) 128 else 0) xor
            (if (GlobalBgFeature.cachedHideMeTab) 256 else 0) xor
            (if (GlobalBgFeature.cachedDiscoverDirectMoments) 512 else 0) xor
            (if (GlobalBgFeature.cachedPinnedStarEnabled) 1 else 0)
        val privacyActive = PrivacyBlurEngine.isActive()
        val privacyEligible = privacyActive && (isConvList || isContactsList || listName.contains("WxRecyclerView") || listName.contains("Address") || listName.contains("Chatting") || listName.contains("ImproveRecyclerView") || listName.contains("Sns"))
        val firstVisPos = (listVg as? ListView)?.firstVisiblePosition ?: 0

        if (isDiscoverOrMeList) {
            val isMeTabNow = GlobalBgHomeChromeEngine.isMeTabPullDownList(listVg, dp)
            TabPurifyEngine.applyToTabList(
                listVg = listVg,
                isMeTab = isMeTabNow,
                config = GlobalBgFeature.lastConfig,
                dp = dp
            )
            if (isMeTabNow) {
                GlobalBgHomeChromeEngine.unwrapActivity(listVg.context)?.let { act ->
                    MePersonalHubEngine.syncMeTabList(listVg, act, GlobalBgFeature.lastConfig, scheme)
                }
            }
        }

        val convHeaderCount = if (isConvList && listVg is ListView) listVg.headerViewsCount else 0
        for (i in 0 until listVg.childCount) {
            val child = listVg.getChildAt(i) ?: continue
            if (child is MePersonalHubView || child.tag == MePersonalHubView.VIEW_TAG) {
                continue
            }
            val convSlot = firstVisPos + i
            val isConvListHeader = isConvList && convHeaderCount > 0 && convSlot < convHeaderCount
            if (isConvList && GlobalBgHomeChromeEngine.isMultiDeviceBannerRow(child, dp)) {

                if (scheme != null) {
                    GlobalBgHomeChromeEngine.applyMaterialListCard(
                        child, scheme, isNight, dp,
                        extraLeftPct = 0.032f, extraRightPct = 0.032f,
                        padYDp = 3f, radiusDp = GlobalBgFeature.cachedGlobalCardRadiusDp.toFloat(),
                        tintChevronColor = scheme.onSurfaceVariant
                    )
                } else {
                    clearRowSubtree(child, isNight, dp, depth = 0)
                }
                child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, null)
            } else if (isConvList && GlobalBgHomeChromeEngine.isFoldedPinnedChatsBannerRow(child, dp)) {

                if (child.background is ConversationGlassCardDrawable) {
                    child.minimumHeight = 0
                }
                if (scheme != null) {
                    GlobalBgHomeChromeEngine.applyMaterialListCard(
                        child, scheme, isNight, dp,
                        extraLeftPct = 0.032f, extraRightPct = 0.032f,
                        padYDp = 3f, radiusDp = GlobalBgFeature.cachedGlobalCardRadiusDp.toFloat(),
                        tintChevronColor = scheme.onSurfaceVariant
                    )
                } else {
                    clearRowSubtree(child, isNight, dp, depth = 0)
                }
                child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, null)
            } else if (isConvList && GlobalBgHomeChromeEngine.styleNestedMultiDeviceBannerIfPresent(child, scheme, isNight, dp)) {

                child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, null)
            } else if (isConvListHeader) {

                if (child.background is ConversationGlassCardDrawable) {
                    child.background = null
                    child.minimumHeight = 0
                    child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, null)
                }
                if (child is ViewGroup && child.javaClass.name.contains("TaskBar")) {
                    GlobalBgHomeChromeEngine.enforceTaskBarFakeActionBarHidden(child.rootView as? ViewGroup, child)
                } else if (child.height > 0) {
                    clearRowSubtree(child, isNight, dp, depth = 0)
                }
            } else if (isConvList && (child.javaClass.name.endsWith("ConversationFolderItemView") ||
                    child.background is ConversationGlassCardDrawable ||
                    child.getTag(GlobalBgFeature.TAG_KEY_FILTER_COLLAPSED) == true ||
                    (hasNonEmptyTextView(child) && hasChildImageView(child) &&
                        child.height in (46 * dp).toInt()..(155 * dp).toInt()))
            ) {
                val slot = convSlot
                val filterCollapsed = GlobalBgHomeChromeEngine.applyHomeConversationFilterToRow(listVg, child, slot, dp)
                if (filterCollapsed) {
                    child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, null)
                    continue
                }
                val rowSig = computeFastRowFingerprint(child, themeSig, slot)
                val bgCard = child.background as? ConversationGlassCardDrawable
                val cardMissingOrStale = bgCard == null || (scheme != null && bgCard.isDarkCardMode() != GlobalBgWallpaperStore.isDarkCardTheme())
                if (cardMissingOrStale || child.getTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG) != rowSig) {
                    GlobalBgHomeChromeEngine.styleConversationCardRow(child, isNight, dp, GlobalBgFeature.convLocBuf, scheme)
                    child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, computeFastRowFingerprint(child, themeSig, slot))
                }
            } else if (isContactsList && scheme != null) {
                val hasLeakedShortcutChild = child is LinearLayout &&
                    child.findViewWithTag<View>(GlobalBgFeature.TAG_CONTACTS_SHORTCUT_BAR) != null &&
                    GlobalBgHomeChromeEngine.hasVisibleNativeShortcutChild(child)
                val hasNestedDoubleCard = child.background is MaterialListCardDrawable &&
                    (child as? ViewGroup)?.let { vg ->
                        (0 until vg.childCount).any { vg.getChildAt(it)?.background is MaterialListCardDrawable }
                    } == true
                val rowSig = computeFastRowFingerprint(child, themeSig, i)
                if (hasLeakedShortcutChild || hasNestedDoubleCard || child.getTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG) != rowSig) {
                    GlobalBgHomeChromeEngine.styleContactsM3Row(child, scheme, isNight, dp)
                    child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, computeFastRowFingerprint(child, themeSig, i))
                }
            } else if (isDiscoverOrMeList && scheme != null) {
                if (TabPurifyEngine.isRowCollapsed(child)) {
                    GlobalBgHomeChromeEngine.restoreMaterialCardIfNeeded(child)
                    child.background = null
                    child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, null)
                    continue
                }
                val rowSig = computeFastRowFingerprint(child, themeSig, i)
                if (child.getTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG) != rowSig) {
                    GlobalBgHomeChromeEngine.styleDiscoverMeM3Row(child, scheme, isNight, dp)
                    child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, computeFastRowFingerprint(child, themeSig, i))
                }
            } else if (isMallIndexList) {
                val rowSig = computeFastRowFingerprint(child, themeSig, i)
                if (child.getTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG) != rowSig) {
                    styleMallIndexListRow(child, dp)
                    child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, computeFastRowFingerprint(child, themeSig, i))
                }
            } else if (isMomentsTimeline &&
                com.example.dx.feature.sns.SnsNoAdFeature.collapseAdTimelineViewIfNeeded(child)
            ) {

            } else if (isMomentsTimeline &&
                com.example.dx.feature.sns.MomentsCardEngine.styleMomentsListChild(child, isNight, dp, scheme)
            ) {

            } else {
                val rowSig = computeFastRowFingerprint(child, themeSig, i)
                if (child.getTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG) != rowSig) {
                    GlobalBgHomeChromeEngine.restoreMaterialCardIfNeeded(child)
                    clearRowSubtree(child, isNight, dp, depth = 0)
                    child.setTag(GlobalBgFeature.TAG_KEY_ROW_STYLE_SIG, computeFastRowFingerprint(child, themeSig, i))
                }
            }
            if (privacyEligible) {
                PrivacyBlurEngine.applyToRowIfActive(child, dp)
            }
        }
    }

    internal fun styleMallIndexListRow(child: View, dp: Float) {

        GlobalBgHomeChromeEngine.restoreMaterialCardIfNeeded(child)
        if (child is ViewGroup && child.childCount >= 2) {
            val topGap = child.getChildAt(0)
            if (topGap != null && topGap.javaClass == View::class.java &&
                topGap.height in 1..(14 * dp).toInt() &&
                isNeutralDrawable(topGap.background, allowComplex = true)
            ) {
                setSentinelBg(topGap, Color.TRANSPARENT)
            }
        }
    }

    private fun applyCircularBlurredAvatar(iv: ImageView, haloColor: Int) {
        applyUnifiedAvatarClip(iv)
        if (iv.getTag(GlobalBgFeature.TAG_KEY_AVATAR_SCALE) == true || kotlin.math.abs(iv.scaleX - 1f) > 0.005f || kotlin.math.abs(iv.scaleY - 1f) > 0.005f) {
            iv.scaleX = 1f
            iv.scaleY = 1f
            iv.setTag(GlobalBgFeature.TAG_KEY_AVATAR_SCALE, null)
        }
        val isCircular = GlobalBgFeature.cachedGlobalAvatarRadiusPct >= 45
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val fg = iv.foreground
            if (isCircular) {
                if (fg is AvatarInnerEdgeFeatherDrawable) {
                    if (fg.updateColor(haloColor)) iv.invalidate()
                } else {
                    iv.foreground = AvatarInnerEdgeFeatherDrawable(haloColor)
                }
            } else if (fg is AvatarInnerEdgeFeatherDrawable) {
                iv.foreground = null
            }
        }

        val holder = iv.parent as? ViewGroup
        if (holder != null && holder is RelativeLayout) {
            if (holder.clipChildren) holder.clipChildren = false
            val bg = holder.background
            if (bg is AvatarOuterEdgeBlurDrawable) {
                if (bg.updateColor(haloColor)) holder.invalidate()
                if (!isCircular) holder.invalidate()
            } else if (isCircular) {
                if (holder.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG) == null) {
                    holder.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, bg ?: NullBgSentinel)
                    GlobalBgFeature.modifiedViews.add(holder)
                }
                holder.background = AvatarOuterEdgeBlurDrawable(iv, haloColor)
            }
        }
    }

    internal fun clearConversationCardInner(
        v: View,
        isNight: Boolean,
        dp: Float,
        depth: Int,
        tintChevronColor: Int? = null,
        avatarHaloColor: Int? = null,
        clipRightAvatar: Boolean = false,
        rowRoot: View? = null
    ) {
        if (depth > 12 || v.visibility != View.VISIBLE) return
        if (v is EditText || v is Button || v is CompoundButton) return
        val clsName = v.javaClass.name
        if (v is ImageView) {

            if (avatarHaloColor != null && !clsName.endsWith("WeImageView") &&
                v.width in (30 * dp).toInt()..(64 * dp).toInt() &&
                kotlin.math.abs(v.width - v.height) <= (6 * dp).toInt()
            ) {
                applyCircularBlurredAvatar(v, avatarHaloColor)
                return
            }

            if (clipRightAvatar && !clsName.endsWith("WeImageView") && !clsName.endsWith("MMImageView") &&
                v.drawable != null &&
                v.width in (24 * dp).toInt()..(48 * dp).toInt() &&
                kotlin.math.abs(v.width - v.height) <= (5 * dp).toInt()
            ) {
                val rootW = rowRoot?.width ?: v.resources.displayMetrics.widthPixels
                var relLeft = v.left
                var curP = v.parent
                var hops = 0
                while (curP is View && curP !== rowRoot && hops++ < 8) {
                    relLeft += curP.left
                    curP = curP.parent
                }
                if (rootW <= 0 || relLeft >= rootW / 3) {
                    applyUnifiedAvatarClip(v)
                    return
                }
            }

            if (tintChevronColor != null && clsName.endsWith("WeImageView") &&
                v.width in 1..(22 * dp).toInt() && v.height in 1..(34 * dp).toInt()
            ) {
                v.setTag(GlobalBgFeature.TAG_KEY_ICON_TINTED, true)
                GlobalBgFeature.modifiedViews.add(v)
                v.setColorFilter(tintChevronColor, PorterDuff.Mode.SRC_IN)
            }
            return
        }
        if (v is TextView) {
            if (!isBadgeOrPillText(v, dp)) {
                enhanceTextContrast(v, isNight)
            }
            return
        }
        if (clsName.endsWith("NoMeasuredTextView")) {
            enhanceNoMeasuredTextContrast(v, isNight)
            return
        }
        if (clsName.endsWith("AddressView")) {
            enhanceAddressViewContrast(v, isNight)
            return
        }
        if (clsName.contains("MMNeat7extView") || clsName.endsWith("NeatTextView")) {
            enhanceNeatTextContrast(v, isNight)
            return
        }
        if (v is ViewGroup) {
            val bg = v.background
            if (bg != null && bg !is TransparentSentinelDrawable && bg !is FrostedCommentDrawable && bg !is ConversationGlassCardDrawable && bg !is MaterialListCardDrawable && bg !is MaterialTonalCircleDrawable && bg !is AvatarOuterEdgeBlurDrawable) {
                if (isNeutralDrawable(bg, allowComplex = true)) {
                    setSentinelBg(v, Color.TRANSPARENT)
                }
            }
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                clearConversationCardInner(c, isNight, dp, depth + 1, tintChevronColor, avatarHaloColor, clipRightAvatar, rowRoot)
            }
        } else {

            if (v.width > (120 * dp).toInt() && v.background !is TransparentSentinelDrawable) {
                setSentinelBg(v, Color.TRANSPARENT)
            }
        }
    }

    internal fun resolveCachedResEntryName(v: View): String {
        val id = v.id
        if (id == View.NO_ID || id == 0) return ""
        return GlobalBgFeature.resEntryNameCache.computeIfAbsent(id) { resId ->
            try {
                v.resources?.getResourceEntryName(resId)?.lowercase(java.util.Locale.US).orEmpty()
            } catch (_: Throwable) {
                ""
            }
        }
    }

    private fun isWarmPayCardColor(color: Int): Boolean {
        val a = Color.alpha(color)
        if (a < 120) return false
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)

        return r >= 165 && r > b + 45 && r >= g
    }

    private fun hasWarmPayCardDrawable(bg: Drawable?, depth: Int = 0): Boolean {
        if (bg == null || depth > 3) return false
        if (bg is TransparentSentinelDrawable || bg is FrostedCommentDrawable ||
            bg is ConversationGlassCardDrawable || bg is MaterialListCardDrawable
        ) return false
        if (bg is ColorDrawable) return isWarmPayCardColor(bg.color)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && bg is ColorStateListDrawable) {
            return isWarmPayCardColor(bg.colorStateList.defaultColor)
        }
        if (bg is ShapeDrawable) return isWarmPayCardColor(bg.paint.color)
        if (bg is GradientDrawable) {
            val c = extractGradientColor(bg)
            return c != null && isWarmPayCardColor(c)
        }
        if (bg is DrawableWrapper) return hasWarmPayCardDrawable(bg.drawable, depth + 1)
        if (bg is StateListDrawable) {
            val cur = try { bg.current } catch (_: Throwable) { null }
            if (cur != null && cur !== bg) return hasWarmPayCardDrawable(cur, depth + 1)
        }
        if (bg is LayerDrawable) {
            for (i in 0 until min(bg.numberOfLayers, 3)) {
                val d = bg.getDrawable(i)
                if (d != null && d !== bg && hasWarmPayCardDrawable(d, depth + 1)) return true
            }
        }
        return false
    }

    private fun containsChatAvatarView(v: View, depth: Int = 0): Boolean {
        if (depth > 3) return false
        if (v is ImageView && v.javaClass.name.contains("Avatar", ignoreCase = true)) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (containsChatAvatarView(c, depth + 1)) return true
            }
        }
        return false
    }

    private fun containsRedPacketOrTransferText(v: View, depth: Int = 0): Boolean {
        var textNodeCount = 0
        var matchedExactCardLabel = false
        var matchedStatusKeyword = false

        fun scan(node: View, d: Int) {
            if (matchedExactCardLabel || d > 5 || node.visibility != View.VISIBLE) return
            val txt: String? = when {
                node is TextView -> node.text?.toString()
                node.javaClass.name.endsWith("NoMeasuredTextView") ||
                    node.javaClass.name.contains("MMNeat7extView") ||
                    node.javaClass.name.endsWith("NeatTextView") -> {
                    try {
                        node.javaClass.getMethod("getText").invoke(node)?.toString()
                    } catch (_: Throwable) {
                        null
                    }
                }
                else -> null
            }
            if (!txt.isNullOrBlank()) {
                textNodeCount++
                val t = txt.trim()
                if (t.length <= 32) {
                    if (t == "转账" || t == "微信转账" || t == "微信红包" ||
                        t == "企业微信红包" || t == "专属红包" || t == "拜年红包" ||
                        t == "AA收款" || t == "群收款" || t == "微信群收款" ||
                        t == "已被接收" || t == "已被领取" || t == "已收款" ||
                        t == "已领取" || t == "待收款" || t == "已退还" ||
                        t == "已过期" || t == "点击领取" || t == "查看红包" ||
                        t == "对方已收款" || t == "你已收款" || t == "已存入零钱" ||
                        t.equals("WeChat Red Packet", ignoreCase = true) ||
                        t.equals("WeChat Transfer", ignoreCase = true)
                    ) {
                        matchedExactCardLabel = true
                        return
                    }
                    if (t.contains("已被接收") || t.contains("已被领取") ||
                        t.contains("已收款") || t.contains("已领取") ||
                        t.contains("待收款") || t.contains("已退还") ||
                        t.contains("已过期") || t.contains("微信红包") ||
                        t.contains("AA收款") || t.contains("群收款")
                    ) {
                        matchedStatusKeyword = true
                    }
                }
            }
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    scan(c, d + 1)
                }
            }
        }
        scan(v, depth)
        return matchedExactCardLabel || (matchedStatusKeyword && textNodeCount >= 2)
    }

    private fun isRedPacketOrTransferCardContainer(v: View, dp: Float): Boolean {
        if (v !is ViewGroup || GlobalBgFeature.isScrollableListViewGroup(v)) return false
        val clsLower = v.javaClass.name.lowercase(java.util.Locale.US)
        if (clsLower.endsWith("conversationfolderitemview") || clsLower.contains("chatfooter")) return false
        val screenW = v.resources.displayMetrics.widthPixels
        if (v.width > 0 && screenW > 0 && v.width >= (screenW * 0.88f).toInt()) return false
        if (containsChatAvatarView(v, 0)) return false

        val resName = resolveCachedResEntryName(v)
        val nameSignal = (clsLower.contains("remittance") || clsLower.contains("lucky_money") ||
            clsLower.contains("luckymoney") || clsLower.contains("c2c") ||
            clsLower.contains("hb_") || clsLower.contains("red_packet") ||
            clsLower.contains("redpacket") || clsLower.contains("transfer")) ||
            (resName.isNotEmpty() && (
                resName.contains("remittance") || resName.contains("lucky_money") ||
                    resName.contains("c2c") || resName.contains("hb_") ||
                    resName.contains("transfer") || resName.contains("wallet") ||
                    resName.contains("aa_") || resName.contains("pay") ||
                    resName.contains("red_packet") || resName.contains("redpacket")
                ))
        if (nameSignal && (v.background != null || containsRedPacketOrTransferText(v, 0))) {
            return true
        }
        if (hasWarmPayCardDrawable(v.background)) {
            return true
        }
        val cardSized = (v.width == 0 || v.width in (100f * dp).toInt()..(360f * dp).toInt()) &&
            (v.height == 0 || v.height in (44f * dp).toInt()..(230f * dp).toInt())
        if (cardSized && v.background != null && containsRedPacketOrTransferText(v, 0)) {
            return true
        }
        return false
    }

    private fun handleRedPacketOrTransferCardSubtree(card: View, dp: Float) {
        fun restoreStrippedBackgrounds(node: View, depth: Int) {
            if (depth > 3) return
            val curBg = node.background
            if (curBg is TransparentSentinelDrawable || curBg is FrostedCommentDrawable) {
                val savedOrig = node.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG)
                if (savedOrig is Drawable &&
                    savedOrig !is TransparentSentinelDrawable &&
                    savedOrig !is FrostedCommentDrawable
                ) {
                    node.background = savedOrig
                    node.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, null)
                }
            }
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    restoreStrippedBackgrounds(c, depth + 1)
                }
            }
        }
        restoreStrippedBackgrounds(card, 0)

        val wantTransparent = GlobalBgFeature.cachedRedPacketTransparent || (GlobalBgFeature.lastConfig?.isRedPacketTransparentEnabled() == true)
        if (!wantTransparent) {
            if (card.getTag(GlobalBgFeature.TAG_KEY_GLOBAL_RP_ALPHA) == true) {
                if (card.alpha != 1f) card.alpha = 1f
                card.setTag(GlobalBgFeature.TAG_KEY_GLOBAL_RP_ALPHA, null)
            } else if (card.getTag(GlobalBgFeature.TAG_KEY_BUBBLE_RP_ALPHA) != true && card.alpha < 0.99f) {
                card.alpha = 1f
            }
            return
        }

        val alreadyBubbleManaged = card.getTag(GlobalBgFeature.TAG_KEY_BUBBLE_RP_ALPHA) == true ||
            (card.parent as? View)?.getTag(GlobalBgFeature.TAG_KEY_BUBBLE_RP_ALPHA) == true
        if (!alreadyBubbleManaged) {
            if (kotlin.math.abs(card.alpha - GlobalBgFeature.RED_PACKET_TRANSPARENT_ALPHA) > 0.01f) {
                card.alpha = GlobalBgFeature.RED_PACKET_TRANSPARENT_ALPHA
            }
            if (card.getTag(GlobalBgFeature.TAG_KEY_GLOBAL_RP_ALPHA) != true) {
                card.setTag(GlobalBgFeature.TAG_KEY_GLOBAL_RP_ALPHA, true)
                GlobalBgFeature.modifiedViews.add(card)
            }
        }
    }

    private fun isAppMsgBusinessCardContainer(v: View, dp: Float): Boolean {
        if (v !is ViewGroup || GlobalBgFeature.isScrollableListViewGroup(v)) return false
        val clsLower = v.javaClass.name.lowercase(java.util.Locale.US)
        if (clsLower.endsWith("conversationfolderitemview") || clsLower.contains("chatfooter")) return false
        val screenW = v.resources.displayMetrics.widthPixels
        if (v.width > 0 && screenW > 0 && v.width >= (screenW * 0.86f).toInt()) return false
        if (containsChatAvatarView(v, 0)) return false
        if (isRedPacketOrTransferCardContainer(v, dp)) return false

        val resName = resolveCachedResEntryName(v)
        val cardSized = (v.width == 0 || v.width in (140f * dp).toInt()..(330f * dp).toInt()) &&
            (v.height == 0 || v.height in (60f * dp).toInt()..(320f * dp).toInt())
        if (!cardSized) return false

        val byName = resName.contains("appmsg") ||
            resName.contains("chatting_click_area") ||
            resName.contains("record_") ||
            resName.contains("card_") ||
            clsLower.contains("appmsg") ||
            clsLower.contains("sharecard") ||
            clsLower.contains("recordcard")
        if (byName && v.background != null && hasNonEmptyTextView(v, depth = 0)) {
            return true
        }

        if (v.background != null && isNeutralDrawable(v.background, allowComplex = true)) {
            var matchedCardText = false
            fun scan(node: View, d: Int) {
                if (matchedCardText || d > 4 || node.visibility != View.VISIBLE) return
                val t = GlobalBgHomeChromeEngine.readTextFromAnyView(node).orEmpty()
                if (t.isNotEmpty() && (
                    t.contains("聊天记录") ||
                    t == "个人名片" ||
                    t == "公众号名片" ||
                    t == "企业微信名片" ||
                    t.equals("Chat History", ignoreCase = true) ||
                    t.equals("Contact Card", ignoreCase = true)
                )) {
                    matchedCardText = true
                    return
                }
                if (node is ViewGroup) {
                    for (i in 0 until node.childCount) {
                        scan(node.getChildAt(i) ?: continue, d + 1)
                    }
                }
            }
            scan(v, 0)
            if (matchedCardText) return true
        }
        return false
    }

    private fun styleFrostedAppMsgCard(card: ViewGroup, isNight: Boolean, dp: Float) {
        val scheme = GlobalBgWallpaperStore.currentMonetIfSolid(card.context)
        val baseSurface = scheme?.cardSurface ?: if (isNight) 0xFF1A1E26.toInt() else 0xFFFFFFFF.toInt()
        val fillAlpha = if (isNight) 0xB8 else 0xCC
        val fillCol = (fillAlpha shl 24) or (baseSurface and 0x00FFFFFF)
        val strokeBase = scheme?.outlineVariant ?: if (isNight) 0xFF334155.toInt() else 0xFFD5DCE6.toInt()
        val strokeCol = ((if (isNight) 0x88 else 0xB0) shl 24) or (strokeBase and 0x00FFFFFF)
        val cur = card.background
        if (cur is ChatCapsulePillDrawable) {
            if (cur.updateColors(fillCol, strokeCol, 0.95f)) card.invalidate()
        } else {
            if (card.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG) == null) {
                card.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, cur ?: NullBgSentinel)
                GlobalBgFeature.modifiedViews.add(card)
            }
            card.background = ChatCapsulePillDrawable(
                fillColor = fillCol,
                strokeColor = strokeCol,
                dp = dp,
                cornerRadiusDp = GlobalBgFeature.cachedGlobalCardRadiusDp.toFloat().coerceIn(8f, 20f)
            )
        }

        fun walkText(node: View, d: Int) {
            if (d > 6) return
            when {
                node is TextView -> if (!isBadgeOrPillText(node, dp)) enhanceTextContrast(node, isNight)
                node.javaClass.name.endsWith("NoMeasuredTextView") -> enhanceNoMeasuredTextContrast(node, isNight)
                node.javaClass.name.contains("MMNeat7extView") || node.javaClass.name.endsWith("NeatTextView") ->
                    enhanceNeatTextContrast(node, isNight)
                node is ViewGroup -> {
                    if (node !== card && isNeutralDrawable(node.background, allowComplex = true)) {
                        setSentinelBg(node, Color.TRANSPARENT)
                    }
                    for (i in 0 until node.childCount) {
                        walkText(node.getChildAt(i) ?: continue, d + 1)
                    }
                }
            }
        }
        walkText(card, 0)
    }

    internal fun clearRowSubtree(v: View, isNight: Boolean, dp: Float, depth: Int) {
        if (depth > 14) return
        if (v.tag == GlobalBgFeature.TAG_ME_CENTERED_HEADER) return

        if (isRedPacketOrTransferCardContainer(v, dp)) {
            handleRedPacketOrTransferCardSubtree(v, dp)
            return
        }

        if (GlobalBgFeature.cachedAppMsgFrosted && v is ViewGroup && isAppMsgBusinessCardContainer(v, dp)) {
            styleFrostedAppMsgCard(v, isNight, dp)
            return
        }
        if (v is ImageView) {

            if (isMomentsDotsButton(v, dp)) {
                styleMomentsDotsButton(v, isNight, dp)
                return
            }

            val ivCls = v.javaClass.name
            if (ivCls.contains("Avatar", ignoreCase = true) ||
                (!ivCls.endsWith("WeImageView") && v.drawable != null &&
                    v.width in (34 * dp).toInt()..(52 * dp).toInt() &&
                    kotlin.math.abs(v.width - v.height) <= (4 * dp).toInt() &&
                    (v.parent?.javaClass?.name?.contains("MaskLayout") == true ||
                        v.parent?.javaClass?.name?.contains("Avatar") == true))
            ) {
                applyUnifiedAvatarClip(v)
                return
            }

            if (v.drawable == null && v.width >= (260 * dp).toInt() && v.height >= (40 * dp).toInt()) {
                if (isNeutralDrawable(v.background, allowComplex = true)) {
                    setSentinelBg(v, Color.TRANSPARENT)
                }
            }
            return
        }
        if (v is EditText || v is Button || v is CompoundButton) return

        val clsName = v.javaClass.name
        if (clsName.contains("MMNeat7extView") || clsName.endsWith("NeatTextView")) {
            enhanceNeatTextContrast(v, isNight)
            return
        }
        if (clsName.endsWith("AddressView")) {
            enhanceAddressViewContrast(v, isNight)
            return
        }
        if (clsName.contains("ChatFooter") || clsName.contains("BubbleCornorLayout")) {
            return
        }

        if (clsName.endsWith("ConversationFolderItemView")) {
            GlobalBgHomeChromeEngine.styleConversationCardRow(v, isNight, dp, IntArray(2))
            return
        }

        if (clsName.endsWith("TaskBarBottomView") ||
            clsName.endsWith("StoryMuteView") ||
            clsName.endsWith("DynamicBgContainer") ||
            clsName.endsWith("GradientColorBackgroundView")
        ) {
            hidePureBackdropView(v)
            return
        }

        if (clsName.endsWith("TaskBarContainer")) {
            (v.rootView as? ViewGroup)?.let { rootDecor ->
                GlobalBgHomeChromeEngine.styleTaskBarContainer(rootDecor, v, isNight, dp)
            }
            return
        }

        if (clsName.endsWith("ImproveInteractionLayout")) {
            styleMomentsCommentContainer(v, isNight, dp)
            return
        }

        if (clsName.endsWith("RoundedCornerFrameLayout") && v.width > (160 * dp).toInt()) {
            applyFrostedCommentBox(v, isNight, dp)
            return
        }

        if (v is TextView) {
            if (v.text.isNullOrEmpty()) {
                if (v.width > (100 * dp).toInt() && isNeutralDrawable(v.background, allowComplex = true)) {
                    setSentinelBg(v, Color.TRANSPARENT)
                }
                return
            }
            if (!isBadgeOrPillText(v, dp)) {
                enhanceTextContrast(v, isNight)
            }
            return
        }

        if (clsName.endsWith("NoMeasuredTextView")) {
            enhanceNoMeasuredTextContrast(v, isNight)
            return
        }

        if (v is ViewGroup) {
            val bg = v.background
            if (bg != null && bg !is TransparentSentinelDrawable && bg !is FrostedCommentDrawable && bg !is ConversationGlassCardDrawable && bg !is MaterialListCardDrawable && bg !is MaterialTonalCircleDrawable) {
                val wideEnough = v.width == 0 || v.width >= (140 * dp).toInt()
                if (wideEnough && isNeutralDrawable(bg, allowComplex = depth <= 6)) {
                    setSentinelBg(v, Color.TRANSPARENT)
                }
            }
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                clearRowSubtree(c, isNight, dp, depth + 1)
            }
        } else {

            if (v.height > (4 * dp).toInt() && v.width > (120 * dp).toInt() && isNeutralDrawable(v.background, allowComplex = true)) {
                setSentinelBg(v, Color.TRANSPARENT)
            }
        }
    }

    private fun styleMomentsCommentContainer(v: View, isNight: Boolean, dp: Float) {
        val cardCommentsOwned = com.example.dx.feature.sns.MomentsCardEngine.isEnabled()
        setSentinelBg(v, Color.TRANSPARENT)
        val textColor = if (isNight) 0xFFF2F4F8.toInt() else Color.BLACK
        fun walk(node: View, d: Int) {
            if (d > 8) return

            if (cardCommentsOwned && com.example.dx.feature.sns.MomentsCommentBeautifier.isOwnedCommentView(node)) {
                return
            }
            if (node is TextView) {
                if (cardCommentsOwned && com.example.dx.feature.sns.MomentsCommentBeautifier.isFormattedCommentTextView(node)) {
                    return
                }
                if (node.text.isNullOrEmpty()) {
                    if (isNeutralDrawable(node.background, allowComplex = true)) {
                        setSentinelBg(node, Color.TRANSPARENT)
                    }
                    return
                }
                recolorTextAndSpans(node, textColor, recolorAllSpans = true)
                return
            }
            if (node is ImageView) {
                if (node.width <= (24 * dp).toInt() && node.height <= (24 * dp).toInt()) {
                    tintIconView(node, textColor)
                }
                return
            }
            if (node is ViewGroup) {
                if (node !== v && node.background != null && node.background !is TransparentSentinelDrawable) {
                    setSentinelBg(node, Color.TRANSPARENT)
                }
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    walk(c, d + 1)
                }
            } else {

                if (node.height <= (2 * dp).toInt() && node.width > (80 * dp).toInt()) {
                    setSentinelBg(node, if (isNight) 0x33FFFFFF else 0x26000000)
                } else if (isNeutralDrawable(node.background, allowComplex = true)) {
                    setSentinelBg(node, Color.TRANSPARENT)
                }
            }
        }
        walk(v, 0)
    }

    private fun isMomentsDotsButton(v: ImageView, dp: Float): Boolean {
        if (!v.isClickable) return false
        val w = v.width
        val h = v.height
        if (w !in (18 * dp).toInt()..(48 * dp).toInt()) return false
        if (h !in (12 * dp).toInt()..(32 * dp).toInt()) return false
        val parent = v.parent as? ViewGroup ?: return false
        if (parent.childCount !in 2..4) return false

        for (i in 0 until parent.childCount) {
            val sib = parent.getChildAt(i)
            if (sib !== v && sib is ViewGroup) {
                for (j in 0 until sib.childCount) {
                    if (sib.getChildAt(j)?.javaClass?.name?.endsWith("ImproveTextView") == true) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun styleMomentsDotsButton(v: ImageView, isNight: Boolean, dp: Float) {
        setSentinelBg(v, Color.TRANSPARENT)
        val cur = v.drawable
        if (cur !is MomentsTwoDotsDrawable) {
            if (v.getTag(GlobalBgFeature.TAG_KEY_ORIG_DRAWABLE) == null) {
                v.setTag(GlobalBgFeature.TAG_KEY_ORIG_DRAWABLE, cur ?: NullBgSentinel)
                GlobalBgFeature.modifiedViews.add(v)
            }
            v.setImageDrawable(MomentsTwoDotsDrawable(if (isNight) Color.WHITE else Color.BLACK, dp))
        }
    }

    private fun isMomentsActionPopup(vg: ViewGroup, dp: Float): Boolean {
        if (vg.javaClass.name != "android.widget.LinearLayout") return false
        val w = vg.width
        val h = vg.height
        if (w !in (100 * dp).toInt()..(260 * dp).toInt()) return false
        if (h !in (24 * dp).toInt()..(56 * dp).toInt()) return false
        var hasLikeOrComment = false
        for (i in 0 until vg.childCount) {
            val child = vg.getChildAt(i) as? ViewGroup ?: continue
            for (j in 0 until child.childCount) {
                val tv = child.getChildAt(j) as? TextView ?: continue
                val t = tv.text?.toString()?.trim()
                if (t == "赞" || t == "取消" || t == "评论" || t == "Like" || t == "Cancel" || t == "Comment") {
                    hasLikeOrComment = true
                    break
                }
            }
            if (hasLikeOrComment) break
        }
        return hasLikeOrComment
    }

    private fun styleMomentsActionPopup(decor: ViewGroup, menuVg: ViewGroup, isNight: Boolean) {
        if (com.example.dx.feature.sns.MomentsCardEngine.onActionPopupVisible(menuVg)) {
            return
        }
        val fgColor = if (isNight) Color.WHITE else Color.BLACK
        setSentinelBg(menuVg, Color.TRANSPARENT)
        GlobalBgFeature.registerBarForDecor(decor, menuVg, GlobalBgFeature.BAR_KIND_TRANSPARENT)
        (menuVg.parent as? View)?.let { p ->
            if (p.width <= menuVg.width + 20 && p.height <= menuVg.height + 20) {
                setSentinelBg(p, Color.TRANSPARENT)
                GlobalBgFeature.registerBarForDecor(decor, p, GlobalBgFeature.BAR_KIND_TRANSPARENT)
            }
        }
        fun walk(node: View, d: Int) {
            if (d > 4) return
            when (node) {
                is TextView -> recolorTextAndSpans(node, fgColor, recolorAllSpans = true)
                is ImageView -> {
                    if (node.width <= 8) {

                        setSentinelBg(node, if (isNight) 0x44FFFFFF else 0x38000000)
                    } else {
                        tintIconView(node, fgColor)
                    }
                }
                is ViewGroup -> {
                    if (node !== menuVg) {
                        setSentinelBg(node, Color.TRANSPARENT)
                    }
                    for (i in 0 until node.childCount) {
                        val c = node.getChildAt(i) ?: continue
                        walk(c, d + 1)
                    }
                }
            }
        }
        walk(menuVg, 0)
    }

    internal fun tintIconView(iv: ImageView, color: Int) {
        try {
            if (iv.javaClass.name.endsWith("WeImageView")) {
                val m = weImageSetIconColor
                    ?: iv.javaClass.getMethod("setIconColor", Int::class.javaPrimitiveType).also { weImageSetIconColor = it }
                m.invoke(iv, color)
            }
        } catch (_: Throwable) {
        }
        iv.setColorFilter(color, PorterDuff.Mode.SRC_IN)
    }

    private fun recolorTextAndSpans(tv: TextView, targetColor: Int, recolorAllSpans: Boolean) {
        val curColor = tv.currentTextColor
        if (curColor != targetColor) {
            saveOriginalTextColorOnce(tv, curColor)
            tv.setTextColor(targetColor)
        }
        val text = tv.text
        if (text is Spannable && text.isNotEmpty()) {
            val spans = text.getSpans(0, text.length, CharacterStyle::class.java)
            var mutated = false
            for (span in spans) {
                if (span is ForegroundColorSpan) {
                    if (recolorAllSpans || isWeChatLinkBlue(span.foregroundColor)) {
                        val s = text.getSpanStart(span)
                        val e = text.getSpanEnd(span)
                        val f = text.getSpanFlags(span)
                        text.removeSpan(span)
                        text.setSpan(ForegroundColorSpan(targetColor), s, e, f)
                        mutated = true
                    }
                } else if (recolorSpanFields(span, targetColor, recolorAllSpans)) {
                    mutated = true
                }
            }
            if (mutated) {
                tv.invalidate()
            }
        }
    }

    internal fun applyFrostedCommentBox(v: View, isNight: Boolean, dp: Float) {
        val targetColor = if (isNight) 0x56000000 else 0x62FFFFFF
        val cur = v.background
        if (cur is FrostedCommentDrawable) return
        if (v.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG) == null) {
            v.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, cur ?: NullBgSentinel)
            GlobalBgFeature.modifiedViews.add(v)
        }
        v.background = FrostedCommentDrawable(targetColor, 8f * dp)
    }

    internal fun isNeutralDrawable(bg: Drawable?, allowComplex: Boolean): Boolean {
        if (bg == null ||
            bg is TransparentSentinelDrawable ||
            bg is GlobalBgBackdropDrawable ||
            bg is FrostedCommentDrawable ||
            bg is ConversationGlassCardDrawable ||
            bg is MaterialListCardDrawable ||
            bg is MaterialTonalCircleDrawable ||
            bg is AvatarOuterEdgeBlurDrawable ||
            bg is ChatCapsulePillDrawable ||
            bg is ChatFooterBtnCircleDrawable ||
            bg is com.example.dx.feature.bubbleTheme.NinePatchCodec.DxBubbleNinePatchDrawable
        ) return false

        if (bg is ColorDrawable) {
            return isNeutralColor(bg.color)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && bg is ColorStateListDrawable) {
            return isNeutralColor(bg.colorStateList.defaultColor)
        }

        if (bg is ShapeDrawable) {
            return isNeutralColor(bg.paint.color)
        }

        if (bg is GradientDrawable) {
            val c = extractGradientColor(bg)
            if (c != null) return isNeutralColor(c)
            return allowComplex
        }

        if (bg is DrawableWrapper) {
            val inner = bg.drawable
            if (inner != null) return isNeutralDrawable(inner, allowComplex)
        }

        if (bg is StateListDrawable) {
            val cur: Drawable? = try { bg.current } catch (_: Throwable) { null }
            if (cur != null && cur !== bg) {
                return isNeutralDrawable(cur, allowComplex)
            }
            return allowComplex
        }

        if (bg is LayerDrawable) {
            if (bg.numberOfLayers > 0) {
                val base = bg.getDrawable(0)
                if (base != null && base !== bg) {
                    return isNeutralDrawable(base, allowComplex)
                }
            }
            return allowComplex
        }

        if (bg is NinePatchDrawable) {
            return allowComplex
        }

        val bgName = bg.javaClass.name
        if (bgName == "com.tencent.kinda.framework.widget.base.MMKViewBackgroundBorderDrawable" ||
            bgName == "com.tencent.kinda.framework.widget.base.MMKButton\$BackgroundColorDrawable"
        ) {
            return false
        }

        return false
    }

    private fun isNeutralKindaBorderDrawable(bg: Drawable, allowComplex: Boolean): Boolean {
        return try {
            val fColor = kindaBgColorField ?: bg.javaClass.getDeclaredField("backgroundColor").apply {
                isAccessible = true
            }.also { kindaBgColorField = it }
            val c = fColor.getInt(bg)
            if (Color.alpha(c) >= 20) {
                isNeutralColor(c)
            } else {
                val fInset = kindaInsetDrawableField ?: bg.javaClass.getDeclaredField("insetDrawable").apply {
                    isAccessible = true
                }.also { kindaInsetDrawableField = it }
                val inset = fInset.get(bg) as? Drawable
                inset != null && isNeutralDrawable(inset, allowComplex)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun isNeutralKindaBtnDrawable(bg: Drawable): Boolean {
        return try {
            val fColor = kindaBtnColorField ?: bg.javaClass.getDeclaredField("color").apply {
                isAccessible = true
            }.also { kindaBtnColorField = it }
            isNeutralColor(fColor.getInt(bg))
        } catch (_: Throwable) {
            false
        }
    }

    internal fun extractGradientColor(gd: GradientDrawable): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            gd.color?.let { return it.defaultColor }
            gd.colors?.firstOrNull()?.let { return it }
        }
        return null
    }

    internal fun isNeutralColor(color: Int): Boolean {
        val a = Color.alpha(color)
        if (a < 20) return false
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val chroma = max(r, max(g, b)) - min(r, min(g, b))
        return chroma <= 26
    }

    private fun isWeChatLinkBlue(color: Int): Boolean {
        val a = Color.alpha(color)
        if (a < 160) return false
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)

        return b > r + 12 && b >= g + 4 && r < 165
    }

    internal fun isBadgeOrPillText(tv: TextView, dp: Float): Boolean {
        val bg = tv.background ?: return false
        val txt = tv.text?.toString()?.trim().orEmpty()
        if (txt == "全文" || txt == "收起" || txt == "Full Text" || txt == "Collapse") return false
        if (txt.contains("状态") || txt.contains("朋友") || txt.startsWith("+")) return false
        if (txt.all { it.isDigit() || it == '+' } && txt.length <= 4) return true
        if (bg is StateListDrawable) {
            val cur: Drawable? = try { bg.current } catch (_: Throwable) { null }
            if (cur is ColorDrawable && Color.alpha(cur.color) < 20) return false
        }
        if (tv.width in 1..(110 * dp).toInt() && !isNeutralDrawable(bg, allowComplex = false)) return true
        return false
    }

    internal fun enhanceTextContrast(tv: TextView, isNight: Boolean) {
        DxFontManager.applyToTextView(tv)
        val curColor = tv.currentTextColor
        val scheme = GlobalBgWallpaperStore.currentMonetIfSolid(tv.context)
        val targetNameColor = scheme?.primary ?: if (isNight) 0xFF93C5FD.toInt() else 0xFF0A1428.toInt()
        val clsName = tv.javaClass.name

        val text = tv.text
        if (text is Spannable && text.isNotEmpty()) {
            val spans = text.getSpans(0, text.length, CharacterStyle::class.java)
            var spanMutated = false
            for (span in spans) {
                if (span is ForegroundColorSpan) {
                    if (isWeChatLinkBlue(span.foregroundColor)) {
                        val s = text.getSpanStart(span)
                        val e = text.getSpanEnd(span)
                        val f = text.getSpanFlags(span)
                        text.removeSpan(span)
                        text.setSpan(ForegroundColorSpan(targetNameColor), s, e, f)
                        spanMutated = true
                    }
                } else if (recolorSpanFields(span, targetNameColor, recolorAll = false)) {
                    spanMutated = true
                }
            }
            if (spanMutated) {
                tv.invalidate()
            }
        }

        val savedOrig = tv.getTag(GlobalBgFeature.TAG_KEY_ORIG_TEXT) as? Int
        val baseColor = savedOrig ?: curColor
        val baseAlpha = Color.alpha(baseColor)
        val br = Color.red(baseColor)
        val bg = Color.green(baseColor)
        val bb = Color.blue(baseColor)
        val baseLum = (br * 299 + bg * 587 + bb * 114) / 1000
        val baseChroma = max(br, max(bg, bb)) - min(br, min(bg, bb))

        val r = Color.red(curColor)
        val g = Color.green(curColor)
        val b = Color.blue(curColor)
        val lum = (r * 299 + g * 587 + b * 114) / 1000
        val chroma = max(r, max(g, b)) - min(r, min(g, b))

        val primaryTextColor = scheme?.onSurface ?: if (isNight) Color.WHITE else 0xFF0A0F1A.toInt()
        val secondaryTextColor = scheme?.onSurfaceVariant ?: if (isNight) 0xFF90939C.toInt() else 0xFF1E2430.toInt()

        val curAlpha = Color.alpha(curColor)
        val dp = tv.resources.displayMetrics.density
        val isBadge = isBadgeOrPillText(tv, dp)

        if (!isNight) {
            if (scheme != null) {
                if (isWeChatLinkBlue(baseColor)) {
                    saveOriginalTextColorOnce(tv, curColor)
                    if (curColor != targetNameColor) tv.setTextColor(targetNameColor)
                } else if (!isBadge && (baseChroma <= 32 || chroma <= 32)) {

                    val isSecondary = (baseAlpha in 40..199) || (curAlpha in 40..199) ||
                        (baseLum in 95..205 && baseAlpha >= 200)
                    val want = if (isSecondary) secondaryTextColor else primaryTextColor
                    saveOriginalTextColorOnce(tv, curColor)
                    if (curColor != want) tv.setTextColor(want)
                }
                return
            }

            if (savedOrig != null && chroma <= 26 && lum >= 135) {
                tv.setTextColor(savedOrig)
                return
            }
            if (isWeChatLinkBlue(curColor)) {
                saveOriginalTextColorOnce(tv, curColor)
                tv.setTextColor(targetNameColor)
                if (clsName.endsWith("AsyncTextView")) {
                    tv.setTypeface(tv.typeface, Typeface.BOLD)
                }
            } else if (!isBadge && chroma <= 28 && lum >= 205) {
                saveOriginalTextColorOnce(tv, curColor)
                tv.setTextColor(0xFF0A0F1A.toInt())
            } else if (chroma <= 24 && lum in 105..204) {
                saveOriginalTextColorOnce(tv, curColor)
                tv.setTextColor(0xFF1E2430.toInt())
            }
        } else {
            if (isWeChatLinkBlue(baseColor)) {
                saveOriginalTextColorOnce(tv, curColor)
                if (curColor != targetNameColor) tv.setTextColor(targetNameColor)
            } else if (!isBadge && (baseChroma <= 32 || chroma <= 32)) {

                val isSecondary = (baseAlpha in 40..199) || (curAlpha in 40..199) ||
                    (baseLum in 95..205 && lum in 95..205)
                val isDarkOrHidden = lum < 105 || baseLum < 105
                if (isSecondary && curColor != secondaryTextColor) {
                    saveOriginalTextColorOnce(tv, curColor)
                    tv.setTextColor(secondaryTextColor)
                } else if (isDarkOrHidden && curColor != primaryTextColor) {
                    saveOriginalTextColorOnce(tv, curColor)
                    tv.setTextColor(primaryTextColor)
                }
            }
        }
    }

    private fun recolorSpanFields(span: Any, targetColor: Int, recolorAll: Boolean): Boolean {
        val cls = span.javaClass
        val name = cls.name
        if (!name.startsWith("com.tencent.mm.")) return false
        val intFields = spanIntFieldsCache.computeIfAbsent(cls) { c ->
            val found = ArrayList<Field>()
            var cur: Class<*>? = c
            while (cur != null && cur != Any::class.java) {
                for (f in cur.declaredFields) {
                    if (!Modifier.isStatic(f.modifiers) && f.type == Int::class.javaPrimitiveType) {
                        f.isAccessible = true
                        found.add(f)
                    }
                }
                cur = cur.superclass
            }
            found
        }
        var changed = false
        for (f in intFields) {
            try {
                val v = f.getInt(span)
                val shouldUpdate = if (recolorAll) {

                    Color.alpha(v) >= 180 && (isWeChatLinkBlue(v) || isNeutralColor(v)) && v != targetColor
                } else {
                    isWeChatLinkBlue(v)
                }
                if (shouldUpdate) {
                    f.setInt(span, targetColor)
                    changed = true
                }
            } catch (_: Throwable) {
            }
        }
        return changed
    }

    private fun enhanceNoMeasuredTextContrast(v: View, isNight: Boolean) {
        DxFontManager.applyToCustomTextView(v)
        try {
            val getColor = nmGetColor ?: v.javaClass.getMethod("getCurrentTextColor").also { nmGetColor = it }
            val setColor = nmSetColor ?: v.javaClass.getMethod("setTextColor", Int::class.javaPrimitiveType).also { nmSetColor = it }
            val getPaint = nmGetPaint ?: v.javaClass.getMethod("getPaint").also { nmGetPaint = it }

            val curColor = (getColor.invoke(v) as? Number)?.toInt() ?: return
            val r = Color.red(curColor)
            val g = Color.green(curColor)
            val b = Color.blue(curColor)
            val chroma = max(r, max(g, b)) - min(r, min(g, b))
            val lum = (r * 299 + g * 587 + b * 114) / 1000

            val savedOrig = v.getTag(GlobalBgFeature.TAG_KEY_ORIG_TEXT) as? Int
            val baseColor = savedOrig ?: curColor
            val baseAlpha = Color.alpha(baseColor)
            val br = Color.red(baseColor)
            val bg = Color.green(baseColor)
            val bb = Color.blue(baseColor)
            val baseChroma = max(br, max(bg, bb)) - min(br, min(bg, bb))
            val baseLum = (br * 299 + bg * 587 + bb * 114) / 1000

            val scheme = GlobalBgWallpaperStore.currentMonetIfSolid(v.context)
            val primaryTextColor = scheme?.onSurface ?: if (isNight) Color.WHITE else 0xFF0A0F1A.toInt()
            val secondaryTextColor = scheme?.onSurfaceVariant ?: if (isNight) 0xFF90939C.toInt() else 0xFF1E2430.toInt()

            val curAlpha = Color.alpha(curColor)
            if (!isNight) {
                if (scheme != null) {
                    if (baseChroma <= 32 || chroma <= 32) {
                        val isSecondary = (baseAlpha in 40..199) || (curAlpha in 40..199) ||
                            (baseLum in 95..205 && baseAlpha >= 200)
                        val want = if (isSecondary) secondaryTextColor else primaryTextColor
                        saveOriginalTextColorOnce(v, curColor)
                        if (curColor != want) setColor.invoke(v, want)
                    }
                    return
                }
                if (savedOrig != null && chroma <= 26 && lum >= 135) {
                    setColor.invoke(v, savedOrig)
                    return
                }
                if (chroma <= 28 && lum >= 205) {
                    saveOriginalTextColorOnce(v, curColor)
                    setColor.invoke(v, 0xFF0A0F1A.toInt())
                } else if (chroma <= 24 && lum in 95..204) {
                    saveOriginalTextColorOnce(v, curColor)
                    setColor.invoke(v, 0xFF1E2430.toInt())
                } else if (chroma <= 24 && lum < 95 && curColor != 0xFF0A0F1A.toInt()) {
                    saveOriginalTextColorOnce(v, curColor)
                    setColor.invoke(v, 0xFF0A0F1A.toInt())
                }
            } else {
                if (baseChroma <= 32 || chroma <= 32) {
                    val isSecondary = (baseAlpha in 40..199) || (curAlpha in 40..199) ||
                        (baseLum in 95..205 && lum in 95..205)
                    val isDarkOrHidden = lum < 105 || baseLum < 105
                    if (isSecondary && curColor != secondaryTextColor) {
                        saveOriginalTextColorOnce(v, curColor)
                        setColor.invoke(v, secondaryTextColor)
                    } else if (isDarkOrHidden && curColor != primaryTextColor) {
                        saveOriginalTextColorOnce(v, curColor)
                        setColor.invoke(v, primaryTextColor)
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    internal data class AddressViewReflect(
        val setNickCsl: Method?,
        val setTextColorInt: Method?,
        val paintFields: List<Field>,
        val colorIntFields: List<Field>,
        val cslFields: List<Field>
    )

    private val addressReflectCache = java.util.concurrent.ConcurrentHashMap<Class<*>, AddressViewReflect>()
    private val neatGetColorCache = java.util.concurrent.ConcurrentHashMap<Class<*>, java.util.Optional<Method>>()
    internal val neatSetColorCache = java.util.concurrent.ConcurrentHashMap<Class<*>, java.util.Optional<Method>>()

    internal fun getAddressViewReflect(cls: Class<*>): AddressViewReflect {
        return addressReflectCache.computeIfAbsent(cls) { c ->
            val setNickCsl = try {
                c.getMethod("setNickNameTextColor", android.content.res.ColorStateList::class.java)
            } catch (_: Throwable) {
                null
            }
            val setTextColorInt = try {
                c.getMethod("setTextColor", Int::class.javaPrimitiveType)
            } catch (_: Throwable) {
                null
            }
            val paints = ArrayList<Field>(4)
            val colorInts = ArrayList<Field>(4)
            val csls = ArrayList<Field>(2)
            var cur: Class<*>? = c
            while (cur != null && cur != View::class.java && cur != Any::class.java) {
                for (f in cur.declaredFields) {
                    if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                    val fn = f.name
                    when {
                        Paint::class.java.isAssignableFrom(f.type) -> {
                            f.isAccessible = true
                            paints.add(f)
                        }
                        f.type == android.content.res.ColorStateList::class.java -> {
                            f.isAccessible = true
                            csls.add(f)
                        }
                        f.type == Int::class.javaPrimitiveType &&
                            (fn.contains("Color", ignoreCase = true) || fn.contains("nickName", ignoreCase = true)) &&
                            !fn.contains("Size", ignoreCase = true) && !fn.contains("Width", ignoreCase = true) && !fn.contains("Height", ignoreCase = true) -> {
                            f.isAccessible = true
                            colorInts.add(f)
                        }
                    }
                }
                cur = cur.superclass
            }
            AddressViewReflect(setNickCsl, setTextColorInt, paints, colorInts, csls)
        }
    }

    private fun enhanceAddressViewContrast(v: View, isNight: Boolean) {
        DxFontManager.applyToCustomTextView(v)
        try {
            val ref = getAddressViewReflect(v.javaClass)
            val scheme = GlobalBgWallpaperStore.currentMonetIfSolid(v.context)
            val primaryTextColor = scheme?.onSurface ?: if (isNight) Color.WHITE else 0xFF0A0F1A.toInt()
            val secondaryTextColor = scheme?.onSurfaceVariant ?: if (isNight) 0xFF90939C.toInt() else 0xFF4B5563.toInt()

            var changed = false

            val wantCsl = android.content.res.ColorStateList.valueOf(primaryTextColor)
            if (ref.setNickCsl != null) {
                val curCsl = ref.cslFields.firstOrNull()?.let { try { it.get(v) as? android.content.res.ColorStateList } catch (_: Throwable) { null } }
                val curDefault = curCsl?.defaultColor ?: 0
                if (curDefault != primaryTextColor) {
                    if (curDefault != 0) saveOriginalTextColorOnce(v, curDefault)
                    ref.setNickCsl.invoke(v, wantCsl)
                    changed = true
                }
            } else if (ref.setTextColorInt != null) {
                ref.setTextColorInt.invoke(v, primaryTextColor)
                changed = true
            }

            for (pf in ref.paintFields) {
                val p = try { pf.get(v) as? Paint } catch (_: Throwable) { null } ?: continue
                val cur = p.color
                val r = Color.red(cur); val g = Color.green(cur); val b = Color.blue(cur)
                val chroma = max(r, max(g, b)) - min(r, min(g, b))
                if (chroma <= 40 || Color.alpha(cur) == 0) {
                    val isDesc = pf.name.contains("desc", ignoreCase = true) || pf.name.contains("sub", ignoreCase = true)
                    val want = if (isDesc) secondaryTextColor else primaryTextColor
                    if (cur != want) {
                        saveOriginalTextColorOnce(v, cur)
                        p.color = want
                        changed = true
                    }
                }
            }

            for (cf in ref.colorIntFields) {
                val cur = try { cf.getInt(v) } catch (_: Throwable) { continue }
                if (Color.alpha(cur) < 60 && cur != 0) continue
                val r = Color.red(cur); val g = Color.green(cur); val b = Color.blue(cur)
                val chroma = max(r, max(g, b)) - min(r, min(g, b))
                if (chroma <= 40) {
                    val isDesc = cf.name.contains("desc", ignoreCase = true) || cf.name.contains("sub", ignoreCase = true)
                    val want = if (isDesc) secondaryTextColor else primaryTextColor
                    if (cur != want) {
                        cf.setInt(v, want)
                        changed = true
                    }
                }
            }

            if (changed) v.invalidate()
        } catch (_: Throwable) {
        }
    }

    private fun enhanceNeatTextContrast(v: View, isNight: Boolean) {
        DxFontManager.applyToCustomTextView(v)
        try {
            val cls = v.javaClass
            val getColor = neatGetColorCache.computeIfAbsent(cls) { c ->
                java.util.Optional.ofNullable(try { c.getMethod("getCurrentTextColor") } catch (_: Throwable) { null })
            }.orElse(null) ?: return
            val setColor = neatSetColorCache.computeIfAbsent(cls) { c ->
                java.util.Optional.ofNullable(try { c.getMethod("setTextColor", Int::class.javaPrimitiveType) } catch (_: Throwable) { null })
            }.orElse(null) ?: return

            val curColor = (getColor.invoke(v) as? Number)?.toInt() ?: return
            val r = Color.red(curColor); val g = Color.green(curColor); val b = Color.blue(curColor)
            val chroma = max(r, max(g, b)) - min(r, min(g, b))
            if (chroma > 32) return
            val lum = (r * 299 + g * 587 + b * 114) / 1000

            val sysNight = GlobalBgWallpaperStore.isNightMode(v.context)
            val scheme = GlobalBgWallpaperStore.currentMonetIfSolid(v.context)
            val primaryTextColor = scheme?.onSurface ?: if (isNight) Color.WHITE else 0xFF0A0F1A.toInt()
            if (!isNight && lum >= 195 && sysNight) {
                saveOriginalTextColorOnce(v, curColor)
                if (curColor != primaryTextColor) {
                    setColor.invoke(v, primaryTextColor)
                    v.invalidate()
                }
            } else if (isNight && lum < 95 && !sysNight) {
                saveOriginalTextColorOnce(v, curColor)
                if (curColor != primaryTextColor) {
                    setColor.invoke(v, primaryTextColor)
                    v.invalidate()
                }
            }
        } catch (_: Throwable) {
        }
    }

    internal fun saveOriginalTextColorOnce(v: View, color: Int) {
        if (v.getTag(GlobalBgFeature.TAG_KEY_ORIG_TEXT) == null) {
            v.setTag(GlobalBgFeature.TAG_KEY_ORIG_TEXT, color)
            GlobalBgFeature.modifiedViews.add(v)
        }
    }

    internal fun setSentinelBg(v: View, color: Int) {
        val cur = v.background
        if (cur is TransparentSentinelDrawable && cur.color == color) return
        if (v.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG) == null) {
            v.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, cur ?: NullBgSentinel)
            GlobalBgFeature.modifiedViews.add(v)
        }
        v.background = TransparentSentinelDrawable(color)
    }

    internal fun sweepVisibleSnsActionPopups(decor: ViewGroup, isNight: Boolean, dp: Float) {
        fun walk(v: View, depth: Int) {
            if (depth > 14 || v.visibility != View.VISIBLE || v.tag == GlobalBgFeature.TAG_BG_LAYER) return
            if (GlobalBgFeature.isScrollableListViewGroup(v)) return
            if (v is ViewGroup) {
                if (isMomentsActionPopup(v, dp)) {
                    styleMomentsActionPopup(decor, v, isNight)
                    return
                }
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    walk(c, depth + 1)
                }
            }
        }
        walk(decor, 0)
    }

}
