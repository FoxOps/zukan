package fr.zukan.app

import fr.zukan.app.ui.addedValue
import fr.zukan.app.ui.progressFraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** L'Album design: navigation groups and Back, progress bars, value of an addition. */
class AlbumTest {
    @Test
    fun bottomBarHasTheFourAlbumDestinations() {
        assertEquals(listOf(Tab.ALBUM, Tab.SEARCH, Tab.SHOPPING, Tab.MORE), Tab.entries.filter { it.bottom })
    }

    @Test
    fun moreGroupsFollowTheAccountModules() {
        val all = visibleGroups(listOf("decks", "binder")).flatMap { it.tabs }
        assertTrue(Tab.DECKS in all && Tab.BINDER in all)
        val none = visibleGroups(emptyList()).flatMap { it.tabs }
        assertFalse(Tab.DECKS in none)
        assertFalse(Tab.BINDER in none)
        // Lists, finance and settings stay for every account.
        assertTrue(none.containsAll(listOf(Tab.SHOPPING, Tab.FINANCE, Tab.SETTINGS, Tab.OVERVIEW)))
        // Every destination but More itself is reachable from More (and the drawer).
        assertEquals(Tab.entries.toSet() - Tab.MORE, visibleGroups(listOf("decks", "binder")).flatMap { it.tabs }.toSet())
    }

    @Test
    fun backGoesToTheParentThenTheAlbum() {
        assertEquals(Tab.ALBUM, backTarget(Tab.SCAN))
        assertEquals(Tab.ALBUM, backTarget(Tab.COLLECTION))
        assertEquals(Tab.MORE, backTarget(Tab.DECKS))
        assertEquals(Tab.MORE, backTarget(Tab.SETTINGS))
        assertEquals(Tab.ALBUM, backTarget(Tab.MORE))
        assertEquals(Tab.ALBUM, backTarget(Tab.SEARCH))
        assertNull(backTarget(Tab.ALBUM))
        // The highlighted bottom item is the parent.
        assertEquals(Tab.MORE, parentTab(Tab.FINANCE))
        assertEquals(Tab.ALBUM, parentTab(Tab.SCAN))
        assertEquals(Tab.SHOPPING, parentTab(Tab.SHOPPING))
    }

    @Test
    fun progressIsTextOnlyWithoutTargetAndCappedAboveIt() {
        assertNull(progressFraction(3, 0))
        assertEquals(0.5f, progressFraction(2, 4)!!, 0.0001f)
        assertEquals(1f, progressFraction(5, 4)!!, 0.0001f)
        assertEquals(0f, progressFraction(-1, 4)!!, 0.0001f)
    }

    @Test
    fun valueOfAnAdditionMultipliesTheUnitPrice() {
        assertEquals("0.22", addedValue("0.11", 2))
        assertEquals("0.00", addedValue("0.00", 3))
        // A missing market price stays unknown (shown "Unavailable"), never zero.
        assertNull(addedValue(null, 2))
        assertNull(addedValue("n/a", 2))
    }
}
