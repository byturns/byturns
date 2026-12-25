package io.github.byturns.app

import android.app.Application
import androidx.work.Configuration
import io.github.byturns.app.backup.Backups
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.Store
import io.github.byturns.app.remind.Reminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/** The scheduler is only started when it is first needed, so it doesn't slow down opening the app. */
class ByturnsApp : Application(), Configuration.Provider {
    private val db by lazy { ByturnsDatabase.open(this) }
    val store by lazy { Store(db) }
    val backups by lazy { Backups(this, db, store) }
    val reminders by lazy { Reminders(this, store) }

    /** For work that has to finish even if the screen it began on is closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var following = false

    /** Keeps the reminders in step while the app is in use. Otherwise the alarm looks for itself. */
    fun followChanges() {
        if (following) return
        following = true
        scope.launch {
            combine(store.lists.watchChecklists(), store.lists.watchItems(), store.lists.watchSettings(), store.history.watchLastChange()) { _, _, _, _ -> }
                .conflate().collect { reminders.refresh(); delay(500) }
        }
    }

    override val workManagerConfiguration get() = Configuration.Builder().build()
}
