package com.example.dx.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.feature.personal.ChineseLunarCalendar
import com.example.dx.feature.personal.PersonalDataStore
import com.example.dx.ui.panel.MiuiPalette
import com.example.dx.ui.panel.MiuiWidgets
import kotlin.math.ceil

class DotLineCalendarPickerView(
    context: Context,
    private val palette: MiuiPalette,
    initialEpochDay: Long = ChineseLunarCalendar.todayEpochDay(),
    private val showRangeFromToday: Boolean = false,
    private val onDateSelected: (Long) -> Unit
) : LinearLayout(context) {

    private val dp = resources.displayMetrics.density
    private fun dpPx(v: Int): Int = (v * dp + 0.5f).toInt()

    private val todayEpochDay = ChineseLunarCalendar.todayEpochDay()
    private var selectedEpochDay = initialEpochDay
    private var viewYear: Int
    private var viewMonth: Int

    private val monthTitleTv: TextView
    private val gridView: MonthGridCanvas

    init {
        val (y, m, _) = ChineseLunarCalendar.epochDayToSolar(initialEpochDay)
        viewYear = y
        viewMonth = m

        orientation = VERTICAL
        setPadding(dpPx(14), dpPx(12), dpPx(14), dpPx(12))
        background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(18).toFloat(), palette.divider, dpPx(1))

        val navRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(2), 0, dpPx(2), dpPx(8))
        }

        monthTitleTv = TextView(context).apply {
            textSize = 15f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(palette.textPrimary)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {

                selectEpochDay(todayEpochDay)
                onDateSelected(todayEpochDay)
            }
        }

        fun navPill(sym: String, onClick: () -> Unit, onLongClick: (() -> Unit)? = null): TextView = TextView(context).apply {
            text = sym
            textSize = 15.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.primary)
            background = MiuiWidgets.rippleRoundedBg(palette.secondaryBtnBg, palette.ripple, dpPx(10).toFloat())
            layoutParams = LayoutParams(dpPx(32), dpPx(30))
            setOnClickListener { onClick() }
            if (onLongClick != null) {
                setOnLongClickListener {
                    onLongClick()
                    true
                }
            }
        }

        navRow.addView(monthTitleTv)
        navRow.addView(navPill("‹", onClick = { shiftMonth(-1) }, onLongClick = { shiftYear(-1) }))
        navRow.addView(View(context).apply { layoutParams = LayoutParams(dpPx(6), 1) })
        navRow.addView(navPill("›", onClick = { shiftMonth(1) }, onLongClick = { shiftYear(1) }))
        addView(navRow)

        gridView = MonthGridCanvas(context)
        addView(gridView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        refreshHeader()
    }

    fun getSelectedEpochDay(): Long = selectedEpochDay

    fun selectEpochDay(epochDay: Long) {
        selectedEpochDay = epochDay
        val (y, m, _) = ChineseLunarCalendar.epochDayToSolar(epochDay)
        viewYear = y
        viewMonth = m
        refreshHeader()
        gridView.requestLayout()
        gridView.invalidate()
    }

    private fun shiftMonth(delta: Int) {
        val monthIndex = (viewYear * 12 + viewMonth - 1 + delta)
            .coerceIn(1900 * 12, 2100 * 12 + 11)
        viewYear = monthIndex / 12
        viewMonth = monthIndex % 12 + 1
        refreshHeader()
        gridView.requestLayout()
        gridView.invalidate()
    }

    private fun shiftYear(delta: Int) {
        viewYear = (viewYear + delta).coerceIn(1900, 2100)
        refreshHeader()
        gridView.requestLayout()
        gridView.invalidate()
    }

    private fun refreshHeader() {
        monthTitleTv.text = "${viewYear} 年 ${viewMonth} 月"
    }

    private fun daysInMonth(y: Int, m: Int): Int = when (m) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if ((y % 4 == 0 && y % 100 != 0) || y % 400 == 0) 29 else 28
        else -> 30
    }

    private inner class MonthGridCanvas(context: Context) : View(context) {
        private val headerH = 26f * dp
        private val rowH = 38f * dp
        private val cellRect = RectF()
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var tapCandidate = false
        private var downX = 0f
        private var downY = 0f

        private val wkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 11.2f * dp
            color = palette.textSecondary
        }
        private val dayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 13.5f * dp
            typeface = Typeface.DEFAULT
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rangeRibbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ((palette.primary) and 0x00FFFFFF) or 0x1E000000
        }
        private val todayRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f * dp
            color = palette.primary
        }

        private fun rowCountForCurrentMonth(): Int {
            val firstEd = ChineseLunarCalendar.solarToEpochDay(viewYear, viewMonth, 1)
            val startOffset = PersonalDataStore.dayOfWeekMon1Sun7(firstEd) - 1
            val totalCells = startOffset + daysInMonth(viewYear, viewMonth)
            return ceil(totalCells / 7.0).toInt().coerceIn(4, 6)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = (headerH + rowCountForCurrentMonth() * rowH + 6f * dp).toInt()
            setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0) return
            val colW = width / 7f
            val wkLabels = arrayOf("一", "二", "三", "四", "五", "六", "日")
            for (c in 0 until 7) {
                canvas.drawText(wkLabels[c], colW * c + colW / 2f, headerH * 0.68f, wkPaint)
            }

            val firstEd = ChineseLunarCalendar.solarToEpochDay(viewYear, viewMonth, 1)
            val startOffset = PersonalDataStore.dayOfWeekMon1Sun7(firstEd) - 1
            val days = daysInMonth(viewYear, viewMonth)
            val fm = dayPaint.fontMetrics
            val textOffset = -(fm.ascent + fm.descent) / 2f

            val rangeStart = minOf(todayEpochDay, selectedEpochDay)
            val rangeEnd = maxOf(todayEpochDay, selectedEpochDay)
            val hasRange = showRangeFromToday && rangeEnd > rangeStart

            val pillHalfW = (colW * 0.44f).coerceAtMost(18f * dp)
            val pillHalfH = 15.5f * dp
            val cornerR = 11f * dp

            for (d in 1..days) {
                val cellIdx = startOffset + (d - 1)
                val row = cellIdx / 7
                val col = cellIdx % 7
                val cx = col * colW + colW / 2f
                val cy = headerH + row * rowH + rowH / 2f
                val ed = firstEd + (d - 1)
                val isSelected = ed == selectedEpochDay
                val isToday = ed == todayEpochDay

                if (hasRange && ed in rangeStart..rangeEnd) {
                    val isLeftCap = ed == rangeStart || col == 0
                    val isRightCap = ed == rangeEnd || col == 6
                    val leftEdge = if (isLeftCap) cx - pillHalfW else col * colW
                    val rightEdge = if (isRightCap) cx + pillHalfW else (col + 1) * colW
                    val rad = if (isLeftCap || isRightCap) cornerR else 0f
                    cellRect.set(leftEdge, cy - pillHalfH, rightEdge, cy + pillHalfH)
                    canvas.drawRoundRect(cellRect, rad, rad, rangeRibbonPaint)
                }

                val isRangeEndpoint = hasRange && (ed == rangeStart || ed == rangeEnd)
                if (isSelected || isRangeEndpoint) {
                    fillPaint.color = palette.primary
                    cellRect.set(cx - pillHalfW, cy - pillHalfH, cx + pillHalfW, cy + pillHalfH)
                    canvas.drawRoundRect(cellRect, cornerR, cornerR, fillPaint)
                    dayPaint.color = palette.onPrimary
                    dayPaint.typeface = Typeface.DEFAULT_BOLD
                } else {
                    if (isToday) {
                        cellRect.set(cx - pillHalfW, cy - pillHalfH, cx + pillHalfW, cy + pillHalfH)
                        canvas.drawRoundRect(cellRect, cornerR, cornerR, todayRingPaint)
                    }
                    val inMidRange = hasRange && ed in (rangeStart + 1) until rangeEnd
                    dayPaint.color = if (isToday || inMidRange) palette.primary else palette.textPrimary
                    dayPaint.typeface = if (isToday) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                }
                canvas.drawText(d.toString(), cx, cy + textOffset, dayPaint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val inside = width > 0 && event.x >= 0f && event.x < width &&
                event.y >= headerH && event.y < minOf(height.toFloat(), headerH + rowCountForCurrentMonth() * rowH)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tapCandidate = inside
                    downX = event.x
                    downY = event.y
                    return tapCandidate
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!inside || kotlin.math.abs(event.x - downX) > touchSlop ||
                        kotlin.math.abs(event.y - downY) > touchSlop) tapCandidate = false
                    return true
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    tapCandidate = false
                    return true
                }
            }
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                val isTap = tapCandidate && inside &&
                    kotlin.math.abs(event.x - downX) <= touchSlop &&
                    kotlin.math.abs(event.y - downY) <= touchSlop
                tapCandidate = false
                if (!isTap) return true
                val colW = width / 7f
                val col = (event.x / colW).toInt()
                val row = ((event.y - headerH) / rowH).toInt()
                if (col !in 0..6 || row < 0) return true
                val cellIdx = row * 7 + col
                val firstEd = ChineseLunarCalendar.solarToEpochDay(viewYear, viewMonth, 1)
                val startOffset = PersonalDataStore.dayOfWeekMon1Sun7(firstEd) - 1
                val dayNum = cellIdx - startOffset + 1
                val maxDays = daysInMonth(viewYear, viewMonth)
                if (dayNum in 1..maxDays) {
                    selectedEpochDay = firstEd + (dayNum - 1)
                    invalidate()
                    performClick()
                    onDateSelected(selectedEpochDay)
                }
                return true
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }
}
