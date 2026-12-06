package com.ordo.app.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

enum class FieldOperator(val label: String) {
    DIGITS("数字"), DOTS("圆点"), LINES("扫描线"), GRAIN("颗粒")
}

data class AtmosphericPalette(
    val id: String,
    val name: String,
    val chineseName: String,
    val stops: List<Color>,
    val defaultOperator: FieldOperator,
    val defaultCellDp: Int
) {
    init { require(stops.size == 5) }

    fun courseFill(index: Int, active: Boolean): Color =
        spectrumLerp(stops[index.coerceIn(0, 4)], stops.first(), if (active) 0.10f else 0.38f)
            .copy(alpha = 0.78f)
}

object AtmosphericPalettes {
    val KyotoDusk = AtmosphericPalette(
        "kyoto", "Kyoto Dusk", "京都暮色",
        listOf(Color(0xFF0A1633), Color(0xFF1E3D6E), Color(0xFF8294A8), Color(0xFFEBAE7E), Color(0xFFE66C27)),
        FieldOperator.DIGITS, 16
    )
    val all = listOf(
        KyotoDusk,
        AtmosphericPalette("hakone", "Hakone Mist", "箱根薄雾",
            listOf(Color(0xFF102027), Color(0xFF2F4858), Color(0xFF76929C), Color(0xFFCAD6CE), Color(0xFFE8DFC8)),
            FieldOperator.DOTS, 16),
        AtmosphericPalette("okinawa", "Okinawa Noon", "冲绳正午",
            listOf(Color(0xFF0B335E), Color(0xFF1B6CA8), Color(0xFF6BB6D6), Color(0xFFCDE6EE), Color(0xFFF4EFE6)),
            FieldOperator.DIGITS, 14),
        AtmosphericPalette("shibuya", "Shibuya Rain", "涩谷雨幕",
            listOf(Color(0xFF070B14), Color(0xFF132038), Color(0xFF2A486B), Color(0xFF497B8F), Color(0xFF88C4C8)),
            FieldOperator.LINES, 16),
        AtmosphericPalette("sapporo", "Sapporo Snow", "札幌初雪",
            listOf(Color(0xFF18202B), Color(0xFF435266), Color(0xFF8B9BB0), Color(0xFFD5DCE4), Color(0xFFF2F4F7)),
            FieldOperator.GRAIN, 12),
        AtmosphericPalette("volcanic", "Volcanic Dawn", "火山拂晓",
            listOf(Color(0xFF160C18), Color(0xFF3E1A36), Color(0xFF86384B), Color(0xFFD86E51), Color(0xFFF3B76B)),
            FieldOperator.DIGITS, 16)
    )

    fun get(id: String): AtmosphericPalette = all.firstOrNull { it.id == id } ?: KyotoDusk
}

data class PolarityInk(val color: Color, val hairline: Float)

object ContrastPolarityEngine {
    val darkInk = Color(0xFF0A0F1A)
    val lightInk = Color(0xFFF6F7FB)
    private val dark = PolarityInk(darkInk, 0.22f)
    private val light = PolarityInk(lightInk, 0.24f)

    fun sample(palette: AtmosphericPalette, yFraction: Float): Color {
        val offset = yFraction.coerceIn(0f, 1f) * 4
        val lower = offset.toInt().coerceAtMost(3)
        return spectrumLerp(palette.stops[lower], palette.stops[lower + 1], offset - lower)
    }

    fun on(background: Color): PolarityInk = fromLuminance(background.luminance())

    fun fromLuminance(luminance: Float): PolarityInk =
        if (luminance > 0.36f) dark else light
}

internal fun spectrumLerp(from: Color, to: Color, amount: Float): Color {
    if (amount <= 0f) return from
    if (amount >= 1f) return to
    return Color(
        red = from.red + (to.red - from.red) * amount,
        green = from.green + (to.green - from.green) * amount,
        blue = from.blue + (to.blue - from.blue) * amount
    )
}
