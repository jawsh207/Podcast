package app.listen.podcast

import app.listen.podcast.ui.Screen
import app.listen.podcast.ui.screenFromToken
import app.listen.podcast.ui.toToken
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
