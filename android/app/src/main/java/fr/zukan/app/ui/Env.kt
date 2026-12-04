package fr.zukan.app.ui

import androidx.compose.material3.SnackbarHostState
import coil3.ImageLoader
import fr.zukan.app.data.GameOut
import fr.zukan.app.data.ZukanApi

/** What the screens the web had first (drawer screens, card page) share: the server, the
 * games, pictures, and the way to another screen (a card, a list, a deck, a followed set). */
class Env(
    val api: ZukanApi?,
    // Every game of the server, and those shown in the settings (catalog).
    val games: List<GameOut>,
    val catalog: List<GameOut>,
    // The user's price sources, main one first.
    val priceSources: List<String>,
    val modules: List<String>,
    val imageUrl: (String?) -> String?,
    val imageLoader: ImageLoader,
    val snackbar: SnackbarHostState,
    val openCard: (cardId: Int, printingId: Int?) -> Unit,
    val openList: (Int) -> Unit,
    val openDeck: (Int) -> Unit,
    val openBinder: (Int) -> Unit,
    // A change of the collection (deck set-aside, binder tick): other screens reload.
    val stockVersion: Int,
    val onStockChanged: () -> Unit,
) {
    fun game(id: String?) = games.firstOrNull { it.id == id }
    fun gameName(id: String?) = game(id)?.name ?: id.orEmpty()
    fun hasModule(module: String) = module in modules
}
