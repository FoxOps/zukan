package fr.zukan.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.svg.SvgDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import fr.zukan.app.data.AppLanguage
import fr.zukan.app.ui.BinderScreen
import fr.zukan.app.ui.CardDetailsSheet
import fr.zukan.app.ui.DecksScreen
import fr.zukan.app.ui.Env
import fr.zukan.app.ui.FinanceScreen
import fr.zukan.app.ui.LocalOpenMenu
import fr.zukan.app.ui.OverviewScreen
import fr.zukan.app.ui.CollectionScreen
import fr.zukan.app.ui.CollectionViewModel
import fr.zukan.app.ui.SearchViewModel
import fr.zukan.app.ui.ZukanTheme
import fr.zukan.app.ui.LoginScreen
import fr.zukan.app.ui.ScanScreen
import fr.zukan.app.ui.ScanViewModel
import fr.zukan.app.ui.SearchScreen
import fr.zukan.app.ui.SessionViewModel
import fr.zukan.app.ui.SettingsScreen
import fr.zukan.app.ui.ShoppingScreen
import fr.zukan.app.ui.UpdateDialog
import fr.zukan.app.ui.UpdateViewModel
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Surface
import fr.zukan.app.ui.AlbumBrandSignature
import fr.zukan.app.ui.AlbumScreen
import fr.zukan.app.ui.ZIcon

class MainActivity : ComponentActivity() {
    private val session: SessionViewModel by viewModels()
    private val scan: ScanViewModel by viewModels()
    private val updates: UpdateViewModel by viewModels()
    private val collection: CollectionViewModel by viewModels()
    private val search: SearchViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val theme by session.settings.collectAsStateWithLifecycle()
            ZukanTheme(theme.theme) { App(session, scan, updates, collection, search, application as ZukanApp) }
        }
    }
}

/** Destinations of the four-tab Album navigation. [module]: shown only when the user has that optional module on. */
private enum class Tab(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    val bottom: Boolean = true,
    val module: String? = null,
    @StringRes val drawerLabel: Int = label,
) {
    ALBUM(R.string.album_nav, R.drawable.ic_home),
    OVERVIEW(R.string.nav_overview, R.drawable.ic_home, bottom = false),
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

/** The menu and the More screen share the same ordered destinations and module gates. */
private val DRAWER = listOf(Tab.ALBUM, Tab.COLLECTION, Tab.SEARCH, Tab.SCAN, Tab.DECKS, Tab.BINDER, Tab.SHOPPING, Tab.OVERVIEW, Tab.FINANCE, Tab.SETTINGS)

@Composable
private fun ZukanDrawer(tab: Tab, modules: List<String>, onTab: (Tab) -> Unit) {
    ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.padding(horizontal = 28.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            AlbumBrandSignature()
        }
        DRAWER.filter { it.module == null || it.module in modules }.forEach { t ->
            NavigationDrawerItem(
                label = { Text(stringResource(t.drawerLabel), fontWeight = if (tab == t) FontWeight.Bold else null) },
                icon = { ZIcon(t.icon, contentDescription = null) },
                selected = tab == t,
                onClick = { onTab(t) },
                colors = NavigationDrawerItemDefaults.colors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    unselectedContainerColor = Color.Transparent,
                ),
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}

@Composable
private fun AlbumDestinations(modules: List<String>, onTab: (Tab) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text(stringResource(R.string.album_sections), style = MaterialTheme.typography.headlineLarge) }
        DRAWER.filter { it.module == null || it.module in modules }.forEach { destination ->
            item(key = destination.name) {
                Surface(
                    onClick = { onTab(destination) },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ZIcon(destination.icon, null)
                        Text(stringResource(destination.drawerLabel))
                    }
                }
            }
        }
    }
}

/** Keep the parent destination selected while its secondary screen is open. */
@Composable
private fun ZukanNavigationBar(tab: Tab, tabs: List<Tab>, onTab: (Tab) -> Unit) {
    val selected = when (tab) {
        Tab.SCAN, Tab.COLLECTION -> Tab.ALBUM
        Tab.OVERVIEW, Tab.FINANCE, Tab.BINDER, Tab.DECKS, Tab.SETTINGS -> Tab.MORE
        else -> tab
    }
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            tabs.forEach { t ->
                NavigationBarItem(
                    selected = selected == t,
                    onClick = { onTab(t) },
                    icon = { ZIcon(t.icon, contentDescription = null) },
                    // One line: long labels (German "Einstellungen") on big fonts end with "…".
                    label = { Text(stringResource(t.label), fontWeight = if (selected == t) FontWeight.Bold else null, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedTextColor = MaterialTheme.colorScheme.onSurface,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
            }
        }
    }
}

@Composable
private fun App(
    session: SessionViewModel,
    scan: ScanViewModel,
    updates: UpdateViewModel,
    collection: CollectionViewModel,
    search: SearchViewModel,
    app: ZukanApp,
) {
    val state by session.state.collectAsStateWithLifecycle()
    val settings by session.settings.collectAsStateWithLifecycle()
    val scanState by scan.state.collectAsStateWithLifecycle()
    val details by scan.details.collectAsStateWithLifecycle()
    val client by app.client.collectAsStateWithLifecycle()
    val updateState by updates.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = LocalActivity.current
    val undoLabel = stringResource(R.string.undo)
    // Card images go through the authenticated HTTP client; caches outlive the client. The
    // loader of an ended session stops (its pictures are no longer asked for).
    val imageLoader = remember(client) {
        ImageLoader.Builder(context)
            .memoryCache { app.imageMemory }
            .diskCache { app.imageDisk }
            .components {
                client?.let { c -> add(OkHttpNetworkFetcherFactory(callFactory = { c.http })) }
                // Game symbols and rarity pictograms are SVG files.
                add(SvgDecoder.Factory())
            }
            .build()
    }
    // Not on leaving the screen (rotation): the memory cache is shared.
    val previousLoader = remember { arrayOfNulls<ImageLoader>(1) }
    LaunchedEffect(imageLoader) {
        previousLoader[0]?.takeIf { it !== imageLoader }?.shutdown()
        previousLoader[0] = imageLoader
    }
    val imageUrl = { path: String? -> client?.imageUrl(path) }

    when {
        state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        !state.loggedIn -> Scaffold { padding -> Box(Modifier.padding(padding)) { LoginScreen(session, state) } }
        else -> {
            // The album is the home screen; back from another tab returns to it.
            var tab by rememberSaveable { mutableStateOf(Tab.ALBUM) }
            val tabs = Tab.entries.filter { it.bottom }
            // A module turned off (here or on the web): its screen goes.
            LaunchedEffect(state.modules) { tab.module?.let { if (it !in state.modules) tab = Tab.ALBUM } }
            BackHandler(enabled = tab != Tab.ALBUM) { tab = Tab.ALBUM }
            val drawer = rememberDrawerState(DrawerValue.Closed)
            val drawerScope = rememberCoroutineScope()
            BackHandler(enabled = drawer.isOpen) { drawerScope.launch { drawer.close() } }
            // Lists, decks and followed sets opened from another screen (a deck's list, a
            // list's deck): the screen shows that one; null: its overview.
            var openList by rememberSaveable { mutableStateOf<Int?>(null) }
            var openDeck by rememberSaveable { mutableStateOf<Int?>(null) }
            var openBinder by rememberSaveable { mutableStateOf<Int?>(null) }
            var stockChanges by rememberSaveable { mutableIntStateOf(0) }
            val snackbar = remember { SnackbarHostState() }
            val tabStates = rememberSaveableStateHolder()
            // Offers a newer app (asks before downloading anything).
            LaunchedEffect(Unit) { updates.checkAutomatically() }
            // Settings shared with the web UI may have changed there.
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { session.refreshAccount() }
            // Interface language: one picked on the account (shared with the web UI), else the
            // phone's (the server took it from Accept-Language for card names and pictures).
            LaunchedEffect(state.serverLanguage, state.languageChosen) {
                val server = state.serverLanguage?.takeIf { it in AppLanguage.SUPPORTED } ?: return@LaunchedEffect
                if (state.languageChosen) {
                    if (server != AppLanguage.chosen(context)) activity?.let { AppLanguage.choose(it, server) }
                } else if (AppLanguage.chosen(context) != null) {
                    activity?.let { AppLanguage.choose(it, null) }
                }
            }
            UpdateDialog(updates, updateState)
            LaunchedEffect(scanState.undo) {
                val undo = scanState.undo ?: return@LaunchedEffect
                val result = snackbar.showSnackbar(undo.text, actionLabel = undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) scan.undo() else scan.consumeUndo()
            }
            LaunchedEffect(scanState.message, state.error, state.notice) {
                val message = scanState.message ?: state.error ?: state.notice ?: return@LaunchedEffect
                snackbar.showSnackbar(message)
                scan.consumeMessage()
                session.clearError()
            }
            val env = Env(
                api = client?.api,
                games = state.games,
                catalog = state.catalog,
                priceSources = state.priceSources,
                modules = state.modules,
                imageUrl = imageUrl,
                imageLoader = imageLoader,
                snackbar = snackbar,
                openCard = { cardId, printingId -> scan.openCard(cardId, printingId) },
                openList = { openList = it; tab = Tab.SHOPPING },
                openDeck = { openDeck = it; tab = Tab.DECKS },
                openBinder = { openBinder = it; tab = Tab.BINDER },
                stockVersion = scanState.stock.version + stockChanges,
                onStockChanged = { stockChanges++ },
            )
            ModalNavigationDrawer(
                drawerState = drawer,
                // Opened with ☰; swiping closes it.
                gesturesEnabled = drawer.isOpen,
                drawerContent = {
                    ZukanDrawer(tab, state.modules) {
                        tab = it
                        drawerScope.launch { drawer.close() }
                    }
                },
            ) {
            CompositionLocalProvider(LocalOpenMenu provides { drawerScope.launch { drawer.open() } }) {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = { ZukanNavigationBar(tab, tabs) { tab = it } },
            ) { padding ->
                Box(Modifier.padding(padding)) {
                    // Each tab keeps its saved state (scroll position, open filters) while
                    // another one is shown.
                    tabStates.SaveableStateProvider(tab.name) {
                    when (tab) {
                        Tab.ALBUM -> AlbumScreen(env,
                            onScan = { tab = Tab.SCAN }, onCollection = { tab = Tab.COLLECTION },
                            onFinance = { tab = Tab.FINANCE }, onDecks = { tab = Tab.DECKS },
                            onBinder = { tab = Tab.BINDER }, onMenu = { tab = Tab.MORE }, onCard = scan::openItem,
                        )
                        Tab.MORE -> AlbumDestinations(state.modules) { tab = it }
                        Tab.SCAN -> ScanScreen(scan, scanState, state.catalog, settings, state.priceSources, imageUrl, imageLoader, snackbar, onSearch = { tab = Tab.SEARCH }) { game ->
                            session.updateSettings { it.copy(game = game) }
                        }
                        Tab.COLLECTION -> CollectionScreen(
                            collection,
                            client?.api,
                            // Games shown in the settings, like scan and search.
                            state.catalog,
                            state.games.flatMap { it.priceSources }.firstOrNull { it.id == state.priceSources.firstOrNull() },
                            scanState.stock,
                            settings,
                            imageUrl,
                            imageLoader,
                            onGrid = { grid -> session.updateSettings { it.copy(collectionGrid = grid) } },
                            onAdjust = { item, delta -> scan.adjustItem(item, delta) },
                            // Over the collection: closing the card goes back to the same place.
                            onOpen = scan::openItem,
                        )
                        Tab.SEARCH -> SearchScreen(search, client?.api, settings.game, state.catalog, imageUrl, imageLoader, onScan = { tab = Tab.SCAN }, onPick = scan::openCard)
                        Tab.SHOPPING -> ShoppingScreen(env, openList, onOpen = { openList = it })
                        Tab.SETTINGS -> SettingsScreen(session, state, settings, updates, updateState)
                        Tab.OVERVIEW -> OverviewScreen(env)
                        Tab.FINANCE -> FinanceScreen(env)
                        Tab.DECKS -> DecksScreen(env, openDeck, onOpen = { openDeck = it })
                        Tab.BINDER -> BinderScreen(env, openBinder, onOpen = { openBinder = it })
                    }
                    }
                }
            }
            }
            }
            // A card opened from the collection or search: no camera, no tab change.
            details?.let { d ->
                CardDetailsSheet(scan, d, state.catalog, settings, state.priceSources, imageUrl, imageLoader, snackbar, env)
            }
        }
    }
}
