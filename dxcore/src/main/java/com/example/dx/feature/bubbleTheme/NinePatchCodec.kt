package com.example.dx.feature.bubbleTheme

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.NinePatch
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.NinePatchDrawable
import android.util.DisplayMetrics
import java.nio.ByteBuffer
import java.nio.ByteOrder

object NinePatchCodec {

    private const val NO_COLOR = 0x00000001

    data class NinePatchSpec(
        val contentWidth: Int,
        val contentHeight: Int,
        val xDivs: IntArray,
        val yDivs: IntArray,
        val padLeft: Int,
        val padTop: Int,
        val padRight: Int,
        val padBottom: Int
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is NinePatchSpec) return false
            return contentWidth == other.contentWidth &&
                contentHeight == other.contentHeight &&
                xDivs.contentEquals(other.xDivs) &&
                yDivs.contentEquals(other.yDivs) &&
                padLeft == other.padLeft &&
                padTop == other.padTop &&
                padRight == other.padRight &&
                padBottom == other.padBottom
        }

        override fun hashCode(): Int {
            var r = contentWidth
            r = 31 * r + contentHeight
            r = 31 * r + xDivs.contentHashCode()
            r = 31 * r + yDivs.contentHashCode()
            r = 31 * r + padLeft
            r = 31 * r + padTop
            r = 31 * r + padRight
            r = 31 * r + padBottom
            return r
        }
    }

    class DxBubbleNinePatchDrawable(
        res: Resources,
        bitmap: Bitmap,
        chunk: ByteArray,
        padding: Rect
    ) : NinePatchDrawable(res, bitmap, chunk, padding, null)

    data class DecodedBubble(
        val bitmap: Bitmap,
        val chunk: ByteArray,
        val padding: Rect,
        val sourceDensityDpi: Int,
        val isRawNinePatch: Boolean,
        val isFullyTransparent: Boolean
    ) {
        fun newDrawable(res: Resources): Drawable {
            bitmap.density = sourceDensityDpi
            return DxBubbleNinePatchDrawable(res, bitmap, chunk, Rect(padding))
        }
    }

    internal fun isBlackMarker(argb: Int): Boolean {
        val a = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return a >= 128 && r < 40 && g < 40 && b < 40
    }

    internal fun extractBlackRuns(borderPixelsExcludingCorners: IntArray): IntArray {
        val runs = ArrayList<Int>(4)
        var inRun = false
        for (i in borderPixelsExcludingCorners.indices) {
            val marked = isBlackMarker(borderPixelsExcludingCorners[i])
            if (marked && !inRun) {
                runs.add(i)
                inRun = true
            } else if (!marked && inRun) {
                runs.add(i)
                inRun = false
            }
        }
        if (inRun) {
            runs.add(borderPixelsExcludingCorners.size)
        }
        return runs.toIntArray()
    }

    internal fun parseRawBorder(
        rawWidth: Int,
        rawHeight: Int,
        topBorder: IntArray,
        leftBorder: IntArray,
        bottomBorder: IntArray,
        rightBorder: IntArray
    ): NinePatchSpec? {
        if (rawWidth < 4 || rawHeight < 4) return null
        val contentW = rawWidth - 2
        val contentH = rawHeight - 2
        if (topBorder.size != contentW || bottomBorder.size != contentW) return null
        if (leftBorder.size != contentH || rightBorder.size != contentH) return null

        val rawXDivs = extractBlackRuns(topBorder)
        val rawYDivs = extractBlackRuns(leftBorder)
        if (rawXDivs.size < 2 || rawYDivs.size < 2) return null

        val xDivs = clampInteriorDivs(rawXDivs, contentW)
        val yDivs = clampInteriorDivs(rawYDivs, contentH)

        val padXRuns = extractBlackRuns(bottomBorder)
        val padYRuns = extractBlackRuns(rightBorder)

        val padLeft = if (padXRuns.size >= 2) padXRuns.first() else xDivs.first()
        val padRight = if (padXRuns.size >= 2) (contentW - padXRuns.last()).coerceAtLeast(0) else (contentW - xDivs.last()).coerceAtLeast(0)
        val padTop = if (padYRuns.size >= 2) padYRuns.first() else yDivs.first()
        val padBottom = if (padYRuns.size >= 2) (contentH - padYRuns.last()).coerceAtLeast(0) else (contentH - yDivs.last()).coerceAtLeast(0)

        return NinePatchSpec(
            contentWidth = contentW,
            contentHeight = contentH,
            xDivs = xDivs,
            yDivs = yDivs,
            padLeft = padLeft,
            padTop = padTop,
            padRight = padRight,
            padBottom = padBottom
        )
    }

    private fun clampInteriorDivs(divs: IntArray, limit: Int): IntArray {
        val out = divs.copyOf()
        for (i in out.indices) {
            val minV = if (i == 0) 1 else (out[i - 1] + 1)
            val maxV = (limit - 1).coerceAtLeast(minV)
            out[i] = out[i].coerceIn(minV, maxV)
        }
        return out
    }

    internal fun mirrorSpecHorizontally(spec: NinePatchSpec): NinePatchSpec {
        val mirroredX = IntArray(spec.xDivs.size)
        val n = spec.xDivs.size

        var dst = 0
        var i = n - 2
        while (i >= 0) {
            val start = spec.xDivs[i]
            val end = spec.xDivs[i + 1]
            mirroredX[dst++] = (spec.contentWidth - end).coerceIn(1, spec.contentWidth - 1)
            mirroredX[dst++] = (spec.contentWidth - start).coerceIn(1, spec.contentWidth - 1)
            i -= 2
        }
        return spec.copy(
            xDivs = clampInteriorDivs(mirroredX, spec.contentWidth),
            padLeft = spec.padRight,
            padRight = spec.padLeft
        )
    }

    internal fun buildNinePatchChunk(spec: NinePatchSpec): ByteArray {
        val numX = spec.xDivs.size
        val numY = spec.yDivs.size
        val numColors = (numX + 1) * (numY + 1)
        val totalBytes = 32 + (numX + numY + numColors) * 4

        val buf = ByteBuffer.allocate(totalBytes).order(ByteOrder.nativeOrder())
        buf.put(1.toByte())
        buf.put(numX.toByte())
        buf.put(numY.toByte())
        buf.put(numColors.toByte())
        buf.putInt(0)
        buf.putInt(0)
        buf.putInt(spec.padLeft)
        buf.putInt(spec.padRight)
        buf.putInt(spec.padTop)
        buf.putInt(spec.padBottom)
        buf.putInt(0)
        for (x in spec.xDivs) buf.putInt(x)
        for (y in spec.yDivs) buf.putInt(y)
        for (c in 0 until numColors) buf.putInt(NO_COLOR)
        return buf.array()
    }

    internal fun inferSourceDensityDpi(contentHeight: Int): Int = when {
        contentHeight >= 96 -> DisplayMetrics.DENSITY_XXXHIGH
        contentHeight >= 72 -> DisplayMetrics.DENSITY_XXHIGH
        contentHeight >= 48 -> DisplayMetrics.DENSITY_XHIGH
        else -> DisplayMetrics.DENSITY_HIGH
    }

    fun decodeBubbleBytes(bytes: ByteArray, mirrorHorizontally: Boolean = false): DecodedBubble? {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null

        val compiledChunk = raw.ninePatchChunk
        if (compiledChunk != null && NinePatch.isNinePatchChunk(compiledChunk)) {
            val compiledSpec = parseCompiledChunk(compiledChunk, raw.width, raw.height)
            if (compiledSpec != null) {
                if (!mirrorHorizontally) {
                    val pad = Rect(
                        compiledSpec.padLeft,
                        compiledSpec.padTop,
                        compiledSpec.padRight,
                        compiledSpec.padBottom
                    )
                    val dpi = inferSourceDensityDpi(raw.height)
                    val transparent = isBitmapFullyTransparent(raw)
                    return DecodedBubble(
                        bitmap = raw,
                        chunk = compiledChunk,
                        padding = pad,
                        sourceDensityDpi = dpi,
                        isRawNinePatch = true,
                        isFullyTransparent = transparent
                    )
                } else {
                    val m = Matrix().apply { preScale(-1f, 1f) }
                    val flipped = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false)
                    if (flipped !== raw) raw.recycle()
                    val mirroredSpec = mirrorSpecHorizontally(compiledSpec)
                    val mirroredChunk = buildNinePatchChunk(mirroredSpec)
                    val dpi = inferSourceDensityDpi(flipped.height)
                    val transparent = isBitmapFullyTransparent(flipped)
                    return DecodedBubble(
                        bitmap = flipped,
                        chunk = mirroredChunk,
                        padding = Rect(
                            mirroredSpec.padLeft,
                            mirroredSpec.padTop,
                            mirroredSpec.padRight,
                            mirroredSpec.padBottom
                        ),
                        sourceDensityDpi = dpi,
                        isRawNinePatch = true,
                        isFullyTransparent = transparent
                    )
                }
            }
        }

        val w = raw.width
        val h = raw.height
        val parsedSpec = if (w >= 4 && h >= 4) {
            val top = IntArray(w - 2)
            val bottom = IntArray(w - 2)
            val left = IntArray(h - 2)
            val right = IntArray(h - 2)
            raw.getPixels(top, 0, w - 2, 1, 0, w - 2, 1)
            raw.getPixels(bottom, 0, w - 2, 1, h - 1, w - 2, 1)
            raw.getPixels(left, 0, 1, 0, 1, 1, h - 2)
            raw.getPixels(right, 0, 1, w - 1, 1, 1, h - 2)
            parseRawBorder(w, h, top, left, bottom, right)
        } else {
            null
        }

        val contentBmp: Bitmap
        var spec: NinePatchSpec
        val isRawNinePatch: Boolean

        if (parsedSpec != null) {
            contentBmp = Bitmap.createBitmap(raw, 1, 1, parsedSpec.contentWidth, parsedSpec.contentHeight)
            if (contentBmp !== raw) raw.recycle()
            spec = parsedSpec
            isRawNinePatch = true
        } else {

            contentBmp = raw
            val x1 = (w * 0.45f).toInt().coerceIn(1, (w - 2).coerceAtLeast(1))
            val x2 = (w * 0.55f).toInt().coerceIn(x1 + 1, (w - 1).coerceAtLeast(x1 + 1))
            val y1 = (h * 0.45f).toInt().coerceIn(1, (h - 2).coerceAtLeast(1))
            val y2 = (h * 0.55f).toInt().coerceIn(y1 + 1, (h - 1).coerceAtLeast(y1 + 1))
            val dpi = inferSourceDensityDpi(h)
            val scale = dpi / 160f
            spec = NinePatchSpec(
                contentWidth = w,
                contentHeight = h,
                xDivs = intArrayOf(x1, x2),
                yDivs = intArrayOf(y1, y2),
                padLeft = (13f * scale).toInt().coerceIn(4, (w / 2).coerceAtLeast(4)),
                padTop = (10f * scale).toInt().coerceIn(4, (h / 2).coerceAtLeast(4)),
                padRight = (12f * scale).toInt().coerceIn(4, (w / 2).coerceAtLeast(4)),
                padBottom = (10f * scale).toInt().coerceIn(4, (h / 2).coerceAtLeast(4))
            )
            isRawNinePatch = false
        }

        val finalBmp = if (mirrorHorizontally) {
            val m = Matrix().apply { preScale(-1f, 1f) }
            val flipped = Bitmap.createBitmap(contentBmp, 0, 0, contentBmp.width, contentBmp.height, m, false)
            if (flipped !== contentBmp) contentBmp.recycle()
            spec = mirrorSpecHorizontally(spec)
            flipped
        } else {
            contentBmp
        }

        val chunk = buildNinePatchChunk(spec)
        val dpi = inferSourceDensityDpi(finalBmp.height)
        val transparent = isBitmapFullyTransparent(finalBmp)
        return DecodedBubble(
            bitmap = finalBmp,
            chunk = chunk,
            padding = Rect(spec.padLeft, spec.padTop, spec.padRight, spec.padBottom),
            sourceDensityDpi = dpi,
            isRawNinePatch = isRawNinePatch,
            isFullyTransparent = transparent
        )
    }

    internal fun parseCompiledChunk(chunk: ByteArray, width: Int, height: Int): NinePatchSpec? {
        if (width < 2 || height < 2 || chunk.size < 32) return null
        return try {
            val buf = ByteBuffer.wrap(chunk).order(ByteOrder.nativeOrder())
            val wasDeserialized = buf.get(0).toInt()
            if (wasDeserialized == 0) return null
            val numX = buf.get(1).toInt() and 0xFF
            val numY = buf.get(2).toInt() and 0xFF
            val numColors = buf.get(3).toInt() and 0xFF
            if (numX < 2 || numY < 2 || (numX and 1) != 0 || (numY and 1) != 0) return null
            val needed = 32 + (numX + numY + numColors) * 4
            if (chunk.size < needed) return null

            val padL = buf.getInt(12).coerceAtLeast(0)
            val padR = buf.getInt(16).coerceAtLeast(0)
            val padT = buf.getInt(20).coerceAtLeast(0)
            val padB = buf.getInt(24).coerceAtLeast(0)
            if (padL + padR >= width * 2 || padT + padB >= height * 2) return null

            val xDivs = IntArray(numX)
            val yDivs = IntArray(numY)
            var off = 32
            for (i in 0 until numX) {
                val v = buf.getInt(off)
                off += 4
                if (v < 0 || v > width || (i > 0 && v <= xDivs[i - 1])) return null
                xDivs[i] = v
            }
            for (i in 0 until numY) {
                val v = buf.getInt(off)
                off += 4
                if (v < 0 || v > height || (i > 0 && v <= yDivs[i - 1])) return null
                yDivs[i] = v
            }
            NinePatchSpec(
                contentWidth = width,
                contentHeight = height,
                xDivs = clampInteriorDivs(xDivs, width),
                yDivs = clampInteriorDivs(yDivs, height),
                padLeft = padL.coerceAtMost(width),
                padTop = padT.coerceAtMost(height),
                padRight = padR.coerceAtMost(width),
                padBottom = padB.coerceAtMost(height)
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun isBitmapFullyTransparent(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return true
        val row = IntArray(w)
        val stepY = (h / 16).coerceAtLeast(1)
        var y = 0
        while (y < h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (px in row) {
                if ((px ushr 24) > 2) return false
            }
            y += stepY
        }
        return true
    }
}
