package com.example.et

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.max
import kotlin.math.max
import androidx.compose.runtime.LaunchedEffect

/**
 * Gráfica de onda PPG en tiempo real.
 *
 * Muestra los últimos [maxPoints] valores de la señal de rojo como
 * una línea suave que recuerda a un monitor de hospital.
 *
 * La onda se auto-escala entre el mínimo y máximo de los puntos visibles
 * para que las pulsaciones se vean claramente independientemente del
 * brillo absoluto del flash.
 *
 * @param waveData Lista de valores de rojo para dibujar
 * @param maxPoints Máximo de puntos visibles en la gráfica (ventana deslizante)
 * @param lineColor Color de la línea de la onda
 * @param glowColor Color del resplandor debajo de la onda
 */
@Composable
fun PpgWaveform(
    waveData: List<Float>,
    maxPoints: Int = 120, // Lo dejamos como referencia visual mínima de puntos base por pantalla
    lineColor: Color = Color(0xFFFF4444),
    glowColor: Color = Color(0xFFFF4444),
    modifier: Modifier = Modifier
) {
    // Tomamos solo los últimos maxPoints para que se comporte como un osciloscopio fluido y no exceda límites de canvas
    val displayData = if (waveData.size > maxPoints) waveData.takeLast(maxPoints) else waveData

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0D1117))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        ) {
            if (displayData.size < 2) return@Canvas

            val canvasWidth = size.width
            val canvasHeight = size.height

            // Auto-escalar entre min y max con un poco de margen
            val minVal = displayData.minOrNull() ?: 0f
            val maxVal = displayData.maxOrNull() ?: 1f
            val range = (maxVal - minVal).coerceAtLeast(1f)
            val padding = range * 0.1f

            val effectiveMin = minVal - padding
            val effectiveMax = maxVal + padding
            val effectiveRange = effectiveMax - effectiveMin

            // Calcular posiciones de los puntos
            val stepX = canvasWidth / (displayData.size - 1).toFloat().coerceAtLeast(1f)

            // Construir la línea de la onda
            val linePath = Path()
            // Construir el área de relleno (glow debajo de la curva)
            val fillPath = Path()

            displayData.forEachIndexed { index, value ->
                val x = index * stepX
                val normalizedY = (value - effectiveMin) / effectiveRange
                val y = canvasHeight - (normalizedY * canvasHeight)

                if (index == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, canvasHeight)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }

            // Cerrar el path de relleno
            val lastX = (displayData.size - 1) * stepX
            fillPath.lineTo(lastX, canvasHeight)
            fillPath.close()

            // Dibujar el resplandor (gradiente debajo de la onda)
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        glowColor.copy(alpha = 0.25f),
                        glowColor.copy(alpha = 0.05f),
                        Color.Transparent
                    )
                )
            )

            // Dibujar la línea de la onda
            drawPath(
                path = linePath,
                color = lineColor,
                style = Stroke(
                    width = 3f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // Dibujar el punto actual (último valor) como un círculo brillante
            if (displayData.isNotEmpty()) {
                val lastValue = displayData.last()
                val lastNormalizedY = (lastValue - effectiveMin) / effectiveRange
                val lastY = canvasHeight - (lastNormalizedY * canvasHeight)

                // Resplandor del punto
                drawCircle(
                    color = lineColor.copy(alpha = 0.3f),
                    radius = 10f,
                    center = Offset(lastX, lastY)
                )
                // Punto sólido
                drawCircle(
                    color = lineColor,
                    radius = 5f,
                    center = Offset(lastX, lastY)
                )
            }

            // Líneas de cuadrícula horizontales sutiles
            val gridLines = 3
            for (i in 1..gridLines) {
                val gridY = canvasHeight * i / (gridLines + 1)
                drawLine(
                    color = Color(0xFF21262D),
                    start = Offset(0f, gridY),
                    end = Offset(canvasWidth, gridY),
                    strokeWidth = 1f
                )
            }
        }
    }
}
