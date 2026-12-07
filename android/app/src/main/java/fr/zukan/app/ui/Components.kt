package fr.zukan.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.zukan.app.R
import fr.zukan.app.data.ItemOut

// Building blocks of the L'Album design (designer kit "Android GUI v2"): 12 dp controls,
// 16 dp cards, 20 dp panels, gold actions, grouped rows, bottom sheets. Touch targets stay
// 48 dp even where the drawn shape is smaller.

val CardShape = RoundedCornerShape(20.dp)
val FieldShape = RoundedCornerShape(12.dp)
private val RowShape = RoundedCornerShape(12.dp)

/** One of the redesign's line icons (res/drawable/ic_*.xml), in the content colour. */
@Composable
fun ZIcon(@DrawableRes id: Int, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Icon(painterResource(id), contentDescription, modifier.size(24.dp), tint = tint)
}

/** Opens the side menu (☰): set by the app around its screens, null on the login screen. */
val LocalOpenMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Goes back from a top-level screen (to the Album): set by the app, null on the Album itself. */
val LocalBack = staticCompositionLocalOf<(() -> Unit)?> { null }

/** "‹ Back" on the left, the menu (☰) on the right: the top of every L'Album page. */
@Composable
fun PageTopRow(onBack: (() -> Unit)?, backLabel: String? = null, actions: @Composable () -> Unit = {}) {
    val openMenu = LocalOpenMenu.current
    Row(Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            TextButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp).heightIn(min = 48.dp)) {
                ZIcon(R.drawable.ic_chevron, null, Modifier.size(20.dp).graphicsLayer { rotationZ = 180f }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    backLabel ?: stringResource(R.string.back),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.weight(1f))
        actions()
        if (openMenu != null) {
            IconButton(onClick = openMenu, modifier = Modifier.offset(x = 12.dp)) { ZIcon(R.drawable.ic_menu, stringResource(R.string.menu_open)) }
        }
    }
}

/** Page title (Nunito 800, 32 sp, two lines allowed) and a short subtitle. [mascot] (top-level
 * screens): the "‹ Back / ☰" row above; pages inside a screen put their own [BackRow] there. */
@Composable
fun ScreenHeader(title: String, subtitle: String?, modifier: Modifier = Modifier, mascot: Boolean = true) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mascot) PageTopRow(LocalBack.current)
        Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Rounded search field with a magnifier and a clear button. */
@Composable
fun PillSearchField(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { ZIcon(R.drawable.ic_search, null) },
        trailingIcon = if (value.isNotEmpty()) {
            { IconButton(onClick = { onValueChange("") }) { ZIcon(R.drawable.ic_close, stringResource(R.string.clear)) } }
        } else {
            null
        },
        singleLine = true,
        shape = FieldShape,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedBorderColor = MaterialTheme.colorScheme.onSurface,
            unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedLeadingIconColor = MaterialTheme.colorScheme.onSurface,
            unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        // Named for TalkBack once text is typed too (the placeholder goes then).
        modifier = modifier.heightIn(min = 56.dp).semantics { contentDescription = placeholder },
    )
}

/** Gold when selected, outlined otherwise (games, conditions, colours). */
@Composable
fun PillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    Surface(
        selected = selected,
        onClick = onClick,
        shape = FieldShape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Text(label, style = MaterialTheme.typography.labelLarge, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** Uppercase group title ("SCAN AND ADD"). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 0.5.sp,
        modifier = modifier.semantics { heading() },
    )
}

/** Bordered 20 dp panel holding rows (settings, sections, rankings). */
@Composable
fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

/** Icon on a tinted tile, title, optional value under it and a chevron; a divider under all
 * but the last. */
@Composable
fun SettingsRow(@DrawableRes icon: Int, title: String, value: String?, onClick: () -> Unit, divider: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontSize = 18.sp)
            value?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        ZIcon(R.drawable.ic_chevron, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (divider) GroupDivider()
}

/** Inset divider between the rows of a [SettingsGroup]. */
@Composable
fun GroupDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outline)

/** A line icon on a 48 dp tinted tile (rows of More, Finance rankings, Settings). */
@Composable
fun IconTile(@DrawableRes icon: Int) {
    Box(
        Modifier.size(48.dp).clip(FieldShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) { ZIcon(icon, null) }
}

/** Field-like row opening a list of choices (language, sort, set). */
@Composable
fun PickerRow(text: String, onClick: () -> Unit, @DrawableRes icon: Int? = null, expanded: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().clip(RowShape)
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outline, RowShape)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon?.let { ZIcon(it, null) }
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        ZIcon(R.drawable.ic_chevron, null, Modifier.graphicsLayer { rotationZ = if (expanded) 90f else 0f })
    }
}

/** One option of a list in a sheet: radio (one choice) or checkbox (several). */
@Composable
fun ChoiceRow(text: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true, role: Role = Role.RadioButton, subtitle: String? = null) {
    Row(
        Modifier.fillMaxWidth().clip(RowShape)
            .selectable(selected = selected, enabled = enabled, role = role, onClick = onClick)
            .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else null,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (selected) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                ZIcon(R.drawable.ic_check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

/** − quantity + in a bordered 12 dp box (48 dp buttons). */
@Composable
fun QuantityStepper(
    quantity: Int,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier,
    canDecrease: Boolean = true,
    canIncrease: Boolean = true,
) {
    Row(
        modifier.clip(RowShape).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.onSurfaceVariant, RowShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onMinus, enabled = canDecrease) { ZIcon(R.drawable.ic_minus, stringResource(R.string.less)) }
        Text("$quantity", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.sizeIn(minWidth = 28.dp))
        IconButton(onClick = onPlus, enabled = canIncrease) { ZIcon(R.drawable.ic_plus, stringResource(R.string.more)) }
    }
}

/** Full-width gold call to action; optional decorative icon shares the adjacent label. */
@Composable
fun GoldButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ctaColors(),
        shape = MaterialTheme.shapes.small,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        if (icon != null) ZIcon(icon, null, Modifier.padding(end = 8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Bottom sheet with a title, a close button, scrolling content and an optional footer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZukanSheet(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f).semantics { heading() })
                IconButton(onClick = onDismiss) { ZIcon(R.drawable.ic_close, stringResource(R.string.close)) }
            }
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.size(16.dp))
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                content = content,
            )
            footer?.let {
                Column(Modifier.padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, content = it)
            }
            if (footer == null) Spacer(Modifier.size(24.dp))
        }
    }
}

/** Titled block inside a sheet. */
@Composable
fun SheetSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontSize = 18.sp, modifier = Modifier.semantics { heading() })
        content()
    }
}

/** Reset (text) and apply (gold) at the bottom of a filter sheet. */
@Composable
fun ColumnScope.FilterFooter(onReset: () -> Unit, onApply: () -> Unit) {
    TextButton(onClick = onReset, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.reset_filters), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
    Spacer(Modifier.size(8.dp))
    GoldButton(stringResource(R.string.apply_filters), onApply)
}

/** Empty, error and info states: bordered panel, icon (or small picture) beside the title,
 * text and the recovery action under it. */
@Composable
fun MessageCard(
    title: String,
    text: String?,
    modifier: Modifier = Modifier,
    picture: (@Composable () -> Unit)? = null,
    @DrawableRes icon: Int? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            when {
                icon != null -> ZIcon(icon, null)
                picture != null -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { picture() }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                action?.invoke()
            }
        }
    }
}

/** Secondary action of the design: outlined 12 dp button with an optional icon. */
@Composable
fun OutlineAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true) {
    androidx.compose.material3.OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = FieldShape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurfaceVariant),
        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        if (icon != null) ZIcon(icon, null, Modifier.padding(end = 8.dp).size(20.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

/** Cardmarket condition code on a sand tag. */
@Composable
fun ConditionTag(code: String) {
    Box(
        Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.outlineVariant).padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(code, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Cardmarket grading names (the same words in every language on Cardmarket). */
val CONDITION_NAMES = mapOf(
    "MT" to "Mint", "NM" to "Near Mint", "EX" to "Excellent", "GD" to "Good",
    "LP" to "Light Played", "PL" to "Played", "PO" to "Poor",
)

/** A collection item on one line (opens its card): name, set, copies and an amount. */
@Composable
fun ItemLine(env: Env, item: ItemOut, amount: String, detail: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { env.openCard(item.cardId, item.printingId) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(shownName(item.name, item.translation), style = MaterialTheme.typography.bodyMedium)
            Text(
                detail ?: listOfNotNull(item.set?.code, item.collectorNumber, "× ${item.quantity}".takeIf { item.quantity > 1 }).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(amount, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Bordered 20 dp panel with a title (the web's panels). */
@Composable
fun Panel(title: String, modifier: Modifier = Modifier, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { heading() })
            subtitle?.let { Muted(it) }
            content()
        }
    }
}

@Composable
fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
