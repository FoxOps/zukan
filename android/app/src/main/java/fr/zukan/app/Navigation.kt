package fr.zukan.app

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/** Destinations of the four-tab Album navigation (Album, Catalogue, Purchases, More).
 * [module]: shown only when the user has that optional module on. */
internal enum class Tab(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    val bottom: Boolean = true,
    val module: String? = null,
    @StringRes val drawerLabel: Int = label,
) {
    ALBUM(R.string.album_nav, R.drawable.ic_home),
    OVERVIEW(R.string.nav_overview, R.drawable.ic_spark, bottom = false),
    COLLECTION(R.string.tab_collection, R.drawable.ic_collection, bottom = false),
    FINANCE(R.string.nav_finance, R.drawable.ic_finance, bottom = false),
    DECKS(R.string.nav_decks, R.drawable.ic_deck, bottom = false, module = "decks"),
    BINDER(R.string.nav_binder, R.drawable.ic_binder, bottom = false, module = "binder"),
    SCAN(R.string.tab_scan, R.drawable.ic_scan, bottom = false),
    SEARCH(R.string.album_catalog, R.drawable.ic_search),
    // Every account (servers before 0.33: Decks module only, they refuse others).
    SHOPPING(R.string.album_shopping, R.drawable.ic_checklist, drawerLabel = R.string.nav_lists),
    SETTINGS(R.string.tab_settings, R.drawable.ic_settings, bottom = false),
    MORE(R.string.more, R.drawable.ic_menu),
}

/** A titled group of the More screen; the drawer lists the same destinations in this order. */
internal data class DestinationGroup(@StringRes val title: Int, val tabs: List<Tab>)

internal val DESTINATION_GROUPS = listOf(
    DestinationGroup(R.string.album_group_collection, listOf(Tab.ALBUM, Tab.COLLECTION, Tab.SEARCH, Tab.SCAN)),
    DestinationGroup(R.string.album_group_organise, listOf(Tab.DECKS, Tab.BINDER, Tab.SHOPPING)),
    DestinationGroup(R.string.album_group_tracking, listOf(Tab.OVERVIEW, Tab.FINANCE, Tab.SETTINGS)),
)

/** The groups with only the destinations the account's [modules] allow; empty groups go. */
internal fun visibleGroups(modules: Collection<String>): List<DestinationGroup> =
    DESTINATION_GROUPS
        .map { g -> g.copy(tabs = g.tabs.filter { it.module == null || it.module in modules }) }
        .filter { it.tabs.isNotEmpty() }

/** The bottom-bar item a destination belongs to (kept highlighted while it is open), which is
 * also where Back goes. The Album is the root. */
internal fun parentTab(tab: Tab): Tab = when (tab) {
    Tab.SCAN, Tab.COLLECTION -> Tab.ALBUM
    Tab.OVERVIEW, Tab.FINANCE, Tab.BINDER, Tab.DECKS, Tab.SETTINGS -> Tab.MORE
    else -> tab
}

/** Where Back goes from [tab]: its parent, then the Album; null on the Album (leave the app). */
internal fun backTarget(tab: Tab): Tab? = when {
    tab == Tab.ALBUM -> null
    parentTab(tab) != tab -> parentTab(tab)
    else -> Tab.ALBUM
}
