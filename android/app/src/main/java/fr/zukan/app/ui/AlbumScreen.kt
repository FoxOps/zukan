package fr.zukan.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import fr.zukan.app.R
import fr.zukan.app.data.ItemOut
import fr.zukan.app.data.ValueOut
import fr.zukan.app.data.runCatchingCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

private data class AlbumSnapshot(val value: ValueOut, val shelf: List<ItemOut>)

/** Stock and market data are read from the signed-in instance. Opening a tile preserves its lot. */
@Composable
fun AlbumScreen(
    env: Env,
    onScan: () -> Unit,
    onCollection: () -> Unit,
    onFinance: () -> Unit,
    onDecks: () -> Unit,
    onBinder: () -> Unit,
    onMenu: () -> Unit,
    onCard: (ItemOut) -> Unit,
) {
    val api = env.api
    var snapshot by remember(api) { mutableStateOf<AlbumSnapshot?>(null) }
    var failure by remember(api) { mutableStateOf<String?>(null) }
    var reload by rememberSaveable { mutableIntStateOf(0) }
    val message = errorText()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(api, env.stockVersion, reload) {
        if (api == null) return@LaunchedEffect
        failure = null
        runCatchingCancellable {
            coroutineScope {
                val value = async { api.collectionValue() }
                val items = api.collection(sort = CollectionSort.UPDATED.api, pageSize = 3).items
                AlbumSnapshot(value.await(), items)
            }
        }.onSuccess { snapshot = it }.onFailure { failure = message(it) }
    }
    val data = snapshot
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                AlbumBrandSignature()
                IconButton(onClick = onMenu) { ZIcon(R.drawable.ic_menu, stringResource(R.string.menu_open)) }
            }
        }
        item {
            AlbumSurface {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.collection_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                        data?.value?.quantity?.let { Text(pluralStringResource(R.plurals.cards_count, it, it)) }
                    }
                    if (data != null && LocalDensity.current.fontScale < 1.5f) {
                        val art = data.shelf.filter { it.image != null }
                        if (art.isNotEmpty()) Box(Modifier.width(116.dp).height(104.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                            art.forEachIndexed { index, item ->
                                val offset = index - (art.size - 1) / 2f
                                CardPicture(thumbLink(item.image), env.imageUrl, env.imageLoader, Modifier.offset(x = (offset * 22).dp).width(56.dp).rotate(offset * 12f))
                            }
                        }
                    }
                }
                GoldButton(stringResource(R.string.scan_title), onScan, icon = R.drawable.ic_scan)
            }
        }
        failure?.let { item { ErrorCard(it) { reload++ } } }
        if (data == null && failure == null) item { Loading() }
        if (data != null) {
            item {
                AlbumSectionHeading(stringResource(R.string.album_cards)) {
                    TextButton(onClick = onCollection) { Text(stringResource(R.string.album_view_all)) }
                }
            }
            if (data.shelf.isEmpty()) item { MessageCard(stringResource(R.string.collection_empty), stringResource(R.string.collection_empty_help)) }
            else item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    data.shelf.forEach { item ->
                        AlbumShelfCard(
                            shownName(item.name, item.translation),
                            listOfNotNull(item.set?.code, item.collectorNumber).joinToString(" "),
                            { onCard(item) }, Modifier.weight(1f),
                        ) { CardPicture(thumbLink(item.image), env.imageUrl, env.imageLoader, Modifier.width(64.dp), landscape = item.orientation == "landscape") }
                    }
                }
            }
        }
        if ("decks" in env.modules || "binder" in env.modules) {
            item { AlbumSectionHeading(stringResource(R.string.album_storage)) }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if ("decks" in env.modules) OutlinedButton(onClick = onDecks, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.nav_decks)) }
                    if ("binder" in env.modules) OutlinedButton(onClick = onBinder, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.nav_binder)) }
                }
            }
        }
        data?.value?.let { v ->
            item {
                AlbumSectionHeading(stringResource(R.string.collection_value)) {
                    TextButton(onClick = onFinance) { Text(stringResource(R.string.nav_finance)) }
                }
                Text(money(v.total, v.currency), style = MaterialTheme.typography.headlineSmall)
                v.totals.filter { it.currency != v.currency }.forEach { Text(money(it.total, it.currency)) }
            }
        }
    }
}
