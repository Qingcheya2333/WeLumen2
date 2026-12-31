package com.example.dx.feature.globalBg

import android.content.Context
import android.graphics.Color
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHostBaseSdk

data class MaterialMonetScheme(
    val presetId: String,
    val displayName: String,
    val isDark: Boolean,
    val topAppBarSurface: Int,
    val canvasSurface: Int,
    val cardSurface: Int,
    val navDockSurface: Int,
    val searchPillSurface: Int,
    val fabContainer: Int,
    val onFabContainer: Int,
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val outlineVariant: Int,
    val badgeBg: Int,
    val badgeText: Int,
    val scrimBase: Int
)

internal object MaterialMonetPalette {

    data class PresetInfo(
        val id: String,
        val label: String,
        val swatchColor: Int
    )

    val PRESETS: List<PresetInfo> = listOf(
        PresetInfo(DxConfig.ACCENT_INK, "极简墨黑", 0xFF14161B.toInt()),
        PresetInfo(DxConfig.ACCENT_BLUE, "极光蓝", 0xFF2563EB.toInt()),
        PresetInfo(DxConfig.ACCENT_GREEN, "松林绿", 0xFF16A34A.toInt()),
        PresetInfo(DxConfig.ACCENT_AMBER, "暖金琥珀", 0xFFD97706.toInt()),
        PresetInfo(DxConfig.ACCENT_ROSE, "珊瑚绯红", 0xFFE11D48.toInt()),
        PresetInfo(DxConfig.ACCENT_VIOLET, "沉静紫", 0xFF7C3AED.toInt()),
        PresetInfo(DxConfig.ACCENT_TEAL, "青瓷青", 0xFF0D9488.toInt()),
        PresetInfo(DxConfig.ACCENT_INDIGO, "深海靛", 0xFF4F46E5.toInt()),
        PresetInfo(DxConfig.ACCENT_SLATE, "高级灰", 0xFF475569.toInt())
    )

    val SEMANTIC_COLOR_KEYS: List<String> = listOf(
        "surface_canvas",
        "surface_top_bar",
        "surface_card",
        "surface_capsule",
        "surface_dock",
        "hairline_stroke",
        "text_primary",
        "text_secondary",
        "fab_bg",
        "accent_primary"
    )

    private fun safeResolveSemanticColor(key: String, isDark: Boolean): Int? = try {
        DxHostBaseSdk.resolveSemanticColor(key, isDark)
    } catch (_: Throwable) {
        null
    }

    fun semanticColorSignature(isDark: Boolean): Int {
        var h = if (isDark) 17 else 31
        for (key in SEMANTIC_COLOR_KEYS) {
            val c = safeResolveSemanticColor(key, isDark)
            h = h * 31 + (c ?: 0x5A5A5A5A)
        }
        return h
    }

    fun resolveSwatch(ctx: Context, presetId: String, customSeedArgb: Int = 0): Int =
        when (presetId) {
            DxConfig.ACCENT_BLUE -> 0xFF2563EB.toInt()
            DxConfig.ACCENT_GREEN -> 0xFF16A34A.toInt()
            DxConfig.ACCENT_AMBER -> 0xFFD97706.toInt()
            DxConfig.ACCENT_ROSE -> 0xFFE11D48.toInt()
            DxConfig.ACCENT_VIOLET -> 0xFF7C3AED.toInt()
            DxConfig.ACCENT_TEAL -> 0xFF0D9488.toInt()
            DxConfig.ACCENT_INDIGO -> 0xFF4F46E5.toInt()
            DxConfig.ACCENT_SLATE -> 0xFF475569.toInt()
            DxConfig.ACCENT_CUSTOM_RGB -> if ((customSeedArgb and 0x00FFFFFF) != 0 || customSeedArgb != 0) {
                (customSeedArgb and 0x00FFFFFF) or (0xFF shl 24)
            } else {
                0xFF2563EB.toInt()
            }
            else -> 0xFF14161B.toInt()
        }

    fun resolve(ctx: Context, presetId: String, isDark: Boolean, customSeedArgb: Int = 0): MaterialMonetScheme {
        val id = when (presetId) {
            DxConfig.ACCENT_INK, DxConfig.ACCENT_BLUE, DxConfig.ACCENT_GREEN,
            DxConfig.ACCENT_AMBER, DxConfig.ACCENT_ROSE, DxConfig.ACCENT_VIOLET,
            DxConfig.ACCENT_TEAL, DxConfig.ACCENT_INDIGO, DxConfig.ACCENT_SLATE,
            DxConfig.ACCENT_CUSTOM_RGB -> presetId
            else -> DxConfig.ACCENT_INK
        }
        val customRgb = if (customSeedArgb != 0) (customSeedArgb and 0x00FFFFFF) or (0xFF shl 24) else 0xFF2563EB.toInt()
        val label = if (id == DxConfig.ACCENT_CUSTOM_RGB) {
            "自定义 ${formatHex(customRgb)}"
        } else {
            PRESETS.firstOrNull { it.id == id }?.label ?: "极简墨黑"
        }

        val canvas = safeResolveSemanticColor("surface_canvas", isDark)
            ?: if (isDark) 0xFF0D0F13.toInt() else 0xFFF4F5F7.toInt()
        val topBar = safeResolveSemanticColor("surface_top_bar", isDark)
            ?: if (isDark) 0xFF12151B.toInt() else 0xFFF8F9FB.toInt()
        val card = safeResolveSemanticColor("surface_card", isDark)
            ?: if (isDark) 0xFF181B22.toInt() else 0xFFFFFFFF.toInt()
        val dock = safeResolveSemanticColor("surface_dock", isDark)
            ?: if (isDark) 0xFF181B22.toInt() else 0xFFFFFFFF.toInt()
        val pill = safeResolveSemanticColor("surface_capsule", isDark)
            ?: if (isDark) 0xFF222631.toInt() else 0xFFEDF0F5.toInt()
        val onSurf = safeResolveSemanticColor("text_primary", isDark)
            ?: if (isDark) 0xFFF3F5F8.toInt() else 0xFF111318.toInt()
        val onSurfVar = safeResolveSemanticColor("text_secondary", isDark)
            ?: if (isDark) 0xFF96A0B0.toInt() else 0xFF666E7C.toInt()
        val outline = safeResolveSemanticColor("hairline_stroke", isDark)
            ?: if (isDark) 0xFF2E3442.toInt() else 0xFFD5DCE6.toInt()
        val semFabBg = safeResolveSemanticColor("fab_bg", isDark)
        val semAccent = safeResolveSemanticColor("accent_primary", isDark)

        val primary: Int
        val onPrimary: Int
        val primaryContainer: Int
        val onPrimaryContainer: Int

        when (id) {
            DxConfig.ACCENT_BLUE -> {
                primary = if (isDark) 0xFF5B9BFF.toInt() else 0xFF2563EB.toInt()
                onPrimary = if (isDark) 0xFF091428.toInt() else Color.WHITE
                primaryContainer = if (isDark) 0xFF1A2942.toInt() else 0xFFEAF1FF.toInt()
                onPrimaryContainer = if (isDark) 0xFFBFD7FF.toInt() else 0xFF1D4ED8.toInt()
            }
            DxConfig.ACCENT_GREEN -> {
                primary = if (isDark) 0xFF4ADE80.toInt() else 0xFF16A34A.toInt()
                onPrimary = if (isDark) 0xFF072112.toInt() else Color.WHITE
                primaryContainer = if (isDark) 0xFF142E20.toInt() else 0xFFE8F8EE.toInt()
                onPrimaryContainer = if (isDark) 0xFFB7F3CD.toInt() else 0xFF15803D.toInt()
            }
            DxConfig.ACCENT_AMBER -> {
                primary = if (isDark) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
                onPrimary = if (isDark) 0xFF231604.toInt() else Color.WHITE
                primaryContainer = if (isDark) 0xFF332612.toInt() else 0xFFFEF4E3.toInt()
                onPrimaryContainer = if (isDark) 0xFFFDE0A1.toInt() else 0xFFB45309.toInt()
            }
            DxConfig.ACCENT_ROSE -> {
                primary = if (isDark) 0xFFFB7185.toInt() else 0xFFE11D48.toInt()
                onPrimary = if (isDark) 0xFF2A0912.toInt() else Color.WHITE
                primaryContainer = if (isDark) 0xFF381922.toInt() else 0xFFFDECEF.toInt()
                onPrimaryContainer = if (isDark) 0xFFFECAD2.toInt() else 0xFFBE123C.toInt()
            }
            DxConfig.ACCENT_VIOLET -> {
                primary = if (isDark) 0xFFA78BFA.toInt() else 0xFF7C3AED.toInt()
                onPrimary = if (isDark) 0xFF190C30.toInt() else Color.WHITE
                primaryContainer = if (isDark) 0xFF261E3D.toInt() else 0xFFF1EBFE.toInt()
                onPrimaryContainer = if (isDark) 0xFFDDD1FE.toInt() else 0xFF6D28D9.toInt()
            }
            DxConfig.ACCENT_TEAL -> {
                primary = if (isDark) 0xFF2DD4BF.toInt() else 0xFF0D9488.toInt()
                onPrimary = if (isDark) 0xFF042622.toInt() else Color.WHITE
                primaryContainer = if (isDark) 0xFF12302E.toInt() else 0xFFE6FAF7.toInt()
                onPrimaryContainer = if (isDark) 0xFF99F6E4.toInt() else 0xFF0F766E.toInt()
            }
            DxConfig.ACCENT_INDIGO -> {
                primary = if (isDark) 0xFF818CF8.toInt() else 0xFF4F46E5.toInt()
                onPrimary = if (isDark) 0xFF111033.toInt() else Color.WHITE
                primaryContainer = if (isDark) 0xFF1E1E3F.toInt() else 0xFFEEF2FF.toInt()
                onPrimaryContainer = if (isDark) 0xFFC7D2FE.toInt() else 0xFF4338CA.toInt()
            }
            DxConfig.ACCENT_SLATE -> {
                primary = if (isDark) 0xFFCBD5E1.toInt() else 0xFF475569.toInt()
                onPrimary = if (isDark) 0xFF0F172A.toInt() else Color.WHITE
                primaryContainer = if (isDark) 0xFF232B38.toInt() else 0xFFF1F5F9.toInt()
                onPrimaryContainer = if (isDark) 0xFFE2E8F0.toInt() else 0xFF334155.toInt()
            }
            DxConfig.ACCENT_CUSTOM_RGB -> {
                val base = customRgb
                val lum = perceptualLuma(base)

                primary = if (isDark && lum < 0.34f) {
                    blendRgb(base, Color.WHITE, (0.34f - lum) * 1.15f)
                } else {
                    base
                }
                onPrimary = if (perceptualLuma(primary) > 0.58f) 0xFF111318.toInt() else Color.WHITE
                primaryContainer = if (isDark) {
                    blendRgb(0xFF181B22.toInt(), primary, 0.22f)
                } else {
                    blendRgb(Color.WHITE, primary, 0.13f)
                }
                onPrimaryContainer = if (isDark) {
                    blendRgb(primary, Color.WHITE, 0.55f)
                } else {
                    blendRgb(primary, 0xFF111318.toInt(), 0.18f)
                }
            }
            else -> {

                primary = if (isDark) 0xFFF2F4F8.toInt() else 0xFF14161B.toInt()
                onPrimary = if (isDark) 0xFF111318.toInt() else Color.WHITE
                primaryContainer = if (isDark) 0xFF252A34.toInt() else 0xFFECEFF4.toInt()
                onPrimaryContainer = if (isDark) 0xFFF2F4F8.toInt() else 0xFF14161B.toInt()
            }
        }

        val finalPrimary: Int
        val finalOnPrimary: Int
        val finalPrimaryContainer: Int
        val finalOnPrimaryContainer: Int
        if (semAccent != null) {
            finalPrimary = semAccent
            finalOnPrimary = if (perceptualLuma(semAccent) > 0.58f) 0xFF111318.toInt() else Color.WHITE
            finalPrimaryContainer = if (isDark) {
                blendRgb(card, semAccent, 0.24f)
            } else {
                blendRgb(Color.WHITE, semAccent, 0.14f)
            }
            finalOnPrimaryContainer = if (isDark) {
                blendRgb(semAccent, Color.WHITE, 0.55f)
            } else {
                blendRgb(semAccent, 0xFF111318.toInt(), 0.18f)
            }
        } else {
            finalPrimary = primary
            finalOnPrimary = onPrimary
            finalPrimaryContainer = primaryContainer
            finalOnPrimaryContainer = onPrimaryContainer
        }

        val finalFabContainer = semFabBg ?: card
        val finalOnFabContainer = if (semFabBg != null) {
            if (perceptualLuma(semFabBg) > 0.58f) 0xFF111318.toInt() else Color.WHITE
        } else {
            onSurf
        }

        return MaterialMonetScheme(
            presetId = id,
            displayName = label,
            isDark = isDark,
            topAppBarSurface = topBar,
            canvasSurface = canvas,
            cardSurface = card,
            navDockSurface = dock,
            searchPillSurface = pill,
            fabContainer = finalFabContainer,
            onFabContainer = finalOnFabContainer,
            primary = finalPrimary,
            onPrimary = finalOnPrimary,
            primaryContainer = finalPrimaryContainer,
            onPrimaryContainer = finalOnPrimaryContainer,
            onSurface = onSurf,
            onSurfaceVariant = onSurfVar,
            outlineVariant = outline,
            badgeBg = 0xFFE53935.toInt(),
            badgeText = Color.WHITE,
            scrimBase = canvas
        )
    }

    private fun perceptualLuma(color: Int): Float {
        val r = ((color ushr 16) and 0xFF) / 255f
        val g = ((color ushr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    private fun blendRgb(from: Int, to: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val r = (((from ushr 16) and 0xFF) + (((to ushr 16) and 0xFF) - ((from ushr 16) and 0xFF)) * t).toInt().coerceIn(0, 255)
        val g = (((from ushr 8) and 0xFF) + (((to ushr 8) and 0xFF) - ((from ushr 8) and 0xFF)) * t).toInt().coerceIn(0, 255)
        val b = ((from and 0xFF) + ((to and 0xFF) - (from and 0xFF)) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun parseHexColor(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val clean = raw.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
        if (clean.length != 6 && clean.length != 8) return null
        val parsed = clean.toLongOrNull(16) ?: return null
        return ((parsed and 0x00FFFFFFL).toInt()) or (0xFF shl 24)
    }

    fun formatHex(color: Int): String = String.format("#%06X", color and 0x00FFFFFF)
}
