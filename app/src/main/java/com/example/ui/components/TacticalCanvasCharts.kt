package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.domain.model.CalibrationBucket
import com.example.domain.model.MatchTimePoint
import com.example.ui.theme.*

@Composable
fun PressureTimelineChart(
    points: List<MatchTimePoint>,
    homeLabel: String,
    awayLabel: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = TacticalCard
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Presión Territorial en Vivo", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("● $homeLabel", style = MaterialTheme.typography.labelSmall, color = NeonPitchGreen)
                    Text("● $awayLabel", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            if (points.size < 2) {
                Text(
                    text = "Recopilando puntos minuto a minuto reales. Se requieren al menos 2 actualizaciones en vivo para trazar la curva.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText
                )
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
                    val w = size.width
                    val h = size.height
                    val minMin = points.first().minute.toFloat()
                    val maxMin = (points.last().minute.toFloat()).coerceAtLeast(minMin + 1f)

                    // Línea media 50%
                    drawLine(
                        color = SubtleBorder,
                        start = Offset(0f, h * 0.5f),
                        end = Offset(w, h * 0.5f),
                        strokeWidth = 1.5f
                    )

                    val homePath = Path()
                    val awayPath = Path()
                    points.forEachIndexed { idx, pt ->
                        val x = ((pt.minute - minMin) / (maxMin - minMin)) * w
                        val yH = h - ((pt.homePressureIndex / 100f).coerceIn(0f, 1f) * h)
                        val yA = h - ((pt.awayPressureIndex / 100f).coerceIn(0f, 1f) * h)
                        if (idx == 0) {
                            homePath.moveTo(x, yH)
                            awayPath.moveTo(x, yA)
                        } else {
                            homePath.lineTo(x, yH)
                            awayPath.lineTo(x, yA)
                        }
                    }
                    drawPath(homePath, color = NeonPitchGreen, style = Stroke(width = 4f, cap = StrokeCap.Round))
                    drawPath(awayPath, color = ElectricCyan, style = Stroke(width = 4f, cap = StrokeCap.Round))
                }
            }
        }
    }
}

@Composable
fun CumulativeEvolutionChart(
    title: String,
    points: List<MatchTimePoint>,
    homeValueSelector: (MatchTimePoint) -> Int,
    awayValueSelector: (MatchTimePoint) -> Int,
    homeLabel: String,
    awayLabel: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = TacticalCard
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("● $homeLabel", style = MaterialTheme.typography.labelSmall, color = NeonPitchGreen)
                    Text("● $awayLabel", style = MaterialTheme.typography.labelSmall, color = AmberAlert)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            if (points.size < 2) {
                Text(
                    text = "Evolución temporal disponible tras al menos 2 capturas reales en vivo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText
                )
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                ) {
                    val w = size.width
                    val h = size.height
                    val minMin = points.first().minute.toFloat()
                    val maxMin = points.last().minute.toFloat().coerceAtLeast(minMin + 1f)
                    val maxVal = points.maxOf { maxOf(homeValueSelector(it), awayValueSelector(it)) }
                        .coerceAtLeast(1).toFloat()

                    val hPath = Path()
                    val aPath = Path()
                    points.forEachIndexed { idx, pt ->
                        val x = ((pt.minute - minMin) / (maxMin - minMin)) * w
                        val yH = h - (homeValueSelector(pt) / maxVal) * (h - 12f) - 6f
                        val yA = h - (awayValueSelector(pt) / maxVal) * (h - 12f) - 6f
                        if (idx == 0) {
                            hPath.moveTo(x, yH)
                            aPath.moveTo(x, yA)
                        } else {
                            hPath.lineTo(x, yH)
                            aPath.lineTo(x, yA)
                        }
                    }
                    drawPath(hPath, color = NeonPitchGreen, style = Stroke(width = 3.5f, cap = StrokeCap.Round))
                    drawPath(aPath, color = AmberAlert, style = Stroke(width = 3.5f, cap = StrokeCap.Round))
                }
            }
        }
    }
}

@Composable
fun CalibrationCurveChart(
    buckets: List<CalibrationBucket>,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = TacticalCard
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "Curva de Calibración (Modelo vs Real)",
                style = MaterialTheme.typography.titleMedium,
                color = CrispWhite
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Diagonal punteada = calibración perfecta • Puntos verdes = tasa real observada",
                style = MaterialTheme.typography.bodySmall,
                color = SlateText
            )
            Spacer(modifier = Modifier.height(12.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
            ) {
                val w = size.width
                val h = size.height
                val pad = 16f
                val plotW = w - pad * 2
                val plotH = h - pad * 2

                // Ejes
                drawLine(SubtleBorder, Offset(pad, h - pad), Offset(w - pad, h - pad), 2f)
                drawLine(SubtleBorder, Offset(pad, pad), Offset(pad, h - pad), 2f)

                // Diagonal ideal y = x
                drawLine(
                    color = MutedSlate.copy(alpha = 0.6f),
                    start = Offset(pad, h - pad),
                    end = Offset(w - pad, pad),
                    strokeWidth = 2f
                )

                val validBuckets = buckets.filter { it.sampleCount > 0 }
                if (validBuckets.isNotEmpty()) {
                    val path = Path()
                    validBuckets.forEachIndexed { idx, b ->
                        val x = pad + (b.midpointProb.toFloat().coerceIn(0f, 1f) * plotW)
                        val y = (h - pad) - (b.actualHitRate.toFloat().coerceIn(0f, 1f) * plotH)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        drawCircle(color = NeonPitchGreen, radius = 7f, center = Offset(x, y))
                    }
                    if (validBuckets.size > 1) {
                        drawPath(path, color = NeonPitchGreen, style = Stroke(width = 3f))
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                buckets.forEach { b ->
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text(b.label, style = MaterialTheme.typography.labelSmall, color = SlateText)
                        Text(
                            text = if (b.sampleCount > 0) "${(b.actualHitRate * 100).toInt()}% (n=${b.sampleCount})" else "n=0",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (b.sampleCount > 0) NeonPitchGreen else MutedSlate
                        )
                    }
                }
            }
        }
    }
}
