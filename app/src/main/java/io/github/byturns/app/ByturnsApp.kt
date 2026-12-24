package io.github.byturns.app

import android.app.Application
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.Store

class ByturnsApp : Application() {
    val store by lazy { Store(ByturnsDatabase.open(this)) }
}
