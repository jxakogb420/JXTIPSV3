package com.example.data.ai

import android.util.Log
import com.example.domain.model.MarketAnalysis
import com.example.domain.model.MatchSnapshot
import com.example.domain.model.MomentumAlert
import com.example.domain.model.RadarPrediction
import com.example.domain.model.ValueBetOpportunity
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import kotlin.math.roundToInt

sealed interface AiInsightState {
    data object Idle : AiInsightState
    data object Loading : AiInsightState
    data class Streaming(val text: String) : AiInsightState
    data class Success(val text: String) : AiInsightState
    data class Error(val message: String) : AiInsightState
}

class GeminiTacticalAssistant {

    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash"
        )
    }

    fun streamMatchInterpretation(
        match: MatchSnapshot,
        radarPredictions: List<RadarPrediction>,
        markets: List<MarketAnalysis>,
        valueBets: List<ValueBetOpportunity>,
        alerts: List<MomentumAlert>
    ): Flow<AiInsightState> = flow {
        emit(AiInsightState.Loading)
        val prompt = buildGroundedPrompt(match, radarPredictions, markets, valueBets, alerts)
        val accumulated = StringBuilder()
        try {
            withTimeout(60_000L) {
                model.generateContentStream(prompt).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    accumulated.append(piece)
                    if (accumulated.isNotBlank()) {
                        emit(AiInsightState.Streaming(accumulated.toString()))
                    }
                }
            }
            if (accumulated.isNotBlank()) {
                emit(AiInsightState.Success(accumulated.toString()))
            } else {
                emit(AiInsightState.Error("El asistente Gemini devolvió una respuesta vacía."))
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini streaming timed out", e)
            emit(AiInsightState.Error("Tiempo de espera agotado (60s) al consultar Gemini."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini AI Logic failure", e)
            emit(AiInsightState.Error(e.localizedMessage ?: "Error al interpretar estadísticas con Gemini."))
        }
    }

    private fun buildGroundedPrompt(
        match: MatchSnapshot,
        radarPredictions: List<RadarPrediction>,
        markets: List<MarketAnalysis>,
        valueBets: List<ValueBetOpportunity>,
        alerts: List<MomentumAlert>
    ): String {
        val topRadar = radarPredictions.take(4).joinToString("\n") { p ->
            "- ${p.eventType.label}: ${(p.probability * 100).roundToInt()}% (Equipo: ${p.favoredSide.label}, Ventana: ${p.window.label}, Confianza: ${p.confidence.label}, Modelo: ${p.methodology})"
        }
        val topMarkets = markets.take(6).joinToString("\n") { m ->
            "- ${m.marketName} (${m.selection}): ${(m.modelProbability * 100).roundToInt()}% | Cuota justa: ${"%.2f".format(m.fairOdds)}"
        }
        val vbSummary = if (valueBets.isEmpty()) {
            "SIN CUOTAS DISPONIBLES desde proveedor externo."
        } else {
            valueBets.joinToString("\n") { vb ->
                "- ${vb.marketName} (${vb.selection}): Cuota ${vb.realDecimalOdds}, EV=${(vb.expectedValue * 100).roundToInt()}%, Estado=${vb.statusLabel}"
            }
        }
        val alertsText = if (alerts.isEmpty()) "Ninguna alerta de ritmo activa." else alerts.joinToString("\n") { "- ${it.title}: ${it.description}" }
        val missingText = if (match.missingMetrics.isEmpty()) "Ninguna." else match.missingMetrics.joinToString(", ")

        return """
Eres el analista táctico y cuantitativo de FOOTBALL RADAR AI.
Reglas estrictas:
1. Interpreta EXCLUSIVAMENTE los datos reales y las probabilidades calculadas por nuestros modelos matemáticos que se listan abajo.
2. NUNCA inventes estadísticas, goles, córners, xG ni cuotas que no estén presentes.
3. Si faltan métricas, menciona explícitamente esa limitación con rigor.
4. No asegures certezas: habla siempre en términos probabilísticos y responde en español profesional en 3 bloques breves: (1) Lectura táctica actual, (2) Evento más probable y justificación matemática, (3) Riesgos y datos faltantes.

PARTIDO: ${match.homeTeamName} vs ${match.awayTeamName} (${match.competition.name} - ${match.roundOrMatchday})
ESTADO: ${match.status.label} | MINUTO: ${match.clockDisplay} | MARCADOR: ${match.homeScore ?: "-"} - ${match.awayScore ?: "-"}
FUENTE DE DATOS: ${match.dataSource.label}
ESTADÍSTICAS MEDIDAS:
- Posesión: ${match.statsHome.possessionPct ?: "N/D"}% vs ${match.statsAway.possessionPct ?: "N/D"}%
- Remates totales: ${match.statsHome.shotsTotal ?: "N/D"} vs ${match.statsAway.shotsTotal ?: "N/D"}
- Remates a puerta: ${match.statsHome.shotsOnTarget ?: "N/D"} vs ${match.statsAway.shotsOnTarget ?: "N/D"}
- Córners: ${match.statsHome.cornersTotal ?: "N/D"} vs ${match.statsAway.cornersTotal ?: "N/D"}
- Faltas: ${match.statsHome.fouls ?: "N/D"} vs ${match.statsAway.fouls ?: "N/D"}
- Tarjetas amarillas/rojas: ${match.statsHome.yellowCards ?: 0}/${match.statsHome.redCards ?: 0} vs ${match.statsAway.yellowCards ?: 0}/${match.statsAway.redCards ?: 0}
- xG: ${match.statsHome.expectedGoals ?: "No provisto"} vs ${match.statsAway.expectedGoals ?: "No provisto"}

MÉTRICAS FALTANTES EN LA FUENTE: $missingText

RADAR PREDICTIVO EN VIVO:
$topRadar

MERCADOS EVALUADOS:
$topMarkets

VALUE BETS:
$vbSummary

ALERTAS DE CAMBIO DE RITMO:
$alertsText
        """.trimIndent()
    }

    private companion object {
        const val TAG = "GeminiTactical"
    }
}
