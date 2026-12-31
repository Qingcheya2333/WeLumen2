package com.example.dx.feature.personal

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.feature.globalBg.MaterialMonetPalette
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.ui.components.DotLineCalendarPickerView
import com.example.dx.ui.panel.MiuiPalette
import com.example.dx.ui.panel.MiuiWidgets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MePersonalHubDialogs {

    private fun canShowDialog(activity: Activity): Boolean =
        !activity.isFinishing && !activity.isDestroyed && activity.window?.decorView?.windowToken != null

    private fun safeShowDialog(activity: Activity, dialog: Dialog) {
        if (!canShowDialog(activity)) return
        try {
            dialog.show()
        } catch (_: Throwable) {
        }
    }

    private fun resolveEffectiveDark(activity: Activity, cfg: DxConfig): Boolean = try {
        GlobalBgFeature.isEffectiveDarkMode(activity, cfg)
    } catch (_: Throwable) {
        DxHostBaseSdk.isEffectiveDarkMode(activity)
    }

    private fun resolvePalette(activity: Activity): MiuiPalette {
        val cfg = DxConfig.fromContext(activity)
        val isDark = resolveEffectiveDark(activity, cfg)
        val scheme = MaterialMonetPalette.resolve(activity, cfg.getDotLineAccent(), isDark, cfg.getDotLineCustomAccentRgb())
        return MiuiPalette.fromMonet(scheme)
    }

    private fun createSheetDialog(activity: Activity): Pair<Dialog, LinearLayout> {
        val cfg = DxConfig.fromContext(activity)
        val isDark = resolveEffectiveDark(activity, cfg)
        val scheme = MaterialMonetPalette.resolve(activity, cfg.getDotLineAccent(), isDark, cfg.getDotLineCustomAccentRgb())
        val strokeColor = DxUnifiedCardKit.resolveDotLineStrokeColor(scheme, cfg)
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(true)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = MiuiWidgets.roundedBg(scheme.cardSurface, dpPx(24).toFloat(), strokeColor, dpPx(1))
            setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(16))
        }
        dialog.setContentView(root)
        dialog.setOnShowListener {
            DxFontManager.applyToViewTree(root)
        }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.44f)
            val dm = activity.resources.displayMetrics
            val targetW = kotlin.math.min((dm.widthPixels * 0.93f).toInt(), (436f * dp).toInt())
            setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
        return dialog to root
    }

    private fun buildSheetHeader(
        activity: Activity,
        title: String,
        subtitle: String,
        palette: MiuiPalette,
        dpPx: (Int) -> Int,
        onClose: () -> Unit
    ): LinearLayout {
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dpPx(10))
        }
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dpPx(10))
        }
        val textCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpPx(8)
            }
        }
        val titleLine = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLine.addView(View(activity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.primary)
            }
            layoutParams = LinearLayout.LayoutParams(dpPx(6), dpPx(6)).apply {
                marginEnd = dpPx(8)
            }
        })
        titleLine.addView(TextView(activity).apply {
            text = title
            textSize = 17.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            includeFontPadding = false
        })
        textCol.addView(titleLine)
        if (subtitle.isNotBlank()) {
            textCol.addView(TextView(activity).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(dpPx(14), dpPx(4), 0, 0)
            })
        }
        val closeBtn = TextView(activity).apply {
            text = "×"
            textSize = 17f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(999).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(dpPx(32), dpPx(32))
            setOnClickListener { onClose() }
        }
        bar.addView(textCol)
        bar.addView(closeBtn)
        wrap.addView(bar)
        wrap.addView(View(activity).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1.coerceAtLeast(dpPx(1)))
        })
        return wrap
    }

    private fun makeEditInput(
        activity: Activity,
        hintText: String,
        initial: String,
        palette: MiuiPalette,
        dpPx: (Int) -> Int,
        singleLine: Boolean = true,
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ): EditText = EditText(activity).apply {
        hint = hintText
        setText(initial)
        textSize = 13.5f
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        setSingleLine(singleLine)
        this.inputType = inputType
        if (!singleLine) {
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
        }
        setPadding(dpPx(13), dpPx(10), dpPx(13), dpPx(10))
        background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(14).toFloat(), palette.divider, dpPx(1))
    }

    fun showNotesDialog(activity: Activity, onChanged: () -> Unit) {
        val palette = resolvePalette(activity)
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val (dialog, root) = createSheetDialog(activity)
        val maxScrollH = (activity.resources.displayMetrics.heightPixels * 0.52f).toInt()

        var editingId: String? = null
        var editingPinned = false
        var searchQuery = ""
        var filterEpochDay: Long? = null
        var noteCalVisible = false

        root.addView(buildSheetHeader(activity, "随记", "本地离线保存 · 可按日历表筛选或点击编辑", palette, dpPx) {
            dialog.dismiss()
        })

        val composer = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
            setPadding(dpPx(12), dpPx(12), dpPx(12), dpPx(12))
        }
        val contentEt = makeEditInput(activity, "写点想法、待办或临时备忘…", "", palette, dpPx, singleLine = false)
        composer.addView(contentEt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val metaRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpPx(8), 0, 0)
        }
        val tagEt = makeEditInput(activity, "#标签 (可选)", "", palette, dpPx, singleLine = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpPx(6)
            }
        }
        val calToggleBtn = TextView(activity).apply {
            text = "日历"
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.primary)
            setPadding(dpPx(12), dpPx(9), dpPx(12), dpPx(9))
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(999).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dpPx(6)
            }
        }
        val saveBtn = TextView(activity).apply {
            text = "记录"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.onPrimary)
            setPadding(dpPx(16), dpPx(9), dpPx(16), dpPx(9))
            background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(999).toFloat())
        }
        metaRow.addView(tagEt)
        metaRow.addView(calToggleBtn)
        metaRow.addView(saveBtn)
        composer.addView(metaRow)
        root.addView(composer)

        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        lateinit var renderList: () -> Unit
        val noteCalWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(8)
            }
        }
        val noteCalPicker = DotLineCalendarPickerView(
            activity,
            palette,
            ChineseLunarCalendar.todayEpochDay(),
            showRangeFromToday = false
        ) { pickedEd ->
            filterEpochDay = pickedEd
            val iso = PersonalDataStore.formatEpochDayIso(pickedEd)
            calToggleBtn.text = iso.substring(5)
            renderList()
        }
        val noteCalBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(2), dpPx(6), dpPx(2), 0)
        }
        noteCalBar.addView(TextView(activity).apply {
            text = "点击日期查看当日随记，或将日期写入标签"
            textSize = 11f
            setTextColor(palette.textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        noteCalBar.addView(TextView(activity).apply {
            text = "全部日期"
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.primary)
            setPadding(dpPx(8), dpPx(4), dpPx(8), dpPx(4))
            setOnClickListener {
                filterEpochDay = null
                calToggleBtn.text = "日历"
                renderList()
            }
        })
        noteCalWrap.addView(noteCalPicker)
        noteCalWrap.addView(noteCalBar)
        root.addView(noteCalWrap)

        calToggleBtn.setOnClickListener {
            noteCalVisible = !noteCalVisible
            noteCalWrap.visibility = if (noteCalVisible) View.VISIBLE else View.GONE
        }

        val searchEt = makeEditInput(activity, "搜索随记内容或标签…", "", palette, dpPx, singleLine = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(10)
                bottomMargin = dpPx(8)
            }
        }
        root.addView(searchEt)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxScrollH)
            addView(listBox)
        }
        root.addView(scroll)

        val timeFmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)

        renderList = {
            listBox.removeAllViews()
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            val filterIso = filterEpochDay?.let { PersonalDataStore.formatEpochDayIso(it) }
            val notes = PersonalDataStore.load(activity).notes.filter { n ->
                val matchesQ = q.isEmpty() || n.content.lowercase(Locale.ROOT).contains(q) || n.tag.lowercase(Locale.ROOT).contains(q)
                val matchesDay = filterIso == null ||
                    dayFmt.format(Date(n.updatedAt.takeIf { it > 0 } ?: n.createdAt)) == filterIso ||
                    n.tag.contains(filterIso)
                matchesQ && matchesDay
            }
            if (notes.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = when {
                        filterIso != null -> "$filterIso 暂无随记（点击「全部日期」查看所有）"
                        q.isEmpty() -> "还没有随记，在上方记下第一条吧"
                        else -> "未找到包含「$searchQuery」的随记"
                    }
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(palette.textSecondary)
                    setPadding(0, dpPx(28), 0, dpPx(28))
                })
            } else {
            for (n in notes) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpPx(13), dpPx(11), dpPx(13), dpPx(10))
                    background = MiuiWidgets.roundedBg(
                        palette.cardBg,
                        dpPx(14).toFloat(),
                        if (n.pinned) palette.primary else palette.divider,
                        dpPx(1)
                    )
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dpPx(8)
                    }
                }
                val topLine = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val badgeText = buildString {
                    if (n.pinned) append("置顶 · ")
                    if (n.tag.isNotBlank()) append("#${n.tag} · ")
                    append(timeFmt.format(Date(n.updatedAt.takeIf { it > 0 } ?: n.createdAt)))
                }
                topLine.addView(TextView(activity).apply {
                    text = badgeText
                    textSize = 11f
                    setTextColor(if (n.pinned) palette.primary else palette.textSecondary)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                fun smallAction(label: String, color: Int, onClick: () -> Unit): TextView = TextView(activity).apply {
                    text = label
                    textSize = 11.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(color)
                    setPadding(dpPx(7), dpPx(2), dpPx(7), dpPx(2))
                    setOnClickListener { onClick() }
                }
                topLine.addView(smallAction(if (n.pinned) "取消置顶" else "置顶", palette.primary) {
                    PersonalDataStore.toggleNotePin(activity, n.id)
                    onChanged()
                    renderList()
                })
                topLine.addView(smallAction("复制", palette.textSecondary) {
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("DX 随记", n.content))
                    Toast.makeText(activity, "已复制随记内容", Toast.LENGTH_SHORT).show()
                })
                topLine.addView(smallAction("删除", 0xFFD94A4A.toInt()) {
                    PersonalDataStore.deleteNote(activity, n.id)
                    if (editingId == n.id) {
                        editingId = null
                        saveBtn.text = "记录"
                    }
                    onChanged()
                    renderList()
                })
                card.addView(topLine)
                card.addView(TextView(activity).apply {
                    text = n.content
                    textSize = 14f
                    setTextColor(palette.textPrimary)
                    setLineSpacing(dp * 2f, 1f)
                    setPadding(0, dpPx(6), 0, 0)
                    setOnClickListener {
                        editingId = n.id
                        editingPinned = n.pinned
                        contentEt.setText(n.content)
                        tagEt.setText(n.tag)
                        saveBtn.text = "更新"
                        contentEt.requestFocus()
                    }
                })
                listBox.addView(card)
            }
            }
        }

        saveBtn.setOnClickListener {
            val txt = contentEt.text?.toString()?.trim().orEmpty()
            if (txt.isEmpty()) {
                Toast.makeText(activity, "请输入随记内容", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            PersonalDataStore.addOrUpdateNote(
                context = activity,
                content = txt,
                tag = tagEt.text?.toString()?.removePrefix("#").orEmpty(),
                editId = editingId,
                pinned = editingPinned
            )
            editingId = null
            editingPinned = false
            contentEt.setText("")
            tagEt.setText("")
            saveBtn.text = "记录"
            onChanged()
            renderList()
        }

        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                renderList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        renderList()
        safeShowDialog(activity, dialog)
    }

    fun showAnniversaryDialog(activity: Activity, onChanged: () -> Unit) {
        val palette = resolvePalette(activity)
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val (dialog, root) = createSheetDialog(activity)
        val maxScrollH = (activity.resources.displayMetrics.heightPixels * 0.44f).toInt()

        var editId: String? = null
        var isLunar = false
        var repeatYearly = false
        var pinned = false
        var selectedSolarEpochDay = ChineseLunarCalendar.todayEpochDay()
        var selectedLunarMonth = 8
        var selectedLunarDay = 15

        root.addView(buildSheetHeader(activity, "纪念日 · 倒数日", "日历表一点即选 · 支持公历与农历生日", palette, dpPx) {
            dialog.dismiss()
        })

        val formCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
            setPadding(dpPx(12), dpPx(12), dpPx(12), dpPx(12))
        }
        val titleEt = makeEditInput(activity, "名称（如：考研倒数 / 妈妈生日 / 相识）", "", palette, dpPx)
        formCard.addView(titleEt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val dateSummaryRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(12), dpPx(9), dpPx(12), dpPx(9))
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(8)
            }
        }
        val dateSummaryLabel = TextView(activity).apply {
            textSize = 13.2f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val dateToggleHint = TextView(activity).apply {
            text = "收起日历 ▴"
            textSize = 11.5f
            setTextColor(palette.primary)
        }
        dateSummaryRow.addView(dateSummaryLabel)
        dateSummaryRow.addView(dateToggleHint)
        formCard.addView(dateSummaryRow)

        fun updateDateSummaryText() {
            dateSummaryLabel.text = if (isLunar) {
                "农历 ${ChineseLunarCalendar.formatLunarLabel(selectedLunarMonth, selectedLunarDay)}（每年循环）"
            } else {
                val iso = PersonalDataStore.formatEpochDayIso(selectedSolarEpochDay)
                val diff = selectedSolarEpochDay - ChineseLunarCalendar.todayEpochDay()
                val rel = when {
                    diff == 0L -> "今天"
                    diff > 0L -> "还有 ${diff} 天"
                    else -> "已过 ${-diff} 天"
                }
                "公历 $iso · $rel"
            }
        }

        var calVisible = true
        val calPicker = DotLineCalendarPickerView(activity, palette, selectedSolarEpochDay, showRangeFromToday = false) { pickedEd ->
            selectedSolarEpochDay = pickedEd
            updateDateSummaryText()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(8)
            }
        }
        formCard.addView(calPicker)

        val lunarPickerBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dpPx(10), dpPx(8), dpPx(10), dpPx(8))
            background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(14).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(8)
            }
        }
        fun renderLunarPickers() {
            lunarPickerBox.removeAllViews()
            lunarPickerBox.addView(TextView(activity).apply {
                text = "选择农历月份"
                textSize = 11f
                setTextColor(palette.textSecondary)
                setPadding(dpPx(2), 0, 0, dpPx(5))
            })
            val mNames = arrayOf("正", "二", "三", "四", "五", "六", "七", "八", "九", "十", "冬", "腊")
            for (r in 0..1) {
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0..5) {
                    val m = r * 6 + c + 1
                    val sel = m == selectedLunarMonth
                    row.addView(TextView(activity).apply {
                        text = "${mNames[m - 1]}月"
                        textSize = 11.5f
                        gravity = Gravity.CENTER
                        setTypeface(if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                        setTextColor(if (sel) palette.onPrimary else palette.textPrimary)
                        setPadding(0, dpPx(6), 0, dpPx(6))
                        background = MiuiWidgets.rippleRoundedBg(
                            if (sel) palette.primary else palette.secondaryBtnBg,
                            palette.ripple,
                            dpPx(9).toFloat()
                        )
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            setMargins(dpPx(2), dpPx(2), dpPx(2), dpPx(2))
                        }
                        setOnClickListener {
                            selectedLunarMonth = m
                            updateDateSummaryText()
                            renderLunarPickers()
                        }
                    })
                }
                lunarPickerBox.addView(row)
            }
            lunarPickerBox.addView(TextView(activity).apply {
                text = "选择农历日期（初一 ~ 三十）"
                textSize = 11f
                setTextColor(palette.textSecondary)
                setPadding(dpPx(2), dpPx(7), 0, dpPx(5))
            })
            for (r in 0..4) {
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0..5) {
                    val d = r * 6 + c + 1
                    val sel = d == selectedLunarDay
                    row.addView(TextView(activity).apply {
                        text = d.toString()
                        textSize = 11.5f
                        gravity = Gravity.CENTER
                        setTypeface(if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                        setTextColor(if (sel) palette.onPrimary else palette.textPrimary)
                        setPadding(0, dpPx(5), 0, dpPx(5))
                        background = MiuiWidgets.rippleRoundedBg(
                            if (sel) palette.primary else palette.secondaryBtnBg,
                            palette.ripple,
                            dpPx(9).toFloat()
                        )
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            setMargins(dpPx(2), dpPx(2), dpPx(2), dpPx(2))
                        }
                        setOnClickListener {
                            selectedLunarDay = d
                            updateDateSummaryText()
                            renderLunarPickers()
                        }
                    })
                }
                lunarPickerBox.addView(row)
            }
        }
        formCard.addView(lunarPickerBox)

        fun syncCalendarVisibility() {
            calPicker.visibility = if (calVisible && !isLunar) View.VISIBLE else View.GONE
            lunarPickerBox.visibility = if (calVisible && isLunar) View.VISIBLE else View.GONE
            dateToggleHint.text = if (calVisible) "收起日历 ▴" else "展开日历 ▾"
        }

        dateSummaryRow.setOnClickListener {
            calVisible = !calVisible
            if (isLunar) renderLunarPickers()
            syncCalendarVisibility()
        }
        updateDateSummaryText()
        syncCalendarVisibility()

        val optionsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpPx(8), 0, 0)
        }
        formCard.addView(optionsRow)

        val saveBtn = TextView(activity).apply {
            text = "添加纪念日"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.onPrimary)
            setPadding(dpPx(14), dpPx(11), dpPx(14), dpPx(11))
            background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(999).toFloat())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(10)
            }
        }
        formCard.addView(saveBtn)
        root.addView(formCard)

        fun renderOptionChips() {
            optionsRow.removeAllViews()
            optionsRow.addView(MiuiWidgets.makeChip(activity, if (isLunar) "农历" else "公历", selected = isLunar, palette = palette, dpPx = dpPx, solidPrimary = isLunar) {
                isLunar = !isLunar
                if (isLunar) {
                    repeatYearly = true
                    renderLunarPickers()
                }
                updateDateSummaryText()
                syncCalendarVisibility()
                renderOptionChips()
            })
            optionsRow.addView(MiuiWidgets.makeChip(activity, "每年", selected = repeatYearly, palette = palette, dpPx = dpPx, solidPrimary = repeatYearly) {
                if (!isLunar) {
                    repeatYearly = !repeatYearly
                    renderOptionChips()
                }
            })
            optionsRow.addView(MiuiWidgets.makeChip(activity, "置顶", selected = pinned, palette = palette, dpPx = dpPx, solidPrimary = pinned) {
                pinned = !pinned
                renderOptionChips()
            })
        }
        renderOptionChips()

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxScrollH).apply {
                topMargin = dpPx(10)
            }
            addView(listBox)
        }
        root.addView(scroll)

        fun renderList() {
            listBox.removeAllViews()
            val today = ChineseLunarCalendar.todayEpochDay()
            val items = PersonalDataStore.load(activity).anniversaries
                .sortedWith(compareByDescending<PersonalDataStore.AnniversaryItem> { it.pinned }.thenBy {
                    val d = PersonalDataStore.computeAnniversaryDisplay(it, today)
                    if (d.isCountdown) d.daysAbs else 100000 + d.daysAbs
                })
            if (items.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = "暂无纪念日，可在上方添加重要日期或农历生日"
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(palette.textSecondary)
                    setPadding(0, dpPx(24), 0, dpPx(24))
                })
                return
            }
            for (item in items) {
                val disp = PersonalDataStore.computeAnniversaryDisplay(item, today)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dpPx(14), dpPx(11), dpPx(12), dpPx(11))
                    background = MiuiWidgets.roundedBg(
                        palette.cardBg,
                        dpPx(14).toFloat(),
                        if (item.pinned || disp.isToday) palette.primary else palette.divider,
                        dpPx(1)
                    )
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dpPx(8)
                    }
                    setOnClickListener {
                        editId = item.id
                        isLunar = item.isLunar
                        repeatYearly = item.repeatYearly
                        pinned = item.pinned
                        titleEt.setText(item.title)
                        if (item.isLunar) {
                            selectedLunarMonth = item.lunarMonth
                            selectedLunarDay = item.lunarDay
                            renderLunarPickers()
                        } else {
                            PersonalDataStore.parseIsoDateToEpochDay(item.targetDateIso)?.let {
                                selectedSolarEpochDay = it
                                calPicker.selectEpochDay(it)
                            }
                        }
                        updateDateSummaryText()
                        syncCalendarVisibility()
                        saveBtn.text = "保存修改"
                        renderOptionChips()
                    }
                }
                val leftCol = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                leftCol.addView(TextView(activity).apply {
                    text = (if (item.pinned) "★ " else "") + item.title
                    textSize = 14.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(palette.textPrimary)
                })
                leftCol.addView(TextView(activity).apply {
                    text = disp.dateSubLabel
                    textSize = 11.5f
                    setTextColor(palette.textSecondary)
                    setPadding(0, dpPx(2), 0, 0)
                })
                val countBox = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                    setPadding(dpPx(8), 0, dpPx(10), 0)
                }
                countBox.addView(TextView(activity).apply {
                    text = if (disp.isToday) "今天" else "${disp.daysAbs} 天"
                    textSize = 16.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(if (disp.isCountdown) palette.primary else palette.textPrimary)
                })
                countBox.addView(TextView(activity).apply {
                    text = disp.prefixLabel
                    textSize = 10.5f
                    setTextColor(palette.textSecondary)
                })
                val delBtn = TextView(activity).apply {
                    text = "删"
                    textSize = 12f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(0xFFD94A4A.toInt())
                    setPadding(dpPx(8), dpPx(6), dpPx(8), dpPx(6))
                    setOnClickListener {
                        PersonalDataStore.deleteAnniversary(activity, item.id)
                        onChanged()
                        renderList()
                    }
                }
                row.addView(leftCol)
                row.addView(countBox)
                row.addView(delBtn)
                listBox.addView(row)
            }
        }

        saveBtn.setOnClickListener {
            val title = titleEt.text?.toString()?.trim().orEmpty()
            if (title.isEmpty()) {
                Toast.makeText(activity, "请输入纪念日名称", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val item = if (isLunar) {
                PersonalDataStore.AnniversaryItem(
                    id = editId ?: PersonalDataStore.newId(),
                    title = title,
                    targetDateIso = "",
                    isLunar = true,
                    lunarMonth = selectedLunarMonth,
                    lunarDay = selectedLunarDay,
                    repeatYearly = true,
                    pinned = pinned
                )
            } else {
                PersonalDataStore.AnniversaryItem(
                    id = editId ?: PersonalDataStore.newId(),
                    title = title,
                    targetDateIso = PersonalDataStore.formatEpochDayIso(selectedSolarEpochDay),
                    isLunar = false,
                    repeatYearly = repeatYearly,
                    pinned = pinned
                )
            }
            PersonalDataStore.addOrUpdateAnniversary(activity, item)
            editId = null
            titleEt.setText("")
            saveBtn.text = "添加纪念日"
            onChanged()
            renderList()
        }

        renderList()
        safeShowDialog(activity, dialog)
    }

    fun showTimetableDialog(
        activity: Activity,
        onImportClick: ((() -> Unit) -> Unit),
        onChanged: () -> Unit
    ) {
        val palette = resolvePalette(activity)
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val (dialog, root) = createSheetDialog(activity)

        val snapInit = PersonalDataStore.load(activity)
        val todayEd = ChineseLunarCalendar.todayEpochDay()
        val realWeek = PersonalDataStore.computeSemesterWeek(snapInit.timetableMeta, todayEd)
        val todayDow = PersonalDataStore.dayOfWeekMon1Sun7(todayEd)
        var viewingWeek = realWeek

        val headerTitleTv = TextView(activity).apply {
            textSize = 17f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
        }
        val headerSubTv = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(palette.textSecondary)
        }

        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dpPx(8))
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(headerTitleTv)
            addView(headerSubTv)
        }
        val prevBtn = TextView(activity).apply {
            text = "‹"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            background = MiuiWidgets.rippleRoundedBg(palette.secondaryBtnBg, palette.ripple, dpPx(12).toFloat())
            layoutParams = LinearLayout.LayoutParams(dpPx(32), dpPx(32)).apply { marginEnd = dpPx(6) }
        }
        val nextBtn = TextView(activity).apply {
            text = "›"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            background = MiuiWidgets.rippleRoundedBg(palette.secondaryBtnBg, palette.ripple, dpPx(12).toFloat())
            layoutParams = LinearLayout.LayoutParams(dpPx(32), dpPx(32)).apply { marginEnd = dpPx(8) }
        }
        val closeBtn = TextView(activity).apply {
            text = "×"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            background = MiuiWidgets.rippleRoundedBg(palette.secondaryBtnBg, palette.ripple, dpPx(15).toFloat())
            layoutParams = LinearLayout.LayoutParams(dpPx(32), dpPx(32))
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(titleCol)
        topBar.addView(prevBtn)
        topBar.addView(nextBtn)
        topBar.addView(closeBtn)
        root.addView(topBar)

        val actionBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dpPx(8))
        }
        root.addView(actionBar)

        val gridView = TimetableGridView(activity, palette)
        val gridScroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            val gridH = (activity.resources.displayMetrics.heightPixels * 0.58f).toInt()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, gridH)
            background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(14).toFloat(), palette.divider, dpPx(1))
            addView(gridView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(gridScroll)

        fun refreshGrid() {
            val snap = PersonalDataStore.load(activity)
            val maxW = snap.timetableMeta.totalWeeks.coerceAtLeast(1)
            viewingWeek = viewingWeek.coerceIn(1, maxW)
            val curReal = PersonalDataStore.computeSemesterWeek(snap.timetableMeta, todayEd)
            headerTitleTv.text = "第 $viewingWeek 周" + if (viewingWeek == curReal) "（本周）" else ""
            headerSubTv.text = "${snap.timetableMeta.semesterName} · 点击格子加课，点击课程编辑"
            gridView.bind(
                courses = snap.courses.filter { PersonalDataStore.isCourseActiveInWeek(it, viewingWeek) },
                nodeCount = snap.timetableMeta.nodeTimes.size.coerceIn(10, 14),
                highlightDow = if (viewingWeek == curReal) todayDow else -1
            )
        }

        gridView.onCourseTap = { course ->
            showCourseEditorDialog(activity, existing = course, defaultDow = course.dayOfWeek, defaultNode = course.startNode) {
                onChanged()
                refreshGrid()
            }
        }
        gridView.onEmptyCellTap = { dow, node ->
            showCourseEditorDialog(activity, existing = null, defaultDow = dow, defaultNode = node) {
                onChanged()
                refreshGrid()
            }
        }

        prevBtn.setOnClickListener { viewingWeek = (viewingWeek - 1).coerceAtLeast(1); refreshGrid() }
        nextBtn.setOnClickListener {
            val maxW = PersonalDataStore.load(activity).timetableMeta.totalWeeks
            viewingWeek = (viewingWeek + 1).coerceAtMost(maxW)
            refreshGrid()
        }

        actionBar.addView(MiuiWidgets.makeChip(activity, "+ 加课", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true) {
            showCourseEditorDialog(activity, existing = null, defaultDow = todayDow, defaultNode = 1) {
                onChanged()
                refreshGrid()
            }
        })
        actionBar.addView(MiuiWidgets.makeChip(activity, "教务导入", selected = false, palette = palette, dpPx = dpPx) {
            DxInAppEduImporter.launchEduImport(activity) {
                onChanged()
                refreshGrid()
            }
        })
        actionBar.addView(MiuiWidgets.makeChip(activity, "文件导入", selected = false, palette = palette, dpPx = dpPx) {
            onImportClick {
                onChanged()
                refreshGrid()
            }
        })
        actionBar.addView(MiuiWidgets.makeChip(activity, "开学日期", selected = false, palette = palette, dpPx = dpPx) {
            showSemesterMetaDialog(activity) {
                onChanged()
                refreshGrid()
            }
        })

        refreshGrid()
        safeShowDialog(activity, dialog)
    }

    private fun showCourseEditorDialog(
        activity: Activity,
        existing: PersonalDataStore.CourseItem?,
        defaultDow: Int,
        defaultNode: Int,
        onSaved: () -> Unit
    ) {
        val palette = resolvePalette(activity)
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val (dialog, root) = createSheetDialog(activity)

        root.addView(buildSheetHeader(activity, if (existing != null) "编辑课程" else "添加课程", "自定义周次、节次与单双周", palette, dpPx) {
            dialog.dismiss()
        })

        val nameEt = makeEditInput(activity, "课程名称（如 高等数学）", existing?.name.orEmpty(), palette, dpPx)
        val roomEt = makeEditInput(activity, "教室（如 教A-302）", existing?.room.orEmpty(), palette, dpPx)
        val teacherEt = makeEditInput(activity, "教师（可选）", existing?.teacher.orEmpty(), palette, dpPx)
        val dowEt = makeEditInput(activity, "星期 (1-7)", (existing?.dayOfWeek ?: defaultDow).toString(), palette, dpPx, inputType = InputType.TYPE_CLASS_NUMBER)
        val startNodeEt = makeEditInput(activity, "开始节 (1-12)", (existing?.startNode ?: defaultNode).toString(), palette, dpPx, inputType = InputType.TYPE_CLASS_NUMBER)
        val stepEt = makeEditInput(activity, "连上节数 (如 2)", (existing?.step ?: 2).toString(), palette, dpPx, inputType = InputType.TYPE_CLASS_NUMBER)
        val startW = makeEditInput(activity, "起始周", (existing?.startWeek ?: 1).toString(), palette, dpPx, inputType = InputType.TYPE_CLASS_NUMBER)
        val endW = makeEditInput(activity, "结束周", (existing?.endWeek ?: 16).toString(), palette, dpPx, inputType = InputType.TYPE_CLASS_NUMBER)

        var weekType = existing?.weekType ?: 0

        fun addField(v: View) {
            root.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(8)
            })
        }
        addField(nameEt)
        addField(roomEt)
        addField(teacherEt)

        fun addRow(a: View, b: View, c: View? = null) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dpPx(8)
                }
            }
            row.addView(a, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dpPx(6) })
            row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (c != null) marginEnd = dpPx(6) })
            if (c != null) row.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            root.addView(row)
        }
        addRow(dowEt, startNodeEt, stepEt)
        addRow(startW, endW)

        val wtRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dpPx(10))
        }
        root.addView(wtRow)
        fun renderWt() {
            wtRow.removeAllViews()
            for ((wt, lbl) in listOf(0 to "每周", 1 to "单周", 2 to "双周")) {
                wtRow.addView(MiuiWidgets.makeChip(activity, lbl, selected = weekType == wt, palette = palette, dpPx = dpPx, solidPrimary = weekType == wt) {
                    weekType = wt
                    renderWt()
                })
            }
        }
        renderWt()

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        if (existing != null) {
            btnRow.addView(TextView(activity).apply {
                text = "删除"
                textSize = 13.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setTextColor(0xFFD94A4A.toInt())
                setPadding(dpPx(14), dpPx(11), dpPx(14), dpPx(11))
                background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(999).toFloat(), palette.divider, dpPx(1))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dpPx(8) }
                setOnClickListener {
                    PersonalDataStore.deleteCourse(activity, existing.id)
                    dialog.dismiss()
                    onSaved()
                }
            })
        }
        btnRow.addView(TextView(activity).apply {
            text = "保存课程"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.onPrimary)
            setPadding(dpPx(14), dpPx(11), dpPx(14), dpPx(11))
            background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(999).toFloat())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f)
            setOnClickListener {
                val n = nameEt.text?.toString()?.trim().orEmpty()
                if (n.isEmpty()) {
                    Toast.makeText(activity, "请输入课程名称", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val dow = (dowEt.text?.toString()?.toIntOrNull() ?: defaultDow).coerceIn(1, 7)
                val sn = (startNodeEt.text?.toString()?.toIntOrNull() ?: defaultNode).coerceIn(1, 14)
                val st = (stepEt.text?.toString()?.toIntOrNull() ?: 2).coerceIn(1, 6)
                val sw = (startW.text?.toString()?.toIntOrNull() ?: 1).coerceIn(1, 30)
                val ew = (endW.text?.toString()?.toIntOrNull() ?: 16).coerceIn(sw, 30)
                PersonalDataStore.addOrUpdateCourse(
                    activity,
                    PersonalDataStore.CourseItem(
                        id = existing?.id ?: PersonalDataStore.newId(),
                        name = n,
                        room = roomEt.text?.toString()?.trim().orEmpty(),
                        teacher = teacherEt.text?.toString()?.trim().orEmpty(),
                        dayOfWeek = dow,
                        startNode = sn,
                        step = st,
                        startWeek = sw,
                        endWeek = ew,
                        weekType = weekType,
                        accentIndex = existing?.accentIndex ?: (kotlin.math.abs(n.hashCode()) % 6)
                    )
                )
                dialog.dismiss()
                onSaved()
            }
        })
        root.addView(btnRow)
        safeShowDialog(activity, dialog)
    }

    private fun showSemesterMetaDialog(activity: Activity, onSaved: () -> Unit) {
        val palette = resolvePalette(activity)
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val (dialog, root) = createSheetDialog(activity)
        val meta = PersonalDataStore.load(activity).timetableMeta

        root.addView(buildSheetHeader(activity, "学期与开学日期", "设置第一周周一日期以自动推算当前周次", palette, dpPx) {
            dialog.dismiss()
        })

        val nameEt = makeEditInput(activity, "学期名称", meta.semesterName, palette, dpPx)
        val weeksEt = makeEditInput(activity, "总周数 (如 20)", meta.totalWeeks.toString(), palette, dpPx, inputType = InputType.TYPE_CLASS_NUMBER)

        var selectedStartEd = PersonalDataStore.parseIsoDateToEpochDay(meta.semesterStartIso) ?: ChineseLunarCalendar.todayEpochDay()
        val startDateBadge = TextView(activity).apply {
            text = "第一周周一：${PersonalDataStore.formatEpochDayIso(selectedStartEd)}"
            textSize = 13.2f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            setPadding(dpPx(12), dpPx(9), dpPx(12), dpPx(9))
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
        }

        for (v in listOf(nameEt, weeksEt, startDateBadge)) {
            root.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(8)
            })
        }

        root.addView(
            DotLineCalendarPickerView(activity, palette, selectedStartEd, showRangeFromToday = false) { pickedEd ->
                selectedStartEd = pickedEd
                startDateBadge.text = "第一周周一：${PersonalDataStore.formatEpochDayIso(pickedEd)}"
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(10)
            }
        )

        root.addView(TextView(activity).apply {
            text = "保存学期配置"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.onPrimary)
            setPadding(dpPx(14), dpPx(11), dpPx(14), dpPx(11))
            background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(999).toFloat())
            setOnClickListener {
                PersonalDataStore.updateTimetableMeta(
                    activity,
                    meta.copy(
                        semesterName = nameEt.text?.toString()?.trim().orEmpty().ifBlank { "本学期课表" },
                        semesterStartIso = PersonalDataStore.formatEpochDayIso(selectedStartEd),
                        totalWeeks = (weeksEt.text?.toString()?.toIntOrNull() ?: 20).coerceIn(1, 30)
                    )
                )
                dialog.dismiss()
                onSaved()
            }
        })
        safeShowDialog(activity, dialog)
    }

    fun showPickupCodeDialog(activity: Activity, onChanged: () -> Unit) {
        val palette = resolvePalette(activity)
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val (dialog, root) = createSheetDialog(activity)
        val maxScrollH = (activity.resources.displayMetrics.heightPixels * 0.48f).toInt()

        root.addView(buildSheetHeader(activity, "待取快递 · 取件码", "支持剪贴板识别、微信快递消息扫描与系统短信监听", palette, dpPx) {
            dialog.dismiss()
        })

        val quickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dpPx(8))
        }
        lateinit var renderList: () -> Unit

        quickRow.addView(MiuiWidgets.makeChip(activity, "粘贴剪贴板识别", selected = true, palette = palette, dpPx = dpPx, solidPrimary = true) {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
            val parsed = PickupCodeParser.parse(clipText)
            if (parsed != null) {
                PersonalDataStore.addOrMergePickupCode(activity, parsed.code, parsed.station, parsed.carrier, source = "clipboard", rawText = parsed.summary)
                Toast.makeText(activity, "已识别取件码：${parsed.code}（${parsed.station}）", Toast.LENGTH_SHORT).show()
                onChanged()
                renderList()
            } else {
                Toast.makeText(activity, "剪贴板中未检测到快递取件短信，可手动添加", Toast.LENGTH_SHORT).show()
            }
        })
        quickRow.addView(MiuiWidgets.makeChip(activity, "扫描微信消息", selected = false, palette = palette, dpPx = dpPx) {
            com.example.dx.feature.globalBg.WeChatRealDataProvider.scanRecentWeChatPickupCodesAsync(activity, force = true) { added ->
                Toast.makeText(activity, if (added > 0) "已从微信消息新增 $added 个取件码" else "近 3 天微信消息中无新取件码", Toast.LENGTH_SHORT).show()
                onChanged()
                renderList()
            }
        })
        quickRow.addView(MiuiWidgets.makeChip(activity, "模拟取件码", selected = false, palette = palette, dpPx = dpPx) {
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
            Toast.makeText(activity, "已模拟写入取件码：${pick.first}（${pick.second}）", Toast.LENGTH_SHORT).show()
            onChanged()
            renderList()
        })
        quickRow.addView(MiuiWidgets.makeChip(activity, "扫描短信", selected = false, palette = palette, dpPx = dpPx) {
            if (DxInAppEduImporter.isZygiskStandaloneRuntime(activity)) {
                Toast.makeText(activity, "Zygisk 独立模式：请在 WebUI「开关 → 取件码自动识别」开启自动扫描或点立即同步，亦可复制短信粘贴识别", Toast.LENGTH_LONG).show()
            } else {
                Thread({
                    val status = PersonalDataStore.queryLsposedPickupStatus(activity)
                    val (ok, added) = if (status.available && (status.smsGranted || status.notifConnected)) {
                        PersonalDataStore.triggerLsposedSmsScan(activity)
                    } else {
                        false to 0
                    }
                    activity.runOnUiThread {
                        when {
                            !status.available -> {
                                Toast.makeText(activity, "未连接 DX App，请打开 DX App 并在「功能」页授予短信/通知权限", Toast.LENGTH_LONG).show()
                            }
                            !status.smsGranted && !status.notifGranted -> {
                                val launch = activity.packageManager.getLaunchIntentForPackage("io.github.fllbyx.dxwechat")
                                if (launch != null) activity.startActivity(launch)
                                Toast.makeText(activity, "请在 DX App「功能」页开启短信读取权限与通知使用权", Toast.LENGTH_LONG).show()
                            }
                            ok && added > 0 -> {
                                Toast.makeText(activity, "已从系统短信/通知新增 $added 条取件码", Toast.LENGTH_LONG).show()
                                onChanged()
                                renderList()
                            }
                            else -> {
                                val hint = if (!status.smsGranted) "（提示：授予短信读取权限可捕获未弹通知的取件短信）" else ""
                                Toast.makeText(activity, "已完成扫描，暂未发现新取件码$hint", Toast.LENGTH_LONG).show()
                                onChanged()
                                renderList()
                            }
                        }
                    }
                }, "dx-pickup-scan-btn").start()
            }
        })
        val quickScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(8)
            }
            addView(quickRow)
        }
        root.addView(quickScroll)

        val formCard = MiuiWidgets.makeGroupCard(activity, palette, dpPx).apply {
            setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
        }
        val rowIn = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val codeEt = makeEditInput(activity, "取件码 (如 6-2-1048)", "", palette, dpPx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dpPx(6) }
        }
        val stationEt = makeEditInput(activity, "驿站/快递柜", "", palette, dpPx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        rowIn.addView(codeEt)
        rowIn.addView(stationEt)
        formCard.addView(rowIn)

        formCard.addView(TextView(activity).apply {
            text = "手动添加取件码"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.onPrimary)
            setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
            background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(999).toFloat())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(8)
            }
            setOnClickListener {
                val c = codeEt.text?.toString()?.trim().orEmpty()
                if (c.isEmpty()) {
                    Toast.makeText(activity, "请输入取件码", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                PersonalDataStore.addOrMergePickupCode(
                    activity,
                    code = c,
                    station = stationEt.text?.toString()?.trim().orEmpty().ifBlank { "快递驿站" },
                    carrier = "快递",
                    source = "manual"
                )
                codeEt.setText("")
                stationEt.setText("")
                onChanged()
                renderList()
            }
        })
        root.addView(formCard)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxScrollH).apply {
                topMargin = dpPx(10)
            }
            addView(listBox)
        }
        root.addView(scroll)

        val footBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dpPx(6), 0, 0)
        }
        footBar.addView(MiuiWidgets.makeChip(activity, "清空已取记录", selected = false, palette = palette, dpPx = dpPx) {
            PersonalDataStore.clearPickedUpCodes(activity)
            onChanged()
            renderList()
        })
        root.addView(footBar)

        renderList = {
            listBox.removeAllViews()
            val items = PersonalDataStore.load(activity, forceDiskCheck = true).pickups
            if (items.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = "暂无待取快递，复制取件短信点「粘贴剪贴板识别」或在 DX App 开启通知监听即可自动同步"
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setTextColor(palette.textSecondary)
                    setPadding(dpPx(8), dpPx(26), dpPx(8), dpPx(26))
                })
            } else {
                for (p in items) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dpPx(13), dpPx(10), dpPx(11), dpPx(10))
                        background = MiuiWidgets.roundedBg(
                            palette.cardBg,
                            dpPx(13).toFloat(),
                            if (p.pickedUp) palette.divider else palette.primary,
                            dpPx(1)
                        )
                        alpha = if (p.pickedUp) 0.55f else 1f
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dpPx(7)
                        }
                    }
                    val leftCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    leftCol.addView(TextView(activity).apply {
                        text = p.code
                        textSize = 17f
                        typeface = Typeface.MONOSPACE
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(if (p.pickedUp) palette.textSecondary else palette.primary)
                        if (p.pickedUp) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                    })
                    leftCol.addView(TextView(activity).apply {
                        text = "${p.station} · ${p.carrier}"
                        textSize = 11.5f
                        setTextColor(palette.textSecondary)
                        setPadding(0, dpPx(2), 0, 0)
                    })
                    row.addView(leftCol)
                    row.addView(MiuiWidgets.makeChip(
                        activity,
                        if (p.pickedUp) "恢复" else "已取 ✓",
                        selected = !p.pickedUp,
                        palette = palette,
                        dpPx = dpPx,
                        solidPrimary = !p.pickedUp
                    ) {
                        PersonalDataStore.togglePickupPicked(activity, p.id)
                        onChanged()
                        renderList()
                    })
                    row.addView(TextView(activity).apply {
                        text = "删"
                        textSize = 12f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(0xFFD94A4A.toInt())
                        setPadding(dpPx(8), dpPx(6), dpPx(4), dpPx(6))
                        setOnClickListener {
                            PersonalDataStore.deletePickupCode(activity, p.id)
                            onChanged()
                            renderList()
                        }
                    })
                    listBox.addView(row)
                }
            }
        }
        renderList()
        safeShowDialog(activity, dialog)
    }

    private class TimetableGridView(
        context: Context,
        private val palette: MiuiPalette
    ) : View(context) {
        private val dp = resources.displayMetrics.density
        private var courses: List<PersonalDataStore.CourseItem> = emptyList()
        private var nodeCount: Int = 12
        private var highlightDow: Int = -1
        private val blockRects = ArrayList<Pair<RectF, PersonalDataStore.CourseItem>>()

        var onCourseTap: ((PersonalDataStore.CourseItem) -> Unit)? = null
        var onEmptyCellTap: ((Int, Int) -> Unit)? = null

        private val headerH = 34f * dp
        private val timeColW = 26f * dp
        private val rowH = 48f * dp

        private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.8f * dp
            color = palette.divider
            pathEffect = DashPathEffect(floatArrayOf(3f * dp, 3f * dp), 0f)
        }
        private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 11.5f * dp
            typeface = Typeface.DEFAULT_BOLD
            color = palette.textPrimary
        }
        private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 10f * dp
            color = palette.textSecondary
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.0f * dp
        }
        private val courseTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9.8f * dp
            typeface = Typeface.DEFAULT_BOLD
            color = palette.textPrimary
        }
        private val courseRoomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 8.6f * dp
            color = palette.textSecondary
        }

        private val accentTints = intArrayOf(
            0xFF2B6CB0.toInt(),
            0xFF2F855A.toInt(),
            0xFFB7791F.toInt(),
            0xFF9B2C2C.toInt(),
            0xFF6B46C1.toInt(),
            0xFF2C7A7B.toInt()
        )

        fun bind(courses: List<PersonalDataStore.CourseItem>, nodeCount: Int, highlightDow: Int) {
            this.courses = courses
            this.nodeCount = nodeCount.coerceIn(8, 14)
            this.highlightDow = highlightDow
            requestLayout()
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = (headerH + nodeCount * rowH + 8f * dp).toInt()
            setMeasuredDimension(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            if (w <= timeColW) return
            val colW = (w - timeColW) / 7f

            val labels = arrayOf("一", "二", "三", "四", "五", "六", "日")
            for (d in 0 until 7) {
                val cx = timeColW + colW * d + colW / 2f
                val isToday = (d + 1) == highlightDow
                if (isToday) {
                    fillPaint.color = palette.primary
                    canvas.drawRoundRect(
                        RectF(cx - 12f * dp, 6f * dp, cx + 12f * dp, headerH - 6f * dp),
                        8f * dp, 8f * dp, fillPaint
                    )
                    headerPaint.color = palette.onPrimary
                } else {
                    headerPaint.color = palette.textPrimary
                }
                canvas.drawText(labels[d], cx, headerH * 0.65f, headerPaint)
            }

            for (r in 0..nodeCount) {
                val y = headerH + r * rowH
                canvas.drawLine(0f, y, w, y, dashPaint)
                if (r < nodeCount) {
                    canvas.drawText("${r + 1}", timeColW / 2f, y + rowH * 0.58f, nodePaint)
                }
            }
            for (d in 0..7) {
                val x = timeColW + d * colW
                canvas.drawLine(x, headerH, x, headerH + nodeCount * rowH, dashPaint)
            }

            blockRects.clear()
            val inset = 2.5f * dp
            val corner = 7f * dp
            for (c in courses) {
                val dIdx = (c.dayOfWeek - 1).coerceIn(0, 6)
                val nStart = (c.startNode - 1).coerceIn(0, nodeCount - 1)
                val span = c.step.coerceIn(1, nodeCount - nStart)
                val rect = RectF(
                    timeColW + dIdx * colW + inset,
                    headerH + nStart * rowH + inset,
                    timeColW + (dIdx + 1) * colW - inset,
                    headerH + (nStart + span) * rowH - inset
                )
                blockRects.add(rect to c)

                val accent = accentTints[kotlin.math.abs(c.accentIndex) % accentTints.size]
                fillPaint.color = (accent and 0x00FFFFFF) or 0x1C000000
                strokePaint.color = (accent and 0x00FFFFFF) or 0x88000000.toInt()
                canvas.drawRoundRect(rect, corner, corner, fillPaint)
                canvas.drawRoundRect(rect, corner, corner, strokePaint)

                val padX = 4f * dp
                val availW = (rect.width() - padX * 2).coerceAtLeast(10f)
                var textY = rect.top + 13f * dp
                val lines = wrapText(c.name, courseTitlePaint, availW, maxLines = if (span >= 2) 3 else 2)
                for (ln in lines) {
                    if (textY > rect.bottom - 4f * dp) break
                    canvas.drawText(ln, rect.left + padX, textY, courseTitlePaint)
                    textY += 11.5f * dp
                }
                if (c.room.isNotBlank() && textY + 2f * dp < rect.bottom) {
                    val roomTxt = "@${c.room}"
                    val trimmed = wrapText(roomTxt, courseRoomPaint, availW, maxLines = 1).firstOrNull().orEmpty()
                    canvas.drawText(trimmed, rect.left + padX, textY + 1f * dp, courseRoomPaint)
                }
            }
        }

        private fun wrapText(text: String, paint: Paint, maxW: Float, maxLines: Int): List<String> {
            val out = ArrayList<String>(maxLines)
            var idx = 0
            while (idx < text.length && out.size < maxLines) {
                val count = paint.breakText(text, idx, text.length, true, maxW, null).coerceAtLeast(1)
                var part = text.substring(idx, idx + count)
                idx += count
                if (out.size == maxLines - 1 && idx < text.length && part.length >= 2) {
                    part = part.dropLast(1) + "…"
                }
                out.add(part)
            }
            return out
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                val x = event.x
                val y = event.y
                for ((rect, course) in blockRects) {
                    if (rect.contains(x, y)) {
                        onCourseTap?.invoke(course)
                        return true
                    }
                }
                if (x >= timeColW && y >= headerH) {
                    val colW = (width - timeColW) / 7f
                    val dow = (((x - timeColW) / colW).toInt() + 1).coerceIn(1, 7)
                    val node = (((y - headerH) / rowH).toInt() + 1).coerceIn(1, nodeCount)
                    onEmptyCellTap?.invoke(dow, node)
                    return true
                }
            }
            return true
        }
    }
}
