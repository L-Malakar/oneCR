package com.lmalakar.onecr.core.designsystem.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Rounded tonal icon container leading modern cards (v0.2.6). Promoted here
 * in v0.3.11 so every screen draws the same tile: a 36 dp, 10 dp-rounded
 * box in a container color with a 20 dp icon in it — instead of each screen
 * keeping a private copy with drifting sizes.
 *
 * [size] and [corner] rarely need overriding; the two color parameters let
 * a card switch the tile to a warning or success tone without new shapes.
 */
@Composable
fun IconTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    iconColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    corner: Dp = 10.dp,
) {
    val iconSize = size / 1.8f // 20 dp at the default 36 dp tile
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(iconSize),
            tint = iconColor,
        )
    }
}

/**
 * The same tile for image-based icons (the brand logo). Kept alongside the
 * vector variant so a header can swap one for the other without layout
 * changes.
 */
@Composable
fun IconTile(
    painter: Painter,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    corner: Dp = 10.dp,
) {
    val iconSize = size / 1.8f // 20 dp at the default 36 dp tile
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painter,
            contentDescription = null,
            modifier = Modifier.size(iconSize),
        )
    }
}
