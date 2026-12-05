package com.ordo.app.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.toArgb
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.domain.WeatherVector
import com.ordo.app.core.shader.AtmosphericOptics
import com.ordo.app.core.shader.CanvasFieldRenderer
import com.ordo.app.core.shader.DigitAtlas
import com.ordo.app.core.shader.FieldFrame

/** Deterministic launcher poster in the pixel size derived from the widget's LocalSize. */
object WidgetArtworkRenderer {
    fun render(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        palette: AtmosphericPalette,
        operator: FieldOperator = palette.defaultOperator,
        cellDp: Int = palette.defaultCellDp,
        timePhase: Float = AtmosphericOptics.NeutralTimePhase,
        weather: WeatherVector = WeatherVector.CLEAR,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val scale = if (density.isFinite() && density > 0f) density else 1f
        val frame = FieldFrame().apply {
            width = bitmap.width.toFloat()
            height = bitmap.height.toFloat()
            colors = IntArray(5) { palette.stops[it].toArgb() }
            this.operator = operator
            this.weather = weather
            this.timePhase = timePhase
            cellPx = (cellDp * scale).coerceAtLeast(1f)
        }
        CanvasFieldRenderer(DigitAtlas.forDensity(scale)).draw(Canvas(bitmap), frame)
        return bitmap
    }
}
