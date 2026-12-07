package fr.zukan.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import fr.zukan.app.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign

/**
 * Shared identity for holdings, printings, deck entries and binder entries.
 * Pass the result of shownName and the existing CardPicture. The owning screen
 * supplies its localized metadata and keeps its open, edit or reserve action.
 * A decorative thumbnail can use a null content description when the adjacent
 * name already identifies the card.
 */
@Composable
fun CardIdentityRow(
    name: AnnotatedString,
    thumbnail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    details: @Composable ColumnScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        thumbnail()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            details()
        }
    }
}

/**
 * A count shared by decks, binders and shopping lists. The supplied localized
 * label includes the unit and both counts, for example "63 cartes réservées sur 100".
 * A missing target leaves the label visible. Over-target values saturate the bar
 * while the caller's label retains the original counts.
 */
@Composable
fun LabeledProgress(
    label: String,
    completed: Int,
    total: Int,
    modifier: Modifier = Modifier,
) {
    val fraction = progressFraction(completed, total)
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = label
            if (fraction != null) {
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            }
        },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                color = MaterialTheme.colorScheme.primaryContainer,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Share of the bar of a [LabeledProgress]: null without a target (text only), capped at full. */
fun progressFraction(completed: Int, total: Int): Float? =
    if (total > 0) completed.coerceIn(0, total).toFloat() / total else null

/** The two official signatures have different canvases. Fit each original at its own ratio. */
@Composable
fun AlbumBrandSignature(modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val resource = if (dark) R.drawable.album_signature_dark else R.drawable.album_signature_light
    val ratio = 840f / if (dark) 299f else 284f
    Image(
        painterResource(resource),
        contentDescription = stringResource(R.string.app_name),
        modifier = modifier.width(214.dp).aspectRatio(ratio),
    )
}

@Composable
fun AlbumSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun AlbumSectionHeading(title: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        action()
    }
}

/**
 * A setting or a choice shown as "label … value ›" (Settings, Finance breakdown, review of a
 * copy). Tapping opens the owner's picker. Inside a [SettingsGroup], pass [inGroup] for the
 * inner padding; [divider] draws the inset line under it.
 */
@Composable
fun AlbumValueRow(
    label: String,
    value: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    inGroup: Boolean = true,
    divider: Boolean = false,
) {
    val row = modifier.fillMaxWidth().let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }
        .heightIn(min = 56.dp).padding(horizontal = if (inGroup) 16.dp else 0.dp, vertical = 12.dp)
    Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        // Right-aligned against the chevron; long values wrap within a capped width.
        Text(value, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 200.dp))
        if (onClick != null) ZIcon(R.drawable.ic_chevron, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (divider) {
        if (inGroup) GroupDivider() else HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    }
}

/**
 * One row of a bordered 20 dp panel drawn across the items of a lazy list: only the [first]
 * row has the top corners, only the [last] one the bottom corners, and an inset divider
 * separates the rows. Keep no spacing between the items of the group.
 */
@Composable
fun Modifier.groupSegment(first: Boolean, last: Boolean): Modifier {
    val fill = MaterialTheme.colorScheme.surfaceContainerLow
    val line = MaterialTheme.colorScheme.outline
    val radius = 20.dp
    val shape = RoundedCornerShape(
        topStart = if (first) radius else 0.dp, topEnd = if (first) radius else 0.dp,
        bottomStart = if (last) radius else 0.dp, bottomEnd = if (last) radius else 0.dp,
    )
    return this
        .drawBehind {
            val r = radius.toPx()
            val stroke = 1.dp.toPx()
            val inset = 16.dp.toPx()
            // A rounded box running past the open edges, cut at the row: side lines only.
            val top = if (first) 0f else -2 * r
            val bottom = if (last) size.height else size.height + 2 * r
            clipRect {
                drawRoundRect(fill, Offset(0f, top), Size(size.width, bottom - top), CornerRadius(r))
                drawRoundRect(
                    line, Offset(stroke / 2, top + stroke / 2), Size(size.width - stroke, bottom - top - stroke),
                    CornerRadius(r), style = Stroke(stroke),
                )
            }
            if (!last) drawLine(line, Offset(inset, size.height - stroke / 2), Offset(size.width - inset, size.height - stroke / 2), stroke)
        }
        .clip(shape)
}

/** Written state with an icon (deck rules, completion): leaf when [ok], error colours otherwise. */
@Composable
fun AlbumStatusPill(text: String, ok: Boolean, modifier: Modifier = Modifier) {
    val leaf = Color(0xFF3C7255)
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (ok) leaf else MaterialTheme.colorScheme.errorContainer,
        contentColor = if (ok) Color.White else MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ZIcon(if (ok) R.drawable.ic_check else R.drawable.ic_close, null, Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Flexible card label. A caller supplies the image provider, reference and navigation. */
@Composable
fun AlbumShelfCard(
    name: AnnotatedString,
    reference: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit,
) {
    Column(
        modifier.clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { artwork() }
        }
        Text(name, style = MaterialTheme.typography.labelLarge)
        if (reference.isNotBlank()) Text(reference, style = MaterialTheme.typography.bodySmall)
    }
}
