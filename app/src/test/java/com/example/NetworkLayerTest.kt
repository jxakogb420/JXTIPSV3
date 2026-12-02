package com.example

import com.example.data.remote.*
import com.example.domain.model.CompetitionCatalog
import com.example.domain.model.DataProviderSource
import com.example.domain.model.MatchEventType
import com.example.domain.model.MatchStatus
import com.example.domain.model.TeamSide
import org.junit.Assert.*
import org.junit.Test

class NetworkLayerTest {

    private val moshi = NetworkClientFactory.moshi

    @Test
    fun `api key validation rejects placeholders and accepts real tokens`() {
        assertFalse(ApiKeyConfig.isConfiguredKey(null))
        assertFalse(ApiKeyConfig.isConfiguredKey(""))
        assertFalse(ApiKeyConfig.isConfiguredKey("   "))
        assertFalse(ApiKeyConfig.isConfiguredKey("YOUR_API_FOOTBALL_KEY"))
        assertFalse(ApiKeyConfig.isConfiguredKey("YOUR_SPORTMONKS_API_TOKEN"))
        assertFalse(ApiKeyConfig.isConfiguredKey("YOUR_SPORTRADAR_API_KEY"))
        assertFalse(ApiKeyConfig.isConfiguredKey("YOUR_ODDS_API_KEY"))
        assertFalse(ApiKeyConfig.isConfiguredKey("MY_CUSTOM_PLACEHOLDER"))
        assertFalse(ApiKeyConfig.isConfiguredKey("\${API_FOOTBALL_KEY}"))

        assertTrue(ApiKeyConfig.isConfiguredKey("af_9876543210abcdef"))
        assertTrue(ApiKeyConfig.isConfiguredKey("sm_live_token_abc123"))
    }

    @Test
    fun `log sanitization redacts query secrets and auth headers`() {
        val urlLog = "--> GET https://api.sportmonks.com/v3/football/livescores/inplay?api_token=secret123&include=stats"
        val sanitizedUrl = ApiKeyConfig.sanitizeLogLine(urlLog)
        assertFalse(sanitizedUrl.contains("secret123"))
        assertTrue(sanitizedUrl.contains("api_token=***REDACTED***"))

        val oddsLog = "--> GET https://api.the-odds-api.com/v4/sports/soccer_epl/odds?apiKey=odds_secret_99&regions=eu"
        val sanitizedOdds = ApiKeyConfig.sanitizeLogLine(oddsLog)
        assertFalse(sanitizedOdds.contains("odds_secret_99"))
        assertTrue(sanitizedOdds.contains("apiKey=***REDACTED***"))

        val headerLog = "x-apisports-key: super_secret_header_value"
        val sanitizedHeader = ApiKeyConfig.sanitizeLogLine(headerLog)
        assertFalse(sanitizedHeader.contains("super_secret_header_value"))
        assertTrue(sanitizedHeader.contains("***REDACTED***"))
    }

    @Test
    fun `moshi deserializes API-Football live fixture with mixed scalar stats`() {
        val json = """
            {
              "results": 1,
              "response": [
                {
                  "fixture": {
                    "id": 1205541,
                    "date": "2026-11-30T19:00:00Z",
                    "timestamp": 1796065200,
                    "status": { "long": "Second Half", "short": "2H", "elapsed": 64 }
                  },
                  "league": { "id": 39, "name": "Premier League", "country": "England", "season": 2026, "round": "Regular Season - 14" },
                  "teams": {
                    "home": { "id": 42, "name": "Arsenal", "logo": "https://example.com/ars.png" },
                    "away": { "id": 49, "name": "Chelsea", "logo": "https://example.com/che.png" }
                  },
                  "goals": { "home": 2, "away": 1 },
                  "score": { "halftime": { "home": 1, "away": 0 } },
                  "statistics": [
                    {
                      "team": { "id": 42, "name": "Arsenal" },
                      "statistics": [
                        { "type": "Ball Possession", "value": "61%" },
                        { "type": "Total Shots", "value": 15 },
                        { "type": "Shots on Goal", "value": 6 },
                        { "type": "Corner Kicks", "value": 7 },
                        { "type": "expected_goals", "value": "1.94" },
                        { "type": "Yellow Cards", "value": null }
                      ]
                    },
                    {
                      "team": { "id": 49, "name": "Chelsea" },
                      "statistics": [
                        { "type": "Ball Possession", "value": "39%" },
                        { "type": "Total Shots", "value": 8 },
                        { "type": "Corner Kicks", "value": 3 }
                      ]
                    }
                  ],
                  "events": [
                    {
                      "time": { "elapsed": 58 },
                      "team": { "id": 42 },
                      "player": { "name": "B. Saka" },
                      "type": "Goal",
                      "detail": "Normal Goal"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val adapter = moshi.adapter(ApiFootballFixturesResponseDto::class.java)
        val parsed = adapter.fromJson(json)
        assertNotNull(parsed)

        val item = parsed!!.response!!.first()
        val compsById = CompetitionCatalog.allCompetitions.associateBy { it.apiFootballId }
        val snapshot = LiveMatchMapper.mapApiFootballFixture(item, compsById)

        assertNotNull(snapshot)
        snapshot!!
        assertEquals(DataProviderSource.API_FOOTBALL, snapshot.dataSource)
        assertEquals(MatchStatus.LIVE, snapshot.status)
        assertEquals(64, snapshot.minute)
        assertEquals(2, snapshot.homeScore)
        assertEquals(1, snapshot.awayScore)
        assertEquals(61, snapshot.statsHome.possessionPct)
        assertEquals(15, snapshot.statsHome.shotsTotal)
        assertEquals(7, snapshot.statsHome.cornersTotal)
        assertEquals(1.94, snapshot.statsHome.expectedGoals ?: 0.0, 0.001)
        assertNull(snapshot.statsHome.yellowCards)
        assertEquals(1, snapshot.events.size)
        assertEquals(MatchEventType.GOAL, snapshot.events.first().type)
        assertEquals(TeamSide.HOME, snapshot.events.first().side)
    }

    @Test
    fun `moshi deserializes Sportmonks and Sportradar live feeds cleanly`() {
        val smJson = """
            {
              "data": [
                {
                  "id": 99102,
                  "league": { "id": 564, "name": "LaLiga" },
                  "state": { "short_name": "INPLAY_1ST_HALF" },
                  "periods": [{ "ticking": true, "minutes": 34 }],
                  "participants": [
                    { "id": 10, "name": "Real Madrid", "short_code": "RMA", "meta": { "location": "home" } },
                    { "id": 20, "name": "Villarreal", "short_code": "VIL", "meta": { "location": "away" } }
                  ],
                  "scores": [
                    { "participant_id": 10, "description": "CURRENT", "score": { "goals": 1 } },
                    { "participant_id": 20, "description": "CURRENT", "score": { "goals": 0 } }
                  ],
                  "statistics": [
                    { "type_id": 45, "participant_id": 10, "data": { "value": 64 } },
                    { "type_id": 34, "participant_id": 10, "data": { "value": 5 } }
                  ]
                }
              ]
            }
        """.trimIndent()

        val smDto = moshi.adapter(SportmonksLivescoresResponseDto::class.java).fromJson(smJson)
        assertNotNull(smDto)
        val smMatch = LiveMatchMapper.mapSportmonksFixture(
            smDto!!.data!!.first(),
            CompetitionCatalog.allCompetitions
        )
        assertNotNull(smMatch)
        assertEquals(DataProviderSource.SPORTMONKS, smMatch!!.dataSource)
        assertEquals(MatchStatus.LIVE, smMatch.status)
        assertEquals(34, smMatch.minute)
        assertEquals(64, smMatch.statsHome.possessionPct)
        assertEquals(5, smMatch.statsHome.cornersTotal)

        val srJson = """
            {
              "summaries": [
                {
                  "sport_event": {
                    "id": "sr:sport_event:5511",
                    "start_time": "2026-11-30T18:30:00Z",
                    "sport_event_context": {
                      "competition": { "name": "Serie A" },
                      "season": { "year": "2026" },
                      "round": { "number": 13 }
                    },
                    "competitors": [
                      { "id": "sr:c:1", "name": "Inter", "abbreviation": "INT", "qualifier": "home" },
                      { "id": "sr:c:2", "name": "Milan", "abbreviation": "MIL", "qualifier": "away" }
                    ]
                  },
                  "sport_event_status": {
                    "status": "live",
                    "match_status": "2nd_half",
                    "home_score": 1,
                    "away_score": 1,
                    "clock": { "played": "71:14" }
                  },
                  "statistics": {
                    "totals": {
                      "competitors": [
                        { "id": "sr:c:1", "qualifier": "home", "statistics": { "ball_possession": 55, "corner_kicks": 6, "dangerous_attacks": 41 } },
                        { "id": "sr:c:2", "qualifier": "away", "statistics": { "ball_possession": 45, "corner_kicks": 4, "dangerous_attacks": 33 } }
                      ]
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val srDto = moshi.adapter(SportradarLiveSummariesResponseDto::class.java).fromJson(srJson)
        assertNotNull(srDto)
        val srMatch = LiveMatchMapper.mapSportradarSummary(
            srDto!!.summaries!!.first(),
            CompetitionCatalog.allCompetitions
        )
        assertNotNull(srMatch)
        assertEquals(DataProviderSource.SPORTRADAR, srMatch!!.dataSource)
        assertEquals(71, srMatch.minute)
        assertEquals(6, srMatch.statsHome.cornersTotal)
        assertEquals(41, srMatch.statsHome.dangerousAttacks)
    }

    @Test
    fun `moshi deserializes ESPN scoreboard with string or object score`() {
        val espnJson = """
            {
              "leagues": [{ "season": { "displayName": "2026/27" } }],
              "events": [
                {
                  "id": "701234",
                  "date": "2026-11-30T20:00Z",
                  "competitions": [
                    {
                      "status": { "displayClock": "48'", "type": { "name": "STATUS_IN_PROGRESS", "state": "in" } },
                      "competitors": [
                        { "homeAway": "home", "score": "1", "team": { "id": "101", "displayName": "Colo Colo", "shortDisplayName": "Colo Colo" }, "statistics": [{ "name": "wonCorners", "displayValue": "4" }] },
                        { "homeAway": "away", "score": { "value": 0 }, "team": { "id": "102", "displayName": "U. de Chile", "shortDisplayName": "U. de Chile" } }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val dto = moshi.adapter(EspnScoreboardDto::class.java).fromJson(espnJson)
        assertNotNull(dto)
        val chi1 = CompetitionCatalog.byId("chi_1")!!
        val matches = LiveMatchMapper.mapEspnScoreboard(dto!!, chi1)
        assertEquals(1, matches.size)
        val m = matches.first()
        assertEquals(1, m.homeScore)
        assertEquals(0, m.awayScore)
        assertEquals(4, m.statsHome.cornersTotal)
        assertEquals(48, m.minute)
    }
}
