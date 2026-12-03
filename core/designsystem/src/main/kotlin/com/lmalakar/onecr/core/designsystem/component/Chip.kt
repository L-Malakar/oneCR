package com.lmalakar.onecr.core.designsystem.component

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The app's two pill chips, promoted here in v0.3.11 so every screen draws
 * the same shape: a fully rounded surface with a 10/4 dp label inside —
 * instead of the four private copies (dashboard, event log, notification
 * center, About) that had drifted apart in padding and text style.
 */

/**
 * Colored badge for event-kind rows ("call", "voip", "bridge", "service",
 * "error" …). Errors tint red; everything else sits in the secondary
 * container. The kind-to-label mapping matches [EventLogEntry]'s kind
 * constants (kept as plain strings here — the design system does not depend
 * on the data layer).
 */
@Composable
fun KindChip(kind: String, modifier: Modifier = Modifier) {
    val label = when (kind) {
        "privilege" -> "bridge"
        else -> kind
    }
    val isError = kind == "error"
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (isError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            },
        )
    }
}

/**
 * A generic status pill. [emphasized] renders the primary-on-primary
 * variant (the "Latest" tag, the highlighted target version); the default
 * is the quiet secondary-container variant ("Installed", "M4", version
 * tags on the About hero).
 */
@Composable
fun PillChip(
    text: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = if (emphasized) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (emphasized) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            },
        )
    }
}
