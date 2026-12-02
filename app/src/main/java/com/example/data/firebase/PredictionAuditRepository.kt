package com.example.data.firebase

import android.content.Context
import com.example.R
import com.example.data.local.GUEST_USER_ID
import com.example.data.local.GuestPredictionLogEntity
import com.example.data.local.GuestTrackedMatchEntity
import com.example.data.local.RadarDao
import com.example.data.local.RadarDatabase
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Date
import java.util.UUID
import kotlin.math.pow

class PredictionAuditRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
    private val localDao: RadarDao? = null
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        localDao = RadarDatabase.getInstance(context.applicationContext).radarDao()
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("El usuario debe iniciar sesión con Google para sincronizar con Firestore.")

    private fun isGuestSession(userId: String): Boolean =
        userId == GUEST_USER_ID && auth.currentUser == null

    fun observePredictionLogs(userId: String): Flow<List<PredictionLog>> = flow {
        if (isGuestSession(userId)) {
            val dao = localDao
            if (dao == null) {
                emit(emptyList())
            } else {
                emitAll(dao.observeGuestPredictionLogs().map { entities -> entities.map { it.toDomain() } })
            }
            return@flow
        }

        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || uid != userId) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$userId/predictionLogs"
        emitAll(
            db.collection("users").document(userId).collection("predictionLogs")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PredictionLog::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeTrackedMatches(userId: String): Flow<List<TrackedMatch>> = flow {
        if (isGuestSession(userId)) {
            val dao = localDao
            if (dao == null) {
                emit(emptyList())
            } else {
                emitAll(dao.observeGuestTrackedMatches().map { entities -> entities.map { it.toDomain() } })
            }
            return@flow
        }

        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || uid != userId) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$userId/trackedMatches"
        emitAll(
            db.collection("users").document(userId).collection("trackedMatches")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        TrackedMatch::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun logPrediction(log: PredictionLog): Result<Unit> {
        if (isGuestSession(log.userId) && localDao != null) {
            return try {
                val now = System.currentTimeMillis()
                localDao.upsertGuestPredictionLog(
                    GuestPredictionLogEntity(
                        id = log.id.ifBlank { UUID.randomUUID().toString() },
                        matchId = log.matchId.take(64).ifBlank { "match_unknown" },
                        matchTitle = log.matchTitle.take(120).ifBlank { "Partido" },
                        competitionName = log.competitionName.take(80).ifBlank { "Competición" },
                        minute = log.minute.coerceIn(0L, 130L),
                        market = log.market.take(64).ifBlank { "MARKET" },
                        selection = log.selection.take(80).ifBlank { "Selección" },
                        modelProbability = log.modelProbability.coerceIn(0.0, 1.0),
                        decimalOdds = log.decimalOdds?.takeIf { it in 1.01..1000.0 },
                        expectedValue = log.expectedValue?.takeIf { it in -1.0..50.0 },
                        methodology = log.methodology.take(120).ifBlank { "Modelo Estadístico" },
                        status = PredictionStatus.PENDING.name,
                        outcome = null,
                        brierContribution = null,
                        createdAtMs = now,
                        updatedAtMs = now
                    )
                )
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/predictionLogs"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("predictionLogs").document()
            docPath = docRef.path
            docRef.set(log.toCreateMap(uid)).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun settlePrediction(
        log: PredictionLog,
        targetStatus: PredictionStatus
    ): Result<Unit> {
        if (isGuestSession(log.userId) && localDao != null) {
            return try {
                require(log.id.isNotBlank()) { "El ID de predicción es obligatorio." }
                require(targetStatus != PredictionStatus.PENDING) { "El estado final debe ser WON, LOST o VOID." }
                val outcomeVal = when (targetStatus) {
                    PredictionStatus.WON -> 1L
                    PredictionStatus.LOST -> 0L
                    else -> null
                }
                val brier = outcomeVal?.let {
                    (log.modelProbability.coerceIn(0.0, 1.0) - it.toDouble()).pow(2.0)
                }
                localDao.settleGuestPredictionLog(
                    logId = log.id,
                    status = targetStatus.name,
                    outcome = outcomeVal,
                    brierContribution = brier,
                    updatedAtMs = System.currentTimeMillis()
                )
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/predictionLogs/${log.id}"
        return try {
            val uid = requireUserId()
            require(log.id.isNotBlank()) { "El ID de predicción es obligatorio." }
            require(targetStatus != PredictionStatus.PENDING) { "El estado final debe ser WON, LOST o VOID." }
            val docRef = db.collection("users").document(uid)
                .collection("predictionLogs").document(log.id)
            docPath = docRef.path

            val updates = mutableMapOf<String, Any>(
                "status" to targetStatus.name,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (targetStatus == PredictionStatus.WON || targetStatus == PredictionStatus.LOST) {
                val outcomeVal = if (targetStatus == PredictionStatus.WON) 1L else 0L
                val brier = (log.modelProbability.coerceIn(0.0, 1.0) - outcomeVal.toDouble()).pow(2.0)
                updates["outcome"] = outcomeVal
                updates["brierContribution"] = brier
            }

            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deletePrediction(logId: String, userId: String = ""): Result<Unit> {
        if (isGuestSession(userId) && localDao != null) {
            return try {
                require(logId.isNotBlank()) { "ID inválido" }
                localDao.deleteGuestPredictionLog(logId)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/predictionLogs/$logId"
        return try {
            val uid = requireUserId()
            require(logId.isNotBlank()) { "ID inválido" }
            val docRef = db.collection("users").document(uid)
                .collection("predictionLogs").document(logId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun pinMatch(
        matchId: String,
        competitionId: String,
        homeTeam: String,
        awayTeam: String,
        notes: String? = null,
        userId: String = ""
    ): Result<Unit> {
        val safeId = sanitizeFirestoreId(matchId)
        if (isGuestSession(userId) && localDao != null) {
            return try {
                val now = System.currentTimeMillis()
                localDao.upsertGuestTrackedMatch(
                    GuestTrackedMatchEntity(
                        matchId = safeId.take(64),
                        competitionId = competitionId.take(64).ifBlank { "general" },
                        homeTeam = homeTeam.take(80).ifBlank { "Local" },
                        awayTeam = awayTeam.take(80).ifBlank { "Visitante" },
                        notes = notes?.take(300),
                        alertsEnabled = true,
                        createdAtMs = now,
                        updatedAtMs = now
                    )
                )
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/trackedMatches/$safeId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("trackedMatches").document(safeId)
            docPath = docRef.path
            val model = TrackedMatch(
                userId = uid,
                matchId = safeId,
                competitionId = competitionId,
                homeTeam = homeTeam,
                awayTeam = awayTeam,
                notes = notes,
                alertsEnabled = true
            )
            docRef.set(model.toCreateMap(uid)).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun unpinMatch(matchId: String, userId: String = ""): Result<Unit> {
        val safeId = sanitizeFirestoreId(matchId)
        if (isGuestSession(userId) && localDao != null) {
            return try {
                localDao.deleteGuestTrackedMatch(safeId.take(64))
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/trackedMatches/$safeId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("trackedMatches").document(safeId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleMatchAlerts(matchId: String, enabled: Boolean, userId: String = ""): Result<Unit> {
        val safeId = sanitizeFirestoreId(matchId)
        if (isGuestSession(userId) && localDao != null) {
            return try {
                localDao.updateGuestMatchAlerts(safeId.take(64), enabled, System.currentTimeMillis())
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/trackedMatches/$safeId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("trackedMatches").document(safeId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "alertsEnabled" to enabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    private fun GuestPredictionLogEntity.toDomain(): PredictionLog = PredictionLog(
        id = id,
        userId = GUEST_USER_ID,
        matchId = matchId,
        matchTitle = matchTitle,
        competitionName = competitionName,
        minute = minute,
        market = market,
        selection = selection,
        modelProbability = modelProbability,
        decimalOdds = decimalOdds,
        expectedValue = expectedValue,
        methodology = methodology,
        status = status,
        outcome = outcome,
        brierContribution = brierContribution,
        createdAt = Timestamp(Date(createdAtMs)),
        updatedAt = Timestamp(Date(updatedAtMs))
    )

    private fun GuestTrackedMatchEntity.toDomain(): TrackedMatch = TrackedMatch(
        id = matchId,
        userId = GUEST_USER_ID,
        matchId = matchId,
        competitionId = competitionId,
        homeTeam = homeTeam,
        awayTeam = awayTeam,
        notes = notes,
        alertsEnabled = alertsEnabled,
        createdAt = Timestamp(Date(createdAtMs)),
        updatedAt = Timestamp(Date(updatedAtMs))
    )
}
