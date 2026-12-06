package fr.zukan.app.ui

import android.content.ClipData
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.zukan.app.R
import fr.zukan.app.data.DeckDetailOut
import fr.zukan.app.data.DeckEntryOut
import fr.zukan.app.data.DeckExportOut
import fr.zukan.app.data.DeckImportEntryIn
import fr.zukan.app.data.DeckImportIn
import fr.zukan.app.data.DeckImportLineOut
import fr.zukan.app.data.DeckImportPreviewIn
import fr.zukan.app.data.DeckItemOut
import fr.zukan.app.data.DeckOut
import fr.zukan.app.data.DeckPrintingOut
import fr.zukan.app.data.runCatchingCancellable
import kotlinx.coroutines.launch

// Sheets of a deck: add cards, printing of a line, copies set aside, import and export.
/** Search the deck's game (owned cards only if wanted) and add one copy to a section. */
@Composable
internal fun AddCardsSheet(env: Env, detail: DeckDetailOut, sections: List<Pair<String, String>>, busy: Boolean, onDismiss: () -> Unit, onAdd: (Int, String) -> Unit) {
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
                inDeck[card.id]?.let { OutlineBadge(stringResource(R.string.deck_in_deck, it.requested.toString()), MaterialTheme.colorScheme.primary, strong = true) }
                OutlineBadge(stringResource(R.string.deck_owned_n, card.ownedCopies.toString()), if (card.ownedCopies > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
        },
    ) { card -> if (!busy) onAdd(card.id, section) }
}

/** The card's printings, for a line (all its copies, or one copy split off), or any. */
@Composable
internal fun PrintingSheet(env: Env, deckId: Int, row: DeckRow, split: Boolean, onDismiss: () -> Unit, onChoose: (Int?) -> Unit) {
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
internal fun CopiesSheet(env: Env, detail: DeckDetailOut, entry: DeckEntryOut, onDismiss: () -> Unit, onChange: (Boolean, Int) -> Unit) {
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
                                if (item.printingId in asked) OutlineBadge(stringResource(R.string.deck_asked_for), MaterialTheme.colorScheme.primary, strong = true)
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
internal fun ImportSheet(env: Env, detail: DeckDetailOut, sections: List<Pair<String, String>>, onDismiss: () -> Unit, onDone: () -> Unit) {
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
                OutlineBadge(statusText, color, strong = true)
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
internal fun ExportSheet(env: Env, deck: DeckOut, onDismiss: () -> Unit) {
    var sets by remember { mutableStateOf(true) }
    var exported by remember { mutableStateOf<DeckExportOut?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val message = errorText()
    val clipboard = LocalClipboard.current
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
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(deck.name, e!!.text)))
                        env.snackbar.showSnackbar(copied)
                    }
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
