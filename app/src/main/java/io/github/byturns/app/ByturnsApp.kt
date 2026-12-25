package io.github.byturns.app

import android.app.Application
import androidx.work.Configuration
import io.github.byturns.app.backup.Backups
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.Store

/** The scheduler is only started when it is first needed, so it doesn't slow down opening the app. */
class ByturnsApp : Application(), Configuration.Provider {
    private val db by lazy { ByturnsDatabase.open(this) }
    val store by lazy { Store(db) }
    val backups by lazy { Backups(this, db, store) }
    override val workManagerConfiguration get() = Configuration.Builder().build()
}
