package com.example.dx.ui.panel

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.FeatureManager
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.components.DotLineSonnerHost
import com.example.dx.feature.personal.DxInAppEduImporter
import com.example.dx.feature.personal.DxUnifiedCardKit
import com.example.dx.feature.personal.PersonalDataStore
import com.example.dx.feature.personal.MePersonalHubDialogs
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.feature.sns.SnsNoDeleteFeature
import com.example.dx.infra.DxConfig
import com.example.dx.ui.panel.DxPanelDialog.Page
import com.example.dx.ui.panel.DxPanelDialog.showDialogSafely

internal fun DxPanelSession.renderFeaturesPage() {
    val cfg = featureManager.config
    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "功能分类", palette, dpPx))
    val coreHub = MiuiWidgets.makeGroupCard(activity, palette, dpPx)

    val chatToolsOn = listOf("anti_revoke", "avatar_time", "forward_limit", "chatroom_id", "profile_id", "open_info", "auto_view_original")
        .count { cfg.isFeatureEnabled(it) }
    coreHub.addView(makeNavRow(
        badgeGlyph = DotLineGlyph.CHAT,
        title = "聊天增强与效率工具",
        subtitle = "防撤回、头像时间、突破转发、左滑引用/双击胶囊、资料 ID 与自动原图",
        statusPill = "${chatToolsOn}项",
        target = Page.FEATURES_CHAT_TOOLS,
        compact = false
    ))
    coreHub.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val photoLbl = when (cfg.getMomentsPhotoLayout()) {
        DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE -> "左文右图"
        DxConfig.MOMENTS_PHOTO_GRID -> "九宫格"
        else -> "横排"
    }
    coreHub.addView(makeNavRow(
        badgeGlyph = DotLineGlyph.DISCOVER,
        title = "朋友圈与好友/群聊卡片",
        subtitle = "排版($photoLbl)、评论区 DIY、好友/群聊卡片、防删缓存恢复与禁自动播放",
        statusPill = photoLbl,
        target = Page.FEATURES_MOMENTS,
        compact = false
    ))
    coreHub.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val snapNow = PersonalDataStore.load(activity)
    val spaceSub = buildString {
        append(if (snapNow.courses.isNotEmpty()) "课表 ${snapNow.courses.size} 节 · " else "教务课表 · ")
        val pending = snapNow.pickups.count { !it.pickedUp }
        append(if (pending > 0) "待取件 $pending · " else "取件码 · ")
        append("纪念日与极简随记")
    }
    coreHub.addView(makeNavRow(
        badgeGlyph = DotLineGlyph.CARD,
        title = "个人空间",
        subtitle = spaceSub,
        statusPill = if (cfg.isMeHubEnabled()) "已开" else "未开",
        target = Page.FEATURES_PERSONAL_SPACE,
        compact = false
    ))
    coreHub.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val sysOn = listOf("biz_no_ad", "sns_no_ad", "screenshot_tip", "no_hotpatch", "ringtone_mute")
        .count { cfg.isFeatureEnabled(it) }
    coreHub.addView(makeNavRow(
        badgeGlyph = DotLineGlyph.PURIFY,
        title = "广告拦截与系统保护",
        subtitle = "公众号/朋友圈去广告、屏蔽截图提醒、阻止微信热更新、语音来电静音",
        statusPill = "${sysOn}项",
        target = Page.FEATURES_SYSTEM,
        compact = false
    ))
    contentBox.addView(coreHub)
}

internal fun DxPanelSession.renderFeaturesChatToolsPage() {
    val cfg = featureManager.config
    addFeatureGroupCard("核心聊天增强", listOf("anti_revoke", "avatar_time", "forward_limit"))

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "聊天快捷交互", palette, dpPx))
    val gestureCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    gestureCard.addView(
        buildToggleRow(
            title = "左滑消息引用回复",
            checked = cfg.isSwipeQuoteEnabled()
        ) { enabled ->
            cfg.setSwipeQuoteEnabled(enabled)
            Toast.makeText(activity, if (enabled) "左滑引用回复已开启" else "左滑引用回复已关闭", Toast.LENGTH_SHORT).show()
        }
    )
    gestureCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    run {
        val curMode = cfg.getDoubleTapBubbleMode()
        val dtBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
        }
        dtBox.addView(TextView(activity).apply {
            text = "气泡双击快捷响应"
            textSize = 14.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dpPx(8))
        })
        val chipRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        for ((mKey, mLabel) in listOf(
            DxConfig.DOUBLE_TAP_PILL to "浮动胶囊",
            DxConfig.DOUBLE_TAP_COPY to "一键复制",
            DxConfig.DOUBLE_TAP_QUOTE to "一键引用",
            DxConfig.DOUBLE_TAP_OFF to "关闭"
        )) {
            chipRow.addView(MiuiWidgets.makeChip(
                activity, mLabel, curMode == mKey, palette, dpPx, solidPrimary = (curMode == mKey)
            ) {
                cfg.setDoubleTapBubbleMode(mKey)
                renderAll()
                Toast.makeText(activity, "气泡双击响应：$mLabel", Toast.LENGTH_SHORT).show()
            })
        }
        dtBox.addView(chipRow)
        gestureCard.addView(dtBox)
    }
    contentBox.addView(gestureCard)

    addFeatureGroupCard("资料与原图工具", listOf("chatroom_id", "profile_id", "open_info", "auto_view_original"))
}

internal fun DxPanelSession.renderFeaturesMomentsPage() {
    val cfg = featureManager.config
    val refreshLive = {
        if (cfg.isFeatureEnabled("global_bg")) {
            GlobalBgFeature.refreshAllLiveActivities(cfg)
        }
    }

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "朋友圈卡片美化", palette, dpPx))
    val uiCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    uiCard.addView(
        buildToggleRow(
            title = "朋友圈点线卡片美化",
            checked = cfg.isMomentsCardEnabled()
        ) { enabled ->
            cfg.setMomentsCardEnabled(enabled)
            refreshLive()
            renderAll()
        }
    )
    if (cfg.isMomentsCardEnabled()) {
        uiCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        uiCard.addView(
            buildToggleRow(
                title = "隐藏个人封面与头像",
                checked = cfg.isMomentsHideCoverEnabled()
            ) { enabled ->
                cfg.setMomentsHideCoverEnabled(enabled)
                refreshLive()
            }
        )
        uiCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        uiCard.addView(
            buildToggleRow(
                title = "顶栏消息提醒铃铛",
                checked = cfg.isMomentsBannerBellEnabled()
            ) { enabled ->
                cfg.setMomentsBannerBellEnabled(enabled)
                refreshLive()
            }
        )
        uiCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        uiCard.addView(
            buildToggleRow(
                title = "点击卡片空白处查看详情",
                checked = cfg.isMomentsTapDetailEnabled()
            ) { enabled ->
                cfg.setMomentsTapDetailEnabled(enabled)
                refreshLive()
            }
        )
        uiCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        uiCard.addView(buildCardOpacitySliderBox(cfg))
    }
    contentBox.addView(uiCard)

    if (cfg.isMomentsCardEnabled()) {
        contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "文字行数与展开", palette, dpPx))
        val textCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)

        val lineBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
        }
        lineBox.addView(TextView(activity).apply {
            text = "默认折叠行数"
            textSize = 14.2f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dpPx(8))
        })
        val lineRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val curLines = cfg.getMomentsMaxTextLines()
        for ((linesVal, label) in listOf(2 to "2行", 3 to "3行", 4 to "4行", 6 to "6行", 0 to "不限")) {
            lineRow.addView(
                MiuiWidgets.makeChip(
                    activity,
                    label,
                    selected = (curLines == linesVal),
                    palette = palette,
                    dpPx = dpPx,
                    solidPrimary = (curLines == linesVal)
                ) {
                    cfg.setMomentsMaxTextLines(linesVal)
                    refreshLive()
                    renderAll()
                }
            )
        }
        lineBox.addView(lineRow)
        textCard.addView(lineBox)

        if (curLines > 0) {
            textCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
            textCard.addView(
                buildToggleRow(
                    title = "显示「展开全文 / 收起」",
                    checked = cfg.isMomentsShowExpandHintEnabled()
                ) { enabled ->
                    cfg.setMomentsShowExpandHintEnabled(enabled)
                    refreshLive()
                }
            )
            textCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
            textCard.addView(
                buildToggleRow(
                    title = "收起长文自动回到原位",
                    checked = cfg.isMomentsCollapseSnapBackEnabled()
                ) { enabled ->
                    cfg.setMomentsCollapseSnapBackEnabled(enabled)
                }
            )
        }
        contentBox.addView(textCard)

        contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "图片与视频排布", palette, dpPx))
        val mediaCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)

        val photoModeBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
        }
        photoModeBox.addView(TextView(activity).apply {
            text = "多图排布样式（左文右图 / 横向 / 九宫格）"
            textSize = 14.2f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dpPx(8))
        })
        val photoModeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val curPhotoMode = cfg.getMomentsPhotoLayout()
        for ((modeKey, label) in listOf(
            DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE to "左文右图",
            DxConfig.MOMENTS_PHOTO_HORIZONTAL to "横排单行",
            DxConfig.MOMENTS_PHOTO_GRID to "九宫格"
        )) {
            photoModeRow.addView(
                MiuiWidgets.makeChip(
                    activity,
                    label,
                    selected = (curPhotoMode == modeKey),
                    palette = palette,
                    dpPx = dpPx,
                    solidPrimary = (curPhotoMode == modeKey)
                ) {
                    cfg.setMomentsPhotoLayout(modeKey)
                    refreshLive()
                    renderAll()
                }
            )
        }
        photoModeBox.addView(photoModeRow)
        mediaCard.addView(photoModeBox)

        if (curPhotoMode == DxConfig.MOMENTS_PHOTO_HORIZONTAL) {
            mediaCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
            val countRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
            }
            countRow.addView(TextView(activity).apply {
                text = "横排上限"
                textSize = 14.2f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val curMaxPhotos = cfg.getMomentsMaxHorizontalPhotos()
            for (cnt in listOf(2, 3, 4, 5, 6, 9)) {
                countRow.addView(
                    MiuiWidgets.makeChip(
                        activity,
                        "${cnt}",
                        selected = (curMaxPhotos == cnt),
                        palette = palette,
                        dpPx = dpPx,
                        solidPrimary = (curMaxPhotos == cnt)
                    ) {
                        cfg.setMomentsMaxHorizontalPhotos(cnt)
                        refreshLive()
                        renderAll()
                    }
                )
            }
            mediaCard.addView(countRow)
        }

        mediaCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        mediaCard.addView(
            buildToggleRow(
                title = "单图与视频紧凑缩放",
                checked = cfg.isMomentsCompactSingleMediaEnabled()
            ) { enabled ->
                cfg.setMomentsCompactSingleMediaEnabled(enabled)
                refreshLive()
            }
        )
        contentBox.addView(mediaCard)

        contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "评论区样式 DIY", palette, dpPx))
        val cmtCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
            setPadding(dpPx(16), dpPx(12), dpPx(16), dpPx(12))
        }
        cmtCard.addView(TextView(activity).apply {
            text = "评论容器结构"
            textSize = 13.8f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dpPx(7))
        })
        val curCmtStyle = cfg.getMomentsCommentContainerStyle()
        val cmtStyleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(10) }
        }
        for ((k, lbl) in listOf(
            DxConfig.COMMENT_STYLE_RAIL to "点线左轨",
            DxConfig.COMMENT_STYLE_CARD to "轻描边卡",
            DxConfig.COMMENT_STYLE_MINIMAL to "极简无框"
        )) {
            val isSel = curCmtStyle == k
            val chip = MiuiWidgets.makeChip(
                activity, lbl, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
            ) {
                cfg.setMomentsCommentContainerStyle(k)
                refreshLive()
                renderAll()
            }
            chip.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpPx(6)
            }
            cmtStyleRow.addView(chip)
        }
        cmtCard.addView(cmtStyleRow)

        cmtCard.addView(TextView(activity).apply {
            text = "回复符号样式"
            textSize = 13.8f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dpPx(7))
        })
        val curSymStyle = cfg.getMomentsCommentSymbolStyle()
        for (pair in listOf(
            DxConfig.COMMENT_SYMBOL_CURVE to "点线曲弧",
            DxConfig.COMMENT_SYMBOL_NODE to "极简节点",
            DxConfig.COMMENT_SYMBOL_BRACKET to "纤细折角",
            DxConfig.COMMENT_SYMBOL_NONE to "纯净无符"
        ).chunked(2)) {
            val symRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(6) }
            }
            pair.forEachIndexed { idx, (k, lbl) ->
                val isSel = curSymStyle == k
                val chip = MiuiWidgets.makeChip(
                    activity, lbl, selected = isSel, palette = palette, dpPx = dpPx, solidPrimary = isSel
                ) {
                    cfg.setMomentsCommentSymbolStyle(k)
                    refreshLive()
                    renderAll()
                }
                chip.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx == 0 && pair.size > 1) marginEnd = dpPx(8)
                }
                symRow.addView(chip)
            }
            cmtCard.addView(symRow)
        }

        fun addCommentSlider(
            title: String,
            minVal: Int,
            maxVal: Int,
            initVal: Int,
            unit: String,
            onChange: (Int) -> Unit
        ) {
            val hdr = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dpPx(8), 0, dpPx(2))
            }
            hdr.addView(TextView(activity).apply {
                text = title
                textSize = 13f
                setTextColor(palette.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val tv = TextView(activity).apply {
                text = "$initVal$unit"
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.primary)
            }
            hdr.addView(tv)
            cmtCard.addView(hdr)
            cmtCard.addView(SeekBar(activity).apply {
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
                        tv.text = "$v$unit"
                        if (fromUser) onChange(v)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        val v = (minVal + (sb?.progress ?: 0)).coerceIn(minVal, maxVal)
                        tv.text = "$v$unit"
                        onChange(v)
                        refreshLive()
                    }
                })
            })
        }

        addCommentSlider("色彩饱和度 / 浓度", 0, 100, cfg.getMomentsCommentSaturationPct(), "%") {
            cfg.setMomentsCommentSaturationPct(it)
        }
        addCommentSlider("线条与行间距", 40, 200, cfg.getMomentsCommentLineGapPct(), "%") {
            cfg.setMomentsCommentLineGapPct(it)
        }
        addCommentSlider("分隔虚线密度", 40, 220, cfg.getMomentsCommentDashDensityPct(), "%") {
            cfg.setMomentsCommentDashDensityPct(it)
        }
        addCommentSlider("容器圆角大小", 0, 28, cfg.getMomentsCommentRadiusDp(), "dp") {
            cfg.setMomentsCommentRadiusDp(it)
        }
        contentBox.addView(cmtCard)
    }

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "朋友与群聊主页卡片", palette, dpPx))
    val profileCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    profileCard.addView(
        buildToggleRow(
            title = "朋友主页美化",
            checked = cfg.isFriendProfileCardEnabled()
        ) { enabled ->
            cfg.setFriendProfileCardEnabled(enabled)
            refreshLive()
            renderAll()
        }
    )
    profileCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    profileCard.addView(
        buildToggleRow(
            title = "群聊信息点线美化",
            checked = cfg.isChatroomInfoCardEnabled()
        ) { enabled ->
            cfg.setChatroomInfoCardEnabled(enabled)
            refreshLive()
            renderAll()
        }
    )
    if (!cfg.isMomentsCardEnabled() && (cfg.isFriendProfileCardEnabled() || cfg.isChatroomInfoCardEnabled())) {
        profileCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        profileCard.addView(buildCardOpacitySliderBox(cfg))
    }
    contentBox.addView(profileCard)

    addFeatureGroupCard("朋友圈防删与视频", listOf("sns_no_delete", "sns_no_autoplay"))
}

internal fun DxPanelSession.renderFeaturesSystemPage() {
    addFeatureGroupCard("广告拦截与系统保护", listOf("biz_no_ad", "sns_no_ad", "screenshot_tip", "no_hotpatch", "ringtone_mute"))
}

internal fun DxPanelSession.renderFeaturesPersonalSpacePage() {
    val cfg = featureManager.config
    val isZygisk = DxInAppEduImporter.isZygiskStandaloneRuntime(activity)
    fun syncHubLive() {
        MePersonalHubEngine.registerActivity(activity)
        MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
        if (cfg.isFeatureEnabled("global_bg")) {
            GlobalBgFeature.refreshAllLiveActivities(cfg)
        }
    }

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "课程表与教务导入", palette, dpPx))
    val schedCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val snapNow = PersonalDataStore.load(activity)
    schedCard.addView(
        buildToggleRow(
            title = "启用课程表卡片",
            subtitle = if (snapNow.courses.isNotEmpty()) {
                "已导入 ${snapNow.courses.size} 节（${snapNow.timetableMeta.semesterName}）"
            } else {
                "支持拾光 175+ 高校、WakeUp 与 ICS"
            },
            checked = cfg.isMeHubEnabled() && cfg.isMeHubScheduleEnabled()
        ) { enabled ->
            if (enabled) cfg.setMeHubEnabled(true)
            cfg.setMeHubScheduleEnabled(enabled)
            syncHubLive()
            showSonner(if (enabled) "课程表功能已开启" else "课程表卡片已关闭", DotLineSonnerHost.Tone.SUCCESS)
            renderAll()
        }
    )
    schedCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    schedCard.addView(
        buildToggleRow(
            title = "课前 20 分钟顶栏课程提醒",
            checked = cfg.isBannerCourseAlertEnabled()
        ) { enabled ->
            cfg.setBannerCourseAlertEnabled(enabled)
            syncHubLive()
        }
    )
    val eduBtn = TextView(activity).apply {
        text = if (isZygisk) {
            "教务课表一键导入（内置拾光 175+ 高校）"
        } else {
            "教务课表一键导入（拾光 / edu-ai-dock）"
        }
        textSize = 13f
        setTypeface(Typeface.DEFAULT_BOLD)
        gravity = Gravity.CENTER
        setTextColor(palette.onPrimary)
        setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
        background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(13).toFloat())
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dpPx(16)
            rightMargin = dpPx(16)
            topMargin = dpPx(8)
            bottomMargin = dpPx(8)
        }
        isClickable = true
        isFocusable = true
        attachPressFeedback(this, 0.96f)
        setOnClickListener {
            cfg.setMeHubEnabled(true)
            cfg.setMeHubScheduleEnabled(true)
            DxInAppEduImporter.launchEduImport(activity, forceInApp = isZygisk) {
                syncHubLive()
                renderAll()
            }
        }
    }
    schedCard.addView(eduBtn)

    val schedActions = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dpPx(16), dpPx(0), dpPx(16), dpPx(12))
    }
    schedActions.addView(MiuiWidgets.makeChip(activity, "文件导入 (.wakeup/.ics)", selected = false, palette = palette, dpPx = dpPx) {
        cfg.setMeHubEnabled(true)
        cfg.setMeHubScheduleEnabled(true)
        MePersonalHubEngine.launchScheduleImportPicker(activity) {
            syncHubLive()
            showSonner("课表已导入并同步至个人页", DotLineSonnerHost.Tone.SUCCESS)
            renderAll()
        }
    })
    schedActions.addView(MiuiWidgets.makeChip(activity, "查看/编辑周课表", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true) {
        cfg.setMeHubEnabled(true)
        cfg.setMeHubScheduleEnabled(true)
        MePersonalHubDialogs.showTimetableDialog(
            activity = activity,
            onImportClick = { onDone ->
                MePersonalHubEngine.launchScheduleImportPicker(activity) {
                    syncHubLive()
                    onDone()
                }
            },
            onChanged = { syncHubLive(); renderAll() }
        )
    })
    schedCard.addView(schedActions)
    contentBox.addView(schedCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "取件码自动识别", palette, dpPx))
    val pickupCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    val pendingPickupCnt = snapNow.pickups.count { !it.pickedUp }
    pickupCard.addView(
        buildToggleRow(
            title = "启用待取快递与取件码识别",
            subtitle = if (pendingPickupCnt > 0) "当前待取 $pendingPickupCnt 件" else "",
            checked = cfg.isMeHubEnabled() && cfg.isMeHubPickupEnabled()
        ) { enabled ->
            if (enabled) cfg.setMeHubEnabled(true)
            cfg.setMeHubPickupEnabled(enabled)
            syncHubLive()
            showSonner(if (enabled) "取件码识别已开启" else "取件码识别已关闭", DotLineSonnerHost.Tone.SUCCESS)
            renderAll()
        }
    )
    pickupCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
    pickupCard.addView(
        buildToggleRow(
            title = "自动扫描微信快递通知",
            checked = cfg.isPickupAutoWeChatScanEnabled()
        ) { enabled ->
            cfg.setPickupAutoWeChatScanEnabled(enabled)
            if (enabled) {
                com.example.dx.feature.globalBg.WeChatRealDataProvider.scanRecentWeChatPickupCodesAsync(activity, force = true) { added ->
                    if (added > 0) syncHubLive()
                }
            }
        }
    )
    pickupCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

    val pickupStatusTv = TextView(activity).apply {
        text = if (isZygisk) {
            "通道状态：Zygisk 独立模式 · 可在模块 WebUI「开关 → 取件码自动识别」开启后台 Root 自动扫描系统短信与通知"
        } else {
            "通道状态：正在检测 DX App 短信权限与通知使用权实时连接…"
        }
        textSize = 11.5f
        setTextColor(palette.textSecondary)
        setLineSpacing(dp * 2f, 1f)
        setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(6))
    }
    pickupCard.addView(pickupStatusTv)
    if (!isZygisk) {
        Thread({
            val st = PersonalDataStore.queryLsposedPickupStatus(activity)
            activity.runOnUiThread {
                pickupStatusTv.text = if (!st.available) {
                    "通道状态：未检测到 DX App 桥接（请先打开一次 DX App）"
                } else {
                    val smsTxt = when {
                        st.smsGranted && st.smsEnabled -> "短信读取：已授权并生效 ✓"
                        st.smsGranted -> "短信读取：已授权（已暂停）"
                        else -> "短信读取：未授权 ✗"
                    }
                    val notifTxt = when {
                        st.notifGranted && st.notifConnected && st.notifEnabled -> "通知监听：已实时连接 ✓"
                        st.notifGranted && !st.notifConnected -> "通知监听：已授权但未绑定（点授权页重连）"
                        st.notifGranted -> "通知监听：已授权（已暂停）"
                        else -> "通知监听：未授权 ✗"
                    }
                    val warnTxt = if (st.sensitiveBlocked && !st.smsGranted) "\n注意：系统已屏蔽敏感短信通知，请务必授予「短信读取权限」" else ""
                    "LSPosed 识别通道：$smsTxt  |  $notifTxt$warnTxt"
                }
            }
        }, "dx-panel-pickup-st").start()
    }

    val pickupActions = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dpPx(16), dpPx(4), dpPx(16), dpPx(12))
    }
    pickupActions.addView(MiuiWidgets.makeChip(activity, "管理取件码", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true) {
        cfg.setMeHubEnabled(true)
        cfg.setMeHubPickupEnabled(true)
        MePersonalHubDialogs.showPickupCodeDialog(activity) { syncHubLive(); renderAll() }
    })
    pickupActions.addView(MiuiWidgets.makeChip(activity, "立即扫描识别", selected = false, palette = palette, dpPx = dpPx) {
        com.example.dx.feature.globalBg.WeChatRealDataProvider.scanRecentWeChatPickupCodesAsync(activity, force = true) { wcAdded ->
            if (wcAdded > 0) syncHubLive()
        }
        if (!isZygisk) {
            Thread({
                val (ok, smsAdded) = PersonalDataStore.triggerLsposedSmsScan(activity)
                activity.runOnUiThread {
                    syncHubLive()
                    val msg = if (ok && smsAdded > 0) "已识别并同步 $smsAdded 条新取件码" else "已完成短信与微信扫描"
                    showSonner(msg, DotLineSonnerHost.Tone.SUCCESS)
                    renderAll()
                }
            }, "dx-panel-scan-sms").start()
        } else {
            showSonner("已扫描微信近 3 天消息（系统短信请在 WebUI 开关页同步）", DotLineSonnerHost.Tone.SUCCESS)
        }
    })
    if (!isZygisk) {
        pickupActions.addView(MiuiWidgets.makeChip(activity, "权限设置", selected = false, palette = palette, dpPx = dpPx) {
            try {
                val launch = PersonalDataStore.resolveCompanionLaunchIntent(activity)
                if (launch != null) {
                    activity.startActivity(launch)
                } else {
                    activity.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            } catch (_: Throwable) {
                Toast.makeText(activity, "请打开 DX App「功能」页授予短信与通知权限", Toast.LENGTH_LONG).show()
            }
        })
    }
    pickupCard.addView(pickupActions)
    contentBox.addView(pickupCard)

    contentBox.addView(MiuiWidgets.makeSectionHeader(activity, "个人页空间组件（纪念日 · 随记 · 排序）", palette, dpPx))
    val hubCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx)
    hubCard.addView(
        buildToggleRow(
            title = "启用个人页空间总挂载",
            checked = cfg.isMeHubEnabled()
        ) { enabled ->
            cfg.setMeHubEnabled(enabled)
            syncHubLive()
            showSonner(if (enabled) "个人页空间组件已开启" else "个人页空间组件已关闭", DotLineSonnerHost.Tone.SUCCESS)
            renderAll()
        }
    )
    if (cfg.isMeHubEnabled()) {
        hubCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        hubCard.addView(
            buildToggleRow(
                title = "纪念日与农历倒数",
                checked = cfg.isMeHubAnniversaryEnabled()
            ) { enabled ->
                cfg.setMeHubAnniversaryEnabled(enabled)
                syncHubLive()
            }
        )
        hubCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        hubCard.addView(
            buildToggleRow(
                title = "随记便签",
                checked = cfg.isMeHubNotesEnabled()
            ) { enabled ->
                cfg.setMeHubNotesEnabled(enabled)
                syncHubLive()
            }
        )
        hubCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))
        val curHubRad = cfg.getMeHubCardRadiusDp()
        hubCard.addView(makeStepperRow(
            title = "个人空间卡片圆角",
            valueText = "${curHubRad}dp",
            canDec = curHubRad > 0,
            canInc = curHubRad < 36,
            onDec = { cfg.setMeHubCardRadiusDp(curHubRad - 2); syncHubLive(); renderAll() },
            onInc = { cfg.setMeHubCardRadiusDp(curHubRad + 2); syncHubLive(); renderAll() }
        ))
        hubCard.addView(MiuiWidgets.makeInsetDivider(activity, palette, dpPx))

        val orderBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(16), dpPx(10), dpPx(16), dpPx(10))
        }
        orderBox.addView(TextView(activity).apply {
            text = "个人空间卡片排序"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dpPx(8))
        })
        val curOrder = cfg.getMeHubCardOrder()
        val orderLabels = DxConfig.UNIFIED_ALL_CARDS.toMap()
        val unifiedActionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dpPx(8))
        }
        unifiedActionRow.addView(MiuiWidgets.makeChip(activity, "+ 个人空间卡片", true, palette, dpPx, solidPrimary = true) {
            val all = DxConfig.UNIFIED_ALL_CARDS
            val initialSelected = all.filter { (id, _) -> cfg.isMeHubCardActive(id) }.mapTo(LinkedHashSet()) { it.first }
            DxUnifiedCardKit.showUnifiedCardPickerDialog(
                activity = activity,
                title = "个人空间卡片自由混排（全 9 张）",
                subtitle = "自由组合负一屏与个人空间模块，即时同步至「我」页面",
                scheme = activeScheme,
                config = cfg,
                initialSelectedIds = initialSelected
            ) { nextSelected ->
                for ((id, _) in all) {
                    if (id in nextSelected) cfg.addCardToMeHub(id) else cfg.removeCardFromMeHub(id)
                }
                syncHubLive()
                showSonner("个人空间卡片组合已更新（已选 ${nextSelected.size} 张）", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        })
        unifiedActionRow.addView(MiuiWidgets.makeChip(activity, "+ 负一屏卡片", false, palette, dpPx) {
            val all = DxConfig.UNIFIED_ALL_CARDS
            val initialSelected = LinkedHashSet(cfg.getMinusOneVisibleCards())
            DxUnifiedCardKit.showUnifiedCardPickerDialog(
                activity = activity,
                title = "负一屏卡片自由混排（全 9 张）",
                subtitle = "自由组合负一屏与个人空间模块，首页左滑即刻生效",
                scheme = activeScheme,
                config = cfg,
                initialSelectedIds = initialSelected
            ) { nextSelected ->
                for ((id, _) in all) {
                    if (id in nextSelected) cfg.addCardToMinusOne(id) else cfg.removeCardFromMinusOne(id)
                }
                showSonner("负一屏卡片组合已更新（已选 ${nextSelected.size} 张），左滑即刻生效", DotLineSonnerHost.Tone.SUCCESS)
                renderAll()
            }
        })
        orderBox.addView(unifiedActionRow)
        curOrder.forEachIndexed { idx, cid ->
            val oRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(10), dpPx(7), dpPx(10), dpPx(7))
                background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dpPx(6)
                }
            }
            oRow.addView(TextView(activity).apply {
                text = "${idx + 1}.  ${orderLabels[cid] ?: cid}"
                textSize = 13f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (idx > 0) {
                oRow.addView(MiuiWidgets.makeChip(activity, "↑", selected = false, palette = palette, dpPx = dpPx) {
                    val next = curOrder.toMutableList()
                    java.util.Collections.swap(next, idx, idx - 1)
                    cfg.setMeHubCardOrder(next)
                    syncHubLive()
                    showSonner("已调整个人空间卡片顺序", DotLineSonnerHost.Tone.SUCCESS)
                    renderAll()
                })
            }
            if (idx < curOrder.lastIndex) {
                oRow.addView(MiuiWidgets.makeChip(activity, "↓", selected = false, palette = palette, dpPx = dpPx) {
                    val next = curOrder.toMutableList()
                    java.util.Collections.swap(next, idx, idx + 1)
                    cfg.setMeHubCardOrder(next)
                    syncHubLive()
                    showSonner("已调整个人空间卡片顺序", DotLineSonnerHost.Tone.SUCCESS)
                    renderAll()
                })
            }
            orderBox.addView(oRow)
        }
        hubCard.addView(orderBox)

        val quickBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dpPx(16), dpPx(2), dpPx(16), dpPx(12))
        }
        quickBar.addView(MiuiWidgets.makeChip(activity, "纪念日", selected = false, palette = palette, dpPx = dpPx) {
            MePersonalHubDialogs.showAnniversaryDialog(activity) { syncHubLive() }
        })
        quickBar.addView(MiuiWidgets.makeChip(activity, "随记", selected = false, palette = palette, dpPx = dpPx) {
            MePersonalHubDialogs.showNotesDialog(activity) { syncHubLive() }
        })
        hubCard.addView(quickBar)
    }
    contentBox.addView(hubCard)
}

internal fun showSnsCacheRecoveryDialog(
    activity: Activity,
    palette: MiuiPalette,
    dpPx: (Int) -> Int,
    featureManager: FeatureManager,
    onChanged: () -> Unit
) {
    val dlg = Dialog(activity)
    dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = MiuiWidgets.roundedBg(palette.surface, dpPx(24).toFloat(), palette.divider, dpPx(1))
        setPadding(dpPx(16), dpPx(16), dpPx(16), dpPx(14))
    }

    val header = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val titleCol = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    titleCol.addView(TextView(activity).apply {
        text = "本地缓存 · 好友历史朋友圈检索"
        textSize = 17f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    val summaryTv = TextView(activity).apply {
        text = "正在扫描本地 SnsInfo 缓存..."
        textSize = 11.5f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(2), 0, 0)
    }
    titleCol.addView(summaryTv)
    header.addView(titleCol)
    header.addView(MiuiWidgets.makeChip(activity, "关闭", selected = false, palette = palette, dpPx = dpPx) {
        dlg.dismiss()
    })
    sheet.addView(header)

    val searchRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dpPx(10), 0, dpPx(8))
    }
    val searchInput = EditText(activity).apply {
        hint = "搜索备注 / 昵称 / 微信号 / wxid..."
        textSize = 13.5f
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        setSingleLine(true)
        background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(12).toFloat(), palette.divider, dpPx(1))
        setPadding(dpPx(12), dpPx(9), dpPx(12), dpPx(9))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dpPx(8)
        }
    }
    searchRow.addView(searchInput)

    val listContainer = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }
    val scroll = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (activity.resources.displayMetrics.heightPixels * 0.52).toInt()
        )
        addView(listContainer)
    }

    lateinit var reloadList: () -> Unit

    searchRow.addView(MiuiWidgets.makeChip(activity, "检索", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true) {
        reloadList()
    })
    sheet.addView(searchRow)

    val actionBar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dpPx(8))
    }
    actionBar.addView(MiuiWidgets.makeChip(activity, "一键全量拦截恢复", selected = true, palette = palette, dpPx = dpPx) {
        if (!featureManager.config.isFeatureEnabled("sns_no_delete")) {
            featureManager.toggleFeature("sns_no_delete", true)
        }
        val res = SnsNoDeleteFeature.recoverAllHiddenCachedMoments()
        val msg = when {
            res.error != null -> res.error
            res.recoveredCount > 0 -> "已从本地缓存恢复 ${res.scannedUsers} 位好友共 ${res.recoveredCount} 条历史朋友圈并开启防删拦截"
            else -> "本地缓存中暂无可恢复的隐藏历史动态"
        }
        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
        reloadList()
        onChanged()
    })
    sheet.addView(actionBar)
    sheet.addView(scroll)

    reloadList = {
        listContainer.removeAllViews()
        val query = searchInput.text?.toString().orEmpty()
        val (friends, err) = SnsNoDeleteFeature.listCachedFriends(query = query, limit = 150)
        if (err != null) {
            summaryTv.text = err
            listContainer.addView(TextView(activity).apply {
                text = "$err\n\n提示：先进入一次微信「发现 -> 朋友圈」即可初始化本地缓存数据库。"
                textSize = 13f
                setTextColor(palette.textSecondary)
                setPadding(dpPx(8), dpPx(20), dpPx(8), dpPx(20))
            })
        } else {
            val totalHidden = friends.sumOf { it.hiddenCount }
            val totalPosts = friends.sumOf { it.totalCount }
            summaryTv.text = "共匹配 ${friends.size} 位好友 · 本地缓存 $totalPosts 条 · 可恢复 $totalHidden 条"
            if (friends.isEmpty()) {
                listContainer.addView(TextView(activity).apply {
                    text = if (query.isBlank()) "本地 SnsInfo 缓存中暂无好友朋友圈记录" else "未匹配到含 \"$query\" 的好友缓存"
                    textSize = 13f
                    setTextColor(palette.textSecondary)
                    setPadding(dpPx(8), dpPx(20), dpPx(8), dpPx(20))
                })
            } else {
                for (item in friends) {
                    val rowCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = MiuiWidgets.rippleRoundedBg(palette.cardBg, palette.ripple, dpPx(14).toFloat())
                        setPadding(dpPx(13), dpPx(11), dpPx(13), dpPx(11))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dpPx(7) }
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            showFriendCachedMomentsSheet(activity, palette, dpPx, featureManager, item.userName, item.displayName) {
                                reloadList()
                                onChanged()
                            }
                        }
                    }

                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dpPx(8)
                        }
                    }
                    col.addView(TextView(activity).apply {
                        text = item.displayName
                        textSize = 14.5f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(palette.textPrimary)
                    })
                    val idPart = if (item.displayName != item.userName) "${item.alias.ifBlank { item.userName }} · " else ""
                    val rangeStr = "${SnsNoDeleteFeature.formatEpochDate(item.oldestCreateTime)} ~ ${SnsNoDeleteFeature.formatEpochDate(item.latestCreateTime)}"
                    col.addView(TextView(activity).apply {
                        text = "${idPart}缓存 ${item.totalCount} 条 · $rangeStr"
                        textSize = 11.5f
                        setTextColor(palette.textSecondary)
                        setPadding(0, dpPx(2), 0, 0)
                    })
                    rowCard.addView(col)

                    if (item.hiddenCount > 0) {
                        rowCard.addView(MiuiWidgets.makeBadge(
                            activity,
                            "可恢复 ${item.hiddenCount}",
                            palette.primarySoftBg,
                            palette.primarySoftText,
                            dpPx
                        ))
                    } else if (item.protectedCount > 0) {
                        rowCard.addView(MiuiWidgets.makeBadge(
                            activity,
                            "已保护 ${item.protectedCount}",
                            palette.successBg,
                            palette.successText,
                            dpPx
                        ))
                    } else {
                        rowCard.addView(TextView(activity).apply {
                            text = "›"
                            textSize = 18f
                            setTextColor(palette.textSecondary)
                        })
                    }
                    listContainer.addView(rowCard)
                }
            }
        }
    }

    reloadList()
    dlg.setContentView(sheet)
    val dm = activity.resources.displayMetrics
    dlg.window?.setLayout((dm.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    showDialogSafely(activity, dlg)
}

private fun showFriendCachedMomentsSheet(
    activity: Activity,
    palette: MiuiPalette,
    dpPx: (Int) -> Int,
    featureManager: FeatureManager,
    userName: String,
    displayName: String = userName,
    onRecovered: () -> Unit
) {
    val dlg = Dialog(activity)
    dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = MiuiWidgets.roundedBg(palette.surface, dpPx(24).toFloat(), palette.divider, dpPx(1))
        setPadding(dpPx(16), dpPx(16), dpPx(16), dpPx(14))
    }

    val header = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val titleCol = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    titleCol.addView(TextView(activity).apply {
        text = if (displayName != userName) "$displayName ($userName)" else userName
        textSize = 15.5f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(palette.textPrimary)
    })
    val subTv = TextView(activity).apply {
        textSize = 11.5f
        setTextColor(palette.textSecondary)
        setPadding(0, dpPx(2), 0, 0)
    }
    titleCol.addView(subTv)
    header.addView(titleCol)
    header.addView(MiuiWidgets.makeChip(activity, "返回", selected = false, palette = palette, dpPx = dpPx) {
        dlg.dismiss()
    })
    sheet.addView(header)

    val btnBar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dpPx(10), 0, dpPx(8))
    }
    val listContainer = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }
    val scroll = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (activity.resources.displayMetrics.heightPixels * 0.48).toInt()
        )
        addView(listContainer)
    }

    lateinit var renderPosts: () -> Unit
    renderPosts = {
        btnBar.removeAllViews()
        listContainer.removeAllViews()
        val posts = SnsNoDeleteFeature.queryFriendCachedMoments(userName, limit = 100)
        val hiddenCount = posts.count { it.isHidden }
        val protectedCount = posts.count { it.isProtected }
        subTv.text = "共 ${posts.size} 条本地缓存 · 可恢复 $hiddenCount 条 · 已防删保护 $protectedCount 条"

        if (hiddenCount > 0) {
            btnBar.addView(MiuiWidgets.makeChip(
                activity,
                "拦截并恢复全部 ($hiddenCount)",
                selected = true,
                palette = palette,
                dpPx = dpPx,
                solidPrimary = true
            ) {
                if (!featureManager.config.isFeatureEnabled("sns_no_delete")) {
                    featureManager.toggleFeature("sns_no_delete", true)
                }
                val res = SnsNoDeleteFeature.recoverFriendByUserName(userName)
                val msg = if (res.error != null) {
                    res.error
                } else {
                    "已恢复 ${res.recoveredCount} 条历史朋友圈并加入防删拦截"
                }
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                renderPosts()
                onRecovered()
            })
        }
        btnBar.addView(MiuiWidgets.makeChip(activity, "打开好友相册", selected = true, palette = palette, dpPx = dpPx) {
            dlg.dismiss()
            if (!SnsNoDeleteFeature.openFriendAlbum(activity, userName)) {
                Toast.makeText(activity, "无法直接跳转相册，请手动从联系人进入", Toast.LENGTH_SHORT).show()
            }
        })
        if (posts.isNotEmpty()) {
            btnBar.addView(MiuiWidgets.makeChip(activity, "导出长图/归档", selected = false, palette = palette, dpPx = dpPx) {
                val scheme = GlobalBgFeature.resolveMonetScheme(activity, featureManager.config)
                val res = SnsNoDeleteFeature.exportFriendMomentsArchive(
                    context = activity,
                    userName = userName,
                    displayName = displayName,
                    posts = posts,
                    scheme = scheme,
                    archiveDir = featureManager.reportDir
                )
                val msg = if (res.success) {
                    val imgNote = if (res.imagePath.isNotEmpty()) "相册长图：${res.imagePath}" else ""
                    val txtNote = if (res.textPath.isNotEmpty()) "文本归档已保存" else ""
                    "已导出 ${res.exportedCount} 条动态！${listOf(imgNote, txtNote).filter { it.isNotEmpty() }.joinToString(" · ")}"
                } else {
                    res.error ?: "导出失败"
                }
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            })
        }

        if (posts.isEmpty()) {
            listContainer.addView(TextView(activity).apply {
                text = "该好友暂无本地缓存动态"
                textSize = 13f
                setTextColor(palette.textSecondary)
                setPadding(dpPx(8), dpPx(20), dpPx(8), dpPx(20))
            })
        } else {
            for (p in posts) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(13).toFloat())
                    setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dpPx(6) }
                }
                val top = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(TextView(activity).apply {
                    text = SnsNoDeleteFeature.formatEpochSeconds(p.createTime)
                    textSize = 11.5f
                    setTextColor(palette.textSecondary)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                val (badgeText, badgeBg, badgeFg) = when {
                    p.isHidden -> Triple("已隐藏 · 可恢复", palette.primarySoftBg, palette.primarySoftText)
                    p.isProtected -> Triple("已拦截保护", palette.successBg, palette.successText)
                    else -> Triple("相册可见", palette.surface, palette.textSecondary)
                }
                top.addView(MiuiWidgets.makeBadge(activity, badgeText, badgeBg, badgeFg, dpPx))
                card.addView(top)

                card.addView(TextView(activity).apply {
                    text = p.previewText
                    textSize = 13.5f
                    setTextColor(palette.textPrimary)
                    setPadding(0, dpPx(5), 0, 0)
                })
                listContainer.addView(card)
            }
        }
    }

    sheet.addView(btnBar)
    sheet.addView(scroll)
    renderPosts()

    dlg.setContentView(sheet)
    val dm = activity.resources.displayMetrics
    dlg.window?.setLayout((dm.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    showDialogSafely(activity, dlg)
}
