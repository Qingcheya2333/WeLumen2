package com.example.dx.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.min

enum class DotLineGlyph {

    CHAT,
    CONTACTS,
    DISCOVER,
    ME,
    PLUS,
    BACK,
    SEARCH,
    BELL,
    CAMERA,
    MORE,
    HEART,
    HEART_FILL,
    COMMENT,
    STAR,
    STAR_FILL,
    CALL,
    SEND,
    VOICE,
    COPY,
    PRIVACY,
    PRIVACY_OPEN,
    VEIL_OPEN,
    VEIL_CLOSED,
    EYE_CLOSED,
    SETTINGS,

    CHEVRON,
    MINUS,
    QR_GRID,
    PLAY,
    APPEARANCE,
    PURIFY,
    FEATURES,
    INFO,
    NEW_FRIENDS,
    CHAT_ONLY,
    GROUP_CHAT,
    TAGS,
    OFFICIAL_ACCOUNTS,
    SERVICE_ACCOUNTS,
    ENTERPRISE,

    SCAN,
    PAY,
    LOCATION_PIN,
    CARD,
    EMOJI,
    VIDEO,
    PC_DEVICE,
    MUSIC_NOTE,
    PREV,
    PAUSE,
    NEXT,

    FORWARD,
    FAVORITE,
    DELETE,
    MULTI_SELECT,
    QUOTE,
    READ_ALOUD,
    TRANSLATE,
    SEARCH_WEB,
    RECALL,
    TEXT_CONVERT,
    MUTE_PLAY,
    SAVE_DOWNLOAD,
    PIN,
    MARK_READ,
    EDIT,
    OPEN_EXT,
    NOTE
}

object DotLineIcons {

    fun draw(
        canvas: Canvas,
        glyph: DotLineGlyph,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        strokePaint: Paint,
        fillPaint: Paint,
        path: Path,
        rect: RectF,
        strokeScale: Float = 1.0f
    ) {
        if (size <= 0f) return
        val u = size / 24f
        val ox = cx - 12f * u
        val oy = cy - 12f * u

        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        strokePaint.color = color
        strokePaint.strokeWidth = 1.85f * u * strokeScale

        fillPaint.style = Paint.Style.FILL
        fillPaint.color = color

        canvas.save()
        canvas.translate(ox, oy)

        when (glyph) {

            DotLineGlyph.CHAT -> {
                path.reset()
                rect.set(3f * u, 3.5f * u, 21f * u, 18.7f * u)
                path.moveTo(5f * u, 19.5f * u)
                path.lineTo(5f * u, 16.0f * u)
                path.arcTo(rect, 145f, 248f, false)
                path.lineTo(5f * u, 19.5f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(9.2f * u, 11.1f * u, 1.15f * u, fillPaint)
                canvas.drawCircle(14.8f * u, 11.1f * u, 1.15f * u, fillPaint)
            }

            DotLineGlyph.CONTACTS -> {
                canvas.drawCircle(9.5f * u, 8.2f * u, 3.4f * u, strokePaint)
                rect.set(3.4f * u, 14.0f * u, 15.6f * u, 24.4f * u)
                canvas.drawArc(rect, 186f, 168f, false, strokePaint)
                canvas.drawCircle(17.2f * u, 9.2f * u, 2.3f * u, strokePaint)
                rect.set(13.0f * u, 14.5f * u, 21.6f * u, 23.8f * u)
                canvas.drawArc(rect, 270f, 82f, false, strokePaint)
            }

            DotLineGlyph.DISCOVER -> {
                canvas.drawCircle(12f * u, 12f * u, 8.8f * u, strokePaint)
                path.reset()
                path.moveTo(15.6f * u, 8.4f * u)
                path.lineTo(13.6f * u, 13.6f * u)
                path.lineTo(8.4f * u, 15.6f * u)
                path.lineTo(10.4f * u, 10.4f * u)
                path.close()
                strokePaint.strokeWidth = 1.65f * u * strokeScale
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f * u, 12f * u, 1.05f * u, fillPaint)
            }

            DotLineGlyph.ME -> {
                rect.set(4f * u, 4f * u, 20f * u, 20f * u)
                canvas.drawRoundRect(rect, 4.5f * u, 4.5f * u, strokePaint)
                canvas.drawCircle(12f * u, 10.0f * u, 2.6f * u, strokePaint)
                rect.set(7.4f * u, 14.8f * u, 16.6f * u, 22.8f * u)
                canvas.drawArc(rect, 192f, 156f, false, strokePaint)
            }

            DotLineGlyph.PLUS -> {
                strokePaint.strokeWidth = 2.0f * u * strokeScale
                canvas.drawLine(12f * u, 5.2f * u, 12f * u, 18.8f * u, strokePaint)
                canvas.drawLine(5.2f * u, 12f * u, 18.8f * u, 12f * u, strokePaint)
            }

            DotLineGlyph.MINUS -> {
                strokePaint.strokeWidth = 2.0f * u * strokeScale
                canvas.drawLine(5.5f * u, 12f * u, 18.5f * u, 12f * u, strokePaint)
            }

            DotLineGlyph.BACK -> {
                strokePaint.strokeWidth = 1.9f * u * strokeScale
                path.reset()
                path.moveTo(15f * u, 5.5f * u)
                path.lineTo(8.5f * u, 12f * u)
                path.lineTo(15f * u, 18.5f * u)
                canvas.drawPath(path, strokePaint)
            }

            DotLineGlyph.CHEVRON -> {
                strokePaint.strokeWidth = 1.75f * u * strokeScale
                path.reset()
                path.moveTo(9.2f * u, 6.2f * u)
                path.lineTo(15f * u, 12f * u)
                path.lineTo(9.2f * u, 17.8f * u)
                canvas.drawPath(path, strokePaint)
            }

            DotLineGlyph.SEARCH -> {
                canvas.drawCircle(10.8f * u, 10.8f * u, 6.6f * u, strokePaint)
                canvas.drawLine(15.7f * u, 15.7f * u, 20.1f * u, 20.1f * u, strokePaint)
                canvas.drawCircle(10.8f * u, 10.8f * u, 1.05f * u, fillPaint)
            }

            DotLineGlyph.BELL -> {
                path.reset()
                path.moveTo(6.0f * u, 15.8f * u)
                path.lineTo(7.3f * u, 13.9f * u)
                path.lineTo(7.3f * u, 10.0f * u)
                rect.set(7.3f * u, 5.3f * u, 16.7f * u, 14.7f * u)
                path.arcTo(rect, 180f, 180f, false)
                path.lineTo(16.7f * u, 13.9f * u)
                path.lineTo(18.0f * u, 15.8f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                rect.set(9.8f * u, 16.2f * u, 14.2f * u, 20.2f * u)
                canvas.drawArc(rect, 10f, 160f, false, strokePaint)
                canvas.drawCircle(12f * u, 3.6f * u, 1.0f * u, fillPaint)
            }

            DotLineGlyph.CAMERA -> {
                path.reset()
                path.moveTo(6.5f * u, 6.0f * u)
                path.lineTo(8.1f * u, 6.0f * u)
                path.lineTo(9.3f * u, 4.2f * u)
                path.lineTo(14.7f * u, 4.2f * u)
                path.lineTo(15.9f * u, 6.0f * u)
                path.lineTo(17.5f * u, 6.0f * u)
                path.quadTo(20f * u, 6.0f * u, 20f * u, 8.5f * u)
                path.lineTo(20f * u, 17.3f * u)
                path.quadTo(20f * u, 19.8f * u, 17.5f * u, 19.8f * u)
                path.lineTo(6.5f * u, 19.8f * u)
                path.quadTo(4f * u, 19.8f * u, 4f * u, 17.3f * u)
                path.lineTo(4f * u, 8.5f * u)
                path.quadTo(4f * u, 6.0f * u, 6.5f * u, 6.0f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f * u, 12.8f * u, 3.2f * u, strokePaint)
                canvas.drawCircle(12f * u, 12.8f * u, 0.95f * u, fillPaint)
            }

            DotLineGlyph.MORE -> {
                canvas.drawCircle(6.2f * u, 12f * u, 1.65f * u, fillPaint)
                canvas.drawCircle(12f * u, 12f * u, 1.65f * u, fillPaint)
                canvas.drawCircle(17.8f * u, 12f * u, 1.65f * u, fillPaint)
            }

            DotLineGlyph.HEART, DotLineGlyph.HEART_FILL -> {
                path.reset()
                path.moveTo(12f * u, 19.6f * u)
                path.cubicTo(6.0f * u, 15.8f * u, 3.2f * u, 12.5f * u, 3.6f * u, 8.9f * u)
                path.cubicTo(4.0f * u, 6.0f * u, 6.1f * u, 4.9f * u, 8.2f * u, 5.1f * u)
                path.cubicTo(9.9f * u, 5.2f * u, 11.2f * u, 6.2f * u, 12f * u, 7.5f * u)
                path.cubicTo(12.8f * u, 6.2f * u, 14.1f * u, 5.2f * u, 15.8f * u, 5.1f * u)
                path.cubicTo(17.9f * u, 4.9f * u, 20.0f * u, 6.0f * u, 20.4f * u, 8.9f * u)
                path.cubicTo(20.8f * u, 12.5f * u, 18.0f * u, 15.8f * u, 12f * u, 19.6f * u)
                path.close()
                if (glyph == DotLineGlyph.HEART_FILL) {
                    canvas.drawPath(path, fillPaint)
                } else {
                    strokePaint.strokeWidth = 1.75f * u * strokeScale
                    canvas.drawPath(path, strokePaint)
                }
            }

            DotLineGlyph.COMMENT -> {
                strokePaint.strokeWidth = 1.75f * u * strokeScale
                canvas.drawCircle(12f * u, 12f * u, 7.6f * u, strokePaint)
                canvas.drawCircle(12f * u, 12f * u, 1.3f * u, fillPaint)
            }

            DotLineGlyph.STAR, DotLineGlyph.STAR_FILL -> {
                path.reset()
                val pts = floatArrayOf(
                    12f, 3.6f, 14.55f, 8.77f, 20.25f, 9.6f, 16.13f, 13.62f, 17.1f, 19.3f,
                    12f, 16.62f, 6.9f, 19.3f, 7.87f, 13.62f, 3.75f, 9.6f, 9.45f, 8.77f
                )
                path.moveTo(pts[0] * u, pts[1] * u)
                for (i in 2 until pts.size step 2) path.lineTo(pts[i] * u, pts[i + 1] * u)
                path.close()
                if (glyph == DotLineGlyph.STAR_FILL) {
                    canvas.drawPath(path, fillPaint)
                } else {
                    strokePaint.strokeWidth = 1.8f * u * strokeScale
                    canvas.drawPath(path, strokePaint)
                }
            }

            DotLineGlyph.CALL -> {
                path.reset()
                path.moveTo(6.4f * u, 4.6f * u)
                path.lineTo(9.4f * u, 4.6f * u)
                path.lineTo(10.7f * u, 8.2f * u)
                path.lineTo(8.8f * u, 9.7f * u)
                path.quadTo(10.5f * u, 13.5f * u, 14.3f * u, 15.2f * u)
                path.lineTo(15.8f * u, 13.3f * u)
                path.lineTo(19.4f * u, 14.6f * u)
                path.lineTo(19.4f * u, 17.6f * u)
                path.quadTo(19.4f * u, 19.4f * u, 17.5f * u, 19.4f * u)
                path.quadTo(6.2f * u, 18.8f * u, 4.6f * u, 6.5f * u)
                path.quadTo(4.6f * u, 4.6f * u, 6.4f * u, 4.6f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
            }

            DotLineGlyph.SEND -> {
                path.reset()
                path.moveTo(4.2f * u, 11.4f * u)
                path.lineTo(19.6f * u, 4.6f * u)
                path.lineTo(14.8f * u, 19.8f * u)
                path.lineTo(11.2f * u, 13.0f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(11.2f * u, 13.0f * u, 19.6f * u, 4.6f * u, strokePaint)
            }

            DotLineGlyph.VOICE -> {
                strokePaint.strokeWidth = 1.9f * u * strokeScale
                canvas.drawLine(4.5f * u, 10f * u, 4.5f * u, 14f * u, strokePaint)
                canvas.drawLine(8.2f * u, 7f * u, 8.2f * u, 17f * u, strokePaint)
                canvas.drawLine(12f * u, 4.5f * u, 12f * u, 19.5f * u, strokePaint)
                canvas.drawLine(15.8f * u, 7.8f * u, 15.8f * u, 16.2f * u, strokePaint)
                canvas.drawLine(19.5f * u, 10.5f * u, 19.5f * u, 13.5f * u, strokePaint)
            }

            DotLineGlyph.COPY -> {
                rect.set(8.5f * u, 8.5f * u, 19.5f * u, 19.5f * u)
                canvas.drawRoundRect(rect, 2.6f * u, 2.6f * u, strokePaint)
                path.reset()
                path.moveTo(15.5f * u, 8.5f * u)
                path.lineTo(15.5f * u, 6.6f * u)
                path.quadTo(15.5f * u, 4.0f * u, 12.9f * u, 4.0f * u)
                path.lineTo(6.6f * u, 4.0f * u)
                path.quadTo(4.0f * u, 4.0f * u, 4.0f * u, 6.6f * u)
                path.lineTo(4.0f * u, 12.9f * u)
                path.quadTo(4.0f * u, 15.5f * u, 6.6f * u, 15.5f * u)
                path.lineTo(8.5f * u, 15.5f * u)
                canvas.drawPath(path, strokePaint)
            }

            DotLineGlyph.PRIVACY, DotLineGlyph.PRIVACY_OPEN -> {
                path.reset()
                path.moveTo(12.0f * u, 3.6f * u)
                path.cubicTo(15.2f * u, 4.8f * u, 17.4f * u, 5.4f * u, 19.2f * u, 5.8f * u)
                path.cubicTo(19.4f * u, 12.2f * u, 17.6f * u, 17.4f * u, 12.0f * u, 20.4f * u)
                path.cubicTo(6.4f * u, 17.4f * u, 4.6f * u, 12.2f * u, 4.8f * u, 5.8f * u)
                path.cubicTo(6.6f * u, 5.4f * u, 8.8f * u, 4.8f * u, 12.0f * u, 3.6f * u)
                path.close()
                if (glyph == DotLineGlyph.PRIVACY) {
                    val savedAlpha = fillPaint.alpha
                    fillPaint.alpha = (savedAlpha * 0.14f).toInt().coerceAtLeast(16)
                    canvas.drawPath(path, fillPaint)
                    fillPaint.alpha = savedAlpha
                    canvas.drawPath(path, strokePaint)

                    strokePaint.strokeWidth = 1.60f * u * strokeScale
                    rect.set(8.6f * u, 10.6f * u, 15.4f * u, 15.6f * u)
                    canvas.drawRoundRect(rect, 1.5f * u, 1.5f * u, strokePaint)
                    path.reset()
                    path.moveTo(10.2f * u, 10.6f * u)
                    path.cubicTo(10.2f * u, 7.6f * u, 13.8f * u, 7.6f * u, 13.8f * u, 10.6f * u)
                    canvas.drawPath(path, strokePaint)
                    canvas.drawCircle(12.0f * u, 13.1f * u, 0.95f * u, fillPaint)
                } else {
                    canvas.drawPath(path, strokePaint)
                    strokePaint.strokeWidth = 1.65f * u * strokeScale
                    canvas.drawCircle(12.0f * u, 11.4f * u, 1.85f * u, strokePaint)
                }
            }

            DotLineGlyph.VEIL_OPEN, DotLineGlyph.VEIL_CLOSED -> {
                rect.set(4.0f * u, 4.8f * u, 20.0f * u, 19.2f * u)
                if (glyph == DotLineGlyph.VEIL_CLOSED) {
                    val savedAlpha = fillPaint.alpha
                    fillPaint.alpha = (savedAlpha * 0.14f).toInt().coerceAtLeast(16)
                    canvas.drawRoundRect(rect, 4.0f * u, 4.0f * u, fillPaint)
                    fillPaint.alpha = savedAlpha
                    canvas.drawRoundRect(rect, 4.0f * u, 4.0f * u, strokePaint)

                    strokePaint.strokeWidth = 1.65f * u * strokeScale
                    canvas.drawLine(7.4f * u, 9.0f * u, 14.0f * u, 9.0f * u, strokePaint)
                    canvas.drawCircle(16.6f * u, 9.0f * u, 0.95f * u, fillPaint)
                    canvas.drawCircle(7.6f * u, 12.2f * u, 0.95f * u, fillPaint)
                    canvas.drawLine(10.2f * u, 12.2f * u, 16.6f * u, 12.2f * u, strokePaint)
                    canvas.drawLine(7.4f * u, 15.4f * u, 13.2f * u, 15.4f * u, strokePaint)
                    canvas.drawCircle(16.0f * u, 15.4f * u, 0.95f * u, fillPaint)
                } else {
                    canvas.drawRoundRect(rect, 4.0f * u, 4.0f * u, strokePaint)
                    strokePaint.strokeWidth = 1.60f * u * strokeScale
                    canvas.drawLine(8.0f * u, 9.2f * u, 11.2f * u, 9.2f * u, strokePaint)
                    canvas.drawLine(8.0f * u, 9.2f * u, 8.0f * u, 12.4f * u, strokePaint)
                    canvas.drawCircle(15.6f * u, 15.0f * u, 1.25f * u, fillPaint)
                }
            }

            DotLineGlyph.EYE_CLOSED -> {
                path.reset()
                path.moveTo(3.8f * u, 10.6f * u)
                path.cubicTo(7.2f * u, 15.6f * u, 16.8f * u, 15.6f * u, 20.2f * u, 10.6f * u)
                canvas.drawPath(path, strokePaint)
                strokePaint.strokeWidth = 1.60f * u * strokeScale
                canvas.drawLine(7.6f * u, 13.8f * u, 6.4f * u, 16.4f * u, strokePaint)
                canvas.drawLine(12.0f * u, 14.8f * u, 12.0f * u, 17.6f * u, strokePaint)
                canvas.drawLine(16.4f * u, 13.8f * u, 17.6f * u, 16.4f * u, strokePaint)
            }

            DotLineGlyph.SETTINGS -> {
                canvas.drawLine(4f * u, 7f * u, 20f * u, 7f * u, strokePaint)
                canvas.drawLine(4f * u, 12f * u, 20f * u, 12f * u, strokePaint)
                canvas.drawLine(4f * u, 17f * u, 20f * u, 17f * u, strokePaint)
                canvas.drawCircle(9.0f * u, 7f * u, 2.1f * u, fillPaint)
                canvas.drawCircle(15.5f * u, 12f * u, 2.1f * u, fillPaint)
                canvas.drawCircle(10.5f * u, 17f * u, 2.1f * u, fillPaint)
            }

            DotLineGlyph.QR_GRID -> {
                strokePaint.strokeWidth = 1.65f * u * strokeScale
                val r = 1.8f * u
                rect.set(3.5f * u, 3.5f * u, 10.2f * u, 10.2f * u)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                rect.set(13.8f * u, 3.5f * u, 20.5f * u, 10.2f * u)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                rect.set(3.5f * u, 13.8f * u, 10.2f * u, 20.5f * u)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                canvas.drawCircle(15.2f * u, 15.2f * u, 1.35f * u, fillPaint)
                canvas.drawCircle(19.2f * u, 15.2f * u, 1.35f * u, fillPaint)
                canvas.drawCircle(19.2f * u, 19.2f * u, 1.35f * u, fillPaint)
            }

            DotLineGlyph.PLAY -> {
                path.reset()
                path.moveTo(8.5f * u, 6.2f * u)
                path.lineTo(18.5f * u, 12f * u)
                path.lineTo(8.5f * u, 17.8f * u)
                path.close()
                canvas.drawPath(path, fillPaint)
            }

            DotLineGlyph.APPEARANCE -> {
                rect.set(3.8f * u, 3.8f * u, 20.2f * u, 20.2f * u)
                canvas.drawRoundRect(rect, 4.2f * u, 4.2f * u, strokePaint)
                canvas.drawCircle(9.0f * u, 9.0f * u, 1.55f * u, fillPaint)
                canvas.drawCircle(15.0f * u, 9.0f * u, 1.25f * u, fillPaint)
                canvas.drawCircle(9.0f * u, 15.0f * u, 1.25f * u, fillPaint)
                canvas.drawLine(13.2f * u, 15.0f * u, 16.8f * u, 15.0f * u, strokePaint)
            }

            DotLineGlyph.PURIFY -> {
                path.reset()
                path.moveTo(12f * u, 3.5f * u)
                path.lineTo(19.0f * u, 6.4f * u)
                path.lineTo(19.0f * u, 11.8f * u)
                path.cubicTo(19.0f * u, 16.2f * u, 15.9f * u, 19.2f * u, 12f * u, 20.6f * u)
                path.cubicTo(8.1f * u, 19.2f * u, 5.0f * u, 16.2f * u, 5.0f * u, 11.8f * u)
                path.lineTo(5.0f * u, 6.4f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f * u, 11.6f * u, 1.65f * u, fillPaint)
            }

            DotLineGlyph.FEATURES -> {
                strokePaint.strokeWidth = 1.7f * u * strokeScale
                val r = 2.0f * u
                rect.set(4.0f * u, 4.0f * u, 10.6f * u, 10.6f * u)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                rect.set(13.4f * u, 4.0f * u, 20.0f * u, 10.6f * u)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                rect.set(4.0f * u, 13.4f * u, 10.6f * u, 20.0f * u)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                canvas.drawCircle(16.7f * u, 16.7f * u, 2.8f * u, strokePaint)
                canvas.drawCircle(16.7f * u, 16.7f * u, 1.0f * u, fillPaint)
            }

            DotLineGlyph.INFO -> {
                canvas.drawCircle(12f * u, 12f * u, 8.6f * u, strokePaint)
                canvas.drawLine(12f * u, 11.2f * u, 12f * u, 16.4f * u, strokePaint)
                canvas.drawCircle(12f * u, 7.9f * u, 1.15f * u, fillPaint)
            }

            DotLineGlyph.NEW_FRIENDS -> {
                canvas.drawCircle(9.4f * u, 7.8f * u, 3.5f * u, strokePaint)
                rect.set(2.8f * u, 14.0f * u, 16.0f * u, 24.2f * u)
                canvas.drawArc(rect, 188f, 164f, false, strokePaint)
                canvas.drawLine(16.3f * u, 10.6f * u, 21.5f * u, 10.6f * u, strokePaint)
                canvas.drawLine(18.9f * u, 8.0f * u, 18.9f * u, 13.2f * u, strokePaint)
            }

            DotLineGlyph.CHAT_ONLY -> {
                path.reset()
                rect.set(3.2f * u, 3.5f * u, 20.8f * u, 18.5f * u)
                path.moveTo(5.2f * u, 19.6f * u)
                path.lineTo(5.2f * u, 16.0f * u)
                path.arcTo(rect, 146f, 246f, false)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f * u, 9.6f * u, 1.8f * u, strokePaint)
                rect.set(8.8f * u, 12.8f * u, 15.2f * u, 17.6f * u)
                canvas.drawArc(rect, 195f, 150f, false, strokePaint)
            }

            DotLineGlyph.GROUP_CHAT -> {
                rect.set(3.2f * u, 4.0f * u, 15.6f * u, 14.2f * u)
                canvas.drawRoundRect(rect, 3.5f * u, 3.5f * u, strokePaint)
                canvas.drawCircle(7.4f * u, 9.1f * u, 1.0f * u, fillPaint)
                canvas.drawCircle(11.4f * u, 9.1f * u, 1.0f * u, fillPaint)
                rect.set(9.2f * u, 10.2f * u, 20.8f * u, 19.6f * u)
                canvas.drawRoundRect(rect, 3.2f * u, 3.2f * u, strokePaint)
            }

            DotLineGlyph.TAGS -> {
                path.reset()
                path.moveTo(4.2f * u, 12.0f * u)
                path.lineTo(4.2f * u, 6.2f * u)
                path.quadTo(4.2f * u, 4.2f * u, 6.2f * u, 4.2f * u)
                path.lineTo(12.0f * u, 4.2f * u)
                path.lineTo(19.6f * u, 11.8f * u)
                path.quadTo(20.6f * u, 12.8f * u, 19.6f * u, 13.8f * u)
                path.lineTo(13.8f * u, 19.6f * u)
                path.quadTo(12.8f * u, 20.6f * u, 11.8f * u, 19.6f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(8.6f * u, 8.6f * u, 1.35f * u, fillPaint)
            }

            DotLineGlyph.OFFICIAL_ACCOUNTS -> {
                rect.set(4.2f * u, 3.6f * u, 19.8f * u, 20.4f * u)
                canvas.drawRoundRect(rect, 3.2f * u, 3.2f * u, strokePaint)
                canvas.drawCircle(8.4f * u, 8.6f * u, 1.25f * u, fillPaint)
                canvas.drawLine(11.8f * u, 8.6f * u, 16.2f * u, 8.6f * u, strokePaint)
                canvas.drawLine(7.8f * u, 12.8f * u, 16.2f * u, 12.8f * u, strokePaint)
                canvas.drawLine(7.8f * u, 16.2f * u, 13.6f * u, 16.2f * u, strokePaint)
            }

            DotLineGlyph.SERVICE_ACCOUNTS -> {
                canvas.drawCircle(12f * u, 12f * u, 2.0f * u, fillPaint)
                rect.set(7.4f * u, 7.4f * u, 16.6f * u, 16.6f * u)
                canvas.drawArc(rect, -42f, 84f, false, strokePaint)
                canvas.drawArc(rect, 138f, 84f, false, strokePaint)
                rect.set(3.8f * u, 3.8f * u, 20.2f * u, 20.2f * u)
                canvas.drawArc(rect, -45f, 90f, false, strokePaint)
                canvas.drawArc(rect, 135f, 90f, false, strokePaint)
            }

            DotLineGlyph.ENTERPRISE -> {
                rect.set(5.2f * u, 4.0f * u, 18.8f * u, 20.0f * u)
                canvas.drawRoundRect(rect, 2.4f * u, 2.4f * u, strokePaint)
                canvas.drawLine(3.2f * u, 20.0f * u, 20.8f * u, 20.0f * u, strokePaint)
                canvas.drawCircle(9.4f * u, 8.6f * u, 1.15f * u, fillPaint)
                canvas.drawCircle(14.6f * u, 8.6f * u, 1.15f * u, fillPaint)
                canvas.drawCircle(9.4f * u, 13.0f * u, 1.15f * u, fillPaint)
                canvas.drawCircle(14.6f * u, 13.0f * u, 1.15f * u, fillPaint)
                canvas.drawLine(12f * u, 16.4f * u, 12f * u, 20.0f * u, strokePaint)
            }

            DotLineGlyph.SCAN -> {
                val m = 4.2f * u
                val arm = 4.2f * u
                canvas.drawLine(m, m + arm, m, m, strokePaint)
                canvas.drawLine(m, m, m + arm, m, strokePaint)
                canvas.drawLine(24f * u - m - arm, m, 24f * u - m, m, strokePaint)
                canvas.drawLine(24f * u - m, m, 24f * u - m, m + arm, strokePaint)
                canvas.drawLine(m, 24f * u - m - arm, m, 24f * u - m, strokePaint)
                canvas.drawLine(m, 24f * u - m, m + arm, 24f * u - m, strokePaint)
                canvas.drawLine(24f * u - m - arm, 24f * u - m, 24f * u - m, 24f * u - m, strokePaint)
                canvas.drawLine(24f * u - m, 24f * u - m - arm, 24f * u - m, 24f * u - m, strokePaint)
                canvas.drawLine(5.2f * u, 12f * u, 9.6f * u, 12f * u, strokePaint)
                canvas.drawLine(14.4f * u, 12f * u, 18.8f * u, 12f * u, strokePaint)
                canvas.drawCircle(12f * u, 12f * u, 1.3f * u, fillPaint)
            }

            DotLineGlyph.PAY -> {
                rect.set(4.0f * u, 4.0f * u, 20.0f * u, 20.0f * u)
                canvas.drawRoundRect(rect, 3.6f * u, 3.6f * u, strokePaint)
                path.reset()
                path.moveTo(8.2f * u, 12.2f * u)
                path.lineTo(11.0f * u, 15.0f * u)
                path.lineTo(16.2f * u, 9.4f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(16.5f * u, 16.5f * u, 1.0f * u, fillPaint)
            }

            DotLineGlyph.LOCATION_PIN -> {
                path.reset()
                path.moveTo(12f * u, 20.6f * u)
                path.cubicTo(12f * u, 20.6f * u, 5.6f * u, 14.6f * u, 5.6f * u, 9.8f * u)
                path.cubicTo(5.6f * u, 6.2f * u, 8.5f * u, 3.4f * u, 12f * u, 3.4f * u)
                path.cubicTo(15.5f * u, 3.4f * u, 18.4f * u, 6.2f * u, 18.4f * u, 9.8f * u)
                path.cubicTo(18.4f * u, 14.6f * u, 12f * u, 20.6f * u, 12f * u, 20.6f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f * u, 9.8f * u, 2.0f * u, fillPaint)
            }

            DotLineGlyph.CARD -> {
                rect.set(3.6f * u, 5.8f * u, 20.4f * u, 18.2f * u)
                canvas.drawRoundRect(rect, 3.0f * u, 3.0f * u, strokePaint)
                canvas.drawLine(4.0f * u, 10.2f * u, 20.0f * u, 10.2f * u, strokePaint)
                canvas.drawCircle(8.0f * u, 14.4f * u, 1.25f * u, fillPaint)
                canvas.drawLine(11.6f * u, 14.4f * u, 16.6f * u, 14.4f * u, strokePaint)
            }

            DotLineGlyph.EMOJI -> {
                canvas.drawCircle(12f * u, 12f * u, 8.6f * u, strokePaint)
                canvas.drawCircle(9.1f * u, 10.0f * u, 1.2f * u, fillPaint)
                canvas.drawCircle(14.9f * u, 10.0f * u, 1.2f * u, fillPaint)
                rect.set(8.2f * u, 10.6f * u, 15.8f * u, 16.6f * u)
                canvas.drawArc(rect, 22f, 136f, false, strokePaint)
            }

            DotLineGlyph.VIDEO -> {
                rect.set(3.6f * u, 5.4f * u, 20.4f * u, 18.6f * u)
                canvas.drawRoundRect(rect, 3.2f * u, 3.2f * u, strokePaint)
                path.reset()
                path.moveTo(10.0f * u, 9.0f * u)
                path.lineTo(15.8f * u, 12.0f * u)
                path.lineTo(10.0f * u, 15.0f * u)
                path.close()
                canvas.drawPath(path, fillPaint)
            }

            DotLineGlyph.PC_DEVICE -> {
                rect.set(3.4f * u, 4.6f * u, 20.6f * u, 15.8f * u)
                canvas.drawRoundRect(rect, 2.4f * u, 2.4f * u, strokePaint)
                canvas.drawLine(12f * u, 16.0f * u, 12f * u, 19.4f * u, strokePaint)
                canvas.drawLine(7.8f * u, 19.6f * u, 16.2f * u, 19.6f * u, strokePaint)
                canvas.drawCircle(12f * u, 13.0f * u, 0.95f * u, fillPaint)
            }

            DotLineGlyph.MUSIC_NOTE -> {
                canvas.drawCircle(8.4f * u, 16.6f * u, 2.4f * u, fillPaint)
                canvas.drawCircle(16.6f * u, 14.6f * u, 2.4f * u, fillPaint)
                canvas.drawLine(10.6f * u, 16.2f * u, 10.6f * u, 6.2f * u, strokePaint)
                canvas.drawLine(18.8f * u, 14.2f * u, 18.8f * u, 4.8f * u, strokePaint)
                canvas.drawLine(10.6f * u, 6.2f * u, 18.8f * u, 4.8f * u, strokePaint)
            }

            DotLineGlyph.PREV -> {
                canvas.drawLine(6.4f * u, 6.4f * u, 6.4f * u, 17.6f * u, strokePaint)
                path.reset()
                path.moveTo(17.6f * u, 6.8f * u)
                path.lineTo(9.8f * u, 12f * u)
                path.lineTo(17.6f * u, 17.2f * u)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            DotLineGlyph.PAUSE -> {
                rect.set(7.4f * u, 6.0f * u, 10.6f * u, 18.0f * u)
                canvas.drawRoundRect(rect, 1.3f * u, 1.3f * u, fillPaint)
                rect.set(13.4f * u, 6.0f * u, 16.6f * u, 18.0f * u)
                canvas.drawRoundRect(rect, 1.3f * u, 1.3f * u, fillPaint)
            }
            DotLineGlyph.NEXT -> {
                canvas.drawLine(17.6f * u, 6.4f * u, 17.6f * u, 17.6f * u, strokePaint)
                path.reset()
                path.moveTo(6.4f * u, 6.8f * u)
                path.lineTo(14.2f * u, 12f * u)
                path.lineTo(6.4f * u, 17.2f * u)
                path.close()
                canvas.drawPath(path, fillPaint)
            }

            DotLineGlyph.FORWARD -> {
                path.reset()
                path.moveTo(5.6f * u, 17.6f * u)
                path.cubicTo(5.8f * u, 12.2f * u, 9.2f * u, 9.4f * u, 15.6f * u, 9.4f * u)
                path.lineTo(19.0f * u, 9.4f * u)
                canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(14.8f * u, 5.4f * u)
                path.lineTo(19.2f * u, 9.4f * u)
                path.lineTo(14.8f * u, 13.4f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(5.6f * u, 17.8f * u, 1.25f * u, fillPaint)
            }

            DotLineGlyph.FAVORITE -> {
                path.reset()
                path.moveTo(12f * u, 3.8f * u)
                path.lineTo(19.2f * u, 7.8f * u)
                path.lineTo(19.2f * u, 16.2f * u)
                path.lineTo(12f * u, 20.2f * u)
                path.lineTo(4.8f * u, 16.2f * u)
                path.lineTo(4.8f * u, 7.8f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                strokePaint.strokeWidth = 1.6f * u * strokeScale
                canvas.drawLine(4.8f * u, 7.8f * u, 12f * u, 12.0f * u, strokePaint)
                canvas.drawLine(19.2f * u, 7.8f * u, 12f * u, 12.0f * u, strokePaint)
                canvas.drawLine(12f * u, 12.0f * u, 12f * u, 20.2f * u, strokePaint)
                canvas.drawCircle(12f * u, 12.0f * u, 1.35f * u, fillPaint)
            }

            DotLineGlyph.DELETE -> {
                canvas.drawLine(4.8f * u, 7.0f * u, 19.2f * u, 7.0f * u, strokePaint)
                path.reset()
                path.moveTo(9.2f * u, 7.0f * u)
                path.lineTo(9.6f * u, 4.6f * u)
                path.lineTo(14.4f * u, 4.6f * u)
                path.lineTo(14.8f * u, 7.0f * u)
                canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(6.6f * u, 7.0f * u)
                path.lineTo(7.5f * u, 18.2f * u)
                path.quadTo(7.6f * u, 19.6f * u, 9.0f * u, 19.6f * u)
                path.lineTo(15.0f * u, 19.6f * u)
                path.quadTo(16.4f * u, 19.6f * u, 16.5f * u, 18.2f * u)
                path.lineTo(17.4f * u, 7.0f * u)
                canvas.drawPath(path, strokePaint)
                strokePaint.strokeWidth = 1.65f * u * strokeScale
                canvas.drawLine(10.2f * u, 10.6f * u, 10.4f * u, 16.0f * u, strokePaint)
                canvas.drawLine(13.8f * u, 10.6f * u, 13.6f * u, 16.0f * u, strokePaint)
            }

            DotLineGlyph.MULTI_SELECT -> {
                canvas.drawCircle(5.4f * u, 7.2f * u, 1.25f * u, fillPaint)
                canvas.drawLine(9.2f * u, 7.2f * u, 19.4f * u, 7.2f * u, strokePaint)
                canvas.drawCircle(5.4f * u, 12.0f * u, 1.25f * u, fillPaint)
                canvas.drawLine(9.2f * u, 12.0f * u, 19.4f * u, 12.0f * u, strokePaint)
                canvas.drawCircle(5.4f * u, 16.8f * u, 1.25f * u, fillPaint)
                canvas.drawLine(9.2f * u, 16.8f * u, 13.2f * u, 16.8f * u, strokePaint)
                path.reset()
                path.moveTo(15.2f * u, 16.6f * u)
                path.lineTo(17.2f * u, 18.6f * u)
                path.lineTo(20.4f * u, 14.8f * u)
                canvas.drawPath(path, strokePaint)
            }

            DotLineGlyph.QUOTE -> {
                rect.set(3.8f * u, 4.4f * u, 20.2f * u, 19.6f * u)
                canvas.drawRoundRect(rect, 4.4f * u, 4.4f * u, strokePaint)
                canvas.drawCircle(9.3f * u, 10.8f * u, 1.55f * u, fillPaint)
                path.reset()
                path.moveTo(10.6f * u, 11.2f * u)
                path.quadTo(10.6f * u, 14.4f * u, 8.2f * u, 15.2f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(15.1f * u, 10.8f * u, 1.55f * u, fillPaint)
                path.reset()
                path.moveTo(16.4f * u, 11.2f * u)
                path.quadTo(16.4f * u, 14.4f * u, 14.0f * u, 15.2f * u)
                canvas.drawPath(path, strokePaint)
            }

            DotLineGlyph.READ_ALOUD -> {
                path.reset()
                path.moveTo(4.2f * u, 9.6f * u)
                path.lineTo(7.8f * u, 9.6f * u)
                path.lineTo(12.2f * u, 5.8f * u)
                path.lineTo(12.2f * u, 18.2f * u)
                path.lineTo(7.8f * u, 14.4f * u)
                path.lineTo(4.2f * u, 14.4f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                rect.set(11.6f * u, 8.4f * u, 16.6f * u, 15.6f * u)
                canvas.drawArc(rect, -48f, 96f, false, strokePaint)
                rect.set(12.8f * u, 5.6f * u, 20.2f * u, 18.4f * u)
                canvas.drawArc(rect, -48f, 96f, false, strokePaint)
                canvas.drawCircle(12.2f * u, 12.0f * u, 0.95f * u, fillPaint)
            }

            DotLineGlyph.TRANSLATE -> {
                strokePaint.strokeWidth = 1.7f * u * strokeScale
                canvas.drawLine(4.2f * u, 7.0f * u, 12.6f * u, 7.0f * u, strokePaint)
                canvas.drawCircle(8.4f * u, 4.6f * u, 1.05f * u, fillPaint)
                path.reset()
                path.moveTo(10.8f * u, 7.0f * u)
                path.quadTo(9.8f * u, 11.8f * u, 4.8f * u, 14.8f * u)
                canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(6.4f * u, 8.8f * u)
                path.quadTo(8.2f * u, 12.0f * u, 11.6f * u, 14.2f * u)
                canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(12.4f * u, 19.6f * u)
                path.lineTo(16.0f * u, 11.0f * u)
                path.lineTo(19.6f * u, 19.6f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(13.8f * u, 16.8f * u, 18.2f * u, 16.8f * u, strokePaint)
            }

            DotLineGlyph.SEARCH_WEB -> {
                strokePaint.strokeWidth = 1.85f * u * strokeScale
                val rIn = 3.5f * u
                val rOut = 8.4f * u
                for (deg in 0 until 360 step 60) {
                    val rad = Math.toRadians(deg.toDouble() - 90.0)
                    val cs = kotlin.math.cos(rad).toFloat()
                    val sn = kotlin.math.sin(rad).toFloat()
                    canvas.drawLine(
                        12f * u + cs * rIn,
                        12f * u + sn * rIn,
                        12f * u + cs * rOut,
                        12f * u + sn * rOut,
                        strokePaint
                    )
                }
                canvas.drawCircle(12f * u, 12f * u, 1.55f * u, fillPaint)
            }

            DotLineGlyph.RECALL -> {
                path.reset()
                path.moveTo(18.4f * u, 17.6f * u)
                path.cubicTo(18.2f * u, 12.2f * u, 14.8f * u, 9.4f * u, 8.4f * u, 9.4f * u)
                path.lineTo(5.0f * u, 9.4f * u)
                canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(9.2f * u, 5.4f * u)
                path.lineTo(4.8f * u, 9.4f * u)
                path.lineTo(9.2f * u, 13.4f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(18.4f * u, 17.8f * u, 1.25f * u, fillPaint)
            }

            DotLineGlyph.TEXT_CONVERT -> {
                rect.set(4.0f * u, 4.0f * u, 20.0f * u, 20.0f * u)
                canvas.drawRoundRect(rect, 3.6f * u, 3.6f * u, strokePaint)
                canvas.drawLine(8.0f * u, 8.8f * u, 16.0f * u, 8.8f * u, strokePaint)
                canvas.drawLine(12.0f * u, 8.8f * u, 12.0f * u, 16.2f * u, strokePaint)
                canvas.drawCircle(16.4f * u, 16.2f * u, 1.15f * u, fillPaint)
            }

            DotLineGlyph.MUTE_PLAY -> {
                path.reset()
                path.moveTo(4.6f * u, 9.6f * u)
                path.lineTo(8.2f * u, 9.6f * u)
                path.lineTo(12.8f * u, 5.8f * u)
                path.lineTo(12.8f * u, 18.2f * u)
                path.lineTo(8.2f * u, 14.4f * u)
                path.lineTo(4.6f * u, 14.4f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(15.6f * u, 9.2f * u, 20.0f * u, 14.8f * u, strokePaint)
                canvas.drawLine(20.0f * u, 9.2f * u, 15.6f * u, 14.8f * u, strokePaint)
            }

            DotLineGlyph.SAVE_DOWNLOAD -> {
                canvas.drawLine(12f * u, 6.2f * u, 12f * u, 14.8f * u, strokePaint)
                path.reset()
                path.moveTo(8.2f * u, 11.2f * u)
                path.lineTo(12f * u, 15.0f * u)
                path.lineTo(15.8f * u, 11.2f * u)
                canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(5.0f * u, 15.8f * u)
                path.lineTo(5.0f * u, 17.6f * u)
                path.quadTo(5.0f * u, 19.4f * u, 6.8f * u, 19.4f * u)
                path.lineTo(17.2f * u, 19.4f * u)
                path.quadTo(19.0f * u, 19.4f * u, 19.0f * u, 17.6f * u)
                path.lineTo(19.0f * u, 15.8f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f * u, 4.0f * u, 1.05f * u, fillPaint)
            }

            DotLineGlyph.PIN -> {
                canvas.drawLine(5.4f * u, 5.2f * u, 18.6f * u, 5.2f * u, strokePaint)
                canvas.drawLine(12f * u, 8.6f * u, 12f * u, 17.6f * u, strokePaint)
                path.reset()
                path.moveTo(7.8f * u, 12.6f * u)
                path.lineTo(12f * u, 8.4f * u)
                path.lineTo(16.2f * u, 12.6f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f * u, 20.0f * u, 1.1f * u, fillPaint)
            }

            DotLineGlyph.MARK_READ -> {
                canvas.drawCircle(12f * u, 12f * u, 8.2f * u, strokePaint)
                path.reset()
                path.moveTo(8.4f * u, 12.2f * u)
                path.lineTo(11.0f * u, 14.8f * u)
                path.lineTo(16.0f * u, 9.4f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(18.6f * u, 5.4f * u, 1.25f * u, fillPaint)
            }

            DotLineGlyph.EDIT -> {
                path.reset()
                path.moveTo(5.0f * u, 19.0f * u)
                path.lineTo(6.2f * u, 14.4f * u)
                path.lineTo(15.4f * u, 5.2f * u)
                path.quadTo(16.6f * u, 4.0f * u, 17.8f * u, 5.2f * u)
                path.lineTo(18.8f * u, 6.2f * u)
                path.quadTo(20.0f * u, 7.4f * u, 18.8f * u, 8.6f * u)
                path.lineTo(9.6f * u, 17.8f * u)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(18.2f * u, 19.0f * u, 1.2f * u, fillPaint)
            }

            DotLineGlyph.OPEN_EXT -> {
                path.reset()
                path.moveTo(13.0f * u, 5.0f * u)
                path.lineTo(7.2f * u, 5.0f * u)
                path.quadTo(4.8f * u, 5.0f * u, 4.8f * u, 7.4f * u)
                path.lineTo(4.8f * u, 16.8f * u)
                path.quadTo(4.8f * u, 19.2f * u, 7.2f * u, 19.2f * u)
                path.lineTo(16.6f * u, 19.2f * u)
                path.quadTo(19.0f * u, 19.2f * u, 19.0f * u, 16.8f * u)
                path.lineTo(19.0f * u, 11.0f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(11.6f * u, 12.4f * u, 19.2f * u, 4.8f * u, strokePaint)
                path.reset()
                path.moveTo(14.8f * u, 4.8f * u)
                path.lineTo(19.2f * u, 4.8f * u)
                path.lineTo(19.2f * u, 9.2f * u)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(9.8f * u, 14.2f * u, 1.1f * u, fillPaint)
            }

            DotLineGlyph.NOTE -> {
                rect.set(4.8f * u, 3.8f * u, 19.2f * u, 20.2f * u)
                canvas.drawRoundRect(rect, 3.0f * u, 3.0f * u, strokePaint)
                canvas.drawCircle(8.6f * u, 8.2f * u, 1.15f * u, fillPaint)
                canvas.drawLine(11.6f * u, 8.2f * u, 15.8f * u, 8.2f * u, strokePaint)
                canvas.drawLine(8.2f * u, 12.2f * u, 15.8f * u, 12.2f * u, strokePaint)
                canvas.drawLine(8.2f * u, 15.8f * u, 13.6f * u, 15.8f * u, strokePaint)
            }
        }
        canvas.restore()
    }

    fun createDrawable(glyph: DotLineGlyph, sizePx: Int, color: Int, strokeScale: Float = 1.0f): Drawable =
        object : Drawable() {
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val path = Path()
            private val rect = RectF()

            override fun getIntrinsicWidth(): Int = sizePx
            override fun getIntrinsicHeight(): Int = sizePx

            override fun draw(canvas: Canvas) {
                val b = bounds
                val w = b.width().toFloat().coerceAtLeast(sizePx.toFloat())
                val h = b.height().toFloat().coerceAtLeast(sizePx.toFloat())
                val s = min(w, h)
                draw(canvas, glyph, b.left + w * 0.5f, b.top + h * 0.5f, s, color, strokePaint, fillPaint, path, rect, strokeScale)
            }

            override fun setAlpha(alpha: Int) {
                strokePaint.alpha = alpha
                fillPaint.alpha = alpha
            }

            override fun setColorFilter(cf: ColorFilter?) {
                strokePaint.colorFilter = cf
                fillPaint.colorFilter = cf
            }

            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
}

class DotLineIconView(
    context: Context,
    private var glyph: DotLineGlyph,
    initialColor: Int,
    private val strokeScale: Float = 1.0f
) : View(context) {

    private var iconColor: Int = initialColor
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    fun setIconColor(color: Int) {
        if (iconColor == color) return
        iconColor = color
        invalidate()
    }

    fun setGlyph(newGlyph: DotLineGlyph) {
        if (glyph == newGlyph) return
        glyph = newGlyph
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val s = min(width, height).toFloat()
        if (s <= 0f) return
        DotLineIcons.draw(
            canvas,
            glyph,
            width * 0.5f,
            height * 0.5f,
            s,
            iconColor,
            strokePaint,
            fillPaint,
            path,
            rect,
            strokeScale
        )
    }
}
