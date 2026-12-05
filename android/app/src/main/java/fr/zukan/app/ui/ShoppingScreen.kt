package fr.zukan.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import fr.zukan.app.R
import fr.zukan.app.data.PrintingOut
import fr.zukan.app.data.ShoppingItemAddIn
import fr.zukan.app.data.ShoppingItemIn
import fr.zukan.app.data.ShoppingItemOut
import fr.zukan.app.data.ShoppingListIn
import fr.zukan.app.data.ShoppingListOut
import fr.zukan.app.data.ShoppingListRenameIn
import fr.zukan.app.data.ShoppingSyncOut
import fr.zukan.app.data.runCatchingCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException

/** Shopping lists: the user's own, or a deck's or a followed set's missing cards. Make a
 * list, add cards, change copies and editions, tick copies while buying, download it.
 * Ticking a card marks it bought on the list; it does not change the collection.
 * [openId]: the list shown (null: all lists), kept by the app so other screens open one. */
@Composable
fun ShoppingScreen(env: Env, openId: Int?, onOpen: (Int?) -> Unit) {
    BackHandler(enabled = openId != null) { onOpen(null) }
    if (openId == null) ShoppingLists(env, onOpen) else ShoppingListDetail(env, openId) { onOpen(null) }
}

@Composable
private fun ShoppingLists(env: Env, onOpen: (Int) -> Unit) {
    val api = env.api
    var lists by remember { mutableStateOf<List<ShoppingListOut>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    val message = errorText()
    val scope = rememberCoroutineScope()
    // Lists sent from the web meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(api, reload) {
        if (api == null) return@LaunchedEffect
        runCatching { api.shoppingLists() }
            .onSuccess { lists = it; error = null }
            .onFailure { error = message(it) }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader(stringResource(R.string.shopping_title), stringResource(R.string.shopping_subtitle)) }
        item { GoldButton(stringResource(R.string.shopping_new), { creating = true }, enabled = api != null) }
        val shown = lists
        when {
            error != null -> item { ErrorCard(error) { reload++ } }
            shown == null -> item { Loading() }
            shown.isEmpty() -> item { MessageCard(stringResource(R.string.shopping_empty), stringResource(R.string.shopping_empty_app)) }
            else -> items(shown, key = { it.id }) { list -> ShoppingListRow(env, list) { onOpen(list.id) } }
        }
    }
    if (creating) {
        NewListDialog(env, onDismiss = { creating = false }) { name, game ->
            creating = false
            scope.launch {
                runCatchingCancellable { api!!.createShoppingList(ShoppingListIn(name, game)) }
                    .onSuccess { onOpen(it.id) }
                    .onFailure { error = message(it) }
            }
        }
    }
}

/** Name and game of a new list (the games shown in the settings). */
@Composable
private fun NewListDialog(env: Env, onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    val games = env.catalog.ifEmpty { env.games }
    var name by remember { mutableStateOf("") }
    var game by remember { mutableStateOf(games.firstOrNull()?.id) }
    var picking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shopping_new_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.field_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                PickerRow(env.gameName(game).ifEmpty { stringResource(R.string.field_game) }, { picking = true })
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name.trim(), game!!) }, enabled = name.isNotBlank() && game != null) { Text(stringResource(R.string.action_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (picking) {
        GamePickerSheet(stringResource(R.string.field_game), games, game, { game = it; picking = false }) { picking = false }
    }
}

@Composable
private fun ShoppingListRow(env: Env, list: ShoppingListOut, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(list.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                ZIcon(R.drawable.ic_chevron, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                listOf(sourceName(list.source), env.gameName(list.gameId), list.createdAt.take(10)).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LabeledProgress(
                pluralStringResource(R.plurals.album_bought, list.copies, list.bought, list.copies) + if (list.complete) " · " + stringResource(R.string.shopping_complete) else "",
                list.bought, list.copies,
            )
        }
    }
}

@Composable
private fun sourceName(source: String?) = when (source) {
    "deck" -> stringResource(R.string.shopping_source_deck)
    "binder" -> stringResource(R.string.shopping_source_binder)
    else -> stringResource(R.string.shopping_source_own)
}

@Composable
private fun ShoppingListDetail(env: Env, id: Int, onBack: () -> Unit) {
    val api = env.api
    var list by remember { mutableStateOf<ShoppingListOut?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var downloadMenu by remember { mutableStateOf(false) }
    var editions by remember { mutableStateOf<ShoppingItemOut?>(null) }
    var busy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val message = errorText()
    val scope = rememberCoroutineScope()
    // Changes made on the web meanwhile (cards, copies, an update of its source).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(api, id, reload) {
        if (api == null) return@LaunchedEffect
        runCatching { api.shoppingList(id) }
            .onSuccess { list = it; error = null }
            .onFailure {
                // Deleted on the web, or by an update of its source with nothing left to buy.
                if (it is HttpException && it.code() == 404) onBack() else error = message(it)
            }
    }

    /** A change of the whole list (copies, editions, a card added or removed): the server's answer replaces it. */
    fun edit(call: suspend () -> ShoppingListOut) {
        busy = true
        scope.launch {
            runCatchingCancellable { call() }
                .onSuccess { list = it; error = null }
                .onFailure { error = message(it) }
            busy = false
        }
    }

    // Per item: the count last asked for, the count the server last confirmed, and one
    // write at a time (taps 1 then 2 must not reach the server as 2 then 1).
    val wanted = remember { mutableMapOf<Int, Int>() }
    val confirmed = remember { mutableMapOf<Int, Int>() }
    val writes = remember { mutableMapOf<Int, Mutex>() }

    fun setBought(item: ShoppingItemOut, count: Int) {
        val current = list ?: return
        confirmed.getOrPut(item.id) { current.items.firstOrNull { it.id == item.id }?.boughtCount ?: item.boughtCount }
        wanted[item.id] = count
        // Shown at once; the server's answer (or this item's last saved count) follows.
        list = current.withBought(item.id, count)
        scope.launch {
            writes.getOrPut(item.id) { Mutex() }.withLock {
                // A newer tap of this item came meanwhile: only that one is sent.
                if (wanted[item.id] != count) return@withLock
                runCatchingCancellable { api!!.updateShoppingItem(id, item.id, ShoppingItemIn(count, bought = count >= item.quantity)) }
                    .onSuccess { answer ->
                        val saved = answer.items.firstOrNull { it.id == item.id }?.boughtCount ?: count
                        confirmed[item.id] = saved
                        if (wanted[item.id] == count) list = list?.withItemOf(answer, item.id)
                    }
                    .onFailure {
                        if (wanted[item.id] == count) {
                            wanted.remove(item.id)
                            list = list?.withBought(item.id, confirmed[item.id] ?: item.boughtCount)
                        }
                        error = message(it)
                    }
            }
        }
    }

    val downloadTitle = stringResource(R.string.action_download)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            BackRow(stringResource(R.string.shopping_title), onBack) {
                if (list != null) {
                    IconButton(onClick = { renaming = true }) { ZIcon(R.drawable.ic_edit, stringResource(R.string.action_rename)) }
                    Box {
                        IconButton(onClick = { downloadMenu = true }) { ZIcon(R.drawable.ic_download, downloadTitle) }
                        DropdownMenu(downloadMenu, { downloadMenu = false }) {
                            listOf("txt" to "text/plain", "md" to "text/markdown", "pdf" to "application/pdf").forEach { (format, mime) ->
                                DropdownMenuItem(text = { Text(".$format") }, onClick = {
                                    downloadMenu = false
                                    scope.launch {
                                        runCatchingCancellable {
                                            shareDownload(context, api!!.downloadShoppingList(id, format), "${fileSafe(list?.name ?: "list")}.$format", mime, downloadTitle)
                                        }.onFailure { error = message(it) }
                                    }
                                })
                            }
                        }
                    }
                    IconButton(onClick = { deleting = true }) { ZIcon(R.drawable.ic_delete, stringResource(R.string.shopping_delete)) }
                }
            }
        }
        val shown = list
        item {
            ScreenHeader(
                shown?.name ?: "",
                shown?.let { listOf(sourceName(it.source), env.gameName(it.gameId)).filter { s -> s.isNotEmpty() }.joinToString(" · ") },
                mascot = false,
            )
        }
        // What this list has bought, apart from the stock and the decks' reservations.
        shown?.let { l ->
            item {
                AlbumSurface {
                    LabeledProgress(
                        pluralStringResource(R.plurals.album_bought, l.copies, l.bought, l.copies) + if (l.complete) " · " + stringResource(R.string.shopping_complete) else "",
                        l.bought, l.copies,
                    )
                }
            }
        }
        if (shown != null && !shown.own) {
            item {
                SourceActions(env, shown, busy, onBusy = { busy = it }, onError = { error = it }) { synced ->
                    when (synced.status) {
                        "deleted", "nothing" -> onBack()
                        else -> synced.list?.let { list = it }
                    }
                }
            }
        }
        error?.let { text -> item { ErrorCard(text) { error = null; reload++ } } }
        if (shown == null && error == null) item { Loading() }
        if (shown != null) {
            item { OutlineAction(stringResource(R.string.shopping_add_cards), { adding = true }, Modifier.fillMaxWidth(), icon = R.drawable.ic_plus, enabled = !busy) }
            items(shown.items, key = { it.id }) { item ->
                Surface(
                    shape = CardShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                ShoppingItemRow(
                    item,
                    fromSource = !shown.own,
                    busy = busy,
                    onBought = { setBought(item, it) },
                    onCopies = { q -> edit { api!!.updateShoppingItem(id, item.id, ShoppingItemIn(quantity = q)) } },
                    onEditions = { editions = item },
                    onRemove = { edit { api!!.removeShoppingItem(id, item.id) } },
                    onOpenCard = item.cardId?.let { card -> { env.openCard(card, item.printingId) } },
                )
                }
                }
            }
        }
    }

    if (deleting) {
        ConfirmDialog(
            stringResource(R.string.shopping_delete_title),
            stringResource(R.string.shopping_delete_text, list?.name ?: ""),
            stringResource(R.string.shopping_delete),
            onDismiss = { deleting = false },
        ) {
            scope.launch {
                runCatchingCancellable { api!!.deleteShoppingList(id) }
                    .onSuccess { onBack() }
                    .onFailure { error = message(it) }
            }
        }
    }
    if (renaming) {
        TextDialog(stringResource(R.string.action_rename), stringResource(R.string.field_name), list?.name ?: "", { renaming = false }) { name ->
            renaming = false
            edit { api!!.renameShoppingList(id, ShoppingListRenameIn(name)) }
        }
    }
    val current = list
    if (adding && current != null) {
        CardSearchSheet(env, stringResource(R.string.shopping_add_cards), current.gameId, { adding = false }) { card ->
            edit { api!!.addShoppingItem(id, ShoppingItemAddIn(card.id, 1)) }
        }
    }
    editions?.let { item ->
        EditionSheet(env, item.cardId ?: return@let, item.editions.mapNotNull { it.printingId }, { editions = null }) { ids ->
            editions = null
            edit { api!!.updateShoppingItem(id, item.id, ShoppingItemIn(printingIds = ids)) }
        }
    }
}

/** A deck's or a followed set's list: open its source, rebuild it from what is still missing. */
@Composable
private fun SourceActions(
    env: Env,
    list: ShoppingListOut,
    busy: Boolean,
    onBusy: (Boolean) -> Unit,
    onError: (String) -> Unit,
    onSynced: (ShoppingSyncOut) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val message = errorText()
    val removed = stringResource(R.string.shopping_removed)
    val updated = stringResource(R.string.shopping_updated)
    val deck = list.deckId
    val binder = list.binderId
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (deck != null && env.hasModule("decks")) {
                OutlinedButton(onClick = { env.openDeck(deck) }) { Text(stringResource(R.string.shopping_open_deck)) }
            }
            if (binder != null && env.hasModule("binder")) {
                OutlinedButton(onClick = { env.openBinder(binder) }) { Text(stringResource(R.string.shopping_open_set)) }
            }
            val canSync = (deck != null && env.hasModule("decks")) || (binder != null && env.hasModule("binder"))
            if (canSync) {
                OutlinedButton(enabled = !busy, onClick = {
                    onBusy(true)
                    scope.launch {
                        runCatchingCancellable { if (deck != null) env.api!!.deckShoppingList(deck) else env.api!!.binderShoppingList(binder!!) }
                            .onSuccess {
                                env.snackbar.showSnackbar(if (it.status == "deleted" || it.status == "nothing") removed else updated)
                                onSynced(it)
                            }
                            .onFailure { onError(message(it)) }
                        onBusy(false)
                    }
                }) { Text(stringResource(R.string.shopping_update)) }
            }
        }
        Text(stringResource(R.string.shopping_update_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Accepted editions of a card on a list: none ticked = any edition. */
@Composable
fun EditionSheet(env: Env, cardId: Int, selected: List<Int>, onDismiss: () -> Unit, onSave: (List<Int>) -> Unit) {
    var printings by remember { mutableStateOf<List<PrintingOut>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf(selected.toSet()) }
    val message = errorText()
    LaunchedEffect(cardId) {
        runCatching { env.api!!.printings(cardId, "", 200) }
            .onSuccess { printings = it }
            .onFailure { error = message(it) }
    }
    ZukanSheet(
        stringResource(R.string.shopping_editions),
        onDismiss,
        subtitle = stringResource(R.string.shopping_editions_help),
        footer = { GoldButton(stringResource(R.string.action_save), { onSave(chosen.toList()) }) },
    ) {
        val shown = printings
        when {
            error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
            shown == null -> Loading()
            else -> Column {
                shown.forEach { p ->
                    ChoiceRow(
                        listOfNotNull(p.set.code, p.collectorNumber).joinToString(" "),
                        p.id in chosen,
                        { chosen = if (p.id in chosen) chosen - p.id else chosen + p.id },
                        role = Role.Checkbox,
                        subtitle = listOfNotNull(p.set.name, p.set.releaseDate?.take(4)).joinToString(" · "),
                    )
                }
            }
        }
    }
}

/** "Add to shopping list" from a card: an existing list of its game or a new one, copies,
 * any edition or only [printing]. */
@Composable
fun AddToListSheet(env: Env, cardId: Int, gameId: String, printing: PrintingOut?, onDismiss: () -> Unit) {
    var lists by remember { mutableStateOf<List<ShoppingListOut>?>(null) }
    var target by remember { mutableStateOf<Int?>(null) }
    var newName by remember { mutableStateOf("") }
    var copies by remember { mutableIntStateOf(1) }
    var onlyThis by remember { mutableStateOf(printing != null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val message = errorText()
    val scope = rememberCoroutineScope()
    val added = stringResource(R.string.shopping_added, "%s")
    LaunchedEffect(gameId) {
        runCatching { env.api!!.shoppingLists() }
            .onSuccess { all -> lists = all.filter { it.gameId == gameId }; target = lists?.firstOrNull()?.id }
            .onFailure { error = message(it) }
    }
    ZukanSheet(
        stringResource(R.string.shopping_add_to),
        onDismiss,
        footer = {
            GoldButton(stringResource(R.string.action_add), enabled = !busy && (target != null || newName.isNotBlank()), onClick = {
                busy = true
                scope.launch {
                    runCatchingCancellable {
                        val api = env.api!!
                        val listId = target ?: api.createShoppingList(ShoppingListIn(newName.trim(), gameId)).id
                        val ids = if (onlyThis && printing != null) listOf(printing.id) else emptyList()
                        api.addShoppingItem(listId, ShoppingItemAddIn(cardId, copies, ids))
                    }.onSuccess {
                        onDismiss()
                        env.snackbar.showSnackbar(added.replace("%s", it.name))
                    }.onFailure { error = message(it) }
                    busy = false
                }
            })
        },
    ) {
        SheetSection(stringResource(R.string.shopping_list)) {
            val shown = lists
            if (shown == null && error == null) Loading()
            shown?.forEach { l -> ChoiceRow(l.name, target == l.id, { target = l.id }, subtitle = sourceName(l.source)) }
            ChoiceRow(stringResource(R.string.shopping_new), target == null, { target = null })
            if (target == null) {
                OutlinedTextField(newName, { newName = it }, label = { Text(stringResource(R.string.field_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        SheetSection(stringResource(R.string.copies)) {
            QuantityStepper(copies, onMinus = { if (copies > 1) copies-- }, onPlus = { if (copies < 999) copies++ })
        }
        if (printing != null) {
            SheetSection(stringResource(R.string.shopping_editions)) {
                ChoiceRow(stringResource(R.string.shopping_any_edition), !onlyThis, { onlyThis = false })
                ChoiceRow(
                    stringResource(R.string.this_printing_only, listOfNotNull(printing.set.code, printing.collectorNumber).joinToString(" ")),
                    onlyThis,
                    { onlyThis = true },
                )
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

/** "3 Card Name" over one box per copy ("[x][ ][ ]"): a box ticks the copies up to it, or
 * unticks from it; the row ticks all copies, or none once all are bought. Above [MAX_BOXES]
 * copies, a − count + stepper instead of a box per copy. ⋮: copies, editions, remove. */
@Composable
private fun ShoppingItemRow(
    item: ShoppingItemOut,
    fromSource: Boolean,
    busy: Boolean,
    onBought: (Int) -> Unit,
    onCopies: (Int) -> Unit,
    onEditions: () -> Unit,
    onRemove: () -> Unit,
    onOpenCard: (() -> Unit)?,
) {
    val count = item.boughtCount
    val done = if (item.bought) TextDecoration.LineThrough else null
    val faded = if (item.bought) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    val progress = stringResource(R.string.shopping_item_state, count, item.quantity)
    var menu by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .triStateToggleable(
                state = when {
                    item.bought -> ToggleableState.On
                    count > 0 -> ToggleableState.Indeterminate
                    else -> ToggleableState.Off
                },
                role = Role.Checkbox,
            ) { onBought(if (item.bought) 0 else item.quantity) }
            .semantics { stateDescription = progress },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Text first, on the whole width: long names, translations and editions wrap on
        // several lines instead of being squeezed by the boxes (one letter per line).
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${item.quantity}", style = MaterialTheme.typography.titleMedium, color = faded, modifier = Modifier.width(28.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp),
                    color = faded,
                    textDecoration = done,
                    modifier = if (onOpenCard != null) Modifier.clickable(role = Role.Button, onClick = onOpenCard) else Modifier,
                )
                item.translation?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textDecoration = done) }
                val printing = item.editionsLabel
                Text(
                    printing.ifEmpty { stringResource(R.string.shopping_any_edition) },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val wanted = listOfNotNull(
                    item.language?.let { languageName(it) },
                    item.finish,
                    stringResource(R.string.shopping_by_hand).takeIf { item.manual && fromSource },
                ).joinToString(" · ")
                if (wanted.isNotEmpty()) {
                    Text(wanted, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Box {
                IconButton(onClick = { menu = true }, enabled = !busy) { ZIcon(R.drawable.ic_more, stringResource(R.string.more)) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.copy_more)) },
                        leadingIcon = { ZIcon(R.drawable.ic_plus, null) },
                        enabled = item.quantity < 999,
                        onClick = { menu = false; onCopies(item.quantity + 1) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.copy_less)) },
                        leadingIcon = { ZIcon(R.drawable.ic_minus, null) },
                        enabled = item.quantity > 1,
                        onClick = { menu = false; onCopies(item.quantity - 1) },
                    )
                    if (item.cardId != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.shopping_editions)) },
                            leadingIcon = { ZIcon(R.drawable.ic_card, null) },
                            onClick = { menu = false; onEditions() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_remove_named, item.name), color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { ZIcon(R.drawable.ic_delete, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menu = false; onRemove() },
                    )
                }
            }
        }
        // Then the boxes (48 dp each: neighbouring boxes never share a touch target),
        // under the text, wrapping on the whole width.
        Box(Modifier.padding(start = 28.dp)) {
            if (item.quantity <= MAX_BOXES) {
                FlowRow {
                    repeat(item.quantity) { copy ->
                        val label = stringResource(R.string.shopping_copy, item.name, copy + 1, item.quantity)
                        Checkbox(
                            checked = copy < count,
                            onCheckedChange = { onBought(if (copy < count) copy else copy + 1) },
                            modifier = Modifier.size(BOX_SIZE).semantics { contentDescription = label },
                        )
                    }
                }
            } else {
                QuantityStepper(
                    count,
                    onMinus = { if (count > 0) onBought(count - 1) },
                    onPlus = { if (count < item.quantity) onBought(count + 1) },
                )
            }
        }
    }
}

// More copies than MAX_BOXES get a stepper (a deck line may ask for up to 250).
private const val MAX_BOXES = 8
private val BOX_SIZE = 48.dp
