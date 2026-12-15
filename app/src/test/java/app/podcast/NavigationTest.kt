package app.podcast

import app.podcast.ui.Screen
import app.podcast.ui.screenFromToken
import app.podcast.ui.toToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationTest {
    @Test
    fun everyScreenIsRestored() {
        listOf(
            Screen.Home, Screen.Search, Screen.Show("itunes:1"), Screen.Episode("itunes:1:abc"),
            Screen.TopicShows(null), Screen.TopicShows("TV & Film"), Screen.NewEpisodes, Screen.Downloads,
            Screen.History, Screen.Player, Screen.Settings, Screen.Licenses,
        ).forEach { assertEquals(it, screenFromToken(it.toToken())) }
    }

    @Test
    fun unknownTextIsIgnored() {
        assertNull(screenFromToken("show:"))
        assertNull(screenFromToken("gone"))
    }
}
