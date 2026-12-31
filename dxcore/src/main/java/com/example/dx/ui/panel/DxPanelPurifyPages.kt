package com.example.dx.ui.panel

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.ui.components.DotLineSonnerHost
import com.example.dx.infra.DxConfig
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.infra.TabPurifyEngine

internal fun DxPanelSession.renderPurifyPage() {
    val cfg = featureManager.config

    fun applyTabPurifyLive() {
        GlobalBgFeature.registerLiveActivity(activity)
        TabPurifyEngine.registerActivity(activity)
        GlobalBgFeature.refreshAllLiveActivities(cfg)
        TabPurifyEngine.refreshAllLiveActivities(cfg)
    }

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "首页底栏 Tab 隐藏与直达", palette, dpPx))
    val tabBarCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val discoverTabHidden = cfg.isHideDiscoverTabEnabled()

    tabBarCard.addView(
        buildToggleRow(
            title = "隐藏通讯录页",
            subtitle = "隐藏首页底部「通讯录」Tab，保持底栏极简紧凑",
            checked = cfg.isHideContactsTabEnabled()
        ) { hide ->
            cfg.setHideContactsTabEnabled(hide)
            applyTabPurifyLive()
            showSonner(
                if (hide) "已隐藏底部「通讯录」Tab" else "已恢复显示底部「通讯录」Tab",
                DotLineSonnerHost.Tone.SUCCESS
            )
        }
    )
    tabBarCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    tabBarCard.addView(
        buildToggleRow(
            title = "隐藏发现页",
            subtitle = "隐藏首页底部「发现」Tab（隐藏后「发现页直接内置为朋友圈」将自动置灰）",
            checked = discoverTabHidden
        ) { hide ->
            cfg.setHideDiscoverTabEnabled(hide)
            applyTabPurifyLive()
            showSonner(
                if (hide) "已隐藏底部「发现」Tab" else "已恢复显示底部「发现」Tab",
                DotLineSonnerHost.Tone.SUCCESS
            )
            renderAll()
        }
    )
    tabBarCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    tabBarCard.addView(
        buildToggleRow(
            title = "隐藏个人页（「我」）",
            subtitle = "隐藏首页底部「我」Tab；仍可随时通过首页「+」菜单或负一屏打开 DX 设置",
            checked = cfg.isHideMeTabEnabled()
        ) { hide ->
            cfg.setHideMeTabEnabled(hide)
            applyTabPurifyLive()
            showSonner(
                if (hide) "已隐藏底部「我」Tab（可由首页 + 菜单或负一屏进入 DX）" else "已恢复显示底部「我」Tab",
                DotLineSonnerHost.Tone.SUCCESS
            )
        }
    )
    tabBarCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    tabBarCard.addView(
        buildToggleRow(
            title = "发现页直接内置为朋友圈",
            subtitle = if (discoverTabHidden) {
                "当前已隐藏「发现」Tab，恢复显示发现页后可启用直达朋友圈"
            } else {
                "点击底部「发现」直接进入朋友圈页面，无需再点二级入口"
            },
            checked = cfg.isDiscoverDirectMomentsEnabled() && !discoverTabHidden,
            enabled = !discoverTabHidden,
            onDisabledTap = {
                showSonner("请先关闭「隐藏发现页」，再启用发现页直达朋友圈", DotLineSonnerHost.Tone.INFO)
            }
        ) { direct ->
            cfg.setDiscoverDirectMomentsEnabled(direct)
            applyTabPurifyLive()
            showSonner(
                if (direct) "已开启：点击底部「发现」直接进入朋友圈" else "已恢复点击底部「发现」进入默认发现页",
                DotLineSonnerHost.Tone.SUCCESS
            )
        }
    )
    contentBox.addView(tabBarCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "隐私防窥模糊", palette, dpPx))
    val privCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    privCard.addView(
        buildToggleRow(
            title = "隐私防窥模糊模式",
            subtitle = "一键模糊头像、昵称、消息预览与负一屏余额",
            checked = cfg.isPrivacyBlurEnabled()
        ) { enabled ->
            val decor = activity.window?.decorView as? ViewGroup
            PrivacyBlurEngine.registerActivity(activity)
            PrivacyBlurEngine.setEnabled(enabled, cfg, decor)
            if (cfg.isFeatureEnabled("global_bg")) {
                GlobalBgFeature.refreshAllLiveActivities(cfg)
            }
            Toast.makeText(activity, if (enabled) "隐私防窥模糊模式已开启" else "隐私防窥模糊模式已关闭", Toast.LENGTH_SHORT).show()
        }
    )
    contentBox.addView(privCard)

    fun buildPurifyChipGrid(
        card: LinearLayout,
        items: List<Pair<String, String>>,
        hiddenSet: Set<String>,
        onToggle: (String, Boolean) -> Unit
    ) {
        for (rowChunk in items.chunked(3)) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dpPx(8))
            }
            for (idx in 0 until 3) {
                val entry = rowChunk.getOrNull(idx)
                if (entry == null) {
                    row.addView(View(activity).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                            if (idx < 2) marginEnd = dpPx(7)
                        }
                    })
                    continue
                }
                val (itemId, itemLabel) = entry
                val isHidden = itemId in hiddenSet
                val chip = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(dpPx(8), dpPx(9), dpPx(8), dpPx(9))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < 2) marginEnd = dpPx(7)
                    }
                    background = MiuiWidgets.roundedBg(
                        if (isHidden) palette.secondaryBtnBg else palette.primarySoftBg,
                        dpPx(12).toFloat(),
                        if (isHidden) palette.divider else palette.primary,
                        dpPx(1)
                    )
                    alpha = if (isHidden) 0.62f else 1f
                    isClickable = true
                    isFocusable = true
                    attachPressFeedback(this, 0.96f)
                    addView(View(activity).apply {
                        layoutParams = LinearLayout.LayoutParams(dpPx(6), dpPx(6)).apply {
                            marginEnd = dpPx(5)
                        }
                        background = MiuiWidgets.roundedBg(
                            if (isHidden) Color.TRANSPARENT else palette.primary,
                            dpPx(3).toFloat(),
                            if (isHidden) palette.textSecondary else palette.primary,
                            dpPx(1)
                        )
                    })
                    addView(TextView(activity).apply {
                        text = itemLabel
                        textSize = 12f
                        maxLines = 1
                        setTypeface(Typeface.DEFAULT, if (isHidden) Typeface.NORMAL else Typeface.BOLD)
                        setTextColor(if (isHidden) palette.textSecondary else palette.primarySoftText)
                        if (isHidden) {
                            paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                        }
                    })
                    setOnClickListener {
                        onToggle(itemId, !isHidden)
                    }
                }
                row.addView(chip)
            }
            card.addView(row)
        }
    }

    val hiddenDiscover = cfg.getHiddenDiscoverItems()
    val discoverHeaderSuffix = if (hiddenDiscover.isEmpty()) "全部显示" else "已隐藏 ${hiddenDiscover.size} 项"
    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "发现页条目净化 · $discoverHeaderSuffix", palette, dpPx))
    val discoverCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(14), dpPx(16), dpPx(12))
    }
    discoverCard.addView(TextView(activity).apply {
        text = "点选切换显示 / 隐藏（划线即隐藏，免重启生效）"
        textSize = 11.2f
        setTextColor(palette.textSecondary)
        setPadding(0, 0, 0, dpPx(8))
    })
    buildPurifyChipGrid(discoverCard, DxConfig.DISCOVER_PURIFY_ITEMS, hiddenDiscover) { id, nextHide ->
        cfg.setDiscoverItemHidden(id, nextHide)
        applyTabPurifyLive()
        renderAll()
    }
    val discoverActions = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dpPx(4), 0, 0)
    }
    discoverActions.addView(MiuiWidgets.makeChip(
        activity, "一键极简净化", selected = false, palette = palette, dpPx = dpPx
    ) {
        cfg.setHiddenDiscoverItems(DxConfig.DISCOVER_PURIFY_RECOMMENDED_HIDE)
        applyTabPurifyLive()
        Toast.makeText(activity, "已隐藏视频号/直播/看一看等项，保留朋友圈/扫一扫/小程序", Toast.LENGTH_SHORT).show()
        renderAll()
    })
    discoverActions.addView(MiuiWidgets.makeChip(
        activity, "全部恢复显示", selected = false, palette = palette, dpPx = dpPx
    ) {
        cfg.setHiddenDiscoverItems(emptySet())
        applyTabPurifyLive()
        Toast.makeText(activity, "已恢复发现页全部功能显示", Toast.LENGTH_SHORT).show()
        renderAll()
    })
    discoverCard.addView(discoverActions)
    contentBox.addView(discoverCard)

    val hiddenMe = cfg.getHiddenMeItems()
    val meHeaderSuffix = if (hiddenMe.isEmpty()) "全部显示" else "已隐藏 ${hiddenMe.size} 项"
    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "个人页条目净化 · $meHeaderSuffix", palette, dpPx))
    val meCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
        setPadding(dpPx(16), dpPx(14), dpPx(16), dpPx(12))
    }
    meCard.addView(TextView(activity).apply {
        text = "隐藏「设置」后仍可由主页 + 菜单或负一屏进入"
        textSize = 11.2f
        setTextColor(palette.textSecondary)
        setPadding(0, 0, 0, dpPx(8))
    })
    buildPurifyChipGrid(meCard, DxConfig.ME_PURIFY_ITEMS, hiddenMe) { id, nextHide ->
        cfg.setMeItemHidden(id, nextHide)
        applyTabPurifyLive()
        renderAll()
    }
    val meActions = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dpPx(4), 0, 0)
    }
    meActions.addView(MiuiWidgets.makeChip(
        activity, "恢复个人页全部显示", selected = false, palette = palette, dpPx = dpPx
    ) {
        cfg.setHiddenMeItems(emptySet())
        applyTabPurifyLive()
        Toast.makeText(activity, "已恢复个人页全部功能显示", Toast.LENGTH_SHORT).show()
        renderAll()
    })
    meCard.addView(meActions)
    contentBox.addView(meCard)
}
