package fr.zukan.app.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import fr.zukan.app.R
import fr.zukan.app.log.ZLog
import fr.zukan.app.log.ZTag
import fr.zukan.app.data.ItemOut
import fr.zukan.app.data.ValueOut
import fr.zukan.app.data.runCatchingCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private data class AlbumSnapshot(val value: ValueOut?, val shelf: List<ItemOut>)

/** Longest wait for one of the Album's calls before offering "Try again". */
private const val ALBUM_TIMEOUT_MS = 20_000L

/** One home screen call: its result, or a failure (also when it takes too long: a timeout is
 * a cancellation, which [runCatchingCancellable] would let through and leave the spinner). */
private suspend fun <T> albumCall(name: String, block: suspend () -> T): Result<T> {
    val start = android.os.SystemClock.elapsedRealtime()
    val result = runCatchingCancellable {
        withTimeoutOrNull(ALBUM_TIMEOUT_MS) { block() } ?: throw java.io.InterruptedIOException("timeout")
    }
    val took = android.os.SystemClock.elapsedRealtime() - start
    result.onSuccess { ZLog.d(ZTag.SYNC) { "home $name loaded took=${took}ms" } }
        .onFailure { ZLog.w(ZTag.SYNC, "home $name failed took=${took}ms: $it") }
    return result
}

/** Home (ref. 01-album). Stock and market data are read from the signed-in instance; opening a
 * tile opens that exact lot. ☰ opens the side menu. */
@Composable
fun AlbumScreen(
    env: Env,
    onScan: () -> Unit,
    onCollection: () -> Unit,
    onFinance: () -> Unit,
    onDecks: () -> Unit,
    onBinder: () -> Unit,
    onCard: (ItemOut) -> Unit,
) {
    val api = env.api
    // The shelf and the value load apart: one slow or failing call never holds the other.
    // What was shown stays while it reloads; a call that hangs ends in "Try again".
    var shelf by remember(api) { mutableStateOf<List<ItemOut>?>(null) }
    var value by remember(api) { mutableStateOf<ValueOut?>(null) }
    var failure by remember(api) { mutableStateOf<String?>(null) }
    var reload by rememberSaveable { mutableIntStateOf(0) }
    val message = errorText()
    OnReturnToApp { reload++ }
    DisposableEffect(Unit) {
        ZLog.v(ZTag.UI) { "home composed" }
        onDispose { ZLog.v(ZTag.UI) { "home disposed" } }
    }
    LaunchedEffect(api, env.stockVersion, reload) {
        if (api == null) {
            ZLog.d(ZTag.SYNC) { "home: no server client yet" }
            return@LaunchedEffect
        }
        failure = null
        // The keys of this load: a loop shows up as the same keys loading again and again.
        ZLog.d(ZTag.SYNC) { "home load: client=${System.identityHashCode(api)} stock=${env.stockVersion} reload=$reload" }
        launch {
            albumCall("value") { api.collectionValue() }
                .onSuccess { value = it }
                .onFailure { if (value == null) failure = message(it) }
        }
        albumCall("shelf") { api.collection(sort = CollectionSort.UPDATED.api, pageSize = 3).items }
            .onSuccess { shelf = it }
            .onFailure { if (shelf == null) failure = message(it) }
    }
    val data = shelf?.let { AlbumSnapshot(value, it) }
    val openMenu = LocalOpenMenu.current
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                AlbumBrandSignature(Modifier.weight(1f, fill = false))
                if (openMenu != null) IconButton(onClick = openMenu) { ZIcon(R.drawable.ic_menu, stringResource(R.string.menu_open)) }
            }
        }
        item {
            AlbumSurface {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.collection_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                        value?.quantity?.let {
                            Text(pluralStringResource(R.plurals.cards_count, it, it), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    // Decorative fan of the latest cards; big fonts give its room to the text.
                    if (data != null && LocalDensity.current.fontScale < 1.5f) {
                        val art = data.shelf.filter { it.image != null }
                        if (art.isNotEmpty()) Box(Modifier.width(124.dp).height(112.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                            art.forEachIndexed { index, item ->
                                val offset = index - (art.size - 1) / 2f
                                CardPicture(
                                    thumbLink(item.image), env.imageUrl, env.imageLoader,
                                    Modifier.offset(x = (offset * 24).dp).width(60.dp).rotate(offset * 12f),
                                    landscape = item.orientation == "landscape",
                                )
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
                    TextButton(onClick = onCollection, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.album_view_all), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (data.shelf.isEmpty()) {
                item {
                    MessageCard(
                        stringResource(R.string.collection_empty), stringResource(R.string.collection_empty_help), icon = R.drawable.ic_collection,
                        action = { GoldButton(stringResource(R.string.album_scan_first), onScan, Modifier.wrapContentWidth(), icon = R.drawable.ic_scan) },
                    )
                }
            } else {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        data.shelf.forEach { item ->
                            AlbumShelfCard(
                                shownName(item.name, item.translation),
                                listOfNotNull(item.set?.code, item.collectorNumber).joinToString(" "),
                                { onCard(item) }, Modifier.weight(1f),
                            ) { CardPicture(thumbLink(item.image), env.imageUrl, env.imageLoader, Modifier.width(72.dp), landscape = item.orientation == "landscape") }
                        }
                        // Keep tiles the same width when there are fewer than three.
                        repeat(3 - data.shelf.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        if ("decks" in env.modules || "binder" in env.modules) {
            item { AlbumSectionHeading(stringResource(R.string.album_storage)) }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if ("decks" in env.modules) OutlineAction(stringResource(R.string.nav_decks), onDecks, Modifier.weight(1f), icon = R.drawable.ic_deck)
                    if ("binder" in env.modules) OutlineAction(stringResource(R.string.nav_binder), onBinder, Modifier.weight(1f), icon = R.drawable.ic_binder)
                }
            }
        }
        value?.let { v ->
            item {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                ValueLine(v, env, onFinance)
            }
        }
    }
}

/** "Estimated value · source · currency … amount ›" opening Finance; other currencies keep
 * their own totals under it. */
@Composable
private fun ValueLine(v: ValueOut, env: Env, onFinance: () -> Unit) {
    val source = env.games.flatMap { it.priceSources }.firstOrNull { it.id == env.priceSources.firstOrNull() }?.name
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onFinance).heightIn(min = 64.dp).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.album_value_estimated), style = MaterialTheme.typography.titleMedium)
            Text(listOfNotNull(source, v.currency).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(money(v.total, v.currency), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End)
            v.totals.filter { it.currency != v.currency }.forEach {
                Text(money(it.total, it.currency), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ZIcon(R.drawable.ic_chevron, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
