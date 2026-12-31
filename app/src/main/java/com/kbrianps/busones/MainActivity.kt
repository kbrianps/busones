package com.kbrianps.busones

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.kbrianps.busones.ui.BusonesViewModel
import com.kbrianps.busones.ui.screens.BusonesApp

class MainActivity : ComponentActivity() {
    private val viewModel: BusonesViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Só no primeiro onCreate: evita reabrir a linha ao girar a tela.
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            BusonesApp(viewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "busones" && data.host == "line") {
            val code = data.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return
            viewModel.selectLine(code)
        }
    }
}
