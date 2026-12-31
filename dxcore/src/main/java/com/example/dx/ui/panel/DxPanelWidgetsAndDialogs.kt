package com.example.dx.ui.panel

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.ApplyResult
import com.example.dx.feature.DxFeature
import com.example.dx.feature.bubbleTheme.BubbleThemeFeature
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.feature.globalBg.MaterialMonetPalette
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIconView
import com.example.dx.ui.components.DotLineSonnerHost
import com.example.dx.ui.components.DxCommandScore
import com.example.dx.feature.profileId.OpenInfoFeature
import com.example.dx.feature.personal.DxInAppEduImporter
import com.example.dx.feature.personal.MePersonalHubDialogs
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.feature.sns.SnsNoDeleteFeature
import com.example.dx.infra.Diagnostics
import com.example.dx.infra.DxConfig
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.infra.TabPurifyEngine
import com.example.dx.ui.panel.DxPanelDialog.Page
import com.example.dx.ui.panel.DxPanelDialog.showDialogSafely

internal fun DxPanelSession.showTextInputDialog(
    title: String,
    hint: String,
    currentValue: String,
    defaultValue: String,
    onSave: (String) -> Unit
) {
    val inputDialog = Dialog(activity)
    inputDialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    inputDialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(16))
        background = MiuiWidgets.roundedBg(
            activeScheme.cardSurface,
            dpPx(22).toFloat(),
            palette.divider,
            dpPx(1)
        )
    }
    sheet.addView(TextView(activity).apply {
        text = title
        textSize = 17f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        setPadding(0, 0, 0, dpPx(10))
    })
    val edit = EditText(activity).apply {
        setText(currentValue)
        setHint(hint)
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        textSize = 14f
        inputType = InputType.TYPE_CLASS_TEXT
        isSingleLine = true
        setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
        background = MiuiWidgets.roundedBg(
            palette.secondaryBtnBg,
            dpPx(12).toFloat(),
            palette.divider,
            dpPx(1)
        )
        setSelection(text.length)
    }
    sheet.addView(edit)

    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dpPx(14), 0, 0)
    }
    btnRow.addView(MiuiWidgets.makeChip(
        activity, "恢复默认", selected = false, palette = palette, dpPx = dpPx
    ) {
        edit.setText(defaultValue)
        edit.setSelection(defaultValue.length)
    })
    btnRow.addView(MiuiWidgets.makeChip(
        activity, "取消", selected = false, palette = palette, dpPx = dpPx
    ) {
        inputDialog.dismiss()
    })
    btnRow.addView(MiuiWidgets.makeChip(
        activity, "保存", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
    ) {
        val newVal = edit.text?.toString()?.trim().orEmpty().ifBlank { defaultValue }
        onSave(newVal)
        inputDialog.dismiss()
        renderAll()
    })
    sheet.addView(btnRow)

    inputDialog.setContentView(sheet)
    val dm = activity.resources.displayMetrics
    inputDialog.window?.setLayout((dm.widthPixels * 0.86).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    showDialogSafely(activity, inputDialog)
}

internal fun DxPanelSession.buildFeatureRow(
    feature: DxFeature,
    health: Diagnostics.FeatureHealth?
): LinearLayout {
    val container = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
    }

    val topRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    val infoCol = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpPx(12)
        }
    }

    val titleLine = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val isBroken = health != null && !health.isReady
    titleLine.addView(TextView(activity).apply {
        text = feature.displayName
        textSize = 15.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(if (isBroken) palette.errorText else palette.textPrimary)
    })
    if (isBroken) {
        titleLine.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(6), 1)
        })
        titleLine.addView(MiuiWidgets.makeBadge(
            activity, health?.statusLabel ?: "异常", palette.errorBg, palette.errorText, dpPx
        ))
    }
    infoCol.addView(titleLine)

    if (!health?.failure.isNullOrBlank()) {
        infoCol.addView(TextView(activity).apply {
            text = "异常：${health?.failure}"
            textSize = 11.5f
            setTextColor(palette.errorText)
            setPadding(0, dpPx(3), 0, 0)
        })
    }

    val missingReq = health != null && (
        health.readiness == Diagnostics.FeatureReadiness.NO_TARGETS_LOADED ||
            health.readiness == Diagnostics.FeatureReadiness.MISSING_ANCHOR
        )
    val sw = MiuiSwitchView(activity, palette).apply {
        isChecked = featureManager.config.isFeatureEnabled(feature.key)
        isEnabled = !missingReq
        onCheckedChangeListener = { isChecked ->
            val res = featureManager.toggleFeature(feature.key, isChecked)
            val msg = when (res) {
                is ApplyResult.Applied -> if (res.hookCount > 0) "${feature.displayName}已开启" else "${feature.displayName}空挂钩异常(0 hooks)"
                is ApplyResult.SkippedDisabled -> "${feature.displayName}已关闭"
                is ApplyResult.SkippedMissingRequired -> "启用失败：请先在「关于DX」页检查或扫描 DEX 库"
                is ApplyResult.Failed -> "异常已保护关闭：${res.reason}"
            }
            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            renderWarningBanner()
        }
    }

    topRow.addView(infoCol)
    topRow.addView(sw)
    container.addView(topRow)

    when (feature.key) {
        "anti_revoke" -> {
            val row1 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dpPx(10), 0, dpPx(6))
            }
            val grayOn = featureManager.config.isAntiRevokeGrayTipEnabled()
            row1.addView(MiuiWidgets.makeChip(
                activity,
                if (grayOn) "灰字提示 · 开" else "灰字提示 · 关",
                selected = grayOn,
                palette = palette,
                dpPx = dpPx
            ) {
                featureManager.config.setAntiRevokeGrayTipEnabled(!grayOn)
                renderAll()
            })
            val selfOn = featureManager.config.isAntiRevokeBlockSelfEnabled()
            row1.addView(MiuiWidgets.makeChip(
                activity,
                if (selfOn) "防自己撤回 · 开" else "防自己撤回 · 关",
                selected = selfOn,
                palette = palette,
                dpPx = dpPx
            ) {
                featureManager.config.setAntiRevokeBlockSelfEnabled(!selfOn)
                renderAll()
            })
            container.addView(row1)

            val row2 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val curPrefix = featureManager.config.getAntiRevokeTipPrefix()
            row2.addView(MiuiWidgets.makeChip(
                activity,
                "防撤回提示：$curPrefix",
                selected = true,
                palette = palette,
                dpPx = dpPx
            ) {
                showTextInputDialog(
                    title = "自定义防撤回提示前缀",
                    hint = "例如：「DX已拦截」",
                    currentValue = curPrefix,
                    defaultValue = "「DX已拦截」"
                ) { newPrefix ->
                    featureManager.config.setAntiRevokeTipPrefix(newPrefix)
                    Toast.makeText(activity, "已保存防撤回提示前缀", Toast.LENGTH_SHORT).show()
                }
            })
            container.addView(row2)
        }

        "avatar_time" -> {
            val row1 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dpPx(10), 0, dpPx(6))
            }
            val curSz = featureManager.config.getAvatarTimeSizeTenthsDp()
            for ((sz, label) in listOf(75 to "小号", 85 to "标准", 95 to "大号")) {
                row1.addView(MiuiWidgets.makeChip(
                    activity, label, selected = (curSz == sz), palette = palette, dpPx = dpPx
                ) {
                    featureManager.config.setAvatarTimeSizeTenthsDp(sz)
                    renderAll()
                })
            }
            val showSec = featureManager.config.isAvatarTimeShowSeconds()
            row1.addView(MiuiWidgets.makeChip(
                activity,
                if (showSec) "HH:mm:ss" else "HH:mm",
                selected = true,
                palette = palette,
                dpPx = dpPx
            ) {
                featureManager.config.setAvatarTimeShowSeconds(!showSec)
                renderAll()
            })
            container.addView(row1)

            val row2 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val curGap = featureManager.config.getAvatarTimeExtraTopDp()
            for ((gapVal, label) in listOf(-1 to "间距 自动", 4 to "+4dp", 8 to "+8dp")) {
                row2.addView(MiuiWidgets.makeChip(
                    activity, label, selected = (curGap == gapVal), palette = palette, dpPx = dpPx
                ) {
                    featureManager.config.setAvatarTimeExtraTopDp(gapVal)
                    renderAll()
                })
            }
            container.addView(row2)
        }

        "forward_limit" -> {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dpPx(10), 0, 0)
            }
            val curMax = featureManager.config.getForwardLimitMax()
            for (limit in listOf(99, 200, 500, 999)) {
                row.addView(MiuiWidgets.makeChip(
                    activity, "${limit}人", selected = (curMax == limit), palette = palette, dpPx = dpPx
                ) {
                    featureManager.config.setForwardLimitMax(limit)
                    Toast.makeText(activity, "转发上限已设为 ${limit} 人", Toast.LENGTH_SHORT).show()
                    renderAll()
                })
            }
            container.addView(row)
        }

        "bubble_theme" -> {
            val curPack = BubbleThemeFeature.currentPack
            val activePreset = featureManager.config.getActiveBubblePreset()
            container.addView(TextView(activity).apply {
                text = buildString {
                    append("当前：")
                    append(curPack?.summary() ?: "内置默认(.9.png)")
                    if (activePreset.isNotBlank()) append(" · 预设[$activePreset]")
                }
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(0, dpPx(6), 0, dpPx(10))
            })

            val importRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(8) }
            }
            importRow.addView(MiuiWidgets.makeChip(
                activity, "导入接收气泡", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
            ) {
                GlobalBgFeature.registerLiveActivity(activity)
                GlobalBgFeature.launchBubblePicker(activity, isSend = false, dataDir = featureManager.reportDir) {
                    featureManager.config.setActiveBubblePreset("")
                    if (!featureManager.config.isFeatureEnabled("bubble_theme")) {
                        featureManager.toggleFeature("bubble_theme", true)
                    }
                    renderAll()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dpPx(8)
                }
            })
            importRow.addView(MiuiWidgets.makeChip(
                activity, "导入发送气泡", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
            ) {
                GlobalBgFeature.registerLiveActivity(activity)
                GlobalBgFeature.launchBubblePicker(activity, isSend = true, dataDir = featureManager.reportDir) {
                    featureManager.config.setActiveBubblePreset("")
                    if (!featureManager.config.isFeatureEnabled("bubble_theme")) {
                        featureManager.toggleFeature("bubble_theme", true)
                    }
                    renderAll()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            container.addView(importRow)

            val actionRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(8) }
            }
            actionRow.addView(MiuiWidgets.makeChip(
                activity, "保存为预设", selected = true, palette = palette, dpPx = dpPx
            ) {
                showTextInputDialog(
                    title = "保存气泡预设",
                    hint = "输入方案名称（如：极简圆角）",
                    currentValue = activePreset.ifBlank { "我的气泡" },
                    defaultValue = "我的气泡"
                ) { name ->
                    val (ok, msg) = BubbleThemeFeature.saveCurrentBubblePreset(name, featureManager.reportDir)
                    if (ok) featureManager.config.setActiveBubblePreset(name.trim())
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                    renderAll()
                }
            })
            actionRow.addView(MiuiWidgets.makeChip(
                activity, "恢复内置", selected = false, palette = palette, dpPx = dpPx
            ) {
                BubbleThemeFeature.resetToDefaultBubbles(featureManager.reportDir, featureManager.assetLoader)
                featureManager.config.setActiveBubblePreset("")
                Toast.makeText(activity, "已恢复内置默认气泡", Toast.LENGTH_SHORT).show()
                renderAll()
            })
            actionRow.addView(MiuiWidgets.makeChip(
                activity, "重载", selected = false, palette = palette, dpPx = dpPx
            ) {
                val reloaded = BubbleThemeFeature.reloadBubblePack(
                    assetLoader = featureManager.assetLoader,
                    dataDir = featureManager.reportDir
                )
                val msg = reloaded?.let { "已重载：${it.summary()}" } ?: "气泡加载失败"
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                renderAll()
            })
            container.addView(actionRow)

            val presets = BubbleThemeFeature.listBubblePresets(featureManager.reportDir)
            if (presets.isNotEmpty()) {
                container.addView(TextView(activity).apply {
                    text = "已保存预设（点击切换，长按删除）"
                    textSize = 11f
                    setTextColor(palette.textSecondary)
                    setPadding(0, dpPx(2), 0, dpPx(6))
                })
                for (rowItems in presets.chunked(3)) {
                    val pRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dpPx(6) }
                    }
                    for (pName in rowItems) {
                        val isSel = activePreset == pName
                        val chip = MiuiWidgets.makeChip(
                            activity, pName, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
                        ) {
                            val (ok, msg) = BubbleThemeFeature.applyBubblePreset(
                                pName, featureManager.reportDir, featureManager.assetLoader
                            )
                            if (ok) {
                                featureManager.config.setActiveBubblePreset(pName)
                                if (!featureManager.config.isFeatureEnabled("bubble_theme")) {
                                    featureManager.toggleFeature("bubble_theme", true)
                                }
                            }
                            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                            renderAll()
                        }
                        chip.setOnLongClickListener {
                            if (BubbleThemeFeature.deleteBubblePreset(pName, featureManager.reportDir)) {
                                if (featureManager.config.getActiveBubblePreset() == pName) {
                                    featureManager.config.setActiveBubblePreset("")
                                }
                                Toast.makeText(activity, "已删除气泡预设：$pName", Toast.LENGTH_SHORT).show()
                                renderAll()
                            }
                            true
                        }
                        pRow.addView(chip)
                    }
                    container.addView(pRow)
                }
            }
        }

        "open_info" -> {
            val chipRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dpPx(10), 0, 0)
            }
            chipRow.addView(MiuiWidgets.makeChip(
                activity, "打开指定资料页", selected = true, palette = palette, dpPx = dpPx
            ) {
                OpenInfoFeature.showOpenProfileDialog(activity)
            })
            container.addView(chipRow)
        }

        "sns_no_delete" -> {
            val curTip = featureManager.config.getSnsNoDeleteTipText()
            val trackedDel = SnsNoDeleteFeature.trackedDeletedCount()
            val trackedRec = SnsNoDeleteFeature.trackedRecoveredCount()
            val totalTracked = trackedDel + trackedRec
            val autoRecoverOn = featureManager.config.isSnsCacheRecoverEnabled()

            val row1 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dpPx(10), 0, dpPx(6))
            }
            row1.addView(MiuiWidgets.makeChip(
                activity,
                if (autoRecoverOn) "相册自动恢复 · 开" else "相册自动恢复 · 关",
                selected = autoRecoverOn,
                palette = palette,
                dpPx = dpPx
            ) {
                featureManager.config.setSnsCacheRecoverEnabled(!autoRecoverOn)
                Toast.makeText(
                    activity,
                    if (!autoRecoverOn) "打开好友相册将自动从本地缓存恢复历史动态" else "已关闭自动缓存恢复",
                    Toast.LENGTH_SHORT
                ).show()
                renderAll()
            })
            row1.addView(MiuiWidgets.makeChip(
                activity, "标记：$curTip", selected = true, palette = palette, dpPx = dpPx
            ) {
                showTextInputDialog(
                    title = "自定义已删朋友圈标记",
                    hint = "例如：[已拦截]",
                    currentValue = curTip,
                    defaultValue = "[已拦截]"
                ) { newTip ->
                    featureManager.config.setSnsNoDeleteTipText(newTip)
                    Toast.makeText(activity, "已更新朋友圈防删标记", Toast.LENGTH_SHORT).show()
                }
            })
            container.addView(row1)

            val row2 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            row2.addView(MiuiWidgets.makeChip(
                activity, "检索好友历史朋友圈", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
            ) {
                val storageCls = featureManager.resolvedById["sns-no-delete.user-where"]?.executable?.declaringClass
                SnsNoDeleteFeature.bindStorageHints(
                    classLoader = storageCls?.classLoader,
                    storageClass = storageCls,
                    dataDir = featureManager.reportDir
                )
                showSnsCacheRecoveryDialog(activity, palette, dpPx, featureManager) {
                    renderAll()
                }
            })
            if (totalTracked > 0) {
                row2.addView(MiuiWidgets.makeChip(
                    activity, "清空记录($totalTracked)", selected = false, palette = palette, dpPx = dpPx, danger = true
                ) {
                    SnsNoDeleteFeature.clearTrackedDeletedIds()
                    Toast.makeText(activity, "已清除标记与恢复记录", Toast.LENGTH_SHORT).show()
                    renderAll()
                })
            }
            container.addView(row2)
        }
    }

    return container
}

internal fun DxPanelSession.buildToggleRow(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    enabled: Boolean = true,
    onDisabledTap: (() -> Unit)? = null,
    onToggle: (Boolean) -> Unit
): LinearLayout {
    val row = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
        alpha = if (enabled) 1f else 0.52f
    }
    val col = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpPx(12)
        }
    }
    col.addView(TextView(activity).apply {
        text = title
        textSize = 14.8f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(if (enabled) palette.textPrimary else palette.textSecondary)
    })
    if (subtitle.isNotBlank()) {
        col.addView(TextView(activity).apply {
            text = subtitle
            textSize = 11.2f
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(2), 0, 0)
        })
    }
    val sw = MiuiSwitchView(activity, palette).apply {
        isChecked = checked
        isEnabled = enabled
        onCheckedChangeListener = { isChecked ->
            if (enabled) {
                switchAnimLockUntilMs = android.os.SystemClock.uptimeMillis() + 305L
                onToggle(isChecked)
            }
        }
    }
    row.addView(col)
    row.addView(sw)
    row.setOnClickListener {
        if (enabled) {
            sw.performClick()
        } else {
            onDisabledTap?.invoke()
        }
    }
    return row
}

internal fun blurLevelSummary(level: Int): String = when {
    level <= 0 -> "原图清晰 (0%)"
    level <= 25 -> "轻柔景深 ($level%)"
    level <= 60 -> "磨砂模糊 ($level%)"
    else -> "强景深 ($level%)"
}

internal fun DxPanelSession.buildWallpaperBlurSliderSection(cfg: DxConfig): LinearLayout {
    val curBlur = cfg.getWallpaperBlurLevel()
    val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(14))
    }
    val headRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    headRow.addView(TextView(activity).apply {
        text = "全局壁纸模糊清晰度"
        textSize = 15.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    val valueTv = TextView(activity).apply {
        text = blurLevelSummary(curBlur)
        textSize = 12f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.primary)
        setPadding(dpPx(9), dpPx(3), dpPx(9), dpPx(3))
        background = MiuiWidgets.roundedBg(palette.primarySoftBg, dpPx(10).toFloat())
    }
    headRow.addView(valueTv)
    box.addView(headRow)

    var lastBlurRefreshMs = 0L
    val seekBar = SeekBar(activity).apply {
        max = 100
        progress = curBlur
        configureDialogSeekBar(this, palette.primary, palette.divider, dpPx)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dpPx(40)
        ).apply {
            topMargin = dpPx(4)
            bottomMargin = dpPx(6)
        }
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                valueTv.text = blurLevelSummary(progress)
                if (fromUser) {
                    cfg.setWallpaperBlurLevel(progress)
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastBlurRefreshMs >= 45L && cfg.isFeatureEnabled("global_bg")) {
                        lastBlurRefreshMs = now
                        GlobalBgFeature.refreshAllLiveActivities(cfg)
                    }
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                val p = sb?.progress ?: return
                valueTv.text = blurLevelSummary(p)
                cfg.setWallpaperBlurLevel(p)
                if (cfg.isFeatureEnabled("global_bg")) {
                    GlobalBgFeature.refreshAllLiveActivities(cfg)
                }
            }
        })
    }
    box.addView(seekBar)

    val chipRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
    val presets = listOf(
        0 to "原图 0%",
        25 to "轻柔 25%",
        55 to "磨砂 55%",
        85 to "强景深 85%"
    )
    for ((presetVal, presetLabel) in presets) {
        chipRow.addView(MiuiWidgets.makeChip(
            activity,
            presetLabel,
            selected = (curBlur == presetVal),
            palette = palette,
            dpPx = dpPx
        ) {
            cfg.setWallpaperBlurLevel(presetVal)
            seekBar.progress = presetVal
            valueTv.text = blurLevelSummary(presetVal)
            if (cfg.isFeatureEnabled("global_bg")) {
                GlobalBgFeature.refreshAllLiveActivities(cfg)
            }
            renderAll()
        })
    }
    box.addView(chipRow)
    return box
}

internal fun DxPanelSession.makeNavRow(
    badgeGlyph: DotLineGlyph,
    title: String,
    subtitle: String,
    statusPill: String? = null,
    target: Page,
    compact: Boolean = false
): LinearLayout {
    val padV = if (compact) dpPx(8) else dpPx(12)
    val padL = if (compact) dpPx(13) else dpPx(16)
    val padR = if (compact) dpPx(11) else dpPx(14)
    val boxSz = if (compact) dpPx(30) else dpPx(36)
    val glyphSz = if (compact) dpPx(16) else dpPx(19)
    return LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(padL, padV, padR, padV)
        isClickable = true
        isFocusable = true
        background = MiuiWidgets.rippleRoundedBg(Color.TRANSPARENT, palette.ripple, dpPx(13).toFloat())
        attachPressFeedback(this, 0.975f)
        setOnClickListener { navigateTo(target) }

        val iconBox = FrameLayout(activity).apply {
            background = MiuiWidgets.roundedBg(
                palette.secondaryBtnBg,
                dpPx(if (compact) 9 else 11).toFloat(),
                palette.divider,
                dpPx(1)
            )
            layoutParams = LinearLayout.LayoutParams(boxSz, boxSz).apply {
                marginEnd = dpPx(if (compact) 10 else 12)
            }
            addView(DotLineIconView(activity, badgeGlyph, palette.textPrimary).apply {
                layoutParams = FrameLayout.LayoutParams(glyphSz, glyphSz, Gravity.CENTER)
            })
        }
        addView(iconBox)

        val textCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(activity).apply {
            text = title
            textSize = if (compact) 14.2f else 15.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
        })
        textCol.addView(TextView(activity).apply {
            text = subtitle
            textSize = if (compact) 10.8f else 11.8f
            setTextColor(palette.textSecondary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dpPx(1), 0, 0)
        })
        addView(textCol)

        if (!statusPill.isNullOrBlank()) {
            addView(TextView(activity).apply {
                text = statusPill
                textSize = if (compact) 10.2f else 11f
                setTextColor(palette.textSecondary)
                setPadding(dpPx(7), dpPx(2), dpPx(7), dpPx(2))
                background = MiuiWidgets.roundedBg(
                    palette.secondaryBtnBg,
                    dpPx(8).toFloat(),
                    palette.divider,
                    dpPx(1)
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dpPx(5) }
            })
        }

        addView(DotLineIconView(activity, DotLineGlyph.CHEVRON, palette.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(15), dpPx(15)).apply {
                marginStart = dpPx(3)
                marginEnd = dpPx(1)
            }
        })
    }
}

internal fun DxPanelSession.addFeatureGroupCard(sectionTitle: String?, keys: List<String>) {
    val report = featureManager.diagnostics.lastReport ?: featureManager.runDiagnostics(false)
    val healthByKey = report.features.associateBy { it.featureKey }
    val featureByKey = featureManager.features.associateBy { it.key }
    val groupFeatures = keys.mapNotNull { featureByKey[it] }
    if (groupFeatures.isEmpty()) return
    if (!sectionTitle.isNullOrBlank()) {
        contentBox.addView(MiuiWidgets.makeSectionHeader(activity, sectionTitle, palette, dpPx))
    }
    val card = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    groupFeatures.forEachIndexed { idx, f ->
        if (idx > 0) card.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        card.addView(buildFeatureRow(f, healthByKey[f.key]))
    }
    contentBox.addView(card)
}

internal fun DxPanelSession.buildCardOpacitySliderBox(cfg: DxConfig): LinearLayout {
    val curOp = cfg.getMomentsCardOpacityPct().coerceIn(0, 100)
    val opBox = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
    }
    val opHead = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    opHead.addView(TextView(activity).apply {
        text = "卡片背景透明度"
        textSize = 14.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    val opValTv = TextView(activity).apply {
        text = "${curOp}%"
        textSize = 12.2f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.primary)
    }
    opHead.addView(opValTv)
    opBox.addView(opHead)

    var lastOpRefreshMs = 0L
    val seekBar = SeekBar(activity).apply {
        max = 100
        progress = curOp
        configureDialogSeekBar(this, palette.primary, palette.divider, dpPx)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dpPx(40)
        ).apply {
            topMargin = dpPx(4)
            bottomMargin = dpPx(4)
        }
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val pct = p.coerceIn(0, 100)
                opValTv.text = "${pct}%"
                if (fromUser) {
                    cfg.setMomentsCardOpacityPct(pct)
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastOpRefreshMs >= 45L && cfg.isFeatureEnabled("global_bg")) {
                        lastOpRefreshMs = now
                        GlobalBgFeature.refreshAllLiveActivities(cfg)
                    }
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                val pct = (sb?.progress ?: curOp).coerceIn(0, 100)
                opValTv.text = "${pct}%"
                cfg.setMomentsCardOpacityPct(pct)
                if (cfg.isFeatureEnabled("global_bg")) {
                    GlobalBgFeature.refreshAllLiveActivities(cfg)
                }
            }
        })
    }
    opBox.addView(seekBar)

    val presetRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    for ((pct, label) in listOf(0 to "全透 0%", 35 to "轻透 35%", 65 to "磨砂 65%", 100 to "纯色 100%")) {
        val selected = kotlin.math.abs(curOp - pct) <= 4
        presetRow.addView(MiuiWidgets.makeChip(
            activity, label, selected = selected, palette = palette, dpPx = dpPx, solidPrimary = selected
        ) {
            cfg.setMomentsCardOpacityPct(pct)
            seekBar.progress = pct
            opValTv.text = "${pct}%"
            if (cfg.isFeatureEnabled("global_bg")) {
                GlobalBgFeature.refreshAllLiveActivities(cfg)
            }
            renderAll()
        })
    }
    opBox.addView(presetRow)
    return opBox
}

internal fun DxPanelSession.makeStepperRow(
    title: String,
    valueText: String,
    canDec: Boolean,
    canInc: Boolean,
    onDec: () -> Unit,
    onInc: () -> Unit
): LinearLayout {
    val row = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(9), dpPx(16), dpPx(9))
    }
    row.addView(TextView(activity).apply {
        text = title
        textSize = 14.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    val decBtn = TextView(activity).apply {
        text = "−"
        textSize = 16f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(if (canDec) palette.primarySoftText else palette.textSecondary)
        background = MiuiWidgets.rippleRoundedBg(
            if (canDec) palette.primarySoftBg else palette.secondaryBtnBg,
            palette.ripple,
            dpPx(10).toFloat()
        )
        alpha = if (canDec) 1f else 0.45f
        isEnabled = canDec
        layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(30))
        setOnClickListener { onDec() }
    }
    val valTv = TextView(activity).apply {
        text = valueText
        textSize = 14f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(dpPx(54), ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val incBtn = TextView(activity).apply {
        text = "+"
        textSize = 16f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(if (canInc) palette.primarySoftText else palette.textSecondary)
        background = MiuiWidgets.rippleRoundedBg(
            if (canInc) palette.primarySoftBg else palette.secondaryBtnBg,
            palette.ripple,
            dpPx(10).toFloat()
        )
        alpha = if (canInc) 1f else 0.45f
        isEnabled = canInc
        layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(30))
        setOnClickListener { onInc() }
    }
    row.addView(decBtn)
    row.addView(valTv)
    row.addView(incBtn)
    return row
}

internal fun DxPanelSession.addLiveDiySlider(
    cfg: DxConfig,
    host: LinearLayout,
    title: String,
    minVal: Int,
    maxVal: Int,
    initVal: Int,
    unitSuffix: String,
    signedPrefix: Boolean = false,
    subtitle: String = "",
    autoRefreshGlobalBg: Boolean = true,
    onCommit: ((Int) -> Unit)? = null,
    onChanged: (Int) -> Unit
): SeekBar {
    val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(8))
    }
    val head = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    head.addView(TextView(activity).apply {
        text = title
        textSize = 14f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    fun fmt(v: Int): String = (if (signedPrefix && v > 0) "+" else "") + "$v$unitSuffix"
    val valTv = TextView(activity).apply {
        text = fmt(initVal)
        textSize = 12f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.primary)
        setPadding(dpPx(8), dpPx(2), dpPx(8), dpPx(2))
        background = MiuiWidgets.roundedBg(palette.primarySoftBg, dpPx(8).toFloat())
    }
    head.addView(valTv)
    box.addView(head)
    if (subtitle.isNotBlank()) {
        box.addView(TextView(activity).apply {
            text = subtitle
            textSize = 11.2f
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(3), 0, dpPx(2))
        })
    }
    var lastRefreshMs = 0L
    val seekBar = SeekBar(activity).apply {
        max = (maxVal - minVal).coerceAtLeast(1)
        progress = (initVal - minVal).coerceIn(0, max)
        configureDialogSeekBar(this, palette.primary, palette.divider, dpPx)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dpPx(40)
        ).apply { topMargin = dpPx(2) }
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val v = (minVal + p).coerceIn(minVal, maxVal)
                valTv.text = fmt(v)
                if (fromUser) {
                    onChanged(v)
                    if (autoRefreshGlobalBg && cfg.isFeatureEnabled("global_bg")) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastRefreshMs >= 45L) {
                            lastRefreshMs = now
                            GlobalBgFeature.refreshAllLiveActivities(cfg)
                        }
                    }
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                val v = (minVal + (sb?.progress ?: 0)).coerceIn(minVal, maxVal)
                valTv.text = fmt(v)
                onChanged(v)
                onCommit?.invoke(v)
                if (autoRefreshGlobalBg && cfg.isFeatureEnabled("global_bg")) {
                    GlobalBgFeature.refreshAllLiveActivities(cfg)
                }
            }
        })
    }
    box.addView(seekBar)
    host.addView(box)
    return seekBar
}

internal fun DxPanelSession.openCommandSearch() {
    data class SearchCmd(
        val title: String,
        val subtitle: String,
        val category: String,
        val aliases: List<String>,
        val targetPage: Page,
        val isChecked: (() -> Boolean)? = null,
        val onToggle: ((Boolean) -> Unit)? = null,
        val onAction: (() -> Unit)? = null
    )

    val cfg = featureManager.config
    val commands = mutableListOf(
        SearchCmd(
            "重新查看首次安装新手引导", "回顾入口定位、推荐启航包、课表导入与取件码接入", "模块状态",
            listOf("onboarding", "guide", "yindao", "xinshou", "新手", "引导", "教程"),
            Page.MODULE_STATUS,
            onAction = {
                dialog.dismiss()
                DxOnboardingDialog.show(activity, featureManager, forceShow = true)
            }
        ),
        SearchCmd(
            "预览 5 秒点线星轨开屏动效", "全屏体验 60/120Hz 原创星轨动画、48kHz 音效与线性马达震动", "模块状态",
            listOf("opening", "splash", "constellation", "kaiping", "donghua", "zhendong", "开屏", "动画", "星轨", "震动", "配音"),
            Page.MODULE_STATUS,
            onAction = {
                dialog.dismiss()
                DxOpeningAnimationOverlay.show(activity, featureManager, forcePreview = true)
            }
        ),
        SearchCmd(
            "点线 UI 全局美化", "启用点线画布、悬浮底栏与重构卡片", "外观类",
            listOf("dlui", "dotline", "global_bg", "meihua", "zhuti", "外观", "美化"),
            Page.APPEARANCE,
            isChecked = { cfg.isFeatureEnabled("global_bg") },
            onToggle = { on ->
                GlobalBgFeature.registerLiveActivity(activity)
                featureManager.toggleFeature("global_bg", on)
                showSonner(if (on) "点线 UI 已开启" else "点线 UI 已关闭", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "首页聊天分类标签栏", "全部 / 群聊 / 好友 / 公众号 / 未读 快捷筛选胶囊", "外观类",
            listOf("filter", "tab", "fenlei", "biaoqian", "qunliao", "weidu", "分类", "标签", "群聊", "未读", "公众号"),
            Page.APPEARANCE,
            isChecked = { cfg.isHomeFilterBarEnabled() },
            onToggle = { on ->
                GlobalBgFeature.registerLiveActivity(activity)
                cfg.setHomeFilterBarEnabled(on)
                GlobalBgFeature.refreshHomeFilterBarNow()
                showSonner(if (on) "已开启首页聊天分类标签栏" else "已隐藏首页聊天分类标签栏", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "配色、几何底纹与相册壁纸", "点线强调色/RGB、7 种底纹热切换与相册壁纸模糊", "外观类",
            listOf("wallpaper", "bizhi", "dianzhen", "fangge", "壁纸", "点阵", "背景", "底纹"),
            Page.APPEARANCE_THEME_WALLPAPER
        ),
        SearchCmd(
            "底部 Dock 静默自动渐隐", "无交互 1-30s 后自动渐隐底栏（0-80% 透明度可调）", "外观类",
            listOf("dock", "fade", "autofade", "jianyin", "jingmo", "渐隐", "静默", "底栏"),
            Page.APPEARANCE_CHROME_DOCK,
            isChecked = { cfg.isDockAutoFadeEnabled() },
            onToggle = { on ->
                GlobalBgFeature.registerLiveActivity(activity)
                cfg.setDockAutoFadeEnabled(on)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                showSonner(if (on) "Dock 静默渐隐已开启" else "Dock 静默渐隐已关闭", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "聊天消息自定义字体颜色（发送方 / 接收方）", "独立开启收发气泡自定义字体颜色、色板与 RGB 调色", "外观类",
            listOf("textcolor", "zitiyanse", "yanse", "rgb", "字体颜色", "发送方", "接收方"),
            Page.APPEARANCE_CHAT_STYLE
        ),
        SearchCmd(
            "个人页头像居中排布", "将「我」页面顶部头像、昵称与微信号居中对齐", "外观类",
            listOf("me", "avatar", "center", "juzhong", "touxiang", "个人页", "居中", "头像"),
            Page.APPEARANCE_LAYOUT_FONT,
            isChecked = { cfg.isMeAvatarCentered() },
            onToggle = { on ->
                cfg.setMeAvatarCentered(on)
                MePersonalHubEngine.registerActivity(activity)
                MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
                if (cfg.isFeatureEnabled("global_bg")) GlobalBgFeature.refreshAllLiveActivities(cfg)
                showSonner(if (on) "已开启个人页头像居中" else "已关闭个人页头像居中", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "全局界面缩放 (80-125%)", "仅缩放顶栏、底栏、卡片、头像与胶囊的几何尺寸，不改变文字字号", "外观类",
            listOf("uiscale", "scale", "jiemian", "suofang", "界面缩放", "大小", "缩放"),
            Page.APPEARANCE_LAYOUT_FONT
        ),
        SearchCmd(
            "全局字体大小 (80-130%) 与字体管理", "仅缩放微信内文字字号，不改变卡片与图标的界面尺寸", "外观类",
            listOf("fontscale", "font", "ziti", "zihao", "字体大小", "字号", "字体"),
            Page.APPEARANCE_LAYOUT_FONT
        ),
        SearchCmd(
            "聊天透明透视（Banner 与 Dock 透视聊天内容）", "聊天消息延伸滚动至半透明顶栏与底栏胶囊下方", "外观类",
            listOf("peek", "transparent", "capsule", "toushi", "touming", "jiaonang", "透视", "透明", "胶囊"),
            Page.APPEARANCE_CHAT_STYLE,
            isChecked = { cfg.isChatChromePeekEnabled() },
            onToggle = { on ->
                cfg.setChatChromePeekEnabled(on)
                if (on && cfg.getChatCapsuleOpacityPct() > 70) cfg.setChatCapsuleOpacityPct(62)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                showSonner(if (on) "聊天透明透视已开启" else "聊天透明透视已关闭", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "气泡主题与气泡导入", "自定义收发气泡及系统文件管理导入", "外观类",
            listOf("bubble", "qipao", "气泡"),
            Page.APPEARANCE_CHAT_STYLE,
            isChecked = { cfg.isFeatureEnabled("bubble_theme") },
            onToggle = { on -> featureManager.toggleFeature("bubble_theme", on); renderAll() }
        ),
        SearchCmd(
            "输入框跳动渐显、删除粒子与转场动画", "输入文字弹入、删除粒子、声波与气泡/窗口速度", "外观类",
            listOf("input", "particles", "lizi", "shuru", "输入", "动效", "粒子", "转场"),
            Page.APPEARANCE_CHAT_STYLE
        ),
        SearchCmd(
            "消息防撤回", "拦截好友撤回消息并保留撤回提醒", "功能类",
            listOf("anti_revoke", "fch", "chehui", "防撤回", "撤回"),
            Page.FEATURES_CHAT_TOOLS,
            isChecked = { cfg.isFeatureEnabled("anti_revoke") },
            onToggle = { on ->
                featureManager.toggleFeature("anti_revoke", on)
                showSonner(if (on) "消息防撤回已开启" else "消息防撤回已关闭", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "左滑消息引用回复", "左滑任意气泡直接触发引用回复", "功能类",
            listOf("swipe", "quote", "zuohua", "yinyong", "左滑", "引用"),
            Page.FEATURES_CHAT_TOOLS,
            isChecked = { cfg.isSwipeQuoteEnabled() },
            onToggle = { on -> cfg.setSwipeQuoteEnabled(on); renderAll() }
        ),
        SearchCmd(
            "头像时间显示", "在聊天气泡头像下方展示消息时间", "功能类",
            listOf("avatar_time", "shijian", "时间"),
            Page.FEATURES_CHAT_TOOLS,
            isChecked = { cfg.isFeatureEnabled("avatar_time") },
            onToggle = { on -> featureManager.toggleFeature("avatar_time", on); renderAll() }
        ),
        SearchCmd(
            "突破转发人数限制", "解除单次转发 9 人上限", "功能类",
            listOf("forward", "zhuanfa", "转发"),
            Page.FEATURES_CHAT_TOOLS,
            isChecked = { cfg.isFeatureEnabled("forward_limit") },
            onToggle = { on -> featureManager.toggleFeature("forward_limit", on); renderAll() }
        ),
        SearchCmd(
            "朋友圈独立卡片美化与多图排版", "左文右图 / 横向 / 九宫格排布与评论区 DIY", "功能类",
            listOf("moments", "pyq", "pengyouquan", "kapian", "朋友圈", "卡片", "左文右图", "评论"),
            Page.FEATURES_MOMENTS,
            isChecked = { cfg.isMomentsCardEnabled() },
            onToggle = { on ->
                cfg.setMomentsCardEnabled(on)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            }
        ),
        SearchCmd(
            "朋友圈防删除与历史缓存恢复", "拦截好友删除动态并从本地缓存检索恢复", "功能类",
            listOf("sns_no_delete", "fangshan", "huancun", "防删", "恢复"),
            Page.FEATURES_MOMENTS,
            isChecked = { cfg.isFeatureEnabled("sns_no_delete") },
            onToggle = { on -> featureManager.toggleFeature("sns_no_delete", on); renderAll() }
        ),
        SearchCmd(
            "朋友主页与群聊信息点线美化", "居中圆头像、朋友圈 4 图预览与群 ID 复制", "功能类",
            listOf("profile", "chatroom", "qunliao", "zhuye", "主页", "群聊"),
            Page.FEATURES_MOMENTS
        ),
        SearchCmd(
            "朋友圈去广告", "自动过滤朋友圈推广广告动态", "功能类",
            listOf("sns_no_ad", "ad", "guanggao", "去广告", "广告"),
            Page.FEATURES_SYSTEM,
            isChecked = { cfg.isFeatureEnabled("sns_no_ad") },
            onToggle = { on -> featureManager.toggleFeature("sns_no_ad", on); renderAll() }
        ),
        SearchCmd(
            "公众号去广告", "拦截公众号文章与信息流推广卡片", "功能类",
            listOf("biz_no_ad", "gzh", "公众号", "去广告"),
            Page.FEATURES_SYSTEM,
            isChecked = { cfg.isFeatureEnabled("biz_no_ad") },
            onToggle = { on -> featureManager.toggleFeature("biz_no_ad", on); renderAll() }
        ),
        SearchCmd(
            "隐藏通讯录页", "隐藏首页底部「通讯录」Tab", "净化类",
            listOf("contacts", "txl", "tongxunlu", "tab", "hide", "通讯录", "隐藏", "净化"),
            Page.PURIFY,
            isChecked = { cfg.isHideContactsTabEnabled() },
            onToggle = { hide ->
                cfg.setHideContactsTabEnabled(hide)
                GlobalBgFeature.registerLiveActivity(activity)
                TabPurifyEngine.registerActivity(activity)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                TabPurifyEngine.refreshAllLiveActivities(cfg)
                showSonner(if (hide) "已隐藏底部「通讯录」Tab" else "已恢复底部「通讯录」Tab", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "隐藏发现页", "隐藏首页底部「发现」Tab", "净化类",
            listOf("discover", "fx", "faxian", "tab", "hide", "发现", "隐藏", "净化"),
            Page.PURIFY,
            isChecked = { cfg.isHideDiscoverTabEnabled() },
            onToggle = { hide ->
                cfg.setHideDiscoverTabEnabled(hide)
                GlobalBgFeature.registerLiveActivity(activity)
                TabPurifyEngine.registerActivity(activity)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                TabPurifyEngine.refreshAllLiveActivities(cfg)
                showSonner(if (hide) "已隐藏底部「发现」Tab" else "已恢复底部「发现」Tab", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "隐藏个人页（「我」）", "隐藏底部「我」Tab（仍可由首页 + 菜单或负一屏打开 DX）", "净化类",
            listOf("me", "wo", "geren", "tab", "hide", "个人页", "隐藏", "净化"),
            Page.PURIFY,
            isChecked = { cfg.isHideMeTabEnabled() },
            onToggle = { hide ->
                cfg.setHideMeTabEnabled(hide)
                GlobalBgFeature.registerLiveActivity(activity)
                TabPurifyEngine.registerActivity(activity)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                TabPurifyEngine.refreshAllLiveActivities(cfg)
                showSonner(if (hide) "已隐藏底部「我」Tab" else "已恢复底部「我」Tab", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "发现页直接内置为朋友圈", "点击底部「发现」直接进入朋友圈页面，无需二级入口", "净化类",
            listOf("direct", "moments", "faxian", "pyq", "zhida", "直达", "朋友圈", "发现页", "净化"),
            Page.PURIFY,
            isChecked = { cfg.isDiscoverDirectMomentsEnabled() && !cfg.isHideDiscoverTabEnabled() },
            onToggle = { direct ->
                if (cfg.isHideDiscoverTabEnabled()) {
                    showSonner("请先关闭「隐藏发现页」，再启用直达朋友圈", DotLineSonnerHost.Tone.INFO)
                } else {
                    cfg.setDiscoverDirectMomentsEnabled(direct)
                    GlobalBgFeature.registerLiveActivity(activity)
                    TabPurifyEngine.registerActivity(activity)
                    GlobalBgFeature.refreshAllLiveActivities(cfg)
                    TabPurifyEngine.refreshAllLiveActivities(cfg)
                    showSonner(if (direct) "已开启发现页直达朋友圈" else "已关闭发现页直达朋友圈", DotLineSonnerHost.Tone.SUCCESS)
                    renderAll()
                }
            }
        ),
        SearchCmd(
            "发现页与个人页条目净化", "隐藏/显示发现页 12 项与个人页 8 项功能", "净化类",
            listOf("discover", "faxian", "shipinhao", "zhibo", "me", "发现页", "个人页", "净化"),
            Page.PURIFY
        ),
        SearchCmd(
            "隐私防窥模糊模式", "一键模糊好友头像、昵称、消息与负一屏余额", "净化类",
            listOf("privacy", "blur", "yinsi", "fangkui", "mohu", "隐私", "防窥", "模糊"),
            Page.PURIFY,
            isChecked = { cfg.isPrivacyBlurEnabled() },
            onToggle = { on ->
                PrivacyBlurEngine.registerActivity(activity)
                PrivacyBlurEngine.setEnabled(on, cfg, activity.window?.decorView as? ViewGroup)
                if (cfg.isFeatureEnabled("global_bg")) GlobalBgFeature.refreshAllLiveActivities(cfg)
                showSonner(if (on) "隐私防窥已开启" else "隐私防窥已关闭", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "个人页空间组件（随记/纪念日/课程表/取件码）", "在「我」页面底部展示今日课程、取件码、纪念日与随记", "功能类",
            listOf("hub", "personal", "suiji", "jinianri", "kechengbiao", "kcb", "随记", "纪念日", "课程表", "农历"),
            Page.FEATURES_PERSONAL_SPACE,
            isChecked = { cfg.isMeHubEnabled() },
            onToggle = { on ->
                cfg.setMeHubEnabled(on)
                MePersonalHubEngine.registerActivity(activity)
                MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
                if (cfg.isFeatureEnabled("global_bg")) GlobalBgFeature.refreshAllLiveActivities(cfg)
                showSonner(if (on) "个人页空间组件已开启" else "个人页空间组件已关闭", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "导入课程表 (.wakeup_schedule / .ics)", "直接拉起系统文件管理器导入 WakeUp 或 ICS 课表", "动作",
            listOf("import", "wakeup", "ics", "daoru", "kcb", "导入", "课表"),
            Page.FEATURES_PERSONAL_SPACE,
            onAction = {
                MePersonalHubEngine.launchScheduleImportPicker(activity) {
                    MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
                    showSonner("课表已导入", DotLineSonnerHost.Tone.SUCCESS)
                }
            }
        ),
        SearchCmd(
            "打开周课表网格", "查看 7 天点线课程表并添加/编辑课程", "动作",
            listOf("timetable", "schedule", "zhoukebiao", "周课表", "课表"),
            Page.FEATURES_PERSONAL_SPACE,
            onAction = {
                MePersonalHubDialogs.showTimetableDialog(
                    activity,
                    onImportClick = { done ->
                        MePersonalHubEngine.launchScheduleImportPicker(activity) {
                            MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
                            done()
                        }
                    },
                    onChanged = { MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true) }
                )
            }
        ),
        SearchCmd(
            "打开纪念日与农历倒数", "管理生日、考试倒数与重要纪念日", "动作",
            listOf("anniversary", "lunar", "jinianri", "daoshu", "nongli", "纪念日", "倒数", "农历"),
            Page.FEATURES_PERSONAL_SPACE,
            onAction = {
                MePersonalHubDialogs.showAnniversaryDialog(activity) {
                    MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
                }
            }
        ),
        SearchCmd(
            "打开随记便签", "快速记一笔、搜索历史便签与置顶", "动作",
            listOf("notes", "memo", "suiji", "bianqian", "随记", "便签"),
            Page.FEATURES_PERSONAL_SPACE,
            onAction = {
                MePersonalHubDialogs.showNotesDialog(activity) {
                    MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
                }
            }
        ),
        SearchCmd(
            "待取快递 / 取件码管理", "剪贴板识别、微信扫描与 DX App 系统短信通知监听", "动作",
            listOf("pickup", "parcel", "qujianma", "kuaidi", "cainiao", "fengchao", "取件码", "快递"),
            Page.FEATURES_PERSONAL_SPACE,
            onAction = {
                MePersonalHubDialogs.showPickupCodeDialog(activity) {
                    MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
                }
            }
        ),
        SearchCmd(
            "教务课表一键导入 (拾光 / edu-ai-dock)", "抓取 175+ 高校课表（Zygisk 模式内置直连无需独立 App）", "动作",
            listOf("edu", "edu-ai-dock", "shiguang", "jiaowu", "school", "教务", "课表", "拾光"),
            Page.FEATURES_PERSONAL_SPACE,
            onAction = {
                cfg.setMeHubEnabled(true)
                cfg.setMeHubScheduleEnabled(true)
                DxInAppEduImporter.launchEduImport(activity) {
                    MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
                }
            }
        ),
        SearchCmd(
            "独立三胶囊 Banner 样式", "头像、灵动区与搜索拆分胶囊并透视下层聊天列表", "外观类",
            listOf("capsule", "banner", "jiaonang", "dinglan", "胶囊", "顶栏"),
            Page.APPEARANCE_CHROME_DOCK,
            isChecked = { cfg.getBannerStyle() == DxConfig.BANNER_STYLE_CAPSULE },
            onToggle = { on ->
                cfg.setBannerStyle(if (on) DxConfig.BANNER_STYLE_CAPSULE else DxConfig.BANNER_STYLE_BAR)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                showSonner(if (on) "已开启独立三胶囊顶栏" else "已切回经典通栏", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        ),
        SearchCmd(
            "底部 Dock 独立「+」号按钮", "控制是否显示底栏右侧/左侧独立 + 号胶囊", "外观类",
            listOf("dock", "plus", "jiahao", "dilan", "加号", "底栏"),
            Page.APPEARANCE_CHROME_DOCK,
            isChecked = { cfg.isDockPlusButtonEnabled() },
            onToggle = { on ->
                cfg.setDockPlusButtonEnabled(on)
                GlobalBgFeature.refreshAllLiveActivities(cfg)
                renderAll()
            }
        ),
        SearchCmd(
            "测试异常天气滚动提醒", "模拟大风/暴雨预警在首页顶栏滚动两遍", "动作",
            listOf("weather", "alert", "tianqi", "yujing", "天气", "预警"),
            Page.APPEARANCE_CHROME_DOCK,
            onAction = {
                GlobalBgFeature.triggerBannerWeatherAlertTest(activity)
                showSonner("已触发顶栏异常天气两遍滚动测试", DotLineSonnerHost.Tone.INFO)
            }
        ),
        SearchCmd(
            "自动查看原图", "打开聊天图片时自动点击查看原图", "功能类",
            listOf("original", "yuantu", "原图"),
            Page.FEATURES_CHAT_TOOLS,
            isChecked = { cfg.isFeatureEnabled("auto_view_original") },
            onToggle = { on -> featureManager.toggleFeature("auto_view_original", on); renderAll() }
        ),
        SearchCmd(
            "主题包管理与底座扩展 (.dxtheme)", "切换/导入/导出 .dxtheme 主题包及查看底座 SDK 状态", "主题类",
            listOf("theme", "dxtheme", "pack", "sdk", "zhutibao", "dizuo", "主题包", "扩展", "底座"),
            Page.THEME
        ),
        SearchCmd(
            "导出 / 分享 DX2 配置码", "生成超紧凑 DX2 配置码一键分享给好友", "主题类",
            listOf("share", "export", "config", "dx2", "peizhi", "fenxiang", "daochu", "配置", "分享"),
            Page.THEME,
            onAction = { showConfigShareDialog(activity, cfg, palette, dpPx) }
        ),
        SearchCmd(
            "导入配置码 (DX2 / DX1)", "优先支持 DX2- 并兼容旧版 DX1- 配置码热生效", "主题类",
            listOf("import", "config", "dx2", "dx1", "peizhi", "daoru", "导入", "配置"),
            Page.THEME,
            onAction = { showConfigImportDialog(activity, featureManager, palette, dpPx, root) { renderAll() } }
        ),
        SearchCmd(
            "自定义 RGB 强调色 / #色号", "打开 RGB 调色板与十六进制色号选择器", "外观类",
            listOf("rgb", "color", "hex", "accent", "seban", "yanse", "调色", "色板", "颜色"),
            Page.APPEARANCE_THEME_WALLPAPER,
            onAction = {
                showRgbAccentPickerDialog(activity, cfg, palette, dpPx) {
                    GlobalBgFeature.registerLiveActivity(activity)
                    GlobalBgFeature.refreshAllLiveActivities(cfg)
                    renderAll()
                }
            }
        ),
        SearchCmd(
            "运行体检与手动扫描 DEX 库", "查看真实锚点状态、空挂钩异常并重建本地 DEX 索引", "模块状态",
            listOf("dex", "scan", "health", "tijian", "saomiao", "shipei", "体检", "扫描", "适配", "模块状态"),
            Page.MODULE_STATUS
        ),
        SearchCmd(
            "导出 / 发送错误日志与安全清理", "导出至下载目录、系统分享日志或一键清理 Hook 痕迹", "模块状态",
            listOf("log", "export", "share", "clean", "rizhi", "daochu", "日志", "反馈", "清理", "模块状态"),
            Page.MODULE_STATUS
        ),
        SearchCmd(
            "关于 DX 与开发团队", "查看版本信息、作者与开源公益声明", "关于DX",
            listOf("about", "qq", "guanyu", "author", "关于", "群", "打赏"),
            Page.ABOUT_DX
        ),
        SearchCmd(
            "致谢团队、打赏支持者与开源名单", "查看自愿打赏支持者球形头像墙与 15 个 GitHub 开源致谢", "致谢团队",
            listOf("credits", "sponsors", "oss", "github", "zhixie", "dashang", "致谢", "团队", "打赏", "开源"),
            Page.CREDITS
        )
    )

    for ((pid, plabel) in DxConfig.DISCOVER_PURIFY_ITEMS) {
        commands.add(
            SearchCmd(
                title = "隐藏发现页 · $plabel",
                subtitle = "开启即隐藏发现页中的「$plabel」",
                category = "净化类",
                aliases = listOf("discover", "faxian", "yincang", "隐藏", "净化", plabel),
                targetPage = Page.PURIFY,
                isChecked = { cfg.isDiscoverItemHidden(pid) },
                onToggle = { hide ->
                    cfg.setDiscoverItemHidden(pid, hide)
                    TabPurifyEngine.registerActivity(activity)
                    TabPurifyEngine.refreshAllLiveActivities(cfg)
                    if (cfg.isFeatureEnabled("global_bg")) GlobalBgFeature.refreshAllLiveActivities(cfg)
                    showSonner(if (hide) "已隐藏发现页「$plabel」" else "已恢复发现页「$plabel」", DotLineSonnerHost.Tone.SUCCESS)
                }
            )
        )
    }
    for ((pid, plabel) in DxConfig.ME_PURIFY_ITEMS) {
        commands.add(
            SearchCmd(
                title = "隐藏个人页 · $plabel",
                subtitle = "开启即隐藏「我」页面中的「$plabel」",
                category = "净化类",
                aliases = listOf("me", "wo", "geren", "yincang", "隐藏", "净化", plabel),
                targetPage = Page.PURIFY,
                isChecked = { cfg.isMeItemHidden(pid) },
                onToggle = { hide ->
                    cfg.setMeItemHidden(pid, hide)
                    TabPurifyEngine.registerActivity(activity)
                    TabPurifyEngine.refreshAllLiveActivities(cfg)
                    if (cfg.isFeatureEnabled("global_bg")) GlobalBgFeature.refreshAllLiveActivities(cfg)
                    showSonner(if (hide) "已隐藏个人页「$plabel」" else "已恢复个人页「$plabel」", DotLineSonnerHost.Tone.SUCCESS)
                }
            )
        )
    }

    val cmdDialog = Dialog(activity)
    cmdDialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    cmdDialog.setCanceledOnTouchOutside(true)

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(14), dpPx(14), dpPx(14), dpPx(14))
        background = MiuiWidgets.roundedBg(palette.surface, dpPx(22).toFloat(), palette.divider, dpPx(1))
    }

    val inputBar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(12), dpPx(6), dpPx(10), dpPx(6))
        background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(14).toFloat(), palette.primary, dpPx(1))
    }
    inputBar.addView(DotLineIconView(activity, DotLineGlyph.SEARCH, palette.primary).apply {
        layoutParams = LinearLayout.LayoutParams(dpPx(17), dpPx(17)).apply { marginEnd = dpPx(8) }
    })
    val queryEt = EditText(activity).apply {
        hint = "输入功能名、净化项或拼音首字母（如 fch / kcb / 隐藏）"
        textSize = 13.5f
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        setSingleLine(true)
        background = null
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    val clearTv = TextView(activity).apply {
        text = "×"
        textSize = 18f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textSecondary)
        setPadding(dpPx(8), dpPx(2), dpPx(6), dpPx(2))
        setOnClickListener {
            if (queryEt.text.isNullOrEmpty()) cmdDialog.dismiss() else queryEt.setText("")
        }
    }
    inputBar.addView(queryEt)
    inputBar.addView(clearTv)
    sheet.addView(inputBar)

    val countTv = TextView(activity).apply {
        textSize = 11f
        setTextColor(palette.textSecondary)
        setPadding(dpPx(4), dpPx(8), dpPx(4), dpPx(6))
    }
    sheet.addView(countTv)

    val resultsBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val resultsScroll = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (activity.resources.displayMetrics.heightPixels * 0.52f).toInt()
        )
        addView(resultsBox)
    }
    sheet.addView(resultsScroll)

    fun renderMatches(rawQuery: String) {
        resultsBox.removeAllViews()
        val q = rawQuery.trim()
        val ranked = if (q.isEmpty()) {
            commands.take(14)
        } else {
            commands.mapNotNull { cmd ->
                val s = DxCommandScore.score(
                    "${cmd.title} ${cmd.subtitle}",
                    q,
                    cmd.aliases + listOf(cmd.category)
                )
                if (s > 0.05) cmd to s else null
            }.sortedByDescending { it.second }.map { it.first }.take(24)
        }
        countTv.text = if (q.isEmpty()) "常用快捷入口（共索引 ${commands.size} 项）" else "找到 ${ranked.size} 项匹配结果"
        if (ranked.isEmpty()) {
            resultsBox.addView(TextView(activity).apply {
                text = "未找到「$q」相关设置，可尝试输入「壁纸」「净化」「课表」「防撤回」"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(palette.textSecondary)
                setPadding(dpPx(12), dpPx(28), dpPx(12), dpPx(28))
            })
            return
        }
        for (cmd in ranked) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
                background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(13).toFloat(), palette.divider, dpPx(1))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dpPx(7)
                }
                attachPressFeedback(this, 0.98f)
                setOnClickListener {
                    cmdDialog.dismiss()
                    if (cmd.onAction != null) {
                        cmd.onAction.invoke()
                    } else if (currentPage != cmd.targetPage) {
                        navigateTo(cmd.targetPage)
                    }
                }
            }
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dpPx(8)
                }
            }
            val head = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(TextView(activity).apply {
                text = cmd.category
                textSize = 10f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.primarySoftText)
                setPadding(dpPx(6), dpPx(1), dpPx(6), dpPx(1))
                background = MiuiWidgets.roundedBg(palette.primarySoftBg, dpPx(6).toFloat())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dpPx(6)
                }
            })
            head.addView(TextView(activity).apply {
                text = cmd.title
                textSize = 13.8f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.textPrimary)
                maxLines = 1
            })
            col.addView(head)
            col.addView(TextView(activity).apply {
                text = cmd.subtitle
                textSize = 11.2f
                setTextColor(palette.textSecondary)
                maxLines = 1
                setPadding(0, dpPx(3), 0, 0)
            })
            row.addView(col)
            if (cmd.isChecked != null && cmd.onToggle != null) {
                row.addView(MiuiSwitchView(activity, palette).apply {
                    isChecked = cmd.isChecked.invoke()
                    onCheckedChangeListener = { checked -> cmd.onToggle.invoke(checked) }
                })
            } else {
                row.addView(TextView(activity).apply {
                    text = if (cmd.onAction != null) "执行 ›" else "前往 ›"
                    textSize = 12f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.primary)
                })
            }
            resultsBox.addView(row)
        }
    }

    queryEt.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            renderMatches(s?.toString().orEmpty())
        }
        override fun afterTextChanged(s: android.text.Editable?) {}
    })

    cmdDialog.setContentView(sheet)
    cmdDialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout((activity.resources.displayMetrics.widthPixels * 0.93f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        attributes = attributes.apply { y = statusBarH + dpPx(18) }
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }
    renderMatches("")
    if (showDialogSafely(activity, cmdDialog)) {
        queryEt.requestFocus()
    }
}

internal fun showRgbAccentPickerDialog(
    activity: Activity,
    cfg: DxConfig,
    palette: MiuiPalette,
    dpPx: (Int) -> Int,
    onApplied: () -> Unit
) {
    showCustomRgbColorDialog(
        activity = activity,
        title = "自定义 RGB 强调色板",
        subtitle = "拖动 R / G / B 滑块或输入十六进制色号（如 #2563EB），实时同步点线按钮与激活态",
        initialColor = cfg.getDotLineCustomAccentRgb(),
        confirmLabel = "应用强调色",
        palette = palette,
        dpPx = dpPx
    ) { curColor ->
        cfg.setDotLineCustomAccentRgb(curColor)
        cfg.setDotLineAccent(DxConfig.ACCENT_CUSTOM_RGB)
        Toast.makeText(activity, "已应用自定义强调色 ${MaterialMonetPalette.formatHex(curColor)}", Toast.LENGTH_SHORT).show()
        onApplied()
    }
}

internal fun showCustomRgbColorDialog(
    activity: Activity,
    title: String,
    initialColor: Int,
    palette: MiuiPalette,
    dpPx: (Int) -> Int,
    subtitle: String = "拖动 R / G / B 滑块、输入 #RRGGBB 色号或点选快捷色板",
    confirmLabel: String = "应用颜色",
    onPicked: (Int) -> Unit
) {
    val dlg = Dialog(activity)
    dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    var curColor = (initialColor and 0x00FFFFFF) or (0xFF shl 24)
    var curR = Color.red(curColor)
    var curG = Color.green(curColor)
    var curB = Color.blue(curColor)
    var updatingFromSlider = false
    var updatingFromEdit = false

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = MiuiWidgets.roundedBg(palette.surface, dpPx(22).toFloat(), palette.divider, dpPx(1))
        setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(16))
    }
    sheet.addView(TextView(activity).apply {
        text = title
        textSize = 17f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    sheet.addView(TextView(activity).apply {
        text = subtitle
        textSize = 11.5f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(3), 0, dpPx(12))
    })

    val previewBox = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(14), dpPx(12), dpPx(14), dpPx(12))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(12) }
    }
    val previewHexTv = TextView(activity).apply {
        textSize = 15.5f
        typeface = Typeface.MONOSPACE
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    val previewRgbTv = TextView(activity).apply {
        textSize = 11.5f
        typeface = Typeface.MONOSPACE
    }
    previewBox.addView(previewHexTv)
    previewBox.addView(previewRgbTv)
    sheet.addView(previewBox)

    val hexRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(12), dpPx(6), dpPx(12), dpPx(6))
        background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(12).toFloat(), palette.divider, dpPx(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(10) }
    }
    hexRow.addView(TextView(activity).apply {
        text = "HEX 色号"
        textSize = 12.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textSecondary)
        setPadding(0, 0, dpPx(10), 0)
    })
    val hexEt = EditText(activity).apply {
        setText(MaterialMonetPalette.formatHex(curColor))
        hint = "#RRGGBB"
        textSize = 14.5f
        typeface = Typeface.MONOSPACE
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        setSingleLine(true)
        background = null
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    hexRow.addView(hexEt)
    sheet.addView(hexRow)

    lateinit var rSeek: SeekBar
    lateinit var gSeek: SeekBar
    lateinit var bSeek: SeekBar
    lateinit var rValTv: TextView
    lateinit var gValTv: TextView
    lateinit var bValTv: TextView

    fun refreshPreview(updateHexField: Boolean) {
        curColor = Color.rgb(curR, curG, curB)
        val luma = (0.299f * curR + 0.587f * curG + 0.114f * curB) / 255f
        val fg = if (luma > 0.58f) 0xFF111318.toInt() else Color.WHITE
        previewBox.background = MiuiWidgets.roundedBg(curColor, dpPx(14).toFloat(), palette.divider, dpPx(1))
        previewHexTv.text = MaterialMonetPalette.formatHex(curColor)
        previewHexTv.setTextColor(fg)
        previewRgbTv.text = "RGB($curR, $curG, $curB)"
        previewRgbTv.setTextColor(fg)
        rValTv.text = curR.toString()
        gValTv.text = curG.toString()
        bValTv.text = curB.toString()
        if (updateHexField && !updatingFromEdit) {
            updatingFromSlider = true
            val hex = MaterialMonetPalette.formatHex(curColor)
            if (hexEt.text?.toString() != hex) {
                hexEt.setText(hex)
                hexEt.setSelection(hex.length)
            }
            updatingFromSlider = false
        }
    }

    fun makeChannelSlider(label: String, tint: Int, initVal: Int, onVal: (Int) -> Unit): Pair<SeekBar, TextView> {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpPx(3), 0, dpPx(3))
        }
        row.addView(TextView(activity).apply {
            text = label
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(tint)
            layoutParams = LinearLayout.LayoutParams(dpPx(22), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        val sb = SeekBar(activity).apply {
            max = 255
            progress = initVal
            configureDialogSeekBar(this, tint, palette.divider, dpPx)
            layoutParams = LinearLayout.LayoutParams(0, dpPx(38), 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        onVal(p)
                        refreshPreview(updateHexField = true)
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    val p = (s?.progress ?: initVal).coerceIn(0, 255)
                    onVal(p)
                    refreshPreview(updateHexField = true)
                }
            })
        }
        val tv = TextView(activity).apply {
            text = initVal.toString()
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.END
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(dpPx(34), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        row.addView(sb)
        row.addView(tv)
        sheet.addView(row)
        return sb to tv
    }

    val (rs, rt) = makeChannelSlider("R", 0xFFEF4444.toInt(), curR) { curR = it }
    val (gs, gt) = makeChannelSlider("G", 0xFF16A34A.toInt(), curG) { curG = it }
    val (bs, bt) = makeChannelSlider("B", 0xFF2563EB.toInt(), curB) { curB = it }
    rSeek = rs; rValTv = rt
    gSeek = gs; gValTv = gt
    bSeek = bs; bValTv = bt

    hexEt.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) {
            if (updatingFromSlider) return
            val parsed = MaterialMonetPalette.parseHexColor(s?.toString()) ?: return
            updatingFromEdit = true
            curR = Color.red(parsed)
            curG = Color.green(parsed)
            curB = Color.blue(parsed)
            rSeek.progress = curR
            gSeek.progress = curG
            bSeek.progress = curB
            refreshPreview(updateHexField = false)
            updatingFromEdit = false
        }
    })

    sheet.addView(TextView(activity).apply {
        text = "精选快捷色板"
        textSize = 12f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(10), 0, dpPx(6))
    })
    val swatches = listOf(
        0xFF0EA5E9.toInt(), 0xFF3B82F6.toInt(), 0xFF6366F1.toInt(), 0xFF8B5CF6.toInt(), 0xFFEC4899.toInt(), 0xFFF43F5E.toInt(),
        0xFFF97316.toInt(), 0xFFEAB308.toInt(), 0xFF22C55E.toInt(), 0xFF14B8A6.toInt(), 0xFFFFFFFF.toInt(), 0xFF14161B.toInt()
    )
    for (rowSw in swatches.chunked(6)) {
        val sRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(7) }
        }
        for (swColor in rowSw) {
            sRow.addView(View(activity).apply {
                background = MiuiWidgets.roundedBg(swColor, dpPx(13).toFloat(), palette.divider, dpPx(1))
                layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(26)).apply {
                    marginStart = dpPx(4)
                    marginEnd = dpPx(4)
                }
                setOnClickListener {
                    curR = Color.red(swColor)
                    curG = Color.green(swColor)
                    curB = Color.blue(swColor)
                    rSeek.progress = curR
                    gSeek.progress = curG
                    bSeek.progress = curB
                    refreshPreview(updateHexField = true)
                }
            })
        }
        sheet.addView(sRow)
    }

    refreshPreview(updateHexField = false)

    val btnBar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dpPx(10), 0, 0)
    }
    btnBar.addView(MiuiWidgets.makeChip(activity, "取消", selected = false, palette = palette, dpPx = dpPx) {
        dlg.dismiss()
    })
    btnBar.addView(MiuiWidgets.makeChip(activity, confirmLabel, selected = true, palette = palette, dpPx = dpPx, solidPrimary = true) {
        dlg.dismiss()
        onPicked(curColor)
    })
    sheet.addView(btnBar)

    dlg.setContentView(sheet)
    val dm = activity.resources.displayMetrics
    dlg.window?.setLayout((dm.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    showDialogSafely(activity, dlg)
}

internal fun configureDialogSeekBar(
    sb: SeekBar,
    tintColor: Int,
    bgTintColor: Int,
    dpPx: (Int) -> Int
) {
    sb.progressTintList = ColorStateList.valueOf(tintColor)
    sb.thumbTintList = ColorStateList.valueOf(tintColor)
    sb.progressBackgroundTintList = ColorStateList.valueOf(bgTintColor)
    sb.splitTrack = false
    sb.minimumHeight = dpPx(38)
    val hPad = dpPx(12)
    sb.setPadding(hPad, dpPx(6), hPad, dpPx(6))
    sb.setOnTouchListener { v, ev ->
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                v.parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        false
    }
}
