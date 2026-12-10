package com.ordo.app.core.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ordo.app.core.motion.OrdoSprings
import com.ordo.app.core.shader.AtmosphericOptics
import kotlin.math.roundToInt

@Stable
class FieldInk(
    private val paletteProvider: () -> AtmosphericPalette = { AtmosphericPalettes.KyotoDusk },
    private val timePhaseProvider: () -> Float = { AtmosphericOptics.NeutralTimePhase },
    private val matrixScrimProvider: () -> Float = { 0f }
) {
    val palette: AtmosphericPalette get() = paletteProvider()
    var rootSize by mutableStateOf(IntSize.Zero)
    var tilt by mutableStateOf(Offset.Zero)

    fun colorAt(x: Float, y: Float): Color {
        val (tiltX, tiltY) = tilt
        val spectrum = AtmosphericOptics.spectrumPosition(x, y, timePhaseProvider(), tiltX, tiltY)
        val currentPalette = palette
        val sky = ContrastPolarityEngine.sample(currentPalette, spectrum)
        val zenith = currentPalette.stops.first()
        val size = rootSize
        val amount = AtmosphericOptics.scrimWeight(
            x, y, size.width / size.height.coerceAtLeast(1).toFloat(), matrixScrimProvider()
        )
        val tint = AtmosphericOptics.ScrimInkScale
        return spectrumLerp(sky, Color(zenith.red * tint, zenith.green * tint, zenith.blue * tint), amount)
    }
}

val LocalFieldInk = staticCompositionLocalOf { FieldInk() }

fun LayoutCoordinates.centerInRoot(): Offset = positionInRoot() + Offset(size.width / 2f, size.height / 2f)

data class LocalInk(val ink: PolarityInk, val position: Modifier)

@Composable
fun localInk(surface: Color = Color.Transparent, defaultY: Float = 0.5f): LocalInk {
    val field = LocalFieldInk.current
    var center by remember(field) { mutableStateOf(Offset.Unspecified) }
    val ink by remember(field, surface, defaultY) {
        derivedStateOf(structuralEqualityPolicy()) {
            val point = center
            val x = if (point == Offset.Unspecified) 0.5f else point.x
            val y = if (point == Offset.Unspecified) defaultY else point.y
            ContrastPolarityEngine.on(surface.compositeOver(field.colorAt(x, y)))
        }
    }
    val position = remember(field) {
        Modifier.onGloballyPositioned { coordinates ->
            val size = field.rootSize
            if (size.width > 0 && size.height > 0) {
                val point = coordinates.centerInRoot()
                center = Offset(inkPositionBucket(point.x, size.width), inkPositionBucket(point.y, size.height))
            }
        }
    }
    return LocalInk(ink, position)
}

internal fun inkPositionBucket(pixels: Float, extent: Int): Float =
    ((pixels / extent).coerceIn(0f, 1f) * 25).roundToInt() / 25f

@Composable
fun OrdoTheme(palette: AtmosphericPalette, content: @Composable () -> Unit) {
    val deep = palette.stops.first()
    val light = ContrastPolarityEngine.lightInk
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = palette.stops[3], secondary = palette.stops[4], onPrimary = ContrastPolarityEngine.darkInk,
            surface = deep, surfaceContainer = spectrumLerp(deep, palette.stops[1], 0.36f),
            background = deep, onBackground = light, onSurface = light, onSurfaceVariant = light.copy(alpha = 0.74f),
            outline = light.copy(alpha = 0.48f)
        ),
        typography = Typography(
            bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 24.sp),
            bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 21.sp),
            bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, lineHeight = 17.sp)
        ),
        content = content
    )
}

@Composable
fun Telemetry(
    value: String,
    size: TextUnit,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    weight: FontWeight = FontWeight.Medium,
    tracking: TextUnit = TextUnit.Unspecified,
    maxLines: Int = 1
) {
    Text(
        value, modifier, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(
            fontFamily = FontFamily.SansSerif, fontWeight = weight, fontSize = size,
            fontFeatureSettings = "tnum", letterSpacing = tracking, lineHeight = size * 1.13f
        )
    )
}

@Composable
fun GlassPanel(
    palette: AtmosphericPalette,
    modifier: Modifier = Modifier,
    alpha: Float = 0.67f,
    corner: Int = 22,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val fill = spectrumLerp(palette.stops.first(), palette.stops[1], 0.18f).copy(alpha = alpha)
    val (ink, measure) = localInk(fill)
    val shape = RoundedCornerShape(corner.dp)
    Box(modifier.then(measure).clip(shape).background(fill).border(1.dp, ink.color.copy(alpha = ink.hairline), shape)) {
        CompositionLocalProvider(LocalContentColor provides ink.color) {
            Box(Modifier.padding(padding), content = content)
        }
    }
}

@Composable
fun SwissPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    compact: Boolean = false,
    description: String? = null,
    icon: OrdoGlyph? = null,
    ink: Color = LocalContentColor.current,
    enabled: Boolean = true,
    inactiveFill: Color = ink.copy(alpha = 0.10f)
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, OrdoSprings.TactilePill.spec(), label = "胶囊")
    val shape = RoundedCornerShape(50)
    val fill = if (active) ink else inactiveFill
    val text = if (active) ContrastPolarityEngine.on(ink).color else ink
    Box(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .defaultMinSize(minWidth = 40.dp, minHeight = if (compact) 40.dp else 48.dp)
            .clip(shape).background(fill)
            .border(1.dp, ink.copy(alpha = if (ink == ContrastPolarityEngine.darkInk) 0.22f else 0.24f), shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                selected = active
                if (description != null) contentDescription = description
            }
            .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) IconMark(icon, Modifier.size(17.dp), text)
        else Telemetry(label, if (compact) 12.sp else 13.sp, color = text.copy(alpha = if (enabled) 1f else 0.5f))
    }
}

enum class OrdoGlyph { Calendar, Clock, Pin, Person, Note, Temp, Wind, Water, Eye, Pressure, Palette, Close, Plus, Import, Export }

@Composable
fun IconMark(glyph: OrdoGlyph, modifier: Modifier = Modifier.size(18.dp), color: Color = LocalContentColor.current) {
    Canvas(modifier) {
        fun p(x: Float, y: Float) = Offset(x * size.width, y * size.height)
        val width = 1.45.dp.toPx()
        fun line(x: Float, y: Float, x2: Float, y2: Float) = drawLine(color, p(x, y), p(x2, y2), width, StrokeCap.Round)
        fun ring(x: Float, y: Float, radius: Float) = drawCircle(color, radius * size.minDimension, p(x, y), style = Stroke(width))
        fun path(vararg points: Pair<Float, Float>) {
            val outline = Path()
            points.forEachIndexed { i, (x, y) ->
                val next = p(x, y)
                if (i == 0) outline.moveTo(next.x, next.y) else outline.lineTo(next.x, next.y)
            }
            drawPath(outline, color, style = Stroke(width, cap = StrokeCap.Round))
        }
        when (glyph) {
            OrdoGlyph.Calendar -> {
                path(.16f to .27f, .84f to .27f, .84f to .85f, .16f to .85f, .16f to .27f)
                line(.16f, .43f, .84f, .43f); line(.34f, .14f, .34f, .35f); line(.66f, .14f, .66f, .35f)
            }
            OrdoGlyph.Clock -> { ring(.5f, .5f, .37f); path(.5f to .26f, .5f to .51f, .65f to .62f) }
            OrdoGlyph.Pin -> {
                path(.5f to .92f, .22f to .54f, .18f to .36f, .32f to .16f,
                    .5f to .1f, .68f to .16f, .82f to .36f, .78f to .54f, .5f to .92f)
                ring(.5f, .38f, .12f)
            }
            OrdoGlyph.Person -> { ring(.5f, .31f, .16f); path(.18f to .88f, .25f to .68f, .5f to .6f, .75f to .68f, .82f to .88f) }
            OrdoGlyph.Note -> {
                path(.22f to .11f, .7f to .11f, .82f to .28f, .82f to .9f, .22f to .9f, .22f to .11f)
                line(.36f, .45f, .69f, .45f); line(.36f, .62f, .60f, .62f)
            }
            OrdoGlyph.Temp -> { ring(.5f, .73f, .15f); path(.38f to .64f, .38f to .14f, .62f to .14f, .62f to .64f); line(.50f, .33f, .50f, .72f) }
            OrdoGlyph.Wind -> {
                path(.13f to .35f, .72f to .35f, .83f to .25f, .76f to .14f)
                path(.2f to .53f, .82f to .53f, .90f to .64f, .83f to .73f)
                line(.11f, .71f, .67f, .71f)
            }
            OrdoGlyph.Water -> {
                val drop = Path()
                drop.moveTo(size.width * .5f, size.height * .13f)
                drop.cubicTo(size.width * .8f, size.height * .52f, size.width * .94f, size.height * .86f, size.width * .5f, size.height * .89f)
                drop.cubicTo(size.width * .06f, size.height * .86f, size.width * .20f, size.height * .52f, size.width * .5f, size.height * .13f)
                drawPath(drop, color, style = Stroke(width))
            }
            OrdoGlyph.Eye -> {
                path(.08f to .5f, .31f to .27f, .69f to .27f, .92f to .5f, .69f to .73f, .31f to .73f, .08f to .5f)
                ring(.5f, .5f, .13f)
            }
            OrdoGlyph.Pressure -> {
                drawArc(color, 180f, 180f, false, p(.13f, .26f), Size(size.width * .74f, size.height * .74f), style = Stroke(width))
                line(.5f, .63f, .68f, .43f); line(.13f, .64f, .87f, .64f)
            }
            OrdoGlyph.Palette -> for (x in listOf(.23f, .5f, .77f)) line(x, .15f, x, .85f)
            OrdoGlyph.Close -> { line(.25f, .25f, .75f, .75f); line(.75f, .25f, .25f, .75f) }
            OrdoGlyph.Plus -> { line(.2f, .5f, .8f, .5f); line(.5f, .2f, .5f, .8f) }
            OrdoGlyph.Import, OrdoGlyph.Export -> {
                val y = if (glyph == OrdoGlyph.Import) .69f else .14f
                val delta = if (glyph == OrdoGlyph.Import) -.22f else .22f
                line(.5f, .15f, .5f, .68f)
                path(.27f to y + delta, .5f to y, .73f to y + delta)
                path(.15f to .74f, .15f to .88f, .85f to .88f, .85f to .74f)
            }
        }
    }
}
