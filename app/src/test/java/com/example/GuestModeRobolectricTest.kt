package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.GuestPredictionLogEntity
import com.example.data.local.GuestSessionStore
import com.example.data.local.GuestTrackedMatchEntity
import com.example.data.local.RadarDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GuestModeRobolectricTest {

    private lateinit var db: RadarDatabase
    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, RadarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `guest session store toggles persistence`() = runTest {
        val store = GuestSessionStore(context)
        assertFalse(store.isGuestModeFlow.first())
        store.setGuestMode(true)
        assertTrue(store.isGuestModeFlow.first())
        store.setGuestMode(false)
        assertFalse(store.isGuestModeFlow.first())
    }

    @Test
    fun `guest prediction log and pinned match persist locally in Room`() = runTest {
        val dao = db.radarDao()
        val now = 1_700_000_000_000L
        dao.upsertGuestPredictionLog(
            GuestPredictionLogEntity(
                id = "g1",
                matchId = "m1",
                matchTitle = "ARS vs CHE",
                competitionName = "Premier League",
                minute = 62L,
                market = "NEXT_CORNER",
                selection = "Local (5 min)",
                modelProbability = 0.72,
                decimalOdds = 1.65,
                expectedValue = 0.188,
                methodology = "Poisson dinámico",
                status = "PENDING",
                outcome = null,
                brierContribution = null,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
        dao.settleGuestPredictionLog(
            logId = "g1",
            status = "WON",
            outcome = 1L,
            brierContribution = 0.0784,
            updatedAtMs = now + 5000L
        )
        val logs = dao.observeGuestPredictionLogs().first()
        assertEquals(1, logs.size)
        assertEquals("WON", logs.first().status)
        assertEquals(1L, logs.first().outcome)

        dao.upsertGuestTrackedMatch(
            GuestTrackedMatchEntity(
                matchId = "m1",
                competitionId = "eng_1",
                homeTeam = "Arsenal",
                awayTeam = "Chelsea",
                notes = null,
                alertsEnabled = true,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
        val tracked = dao.observeGuestTrackedMatches().first()
        assertEquals(1, tracked.size)
        assertEquals("Arsenal", tracked.first().homeTeam)
    }
}
