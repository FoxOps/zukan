package fr.zukan.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.zukan.app.BuildConfig
import fr.zukan.app.R
import fr.zukan.app.data.AppLanguage
import fr.zukan.app.data.OcrScript
import fr.zukan.app.data.Settings
import java.net.URI
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation

/** Bottom sheets opened from the settings rows. */
private enum class SettingsSheet { SCRIPT, AFTER_ADD, DEFAULTS, FINISH_GUESS, GAMES, LANGUAGE, SOURCES, MAIN_SOURCE, APP, MODULES, EMAIL, PASSWORD, THEME, ABOUT }

/** Name and what an optional module adds (as the web's `lib/modules.ts`). */
@Composable
private fun moduleName(id: String) = when (id) {
    "decks" -> stringResource(R.string.nav_decks)
    "binder" -> stringResource(R.string.nav_binder)
    else -> id
}

@Composable
private fun moduleText(id: String) = when (id) {
    "decks" -> stringResource(R.string.module_decks_text)
    "binder" -> stringResource(R.string.module_binder_text)
    else -> null
}

@Composable
private fun themeName(theme: String) = stringResource(
    when (theme) {
        "light" -> R.string.theme_light
        "dark" -> R.string.theme_dark
        else -> R.string.theme_system
    },
)

@Composable
fun SettingsScreen(
    session: SessionViewModel,
    state: SessionState,
    settings: Settings,
    updates: UpdateViewModel,
    updateState: UpdateState,
) {
    var sheet by rememberSaveable { mutableStateOf<SettingsSheet?>(null) }
    val languages = state.games.flatMap { it.languages }.distinct()
    val sources = state.games.flatMap { it.priceSources }.distinctBy { it.id }
    val shownSources = sources.filter { it.id in state.priceSources }
    val mainSource = sources.firstOrNull { it.id == state.priceSources.firstOrNull() }
    val defaultLanguage = settings.language?.let { languageName(it) } ?: stringResource(R.string.printing_language)
    val context = LocalContext.current
    val interfaceLanguage = AppLanguage.effective(context)
    val shownGames = state.catalog.takeIf { state.catalogGames != null }?.joinToString(", ") { it.name } ?: stringResource(R.string.all_games)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(stringResource(R.string.settings), stringResource(R.string.settings_subtitle))
        ProfileCard(state.username.orEmpty(), state.serverUrl, Modifier.padding(top = 12.dp)) { sheet = SettingsSheet.APP }

        // Email and password: local accounts only (an identity provider owns those of SSO
        // accounts); optional modules the user may turn on.
        SectionLabel(stringResource(R.string.group_account), Modifier.padding(top = 16.dp))
        SettingsGroup {
            val modulesShown = state.availableModules.isNotEmpty()
            SettingsRow(
                R.drawable.ic_globe,
                stringResource(R.string.email),
                (state.email ?: stringResource(R.string.no_email)) + if (state.sso) " · " + stringResource(R.string.sso_managed) else "",
                { sheet = SettingsSheet.EMAIL },
                divider = !state.sso || modulesShown,
            )
            if (!state.sso) {
                SettingsRow(
                    R.drawable.ic_settings,
                    stringResource(R.string.password_label),
                    stringResource(if (state.hasPassword) R.string.change_password else R.string.set_password),
                    { sheet = SettingsSheet.PASSWORD },
                    divider = modulesShown,
                )
            }
            if (modulesShown) {
                SettingsRow(
                    R.drawable.ic_deck,
                    stringResource(R.string.modules_title),
                    state.modules.filter { it in state.availableModules }.map { moduleName(it) }.ifEmpty { listOf(stringResource(R.string.modules_none)) }.joinToString(", "),
                    { sheet = SettingsSheet.MODULES },
                )
            }
        }

        SectionLabel(stringResource(R.string.group_scan), Modifier.padding(top = 16.dp))
        SettingsGroup {
            SettingsRow(R.drawable.ic_scan, stringResource(R.string.text_recognition), stringResource(settings.script.label), { sheet = SettingsSheet.SCRIPT }, divider = true)
            SettingsRow(
                R.drawable.ic_plus,
                stringResource(R.string.after_add),
                stringResource(if (settings.autoNext) R.string.after_add_next else R.string.after_add_stay),
                { sheet = SettingsSheet.AFTER_ADD },
                divider = true,
            )
            SettingsRow(R.drawable.ic_card, stringResource(R.string.default_values), "${settings.condition} · $defaultLanguage", { sheet = SettingsSheet.DEFAULTS }, divider = true)
            SettingsRow(
                R.drawable.ic_spark,
                stringResource(R.string.finish_guess),
                stringResource(if (settings.glareFinish) R.string.finish_guess_on else R.string.finish_guess_off),
                { sheet = SettingsSheet.FINISH_GUESS },
            )
        }

        SectionLabel(stringResource(R.string.group_display), Modifier.padding(top = 16.dp))
        SettingsGroup {
            SettingsRow(R.drawable.ic_search, stringResource(R.string.games_shown), shownGames, { sheet = SettingsSheet.GAMES }, divider = true)
            SettingsRow(R.drawable.ic_globe, stringResource(R.string.interface_language), languageName(interfaceLanguage), { sheet = SettingsSheet.LANGUAGE }, divider = true)
            SettingsRow(R.drawable.ic_spark, stringResource(R.string.appearance), themeName(settings.theme), { sheet = SettingsSheet.THEME })
        }

        if (sources.size > 1) {
            SectionLabel(stringResource(R.string.group_prices), Modifier.padding(top = 16.dp))
            SettingsGroup {
                SettingsRow(
                    R.drawable.ic_globe,
                    stringResource(R.string.price_sources),
                    shownSources.joinToString(", ") { it.name },
                    { sheet = SettingsSheet.SOURCES },
                    divider = state.priceSources.size > 1,
                )
                if (state.priceSources.size > 1) {
                    SettingsRow(
                        R.drawable.ic_spark,
                        stringResource(R.string.price_source),
                        mainSource?.let { "${it.name} · ${it.currency}" },
                        { sheet = SettingsSheet.MAIN_SOURCE },
                    )
                }
            }
        }

        SectionLabel(stringResource(R.string.group_app), Modifier.padding(top = 16.dp))
        SettingsGroup {
            SettingsRow(R.drawable.ic_settings, stringResource(R.string.app_and_connection), stringResource(R.string.app_and_connection_value), { sheet = SettingsSheet.APP }, divider = true)
            SettingsRow(R.drawable.ic_card, stringResource(R.string.about), state.serverVersion?.let { "v$it" }, { sheet = SettingsSheet.ABOUT })
        }
        Text(
            stringResource(R.string.app_footer, BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )
    }

    val close = { sheet = null }
    when (sheet) {
        SettingsSheet.SCRIPT -> ZukanSheet(stringResource(R.string.text_recognition), close, subtitle = stringResource(R.string.text_recognition_help)) {
            Column {
                OcrScript.entries.forEach { script ->
                    ChoiceRow(stringResource(script.label), settings.script == script, { session.updateSettings { it.copy(script = script) } })
                }
            }
        }
        SettingsSheet.AFTER_ADD -> ZukanSheet(stringResource(R.string.after_add), close) {
            Column {
                ChoiceRow(stringResource(R.string.after_add_stay), !settings.autoNext, { session.updateSettings { it.copy(autoNext = false) } })
                ChoiceRow(stringResource(R.string.after_add_next), settings.autoNext, { session.updateSettings { it.copy(autoNext = true) } })
            }
        }
        SettingsSheet.DEFAULTS -> ZukanSheet(stringResource(R.string.default_values), close, subtitle = stringResource(R.string.default_values_help)) {
            SheetSection(stringResource(R.string.default_condition)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CONDITIONS.forEach { c -> PillChip(c, settings.condition == c, { session.updateSettings { it.copy(condition = c) } }) }
                }
                Text("${settings.condition} · ${CONDITION_NAMES[settings.condition]}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SheetSection(stringResource(R.string.default_language)) {
                Column {
                    ChoiceRow(stringResource(R.string.printing_language), settings.language == null, { session.updateSettings { it.copy(language = null) } })
                    languages.forEach { l ->
                        ChoiceRow(
                            "${languageFlag(l) ?: ""} ${languageName(l)}".trim(),
                            settings.language == l,
                            { session.updateSettings { it.copy(language = l) } },
                        )
                    }
                }
            }
        }
        SettingsSheet.FINISH_GUESS -> ZukanSheet(stringResource(R.string.finish_guess), close, subtitle = stringResource(R.string.finish_guess_help)) {
            Column {
                ChoiceRow(stringResource(R.string.finish_guess_off), !settings.glareFinish, { session.updateSettings { it.copy(glareFinish = false) } })
                ChoiceRow(stringResource(R.string.finish_guess_on), settings.glareFinish, { session.updateSettings { it.copy(glareFinish = true) } })
            }
        }
        SettingsSheet.GAMES -> ZukanSheet(stringResource(R.string.games_shown), close, subtitle = stringResource(R.string.games_shown_help)) {
            Column {
                ChoiceRow(stringResource(R.string.all_games), state.catalogGames == null, { session.setCatalogGames(null) })
                state.games.forEach { g ->
                    val shown = state.catalogGames?.contains(g.id) ?: true
                    ChoiceRow(
                        g.name,
                        shown,
                        {
                            val current = state.catalogGames ?: state.games.map { it.id }
                            val next = if (g.id in current) current - g.id else current + g.id
                            // One game at least; every game is the same as all.
                            if (next.isNotEmpty()) session.setCatalogGames(next.takeIf { it.size < state.games.size })
                        },
                        // The last game shown stays.
                        enabled = !(shown && state.catalogGames?.size == 1),
                        role = Role.Checkbox,
                    )
                }
            }
        }
        SettingsSheet.LANGUAGE -> ZukanSheet(stringResource(R.string.interface_language), close, subtitle = stringResource(R.string.interface_language_help)) {
            Column {
                ChoiceRow(
                    stringResource(R.string.phone_language, languageName(AppLanguage.device())),
                    !state.languageChosen,
                    { session.followPhoneLanguage() },
                )
                AppLanguage.SUPPORTED.forEach { lang ->
                    // Saved on the account first; the app follows the account (see MainActivity).
                    ChoiceRow(languageName(lang), state.languageChosen && interfaceLanguage == lang, { session.setServerLanguage(lang) })
                }
            }
        }
        SettingsSheet.SOURCES -> ZukanSheet(stringResource(R.string.price_sources), close, subtitle = stringResource(R.string.price_sources_help)) {
            Column {
                sources.forEach { s ->
                    val on = s.id in state.priceSources
                    ChoiceRow(
                        s.name,
                        on,
                        { session.togglePriceSource(s.id) },
                        // One source at least stays shown.
                        enabled = !(on && state.priceSources.size == 1),
                        role = Role.Checkbox,
                        subtitle = s.currency,
                    )
                }
            }
        }
        SettingsSheet.MAIN_SOURCE -> ZukanSheet(stringResource(R.string.price_source), close, subtitle = stringResource(R.string.price_source_help)) {
            Column {
                shownSources.forEach { s ->
                    ChoiceRow(s.name, state.priceSources.first() == s.id, { session.setMainPriceSource(s.id) }, subtitle = s.currency)
                }
            }
        }
        SettingsSheet.APP -> ZukanSheet(stringResource(R.string.app_and_connection), close) {
            AppSheet(session, state, updates, updateState)
        }
        SettingsSheet.MODULES -> ZukanSheet(stringResource(R.string.modules_title), close, subtitle = stringResource(R.string.modules_help)) {
            Column {
                state.availableModules.forEach { id ->
                    val on = id in state.modules
                    ChoiceRow(moduleName(id), on, { session.setModule(id, !on) }, enabled = !state.busy, role = Role.Switch, subtitle = moduleText(id))
                }
            }
        }
        SettingsSheet.THEME -> ZukanSheet(stringResource(R.string.appearance), close) {
            Column {
                listOf("system", "light", "dark").forEach { t ->
                    ChoiceRow(themeName(t), settings.theme == t, { session.updateSettings { it.copy(theme = t) } })
                }
            }
        }
        SettingsSheet.EMAIL -> ZukanSheet(stringResource(R.string.email), close) {
            if (state.sso) {
                Text(state.email ?: stringResource(R.string.no_email), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.sso_managed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.ssoAccountUrl?.let { url ->
                    val uri = LocalUriHandler.current
                    GoldButton(stringResource(R.string.edit_profile), { uri.openUri(url) })
                }
            } else {
                var email by rememberSaveable { mutableStateOf(state.email.orEmpty()) }
                var current by remember { mutableStateOf("") }
                OutlinedTextField(
                    email, { email = it },
                    label = { Text(stringResource(R.string.email)) },
                    supportingText = { Text(stringResource(R.string.email_empty_help)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.hasPassword) PasswordField(current, { current = it }, stringResource(R.string.current_password))
                GoldButton(
                    stringResource(R.string.action_save),
                    { session.changeEmail(email, current, close) },
                    enabled = !state.busy && (!state.hasPassword || current.isNotEmpty()),
                )
            }
        }
        SettingsSheet.PASSWORD -> ZukanSheet(stringResource(if (state.hasPassword) R.string.change_password else R.string.set_password), close) {
            var current by remember { mutableStateOf("") }
            var next by remember { mutableStateOf("") }
            if (state.hasPassword) PasswordField(current, { current = it }, stringResource(R.string.current_password))
            PasswordField(next, { next = it }, stringResource(R.string.new_password), help = stringResource(R.string.password_min))
            GoldButton(
                stringResource(R.string.save_password),
                { session.changePassword(current, next, close) },
                enabled = !state.busy && next.length >= 8 && (!state.hasPassword || current.isNotEmpty()),
            )
        }
        SettingsSheet.ABOUT -> ZukanSheet(stringResource(R.string.about), close, subtitle = state.serverVersion?.let { "v$it" }) {
            Text(stringResource(R.string.about_what), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.about_prices), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.about_owners), style = MaterialTheme.typography.bodyMedium)
            SheetSection(stringResource(R.string.trademarks)) {
                state.games.forEach { g ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(g.name, style = MaterialTheme.typography.titleSmall)
                        // Publishers' own wording, in English.
                        g.legalNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
        null -> Unit
    }
}

/** Versions, updates, server and session. */
@Composable
private fun AppSheet(session: SessionViewModel, state: SessionState, updates: UpdateViewModel, updateState: UpdateState) {
    SheetSection(stringResource(R.string.versions)) {
        InfoLine(stringResource(R.string.app_name_label), BuildConfig.VERSION_NAME)
        InfoLine(stringResource(R.string.server_version), state.serverVersion ?: stringResource(R.string.unknown))
        if (updates.supported) {
            OutlinedButton(
                onClick = updates::checkNow,
                enabled = updateState !is UpdateState.Checking,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                ZIcon(R.drawable.ic_refresh, null, Modifier.padding(end = 8.dp))
                Text(stringResource(R.string.update_check))
            }
            val status = when (updateState) {
                UpdateState.Checking -> stringResource(R.string.update_checking)
                UpdateState.UpToDate -> stringResource(R.string.update_up_to_date)
                is UpdateState.Failed -> if (updateState.release == null) updateState.message else null
                else -> null
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            Text(stringResource(R.string.update_dev_build), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    SheetSection(stringResource(R.string.connection)) {
        InfoLine(stringResource(R.string.user), state.username.orEmpty())
        InfoLine(stringResource(R.string.server_address), state.serverUrl)
        OutlinedButton(onClick = session::disconnect, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            ZIcon(R.drawable.ic_server, null, Modifier.padding(end = 8.dp))
            Text(stringResource(R.string.change_server))
        }
        OutlinedButton(onClick = session::logout, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            ZIcon(R.drawable.ic_logout, null, Modifier.padding(end = 8.dp))
            Text(stringResource(R.string.log_out))
        }
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, help: String? = null) {
    OutlinedTextField(
        value, onChange,
        label = { Text(label) },
        supportingText = help?.let { { Text(it) } },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
    }
}

/** Initial, user name and server host; opens the app and connection sheet. */
@Composable
private fun ProfileCard(username: String, serverUrl: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val host = runCatching { URI(serverUrl).host }.getOrNull() ?: serverUrl
    Surface(onClick = onClick, shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant), contentAlignment = Alignment.Center) {
                Text(username.take(1).uppercase(), style = MaterialTheme.typography.headlineSmall)
            }
            Column(Modifier.weight(1f)) {
                Text(username, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(host, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            ZIcon(R.drawable.ic_chevron, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val OcrScript.label
    @StringRes get() = when (this) {
        OcrScript.AUTO -> R.string.script_auto
        OcrScript.LATIN -> R.string.script_latin
        OcrScript.JAPANESE -> R.string.script_japanese
        OcrScript.CHINESE -> R.string.script_chinese
        OcrScript.KOREAN -> R.string.script_korean
    }
