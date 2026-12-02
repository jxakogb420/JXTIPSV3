package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RadarDao {
    @Query("SELECT * FROM cached_matches ORDER BY lastUpdatedMs DESC")
    fun observeCachedMatches(): Flow<List<CachedMatchEntity>>

    @Query("SELECT * FROM cached_matches WHERE competitionId = :competitionId")
    suspend fun getMatchesForCompetition(competitionId: String): List<CachedMatchEntity>

    @Query("SELECT * FROM cached_matches ORDER BY lastUpdatedMs DESC LIMIT 60")
    suspend fun getAllCachedMatchesOnce(): List<CachedMatchEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMatches(items: List<CachedMatchEntity>)

    @Query("SELECT * FROM match_time_snapshots WHERE matchId = :matchId ORDER BY minute ASC")
    fun observeSnapshots(matchId: String): Flow<List<TimeSnapshotEntity>>

    @Query("SELECT * FROM match_time_snapshots WHERE matchId = :matchId ORDER BY minute ASC")
    suspend fun getSnapshotsOnce(matchId: String): List<TimeSnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshot(snapshot: TimeSnapshotEntity)

    @Query("DELETE FROM cached_matches WHERE lastUpdatedMs < :olderThanMs")
    suspend fun pruneOldCache(olderThanMs: Long)

    @Query("SELECT * FROM guest_prediction_logs ORDER BY createdAtMs DESC")
    fun observeGuestPredictionLogs(): Flow<List<GuestPredictionLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGuestPredictionLog(log: GuestPredictionLogEntity)

    @Query(
        "UPDATE guest_prediction_logs " +
            "SET status = :status, outcome = :outcome, brierContribution = :brierContribution, updatedAtMs = :updatedAtMs " +
            "WHERE id = :logId"
    )
    suspend fun settleGuestPredictionLog(
        logId: String,
        status: String,
        outcome: Long?,
        brierContribution: Double?,
        updatedAtMs: Long
    )

    @Query("DELETE FROM guest_prediction_logs WHERE id = :logId")
    suspend fun deleteGuestPredictionLog(logId: String)

    @Query("SELECT * FROM guest_tracked_matches ORDER BY createdAtMs DESC")
    fun observeGuestTrackedMatches(): Flow<List<GuestTrackedMatchEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGuestTrackedMatch(item: GuestTrackedMatchEntity)

    @Query("DELETE FROM guest_tracked_matches WHERE matchId = :matchId")
    suspend fun deleteGuestTrackedMatch(matchId: String)

    @Query("UPDATE guest_tracked_matches SET alertsEnabled = :enabled, updatedAtMs = :updatedAtMs WHERE matchId = :matchId")
    suspend fun updateGuestMatchAlerts(matchId: String, enabled: Boolean, updatedAtMs: Long)
}
