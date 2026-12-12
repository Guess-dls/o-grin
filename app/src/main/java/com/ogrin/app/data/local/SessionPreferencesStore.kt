package com.ogrin.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ogrin.app.data.model.TranslateSettings
import com.ogrin.app.data.model.UserSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "ogrin_session_store")

class SessionPreferencesStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val sessionMutex = Mutex()

    companion object {
        private val SESSION_KEY = stringPreferencesKey("session_json")
        private fun grinNotifsKey(userId: String) = booleanPreferencesKey("grin_notifs_$userId")
        private fun chatTranslateKey(userId: String, convId: String) =
            stringPreferencesKey("chat_translate_${userId}_$convId")
    }

    val sessionFlow: Flow<UserSession?> = context.dataStore.data.map { prefs ->
        prefs[SESSION_KEY]?.let { raw ->
            runCatching { json.decodeFromString<UserSession>(raw) }.getOrNull()
        }
    }

    suspend fun saveSession(session: UserSession?) {
        sessionMutex.withLock {
            context.dataStore.edit { prefs ->
                if (session == null) prefs.remove(SESSION_KEY)
                else prefs[SESSION_KEY] = json.encodeToString(session)
            }
        }
    }

    suspend fun updateSession(transform: (UserSession?) -> UserSession?): UserSession? {
        return sessionMutex.withLock {
            var next: UserSession? = null
            context.dataStore.edit { prefs ->
                val current = prefs[SESSION_KEY]?.let { raw ->
                    runCatching { json.decodeFromString<UserSession>(raw) }.getOrNull()
                }
                next = transform(current)
                if (next == null) prefs.remove(SESSION_KEY)
                else prefs[SESSION_KEY] = json.encodeToString(next)
            }
            next
        }
    }

    suspend fun getSession(): UserSession? = sessionFlow.first()

    fun observeGrinNotifs(userId: String): Flow<Boolean> {
        val key = grinNotifsKey(userId)
        return context.dataStore.data.map { prefs ->
            prefs[key] ?: false
        }
    }

    suspend fun setGrinNotifs(userId: String, enabled: Boolean) {
        val key = grinNotifsKey(userId)
        context.dataStore.edit { prefs ->
            prefs[key] = enabled
        }
    }

    fun observeChatTranslateOverride(userId: String, convId: String): Flow<TranslateSettings?> {
        val key = chatTranslateKey(userId, convId)
        return context.dataStore.data.map { prefs ->
            prefs[key]?.let { raw ->
                runCatching { json.decodeFromString<TranslateSettings>(raw) }.getOrNull()
            }
        }
    }

    suspend fun setChatTranslateOverride(userId: String, convId: String, settings: TranslateSettings?) {
        val key = chatTranslateKey(userId, convId)
        context.dataStore.edit { prefs ->
            if (settings == null) prefs.remove(key)
            else prefs[key] = json.encodeToString(settings)
        }
    }

    suspend fun clearUserScopedPreferences(userId: String) {
        val grinKey = grinNotifsKey(userId)
        val translatePrefix = "chat_translate_${userId}_"
        context.dataStore.edit { prefs ->
            prefs.remove(grinKey)
            val keysToRemove = prefs.asMap().keys.filter { it.name.startsWith(translatePrefix) }
            keysToRemove.forEach { prefs.remove(it) }
        }
    }
}
