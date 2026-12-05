package fr.zukan.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import fr.zukan.app.R
import fr.zukan.app.data.DeckAllocationIn
import fr.zukan.app.data.DeckCardIn
import fr.zukan.app.data.DeckDetailOut
import fr.zukan.app.data.DeckEntryOut
import fr.zukan.app.data.DeckExportOut
import fr.zukan.app.data.DeckFormatOut
import fr.zukan.app.data.DeckGameOut
import fr.zukan.app.data.DeckImportEntryIn
import fr.zukan.app.data.DeckImportIn
import fr.zukan.app.data.DeckImportLineOut
import fr.zukan.app.data.DeckImportPreviewIn
import fr.zukan.app.data.DeckIn
import fr.zukan.app.data.DeckItemOut
import fr.zukan.app.data.DeckLineMoveIn
import fr.zukan.app.data.DeckLineOut
import fr.zukan.app.data.DeckOut
import fr.zukan.app.data.DeckPrintingOut
import fr.zukan.app.data.DeckUpdateIn
import fr.zukan.app.data.runCatchingCancellable
import kotlinx.coroutines.launch
import retrofit2.HttpException

// Decks (optional module), as on the web: decks per game, a deck's cards by section and
// type with their copies, the format check, copies set aside from the collection, printings,
// decklist import and export, and the deck's shopping list.

/** Sections of one card: moving a line there moves one copy. */
private val SINGLE = setOf("commander", "companion", "legend", "champion", "avatar")

/** One line of a card in a section: a printing asked for, or any. */
data class DeckRow(val entry: DeckEntryOut, val line: DeckLineOut)

/** A block of the deck page: a section, the main deck split by card type. */
data class DeckBlock(val key: String, val title: String, val section: String, val rows: List<DeckRow>)

/** Blocks in the format's section order, main deck rows by card type; sections the
 * format lacks (format changed) last. [title] names a section or a group. */
fun deckBlocks(detail: DeckDetailOut, sections: List<Pair<String, String>>, groupTitle: (String) -> String): List<DeckBlock> {
    val entries = detail.entries
    fun rows(section: String, group: String? = null) = entries
        .filter { group == null || it.group == group }
        .flatMap { e -> e.lines.filter { it.section == section }.map { DeckRow(e, it) } }
    val used = entries.flatMap { e -> e.lines.map { it.section } }.distinct()
    val order = sections.map { it.first } + used.filter { u -> sections.none { it.first == u } }
    return order.flatMap { section ->
        if (section == "main") {
            detail.groups.map { g -> DeckBlock(g, groupTitle(g), section, rows("main", g)) }
        } else {
            listOf(DeckBlock(section, sections.firstOrNull { it.first == section }?.second ?: section, section, rows(section)))
        }
    }.filter { it.rows.isNotEmpty() }
}

/** The format's sections with their shown names (commander only in commander formats). */
@Composable
private fun formatSections(format: DeckFormatOut?): List<Pair<String, String>> {
    val leaders = stringResource(if (format?.leader == "oathbreaker") R.string.deck_leaders_oath else R.string.deck_leader_commander)
    val sections = format?.sections?.map { it.id to it.name } ?: listOf("main" to "Main deck")
    return sections
        .filter { it.first != "commander" || format?.commander == true }
        .map { (id, name) -> id to if (id == "commander") leaders else term(name) }
}

@Composable
fun DecksScreen(env: Env, openId: Int?, onOpen: (Int?) -> Unit) {
    var formats by remember { mutableStateOf<List<DeckGameOut>>(emptyList()) }
    LaunchedEffect(env.api) { runCatchingCancellable { env.api?.deckFormats().orEmpty() }.onSuccess { formats = it } }
    BackHandler(enabled = openId != null) { onOpen(null) }
    if (openId == null) DeckList(env, formats, onOpen) else DeckDetail(env, formats, openId) { onOpen(null) }
}

private fun List<DeckGameOut>.format(id: String) = flatMap { it.formats }.firstOrNull { it.id == id }

@Composable
private fun DeckList(env: Env, formats: List<DeckGameOut>, onOpen: (Int) -> Unit) {
    val api = env.api
    var decks by remember { mutableStateOf<List<DeckOut>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    val message = errorText()
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(api, reload, env.stockVersion) {
        if (api == null) return@LaunchedEffect
        runCatchingCancellable { api.decks() }.onSuccess { decks = it; error = null }.onFailure { error = message(it) }
    }
    val shownGames = env.catalog.map { it.id }.toSet()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader(stringResource(R.string.nav_decks), stringResource(R.string.decks_subtitle)) }
        item { GoldButton(stringResource(R.string.deck_new), { creating = true }, enabled = api != null && formats.isNotEmpty()) }
        val all = decks
        when {
            error != null -> item { ErrorCard(error) { reload++ } }
            all == null -> item { Loading() }
            all.isEmpty() -> item { MessageCard(stringResource(R.string.deck_none), null) }
            else -> env.catalog.forEach { game ->
                val gameDecks = all.filter { it.gameId == game.id }
                if (gameDecks.isNotEmpty()) {
                    item(key = "game-${game.id}") { AlbumSectionHeading("${game.name} (${gameDecks.size})", Modifier.padding(top = 8.dp)) }
                    items(gameDecks, key = { it.id }) { d ->
                        Surface(
                            onClick = { onOpen(d.id) },
                            shape = CardShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(d.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                    ZIcon(R.drawable.ic_chevron, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Muted((formats.format(d.format)?.name ?: d.format) + " · " + stringResource(R.string.deck_changed, d.updatedAt.take(10)))
                                if (d.copies > 0) LabeledProgress(pluralStringResource(R.plurals.album_deck_reserved, d.copies, d.allocated, d.copies), d.allocated, d.copies)
                                DeckCount(d, formats.format(d.format))
                            }
                        }
                    }
                }
            }
        }
        val hidden = decks.orEmpty().count { it.gameId !in shownGames }
        if (hidden > 0) item { Muted("+ $hidden") }
    }
    if (creating) {
        CreateDeckDialog(env, formats, { creating = false }) { body ->
            creating = false
            scope.launch {
                runCatchingCancellable { api!!.createDeck(body) }.onSuccess { onOpen(it.deck.id) }.onFailure { error = message(it) }
            }
        }
    }
}

@Composable
private fun CreateDeckDialog(env: Env, formats: List<DeckGameOut>, onDismiss: () -> Unit, onCreate: (DeckIn) -> Unit) {
    val deckGames = formats.filter { g -> env.catalog.any { it.id == g.gameId } }.ifEmpty { formats }
    var name by remember { mutableStateOf("") }
    var game by remember { mutableStateOf((deckGames.firstOrNull { it.gameId == "mtg" } ?: deckGames.firstOrNull())?.gameId) }
    val gameFormats = deckGames.firstOrNull { it.gameId == game }?.formats.orEmpty()
    var format by remember(game) { mutableStateOf(if (game == "mtg") "commander" else gameFormats.firstOrNull()?.id) }
    var pickGame by remember { mutableStateOf(false) }
    var pickFormat by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.deck_new)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { if (it.length <= 100) name = it }, label = { Text(stringResource(R.string.field_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                PickerRow(env.gameName(game), { pickGame = true })
                PickerRow(gameFormats.firstOrNull { it.id == format }?.name ?: stringResource(R.string.deck_format), { pickFormat = true })
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(DeckIn(name.trim(), game!!, format!!)) }, enabled = name.isNotBlank() && game != null && format != null) {
                Text(stringResource(R.string.action_create))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (pickGame) {
        GamePickerSheet(stringResource(R.string.field_game), deckGames.mapNotNull { env.game(it.gameId) }, game, { game = it; pickGame = false }) { pickGame = false }
    }
    if (pickFormat) {
        ZukanSheet(stringResource(R.string.deck_format), { pickFormat = false }) {
            Column { gameFormats.forEach { f -> ChoiceRow(f.name, f.id == format, { format = f.id; pickFormat = false }) } }
        }
    }
}

@Composable
private fun Badge(text: String, color: Color = MaterialTheme.colorScheme.outline, strong: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (strong) color.copy(alpha = 0.18f) else Color.Transparent,
        border = BorderStroke(1.dp, color),
        contentColor = if (strong) color else MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
    }
}

private val WARN = Color(0xFFE09B1B)

/** Cards against the format's size, other sections, rule errors, copies owned and set aside. */
@Composable
private fun DeckCount(deck: DeckOut, format: DeckFormatOut?, showValue: Boolean = true) {
    val counted = format?.counted?.ifEmpty { null } ?: listOf("commander", "main")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Badge(format?.let { "${deck.cardCount} / ${it.size}${if (it.exactSize) "" else "+"}" } ?: "${deck.cardCount}")
        deck.counts.filter { (s, n) -> n > 0 && s !in counted }.forEach { (s, n) ->
            Badge("${term(format?.sections?.firstOrNull { it.id == s }?.name ?: s)} $n")
        }
        if (deck.errors > 0) {
            Badge(stringResource(R.string.deck_issues, deck.errors.toString()), WARN, strong = true)
        } else {
            Badge(stringResource(R.string.deck_rules_met), RISE, strong = true)
        }
        if (deck.copies > 0) {
            Badge(stringResource(R.string.deck_owned_badge, deck.owned.toString(), deck.copies.toString()), if (deck.owned >= deck.copies) RISE else WARN, strong = true)
            Badge(stringResource(R.string.deck_assigned_badge, deck.allocated.toString(), deck.copies.toString()), if (deck.allocated >= deck.copies) RISE else MaterialTheme.colorScheme.outline, strong = deck.allocated >= deck.copies)
        }
        val value = deck.value
        if (showValue && value != null && deck.copies > 0) Badge(money(value.total, value.currency), MaterialTheme.colorScheme.primary, strong = true)
    }
}

/** Why a card lacks copies: copies other decks hold, and copies the collection lacks. */
@Composable
private fun StatusBadges(entry: DeckEntryOut) {
    when (entry.status) {
        "owned" -> Badge(stringResource(R.string.deck_status_owned), MaterialTheme.colorScheme.primary, strong = true)
        "allocated" -> Badge(stringResource(R.string.deck_status_allocated), RISE, strong = true)
        else -> {
            val elsewhere = entry.heldElsewhere
            val toGet = if (entry.toGet > 0 || elsewhere > 0) entry.toGet else entry.missing - elsewhere
            if (toGet > 0) Badge(stringResource(R.string.deck_to_get, toGet.toString()), MaterialTheme.colorScheme.error, strong = true)
            if (elsewhere > 0) Badge(stringResource(R.string.deck_in_other_decks, elsewhere.toString()), WARN, strong = true)
        }
    }
}

@Composable
private fun DeckDetail(env: Env, formats: List<DeckGameOut>, id: Int, onBack: () -> Unit) {
    val api = env.api
    val resources = LocalResources.current
    var detail by remember { mutableStateOf<DeckDetailOut?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var pickFormat by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var copiesOf by remember { mutableStateOf<DeckEntryOut?>(null) }
    var printingOf by remember { mutableStateOf<Pair<DeckRow, Boolean>?>(null) }
    val message = errorText()
    val scope = rememberCoroutineScope()
    val removed = stringResource(R.string.shopping_removed)
    val updated = stringResource(R.string.shopping_updated)
    val nothing = stringResource(R.string.shopping_nothing)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(api, id, reload, env.stockVersion) {
        if (api == null) return@LaunchedEffect
        runCatchingCancellable { api.deck(id) }
            .onSuccess { detail = it; error = null }
            .onFailure { if (it is HttpException && it.code() == 404) onBack() else error = message(it) }
    }
    /** A change answered by the whole deck. */
    fun change(block: suspend () -> DeckDetailOut) {
        busy = true
        scope.launch {
            runCatchingCancellable { block() }.onSuccess { detail = it; error = null }.onFailure { error = message(it) }
            busy = false
        }
    }
    val d = detail
    val sections = formatSections(d?.deck?.format?.let { formats.format(it) })
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            BackRow(stringResource(R.string.nav_decks), onBack) {
                if (d != null) {
                    IconButton(onClick = { renaming = true }) { ZIcon(R.drawable.ic_edit, stringResource(R.string.action_rename)) }
                    IconButton(onClick = { deleting = true }) { ZIcon(R.drawable.ic_delete, stringResource(R.string.shopping_delete)) }
                }
            }
        }
        error?.let { e -> item { ErrorCard(e) { error = null; reload++ } } }
        if (d == null) {
            if (error == null) item { Loading() }
            return@LazyColumn
        }
        val deck = d.deck
        val format = formats.format(deck.format)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ScreenHeader(deck.name, listOfNotNull(env.gameName(deck.gameId), format?.name ?: deck.format).joinToString(" · "), mascot = false)
                AlbumValueRow(stringResource(R.string.deck_format), format?.name ?: deck.format, { pickFormat = true }, inGroup = false, divider = true)
                AlbumStatusPill(
                    if (deck.errors > 0) stringResource(R.string.deck_issues, deck.errors.toString()) else stringResource(R.string.deck_rules_met),
                    ok = deck.errors == 0,
                )
                val requested = d.entries.sumOf { it.requested }
                val allocated = d.entries.sumOf { it.allocated }
                val missing = d.entries.sumOf { it.missing }
                val elsewhere = d.entries.sumOf { it.heldElsewhere }
                // Copies set aside for this deck against those it asks for.
                AlbumSurface {
                    LabeledProgress(pluralStringResource(R.plurals.album_deck_reserved, requested, allocated, requested), allocated, requested)
                    Muted(
                        stringResource(R.string.deck_totals, requested.toString(), allocated.toString(), missing.toString()) +
                            if (elsewhere > 0) " · " + stringResource(R.string.deck_held_elsewhere, elsewhere.toString()) else "",
                    )
                    deck.value?.takeIf { deck.copies > 0 }?.let { v ->
                        Muted(
                            listOfNotNull(
                                stringResource(R.string.deck_value) + ": " + money(v.total, v.currency),
                                stringResource(R.string.deck_allocated) + ": " + money(v.allocated, v.currency),
                                stringResource(R.string.deck_to_get_cheapest) + ": " + money(v.rest, v.currency),
                                pluralStringResource(R.plurals.without_price_count, v.unpriced, v.unpriced).takeIf { v.unpriced > 0 },
                            ).joinToString(" · "),
                        )
                    }
                }
                DeckCount(deck, format, showValue = false)
                FormatCheck(d.validation)
            }
        }
        item { AlbumSectionHeading(stringResource(R.string.album_manage_deck), Modifier.padding(top = 8.dp)) }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineAction(stringResource(R.string.shopping_add_cards), { adding = true }, icon = R.drawable.ic_plus, enabled = !busy)
                OutlineAction(stringResource(R.string.deck_import), { importing = true }, icon = R.drawable.ic_download)
                OutlineAction(stringResource(R.string.deck_export), { exporting = true }, icon = R.drawable.ic_share, enabled = d.entries.isNotEmpty())
                OutlinedButton(enabled = !busy, shape = FieldShape, modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    busy = true
                    scope.launch {
                        runCatchingCancellable { api!!.deckShoppingList(id) }
                            .onSuccess { synced ->
                                when (synced.status) {
                                    "created" -> synced.list?.let { env.openList(it.id) }
                                    "updated" -> env.snackbar.showSnackbar(updated)
                                    "deleted" -> env.snackbar.showSnackbar(removed)
                                    else -> env.snackbar.showSnackbar(nothing)
                                }
                                reload++
                            }
                            .onFailure { error = message(it) }
                        busy = false
                    }
                }) {
                    ZIcon(R.drawable.ic_checklist, null, Modifier.padding(end = 8.dp).size(20.dp))
                    Text(stringResource(if (d.shoppingListId != null) R.string.shopping_update else R.string.shopping_create), style = MaterialTheme.typography.labelLarge)
                }
                d.shoppingListId?.let { listId -> OutlineAction(stringResource(R.string.nav_lists), { env.openList(listId) }, icon = R.drawable.ic_list) }
            }
        }
        val terms = { g: String -> termIn(resources, g) }
        val blocks = deckBlocks(d, sections, terms)
        if (blocks.isEmpty()) item { MessageCard(stringResource(R.string.deck_no_card), null) }
        blocks.forEach { block ->
            item(key = "block-${block.key}") {
                AlbumSectionHeading("${block.title} (${block.rows.sumOf { it.line.quantity }})", Modifier.padding(top = 12.dp))
            }
            items(block.rows, key = { r -> "${block.key}-${r.entry.cardId}-${r.line.printingId ?: "any"}" }) { row ->
                val first = block.rows.firstOrNull { it.entry.cardId == row.entry.cardId } === row
                DeckRowView(
                    env, deck.gameId, row, first, busy,
                    actions = rowActions(row, block.section, sections, format),
                    onQuantity = { q -> change { api!!.setDeckCard(id, DeckCardIn(row.entry.cardId, row.line.section, row.line.printingId, q)) } },
                    onAllocate = {
                        if (row.entry.freeItems > 1) copiesOf = row.entry
                        else change { api!!.allocate(id, DeckAllocationIn(row.entry.cardId)) }
                    },
                    onRelease = { change { api!!.release(id, DeckAllocationIn(row.entry.cardId)) } },
                    onPrinting = { printingOf = row to false },
                    onAction = { action ->
                        when (action) {
                            is RowAction.Copies -> copiesOf = row.entry
                            is RowAction.Printing -> printingOf = row to false
                            is RowAction.Split -> printingOf = row to true
                            is RowAction.Move -> change {
                                api!!.moveDeckLine(
                                    id,
                                    DeckLineMoveIn(row.entry.cardId, row.line.section, row.line.printingId, row.line.printingId, action.to, if (action.to in SINGLE) 1 else row.line.quantity),
                                )
                            }
                            is RowAction.Remove -> change { api!!.setDeckCard(id, DeckCardIn(row.entry.cardId, row.line.section, row.line.printingId, 0)) }
                        }
                    },
                )
            }
        }
    }

    val current = detail ?: return
    if (renaming) {
        TextDialog(stringResource(R.string.action_rename), stringResource(R.string.field_name), current.deck.name, { renaming = false }) { name ->
            renaming = false
            change { api!!.updateDeck(id, DeckUpdateIn(name = name)) }
        }
    }
    if (pickFormat) {
        ZukanSheet(stringResource(R.string.deck_format), { pickFormat = false }) {
            Column {
                formats.firstOrNull { it.gameId == current.deck.gameId }?.formats.orEmpty().forEach { f ->
                    ChoiceRow(f.name, f.id == current.deck.format, {
                        pickFormat = false
                        if (f.id != current.deck.format) change { api!!.updateDeck(id, DeckUpdateIn(format = f.id)) }
                    })
                }
            }
        }
    }
    if (deleting) {
        ConfirmDialog(
            stringResource(R.string.deck_delete_title, current.deck.name),
            stringResource(R.string.deck_delete_text),
            stringResource(R.string.shopping_delete),
            onDismiss = { deleting = false },
        ) {
            scope.launch {
                runCatchingCancellable { api!!.deleteDeck(id) }.onSuccess { env.onStockChanged(); onBack() }.onFailure { error = message(it) }
            }
        }
    }
    if (adding) {
        AddCardsSheet(env, current, sections, busy, { adding = false }) { cardId, section ->
            // To the main deck: the server puts runes, sites, Extra Deck monsters... in theirs.
            change { api!!.setDeckCard(id, DeckCardIn(cardId, section.takeIf { it != "main" }, null, 1, add = true)) }
        }
    }
    copiesOf?.let { entry ->
        CopiesSheet(env, current, entry, { copiesOf = null }) { allocate, itemId ->
            change {
                if (allocate) api!!.allocate(id, DeckAllocationIn(entry.cardId, 1, itemId)) else api!!.release(id, DeckAllocationIn(entry.cardId, 1, itemId))
            }
        }
    }
    printingOf?.let { (row, split) ->
        PrintingSheet(env, id, row, split, { printingOf = null }) { to ->
            printingOf = null
            change {
                api!!.moveDeckLine(id, DeckLineMoveIn(row.entry.cardId, row.line.section, row.line.printingId, to, null, if (split) 1 else null))
            }
        }
    }
    if (importing) {
        ImportSheet(env, current, sections, { importing = false }) { reload++ }
    }
    if (exporting) {
        ExportSheet(env, current.deck) { exporting = false }
    }
}

sealed interface RowAction {
    data object Copies : RowAction
    data object Printing : RowAction
    data object Split : RowAction
    data class Move(val to: String, val label: String) : RowAction
    data object Remove : RowAction
}

/** The ⋮ menu of a row: choose copies, the printing, split off a copy, move, remove. */
@Composable
private fun rowActions(row: DeckRow, section: String, sections: List<Pair<String, String>>, format: DeckFormatOut?): List<Pair<String, RowAction>> {
    val list = mutableListOf<Pair<String, RowAction>>()
    list += stringResource(R.string.deck_choose_copies) to RowAction.Copies
    list += stringResource(R.string.deck_choose_printing) to RowAction.Printing
    if (row.line.quantity > 1) list += stringResource(R.string.deck_split) to RowAction.Split
    if (format?.commander == true && section != "commander") {
        val label = stringResource(if (format.leader == "oathbreaker") R.string.deck_move_oathbreaker else R.string.deck_make_commander)
        list += label to RowAction.Move("commander", label)
    }
    sections.filter { it.first != section && it.first != "commander" }.forEach { (sid, name) ->
        val label = stringResource(R.string.deck_move_to, name)
        list += label to RowAction.Move(sid, label)
    }
    list += stringResource(R.string.deck_remove) to RowAction.Remove
    return list
}

@Composable
private fun DeckRowView(
    env: Env,
    gameId: String,
    row: DeckRow,
    first: Boolean,
    busy: Boolean,
    actions: List<Pair<String, RowAction>>,
    onQuantity: (Int) -> Unit,
    onAllocate: () -> Unit,
    onRelease: () -> Unit,
    onPrinting: () -> Unit,
    onAction: (RowAction) -> Unit,
) {
    val e = row.entry
    val line = row.line
    val game = env.game(gameId)
    var menu by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CardPicture(
                    thumbLink(line.image ?: e.image),
                    env.imageUrl,
                    env.imageLoader,
                    Modifier.width(44.dp).clickable(role = Role.Button) { env.openCard(e.cardId, line.printingId) },
                    landscape = e.orientation == "landscape",
                )
                // Text on the whole width left: long names wrap.
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        shownName(e.name, e.translation),
                        style = if (first) MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp) else MaterialTheme.typography.bodyLarge,
                        color = if (first) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable(role = Role.Button) { env.openCard(e.cardId, line.printingId) },
                    )
                    if (first) {
                        e.manaCost?.let { SymbolText(it, game, env, MaterialTheme.typography.bodySmall) }
                            ?: e.typeLine?.takeIf { gameId != "mtg" }?.let { Muted(it) }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Surface(
                            onClick = onPrinting,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            color = Color.Transparent,
                        ) {
                            Text(
                                if (line.printingId != null) listOfNotNull(line.setCode, line.collectorNumber).joinToString(" ") else stringResource(R.string.deck_any_printing),
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                        // A line asking for one printing that holds copies of another one.
                        val others = line.held.filter { it.printingId != line.printingId }
                        if (line.printingId != null && others.isNotEmpty()) {
                            Badge(stringResource(R.string.deck_set_aside, others.joinToString(", ") { listOfNotNull(it.setCode, it.collectorNumber).joinToString(" ") }), WARN, strong = true)
                        }
                        if (e.lines.size > 1) Badge("${line.allocated} / ${line.quantity}", if (line.allocated >= line.quantity) RISE else MaterialTheme.colorScheme.outline)
                        if (first) {
                            when (e.legal) {
                                "banned" -> Badge(stringResource(R.string.legal_banned), MaterialTheme.colorScheme.error, strong = true)
                                "not_legal" -> Badge(stringResource(R.string.legal_not), MaterialTheme.colorScheme.error, strong = true)
                                "restricted" -> Badge(stringResource(R.string.legal_restricted), MaterialTheme.colorScheme.error, strong = true)
                                "unknown" -> Badge("?")
                            }
                        }
                    }
                    if (first) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            StatusBadges(e)
                            Badge("${stringResource(R.string.deck_owned)} ${e.owned}")
                            Badge("${stringResource(R.string.deck_available)} ${e.available}")
                            Badge("${stringResource(R.string.deck_here)} ${e.allocated} / ${e.requested}", if (e.allocated >= e.requested) RISE else MaterialTheme.colorScheme.outline, strong = e.allocated >= e.requested)
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                QuantityStepper(line.quantity, onMinus = { if (!busy) onQuantity(line.quantity - 1) }, onPlus = { if (!busy) onQuantity(line.quantity + 1) })
                Box(Modifier.weight(1f))
                TextButton(onClick = onAllocate, enabled = !busy && e.available > 0 && e.allocated < e.requested) {
                    Text(stringResource(R.string.deck_allocate) + if (e.freeItems > 1) "…" else "")
                }
                TextButton(onClick = onRelease, enabled = !busy && e.allocated > 0) { Text(stringResource(R.string.deck_release)) }
                Box {
                    IconButton(onClick = { menu = true }, enabled = !busy) { ZIcon(R.drawable.ic_more, stringResource(R.string.more)) }
                    DropdownMenu(menu, { menu = false }) {
                        actions.forEach { (label, action) ->
                            DropdownMenuItem(
                                text = { Text(label, color = if (action is RowAction.Remove) MaterialTheme.colorScheme.error else Color.Unspecified) },
                                onClick = { menu = false; onAction(action) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Search the deck's game (owned cards only if wanted) and add one copy to a section. */
@Composable
private fun AddCardsSheet(env: Env, detail: DeckDetailOut, sections: List<Pair<String, String>>, busy: Boolean, onDismiss: () -> Unit, onAdd: (Int, String) -> Unit) {
    var section by remember { mutableStateOf("main") }
    var owned by remember { mutableStateOf(false) }
    val inDeck = detail.entries.associateBy { it.cardId }
    CardSearchSheet(
        env,
        stringResource(R.string.shopping_add_cards),
        detail.deck.gameId,
        onDismiss,
        action = "+1",
        ownedOnly = owned,
        header = {
            if (sections.size > 1) {
                Text(stringResource(R.string.deck_add_to), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sections.forEach { (sid, name) -> PillChip(name, section == sid, { section = sid }) }
                }
            }
            ChoiceRow(stringResource(R.string.owned_only), owned, { owned = !owned }, role = Role.Checkbox)
        },
        badge = { card ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                inDeck[card.id]?.let { Badge(stringResource(R.string.deck_in_deck, it.requested.toString()), MaterialTheme.colorScheme.primary, strong = true) }
                Badge(stringResource(R.string.deck_owned_n, card.ownedCopies.toString()), if (card.ownedCopies > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
        },
    ) { card -> if (!busy) onAdd(card.id, section) }
}

/** The card's printings, for a line (all its copies, or one copy split off), or any. */
@Composable
private fun PrintingSheet(env: Env, deckId: Int, row: DeckRow, split: Boolean, onDismiss: () -> Unit, onChoose: (Int?) -> Unit) {
    var printings by remember { mutableStateOf<List<DeckPrintingOut>?>(null) }
    val message = errorText()
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(row.entry.cardId) {
        runCatchingCancellable { env.api!!.deckCardPrintings(deckId, row.entry.cardId) }.onSuccess { printings = it }.onFailure { error = message(it) }
    }
    val current = row.line.printingId
    ZukanSheet(
        if (split) stringResource(R.string.deck_split_title, row.entry.name) else stringResource(R.string.deck_printing_title, row.entry.name),
        onDismiss,
        subtitle = if (split) stringResource(R.string.deck_split_help) else stringResource(R.string.deck_printing_help, row.line.quantity.toString()),
    ) {
        Column {
            ChoiceRow(stringResource(R.string.deck_any_printing), current == null && !split, { onChoose(null) }, enabled = !(current == null && !split))
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (printings == null && error == null) Loading()
            printings?.forEach { p ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .clickable(enabled = !(p.id == current && !split), role = Role.Button) { onChoose(p.id) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CardPicture(thumbLink(p.image), env.imageUrl, env.imageLoader, Modifier.width(40.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${p.setCode} ${p.collectorNumber.orEmpty()}".trim(), fontFamily = FontFamily.Monospace, fontWeight = if (p.id == current) FontWeight.Bold else null)
                        Muted(listOfNotNull(p.setName, p.releaseDate?.take(4)).joinToString(" · "))
                        if (p.owned > 0) Text(stringResource(R.string.deck_owned_free, p.owned.toString(), p.available.toString()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (p.id == current) ZIcon(R.drawable.ic_check, null)
                }
            }
        }
    }
}

/** The user's copies of a card (every printing): set aside or give back one at a time. */
@Composable
private fun CopiesSheet(env: Env, detail: DeckDetailOut, entry: DeckEntryOut, onDismiss: () -> Unit, onChange: (Boolean, Int) -> Unit) {
    var items by remember { mutableStateOf<List<DeckItemOut>?>(null) }
    val message = errorText()
    var error by remember { mutableStateOf<String?>(null) }
    val current = detail.entries.firstOrNull { it.cardId == entry.cardId } ?: entry
    // Reloaded after each change of the deck (the counts per copy move).
    LaunchedEffect(entry.cardId, detail) {
        runCatchingCancellable { env.api!!.deckCardItems(detail.deck.id, entry.cardId) }.onSuccess { items = it }.onFailure { error = message(it) }
    }
    val asked = current.lines.mapNotNull { it.printingId }.toSet()
    val game = env.game(detail.deck.gameId)
    ZukanSheet(
        stringResource(R.string.deck_copies_title, current.name),
        onDismiss,
        subtitle = stringResource(R.string.deck_copies_asks, current.requested.toString(), current.allocated.toString()) + " " + stringResource(R.string.deck_copies_help),
    ) {
        val list = items
        when {
            error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
            list == null -> Loading()
            list.isEmpty() -> Muted(stringResource(R.string.deck_no_copy))
            else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.forEach { item ->
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                                Text("${item.setCode} ${item.collectorNumber.orEmpty()}".trim(), fontFamily = FontFamily.Monospace)
                                if (item.printingId in asked) Badge(stringResource(R.string.deck_asked_for), MaterialTheme.colorScheme.primary, strong = true)
                                FinishBadge(game, item.finish)
                                ConditionBadge(item.condition)
                                LangFlag(item.language)
                            }
                            Muted(stringResource(R.string.deck_item_counts, item.quantity.toString(), item.allocated.toString(), item.allocatedElsewhere.toString(), item.free.toString()))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { onChange(false, item.id) }, enabled = item.allocated > 0) { Text(stringResource(R.string.deck_release)) }
                                TextButton(onClick = { onChange(true, item.id) }, enabled = item.free > 0 && current.allocated < current.requested) { Text(stringResource(R.string.deck_allocate)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Paste a decklist, check what each line is (pick a card or leave the line out, change
 * its section), then add the cards or replace the list. Nothing is set aside. */
@Composable
private fun ImportSheet(env: Env, detail: DeckDetailOut, sections: List<Pair<String, String>>, onDismiss: () -> Unit, onDone: () -> Unit) {
    val gameId = detail.deck.gameId
    val kind = when {
        gameId.startsWith("pokemon") -> "pokemon"
        gameId.startsWith("yugioh") -> "yugioh"
        else -> gameId
    }
    val help = when (kind) {
        "pokemon" -> R.string.deck_help_pokemon
        "lorcana" -> R.string.deck_help_lorcana
        "riftbound" -> R.string.deck_help_riftbound
        "yugioh" -> R.string.deck_help_yugioh
        "sorcery" -> R.string.deck_help_sorcery
        else -> R.string.deck_help_mtg
    }
    var text by remember { mutableStateOf("") }
    var lines by remember { mutableStateOf<List<DeckImportLineOut>?>(null) }
    var skipped by remember { mutableStateOf<List<String>>(emptyList()) }
    var picked by remember { mutableStateOf<Map<Int, Int?>>(emptyMap()) }
    var chosenSections by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var replace by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val message = errorText()
    val scope = rememberCoroutineScope()
    val res = LocalResources.current
    val entries = lines.orEmpty().mapNotNull { l ->
        val card = picked[l.line] ?: return@mapNotNull null
        DeckImportEntryIn(card, chosenSections[l.line] ?: l.section, l.printing?.id?.takeIf { l.card?.cardId == card }, l.quantity)
    }
    val count = entries.sumOf { it.quantity }
    ZukanSheet(
        stringResource(R.string.deck_import),
        onDismiss,
        footer = {
            if (lines == null) {
                GoldButton(stringResource(R.string.deck_preview), enabled = text.isNotBlank() && !busy, onClick = {
                    busy = true
                    scope.launch {
                        runCatchingCancellable { env.api!!.previewDeckImport(DeckImportPreviewIn(text, gameId)) }
                            .onSuccess { r ->
                                lines = r.lines
                                skipped = r.skipped
                                picked = r.lines.associate { it.line to it.card?.cardId }
                                chosenSections = r.lines.associate { it.line to it.section }
                                error = null
                            }
                            .onFailure { error = message(it) }
                        busy = false
                    }
                })
            } else {
                TextButton(onClick = { lines = null }) { Text(stringResource(R.string.deck_edit_text)) }
                GoldButton(stringResource(R.string.deck_import_n, count.toString()), enabled = entries.isNotEmpty() && !busy, onClick = {
                    busy = true
                    scope.launch {
                        runCatchingCancellable { env.api!!.importDeck(detail.deck.id, DeckImportIn(entries, replace)) }
                            .onSuccess {
                                env.snackbar.showSnackbar(res.getString(R.string.deck_imported, count.toString()))
                                onDone()
                                onDismiss()
                            }
                            .onFailure { error = message(it) }
                        busy = false
                    }
                })
            }
        },
    ) {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val shown = lines
        if (shown == null) {
            Muted(stringResource(help))
            OutlinedTextField(
                text,
                { text = it },
                label = { Text(stringResource(R.string.deck_decklist)) },
                minLines = 8,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            val problems = shown.count { it.status != "resolved" }
            Text(if (problems > 0) stringResource(R.string.deck_need_choice, problems.toString()) else stringResource(R.string.deck_all_found))
            shown.forEach { l -> ImportLine(l, picked[l.line], chosenSections[l.line] ?: l.section, sections, { picked = picked + (l.line to it) }) { chosenSections = chosenSections + (l.line to it) } }
            if (skipped.isNotEmpty()) Muted(stringResource(R.string.deck_skipped, skipped.joinToString(" · ")))
            ChoiceRow(stringResource(R.string.deck_replace), replace, { replace = !replace }, role = Role.Checkbox)
        }
    }
}

@Composable
private fun ImportLine(
    line: DeckImportLineOut,
    picked: Int?,
    section: String,
    sections: List<Pair<String, String>>,
    onPick: (Int?) -> Unit,
    onSection: (String) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    var sectionMenu by remember { mutableStateOf(false) }
    val (statusText, color) = when (line.status) {
        "resolved" -> stringResource(R.string.deck_found) to RISE
        "ambiguous" -> stringResource(R.string.deck_ambiguous) to WARN
        else -> stringResource(R.string.deck_unknown) to MaterialTheme.colorScheme.error
    }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Badge(statusText, color, strong = true)
                Text("${line.quantity}×", fontWeight = FontWeight.Bold)
                Text(line.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
            }
            if (line.status == "resolved" && line.card != null) {
                Text(
                    line.card.name + (line.printing?.let { " · ${it.setCode} ${it.collectorNumber.orEmpty()}" }
                        ?: line.setCode?.let { " · " + stringResourceSafe(listOfNotNull(line.setCode, line.collectorNumber).joinToString(" ")) }.orEmpty()),
                )
            } else {
                val chosen = line.candidates.firstOrNull { it.cardId == picked }
                PickerRow(
                    chosen?.let { c -> c.name + (c.typeLine?.let { " · $it" } ?: "") }
                        ?: stringResource(if (line.candidates.isNotEmpty()) R.string.deck_leave_out else R.string.deck_not_found_out),
                    { if (line.candidates.isNotEmpty()) choosing = !choosing },
                    expanded = choosing,
                )
                if (choosing) {
                    ChoiceRow(stringResource(R.string.deck_leave_out), picked == null, { onPick(null); choosing = false })
                    line.candidates.forEach { c ->
                        ChoiceRow(c.name, picked == c.cardId, { onPick(c.cardId); choosing = false }, subtitle = c.typeLine)
                    }
                }
            }
            if (sections.size > 1) {
                Box {
                    TextButton(onClick = { sectionMenu = true }) { Text(sections.firstOrNull { it.first == section }?.second ?: section) }
                    DropdownMenu(sectionMenu, { sectionMenu = false }) {
                        sections.forEach { (sid, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { onSection(sid); sectionMenu = false }) }
                    }
                }
            }
        }
    }
}

/** "M10 146 not found" (a set code and number no printing of the card has: any printing). */
@Composable
private fun stringResourceSafe(set: String) = stringResource(R.string.deck_not_found_set, set)

/** The decklist as text in the game's usual format: copy, or share as a .txt file. */
@Composable
private fun ExportSheet(env: Env, deck: DeckOut, onDismiss: () -> Unit) {
    var sets by remember { mutableStateOf(true) }
    var exported by remember { mutableStateOf<DeckExportOut?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val message = errorText()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.deck_copied)
    val shareTitle = stringResource(R.string.deck_share)
    LaunchedEffect(sets) {
        exported = null
        runCatchingCancellable { env.api!!.exportDeck(deck.id, sets) }.onSuccess { exported = it; error = null }.onFailure { error = message(it) }
    }
    val help = when {
        deck.gameId.startsWith("pokemon") -> R.string.deck_export_ptcg
        deck.gameId == "lorcana" -> R.string.deck_export_lorcana
        deck.gameId == "mtg" -> R.string.deck_export_mtg
        else -> R.string.deck_export_other
    }
    ZukanSheet(
        stringResource(R.string.deck_export_title, deck.name),
        onDismiss,
        subtitle = stringResource(help),
        footer = {
            val e = exported
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = e != null, onClick = {
                    clipboard.setText(AnnotatedString(e!!.text))
                    scope.launch { env.snackbar.showSnackbar(copied) }
                }) { Text(stringResource(R.string.deck_copy)) }
                OutlinedButton(enabled = e != null, onClick = {
                    scope.launch { runCatchingCancellable { shareText(context, e!!.text, e.filename.ifEmpty { fileSafe(deck.name) + ".txt" }, shareTitle) } }
                }) {
                    ZIcon(R.drawable.ic_share, null)
                    Text(shareTitle, Modifier.padding(start = 6.dp))
                }
            }
        },
    ) {
        ChoiceRow(stringResource(R.string.deck_export_sets), sets, { sets = !sets }, role = Role.Checkbox)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val e = exported
        if (e == null && error == null) Loading()
        e?.let {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
                Text(it.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(12.dp))
            }
        }
    }
}
