package com.example.data.firebase

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties

enum class PredictionStatus {
    PENDING,
    WON,
    LOST,
    VOID;

    companion object {
        fun fromRaw(raw: String?): PredictionStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

@Keep
@IgnoreExtraProperties
data class PredictionLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val matchId: String = "",
    val matchTitle: String = "",
    val competitionName: String = "",
    val minute: Long = 0L,
    val market: String = "",
    val selection: String = "",
    val modelProbability: Double = 0.0,
    val decimalOdds: Double? = null,
    val expectedValue: Double? = null,
    val methodology: String = "",
    val status: String = PredictionStatus.PENDING.name,
    val outcome: Long? = null,
    val brierContribution: Double? = null,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun statusEnum(): PredictionStatus = PredictionStatus.fromRaw(status)

    fun toCreateMap(ownerUid: String): Map<String, Any> {
        val safeMinute = minute.coerceIn(0L, 130L)
        val safeProb = modelProbability.coerceIn(0.0, 1.0)
        val safeOdds = decimalOdds?.takeIf { it in 1.01..1000.0 }
        val safeEv = expectedValue?.takeIf { it in -1.0..50.0 }
        return mapOf(
            "userId" to ownerUid,
            "matchId" to matchId.take(64).ifBlank { "match_unknown" },
            "matchTitle" to matchTitle.take(120).ifBlank { "Partido" },
            "competitionName" to competitionName.take(80).ifBlank { "Competición" },
            "minute" to safeMinute,
            "market" to market.take(64).ifBlank { "MARKET" },
            "selection" to selection.take(80).ifBlank { "Selección" },
            "modelProbability" to safeProb,
            "decimalOdds" to safeOdds,
            "expectedValue" to safeEv,
            "methodology" to methodology.take(120).ifBlank { "Modelo Estadístico" },
            "status" to PredictionStatus.PENDING.name,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }.mapValues { it.value!! }
    }
}

@Keep
@IgnoreExtraProperties
data class TrackedMatch(
    @DocumentId val id: String = "",
    val userId: String = "",
    val matchId: String = "",
    val competitionId: String = "",
    val homeTeam: String = "",
    val awayTeam: String = "",
    val notes: String? = null,
    val alertsEnabled: Boolean = true,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun toCreateMap(ownerUid: String): Map<String, Any> {
        val safeMatchId = sanitizeFirestoreId(matchId)
        return mapOf(
            "userId" to ownerUid,
            "matchId" to safeMatchId.take(64),
            "competitionId" to competitionId.take(64).ifBlank { "general" },
            "homeTeam" to homeTeam.take(80).ifBlank { "Local" },
            "awayTeam" to awayTeam.take(80).ifBlank { "Visitante" },
            "notes" to notes?.take(300),
            "alertsEnabled" to alertsEnabled,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }.mapValues { it.value!! }
    }
}

fun sanitizeFirestoreId(raw: String): String {
    val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
    return cleaned.take(128).ifBlank { "item_0" }
}
