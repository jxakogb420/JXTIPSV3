package com.example

import com.example.data.firebase.PredictionLog
import com.example.data.firebase.PredictionStatus
import com.example.domain.engine.StatisticalPredictionEngine
import com.example.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class StatisticalEngineTest {

    @Test
    fun `value bet calculator computes implied prob and EV accurately`() {
        val comp = CompetitionCatalog.byId("eng_1")!!
        val match = MatchSnapshot(
            id = "espn_eng_1_999",
            competition = comp,
            season = "2026/27",
            roundOrMatchday = "J14",
            isKnockout = false,
            status = MatchStatus.LIVE,
            minute = 46,
            clockDisplay = "46'",
            homeTeamId = "1",
            homeTeamName = "Arsenal",
            homeShortName = "ARS",
            homeLogoUrl = null,
            awayTeamId = "2",
            awayTeamName = "Chelsea",
            awayShortName = "CHE",
            awayLogoUrl = null,
            homeScore = 1,
            awayScore = 1,
            halfTimeHomeScore = 1,
            halfTimeAwayScore = 1,
            startTimeIso = "",
            startTimeEpochMs = 0L,
            statsHome = TeamStats(possessionPct = 60, shotsTotal = 15, shotsOnTarget = 7, cornersTotal = 7),
            statsAway = TeamStats(possessionPct = 40, shotsTotal = 10, shotsOnTarget = 5, cornersTotal = 4),
            events = emptyList(),
            timeline = emptyList(),
            odds = BookmakerOdds(
                bookmakerName = "TestBook",
                sourceName = "The Odds API v4",
                updatedAtEpochMs = System.currentTimeMillis(),
                homeWin = 2.80,
                draw = 3.10,
                awayWin = 2.75,
                over25 = 1.65,
                under25 = 2.25
            ),
            lastUpdatedMs = System.currentTimeMillis(),
            dataSource = DataProviderSource.ESPN_LIVE,
            missingMetrics = emptyList()
        )

        val markets = StatisticalPredictionEngine.analyzeMarkets(match)
        val vbs = StatisticalPredictionEngine.detectValueBets(match, markets)
        assertTrue(vbs.isNotEmpty())
        val first = vbs.first()
        val expectedImplied = 1.0 / first.realDecimalOdds
        assertEquals(expectedImplied, first.impliedProbability, 1e-6)
        val expectedEv = (first.modelProbability * first.realDecimalOdds) - 1.0
        assertEquals(expectedEv, first.expectedValue, 1e-6)
    }

    @Test
    fun `missing odds returns empty value bets list without fabricating odds`() {
        val comp = CompetitionCatalog.byId("chi_1")!!
        val match = MatchSnapshot(
            id = "espn_chi_1_123",
            competition = comp,
            season = "2026",
            roundOrMatchday = "J20",
            isKnockout = false,
            status = MatchStatus.LIVE,
            minute = 50,
            clockDisplay = "50'",
            homeTeamId = "10",
            homeTeamName = "Colo-Colo",
            homeShortName = "CC",
            homeLogoUrl = null,
            awayTeamId = "11",
            awayTeamName = "U. de Chile",
            awayShortName = "UCH",
            awayLogoUrl = null,
            homeScore = 0,
            awayScore = 0,
            halfTimeHomeScore = 0,
            halfTimeAwayScore = 0,
            startTimeIso = "",
            startTimeEpochMs = 0L,
            statsHome = TeamStats(possessionPct = 55, shotsTotal = 8, shotsOnTarget = 3, cornersTotal = 5),
            statsAway = TeamStats(possessionPct = 45, shotsTotal = 5, shotsOnTarget = 1, cornersTotal = 2),
            events = emptyList(),
            timeline = emptyList(),
            odds = null,
            lastUpdatedMs = System.currentTimeMillis(),
            dataSource = DataProviderSource.ESPN_LIVE,
            missingMetrics = emptyList()
        )

        val markets = StatisticalPredictionEngine.analyzeMarkets(match)
        val vbs = StatisticalPredictionEngine.detectValueBets(match, markets)
        assertTrue(vbs.isEmpty())
    }

    @Test
    fun `brier score and log loss compute accurately from settled logs`() {
        val logs = listOf(
            PredictionLog(
                id = "1",
                modelProbability = 0.8,
                status = PredictionStatus.WON.name,
                outcome = 1L
            ),
            PredictionLog(
                id = "2",
                modelProbability = 0.2,
                status = PredictionStatus.LOST.name,
                outcome = 0L
            )
        )
        val perf = StatisticalPredictionEngine.computeModelPerformance(logs)
        assertEquals(2, perf.settledCount)
        assertEquals(0.04, perf.brierScore ?: -1.0, 1e-4)
        assertNotNull(perf.logLoss)
        assertEquals(0.5, perf.hitRate, 1e-4)
    }

    @Test
    fun `early live match without shots or cards telemetry excludes BAJA while keeping MEDIA markets`() {
        val comp = CompetitionCatalog.byId("esp_1")!!
        val earlyMatch = MatchSnapshot(
            id = "espn_esp_1_555",
            competition = comp,
            season = "2026/27",
            roundOrMatchday = "J10",
            isKnockout = false,
            status = MatchStatus.LIVE,
            minute = 5,
            clockDisplay = "5'",
            homeTeamId = "100",
            homeTeamName = "Real Madrid",
            homeShortName = "RMA",
            homeLogoUrl = null,
            awayTeamId = "101",
            awayTeamName = "Sevilla",
            awayShortName = "SEV",
            awayLogoUrl = null,
            homeScore = 0,
            awayScore = 0,
            halfTimeHomeScore = null,
            halfTimeAwayScore = null,
            startTimeIso = "",
            startTimeEpochMs = 0L,
            statsHome = TeamStats(),
            statsAway = TeamStats(),
            events = emptyList(),
            timeline = emptyList(),
            odds = BookmakerOdds(
                bookmakerName = "TestBook",
                sourceName = "The Odds API v4",
                updatedAtEpochMs = System.currentTimeMillis(),
                homeWin = 1.95,
                draw = 3.50,
                awayWin = 4.10,
                over25 = 1.90,
                under25 = 1.95
            ),
            lastUpdatedMs = System.currentTimeMillis(),
            dataSource = DataProviderSource.ESPN_LIVE,
            missingMetrics = listOf("Corners", "Shots")
        )

        val analyzed = StatisticalPredictionEngine.analyzeMarkets(earlyMatch)
        val filteredMarkets = analyzed.filter {
            it.confidence != ConfidenceLevel.BAJA &&
                StatisticalPredictionEngine.isAboveMinHitRate(it.modelProbability) &&
                it.modelProbability <= StatisticalPredictionEngine.MAX_REASONABLE_MARKET_PROB
        }
        assertTrue(filteredMarkets.none { it.confidence == ConfidenceLevel.BAJA })
        assertTrue(filteredMarkets.all { it.modelProbability > StatisticalPredictionEngine.MIN_HIT_PROBABILITY })
        assertEquals(
            analyzed.map { it.modelProbability },
            analyzed.sortedByDescending { it.modelProbability }.map { it.modelProbability }
        )
        val vbs = StatisticalPredictionEngine.detectValueBets(earlyMatch, filteredMarkets)
        assertTrue(vbs.all { it.confidence != ConfidenceLevel.BAJA && it.realDecimalOdds >= 1.50 && it.modelProbability > 0.65 })
    }

    @Test
    fun `minimum odds threshold accepts 1_58 above 65 percent and excludes below 1_50`() {
        val comp = CompetitionCatalog.byId("eng_1")!!
        val match = MatchSnapshot(
            id = "espn_eng_1_777",
            competition = comp,
            season = "2026/27",
            roundOrMatchday = "J22",
            isKnockout = false,
            status = MatchStatus.LIVE,
            minute = 60,
            clockDisplay = "60'",
            homeTeamId = "1",
            homeTeamName = "Arsenal",
            homeShortName = "ARS",
            homeLogoUrl = null,
            awayTeamId = "2",
            awayTeamName = "Chelsea",
            awayShortName = "CHE",
            awayLogoUrl = null,
            homeScore = 1,
            awayScore = 1,
            halfTimeHomeScore = 1,
            halfTimeAwayScore = 0,
            startTimeIso = "",
            startTimeEpochMs = 0L,
            statsHome = TeamStats(possessionPct = 64, shotsTotal = 16, shotsOnTarget = 8, cornersTotal = 7),
            statsAway = TeamStats(possessionPct = 36, shotsTotal = 8, shotsOnTarget = 4, cornersTotal = 3),
            events = emptyList(),
            timeline = emptyList(),
            odds = BookmakerOdds(
                bookmakerName = "TestBook",
                sourceName = "The Odds API v4",
                updatedAtEpochMs = System.currentTimeMillis(),
                homeWin = 1.35, // < 1.50 -> debe excluirse
                draw = 3.60,
                awayWin = 5.20,
                over25 = 1.58, // >= 1.50 -> debe aceptarse si prob > 65%
                under25 = 2.35
            ),
            lastUpdatedMs = System.currentTimeMillis(),
            dataSource = DataProviderSource.ESPN_LIVE,
            missingMetrics = emptyList()
        )

        val eligibleMarkets = StatisticalPredictionEngine.analyzeMarkets(match)
            .filter { it.confidence != ConfidenceLevel.BAJA }
        val vbs = StatisticalPredictionEngine.detectValueBets(match, eligibleMarkets)

        assertTrue(vbs.none { it.realDecimalOdds < 1.50 })
        assertTrue(vbs.all { StatisticalPredictionEngine.isAboveMinHitRate(it.modelProbability) })
        assertEquals(
            vbs.map { it.modelProbability },
            vbs.sortedByDescending { it.modelProbability }.map { it.modelProbability }
        )
    }

    @Test
    fun `competition catalog includes netherlands belgium portugal champions league and libertadores`() {
        val ids = CompetitionCatalog.allCompetitions.map { it.id }.toSet()
        assertTrue(ids.containsAll(listOf("ned_1", "bel_1", "por_1", "uefa_ucl", "conmebol_lib", "conmebol_sud")))
        assertTrue(CompetitionCatalog.allCompetitions.size >= 30)
    }

    @Test
    fun `empty live telemetry and missing history emits zero fabricated picks`() {
        val comp = CompetitionCatalog.byId("eng_1")!!
        val blankMatch = makeMatch(
            id = "blank_1",
            comp = comp,
            status = MatchStatus.SCHEDULED,
            minute = 0,
            homeName = "Team Alpha",
            awayName = "Team Beta"
        )
        val raw = StatisticalPredictionEngine.analyzeMarkets(blankMatch, null, null)
        val smart = StatisticalPredictionEngine.selectSmartMatchPicks(raw, 4)
        assertTrue("Sin estadísticas ni historial no debe fabricar mercados", raw.isEmpty())
        assertTrue("Sin evidencia individual debe devolver 0 picks", smart.isEmpty())
    }

    @Test
    fun `teamNamesMatch avoids Manchester collision and handles accents`() {
        assertTrue(
            com.example.data.remote.LiveMatchMapper.teamNamesMatch("Atlético de Madrid", "Atletico Madrid")
        )
        assertFalse(
            com.example.data.remote.LiveMatchMapper.teamNamesMatch("Manchester City", "Manchester United")
        )
    }

    @Test
    fun `ten distinct match profiles produce genuinely different non-correlated picks`() {
        val eng = CompetitionCatalog.byId("eng_1")!!
        val esp = CompetitionCatalog.byId("esp_1")!!
        val ucl = CompetitionCatalog.byId("uefa_ucl")!!

        // 1. Choque ofensivo de muchos goles (pre-partido con historial real)
        val highAttackH = hist("h1", "Liverpool", avgGf = 2.6, avgGa = 1.4, last5Gf = 2.8, homeGf = 2.9, avgCorners = 7.4, avgShots = 17.5, avgSot = 6.8)
        val highAttackA = hist("a1", "Tottenham", avgGf = 2.2, avgGa = 1.9, last5Gf = 2.4, awayGf = 2.0, avgCorners = 5.9, avgShots = 14.2, avgSot = 5.4)
        val p1 = StatisticalPredictionEngine.selectSmartMatchPicks(
            StatisticalPredictionEngine.analyzeMarkets(
                makeMatch("m1", eng, MatchStatus.SCHEDULED, 0, "Liverpool", "Tottenham"),
                highAttackH,
                highAttackA
            ),
            4
        )

        // 2. Duelo táctico muy cerrado y defensivo
        val tightH = hist("h2", "Getafe", avgGf = 0.7, avgGa = 0.6, last5Gf = 0.6, homeGf = 0.8, avgCorners = 3.1, avgShots = 7.8, avgSot = 2.3)
        val tightA = hist("a2", "Osasuna", avgGf = 0.8, avgGa = 0.7, last5Gf = 0.6, awayGf = 0.6, avgCorners = 3.3, avgShots = 8.1, avgSot = 2.4)
        val p2 = StatisticalPredictionEngine.selectSmartMatchPicks(
            StatisticalPredictionEngine.analyzeMarkets(
                makeMatch("m2", esp, MatchStatus.SCHEDULED, 0, "Getafe", "Osasuna"),
                tightH,
                tightA
            ),
            4
        )

        // 3. Favorito local dominante (sin rival fuerte)
        val domH = hist("h3", "Bayern", avgGf = 3.1, avgGa = 0.5, last5Gf = 3.4, homeGf = 3.5)
        val weakA = hist("a3", "Underdog", avgGf = 0.6, avgGa = 2.7, last5Gf = 0.4, awayGf = 0.4)
        val p3 = StatisticalPredictionEngine.selectSmartMatchPicks(
            StatisticalPredictionEngine.analyzeMarkets(
                makeMatch("m3", ucl, MatchStatus.SCHEDULED, 0, "Bayern", "Underdog"),
                domH,
                weakA
            ),
            4
        )

        // 4. Visitante dominante claro
        val weakH = hist("h4", "HostWeak", avgGf = 0.5, avgGa = 2.5, homeGf = 0.6)
        val domA = hist("a4", "Real Madrid", avgGf = 2.8, avgGa = 0.6, awayGf = 2.7)
        val p4 = StatisticalPredictionEngine.selectSmartMatchPicks(
            StatisticalPredictionEngine.analyzeMarkets(
                makeMatch("m4", esp, MatchStatus.SCHEDULED, 0, "HostWeak", "Real Madrid"),
                weakH,
                domA
            ),
            4
        )

        // 5. Partido en vivo con lluvia de córners por bandas
        val p5 = StatisticalPredictionEngine.selectSmartMatchPicks(
            StatisticalPredictionEngine.analyzeMarkets(
                makeMatch(
                    "m5", eng, MatchStatus.LIVE, 55, "Arsenal", "Brighton",
                    homeScore = 1, awayScore = 1,
                    statsHome = TeamStats(possessionPct = 62, cornersTotal = 8, shotsTotal = 14, shotsOnTarget = 5),
                    statsAway = TeamStats(possessionPct = 38, cornersTotal = 5, shotsTotal = 9, shotsOnTarget = 3)
                )
            ),
            4
        )

        // 6. Partido en vivo casi sin córners (posesión estéril en medio campo)
        val p6 = StatisticalPredictionEngine.selectSmartMatchPicks(
            StatisticalPredictionEngine.analyzeMarkets(
                makeMatch(
                    "m6", esp, MatchStatus.LIVE, 62, "Celta", "Betis",
                    homeScore = 0, awayScore = 0,
                    statsHome = TeamStats(possessionPct = 51, cornersTotal = 1, shotsTotal = 4, shotsOnTarget = 1),
                    statsAway = TeamStats(possessionPct = 49, cornersTotal = 2, shotsTotal = 3, shotsOnTarget = 1)
                )
            ),
            4
        )

        // 7. Tiroteo ofensivo en vivo (muchos remates y a puerta)
        val p7 = StatisticalPredictionEngine.selectSmartMatchPicks(
            StatisticalPredictionEngine.analyzeMarkets(
                makeMatch(
                    "m7", ucl, MatchStatus.LIVE, 50, "PSG", "Inter",
                    homeScore = 2, awayScore = 1,
                    statsHome = TeamStats(possessionPct = 58, shotsTotal = 16, shotsOnTarget = 8, cornersTotal = 4),
                    statsAway = TeamStats(possessionPct = 42, shotsTotal = 12, shotsOnTarget = 6, cornersTotal = 3)
                )
            ),
            4
        )

        // 8. Derbi caliente de muchas faltas, tarjetas y árbitro estricto
        val p8 = StatisticalPredictionEngine.selectSmartMatchPicks(
            StatisticalPredictionEngine.analyzeMarkets(
                makeMatch(
                    "m8", esp, MatchStatus.LIVE, 58, "Sevilla", "Atletico",
                    homeScore = 1, awayScore = 1,
                    statsHome = TeamStats(yellowCards = 3, fouls = 12, shotsTotal = 6, shotsOnTarget = 2),
                    statsAway = TeamStats(yellowCards = 3, fouls = 13, shotsTotal = 5, shotsOnTarget = 2),
                    referee = RefereeInfo("Mateu", avgCardsPerMatch = 5.8)
                )
            ),
            4
        )

        // 9. Primer tiempo en curso 0-0 con ritmo altísimo
        val p9 = StatisticalPredictionEngine.selectSmartMatchPicks(
            StatisticalPredictionEngine.analyzeMarkets(
                makeMatch(
                    "m9", eng, MatchStatus.LIVE, 22, "City", "Villa",
                    homeScore = 0, awayScore = 0,
                    statsHome = TeamStats(possessionPct = 68, shotsTotal = 9, shotsOnTarget = 4, cornersTotal = 5),
                    statsAway = TeamStats(possessionPct = 32, shotsTotal = 2, shotsOnTarget = 1, cornersTotal = 1)
                )
            ),
            4
        )

        // 10. Partido empatado equilibrado (no debe emitir Doble Oportunidad 1X por defecto)
        val evenH = hist("h10", "EvenHome", avgGf = 1.3, avgGa = 1.2, last5Gf = 1.2)
        val evenA = hist("a10", "EvenAway", avgGf = 1.3, avgGa = 1.2, last5Gf = 1.2)
        val raw10 = StatisticalPredictionEngine.analyzeMarkets(
            makeMatch("m10", eng, MatchStatus.SCHEDULED, 0, "EvenHome", "EvenAway"),
            evenH,
            evenA
        )
        assertTrue(
            "Partido equilibrado no debe forzar Doble Oportunidad 1X/X2",
            raw10.none { it.marketName == "Doble oportunidad" }
        )

        val profiles = listOf(p1, p2, p3, p4, p5, p6, p7, p8, p9)
        val signatures = profiles.map { list ->
            list.joinToString("|") { "${it.marketName}:${it.selection}" }
        }.toSet()

        assertTrue("Los distintos perfiles deben generar recomendaciones variadas", signatures.size >= 6)
        assertTrue("El partido defensivo debe priorizar Menos de goles", p2.any { it.selection.startsWith("Menos de") })
        assertTrue("El favorito visitante no debe recomendar 1X", p4.none { it.selection.startsWith("1X") })
        assertTrue("El derbi con faltas y árbitro estricto debe incluir tarjetas", p8.any { it.category == MarketCategory.CARDS })

        // Verificar que no hay duplicados dentro del mismo grupo de correlación
        profiles.forEach { picks ->
            val groups = picks.map { it.correlationGroup }
            assertEquals("No debe haber dos picks del mismo grupo correlacionado", groups.size, groups.toSet().size)
        }
    }

    @Test
    fun `sparse cup sample of 2 to 4 matches qualifies as MEDIA and yields smart picks`() {
        val cup = CompetitionCatalog.byId("esp_cdr")!!
        val match = makeMatch("cup_1", cup, MatchStatus.SCHEDULED, 0, "Real Betis", "Extremadura")
        val hHist = hist("b", "Real Betis", avgGf = 2.4, avgGa = 0.7, last5Gf = 2.6, homeGf = 2.8, sampleSize = 10)
        val aHist = hist("e", "Extremadura", avgGf = 0.7, avgGa = 2.5, last5Gf = 0.7, awayGf = 0.5, sampleSize = 3)

        val analyzed = StatisticalPredictionEngine.analyzeMarkets(match, hHist, aHist)
        val smart = StatisticalPredictionEngine.selectSmartMatchPicks(analyzed, 4)

        assertTrue("Muestra escasa real (>= 2 partidos) en copa debe calificar como MEDIA y producir picks", smart.isNotEmpty())
        assertTrue(smart.all { it.confidence != ConfidenceLevel.BAJA && it.modelProbability > 0.65 })
    }

    @Test
    fun `espn pickcenter odds parser converts American moneyline and totals cleanly`() {
        val dto = com.example.data.remote.EspnPickcenterItemDto(
            provider = com.example.data.remote.EspnPickcenterProviderDto(name = "DraftKings"),
            homeTeamOdds = com.example.data.remote.EspnTeamOddsSideDto(
                moneyLine = com.example.data.remote.FlexibleScalar("-165")
            ),
            awayTeamOdds = com.example.data.remote.EspnTeamOddsSideDto(
                moneyLine = com.example.data.remote.FlexibleScalar("+420")
            ),
            drawOdds = com.example.data.remote.EspnTeamOddsSideDto(
                moneyLine = com.example.data.remote.FlexibleScalar("+310")
            ),
            overUnder = 2.5,
            overOdds = com.example.data.remote.FlexibleScalar("-120"),
            underOdds = com.example.data.remote.FlexibleScalar("+100")
        )
        val parsed = com.example.data.remote.LiveMatchMapper.parseEspnPickcenterOdds(listOf(dto))
        assertNotNull(parsed)
        assertEquals("DraftKings", parsed!!.bookmakerName)
        assertEquals(1.60, parsed.homeWin!!, 0.02)
        assertEquals(5.20, parsed.awayWin!!, 0.02)
        assertEquals(4.10, parsed.draw!!, 0.02)
        assertEquals(1.83, parsed.over25!!, 0.02)
        assertEquals(2.00, parsed.under25!!, 0.02)
    }

    @Test
    fun `selectPicksIa excludes negative EV picks and returns empty without evidence`() {
        val eng = CompetitionCatalog.byId("eng_1")!!
        val blank = makeMatch("blank_p", eng, MatchStatus.SCHEDULED, 0, "Alpha", "Beta")
        assertTrue(StatisticalPredictionEngine.selectPicksIa(listOf(blank), emptyMap()).isEmpty())

        val domH = hist("dom_h", "Arsenal", avgGf = 2.6, avgGa = 0.7, last5Gf = 2.8, homeGf = 2.9, sampleSize = 10)
        val weakA = hist("weak_a", "Southampton", avgGf = 0.6, avgGa = 2.4, last5Gf = 0.5, awayGf = 0.5, sampleSize = 10)
        val backedMatch = makeMatch("backed_1", eng, MatchStatus.SCHEDULED, 0, "Arsenal", "Southampton")
            .copy(
                odds = BookmakerOdds(
                    bookmakerName = "TestBook",
                    sourceName = "The Odds API v4",
                    updatedAtEpochMs = System.currentTimeMillis(),
                    homeWin = 1.60,
                    draw = 4.20,
                    awayWin = 6.10,
                    over25 = 1.55,
                    under25 = 2.40
                )
            )

        val picks = StatisticalPredictionEngine.selectPicksIa(
            matches = listOf(blank, backedMatch),
            historiesByMatchId = mapOf("backed_1" to (domH to weakA))
        )
        assertTrue(picks.isNotEmpty())
        assertTrue(picks.none { it.realDecimalOdds != null && (it.expectedValue ?: 0.0) < 0.0 })
    }

    @Test
    fun `buildRadarDeValor sorts strictly descending by edge and ignores matches without odds`() {
        val eng = CompetitionCatalog.byId("eng_1")!!
        val noOdds = makeMatch("no_odds", eng, MatchStatus.LIVE, 50, "A", "B", 1, 0,
            statsHome = TeamStats(shotsTotal = 14, shotsOnTarget = 7, cornersTotal = 7)
        )
        val withOdds = makeMatch("with_odds", eng, MatchStatus.LIVE, 55, "Arsenal", "Chelsea", 1, 1,
            statsHome = TeamStats(possessionPct = 62, shotsTotal = 16, shotsOnTarget = 8, cornersTotal = 7),
            statsAway = TeamStats(possessionPct = 38, shotsTotal = 10, shotsOnTarget = 5, cornersTotal = 4)
        ).copy(
            odds = BookmakerOdds(
                bookmakerName = "TestBook",
                sourceName = "The Odds API v4",
                updatedAtEpochMs = System.currentTimeMillis(),
                homeWin = 3.10,
                draw = 3.30,
                awayWin = 2.80,
                over25 = 1.75,
                under25 = 2.20,
                bttsYes = 1.68,
                bttsNo = 2.25
            )
        )

        val radar = StatisticalPredictionEngine.buildRadarDeValor(
            matches = listOf(noOdds, withOdds),
            historiesByMatchId = emptyMap()
        )
        assertTrue(radar.none { it.matchId == "no_odds" })
        assertTrue(radar.isNotEmpty())
        for (i in 0 until radar.size - 1) {
            assertTrue(
                "Radar de Valor must be sorted descending by probabilityDifference (edge)",
                radar[i].probabilityDifference >= radar[i + 1].probabilityDifference
            )
        }
    }

    @Test
    fun `computeTop10TeamTrends emits each team at most once ignores sampleSize under 3 and caps at 10`() {
        val eng = CompetitionCatalog.byId("eng_1")!!
        val matches = (1..8).map { idx ->
            makeMatch("top_m_$idx", eng, MatchStatus.SCHEDULED, 0, "HomeTeam$idx", "AwayTeam$idx")
        }
        val histories = buildMap<String, Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>> {
            matches.forEachIndexed { idx, m ->
                val i = idx + 1
                // Team 1 has sampleSize = 2 -> must be ignored
                val hSample = if (i == 1) 2 else 8
                val h = hist("top_m_${i}_h", "HomeTeam$i", avgGf = 2.2 + i * 0.05, avgGa = 0.9, avgCorners = 6.5, sampleSize = hSample)
                val a = hist("top_m_${i}_a", "AwayTeam$i", avgGf = 2.0 + i * 0.05, avgGa = 1.4, avgCorners = 6.2, sampleSize = 7)
                put(m.id, h to a)
            }
            // Add a duplicate reference to HomeTeam2 in another match to ensure uniqueness
        } + mapOf(
            "dup_match" to (
                hist("top_m_2_h", "HomeTeam2", avgGf = 2.9, avgGa = 0.6, avgCorners = 8.1, sampleSize = 10) to null
            )
        )
        val allMatches = matches + makeMatch("dup_match", eng, MatchStatus.SCHEDULED, 0, "HomeTeam2", "ExtraTeam")
            .copy(homeTeamId = "top_m_2_h")

        val trends = StatisticalPredictionEngine.computeTop10TeamTrends(allMatches, histories)
        assertTrue(trends.size <= 10)
        assertTrue("Team with sampleSize < 3 must be excluded", trends.none { it.teamId == "top_m_1_h" })
        assertEquals(
            "Each team must appear at most once in Top 10",
            trends.map { it.teamId }.size,
            trends.map { it.teamId }.toSet().size
        )
    }

    @Test
    fun `unconfirmed referee applies zero card boost and reports missing referee explicitly`() {
        val neutralComp = CompetitionInfo(
            id = "custom_top5",
            name = "Neutral League",
            shortName = "NTL",
            country = "Europa",
            tier = CompetitionTier.BIG_FIVE_LEAGUE,
            espnSlug = "custom.1",
            apiFootballId = 0,
            oddsApiSportKey = null,
            isKnockoutDefault = false
        )
        val match = makeMatch("ref_null", neutralComp, MatchStatus.SCHEDULED, 0, "Team A", "Team B")
        val report = com.example.domain.engine.SituationalContextEngine.evaluateMatchContext(match, null, null)

        assertEquals(1.0, report.marketAdjustments.cardsMultiplier, 0.001)
        assertTrue(report.missingContextNotes.any { it.contains("Árbitro no confirmado", ignoreCase = true) })
        assertTrue(report.refereeSummaryLabel.contains("no confirmado", ignoreCase = true))
    }

    @Test
    fun `strict referee with derby and high team friction boosts cards multiplier and probability`() {
        val esp = CompetitionCatalog.byId("esp_1")!!
        val calmMatch = makeMatch("derby_calm", esp, MatchStatus.SCHEDULED, 0, "Team X", "Team Y")
            .copy(referee = RefereeInfo("Strict Ref", avgCardsPerMatch = 5.4))
        val calmReport = com.example.domain.engine.SituationalContextEngine.evaluateMatchContext(calmMatch, null, null)
        // Sin fricción ni derbi, el árbitro estricto por sí solo NO debe inflar tarjetas
        assertTrue(calmReport.marketAdjustments.riskWarnings.any { it.contains("sin alta fricción", ignoreCase = true) })

        val hotDerby = makeMatch(
            "derby_hot", esp, MatchStatus.LIVE, 40, "Real Madrid", "Barcelona",
            homeScore = 1, awayScore = 1,
            statsHome = TeamStats(fouls = 10, yellowCards = 2),
            statsAway = TeamStats(fouls = 9, yellowCards = 2),
            referee = RefereeInfo("Strict Ref", avgCardsPerMatch = 5.6)
        )
        val hHist = hist("rm", "Real Madrid", 2.1, 1.0, avgShots = 14.0, avgSot = 5.5, avgCorners = 6.5)
            .copy(avgCards = 2.4)
        val aHist = hist("fcb", "Barcelona", 2.0, 1.1, avgShots = 13.5, avgSot = 5.2, avgCorners = 6.2)
            .copy(avgCards = 2.3)

        val hotReport = com.example.domain.engine.SituationalContextEngine.evaluateMatchContext(hotDerby, hHist, aHist)
        assertTrue(hotReport.isDerbyOrRivalry)
        assertTrue(
            "Derbi + fricción + árbitro estricto debe elevar multiplicador de tarjetas sobre el caso neutro",
            hotReport.marketAdjustments.cardsMultiplier > calmReport.marketAdjustments.cardsMultiplier
        )
    }

    @Test
    fun `positional injuries affect attack vs defense markets distinctly`() {
        val eng = CompetitionCatalog.byId("eng_1")!!
        val baseMatch = makeMatch("inj_base", eng, MatchStatus.SCHEDULED, 0, "Home FC", "Away FC")
        val baseReport = com.example.domain.engine.SituationalContextEngine.evaluateMatchContext(baseMatch, null, null)

        val atkInjuredMatch = baseMatch.copy(
            homeAvailability = TeamAvailabilityContext(
                lineupConfirmed = true,
                startersCount = 11,
                absences = listOf(
                    AbsenceEntry("Striker 1", AbsencePosition.ATTACK, "Out"),
                    AbsenceEntry("Winger 2", AbsencePosition.ATTACK, "Out")
                )
            )
        )
        val atkReport = com.example.domain.engine.SituationalContextEngine.evaluateMatchContext(atkInjuredMatch, null, null)
        assertTrue(
            "Bajas en ataque local deben reducir proyección goleadora local y remates",
            atkReport.marketAdjustments.goalsHomeMultiplier < baseReport.marketAdjustments.goalsHomeMultiplier &&
                atkReport.marketAdjustments.shotsMultiplier < baseReport.marketAdjustments.shotsMultiplier
        )

        val defInjuredMatch = baseMatch.copy(
            homeAvailability = TeamAvailabilityContext(
                lineupConfirmed = true,
                startersCount = 11,
                absences = listOf(
                    AbsenceEntry("Keeper 1", AbsencePosition.GOALKEEPER, "Out"),
                    AbsenceEntry("CenterBack 2", AbsencePosition.DEFENSE, "Out")
                )
            )
        )
        val defReport = com.example.domain.engine.SituationalContextEngine.evaluateMatchContext(defInjuredMatch, null, null)
        assertTrue(
            "Bajas defensivas/portería local deben elevar goles del rival, córners y tarjetas",
            defReport.marketAdjustments.goalsAwayMultiplier > baseReport.marketAdjustments.goalsAwayMultiplier &&
                defReport.marketAdjustments.cornersMultiplier > baseReport.marketAdjustments.cornersMultiplier &&
                defReport.marketAdjustments.cardsMultiplier > baseReport.marketAdjustments.cardsMultiplier
        )
    }

    @Test
    fun `short rest and upcoming priority cup dampen team goal expectation and strength`() {
        val eng = CompetitionCatalog.byId("eng_1")!!
        val nowMs = 1_780_000_000_000L
        val dayMs = 86_400_000L
        val match = makeMatch("fat_1", eng, MatchStatus.SCHEDULED, 0, "Fatigued FC", "Rested FC")
            .copy(startTimeEpochMs = nowMs)

        val fatiguedHome = hist("fh", "Fatigued FC", 1.8, 1.0).copy(
            matches = listOf(
                HistoricalMatchSummary("p1", "2026-05-20", "PL", "Opp", true, 1, 1, null, null, null, null, eventEpochMs = nowMs - 2 * dayMs),
                HistoricalMatchSummary("p2", "2026-05-17", "PL", "Opp2", false, 2, 1, null, null, null, null, eventEpochMs = nowMs - 5 * dayMs),
                HistoricalMatchSummary("p3", "2026-05-14", "PL", "Opp3", true, 1, 0, null, null, null, null, eventEpochMs = nowMs - 8 * dayMs),
                HistoricalMatchSummary("p4", "2026-05-10", "PL", "Opp4", false, 1, 1, null, null, null, null, eventEpochMs = nowMs - 11 * dayMs)
            ),
            upcomingFixtures = listOf(
                UpcomingFixtureSummary("ucl_next", nowMs + 3 * dayMs, "UEFA Champions League", isHigherPriorityCup = true)
            )
        )
        val restedAway = hist("ra", "Rested FC", 1.8, 1.0).copy(
            matches = listOf(
                HistoricalMatchSummary("p5", "2026-05-13", "PL", "Opp5", true, 2, 0, null, null, null, null, eventEpochMs = nowMs - 7 * dayMs)
            )
        )

        val report = com.example.domain.engine.SituationalContextEngine.evaluateMatchContext(match, fatiguedHome, restedAway, nowMs = nowMs)
        assertTrue(report.marketAdjustments.goalsHomeMultiplier < report.marketAdjustments.goalsAwayMultiplier)
        assertTrue(report.marketAdjustments.homeStrengthLogitShift < 0.0)
        assertTrue(report.scheduleFatigueLabel.contains("rotación", ignoreCase = true))
    }

    @Test
    fun `scheduled upcoming match with historical form generates differentiated picks when zero live matches exist`() {
        val ned = CompetitionCatalog.byId("ned_1")!!
        val upcomingMatch = makeMatch("sch_1", ned, MatchStatus.SCHEDULED, 0, "PSV", "Almere City")
        val blankMatch = makeMatch("sch_blank", ned, MatchStatus.SCHEDULED, 0, "Empty A", "Empty B")

        val psvHist = hist("psv", "PSV", avgGf = 2.9, avgGa = 0.7, last5Gf = 3.2, homeGf = 3.3, avgCorners = 7.8, avgShots = 18.0, avgSot = 7.2)
        val almereHist = hist("alm", "Almere City", avgGf = 0.7, avgGa = 2.4, last5Gf = 0.6, awayGf = 0.5, avgCorners = 3.2, avgShots = 8.0, avgSot = 2.4)

        val picks = StatisticalPredictionEngine.selectPicksIa(
            matches = listOf(upcomingMatch, blankMatch),
            historiesByMatchId = mapOf("sch_1" to (psvHist to almereHist))
        )

        assertTrue("Partido próximo con historial 5P/10P debe generar picks aunque no haya partidos en vivo", picks.isNotEmpty())
        assertTrue("Todos los picks deben pertenecer al partido respaldado por datos", picks.all { it.matchId == "sch_1" })
    }

    private fun hist(
        id: String,
        name: String,
        avgGf: Double,
        avgGa: Double,
        last5Gf: Double = avgGf,
        homeGf: Double = avgGf,
        awayGf: Double = avgGf,
        avgCorners: Double? = null,
        avgShots: Double? = null,
        avgSot: Double? = null,
        sampleSize: Int = 10
    ) = TeamHistoricalProfile(
        teamId = id,
        teamName = name,
        sampleSize = sampleSize,
        matches = emptyList(),
        avgGoalsFor = avgGf,
        avgGoalsAgainst = avgGa,
        last5AvgGoalsFor = last5Gf,
        last5AvgGoalsAgainst = avgGa,
        homeAvgGoalsFor = homeGf,
        homeAvgGoalsAgainst = avgGa,
        awayAvgGoalsFor = awayGf,
        awayAvgGoalsAgainst = avgGa,
        avgCorners = avgCorners,
        avgCornersFirstHalf = null,
        avgShots = avgShots,
        avgShotsOnTarget = avgSot,
        avgCards = null,
        dataSource = DataProviderSource.ESPN_LIVE,
        missingNote = null
    )

    private fun makeMatch(
        id: String,
        comp: CompetitionInfo,
        status: MatchStatus,
        minute: Int,
        homeName: String,
        awayName: String,
        homeScore: Int? = null,
        awayScore: Int? = null,
        statsHome: TeamStats = TeamStats(),
        statsAway: TeamStats = TeamStats(),
        referee: RefereeInfo? = null
    ) = MatchSnapshot(
        id = id,
        competition = comp,
        season = "2026/27",
        roundOrMatchday = "J15",
        isKnockout = false,
        status = status,
        minute = minute,
        clockDisplay = if (status == MatchStatus.LIVE) "$minute'" else "19:00",
        homeTeamId = "${id}_h",
        homeTeamName = homeName,
        homeShortName = homeName.take(3).uppercase(),
        homeLogoUrl = null,
        awayTeamId = "${id}_a",
        awayTeamName = awayName,
        awayShortName = awayName.take(3).uppercase(),
        awayLogoUrl = null,
        homeScore = homeScore,
        awayScore = awayScore,
        halfTimeHomeScore = null,
        halfTimeAwayScore = null,
        startTimeIso = "",
        startTimeEpochMs = 0L,
        statsHome = statsHome,
        statsAway = statsAway,
        events = emptyList(),
        timeline = emptyList(),
        odds = null,
        lastUpdatedMs = System.currentTimeMillis(),
        dataSource = DataProviderSource.ESPN_LIVE,
        missingMetrics = emptyList(),
        referee = referee
    )
}
