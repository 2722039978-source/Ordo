package com.ordo.app.widget

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.ordo.app.MainActivity
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.designsystem.ContrastPolarityEngine
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.domain.WeatherVector
import com.ordo.app.core.shader.AtmosphericOptics
import com.ordo.app.feature.shell.OrdoMode
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Composable
internal fun WidgetFrame(poster: WidgetPoster, mode: OrdoMode, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val size = LocalSize.current
    val density = context.resources.displayMetrics.density
    val spec = ArtworkSpec(
        (size.width.value * density).roundToInt().coerceAtLeast(1),
        (size.height.value * density).roundToInt().coerceAtLeast(1),
        density, poster.settings.palette, poster.settings.operator, poster.settings.cellDp, poster.phase, poster.weatherVector,
    )
    val artwork by produceState<Bitmap?>(WidgetArtworkCache.peek(spec), spec) {
        value = WidgetArtworkCache.load(spec)
    }
    val intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(MainActivity.ModeExtra, mode.name)
    val background = GlanceModifier.fillMaxSize()
        .appWidgetBackground()
        .background(ColorProvider(spec.palette.stops.first()))
        .clickable(actionStartActivity(intent))
    val adjusted = if (Build.VERSION.SDK_INT >= 31) {
        background.cornerRadius(android.R.dimen.system_app_widget_background_radius)
    } else {
        background
    }
    Box(adjusted) {
        artwork?.let { bitmap ->
            Image(
                ImageProvider(bitmap), contentDescription = null, modifier = GlanceModifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
            )
        }
        content()
    }
}

internal data class WidgetBand(val ink: Color, val wash: Color)

internal fun WidgetPoster.bandAt(y: Float): WidgetBand {
    val stop = AtmosphericOptics.spectrumPosition(0.5f, y, phase)
    val background = ContrastPolarityEngine.sample(settings.palette, stop).luminance()
    val dark = ContrastPolarityEngine.darkInk
    val light = ContrastPolarityEngine.lightInk
    val darkContrast = (background + 0.05f) / (dark.luminance() + 0.05f)
    val lightContrast = (light.luminance() + 0.05f) / (background + 0.05f)
    return if (darkContrast >= lightContrast) WidgetBand(dark, light.copy(alpha = 0.48f))
    else WidgetBand(light, dark.copy(alpha = 0.48f))
}

internal fun GlanceModifier.band(band: WidgetBand): GlanceModifier = background(ColorProvider(band.wash))

internal fun labelStyle(ink: Color, size: Int, mono: Boolean = false, bold: Boolean = false): TextStyle =
    TextStyle(
        color = ColorProvider(ink),
        fontSize = size.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif,
    )

@Composable
internal fun WidgetLabel(
    text: String,
    ink: Color,
    size: Int,
    modifier: GlanceModifier = GlanceModifier,
    mono: Boolean = false,
    bold: Boolean = false,
    maxLines: Int = 1,
) = Text(text, modifier = modifier, style = labelStyle(ink, size, mono, bold), maxLines = maxLines)

private data class ArtworkSpec(
    val width: Int,
    val height: Int,
    val density: Float,
    val palette: AtmosphericPalette,
    val operator: FieldOperator,
    val cellDp: Int,
    val phase: Float,
    val weather: WeatherVector,
)

private object WidgetArtworkCache {
    private val cache = object : LruCache<ArtworkSpec, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: ArtworkSpec, value: Bitmap): Int = value.allocationByteCount
    }
    private val mutex = Mutex()

    fun peek(spec: ArtworkSpec): Bitmap? = cache.get(spec)

    suspend fun load(spec: ArtworkSpec): Bitmap = withContext(Dispatchers.Default) {
        mutex.withLock {
            cache.get(spec) ?: WidgetArtworkRenderer.render(
                spec.width, spec.height, spec.density, spec.palette, spec.operator, spec.cellDp, spec.phase, spec.weather,
            ).also { cache.put(spec, it) }
        }
    }
}
