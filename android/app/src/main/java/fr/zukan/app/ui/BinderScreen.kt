package fr.zukan.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import fr.zukan.app.R
import fr.zukan.app.data.AdjustIn
import fr.zukan.app.data.BinderDetailOut
import fr.zukan.app.data.BinderIn
import fr.zukan.app.data.BinderOut
import fr.zukan.app.data.BinderRowOut
import fr.zukan.app.data.SetOut
import fr.zukan.app.data.runCatchingCancellable
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException
import java.text.Normalizer

// Binder (optional module): follow sets and check off the cards owned, as on the web.

/** Lower case without accents, to search a set by name or number. */
fun normalized(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

/** Rows shown by the tab ("all", "missing", "owned") and the search words. */
fun binderRows(rows: List<BinderRowOut>, shown: String, search: String): List<BinderRowOut> {
    val words = normalized(search.trim())
    return rows.filter { r ->
        (shown == "all" || (shown == "owned") == (r.quantity > 0)) &&
            (words.isEmpty() || normalized("${r.collectorNumber.orEmpty()} ${r.name} ${r.translation.orEmpty()}").contains(words))
    }
}

@Composable
fun BinderScreen(env: Env, openId: Int?, onOpen: (Int?) -> Unit) {
    BackHandler(enabled = openId != null) { onOpen(null) }
    if (openId == null) BinderList(env, onOpen) else BinderDetail(env, openId) { onOpen(null) }
}

@Composable
private fun filterLabel(env: Env, binder: BinderOut): String {
    val finish = binder.finish?.let { f -> env.game(binder.gameId)?.finishes?.firstOrNull { it.code == f }?.name ?: f }
    val language = binder.language?.let { languageName(it) }
    return when {
        finish == null && language == null -> stringResource(R.string.binder_any_both)
        else -> listOf(language ?: stringResource(R.string.binder_any_language), finish ?: stringResource(R.string.binder_any_finish)).joinToString(" · ")
    }
}

@Composable
private fun BinderProgress(binder: BinderOut) {
    val label = stringResource(R.string.binder_progress, binder.owned, binder.total) +
        if (binder.total > 0 && binder.owned >= binder.total) " · " + stringResource(R.string.shopping_complete) else ""
    LabeledProgress(label, binder.owned, binder.total)
}

@Composable
private fun BinderList(env: Env, onOpen: (Int) -> Unit) {
    val api = env.api
    var binders by remember { mutableStateOf<List<BinderOut>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var following by remember { mutableStateOf(false) }
    val message = errorText()
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(api, reload, env.stockVersion) {
        if (api == null) return@LaunchedEffect
        runCatchingCancellable { api.binders() }.onSuccess { binders = it; error = null }.onFailure { error = message(it) }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader(stringResource(R.string.nav_binder), stringResource(R.string.binder_subtitle)) }
        item { GoldButton(stringResource(R.string.binder_follow), { following = true }, enabled = api != null) }
        val shown = binders
        when {
            error != null -> item { ErrorCard(error) { reload++ } }
            shown == null -> item { Loading() }
            shown.isEmpty() -> item { MessageCard(stringResource(R.string.binder_empty), null, icon = R.drawable.ic_binder) }
            else -> items(shown, key = { it.id }) { b ->
                Surface(
                    onClick = { onOpen(b.id) },
                    shape = CardShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(b.set.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            ZIcon(R.drawable.ic_chevron, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            listOf(env.gameName(b.gameId), b.set.code, filterLabel(env, b)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        BinderProgress(b)
                    }
                }
            }
        }
    }
    if (following) {
        FollowSetDialog(env, { following = false }) { body ->
            following = false
            // Opened once followed.
            scope.launch {
                runCatchingCancellable { api!!.followSet(body) }.onSuccess { onOpen(it.id) }.onFailure { error = message(it) }
            }
        }
    }
}

/** Game, set, and optionally the language and finish a copy must have to check a card off. */
@Composable
private fun FollowSetDialog(env: Env, onDismiss: () -> Unit, onFollow: (BinderIn) -> Unit) {
    val games = env.catalog.ifEmpty { env.games }
    var game by remember { mutableStateOf(games.firstOrNull()?.id) }
    var set by remember { mutableStateOf<SetOut?>(null) }
    var language by remember { mutableStateOf<String?>(null) }
    var finish by remember { mutableStateOf<String?>(null) }
    var pickGame by remember { mutableStateOf(false) }
    var pickSet by remember { mutableStateOf(false) }
    val info = env.game(game)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.binder_follow)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PickerRow(info?.name ?: stringResource(R.string.choose_game), { pickGame = true })
                PickerRow(set?.let { "${it.code} · ${it.name}" } ?: stringResource(R.string.choose_set), { pickSet = true })
                if (info != null) {
                    Text(stringResource(R.string.binder_filter_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PillChip(stringResource(R.string.binder_any_language), language == null, { language = null })
                        info.languages.forEach { l -> PillChip(languageName(l), language == l, { language = l }) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PillChip(stringResource(R.string.binder_any_finish), finish == null, { finish = null })
                        info.finishes.forEach { f -> PillChip(f.name, finish == f.code, { finish = f.code }) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { set?.let { onFollow(BinderIn(it.id, language, finish)) } }, enabled = set != null) {
                Text(stringResource(R.string.binder_follow_action))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (pickGame) {
        GamePickerSheet(stringResource(R.string.choose_game), games, game, {
            if (it != game) {
                game = it; set = null; language = null; finish = null
            }
            pickGame = false
        }) { pickGame = false }
    }
    if (pickSet && game != null) {
        SetPicker(env.api, game!!, onPick = { set = it; pickSet = false }, onDismiss = { pickSet = false })
    }
}

@Composable
private fun BinderDetail(env: Env, id: Int, onBack: () -> Unit) {
    val api = env.api
    var detail by remember { mutableStateOf<BinderDetailOut?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var shown by rememberSaveable { mutableStateOf("all") }
    var search by rememberSaveable { mutableStateOf("") }
    var removing by remember { mutableStateOf<BinderRowOut?>(null) }
    var unfollowing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val message = errorText()
    val scope = rememberCoroutineScope()
    val removed = stringResource(R.string.shopping_removed)
    val updated = stringResource(R.string.shopping_updated)
    val nothing = stringResource(R.string.shopping_nothing)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(api, id, reload, env.stockVersion) {
        if (api == null) return@LaunchedEffect
        runCatchingCancellable { api.binder(id) }
            .onSuccess { detail = it; error = null }
            .onFailure { if (it is HttpException && it.code() == 404) onBack() else error = message(it) }
    }
    fun run(block: suspend () -> Unit) {
        busy = true
        scope.launch {
            runCatchingCancellable { block() }.onFailure { error = message(it) }
            busy = false
        }
    }
    val d = detail
    val binder = d?.binder
    val game = env.game(binder?.gameId)
    // The card rows form one continuous panel: the other items carry their own spacing.
    val gap = Modifier.padding(bottom = 12.dp)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        item { BackRow(stringResource(R.string.nav_binder), onBack) }
        error?.let { e -> item { Box(gap) { ErrorCard(e) { error = null; reload++ } } } }
        if (d == null || binder == null) {
            if (error == null) item { Loading() }
            return@LazyColumn
        }
        item {
            Column(gap, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ScreenHeader(binder.set.name, "${env.gameName(binder.gameId)} · ${binder.set.code} · ${filterLabel(env, binder)}", mascot = false)
                AlbumSurface { BinderProgress(binder) }
            }
        }
        if (game != null) {
            item {
                Column(gap, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PillChip(stringResource(R.string.binder_any_language), binder.language == null, { if (!busy) run { api!!.updateBinder(id, filters(null, binder.finish)); reload++ } })
                        game.languages.forEach { l ->
                            PillChip(languageName(l), binder.language == l, { if (!busy) run { api!!.updateBinder(id, filters(l, binder.finish)); reload++ } })
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PillChip(stringResource(R.string.binder_any_finish), binder.finish == null, { if (!busy) run { api!!.updateBinder(id, filters(binder.language, null)); reload++ } })
                        game.finishes.forEach { f ->
                            PillChip(f.name, binder.finish == f.code, { if (!busy) run { api!!.updateBinder(id, filters(binder.language, f.code)); reload++ } })
                        }
                    }
                }
            }
        }
        item {
            FlowRow(gap, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy, shape = FieldShape, modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    run {
                        val synced = api!!.binderShoppingList(id)
                        when (synced.status) {
                            "created" -> synced.list?.let { env.openList(it.id) }
                            "updated" -> env.snackbar.showSnackbar(updated)
                            "deleted" -> env.snackbar.showSnackbar(removed)
                            else -> env.snackbar.showSnackbar(nothing)
                        }
                        reload++
                    }
                }) {
                    ZIcon(R.drawable.ic_checklist, null, Modifier.padding(end = 8.dp).size(20.dp))
                    Text(stringResource(if (d.shoppingListId != null) R.string.shopping_update else R.string.shopping_create), style = MaterialTheme.typography.labelLarge)
                }
                d.shoppingListId?.let { listId -> OutlineAction(stringResource(R.string.nav_lists), { env.openList(listId) }, icon = R.drawable.ic_list) }
                TextButton(onClick = { unfollowing = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.binder_stop), color = MaterialTheme.colorScheme.error) }
            }
        }
        item {
            val counts = mapOf("all" to d.rows.size, "owned" to binder.owned, "missing" to binder.total - binder.owned)
            Row(gap.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PillChip(stringResource(R.string.shown_all, counts["all"]!!), shown == "all", { shown = "all" })
                PillChip(stringResource(R.string.shown_missing, counts["missing"]!!), shown == "missing", { shown = "missing" })
                PillChip(stringResource(R.string.shown_owned, counts["owned"]!!), shown == "owned", { shown = "owned" })
            }
        }
        item { PillSearchField(search, { search = it }, stringResource(R.string.binder_search), gap.fillMaxWidth()) }
        val rows = binderRows(d.rows, shown, search)
        if (rows.isEmpty()) item { MessageCard(stringResource(R.string.binder_no_card), null, icon = R.drawable.ic_search) }
        itemsIndexed(rows, key = { _, it -> it.printingId }) { index, row ->
            BinderRow(env, binder, row, Modifier.groupSegment(index == 0, index == rows.lastIndex)) {
                // Ticking a missing card opens it to choose finish, language and condition;
                // unticking an owned one removes a copy after a confirm.
                if (row.quantity > 0) removing = row else env.openCard(row.cardId, row.printingId)
            }
        }
    }
    removing?.let { row ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.binder_remove_title, row.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.binder_remove_text))
                    row.items.forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FinishBadge(game, item.finish)
                            ConditionBadge(item.condition)
                            LangFlag(item.language)
                            Text("× ${item.quantity}", Modifier.weight(1f))
                            TextButton(enabled = !busy, onClick = {
                                run {
                                    api!!.adjust(AdjustIn(row.printingId, item.finish, item.condition, item.language, -1, source = "web"))
                                    removing = null
                                    env.onStockChanged()
                                }
                            }) { Text(stringResource(R.string.binder_remove_one), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (unfollowing && binder != null) {
        ConfirmDialog(
            stringResource(R.string.binder_stop_title, binder.set.name),
            stringResource(R.string.binder_stop_text),
            stringResource(R.string.binder_stop),
            onDismiss = { unfollowing = false },
        ) { run { api!!.unfollowSet(id); onBack() } }
    }
}

/** PATCH body: both filters, null for any (sent as null). */
private fun filters(language: String?, finish: String?) = JsonObject(
    mapOf(
        "language" to (language?.let(::JsonPrimitive) ?: JsonNull),
        "finish" to (finish?.let(::JsonPrimitive) ?: JsonNull),
    ),
)

@Composable
private fun BinderRow(env: Env, binder: BinderOut, row: BinderRowOut, modifier: Modifier = Modifier, onTick: () -> Unit) {
    val owned = row.quantity > 0
    val label = if (owned) stringResource(R.string.binder_remove_named, row.name) else stringResource(R.string.binder_add_named, row.name)
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = owned, onCheckedChange = { onTick() }, modifier = Modifier.semantics { contentDescription = label })
        CardPicture(
            thumbLink(row.image),
            env.imageUrl,
            env.imageLoader,
            Modifier.width(36.dp).alpha(if (owned) 1f else 0.5f).clickable(role = Role.Button) { env.openCard(row.cardId, row.printingId) },
            landscape = row.orientation == "landscape",
        )
        Column(Modifier.weight(1f).clickable(role = Role.Button) { env.openCard(row.cardId, row.printingId) }) {
            Text(shownName(row.name, row.translation), style = MaterialTheme.typography.bodyLarge, color = if (owned) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                row.collectorNumber?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                RarityBadge(env.game(binder.gameId), row.rarity, row.rarityCode, env.imageUrl, env.imageLoader, lang = binder.set.lang)
            }
        }
        Text(if (owned) "${row.quantity}" else "—", style = MaterialTheme.typography.titleSmall)
    }
}
