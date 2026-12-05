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
    val fraction = if (total > 0) completed.coerceIn(0, total).toFloat() / total else null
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
