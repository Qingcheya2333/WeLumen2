package com.example.dx.feature.personal

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.components.DotLineNumberFlowView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MePersonalHubView(context: Context) : LinearLayout(context) {

    companion object {
        const val VIEW_TAG = "dx_me_personal_hub"
    }

    private val dp = resources.displayMetrics.density
    private fun dpPx(v: Int): Int = (v * dp + 0.5f).toInt()
    private val timeFmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)

    private var lastRenderSig: Int = 0
    private var playedEntranceAnim: Boolean = false
    private var editMode: Boolean = false
    private val cardEase = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    init {
        tag = VIEW_TAG
        orientation = LinearLayout.VERTICAL
        val sidePad = (resources.displayMetrics.widthPixels * 0.041f).toInt().coerceAtLeast(dpPx(14))
        setPadding(sidePad, dpPx(0), sidePad, dpPx(112))
        clipToPadding = false
        clipChildren = false
    }

    private fun attachCardPress(v: View) {
        v.setOnTouchListener { target, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target.animate().cancel()
                    target.animate().scaleX(0.975f).scaleY(0.975f)
                        .setDuration(85L).setInterpolator(DecelerateInterpolator(1.6f)).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    target.animate().cancel()
                    target.animate().scaleX(1f).scaleY(1f)
                        .setDuration(170L).setInterpolator(cardEase).start()
                }
            }
            false
        }
    }

    fun refresh(
        activity: Activity,
        config: DxConfig,
        scheme: MaterialMonetScheme,
        force: Boolean = false
    ) {
        val snap = PersonalDataStore.load(activity)
        val showSchedule = config.isMeHubScheduleEnabled()
        val showPickup = config.isMeHubPickupEnabled()
        val showAnniversary = config.isMeHubAnniversaryEnabled()
        val showNotes = config.isMeHubNotesEnabled()
        val cardRadDp = DxUnifiedCardKit.resolveCardRadiusDp(config)
        val opacityPct = config.getMomentsCardOpacityPct()
        val strokeLevel = config.getDotLineStrokeLevel()
        val uiScale = config.uiScaleFactor().coerceIn(0.85f, 1.22f)
        val order = config.getMeHubCardOrder()
        val hiddenMeCards = config.getMeHubHiddenCards()
        val nowBucket = (System.currentTimeMillis() / 60000L).toInt()

        var sig = scheme.cardSurface xor (scheme.primary shl 1) xor (if (scheme.isDark) 0x55AA else 0)
        sig = sig * 31 + (if (showSchedule) 1 else 0) + (if (showPickup) 8 else 0) + (if (showAnniversary) 2 else 0) + (if (showNotes) 4 else 0)
        sig = sig * 31 + cardRadDp + opacityPct * 7 + strokeLevel * 23 + (if (editMode) 0x777 else 0) + config.getUiScalePct() * 17
        sig = sig * 31 + order.hashCode() + hiddenMeCards.hashCode() * 13
        sig = sig * 31 + PersonalDataStore.dataVersion.toInt()
        sig = sig * 31 + nowBucket
        if (!force && sig == lastRenderSig && childCount > 0) return
        lastRenderSig = sig

        removeAllViews()

        val inkPrimary = scheme.onSurface
        val inkSecondary = scheme.onSurfaceVariant
        val borderStroke = DxUnifiedCardKit.resolveDotLineStrokeColor(scheme, config)
        val strokePx = DxUnifiedCardKit.resolveDotLineStrokePx(dp, config)
        val softChipBg = scheme.searchPillSurface
        val cardFill = DxUnifiedCardKit.resolveCardSurfaceColor(scheme, config)
        val accent = scheme.primary

        fun makeCardContainer(cardId: String, isEnabled: Boolean): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(15), dpPx(13), dpPx(15), dpPx(13))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cardRadDp * dp
                setColor(cardFill)
                setStroke(
                    strokePx,
                    if (editMode) ((accent and 0x00FFFFFF) or 0x66000000) else borderStroke
                )
            }
            alpha = if (editMode && !isEnabled) 0.45f else 1f
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(11)
            }
            setOnLongClickListener {
                editMode = !editMode
                refresh(activity, config, scheme, force = true)
                true
            }
        }

        fun makePillBtn(label: String, emphasized: Boolean = false, solidPrimary: Boolean = false, onClick: () -> Unit): TextView = TextView(context).apply {
            text = label
            textSize = 11f * uiScale
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(
                when {
                    solidPrimary -> scheme.onPrimary
                    emphasized -> accent
                    else -> inkSecondary
                }
            )
            setPadding(dpPx(10), dpPx(4), dpPx(10), dpPx(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f * dp
                setColor(
                    when {
                        solidPrimary -> accent
                        emphasized -> ((accent and 0x00FFFFFF) or 0x1A000000)
                        else -> softChipBg
                    }
                )
                if (!solidPrimary) {
                    setStroke(strokePx, if (emphasized) ((accent and 0x00FFFFFF) or 0x55000000) else borderStroke)
                }
            }
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dpPx(6)
            }
            setOnClickListener { onClick() }
        }

        fun makeCardHeader(title: String, subtitle: String? = null, actions: List<View> = emptyList()): LinearLayout {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dpPx(10))
            }
            val dot = View(context).apply {
                layoutParams = LayoutParams(dpPx(6), dpPx(6)).apply { marginEnd = dpPx(7) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accent)
                }
            }
            row.addView(dot)
            val titleWrap = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            titleWrap.addView(TextView(context).apply {
                text = title
                textSize = 14f * uiScale
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(inkPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (!subtitle.isNullOrBlank()) {
                titleWrap.addView(TextView(context).apply {
                    text = " · $subtitle"
                    textSize = 11.5f * uiScale
                    setTextColor(inkSecondary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            row.addView(titleWrap)
            for (a in actions) row.addView(a)
            return row
        }

        fun makeHairlineDivider(): View = View(context).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpPx(1)).apply {
                topMargin = dpPx(6)
                bottomMargin = dpPx(6)
            }
            setBackgroundColor(borderStroke)
        }

        fun wrapWithEditBarIfNeeded(
            cardView: View,
            cardId: String,
            cardIdx: Int,
            currentlyOn: Boolean,
            onToggleVisible: (Boolean) -> Unit
        ): View {
            if (!editMode) return cardView
            val wrapper = LinearLayout(context).apply {
                orientation = VERTICAL
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dpPx(12)
                }
            }
            val bar = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(6), dpPx(2), dpPx(4), dpPx(6))
            }

            bar.addView(TextView(context).apply {
                text = "⋮⋮"
                textSize = 12.5f * uiScale
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(inkSecondary)
                setPadding(0, 0, dpPx(6), 0)
            })
            val labelWrap = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            labelWrap.addView(TextView(context).apply {
                text = DxConfig.cardDisplayName(cardId)
                textSize = 11.8f * uiScale
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(inkPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val originLabel = if (cardId in DxConfig.MINUS_ONE_DEFAULT_ORDER) "负一屏" else "个人空间"
            labelWrap.addView(TextView(context).apply {
                text = " · $originLabel"
                textSize = 10.5f * uiScale
                setTextColor(inkSecondary)
                maxLines = 1
            })
            bar.addView(labelWrap)
            if (cardIdx > 0) {
                bar.addView(makePillBtn("↑") {
                    val next = order.toMutableList()
                    java.util.Collections.swap(next, cardIdx, cardIdx - 1)
                    config.setMeHubCardOrder(next)
                    refresh(activity, config, scheme, force = true)
                })
            }
            if (cardIdx < order.lastIndex) {
                bar.addView(makePillBtn("↓") {
                    val next = order.toMutableList()
                    java.util.Collections.swap(next, cardIdx, cardIdx + 1)
                    config.setMeHubCardOrder(next)
                    refresh(activity, config, scheme, force = true)
                })
            }
            bar.addView(makePillBtn(
                label = if (currentlyOn) "显示中" else "已隐藏",
                emphasized = false,
                solidPrimary = currentlyOn
            ) {
                onToggleVisible(!currentlyOn)
                refresh(activity, config, scheme, force = true)
            })
            wrapper.addView(bar)
            (cardView.layoutParams as? MarginLayoutParams)?.let { lp ->
                lp.bottomMargin = 0
                cardView.layoutParams = lp
            }
            cardView.alpha = if (currentlyOn) 1f else 0.45f
            wrapper.addView(cardView)
            return wrapper
        }

        val hasExtraUnifiedCards = order.any { it !in DxConfig.ME_HUB_DEFAULT_ORDER && it !in hiddenMeCards }
        if (showSchedule || showPickup || showAnniversary || showNotes || hasExtraUnifiedCards || editMode) {
            val secBar = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(4), 0, dpPx(2), dpPx(8))
            }
            secBar.addView(TextView(context).apply {
                text = if (editMode) "编辑个人空间 · 增减与排序" else "个人空间 · DOT-LINE"
                textSize = 11f * uiScale
                letterSpacing = 0.06f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(if (editMode) accent else inkSecondary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (editMode) {
                secBar.addView(makePillBtn("+ 卡片", emphasized = true) {
                    val activeSet = DxConfig.UNIFIED_ALL_CARD_IDS.filter { config.isMeHubCardActive(it) }.toSet()
                    DxUnifiedCardKit.showUnifiedCardPickerDialog(
                        activity = activity,
                        title = "自定义个人空间卡片",
                        subtitle = "自由混排负一屏与个人空间模块 · 实时生效",
                        scheme = scheme,
                        config = config,
                        initialSelectedIds = activeSet
                    ) { selectedIds ->
                        for ((id, _) in DxConfig.UNIFIED_ALL_CARDS) {
                            if (id in selectedIds) config.addCardToMeHub(id) else config.removeCardFromMeHub(id)
                        }
                        refresh(activity, config, scheme, force = true)
                    }
                })
            }
            secBar.addView(makePillBtn(if (editMode) "完成" else "编辑", emphasized = false, solidPrimary = editMode) {
                editMode = !editMode
                refresh(activity, config, scheme, force = true)
            })
            addView(secBar)
        }

        order.forEachIndexed { cardIdx, cardId ->
            when (cardId) {
                DxConfig.ME_HUB_CARD_SCHEDULE -> if (showSchedule || editMode) {
                    val card = makeCardContainer(cardId, showSchedule)
                    val todayEd = ChineseLunarCalendar.todayEpochDay()
                    val week = PersonalDataStore.computeSemesterWeek(snap.timetableMeta, todayEd)
                    val dow = PersonalDataStore.dayOfWeekMon1Sun7(todayEd)
                    val todayCourses = PersonalDataStore.coursesForDay(snap.courses, dow, week)
                    val live = PersonalDataStore.findLiveOrNextCourse(todayCourses, snap.timetableMeta.nodeTimes)

                    val openTimetable = {
                        MePersonalHubDialogs.showTimetableDialog(
                            activity = activity,
                            onImportClick = { onDone ->
                                MePersonalHubEngine.launchScheduleImportPicker(activity) {
                                    refresh(activity, config, scheme, force = true)
                                    onDone()
                                }
                            },
                            onChanged = { refresh(activity, config, scheme, force = true) }
                        )
                    }

                    card.addView(
                        makeCardHeader(
                            title = "今日课程",
                            subtitle = "第${week}周 ${PersonalDataStore.dayOfWeekShortLabel(dow)}",
                            actions = if (editMode) {
                                emptyList()
                            } else {
                                listOf(
                                    makePillBtn("导入") {
                                        DxUnifiedCardKit.showDotLineChoiceDialog(
                                            activity = activity,
                                            title = "选择课表导入方式",
                                            subtitle = "支持高校教务直连与本地课表文件",
                                            scheme = scheme,
                                            config = config,
                                            options = listOf(
                                                Triple(
                                                    DotLineGlyph.OPEN_EXT,
                                                    "教务直连导入",
                                                    "拾光仓库 175+ 高校教务系统 / WakeUp 分享口令"
                                                ),
                                                Triple(
                                                    DotLineGlyph.SAVE_DOWNLOAD,
                                                    "本地文件导入",
                                                    "支持 .wakeup_schedule / .ics 日历 / JSON 文件"
                                                )
                                            )
                                        ) { which ->
                                            if (which == 0) {
                                                DxInAppEduImporter.launchEduImport(activity) {
                                                    refresh(activity, config, scheme, force = true)
                                                }
                                            } else {
                                                MePersonalHubEngine.launchScheduleImportPicker(activity) {
                                                    refresh(activity, config, scheme, force = true)
                                                }
                                            }
                                        }
                                    },
                                    makePillBtn("周课表", emphasized = true) { openTimetable() }
                                )
                            }
                        )
                    )

                    if (todayCourses.isEmpty()) {
                        card.addView(TextView(context).apply {
                            text = if (snap.courses.isEmpty()) {
                                "尚未添加课程 · 点右上角「导入」支持 WakeUp / ICS，或点「周课表」手动添加"
                            } else {
                                "今日无课 · 好好休息，点击查看完整周课表"
                            }
                            textSize = 12.2f
                            setTextColor(inkSecondary)
                            setLineSpacing(dp * 2f, 1f)
                            setOnClickListener { openTimetable() }
                        })
                    } else {

                        if (live.course != null) {
                            val hero = LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(dpPx(11), dpPx(9), dpPx(11), dpPx(9))
                                background = GradientDrawable().apply {
                                    shape = GradientDrawable.RECTANGLE
                                    cornerRadius = 12f * dp
                                    setColor((accent and 0x00FFFFFF) or 0x14000000)
                                    setStroke(dpPx(1), (accent and 0x00FFFFFF) or 0x55000000)
                                }
                                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                    bottomMargin = dpPx(8)
                                }
                                setOnClickListener { openTimetable() }
                            }
                            val hLeft = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            }
                            hLeft.addView(TextView(context).apply {
                                text = live.statusBadge
                                textSize = 11f
                                setTypeface(Typeface.DEFAULT_BOLD)
                                setTextColor(accent)
                            })
                            hLeft.addView(TextView(context).apply {
                                text = live.course.name
                                textSize = 14.5f
                                setTypeface(Typeface.DEFAULT_BOLD)
                                setTextColor(inkPrimary)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(0, dpPx(2), 0, 0)
                            })
                            val hRight = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.END
                            }
                            hRight.addView(TextView(context).apply {
                                text = live.timeRange
                                textSize = 12f
                                setTypeface(Typeface.DEFAULT_BOLD)
                                setTextColor(inkPrimary)
                            })
                            if (live.course.room.isNotBlank()) {
                                hRight.addView(TextView(context).apply {
                                    text = "@${live.course.room}"
                                    textSize = 11f
                                    setTextColor(inkSecondary)
                                })
                            }
                            hero.addView(hLeft)
                            hero.addView(hRight)
                            card.addView(hero)
                        }

                        todayCourses.take(4).forEachIndexed { idx, c ->
                            if (idx > 0) card.addView(makeHairlineDivider())
                            val (sStr, eStr) = PersonalDataStore.nodeTimeRange(c, snap.timetableMeta.nodeTimes)
                            val row = LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(dpPx(2), dpPx(3), dpPx(2), dpPx(3))
                                setOnClickListener { openTimetable() }
                            }
                            row.addView(TextView(context).apply {
                                text = "${c.startNode}-${c.startNode + c.step - 1}节"
                                textSize = 11f
                                setTypeface(Typeface.DEFAULT_BOLD)
                                setTextColor(inkSecondary)
                                layoutParams = LayoutParams(dpPx(48), ViewGroup.LayoutParams.WRAP_CONTENT)
                            })
                            row.addView(TextView(context).apply {
                                text = c.name
                                textSize = 13.2f
                                setTypeface(Typeface.DEFAULT_BOLD)
                                setTextColor(inkPrimary)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            })
                            row.addView(TextView(context).apply {
                                text = if (c.room.isNotBlank()) "$sStr · ${c.room}" else "$sStr–$eStr"
                                textSize = 11.2f
                                setTextColor(inkSecondary)
                                maxLines = 1
                            })
                            card.addView(row)
                        }
                    }
                    addView(wrapWithEditBarIfNeeded(card, cardId, cardIdx, showSchedule) { config.setMeHubScheduleEnabled(it) })
                }

                DxConfig.ME_HUB_CARD_PICKUP -> if (showPickup || editMode) {
                    val card = makeCardContainer(cardId, showPickup)
                    val openPickup = {
                        MePersonalHubDialogs.showPickupCodeDialog(activity) {
                            refresh(activity, config, scheme, force = true)
                        }
                    }
                    val pending = snap.pickups.filter { !it.pickedUp }
                    card.addView(
                        makeCardHeader(
                            title = "待取快递",
                            subtitle = if (pending.isEmpty()) "无待取包裹" else "${pending.size} 件待取",
                            actions = if (editMode) {
                                emptyList()
                            } else {
                                listOf(makePillBtn("+ 取件码", emphasized = true) { openPickup() })
                            }
                        )
                    )
                    if (pending.isEmpty()) {
                        card.addView(TextView(context).apply {
                            text = "暂无待取快递 · 支持粘贴取件短信、微信扫描与 DX App 系统通知自动同步"
                            textSize = 12.2f
                            setTextColor(inkSecondary)
                            setOnClickListener { openPickup() }
                        })
                    } else {
                        pending.take(3).forEachIndexed { idx, p ->
                            if (idx > 0) card.addView(makeHairlineDivider())
                            val pRow = LinearLayout(context).apply {
                                orientation = HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(dpPx(2), dpPx(3), dpPx(2), dpPx(3))
                                setOnClickListener { openPickup() }
                            }
                            val left = LinearLayout(context).apply {
                                orientation = VERTICAL
                                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            }
                            left.addView(TextView(context).apply {
                                text = p.code
                                textSize = 16.5f
                                typeface = Typeface.MONOSPACE
                                setTypeface(typeface, Typeface.BOLD)
                                setTextColor(accent)
                            })
                            left.addView(TextView(context).apply {
                                text = "${p.station} · ${p.carrier}"
                                textSize = 11.2f
                                setTextColor(inkSecondary)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            })
                            pRow.addView(left)
                            pRow.addView(makePillBtn("已取 ✓", emphasized = true) {
                                PersonalDataStore.togglePickupPicked(activity, p.id)
                                refresh(activity, config, scheme, force = true)
                            })
                            card.addView(pRow)
                        }
                    }
                    addView(wrapWithEditBarIfNeeded(card, cardId, cardIdx, showPickup) { config.setMeHubPickupEnabled(it) })
                }

                DxConfig.ME_HUB_CARD_ANNIVERSARY -> if (showAnniversary || editMode) {
                    val card = makeCardContainer(cardId, showAnniversary)
                    val openAnn = {
                        MePersonalHubDialogs.showAnniversaryDialog(activity) {
                            refresh(activity, config, scheme, force = true)
                        }
                    }
                    card.addView(
                        makeCardHeader(
                            title = "纪念日",
                            subtitle = if (snap.anniversaries.isEmpty()) "倒数 · 农历" else "${snap.anniversaries.size} 项",
                            actions = if (editMode) {
                                emptyList()
                            } else {
                                listOf(makePillBtn("+ 管理", emphasized = true) { openAnn() })
                            }
                        )
                    )

                    val todayEd = ChineseLunarCalendar.todayEpochDay()
                    val topItems = snap.anniversaries
                        .sortedWith(compareByDescending<PersonalDataStore.AnniversaryItem> { it.pinned }.thenBy {
                            val d = PersonalDataStore.computeAnniversaryDisplay(it, todayEd)
                            if (d.isCountdown) d.daysAbs else 100000 + d.daysAbs
                        })
                        .take(4)

                    if (topItems.isEmpty()) {
                        card.addView(TextView(context).apply {
                            text = "记录重要纪念日、考试倒数或农历生日 · 点击添加"
                            textSize = 12.2f
                            setTextColor(inkSecondary)
                            setOnClickListener { openAnn() }
                        })
                    } else {
                        for (pair in topItems.chunked(2)) {
                            val gridRow = LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                setPadding(0, 0, 0, dpPx(6))
                            }
                            pair.forEachIndexed { idx, item ->
                                val disp = PersonalDataStore.computeAnniversaryDisplay(item, todayEd)
                                val cell = LinearLayout(context).apply {
                                    orientation = LinearLayout.VERTICAL
                                    setPadding(dpPx(11), dpPx(9), dpPx(11), dpPx(9))
                                    background = GradientDrawable().apply {
                                        shape = GradientDrawable.RECTANGLE
                                        cornerRadius = 13f * dp
                                        setColor(softChipBg)
                                        setStroke(dpPx(1), if (disp.isToday || item.pinned) ((accent and 0x00FFFFFF) or 0x66000000) else borderStroke)
                                    }
                                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                        if (idx == 0 && pair.size > 1) marginEnd = dpPx(8)
                                    }
                                    attachCardPress(this)
                                    setOnClickListener { openAnn() }
                                }
                                cell.addView(TextView(context).apply {
                                    text = item.title
                                    textSize = 12.2f
                                    setTypeface(Typeface.DEFAULT_BOLD)
                                    setTextColor(inkPrimary)
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                })
                                val numRow = LinearLayout(context).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    setPadding(0, dpPx(4), 0, dpPx(2))
                                }
                                numRow.addView(TextView(context).apply {
                                    text = disp.prefixLabel + " "
                                    textSize = 10.5f
                                    setTextColor(inkSecondary)
                                })
                                val flowNum = DotLineNumberFlowView(context).apply {
                                    configure(
                                        textSizeSp = 19f,
                                        textColor = if (disp.isCountdown) accent else inkPrimary,
                                        bold = true
                                    )
                                    val targetNum = if (disp.isToday) 0 else disp.daysAbs
                                    setNumber(targetNum, animate = !playedEntranceAnim || force, rollFromZero = !playedEntranceAnim && targetNum > 0)
                                }
                                numRow.addView(flowNum)
                                numRow.addView(TextView(context).apply {
                                    text = " 天"
                                    textSize = 10.5f
                                    setTextColor(inkSecondary)
                                })
                                cell.addView(numRow)
                                cell.addView(TextView(context).apply {
                                    text = disp.dateSubLabel
                                    textSize = 10f
                                    setTextColor(inkSecondary)
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                })
                                gridRow.addView(cell)
                            }
                            if (pair.size == 1) {
                                gridRow.addView(View(context).apply {
                                    layoutParams = LayoutParams(0, 1, 1f)
                                })
                            }
                            card.addView(gridRow)
                        }
                    }
                    addView(wrapWithEditBarIfNeeded(card, cardId, cardIdx, showAnniversary) { config.setMeHubAnniversaryEnabled(it) })
                }

                DxConfig.ME_HUB_CARD_NOTES -> if (showNotes || editMode) {
                    val card = makeCardContainer(cardId, showNotes)
                    val openNotes = {
                        MePersonalHubDialogs.showNotesDialog(activity) {
                            refresh(activity, config, scheme, force = true)
                        }
                    }
                    card.addView(
                        makeCardHeader(
                            title = "随记",
                            subtitle = if (snap.notes.isEmpty()) "便签" else "${snap.notes.size} 条",
                            actions = if (editMode) {
                                emptyList()
                            } else {
                                listOf(makePillBtn("+ 记一笔", emphasized = true) { openNotes() })
                            }
                        )
                    )
                    val topNotes = snap.notes.take(3)
                    if (topNotes.isEmpty()) {
                        card.addView(TextView(context).apply {
                            text = "随手记下灵感、备忘或待办事项 · 点击快速记录"
                            textSize = 12.2f
                            setTextColor(inkSecondary)
                            setOnClickListener { openNotes() }
                        })
                    } else {
                        topNotes.forEachIndexed { idx, n ->
                            if (idx > 0) card.addView(makeHairlineDivider())
                            val noteRow = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                setPadding(dpPx(2), dpPx(3), dpPx(2), dpPx(3))
                                setOnClickListener { openNotes() }
                            }
                            noteRow.addView(TextView(context).apply {
                                text = (if (n.pinned) "● " else "") + n.content
                                textSize = 13.2f
                                setTextColor(inkPrimary)
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                                setLineSpacing(dp * 1.5f, 1f)
                            })
                            val meta = buildString {
                                if (n.tag.isNotBlank()) append("#${n.tag}  ·  ")
                                append(timeFmt.format(Date(n.updatedAt.takeIf { it > 0 } ?: n.createdAt)))
                            }
                            noteRow.addView(TextView(context).apply {
                                text = meta
                                textSize = 10.5f
                                setTextColor(inkSecondary)
                                setPadding(0, dpPx(2), 0, 0)
                            })
                            card.addView(noteRow)
                        }
                    }
                    addView(wrapWithEditBarIfNeeded(card, cardId, cardIdx, showNotes) { config.setMeHubNotesEnabled(it) })
                }

                DxConfig.M1_CARD_FLIP,
                DxConfig.M1_CARD_WALLET,
                DxConfig.M1_CARD_QUICK_RAIL,
                DxConfig.M1_CARD_MOMENTS_DX,
                DxConfig.M1_CARD_UTILITY_GRID -> {
                    val isOn = cardId !in hiddenMeCards
                    if (isOn || editMode) {
                        val contentW = (resources.displayMetrics.widthPixels - paddingLeft - paddingRight)
                            .coerceAtLeast(dpPx(260))
                        val cardBody = DxUnifiedCardKit.buildMinusOneCardForMeHub(
                            activity = activity,
                            cardId = cardId,
                            scheme = scheme,
                            config = config,
                            containerWidthPx = contentW
                        )
                        if (cardBody != null) {
                            cardBody.layoutParams = LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dpPx(11) }
                            cardBody.setOnLongClickListener {
                                editMode = !editMode
                                refresh(activity, config, scheme, force = true)
                                true
                            }
                            addView(
                                wrapWithEditBarIfNeeded(cardBody, cardId, cardIdx, isOn) { nextOn ->
                                    if (nextOn) config.addCardToMeHub(cardId) else config.removeCardFromMeHub(cardId)
                                }
                            )
                        }
                    }
                }
            }
        }

        DxFontManager.applyToViewTree(this)

        if (!playedEntranceAnim && childCount > 0) {
            playedEntranceAnim = true
            for (i in 0 until childCount) {
                val child = getChildAt(i) ?: continue
                child.alpha = 0f
                child.translationY = 14f * dp
                child.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay((i * 42L).coerceAtMost(180L))
                    .setDuration(280L)
                    .setInterpolator(cardEase)
                    .start()
            }
        }
    }
}
