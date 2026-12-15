package app.listen.podcast

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.listen.podcast.ui.PodcastApp
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.theme.PodcastTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class MainActivity : ComponentActivity() {
    private val openPlayerRequests = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeOpenPlayerIntent(intent)
        enableEdgeToEdge()
        setContent {
            val podcastViewModel: PodcastViewModel = viewModel()
            val stored by podcastViewModel.stored.collectAsStateWithLifecycle()
            val openPlayerRequest by openPlayerRequests.collectAsStateWithLifecycle()
            PodcastTheme(themeMode = stored.settings.theme) {
                PodcastApp(
                    viewModel = podcastViewModel,
                    openPlayerRequest = openPlayerRequest,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenPlayerIntent(intent)
    }

    /** A tap on the playback notification asks the Compose app to show Now playing. */
    private fun consumeOpenPlayerIntent(intent: Intent?) {
        if (intent?.action == ACTION_OPEN_PLAYER) {
            intent.action = null
            openPlayerRequests.update { it + 1 }
        }
    }

    companion object {
        const val ACTION_OPEN_PLAYER = "app.listen.podcast.action.OPEN_PLAYER"
    }
}
