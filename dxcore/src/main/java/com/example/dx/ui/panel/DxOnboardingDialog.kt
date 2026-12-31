package com.example.dx.ui.panel

import android.app.Activity
import android.app.Dialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.FeatureManager
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.feature.personal.DxInAppEduImporter
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.feature.personal.PersonalDataStore
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxConfigShareCodec
import com.example.dx.infra.DxLog
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIconView
import java.lang.ref.WeakReference

object DxOnboardingDialog {

    private const val TAG = "Onboarding"
    private const val TOTAL_STEPS = 5

    private val RECOMMENDED_STARTER_KEYS = listOf(
        "global_bg",
        "anti_revoke",
        "sns_no_ad",
        "avatar_time"
    )

    @Volatile
    private var showingDialogRef: WeakReference<Dialog?> = WeakReference(null)

    fun showIfNeeded(activity: Activity, featureManager: FeatureManager) {
        if (!featureManager.config.isDisclaimerAccepted()) return
        if (featureManager.config.isOnboardingCompleted()) return
        show(activity, featureManager, forceShow = false)
    }

    fun show(activity: Activity, featureManager: FeatureManager, forceShow: Boolean = false) {
        if (!canShowDialogOnActivity(activity)) return
        val existing = showingDialogRef.get()
        if (existing != null && existing.isShowing) return

        activity.runOnUiThread {
            if (!forceShow && featureManager.config.isOnboardingCompleted()) return@runOnUiThread
            if (!canShowDialogOnActivity(activity)) return@runOnUiThread
            val cur = showingDialogRef.get()
            if (cur != null && cur.isShowing) return@runOnUiThread
            showInternal(activity, featureManager)
        }
    }

    private fun canShowDialogOnActivity(activity: Activity): Boolean =
        !activity.isFinishing && !activity.isDestroyed && activity.window?.decorView?.windowToken != null

    private fun isZygiskStandalone(activity: Activity, featureManager: FeatureManager): Boolean {
        val fw = featureManager.frameworkLabel
        if (fw.contains("Zygisk", ignoreCase = true)) return true
        return PersonalDataStore.resolveCompanionLaunchIntent(activity) == null
    }

    private fun showInternal(activity: Activity, featureManager: FeatureManager) {
        try {
            val cfg = featureManager.config
            val scheme = GlobalBgFeature.resolveMonetScheme(activity, cfg)
            val palette = MiuiPalette.fromMonet(scheme)
            val safeViewport = resolveSafeViewportPx(activity)
            val safeW = safeViewport.first
            val safeH = safeViewport.second
            val sysDensity = Resources.getSystem().displayMetrics.density
            val actDensity = activity.resources.displayMetrics.density
            val dp = minOf(sysDensity, actDensity).coerceAtLeast(1.5f)
            val dpPx: (Int) -> Int = { v -> (v * dp + 0.5f).toInt() }
            val dialogW = (minOf(safeW - (dp * 28f).toInt(), (dp * 380f).toInt())).coerceAtLeast((dp * 280f).toInt())
            val bodyMaxH = minOf(dpPx(430), (safeH * 0.58f).toInt().coerceAtLeast(dpPx(270)))

            val isZygisk = isZygiskStandalone(activity, featureManager)
            val modeLabel = if (isZygisk) "Zygisk 独立模式" else "LSPosed 模式"
            val hasExistingEnabled = DxConfig.ALL_FEATURE_KEYS.any { cfg.isFeatureEnabled(it) }

            var currentStep = 1
            var starterPackSelected = !hasExistingEnabled
            var starterPackApplied = false

            val dialog = Dialog(activity)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                decorView.setPadding(0, 0, 0, 0)
            }
            dialog.setCancelable(true)
            dialog.setCanceledOnTouchOutside(false)
            dialog.setOnDismissListener {
                showingDialogRef = WeakReference(null)
            }

            val bgBmp = GlobalBgFeature.resolveMonetBgBitmap(scheme, featureManager.assetLoader)
            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpPx(16), dpPx(15), dpPx(16), dpPx(14))
                background = MiuiWidgets.monetSheetBg(
                    bitmap = bgBmp,
                    fallbackColor = scheme.canvasSurface,
                    radiusPx = dpPx(24).toFloat(),
                    strokeColor = palette.divider,
                    strokePx = dpPx(1).toFloat()
                )
            }

            val topBar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(10) }
            }

            val modeDotColor = if (isZygisk) Color.parseColor("#2A6CD6") else palette.successText
            val modeBadge = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(10), dpPx(4), dpPx(11), dpPx(4))
                background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(99).toFloat(), palette.divider, dpPx(1))
            }
            modeBadge.addView(View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dpPx(6), dpPx(6)).apply { marginEnd = dpPx(6) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(modeDotColor)
                }
            })
            modeBadge.addView(TextView(activity).apply {
                text = modeLabel
                textSize = 11.2f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.textPrimary)
            })
            topBar.addView(modeBadge)
            topBar.addView(View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })

            fun applyStarterPackIfChosen(): Boolean {
                if (!starterPackSelected || starterPackApplied) return false
                starterPackApplied = true
                GlobalBgFeature.registerLiveActivity(activity)
                var enabledCount = 0
                for (k in RECOMMENDED_STARTER_KEYS) {
                    if (!cfg.isFeatureEnabled(k)) {
                        featureManager.toggleFeature(k, true)
                        enabledCount++
                    }
                }
                if (enabledCount > 0) {
                    GlobalBgFeature.refreshAllLiveActivities(cfg)
                }
                return enabledCount > 0
            }

            val skipBtn = TextView(activity).apply {
                text = "跳过引导"
                textSize = 12f
                setTextColor(palette.textSecondary)
                setPadding(dpPx(8), dpPx(4), dpPx(4), dpPx(4))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    cfg.setOnboardingCompleted(true)
                    DxLog.i(TAG, "User skipped onboarding at step $currentStep")
                    dialog.dismiss()
                    Toast.makeText(activity, "已跳过新手引导，随时可在「DX设置 → 系统与关于」重看", Toast.LENGTH_SHORT).show()
                }
            }
            topBar.addView(skipBtn)
            root.addView(topBar)

            val stepperView = DotLineStepperView(activity, palette, TOTAL_STEPS).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dpPx(22)
                ).apply { bottomMargin = dpPx(10) }
            }
            root.addView(stepperView)

            val headerRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(12) }
            }
            val iconTile = FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dpPx(38), dpPx(38)).apply { marginEnd = dpPx(11) }
                background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(12).toFloat(), palette.divider, dpPx(1))
            }
            val titleCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val headerTitle = TextView(activity).apply {
                textSize = 17f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.textPrimary)
            }
            val headerSub = TextView(activity).apply {
                textSize = 11.6f
                setTextColor(palette.textSecondary)
                setPadding(0, dpPx(2), 0, 0)
            }
            titleCol.addView(headerTitle)
            titleCol.addView(headerSub)
            headerRow.addView(iconTile)
            headerRow.addView(titleCol)
            root.addView(headerRow)

            val bodyScroll = ScrollView(activity).apply {
                isVerticalScrollBarEnabled = false
                isFillViewport = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    bodyMaxH
                ).apply { bottomMargin = dpPx(12) }
            }
            val bodyContainer = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            bodyScroll.addView(bodyContainer)
            root.addView(bodyScroll)

            val footerRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            fun rippleOutlineBg(fillColor: Int, radiusPx: Float, strokeColor: Int, strokePx: Int): Drawable {
                val content = MiuiWidgets.roundedBg(fillColor, radiusPx, strokeColor, strokePx)
                val mask = MiuiWidgets.roundedBg(Color.WHITE, radiusPx)
                return RippleDrawable(ColorStateList.valueOf(palette.ripple), content, mask)
            }

            val leftBtn = TextView(activity).apply {
                textSize = 13.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setTextColor(palette.textPrimary)
                setPadding(dpPx(12), dpPx(11), dpPx(12), dpPx(11))
                background = rippleOutlineBg(palette.cardBg, dpPx(18).toFloat(), palette.divider, dpPx(1))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dpPx(10)
                }
                isClickable = true
                isFocusable = true
            }
            val rightBtn = TextView(activity).apply {
                textSize = 13.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setTextColor(palette.onPrimary)
                setPadding(dpPx(12), dpPx(11), dpPx(12), dpPx(11))
                background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(18).toFloat())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                isClickable = true
                isFocusable = true
            }
            footerRow.addView(leftBtn)
            footerRow.addView(rightBtn)
            root.addView(footerRow)

            fun makeCard(active: Boolean = false): LinearLayout = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpPx(13), dpPx(11), dpPx(13), dpPx(11))
                background = MiuiWidgets.roundedBg(
                    palette.cardBg,
                    dpPx(15).toFloat(),
                    if (active) palette.textPrimary else palette.divider,
                    dpPx(if (active) 2 else 1)
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(10) }
            }

            fun makeSubPill(text: String, bg: Int = palette.secondaryBtnBg, fg: Int = palette.textSecondary): TextView {
                return TextView(activity).apply {
                    this.text = text
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(fg)
                    setPadding(dpPx(8), dpPx(3), dpPx(8), dpPx(3))
                    background = MiuiWidgets.roundedBg(bg, dpPx(99).toFloat(), palette.divider, dpPx(1))
                }
            }

            fun makeCheckboxBadge(checked: Boolean): TextView = TextView(activity).apply {
                text = if (checked) "✓" else ""
                textSize = 11.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setTextColor(palette.onPrimary)
                layoutParams = LinearLayout.LayoutParams(dpPx(19), dpPx(19)).apply { marginEnd = dpPx(10) }
                background = MiuiWidgets.roundedBg(
                    if (checked) palette.primary else palette.cardBg,
                    dpPx(6).toFloat(),
                    if (checked) palette.primary else palette.divider,
                    dpPx(1)
                )
            }

            fun makeActionButton(label: String, primary: Boolean = true, onClick: () -> Unit): TextView {
                return TextView(activity).apply {
                    text = label
                    textSize = 12.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(if (primary) palette.onPrimary else palette.textPrimary)
                    setPadding(dpPx(12), dpPx(9), dpPx(12), dpPx(9))
                    background = if (primary) {
                        MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(11).toFloat())
                    } else {
                        rippleOutlineBg(palette.secondaryBtnBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onClick() }
                }
            }

            fun setHeader(glyph: DotLineGlyph, title: String, subtitle: String) {
                iconTile.removeAllViews()
                iconTile.addView(DotLineIconView(activity, glyph, palette.textPrimary).apply {
                    layoutParams = FrameLayout.LayoutParams(dpPx(19), dpPx(19), Gravity.CENTER)
                })
                headerTitle.text = title
                headerSub.text = subtitle
            }

            lateinit var renderStep: (Int, Int) -> Unit

            fun renderStep1() {
                val resolvedCnt = featureManager.resolvedById.values.count { it.status.isHookable }
                val totalCnt = featureManager.anchorTable.anchors.size
                setHeader(
                    DotLineGlyph.APPEARANCE,
                    "欢迎使用 DX 模块",
                    "已完成注入 · $resolvedCnt/$totalCnt 锚点就绪"
                )

                val entryCard = makeCard()
                val titleRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dpPx(8) }
                }
                titleRow.addView(TextView(activity).apply {
                    text = "如何打开 DX 设置"
                    textSize = 13.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                titleRow.addView(makeSubPill("双入口"))
                entryCard.addView(titleRow)

                fun addEntryLine(glyph: DotLineGlyph, text: String, bottomGap: Int) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dpPx(10), dpPx(8), dpPx(10), dpPx(8))
                        background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(10).toFloat(), palette.divider, dpPx(1))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dpPx(bottomGap) }
                    }
                    row.addView(DotLineIconView(activity, glyph, palette.textPrimary).apply {
                        layoutParams = LinearLayout.LayoutParams(dpPx(16), dpPx(16)).apply { marginEnd = dpPx(8) }
                    })
                    row.addView(TextView(activity).apply {
                        this.text = text
                        textSize = 12.4f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(palette.textPrimary)
                    })
                    entryCard.addView(row)
                }
                addEntryLine(DotLineGlyph.SETTINGS, "入口 ①  我 → 设置 → DX 设置", 7)
                addEntryLine(DotLineGlyph.PLUS, "入口 ②  首页右上角「+」→ DX 设置", 0)
                bodyContainer.addView(entryCard)

                val presetCard = makeCard()
                presetCard.addView(TextView(activity).apply {
                    text = "选择您的初始启航方案"
                    textSize = 13.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                })
                presetCard.addView(TextView(activity).apply {
                    text = if (hasExistingEnabled) {
                        "检测到您已有旧版配置：可保留原有开关，或叠加开启点线推荐组合"
                    } else {
                        "默认全部功能关闭，您可一键开启推荐组合立即体验："
                    }
                    textSize = 11.2f
                    setTextColor(palette.textSecondary)
                    setPadding(0, dpPx(3), 0, dpPx(9))
                })

                fun makeOptionBox(selected: Boolean, title: String, desc: String?, onPick: () -> Unit): LinearLayout {
                    return LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dpPx(11), dpPx(10), dpPx(11), dpPx(10))
                        background = MiuiWidgets.roundedBg(
                            if (selected) palette.secondaryBtnBg else palette.cardBg,
                            dpPx(12).toFloat(),
                            if (selected) palette.textPrimary else palette.divider,
                            dpPx(if (selected) 2 else 1)
                        )
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dpPx(8) }
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { onPick() }
                        addView(makeCheckboxBadge(selected))
                        val col = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        col.addView(TextView(activity).apply {
                            text = title
                            textSize = 12.6f
                            setTypeface(if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                            setTextColor(if (selected) palette.textPrimary else palette.textSecondary)
                        })
                        if (!desc.isNullOrBlank()) {
                            col.addView(TextView(activity).apply {
                                text = desc
                                textSize = 10.8f
                                setTextColor(palette.textSecondary)
                                setPadding(0, dpPx(3), 0, 0)
                            })
                        }
                        addView(col)
                    }
                }

                presetCard.addView(
                    makeOptionBox(
                        selected = starterPackSelected,
                        title = "一键开启「点线推荐启航包」",
                        desc = "开启点线全局 UI、消息防撤回、朋友圈去广告、头像时间显示（不关闭已有功能）"
                    ) {
                        starterPackSelected = true
                        renderStep(1, 0)
                    }
                )
                presetCard.addView(
                    makeOptionBox(
                        selected = !starterPackSelected,
                        title = if (hasExistingEnabled) "保留我当前的功能开关配置" else "保持全部默认关闭，稍后逐项开启",
                        desc = null
                    ) {
                        starterPackSelected = false
                        renderStep(1, 0)
                    }.apply {
                        (layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
                    }
                )
                bodyContainer.addView(presetCard)

                bodyContainer.addView(TextView(activity).apply {
                    text = "• 本模块完全免费开源共享，欢迎在 GitHub 参与交流"
                    textSize = 10.8f
                    setTextColor(palette.textSecondary)
                    setPadding(dpPx(4), 0, dpPx(4), dpPx(2))
                })
            }

            fun renderStep2() {
                setHeader(
                    DotLineGlyph.FEATURES,
                    "DX 设置与配置码速配",
                    "四大分类 · 支持主题包与 DX2/DX1 配置码"
                )

                val categories = listOf(
                    "视觉外观" to "配色壁纸 · Banner/Dock 渐隐",
                    "核心增强" to "防撤回 · 朋友圈 · 个人空间",
                    "主题与配置" to ".dxtheme 主题包 · DX2 配置码",
                    "系统与关于" to "运行体检 · 日志 · 开屏引导"
                )
                for (rowIdx in 0 until 2) {
                    val gridRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dpPx(8) }
                    }
                    for (colIdx in 0 until 2) {
                        val (ct, cs) = categories[rowIdx * 2 + colIdx]
                        val tile = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dpPx(11), dpPx(9), dpPx(10), dpPx(9))
                            background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(13).toFloat(), palette.divider, dpPx(1))
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (colIdx == 0) marginEnd = dpPx(8)
                            }
                        }
                        val head = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        head.addView(View(activity).apply {
                            layoutParams = LinearLayout.LayoutParams(dpPx(5), dpPx(5)).apply { marginEnd = dpPx(6) }
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(palette.textPrimary)
                            }
                        })
                        head.addView(TextView(activity).apply {
                            text = ct
                            textSize = 12.5f
                            setTypeface(Typeface.DEFAULT_BOLD)
                            setTextColor(palette.textPrimary)
                        })
                        tile.addView(head)
                        tile.addView(TextView(activity).apply {
                            text = cs
                            textSize = 10.5f
                            setTextColor(palette.textSecondary)
                            setPadding(0, dpPx(3), 0, 0)
                        })
                        gridRow.addView(tile)
                    }
                    bodyContainer.addView(gridRow)
                }

                val codeCard = makeCard()
                val ch = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dpPx(4) }
                }
                ch.addView(DotLineIconView(activity, DotLineGlyph.SEND, palette.textPrimary).apply {
                    layoutParams = LinearLayout.LayoutParams(dpPx(15), dpPx(15)).apply { marginEnd = dpPx(6) }
                })
                ch.addView(TextView(activity).apply {
                    text = "有好友分享的 DX2 / DX1 配置码？"
                    textSize = 13.2f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                })
                codeCard.addView(ch)
                codeCard.addView(TextView(activity).apply {
                    text = "优先支持精简 DX2- 口令并兼容旧版 DX1-，一键同步全套外观、RGB 强调色与 DIY 参数（自动剔除隐私项）。"
                    textSize = 10.8f
                    setTextColor(palette.textSecondary)
                    setPadding(0, 0, 0, dpPx(9))
                })

                val inputRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val codeInput = EditText(activity).apply {
                    hint = "粘贴 DX2-... 或 DX1-... 口令（留空读剪贴板）"
                    textSize = 12f
                    setTextColor(palette.textPrimary)
                    setHintTextColor(palette.textSecondary)
                    inputType = InputType.TYPE_CLASS_TEXT
                    isSingleLine = true
                    setPadding(dpPx(10), dpPx(8), dpPx(10), dpPx(8))
                    background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(10).toFloat(), palette.divider, dpPx(1))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dpPx(8)
                    }
                }
                val importBtn = TextView(activity).apply {
                    text = "导入配置"
                    textSize = 12f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.onPrimary)
                    gravity = Gravity.CENTER
                    setPadding(dpPx(12), dpPx(9), dpPx(12), dpPx(9))
                    background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(10).toFloat())
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        var raw = codeInput.text?.toString()?.trim().orEmpty()
                        if (raw.isBlank()) {
                            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString()?.trim().orEmpty()
                            if (raw.isNotBlank()) codeInput.setText(raw)
                        }
                        if (raw.isBlank()) {
                            Toast.makeText(activity, "请先粘贴 DX2- 或 DX1- 配置码", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        val res = DxConfigShareCodec.importCode(raw, cfg)
                        if (res.isSuccess) {
                            val info = res.getOrNull()
                            starterPackSelected = false
                            GlobalBgFeature.registerLiveActivity(activity)
                            for (k in DxConfig.ALL_FEATURE_KEYS) {
                                featureManager.toggleFeature(k, cfg.isFeatureEnabled(k))
                            }
                            GlobalBgFeature.refreshAllLiveActivities(cfg)
                            Toast.makeText(activity, info?.summary ?: "已成功导入配置并实时生效", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(activity, res.exceptionOrNull()?.message ?: "配置码无效", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                inputRow.addView(codeInput)
                inputRow.addView(importBtn)
                codeCard.addView(inputRow)
                bodyContainer.addView(codeCard)
            }

            fun renderStep3() {
                setHeader(
                    DotLineGlyph.CARD,
                    "个人空间 · 课程表导入",
                    "支持拾光仓库 175+ 高校直连"
                )

                val toggleCard = makeCard()
                val tRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val tCol = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dpPx(10)
                    }
                }
                tCol.addView(TextView(activity).apply {
                    text = "开启「我」页面个人空间"
                    textSize = 13.2f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                })
                tCol.addView(TextView(activity).apply {
                    text = "首页 Banner 同步轮播下节课程与取件提醒"
                    textSize = 10.8f
                    setTextColor(palette.textSecondary)
                    setPadding(0, dpPx(2), 0, 0)
                })
                val meOn = cfg.isMeHubEnabled()
                val swChip = TextView(activity).apply {
                    text = if (meOn) "已开启" else "点击开启"
                    textSize = 11.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(if (meOn) palette.onPrimary else palette.textPrimary)
                    setPadding(dpPx(12), dpPx(6), dpPx(12), dpPx(6))
                    background = if (meOn) {
                        MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(99).toFloat())
                    } else {
                        rippleOutlineBg(palette.secondaryBtnBg, dpPx(99).toFloat(), palette.divider, dpPx(1))
                    }
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        cfg.setMeHubEnabled(!meOn)
                        GlobalBgFeature.refreshAllLiveActivities(cfg)
                        renderStep(3, 0)
                    }
                }
                tRow.addView(tCol)
                tRow.addView(swChip)
                toggleCard.addView(tRow)
                bodyContainer.addView(toggleCard)

                val eduCard = makeCard(active = true)
                eduCard.addView(
                    makeSubPill(
                        text = if (isZygisk) "Zygisk 内置直连" else "LSPosed 桥接推荐",
                        bg = if (isZygisk) palette.primarySoftBg else palette.successBg,
                        fg = if (isZygisk) palette.primary else palette.successText
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dpPx(7) }
                    }
                )
                eduCard.addView(TextView(activity).apply {
                    text = if (isZygisk) "方式 ①  微信内置拾光教务导入" else "方式 ①  DX App 拾光教务桥接"
                    textSize = 13.4f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                })
                eduCard.addView(TextView(activity).apply {
                    text = if (isZygisk) {
                        "无需独立 App！直接在微信内拉起教务 WebView，搜索学校并登录教务系统即可自动解析课表写入本地。"
                    } else {
                        "自动跳转至独立 DX App 教务导入页，支持 175+ 高校教务与 WebVPN 登录解析，完成后自动回传微信。"
                    }
                    textSize = 11f
                    setLineSpacing(dpPx(2).toFloat(), 1f)
                    setTextColor(palette.textSecondary)
                    setPadding(0, dpPx(4), 0, dpPx(10))
                })
                eduCard.addView(
                    makeActionButton(
                        if (isZygisk) "立即拉起内置教务导入" else "打开拾光教务导入课表",
                        primary = true
                    ) {
                        cfg.setMeHubEnabled(true)
                        cfg.setMeHubScheduleEnabled(true)
                        DxInAppEduImporter.launchEduImport(activity, forceInApp = isZygisk) {
                            GlobalBgFeature.refreshAllLiveActivities(cfg)
                        }
                    }
                )
                bodyContainer.addView(eduCard)

                val fileCard = makeCard()
                fileCard.addView(TextView(activity).apply {
                    text = "方式 ②  本地课表文件导入（双版本通用）"
                    textSize = 12.6f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                })
                fileCard.addView(TextView(activity).apply {
                    text = "支持 WakeUp (.wakeup_schedule) 与标准日历 (.ics)"
                    textSize = 10.8f
                    setTextColor(palette.textSecondary)
                    setPadding(0, dpPx(3), 0, dpPx(8))
                })
                fileCard.addView(
                    makeActionButton("选择本地 .wakeup_schedule / .ics 文件", primary = false) {
                        cfg.setMeHubEnabled(true)
                        MePersonalHubEngine.launchScheduleImportPicker(activity) {
                            GlobalBgFeature.refreshAllLiveActivities(cfg)
                        }
                    }
                )
                bodyContainer.addView(fileCard)
            }

            fun renderStep4() {
                setHeader(
                    DotLineGlyph.BELL,
                    "取件码多通道接入",
                    "菜鸟 / 丰巢 / 兔喜 · 顶栏灵动提醒"
                )

                val ch1 = makeCard()
                val ch1Row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                ch1Row.addView(TextView(activity).apply {
                    text = "通道 ①  微信消息 & 剪贴板识别"
                    textSize = 12.8f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                ch1Row.addView(makeSubPill("已就绪", palette.successBg, palette.successText))
                ch1.addView(ch1Row)
                ch1.addView(TextView(activity).apply {
                    text = "自动识别快递服务号通知；也可在个人页直接粘贴短信文本提取。"
                    textSize = 10.8f
                    setTextColor(palette.textSecondary)
                    setPadding(0, dpPx(4), 0, 0)
                })
                bodyContainer.addView(ch1)

                val ch2 = makeCard(active = true)
                val ch2Row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dpPx(5) }
                }
                ch2Row.addView(TextView(activity).apply {
                    text = if (isZygisk) "通道 ②  Zygisk WebUI 短信同步" else "通道 ②  通知使用权自动监听"
                    textSize = 12.8f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                ch2Row.addView(
                    makeSubPill(
                        if (isZygisk) "Root 专属" else "需授权",
                        if (isZygisk) palette.primarySoftBg else palette.secondaryBtnBg,
                        if (isZygisk) palette.primary else palette.textSecondary
                    )
                )
                ch2.addView(ch2Row)
                ch2.addView(TextView(activity).apply {
                    text = if (isZygisk) {
                        "Zygisk 版无需独立 App：可在 Root 管理器中打开 DX WebUI「开关」页开启「取件码自动识别」，后台自动扫描短信箱与通知栏同步至微信。"
                    } else {
                        "打开 DX App「功能」页授予「短信读取权限」与「通知使用权」，手机收到菜鸟、丰巢、驿站取件短信或通知时实时自动同步至微信。"
                    }
                    textSize = 11f
                    setLineSpacing(dpPx(2).toFloat(), 1f)
                    setTextColor(palette.textSecondary)
                    setPadding(0, 0, 0, dpPx(10))
                })
                if (isZygisk) {
                    ch2.addView(TextView(activity).apply {
                        text = "路径：KSU / APatch → DX WebUI → 开关 → 取件码自动识别"
                        textSize = 11f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        gravity = Gravity.CENTER
                        setTextColor(palette.textPrimary)
                        setPadding(dpPx(10), dpPx(9), dpPx(10), dpPx(9))
                        background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(10).toFloat(), palette.divider, dpPx(1))
                    })
                } else {
                    ch2.addView(makeActionButton("前往 DX App 开启短信与通知权限", primary = true) {
                        try {
                            val launch = PersonalDataStore.resolveCompanionLaunchIntent(activity)
                            if (launch != null) {
                                activity.startActivity(launch)
                                return@makeActionButton
                            }
                            activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        } catch (_: Throwable) {
                            Toast.makeText(activity, "请打开 DX App「功能」页授予短信读取与通知使用权", Toast.LENGTH_LONG).show()
                        }
                    })
                }
                bodyContainer.addView(ch2)

                val ch3 = makeCard()
                ch3.addView(TextView(activity).apply {
                    text = "想立刻预览取件码卡片与顶栏提醒？"
                    textSize = 12.2f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                    setPadding(0, 0, 0, dpPx(8))
                })
                ch3.addView(makeActionButton("一键写入模拟取件码（可随时清除）", primary = false) {
                    cfg.setMeHubEnabled(true)
                    val samples = listOf(
                        Triple("6-2-1048", "菜鸟驿站", "菜鸟"),
                        Triple("385912", "丰巢快递柜", "顺丰"),
                        Triple("A-08-219", "妈妈驿站", "圆通")
                    )
                    val pick = samples[(System.currentTimeMillis() / 1000L).toInt().mod(samples.size)]
                    PersonalDataStore.addOrMergePickupCode(
                        activity,
                        code = pick.first,
                        station = pick.second,
                        carrier = pick.third,
                        source = "simulate",
                        rawText = "【${pick.second}】凭取件码 ${pick.first} 领取您的${pick.third}包裹"
                    )
                    GlobalBgFeature.refreshAllLiveActivities(cfg)
                    Toast.makeText(activity, "已模拟写入取件码：${pick.first}（${pick.second}）", Toast.LENGTH_LONG).show()
                })
                bodyContainer.addView(ch3)
            }

            fun renderStep5() {
                setHeader(
                    DotLineGlyph.PRIVACY,
                    "安全防护与启航就绪",
                    "一切配置妥当 · 随时可再次查看"
                )

                val items = listOf(
                    "关闭后自动清理 Hook 与注入痕迹" to "默认已开启。关闭功能或禁用模块时，自动卸载 Hook 并清除临时缓存与注入释放件，降低检测风险。",
                    "主微信 / 分身独立控制（Zygisk）" to "支持在 WebUI 中分别独立控制主微信与工作分身进程是否注入，互不干扰。",
                    "随时重新呼出本新手引导" to "后续想再看一遍？进入「DX 设置 → 系统与关于 → 重新查看新手引导」即可随时重播。"
                )
                for ((t, d) in items) {
                    val card = makeCard()
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.TOP
                    }
                    row.addView(makeCheckboxBadge(true).apply {
                        (layoutParams as LinearLayout.LayoutParams).topMargin = dpPx(2)
                    })
                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(TextView(activity).apply {
                        text = t
                        textSize = 12.8f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(palette.textPrimary)
                    })
                    col.addView(TextView(activity).apply {
                        text = d
                        textSize = 11f
                        setLineSpacing(dpPx(2).toFloat(), 1f)
                        setTextColor(palette.textSecondary)
                        setPadding(0, dpPx(3), 0, 0)
                    })
                    row.addView(col)
                    card.addView(row)
                    bodyContainer.addView(card)
                }

                bodyContainer.addView(TextView(activity).apply {
                    text = "点击「进入 DX 设置」可继续微调点线主题、强调色与动效"
                    textSize = 11f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(palette.textSecondary)
                    setPadding(dpPx(10), dpPx(9), dpPx(10), dpPx(9))
                    background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
                })
            }

            renderStep = { step: Int, dir: Int ->
                currentStep = step.coerceIn(1, TOTAL_STEPS)
                stepperView.setStep(currentStep)
                skipBtn.visibility = if (currentStep == TOTAL_STEPS) View.INVISIBLE else View.VISIBLE

                bodyContainer.removeAllViews()
                bodyScroll.scrollTo(0, 0)
                when (currentStep) {
                    1 -> renderStep1()
                    2 -> renderStep2()
                    3 -> renderStep3()
                    4 -> renderStep4()
                    5 -> renderStep5()
                }

                if (dir != 0) {
                    bodyContainer.animate().cancel()
                    bodyContainer.alpha = 0f
                    bodyContainer.translationX = dpPx(18).toFloat() * if (dir > 0) 1f else -1f
                    bodyContainer.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setDuration(200L)
                        .setInterpolator(PathInterpolator(0.20f, 0.92f, 0.25f, 1f))
                        .start()
                }

                if (currentStep == 1) {
                    leftBtn.visibility = View.GONE
                    rightBtn.text = "下一步 · 核心设置 →"
                    rightBtn.setOnClickListener {
                        applyStarterPackIfChosen()
                        renderStep(2, +1)
                    }
                } else if (currentStep < TOTAL_STEPS) {
                    leftBtn.visibility = View.VISIBLE
                    leftBtn.text = "← 上一步"
                    leftBtn.setOnClickListener { renderStep(currentStep - 1, -1) }
                    rightBtn.text = when (currentStep) {
                        2 -> "下一步 · 课表 →"
                        3 -> "下一步 · 取件码 →"
                        else -> "下一步 · 完成 →"
                    }
                    rightBtn.setOnClickListener { renderStep(currentStep + 1, +1) }
                } else {
                    leftBtn.visibility = View.VISIBLE
                    leftBtn.text = "直接开始使用"
                    leftBtn.setOnClickListener {
                        val applied = applyStarterPackIfChosen()
                        cfg.setOnboardingCompleted(true)
                        DxLog.i(TAG, "Onboarding completed (direct start, starterApplied=$applied)")
                        dialog.dismiss()
                        if (applied) {
                            Toast.makeText(activity, "点线推荐启航包已生效，欢迎使用 DX", Toast.LENGTH_SHORT).show()
                        }
                    }
                    rightBtn.text = "进入 DX 设置"
                    rightBtn.setOnClickListener {
                        applyStarterPackIfChosen()
                        cfg.setOnboardingCompleted(true)
                        DxLog.i(TAG, "Onboarding completed (opening DX Settings)")
                        dialog.dismiss()
                        DxPanelDialog.show(activity, featureManager)
                    }
                }
            }

            renderStep(1, 0)

            dialog.setContentView(root, ViewGroup.LayoutParams(dialogW, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (!canShowDialogOnActivity(activity)) return
            showingDialogRef = WeakReference(dialog)
            try {
                dialog.show()
            } catch (e: WindowManager.BadTokenException) {
                showingDialogRef = WeakReference(null)
                DxLog.w(TAG, "Skipped onboarding dialog show due to invalid window token: ${e.message}")
                return
            }
            dialog.window?.apply {
                decorView.setPadding(0, 0, 0, 0)
                setGravity(Gravity.CENTER)
                setLayout(dialogW, ViewGroup.LayoutParams.WRAP_CONTENT)
                setDimAmount(0.68f)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            root.alpha = 0f
            root.scaleX = 0.95f
            root.scaleY = 0.95f
            root.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator(2.0f))
                .start()
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed to show onboarding dialog: ${t.message}", t)
        }
    }

    private fun resolveSafeViewportPx(activity: Activity): Pair<Int, Int> {
        val sysDm = Resources.getSystem().displayMetrics
        val actDm = activity.resources.displayMetrics
        val decor = activity.window?.decorView
        val decorW = decor?.width?.takeIf { it > 0 } ?: Int.MAX_VALUE
        val decorH = decor?.height?.takeIf { it > 0 } ?: Int.MAX_VALUE
        val winW = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                activity.windowManager.currentWindowMetrics.bounds.width().takeIf { it > 0 } ?: Int.MAX_VALUE
            } catch (_: Throwable) {
                Int.MAX_VALUE
            }
        } else {
            Int.MAX_VALUE
        }
        val winH = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                activity.windowManager.currentWindowMetrics.bounds.height().takeIf { it > 0 } ?: Int.MAX_VALUE
            } catch (_: Throwable) {
                Int.MAX_VALUE
            }
        } else {
            Int.MAX_VALUE
        }
        val safeW = minOf(decorW, winW, sysDm.widthPixels, actDm.widthPixels).coerceAtLeast(320)
        val safeH = minOf(decorH, winH, sysDm.heightPixels, actDm.heightPixels).coerceAtLeast(480)
        return safeW to safeH
    }

    private class DotLineStepperView(
        context: Context,
        private val palette: MiuiPalette,
        private val totalSteps: Int
    ) : View(context) {

        private var step: Int = 1
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.RIGHT
        }
        private val capsuleRect = RectF()

        fun setStep(newStep: Int) {
            step = newStep.coerceIn(1, totalSteps)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val dp = resources.displayMetrics.density
            val cy = height / 2f
            val leftStart = 12f * dp
            val rightReserve = 46f * dp
            val trackSpan = (width - leftStart - rightReserve).coerceAtLeast(60f * dp)
            val gap = if (totalSteps > 1) trackSpan / (totalSteps - 1) else 0f

            for (i in 0 until totalSteps - 1) {
                val x1 = leftStart + i * gap
                val x2 = leftStart + (i + 1) * gap
                val completed = i < step - 1
                linePaint.color = if (completed) palette.textPrimary else palette.divider
                linePaint.strokeWidth = (if (completed) 1.8f else 1.2f) * dp
                canvas.drawLine(x1 + 7f * dp, cy, x2 - 7f * dp, cy, linePaint)
            }

            for (i in 0 until totalSteps) {
                val cx = leftStart + i * gap
                val idx = i + 1
                when {
                    idx == step -> {
                        dotPaint.style = Paint.Style.FILL
                        dotPaint.color = palette.textPrimary
                        val halfW = 10f * dp
                        val halfH = 3.5f * dp
                        capsuleRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
                        canvas.drawRoundRect(capsuleRect, halfH, halfH, dotPaint)
                    }
                    idx < step -> {
                        dotPaint.style = Paint.Style.FILL
                        dotPaint.color = palette.textPrimary
                        canvas.drawCircle(cx, cy, 3.6f * dp, dotPaint)
                    }
                    else -> {
                        dotPaint.style = Paint.Style.FILL
                        dotPaint.color = palette.cardBg
                        canvas.drawCircle(cx, cy, 3.6f * dp, dotPaint)
                        dotPaint.style = Paint.Style.STROKE
                        dotPaint.strokeWidth = 1.5f * dp
                        dotPaint.color = palette.textSecondary
                        canvas.drawCircle(cx, cy, 3.6f * dp, dotPaint)
                    }
                }
            }

            textPaint.color = palette.textSecondary
            textPaint.textSize = 11.5f * dp
            val fm = textPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText("$step / $totalSteps", width - 2f * dp, baseline, textPaint)
        }
    }
}
