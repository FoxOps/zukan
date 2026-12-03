package fr.zukan.app.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.zukan.app.R
import fr.zukan.app.data.DeckIssueOut
import fr.zukan.app.data.DeckValidationOut
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

// The format check of a deck in the app's language, as the web's `decks/issues.tsx`
// (the server's English text for codes not known here yet).

private fun JsonElement?.text(): String = when (this) {
    is JsonPrimitive -> content
    is JsonArray -> joinToString(", ") { it.text() }
    else -> ""
}

private fun JsonElement?.list(): List<String> = (this as? JsonArray)?.map { it.text() }.orEmpty()

/** Issue text: [term] translates the English words some issues carry (sections, inks). */
fun issueText(res: Resources, issue: DeckIssueOut, term: (String) -> String): String {
    val p = issue.params
    val n = p["count"].text().ifEmpty { "0" }
    val name = p["name"].text()
    val size = p["size"].text()
    fun s(id: Int, vararg args: String) = res.getString(id, *args)
    fun capitalized(values: List<String>) = values.joinToString(", ") { term(it.replaceFirstChar { c -> c.uppercase() }) }
    return when (issue.code) {
        "deck_size_exact" -> s(R.string.issue_deck_size_exact, n, size)
        "deck_size_min" -> s(R.string.issue_deck_size_min, n, size)
        "sideboard_max" -> s(R.string.issue_sideboard_max, n, size)
        "sideboard_ignored" -> s(R.string.issue_sideboard_ignored, n)
        "commander_unused" -> s(R.string.issue_commander_unused)
        "copy_limit" -> s(R.string.issue_copy_limit, name, n, p["limit"].text())
        "banned" -> s(R.string.issue_banned, name)
        "not_legal" -> s(R.string.issue_not_legal, name)
        "restricted" -> s(R.string.issue_restricted, name)
        "no_commander" -> s(R.string.issue_no_commander)
        "too_many_commanders" -> s(R.string.issue_too_many_commanders, p["count"].text().ifEmpty { "3" })
        "commander_pair" -> s(R.string.issue_commander_pair)
        "invalid_commander" -> s(R.string.issue_invalid_commander, name)
        "invalid_commander_creature" -> s(R.string.issue_invalid_commander_creature, name)
        "no_oathbreaker" -> s(R.string.issue_no_oathbreaker)
        "too_many_oathbreakers" -> s(R.string.issue_too_many_oathbreakers, n)
        "signature_spells" -> s(R.string.issue_signature_spells, n, size)
        "invalid_oathbreaker" -> s(R.string.issue_invalid_oathbreaker, name)
        "commander_rarity" -> s(R.string.issue_commander_rarity)
        "color_identity" -> s(R.string.issue_color_identity, name, p["colors"].text())
        "legality_unknown" -> s(R.string.issue_legality_unknown, n, p["names"].list().take(10).joinToString(", "))
        "deck_size" -> s(R.string.issue_deck_size, n, size)
        "section_unused" -> s(R.string.issue_section_unused, n)
        "no_basic" -> s(R.string.issue_no_basic)
        "basic_unknown" -> s(R.string.issue_basic_unknown)
        "ace_spec_max" -> s(R.string.issue_ace_spec_max, n)
        "ace_spec_banned" -> s(R.string.issue_ace_spec_banned, name)
        "radiant_max" -> s(R.string.issue_radiant_max, n)
        "rule_box" -> s(R.string.issue_rule_box, name)
        "single_type" -> s(R.string.issue_single_type, name, p["type"].text())
        "inks_max" -> s(R.string.issue_inks_max, n, capitalized(p["inks"].list()))
        "off_ink" -> s(R.string.issue_off_ink, name, capitalized(p["inks"].list()))
        "section_size_exact" -> s(R.string.issue_section_size_exact, term(p["section"].text()), n, size)
        "section_size_min" -> s(R.string.issue_section_size_min, term(p["section"].text()), n, size)
        "section_size_max" -> s(R.string.issue_section_size_max, term(p["section"].text()), n, size)
        "wrong_section" -> s(R.string.issue_wrong_section, name, term(p["section"].text()))
        "invalid_champion" -> s(R.string.issue_invalid_champion, name)
        "champion_tag" -> s(R.string.issue_champion_tag, name, p["tag"].text())
        "battlefield_duplicate" -> s(R.string.issue_battlefield_duplicate, name)
        "signature_max" -> s(R.string.issue_signature_max, n)
        "off_domain" -> s(R.string.issue_off_domain, name, capitalized(p["domains"].list()))
        "bans_unchecked" -> s(R.string.issue_bans_unchecked)
        "not_playable" -> s(R.string.issue_not_playable, name)
        "rarity_unknown" -> s(R.string.issue_rarity_unknown, n)
        "glc_bans" -> s(R.string.issue_glc_bans)
        "not_modelled" -> s(R.string.issue_not_modelled, p["names"].list().take(5).joinToString(", "))
        "companion" -> {
            val names = p["names"].list()
            val rule = companionRule(res, p["rule"].text(), p["size"].text())
            if (names.isEmpty()) {
                s(R.string.issue_companion, name, rule)
            } else {
                s(R.string.issue_companion_names, name, rule, names.take(5).joinToString(", ") + if (names.size > 5) "…" else "")
            }
        }
        "companion_count" -> s(R.string.issue_companion_count, n)
        "not_companion" -> s(R.string.issue_not_companion, name)
        "companion_unknown" -> s(R.string.issue_companion_unknown, name)
        "companion_value_unknown" -> s(R.string.issue_companion_value_unknown, name)
        else -> issue.message
    }
}

/** Condition of a Magic companion, by the server's rule id. */
private fun companionRule(res: Resources, rule: String, size: String): String = when (rule) {
    "gyruda" -> res.getString(R.string.rule_gyruda)
    "jegantha" -> res.getString(R.string.rule_jegantha)
    "kaheera" -> res.getString(R.string.rule_kaheera)
    "keruga" -> res.getString(R.string.rule_keruga)
    "lurrus" -> res.getString(R.string.rule_lurrus)
    "lutri" -> res.getString(R.string.rule_lutri)
    "obosh" -> res.getString(R.string.rule_obosh)
    "umori" -> res.getString(R.string.rule_umori)
    "yorion" -> if (size.isNotEmpty()) res.getString(R.string.rule_yorion_size, size) else res.getString(R.string.rule_yorion)
    "zirda" -> res.getString(R.string.rule_zirda)
    else -> rule
}

/** The issues (never blocking: a draft can be saved) and, folded, what could not be checked. */
@Composable
fun FormatCheck(validation: DeckValidationOut) {
    if (validation.issues.isEmpty() && validation.unverified.isEmpty()) return
    val res = LocalContext.current.resources
    val terms = rememberTerms()
    var unverified by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        validation.issues.forEach { issue ->
            val (mark, color) = when (issue.level) {
                "error" -> "✕" to MaterialTheme.colorScheme.error
                "warning" -> "!" to Color(0xFFE09B1B)
                else -> "i" to MaterialTheme.colorScheme.primary
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(mark, color = color, fontWeight = FontWeight.Bold)
                Text(issueText(res, issue, terms), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (validation.unverified.isNotEmpty()) {
            TextButton(onClick = { unverified = !unverified }) {
                Text(stringResource(R.string.not_verified, validation.unverified.size.toString()))
            }
            if (unverified) {
                validation.unverified.forEach { Text("? " + issueText(res, it, terms), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

/** [term] outside composition (issue texts are built in plain functions). */
@Composable
fun rememberTerms(): (String) -> String {
    val res = LocalContext.current.resources
    return remember(res) { { english: String -> termIn(res, english) } }
}
