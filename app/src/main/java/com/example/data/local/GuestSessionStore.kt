package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

const val GUEST_USER_ID = "guest_local"

private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "radar_session_prefs")

class GuestSessionStore(private val context: Context) {
    private val isGuestKey = booleanPreferencesKey("is_guest_mode")

    val isGuestModeFlow: Flow<Boolean> = context.applicationContext.sessionDataStore.data
        .map { prefs -> prefs[isGuestKey] ?: false }

    suspend fun setGuestMode(enabled: Boolean) {
        context.applicationContext.sessionDataStore.edit { prefs ->
            prefs[isGuestKey] = enabled
        }
    }
}
