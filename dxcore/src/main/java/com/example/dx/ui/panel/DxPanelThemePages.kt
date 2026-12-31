package com.example.dx.ui.panel

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.FeatureManager
import com.example.dx.feature.bubbleTheme.BubbleThemeFeature
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.components.DotLineSonnerHost
import com.example.dx.feature.personal.DxUnifiedCardKit
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.infra.ChatInputEffectsEngine
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxConfigShareCodec
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.DxThemePackEngine
import com.example.dx.infra.TabPurifyEngine
import java.io.File
import java.util.Locale
import com.example.dx.ui.panel.DxPanelDialog.copyText
import com.example.dx.ui.panel.DxPanelDialog.showDialogSafely

internal fun DxPanelSession.renderThemePage() {
    val cfg = featureManager.config
    val localThemesDir = File(featureManager.reportDir, "themes")

    fun collectAllThemePacks(): List<DxThemePackEngine.DxThemePack> {
        val merged = ArrayList<DxThemePackEngine.DxThemePack>(DxThemePackEngine.listAvailablePacks())
        val seen = merged.mapTo(HashSet()) { it.manifest.id }
        for (p in DxThemePackEngine.scanLocalThemePacks(localThemesDir)) {
            if (seen.add(p.manifest.id)) merged.add(p)
        }
        return merged
    }

    fun refreshLiveUiAfterThemeChange(reloadWallpaper: Boolean = false) {
        if (reloadWallpaper) {
            runCatching { GlobalBgFeature.reloadBackground() }
        }
        DxFontManager.onFontScaleChanged(cfg.getFontScalePct(), root)
        BubbleThemeFeature.refreshRedPacketCardStyle(cfg.isRedPacketTransparentEnabled())
        BubbleThemeFeature.refreshChatTextColors()
        MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
        if (cfg.isFeatureEnabled("global_bg")) {
            GlobalBgFeature.refreshAllLiveActivities(cfg)
        }
    }

    fun applyThemeAndRefresh(pack: DxThemePackEngine.DxThemePack) {
        val applied = DxThemePackEngine.applyThemePack(pack, cfg, activity)
        if (!applied.success) {
            showSonner(applied.errorMessage ?: applied.summary, DotLineSonnerHost.Tone.WARN)
            return
        }
        refreshLiveUiAfterThemeChange(reloadWallpaper = applied.mountedAssets?.wallpaperPath != null)
        showSonner(applied.summary, DotLineSonnerHost.Tone.SUCCESS)
        renderAll()
    }

    fun launchSafV1ThemePicker() {
        if (DxHostBaseSdk.isV2ModulePackActive()) {
            showSonner("V2 模块包优先级高于 V1，请前往 LSPosed DX 应用或 KSU WebUI 管理 V2 主题包", DotLineSonnerHost.Tone.WARN)
            return
        }
        GlobalBgFeature.launchThemePackPicker(activity) { ok, msg ->
            showSonner(msg, if (ok) DotLineSonnerHost.Tone.SUCCESS else DotLineSonnerHost.Tone.WARN)
            if (ok) renderAll()
        }
    }

    fun scanAndApplyFromV1Dir() {
        if (DxHostBaseSdk.isV2ModulePackActive()) {
            showSonner("当前由 V2 模块包接管，请先在模块管理器停用 V2 包后再切换 V1 主题", DotLineSonnerHost.Tone.WARN)
            return
        }
        val entries = DxThemePackEngine.scanV1DownloadFolderEntries(activity, localThemesDir)
        if (entries.isEmpty()) {
            showSonner(
                "未在 /sdcard/Download/DX_1/ 发现 .dxtheme / .zip / .json 文件，可直接点击「文件管理器选择」",
                DotLineSonnerHost.Tone.WARN
            )
            return
        }
        val opts = entries.map { entry ->
            Triple(
                DotLineGlyph.APPEARANCE,
                entry.displayName,
                "${formatV1EntrySize(entry.sizeBytes)} · 来源：${entry.sourceDirLabel}"
            )
        }
        DxUnifiedCardKit.showDotLineChoiceDialog(
            activity = activity,
            title = "选择 V1 主题包 (${entries.size})",
            subtitle = "目录：${DxThemePackEngine.V1_THEMES_DISPLAY_PATH}/（点击即刻校验并应用）",
            scheme = activeScheme,
            config = cfg,
            options = opts
        ) { which ->
            if (which !in entries.indices) return@showDotLineChoiceDialog
            val chosen = entries[which]
            val appCtx = activity.applicationContext ?: activity
            showSonner("正在校验并导入「${chosen.displayName}」…", DotLineSonnerHost.Tone.INFO)
            Thread({
                val res = DxThemePackEngine.importAndApplyScannedEntry(appCtx, chosen, cfg, localThemesDir)
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (res.success) {
                        refreshLiveUiAfterThemeChange(reloadWallpaper = res.mountedAssets?.wallpaperPath != null)
                        showSonner(res.summary, DotLineSonnerHost.Tone.SUCCESS)
                        renderAll()
                    } else {
                        showSonner(res.errorMessage ?: res.summary, DotLineSonnerHost.Tone.WARN)
                    }
                }
            }, "dx-v1-scan-import").start()
        }
    }

    val v2Active = DxHostBaseSdk.isV2ModulePackActive()
    val v2Summary = DxHostBaseSdk.getActiveV2Summary()

    if (v2Active && v2Summary != null) {
        contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "模块级 V2 深度接管状态（优先于 V1）", palette, dpPx))
        val v2Card = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
            background = MiuiWidgets.roundedBg(
                palette.cardBg,
                dpPx(16).toFloat(),
                strokeColor = palette.primary,
                strokePx = dpPx(2).coerceAtLeast(2)
            )
            setPadding(dpPx(16), dpPx(13), dpPx(16), dpPx(13))
        }
        val v2Head = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        v2Head.addView(TextView(activity).apply {
            text = "当前由模块级 V2 包接管"
            textSize = 14.8f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        v2Head.addView(
            MiuiWidgets.makeBadge(
                activity,
                "V2 · ${v2Summary.takeoverMode}",
                palette.primarySoftBg,
                palette.primarySoftText,
                dpPx
            )
        )
        v2Card.addView(v2Head)

        val disabledDesc = when {
            v2Summary.takeoverMode == DxHostBaseSdk.TAKEOVER_HEADLESS -> "全部内置 DL-UI 槽位已让权 (headless)"
            v2Summary.disabledSlots.isEmpty() -> "无禁用内置槽位（保留默认结构，接管视觉与资产）"
            else -> v2Summary.disabledSlots.sorted().joinToString(", ")
        }
        v2Card.addView(TextView(activity).apply {
            text = "包名：${v2Summary.packName} v${v2Summary.packVersion}（来源：${v2Summary.sourceLabel}）\n" +
                "接管模式：${v2Summary.takeoverMode}\n" +
                "禁用槽位：$disabledDesc"
            textSize = 11.8f
            setTextColor(palette.textPrimary)
            setLineSpacing(dp * 2.5f, 1f)
            setPadding(dpPx(11), dpPx(8), dpPx(11), dpPx(8))
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpPx(8); bottomMargin = dpPx(8) }
        })
        v2Card.addView(TextView(activity).apply {
            text = "如需切换或回滚，请前往 LSPosed DX 应用或 KSU WebUI 模块页操作；冲突的默认 DL-UI 开关已自动锁定（V2 > V1 优先级保护）。"
            textSize = 11.2f
            setTextColor(palette.textSecondary)
            setLineSpacing(dp * 2f, 1f)
        })
        contentBox.addView(v2Card)
    }

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "主题包管理与底座扩展（.dxtheme）", palette, dpPx))

    val sdkStatusCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(12))
    }
    val extSummary = try {
        DxThemePackEngine.getActiveExtensionSummary(activity)
    } catch (t: Throwable) {
        "主题扩展摘要读取失败：${t.message}"
    }
    val sdkSummary = try {
        DxHostBaseSdk.getStatusSummary()
    } catch (t: Throwable) {
        "底座 SDK 状态读取失败：${t.message}"
    }
    val hitReportText = try {
        DxHostBaseSdk.getAssetHitReportText()
    } catch (t: Throwable) {
        "资产命中诊断读取失败：${t.message}"
    }
    sdkStatusCard.addView(TextView(activity).apply {
        text = "当前主题扩展状态"
        textSize = 13.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    sdkStatusCard.addView(TextView(activity).apply {
        text = extSummary
        textSize = 11.6f
        setTextColor(palette.textSecondary)
        setLineSpacing(dp * 2f, 1f)
        setPadding(0, dpPx(4), 0, dpPx(8))
    })
    sdkStatusCard.addView(View(activity).apply {
        setBackgroundColor(palette.divider)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            1.coerceAtLeast(dpPx(1) / 2)
        ).apply { bottomMargin = dpPx(8) }
    })
    sdkStatusCard.addView(TextView(activity).apply {
        text = "DX 通用适配底座接口状态"
        textSize = 13.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    sdkStatusCard.addView(TextView(activity).apply {
        text = sdkSummary
        textSize = 11.4f
        typeface = Typeface.MONOSPACE
        setTextColor(palette.primarySoftText)
        setLineSpacing(dp * 2f, 1f)
        setPadding(dpPx(10), dpPx(7), dpPx(10), dpPx(7))
        background = MiuiWidgets.roundedBg(palette.primarySoftBg, dpPx(10).toFloat())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dpPx(5); bottomMargin = dpPx(10) }
    })

    sdkStatusCard.addView(TextView(activity).apply {
        text = "主题资产渲染命中诊断"
        textSize = 13.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    val hitReportTv = TextView(activity).apply {
        text = hitReportText
        textSize = 11.1f
        typeface = Typeface.MONOSPACE
        setTextColor(palette.textPrimary)
        setLineSpacing(dp * 2.2f, 1f)
        setPadding(dpPx(10), dpPx(8), dpPx(10), dpPx(8))
        background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(10).toFloat(), palette.divider, dpPx(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dpPx(5); bottomMargin = dpPx(8) }
    }
    sdkStatusCard.addView(hitReportTv)
    val diagBtnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
    }
    diagBtnRow.addView(MiuiWidgets.makeChip(activity, "刷新命中状态", false, palette, dpPx) {
        hitReportTv.text = try {
            DxHostBaseSdk.getAssetHitReportText()
        } catch (t: Throwable) {
            "读取失败：${t.message}"
        }
        showSonner("已刷新主题资产渲染命中诊断", DotLineSonnerHost.Tone.SUCCESS)
    })
    diagBtnRow.addView(MiuiWidgets.makeChip(activity, "复制诊断 JSON", true, palette, dpPx, solidPrimary = true) {
        val jsonDump = try {
            DxHostBaseSdk.dumpRegistryJson()
        } catch (t: Throwable) {
            "{\"error\":\"${t.message}\"}"
        }
        copyText(activity, "DX Asset Hit Diagnostics JSON", jsonDump)
        showSonner("已复制主题资产与底座注册表 JSON（${jsonDump.length} 字符）", DotLineSonnerHost.Tone.SUCCESS)
    })
    sdkStatusCard.addView(diagBtnRow)
    contentBox.addView(sdkStatusCard)

    val themePackCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(13), dpPx(16), dpPx(13))
    }
    val activePackId = cfg.getActiveThemePackId().ifBlank { DxThemePackEngine.BUILTIN_DEFAULT_ID }
    val allPacks = collectAllThemePacks()
    val activePackName = allPacks.firstOrNull { it.manifest.id == activePackId }?.manifest?.name ?: activePackId
    themePackCard.addView(TextView(activity).apply {
        text = if (v2Active && v2Summary != null) {
            "当前生效：${v2Summary.packName}（V2 模块接管中 · V1 切换已锁定）"
        } else {
            "当前主题包：$activePackName"
        }
        textSize = 14.2f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    themePackCard.addView(TextView(activity).apply {
        text = if (v2Active) {
            "已检测到模块级 V2 包接管（V2 > V1）；如需切换 V1 轻量主题，请先在 LSPosed DX 应用或 KSU WebUI 停用或卸载 V2 包。"
        } else {
            "共检测到 ${allPacks.size} 套可用主题包（支持 .dxtheme / .zip / .json，沙箱校验零代码执行）"
        }
        textSize = 11.3f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(3), 0, dpPx(7))
    })
    themePackCard.addView(TextView(activity).apply {
        text = "V1 主题包目录：${DxThemePackEngine.V1_THEMES_DISPLAY_PATH}/（支持自动扫描或系统文件管理器直选）"
        textSize = 11.2f
        setTextColor(palette.primarySoftText)
        setLineSpacing(dp * 1.8f, 1f)
        setPadding(dpPx(10), dpPx(7), dpPx(10), dpPx(7))
        background = MiuiWidgets.roundedBg(palette.primarySoftBg, dpPx(10).toFloat())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(10) }
    })

    for (packChunk in allPacks.take(6).chunked(2)) {
        val packRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(7) }
        }
        packChunk.forEachIndexed { idx, pack ->
            val isSel = !v2Active && pack.manifest.id == activePackId
            val chip = MiuiWidgets.makeChip(
                activity, pack.manifest.name, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
            ) {
                if (v2Active) {
                    showSonner("当前由 V2 模块包接管，请先在模块管理器停用 V2 包后再切换 V1 主题", DotLineSonnerHost.Tone.WARN)
                } else {
                    applyThemeAndRefresh(pack)
                }
            }
            if (v2Active) chip.alpha = 0.48f
            chip.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx == 0 && packChunk.size > 1) marginEnd = dpPx(7)
            }
            packRow.addView(chip)
        }
        themePackCard.addView(packRow)
    }

    val packQuickRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dpPx(4); bottomMargin = dpPx(7) }
    }
    val safPickBtn = MiuiWidgets.makeChip(
        activity,
        if (v2Active) "文件管理器选择（V2 锁定）" else "文件管理器选择 (.dxtheme)",
        selected = !v2Active,
        palette = palette,
        dpPx = dpPx,
        solidPrimary = !v2Active
    ) {
        launchSafV1ThemePicker()
    }.apply {
        if (v2Active) alpha = 0.48f
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f).apply {
            marginEnd = dpPx(7)
        }
    }
    val autoScanBtn = MiuiWidgets.makeChip(
        activity,
        "自动扫描 DX_1",
        selected = false,
        palette = palette,
        dpPx = dpPx
    ) {
        scanAndApplyFromV1Dir()
    }.apply {
        if (v2Active) alpha = 0.48f
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f)
    }
    packQuickRow.addView(safPickBtn)
    packQuickRow.addView(autoScanBtn)
    themePackCard.addView(packQuickRow)

    val packActionRow1 = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(7) }
    }
    val v1ImportBtn = MiuiWidgets.makeChip(
        activity,
        if (v2Active) "V1 导入已锁定（V2 接管中）" else "粘贴 JSON / 导入向导",
        selected = false,
        palette = palette,
        dpPx = dpPx
    ) {
        if (v2Active) {
            showSonner("V2 模块包优先级高于 V1，请前往 LSPosed DX 应用或 KSU WebUI 管理 V2 主题包", DotLineSonnerHost.Tone.WARN)
        } else {
            showThemeImportDialog(
                activity = activity,
                cfg = cfg,
                themesDir = localThemesDir,
                scheme = activeScheme,
                palette = palette,
                dpPx = dpPx,
                onAppliedResult = { ok, msg ->
                    if (ok) {
                        refreshLiveUiAfterThemeChange(reloadWallpaper = true)
                        showSonner(msg, DotLineSonnerHost.Tone.SUCCESS)
                        renderAll()
                    } else {
                        showSonner(msg, DotLineSonnerHost.Tone.WARN)
                    }
                }
            ) { importedPack ->
                applyThemeAndRefresh(importedPack)
            }
        }
    }.apply {
        if (v2Active) alpha = 0.48f
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpPx(7)
        }
    }
    packActionRow1.addView(v1ImportBtn)
    packActionRow1.addView(MiuiWidgets.makeChip(
        activity, "导出为 .dxtheme", selected = false, palette = palette, dpPx = dpPx
    ) {
        showThemeExportDialog(
            activity = activity,
            cfg = cfg,
            themesDir = localThemesDir,
            palette = palette,
            dpPx = dpPx
        ) { msg ->
            showSonner(msg, DotLineSonnerHost.Tone.SUCCESS)
            renderAll()
        }
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    themePackCard.addView(packActionRow1)

    val packActionRow2 = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
    }
    if (allPacks.size > 3) {
        packActionRow2.addView(MiuiWidgets.makeChip(activity, "全部主题包(${allPacks.size})", false, palette, dpPx) {
            if (v2Active) {
                showSonner("当前由 V2 模块包接管，请先在模块管理器停用 V2 包后再切换 V1 主题", DotLineSonnerHost.Tone.WARN)
                return@makeChip
            }
            val opts = allPacks.map {
                Triple(
                    DotLineGlyph.APPEARANCE,
                    it.manifest.name,
                    "v${it.manifest.version} · ${it.manifest.author}${if (it.isBuiltIn) " · 内置" else " · 本地"}"
                )
            }
            DxUnifiedCardKit.showDotLineChoiceDialog(
                activity = activity,
                title = "选择 DX 主题包",
                subtitle = "共 ${allPacks.size} 套可用主题包（点击立即切换）",
                scheme = activeScheme,
                config = cfg,
                options = opts
            ) { which ->
                if (which in allPacks.indices) {
                    applyThemeAndRefresh(allPacks[which])
                }
            }
        }.apply {
            if (v2Active) alpha = 0.48f
        })
    }
    packActionRow2.addView(MiuiWidgets.makeChip(activity, "恢复默认主题", false, palette, dpPx) {
        if (v2Active) {
            showSonner("当前由 V2 模块包接管，请前往 LSPosed DX 应用或 KSU WebUI 点击「一键回滚默认 DL-UI」", DotLineSonnerHost.Tone.WARN)
            return@makeChip
        }
        val restored = DxThemePackEngine.restoreDefaultDotLineTheme(cfg, activity)
        DxFontManager.onFontScaleChanged(cfg.getFontScalePct(), root)
        BubbleThemeFeature.refreshRedPacketCardStyle(cfg.isRedPacketTransparentEnabled())
        BubbleThemeFeature.refreshChatTextColors()
        MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
        if (cfg.isFeatureEnabled("global_bg")) GlobalBgFeature.refreshAllLiveActivities(cfg)
        showSonner(restored.summary, DotLineSonnerHost.Tone.INFO)
        renderAll()
    }.apply {
        if (v2Active) alpha = 0.48f
    })
    themePackCard.addView(packActionRow2)
    contentBox.addView(themePackCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "配置码分享（DX2 优先 · 兼容 DX1）", palette, dpPx))
    val shareCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(14), dpPx(16), dpPx(14))
    }
    val liveCode = DxConfigShareCodec.exportCode(cfg)
    val customCount = DxConfigShareCodec.inspectCode(liveCode).getOrDefault(0)
    shareCard.addView(TextView(activity).apply {
        text = "当前 DX2 精简配置码（已打包 $customCount 项 · ${liveCode.length} 位）"
        textSize = 14f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    shareCard.addView(TextView(activity).apply {
        text = "采用二进制差分 + CRC16 校验，零隐私数据，支持导出 DX2- 及向下兼容旧版 DX1- 导入。"
        textSize = 11.3f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(3), 0, dpPx(9))
    })
    shareCard.addView(TextView(activity).apply {
        text = if (liveCode.length > 72) "${liveCode.take(72)}…" else liveCode
        textSize = 11.8f
        typeface = Typeface.MONOSPACE
        setTextColor(palette.textPrimary)
        setPadding(dpPx(11), dpPx(9), dpPx(11), dpPx(9))
        background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(10) }
    })
    val cfgBtnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    cfgBtnRow.addView(MiuiWidgets.makeChip(
        activity, "一键复制 DX2", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
    ) {
        copyText(activity, "DX2 Config", liveCode)
        showSonner("已复制 DX2 配置码（${liveCode.length} 字符）", DotLineSonnerHost.Tone.SUCCESS)
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
            marginEnd = dpPx(7)
        }
    })
    cfgBtnRow.addView(MiuiWidgets.makeChip(
        activity, "导入 DX2/DX1", selected = false, palette = palette, dpPx = dpPx
    ) {
        showConfigImportDialog(activity, featureManager, palette, dpPx, root) {
            renderAll()
        }
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpPx(7)
        }
    })
    cfgBtnRow.addView(MiuiWidgets.makeChip(
        activity, "详情/分享", selected = false, palette = palette, dpPx = dpPx
    ) {
        showConfigShareDialog(activity, cfg, palette, dpPx)
    })
    shareCard.addView(cfgBtnRow)
    contentBox.addView(shareCard)
}

internal fun showConfigShareDialog(
    activity: Activity,
    cfg: DxConfig,
    palette: MiuiPalette,
    dpPx: (Int) -> Int
) {
    val code = DxConfigShareCodec.exportCode(cfg)
    val count = DxConfigShareCodec.inspectCode(code).getOrDefault(0)

    val dlg = Dialog(activity)
    dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = MiuiWidgets.roundedBg(palette.surface, dpPx(22).toFloat(), palette.divider, dpPx(1))
        setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(16))
    }
    sheet.addView(TextView(activity).apply {
        text = "分享 DX 配置码"
        textSize = 17f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    sheet.addView(TextView(activity).apply {
        text = "已采用 DX2 紧凑二进制差分编码打包 $count 项个性化设置（共 ${code.length} 位，比旧版缩短 60–80%，兼容 DX1/DX2 导入，含 CRC16 校验，零隐私数据）"
        textSize = 11.5f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(4), 0, dpPx(12))
    })

    val codeBox = TextView(activity).apply {
        text = code
        textSize = 12f
        typeface = Typeface.MONOSPACE
        setTextColor(palette.textPrimary)
        setTextIsSelectable(true)
        setPadding(dpPx(12), dpPx(12), dpPx(12), dpPx(12))
        background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(13).toFloat(), palette.divider, dpPx(1))
        maxLines = 8
    }
    val codeScroll = ScrollView(activity).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(12) }
        addView(codeBox)
    }
    sheet.addView(codeScroll)

    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
    }
    btnRow.addView(MiuiWidgets.makeChip(activity, "关闭", selected = false, palette = palette, dpPx = dpPx) {
        dlg.dismiss()
    })
    btnRow.addView(MiuiWidgets.makeChip(activity, "系统分享", selected = false, palette = palette, dpPx = dpPx) {
        try {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "DX 点线 UI 配置分享码")
                putExtra(Intent.EXTRA_TEXT, code)
            }
            activity.startActivity(Intent.createChooser(shareIntent, "分享 DX 配置码"))
        } catch (t: Throwable) {
            Toast.makeText(activity, "拉起分享失败，请直接复制配置码", Toast.LENGTH_SHORT).show()
        }
    })
    btnRow.addView(MiuiWidgets.makeChip(activity, "复制配置码", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("DX Config", code))
        Toast.makeText(activity, "已复制 DX 配置码（${code.length} 字符）", Toast.LENGTH_SHORT).show()
        dlg.dismiss()
    })
    sheet.addView(btnRow)

    dlg.setContentView(sheet)
    val dm = activity.resources.displayMetrics
    dlg.window?.setLayout((dm.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    showDialogSafely(activity, dlg)
}

internal fun showConfigImportDialog(
    activity: Activity,
    featureManager: FeatureManager,
    palette: MiuiPalette,
    dpPx: (Int) -> Int,
    panelRoot: View? = null,
    onImported: () -> Unit
) {
    val dlg = Dialog(activity)
    dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = MiuiWidgets.roundedBg(palette.surface, dpPx(22).toFloat(), palette.divider, dpPx(1))
        setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(16))
    }
    sheet.addView(TextView(activity).apply {
        text = "导入 DX 配置码（DX2 / DX1）"
        textSize = 17f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    sheet.addView(TextView(activity).apply {
        text = "优先支持精简 DX2-... 配置码，同时向下兼容旧版 DX1-...（允许含空格/换行），校验通过即刻热生效"
        textSize = 11.5f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(4), 0, dpPx(10))
    })

    val statusTv = TextView(activity).apply {
        text = "等待粘贴 DX2- 或 DX1- 配置码…"
        textSize = 12f
        setTextColor(palette.textSecondary)
        setPadding(0, 0, 0, dpPx(8))
    }

    val inputEt = EditText(activity).apply {
        hint = "DX2-XXXX...-XXXX（兼容 DX1-...）"
        textSize = 12.5f
        typeface = Typeface.MONOSPACE
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        minLines = 3
        maxLines = 6
        gravity = Gravity.TOP or Gravity.START
        setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
        background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(13).toFloat(), palette.divider, dpPx(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(8) }
    }

    fun updatePreview(raw: String) {
        if (raw.isBlank()) {
            statusTv.text = "等待粘贴 DX2- 或 DX1- 配置码…"
            statusTv.setTextColor(palette.textSecondary)
            return
        }
        val upper = raw.trim().uppercase()
        val fmtTag = when {
            upper.startsWith("DX2-") -> "DX2"
            upper.startsWith("DX1-") -> "DX1"
            else -> ""
        }
        val check = DxConfigShareCodec.inspectCode(raw)
        if (check.isSuccess) {
            statusTv.text = "✓ $fmtTag 校验通过：检测到 ${check.getOrDefault(0)} 项配置设置，点击导入立即生效"
            statusTv.setTextColor(palette.successText)
        } else {
            statusTv.text = "✗ ${check.exceptionOrNull()?.message ?: "配置码格式无效"}"
            statusTv.setTextColor(palette.warnText)
        }
    }

    inputEt.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) {
            updatePreview(s?.toString().orEmpty())
        }
    })

    try {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString()?.trim()
        val upperClip = clip?.uppercase().orEmpty()
        if (!clip.isNullOrEmpty() && (upperClip.startsWith("DX2-") || upperClip.startsWith("DX1-"))) {
            inputEt.setText(clip)
            updatePreview(clip)
        }
    } catch (_: Throwable) {
    }

    sheet.addView(inputEt)
    sheet.addView(statusTv)

    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dpPx(6), 0, 0)
    }
    btnRow.addView(MiuiWidgets.makeChip(activity, "粘贴剪贴板", selected = false, palette = palette, dpPx = dpPx) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
        if (clip.isBlank()) {
            Toast.makeText(activity, "剪贴板为空", Toast.LENGTH_SHORT).show()
        } else {
            inputEt.setText(clip)
            updatePreview(clip)
        }
    })
    btnRow.addView(MiuiWidgets.makeChip(activity, "取消", selected = false, palette = palette, dpPx = dpPx) {
        dlg.dismiss()
    })
    btnRow.addView(MiuiWidgets.makeChip(activity, "导入并生效", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true) {
        val raw = inputEt.text?.toString().orEmpty()
        val cfg = featureManager.config
        val res = DxConfigShareCodec.importCode(raw, cfg)
        if (res.isFailure) {
            Toast.makeText(activity, res.exceptionOrNull()?.message ?: "导入失败", Toast.LENGTH_LONG).show()
            return@makeChip
        }

        GlobalBgFeature.registerLiveActivity(activity)
        for (k in DxConfig.ALL_FEATURE_KEYS) {
            try {
                featureManager.toggleFeature(k, cfg.isFeatureEnabled(k))
            } catch (_: Throwable) {
            }
        }
        DxFontManager.onFontScaleChanged(cfg.getFontScalePct(), panelRoot)
        BubbleThemeFeature.refreshRedPacketCardStyle(cfg.isRedPacketTransparentEnabled())
        BubbleThemeFeature.refreshChatTextColors()
        GlobalBgFeature.refreshAllLiveActivities(cfg)
        TabPurifyEngine.registerActivity(activity)
        TabPurifyEngine.refreshAllLiveActivities(cfg)
        MePersonalHubEngine.registerActivity(activity)
        MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
        ChatInputEffectsEngine.onSettingsChanged()
        dlg.dismiss()
        Toast.makeText(activity, res.getOrThrow().summary, Toast.LENGTH_LONG).show()
        onImported()
    })
    sheet.addView(btnRow)

    dlg.setContentView(sheet)
    val dm = activity.resources.displayMetrics
    dlg.window?.setLayout((dm.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    showDialogSafely(activity, dlg)
}

private fun formatV1EntrySize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0))
    bytes > 0L -> "${((bytes + 1023L) / 1024L).coerceAtLeast(1L)} KB"
    else -> "未知大小"
}

internal fun showThemeImportDialog(
    activity: Activity,
    cfg: DxConfig,
    themesDir: File,
    scheme: MaterialMonetScheme,
    palette: MiuiPalette,
    dpPx: (Int) -> Int,
    onAppliedResult: ((Boolean, String) -> Unit)? = null,
    onImported: (DxThemePackEngine.DxThemePack) -> Unit
) {
    val dlg = Dialog(activity)
    dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = MiuiWidgets.roundedBg(palette.surface, dpPx(22).toFloat(), palette.divider, dpPx(1))
        setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(16))
    }
    sheet.addView(TextView(activity).apply {
        text = "导入 V1 主题包 (.dxtheme)"
        textSize = 17f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    sheet.addView(TextView(activity).apply {
        text = "V1 主题包目录：${DxThemePackEngine.V1_THEMES_DISPLAY_PATH}/（支持自动扫描或系统文件管理器直选，亦可粘贴主题 JSON 清单，沙箱校验零代码执行）。"
        textSize = 11.4f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(4), 0, dpPx(10))
    })

    val pickerRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(10) }
    }
    pickerRow.addView(MiuiWidgets.makeChip(
        activity, "文件管理器选择 (.dxtheme)", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
    ) {
        dlg.dismiss()
        GlobalBgFeature.launchThemePackPicker(activity) { ok, msg ->
            if (onAppliedResult != null) {
                onAppliedResult.invoke(ok, msg)
            } else {
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            }
        }
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f).apply {
            marginEnd = dpPx(7)
        }
    })
    pickerRow.addView(MiuiWidgets.makeChip(
        activity, "自动扫描 DX_1", selected = false, palette = palette, dpPx = dpPx
    ) {
        val entries = DxThemePackEngine.scanV1DownloadFolderEntries(activity, themesDir)
        if (entries.isEmpty()) {
            Toast.makeText(
                activity,
                "未在 /sdcard/Download/DX_1/ 发现 .dxtheme / .zip / .json 文件，可直接点击「文件管理器选择」",
                Toast.LENGTH_LONG
            ).show()
            return@makeChip
        }
        val opts = entries.map { entry ->
            Triple(
                DotLineGlyph.APPEARANCE,
                entry.displayName,
                "${formatV1EntrySize(entry.sizeBytes)} · 来源：${entry.sourceDirLabel}"
            )
        }
        DxUnifiedCardKit.showDotLineChoiceDialog(
            activity = activity,
            title = "选择 V1 主题包 (${entries.size})",
            subtitle = "目录：${DxThemePackEngine.V1_THEMES_DISPLAY_PATH}/（已通过沙箱安全校验，点击立即导入并生效）",
            scheme = scheme,
            config = cfg,
            options = opts
        ) { which ->
            if (which !in entries.indices) return@showDotLineChoiceDialog
            val chosen = entries[which]
            val appCtx = activity.applicationContext ?: activity
            dlg.dismiss()
            Thread({
                val res = DxThemePackEngine.importAndApplyScannedEntry(appCtx, chosen, cfg, themesDir)
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    val msg = if (res.success) res.summary else (res.errorMessage ?: res.summary)
                    if (onAppliedResult != null) {
                        onAppliedResult.invoke(res.success, msg)
                    } else {
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }, "dx-v1-dialog-scan-import").start()
        }
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f)
    })
    sheet.addView(pickerRow)

    val statusTv = TextView(activity).apply {
        text = "或粘贴 .dxtheme JSON 清单内容："
        textSize = 11.8f
        setTextColor(palette.textSecondary)
        setPadding(0, 0, 0, dpPx(6))
    }
    sheet.addView(statusTv)

    val jsonEt = EditText(activity).apply {
        hint = "{\"manifest\":{\"id\":\"my_theme\",\"name\":\"我的主题\"},\"tokens\":{...}}"
        textSize = 11.5f
        typeface = Typeface.MONOSPACE
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        minLines = 4
        maxLines = 8
        gravity = Gravity.TOP or Gravity.START
        setPadding(dpPx(11), dpPx(9), dpPx(11), dpPx(9))
        background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(12).toFloat(), palette.divider, dpPx(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(10) }
    }
    sheet.addView(jsonEt)

    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
    }
    btnRow.addView(MiuiWidgets.makeChip(activity, "粘贴剪贴板", false, palette, dpPx) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
        if (clip.isBlank()) {
            Toast.makeText(activity, "剪贴板为空", Toast.LENGTH_SHORT).show()
        } else {
            jsonEt.setText(clip)
        }
    })
    btnRow.addView(MiuiWidgets.makeChip(activity, "取消", false, palette, dpPx) {
        dlg.dismiss()
    })
    btnRow.addView(MiuiWidgets.makeChip(activity, "校验并应用", true, palette, dpPx, solidPrimary = true) {
        val raw = jsonEt.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) {
            Toast.makeText(activity, "请先粘贴 .dxtheme JSON 内容或点击上方扫描本地文件", Toast.LENGTH_SHORT).show()
            return@makeChip
        }
        val parsed = DxThemePackEngine.parseFromJson(raw)
        if (parsed.isFailure) {
            Toast.makeText(activity, "主题校验失败：${parsed.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
            return@makeChip
        }
        val pack = parsed.getOrThrow()
        var savedPath = ""
        try {
            val targetDir = File(DxThemePackEngine.EXTERNAL_THEMES_DIR).takeIf { it.exists() || it.mkdirs() }
                ?: themesDir.apply { mkdirs() }
            val outFile = File(targetDir, "${pack.manifest.id}.json")
            outFile.writeText(raw, Charsets.UTF_8)
            savedPath = outFile.absolutePath
            DxThemePackEngine.writeThemeBytesToV1DownloadDir(
                context = activity,
                fileName = "${pack.manifest.id}.json",
                bytes = raw.toByteArray(Charsets.UTF_8),
                mimeType = "application/json"
            )
        } catch (_: Throwable) {
        }
        dlg.dismiss()
        onImported(pack.copy(sourcePath = savedPath))
    })
    sheet.addView(btnRow)

    dlg.setContentView(sheet)
    val dm = activity.resources.displayMetrics
    dlg.window?.setLayout((dm.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    showDialogSafely(activity, dlg)
}

internal fun showThemeExportDialog(
    activity: Activity,
    cfg: DxConfig,
    themesDir: File,
    palette: MiuiPalette,
    dpPx: (Int) -> Int,
    onExported: (String) -> Unit
) {
    val dlg = Dialog(activity)
    dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = MiuiWidgets.roundedBg(palette.surface, dpPx(22).toFloat(), palette.divider, dpPx(1))
        setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(16))
    }
    sheet.addView(TextView(activity).apply {
        text = "导出当前配置为 .dxtheme"
        textSize = 17f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    sheet.addView(TextView(activity).apply {
        text = "将当前配色、圆角、顶底栏、动效与本地素材打包为标准 .dxtheme 文件，保存至 ${DxThemePackEngine.V1_THEMES_DISPLAY_PATH}/ 并复制 JSON 清单。"
        textSize = 11.4f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(4), 0, dpPx(10))
    })

    val idEt = EditText(activity).apply {
        setText("my_dotline_theme")
        hint = "主题 ID（小写字母/数字/下划线）"
        textSize = 13f
        setSingleLine(true)
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        setPadding(dpPx(11), dpPx(9), dpPx(11), dpPx(9))
        background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(8) }
    }
    val nameEt = EditText(activity).apply {
        setText("我的点线主题")
        hint = "主题显示名称"
        textSize = 13f
        setSingleLine(true)
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        setPadding(dpPx(11), dpPx(9), dpPx(11), dpPx(9))
        background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(12) }
    }
    sheet.addView(idEt)
    sheet.addView(nameEt)

    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
    }
    btnRow.addView(MiuiWidgets.makeChip(activity, "取消", false, palette, dpPx) {
        dlg.dismiss()
    })
    btnRow.addView(MiuiWidgets.makeChip(activity, "导出并复制", true, palette, dpPx, solidPrimary = true) {
        val rawId = idEt.text?.toString()?.trim()?.lowercase().orEmpty()
            .replace(Regex("[^a-z0-9_\\-]"), "_")
            .ifBlank { "my_dotline_theme" }
        val safeId = if (rawId.length < 2) "dx_$rawId" else rawId.take(48)
        val themeName = nameEt.text?.toString()?.trim().orEmpty().ifBlank { safeId }
        try {
            val exported = DxThemePackEngine.exportCurrentThemePack(
                config = cfg,
                id = safeId,
                name = themeName,
                themesDir = themesDir,
                context = activity
            ).getOrThrow()
            val savedNote = exported.v1DownloadDisplayPath?.let { "，已保存至 $it" }
                ?: "，已保存至 ${exported.localFile.name}"
            copyText(activity, "DX Theme ($safeId)", exported.jsonManifest)
            dlg.dismiss()
            onExported("已导出主题「$themeName」并复制 JSON$savedNote")
        } catch (t: Throwable) {
            Toast.makeText(activity, "导出失败：${t.message}", Toast.LENGTH_LONG).show()
        }
    })
    sheet.addView(btnRow)

    dlg.setContentView(sheet)
    val dm = activity.resources.displayMetrics
    dlg.window?.setLayout((dm.widthPixels * 0.88).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    showDialogSafely(activity, dlg)
}
