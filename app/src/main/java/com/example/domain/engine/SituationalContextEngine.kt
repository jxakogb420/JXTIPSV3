package com.example.domain.engine

import com.example.domain.model.*
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

object SituationalContextEngine {

    private val rivalryPairs = listOf(
        listOf("real madrid") to listOf("barcelona"),
        listOf("real madrid") to listOf("atletico"),
        listOf("barcelona") to listOf("espanyol"),
        listOf("sevilla") to listOf("betis"),
        listOf("athletic") to listOf("real sociedad"),
        listOf("arsenal") to listOf("tottenham"),
        listOf("liverpool") to listOf("everton", "manchester united"),
        listOf("manchester united") to listOf("manchester city"),
        listOf("chelsea") to listOf("arsenal", "tottenham"),
        listOf("inter", "internazionale") to listOf("milan", "ac milan", "juventus"),
        listOf("roma") to listOf("lazio"),
        listOf("bayern") to listOf("dortmund"),
        listOf("psg", "paris saint") to listOf("marseille"),
        listOf("ajax") to listOf("feyenoord", "psv"),
        listOf("benfica") to listOf("porto", "sporting"),
        listOf("celtic") to listOf("rangers"),
        listOf("boca") to listOf("river"),
        listOf("flamengo") to listOf("fluminense", "vasco", "palmeiras"),
        listOf("colo-colo", "colo colo") to listOf("universidad de chile", "u. de chile", "universidad catolica"),
        listOf("america") to listOf("guadalajara", "chivas", "cruz azul", "pumas")
    )

    private fun detectDerbyOrRivalry(match: MatchSnapshot): Boolean {
        val h = match.homeTeamName.lowercase(Locale.ROOT)
        val a = match.awayTeamName.lowercase(Locale.ROOT)
        for ((g1, g2) in rivalryPairs) {
            val h1 = g1.any { h.contains(it) }
            val a2 = g2.any { a.contains(it) }
            val h2 = g2.any { h.contains(it) }
            val a1 = g1.any { a.contains(it) }
            if ((h1 && a2) || (h2 && a1)) return true
        }
        val city = match.venueContext?.city?.lowercase(Locale.ROOT)
        return !city.isNullOrBlank() && h.contains(city) && a.contains(city)
    }

    private data class FormSummary(
        val label: String,
        val attackMod: Double,
        val defenseMod: Double,
        val highCards: Boolean
    )

    private fun analyzeFormProfile(
        shortName: String,
        profile: TeamHistoricalProfile?,
        isHomeTeam: Boolean,
        record: SeasonRecord?
    ): FormSummary {
        if (profile == null || profile.sampleSize == 0) {
            if (record != null) {
                val played = record.wins + record.draws + record.losses
                val ppg = if (played > 0) (record.wins * 3.0 + record.draws) / played else 0.0
                val attackMod = (1.0 + (ppg - 1.35) * 0.08).coerceIn(0.90, 1.12)
                return FormSummary(
                    label = "Récord ${record.wins}G-${record.draws}E-${record.losses}P (${fmt2(ppg)} pts/p)",
                    attackMod = attackMod,
                    defenseMod = 1.0,
                    highCards = false
                )
            }
            return FormSummary(
                label = "Sin historial reciente para $shortName",
                attackMod = 1.0,
                defenseMod = 1.0,
                highCards = false
            )
        }

        val last5 = profile.matches.take(5)
        val w5 = last5.count { it.goalsFor > it.goalsAgainst }
        val d5 = last5.count { it.goalsFor == it.goalsAgainst }
        val l5 = last5.size - w5 - d5
        val recentFor = profile.last5AvgGoalsFor ?: profile.avgGoalsFor
        val recentAg = profile.last5AvgGoalsAgainst ?: profile.avgGoalsAgainst
        val splitFor = if (isHomeTeam) profile.homeAvgGoalsFor else profile.awayAvgGoalsFor
        val splitStr = splitFor?.let { " • ${if (isHomeTeam) "Local" else "Visita"}: ${fmt1(it)} GF/p" }.orEmpty()

        val formDelta = recentFor - profile.avgGoalsFor
        val defDelta = recentAg - profile.avgGoalsAgainst
        val attackMod = (1.0 + formDelta * 0.14).coerceIn(0.86, 1.18)
        val defenseMod = (1.0 + defDelta * 0.12).coerceIn(0.86, 1.18)

        return FormSummary(
            label = "Últ.${last5.size}P: ${w5}G-${d5}E-${l5}P • ${fmt1(recentFor)} GF / ${fmt1(recentAg)} GC$splitStr",
            attackMod = attackMod,
            defenseMod = defenseMod,
            highCards = (profile.avgCards ?: 0.0) >= 2.3
        )
    }

    private data class ScheduleEval(
        val label: String,
        val fatigueMult: Double,
        val logitShift: Double,
        val restDays: Double?,
        val rotationRisk: Boolean
    )

    private fun evaluateSchedule(
        match: MatchSnapshot,
        profile: TeamHistoricalProfile?,
        nowMs: Long
    ): ScheduleEval {
        val refMs = if (match.startTimeEpochMs > 0L) match.startTimeEpochMs else nowMs
        val restDays = profile?.matches
            ?.mapNotNull { m ->
                val ep = m.eventEpochMs ?: parseIsoMillisOrNull(m.dateIso)
                ep?.takeIf { it < refMs - 6 * 3_600_000L }
            }
            ?.maxOrNull()
            ?.let { (refMs - it) / 86_400_000.0 }

        val nextCup = profile?.upcomingFixtures?.firstOrNull {
            it.isHigherPriorityCup && it.dateEpochMs > refMs && (it.dateEpochMs - refMs) <= 4.5 * 86_400_000.0
        }

        var mult = 1.0
        var shift = 0.0
        val notes = mutableListOf<String>()
        if (restDays != null) {
            notes += "${fmt1(restDays)}d descanso"
            if (restDays < 3.2) {
                mult *= 0.94
                shift -= 0.12
            } else if (restDays >= 6.0) {
                mult *= 1.02
                shift += 0.04
            }
        }
        if (nextCup != null) {
            mult *= 0.95
            shift -= 0.10
            notes += "riesgo de rotación por ${nextCup.competitionName}"
        }

        return ScheduleEval(
            label = if (notes.isNotEmpty()) notes.joinToString(" • ") else "Calendario estándar / N/D",
            fatigueMult = mult,
            logitShift = shift,
            restDays = restDays,
            rotationRisk = nextCup != null
        )
    }

    private data class AvailEval(
        val label: String,
        val ownAtkMod: Double,
        val oppGoalsMod: Double,
        val cornersBoost: Double,
        val shotsMod: Double,
        val cardsBoost: Double
    )

    private fun evaluateAvailability(
        shortName: String,
        avail: TeamAvailabilityContext?
    ): AvailEval {
        if (avail == null) {
            return AvailEval("$shortName: sin bajas/once confirmado", 1.0, 1.0, 1.0, 1.0, 1.0)
        }
        val atkOut = avail.absences.count { it.position == AbsencePosition.ATTACK }
        val defOut = avail.absences.count { it.position == AbsencePosition.DEFENSE || it.position == AbsencePosition.GOALKEEPER }
        val lineStr = if (avail.lineupConfirmed) {
            "XI confirmado${avail.confirmedFormation?.let { " ($it)" }.orEmpty()}"
        } else {
            "XI pendiente"
        }
        val label = "$shortName: $lineStr${if (avail.absences.isNotEmpty()) ", ${avail.absences.size} bajas" else ""}"

        return AvailEval(
            label = label,
            ownAtkMod = (1.0 - atkOut * 0.065).coerceIn(0.80, 1.0),
            oppGoalsMod = (1.0 + defOut * 0.07).coerceIn(1.0, 1.24),
            cornersBoost = (1.0 + defOut * 0.035).coerceIn(1.0, 1.12),
            shotsMod = (1.0 - atkOut * 0.055 + defOut * 0.02).coerceIn(0.82, 1.10),
            cardsBoost = (1.0 + defOut * 0.04).coerceIn(1.0, 1.14)
        )
    }

    fun evaluateMatchContext(
        match: MatchSnapshot,
        homeHistory: TeamHistoricalProfile? = null,
        awayHistory: TeamHistoricalProfile? = null,
        nowMs: Long = System.currentTimeMillis()
    ): MatchContextReport {
        val isDerby = detectDerbyOrRivalry(match)
        val tier = match.competition.tier

        val koLabel = if (match.isKnockout) "Eliminatoria directa" else "Liga / Fase regular"
        val rankStr = if (match.homeLeagueRank != null && match.awayLeagueRank != null) {
            " • Posiciones ${match.homeLeagueRank}º vs ${match.awayLeagueRank}º"
        } else ""
        val competitionProfileLabel = "${match.competition.name} ($koLabel)$rankStr"
        val compMult = when {
            tier == CompetitionTier.EUROPEAN_CLUB || tier == CompetitionTier.INTERNATIONAL_CUP -> 1.04
            tier == CompetitionTier.DOMESTIC_CUP && match.isKnockout -> 0.96
            else -> 1.0
        }

        val homeForm = analyzeFormProfile(match.homeShortName, homeHistory, true, match.homeRecord)
        val awayForm = analyzeFormProfile(match.awayShortName, awayHistory, false, match.awayRecord)

        val venueBits = buildList {
            match.venueName?.let { add(it) }
            match.venueContext?.city?.let { add(it) }
            when (match.venueContext?.isArtificialTurf) {
                true -> add("Césped artificial")
                false -> add("Césped natural")
                null -> Unit
            }
            match.venueContext?.attendance?.let { add("$it esp.") }
            match.venueContext?.weatherNote?.let { add(it) }
        }
        val venueHomeAdvantageLabel = if (venueBits.isNotEmpty()) venueBits.joinToString(" • ") else "Estadio / condiciones no confirmadas"

        val refereeSummaryLabel = match.referee?.let { ref ->
            "${ref.name}${ref.avgCardsPerMatch?.let { " (${fmt2(it)} tarj/p)" }.orEmpty()}"
        } ?: "Árbitro no confirmado por el feed"

        val hAvail = evaluateAvailability(match.homeShortName, match.homeAvailability)
        val aAvail = evaluateAvailability(match.awayShortName, match.awayAvailability)
        val lineupsAvailabilityLabel = when {
            match.homeAvailability != null || match.awayAvailability != null -> "${hAvail.label} | ${aAvail.label}"
            !match.absencesNote.isNullOrBlank() -> match.absencesNote
            else -> "Alineaciones y bajas aún no publicadas"
        }

        val tacticalMatchupLabel = when {
            match.statsHome.possessionPct != null && match.statsAway.possessionPct != null ->
                "Posesión ${match.statsHome.possessionPct}%-${match.statsAway.possessionPct}% • Remates ${match.statsHome.shotsTotal ?: 0}-${match.statsAway.shotsTotal ?: 0}"
            homeHistory?.avgShotsOnTarget != null && awayHistory?.avgShotsOnTarget != null ->
                "Puntería previa: ${fmt1(homeHistory.avgShotsOnTarget)} vs ${fmt1(awayHistory.avgShotsOnTarget)} a puerta/p"
            !match.headToHeadSummary.isNullOrBlank() -> match.headToHeadSummary
            else -> "Balance táctico sujeto a apertura del encuentro"
        }

        val hSched = evaluateSchedule(match, homeHistory, nowMs)
        val aSched = evaluateSchedule(match, awayHistory, nowMs)
        val scheduleFatigueLabel = "${match.homeShortName}: ${hSched.label} | ${match.awayShortName}: ${aSched.label}"

        val specialBits = buildList {
            if (isDerby) add("Derbi / Rivalidad directa")
            match.tieAggregateNote?.let { add(it) }
            if (match.isKnockout) add("Cruce eliminatorio decisivo")
        }
        val specialContextLabel = if (specialBits.isNotEmpty()) specialBits.joinToString(" • ") else "Partido regular"

        val goalsHomeMult = (homeForm.attackMod * awayForm.defenseMod * hAvail.ownAtkMod * aAvail.oppGoalsMod * hSched.fatigueMult * compMult).coerceIn(0.75, 1.32)
        val goalsAwayMult = (awayForm.attackMod * homeForm.defenseMod * aAvail.ownAtkMod * hAvail.oppGoalsMod * aSched.fatigueMult * compMult).coerceIn(0.75, 1.32)
        val cornersMult = ((hAvail.cornersBoost + aAvail.cornersBoost - 1.0) * (if (isDerby) 1.04 else 1.0)).coerceIn(0.90, 1.20)
        val shotsMult = (((hAvail.shotsMod + aAvail.shotsMod) / 2.0) * (if (isDerby) 1.04 else 1.0)).coerceIn(0.82, 1.18)

        val liveFoulsTotal = (match.statsHome.fouls ?: 0) + (match.statsAway.fouls ?: 0)
        val hasHighFriction = isDerby || match.isKnockout || homeForm.highCards || awayForm.highCards || liveFoulsTotal >= 16 || hAvail.cardsBoost > 1.0 || aAvail.cardsBoost > 1.0

        val riskWarnings = mutableListOf<String>()
        val cardsDrivers = mutableListOf<String>()
        var cardsMult = hAvail.cardsBoost * aAvail.cardsBoost
        if (isDerby) {
            cardsMult *= 1.15
            cardsDrivers += "Derbi/rivalidad directa eleva fricción e intensidad"
        }
        if (match.isKnockout) {
            cardsMult *= 1.08
            cardsDrivers += "Cruce eliminatorio eleva tensión táctica"
        }
        if (homeForm.highCards || awayForm.highCards) {
            cardsMult *= 1.08
            cardsDrivers += "Historial disciplinario elevado en los equipos"
        }
        match.referee?.avgCardsPerMatch?.let { avgRef ->
            if (avgRef >= 4.8 && !hasHighFriction) {
                riskWarnings += "Árbitro estricto (${fmt1(avgRef)} tarj/p) sin alta fricción previa confirmada"
                cardsMult *= 1.02
            } else {
                val ratio = (avgRef / 4.2).coerceIn(0.82, 1.25)
                cardsMult *= ratio
                cardsDrivers += "Árbitro ${match.referee.name}: ${fmt2(avgRef)} tarj/p"
            }
        }
        cardsMult = cardsMult.coerceIn(0.82, 1.35)

        val relevantDrivers = buildList {
            if (isDerby) add("Factor Derbi/Rivalidad: mayor intensidad en duelos, faltas y tarjetas.")
            match.tieAggregateNote?.let { add("Serie eliminatoria: $it.") }
            if (homeHistory != null && awayHistory != null) {
                add("Forma reciente: ${match.homeShortName} (${fmt1(homeHistory.last5AvgGoalsFor ?: homeHistory.avgGoalsFor)} GF/p) vs ${match.awayShortName} (${fmt1(awayHistory.last5AvgGoalsFor ?: awayHistory.avgGoalsFor)} GF/p).")
            }
            if (hSched.rotationRisk || aSched.rotationRisk) {
                add("Riesgo de rotación por compromiso prioritario inmediato.")
            }
            match.headToHeadSummary?.let { add(it) }
        }

        val missingNotes = buildList {
            if (homeHistory == null || awayHistory == null) add("Historial completo 5P/10P")
            if (match.referee == null) add("Árbitro no confirmado")
            if (match.homeAvailability?.lineupConfirmed != true || match.awayAvailability?.lineupConfirmed != true) {
                add("Alineaciones titulares confirmadas")
            }
            if (match.venueContext?.weatherNote == null) add("Clima en estadio")
        }

        var signals = 1
        if (homeHistory != null && awayHistory != null) signals++
        if (match.homeRecord != null && match.awayRecord != null) signals++
        if (!match.venueName.isNullOrBlank()) signals++
        if (match.referee != null) signals++
        if (match.homeAvailability != null || match.awayAvailability != null || !match.absencesNote.isNullOrBlank()) signals++
        if (hSched.restDays != null || aSched.restDays != null) signals++
        if (!match.headToHeadSummary.isNullOrBlank() || match.odds != null) signals++
        val completeness = ((signals / 8.0) * 100.0).roundToInt().coerceIn(10, 100)

        return MatchContextReport(
            isDerbyOrRivalry = isDerby,
            dataCompletenessPct = completeness,
            competitionProfileLabel = competitionProfileLabel,
            homeFormSummaryLabel = homeForm.label,
            awayFormSummaryLabel = awayForm.label,
            venueHomeAdvantageLabel = venueHomeAdvantageLabel,
            refereeSummaryLabel = refereeSummaryLabel,
            lineupsAvailabilityLabel = lineupsAvailabilityLabel,
            tacticalMatchupLabel = tacticalMatchupLabel,
            scheduleFatigueLabel = scheduleFatigueLabel,
            specialContextLabel = specialContextLabel,
            relevantDrivers = relevantDrivers,
            missingContextNotes = missingNotes,
            marketAdjustments = MatchContextAdjustments(
                goalsHomeMultiplier = goalsHomeMult,
                goalsAwayMultiplier = goalsAwayMult,
                cornersMultiplier = cornersMult,
                shotsMultiplier = shotsMult,
                cardsMultiplier = cardsMult,
                homeStrengthLogitShift = (hSched.logitShift - aSched.logitShift).coerceIn(-0.4, 0.4),
                riskWarnings = riskWarnings,
                cardsDrivers = cardsDrivers
            )
        )
    }

    private fun parseIsoMillisOrNull(raw: String): Long? {
        if (raw.isBlank()) return null
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            fmt.parse(raw.take(10))?.time
        } catch (_: Exception) {
            null
        }
    }

    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
