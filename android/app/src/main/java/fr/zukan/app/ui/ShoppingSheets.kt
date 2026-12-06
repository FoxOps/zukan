package fr.zukan.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import fr.zukan.app.R
import fr.zukan.app.data.PrintingOut
import fr.zukan.app.data.ShoppingItemAddIn
import fr.zukan.app.data.ShoppingListIn
import fr.zukan.app.data.ShoppingListOut
import fr.zukan.app.data.runCatchingCancellable
import kotlinx.coroutines.launch

// Shopping sheets other screens open too: editions of an item, add a card to a list.
/** Accepted editions of a card on a list: none ticked = any edition. */
@Composable
fun EditionSheet(env: Env, cardId: Int, selected: List<Int>, onDismiss: () -> Unit, onSave: (List<Int>) -> Unit) {
    var printings by remember { mutableStateOf<List<PrintingOut>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf(selected.toSet()) }
    val message = errorText()
    LaunchedEffect(cardId) {
        runCatchingCancellable { env.api!!.printings(cardId, "", 200) }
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
        runCatchingCancellable { env.api!!.shoppingLists() }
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
