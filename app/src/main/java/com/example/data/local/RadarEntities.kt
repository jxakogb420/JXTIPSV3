package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "cached_matches")
data class CachedMatchEntity(
    @PrimaryKey val matchId: String,
    val competitionId: String,
    val homeTeamName: String,
    val awayTeamName: String,
    val status: String,
    val minute: Int,
    val homeScore: Int?,
    val awayScore: Int?,
    val dataSource: String,
    val lastUpdatedMs: Long,
    val payloadJson: String
)

@Entity(
    tableName = "match_time_snapshots",
    primaryKeys = ["matchId", "minute"]
)
data class TimeSnapshotEntity(
    val matchId: String,
    val minute: Int,
    val homeCorners: Int,
    val awayCorners: Int,
    val homeShots: Int,
    val awayShots: Int,
    val homeDangerousAttacks: Int,
    val awayDangerousAttacks: Int,
    val homePossessionPct: Int,
    val recordedAtMs: Long,
    val homeFouls: Int? = null,
    val awayFouls: Int? = null,
    val homeYellowCards: Int? = null,
    val awayYellowCards: Int? = null,
    val homeRedCards: Int? = null,
    val awayRedCards: Int? = null
)

@Entity(tableName = "guest_prediction_logs")
data class GuestPredictionLogEntity(
    @PrimaryKey val id: String,
    val matchId: String,
    val matchTitle: String,
    val competitionName: String,
    val minute: Long,
    val market: String,
    val selection: String,
    val modelProbability: Double,
    val decimalOdds: Double?,
    val expectedValue: Double?,
    val methodology: String,
    val status: String,
    val outcome: Long?,
    val brierContribution: Double?,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(tableName = "guest_tracked_matches")
data class GuestTrackedMatchEntity(
    @PrimaryKey val matchId: String,
    val competitionId: String,
    val homeTeam: String,
    val awayTeam: String,
    val notes: String?,
    val alertsEnabled: Boolean,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

