package com.example.dx.ui.panel

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.ApplyResult
import com.example.dx.feature.FeatureManager
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIconView
import com.example.dx.ui.components.DotLineNumberFlowView
import com.example.dx.ui.components.DotLineSonnerHost
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxLog
import com.example.dx.infra.DxThemePackEngine
import com.example.dx.ui.panel.DxPanelDialog.DOTLINE_PHILOSOPHY
import com.example.dx.ui.panel.DxPanelDialog.Page
import com.example.dx.ui.panel.DxPanelDialog.getSystemBarHeight
import com.example.dx.ui.panel.DxPanelDialog.showDialogSafely

object DxPanelDialog {

    internal enum class Page {
        HOME,

        APPEARANCE,
        APPEARANCE_THEME_WALLPAPER,
        APPEARANCE_CHROME_DOCK,
        APPEARANCE_CHAT_STYLE,
        APPEARANCE_LAYOUT_FONT,

        FEATURES,
        FEATURES_CHAT_TOOLS,
        FEATURES_MOMENTS,
        FEATURES_PERSONAL_SPACE,
        FEATURES_SYSTEM,

        THEME,

        PURIFY,

        MODULE_STATUS,

        ABOUT_DX,

        CREDITS
    }

    internal const val DOTLINE_PHILOSOPHY = "通过简单的卡片，线条布局框架，来实现界面的美化与提高可读性"

    internal data class LogExportResult(
        val success: Boolean,
        val locationLabel: String,
        val displayPath: String,
        val errorDetail: String? = null,
        val rawPayload: String = "",
        val contentUri: Uri? = null,
        val fileName: String = ""
    )

    internal fun canShowDialogOnActivity(activity: Activity): Boolean =
        !activity.isFinishing && !activity.isDestroyed && activity.window?.decorView?.windowToken != null

    internal fun showDialogSafely(activity: Activity, dialog: Dialog): Boolean {
        if (!canShowDialogOnActivity(activity)) return false
        return try {
            dialog.show()
            true
        } catch (e: WindowManager.BadTokenException) {
            DxLog.w("DxPanelDialog", "Blocked dialog.show() BadTokenException: ${e.message}")
            false
        } catch (t: Throwable) {
            DxLog.w("DxPanelDialog", "Dialog show failed safely: ${t.message}")
            false
        }
    }

    fun show(activity: Activity, featureManager: FeatureManager) {
        if (!canShowDialogOnActivity(activity)) return
        DxPanelSession(activity, featureManager).show()
    }

    internal fun getSystemBarHeight(context: Context, resName: String, fallbackPx: Int): Int {
        return try {
            val id = context.resources.getIdentifier(resName, "dimen", "android")
            if (id > 0) context.resources.getDimensionPixelSize(id) else fallbackPx
        } catch (_: Throwable) {
            fallbackPx
        }
    }

    internal fun copyText(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}

internal class DxPanelSession(
    val activity: Activity,
    val featureManager: FeatureManager
) {

    val dialog = Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)

    val dp = activity.resources.displayMetrics.density
    val dpPx: (Int) -> Int = { v -> (v * dp).toInt() }
    val statusBarH = getSystemBarHeight(activity, "status_bar_height", dpPx(32))
    val navBarH = getSystemBarHeight(activity, "navigation_bar_height", dpPx(20))

    var currentPage = Page.HOME
    var activeScheme: MaterialMonetScheme = GlobalBgFeature.resolveMonetScheme(activity, featureManager.config)
    var palette: MiuiPalette = MiuiPalette.fromMonet(activeScheme)

    val dialogOverlay = FrameLayout(activity).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        clipChildren = false
        clipToPadding = false
    }
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setPadding(dpPx(15), statusBarH + dpPx(6), dpPx(15), navBarH + dpPx(4))
    }
    val sonnerHost = DotLineSonnerHost(activity).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ).apply {
            bottomMargin = navBarH + dpPx(6)
        }
    }

    var activeSponsorLensDismiss: (() -> Unit)? = null

    val headerContainer = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(4) }
    }

    val warningContainer = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(4) }
    }

    val pageStage = FrameLayout(activity).apply {
        clipChildren = true
        clipToPadding = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }
    val contentScroll = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_ALWAYS
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }
    val contentBox = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, dpPx(8))
    }

    var switchAnimLockUntilMs = 0L
    var animateNextStagger = true
    var lastEnabledBadgeCount = -1
    val deferredRenderRunnable = Runnable {
        if (dialog.isShowing) renderAll()
    }
    var pageTransitionAnim: ValueAnimator? = null
    var ghostView: ImageView? = null
    var ghostBitmap: Bitmap? = null
    var dialogClosing = false

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                isNavigationBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        dialogOverlay.addView(root)
        dialogOverlay.addView(sonnerHost)
        root.addView(headerContainer)
        root.addView(warningContainer)
        contentScroll.addView(contentBox)
        pageStage.addView(contentScroll)
        root.addView(pageStage)
    }

    fun showSonner(
        msg: String,
        tone: DotLineSonnerHost.Tone = DotLineSonnerHost.Tone.INFO,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        sonnerHost.show(msg, palette, tone = tone, actionLabel = actionLabel, onAction = onAction)
    }

    fun cleanupGhost() {
        ghostView?.let { gv ->
            pageStage.removeView(gv)
        }
        ghostView = null
        ghostBitmap?.let { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        ghostBitmap = null
    }

    fun attachPressFeedback(target: View, downScale: Float = 0.96f) {
        target.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(downScale).scaleY(downScale)
                        .setDuration(85L)
                        .setInterpolator(DecelerateInterpolator(1.8f))
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(155L)
                        .setInterpolator(PathInterpolator(0.22f, 1.25f, 0.36f, 1f))
                        .start()
                }
            }
            false
        }
    }

    fun dismissWithAnimation() {
        if (dialogClosing) return
        dialogClosing = true
        pageTransitionAnim?.cancel()
        cleanupGhost()
        root.animate().cancel()
        root.animate()
            .alpha(0f)
            .translationY(dpPx(20).toFloat())
            .scaleX(0.98f)
            .scaleY(0.98f)
            .setDuration(165L)
            .setInterpolator(DecelerateInterpolator(1.7f))
            .withEndAction {
                try {
                    if (dialog.isShowing) dialog.dismiss()
                } catch (_: Throwable) {
                }
            }
            .start()
    }

    fun captureScrollSnapshot(): Bitmap? {
        val w = contentScroll.width
        val h = contentScroll.height
        if (w <= 0 || h <= 0) return null
        return try {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.translate(-contentScroll.scrollX.toFloat(), -contentScroll.scrollY.toFloat())
            contentScroll.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    fun triggerExportAndShareLog(triggerBtn: TextView? = null, idleLabel: String = "发送日志") {
        triggerBtn?.isEnabled = false
        triggerBtn?.text = "正在准备日志..."
        val appCtx = activity.applicationContext ?: activity
        Thread({
            val result = exportErrorLogToDownloads(appCtx, featureManager)
            activity.runOnUiThread {
                triggerBtn?.isEnabled = true
                triggerBtn?.text = idleLabel
                if (!activity.isFinishing && !activity.isDestroyed) {
                    shareLogResultViaSystemChooser(activity, result)
                }
            }
        }, "dx-log-share").start()
    }

    fun parentPageOf(p: Page): Page = when (p) {
        Page.APPEARANCE_THEME_WALLPAPER,
        Page.APPEARANCE_CHROME_DOCK,
        Page.APPEARANCE_CHAT_STYLE,
        Page.APPEARANCE_LAYOUT_FONT -> Page.APPEARANCE
        Page.FEATURES_CHAT_TOOLS,
        Page.FEATURES_MOMENTS,
        Page.FEATURES_PERSONAL_SPACE,
        Page.FEATURES_SYSTEM -> Page.FEATURES
        else -> Page.HOME
    }

    fun pageDepth(p: Page): Int = when (p) {
        Page.HOME -> 0
        Page.APPEARANCE_THEME_WALLPAPER,
        Page.APPEARANCE_CHROME_DOCK,
        Page.APPEARANCE_CHAT_STYLE,
        Page.APPEARANCE_LAYOUT_FONT,
        Page.FEATURES_CHAT_TOOLS,
        Page.FEATURES_MOMENTS,
        Page.FEATURES_PERSONAL_SPACE,
        Page.FEATURES_SYSTEM -> 2
        else -> 1
    }

    fun navigateTo(page: Page) {
        if (currentPage == page) return
        val prevPage = currentPage
        val isPush = pageDepth(page) > pageDepth(prevPage)
        val dir = if (isPush) 1f else -1f

        pageTransitionAnim?.cancel()
        cleanupGhost()

        val snap = captureScrollSnapshot()
        if (snap != null) {
            ghostBitmap = snap
            val gv = ImageView(activity).apply {
                setImageBitmap(snap)
                scaleType = ImageView.ScaleType.MATRIX
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            ghostView = gv
            pageStage.addView(gv)
        }

        switchAnimLockUntilMs = 0L
        currentPage = page
        renderAll()
        contentScroll.scrollTo(0, 0)

        val stageW = (pageStage.width.takeIf { it > 0 }
            ?: activity.resources.displayMetrics.widthPixels).toFloat()
        val inStartX = if (isPush) stageW * 0.28f else -stageW * 0.18f
        val outEndX = if (isPush) -stageW * 0.20f else stageW * 0.26f

        contentScroll.translationX = inStartX
        contentScroll.alpha = 0f

        headerContainer.animate().cancel()
        headerContainer.translationX = dpPx(14).toFloat() * dir
        headerContainer.alpha = 0.38f
        headerContainer.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(220L)
            .setInterpolator(PathInterpolator(0.20f, 0.92f, 0.25f, 1f))
            .start()

        val staggerCount = minOf(contentBox.childCount, 6)
        for (i in 0 until staggerCount) {
            val child = contentBox.getChildAt(i) ?: continue
            child.animate().cancel()
            child.translationY = dpPx(10).toFloat()
            child.animate()
                .translationY(0f)
                .setStartDelay(i * 18L)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator(2.0f))
                .start()
        }

        val activeGhost = ghostView
        var animCancelled = false
        pageTransitionAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (isPush) 245L else 225L
            interpolator = PathInterpolator(0.20f, 0.92f, 0.25f, 1f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                contentScroll.translationX = inStartX * (1f - t)
                contentScroll.alpha = (t * 1.25f).coerceIn(0f, 1f)
                activeGhost?.let { gv ->
                    gv.translationX = outEndX * t
                    gv.alpha = (1f - t * 1.35f).coerceIn(0f, 1f)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    animCancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!animCancelled) {
                        contentScroll.translationX = 0f
                        contentScroll.alpha = 1f
                        cleanupGhost()
                    }
                }
            })
            start()
        }
    }

    fun modeDisplayLabel(cfg: DxConfig, scheme: MaterialMonetScheme): String = when (cfg.getGlobalBgMonetMode()) {
        DxConfig.MONET_MODE_LIGHT -> "浅色"
        DxConfig.MONET_MODE_AUTO -> if (scheme.isDark) "跟随系统 · 深色" else "跟随系统 · 浅色"
        else -> "深色"
    }

    fun syncSystemBarAppearance() {
        val win = dialog.window ?: return
        if (win.peekDecorView() == null) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                win.setDecorFitsSystemWindows(false)
                val lightBars = if (activeScheme.isDark) 0 else (
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    )
                win.insetsController?.setSystemBarsAppearance(
                    lightBars,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            } else {
                @Suppress("DEPRECATION")
                var flags = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                if (!activeScheme.isDark) {
                    @Suppress("DEPRECATION")
                    flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                }
                @Suppress("DEPRECATION")
                win.decorView.systemUiVisibility = flags
            }
        } catch (_: Throwable) {
        }
    }

    fun refreshChrome() {
        activeScheme = GlobalBgFeature.resolveMonetScheme(activity, featureManager.config)
        palette = MiuiPalette.fromMonet(activeScheme)
        syncSystemBarAppearance()

        val bgBmp = GlobalBgFeature.resolveMonetBgBitmap(activeScheme, featureManager.assetLoader, featureManager.config)
        val patSpec = com.example.dx.feature.globalBg.DotLinePatternRenderer.buildSpec(
            featureManager.config,
            activeScheme,
            activeScheme.isDark,
            dp
        )
        root.background = MiuiWidgets.monetSheetBg(
            bitmap = bgBmp,
            fallbackColor = activeScheme.canvasSurface,
            radiusPx = 0f,
            strokeColor = 0,
            strokePx = 0f,
            patternSpec = patSpec,
            dp = dp
        )

        headerContainer.removeAllViews()
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(2), dpPx(1), dpPx(2), dpPx(3))
        }

        val isSubPage = currentPage != Page.HOME
        if (isSubPage) {
            val backBtn = FrameLayout(activity).apply {
                background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(17).toFloat(), palette.divider, dpPx(1))
                layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(34)).apply {
                    marginEnd = dpPx(10)
                }
                addView(DotLineIconView(activity, DotLineGlyph.BACK, palette.textPrimary).apply {
                    layoutParams = FrameLayout.LayoutParams(dpPx(17), dpPx(17), Gravity.CENTER)
                })
                attachPressFeedback(this, 0.88f)
                setOnClickListener { navigateTo(parentPageOf(currentPage)) }
            }
            header.addView(backBtn)
        } else {
            val emblem = ImageView(activity).apply {
                setImageDrawable(MiuiIcons.createHeaderBadge(dp, palette))
                layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(34)).apply {
                    marginEnd = dpPx(10)
                }
            }
            header.addView(emblem)
        }

        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(activity).apply {
            text = when (currentPage) {
                Page.HOME -> "DX"
                Page.APPEARANCE -> "外观类"
                Page.APPEARANCE_THEME_WALLPAPER -> "配色、底纹与壁纸"
                Page.APPEARANCE_CHROME_DOCK -> "顶栏 Banner 与底部 Dock"
                Page.APPEARANCE_CHAT_STYLE -> "聊天视觉、气泡与字体颜色"
                Page.APPEARANCE_LAYOUT_FONT -> "界面缩放、字体、卡片与个人页居中"
                Page.FEATURES -> "功能类"
                Page.FEATURES_CHAT_TOOLS -> "聊天增强与效率工具"
                Page.FEATURES_MOMENTS -> "朋友圈与好友/群聊卡片"
                Page.FEATURES_PERSONAL_SPACE -> "个人空间"
                Page.FEATURES_SYSTEM -> "广告拦截与系统保护"
                Page.THEME -> "主题类"
                Page.PURIFY -> "净化类"
                Page.MODULE_STATUS -> "模块状态"
                Page.ABOUT_DX -> "关于DX"
                Page.CREDITS -> "致谢团队"
            }
            textSize = 19.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
        })
        if (currentPage == Page.HOME) {
            titleRow.addView(TextView(activity).apply {
                text = "点线 UI"
                textSize = 10f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.textPrimary)
                setPadding(dpPx(7), dpPx(2), dpPx(7), dpPx(2))
                background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(8).toFloat(), palette.divider, dpPx(1))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dpPx(7) }
            })
        }
        titleCol.addView(titleRow)
        titleCol.addView(TextView(activity).apply {
            text = when (currentPage) {
                Page.HOME -> "v${DxConstants.MODULE_VERSION} · ${activeScheme.displayName} · ${modeDisplayLabel(featureManager.config, activeScheme)}"
                Page.APPEARANCE -> "配色底纹、顶栏/Dock 渐隐、聊天字体色与界面/字体独立缩放"
                Page.APPEARANCE_THEME_WALLPAPER -> "明暗模式、9 套强调色与 RGB、几何底纹与相册壁纸"
                Page.APPEARANCE_CHROME_DOCK -> "三胶囊顶栏、负一屏翻折卡与底部 Dock 静默渐隐"
                Page.APPEARANCE_CHAT_STYLE -> "聊天胶囊透视、气泡、收发自定义字体色、红包样式与动效"
                Page.APPEARANCE_LAYOUT_FONT -> "界面缩放 80-125%、字体大小 80-130%、自定义字体与个人页居中"
                Page.FEATURES -> "聊天交互、朋友圈排版评论、个人空间与广告防护增强"
                Page.FEATURES_CHAT_TOOLS -> "防撤回、头像时间、转发上限、快捷交互与资料原图工具"
                Page.FEATURES_MOMENTS -> "左文右图/横向/九宫格、评论 DIY、防删恢复与好友群聊卡片"
                Page.FEATURES_PERSONAL_SPACE -> "拾光/WakeUp 课表、多通道取件码、纪念日与极简随记"
                Page.FEATURES_SYSTEM -> "公众号/朋友圈去广告、屏蔽截图提醒、防热更新与来电静音"
                Page.THEME -> ".dxtheme 主题包管理、底座扩展与 DX2/DX1 配置码"
                Page.PURIFY -> "底栏 Tab 隐藏与发现直达朋友圈、隐私防窥与发现/个人页净化"
                Page.MODULE_STATUS -> "运行体检与 DEX 库扫描、日志导出清理、开屏动效与新手引导"
                Page.ABOUT_DX -> "版本信息、免费公益声明、开发者团队与交流反馈"
                Page.CREDITS -> "自愿打赏支持者头像墙与 GitHub 开源项目团队致谢"
            }
            textSize = 11f
            setTextColor(palette.textSecondary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dpPx(1), 0, 0)
        })
        val searchBtn = FrameLayout(activity).apply {
            background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(17).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(34)).apply {
                marginEnd = dpPx(7)
            }
            addView(DotLineIconView(activity, DotLineGlyph.SEARCH, palette.textPrimary).apply {
                layoutParams = FrameLayout.LayoutParams(dpPx(16), dpPx(16), Gravity.CENTER)
            })
            attachPressFeedback(this, 0.88f)
            setOnClickListener { openCommandSearch() }
        }
        val closeBtn = FrameLayout(activity).apply {
            background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(17).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(34))
            addView(DotLineIconView(activity, DotLineGlyph.PLUS, palette.textPrimary).apply {
                rotation = 45f
                layoutParams = FrameLayout.LayoutParams(dpPx(17), dpPx(17), Gravity.CENTER)
            })
            attachPressFeedback(this, 0.88f)
            setOnClickListener { dismissWithAnimation() }
        }
        header.addView(titleCol)
        header.addView(searchBtn)
        header.addView(closeBtn)
        headerContainer.addView(header)
    }

    fun renderWarningBanner() {
        warningContainer.removeAllViews()
        if (currentPage != Page.HOME && currentPage != Page.MODULE_STATUS) {
            warningContainer.visibility = View.GONE
            return
        }
        val failures = featureManager.featureState.allFailures(
            featureManager.features.map { it.key }
        )
        if (failures.isEmpty()) {
            warningContainer.visibility = View.GONE
            return
        }
        warningContainer.visibility = View.VISIBLE
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(14), dpPx(12), dpPx(14), dpPx(12))
            background = MiuiWidgets.roundedBg(
                palette.warnBg,
                dpPx(16).toFloat(),
                palette.warnStroke,
                dpPx(1)
            )
        }
        card.addView(TextView(activity).apply {
            text = "已自动保护关闭 ${failures.size} 项异常功能"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.warnText)
        })
        val clearRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpPx(8), 0, 0)
        }
        clearRow.addView(MiuiWidgets.makeChip(
            activity, "发送日志", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
        ) {
            triggerExportAndShareLog(null, "发送日志")
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dpPx(8)
        })
        clearRow.addView(MiuiWidgets.makeChip(
            activity, "清除提示", selected = true, palette = palette, dpPx = dpPx
        ) {
            failures.keys.forEach { featureManager.featureState.clearFailure(it) }
            renderAll()
        })
        card.addView(clearRow)
        warningContainer.addView(card)
    }

    fun renderHomePage() {
        val cfg = featureManager.config
        val report = featureManager.diagnostics.lastReport ?: featureManager.runDiagnostics(false)
        val isHealthy = !report.isTargetCatalogEmpty &&
            report.zeroHookFeatureCount == 0 &&
            report.featureAnchorsResolvedCount == report.features.size
        val enabledCount = featureManager.features.count { cfg.isFeatureEnabled(it.key) }

        val searchPill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(12), dpPx(8), dpPx(12), dpPx(8))
            background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(13).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(7) }
            isClickable = true
            isFocusable = true
            attachPressFeedback(this, 0.98f)
            setOnClickListener { openCommandSearch() }
        }
        searchPill.addView(DotLineIconView(activity, DotLineGlyph.SEARCH, palette.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(15), dpPx(15)).apply { marginEnd = dpPx(8) }
        })
        searchPill.addView(TextView(activity).apply {
            text = "搜索设置、主题包、净化项或拼音缩写…"
            textSize = 12.2f
            setTextColor(palette.textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        searchPill.addView(TextView(activity).apply {
            text = "⌘K"
            textSize = 10f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textSecondary)
            setPadding(dpPx(6), dpPx(2), dpPx(6), dpPx(2))
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(6).toFloat(), palette.divider, dpPx(1))
        })
        contentBox.addView(searchPill)

        val heroCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
            setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
        }
        val heroTop = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heroTitleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        heroTitleCol.addView(TextView(activity).apply {
            text = "点线 UI · Dot-Line"
            textSize = 15f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
        })
        heroTitleCol.addView(TextView(activity).apply {
            text = DOTLINE_PHILOSOPHY
            textSize = 10.8f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(1), dpPx(8), 0)
        })
        heroTop.addView(heroTitleCol)
        val (badgeTxt, badgeBg, badgeFg) = when {
            report.isTargetCatalogEmpty -> Triple("目标库未加载", palette.errorBg, palette.errorText)
            report.zeroHookFeatureCount > 0 -> Triple("空挂钩(${report.zeroHookFeatureCount})", palette.errorBg, palette.errorText)
            isHealthy -> Triple("${report.featureAnchorsResolvedCount}/${report.features.size} 就绪", palette.successBg, palette.successText)
            else -> Triple("${report.featureAnchorsResolvedCount}/${report.features.size} 需扫描", palette.warnBg, palette.warnText)
        }
        val readyBadge = MiuiWidgets.makeBadge(activity, badgeTxt, badgeBg, badgeFg, dpPx).apply {
            setOnClickListener { navigateTo(Page.MODULE_STATUS) }
        }
        heroTop.addView(readyBadge)
        heroCard.addView(heroTop)

        heroCard.addView(View(activity).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                1.coerceAtLeast(dpPx(1) / 2)
            ).apply { topMargin = dpPx(7); bottomMargin = dpPx(7) }
        })
        val quickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quickRow.addView(TextView(activity).apply {
            text = "启用点线 UI 界面美化"
            textSize = 13.8f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        quickRow.addView(MiuiSwitchView(activity, palette).apply {
            isChecked = cfg.isFeatureEnabled("global_bg")
            onCheckedChangeListener = { checked ->
                switchAnimLockUntilMs = android.os.SystemClock.uptimeMillis() + 305L
                GlobalBgFeature.registerLiveActivity(activity)
                val res = featureManager.toggleFeature("global_bg", checked)
                val msg = when (res) {
                    is ApplyResult.Applied -> if (res.hookCount > 0) "点线 UI 已开启" else "点线 UI 空挂钩异常(0 hooks)"
                    is ApplyResult.SkippedDisabled -> "点线 UI 已关闭"
                    is ApplyResult.SkippedMissingRequired -> "启用失败：请先前往「模块状态」检查或扫描 DEX 库"
                    is ApplyResult.Failed -> "异常已保护关闭：${res.reason}"
                }
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                renderAll()
            }
        })
        heroCard.addView(quickRow)
        contentBox.addView(heroCard)

        if (!isHealthy) {
            val warnCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
                setPadding(dpPx(14), dpPx(9), dpPx(14), dpPx(9))
            }
            val warnRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            warnRow.addView(TextView(activity).apply {
                text = when {
                    report.isTargetCatalogEmpty -> "目标锚点库为空 (0 锚点)，请检查模块安装或手动扫描 DEX"
                    report.zeroHookFeatureCount > 0 -> "检测到 ${report.zeroHookFeatureCount} 项功能空挂钩异常，请查看运行体检"
                    else -> "检测到微信版本差异，建议前往「模块状态」扫描 DEX 库"
                }
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(if (report.isTargetCatalogEmpty || report.zeroHookFeatureCount > 0) palette.errorText else palette.warnText)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            warnRow.addView(MiuiWidgets.makeChip(
                activity, "去检查", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
            ) { navigateTo(Page.MODULE_STATUS) })
            warnCard.addView(warnRow)
            contentBox.addView(warnCard)
        }

        val catHeaderRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(4), dpPx(8), dpPx(4), dpPx(4))
        }
        catHeaderRow.addView(TextView(activity).apply {
            text = "设置分类 · 已启用 "
            textSize = 11.8f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.sectionHeader)
        })
        val numFlow = DotLineNumberFlowView(activity).apply {
            configure(12.2f, palette.primary, bold = true, suffix = " 项")
            val shouldAnimate = lastEnabledBadgeCount >= 0 && lastEnabledBadgeCount != enabledCount
            if (shouldAnimate) {
                setNumber(lastEnabledBadgeCount, animate = false)
                setNumber(enabledCount, animate = true)
            } else {
                setNumber(enabledCount, animate = lastEnabledBadgeCount < 0, rollFromZero = lastEnabledBadgeCount < 0 && enabledCount > 0)
            }
            lastEnabledBadgeCount = enabledCount
        }
        catHeaderRow.addView(numFlow)
        contentBox.addView(catHeaderRow)

        val mainMenuCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)

        val appearanceSub = buildString {
            append("${activeScheme.displayName} · 顶栏/Dock")
            if (cfg.isDockAutoFadeEnabled()) append("渐隐")
            append(" · 聊天视觉与字体色 · 缩放/字体/居中")
        }
        mainMenuCard.addView(makeNavRow(
            badgeGlyph = DotLineGlyph.APPEARANCE,
            title = "外观类",
            subtitle = appearanceSub,
            statusPill = if (cfg.isFeatureEnabled("global_bg")) "已开" else "未开",
            target = Page.APPEARANCE,
            compact = true
        ))
        mainMenuCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

        val featuresOn = listOf(
            "anti_revoke", "avatar_time", "forward_limit", "chatroom_id", "profile_id",
            "open_info", "auto_view_original", "sns_no_delete", "sns_no_ad", "sns_no_autoplay",
            "biz_no_ad", "screenshot_tip", "no_hotpatch", "ringtone_mute"
        ).count { cfg.isFeatureEnabled(it) } + (if (cfg.isMeHubEnabled()) 1 else 0)
        mainMenuCard.addView(makeNavRow(
            badgeGlyph = DotLineGlyph.FEATURES,
            title = "功能类",
            subtitle = "防撤回与聊天工具 · 朋友圈卡片 · 个人空间 · 广告拦截与保护",
            statusPill = "${featuresOn}项",
            target = Page.FEATURES,
            compact = true
        ))
        mainMenuCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

        val activePackId = cfg.getActiveThemePackId()
        val packPill = if (activePackId.isNotEmpty() && activePackId != DxThemePackEngine.BUILTIN_DEFAULT_ID) "主题包" else "DX2"
        mainMenuCard.addView(makeNavRow(
            badgeGlyph = DotLineGlyph.SEND,
            title = "主题类",
            subtitle = ".dxtheme 主题包管理与底座扩展 · DX2 / DX1 配置码分享导入",
            statusPill = packPill,
            target = Page.THEME,
            compact = true
        ))
        mainMenuCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

        val purifyCount = cfg.getTabPurifyHiddenCount() + (if (cfg.isDiscoverDirectMomentsEnabled() && !cfg.isHideDiscoverTabEnabled()) 1 else 0)
        val purifyPill = when {
            cfg.isPrivacyBlurEnabled() -> "防窥开"
            purifyCount > 0 -> "${purifyCount}项"
            else -> "默认"
        }
        mainMenuCard.addView(makeNavRow(
            badgeGlyph = DotLineGlyph.PURIFY,
            title = "净化类",
            subtitle = "隐藏通讯录/发现/个人页 · 发现直达朋友圈 · 隐私防窥 · 条目净化",
            statusPill = purifyPill,
            target = Page.PURIFY,
            compact = true
        ))
        mainMenuCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

        mainMenuCard.addView(makeNavRow(
            badgeGlyph = DotLineGlyph.SETTINGS,
            title = "模块状态",
            subtitle = "运行体检与 DEX 库扫描 · 日志导出与安全清理 · 开屏动效与引导",
            statusPill = if (isHealthy) "${report.featureAnchorsResolvedCount}/${report.features.size}" else "检查",
            target = Page.MODULE_STATUS,
            compact = true
        ))
        mainMenuCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

        mainMenuCard.addView(makeNavRow(
            badgeGlyph = DotLineGlyph.INFO,
            title = "关于DX",
            subtitle = "版本信息 · 免费公益声明 · 开发者团队 · QQ 交流群与自愿打赏",
            statusPill = "v${DxConstants.MODULE_VERSION}",
            target = Page.ABOUT_DX,
            compact = true
        ))
        mainMenuCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

        mainMenuCard.addView(makeNavRow(
            badgeGlyph = DotLineGlyph.HEART,
            title = "致谢团队",
            subtitle = "自愿打赏支持者头像墙 · 15 个 GitHub 开源项目与团队致谢",
            statusPill = "致谢",
            target = Page.CREDITS,
            compact = true
        ))
        contentBox.addView(mainMenuCard)
    }

    fun renderAll() {
        val nowMs = android.os.SystemClock.uptimeMillis()
        val remainMs = switchAnimLockUntilMs - nowMs
        if (remainMs > 0L) {
            contentBox.removeCallbacks(deferredRenderRunnable)
            contentBox.postDelayed(deferredRenderRunnable, remainMs)
        } else {
            contentBox.removeCallbacks(deferredRenderRunnable)
            refreshChrome()
            renderWarningBanner()
            contentBox.removeAllViews()
            when (currentPage) {
                Page.HOME -> renderHomePage()
                Page.APPEARANCE -> renderAppearancePage()
                Page.APPEARANCE_THEME_WALLPAPER -> renderAppearanceThemeWallpaperPage()
                Page.APPEARANCE_CHROME_DOCK -> renderAppearanceChromeDockPage()
                Page.APPEARANCE_CHAT_STYLE -> renderAppearanceChatStylePage()
                Page.APPEARANCE_LAYOUT_FONT -> renderAppearanceLayoutFontPage()
                Page.FEATURES -> renderFeaturesPage()
                Page.FEATURES_CHAT_TOOLS -> renderFeaturesChatToolsPage()
                Page.FEATURES_MOMENTS -> renderFeaturesMomentsPage()
                Page.FEATURES_PERSONAL_SPACE -> renderFeaturesPersonalSpacePage()
                Page.FEATURES_SYSTEM -> renderFeaturesSystemPage()
                Page.THEME -> renderThemePage()
                Page.PURIFY -> renderPurifyPage()
                Page.MODULE_STATUS -> renderModuleStatusPage()
                Page.ABOUT_DX -> renderAboutDxPage()
                Page.CREDITS -> renderCreditsPage()
            }
            DxFontManager.applyToViewTree(root)
            if (animateNextStagger) {
                animateNextStagger = false
                val staggerEase = PathInterpolator(0.22f, 1f, 0.36f, 1f)
                val limit = minOf(contentBox.childCount, 8)
                for (i in 0 until limit) {
                    val child = contentBox.getChildAt(i) ?: continue
                    child.alpha = 0f
                    child.translationY = dpPx(10).toFloat()
                    child.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setStartDelay((i * 22L).coerceAtMost(140L))
                        .setDuration(220L)
                        .setInterpolator(staggerEase)
                        .start()
                }
            }
        }
    }

    fun show() {

        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                val lensClose = activeSponsorLensDismiss
                if (lensClose != null) {
                    lensClose()
                    return@setOnKeyListener true
                }
                if (currentPage != Page.HOME) {
                    navigateTo(parentPageOf(currentPage))
                } else {
                    dismissWithAnimation()
                }
                true
            } else {
                false
            }
        }

        dialog.setOnDismissListener {
            pageTransitionAnim?.cancel()
            cleanupGhost()
        }

        dialog.setContentView(dialogOverlay)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setDimAmount(0f)
        }
        renderAll()
        root.alpha = 0f
        root.translationY = dpPx(26).toFloat()
        root.scaleX = 0.975f
        root.scaleY = 0.975f
        if (!showDialogSafely(activity, dialog)) return
        root.post {
            syncSystemBarAppearance()
            root.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240L)
                .setInterpolator(PathInterpolator(0.20f, 0.92f, 0.25f, 1f))
                .start()
        }
    }
}
