package io.github.byturns.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.byturns.app.data.TrialData
import io.github.byturns.app.ui.AppUi
import io.github.byturns.app.ui.AppViewModel
import io.github.byturns.app.ui.incoming
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (BuildConfig.TRIAL && savedInstanceState == null && intent.getBooleanExtra("sample", false)) {
            lifecycleScope.launch { TrialData.addTo((application as ByturnsApp).store) }
        }
        // Not again when the screen turns, or when it is reopened from the recent apps.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) receive(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { model.keepUpToDate() }
        }
        setContent { AppUi(model) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** Text shared by another app, or a text file opened with this one. */
    private fun receive(intent: Intent) {
        lifecycleScope.launch { intent.incoming(this@MainActivity)?.let { model.incoming.value = it } }
    }
}
