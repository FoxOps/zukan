package fr.zukan.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import fr.zukan.app.R
import fr.zukan.app.data.CardSummaryOut
import fr.zukan.app.data.GameOut
import fr.zukan.app.data.runCatchingCancellable
import fr.zukan.app.data.userMessage
import fr.zukan.app.log.ZLog
import fr.zukan.app.log.ZTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import java.io.File

// Pieces shared by the screens the web had first (Android 0.22).

/** "‹ [label]", the page's actions and ☰, above a page inside a screen. */
@Composable
fun BackRow(label: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    PageTopRow(onBack, label, actions)
}

/**
 * Runs [action] each time the app comes back to the front while this screen is shown
 * (data may have changed on the web or another phone meanwhile). Not when the screen first
 * appears: Compose replays ON_RESUME then, and a reload there restarted every screen's
 * first load (two requests per visit, the first one cancelled).
 */
@Composable
fun OnReturnToApp(action: () -> Unit) {
    val first = remember { booleanArrayOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (first[0]) {
            first[0] = false
        } else {
            ZLog.d(ZTag.SYNC) { "back in the app: screen reloads" }
            action()
        }
    }
}

/** Reload counter of a screen: goes up each time the app comes back to the front
 * ([OnReturnToApp]); key the screen's loads on it, and add one to load again. */
@Composable
fun rememberReload(): MutableIntState {
    val reload = remember { mutableIntStateOf(0) }
    OnReturnToApp { reload.intValue++ }
    return reload
}

/** Loading state: a spinner on a gold track, announced by TalkBack. */
@Composable
fun Loading(modifier: Modifier = Modifier) {
    val label = stringResource(R.string.loading_label)
    Box(modifier.fillMaxWidth().padding(32.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.onSurface, trackColor = MaterialTheme.colorScheme.primaryContainer)
    }
}

/** Load error with "Try again" (the page keeps what was typed). */
@Composable
fun ErrorCard(message: String?, onRetry: () -> Unit) {
    MessageCard(stringResource(R.string.error_title), message, icon = R.drawable.ic_refresh, action = {
        OutlineAction(stringResource(R.string.try_again), onRetry, icon = R.drawable.ic_refresh)
    })
}

/** Error text of a failed call, in the app's words. */
@Composable
fun errorText(): (Throwable) -> String {
    val context = LocalContext.current
    return { it.userMessage(context) }
}

/** One game among [games] (in a sheet). */
@Composable
fun GamePickerSheet(title: String, games: List<GameOut>, selected: String?, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    ZukanSheet(title, onDismiss) {
        Column {
            games.forEach { g -> ChoiceRow(g.name, g.id == selected, { onPick(g.id) }) }
        }
    }
}

/** A text to type (name, …): Save / Cancel. */
@Composable
fun TextDialog(
    title: String,
    label: String,
    initial: String,
    onDismiss: () -> Unit,
    confirm: String = stringResource(R.string.action_save),
    password: Boolean = false,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                text,
                { text = it },
                label = { Text(label) },
                singleLine = true,
                visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Yes / no before something that cannot be undone. */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Search a game's catalog by name (any language) and pick a card: adding to a list or a
 * deck. [action] labels each result's button ("+1", "Add"); [ownedOnly]: cards the user has. */
@Composable
fun CardSearchSheet(
    env: Env,
    title: String,
    game: String,
    onDismiss: () -> Unit,
    action: String = "+1",
    ownedOnly: Boolean = false,
    header: @Composable () -> Unit = {},
    // Under each result's name ("2 in deck · Owned 3").
    badge: @Composable (CardSummaryOut) -> Unit = {},
    onPick: (CardSummaryOut) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CardSummaryOut>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val message = errorText()
    LaunchedEffect(query, ownedOnly) {
        if (query.isBlank() && !ownedOnly) {
            results = null
            return@LaunchedEffect
        }
        delay(250)
        runCatchingCancellable { env.api!!.searchCards(query.ifBlank { null }, game, owned = ownedOnly.takeIf { it }, pageSize = 30) }
            .onSuccess { results = it.items; error = null }
            .onFailure { error = message(it) }
    }
    ZukanSheet(title, onDismiss) {
        header()
        PillSearchField(query, { query = it }, stringResource(R.string.search_any_language), Modifier.fillMaxWidth())
        val shown = results
        when {
            error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
            shown == null -> Text(stringResource(R.string.shopping_search_help), color = MaterialTheme.colorScheme.onSurfaceVariant)
            shown.isEmpty() -> Text(stringResource(R.string.no_cards_found), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> Column {
                shown.forEach { card ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onPick(card) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CardPicture(thumbLink(card.image), env.imageUrl, env.imageLoader, Modifier.width(36.dp), landscape = card.orientation == "landscape")
                        Column(Modifier.weight(1f)) {
                            Text(shownName(card.name, card.translation), style = MaterialTheme.typography.bodyLarge)
                            val where = listOfNotNull(card.set?.code, card.collectorNumber).joinToString(" ")
                            if (where.isNotEmpty()) Text(where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            badge(card)
                        }
                        Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

/** A file from the server (export, list download), handed to the app the user picks. */
suspend fun shareDownload(context: Context, body: ResponseBody, fileName: String, mime: String, title: String) {
    val file = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "exports").apply { mkdirs() }
        File(folder, fileName).also { out ->
            body.byteStream().use { input -> out.outputStream().use { input.copyTo(it) } }
        }
    }
    shareFile(context, file, mime, title)
}

/** Text made in the app (a decklist) as a file to share. */
suspend fun shareText(context: Context, text: String, fileName: String, title: String) {
    val file = withContext(Dispatchers.IO) {
        File(File(context.cacheDir, "exports").apply { mkdirs() }, fileName).also { it.writeText(text) }
    }
    shareFile(context, file, "text/plain", title)
}

private fun shareFile(context: Context, file: File, mime: String, title: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType(mime)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, title))
}

/** Safe file name part ("My deck!" -> "My-deck"). */
fun fileSafe(name: String): String = name.replace(Regex("[^\\p{L}\\p{N}._-]+"), "-").trim('-').ifEmpty { "zukan" }
