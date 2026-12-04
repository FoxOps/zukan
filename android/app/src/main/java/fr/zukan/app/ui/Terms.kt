package fr.zukan.app.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import fr.zukan.app.R

// Generated from the web's translations: words the server sends in English (deck
// sections, card type groups, Lorcana inks, Riftbound domains).
private val TERMS = mapOf(
    "Main deck" to R.string.term_main_deck,
    "Main Deck" to R.string.term_main_deck_cap,
    "Spellbook" to R.string.term_spellbook,
    "Collection" to R.string.term_collection,
    "Sideboard" to R.string.term_sideboard,
    "Side Deck" to R.string.term_side_deck,
    "Atlas" to R.string.term_atlas,
    "Avatar" to R.string.term_avatar,
    "Battlefields" to R.string.term_battlefields,
    "Chosen champion" to R.string.term_chosen_champion,
    "Commander" to R.string.term_commander,
    "Companion" to R.string.term_companion,
    "Extra Deck" to R.string.term_extra_deck,
    "Legend" to R.string.term_legend,
    "Rune deck" to R.string.term_rune_deck,
    "Creature" to R.string.term_creature,
    "Planeswalker" to R.string.term_planeswalker,
    "Battle" to R.string.term_battle,
    "Instant" to R.string.term_instant,
    "Sorcery" to R.string.term_sorcery,
    "Artifact" to R.string.term_artifact,
    "Enchantment" to R.string.term_enchantment,
    "Land" to R.string.term_land,
    "Pokémon" to R.string.term_pokemon,
    "Supporter" to R.string.term_supporter,
    "Item" to R.string.term_item,
    "Pokémon Tool" to R.string.term_pokemon_tool,
    "Stadium" to R.string.term_stadium,
    "Trainer" to R.string.term_trainer,
    "Energy" to R.string.term_energy,
    "Character" to R.string.term_character,
    "Action" to R.string.term_action,
    "Song" to R.string.term_song,
    "Location" to R.string.term_location,
    "Unit" to R.string.term_unit,
    "Spell" to R.string.term_spell,
    "Gear" to R.string.term_gear,
    "Rune" to R.string.term_rune,
    "Battlefield" to R.string.term_battlefield,
    "Monster" to R.string.term_monster,
    "Trap" to R.string.term_trap,
    "Fusion" to R.string.term_fusion,
    "Synchro" to R.string.term_synchro,
    "Xyz" to R.string.term_xyz,
    "Link" to R.string.term_link,
    "Site" to R.string.term_site,
    "Minion" to R.string.term_minion,
    "Magic" to R.string.term_magic,
    "Aura" to R.string.term_aura,
    "Other" to R.string.term_other,
    "Amber" to R.string.term_amber,
    "Amethyst" to R.string.term_amethyst,
    "Emerald" to R.string.term_emerald,
    "Ruby" to R.string.term_ruby,
    "Sapphire" to R.string.term_sapphire,
    "Steel" to R.string.term_steel,
    "Fury" to R.string.term_fury,
    "Calm" to R.string.term_calm,
    "Mind" to R.string.term_mind,
    "Body" to R.string.term_body,
    "Chaos" to R.string.term_chaos,
    "Order" to R.string.term_order,
)

/** [english] in the app's language; unknown words stay as sent. */
@Composable
fun term(english: String): String = TERMS[english]?.let { stringResource(it) } ?: english

/** [term] outside composition. */
fun termIn(res: Resources, english: String): String = TERMS[english]?.let(res::getString) ?: english
