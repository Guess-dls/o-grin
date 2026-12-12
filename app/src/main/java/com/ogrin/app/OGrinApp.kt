package com.ogrin.app

import android.app.Application
import com.ogrin.app.data.local.OGrinDatabase
import com.ogrin.app.data.local.SessionPreferencesStore
import com.ogrin.app.data.remote.SupabaseRestClient
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.notifications.OGrinNotificationManager

class OGrinApp : Application() {
    lateinit var repository: OGrinRepository
        private set

    lateinit var notificationManager: OGrinNotificationManager
        private set

    override fun onCreate() {
        super.onCreate()
        val db = OGrinDatabase.getInstance(this)
        val sessionStore = SessionPreferencesStore(this)
        val supabase = SupabaseRestClient()
        repository = OGrinRepository(
            context = this,
            dao = db.dao(),
            sessionStore = sessionStore,
            supabase = supabase
        )
        notificationManager = OGrinNotificationManager(this).apply {
            ensureChannel()
        }
    }
}
