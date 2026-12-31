package com.example.dx.feature.globalBg

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.dx.feature.personal.DxUnifiedCardKit
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons
import com.example.dx.ui.SettingsEntry
import com.example.dx.ui.components.DotLineNumberFlowView
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal class MinusOneDrawerOverlay private constructor(
    private val activity: Activity,
    private val scheme: MaterialMonetScheme,
    private val patternSpec: DotLinePatternRenderer.PatternSpec,
    private val config: DxConfig?,
    private val hostContentView: View?,
    private val onClosed: () -> Unit
) : FrameLayout(activity) {

    private val dp = resources.displayMetrics.density
    private val uiScale = (config?.uiScaleFactor() ?: 1f).coerceIn(0.82f, 1.22f)
    private val visualStyleSig = computeVisualStyleSig(config)
    private val screenW = resources.displayMetrics.widthPixels
    private val drawerW = (screenW * 0.82f).toInt()
    private val statusBarH = resolveStatusBarHeight(activity)
    private val navBarH = resolveNavBarHeight(activity)

    private val scrimView: View
    private val drawerContainer: FrameLayout
    private val scrollView: ScrollView
    private val cardsContainer: LinearLayout
    private val avatarView: CircularAvatarView
    private val nicknameTv: TextView
    private val datePill: LinearLayout
    private val datePillTv: TextView
    private val editHeaderBar: LinearLayout
    private val footerEditHintTv: TextView
    private val momentsSubTv: TextView
    private val flipCardView: MinusOneFlipCardView
    private val balanceValTv: DotLineNumberFlowView
    private val lqtValTv: DotLineNumberFlowView
    private val eyeBtn: VectorGlyphView

    private val cardSlotsById = LinkedHashMap<String, EditableCardSlot>(6)
    private val hiddenCardIds = LinkedHashSet<String>()
    private var editMode = false
    private var activeDragSlot: EditableCardSlot? = null
    private var cardDragLastRawY = 0f
    private var cardDragStartScrollY = 0

    private var hideBalances = false
    private var profileSnapshot: WeChatRealDataProvider.ProfileSnapshot
    private var avatarListenerRegistered = false
    private val avatarListener: (Bitmap) -> Unit = { bmp ->
        post {
            if (!bmp.isRecycled) {
                avatarView.setAvatarBitmap(bmp)
            }
        }
    }
    private var lastWeather: WeChatRealDataProvider.WeatherSnapshot
    private var lastCashflow: WeChatRealDataProvider.CashflowSnapshot
    private var lastWallet = WeChatRealDataProvider.WalletSnapshot("--", "--", false)
    private var openFraction = 0f
    private var animator: ValueAnimator? = null
    private var isOpen = false
    private var closing = false
    private var backInvokedCallback: Any? = null
    private var backCallbackRegistered = false

    private var dragDownX = 0f
    private var dragDownY = 0f
    private var dragStartFraction = 1f
    private var draggingClose = false
    private var dragMode = DRAG_NONE
    private var velocityTracker: VelocityTracker? = null

    companion object {
        private const val TAG_DRAWER = "dx_minus_one_drawer"
        private const val TAG_MONET_BANNER = "dx_home_monet_banner"
        private const val TAG_FLOATING_NAV = "dx_floating_google_nav"
        private const val DRAG_NONE = 0
        private const val DRAG_LEFT_CLOSE = 1
        private const val DRAG_LEFT_EDGE_BACK = 2

        private val drawersByDecor: MutableMap<ViewGroup, MinusOneDrawerOverlay> =
            java.util.Collections.synchronizedMap(java.util.WeakHashMap())

        fun isShowing(activity: Activity): Boolean {
            val decor = activity.window?.decorView as? ViewGroup ?: return false
            val v = drawersByDecor[decor] ?: return false
            return v.isOpen || v.openFraction > 0.001f || v.visibility == View.VISIBLE
        }

        fun isShowingOrAnimating(decor: ViewGroup?): Boolean {
            if (decor == null) return false
            val v = drawersByDecor[decor] ?: return false
            return v.isOpen || v.openFraction > 0.001f || v.visibility == View.VISIBLE
        }

        fun closeIfShowing(activity: Activity): Boolean {
            val decor = activity.window?.decorView as? ViewGroup ?: return false
            val existing = drawersByDecor[decor] ?: return false
            if (!existing.isOpen && existing.openFraction <= 0.001f && existing.visibility != View.VISIBLE) {
                return false
            }
            existing.closeAnimated()
            return true
        }

        private fun computeVisualStyleSig(config: DxConfig?): Int {
            var h = config?.getGlobalCardRadiusDp() ?: 18
            h = h * 31 + (config?.getMomentsCardOpacityPct() ?: 88)
            h = h * 31 + (config?.getDotLineStrokeLevel() ?: 1)
            h = h * 31 + (config?.getUiScalePct() ?: 100)
            h = h * 31 + (config?.getGlobalAvatarRadiusPct() ?: 50)
            return h
        }

        fun show(activity: Activity, scheme: MaterialMonetScheme, config: DxConfig? = null): Boolean {
            val decor = activity.window?.decorView as? ViewGroup ?: return false
            val dp = activity.resources.displayMetrics.density
            val spec = DotLinePatternRenderer.buildSpec(config, scheme, scheme.isDark, dp)
            val styleSig = computeVisualStyleSig(config)
            val existing = drawersByDecor[decor] ?: decor.findViewWithTag<MinusOneDrawerOverlay>(TAG_DRAWER)
            if (existing != null) {
                drawersByDecor[decor] = existing
                if (existing.scheme == scheme && existing.patternSpec == spec && existing.visualStyleSig == styleSig) {
                    val wantCashflow = config?.getMinusOneCardMode() == DxConfig.MINUS_ONE_CARD_CASHFLOW
                    existing.flipCardView.flipToMode(wantCashflow, animate = false)
                    existing.openAnimated()
                    return true
                }
                existing.unregisterAvatarListener()
                existing.unregisterSystemBackCallback()
                existing.resetHostTransform()
                drawersByDecor.remove(decor)
                decor.removeView(existing)
            }

            val contentTarget = findMainContentChild(decor)
            val drawer = MinusOneDrawerOverlay(
                activity = activity,
                scheme = scheme,
                patternSpec = spec,
                config = config,
                hostContentView = contentTarget,
                onClosed = {

                }
            ).apply {
                tag = TAG_DRAWER
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            decor.addView(drawer)
            drawersByDecor[decor] = drawer
            drawer.openAnimated()
            return true
        }

        fun dismissIfShowing(activity: Activity) {
            val decor = activity.window?.decorView as? ViewGroup ?: return
            val existing = drawersByDecor.remove(decor) ?: decor.findViewWithTag<MinusOneDrawerOverlay>(TAG_DRAWER) ?: return
            existing.animator?.cancel()
            existing.unregisterAvatarListener()
            existing.unregisterSystemBackCallback()
            existing.resetHostTransform()
            existing.isOpen = false
            existing.closing = false
            decor.removeView(existing)
        }

        fun refreshPrivacyIfShowing(activity: Activity) {
            val decor = activity.window?.decorView as? ViewGroup ?: return
            val existing = drawersByDecor[decor] ?: return
            existing.refreshPrivacyState()
        }

        private fun findMainContentChild(decor: ViewGroup): View? {
            for (i in 0 until decor.childCount) {
                val c = decor.getChildAt(i) ?: continue
                if (c.tag == null && c is ViewGroup && c.width > 0 && c.height > 0) {
                    return c
                }
            }
            return null
        }

        internal fun shouldCloseAfterSwipe(
            openFraction: Float,
            velocityXPxPerSec: Float,
            dp: Float,
            isLeftEdgeBack: Boolean
        ): Boolean {
            val flingThreshold = 280f * dp
            return if (isLeftEdgeBack) {
                openFraction < 0.84f || velocityXPxPerSec > flingThreshold
            } else {
                openFraction < 0.84f || velocityXPxPerSec < -flingThreshold
            }
        }
    }

    init {
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true

        profileSnapshot = WeChatRealDataProvider.readProfile(activity)
        val profile = profileSnapshot
        lastWallet = WeChatRealDataProvider.readWalletBalances(activity)
        lastWeather = WeChatRealDataProvider.getCachedWeather(activity)
        lastCashflow = WeChatRealDataProvider.getCachedCashflow(activity)

        scrimView = View(activity).apply {
            setBackgroundColor(if (scheme.isDark) 0x52000000 else 0x2E000000)
            alpha = 0f
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setOnClickListener { closeAnimated() }
        }
        addView(scrimView)

        val cardRadiusDp = DxUnifiedCardKit.resolveCardRadiusDp(config)
        val cardRadiusPx = cardRadiusDp * dp
        val cardBgColor = DxUnifiedCardKit.resolveCardSurfaceColor(scheme, config)
        val tileBgColor = scheme.searchPillSurface
        val dotLineStrokeColor = DxUnifiedCardKit.resolveDotLineStrokeColor(scheme, config)
        val dotLineStrokePx = DxUnifiedCardKit.resolveDotLineStrokePx(dp, config)
        val dashColor = withAlpha(scheme.outlineVariant, if (scheme.isDark) 0x8C else 0xB8)

        drawerContainer = FrameLayout(activity).apply {
            background = DrawerPatternCanvasDrawable(patternSpec, dotLineStrokeColor, dp)
            layoutParams = LayoutParams(drawerW, LayoutParams.MATCH_PARENT, Gravity.START)
            translationX = -drawerW.toFloat()
            elevation = 10f * dp
        }

        scrollView = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        val scroll = scrollView

        val rootCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val padH = (16f * dp).toInt()
            setPadding(padH, statusBarH + (18f * dp).toInt(), padH, navBarH + (20f * dp).toInt())
        }

        fun attachTapScale(v: View, downScale: Float = 0.96f) {
            v.setOnTouchListener { target, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        target.animate().cancel()
                        target.animate().scaleX(downScale).scaleY(downScale)
                            .setDuration(85L)
                            .setInterpolator(DecelerateInterpolator(1.8f))
                            .start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        target.animate().cancel()
                        target.animate().scaleX(1f).scaleY(1f)
                            .setDuration(155L)
                            .setInterpolator(PathInterpolator(0.22f, 1.25f, 0.36f, 1f))
                            .start()
                    }
                }
                false
            }
        }

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2f * dp).toInt(), 0, (2f * dp).toInt(), (16f * dp).toInt())
            setOnClickListener {
                closeAnimated {
                    WeChatRealDataProvider.startWeChatActivity(
                        activity,
                        "com.tencent.mm.plugin.setting.ui.setting_new.MainSettingsUI"
                    )
                }
            }
        }
        val avSize = (46f * dp * uiScale).toInt()
        avatarView = CircularAvatarView(
            activity,
            profile.avatarBitmap,
            profile.nickname,
            scheme,
            avatarRadiusPct = config?.getGlobalAvatarRadiusPct() ?: 50
        ).apply {
            layoutParams = LinearLayout.LayoutParams(avSize, avSize).apply { marginEnd = (11f * dp).toInt() }
        }
        headerRow.addView(avatarView)
        val nameCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        nameCol.addView(TextView(activity).apply {
            text = WeChatRealDataProvider.getGreeting()
            textSize = 11.5f * uiScale
            includeFontPadding = false
            setTextColor(scheme.onSurfaceVariant)
        })
        nicknameTv = TextView(activity).apply {
            text = profile.nickname
            textSize = 16.5f * uiScale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, (3f * dp).toInt(), (6f * dp).toInt(), 0)
        }
        nameCol.addView(nicknameTv)
        headerRow.addView(nameCol)

        datePill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundRect(cardBgColor, 999f * dp, dotLineStrokeColor, dotLineStrokePx)
            setPadding((9f * dp).toInt(), (5f * dp).toInt(), (10f * dp).toInt(), (5f * dp).toInt())
        }
        datePill.addView(View(activity).apply {
            background = makeOval(scheme.primary)
            layoutParams = LinearLayout.LayoutParams((5f * dp).toInt(), (5f * dp).toInt()).apply {
                marginEnd = (5f * dp).toInt()
            }
        })
        datePillTv = TextView(activity).apply {
            text = formatTodayCompactDate()
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onSurface)
            maxLines = 1
            includeFontPadding = false
        }
        datePill.addView(datePillTv)
        headerRow.addView(datePill)

        editHeaderBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        editHeaderBar.addView(TextView(activity).apply {
            text = "+ 卡片"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.primary)
            includeFontPadding = false
            setPadding((9f * dp).toInt(), (5f * dp).toInt(), (9f * dp).toInt(), (5f * dp).toInt())
            background = makeRoundRect(cardBgColor, 999f * dp, dotLineStrokeColor, dotLineStrokePx)
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (5f * dp).toInt()
            }
            setOnClickListener { showAddCardDialog(cardBgColor, dotLineStrokeColor, dotLineStrokePx) }
        })
        editHeaderBar.addView(TextView(activity).apply {
            text = "重置"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onSurface)
            includeFontPadding = false
            setPadding((9f * dp).toInt(), (5f * dp).toInt(), (9f * dp).toInt(), (5f * dp).toInt())
            background = makeRoundRect(cardBgColor, 999f * dp, dotLineStrokeColor, dotLineStrokePx)
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (5f * dp).toInt()
            }
            setOnClickListener { resetEditableCardLayout() }
        })
        editHeaderBar.addView(TextView(activity).apply {
            text = "完成"
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onPrimary)
            includeFontPadding = false
            setPadding((12f * dp).toInt(), (5f * dp).toInt(), (12f * dp).toInt(), (5f * dp).toInt())
            background = makeRoundRect(scheme.primary, 999f * dp)
            setOnClickListener { exitEditMode() }
        })
        headerRow.addView(editHeaderBar)
        rootCol.addView(headerRow)

        cardsContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        rootCol.addView(cardsContainer)

        val initialCashflow = config?.getMinusOneCardMode() == DxConfig.MINUS_ONE_CARD_CASHFLOW
        flipCardView = MinusOneFlipCardView(
            context = activity,
            scheme = scheme,
            initialCashflowMode = initialCashflow,
            onModeChanged = { isCashflow ->
                config?.setMinusOneCardMode(
                    if (isCashflow) DxConfig.MINUS_ONE_CARD_CASHFLOW else DxConfig.MINUS_ONE_CARD_WEATHER
                )
                if (isCashflow) {
                    WeChatRealDataProvider.refreshCashflowAsync(activity) { updated -> bindCashflow(updated) }
                }
            },
            onRequestWeatherRefresh = {
                WeChatRealDataProvider.refreshWeatherAsync(activity, force = true) { updated -> bindWeather(updated) }
            },
            onRequestCashflowRefresh = {
                WeChatRealDataProvider.refreshCashflowAsync(activity, force = true) { updated -> bindCashflow(updated) }
            },
            cardRadiusDp = cardRadiusDp,
            cardOpacityPct = config?.getMomentsCardOpacityPct() ?: 88,
            strokeLevel = config?.getDotLineStrokeLevel() ?: 1,
            uiScale = uiScale
        ).apply {
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val ledgerBaseBg = if (scheme.isDark) 0xFF1D212B.toInt() else scheme.primary
        val ledgerAlpha = maxOf((((config?.getMomentsCardOpacityPct() ?: 88) * 255) / 100), 0xD2).coerceIn(0, 255)
        val ledgerBg = withAlpha(ledgerBaseBg, ledgerAlpha)
        val ledgerFg = if (scheme.isDark) 0xFFF3F5F8.toInt() else scheme.onPrimary
        val ledgerSubFg = withAlpha(ledgerFg, 0xB8)
        val ledgerDashCol = withAlpha(ledgerFg, 0x36)
        val ledgerStrokeCol = if (scheme.isDark) dotLineStrokeColor else Color.TRANSPARENT

        val walletCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundRect(ledgerBg, cardRadiusPx, ledgerStrokeCol, if (scheme.isDark) dotLineStrokePx else 0)
            setPadding((16f * dp).toInt(), (13f * dp).toInt(), (16f * dp).toInt(), (16f * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (14f * dp).toInt()
            }
        }

        val ledgerHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (10f * dp).toInt())
        }
        ledgerHeader.addView(View(activity).apply {
            background = makeOval(ledgerFg)
            layoutParams = LinearLayout.LayoutParams((5f * dp).toInt(), (5f * dp).toInt()).apply {
                marginEnd = (6f * dp).toInt()
            }
        })
        ledgerHeader.addView(TextView(activity).apply {
            text = "资产概览"
            textSize = 11.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(ledgerSubFg)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        })
        eyeBtn = VectorGlyphView(
            activity,
            if (hideBalances || PrivacyBlurEngine.isActive()) GlyphType.EYE_OFF else GlyphType.EYE,
            ledgerSubFg
        ).apply {
            layoutParams = LinearLayout.LayoutParams((20f * dp).toInt(), (20f * dp).toInt()).apply {
                marginEnd = (12f * dp).toInt()
            }
            setOnClickListener {
                hideBalances = !hideBalances
                setGlyph(if (hideBalances || PrivacyBlurEngine.isActive()) GlyphType.EYE_OFF else GlyphType.EYE)
                flipCardView.setMaskState(privacy = PrivacyBlurEngine.isActive(), hideAmounts = hideBalances)
                bindWallet(lastWallet)
            }
        }
        ledgerHeader.addView(eyeBtn)

        val refreshWalletBtn = RefreshArcGlyphView(activity, ledgerSubFg).apply {
            layoutParams = LinearLayout.LayoutParams((19f * dp).toInt(), (19f * dp).toInt())
            setOnClickListener { v ->
                v.animate().cancel()
                v.rotation = 0f
                v.animate().rotation(360f).setDuration(420L)
                    .setInterpolator(DecelerateInterpolator(1.6f)).start()
                WeChatRealDataProvider.refreshWalletBalancesAsync(activity) { updated -> bindWallet(updated) }
            }
        }
        ledgerHeader.addView(refreshWalletBtn)
        walletCard.addView(ledgerHeader)

        walletCard.addView(View(activity).apply {
            background = DashedRuleDrawable(ledgerDashCol, isVertical = false, dp = dp)
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, (2f * dp).toInt()).apply {
                bottomMargin = (12f * dp).toInt()
            }
        })

        val walletRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val balCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, (10f * dp).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            attachTapScale(this, 0.96f)
            setOnClickListener {
                closeAnimated {
                    WeChatRealDataProvider.startWeChatPluginActivity(
                        activity, "wallet", ".balance.ui.WalletBalanceManagerUI",
                        "com.tencent.mm.plugin.mall.ui.MallIndexUIv2"
                    )
                }
            }
        }
        balCol.addView(TextView(activity).apply {
            text = "零钱"
            textSize = 11.5f
            includeFontPadding = false
            setTextColor(ledgerSubFg)
        })
        val walletHalfMaxW = ((drawerW - 36f * dp - 32f * dp - 24f * dp) * 0.5f).coerceAtLeast(80f * dp)
        balanceValTv = DotLineNumberFlowView(activity).apply {
            configure(
                textSizeSp = 20f,
                textColor = ledgerFg,
                bold = true,
                maxWidthPx = walletHalfMaxW,
                minSizeSp = 11.5f
            )
            setFormattedText(lastWallet.balanceText, animate = false)
            setPadding(0, (6f * dp).toInt(), 0, 0)
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        balCol.addView(balanceValTv)

        val lqtCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12f * dp).toInt(), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            attachTapScale(this, 0.96f)
            setOnClickListener {
                closeAnimated {
                    WeChatRealDataProvider.startWeChatPluginActivity(
                        activity, "wallet", ".balance.ui.lqt.WalletLqtDetailUI",
                        "com.tencent.mm.plugin.mall.ui.MallIndexUIv2"
                    )
                }
            }
        }
        lqtCol.addView(TextView(activity).apply {
            text = "零钱通"
            textSize = 11.5f
            includeFontPadding = false
            setTextColor(ledgerSubFg)
        })
        lqtValTv = DotLineNumberFlowView(activity).apply {
            configure(
                textSizeSp = 20f,
                textColor = ledgerFg,
                bold = true,
                maxWidthPx = walletHalfMaxW,
                minSizeSp = 11.5f
            )
            setFormattedText(lastWallet.lqtText, animate = false)
            setPadding(0, (6f * dp).toInt(), 0, 0)
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        lqtCol.addView(lqtValTv)

        walletRow.addView(balCol)
        walletRow.addView(View(activity).apply {
            background = DashedRuleDrawable(ledgerDashCol, isVertical = true, dp = dp)
            layoutParams = LinearLayout.LayoutParams((2f * dp).toInt(), (34f * dp).toInt())
        })
        walletRow.addView(lqtCol)
        walletCard.addView(walletRow)

        val quickRailCard = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundRect(cardBgColor, cardRadiusPx, dotLineStrokeColor, dotLineStrokePx)
            setPadding((4f * dp).toInt(), (12f * dp).toInt(), (4f * dp).toInt(), (12f * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (14f * dp).toInt()
            }
        }
        val quickActions = listOf(
            Triple(GlyphType.SCAN, "扫一扫", "com.tencent.mm.plugin.scanner.ui.BaseScanUI"),
            Triple(GlyphType.PAY, "收付款", "com.tencent.mm.plugin.offline.ui.WalletOfflineEntranceUI"),
            Triple(GlyphType.GROUP_CHAT, "发起群聊", null as String?),
            Triple(GlyphType.ADD_FRIEND, "添加朋友", "com.tencent.mm.plugin.subapp.ui.pluginapp.AddMoreFriendsUI")
        )
        quickActions.forEachIndexed { idx, (glyph, label, fallbackCls) ->
            val cell = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                attachTapScale(this, 0.92f)
                setOnClickListener {
                    closeAnimated {
                        WeChatRealDataProvider.openPlusQuickAction(activity, label, fallbackCls)
                    }
                }
            }
            cell.addView(VectorGlyphView(activity, glyph, scheme.onSurface).apply {
                layoutParams = LinearLayout.LayoutParams((22f * dp).toInt(), (22f * dp).toInt())
            })
            cell.addView(TextView(activity).apply {
                text = label
                textSize = 11f
                setTextColor(scheme.onSurfaceVariant)
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                setPadding(0, (6f * dp).toInt(), 0, 0)
            })
            quickRailCard.addView(cell)
            if (idx < quickActions.lastIndex) {
                quickRailCard.addView(View(activity).apply {
                    setBackgroundColor(withAlpha(dotLineStrokeColor, 0x80))
                    layoutParams = LinearLayout.LayoutParams(max(1, (0.8f * dp).toInt()), (22f * dp).toInt())
                })
            }
        }

        val bentoRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (14f * dp).toInt()
            }
        }

        val momentsCard = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundRect(cardBgColor, cardRadiusPx, dotLineStrokeColor, dotLineStrokePx)
            setPadding((13f * dp).toInt(), (13f * dp).toInt(), (12f * dp).toInt(), (13f * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1.48f).apply {
                marginEnd = (10f * dp).toInt()
            }
            attachTapScale(this, 0.96f)
            setOnClickListener {
                closeAnimated {
                    WeChatRealDataProvider.startWeChatActivity(
                        activity,
                        "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI",
                        "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI"
                    )
                }
            }
        }
        val momLeft = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val momTitleLine = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        momTitleLine.addView(VectorGlyphView(activity, GlyphType.MOMENTS, scheme.onSurface).apply {
            layoutParams = LinearLayout.LayoutParams((17f * dp).toInt(), (17f * dp).toInt()).apply {
                marginEnd = (6f * dp).toInt()
            }
        })
        momTitleLine.addView(TextView(activity).apply {
            text = "朋友圈"
            textSize = 14.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onSurface)
            includeFontPadding = false
        })
        momLeft.addView(momTitleLine)
        momentsSubTv = TextView(activity).apply {
            text = WeChatRealDataProvider.momentsUnreadSummary
            textSize = 11f
            setTextColor(scheme.onSurfaceVariant)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, (5f * dp).toInt(), (6f * dp).toInt(), 0)
        }
        momLeft.addView(momentsSubTv)
        momentsCard.addView(momLeft)
        momentsCard.addView(FrameLayout(activity).apply {
            background = makeOval(tileBgColor, dotLineStrokeColor, dotLineStrokePx)
            layoutParams = LinearLayout.LayoutParams((36f * dp).toInt(), (36f * dp).toInt())
            addView(VectorGlyphView(activity, GlyphType.CAMERA, scheme.onSurface).apply {
                layoutParams = LayoutParams((18f * dp).toInt(), (18f * dp).toInt(), Gravity.CENTER)
            })
        })
        bentoRow.addView(momentsCard)

        val dxCardBg = withAlpha(
            scheme.primaryContainer,
            maxOf((((config?.getMomentsCardOpacityPct() ?: 88) * 255) / 100), 0xB8).coerceIn(0, 255)
        )
        val dxCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundRect(
                dxCardBg,
                cardRadiusPx,
                withAlpha(scheme.primary, if (scheme.isDark) 0x88 else 0x55),
                dotLineStrokePx
            )
            setPadding((13f * dp).toInt(), (13f * dp).toInt(), (12f * dp).toInt(), (13f * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            attachTapScale(this, 0.95f)
            setOnClickListener {
                closeAnimated { SettingsEntry.openDxPanel(activity) }
            }
        }
        val dxTop = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dxTop.addView(VectorGlyphView(activity, GlyphType.PLUGIN, scheme.onPrimaryContainer).apply {
            layoutParams = LinearLayout.LayoutParams((17f * dp).toInt(), (17f * dp).toInt()).apply {
                marginEnd = (6f * dp).toInt()
            }
        })
        dxTop.addView(TextView(activity).apply {
            text = "DX 设置"
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onPrimaryContainer)
            maxLines = 1
            includeFontPadding = false
        })
        dxCard.addView(dxTop)
        dxCard.addView(TextView(activity).apply {
            text = "外观与功能"
            textSize = 11f
            setTextColor(withAlpha(scheme.onPrimaryContainer, 0xB0))
            maxLines = 1
            includeFontPadding = false
            setPadding(0, (5f * dp).toInt(), 0, 0)
        })
        bentoRow.addView(dxCard)

        val gridCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundRect(cardBgColor, cardRadiusPx, dotLineStrokeColor, dotLineStrokePx)
            setPadding((10f * dp).toInt(), (16f * dp).toInt(), (10f * dp).toInt(), (16f * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (14f * dp).toInt()
            }
        }
        data class GridAction(val glyph: GlyphType, val label: String, val onClick: () -> Unit)

        val gridItems = listOf(
            GridAction(GlyphType.STAR, "收藏") {
                WeChatRealDataProvider.startWeChatActivity(activity, "com.tencent.mm.plugin.fav.ui.FavoriteIndexUI")
            },
            GridAction(GlyphType.CARD, "卡包") {
                WeChatRealDataProvider.startWeChatActivity(
                    activity,
                    "com.tencent.mm.plugin.card.ui.v3.CardHomePageV3UI",
                    "com.tencent.mm.plugin.card.ui.v2.CardHomePageNewUI",
                    "com.tencent.mm.plugin.card.ui.CardHomePageUI"
                )
            },
            GridAction(GlyphType.EMOJI, "表情") {
                WeChatRealDataProvider.startWeChatActivity(activity, "com.tencent.mm.plugin.emoji.ui.v2.EmojiStoreV2UI")
            },
            GridAction(GlyphType.VIDEO, "视频号") {
                WeChatRealDataProvider.startWeChatActivity(
                    activity,
                    "com.tencent.mm.plugin.finder.ui.FinderHomeAffinityUI",
                    "com.tencent.mm.plugin.finder.ui.FinderHomeUI"
                )
            },
            GridAction(GlyphType.SERVICES, "服务") {
                WeChatRealDataProvider.startWeChatActivity(activity, "com.tencent.mm.plugin.mall.ui.MallIndexUIv2")
            },
            GridAction(GlyphType.SETTINGS, "微信设置") {
                WeChatRealDataProvider.startWeChatActivity(
                    activity,
                    "com.tencent.mm.plugin.setting.ui.setting_new.MainSettingsUI",
                    "com.tencent.mm.plugin.setting.ui.setting.SettingsUI"
                )
            }
        )

        for ((rowIdx, chunk) in gridItems.chunked(3).withIndex()) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    if (rowIdx == 0) bottomMargin = (14f * dp).toInt()
                }
            }
            for (item in chunk) {
                val cell = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    attachTapScale(this, 0.92f)
                    setOnClickListener { closeAnimated { item.onClick() } }
                }
                val box = FrameLayout(activity).apply {
                    background = makeRoundRect(tileBgColor, 14f * dp, dotLineStrokeColor, dotLineStrokePx)
                    layoutParams = LinearLayout.LayoutParams((46f * dp).toInt(), (46f * dp).toInt())
                    addView(VectorGlyphView(activity, item.glyph, scheme.onFabContainer).apply {
                        layoutParams = LayoutParams((22f * dp).toInt(), (22f * dp).toInt(), Gravity.CENTER)
                    })
                }
                cell.addView(box)
                cell.addView(TextView(activity).apply {
                    text = item.label
                    textSize = 11.5f
                    setTextColor(scheme.onSurface)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    includeFontPadding = false
                    setPadding(0, (7f * dp).toInt(), 0, 0)
                })
                row.addView(cell)
            }
            gridCard.addView(row)
        }

        fun clearBottomMargin(v: View) {
            (v.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.bottomMargin = 0
                v.layoutParams = lp
            }
        }
        clearBottomMargin(flipCardView)
        clearBottomMargin(walletCard)
        clearBottomMargin(quickRailCard)
        clearBottomMargin(bentoRow)
        clearBottomMargin(gridCard)

        val cardDefinitions = listOf(
            Triple(DxConfig.M1_CARD_FLIP, "天气 / 消费卡片", flipCardView),
            Triple(DxConfig.M1_CARD_WALLET, "资产概览", walletCard),
            Triple(DxConfig.M1_CARD_QUICK_RAIL, "快捷入口", quickRailCard),
            Triple(DxConfig.M1_CARD_MOMENTS_DX, "朋友圈与 DX", bentoRow),
            Triple(DxConfig.M1_CARD_UTILITY_GRID, "常用功能", gridCard)
        )
        for ((id, title, body) in cardDefinitions) {
            cardSlotsById[id] = EditableCardSlot(id, title, body, cardBgColor, dotLineStrokeColor, dotLineStrokePx)
        }

        val personalCardIds = listOf(
            DxConfig.ME_HUB_CARD_SCHEDULE,
            DxConfig.ME_HUB_CARD_PICKUP,
            DxConfig.ME_HUB_CARD_ANNIVERSARY,
            DxConfig.ME_HUB_CARD_NOTES
        )
        val innerDrawerW = (drawerW - (32f * dp).toInt()).coerceAtLeast((220f * dp).toInt())
        for (pid in personalCardIds) {
            val body = DxUnifiedCardKit.buildPersonalCardForMinusOne(
                activity = activity,
                cardId = pid,
                scheme = scheme,
                config = config,
                containerWidthPx = innerDrawerW,
                onBeforeNavigate = { action -> closeAnimated(action) },
                onDataChanged = {
                    val refreshed = DxUnifiedCardKit.buildPersonalCardForMinusOne(
                        activity = activity,
                        cardId = pid,
                        scheme = scheme,
                        config = config,
                        containerWidthPx = innerDrawerW,
                        onBeforeNavigate = { action -> closeAnimated(action) },
                        onDataChanged = {}
                    )
                    if (refreshed != null) {
                        val oldSlot = cardSlotsById[pid]
                        val idx = if (oldSlot != null) cardsContainer.indexOfChild(oldSlot) else -1
                        val newSlot = EditableCardSlot(pid, DxConfig.cardDisplayName(pid), refreshed, cardBgColor, dotLineStrokeColor, dotLineStrokePx)
                        cardSlotsById[pid] = newSlot
                        if (idx >= 0) {
                            cardsContainer.removeViewAt(idx)
                            cardsContainer.addView(newSlot, idx)
                            syncEditableSlotsVisualState()
                        }
                    }
                }
            ) ?: continue
            cardSlotsById[pid] = EditableCardSlot(pid, DxConfig.cardDisplayName(pid), body, cardBgColor, dotLineStrokeColor, dotLineStrokePx)
        }
        hiddenCardIds.clear()
        config?.getMinusOneHiddenCards()?.let { hiddenCardIds.addAll(it) }
        val order = config?.getMinusOneCardOrder() ?: DxConfig.MINUS_ONE_DEFAULT_ORDER
        for (id in order) {
            cardSlotsById[id]?.let { slot -> cardsContainer.addView(slot) }
        }
        syncEditableSlotsVisualState()

        rootCol.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        val footerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2f * dp).toInt(), (8f * dp).toInt(), (2f * dp).toInt(), 0)
        }
        val devicePill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundRect(cardBgColor, 999f * dp, dotLineStrokeColor, dotLineStrokePx)
            setPadding((12f * dp).toInt(), (7f * dp).toInt(), (13f * dp).toInt(), (7f * dp).toInt())
            attachTapScale(this, 0.94f)
            setOnClickListener {
                closeAnimated { WeChatRealDataProvider.openOtherDevicesPage(activity) }
            }
        }
        val realPcDrawable = WeChatRealDataProvider.getPcLoginIconDrawable(activity)
        if (realPcDrawable != null) {
            devicePill.addView(ImageView(activity).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(realPcDrawable)
                setColorFilter(scheme.onSurface, PorterDuff.Mode.SRC_IN)
                layoutParams = LinearLayout.LayoutParams((16f * dp).toInt(), (16f * dp).toInt()).apply {
                    marginEnd = (6f * dp).toInt()
                }
            })
        } else {
            devicePill.addView(VectorGlyphView(activity, GlyphType.PC_DEVICE, scheme.onSurface).apply {
                layoutParams = LinearLayout.LayoutParams((16f * dp).toInt(), (16f * dp).toInt()).apply {
                    marginEnd = (6f * dp).toInt()
                }
            })
        }
        devicePill.addView(TextView(activity).apply {
            text = "其他设备"
            textSize = 11.5f
            setTextColor(scheme.onSurface)
            maxLines = 1
            includeFontPadding = false
        })
        footerRow.addView(devicePill)

        footerRow.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        footerEditHintTv = TextView(activity).apply {
            text = "长按卡片编辑"
            textSize = 11f
            setTextColor(withAlpha(scheme.onSurfaceVariant, 0xA8))
            includeFontPadding = false
            setPadding((8f * dp).toInt(), (5f * dp).toInt(), (4f * dp).toInt(), (5f * dp).toInt())
            isClickable = true
            setOnClickListener {
                if (editMode) exitEditMode() else enterEditMode(null, 0f)
            }
        }
        footerRow.addView(footerEditHintTv)
        rootCol.addView(footerRow)

        scroll.addView(rootCol)
        drawerContainer.addView(scroll)
        addView(drawerContainer)

        DxFontManager.applyToViewTree(drawerContainer)

        refreshPrivacyState()

        WeChatRealDataProvider.refreshWeatherAsync(activity) { updated -> bindWeather(updated) }
        WeChatRealDataProvider.refreshCashflowAsync(activity) { updated -> bindCashflow(updated) }
        WeChatRealDataProvider.refreshWalletBalancesAsync(activity) { updated -> bindWallet(updated) }
    }

    private fun formatTodayCompactDate(): String {
        val cal = Calendar.getInstance()
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val week = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> "周日"
            Calendar.MONDAY -> "周一"
            Calendar.TUESDAY -> "周二"
            Calendar.WEDNESDAY -> "周三"
            Calendar.THURSDAY -> "周四"
            Calendar.FRIDAY -> "周五"
            else -> "周六"
        }
        return "${month}月${day}日 · $week"
    }

    private fun cleanWeatherTip(raw: String): String {
        val cleaned = raw.replace(Regex("^-?\\d+°C[，,\\s]*"), "").trim()
        return cleaned.ifBlank { raw }
    }

    fun refreshPrivacyState() {
        val masked = PrivacyBlurEngine.isActive()
        avatarView.invalidate()
        datePillTv.text = formatTodayCompactDate()
        nicknameTv.text = if (masked) "隐私模式" else profileSnapshot.nickname
        momentsSubTv.text = if (masked) "已开启隐私保护" else WeChatRealDataProvider.momentsUnreadSummary
        flipCardView.setMaskState(privacy = masked, hideAmounts = hideBalances)
        eyeBtn.setGlyph(if (hideBalances || masked) GlyphType.EYE_OFF else GlyphType.EYE)
        bindWallet(lastWallet)
    }

    private fun bindWeather(w: WeChatRealDataProvider.WeatherSnapshot) {
        lastWeather = w
        flipCardView.bindWeather(w)
    }

    private fun bindCashflow(cf: WeChatRealDataProvider.CashflowSnapshot) {
        lastCashflow = cf
        flipCardView.bindCashflow(cf)
    }

    private var walletAnimatedOnce = false

    private fun bindWallet(w: WeChatRealDataProvider.WalletSnapshot, spinFresh: Boolean = false) {
        lastWallet = w
        val mask = hideBalances || PrivacyBlurEngine.isActive()
        val doSpin = spinFresh || (!walletAnimatedOnce && w.loaded && !mask)
        if (w.loaded && !mask) walletAnimatedOnce = true
        balanceValTv.setFormattedText(if (mask) "¥ ••••" else w.balanceText, animate = true, spinOnFirstLoad = doSpin)
        lqtValTv.setFormattedText(if (mask) "¥ ••••" else w.lqtText, animate = true, spinOnFirstLoad = doSpin)
    }

    private fun applyProgress(p: Float) {
        openFraction = p.coerceIn(0f, 1f)
        drawerContainer.translationX = -drawerW * (1f - openFraction)
        scrimView.alpha = openFraction
        val shift = drawerW * 0.94f * openFraction

        hostContentView?.let { host ->
            if (host.scaleX != 1f) host.scaleX = 1f
            if (host.scaleY != 1f) host.scaleY = 1f
            host.translationX = shift
        }
        val decor = parent as? ViewGroup
        decor?.findViewWithTag<View>(TAG_MONET_BANNER)?.translationX = shift
        decor?.findViewWithTag<View>(TAG_FLOATING_NAV)?.translationX = shift
    }

    private fun resetHostTransform() {
        hostContentView?.let { host ->
            host.translationX = 0f
            if (host.scaleX != 1f) host.scaleX = 1f
            if (host.scaleY != 1f) host.scaleY = 1f
        }
        val decor = parent as? ViewGroup
        decor?.findViewWithTag<View>(TAG_MONET_BANNER)?.translationX = 0f
        decor?.findViewWithTag<View>(TAG_FLOATING_NAV)?.translationX = 0f
    }

    private fun ensureAvatarListenerRegistered() {
        if (avatarListenerRegistered) return
        avatarListenerRegistered = true
        try {
            WeChatRealDataProvider.registerAvatarListener(avatarListener)
        } catch (_: Throwable) {
            avatarListenerRegistered = false
        }
    }

    private fun unregisterAvatarListener() {
        if (!avatarListenerRegistered) return
        avatarListenerRegistered = false
        try {
            WeChatRealDataProvider.unregisterAvatarListener(avatarListener)
        } catch (_: Throwable) {
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureAvatarListenerRegistered()
    }

    private fun openAnimated() {
        closing = false
        isOpen = true
        visibility = View.VISIBLE
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        bringToFront()
        requestFocus()
        ensureAvatarListenerRegistered()
        registerSystemBackCallback()

        val freshProfile = WeChatRealDataProvider.readProfile(activity)
        profileSnapshot = freshProfile
        avatarView.setNickname(freshProfile.nickname)
        freshProfile.avatarBitmap?.let { bmp ->
            if (!bmp.isRecycled) avatarView.setAvatarBitmap(bmp)
        }
        refreshPrivacyState()

        flipCardView.replayNumberFlowOnOpen()
        bindWallet(lastWallet, spinFresh = lastWallet.loaded)
        WeChatRealDataProvider.refreshWeatherAsync(activity) { updated -> bindWeather(updated) }
        WeChatRealDataProvider.refreshCashflowAsync(activity) { updated -> bindCashflow(updated) }
        WeChatRealDataProvider.refreshWalletBalancesAsync(activity) { updated -> bindWallet(updated) }
        animateTo(1f)
    }

    private fun animateTo(target: Float, onEnd: (() -> Unit)? = null) {
        animator?.cancel()
        val start = openFraction
        val distRatio = abs(target - start).coerceIn(0.18f, 1f)
        val baseDur = if (target > start) 220L else 175L
        var cancelled = false
        animator = ValueAnimator.ofFloat(start, target).apply {
            duration = (baseDur * distRatio).toLong().coerceIn(75L, 220L)
            interpolator = DecelerateInterpolator(2.0f)
            addUpdateListener { applyProgress(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (target <= 0.001f) {
                        resetHostTransform()
                        isOpen = false
                        closing = false
                        isClickable = false
                        isFocusable = false
                        isFocusableInTouchMode = false

                        visibility = View.INVISIBLE
                        unregisterSystemBackCallback()
                        onClosed()
                    } else {
                        closing = false
                    }
                    onEnd?.invoke()
                }
            })
            start()
        }
    }

    private fun closeAnimated(after: (() -> Unit)? = null) {
        cancelAllCardLongPresses()
        if (editMode) exitEditMode()
        if (closing && after == null) return
        closing = true
        animateTo(0f, after)
    }

    private fun registerSystemBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || backCallbackRegistered) return
        try {
            val cb = OnBackInvokedCallback {
            if (editMode) exitEditMode() else closeAnimated()
        }
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                cb
            )
            backInvokedCallback = cb
            backCallbackRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun unregisterSystemBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !backCallbackRegistered) return
        try {
            val cb = backInvokedCallback as? OnBackInvokedCallback
            if (cb != null) {
                activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
            }
        } catch (_: Throwable) {
        } finally {
            backInvokedCallback = null
            backCallbackRegistered = false
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
        unregisterAvatarListener()
        unregisterSystemBackCallback()
        recycleVelocityTracker()
    }

    private fun recycleVelocityTracker() {
        try {
            velocityTracker?.recycle()
        } catch (_: Throwable) {
        }
        velocityTracker = null
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (visibility != View.VISIBLE || (!isOpen && openFraction <= 0.001f)) {
            return false
        }

        if (activeDragSlot != null) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    handleCardDragMove(ev.rawY)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    finishCardDrag()
                    return true
                }
            }
            return true
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                closing = false
                dragDownX = ev.rawX
                dragDownY = ev.rawY
                dragStartFraction = openFraction.coerceAtLeast(0.05f)
                draggingClose = false
                dragMode = DRAG_NONE
                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                return super.dispatchTouchEvent(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.rawX - dragDownX
                val dy = ev.rawY - dragDownY
                if (!draggingClose) {
                    val absDx = abs(dx)
                    val absDy = abs(dy)
                    val rightEdgeStart = dragDownX >= screenW - 36f * dp
                    val leftEdgeStart = dragDownX <= 32f * dp
                    val leftTrigger = if (rightEdgeStart) 8f * dp else 10f * dp
                    if (dx < -leftTrigger && absDx > absDy * 1.12f) {
                        draggingClose = true
                        dragMode = DRAG_LEFT_CLOSE
                        cancelChildTouch(ev)
                    } else if (leftEdgeStart && dx > 12f * dp && absDx > absDy * 1.12f) {

                        draggingClose = true
                        dragMode = DRAG_LEFT_EDGE_BACK
                        cancelChildTouch(ev)
                    }
                }
                if (draggingClose) {
                    cancelAllCardLongPresses()
                    val deltaFrac = if (dragMode == DRAG_LEFT_EDGE_BACK) {
                        -(dx.coerceAtLeast(0f) / (drawerW * 0.72f))
                    } else {
                        dx.coerceAtMost(0f) / drawerW.toFloat()
                    }
                    applyProgress((dragStartFraction + deltaFrac).coerceIn(0f, 1f))
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelAllCardLongPresses()
                velocityTracker?.addMovement(ev)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val dx = ev.rawX - dragDownX
                val dy = ev.rawY - dragDownY
                recycleVelocityTracker()

                if (draggingClose) {
                    val isEdgeBack = dragMode == DRAG_LEFT_EDGE_BACK
                    draggingClose = false
                    dragMode = DRAG_NONE
                    if (shouldCloseAfterSwipe(openFraction, vx, dp, isEdgeBack)) {
                        closeAnimated()
                    } else {
                        animateTo(1f)
                    }
                    return true
                }

                if (ev.actionMasked == MotionEvent.ACTION_UP) {
                    val absDx = abs(dx)
                    val absDy = abs(dy)
                    val fastLeftFlick = dx < -22f * dp && absDx > absDy * 1.05f && vx < -260f * dp
                    val fastLeftEdgeBack = dragDownX <= 32f * dp && dx > 22f * dp && absDx > absDy * 1.05f && vx > 260f * dp
                    if (fastLeftFlick || fastLeftEdgeBack) {
                        cancelChildTouch(ev)
                        closeAnimated()
                        return true
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun cancelChildTouch(source: MotionEvent) {
        val cancel = MotionEvent.obtain(source).apply { action = MotionEvent.ACTION_CANCEL }
        try {
            super.dispatchTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (visibility == View.VISIBLE && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (editMode) exitEditMode() else closeAnimated()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun cancelAllCardLongPresses() {
        for (slot in cardSlotsById.values) {
            slot.cancelPendingLongPress()
        }
    }

    private fun enterEditMode(initialDrag: EditableCardSlot?, rawY: Float) {
        if (!editMode) {
            editMode = true
            datePill.visibility = View.GONE
            editHeaderBar.visibility = View.VISIBLE
            footerEditHintTv.text = "完成编辑"
            syncEditableSlotsVisualState()
        }
        if (initialDrag != null) {
            startCardDrag(initialDrag, rawY)
        }
    }

    private fun exitEditMode() {
        if (activeDragSlot != null) {
            finishCardDrag()
        }
        if (!editMode) return
        editMode = false
        datePill.visibility = View.VISIBLE
        editHeaderBar.visibility = View.GONE
        footerEditHintTv.text = "长按卡片编辑"
        persistEditableCardLayout()
        syncEditableSlotsVisualState()
    }

    private fun showAddCardDialog(cardBgColor: Int, strokeColor: Int, strokePx: Int) {
        val currentInContainer = LinkedHashSet<String>()
        for (i in 0 until cardsContainer.childCount) {
            (cardsContainer.getChildAt(i) as? EditableCardSlot)?.let { slot ->
                if (slot.cardId !in hiddenCardIds) currentInContainer.add(slot.cardId)
            }
        }
        DxUnifiedCardKit.showUnifiedCardPickerDialog(
            activity = activity,
            title = "自定义负一屏卡片",
            subtitle = "自由混排负一屏与个人空间模块 · 拖动排序",
            scheme = scheme,
            config = config,
            initialSelectedIds = currentInContainer
        ) { selectedIds ->
            val nextOrder = ArrayList<String>()
            val nextHidden = LinkedHashSet<String>()

            for (i in 0 until cardsContainer.childCount) {
                val id = (cardsContainer.getChildAt(i) as? EditableCardSlot)?.cardId ?: continue
                if (id in selectedIds) {
                    nextOrder.add(id)
                } else if (id in DxConfig.MINUS_ONE_DEFAULT_ORDER) {
                    nextOrder.add(id)
                    nextHidden.add(id)
                }
            }

            for ((id, _) in DxConfig.UNIFIED_ALL_CARDS) {
                if (id in selectedIds && id !in nextOrder) {
                    nextOrder.add(id)
                }
            }
            hiddenCardIds.clear()
            hiddenCardIds.addAll(nextHidden)
            cardsContainer.removeAllViews()
            for (id in nextOrder) {
                cardSlotsById[id]?.let { slot ->
                    (slot.parent as? ViewGroup)?.removeView(slot)
                    cardsContainer.addView(slot)
                }
            }
            persistEditableCardLayout()
            syncEditableSlotsVisualState()
        }
    }

    private fun resetEditableCardLayout() {
        if (activeDragSlot != null) finishCardDrag()
        hiddenCardIds.clear()
        config?.resetMinusOneLayout()
        cardsContainer.removeAllViews()
        for (id in DxConfig.MINUS_ONE_DEFAULT_ORDER) {
            cardSlotsById[id]?.let { cardsContainer.addView(it) }
        }
        syncEditableSlotsVisualState()
        try {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: Throwable) {
        }
    }

    private fun persistEditableCardLayout() {
        val currentOrder = ArrayList<String>(cardsContainer.childCount)
        for (i in 0 until cardsContainer.childCount) {
            val slot = cardsContainer.getChildAt(i) as? EditableCardSlot ?: continue
            currentOrder.add(slot.cardId)
        }
        config?.setMinusOneCardOrder(currentOrder)
        config?.setMinusOneHiddenCards(hiddenCardIds)
    }

    private fun syncEditableSlotsVisualState() {
        for (i in 0 until cardsContainer.childCount) {
            val slot = cardsContainer.getChildAt(i) as? EditableCardSlot ?: continue
            val hidden = slot.cardId in hiddenCardIds
            slot.applyEditVisuals(inEditMode = editMode, isHidden = hidden)
        }
    }

    private fun startCardDrag(slot: EditableCardSlot, rawY: Float) {
        activeDragSlot = slot
        cardDragLastRawY = rawY
        cardDragStartScrollY = scrollView.scrollY
        scrollView.requestDisallowInterceptTouchEvent(true)
        slot.translationZ = 8f * dp
        slot.animate().cancel()
        slot.animate().scaleX(1.025f).scaleY(1.025f).alpha(0.95f)
            .setDuration(120L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    private fun handleCardDragMove(rawY: Float) {
        val dragged = activeDragSlot ?: return
        val dy = rawY - cardDragLastRawY
        cardDragLastRawY = rawY
        dragged.translationY += dy

        val scrollLoc = IntArray(2)
        scrollView.getLocationOnScreen(scrollLoc)
        val localY = rawY - scrollLoc[1]
        val edgeZone = 68f * dp
        if (localY < edgeZone && scrollView.scrollY > 0) {
            val step = (-(6f * dp)).toInt()
            val before = scrollView.scrollY
            scrollView.scrollBy(0, step)
            dragged.translationY += (scrollView.scrollY - before)
        } else if (localY > scrollView.height - edgeZone) {
            val before = scrollView.scrollY
            scrollView.scrollBy(0, (6f * dp).toInt())
            dragged.translationY += (scrollView.scrollY - before)
        }

        val curIdx = cardsContainer.indexOfChild(dragged)
        if (curIdx < 0) return
        val draggedCenterY = dragged.top + dragged.height * 0.5f + dragged.translationY

        if (curIdx > 0) {
            val prev = cardsContainer.getChildAt(curIdx - 1) as? EditableCardSlot
            if (prev != null && draggedCenterY < prev.top + prev.height * 0.5f) {
                val prevOldTop = prev.top
                val shift = prev.height + (prev.layoutParams as? MarginLayoutParams)?.bottomMargin.let { it ?: 0 }
                cardsContainer.removeViewAt(curIdx)
                cardsContainer.addView(dragged, curIdx - 1)
                dragged.translationY += shift
                prev.translationY = -shift.toFloat()
                prev.animate().cancel()
                prev.animate().translationY(0f).setDuration(180L)
                    .setInterpolator(PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)).start()
                try { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) } catch (_: Throwable) {}
                persistEditableCardLayout()
                return
            }
        }

        if (curIdx < cardsContainer.childCount - 1) {
            val next = cardsContainer.getChildAt(curIdx + 1) as? EditableCardSlot
            if (next != null && draggedCenterY > next.top + next.height * 0.5f) {
                val shift = next.height + (next.layoutParams as? MarginLayoutParams)?.bottomMargin.let { it ?: 0 }
                cardsContainer.removeViewAt(curIdx)
                cardsContainer.addView(dragged, curIdx + 1)
                dragged.translationY -= shift
                next.translationY = shift.toFloat()
                next.animate().cancel()
                next.animate().translationY(0f).setDuration(180L)
                    .setInterpolator(PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)).start()
                try { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) } catch (_: Throwable) {}
                persistEditableCardLayout()
            }
        }
    }

    private fun finishCardDrag() {
        val dragged = activeDragSlot ?: return
        activeDragSlot = null
        scrollView.requestDisallowInterceptTouchEvent(false)
        val hidden = dragged.cardId in hiddenCardIds
        dragged.animate().cancel()
        dragged.animate()
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(if (hidden) 0.45f else 1f)
            .setDuration(180L)
            .setInterpolator(PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f))
            .withEndAction { dragged.translationZ = 0f }
            .start()
        persistEditableCardLayout()
    }

    private inner class EditableCardSlot(
        val cardId: String,
        title: String,
        private val innerCard: View,
        cardBgColor: Int,
        strokeColor: Int,
        strokePx: Int
    ) : LinearLayout(activity) {

        private val editBar: LinearLayout
        private val togglePill: TextView
        private val bodyWrap: FrameLayout

        private var downX = 0f
        private var downY = 0f
        private var lastRawY = 0f
        private var pointerDown = false
        private var longPressPending = false
        private val longPressRunnable = Runnable {
            val stillValid = pointerDown && longPressPending && !editMode &&
                isOpen && !closing && !draggingClose && isAttachedToWindow
            longPressPending = false
            if (stillValid) {
                try { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) } catch (_: Throwable) {}
                val now = android.os.SystemClock.uptimeMillis()
                val cancelEv = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0)
                try {
                    super.dispatchTouchEvent(cancelEv)
                } finally {
                    cancelEv.recycle()
                }
                enterEditMode(initialDrag = this@EditableCardSlot, rawY = lastRawY)
            }
        }

        fun cancelPendingLongPress() {
            pointerDown = false
            longPressPending = false
            removeCallbacks(longPressRunnable)
        }

        init {
            orientation = VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (14f * dp).toInt()
            }

            editBar = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((8f * dp).toInt(), (4f * dp).toInt(), (6f * dp).toInt(), (5f * dp).toInt())
                visibility = View.GONE
            }
            editBar.addView(DragGripView(activity, scheme.onSurfaceVariant).apply {
                layoutParams = LayoutParams((14f * dp).toInt(), (16f * dp).toInt()).apply {
                    marginEnd = (6f * dp).toInt()
                }
            })
            editBar.addView(TextView(activity).apply {
                text = title
                textSize = 11.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(scheme.onSurface)
                includeFontPadding = false
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            })
            togglePill = TextView(activity).apply {
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                includeFontPadding = false
                setPadding((10f * dp).toInt(), (3.5f * dp).toInt(), (10f * dp).toInt(), (3.5f * dp).toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (cardId in hiddenCardIds) hiddenCardIds.remove(cardId) else hiddenCardIds.add(cardId)
                    persistEditableCardLayout()
                    syncEditableSlotsVisualState()
                }
            }
            editBar.addView(togglePill)
            addView(editBar)

            bodyWrap = FrameLayout(activity).apply {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            }
            bodyWrap.addView(
                innerCard,
                FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
            addView(bodyWrap)

            editBar.tag = "$cardBgColor:$strokeColor:$strokePx"
        }

        fun applyEditVisuals(inEditMode: Boolean, isHidden: Boolean) {
            if (!inEditMode) {
                editBar.visibility = View.GONE
                visibility = if (isHidden) View.GONE else View.VISIBLE
                alpha = 1f
                innerCard.alpha = 1f
            } else {
                visibility = View.VISIBLE
                editBar.visibility = View.VISIBLE
                alpha = if (isHidden) 0.45f else 1f
                innerCard.alpha = 1f
                if (isHidden) {
                    togglePill.text = "已隐藏"
                    togglePill.setTextColor(scheme.onSurfaceVariant)
                    togglePill.background = makeRoundRect(
                        scheme.cardSurface,
                        999f * dp,
                        withAlpha(scheme.outlineVariant, 0xCC),
                        max(1, (1f * dp).toInt())
                    )
                } else {
                    togglePill.text = "显示中"
                    togglePill.setTextColor(scheme.onPrimary)
                    togglePill.background = makeRoundRect(scheme.primary, 999f * dp)
                }
            }
        }

        override fun onDetachedFromWindow() {
            cancelPendingLongPress()
            super.onDetachedFromWindow()
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (!editMode) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        downY = ev.rawY
                        lastRawY = ev.rawY
                        pointerDown = true
                        longPressPending = true
                        removeCallbacks(longPressRunnable)
                        postDelayed(longPressRunnable, 580L)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lastRawY = ev.rawY
                        if (longPressPending && (abs(ev.rawX - downX) > 8f * dp || abs(ev.rawY - downY) > 8f * dp)) {
                            longPressPending = false
                            removeCallbacks(longPressRunnable)
                        }
                    }
                    MotionEvent.ACTION_POINTER_DOWN,
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL -> {
                        cancelPendingLongPress()
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (!editMode) {
                return false
            }

            if (isTouchInsideView(togglePill, ev.rawX, ev.rawY)) {
                return false
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    lastRawY = ev.rawY
                    return true
                }
            }
            return true
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (!editMode) return super.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    lastRawY = ev.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = abs(ev.rawY - downY)
                    val dx = abs(ev.rawX - downX)
                    if (activeDragSlot == null && dy > 6f * dp && dy >= dx * 0.8f) {
                        startCardDrag(this, ev.rawY)
                        return true
                    }
                    if (activeDragSlot === this) {
                        handleCardDragMove(ev.rawY)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (activeDragSlot === this) {
                        finishCardDrag()
                    }
                    return true
                }
            }
            return true
        }

        private fun isTouchInsideView(target: View, rawX: Float, rawY: Float): Boolean {
            if (target.visibility != View.VISIBLE) return false
            val loc = IntArray(2)
            target.getLocationOnScreen(loc)
            val slop = (6f * dp).toInt()
            return rawX >= loc[0] - slop && rawX <= loc[0] + target.width + slop &&
                rawY >= loc[1] - slop && rawY <= loc[1] + target.height + slop
        }
    }

    private class DragGripView(
        context: Context,
        color: Int
    ) : View(context) {
        private val dp = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val r = 1.35f * dp
            val dx = 2.4f * dp
            val dy = 4.2f * dp
            for (row in -1..1) {
                canvas.drawCircle(cx - dx, cy + row * dy, r, paint)
                canvas.drawCircle(cx + dx, cy + row * dy, r, paint)
            }
        }
    }

    private fun makeRoundRect(
        color: Int,
        radiusPx: Float,
        strokeColor: Int = Color.TRANSPARENT,
        strokePx: Int = 0
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(color)
        if (strokePx > 0 && Color.alpha(strokeColor) > 0) {
            setStroke(strokePx, strokeColor)
        }
    }

    private fun makeOval(
        color: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokePx: Int = 0
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        if (strokePx > 0 && Color.alpha(strokeColor) > 0) {
            setStroke(strokePx, strokeColor)
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        ((alpha and 0xFF) shl 24) or (color and 0x00FFFFFF)

    private fun resolveStatusBarHeight(ctx: Context): Int {
        val resId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        val px = if (resId > 0) ctx.resources.getDimensionPixelSize(resId) else 0
        return if (px > 0) px else (34f * dp).toInt()
    }

    private fun resolveNavBarHeight(ctx: Context): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val inset = activity.window?.decorView?.rootWindowInsets
                    ?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
                if (inset > 0) return inset
            } catch (_: Throwable) {
            }
        }
        val resId = ctx.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val px = if (resId > 0) ctx.resources.getDimensionPixelSize(resId) else 0
        return px.coerceIn(0, (48f * dp).toInt())
    }

    private class CircularAvatarView(
        context: Context,
        initialBmp: Bitmap?,
        initialNickname: String,
        scheme: MaterialMonetScheme,
        avatarRadiusPct: Int = 50
    ) : View(context) {
        private val dp = resources.displayMetrics.density
        private val radiusPct = avatarRadiusPct.coerceIn(0, 50)
        private var bmp: Bitmap? = initialBmp
        private var initial: String = initialNickname.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "W"
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var shader: BitmapShader? = null
        private val mat = Matrix()
        private val drawRect = RectF()
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = scheme.primaryContainer }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.65f * dp
            color = scheme.primary
        }
        private val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = scheme.onPrimaryContainer
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        init {
            rebuildShader(initialBmp)
        }

        private fun rebuildShader(target: Bitmap?) {
            val valid = target?.takeIf { !it.isRecycled }
            shader = valid?.let {
                BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { s ->
                    bmpPaint.shader = s
                }
            }
            if (shader == null) bmpPaint.shader = null
        }

        fun setAvatarBitmap(newBmp: Bitmap?) {
            if (newBmp === bmp && shader != null) return
            bmp = newBmp
            rebuildShader(newBmp)
            invalidate()
        }

        fun setNickname(newNick: String) {
            val next = newNick.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "W"
            if (next != initial) {
                initial = next
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val s = min(w, h)
            val r = s * 0.5f
            val cx = w * 0.5f; val cy = h * 0.5f
            val cornerR = s * (radiusPct / 100f)
            val inset = 1.4f * dp
            drawRect.set(cx - r + inset, cy - r + inset, cx + r - inset, cy + r - inset)
            val privacyOn = PrivacyBlurEngine.isActive()
            val curBmp = bmp
            val curShader = shader
            if (!privacyOn && curBmp != null && curShader != null && !curBmp.isRecycled) {
                val sc = max(w / curBmp.width, h / curBmp.height)
                mat.reset()
                mat.setScale(sc, sc)
                mat.postTranslate((w - curBmp.width * sc) * 0.5f, (h - curBmp.height * sc) * 0.5f)
                curShader.setLocalMatrix(mat)
                if (radiusPct >= 50) {
                    canvas.drawCircle(cx, cy, r - inset, bmpPaint)
                } else {
                    canvas.drawRoundRect(drawRect, cornerR, cornerR, bmpPaint)
                }
            } else {
                if (radiusPct >= 50) {
                    canvas.drawCircle(cx, cy, r - inset, bgPaint)
                } else {
                    canvas.drawRoundRect(drawRect, cornerR, cornerR, bgPaint)
                }
                txtPaint.textSize = r * (if (privacyOn) 0.58f else 0.85f)
                val fm = txtPaint.fontMetrics
                canvas.drawText(if (privacyOn) "隐" else initial, cx, cy - (fm.ascent + fm.descent) * 0.5f, txtPaint)
            }
            val ringInset = 1.0f * dp
            if (radiusPct >= 50) {
                canvas.drawCircle(cx, cy, r - ringInset, ringPaint)
            } else {
                drawRect.set(cx - r + ringInset, cy - r + ringInset, cx + r - ringInset, cy + r - ringInset)
                canvas.drawRoundRect(drawRect, cornerR, cornerR, ringPaint)
            }
        }
    }

    private class WeatherGlyphView(
        context: Context,
        private var kind: WeChatRealDataProvider.WeatherKind,
        private val fgColor: Int,
        private val accentColor: Int
    ) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = fgColor }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = fgColor
        }
        private val tmpRect = RectF()

        fun setWeatherKind(k: WeChatRealDataProvider.WeatherKind) {
            if (kind != k) {
                kind = k
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val s = min(width, height).toFloat()
            val u = s / 24f
            strokePaint.strokeWidth = 2f * u
            when (kind) {
                WeChatRealDataProvider.WeatherKind.SUN -> {
                    fillPaint.color = accentColor
                    canvas.drawCircle(12f * u, 12f * u, 5.2f * u, fillPaint)
                    strokePaint.color = accentColor
                    for (deg in 0 until 360 step 45) {
                        val rad = Math.toRadians(deg.toDouble())
                        val c = kotlin.math.cos(rad).toFloat()
                        val sn = kotlin.math.sin(rad).toFloat()
                        canvas.drawLine(12f * u + c * 7.6f * u, 12f * u + sn * 7.6f * u, 12f * u + c * 10.2f * u, 12f * u + sn * 10.2f * u, strokePaint)
                    }
                }
                WeChatRealDataProvider.WeatherKind.FOG -> {
                    fillPaint.color = fgColor
                    drawCloud(canvas, u, yShift = -2.2f)
                    strokePaint.color = fgColor
                    canvas.drawLine(5f * u, 17.5f * u, 19f * u, 17.5f * u, strokePaint)
                    canvas.drawLine(7f * u, 20.5f * u, 17f * u, 20.5f * u, strokePaint)
                }
                WeChatRealDataProvider.WeatherKind.RAIN, WeChatRealDataProvider.WeatherKind.THUNDER -> {
                    fillPaint.color = fgColor
                    drawCloud(canvas, u, yShift = -2.2f)
                    strokePaint.color = accentColor
                    canvas.drawLine(8f * u, 17f * u, 7f * u, 21f * u, strokePaint)
                    canvas.drawLine(12.5f * u, 17f * u, 11.5f * u, 21f * u, strokePaint)
                    canvas.drawLine(17f * u, 17f * u, 16f * u, 21f * u, strokePaint)
                }
                else -> {
                    fillPaint.color = fgColor
                    drawCloud(canvas, u, yShift = 0.8f)
                }
            }
        }

        private fun drawCloud(canvas: Canvas, u: Float, yShift: Float) {
            val y = (12.5f + yShift) * u
            canvas.drawCircle(9.2f * u, y - 1.5f * u, 4.4f * u, fillPaint)
            canvas.drawCircle(14.5f * u, y - 0.5f * u, 3.6f * u, fillPaint)
            tmpRect.set(5.2f * u, y - 0.6f * u, 18.8f * u, y + 3.2f * u)
            canvas.drawRoundRect(tmpRect, 2.5f * u, 2.5f * u, fillPaint)
        }
    }

    enum class GlyphType {
        EYE, EYE_OFF, LOCATION_PIN, GROUP_CHAT, ADD_FRIEND, SCAN, PAY, MOMENTS, CAMERA,
        STAR, CARD, EMOJI, VIDEO, SERVICES, PC_DEVICE, SETTINGS, PLUGIN,
        MUSIC_NOTE, PREV, PLAY, PAUSE, NEXT
    }

    private class VectorGlyphView(
        context: Context,
        private var glyph: GlyphType,
        private val color: Int
    ) : View(context) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()

        fun setGlyph(g: GlyphType) {
            if (glyph != g) {
                glyph = g
                invalidate()
            }
        }

        private fun toDotLineGlyph(g: GlyphType): DotLineGlyph = when (g) {
            GlyphType.EYE -> DotLineGlyph.VEIL_OPEN
            GlyphType.EYE_OFF -> DotLineGlyph.VEIL_CLOSED
            GlyphType.LOCATION_PIN -> DotLineGlyph.LOCATION_PIN
            GlyphType.GROUP_CHAT -> DotLineGlyph.GROUP_CHAT
            GlyphType.ADD_FRIEND -> DotLineGlyph.NEW_FRIENDS
            GlyphType.SCAN -> DotLineGlyph.SCAN
            GlyphType.PAY -> DotLineGlyph.PAY
            GlyphType.MOMENTS -> DotLineGlyph.DISCOVER
            GlyphType.CAMERA -> DotLineGlyph.CAMERA
            GlyphType.STAR -> DotLineGlyph.STAR
            GlyphType.CARD -> DotLineGlyph.CARD
            GlyphType.EMOJI -> DotLineGlyph.EMOJI
            GlyphType.VIDEO -> DotLineGlyph.VIDEO
            GlyphType.SERVICES -> DotLineGlyph.FEATURES
            GlyphType.PC_DEVICE -> DotLineGlyph.PC_DEVICE
            GlyphType.SETTINGS -> DotLineGlyph.SETTINGS
            GlyphType.PLUGIN -> DotLineGlyph.APPEARANCE
            GlyphType.MUSIC_NOTE -> DotLineGlyph.MUSIC_NOTE
            GlyphType.PREV -> DotLineGlyph.PREV
            GlyphType.PLAY -> DotLineGlyph.PLAY
            GlyphType.PAUSE -> DotLineGlyph.PAUSE
            GlyphType.NEXT -> DotLineGlyph.NEXT
        }

        override fun onDraw(canvas: Canvas) {
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            DotLineIcons.draw(
                canvas, toDotLineGlyph(glyph), width * 0.5f, height * 0.5f, s,
                color, stroke, fill, path, rect
            )
        }
    }

    private class DrawerPatternCanvasDrawable(
        private val spec: DotLinePatternRenderer.PatternSpec,
        private val rightEdgeColor: Int,
        private val dp: Float
    ) : Drawable() {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = DotLinePatternRenderer.resolveCanvasColor(spec)
        }
        private val patPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = rightEdgeColor
            strokeWidth = max(1f, 1.0f * dp)
        }
        private var tileBmp: Bitmap? = null
        private var initDone = false

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            canvas.drawRect(b, bgPaint)
            if (!initDone) {
                initDone = true
                val built = DotLinePatternRenderer.createTileShader(spec, dp)
                tileBmp = built?.first
                patPaint.shader = built?.second
            }
            if (patPaint.shader != null) {
                canvas.drawRect(b, patPaint)
            }
            val ex = b.right - edgePaint.strokeWidth * 0.5f
            canvas.drawLine(ex, b.top.toFloat(), ex, b.bottom.toFloat(), edgePaint)
        }

        override fun setAlpha(alpha: Int) {
            bgPaint.alpha = alpha
            patPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            bgPaint.colorFilter = colorFilter
            patPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    private class DashedRuleDrawable(
        color: Int,
        private val isVertical: Boolean,
        dp: Float
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.color = color
            strokeWidth = max(1f, 0.9f * dp)
            pathEffect = DashPathEffect(floatArrayOf(3.0f * dp, 3.0f * dp), 0f)
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            path.reset()
            if (isVertical) {
                val x = b.exactCenterX()
                path.moveTo(x, b.top.toFloat())
                path.lineTo(x, b.bottom.toFloat())
            } else {
                val y = b.exactCenterY()
                path.moveTo(b.left.toFloat(), y)
                path.lineTo(b.right.toFloat(), y)
            }
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class RefreshArcGlyphView(
        context: Context,
        color: Int
    ) : View(context) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.color = color
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }
        private val rect = RectF()
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            val cx = width * 0.5f
            val cy = height * 0.5f
            val r = s * 0.34f
            stroke.strokeWidth = (s / 24f) * 1.9f
            rect.set(cx - r, cy - r, cx + r, cy + r)

            canvas.drawArc(rect, -55f, 285f, false, stroke)
            val rad = Math.toRadians(-55.0)
            val tx = cx + (kotlin.math.cos(rad) * r).toFloat()
            val ty = cy + (kotlin.math.sin(rad) * r).toFloat()
            val u = s / 24f
            path.reset()
            path.moveTo(tx - 3.0f * u, ty - 1.2f * u)
            path.lineTo(tx + 0.6f * u, ty + 0.4f * u)
            path.lineTo(tx - 1.0f * u, ty + 3.4f * u)
            canvas.drawPath(path, stroke)
            canvas.drawCircle(cx, cy, 1.3f * u, fill)
        }
    }
}
