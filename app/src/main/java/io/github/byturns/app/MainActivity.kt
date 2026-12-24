package io.github.byturns.app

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
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (BuildConfig.TRIAL && savedInstanceState == null && intent.getBooleanExtra("sample", false)) {
            lifecycleScope.launch { TrialData.addTo((application as ByturnsApp).store) }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { model.keepUpToDate() }
        }
        setContent { AppUi(model) }
    }
}
