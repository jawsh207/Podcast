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
    private val openEpisodeRequests = MutableStateFlow<OpenEpisode?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consume(intent)
        enableEdgeToEdge()
        setContent {
            val podcastViewModel: PodcastViewModel = viewModel()
            val stored by podcastViewModel.stored.collectAsStateWithLifecycle()
            val openPlayerRequest by openPlayerRequests.collectAsStateWithLifecycle()
            val openEpisode by openEpisodeRequests.collectAsStateWithLifecycle()
            PodcastTheme(themeMode = stored.settings.theme) {
                PodcastApp(
                    viewModel = podcastViewModel,
                    openPlayerRequest = openPlayerRequest,
                    openEpisode = openEpisode,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consume(intent)
    }

    /** Taps on the widget and on notifications ask for Now playing or for an episode's page, once. */
    private fun consume(intent: Intent?) {
        when (intent?.action) {
            ACTION_OPEN_PLAYER -> openPlayerRequests.update { it + 1 }
            ACTION_OPEN_EPISODE -> intent.getStringExtra(EXTRA_EPISODE)?.let { openEpisodeRequests.value = OpenEpisode(it) }
            else -> return
        }
        intent.action = null
    }

    companion object {
        const val ACTION_OPEN_PLAYER = "app.listen.podcast.action.OPEN_PLAYER"
        const val ACTION_OPEN_EPISODE = "app.listen.podcast.action.OPEN_EPISODE"
        const val EXTRA_EPISODE = "episode"
    }
}

/** A request to open an episode's page. Each is its own object, so asking twice for one episode works. */
class OpenEpisode(val id: String)
