package com.ordo.app.feature.hub

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ordo.app.core.database.WeatherForecastEntity
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.designsystem.GlassPanel
import com.ordo.app.core.designsystem.IconMark
import com.ordo.app.core.designsystem.OrdoGlyph
import com.ordo.app.core.designsystem.Telemetry
import com.ordo.app.core.designsystem.feelsLabel
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val TemperatureStops = listOf(Color(0xFF61A7FF), Color(0xFF64D4DE), Color(0xFF8BCD87), Color(0xFFF4D477), Color(0xFFF4776F))
private val UvStops = listOf(Color(0xFF88CB81), Color(0xFFF4D477), Color(0xFFF6A56A), Color(0xFFF4776F), Color(0xFFBA89E0))

@Composable
fun WeatherBento(weather: WeatherForecastEntity, palette: AtmosphericPalette) {
    val warm = palette.stops[3]
    val temperature = weather.feelsLikeC
    val humidity = weather.humidity
    val uv = weather.uvIndex
    val visibility = if (weather.visibilityKm % 1f == 0f) weather.visibilityKm.toInt().toString()
    else String.format(Locale.ROOT, "%.1f", weather.visibilityKm)
    val pressure = weather.pressureHpa
    val heading = listOf("北", "东北", "东", "东南", "南", "西南", "西", "西北")
        .get(((weather.windDegrees / 45).roundToInt() % 8 + 8) % 8)
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            MetricCard("体感温度", OrdoGlyph.Temp, palette, Modifier.weight(1f)) {
                ScaleTrack(TemperatureStops, (temperature + 15) / 55f, "体感温度光谱")
                MetricValue(temperature.toString(), "°C", feelsLabel(temperature))
            }
            MetricCard("${heading}风", OrdoGlyph.Wind, palette, Modifier.weight(1f)) {
                Compass(heading, weather.windDegrees, weather.windLevel, warm)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            MetricCard("湿度", OrdoGlyph.Water, palette, Modifier.weight(1f)) {
                Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                    val count = 20
                    val filled = (humidity / 100f * count).roundToInt()
                    for (index in 0 until count) {
                        val x = (index + .5f) * size.width / count
                        val y = (7 + 6 * (index % 5) / 4).dp.toPx()
                        drawLine(warm.copy(alpha = if (index < filled) .83f else .23f), Offset(x, center.y + y), Offset(x, center.y - y), 1.6.dp.toPx(), StrokeCap.Round)
                    }
                }
                MetricValue(humidity.toString(), "%", if (humidity >= 70) "潮湿" else if (humidity < 35) "干燥" else "适中")
            }
            MetricCard("紫外线", null, palette, Modifier.weight(1f)) {
                ScaleTrack(UvStops, uv / 11f, "紫外线强度光谱")
                MetricValue(uv.toString(), "级", when (uv) {
                    in 0..2 -> "最弱"
                    in 3..5 -> "中等"
                    in 6..7 -> "较强"
                    in 8..10 -> "很强"
                    else -> "极强"
                })
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            MetricCard("能见度", OrdoGlyph.Eye, palette, Modifier.weight(1f)) {
                VisibilityRadar(weather.visibilityKm, warm)
                MetricValue(visibility, "km", when {
                    weather.visibilityKm < 1f -> "偏低"
                    weather.visibilityKm < 5f -> "一般"
                    else -> "良好"
                })
            }
            MetricCard("地面气压", OrdoGlyph.Pressure, palette, Modifier.weight(1f)) {
                val trend = if (pressure < 1000) "↓" else if (pressure > 1018) "↑" else "="
                PressureGauge(pressure, trend, warm)
                MetricValue(pressure.toString(), "hPa", when (trend) { "↑" -> "偏高"; "↓" -> "偏低"; else -> "平均" }, 29)
            }
        }
    }
}

@Composable
private fun MetricCard(
    title: String, glyph: OrdoGlyph?, palette: AtmosphericPalette, modifier: Modifier,
    content: @Composable () -> Unit
) {
    GlassPanel(palette, modifier.heightIn(min = 152.dp), alpha = .70f, padding = PaddingValues(12.dp)) {
        Column(Modifier.fillMaxWidth().heightIn(min = 126.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (glyph == null) Telemetry("UV", 11.sp, weight = FontWeight.Black) else IconMark(glyph, Modifier.size(16.dp))
                Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
private fun MetricValue(number: String, unit: String, status: String, digits: Int = 38) {
    val ink = LocalContentColor.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        Telemetry(number, digits.sp, weight = FontWeight.SemiBold)
        Telemetry(unit, (digits * .45f).sp, Modifier.padding(bottom = 3.dp), color = ink.copy(alpha = .90f))
        Box(Modifier.weight(1f).padding(bottom = 3.dp), contentAlignment = Alignment.BottomEnd) {
            Text(status, fontSize = 11.sp, color = ink.copy(alpha = .81f), maxLines = 1)
        }
    }
}

@Composable
private fun ScaleTrack(colors: List<Color>, fraction: Float, label: String) {
    Canvas(Modifier.fillMaxWidth().height(26.dp).semantics { contentDescription = label }) {
        val bar = 5.dp.toPx()
        val dot = 3.8.dp.toPx()
        drawRoundRect(Brush.horizontalGradient(colors), Offset(0f, center.y - bar / 2), Size(size.width, bar), CornerRadius(bar))
        drawCircle(Color(0xFF0A0F1A).copy(alpha = .55f), dot + 1.3.dp.toPx(), Offset(dot + (size.width - dot * 2) * fraction.coerceIn(0f, 1f), center.y))
        drawCircle(Color(0xFFF6F7FB), dot, Offset(dot + (size.width - dot * 2) * fraction.coerceIn(0f, 1f), center.y))
    }
}

@Composable
private fun Compass(heading: String, degrees: Float, level: Int, warm: Color) {
    val ink = LocalContentColor.current
    Box(
        Modifier.fillMaxWidth().height(108.dp).semantics { contentDescription = "${heading}风，$level 级" },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(106.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val radius = size.minDimension * .35f
                val ring = radius * .49f
                drawCircle(ink.copy(alpha = .22f), ring, style = Stroke(1.dp.toPx()))
                for (i in 0 until 48) {
                    val angle = i * 360f / 48f
                    drawLine(
                        ink.copy(alpha = if (i % 12 == 0) .72f else .29f),
                        radial(center, radius - if (i % 4 == 0) 5.dp.toPx() else 2.5.dp.toPx(), angle),
                        radial(center, radius, angle), 1.dp.toPx()
                    )
                }
                val tip = radial(center, radius * .91f, degrees)
                val back = radial(center, radius * .57f, degrees - 180)
                val arrowLeft = radial(center, radius * .63f, degrees - 12)
                val arrowRight = radial(center, radius * .63f, degrees + 12)
                drawLine(warm, radial(center, ring, degrees), tip, 2.dp.toPx(), StrokeCap.Round)
                drawLine(warm.copy(alpha = .53f), radial(center, ring, degrees - 180), back, 1.5.dp.toPx(), StrokeCap.Round)
                drawPath(Path().apply {
                    moveTo(tip.x, tip.y); lineTo(arrowLeft.x, arrowLeft.y); lineTo(arrowRight.x, arrowRight.y); close()
                }, warm)
            }
            Text("北", Modifier.align(Alignment.TopCenter), fontSize = 10.sp)
            Text("东", Modifier.align(Alignment.CenterEnd), fontSize = 10.sp)
            Text("南", Modifier.align(Alignment.BottomCenter), fontSize = 10.sp)
            Text("西", Modifier.align(Alignment.CenterStart), fontSize = 10.sp)
            Telemetry("${level}级", 13.sp, Modifier.align(Alignment.Center), weight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun VisibilityRadar(km: Float, warm: Color) {
    val ink = LocalContentColor.current
    Canvas(Modifier.fillMaxWidth().height(45.dp).semantics { contentDescription = "能见度扇形雷达，$km 公里" }) {
        val origin = Offset(center.x, size.height - 2.dp.toPx())
        val radius = minOf(size.height - 4.dp.toPx(), size.width * .45f)
        for (ring in 1..4) {
            val r = radius * ring / 4
            val ticks = ring * 4
            val active = km >= listOf(.4f, 1.5f, 3f, 8f)[ring - 1]
            for (step in 0..ticks) {
                val point = radial(origin, r, -66f + step * 132f / ticks)
                drawCircle(if (active) warm.copy(alpha = .8f) else ink.copy(alpha = .24f),
                    if (step == ticks / 2) 1.35.dp.toPx() else 1.05.dp.toPx(), point)
            }
        }
        drawLine(warm, origin, radial(origin, radius * .83f, 23f), 1.35.dp.toPx(), StrokeCap.Round)
        drawCircle(warm, 2.dp.toPx(), origin)
    }
}

@Composable
private fun PressureGauge(hPa: Int, trend: String, warm: Color) {
    val ink = LocalContentColor.current
    Box(Modifier.fillMaxWidth().height(45.dp).semantics { contentDescription = "气压刻度 $hPa 百帕" }) {
        Canvas(Modifier.fillMaxSize()) {
            val origin = Offset(center.x, size.height)
            val radius = minOf(size.height - 5.dp.toPx(), size.width * .44f)
            drawArc(ink.copy(alpha = .27f), 180f, 180f, false, origin - Offset(radius, radius),
                Size(radius * 2, radius * 2), style = Stroke(1.dp.toPx()))
            for (tick in 0..14) {
                val angle = -90f + tick * 180f / 14
                drawLine(ink.copy(alpha = if (tick % 2 == 0) .53f else .27f),
                    radial(origin, radius - if (tick % 2 == 0) 5.dp.toPx() else 3.dp.toPx(), angle),
                    radial(origin, radius + 2.dp.toPx(), angle), 1.dp.toPx())
            }
            val point = -90f + (hPa - 980).coerceIn(0, 60) * 3f
            drawLine(warm, radial(origin, radius * .66f, point), radial(origin, radius * 1.07f, point), 2.8.dp.toPx(), StrokeCap.Round)
        }
        Telemetry(trend, 17.sp, Modifier.align(Alignment.BottomCenter), color = warm, weight = FontWeight.Bold)
    }
}

private fun radial(origin: Offset, radius: Float, degrees: Float): Offset {
    val angle = (degrees - 90f) * PI / 180
    return Offset(origin.x + radius * cos(angle).toFloat(), origin.y + radius * sin(angle).toFloat())
}
