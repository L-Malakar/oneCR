package com.lmalakar.onecr.core.designsystem.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Small uppercase section label used to group content on a screen
 * ("LIVE STATUS", "NEEDS ATTENTION", …) — the editorial touch added in v0.2.2.
 *
 * v0.3.15: an optional [color] — the Danger zone headings tint themselves
 * with the theme's error color so destructive sections read as dangerous
 * before a single row is read.
 */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Text(
        text = text.uppercase(),
        modifier = modifier.padding(top = 8.dp, bottom = 2.dp),
        style = MaterialTheme.typography.labelMedium.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.4.sp,
        ),
        color = when (color) {
            Color.Unspecified -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> color
        },
    )
}
