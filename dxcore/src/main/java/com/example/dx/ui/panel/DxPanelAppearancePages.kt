package com.example.dx.ui.panel

import android.graphics.Outline
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.ApplyResult
import com.example.dx.feature.bubbleTheme.BubbleThemeFeature
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.feature.globalBg.MaterialMonetPalette
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.components.DotLineSonnerHost
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.infra.ChatInputEffectsEngine
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.ui.panel.DxPanelDialog.DOTLINE_PHILOSOPHY
import com.example.dx.ui.panel.DxPanelDialog.Page

internal fun DxPanelSession.renderAppearancePage() {
    val cfg = featureManager.config
    val hasCustom = GlobalBgFeature.hasCustomWallpaper(cfg, featureManager.reportDir)
    val curPatStyle = cfg.getCanvasPatternStyle()
    val patLabel = com.example.dx.feature.globalBg.DotLinePatternRenderer.STYLE_OPTIONS
        .firstOrNull { it.id == curPatStyle }?.label ?: "几何"

    val masterCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(14), dpPx(11), dpPx(14), dpPx(11))
    }
    val masterRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val masterText = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    masterText.addView(TextView(activity).apply {
        text = "启用点线 UI 界面美化"
        textSize = 15f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    masterText.addView(TextView(activity).apply {
        text = DOTLINE_PHILOSOPHY
        textSize = 11f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(2), dpPx(10), 0)
    })
    masterRow.addView(masterText)
    masterRow.addView(MiuiSwitchView(activity, palette).apply {
        isChecked = cfg.isFeatureEnabled("global_bg")
        onCheckedChangeListener = { checked ->
            switchAnimLockUntilMs = android.os.SystemClock.uptimeMillis() + 305L
            GlobalBgFeature.registerLiveActivity(activity)
            val res = featureManager.toggleFeature("global_bg", checked)
            val msg = when (res) {
                is ApplyResult.Applied -> if (res.hookCount > 0) "点线 UI 已开启" else "点线 UI 空挂钩异常(0 hooks)"
                is ApplyResult.SkippedDisabled -> "点线 UI 已关闭"
                is ApplyResult.SkippedMissingRequired -> "启用失败：请先在「关于DX」页检查或扫描 DEX 库"
                is ApplyResult.Failed -> "异常已保护关闭：${res.reason}"
            }
            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            renderAll()
        }
    })
    masterCard.addView(masterRow)
    masterCard.addView(View(activity).apply {
        setBackgroundColor(palette.divider)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            1.coerceAtLeast(dpPx(1) / 2)
        ).apply { topMargin = dpPx(10); bottomMargin = dpPx(10) }
    })
    val filterBarRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val filterBarText = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    filterBarText.addView(TextView(activity).apply {
        text = "首页聊天分类标签栏"
        textSize = 14.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    filterBarText.addView(TextView(activity).apply {
        text = "首页顶栏下方显示「全部 / 群聊 / 好友 / 公众号 / 未读」快捷筛选胶囊"
        textSize = 11f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(2), dpPx(10), 0)
    })
    filterBarRow.addView(filterBarText)
    filterBarRow.addView(MiuiSwitchView(activity, palette).apply {
        isChecked = cfg.isHomeFilterBarEnabled()
        onCheckedChangeListener = { enabled ->
            GlobalBgFeature.registerLiveActivity(activity)
            cfg.setHomeFilterBarEnabled(enabled)
            GlobalBgFeature.refreshHomeFilterBarNow()
            showSonner(
                if (enabled) "已开启首页聊天分类标签栏" else "已隐藏首页聊天分类标签栏",
                DotLineSonnerHost.Tone.SUCCESS
            )
        }
    })
    masterCard.addView(filterBarRow)
    contentBox.addView(masterCard)

    // Lumen 主题入口：直接放在外观主页顶层，避免用户找不到（原入口在「聊天视觉」子页）
    addFeatureGroupCard("Lumen 浅色毛玻璃主题", listOf("lumen_theme"))

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "外观与视觉分组", palette, dpPx))
    val hubCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    hubCard.addView(makeNavRow(
        badgeGlyph = DotLineGlyph.APPEARANCE,
        title = "配色、底纹与壁纸",
        subtitle = "${modeDisplayLabel(cfg, activeScheme)} · ${activeScheme.displayName} · " +
            if (hasCustom) "自定义壁纸(模糊 ${cfg.getWallpaperBlurLevel()}%)" else "几何底纹($patLabel)",
        statusPill = activeScheme.displayName,
        target = Page.APPEARANCE_THEME_WALLPAPER,
        compact = true
    ))
    hubCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val bannerLbl = if (cfg.getBannerStyle() == DxConfig.BANNER_STYLE_CAPSULE) "三胶囊" else "通栏"
    val dockPill = if (cfg.isDockAutoFadeEnabled()) "渐隐 ${cfg.getDockAutoFadeDelaySec()}s" else bannerLbl
    hubCard.addView(makeNavRow(
        badgeGlyph = DotLineGlyph.DISCOVER,
        title = "顶栏 Banner 与底部 Dock",
        subtitle = "三胶囊顶栏、负一屏翻折卡、Dock 布局与静默渐隐（${if (cfg.isDockAutoFadeEnabled()) "开" else "关"}）",
        statusPill = dockPill,
        target = Page.APPEARANCE_CHROME_DOCK,
        compact = true
    ))
    hubCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val customColorOn = cfg.isChatTextColorSelfEnabled() || cfg.isChatTextColorOtherEnabled()
    val chatStylePill = when {
        customColorOn -> "字体色"
        cfg.isChatChromePeekEnabled() -> "透视开"
        else -> "${cfg.getChatCapsuleOpacityPct()}%"
    }
    hubCard.addView(makeNavRow(
        badgeGlyph = DotLineGlyph.CHAT,
        title = "聊天视觉、气泡与字体颜色",
        subtitle = "三胶囊透视、气泡主题、收发自定义字体色、红包样式与聊天动效",
        statusPill = chatStylePill,
        target = Page.APPEARANCE_CHAT_STYLE,
        compact = true
    ))
    hubCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val layoutSub = buildString {
        append("界面 ${cfg.getUiScalePct()}% · 字体 ${cfg.getFontScalePct()}% · ")
        append(if (cfg.isMeAvatarCentered()) "个人页头像居中 · " else "")
        append("圆角 ${cfg.getGlobalCardRadiusDp()}dp")
    }
    hubCard.addView(makeNavRow(
        badgeGlyph = DotLineGlyph.TAGS,
        title = "界面缩放、字体、卡片与个人页居中",
        subtitle = layoutSub,
        statusPill = "${cfg.getUiScalePct()}%",
        target = Page.APPEARANCE_LAYOUT_FONT,
        compact = true
    ))
    contentBox.addView(hubCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "快捷操作", palette, dpPx))
    val quickCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val resetRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
    }
    resetRow.addView(MiuiWidgets.makeChip(
        activity, "前往主题类", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
    ) {
        navigateTo(Page.THEME)
    })
    resetRow.addView(MiuiWidgets.makeChip(
        activity, "恢复默认视觉参数", selected = false, palette = palette, dpPx = dpPx
    ) {
        cfg.setChatCardMarginXPct(6)
        cfg.setChatCardGapYPct(5)
        cfg.setChatCardRadiusMode(1)
        cfg.setGlobalCardRadiusDp(18)
        cfg.setDotLineStrokeLevel(1)
        cfg.setMomentsCardOpacityPct(88)
        cfg.setUiScalePct(100)
        cfg.setFontScalePct(100)
        cfg.setMeAvatarCentered(false)
        cfg.setChatTextColorSelfEnabled(false)
        cfg.setChatTextColorOtherEnabled(false)
        cfg.setPinnedStarEnabled(true)
        cfg.setDotLineCanvasGridEnabled(true)
        cfg.resetBannerDockDiyDefaults()
        DxFontManager.onFontScaleChanged(100, root)
        BubbleThemeFeature.refreshChatTextColors()
        MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
        GlobalBgFeature.refreshAllLiveActivities(cfg)
        showSonner("已恢复默认点线、缩放与顶底栏视觉参数", DotLineSonnerHost.Tone.SUCCESS)
        renderAll()
    })
    quickCard.addView(resetRow)
    contentBox.addView(quickCard)
}

internal fun DxPanelSession.renderAppearanceThemeWallpaperPage() {
    val cfg = featureManager.config
    val curAccentId = cfg.getDotLineAccent()
    val curMode = cfg.getGlobalBgMonetMode()

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "明暗模式与点线强调色", palette, dpPx))
    val colorCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(14), dpPx(16), dpPx(12))
    }
    colorCard.addView(TextView(activity).apply {
        text = "明暗模式"
        textSize = 13f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textSecondary)
        setPadding(0, 0, 0, dpPx(8))
    })
    val modeRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, 0, 0, dpPx(14))
    }
    for ((modeId, label) in listOf(
        DxConfig.MONET_MODE_LIGHT to "浅色点线",
        DxConfig.MONET_MODE_DARK to "深色点线",
        DxConfig.MONET_MODE_AUTO to "跟随系统"
    )) {
        modeRow.addView(MiuiWidgets.makeChip(
            activity, label, selected = (curMode == modeId), palette = palette, dpPx = dpPx,
            solidPrimary = (curMode == modeId)
        ) {
            GlobalBgFeature.registerLiveActivity(activity)
            cfg.setGlobalBgMonetMode(modeId)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            renderAll()
        })
    }
    colorCard.addView(modeRow)

    colorCard.addView(TextView(activity).apply {
        text = "点线强调色（按钮与激活态）"
        textSize = 13f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textSecondary)
        setPadding(0, 0, 0, dpPx(8))
    })
    for (rowChunk in MaterialMonetPalette.PRESETS.chunked(3)) {
        val palRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dpPx(8))
        }
        rowChunk.forEachIndexed { idx, preset ->
            val swatch = MaterialMonetPalette.resolveSwatch(activity, preset.id)
            val selected = curAccentId == preset.id
            val chip = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(10), dpPx(7), dpPx(10), dpPx(7))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginEnd = if (idx < rowChunk.lastIndex) dpPx(7) else 0 }
                background = MiuiWidgets.roundedBg(
                    if (selected) palette.primary else palette.secondaryBtnBg,
                    dpPx(14).toFloat(),
                    if (selected) palette.primary else palette.divider,
                    dpPx(1)
                )
                addView(View(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(dpPx(11), dpPx(11)).apply {
                        marginEnd = dpPx(6)
                    }
                    background = MiuiWidgets.roundedBg(
                        swatch,
                        dpPx(6).toFloat(),
                        if (selected) 0xCCFFFFFF.toInt() else 0x44000000,
                        dpPx(1)
                    )
                })
                addView(TextView(activity).apply {
                    text = preset.label
                    textSize = 11.5f
                    maxLines = 1
                    setTypeface(Typeface.DEFAULT, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (selected) palette.onPrimary else palette.textPrimary)
                })
                setOnClickListener {
                    GlobalBgFeature.registerLiveActivity(activity)
                    cfg.setDotLineAccent(preset.id)
                    GlobalBgFeature.refreshAllLiveActivities(cfg)
                    renderAll()
                }
            }
            palRow.addView(chip)
        }
        colorCard.addView(palRow)
    }

    val isCustomRgbSel = curAccentId == DxConfig.ACCENT_CUSTOM_RGB
    val curCustomRgb = cfg.getDotLineCustomAccentRgb()
    val curHex = MaterialMonetPalette.formatHex(curCustomRgb)
    val rgbRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(12), dpPx(9), dpPx(12), dpPx(9))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dpPx(2) }
        background = MiuiWidgets.roundedBg(
            if (isCustomRgbSel) palette.primarySoftBg else palette.secondaryBtnBg,
            dpPx(14).toFloat(),
            if (isCustomRgbSel) palette.primary else palette.divider,
            dpPx(1)
        )
        isClickable = true
        isFocusable = true
        attachPressFeedback(this, 0.98f)
        setOnClickListener {
            showRgbAccentPickerDialog(activity, cfg, palette, dpPx) {
                GlobalBgFeature.registerLiveActivity(activity)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            }
        }
    }
    rgbRow.addView(View(activity).apply {
        layoutParams = LinearLayout.LayoutParams(dpPx(18), dpPx(18)).apply { marginEnd = dpPx(9) }
        background = MiuiWidgets.roundedBg(curCustomRgb, dpPx(9).toFloat(), 0x55000000, dpPx(1))
    })
    rgbRow.addView(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        addView(TextView(activity).apply {
            text = if (isCustomRgbSel) "自定义 RGB 强调色 · 已启用" else "自定义 RGB 调色板 / 输入 #色号"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(if (isCustomRgbSel) palette.primary else palette.textPrimary)
        })
        addView(TextView(activity).apply {
            text = "当前色号 $curHex · 支持 R/G/B 滑块与十六进制代码"
            textSize = 11f
            setTextColor(palette.textSecondary)
        })
    })
    rgbRow.addView(TextView(activity).apply {
        text = "调色"
        textSize = 11.8f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.onPrimary)
        setPadding(dpPx(11), dpPx(5), dpPx(11), dpPx(5))
        background = MiuiWidgets.roundedBg(palette.primary, dpPx(10).toFloat())
    })
    colorCard.addView(rgbRow)
    contentBox.addView(colorCard)

    val hasCustom = GlobalBgFeature.hasCustomWallpaper(cfg, featureManager.reportDir)
    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "几何底纹（免重载热切换）", palette, dpPx))
    val patCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(12))
    }
    val curPatStyle = cfg.getCanvasPatternStyle()
    val curPatTint = cfg.getCanvasPatternTintPreset()
    patCard.addView(TextView(activity).apply {
        text = "壁纸纹理"
        textSize = 14f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        setPadding(0, 0, 0, dpPx(8))
    })
    val hotApplyPattern: () -> Unit = {
        if (GlobalBgFeature.hasCustomWallpaper(cfg, featureManager.reportDir)) {
            GlobalBgFeature.clearCustomWallpaper(cfg, featureManager.reportDir)
        } else if (cfg.isFeatureEnabled("global_bg")) {
            GlobalBgFeature.refreshAllLiveActivities(cfg)
        }
        val liveSpec = com.example.dx.feature.globalBg.DotLinePatternRenderer.buildSpec(
            cfg, activeScheme, activeScheme.isDark, dp
        )
        root.background = MiuiWidgets.monetSheetBg(
            bitmap = null,
            fallbackColor = activeScheme.canvasSurface,
            radiusPx = 0f,
            patternSpec = liveSpec,
            dp = dp
        )
    }
    for (rowOpts in com.example.dx.feature.globalBg.DotLinePatternRenderer.STYLE_OPTIONS.chunked(3)) {
        val pRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(6) }
        }
        for (opt in rowOpts) {
            val isSel = !hasCustom && curPatStyle == opt.id
            val chip = MiuiWidgets.makeChip(
                activity, opt.label, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
            ) {
                cfg.setCanvasPatternStyle(opt.id)
                hotApplyPattern()
                renderAll()
            }
            chip.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpPx(6)
            }
            pRow.addView(chip)
        }
        patCard.addView(pRow)
    }

    if (curPatStyle != DxConfig.PATTERN_NONE) {
        patCard.addView(TextView(activity).apply {
            text = "底纹与画布色调"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, dpPx(8), 0, dpPx(6))
        })
        for (rowTints in com.example.dx.feature.globalBg.DotLinePatternRenderer.TINT_OPTIONS.chunked(3)) {
            val tRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(6) }
            }
            for (opt in rowTints) {
                val isSel = curPatTint == opt.id
                val chip = MiuiWidgets.makeChip(
                    activity, opt.label, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
                ) {
                    cfg.setCanvasPatternTintPreset(opt.id)
                    if (opt.id != DxConfig.PATTERN_TINT_NEUTRAL && cfg.getCanvasPatternSaturationPct() == 0) {
                        cfg.setCanvasPatternSaturationPct(45)
                    }
                    hotApplyPattern()
                    renderAll()
                }
                chip.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dpPx(6)
                }
                tRow.addView(chip)
            }
            patCard.addView(tRow)
        }

        fun addDiySlider(
            title: String,
            minVal: Int,
            maxVal: Int,
            initVal: Int,
            unitSuffix: String,
            onUpdate: (Int) -> Unit
        ) {
            val rowHeader = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dpPx(8), 0, dpPx(2))
            }
            rowHeader.addView(TextView(activity).apply {
                text = title
                textSize = 13f
                setTextColor(palette.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val valTv = TextView(activity).apply {
                text = "$initVal$unitSuffix"
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.primary)
            }
            rowHeader.addView(valTv)
            patCard.addView(rowHeader)
            var lastPatRefreshMs = 0L
            patCard.addView(SeekBar(activity).apply {
                max = (maxVal - minVal).coerceAtLeast(1)
                progress = (initVal - minVal).coerceIn(0, max)
                configureDialogSeekBar(this, palette.primary, palette.divider, dpPx)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dpPx(40)
                ).apply { bottomMargin = dpPx(2) }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = (minVal + p).coerceIn(minVal, maxVal)
                        valTv.text = "$v$unitSuffix"
                        if (fromUser) {
                            onUpdate(v)
                            val now = android.os.SystemClock.uptimeMillis()
                            if (now - lastPatRefreshMs >= 45L) {
                                lastPatRefreshMs = now
                                hotApplyPattern()
                            }
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        val v = (minVal + (sb?.progress ?: 0)).coerceIn(minVal, maxVal)
                        valTv.text = "$v$unitSuffix"
                        onUpdate(v)
                        hotApplyPattern()
                    }
                })
            })
        }

        addDiySlider("图案大小 / 间距", 35, 250, cfg.getCanvasPatternScalePct(), "%") {
            cfg.setCanvasPatternScalePct(it)
        }
        addDiySlider("线条 / 点阵粗细", 35, 250, cfg.getCanvasPatternWeightPct(), "%") {
            cfg.setCanvasPatternWeightPct(it)
        }
        addDiySlider("底纹浓度 / 对比度", 0, 100, cfg.getCanvasPatternOpacityPct(), "%") {
            cfg.setCanvasPatternOpacityPct(it)
        }
        addDiySlider("色彩饱和度", 0, 100, cfg.getCanvasPatternSaturationPct(), "%") {
            cfg.setCanvasPatternSaturationPct(it)
        }
    }
    contentBox.addView(patCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "自定义相册壁纸", palette, dpPx))
    val customCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(14), dpPx(16), dpPx(14))
    }
    val customInfoRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dpPx(12))
    }
    val thumbBmp = if (hasCustom) {
        GlobalBgFeature.loadCustomWallpaperThumbnail(cfg, featureManager.reportDir)
    } else null
    if (thumbBmp != null) {
        customInfoRow.addView(ImageView(activity).apply {
            setImageBitmap(thumbBmp)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dpPx(12).toFloat())
                }
            }
            layoutParams = LinearLayout.LayoutParams(dpPx(54), dpPx(72)).apply {
                marginEnd = dpPx(12)
            }
        })
    }
    customInfoRow.addView(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        addView(TextView(activity).apply {
            text = if (hasCustom) "已启用自定义壁纸" else "纯净点线画布"
            textSize = 14.2f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
        })
    })
    customCard.addView(customInfoRow)

    val customBtnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    customBtnRow.addView(TextView(activity).apply {
        text = if (hasCustom) "更换壁纸" else "从相册选择壁纸"
        textSize = 13f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.onPrimary)
        gravity = Gravity.CENTER
        setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
        background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(14).toFloat())
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener {
            GlobalBgFeature.registerLiveActivity(activity)
            GlobalBgFeature.launchCustomWallpaperPicker(activity, cfg, featureManager.reportDir) {
                renderAll()
            }
        }
    })
    if (hasCustom) {
        customBtnRow.addView(TextView(activity).apply {
            text = "恢复纯色"
            textSize = 13f
            setTextColor(if (activeScheme.isDark) 0xFFFF6B6B.toInt() else 0xFFD93025.toInt())
            gravity = Gravity.CENTER
            setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
            background = MiuiWidgets.rippleRoundedBg(palette.secondaryBtnBg, palette.ripple, dpPx(14).toFloat())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dpPx(8)
            }
            setOnClickListener {
                GlobalBgFeature.clearCustomWallpaper(cfg, featureManager.reportDir)
                Toast.makeText(activity, "已清除壁纸，恢复纯净点线底色", Toast.LENGTH_SHORT).show()
                renderAll()
            }
        })
    }
    customCard.addView(customBtnRow)
    contentBox.addView(customCard)

    if (hasCustom) {
        val blurCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
        blurCard.addView(buildWallpaperBlurSliderSection(cfg))
        blurCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        addLiveDiySlider(cfg, blurCard, "壁纸柔雾遮罩", 0, 95, cfg.getGlobalBgVeilPercent(), "%") {
            cfg.setGlobalBgVeilPercent(it)
        }
        blurCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        blurCard.addView(
            buildToggleRow(
                title = "壁纸上下边缘柔和渐隐",
                checked = cfg.isWallpaperEdgeScrimEnabled()
            ) { enabled ->
                cfg.setWallpaperEdgeScrimEnabled(enabled)
                if (cfg.isFeatureEnabled("global_bg")) {
                    GlobalBgFeature.refreshAllLiveActivities(cfg)
                }
            }
        )
        contentBox.addView(blurCard)
    }
}

internal fun DxPanelSession.renderAppearanceLayoutFontPage() {
    val cfg = featureManager.config
    var fontPreviewTv: TextView? = null

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "全局界面缩放与字体大小（独立调节）", palette, dpPx))
    val scaleCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)

    val uiPresets = listOf(90 to "90%", 100 to "100%", 110 to "110%", 120 to "120%")
    val uiScalePresetRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(14), 0, dpPx(14), dpPx(10))
    }
    var lastUiScaleLiveMs = 0L
    lateinit var uiScaleSeekBar: SeekBar
    lateinit var rebuildUiScaleChips: (Int) -> Unit

    fun applyUiScaleChange(pct: Int, forceLive: Boolean) {
        val clamped = pct.coerceIn(80, 125)
        cfg.setUiScalePct(clamped)
        val now = android.os.SystemClock.uptimeMillis()
        if (forceLive || now - lastUiScaleLiveMs >= 55L) {
            lastUiScaleLiveMs = now
            GlobalBgFeature.registerLiveActivity(activity)
            MePersonalHubEngine.registerActivity(activity)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
        }
    }

    rebuildUiScaleChips = { activePct ->
        uiScalePresetRow.removeAllViews()
        uiPresets.forEachIndexed { idx, (pctVal, sLabel) ->
            val isSel = kotlin.math.abs(activePct - pctVal) <= 2
            val chip = MiuiWidgets.makeChip(
                activity, sLabel, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
            ) {
                uiScaleSeekBar.progress = (pctVal - 80).coerceIn(0, uiScaleSeekBar.max)
                applyUiScaleChange(pctVal, forceLive = true)
                rebuildUiScaleChips(pctVal)
            }.apply {
                maxLines = 1
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 11.5f
                setPadding(dpPx(6), dpPx(6), dpPx(6), dpPx(6))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginEnd = if (idx < uiPresets.lastIndex) dpPx(6) else 0
                }
            }
            uiScalePresetRow.addView(chip)
        }
    }

    uiScaleSeekBar = addLiveDiySlider(
        cfg = cfg,
        host = scaleCard,
        title = "全局界面缩放",
        subtitle = "仅缩放顶栏、底栏、卡片、头像与胶囊的几何尺寸，不改变文字字号",
        minVal = 80,
        maxVal = 125,
        initVal = cfg.getUiScalePct(),
        unitSuffix = "%",
        autoRefreshGlobalBg = false,
        onCommit = { pct ->
            applyUiScaleChange(pct, forceLive = true)
            rebuildUiScaleChips(pct)
        }
    ) { pct ->
        applyUiScaleChange(pct, forceLive = false)
    }
    rebuildUiScaleChips(cfg.getUiScalePct())
    scaleCard.addView(uiScalePresetRow)
    scaleCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val fontPresets = listOf(88 to "88%", 100 to "100%", 112 to "112%", 124 to "124%")
    val fontScaleRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(14), 0, dpPx(14), dpPx(10))
    }
    var lastFontScaleLiveMs = 0L
    lateinit var fontScaleSeekBar: SeekBar
    lateinit var rebuildFontScaleChips: (Int) -> Unit

    fun applyFontScaleChange(pct: Int, forceLive: Boolean) {
        val clamped = pct.coerceIn(80, 130)
        cfg.setFontScalePct(clamped)
        fontPreviewTv?.textSize = 12.5f * (clamped / 100f)
        val now = android.os.SystemClock.uptimeMillis()
        if (forceLive || now - lastFontScaleLiveMs >= 55L) {
            lastFontScaleLiveMs = now
            DxFontManager.onFontScaleChanged(clamped, root)
        }
    }

    rebuildFontScaleChips = { activePct ->
        fontScaleRow.removeAllViews()
        fontPresets.forEachIndexed { idx, (pctVal, fLabel) ->
            val isSel = kotlin.math.abs(activePct - pctVal) <= 2
            val chip = MiuiWidgets.makeChip(
                activity, fLabel, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
            ) {
                fontScaleSeekBar.progress = (pctVal - 80).coerceIn(0, fontScaleSeekBar.max)
                applyFontScaleChange(pctVal, forceLive = true)
                rebuildFontScaleChips(pctVal)
            }.apply {
                maxLines = 1
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 11.5f
                setPadding(dpPx(6), dpPx(6), dpPx(6), dpPx(6))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginEnd = if (idx < fontPresets.lastIndex) dpPx(6) else 0
                }
            }
            fontScaleRow.addView(chip)
        }
    }

    fontScaleSeekBar = addLiveDiySlider(
        cfg = cfg,
        host = scaleCard,
        title = "全局字体大小",
        subtitle = "仅缩放微信内文字字号，不改变卡片与图标的界面尺寸",
        minVal = 80,
        maxVal = 130,
        initVal = cfg.getFontScalePct(),
        unitSuffix = "%",
        autoRefreshGlobalBg = false,
        onCommit = { pct ->
            applyFontScaleChange(pct, forceLive = true)
            rebuildFontScaleChips(pct)
        }
    ) { pct ->
        applyFontScaleChange(pct, forceLive = false)
    }
    rebuildFontScaleChips(cfg.getFontScalePct())
    scaleCard.addView(fontScaleRow)
    contentBox.addView(scaleCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "个人页视觉排布", palette, dpPx))
    val meLayoutCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    meLayoutCard.addView(
        buildToggleRow(
            title = "个人页头像居中排布",
            subtitle = "将「我」页面顶部头像、昵称与微信号居中对齐并优化卡片间距",
            checked = cfg.isMeAvatarCentered()
        ) { centered ->
            cfg.setMeAvatarCentered(centered)
            MePersonalHubEngine.registerActivity(activity)
            MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
            if (cfg.isFeatureEnabled("global_bg")) {
                GlobalBgFeature.refreshAllLiveActivities(cfg)
            }
            showSonner(
                if (centered) "已开启个人页头像居中" else "已恢复个人页默认左对齐",
                DotLineSonnerHost.Tone.SUCCESS
            )
        }
    )
    contentBox.addView(meLayoutCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "全局字体管理", palette, dpPx))
    val curFont = cfg.getAppFontStyle()
    val fontCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(12))
    }
    val fontHeader = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dpPx(8))
    }
    fontHeader.addView(TextView(activity).apply {
        text = "字体样式"
        textSize = 14.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    fontHeader.addView(TextView(activity).apply {
        text = "点线 UI · 13:37"
        textSize = 12.5f * cfg.fontScaleFactor()
        setTextColor(palette.primary)
        DxFontManager.markSkipFontScale(this)
        DxFontManager.resolveTypeface(curFont)?.let { typeface = it }
        fontPreviewTv = this
    })
    fontCard.addView(fontHeader)

    val isDefaultSel = curFont == DxConfig.FONT_DEFAULT
    val defaultRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(7) }
    }
    defaultRow.addView(
        MiuiWidgets.makeChip(
            activity, "系统默认字体", isDefaultSel, palette, dpPx, solidPrimary = isDefaultSel
        ) {
            cfg.setAppFontStyle(DxConfig.FONT_DEFAULT)
            DxFontManager.onFontSettingChanged(DxConfig.FONT_DEFAULT, root)
            if (cfg.isFeatureEnabled("global_bg")) {
                GlobalBgFeature.refreshAllLiveActivities(cfg)
            }
            showSonner("已切换为系统默认字体", DotLineSonnerHost.Tone.SUCCESS)
            renderAll()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    )
    fontCard.addView(defaultRow)

    val savedFonts = DxFontManager.listSavedCustomFonts(activity)
    if (savedFonts.isNotEmpty()) {
        fontCard.addView(TextView(activity).apply {
            text = "已导入字体库（点击切换，长按删除）"
            textSize = 11.5f
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(6), 0, dpPx(6))
        })
        for (rowFonts in savedFonts.chunked(2)) {
            val cfRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(7) }
            }
            rowFonts.forEachIndexed { idx, sf ->
                val isSel = curFont == sf.styleId
                val chip = MiuiWidgets.makeChip(
                    activity, sf.displayName, isSel, palette, dpPx, solidPrimary = isSel
                ) {
                    cfg.setAppFontStyle(sf.styleId)
                    DxFontManager.onFontSettingChanged(sf.styleId, root)
                    if (cfg.isFeatureEnabled("global_bg")) {
                        GlobalBgFeature.refreshAllLiveActivities(cfg)
                    }
                    Toast.makeText(activity, "已切换自定义字体：${sf.displayName}", Toast.LENGTH_SHORT).show()
                    renderAll()
                }
                chip.setOnLongClickListener {
                    if (DxFontManager.deleteCustomFont(sf.styleId, activity)) {
                        Toast.makeText(activity, "已删除字体：${sf.displayName}", Toast.LENGTH_SHORT).show()
                        renderAll()
                    }
                    true
                }
                chip.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx == 0 && rowFonts.size > 1) marginEnd = dpPx(8)
                }
                DxFontManager.resolveTypeface(sf.styleId)?.let { tf -> chip.typeface = tf }
                cfRow.addView(chip)
            }
            fontCard.addView(cfRow)
        }
    }

    val importFontBtn = TextView(activity).apply {
        text = "导入自定义字体 (.ttf / .otf)"
        textSize = 13f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(palette.onPrimary)
        setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
        background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(13).toFloat())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dpPx(6) }
        isClickable = true
        isFocusable = true
        attachPressFeedback(this, 0.96f)
        setOnClickListener {
            GlobalBgFeature.registerLiveActivity(activity)
            GlobalBgFeature.launchCustomFontPicker(activity, cfg) {
                renderAll()
            }
        }
    }
    fontCard.addView(importFontBtn)
    contentBox.addView(fontCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "全局卡片、线条与头像", palette, dpPx))
    val frameCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val strokeRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(12))
    }
    strokeRow.addView(TextView(activity).apply {
        text = "卡片线条强度"
        textSize = 15f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    val curStroke = cfg.getDotLineStrokeLevel()
    for ((lvl, label) in listOf(0 to "极细", 1 to "标准", 2 to "清晰")) {
        strokeRow.addView(MiuiWidgets.makeChip(
            activity, label, selected = (curStroke == lvl), palette = palette, dpPx = dpPx,
            solidPrimary = (curStroke == lvl)
        ) {
            cfg.setDotLineStrokeLevel(lvl)
            if (cfg.isFeatureEnabled("global_bg")) {
                GlobalBgFeature.refreshAllLiveActivities(cfg)
            }
            renderAll()
        })
    }
    frameCard.addView(strokeRow)
    frameCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    frameCard.addView(buildCardOpacitySliderBox(cfg))
    frameCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, frameCard, "全局卡片圆角半径", 0, 36, cfg.getGlobalCardRadiusDp(), "dp") {
        cfg.setGlobalCardRadiusDp(it)
        MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
    }
    frameCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, frameCard, "全局头像圆角弧度（50%=纯圆）", 0, 50, cfg.getGlobalAvatarRadiusPct(), "%") {
        cfg.setGlobalAvatarRadiusPct(it)
    }
    val avPresetRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), 0, dpPx(16), dpPx(10))
    }
    val curAvPct = cfg.getGlobalAvatarRadiusPct()
    for ((pctVal, avLabel) in listOf(50 to "纯圆", 28 to "超椭圆", 14 to "微圆", 0 to "方角")) {
        avPresetRow.addView(MiuiWidgets.makeChip(
            activity, avLabel, selected = kotlin.math.abs(curAvPct - pctVal) <= 2,
            palette = palette, dpPx = dpPx, solidPrimary = kotlin.math.abs(curAvPct - pctVal) <= 2
        ) {
            cfg.setGlobalAvatarRadiusPct(pctVal)
            if (cfg.isFeatureEnabled("global_bg")) {
                GlobalBgFeature.refreshAllLiveActivities(cfg)
            }
            renderAll()
        })
    }
    frameCard.addView(avPresetRow)
    contentBox.addView(frameCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "首页消息卡片布局", palette, dpPx))
    val layoutCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val curMarginX = cfg.getChatCardMarginXPct()
    layoutCard.addView(makeStepperRow(
        title = "卡片左右边距",
        valueText = "${curMarginX}%",
        canDec = curMarginX > 0,
        canInc = curMarginX < 18,
        onDec = {
            cfg.setChatCardMarginXPct(curMarginX - 1)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            renderAll()
        },
        onInc = {
            cfg.setChatCardMarginXPct(curMarginX + 1)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            renderAll()
        }
    ))
    layoutCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    val curGapY = cfg.getChatCardGapYPct()
    layoutCard.addView(makeStepperRow(
        title = "卡片上下间隔",
        valueText = "${curGapY}级",
        canDec = curGapY > 0,
        canInc = curGapY < 16,
        onDec = {
            cfg.setChatCardGapYPct(curGapY - 1)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            renderAll()
        },
        onInc = {
            cfg.setChatCardGapYPct(curGapY + 1)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            renderAll()
        }
    ))
    layoutCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    val radRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
    }
    radRow.addView(TextView(activity).apply {
        text = "卡片圆角预设"
        textSize = 14.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    val curRad = cfg.getChatCardRadiusMode()
    for ((rm, label) in listOf(0 to "小", 1 to "标准", 2 to "大")) {
        radRow.addView(MiuiWidgets.makeChip(
            activity, label, selected = (curRad == rm), palette = palette, dpPx = dpPx,
            solidPrimary = (curRad == rm)
        ) {
            cfg.setChatCardRadiusMode(rm)
            cfg.setGlobalCardRadiusDp(when (rm) { 0 -> 12; 2 -> 24; else -> 18 })
            MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            renderAll()
        })
    }
    layoutCard.addView(radRow)
    layoutCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    layoutCard.addView(
        buildToggleRow(
            title = "置顶聊天金色星标",
            checked = cfg.isPinnedStarEnabled()
        ) { checked ->
            cfg.setPinnedStarEnabled(checked)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
        }
    )
    contentBox.addView(layoutCard)
}

internal fun DxPanelSession.renderAppearanceChromeDockPage() {
    val cfg = featureManager.config
    val isLeftHanded = cfg.isGlobalBgLeftHanded()

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "首页顶栏 Banner 与灵动提醒", palette, dpPx))
    val weatherCardCfg = MiuiWidgets.makeGroupCard(activity, palette, dpPx)

    val bStyleRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(10))
    }
    bStyleRow.addView(TextView(activity).apply {
        text = "顶栏样式"
        textSize = 14.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    val curBannerStyle = cfg.getBannerStyle()
    for ((stId, stLabel) in listOf(
        DxConfig.BANNER_STYLE_BAR to "经典通栏",
        DxConfig.BANNER_STYLE_CAPSULE to "独立三胶囊"
    )) {
        bStyleRow.addView(MiuiWidgets.makeChip(
            activity, stLabel, selected = curBannerStyle == stId, palette = palette, dpPx = dpPx,
            solidPrimary = curBannerStyle == stId
        ) {
            cfg.setBannerStyle(stId)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            showSonner("顶栏已切换为「$stLabel」", DotLineSonnerHost.Tone.SUCCESS)
            renderAll()
        })
    }
    weatherCardCfg.addView(bStyleRow)
    weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, weatherCardCfg, "顶栏垂直位置微调", -48, 64, cfg.getBannerOffsetYDp(), "dp", signedPrefix = true) {
        cfg.setBannerOffsetYDp(it)
    }
    weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, weatherCardCfg, "顶栏高度大小", 60, 160, cfg.getBannerHeightPct(), "%") {
        cfg.setBannerHeightPct(it)
    }
    weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, weatherCardCfg, "顶栏内部元素缩放", 60, 140, cfg.getBannerScalePct(), "%") {
        cfg.setBannerScalePct(it)
    }
    if (curBannerStyle == DxConfig.BANNER_STYLE_CAPSULE) {
        weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        weatherCardCfg.addView(TextView(activity).apply {
            text = "三胶囊样式精调"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.primary)
            setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(2))
        })
        addLiveDiySlider(cfg, weatherCardCfg, "中央信息胶囊高度", 24, 72, cfg.getBannerCapsuleHeightDp(), "dp") {
            cfg.setBannerCapsuleHeightDp(it)
        }
        weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        addLiveDiySlider(cfg, weatherCardCfg, "三胶囊圆角弧度", 0, 50, cfg.getBannerCapsuleRadiusPct(), "%") {
            cfg.setBannerCapsuleRadiusPct(it)
        }
        weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        addLiveDiySlider(cfg, weatherCardCfg, "三胶囊背景不透明度", 0, 100, cfg.getBannerCapsuleOpacityPct(), "%") {
            cfg.setBannerCapsuleOpacityPct(it)
        }
        weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        addLiveDiySlider(cfg, weatherCardCfg, "三胶囊横向间距", 0, 32, cfg.getBannerCapsuleGapDp(), "dp") {
            cfg.setBannerCapsuleGapDp(it)
        }
        weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        addLiveDiySlider(cfg, weatherCardCfg, "左右头像与搜索胶囊尺寸", 24, 68, cfg.getBannerCapsuleSideSizeDp(), "dp") {
            cfg.setBannerCapsuleSideSizeDp(it)
        }
        weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        val capStrokeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(16), dpPx(9), dpPx(16), dpPx(10))
        }
        capStrokeRow.addView(TextView(activity).apply {
            text = "三胶囊描边"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val curCapStroke = cfg.getBannerCapsuleStrokeLevel()
        for ((sl, slLabel) in listOf(0 to "无", 1 to "极细", 2 to "标准", 3 to "清晰")) {
            capStrokeRow.addView(MiuiWidgets.makeChip(
                activity, slLabel, selected = curCapStroke == sl, palette = palette, dpPx = dpPx,
                solidPrimary = curCapStroke == sl
            ) {
                cfg.setBannerCapsuleStrokeLevel(sl)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            })
        }
        weatherCardCfg.addView(capStrokeRow)
    }
    weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    weatherCardCfg.addView(
        buildToggleRow(
            title = "首页聊天分类标签栏",
            subtitle = "全部 / 群聊 / 好友 / 公众号 / 未读 · 紧贴顶栏快捷筛选",
            checked = cfg.isHomeFilterBarEnabled()
        ) { checked ->
            GlobalBgFeature.registerLiveActivity(activity)
            cfg.setHomeFilterBarEnabled(checked)
            GlobalBgFeature.refreshHomeFilterBarNow()
            showSonner(
                if (checked) "已开启首页聊天分类标签栏" else "已隐藏首页聊天分类标签栏",
                DotLineSonnerHost.Tone.SUCCESS
            )
        }
    )
    weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    weatherCardCfg.addView(
        buildToggleRow(
            title = "危险天气顶栏滚动提醒",
            subtitle = "3小时防打扰，极端灾害直报",
            checked = cfg.isBannerWeatherAlertEnabled()
        ) { checked ->
            cfg.setBannerWeatherAlertEnabled(checked)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
        }
    )
    weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    val cardModeRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(10))
    }
    cardModeRow.addView(TextView(activity).apply {
        text = "负一屏默认翻折卡片"
        textSize = 14.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    val curCardMode = cfg.getMinusOneCardMode()
    for ((modeId, label) in listOf(
        DxConfig.MINUS_ONE_CARD_WEATHER to "6节点天气",
        DxConfig.MINUS_ONE_CARD_CASHFLOW to "消费曲线"
    )) {
        cardModeRow.addView(MiuiWidgets.makeChip(
            activity,
            label,
            selected = (curCardMode == modeId),
            palette = palette,
            dpPx = dpPx,
            solidPrimary = (curCardMode == modeId)
        ) {
            cfg.setMinusOneCardMode(modeId)
            showSonner("负一屏默认已切换为「$label」", DotLineSonnerHost.Tone.SUCCESS)
            renderAll()
        })
    }
    weatherCardCfg.addView(cardModeRow)
    weatherCardCfg.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    val testAlertWrap = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(14))
    }
    testAlertWrap.addView(TextView(activity).apply {
        text = "测试异常天气滚动提醒（模拟预警 · 滚动两遍）"
        textSize = 13f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(palette.onPrimary)
        setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
        background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(13).toFloat())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        isClickable = true
        isFocusable = true
        attachPressFeedback(this, 0.96f)
        setOnClickListener {
            GlobalBgFeature.triggerBannerWeatherAlertTest(activity)
            Toast.makeText(activity, "已触发异常天气测试提醒，返回首页顶栏即可查看两遍滚动效果", Toast.LENGTH_SHORT).show()
            if (activity.javaClass.simpleName == "LauncherUI" && dialog.isShowing) {
                dialog.dismiss()
            }
        }
    })
    weatherCardCfg.addView(testAlertWrap)
    contentBox.addView(weatherCardCfg)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "底部 Dock 导航栏与静默渐隐", palette, dpPx))
    val handCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val dockAutoFadeOn = cfg.isDockAutoFadeEnabled()
    handCard.addView(
        buildToggleRow(
            title = "Dock 静默自动渐隐",
            subtitle = "首页无交互静默后自动淡出，触摸或滑动后立即唤醒",
            checked = dockAutoFadeOn
        ) { enabled ->
            GlobalBgFeature.registerLiveActivity(activity)
            cfg.setDockAutoFadeEnabled(enabled)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            showSonner(
                if (enabled) "Dock 静默渐隐已开启（${cfg.getDockAutoFadeDelaySec()}s 后淡至 ${cfg.getDockAutoFadeAlphaPct()}%）"
                else "Dock 静默渐隐已关闭",
                DotLineSonnerHost.Tone.SUCCESS
            )
            renderAll()
        }
    )
    if (dockAutoFadeOn) {
        handCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        val curFadeDelay = cfg.getDockAutoFadeDelaySec()
        addLiveDiySlider(cfg, handCard, "静默渐隐延迟秒数", 1, 30, curFadeDelay, "s") { sec ->
            cfg.setDockAutoFadeDelaySec(sec)
        }
        val delayPresetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(16), 0, dpPx(16), dpPx(10))
        }
        for (secVal in listOf(2, 4, 8, 15, 30)) {
            val isSel = curFadeDelay == secVal
            delayPresetRow.addView(MiuiWidgets.makeChip(
                activity, "${secVal}s", selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
            ) {
                cfg.setDockAutoFadeDelaySec(secVal)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            })
        }
        handCard.addView(delayPresetRow)

        handCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        val curFadeAlpha = cfg.getDockAutoFadeAlphaPct()
        addLiveDiySlider(cfg, handCard, "渐隐后透明度（0%=全隐）", 0, 80, curFadeAlpha, "%") { pct ->
            cfg.setDockAutoFadeAlphaPct(pct)
        }
        val alphaPresetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(16), 0, dpPx(16), dpPx(10))
        }
        for ((pctVal, aLabel) in listOf(0 to "全隐 0%", 15 to "极淡 15%", 30 to "轻透 30%", 60 to "半透 60%")) {
            val isSel = kotlin.math.abs(curFadeAlpha - pctVal) <= 2
            alphaPresetRow.addView(MiuiWidgets.makeChip(
                activity, aLabel, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
            ) {
                cfg.setDockAutoFadeAlphaPct(pctVal)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            })
        }
        handCard.addView(alphaPresetRow)
    }
    handCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val dockPlusOn = cfg.isDockPlusButtonEnabled()
    handCard.addView(
        buildToggleRow(
            title = "显示底部独立「+」号按钮",
            checked = dockPlusOn
        ) { enabled ->
            GlobalBgFeature.registerLiveActivity(activity)
            cfg.setDockPlusButtonEnabled(enabled)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            renderAll()
        }
    )
    if (dockPlusOn) {
        handCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        val handRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
        }
        for ((leftFlag, label) in listOf(
            false to "右手模式（+在右）",
            true to "左撇子模式（+在左）"
        )) {
            handRow.addView(MiuiWidgets.makeChip(
                activity, label, selected = (isLeftHanded == leftFlag), palette = palette, dpPx = dpPx,
                solidPrimary = (isLeftHanded == leftFlag)
            ) {
                GlobalBgFeature.registerLiveActivity(activity)
                cfg.setGlobalBgLeftHanded(leftFlag)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            })
        }
        handCard.addView(handRow)
    }
    handCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, handCard, "Dock 底部位置微调", -24, 64, cfg.getDockOffsetYDp(), "dp", signedPrefix = true) {
        cfg.setDockOffsetYDp(it)
    }
    handCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, handCard, "Dock 胶囊高度大小", 38, 88, cfg.getDockHeightDp(), "dp") {
        cfg.setDockHeightDp(it)
    }
    handCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, handCard, "Dock 图标与文字缩放", 65, 135, cfg.getDockScalePct(), "%") {
        cfg.setDockScalePct(it)
    }
    handCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, handCard, "Dock 横向宽度比例", 55, 100, cfg.getDockWidthPct(), "%") {
        cfg.setDockWidthPct(it)
    }
    contentBox.addView(handCard)
}

internal fun DxPanelSession.renderAppearanceChatStylePage() {
    val cfg = featureManager.config

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "聊天顶栏与底栏胶囊", palette, dpPx))
    val chatChromeCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val chatCapOn = cfg.isChatCapsuleChromeEnabled()
    chatChromeCard.addView(
        buildToggleRow(
            title = "聊天页三胶囊顶栏与胶囊底栏",
            subtitle = "独立返回 / 标题 / 更多三胶囊顶栏与悬浮输入底栏",
            checked = chatCapOn
        ) { checked ->
            cfg.setChatCapsuleChromeEnabled(checked)
            GlobalBgFeature.refreshAllLiveActivities(cfg)
            renderAll()
        }
    )
    if (chatCapOn) {
        chatChromeCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        chatChromeCard.addView(
            buildToggleRow(
                title = "透明 Banner 与 Dock 透视聊天内容",
                subtitle = "消息可延伸滚动至顶栏与底栏胶囊下方透视显示（弹起键盘自动避让）",
                checked = cfg.isChatChromePeekEnabled()
            ) { enabled ->
                cfg.setChatChromePeekEnabled(enabled)
                if (enabled && cfg.getChatCapsuleOpacityPct() > 70) {
                    cfg.setChatCapsuleOpacityPct(62)
                    Toast.makeText(activity, "已开启透明透视（胶囊透明度自动调至 62%，可自由调整）", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, if (enabled) "聊天透明透视已开启" else "聊天透明透视已关闭", Toast.LENGTH_SHORT).show()
                }
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            }
        )
        chatChromeCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        val curCapOp = cfg.getChatCapsuleOpacityPct()
        addLiveDiySlider(cfg, chatChromeCard, "聊天页胶囊透明度", 0, 100, curCapOp, "%") {
            cfg.setChatCapsuleOpacityPct(it)
        }
        val capPresetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(16), 0, dpPx(16), dpPx(10))
        }
        for ((pct, pLbl) in listOf(0 to "全透 0%", 45 to "轻透 45%", 75 to "磨砂 75%", 92 to "纯净 92%")) {
            val isSel = kotlin.math.abs(curCapOp - pct) <= 4
            capPresetRow.addView(MiuiWidgets.makeChip(
                activity, pLbl, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
            ) {
                cfg.setChatCapsuleOpacityPct(pct)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            })
        }
        chatChromeCard.addView(capPresetRow)
    }
    contentBox.addView(chatChromeCard)

    addFeatureGroupCard("聊天气泡主题", listOf("bubble_theme"))
    addFeatureGroupCard("Lumen 浅色毛玻璃主题", listOf("lumen_theme"))

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "聊天消息自定义字体颜色（发送方 / 接收方）", palette, dpPx))
    val textColorCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)

    fun addChatSideColorControls(
        title: String,
        subtitle: String,
        enabled: Boolean,
        currentColor: Int,
        onToggle: (Boolean) -> Unit,
        onPickColor: (Int) -> Unit
    ) {
        textColorCard.addView(
            buildToggleRow(
                title = title,
                subtitle = subtitle,
                checked = enabled
            ) { on ->
                onToggle(on)
                BubbleThemeFeature.refreshChatTextColors()
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            }
        )
        if (enabled) {
            val curHex = MaterialMonetPalette.formatHex(currentColor)
            val swatchWrap = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpPx(16), dpPx(2), dpPx(16), dpPx(12))
            }
            val quickSwatches = listOf(
                0xFF14161B.toInt() to "墨黑",
                0xFFFFFFFF.toInt() to "纯白",
                0xFF2563EB.toInt() to "极光蓝",
                0xFF15803D.toInt() to "松翠绿",
                0xFFB45309.toInt() to "暖琥珀",
                0xFFBE123C.toInt() to "绯红"
            )
            val swRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(8) }
            }
            for ((swCol, swName) in quickSwatches) {
                val isSel = (currentColor and 0x00FFFFFF) == (swCol and 0x00FFFFFF)
                swRow.addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        onPickColor(swCol)
                        BubbleThemeFeature.refreshChatTextColors()
                        GlobalBgFeature.refreshAllLiveActivities(cfg)
                        showSonner("$title 已设为 $swName", DotLineSonnerHost.Tone.SUCCESS)
                        renderAll()
                    }
                    addView(View(activity).apply {
                        layoutParams = LinearLayout.LayoutParams(dpPx(24), dpPx(24))
                        background = MiuiWidgets.roundedBg(
                            swCol,
                            dpPx(12).toFloat(),
                            if (isSel) palette.primary else palette.divider,
                            dpPx(if (isSel) 2 else 1)
                        )
                    })
                    addView(TextView(activity).apply {
                        text = swName
                        textSize = 9.8f
                        setTextColor(if (isSel) palette.primary else palette.textSecondary)
                        setTypeface(Typeface.DEFAULT, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                        setPadding(0, dpPx(3), 0, 0)
                    })
                })
            }
            swatchWrap.addView(swRow)

            val rgbBar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(11), dpPx(8), dpPx(11), dpPx(8))
                background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(12).toFloat(), palette.divider, dpPx(1))
                isClickable = true
                isFocusable = true
                attachPressFeedback(this, 0.98f)
                setOnClickListener {
                    showCustomRgbColorDialog(
                        activity = activity,
                        title = "$title · RGB 调色",
                        initialColor = currentColor,
                        palette = palette,
                        dpPx = dpPx
                    ) { picked ->
                        onPickColor(picked)
                        BubbleThemeFeature.refreshChatTextColors()
                        GlobalBgFeature.refreshAllLiveActivities(cfg)
                        showSonner("已应用字体色 ${MaterialMonetPalette.formatHex(picked)}", DotLineSonnerHost.Tone.SUCCESS)
                        renderAll()
                    }
                }
            }
            rgbBar.addView(View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dpPx(16), dpPx(16)).apply { marginEnd = dpPx(8) }
                background = MiuiWidgets.roundedBg(currentColor, dpPx(8).toFloat(), palette.divider, dpPx(1))
            })
            rgbBar.addView(TextView(activity).apply {
                text = "当前色号 $curHex · 点击自定义 RGB / #色号"
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            rgbBar.addView(TextView(activity).apply {
                text = "RGB"
                textSize = 11f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.onPrimary)
                setPadding(dpPx(9), dpPx(4), dpPx(9), dpPx(4))
                background = MiuiWidgets.roundedBg(palette.primary, dpPx(8).toFloat())
            })
            swatchWrap.addView(rgbBar)
            textColorCard.addView(swatchWrap)
        }
    }

    addChatSideColorControls(
        title = "自定义发送方（自己）字体颜色",
        subtitle = "开启后独立覆盖右侧自己发出气泡的文字颜色",
        enabled = cfg.isChatTextColorSelfEnabled(),
        currentColor = cfg.getChatTextColorSelf(),
        onToggle = { cfg.setChatTextColorSelfEnabled(it) },
        onPickColor = { cfg.setChatTextColorSelf(it) }
    )
    textColorCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addChatSideColorControls(
        title = "自定义接收方（对方）字体颜色",
        subtitle = "开启后独立覆盖左侧好友气泡的文字颜色",
        enabled = cfg.isChatTextColorOtherEnabled(),
        currentColor = cfg.getChatTextColorOther(),
        onToggle = { cfg.setChatTextColorOtherEnabled(it) },
        onPickColor = { cfg.setChatTextColorOther(it) }
    )
    contentBox.addView(textColorCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "红包与转账视觉样式", palette, dpPx))
    val rpCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    run {
        val curRpStyle = cfg.getRedPacketCardStyle()
        val rpBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(12))
        }
        rpBox.addView(TextView(activity).apply {
            text = "红包与转账卡片样式"
            textSize = 14.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dpPx(8))
        })
        val rpRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        for ((rpKey, rpLabel) in listOf(
            DxConfig.RED_PACKET_STYLE_SOLID to "实体不透明（推荐）",
            DxConfig.RED_PACKET_STYLE_TRANSPARENT to "半透明透视"
        )) {
            val isSel = curRpStyle == rpKey
            rpRow.addView(MiuiWidgets.makeChip(
                activity, rpLabel, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
            ) {
                cfg.setRedPacketCardStyle(rpKey)
                BubbleThemeFeature.refreshRedPacketCardStyle(cfg.isRedPacketTransparentEnabled())
                showSonner("红包与转账样式已设为：$rpLabel", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            })
        }
        rpBox.addView(rpRow)
        rpCard.addView(rpBox)
    }
    contentBox.addView(rpCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "聊天动效与速度", palette, dpPx))
    val interactCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    run {
        val curSendAnim = cfg.getSendAnimStyle()
        val sendBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
        }
        sendBox.addView(TextView(activity).apply {
            text = "发送消息动效"
            textSize = 14.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dpPx(8))
        })
        val chipRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        for ((sKey, sLabel) in listOf(
            DxConfig.SEND_ANIM_POP_BOUNCE to "底部钻出弹跳",
            DxConfig.SEND_ANIM_FLY_UP to "气泡飞入",
            DxConfig.SEND_ANIM_OFF to "关闭"
        )) {
            chipRow.addView(MiuiWidgets.makeChip(
                activity, sLabel, curSendAnim == sKey, palette, dpPx, solidPrimary = (curSendAnim == sKey)
            ) {
                cfg.setSendAnimStyle(sKey)
                renderAll()
                Toast.makeText(activity, "发送消息动效：$sLabel", Toast.LENGTH_SHORT).show()
            })
        }
        sendBox.addView(chipRow)
        interactCard.addView(sendBox)
    }
    interactCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    interactCard.addView(
        buildToggleRow(
            title = "输入框打字跳动渐显",
            checked = cfg.isInputPopAnimEnabled()
        ) { enabled ->
            cfg.setInputPopAnimEnabled(enabled)
            ChatInputEffectsEngine.onSettingsChanged()
        }
    )
    interactCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    interactCard.addView(
        buildToggleRow(
            title = "输入框删除粒子破碎",
            checked = cfg.isInputDeleteParticlesEnabled()
        ) { enabled ->
            cfg.setInputDeleteParticlesEnabled(enabled)
            ChatInputEffectsEngine.onSettingsChanged()
        }
    )
    interactCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    interactCard.addView(
        buildToggleRow(
            title = "「正在输入中」呼吸波浪",
            checked = cfg.isTypingWaveEnabled()
        ) { enabled ->
            cfg.setTypingWaveEnabled(enabled)
        }
    )
    interactCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    interactCard.addView(
        buildToggleRow(
            title = "语音气泡动态声波",
            checked = cfg.isVoiceWaveEnabled()
        ) { enabled ->
            cfg.setVoiceWaveEnabled(enabled)
        }
    )
    interactCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, interactCard, "消息气泡动画速度（越大越快）", 40, 250, cfg.getBubbleAnimSpeedPct(), "%") { pct ->
        cfg.setBubbleAnimSpeedPct(pct)
    }
    val bSpdRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), 0, dpPx(16), dpPx(10))
    }
    val curBSpd = cfg.getBubbleAnimSpeedPct()
    for ((spdVal, spdLbl) in listOf(65 to "柔缓 65%", 100 to "标准 100%", 150 to "迅捷 150%", 200 to "极速 200%")) {
        val isSel = kotlin.math.abs(curBSpd - spdVal) <= 5
        bSpdRow.addView(MiuiWidgets.makeChip(
            activity, spdLbl, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
        ) {
            cfg.setBubbleAnimSpeedPct(spdVal)
            renderAll()
        })
    }
    interactCard.addView(bSpdRow)
    contentBox.addView(interactCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "聊天进出转场动画", palette, dpPx))
    val animCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(14), dpPx(16), dpPx(10))
    }
    val curAnim = cfg.getChatTransitionStyle()
    val animRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
    for ((animId, label) in listOf(
        DxConfig.CHAT_ANIM_WIPE_RTL to "右滑遮罩",
        DxConfig.CHAT_ANIM_CARD_EXPAND to "卡片展开遮罩",
        DxConfig.CHAT_ANIM_DEFAULT to "微信默认"
    )) {
        animRow.addView(MiuiWidgets.makeChip(
            activity, label, selected = (curAnim == animId), palette = palette, dpPx = dpPx,
            solidPrimary = (curAnim == animId)
        ) {
            cfg.setChatTransitionStyle(animId)
            Toast.makeText(activity, "聊天进出动画已设为：$label", Toast.LENGTH_SHORT).show()
            renderAll()
        })
    }
    animCard.addView(animRow)
    animCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    addLiveDiySlider(cfg, animCard, "聊天窗口动画速度（越大越快）", 40, 250, cfg.getChatTransitionSpeedPct(), "%") { pct ->
        cfg.setChatTransitionSpeedPct(pct)
    }
    contentBox.addView(animCard)
}
