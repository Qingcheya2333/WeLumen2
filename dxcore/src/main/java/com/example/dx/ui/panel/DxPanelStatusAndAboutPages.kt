package com.example.dx.ui.panel

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.FeatureManager
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.ui.components.DotLineSonnerHost
import com.example.dx.infra.DxStealthCleanup
import com.example.dx.infra.Diagnostics
import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxLog
import com.example.dx.ui.components.DotLineSponsorLensOverlay
import com.example.dx.ui.components.DotLineSponsorSphereCardFactory
import com.example.dx.ui.components.DxSponsorItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.dx.ui.panel.DxPanelDialog.DOTLINE_PHILOSOPHY
import com.example.dx.ui.panel.DxPanelDialog.LogExportResult
import com.example.dx.ui.panel.DxPanelDialog.Page
import com.example.dx.ui.panel.DxPanelDialog.canShowDialogOnActivity
import com.example.dx.ui.panel.DxPanelDialog.copyText
import com.example.dx.ui.panel.DxPanelDialog.showDialogSafely

private const val AUTHOR_NAME = "阿詀"
private const val COAUTHOR_ANTIGRAVITY = "Antigravity"
private const val COAUTHOR_XIAOTENGQUAN = "小藤泉"
private const val COAUTHOR_TONG = "恸"
private const val COAUTHOR_MAOER = "猫儿这个可爱"
private const val ASSET_AUTHOR_AVATAR = "about/author_avatar.png"
private const val ASSET_COAUTHOR_AVATAR = "about/coauthor_avatar.png"
private const val ASSET_COAUTHOR_XIAOTENGQUAN = "about/coauthor_xiaotengquan.png"
private const val ASSET_COAUTHOR_TONG = "about/coauthor_tong.png"
private const val ASSET_COAUTHOR_MAOER = "about/coauthor_maoer.png"
private const val ASSET_REWARD_QR = "about/reward_qr.png"

@Volatile private var cachedAuthorAvatar: Bitmap? = null
@Volatile private var cachedCoauthorAvatar: Bitmap? = null
@Volatile private var cachedXiaoTengQuanAvatar: Bitmap? = null
@Volatile private var cachedTongAvatar: Bitmap? = null
@Volatile private var cachedMaoErAvatar: Bitmap? = null
@Volatile private var cachedRewardQr: Bitmap? = null

private data class SponsorBubble(
    val displayName: String,
    val monogram: String,
    val lightTop: Int,
    val lightBottom: Int,
    val darkTop: Int,
    val darkBottom: Int,
    val ringColor: Int,
    val lightText: Int,
    val darkText: Int
)

internal fun DxPanelSession.renderModuleStatusPage() {
    val cfg = featureManager.config
    val report = featureManager.diagnostics.lastReport ?: featureManager.runDiagnostics(false)
    val isHealthy = !report.isTargetCatalogEmpty &&
        report.zeroHookFeatureCount == 0 &&
        report.featureAnchorsResolvedCount == report.features.size
    val scanning = featureManager.isDexScanRunning()

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "运行体检与真实锚点状态", palette, dpPx))
    val scanCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(15), dpPx(16), dpPx(15))
    }
    val scanHeader = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    scanHeader.addView(TextView(activity).apply {
        text = "模块运行体检"
        textSize = 15.8f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    val (diagBadgeText, diagBadgeBg, diagBadgeFg) = when {
        scanning -> Triple("扫描中", palette.primarySoftBg, palette.primarySoftText)
        report.isTargetCatalogEmpty -> Triple("未加载目标库", palette.errorBg, palette.errorText)
        report.zeroHookFeatureCount > 0 -> Triple("空挂钩异常", palette.errorBg, palette.errorText)
        isHealthy -> Triple("健康就绪", palette.successBg, palette.successText)
        else -> Triple("存在缺失锚点", palette.warnBg, palette.warnText)
    }
    scanHeader.addView(MiuiWidgets.makeBadge(activity, diagBadgeText, diagBadgeBg, diagBadgeFg, dpPx))
    scanCard.addView(scanHeader)

    val resolvedCnt = report.countsByStatus[com.example.dx.anchor.AnchorStatus.RESOLVED] ?: 0
    val degradedCnt = report.countsByStatus[com.example.dx.anchor.AnchorStatus.RESOLVED_DEGRADED] ?: 0
    val missingCnt = report.countsByStatus[com.example.dx.anchor.AnchorStatus.MISSING] ?: 0
    val healthSummary = buildString {
        appendLine("宿主：${report.hostVersionName} (${report.hostVersionCode}) · 框架：${report.frameworkLabel}")
        appendLine("DEX 库：${report.dexProfileLabel.ifBlank { "内置预置库" }}")
        appendLine(
            "功能：就绪 ${report.featureAnchorsResolvedCount}/${report.features.size} · " +
                "已激活 ${report.activeFeatureCount} · 活跃 Hook ${featureManager.hooker.totalActiveHooks()}"
        )
        append("锚点（共 ${report.anchors.size}）：精确=$resolvedCnt · 降级=$degradedCnt · 缺失=$missingCnt")
    }
    scanCard.addView(TextView(activity).apply {
        text = healthSummary
        textSize = 11.5f
        setTextColor(palette.textSecondary)
        setLineSpacing(dp * 2f, 1f)
        setPadding(0, dpPx(6), 0, dpPx(8))
    })

    if (report.isTargetCatalogEmpty || report.zeroHookFeatureCount > 0) {
        scanCard.addView(TextView(activity).apply {
            text = if (report.isTargetCatalogEmpty) {
                "⚠ 目标锚点库为空 (anchorsTotal=0)，依赖锚点的功能均不可用，请检查模块完整性或点击下方手动扫描。"
            } else {
                "⚠ 检测到 ${report.zeroHookFeatureCount} 项已开启功能实际挂载 0 个 Hook（空挂钩异常），请查看体检明细。"
            }
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.errorText)
            setPadding(dpPx(10), dpPx(7), dpPx(10), dpPx(7))
            background = MiuiWidgets.roundedBg(palette.errorBg, dpPx(10).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(9) }
        })
    }

    val diagActionRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpPx(8) }
    }
    diagActionRow.addView(MiuiWidgets.makeChip(
        activity, "查看逐项体检明细", selected = false, palette = palette, dpPx = dpPx
    ) {
        showDiagnosticsDetailDialog(activity, report, palette, dpPx)
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpPx(7)
        }
    })
    diagActionRow.addView(MiuiWidgets.makeChip(
        activity, "刷新体检", selected = false, palette = palette, dpPx = dpPx
    ) {
        featureManager.runDiagnostics(forceRefresh = true, allowDexKitFallback = false)
        showSonner("已完成真实锚点与 Hook 状态复检", DotLineSonnerHost.Tone.INFO)
        renderAll()
    })
    scanCard.addView(diagActionRow)

    val scanProgressTv = TextView(activity).apply {
        text = if (scanning) "正在扫描本机微信 DEX，请稍候..." else ""
        textSize = 12f
        setTextColor(palette.primary)
        visibility = if (scanning) View.VISIBLE else View.GONE
        setPadding(0, 0, 0, dpPx(8))
    }
    scanCard.addView(scanProgressTv)

    lateinit var scanBtn: TextView
    scanBtn = TextView(activity).apply {
        text = if (scanning) "正在扫描..." else "手动扫描本机 DEX 库"
        textSize = 14f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(palette.onPrimary)
        setPadding(dpPx(14), dpPx(11), dpPx(14), dpPx(11))
        background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(13).toFloat())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        isClickable = true
        isFocusable = true
        setOnClickListener {
            if (featureManager.isDexScanRunning()) {
                Toast.makeText(activity, "DEX 扫描正在进行中，请稍候...", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            scanBtn.text = "扫描中..."
            scanBtn.isEnabled = false
            scanProgressTv.visibility = View.VISIBLE
            scanProgressTv.text = "正在扫描本机微信 DEX，请稍候..."

            featureManager.scanHostDexAsync(
                onProgress = { done, total, _ ->
                    activity.runOnUiThread {
                        if (dialog.isShowing) {
                            scanBtn.text = "扫描中 ($done/$total)"
                            scanProgressTv.text = "已完成 $done / $total ..."
                        }
                    }
                },
                onComplete = { summary, newReport ->
                    activity.runOnUiThread {
                        val msg = if (summary.nativeEngineError != null && summary.dexCount == 0) {
                            "扫描失败：${summary.nativeEngineError}"
                        } else if (!newReport.isTargetCatalogEmpty && newReport.featureAnchorsResolvedCount == newReport.features.size) {
                            "DEX 库扫描完成，所有功能已就绪"
                        } else {
                            "DEX 库扫描完成（${newReport.featureAnchorsResolvedCount}/${newReport.features.size} 项就绪，锚点=${newReport.anchors.size}）"
                        }
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                        if (dialog.isShowing) {
                            renderAll()
                        }
                    }
                }
            )
        }
    }
    scanCard.addView(scanBtn)
    contentBox.addView(scanCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "日志导出与安全清理", palette, dpPx))
    val secLogCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    secLogCard.addView(
        buildToggleRow(
            title = "关闭功能后自动清理 Hook 与缓存痕迹",
            checked = cfg.isAutoCleanupTracesEnabled()
        ) { checked ->
            cfg.setAutoCleanupTracesEnabled(checked)
            if (checked) {
                DxStealthCleanup.cleanupTempArtifacts(activity.applicationContext, featureManager.reportDir)
            }
        }
    )
    secLogCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    val cleanRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(11), dpPx(16), dpPx(11))
    }
    cleanRow.addView(TextView(activity).apply {
        text = "当前活跃 Hook：${featureManager.hooker.totalActiveHooks()} 个"
        textSize = 12.8f
        setTextColor(palette.textSecondary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    cleanRow.addView(MiuiWidgets.makeChip(
        activity, "停用并彻底清理痕迹", selected = false, palette = palette, dpPx = dpPx, danger = true
    ) {
        val sum = DxStealthCleanup.disableAllAndCleanTraces(
            appContext = activity.applicationContext,
            featureManager = featureManager,
            keepSettingsEntry = true
        )
        GlobalBgFeature.refreshAllLiveActivities(featureManager.config)
        Toast.makeText(
            activity,
            "已停用全部功能并清理 ${sum.unhookedCount} 项 Hook 与 ${sum.removedFiles} 个临时痕迹文件",
            Toast.LENGTH_LONG
        ).show()
        renderAll()
    })
    secLogCard.addView(cleanRow)
    secLogCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val exportBtnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(13))
    }
    val exportBtn = TextView(activity).apply {
        text = "导出错误日志"
        textSize = 13.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(palette.textPrimary)
        setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
        background = MiuiWidgets.rippleRoundedBg(palette.secondaryBtnBg, palette.ripple, dpPx(13).toFloat())
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpPx(8)
        }
        isClickable = true
        isFocusable = true
        attachPressFeedback(this, 0.96f)
        setOnClickListener {
            this@apply.isEnabled = false
            this@apply.text = "正在导出..."
            val appCtx = activity.applicationContext ?: activity
            Thread({
                val result = exportErrorLogToDownloads(appCtx, featureManager)
                activity.runOnUiThread {
                    this@apply.isEnabled = true
                    this@apply.text = "导出错误日志"
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        showLogExportDialog(result)
                    }
                }
            }, "dx-log-export").start()
        }
    }
    val shareLogBtn = TextView(activity).apply {
        text = "发送日志"
        textSize = 13.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(palette.onPrimary)
        setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
        background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(13).toFloat())
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        isClickable = true
        isFocusable = true
        attachPressFeedback(this, 0.96f)
        setOnClickListener {
            triggerExportAndShareLog(this@apply, "发送日志")
        }
    }
    exportBtnRow.addView(exportBtn)
    exportBtnRow.addView(shareLogBtn)
    secLogCard.addView(exportBtnRow)
    contentBox.addView(secLogCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "开屏动效与新手引导", palette, dpPx))
    val guideCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val openRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(12))
    }
    openRow.addView(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpPx(10)
        }
        addView(TextView(activity).apply {
            text = "重新播放 5 秒开屏动效"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
        })
        addView(TextView(activity).apply {
            text = "点线星轨原生矢量动画 + 48kHz 音效 + 线性马达震动"
            textSize = 11.2f
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(2), 0, 0)
        })
    })
    openRow.addView(MiuiWidgets.makeChip(
        activity, "立即播放", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
    ) {
        dialog.dismiss()
        DxOpeningAnimationOverlay.show(activity, featureManager, forcePreview = true)
    })
    guideCard.addView(openRow)
    guideCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    guideCard.addView(
        buildToggleRow(
            title = "首次安装自动播放开屏动效",
            checked = cfg.isOpeningAnimEnabled()
        ) { on ->
            cfg.setOpeningAnimEnabled(on)
            showSonner(if (on) "已开启首次开屏动效" else "已关闭首次开屏动效", DotLineSonnerHost.Tone.INFO)
        }
    )
    guideCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    guideCard.addView(
        buildToggleRow(
            title = "开屏原创立体声音效",
            checked = cfg.isOpeningAnimSoundEnabled()
        ) { on -> cfg.setOpeningAnimSoundEnabled(on) }
    )
    guideCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    guideCard.addView(
        buildToggleRow(
            title = "开屏线性马达同步震动",
            checked = cfg.isOpeningAnimHapticsEnabled()
        ) { on -> cfg.setOpeningAnimHapticsEnabled(on) }
    )
    guideCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    val guideRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(12))
    }
    guideRow.addView(TextView(activity).apply {
        text = "新手引导向导"
        textSize = 14f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    guideRow.addView(MiuiWidgets.makeChip(
        activity, "重置引导", selected = false, palette = palette, dpPx = dpPx
    ) {
        cfg.setOnboardingCompleted(false)
        showSonner("已重置新手引导状态，下次启动将自动弹出", DotLineSonnerHost.Tone.INFO)
    })
    guideRow.addView(MiuiWidgets.makeChip(
        activity, "立即查看", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
    ) {
        dialog.dismiss()
        DxOnboardingDialog.show(activity, featureManager, forceShow = true)
    })
    guideCard.addView(guideRow)
    contentBox.addView(guideCard)
}

internal fun DxPanelSession.renderAboutDxPage() {

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "版本信息与开发者团队", palette, dpPx))
    val brandCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(16))
    }
    brandCard.addView(ImageView(activity).apply {
        setImageDrawable(MiuiIcons.createHeaderBadge(dp, palette))
        layoutParams = LinearLayout.LayoutParams(dpPx(50), dpPx(50)).apply {
            bottomMargin = dpPx(8)
        }
    })
    brandCard.addView(TextView(activity).apply {
        text = "DX · 点线 UI"
        textSize = 20f
        gravity = Gravity.CENTER
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    var aboutVerTapCount = 0
    var aboutVerLastTapMs = 0L
    brandCard.addView(TextView(activity).apply {
        text = "v${DxConstants.MODULE_VERSION} · ${featureManager.frameworkLabel}"
        textSize = 12.2f
        gravity = Gravity.CENTER
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(4), 0, 0)
        setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - aboutVerLastTapMs > 1500L) aboutVerTapCount = 0
            aboutVerLastTapMs = now
            aboutVerTapCount++
            if (aboutVerTapCount >= 7) {
                aboutVerTapCount = 0
                Toast.makeText(activity, "DX ${DxConstants.MODULE_VERSION} 团队开发版运行正常", Toast.LENGTH_SHORT).show()
            }
        }
    })
    brandCard.addView(TextView(activity).apply {
        text = "“$DOTLINE_PHILOSOPHY”"
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(palette.textSecondary)
        setLineSpacing(dp * 2.5f, 1.0f)
        setPadding(dpPx(8), dpPx(8), dpPx(8), 0)
    })
    brandCard.addView(TextView(activity).apply {
        text = "免费公益声明：DX 永久免费开源共享，严禁倒卖与收费二次分发"
        textSize = 11.2f
        gravity = Gravity.CENTER
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.primarySoftText)
        setPadding(dpPx(10), dpPx(5), dpPx(10), dpPx(5))
        background = MiuiWidgets.roundedBg(palette.primarySoftBg, dpPx(10).toFloat())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dpPx(9) }
    })
    contentBox.addView(brandCard)

    val creatorsCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val authorBmp = loadFixedAboutBitmap(featureManager, ASSET_AUTHOR_AVATAR, cachedAuthorAvatar)?.also {
        cachedAuthorAvatar = it
    }
    val coauthorBmp = loadFixedAboutBitmap(featureManager, ASSET_COAUTHOR_AVATAR, cachedCoauthorAvatar)?.also {
        cachedCoauthorAvatar = it
    }
    val xtqBmp = loadFixedAboutBitmap(featureManager, ASSET_COAUTHOR_XIAOTENGQUAN, cachedXiaoTengQuanAvatar)?.also {
        cachedXiaoTengQuanAvatar = it
    }
    val tongBmp = loadFixedAboutBitmap(featureManager, ASSET_COAUTHOR_TONG, cachedTongAvatar)?.also {
        cachedTongAvatar = it
    }
    val maoerBmp = loadFixedAboutBitmap(featureManager, ASSET_COAUTHOR_MAOER, cachedMaoErAvatar)?.also {
        cachedMaoErAvatar = it
    }
    creatorsCard.addView(makeCreatorRow(AUTHOR_NAME, "作者", authorBmp, "阿"))
    creatorsCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    creatorsCard.addView(makeCreatorRow(COAUTHOR_ANTIGRAVITY, "共同开发者", coauthorBmp, "A"))
    creatorsCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    creatorsCard.addView(makeCreatorRow(COAUTHOR_XIAOTENGQUAN, "共同开发者", xtqBmp, "藤"))
    creatorsCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    creatorsCard.addView(makeCreatorRow(COAUTHOR_TONG, "共同开发者", tongBmp, "恸"))
    creatorsCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    creatorsCard.addView(makeCreatorRow(COAUTHOR_MAOER, "共同开发者", maoerBmp, "猫"))
    contentBox.addView(creatorsCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "开源反馈与日志", palette, dpPx))
    val feedbackCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(14), dpPx(16), dpPx(14))
    }
    val repoRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    repoRow.addView(TextView(activity).apply {
        text = "开源反馈：GitHub Issues"
        textSize = 14f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    repoRow.addView(MiuiWidgets.makeChip(activity, "复制仓库", true, palette, dpPx, solidPrimary = true) {
        copyText(activity, "DXWeChat", "https://github.com/FllByx/DXWeChat")
        Toast.makeText(activity, "已复制 GitHub 仓库地址", Toast.LENGTH_SHORT).show()
    })
    feedbackCard.addView(repoRow)
    val aboutShareLogBtn = TextView(activity).apply {
        text = "导出并分享诊断日志"
        textSize = 13.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(palette.onPrimary)
        setPadding(dpPx(14), dpPx(11), dpPx(14), dpPx(11))
        background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(13).toFloat())
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dpPx(12)
        }
        isClickable = true
        isFocusable = true
        attachPressFeedback(this, 0.96f)
        setOnClickListener { triggerExportAndShareLog(this@apply, "发送日志") }
    }
    feedbackCard.addView(aboutShareLogBtn)
    contentBox.addView(feedbackCard)
}

internal fun DxPanelSession.renderCreditsPage() {

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "自愿打赏支持者", palette, dpPx))

    val sponsors = listOf(
        DxSponsorItem(
            name = "এ小虎的微笑🌿",
            monogram = "虎",
            lightTop = 0xFFFFEDD5.toInt(), lightBottom = 0xFFFDBA74.toInt(),
            darkTop = 0xFF9A3412.toInt(), darkBottom = 0xFF431407.toInt(),
            ringColor = 0xFFF97316.toInt(),
            lightText = 0xFF9A3412.toInt(), darkText = 0xFFFFEDD5.toInt(),
            avatarAssetPath = "sponsors/sponsor_xiaohu.png",
            note = "感谢你对 DX 免费公益开发的支持"
        ),
        DxSponsorItem(
            name = "小张",
            monogram = "张",
            lightTop = 0xFFFEF3C7.toInt(), lightBottom = 0xFFFCD34D.toInt(),
            darkTop = 0xFFB45309.toInt(), darkBottom = 0xFF451A03.toInt(),
            ringColor = 0xFFF59E0B.toInt(),
            lightText = 0xFF92400E.toInt(), darkText = 0xFFFEF3C7.toInt(),
            avatarAssetPath = "sponsors/sponsor_xiaozhang.png",
            note = "感谢你对 DX 免费公益开发的支持"
        ),
        DxSponsorItem(
            name = "互联网里一个不起眼的帅哥",
            monogram = "帅",
            lightTop = 0xFFE0F2FE.toInt(), lightBottom = 0xFF7DD3FC.toInt(),
            darkTop = 0xFF1D4ED8.toInt(), darkBottom = 0xFF172554.toInt(),
            ringColor = 0xFF3B82F6.toInt(),
            lightText = 0xFF1E3A8A.toInt(), darkText = 0xFFE0F2FE.toInt(),
            note = "感谢你对 DX 免费公益开发的支持"
        ),
        DxSponsorItem(
            name = "CJ",
            monogram = "CJ",
            lightTop = 0xFFF3E8FF.toInt(), lightBottom = 0xFFC4B5FD.toInt(),
            darkTop = 0xFF6D28D9.toInt(), darkBottom = 0xFF2E1065.toInt(),
            ringColor = 0xFF8B5CF6.toInt(),
            lightText = 0xFF5B21B6.toInt(), darkText = 0xFFF3E8FF.toInt(),
            note = "感谢你对 DX 免费公益开发的支持"
        ),
        DxSponsorItem(
            name = "Y",
            monogram = "Y",
            lightTop = 0xFFD1FAE5.toInt(), lightBottom = 0xFF6EE7B7.toInt(),
            darkTop = 0xFF047857.toInt(), darkBottom = 0xFF064E3B.toInt(),
            ringColor = 0xFF10B981.toInt(),
            lightText = 0xFF065F46.toInt(), darkText = 0xFFD1FAE5.toInt(),
            note = "感谢你对 DX 免费公益开发的支持"
        ),
        DxSponsorItem(
            name = "通艳",
            monogram = "通",
            lightTop = 0xFFFFE4E6.toInt(), lightBottom = 0xFFFDA4AF.toInt(),
            darkTop = 0xFFBE123C.toInt(), darkBottom = 0xFF4C0519.toInt(),
            ringColor = 0xFFF43F5E.toInt(),
            lightText = 0xFF9F1239.toInt(), darkText = 0xFFFFE4E6.toInt(),
            note = "感谢你对 DX 免费公益开发的支持"
        ),
        DxSponsorItem(
            name = "佚名",
            monogram = "佚",
            lightTop = 0xFFF1F5F9.toInt(), lightBottom = 0xFFCBD5E1.toInt(),
            darkTop = 0xFF475569.toInt(), darkBottom = 0xFF1E293B.toInt(),
            ringColor = 0xFF64748B.toInt(),
            lightText = 0xFF334155.toInt(), darkText = 0xFFF1F5F9.toInt(),
            note = "感谢你对 DX 免费公益开发的支持"
        )
    )

    val sponsorSphereCard = DotLineSponsorSphereCardFactory.build(
        context = activity,
        sponsors = sponsors,
        palette = palette,
        dpPx = dpPx,
        assetLoader = featureManager.assetLoader
    ) { sphereView, item, boundsInWindow ->
        activeSponsorLensDismiss?.invoke()
        var dismissFn: (() -> Unit)? = null
        dismissFn = DotLineSponsorLensOverlay.show(
            hostRoot = dialogOverlay,
            backdropView = root,
            sphereView = sphereView,
            item = item,
            sourceBoundsInWindow = boundsInWindow,
            palette = palette,
            dpPx = dpPx
        )
        activeSponsorLensDismiss = {
            val fn = dismissFn
            dismissFn = null
            activeSponsorLensDismiss = null
            fn?.invoke()
        }
    }
    contentBox.addView(sponsorSphereCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "致谢 GitHub 开源项目与团队名单", palette, dpPx))
    val ossCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    ossCard.addView(TextView(activity).apply {
        text = "DX 为公益免费项目，衷心感谢以下 GitHub 开源仓库及各位原作者的卓越贡献（点击条目可复制仓库地址）："
        textSize = 12f
        setTextColor(palette.textSecondary)
        setLineSpacing(dp * 2f, 1.0f)
        setPadding(dpPx(16), dpPx(13), dpPx(16), dpPx(10))
    })
    val ossItems = listOf(
        Triple("LiquidVivo/SponsorSphere", "LiquidVivo 团队", "3D 斐波那契球形赞助墙、陀螺仪联动与透镜聚焦动效原算法参考"),
        Triple("libxposed/api", "LSPosed 团队", "新一代 Xposed API 102 标准接口"),
        Triple("LSPosed/LSPlant", "LSPosed 团队", "ART 运行时 Java 方法 Hook 引擎（Zygisk 版）"),
        Triple("jmpews/Dobby", "jmpews", "跨平台轻量 Native Inline Hook 框架"),
        Triple("LuckyPray/DexKit", "LuckyPray", "高性能跨版本 DEX 字节码检索与锚点扫描"),
        Triple("topjohnwu/zygisk-module-sample", "topjohnwu & KernelSU/ReZygisk 社区", "Zygisk 模块注入规范与接口"),
        Triple("ShiGuangSchedule/shiguang_warehouse", "拾光课程表团队", "175+ 高校教务课表适配仓库与 JS Bridge 协议"),
        Triple("HaoZai000/edu-ai-dock", "HaoZai000", "高校教务 AI 课表抓取兼容协议与索引"),
        Triple("emilkowalski/sonner", "Emil Kowalski", "堆叠式轻提示动效参考（DotLineSonnerHost）"),
        Triple("pacocoursey/cmdk", "Paco Coursey", "命令面板模糊搜索评分交互参考（DxCommandScore）"),
        Triple("barvian/number-flow", "Maxwell Barvian", "数字平滑滚动加载动效参考（DotLineNumberFlowView）"),
        Triple("gpbl/react-day-picker", "Giampaolo Bellavite", "极简日历单日点选视图参考（DotLineCalendarPickerView）"),
        Triple("clauderic/dnd-kit", "Clauderic Demers", "负一屏卡片自由拖拽排序交互参考"),
        Triple("floating-ui/floating-ui", "Floating UI 团队", "悬浮胶囊菜单动态锚点定位思想"),
        Triple("davidjerleke/embla-carousel", "David Jerleke", "平滑物理惯性滚动与弹性阻尼曲线参考"),
        Triple("react-dropzone/react-dropzone", "react-dropzone 团队", "文件选取与导入交互模式参考")
    )
    ossItems.forEachIndexed { idx, (repo, author, usage) ->
        if (idx > 0) ossCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val url = "https://github.com/$repo"
                copyText(activity, repo, url)
                Toast.makeText(activity, "已复制开源地址：$url", Toast.LENGTH_SHORT).show()
            }
        }
        val headRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(TextView(activity).apply {
            text = repo
            textSize = 13.2f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        headRow.addView(TextView(activity).apply {
            text = "致谢 $author"
            textSize = 11f
            setTextColor(palette.textSecondary)
        })
        row.addView(headRow)
        row.addView(TextView(activity).apply {
            text = usage
            textSize = 11.6f
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(2), 0, 0)
        })
        ossCard.addView(row)
    }
    contentBox.addView(ossCard)
}

private fun DxPanelSession.makeCreatorRow(
    name: String,
    roleBadge: String,
    avatarBmp: Bitmap?,
    fallbackInitial: String
): LinearLayout {
    val row = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(16), dpPx(14), dpPx(16), dpPx(14))
    }
    val avSize = dpPx(48)
    val avatarView: View = if (avatarBmp != null && !avatarBmp.isRecycled) {
        ImageView(activity).apply {
            setImageBitmap(avatarBmp)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(avSize, avSize).apply {
                marginEnd = dpPx(14)
            }
            background = MiuiWidgets.roundedBg(Color.WHITE, (avSize / 2f))
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setOval(0, 0, v.width, v.height)
                }
            }
            clipToOutline = true
        }
    } else {
        TextView(activity).apply {
            text = fallbackInitial
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.onPrimary)
            background = MiuiWidgets.roundedBg(palette.primary, (avSize / 2f))
            layoutParams = LinearLayout.LayoutParams(avSize, avSize).apply {
                marginEnd = dpPx(14)
            }
        }
    }
    val nameTv = TextView(activity).apply {
        text = name
        textSize = 16.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    val badge = MiuiWidgets.makeBadge(activity, roleBadge, palette.primarySoftBg, palette.primarySoftText, dpPx)
    row.addView(avatarView)
    row.addView(nameTv)
    row.addView(badge)
    return row
}

internal fun DxPanelSession.showLogExportDialog(result: LogExportResult) {
    val popup = Dialog(activity)
    popup.requestWindowFeature(Window.FEATURE_NO_TITLE)
    popup.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(20), dpPx(20), dpPx(20), dpPx(16))
        background = MiuiWidgets.roundedBg(
            activeScheme.cardSurface,
            dpPx(22).toFloat(),
            palette.divider,
            dpPx(1)
        )
    }
    sheet.addView(TextView(activity).apply {
        text = if (result.success) "错误日志已导出" else "导出日志失败"
        textSize = 18f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(if (result.success) palette.textPrimary else palette.errorText)
    })
    sheet.addView(TextView(activity).apply {
        text = if (result.success) {
            "导出位置：${result.locationLabel}"
        } else {
            result.errorDetail ?: "无法写入存储目录，请检查存储空间后重试。"
        }
        textSize = 13.5f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(8), 0, dpPx(8))
    })
    if (result.success) {
        sheet.addView(TextView(activity).apply {
            text = result.displayPath
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.primarySoftText)
            setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
            background = MiuiWidgets.roundedBg(palette.primarySoftBg, dpPx(12).toFloat())
        })
        sheet.addView(TextView(activity).apply {
            text = "请前往该路径找到日志文件并发送给开发者排查问题。"
            textSize = 12f
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(10), 0, 0)
        })
    }

    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dpPx(16), 0, 0)
    }
    if (result.rawPayload.isNotEmpty()) {
        btnRow.addView(MiuiWidgets.makeChip(
            activity, "复制全文", selected = false, palette = palette, dpPx = dpPx
        ) {
            copyText(activity, "DX 运行日志", result.rawPayload)
            Toast.makeText(activity, "已复制日志全文到剪贴板", Toast.LENGTH_SHORT).show()
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dpPx(6)
        })
    }
    if (result.success) {
        btnRow.addView(MiuiWidgets.makeChip(
            activity, "复制路径", selected = false, palette = palette, dpPx = dpPx
        ) {
            copyText(activity, "DX 错误日志路径", result.displayPath)
            Toast.makeText(activity, "已复制日志路径", Toast.LENGTH_SHORT).show()
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dpPx(6)
        })
    }
    if (result.rawPayload.isNotEmpty() || result.contentUri != null) {
        btnRow.addView(MiuiWidgets.makeChip(
            activity, "发送日志", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true
        ) {
            shareLogResultViaSystemChooser(activity, result)
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dpPx(6)
        })
    }
    btnRow.addView(MiuiWidgets.makeChip(
        activity, "知道了", selected = true, palette = palette, dpPx = dpPx
    ) {
        popup.dismiss()
    })
    sheet.addView(btnRow)

    val dm = activity.resources.displayMetrics
    val safeW = minOf(
        dm.widthPixels,
        android.content.res.Resources.getSystem().displayMetrics.widthPixels
    )
    val dlgW = (safeW * 0.90f).toInt().coerceAtMost(safeW - dpPx(20))
    popup.setContentView(sheet, ViewGroup.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT))
    if (!showDialogSafely(activity, popup)) return
    popup.window?.apply {
        decorView.setPadding(0, 0, 0, 0)
        setGravity(Gravity.CENTER)
        setLayout(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    sheet.alpha = 0f
    sheet.scaleX = 0.92f
    sheet.scaleY = 0.92f
    sheet.animate()
        .alpha(1f)
        .scaleX(1f)
        .scaleY(1f)
        .setDuration(190L)
        .setInterpolator(PathInterpolator(0.20f, 0.92f, 0.25f, 1f))
        .start()
}

private fun loadFixedAboutBitmap(
    featureManager: FeatureManager,
    assetPath: String,
    cached: Bitmap?
): Bitmap? {
    if (cached != null && !cached.isRecycled) return cached
    return try {
        val bytes = featureManager.assetLoader?.readAssetBytes(assetPath) ?: return null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Throwable) {
        null
    }
}

internal fun exportErrorLogToDownloads(context: Context, featureManager: FeatureManager): LogExportResult {
    val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
    val fileName = "DX_log_$ts.txt"
    val payload = buildLogPayload(featureManager)
    val bytes = payload.toByteArray(Charsets.UTF_8)
    val errors = ArrayList<String>(6)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val relPath = Environment.DIRECTORY_DOWNLOADS + "/"
        val uris = listOf(
            "Downloads(primary)" to MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            "Downloads(external)" to MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "Files(external)" to MediaStore.Files.getContentUri("external")
        )
        val resolver = context.contentResolver
        for ((tag, collection) in uris) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values)
                if (uri == null) {
                    errors.add("$tag: insert=null")
                    continue
                }
                try {
                    resolver.openOutputStream(uri, "w")?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: throw IllegalStateException("openOutputStream returned null")
                    val finishVals = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    try {
                        resolver.update(uri, finishVals, null, null)
                    } catch (_: Throwable) {
                    }
                    val displayPath = "/sdcard/Download/$fileName"
                    DxLog.i("LogExport", "Exported error log via MediaStore $tag -> $displayPath")
                    return LogExportResult(
                        success = true,
                        locationLabel = "手机下载目录（Download）",
                        displayPath = displayPath,
                        rawPayload = payload,
                        contentUri = uri,
                        fileName = fileName
                    )
                } catch (t: Throwable) {
                    try { resolver.delete(uri, null, null) } catch (_: Throwable) {}
                    throw t
                }
            } catch (t: Throwable) {
                errors.add("$tag: ${t.javaClass.simpleName}: ${t.message}")
                DxLog.w("LogExport", "MediaStore $tag export failed: ${t.message}")
            }
        }
    }

    val candidates = ArrayList<Pair<String, File>>(6)
    try {
        @Suppress("DEPRECATION")
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.let {
            candidates.add("手机下载目录（Download）" to it)
        }
    } catch (_: Throwable) {
    }
    candidates.add("微信媒体目录（Android/media）" to featureManager.reportDir)
    try {
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let {
            candidates.add("微信外部下载目录（Android/data）" to it)
        }
    } catch (_: Throwable) {
    }
    candidates.add("微信下载目录（Download/WeiXin）" to File("/sdcard/Download/WeiXin"))
    candidates.add("微信私有目录（files/dx_logs）" to File(context.filesDir, "dx_logs"))

    for ((label, dir) in candidates) {
        try {
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, fileName)
            outFile.writeBytes(bytes)
            if (outFile.exists() && outFile.length() > 0L) {
                DxLog.i("LogExport", "Exported error log ($label) -> ${outFile.absolutePath}")
                return LogExportResult(
                    success = true,
                    locationLabel = label,
                    displayPath = outFile.absolutePath,
                    rawPayload = payload,
                    fileName = fileName
                )
            }
        } catch (t: Throwable) {
            errors.add("${dir.name}: ${t.javaClass.simpleName}: ${t.message}")
            DxLog.w("LogExport", "Fallback export failed for ${dir.absolutePath}: ${t.message}")
        }
    }

    return LogExportResult(
        success = false,
        locationLabel = "",
        displayPath = "",
        errorDetail = "所有目录均无法写入（可点击下方「复制全文」或「发送日志」直接分享）：\n${errors.take(4).joinToString("\n")}",
        rawPayload = payload,
        fileName = fileName
    )
}

internal fun shareLogResultViaSystemChooser(activity: Activity, result: LogExportResult) {
    try {
        val fileName = result.fileName.ifBlank { "DX_log.txt" }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "DX 运行与错误日志 ($fileName)")
            if (result.contentUri != null) {
                putExtra(Intent.EXTRA_STREAM, result.contentUri)
                putExtra(Intent.EXTRA_TEXT, "DX v${DxConstants.MODULE_VERSION} 运行与错误日志（附件：$fileName）")
                clipData = ClipData.newRawUri(fileName, result.contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                val snippet = result.rawPayload.take(90_000).ifBlank { "(暂无日志内容)" }
                putExtra(Intent.EXTRA_TEXT, snippet)
            }
        }
        val chooser = Intent.createChooser(sendIntent, "发送 DX 日志至...")
        if (activity !is Activity) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(chooser)
    } catch (t: Throwable) {
        DxLog.w("LogExport", "System share sheet failed: ${t.message}")
        if (result.rawPayload.isNotEmpty()) {
            copyText(activity, "DX 运行日志", result.rawPayload)
            Toast.makeText(activity, "无法拉起分享卡片，已自动复制日志全文到剪贴板", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(activity, "无法拉起系统分享卡片：${t.message}", Toast.LENGTH_SHORT).show()
        }
    }
}

private fun buildLogPayload(featureManager: FeatureManager): String {
    val sb = StringBuilder(8192)
    val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
    val report = featureManager.diagnostics.lastReport
    sb.appendLine("===== DX Module Error & Runtime Log =====")
    sb.appendLine("ExportedAt: $now")
    sb.appendLine("ModuleVersion: ${DxConstants.MODULE_VERSION}")
    sb.appendLine("Framework: ${featureManager.frameworkLabel}")
    sb.appendLine("Host: ${featureManager.hostFingerprintLabel()}")
    sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})")
    sb.appendLine("ActiveDexProfile: ${featureManager.activeDexProfileLabel()}")
    sb.appendLine()

    for ((title, fn) in listOf(
        "Last Uncaught Crash" to "last_crash.txt",
        "Process Exit Reasons (ApplicationExitInfo)" to "exit_reasons.txt"
    )) {
        try {
            val f = File(featureManager.reportDir, fn)
            if (f.isFile && f.length() > 0L) {
                sb.appendLine("----- $title -----")
                sb.appendLine(f.readText(Charsets.UTF_8).take(4096).trimEnd())
                sb.appendLine()
            }
        } catch (_: Throwable) {
        }
    }

    if (report != null) {
        sb.appendLine("----- Diagnostics Summary -----")
        sb.appendLine(report.toCopyableText())
        sb.appendLine()
    }

    val failures = featureManager.featureState.allFailures(featureManager.features.map { it.key })
    if (failures.isNotEmpty()) {
        sb.appendLine("----- Circuit-Breaker Failures -----")
        for ((k, snap) in failures) {
            sb.appendLine("- $k: ${snap.failure}")
        }
        sb.appendLine()
    }

    sb.appendLine("----- Config Snapshot -----")
    sb.appendLine(featureManager.config.toJson().toString(2))
    sb.appendLine()

    sb.appendLine("----- Runtime Logs (All Levels) -----")
    val logs = DxLog.exportText(DxLog.Level.DEBUG)
    sb.appendLine(logs.ifBlank { "(empty)" })
    return sb.toString()
}

private fun showDiagnosticsDetailDialog(
    activity: Activity,
    report: Diagnostics.Report,
    palette: MiuiPalette,
    dpPx: (Int) -> Int
) {
    val dlg = Dialog(activity)
    dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = MiuiWidgets.roundedBg(palette.surface, dpPx(22).toFloat(), palette.divider, dpPx(1))
        setPadding(dpPx(16), dpPx(16), dpPx(16), dpPx(14))
    }
    sheet.addView(TextView(activity).apply {
        text = "逐项功能运行体检 (${report.featureAnchorsResolvedCount}/${report.features.size} 就绪)"
        textSize = 16.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    sheet.addView(TextView(activity).apply {
        text = if (report.isTargetCatalogEmpty) {
            "锚点总数：0（目标库未加载） · 已激活 ${report.activeFeatureCount} 项"
        } else {
            "锚点总数：${report.anchors.size} · 已激活 ${report.activeFeatureCount} 项 · 空挂钩异常 ${report.zeroHookFeatureCount} 项"
        }
        textSize = 11.5f
        setTextColor(if (report.isTargetCatalogEmpty || report.zeroHookFeatureCount > 0) palette.errorText else palette.textSecondary)
        setPadding(0, dpPx(3), 0, dpPx(10))
    })

    val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    for (f in report.features) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(11), dpPx(8), dpPx(11), dpPx(8))
            background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(6) }
        }
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpPx(8)
            }
        }
        col.addView(TextView(activity).apply {
            text = f.displayName
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
        })
        val subText = buildString {
            append(if (f.enabled) "开关:开" else "开关:关")
            append(" · 锚点:${f.requiredResolved}/${f.requiredTotal}")
            if (f.enabled || f.hookCount > 0) append(" · Hooks:${f.hookCount}")
            if (!f.failure.isNullOrBlank()) append(" · ${f.failure}")
        }
        col.addView(TextView(activity).apply {
            text = subText
            textSize = 10.8f
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(2), 0, 0)
        })
        val (bg, fg) = when (f.readiness) {
            Diagnostics.FeatureReadiness.ACTIVE -> palette.successBg to palette.successText
            Diagnostics.FeatureReadiness.DISABLED,
            Diagnostics.FeatureReadiness.NO_ANCHOR_NEEDED -> palette.primarySoftBg to palette.primarySoftText
            Diagnostics.FeatureReadiness.NO_TARGETS_LOADED,
            Diagnostics.FeatureReadiness.ZERO_HOOKS,
            Diagnostics.FeatureReadiness.FAILED -> palette.errorBg to palette.errorText
            Diagnostics.FeatureReadiness.MISSING_ANCHOR -> palette.warnBg to palette.warnText
        }
        row.addView(col)
        row.addView(MiuiWidgets.makeBadge(activity, f.statusLabel, bg, fg, dpPx))
        listBox.addView(row)
    }
    val scroll = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (activity.resources.displayMetrics.heightPixels * 0.50f).toInt()
        ).apply { bottomMargin = dpPx(10) }
        addView(listBox)
    }
    sheet.addView(scroll)

    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
    }
    btnRow.addView(MiuiWidgets.makeChip(activity, "复制体检报告", false, palette, dpPx) {
        copyText(activity, "DX 体检报告", report.toCopyableText())
        Toast.makeText(activity, "已复制完整体检报告", Toast.LENGTH_SHORT).show()
    })
    btnRow.addView(MiuiWidgets.makeChip(activity, "关闭", true, palette, dpPx, solidPrimary = true) {
        dlg.dismiss()
    })
    sheet.addView(btnRow)

    dlg.setContentView(sheet)
    val dm = activity.resources.displayMetrics
    dlg.window?.setLayout((dm.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    showDialogSafely(activity, dlg)
}

private class DotLineContributorSphereView(
    context: Context,
    private val monogram: String,
    private val topColor: Int,
    private val bottomColor: Int,
    private val ringColor: Int,
    private val textColor: Int,
    private val isDark: Boolean
) : View(context) {
    private val dp = context.resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * dp
        color = ringColor
    }
    private val innerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * dp
        color = if (isDark) 0x33FFFFFF else 0x88FFFFFF.toInt()
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        fillPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            topColor, bottomColor,
            Shader.TileMode.CLAMP
        )
        val sheenCenter = if (isDark) 0x38FFFFFF else 0x66FFFFFF
        sheenPaint.shader = RadialGradient(
            w * 0.34f, h * 0.28f, w * 0.42f,
            sheenCenter, Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = (minOf(width, height) * 0.5f) - (1.2f * dp)
        if (radius <= 0f) return

        canvas.drawCircle(cx, cy, radius, fillPaint)

        canvas.drawCircle(cx, cy, radius, sheenPaint)

        canvas.drawCircle(cx, cy, (radius - 1.3f * dp).coerceAtLeast(1f), innerHaloPaint)
        canvas.drawCircle(cx, cy, radius, ringPaint)

        textPaint.textSize = if (monogram.length >= 2) (radius * 0.72f) else (radius * 0.86f)
        val baseline = DxFontManager.visualCenterBaseline(textPaint, cy, monogram)
        canvas.drawText(monogram, cx, baseline, textPaint)
    }
}
