package com.github.maplesukid.lreader.appgraph

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main entry point for the migrated graph; also accepts external text/plain files. */
class MigratedActivity : ComponentActivity() {

    private val graphViewModel: AppGraphViewModel by viewModels()
    private val incomingUri = MutableStateFlow<Uri?>(null)
    val incoming: kotlinx.coroutines.flow.StateFlow<Uri?> = incomingUri.asStateFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingUri.value = extractUri(intent)
        setContent {
            MaterialTheme {
                MigratedRoot(graph = graphViewModel.graph, incoming = incoming)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingUri.value = extractUri(intent)
    }

    private fun extractUri(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        else -> null
    }
}
